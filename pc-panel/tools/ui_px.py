#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-103 价格通道门禁（CDP）。

    python3 tools/ui_px.py
前置：服务已在 8897 起着。

验的是"价格和判定分两条道"这条边界：
  · 价格心跳 3 秒一趟（收盘后自动退避到 60 秒），判定仍按整分钟；
  · 心跳只许改 现价/涨幅/成交额 三格 + 详情页头部那行价，**不许碰买点、结构分、评分**；
  · 推完价要写回内存，否则下一次重渲染会把旧价又画回来；
  · 换了票详情页头部那行价也得跟着心跳走，不能停在上一轮的价。
"""
import json, shutil, subprocess, time, urllib.request
from websocket import create_connection

PORT = 9340
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
OK, BAD = [], []


def a(name, got, want):
    if got == want:
        OK.append(name); print("PASS  %-40s got=%r" % (name, got))
    else:
        BAD.append(name); print("FAIL  %-40s got=%r want=%r" % (name, got, want))


def main():
    edge = shutil.which("chromium") or shutil.which("chromium-browser") or shutil.which("google-chrome")
    if not edge:
        print("SKIP  本机没有 chromium")
        return 0
    p = subprocess.Popen([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                          "--remote-allow-origins=*", "--user-data-dir=/tmp/gate_px",
                          "--remote-debugging-port=%d" % PORT, URL],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    w = None
    try:
        t = None
        for _ in range(80):
            try:
                t = json.load(urllib.request.urlopen("http://127.0.0.1:%d/json/list" % PORT, timeout=3))
                if t: break
            except Exception:
                time.sleep(0.25)
        time.sleep(2.4)
        ws = [x for x in t if x.get("type") == "page"][0]["webSocketDebuggerUrl"]
        w = create_connection(ws, timeout=15)
        cid = [0]

        def ev(js):
            cid[0] += 1
            w.send(json.dumps({"id": cid[0], "method": "Runtime.evaluate",
                               "params": {"expression": js, "awaitPromise": True,
                                          "returnByValue": True}}))
            while True:
                r = json.loads(w.recv())
                if r.get("id") == cid[0]:
                    return r.get("result", {}).get("result", {}).get("value")

        # ① 节拍：盘中 3 秒，收盘后退避到 60 秒——两个值都算对，别写成硬 3000
        ms = ev("window.__quote.state().ms")
        a("价格心跳节拍（3s / 收盘后 60s）", ms in (3000, 60000), True)
        # nosse=1 是截图/断言模式，心跳按设计不启动（画面一直在动，截图和断言都不稳）
        a("nosse 下心跳不启动（截图要静态）", ev("window.__quote.state().timer"), None)

        row0 = ev("(function(){var r=document.querySelector('#tbody .row');return r?r.dataset.code:''})()")
        a("表里有行可取", len(row0 or ""), 6)

        # 记下判定三格的原值，推完价必须一模一样
        before = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var g={};['buy','score','tier','zg','hold'].forEach(function(k){
            var e=r.querySelector('[data-k="'+k+'"]'); if(e) g[k]=e.textContent;
          });
          return JSON.stringify(g);
        })()""" % row0)
        chgpBefore = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var e=r.querySelector('[data-k="chgp"]'); return e?e.textContent:'';
        })()""" % row0)

        # ② 推一笔假价（9.99 / -1.23%），只该动价格两格
        ev("""window.__quote.apply({rows:[{c:"%s",p:9.99,chgp:-1.23,amt:1.5,vr:1.11,turn:2.22}],
              qt:"20261208143500",live:true})""" % row0)
        px = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var e=r.querySelector('[data-k="price"]'); return e?e.textContent:'';
        })()""" % row0)
        a("现价格跟上心跳", px, "9.99")
        cp = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var e=r.querySelector('[data-k="chgp"]'); return e?e.textContent:'';
        })()""" % row0)
        a("涨幅格跟上心跳", cp, "-1.23%")
        cls = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var e=r.querySelector('[data-k="chgp"]'); return e?e.className:'';
        })()""" % row0)
        a("跌了要染绿（class 带 dn）", "dn" in (cls or ""), True)
        a("涨幅确实变了（说明不是没推）", cp != chgpBefore, True)

        # ③ 判定一格都不许动
        after = ev("""(function(){
          var r=document.querySelector('#tbody .row[data-code="%s"]');
          var g={};['buy','score','tier','zg','hold'].forEach(function(k){
            var e=r.querySelector('[data-k="'+k+'"]'); if(e) g[k]=e.textContent;
          });
          return JSON.stringify(g);
        })()""" % row0)
        a("买点/评分/结构分/五价位一格不动", after, before)

        # ④ 写回内存：不写回的话，下一次重渲染（切分组、SSE 到了）会把旧价又画回来
        mem = ev("""(function(){ var a=window.__nt.rows()||[];
          for (var i=0;i<a.length;i++) if (a[i].code==="%s") return Number(a[i].price);
          return -1; })()""" % row0)
        a("心跳价已写回内存（重渲染不会被旧价盖掉）", mem, 9.99)

        # ⑤ 详情页头部那行价跟着心跳走
        ev("(function(){ window.__bd.open('%s',''); })()" % row0)
        time.sleep(2.0)
        ev("""window.__quote.apply({rows:[{c:"%s",p:8.88,chgp:0.55,amt:1.5,vr:1.1,turn:1.1}],
              qt:"20261208143600",live:true})""" % row0)
        dp = ev("document.querySelector('#d-price') ? document.querySelector('#d-price').textContent : ''")
        a("详情页头部价接心跳", "8.88" in (dp or ""), True)

        # ⑥ 行情时点写在「价」那一格，精确到秒
        a("价格写的是行情时点 hh:mm:ss", ev("document.querySelector('#qlive').textContent"), "14:36:00")

        # ⑦ 不认识的代码不许炸（心跳可能取到池外票）
        a("未知代码不抛错", ev("""(function(){try{
              window.__quote.apply({rows:[{c:"999999",p:1.0,chgp:1.0}],qt:"20261208143600",live:true});
              return "ok";}catch(e){return "boom";}})()"""), "ok")
    finally:
        try:
            if w: w.close()
        except Exception:
            pass
        p.terminate()

    print()
    print("%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
    return 1 if BAD else 0


if __name__ == "__main__":
    raise SystemExit(main())
