#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""T-69 的页面验收：右栏分段折叠 + 底边"还能滚"压暗。

    python3 tools/ui_fold.py
前置：服务在 8897 起着（norun 即可）。

为什么要有这个：
  1425×522 的窗口下，右栏内容 949px、可视 358px，用户只看到"判定"被切断，
  当成界面坏了。折叠是解决"内容比视口长"这件事的，不是审美。

验什么：
  1. 右栏有 .sec 段，每段标题都挂了 data-fold（说明绑定过，不是死样式）
  2. 点标题收起：段加 fold 类，正文高度归零
  3. 再点展开：高度回来
  4. 折叠态写进 localStorage（重渲染 DOM 也不丢）
  5. 重开页面仍是收起的
  6. 矮窗口（<=620 高）内容溢出时 .dright 带 more 类（底边压暗）
  7. 滚到底 more 类撤掉（"下面没内容了"要看得出来）
"""
import json, os, shutil, subprocess, sys, time, urllib.request

from websocket import create_connection

PORT = 9379
API = "http://127.0.0.1:8897"
BASE = API + "/v4/index.html"

res = []


def chk(name, got, want):
    ok = (got == want)
    res.append(ok)
    print("%s  %-40s got=%r want=%r" % ("PASS" if ok else "FAIL", name,
                                        (str(got)[:70] if isinstance(got, str) else got), want))


def wait_port(t=20):
    t0 = time.time()
    while time.time() - t0 < t:
        try:
            json.loads(urllib.request.urlopen("http://127.0.0.1:%d/json/version" % PORT, timeout=3).read())
            return True
        except Exception:
            time.sleep(0.2)
    return False


profile = "/tmp/cdp-fold-%d" % os.getpid()
shutil.rmtree(profile, ignore_errors=True)
chrome = shutil.which("chromium") or shutil.which("google-chrome")
p = subprocess.Popen([chrome, "--headless=new", "--no-sandbox", "--no-first-run",
    "--disable-dev-shm-usage", "--disable-gpu", "--hide-scrollbars",
    "--window-size=1425,522", "--remote-debugging-port=%d" % PORT,
    "--remote-allow-origins=*", "--user-data-dir=" + profile, "about:blank"],
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

ws = None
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
            print("JS 异常：", r["result"]["exceptionDetails"].get("text"), expr[:60])
        return r["result"]["result"].get("value")

    def open_detail():
        call("Page.navigate", {"url": BASE + "#detail"})
        t0 = time.time()
        while time.time() - t0 < 30:
            if ev("!!window.__bd"):
                break
            time.sleep(0.3)
        ev("window.__bd.open('300017','网宿科技')")
        time.sleep(3.0)

    open_detail()
    ev("try{localStorage.removeItem('v4.secfold');}catch(e){}")
    open_detail()                    # 清完记忆再进一次，从干净状态开始

    n = ev("document.querySelectorAll('.dright .sec, .right .sec').length") or 0
    chk("右栏有可折叠段（>1）", n > 1, True)
    chk("标题都挂过 data-fold",
        ev("""(function(){
             var s = document.querySelectorAll('.dright .sec > h4, .right .sec > h4');
             if (!s.length) return false;
             for (var i=0;i<s.length;i++) if (s[i].getAttribute('data-fold') !== '1') return false;
             return true;
           })()"""), True)

    # 拿第一段真点：段类 + 正文可见性都用真实样式判断，不看类名
    FIRST = "document.querySelector('.dright .sec')"
    BODY_H = """(function(sec){
        if (!sec) return -1;
        var kids = sec.children, n = 0;
        for (var i=1;i<kids.length;i++) n += kids[i].getBoundingClientRect().height;
        return Math.round(n);
      })(%s)""" % FIRST
    h0 = ev(BODY_H)
    chk("第一段展开时正文有高度", isinstance(h0, int) and h0 > 10, True)
    ev(FIRST + ".querySelector('h4').click()")
    time.sleep(0.4)
    chk("点标题后加 fold 类", ev(FIRST + ".classList.contains('fold')"), True)
    chk("收起后正文高度归零", ev(BODY_H), 0)
    chk("折叠态写进 localStorage", ev("!!(JSON.parse(localStorage.getItem('v4.secfold')||'{}'))['"
                                  + (ev(FIRST + ".querySelector('h4').textContent.trim()") or "") + "']"), True)
    ev(FIRST + ".querySelector('h4').click()")
    time.sleep(0.4)
    chk("再点展开", ev(FIRST + ".classList.contains('fold')"), False)
    chk("展开后正文高度回来", (lambda x: isinstance(x, int) and x > 10)(ev(BODY_H)), True)

    # 记住折叠：收起来后重开页面
    ev(FIRST + ".querySelector('h4').click()")
    time.sleep(0.4)
    open_detail()
    chk("重开页面保持收起", ev(FIRST + ".classList.contains('fold')"), True)
    chk("重开后正文仍是 0 高", ev(BODY_H), 0)
    ev(FIRST + ".querySelector('h4').click()")   # 还原，别把状态留给后面的测试
    time.sleep(0.3)

    # 矮屏压暗：1425×522 下右栏必然溢出
    ev("try{localStorage.removeItem('v4.secfold');}catch(e){}")
    open_detail()
    st = ev("""(function(){
        var b = document.querySelector('.dright');
        if (!b) return null;
        return {more: b.classList.contains('more'),
                over: b.scrollHeight - b.clientHeight,
                small: window.innerHeight};
      })()""") or {}
    chk("窗口确实是矮的（<=620）", st.get("small", 0) <= 620, True)
    # 矮屏第一次进来：长解释段（读法/公告）默认收起，这是 T-69 的核心行为。
    # 收起之后右栏往往就不再溢出了——所以下面要主动全展开才测得到压暗。
    folded = ev("""(function(){
        var out = [];
        var s = document.querySelectorAll('.dright .sec');
        for (var i=0;i<s.length;i++){
          var k = (s[i].querySelector('h4')||{}).textContent || '';
          k = k.trim();
          if (k === '读法' || k === '公告') out.push([k, s[i].classList.contains('fold')]);
        }
        return JSON.stringify(out);
      })()""")
    arr = json.loads(folded or "[]")
    chk("矮屏有长文本段可收（读法/公告）", len(arr) > 0, True)
    chk("矮屏默认把它们收起", all(v for _, v in arr), True)
    chk("收起后右栏不必再滚", (st.get("over") or 0) <= 4 or not arr, True)

    # 全展开：这时一定溢出，压暗必须出现
    ev("""(function(){
        var s = document.querySelectorAll('.dright .sec, .right .sec');
        for (var i=0;i<s.length;i++) if (s[i].classList.contains('fold'))
          s[i].querySelector('h4').click();
      })()""")
    time.sleep(0.6)
    ev("window.dispatchEvent(new Event('resize'))")
    time.sleep(0.4)
    st2 = ev("""(function(){
        var b = document.querySelector('.dright');
        return {more: b.classList.contains('more'), over: b.scrollHeight - b.clientHeight};
      })()""") or {}
    # 不管这只票内容多长，压暗都必须跟"有没有溢出"完全一致——
    # 这条断言在长内容票、短内容票上都成立，不会因池子里有没有票而变红
    chk("more 与溢出状态一致",
        bool(st2.get("more")) == ((st2.get("over") or 0) > 4), True)

    # 再人为撑长右栏：markMore 是真在按 scrollHeight 算，不是写死
    ev("""(function(){
        var b = document.querySelector('.dright');
        var d = document.createElement('div');
        d.id = 'foldpad'; d.style.height = '900px';
        b.appendChild(d);
        window.dispatchEvent(new Event('resize'));
      })()""")
    time.sleep(0.6)
    chk("撑长后出现压暗",
        ev("document.querySelector('.dright').classList.contains('more')"), True)
    ev("""(function(){
        var b = document.querySelector('.dright');
        b.scrollTop = b.scrollHeight;
        b.dispatchEvent(new Event('scroll'));
      })()""")
    time.sleep(0.4)
    chk("滚到底撤掉压暗",
        ev("document.querySelector('.dright').classList.contains('more')"), False)
    ev("var pd=document.getElementById('foldpad'); if(pd) pd.remove();")


finally:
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
