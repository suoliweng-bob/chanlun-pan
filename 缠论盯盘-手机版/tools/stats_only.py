# -*- coding: utf-8 -*-
"""只统计：读已落盘的 samples_all.jsonl，出分年表 + 近5年表 + 近2年表 + 与旧池对照。"""
import json, os, sys, time
import allpool as A
import market_table as m

HERE = os.path.dirname(os.path.abspath(__file__))
YEARS = 6


def main():
    t0 = time.time()
    y_now = int(time.strftime("%Y"))
    per_year = {}
    det = {}
    for y in range(y_now - YEARS + 1, y_now + 1):
        lo = 20240419 if y == 2024 else 0
        sub = A.load_year(y, lo)
        if not sub:
            continue
        today = max(x["d"] for x in sub)
        t = A.tables(sub, today)
        t["today"] = today
        per_year[y] = t
        A.say("%d 样本 %d 股票 %d  base %.1f%%  加分: %s" % (
            y, len(sub), t["stocks"], t["overall"]["wr_1"],
            "/".join("%.1f" % t["byb"][bi]["wr_1"] for bi in range(5) if bi in t["byb"])))
        det[str(y)] = dict(
            n=t["overall"]["n"], stocks=t["stocks"],
            byb={str(k): dict(n=v["n"], wr=v["wr_1"], wr3=v["wr_3"], exp=v["exp_1"],
                              owr=v["owr_1"], oexp=v["oexp_1"]) for k, v in t["byb"].items()},
            byg={g: dict(n=v["n"], wr=v["wr_1"], exp=v["exp_1"], oexp=v["oexp_1"]) for g, v in t["byg"].items()},
            vpat={str(k): dict(n=v["n"], wr=v["wr_1"], oexp=v["oexp_1"]) for k, v in t["vpat"].items()},
            base=t["overall"]["wr_1"], today=int(today) if isinstance(today, str) else today)
        del sub

    def merged(keys):
        ts = [per_year[k] for k in keys if k in per_year]
        return dict(
            byb={bi: A.msum([t["byb"].get(bi) for t in ts]) for bi in range(5)},
            byg={g: A.msum([t["byg"].get(g) for t in ts]) for g in "ABC"},
            cells={c: A.msum([t["cells"].get(c) for t in ts]) for c in list(ts[0]["cells"].keys())},
            vpat={k: A.msum([t["vpat"].get(k) for t in ts]) for k in range(4)},
            overall=A.msum([t["overall"] for t in ts]),
            stocks=sum(t["stocks"] for t in ts))

    all_keys = sorted(per_year.keys())
    five = merged(all_keys)
    two = merged([k for k in all_keys if k >= 2024])

    def pack(mx, name):
        return dict(schema=2, version="%s-%d" % (time.strftime("%Y%m%d"), mx["overall"]["n"]),
                    cells={k: A.flat(v) for k, v in mx["cells"].items() if v},
                    byb={str(k): A.flat(v) for k, v in mx["byb"].items() if v},
                    byg={k: A.flat(v) for k, v in mx["byg"].items() if v},
                    vpat={str(k): A.flat(v) for k, v in mx["vpat"].items() if v},
                    overall=A.flat(mx["overall"]),
                    meta=dict(pool="全市场剔除北交所", sample=mx["overall"]["n"], stocks=mx["stocks"],
                              base=round(mx["overall"]["wr_1"], 1), by_year=det, source="allpool.py"))

    for nm, obj in (("winrate_all_5y.json", pack(five, "5y")), ("winrate_all_2y.json", pack(two, "2y"))):
        json.dump(obj, open(os.path.join(HERE, nm), "w"), ensure_ascii=False)
        A.say("写出 %s 样本 %d 股票 %d base %.1f%%" % (nm, obj["meta"]["sample"], obj["meta"]["stocks"], obj["meta"]["base"]))

    print()
    print("== 新池 加分档（近5年）==")
    for bi in range(5):
        c = five["byb"].get(bi)
        if c:
            print("  %d 分 n=%6d  T+1 %.1f%%  T+3 %.1f%%  开盘期望 %+.2f%%  净 %+.2f%%"
                  % (bi, c["n"], c["wr_1"], c["wr_3"], c["oexp_1"], c["oexp_1"] - 0.15))
    print("== 旧池（涨幅榜前2200，线上表）==")
    old = json.load(open(os.path.join(HERE, "winrate.json")))
    for bi in range(5):
        c = old["byb"].get(str(bi))
        if c:
            print("  %d 分 n=%6d  T+1 %.1f%%  开盘期望 %+.2f%%" % (bi, c["n"], c["wr"][0], c["oexp"][0]))
    print("== 结构档（新池/旧池 开盘期望）==")
    for g in "ABC":
        a, o = five["byg"].get(g), old["byg"].get(g)
        print("  %s  新池 T+1 %.1f%% 期望 %+.2f%%   |   旧池 %.1f%%  %+.2f%%"
              % (g, a["wr_1"], a["oexp_1"], o["wr"][0] if o else 0, o["oexp"][0] if o else 0))
    A.say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
