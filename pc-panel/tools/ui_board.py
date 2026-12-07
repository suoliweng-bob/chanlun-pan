#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-19 板块成分联动验证（点板块展开成分、点成分进个股 lite 态）。

    python3 tools/ui_board.py
前置：服务已在 8897 起着。

验什么：
  1. 点行能展开、再点能收起，且只有一个板块展开
  2. 成分数与 view.json 的 c 一致（不是页面自己编的）
  3. 成分按涨幅降序（停牌的沉底）
  4. 点成分股进个股工作区，判定栏说清"不在池子里"，不装出判定
  5. lite 态下周期按钮只剩日线可用（没有 60 分数据就别给按钮）
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9337
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1#board"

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

profile = "/tmp/cdp-bd-%d" % os.getpid()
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
        if r["result"].get("exceptionDetails"):
            print("JS 异常:", r["result"]["exceptionDetails"].get("text"))
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#bd-rows .rowb').length"): break
        time.sleep(0.2)
    time.sleep(0.6)

    res = []
    def chk(name, got, want):
        ok = got == want
        res.append((name, ok, got, want))
        print("%s  %-34s got=%r want=%r" % ("PASS" if ok else "FAIL", name, got, want))

    chk("板块行渲染", ev("document.querySelectorAll('#bd-rows .rowb').length > 100"), True)
    chk("初始无展开带", ev("document.querySelectorAll('#bd-rows .bw').length"), 0)

    # 点第一行
    first = ev("document.querySelector('#bd-rows .rowb').getAttribute('data-b')")
    print("首个板块:", first)
    ev("document.querySelector('#bd-rows .rowb').click()")
    time.sleep(0.4)
    chk("展开带出现", ev("document.querySelectorAll('#bd-rows .bw').length"), 1)
    time.sleep(1.6)      # 等 /api/bcomps 回来
    n_bc = ev("document.querySelectorAll('#bd-rows .bw .bc').length")
    print("成分格数:", n_bc)
    chk("成分格 > 0", n_bc > 0, True)

    # 与接口对齐
    api = json.loads(urllib.request.urlopen(
        "http://127.0.0.1:8897/api/bcomps?b=" + urllib.request.quote(first), timeout=15).read().decode())
    chk("成分数与接口一致", n_bc, api["n"])
    chk("接口成分数 > 0", api["n"] > 0, True)

    # 降序：取有价的前 10 个涨幅
    desc = ev("""(function(){
      var a=[], els=document.querySelectorAll('#bd-rows .bw .bc');
      for (var i=0;i<els.length;i++){
        var t=els[i].querySelector('.p').textContent;
        if (t && t.indexOf('%')>0) a.push(parseFloat(t));
      }
      var ok=true;
      for (var j=1;j<a.length;j++) if (a[j] > a[j-1] + 0.001) ok=false;
      return {n:a.length, ok:ok, head:a.slice(0,3)};
    })()""")
    print("涨幅序列:", desc)
    chk("成分按涨幅降序", (desc or {}).get("ok"), True)

    # 再点收起
    ev("document.querySelector('#bd-rows .rowb').click()")
    time.sleep(0.3)
    chk("再点收起", ev("document.querySelectorAll('#bd-rows .bw').length"), 0)

    # 展开后点一个成分股
    ev("document.querySelector('#bd-rows .rowb').click()")
    time.sleep(0.5)
    code = ev("(document.querySelector('#bd-rows .bw .bc')||{}).getAttribute ? document.querySelector('#bd-rows .bw .bc').getAttribute('data-code') : ''")
    print("点开成分:", code)
    ev("document.querySelector('#bd-rows .bw .bc').click()")
    time.sleep(2.2)
    chk("进个股工作区", ev("document.querySelector('.tab.on').getAttribute('data-v')"), "detail")
    chk("顶部就是这只票", ev("document.getElementById('d-code').textContent"), code)
    chk("判定栏说明不在池子",
        "不在今日池子" in (ev("document.getElementById('d-judge').textContent") or ""), True)
    chk("只有日线可点", ev("""(function(){
      var pb=document.querySelectorAll('#view-detail .pbtn'), on=[];
      for (var i=0;i<pb.length;i++) if (!pb[i].disabled) on.push(pb[i].getAttribute('data-p'));
      return on.join(',');
    })()"""), "day")
    chk("六档表已藏", ev("document.querySelector('#view-detail .sixbox').hidden"), True)
    # lite 态留哪几块，按名字断，不按块数断。早先写"只留 1 块"，
    # 后来「今日资金」被定成行情属性、lite 也要留，块数变 2 而页面是对的——
    # 断个数会在每次调整留白策略时假报警，断名字才说得清"该留的留着、该藏的藏了"。
    chk("价位栏已藏（lite 只留 判定 + 今日资金）", ev("""(function(){
      var s=document.querySelectorAll('#view-detail .dright .sec'), a=[];
      for (var i=0;i<s.length;i++) if (!s[i].hidden){
        var h4=s[i].querySelector('h4'); a.push(h4?h4.textContent.trim():'?');
      }
      return a.join(',');
    })()"""), "判定,今日资金")

    # 个股 → 板块（FR-154 的另一半）：detail 顶部有"所属板块"，点了要跳过去并展开
    ev("window.__bd.open('600519','贵州茅台')")
    time.sleep(1.6)
    chk("详情页显示所属板块", ev("document.getElementById('d-ind').hidden"), False)
    # 不再断言"就是 食品饮料"：个股 ind 走东财 f127（申万级别，如「白酒Ⅱ」），
    # 板块清单走 board.json（「白酒Ⅲ」「食品饮料」），两套名字会随上游改，绑死等于给自己埋雷。
    # 这里只保证两件事：名字非空、点下去真能落到一个板块上（跳转断链才是 bug）。
    IND = ev("document.getElementById('d-ind').getAttribute('data-ind')")
    chk("所属板块名非空", bool(IND), True)
    ev("document.getElementById('d-ind').click()")
    time.sleep(2.2)
    chk("跳到板块工作区", ev("document.querySelector('.tab.on').getAttribute('data-v')"), "board")
    EXP = ev("window.__bd.state().exp")
    print("行业 %r → 板块 %r" % (IND, EXP))
    chk("该板块已展开", bool(EXP), True)

    # 靠下的大板块也要滚到眼前（不然点完像没反应）
    ev("window.__bd.openBoardOf('IT服务Ⅲ')")
    time.sleep(2.4)
    box = ev("""(function(){
      var r=document.querySelector('#bd-rows .rowb[data-b="IT服务Ⅲ"]');
      if(!r) return null;
      var b=r.getBoundingClientRect();
      return {top:Math.round(b.top), h:Math.round(window.innerHeight), n:document.querySelectorAll('#bd-rows .bw .bc').length};
    })()""")
    print("IT服务Ⅲ 位置:", box)
    chk("大板块滚进可视区", bool(box) and 0 <= box["top"] < box["h"], True)
    chk("114 只成分全展开", (box or {}).get("n"), 114)

    # 回到池子里的票，lite 态要复原
    ev("document.querySelector('.tab[data-v=\"watch\"]').click()")
    time.sleep(0.6)
    pool = ev("(document.querySelector('#tbody .row')||{getAttribute:function(){return ''}}).getAttribute('data-code')")
    print("池子票:", pool)
    ev("""(function(){var r=document.querySelector('#tbody .row'); if(r) r.click();})()""")
    time.sleep(0.4)
    ev("document.querySelector('.tab[data-v=\"detail\"]').click()")
    time.sleep(1.6)
    chk("回池子票六档表复原", ev("document.querySelector('#view-detail .sixbox').hidden"), False)
    chk("六档表有内容", ev("document.querySelector('#sixtab').children.length > 0"), True)
    chk("周期按钮全恢复", ev("""(function(){
      var pb=document.querySelectorAll('#view-detail .pbtn'), n=0;
      for (var i=0;i<pb.length;i++) if (!pb[i].disabled) n++;
      return n;
    })()"""), 5)

    # #board/<板块名> 直达：收藏夹/截图/贴给人看都能用
    # 只改 hash 不会重新 boot，必须真刷新一次
    call("Page.navigate", {"url": "http://127.0.0.1:8897/v4/index.html?nosse=1#board/%E9%A3%9F%E5%93%81%E9%A5%AE%E6%96%99"})
    time.sleep(0.3)
    call("Page.reload", {"ignoreCache": False})
    t1 = time.time()
    while time.time() - t1 < 25:
        if ev("document.querySelectorAll('#bd-rows .bw .bc').length"): break
        time.sleep(0.3)
    time.sleep(0.3)
    chk("直达链接自动展开该板块", ev("window.__bd.state().exp"), "食品饮料")
    chk("直达后成分已就位", ev("document.querySelectorAll('#bd-rows .bw .bc').length"), 43)

    bad = [r for r in res if not r[1]]
    print("\n%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    p.terminate()
