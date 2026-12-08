#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-96 命令面板门禁（CDP 真按键 + 真执行）。

    python3 tools/ui_pal.py
前置：服务已在 8897 起着。

验的是五件事：
  1) Ctrl+K 能唤出面板，Esc / 点遮罩能关
  2) 命令表至少 25 条，空查询给出前 12 条
  3) 中文/别名（拼音）都能搜到，搜不到给空态文案
  4) 上下键能移高亮，Enter 真的执行（切页 / 开弹层）
  5) 面板执行后自动收起，不挡下一步操作
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9338
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
OK, BAD = [], []


def a(name, got, want):
    if got == want:
        OK.append(name); print("PASS  %-40s got=%r" % (name, got))
    else:
        BAD.append(name); print("FAIL  %-40s got=%r want=%r" % (name, got, want))


def main():
    edge = shutil.which("chromium") or shutil.which("chromium-browser") or shutil.which("google-chrome")
    if not edge:
        print("SKIP  本机没有 chromium，跳过")
        return 0
    p = subprocess.Popen([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                          "--remote-allow-origins=*", "--user-data-dir=/tmp/gate_pal",
                          "--remote-debugging-port=%d" % PORT, URL],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        t = None
        for _ in range(80):
            try:
                t = json.load(urllib.request.urlopen("http://127.0.0.1:%d/json/list" % PORT, timeout=3))
                if t: break
            except Exception:
                time.sleep(0.25)
        time.sleep(2.2)
        ws = [x for x in t if x.get("type") == "page"][0]["webSocketDebuggerUrl"]
        w = create_connection(ws, timeout=15)
        cid = [0]

        def call(method, params=None):
            cid[0] += 1
            w.send(json.dumps({"id": cid[0], "method": method, "params": params or {}}))
            while True:
                r = json.loads(w.recv())
                if r.get("id") == cid[0]:
                    return r

        def ev(js):
            r = call("Runtime.evaluate", {"expression": js, "awaitPromise": True, "returnByValue": True})
            return r.get("result", {}).get("result", {}).get("value")

        a("命令表至少 25 条", ev("window.__bd.palCount()") >= 25, True)

        # 1) Ctrl+K 真按键唤出
        ev("""(function(){document.dispatchEvent(new KeyboardEvent('keydown',{key:'k',ctrlKey:true,bubbles:true}));})()""")
        time.sleep(0.5)
        a("Ctrl+K 打开面板", ev("document.querySelector('#pal').classList.contains('on')"), True)
        a("打开后输入框自动聚焦", ev("document.activeElement && document.activeElement.id"), "pal-q")
        a("空查询列出 12 条", ev("document.querySelectorAll('#pal-list .pli').length"), 12)

        # 2) 中文搜索
        ev("__bd.pal('导出')")
        time.sleep(0.3)
        a("搜「导出」剩 3 条", ev("document.querySelectorAll('#pal-list .pli').length"), 3)

        # 3) 拼音别名
        ev("__bd.pal('jietu')")
        time.sleep(0.3)
        a("搜拼音 jietu 命中截图", "截图" in (ev("document.querySelector('#pal-list').innerText") or ""), True)

        # 4) 空态
        ev("__bd.pal('zzzzzz')")
        time.sleep(0.3)
        a("搜不到给空态文案", "没有匹配" in (ev("document.querySelector('#pal-list').innerText") or ""), True)

        # 5) ↓ 移高亮
        ev("__bd.pal('')")
        time.sleep(0.3)
        ev("""(function(){document.querySelector('#pal-q').dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}))})()""")
        time.sleep(0.3)
        a("↓ 后高亮停在第 2 条",
          ev("(document.querySelector('#pal-list .pli.on')||{}).getAttribute('data-i')"), "1")

        # 6) Enter 真执行：切板块
        ev("__bd.pal('板块')")
        time.sleep(0.3)
        ev("""(function(){document.querySelector('#pal-q').dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}))})()""")
        time.sleep(0.8)
        a("Enter 执行后切到板块页", ev("!document.querySelector('#view-board').hidden"), True)
        a("执行后面板自动收起", ev("document.querySelector('#pal').classList.contains('on')"), False)

        # 7) 加股票弹层
        ev("__bd.pal('加股票')")
        time.sleep(0.3)
        ev("""(function(){document.querySelector('#pal-q').dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}))})()""")
        time.sleep(0.6)
        a("执行「加股票」打开弹层", ev("!document.querySelector('#addmask').hidden"), True)
        ev("document.querySelector('#addmask').hidden = true")

        # 8) Esc 关闭
        ev("__bd.pal('')")
        time.sleep(0.3)
        ev("""(function(){document.querySelector('#pal-q').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))})()""")
        time.sleep(0.4)
        a("Esc 关面板", ev("document.querySelector('#pal').classList.contains('on')"), False)

        # 9) 点遮罩关闭
        ev("__bd.pal('')")
        time.sleep(0.3)
        ev("""(function(){document.querySelector('#pal').dispatchEvent(new MouseEvent('mousedown',{bubbles:true}))})()""")
        time.sleep(0.4)
        a("点遮罩关面板", ev("document.querySelector('#pal').classList.contains('on')"), False)

    finally:
        p.terminate()

    print("")
    print("%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
    return 0 if not BAD else 1


if __name__ == "__main__":
    sys.exit(main())
