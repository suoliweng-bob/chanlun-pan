#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-65 的页面验收：定位框（#q）在"池里没有"时不再装死。

    python3 tools/ui_locate.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 池内命中：输池里某只的名字片段 → 直接跳到它（.row.sel 的 data-code）
  2. 池外命中：输一只不在池、但 names.json 里有的票 → 提示写明"池里没有 + 代码名称"，
     并给出「加入」按钮
  3. 点「加入」→ 真进池（pool.txt 行数 +1），加完提示消失
  4. 库里也没有 → 说"没这只"，不许留空白
  5. 清空输入 → 提示收掉，不留残影
"""
import json, os, shutil, subprocess, sys, time, urllib.parse, urllib.request

from websocket import create_connection

PORT = 9367
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
POOL = os.path.join(ROOT, "pool.txt") if os.path.exists(os.path.join(ROOT, "pool.txt")) \
    else os.path.join(ROOT, "data", "pool.txt")

res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-42s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:60] if isinstance(got, str) else got), want))


def api(path):
    return json.loads(urllib.request.urlopen(API + path, timeout=10).read().decode())


def http_json(path):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path))
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def pool_codes():
    p = POOL if os.path.exists(POOL) else os.path.join(ROOT, "data", "pool.txt")
    if not os.path.exists(p):
        return []
    return [x.split(":")[0] for x in open(p, encoding="utf-8").read().split("\n") if x.strip()]


profile = "/tmp/cdp-loc-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ADDED = []
ws = None
try:
    base_n = len(pool_codes())
    chk("池子非空", base_n > 0, True)

    # 选一只"库里有、池里没有"的票
    out_code, out_name = "", ""
    for probe in ("广立微", "浦发银行", "中国平安"):
        d = api("/api/names?q=" + urllib.parse.quote(probe))
        hs = d.get("hits") or []
        if hs and not hs[0].get("in"):
            out_code, out_name = hs[0]["code"], hs[0].get("name") or probe
            break
    chk("找到一只池外的票用于测试", bool(out_code), True)

    t0 = time.time()
    while time.time() - t0 < 20:
        try:
            http_json("/json/version"); break
        except Exception:
            time.sleep(0.25)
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

    def typ(v):
        ev("(function(){var q=document.getElementById('q');q.value=%s;"
           "q.dispatchEvent(new Event('input'));})()" % json.dumps(v))
        time.sleep(0.7)

    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 40:
        if ev("document.querySelectorAll('#tbody .row').length") or 0:
            break
        time.sleep(0.5)
    time.sleep(1.2)

    first = ev("(function(){var r=document.querySelector('#tbody .row');"
               "return r?{c:r.getAttribute('data-code'),"
               "n:(r.querySelector('.name')||{}).textContent}:null;})()")
    chk("表里有行", bool(first), True)

    # 1 池内命中 → 直接跳
    typ((first["n"] or first["c"])[:2])
    chk("池内命中：选中了那一行", ev("(document.querySelector('#tbody .row.sel')||{})"
                              ".getAttribute&&document.querySelector('#tbody .row.sel').getAttribute('data-code')"),
        first["c"])
    chk("池内命中：不出提示", ev("document.getElementById('qhint').hidden"), True)

    # 2 池外命中 → 说明 + 加入
    # 用完整代码输入：名称打两个字（如"中国"）会同时命中十几只，hits[0] 未必是本次挑的那只，
    # 断言就跟着飘了。代码精确，断言才咬得住。
    typ(out_code)
    txt = ev("document.getElementById('qhint').textContent") or ""
    chk("池外：提示写明池里没有", "池里没有" in txt, True)
    if out_code not in txt: print("  ·debug out=%r txt=%r" % (out_code, txt))
    chk("池外：提示带代码", out_code in txt, True)
    chk("池外：有加入按钮", ev("!!document.querySelector('#qhint .qadd')"), True)

    # 3 点加入 → 真进池
    ev("document.querySelector('#qhint .qadd').click()")
    time.sleep(1.6)
    ADDED.append(out_code)
    chk("加入后 pool.txt +1 行", len(pool_codes()), base_n + 1)
    chk("加入后提示收掉", ev("document.getElementById('qhint').hidden"), True)

    # 4 库里也没有 → 直说
    typ("zzz不存在")
    t = ev("document.getElementById('qhint').textContent") or ""
    chk("库里没有：说「没这只」", "没这只" in t, True)

    # 5 清空 → 提示消失
    typ("")
    chk("清空后提示收掉", ev("document.getElementById('qhint').hidden"), True)

    # 6 拼音 → 已在池（用户截图抓到的自相矛盾：池里没有 · 301095 广立微 已经在池里）
    #   同步匹配只认代码前缀和名称片段，拼音必须走 /api/names；返回的票可能本就在池里，
    #   旧文案却固定写"池里没有"。这一条专门盯这条路径。
    try:
        pj = json.loads(urllib.request.urlopen(API + "/api/names?q=glw", timeout=10)
                        .read().decode("utf-8"))
    except Exception:
        pj = {}
    ph = [h for h in (pj.get("hits") or []) if h.get("code") == "301095"]
    chk("拼音 glw 能查到 301095", bool(ph), True)
    if ph and not ph[0].get("in"):
        urllib.request.urlopen(urllib.request.Request(
            API + "/api/pool/add?code=301095", method="POST"), timeout=10)
        ADDED.append("301095")
        time.sleep(0.8)
    # 重进页面：让 shell 里有这只。norun 下它没有行数据，正好覆盖"在池里但这一轮没取到"
    call("Page.navigate", {"url": BASE})
    t0 = time.time()
    while time.time() - t0 < 40:
        if ev("document.querySelectorAll('#tbody .row').length") or 0:
            break
        time.sleep(0.5)
    time.sleep(1.2)
    typ("glw")
    t2 = ev("document.getElementById('qhint').textContent") or ""
    chk("已在池：不说「池里没有」", "池里没有" in t2, False)
    # 现在的口径：在池里就一句话不说，直接跳（用户："在池子里直接跳过去就行了"）
    chk("已在池：提示栏收着（一句话都不说）",
        ev("document.getElementById('qhint').hidden"), True)
    chk("已在池：不给「加入」按钮", ev("!!document.querySelector('#qhint .qadd')"), False)
    chk("不会同屏出现「池里没有」和「已经在池里」",
        ("池里没有" in t2) and ("已经在池里" in t2), False)
finally:
    for c in ADDED:
        try:
            urllib.request.urlopen(urllib.request.Request(
                API + "/api/pool/remove?code=" + c, method="POST"), timeout=10)
        except Exception:
            pass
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
