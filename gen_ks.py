import re

raw = re.search(r'"data":"([^"]+)"', open("_ks.js", encoding="utf-8").read()).group(1).split(";")
d = []
for r in raw:
    p = r.split(",")
    if len(p) < 8:
        continue
    d.append({"d": p[0], "o": float(p[1]), "h": float(p[2]), "l": float(p[3]), "c": float(p[4]),
              "amt": float(p[6]) / 1e8, "to": float(p[7])})
# 同花顺日线未更新今日（收盘 3.06 来自腾讯实时，开高低额换手同源）
d.append({"d": "20261119", "o": 3.16, "h": 3.17, "l": 3.05, "c": 3.06, "amt": 0.6697, "to": 1.62})

cl = [x["c"] for x in d]
def ma(n): return sum(cl[-n:]) / n
ma5, ma10, ma20, ma60, ma120 = ma(5), ma(10), ma(20), ma(60), ma(120)
hi20 = max(x["h"] for x in d[-20:]); lo20 = min(x["l"] for x in d[-20:])
hi60 = max(x["h"] for x in d[-60:]); lo60 = min(x["l"] for x in d[-60:])
pos20 = (cl[-1] - lo20) / (hi20 - lo20) * 100
pos60 = (cl[-1] - lo60) / (hi60 - lo60) * 100
dev5 = (cl[-1] / ma5 - 1) * 100
dev10 = (cl[-1] / ma10 - 1) * 100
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
    f"<td class='{'up' if chg[i]>=0 else 'dn'}'>{chg[i]:+.2f}%</td><td>{x['amt']:.2f}</td><td>{x['to']:.2f}%</td></tr>"
    for i, x in enumerate(last12))

html = f"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>凯撒旅业 000796 走势技术分析 · 2026-11-19</title>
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
<h1>凯撒旅业 000796 · 破 3.09，创 140 日新低</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 3.06 元</div>

<div class="hero">
<div class="verdict">0.67 亿的成交额、1.62% 的换手、量比 0.76——这不是在跌，是<b>没人管了</b>。今天把 10-23 的 3.09 跌穿到 3.05，收 3.06，属于无量新低。</div>
<div class="grid">
<div class="k"><b>3.06</b><span>收盘 −3.77%</span></div>
<div class="k"><b>0.67亿</b><span>成交额（极致清淡）</span></div>
<div class="k"><b>1.62%</b><span>换手 · 量比0.76</span></div>
<div class="k"><b>3.099</b><span>VWAP，收盘低1.25%</span></div>
<div class="k"><b>1%</b><span>60日区间位</span></div>
<div class="k"><b>−18.0%</b><span>60日跌幅</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>4-30 高 5.30 之后是标准的逐月下台阶：5.17 → 4.75 → 3.98 → 4.42 → 4.71 → 3.56 → 3.46，60 日跌 17.96%，140 个交易日最低就是今天的 3.05。</p>
<p>11-02 到 11-11 有一小波反抽：3.24 → 3.37，11-12 冲到 3.46 后放量收阴（1.64 亿、换手 3.63%，是这段时间最大的一次量），此后 11-13 −2.40%、11-17 −2.45%、11-18 平收 3.18。</p>
<p>今天开 3.16，9:30 就是全天最高 3.17，一路阴跌，午后探到全天最低（日线口径 3.05、分时逐笔 3.06），收 3.06。全天成交额只有 0.67 亿，比 11-12 那根放量阴线缩了 60%。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(3.09):.1f}" x2="{W}" y2="{Y(3.09):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(3.09)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">前低 3.09</text>
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。11-12 那根放量阴线是当时的出货点，之后量能一路干涸，今天 0.67 亿是近两周最低——<b>没人卖也基本没人买，价格靠惯性往下滑</b>。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">这种量级最难判断：它不会给你一根放量长下影的明确信号，也不会一次跌到底。<b>无量新低的票，只能等资金重新进来，技术面本身已经失去参考。</b></p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>0.134亿 · 占19.7%</b></div>
<p class="small">3.16 开盘即全天最高，9:45 到 3.14，10:00 还是 3.14，一开盘就往下压。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>0.272亿 · 占39.8%</b></div>
<p class="small">3.14 → 3.10，10:30 探到 3.07，11:30 收 3.10，这段是全天主要跌幅。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>0.166亿 · 占24.3%</b></div>
<p class="small">3.09 → 3.08，午后最低打到 3.05（日线口径；分时逐笔最低 3.06），之后在 3.07–3.08 横着。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.103亿 · 占15.1%</b></div>
<p class="small">3.07 收 3.06，尾盘没有承接也没有砸盘，收盘低于均价 1.25%。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>3.06</td><td>140日新低</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格低 {abs(dev5):.1f}%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>价格低 {abs(dev10):.1f}%</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>价格低 {abs(dev20):.1f}%</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>价格低 {abs(dev60):.1f}%</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>年线远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>3.05–3.46 最底</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>3.05–4.71 最底</td></tr>
</tbody></table>
<p class="small">五线全空头，价格比 MA60 低 16.2%、比 MA120 低 20%。注意均线彼此挨得很近（MA10 3.26、MA20 3.25），说明前段时间是横盘式阴跌，不是断崖——这类走势修复起来反而慢。</p>
<p class="small">相对强度：10 日 −9.20% 对深证成指 −7.74%，跑输 1.5 个点；5 日 −8.11% 对 −5.49%，跑输 2.6 个点；20 日 −4.67% 对 −6.82%，反而跑赢 2.2 个点。<b>基本上跟着大盘走、没有独立逻辑</b>，不是被资金专门砍的票，是没人愿意看一眼的票。</b></p>
<p class="small">基本面口径：市盈率 141.6 倍、市净率 5.58，流通市值 40.72 亿、总市值 49.08 亿。3 元出头的低价股 + 旅游免税概念，弹性大但缺乏基本面支撑。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>5.30 下来的下跌趋势，中间只有 8 月（4.42）和 9 月（4.71）两个反弹高点，之后是持续的中枢下移。</p>
<p>10-23 的 3.09 曾是这段的最低，今天 3.05 把它跌穿，<b>下跌笔再次延伸，没有底分型</b>；而且是无量的，量能上也没看到背驰所需的“放量抵抗”。</p>
<p>判定很简单：不创新低 + 收回 3.16 之上，才算这一段有停的意思；破了 3.05，下一位就是 3.00 整数关与更早的低点区。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（VWAP）</span><b>3.099</b></div>
<div class="lv"><span>压力二（今开/今高/昨收）</span><b>3.16–3.18</b></div>
<div class="lv"><span>压力三（MA5 / MA20）</span><b>{ma5:.2f} / {ma20:.2f}</b></div>
<div class="lv"><span>支撑一（今日低 / 140日新低）</span><b>3.05</b></div>
<div class="lv"><span>支撑二（整数关）</span><b>3.00</b></div>
<div class="lv"><span>支撑三（更低参照）</span><b>暂无（140日内无成交密集区）</b></div>
<p class="small">3.05 之下在 140 个交易日里没有任何参照，只能看 3.00 这个整数关口；3.16–3.18 是这三天反复磨的价位，收复它才算止跌，否则任何反弹都只是抽一下。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">止跌</span>明日不创新低，收回 3.16 上方且成交额放大到 1.2 亿以上 → 第一根有效止跌，压力看 3.19（MA5）、再上 3.26（MA20）。需要放量，无量的下影不算。</p>
<p><span class="tag">基准</span>3.05–3.18 之间继续无量磨 3–5 天，成交额 0.5–0.8 亿 → 阴跌转僵持，等资金信号。</p>
<p><span class="tag">偏弱</span>跌破 3.05 且收在其下 → 直落 3.00 整数关。因为无量，这一档不需要多大力气就能实现。</p>
<p class="small">按现有证据（无量新低、收盘低于均价、五线空头、量比 0.76、跟大盘同步无独立逻辑、市盈率 141 倍的低价股），偏弱与基准明显占优。这票现在最缺的不是技术信号，是<b>成交量</b>，没有量，谈什么反弹都是空的。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/下跌笔）；⑤相对深证成指强度（深市主板）。流通市值 40.72 亿、总市值 49.08 亿。</p>
<p class="small">缺口：个股主力资金净额、旅游/免税板块当日表现，东财接口取数失败，标为<b>暂无</b>。同花顺日线今日未更新（开高低收额换手已用腾讯收盘补齐，与分时最高 3.16/最低 3.06 差 1 分钱，属采样误差）。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 242 分钟）。</div>
</body></html>"""

open("凯撒旅业走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.3f} MA10 {ma10:.3f} MA20 {ma20:.3f} MA60 {ma60:.3f} dev {dev5:.1f}/{dev20:.1f}/{dev60:.1f} pos {pos20:.0f}/{pos60:.0f}")
