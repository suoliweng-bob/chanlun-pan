#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""分发层：生成 manifest.json，给电脑端 sync_tables.py 拉表用。

为什么走 manifest：
  算表在云主机（吃 CPU、要全市场 K 线），分发给手机靠电脑面板的 8899。
  两边文件系统不通，所以中间放一份清单：谁要同步就照单抓，md5 对不上就不动。
  这样「表格换了一版」和「面板正在跑」两件事互不阻塞，也不会把半成品发给手机。

清单里每个文件带三个自证字段：
  md5 / size / caliber（属于哪套口径）——面板校验不过就保留旧文件。

用法：
  python3 manifest.py                                  # 默认清单，含两套核心产物
  python3 manifest.py pick.json pick_strict.json       # 指定文件
  python3 manifest.py --urls url_map.json              # 用上传后的链接回填
  python3 manifest.py --check                          # 校验现有 manifest 与磁盘是否一致

url_map.json 形如：{"pick.json": "https://...", "pick_strict.json": "https://..."}
没回填 url 的条目照样进清单，面板会跳过并记日志（先出结构、后补地址）。
"""
import argparse
import glob
import hashlib
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))

# 默认清单：两套产线的核心产物 + 两份参数档 + 版本戳
DEFAULT = [
    "pick.json", "pick_strict.json",
    "track.json", "track_strict.json",
    "tactics.json", "tactics_strict.json", "model_pick.json",
    "winrate_zigzag_pool.json",
    # 12-09：winrate_strict.json 移出清单。它在 url_map 里挂的是已失效的短链（verify_cdn 天天报 403），
    # 且两端口径都不读它——客户端真读的判定表是 wr_strict.json / wr_zigzag.json（见 11.5.13 注）。
    "winrate2_zigzag.json", "winrate2_strict.json",
    "bucket_alpha.json", "bucket_alpha_strict.json", "regime.json",
    # 12-09：profile/zigzag.json、profile/strict.json 同理移出（CDN 对象 403，已被 profiles_*.json 取代，
    # PC 端 Java 与手机端 Java 全仓零引用）。profile/schema.json 地址仍有效，保留。
    "profile/schema.json",
    "sample_check_zigzag.json", "sample_check_strict.json",
    "profiles_zigzag.json", "profiles_strict.json",
    # 9.1.0：按票六档净期望（手机端首页/详情主行 + 六档卡用）
    "stock_net_zigzag.json", "stock_net_strict.json",
    # 11.4.0：全市场代码→板块（5194 只 / 397 个细分行业），板块页与三处标签换源
    "board.json",
    # 11.5.13：这四张一直在产线出、也一直在 cdn_map 里，却没进 manifest 默认清单——
    # 结果是口径归属和 md5 只有 cdn_map 那半边知道，manifest 侧完全看不见。
    # 名单从 24 补齐到 28，与 verify_cdn 的并集口径对齐（24 + 4 = 28）。
    "wr_zigzag.json", "wr_strict.json",     # 判定表原始件（客户端真读的是这两份，不是 winrate2_*）
    "prof.txt",                             # 画像卡的紧凑文本件
    "maxexp.json",                          # 三口径展示表（两口径共用）
    # 2026-12-15：强势观察榜（第三套独立口径，与稳健名单物理隔离，只做形态观察）
    "pullback.json", "shouyin.json",
    # 2026-12-16：强榜 T+1 三档对照快照（早盘/午盘/收盘），随强榜一并分发
    "strong_overlay.json",
    # 2026-12-16：强榜逐日走妖观察对比（台账派生，跨批关联与走妖分层，只读陈列）
    "strong_daily.json",
    # 2026-12-18：妖股池派生台账（独立观察池：分层/连续在册/四态轨迹，只读陈列）
    "demon_pool.json",
]


def caliber_of(name):
    n = os.path.basename(name).lower()
    # 文件名不带口径的默认产物，归属要写死，否则面板会把两套混在一起
    if n in ("pick.json", "track.json", "bucket_alpha.json"):
        return "zigzag"
    if n == "regime.json":
        return "shared"
    # 强势观察榜：第三套独立口径，与稳健名单物理隔离
    if n in ("pullback.json", "shouyin.json", "strong_overlay.json", "strong_daily.json",
             "demon_pool.json"):
        return "strong"
    if "strict" in n:
        return "strict"
    if "zigzag" in n:
        return "zigzag"
    return "shared"


def md5_of(p):
    h = hashlib.md5()
    with open(p, "rb") as f:
        for blk in iter(lambda: f.read(1 << 20), b""):
            h.update(blk)
    return h.hexdigest()


def json_ok(p):
    """JSON 产物必须能解析，否则不放进清单——半个文件比没有更糟"""
    if not p.endswith(".json"):
        return True, ""
    try:
        with open(p, encoding="utf-8") as f:
            json.load(f)
        return True, ""
    except Exception as e:
        return False, str(e)


def build(names, urls, out):
    files, bad = [], []
    for n in names:
        p = n if os.path.isabs(n) else os.path.join(HERE, n)
        if not os.path.exists(p):
            bad.append((n, "缺文件"))
            continue
        ok, why = json_ok(p)
        if not ok:
            bad.append((n, "JSON 解析失败：" + why))
            continue
        rec = {"name": os.path.basename(n) if not n.startswith("profile/") else n,
               "url": urls.get(os.path.basename(n), urls.get(n, "")),
               "md5": md5_of(p), "size": os.path.getsize(p),
               "caliber": caliber_of(n),
               "mtime": time.strftime("%Y-%m-%d %H:%M", time.localtime(os.path.getmtime(p)))}
        files.append(rec)

    man = {"ver": time.strftime("%Y%m%d-%H%M"), "generated": time.strftime("%Y-%m-%d %H:%M:%S"),
           "root": "tools", "n": len(files), "files": files}
    if bad:
        man["skipped"] = [{"name": a, "why": b} for a, b in bad]
    with open(out, "w", encoding="utf-8") as f:
        json.dump(man, f, ensure_ascii=False, indent=1)

    print("manifest → %s（%d 个文件）" % (out, len(files)))
    for r in files:
        flag = "  " if r["url"] else "无址"
        print("  %s %-28s %8d  %s  %-7s %s"
              % (flag, r["name"], r["size"], r["md5"][:8], r["caliber"], r["mtime"]))
    for a, b in bad:
        print("  [跳过] %-26s %s" % (a, b))
    if any(not r["url"] for r in files):
        print("提示：有 %d 个条目还没地址，面板会跳过；上传后用 --urls 回填"
              % sum(1 for r in files if not r["url"]))
    return 0


def check(man_p):
    if not os.path.exists(man_p):
        print("没有 %s，先跑一次生成" % man_p)
        return 2
    man = json.load(open(man_p, encoding="utf-8"))
    diff = 0
    for r in man.get("files", []):
        p = os.path.join(HERE, r["name"])
        if not os.path.exists(p):
            print("[丢] %s 磁盘上没了（清单说 %s）" % (r["name"], r["mtime"]))
            diff += 1
            continue
        cur = md5_of(p)
        if cur != r["md5"]:
            print("[变] %s 已改动：清单 %s → 现在 %s，需重新生成 manifest"
                  % (r["name"], r["md5"][:8], cur[:8]))
            diff += 1
    print("一致" if diff == 0 else "%d 处不一致" % diff)
    return 0 if diff == 0 else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("files", nargs="*")
    ap.add_argument("--urls", default="")
    ap.add_argument("--out", default=os.path.join(HERE, "manifest.json"))
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()
    if a.check:
        return check(a.out)
    urls = {}
    if a.urls and os.path.exists(a.urls):
        urls = json.load(open(a.urls, encoding="utf-8"))
    names = a.files or DEFAULT
    return build(names, urls, a.out)


if __name__ == "__main__":
    sys.exit(main())
