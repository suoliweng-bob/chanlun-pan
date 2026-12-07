#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""12.7 板块工作区增量：5 日涨幅列 / 额环比口径修正 / 热度四项拆解 / 在榜列修复。

    python3 tools/ui_board2.py
前置：服务在 8897 起着（norun 即可）。

验什么（都拿 /api/board 当真值）：
  1. 表头 14 列（T-73 加了「今日中位」），含「5日」「额环比」，不再有「额占比」
  2. 点「5日」表头按 m5 降序，首行 = 接口 m5 最大者
  3. 5 日单元格不截断（scrollWidth <= clientWidth）
  4. 「在榜」列大部分有数字（这批数据接口里 onb 大多有值；全 "—" 说明读错了字段名）
  5. 展开板块后热度四项 = 4 条，百分位 0-100，横条宽度与百分位一致
  6. 1280 下不横向溢出
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9383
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


profile = "/tmp/cdp-bd2-%d" % os.getpid()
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
        print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    d = api("/api/board")
    bs = [b for b in (d.get("boards") or []) if b.get("m5") is not None]
    print("== 板块 %d 个（有 m5 的 %d） / %s" % (len(d.get("boards") or []), len(bs), d.get("date")))
    load("#board")

    heads = ev("(function(){var a=[],h=document.querySelectorAll('#bd-rows .hd');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()")
    chk("表头 15 列", len(heads), 15)   # T-89：净额后插了「资金节奏」
    chk("含「5日」", "5日" in heads, True)
    chk("含「额环比」", "额环比" in heads, True)
    chk("不再有「额占比」", ("额占比" in heads), False)

    # 5 日单元格：数值格式对、不截断
    txt5 = ev("(function(){var r=document.querySelectorAll('#bd-rows .rowb')[0];"
              "if(!r)return null;var e=r.nextElementSibling;"
              "for(var i=0;i<2;i++)e=e.nextElementSibling;   /* 热度 均涨 5日 */"
              "return {t:e.textContent.trim(),sw:e.scrollWidth,cw:e.clientWidth};})()")
    chk("5 日值带 % 号", txt5 and txt5["t"].endswith("%"), True)
    chk("5 日单元格不截断", txt5 and txt5["sw"] <= txt5["cw"] + 1, True)

    # 在榜列：不能整列都是 "—"
    # .rowb 是网格里的一个格子，不是行的容器：往后数 7 个兄弟才是「在榜」
    nb = ev("(function(){var rs=document.querySelectorAll('#bd-rows .rowb'),n=0,t=0;"
            "for(var i=0;i<rs.length;i++){var e=rs[i];for(var k=0;k<7;k++)e=e.nextElementSibling;"
            "if(!e)continue;t++;if(e.textContent.trim()!=='—')n++;}return [n,t];})()")
    chk("在榜列有值的比例 > 80%", nb and nb[1] and nb[0] / float(nb[1]) > 0.8, True)

    # 点「5日」排序：首行应是接口 m5 最大者
    top = max(bs, key=lambda b: b["m5"])
    idx = ev("(function(){var h=document.querySelectorAll('#bd-rows .hd.sortable'),k=-1;"
             "for(var i=0;i<h.length;i++)if(h[i].getAttribute('data-s')==='m5')k=i;return k;})()")
    chk("「5日」表头可排序", idx >= 0, True)
    click("#bd-rows .hd.sortable", idx)
    chk("按 5 日降序首行 = 接口最大", ev(
        "document.querySelectorAll('#bd-rows .rowb')[0].textContent.trim()"), top["n"].strip())

    # 展开一个板块，热度四项要拆成 4 条
    ev("window.__bd.toggle(%r)" % top["n"])
    t0 = time.time()
    while time.time() - t0 < 20:
        if ev("document.querySelectorAll('#bd-rows .cmp .cb').length"): break
        time.sleep(0.3)
    chk("热度四项 = 4 条", ev("document.querySelectorAll('#bd-rows .cmp .cb').length"), 4)
    # 接口给短键（m1/ar/up/zt），页面必须还原成中文——两边对不上就是有一边改了没通知
    NAME = {"m1": "涨幅中位", "ar": "额环比", "up": "上涨占比", "zt": "涨停家数"}
    chk("四项名称与接口 comp 一致", ev(
        "(function(){var a=[],e=document.querySelectorAll('#bd-rows .cmp .cn');"
        "for(var i=0;i<e.length;i++)a.push(e[i].textContent.trim());return a;})()"),
        [NAME.get(c[0], c[0]) for c in (top.get("comp") or [])])
    bad = ev("(function(){var a=document.querySelectorAll('#bd-rows .cmp .cp'),cb=document.querySelectorAll('#bd-rows .cmp .cb'),"
             "n=0;for(var i=0;i<a.length;i++){var p=parseFloat(a[i].textContent);if(!(p>=0&&p<=100))n++;"
             "var w=cb[i].querySelector('.bar i').getBoundingClientRect().width,"
             "bar=cb[i].querySelector('.bar').getBoundingClientRect().width;"
             "if(bar>0&&Math.abs(w/bar*100-p)>3)n++;}return n;})()")
    chk("百分位在 0-100 且条宽对得上", bad, 0)
    chk("1280 下不横向溢出",
        ev("document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1"), True)

    # ---------------- T-89 板块资金节奏（连几天在进 / 单日冲一下） ----------------
    # 这一列的全部价值是"钱是连着几天在进，还是单日冲一下"。所以断言分两层：
    # 接口层先保证 st/sd/sn 与快照天数自洽；页面层再保证文字就是接口那个意思，不是自己另算一套。
    chk("表头含「资金节奏」", "资金节奏" in heads, True)

    sdays = d.get("snap_days") or []
    chk("snap_days 升序", sdays, sorted(sdays))
    chk("snap_n 等于实际天数", d.get("snap_n"), len(sdays))
    # 被判定"内容同于哪天"的日期不能同时又留在保留日里——两边都算就是把同一份数据当两天
    chk("被丢掉的同内容日不在保留日里",
        [x["d"] for x in (d.get("snap_dup") or []) if x["d"] in sdays], [])

    allb = d.get("boards") or []
    bad = []
    for b in allb:
        st, snv = b.get("st"), b.get("sn")
        if st is None or snv is None: bad.append((b["n"], "缺 st/sn")); continue
        if snv != len(sdays): bad.append((b["n"], "sn≠快照天数"))
        if st > snv: bad.append((b["n"], "st>sn"))
        seq = [x for x in (b.get("seq") or []) if x is not None]
        if seq and st and (seq[-1] > 0) != (b.get("sd") > 0): bad.append((b["n"], "sd 与最近一天不同号"))
        if st == 0 and seq: bad.append((b["n"], "有数值却 st=0"))
    chk("每行 st<=sn、sd 与最近一天同号", bad[:3], [])

    chk("节奏格子数 = 板块行数",
        ev("document.querySelectorAll('#bd-rows .rhy').length"),
        ev("document.querySelectorAll('#bd-rows .rowb').length"))

    def rhy(name):
        # .rowb 往后数 10 格才是「资金节奏」（板块/热度/涨幅中位/今日中位/5日/上涨/额环比/涨停/在榜/净额）
        # 板块名里有中文、也可能带引号，一律用 json.dumps 生成 JS 字符串，别让引号撞车
        sel = '#bd-rows .rowb[data-b="' + name.replace('"', '\\"') + '"]'
        return ev("(function(){var r=document.querySelector(" + json.dumps(sel) + ");"
                  "if(!r)return null;var e=r;for(var k=0;k<10;k++)e=e.nextElementSibling;"
                  "if(!e)return null;var q=e.querySelector('b');"
                  "return {t:e.textContent.trim(),b:q?q.textContent.trim():'',tt:e.getAttribute('title')||'',"
                  "sw:e.scrollWidth,cw:e.clientWidth};})()")

    def want_rh(b):
        if not b.get("st"): return "—"
        return ("连%d" % b["st"] if b["st"] >= 2 else "单日") + ("进" if b.get("sd") > 0 else "出")

    big2 = sorted(allb, key=lambda b: abs(b.get("mf") or 0))[0]
    g1 = rhy(big2["n"])
    chk("净额最大板块的节奏文字与接口一致", g1 and g1["b"], want_rh(big2))
    chk("节奏格不截断", g1 and g1["sw"] <= g1["cw"] + 1, True)

    over = [b for b in allb if (b.get("conc") or 0) > 100]
    if over:
        g2 = rhy(over[0]["n"])
        # >100% 不能写成「集中 213%」——最大那只票比板块合计还多，含义是其余票在反向
        chk("集中度 >100% 写「单只超额」", g2 and g2["t"].find("单只超额") >= 0, True)
        chk("集中度 >100% 的说明写清「超过板块合计」",
            g2 and ("超过板块合计" in (g2["tt"] or "")), True)
    midc = [b for b in allb if 60 <= (b.get("conc") or 0) <= 100]
    if midc:
        g3 = rhy(midc[0]["n"])
        chk("集中度 60-100% 显示「集中N%」",
            g3 and ("集中%d%%" % midc[0]["conc"]) in g3["t"], True)

    fd = ev("document.getElementById('bd-flowday').textContent") or ""
    chk("页头写清本机快照天数", ("本机资金快照 %d 天" % len(sdays)) in fd, True)
    if d.get("snap_dup"):
        chk("页头说明被丢掉的快照", ("不当新一天" in fd), True)
    chk("缺快照的板块标 — 而不是 0",
        ev("(function(){var a=document.querySelectorAll('#bd-rows .rhy b'),n=0;"
           "for(var i=0;i<a.length;i++)if(a[i].textContent.trim()==='0')n++;return n;})()"), 0)

    ok = sum(1 for x in res if x)
    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), ok, len(res) - ok))
    if ok != len(res): sys.exit(1)
finally:
    if ws: ws.close()
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
