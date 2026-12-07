#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-61（FR-125）的页面验收：选股页候选多选 + 批量入池。

    python3 tools/ui_pickadd.py
前置：服务在 8897 起着（norun 即可）。

跑完会把 pool.txt 恢复原样（git checkout），不留脏数据。

验什么：
  1. 选股页列出候选行（≥10）
  2. 点一行 → 操作条出现、已选 1
  3. 再点一行 → 2
  4. 再点同一行 → 1（点一下选、点一下取消）
  5. 全选 → 已选 = 行数；再点全选 → 0
  6. 取消 → 操作条收起
  7. 真加：选 2 只 → 加入池子 → 服务端池子 +2，且这 2 只都在里面
  8. 已在池子的票再选一次 → 提示"已经在池子里"，池子数量不变（幂等，不重复写）
  9. pool.txt 恢复后服务端池子回到原状（别测完给后面留脏数据）
"""
import base64, io, json, os, re, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9361
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html?nosse=1"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
POOL = os.path.join(ROOT, "pool.txt")


def jget(path, method="GET"):
    req = urllib.request.Request(API + path, method=method,
                                 headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(req, timeout=40).read().decode())


def http_json(path):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path))
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def pool_codes():
    """池子的**真值读文件**，不读 /api/shell。
    shell 里的 pool 是"上一轮算完的快照"，刚加进去的票要等一轮才出现——
    第一版拿它断言，服务端明明加成功了（日志有 POOL +），测试却是红的。"""
    out = []
    try:
        with io.open(POOL, encoding="utf-8") as f:
            for ln in f:
                c = ln.strip().split(":")[0].strip()
                if c:
                    out.append(c)
    except Exception:
        pass
    return out


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-pkadd-%d" % os.getpid()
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
        r = call("Runtime.evaluate", {"expression": expr, "returnByValue": True})
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return r["result"]["result"].get("value")

    def shot(path):
        r = call("Page.captureScreenshot", {"format": "png"})
        open(path, "wb").write(base64.b64decode(r["result"]["data"]))
        return path

    def click(x, y):
        call("Input.dispatchMouseEvent", {"type": "mousePressed", "x": x, "y": y,
                                          "button": "left", "clickCount": 1})
        call("Input.dispatchMouseEvent", {"type": "mouseReleased", "x": x, "y": y,
                                          "button": "left", "clickCount": 1})
        time.sleep(0.25)

    def row_rect(i):
        return ev("(function(){var r=document.querySelectorAll('#cand-rows .prow')[%d];"
                  "if(!r)return null;var b=r.getBoundingClientRect();"
                  "return [b.left+b.width*0.4, b.top+b.height/2]})()" % i)

    def click_row(i):
        q = row_rect(i)
        if not q:
            return False
        click(q[0], q[1])
        return True

    def nsel():
        return ev("document.getElementById('pkn').textContent")

    def bar_on():
        return ev("document.getElementById('pkbar').classList.contains('on')")

    def nrows():
        return ev("document.querySelectorAll('#cand-rows .prow').length")

    call("Page.enable"); call("Runtime.enable")
    # 12.7：先对齐工作区与 HEAD。测试结尾会 git checkout 恢复池子，若开跑前池里
    # 已经有未提交的残留（上一轮测试加的那只没清掉），before 会多一只，结尾恢复成 HEAD
    # 的那份就"永远少一只"——第四次踩同一个坑了，把前置检查做进脚本，别再靠人记得。
    subprocess.call(["git", "checkout", "--", "pool.txt"], cwd=ROOT,
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(0.3)
    before = pool_codes()

    call("Page.navigate", {"url": BASE + "#pick"})
    t0 = time.time()
    while time.time() - t0 < 30:
        if (nrows() or 0) >= 10:
            break
        time.sleep(0.25)
    time.sleep(1.5)

    # ---------- 1) 候选行 ----------
    n = nrows() or 0
    chk("候选行 ≥10", n >= 10, True)
    chk("操作条初始收起", bar_on(), False)

    # ---------- 2) 点一行 ----------
    click_row(0)
    chk("点第一行：操作条出现", bar_on(), True)
    chk("点第一行：已选 1", nsel(), "1")

    # ---------- 3) 再点一行 ----------
    click_row(1)
    chk("再点一行：已选 2", nsel(), "2")
    chk("两行都带选中样式",
        ev("document.querySelectorAll('#cand-rows .prow.psel').length"), 2)

    # ---------- 4) 再点同一行取消 ----------
    click_row(0)
    chk("点同一行取消：已选 1", nsel(), "1")

    # ---------- 5) 全选 / 取消全选 ----------
    ev("document.getElementById('pkselall').click()")
    time.sleep(0.3)
    chk("全选：已选 = 行数", nsel(), str(n))
    ev("document.getElementById('pkselall').click()")
    time.sleep(0.3)
    chk("再点全选：已选 0", int(nsel() or 0), 0)

    # ---------- 5b) Shift 区间选 ----------
    click_row(0)                       # 先点第一行，作为区间起点
    q = row_rect(3)
    call("Input.dispatchMouseEvent", {"type": "mousePressed", "x": q[0], "y": q[1],
                                      "button": "left", "clickCount": 1,
                                      "modifiers": 8})          # 8 = Shift
    call("Input.dispatchMouseEvent", {"type": "mouseReleased", "x": q[0], "y": q[1],
                                      "button": "left", "clickCount": 1,
                                      "modifiers": 8})
    time.sleep(0.3)
    chk("Shift 点第 4 行：0~3 全选", nsel(), "4")

    # ---------- 6) 取消 ----------
    ev("document.getElementById('pkclr').click()")
    time.sleep(0.25)
    chk("取消：操作条收起", bar_on(), False)

    # ---------- 7) 真加 2 只 ----------
    # 挑两只不在池子里的
    cand = ev("(function(){var a=[];document.querySelectorAll('#cand-rows .prow')"
              ".forEach(function(r){a.push(r.getAttribute('data-code'))});return a})()") or []
    fresh = [c for c in cand if c not in before][:2]
    chk("候选里有不在池子的票（能测真加）", len(fresh), 2)
    for i in range(2):
        click_row(i)
    chk("加入前：已选 2", nsel(), "2")
    shot("/tmp/_pkadd-sel.png")     # 选中态 + 操作条，进文档用
    ev("document.getElementById('pkadd').click()")
    t0 = time.time()
    after = before
    while time.time() - t0 < 25:
        after = pool_codes()
        if len(after) >= len(before) + 2:
            break
        time.sleep(0.4)
    chk("池子 +2", len(after), len(before) + 2)
    chk("新加的两只都在池子里", [c for c in fresh if c in after], fresh)
    chk("加完操作条收起", bar_on(), False)

    # ---------- 8) 已在池子的票再选 → 不重复写 ----------
    idx = cand.index(fresh[0]) if fresh[0] in cand else 0
    click_row(idx)
    ev("document.getElementById('pkadd').click()")
    time.sleep(1.5)
    chk("已在池子的不会重复加", len(pool_codes()), len(before) + 2)
    msg = ev("(document.getElementById('toast')||{}).textContent") or ""
    chk("提示了已经在池子里", "已经在池子" in msg, True)

    shot("/tmp/_pkadd.png")

    # ---------- 9) 恢复 pool.txt ----------
    time.sleep(0.5)
    subprocess.call(["git", "checkout", "--", "pool.txt"], cwd=ROOT,
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    t0 = time.time()
    back = pool_codes()
    while time.time() - t0 < 10 and back != before:
        time.sleep(0.4)
        back = pool_codes()
    chk("pool.txt 已恢复原状", back, before)
finally:
    try:
        if ws:
            ws.close()
    except Exception:
        pass
    p.terminate()

print("截图 /tmp/_pkadd.png")
print("%d 通过 / %d 失败" % (sum(res), len(res) - sum(res)))
sys.exit(0 if all(res) else 1)
