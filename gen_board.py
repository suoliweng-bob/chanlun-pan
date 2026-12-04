rows = [
 dict(c="301013",n="利和兴",px="22.60",chg="+3.15%",amt="6.64",r="0.92",tr="16.0",vw="+3.1",ma5="23.21",ma20="24.49",ma60="31.60",p20="27",p60="9",d5="-0.4",d15="-7.6",rel="持平创业板",tag="观察"),
 dict(c="000893",n="亚钾国际",px="30.68",chg="+5.76%",amt="5.19",r="1.97",tr="2.1",vw="+1.6",ma5="29.92",ma20="32.95",ma60="38.04",p20="19",p60="8",d5="+2.6",d15="-12.3",rel="跑赢深成 3.8",tag="等回踩"),
 dict(c="002979",n="雷赛智能",px="45.52",chg="+9.55%",amt="8.45",r="1.49",tr="8.6",vw="+4.1",ma5="44.85",ma20="50.93",ma60="52.50",p20="26",p60="26",d5="-8.8",d15="-10.7",rel="跑赢深成 7.6",tag="观察"),
 dict(c="300118",n="东方日升",px="7.36",chg="+5.60%",amt="4.92",r="1.19",tr="7.5",vw="+3.8",ma5="7.42",ma20="8.63",ma60="8.90",p20="12",p60="12",d5="-11.3",d15="-4.9",rel="跑赢创业板 2.5",tag="观察"),
 dict(c="300855",n="图南股份",px="25.48",chg="+2.04%",amt="1.83",r="1.20",tr="2.5",vw="+1.9",ma5="26.37",ma20="28.64",ma60="31.81",p20="20",p60="11",d5="-6.9",d15="-15.2",rel="跑输创业板 1.0",tag="不碰"),
 dict(c="300047",n="天源迪科",px="7.71",chg="0.00%",amt="1.74",r="0.84",tr="4.0",vw="+2.3",ma5="8.15",ma20="8.27",ma60="8.82",p20="25",p60="18",d5="-6.1",d15="-6.2",rel="跑输创业板 3.1",tag="观察"),
 dict(c="600406",n="国电南瑞",px="24.92",chg="-0.08%",amt="15.29",r="0.86",tr="0.8",vw="+0.9",ma5="24.76",ma20="23.82",ma60="22.98",p20="99",p60="99",d5="+3.0",d15="+5.9",rel="跑输上证 0.2",tag="持"),
 dict(c="301095",n="广立微",px="59.35",chg="+1.45%",amt="13.64",r="0.97",tr="13.9",vw="+5.9",ma5="56.28",ma20="55.39",ma60="64.92",p20="56",p60="32",d5="+13.0",d15="+9.4",rel="跑输创业板 1.6",tag="观察"),
]
def trow(r, cls):
    return f'''<tr class="{cls}"><td class="nm">{r['n']}<span class="cd">{r['c']}</span></td><td class="num">{r['px']}</td><td class="num {'up' if r['chg'].startswith('+') else ('dn' if r['chg'].startswith('-') else '')} chg">{r['chg']}</td><td class="num">{r['amt']}</td><td class="num">{r['r']}</td><td class="num">{r['tr']}</td><td class="num">{r['vw']}</td><td class="num">{r['p20']}/{r['p60']}</td><td class="num">{r['d5']}</td><td class="num">{r['d15']}</td><td class="rel">{r['rel']}</td><td class="concl">{r['tag']}</td></tr>'''

five = "".join(trow(r,"hold") for r in rows[:5])
extra = "".join(trow(r,"watch") for r in rows[5:])

html = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>任务股票池收盘看板 · 2026-11-23</title>
<style>
*{{margin:0;padding:0;box-sizing:border-box}}
body{{background:#f5f6f8;color:#1c2026;font:13px/1.6 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;padding:12px 10px 30px}}
.wrap{{max-width:520px;margin:0 auto}}
.card{{background:#fff;border-radius:10px;padding:13px 13px;margin-bottom:10px;box-shadow:0 1px 2px rgba(0,0,0,.05);overflow:hidden}}
h1{{font-size:18px;font-weight:700}}
.sub{{font-size:11.5px;color:#8a9099;margin-top:3px}}
h2{{font-size:12.5px;font-weight:700;margin-bottom:8px;display:flex;align-items:center;gap:6px}}
h2 i{{width:3px;height:12px;background:#2f6df6;border-radius:2px;display:inline-block}}
.idx{{display:flex;gap:8px;flex-wrap:wrap;margin-top:9px;font-size:12px}}
.idx div{{background:#f4f5f7;border-radius:6px;padding:5px 9px;color:#111;font-weight:700;font-variant-numeric:tabular-nums}}
.idx em{{font-style:normal;font-size:10.5px;color:#7a818b;font-weight:400;display:block}}
table{{width:100%;border-collapse:collapse;table-layout:fixed;font-size:11.5px}}
colgroup col{{}}
th{{font-size:10.5px;color:#8a9099;font-weight:600;text-align:right;padding:4px 3px 5px;border-bottom:1px solid #eceef1}}
th.nm{{text-align:left}}
td{{padding:6px 3px;border-bottom:1px dashed #f0f2f5;text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}}
td.nm{{text-align:left;font-weight:700}}
td.nm .cd{{display:block;font-size:9.5px;color:#a7adb6;font-weight:400}}
tr.hold td.nm{{color:#c8372d}}
tr.watch td.nm{{color:#2f6df6}}
td.up{{color:#c8372d}} td.dn{{color:#0f9d58}}
td.chg{{font-weight:700}}
td.rel{{text-align:right;font-size:10.5px;color:#7a818b;white-space:normal}}
td.concl{{text-align:center;font-size:11px;font-weight:700}}
tr.hold td.concl{{color:#c8372d}}
tr.watch td.concl{{color:#2f6df6}}
p.t{{font-size:12.5px;line-height:1.72;color:#33383f}}
p.t+p.t{{margin-top:6px}}
.sec{{background:#f7efdf;border-radius:6px;padding:6px 9px;font-size:11.5px;color:#7a5a14;margin-top:8px}}
.risk{{font-size:11px;line-height:1.7;color:#8a9099;padding:0 3px}}
.lg{{font-size:10.5px;color:#8a9099;margin-top:7px;display:flex;gap:10px;flex-wrap:wrap}}
.lg b{{font-weight:700}}
.hb{{color:#c8372d}} .zb{{color:#2f6df6}} .bk{{background:#f7efdf;color:#7a5a14;padding:1px 5px;border-radius:3px}}
</style></head><body><div class="wrap">

<div class="card">
<h1>任务股票池 · 收盘看板</h1>
<div class="sub">2026-11-23（一）收盘 · 数据：腾讯行情 + 同花顺日线 · 五票取自盘中/复盘各档 query</div>
<div class="idx">
<div><em>上证指数</em>3538.95　+0.15%</div>
<div><em>深证成指</em>10454.37　+1.93%</div>
<div><em>创业板指</em>2280.20　+3.08%</div>
</div>
<div class="sec">今天是普涨修复日，创业板 +3.08% 领涨。五票全部收红，其中雷赛 +9.55%、亚钾 +5.76%、东方日升 +5.60% 明显放量反包，是全天最强的一组；池外个股分化，国电南瑞高位滞涨、天源迪科平收。</div>
</div>

<div class="card">
<h2><i></i>五票矩阵（任务池）</h2>
<table>
<colgroup><col style="width:17%"><col style="width:10%"><col style="width:11%"><col style="width:9%"><col style="width:8%"><col style="width:8%"><col style="width:8%"><col style="width:9%"><col style="width:8%"><col style="width:8%"><col style="width:8%"></colgroup>
<thead><tr><th class="nm">标的</th><th>收盘</th><th>涨跌</th><th>额亿</th><th>额比</th><th>换手</th><th>VWAP偏离</th><th>20/60位</th><th>5日</th><th>15日</th><th>结论</th></tr></thead>
<tbody>
{five}
</tbody></table>
<div class="lg"><span><b class="hb">红加粗</b>=任务池五票</span><span><b class="zb">蓝</b>=池外观察</span><span><b>近黑粗</b>=指数</span><span><span class="bk">棕底</span>=板块/环境</span></div>
</div>

<div class="card">
<h2><i></i>逐只一句话（五票）</h2>
<p class="t"><b>利和兴 301013 · 22.60（+3.15%）</b> 额 6.64 亿、换手 16%，VWAP 21.93、收盘高出 3.1%，20 日区间位 27%。周五 −8.59% 之后的长下影反抽，20.76 的承接有效，但 MA5 23.21 仍是第一道压力；15 日 −7.6% 说明趋势没修复。<b>不破 20.76 只能算止跌，不算反转。</b></p>
<p class="t"><b>亚钾国际 000893 · 30.68（+5.76%）</b> 额 5.19 亿、放量 1.97 倍、换手仅 2.1%，站上 MA5 29.92，VWAP 30.20。这是五票里唯一“放量站上短均线”的，60 日区间位仍只有 8%，属于底部区域的第一根反包阳线。<b>回踩 30.20 不破可继续看，破 29.01（周五收盘）则反包失败。</b></p>
<p class="t"><b>雷赛智能 002979 · 45.52（+9.55%）</b> 低点 40.41 到收盘涨 12.6%，额 8.45 亿放量 1.49 倍、换手 8.6%，跑赢深成指 7.6 个点，是全天最强。但 20 日区间位只有 26%，MA20 50.93 还在上方 12%，5 日仍 −8.8%。<b>这种单日 9.5% 的反抽，次日追进的容错率很低。</b></p>
<p class="t"><b>东方日升 300118 · 7.36（+5.60%）</b> 低 6.75 创 140 日新低后反包，收盘高出 VWAP 3.8%，额 4.92 亿仅较昨日增 19%。<b>缩量修复，最高 7.42 正好压在 MA5，明天必须先过这条线。</b></p>
<p class="t"><b>图南股份 300855 · 25.48（+2.04%）</b> 额 1.83 亿、换手 2.5%，是五票里量能和弹性都最弱的，跑输创业板 1.0 个点，15 日 −15.2%。<b>缩量跟随，不碰。</b></p>
</div>

<div class="card">
<h2><i></i>池外三只（近期你单独问过）</h2>
<table>
<colgroup><col style="width:17%"><col style="width:10%"><col style="width:11%"><col style="width:9%"><col style="width:8%"><col style="width:8%"><col style="width:8%"><col style="width:9%"><col style="width:8%"><col style="width:8%"><col style="width:8%"></colgroup>
<thead><tr><th class="nm">标的</th><th>收盘</th><th>涨跌</th><th>额亿</th><th>额比</th><th>换手</th><th>VWAP偏离</th><th>20/60位</th><th>5日</th><th>15日</th><th>结论</th></tr></thead>
<tbody>
{extra}
</tbody></table>
<p class="t" style="margin-top:9px"><b>国电南瑞 600406 · 24.92（−0.08%）</b> 20/60 日区间位双 99%，是全池位置最高的票，今天量缩到 0.86 倍却收在平盘，属于高位滞涨。上周五五连阳后第一根小阴，<b>跌破 24.38 才算趋势转折，否则只是休整</b>，持有不动。</p>
<p class="t"><b>广立微 301095 · 59.35（+1.45%）</b> 全天振幅 13.9%（52.76–60.09），额 13.64 亿、换手 13.9%，VWAP 56.06、收盘高出 5.9%。<b>两天巨量换手但价格原地，是高位多空拉锯，60.09 与 52.76 谁破谁定方向。</b></p>
<p class="t"><b>天源迪科 300047 · 7.71（0.00%）</b> 振幅 7.3%（7.27–7.81）却收平，量缩到 0.84 倍，VWAP 7.54。<b>典型的多空抵消、无方向，等它自己选。</b></p>
</div>

<div class="card">
<h2><i></i>明日最该盯的四个价位</h2>
<p class="t">· <b class="hb">雷赛智能 45.71</b>：今日最高，过了才算反抽升级，否则 40.41 会被回测。</p>
<p class="t">· <b class="hb">亚钾国际 30.76 / 29.01</b>：上破跟、下破撤，中间不动。</p>
<p class="t">· <b class="hb">利和兴 20.76</b>：五票里唯一还没脱离失效位的票，破了这轮反抽全部作废。</p>
<p class="t">· <b class="zb">广立微 60.09 / 52.76</b>、<b class="zb">东方日升 7.42</b>：两个都是“贴着均线的单点压力”，一分不差的位置最容易失效也最容易被打回。</p>
<div class="sec">板块层面：今天创业板 +3.08%、深成 +1.93%、上证仅 +0.15%，是典型的小盘成长修复、权重滞涨结构。这种结构下反抽通常持续 2–3 日就会分化，<b>所以五票里我只会盯“放量站上短均线”的那一两只（亚钾、雷赛），其余按观察处理</b>。</div>
</div>

<div class="card">
<h2><i></i>口径与缺口</h2>
<p class="t">· 五票定义取自「A股盘中盯盘·开盘段/上午段/午后段/午后中段」「A股午间复盘」「A股收盘复盘总结」六档 query 内的统一口径：利和兴 301013、亚钾国际 000893、雷赛智能 002979、东方日升 300118、图南股份 300855。</p>
<p class="t">· 量比字段今日腾讯接口返回值异常（出现负值），已弃用，改用“今日额÷昨日额”的额比替代，不影响判断。</p>
<p class="t">· 主力资金净额、龙虎榜、板块资金流向：数据源今日不可用，标暂无，不做推测。</p>
<p class="t">· 表中“20/60 位”为 20 日与 60 日区间位（0%=区间底，100%=区间顶）；5 日/15 日为对应交易日收盘至今的涨跌幅。</p>
</div>

<div class="risk">本页为公开行情数据的结构化整理，<b>不构成投资建议，不指导实盘买卖</b>。短线波动剧烈，任何位置判断都可能失效。数据截至 2026-11-23 15:15。</div>

</div></body></html>"""
open("任务股票池看板_2026-11-23.html","w",encoding="utf-8").write(html)
print("ok", len(html))
