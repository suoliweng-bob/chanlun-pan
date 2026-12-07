#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-69 的页面验收：K 线成交量副图（「量」开关 + 三处同步）。

    python3 tools/ui_kvol.py
前置：服务在 8897 起着（norun 即可）。个股页走 lite 路径（/api/kline），
不依赖今日池子里有没有票，收盘后也能跑。

验什么：
  1. 按钮在、默认开着（KVOL 默认 true）、按钮是金框 on 态
  2. 个股页量区真有柱子（拿画布底部像素数，不靠"看起来有"）
  3. 点「量」→ 关掉：存量柱消失、价格区变高、localStorage 记成 0
  4. 再点 → 回来：柱子重新出现
  5. 刷新页面后还是关着的（开关要记住，不能每次重开）
  6. 矮窗口（500 高）仍然画得出来 —— 降级是矮不是没了
  7. /api/kline 的每根 bar 带 v，且是正数（前端画柱全靠它，没 v 就是一条平线）
"""
import json, os, shutil, subprocess, sys, time, urllib.request

from websocket import create_connection

PORT = 9377
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html"

res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-40s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


def http_json(path):
    return json.loads(urllib.request.urlopen("http://127.0.0.1:%d%s" % (PORT, path), timeout=5).read())


def api(path):
    return json.loads(urllib.request.urlopen(API + path, timeout=20).read().decode("utf-8"))


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


# 量区底部像素里"有颜色"的个数。dc 高、量区 52px 在底边 padB=18 之前
VOLPIX = """(function(){
  var cv = document.getElementById('dcanvas');
  if (!cv || !cv.width) return -1;
  var dpr = cv.width / (cv.clientWidth || 1);
  if (!dpr || dpr <= 0) return -2;
  var y1 = cv.height - Math.round(6*dpr);
  var y0 = cv.height - Math.round(40*dpr);          // 只看量柱那一段，避开时间轴字
  var d = cv.getContext('2d').getImageData(0, y0, cv.width, y1-y0).data;
  var n = 0;
  for (var i=0;i<d.length;i+=4){
    if (d[i+3] > 20 && (d[i] > 90 || d[i+1] > 90)) n++;
  }
  return n;
})()"""

profile = "/tmp/cdp-kvol-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1600,950", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
try:
    # ---------- 1. 数据层：k 序列必须带量 ----------
    k = api("/api/kline/300017?p=day&n=140")
    bars = k.get("bars") or []
    chk("kline 有 bar", len(bars) > 30, True)
    chk("每根 bar 带 v", all("v" in b for b in bars[:30]), True)
    chk("v 是正数", all((b.get("v") or 0) > 0 for b in bars[:30]), True)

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
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:60])
        return r["result"]["result"].get("value")

    def open_detail():
        call("Page.navigate", {"url": BASE + "#detail"})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("!!window.__bd"):
                break
            time.sleep(0.3)
        ev("window.__bd.open('300017','网宿科技')")
        t0 = time.time()
        while time.time() - t0 < 25:
            if (ev("(document.getElementById('d-name')||{}).textContent") or "") == "网宿科技":
                break
            time.sleep(0.3)
        time.sleep(1.6)

    open_detail()

    chk("页面上有「量」按钮", ev("!!document.getElementById('kvol')"), True)
    chk("按钮默认是 on 态", ev("document.getElementById('kvol').classList.contains('on')"), True)
    chk("按钮有 title 说明", len(ev("(document.getElementById('kvol')||{}).title") or "") > 6, True)

    on_pix = ev(VOLPIX)
    chk("量区画出了柱子（像素>2000）", isinstance(on_pix, int) and on_pix > 2000, True)

    h_on = ev("document.getElementById('dcanvas').clientHeight")
    ev("document.getElementById('kvol').click()")
    time.sleep(1.4)
    # 关掉后那块地方变成价格区的底部，只剩几根影线穿过去；用相对量比，
    # 写死绝对阈值会被不同屏高坑到（实测 on 14418 / off 168）
    off_pix = ev(VOLPIX)
    chk("关掉后量柱基本消失", isinstance(off_pix, int) and off_pix < on_pix*0.1, True)
    chk("关掉后按钮不再 on", ev("document.getElementById('kvol').classList.contains('on')"), False)
    chk("关掉后 localStorage 记 0", ev("localStorage.getItem('v4.kvol')"), "0")
    chk("画布尺寸没被开关改动（还是同高）",
        ev("document.getElementById('dcanvas').clientHeight"), h_on)

    ev("document.getElementById('kvol').click()")
    time.sleep(1.0)
    back_pix = ev(VOLPIX)
    chk("再点回来柱子又出现", isinstance(back_pix, int) and back_pix > on_pix*0.6, True)
    chk("localStorage 记 1", ev("localStorage.getItem('v4.kvol')"), "1")

    # ---------- 记住开关 ----------
    ev("document.getElementById('kvol').click()")     # 关
    time.sleep(0.6)
    chk("关闭态已存", ev("localStorage.getItem('v4.kvol')"), "0")
    open_detail()                                      # 重开页面（同 profile，localStorage 还在）
    chk("重开后仍是关着的", ev("document.getElementById('kvol').classList.contains('on')"), False)
    chk("重开后量柱依然没有",
        (lambda x: isinstance(x, int) and x < max(200, on_pix*0.1))(ev(VOLPIX)), True)

    ev("document.getElementById('kvol').click()")      # 恢复默认，别把脏状态留给后面的测试
    time.sleep(0.6)

    # ---------- 矮窗口：降级但不消失 ----------
    call("Emulation.setDeviceMetricsOverride",
         {"width": 1400, "height": 500, "deviceScaleFactor": 1, "mobile": False})
    time.sleep(1.2)
    ev("window.dispatchEvent(new Event('resize'))")
    time.sleep(1.2)
    h2 = ev("document.getElementById('dcanvas').clientHeight")
    chk("矮窗口画布还在", isinstance(h2, int) and h2 > 100, True)
    chk("矮窗口量柱仍在（26px 档）",
        (lambda x: isinstance(x, int) and x > 120)(ev(VOLPIX)), True)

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
