#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""线段（segment）：把笔序列合并成段。缠论特征序列法。

为什么要这一层：
  工程里只有「笔」。笔是价格的锯齿，噪声大；缠论的级别是「笔→线段→中枢→走势」递归出来的。
  没有线段，就只能拿日线/30分/60分三张图冒充「级别」，而它们只是采样频率不同，不是级别关系。
  这一层补上之后，「段中枢」才有意义，也才谈得上本级别 / 次级别。

口径（与 P0-2 方案一致）：
  1. 输入是笔序列 [(idx, type, price)]，type 1=顶 0=底，顶底交替。
  2. 向上段的特征序列 = 段内所有向下笔，元素记为 (高=前一笔顶, 低=本笔底)；
     向下段反之，元素记为 (高=本笔顶, 低=前一笔底)。
  3. 特征序列做包含处理（按特征序列自身方向取高高 / 低低）。
  4. 向上段出现「顶分型」→ 段在分型第二元素对应的高点结束；向下段出现「底分型」同理。
  5. 缺口：分型第一、二元素之间有缺口（向上段 e2.low > e1.high）时，不能单凭该分型结束段，
     要继续等价格跌破 e2.low（向上段）才确认，避免一笔急拉就把段切断。
  6. 一段至少 3 笔。

输出：[(start_bi, end_bi, direction, start_px, end_px)]，端点必落在笔端点上。
"""
import numpy as np


def _ok(bi, s, k, up):
    """段的终点必须与方向一致：向上段的终点价要高于起点价（向下段反之）。

    不加这条会切出「向上段 23.89→21.74」这种自我矛盾的段——起点比终点高，
    页面写「向上」、价格却跌了 9%。宁可这一段不成段（并进上一段或退回尾部），也不留矛盾。
    """
    if k - s < 3:
        return False
    return (bi[k][2] - bi[s][2]) * (1 if up else -1) > 0


def _seg_end(bi, s, up):
    """段结束判定：上升结构被破坏才算结束。

    up=True（向上段）：段终点必须是段内最高顶。出现「顶比前顶低」且紧接着「底比前底低」，
    上升结构就算破了，段结束在那个更高的前顶。向下段对称。
    这比严格的「特征序列 + 包含处理 + 缺口」宽松一档：后者在合并元素时会把早期的高点吞掉，
    实测把「一路下跌」判断成「向上段结束于更低的顶」。宁可少切一段，也不切出方向矛盾的段。
    """
    n = len(bi)
    last_top = None      # (price, k)
    last_bot = None
    pend = None          # 候选终点：前一个更高的顶（向上段）
    for k in range(s + 1, n):
        _idx, typ, px = bi[k]
        if up:
            if typ == 1:
                if last_top is not None and px < last_top[0]:
                    pend = last_top
                elif pend is not None and px > pend[0]:
                    pend = None
                last_top = (px, k)
            else:
                if pend is not None and last_bot is not None:
                    if px < last_bot[0]:
                        if _ok(bi, s, pend[1], True):
                            return pend[1]
                        pend = None
                        continue
                    pend = None
                last_bot = (px, k)
        else:
            if typ == 0:
                if last_bot is not None and px > last_bot[0]:
                    pend = last_bot
                elif pend is not None and px < pend[0]:
                    pend = None
                last_bot = (px, k)
            else:
                if pend is not None and last_top is not None:
                    if px > last_top[0]:
                        if _ok(bi, s, pend[1], False):
                            return pend[1]
                        pend = None
                        continue
                    pend = None
                last_top = (px, k)
    return None


def clean(bi):
    """清理笔序列：同一根 K 上出现多个端点时，只保留与前后能交替的那一个。

    实测 6% 阈值笔会在「同日振幅够大」时把同一根 K 记成「顶→底→顶」，
    直接进段算法会出现端点重复、方向错乱。这里不修笔本身（那是另一件事），
    只保证进段算法的序列满足「K 线下标严格递增 + 顶底交替」。
    规则：同 K 线的一组点里，按前一点推出的期望类型挑极值（前面是顶就挑最低的底，
    前面是底就挑最高的顶），挑不出来就整组丢弃。
    """
    out = []
    i = 0
    n = len(bi)
    while i < n:
        j = i
        while j + 1 < n and bi[j + 1][0] == bi[i][0]:
            j += 1
        grp = bi[i:j + 1]
        if not out:
            grp2 = grp
            want = grp2[0][1]
            pick = max((x for x in grp2 if x[1] == want), key=lambda x: x[2]) if want == 1 \
                else min((x for x in grp2 if x[1] == want), key=lambda x: x[2])
            out.append(pick)
        else:
            want = 0 if out[-1][1] == 1 else 1
            cand = [x for x in grp if x[1] == want]
            if cand:
                pick = min(cand, key=lambda x: x[2]) if want == 0 else max(cand, key=lambda x: x[2])
                if pick[0] > out[-1][0]:
                    out.append(pick)
        i = j + 1
    return out


def seg(bi):
    """笔序列 → 段序列。"""
    bi = clean(bi)
    n = len(bi)
    if n < 4:
        return []
    segs = []
    s = 0
    # 初始方向：看第三笔相对第一笔是否创新高。不能按「首笔是顶就走向下」——
    # 000001 首笔 16.24 之后回调到 14.94、随即创新高 19.92，那是向上段的延续，不是向下段。
    direction = 1 if bi[2][2] > bi[0][2] else -1
    # 首段方向可能判反（三段判方向只看 bi[0]→bi[2]，遇到头肩顶/双底就错）。
    # 正向切不出段时反向再试一次，仍切不出就整条尾部按价格定方向。
    if _seg_end(bi, 0, direction > 0) is None:
        direction = -direction
    guard = 0
    while s + 3 < n and guard < n * 4:
        guard += 1
        end_bi = _seg_end(bi, s, direction > 0)
        if end_bi is None or end_bi - s < 3:   # 不成段 / 不足 3 笔
            break
        segs.append((s, end_bi, direction, bi[s][2], bi[end_bi][2]))
        s = end_bi
        direction = -direction
    # 收尾：剩余笔不成段，不能一律「新开一段」——那样会造出方向跟价格矛盾的段
    # （601006 实测：段10 向下 6.87→5.86 结束后又跌到 4.94，却新开了一个「向上段 5.86→4.94」，
    #  页面就会显示「段 向上 第11段」，而实际价格跌 15%）。
    # 正确做法：剩余笔走向与上一段同向 → 就是上一段没走完，延长上一段终点；
    # 反向 → 才新开一段，方向取反向（与上一段自然交替）。
    if s < n - 1:
        tail = bi[n - 1][2]
        if segs:
            a, _b, d, p0, p1 = segs[-1]
            if (tail - p1) * d >= 0:
                segs[-1] = (a, n - 1, d, p0, tail)
            else:
                segs.append((s, n - 1, -d, bi[s][2], tail))
        else:
            segs.append((s, n - 1, direction, bi[s][2], tail))
    return segs


def check(bi, segs):
    """结构自检：端点合法、方向交替、首尾相接。返回问题列表（空=通过）。"""
    errs = []
    if not segs:
        return errs
    n = len(bi)
    prev_end = None
    prev_dir = None
    for i, (a, b, d, p0, p1) in enumerate(segs):
        if not (0 <= a < n):
            errs.append("段%d 起点 %d 越界" % (i, a))
        if not (0 <= b < n):
            errs.append("段%d 终点 %d 越界" % (i, b))
        if b <= a:
            errs.append("段%d 终点不大于起点" % i)
        if prev_dir is not None and d == prev_dir:
            errs.append("段%d 方向与上一段相同" % i)
        if (p1 - p0) * d <= 0:
            errs.append("段%d 方向与价格不一致（%s %.2f→%.2f）" % (i, "上" if d > 0 else "下", p0, p1))
        if prev_end is not None and a != prev_end:
            errs.append("段%d 起点 %d 未接上一段终点 %d" % (i, a, prev_end))
        prev_end, prev_dir = b, d
    if segs[0][0] != 0:
        errs.append("首段未从笔 0 开始")
    if segs[-1][1] != len(bi) - 1:
        errs.append("末段未覆盖到最后一笔")
    return errs


__all__ = ["seg", "check"]
