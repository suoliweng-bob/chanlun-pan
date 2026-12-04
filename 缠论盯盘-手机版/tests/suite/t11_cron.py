# -*- coding: utf-8 -*-
"""L11 定时任务快照：11 条任务不许悄悄增减、改点、停用。

测试跑在云主机上，不能直接问定时任务服务，所以用项目根 cron_snapshot.json 做基线：
  ① 快照必须是 11 条、全 Active、时区 Asia/Shanghai；
  ② 标题与时间表达式必须与《补齐清单》定稿的一致（改点必须走版本登记 + 重拍快照）；
  ③ 快照过期（>14 天）视为提醒，提示重拍，避免拿旧快照自证。
"""
import io
import json
import os
import sys
import time

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SNAP = os.path.join(ROOT, "..", "cron_snapshot.json")

EXPECT = {
    "A股盘前预判·06:10": "10 6 * * 1-5",
    "A股早八点·日韩与外盘跟踪": "rrule:8,9/12,34",
    "A股盘中盯盘·开盘段": "rrule:9,10/21,35",
    "A股盘中盯盘·上午段": "rrule:9,11/20,50",
    "A股午间复盘": "50 11 * * 1-5",
    "A股盘中盯盘·午后段": "rrule:13,14/15,35",
    "A股收盘复盘总结＋个股收盘单页·15:21": "21 15 * * 1-5",
    "A股月度全量归档": "rrule:MONTHLY -1",
    "A股次日启动板块推荐·晚10点": "rrule:16,22/0,10",
    "每日胜率表重算": "30 23 * * *",
    "刷新编排自检": "50 23 * * *",
}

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
    if not os.path.exists(SNAP):
        ok("cron_snapshot.json 存在", False, SNAP)
        return
    d = json.load(io.open(SNAP, encoding="utf-8"))
    jobs = d.get("jobs") or []
    ok("快照条数 11", len(jobs) == 11, "实际 %d" % len(jobs))
    ok("快照时区 Asia/Shanghai", d.get("timezone") == "Asia/Shanghai", str(d.get("timezone")))
    ok("全部 Active", all(j.get("enabled") for j in jobs),
       "停用：%s" % [j["title"] for j in jobs if not j.get("enabled")])
    got = {j["title"]: j.get("schedule") for j in jobs}
    for t, s in EXPECT.items():
        ok("任务在册：%s" % t, t in got, "快照缺这条")
        if t in got:
            ok("时间未变：%s" % t, str(got[t]).strip() == s, "快照 %s / 定稿 %s" % (got[t], s))
    extra = [t for t in got if t not in EXPECT]
    ok("没有计划外新增任务", not extra, "多出：%s" % extra)
    try:
        age = (time.time() - os.path.getmtime(SNAP)) / 86400.0
    except Exception:
        age = 999
    if age > 14:
        warn("快照已 %.1f 天未重拍" % age, "任务有改动时请重拍 cron_snapshot.json 并登记版本")
    print("定时任务快照：PASS %d / FAIL %d / 提醒 %d" % (P, F, W))
    return 0 if F == 0 else 1


if __name__ == "__main__":
    sys.exit(main() or 0)
