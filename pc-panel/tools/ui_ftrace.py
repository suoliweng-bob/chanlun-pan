#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-115 逐只去向门禁（CDP）。

    python3 tools/ui_ftrace.py            # 默认测 8897（正式数据）
    python3 tools/ui_ftrace.py 8899       # 测别的端口（带 trace 的测试数据）

验的是"漏斗每一段的数字背后有没有名单"这条边界：
  · 候选表第 9 列是「去向」，每行都有格子，没记录显示「—」不显示 0；
  · 漏斗只有第 3、4 段可点（前两段的名单在上游产线，本机没有，编不出来就不给点）；
  · 点第 3 段展开逐只名单 + 分组计数，再点收起；点第 4 段 0 只要给一句人话；
  · 右栏「跳过统计」与名单同一口径——有 trace 就按 trace 统计，没有才退回 skip_stat 并标明。

数据自适应：快照里带 trace 就测"有名单"分支，没带就测"回退"分支，
两边都必须绿。这样跑一轮新选票前后这个门禁都成立。
"""
import json, shutil, subprocess, sys, time, urllib.request
from websocket import create_connection

PORTARG = sys.argv[1] if len(sys.argv) > 1 else "8897"
BASE = "http://127.0.0.1:%s" % PORTARG
CDP = 9356
OK, BAD = [], []


def a(name, got, want=True):
    if got == want:
        OK.append(name); print("PASS  %-46s got=%r" % (name, got))
    else:
        BAD.append(name); print("FAIL  %-46s got=%r want=%r" % (name, got, want))


def api(path):
    return json.load(urllib.request.urlopen(BASE + path, timeout=20))


def main():
    edge = shutil.which("chromium") or shutil.which("chromium-browser") or shutil.which("google-chrome")
    if not edge:
        print("SKIP  本机没有 chromium")
        return 0
    try:
        d = api("/api/cand")
    except Exception as e:
        print("SKIP  服务没起或取不到 /api/cand：%s" % e)
        return 0
    trace = ((d.get("pick") or {}).get("trace")) or []
    has = len(trace) > 0
    print("数据：候选 %s 只 / 漏斗 %s→%s→%s→%s / trace %d 条（%s）"
          % (len(d.get("rows") or []), d.get("base"), d.get("live"), d.get("n"),
             (d.get("pick") or {}).get("n_pick"), len(trace),
             "有名单" if has else "旧快照，测回退"))

    p = subprocess.Popen([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                          "--remote-allow-origins=*", "--user-data-dir=/tmp/gate_ft",
                          "--remote-debugging-port=%d" % CDP,
                          BASE + "/v4/index.html?nosse=1"],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    w = None
    try:
        t = None
        for _ in range(80):
            try:
                t = json.load(urllib.request.urlopen("http://127.0.0.1:%d/json/list" % CDP, timeout=3))
                if t: break
            except Exception:
                time.sleep(0.25)
        time.sleep(2.4)
        ws = [x for x in t if x.get("type") == "page"][0]["webSocketDebuggerUrl"]
        w = create_connection(ws, timeout=20)
        cid = [0]

        def ev(js):
            cid[0] += 1
            w.send(json.dumps({"id": cid[0], "method": "Runtime.evaluate",
                               "params": {"expression": js, "returnByValue": True}}))
            while True:
                r = json.loads(w.recv())
                if r.get("id") == cid[0]:
                    return r.get("result", {}).get("result", {}).get("value")

        ev("(function(){var t=document.querySelector('.tab[data-v=pick]');if(t)t.click()})()")
        time.sleep(2.0)

        # ① 列存在且每行有格子
        a("表头第 9 列是「去向」", ev("document.querySelector('#view-pick .pthead [data-k=stg]').textContent.trim()"), "去向")
        nrow = ev("document.querySelectorAll('#cand-rows .prow').length")
        ncell = ev("document.querySelectorAll('#cand-rows .prow').length && document.querySelectorAll('#cand-rows .prow')[0].children.length")
        a("候选行数与接口一致", nrow, len(d.get("rows") or []))
        a("每行 11 格（去向 + 行内加号）", ncell, 11)
        a("行内加号每行都有", ev("document.querySelectorAll('#cand-rows .prow .padd').length"),
          ev("document.querySelectorAll('#cand-rows .prow').length"))

        # ② 未记录的票显示「—」，不能显示 0 / 空
        lbl0 = ev("document.querySelectorAll('#cand-rows .prow')[0].children[8].textContent.trim()")
        a("首行去向非空", bool(lbl0), True)
        if not has:
            a("旧快照：去向显示「—」", lbl0, "—")

        # ③ 漏斗可点范围
        a("第 3 段可点", ev("!!document.querySelector('#funnel .fstep.hot[data-seg=\"2\"]')"), True)
        a("第 4 段可点", ev("!!document.querySelector('#funnel .fstep.hot[data-seg=\"3\"]')"), True)
        a("第 1 段不给点（上游才有人名单）", ev("!document.querySelector('#funnel .fstep[data-seg=\"0\"]').classList.contains('hot')"), True)
        a("第 2 段可点（B5：点开看淘汰明细）", ev("!!document.querySelector('#funnel .fstep.hot[data-seg=\"1\"]')"), True)

        # ③b 第 2 段点开 → 淘汰明细（各原因分组 + 名额截断名单）
        ev("document.querySelector('#funnel .fstep[data-seg=\"1\"]').click()")
        time.sleep(0.6)
        nd = len(d.get("drop") or [])
        if nd:
            a("第 2 段点开有淘汰分组", ev("document.querySelectorAll('#ftrace .fdh').length"), nd + (1 if d.get("cutList") else 0))
            a("淘汰分组计数之和 == 800 - 通过数", ev("(function(){var s=0;document.querySelectorAll('#ftrace .fdh').forEach(function(h){if(/名额截断/.test(h.textContent))return;var m=/^(\\d+)/.exec(h.querySelector('span').textContent);if(m)s+=parseInt(m[1],10)});return s})()"), (d.get("base") or 0) - (d.get("live") or 0))
            a("淘汰名单不超过 15 只/组（防撑爆）", ev("(function(){var bad=0;document.querySelectorAll('#ftrace .fdh').forEach(function(h){if(/名额截断/.test(h.textContent))return;var n=h.nextElementSibling?h.nextElementSibling.querySelectorAll('.fi').length:0;if(n>15)bad++});return bad})()"), 0)
            a("截断名单全列（不截断）", ev("(function(){var h=null;document.querySelectorAll('#ftrace .fdh').forEach(function(x){if(/名额截断/.test(x.textContent))h=x});return h&&h.nextElementSibling?h.nextElementSibling.querySelectorAll('.fi').length:-1})()"), len(d.get("cutList") or []))
        ev("document.querySelector('#funnel .fstep[data-seg=\"1\"]').click()")
        time.sleep(0.4)
        a("第 2 段再点收起", ev("document.getElementById('ftrace').hidden"), True)

        # ④ 第 3 段展开 / 收起
        ev("document.querySelector('#funnel .fstep[data-seg=\"2\"]').click()")
        time.sleep(0.6)
        a("第 3 段点开就地展开（不弹窗）", ev("document.getElementById('ftrace').hidden"), False)
        a("展开条在页面内、不盖住表格", ev("(function(){var f=document.getElementById('ftrace');var p=f.parentNode;return f.getBoundingClientRect().bottom < document.querySelector('#view-pick .pthead').getBoundingClientRect().bottom + 10})()"), True)
        if has:
            a("名单条数 == 深度分析只数", ev("document.querySelectorAll('#ftrace .fi').length"), d.get("n"))
            a("头部有分组计数", "无战法" in (ev("document.querySelector('#ftrace .fhead span').textContent") or ""), True)
            # 名单带候选原序：表格按用户选的列排序、名单按原序，不带序号两边对不上
            a("名单每行都带原序号", ev("(function(){var a=document.querySelectorAll('#ftrace .fi');var bad=0;for(var i=0;i<a.length;i++){var x=a[i].querySelector('.i');if(!x||!/^[0-9]+$/.test(x.textContent))bad++}return bad})()"), 0)
            a("序号首条与表格 # 对得上", ev("(function(){var f=document.querySelector('#ftrace .fi .i').textContent;var rows=document.querySelectorAll('#cand-rows .prow');var c=document.querySelector('#ftrace .fi .c').textContent;for(var i=0;i<rows.length;i++){if(rows[i].dataset.code===c)return String(i+1)===f}return false})()"), True)
            a("名单只数不超过可视高度（限高滚动）", ev("(function(){var g=document.querySelector('#ftrace .fgrid');return g.scrollHeight>g.clientHeight||g.clientHeight<=200})()"), True)
            lbl1 = ev("document.querySelectorAll('#cand-rows .prow')[0].children[8].textContent.trim()")
            a("去向量程与名单同一套标签", lbl1 in ("入选", "净≤0", "破位", "无战法", "行业满", "战法满", "涨停", "ST", "缺名", "无K线", "次新", "过滤", "异常", "—"), True)
        else:
            a("旧快照展开说清为什么是空的", "旧版产出的" in (ev("document.getElementById('ftrace').innerHTML") or ""), True)
        ev("document.querySelector('#funnel .fstep[data-seg=\"2\"]').click()")
        time.sleep(0.4)
        a("再点一次收起", ev("document.getElementById('ftrace').hidden"), True)

        # ⑤ 第 4 段 0 只时的空态
        ev("document.querySelector('#funnel .fstep[data-seg=\"3\"]').click()")
        time.sleep(0.5)
        n4 = ev("document.querySelectorAll('#ftrace .fi').length")
        npk = (d.get("pick") or {}).get("n_pick") or 0
        a("第 4 段名单数 == 入选数", n4, npk)
        if npk == 0:
            a("0 只要说清不是故障", "没有票过闸门" in (ev("document.getElementById('ftrace').innerHTML") or ""), True)

        # ⑥ 右栏口径
        skip = ev("document.getElementById('pk-skip').textContent")
        if has:
            a("跳过统计改读逐只去向", "口径：进深度分析" in skip, True)
            a("粗计数不再露头（不双口径）", "距加位" not in skip, True)
        else:
            a("旧快照回退并标明口径", "本轮快照只有粗计数" in skip, True)
    finally:
        try:
            if w: w.close()
        except Exception:
            pass
        p.terminate()

    print("\n%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
    return 0 if not BAD else 2


if __name__ == "__main__":
    sys.exit(main())
