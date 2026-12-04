import re

txt = open("_dfrs.js", encoding="utf-8").read()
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
ma5, ma10, ma20, ma60, ma120 = ma(5), ma(10), ma(20), ma(60), ma(120)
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
<title>东方日升 300118 走势技术分析 · 2026-11-19</title>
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
<h1>东方日升 300118 · 七连阴，跌回起涨点</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 7.20 元</div>

<div class="hero">
<div class="verdict">11-06 那根 +15.26% 的暴涨已经被完全回吐并创出新低，七个交易日连阴，缩量阴跌、没有一根像样的反抽——这是退潮，不是洗盘。</div>
<div class="grid">
<div class="k"><b>7.20</b><span>收盘 −5.01%</span></div>
<div class="k"><b>3.94亿</b><span>成交额 · 四连降</span></div>
<div class="k"><b>5.80%</b><span>换手（峰值24.0%）</span></div>
<div class="k"><b>7.33</b><span>VWAP，收盘低1.80%</span></div>
<div class="k"><b>1%</b><span>20/60日区间位（最低）</span></div>
<div class="k"><b>−17.5pct</b><span>5日跑输创业板</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>11-03 到 11-10 是一段直线拉升：7.74 → 11.59，六天里 11-06 单日 +15.26%，成交额从 2.45 亿放到 22.37 亿，换手 24%，11-09 盘中最高 11.92。那几天的量能是 20–27 亿级别，情绪票的典型特征。</p>
<p>11-11 开始掉头，七个交易日：−6.73%、−9.90%、−6.57%、−8.79%、−3.98%、−4.89%、−5.01%。从 11.59 到 7.20，<b>跌掉 37.9%</b>，盘中从 11.92 到 7.17 跌了 39.8%，把整段拉升全部还回去还破了新低。</p>
<p>今天开 7.55（低开），9:30 的 7.55 就是全天最高点，之后一路阴跌，14:40 最低 7.18，收 7.20。全天没有一个像样的反抽，收盘比均价 7.33 还低 1.80%。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。量柱从左到右一路缩，价格一路下台阶——“缩量下跌”在下跌趋势里不是好事，它意味着没人接、也没有人急着砍，只能慢慢阴跌。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能路径：22.37 → 27.55 → 24.66 → 20.53 → 16.01 → 12.14 → 8.04 → 6.30 → 5.38 → 3.94，<b>连续四天递减</b>。缩量止跌需要“缩到极致后再放量拉起”，现在只有前半段，没有后半段。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>0.96亿 · 占23.8%</b></div>
<p class="small">低开 7.55 即最高，9:45 已跌到 7.44，10:00 7.42。开盘就是卖点，没有任何抢筹。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>1.27亿 · 占31.5%</b></div>
<p class="small">7.42→7.35，区间 7.29–7.47，反抽一次比一次低。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>1.02亿 · 占25.3%</b></div>
<p class="small">7.36→7.22，14:40 创出全天最低 7.18，也是 140 个交易日的最低。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.64亿 · 占15.9%</b></div>
<p class="small">7.23→7.21 收 7.20，尾盘没有承接，收盘低于均价 1.80%。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>7.20</td><td>140日新低</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格低于它 10.3%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>远在上方</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>远在上方</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>远在上方</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>年线也远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>区间最底部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>区间最底部</td></tr>
</tbody></table>
<p class="small">均线是深度空头排列，且价格与 MA5 的负偏离达到 10.3%，属于短线超跌状态——超跌会带来技术性反抽，但反抽不等于反转，均线全部在上方形成压力。</p>
<p class="small">相对强度：5 日 −26.08% 对创业板指 −8.61%，跑输 17.5 个百分点；10 日 −19.19% 对 −10.65%，跑输 8.5 个点。<b>这不是普跌拖累，是自己跌得比市场多一倍</b>，属于个股逻辑（光伏/异质结情绪退潮 + 亏损基本面，市盈率 −2.48）在杀，而不是大盘在杀。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>11-09 的 11.92 是顶分型，之后一路下跌，<b>至今没有出现底分型</b>，下跌笔仍在延续。</p>
<p>按简化口径，下跌段内部没有看到明确的减速与背驰（今天收盘仍低于均价、低点仍在刷新），所以现在既不是第一类买点，也不是第二类买点。</p>
<p>要谈结构修复，最低要求是：先出现底分型（不再创新低 + 收在前一日高点之上），再回抽不破新低。这两条现在一条都没有。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（今日高/昨收）</span><b>7.55–7.58</b></div>
<div class="lv"><span>压力二（VWAP）</span><b>7.33</b></div>
<div class="lv"><span>压力三（MA5）</span><b>8.03</b></div>
<div class="lv"><span>支撑一（140日新低）</span><b>7.17</b></div>
<div class="lv"><span>支撑二（整数关）</span><b>7.00</b></div>
<p class="small">7.17 是今天的最低点，也是 140 个交易日的最低点。这个位置一旦收盘跌破，就没有任何历史筹码可以参考，属于真空下跌。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">止跌</span>明日不再创新低，收回 7.33（VWAP）并站上 7.58，成交额放大到 5 亿以上 → 第一根技术性止跌信号，只代表反弹，压力看 8.03（MA5），不代表反转。</p>
<p><span class="tag">基准</span>7.00–7.35 低位缩量磨 2–5 天，量能掉到 3 亿以下 → 阴跌转横盘，等底分型，仍然不参与。</p>
<p><span class="tag">偏弱</span>跌破 7.17 且收在其下 → 新低延续，下一档只能看 7.00 整数关，破了进入真空区。</p>
<p class="small">按现有证据（七连阴、收盘低于均价、量能四连降无放量、深度空头排列、跑输指数 17 个点），偏弱与基准明显占优。真正值得等的是“缩量到极致 + 放量收回 7.58”这个组合，现在缺放量那一半。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/下跌笔）；⑤相对创业板指强度。流通市值 66.71 亿、总市值 82.08 亿，市盈率 −2.48（亏损）、市净率 1.14。</p>
<p class="small">缺口：个股主力资金净额、光伏板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("东方日升走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} pos {pos20:.0f}")
