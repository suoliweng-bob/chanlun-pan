# -*- coding: utf-8 -*-
"""T-106 选中即算：/api/focus 契约 + 前端接线。

守的是四件事：
1) 接口存在、返回 schema/c/ran，不 500；
2) 非交易时段不许跑（ran 必须 false）——收盘后单票重算没有任何意义，只会白烧 CPU；
3) 代码不合法（长度不对 / 空）给 ran=false，不许抛错，也不许真跑；
4) 前端确实在选中票时调了它，并且复用 refreshAll 不另开一条载入路径。

用法：python3 tools/ui_focus.py   （需要 8897 服务在跑）
"""
import json, re, sys, urllib.request

BASE = "http://127.0.0.1:8897"
OK = 0
BAD = 0


def ck(name, cond, got=""):
    global OK, BAD
    if cond:
        OK += 1
        print("PASS  %-46s got=%r" % (name, got))
    else:
        BAD += 1
        print("FAIL  %-46s got=%r" % (name, got))


def hit(path):
    with urllib.request.urlopen(BASE + path, timeout=20) as r:
        return r.status, r.read().decode("utf-8")


def main():
    st, body = hit("/api/focus?c=600519")
    ck("/api/focus 200", st == 200, st)
    d = json.loads(body)
    ck("有 schema 与回显代码", d.get("schema") == 1 and d.get("c") == "600519", body[:80])
    ck("非交易时段不跑", d.get("ran") is False, d.get("ran"))
    ck("带版本号（前端据此判断要不要重载）", isinstance(d.get("v"), int), d.get("v"))

    st, body = hit("/api/focus?c=")
    ck("空代码不抛错", st == 200 and json.loads(body).get("ran") is False, body[:60])
    st, body = hit("/api/focus?c=abc")
    ck("非法代码不抛错", st == 200 and json.loads(body).get("ran") is False, body[:60])

    html = urllib.request.urlopen(BASE + "/v4/index.html", timeout=20).read().decode("utf-8")
    ck("前端有 focusKick", "function focusKick(code)" in html)
    ck("选中票时调用", 'switchView("detail");\n  // T-106' in html and "focusKick(code);" in html)
    ck("跑完用 refreshAll 重载", "if (d && d.ran) refreshAll();" in html)
    ck("收盘后不触发", "if (QS.live !== true) return;" in html)
    ck("一分钟内重复点不重跑", "_fcLast === code" in html)

    print("\n%d 条断言 / %d 通过 / %d 失败" % (OK + BAD, OK, BAD))
    sys.exit(1 if BAD else 0)


if __name__ == "__main__":
    main()
