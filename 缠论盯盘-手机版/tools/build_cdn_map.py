# -*- coding: utf-8 -*-
"""构建 App 专用公网映射 assets/cdn_map.json。

为什么单独出一份：
  url_map.json 是产线全量文件的「文件名 -> 公网 URL」映射（含 manifest/PC 用的项）。
  手机 WrSync 只拉其中一部分，且 App 内部用的逻辑文件名是固定的（如 model 用 model_pick.json、
  旧股性用 prof.txt）。这里只挑 App 真实会拉的文件，缺一个就报错，避免内置半截映射导致拉不到。

输入：tools/url_map.json
输出：assets/cdn_map.json
用法：python3 build_cdn_map.py
"""
import hashlib
import io
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

# 11.16.8：内置映射一律指向固定地址（与 assets 里的表、tbl_digest 同批）。
# 原先用 url_map 的 CDN 短链，短链是「上一批」上传的，表一换就成了
# 「期望新指纹、实际拉旧表」——只要指针拉不到，内置兜底必然全线 md5 不符。
PTR_BASE = "https://raw.githubusercontent.com/suoliweng-bob/chanlun-ptr/main/ptr/"

# App（WrSync）实际拉取的逻辑文件名，顺序即 cdn_map 内顺序
# 含 refresh 的 13 项 + tacUrl 用的两套战法表（共 15 项）
NEED = [
    "pick.json", "pick_strict.json",
    "track.json", "track_strict.json",
    "tactics.json", "tactics_strict.json",
    "wr_zigzag.json", "wr_strict.json",
    "bucket_alpha.json", "bucket_alpha_strict.json",
    "regime.json",
    "profiles_zigzag.json", "profiles_strict.json",
    "model_pick.json",
    "prof.txt",
    # 8.46.9：三口径表（净中值 / 踩雷率 / 四天上限），随手机端读表一起拉
    "maxexp.json",
    # 9.1.0：按票六档净期望（本股实测，首页/详情主行显示各自的值）
    "stock_net_zigzag.json", "stock_net_strict.json",
    # 11.4.0：全市场板块归属，板块页按板块反查成分用
    "board.json",
    # 11.18.4：展示类七张（板块热度 / 板块资金 / 席位 / 龙虎榜 / 5日榜 / 产业链 / 个股资金）。
    # 以前只靠指针下发地址，内置映射里没有——指针一轮拉不到它们就整批 (nourl)，
    # 页面停在打包那天（用户看到「板块热度截至 12-09」「资金观察没更新」）。
    # 这七张在 ptr 仓库里都有，缺省按 PTR_BASE 拼址即可。
    "boardhot.json", "boardflow.json", "seats.json",
    "lhb.json", "lhb5.json", "chain.json", "stockflow.json",
    # 2026-12-15：强势观察榜（回踩承接 / 首阴回调），第三套独立口径，随包内置兜底
    "pullback.json", "shouyin.json",
    # 2026-12-16：T+1 三档对照快照（早盘/午盘/收盘），随强榜一并下发；缺档留空
    "strong_overlay.json",
    # 2026-12-16：强榜逐日走妖观察对比（台账派生，跨批关联与走妖分层，只读陈列）
    "strong_daily.json",
    # 2026-12-18：妖股池派生台账（独立观察池：分层/连续在册/四态轨迹，只读陈列）
    "demon_pool.json",
    # 2026-12-19：盘中观察事件流派生表（events/watch/live/date），盘后/隔日同源，包内空态兜底
    "intraday.json",
    # 2026-12-23：创业板次日低位观察池（300/301，未连板，资金角色并列标签陈列），包内兜底
    "cyb_next.json",
    # 2026-12-23：2~4 元低价专项观察池（价格区间 + 严格风险剔除，独立观察池），包内兜底
    "low_next.json",
]


def main():
    um = json.load(io.open(os.path.join(HERE, "url_map.json"), encoding="utf-8"))
    out, missing = {}, []
    for fn in NEED:
        if os.path.exists(os.path.join(ROOT, "assets", fn)):
            out[fn] = PTR_BASE + fn
        elif um.get(fn):
            out[fn] = um[fn]
        else:
            missing.append(fn)
    if missing:
        print("缺少公网地址，先上传并回填 url_map：%s" % ",".join(missing))
        return 1
    dst = os.path.join(ROOT, "assets", "cdn_map.json")
    with io.open(dst, "w", encoding="utf-8") as fp:
        json.dump(out, fp, ensure_ascii=False, indent=1)
    print("cdn_map -> %s（%d 项，%d B）" % (dst, len(out), os.path.getsize(dst)))
    for fn in NEED:
        print("  %-26s %s" % (fn, out[fn]))

    # 10.7.41：指纹清单（App 端拉表完整性校验用）。
    # 为什么不并进 cdn_map：改形状会连带影响 loadCdnMap / pullPointer / verify_cdn / gen_latest --flat
    # 以及外部 latest.json 契约；单起一份是纯增量，旧包与旧指针都不受影响。
    rc = write_digest()
    return rc


def write_digest():
    """产出 assets/tbl_digest.json：18 项 md5 + 字节数。

    指纹口径（与 App 的 Digest.java 一致）：**原始文件字节**，不做 trim、不做换行归一。
    md5 优先取 manifest.json（产线已算好），manifest 未收录的 4 张（wr_zigzag / wr_strict /
    prof.txt / maxexp.json）在 tools/ 目录现算；找不到原件直接报错退出，不允许静默跳过。
    """
    mf_p = os.path.join(HERE, "manifest.json")
    mf = {}
    ver = ""
    if os.path.exists(mf_p):
        m = json.load(io.open(mf_p, encoding="utf-8"))
        ver = m.get("ver", "")
        for f in m.get("files", []):
            mf[f["name"]] = f
    files, missing = {}, []
    for fn in NEED:
        src = os.path.join(HERE, fn)
        if not os.path.exists(src):
            # 11.18.4：展示类七张产线直接落进 assets/，不在 tools/ 也不在 manifest，
            # 指纹按 assets 里的原件算（与打包进 APK、上传到 ptr 的同一份字节）。
            src = os.path.join(ROOT, "assets", fn)
        row = mf.get(fn)
        if row and row.get("md5") and row.get("size"):
            files[fn] = {"md5": row["md5"], "bytes": int(row["size"])}
            continue
        if not os.path.exists(src):
            missing.append(fn)          # 既没 manifest 也没磁盘原件 → 报错，不出半截清单
            continue
        b = io.open(src, "rb").read()
        files[fn] = {"md5": hashlib.md5(b).hexdigest(), "bytes": len(b)}
        print("  现算指纹 %-24s %s" % (fn, files[fn]["md5"]))
    if missing:
        print("缺原件、无法取指纹：%s（先在 tools/ 下生成，或并入 manifest）" % ",".join(missing))
        return 1
    dst = os.path.join(ROOT, "assets", "tbl_digest.json")
    obj = {"ver": ver or "unknown", "n": len(files), "files": files}
    with io.open(dst, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False, indent=1, sort_keys=True)
    total = sum(v["bytes"] for v in files.values())
    print("tbl_digest -> %s（%d 项，%.1f MB，ver %s）"
          % (dst, len(files), total / 1048576.0, obj["ver"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
