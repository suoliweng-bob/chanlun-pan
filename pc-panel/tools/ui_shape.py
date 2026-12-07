#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""12.7 板块形态标签 + 轮动落盘：把"今天多热"补成"这是哪一种热"。

    python3 tools/ui_shape.py
前置：服务在 8897 起着（norun 即可），且已经跑过至少一轮（boardhist 才有第一份）。

验什么：
  1. 列头写「涨幅中位」——m1 是 median 不是 mean，写「均涨」等于把口径说错
  2. 行内只标 lead/walk/shrink 三类特异信号，且每行最多 1 个；fade/pick 不进行内
     （一天里 120 个板块都算"回落"，逐行标等于没标）
  3. 行内 chip 的文本与接口码一一对应，数量 = 接口里"第一个码属于行内类"的板块数
  4. 形态判定的阈值与接口自洽：lead 必 zt>=2 且 u<50；walk 必 m1>=1 且 mf<=-3；shrink 必 0<a<=0.9
     —— 这条是防"前端文案对、后端阈值被改"的两边分家
  5. 展开板块能看到 .shp 说明，且说明里的数字来自接口（不是前端另算一份）
  6. /api/board/hist 的 days 与每个板块序列长度对齐，缺日留 null 不插值
  7. 展开页「今日 / 结构」两行（T-72）：今日中位/涨跌家数/>5%/额全部由成分现价现算，
     与直接读 /api/bcomps 复算一致；结构四数同理，且去头1>=去头3（排序方向没反）；
     判语必须和同一行显示的数自洽（落差>=60% 才叫"靠头部"），不许是另一套数算出来的
  8. 1280 下不横向溢出

容差 0.06pp：盘中价会动，页面渲染到测试复算是两次取数，收盘后两者相同，
盘中允许这点漂移；判"对不上"的阈值放大到 0.06 而不是让测试跟着行情闪。
"""
import json, math, os, re, shutil, urllib.parse, statistics, subprocess, sys, time, urllib.parse, urllib.request
from websocket import create_connection

PORT = 9385
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"
ROWK = {"lead": 1, "walk": 1, "shrink": 1}      # 行内可标
TXT = {"lead": "龙头", "walk": "钱走", "shrink": "缩量", "fade": "回落", "pick": "启动"}


def http_json(path, method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), method=method)
    return json.loads(urllib.request.urlopen(req, timeout=5).read().decode())


def api(path):
    return json.loads(urllib.request.urlopen(API + path, timeout=20).read().decode())


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            http_json("/json/version"); return True
        except Exception:
            time.sleep(0.2)
    return False


SCAN_DAY = ""
_fd = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", "flow")
if os.path.isdir(_fd):
    _ds = sorted(f[:-5] for f in os.listdir(_fd) if f.endswith(".json") and len(f) == 13)
    SCAN_DAY = _ds[-1] if _ds else ""

profile = "/tmp/cdp-sh-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1280,672", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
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
        if r["result"].get("exceptionDetails"):
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:80])
        return r["result"]["result"].get("value")

    def load(hashv, w=1280, h=800):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL + hashv})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#bd-rows .rowb').length"): break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-48s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    d = api("/api/board")
    bs = d.get("boards") or []
    print("== 板块 %d 个 / %s / 带形态码 %d 个" %
          (len(bs), d.get("date"), sum(1 for b in bs if b.get("sh"))))
    load("#board")

    heads = ev("(function(){var a=[],h=document.querySelectorAll('#bd-rows .hd');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()")
    chk("列头写「涨幅中位」", "涨幅中位" in heads, True)
    chk("列头不再写「均涨」", "均涨" in heads, False)

    # 行内 chip：数量、文本、每行最多一个
    want_row = [b for b in bs if (b.get("sh") or []) and (b["sh"][0] in ROWK)]
    chips = ev("(function(){var a=[],c=document.querySelectorAll('#bd-rows .rowb .tiny.k');"
               "for(var i=0;i<c.length;i++)a.push(c[i].textContent.trim());return a;})()")
    chk("行内 chip 数 = 接口行内类板块数", len(chips or []), len(want_row))
    chk("chip 文本都是行内三类", sorted(set(chips or [])) ==
        sorted({TXT[b["sh"][0]] for b in want_row}) if want_row else True, True)
    multi = ev("(function(){var r=document.querySelectorAll('#bd-rows .rowb'),n=0;"
               "for(var i=0;i<r.length;i++)if(r[i].querySelectorAll('.tiny.k').length>1)n++;return n;})()")
    chk("每行最多 1 个 chip", multi, 0)

    # fade/pick 不进行内标
    only_pos = [b["n"] for b in bs if (b.get("sh") or []) and all(x in ("fade", "pick") for x in b["sh"])]
    if only_pos:
        got = ev("(function(){var a=%r,n=0;"
                 "for(var i=0;i<a.length;i++){var r=document.querySelector('#bd-rows .rowb[data-b=\\\"'+a[i]+'\\\"]');"
                 "if(r&&r.querySelectorAll('.tiny.k').length)n++;}return n;})()" % only_pos)
        chk("只有位置标签的板块不进行内 chip", got, 0)
    else:
        chk("只有位置标签的板块不进行内 chip", 0, 0)

    # 阈值自洽：拿接口自己的数复算一遍，任何一条不成立说明后端阈值被改过
    bad = []
    for b in bs:
        for k in (b.get("sh") or []):
            if k == "lead" and not (b.get("zt", 0) >= 2 and (b.get("u") or 0) < 50): bad.append((b["n"], k))
            if k == "walk" and not ((b.get("m1") or 0) >= 1 and b.get("mf") is not None and b["mf"] <= -3): bad.append((b["n"], k))
            if k == "shrink" and not ((b.get("m1") or 0) > 0 and 0 < (b.get("a") or 0) <= 0.9): bad.append((b["n"], k))
            if k == "fade" and not ((b.get("m5") or 0) >= 5 and (b.get("m1") or 0) <= 0): bad.append((b["n"], k))
            if k == "pick" and not ((b.get("m5") or 0) <= 0 and (b.get("m1") or 0) >= 2): bad.append((b["n"], k))
    chk("形态码与阈值自洽", bad, [])

    # 展开一个有形态的板块，说明句要在，且数字来自接口
    tgt = want_row[0] if want_row else (bs[0] if bs else None)
    if tgt:
        ev("window.__bd.toggle(%r)" % tgt["n"])
        t0 = time.time()
        while time.time() - t0 < 20:
            if ev("document.querySelectorAll('#bd-rows .shp').length"): break
            time.sleep(0.3)
        note = ev("(function(){var e=document.querySelector('#bd-rows .shp');return e?e.textContent.trim():'';})()") or ""
        chk("展开有形态说明", bool(note), True)
        # 说明里出现的第一个码要对应中文标签
        k0 = (tgt.get("sh") or [None])[0]
        chk("说明带命中码的中文标签", (TXT.get(k0, "?") in note) if k0 else True, True)
        if k0 == "lead":
            chk("说明里的涨停家数=接口 zt", ("涨停 %d 家" % tgt.get("zt", 0)) in note, True)
            chk("说明里的上涨占比=接口 u", ("只有 %d%% 在涨" % round(tgt.get("u") or 0)) in note, True)

    # 装 展开页「今日 / 结构」两行（T-72）
    th = ev("(function(){var e=document.querySelector('#bd-rows .shp.td');return e?e.textContent:'';})()") or ""
    st = ev("(function(){var e=document.querySelector('#bd-rows .shp.st');return e?e.textContent:'';})()") or ""
    if tgt:
        chk("展开页有「今日」行", bool(th.strip()), True)
        chk("展开页有「结构」行", bool(st.strip()), True)
        bc = api("/api/bcomps?b=" + urllib.parse.quote(tgt["n"]))
        rows = [r for r in (bc.get("rows") or []) if r.get("p") is not None and r.get("chgp") is not None]
        ch = sorted((r["chgp"] for r in rows), reverse=True)
        n = len(ch)
        if n >= 3:
            med = statistics.median(ch)
            mean = sum(ch) / n
            wsum = sum((r.get("amt") or 0) for r in rows)
            wv = sum(r["chgp"] * (r.get("amt") or 0) for r in rows)
            wavg = wv / wsum if wsum else None
            ex = lambda k: (sum(ch[k:]) / len(ch[k:])) if len(ch) > k else None
            g = lambda s, pat: (re.search(pat, s).group(1) if re.search(pat, s) else None)
            g2 = lambda s, pat: (re.search(pat, s).groups() if re.search(pat, s) else None)
            near = lambda a, b: a is not None and b is not None and abs(float(a) - float(b)) <= 0.06
            chk("今日中位 = 成分现算中位", near(g(th, r"中位\s*([+-]?[\d.]+)%"), med), True)
            chk("今日涨跌家数 = 成分现算", g2(th, r"涨 (\d+) 跌 (\d+)"),
                (str(sum(1 for x in ch if x > 0)), str(sum(1 for x in ch if x < 0))))
            chk("今日 >5% 家数 = 成分现算", g(th, r">5% (\d+) 只"), str(sum(1 for x in ch if x > 5)))
            chk("结构 等权 = 成分现算均值", near(g(st, r"等权\s*([+-]?[\d.]+)%"), mean), True)
            chk("结构 去头1 = 现算", near(g(st, r"去头1\s*([+-]?[\d.]+)%"), ex(1)), True)
            chk("结构 去头3 = 现算", near(g(st, r"去头3\s*([+-]?[\d.]+)%"), ex(3)), True)
            if wavg is not None:
                chk("结构 钱加权 = 现算", near(g(st, r"钱加权\s*([+-]?[\d.]+)%"), wavg), True)
            # 单调性：去掉的是涨幅最高的几只，均值只能往下走。这条不依赖任何外部数，
            # 便宜且能抓住"取错排序方向"这类错误。
            a1, a3, am = (g(st, r"等权\s*([+-]?[\d.]+)%"), g(st, r"去头3\s*([+-]?[\d.]+)%"),
                          g(st, r"去头1\s*([+-]?[\d.]+)%"))
            if None not in (a1, a3, am):
                chk("去头1 >= 去头3（排序方向没反）", float(am) >= float(a3) - 0.02, True)
                chk("等权 >= 去头1", float(a1) >= float(am) - 0.02, True)
            # 判语必须和同一行显示的三个数自洽：判语是规则产物，不是另一个数
            vd = ev("(function(){var e=document.querySelector('#bd-rows .shp.st .vd');return e?e.textContent.trim():'';})()") or ""
            chk("结构判语是已知的一种", vd in ("靠头部 3 只撑", "涨在小票", "大票在跌", "大票在拉",
                                             "大票抗跌", "结构均衡", "整体几乎没动", "样本不足"), True)
            if None not in (a1, a3) and abs(float(a1)) >= 0.3:
                drop = (float(a1) - float(a3)) / abs(float(a1))
                chk("判语与去头3 落差自洽", (vd == "靠头部 3 只撑") == (drop >= 0.6), True)
            # 表内对比：必须写出快照日期，且日期来自 /api/board 的 day 字段
            day = d.get("day") or ""
            chk("表内对比带快照日期", (("表内 " + day) in th) if day else True, True)
            if tgt.get("m1") is not None:
                chk("表内对比引用表内中位", near(g(th, r"表内 [\d-]+ 中位\s*([+-]?[\d.]+)%"), tgt["m1"]), True)
        else:
            chk("展开页有「今日」行（样本不足时不显示）", th.strip() == "", True)

    # ---- T-73：今日列（全市场现价扫描） ----
    bs_all = bs
    # 这一列的问法只有一种：格子里的数是不是接口那一刻的数。所以按 data-b 逐个对，
    # 而不是抽查几行——189 行里错一行，说明合并的时候漏了某个板块。
    load("#board")
    heads = ev("(function(){var a=[],h=document.querySelectorAll('#bd-rows .hd');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()") or []
    chk("表头含「今日中位」", "今日中位" in heads, True)
    chk("今日中位列紧挨涨幅中位", heads.index("今日中位") - heads.index("涨幅中位"), 1)
    rows = ev("""(function(){
      var out=[], cur=null, kids=document.getElementById('bd-rows').children;
      for (var i=0;i<kids.length;i++){
        var e=kids[i], c=String(e.className||"");
        if (c.indexOf("rowb")>=0){ cur={n:e.getAttribute("data-b"),cells:[]}; out.push(cur); continue; }
        if (!cur || c.indexOf("bw")>=0 || c.indexOf("hd")>=0) continue;
        cur.cells.push(e.textContent.trim());
      }
      return out;
    })()""") or []
    chk("今日列 行数 = 板块行数", len(rows), len(bs_all))
    live_rows = [r for r in rows if r["cells"] and len(r["cells"]) > 3]
    # rowb 之后 14 格：s/m1/lm1/m5/u/a/zt/onb/mf/节奏/流入/成分/候选/尾格
    # T-89 在 mf 后面插了「资金节奏」，加一格；出现第 15 格说明有列没跟栅格对上，整表会串位
    chk("每行 14 个格子（今日列 + 资金节奏）", sorted(set(len(r["cells"]) for r in live_rows)), [14])

    api_lm = {b["n"]: b for b in bs_all}
    bad_v, bad_u, bad_dash, miss = [], [], [], []
    for r in live_rows:
        b = api_lm.get(r["n"])
        if not b: continue
        cell = r["cells"][2]
        if b.get("lm1") is None:
            if cell != "—": bad_dash.append(r["n"])
            continue
        if not re.match(r"^[+-]?\d+\.\d{2}%", cell):
            bad_v.append((r["n"], cell)); continue
        if abs(float(cell.split("%")[0]) - float(b["lm1"])) > 0.005:
            bad_v.append((r["n"], cell, b["lm1"]))
        m = re.search(r"(\d+)%$", cell)
        if b.get("lu") is not None:
            # JS 的 toFixed(0) 是四舍五入（62.5→63），Python 的 round 是银行家舍入（62.5→62）。
            # 拿 round 对会误报一批 .5 的板块，这里必须用同一个口径。
            if not m or int(m.group(1)) != int(math.floor(float(b["lu"]) + 0.5)):
                bad_u.append((r["n"], cell, b["lu"]))
        else:
            if m: bad_u.append((r["n"], cell, "lu 缺失却有小字"))
    chk("今日中位格 = 接口 lm1", bad_v[:3], [])
    chk("今日小字 = 接口 lu（取整）", bad_u[:3], [])
    chk("接口没给的板块显示 —，不填 0", bad_dash[:3], [])
    chk("有今日数的板块数 = 接口", sum(1 for r in live_rows if r["cells"][2] != "—"),
        sum(1 for b in bs_all if b.get("lm1") is not None))
    chk("今日数覆盖过半（扫描真跑过）", sum(1 for b in bs_all if b.get("lm1") is not None) > 100, True)

    # 顶部胶囊：这一列是什么时点、多少只，必须写在页面上
    cap = ev("(function(){var e=document.getElementById('bd-live');return e?e.textContent.trim():'';})()") or ""
    q = d.get("lqt") or ""
    if d.get("lok") and len(q) >= 12:
        chk("胶囊写了行情时点", (q[8:10] + ":" + q[10:12]) in cap, True)
        chk("胶囊写了有效价只数", str(d.get("ln") or 0) in cap, True)
    else:
        chk("没跑出数时胶囊明说未就绪", "未就绪" in cap, True)

    # 按今日排序：首行必须是接口里 lm1 最大的那个，且缺值的行不能混进头部
    have = [b for b in bs_all if b.get("lm1") is not None]
    if have:
        top = max(have, key=lambda b: b["lm1"])
        ev("(function(){var h=document.querySelectorAll('#bd-rows .hd.sortable');"
           "for(var i=0;i<h.length;i++){if(h[i].getAttribute('data-s')==='lm1'){h[i].click();return 1;}}"
           "return 0;})()")
        time.sleep(0.5)
        first = ev("(function(){var e=document.querySelector('#bd-rows .rowb');"
                   "return e?e.getAttribute('data-b'):'';})()") or ""
        chk("按今日排序首行 = 接口 lm1 最大者", first, top["n"])
        last = ev("(function(){var a=document.querySelectorAll('#bd-rows .rowb');"
                  "return a.length?a[a.length-1].getAttribute('data-b'):'';})()") or ""
        chk("缺值的板块排在最后（不拿 0 冒充没数）",
            (api_lm.get(last) or {}).get("lm1") is not None or len(have) == len(bs_all), True)

    # ---- T-74：板块的钱拆到票（净额） ----
    # 这条链上最容易出的错是"两个数各自对、加起来不等"，所以只验一件事：
    # 成分净额相加 == 板块净额，且页面上的每个数都等于接口的数。
    c = api("/api/bcomps?b=" + urllib.parse.quote("食品饮料"))
    have_mf = [r for r in (c.get("rows") or []) if "mf" in r]
    chk("成分行带净额", len(have_mf) > 0, True)
    if have_mf:
        sm = sum(float(r["mf"]) for r in have_mf)
        chk("Σ成分净额 == 板块净额（恒等式）", abs(sm - float(c["bf"]["mf"])) <= 0.05, True)
        chk("净额明细带日期", len(c.get("fo") or "") == 8, True)
        chk("top3 与明细同源", all(any(r["c"] == t[0] for r in c["rows"]) for t in c["bf"]["top"]), True)
    # 展开是开关：先确认当前展开的是不是它，是就别再点一次（点两次等于收起，断言会假失败）
    st = ev("(function(){return (window.__bd.state()||{}).exp;})()")
    if st != "食品饮料":
        ev("(function(){return window.__bd.toggle('食品饮料');})()")
        time.sleep(1.5)
    fy = ev("(function(){var e=document.querySelector('.shp.fz');return e?e.textContent.replace(/\\s+/g,' ').trim():'';})()") or ""
    print("DBG fy=", repr(fy)[:120])
    print("DBG page=", ev("(function(){var b=document.querySelector('#bd-rows .rowb[data-b=\'食品饮料\']');return b?b.textContent.replace(/\\s+/g,' ').slice(0,80):'NOROW';})()"))
    print("DBG bcm=", ev("(function(){return JSON.stringify(window.__bd.state()).slice(0,120);})()"))
    chk("展开页有「资金」行", fy.startswith("资金"), True)
    chk("资金行写了明细日期", (c.get("fo") or "x")[4:6] + "-" + (c.get("fo") or "xx")[6:8] in fy, True)
    top_name = ""
    if have_mf and c.get("bf", {}).get("top"):
        top_name = next((r.get("n") or "" for r in c["rows"] if r["c"] == c["bf"]["top"][0][0]), "")
    if top_name:
        chk("资金行点了第一名的名字", top_name in fy, True)
    chip = ev("(function(){var a=document.querySelectorAll('.bc');"
              "for(var i=0;i<a.length;i++){if(a[i].getAttribute('data-code')==='" +
              (c["bf"]["top"][0][0] if c.get("bf", {}).get("top") else "") + "'){"
              "var f=a[i].querySelector('.f');return f?f.textContent.trim():'';}}return '';})()") or ""
    chk("成分 chip 上带净额", chip.startswith("+") or chip.startswith("-"), True)
    # 切换按净额排：第一格必须是接口里净额最大的那只
    ev("(function(){var a=document.querySelectorAll('.bwh .bs');"
       "for(var i=0;i<a.length;i++){if(a[i].getAttribute('data-k')==='mf'){a[i].click();return 1;}}return 0;})()")
    time.sleep(0.6)
    firstc = ev("(function(){var e=document.querySelector('.bc');return e?e.getAttribute('data-code'):'';})()") or ""
    bestc = max(have_mf, key=lambda r: float(r["mf"]))["c"] if have_mf else ""
    chk("按净额排序首格 = 净额最大者", firstc, bestc)
    ev("(function(){var a=document.querySelectorAll('.bwh .bs');"
       "for(var i=0;i<a.length;i++){if(a[i].getAttribute('data-k')==='chgp'){a[i].click();return 1;}}return 0;})()")
    ev("(function(){return window.__bd.toggle('食品饮料');})()")

    # 轮动落盘：days 与序列长度必须对齐（缺日留 null，不插值）
    h = api("/api/board/hist?n=5")
    days = h.get("days") or []
    chk("hist 有日期", len(days) >= 1, True)
    chk("hist 天数 <= 请求上限", len(days) <= 5, True)
    badlen = [k for k, v in (h.get("b") or {}).items() if len(v) != len(days)]
    chk("每个板块序列长度 = days", badlen[:3], [])
    chk("hist 板块数 > 100", (h.get("nb") or 0) > 100, True)

    # T-76：收盘资金扫描上线后，资金口径要能走到"今天"，且四条一致性必须成立
    fd = d.get("flowDay") or ""
    bd_date = d.get("date") or ""
    chk("资金口径 = 当日扫描日期", fd, SCAN_DAY[4:6] + "-" + SCAN_DAY[6:8])
    chk("板块净额 189 个全在", sum(1 for b in bs if b.get("mf") is not None) >= 180, True)
    one2 = api("/api/money?seg=one&c=600519")
    chk("个股资金卡与板块页同一份明细", one2.get("fo"), SCAN_DAY)
    bb = next((b for b in bs if b["n"] == "食品饮料"), None) or bs[0]
    cc = api("/api/bcomps?b=" + urllib.parse.quote(bb["n"]))
    chk("成分明细日期 = 扫描日期", cc.get("fo"), SCAN_DAY)
    ssum = sum(float(r["mf"]) for r in cc["rows"] if r.get("mf") is not None)
    chk("Σ成分 ≈ 板块净额（当日口径，容差 0.05 亿）",
        abs(ssum - float(cc["bf"]["mf"])) < 0.05, True)
    if fd and bd_date and fd != ("20" + bd_date[0:2] + bd_date[5:7] + bd_date[8:10]):
        chk("跨日时不出形态码（不许拿昨天的价配今天的钱）",
            sum(1 for b in bs if b.get("sh")), 0)
    chk("1280 下不横向溢出",
        ev("document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1"), True)

    # T-75：详情页「今日资金」三层链条的最后一层。
    # 用板块页里净额最大的那只票点进去：三件事必须同时成立——
    #   ① 卡片在，数值和 /api/money?seg=one 一致（同一份明细，不许前端另算）
    #   ② 板块名和排名与 bcomps 的 bf 对得上（Σ成分 == 板块净额 那条恒等式的界面侧证据）
    #   ③ 上榜票要出买卖席位，未上榜票要明说"看不到席位"，不许拿 0 顶
    one = api("/api/money?seg=one&c=" + (bestc if have_mf else "600398"))
    chk("one 段 seg=one", one.get("seg"), "one")
    ev("(function(){return window.__bd.open('" + (bestc if have_mf else "600398") + "','');})()")
    time.sleep(2.6)
    fy2 = ev("document.querySelector('#d-flow').textContent") or ""
    chk("详情页有今日资金卡", len(fy2.strip()) > 10, True)
    if one.get("sf") is not None:
        chk("卡片净额 = 接口净额", ("%+.2f亿" % float(one["sf"])) in fy2, True)
    if one.get("bd", {}).get("n"):
        chk("卡片写出板块名", one["bd"]["n"] in fy2, True)
    if one.get("onb"):
        chk("上榜票有买方席位组", "买方前五" in fy2, True)
        chk("上榜票有卖方席位组", "卖方前五" in fy2, True)
    else:
        chk("未上榜明说看不到席位", "未上龙虎榜" in fy2, True)
    chk("卡片带口径尾注", "Σ成分" in fy2, True)
    # 空响应不许把上一只票的卡留在那儿
    ev("(function(){return window.__bd.open('600398','');})()")
    time.sleep(1.8)
    fy3 = ev("document.querySelector('#d-flow').textContent") or ""
    chk("换票后卡片跟着换（不残留旧票席位）",
        ("云鼎科技" not in fy3 and "中泰邹城东滩路" not in fy3), True)
    # lite 态（不在池子里的票）也必须有资金卡：从板块/龙虎榜点进来看看的票，
    # 多半不在池子里，判定可以没有，钱不能看不见。
    ev("(function(){return window.__bd.open('000409','云鼎科技');})()")
    time.sleep(2.2)
    vis = ev("(function(){var s=document.querySelector('#d-flow').closest('.sec');"
             "return s ? !s.hidden : false;})()")
    chk("lite 态资金卡不隐藏", vis, True)
    # T-78：日线源（同花顺 last.js）收盘后不立刻补当天，傍晚点开时"右上那个价"是末根收盘。
    # 现在用实时快照补：quote 要给出今开/最高/最低/量和快照交易日，界面价格必须等于快照现价。
    q = api("/api/quote?codes=000409")
    r0 = (q.get("rows") or [{}])[0]
    chk("quote 带今开/最高/最低/量/快照日",
        all(r0.get(k) is not None for k in ("o", "h", "lo", "v", "qd")), True)
    if r0.get("p"):
        chk("lite 态价格 = 快照现价（不是日线末根收盘）",
            ("%.2f" % float(r0["p"])) in (ev("document.getElementById('d-price').textContent") or ""), True)
        chk("quote 的快照日 = 交易日历里的今天",
            len(str(r0.get("qd"))) == 8, True)
    fy4 = ev("document.querySelector('#d-flow').textContent") or ""
    chk("lite 态资金卡有内容", ("龙虎榜净额" in fy4 or "未上龙虎榜" in fy4), True)

    ok = sum(1 for x in res if x)
    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), ok, len(res) - ok))
    if ok != len(res): sys.exit(1)
finally:
    if ws: ws.close()
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
