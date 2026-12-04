# -*- coding: utf-8 -*-
"""8.27.0 市况漂移表：drift[h] = 近20日全样本均值 − 近250日全样本均值（单位 0.01%）

全样本 = 同一持有期窗口 h 下所有结构档、所有加分档的事件（行情基线）。
用途：只给 T+4 与隔夜档做水平校准（×0.5），b1/b2 不校准。
输出：写入 winrate.json 的 ints.DRIFT = [h0, h1, h3]
"""
import json, io, os, shutil
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
SAMP = os.path.join(HERE, 'nfq_samples.npz')
WR = os.path.join(HERE, 'winrate.json')
HOLD = {1: 0, 2: 1, 3: 3, 4: 0}


def main():
    z = np.load(SAMP)
    b, f, d = z['b'], z['f'].astype(np.float64), z['d']
    u = np.unique(d)
    D = len(u)
    idx = np.searchsorted(u, d)
    out = []
    for h in (0, 1, 3):
        m = np.isin(b, [k for k, v in HOLD.items() if v == h])
        s = np.bincount(idx[m], weights=f[m, h], minlength=D)
        c = np.bincount(idx[m], minlength=D).astype(float)
        # 第 k 天只用到 k-h-1 及以前（收益已走完）
        lag = h + 1
        s2 = np.zeros(D); c2 = np.zeros(D)
        if lag < D:
            s2[lag:] = s[:-lag]; c2[lag:] = c[:-lag]
        cs = np.cumsum(s2); cc = np.cumsum(c2)

        def win(W):
            a = cs.copy(); n = cc.copy()
            a[W:] = cs[W:] - cs[:-W]
            n[W:] = cc[W:] - cc[:-W]
            return a, n

        s20, n20 = win(20)
        s250, n250 = win(250)
        d20 = s20[-1] / n20[-1] * 100 if n20[-1] > 0 else 0.0   # % → 0.01%
        d250 = s250[-1] / n250[-1] * 100 if n250[-1] > 0 else 0.0
        drift = d20 - d250
        out.append(int(round(drift)))
        print('h=%d  近20日均 %+.4f%%  近250日均 %+.4f%%  漂移 %+.4f%% → %d（0.01%%）  n20=%d n250=%d'
              % (h, d20 / 100, d250 / 100, drift / 100, out[-1], int(n20[-1]), int(n250[-1])))

    w = json.load(io.open(WR, encoding='utf-8-sig'))
    w.setdefault('ints', {})['DRIFT'] = out
    w['ints']['DRIFT_DATE'] = int(u[-1])
    shutil.copyfile(WR, WR + '.bak-drift')
    io.open(WR, 'w', encoding='utf-8').write(json.dumps(w, ensure_ascii=False, indent=1))
    print('写入 winrate.json ints.DRIFT =', out, ' 日期', int(u[-1]))


if __name__ == '__main__':
    main()
