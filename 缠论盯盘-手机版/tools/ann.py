# -*- coding: utf-8 -*-
"""公告硬事件过滤（8.0.4）
只做机器可判的几类，不做叙事。结果落 cache/ann/<code>.json，供 pick.py 读取。
硬事件（进观察区，不做首选）：减持 / 解禁 / 预亏 / 问询函类 / 停牌 / 退市风险
软事件（只做标签，不影响可做）：增持、回购、预增、中标/重大合同
"""
import json, io, os, sys, time, urllib.request

BASE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(BASE, 'cache', 'ann')
API = ('https://np-anotice-stock.eastmoney.com/api/security/ann'
       '?sr=-1&page_size=40&page_index=1&ann_type=A&client_source=web&stock_list=%s')

HARD = [
    ('减持', ['减持']),
    ('解禁', ['限售股上市流通', '解除限售', '解禁']),
    ('预亏', ['预亏', '首亏', '续亏', '业绩预减', '预计亏损', '亏损']),
    ('问询', ['问询函', '关注函', '监管函', '警示函', '立案', '行政处罚', '纪律处分']),
    ('停牌', ['停牌']),
    ('退市风险', ['退市风险警示', '终止上市', '被实施其他风险警示']),
]
SOFT = [
    ('增持', ['增持']),
    ('回购', ['回购']),
    ('预增', ['预增', '扭亏', '业绩快报']),
    ('订单', ['中标', '重大合同', '签订']),
]


def norm(d):
    return (d or '')[:10].replace('-', '')


def fetch(code, retry=2):
    url = API % code
    for i in range(retry + 1):
        try:
            req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
            raw = urllib.request.urlopen(req, timeout=12).read().decode('utf-8', 'ignore')
            j = json.loads(raw)
            return j.get('data', {}).get('list') or []
        except Exception as e:
            if i == retry:
                return None
            time.sleep(1.2)
    return None


DONE = ['实施完成', '时间届满', '减持结果', '进展公告', '计划实施完毕']


COL_HARD = [('停牌', ['停牌复牌']), ('解禁', ['限售解禁']), ('问询', ['监管问询', '问询']),
            ('退市风险', ['退市风险']), ('减持', ['股东减持'])]
COL_SOFT = [('回购', ['股份回购']), ('增持', ['股东增持']), ('业绩', ['业绩预告'])]


def cols_of(it):
    out = []
    for c in (it.get('columns') or []):
        nm = c.get('column_name') or ''
        if nm:
            out.append(nm)
    return '|'.join(out)


def classify(title, cols=''):
    """先看标题，再看公告栏（columns）——「停牌进展」「重组进展」这类标题不带停牌字样，靠栏目兜住"""
    t = title or ''
    if '减持' in t and any(k in t for k in DONE):
        return None, ''
    if '停牌前' in t or '复牌' in t:
        return None, ''
    if '问询' in t and '回复' in t:
        return None, ''
    for cat, kws in HARD:
        if any(k in t for k in kws):
            return 'hard', cat
    for cat, kws in COL_HARD:
        if any(k in (cols or '') for k in kws):
            if '业绩' in t and not any(x in t for x in ('亏', '减', '下滑', '下降')):
                continue
            if cat == '减持' and any(k in t for k in DONE):
                continue
            return 'hard', cat
    for cat, kws in SOFT:
        if any(k in t for k in kws):
            return 'soft', cat
    for cat, kws in COL_SOFT:
        if any(k in (cols or '') for k in kws):
            return 'soft', cat
    return None, ''


def brief(title):
    t = title or ''
    if ':' in t:
        t = t.split(':', 1)[1]
    return t[:34]


def get(code, asof, win=10, use_cache=True):
    """取某只票的事件结论：优先读缓存（同日），否则现取并落缓存；失败返回 None"""
    fp = os.path.join(CACHE, str(code) + '.json')
    if use_cache and os.path.exists(fp):
        try:
            d = json.load(open(fp, encoding='utf-8'))
            if d.get('asof') == str(asof) and d.get('win') == win and d.get('v') == 2:
                return d
        except Exception:
            pass
    lst = fetch(code)
    if lst is None:
        return None
    import datetime
    try:
        A = datetime.date(int(str(asof)[:4]), int(str(asof)[4:6]), int(str(asof)[6:8]))
    except Exception:
        A = datetime.date.today()
    hard, soft = [], []
    for it in lst:
        d0 = norm(it.get('notice_date'))
        if not d0:
            continue
        try:
            B = datetime.date(int(d0[:4]), int(d0[4:6]), int(d0[6:8]))
        except Exception:
            continue
        if not (0 <= (A - B).days <= win):
            continue
        kind, cat = classify(it.get('title'), cols_of(it))
        if not kind:
            continue
        rec = {'d': d0, 'cat': cat, 't': brief(it.get('title')), 'code': it.get('art_code')}
        (hard if kind == 'hard' else soft).append(rec)
    d = {'code': str(code), 'asof': str(asof), 'win': win, 'v': 2,
         'hard': hard[:4], 'soft': soft[:3]}
    try:
        os.makedirs(CACHE, exist_ok=True)
        json.dump(d, open(fp, 'w', encoding='utf-8'), ensure_ascii=False)
    except Exception:
        pass
    return d


def main():
    asof = '20260101'
    win = 10
    a = sys.argv[1:]
    for i, x in enumerate(a):
        if x == '--asof':
            asof = a[i + 1]
        if x == '--win':
            win = int(a[i + 1])
    os.makedirs(CACHE, exist_ok=True)
    pk = json.load(io.open(os.path.join(BASE, 'pick.json'), encoding='utf-8'))
    codes = []
    for p in pk.get('picks', []):
        codes.append((p['code'], p['name']))
    for p in pk.get('watch', [])[:40]:
        codes.append((p['code'], p['name']))
    seen, out = set(), []
    for code, name in codes:
        if code in seen:
            continue
        seen.add(code)
        lst = fetch(code)
        if lst is None:
            out.append((code, name, 'ERR', [], []))
            continue
        hard, soft = [], []
        for it in lst:
            d = norm(it.get('notice_date'))
            if not d or d > asof:
                continue
            if (int(asof) - int(d)) > win * 100:
                pass
            kind, cat = classify(it.get('title'), cols_of(it))
            if not kind:
                continue
            rec = {'d': d, 'cat': cat, 't': brief(it.get('title')), 'code': it.get('art_code')}
            (hard if kind == 'hard' else soft).append(rec)
        import datetime
        A = datetime.date(int(asof[:4]), int(asof[4:6]), int(asof[6:8]))
        def inwin(r):
            B = datetime.date(int(r['d'][:4]), int(r['d'][4:6]), int(r['d'][6:8]))
            return 0 <= (A - B).days <= win
        hard = [r for r in hard if inwin(r)][:4]
        soft = [r for r in soft if inwin(r)][:3]
        io.open(os.path.join(CACHE, code + '.json'), 'w', encoding='utf-8').write(
            json.dumps({'code': code, 'name': name, 'asof': asof, 'win': win,
                        'hard': hard, 'soft': soft}, ensure_ascii=False))
        out.append((code, name, 'OK', hard, soft))
        time.sleep(0.3)
    for code, name, st, hard, soft in out:
        hs = ' '.join('%s%s:%s' % (r['cat'], r['d'][4:], r['t'][:12]) for r in hard)
        ss = ' '.join('%s%s' % (r['cat'], r['d'][4:]) for r in soft)
        print('%-7s %-6s %-4s %s%s' % (code, name, st, ('HARD ' + hs) if hs else 'hard-', (' | soft ' + ss) if ss else ''))


if __name__ == '__main__':
    main()
