import re

txt = open("_ndnr.js", encoding="utf-8").read()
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
    f"<td class='{'up' if chg[i]>=0 else 'dn'}'>{chg[i]:+.2f}%</td><td>{x['amt']:.2f}</td><td>{x['to']:.2f}%</td></tr>"
    for i, x in enumerate(last12))

html = f"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>国电南瑞 600406 走势技术分析 · 2026-11-19</title>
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
<h1>国电南瑞 600406 · 放量突破后缩量上台阶</h1>
<div class="sub">数据截至 2026-11-19 收盘｜腾讯实时 + 同花顺日线与分时｜价格 24.84 元</div>

<div class="hero">
<div class="verdict">11-16 一根 27 亿的巨量拔起来，之后三天量能一路缩、价格一路抬——这是抛压小、筹码锁得住的形态，不是出货。</div>
<div class="grid">
<div class="k"><b>24.84</b><span>收盘 +0.98%</span></div>
<div class="k"><b>14.80亿</b><span>成交额 · 三日递减</span></div>
<div class="k"><b>0.75%</b><span>换手（大盘股常态）</span></div>
<div class="k"><b>24.76</b><span>VWAP，收盘高0.32%</span></div>
<div class="k"><b>{pos20:.0f}%</b><span>20日区间位（新高）</span></div>
<div class="k"><b>+9.3pct</b><span>5日跑赢上证</span></div>
</div>
</div>

<h2>一、这几天到底发生了什么</h2>
<div class="card">
<p>10-30 探到 22.82，之后在 23.0–24.0 之间磨了两周，量能缩到 6–10 亿，属于没人管的横盘。</p>
<p>11-16 变盘：一根 +4.00% 的长阳，成交额从 6.38 亿直接放大到 <b>27.10 亿</b>（4.2 倍），换手 0.34%→1.41%，收 24.19，直接站上 24.00 的平台顶。这是真突破的量。</p>
<p>11-17 收 24.50（+1.28%，23.50 亿）、11-18 收 24.60（+0.41%，17.16 亿）、11-19 收 24.84（+0.98%，14.80 亿）。<b>三天量能 23.5→17.2→14.8 逐级递减，价格却连抬三个台阶</b>，今天还创了 60 日新高。</p>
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
<p class="small">近 12 个交易日收盘（折线）与成交额（柱）。11-16 那根量柱是明显的异动，后面三根递减但价格不跌，量价配合是健康的。</p>
<table><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>涨跌</th><th>额(亿)</th><th>换手</th></tr></thead>
<tbody>{tbl_rows}</tbody></table>
<p class="small">要留个心眼：缩量上涨在趋势里是好事，但也意味着<b>后续必须有新增量接力</b>，否则一旦回到 24.19 以下，这波突破就成了“一次性脉冲”。</p>
</div>

<h2>三、分时怎么走的（今天这 4 小时）</h2>
<div class="card">
<div class="lv"><span>09:30–10:00 开盘段</span><b>3.67亿 · 占24.2%</b></div>
<p class="small">低开 24.44（低于昨收 24.60），9:32 就拉到 24.88，随后稳住在 24.7 上方。低开高走，是被动抛压被迅速吃掉的走法。</p>
<div class="lv"><span>10:00–11:30 上午余段</span><b>4.44亿 · 占29.3%</b></div>
<p class="small">24.75→24.82，全程在 24.70–24.86 的窄区间横着，波动不到 0.16 元，典型的机构型走势：不拉、不砸、慢慢换手。</p>
<div class="lv"><span>13:00–14:30 午后</span><b>3.77亿 · 占24.9%</b></div>
<p class="small">24.84→24.72，14:30 前后小幅回压，最低 24.65，没有恐慌。</p>
<div class="lv"><span>14:30–15:00 尾盘</span><b>2.78亿 · 占18.3%</b></div>
<p class="small">尾盘从 24.68 拉回 24.84 收盘，收盘价高于全天均价 24.76，<b>尾盘是买方收的</b>。这一条比什么都实在。</p>
</div>

<h2>四、均线与结构</h2>
<div class="card">
<table><thead><tr><th>指标</th><th>数值</th><th>含义</th></tr></thead><tbody>
<tr><td>收盘</td><td>24.84</td><td>60日新高</td></tr>
<tr><td>MA5</td><td>{ma5:.2f}</td><td>支撑，价在其上 2.3%</td></tr>
<tr><td>MA10</td><td>{ma10:.2f}</td><td>支撑</td></tr>
<tr><td>MA20</td><td>{ma20:.2f}</td><td>支撑，多头排列</td></tr>
<tr><td>MA60</td><td>{ma60:.2f}</td><td>中期支撑，远在下方</td></tr>
<tr><td>MA120</td><td>{ma120:.2f}</td><td>年线级别，也已翻上</td></tr>
<tr><td>20日区间位</td><td>{pos20:.0f}%</td><td>顶部位置</td></tr>
<tr><td>60日区间位</td><td>{pos60:.0f}%</td><td>顶部位置</td></tr>
</tbody></table>
<p class="small">均线是标准多头排列（MA5 &gt; MA10 &gt; MA20 &gt; MA60），且收盘站在年线 MA120 上方，中期结构是这波里少见的完整上升形态。</p>
<p class="small">相对强度极强：5 日 +7.16% 对上证 −2.14%，10 日 +5.57% 对 −3.04%，20 日 +6.70% 对 −2.20%，<b>三个周期都跑赢 9 个百分点左右</b>。在这个普跌的市场里，这是资金明确抱团的方向（电网设备/特高压）。</p>
</div>

<h2>五、缠论视角（简化版）</h2>
<div class="card">
<p>10-30 的 22.82 是底分型，11-16 的巨量长阳是向上离开中枢的那一笔，中枢区间可划在 <b>23.00–24.00</b>。</p>
<p>11-17 回踩最低 24.19，正好踩在 11-16 长阳的收盘价上没破，属于离开后的第一次回抽确认，形态上接近第三类买点；今天继续向上，<b>尚未出现顶分型</b>，向上笔仍在延续。</p>
<p>这一笔的观察点是：只要不跌回 24.00 以下，结构就没坏；跌回中枢内部，则突破失效、回到震荡。</p>
</div>

<h2>六、关键价位</h2>
<div class="card">
<div class="lv"><span>压力一（今日高点 / 60日高）</span><b>24.90</b></div>
<div class="lv"><span>压力二（8月高点）</span><b>25.19</b></div>
<div class="lv"><span>压力三（4月高点）</span><b>26.51</b></div>
<div class="lv"><span>支撑一（今日低）</span><b>24.41</b></div>
<div class="lv"><span>支撑二（突破日收盘）</span><b>24.19</b></div>
<div class="lv"><span>支撑三（MA5 / 平台顶）</span><b>24.28 / 24.00</b></div>
<p class="small">上方 24.90–25.19 是一道密集的月线高点带，8 月在这里反复了整月；下方 24.19 是突破日收盘，破了才算突破失败。</p>
</div>

<h2>七、三种走法与对应动作</h2>
<div class="card">
<p><span class="tag">偏强</span>明天量能回到 18 亿以上并收在 24.90 上方 → 有效突破月线高点带，目标 25.19，再看 26.51。这是趋势延续的标准走法。</p>
<p><span class="tag">基准</span>在 24.41–24.90 横着缩量整固 2–4 天，回踩不破 MA5 → 属于突破后的正常消化，趋势票的常规节奏，观察等它自己选方向。</p>
<p><span class="tag">偏弱</span>放量跌破 24.41 并收在 24.19 下方 → 突破回抽失败，回看 24.00，再破看 23.70（MA20）。这一档意味着 11-16 那根长阳被否定。</p>
<p class="small">按现有证据（收盘高于 VWAP、尾盘拉回、缩量上涨、多头排列、相对强度 +9pct），偏强与基准的概率明显大于偏弱；主要风险是缩量到极致后没有新增资金接力。</p>
</div>

<h2>八、方法与数据缺口</h2>
<div class="card">
<p class="small">口径固定：①日线量价（12 日 K + 换手 + 成交额倍数）；②分时四段 + VWAP 偏离；③均线与区间位；④简化缠论（分型/中枢/离开段）；⑤相对上证指数强度。流通市值 1989 亿、总市值 1995 亿，市盈率 23.9 倍，属大盘蓝筹，换手 0.75% 是常态，不能按小盘股标准看。</p>
<p class="small">缺口：个股主力资金净额、电网设备板块当日表现，东财接口取数失败，标为<b>暂无</b>，不做推测。</p>
</div>

<div class="foot">仅为公开行情的技术面整理，不构成投资建议。价位是结构参照，不是买卖指令。<br>数据：腾讯 qt.gtimg.cn（11-19 收盘）、同花顺 d.10jqka.com.cn（日线 140 根、分时 268 分钟）。</div>
</body></html>"""

open("国电南瑞走势技术分析_2026-11-19.html", "w", encoding="utf-8").write(html)
print("ok", len(html), f"MA5 {ma5:.2f} MA20 {ma20:.2f} MA60 {ma60:.2f} pos20 {pos20:.0f} pos60 {pos60:.0f}")
