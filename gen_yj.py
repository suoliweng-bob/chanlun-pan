import re, json

raw = re.search(r'"data":"([^"]+)"', open("_yj.js", encoding="utf-8").read()).group(1).split(";")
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
pts_ = " ".join(f"{X(i):.1f},{Y(x['c']):.1f}" for i, x in enumerate(last12))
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
<title>亚钾国际 000893 走势技术分析 · 2026-11-19</title>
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
<h1>亚钾国际 000893 · 量能缩到 0.25 倍，29 一带横住了</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时与分时 + 同花顺日线｜价格 29.78 元</div>

<div class="hero">
<div class="verdict">十天从 37.75 砍到 29.78（−21%），但最近四天成交额从 12.37 亿缩到 2.5–3 亿，价格横在 29.06–30.48 之间不再新低——这是<b>急跌之后的第一段缩量止跌</b>，不是继续崩。</div>
<div class="grid">
<div class="k"><b>29.78</b><span>收盘 −0.83%</span></div>
<div class="k"><b>3.03亿</b><span>成交额 · 0.25倍</span></div>
<div class="k"><b>1.26%</b><span>换手（急跌时4.75%）</span></div>
<div class="k"><b>29.57</b><span>VWAP，收盘高0.72%</span></div>
<div class="k"><b>{pos20:.0f}%</b><span>20日区间位</span></div>
<div class="k"><b>−38.24%</b><span>60日跌幅</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>5-06 的高点是 56.20，之后月度高 50.95 → 54.75 → 51.64 → 50.59 → 38.10 → 38.55，60 日跌 38.24%，是这一批票里跌幅最大的之一。</p>
<p>11-05 冲到 38.01 收 37.75，11-06 −2.83%，然后 11-09 一根 −7.39%（9.56 亿）、11-10 −5.83%（12.37 亿，换手 4.75%）连续两根放量长阴，直接砸到 31.99，11-12 −4.44% 到 30.32，11-16 最低 29.06 收 29.91。</p>
<p>最近四天：11-17 +0.64%（2.95 亿）收 30.10、11-18 −0.23%（2.52 亿）收 30.03、今天 −0.83%（3.03 亿）收 29.78。<b>价格没有创新低，量能缩到急跌时的四分之一</b>。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(29.06):.1f}" x2="{W}" y2="{Y(29.06):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(29.06)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">前低 29.06</text>
<polyline points="{pts_}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。11-09、11-10 两根量柱是砸盘主力，之后量能断崖式萎缩，价格在低位横住——<b>这是典型的“杀完之后的喘息”</b>。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能路径：9.56 → 12.37 → 5.57 → 6.39 → 4.91 → 4.05 → 2.95 → 2.52 → 3.03，<b>从 12.37 亿缩到 2.5 亿，缩幅 80%</b>。急跌后缩量横盘，比放量阴跌健康得多，但只有“缩量 + 放量拉起”两步都完成，才算止跌确认。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>0.77亿 · 占25.4%</b></div>
<p class="small">开 29.80，9:31 摸 29.97 后回落，10:00 到 29.60。开盘冲一下就没力气，符合缩量特征。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>0.90亿 · 占29.9%</b></div>
<p class="small">29.60 → 29.52，11:14 探全天最低 29.15，离 29.06 只有 9 分钱，但没破。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>0.96亿 · 占31.6%</b></div>
<p class="small">29.50 → 29.73 逐级回升，午后是全天量能最大的一段，买盘在这里接的。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.34亿 · 占11.1%</b></div>
<p class="small">29.71 → 29.78 收盘，<b>收盘 29.78 高于均价 29.57，尾盘站在多方一侧</b>。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>29.78</td><td>贴住 MA5</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格低 {abs(dev5):.1f}%，几乎贴着</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>上方 5.4%</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>上方 11.1%，压力</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>上方 22.9%，中期压力</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>29.06–38.55 底部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>29.06–50.59 底部</td></tr>
</tbody></table>
<p class="small">均线仍是空头排列，但价格已经贴回 MA5（30.03），这是急跌后第一个转折迹象。上方 MA10 31.49、MA20 33.50 才是真正的阻力，中间隔着 5%–11%。</p>
<p class="small">相对强度分裂：5 日 −1.78% 对深证成指 −5.49%，跑赢 3.7 个点（止跌比大盘快）；10 日 −21.11% 对 −7.74%，跑输 13.4 个点；20 日 −14.87% 对 −6.82%，跑输 8 个点。<b>短周期修复、中周期重伤</b>，符合“刚止跌、还没修好”的状态。</p>
<p class="small">基本面口径：市盈率 12.82 倍、市净率 1.82，流通市值 241.56 亿、总市值 275.18 亿。钾肥资源股，估值是这批票里最便宜的，跌下来之后估值保护相对强。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>11-05 的 37.75 是顶分型，之后两根放量长阴构成下跌笔的主跌段，11-16 的 29.06 是这一段的最低。</p>
<p>11-16 低 29.06 → 11-17 高 30.48 收 30.10（收在前一日高点 30.33 之上），<b>底分型已经出现</b>；11-18、11-19 两根小阴属于回抽确认，最低只到 29.13，没破 29.06。</p>
<p>结论：底分型成立、回抽不破，这段下跌在结构上“暂停”了。要升级成反弹，需要一根放量阳线收上 30.48；跌破 29.06 则底分型作废。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（今日高 / 前高）</span><b>30.00 / 30.48</b></div>
<div class="lv"><span>压力二（MA5）</span><b>{ma5:.2f}</b></div>
<div class="lv"><span>压力三（11-13 高 / MA10）</span><b>30.85 / {ma10:.2f}</b></div>
<div class="lv"><span>压力四（MA20）</span><b>{ma20:.2f}</b></div>
<div class="lv"><span>支撑一（今日低）</span><b>29.13</b></div>
<div class="lv"><span>支撑二（140日低 / 底分型低点）</span><b>29.06</b></div>
<div class="lv"><span>支撑三（整数关）</span><b>29.00</b></div>
<p class="small">29.06 是这波下跌的底，也是 140 个交易日的最低，破了整个底分型作废；30.48 是 11-17 的反弹高点，站上才算反弹启动。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>放量收上 30.48，成交额回到 5 亿以上 → 反弹启动，第一目标 31.49（MA10），过了看 33.50（MA20）。这是目前最值得等的一种。</p>
<p><span class="tag">基准</span>29.1–30.5 之间继续缩量横 3–5 天，量能 2–4 亿 → 磨底，等放量方向选择，不动。</p>
<p><span class="tag">偏弱</span>跌破 29.06 且收在其下 → 底分型作废，下一档 28.5、28.0（整数关与心理位）。</p>
<p class="small">按现有证据（量能缩 80%、收盘高于 VWAP、底分型已现且回抽不破 29.06、5 日跑赢大盘、PE 仅 12.8 倍），<b>基准与偏强略占优，这是这轮问的几只票里唯一“结构上出现止跌信号”的一只</b>。但要注意：它只是止跌，不是反转，MA20 还在 33.50 上方压着。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（顶底分型/下跌笔）；⑤相对深证成指强度（深市主板）。流通市值 241.56 亿、总市值 275.18 亿。</p>
<p class="small">缺口：个股主力资金净额、钾肥板块当日表现，东财接口取数失败，标为<b>暂无</b>。分时数据因同花顺接口 502，改用腾讯分钟线（累计量额差分还原，四段占比与 VWAP 以全天 3.03 亿为基数），精度略低于逐笔口径。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn 与 web.ifzq.gtimg.cn（11-19 收盘及分钟线）、同花顺 d.10jqka.com.cn（日线 140 根）。</div>
</body></html>"""

open("亚钾国际走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} pos {pos20:.0f}/{pos60:.0f}")
