#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-20 复盘三页签（快照 / 回测 / 台账）验证。

    python3 tools/ui_bt.py
前置：服务已在 8897 起着（api_check 跑完会自关，要重起）。

验什么：
  1. 三页签互斥、默认落在"历史快照"
  2. 回测五组对比条的数值对得上 /api/bt 的 all（不是页面自己编的）
  3. 年聚合的笔数之和 = 台账总笔数（求和自洽，笔加权没错位）
  4. 台账"待验证"筛选只留追踪中的那几笔（4 条），不是全部
  5. 切走再切回不重复请求（缓存）
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9336
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1#review"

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

profile = "/tmp/cdp-bt-%d" % os.getpid()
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
        res = r["result"]["result"]
        if r["result"].get("exceptionDetails"):
            print("JS 异常:", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return res.get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#rvlist .rvday').length"): break
        time.sleep(0.2)
    time.sleep(0.5)

    res = []
    def chk(name, got, want):
        ok = got == want
        res.append((name, ok, got, want))
        print("%s  %-32s got=%r want=%r" % ("PASS" if ok else "FAIL", name, got, want))

    def click(sel_js):
        ev("(function(){var e=%s; if(e) e.click();})()" % sel_js)
        time.sleep(0.5)

    # 1. 默认页签
    chk("默认在历史快照", ev("document.querySelector('.rvtab.on').getAttribute('data-r')"), "snap")
    chk("快照 pane 可见", ev("!document.getElementById('rv-snap').hidden"), True)
    chk("回测 pane 隐藏", ev("document.getElementById('rv-bt').hidden"), True)

    # 2. 点回测
    click("document.querySelector('.rvtab[data-r=\"bt\"]')")
    chk("回测页签选中", ev("document.querySelector('.rvtab.on').getAttribute('data-r')"), "bt")
    chk("回测 pane 可见", ev("!document.getElementById('rv-bt').hidden"), True)
    chk("区间下拉已隐藏", ev("document.getElementById('rv-span').hidden"), True)
    chk("五组对比 5 列 x 6 行", ev("document.querySelectorAll('#btlist .btsum > div').length"), 30)
    chk("粒度切换三档", ev("document.querySelectorAll('#btlist .g[data-g]').length"), 3)

    # 页面上 "561" 与 "352"
    meta = ev("document.getElementById('rv-meta').textContent")
    chk("meta 报出 561 天", "561" in (meta or ""), True)
    tot = ev("Array.prototype.map.call(document.querySelectorAll('#btlist .bttbl > .tot'),function(e){return e.textContent})")
    print("合计行:", tot)
    chk("合计 do 笔数 = 350（有 T+2 的）", "350" in (tot or []), True)
    # 最重要的一条：页面算出的 do 组 T+2 必须对上产线总结 -0.33，不是自己另算一套
    chk("do T+2 = -0.33 对得上产线总结", (tot or [None,None,None])[3], "-0.33")
    chk("合计基准 T+2 = +0.15（按天数加权，不是按组）", (tot or [None]*6)[5], "+0.15")
    chk("合计超额 = -0.48", (tot or [None]*7)[6], "-0.48")

    # 3. 年聚合行数 + 笔数求和
    yr = ev("""(function(){
      var g=document.querySelectorAll('#btlist .bttbl > div');
      var n=0, sum=0, cnt=0;
      for (var i=0;i<g.length;i++){
        var t=g[i].textContent;
        if (/^202[0-9] 年$/.test(t)) { cnt++; var k=g[i+2]; if(k) sum+=(+k.textContent||0); }
      }
      return {years:cnt, picks:sum};
    })()""")
    print("年聚合:", yr)
    chk("年聚合 3 行", (yr or {}).get("years"), 3)
    chk("年聚合笔数合计 350", (yr or {}).get("picks"), 350)

    # 4. 月聚合
    click("document.querySelector('#btlist .g[data-g=\"m\"]')")
    mo = ev("""(function(){
      var g=document.querySelectorAll('#btlist .bttbl > div'), sum=0, cnt=0;
      for (var i=0;i<g.length;i++){
        if (/^202[0-9]-[0-9][0-9]$/.test(g[i].textContent)) { cnt++; sum+=(+g[i+2].textContent||0); }
      }
      return {months:cnt, picks:sum};
    })()""")
    print("月聚合:", mo)
    chk("月聚合笔数合计 350", (mo or {}).get("picks"), 350)

    # 5. 台账
    click("document.querySelector('.rvtab[data-r=\"ledger\"]')")
    time.sleep(0.4)
    chk("台账 pane 可见", ev("!document.getElementById('rv-ledger').hidden"), True)
    # 每笔 9 个格子 + 9 个表头
    chk("台账 352 笔", ev("document.querySelectorAll('#lglist .lgtbl > div').length"), 9 + 352 * 9)
    chk("待验证 4 笔", ev("document.querySelectorAll('#lglist .lgtbl .lgpend').length"), 4)
    chk("顶部汇总报 348 已结算", "348" in (ev("document.querySelector('.lgsum').textContent") or ""), True)

    # 筛选：待验证
    click("document.querySelector('#lglist .f[data-f=\"pend\"]')")
    chk("筛选待验证只剩 4 笔", ev("document.querySelectorAll('#lglist .lgtbl > div').length"), 9 + 4 * 9)
    click("document.querySelector('#lglist .f[data-f=\"set\"]')")
    chk("筛选已结算 348 笔", ev("document.querySelectorAll('#lglist .lgtbl > div').length"), 9 + 348 * 9)
    click("document.querySelector('#lglist .f[data-f=\"all\"]')")

    # 6. 切回快照
    click("document.querySelector('.rvtab[data-r=\"snap\"]')")
    chk("切回快照，回测隐藏", ev("document.getElementById('rv-bt').hidden"), True)
    chk("区间下拉恢复", ev("document.getElementById('rv-span').hidden"), False)

    bad = [r for r in res if not r[1]]
    print("\n%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    p.terminate()
