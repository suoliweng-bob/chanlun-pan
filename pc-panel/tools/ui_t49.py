import base64, json, os, subprocess, sys, tempfile, time, urllib.request
import websocket

CHROME = "/usr/local/bin/chromium"
URL = "http://127.0.0.1:8897/v4/index.html"
PORT = 9343
W, H = 1280, 672

ok = fail = 0
def chk(name, cond, extra=""):
    global ok, fail
    if cond:
        ok += 1; print("PASS", name)
    else:
        fail += 1; print("FAIL", name, extra)

prof = tempfile.mkdtemp(prefix="t49b")
p = subprocess.Popen([CHROME, "--headless=new", "--disable-gpu", "--no-sandbox",
                      "--disable-dev-shm-usage", "--hide-scrollbars",
                      "--remote-allow-origins=*", "--remote-debugging-port=%d" % PORT,
                      "--user-data-dir=" + prof, "--window-size=%d,%d" % (W, H), URL],
                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
ws_url = None
for _ in range(120):
    try:
        j = json.loads(urllib.request.urlopen("http://127.0.0.1:%d/json" % PORT, timeout=1).read())
        for t in j:
            if t.get("type") == "page" and t.get("webSocketDebuggerUrl"):
                ws_url = t["webSocketDebuggerUrl"]; break
        if ws_url: break
    except Exception:
        pass
    time.sleep(0.25)
assert ws_url, "no cdp"
ws = websocket.create_connection(ws_url, timeout=60)
i = [0]
def cmd(m, pr=None):
    i[0] += 1
    ws.send(json.dumps({"id": i[0], "method": m, "params": pr or {}}))
    while True:
        r = json.loads(ws.recv())
        if r.get("id") == i[0]: return r.get("result", {})
def js(e):
    r = cmd("Runtime.evaluate", {"expression": e, "returnByValue": True, "awaitPromise": True})
    if r.get("exceptionDetails"):
        return "EXC " + json.dumps(r["exceptionDetails"], ensure_ascii=False)[:200]
    return r.get("result", {}).get("value")
def click(sel):
    return js("(function(){var e=document.querySelector(%s);if(!e)return 'noel';e.click();return 'ok'})()" % json.dumps(sel))
def mdown(sel):
    return js("(function(){var e=document.querySelector(%s);if(!e)return 'noel';"
              "e.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true}));return 'ok'})()" % json.dumps(sel))
def shot(path):
    r = cmd("Page.captureScreenshot", {"format": "png", "captureBeyondViewport": False})
    open(path, "wb").write(base64.b64decode(r["data"]))
    print("SHOT", path, os.path.getsize(path))

cmd("Page.enable"); cmd("Runtime.enable")
cmd("Emulation.setDeviceMetricsOverride", {"width": W, "height": H, "deviceScaleFactor": 1, "mobile": False})
time.sleep(6)

# ---- 1. 弹层：连点两下加股票按钮（真交互） ----
chk("加票按钮在", click("#addbtn") == "ok")
time.sleep(0.5)
chk("addmask 已显示", js("document.getElementById('addmask').hidden") is False)
chk("两枚分组 chip", js("document.querySelectorAll('#addgrp b[data-g]').length") == 2)
chk("chip 文案 自选/主线",
    js("[...document.querySelectorAll('#addgrp b[data-g]')].map(x=>x.textContent).join('/')") == "自选/主线")
chk("分组行高度 28", js("Math.round(document.getElementById('addgrp').getBoundingClientRect().height)") == 28)
chk("分组行不溢出弹层",
    js("(function(){var d=document.querySelector('#addmask .dlg').getBoundingClientRect(),"
       "g=document.getElementById('addgrp').getBoundingClientRect();"
       "return g.top>=d.top-1&&g.bottom<=d.bottom+1&&g.right<=d.right+1})()"))
chk("默认高亮自选（localStorage 空）",
    js("localStorage.removeItem('v4.addgroup')") is None and
    js("(function(){var w=document.querySelector('#addgrp b[data-g=watch]'),m=document.querySelector('#addgrp b[data-g=main]');"
       "return w.classList.contains('on')&&!m.classList.contains('on')})()"))

# ---- 2. 点「主线」 ----
chk("点主线 chip", mdown("#addgrp b[data-g=main]") == "ok")
time.sleep(0.3)
chk("高亮切到主线",
    js("(function(){var w=document.querySelector('#addgrp b[data-g=watch]'),m=document.querySelector('#addgrp b[data-g=main]');"
       "return m.classList.contains('on')&&!w.classList.contains('on')})()"))
chk("localStorage 记住 main", js("localStorage.getItem('v4.addgroup')") == "main")
chk("搜索框仍在焦点", js("document.activeElement && document.activeElement.id") == "addq")

# ---- 3. 关掉重开仍记住 ----
click("#addx"); time.sleep(0.3)
chk("× 关掉弹层", js("document.getElementById('addmask').hidden") is True)
click("#addbtn"); time.sleep(0.4)
chk("重开后仍是主线",
    js("document.querySelector('#addgrp b[data-g=main]').classList.contains('on')"))
# Esc 也能关
js("document.getElementById('addq').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))")
time.sleep(0.3)
chk("Esc 关弹层", js("document.getElementById('addmask').hidden") is True)

# ---- 4. 设置页：参数块第一位 ----
chk("点设置 tab", click('.tab[data-v="set"]') == "ok")
time.sleep(2.5)
chk("set 视图已显示", js("document.getElementById('view-set').hidden") is False)
chk("第一块是选股参数",
    js("document.querySelector('#view-set .setwrap .setsec h4').textContent").find("选股参数") >= 0)
chk("参数输入框 6 个", js("document.querySelectorAll('#s-params input').length") == 6)
chk("三个按钮在", js("!!(document.getElementById('p-save')&&document.getElementById('p-reset')&&document.getElementById('p-rollback'))"))
chk("1280 下保存按钮在首屏内",
    js("(function(){var r=document.getElementById('p-save').getBoundingClientRect();"
       "return r.top>0&&r.bottom<=innerHeight})()"))
chk("参数块排在导出块之前",
    js("(function(){var a=[...document.querySelectorAll('#view-set .setsec h4')].map(h=>h.textContent);"
       "return a.findIndex(s=>s.indexOf('选股参数')>=0) < a.findIndex(s=>s.indexOf('导出')>=0)})()"))
chk("没有渲染报错残留（无「读取中」）",
    js("document.getElementById('s-params').textContent.indexOf('读取中')") < 0)

# ---- 4b. 数据维护（T-51：journal 读数） ----
chk("设置页有数据维护块", js("!!document.getElementById('s-jr')"))
chk("数据维护读到天数", js("(document.getElementById('s-jr').textContent||'').indexOf('天')") >= 0)
chk("归档按钮在", js("!!document.getElementById('jr-prune')"))
chk("说明里写了「只搬不删」",
    js("document.getElementById('view-set').textContent.indexOf('只搬不删')") >= 0)
shot("web/v4/v4-t49-set-1280.png")

# ---- 5. 弹层截图（回到盯盘台再开） ----
click('.tab[data-v="watch"]'); time.sleep(0.6)
click("#addbtn"); time.sleep(0.4)
js("document.getElementById('addq').value='600';"
   "document.getElementById('addq').dispatchEvent(new Event('input',{bubbles:true}))")
time.sleep(2.0)
chk("搜 600 出结果", js("document.querySelectorAll('#addhits .hit').length") >= 3)
shot("web/v4/v4-t49-add-1280.png")

print("\n== %d PASS / %d FAIL" % (ok, fail))
ws.close(); p.terminate()
sys.exit(1 if fail else 0)
