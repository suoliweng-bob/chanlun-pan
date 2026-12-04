# -*- coding: utf-8 -*-
"""五项等权打分卡（CANSLIM / 多因子映射，9.10.28 起）。

为什么要有这个：
  原选股在「净期望>0」这一道之后，全靠一个复合排序键 net/ATR 决名次。
  后果是同格的票净期望完全相同（今天 8 只全 A|2、全 -0.06），排序只能靠 ATR
  和扣分决定，等于在同质票里随机挑；同时「赢面大」和「涨得多」被揉成一个数，
  看不出是胜率撑的还是赔率撑的。

  本模块把这两件事拆成五个独立维度，等权各 0~2 分：
    形态 = CANSLIM 的 N（新高/结构）
    量能 = CANSLIM 的 S（供需）
    强度 = 欧奈尔 RS（相对同池强度）
    位置 = 趋势模板（距支撑的空间）
    分桶 = 风格中性（量比档×涨幅档的超额与显著性）

  等权而非拟合权重：不依赖历史优化，不会过拟合，每一分都能向用户解释。
  它不保证收益，只保证逻辑自洽、可追溯。

档位与门槛（C 档给 1 分，但门槛更严）：
  A/B 档：总分 ≥6 可做
  C   档：总分 ≥7 可做（C 档 T+1 平均涨幅 2.09%，只有 A 档 4.10% 的一半，
                        给它分数但不给同等门槛，否则「涨得少」的票会挤掉「涨得多」的）
  另加硬性前提：强度必须 ≥1（alp ≥ 0），跑输同池的票不进可做。
"""

TIER = {'A': 2, 'B': 1, 'C': 1}
CUT = {'A': 6, 'B': 6, 'C': 7}
OBS = {'A': 4, 'B': 4, 'C': 5}


def tier_of(t1):
    """t1: 0=A / 1=B / 2=C"""
    try:
        t1 = int(t1)
    except Exception:
        return 'C'
    return 'A' if t1 == 0 else ('B' if t1 == 1 else 'C')


def score5(c):
    """返回 (parts, total, tier)。parts = [(名称, 分, 说明), ...] 共 5 项。

    c 需要字段：t1, vr, alp, price, zd, atr, balp, balp_sig
    缺字段一律给 0 分并写明「缺数据」，绝不当成满分放行。
    """
    t = tier_of(c.get('t1'))
    parts = []

    parts.append(('形态', TIER[t], '%s 档' % t))

    try:
        vr = float(c.get('vr') or 0)
    except Exception:
        vr = 0.0
    if 1.2 <= vr <= 3.0:
        v, vn = 2, '量比 %.2f 温和放量' % vr
    elif 0.8 <= vr < 1.2:
        v, vn = 1, '量比 %.2f 平量' % vr
    else:
        v, vn = 0, '量比 %.2f 缩量或巨量' % vr
    parts.append(('量能', v, vn))

    alp = c.get('alp')
    if alp is None:
        a, an = 0, '同池超额缺数据'
    else:
        alp = float(alp)
        if alp >= 0.5:
            a, an = 2, '同池超额 %+.2f%%' % alp
        elif alp >= 0:
            a, an = 1, '同池超额 %+.2f%%' % alp
        else:
            a, an = 0, '同池超额 %+.2f%% 跑输同池' % alp
    parts.append(('强度', a, an))

    try:
        price = float(c.get('price') or 0)
        zd = float(c.get('zd') or 0)
        atr = float(c.get('atr') or 0)
    except Exception:
        price = zd = atr = 0.0
    if atr > 0 and zd > 0 and price > 0:
        d = (price - zd) / atr
        if 0 <= d <= 2:
            p, pn = 2, '距 ZD %.1f ATR' % d
        elif 2 < d <= 4:
            p, pn = 1, '距 ZD %.1f ATR' % d
        else:
            p, pn = 0, '距 ZD %.1f ATR 空间不足' % d
    else:
        p, pn = 0, '位置缺数据'
    parts.append(('位置', p, pn))

    ba = c.get('balp')
    try:
        sg = int(c.get('balp_sig') or 0)
    except Exception:
        sg = 0
    if ba is None:
        b, bn = 0, '分桶缺数据'
    else:
        ba = float(ba)
        if ba > 0 and sg >= 1:
            b, bn = 2, '分桶 %+.2f%% 显著' % ba
        elif ba > 0:
            b, bn = 1, '分桶 %+.2f%%' % ba
        else:
            b, bn = 0, '分桶 %+.2f%%' % ba
    parts.append(('分桶', b, bn))

    return parts, sum(x[1] for x in parts), t


K_SHRINK = 1000   # 收缩强度：相当于 1000 笔虚拟样本，样本越少向档均值拉得越多


def shrink(e, n, prior, k=K_SHRINK):
    """期望收缩（James-Stein 式）：
        e_hat = (n*e + k*prior) / (n + k)
    为什么：格期望是 250 日点估计，n≈8000 时 SE≈0.05pp，-0.06 与 0.00 统计上分不开。
    用原始点估计做判定，等于让噪声决定名单。收缩后小样本格被拉回档均值，大样本格基本保留原值。
    """
    try:
        e = float(e); n = float(n); prior = float(prior)
    except Exception:
        return None
    if n <= 0:
        return prior
    return (n * e + k * prior) / (n + k)


def grade_of(c, parts=None, total=None, tier=None, e=None, n=None, prior=None):
    """分流：可做 / 相对最优 / 观察 / 剔除。返回 (grade, why)。

    e / n：该格的（T+1 净期望, 样本量）；prior：同结构档的加权平均期望。
    给了 e 与 prior 才做收缩分级；没给就退回「分数达标即可做」的旧语义。
    """
    if parts is None or total is None or tier is None:
        parts, total, tier = score5(c)
    alp = c.get('alp')
    try:
        strong = alp is not None and float(alp) >= 0
    except Exception:
        strong = False

    if total >= CUT[tier] and strong:
        if e is not None and prior is not None:
            es = shrink(e, n, prior)
            if es is not None:
                c['eshrink'] = round(es, 3)
                if es > 0:
                    return '可做', '收缩后期望 %+.2f%%（原值 %+.2f%%，n=%s）' % (es, float(e), n)
                return '相对最优', ('收缩后期望 %+.2f%%（原值 %+.2f%%，n=%s）：结构达标，'
                                  '但绝对期望为负，只代表当日相对最好') % (es, float(e), n)
        return '相对最优', '期望缺数据，仅按结构打分'

    if total >= OBS[tier]:
        if not strong and total >= CUT[tier]:
            return '观察', '跑输同池（alp<0），不进可做'
        lacks = [p[0] for p in parts if p[1] == 0]
        return '观察', ('缺 ' + '、'.join(lacks) if lacks else '分数不足')
    lacks = [p[0] for p in parts if p[1] == 0]
    return '剔除', ('缺 ' + '、'.join(lacks) if lacks else '分数 %d 不足' % total)


def brief(parts):
    """一行摘要，写进 why_no / 页面。"""
    return ' '.join('%s%d' % (p[0][:1], p[1]) for p in parts) + ' = %d' % sum(x[1] for x in parts)
