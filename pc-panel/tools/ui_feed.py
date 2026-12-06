#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""数据新鲜度上屏：/api/shell 的 feed 分级到底有没有显示出来。

    python3 tools/ui_feed.py
前置：服务已在 8897 起着。

背景：Runner 早就在算"屏幕上这份数据是不是当前的"（周末 / 未开盘 / 盘中滞后 / 今天没取到），
但前端只用了 feed 里的 quote/kline/ann 三个源名字段，level 和 msg 一直烂在接口里。
更糟的是那份 msg 是在 Runner 里算完写进 view.json 的，跑完就冻住：
周日跑的一轮写死"非交易日（周末）"，周一凌晨打开还显示这句。
所以这一版改了两处：Serve 请求时重算 + 状态栏显示。这个脚本验的是"显示"这一半。

当前时段是 info（凌晨未开盘）时只能验 info 分支；warn 分支的着色靠 api_check 的静态断言
（.chip.stale / lv === "warn"）兜。凌晨测不了盘中滞后，不硬造。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9339
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"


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


shell = json.loads(urllib.request.urlopen("http://127.0.0.1:8897/api/shell", timeout=10).read().decode())
feed = shell.get("feed") or {}
msg, level = feed.get("msg") or "", feed.get("level") or ""
print("接口 feed:", json.dumps({"level": level, "msg": msg, "age": feed.get("age")}, ensure_ascii=False))

profile = "/tmp/cdp-feed-%d" % os.getpid()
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
        print("%s  %-40s got=%r want=%r" % ("PASS" if okk else "FAIL", name, got, want))

    chk("状态栏 feed 可见", ev("(function(){var e=document.getElementById('feed');return !!e && !e.hidden;})()"), True)
    chk("文案与接口 feed.msg 一致", ev("document.getElementById('feed').textContent"), msg)
    chk("级别 class 与接口一致", ev("document.getElementById('feed').className"), "feed " + level)
    chk("info 时不误报 stale", ev("document.getElementById('qchip').classList.contains('stale')"),
        level == "warn")
    chk("hover 有完整说明", ev("document.getElementById('feed').getAttribute('title')"), msg)
    # 1280 宽下不能被顶出状态栏：右边界要落在视口内
    inside = ev("""(function(){
      var e=document.getElementById('feed').getBoundingClientRect();
      return e.right <= window.innerWidth && e.width > 20;
    })()""")
    chk("1280 宽不溢出状态栏", inside, True)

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
