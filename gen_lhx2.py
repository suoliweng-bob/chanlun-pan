import re

raw = re.search(r'"data":"([^"]+)"', open("_lhx.js", encoding="utf-8").read()).group(1).split(";")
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
<h1>利和兴 301013 · 双顶没过去，最大量砸了回来</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 23.97 元</div>

<div class="hero">
<div class="verdict">21.93 起来的反弹，今天用 9.74 亿（1.5 倍量、换手 21%）第三次冲 25.7 一带，还是没过 11-18 的 25.86，收 23.97、低于均价 1.85%——反弹中继失败的概率大于突破。</div>
<div class="grid">
<div class="k"><b>23.97</b><span>收盘 −0.70%</span></div>
<div class="k"><b>9.74亿</b><span>成交额 · 本轮最大</span></div>
<div class="k"><b>21.08%</b><span>换手（前日14.12%）</span></div>
<div class="k"><b>24.42</b><span>VWAP，收盘低1.85%</span></div>
<div class="k"><b>{pos20:.0f}%</b><span>20日区间位</span></div>
<div class="k"><b>−42.94%</b><span>60日跌幅</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>这是一只从高位一路砍下来的票：6-25 见 86.79，之后月度高点是 76.18 → 51.00 → 41.41 → 34.13 → 27.49，<b>五个月一级一级往下削</b>，60 日跌 42.94%，140 个交易日最低 21.93 出现在 11-17。</p>
<p>11-16 一根 −8.10%（2.84 亿）砸到 22.49；11-17 开 22.47、最低 21.93，拉回收 23.42（4.61 亿、换手 10.37%），是这波反弹的起点；11-18 冲到 25.86 收 24.14（6.49 亿、换手 14.12%）。</p>
<p>今天开 23.76，9:33 冲到 25.75（分时最高 25.69），10:24 就回落到 23.70，之后一整天在 23.9–24.9 之间震荡，收 23.97。成交额 9.74 亿<b>是本轮反弹最大的一天</b>，换手 21.08%。</p>
</div>

<h2>二、图形与量能</h2>
<div class="card">
<svg viewBox="0 0 {W} {H}" width="100%" height="132" role="img" aria-label="近12日收盘与成交额">
<line x1="0" y1="{Y(25.86):.1f}" x2="{W}" y2="{Y(25.86):.1f}" stroke="#b23a2e" stroke-dasharray="3,3" stroke-width=".8" opacity=".55"/>
<text x="{W-4}" y="{Y(25.86)-3:.1f}" font-size="7.5" fill="#b23a2e" text-anchor="end">双顶 25.86</text>
<polyline points="{pts}" fill="none" stroke="#333" stroke-width="1.3"/>
{"".join(bars)}
{labels}
</svg>
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。注意今天这根量柱：本轮反弹以来最高，价格却是根几乎平收的阴线，<b>放量滞涨 = 有人在高位出货</b>。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">量能路径 4.61 → 6.49 → 9.74，三天连续放大，价格却是 23.42 → 24.14 → 23.97，<b>量在涨、价在滞</b>。这在反弹段里是最典型的衰竭信号。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>3.42亿 · 占34.6%</b></div>
<p class="small">9:33 冲到 25.69，10:24 就砸回 23.70，半小时内 2 元的振幅。这一段是全天主战场，结果是空方赢。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>3.14亿 · 占31.8%</b></div>
<p class="small">23.70 反弹到 24.78，11:30 收 24.59，一度像是修复回来了。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>2.32亿 · 占23.5%</b></div>
<p class="small">24.37 → 23.99 一路下台阶，最高只到 24.86，再没挑战上午高点。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>0.90亿 · 占9.1%</b></div>
<p class="small">23.99 → 23.96 收 23.97，尾盘量缩到全天最低，收盘低于均价 1.85%。<b>尾盘没人愿意接。</b></p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>23.97</td><td>勉强站上 MA5</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>价格高 +{dev5:.1f}%，一线之隔</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>上方 2.8%，压力</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>上方 {abs(dev20):.1f}%，压力</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>远在上方</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>远在上方</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>21.93–28.35 中下部</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>21.93–42.99 底部</td></tr>
</tbody></table>
<p class="small">均线仍是空头排列（MA5 &lt; MA10 &lt; MA20 &lt; MA60 &lt; MA120），价格只是刚贴回 MA5。10 日线 24.64、20 日线 25.02 就在头顶，<b>今天最高 25.75 正好卡在 MA20 上方被打回</b>，不是巧合。</p>
<p class="small">相对强度：10 日 −5.56% 对创业板指 −10.65%，跑赢 5.1 个点；5 日 −7.52% 对 −8.61%，基本同步；20 日 −12.87% 对 −11.00%，略跑输。<b>短周期还行、中周期没优势</b>，属于“跌得比大盘晚一点”，不是逆势走强。</p>
<p class="small">基本面口径：市盈率 −41.0（亏损）、市净率 8.87，流通市值 45.36 亿、总市值 56.03 亿，换手 21% 说明是纯情绪资金博弈的票，波动天然剧烈。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>大级别是从 86.79 下来的下跌趋势，一路没有一个中枢上移过。11-17 的 21.93 是本轮最低，可看作这波反弹的底分型起点。</p>
<p>21.93 → 25.86 → 23.60，低点在抬高（23.60 &gt; 23.08 &gt; 21.93），<b>反弹笔暂未被破坏</b>，但 25.75 / 25.86 两次上攻同一价位失败，构成双顶压制。</p>
<p>判定标准：明天收盘跌破 23.08（11-18 低点），反弹笔结束转为下跌；收盘站上 25.86，才算向上离开这段震荡。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（双顶）</span><b>25.75–25.86</b></div>
<div class="lv"><span>压力二（MA20 / MA10）</span><b>{ma20:.2f} / {ma10:.2f}</b></div>
<div class="lv"><span>压力三（11-11 收盘 / 11-12 高）</span><b>26.73 / 27.49</b></div>
<div class="lv"><span>支撑一（今日低）</span><b>23.60</b></div>
<div class="lv"><span>支撑二（11-18 低 / 反弹失效位）</span><b>23.08</b></div>
<div class="lv"><span>支撑三（反弹起点）</span><b>22.49 / 21.93</b></div>
<p class="small">上方 25.0–25.9 是 MA20 与双顶叠加的密集区，今天 9.74 亿就砸在这里；下方 23.08 是反弹的第二个低点，破了这波反弹等于没发生过。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明天缩量回踩 23.6 不破，之后再放量收上 25.86，量维持 8 亿以上 → 双顶变突破，目标 26.73、再看 27.49。需要连续两天站稳，单日不算。</p>
<p><span class="tag">基准</span>23.6–24.9 之间缩量磨 2–4 天，量回到 5 亿以下 → 反弹转横盘，等它自己选方向。</p>
<p><span class="tag">偏弱</span>收盘跌破 23.08 → 反弹笔结束，回 22.49，再破看 21.93（140 日最低）。这一档概率最高。</p>
<p class="small">按现有证据（放量滞涨、收盘低于均价 1.85%、双顶压制、MA10/MA20 盖顶、60 日 −42.94%、亏损基本面），偏弱与基准明显占优。唯一正面的是低点在抬高、10 日相对强度还有 5 个点，属于“跌势里的抵抗”，不是转势。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/反弹笔/双顶）；⑤相对创业板指强度。</p>
<p class="small">缺口：个股主力资金净额、消费电子/精密结构件板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。日高 25.75 来自腾讯日线，分时逐笔最高 25.69，差 0.06 元属分钟线采样误差。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("利和兴走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA10 {ma10:.2f} MA20 {ma20:.2f} dev5 {dev5:.1f} dev20 {dev20:.1f} pos {pos20:.0f}/{pos60:.0f}")
