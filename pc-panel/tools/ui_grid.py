#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-58（FR-309 补齐）的页面验收：多股同列共享时间轴 + 十字光标联动。

    python3 tools/ui_grid.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 3 列铺出三个格子
  2. 工具条写出公共轴天数，且天数 = 三只票日期的**并集**（不是某一格的长度）
  3. 轴两端日期 = 并集的最早/最晚
  4. 同一相对位置（各格 30% 处）落到**同一个交易日** —— 这条是"共享时间轴"的核心，
     各格各算各的轴时，同比例会得到三个不同日期
  5. 往右挪一点日期就跟着走（不是整格只认一个值）
  6. 移动鼠标时三格都变（光标是联动的，不是只画所在那一格）
  7. 移出去之后三格回到基线、工具条恢复"公共轴"
  8. 2 列模式下同样联动
  9. 1280 不横向溢出
"""
import base64, json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9357
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1"
DL = "/tmp/dl-grid-%d" % os.getpid()


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def kline(code):
    try:
        return json.loads(urllib.request.urlopen(API + "/api/kline/%s?p=day&n=140" % code,
                                                 timeout=25).read().decode())
    except Exception:
        return {}


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-grid-%d" % os.getpid()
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


def mdy(s):
    s = str(s or "")
    return s[4:6] + "-" + s[6:] if re.fullmatch(r"\d{8}", s) else s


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

    def shot(path):
        r = call("Page.captureScreenshot", {"format": "png"})
        raw = base64.b64decode(r["result"]["data"])
        open(path, "wb").write(raw)
        return path

    def rect(i, frac=0.5):
        return ev("(function(){var c=document.querySelectorAll('#gcells .gcv')[%d];"
                  "if(!c)return null;var r=c.getBoundingClientRect();"
                  "return [r.left+r.width*%f, r.top+r.height*0.5, r.left, r.top, r.width, r.height]})()"
                  % (i, frac))

    def move(i, frac):
        q = rect(i, frac)
        call("Input.dispatchMouseEvent", {"type": "mouseMoved", "x": q[0], "y": q[1], "button": "none"})
        time.sleep(0.35)

    def axis_text():
        return ev("(document.getElementById('gaxis')||{}).textContent") or ""

    call("Page.enable"); call("Runtime.enable")

    # ---------- 1) 3 列 ----------
    call("Page.navigate", {"url": BASE + "&gn=3#grid"})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#gcells .gcv').length >= 3"):
            break
        time.sleep(0.25)
    time.sleep(2.5)
    chk("3 列铺出三个格子", ev("document.querySelectorAll('#gcells .gcell').length"), 3)

    codes = ev("(function(){var a=[];document.querySelectorAll('#gcells .gcell')"
               ".forEach(function(c){a.push(c.getAttribute('data-code'))});return a})()") or []
    chk("每格都带代码", len(codes), 3)

    # ---------- 2) 轴天数 = 并集 ----------
    sets, uni = [], set()
    for c in codes:
        ds = [b.get("d") for b in (kline(c).get("bars") or []) if b.get("d")]
        sets.append(ds)
        uni |= set(ds)
    ax = sorted(uni)
    txt = axis_text()
    m = re.search(r"公共轴 (\d+) 天", txt)
    got_n = int(m.group(1)) if m else -1
    chk("工具条写出公共轴天数", got_n, len(ax))
    chk("轴天数 = 并集（≥ 单格最长）", got_n >= max(len(s) for s in sets), True)
    chk("轴首尾 = 并集最早/最晚", txt.endswith("（%s → %s）" % (mdy(ax[0]), mdy(ax[-1]))), True)
    print("         三格长度 %r / 并集 %d" % ([len(s) for s in sets], len(ax)))

    # ---------- 3) 同位置 = 同一交易日 ----------
    base = shot("/tmp/_grid_base.png")
    a0 = (move(0, 0.30), axis_text())
    a1 = (move(1, 0.30), axis_text())
    a2 = (move(2, 0.30), axis_text())
    chk("第 1 格 30% 处选中某日", "对齐" in a0[1], True)
    chk("三格同位置 = 同一交易日", a1[1] == a0[1] and a2[1] == a0[1], True)
    picked = a0[1].split("对齐 ")[-1].split(" ·")[0]
    chk("选中的日期确实在公共轴上", picked in [mdy(x) for x in ax], True)
    cur_a = shot("/tmp/_grid_cur.png")
    move(0, 0.315)
    b1 = axis_text()
    chk("往右挪一点日期跟着走", b1 != a0[1], True)

    # ---------- 4) 三格都变 ----------
    from PIL import Image
    ima = Image.open(base).convert("RGB")
    imb = Image.open(cur_a).convert("RGB")
    for i in range(3):
        q = rect(i, 0.5)
        box = (int(q[2]) + 2, int(q[3]) + 12, int(q[2] + q[4]) - 4, int(q[3] + q[5]) - 2)
        ca, cb = ima.crop(box), imb.crop(box)
        diff = sum(1 for pa, pb in zip(ca.getdata(), cb.getdata())
                   if max(abs(pa[k] - pb[k]) for k in range(3)) > 16)
        chk("第 %d 格出现光标变化" % (i + 1), diff > 100, True)
        if i == 1:
            print("         diff 像素数 %d" % diff)

    # ---------- 5) 移出恢复 ----------
    call("Input.dispatchMouseEvent", {"type": "mouseMoved", "x": 1276, "y": 26, "button": "none"})
    time.sleep(0.5)
    chk("移出后工具条回到公共轴", axis_text().startswith("公共轴 " + str(len(ax))), True)
    after = shot("/tmp/_grid_after.png")
    imc = Image.open(after).convert("RGB")
    q = rect(0, 0.5)
    box = (int(q[2]) + 2, int(q[3]) + 12, int(q[2] + q[4]) - 4, int(q[3] + q[5]) - 2)
    ca, cc = ima.crop(box), imc.crop(box)
    diff = sum(1 for pa, pb in zip(ca.getdata(), cc.getdata())
               if max(abs(pa[k] - pb[k]) for k in range(3)) > 16)
    chk("移出后画布回到基线", diff < 60, True)

    # ---------- 6) 2 列也联动 ----------
    call("Page.navigate", {"url": BASE + "&gn=2#grid"})
    t0 = time.time()
    while time.time() - t0 < 30:
        if ev("document.querySelectorAll('#gcells .gcv').length >= 2"):
            break
        time.sleep(0.25)
    time.sleep(2.5)
    chk("2 列铺出两格", ev("document.querySelectorAll('#gcells .gcell').length"), 2)
    c0 = axis_text()
    move(0, 0.40)
    c1 = axis_text()
    move(1, 0.40)
    c2 = axis_text()
    chk("2 列下同位置也是同一交易日", c1 == c2 and "对齐" in c1, True)
    chk("2 列也有公共轴", "公共轴" in c1, True)

    chk("1280 不横向溢出", ev("document.documentElement.scrollWidth <= 1281"), True)
    shot("web/v4/v4-t58-grid-1280.png")

    print("\n%d 通过 / %d 失败" % (res.count(True), res.count(False)))
    sys.exit(0 if all(res) else 1)
finally:
    try:
        if ws:
            ws.close()
    except Exception:
        pass
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
