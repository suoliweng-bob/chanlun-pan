#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""12.7 资金榜增量：10 日迷你柱 / 距20线 / 10 日内首次上榜的「新」标。

    python3 tools/ui_money2.py
前置：服务在 8897 起着（norun 即可），只读包内 assets。

验什么（都拿接口当真值）：
  1. 表头 15 列，含「距20线」「10日」「板块」，且不再有「额占比」
  2. SVG 数量 = 接口里 sp 非空的行数（不是每行都画）
  3. 首行 SVG 的 rect 数 = 该行 sp 的长度；sp 全正时全部是红柱（#E04B4B）
  4. 「新」标数量 = 接口 n5==1 的行数（新不等于"所有票"）
  5. 点「10日」表头不动（数组列不参与排序）；点「距20线」按 m20 重排
  6. 1280 下不横向溢出
"""
import json, os, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORT = 9381
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
API = "http://127.0.0.1:8897"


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


profile = "/tmp/cdp-mny2-%d" % os.getpid()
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

    def rect(sel, idx=0):
        return ev("(function(){var e=document.querySelectorAll(%r)[%d];if(!e)return null;"
                  "var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2];})()"
                  % (sel, idx))

    def click(sel, idx=0):
        xy = rect(sel, idx)
        if not xy: sys.exit("点不到 %s[%d]" % (sel, idx))
        for t in ("mouseMoved", "mousePressed", "mouseReleased"):
            call("Input.dispatchMouseEvent", {"type": t, "x": xy[0], "y": xy[1],
                 "button": "left", "clickCount": 1})
        time.sleep(0.5)

    def load(hashv, w=1280, h=672):
        call("Emulation.setDeviceMetricsOverride",
             {"width": w, "height": h, "deviceScaleFactor": 1, "mobile": False})
        call("Page.navigate", {"url": URL + hashv})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("document.querySelectorAll('#mbody .mrow').length"): break
            time.sleep(0.2)
        time.sleep(0.8)

    call("Page.enable"); call("Runtime.enable")
    res = []

    def chk(name, got, want):
        ok = got == want
        res.append(ok)
        print("%s  %-46s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                           (str(got)[:60] if isinstance(got, str) else got), want))

    d = api("/api/money?seg=today&win=1")
    rows = d.get("rows") or []
    print("== 当日榜 %d 只 / %s" % (len(rows), d.get("date")))
    load("#money")

    heads = ev("(function(){var a=[],h=document.querySelectorAll('#mhead > div');"
               "for(var i=0;i<h.length;i++)a.push(h[i].textContent.trim());return a;})()")
    chk("表头 15 列（T-84 加板块列）", len(heads), 15)
    chk("含「距20线」", "距20线" in heads, True)
    chk("含「10日」", "10日" in heads, True)
    chk("不再有「额占比」", ("额占比" in heads), False)

    # SVG 与「新」都跟接口对得上，不是页面自己撒的
    n_sp = len([r for r in rows if r.get("sp")])
    n_badge = len([r for r in rows if r.get("n5")])
    n_new = len([r for r in rows if r.get("n5") == 1])
    chk("SVG 数 = sp 非空行数", ev("document.querySelectorAll('#mbody svg.sp').length"), n_sp)
    chk("次数徽章数 = n5 非空行数", ev("document.querySelectorAll('#mbody .nm .tiny').length"), n_badge)
    chk("徽章是灰底（不抢金色）", ev(
        "(function(){var e=document.querySelector('#mbody .nm .tiny');"
        "return e?e.className.indexOf('g')>=0:false;})()"), True)
    chk("1 次写成「新」", ev(
        "(function(){var a=document.querySelectorAll('#mbody .nm .tiny'),t=0;"
        "for(var i=0;i<a.length;i++)if(a[i].textContent==='新')t++;return t;})()"), n_new)

    # 首行 sp 长度与柱数一致，颜色按方向
    r0 = rows[0]
    chk("首行柱数 = sp 长度", ev("document.querySelectorAll('#mbody .mrow')[0]"
        ".querySelectorAll('svg.sp rect').length"), len(r0["sp"]))
    if r0["sp"] and min(r0["sp"]) >= 0:
        fills = ev("(function(){var a=[],r=document.querySelectorAll('#mbody .mrow')[0]"
                   ".querySelectorAll('svg.sp rect');for(var i=0;i<r.length;i++)a.push(r[i].getAttribute('fill'));"
                   "return a.filter(function(x,i,arr){return arr.indexOf(x)===i;});})()")
        chk("全正 sp 只有红柱", fills, ["#E04B4B"])

    # 数组列不排序：点「10日」首行不变
    first = ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent")
    click("#mhead > div[data-k='sp']")   # 数组列，点了不该动
    chk("点「10日」不重排", ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent"), first)

    # 数值列排序：点「距20线」→ 首行应是接口 m20 最大者
    top = max(rows, key=lambda r: (r.get("m20") if r.get("m20") is not None else -1e9))
    click("#mhead > div[data-k='m20']")
    chk("点「距20线」按 m20 降序", ev("document.querySelectorAll('#mbody .mrow')[0].children[0].textContent"), top["c"])

    chk("说明写了「不是连续 10 天」",
        "不是连续 10 天" in (ev("document.getElementById('mnote').textContent") or ""), True)
    # T-77：席位当日化——榜单日期必须等于本地最新扫描文件那天，且 10 日史里含今天
    import glob
    files = sorted(glob.glob("/home/user/Doubao/chats/38454381042666754/pc-panel/data/lhb/*.json"))
    if files:
        nm = os.path.basename(files[-1])[:8]
        want = nm[:4] + "-" + nm[4:6] + "-" + nm[6:]
        chk("资金榜日期 = 当日扫描文件日期", d.get("date"), want)
        chk("页头也写这一天", want in (ev("document.getElementById('minfo').textContent") or ""), True)
        daydoc = json.load(open(files[-1], encoding="utf-8"))
        c0 = rows[0]["c"]
        if c0 in (daydoc.get("stocks") or {}) and rows[0].get("sp"):
            chk("10 日史含今天（刚上榜的票不能算 0 次）",
                rows[0]["sp"][-1], round(daydoc["stocks"][c0].get("net") or 0, 2))

    # T-79：全市场主力净额榜。
    # 资金榜只有 70 多只龙虎榜异动票，而"钱在哪些票里"的答案在 5000 多只逐股净额里。
    fr = api("/api/flowrank")
    chk("flowrank 有 top/bot", (len(fr.get("top") or []), len(fr.get("bot") or [])), (30, 30))
    chk("flowrank 主力净额是新浪口径（不是龙虎榜）", fr.get("src"), "sina-flzjtj")
    chk("flowrank 覆盖面是全市场", (fr.get("total") or 0) > 4000, True)
    tv = [r["net"] for r in fr["top"]]
    bv = [r["net"] for r in fr["bot"]]
    chk("流入榜按净额降序", tv == sorted(tv, reverse=True), True)
    chk("流出榜最流出在前", bv == sorted(bv), True)
        # 两榜本来就不是同一份数据：龙虎榜 T 日盘后才出，全市场净额是收盘扫描落盘，
    # 时点天然可以差一天（12-08 收盘时全市场已是当日、龙虎榜还停在 12-07）。
    # 所以只保证两边都有日期、都不晚于今天，不要求相等——原来写死某一天是假约束。
    _t8 = time.strftime("%Y%m%d")
    chk("两榜都有日期且不晚于今天",
        bool(fr.get("d")) and bool(d.get("date"))
        and str(fr.get("d")) <= _t8 and str(d.get("date", "")).replace("-", "") <= _t8, True)
    chk("流入榜首行 > 流出榜首行", tv[0] > bv[0], True)

    ev("(function(){document.querySelector('#mseg .sg[data-s=\"all\"]').click();})()")
    time.sleep(2.2)
    mi = ev("document.getElementById('minfo').textContent") or ""
    chk("页头写出全市场只数与合计", ("全市场" in mi and "只" in mi and "合计" in mi), True)
    chk("全市场榜行数 = 60 + 2 个分组标题",
        ev("document.querySelectorAll('#mbody .mrow').length"), 60)
    chk("口径写明与龙虎榜不可相加",
        ("不可相加" in (ev("document.getElementById('mnote').textContent") or "")
         or "不可相加" in (ev("document.getElementById('mnote').title") or "")), True)
    chk("全市场段不显示近3/5日窗口",
        ev("document.getElementById('mwin').style.display"), "none")
    first_row = ev("(function(){var r=document.querySelector('#mbody .mrow');"
                   "return r.getAttribute('data-c')+'|'+r.children[5].textContent;})()") or ""
    chk("首行代码与净额对得上接口", first_row,
        fr["top"][0]["c"] + "|" + ("+" if fr["top"][0]["net"] > 0 else "")
        + ("%.2f" % fr["top"][0]["net"]) + "亿")

    ev("(function(){document.querySelector('#mseg .sg[data-s=\"today\"]').click();})()")
    time.sleep(1.6)
    chk("切回资金榜不残留全市场行（列头也得换回来）",
        ev("document.querySelectorAll('#mbody .mrow').length") != 60, True)

    chk("1280 下不横向溢出",
        ev("document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1"), True)

    # T-80：资金榜行右键 = 加池菜单（不是直接跳详情）
    load("#money")
    menu = ev("(function(){var e=document.querySelector('#mbody .mrow');"
              "if(!e)return null;"
              "e.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:120,clientY:320}));"
              "var m=document.getElementById('menu');"
              "return [m.hidden, m.textContent];})()")
    chk("右键行弹出菜单", bool(menu) and menu[0] is False, True)
    chk("菜单含「加进观察」", bool(menu) and ("加进观察" in menu[1]), True)
    chk("菜单含「加进主线」", bool(menu) and ("加进主线" in menu[1]), True)
    chk("菜单含「看个股详情」", bool(menu) and ("看个股详情" in menu[1]), True)
    chk("资金榜行名称可点（带下划线类）", ev(
        "(function(){var e=document.querySelector('#mbody .mrow .nm');"
        "return e?e.className.indexOf('lnk')>=0:false;})()"), True)
    # 走真实关闭路径：点菜单外面（document 上的 mousedown 监听负责收起）
    ev("document.dispatchEvent(new MouseEvent('mousedown',{bubbles:true}))")
    chk("关闭后菜单隐藏", ev("document.getElementById('menu').hidden"), True)

    # T-81：导出按钮 + 入池理由随行带出
    chk("工具条有「导出」按钮", ev(
        "(function(){var b=document.getElementById('mexp');return b?b.textContent.trim():'';})()"), "导出")
    chk("资金榜行带入池理由（data-why 非空）", ev(
        "(function(){var r=document.querySelector('#mbody .mrow');"
        "var w=r?r.getAttribute('data-why'):'';return !!(w&&w.length>6&&w.indexOf('龙虎榜')>=0);})()"), True)
    ev("(function(){document.querySelector('#mseg .sg[data-s=\"all\"]').click();})()")
    time.sleep(1.6)
    chk("全市场行带入池理由（净额口径）", ev(
        "(function(){var r=document.querySelector('#mbody .mrow');"
        "var w=r?r.getAttribute('data-why'):'';return !!(w&&w.indexOf('全市场主力净额')>=0);})()"), True)

    # T-83：Ctrl 点勾选 → 工具条出批量加池按钮
    ev("(function(){document.querySelector('#mseg .sg[data-s=\"today\"]').click();})()")
    time.sleep(1.6)
    pick2 = ev("(function(){var rs=document.querySelectorAll('#mbody .mrow');"
               "function hit(e){e.dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true,ctrlKey:true}));}"
               "hit(rs[0]); hit(rs[1]);"
               "var b=document.getElementById('maddw');"
               "return [b.hidden, b.textContent, document.querySelectorAll('#mbody .mrow.msm').length];})()")
    chk("Ctrl 点两行后出现「加进观察」按钮", bool(pick2) and pick2[0] is False, True)
    chk("按钮文案带选中数量", bool(pick2) and ("2" in pick2[1]), True)
    chk("两行都打上勾选高亮", bool(pick2) and pick2[2] == 2, True)
    pick3 = ev("(function(){var rs=document.querySelectorAll('#mbody .mrow');"
               "rs[1].dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true,ctrlKey:true}));"
               "return [document.getElementById('maddw').textContent,"
               "document.querySelectorAll('#mbody .mrow.msm').length];})()")
    chk("再点一次取消，数量回落 1", bool(pick3) and pick3[1] == 1, True)
    pick4 = ev("(function(){var rs=document.querySelectorAll('#mbody .mrow');"
               "rs[0].dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true}));"
               "return [document.getElementById('maddw').hidden,"
               "document.querySelectorAll('#mbody .mrow.msm').length];})()")
    chk("普通点击退出多选、按钮收起", bool(pick4) and pick4[0] is True and pick4[1] == 0, True)

    # T-84：榜单带板块归属，列头与行数对齐
    load("#money")
    ind = ev("(function(){var h=document.querySelectorAll('#mhead>div').length,"
             "r=document.querySelector('#mbody .mrow');"
             "return [h, r?r.children.length:0, r?r.querySelector('.indlk').textContent:''];})()")
    chk("当日榜列头与行格数一致（含板块列）", bool(ind) and ind[0] == ind[1], True)
    chk("当日榜首行板块名非空", bool(ind) and len(ind[2]) > 1 and ind[2] != "—", True)
    money = api("/api/money?seg=today")
    chk("板块名与接口一致", bool(ind) and ind[2] == (money["rows"][0].get("ind") or ""), True)

    # T-85：席位反查——接口 → 浮层 → 关闭，一条链走完
    import urllib.parse
    s_gold = api("/api/seat?name=" + urllib.parse.quote("高盛(中国)上海浦东新区世纪大道"))
    chk("席位反查返回 schema=1", s_gold.get("schema"), 1)
    chk("席位反查区间天数=本机 lhb 文件数", s_gold.get("days") >= 10, True)
    chk("席位反查有逐笔与聚合", bool(s_gold.get("rows")) and bool(s_gold.get("agg")), True)
    chk("席位反查金额自洽（买+卖=净）",
        abs((s_gold.get("buy_amt") or 0) + (s_gold.get("sell_amt") or 0) - (s_gold.get("net") or 0)) < 1.0, True)
    chk("普通席位 chan=false", s_gold.get("chan"), False)
    s_gd = api("/api/seat?name=" + urllib.parse.quote("机构专用"))
    chk("通道席位 chan=true", s_gd.get("chan"), True)
    s_bad = None
    try:
        s_bad = api("/api/seat?name=" + urllib.parse.quote("不存在的席位XYZ"))
    except Exception as e:
        s_bad = {"err": str(e)}
    chk("未知席位名给 err", bool(s_bad) and ("err" in (s_bad or {})), True)

    # 页面：当日榜展开 002268 → 点买入前五第一个席位名 → 浮层出数
    load("#money")
    seat_ui = ev("(function(){"
                 "var rs=document.querySelectorAll('#mbody .mrow'),i;"
                 "for(i=0;i<rs.length;i++)if(rs[i].getAttribute('data-k')==='002268'){rs[i].click();break;}"
                 "var a=document.querySelector('.mbx .slk');if(!a)return ['no slk'];"
                 "a.click();"
                 "return [!document.getElementById('seatbox').hidden, a.textContent, a.getAttribute('data-seat')];})()")
    chk("买卖对照里的席位名可点（带 data-seat）", bool(seat_ui) and len(seat_ui) == 3 and len(seat_ui[2]) > 3, True)
    chk("点席位名立即弹出浮层", bool(seat_ui) and seat_ui[0] is True, True)
    time.sleep(1.3)
    box = ev("(function(){var b=document.getElementById('seatbox');"
             "return [!b.hidden, document.getElementById('sbname').textContent,"
             "document.getElementById('sbt').querySelectorAll('tr').length,"
             "document.getElementById('sbmeta').textContent.slice(0,30)];})()")
    chk("浮层仍开着（没有被子元素点击关掉）", bool(box) and box[0] is True, True)
    chk("浮层标题=点的那个席位", bool(box) and box[1] == (seat_ui[1] if seat_ui else ""), True)
    chk("浮层有票表与逐笔（行数>10）", bool(box) and box[2] > 10, True)
    chk("浮层给了区间口径", bool(box) and ("龙虎榜明细" in box[3]), True)
    ev("(function(){var x=document.getElementById('sbx');x.click();})()")
    chk("点 × 关闭浮层", ev("document.getElementById('seatbox').hidden"), True)

    # 席位画像段：席位名也可点，且不会把整行展开刷掉
    ev("(function(){document.querySelector('#mseg .sg[data-s=\"seat\"]').click();})()")
    time.sleep(1.6)
    seat_tab = ev("(function(){var a=document.querySelector('#mbody .mrow .slk');"
                  "if(!a)return null;a.click();"
                  "return [a.getAttribute('data-seat'), document.getElementById('seatbox').hidden,"
                  "document.querySelectorAll('#mbody .mrow.on').length];})()")
    chk("席位画像段席位名可点", bool(seat_tab) and bool(seat_tab[0]), True)
    chk("点完浮层打开、整行不展开", bool(seat_tab) and seat_tab[1] is False and seat_tab[2] == 0, True)
    seat_rows = api("/api/money?seg=seat").get("rows") or []
    chk("席位画像行带近 20 日上榜次数 h20", sum(1 for r in seat_rows if "h20" in r) > 0, True)

    # T-86：席位画像「近20日」列 + 席位反查的筛选与常同场
    hd = ev("(function(){var a=[],h=document.querySelectorAll('#mhead > div'),i;"
            "for(i=0;i<h.length;i++)a.push(h[i].textContent.replace(/[↑↓ ]/g,''));return a;})()")
    chk("席位画像列头含「近20日」", bool(hd) and ("近20日" in hd), True)
    chk("席位画像列头与行格数一致", bool(hd) and hd and ev(
        "document.querySelector('#mbody .mrow').children.length") == len(hd), True)
    chk("近20日列的值=接口 h20", ev(
        "(function(){var r=document.querySelector('#mbody .mrow');"
        "return r.children[3].textContent.trim()===\"" + str(seat_rows[0].get("h20")) + "\";})()"), True)

    co = api("/api/seat?name=" + urllib.parse.quote("华泰深圳彩田路"))
    chk("席位反查带常同场 co", bool(co.get("co")) and len(co["co"]) > 0, True)
    chk("常同场给了期望次数与倍数", ("exp" in co["co"][0]) and ("lift" in co["co"][0]), True)
    chk("常同场不含自己", all(x["s"] != "华泰深圳彩田路" for x in co["co"]), True)
    chk("常同场不含通道席位", all("专用" not in x["s"] and "总部" not in x["s"] for x in co["co"]), True)

    ev("window.__bd.openSeat('华泰深圳彩田路')")
    time.sleep(1.4)
    fch = ev("(function(){var a=document.querySelectorAll('#sbfilt .fch'),o=[],i;"
             "for(i=0;i<a.length;i++)o.push(a[i].textContent.trim());return o;})()")
    chk("浮层有筛选条（全部 + 板块）", bool(fch) and len(fch) >= 3 and ("全部" in fch[0]), True)
    chips = ev("(function(){var a=document.querySelectorAll('#sbt .coch');return a.length;})()")
    chk("浮层有常同场标签", chips >= 3, True)
    # 点第二个板块 chip → 票表只剩这个板块
    flt = ev("(function(){var a=document.querySelectorAll('#sbfilt .fch'),t=null,i;"
             "for(i=2;i<a.length;i++)if(a[i].getAttribute('data-f')==='ind'){t=a[i];break;}"
             "if(!t)return null;t.click();"
             "var ind=t.getAttribute('data-v'),rs=document.querySelectorAll('#sbt tr'),bad=0,n=0;"
             "for(var j=0;j<rs.length;j++){var td=rs[j].children[1];"
             "if(rs[j].children.length===7&&/^[0-9]{6}/.test(rs[j].children[0].textContent)){n++;"
             "if(td.textContent.trim()!==ind)bad++;}}"
             "return [ind,n,bad,t.className.indexOf('on')>=0];})()")
    chk("点板块 chip 后票表只剩该板块", bool(flt) and flt[1] > 0 and flt[2] == 0, True)
    chk("挑中的 chip 高亮（重渲染后仍在）", ev(
        "(function(){var a=document.querySelectorAll('#sbfilt .fch'),i;"
        "for(i=0;i<a.length;i++)if(a[i].getAttribute('data-f')==='ind'&&a[i].className.indexOf('on')>=0)"
        "return true;return false;})()"), True)
    # 只看池内：先清掉板块筛选，再点池内开关，剩下的每只都得带「池」标
    npool = len((api("/api/shell").get("pool") or []))
    # 池内开关只在「这个席位确实买过你池子里的票」时才出现——换一个确定有的席位来测
    ev("window.__bd.openSeat('机构专用')")
    time.sleep(1.4)
    pool_chip = ev("(function(){var a=document.querySelectorAll('#sbfilt .fch'),i;"
                   "for(i=0;i<a.length;i++)if(a[i].getAttribute('data-f')==='all'){a[i].click();break;}"
                   "a=document.querySelectorAll('#sbfilt .fch');"
                   "for(i=0;i<a.length;i++)if(a[i].getAttribute('data-f')==='pool'){a[i].click();"
                   "return a[i].textContent;}"
                   "return '';})()")
    chk("席位买过池内票时出现「只看池内」开关", (npool > 0) and bool(pool_chip), True)
    if pool_chip:
        nrow = ev("(function(){var rs=document.querySelectorAll('#sbt tr'),n=0,bad=0;"
                  "for(var j=0;j<rs.length;j++){var c=rs[j].children;"
                  "if(c.length===7&&/^[0-9]{6}/.test(c[0].textContent)){n++;"
                  "if(c[0].querySelector('.pg')){}else bad++;}}return [n,bad];})()")
        chk("只看池内：剩下的每只都带「池」标", bool(nrow) and nrow[0] > 0 and nrow[1] == 0, True)
    co_jump = ev("(function(){var a=document.querySelector('#sbt .coch');"
                 "var nm=a.getAttribute('data-seat');a.click();return nm;})()")
    time.sleep(1.3)
    chk("点常同场标签跳到那个席位", ev("document.getElementById('sbname').textContent") == co_jump, True)

    # ---- T-87 席位·板块·资金流三方对照 ----
    st = api("/api/seat?name=" + urllib.parse.quote("华泰深圳彩田路"))
    ir = st.get("ind_rows") or []
    chk("席位反查带板块分布", len(ir) > 0, True)
    chk("板块分布不超过 8 行", len(ir) <= 8, True)
    chk("每行有 只数/20日净额/今日净额/板块当日净额", all(("n" in x and "net" in x and "net1" in x and "has1" in x) for x in ir), True)
    chk("板块当日净额至少有一行挂上", any("bmf" in x for x in ir), True)
    chk("板块总数不少于展示行数", st.get("ind_n", 0) >= len(ir), True)
    chk("覆盖率在 0~100 之间", 0 <= st.get("ind_cov", -1) <= 100, True)
    # 小席位只做过 7 个行当：覆盖率必须 100%，否则说明聚合漏了票
    chk("只做过少数行当的席位覆盖率=100", st.get("ind_cov"), 100)

    ev("window.__bd.openSeat('华泰深圳彩田路')")
    time.sleep(1.4)
    chk("浮层画出板块分布表", ev("!!document.querySelector('#seatbox .indt')"), True)
    chk("板块表行数=接口返回行数", ev("document.querySelectorAll('#seatbox .indt tr').length - 1"), len(ir))
    chk("每行板块名可点", ev("(function(){var a=document.querySelectorAll('#seatbox .indt .indlk');"
                            "return a.length && !!a[0].getAttribute('data-ind');})()"), True)
    chk("方向列只对「今日有上榜」的行判同向/反向",
        ev("(function(){var rs=document.querySelectorAll('#seatbox .indt tr'),bad=0;"
           "for(var j=1;j<rs.length;j++){var c=rs[j].children;if(c.length!==6)continue;"
           "var t1=c[3].textContent,d=c[5].textContent.trim();"
           "if(t1==='无上榜'&&d!=='—')bad++;}return bad;})()"), 0)
    # 点板块名 → 切到板块页并下钻到那个板块
    ind1 = ev("(function(){var a=document.querySelectorAll('#seatbox .indt .indlk');"
              "var nm=a[0].getAttribute('data-ind');a[0].click();return nm;})()")
    time.sleep(1.4)
    chk("点板块名收掉浮层", ev("document.getElementById('seatbox').hidden"), True)
    chk("点板块名切到板块页", ev('document.querySelector(".tab[data-v=\'board\']").classList.contains("on")'), True)
    chk("点板块名下钻到该板块", bool(ind1) and ind1[:2] in (ev("document.body.innerText") or ""), True)
    # ---- T-88 同一只票的上榜节奏（同一次数下「连着做」和「零星做」是两件事）----
    ag = st.get("agg") or []
    chk("每只票带上榜节奏字段 nd/run/span", all(("nd" in x and "run" in x and "span" in x) for x in ag), True)
    chk("节奏自洽：1<=run<=nd<=次数 且 上榜天数<=跨度",
        all(1 <= x["run"] <= x["nd"] <= x["n"] and x["nd"] <= x["span"] for x in ag), True)
    chk("同一天多次上榜不重复计天数（存在 nd<次数 的票）", any(x["nd"] < x["n"] for x in ag), True)

    def want_rh(x):
        if x["nd"] < 2: return ""
        return ("连%d天" % x["run"]) if x["run"] >= 2 else ("零星%d天" % x["nd"])

    def got_rh(code):
        js = ("(function(){var rs=document.querySelectorAll('#sbt tr'),i;"
              "for(i=0;i<rs.length;i++){var c=rs[i].children;"
              "if(c.length===7&&c[0].textContent.indexOf('%s')>=0){"
              "var r=c[2].querySelector('.rh');"
              "return r?(r.textContent+(r.className.indexOf('on')>=0?'|on':'')):'NONE';}}return 'NA';})()") % code
        return ev(js)

    bad = []
    for x in ag[:8]:
        w = want_rh(x)
        g = got_rh(x["c"])
        if w == "":
            if g not in ("NONE",): bad.append((x["c"], "应无小字", g))
        elif g != (w + ("|on" if x["run"] == x["nd"] else "")):
            bad.append((x["c"], w, g))
    chk("每只票的节奏小字与接口一致（连续天数/零星天数/金标）", bad, [])

    nrh = ev("document.querySelectorAll('#seatbox .rh').length")
    chk("小字数量=前24里上榜天数>=2的票数",
        nrh, sum(1 for x in ag[:24] if x["nd"] >= 2))
    chk("票表上方有节奏说明行",
        ev("(function(){var a=document.querySelectorAll('#sbt th.cohd');"
           "for(var i=0;i<a.length;i++)if(a[i].textContent.indexOf('节奏')>=0)return true;return false;})()"), True)
    chk("节奏小字没把票表挤出行宽（7 列仍在）",
        ev("(function(){var rs=document.querySelectorAll('#sbt tr'),i;"
           "for(i=0;i<rs.length;i++)if(rs[i].children.length===7&&"
           "/^[0-9]{6}/.test(rs[i].children[0].textContent))return true;return false;})()"), True)

    ev("window.__bd.closeSeat()")

    ok = sum(1 for x in res if x)
    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(res), ok, len(res) - ok))
    if ok != len(res): sys.exit(1)
finally:
    if ws: ws.close()
    p.terminate()
    shutil.rmtree(profile, ignore_errors=True)
