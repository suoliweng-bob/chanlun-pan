#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-97 结构双时钟门禁（CDP）。

    python3 tools/ui_sat.py
前置：服务已在 8897 起着。

验的是：顶栏「结构」这一格显示的是"这轮判定算完的时刻"，
旁边再挂一个距下一轮的倒计时——两个时点分开，而不是合成一个"刷新中"。
"""
import json, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9339
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
OK, BAD = [], []


def a(name, got, want):
    if got == want:
        OK.append(name); print("PASS  %-38s got=%r" % (name, got))
    else:
        BAD.append(name); print("FAIL  %-38s got=%r want=%r" % (name, got, want))


def main():
    edge = shutil.which("chromium") or shutil.which("chromium-browser") or shutil.which("google-chrome")
    if not edge:
        print("SKIP  本机没有 chromium")
        return 0
    p = subprocess.Popen([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                          "--remote-allow-origins=*", "--user-data-dir=/tmp/gate_sat",
                          "--remote-debugging-port=%d" % PORT, URL],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        t = None
        for _ in range(80):
            try:
                t = json.load(urllib.request.urlopen("http://127.0.0.1:%d/json/list" % PORT, timeout=3))
                if t: break
            except Exception:
                time.sleep(0.25)
        time.sleep(2.2)
        ws = [x for x in t if x.get("type") == "page"][0]["webSocketDebuggerUrl"]
        w = create_connection(ws, timeout=15)
        cid = [0]

        def ev(js):
            cid[0] += 1
            w.send(json.dumps({"id": cid[0], "method": "Runtime.evaluate",
                               "params": {"expression": js, "awaitPromise": True, "returnByValue": True}}))
            while True:
                r = json.loads(w.recv())
                if r.get("id") == cid[0]:
                    return r.get("result", {}).get("result", {}).get("value")

        # 重启后不该空着：盘上 view.json 的写入时刻就是上一轮结构算完的时刻，用它起底
        import re as _re
        boot = ev("document.querySelector('#qsat').textContent")
        a("结构时刻由盘上视图起底", bool(_re.match(r"^\d{2}:\d{2}$", boot or "")) or boot == "—", True)
        a("起底不是空字符串", boot not in ("", None), True)

        # 给一个已知时刻：2026-12-08 11:23
        v = ev("__bd.sat(new Date(2026,11,8,11,23,0).getTime())")
        a("结构时刻显示 11:23", v, "11:23")

        # 倒计时单独一格，带引号在同一个 chip 里
        n = ev("__bd.nx(60)")
        a("倒计时读数带·前缀", n.startswith("· "), True)
        a("倒计时 60s 显示 60s（两分钟内读秒）", n, "· 60s")
        a("倒计时 150s 读成 2:30", ev("__bd.nx(150)"), "· 2:30")
        a("倒计时 30s 显示 30s", ev("__bd.nx(30)"), "· 30s")

        # 手动模式（next=-1）不显示倒计时，但结构时刻仍要在
        ev("__bd.nx(-1)")
        a("next=-1 时 chip 隐藏", ev("document.querySelector('#qnext').style.display"), "none")
        a("chip 隐藏不影响结构时刻", ev("document.querySelector('#qsat').textContent"), "11:23")

        # 两个时点是同一个 chip 里的两个元素，不是拼成一句话
        a("结构时刻与倒计时分属两个元素", ev("document.querySelector('#qsat').parentNode === document.querySelector('#qnext')"), True)

    finally:
        p.terminate()

    print("")
    print("%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
    return 0 if not BAD else 1


if __name__ == "__main__":
    sys.exit(main())
