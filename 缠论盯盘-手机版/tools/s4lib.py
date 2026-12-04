# -*- coding: utf-8 -*-
"""按日聚合的日级体检（全项目唯一实现）。

背景：同一天几百只票不是独立样本，笔级 t 值会虚高几百倍。正确做法是
先把同一天的所有票聚成「等权组合日收益」，一天一个观测，再算均值与 t。

对外只有三个函数：
  wilson(k, n)                 胜率的 Wilson 95% 下界（%）
  panel(mask, fut)             把 (股票×日) 信号矩阵压成按日的等权收益序列
  s4(mask, fut, yr=None)       一行给全：日数/日均/t/日胜率/Wilson/近250/单年主导

chan_buy.py 与 stab_1buy.py 都从这里取，禁止各自再写一份，否则口径会漂。
"""
import numpy as np


def wilson(k, n, z=1.96):
    """胜率 Wilson 95% 下界，返回百分数"""
    if n <= 0:
        return 0.0
    pp = float(k) / n
    den = 1 + z * z / n
    mid = pp + z * z / (2 * n)
    rad = z * np.sqrt(pp * (1 - pp) / n + z * z / (4 * n * n))
    return max(0.0, (mid - rad) / den * 100)


def panel(mask, fut):
    """(股票×日) 布尔矩阵 → (日索引 u, 每日等权均值 dp)；不足两日返回空"""
    ii, jj = np.nonzero(mask)
    if jj.size == 0:
        return np.array([], dtype=np.int64), np.array([])
    x = fut[ii, jj]
    ok = np.isfinite(x)
    ii, jj, x = ii[ok], jj[ok], x[ok]
    if jj.size < 2:
        return np.array([], dtype=np.int64), np.array([])
    u, inv = np.unique(jj, return_inverse=True)
    if u.size < 2:
        return np.array([], dtype=np.int64), np.array([])
    sums = np.bincount(inv, weights=x)
    cnts = np.bincount(inv)
    return u, sums / np.maximum(cnts, 1)


def panel_flat(dd, x):
    """扁平输入版本（日索引数组 + 收益数组）→ (u, dp, cnts)"""
    dd = np.asarray(dd)
    x = np.asarray(x, float)
    if dd.size == 0:
        return None, None, None
    u, inv = np.unique(dd, return_inverse=True)
    sums = np.bincount(inv, weights=x)
    cnts = np.bincount(inv)
    return u, sums / np.maximum(cnts, 1), cnts


def stats(u, dp, r250=250):
    """由 (u, dp) 算 nd/dmean/t/dwr/wl/r250；不足两日返回 None"""
    if u is None or dp is None or len(u) < 2:
        return None
    mu, t = mean_t(dp)
    nd = int(len(u))
    k = int((np.asarray(dp) > 0).sum())
    last = np.asarray(dp)[np.asarray(u) > np.asarray(u).max() - r250]
    return {'nd': nd, 'dmean': round(mu, 3), 't': round(float(t), 2),
            'dwr': round(k * 100.0 / nd, 1), 'wl': round(wilson(k, nd), 1),
            'r250': None if last.size < 20 else round(float(last.mean()), 3)}


def mean_t(dp):
    """日级均值与 t 值"""
    dp = np.asarray(dp, float)
    dp = dp[np.isfinite(dp)]
    if dp.size < 2:
        return None, None
    sd = float(dp.std(ddof=1))
    mu = float(dp.mean())
    return mu, (mu / (sd / np.sqrt(dp.size)) if sd > 0 else 0.0)


def s4(mask, fut, yr=None, years=(2024, 2025, 2026), r250=250):
    """一行给全；yr 为空则不算单年主导。返回 None 表示样本不足以做日级检验。"""
    u, dp = panel(mask, fut)
    out = stats(u, dp, r250)
    if out is None:
        return None
    out['dom'] = 0
    if yr is not None:
        ii, jj = np.nonzero(mask)
        x = fut[ii, jj]
        ok = np.isfinite(x)
        tot = float(x[ok].sum()) if ok.any() else 0.0
        sh = {}
        for y in years:
            m3 = mask & (yr == y)[None, :]
            if m3.sum() > 0 and tot != 0:
                sh[str(y)] = round(float(np.nansum(fut[m3])) / tot, 2)
        out['share'] = sh
        out['dom'] = 1 if (sh and max(sh.values()) >= 0.7) else 0
    return out
