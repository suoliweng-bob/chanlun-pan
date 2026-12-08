#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""11.16.5 每日一键：算 → 发，一个进程内闭环，失败退避重试。

为什么要它（替掉原来那张「19:00 算 / 19:20 切指针 / 19:40 补跑 / 19:50 告警」的时间表）：
  四个时刻 = 四个 job = 四份状态要互相知道对方干完没。任何一环没触发，后面全空转，
  而且谁也说不出「今天到底发成了没」。这套东西的复杂度不该长在定时器上。
  改成一个入口：pipeline 只重算过期层（失败整层回滚，不发半成品），全绿之后紧接着
  跑发布闸（逐表比 md5 + 比日期 + 幂等切指针）。进程内退避重试 3 次，
  只有最终还不行才告警一次。定时器只需要一个。

用法：
  python3 tools/daily.py                 # 算过期层 + 发布（不跑联网重采）
  python3 tools/daily.py --heavy         # 允许 L0 采集（联网取 K 线，慢）
  python3 tools/daily.py --asof 20261208 # 指定目标交易日
  python3 tools/daily.py --publish-only  # 只发布，不算（当日已算完时用）
  python3 tools/daily.py --retries 2     # 重试次数（默认 3，退避 0/10/30 分钟）
  python3 tools/daily.py --dry           # 只打印将执行什么

退出码：0 已发布或幂等跳过 ｜ 1 失败（表停在上一版，手机端会显示旧日期）｜ 2 环境缺失

设计上的硬约束（不要改）：
  · 算和发是两段，算失败就**不发**——宁可今天没有新版，也不能发半截数据。
  · 发布闸幂等：表指纹没变就不切指针，所以同一个命令一天调两次不会推两版。
  · 每次跑都写 tools/daily_log.jsonl，一行一条：谁跑的、花了多久、卡在哪一步。
"""
from __future__ import print_function
import argparse
import json
import os
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
LOG = os.path.join(HERE, 'daily_log.jsonl')


def stamp():
    return time.strftime('%Y-%m-%d %H:%M:%S')


def note(rec):
    try:
        with open(LOG, 'a', encoding='utf-8') as f:
            f.write(json.dumps(rec, ensure_ascii=False) + '\n')
    except Exception:
        pass


def run(argv, timeout=None, quiet=False):
    t0 = time.time()
    p = subprocess.Popen(argv, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    try:
        out, _ = p.communicate(timeout=timeout)
    except TypeError:      # py2 兜底，本机不会用到
        out, _ = p.communicate()
    txt = out.decode('utf-8', 'replace')
    sec = round(time.time() - t0, 1)
    if not quiet:
        tail = [l for l in txt.splitlines() if l.strip()][-6:]
        for l in tail:
            print('   ' + l)
    return p.returncode, sec, txt


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--asof', default='')
    ap.add_argument('--heavy', action='store_true', help='允许 pipeline 跑 L0 采集层')
    ap.add_argument('--publish-only', action='store_true')
    ap.add_argument('--compute-only', action='store_true',
                    help='只算+只在本地产清单（不联网校验、不切指针），给 19:00 那种只算不发的轮次用')
    ap.add_argument('--retries', type=int, default=3)
    ap.add_argument('--dry', action='store_true')
    a = ap.parse_args()

    t0 = time.time()
    rec = {'t': stamp(), 'asof': a.asof, 'heavy': a.heavy, 'steps': [], 'ok': False}
    print('每日一键 ｜ %s ｜ heavy=%s' % (stamp(), a.heavy))

    if not a.publish_only:
        argv = [sys.executable, 'tools/pipeline.py', 'run'] + (['--heavy'] if a.heavy else []) \
            + (['--dry'] if a.dry else [])
        print('\n[1/2] 算（只跑过期层，失败整层回滚）')
        rc, sec, _ = run(argv)
        rec['steps'].append({'step': 'pipeline', 'rc': rc, 'sec': sec})
        if a.dry:
            # 干跑本来就不该有结论：pipeline --dry 只是把命令印出来，不带执行结果
            print('\n（--dry：只打印，不执行、不发布）')
            note(rec)
            return 0
        if rc != 0:
            print('[1/2] pipeline 没过（rc=%d）→ 不发，表停在上一版' % rc)
            rec['why'] = 'pipeline rc=%d' % rc
            note(rec)
            return 1
        print('[1/2] OK %.1fs' % sec)

    # 发布：失败退避重试。19:00 网络抖一下不必等到第二天
    backoff = [0, 600, 1800, 3600]
    last = 1
    for i in range(max(1, a.retries)):
        wait = backoff[min(i, len(backoff) - 1)]
        if wait and not a.dry:
            print('\n发布第 %d 次，等 %d 秒' % (i + 1, wait))
            time.sleep(wait)
        print('\n[2/2] 发（逐表比 md5 + 比日期 + 幂等切指针）第 %d 次' % (i + 1))
        argv = [sys.executable, 'tools/publish_daily.py'] + (['--asof', a.asof] if a.asof else []) \
            + (['--local'] if (a.dry or a.compute_only) else [])
        rc, sec, txt = run(argv)
        rec['steps'].append({'step': 'publish#%d' % (i + 1), 'rc': rc, 'sec': sec})
        last = rc
        if rc == 0:
            break
        print('[2/2] 没过（rc=%d），剩下的交给下一次重试' % rc)

    if a.compute_only and last == 0:
        try:
            with open(os.path.join(ROOT, 'latest.json'), encoding='utf-8') as f:
                lp = json.load(f)
            print('\n待发布清单（%s，%d 张）：' % (lp.get('asof'), len(lp.get('tables', {}))))
            for k in sorted(lp.get('tables', {})):
                v = lp['tables'][k]
                print('  %-28s %s  %d B' % (k, (v.get('md5') or '')[:8], v.get('size') or v.get('bytes') or 0))
            print('（本轮只算不发：没有上传、没有切指针。发布要等有上传通道时再跑一次不带 --compute-only 的 daily.py）')
        except Exception:
            pass
    rec['ok'] = (last == 0)
    rec['sec'] = round(time.time() - t0, 1)
    note(rec)
    if last != 0:
        print('\n结论：今天这一版没发出去（%d 次都失败）。表停在上一版，手机端顶栏会显示旧日期。' % a.retries)
        return 1
    print('\n结论：%s（共 %.0f 秒）。' % ('算完了，待发布清单已列在上方，表还没上传' if a.compute_only
                                        else '算完了、也发出去了', rec['sec']))
    return 0


if __name__ == '__main__':
    sys.exit(main())
