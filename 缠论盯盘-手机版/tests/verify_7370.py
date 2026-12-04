#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.37.0 校验：四态市场状态机 + 低波震荡观察视图 + 缺口战法四态开关"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(cond, msg):
    global ok, fail
    if cond:
        ok += 1
    else:
        fail += 1
        print('FAIL ' + msg)

def rd(n):
    return io.open(os.path.join(SRC, n), encoding='utf-8').read()

st = rd('StateTac.java')
data = rd('Data.java')
pick = rd('PickLocal.java')
gap = rd('GapTac.java')
mani = io.open(os.path.join(P, 'AndroidManifest.xml'), encoding='utf-8').read()
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()

# ---- StateTac 骨架 ----
A('class StateTac' in st, 'StateTac 类存在')
A('STATE-20261128' in st, 'StateTac 版本号')
A('UP = 0, DN = 1, LO = 2, HI = 3' in st, '四态常量顺序')
A('m20 > 300 && m60 > 500' in st, '主升判据 20日>3% 且 60日>5%')
A('m20 < -300 && m60 < -500' in st, '主跌判据 20日<-3% 且 60日<-5%')
A('vp > 50 ? HI : LO' in st, '震荡按波动分位切高低波')
A('c.length > 6 ? c[6] : 0' in st, 'MKTC 第7位取60日动量，缺失降级')
A('if (c == null' in st and 'return LO' in st, '数据缺失按最保守(震低)处理')
A('static boolean obs(int st) { return st == LO; }' in st, 'obs 只认震低')
A('static boolean exec(int st) { return st == UP || st == HI; }' in st, 'exec 只认主升/震高')
A('double[] GAP = {2.12, 0.33, -0.01, 0.31}' in st, '四态实测缺口数字与重跑一致')
A('banner(int st)' in st and '震荡·低波' in st, '横幅文案含四态')
A('buyPoint' not in st, 'StateTac 不含买点逻辑（只做状态）')

# ---- 观察视图话术 ----
A('obsNote(double failPx, double px)' in st, 'obsNote 只吃失效位与现价')
A('买点不成立，不确定' in st, '观察话术含「不确定」')
A('已跌破失效位' in st, '观察话术给客观位置')
A('几点' not in st and '买多少' not in st and '持几天' not in st, '观察话术无执行指令字样')

# ---- Data：60 日动量 ----
A('double m60 = n > 61 && c[n - 61] > 0 ? c[n - 1] / c[n - 61] - 1 : 0;' in data, 'mktWarm 算 60 日动量')
A('MKTC = new int[]{tr, vb, (int) Math.round(m20 * 10000), (int) Math.round(p * 100), bq, (int) Math.round(pq * 100), (int) Math.round(m60 * 10000)};' in data, 'MKTC 扩到 7 位')
A('static String PKST' in data and 'PKBANNER' in data, 'Data 存状态与横幅')
A('PKOBS = j.optInt("obs", 0);' in data, 'applyPick 读 obs')
A('if (!PKBANNER.isEmpty())' in data, '名单页拼横幅')

# ---- PickLocal 接入 ----
A('int st = StateTac.state(Data.MKTC);' in pick, '名单流程取状态')
A('boolean obsOnly = StateTac.obs(st);' in pick, '名单流程取只看不动')
A('boolean okq =' in pick and '!obsOnly' in pick and 'net >= ACT_ON && !hbad' in pick, '震低时不给可执行标记')
A('o.put("unc", 1);' in pick, '震低票打 unc 标记')
A('StateTac.obsNote(r.failPx, r.price)' in pick, '震低票用位置话术')
A('if (!obsOnly) PickTrack.addDay(' in pick, '震低不写台账')
A('out.put("banner", StateTac.banner(st));' in pick, '输出带横幅')
A('震荡·低波：只列观察' in pick, '结论行改写')

# ---- GapTac 四态开关 ----
A('GAP-20261128S4' in gap, '缺口战法版本升到四态')
A('{2.12, 0.33, -0.01, 0.31}' in gap, '双创四态净期望')
A('{1.36, 0.28, 0.05, 0.16}' in gap, '主板四态净期望')
A('public static final int[][] OPEN' in gap and len(re.findall(r'OPEN = \{', gap)) == 1, 'OPEN 表存在（取值由 7.37.1 日级口径定）')
A('DMEAN' in gap or 'S4D' in gap, '缺口战法已带日级口径')
A('return StateTac.state(Data.MKTC);' in gap, '缺口档位复用状态机')
A('if (mk < 0 || mk > 3) return false;' in gap, '四态边界')
A('{"主升", "主跌", "震荡·低波", "震荡·高波"}' in gap, '缺口档位名同步四态')

# ---- 版本 ----
A(re.search(r"--version-code (\d+)", bs) and int(re.search(r"--version-code (\d+)", bs).group(1)) >= 129, 'build.sh 版本 >= 129')

print('7.37.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
