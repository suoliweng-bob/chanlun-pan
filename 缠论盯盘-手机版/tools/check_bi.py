#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""口径隔离自检（8.12.0）

一条命令回答：两套口径的数据有没有串、缺没缺、是不是同一天。
不修数据，只报事实。退出码 0 = 全绿，1 = 有需要人看一眼的地方。

用法：python3 tools/check_bi.py
"""
import io
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
BI = ("zigzag", "strict")
NAME = {"zigzag": "6% 阈值", "strict": "标准缠论笔"}


def jload(p):
    try:
        return json.load(io.open(p, encoding="utf-8"))
    except Exception:
        return None


def jlines(p):
    out = []
    if not os.path.exists(p):
        return out
    for ln in io.open(p, encoding="utf-8"):
        ln = ln.strip()
        if not ln:
            continue
        try:
            out.append(json.loads(ln))
        except Exception:
            out.append({"__bad__": True})
    return out


def main():
    bad = []
    warn = []
    ok = []

    # 1) 当日名单
    day = {}
    for bi in BI:
        p = os.path.join(HERE, "pick_strict.json" if bi == "strict" else "pick.json")
        if not os.path.exists(p):
            bad.append("%s 缺当日名单 %s" % (NAME[bi], os.path.basename(p)))
            continue
        d = jload(p)
        if d is None:
            bad.append("%s 的 %s 不是合法 JSON" % (NAME[bi], os.path.basename(p)))
            continue
        day[bi] = str(d.get("day", ""))
        n = len(d.get("picks") or [])
        ok.append("%s 名单 %s：%s 日 %d 只" % (NAME[bi], os.path.basename(p), day[bi] or "无日期", n))

    if len(day) == 2 and day["zigzag"] and day["strict"] and day["zigzag"] != day["strict"]:
        warn.append("两套名单不是同一天（6%% 阈值 %s / 严格笔 %s）——只数对比没有意义"
                    % (day["zigzag"], day["strict"]))

    # 2) 存档：每条记录的 bi 必须跟文件一致
    for bi in BI:
        p = os.path.join(HERE, "pick_hist_strict.jsonl" if bi == "strict" else "pick_hist.jsonl")
        rows = jlines(p)
        if not rows:
            warn.append("%s 还没有存档 %s" % (NAME[bi], os.path.basename(p)))
            continue
        mis = [r for r in rows if (r.get("bi") or "zigzag") != bi]
        ok.append("%s 存档 %d 天" % (NAME[bi], len(rows)))
        if mis:
            bad.append("%s 存档里混进 %d 条别的口径（track.py 会跳过它们，等于少算这些天）"
                       % (NAME[bi], len(mis)))

    # 3) 台账：顶层 bi 与每条 day 的 bi
    for bi in BI:
        p = os.path.join(HERE, "track_strict.json" if bi == "strict" else "track.json")
        if not os.path.exists(p):
            bad.append("%s 缺台账 %s" % (NAME[bi], os.path.basename(p)))
            continue
        d = jload(p)
        if d is None:
            bad.append("%s 的台账不是合法 JSON" % NAME[bi])
            continue
        if (d.get("bi") or "zigzag") != bi:
            bad.append("%s 的台账顶层 bi=%s，跟文件名不符" % (NAME[bi], d.get("bi")))
        inner = [x for x in (d.get("days") or []) if (x.get("bi") or "zigzag") != bi]
        if inner:
            bad.append("%s 的台账里有 %d 天是别的口径" % (NAME[bi], len(inner)))
        ok.append("%s 台账 %d 天" % (NAME[bi], d.get("n_days") or len(d.get("days") or [])))

    # 4) 台账和存档的天数应该对得上（存档每有一条就该有一组台账）
    for bi in BI:
        hp = os.path.join(HERE, "pick_hist_strict.jsonl" if bi == "strict" else "pick_hist.jsonl")
        tp = os.path.join(HERE, "track_strict.json" if bi == "strict" else "track.json")
        if os.path.exists(hp) and os.path.exists(tp):
            h = len(jlines(hp))
            t = jload(tp)
            tn = (t or {}).get("n_days") or len((t or {}).get("days") or [])
            if tn < h:
                warn.append("%s 台账只有 %d 天、存档有 %d 天——跑一次 tools/track.py --bi %s"
                            % (NAME[bi], tn, h, bi))

    # 5) 判定表与参数是否绑定（8.18.0）：表里记的 params_sha 必须等于当前参数档的指纹。
    #    参数一改（比如 st_fail 3→4），旧表就不是这组参数算出来的，还照着它判等于拿着过期的尺子量。
    try:
        import params as _pp
    except Exception:
        _pp = None
    for bi in BI:
        p = os.path.join(HERE, "wr_%s.json" % bi)
        if not os.path.exists(p):
            warn.append("%s 缺手机判定表 wr_%s.json——跑 python3 gen_wr_bi.py %s" % (NAME[bi], bi, bi))
            continue
        d = jload(p)
        if d is None:
            bad.append("%s 的 wr_%s.json 不是合法 JSON" % (NAME[bi], bi))
            continue
        if (d.get("caliber") or "") != bi:
            bad.append("%s 的判定表 caliber=%r，跟文件名不符（混口径）" % (NAME[bi], d.get("caliber")))
        if not d.get("WR") or not d.get("WRN"):
            bad.append("%s 的判定表缺 WR/WRN，手机不会接受" % NAME[bi])
        psha = d.get("params_sha") or ""
        if _pp is None:
            continue
        cur = _pp.fingerprint(bi)
        if not psha:
            warn.append("%s 的判定表没带参数指纹（老版本生成的），重跑 gen_wr_bi.py %s" % (NAME[bi], bi))
        elif psha != cur:
            bad.append("%s 的判定表是参数 %s 时算的、当前参数是 %s——这组参数没重跑过表，判定不可信"
                       % (NAME[bi], psha, cur))
        else:
            ok.append("%s 判定表与参数绑定一致（%s）" % (NAME[bi], psha))

    print("== 口径隔离自检 ==")
    for x in ok:
        print("  OK   " + x)
    for x in warn:
        print("  WARN " + x)
    for x in bad:
        print("  ERR  " + x)
    if not bad and not warn:
        print("\n全部通过：两套数据各归各的，没有串。")
    elif not bad:
        print("\n没有串数据，但有 %d 处在提醒状态。" % len(warn))
    else:
        print("\n有 %d 处需要处理（见 ERR）。" % len(bad))
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
