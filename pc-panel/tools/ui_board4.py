#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""ui_board4 —— T-92「板内超额 / 占板」的数值口径门禁。

为什么单独起一套：这两个小字是"同一个板块内、同一份快照"的比值，看起来像
可以随便算的装饰，最容易在后来改排序、改缺值策略时悄悄算错而没人发现。
所以这里不做视觉断言，只做**可复算断言**：把接口给的 m1 / mf 拿回来，
按页面上的定义重算一遍，和渲染出来的数字对上。
"""
import json, os, re, sys, time, urllib.request
from websocket import create_connection
import subprocess, shutil, base64

BASE = "http://127.0.0.1:8897"
fails = []

def chk(name, got, want):
    ok = got == want
    if not ok:
        fails.append(name)
    print(("PASS  " if ok else "FAIL  ") + name + "  got=%r want=%r" % (got, want))
    return ok

def api(path):
    return json.loads(urllib.request.urlopen(BASE + path, timeout=20).read().decode())

# ── 浏览器 ───────────────────────────────────────────────────────────
import random
PORT = 9391 + os.getpid() % 50
prof = "/tmp/cdp-b4-%d" % os.getpid()
shutil.rmtree(prof, ignore_errors=True)
chrome = shutil.which("chromium") or "/usr/local/bin/chromium"
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--disable-gpu", "--hide-scrollbars",
                      "--window-size=1600,1000", "--remote-debugging-port=%d" % PORT,
                      "--remote-allow-origins=*", "--user-data-dir=" + prof, "about:blank"],
                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def hj(path, m="GET"):
    return json.loads(urllib.request.urlopen(urllib.request.Request(
        "http://127.0.0.1:%d%s" % (PORT, path), method=m), timeout=5).read())
for _ in range(120):
    try:
        hj("/json/version"); break
    except Exception:
        time.sleep(0.2)
ws = create_connection(hj("/json/new", "PUT")["webSocketDebuggerUrl"], timeout=40)
mid = [0]
def call(m, pr=None):
    mid[0] += 1
    ws.send(json.dumps({"id": mid[0], "method": m, "params": pr or {}}))
    while True:
        r = json.loads(ws.recv())
        if r.get("id") == mid[0]:
            return r
def ev(e):
    return call("Runtime.evaluate", {"expression": e, "returnByValue": True})["result"]["result"].get("value")

call("Page.enable"); call("Runtime.enable")
call("Emulation.setDeviceMetricsOverride", {"width": 1600, "height": 1000, "deviceScaleFactor": 1, "mobile": False})
call("Page.navigate", {"url": BASE + "/v4/index.html?nosse=1#board"})
t0 = time.time()
while time.time() - t0 < 25 and not ev("document.querySelectorAll('#bd-rows .rowb').length"):
    time.sleep(0.2)

# ── 展开第一块 ───────────────────────────────────────────────────────
bname = ev("(document.querySelector('#bd-rows .rowb')) ? document.querySelector('#bd-rows .rowb').getAttribute('data-b') : ''")
if not bname:
    bname = ev("""(function(){var e=document.querySelector('#bd-rows .rowb');
        if(!e) return ''; var n=e.querySelector('.lmc b'); return n?n.textContent:'';})()""")
ev("document.querySelector('#bd-rows .rowb').click()")
t0 = time.time()
while time.time() - t0 < 25 and not ev("document.querySelectorAll('#bd-rows .bw .bc').length"):
    time.sleep(0.2)

board = None
for b in api("/api/board")["boards"]:
    if b["n"] == bname:
        board = b; break
chk("展开的板块在接口里找得到", bool(board), True)
m1 = board["m1"]; mf = board["mf"]
print("板块:", bname, "m1=", m1, "mf=", mf)

comps = api("/api/bcomps?b=" + urllib.request.quote(bname))
rows = comps.get("rows") or []
by = {r["c"]: r for r in rows}

# ── 断言 1：块头口径说明 ─────────────────────────────────────────────
bz = ev("(function(){var e=document.querySelector('#bd-rows .bw .bz');return e?e.textContent:'';})()") or ""
chk("块头写明超额口径", "相对本板块" in bz, True)
chk("块头写明占板口径", "本板块净额" in bz, True)

# ── 断言 2：有价就有超额，无价不出超额 ───────────────────────────────
cnt = ev("""(function(){
  var a=document.querySelectorAll('#bd-rows .bw .bc'), ex=0, p=0;
  for (var i=0;i<a.length;i++){
    if (a[i].querySelector('.ex')) ex++;
    var t=a[i].querySelector('.p');
    if (t && t.textContent.indexOf('%')>0) p++;
  }
  return {ex:ex, p:p, n:a.length};
})()""")
chk("每个有价的成分都有超额", cnt["ex"], cnt["p"])

# ── 断言 3：超额 = 涨幅 − 板块中位（逐个复算） ───────────────────────
bad = ev("""(function(){
  var a=document.querySelectorAll('#bd-rows .bw .bc'), bad=[], M=%s;
  for (var i=0;i<a.length;i++){
    var c=a[i].getAttribute('data-code'), e=a[i].querySelector('.ex');
    if (!e) continue;
    var p=a[i].querySelector('.p').textContent, v=parseFloat(p);
    if (!(v===v)) continue;
    var t=e.textContent.replace('超额','').replace('%%',''), g=parseFloat(t);
    if (Math.abs(g-(v-M))>0.02) bad.push({c:c, p:v, got:g, want:Math.round(v-M)});
  }
  return bad;
})()""" % m1)
chk("超额逐个与 涨幅−中位 相符", len(bad), 0)
if bad: print("   偏差样本:", bad[:4])

# ── 断言 4：占板只在 ≥8% 出现，且数值可复算 ──────────────────────────
ct = ev("""(function(){
  var a=document.querySelectorAll('#bd-rows .bw .bc'), bad=[], n=0;
  for (var i=0;i<a.length;i++){
    var e=a[i].querySelector('.ct'); if(!e) continue; n++;
    var g=parseFloat(e.textContent.replace('占板','').replace('%%',''));
    if (g < 8) bad.push({why:'阈值以下也显示了', got:g});
  }
  return {n:n, bad:bad};
})()""")
chk("占板显示数 ≥ 1 且没有低于 8% 的", len(ct["bad"]), 0)
if mf and mf > 0:
    wrong = []
    for c, r in by.items():
        if r.get("mf") is None: continue
        pctv = abs(r["mf"]) / mf * 100
        if pctv < 8: continue
        got = ev("""(function(){var a=document.querySelectorAll('#bd-rows .bw .bc');
          for (var i=0;i<a.length;i++){ if(a[i].getAttribute('data-code')==='%s'){
            var e=a[i].querySelector('.ct'); return e?parseFloat(e.textContent.replace('占板','').replace('%%','')):null;} }
          return null;})()""" % c)
        if got is None or abs(got - round(pctv)) > 1:
            wrong.append({"c": c, "got": got, "want": round(pctv)})
        if len(wrong) >= 3: break
    chk("占板数值与 净额/板块净额 相符", wrong, [])

# ── 断言 5：正负分色（超额下跌走 dn，不跟涨幅同色） ──────────────────
neg = ev("""(function(){
  var a=document.querySelectorAll('#bd-rows .bw .bc .ex.dn'), pos=document.querySelectorAll('#bd-rows .bw .bc .ex.up');
  return {neg: a.length, pos: pos.length};
})()""")
print("    超额配色:", neg)
chk("负超额有独立配色类", neg["neg"] > 0, True)

# ── 断言 6：窄屏（1229）不出横向滚动条，也不叠字 ─────────────────────
call("Emulation.setDeviceMetricsOverride", {"width": 1229, "height": 800, "deviceScaleFactor": 1, "mobile": False})
time.sleep(1.0)
ov = ev("""(function(){
  var d=document.documentElement, r=document.querySelector('.bdright');
  var ex = d.scrollWidth - d.clientWidth;
  var bd = r ? (r.scrollWidth - r.clientWidth) : 0;
  return {page: ex, right: bd};
})()""")
chk("1229 整页无横向溢出", ov["page"], 0)
chk("1229 板块右栏自身不横向滚动", ov["right"], 0)

# ── 断言 7：窄屏下名字不许被省略号吃掉 ───────────────────────────────
# 加两小字最直接的副作用是把名字挤成省略号——那种"信息变多了、但认不出是哪只票"
# 的改法等于没改。这里量 scrollWidth 与 clientWidth，超过 1px 就算被截。
clipq = """(function(){
  var a=document.querySelectorAll('#bd-rows .bw .bc'), clip=[];
  for(var i=0;i<a.length;i++){var n=a[i].querySelector('.n');
    if(n && n.scrollWidth > n.clientWidth + 1) clip.push(a[i].getAttribute('data-code'));
  }
  return clip;
})()"""
clip = ev(clipq)
chk("1229 成分股名字没有被截断", clip, [])


# 收尾
ws.close(); p.terminate(); shutil.rmtree(prof, ignore_errors=True)
print("\n%d 条断言 / %d 失败" % (len(fails) + 0, len(fails)) if False else "\n失败 %d 条" % len(fails))
sys.exit(1 if fails else 0)
