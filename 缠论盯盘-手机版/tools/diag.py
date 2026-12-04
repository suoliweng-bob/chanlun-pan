# -*- coding: utf-8 -*-
"""诊断：T+4 最高胜簇（bias20<-8 且 vol20>3.5 且 rev1 6~100 且 vr 0.8~1.5）里到底装了什么票。"""
import glob, json, os, time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars")


def main():
    hits = []
    n_all = 0
    for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
        code = os.path.basename(fp)[:-5]
        try:
            bars = json.load(open(fp))
        except Exception:
            continue
        n = len(bars)
        if n < 60:
            continue
        d = [b[0] for b in bars]
        o = np.array([float(b[1]) for b in bars])
        c = np.array([float(b[4]) for b in bars])
        v = np.array([float(b[5]) for b in bars])
        chg = np.zeros(n)
        chg[1:] = np.where(c[:-1] > 0, (c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1) * 100, 0)
        bad = np.abs(chg) > 21
        start = 0
        for t in range(n):
            if bad[t]:
                start = t
                continue
            if t + 4 >= n or t - start < 20:
                continue
            cs = c[max(start, t - 19):t + 1]
            if len(cs) < 20:
                continue
            bias = (c[t] / cs.mean() - 1) * 100
            vol = float(np.std(chg[t - 19:t + 1]))
            vm = v[max(0, t - 5):t]
            vr = float(v[t] / (vm.mean() + 1e-9)) if len(vm) else 1.0
            if not (bias < -8 and vol > 3.5 and 6 <= chg[t] <= 100 and 0.8 <= vr <= 1.5):
                continue
            y4 = (c[t + 4] / o[t + 1] - 1) * 100
            gap = (o[t + 1] / c[t] - 1) * 100
            hits.append((y4, code, d[t], chg[t], bias, vol, vr, gap, c[t], c[t + 4]))
            n_all += 1
    hits.sort(reverse=True)
    print("命中 %d 个样本" % n_all)
    print("前 15 个（按 T+4 收益）:")
    for h in hits[:15]:
        print("  y4 %+7.1f%%  %s %s  chg %+5.1f  bias %+5.1f  vol %4.1f  vr %4.2f  跳空 %+5.1f  C %.2f→%.2f"
              % (h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7], h[8], h[9]))
    print("后 5 个（最差）:")
    for h in hits[-5:]:
        print("  y4 %+7.1f%%  %s %s" % (h[0], h[1], h[2]))
    ys = np.array([h[0] for h in hits])
    print("胜率 %.1f%%  均值 %+.2f%%  中位 %+.2f%%  偏度 %.2f  最大 %+.1f%%  最小 %+.1f%%"
          % ((ys > 0).mean() * 100, ys.mean(), np.median(ys), float(((ys - ys.mean()) ** 3).mean() / (ys.std() ** 3 + 1e-9)), ys.max(), ys.min()))
    # 收益是否集中在极少数样本
    s = np.sort(ys)[::-1]
    print("前 1%% 样本贡献了均值的 %.0f%%" % (s[:max(1, len(s) // 100)].sum() / ys.sum() * 100))
    print("去掉最高 1%% 后：胜率 %.1f%% 均值 %+.2f%%"
          % ((s[max(1, len(s) // 100):] > 0).mean() * 100, s[max(1, len(s) // 100):].mean()))


if __name__ == "__main__":
    t0 = time.time()
    main()
    print("耗时 %.0fs" % (time.time() - t0))
