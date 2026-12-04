import re

raw = re.search(r'"data":"([^"]+)"', open("_glw.js", encoding="utf-8").read()).group(1).split(";")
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
dev20 = (cl[-1] / ma20 - 1) * 100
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
<title>广立微 301095 走势技术分析 · 2026-11-19</title>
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
<h1>广立微 301095 · 2.8 倍量收复三线，尾盘收在均价上</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 57.08 元</div>

<div class="hero">
<div class="verdict">11-03 砸出 50.01 这个阶段低点之后，今天一根 +6.53% 的放量阳线同时收复 MA5/MA10/MA20，盘中最多摸到 59.64，尾盘守住 57.08、站在均价上方——这是 10 月以来最像样的一次反攻。</div>
<div class="grid">
<div class="k"><b>57.08</b><span>收盘 +6.53%</span></div>
<div class="k"><b>7.98亿</b><span>成交额 · 2.8倍放量</span></div>
<div class="k"><b>8.03%</b><span>换手（前日3.05%）</span></div>
<div class="k"><b>56.98</b><span>VWAP，收盘高0.18%</span></div>
<div class="k"><b>{pos20:.0f}%</b><span>20日区间位</span></div>
<div class="k"><b>+12pct</b><span>10日跑赢创业板</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>7-01 的高点 128.77 之后一路下台阶，月度高 119.88 → 81.70 → 79.66 → 69.35，11 月到现在只有 59.64，60 日跌 22.15%，140 个交易日最低 50.01 出现在 11-03。</p>
<p>11-03 那根 −7.32%（3.62 亿）砸出 50.01 之后，11-04 一根 +9.92%（4.11 亿）拉回 55.29，随后 11-09 到 11-11 三连阳推到 57.09，11-12 到 11-16 又跌回 52.50，11-16 最低 51.92，11-17 探 51.35 收回 52.87，11-18 收 53.58。</p>
<p>今天开 54.45、低 54.29，9:45 就上到 56.24，上午一路推到 58.80，午后 13:08 最高 59.08（日线口径 59.64），之后回落到 57.0–57.4 横盘，收 57.08。成交额 7.98 亿，是前一天的 2.8 倍，换手 8.03%。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(58.93):.1f}" x2="{W}" y2="{Y(58.93):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(58.93)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">前高 58.93</text>
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。前 10 天的量都在 2–3.6 亿，今天直接跳到 7.98 亿，是实打实的增量资金；价格越过 58.93 的前高后回落，但收盘仍在高位，不算失败。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量价配合这次是对的方向：<b>放量上涨、收盘站在 VWAP 上方</b>。要挑毛病只有一个——上影 2.6 元（4.5%），说明 59 一带还有卖压。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>2.22亿 · 占26.9%</b></div>
<p class="small">平开 54.45，9:45 到 56.24，10:00 小幅回落到 55.67 洗了一下，量是全天第二大的时段。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>3.24亿 · 占39.2%</b></div>
<p class="small">55.31 → 58.80 主升段就在这里，11:30 收 58.30。这是全天的主升，买盘是主动的。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>2.01亿 · 占24.3%</b></div>
<p class="small">13:08 冲到 59.08（全天最高），之后一路回落到 57.00–57.39，冲高后没有二次上攻。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.67亿 · 占8.1%</b></div>
<p class="small">57.11 → 57.07 收 57.08，尾盘量很小但价格没掉，<b>收盘 57.08 高于均价 56.98</b>，是收在多方一侧的。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>57.08</td><td>收复三条短均线</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格高 +{dev5:.1f}%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>价格高 +{(cl[-1]/ma10-1)*100:.1f}%</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>价格高 +{dev20:.1f}%</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>价格低 {abs(dev60):.1f}%，中期压力</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>50.01–63.15 中部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>50.01–79.66 中下部</td></tr>
</tbody></table>
<p class="small">今天最有价值的一条是<b>同时站上 MA5 / MA10 / MA20</b>，三条线在 54.2–55.6 之间密集排列，过去半个月每次反弹都在这里被打回，今天一次性突破并收在上方。</p>
<p class="small">但别忘了大结构：MA60 在 65.43，价格还在它下方 {abs(dev60):.1f}%，MA120 更是 77.46。<b>这是下跌通道里的反弹，不是趋势反转</b>，要到 65 一带才算回到中期均线。</p>
<p class="small">相对强度：10 日 +1.66% 对创业板指 −10.65%，跑赢 12.3 个点；5 日 +1.30% 对 −8.61%，跑赢 9.9 个点；20 日 −1.14% 对 −11.00%，跑赢 9.9 个点。<b>三个周期全部大幅跑赢，是资金明确回流的方向。</b></p>
<p class="small">基本面口径：市盈率 92.8 倍、市净率 3.60，流通市值 99.61 亿、总市值 114.32 亿，半导体良率提升（EDA + WAT 测试设备）赛道，估值不便宜，靠预期驱动。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>128.77 下来的大级别下跌趋势没变，11-03 的 50.01 是这段下跌的底分型，之后 50.01 → 57.09（11-11）→ 51.35（11-17）→ 今天 59.64，构成一个 <b>51.3–58.9 的震荡中枢</b>。</p>
<p>今天盘中最高 59.64 已经越过中枢上沿 58.93，属于向上离开的尝试，但收盘 57.08 又回到中枢内，<b>离开段尚未确认</b>。</p>
<p>确认条件：明天收盘站在 58.93 上方，中枢上移、反弹升级；反之跌破 54.29（今日低），今天这根阳线就变成中枢内的一次脉冲。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（前高 / 中枢上沿）</span><b>58.93–59.64</b></div>
<div class="lv"><span>压力二（20日高 / 10月平台）</span><b>63.15</b></div>
<div class="lv"><span>压力三（MA60）</span><b>{ma60:.2f}</b></div>
<div class="lv"><span>压力四（10月高）</span><b>69.35</b></div>
<div class="lv"><span>支撑一（VWAP / 今日低）</span><b>56.98 / 54.29</b></div>
<div class="lv"><span>支撑二（均线密集带）</span><b>{ma5:.2f}–{ma20:.2f}</b></div>
<div class="lv"><span>支撑三（11-17 低）</span><b>51.35</b></div>
<p class="small">54.2–55.6 今天从压力变成支撑，跌破它等于今天的突破作废；上方 58.93–59.64 是必须收盘越过的门，盘中过了不算。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明天不破 56.9（VWAP）并收盘站上 58.93，量维持 7 亿以上 → 中枢上移，目标 63.15（20 日高与 10 月平台），再看 MA60 65.43。</p>
<p><span class="tag">基准</span>56–59 之间缩量横 2–3 天，回踩 54.5–55.6 的均线带不破 → 消化上影，等第二次放量再攻 58.93。</p>
<p><span class="tag">偏弱</span>跌破 54.29 且收在其下 → 今天的长阳回吐，回 52.2–51.35，跌破 51.35 就是新低延续。</p>
<p class="small">按现有证据（2.8 倍放量、收盘高于 VWAP、三线齐收复、三周期跑赢 10–12 个点、尾盘缩量不跌），偏强与基准明显占优。要盯的是两件事：<b>能不能收在 58.93 上方</b>，以及 <b>量能能不能维持在 7 亿级别</b>，两者缺一，反弹就会退化成横盘。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/中枢/离开段）；⑤相对创业板指强度。流通市值 99.61 亿、总市值 114.32 亿，市盈率 92.8、市净率 3.60。</p>
<p class="small">缺口：个股主力资金净额、半导体设备/EDA 板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。日高 59.64 来自腾讯日线，分时逐笔最高 59.08，差 0.56 元属分钟线采样误差（午后那一波上冲速度快，1 分钟线没采全）。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("广立微走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} dev5 {dev5:.1f} dev20 {dev20:.1f} dev60 {dev60:.1f} pos {pos20:.0f}/{pos60:.0f}")
