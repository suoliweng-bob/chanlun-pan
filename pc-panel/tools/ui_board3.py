#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-91 板块表结构完整性门禁（治"整张表塌成一竖条"那类问题）。

    python3 tools/ui_board3.py
前置：服务在 8897 起着（norun 即可）。

为什么单开这一套：
  真机（Windows Edge，1920 屏开 150% → 只有 1229 CSS 宽）上曾经出现每行
  之后的 9 个格子全被吞进「今日中位」那一格，整张表塌成一竖条，
  而同一个文件在 linux chromium 上完全正常。原来那几套门禁只看文字和数值，
  没有一条断言问过"这一行到底有几个格子"——所以坏成那样也是 PASS。
  这里把 DOM 结构本身钉死：格子数、格子宽度、行高一致性、横向是否被裁。

验什么（都拿 /api/board 当真值）：
  1. #bd-rows 子节点 = 15 表头 + 15 × 板块数，一行不多一格不少
  2. .r.lmc / .r.rhy 各 n 个（塌列时这两个会各只剩 1 个）
  3. 每行格子宽度 >= 55px，今天中位格不会被压成一条缝
  4. 行高一致（最大-最小 <= 8px），没有某行被撑高
  5. 1229 / 1600 两个宽度下都不横向溢出、表头 15 列齐全
  6. 页面 HTML 里没有畸形属性（—<="" 之类）
"""
import json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9385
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


profile = "/tmp/cdp-bd3-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1229,700", "--remote-debugging-port=%d" % PORT,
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

    def load(hashv, w=1229, h=700):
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
        print("%s  %-44s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:70] if isinstance(got, str) else got), want))

    d = api("/api/board")
    n = len(d.get("boards") or [])
    print("== 板块 %d 个 / 快照 %s / 资金流 %s" % (n, d.get("date"), d.get("flowDay")))
    if not n:
        sys.exit("/api/board 没有板块数据，先跑产线")

    for W, H in ((1229, 700), (1600, 900)):
        load("#board", W, H)
        tag = "%d" % W

        heads = ev("document.querySelectorAll('#bd-rows .hd').length")
        chk("%s 表头 15 列" % tag, heads, 15)

        total = ev("document.getElementById('bd-rows').childElementCount")
        chk("%s 子节点 = 15 + 15×n" % tag, total, 15 + 15 * n)

        rows = ev("document.querySelectorAll('#bd-rows .rowb').length")
        chk("%s 板块行数 = 接口条数" % tag, rows, n)

        chk("%s 今日中位格 n 个" % tag, ev("document.querySelectorAll('#bd-rows .r.lmc').length"), n)
        chk("%s 资金节奏格 n 个" % tag, ev("document.querySelectorAll('#bd-rows .r.rhy').length"), n)

        # 每行 15 格：从 .rowb 往后数 14 个兄弟，且第 15 个兄弟之前就是下一个 .rowb
        bad = ev("""(function(){
          var rs=document.querySelectorAll('#bd-rows .rowb'),bad=0;
          for(var i=0;i<rs.length;i++){
            var e=rs[i],k=0;
            while(e && k<14){ e=e.nextElementSibling; if(!e) break; if(e.className.indexOf('rowb')>=0) break; k++; }
            if(k<14) bad++;
          }return bad;})()""")
        chk("%s 每行 15 格" % tag, bad, 0)

        # 格子宽度：塌列时 lmc 会被压到几像素
        narrow = ev("""(function(){
          var a=document.querySelectorAll('#bd-rows .r.lmc'),m=1e9;
          for(var i=0;i<a.length;i++){var w=a[i].getBoundingClientRect().width; if(w<m)m=w;}
          return Math.round(m);})()""")
        chk("%s 最窄的今日中位格 >= 55px" % tag, narrow is not None and narrow >= 55, True)

        # 行高只有两档：单行 21px 和「资金节奏」带小字的双行 32px。
        # 塌列时每一行都会变成 10 行往上，distinct 会冒出十几个值——这条就是抓那个的。
        hh = ev("""(function(){
          var rs=document.querySelectorAll('#bd-rows .rowb'),d={},mx=0;
          for(var i=0;i<rs.length;i++){var h=Math.round(rs[i].getBoundingClientRect().height);
            d[h]=1; if(h>mx)mx=h;}
          return {n:Object.keys(d).length, h:Object.keys(d).sort(), max:mx};})()""")
        chk("%s 行高只有两档" % tag, hh and hh["n"] <= 2, True)
        chk("%s 最高行 <= 42px（没被堆成多行）" % tag, hh and hh["max"] <= 42, True)

        # 横向是否被裁：表宽 vs 可视宽
        ow = ev("""(function(){
          var g=document.getElementById('bd-rows'), r=g.parentNode;
          return {gw:Math.round(g.scrollWidth), cw:Math.round(r.clientWidth),
                  sw:Math.round(r.scrollWidth)};})()""")
        chk("%s 板块表不横向溢出" % tag,
            ow and ow["sw"] <= ow["cw"] + 1 and ow["gw"] <= ow["cw"] + 1, True)

        html = ev("document.documentElement.outerHTML.length")
        chk("%s DOM 可序列化" % tag, isinstance(html, int) and html > 1000, True)

    # 畸形属性：塌列那次的直接证据
    load("#board", 1229, 700)
    src = ev("document.getElementById('bd-rows').outerHTML") or ""
    chk("板块表没有畸形属性（—<=\"\"）", src.count('\u2014<=""'), 0)
    chk("板块表没有裸 div 属性（div=\"\")", len(re.findall(r'div=""', src)), 0)

    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), sum(res), len(res) - sum(res)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        ws and ws.close()
    except Exception:
        pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
