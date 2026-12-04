# -*- coding: utf-8 -*-
"""8.4.0 回归：超跌事件名单（事件型）+ 8.3.1 的对照基准与同期对照行"""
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

# 1 版本
ck('版本 8.4.0', VN == [8, 4, 0])
ck('versionCode 163', VC == 163)

# 2 选股脚本：回放参数 + 两层对照池
ck('pick.py 有 --hist', '"--hist"' in pickpy)
ck('pick.py 有 --nas（回放不吃最新一根）', '"--nas"' in pickpy)
ck('pick.py 存档写 pool（明细 code/amt/atr/ch）',
   'pool=[[c["code"], c["amt"],' in pickpy and 'for c in CAND],' in pickpy)
ck('pick.py 存档写 qual', 'qual=[c["code"] for c in WATCH]' in pickpy)

# 3 追踪脚本：本地缓存优先 + 对照统计
ck('track.py 本地日线优先', 'LOCAL = os.path.join(HERE, "cache", "bars_nfq")' in trackpy)
ck('track.py 有 group_ret', 'def group_ret(' in trackpy)
ck('track.py 算 bench/qual', 'bench = group_ret(' in trackpy and 'qual = group_ret(' in trackpy)
ck('track.py 写 all 汇总', '"all"' in trackpy or 'out["all"]' in trackpy)
ck('track.py 停牌不拿旧价冒充', '_idx_of' in trackpy and 'arr[i][0] == ds' in trackpy)

# 4 存档：天数与字段
ck('存档 ≥ 20 天', len(hist) >= 20)
ck('存档每天一行不重复', len({(str(h['day']), h.get('batch')) for h in hist}) == len(hist))
withpool = [h for h in hist if h.get('pool')]
ck('存档带候选池', len(withpool) >= 20)
ck('候选池规模 >1000', all(len(h['pool']) > 1000 for h in withpool))
ck('存档带合格池（观察为空的天不计）', sum(1 for h in hist if h.get('qual')) >= len(hist) - 2)
ck('可做/观察标记齐', all(r.get('tag') in ('do', 'watch') for h in hist for r in h.get('rows', [])))

# 5 追踪产物
ck('track.json 天数与存档一致', trk['n_days'] == len(hist))
ck('当天有对照基准', all(d.get('bench') for d in trk['days'] if d.get('n_pool')))
ck('基准含 T+2 均值（末尾两天还没满 2 个交易日）',
   all(d['bench'].get('t2') is not None for d in trk['days'][:-2] if d.get('bench')))
ck('顶层 all 有 bench_t2', trk['all'].get('bench_t2') is not None)
ck('顶层 all 有 qual_t2', trk['all'].get('qual_t2') is not None)
ck('顶层 all 有 do_t2', trk['all'].get('do_t2') is not None)
ck('口径写清不复权', '不复权' in trk.get('caliber', ''))

# 6 手机追踪页
ck('TrackActivity 有 sum3/sum4', 'sum3' in ta and 'sum4' in ta)
ck('TrackActivity 读 all', 'j.optJSONObject("all")' in ta)
ck('对照行含全候选/合格池', '全候选' in ta and '合格池' in ta)
ck('对照行给差值结论', '排序没加分' in ta)


# ── 8.4.0 超跌事件
pk = open("tools/pick.py", encoding="utf-8").read()
ck('pick 有 dip-top 默认 3', 'default=3, help="超跌事件' in pk)
ck('pick 规则含前日 0~3%', 'if not (0 <= _pch < 3):' in pk)
ck('pick 规则含 5日跌>18%', 'if float(c.get("m5") or 0) > -18:' in pk)
ck('pick 规则剔封死跌停', 'if c.get("sealed") is not False:' in pk)
dj = open("src/com/doubao/chanlun/Data.java", encoding="utf-8").read()
ck('Data 解析 dip 字段', 'PKDIP' in dj and 'optJSONArray("dip")' in dj)
ck('Data 正文含超跌段', '超跌事件 ' in dj)
ta2 = open("src/com/doubao/chanlun/TrackActivity.java", encoding="utf-8").read()
ck('Track 有超跌事件行', 'sum4' in ta2 and 'dip_t2' in ta2)
tj = json.load(open("tools/track.json", encoding="utf-8"))
ck('track.json 有 dip_t2', tj.get("all", {}).get("dip_t2") is not None)
ck('track.json 有超跌明细', any((d.get("dip") or {}).get("n") for d in tj.get("days", [])))
print('\n%d PASS / %d FAIL' % (ok, fail))
raise SystemExit(1 if fail else 0)
