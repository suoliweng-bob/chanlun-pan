#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-68 的页面验收：下一轮倒计时（顶栏「结构 47s」）。

    python3 tools/ui_next.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. /api/version 里有 next，且是整数（-1 表示不自动跑）
  2. SSE 首帧就带 next —— 倒计时不许单开一个接口轮询
  3. 页面有 #qnext chip，说明文字写明"价格是另一条 5 秒通道"
  4. norun 下不显示（NEXT=-1）——不自动跑还挂着倒计时等于骗人
  5. 注入 60 秒：可见、显示 60s、2 秒后自己变少（1 秒 tick 真在跑）
  6. 注入 1800 秒：显示 30:00（盘后 30 分钟也要读得懂）
  7. 注入 0：显示"重算中"，不是"0s"
  8. 注入 -1：隐藏（回到 norun 语义）
"""
import base64, json, os, shutil, subprocess, sys, time, urllib.request

from websocket import create_connection

PORT = 9371
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-40s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


def http_json(path):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path))
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    return json.loads(urllib.request.urlopen(API + path, timeout=10).read().decode("utf-8"))


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-next-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
try:
    # ---------- 1. 接口层 ----------
    v = api("/api/version")
    chk("version 里有 next", "next" in v, True)
    chk("next 是整数", isinstance(v.get("next"), int), True)

    # SSE 首帧必须自带 next：这是"不为一个数字多开轮询"的硬约束
    r = urllib.request.urlopen(API + "/api/stream", timeout=8)
    frame = ""
    for _ in range(12):
        line = r.readline().decode("utf-8", "replace")
        if line.startswith("data:"):
            frame = line[5:].strip()
            break
    r.close()
    chk("SSE 首帧是 JSON", frame.startswith("{"), True)
    try:
        fj = json.loads(frame) if frame else {}
    except Exception:
        fj = {}
    chk("SSE 首帧带 next", "next" in fj, True)
    chk("SSE 的 next 与 version 一致", fj.get("next"), v.get("next"))

    # ---------- 2. 页面层 ----------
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
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:70])
        return r["result"]["result"].get("value")

    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 40:
        if ev("document.querySelectorAll('#tbody .row').length") or 0:
            break
        time.sleep(0.5)
    time.sleep(1.5)

    chk("顶栏有「结构」chip", ev("!!document.getElementById('qnext')"), True)
    title = ev("(document.getElementById('qnext')||{}).title") or ""
    chk("说明写明价格是另一条通道", "5 秒" in title, True)
    chk("测试钩子在", ev("!!(window.__nx && window.__nx.apply)"), True)
    # norun 起的服务：NEXT=-1，倒计时不该挂在那
    VIS = "getComputedStyle(document.getElementById('qnext')).display !== 'none'"
    chk("norun 下不显示", ev(VIS), False)

    def nx_apply(sec, expr=None):
        ev("window.__nx.apply(%d);" % sec)
        time.sleep(0.25)

    def nx_text():
        return ev("(document.getElementById('qnextv')||{}).textContent")

    nx_apply(60)
    chk("注入 60 后可见", ev(VIS), True)
    chk("显示 60s", nx_text(), "60s")

    # 1 秒 tick 真在跑：两秒后要变少（不能是"只渲染一次"）
    time.sleep(2.2)
    t2 = nx_text()
    chk("2 秒后自己变少", t2 in ("58s", "57s", "56s"), True)

    nx_apply(1800)
    chk("1800 秒显示 30:00", nx_text(), "30:00")

    nx_apply(0)
    chk("到点显示「重算中」", nx_text(), "重算中")

    nx_apply(-1)
    chk("不自动跑时隐藏", ev(VIS), False)

    # 3 秒 scanPoll 不该把它从 norun 状态改回来（服务端本来给的就是 -1）
    time.sleep(3.2)
    chk("过一轮轮询仍隐藏", ev(VIS), False)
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
