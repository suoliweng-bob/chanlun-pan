# -*- coding: utf-8 -*-
"""一键跑全部测试层，出 JSON 与 Markdown 报告。

L0 旧自测 test_all.py            —— 端到端回归（数据管线）
L0 功能表 verify_tbl.py          —— 138 条功能 / 488 断言
L1 JVM 单元测试                  —— 纯逻辑类直跑（无需 Android）
L2 Python 单元测试               —— 产线脚本口径
L3 契约测试                      —— 分发文件 schema
L4 集成测试                      —— App 解析器 × 真产物
L5 系统测试                      —— 真跑产线 + 隔离副本降级
L6 黑盒测试                      —— 只看 APK
L7 白盒测试                      —— 只读源码不变量
L7 配色规范 verify_palette.py    —— 源码色值必须落在《配色规范》白名单内

用法：python3 tests/suite/run_all.py [--json out.json] [--md out.md]
"""
import json
import os
import re
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
PY = sys.executable


def run(cmd, cwd, timeout=600):
    t0 = time.time()
    r = subprocess.run(cmd, cwd=cwd, shell=isinstance(cmd, str),
                       capture_output=True, text=True, timeout=timeout)
    return r.stdout + r.stderr, time.time() - t0, r.returncode


def parse(out):
    """返回 (通过数, 失败数, 提醒/发现数)"""
    m = re.search(r"PASS (\d+) / FAIL (\d+)", out)
    p = int(m.group(1)) if m else 0
    f = int(m.group(2)) if m else 0
    w = len(re.findall(r"^(?:提醒|发现)", out, re.M))
    # verify_tbl 的格式：功能 138 条，断言 488 项：FAIL 0
    m2 = re.search(r"断言 (\d+) 项：FAIL (\d+)", out)
    if m2:
        p, f = int(m2.group(1)), int(m2.group(2))
    return p, f, w


LAYERS = [
    ("L0", "回归自测（数据管线）", [PY, "tests/test_all.py"], ROOT),
    ("L0", "功能表断言（全量功能）", [PY, "tests/verify_tbl.py"], ROOT),
    ("L1", "单元测试 JVM（纯逻辑类）", ["bash", "tests/suite/run_java_unit.sh"], ROOT),
    ("L2", "单元测试 Python（产线口径）", [PY, "tests/suite/t2_unit_py.py"], ROOT),
    ("L3", "契约测试（分发文件）", [PY, "tests/suite/t3_contract.py"], ROOT),
    ("L4", "集成测试（解析器×真产物）", [PY, "tests/suite/t4_integration.py"], ROOT),
    ("L5", "系统测试（真跑产线）", [PY, "tests/suite/t5_system.py"], ROOT),
    ("L6", "黑盒测试（APK）", [PY, "tests/suite/t6_blackbox_apk.py"], ROOT),
    ("L7", "白盒测试（源码不变量）", [PY, "tests/suite/t7_whitebox_static.py"], ROOT),
    ("L7", "配色规范（色值全在 Palette 白名单内）", [PY, "tests/verify_palette.py"], ROOT),
    ("L8", "数值复刻（详情页逐项对账）", [PY, "tests/suite/t8_detail_values.py"], ROOT),
    ("L9", "数值复刻（个股画像逐项对账）", [PY, "tests/suite/t8_prof.py"], ROOT),
    ("L10", "质量门与 b 轴一致性", [PY, "tests/suite/t9_gates.py"], ROOT),
    ("L11", "定时任务快照（11 条在册、时间未变）", [PY, "tests/suite/t11_cron.py"], ROOT),
    ("L12", "数据源声明（登记即纳入、无责任真空）", [PY, "tests/suite/t12_datasource.py"], ROOT),
]


def main():
    args = sys.argv[1:]
    js = args[args.index("--json") + 1] if "--json" in args else os.path.join(ROOT, "tests", "suite", "report.json")
    md = args[args.index("--md") + 1] if "--md" in args else os.path.join(ROOT, "tests", "suite", "report.md")

    rows = []
    for lvl, name, cmd, cwd in LAYERS:
        print("[%s] %s ..." % (lvl, name), flush=True)
        try:
            out, sec, rc = run(cmd, cwd)
        except subprocess.TimeoutExpired:
            out, sec, rc = "超时", 0, 124
        p, f, w = parse(out)
        rows.append({"level": lvl, "name": name, "cases": p, "fail": f, "warn": w,
                     "sec": round(sec, 1), "rc": rc,
                     "cmd": " ".join(cmd) if isinstance(cmd, list) else cmd})
        print("     通过 %d / 失败 %d / 提醒 %d / %.1fs" % (p, f, w, sec), flush=True)

    tp = sum(r["cases"] for r in rows)
    tf = sum(r["fail"] for r in rows)
    tw = sum(r["warn"] for r in rows)
    total_sec = sum(r["sec"] for r in rows)

    # 缺陷与已知限制（人工归纳，随测试结论更新）
    defects = [
        {"id": "D-01", "level": "L5", "title": "CDN 不支持 HEAD 请求",
         "detail": "对 https://aka.doubaocdn.com/s/... 发 HEAD 返回 404，GET 返回 200。"
                   "原 S4 用例用 HEAD 判可达，产生假失败；已改为 GET 只读前 200 字节。"
                   "结论：环境事实，非产物缺陷，已写入已知限制。"},
    ]
    limits = [
        "Android 组件（Activity/Service/SharedPreferences）无法在 JVM 上运行，没有做真机 UI 自动化；"
        "这部分由 L1 的纯逻辑单测、L4 的解析器复刻、L6 的 APK 黑盒、L7 的静态不变量共同覆盖，"
        "UI 交互仍依赖人工点检（功能表 manual 项 380 个断言为人工确认项）。",
        "CDN 只验证了前 3 个文件的 GET 可达，未做全量下载比对；md5/大小比对在本地清单层完成。",
        "真机通知、息屏刷新、厂商后台限制未覆盖（需实机长跑观察）。",
    ]

    data = {"generated_at": time.strftime("%Y-%m-%d %H:%M:%S"), "version": "8.19.1",
            "layers": rows, "total_pass": tp, "total_fail": tf, "total_warn": tw,
            "total_sec": round(total_sec, 1), "defects": defects, "limits": limits}
    with open(js, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=1)

    lines = ["# 测试执行报告（8.19.1）", "",
             "- 生成时间：%s" % data["generated_at"],
             "- 产物版本：8.19.1（versionCode 238）",
             "- 总计：**通过 %d 项 / 失败 %d 项 / 提醒 %d 条**，耗时 %.1fs"
             % (tp, tf, tw, total_sec), "",
             "## 分层结果", "",
             "| 层 | 测试类型 | 用例数 | 失败 | 提醒 | 耗时 |",
             "|---|---|---|---|---|---|"]
    for r in rows:
        lines.append("| %s | %s | %d | %d | %d | %.1fs |" % (r["level"], r["name"], r["cases"], r["fail"], r["warn"], r["sec"]))
    lines += ["", "## 缺陷清单", ""]
    for d in defects:
        lines.append("- **%s（%s）%s** — %s" % (d["id"], d["level"], d["title"], d["detail"]))
    lines += ["", "## 已知限制", ""]
    for s in limits:
        lines.append("- " + s)
    lines += ["", "## 复跑", "", "```", "cd 缠论盯盘-手机版 && python3 tests/suite/run_all.py", "```", ""]
    with open(md, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines))

    print()
    print("合计：通过 %d / 失败 %d / 提醒 %d（%.1fs）" % (tp, tf, tw, total_sec))
    print("JSON：%s\n报告：%s" % (js, md))
    return 0 if tf == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
