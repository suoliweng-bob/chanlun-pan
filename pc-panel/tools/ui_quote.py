#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-64 的页面验收：价格心跳（/api/quote + 前端 5 秒一拉）。

    python3 tools/ui_quote.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. /api/quote 正常回价、字段齐、qt 是 14 位行情时点、live 布尔
  2. 同一个 codes 连问两次，第二次 cached=true（3 秒缓存挡得住连点）
  3. codes 为空回 400，不是空 200
  4. 页面顶栏有"价"chip，title 写明 5 秒
  5. **只刷价格三格**：applyQuote 之后现价/涨幅变了，买点/中枢一个字节没动
     ——这是这套分频唯一会出事的地方，等于拿新价套旧判定
  6. #qlive 显示的是行情时点（qt），不是"我们什么时候取的"
  7. ?nosse=1 下心跳不启动（截图/断言不能被画面跳动搅乱）
"""
import base64, json, os, shutil, subprocess, sys, time, urllib.request

from websocket import create_connection

PORT = 9365
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-44s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


def http_json(path):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path))
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path, raw=False):
    req = urllib.request.Request(API + path)
    r = urllib.request.urlopen(req, timeout=10)
    return r.read().decode("utf-8") if raw else json.loads(r.read().decode("utf-8"))


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-quote-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
try:
    # ---------- 1. 接口层 ----------
    pool = api("/api/shell").get("pool") or []
    chk("池子非空（接口要有票可测）", len(pool) > 0, True)

    d1 = api("/api/quote?codes=" + ",".join(pool))
    chk("quote 回来的票数 = 池子", d1.get("n"), len(pool))
    chk("got 有值", d1.get("got", 0) > 0, True)
    row0 = (d1.get("rows") or [{}])[0]
    for k in ("c", "p", "chgp", "amt", "vr", "turn"):
        chk("行字段 %s 在" % k, k in row0, True)
    chk("qt 是 14 位行情时点", len(str(d1.get("qt") or "")), 14)
    chk("live 是布尔", isinstance(d1.get("live"), bool), True)
    chk("首次不是缓存", d1.get("cached"), False)

    d2 = api("/api/quote?codes=" + ",".join(pool))
    chk("3 秒内再问走缓存", d2.get("cached"), True)
    chk("缓存回来的价和首次一致", (d2.get("rows") or [{}])[0].get("p"), row0.get("p"))

    code400 = 0
    try:
        urllib.request.urlopen(API + "/api/quote?codes=", timeout=5)
    except urllib.error.HTTPError as e:
        code400 = e.code
    chk("codes 为空回 400", code400, 400)

    # ---------- 2. 页面层 ----------
    if not wait_port():
        sys.exit("CDP 没起来")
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

    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 40:
        if ev("document.querySelectorAll('#tbody .row').length") or 0:
            break
        time.sleep(0.5)
    time.sleep(1.5)

    chk("顶栏有「价」chip", ev("!!document.getElementById('qtick')"), True)
    chk("chip 说明写明 5 秒", "5 秒" in (ev("(document.getElementById('qtick')||{}).title") or ""), True)
    # 心跳真的自己跑起来了（不是只写了个函数躺在那里）
    chk("心跳已启动", ev("!!(window.__quote && window.__quote.state().on)"), True)
    t0 = time.time()
    while time.time() - t0 < 9:
        if (ev("(document.getElementById('qlive')||{}).textContent") or "—") != "—":
            break
        time.sleep(1)
    chk("6 秒内顶栏出行情时点", len(ev("(document.getElementById('qlive')||{}).textContent") or ""), 8)
    # 盘中 5 秒；收盘后页面自己降到 60 秒（T-64 的省电口径）。断言必须跟着时段走，
    # 否则下午三点以后跑这套会必红一条
    try:
        _d = json.loads(urllib.request.urlopen(
            API + "/api/quote?codes=600519,000001", timeout=15).read().decode("utf-8"))
        _live = bool(_d.get("live"))
    except Exception:
        _live = True
    chk("心跳间隔跟随交易时段", ev("window.__quote.state().ms"), 5000 if _live else 60000)

    # 判定列用"整行去掉价格三格后的 html"来比，不按列索引——列序是用户可自定义的
    SIG = ("(function(){var r=document.querySelector('#tbody .row');if(!r)return null;"
           "var c=r.cloneNode(true);"
           "var ks=c.querySelectorAll('[data-k]');"
           "for(var i=0;i<ks.length;i++)ks[i].parentNode.removeChild(ks[i]);"
           "return c.innerHTML;})()")
    before = ev("(function(){var r=document.querySelector('#tbody .row');if(!r)return null;"
                "return {c:r.getAttribute('data-code'),"
                "p:(r.querySelector('[data-k=price]')||{}).textContent,"
                "g:(r.querySelector('[data-k=chgp]')||{}).textContent};})()")
    sig0 = ev(SIG)
    chk("拿到首行快照", bool(before), True)

    # 塞一笔明显不同的价：只该动价格两格，判定列必须原样
    ev("window.__quote.apply({rows:[{c:%r,p:99.99,chgp:8.88,amt:9.99,vr:3.33,turn:2.22}],"
       "qt:'20261207145958'});" % (before["c"] if before else ""))
    time.sleep(0.4)
    after = ev("(function(){var r=document.querySelector('#tbody .row');if(!r)return null;"
               "return {p:(r.querySelector('[data-k=price]')||{}).textContent,"
               "g:(r.querySelector('[data-k=chgp]')||{}).textContent,"
               "cls:(r.querySelector('[data-k=price]')||{}).className,"
               "live:(document.getElementById('qlive')||{}).textContent};})()")
    chk("现价被改成 99.99", after.get("p"), "99.99")
    chk("涨幅被改成 +8.88%", after.get("g"), "+8.88%")
    chk("价格格带上 up 类（颜色跟着变）", "up" in (after.get("cls") or ""), True)
    chk("#qlive 显示行情时点 14:59:58", after.get("live"), "14:59:58")
    chk("价格三格以外整行没动", ev(SIG), sig0)

    # ---------- 3. 截图/无头不该起心跳 ----------
    call("Page.navigate", {"url": BASE + "?nosse=1"})
    t0 = time.time()
    while time.time() - t0 < 40:
        if ev("document.querySelectorAll('#tbody .row').length") or 0:
            break
        time.sleep(0.5)
    time.sleep(1.0)
    chk("nosse 下心跳没启动", ev("!!(window.__quote && window.__quote.state().on)"), False)

    call("Page.captureScreenshot", {"format": "png"})
    print("完成")
finally:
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
