import re

raw = re.search(r'"data":"([^"]+)"', open("_ya.js", encoding="utf-8").read()).group(1).split(";")
d = []
for r in raw:
    p = r.split(",")
    if len(p) < 8:
        continue
    d.append({"d": p[0], "o": float(p[1]), "h": float(p[2]), "l": float(p[3]), "c": float(p[4]),
              "amt": float(p[6]) / 1e8, "to": float(p[7])})
# 同花顺日线尚未更新今日，用腾讯实时补上
d.append({"d": "20261119", "o": 9.51, "h": 9.51, "l": 9.14, "c": 9.18, "amt": 1.4955, "to": 2.34})

cl = [x["c"] for x in d]
def ma(n): return sum(cl[-n:]) / n
ma5, ma10, ma20, ma60, ma120 = ma(5), ma(10), ma(20), ma(60), ma(120)
hi20 = max(x["h"] for x in d[-20:]); lo20 = min(x["l"] for x in d[-20:])
hi60 = max(x["h"] for x in d[-60:]); lo60 = min(x["l"] for x in d[-60:])
pos20 = (cl[-1] - lo20) / (hi20 - lo20) * 100
pos60 = (cl[-1] - lo60) / (hi60 - lo60) * 100
dev5 = (cl[-1] / ma5 - 1) * 100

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
<title>宜安科技 300328 走势技术分析 · 2026-11-19</title>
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
<h1>宜安科技 300328 · 六连阴，破掉 7 月低点</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 9.18 元</div>

<div class="hero">
<div class="verdict">11-11 见顶 12.09 之后六根阴线砸了 23%，今天收在 9.18、盘中最低 9.14，把 7 月 21 日的 9.23 也跌穿了——这是新低，不是回踩。</div>
<div class="grid">
<div class="k"><b>9.18</b><span>收盘 −3.97%</span></div>
<div class="k"><b>1.50亿</b><span>成交额 · 量比0.91</span></div>
<div class="k"><b>2.34%</b><span>换手（清淡）</span></div>
<div class="k"><b>9.29</b><span>VWAP，收盘低1.15%</span></div>
<div class="k"><b>0%</b><span>60日区间位（最低）</span></div>
<div class="k"><b>−12pct</b><span>5日跑输创业板</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>11-04 一根 +7.79%（4.51 亿、换手 5.91%）拉起，接着 11-05 +4.05%，11-09 到 11-11 三连小阳推到 11.99，盘中最高 12.09。但那几天的量能只有 2.2–3.8 亿，<b>价在新高、量没跟上</b>。</p>
<p>11-12 开始掉头，六连阴：−3.50%、−3.98%、−7.56%、−3.02%、−4.02%、−3.97%。从 11.99 到 9.18 跌 23.4%，20 个交易日 −20.93%，60 个交易日 −34.94%。</p>
<p>今天开 9.51 就是全天最高，之后单边下滑，14:40 探到 9.14，收 9.18。这个 9.14 比 7 月 21 日的 9.23 还低，<b>是 140 个交易日以来的最低点</b>。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。量柱从 4.5 亿一路缩到 1.5 亿，价格同步下台阶：<b>缩量阴跌 + 无人接盘</b>。这种形态最磨人，因为它不会一次跌到位，而是每天跌一点、跌很久。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">换手从峰值 5.91% 掉到 2.34%，市值 63 亿的票一天只成交 1.5 亿，说明<b>关注度已经散了</b>。散掉的票要靠新题材或新资金重新拉起来，不是靠技术反抽。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>0.27亿 · 占18.0%</b></div>
<p class="small">9.51 开盘即最高，10:00 已到 9.41。开盘就是全天卖点。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>0.51亿 · 占33.5%</b></div>
<p class="small">9.41→9.26，区间 9.19–9.41，偶有 9.43 的小反抽，但每次都被压回。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>0.42亿 · 占27.8%</b></div>
<p class="small">9.26→9.20，14:40 创出 9.14 的全天最低，也是阶段新低。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.27亿 · 占17.7%</b></div>
<p class="small">9.21→9.18 收盘，尾盘没有承接盘，收盘低于均价 1.15%。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>9.18</td><td>140日新低</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格低于它 {abs(dev5):.1f}%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>远在上方</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>远在上方</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>远在上方</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>年线，上方 53%</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>9.14–12.24 区间底部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>9.14–19.00 区间底部</td></tr>
</tbody></table>
<p class="small">均线是深度空头排列，且 MA5 / MA10 / MA20 / MA60 / MA120 依次为 10.02 / 10.85 / 11.14 / 12.81 / 14.02，全部在价格上方——反弹要过的阻力有四五层，短线不可能一口气收复。</p>
<p class="small">相对强度：5 日 −20.66% 对创业板指 −8.61%，跑输 12 个百分点；10 日 −22.27% 对 −10.65%，跑输 11.6 个点。<b>是自己在跌，不是大盘带下去的。</b></p>
<p class="small">基本面口径（公开信息）：动态市盈率 −47.6（亏损）、市净率 6.42；液态金属（非晶合金）2025 年营收 5891 万、只占总营收 3.41%，公司披露逸昊金属上半年产能利用率处于阶段性低位、因客户验厂调整丢掉部分订单，新项目导入需要周期。也就说<b>题材的想象空间和当期业绩之间差距很大</b>。</p>
<p class="small">资金口径（第三方统计，证券之星）：11-18 主力净卖出 2245 万，上周合计净流出 4435 万，11-13 骨科材料板块跌 2.06% 时它领跌、当日净流出 9423 万。连续净流出。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>11-11 的 12.09 是顶分型，之后下跌笔一直延续，<b>六根阴线里没有出现底分型</b>。</p>
<p>更关键的是，今天破了 7-21 的 9.23 低点，<b>下跌段创出新低但没有明显的背驰结构</b>（收盘仍低于均价、低点仍在刷新），意味着这一段还没有走完的迹象。</p>
<p>结构修复的最低条件：先不创新低，再收在前一日高点之上形成底分型，然后回抽不破新低。现在三条都不成立。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（VWAP）</span><b>9.29</b></div>
<div class="lv"><span>压力二（前一日低 / 今日高）</span><b>9.34 / 9.51</b></div>
<div class="lv"><span>压力三（MA5）</span><b>10.02</b></div>
<div class="lv"><span>支撑一（今日低 / 阶段新低）</span><b>9.14</b></div>
<div class="lv"><span>支撑二（整数关）</span><b>9.00</b></div>
<p class="small">9.14 下方 140 个交易日内没有任何成交密集区可以参考，跌破就是真空下跌；9.00 只是心理整数关，不是技术支撑。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">止跌</span>明日不创新低，收回 9.29（VWAP）并站上 9.51，成交额放大到 2.5 亿以上 → 第一根止跌信号，压力看 10.02（MA5）。这是观察起点，不是买入信号。</p>
<p><span class="tag">基准</span>9.00–9.30 低位缩量磨 3–5 天，量能掉到 1.2 亿以下 → 阴跌转横盘，等底分型。</p>
<p><span class="tag">偏弱</span>跌破 9.14 且收在其下 → 真空区，下一档只能看 9.00 整数关。</p>
<p class="small">按现有证据（六连阴、收盘低于均价、量能持续萎缩、均线四层压制、相对强度跑输 12 个点、主力连续净流出、亏损基本面），偏弱与基准的概率明显更大。真要看，只看“不创新低 + 放量收 9.51”这一条，别的都不算。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/下跌笔）；⑤相对创业板指强度。流通市值 63.15 亿、总市值 63.38 亿。</p>
<p class="small">缺口：同花顺日线今日未更新（已用腾讯收盘补齐，开高低收额一致）；板块当日表现与个股实时主力资金，东财接口取数失败，资金数据只能用第三方统计口径并标注来源。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）、证券之星 / 上市公司 F10（资金与经营口径）。</div>
</body></html>"""

open("宜安科技走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} dev {dev5:.1f} pos {pos20:.0f}/{pos60:.0f}")
