#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 latest.json —— 手机端的「映射指针表」。

为什么需要它：
  APK 里的 assets/cdn_map.json 是「文件名 -> CDN 短链」的固定映射，而每次上传表
  短链都会变，于是过去每改一次数据就得重打包一次 APK，否则手机永远拉老 URL。
  把这份映射搬到远端的一个固定地址上（本文件产物），手机只认那个固定地址，
  以后换表只改 latest.json，不必再发版。

产物两种形态都能被 APK 识别（WrSync.pullPointer）：
  扁平 {"pick.json":"https://…"}  —— 直接把 --flat 输出当作 cdn_map 用
  带元信息 {"gen_time":…,"tables":{"pick.json":{"url":…,"md5":…}}}  —— 默认

用法：
  python3 tools/gen_latest.py                       # 读 tools/url_map.json，输出 latest.json
  python3 tools/gen_latest.py --flat                # 只输出扁平映射（可直接当 cdn_map）
  python3 tools/gen_latest.py --out dist/latest.json
  python3 tools/gen_latest.py --check               # 只校验，不写
"""
import argparse
import hashlib
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, 'assets')


def md5_of(p):
    h = hashlib.md5()
    with open(p, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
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


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--map', default=os.path.join(HERE, 'url_map.json'))
    ap.add_argument('--out', default=os.path.join(ROOT, 'latest.json'))
    ap.add_argument('--flat', action='store_true', help='只输出扁平 文件名->URL 映射')
    ap.add_argument('--check', action='store_true')
    a = ap.parse_args()

    with open(a.map, encoding='utf-8') as f:
        umap = json.load(f)

    tables = {}
    missing = []
    for fn, url in sorted(umap.items()):
        if not isinstance(url, str) or not url.startswith('http'):
            missing.append(fn)
            continue
        # url_map 的 key 可能带子目录（profile/zigzag.json），实际文件在 assets 下同名去目录
        base = os.path.join(ASSETS, os.path.basename(fn))
        rec = {'url': url}
        if os.path.exists(base):
            rec['md5'] = md5_of(base)
            rec['size'] = os.path.getsize(base)
            sf = asof_of(base)
            if sf:
                rec['asof'] = sf
        tables[fn] = rec

    if a.check:
        print('映射条目 %d，可用 %d，缺地址 %d' % (len(umap), len(tables), len(missing)))
        if missing:
            print('缺地址：' + ','.join(missing))
        return 0 if tables else 1

    if a.flat:
        body = {k: v['url'] for k, v in tables.items()}
    else:
        body = {
            'gen_time': time.strftime('%Y-%m-%d %H:%M:%S'),
            'asof': max([v.get('asof', '') for v in tables.values()] or ['']),
            'ver': 1,
            'tables': tables,
        }

    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, 'w', encoding='utf-8') as f:
        json.dump(body, f, ensure_ascii=False, indent=1)
    print('已生成 %s：表 %d 张%s' % (
        a.out, len(tables), ('，缺地址 ' + ','.join(missing)) if missing else ''))
    return 0


if __name__ == '__main__':
    sys.exit(main())
