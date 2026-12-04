import json, re

# 日线（同花顺 hs_301013 全量 140 根，截至 11-18）
txt = open("_lhx_ths.js", encoding="utf-8").read()
raw = re.search(r'"data":"([^"]+)"', txt).group(1).split(";")
rows = []
for r in raw:
    p = r.split(",")
    if len(p) < 8:
        continue
    rows.append({"d": p[0], "o": float(p[1]), "h": float(p[2]), "l": float(p[3]), "c": float(p[4]),
                 "amt": float(p[6]) / 1e8, "to": float(p[7])})
d = rows
# 补今日
d.append({"d": "20261119", "o": 23.76, "h": 25.75, "l": 23.60, "c": 23.97, "amt": 9.74, "to": 21.08})

cl = [x["c"] for x in d]
def ma(n): return sum(cl[-n:]) / n
ma5, ma10, ma20 = ma(5), ma(10), ma(20)
ma60 = sum(cl[-60:]) / 60
hi20 = max(x["h"] for x in d[-20:]); lo20 = min(x["l"] for x in d[-20:])
pos20 = (cl[-1] - lo20) / (hi20 - lo20) * 100
hi60 = max(x["h"] for x in d[-60:]); lo60 = min(x["l"] for x in d[-60:])
pos60 = (cl[-1] - lo60) / (hi60 - lo60) * 100

last12 = d[-12:]
chg = []
for i, x in enumerate(last12):
    idx = len(d) - 12 + i
    chg.append((x["c"] / d[idx - 1]["c"] - 1) * 100)

# SVG 折线（收盘）
W, H, PADL, PADR, PADT, PADB = 335, 132, 6, 6, 10, 16
lo, hi = min(x["l"] for x in last12), max(x["h"] for x in last12)
rng = hi - lo
def X(i): return PADL + i * (W - PADL - PADR) / (len(last12) - 1)
def Y(p): return PADT + (hi - p) / rng * (H - PADT - PADB)
pts = " ".join(f"{X(i):.1f},{Y(x['c']):.1f}" for i, x in enumerate(last12))
# 成交量条
vmax = max(x["amt"] for x in last12)
bars = []
bw = (W - PADL - PADR) / len(last12) * 0.62
for i, x in enumerate(last12):
    h = (x["amt"] / vmax) * 34
    bars.append(f'<rect x="{X(i)-bw/2:.1f}" y="{H-6-h:.1f}" width="{bw:.1f}" height="{h:.1f}" fill="{"#c0392b" if chg[i]>=0 else "#1f6f8b"}" opacity=".45"/>')
labels = "".join(f'<text x="{X(i):.1f}" y="{H-1}" font-size="8" fill="#888" text-anchor="middle">{last12[i]["d"][4:6]}/{last12[i]["d"][6:]}</text>' for i in range(0, len(last12), 2))

tbl_rows = "".join(
    f"<tr><td>{x['d'][4:6]}-{x['d'][6:]}</td><td>{x['o']:.2f}</td><td>{x['h']:.2f}</td><td>{x['l']:.2f}</td><td>{x['c']:.2f}</td>"
    f"<td class='{'up' if chg[i]>=0 else 'dn'}'>{chg[i]:+.2f}%</td><td>{x['amt']:.2f}</td><td>{x['to']:.1f}%</td></tr>"
    for i, x in enumerate(last12))

html = f"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>利和兴 301013 走势技术分析 · 2026-11-19</title>
<style>
*{{box-sizing:border-box}}
body{{margin:0;padding:14px 12px 28px;font:14px/1.65 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;color:#1b1b1b;background:#f5f4f0;max-width:520px;margin:0 auto}}
h1{{font-size:19px;line-height:1.35;margin:0 0 4px}}
h2{{font-size:15px;margin:22px 0 8px;padding-left:8px;border-left:3px solid #b23a2e}}
.sub{{font-size:12px;color:#777;margin-bottom:12px}}
.card{{background:#fff;border:1px solid #e3e0d8;border-radius:10px;padding:12px;margin:10px 0}}
.hero{{background:#fff;border:1px solid #e3e0d8;border-radius:10px;padding:13px 14px;margin-bottom:6px}}
.verdict{{font-size:16px;font-weight:700;color:#b23a2e;line-height:1.45;margin-bottom:8px}}
.grid{{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;margin-top:6px}}
.k{{background:#f7f6f2;border-radius:7px;padding:7px 8px}}
.k b{{display:block;font-size:15px;font-variant-numeric:tabular-nums}}
.k span{{font-size:11px;color:#777;line-height:1.3}}
table{{width:100%;border-collapse:collapse;table-layout:fixed;font-variant-numeric:tabular-nums}}
th,td{{padding:5px 2px;text-align:right;font-size:11.5px;border-bottom:1px solid #eee}}
th{{color:#777;font-weight:500;background:#faf9f5}}
td:first-child,th:first-child{{text-align:left;width:15%}}
.up{{color:#c0392b}} .dn{{color:#1f6f8b}}
p{{margin:6px 0}}
.small{{font-size:12px;color:#666}}
.tag{{display:inline-block;font-size:11px;padding:1px 6px;border-radius:4px;background:#f0ede5;color:#666;margin-right:4px}}
.lv{{display:flex;justify-content:space-between;padding:5px 0;border-bottom:1px dashed #eee;font-variant-numeric:tabular-nums}}
.foot{{font-size:11px;color:#999;margin-top:18px;line-height:1.6}}
</style></head><body>
<h1>利和兴 301013 · 这几天走势拆解</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 23.97 元</div>

<div class="hero">
<div class="verdict">反弹两天，两次撞在同一道墙上，今天冲高回落——这是反弹中继失败的样子，不是突破。</div>
<div class="grid">
<div class="k"><b>23.97</b><span>收盘 −0.70%</span></div>
<div class="k"><b>9.74亿</b><span>成交额 · 1.52倍</span></div>
<div class="k"><b>21.08%</b><span>换手（昨14.12%）</span></div>
<div class="k"><b>24.42</b><span>VWAP，收盘低1.85%</span></div>
<div class="k"><b>25.20</b><span>MA20，仍在压制</span></div>
<div class="k"><b>{pos60:.0f}%</b><span>60日区间位置</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>11-11 冲到 26.85、11-12 摸 27.49 后收 25.92（长上影），是这波的顶。随后三个交易日连跌到 11-16 的 22.49，单日 −8.10%，把 10 月的涨幅吐掉大半。</p>
<p>11-17 最低 21.93 收 23.42（+3.22%，长下影），11-18 再涨 3.07% 收 24.14，盘中最高 25.86。这两天看似修复，但今天 11-19 开盘 23.76、7 分钟内冲到 25.75，随后一路回落到 23.97，几乎把日内涨幅全退回去。</p>
<p>把三天的点连起来：21.93 反弹 → 25.86 受阻 → 25.75 再受阻 → 收 23.97。两个高点几乎重合，中间夹着一天 6.49 亿的放量，形态上就是<b>双顶未破、反弹夭折</b>。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(ma20):.1f}" x2="{W}" y2="{Y(ma20):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(ma20)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">MA20 {ma20:.2f}</text>
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。柱为红色表示当日收涨。价格已三次贴着 MA20 下沿走，红柱放大但价格没跟上，量价背离。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">注意 11-18 与 11-19 连续两天放量（6.49→9.74 亿），换手 14.1%→21.1%，但价格 24.14→23.97 反而回落，<b>放量滞涨</b>，是筹码在高位换手而不是被拿走。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时最关键）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>3.42亿 · 占34.6%</b></div>
<p class="small">开盘 23.76，09:33 就摸到 25.69，7 分钟拉了 8%；随后 09:40 回到 24.39。首 30 分钟成交额相当于昨日全天的 51.5%，属于典型的“高开冲高—快速回落”，拉高的量给了出货。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>3.14亿 · 占31.8%</b></div>
<p class="small">在 23.70–24.78 之间来回，均价线开始走平，价格贴着 24.4 上下磨。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>2.32亿 · 占23.5%</b></div>
<p class="small">13:00 24.37 → 14:00 23.96，重心下移，跌破 VWAP 后再没回去。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.90亿 · 占9.1%</b></div>
<p class="small">尾盘缩量、价格 23.76–24.05 横着走，收盘 23.97，低于全天均价 24.42 达 1.85%。尾盘没有承接，这是弱势收盘的定义。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>23.97</td><td>—</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>刚站上，支撑很薄</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>压制</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>主要压制，反弹两次止步于此上方</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>远在上方，空头排列未改</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>偏下沿</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>大级别仍在底部区</td></tr>
</tbody></table>
<p class="small">均线是完整空头排列（MA5&lt;MA10&lt;MA20&lt;MA60），价格只在 MA5 上方站住一天。20 日跌 12.87%，同期创业板指跌 11.00%，略弱于指数；5 日个股 −7.52% 对指数 −8.61%，10 日个股 −5.56% 对指数 −10.65%，<b>说明这波反弹里它是有独立资金的中等强度票，不是跟风票</b>。这一点是唯一偏正面的证据。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>大级别：46.99 以来的下跌段没有出现明显背驰，趋势未反转，当前只是次级别反弹。</p>
<p>小级别：11-17 的 21.93 出现底分型，向上笔走到 11-18 的 25.86；今天 25.75 未过前高，若明日不能放量收上 25.86，这一笔就构成<b>顶分型</b>，反弹结束。</p>
<p>中枢区间按最近三段重叠取 <b>21.93–26.85</b>。现在价格在中枢中轴下方，方向未定；向上离开需要放量过 25.86 并站稳，向下离开的确认位是 21.93。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（双顶）</span><b>25.75–25.86</b></div>
<div class="lv"><span>压力二（前高）</span><b>26.85</b></div>
<div class="lv"><span>压力三（MA20）</span><b>25.20</b></div>
<div class="lv"><span>支撑一（今日低）</span><b>23.60</b></div>
<div class="lv"><span>支撑二（跳空缺口下沿）</span><b>23.42</b></div>
<div class="lv"><span>支撑三（11-18 低点）</span><b>23.08</b></div>
<div class="lv"><span>失效位（反弹起点）</span><b>21.93</b></div>
<p class="small">缺口：11-18 开 23.80 高于 11-17 收 23.42，留了 0.38 元的向上缺口，今天最低 23.60 只探到缺口上沿，<b>缺口未补</b>。A 股这种小缺口多数要回补，回补即回到 23.42。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明日放量（开盘 30 分钟额 ≥ 3.4 亿）站上 25.86 并收在其上 → 反弹升级，目标看 26.85，再看 MA60 {ma60:.2f}（很远，不作为短期目标）。这种情况才谈得上“突破”。</p>
<p><span class="tag">基准</span>在 23.42–25.20 之间震荡 2–4 天，量能缩到 5 亿以下 → 属于反弹后的横盘消化，观察不参与，等它自己选方向。</p>
<p><span class="tag">偏弱</span>跌破 23.60 且收盘在 23.42 下方，缺口回补 → 反弹结束，下一档看 23.08，再破就是 21.93，那里是这波反弹的生死线。</p>
<p class="small">按现有证据（放量滞涨、收盘低于均价 1.85%、双顶未破、均线空头），概率上偏“基准转偏弱”，偏强的成立条件最苛刻。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">用了四种口径：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时结构（四段成交额占比 + VWAP 偏离 + 冲高时点）；③均线与区间位；④简化缠论（笔、分型、中枢）。相对强度用创业板指做基准。</p>
<p class="small">缺口：个股主力资金净额、所属板块（人形机器人/半导体/昇腾/液冷）当日涨幅，本次数据源在东财接口上取数失败，标为<b>暂无</b>，不做推测。要看这两项，明天 15:10 那档复盘会补。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。短线波动大，上述价位只是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（实时，11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("利和兴走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("written", len(html))
print(f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} pos20 {pos20:.0f}% pos60 {pos60:.0f}%")
