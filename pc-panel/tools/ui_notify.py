#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""提醒（桌面通知）逻辑验证：首帧不炸、新票才弹、同票不重复。"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9335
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

profile = "/tmp/cdp-nt-%d" % os.getpid()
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
    def ev(expr):
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True, "awaitPromise": True})
        res = r["result"]
        if res.get("exceptionDetails"):
            return "ERR:" + json.dumps(res["exceptionDetails"].get("exception", {}).get("description", ""), ensure_ascii=False)
        return res["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.8)

    res = []
    def chk(name, ok, extra=""):
        res.append(ok); print("%s  %-30s %s" % ("PASS" if ok else "FAIL", name, extra))

    # 1. 页面无致命错误
    chk("页面有 3 行", ev("document.querySelectorAll('#tbody .row').length") == 3)
    chk("铃铛按钮在", ev("!!document.getElementById('bell')") == True,
        "文案=" + str(ev("document.getElementById('bell').textContent")))

    # 2. 首帧不该弹，但要把现有票记进 seen
    chk("首帧 primed", ev("window.__nt.state().primed") == True)
    chk("首帧 seen=3", ev("Object.keys(window.__nt.state().seen).length") == 3,
        str(ev("Object.keys(window.__nt.state().seen).slice(0,3)")))

    # 3. 塞一只假新票 + 打桩 Notification，验证真的会调
    setup = """
      window.__nts = [];
      var Fake = function(t, o){ window.__nts.push({title:t, body: o && o.body, tag: o && o.tag}); };
      Fake.permission = "granted";
      Fake.requestPermission = function(){ return Promise.resolve("granted"); };
      window.Notification = Fake;
      window.__nt.state().on = true;
      window.__nt.rows().push({code:"000001", name:"平安银行", price:"10.00", pct:"+1.00%", tier:"观察·持有", buy:"三类买点"});
      window.__nt.check();
      JSON.stringify(window.__nts)
    """
    out = ev(setup)
    chk("新票触发 1 条通知", out is not None and len(json.loads(out)) == 1, str(out))

    # 4. 同一只票再来一次不该重复弹
    out2 = ev("window.__nt.check(); JSON.stringify(window.__nts)")
    chk("同票不重复弹", len(json.loads(out2)) == 1, "%d 条" % len(json.loads(out2)))

    # 5. 关掉提醒就不弹，但 seen 照记（免得开了之后补弹一堆旧的）
    ev("window.__nt.rows().push({code:'000002', name:'万科A', price:'8.00', pct:'+0.50%', tier:'观察·持有', buy:'—'}); window.__nt.state().on=false; window.__nt.check();")
    out3 = ev("JSON.stringify(window.__nts)")
    chk("关提醒时不弹", len(json.loads(out3)) == 1)
    chk("关提醒仍记录 seen", ev("Object.keys(window.__nt.state().seen).length") == 5,
        "%d 条" % (ev("Object.keys(window.__nt.state().seen).length") or 0))

    bad = res.count(False)
    print("\n%d 通过 / %d 失败" % (len(res) - bad, bad))
    sys.exit(1 if bad else 0)
finally:
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
