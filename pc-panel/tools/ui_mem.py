#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-110 上次操作记忆：本地 localStorage 一层 + 后端 .prefs 一层。

    python3 tools/ui_mem.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 切页 / 选票 / 排序会写进本地快照 v4.ui.v1，同时 POST 进后端 ui_state
  2. 刷新后按本地快照恢复（页签、选中票、排序键）
  3. 把 localStorage 清空后仍能从后端恢复——这是"换浏览器/换机器"那条路
  4. 关掉开关（v4.mem=0）后不再跳回上次，且顺手清干净
  5. 快照里不出现搜索框内容（一次性查询不该被记住）
"""
import json, os, shutil, subprocess, sys, time, urllib.parse, urllib.request
from websocket import create_connection

PORT = 9382
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api_state():
    return json.loads(urllib.request.urlopen(API + "/api/ui/state", timeout=10)
                      .read().decode())


def api_set(obj):
    d = urllib.parse.quote(json.dumps(obj, ensure_ascii=False))
    req = urllib.request.Request(API + "/api/ui/state?d=" + d, method="POST",
                                 headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(req, timeout=10).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-mem-%d" % os.getpid()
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
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:70])
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Emulation.setDeviceMetricsOverride",
         {"width": 1280, "height": 672, "deviceScaleFactor": 1, "mobile": False})
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print(("PASS  " if ok else "FAIL  ") + name + "   got=" + repr(got)
              + ("" if ok else "  want=" + repr(want)))

    def ready(t=30):
        t0 = time.time()
        while time.time() - t0 < t:
            if ev("document.querySelectorAll('#tbody .row').length>0"): return True
            time.sleep(0.2)
        return False

    def nav(url, wait=1.0):
        call("Page.navigate", {"url": url})
        t0 = time.time()
        while time.time() - t0 < 25:
            if ev("document.readyState === 'complete'"): break
            time.sleep(0.2)
        ready()
        time.sleep(wait)

    def snap():
        return ev("JSON.parse(localStorage.getItem('v4.ui.v1')||'{}')") or {}

    # 页面整段脚本包在 IIFE 里，VIEWCUR/SEL 这些变量从外面 eval 不到（不是 bug，是写法），
    # 所以断言一律看 DOM：当前高亮页签、选中行、表头排序标记。
    def curtab():
        return ev("(function(){var t=document.querySelector('.tab.on[data-v]');"
                  "return t?t.getAttribute('data-v'):'';})()")

    def cursel():
        return ev("(function(){var r=document.querySelector('#tbody .row.sel');"
                  "return r?r.getAttribute('data-code'):'';})()")

    def cursort():
        return ev("(function(){var t=document.querySelector('#thead [data-k].sort');"
                  "return t?t.getAttribute('data-k'):'';})()")

    # ---- A 写 ----
    api_set({})                     # 后端清空，从干净状态起步
    nav(URL, 1.2)
    ev("localStorage.clear()")
    ev("document.querySelector('.tab[data-v=\"money\"]').click()")
    time.sleep(1.8)                 # debounce 1000ms
    s = snap()
    chk("页签写进本地快照", s.get("tab"), "money")
    chk("页签写进后端", api_state().get("tab"), "money")

    # ---- B 本地层恢复 ----
    nav(URL, 1.4)
    chk("刷新后回到上次页签（本地层）", curtab(), "money")

    # ---- C 后端层恢复（模拟换浏览器） ----
    ev("localStorage.clear()")
    nav(URL, 1.6)
    chk("清空本地后从后端恢复页签", curtab(), "money")

    # ---- D 关开关 ----
    ev("localStorage.setItem('v4.mem','0')")
    api_set({})
    nav(URL, 1.4)
    chk("关掉记忆后不跳回上次页签", curtab(), "watch")
    # 关掉后要重新加载一次：页面内存里的 MEM.on 还是 false，
    # 不刷新就继续测，后面所有写盘都会因为"已关闭"而静默跳过
    ev("localStorage.removeItem('v4.mem')")
    nav(URL, 1.4)

    # ---- E 选中票 + 排序 ----
    ev("document.querySelector('.tab[data-v=\"watch\"]').click()"); time.sleep(0.8)
    codes = ev("[].slice.call(document.querySelectorAll('#tbody .row'))"
               ".map(function(r){return r.getAttribute('data-code')})") or []
    if len(codes) < 3: sys.exit("池子不足 3 只，没法验选中票恢复")
    target = codes[2]
    # 点第 3 行（等效 select），不要直接调 select：闭包里调不到
    ev("(function(){var rs=document.querySelectorAll('#tbody .row');"
       "if(rs[2]) rs[2].click();})()")
    time.sleep(0.9)
    ev("(function(){var th=document.querySelector('#thead [data-k\\x3d\"price\"]');"
       "if(th) th.click();})()")
    time.sleep(1.8)
    s2 = snap()
    chk("选中票写进快照", s2.get("code"), target)
    chk("排序键写进快照", s2.get("sort"), "price")
    st2 = api_state()
    chk("后端也收到了这一票", st2.get("code"), target)

    # ---- F 刷新后三件一起回来 ----
    nav(URL, 1.8)
    chk("刷新后选中票恢复", cursel(), target)
    chk("刷新后排序键恢复", cursort(), "price")

    # ---- G 搜索词不属于记忆 ----
    s3 = snap()
    chk("快照里没有搜索词字段", "q" in s3, False)
    # 现在多了 back 两层，正常仍在 300 字节内；超了说明塞了大对象
    chk("快照长度可控", len(json.dumps(s3, ensure_ascii=False)) < 320, True)

    # ---- H 返回上一层（T-112）----
    ev("document.querySelector('.tab[data-v=\"money\"]').click()"); time.sleep(1.2)
    chk("切到资金页", curtab(), "money")
    ev("document.getElementById('back').click()"); time.sleep(1.2)
    chk("点返回回到上一页", curtab(), "watch")
    ev("document.getElementById('back').click()"); time.sleep(1.0)
    chk("没历史时返回落到盯盘台", curtab(), "watch")
    # Ctrl+2 进个股，再按 Backspace 退回来：键盘也要能返回，且票要还原
    ev("document.dispatchEvent(new KeyboardEvent('keydown',{key:'2',ctrlKey:true,bubbles:true}))")
    time.sleep(1.6)
    chk("Ctrl+2 进个股页", curtab(), "detail")
    sel_in_detail = cursel()
    ev("document.dispatchEvent(new KeyboardEvent('keydown',{key:'Backspace',bubbles:true}))")
    time.sleep(1.4)
    chk("Backspace 退回盯盘台", curtab(), "watch")
    chk("返回后选中票还原", cursel(), target)
    sb = snap()
    # 栈是"这一会话的来路"，不进快照：否则下次开机恢复出上个会话的路径，一按返回就乱跳
    chk("返回栈不进快照", "back" in sb, False)

    print("\n%d 条断言 / %d 通过 / %d 失败" %
          (len(res), sum(1 for x in res if x), sum(1 for x in res if not x)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.kill()
    shutil.rmtree(profile, ignore_errors=True)
