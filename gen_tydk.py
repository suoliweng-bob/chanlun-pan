import re

txt = open("_tydk.js", encoding="utf-8").read()
raw = re.search(r'"data":"([^"]+)"', txt).group(1).split(";")
d = []
for r in raw:
    p = r.split(",")
    if len(p) < 8:
        continue
    d.append({"d": p[0], "o": float(p[1]), "h": float(p[2]), "l": float(p[3]), "c": float(p[4]),
              "amt": float(p[6]) / 1e8, "to": float(p[7])})

cl = [x["c"] for x in d]
def ma(n): return sum(cl[-n:]) / n
ma5, ma10, ma20, ma60 = ma(5), ma(10), ma(20), ma(60)
hi20 = max(x["h"] for x in d[-20:]); lo20 = min(x["l"] for x in d[-20:])
hi60 = max(x["h"] for x in d[-60:]); lo60 = min(x["l"] for x in d[-60:])
pos20 = (cl[-1] - lo20) / (hi20 - lo20) * 100
pos60 = (cl[-1] - lo60) / (hi60 - lo60) * 100

last12 = d[-12:]
chg = [(last12[i]["c"] / d[len(d) - 12 + i - 1]["c"] - 1) * 100 for i in range(len(last12))]

W, H, PADL, PADR, PADT, PADB = 335, 132, 6, 6, 10, 16
lo, hi = min(x["l"] for x in last12), max(x["h"] for x in last12)
rng = hi - lo
def X(i): return PADL + i * (W - PADL - PADR) / (len(last12) - 1)
def Y(p): return PADT + (hi - p) / rng * (H - PADT - PADB)
pts = " ".join(f"{X(i):.1f},{Y(x['c']):.1f}" for i, x in enumerate(last12))
vmax = max(x["amt"] for x in last12)
bw = (W - PADL - PADR) / len(last12) * 0.62
bars = []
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
<title>天源迪科 300047 走势技术分析 · 2026-11-19</title>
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
<h1>天源迪科 300047 · 假突破次日就被打回原形</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 8.17 元</div>

<div class="hero">
<div class="verdict">昨天放量突破平台，今天低开低走一路阴跌 −6.74%，把两天涨幅全数吞掉——不是洗盘，是突破失败。</div>
<div class="grid">
<div class="k"><b>8.17</b><span>收盘 −6.74%</span></div>
<div class="k"><b>2.86亿</b><span>成交额 · 昨4.11亿</span></div>
<div class="k"><b>5.90%</b><span>换手（昨8.12%）</span></div>
<div class="k"><b>8.35</b><span>VWAP，收盘低2.15%</span></div>
<div class="k"><b>8.38–8.41</b><span>MA5/10/20，全部失守</span></div>
<div class="k"><b>{pos60:.0f}%</b><span>60日区间位置</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>10-30 探到 7.65 是这波起点，11-02 一根 +7.45% 拉起，之后在 <b>8.03–8.64</b> 的箱体里磨了 11 个交易日，下沿近期抬到 8.10，换手一路缩到 1.5%–2.2%，属于典型的缩量横盘、蓄势待发的样子。</p>
<p>11-18 放量向上突破：成交额从 1.88 亿跳到 4.11 亿（2.2 倍），换手从 3.83% 升到 8.12%，盘中最高 8.89，收 8.76，站到箱体上沿之上。看图形，这就是标准突破。</p>
<p>但今天 11-19 直接低开 8.57、9:31 冲到 8.65 后再没回头，全天单边下滑，14:41 最低 8.10，收 8.17。<b>低开 + 单边阴跌 + 收回箱体下沿</b>，突破当天买进去的资金全部被闷在里面。</p>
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
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。11-18 那根放量长柱是突破，11-19 的回落把价格重新按回 MA20 下方。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能结构要看清：突破日 4.11 亿是近 12 日最大量，今天 2.86 亿（约 0.70 倍）<b>属于缩量下跌</b>。缩量跌不代表恐慌，但也不代表承接——说明昨天进场的资金没有护盘，任由价格回落。</p>
</div>

<h2>三、分时怎么走的（今天最说明问题）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>1.25亿 · 占43.3%</b></div>
<p class="small">低开 8.57，9:31 反抽到 8.65（连昨天收盘 8.76 都没摸到），随后一路走低到 8.38。首 30 分钟就吃掉全天 43% 的量，价却是往下走的，是抛压而非承接。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>0.74亿 · 占25.4%</b></div>
<p class="small">8.41→8.27，反抽一次比一次弱，8.40 的均线带成为压制。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>0.53亿 · 占18.4%</b></div>
<p class="small">8.26→8.17，14:41 探到 8.10（正是箱体下沿），没有任何主动买盘接。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.35亿 · 占12.0%</b></div>
<p class="small">8.17 横盘收尾，收盘低于均价 8.35 达 2.15%，尾盘没有抢筹。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>8.17</td><td>跌破全部均线</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>压制</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>压制</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>压制，三条短均线粘合在 8.38–8.41</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>上方大压制，趋势未修复</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>中位偏下</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>偏低</td></tr>
</tbody></table>
<p class="small">三根短均线 8.38/8.41/8.40 几乎粘在一起，这是横盘 12 天造成的“均线收敛”，本来向上突破应该把它们掰成多头排列；结果一根阴线全部跌破，收敛变成了压制带。</p>
<p class="small">相对强度是唯一亮点：5 日 −2.16% 对创业板指 −8.61%，10 日 −3.77% 对 −10.65%，20 日 −5.22% 对 −11.00%，<b>三个周期都跑赢指数 6 个百分点以上</b>。说明资金对它是有偏好的，今天的跌更像“突破失败”而不是“资金撤离”。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>10-30 的 7.65 是底分型，11-02 向上笔拉到 8.64，随后 11 个交易日在 <b>8.03–8.64</b> 反复重叠，最近两周下沿抬到 8.10，构成一个标准中枢。</p>
<p>11-18 的 8.89 是向上离开中枢的尝试，但今天直接回到中枢内部，<b>离开段被中枢拉回</b>，按缠论这属于“假突破/中枢扩展”，不是第三类买点。</p>
<p>现在的位置在中枢中轴下方。向上重新离开需要站稳 8.64 以上；向下的确认位是 8.10，破了才是真正的下跌段。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（均线粘合带）</span><b>8.38–8.41</b></div>
<div class="lv"><span>压力二（今日反抽高点）</span><b>8.65</b></div>
<div class="lv"><span>压力三（突破日实体）</span><b>8.76–8.89</b></div>
<div class="lv"><span>支撑一（今日低 / 箱体下沿）</span><b>8.10</b></div>
<div class="lv"><span>支撑二（11-03 低点）</span><b>8.03</b></div>
<div class="lv"><span>支撑三（箱体前低）</span><b>7.65</b></div>
<p class="small">8.10 是今天最低点，也是近两周箱体的下沿（更早的下沿在 8.03），收盘 8.17 只比它高 0.07。这个位置明天大概率还要再试一次，站住与破位决定这波是“洗”还是“了”。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明日高开或低开后快速收复 8.35（昨日 VWAP）并站上 8.41，成交额回到 3.5 亿以上 → 属于突破失败后的二次修复，上看 8.65、再看 8.76–8.89。这是唯一值得重新评估的走法。</p>
<p><span class="tag">基准</span>在 8.10–8.41 之间缩量磨 2–3 天，成交额掉到 2 亿以下 → 中枢扩展、继续横，观察不参与。</p>
<p><span class="tag">偏弱</span>跌破 8.10 且收盘在 8.10 下方 → 箱体破位，下一档看 8.03，再破看 7.65。这一档意味着昨天那根突破阳线被完全否定。</p>
<p class="small">按现有证据（低开单边阴跌、收盘低于 VWAP 2.15%、三均线全破、缩量无承接），偏弱与基准的概率大于偏强；但相对强度还在，不宜直接判“趋势结束”。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径同上一份：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/中枢/离开段）；⑤相对创业板指强度。市值 47.43 亿流通、52.10 亿总市值，市盈率 201.5 倍（高估值，短线更依赖情绪）。</p>
<p class="small">缺口：个股主力资金净额、所属板块（软件/IT服务/AI应用）当日表现，东财接口今天取数失败，标为<b>暂无</b>，不做推测。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 263 分钟）。</div>
</body></html>"""

open("天源迪科走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} pos20 {pos20:.0f} pos60 {pos60:.0f}")
