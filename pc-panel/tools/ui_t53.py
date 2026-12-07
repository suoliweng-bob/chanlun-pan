#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-53（E9）的页面验收：设置页「名单」块 + 重读按钮。

    python3 tools/ui_t53.py
前置：服务在 8897 起着（norun 即可）。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9347
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    try:
        return json.loads(urllib.request.urlopen(API + path, timeout=10).read().decode())
    except Exception as e:
        return {"err": str(e)}


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-t53-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
try:
    if not wait_port(): sys.exit("CDP 没起来")
    tab = http_json("/json/new", "PUT")
    ws = create_connection(tab["webSocketDebuggerUrl"], timeout=40)
    mid = [0]

    def call(method, params=None):
        mid[0] += 1
        ws.send(json.dumps({"id": mid[0], "method": method, "params": params or {}}))
        while True:
            m = json.loads(ws.recv())
            if m.get("id") == mid[0]: return m

    def ev(expr):
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True})
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return r["result"]["result"].get("value")

    def rect(sel):
        return ev("(function(){var e=document.querySelector(%r);if(!e)return null;"
                  "var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2];})()" % sel)

    def click(sel):
        xy = rect(sel)
        if not xy: sys.exit("点不到 " + sel)
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.5)

    def shot(path):
        import base64
        r = call("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        print("SHOT %s %d" % (path, os.path.getsize(path)))

    call("Page.enable"); call("Runtime.enable")
    call("Emulation.setDeviceMetricsOverride",
         {"width": 1280, "height": 672, "deviceScaleFactor": 1, "mobile": False})
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.6)

    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-40s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:70] if isinstance(got, str) else got), want))

    st = api("/api/names/stat")
    print("名单 %s 只 / 快照 %s" % (st.get("n"), st.get("snap")))

    # 切到设置页
    ev("document.querySelector('.tab[data-v=\"set\"]').click()")
    t0 = time.time()
    while time.time() - t0 < 10:
        if ev("(document.querySelector('#s-nm')||{}).innerText && "
             "document.querySelector('#s-nm').innerText.indexOf('读取中')<0"): break
        time.sleep(0.2)
    time.sleep(0.4)

    chk("名单块已渲染", ev("document.querySelectorAll('#s-nm .jrow').length"), 4)
    chk("显示可搜代码数", ev("(function(){var a=document.querySelectorAll('#s-nm .jrow b');"
                        "return a.length?a[0].textContent:''})()"), "%d 只" % st["n"])
    chk("显示首字母覆盖 100%",
        ev("(function(){var a=document.querySelectorAll('#s-nm .jrow b');"
           "return a.length?a[1].textContent:''})()").startswith("5561 条（覆盖 100.0%"), True)
    chk("显示快照日期", ev("(function(){var a=document.querySelectorAll('#s-nm .jrow b');"
                     "return a.length?a[2].textContent.indexOf('%s')>=0:false})()" % st["snap"]), True)
    chk("快照未过期时不报警", ev("document.querySelector('#s-nm').innerText.indexOf('超 7 天')"), -1)

    # 点「重读名单」→ toast + 读数不塌
    ev("document.getElementById('s-nm').scrollIntoView({block:'center'})")
    time.sleep(0.3)
    click("#nm-reload")
    time.sleep(1.2)
    chk("重读后仍是 5561 只",
        ev("(function(){var a=document.querySelectorAll('#s-nm .jrow b');"
           "return a.length?a[0].textContent:''})()"), "%d 只" % st["n"])
    chk("重读后没变成读取失败", ev("document.querySelector('#s-nm').innerText.indexOf('读取失败')"), -1)

    # GET 打写接口必须 405（这是这套写接口的通行规矩）
    try:
        urllib.request.urlopen(API + "/api/names/reload", timeout=5)
        code = 200
    except urllib.error.HTTPError as e:
        code = e.code
    chk("GET 打 /api/names/reload 回 405", code, 405)

    ev("document.getElementById('s-nm').scrollIntoView({block:'center'})")
    time.sleep(0.5)
    shot("web/v4/v4-t53-names-1280.png")

    ok_n = sum(1 for x in res if x)
    print("\n%d 通过 / %d 失败" % (ok_n, len(res) - ok_n))
    sys.exit(0 if ok_n == len(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
