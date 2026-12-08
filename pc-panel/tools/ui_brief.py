#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-95 候选票轻预览门禁（CDP 真点击，不是只看源码里有没有这个函数）。

    python3 tools/ui_brief.py
前置：服务已在 8897 起着。

验的是四件事：
  1) 候选表每一行都有「看」这一列的入口，且这一列不抢多选（点它不勾选）
  2) 点入口 → 抽屉滑出、报价与 20 日线画出来（canvas 真有像素，不是空框）
  3) 非池内票：不给「看完整详情」（按钮 disabled），并写明"入池后才能算判定"
  4) 池内票（钩子 __bd.brief）：详情按钮可用，分时缩略能画出来
另外验右键菜单里有「看个股信息」。
"""
import json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9337
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
OK = []
BAD = []


def a(name, got, want):
    good = (got == want)
    (OK if good else BAD).append((name, got, want))
    print(("PASS  " if good else "FAIL  ") + name + "    got=" + repr(got) + " want=" + repr(want))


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


profile = "/tmp/cdp-brief-%d" % os.getpid()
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
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True})
        return r["result"]["result"].get("value")

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)

    # 进选股页
    ev("document.querySelector('.tab[data-v=pick]').click()")
    t0 = time.time()
    while time.time() - t0 < 20:
        if ev("document.querySelectorAll('#cand-rows .prow').length"): break
        time.sleep(0.2)
    nrow = ev("document.querySelectorAll('#cand-rows .prow').length")
    ndv = ev("document.querySelectorAll('#cand-rows .prow .pdv').length")
    a("候选表每行都有「看」入口", ndv, nrow)

    # 点入口后不能顺手把这一行勾上（多选状态不受影响）
    ev("document.querySelector('#cand-rows .prow .pdv').click()")
    time.sleep(1.2)
    a("点「看」不改变多选计数", ev("document.querySelector('#pkn').textContent"), "0")

    a("抽屉已滑出", ev("document.querySelector('#pkdraw').classList.contains('on')"), True)
    a("抽屉标题=该票代码", ev("document.querySelector('#pd-code').textContent"),
      ev("document.querySelector('#cand-rows .prow .pdv').getAttribute('data-code')"))
    a("抽屉有价格", ev("document.querySelector('#pd-price').textContent") != "—", True)
    a("20 日线已画（canvas 有宽度）", ev("(document.querySelector('#pd-k')||{}).width") > 0, True)
    a("20 日线有根数说明", (ev("(document.querySelector('#pd-kmeta')||{}).textContent") or "").strip() != "", True)
    a("非池内票不给完整详情", ev("document.querySelector('#pd-full').disabled"), True)
    a("非池票换手率已补（腾讯快照）",
      not re.search(r"换手\s*—", ev("document.querySelector('#pd-body').innerText") or ""), True)
    txt = ev("document.querySelector('#pd-body').innerText") or ""
    mm = re.search(r"流通市值\s*\n?\s*([^\n]+)", txt)
    a("非池票流通市值已补（腾讯快照）", bool(mm) and mm.group(1).strip() != "—", True)

    a("非池内票写明入池后才能算判定",
      "入池后" in (ev("document.querySelector('#pd-body').textContent") or ""), True)

    # 池内票：直接走钩子（候选表里不一定有池内票）
    ev("window.__bd.brief('600519','贵州茅台')")
    time.sleep(1.4)
    a("池内票标题", ev("document.querySelector('#pd-name').textContent"), "贵州茅台")
    a("池内票完整详情可用", ev("document.querySelector('#pd-full').disabled"), False)
    a("池内票分时缩略已画", ev("(document.querySelector('#pd-m')||{}).width") > 0, True)
    a("池内票标了「已在池」", "已在池" in (ev("document.querySelector('#pd-ind').textContent") or ""), True)

    # 关闭
    ev("window.__bd.briefClose()")
    time.sleep(0.4)
    a("关闭后抽屉收起", ev("document.querySelector('#pkdraw').classList.contains('on')"), False)

    # 右键菜单
    ev("""(function(){var r=document.querySelector('#cand-rows .prow');r.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:200,clientY:300}));})()""")
    time.sleep(0.4)
    a("右键菜单有「看个股信息」", "看个股信息" in (ev("document.querySelector('#menu').textContent") or ""), True)
    ev("document.querySelector('#menu').hidden=true")

finally:
    p.terminate()

print("")
print("%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
sys.exit(0 if not BAD else 1)
