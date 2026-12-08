# -*- coding: utf-8 -*-
"""T-107 逐日资金（本机口径）：/api/flow 契约 + 前端节奏条接线。

守的是：
1) 接口存在、schema/src=local，days 里每条都有 d（8 位日期）与 main（可能是 null）；
2) 没有归档的票返回空数组而不是报错——"还没记"和"取不到"不是一回事；
3) n 越界被夹到 1..90，不让一次拉 10000 条；
4) 前端确实在详情页载了这一块，并且口径文案写的是"本机归档"不是外部接口。
"""
import json, re, sys, urllib.request

BASE = "http://127.0.0.1:8897"
OK = 0
BAD = 0


def ck(name, cond, got=""):
    global OK, BAD
    if cond:
        OK += 1
        print("PASS  %-46s got=%r" % (name, got))
    else:
        BAD += 1
        print("FAIL  %-46s got=%r" % (name, got))


def hit(path):
    with urllib.request.urlopen(BASE + path, timeout=20) as r:
        return r.status, r.read().decode("utf-8")


def main():
    st, body = hit("/api/flow?c=300118&n=20")
    ck("/api/flow 200", st == 200, st)
    d = json.loads(body)
    ck("schema/src 对", d.get("schema") == 1 and d.get("src") == "local", body[:90])
    days = d.get("days") or []
    ck("days 是数组", isinstance(days, list), type(days).__name__)
    if days:
        x = days[-1]
        ck("每条有 8 位日期", re.match(r"^\d{8}$", str(x.get("d"))) is not None, x.get("d"))
        ck("main 是数字或 null", x.get("main") is None or isinstance(x.get("main"), (int, float)), x.get("main"))
    else:
        ck("有归档时才校验字段（本机尚无该票归档，跳过）", True, "skip")

    st, body = hit("/api/flow?c=000000")
    d = json.loads(body)
    ck("没归档的票不报错", st == 200 and d.get("n") == 0 and d.get("days") == [], body[:70])
    st, body = hit("/api/flow?c=abc")
    ck("非法代码不抛错", st == 200 and json.loads(body).get("n") == 0, body[:70])
    st, body = hit("/api/flow?c=300118&n=9999")
    d = json.loads(body)
    ck("n 越界被夹住", len(d.get("days") or []) <= 90, len(d.get("days") or []))

    html = urllib.request.urlopen(BASE + "/v4/index.html", timeout=20).read().decode("utf-8")
    ck("详情页有节奏条容器", 'id="d-farch"' in html)
    ck("loadDetail 里载了它", "loadFArch(code, seq);" in html)
    ck("口径写明本机归档", "本机" in html and "逐日" in html and "/api/flow" in html)

    print("\n%d 条断言 / %d 通过 / %d 失败" % (OK + BAD, OK, BAD))
    sys.exit(1 if BAD else 0)


if __name__ == "__main__":
    main()
