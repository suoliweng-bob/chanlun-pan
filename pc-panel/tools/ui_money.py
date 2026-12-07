#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-54（E5 + E6）的页面验收：资金观测整页（资金榜 / 席位画像 / 按板块 + 买卖对照表）。

    python3 tools/ui_money.py
前置：服务在 8897 起着（norun 即可）。只读包内 assets，
      不依赖池子、不依赖当天有没有跑过一轮。

验什么（都是"拿接口当真值、跟页面比"）：
  1. 三段各能渲染，行数与接口一致（不是页面自己编的条数）
  2. 买卖对照表的买侧/卖侧条数与接口 b/s 数组一致，合计=各条相加
  3. 排列顺序跟接口一致（按净买降序），点表头能翻成升序
  4. 席位画像：通道席位（机构专用/股通/总部）标 "--"，其余必须有手法标签
  5. 1280 下不横向溢出（12 列 738px + 弹性列，塞不进就说明列宽拼错了）
  6. 按板块点一行能跳到板块工作区并展开该板块（跨页联动不是摆设）
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9349
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    try:
        return json.loads(urllib.request.urlopen(API + path, timeout=15).read().decode())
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


profile = "/tmp/cdp-mny-%d" % os.getpid()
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
                  "e.scrollIntoView({block:'center'});var r=e.getBoundingClientRect();"
                  "return [r.left+r.width/2,r.top+r.height/2];})()" % (sel, idx))

    def click_at(x, y):
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": x, "y": y,
                 "button": "left", "clickCount": 1})
        time.sleep(0.45)

    def click(sel, idx=0):
        xy = rect(sel, idx)
        if not xy: sys.exit("点不到 %s[%d]" % (sel, idx))
        click_at(xy[0], xy[1])

    def shot(path):
        import base64
        r = call("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        print("SHOT %s %d" % (path, os.path.getsize(path)))

    def load(hashv, w=1280, h=672):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL + hashv})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#mbody .mrow').length"): break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-44s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    def rowtext(i):
        return ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[%d];"
                  "return r?r.textContent:''})()" % i)

    NROW = "document.querySelectorAll('#mbody .mrow').length"
    NHEAD = "document.querySelectorAll('#mhead > div').length"
    NBX = "document.querySelectorAll('#mbody .mbx').length"

    # ---------- 1) 当日榜 ----------
    d1 = api("/api/money?seg=today")
    print("== 当日榜（接口 %d 只 / %s）" % (d1.get("n", 0), d1.get("date")))
    load("#money")
    chk("tab 落到资金页", ev("document.querySelector('.tab.on').getAttribute('data-v')"), "money")
    chk("资金榜行数=接口 n", ev(NROW), d1["n"])
    # 12.7：当日榜加了「距20线」「10日」两列 → 14；多日榜仍是 12
    chk("当日榜表头 14 列", ev(NHEAD), 14)
    chk("首行是净买最大的那只（接口顺序）", ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[0];"
        "return r?r.children[0].textContent:''})()"), d1["rows"][0]["c"])
    chk("读数带'盘后'与日期", "盘后" in (ev("document.getElementById('minfo').textContent") or ""), True)
    chk("口径写在页面上（下限）", "下限" in (ev("document.getElementById('mnote').textContent") or ""), True)

    # 列宽必须带单位：写 "58" 而不是 "58px" 时 grid 整行会塌成一列
    chk("--mcols 每段都带单位", ev("(function(){var v=getComputedStyle(document.getElementById('mbody'))"
        ".getPropertyValue('--mcols').trim();"
        "var a=v.split(/\\s+/);var bad=0;for(var i=0;i<a.length;i++){if(!/^[0-9.]+(px|fr|%)$/.test(a[i])&&a[i]!=='auto')bad++;}"
        "return bad})()"), 0)
    chk("1280 下表格不横向溢出",
        ev("(function(){var b=document.getElementById('mbody');return b.scrollWidth<=b.clientWidth+2})()"), True)

    # ---------- 2) 买卖对照（E6 的核心） ----------
    r0 = d1["rows"][0]
    click("#mbody .mrow", 0)
    chk("点行展开买卖对照", ev(NBX), 1)
    chk("买侧条数=接口 b 长度",
        ev("document.querySelectorAll('#mbody .mbx .side')[0].querySelectorAll('tr').length"),
        len(r0["b"]))
    chk("卖侧条数=接口 s 长度",
        ev("document.querySelectorAll('#mbody .mbx .side')[1].querySelectorAll('tr').length"),
        len(r0["s"]))
    # 合计必须真的等于五条相加，不能只是"有个合计字样"
    def wan(v):
        if abs(v) >= 10000: return ("+" if v > 0 else "") + ("%.2f" % (v / 10000.0)) + "亿"
        return ("+" if v > 0 else "") + ("%.0f" % v) + "万"
    sb = sum(float(x[2]) for x in r0["b"])
    ss = sum(float(x[2]) for x in r0["s"])
    chk("买侧合计=各条相加",
        ev("document.querySelectorAll('#mbody .mbx .side .sum')[0].textContent"),
        "合计 " + wan(sb))
    chk("卖侧合计=各条相加",
        ev("document.querySelectorAll('#mbody .mbx .side .sum')[1].textContent"),
        "合计 " + wan(ss))
    chk("买侧首条席位名与接口一致",
        ev("document.querySelectorAll('#mbody .mbx .side')[0].querySelector('tr td').textContent"),
        r0["b"][0][0])
    chk("买卖两边都有'合计'", ev("document.querySelectorAll('#mbody .mbx .sum').length"), 2)
    shot("web/v4/v4-t54-money-1280.png")
    click("#mbody .mrow", 0)
    chk("再点收起", ev(NBX), 0)

    # ---------- 3) 排序 ----------
    net0 = rowtext(0)
    click("#mhead > div[data-k='net']")   # 按 data-k 点，别按列序号：12.7 插了两列，序号会漂
    time.sleep(0.3)
    chk("点净买表头翻成升序", rowtext(0) != net0, True)
    chk("升序后首行是净买最小的",
        ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[0];return r?r.children[0].textContent:''})()"),
        d1["rows"][-1]["c"])

    # ---------- 4) 多日榜 ----------
    d5 = api("/api/money?seg=today&win=5")
    print("== 近 5 日（接口 %d 只）" % d5.get("n", 0))
    click("#mwin .wn", 2)
    time.sleep(0.8)
    chk("切近 5 日行数=接口 n", ev(NROW), d5["n"])
    chk("多日表头 12 列", ev(NHEAD), 12)
    chk("读数带'近 5 个交易日'", "近 5 个交易日" in (ev("document.getElementById('minfo').textContent") or ""), True)
    r5 = d5["rows"][0]
    click("#mbody .mrow", 0)
    chk("多日行能展开逐日明细", ev("document.querySelectorAll('#mbody .mbx').length"), 1)
    chk("逐日天数=接口 d 长度",
        ev("document.querySelectorAll('#mbody .mbx .mday span').length"), len(r5["d"]))
    shot("web/v4/v4-t54-win5-1280.png")

    # ---------- 5) 席位画像 ----------
    ds = api("/api/money?seg=seat")
    print("== 席位画像（接口 %d 个）" % ds.get("n", 0))
    click("#mseg .sg", 1)
    time.sleep(0.9)
    chk("席位列数=接口 n", ev(NROW), ds["n"])
    chk("席位表头 10 列", ev(NHEAD), 10)
    chk("首行是样本量最大的席位",
        ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[0];"
           "return r?r.children[0].textContent:''})()"), ds["rows"][0]["s"])
    chk("窗口按钮在席位段隐藏",
        ev("getComputedStyle(document.getElementById('mwin')).display"), "none")
    # 通道席位必须 "--"：贴标签等于把一堆人的仓位当成一个人的操作
    chan_n = ev("(function(){var rs=document.querySelectorAll('#mbody .mrow'),n=0;"
                "for(var i=0;i<rs.length;i++){if(rs[i].children[1].textContent==='--')n++;}return n})()")
    want_chan = len([x for x in ds["rows"] if x.get("chan")])
    chk("通道席位标 -- 的条数=接口 chan 数", chan_n, want_chan)
    click("#mbody .mrow", 0)
    chk("席位行能展开画像", ev("document.querySelectorAll('#mbody .mbx .mprof').length"), 1)
    chk("席位段 1280 不横向溢出",
        ev("(function(){var b=document.getElementById('mbody');return b.scrollWidth<=b.clientWidth+2})()"), True)
    chk("画像含证据/次日/形状三段",
        ev("(function(){var t=document.querySelector('#mbody .mbx .mprof').textContent;"
           "return (t.indexOf('证据')>=0?1:0)+(t.indexOf('次日')>=0?1:0)+(t.indexOf('形状')>=0?1:0)})()"), 3)
    shot("web/v4/v4-t54-seat-1280.png")

    # ---------- 6) 按板块 + 跨页联动 ----------
    db = api("/api/money?seg=board&win=5")
    print("== 按板块（接口 %d 个）" % db.get("n", 0))
    click("#mseg .sg", 2)
    time.sleep(0.9)
    chk("板块行数=接口 n", ev(NROW), db["n"])
    chk("板块表头 8 列", ev(NHEAD), 8)
    bk0 = db["rows"][0]["bk"]
    chk("首行板块名=接口首行",
        ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[0];"
           "return r?r.children[0].textContent:''})()"), bk0)
    chk("板块段 1280 不横向溢出",
        ev("(function(){var b=document.getElementById('mbody');return b.scrollWidth<=b.clientWidth+2})()"), True)
    click("#mbody .mrow", 0)
    time.sleep(1.8)
    chk("点板块行跳到板块工作区", ev("document.querySelector('.tab.on').getAttribute('data-v')"), "board")
    chk("该板块已展开", ev("(window.__bd&&window.__bd.state)?window.__bd.state().exp:''"), bk0)
    shot("web/v4/v4-t54-board-1280.png")

    # ---------- 7) 冷启动直达（并发竞态） ----------
    # 打开 #money/seat 时 switchView 会先发一次 today，再发一次 seat，两个请求都在路上。
    # 真机上踩过：今天的响应后到，把席位数据盖掉，页面拿当日榜的行去渲染——
    # s 是卖五档数组，join 出来是一长串"机构专用,机,-17586.4;…"，76 只票被当成 76 个席位。
    # 这条断言专门守这个：冷启动直达，等的不是"有没有行"，而是"行数对不对"。
    print("== 冷启动直达 #money/seat（竞态）")
    call("Page.navigate", {"url": "about:blank"})
    time.sleep(0.5)
    call("Page.navigate", {"url": URL + "#money/seat"})
    t0 = time.time()
    while time.time() - t0 < 12:
        if ev(NROW) == ds["n"]: break
        time.sleep(0.3)
    time.sleep(0.6)
    chk("冷启动直达席位段：行数=接口 n", ev(NROW), ds["n"])
    chk("冷启动直达：首列是席位名不是 join 串",
        "," in str(ev("(function(){var r=document.querySelectorAll('#mbody .mrow')[0];"
                      "return r?r.children[0].textContent:''})()") or ""), False)
    chk("冷启动直达：段读数带'个席位'",
        "个席位" in (ev("document.getElementById('minfo').textContent") or ""), True)

    print("== 冷启动直达 #money/board")
    call("Page.navigate", {"url": "about:blank"})
    time.sleep(0.5)
    call("Page.navigate", {"url": URL + "#money/board"})
    t0 = time.time()
    while time.time() - t0 < 12:
        if ev(NROW) == db["n"]: break
        time.sleep(0.3)
    time.sleep(0.6)
    chk("冷启动直达板块段：行数=接口 n", ev(NROW), db["n"])
    chk("冷启动直达：板块读数带'个板块'",
        "个板块" in (ev("document.getElementById('minfo').textContent") or ""), True)

    print("\n%d 通过 / %d 失败" % (res.count(True), res.count(False)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
