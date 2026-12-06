#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-12 联动耗时量化：把两条验收指标从"空头"变成可复跑的数字。

    python3 tools/ui_perf.py
前置：服务已在 8897 起着。chromium 需要能起 headless。

量的三段：
  1. 行切换（↑↓）       —— 验收指标「< 200ms」
  2. 周期切换（1~5）     —— 同一档，换 K 线重画的开销
  3. 刷新链路（version → shell → rows → 界面）—— 验收指标「< 300ms」
     注意这段只含本地：三个请求 + 渲染。服务端算多久看 journal 的 cost 段，
     SSE 多久推一次是服务端节奏，不该混进来一起背这个指标。

为什么不用 --virtual-time-budget：
  那个模式下 performance.now() 不推进（之前踩过），测出来全是 0。
  这里让页面按真实时间跑，等 DOM 出来再测。

阈值取"P50 达标 + 最慢一次不超 2 倍"：单次测量会被偶尔的 GC/调度尖刺带偏，
只看 max 会变成噪声测试，只看均值又会放过偶发卡顿。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9338
PAGE = "http://127.0.0.1:8897/v4/index.html?nosse=1"
LIMIT_SWITCH = 200.0
LIMIT_REFRESH = 300.0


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


profile = "/tmp/cdp-perf-%d" % os.getpid()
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

    def ev(expr, await_promise=False):
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True,
                                      "awaitPromise": await_promise})
        if r["result"].get("exceptionDetails"):
            d = r["result"]["exceptionDetails"]
            print("JS 异常:", d.get("exception", {}).get("description") or d.get("text"))
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": PAGE})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(1.0)

    res = []
    def chk(name, ok, detail=""):
        res.append((name, ok, detail))
        print("%s  %-38s %s" % ("PASS" if ok else "FAIL", name, detail))

    rows = ev("document.querySelectorAll('#tbody .row').length") or 0
    print("池子行数:", rows)
    if rows < 2:
        sys.exit("池子不足 2 行，切换测试没有意义")

    # ---- 1. 行切换：键盘 ↑↓ 走的是 document keydown → select() → 右栏重画 ----
    # 连按 10 次，每次都量 dispatchEvent 的同步耗时（keydown 处理完 = 界面已改完）
    seq = """(function(){
      var out=[], el=document.querySelector('#tbody .row');
      for (var i=0;i<10;i++){
        var t0=performance.now();
        document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}));
        out.push(Math.round((performance.now()-t0)*10)/10);
      }
      return out;
    })()"""
    sw = ev(seq) or []
    sw_sorted = sorted(sw)
    p50 = sw_sorted[len(sw_sorted)//2] if sw_sorted else -1
    mx = max(sw) if sw else -1
    print("行切换耗时:", sw)
    chk("行切换 P50 < %.0fms" % LIMIT_SWITCH, 0 <= p50 < LIMIT_SWITCH, "P50=%sms" % p50)
    chk("行切换最慢 < %.0fms" % (LIMIT_SWITCH * 2), 0 <= mx < LIMIT_SWITCH * 2, "max=%sms" % mx)

    # 选中行必须真的变了——只快不动等于没切
    head = ev("""(function(){
      var rows=document.querySelectorAll('#tbody .row'), i, sel=null;
      for (i=0;i<rows.length;i++) if (rows[i].classList.contains('sel')) sel=i;
      return sel;
    })()""")
    chk("选中行已移动（> 0）", (head or 0) > 0, "sel=%s" % head)

    # ---- 1b. 端到端：按一下 ↓，到右栏真的画出新图 ----
    # 上面那 0.6ms 只是"行变蓝 + 卡片重画"。K 线是异步取的，用户看到的是更慢那一步。
    # 所以慢速再切 4 次（每次等 0.4s，避免连按互相打断），读 PERF.row。
    e2e = []
    for _ in range(4):
        ev("document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}))")
        time.sleep(0.45)
        v = ev("window.__perf && window.__perf.get().row")
        if v is not None: e2e.append(v)
    print("行切换端到端（含 K 线到图）:", e2e)
    chk("端到端 P50 < %.0fms" % LIMIT_SWITCH,
        bool(e2e) and sorted(e2e)[len(e2e)//2] < LIMIT_SWITCH,
        "P50=%sms" % (sorted(e2e)[len(e2e)//2] if e2e else "-"))
    chk("端到端最慢 < %.0fms" % (LIMIT_SWITCH * 2),
        bool(e2e) and max(e2e) < LIMIT_SWITCH * 2, "max=%sms" % (max(e2e) if e2e else "-"))

    # ---- 2. 周期切换：只有个股页有周期按钮，切过去再按数字键 ----
    ev("document.querySelector('.tab[data-v=\\\"detail\\\"]') && document.querySelector('.tab[data-v=\\\"detail\\\"]').click()")
    time.sleep(1.5)
    per = ev("""(function(){
      var out=[];
      for (var i=0;i<6;i++){
        var k = String(1 + (i % 5));
        var t0=performance.now();
        document.dispatchEvent(new KeyboardEvent('keydown',{key:k,bubbles:true}));
        out.push(Math.round((performance.now()-t0)*10)/10);
      }
      return out;
    })()""") or []
    pp50 = sorted(per)[len(per)//2] if per else -1
    pmx = max(per) if per else -1
    print("周期切换耗时:", per)
    chk("周期切换 P50 < %.0fms" % LIMIT_SWITCH, 0 <= pp50 < LIMIT_SWITCH, "P50=%sms" % pp50)
    chk("周期切换最慢 < %.0fms" % (LIMIT_SWITCH * 2), 0 <= pmx < LIMIT_SWITCH * 2, "max=%sms" % pmx)

    # ---- 3. 刷新链路：version → shell → rows → 渲染 ----
    # 直接调 refreshAll() 会绕开 SSE 计时（PERF_T0 为 null），得到"纯本地链路"的数字
    ev("window.__perf.refresh()", await_promise=True)
    time.sleep(0.3)
    perf = ev("window.__perf && window.__perf.get()")
    print("__perf:", perf)
    allms = (perf or {}).get("all")
    chk("刷新链路 < %.0fms" % LIMIT_REFRESH, allms is not None and allms < LIMIT_REFRESH,
        "all=%sms" % allms)

    # 连跑 3 次看稳定性（第二次起有 HTTP 缓存/热路径，应该不离谱）
    vals = []
    for _ in range(3):
        ev("window.__perf.refresh()", await_promise=True)
        time.sleep(0.15)
        v = (ev("window.__perf && window.__perf.get().all"))
        if v is not None: vals.append(v)
    print("刷新链路重复测量:", vals)
    chk("刷新链路 3 次都达标", len(vals) == 3 and all(v < LIMIT_REFRESH for v in vals),
        "max=%sms" % (max(vals) if vals else "-"))

    # 埋点必须存在，否则上面几条是在拿 None 比较
    chk("埋点 __perf 存在", ev("!!window.__perf"), True)

    print()
    bad = [r for r in res if not r[1]]
    print("%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    try: ws.close()
    except Exception: pass
    p.terminate()
    try: p.wait(timeout=5)
    except Exception: p.kill()
    shutil.rmtree(profile, ignore_errors=True)
