package com.doubao.chanlun;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;

/**
 * 11.25.0：次日冲高候选（打板型）。
 *
 * 全部输入都来自本机已有表，不联网、不新拉数据：
 *   lhb.json    —— 净买 net / 单席占比 top1 / 机构·北向·游资净额 / 席位历史 3 日胜率 prob / 连板 lb / MA20 偏离 / 当日涨幅
 *   board.json  —— 板块归属（Data.bkName），按板块合计净额、上榜只数、最高板、均涨
 *   seats.json  —— 买五席位「次日收盘中位」（90 日回溯的真实统计）
 *   pick*.json  —— 是否在名单（命中时带 T+ 持有期历史胜率）
 *
 * 三条底线（页面必须照写）：
 *  1) 这是「按历史统计排序的观察清单」，不是涨停概率，也不是收益预测；
 *  2) prob 是席位历史 3 日上涨概率，不是本票次日上涨概率；
 *  3) 净买是上榜下限，不是全市场主力净额。
 */
public final class Tomorrow {

    public static final class C {
        public String code = "", nm = "", bk = "";
        public double score = 0;
        public String grade = "";
        public double chg = 0, net = 0;
        public double top1 = -1, prob = Double.NaN, m20 = Double.NaN, nextMed = Double.NaN;
        public int lb = -1;
        public double bkNet = 0;
        public int bkRank = 0, bkN = 0;
        /** 该板块在全市场（stockflow 全样本）里的主力净流入与名次，比「只统计上榜票」可靠 */
        public double bkMf = Double.NaN;
        public int bkRankMf = 0, bkMfN = 0;
        /** 净买占成交额比（%）；龙虎榜净买 / 当日成交额 */
        public double netRate = 0;
        /** 四段小分：板块 / 席位 / 结构 / 资金（含减分前） */
        public double sBk = 0, sSeat = 0, sStru = 0, sFund = 0, sPen = 0;
        public String lead = "";
        public String pick = "";
        public final ArrayList<String> why = new ArrayList<String>();
        public final ArrayList<String> risk = new ArrayList<String>();
    }

    /** 分档线：S ≥75、A 60–74、B 45–59，低于 45 不进候选 */
    static String grade(double s) {
        if (s >= 75) return "S";
        if (s >= 60) return "A";
        if (s >= 45) return "B";
        return "";
    }

    /** 买五里非通道席位的次日收盘中位（与 LhbActivity.nextMed 同一口径，这里给候选页用） */
    static double nextMed(Lhb.F f) {
        if (f == null) return Double.NaN;
        ArrayList<Double> v = new ArrayList<Double>();
        for (int i = 0; i < f.b.size(); i++) {
            Lhb.S s = f.b.get(i);
            if (Seat.channel(s.n)) continue;
            Seat.F sf = Seat.get(s.n);
            if (sf != null) v.add(sf.cl);
        }
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        int m = v.size() / 2;
        return v.size() % 2 == 1 ? v.get(m) : (v.get(m - 1) + v.get(m)) / 2;
    }

    /**
     * @param pickOf 代码 -> 名单文案（可为空 Map），由调用方从 pick 表传入，缺省不影响打分
     */
    public static ArrayList<C> build(Context c, HashMap<String, String> pickOf) {
        ArrayList<C> out = new ArrayList<C>();
        if (!Lhb.ok()) return out;

        // ① 板块合计：净额 / 上榜只数 / 最高板 / 均涨
        HashMap<String, double[]> agg = new HashMap<String, double[]>();
        for (String code : Lhb.codes()) {
            Lhb.F f = Lhb.of(code);
            if (f == null) continue;
            String bk = Data.bkName(c, code);
            if (bk == null || bk.length() == 0) bk = "未归类";
            double[] a = agg.get(bk);
            if (a == null) { a = new double[]{0, 0, 0, 0}; agg.put(bk, a); }
            a[0] += f.net;                 // 合计净额（万元）
            a[1] += 1;                     // 上榜只数
            if (f.lb > a[2]) a[2] = f.lb;  // 最高板
            a[3] += f.chg;                 // 均涨（最后除以只数）
        }
        // ② 板块净额排名（只在「有票上榜的板块」里排，未归类不参与名次）
        final HashMap<String, Integer> rank = new HashMap<String, Integer>();
        ArrayList<String> bs = new ArrayList<String>();
        for (String k : agg.keySet()) if (!"未归类".equals(k)) bs.add(k);
        Collections.sort(bs, new Comparator<String>() {
            @Override public int compare(String x, String y) {
                return Double.compare(agg.get(y)[0], agg.get(x)[0]);
            }
        });
        for (int i = 0; i < bs.size(); i++) rank.put(bs.get(i), i + 1);
        int bkN = bs.size();

        // ②' 板块主力净流入全市场分位：用 stockflow 的 b 段（255 个细分行业、每板块 4—120 只成分），
        //     而不是「只在上榜票里比净额」——实测 45 个有票上榜的板块里 35 个只有 1 只，
        //     单票 2.48 亿就能把「计算机」排到第 3，而同板块全样本其实是净流出 18.5 亿。
        final HashMap<String, Integer> mfRank = new HashMap<String, Integer>();
        int mfN = 0;
        if (StockFlow.ok()) {
            ArrayList<String> sb = new ArrayList<String>();
            for (String k : StockFlow.B.keySet()) {
                double m = StockFlow.mf(k);
                if (!Double.isNaN(m)) sb.add(k);
            }
            Collections.sort(sb, new Comparator<String>() {
                @Override public int compare(String x, String y) {
                    return Double.compare(StockFlow.mf(y), StockFlow.mf(x));
                }
            });
            mfN = sb.size();
            for (int i = 0; i < mfN; i++) mfRank.put(sb.get(i), i + 1);
        }

        for (String code : Lhb.codes()) {
            Lhb.F f = Lhb.of(code);
            if (f == null) continue;
            C o = new C();
            o.code = code;
            o.nm = f.nm == null || f.nm.isEmpty() ? code : f.nm;
            // 避雷：ST / *ST / 退市整理不进候选（名称里带标记的一律剔除，不做特殊照顾）
            if (o.nm.indexOf("ST") >= 0 || o.nm.indexOf("退") >= 0) continue;
            o.chg = f.chg; o.net = f.net; o.lb = f.lb;
            o.top1 = f.top1; o.prob = f.prob; o.m20 = f.m20;
            o.bk = Data.bkName(c, code);
            if (o.bk == null || o.bk.length() == 0) o.bk = "未归类";
            double[] a = agg.get(o.bk);
            o.bkNet = a == null ? 0 : a[0];
            Integer rk = rank.get(o.bk);
            o.bkRank = rk == null ? 0 : rk;
            o.bkN = bkN;
            o.pick = pickOf == null ? "" : (pickOf.get(code) == null ? "" : pickOf.get(code));
            o.nextMed = nextMed(f);
            o.lead = Lhb.verdict(f);

            double sBk = 0, sSeat = 0, sStru = 0, sFund = 0;
            o.bkMf = StockFlow.mf(o.bk);
            o.bkMfN = mfN;
            Integer rkmf = mfRank.get(o.bk);
            o.bkRankMf = rkmf == null ? 0 : rkmf.intValue();

            // ③ 板块强度 35：全板块主力净流入分位 15 + 上榜只数 7 + 最高板 6 + 均涨 7
            if (o.bkRankMf > 0) {
                double pct = mfN <= 1 ? 1.0 : 1.0 - ((double) (o.bkRankMf - 1)) / (mfN - 1);
                sBk += 15 * pct;
            }
            if (a != null) {
                sBk += Math.min(7, a[1] * 2);                     // 一只上榜 2 分，四只封顶
                sBk += Math.min(6, a[2] * 2);                     // 最高板 1 板 2 分
                double avg = a[3] / Math.max(1, a[1]);
                sBk += Math.max(0, Math.min(7, avg / 10.0 * 7));  // 均涨 10% 给满
            }

            // ④ 席位质量 25：历史 3 日胜率 13 + 单席占比 7 + 机构主导 5
            if (!Double.isNaN(f.prob)) sSeat += Math.max(0, Math.min(13, f.prob / 80.0 * 13));
            if (f.top1 > 0) sSeat += Math.min(7, f.top1 * 14);       // 0.5 → 7 分满
            double buy = f.org + f.north + f.brk;
            if (buy > 0) sSeat += 5 * Math.max(0, Math.min(1, f.org / buy));

            // ⑤ 结构强度 25：连板 10 + MA20 6 + 涨幅 6 + 名单 3
            if (f.lb >= 4) sStru += 10;
            else if (f.lb == 3) sStru += 8;
            else if (f.lb == 2) sStru += 5;
            else if (f.lb == 1) sStru += 2;
            if (!Double.isNaN(f.m20)) {
                if (f.m20 >= 0 && f.m20 <= 15) sStru += 6;
                else if (f.m20 > -5 && f.m20 < 0) sStru += 3;
            }
            if (f.chg >= 3 && f.chg <= 7) sStru += 6;
            else if (f.chg > 7 && f.chg < 9.5) sStru += 4;
            else if (f.chg >= 2 && f.chg < 3) sStru += 3;
            else if (f.chg >= 9.5) sStru += 1;
            if (!o.pick.isEmpty()) sStru += 3;

            // ⑥ 资金强度 15：净买占成交额比（龙虎榜净买 / 当日成交额），这是「买盘占交易量」的直接度量
            double rate = f.amt > 0 ? f.net / f.amt * 100.0 : 0;
            o.netRate = rate;
            if (rate >= 20) sFund += 15;
            else if (rate >= 10) sFund += 11;
            else if (rate >= 5) sFund += 7;
            else if (rate > 0) sFund += 4;

            // ⑦ 减分：净买为负 / 只有股通 / 过热 / 高位接力 / 收跌
            double pen = 0;
            if (f.net < 0) pen -= 10;
            if (f.brk <= 0 && f.north > 0) pen -= 6;
            if (!Double.isNaN(f.m20) && f.m20 > 40) pen -= 8;
            else if (!Double.isNaN(f.m20) && f.m20 > 25) pen -= 5;
            if (f.lb >= 4 && !Double.isNaN(f.m20) && f.m20 > 30) pen -= 6;  // 高位连板接力
            if (f.chg < 0) pen -= 8;

            double s = sBk + sSeat + sStru + sFund + pen;
            s = Math.max(0, Math.min(100, s));
            o.sBk = sBk; o.sSeat = sSeat; o.sStru = sStru; o.sFund = sFund; o.sPen = pen;
            o.score = s;
            o.grade = grade(s);
            if (o.grade.isEmpty()) continue;

            // ⑦ 理由与风险：只用字段拼，不写推断
            if (o.bkRankMf > 0 && o.bkMfN > 0 && o.bkRankMf <= 40)
                o.why.add("板块主力净第 " + o.bkRankMf + "/" + o.bkMfN);
            if (a != null && a[1] >= 2) o.why.add("同板块 " + ((int) a[1]) + " 只上榜");
            if (f.lb >= 2) o.why.add(f.lb + " 板");
            if (rate >= 10) o.why.add("净买占成交额 " + Num.pct(rate, 1));
            if (f.brk >= f.org && f.brk >= f.north && f.brk > 0) o.why.add("游资主导 " + Num.amtSigned(f.brk / 1e4));
            else if (f.org > 0 && f.org >= f.brk) o.why.add("机构主导 " + Num.amtSigned(f.org / 1e4));
            if (!Double.isNaN(f.prob)) o.why.add("席位历史3日胜率 " + Num.pct(f.prob, 0));
            if (f.top1 >= 0.5) o.why.add("单席占 " + Num.pct(f.top1 * 100, 0));
            if (!o.pick.isEmpty()) o.why.add("名单内 " + o.pick);
            if (!Double.isNaN(f.m20)) o.why.add("MA20 " + Num.pct(f.m20, 1));

            o.risk.add("净买是上榜下限、不是全市场主力净额；S 档也可能直接低开");
            if (f.chg >= 9.5) o.risk.add("当日已近涨停，次日高开属情绪透支");
            if (rate >= 20) o.risk.add("净买已占成交额 " + Num.pct(rate, 0) + "，换手接近单边");
            if (f.net <= 0) o.risk.add("净买为负（上榜但净卖出）");
            if (!Double.isNaN(o.bkMf) && o.bkMf < 0)
                o.risk.add("所属板块全样本净流出 " + Num.amtSigned(o.bkMf) + "，板块合力不足");
            if (o.bkRankMf == 0) o.risk.add("板块资金流表未覆盖该板块，板块项按 0 计");
            if (!Double.isNaN(f.m20) && f.m20 > 25) o.risk.add("远离 MA20 " + Num.pct(f.m20, 0) + "，回踩风险");
            if (f.lb >= 4 && !Double.isNaN(f.m20) && f.m20 > 30)
                o.risk.add(f.lb + " 板且远离 MA20，高位接力");
            if (f.brk <= 0 && f.north > 0) o.risk.add("只有股通没有游资，承接偏被动");

            out.add(o);
        }

        Collections.sort(out, new Comparator<C>() {
            @Override public int compare(C x, C y) { return Double.compare(y.score, x.score); }
        });

        // ⑧ 每股板块最多 2 只、全页最多 10 只——避免整页变成某个板块专场
        ArrayList<C> cap = new ArrayList<C>();
        HashMap<String, Integer> per = new HashMap<String, Integer>();
        for (C o : out) {
            Integer k = per.get(o.bk);
            int n = k == null ? 0 : k;
            if (n >= 2) continue;
            per.put(o.bk, n + 1);
            cap.add(o);
            if (cap.size() >= 10) break;
        }
        crownTop(cap);
        return cap;
    }

    /** 11.28.0：S 档不靠绝对分（真实数据最高 68，S≥75 结构上不可达、永远空档），
     *  改成「当日唯一最高分加冕」：唯一最高、且不低于 A 线（60）的第一名记为 S，分数不变。
     *  并列第一不加冕——并列时称谁都像偏心。空了就空着，不为了凑档降线。 */
    static void crownTop(java.util.ArrayList<C> ls) {
        if (ls == null) return;
        // 先把 score>=75 自动得来的 S 全部降回 A/B：S 从此只有一个来源——下面的加冕。
        // 否则并列第一且两只都 ≥75 时会同时出现两个 S，跟「唯一最高」自相矛盾。
        for (int i = 0; i < ls.size(); i++) {
            C c = ls.get(i);
            if ("S".equals(c.grade)) c.grade = (c.score >= 60) ? "A" : "B";
        }
        if (ls.size() == 1) {
            if (ls.get(0).score >= 60) ls.get(0).grade = "S";
            return;
        }
        C a = ls.get(0), b = ls.get(1);
        if (a.score >= 60 && a.score > b.score) a.grade = "S";
    }
}
