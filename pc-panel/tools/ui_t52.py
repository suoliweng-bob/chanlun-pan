#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-52（E7）的页面验收：列可见性开关 + 窄屏自动紧凑列集。

    python3 tools/ui_t52.py
前置：服务在 8897 起着（norun 即可），池子里至少 1 只票。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9345
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"
LSK = "v4.layout.v1"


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


profile = "/tmp/cdp-t52-%d" % os.getpid()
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

    def click_at(x, y):
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": x, "y": y,
                 "button": "left", "clickCount": 1})
        time.sleep(0.35)

    def click(sel):
        xy = rect(sel)
        if not xy: sys.exit("点不到 " + sel)
        click_at(xy[0], xy[1])

    def load(w, h):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#tbody .row').length"): break
            time.sleep(0.2)
        time.sleep(0.6)

    def shot(path):
        import base64
        r = call("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        print("SHOT %s %d" % (path, os.path.getsize(path)))

    call("Page.enable"); call("Runtime.enable")
    load(1280, 672)

    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-40s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    # 表头 / 行 / --cols 三处必须同宽，不然列会错位（这是最容易漏的一条）
    HEAD = "document.querySelectorAll('#thead > div').length"
    # 只看第一行：全局数会把 3 只票的格子加起来（第一版就是这么红的）
    CELLS = "((document.querySelector('#tbody .row')||{children:[]}).children||[]).length"
    NG = "document.documentElement.style.getPropertyValue('--cols').trim().split(/\\s+/).length"
    KEYS = "Array.prototype.map.call(document.querySelectorAll('#thead > div[data-k]'),function(e){return e.getAttribute('data-k')})"

    n_pool = (api("/api/pool") or {}).get("n") or 0
    print("池子 %d 只" % n_pool)

    # ---- 1) 1280 首开：自动紧凑 ----
    chk("1280 首开自动藏 4 列（表头 14+1）", ev(HEAD), 15)
    chk("行也是 14+1 格", ev(CELLS), 15)
    chk("--cols 15 段", ev(NG), 15)
    chk("藏的是 zg/zd/s30/hold",
        ev("['zg','zd','s30','hold'].filter(function(k){return %s.indexOf(k)<0}).length" % KEYS), 4)
    chk("可见列里还有 板块/成交·换手·量比",
        ev("['ind','vt'].filter(function(k){return %s.indexOf(k)>=0}).length" % KEYS), 2)

    shot("web/v4/v4-t52-compact-1280.png")

    # ---- 2) 设置页读数与勾选态 ----
    ev("document.querySelector('.tab[data-v=\"set\"]').click()")
    time.sleep(0.6)
    chk("设置页显示 当前 14 / 18 列", ev("(document.getElementById('s-colnow')||{}).textContent"), "当前 14 / 18 列，合计 830px")
    chk("18 个开关都在", ev("document.querySelectorAll('#s-cols input.cv').length"), 18)
    chk("4 个是未勾状态", ev("document.querySelectorAll('#s-cols input.cv:not(:checked)').length"), 4)
    chk("藏了的行有 off 样式", ev("document.querySelectorAll('#s-cols .crow.off').length"), 4)
    chk("紧凑集写进了 localStorage",
        ev("(function(){try{var o=JSON.parse(localStorage.getItem('%s')||'{}');"
           "return Object.keys(o.hide||{}).sort().join(',');}catch(e){return 'ERR'}})()" % LSK),
        "hold,s30,zd,zg")

    shot("web/v4/v4-t52-set-1280.png")

    # ---- 3) 一键显示全部 ----
    click("#s-allcol")
    time.sleep(0.5)
    chk("显示全部后表头 18+1", ev(HEAD), 19)
    chk("行 18+1 格", ev(CELLS), 19)
    chk("--cols 19 段", ev(NG), 19)
    chk("读数变 18 / 18", ev("(document.getElementById('s-colnow')||{}).textContent"), "当前 18 / 18 列，合计 1028px")

    # ---- 4) 单独关一列 ----
    ev("(function(){var e=document.querySelector('#s-cols input.cv[data-k=\"ind\"]');"
       "e.checked=false;e.dispatchEvent(new Event('change',{bubbles:true}));})()")
    time.sleep(0.5)
    chk("关掉板块后表头 17+1", ev(HEAD), 18)
    chk("行同步 17+1", ev(CELLS), 18)
    chk("表头里没有 ind", ev("%s.indexOf('ind')" % KEYS), -1)
    chk("hide 只记 ind",
        ev("(function(){var o=JSON.parse(localStorage.getItem('%s')||'{}');"
           "return Object.keys(o.hide||{}).sort().join(',');})()" % LSK), "ind")

    # ---- 5) 刷新后记得 ----
    load(1280, 672)
    chk("重载后仍 17+1（记住选择）", ev(HEAD), 18)
    chk("重载后 ind 仍不在表头", ev("%s.indexOf('ind')" % KEYS), -1)

    # ---- 6) 回紧凑集 ----
    ev("document.querySelector('.tab[data-v=\"set\"]').click()")
    time.sleep(0.5)
    click("#s-compact")
    time.sleep(0.5)
    chk("紧凑按钮回到 14+1", ev(HEAD), 15)
    # 紧凑集的定义是 zg/zd/s30/hold，ind 不在其中——点它等于把上一段手工关掉的 ind 恢复回来
    chk("紧凑集按定义重设（ind 回来）", ev("%s.indexOf('ind')" % KEYS), 11)

    # ---- 7) 宽屏首开不该自动藏 ----
    ev("localStorage.removeItem('%s')" % LSK)
    load(1440, 900)
    chk("1440 首开 18 列全在", ev(HEAD), 19)

    ok_n = sum(1 for x in res if x)
    print("\n%d 通过 / %d 失败" % (ok_n, len(res) - ok_n))
    sys.exit(0 if ok_n == len(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
