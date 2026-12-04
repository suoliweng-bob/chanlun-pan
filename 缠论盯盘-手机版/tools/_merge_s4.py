# -*- coding: utf-8 -*-
"""把 chan_buy.py 里的 _wilson/s4 换成 s4lib 的公共实现，保持返回字段一致。"""
import io

p = "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools/chan_buy.py"
s = io.open(p, encoding="utf-8").read()
i = s.index("def _wilson")
j = s.index("def stat(mask):")
new = '''import s4lib as S4


def _wilson(k, n, z=1.96):
    """胜率 Wilson 下界（实现在 s4lib，此处仅保留旧调用名）"""
    return S4.wilson(k, n, z)


def s4(mask):
    """按日聚合成等权组合：一天一个观测（实现在 s4lib，禁止另写一份）"""
    return S4.s4(mask, R[1]['close'], YR)


'''
s2 = s[:i] + new + s[j:]
io.open(p, "w", encoding="utf-8").write(s2)
print("chan_buy.py 已改，长度", len(s), "->", len(s2))
