package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * 本机战法选股（不依赖电脑端）：
 *  - 上午段 11:32 起跑一次「午间预览」，15:05 起跑一次「收盘定稿」（与回测口径一致）
 *  - 召回走 Universe（内置 π 候选 + 腾讯批量实时价，8.35.2 起；旧 AutoCand 仅兜底）
 *  - 现有结构档/加分 → 映射内置战法表（市场档×加分档）→ 净期望排序
 *  - 输出与电脑端 pick.json 完全同构，直接喂给 Data.applyPick 渲染
 *
 * 口径（与 tools/pick.py 一致）：
 *   净期望 = 格子先验（结构档×加分档查表）+ 位置修正（冲高 -0.30 / 超跌 +0.20）
 *   ≥0.30 才算达线；涨停/ST/成交额过小一律不入首选
 *   买点 T+1 开盘买、到期收盘卖；战法带跳空档的必须满足「次日低开≤X%」才买
 */
public class PickLocal {

    static final String K_JSON = "pick_local_json";   // 最近一次本机结果
    static final String K_KEYS = "pick_local_done";   // 已完成槽位 2026-11-28|op,am,rv,pm
    static final String K_REVIEW = "pick_review_json"; // 14:45 复核结果
    static final String K_TAC = "tactics_json";        // 6% 阈值：更新下来的战法表（覆盖内置）
    static final String K_TACV = "tactics_ver";        // 6% 阈值：表版本
    static final String K_TACS = "tactics_json_strict"; // 严格笔：更新下来的战法表（两套互不覆盖）
    static final String K_TACVS = "tactics_ver_strict"; // 严格笔：表版本
    // 10.7.32：op 从 931 提前到 926（集合竞价 9:25 已出开盘价，等到 931 已偏离开盘价 6 分钟）；
    // pm 从 1505 推到 1512（给东财收盘定稿留时间，15:05 常拿到 14:57 的数）
    static final int OP = 926, AM = 1132, RV = 1445, PM = 1512, OP_BAK = 935;
    // 8.45.0：扣分权重。risk 的单位是「净期望 / ATR%」，常见量级 0.1~0.4，
    // 所以 0.10 意味着扣 2 分 ≈ 让出 0.20 的 risk（ATR 3% 时约 0.6% 净期望）。
    static final double W_GB = 0.10;    // 态×档（GateB.score，0/-1/-2）
    static final double W_HB = 0.10;    // 实盘体检（healthScore，0/-2）   // 9:31 记开盘 / 11:32 预览 / 14:45 复核 / 15:05 定稿
    static final double ACT_ON_DEF = 0.30;             // 达线旧值（只作对照，实际用 actOn()）
    /** 8.22.0 门槛分设：严格笔 0.50、6% 阈值 0.30（Data.actOn 是百分整数，这里换回小数） */
    static double actOn() { return Data.actOn() / 100.0; }
    static final int PER_TAC = 6, TOTAL = 8;
    static final int IND_CAP = 2;                     // 同一细分行业最多 2 只（防一损俱损）

    static volatile boolean running = false;
    static volatile String stage = "";

    public static boolean isRunning() { return running; }
    public static String stage() { return stage; }

    static int hm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
    }

    static boolean tradeDay() {
        int wd = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK);
        return wd != 1 && wd != 7;
    }

    static boolean done(Context c, String slot) {
        String s = Store.prefs(c).getString(K_KEYS, "");
        return s.startsWith(Fmt.now().substring(0, 10) + "|") && s.contains(slot);
    }

    static void mark(Context c, String slot) {
        String day = Fmt.now().substring(0, 10);
        String old = Store.prefs(c).getString(K_KEYS, "");
        String keys = old.startsWith(day + "|") ? old.substring(day.length() + 1) : "";
        if (!keys.contains(slot)) keys = keys.isEmpty() ? slot : keys + "," + slot;
        Store.prefs(c).edit().putString(K_KEYS, day + "|" + keys).apply();
    }

    /** 后台每个 tick 调一次：到点且当天该槽位没跑过才跑 */
    public static void maybeRun(Context c) {
        if (running || !tradeDay()) return;
        int t = hm();
        if (t < OP) return;
        // 缺哪档先补哪档：手机睡着漏了 11:32，下午一进来先补 am（标「补算」），下一 tick 再走 14:45
        if (!done(c, "op")) {
            PickTrack.recordOpen(c);
            try { DragonLocal.exec(c); } catch (Throwable ignore) { }
            // 10.7.32：只有真的落了当日纸面记录才 mark；否则每 30 秒重试，到 9:35 还没落成就放弃并留痕
            if (DragonLocal.trackedToday(c) || t >= OP_BAK) mark(c, "op");
        }
        if (t < AM) return;
        if (!done(c, "am")) { run(c, "am"); return; }
        if (t < RV) return;
        if (!done(c, "rv")) { review(c); return; }
        if (t >= PM && !done(c, "pm")) run(c, "pm");
    }

    /** 用户手动重算（长按「战法」触发） */
    public static void force(Context c, Runnable done) {
        run(c, "man");
        if (done != null) done.run();
    }

    /** 当天有本机结果就直接套上去（优先于服务器 pick.json） */
    public static boolean applyIfToday(Context c) {
        try {
            String s = Store.prefs(c).getString(K_JSON, "");
            if (s == null || s.length() < 50) return false;
            JSONObject j = new JSONObject(s);
            if (!Fmt.now().substring(0, 10).equals(j.optString("day", ""))) return false;
            return Data.applyPick(s) != null;
        } catch (Throwable e) { return false; }
    }

    public static void run(final Context ctx, final String slot) {
        if (running) return;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try { build(ctx, slot); } catch (Throwable ignore) { }
                finally { running = false; stage = ""; }
            }
        }).start();
    }

    static void build(Context ctx, String slot) {
        // 8.32.2：后台直跑本类时没有页面先调 applyCache，这里自己把闸门灌上（缓存优先、内置兜底）
        try { WrSync.loadRegime(ctx); } catch (Throwable ignore) { }
        // 8.40.15：情绪冰点闸门要涨停数/最高连板，先把市场快照灌上（5 分钟缓存，不额外打请求）
        try { Data.loadMarket(ctx); } catch (Throwable ignore) { }
        if ("pm".equals(slot)) {
            try { PickTrack.settle(ctx); } catch (Throwable ignore) { }
            try { DragonLocal.settle(ctx); } catch (Throwable ignore) { }
        }
        try { GapLocal.tick(ctx, slot); } catch (Throwable ignore) { }
        stage = "取市场档";
        int mkt = MktEnv.mktBucket();
        if (mkt < 0) { Data.mktWarm(); mkt = MktEnv.mktBucket(); }
        if (mkt < 0) {
            // 8.9.40：不能 mark。mark 之后 maybeRun 今天不再重试，页面会把失败显示成「已完成」
            GapLocal.failDay(ctx, "沪深300 取不到，本轮未出结果（下一轮自动重试）");
            return;
        }
        double m20 = Data.MKTC != null ? Data.MKTC[2] / 10000.0 : 0;
        int st = StateTac.state(Data.MKTC);
        boolean obsOnly = StateTac.obs(st);              // 震荡·低波：只看不动
        double na = 0;
        try { na = Data.nas(); } catch (Throwable ignore) { }

        stage = "读战法表";
        // 8.42.0：战法库可逐条启停——一条都没开时今天必然无票，提前给出原因，别让它变成「扫完 0 只」
        if (!TacLib.anyOn(ctx)) {
            GapLocal.failDay(ctx, "战法库 15 格都没配战法，今日不出票（战法库页可逐格挑一条）");
            return;
        }
        List<double[]> tacs = new ArrayList<double[]>();   // mkt,blo,bhi,oo,hold,perday,avg,wr,pay,n,d_t,avg_1y
        for (String s : tacBody(ctx).split(";")) {
            if (s.isEmpty()) continue;
            String[] p = s.split(",");
            if (p.length < 10) continue;
            tacs.add(new double[]{num(p[0]), num(p[1]), num(p[2]), num(p[3]), num(p[4]),
                    num(p[5]), num(p[6]), num(p[7]), num(p[8]), num(p[9]),
                    p.length > 10 ? num(p[10]) : 0, p.length > 11 ? num(p[11]) : 0});
        }
        // 8.43.0：15 个槽位指针表，整个 build 只读一次 prefs（每只票都去读会拖慢全市场扫描）
        java.util.HashMap<String, String> tacPick = ctx == null ? null : TacLib.picks(ctx);
        // 8.43.0：证据线格均表，同样整个 build 只解析一次
        double[][][] tacGrid = ctx == null ? null : grid(ctx);

        stage = "全市场快照";
        // 8.35.2：主走 Universe（内置 π 候选 + 腾讯实时，手机端可用）；失败再回退旧 AutoCand
        List<String[]> cand;
        try {
            cand = Universe.pool(ctx);
        } catch (Exception ePool) {
            cand = AutoCand.pool(ctx);
        }

        stage = "逐票算结构/加分";
        List<JSONObject> picks = new ArrayList<JSONObject>();
        List<Double> risks = new ArrayList<Double>();
        HashMap<String, Integer> perTac = new HashMap<String, Integer>();
        HashMap<String, Integer> indCnt = new HashMap<String, Integer>();
        HashMap<String, double[]> H = healthStats(ctx);          // 已结算样本的档位体检
        int nSkip = 0, nNoTac = 0;
        int nBroke = 0;                       // v7.53：现价已破日线ZD，剔除
        int nFarHit = 0;
        // T-115：每只候选的去向都要留一条痕。原来只数「破位/距加位/其他」三个计数，
        // 用户看到 60 只进深度分析、0 只入选，问「那 60 只具体因为什么被刷掉」——答不出来。
        // 这里按「票 → 段 → 原因」逐只记，60 行几百字节，前端直接读来点漏斗。
        List<String[]> traces = new ArrayList<String[]>();                                       // 8.46.0：距加位>3% 只扣分，不再踢出名单
        // 8.40.15：中证2000 当日涨跌——短线主战场是小盘，相对强度要用它做基准
        double idxChg = 0;
        try {
            JSONObject ix = Data.idxSnap(ctx, "em932000");
            if (ix != null) idxChg = ix.optDouble("chgp", 0);
        } catch (Throwable ignore) { }
        // 8.40.15：情绪冰点闸门——涨停＜30 且 最高连板≤2 且 中证2000＜-1.5%，三条同时成立就空仓。
        // 原来「不做」只是没票达线的被动结果，缺一个主动的「今天整体不该出手」判定。
        int zt = Data.mktZt(), mxlb = Data.mktMaxLb();
        boolean freeze = zt >= 0 && mxlb >= 0 && zt < 30 && mxlb <= 2 && idxChg < -1.5;
        // 8.44.0：把情绪维的输入交给环境分，三处判定从此读同一个数
        EnvScore.idxChg = idxChg;
        int envSc = EnvScore.total();
        for (int i = 0; i < cand.size(); i++) {
            String[] c0 = cand.get(i);
            String stg = "", wh = "";
            double netv = Double.NaN, atrv = Double.NaN;
            try {
                stage = "逐票算结构/加分 " + (i + 1) + "/" + cand.size();
                Data.Row r = new Data.Row();
                r.code = c0[0];
                r.name = c0[1];
                r.price = Fmt.num(c0[2]);
                r.chgp = Fmt.num(c0[3]);
                r.turn = Fmt.num(c0[4]);
                r.ind = c0[5] == null ? "" : c0[5];
                r.amt = Fmt.num(c0[7]);
                // 8.40.15：日内最高/最低带进来，短线质量分要算收盘在当日区间的位置（CLV）
                if (c0.length > 9) { r.high = Fmt.num(c0[8]); r.low = Fmt.num(c0[9]); }
                if (r.price <= 0) { nSkip++; stg="skip"; wh="停牌 / 无价"; continue; }
                // 已封涨停：收盘买不到（创业板/科创 20cm，主板 10cm），尾盘口径下这票根本没法成交
                boolean cm20 = r.code.startsWith("300") || r.code.startsWith("301")
                        || r.code.startsWith("688") || r.code.startsWith("689");
                if (r.chgp >= (cm20 ? 19.5 : 9.5)) { nSkip++; stg="zt"; wh="已封涨停，尾盘买不到"; continue; }
                // ST/退市风险：涨跌停 5%，且与 user 的短线圈完全不是一回事，一律不进名单
                if (r.name != null && (r.name.contains("ST") || r.name.contains("退"))) { nSkip++; stg="st"; wh="ST / 退市风险"; continue; }
                // 名称没取到就判断不了 ST，保守起见也不进名单（pick.py 同口径）
                if (r.name == null || r.name.isEmpty() || r.name.equals(r.code)) { nSkip++; stg="noname"; wh="名称未取到，判不了 ST"; continue; }
                Data.kline(r);
                if (r.err != null) { nSkip++; stg="nodata"; wh="K 线取不到：" + r.err; continue; }
                // 8.40.15：次新硬剔。日线不足 60 根时笔和中枢本身是坏的，而次新恰恰最容易被诱多；
                // 原来只扣 5 分、照样能进名单。
                if (r.warn != null && r.warn.contains("次新")) { nSkip++; stg="newipo"; wh="次新，日线不足 60 根"; continue; }
                Data.t1grade(r);
                AutoCand.flow(r);
                try {
                    String[] bd = Data.boardOf(r.code);
                    if (bd != null && bd[0] != null && !bd[0].isEmpty()) {
                        r.ind = bd[0];
                        r.bchg = Fmt.num(bd[1]);
                    }
                } catch (Throwable ignore) { }
                Data.grade(r);
                // v7.53 硬过滤①：现价已跌破日线中枢下沿 → 结构已坏，不进名单
                if (r.zd > 0 && r.price < r.zd) { nBroke++; stg="broke"; wh="已破日线中枢下沿 " + Fmt.fmt(r.zd, 2); continue; }
                // v7.53 硬过滤②：站不上加位且距加位 >3% → 只进观察区，不当可做
                boolean far = r.zg > 0 && r.price < r.zg && (r.zg - r.price) / r.price > 0.03;
                int b = r.bonus;
                int[] ap = Data.ampPos(r.code);
                int flag = ap == null ? 0 : ap[2];
                double adj = flag == 1 ? -0.30 : (flag == -1 ? 0.20 : 0.0);

                double[] tk = mapTac(tacs, mkt, b, tacPick, tacGrid);
                if (tk == null) { nNoTac++; stg="notac"; wh="结构×市况没有可用战法"; continue; }
                // v9.0.0：净期望改读「结构档×加分档」近一年格子（与 pick.py / 电脑端同一张表），
                // 战法表只用它的名字和次日条件。旧口径 tk[6] 是两年条件均值，样本多 1600 笔就能跳 30bp。
                int gi = "A".equals(r.t1) ? 0 : ("B".equals(r.t1) ? 1 : 2);
                int bi0 = Math.max(0, Math.min(4, b));
                int[] ce = Data.cell250(gi, bi0);
                int bhold = Data.bestHold(gi, bi0);
                double net = ce[bhold - 1] / 100.0; netv = net;
                // 8.40.15：格子按 0.15% 双边扣，小票按成交额补足差额（滑点/冲击成本）
                net -= (Data.costPct(r.amt) - 0.15); netv = net;
                // 8.40.15：短线质量分（不进加分档 b，只用于排序与展示）
                int q = Data.shortQ(r, idxChg);
                String tacName = tacName(mkt, (int) tk[1], (int) tk[2], (int) tk[3], (int) tk[4]);
                Integer used = perTac.get(tacName);
                int u = used == null ? 0 : used.intValue();
                { if (u >= PER_TAC) { stg="tacfull"; wh="同战法「" + tacName + "」已满 " + PER_TAC + " 只"; continue; } }
                String indk = r.ind == null ? "" : r.ind.trim();
                Integer iu = indCnt.get(indk);
                int iv = iu == null ? 0 : iu.intValue();
                if (!indk.isEmpty() && iv >= IND_CAP) { nSkip++; stg="indfull"; wh="同行业「" + indk + "」已满 " + IND_CAP + " 只"; continue; }
                boolean hbad = healthBad(H, mkt, b);

                JSONObject o = new JSONObject();
                o.put("code", r.code);
                o.put("name", r.name);
                o.put("price", r.price);
                o.put("ch", round2(r.chgp));
                o.put("t1", "A".equals(r.t1) ? 0 : ("B".equals(r.t1) ? 1 : 2));
                o.put("b", b);
                // 9.1.0：结构格子写成 "A|2" 这种，详情页六档卡与本机行对得上（原来只有服务端行带 cell，
                // 本机行永远取不到，六档卡整块 return 不画）
                o.put("cell", (r.t1 == null || r.t1.isEmpty() ? "C" : r.t1) + "|" + b);
                o.put("mkt", mkt);
                o.put("ind", indk);
                o.put("m5", ap == null ? 0 : round2(ap[1] / 100.0));
                o.put("flag", flag);
                o.put("adj", round2(adj));
                o.put("amt", round2(r.amt / 1e8));
                o.put("net", round2(net));
                // 8.40.15：风险调整后的排序键 = 净期望 / ATR%。原来纯按 net 排，
                // 同格票大量并列，实际退化成「成交额小的优先」，等于系统性偏向低流动性。
                double atrPct = r.atr > 0 && r.price > 0 ? r.atr / r.price * 100 : 1.0; atrv = atrPct;
                // 8.45.0：态×档从「拦」改成「扣分」，命中只压名次
                int gbScore = GateB.score(st, b);
                // 8.45.0：评分构成 = 净期望（主分）+ 态档扣分 + 实盘体检扣分 + 环境（日级，只影响出几只）。
                // 权重 0.10：态档 -2 分等于让出 0.20 的 risk，约合 0.6% 净期望（ATR 3% 时），力度相当于
                // 从「最前」退到「中段」，不是一个扣分项就把票按到底。
                // 环境是日级常数（同一天所有票同值），加进个股排序键不改变名次，只用于展示与配额。
                int hbScore = healthScore(H, mkt, b);
                double riskV = net / Math.max(0.3, atrPct)
                        + gbScore * W_GB + hbScore * W_HB + envSc * EnvScore.W
                        + (far ? -0.10 : 0);   // 8.46.0：距加位扣 1 分（权重同态档）
                o.put("risk", round2(riskV));
                o.put("env", envSc);
                o.put("gbs", gbScore);
                o.put("hbs", hbScore);
                o.put("q", q);
                // 市场档总闸：平市只放 4 分（0~3 分为负）、涨市只放 1~2 分、跌市只放 0~1 分。
                // 8.43.0 把平市从「全停」开口到「只做 4 分」——重算后那一格是平市唯一为正的档，
                // 整格判死等于把「唯一能做的一格」也关掉了。判定仍放在个股之前，环境不对就不出手。
                // 8.43.0：市场档总闸与证据线只留一道，不叠加。
                // 证据线可用时（tacGrid != null）它已经把「跌市全不做、平市只做 4 分」这些档级结论吃进去了，
                // 再叠一层总闸会把回测里为正的涨市 0/3/4 分也关掉，等于比证据更保守。
                // 证据线不可用（严格笔暂无格均表）时，退回 8.42.2 的总闸行为。
                // 8.44.0：市场档总闸退成环境分的一项（见 EnvScore），不再单独判「能不能出」。
                // 方案③：LCB 不做硬闸，只取数值作参考字段展示（不参与 ok 判定）
                double lcbVal = LcbGate.lcb(ctx, r);
                if (!Double.isNaN(lcbVal)) o.put("lcb", round2(lcbVal));
                // 8.44.0：净期望从「闸」改成「排序主键」。原来 net >= actOn()（严格笔 0.50 / 6% 口径 0.30）
                // 是入选的必要条件，等于用一张近 250 日的格子表直接决定这只票能不能出现。
                // 离线对照（tools/bt_netgate.py，520 万条样本）：现状这条线只放出 0.3% 的样本、
                // 笔均 -0.37%；放宽到 net > 0 后放开 22.9%、笔均 -0.14%——闸越紧并没有挑出更好的票，
                // 只是把样本掐得极少，而且掐中的那批恰好在近一年不复现。
                // 现在只留 net > 0 的底线（防负期望混入），谁排前面交给 risk = net/ATR% 决定。
                // 8.44.0：obsOnly（震荡·低波「只看不动」）也从入选条件里拿掉，改由 EnvScore 扣分排后。
                // 8.45.0：gbBlock 与 healthBad 同样从入选条件里退出，改成分数进 risk。
                // 到这里 okq 只剩两条数值事实：净期望为正、没被标成回避——其余全部是名次问题。
                boolean okq = net > 0;
                if (!okq) { stg="lose"; wh="净期望 " + Fmt.fmt(net, 2) + "% ≤ 0，只展示不入选"; }
                o.put("ok", okq ? 1 : 0);
                if (obsOnly) {
                    o.put("unc", 1);
                    o.put("why", StateTac.obsNote(r.failPx, r.price));
                }
                if (hbad) {
                    double[] hs = H.get(mkt + "-" + b);
                    o.put("why", "实盘体检扣 2 分：该档已结算 " + (int) hs[0] + " 笔、平均净 "
                            + Fmt.fmt(hs[1] / hs[0], 2) + "%");
                } else if (gbScore < 0) {
                    o.put("why", GateB.why(st, b));
                }
                o.put("dt", GateB.brief(st, b));
                o.put("dts", GateB.briefS(st, b));
                o.put("hold", bhold);
                o.put("tac_name", tacName);
                o.put("tac_avg", round2(tk[6]));
                o.put("tac_perday", round2(tk[5]));
                o.put("tac_wr", round2(tk[7]));
                o.put("tac_pay", round2(tk[8]));
                o.put("tac_n", (int) tk[9]);
                o.put("oo_cap", (int) tk[3]);
                o.put("cond", cond((int) tk[3]));
                o.put("fail", round2(r.failPx));
                o.put("zg", round2(r.zg));
                o.put("zd", round2(r.zd));
                o.put("atr", round2(r.atr));
                o.put("stop", round2(r.stop > 0 ? r.stop : r.failPx));
                o.put("atrm", round2(r.atrMul));
                o.put("how", how(r, b, (int) tk[4], (int) tk[3], tk[6], tk[9]));
                // 8.46.0：距加位 >3% 从「踢进观察区」改成「扣 1 分、排后、仍在名单里」。
                // 站不上加位是时点问题（今天买贵 3%），不是这只票的结构问题；
                // 拿它当否决等于把两件事压成一道闸，也违反了「不否定、只排序」这条底线。
                if (far) {
                    o.put("far", 1);
                    o.put("penFar", -1);
                    o.put("why", "距加位 " + Fmt.fmt((r.zg / r.price - 1) * 100, 1) + "% 未站上，扣 1 分排后");
                    nFarHit++;
                }
                picks.add(o);
                risks.add(Double.valueOf(riskV));
                perTac.put(tacName, Integer.valueOf(u + 1));
                if (!indk.isEmpty()) indCnt.put(indk, Integer.valueOf(iv + 1));
                if (stg.isEmpty()) stg = "pick";     // 走完全程的都是入选
                if (wh.isEmpty() && "pick".equals(stg))
                    wh = "入选 · 净 " + Fmt.fmt(netv, 2) + "% / ATR " + Fmt.fmt(atrv, 1) + "%";
            } catch (Throwable ignore) { nSkip++; stg="err"; wh="异常跳过"; }
            finally {
                // 每只都留一条，包括被 continue 掉的——漏斗点开时才有名单可看
                traces.add(new String[]{c0[0], c0[1], stg, wh});
            }
            try { Thread.sleep(120); } catch (Throwable ignore) { }
        }

        // 排序：8.40.15 起先按「净期望 / ATR%」（风险调整），再按短线质量分 q，最后才按成交额小优先
        List<Integer> idx = new ArrayList<Integer>();
        for (int i = 0; i < picks.size(); i++) idx.add(Integer.valueOf(i));
        Collections.sort(idx, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                int c = Double.compare(risks.get(b.intValue()).doubleValue(), risks.get(a.intValue()).doubleValue());
                if (c != 0) return c;
                int qa = picks.get(a.intValue()).optInt("q", 0), qb = picks.get(b.intValue()).optInt("q", 0);
                if (qa != qb) return qb - qa;
                double amtA = picks.get(a.intValue()).optDouble("amt", 0);
                double amtB = picks.get(b.intValue()).optDouble("amt", 0);
                return Double.compare(amtA, amtB);
            }
        });
        JSONArray pa = new JSONArray();
        int nOk = 0;
        int totalN = EnvScore.quota(TOTAL);
        for (int k = 0; k < idx.size() && k < totalN; k++) {
            JSONObject o = picks.get(idx.get(k).intValue());
            if (o.optInt("ok") == 1) nOk++;
            pa.put(o);
        }


        // 8.44.0：弱市闸门不再把名单清空。宽度弱这件事已经作为 -2 分进 EnvScore（EnvScore.width()），
        // 这里再改判一次 ok=0 就等于同一件事罚两遍，而且是罚成「看不到」。
        // 现在只补一句提示，让页面知道为什么这只票排在后面。
        if (Data.regimeWeak()) {
            for (int i = 0; i < pa.length(); i++) {
                try {
                    JSONObject w = pa.optJSONObject(i);
                    if (w != null && w.optInt("ok") == 1) {
                        String ow = w.optString("why", "");
                        String rw = "市场宽度 " + Fmt.fmt(Data.REGIME_BREADTH * 100, 1)
                                + "%（阈值 " + Fmt.fmt(Data.REGIME_THRESHOLD * 100, 0) + "%）偏弱，已扣 2 分、排后";
                        w.put("why", ow == null || ow.length() == 0 ? rw : ow + "；" + rw);
                    }
                } catch (Throwable ignore) { }
            }
        }

        // 8.40.15：情绪冰点——涨停数与连板高度同时塌缩，说明没有承接资金，今天整体不出手。
        // 这是主动的「不该做」判定，补上原来只有被动「没票达线」的缺口。
        // 8.44.0：情绪冰点从「清空名单」改成「-3 分排后」。
        // 原来这里会把当天所有 ok 全部改判 0，等于一个阈值决定「今天一只都不给」——
        // 但冰点只是说明承接资金少，不是说明每一只票都不该被看见；现在它已经在 EnvScore 里扣过 3 分，
        // 名单照出、整体后退，谁还在前面就是谁自己的净期望够硬。
        if (freeze) {
            for (int i = 0; i < pa.length(); i++) {
                try {
                    JSONObject w = pa.optJSONObject(i);
                    if (w != null && w.optInt("ok") == 1) {
                        String em = "情绪冰点：涨停 " + zt + " 家、最高连板 " + mxlb + "、中证2000 "
                                + Fmt.fmt(idxChg, 2) + "%，环境分已扣 3、整体排后";
                        String ow = w.optString("why", "");
                        w.put("why", ow == null || ow.length() == 0 ? em : ow + "；" + em);
                    }
                } catch (Throwable ignore) { }
            }
        }

        // 8.40.15：仓位模板——四态给总仓位上限，连亏降档，单票封顶 25%。
        // 尾部风险用仓位解决，不加日内止损（止盈止损会把 A 档从 +5.08% 砍到 +1.02%，这条回测结论有效）。
        int posCap = st == StateTac.UP ? 100 : (st == StateTac.HI ? 60 : (st == StateTac.LO ? 30 : 0));
        // 8.44.0：弱市 / 冰点不再把总仓位打到 0（那是把「环境差」直接翻译成「不许交易」），
        // 改成按环境分的力度收缩：极弱 30%、偏弱 50%，具体票还是按原模板走。
        if (envSc <= -4) posCap = Math.min(posCap, 30);
        else if (envSc < 0) posCap = Math.min(posCap, 50);
        double r10 = PickTrack.recentNet(ctx, 10);
        boolean coolDown = r10 < -3;
        if (coolDown) posCap = Math.min(posCap, 30);
        int nOkCnt = 0;
        for (int i = 0; i < pa.length(); i++) {
            JSONObject w = pa.optJSONObject(i);
            if (w != null && w.optInt("ok") == 1) nOkCnt++;
        }
        int perPos = nOkCnt > 0 ? Math.min(25, posCap / nOkCnt) : 0;
        for (int i = 0; i < pa.length(); i++) {
            try {
                JSONObject w = pa.optJSONObject(i);
                if (w != null && w.optInt("ok") == 1) w.put("pos", perPos);
            } catch (Throwable ignore) { }
        }

        // 8.43.0：本档战法候选。全量在库，按综合分（0.5×全历史 + 0.5×近一年）排，
        // 当前主战法置顶——用户关心的是「这档现在跟谁、别的条差多少」，不是「哪条被毙了」。
        // 「当前」= 这条战法是否被三档五格里任一格指为当前（同一条可覆盖多个 b）
        final java.util.HashSet<String> curKeys = new java.util.HashSet<String>();
        try {
            for (TacLib.Row r : TacLib.list(ctx)) if (r.on && r.mkt == mkt) curKeys.add(r.key);
        } catch (Throwable ignore) { }
        List<double[]> mine = new ArrayList<double[]>();
        for (int i = 0; i < tacs.size(); i++) if ((int) tacs.get(i)[0] == mkt) mine.add(tacs.get(i));
        Collections.sort(mine, new Comparator<double[]>() {
            @Override public int compare(double[] a, double[] b) {
                boolean ca = curKeys.contains(TacLib.keyOf((int) a[0], (int) a[1], (int) a[2], (int) a[3], (int) a[4]));
                boolean cb = curKeys.contains(TacLib.keyOf((int) b[0], (int) b[1], (int) b[2], (int) b[3], (int) b[4]));
                if (ca != cb) return ca ? -1 : 1;
                double sa = 0.5 * a[6] + 0.5 * (a.length > 11 ? a[11] : 0);
                double sb = 0.5 * b[6] + 0.5 * (b.length > 11 ? b[11] : 0);
                return Double.compare(sb, sa);
            }
        });
        JSONArray ta = new JSONArray();
        for (int i = 0; i < mine.size() && i < 5; i++) {
            try {
                double[] x = mine.get(i);
                JSONObject o = new JSONObject();
                o.put("name", tacName(mkt, (int) x[1], (int) x[2], (int) x[3], (int) x[4]));
                o.put("perday", round3(x[5]));
                o.put("avg", round2(x[6]));
                o.put("wr", round1(x[7]));
                o.put("pay", round2(x[8]));
                o.put("n", (int) x[9]);
                o.put("avg1y", round2(x.length > 11 ? x[11] : 0));
                o.put("cur", curKeys.contains(TacLib.keyOf((int) x[0], (int) x[1], (int) x[2], (int) x[3], (int) x[4])) ? 1 : 0);
                ta.put(o);
            } catch (Throwable ignore) { }
        }

        // 8.44.0：结论不再写「空仓等待」。环境差是「整体排后」，不是「今天一只都不给」；
        // 名单长度由配额决定，谁在里面由各自的净期望决定，环境分只改先后。
        String concl = (nOk > 0
                ? nOk + " 只在名单内，按净期望/ATR 排序取前 " + Math.min(totalN, pa.length()) + "；次日高开不追"
                : "本轮没有净期望为正的票，只留观察位")
                + "　环境分 " + envSc + "（" + EnvScore.note() + "）";
        if (freeze) concl = concl + "；情绪冰点已扣 3 分";
        concl = concl + "；仓位上限 " + posCap + "%"
                + (coolDown ? "（近 10 笔走弱已降档）" : "")
                + (perPos > 0 ? "，单票 ≤" + perPos + "%" : "");
        try {
            JSONObject out = new JSONObject();
            out.put("ver", "PICKL-" + Fmt.now().substring(0, 10).replace("-", ""));
            out.put("tac_ver", tacVer(ctx) + slotTag(slot));
            out.put("day", Fmt.now().substring(0, 10));
            out.put("ts", Fmt.now());
            out.put("mkt", mkt);
            out.put("mktlb", Data.MKT2LB[mkt]);
            out.put("st", st);
            // 环境分：这是全链路唯一一次计算，journal / 页面 / 复盘都读这一个数，
            // 不许各自再算一遍——重算必然因为全局状态不同而差几分。
            out.put("env_sc", envSc);
            out.put("state", StateTac.name(st));
            out.put("obs", obsOnly ? 1 : 0);
            out.put("banner", StateTac.banner(st));
            out.put("note", StateTac.today(st));
            out.put("only_sig", StateTac.onlySig());
            out.put("m20", round2(m20));
            out.put("nas", round2(na));
            out.put("n_cand", cand.size());
            out.put("n_pick", picks.size());   // 8.46.0：距加位不再单列观察区，名单就是 picks
            out.put("n_skip", nSkip + nNoTac);
            out.put("act_on", actOn());
            out.put("batch", batchOf(slot));
            out.put("buy", "close");
            out.put("n_far", nFarHit);
            out.put("n_broke", nBroke);
            try {
                JSONObject ss = new JSONObject();
                ss.put("破位", nBroke);
                ss.put("距加位", nFarHit);
                ss.put("其他", nSkip);
                out.put("skip_stat", ss);
            } catch (Throwable ignore) { }
            try {
                JSONArray tr = new JSONArray();
                for (int i = 0; i < traces.size(); i++) {
                    String[] t0 = traces.get(i);
                    JSONArray a = new JSONArray();
                    a.put(t0[0] == null ? "" : t0[0]);
                    a.put(t0[1] == null ? "" : t0[1]);
                    a.put(t0[2]);
                    a.put(t0[3]);
                    tr.put(a);
                }
                out.put("trace", tr);
            } catch (Throwable ignore) { }
            out.put("concl", concl);
            // 8.40.15：仓位与情绪口径上屏（页面读了就显示，不读也不影响）
            out.put("pos_cap", posCap);
            out.put("freeze", freeze ? 1 : 0);
            out.put("zt", zt);
            out.put("maxlb", mxlb);
            out.put("idx_chg", round2(idxChg));
            out.put("r10", round2(r10));
            out.put("src", "本机");
            out.put("tactics", ta);
            out.put("picks", pa);
            String js = out.toString();
            Store.prefs(ctx).edit().putString(K_JSON, js).apply();
            Data.applyPick(js);
            if ("pm".equals(slot)) {
                if (!obsOnly) PickTrack.addDay(ctx, pa, Fmt.now().substring(0, 10), tacVer(ctx));
                try { DragonLocal.pump(ctx); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }
        mark(ctx, slot);
    }

    /** 槽位标签：补算的单独标，避免把补出来的当成 11:32 那版 */
    static String slotTag(String slot) {
        boolean late = ("am".equals(slot) && hm() >= RV) || ("rv".equals(slot) && hm() >= PM);
        String base;
        if ("am".equals(slot)) base = "·午间预览";
        else if ("rv".equals(slot)) base = "·收盘前复核";
        else if ("pm".equals(slot)) base = "·收盘定稿";
        else base = "·手动重算";
        return base + (late ? "（补算 " + Fmt.now().substring(11, 16) + "）" : "");
    }

    /** 当前口径是否严格笔 */
    static boolean isStrict() { return Data.BID == 1; }

    /** 现在用的是不是「更新下来的表」（不是内置） */
    public static boolean hasUpdate(Context c) {
        return !tacVer(c).equals(isStrict() ? TacTableSt.VER : TacTable.VER);
    }

    /** 回滚到 APK 内置表（更新表出问题时的退路） */
    public static String rollback(Context c) {
        try {
            if (isStrict()) Store.prefs(c).edit().remove(K_TACS).remove(K_TACVS).apply();
            else Store.prefs(c).edit().remove(K_TAC).remove(K_TACV).apply();
        } catch (Throwable ignore) { }
        return "已回滚到内置战法表：" + (isStrict() ? TacTableSt.VER : TacTable.VER);
    }

    /** 档位体检：key = 市场档-加分档 → {已结算笔数, 平均净合计} */
    static HashMap<String, double[]> healthStats(Context c) {
        HashMap<String, double[]> m = new HashMap<String, double[]>();
        try {
            JSONArray a = PickTrack.load(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                JSONArray ls = d.optJSONArray("list");
                if (ls == null) continue;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.getJSONObject(k);
                    if (!x.has("ret")) continue;
                    if (!x.has("b") || !x.has("mkt")) continue;
                    String key = x.optInt("mkt") + "-" + x.optInt("b");
                    double[] v = m.get(key);
                    if (v == null) { v = new double[]{0, 0}; m.put(key, v); }
                    v[0] += 1;
                    v[1] += x.optDouble("ret");
                }
            }
        } catch (Throwable ignore) { }
        return m;
    }

    /** 该档是否已被实盘打成负（样本 ≥30 笔且均值 <0 才降级，样本不足不动） */
    /** 8.45.0：实盘体检从「降观察」改成扣分。命中扣 2 分，票照样在名单里，只是排在后面。 */
    static int healthScore(HashMap<String, double[]> m, int mkt, int b) {
        return healthBad(m, mkt, b) ? -2 : 0;
    }

    static boolean healthBad(HashMap<String, double[]> m, int mkt, int b) {
        double[] v = m.get(mkt + "-" + b);
        if (v == null) return false;
        double n = v[0];
        double avg = n > 0 ? v[1] / n : 0;
        // 8.40.16：原来只有「30 笔且均值为负」一条。一天最多 8 只达线票，
        // 30 笔要攒一个多月，等它触发时该格早就亏完了，等于没有失效检测。
        // 改成两级：样本 15 笔且均值 < -1.5%（约 1.5 个标准误）就先降观察；
        // 30 笔仍按「均值 < 0」判死，口径不放松。
        if (n >= 15 && avg < -1.5) return true;
        return n >= 30 && avg < 0;
    }

    /** 体检文本：每档实盘结算情况，样本不够就明说不够 */
    static String healthTxt(Context c) {
        try {
            HashMap<String, double[]> m = healthStats(c);
            if (m.isEmpty()) return "";
            List<String> keys = new ArrayList<String>(m.keySet());
            Collections.sort(keys);
            StringBuilder b = new StringBuilder("\n\n【档位体检】按市场档+加分档统计已结算样本");
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                double[] v = m.get(k);
                String[] p = k.split("-");
                int mk = (int) num(p[0]), bb = (int) num(p[1]);
                double avg = v[1] / v[0];
                b.append("\n  ").append(mk >= 0 && mk < Data.MKT2LB.length ? Data.MKT2LB[mk] : "?")
                        .append("｜加分").append(bb).append("：").append((int) v[0]).append(" 笔，平均净 ")
                        .append(Num.pct(avg));
                if (v[0] < 30) b.append("（不足 30 笔，不下结论）");
                else if (avg < 0) b.append("（已降为观察：该档暂不进首选）");
                else b.append("（维持）");
            }
            return b.toString();
        } catch (Throwable e) { return ""; }
    }

    /** 当前生效的战法表版本：更新过的优先，否则 APK 内置 */
    public static String tacVer(Context c) {
        String v;
        try { v = Store.prefs(c).getString(isStrict() ? K_TACVS : K_TACV, ""); } catch (Throwable e) { v = ""; }
        String bv = isStrict() ? TacTableSt.VER : TacTable.VER;
        if (v == null || v.trim().isEmpty() || staleTac(v, bv)) return bv;
        return v.trim();
    }

    /** 8.41.1：手机里缓存的战法表版本比内置旧（或没记版本）→ 视为过期，让内置表接手 */
    private static boolean staleTac(String cached, String builtin) {
        if (cached == null || cached.trim().isEmpty() || builtin == null) return true;
        return cached.trim().compareTo(builtin) < 0;
    }

    /** 当前生效的战法表内容：prefs 里的 tactics.json 优先，否则内置常量 */
    /** 8.43.0 证据线：一格在该持有期的笔均低于这条线，今天就不从这里出票。
     *  回测（tools/bt_tacpick.py，前 70% 定、后 30% 结算）：15 格全填满 -0.07%/笔、t -0.52；
     *  只放笔均 >= 0.30% 的格 +0.35%/笔。0.10/0.20/0.30 三档结果完全相同，说明这条线不敏感。 */
    static final double TAC_LINE = 0.30;

    static double[][][] GRID;
    static String GRID_KEY;

    /** 证据线格均表：double[市场档3][加分档5][持有期4]，读不到返回 null（此时不做证据线判断） */
    static double[][][] grid(Context c) {
        String key = (isStrict() ? "S" : "Z") + tacVer(c);
        if (GRID != null && key.equals(GRID_KEY)) return GRID;
        double[][][] g = new double[3][5][4];
        boolean any = false;
        for (String seg : gridBody(c).split(";")) {
            int e = seg.indexOf('=');
            if (e <= 0) continue;
            String[] mk = seg.substring(0, e).split("\\|");
            if (mk.length != 2) continue;
            int mi = (int) num(mk[0]), v = (int) num(mk[1]);
            if (mi < 0 || mi > 2 || v < 0 || v > 4) continue;
            String[] vs = seg.substring(e + 1).split(",");
            for (int i = 0; i < vs.length && i < 4; i++) {
                g[mi][v][i] = num(vs[i]);
                any = true;
            }
        }
        GRID = any ? g : null;
        GRID_KEY = key;
        return GRID;
    }

    /** 格均表的原始串：优先用当前缓存表里的 grid，老表没有就退回内置常量 */
    static String gridBody(Context c) {
        try {
            String s = Store.prefs(c).getString(isStrict() ? K_TACS : K_TAC, "");
            String pv = Store.prefs(c).getString(isStrict() ? K_TACVS : K_TACV, "");
            String bv = isStrict() ? TacTableSt.VER : TacTable.VER;
            if (!staleTac(pv, bv) && s != null && s.length() > 200) {
                JSONObject g = new JSONObject(s).optJSONObject("grid");
                if (g != null && g.length() > 0) {
                    StringBuilder b = new StringBuilder();
                    for (int mi = 0; mi <= 2; mi++) {
                        for (int v = 0; v <= 4; v++) {
                            JSONArray a = g.optJSONArray(mi + "|" + v);
                            if (a == null || a.length() == 0) continue;
                            if (b.length() > 0) b.append(";");
                            b.append(mi).append('|').append(v).append('=');
                            for (int i = 0; i < a.length() && i < 4; i++) {
                                if (i > 0) b.append(',');
                                b.append(a.optDouble(i, 0));
                            }
                        }
                    }
                    if (b.length() > 0) return b.toString();
                }
            }
        } catch (Throwable ignore) { }
        return isStrict() ? TacTableSt.G : TacTable.G;
    }

    static String tacBody(Context c) {
        try {
            String s = Store.prefs(c).getString(isStrict() ? K_TACS : K_TAC, "");
            String pv = Store.prefs(c).getString(isStrict() ? K_TACVS : K_TACV, "");
            String bv = isStrict() ? TacTableSt.VER : TacTable.VER;
            // 8.41.1：缓存表必须「不比内置旧」才允许用。旧逻辑只看长度够不够，
            // 手机里一份 TAC-20261127 的旧表会把新内置表永久压住——界面一直显示旧版本、旧过门条数。
            if (staleTac(pv, bv)) s = "";
            if (s != null && s.length() > 200) {
                // 8.43.0：改读 rows_all（全量档位）。passed 只是"过了质量门"的标签子集，
                // 拿它当唯一来源等于让质量门决定"某档战法存不存在"——涨市 b4 就是这么消失的。
                // 老表没有 rows_all 时退回 passed，兼容老缓存。
                JSONObject root = new JSONObject(s);
                JSONArray a = root.optJSONArray("rows_all");
                if (a == null || a.length() == 0) a = root.optJSONArray("passed");
                if (a != null && a.length() > 0) {
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject x = a.getJSONObject(i);
                        if (i > 0) b.append(";");
                        int oo = x.isNull("oo") ? -1 : x.optInt("oo", -1);
                        b.append(x.optInt("mkt")).append(',').append(x.optInt("blo")).append(',')
                                .append(x.optInt("bhi")).append(',').append(oo).append(',')
                                .append(x.optInt("hold")).append(',').append(x.optDouble("perday")).append(',')
                                .append(x.optDouble("avg")).append(',').append(x.optDouble("wr")).append(',')
                                .append(x.optDouble("pay")).append(',').append(x.optInt("n"))
                                // 8.43.0 追加：日级 t、近一年笔均。前者是证据强度，后者是当下是否还有效。
                                .append(',').append(x.isNull("d_t") ? 0 : x.optDouble("d_t", 0))
                                .append(',').append(x.isNull("avg_1y") ? 0 : x.optDouble("avg_1y", 0));
                    }
                    return b.toString();
                }
            }
        } catch (Throwable ignore) { }
        return isStrict() ? TacTableSt.T : TacTable.T;
    }

    /** 当前口径战法库的在库条数（页面显示用） */
    public static int tacCount(Context c) {
        String b = tacBody(c);
        int n = 0;
        for (int i = 0; i < b.length(); i++) if (b.charAt(i) == ';') n++;
        return b.isEmpty() ? 0 : n + 1;
    }

    /** 战法表更新：只有服务器版本比当前新才覆盖（返回给人看的一句话） */
    public static String checkUpdate(Context c) {
        try {
            String u = WrSync.tacUrl(c);
            if (u.isEmpty()) {
                // 地址没填时不逼用户抄 IP：先自动在同一 WiFi 里找一次
                String base = LanFind.findSync(c, 9000);
                if (base == null) return "没找到电脑面板（" + LanFind.lastDbg
                        + "）。电脑开着服务、手机同一 WiFi 再试，或在设置里点「自动找」";
                WrSync.setUrl(c, base + "/wr.json");
                u = WrSync.tacUrl(c);
            }
            String s = Data.http(u, null, "UTF-8");
            JSONObject j = new JSONObject(s);
            String v = j.optString("ver", "");
            JSONArray pa = j.optJSONArray("passed");
            if (v.isEmpty() || pa == null || pa.length() == 0) return "拉回来的不像战法表，没动现有的";
            String cur = tacVer(c);
            if (v.compareTo(cur) <= 0) return "已是最新：" + cur + "（" + pa.length() + " 条）";
            if (isStrict()) Store.prefs(c).edit().putString(K_TACS, s).putString(K_TACVS, v).apply();
            else Store.prefs(c).edit().putString(K_TAC, s).putString(K_TACV, v).apply();
            return "战法表已更新：" + cur + " → " + v + "（" + pa.length() + " 条过门）";
        } catch (Throwable e) {
            return "更新失败：" + e.getMessage() + "（现有表不动）";
        }
    }

    /** 快速重算：只算当前名单那几只（约 5 秒），只更新现价/涨跌/破位，不换名单 */
    public static void quick(final Context c) {
        if (running) return;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try { quickDo(c); } catch (Throwable ignore) { } finally { running = false; stage = ""; }
            }
        }).start();
    }

    static void quickDo(Context c) {
        try { quickDo0(c); } catch (Throwable ignore) { }
    }

    static void quickDo0(Context c) throws Exception {
        JSONObject cur = new JSONObject(Store.prefs(c).getString(K_JSON, "{}"));
        JSONArray ps = cur.optJSONArray("picks");
        if (ps == null || ps.length() == 0) return;
        int n = 0;
        for (int i = 0; i < ps.length(); i++) {
            stage = "快速重算 " + (i + 1) + "/" + ps.length();
            JSONObject p = ps.getJSONObject(i);
            String code = p.optString("code");
            try {
                double[] q = PickTrack.quote(code);
                if (q != null && q[2] > 0) { p.put("now", round2(q[2])); }
                double base = p.optDouble("price", 0);
                double now = p.optDouble("now", 0);
                if (base > 0 && now > 0) p.put("chg2", round2((now / base - 1) * 100));
                // 8.9.0：复核与提醒同源——先用 stop（机械止损），没有才回落 fail（日线中枢下沿）
                double fail = p.optDouble("stop", 0);
                if (fail <= 0) fail = p.optDouble("fail", 0);
                p.put("broken", (fail > 0 && now > 0 && now <= fail) ? 1 : 0);
                n++;
            } catch (Throwable ignore) { }
        }
        cur.put("quick", Fmt.now().substring(11, 16));
        cur.put("quick_n", n);
        String js = cur.toString();
        Store.prefs(c).edit().putString(K_JSON, js).apply();
        Data.applyPick(js);
        mark(c, "qk");
    }

    /** 页面顶部状态行：哪一档、算的几点、几只达线、表是哪版 */
    public static String statusTxt(Context c) {
        StringBuilder b = new StringBuilder();
        try {
            JSONObject j = new JSONObject(Store.prefs(c).getString(K_JSON, "{}"));
            String day = j.optString("day", ""), ts = j.optString("ts", "");
            String today = Fmt.now().substring(0, 10);
            if (day.isEmpty()) {
                b.append("名单：本机还没有结果（到点自动算，也可点「重算」）");
            } else {
                b.append("名单 ").append(day.substring(5)).append(" ")
                        .append(ts.length() >= 16 ? ts.substring(11, 16) : "--")
                        .append(" ｜ ").append(j.optString("tac_ver", "")).append(" ｜ ")
                        .append(j.optInt("n_pick")).append(" 只 / ").append(okCount(j)).append(" 只达线");
                if (!today.equals(day)) b.append(" ｜ ⚠ 不是今天的");
                if (j.has("quick")) b.append(" ｜ 快速重算 ").append(j.optString("quick"));
            }
            b.append("\n战法表 ").append(tacVer(c)).append(hasUpdate(c) ? "（已更新）" : "（内置）");
        } catch (Throwable ignore) { }
        return b.toString();
    }

    static int okCount(JSONObject j) {
        JSONArray a = j.optJSONArray("picks");
        int n = 0;
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optInt("ok") == 1) n++;
        }
        return n;
    }

    /** 14:45 复核：先给上午名单逐只取现价，再全市场重算做变更对比，跌破失效位的移出并另列 */
    static void review(final Context ctx) {
        if (running) return;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                String amSnap = Store.prefs(ctx).getString(K_JSON, "");
                try { build(ctx, "rv"); doReview(ctx, amSnap); } catch (Throwable ignore) { }
                finally { running = false; stage = ""; }
            }
        }).start();
    }

    static void doReview(Context ctx, String amSnap) {
        try {
            String today = Fmt.now().substring(0, 10);
            JSONObject prev = new JSONObject(amSnap.length() > 2 ? amSnap : "{}");
            JSONArray was = prev.optJSONArray("picks");
            JSONObject cur = new JSONObject(Store.prefs(ctx).getString(K_JSON, "{}"));
            JSONArray cp = cur.optJSONArray("picks");
            if (cp == null) return;

            java.util.HashSet<String> wasSet = new java.util.HashSet<String>();
            HashMap<String, JSONObject> wasMap = new HashMap<String, JSONObject>();
            if (was != null) for (int i = 0; i < was.length(); i++) {
                JSONObject o = was.optJSONObject(i);
                if (o == null) continue;
                wasSet.add(o.optString("code"));
                wasMap.put(o.optString("code"), o);
            }

            // ① 跌破失效位的移出名单，另列「今日剔除」；同时记日内相对名单价的涨跌
            JSONArray kept = new JSONArray(), out = new JSONArray(), am = new JSONArray();
            java.util.HashSet<String> keptSet = new java.util.HashSet<String>();
            for (int i = 0; i < cp.length(); i++) {
                JSONObject p = cp.getJSONObject(i);
                String code = p.optString("code");
                double fail = p.optDouble("fail", 0), price = p.optDouble("price", 0);
                JSONObject row = new JSONObject();
                row.put("code", code);
                row.put("name", p.optString("name"));
                row.put("price", p.optDouble("price"));
                row.put("net", p.optDouble("net"));
                row.put("ok", p.optInt("ok"));
                JSONObject w = wasMap.get(code);
                if (w != null) {
                    double b0 = w.optDouble("price", 0);
                    row.put("base", b0);
                    row.put("chg", b0 > 0 ? round2((price / b0 - 1) * 100) : 0);
                } else {
                    row.put("base", 0);
                    row.put("chg", 0);
                }
                am.put(row);
                if (fail > 0 && price > 0 && price < fail) {
                    JSONObject o2 = new JSONObject(row.toString());
                    o2.put("fail", round2(fail));
                    o2.put("why", "现价 " + Fmt.fmt(price, 2) + " 跌破失效位 " + Fmt.fmt(fail, 2));
                    out.put(o2);
                } else {
                    kept.put(p);
                    keptSet.add(code);
                }
            }

            // ② 与上午名单对比
            JSONArray gone = new JSONArray(), newin = new JSONArray();
            for (int i = 0; i < was.length(); i++) {
                JSONObject o = was.optJSONObject(i);
                if (o != null && !keptSet.contains(o.optString("code"))) gone.put(o.optString("name"));
            }
            for (int i = 0; i < kept.length(); i++) {
                JSONObject o = kept.getJSONObject(i);
                if (!wasSet.contains(o.optString("code"))) newin.put(o.optString("name"));
            }

            // ③ 名单换成复核后的版本（保留剔除清单，便于回看）
            // 8.32.2：复核时闸门同样生效，弱市把还在线上的票一并降为观察
            if (Data.regimeWeak()) {
                for (int i = 0; i < kept.length(); i++) {
                    JSONObject w = kept.optJSONObject(i);
                    if (w != null && w.optInt("ok") == 1) {
                        w.put("ok", 0);
                        w.put("why", "弱市闸门：市场宽度 " + Fmt.fmt(Data.REGIME_BREADTH * 100, 1)
                                + "%（阈值 " + Fmt.fmt(Data.REGIME_THRESHOLD * 100, 0) + "%），降为观察");
                    }
                }
            }
            int nOk = 0;
            for (int i = 0; i < kept.length(); i++) if (kept.getJSONObject(i).optInt("ok") == 1) nOk++;
            cur.put("picks", kept);
            cur.put("n_pick", kept.length());
            cur.put("out", out);
            cur.put("rv", Fmt.now().substring(11, 16));
            cur.put("concl", Data.regimeWeak()
                    ? "弱市闸门：市场宽度 " + Fmt.fmt(Data.REGIME_BREADTH * 100, 1) + "%（阈值 "
                        + Fmt.fmt(Data.REGIME_THRESHOLD * 100, 0) + "%），全部候选降为观察，空仓等待"
                    : (nOk > 0
                    ? "14:45 复核后 " + nOk + " 只仍在 +" + Fmt.fmt(actOn(), 2) + "% 线以上"
                    : "14:45 复核后没有票还在线上，只观察不下手"));
            String js = cur.toString();
            Store.prefs(ctx).edit().putString(K_JSON, js).apply();
            Data.applyPick(js);

            JSONObject rv = new JSONObject();
            rv.put("day", today);
            rv.put("ts", Fmt.now());
            rv.put("am", am);
            rv.put("out", out);
            rv.put("newin", newin);
            rv.put("gone", gone);
            Store.prefs(ctx).edit().putString(K_REVIEW, rv.toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 复核段文本（战法页追加）：每行由字段拼出 */
    static String reviewTxt(Context c) {
        try {
            String s = Store.prefs(c).getString(K_REVIEW, "");
            if (s.length() < 20) return "";
            JSONObject rv = new JSONObject(s);
            if (!Fmt.now().substring(0, 10).equals(rv.optString("day", ""))) return "";
            StringBuilder b = new StringBuilder("\n\n【14:45 复核 · " + rv.optString("ts", "") + "】");
            JSONArray am = rv.optJSONArray("am");
            if (am != null && am.length() > 0) {
                b.append("\n上午/定稿名单 ").append(am.length()).append(" 只，14:45 相对名单价：");
                for (int i = 0; i < am.length(); i++) {
                    JSONObject o = am.getJSONObject(i);
                    double cg = o.optDouble("chg", 0);
                    b.append("\n  ").append(o.optString("name")).append(" ")
                            .append(Fmt.fmt(o.optDouble("price"), 2));
                    if (o.optDouble("base", 0) > 0)
                        b.append(" ").append(Num.pct(cg));
                }
            }
            JSONArray out = rv.optJSONArray("out");
            if (out != null && out.length() > 0) {
                b.append("\n\n今日剔除 ").append(out.length()).append(" 只（已移出名单）");
                for (int i = 0; i < out.length(); i++) {
                    JSONObject o = out.getJSONObject(i);
                    b.append("\n  ").append(o.optString("name")).append(" ｜ ").append(o.optString("why"));
                }
            } else {
                b.append("\n\n今日无剔除：没有票跌破失效位");
            }
            JSONArray ni = rv.optJSONArray("newin"), go = rv.optJSONArray("gone");
            boolean hn = ni != null && ni.length() > 0, hg = go != null && go.length() > 0;
            if (hn || hg) {
                b.append("\n\n重算变更：");
                if (hn) b.append("新进 ").append(join(ni));
                if (hg) b.append((hn ? "；" : "") + "退出 ").append(join(go));
            } else {
                b.append("\n重算变更：与上午名单一致");
            }
            b.append("\n（14:45 只看当日走势与名单有效性；买点在次日开盘，条件不满足就不买）");
            return b.toString();
        } catch (Throwable e) { return ""; }
    }

    static String join(JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            if (i > 0) b.append("、");
            b.append(a.optString(i));
        }
        return b.toString();
    }

    /** 选战法：按槽位直取（见四参版本） */
    static double[] mapTac(List<double[]> tacs, int mkt, int b) {
        return mapTac(tacs, mkt, b, null);
    }

    /**
     * 8.43.0：按槽位直取，不再"扫一遍找最窄覆盖"。
     *
     * 每个 (市场档, b) 槽有一条当前主战法：默认综合分（0.5×全历史笔均 + 0.5×近一年笔均）最高，
     * 同分取样本多；用户在战法库页可以把它换成同档另一条，或把该槽设为"这档不做"。
     * 这里没有"启用/停用"——只有"这一档现在跟哪一条"，换掉不等于判死，换回来随时可以。
     */
    static double[] mapTac(List<double[]> tacs, int mkt, int b, java.util.Map<String, String> picks) {
        return mapTac(tacs, mkt, b, picks, null);
    }

    /**
     * 8.43.0：先按槽位定「跟哪条」，再看这一格在该持有期的笔均过不过证据线。
     *
     * 两件事分开：指针回答「这格跟谁」，证据线回答「这格今天做不做」。
     * 回测里 15 格全填满是亏的（-0.07%/笔），只放笔均过 0.30% 的格才转正（+0.35%/笔）——
     * 所以"每格都必须有一条能用的战法"这个前提本身就是问题，跟选中哪条关系不大。
     * grid 为 null（表里没带格均，例如老表或读取失败）时不做这道判断，行为退回 8.43.0 之前。
     * 8.43.1：严格笔也有了格均表，两套口径统一走证据线，不再有「严格笔退回总闸」的分叉。
     * （严格笔 walk-forward：15 格全填满 -0.04%/笔，只放过线格 +0.57%/笔、日级 t 2.84）
     */
    static double[] mapTac(List<double[]> tacs, int mkt, int b, java.util.Map<String, String> picks,
                           double[][][] grid) {
        double[] pick = pickRow(tacs, mkt, b, picks);
        if (pick == null) return null;
        if (grid != null && mkt >= 0 && mkt <= 2 && b >= 0 && b <= 4) {
            int h = (int) pick[4];
            if (h >= 1 && h <= 4) {
                double avg = grid[mkt][b][h - 1];
                if (avg < TAC_LINE) return null;      // 证据不足：这格今天不出手
            }
        }
        return pick;
    }

    static double[] pickRow(List<double[]> tacs, int mkt, int b, java.util.Map<String, String> picks) {
        if (tacs == null || tacs.isEmpty()) return null;
        String want = picks == null ? null : picks.get(mkt + "|" + b);
        if (want != null) {
            if (TacLib.OFF.equals(want)) return null;          // 这档显式不做
            for (int i = 0; i < tacs.size(); i++) {
                double[] x = tacs.get(i);
                if (TacLib.keyOf((int) x[0], (int) x[1], (int) x[2], (int) x[3], (int) x[4]).equals(want)) {
                    return x;
                }
            }
            // 手动指定的那条已不在新表里（表重算过）→ 落到默认，不让这个槽空着
        }
        double[] best = null; double bs = -1e18;
        for (int i = 0; i < tacs.size(); i++) {
            double[] x = tacs.get(i);
            if ((int) x[0] != mkt) continue;
            if (b < (int) x[1] || b > (int) x[2]) continue;
            double sc = 0.5 * x[6] + 0.5 * (x.length > 11 ? x[11] : 0);
            if (best == null || sc > bs + 1e-9
                    || (Math.abs(sc - bs) <= 1e-9 && x[9] > best[9])) {
                bs = sc;
                best = x;
            }
        }
        return best;
    }

    static String tacName(int mkt, int blo, int bhi, int oo, int hold) {
        String b = blo == bhi ? String.valueOf(blo) : (blo + "-" + bhi);
        String o = oo < 0 ? "" : "｜次日低开≤" + oo + "%";
        return Data.MKT2LB[mkt] + "｜加分" + b + o + "｜持T+" + hold;
    }

    static String cond(int oo) {
        return oo < 0 ? "次日开盘不限低开" : ("次日低开≤" + oo + "% 才买");
    }

    static String how(Data.Row r, int b, int hold, int oo, double perday, double n) {
        String cls = "A".equals(r.t1) ? "A" : ("B".equals(r.t1) ? "B" : "C");
        double stop = r.stop > 0 ? r.stop : r.failPx;
        String mul = r.atrMul > 0 ? ("｜" + Fmt.fmt(r.atrMul, 1) + "×ATR") : "";
        String src = (r.atrMul > 0 && r.atrMul <= 1.5 && r.stop > 0 && r.zd > 0
                && Math.abs(r.stop - r.zd) < 0.02) ? "结构位" : "1×ATR";
        return "今收" + Fmt.fmt(r.price, 2) + "，结构" + cls + "，加分" + b + "/5；"
                + cond(oo) + "，T+2 收盘主卖、T+4 收盘必清；跌破 " + Fmt.fmt(stop, 2)
                + "（" + src + mul + "）1 分钟触价即提醒；样本 " + (int) n + " 笔，笔均净 "
                + Num.pct(perday);
    }

    static double num(String s) {
        try { return Double.parseDouble(s.trim()); } catch (Throwable e) { return 0; }
    }

    /** 槽位 → 档位时点（面板头部要能看出「11:32 选的那一版」） */
    static String batchOf(String slot) {
        if ("am".equals(slot)) return "11:32";
        if ("rv".equals(slot)) return "14:45";
        if ("pm".equals(slot)) return "15:05";
        if ("op".equals(slot)) return "09:31";
        return "手动 " + hm();
    }

    static double round1(double v) { return Math.round(v * 10) / 10.0; }
    static double round2(double v) { return Math.round(v * 100) / 100.0; }
    static double round3(double v) { return Math.round(v * 1000) / 1000.0; }
}
