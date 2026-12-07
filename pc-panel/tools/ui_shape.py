#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""12.7 板块形态标签 + 轮动落盘：把"今天多热"补成"这是哪一种热"。

    python3 tools/ui_shape.py
前置：服务在 8897 起着（norun 即可），且已经跑过至少一轮（boardhist 才有第一份）。

验什么：
  1. 列头写「涨幅中位」——m1 是 median 不是 mean，写「均涨」等于把口径说错
  2. 行内只标 lead/walk/shrink 三类特异信号，且每行最多 1 个；fade/pick 不进行内
     （一天里 120 个板块都算"回落"，逐行标等于没标）
  3. 行内 chip 的文本与接口码一一对应，数量 = 接口里"第一个码属于行内类"的板块数
  4. 形态判定的阈值与接口自洽：lead 必 zt>=2 且 u<50；walk 必 m1>=1 且 mf<=-3；shrink 必 0<a<=0.9
     —— 这条是防"前端文案对、后端阈值被改"的两边分家
  5. 展开板块能看到 .shp 说明，且说明里的数字来自接口（不是前端另算一份）
  6. /api/board/hist 的 days 与每个板块序列长度对齐，缺日留 null 不插值
  7. 1280 下不横向溢出
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9385
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"
ROWK = {"lead": 1, "walk": 1, "shrink": 1}      # 行内可标
TXT = {"lead": "龙头", "walk": "钱走", "shrink": "缩量", "fade": "回落", "pick": "启动"}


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


profile = "/tmp/cdp-sh-%d" % os.getpid()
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

    def load(hashv, w=1280, h=800):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL + hashv})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#bd-rows .rowb').length"): break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-48s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    d = api("/api/board")
    bs = d.get("boards") or []
    print("== 板块 %d 个 / %s / 带形态码 %d 个" %
          (len(bs), d.get("date"), sum(1 for b in bs if b.get("sh"))))
    load("#board")

    heads = ev("(function(){var a=[],h=document.querySelectorAll('#bd-rows .hd');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()")
    chk("列头写「涨幅中位」", "涨幅中位" in heads, True)
    chk("列头不再写「均涨」", "均涨" in heads, False)

    # 行内 chip：数量、文本、每行最多一个
    want_row = [b for b in bs if (b.get("sh") or []) and (b["sh"][0] in ROWK)]
    chips = ev("(function(){var a=[],c=document.querySelectorAll('#bd-rows .rowb .tiny.k');"
               "for(var i=0;i<c.length;i++)a.push(c[i].textContent.trim());return a;})()")
    chk("行内 chip 数 = 接口行内类板块数", len(chips or []), len(want_row))
    chk("chip 文本都是行内三类", sorted(set(chips or [])) ==
        sorted({TXT[b["sh"][0]] for b in want_row}) if want_row else True, True)
    multi = ev("(function(){var r=document.querySelectorAll('#bd-rows .rowb'),n=0;"
               "for(var i=0;i<r.length;i++)if(r[i].querySelectorAll('.tiny.k').length>1)n++;return n;})()")
    chk("每行最多 1 个 chip", multi, 0)

    # fade/pick 不进行内标
    only_pos = [b["n"] for b in bs if (b.get("sh") or []) and all(x in ("fade", "pick") for x in b["sh"])]
    if only_pos:
        got = ev("(function(){var a=%r,n=0;"
                 "for(var i=0;i<a.length;i++){var r=document.querySelector('#bd-rows .rowb[data-b=\\\"'+a[i]+'\\\"]');"
                 "if(r&&r.querySelectorAll('.tiny.k').length)n++;}return n;})()" % only_pos)
        chk("只有位置标签的板块不进行内 chip", got, 0)
    else:
        chk("只有位置标签的板块不进行内 chip", 0, 0)

    # 阈值自洽：拿接口自己的数复算一遍，任何一条不成立说明后端阈值被改过
    bad = []
    for b in bs:
        for k in (b.get("sh") or []):
            if k == "lead" and not (b.get("zt", 0) >= 2 and (b.get("u") or 0) < 50): bad.append((b["n"], k))
            if k == "walk" and not ((b.get("m1") or 0) >= 1 and b.get("mf") is not None and b["mf"] <= -3): bad.append((b["n"], k))
            if k == "shrink" and not ((b.get("m1") or 0) > 0 and 0 < (b.get("a") or 0) <= 0.9): bad.append((b["n"], k))
            if k == "fade" and not ((b.get("m5") or 0) >= 5 and (b.get("m1") or 0) <= 0): bad.append((b["n"], k))
            if k == "pick" and not ((b.get("m5") or 0) <= 0 and (b.get("m1") or 0) >= 2): bad.append((b["n"], k))
    chk("形态码与阈值自洽", bad, [])

    # 展开一个有形态的板块，说明句要在，且数字来自接口
    tgt = want_row[0] if want_row else (bs[0] if bs else None)
    if tgt:
        ev("window.__bd.toggle(%r)" % tgt["n"])
        t0 = time.time()
        while time.time() - t0 < 20:
            if ev("document.querySelectorAll('#bd-rows .shp').length"): break
            time.sleep(0.3)
        note = ev("(function(){var e=document.querySelector('#bd-rows .shp');return e?e.textContent.trim():'';})()") or ""
        chk("展开有形态说明", bool(note), True)
        # 说明里出现的第一个码要对应中文标签
        k0 = (tgt.get("sh") or [None])[0]
        chk("说明带命中码的中文标签", (TXT.get(k0, "?") in note) if k0 else True, True)
        if k0 == "lead":
            chk("说明里的涨停家数=接口 zt", ("涨停 %d 家" % tgt.get("zt", 0)) in note, True)
            chk("说明里的上涨占比=接口 u", ("只有 %d%% 在涨" % round(tgt.get("u") or 0)) in note, True)

    # 轮动落盘：days 与序列长度必须对齐（缺日留 null，不插值）
    h = api("/api/board/hist?n=5")
    days = h.get("days") or []
    chk("hist 有日期", len(days) >= 1, True)
    chk("hist 天数 <= 请求上限", len(days) <= 5, True)
    badlen = [k for k, v in (h.get("b") or {}).items() if len(v) != len(days)]
    chk("每个板块序列长度 = days", badlen[:3], [])
    chk("hist 板块数 > 100", (h.get("nb") or 0) > 100, True)

    chk("1280 下不横向溢出",
        ev("document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1"), True)

    ok = sum(1 for x in res)
    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), ok, len(res) - ok))
    if ok != len(res): sys.exit(1)
finally:
    if ws: ws.close()
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
