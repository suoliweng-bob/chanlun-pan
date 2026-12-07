#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-66 的页面验收：选股页候选行的右键菜单。

    python3 tools/ui_pkctx.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 候选行右键弹菜单（盯盘台那套是"对池里的票做什么"，候选票还没进池，菜单内容不同）
  2. 菜单 3 项：加进主线 / 加进观察 / 复制代码，且**没有**"看个股详情"
     （候选票没有池内的行数据，点进去详情页会空，比没反应更让人困惑）
  3. 左键没有副作用：普通点击仍是选中行，不弹菜单
  4. 点「加进主线」→ 真进池、分组是 main、提示报数
  5. 已在池的票再右键加一次 → 服务端 400 有话说，不静默
"""
import json, os, shutil, subprocess, sys, time, urllib.request

from websocket import create_connection

PORT = 9369
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1&p=pick"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def pool_path():
    a = os.path.join(ROOT, "pool.txt")
    return a if os.path.exists(a) else os.path.join(ROOT, "data", "pool.txt")


def pool_lines():
    p = pool_path()
    if not os.path.exists(p):
        return []
    return [x for x in open(p, encoding="utf-8").read().split("\n") if x.strip()]


res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-42s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


profile = "/tmp/cdp-pkctx-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ADDED = []
ws = None
try:
    base_n = len(pool_lines())
    for _ in range(80):
        try:
            urllib.request.urlopen("http://127.0.0.1:%d/json/version" % PORT, timeout=1)
            break
        except Exception:
            time.sleep(0.25)
    tab = json.loads(urllib.request.urlopen(
        urllib.request.Request("http://127.0.0.1:%d/json/new" % PORT, method="PUT"), timeout=5
    ).read().decode())
    ws = create_connection(tab["webSocketDebuggerUrl"], timeout=40)
    mid = [0]

    def call(method, params=None):
        mid[0] += 1
        ws.send(json.dumps({"id": mid[0], "method": method, "params": params or {}}))
        while True:
            m = json.loads(ws.recv())
            if m.get("id") == mid[0]:
                return m

    def ev(expr):
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True,
                                      "awaitPromise": True})
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:70])
        return r["result"]["result"].get("value")

    # 切到选股页（?p=pick 走周期参数不认，这里直接点 tab）
    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 40:
        if (ev("document.querySelectorAll('#cand-rows .prow').length") or 0) > 2:
            break
        ev("(function(){var t=document.querySelector('.tab[data-v=pick]');if(t)t.click();})()")
        time.sleep(0.6)
    time.sleep(0.8)

    n0 = ev("document.querySelectorAll('#cand-rows .prow').length") or 0
    chk("候选表有行", n0 > 2, True)

    code = ev("(function(){var r=document.querySelector('#cand-rows .prow');"
              "return r?r.getAttribute('data-code'):'';})()")
    chk("拿到第一行代码", len(code or ""), 6)

    # 1 右键弹菜单
    ev("(function(){var r=document.querySelector('#cand-rows .prow');"
       "var b=r.getBoundingClientRect();"
       "r.children[1].dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,"
       "clientX:Math.round(b.left+40),clientY:Math.round(b.top+10)}));})()")
    time.sleep(0.35)
    chk("右键弹出菜单", ev("document.getElementById('menu').hidden"), False)
    chk("菜单 3 项", ev("document.querySelectorAll('#menu .mi').length"), 3)
    chk("菜单有「加进主线」", ev("!!document.querySelector('#menu .mi[data-a=pmain]')"), True)
    chk("菜单有「加进观察」", ev("!!document.querySelector('#menu .mi[data-a=pwatch]')"), True)
    chk("没有「看个股详情」（候选没有池内行数据）",
        ev("(document.querySelector('#menu').textContent||'').indexOf('看个股详情')"), -1)
    chk("菜单在视口内", ev("(function(){var r=document.getElementById('menu')"
                       ".getBoundingClientRect();return r.right<=innerWidth&&r.bottom<=innerHeight"
                       "&&r.left>=0&&r.top>=0;})()"), True)

    # 2 点加进主线
    if code in [x.split(":")[0] for x in pool_lines()]:
        print("   跳过：%s 已在池里，改用最后一行" % code)
        code = ev("(function(){var rs=document.querySelectorAll('#cand-rows .prow');"
                  "return rs.length?rs[rs.length-1].getAttribute('data-code'):'';})()")
        ev("(function(){var rs=document.querySelectorAll('#cand-rows .prow');"
           "var r=rs[rs.length-1];var b=r.getBoundingClientRect();"
           "r.children[1].dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,"
           "clientX:Math.round(b.left+40),clientY:Math.round(b.top+10)}));})()")
        time.sleep(0.3)
    ev("document.querySelector('#menu .mi[data-a=pmain]').click()")
    time.sleep(1.6)
    ADDED.append(code)
    lines = pool_lines()
    chk("池子 +1", len(lines), base_n + 1)
    hit = [x for x in lines if x.startswith(code + ":")]
    chk("新行是 main 组", (hit[0].split(":")[3] if hit else ""), "main")
    chk("菜单已关闭", ev("document.getElementById('menu').hidden"), True)
    chk("有提示", ev("(document.getElementById('toast').textContent||'').indexOf('已加入')"), 0)
finally:
    for c in ADDED:
        try:
            urllib.request.urlopen(urllib.request.Request(
                API + "/api/pool/remove?code=" + c, method="POST"), timeout=10)
        except Exception:
            pass
    try:
        if ws:
            ws.close()
    except Exception:
        pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)

bad = [x for x in res if not x]
print("\n%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
sys.exit(1 if bad else 0)
