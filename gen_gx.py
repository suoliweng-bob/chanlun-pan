import re

raw = re.search(r'"data":"([^"]+)"', open("_gx.js", encoding="utf-8").read()).group(1).split(";")
d = []
for r in raw:
    p = r.split(",")
    if len(p) < 8:
        continue
    d.append({"d": p[0], "o": float(p[1]), "h": float(p[2]), "l": float(p[3]), "c": float(p[4]),
              "amt": float(p[6]) / 1e8, "to": float(p[7])})

cl = [x["c"] for x in d]
def ma(n): return sum(cl[-n:]) / n
ma5, ma10, ma20, ma60, ma120 = ma(5), ma(10), ma(20), ma(60), ma(120)
hi20 = max(x["h"] for x in d[-20:]); lo20 = min(x["l"] for x in d[-20:])
hi60 = max(x["h"] for x in d[-60:]); lo60 = min(x["l"] for x in d[-60:])
pos20 = (cl[-1] - lo20) / (hi20 - lo20) * 100
pos60 = (cl[-1] - lo60) / (hi60 - lo60) * 100
dev5 = (cl[-1] / ma5 - 1) * 100
dev60 = (cl[-1] / ma60 - 1) * 100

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
<title>广信材料 300537 走势技术分析 · 2026-11-19</title>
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
<h1>广信材料 300537 · 放量捅上沿，收盘没站住</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 18.09 元</div>

<div class="hero">
<div class="verdict">早盘半小时砸进 1.68 亿（占全天 47%）直接冲到 18.81，然后三个半小时横在 18.0–18.45，收盘 18.09——量是真的，但收盘价没越过 18.26 的前高，突破只能算“试过”。</div>
<div class="grid">
<div class="k"><b>18.09</b><span>收盘 +3.55%</span></div>
<div class="k"><b>3.52亿</b><span>成交额 · 2.2倍放量</span></div>
<div class="k"><b>12.72%</b><span>换手（前日5.88%）</span></div>
<div class="k"><b>18.23</b><span>VWAP，收盘低0.79%</span></div>
<div class="k"><b>76%</b><span>20日区间位</span></div>
<div class="k"><b>+17pct</b><span>20日跑赢创业板</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>7-01 见 36.45 的高点，7-21 砸到 15.50，腰斩之后在 16–22 之间横了四个月：8 月高 21.26、9 月 22.76、10 月 20.21，一路下台阶，11 月到今天才 18.81。</p>
<p>最近两周在 17.0–18.3 里来回：11-11 收 17.91、11-12 冲到 18.26 后收 17.64、11-16 最低 16.83、11-17 +3.66%（1.94 亿、换手 7.28%）收 17.58、11-18 收 17.47 缩到 1.57 亿。</p>
<p>今天开 17.31（就是全天最低），9:38 前拉到 18.7 上方（日高 18.81），成交额一口气放到 3.52 亿、换手 12.72%、量比 2.53，但收盘 18.09，<b>没站上 18.26 的前高</b>，上影线 4%。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(18.26):.1f}" x2="{W}" y2="{Y(18.26):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(18.26)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">前高 18.26</text>
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。前面十几天的量都在 1–2 亿，今天直接翻倍到 3.52 亿，这是新增资金进场才会有的量级；但价格只涨了 3.55%，说明上面有人在卖。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能给到位了，价没给到位——这是“试探性突破”，不是“确认突破”。区别在于明天：站上去就是真突破，站不上去就是一根高开上影的诱多。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>1.68亿 · 占46.9%</b></div>
<p class="small">低开 17.31 后直线拉升，9:38 到 18.69（日高 18.81），半小时吃掉全天的近一半量。这一段是主动买盘，不是对倒。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>0.87亿 · 占24.4%</b></div>
<p class="small">18.28→18.28，在 18.14–18.45 横住，11:30 还有 18.35，说明抛压不算猛。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>0.66亿 · 占18.4%</b></div>
<p class="small">18.29→18.03，逐级下台阶，14:30 到 18.01，量能同步衰减。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.33亿 · 占9.1%</b></div>
<p class="small">17.92 最低 → 18.10 收，尾盘把价格拉回均价下方一点，收盘 18.09 低于 VWAP 18.23 约 0.79%。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>18.09</td><td>20日新高附近</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格高 +{dev5:.1f}%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>短均线黏合</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>短均线黏合</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>价格低 {abs(dev60):.1f}%，中期压力</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>15.86–18.81 上部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>15.86–22.76 中下部</td></tr>
</tbody></table>
<p class="small">MA5 17.49 / MA10 17.52 / MA20 17.29 三线黏在一起，价格在上方 3.5%，<b>短线结构是多头，但只到 18.26 一带为止</b>；再往上 18.90 是 MA60，才是这波真正的天花板。</p>
<p class="small">相对强度是这几天最硬的证据：20 日 +6.16% 对创业板指 −11.00%，跑赢 17 个百分点；10 日 +1.57% 对 −10.65%，跑赢 12 个点；5 日 +2.55% 对 −8.61%，跑赢 11 个点。<b>三个周期全跑赢，是资金在往里搬钱的方向。</b></p>
<p class="small">基本面口径：市盈率 128.8 倍、市净率 4.08，市值 37.5 亿，属于小盘高估值 + PCB 油墨/光刻胶题材，换手 12.72% 说明是短线资金主导的票，波动天然大。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>7-21 的 15.50 是大级别低点，之后是一段抬高的震荡。中枢可以划在 <b>17.00–18.26</b>，已经横了 13 个交易日。</p>
<p>11-16 的 16.83 是底分型，向上笔从那里起；今天盘中最高 18.81，属于向上离开中枢的动作，但收盘 18.09 又落回中枢上沿附近，<b>离开段没有被确认</b>。</p>
<p>确认的条件很明确：明天收盘站上 18.26，离开段成立、中枢上移；如果掉回 17.5 下方，今天就是中枢内的一次假突破，结构没变。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（前高）</span><b>18.26</b></div>
<div class="lv"><span>压力二（今日高 / 上影）</span><b>18.81</b></div>
<div class="lv"><span>压力三（MA60）</span><b>18.90</b></div>
<div class="lv"><span>压力四（10月高）</span><b>20.21</b></div>
<div class="lv"><span>支撑一（今日午后低）</span><b>17.92</b></div>
<div class="lv"><span>支撑二（MA5 / 10）</span><b>{ma5:.2f}–{ma10:.2f}</b></div>
<div class="lv"><span>支撑三（今日开 / MA20）</span><b>17.31 / {ma20:.2f}</b></div>
<p class="small">18.26 是这半个月反复碰的天花板，今天用 3.5 亿的量去试也没收上去，说明那里的卖压是真的。17.31 是今天的开盘也是最低，破了它，今天的买盘全部亏钱，短线结构立刻转弱。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明天平开或高开，收盘站上 18.26，量能维持 3 亿以上 → 突破确认，第一目标 18.90（MA60），过了看 20.21。这是唯一值得跟的走法。</p>
<p><span class="tag">基准</span>18.0–18.4 缩量横 2–3 天，回踩 17.5（MA5/MA10 黏合带）不破 → 消化今天的上影，等下一次放量再试 18.26。</p>
<p><span class="tag">偏弱</span>跌破 17.92 并失守 17.49，量能放到 3 亿以上 → 今天的长上影确认为诱多，回 17.0–17.3 的中枢下沿，再看 16.83。</p>
<p class="small">按现有证据（放量 2.2 倍、早盘主动买盘占 47%、三周期跑赢指数 11–17 个点、三线多头黏合），偏强与基准的概率大于偏弱；唯一减分项是收盘低于 VWAP、上影 4%、没过前高。所以结论是“观察确认”，不是“已经突破”。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/中枢/离开段）；⑤相对创业板指强度。流通市值 27.45 亿、总市值 37.48 亿，市盈率 128.8、市净率 4.08。</p>
<p class="small">缺口：个股主力资金净额、PCB/光刻胶板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。日高 18.81 来自腾讯日线，分时逐笔最高 18.69，两者差 0.12 元属分钟线采样误差。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("广信材料走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} dev5 {dev5:.1f} dev60 {dev60:.1f} pos {pos20:.0f}/{pos60:.0f}")
