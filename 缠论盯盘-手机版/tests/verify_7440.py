#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.44.0 校验：日级体检收敛成唯一实现（s4lib），缺口停用当天显式说明不扫描"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
T = os.path.join(P, 'tools')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(p): return io.open(p, encoding='utf-8').read()

gl = rd(os.path.join(S, 'GapLocal.java'))
bs = rd(os.path.join(P, 'build.sh'))
cb = rd(os.path.join(T, 'chan_buy.py'))
sb = rd(os.path.join(T, 'stab_1buy.py'))
lib = rd(os.path.join(T, 's4lib.py'))

# 1) 公共库存在且是唯一实现
A('def wilson(' in lib and 'def panel(' in lib and 'def s4(' in lib, 's4lib 三个公共函数齐备')
A('def mean_t(' in lib, 's4lib 提供 mean_t')
A('import s4lib as S4' in cb, 'chan_buy 用公共库')
A('import s4lib as S4' in sb, 'stab_1buy 用公共库')
A('return S4.s4(mask, R[1][\'close\'], YR)' in cb, 'chan_buy 的 s4 转发给库')
A('S4.panel(mask, F1)' in sb, 'stab_1buy 的按日聚合转发给库')
# 旧实现不得残留
A('np.unique(jj, return_inverse=True)' not in cb, 'chan_buy 不再自带按日聚合')
A('np.unique(jj, return_inverse=True)' not in sb, 'stab_1buy 不再自带按日聚合')
A(cb.count('def s4(') == 1 and sb.count('def s4(') == 0, 's4 只有一份入口')

# 2) 库本身算得对（桩数据手算）
sys.path.insert(0, T)
import numpy as np
import s4lib as S4
mask = np.array([[True, True, True, True],
                 [True, True, True, True]])
fut = np.array([[1.0, -1.0, 2.0, 2.0],
                [3.0, 1.0, 2.0, -2.0]], dtype=np.float32)
u, dp = S4.panel(mask, fut)
A(list(u) == [0, 1, 2, 3], 'panel 按日聚合日历正确')
A(abs(dp[0] - 2.0) < 1e-6 and abs(dp[1] - 0.0) < 1e-6, '首日等权 (1+3)/2=2、次日 (-1+1)/2=0')
A(abs(dp[2] - 2.0) < 1e-6 and abs(dp[3] - 0.0) < 1e-6, '第三日 2、第四日 (-2+2)/2=0')
r = S4.s4(mask, fut)
A(r['nd'] == 4, 's4 日数 4')
A(abs(r['dmean'] - 1.0) < 1e-6, 's4 日均 1.0')
A(r['dwr'] == 50.0, '日胜率 2/4=50%')
sd = float(np.std([2.0, 0.0, 2.0, 0.0], ddof=1))
A(abs(r['t'] - round(1.0 / (sd / 2), 2)) < 0.02, 't 值 = 均值/(样本标准差/√n)')
# 全 NaN 列不影响
m2 = np.array([[True, False], [True, False]])
f2 = np.array([[1.0, np.nan], [2.0, np.nan]], dtype=np.float32)
A(S4.s4(m2, f2) is None, '只有一天样本 → 返回 None（不做日级检验）')
# wilson 边界
A(S4.wilson(0, 10) == 0.0, '全负时 Wilson 下界 0')
A(0 < S4.wilson(10, 10) < 100, '全胜时 Wilson 下界介于 0~100')

# 3) 缺口停用当天显式说明
A('今日已按停用线停：不扫描、不出票' in gl, '停用当天写明不扫描不出票')
A('清单为空不是没票，是主动停' in gl, '写明空清单不是没票')
A('if (stopped(c)) {' in gl, 'scan 拦停仍在')

# 4) 版本号
m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 137, 'versionCode >= 137')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 44, 0), 'versionName >= 7.44.0')
print('7.44.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
