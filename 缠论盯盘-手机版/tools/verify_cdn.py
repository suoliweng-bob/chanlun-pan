#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""8.46.2 发版前双闸校验：本地产物  vs  服务器（CDN）。

背景：客户端直连读的表由 assets/cdn_map.json 的 15 条决定，PC 分发清单由
manifest.json 的 21 条决定，两套只重合 12 条。只验 manifest 会漏掉客户端真正
在读的那几张（wr_zigzag / wr_strict / prof.txt），2026-12-01 就是这样漏了 5 张。
所以本脚本以「两者的并集」为校验对象。

闸1 一致性：逐条下载，md5 必须等于本地文件
闸2 新鲜度：必须每日更新的表，表内自带日期必须 == 目标交易日

用法：
  python3 verify_cdn.py                    # asof 取 pick.json 的 day
  python3 verify_cdn.py --asof 20261201
  python3 verify_cdn.py --only pick.json,wr_strict.json
  python3 verify_cdn.py --quiet            # 只打印失败项
  python3 verify_cdn.py --map-only         # 只验 cdn_map 15 条可达（不下载比对）

退出码：0 全过 ｜ 1 有不一致或过期 ｜ 2 环境/清单缺失
"""
from __future__ import print_function
import hashlib
import io, os, re, sys, json, hashlib, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PROJ = os.path.dirname(HERE)
ASSETS = os.path.join(PROJ, "assets")

# 必须每日跟上当天的表：这 7 张一旦落后，手机上就是"新包旧判定"，最难查
MUST_FRESH = ("pick.json", "pick_strict.json", "regime.json",
              "wr_zigzag.json", "wr_strict.json",
              "bucket_alpha.json", "bucket_alpha_strict.json")

# 体积大、不逐日比日期的（只做 md5 一致性）
SKIP_DATE = ("track.json", "track_strict.json", "profiles_zigzag.json", "profiles_strict.json",
             "prof.txt", "model_pick.json",
             "profile/schema.json", "tactics.json", "tactics_strict.json",
             "winrate2_zigzag.json", "winrate2_strict.json", "winrate_zigzag_pool.json",
             "sample_check_zigzag.json", "sample_check_strict.json")

DATE_RE = [re.compile(r'"day"\s*:\s*"?(\d{8})'),
           re.compile(r'"date"\s*:\s*"?(\d{8})'),
           re.compile(r'"(?:ver|version)"\s*:\s*"[A-Z-]*(\d{8})')]


def md5_file(p):
    h = hashlib.md5()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def load_json(p):
    with io.open(p, encoding="utf-8") as f:
        return json.load(f)


def fetch(url, timeout=60):
    """返回 (status, bytes)；跟随 302，不抛异常。"""
    req = urllib.request.Request(url, headers={"User-Agent": "chanlun-verify/8.46.2"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return getattr(r, "status", 200), r.read()
    except urllib.error.HTTPError as e:
        return e.code, b""
    except Exception as e:
        return -1, str(e).encode("utf-8", "ignore")


def table_date(path):
    """从表头抓 8 位日期；抓不到返回 None。"""
    try:
        with io.open(path, encoding="utf-8", errors="ignore") as f:
            head = f.read(4096)
    except Exception:
        return None
    for r in DATE_RE:
        m = r.search(head)
        if m:
            return m.group(1)
    return None


def collect():
    """并集：manifest 21 条 + cdn_map 15 条（同名以 cdn_map 为准，它是客户端真读的）。"""
    items = {}
    mf_p = os.path.join(HERE, "manifest.json")
    if os.path.exists(mf_p):
        for f in load_json(mf_p).get("files", []):
            items[f["name"]] = {"url": f["url"], "from": "manifest"}
    cm_p = os.path.join(ASSETS, "cdn_map.json")
    if os.path.exists(cm_p):
        for k, v in load_json(cm_p).items():
            items.setdefault(k, {"url": "", "from": "manifest"})
            items[k]["url"] = v
            items[k]["from"] += "+cdn_map"
    return items


def check_digest():
    """10.7.41：包内指纹清单与实表对账。

    手机拉表前会按 assets/tbl_digest.json 验 md5/字节数，验不过就不覆盖。若这份清单跟
    实际发出去的表不同步，手机上会「每张都校验失败、全部沿用旧表」——所以必须在这里硬拦。
    返回 (ok, 说明)。
    """
    cm_p = os.path.join(ASSETS, "cdn_map.json")
    dg_p = os.path.join(ASSETS, "tbl_digest.json")
    if not (os.path.exists(cm_p) and os.path.exists(dg_p)):
        return True, "无指纹清单（旧包形态，跳过）"
    cm = load_json(cm_p)
    dg = load_json(dg_p)
    files = dg.get("files", {})
    miss = [k for k in cm if k not in files]
    extra = [k for k in files if k not in cm]
    if miss or extra:
        return False, "指纹清单与 cdn_map 项数不一致（缺 %s / 多 %s）" % (miss, extra)
    bad = []
    for k, v in files.items():
        src = os.path.join(HERE, k)
        # 11.18.4：展示类七张产线直接落 assets/，tools/ 下没有副本；
        # 与 build_cdn_map.py 的取指纹口径保持一致，缺 tools 那份时按 assets 原件核。
        if not os.path.exists(src):
            src = os.path.join(os.path.dirname(HERE), "assets", k)
        if not os.path.exists(src):
            bad.append(k + "(无原件)")
            continue
        b = io.open(src, "rb").read()
        if hashlib.md5(b).hexdigest() != v.get("md5"):
            bad.append(k + "(md5)")
        elif len(b) != int(v.get("bytes", len(b))):
            bad.append(k + "(size)")
    if bad:
        return False, "指纹与磁盘表不一致：%s（改过表要重跑 build_cdn_map.py）" % ",".join(bad)
    return True, "指纹 %d 项一致（ver %s）" % (len(files), dg.get("ver", "?"))


def main(argv):
    asof, only, quiet, map_only, no_remote = None, None, False, False, False
    i = 0
    while i < len(argv):
        a = argv[i]
        if a == "--asof":
            i += 1; asof = argv[i]
        elif a == "--only":
            i += 1; only = [x.strip() for x in argv[i].split(",") if x.strip()]
        elif a == "--quiet":
            quiet = True
        elif a == "--map-only":
            map_only = True
        elif a == "--no-remote":
            no_remote = True
        else:
            print("未知参数：%s" % a); return 2
        i += 1

    if not asof:
        try:
            asof = str(load_json(os.path.join(HERE, "pick.json")).get("day") or "")
        except Exception:
            asof = ""
    if not asof:
        print("✗ 取不到目标交易日：pick.json 无 day，且未传 --asof"); return 2

    ok_dg, msg_dg = check_digest()
    if map_only:
        # 12-07 修：--map-only 的语义是「只验可达、不比对内容」，而指纹清单本质是
        # 本地表 vs cdn_map 的内容比对——本任务只算不发，本地表刚重算、CDN 还是上一版，
        # 必然不一致。原来这里一律 return 3，导致可达性那一步根本没执行（空跑）。
        print(("· " if not ok_dg else "✓ ") + "指纹清单（仅提示，map-only 不拦截）：" + msg_dg)
    else:
        print(("✓ " if ok_dg else "✗ ") + "指纹清单：" + msg_dg)
        if not ok_dg:
            return 3

    if no_remote:
        # 11.16.5：指针已内置固定地址，手机默认走 GitHub raw，内置 cdn_map 降级为兜底。
        # 「内置表必须与 CDN 上那份逐字节相同」这条前提不再成立（CDN 是每天换随机短链的旧链路，已停更），
        # 只保留「指纹 vs 磁盘」自洽这一半，避免用一条失效的护栏把每次发版都拦下来。
        print("· 已跳过「本地表 vs CDN」比对（指针已内置，内置表仅作兜底，只要求自洽）")
        return 0

    items = collect()
    if only:
        items = {k: v for k, v in items.items() if k in only}
    if not items:
        print("✗ 校验对象为空：manifest.json / assets/cdn_map.json 都读不到"); return 2

    print("目标交易日 %s ｜ 校验对象 %d 张（manifest ∪ cdn_map）%s"
          % (asof, len(items), " ｜ 仅验可达" if map_only else ""))

    fails, warns, okn = [], [], 0
    for name in sorted(items):
        url = items[name]["url"]
        local = os.path.join(HERE, name)
        if not url.startswith("http"):
            fails.append((name, "无 url")); continue
        if map_only:
            code, body = fetch(url)
            if code == 200 and body:
                okn += 1
                if not quiet: print("  ✓ %-24s 200 %8.1fKB" % (name, len(body) / 1024.0))
            else:
                fails.append((name, "HTTP %s" % code))
            continue

        if not os.path.exists(local):
            fails.append((name, "本地缺失")); continue
        code, body = fetch(url)
        if code != 200 or not body:
            fails.append((name, "下载失败 HTTP %s" % code)); continue
        lmd5 = md5_file(local)
        cmd5 = hashlib.md5(body).hexdigest()
        if lmd5 != cmd5:
            fails.append((name, "内容不一致 本地%s/CDN%s" % (lmd5[:8], cmd5[:8]))); continue

        note = ""
        if name not in SKIP_DATE:
            d = table_date(local)
            if d and d != asof:
                if name in MUST_FRESH:
                    fails.append((name, "已过期：表内 %s ≠ 目标 %s" % (d, asof))); continue
                warns.append((name, "表内日期 %s（非每日表，仅提示）" % d))
                note = " [日期 %s]" % d
        okn += 1
        if not quiet:
            print("  ✓ %-24s md5 %s%s" % (name, lmd5[:8], note))

    print("\n一致 %d ｜ 失败 %d ｜ 提示 %d" % (okn, len(fails), len(warns)))
    for n, why in fails:
        print("  ✗ %-24s %s" % (n, why))
    for n, why in warns:
        print("  ! %-24s %s" % (n, why))
    if fails:
        print("\n结论：不许打包。先把上面 ✗ 的表重传、回写 tools/url_map.json，"
              "再跑 python3 manifest.py --urls tools/url_map.json && python3 build_cdn_map.py，然后重跑本脚本。")
        return 1
    print("\n结论：全过，可以打包。")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
