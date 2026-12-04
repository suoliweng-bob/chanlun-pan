# -*- coding: utf-8 -*-
"""8.0.3：同产业线限仓（默认每条线最多 2 只）+ 名单补 bname（行业名）"""
import io

P = 'pick.py'
s = io.open(P, encoding='utf-8').read()

def rep(old, new):
    global s
    assert s.count(old) == 1, 'MISS: %r' % old[:70]
    s = s.replace(old, new, 1)

# 1) 参数
rep("""a.add_argument("--min-amt", type=float, default=0.5, help="20日均成交额下限（亿元）")""",
    """a.add_argument("--min-amt", type=float, default=0.5, help="20日均成交额下限（亿元）")
a.add_argument("--max-line", type=int, default=2, help="同产业线（东财行业名）最多几只，超出降级观察")""")

# 2) 名单补行业名，供限仓与界面用
rep("""    c["ind"] = round(other, 2)""",
    """    c["ind"] = round(other, 2)
    c["bname"] = k if k else "未分类\"""")

# 3) 限仓：同线超额降级观察（不改任何门槛与排序，只截条数）
rep("""FILL, CAP = [], {}
for c in NEAR:
    k = c["tac_name"]
    if CAP.get(k, 0) >= 6:
        continue
    CAP[k] = CAP.get(k, 0) + 1
    FILL.append(c)
    if len(FILL) >= a.top:
        break""",
    """FILL, CAP = [], {}
BCAP = {}
LINE_SKIP = 0
for c in NEAR:
    k = c["tac_name"]
    if CAP.get(k, 0) >= 6:
        continue
    bk = c.get("bname") or "未分类"
    if bk != "未分类" and BCAP.get(bk, 0) >= a.max_line:
        # v8.0.3：同一条产业线重复下注 = 一个仓位下 N 次，超额降级观察（不改门槛，只截条数）
        c["why"] = "同产业线「%s」已有 %d 只，限仓降级观察" % (bk, a.max_line)
        c["cap"] = 1
        LINE_SKIP += 1
        continue
    CAP[k] = CAP.get(k, 0) + 1
    BCAP[bk] = BCAP.get(bk, 0) + 1
    FILL.append(c)
    if len(FILL) >= a.top:
        break""")

# 4) 落盘带上限仓计数与每条线的分布
rep("""           n_skip_bad=len(BAD), n_watch=len(WATCH), skip_stat=SKIPSTAT)""",
    """           n_skip_bad=len(BAD), n_watch=len(WATCH), skip_stat=SKIPSTAT,
           max_line=a.max_line, n_line_skip=LINE_SKIP,
           lines={k: v for k, v in BCAP.items()})""")

io.open(P, 'w', encoding='utf-8').write(s)
print('pick.py patched')
