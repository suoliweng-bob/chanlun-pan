import re

raw = re.search(r'"data":"([^"]+)"', open("_ls.js", encoding="utf-8").read()).group(1).split(";")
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
<title>雷赛智能 002979 走势技术分析 · 2026-11-19</title>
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
<h1>雷赛智能 002979 · 高开低走六连阴，收在 60 日最低</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 44.40 元</div>

<div class="hero">
<div class="verdict">11-11 的 59.31 之后六根阴线砍掉 23.8%，今天高开 45.90 却一路阴跌到 44.20，收 44.40——量比 0.62 说明它不是恐慌砸盘，是<b>没人接盘的阴跌</b>，这种更容易拖。</div>
<div class="grid">
<div class="k"><b>44.40</b><span>收盘 −2.37%</span></div>
<div class="k"><b>4.49亿</b><span>成交额 · 缩到0.63倍</span></div>
<div class="k"><b>4.46%</b><span>换手（量比0.62）</span></div>
<div class="k"><b>44.95</b><span>VWAP，收盘低1.17%</span></div>
<div class="k"><b>1%</b><span>20/60日区间位</span></div>
<div class="k"><b>−12pct</b><span>5日跑输深成指</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>7-06 见 76.26 之后，月度高点是 62.86 → 57.38 → 60.35 → 59.31，一级一级往下走。11-04 到 11-11 曾有一段反攻：48.73 → 58.23，11-11 盘中最高 59.31，量能 8–11 亿。</p>
<p>11-12 一根 −7.61%（11.71 亿）把它打断，之后 11-13 −1.52%、11-16 −5.79%、11-17 −5.23%、11-18 −3.85%、11-19 −2.37%，<b>六连阴</b>，从 58.23 跌到 44.40，跌 23.8%。</p>
<p>今天开 45.90（高开 0.9%），9:43 最高 45.96，之后就一路阴跌，10:30 到 44.63，11:30 反抽到 45.08 也没站住，14:40 最低 44.20，收 44.40。这是 20 日与 60 日区间的最低点。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。量柱从 11 亿级别一路缩到 4.5 亿，价格同步下台阶——<b>缩量阴跌</b>，卖家不急、买家不来，属于最容易反复磨人的形态。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能路径 10.34 → 11.71 → 8.35 → 6.87 → 7.68 → 7.12 → 4.49，<b>七天缩了六成</b>。缩量下跌的含义不是“快到底了”，而是“还没人愿意用真金白银接”，要等一次放量长下影才算探明。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>1.57亿 · 占34.7%</b></div>
<p class="small">高开 45.90，9:43 摸 45.96 后掉头，10:00 已到 45.11。高开就是全天最高，标准的高开低走。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>1.32亿 · 占29.2%</b></div>
<p class="small">10:30 探到 44.63，11:30 反抽回 45.08 但没站上 VWAP 44.95。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>1.08亿 · 占23.9%</b></div>
<p class="small">44.61 到 44.45 横着走，14:40 创出全天最低 44.20。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.52亿 · 占11.6%</b></div>
<p class="small">44.20 拉回 44.42 收盘，量能是全天最低，收盘低于均价 1.17%，<b>尾盘只是止跌，不是抢筹</b>。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>44.40</td><td>60日新低</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格低 {abs(dev5):.1f}%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>远在上方</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>价格低 {abs(dev20):.1f}%</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>价格低 {abs(dev60):.1f}%</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>年线也远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>44.20–60.35 最底</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>44.20–60.35 最底</td></tr>
</tbody></table>
<p class="small">五条均线全空头排列，价格与 MA5 负偏离 7.5%、与 MA20 负偏离 14.6%，短线属于超跌，但超跌只提供反抽，不提供反转——均线全在头顶排队压着。</p>
<p class="small">相对强度：5 日 −17.47% 对深证成指 −5.49%，跑输 12 个百分点；10 日 −15.43% 对 −7.74%，跑输 7.7 个点；20 日 −9.81% 对 −6.82%，跑输 3 个点。<b>三个周期全部跑输，是自己在杀，不是大盘带的。</b></p>
<p class="small">基本面口径：市盈率 38.5 倍、市净率 6.61，流通市值 99.49 亿、总市值 140.32 亿，运动控制/伺服/人形机器人关节赛道，估值不算低，这波杀的是预期。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>大级别是 76.26 下来的下跌趋势。11-11 的 59.31 是顶分型，之后六根阴线构成一段<b>连续下跌笔，至今没有底分型</b>。</p>
<p>今天收在 44.20–44.42 的低位，收盘仍低于均价、低点仍在刷新，<b>没有减速、没有背驰</b>，说明这一段没走完的概率更大。</p>
<p>修复的最低条件：先不创新低（明天不再探 44.20 以下），收在前一日高点 45.48 之上，再回抽不破新低。三条现在一条都不成立。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（VWAP / 昨收）</span><b>44.95 / 45.48</b></div>
<div class="lv"><span>压力二（今日高 / 11-18 高）</span><b>46.07 / 47.99</b></div>
<div class="lv"><span>压力三（MA5）</span><b>{ma5:.2f}</b></div>
<div class="lv"><span>支撑一（今日低 / 60日低）</span><b>44.20</b></div>
<div class="lv"><span>支撑二（整数关）</span><b>44.00</b></div>
<div class="lv"><span>支撑三（年内低）</span><b>41.61</b></div>
<p class="small">44.20 是 60 个交易日的最低点，也是这波下跌的最后一个参照；44.00 之后到 41.61（4-24 低点）之间没有成交密集区，破了就是一段真空。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">止跌</span>明日不创新低，收回 45.48 上方，成交额放大到 6 亿以上 → 第一根止跌信号，压力看 48.01（MA5），仍不是反转。</p>
<p><span class="tag">基准</span>44.2–45.5 低位缩量磨 3–5 天，量能掉到 3.5 亿以下 → 阴跌转横盘，等底分型，仍然不参与。</p>
<p><span class="tag">偏弱</span>跌破 44.20 且收在其下 → 下探 44.00 整数关，失守则奔 41.61。这一档概率最高。</p>
<p class="small">按现有证据（六连阴、高开低走、收盘低于均价、量能七天缩六成且无放量承接、五线空头、跑输深成指 12 个点），偏弱与基准明显占优。真要等信号，只认“不创新低 + 放量收 45.48”这一条。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/下跌笔）；⑤相对深证成指强度（深市主板，故用深成指而非创业板指）。流通市值 99.49 亿、总市值 140.32 亿。</p>
<p class="small">缺口：个股主力资金净额、机器人/工控板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。分时数据 242 条（同花顺缺部分分钟），成交额以日线 4.49 亿为准。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 242 分钟）。</div>
</body></html>"""

open("雷赛智能走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} dev5 {dev5:.1f} dev20 {dev20:.1f} dev60 {dev60:.1f} pos {pos20:.0f}/{pos60:.0f}")
