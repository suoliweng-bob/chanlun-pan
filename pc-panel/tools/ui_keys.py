#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-13 键盘映射验证（CDP 真按键，不是模拟 JS 事件）。

    python3 tools/ui_keys.py
前置：服务已在 8897 起着。

为什么单独一个脚本而不塞进 api_check.sh：那边验的是接口，键盘是页面交互，
只有把 KeyDown/KeyUp 真派给浏览器才算数——在 JS 里 `new KeyboardEvent` 测不出
"输入框里按数字不该切周期"这类分支，因为 e.target 是自己造的。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9334
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"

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

profile = "/tmp/cdp-keys-%d" % os.getpid()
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
    ws = create_connection(tab["webSocketDebuggerUrl"], timeout=30)
    mid = [0]
    def call(method, params=None):
        mid[0] += 1
        ws.send(json.dumps({"id": mid[0], "method": method, "params": params or {}}))
        while True:
            m = json.loads(ws.recv())
            if m.get("id") == mid[0]: return m
    def ev(expr):
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True})
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.5)
    print("行数 =", ev("document.querySelectorAll('#tbody .row').length"))

    def key(k, code, vk, mods=0):
        call("Input.dispatchKeyEvent", {"type": "keyDown", "key": k, "code": code,
             "windowsVirtualKeyCode": vk, "modifiers": mods})
        call("Input.dispatchKeyEvent", {"type": "keyUp", "key": k, "code": code,
             "windowsVirtualKeyCode": vk, "modifiers": mods})
        time.sleep(0.25)

    def cur():
        return ev("(document.querySelector('.tab.on')||{}).getAttribute ? document.querySelector('.tab.on').getAttribute('data-v') : ''")

    def period():
        return ev("(document.querySelector('.pbtn.on')||{}).textContent || ''")

    res = []
    def chk(name, got, want):
        ok = got == want
        res.append((name, ok, got, want))
        print("%s  %-28s got=%r want=%r" % ("PASS" if ok else "FAIL", name, got, want))

    print("初始视图", cur())
    key("2", "Digit2", 50, 2); chk("Ctrl+2 切个股", cur(), "detail")
    key("3", "Digit3", 51, 2); chk("Ctrl+3 切选股", cur(), "pick")
    key("5", "Digit5", 53, 2); chk("Ctrl+5 切复盘", cur(), "review")
    key("6", "Digit6", 54, 2); chk("Ctrl+6 切设置", cur(), "set")
    key("1", "Digit1", 49, 2); chk("Ctrl+1 回盯盘", cur(), "watch")

    # 选中第二行，Enter 进个股
    key("ArrowDown", "ArrowDown", 40)
    sel = ev("(window.SEL===undefined)?'':''") or ev("document.querySelectorAll('#tbody .row.sel').length")
    print("选中行数", sel)
    key("Enter", "Enter", 13); chk("Enter 进个股", cur(), "detail")
    time.sleep(0.4)
    key("3", "Digit3", 51); chk("数字3 切 60分", period(), "60分")
    key("5", "Digit5", 53); chk("数字5 切 分时", period(), "分时")
    key("1", "Digit1", 49); chk("数字1 切 日线", period(), "日线")

    key("Escape", "Escape", 27); chk("Esc 回盯盘", cur(), "watch")
    key("End", "End", 35); time.sleep(0.2)
    last = ev("(document.querySelectorAll('#tbody .row.sel')[0]||{}).textContent || ''")
    print("End 后选中行:", (last or "")[:40])
    key("Home", "Home", 36); time.sleep(0.2)
    first = ev("(document.querySelectorAll('#tbody .row.sel')[0]||{}).textContent || ''")
    print("Home 后选中行:", (first or "")[:40])
    chk("Home/End 选中不同行", (last != first), True)

    # 输入框里按数字不应切周期
    ev("document.getElementById('q').focus()")
    key("4", "Digit4", 52)
    key("Escape", "Escape", 27)
    chk("输入框内数字不切周期", period(), "日线")
    chk("输入框内 Esc 不切视图", cur(), "watch")

    bad = [r for r in res if not r[1]]
    print("\n%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
