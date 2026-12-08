#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""11.16.4 发布闸：一条命令跑完「本地自检 → 远端逐表校验 → 生成指针」三步。

为什么要它：
  以前 19:00 这轮是「先算 → 再挨个上传 → 完事」。中间任何一步断了，CDN 上
  就是「一半新一半旧」，而第二天手机端照常显示旧数据，没有任何地方告诉你
  「今天这一版到底发成了没有」。12-01 就漏过 5 张（wr_zigzag / wr_strict /
  prof.txt 这些客户端真在读的表），当时只有 manifest --check 比对本地，远端
  根本没验。

跑法：
  python3 tools/publish_daily.py                 # 全流程，asof 取 pick.json 的 day
  python3 tools/publish_daily.py --asof 20261208 # 指定目标交易日
  python3 tools/publish_daily.py --local         # 只做本地三步，不连 CDN
  python3 tools/publish_daily.py --quiet         # 只打失败

退出码：0 全过（可以切指针）｜1 有失败（不许切指针）｜2 环境/清单缺失
"""
from __future__ import print_function
import argparse
import hashlib
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, 'assets')


def run(tag, argv, quiet=False):
    """跑一个子脚本，返回 (rc, 输出尾部)。失败时把尾巴原样打出来——不吞。"""
    p = subprocess.Popen(argv, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out, _ = p.communicate()
    txt = out.decode('utf-8', 'replace')
    if p.returncode != 0:
        print('[%s] 失败 rc=%d' % (tag, p.returncode))
        tail = [l for l in txt.splitlines() if l.strip()][-14:]
        for l in tail:
            print('   ' + l)
    elif not quiet:
        tail = [l for l in txt.splitlines() if l.strip()][-3:]
        for l in tail:
            print('[%s] %s' % (tag, l))
    return p.returncode, txt


def md5file(p):
    import hashlib
    h = hashlib.md5()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 20), b''):
            h.update(b)
    return h.hexdigest()


def asof_from_pick():
    try:
        with open(os.path.join(ASSETS, 'pick.json'), encoding='utf-8') as f:
            d = json.load(f)
        v = d.get('day') or d.get('date') or d.get('asof') or ''
        return str(v)[:8]
    except Exception:
        return ''


def pointer_state(path):
    """记下「这次指针是哪个地址」。aka 短链每次上传都换，所以指针地址本身会变，
    必须落在文件里，否则下一轮无从对比「手机上那张和我刚发的是不是同一份」。"""
    if not os.path.exists(path):
        return ''
    try:
        return open(path, encoding='utf-8').read().strip()
    except Exception:
        return ''


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--asof', default='')
    ap.add_argument('--local', action='store_true', help='不连 CDN，只做本地自检与指针生成')
    ap.add_argument('--quiet', action='store_true')
    a = ap.parse_args()

    asof = a.asof or asof_from_pick()
    if not asof:
        print('拿不到 asof（pick.json 里没有 day/date），用 --asof 指定')
        return 2

    print('发布闸 ｜ 目标交易日 %s' % asof)
    bad = 0

    # 1）本地：清单 vs 磁盘。这条拦的是「算完了但本地文件被改过/删过」
    rc, _ = run('本地清单', [sys.executable, 'tools/manifest.py', '--check'], a.quiet)
    if rc != 0:
        print('   本地清单与磁盘不一致 → 先重新生成 manifest 再发')
        bad += 1

    # 2）远端：逐表下载比 md5 + 每日表比日期。这条拦的是「本地对、远端还是旧的」
    if not a.local:
        rc, _ = run('远端校验', [sys.executable, 'tools/verify_cdn.py', '--asof', asof]
                    + (['--quiet'] if a.quiet else []), a.quiet)
        if rc != 0:
            bad += 1
    else:
        print('[远端校验] 跳过（--local）')

    # 3）指针：只有前两步全过才生成，任何一张失败就不产出新指针
    if bad == 0:
        rc, _ = run('生成指针', [sys.executable, 'tools/gen_latest.py',
                                '--out', os.path.join(ROOT, 'latest.json')], a.quiet)
        if rc != 0:
            bad += 1
    else:
        print('[生成指针] 跳过：上游有 %d 处失败，这一版不许切指针' % bad)

    ptrf = os.path.join(HERE, 'latest_url.txt')
    old = pointer_state(ptrf)
    # 幂等：表没变就不许再切一次指针。否则「19:20 收口 + 19:40 补跑 + 23:30 重算」
    # 三处各切一次，手机端一晚上被推三版、缓存反复失效，版本号还会乱跳。
    same = False
    if bad == 0:
        try:
            with open(os.path.join(ROOT, 'latest.json'), encoding='utf-8') as f:
                lp = json.load(f)
            n = len(lp.get('tables', {}))
            print('指针已生成 latest.json ｜ ver=%s ｜ asof=%s ｜ 表 %d 张 ｜ %d B'
                  % (lp.get('ver'), lp.get('asof'), n, os.path.getsize(os.path.join(ROOT, 'latest.json'))))
            # 比的是「表的指纹集合」，不是文件 md5——gen_latest 每次都写新的 gen_time，
            # 文件 md5 永远不同，拿它判幂等等于永不幂等。
            mdh = os.path.join(HERE, 'latest_md5.txt')
            tb = lp.get('tables', {})
            fp = hashlib.md5(json.dumps(sorted([[k, v.get('md5', ''), v.get('bytes', v.get('size', 0))]
                                              for k, v in tb.items()]), ensure_ascii=False)
                             .encode('utf-8')).hexdigest()
            prev = open(mdh, encoding='utf-8').read().strip() if os.path.exists(mdh) else ''
            same = (prev == fp)
            if same:
                print('表的指纹与上一版完全相同（%s，%d 张）→ 不切指针，手机端无需重拉' % (fp[:8], len(tb)))
            else:
                open(mdh, 'w', encoding='utf-8').write(fp + '\n')
        except Exception as e:
            print('指针生成后读不出来：%s' % e)
            bad += 1

    if old:
        print('上一版指针地址：%s' % old)
    if same:
        print('\n结论：全过，但指针未变，本轮不动发布（幂等跳过）。')
        return 0
    print('下一步：把 latest.json 传上去，再把新地址写进 tools/latest_url.txt 与 App 设置的检索框。')
    print('注意：aka 短链每次上传都是新地址，指针地址本身会变——真要「地址永不变」，'
          '得换一个支持固定 key 覆盖的托管点（见 docs 里的分发说明）。')

    if bad:
        print('\n结论：%d 处失败，今天这一版不要切指针，等补跑。' % bad)
        return 1
    print('\n结论：全过，可以切指针。')
    return 0


if __name__ == '__main__':
    sys.exit(main())
