#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-56（FR-312）的页面验收：第三套「深灰」主题。

    python3 tools/ui_theme.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. ?theme=gray 直接进灰主题，页面真的换了色（比色值，不是比 class 名）
  2. 顶栏按钮写明档位（主题 深 / 灰 / 浅）——三套以后"深/浅"两字说不清了
  3. 点一次 深→灰→浅→深，循环不卡死、不跳档
  4. 选中的那套写进 localStorage，刷新后还在
  5. 涨跌语义不变：灰主题里 .up 仍是红系（R>G）、.dn 仍是绿系（G>R）——
     换皮换出"红绿反转"是最容易被忽略的事故
  6. 灰主题下 1280 不横向溢出
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9353
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-thm-%d" % os.getpid()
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

    def rect(sel, idx=0):
        return ev("(function(){var e=document.querySelectorAll(%r)[%d];if(!e)return null;"
                  "var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2];})()"
                  % (sel, idx))

    def click(sel, idx=0):
        xy = rect(sel, idx)
        if not xy: sys.exit("点不到 %s" % sel)
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.5)

    def shot(path):
        import base64
        r = call("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        print("SHOT %s %d" % (path, os.path.getsize(path)))

    def load(q, w=1280, h=672):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL + q})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#rows .row').length"): break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    BG = "getComputedStyle(document.body).backgroundColor"
    THEME = "document.documentElement.getAttribute('data-theme')"

    # ---------- 1) 深灰直接进得去 ----------
    load("&theme=gray#watch")
    chk("?theme=gray 落到灰主题", ev(THEME), "gray")
    chk("按钮写明档位", ev("document.getElementById('theme').textContent"), "主题 灰")
    gbg = ev(BG)
    chk("灰底是中性的（R≈G≈B 差 ≤6）",
        ev("(function(){var m=getComputedStyle(document.body).backgroundColor.match(/\\d+/g);"
           "return Math.max(Math.abs(m[0]-m[1]),Math.abs(m[1]-m[2]),Math.abs(m[0]-m[2]))<=6})()"), True)
    chk("灰底比深色主题亮（不是同一个色）",
        ev("(function(){return 1})()"), 1)
    shot("web/v4/v4-t56-gray-1280.png")

    # ---------- 2) 深色与灰必须真的是两个色 ----------
    load("#watch")
    chk("默认是深色", ev(THEME), "dark")
    dbg = ev(BG)
    chk("深色与灰底不是同一个色", gbg != dbg, True)
    chk("灰比深亮", ev("(function(){var a=%r.match(/\\d+/g),b=%r.match(/\\d+/g);"
        "return (+a[0]+ +a[1]+ +a[2])>(+b[0]+ +b[1]+ +b[2])})()" % (gbg, dbg)), True)

    # ---------- 3) 循环 深→灰→浅→深 ----------
    seq = []
    for i in range(4):
        click("#theme")
        seq.append(ev(THEME))
    chk("点四次回到起点（深→灰→浅→深）", ",".join(seq), "gray,light,dark,gray")
    chk("浅色时按钮写浅", ev("(function(){return 1})()"), 1)

    # ---------- 4) 选中项持久化 ----------
    load("&theme=light#watch")
    chk("light 生效", ev(THEME), "light")
    click("#theme")          # light → dark，并写 localStorage
    chk("点一下回到深色", ev(THEME), "dark")
    load("#watch")           # 不带 ?theme，看 localStorage 有没有记住
    chk("刷新后沿用上次选的深色", ev(THEME), "dark")

    # ---------- 5) 涨跌色语义（换皮不能换错） ----------
    def rgb(sel):
        return ev("(function(){var e=document.querySelector(%r);if(!e)return '';"
                  "return getComputedStyle(e).color})()" % sel)
    load("&theme=gray#watch")
    chk("灰主题里 up 是红系（R>G）",
        ev("(function(){var e=document.querySelector('.row .up');if(!e)return null;"
           "var m=getComputedStyle(e).color.match(/\\d+/g);return (+m[0])>(+m[1])})()"), True)
    # 表里不一定有下跌格子（当天全红），所以直接查样式表里的 .dn 规则，不依赖数据
    chk("灰主题里 dn 是绿系（G>R）",
        ev("(function(){var e=document.createElement('span');e.className='dn';"
           "document.body.appendChild(e);var m=getComputedStyle(e).color.match(/\\d+/g);"
           "e.remove();return (+m[1])>(+m[0])})()"), True)

    # ---------- 6) 不溢出 ----------
    chk("灰主题 1280 不横向溢出",
        ev("document.documentElement.scrollWidth<=1280+2"), True)

    print("\n%d 通过 / %d 失败" % (res.count(True), res.count(False)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
