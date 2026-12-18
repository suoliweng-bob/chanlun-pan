#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把产线表打成「给 PC 的投递包」——只装变过的表，不装没变的。

为什么要它：
  PC 端（4.5.26）已经能从固定目录读指针（latest.json）再按 md5 逐张比对拉表，
  但没人往那个目录里放东西。产线在这台机器上出表，PC 在另一台机器上，中间得有人搬。
  搬的时候不该每次把 30 多张表全搬一遍：一天真变的通常就几张，全量包 10MB 出头，
  每次下载解压都白费。这个脚本负责「只挑变了的」，剩下的交给搬运。

产物（默认 dist/ptr/）：
  latest.json     指针：{gen_time, asof, ver, tables:{文件名:{url,md5,bytes,asof}}}
                  url 写相对文件名——PC 端按「指针文件所在目录」解析，所以表要和它同级。
  ptr-<asof>.zip  只含「新增或 md5 变了」的表 + latest.json，解压后平铺到投递目录。
  state.json      上次各表的 md5，判断「变了没有」靠它；不放进 zip。

用法：
  python3 tools/push_to_pc.py                 # 增量打包
  python3 tools/push_to_pc.py --all           # 无视 state，全量打包
  python3 tools/push_to_pc.py --dry           # 只算变了几张，不写文件
  python3 tools/push_to_pc.py --src <表目录> --out <输出目录>

退出码：0 正常；1 没有可用表（src 目录读不到东西）。
"""
import argparse
import hashlib
import json
import os
import sys
import time
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, 'assets')

# 这些不是「表」，是配置或自身产物：跟包走、不该投递
# pattern_stats.json（11.29.0）是审计留档：它的内容已经并进 lhb.json 的 pat 段，
# 单独投递只会把指针从 32 张推到 33 张，打乱手机端「按序取前 N 张」的位置，所以不投。
SKIP_EXACT = {'cdn_map.json', 'ptr.txt', 'state.json', 'pattern_stats.json',
               # intraday.json 是包内空态兜底，A 链路（可写托管）未打通前不纳入公网投递；
               # 待第二步接入指针清单后再移除此排除。
               'intraday.json'}
SKIP_PREFIX = ('tbl_digest',)
SKIP_SUFFIX = ('.md5',)

# 产线四张低频表（板热/5 日榜/席位/龙虎榜明细）。它们不在 cdn_map 里，
# 本地投递不需要 URL，所以能一起带上——这是本地通道比公网通道多出来的一截。
EXTRA_WANTED = ('boardhot.json', 'lhb5.json', 'seats.json', 'lhb.json', 'lcb.json')


def md5_of(p, chunk=1 << 20):
    h = hashlib.md5()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(chunk), b''):
            h.update(c)
    return h.hexdigest()


def asof_of(path):
    """尽量从表里读出数据截止日：优先 asof / date / trade_date，读不到就留空。"""
    try:
        with open(path, encoding='utf-8') as f:
            d = json.load(f)
    except Exception:
        return ''
    if isinstance(d, dict):
        for k in ('asof', 'date', 'trade_date', 'updated', 'gen_time'):
            v = d.get(k)
            if isinstance(v, str) and v:
                return v
    return ''


def scan(src):
    """列出可投递的表：名字 -> (路径, md5, 字节, asof)。"""
    out = {}
    for nm in sorted(os.listdir(src)):
        p = os.path.join(src, nm)
        if not os.path.isfile(p):
            continue
        if not (nm.endswith('.json') or nm.endswith('.txt')):
            continue
        if nm in SKIP_EXACT or nm.startswith(SKIP_PREFIX) or nm.endswith(SKIP_SUFFIX):
            continue
        size = os.path.getsize(p)
        # 0 字节的文件不是表（snapshot_date.txt 这类占位），投过去 PC 端只会在
        # 校验环节判 empty 然后记一次失败——白造一条红字，不如源头就不装
        if size <= 0:
            continue
        out[nm] = (p, md5_of(p), size, asof_of(p))
    return out


def load_state(path):
    try:
        with open(path, encoding='utf-8') as f:
            d = json.load(f)
        return d.get('md5', {}), d.get('asof', '')
    except Exception:
        return {}, ''


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--src', default=ASSETS)
    ap.add_argument('--out', default=os.path.join(ROOT, 'dist', 'ptr'))
    ap.add_argument('--asof', default='', help='包名用的日期，默认取今天的 yyyyMMdd')
    ap.add_argument('--all', action='store_true', help='无视上次状态，全量打包')
    ap.add_argument('--dry', action='store_true', help='只报变化，不写任何文件')
    ap.add_argument('--no-zip', action='store_true', help='只写 latest.json（投递目录和产线同一台机器时用）')
    a = ap.parse_args()

    tables = scan(a.src)
    if not tables:
        print('没有可投递的表：%s' % a.src)
        return 1

    os.makedirs(a.out, exist_ok=True)
    state_path = os.path.join(a.out, 'state.json')
    last_md5, last_asof = load_state(state_path)

    changed = []
    for nm, (p, md5, size, asof) in tables.items():
        if a.all or last_md5.get(nm) != md5:
            changed.append(nm)

    asof = a.asof or max([t[3] for t in tables.values()] or ['']) or time.strftime('%Y%m%d')
    asof8 = ''.join(ch for ch in asof if ch.isdigit())[:8] or time.strftime('%Y%m%d')

    # 指针：所有表都在里面，url 写相对文件名。PC 端 resolve() 按「指针所在目录」展开，
    # 所以解压后表必须和 latest.json 同级。
    ptr = {
        'gen_time': time.strftime('%Y-%m-%d %H:%M:%S'),
        'asof': asof,
        'ver': 1,
        'src': 'chanlun-phone/push_to_pc',
        'tables': {nm: {'url': nm, 'md5': t[1], 'bytes': t[2], **({'asof': t[3]} if t[3] else {})}
                   for nm, t in tables.items()},
    }

    # 低频四张表在不在，直接影响「板热/席位」落后不落后，报出来让人一眼看到
    extra = [nm for nm in EXTRA_WANTED if nm in tables]

    if a.dry:
        print('表 %d 张，变了 %d 张%s' % (
            len(tables), len(changed),
            ('：' + ','.join(changed[:8]) + ('…' if len(changed) > 8 else '')) if changed else '（无变化）'))
        print('低频表在位：%s' % (','.join(extra) if extra else '一张都没有'))
        return 0

    ptr_path = os.path.join(a.out, 'latest.json')
    with open(ptr_path, 'w', encoding='utf-8') as f:
        json.dump(ptr, f, ensure_ascii=False, indent=1)

    zip_path = ''
    if not a.no_zip:
        # 名字带时分：同一天跑两次（20:30 首发与 21:30 确认）不能互相覆盖，
        # 否则第一次搬失败要重试时，包已经被第二次的空包顶掉了
        zip_path = os.path.join(a.out, 'ptr-%s-%s.zip' % (asof8, time.strftime('%H%M')))
        # 只装变了的；latest.json 每次都装（指针本身必须最新）。
        # 解压后平铺，和指针同级——这一点和 dist 里的目录结构无关。
        with zipfile.ZipFile(zip_path, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for nm in changed:
                z.write(tables[nm][0], arcname=nm)
            z.write(ptr_path, arcname='latest.json')

    # state 落盘放在最后：中途失败时下次会重打一遍，宁可多搬也不漏搬
    md5map = {nm: t[1] for nm, t in tables.items()}
    with open(state_path, 'w', encoding='utf-8') as f:
        json.dump({'at': time.strftime('%Y-%m-%d %H:%M:%S'), 'asof': asof, 'md5': md5map},
                  f, ensure_ascii=False, indent=1)

    print('表 %d 张，变了 %d 张' % (len(tables), len(changed)))
    if changed:
        print('  ' + ','.join(changed[:10]) + ('…' if len(changed) > 10 else ''))
    print('指针 %s' % ptr_path)
    if zip_path:
        print('投递包 %s（%.1f MB）' % (zip_path, os.path.getsize(zip_path) / 1048576.0))
    print('低频表在位：%s' % (','.join(extra) if extra else '一张都没有'))
    return 0


if __name__ == '__main__':
    sys.exit(main())
