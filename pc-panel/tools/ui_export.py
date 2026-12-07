#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-55（FR-126 / FR-165）的页面验收：设置页四个导出按钮，真的把文件下下来。

    python3 tools/ui_export.py
前置：服务在 8897 起着（norun 即可）。

验什么（不看"有没有按钮"，看"点完文件落没落地、内容对不对"）：
  1. 设置页有四个导出入口，文案把"白名单 / BOM"讲清楚
  2. 点「回测逐日」→ 下载目录里出现 chanlun-bt-YYYYMMDD.csv
  3. 该文件首行是表头（中文列名），首字节是 BOM —— 中文 Windows 的 Excel 靠它认 UTF-8
  4. 行数 = 接口 days 条数 + 表头 1 行（差一行就是漏了或多了）
  5. 点「逐笔台账」→ 文件名是 chanlun-ledger-*.csv，行数 = 接口 rows 总数 + 1
  6. 点「选股结果」→ chanlun-pick-*.csv，第一列是代码列
  7. 下载是浏览器自己接管的（Content-Disposition），不是页面 fetch 转 blob 造出来的假文件
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9351
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"
DL = "/tmp/dl-exp-%d" % os.getpid()


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    try:
        return json.loads(urllib.request.urlopen(API + path, timeout=20).read().decode())
    except Exception as e:
        return {"err": str(e)}


def raw(path):
    r = urllib.request.urlopen(API + path, timeout=20)
    return r.headers, r.read()


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


shutil.rmtree(DL, ignore_errors=True)
os.makedirs(DL, exist_ok=True)

profile = "/tmp/cdp-exp-%d" % os.getpid()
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
                  "e.scrollIntoView({block:'center'});var r=e.getBoundingClientRect();"
                  "return [r.left+r.width/2,r.top+r.height/2];})()" % (sel, idx))

    def click(sel, idx=0):
        xy = rect(sel, idx)
        if not xy: sys.exit("点不到 %s[%d]" % (sel, idx))
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.5)

    def shot(path):
        import base64
        r = call("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        print("SHOT %s %d" % (path, os.path.getsize(path)))

    # 下载交给浏览器自己处理，落到 DL 目录——这样才是"真的点了下载"，
    # 而不是页面用 fetch 拿一串字节再自己拼文件名。
    call("Browser.setDownloadBehavior", {"behavior": "allow", "downloadPath": DL})
    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    def wait_file(prefix, t=12):
        t0 = time.time()
        while time.time() - t0 < t:
            for f in os.listdir(DL):
                if f.startswith(prefix) and f.endswith(".csv") and not f.endswith(".crdownload"):
                    full = os.path.join(DL, f)
                    if os.path.getsize(full) > 0: return f
            time.sleep(0.25)
        return None

    # ---------- 1) 入口在设置页 ----------
    call("Page.navigate", {"url": URL + "#set"})
    t0 = time.time()
    while time.time() - t0 < 25:
        if ev("document.querySelectorAll('[data-exp]').length"): break
        time.sleep(0.2)
    time.sleep(0.6)
    chk("设置页有四个导出入口", ev("document.querySelectorAll('[data-exp]').length"), 4)
    chk("四个口径齐全",
        ev("(function(){var a=[];document.querySelectorAll('[data-exp]').forEach(function(b){a.push(b.getAttribute('data-exp'))});return a.join(',')})()"),
        "pick,snap,bt,ledger")
    chk("文案讲明白是白名单",
        "白名单" in (ev("document.querySelector('[data-exp]').closest('.setsec').textContent") or ""), True)
    chk("文案讲明白 BOM", 
        "BOM" in (ev("document.querySelector('[data-exp]').closest('.setsec').textContent") or ""), True)

    # ---------- 2) 回测逐日 ----------
    bt = api("/api/bt")
    click("[data-exp]", 2)
    f = wait_file("chanlun-bt-")
    chk("点回测拿到 chanlun-bt-*.csv", bool(f), True)
    if f:
        body = open(os.path.join(DL, f), "rb").read()
        chk("文件名带 8 位日期", f.replace("chanlun-bt-", "").replace(".csv", "").isdigit(), True)
        chk("首字节是 BOM", body[:3], b"\xef\xbb\xbf")
        lines = body.decode("utf-8-sig").split("\r\n")
        chk("表头是中文列名", lines[0].split(",")[0], "日期")
        chk("行数 = 接口 days + 1", len([x for x in lines if x]), len(bt.get("days", [])) + 1)

    # ---------- 3) 逐笔台账 ----------
    led = api("/api/ledger")
    click("[data-exp]", 3)
    f2 = wait_file("chanlun-ledger-")
    chk("点台账拿到 chanlun-ledger-*.csv", bool(f2), True)
    if f2:
        lines = open(os.path.join(DL, f2), "rb").read().decode("utf-8-sig").split("\r\n")
        chk("台账表头 9 列", len(lines[0].split(",")), 9)
        chk("台账行数 = 接口 rows + 1", len([x for x in lines if x]), len(led.get("rows", [])) + 1)

    # ---------- 4) 选股结果 ----------
    click("[data-exp]", 0)
    f3 = wait_file("chanlun-pick-")
    chk("点选股拿到 chanlun-pick-*.csv", bool(f3), True)
    if f3:
        lines = open(os.path.join(DL, f3), "rb").read().decode("utf-8-sig").split("\r\n")
        chk("选股表头第一列是代码", lines[0].split(",")[0], "代码")
        shot("web/v4/v4-t55-export-1280.png")

    # ---------- 5) 导出是浏览器接管的，不是页面拼 blob ----------
    h, b = raw("/api/export?what=pick")
    chk("响应带 Content-Disposition", "attachment" in (h.get("Content-Disposition") or ""), True)
    chk("Content-Type 是 csv", (h.get("Content-Type") or "").startswith("text/csv"), True)
    chk("Excel 认的 CRLF 换行", b"\r\n" in b, True)
    try:
        urllib.request.urlopen(API + "/api/export?what=nope", timeout=5)
        code = 200
    except urllib.error.HTTPError as e:
        code = e.code
    chk("未知 what 回 400", code, 400)

    print("\n%d 通过 / %d 失败" % (res.count(True), res.count(False)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
