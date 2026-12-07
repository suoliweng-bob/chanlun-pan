#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-34 池子增删的页面验收（CDP 真交互）。

    python3 tools/ui_add.py
前置：服务已在 8897 起着。

为什么另起一个脚本：api_check 只验接口，这里的三个关键动作——行首 hover 出 ×、
行上右键弹菜单、搜完回车加进池子——都只有把真鼠标/键盘派给浏览器才算数
（CSS :hover 和 contextmenu 都不认 JS 里造的合成事件）。
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9337
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path, method="GET"):
    # 写接口要求 Content-Type: application/json（防跨站"简单请求"），这里必须带上
    hdr = {"Content-Type": "application/json"} if method == "POST" else {}
    req = urllib.request.Request(API + path, method=method, headers=hdr)
    try:
        return json.loads(urllib.request.urlopen(req, timeout=10).read().decode())
    except urllib.error.HTTPError as e:
        return json.loads(e.read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-add-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1440,900", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ADDED = []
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
        res = r["result"]["result"]
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return res.get("value")

    def rect(sel):
        return ev("(function(){var e=document.querySelector(%r);if(!e)return null;"
                  "var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2];})()" % sel)

    def mouse(t, x, y, button="left", clicks=1):
        call("Input.dispatchMouseEvent", {"type": t, "x": x, "y": y, "button": button,
             "clickCount": clicks})

    def click(x, y, button="left"):
        mouse("mouseMoved", x, y, button)
        mouse("mousePressed", x, y, button)
        mouse("mouseReleased", x, y, button)
        time.sleep(0.25)

    def typ(text):
        for ch in text:
            call("Input.dispatchKeyEvent", {"type": "keyDown", "text": ch, "key": ch})
            call("Input.dispatchKeyEvent", {"type": "keyUp", "key": ch})
            time.sleep(0.05)
        time.sleep(0.45)

    def key(k, code, vk):
        call("Input.dispatchKeyEvent", {"type": "keyDown", "key": k, "code": code,
             "windowsVirtualKeyCode": vk})
        call("Input.dispatchKeyEvent", {"type": "keyUp", "key": k, "code": code,
             "windowsVirtualKeyCode": vk})
        time.sleep(0.3)

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": URL})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#tbody .row').length"): break
        time.sleep(0.2)
    time.sleep(0.6)

    res = []
    def chk(name, got, want):
        ok = got == want
        res.append((name, ok, got, want))
        print("%s  %-30s got=%r want=%r" % ("PASS" if ok else "FAIL", name, got, want))

    # 池子大小动态取：这台机器上池子可能不是 3 只，写死会误报
    BASE = (api("/api/pool") or {}).get("n") or 0
    MAXP = (api("/api/pool") or {}).get("max") or 20
    print("池子初始 %d 只，表里 %d 行" % (BASE, ev("document.querySelectorAll('#tbody .row').length")))

    # 1 工具栏按钮
    chk("工具栏有加股票按钮", ev("!!document.getElementById('addbtn')"), True)
    chk("弹层默认关着", ev("document.getElementById('addmask').hidden"), True)

    # 2 点按钮开弹层
    r = rect("#addbtn"); click(r[0], r[1])
    chk("点按钮弹层打开", ev("document.getElementById('addmask').hidden"), False)
    chk("打开时输入框聚焦", ev("document.activeElement.id"), "addq")
    chk("底部池子计数", ev("document.getElementById('addtip').textContent"), "池子 %d / %d" % (BASE, MAXP))

    # 3 搜"茅台"：命中且标已在池
    typ("茅台")
    chk("搜茅台命中 1 条", ev("document.querySelectorAll('#addhits .hit').length"), 1)
    chk("候选标已在池", ev("(document.querySelector('#addhits .hit')||{}).className||''").find("dis") >= 0, True)

    # 4 搜代码前缀
    ev("document.getElementById('addq').value=''")
    typ("6005")
    n = ev("document.querySelectorAll('#addhits .hit').length")
    chk("搜 6005 有候选", n > 0, True)
    chk("默认高亮第一条", ev("document.querySelectorAll('#addhits .hit.on').length"), 1)

    # 4b 拼音首字母：整串 / 大写 / 中段 / 别家
    ev("document.getElementById('addq').value=''")
    typ("gzmt")
    chk("搜 gzmt 命中贵州茅台",
        ev("(document.querySelector('#addhits .hit b')||{}).textContent||''"), "600519")
    chk("命中行显示首字母",
        ev("(document.querySelector('#addhits .hit .hp')||{}).textContent||''"), "GZMT")
    ev("document.getElementById('addq').value=''")
    typ("PAYH")
    chk("大写 PAYH 命中平安银行",
        ev("(document.querySelector('#addhits .hit .hn')||{}).textContent||''"), "平安银行")
    ev("document.getElementById('addq').value=''")
    typ("xgmt")
    chk("打错一个字母（xgmt）不误中茅台",
        ev("(document.querySelector('#addhits .hit b')||{}).textContent||''") != "600519", True)
    ev("document.getElementById('addq').value=''")
    typ("cjdl")
    chk("多音字长江电力 cjdl", ev("(document.querySelector('#addhits .hit .hn')||{}).textContent||''"), "长江电力")
    ev("document.getElementById('addq').value=''")
    typ("cqpj")
    chk("多音字重庆啤酒 cqpj", ev("(document.querySelector('#addhits .hit .hn')||{}).textContent||''"), "重庆啤酒")

    # 5 搜不存在的
    ev("document.getElementById('addq').value=''")
    typ("zzzz")
    chk("搜不到给空态", ev("!!document.querySelector('#addhits .hempty')"), True)

    # 6 Enter 加进 000001
    ev("document.getElementById('addq').value=''")
    typ("000001")
    chk("000001 命中平安银行", ev("(document.querySelector('#addhits .hit .hn')||{}).textContent||''"), "平安银行")
    ADDED.append("000001")
    key("Enter", "Enter", 13)
    time.sleep(0.6)
    chk("加完弹层自动关", ev("document.getElementById('addmask').hidden"), True)
    chk("弹了成功提示", ev("(document.getElementById('toast').className||'').indexOf('on')>=0"), True)
    chk("pool.txt 多一行", len([x for x in open("pool.txt", encoding="utf-8").read().split("\n") if x.strip()]), BASE + 1)
    chk("表下出现排队条", ev("document.getElementById('pending').hidden"), False)
    chk("排队条写了票名", (ev("document.getElementById('pending').textContent") or "").find("平安银行") >= 0, True)

    # 7 等这一轮跑完，表里出现新行
    t0 = time.time(); got = 0
    while time.time() - t0 < 45:
        got = ev("document.querySelectorAll('#tbody .row').length")
        if got == BASE + 1: break
        time.sleep(1)
    chk("跑完一轮后表里 %d 行" % (BASE + 1), got, BASE + 1)
    chk("新行在表里", ev("(document.querySelector('#tbody').textContent||'').indexOf('平安银行')>=0"), True)

    # 8 行首 hover 出 ×
    r = rect("#tbody .row")
    mouse("mouseMoved", r[0], r[1])
    time.sleep(0.4)
    chk("hover 后 × 可见", ev("getComputedStyle(document.querySelector('#tbody .row .del')).visibility"), "visible")

    # 9 右键弹菜单
    r = rect("#tbody .row")
    click(r[0], r[1], "right")
    time.sleep(0.35)
    chk("右键菜单弹出", ev("document.getElementById('menu').hidden"), False)
    # T-63：菜单从 7 项减到 6 项——「移出池子」和行首 × 重复，砍菜单留 ×
    chk("菜单 6 项", ev("document.querySelectorAll('#menu .mi').length"), 6)
    chk("菜单在视口内", ev("(function(){var r=document.getElementById('menu').getBoundingClientRect();"
                        "return r.right<=innerWidth && r.bottom<=innerHeight && r.left>=0 && r.top>=0;})()"), True)
    chk("菜单里没有移出项（T-63 砍了）",
        ev("(document.querySelector('#menu .mi.dan')||{}).textContent||''").find("移出池子"), -1)
    # T-40：清单 FR-106 要求的 7 项，缺哪项都算没做完
    for nm, sel in [("看公告", "ann"), ("自选", "fav"), ("导出这一行", "exp")]:
        chk("菜单有%s项" % nm,
            (ev("(document.querySelector('#menu .mi[data-a=%s]')||{}).textContent||''" % sel) or "").find(nm) >= 0, True)

    # 10 Esc 关菜单
    key("Escape", "Escape", 27)
    chk("Esc 关菜单", ev("document.getElementById('menu').hidden"), True)

    # 11 右键 → 复制代码（点完菜单关、toast 出现）
    r = rect("#tbody .row")
    click(r[0], r[1], "right"); time.sleep(0.3)
    ev("document.querySelector('#menu .mi[data-a=copy]').click()")
    time.sleep(0.4)
    chk("复制后菜单关", ev("document.getElementById('menu').hidden"), True)
    chk("复制有提示", ev("(document.getElementById('toast').textContent||'').indexOf('已复制')>=0"), True)

    # 12 右键 → 移出池子（把刚加的 000001 删掉）
    r = rect("#tbody .row.sel") or rect("#tbody .row")
    # 定位到 000001 那一行
    rr = ev("(function(){var rs=document.querySelectorAll('#tbody .row');"
            "for(var i=0;i<rs.length;i++)if(rs[i].getAttribute('data-code')==='000001'){"
            "var r=rs[i].getBoundingClientRect();return [r.left+40,r.top+r.height/2];}return null;})()")
    chk("表里能定位到新加的行", rr is not None, True)
    if not rr:
        api("/api/pool/remove?code=000001", "POST"); ADDED.remove("000001")
        raise SystemExit("新行没进表，后面不用测了")
    # T-63：改走行首 ×（右键那项已砍）。× 平时 visibility:hidden 只认真 hover，
    # 合成事件不算，所以这里直接点按钮本身——测的是行为，不是 hover 效果
    # 行首 × 是两下确认：第一下只进确认态，第二下才真删
    clk = ("(function(){var rs=document.querySelectorAll('#tbody .row');"
           "for(var i=0;i<rs.length;i++)if(rs[i].getAttribute('data-code')==='000001'){"
           "rs[i].querySelector('.del').click();return 1;}return 0;})()")
    ev(clk); time.sleep(0.25)
    ev(clk)
    time.sleep(0.8)
    print("   移出后立即：rows=%r toast=%r" % (
        ev("document.querySelectorAll('#tbody .row').length"),
        (ev("document.getElementById('toast').textContent") or "")[:40]))
    time.sleep(0.6)
    ADDED.remove("000001")
    chk("移出后 pool.txt 回 %d 行" % BASE, len([x for x in open("pool.txt", encoding="utf-8").read().split("\n") if x.strip()]), BASE)
    chk("state 回到 %d 只" % BASE, (api("/api/pool") or {}).get("n"), BASE)
    # 移出也会触发一轮；等表回到 BASE 行，免得后面的操作撞上重绘
    t0 = time.time(); got = -1
    while time.time() - t0 < 45:
        got = ev("document.querySelectorAll('#tbody .row').length")
        if got == BASE: break
        time.sleep(1)
    chk("移出后表里剩 %d 行" % BASE, got, BASE)
    chk("表里没有已移出的票", ev("(document.querySelector('#tbody').textContent||'').indexOf('平安银行')<0"), True)

    # 13 行首 × 两下确认
    r = rect("#tbody .row")
    mouse("mouseMoved", r[0], r[1]); time.sleep(0.3)
    ev("document.querySelector('#tbody .row .del').click()")
    time.sleep(0.2)
    chk("× 第一下变成确认移出",
        ev("(document.querySelector('#tbody .row .del')||{}).textContent||''"), "确认移出")
    chk("第一下没删", (api("/api/pool") or {}).get("n"), BASE)
    # 再点一下才真删 —— 但这是池子里的真票，删了要加回来，所以只验文案不落地
    key("Escape", "Escape", 27)
    ev("document.querySelector('#tbody .row .del').classList.remove('armed')")

    # 14 A 键开弹层（快捷键）
    ev("document.body.focus(); document.activeElement.blur()")
    key("a", "KeyA", 65)
    chk("A 键开弹层", ev("document.getElementById('addmask').hidden"), False)
    key("Escape", "Escape", 27)
    chk("Esc 关弹层", ev("document.getElementById('addmask').hidden"), True)

    bad = [x for x in res if not x[1]]
    print("\n%d 通过 / %d 失败" % (len(res) - len(bad), len(bad)))
    sys.exit(1 if bad else 0)
finally:
    for c in ADDED:
        try: api("/api/pool/remove?code=" + c, "POST")
        except Exception: pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
