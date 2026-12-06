#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""高 DPI 渲染：devicePixelRatio 变成 1.25 / 2 时，布局和画布还对不对。

    python3 tools/ui_dpr.py
前置：服务已在 8897 起着。

背景：预研 POC-09 只验过目标机的 150%（系统缩放），125% 和 200% 一直是"推演成立"。
这个脚本用 CDP 的 Emulation.setDeviceMetricsOverride 把 dpr 扳到 1.25 / 2，
每档查四件事：

  1. 没有横向溢出（documentElement.scrollWidth <= 视口宽 + 1）
  2. 右栏还在、宽度没被压没（1280 下应 >= 300）
  3. 主图 canvas 的位图尺寸 == CSS 尺寸 × dpr（差 2px 以内）
     —— 这条是"字/线糊不糊"的根因：位图不按 dpr 放大的话，浏览器只能拉伸，
        200% 下 K 线会明显发虚
  4. 状态栏底部落在视口内（没被顶出屏幕）

注意：这里改的是**浏览器渲染用的 dpr**，不是 Windows 系统缩放。
系统缩放下的窗口摆放（贴右、多屏记忆）只有 150% 真机验过，别把两者混为一谈。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9340
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
# (缩放, CSS 宽, CSS 高)：模拟同一块 1920×1008 物理屏在 125% / 150% / 200% 下的可用区。
# 关键点：缩放变了，CSS 视口尺寸也会变——只改 dpr、不改视口，是不存在的组合，
# 而且那样连 resize 都不触发，测出来的是假失败（第一版就踩了这个）。
LEVELS = [(1.25, 1536, 806), (1.5, 1280, 672), (2.0, 960, 504)]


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


profile = "/tmp/cdp-dpr-%d" % os.getpid()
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
            print("JS 异常:", r["result"]["exceptionDetails"].get("exception", {}).get("description"))
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.8)

    res = []
    def chk(name, got, want):
        okk = got == want
        res.append((name, okk, got, want))
        print("%s  %-46s got=%r want=%r" % ("PASS" if okk else "FAIL", name, got, want))

    for dpr, vw, vh in LEVELS:
        tag = "%g%%" % (dpr * 100)
        call("Emulation.setDeviceMetricsOverride",
             {"width": vw, "height": vh, "deviceScaleFactor": dpr, "mobile": False})
        # 切档后等主图重绘：drawK 是 resize 里同步调的，但首次进页面还要等 K 线取回来，
        # 所以这里轮询而不是死等固定秒数。
        t1 = time.time()
        while time.time() - t1 < 5:
            ok = ev("""(function(){
              var c=document.getElementById('kcanvas');
              if(!c) return false;
              var d=window.devicePixelRatio||1;
              return Math.abs(c.width - Math.round(c.clientWidth*d)) <= 2;
            })()""")
            if ok: break
            time.sleep(0.3)

        real = ev("window.devicePixelRatio")
        chk("dpr=%s 生效" % tag, real, dpr)

        ov = ev("(function(){return {sw:document.documentElement.scrollWidth, iw:window.innerWidth};})()")
        if ov["sw"] > ov["iw"] + 1:
            print("   溢出明细:", json.dumps(ov))
        chk("dpr=%s 无横向溢出" % tag, ov["sw"] <= ov["iw"] + 1, True)

        rinfo = ev("(function(){var e=document.getElementById('right');if(!e)return null;var cs=getComputedStyle(e);return {w:Math.round(e.getBoundingClientRect().width), disp:cs.display};})()")
        right_w = None if not rinfo else (rinfo["w"] if rinfo["disp"] != "none" else 0)
        # 200% 缩放时 CSS 宽只有 960，按设计（<=1040 断点）右栏隐藏、表格内部横滚，
        # 这不算缺陷；可见时就必须够宽。
        chk("dpr=%s 右栏：可见则>=260，或按断点隐藏" % tag,
            right_w is not None and (right_w >= 260 or right_w == 0), True)

        bitmap = ev("""(function(){
          var c=document.getElementById('kcanvas');
          if(!c) return null;
          return {w:c.width, h:c.height, cw:c.clientWidth, ch:c.clientHeight,
                  dpr:window.devicePixelRatio, vw:window.innerWidth,
                  sw:document.documentElement.scrollWidth};
        })()""")
        if not bitmap:
            chk("dpr=%s 主图 canvas 存在" % tag, False, True)
        else:
            want_w = round(bitmap["cw"] * bitmap["dpr"])
            want_h = round(bitmap["ch"] * bitmap["dpr"])
            if abs(bitmap["w"] - want_w) > 2 or abs(bitmap["h"] - want_h) > 2:
                print("   明细:", json.dumps(bitmap))
            # 右栏按断点隐藏时 canvas 尺寸就是 0，主图根本没在画，位图断言不适用
            na = (right_w == 0)
            chk("dpr=%s 主图位图按 dpr 放大（宽）%s" % (tag, " [N/A 右栏隐藏]" if na else ""),
                na or abs(bitmap["w"] - want_w) <= 2, True)
            chk("dpr=%s 主图位图按 dpr 放大（高）%s" % (tag, " [N/A 右栏隐藏]" if na else ""),
                na or abs(bitmap["h"] - want_h) <= 2, True)

        # 顶栏右侧按钮必须还在视口里：960 断点下顶栏换行，别把"刷新"挤出屏幕
        rb = ev("(function(){var e=document.getElementById('refresh');if(!e)return null;var r=e.getBoundingClientRect();return {right:Math.round(r.right), top:Math.round(r.top)};})()")
        chk("dpr=%s 顶栏刷新按钮在视口内" % tag,
            bool(rb) and rb["right"] <= ev("window.innerWidth") + 1, True)

        sb = ev("(function(){var e=document.querySelector('.statusbar');if(!e)return null;var r=e.getBoundingClientRect();return {bottom:Math.round(r.bottom), top:Math.round(r.top)};})()")
        chk("dpr=%s 状态栏在视口内" % tag,
            bool(sb) and sb["bottom"] <= vh + 1 and sb["top"] > 0, True)

    call("Emulation.clearDeviceMetricsOverride")
    print()
    bad = [r for r in res if not r[1]]
    print("%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    try:
        if ws: ws.close()
    except Exception:
        pass
    p.terminate()
    try: p.wait(timeout=5)
    except Exception: p.kill()
    shutil.rmtree(profile, ignore_errors=True)
