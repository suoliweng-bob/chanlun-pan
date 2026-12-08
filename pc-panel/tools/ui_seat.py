#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-104 席位手法卡门禁（CDP）。

    python3 tools/ui_seat.py
前置：服务已在 8897 起着，data/lhb 有明细。

验的是反查浮层顶部那张「手法卡」：
  · 画像表里有他 → 出处一张卡（手法标签 + 打板率/均额/现身率 + 次日开收超额高低 + 基准）；
  · 通道席位（总部/机构专用/沪深股通）→ 只写"不贴手法标签"，绝不给一个标签；
  · 画像表里没有他 → 只报本机口径的次数与均额，写"样本不足"，不许贴手法；
  · 日期必须是 12-07 这种，不许出现 "-1-2" 的切片残渣。
"""
import json, shutil, subprocess, time, urllib.request
from websocket import create_connection

PORT = 9344
URL = "http://127.0.0.1:8897/v4/index.html?nosse=1"
OK, BAD = [], []


def a(name, got, want):
    if got == want:
        OK.append(name); print("PASS  %-42s got=%r" % (name, got))
    else:
        BAD.append(name); print("FAIL  %-42s got=%r want=%r" % (name, got, want))


def main():
    edge = shutil.which("chromium") or shutil.which("chromium-browser") or shutil.which("google-chrome")
    if not edge:
        print("SKIP  本机没有 chromium")
        return 0
    p = subprocess.Popen([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                          "--remote-allow-origins=*", "--user-data-dir=/tmp/gate_seat",
                          "--remote-debugging-port=%d" % PORT, URL],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    w = None
    try:
        t = None
        for _ in range(80):
            try:
                t = json.load(urllib.request.urlopen("http://127.0.0.1:%d/json/list" % PORT, timeout=3))
                if t: break
            except Exception:
                time.sleep(0.25)
        time.sleep(2.6)
        ws = [x for x in t if x.get("type") == "page"][0]["webSocketDebuggerUrl"]
        w = create_connection(ws, timeout=15)
        cid = [0]

        def ev(js):
            cid[0] += 1
            w.send(json.dumps({"id": cid[0], "method": "Runtime.evaluate",
                               "params": {"expression": js, "awaitPromise": True,
                                          "returnByValue": True}}))
            while True:
                r = json.loads(w.recv())
                if r.get("id") == cid[0]:
                    res = r.get("result", {})
                    if res.get("exceptionDetails"):
                        return "EXC:" + str(res["exceptionDetails"].get("text"))
                    return res.get("result", {}).get("value")

        def card(nm):
            ev("window.__bd.openSeat(%s)" % json.dumps(nm))
            time.sleep(2.0)
            return ev("(function(){var e=document.querySelector('#sbprof');"
                      "if(!e||e.hidden)return '<hidden>';return e.textContent.replace(/\\s+/g,' ');})()") or ""

        # ① 画像表里有的席位：手法标签上屏
        c1 = card("东方财富拉萨金融城南环路")
        a("有画像的席位出手法标签", ("高频·小额" in c1) or ("打板" in c1) or ("短线" in c1) or ("混合" in c1), True)
        a("卡里有打板率/均额/现身率", all(k in c1 for k in ("打板率", "买入均额", "次日现身")), True)
        a("卡里有次日开/收/超额", all(k in c1 for k in ("开 ", "收 ", "超额")), True)
        a("日期切片无残渣（不是 -1-2）", "-1-2" in c1 or "-1-" in c1, False)

        # ② 通道席位：不许贴手法
        c2 = card("国泰海通总部")
        a("通道席位写不贴标签", "通道席位" in c2 and "不贴" in c2, True)

        # ④ 排版：面板必须整块落在视口内，内部不许再出横向滚动条
        a("反查浮层不出视口右边界",
           ev("(function(){var b=document.querySelector('#seatbox');"
              "return b.getBoundingClientRect().right <= window.innerWidth + 1;})()"), True)
        a("浮层内部没有横向滚动条",
           ev("(function(){var e=document.querySelector('.sbs');"
              "return e.scrollWidth <= e.clientWidth + 1;})()"), True)
        a("左边缘有拖宽把手", ev("!!document.querySelector('#sbz')"), True)
        ev("(function(){var z=document.querySelector('#sbz');"
           "z.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,clientX:600}));"
           "document.dispatchEvent(new MouseEvent('mouseup',{bubbles:true}));return 1;})()")
        a("拖宽后仍在视口内",
           ev("(function(){var b=document.querySelector('#seatbox');"
              "return b.getBoundingClientRect().right <= window.innerWidth + 1;})()"), True)

        # ③ 画像表里没有的席位：只给本机口俼
        c3 = card("国泰海通南京金融城")
        a("无画像走本机口径", ("本机口俼" in c3) or ("样本不足" in c3), True)
        a("无画像不贴打板/快出", ("打板" in c3) or ("快出" in c3), False)
    finally:
        try:
            if w: w.close()
        except Exception:
            pass
        p.terminate()

    print()
    print("%d 条断言 / %d 通过 / %d 失败" % (len(OK) + len(BAD), len(OK), len(BAD)))
    return 1 if BAD else 0


if __name__ == "__main__":
    raise SystemExit(main())
