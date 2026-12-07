#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""12.7 资金榜增量：10 日迷你柱 / 距20线 / 10 日内首次上榜的「新」标。

    python3 tools/ui_money2.py
前置：服务在 8897 起着（norun 即可），只读包内 assets。

验什么（都拿接口当真值）：
  1. 表头 14 列，含「距20线」「10日」，且不再有「额占比」
  2. SVG 数量 = 接口里 sp 非空的行数（不是每行都画）
  3. 首行 SVG 的 rect 数 = 该行 sp 的长度；sp 全正时全部是红柱（#E04B4B）
  4. 「新」标数量 = 接口 n5==1 的行数（新不等于"所有票"）
  5. 点「10日」表头不动（数组列不参与排序）；点「距20线」按 m20 重排
  6. 1280 下不横向溢出
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9381
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    return json.loads(urllib.request.urlopen(API + path, timeout=20).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-mny2-%d" % os.getpid()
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
        if not xy: sys.exit("点不到 %s[%d]" % (sel, idx))
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.5)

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
        print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    d = api("/api/money?seg=today&win=1")
    rows = d.get("rows") or []
    print("== 当日榜 %d 只 / %s" % (len(rows), d.get("date")))
    load("#money")

    heads = ev("(function(){var a=[],h=document.querySelectorAll('#mhead > div');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()")
    chk("表头 14 列", len(heads), 14)
    chk("含「距20线」", "距20线" in heads, True)
    chk("含「10日」", "10日" in heads, True)
    chk("不再有「额占比」", ("额占比" in heads), False)

    # SVG 与「新」都跟接口对得上，不是页面自己撒的
    n_sp = len([r for r in rows if r.get("sp")])
    n_badge = len([r for r in rows if r.get("n5")])
    n_new = len([r for r in rows if r.get("n5") == 1])
    chk("SVG 数 = sp 非空行数", ev("document.querySelectorAll('#mbody svg.sp').length"), n_sp)
    chk("次数徽章数 = n5 非空行数", ev("document.querySelectorAll('#mbody .nm .tiny').length"), n_badge)
    chk("徽章是灰底（不抢金色）", ev(
        "(function(){var e=document.querySelector('#mbody .nm .tiny');"
        "return e?e.className.indexOf('g')>=0:false;})()"), True)
    chk("1 次写成「新」", ev(
        "(function(){var a=document.querySelectorAll('#mbody .nm .tiny'),t=0;"
        "for(var i=0;i<a.length;i++)if(a[i].textContent==='新')t++;return t;})()"), n_new)

    # 首行 sp 长度与柱数一致，颜色按方向
    r0 = rows[0]
    chk("首行柱数 = sp 长度", ev("document.querySelectorAll('#mbody .mrow')[0]"
        ".querySelectorAll('svg.sp rect').length"), len(r0["sp"]))
    if r0["sp"] and min(r0["sp"]) >= 0:
        fills = ev("(function(){var a=[],r=document.querySelectorAll('#mbody .mrow')[0]"
                   ".querySelectorAll('svg.sp rect');for(var i=0;i<r.length;i++)a.push(r[i].getAttribute('fill'));"
                   "return a.filter(function(x,i,arr){return arr.indexOf(x)===i;});})()")
        chk("全正 sp 只有红柱", fills, ["#E04B4B"])

    # 数组列不排序：点「10日」首行不变
    first = ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent")
    click("#mhead > div[data-k='sp']")   # 数组列，点了不该动
    chk("点「10日」不重排", ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent"), first)

    # 数值列排序：点「距20线」→ 首行应是接口 m20 最大者
    top = max(rows, key=lambda r: (r.get("m20") if r.get("m20") is not None else -1e9))
    click("#mhead > div[data-k='m20']")
    chk("点「距20线」按 m20 降序", ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent"), top["c"])

    chk("说明写了「不是连续 10 天」",
        "不是连续 10 天" in (ev("document.getElementById('mnote').textContent") or ""), True)
    # T-77：席位当日化——榜单日期必须等于本地最新扫描文件那天，且 10 日史里含今天
    import glob
    files = sorted(glob.glob("/home/user/Doubao/chats/38454381042666754/pc-panel/data/lhb/*.json"))
    if files:
        nm = os.path.basename(files[-1])[:8]
        want = nm[:4] + "-" + nm[4:6] + "-" + nm[6:]
        chk("资金榜日期 = 当日扫描文件日期", d.get("date"), want)
        chk("页头也写这一天", want in (ev("document.getElementById('minfo').textContent") or ""), True)
        daydoc = json.load(open(files[-1], encoding="utf-8"))
        c0 = rows[0]["c"]
        if c0 in (daydoc.get("stocks") or {}) and rows[0].get("sp"):
            chk("10 日史含今天（刚上榜的票不能算 0 次）",
                rows[0]["sp"][-1], round(daydoc["stocks"][c0].get("net") or 0, 2))

    chk("1280 下不横向溢出",
        ev("document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1"), True)

    ok = sum(1 for x in res if x)
    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), ok, len(res) - ok))
    if ok != len(res): sys.exit(1)
finally:
    if ws: ws.close()
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
