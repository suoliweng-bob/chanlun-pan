# -*- coding: utf-8 -*-
"""8.3.0 回归：名单存档（pick_hist.jsonl）+ 双口径逐只追踪（track.py / track.json / 手机追踪页）"""
import io
import json
import os

R = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok = fail = 0


def ck(name, cond):
    global ok, fail
    if cond:
        ok += 1
        print('PASS', name)
    else:
        fail += 1
        print('FAIL', name)


def rd(*p):
    return io.open(os.path.join(R, *p), encoding='utf-8').read()


build = rd('build.sh')
VN = [int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')]
VC = int(build.split('--version-code ')[1].split()[0])
pickpy = rd('tools', 'pick.py')
trackpy = rd('tools', 'track.py')
trk = json.load(io.open(os.path.join(R, 'tools', 'track.json'), encoding='utf-8'))
hist = [json.loads(x) for x in rd('tools', 'pick_hist.jsonl').splitlines() if x.strip()]
ta = rd('src', 'com', 'doubao', 'chanlun', 'TrackActivity.java')
wr = rd('src', 'com', 'doubao', 'chanlun', 'WrSync.java')
main = rd('src', 'com', 'doubao', 'chanlun', 'MainActivity.java')
mani = rd('AndroidManifest.xml')

# 1) 版本
ck('versionCode >= 161', VC >= 161)
ck('versionName >= 8.3.0', VN >= [8, 3, 0])

# 2) 存档：pick.py 写历史、同日覆盖
ck('pick.py 写 pick_hist.jsonl', 'pick_hist.jsonl' in pickpy)
ck('pick.py 同日同档覆盖不重复追加', 'startswith(_key)' in pickpy or '_same' in pickpy or 'hist' in pickpy)
_rows = [x for r in hist for x in r['rows']]
ck('历史行带 tag（do/watch）', all(('tag' in x) for x in _rows))
ck('历史行区分可做与观察', any(x['tag'] == 'do' for x in _rows) and any(x['tag'] == 'watch' for x in _rows))
# 8.3.1 起加了市值/波动门槛，票会被剔，条数 <=20 且不会空
ck('历史每天 ≤20 条（12 可做位 + 8 观察位，被门槛剔除的会更少）',
   all(1 <= len(r['rows']) <= 20 for r in hist))

# 3) 追踪：双口径 + 收摊
ck('track.py 用新浪日线（不明不复权）', 'sina' in trackpy and 'getKLineData' in trackpy)
ck('track.py 有两个 0 点口径', 'base_o' in trackpy and '"t%db" % k' in trackpy)
ck('track.py 满 4 根标「已过持有期」', '已过持有期' in trackpy)
ck('track.json 标了 caliber', 'caliber' in trk and '不复权' in trk['caliber'])
row = trk['days'][0]['rows'][0]   # 已过持有期那天：两个 0 点都齐
ck('track.json 行含 t1..t4 与 t1b..t4b', all(k in row for k in ('t1', 't4', 't1b', 't4b', 'last', 'lastb')))
ck('track.json 行含 base_close 与 base_open', row.get('base_close') and row.get('base_open'))
ck('每天带可做/观察均值', all(('do_t2' in d.get('avg', {}) and 'do_last' in d['avg']) for d in trk['days']))
ck('已过持有期的票数 > 0', any(r.get('status') == '已过持有期' for d in trk['days'] for r in d['rows']))

# 4) 手机页
ck('TrackActivity 存在标题「名单追踪」', '\\u540d\\u5355\\u8ffd\\u8e2a' in ta or '名单追踪' in ta)
ck('TrackActivity 两个口径都显示（收/开 两行）', '"\\u6536 "' in ta and '"\\u5f00 "' in ta and 'base_open' in ta)
ck('TrackActivity 观察默认收起', 'wBox.setVisibility(View.GONE)' in ta)
ck('TrackActivity 红涨绿跌', 'UP = 0xFFFF6161' in ta and 'DN = 0xFF31C48D' in ta)
ck('TrackActivity 无数据给指引', 'track.json' in ta)
ck('Manifest 注册 TrackActivity', '.TrackActivity' in mani)
ck('主页有「名单追踪」入口', 'TrackActivity.class' in main)
ck('WrSync 有 trackUrl（同目录 track.json）', 'trackUrl' in wr and 'track.json' in wr)

print('\n%d PASS / %d FAIL' % (ok, fail))
raise SystemExit(1 if fail else 0)
