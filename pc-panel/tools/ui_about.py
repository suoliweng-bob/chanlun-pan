#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""E11（版本号体系）的页面验收：产品版本 / 数据版本 / 数据日期三个数分得清。

    python3 tools/ui_about.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 顶栏那格写的是「参数」，不是「ver」——它是数据版本号，每轮 +1
  2. 顶栏 chip 的 title 说明它是数据版本（鼠标停上去能看明白）
  3. 设置页有「关于」块
  4. 关于块里产品版本 = shell.app（4.x），且和 /api/version 无关（不是数据版本）
  5. 关于块里数据版本 = shell.v，和顶栏写的是同一个数
  6. 关于块里数据日期 = shell.date
  7. 产品版本形如 4.x.y（三位），数据版本是纯整数 —— 两者形态不同，不会被当成同一个数
  8. 1280 不横向溢出
"""
import base64, json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9359
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def shell():
    return json.loads(urllib.request.urlopen(API + "/api/shell", timeout=40).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-about-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
res = []


def chk(name, got, want):
    ok = got == want
    res.append(ok)
    print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:64] if isinstance(got, str) else got), want))


try:
    if not wait_port():
        sys.exit("CDP 没起来")
    tab = http_json("/json/new", "PUT")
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
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True})
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("!!document.getElementById('ver') && document.getElementById('ver').textContent!=='—'"):
            break
        time.sleep(0.25)
    time.sleep(2.0)

    SH = shell()

    # ---------- 1) 顶栏写的是「参数」 ----------
    chip = ev("(function(){var b=document.getElementById('ver');"
              "return b.parentNode.textContent.replace(/\\s+/g,' ').trim()})()") or ""
    chk("顶栏那格写「参数」", chip.startswith("参数"), True)
    chk("顶栏不再写 ver", "ver" in chip.lower(), False)

    # ---------- 2) title 说明数据版本 ----------
    tip = ev("document.getElementById('ver').parentNode.getAttribute('title')") or ""
    chk("title 说明是数据版本", "数据版本" in tip, True)

    # ---------- 3) 关于块存在 ----------
    chk("设置页有关于块", ev("!!document.getElementById('s-about')"), True)
    about = ev("(document.getElementById('s-about').textContent||'').replace(/\\s+/g,' ')") or ""
    chk("关于块不是「读取中」", "读取中" in about, False)

    # ---------- 4) 产品版本 ----------
    chk("产品版本 = shell.app", re.search(r"PC 端 v(\d+\.\d+\.\d+)", about) is not None, True)
    got_app = (re.search(r"PC 端 v(\d+\.\d+\.\d+)", about) or [None, ""])[1]
    chk("产品版本与接口一致", got_app, SH.get("app"))
    chk("产品版本形如 4.x.y", bool(re.fullmatch(r"4\.\d+\.\d+", got_app or "")), True)

    # ---------- 5) 数据版本 ----------
    top_v = ev("document.getElementById('ver').textContent") or ""
    chk("顶栏数据版本 = v + shell.v", top_v, "v%s" % SH.get("v"))
    chk("关于块数据版本 = 顶栏", ("参数 v%s" % SH.get("v")) in about, True)
    chk("数据版本是纯整数（和产品版本形态不同）", (str(SH.get("v")) or "").isdigit(), True)

    # ---------- 6) 数据日期 ----------
    chk("关于块数据日期 = shell.date", (SH.get("date") or "") in about, True)

    # ---------- 7) 不横向溢出 ----------
    chk("1280 不横向溢出",
        ev("document.documentElement.scrollWidth <= 1280"), True)

    # 设置页整屏留一张图
    ev("(function(){var a=document.querySelector('.tab[data-v=\"set\"]');if(a)a.click()})()")
    time.sleep(0.8)
    ev("document.getElementById('s-about').scrollIntoView({block:'center'})")
    time.sleep(0.4)
    r = call("Page.captureScreenshot", {"format": "png"})
    open("/tmp/_about.png", "wb").write(base64.b64decode(r["result"]["data"]))
    print("截图 /tmp/_about.png")
finally:
    try:
        if ws:
            ws.close()
    except Exception:
        pass
    p.terminate()

print("%d 通过 / %d 失败" % (sum(res), len(res) - sum(res)))
sys.exit(0 if all(res) else 1)
