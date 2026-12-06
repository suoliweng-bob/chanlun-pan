#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
T-17 主图渲染性能实测（真实时钟）。

为什么不能直接用 chromium --virtual-time-budget 截图：
    虚拟时间模式下 performance.now() 不随同步循环推进，
    30 次重画测出来恒为 0.00ms，测了等于没测。
本脚本走 CDP，页面跑在真实时钟上，轮询 window.__bench 拿到结果再截图。

用法：
    python3 tools/bench_kline.py [--n 500] [--out web/v4/v4-bench.png]
前置：服务已在 8897 起着。
"""
import argparse
import base64
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request
import urllib.parse

from websocket import create_connection

PORT = 9333
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1&bench=1&n=%s"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def wait_debug_port(timeout=20):
    t0 = time.time()
    while time.time() - t0 < timeout:
        try:
            http_json("/json/version")
            return True
        except Exception:
            time.sleep(0.2)
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--n", default="500")
    ap.add_argument("--out", default="web/v4/v4-bench.png")
    ap.add_argument("--keep", action="store_true")
    a = ap.parse_args()

    profile = "/tmp/cdp-bench-%d" % os.getpid()
    shutil.rmtree(profile, ignore_errors=True)
    chrome = shutil.which("chromium") or shutil.which("google-chrome")
    if not chrome:
        sys.exit("找不到 chromium")

    p = subprocess.Popen([
        chrome, "--headless=new", "--no-sandbox", "--no-first-run",
        "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
        "--window-size=1440,900", "--remote-debugging-port=%d" % PORT, "--remote-allow-origins=*",
        "--user-data-dir=" + profile, "about:blank",
    ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    try:
        if not wait_debug_port():
            sys.exit("CDP 没起来")
        tab = http_json("/json/new", "PUT")
        ws = create_connection(tab["webSocketDebuggerUrl"], timeout=30)
        mid = [0]

        def call(method, params=None):
            mid[0] += 1
            ws.send(json.dumps({"id": mid[0], "method": method, "params": params or {}}))
            while True:
                m = json.loads(ws.recv())
                if m.get("id") == mid[0]:
                    return m

        call("Page.enable")
        call("Runtime.enable")
        r = call("Page.navigate", {"url": URL % a.n})
        if r.get("result", {}).get("errorText"):
            sys.exit("导航失败：%s" % r["result"]["errorText"])

        # bench 要等 K 线到货，轮询 window.__bench
        bench = None
        t0 = time.time()
        while time.time() - t0 < 60:
            r = call("Runtime.evaluate", {
                "expression": "window.__bench ? JSON.stringify(window.__bench) : null",
                "returnByValue": True,
            })
            v = r.get("result", {}).get("result", {}).get("value")
            if v:
                bench = json.loads(v)
                break
            time.sleep(0.3)

        if not bench:
            sys.exit("等 60s 没等到 bench 结果")

        print("=" * 68)
        print("%-10s %6s %9s %9s %9s %9s" % ("数据", "根数", "全量ms", "缓存ms", "光标ms", "覆盖"))
        print("-" * 72)
        for b in bench:
            print("%-10s %6d %9.2f %9.2f %9.2f %8.1f%%" % (
                b["label"], b["n"], b["full"], b["hit"], b["cursor"], b.get("cover", 0) * 100))
        print("=" * 68)
        verge = [b for b in bench if b["n"] >= 500]
        if verge:
            ok = verge[0]["full"] < 8.0
            print("500 根全量 %s 8ms  →  %s" % ("<" if ok else "≥", "PASS" if ok else "FAIL"))
        for b in bench:
            if b["cursor"] > 4:
                print("注意：%d 根光标 %.2fms，超过 4ms 有掉帧风险" % (b["n"], b["cursor"]))

        # 顺带验证十字光标：把鼠标移到 K 图正中再截一张
        geo = call("Runtime.evaluate", {
            "expression": "JSON.stringify((function(){var r=document.getElementById('kcursor').getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2};})())",
            "returnByValue": True,
        })
        pt = json.loads(geo["result"]["result"]["value"])
        call("Input.dispatchMouseEvent", {"type": "mouseMoved", "x": pt["x"], "y": pt["y"], "buttons": 0})
        time.sleep(0.2)
        tipv = call("Runtime.evaluate", {
            "expression": "document.getElementById('ktip').hidden ? '' : document.getElementById('ktip').textContent",
            "returnByValue": True,
        })
        tipv = tipv.get("result", {}).get("result", {}).get("value")
        print("光标浮窗：%s" % (tipv or "（未出现，可能是尺寸为 0）"))

        if a.out:
            shot = call("Page.captureScreenshot", {"format": "png"})
            data = shot["result"]["data"]
            with open(a.out, "wb") as f:
                f.write(base64.b64decode(data))
            print("截图：%s" % a.out)
        ws.close()
    finally:
        p.terminate()
        try:
            p.wait(timeout=5)
        except Exception:
            p.kill()
        if not a.keep:
            shutil.rmtree(profile, ignore_errors=True)


if __name__ == "__main__":
    main()
