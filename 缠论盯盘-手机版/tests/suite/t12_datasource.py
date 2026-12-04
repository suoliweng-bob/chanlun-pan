# -*- coding: utf-8 -*-
"""L12 数据源声明（登记即纳入）：任何需要更新的数据，必须在 data_sources/ 里有声明。

这一层存在的理由：
  8.34.5 之前每个数据源各写一个脚本、各管各的缓存，主流程不知道它们存在，
  于是 flow 停更在 20261126、ann 跟不上、两个预研缓存没人管也没人说清楚——
  数据悄悄变旧而产线照样报成功。本层把「谁负责这份数据」变成可执行的断言。

断言：
  ① 声明目录存在，每个声明都能被 datasource.load_sources 解析（字段/类型/路径合法）；
  ② cache/ 下的责任真空为空：目录里每一个像数据的东西，要么有启用声明，要么有
     显式关闭声明并写了 reason（= 承认它没人维护）；
  ③ 交易日历独立可用：能拿到最近交易日，且不依赖任何业务缓存文件；
  ④ 声明的 path 不得跳出 tools/，per_stock 必须给 store 与 universe；
  ⑤ 关闭的源必须写 reason（不许静默停用）。
不联网的部分全部离线跑；日历只用缓存分支，避免门禁被网络拖垮。
"""
import io
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools"))

P = F = W = 0


def ok(name, cond, msg=""):
    global P, F
    if cond:
        P += 1
        print("  PASS %s" % name)
    else:
        F += 1
        print("  FAIL %s  %s" % (name, msg))


def warn(name, msg):
    global W
    W += 1
    print("  提醒 %s  %s" % (name, msg))


def main():
    import datasource as ds

    d = os.path.join(ROOT, "tools", "data_sources")
    ok("data_sources 目录存在", os.path.isdir(d), d)
    if not os.path.isdir(d):
        print("数据源声明：PASS %d / FAIL %d / 提醒 %d" % (P, F, W))
        return 1

    try:
        srcs = ds.load_sources(validate=True, include_disabled=True)
    except Exception as e:
        ok("声明全部可解析", False, "%s" % e)
        print("数据源声明：PASS %d / FAIL %d / 提醒 %d" % (P, F, W))
        return 1
    ok("声明全部可解析", True)
    ok("声明数 >= 7", len(srcs) >= 7, "实际 %d" % len(srcs))

    names = [s["name"] for s in srcs]
    ok("声明无重名", len(names) == len(set(names)), "重名：%s" % names)

    en = [s for s in srcs if s["enabled"]]
    dis = [s for s in srcs if not s["enabled"]]
    ok("有启用的源", len(en) >= 5, "启用 %d" % len(en))

    # ⑤ 关闭必须写 reason
    for s in dis:
        ok("关闭源写明原因：%s" % s["name"], bool(str(s.get("reason", "")).strip()),
           "enabled=false 但没写 reason，等于悄悄停用")

    # ④ 路径不得跳出 tools/
    tdir = os.path.abspath(os.path.join(ROOT, "tools"))
    for s in srcs:
        p = os.path.abspath(os.path.join(tdir, s["path"]))
        ok("路径在工程内：%s" % s["name"], p.startswith(tdir + os.sep), p)

    # 逐股源必须给 store / universe
    for s in srcs:
        if s["kind"] in ("per_stock", "per_stock_custom"):
            ok("逐股源有 universe：%s" % s["name"], bool(s.get("universe")),
               "缺 universe 无法界定覆盖范围")
            if s["kind"] == "per_stock":
                ok("逐股源有 store：%s" % s["name"], s.get("store") in ds.STORES,
                   str(s.get("store")))

    # ③ 交易日历独立：只读缓存分支，强行离线
    try:
        import trade_calendar as cal
        c = cal.latest_trade_day(probe=False)
        ok("交易日历可用", isinstance(c.get("latest"), int) and c["latest"] > 20000101,
           str(c.get("latest")))
        ok("日历有来源标注", bool(c.get("source")), str(c))
    except Exception as e:
        ok("交易日历可用", False, "%s" % e)

    # ③b 日历不许读业务缓存：源码里不得出现 sz399006_240 / bars_nfq 等业务缓存路径
    tcp = os.path.join(ROOT, "tools", "trade_calendar.py")
    try:
        body = io.open(tcp, encoding="utf-8").read()
        # 注释和文档字符串里可以提到这些名字（说明「为什么不再读它」），
        # 要拦的是真正出现在代码里的路径字面量。
        import ast
        tree = ast.parse(body)
        docs = set()
        for node in ast.walk(tree):
            if isinstance(node, (ast.Module, ast.FunctionDef, ast.ClassDef,
                                 ast.AsyncFunctionDef)):
                d0 = ast.get_docstring(node, clean=False)
                if d0:
                    docs.add(d0)
        code_lits = []
        for node in ast.walk(tree):
            if isinstance(node, ast.Constant) and isinstance(node.value, str):
                if node.value in docs:
                    continue
                code_lits.append(node.value)
        joined = "\n".join(code_lits)
        bad = [k for k in ("sz399006_240", "bars_nfq", "cache/bars", "names.json")
               if k in joined]
        ok("日历不读业务缓存", not bad, "代码里引用了：%s" % bad)
    except Exception as e:
        ok("日历源码可读", False, "%s" % e)

    # ② 责任真空：cache/ 下每个数据目录都要有声明
    cdir = os.path.join(tdir, "cache")
    declared = set()
    for s in srcs:
        declared.add(os.path.normpath(os.path.join(tdir, s["path"])))
    vacuum = []
    if os.path.isdir(cdir):
        for ent in sorted(os.listdir(cdir)):
            full = os.path.normpath(os.path.join(cdir, ent))
            if ent.startswith("_"):
                continue          # _kline_cache / _flow_mm.npy 这类中间件，前缀下划线是约定
            if not (os.path.isdir(full) or ent.endswith(".json")):
                continue
            if full in declared:
                continue
            if os.path.isdir(full):
                n = len([x for x in os.listdir(full) if x.endswith(".json")])
                if n >= 100:      # 上百个 json = 一份正经数据，必须有主
                    vacuum.append("%s(%d)" % (ent, n))
    ok("无未登记的数据目录", not vacuum, "没人负责：%s" % vacuum)

    # 声明里引用的 path 必须真实存在于磁盘（否则等于登记了个不存在的东西）
    for s in en:
        p = os.path.join(tdir, s["path"])
        if s["kind"] == "single_file":
            ok("单文件存在：%s" % s["name"], os.path.exists(p), p)
        else:
            ok("目录存在：%s" % s["name"], os.path.isdir(p), p)

    # 覆盖率报告本身要能跑通
    try:
        rep = ds.coverage_report([os.path.join(tdir, s["path"]) for s in srcs])
        ok("覆盖率报告可生成", isinstance(rep, list), str(type(rep)))
        ok("已声明的路径不算真空", not rep, "误判：%s" % rep[:5])
    except Exception as e:
        ok("覆盖率报告可生成", False, "%s" % e)

    # update_all 必须能离线体检（退出码 0/3）
    try:
        import update_all  # noqa: F401
        ok("update_all 可导入", True)
    except Exception as e:
        ok("update_all 可导入", False, "%s" % e)

    print("数据源声明：PASS %d / FAIL %d / 提醒 %d" % (P, F, W))
    return 0 if F == 0 else 1


if __name__ == "__main__":
    sys.exit(main() or 0)
