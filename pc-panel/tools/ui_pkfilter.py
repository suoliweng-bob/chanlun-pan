#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-62 的页面验收：选股页候选表的过滤 + 排序。

    python3 tools/ui_pkfilter.py
前置：服务在 8897 起着（norun 即可）。

验什么：
  1. 候选表 ≥10 行、过滤条在位、表头 5 列可排
  2. 点「涨幅」→ 首行是最大涨幅、箭头 ↓；再点 → ↑；第三下 → 还原原序
  3. 排序后 # 列仍是**候选原序**（不是 1,2,3）——这是这套排序唯一会伤到人的地方，
     排序只是换个看法，不改变谁排第几
  4. 过滤 "300" → 每行都命中，行数 < 全量，计数显示「命中 m / 总」
  5. 过滤态下全选只选**看得见的**行（不是全量 60）——最容易出事的一条
  6. 过滤到没有 → 空态文案说清"共几只、去哪还原"
  7. 还原 → 回到全量、选中项保留
  8. 过滤 + 排序叠着用还能 Shift 区间选（端点按 DOM 行序）
"""
import base64, io, json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9363
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def http_json(path):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path))
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-pkfilt-%d" % os.getpid()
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


try:
    if not wait_port():
        sys.exit("CDP 没起来")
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
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return r["result"]["result"].get("value")

    def shot(path):
        r = call("Page.captureScreenshot", {"format": "png"})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        return path

    def nrows():
        return ev("document.querySelectorAll('#cand-rows .prow').length") or 0

    def col(i):
        """第 i 列的文本数组（DOM 顺序）"""
        return ev("(function(){var a=[];document.querySelectorAll('#cand-rows .prow')"
                  ".forEach(function(r){a.push(r.children[%d].textContent)});return a})()" % i) or []

    def click_head(k):
        ev("(function(){var h=document.querySelector('#view-pick .pthead [data-k=\"%s\"]');"
           "if(h)h.click()})()" % k)
        time.sleep(0.3)

    def set_q(v):
        ev("(function(){var q=document.getElementById('pkq');q.value=%s;"
           "q.dispatchEvent(new Event('input'))})()" % json.dumps(v))
        time.sleep(0.35)

    def nsel():
        return int(ev("document.getElementById('pkn').textContent") or 0)

    def row_rect(i):
        return ev("(function(){var r=document.querySelectorAll('#cand-rows .prow')[%d];"
                  "if(!r)return null;var b=r.getBoundingClientRect();"
                  "return [b.left+b.width*0.4, b.top+b.height/2]})()" % i)

    def click(x, y, mod=0):
        call("Input.dispatchMouseEvent", {"type": "mousePressed", "x": x, "y": y,
                                          "button": "left", "clickCount": 1, "modifiers": mod})
        call("Input.dispatchMouseEvent", {"type": "mouseReleased", "x": x, "y": y,
                                          "button": "left", "clickCount": 1, "modifiers": mod})
        time.sleep(0.25)

    call("Page.enable"); call("Runtime.enable")
    call("Page.navigate", {"url": BASE + "#pick"})
    t0 = time.time()
    while time.time() - t0 < 30:
        if nrows() >= 10:
            break
        time.sleep(0.25)
    time.sleep(1.2)

    N = nrows()
    chk("候选行 ≥10", N >= 10, True)

    # ---------- 1) 结构 ----------
    chk("过滤条在位", ev("!!document.getElementById('pkq')"), True)
    chk("表头 5 列可排",
        ev("document.querySelectorAll('#view-pick .pthead [data-k]').length"), 5)
    chk("初始无排序箭头",
        ev("document.querySelectorAll('#view-pick .pthead .on').length"), 0)

    base_pct = [round(float(x.strip('%')), 2) for x in col(4) if x.strip('%') not in ('—', '')]
    chk("初始 # 列是 1..N", col(0), [str(i + 1) for i in range(N)])

    # ---------- 2) 涨幅降序 ----------
    click_head("chgp")
    d = [float(x.strip('%')) for x in col(4) if x.strip('%') not in ('—', '')]
    chk("点涨幅：首行是最大涨幅", d[0], max(base_pct))
    chk("点涨幅：整体降序", d, sorted(d, reverse=True))
    chk("点涨幅：表头出现 ↓",
        ev("(document.querySelector('#view-pick .pthead [data-k=\"chgp\"]')||{}).textContent"),
        "涨幅 ↓")
    chk("点涨幅：提示写清 # 是原序",
        ev("(document.getElementById('pksortinfo')||{}).textContent"),
        "按涨幅降序 · # 仍是候选原序")

    # ---------- 3) # 列保留原序 ----------
    nums = [int(x) for x in col(0)]
    chk("排序后 # 不是 1,2,3", nums[:3] != [1, 2, 3], True)
    chk("排序后 # 集合 = 1..N", sorted(nums), list(range(1, N + 1)))

    # ---------- 4) 升序 / 还原 ----------
    click_head("chgp")
    u = [float(x.strip('%')) for x in col(4) if x.strip('%') not in ('—', '')]
    chk("再点涨幅：首行是最小涨幅", u[0], min(base_pct))
    chk("再点涨幅：表头出现 ↑",
        ev("(document.querySelector('#view-pick .pthead [data-k=\"chgp\"]')||{}).textContent"),
        "涨幅 ↑")
    click_head("chgp")
    chk("点第三下：还原原序", col(0), [str(i + 1) for i in range(N)])
    chk("还原后无箭头",
        ev("document.querySelectorAll('#view-pick .pthead .on').length"), 0)

    # ---------- 5) 过滤 ----------
    set_q("300")
    m = nrows()
    chk("过滤 300：命中变少", m < N, True)
    hit = ev("(function(){var bad=0;document.querySelectorAll('#cand-rows .prow').forEach("
             "function(r){var t=r.children[1].textContent+r.children[2].textContent"
             "+r.children[5].textContent;if(t.indexOf('300')<0)bad++});return bad})()")
    chk("过滤 300：每行都命中", hit, 0)
    chk("过滤 300：计数写清命中/总数",
        ev("(document.getElementById('pkqinfo')||{}).textContent"), "命中 %d / %d" % (m, N))

    # ---------- 6) 过滤态全选只选可见 ----------
    ev("document.getElementById('pkclr').click()"); time.sleep(0.2)
    ev("document.getElementById('pkselall').click()"); time.sleep(0.35)
    chk("过滤态全选：只选可见行", nsel(), m)

    # ---------- 7) 无匹配 ----------
    set_q("zzzz")
    chk("无匹配：0 行", nrows(), 0)
    chk("无匹配：空态说明总数",
        ev("(document.querySelector('#cand-rows .empty')||{}).textContent||''").find(
            "共 %d 只" % N) >= 0, True)

    # ---------- 8) 还原 ----------
    ev("document.getElementById('pkqreset').click()"); time.sleep(0.35)
    chk("还原：回到全量", nrows(), N)
    chk("还原：选中项保留", nsel(), m)

    # ---------- 9) 过滤 + 排序叠用，再 Shift 区间选 ----------
    set_q("3")
    ev("document.getElementById('pkclr').click()"); time.sleep(0.2)
    click_head("price")
    k = nrows()
    chk("过滤+排序：仍有行", k >= 4, True)
    prices = [float(x) for x in col(3) if x not in ('—', '')]
    chk("过滤+排序：按现价降序", prices, sorted(prices, reverse=True))

    a = row_rect(0)
    click(a[0], a[1])
    b = row_rect(3)
    click(b[0], b[1], mod=8)          # 8 = Shift
    chk("过滤+排序后 Shift 区间：选了 4 只", nsel(), 4)

    shot("/tmp/_pkfilt.png")

    # 清干净，别给下一套测试留选中态
    ev("document.getElementById('pkqreset').click()"); time.sleep(0.2)
    ev("document.getElementById('pkclr').click()"); time.sleep(0.2)
finally:
    try:
        if ws:
            ws.close()
    except Exception:
        pass
    p.terminate()

print("截图 /tmp/_pkfilt.png")
print("%d 通过 / %d 失败" % (sum(res), len(res) - sum(res)))
sys.exit(0 if all(res) else 1)
