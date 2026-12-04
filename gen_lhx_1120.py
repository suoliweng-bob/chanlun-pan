# -*- coding: utf-8 -*-
html = """<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>利和兴 301013 · 2026-11-20 收盘技术解构</title>
<style>
*{margin:0;padding:0;box-sizing:border-box}
body{background:#f5f6f8;color:#1c2026;font:14px/1.62 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;padding:14px 12px 34px}
.wrap{max-width:520px;margin:0 auto}
.card{background:#fff;border-radius:10px;padding:14px 15px;margin-bottom:10px;box-shadow:0 1px 2px rgba(0,0,0,.05)}
h1{font-size:19px;font-weight:700;letter-spacing:.2px}
.sub{font-size:12px;color:#8a9099;margin-top:4px}
.px{display:flex;align-items:baseline;gap:10px;margin-top:10px;flex-wrap:wrap}
.big{font-size:30px;font-weight:700;color:#0f9d58;font-variant-numeric:tabular-nums}
.chg{font-size:14px;color:#0f9d58;font-weight:600}
.tag{font-size:11px;padding:2px 7px;border-radius:4px;background:#eef1f4;color:#5b626c}
.kv{display:flex;flex-wrap:wrap;gap:6px 14px;margin-top:11px;font-size:12px;color:#5b626c}
.kv b{color:#1c2026;font-weight:600;font-variant-numeric:tabular-nums}
h2{font-size:13px;font-weight:700;color:#111;margin-bottom:9px;display:flex;align-items:center;gap:6px}
h2 i{width:3px;height:13px;background:#2f6df6;border-radius:2px;display:inline-block}
.row{display:flex;justify-content:space-between;gap:10px;font-size:12.5px;padding:4px 0;border-bottom:1px dashed #eceef1}
.row:last-child{border-bottom:0}
.row span:first-child{color:#7a818b}
.row span:last-child{font-variant-numeric:tabular-nums;color:#1c2026;text-align:right}
p.t{font-size:13px;line-height:1.72;color:#33383f}
p.t+.t{margin-top:7px}
b.n{font-variant-numeric:tabular-nums}
.hl{color:#0f9d58;font-weight:700}
.up{color:#c8372d;font-weight:700}
.bar{height:6px;background:#eceef1;border-radius:3px;margin-top:8px;overflow:hidden}
.bar i{display:block;height:100%;background:#2f6df6;border-radius:3px}
.qt{font-size:12px;color:#8a9099;margin-top:5px}
.seg{font-size:11.5px;color:#5b626c;margin-top:7px}
.lv{display:grid;grid-template-columns:1fr 1fr;gap:7px;margin-top:2px}
.lv div{background:#f7f8fa;border-radius:7px;padding:8px 9px;font-size:12px}
.lv em{display:block;font-size:10.5px;color:#8a9099;font-style:normal;margin-bottom:2px}
.lv b{font-size:14px;font-variant-numeric:tabular-nums}
.sc{margin-top:9px;font-size:12.5px;line-height:1.7}
.sc p{padding:5px 0;border-top:1px dashed #eceef1}
.sc p:first-child{border-top:0}
.sc em{font-style:normal;font-weight:700;margin-right:6px}
.foot{font-size:11px;line-height:1.72;color:#8a9099;padding:0 3px}
</style></head><body><div class="wrap">

<div class="card">
<h1>利和兴 301013 · 收盘技术解构</h1>
<div class="sub">2026-11-20（五）收盘 · 数据源：腾讯行情 + 同花顺日线 · 盘中实时对齐 15:00</div>
<div class="px"><span class="big">21.91</span><span class="chg">−2.06　−8.59%</span><span class="tag">创业板</span><span class="tag">换手 16.4%</span></div>
<div class="kv">
<span>开 <b>23.00</b></span><span>高 <b>24.61</b></span><span>低 <b>21.88</b></span>
<span>成交额 <b>7.24 亿</b></span><span>量比 <b>1.40</b></span><span>VWAP <b>23.31</b></span>
</div>
</div>

<div class="card">
<h2><i></i>结论（三层，先看这段）</h2>
<p class="t"><b>客观事实：</b>低开 23.00，9:43 冲 24.61，午后逐级下滑，14:30 后破 22.49、尾盘探 <b class="n">21.88</b>，收 21.91，全天单边走弱，收盘价低于 VWAP 23.31 达 <b class="n">6.0%</b>。成交 7.24 亿，比昨日 9.74 亿缩 26%，换手仍高达 16.4%。</p>
<p class="t"><b>结构结论：</b>昨日“放量滞涨 + 25.86/25.75 双顶未破”的剧本今天完整兑现，并且比预期更狠——不是回到 23 一线震荡，而是直接跌穿昨日低点 23.60、11-16 低点 22.49，以及 11-17 的 21.93 背驰低点。三个支撑一天内全部失守，日线由“下跌中继反抽”改判为“下跌笔延伸”。</p>
<p class="t"><b>盘面性质：</b>缩量阴跌 + 尾盘加速，13:00 之后成交 2.31 亿（占全天 32%），14:30–15:00 最后一小时 1.03 亿里几乎全是卖盘推进，没有承接盘。这不是恐慌性放量杀跌，而是“没人接、卖方排队砸”，比放量下跌更难判断底部。</p>
</div>

<div class="card">
<h2><i></i>① 日线量价（12 日）</h2>
<div class="row"><span>11-05</span><span>25.38　+2.75%　4.53 亿</span></div>
<div class="row"><span>11-06</span><span>24.38　−3.94%　3.20 亿</span></div>
<div class="row"><span>11-09 / 11-10</span><span>24.80 / 25.66　量 2.44 / 2.46 亿</span></div>
<div class="row"><span>11-11</span><span>26.73　+4.17%　3.48 亿</span></div>
<div class="row"><span>11-12 / 11-13</span><span>25.92 / 24.69　高 27.49 后两连阴</span></div>
<div class="row"><span>11-16</span><span>22.69　−8.10%　2.84 亿　低 22.49</span></div>
<div class="row"><span>11-17</span><span>23.42　+3.22%　4.61 亿　低 21.93</span></div>
<div class="row"><span>11-18</span><span>24.14　+3.07%　6.49 亿　高 25.86</span></div>
<div class="row"><span>11-19</span><span>23.97　−0.70%　9.74 亿　高 25.75</span></div>
<div class="row"><span>11-20</span><span>21.91　−8.59%　7.24 亿　低 21.88</span></div>
<p class="t" style="margin-top:9px">三日成交 6.49 → 9.74 → 7.24 亿，价格 24.14 → 23.97 → 21.91：<b>放量滞涨两天，第三天用 7 亿把 16% 换手砸成 −8.59%</b>。两天累计 16.2 亿的筹码在 23.9–24.1 一带换手，今天全部变成套牢盘，明日的反弹首先要消化这堆筹码。</p>
</div>

<div class="card">
<h2><i></i>② 分时四段（成交额占比）</h2>
<div class="row"><span>09:30–10:00</span><span>3.07 亿　42.4%　高 24.50 / 低 23.00</span></div>
<div class="row"><span>10:00–11:30</span><span>1.78 亿　24.6%　高 23.88 / 低 22.96</span></div>
<div class="row"><span>13:00–14:30</span><span>1.28 亿　17.7%　高 23.81 / 低 22.57</span></div>
<div class="row"><span>14:30–15:00</span><span>1.03 亿　14.2%　高 22.75 / 低 21.90</span></div>
<p class="t" style="margin-top:9px">冲高点位全部出现在上午（9:43 的 24.61、11:27 的 23.88），下午四次反抽高点 23.81 → 22.75 → 逐步下移，<b>每一段的反抽高度都在系统性降低</b>，是典型的“反弹逐级衰竭”分时结构。尾盘一小时低点打到 21.90–21.88 区间，收盘几乎贴着全天最低价。</p>
</div>

<div class="card">
<h2><i></i>③ VWAP 偏离（今日 & 昨日）</h2>
<div class="row"><span>今日 VWAP</span><span>23.31　收盘低 6.0%</span></div>
<div class="row"><span>昨日 VWAP</span><span>24.42　今日反抽最高 24.61（仅高出 0.8%）</span></div>
<p class="t" style="margin-top:9px">今天盘中最强一刻仅比昨日 VWAP 高 0.8%，随后全天在昨日均价下方运行，收盘落到今日均价下方 6%——<b>连续两天收盘价都低于当日均价</b>，意味着每个时点买入的平均成本都在亏，抛压只会层层累加。</p>
<div class="bar"><i style="width:94%"></i></div>
<div class="qt">价格在今日均价下方的幅度（越满越弱）：94% 分位</div>
</div>

<div class="card">
<h2><i></i>④ 均线位置与区间位</h2>
<div class="row"><span>MA5 / MA10</span><span>23.23 / 24.39　收盘低于两线</span></div>
<div class="row"><span>MA20 / MA60</span><span>24.71 / 31.93　空头排列</span></div>
<div class="row"><span>MA120</span><span>42.26　价格仅为年线的 51.8%</span></div>
<div class="row"><span>20 日区间位</span><span>21.88–28.01　现处 0.5%</span></div>
<div class="row"><span>60 日区间位</span><span>21.88–42.85　现处 0.2%</span></div>
<div class="row"><span>120 日区间位</span><span>21.88–86.79　现处 0.0%（区间新低）</span></div>
<p class="t" style="margin-top:9px">四条均线全部在上方，MA5 23.23 已经变成明天的第一道压力；120 日区间内 21.88 是历史最低点，<b>下方没有任何均线或区间位可以提供支撑</b>，只能靠整数位与筹码密集区。</p>
</div>

<div class="card">
<h2><i></i>⑤ 简化缠论结构</h2>
<p class="t"><b>日线笔：</b>11-12 顶 27.49 → 11-17 底 21.93 是下跌笔；11-18 顶 25.86 起的向上笔只有两根 K，今天低点 21.88 <b>已跌破该笔起点 21.93</b>，按笔的破坏规则，这根向上笔作废，走势重新归入 27.49 起的下跌笔延伸。</p>
<p class="t"><b>背驰判定（关键）：</b>11-17 的 21.93 曾出现“价格新低、DIF 抬高”的盘整背驰（DIF −3.10 → −2.04），是一买候选。今天新低 21.88、DIF 回落至 −1.95 但红柱从 0.29 缩到 0.17——<b>价格创新低而柱体同时在缩短</b>，背驰被破坏，一买失效。这是今天最重要的技术事实，比跌幅本身更重要。</p>
<p class="t"><b>中枢：</b>11-18 以来 21.88–25.86 的震荡在今天向下离开，中枢下移一个台阶，中轴从 24.4 下移到 23.3 附近；下一个中枢要等新的震荡区间长出来，目前处于“下跌离开段”，是最难猜底的位置。</p>
<p class="t"><b>MACD：</b>DIF −1.95 / DEA −2.12 / 柱 +0.17（前值 +0.29），红柱连续两日缩短、DIF 拐头向下，日线级别动能已经转弱，尚未进入绿柱加速区，真正的杀跌段可能还没走完。</p>
</div>

<div class="card">
<h2><i></i>⑥ 相对强度（对创业板指）</h2>
<div class="row"><span>今日</span><span>−8.59%　指数 −3.54%　跑输 5.0pct</span></div>
<div class="row"><span>近 5 日</span><span>约 −16.9%　指数约 −8.4%（同口径估算）</span></div>
<p class="t" style="margin-top:9px">早盘 9:44 时它还跑赢指数 3.5 个百分点，收盘变成跑输 5 个百分点——<b>一天之内相对强度反转 8.5 个点</b>，这是资金从“逆势做多”转为“顺势了结”的直接证据，也说明早盘的强势是主动买盘而非跟风。</p>
</div>

<div class="card">
<h2><i></i>⑦ 关键位</h2>
<div class="lv">
<div><em>压力 1</em><b>22.49</b>　11-16 低点，今日失守转压力</div>
<div><em>压力 2</em><b>23.23–23.31</b>　MA5 / 今日 VWAP 重合</div>
<div><em>压力 3</em><b>23.60 / 23.97</b>　昨日低点与收盘</div>
<div><em>支撑 1</em><b>21.88</b>　今日低点 · 120 日新低</div>
<div><em>支撑 2</em><b>21.00</b>　整数关口，无技术含义</div>
<div><em>失效位</em><b>21.88</b>　破则 120 日区间全无支撑</div>
</div>
<div class="sc">
<p><em>偏强（概率低）</em>明日平开以上、收复 22.49 并放量到 8 亿以上，只能视为“超跌反抽”，反弹目标 23.23–23.31 均线密集区，再上是 23.60。</p>
<p><em>基准</em>21.88–22.49 之间缩量横盘 2–3 天，用时间换空间，等新的中枢成形；这种走法不构成买点，只构成“不再加速下跌”的观察窗口。</p>
<p><em>偏弱</em>直接破 21.88 且量能维持在 6 亿以上，下方 120 日区间内没有支撑，只能看整数位 21.00、20.00，情绪化杀跌段一般会跌到前一轮起涨平台的 50% 位置附近。</p>
</div>
</div>

<div class="card">
<h2><i></i>方法与数据缺口</h2>
<p class="t">· 主力资金净额、龙虎榜、板块当日表现：<b>数据源今日不可用（东财接口 502）</b>，标暂无，不做推测。</p>
<p class="t">· 分时最高 24.61 与分钟线采样 24.50 相差 0.11 元，属分钟采样误差；VWAP 用累计额／累计成交量还原，已交叉核对。</p>
<p class="t">· 缠论的笔与中枢为简化实现（合并 K 线 + 至少 4 根成笔 + 三段重叠取中枢），不是严格递归划分，级别判断带主观性。</p>
<p class="t">· 日线今日 bar 为收盘定格数据，已与同花顺日线库对齐；指数数据取创业板指实时收盘 2212.13。</p>
</div>

<div class="foot">
本页为公开行情数据的结构化整理与技术形态描述，<b>不构成投资建议，不指导实盘买卖</b>。短线交易波动剧烈，任何形态判断都可能失效，请自行承担决策风险。
</div>

</div></body></html>"""
open("利和兴走势技术分析_2026-11-20.html","w",encoding="utf-8").write(html)
print("written", len(html))
