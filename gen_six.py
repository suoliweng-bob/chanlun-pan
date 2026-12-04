# -*- coding: utf-8 -*-
import json, os

d = json.load(open("/home/user/Doubao/chats/38454381042666754/_six.json"))
OUT = "/home/user/Doubao/chats/38454381042666754/个股日报/2026-11-23"
os.makedirs(OUT, exist_ok=True)

CSS = """*{margin:0;padding:0;box-sizing:border-box}
body{background:#f5f6f8;color:#1c2026;font:14px/1.62 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;padding:14px 12px 34px}
.wrap{max-width:520px;margin:0 auto}
.card{background:#fff;border-radius:10px;padding:14px 15px;margin-bottom:10px;box-shadow:0 1px 2px rgba(0,0,0,.05)}
h1{font-size:19px;font-weight:700}
.sub{font-size:12px;color:#8a9099;margin-top:4px}
.px{display:flex;align-items:baseline;gap:10px;margin-top:10px;flex-wrap:wrap}
.big{font-size:30px;font-weight:700;font-variant-numeric:tabular-nums}
.chg{font-size:14px;font-weight:600}
.tag{font-size:11px;padding:2px 7px;border-radius:4px;background:#eef1f4;color:#5b626c}
.kv{display:flex;flex-wrap:wrap;gap:6px 14px;margin-top:11px;font-size:12px;color:#5b626c}
.kv b{color:#1c2026;font-weight:600;font-variant-numeric:tabular-nums}
h2{font-size:13px;font-weight:700;margin-bottom:9px;display:flex;align-items:center;gap:6px}
h2 i{width:3px;height:13px;background:#2f6df6;border-radius:2px;display:inline-block}
.row{display:flex;justify-content:space-between;gap:10px;font-size:12.5px;padding:4px 0;border-bottom:1px dashed #eceef1}
.row:last-child{border-bottom:0}
.row span:first-child{color:#7a818b}
.row span:last-child{font-variant-numeric:tabular-nums;color:#1c2026;text-align:right}
p.t{font-size:13px;line-height:1.72;color:#33383f}
p.t+p.t{margin-top:7px}
.bar{height:6px;background:#eceef1;border-radius:3px;margin-top:8px;overflow:hidden}
.bar i{display:block;height:100%;background:#2f6df6;border-radius:3px}
.qt{font-size:12px;color:#8a9099;margin-top:5px}
.lv{display:grid;grid-template-columns:1fr 1fr;gap:7px}
.lv div{background:#f7f8fa;border-radius:7px;padding:8px 9px;font-size:12px}
.lv em{display:block;font-size:10.5px;color:#8a9099;font-style:normal;margin-bottom:2px}
.lv b{font-size:14px;font-variant-numeric:tabular-nums}
.sc{margin-top:9px;font-size:12.5px;line-height:1.7}
.sc p{padding:5px 0;border-top:1px dashed #eceef1}
.sc p:first-child{border-top:0}
.sc em{font-style:normal;font-weight:700;margin-right:6px}
.foot{font-size:11px;line-height:1.72;color:#8a9099;padding:0 3px}
.sec{background:#f7efdf;border-radius:6px;padding:6px 9px;font-size:11.5px;color:#7a5a14;margin-top:8px}"""

N = {
 "000893": dict(
  tone="up",
  concl=[
   "低开 29.59，9:30–10:00 一段就用 2.28 亿（占全天 43.9%）把价格拉到 30.54，午后 13 点后再创新高 30.76，收 30.68，成交 5.19 亿是昨日 2.63 亿的 1.97 倍，换手仅 2.12%，VWAP 30.19、收盘高出 1.63%。深成指当天 +1.93%，它跑赢 3.83 个百分点。",
   "这是五票里唯一“放量站上 MA5”的票：MA5 29.92 已经踩在脚下，MA10 30.39 就在头上 0.7%，20 日区间位只有 19%、60 日区间位只有 8%，位置仍在地板。日线形态从“阴跌缩量”改为“底部放量反包”。",
   "但量能要分层看：全天 5.19 亿里，开盘半小时占 43.9%，10 点以后到收盘只有 56%，说明这波是“竞价后集中买、后面持续承接”，不是一天的情绪爆发。这种结构比单根放量长阳更扎实。",
  ],
  chan="11-10 收 31.99 起的一笔下跌到 11-20 的 29.01（盘中低 28.85），今天 30.68 把这一笔的次级别反抽做成了向上笔的起点。背驰侧证：价格从 29.78 → 29.01 创新低，MACD 绿柱从 −0.29 收窄到 −0.15，柱体收缩明显，属有效弱背驰；但 DIF 仍在 −1.98 深水，笔还未确认结束。中枢方面 28.85–31.99 是新的震荡带，现价在中轴 30.4 下方一点、中枢内部，属于“中枢内向上笔”。与今日分时一致：早盘拉升成笔、午后创新高不是背离而是二波。",
  lv=[("压力 1","30.76","今日最高，也是笔的第一个端点"),
      ("压力 2","31.99","11-10 收盘，缺口上沿"),
      ("压力 3","32.95","MA20，中期均线压制"),
      ("支撑 1","30.19","今日 VWAP，多头成本线"),
      ("支撑 2","29.92","MA5，站上即确认短多"),
      ("失效位","29.01","上周五收盘，破则反包失败")],
  sc=[("偏强","明日站上 30.76 且量能维持 4 亿以上，看 31.99，越过才谈趋势修复。"),
      ("基准","30.19–30.76 之间横盘 2–3 天，把今天 5 亿的筹码换手掉，MA10 30.39 反复争夺。"),
      ("偏弱","回落跌破 30.19（VWAP）并失守 29.92，今天这根阳线就是单日脉冲，重回 29.01 测试。")],
  gaps=["换手仅 2.12%，流通盘大、筹码交换轻，量能放大主要来自大单而非散户，这一点无法用公开数据完全验证，标“暂无”。",
        "主力资金净额、板块资金流向：数据源不可用，暂无。"],
 ),
 "002979": dict(
  tone="up",
  concl=[
   "开 40.76，9:30 直接砸到 40.41（全天最低），随后单边上行，13:46 冲 45.71，收 45.52，全天振幅 12.76%。成交 8.45 亿是昨日的 1.49 倍，换手 8.63%，VWAP 43.72、收盘高出 4.12%。深成指 +1.93%，它跑赢 7.62 个百分点，是全天最强的一只。",
   "这是“深跌 12% 后的反包阳线”：上周五收 41.55，今天最低 40.41 再破一次，然后从低点拉起 12.6%。日线由“六连阴缩量阴跌”改为“长下影反包”，但均线仍是空头排列——MA5 44.85 刚站上，MA10 49.52、MA20 50.93 还在上方 9%–12%。",
   "盘面性质是“超跌反弹 + 情绪修复”，不是趋势反转。5 日仍 −8.8%、10 日 −13.8%，20 日区间位 26%，说明这波只是把上周的跌势踩住一脚。",
  ],
  chan="11-11 高点起的一笔下跌一直延伸到今天 40.41，笔未完成。背驰：价格从 44.40 → 41.55 → 40.41 连创新低，MACD 绿柱从 −1.16 收窄到 −1.02，柱体收缩但 DIF（−2.07）仍在深水，属弱背驰、非确认。中枢 40.41–45.71 是今天新生成的 5/30 分钟级区间，现价贴近上沿 45.71（今日高），属“中枢上沿震荡”。与今日分时一致：早盘破位后没有继续下跌，午后放量向上，构成次级别二买雏形，但缺一根回踩确认。",
  lv=[("压力 1","45.71","今日最高，中枢上沿"),
      ("压力 2","49.52","MA10，反抽第一道硬压"),
      ("压力 3","50.93","MA20，中期空头分界"),
      ("支撑 1","44.85","MA5，跌破则反包失效"),
      ("支撑 2","43.72","今日 VWAP"),
      ("失效位","40.41","今日低点，破则重回下跌")],
  sc=[("偏强","明日站稳 45.71 以上并放量到 9 亿，看 49.52；越过 50.93 才算趋势转折。"),
      ("基准","43.72–45.71 之间消化，回踩 44.85 不破算健康，属于反抽后的正常换手。"),
      ("偏弱","跌破 43.72 且量能萎缩到 5 亿以下，今天的长下影就是诱多，重回 40.41 测试。")],
  gaps=["单日振幅 12.76%，属高波动品种，任何位置判断的容错率都低；ATR5 口径未单独计算，暂无。",
        "主力资金净额、龙虎榜：数据源不可用，暂无。"],
 ),
 "300855": dict(
  tone="up",
  concl=[
   "开 24.47，9:36 探 24.24，午后 14:03 冲 25.76，收 25.48，振幅 7.09%。成交 1.83 亿（昨日的 1.20 倍）、换手 2.49%，VWAP 25.00、收盘高出 1.90%。创业板指 +3.08%，它 +2.04%，跑输 1.04 个百分点。",
   "五票里量能与弹性最弱的一只：全天只有 1.83 亿，13:00–14:30 一段占 39.4%，其余三段都不到 26%，是“午后一波拉、前后没接力”的结构。日线是缩量跟随阳线，MA5 26.37 还在上方 3.5%，20 日区间位 20%。",
   "盘面性质：超跌之后的被动跟随，没有独立驱动。10 日 −15.6% 是五票里最差，说明它跌得比板块更深、反弹也更弱。",
  ],
  chan="11-06 收 30.85 起的一笔下跌延续到 11-20 的 24.97（今日低 24.03），笔仍未完成。背驰：价格新低 24.03，MACD 绿柱从 −0.34 扩到 −0.37（没有收缩），<b>不构成背驰</b>，这是它比其他四只更弱的结构性原因。中枢 24.03–25.80 为今日新生成区间，现价在区间上沿附近，属“下跌笔内的次级别反抽”。与今日分时一致：低点在早盘、拉高在午后，尾盘回落 0.3 元，反抽力度递减。",
  lv=[("压力 1","25.80","今日最高，反抽第一道"),
      ("压力 2","26.37","MA5，必须站稳才算止跌"),
      ("压力 3","27.95","MA10"),
      ("支撑 1","25.00","今日 VWAP"),
      ("支撑 2","24.97","上周五收盘"),
      ("失效位","24.03","今日低点，破则无支撑")],
  sc=[("偏强","明日站上 25.80 且量能放大到 2.5 亿以上，看 26.37。"),
      ("基准","24.97–25.80 缩量横盘，量能不放大就不改变下跌笔的结构。"),
      ("偏弱","跌破 25.00（VWAP）并失守 24.97，今天这根阳线被吞，重回 24.03 测试。")],
  gaps=["流通盘与换手都偏小，量能指标（额比 1.20）意义有限；真实资金意图无法从公开数据判断，暂无。",
        "主力资金净额、板块资金流向：数据源不可用，暂无。"],
 ),
 "300047": dict(
  tone="flat",
  concl=[
   "开 7.56，10:50 探 7.28，14:03 冲 7.80，收 7.71，与上周五收盘价完全相同（0.00%），振幅 7.00%。成交 1.74 亿（昨日的 0.84 倍，缩量）、换手 3.97%，VWAP 7.53、收盘高出 2.33%。创业板指 +3.08%，它 0.00%，跑输 3.08 个百分点。",
   "这是“振幅 7% 却收平”的典型多空抵消：早盘两段（24.4% + 36.5%）把价格从 7.64 打到 7.28，午后一段（29.9%）又拉回 7.80，尾盘 7.71 收在开盘价附近。日线是缩量十字星，MA5 8.15 在上方 5.7%，20 日区间位 25%。",
   "盘面性质：无方向、无驱动的缩量整理。上周 11-18 那根 4.11 亿的放量长阳（收 8.76）已经被 11-19、11-20 两根阴线打回，假突破的定性没有改变。",
  ],
  chan="11-18 高点 8.76 起的下跌笔延续到 11-20，今天 7.71 没有创新低，笔处于“疑似结束但未确认”的状态。背驰：MACD 柱从 −0.01 走到 −0.04，DIF 与 DEA 在零轴附近黏合（−0.20/−0.16），<b>既不背驰也不加速</b>，属于典型的中阴阶段。中枢 7.27–7.81 为今日区间，现价在中轴 7.54 上方，属“中枢内震荡”。与今日分时一致：两段下杀、一段拉回，多空各打一拳，谁也没赢。",
  lv=[("压力 1","7.81","今日最高，中枢上沿"),
      ("压力 2","8.15","MA5"),
      ("压力 3","8.76","11-18 假突破高点"),
      ("支撑 1","7.53","今日 VWAP"),
      ("支撑 2","7.27","今日最低"),
      ("失效位","7.27","破了才进下跌延伸")],
  sc=[("偏强","明日站上 7.81 并放量到 2.5 亿以上，才算脱离中阴，看 8.15。"),
      ("基准","7.27–7.81 继续缩量横盘，中轴 7.54 反复，不构成任何动作。"),
      ("偏弱","跌破 7.53（VWAP）与 7.27，重回下跌笔，下一档看 7.00 整数。")],
  gaps=["收平但振幅 7%，说明分时波动与收盘价脱节，日内交易者最容易受伤；收盘价与上周五完全相同可能是尾盘对冲所致，无法验证。",
        "主力资金净额、龙虎榜：数据源不可用，暂无。"],
 ),
 "600406": dict(
  tone="flat",
  concl=[
   "开 24.81，9:35 探 24.45，此后全天在 24.65–24.92 之间抬升，尾盘 15:00 收在 24.92（与上周五 24.94 基本持平，−0.08%），振幅仅 2.09%。成交 15.29 亿（昨日的 0.86 倍，缩量）、换手 0.77%，VWAP 24.69、收盘高出 0.95%。上证指指 +0.15%，它跑输 0.23 个百分点。",
   "位置是全池最高的：20 日区间位 99%、60 日区间位 99%，价格贴在 20 日与 60 日区间顶 24.94 上，距 120 日高点 25.19 只差 1.1%。上周五连阳之后今天第一根小阴十字，量能缩到 0.86 倍，是“高位缩量滞涨”。",
   "盘面性质：健康的突破后休整，还是冲关失败的前兆，取决于 24.94 与 25.19 这两个位置。今天没有放量下跌，说明卖压不重；但也没有放量突破，说明买盘同样不强。",
  ],
  chan="11-13 低点 22.93 起的向上笔延续至今，今天 24.92 未创新高（上周五 24.94），笔仍在延续。MACD 柱 0.13 → 0.13，DIF 0.47、DEA 0.34，多头结构未破但动能持平，<b>出现“价平柱平”的钝化</b>。中枢 22.20–24.00（10 月中至 11 月中震荡带）已被向上离开，现价在中枢上方 3.8%，属“中枢上、离开段延伸”。与今日分时一致：全天窄幅抬升、尾盘收在最高，属于典型的机构做净值式走法，不是情绪驱动。",
  lv=[("压力 1","24.94","20/60 日区间顶，今日仍未突破"),
      ("压力 2","25.19","120 日区间最高，前高"),
      ("压力 3","26.00","整数关口"),
      ("支撑 1","24.76","MA5"),
      ("支撑 2","24.40","今日最低"),
      ("失效位","24.19","11-16 突破位，跌破即突破失败")],
  sc=[("偏强","明日放量突破 24.94 并站上 25.19，进入新价格区间，看 26.00。"),
      ("基准","24.40–24.94 之间继续缩量横盘，回踩 MA5 24.76 不破即健康，持有不动。"),
      ("偏弱","跌破 24.40 且量能放大，回到 24.19 做回抽确认；收在 24.00 以内才算突破失败。")],
  gaps=["换手仅 0.77%，筹码交换极轻，量能信号在大盘股里本就弱，额比 0.86 的解释力有限。",
        "主力资金净额、ETF 增量：数据源不可用，暂无。"],
 ),
 "301095": dict(
  tone="up",
  concl=[
   "开 57.02，10:53 砸到 52.76（−9.8%），14:01 反抽到 60.01，收 59.35（+1.45%），全天振幅 12.53%。成交 13.64 亿、换手 13.94%，VWAP 56.05、收盘高出 5.89%。创业板指 +3.08%，它只涨 1.45%，跑输 1.63 个百分点。",
   "这是连续第二天巨量宽幅震荡：上周五高 66.60、收 58.50；今天低 52.76、高 60.09、收 59.35。两天换手都在 13% 以上，成交 11.5 亿 / 13.6 亿，价格却原地（58.50 → 59.35），属于高位天量换手、多空僵持。",
   "盘面性质：分歧确认，不是反转确认。52.76 的承接有效、60.09 的抛压也有效，两个方向都没走通；而指数大涨 3% 它只涨 1.45%，资金层面的相对强度已经由强转弱。",
  ],
  chan="上周五 66.60 是向上笔的端点，今天 52.76 是向下笔的端点，价格回到中枢；MACD 柱从 0.84 扩到 1.02，日线动能反而在改善，形成“价格回落、指标抬升”的次级背驰迹象。中枢 50.01–66.60（20 日区间）中轴约 58.3，现价 59.35 略高于中轴，属“中枢内运行”。与今日分时一致：早盘杀跌是向下笔、午后拉升是向上笔，两笔都未越界，中枢延伸。",
  lv=[("压力 1","60.09","今日最高，也是 14:01 的反抽端点"),
      ("压力 2","61.58","上周五 VWAP，未收复"),
      ("压力 3","64.92","MA60，中期均线硬压"),
      ("支撑 1","56.28","MA5"),
      ("支撑 2","55.39","MA20"),
      ("失效位","52.76","今日低点，破则中枢下移")],
  sc=[("偏强","明日站上 60.09 并放量到 15 亿以上，看 61.58–64.92。"),
      ("基准","56.05–60.09 之间继续宽幅震荡，把这个区间的筹码换手完，中枢继续扩。"),
      ("偏弱","跌破 56.05（VWAP）后失守 55.39，重回 52.76 测试；破 52.76 则 66.60 成为本轮顶。")],
  gaps=["振幅 12.53%、换手 13.94%，属极高波动品种；ATR5 未单独计算，标暂无。",
        "主力资金净额、龙虎榜：数据源不可用，暂无。"],
 ),
}

def build(code, q):
    n = N[code]
    up = q['chg'] >= 0
    color = "#c8372d" if up else "#0f9d58"
    dev = (q['price']/q['vwap']-1)*100
    ma_rows = "".join([
        f'<div class="row"><span>MA5 / MA10</span><span>{q["ma5"]:.2f} / {q["ma10"]:.2f}　收盘{"高于" if q["price"]>q["ma5"] else "低于"} MA5 {(q["price"]/q["ma5"]-1)*100:+.1f}%</span></div>',
        f'<div class="row"><span>MA20 / MA60</span><span>{q["ma20"]:.2f} / {q["ma60"]:.2f}　{(q["price"]/q["ma20"]-1)*100:+.1f}% / {(q["price"]/q["ma60"]-1)*100:+.1f}%</span></div>',
        f'<div class="row"><span>MA120</span><span>{q["ma120"]:.2f}　{(q["price"]/q["ma120"]-1)*100:+.1f}%</span></div>',
        f'<div class="row"><span>20 日区间位</span><span>{q["r20l"]:.2f}–{q["r20h"]:.2f}　现处 {q["pos20"]:.1f}%</span></div>',
        f'<div class="row"><span>60 日区间位</span><span>{q["r60l"]:.2f}–{q["r60h"]:.2f}　现处 {q["pos60"]:.1f}%</span></div>',
    ])
    bars_rows = "".join(
        f'<div class="row"><span>{b[0][4:6]}-{b[0][6:8]}</span><span>{b[1]:.2f}　换手 {b[2]:.1f}%　{b[3]:.2f} 亿</span></div>'
        for b in q['bars'])
    seg_rows = "".join(
        f'<div class="row"><span>{s[0]}</span><span>{s[1]:.2f} 亿　{s[2]:.1f}%　高 {s[3]:.2f} / 低 {s[4]:.2f}</span></div>'
        for s in q['seg'])
    concl = "".join(f'<p class="t">{x}</p>' for x in n['concl'])
    lv = "".join(f'<div><em>{a}</em><b>{b}</b>　{c}</div>' for a, b, c in n['lv'])
    sc = "".join(f'<p><em>{a}</em>{b}</p>' for a, b in n['sc'])
    gaps = "".join(f'<p class="t">· {x}</p>' for x in n['gaps'])
    rel = q['chg'] - q['idx_chg']
    reltxt = f"跑赢 {rel:.2f}pct" if rel > 0 else f"跑输 {abs(rel):.2f}pct"
    barw = max(2, min(100, 50 + dev*6))
    html = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>{q['name']} {code} · 2026-11-23 收盘技术解构</title>
<style>{CSS}</style></head><body><div class="wrap">

<div class="card">
<h1>{q['name']} {code} · 收盘技术解构</h1>
<div class="sub">2026-11-23（一）收盘 · 数据源：腾讯行情 + 同花顺日线/分时</div>
<div class="px"><span class="big" style="color:{color}">{q['price']:.2f}</span>
<span class="chg" style="color:{color}">{q['chg']:+.2f}　{q['chgp']:+.2f}%</span>
<span class="tag">振幅 {q['amp']:.2f}%</span><span class="tag">换手 {q['turn']:.2f}%</span></div>
<div class="kv">
<span>开 <b>{q['open']:.2f}</b></span><span>高 <b>{q['high']:.2f}</b></span><span>低 <b>{q['low']:.2f}</b></span>
<span>成交额 <b>{q['amt']/1e8:.2f} 亿</b></span><span>额比 <b>{q['amt_ratio']:.2f}</b></span><span>VWAP <b>{q['vwap']:.2f}</b></span>
</div>
</div>

<div class="card">
<h2><i></i>结论（三层）</h2>
{concl}
</div>

<div class="card">
<h2><i></i>① 日线量价（12 日）</h2>
{bars_rows}
</div>

<div class="card">
<h2><i></i>② 分时四段</h2>
{seg_rows}
<p class="t" style="margin-top:9px">分钟采样最高 {q['hi_m']:.2f}（{q['hi_t']}）、最低 {q['lo_m']:.2f}（{q['lo_t']}）；与逐笔高低差属采样误差。</p>
</div>

<div class="card">
<h2><i></i>③ VWAP 偏离</h2>
<div class="row"><span>今日 VWAP</span><span>{q['vwap']:.2f}　收盘{dev:+.2f}%</span></div>
<div class="row"><span>开/收在均价</span><span>开 {q['open']:.2f} → 收 {q['price']:.2f}，日内成本抬升</span></div>
<p class="t" style="margin-top:9px">收盘{('高于' if dev>0 else '低于')}当日均价 {abs(dev):.2f}%，{('全天多数时间在均价上方运行，买盘占优。' if dev>0 else '全天多数时间在均价下方运行，抛压占优。')}</p>
<div class="bar"><i style="width:{barw:.0f}%"></i></div>
<div class="qt">偏离强度刻度（50% 为贴近均价）：{barw:.0f}% 分位</div>
</div>

<div class="card">
<h2><i></i>④ 均线位置与区间位</h2>
{ma_rows}
</div>

<div class="card">
<h2><i></i>⑤ 简化缠论</h2>
<p class="t">{n['chan']}</p>
</div>

<div class="card">
<h2><i></i>⑥ 相对强度</h2>
<div class="row"><span>今日</span><span>{q['chgp']:+.2f}%　{q['idx_name']} {q['idx_chg']:+.2f}%　{reltxt}</span></div>
<div class="row"><span>近 5 日</span><span>{q['c5']:+.2f}%（本票）　{q['idx_c5']:+.2f}%（指数）</span></div>
<div class="row"><span>近 10 日</span><span>{q['c10']:+.2f}%（本票）　{q['idx_c10']:+.2f}%（指数）</span></div>
</div>

<div class="card">
<h2><i></i>⑦ 关键位</h2>
<div class="lv">{lv}</div>
<div class="sc">{sc}</div>
</div>

<div class="card">
<h2><i></i>方法与数据缺口</h2>
{gaps}
<p class="t">· 缠论为简化实现：合并 K 线、至少 4 根成笔、三段重叠取中枢；背驰用 MACD 柱体收缩作简化判据，非严格递归。</p>
</div>

<div class="foot">本页为公开行情数据的结构化整理与技术形态描述，<b>不构成投资建议，不指导实盘买卖</b>。短线波动剧烈，请自行承担决策风险。</div>

</div></body></html>"""
    p = os.path.join(OUT, f"{q['name']}_2026-11-23.html")
    open(p, "w", encoding="utf-8").write(html)
    return p

for code, q in d.items():
    print(build(code, q))
