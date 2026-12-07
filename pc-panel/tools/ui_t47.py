#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-46/T-47 的页面验收（CDP 真交互）：主题切换 + 多股同列。

    python3 tools/ui_t47.py
前置：服务已在 8897 起着，且池子里至少有 2 只票（同列要看多张图）。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9339
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    req = urllib.request.Request(API + path)
    try:
        return json.loads(urllib.request.urlopen(req, timeout=10).read().decode())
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


profile = "/tmp/cdp-t47-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1440,900", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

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
        res = r["result"]["result"]
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return res.get("value")

    def rect(sel):
        return ev("(function(){var e=document.querySelector(%r);if(!e)return null;"
                  "var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2];})()" % sel)

    def click(x, y):
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": x, "y": y,
                 "button": "left", "clickCount": 1})
        time.sleep(0.35)

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.8)

    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-34s got=%r want=%r" % ("PASS" if ok else "FAIL", name, got, want))

    n_pool = (api("/api/pool") or {}).get("n") or 0
    print("池子 %d 只" % n_pool)

    # ---- 主题 ----
    chk("默认是深色", ev("document.documentElement.getAttribute('data-theme')"), "dark")
    # 底色必须在点之前取：点完再取，拿到的已经是灰了（踩过一次，断言变成"灰 vs 灰"）
    dark_bg = ev("getComputedStyle(document.body).backgroundColor")
    xy = rect("#theme")
    click(xy[0], xy[1])
    time.sleep(0.3)
    # T-56 起是三态循环（深 → 灰 → 浅 → 深），这里只验"点了会换、会记住、能绕回来"，
    # 三档各自的观感在 ui_theme.py 里逐条验，不重复
    chk("点一次变灰", ev("document.documentElement.getAttribute('data-theme')"), "gray")
    chk("按钮文案跟着变", ev("document.getElementById('theme').textContent"), "主题 灰")
    gray_bg = ev("getComputedStyle(document.body).backgroundColor")
    chk("灰底与深底不同", gray_bg != dark_bg, True)
    if gray_bg == dark_bg:
        print("         深 %s / 灰 %s" % (dark_bg, gray_bg))
    chk("选择存进 localStorage", ev("localStorage.getItem('v4.theme')"), "gray")
    click(xy[0], xy[1])
    time.sleep(0.3)
    chk("再点变浅色", ev("document.documentElement.getAttribute('data-theme')"), "light")
    chk("浅色下 body 底色变浅",
        ev("getComputedStyle(document.body).backgroundColor"), "rgb(244, 246, 250)")
    click(xy[0], xy[1])
    time.sleep(0.3)
    chk("三下绕回深色", ev("document.documentElement.getAttribute('data-theme')"), "dark")

    # ---- 多股同列 ----
    chk("grid 视图默认隐藏", ev("document.getElementById('view-grid').hidden"), True)
    xy = rect("#grid")
    click(xy[0], xy[1])
    time.sleep(1.2)
    chk("点同列后视图显示", ev("document.getElementById('view-grid').hidden"), False)
    chk("盯盘表让位", ev("document.getElementById('view-watch').hidden"), True)
    chk("默认 2 列", ev("document.getElementById('gcells').className"), "gcells n2")
    want_cells = min(2, n_pool)
    chk("格子数=min(2,池子)", ev("document.querySelectorAll('#gcells .gcell').length"), want_cells)
    chk("每格都有 canvas", ev("document.querySelectorAll('#gcells canvas.gcv').length"), want_cells)
    # 画布真画了东西：尺寸要大于 0（0 就是没布局上，画了也是空白）
    chk("画布已布局", ev("(function(){var c=document.querySelector('#gcells canvas.gcv');"
                        "return !!c && c.width > 100 && c.height > 100;})()"), True)

    if n_pool >= 3:
        xy = rect("#gn3")
        click(xy[0], xy[1])
        time.sleep(1.2)
        chk("切 3 列", ev("document.getElementById('gcells').className"), "gcells n3")
        chk("3 列格子数", ev("document.querySelectorAll('#gcells .gcell').length"), 3)
        chk("3 列画布都在", ev("(function(){var a=document.querySelectorAll('#gcells canvas.gcv');"
                            "for(var i=0;i<a.length;i++){if(a[i].width<50)return false;}return a.length;})()"), 3)

    # 快捷键 Ctrl+G 回盯盘
    for t, k, cd, vk in (("keyDown", "g", "KeyG", 71), ("keyUp", "g", "KeyG", 71)):
        call("Input.dispatchKeyEvent", {"type": t, "key": k, "code": cd,
             "windowsVirtualKeyCode": vk, "modifiers": 2})
    time.sleep(0.4)
    chk("Ctrl+G 回盯盘台", ev("document.getElementById('view-watch').hidden"), False)

    ok_n = sum(1 for x in res if x)
    print("\n%d 通过 / %d 失败" % (ok_n, len(res) - ok_n))
    sys.exit(0 if ok_n == len(res) else 1)
finally:
    try: ws.close()
    except Exception: pass
    p.terminate()
