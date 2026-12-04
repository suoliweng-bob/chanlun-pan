# -*- coding: utf-8 -*-
"""股票名称缓存（8.1.1）：代码→名称，落 cache/names.json。
为什么要它：名称取不到时 bad() 会把票判成「名称未知」剔除，同一份数据两次跑名单就会不一样。
数据源顺序：腾讯 qt.gtimg.cn（GBK，一批 50 只，实测最稳）→ 东财 ulist.np（兜底）。
东财 push2 在短时间大量请求后会直接断连（curl rc=56），所以不再把它当主力。
用法：python3 names.py --codes 605378,002354   只补这些里缺的
      python3 names.py --all                   用缓存里已有的代码全部重拉（不常用）
      from names import load                   读缓存
"""
import io, json, os, subprocess, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
FP = os.path.join(HERE, 'cache', 'names.json')
TX = 'https://qt.gtimg.cn/q=%s'
EM = 'https://push2.eastmoney.com/api/qt/ulist.np/get?secids=%s&fields=f12,f14'


def txcode(code):
    c = str(code).strip()
    if c.startswith(('6', '9', '5')):
        return 'sh' + c
    if c.startswith(('4', '8')):
        return 'bj' + c
    return 'sz' + c


def secid(code):
    c = str(code)
    return ('1.' if c.startswith(('6', '5', '9')) else ('0.' if c[0] in '03' else '0.')) + c


def _curl(url, timeout=20):
    r = subprocess.run(['curl', '-s', '--max-time', str(timeout), url,
                        '-H', 'User-Agent: Mozilla/5.0',
                        '-H', 'Referer: https://quote.eastmoney.com/'],
                       capture_output=True)
    return r.returncode, r.stdout


def _tx(batch):
    rc, raw = _curl(TX % ','.join(txcode(c) for c in batch))
    if rc != 0 or not raw:
        return {}
    text = raw.decode('gbk', 'ignore')
    out = {}
    for line in text.split(';'):
        line = line.strip()
        if '="' not in line:
            continue
        body = line.split('="', 1)[1].rstrip('"')
        f = body.split('~')
        if len(f) > 2 and f[0] in ('1', '51', '52') or (len(f) > 2 and f[2].isdigit()):
            code, name = f[2], f[1]
            if code.isdigit() and name and name != '-' and len(name) <= 12:
                out[code] = name
    return out


def _em(batch):
    rc, raw = _curl(EM % ','.join(secid(c) for c in batch))
    if rc != 0 or not raw:
        return {}
    try:
        j = json.loads(raw.decode('utf-8', 'ignore'))
    except Exception:
        return {}
    out = {}
    for d in ((j.get('data') or {}).get('diff') or []):
        c, n = str(d.get('f12') or ''), str(d.get('f14') or '')
        if c and n and n != '-':
            out[c] = n
    return out


def refresh(codes, force=False):
    """补 codes 里缓存没有的名字；force=True 则全部重拉。返回合并后的字典。"""
    cur = {} if force else load()
    todo = [c for c in (str(x) for x in codes) if c and c.isdigit()]
    if not force:
        todo = [c for c in todo if c not in cur]
    if not todo:
        return cur
    for i in range(0, len(todo), 50):
        batch = todo[i:i + 50]
        got = _tx(batch)
        miss = [c for c in batch if c not in got]
        if miss:
            got.update(_em(miss))
        cur.update(got)
        time.sleep(0.12)
    if cur:
        os.makedirs(os.path.dirname(FP), exist_ok=True)
        json.dump(cur, io.open(FP, 'w', encoding='utf-8'), ensure_ascii=False)
    return cur


def save(d):
    try:
        os.makedirs(os.path.dirname(FP), exist_ok=True)
        json.dump(d, io.open(FP, 'w', encoding='utf-8'), ensure_ascii=False)
    except Exception:
        pass


def load():
    try:
        return json.load(io.open(FP, encoding='utf-8'))
    except Exception:
        return {}


if __name__ == '__main__':
    if '--all' in sys.argv:
        codes = list(load().keys())
    elif '--codes' in sys.argv:
        codes = sys.argv[sys.argv.index('--codes') + 1].split(',')
    else:
        codes = []
    d = refresh(codes, force=('--all' in sys.argv)) if codes else load()
    print('names.json %d 只' % len(d))
