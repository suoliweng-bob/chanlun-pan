#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SSE 假活与自愈：休眠唤醒后指示灯还会不会一直绿着。

    python3 tools/ui_sse.py
前置：服务已在 8897 起着；本脚本自己开 headless Chromium（CDP 9331）。

注意：这个脚本故意"真断线"——会 kill 掉 8897 上的服务进程，再自己起一个来测重连，
收尾时把自己起的那个也关掉。所以跑完之后 8897 是空的，别把它串在别的脚本中间不加处理。

背景（预研 9 项里最后一条没覆盖的）：机器合盖再打开、网线拔了又插、中间设备把长时间
空闲的连接悄悄丢掉——这几种情况下 TCP 可能已经半死，但浏览器不知道，EventSource
既不触发 onerror 也不重连，页面就变成"绿灯 + 再也不更新"的假活。

根因是服务端保活原来发的是 `: ping` 注释行，浏览器收到注释不触发 onmessage，
前端根本没有"对面还在说话"的依据。所以这一版两处一起改：

  服务端  15 秒保活从 `: ping` 改成 `data: {"ping":1,"v":N,"cycle":M}`
  前端    onmessage 记时间戳 SSE_LAST，看门狗每 5 秒查一次，超过 45 秒（3 个周期）
          就 close + 重连，并把指示灯打成"连接假死·重连中"

本脚本验四件事：
  1) 正常连上：指示灯绿、"实时"
  2) 确实能收到带 data 的心跳（不是注释行）——直接看 CDP 的 Network 事件太重，
     改为断言页面上 SSE_LAST 会自己往前走（只有收到 data 才更新）
  3) 断网：指示灯立刻转"断线重连"（offline 时 EventSource 会 onerror，这条好测）
  4) 假活自愈：不断网，人为把 SSE_LAST 拨到 60 秒前，看门狗应在 10 秒内
     判定假死并重连，重连完成后回到绿"实时"
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9331
URL = "http://127.0.0.1:8897/v4/index.html"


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


JDK = "/home/user/android/jdk-17.0.9+9/bin/java"
PANEL = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
_serve = [None]


def start_serve():
    _serve[0] = subprocess.Popen([JDK, "-cp", "core/out:core/json.jar",
        "com.doubao.chanlun.Serve", ".", "9999", "8897", "norun"], cwd=PANEL,
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    t0 = time.time()
    while time.time() - t0 < 25:
        try:
            urllib.request.urlopen("http://127.0.0.1:8897/api/version", timeout=2).read()
            return True
        except Exception:
            time.sleep(0.4)
    return False


def kill_serve():
    subprocess.run("ps -ef | grep '[c]om.doubao.chanlun.Serve' | awk '{print $2}' | xargs -r kill",
                   shell=True)
    time.sleep(1.5)


def then_wait_unlive(ev):
    t0 = time.time()
    txt = ""
    while time.time() - t0 < 15:
        txt = ev("document.getElementById('live-txt').textContent") or ""
        if txt != "实时": break
        time.sleep(0.3)
    return txt


profile = "/tmp/cdp-sse-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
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
            print("JS 异常:", r["result"]["exceptionDetails"].get("exception", {}).get("description"))
        return r["result"]["result"].get("value")

    res = []
    def chk(name, got, want):
        okk = got == want
        res.append((name, okk, got, want))
        print("%s  %-42s got=%r want=%r" % ("PASS" if okk else "FAIL", name, got, want))

    call("Page.enable"); call("Runtime.enable"); call("Network.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)

    # 1) 连上
    t0 = time.time()
    while time.time() - t0 < 10:
        if ev("document.getElementById('led').className") == "led on": break
        time.sleep(0.2)
    chk("SSE 连上后指示灯为绿", ev("document.getElementById('led').className"), "led on")
    chk("指示灯文案是实时", ev("document.getElementById('live-txt').textContent"), "实时")
    chk("看门狗的计时起点已建立", ev("!!(window.__sse && window.__sse.last > 0)"), True)

    # 2) 心跳确实带 data：等一个 15 秒周期，SSE_LAST 必须往前走
    before = ev("window.__sse.last")
    t0 = time.time()
    advanced = False
    while time.time() - t0 < 25:
        time.sleep(1)
        if ev("window.__sse.last") > before:
            advanced = True; break
    chk("15 秒内收到带 data 的心跳（SSE_LAST 前进）", advanced, True)

    # 3) 真断线：把服务进程停掉。CDP 的 Network.emulateNetworkConditions{offline:true}
    #    对「已经建立好的长连接」不生效（第一版就这么测的，12 秒过去指示灯还是绿的），
    #    只有真的把 socket 关掉，浏览器才会走 onerror。
    kill_serve()
    txt = then_wait_unlive(ev)
    chk("服务停掉后指示灯文案不是实时", txt in ("断线重连…", "连接假死·重连中"), True)
    chk("服务停掉后指示灯不再显示为绿", ev("document.getElementById('led').className"), "led off")
    start_serve()
    t0 = time.time()
    back = False
    while time.time() - t0 < 25:
        if ev("document.getElementById('live-txt').textContent") == "实时":
            back = True; break
        time.sleep(0.5)
    chk("服务回来后自动重连回实时", back, True)

    # 4) 假活自愈：不断网，只把"最后一次收到消息"拨回 60 秒前
    # 不断网，只把「最后一次收到消息」拨到 60 秒前，模拟休眠唤醒后"连接看着还在、其实早死了"
    hits0 = ev("window.__sse.hits") or 0
    ev("window.__sse.last = Date.now() - 60000")
    t0 = time.time()
    while time.time() - t0 < 12:
        if (ev("window.__sse.hits") or 0) > hits0: break
        time.sleep(0.5)
    # 注意 "连接假死·重连中" 只会闪一下（重连成功立刻回绿），所以看计数不看文案
    chk("看门狗把 60 秒无消息判定为假死", (ev("window.__sse.hits") or 0) > hits0, True)
    t0 = time.time()
    heal = False
    while time.time() - t0 < 20:
        if ev("document.getElementById('live-txt').textContent") == "实时":
            heal = True; break
        time.sleep(0.5)
    chk("假死后自己重连回实时", heal, True)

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
    if _serve[0]:
        try: _serve[0].terminate()
        except Exception: pass
