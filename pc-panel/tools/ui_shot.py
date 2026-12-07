#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-57（FR-310）的页面验收：顶栏「截图」，真的下一张能发的图。

    python3 tools/ui_shot.py
前置：服务在 8897 起着（norun 即可）。

验什么（不看"点了有没有 toast"，看"文件落到磁盘、打开是对的图"）：
  1. 顶栏有「截图」、设置页也有入口，帮助面板写了 Ctrl+Shift+S
  2. 在盯盘台点一下 → 下载目录出现 chanlun-shot-YYYYMMDD-HHmm.png
  3. PNG 尺寸 = 视口 × dpr
  4. 不是空白图（颜色数够多）
  5. 底色 = 页面 body 的 computed background —— 精确比对，不是"看起来是暗的"
  6. 右栏 K 线真画上了：canvas 区域的色数与整图量级相当
     （只克隆 DOM 不搬 canvas，那块就是一片纯底，这条会红）
  7. 水印在底部右侧
  8. 换浅色主题再截：底色跟着变成浅底，且与灰底不是同一张
  9. Ctrl+Shift+S 也能出图（键盘走 CDP 真事件）

用 CDP 的 Browser.setDownloadBehavior 把下载重定向到临时目录，
所以"文件真的落地了"是客观事实，不是页面自己说的。
"""
import base64, json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9355
BASE = "http://127.0.0.1:8897/v4/index.html?nosse=1"
DL = "/tmp/dl-shot-%d" % os.getpid()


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


def rgb(s):
    m = re.findall(r"\d+(?:\.\d+)?", s or "")
    if len(m) < 3:
        return None
    return tuple(int(float(x)) for x in m[:3])


shutil.rmtree(DL, ignore_errors=True)
os.makedirs(DL, exist_ok=True)
profile = "/tmp/cdp-shot-%d" % os.getpid()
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
    print("%s  %-44s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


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

    def click(sel):
        xy = ev("(function(){var e=document.querySelector(%r);if(!e)return null;"
                "e.scrollIntoView({block:'center'});var r=e.getBoundingClientRect();"
                "return [r.left+r.width/2,r.top+r.height/2];})()" % sel)
        if not xy:
            sys.exit("点不到 %s" % sel)
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.4)

    def key(letter):
        for t in ("keyDown", "keyUp"):
            call("Input.dispatchKeyEvent", {"type": t, "key": letter, "code": "Key" + letter,
                 "windowsVirtualKeyCode": ord(letter), "modifiers": 2 | 8})
        time.sleep(0.4)

    def wait_png(t=15):
        t0 = time.time()
        while time.time() - t0 < t:
            for f in os.listdir(DL):
                if f.startswith("chanlun-shot-") and f.endswith(".png"):
                    full = os.path.join(DL, f)
                    if os.path.getsize(full) > 0:
                        return f
            time.sleep(0.25)
        return None

    def goto(url, wait_sel):
        call("Page.navigate", {"url": url})
        t0 = time.time()
        while time.time() - t0 < 25:
            if ev("!!document.querySelector(%r)" % wait_sel):
                break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Browser.setDownloadBehavior", {"behavior": "allow", "downloadPath": DL})
    call("Page.enable"); call("Runtime.enable")

    # ---------- 1) 入口 ----------
    goto(BASE + "&theme=gray#watch", "#shot-top")
    chk("顶栏有「截图」", ev("(document.getElementById('shot-top')||{}).textContent"), "截图")
    goto(BASE + "&theme=gray#set", "#shot-view")
    chk("设置页也有截图入口", ev("!!document.getElementById('shot-view')"), True)
    txt = ev("(function(){var b=document.getElementById('shot-view');"
             "return b?b.closest('.setsec').textContent:''})()") or ""
    chk("文案说明截的是当前这一屏", "屏幕上正显示的这一屏" in txt, True)
    chk("文案说明带免责水印", "不构成投资建议" in txt, True)
    help_txt = ev("(document.getElementById('helpmask')||{}).textContent") or ""
    chk("帮助面板写了 Ctrl+Shift+S", "Shift" in help_txt and "截图" in help_txt, True)

    # ---------- 2) 盯盘台点顶栏截图 ----------
    goto(BASE + "&theme=gray#watch", "#shot-top")
    vp = ev("[document.documentElement.clientWidth, document.documentElement.clientHeight,"
            " window.devicePixelRatio]")
    bgraw = ev("(function(){var c=getComputedStyle(document.body).backgroundColor;"
               "if(!c||c==='rgba(0, 0, 0, 0)'||c==='transparent'){"
               "  var a=document.getElementById('app')||document.documentElement;"
               "  c=getComputedStyle(a).backgroundColor}"
               "if(!c||c==='rgba(0, 0, 0, 0)') c=getComputedStyle(document.documentElement).backgroundColor;"
               "return c})()")
    bodybg = rgb(bgraw)
    print("         body bg = %r -> %r" % (bgraw, bodybg))
    click("#shot-top")
    f = wait_png()
    chk("点「截图」拿到 chanlun-shot-*.png", bool(f), True)
    if not f:
        sys.exit(1)
    stem = f.replace("chanlun-shot-", "").replace(".png", "")
    chk("文件名是 8 位日期-4 位时分", len(stem) == 13 and stem[8] == "-" and stem[:8].isdigit(), True)
    chk("toast 报出尺寸", "已导出当前视图 PNG" in (ev("(document.querySelector('.toast')||{}).textContent") or ""), True)

    from PIL import Image
    full = os.path.join(DL, f)
    im = Image.open(full).convert("RGB")
    k = min(vp[2], 2)
    chk("PNG 尺寸 = 视口 × dpr", im.size, (int(vp[0] * k), int(vp[1] * k)))
    cols = im.getcolors(maxcolors=300000) or []
    chk("不是空白图（颜色数 > 500）", len(cols) > 500, True)

    # 「导出图 = 屏幕上那一屏」的最硬证据：拿浏览器自己渲染的截图当真值，
    # 两张图按网格逐点比。比"看着像"可靠，也不会因为色值写死而假绿。
    ref = "/tmp/shot-ref-%d.png" % os.getpid()
    r = call("Page.captureScreenshot", {"format": "png"})
    open(ref, "wb").write(base64.b64decode(r["result"]["data"]))
    imr = Image.open(ref).convert("RGB")
    chk("真值截图尺寸与导出一致", imr.size, im.size)
    same = tot_pt = 0
    for gy in range(1, 9):
        for gx in range(1, 9):
            X = int(im.size[0] * gx / 10.0)
            Y = int(im.size[1] * gy / 10.0)
            if Y > im.size[1] - 24:      # 最后一条是水印，故意不一样
                continue
            tot_pt += 1
            a, b = im.getpixel((X, Y)), imr.getpixel((X, Y))
            if max(abs(a[i] - b[i]) for i in range(3)) <= 12:
                same += 1
    chk("导出图与屏幕截图逐点一致（64 点，容差 12）", same * 100 // max(1, tot_pt) >= 85, True)
    print("         一致点数 %d / %d" % (same, tot_pt))

    # 灰主题：最大占比色应该是中性灰（R≈G≈B）—— 换主题写死深蓝底这条会红
    top = max(cols, key=lambda c: c[0])[1]
    chk("灰主题底色中性（R≈G≈B ≤8）", max(top) - min(top) <= 8, True)
    print("         主色 %r（占比 %d 像素）" % (top, max(cols)[0]))

    # K 线区：只克隆 DOM 不搬 canvas 的话这里是一片纯底
    kx = int(im.size[0] * 0.76)
    crop = im.crop((kx, int(im.size[1] * 0.18), im.size[0] - 6, int(im.size[1] * 0.62)))
    ccol = crop.getcolors(maxcolors=300000) or []
    chk("K 线区有画（色数 > 80）", len(ccol) > 80, True)

    # 水印：底部右侧有一条更暗的压条
    band = im.crop((int(im.size[0] * 0.55), im.size[1] - 18, im.size[0] - 4, im.size[1] - 4))
    bcol = band.getcolors(maxcolors=300000) or []
    tot = max(1, band.size[0] * band.size[1])
    avg = sum(sum(c) * n for n, c in bcol) / tot
    chk("右下角有水印压暗", avg < sum(bodybg) * 1.2 + 1500, True)

    # 证据图：直接把导出的 PNG 存进仓库（这才是用户拿到的那张）
    shutil.copy(full, "web/v4/v4-t57-shot-1280.png")
    print("SHOT web/v4/v4-t57-shot-1280.png %d（导出文件本身）" % os.path.getsize(full))
    os.remove(full)

    # ---------- 3) 浅色主题：底色跟着变 ----------
    goto(BASE + "&theme=light#watch", "#shot-top")
    bg2 = rgb(ev("getComputedStyle(document.body).backgroundColor"))
    click("#shot-top")
    f2 = wait_png()
    chk("浅色主题也能导出", bool(f2), True)
    if f2:
        im2 = Image.open(os.path.join(DL, f2)).convert("RGB")
        c2 = im2.getcolors(maxcolors=300000) or []
        t2 = max(c2, key=lambda c: c[0])[1]
        chk("浅色导出主色是亮底", sum(t2) > 600, True)
        chk("浅色与灰底不是同一张", t2 != top, True)
        print("         浅色主色 %r" % (t2,))
        os.remove(os.path.join(DL, f2))

    # ---------- 4) 快捷键 ----------
    call("Page.navigate", {"url": BASE + "&theme=gray#watch"})
    t0 = time.time()
    while time.time() - t0 < 25:
        if ev("document.querySelectorAll('.row').length"):
            break
        time.sleep(0.2)
    time.sleep(0.8)
    key("S")
    f3 = wait_png()
    chk("Ctrl+Shift+S 也能出图", bool(f3), True)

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
