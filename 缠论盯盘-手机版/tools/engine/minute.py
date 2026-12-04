# -*- coding: utf-8 -*-
"""分钟级引擎（留位）。

手机端现在有分钟数据、也有阈值切笔（Data.zigzag(h, l, th)），但没有严格笔、没有分钟中枢，
所以详情页只能画「30 分三买」这种阈值结构，说不了「这一笔成没成、中枢在哪个区间」。

要补的是三样，按依赖顺序：
  1. bi_points(bars, need)       分钟严格笔（与日线严格笔同一套规则，只是频率不同）
  2. zhongshu(points, span)      分钟中枢（取最后 span 个端点的重叠区间）
  3. third_buy(points, zs, bars) 三买：离开中枢后回抽不破 ZG

数据缺口：日线 npy 缓存里没有分钟序列，分钟要走腾讯分时/东财分钟接口另抓并缓存到
  _min_<code>.npz（字段：t, o, h, l, c, v），抓一次留一天，盘中增量补齐。

在缺口填上之前，这里的函数一律抛 NotImplementedError，调用方必须显式 catch，
避免"以为算过了其实是空"。
"""


def bi_points(bars, need=4):
    """分钟严格笔。bars: N×6 ndarray（t,o,h,l,c,v），输出端点索引数组。"""
    raise NotImplementedError("分钟严格笔未实现：缺分钟数据缓存 _min_<code>.npz")


def zhongshu(points, span=4):
    """分钟中枢：最后 span 个端点的重叠区间，返回 (ZD, ZG) 或 None。"""
    raise NotImplementedError("分钟中枢未实现：依赖 bi_points")


def third_buy(points, zs, bars):
    """三买：离开中枢后第一次回抽的低点不跌破 ZG。"""
    raise NotImplementedError("分钟三买未实现：依赖 zhongshu")


def ready():
    """调用方是否可以用分钟引擎。"""
    return False
