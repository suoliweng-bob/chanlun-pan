package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 11.4.0：板块页（全市场口径）。
 *
 * 从池行 / 全池诊断卡 / 详情页顶部的板块标签点进来，回答两件事：
 *   ① 这个板块里全市场有哪些票（board.json 5194 只，手机只读文件、不联网）
 *   ② 今日名单在这个板块押了几只、整张名单压在几个板块上（集中度）
 *
 * 11.3.x 的口径是「本机三处并集」，覆盖只有我盯的那几十只；11.4.0 换成产线每天刷新的
 * code→板块表，覆盖面直接到 5194 只。仍然不给板块当日涨幅——细分行业涨幅本地没有数据源，
 * 拿东财一级的涨幅贴上去就是错信息，宁可空着。
 *
 * 只陈列不推荐：同板块扎堆是集中度风险信息，页面里不出现金色（金＝动手），不给排序建议。
 */
public class BlockActivity extends Activity {

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    // 11.6.8：页面级共享——本机缓存行、从池行进来的那只票、它在板块内的涨幅排名
    java.util.HashMap<String, JSONObject> _rm = new java.util.HashMap<String, JSONObject>();
    List<JSONObject> _ps = new ArrayList<JSONObject>();
    LinearLayout _body;
    int _filter = 0;            // 0 全部 / 1 只看有行情 / 2 只看名单+池
    int _rank = 0;              // 11.8.2 排名档：0 全部 / 10 / 20 / 50（本板块当日涨幅名次）
    int _cap = 0;               // 11.8.2 市值档：0 全部 / 1 <50亿 / 2 50-200亿 / 3 ≥200亿（流通）
    final HashMap<String, Integer> _rk = new HashMap<String, Integer>();      // 涨幅名次（默认口径）
    final HashMap<String, Integer> _rkCap = new HashMap<String, Integer>();   // 11.8.5：市值名次
    final HashMap<String, Integer> _rkAmt = new HashMap<String, Integer>();   // 11.8.10：成交额名次（用户要求按额排）
    // 11.9.1：结构分名次。叫「按结构分排」不叫推荐——同板块里谁的结构最好，是陈列，不是买入排序
    final HashMap<String, Integer> _rkSc = new HashMap<String, Integer>();
    LinearLayout _sink = null;       // 11.8.8：卡片挂载点（列表上方的 _head 或列表后的折叠容器）
    LinearLayout _exam = null, _ann = null, _note = null;
    TextView _mineLine = null;
    int _qTotal = 0;                  // 11.8.8：本板块成分只数（定调行「x/y 只」用）
    android.os.Handler _qWatch;       // 11.21.0：行情无回执看门狗（页面退出要撤掉，否则泄漏 Activity）
    int _cardN = 0;                   // 11.21.0：本次挂载已画的卡数（前四张做入场淡入，用它排序）
    boolean _sortOn = false;   // 11.8.5：排序态——一旦排序就改单列表，四段分组仅在不排序时成立
    int _skey = 0;             // 0 涨跌幅 / 1 流通市值 / 2 成交额 / 3 结构分
    boolean _sasc = false;     // false 降序 / true 升序
    String _chgLead = "", _amtLead = "";   // 11.8.3：板块龙一（涨幅）/ 资金龙一（成交额）
    String _q = "";             // 本地搜索串
    // 11.8.11：筛选与排序收成两个入口，选项不再铺在页面上（展开的胶囊要横滑才知道有什么）
    TextView _facBtn = null, _sortBtn = null;
    LinearLayout _chipRow = null;    // 生效条件条（一条一个 ×，点即撤）
    LinearLayout _head;         // 11.7.2：四个专业视角行的容器
    String _bk = "";
    String _self = "";
    int _rankK = 0, _rankN = 0;
    // 11.8.0：全板块实时报价（本机没缓存的票也有价），code -> {开,昨收,现价,量(股),额(亿),报价时刻}
    final HashMap<String, double[]> _bq = new HashMap<String, double[]>();
    final HashMap<String, TextView> _bqCell = new HashMap<String, TextView>();
    TextView _qLine = null;
    // 11.9.2：板块主力净流入（当日累计，按成分加总）。NaN＝还没取/取不到，不补 0
    double _flowMain = Double.NaN;
    int _flowN = 0, _flowTot = 0;
    boolean _flowTried = false;
    // 11.9.10：逐只净额，供「按主力净额排序」用；同一张榜只允许一个源（新浪优先，东财兜底）
    final HashMap<String, double[]> _flowMap = new HashMap<String, double[]>();
    int _flowIn = 0;            // 净流入家数（净额>0）。加总为 0 的板块靠它区分「分歧」与「冷清」
    String _flowSrc = "";       // "新浪" / "东财" / "" —— 写进界面，别让用户以为两个数是同一口径
    final HashMap<String, Integer> _rkFlow = new HashMap<String, Integer>();  // 11.9.10：净额名次
    LinearLayout _heatBox = null;   // 11.8.4：板块热度卡的内部容器，报价到位后重填

    /** 缓存行（code → 完整 JSON）：状态、量、额都从这里取，口径与池行同源 */
    java.util.HashMap<String, JSONObject> rowsMap() {
        java.util.HashMap<String, JSONObject> m = new java.util.HashMap<String, JSONObject>();
        try {
            String s = Store.cache(this);
            if (s != null && s.length() > 2) {
                org.json.JSONArray rows = new JSONObject(s).optJSONArray("rows");
                if (rows != null) {
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject o = rows.optJSONObject(i);
                        if (o != null) m.put(o.optString("code", ""), o);
                    }
                }
            }
        } catch (Throwable ignore) { }
        return m;
    }

    /** 本机样本统计：只算有行情的三段（名单/池/缓存），全市场其余不参与 */
    static class Stat {
        int n, up, dn, amtN;
        double med, amtT, amtP;
    }

    Stat stat(List<JSONObject> ps, java.util.HashMap<String, JSONObject> rm) {
        Stat st = new Stat();
        java.util.ArrayList<Double> chs = new java.util.ArrayList<Double>();
        for (int i = 0; i < ps.size(); i++) {
            JSONObject o = ps.get(i);
            if ("全市场".equals(o.optString("tag", ""))) continue;
            double ch = o.optDouble("chg", Double.NaN);
            if (!Double.isNaN(ch) && !Double.isInfinite(ch)) {
                chs.add(ch);
                if (ch > 0) st.up++;
                else if (ch < 0) st.dn++;
            }
            JSONObject r = rm.get(o.optString("code", ""));
            if (r != null) {
                double a = r.optDouble("amt", 0), p = r.optDouble("amtp", 0);
                if (a > 0 && p > 0) { st.amtT += a; st.amtP += p; st.amtN++; }
            }
        }
        st.n = chs.size();
        if (st.n > 0) {
            java.util.Collections.sort(chs);
            st.med = st.n % 2 == 1 ? chs.get(st.n / 2)
                    : (chs.get(st.n / 2 - 1) + chs.get(st.n / 2)) / 2.0;
        }
        return st;
    }

    /** 段内中位（有行情的才参与）：返回「+1.20%」或空串（样本不足 3 只不给） */
    String secMedian(List<JSONObject> ps, String tag) {
        java.util.ArrayList<Double> chs = new java.util.ArrayList<Double>();
        for (int i = 0; i < ps.size(); i++) {
            JSONObject o = ps.get(i);
            if (!tag.equals(o.optString("tag", ""))) continue;
            double ch = o.optDouble("chg", Double.NaN);
            if (!Double.isNaN(ch) && !Double.isInfinite(ch)) chs.add(ch);
        }
        if (chs.size() < 3) return "";
        java.util.Collections.sort(chs);
        double m = chs.size() % 2 == 1 ? chs.get(chs.size() / 2)
                : (chs.get(chs.size() / 2 - 1) + chs.get(chs.size() / 2)) / 2.0;
        return Num.pct(m);
    }

    /**
     * 11.7.2：投资人的四个问题，全部用本机已有数据算，缺的就不写。
     * ① 相对强度（对沪深300，当日）；② 内部分化（σ/涨跌停/领涨占比）；
     * ③ 我的暴露（池与名单里的占比 + 持仓等权浮盈）；④ 位置与宽度（60 日分位 + MA20 上方占比）。
     * 5 日 / 20 日相对强度需要板块强度时序，本机还没有——不拿别的口径凑。
     */
    void addProLines(List<JSONObject> ps, java.util.HashMap<String, JSONObject> rm) {
        java.util.ArrayList<Double> chs = new java.util.ArrayList<Double>();
        java.util.ArrayList<String[]> ranked = new java.util.ArrayList<String[]>();
        int upLimit = 0, dnLimit = 0, upN = 0, dnN = 0, flatN = 0;
        double absTop3 = 0, absSum = 0;
        double posSum = 0; int posN = 0;
        int above20 = 0, maN = 0;
        for (int i = 0; i < ps.size(); i++) {
            JSONObject o = ps.get(i);
            String tg = o.optString("tag", "");
            if ("全市场".equals(tg)) continue;
            String code = o.optString("code", "");
            double ch = o.optDouble("chg", Double.NaN);
            if (Double.isNaN(ch) || Double.isInfinite(ch)) continue;
            chs.add(ch);
            ranked.add(new String[]{ch + "", o.optString("name", code)});
            absSum += Math.abs(ch);
            if (ch > 0) upN++; else if (ch < 0) dnN++; else flatN++;
            boolean wide = code.startsWith("30") || code.startsWith("68");
            double lim = wide ? 19.8 : 9.8;
            if (ch >= lim) upLimit++;
            if (ch <= -lim) dnLimit++;
            JSONObject r = rm.get(code);
            if (r != null) {
                double p60 = r.optDouble("p60", -1);
                if (p60 >= 0) { posSum += p60; posN++; }
                double ma20 = r.optDouble("ma20", 0), px = r.optDouble("price", 0);
                if (ma20 > 0 && px > 0) { maN++; if (px > ma20) above20++; }
            }
        }

        // 11.8.1：改成「分区卡片」——每块一个标题、一个色条，块与块之间留白。
        // 原先六行同样大小的灰字连排，读起来分不出哪块是强度、哪块是我的仓位。
        if (chs.size() < 5) {
            LinearLayout b0 = secCard("本机样本");
            kv(b0, "样本", "不足 5 只（" + chs.size() + " 只），四问从略；整体强弱看上面「全板块」那一行", Palette.TXT4);
            return;
        }

        java.util.Collections.sort(ranked, new java.util.Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                return Double.compare(Double.parseDouble(b[0]), Double.parseDouble(a[0]));
            }
        });
        for (int i = 0; i < Math.min(3, ranked.size()); i++) absTop3 += Math.abs(Double.parseDouble(ranked.get(i)[0]));

        java.util.ArrayList<Double> s1 = new java.util.ArrayList<Double>(chs);
        java.util.Collections.sort(s1);
        double med = s1.size() % 2 == 1 ? s1.get(s1.size() / 2) : (s1.get(s1.size() / 2 - 1) + s1.get(s1.size() / 2)) / 2.0;

        double avg = 0;
        for (int i = 0; i < chs.size(); i++) avg += chs.get(i);
        avg /= chs.size();
        double var = 0;
        for (int i = 0; i < chs.size(); i++) var += (chs.get(i) - avg) * (chs.get(i) - avg);
        double sd = Math.sqrt(var / chs.size());
        String dis = sd < 1.5 ? "低" : sd < 3 ? "中" : "高";
        double topShare = absSum > 0 ? absTop3 / absSum : 0;

        // ── 卡①：强度（主数字放大，副信息降级） ──
        LinearLayout b1 = secCard("板块强度");
        big(b1, "中位 " + sgn(med) + "%", med > 0 ? Palette.UP : med < 0 ? Palette.DOWN : Palette.TXT2,
                chs.size() + " 只样本 · " + upN + " 涨 " + dnN + " 跌"
                        + (flatN > 0 ? " " + flatN + " 平" : "")
                        + (upLimit + dnLimit > 0 ? " · 涨停 " + upLimit + " 跌停 " + dnLimit : ""));
        JSONObject hs = Data.idxSnap(this, "sh000300");
        double hsChg = hs == null ? Double.NaN : hs.optDouble("chgp", Double.NaN);
        if (!Double.isNaN(hsChg)) {
            double rs = med - hsChg;
            kv(b1, "相对强度", sgn(med) + "% − 沪深300 " + sgn(hsChg) + "% = " + sgn(rs) + "pct"
                    + (rs > 0 ? "（跑赢）" : rs < 0 ? "（跑输）" : ""),
                    rs > 0 ? Palette.UP : rs < 0 ? Palette.DOWN : Palette.TXT3);
        }

        // ── 卡②：结构（分化 / 位置 / 历史） ──
        LinearLayout b2 = secCard("结构");
        kv(b2, "分化", dis + "（σ" + Fmt.fmt(sd, 1) + "）｜涨停 " + upLimit + " 跌停 " + dnLimit
                + "｜领涨 " + ranked.get(0)[1] + " " + sgn(Double.parseDouble(ranked.get(0)[0])) + "%",
                topShare > 0.6 ? Palette.WARN : Palette.TXT2);
        if (topShare > 0.6 && ranked.size() >= 5) {
            kv(b2, "集中", "前三只占全部涨跌幅 " + Math.round(topShare * 100) + "%——一枝独秀，跟风盘弱，别按板块整体强读",
                    Palette.WARN);
        }
        if (posN > 0 && maN > 0) {
            double pm = posSum / posN;
            String zone = pm >= 0.7 ? "高位" : pm <= 0.3 ? "低位" : "中段";
            kv(b2, "位置", Math.round(pm * 100) + "% 分位（" + zone + "）｜站上 MA20 的 " + above20 + "/" + maN
                    + "（本机 " + maN + " 只）", Palette.TXT2);
        } else {
            kv(b2, "位置", "本机没有日线，分位与 MA20 宽度给不了", Palette.TXT4);
        }

        // 顺带把今天这一刻记进板块强度历史（交易日、样本 ≥5 才记；非交易日不记，避免同一 T 日重复）
        double amtT = 0, amtP = 0;
        for (int i = 0; i < ps.size(); i++) {
            JSONObject r = rm.get(ps.get(i).optString("code", ""));
            if (r == null) continue;
            double a = r.optDouble("amt", 0), p = r.optDouble("amtp", 0);
            if (a > 0 && p > 0) { amtT += a; amtP += p; }
        }
        final double ratio = amtP > 0 ? amtT / amtP : 0;
        if (PickLocal.tradeDay()) {
            BkHist.note(this, _bk, Data.todayYmd(), chs.size(), med, above20, maN, ratio);
        }
        JSONArray hser = BkHist.series(this, _bk);
        if (hser.length() >= 3) {
            StringBuilder hb = new StringBuilder();
            double c5 = BkHist.cum(hser, 5), c10 = BkHist.cum(hser, 10);
            if (!Double.isNaN(c5)) hb.append("5 日累计 ").append(sgn(c5)).append("%");
            if (!Double.isNaN(c10)) hb.append(hb.length() > 0 ? " ｜ " : "").append("10 日累计 ").append(sgn(c10)).append("%");
            hb.append("（").append(hser.length()).append(" 个交易日）");
            int[] rk = BkHist.rank(this, _bk);
            if (rk != null) hb.append(" ｜ 本机 ").append(rk[1]).append(" 板块第 ").append(rk[0]);
            kv(b2, "强度历史", hb.toString(), Palette.TXT3);
        }

        // ── 卡③：我的（只有真有池/名单/持仓时才出现） ──
        int inPool = 0, poolAll = 0;
        List<String[]> pl = Data.poolList(this);
        poolAll = pl.size();
        double flSum = 0; int flN = 0;
        for (int i = 0; i < ps.size(); i++) {
            JSONObject o = ps.get(i);
            if (!"池".equals(o.optString("tag", ""))) continue;
            inPool++;
            String code = o.optString("code", "");
            double cost = Store.holdCost(this, code);
            JSONObject r = rm.get(code);
            double px = r == null ? o.optDouble("price", 0) : r.optDouble("price", 0);
            if (cost > 0 && px > 0) { flSum += (px / cost - 1) * 100; flN++; }
        }
        int[] pkx = pkStat(_bk);
        if (inPool > 0 || pkx[1] > 0 || flN > 0) {
            LinearLayout b3 = secCard("我的");
            StringBuilder eb = new StringBuilder();
            eb.append("占池 ").append(inPool).append("/").append(poolAll);
            if (pkx[0] > 0) eb.append(" ｜ 占名单 ").append(pkx[1]).append("/").append(pkx[0]);
            kv(b3, "我的暴露", eb.toString(), Palette.TXT2);
            if (flN > 0) {
                double fl = flSum / flN;
                kv(b3, "持仓浮盈", sgn(fl) + "%（" + flN + " 只等权）", fl > 0 ? Palette.UP : fl < 0 ? Palette.DOWN : Palette.TXT3);
            }
        }
    }

    /**
     * 11.7.4：本板块近 3 个交易日公告聚合；11.7.8：每条可点，点开看原文。
     * 只查样本里涨幅波动最大的 10 只（有行情才进样本），串行拉，异步回填。
     * 接口全失败时写「接口无数据」，不写「无公告」——两者含义不同。
     */
    void addAnnCard(List<JSONObject> ps) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        _head.addView(box);
        final TextView head = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        head.setText("近 3 个交易日公告 取数中…");
        head.setLineSpacing(dp(2), 1f);
        head.setPadding(0, dp(1), 0, dp(2));
        box.addView(head);

        final java.util.ArrayList<String[]> picks = new java.util.ArrayList<String[]>();
        java.util.ArrayList<JSONObject> tmp = new ArrayList<JSONObject>(ps);
        java.util.Collections.sort(tmp, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Double.compare(Math.abs(b.optDouble("chg", 0)), Math.abs(a.optDouble("chg", 0)));
            }
        });
        for (int i = 0; i < tmp.size() && picks.size() < 10; i++) {
            String code = tmp.get(i).optString("code", "");
            if (code.length() != 6) continue;
            String nm = tmp.get(i).optString("name", "");
            if (nm.isEmpty()) nm = code;
            picks.add(new String[]{code, nm});
        }
        if (picks.isEmpty()) {
            head.setText("近 3 个交易日公告 无样本，不查");
            return;
        }

        new Thread(new Runnable() { @Override public void run() {
            // 每条：{票名, 日期, 标题, art_code, 代码}
            final java.util.ArrayList<String[]> hits = new java.util.ArrayList<String[]>();
            int fail = 0;
            for (int i = 0; i < picks.size(); i++) {
                java.util.List<String[]> l = null;
                try { l = Data.annList(BlockActivity.this, picks.get(i)[0], 3); } catch (Throwable ignore) { }
                if (l == null) { fail++; continue; }
                for (int k = 0; k < l.size(); k++) {
                    String[] it = l.get(k);
                    hits.add(new String[]{picks.get(i)[1], it[0], it[1],
                            it.length > 2 ? it[2] : "", picks.get(i)[0]});
                }
            }
            // 风险向排前面，其余按日期新→旧
            java.util.Collections.sort(hits, new java.util.Comparator<String[]>() {
                @Override public int compare(String[] a, String[] b) {
                    boolean ra = Data.annRisk(a[2]), rb = Data.annRisk(b[2]);
                    if (ra != rb) return ra ? -1 : 1;
                    return b[1].compareTo(a[1]);
                }
            });
            final int fFail = fail;
            runOnUiThread(new Runnable() { @Override public void run() {
                int n = picks.size();
                box.removeAllViews();
                box.addView(head);
                if (hits.isEmpty()) {
                    head.setText(fFail >= n
                            ? "近 3 个交易日公告 接口无数据（" + n + " 只均失败）"
                            : "近 3 个交易日公告 无（查了 " + n + " 只，公告接口正常）");
                    if (fFail >= n) {
                        // 11.24.0：全失败原来只能「等下次刷新」——给个当场重试的入口，
                        // 重新走同一批样本，失败态区分不变（失败 ≠ 没公告）。
                        TextView again = Ui.t(BlockActivity.this, Ui.TS_MICRO, Palette.ACCENT);
                        again.setText("重试 ›");
                        again.setPadding(0, dp(2), 0, dp(2));
                        again.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                try {
                                    android.view.ViewParent pv = box.getParent();
                                    if (pv instanceof LinearLayout) ((LinearLayout) pv).removeView(box);
                                    addAnnCard(_ps);
                                } catch (Throwable ignore) { }
                            }
                        });
                        box.addView(again);
                    }
                    return;
                }
                head.setText("近 3 个交易日公告 " + hits.size() + " 条 / 查了 " + n + " 只 ｜ 点一条看原文");
                int show = Math.min(hits.size(), 5);
                for (int i = 0; i < show; i++) {
                    box.addView(annRow(hits.get(i)));
                }
                if (hits.size() > show) {
                    TextView more = Ui.t(BlockActivity.this, Ui.TS_MICRO, Palette.TXT4);
                    more.setText("还有 " + (hits.size() - show) + " 条，去个股详情页看");
                    more.setPadding(0, dp(1), 0, dp(1));
                    box.addView(more);
                }
                if (fFail > 0) {
                    TextView bad = Ui.t(BlockActivity.this, Ui.TS_MICRO, Palette.TXT4);
                    bad.setText("（" + fFail + " 只取数失败，已跳过）");
                    bad.setPadding(0, dp(1), 0, dp(1));
                    box.addView(bad);
                }
                TextView tip = Ui.t(BlockActivity.this, Ui.TS_MICRO, Palette.TXT4);
                tip.setText("公告只作事件提示，影响要自己看原文");
                tip.setPadding(0, dp(1), 0, dp(2));
                box.addView(tip);
            } });
        } }).start();
    }

    /** 11.8.0：板块全部成分的实时报价（一次分片请求，60 秒内复用），拿到后刷新头部与无行情行的价格 */
    void loadBlockQuotes() {
        final java.util.ArrayList<String> codes = new java.util.ArrayList<String>();
        for (int i = 0; i < _ps.size(); i++) {
            String c = _ps.get(i).optString("code", "");
            if (c.length() == 6) codes.add(c);
        }
        if (codes.isEmpty()) {
            // 11.21.0：0 成分原来直接 return，定调行就永远停在「取行情中…」——
            // 用户看到的是「加载中」，实际是本机表里没这个板块，等到天亮也不会有回执。
            runOnUiThread(new Runnable() { @Override public void run() {
                if (_qLine == null || isFinishing()) return;
                _qLine.setText(Data.bkReady()
                        ? ("本板块 0 只成分（本机表里查不到「" + _bk + "」）· 名字对不上表，点此重新拉表 ›")
                        : ("板块表没读到：" + Data.bkErr() + " · 点此去设置拉表 ›"));
                _qLine.setTextColor(Palette.WARN);
                _qLine.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try { startActivity(Router.settings(BlockActivity.this)); }
                        catch (Throwable ignore) { }
                    }
                });
            } });
            return;
        }
        new Thread(new Runnable() { @Override public void run() {
            final HashMap<String, double[]> m = new HashMap<String, double[]>();
            try {
                // 11.8.12：整板块一次交给 quoteBatch（内部 80 只/片、3 路并发）。原来页面层再按 30 只
                // 串行切：610 只要 21 个往返；且每一批都落在 PickTrack 的 3 秒复用窗口里，命中一只
                // 就整批短路（旧逻辑 `if (!m.isEmpty()) return m`），于是某些批只回了零星几只 ——
                // 这是「有的票没价」的第二层原因。
                java.util.HashMap<String, double[]> r = PickTrack.quoteBatch(codes);
                if (r != null) m.putAll(r);
            } catch (Throwable ignore) { }
            if (m.isEmpty()) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (_qLine != null) {
                        _qLine.setText("全板块 " + codes.size() + " 只 行情没取到（网络或接口问题，稍后重进）");
                    }
                } });
                return;
            }
            runOnUiThread(new Runnable() { @Override public void run() {
                _bq.clear();
                _bq.putAll(m);
                applyBlockQuotes(codes.size());
            } });
        } }).start();
    }

    /** 11.8.4：板块热度卡。骨架先建好，报价到了由 fillHeat 填——不依赖本机缓存，也不额外发请求：
     *  每只票的成交额与流通市值都在同一次 qt 响应里，两者一除就是换手，合计就是板块成交额。 */
    void addHeatCard() {
        // 11.24.1：原叫「板块热度」，和首页/总览那个「产线热度分 0-100」同名不同义——
        // 这一卡算的是换手中位与上涨占比，改叫「成交热度」并在结论里点明不是同一个指标。
        LinearLayout box = secCard("成交热度");
        _heatBox = new LinearLayout(this);
        _heatBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(_heatBox);
        TextView ph = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        ph.setText("取行情后给：成交额 · 换手 · 参与度 · 集中度");
        _heatBox.addView(ph);
    }

    /** 11.8.4：算热度。口径全部可复算：额来自 qt，换手＝额÷流通市值，分档规则写在页面上。 */
    /** 11.9.2：一个板块只取一次主力净流入（成分 80 只一批，最多两三批）
     *  11.9.10：源改成新浪优先——东财 push2 实测在云主机/SIM 环境全不可达；新浪整批失败才回退东财。
     *  回来后不只补一行：重算名次并整表重绘，否则「按主力净额排序」在数据到达后不生效。 */
    void fetchFlowOnce() {
        if (_flowTried) return;
        _flowTried = true;
        final java.util.ArrayList<String> codes = new java.util.ArrayList<String>(_bq.keySet());
        if (codes.isEmpty()) return;
        _flowTot = codes.size();
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.Map<String, double[]> m = Data.sinaFlowBatch(codes);
                String src = "新浪";
                if (m.isEmpty()) { m = Data.emFlowBatch(codes); src = "东财"; }
                final java.util.Map<String, double[]> mm = m;
                final String ssrc = src;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        _flowMap.clear();
                        double sum = 0;
                        int n = 0, in = 0;
                        java.util.Iterator<String> it = mm.keySet().iterator();
                        while (it.hasNext()) {
                            double[] v = mm.get(it.next());
                            if (v == null || v.length < 1) continue;
                            sum += v[0];
                            n++;
                            if (v[0] > 0) in++;
                        }
                        _flowN = n;
                        _flowIn = in;
                        _flowMain = n > 0 ? sum : Double.NaN;
                        _flowSrc = n > 0 ? ssrc : "";
                        if (n > 0) _flowMap.putAll(mm);
                        calcRank();
                        fillHeat();
                        sumLine();
                        if (_body != null) renderBody();
                    }
                });
            }
        }).start();
    }

    void fillHeat() {
        if (_heatBox == null) return;
        _heatBox.removeAllViews();
        java.util.ArrayList<Double> turns = new java.util.ArrayList<Double>();
        java.util.ArrayList<Double> amts = new java.util.ArrayList<Double>();
        double sum = 0;
        int up = 0, dn = 0, limUp = 0, limDn = 0, noCap = 0;
        java.util.Iterator<String> it = _bq.keySet().iterator();
        while (it.hasNext()) {
            String c = it.next();
            double[] v = _bq.get(c);
            if (v == null || v.length < 7) continue;
            double px = v[2], pc = v[1], amt = v[4], mc = v[6];
            if (px <= 0 || pc <= 0) continue;
            double chg = (px / pc - 1) * 100;
            if (chg > 0) up++; else if (chg < 0) dn++;
            boolean wide = c.startsWith("30") || c.startsWith("68");
            if (chg >= (wide ? 19.8 : 9.8)) limUp++;
            if (chg <= -(wide ? 19.8 : 9.8)) limDn++;
            if (amt > 0) { sum += amt; amts.add(amt); }
            if (amt > 0 && mc > 0) turns.add(amt / mc * 100);
            else if (mc <= 0) noCap++;
        }
        if (amts.isEmpty()) {
            kv(_heatBox, "热度", "行情没取到，这一步算不了（点右上「↻」）", Palette.WARN);
            return;
        }
        java.util.Collections.sort(amts);
        java.util.Collections.reverse(amts);
        double medAmt = median(amts);
        double medTurn = turns.isEmpty() ? 0 : median(turns);
        int n = up + dn;
        double upPct = n > 0 ? up * 100.0 / n : 0;
        double top5 = 0;
        for (int i = 0; i < Math.min(5, amts.size()); i++) top5 += amts.get(i);
        double top5Pct = sum > 0 ? top5 / sum * 100 : 0;

        kv(_heatBox, "成交额", "合计 " + Num.amt(sum) + " ｜ 每只中位 " + Num.amt(medAmt), Palette.TXT1);
        // 11.9.2：主力净流入用东财 f62 当日累计（按成分加总）。这是唯一取得到的口径，不冒充 5 日
        if (!Double.isNaN(_flowMain)) {
            double yi = _flowMain / 1e8;
            kv(_heatBox, Words.FLOW, Num.amtSigned(yi) + "（当日累计"
                    + (_flowSrc.isEmpty() ? "" : " ｜ 源 " + _flowSrc)
                    + " ｜ 样本 " + _flowN + "/" + _flowTot
                    + (_flowN > 0 ? " ｜ 流入 " + _flowIn + " 家" : "") + "）", Num.c(yi));
        } else if (_flowTried) {
            kv(_heatBox, Words.FLOW, _flowN == 0 ? "取不到（新浪与东财都没回数，或网络不通）" : "样本为 0，不显示",
                    Palette.TXT5);
        }
        // 11.10.0：全市场名次来自日产快照（收盘口径），上面那行是刚取的实时净额——两个时点，
        // 分开写、谁也不冒充谁。同额并列按板块名排，名次每次打开都一样。
        if (BoardFlow.ok() && _bk != null && !_bk.isEmpty()) {
            BoardFlow.F bf = BoardFlow.of(_bk);
            int r = BoardFlow.rankOf(_bk);
            if (bf == null || r <= 0) {
                kv(_heatBox, "全市场资金", "未参评（有数据的成分不足 " + 5 + " 只，风险太大不给名次）", Palette.TXT5);
            } else {
                StringBuilder fb = new StringBuilder();
                fb.append("第 ").append(r).append("/").append(BoardFlow.ranked()).append("（收盘口径，盘中会与上一行有差）");
                fb.append(" ｜ 当日 ").append(Num.amtSigned(bf.mf));
                fb.append(" ｜ 流入 ").append(bf.in).append("/").append(bf.n);
                // 加总会抵消、也会被单只带偏：这个板块的钱如果基本是一只票的，必须写在名次旁边
                if (bf.dominance()) fb.append(" ｜ 单票占 ").append(Fmt.fmt(bf.top1 * 100, 0))
                        .append("%（名次基本是一只票撑的）");
                if (!Double.isNaN(bf.mfr)) fb.append(" ｜ 占成交额 ").append(Fmt.fmt(bf.mfr * 100, 1)).append("%");
                kv(_heatBox, "全市场资金", fb.toString(), Num.c(bf.mf));
            }
        }
        kv(_heatBox, "换手", turns.isEmpty() ? "缺（流通市值没取到）"
                : "中位 " + Fmt.fmt(medTurn, 2) + "%（额÷流通市值）"
                  + (noCap > 0 ? " ｜ " + noCap + " 只缺市值未计" : ""),
                turns.isEmpty() ? Palette.TXT5 : Palette.TXT1);
        kv(_heatBox, "参与度", up + " 涨 " + dn + " 跌（涨占 " + Fmt.fmt(upPct, 0) + "%）"
                + " ｜ 涨停 " + limUp + " 跌停 " + limDn, Palette.TXT2);
        kv(_heatBox, "集中度", "前 5 只占额 " + Fmt.fmt(top5Pct, 0) + "%"
                + (top5Pct >= 50 ? "（钱堆在少数几只，其余是跟风）" : top5Pct <= 25 ? "（额分散，没有绝对主力）" : ""),
                Palette.TXT2);
        // 分档规则明写：换手看筹码活不活，涨占比看方向；两条都硬才算热/冷，避免单指标误判
        String heat;
        int hc;
        if (medTurn >= 5 && upPct >= 60) { heat = "热"; hc = Palette.WARN; }
        else if (medTurn <= 1.5 || upPct <= 30) { heat = "冷"; hc = Palette.TXT4; }
        else { heat = "温"; hc = Palette.ACCENT; }
        kv(_heatBox, "结论", "成交热度「" + heat + "」（热＝换手中位≥5% 且 涨占≥60%；冷＝换手≤1.5% 或 涨占≤30%）", hc);
        kv(_heatBox, "区别", "与首页「热度分」（产线四项百分位 0-100）不是同一指标，别混读", Palette.TXT4);

        // 11.8.0 的 qt 第 30 位时间戳：热度是哪个时点的，写清楚
        double qtv = 0;
        java.util.Iterator<String> it2 = _bq.keySet().iterator();
        while (it2.hasNext()) {
            double[] v = _bq.get(it2.next());
            if (v != null && v.length > 5 && v[5] > qtv) qtv = v[5];
        }
        String when = qtWord(qtv);
        if (!when.isEmpty()) kv(_heatBox, "时点", when, Palette.TXT5);
    }

    static double median(java.util.ArrayList<Double> a) {
        if (a.isEmpty()) return 0;
        int n = a.size();
        return n % 2 == 1 ? a.get(n / 2) : (a.get(n / 2 - 1) + a.get(n / 2)) / 2;
    }

    /** 用全成分报价算板块整体强度：中位、涨跌家数、涨跌停、领涨。数据时点写清楚，不冒充今日 */
    void applyBlockQuotes(int totalCodes) {
        if (_qLine == null) return;
        // 11.8.8：这段不再自己拼一行长文案——定调行统一由 sumLine() 出，
        // 涨停跌停这类细节留给「板块体检」的热度卡，避免同一个数在两处各写一遍。
        _qTotal = totalCodes;
        // 11.8.2：报价到位后重算名次并整表重绘——名次、市值、价格三者必须同一次到达，
        // 只补价格格会让「#3」和它旁边的价格对不上（筛选/排序一变就错行）。
        calcRank();
        fillHeat();       // 11.8.4：热度与名次同一次报价算出来
        fetchFlowOnce();  // 11.9.2：主力净流入（异步，回来再补一行）
        sumLine();        // 11.8.8：定调行（一行说完）
        if (_body != null) renderBody();
    }

    /** 11.8.2：本板块名次表。只对有报价的票排名：涨幅降序，同涨幅按代码升序（每次打开顺序一致）。
     *  没有报价的票不进表，行首不显示名次——不拿缺数据的位置编号冒充排名。 */
    void calcRank() {
        _rk.clear();
        java.util.ArrayList<String> cs = new java.util.ArrayList<String>();
        java.util.Iterator<String> it = _bq.keySet().iterator();
        while (it.hasNext()) {
            String c = it.next();
            double[] v = _bq.get(c);
            if (v != null && v.length >= 3 && v[2] > 0 && v[1] > 0) cs.add(c);
        }
        java.util.Collections.sort(cs, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                double[] va = _bq.get(a), vb = _bq.get(b);
                double ca = va[2] / va[1], cb = vb[2] / vb[1];
                int r = Double.compare(cb, ca);
                return r != 0 ? r : a.compareTo(b);
            }
        });
        for (int i = 0; i < cs.size(); i++) _rk.put(cs.get(i), Integer.valueOf(i + 1));
        // 11.8.5：市值/成交额各一套名次——名次必须跟着排序列走，按市值排却显示涨幅名次就是错行
        _rkCap.clear();
        java.util.ArrayList<String> byCap = new java.util.ArrayList<String>(cs);
        java.util.Collections.sort(byCap, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                int r = Double.compare(capOf(b), capOf(a));
                return r != 0 ? r : a.compareTo(b);
            }
        });
        // 11.8.10：成交额名次——按额排的列与「额龙」同一口径
        _rkAmt.clear();
        java.util.ArrayList<String> byAmt = new java.util.ArrayList<String>(cs);
        java.util.Collections.sort(byAmt, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                double[] va = _bq.get(a), vb = _bq.get(b);
                double aa = va != null && va.length > 4 ? va[4] : 0;
                double bb = vb != null && vb.length > 4 ? vb[4] : 0;
                int r = Double.compare(bb, aa);
                return r != 0 ? r : a.compareTo(b);
            }
        });
        int nAmt = 0;
        for (int i = 0; i < byAmt.size(); i++) {
            double[] v = _bq.get(byAmt.get(i));
            if (v != null && v.length > 4 && v[4] > 0) _rkAmt.put(byAmt.get(i), Integer.valueOf(++nAmt));
        }
        int nCap = 0;
        for (int i = 0; i < byCap.size(); i++) {
            if (capOf(byCap.get(i)) > 0) _rkCap.put(byCap.get(i), Integer.valueOf(++nCap));
        }
        // 11.9.1：结构分名次（缓存行里的 score，0-100）。没有这一格的票不进表，不拿 0 分冒充
        _rkSc.clear();
        java.util.ArrayList<String> bySc = new java.util.ArrayList<String>(cs);
        java.util.Collections.sort(bySc, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                int sa = scoreOf(a), sb = scoreOf(b);
                int r = sb - sa;
                return r != 0 ? r : a.compareTo(b);
            }
        });
        int nSc = 0;
        for (int i = 0; i < bySc.size(); i++) {
            if (scoreOf(bySc.get(i)) >= 0) _rkSc.put(bySc.get(i), Integer.valueOf(++nSc));
        }
        // 11.9.10：主力净额名次。只对有资金数据的票排名——缺的不编号，也不拿 0 当「持平」混进榜
        _rkFlow.clear();
        if (!_flowMap.isEmpty()) {
            java.util.ArrayList<String> byFlow = new java.util.ArrayList<String>(_flowMap.keySet());
            java.util.Collections.sort(byFlow, new java.util.Comparator<String>() {
                @Override public int compare(String a, String b) {
                    int r = Double.compare(flowOf(b), flowOf(a));
                    return r != 0 ? r : a.compareTo(b);
                }
            });
            int nf = 0;
            for (int i = 0; i < byFlow.size(); i++) {
                if (!Double.isNaN(flowOf(byFlow.get(i)))) _rkFlow.put(byFlow.get(i), Integer.valueOf(++nf));
            }
        }
        // 11.8.3：两个「龙一」——涨幅第一是强势龙头，成交额第一是资金龙头，平时不是同一只
        _chgLead = cs.isEmpty() ? "" : cs.get(0);
        _amtLead = "";
        double best = 0;
        for (int i = 0; i < cs.size(); i++) {
            double[] v = _bq.get(cs.get(i));
            if (v != null && v.length >= 5 && v[4] > best) { best = v[4]; _amtLead = cs.get(i); }
        }
    }

    /** 11.8.11：排序唯一设定入口。升/降显式传参，不再靠「点两次」猜方向 */
    void setSort(int key, boolean asc) {
        if (key < 0) { _sortOn = false; _sasc = false; _skey = 0; }   // -1 = 回分段默认
        else { _sortOn = true; _skey = key; _sasc = asc; }
        refreshHeads();
        syncFac();
        renderBody();
    }

    /** 11.8.10 行为不变：同档同向再点一次 → 回分段默认。列头与徽标走这里，下拉菜单走 setSort */
    void sortBy(int key, boolean asc) {
        if (_sortOn && _skey == key && _sasc == asc) setSort(-1, false);
        else setSort(key, asc);
    }

    static String sortName(int key) {
        return key == 1 ? "流通市值" : key == 2 ? "成交额" : key == 3 ? "结构分"
                : key == 4 ? "主力净额" : "涨跌幅";
    }

    /** 11.8.11：排序入口。当前口径写在按钮上，点开是明确的方向项 */
    TextView sortBtn() {
        TextView t = new TextView(this);
        t.setTextSize(Ui.TS_MICRO);
        t.setPadding(dp(9), dp(4), dp(8), dp(4));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSortMenu(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        t.setLayoutParams(lp);
        _sortBtn = t;
        return t;
    }

    /** 11.8.11：排序下拉。方向明写各占一行——原来「点两次切换」容易点过头变成回默认 */
    void showSortMenu() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(5), dp(5), dp(5), dp(5));
        box.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, this));
        final android.widget.PopupWindow pw = new android.widget.PopupWindow(box,
                dp(132), LinearLayout.LayoutParams.WRAP_CONTENT);
        String[] nm = {"分段默认", "涨幅 降序", "涨幅 升序", "市值 降序", "市值 升序",
                "成交额 降序", Words.SORT_SCORE, "主力净额 降序", "主力净额 升序"};
        int[] ks = {-1, 0, 0, 1, 1, 2, 3, 4, 4};
        boolean[] as = {false, false, true, false, true, false, false, false, true};
        for (int i = 0; i < nm.length; i++) {
            final int k = ks[i];
            final boolean a = as[i];
            boolean on = k < 0 ? !_sortOn : (_sortOn && _skey == k && _sasc == a);
            TextView t = Ui.t(this, Ui.TS_TINY, on ? Palette.ACCENT : Palette.TXT2);
            t.setText((on ? "✓ " : "   ") + nm[i]);
            t.setPadding(dp(8), dp(7), dp(8), dp(7));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pw.dismiss();
                    setSort(k, a);
                }
            });
            box.addView(t);
        }
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Palette.CLEAR));
        pw.setOutsideTouchable(true);
        pw.setFocusable(true);
        if (_sortBtn != null) pw.showAsDropDown(_sortBtn, 0, dp(3));
    }

    /** 11.8.9：龙一单字徽标。两个都占也只 30dp，正好等于撤掉的名次列宽 */
    TextView leadChip(String ch, String desc, int color) {
        TextView t = Ui.t(this, Ui.TS_MICRO, color);
        t.setText(ch);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(14));
        t.setPadding(dp(3), dp(1), dp(3), dp(1));
        t.setBackground(Ui.bg(Palette.CARD, color, Ui.R_BTN, this));
        t.setContentDescription(desc);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(2);
        t.setLayoutParams(lp);
        return t;
    }

    /** 11.8.8：可折叠段标题。默认收起——解释与体检不占首屏 */
    TextView foldHead(String title, String sub, final LinearLayout body) {
        TextView t = Ui.t(this, Ui.TS_TINY, Palette.ACCENT);
        t.setText("▸ " + title + "    " + sub);
        t.setPadding(dp(2), dp(14), dp(2), dp(4));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = body.getVisibility() == LinearLayout.VISIBLE;
                body.setVisibility(open ? LinearLayout.GONE : LinearLayout.VISIBLE);
                TextView tv = (TextView) v;
                String s0 = tv.getText().toString();
                tv.setText((open ? "▸ " : "▾ ") + s0.substring(1).trim());
            }
        });
        return t;
    }

    /** 11.8.8：我的暴露一行。没有名单/池落在本板块就不出现，不占位、不写「无」 */
    String mineLine(String bk, int[] pkx, int local) {
        if (pkx == null || pkx[0] <= 0) return "";
        int inBk = pkx[1];
        if (inBk <= 0) return "";
        double share = inBk * 1.0 / pkx[0];
        StringBuilder b = new StringBuilder();
        if (share > 0.5) b.append("⚠ 名单 ").append(inBk).append("/").append(pkx[0]).append(" 只压在本板块——押注单一");
        else b.append("我的：名单 ").append(inBk).append("/").append(pkx[0]).append(" 只在本板块");
        if (local > 0) b.append(" ｜ 本机有行情 ").append(local).append(" 只");
        return b.toString();
    }

    /** 11.8.8：定调行——一句话说完这个板块今天怎么样。卡片里的数字不再重复出现在这里 */
    void sumLine() {
        if (_qLine == null) return;
        java.util.ArrayList<Double> chs = new java.util.ArrayList<Double>();
        double sum = 0, qtv = 0, leadChg = -1e9;
        int up = 0, dn = 0, zero = 0;
        double amtTop = 0;
        String lead = "", amtLead = "";
        java.util.Iterator<String> it = _bq.keySet().iterator();
        while (it.hasNext()) {
            String c = it.next();
            double[] v = _bq.get(c);
            if (v == null || v.length < 6) continue;
            double px = v[2], pc = v[1];
            if (px <= 0 || pc <= 0) continue;
            double chg = (px / pc - 1) * 100;
            chs.add(chg);
            if (chg > 0) up++; else if (chg < 0) dn++; else zero++;
            if (v.length > 4 && v[4] > 0) {
                sum += v[4];
                if (v[4] > amtTop) { amtTop = v[4]; amtLead = _nameOf(c); }
            }
            if (v[5] > qtv) qtv = v[5];
            if (chg > leadChg) { leadChg = chg; lead = _nameOf(c); }
        }
        if (chs.isEmpty()) {
            _qLine.setText("全板块 " + (_qTotal > 0 ? _qTotal : _ps.size()) + " 只 行情没取到（网络或接口问题，稍后重进）");
            _qLine.setTextColor(Palette.TXT4);
            return;
        }
        java.util.Collections.sort(chs);
        int n = chs.size();
        double med = n % 2 == 1 ? chs.get(n / 2) : (chs.get(n / 2 - 1) + chs.get(n / 2)) / 2;
        // 11.10.1：从「整行一个颜色」改成逐段染色。
        // 原来用 med 的正负刷整行：中位 -4.07% 就把「领涨 创意信息 +20.00%」这个涨停也刷绿了——
        // 红涨绿跌直接反了（真机截图里就是这么显示的）；「6涨」和「资金第 30/255」这种跟涨跌无关的
        // 信息也被拖着变色。颜色得跟着每一段的语义走，不能跟着整行的 sign 走。
        SpannableStringBuilder b = new SpannableStringBuilder();
        seg(b, "中位 ", sgn(med) + "%", Num.c(med), false);
        bar(b);
        // 涨跌家数：两个数字各带各的方向
        int u0 = b.length();
        b.append(String.valueOf(up)).append("涨");
        b.setSpan(new ForegroundColorSpan(up > 0 ? Palette.UP : Palette.TXT2), u0, b.length(), SPAN_EX);
        int d0 = b.length();
        b.append(String.valueOf(dn)).append("跌");
        b.setSpan(new ForegroundColorSpan(dn > 0 ? Palette.DOWN : Palette.TXT2), d0, b.length(), SPAN_EX);
        if (zero > 0) {
            int z0 = b.length();
            b.append("  ").append(String.valueOf(zero)).append("平");
            b.setSpan(new ForegroundColorSpan(Palette.TXT2), z0, b.length(), SPAN_EX);
        }
        // 11.9.4：金额位数统一走 Num.amt（原来这里与 amtTop 两套阈值）
        if (sum > 0) seg(b, "额 ", Num.amt(sum), Palette.TXT1, false);
        // ── 第二行：状态与位置 ──
        String hv = heatWord();
        if (hv.startsWith("热度 ")) hv = hv.substring(3);
        // 热度是状态不是涨跌，用中性色，不借红绿表达「冷/热」（冷暖不等于跌涨）
        if (!hv.isEmpty()) seg(b, "热度 ", hv, Palette.TXT3, true);
        // 11.10.0：全市场资金名次。写「收盘」是为了跟后面那行实时净额分开
        if (BoardFlow.ok() && _bk != null) {
            int fr = BoardFlow.rankOf(_bk);
            if (fr > 0) seg(b, "资金第 ", fr + "/" + BoardFlow.ranked() + "（收盘）", Palette.TXT1, false);
        }
        if (!lead.isEmpty()) seg3(b, Words.LEAD + " ", lead, Palette.TXT2,
                " " + Num.pct(leadChg), Num.c(leadChg), false);
        // ── 第三行：个别票与资金 ──
        if (!amtLead.isEmpty()) seg3(b, Words.AMT_LEAD + " ", amtLead, Palette.TXT2,
                " " + Num.amt(amtTop), Palette.TXT1, true);
        if (!Double.isNaN(_flowMain)) {
            seg(b, Words.FLOW + " ", Num.amtSigned(_flowMain / 1e8), Num.c(_flowMain), false);
            // 11.9.10：加总会互相抵消，流入家数是这个抵消的解释项
            if (_flowN > 0) seg(b, "流入 ", _flowIn + "/" + _flowN, Palette.TXT2, false);
        }
        // 11.8.12：覆盖数只在真缺时报——满覆盖写「64/64」是拿一行位置说「一切正常」，不值那块屏
        int total = _qTotal > 0 ? _qTotal : _ps.size();
        if (chs.size() < total) seg(b, "报价 ", chs.size() + "/" + total, Palette.TXT5, false);
        _qLine.setText(b);
        _qLine.setSingleLine(false);
        // 四行上限：三行结构 + 窄屏折一行的余量。原来 3 行，真机上第三行被吃掉（截图里「主力净」后面直接没了）
        _qLine.setMaxLines(4);
        // 兜底色给中性：没被 span 覆盖的字符（分隔符、空白）不跟着涨跌跑
        _qLine.setTextColor(Palette.TXT2);
    }

    static final int SPAN_EX = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;

    /** 11.10.1：一段「标签 + 值」。标签弱色、值语义色；nl=true 先换行，否则前面补分隔符 */
    void seg(SpannableStringBuilder b, String label, String val, int vc, boolean nl) {
        if (nl) b.append("\n"); else bar(b);
        if (label != null && !label.isEmpty()) {
            int l0 = b.length();
            b.append(label);
            b.setSpan(new ForegroundColorSpan(Palette.TXT5), l0, b.length(), SPAN_EX);
        }
        if (val != null && !val.isEmpty()) {
            int v0 = b.length();
            b.append(val);
            b.setSpan(new ForegroundColorSpan(vc), v0, b.length(), SPAN_EX);
        }
    }

    /** 11.10.1：段与段之间的「｜」，弱色。行首不加 */
    void bar(SpannableStringBuilder b) {
        if (b.length() == 0) return;
        int s0 = b.length();
        b.append(" ｜ ");
        b.setSpan(new ForegroundColorSpan(Palette.TXT5), s0, b.length(), SPAN_EX);
    }

    /** 11.10.1：标签 + 中段 + 值，三段三色（「领涨 名字 +20%」：名字中性、涨幅红） */
    void seg3(SpannableStringBuilder b, String label, String mid, int mc, String val, int vc, boolean nl) {
        if (nl) b.append("\n"); else bar(b);
        if (label != null && !label.isEmpty()) {
            int l0 = b.length();
            b.append(label);
            b.setSpan(new ForegroundColorSpan(Palette.TXT5), l0, b.length(), SPAN_EX);
        }
        if (mid != null && !mid.isEmpty()) {
            int m0 = b.length();
            b.append(mid);
            b.setSpan(new ForegroundColorSpan(mc), m0, b.length(), SPAN_EX);
        }
        if (val != null && !val.isEmpty()) {
            int v0 = b.length();
            b.append(val);
            b.setSpan(new ForegroundColorSpan(vc), v0, b.length(), SPAN_EX);
        }
    }

    /** 11.8.8：热度三档。与「板块体检」里的规则同源，改阈值只改这里 */
    static final double HOT_TURN = 5.0, COLD_TURN = 1.5;

    String heatWord() {
        java.util.ArrayList<Double> turns = new java.util.ArrayList<Double>();
        int up = 0, dn = 0;
        java.util.Iterator<String> it = _bq.keySet().iterator();
        while (it.hasNext()) {
            double[] v = _bq.get(it.next());
            if (v == null || v.length < 7) continue;
            double px = v[2], pc = v[1], amt = v[4], mc = v[6];
            if (px <= 0 || pc <= 0) continue;
            if (px > pc) up++; else if (px < pc) dn++;
            if (amt > 0 && mc > 0) turns.add(amt / mc * 100);
        }
        int n = up + dn;
        if (n == 0) return "";
        double upPct = up * 100.0 / n;
        double mt = turns.isEmpty() ? -1 : median(turns);
        boolean hot = mt >= HOT_TURN && upPct >= 60;
        boolean cold = (mt >= 0 && mt <= COLD_TURN) || upPct <= 30;
        if (hot) return "热度 热";
        if (cold) return "热度 冷";
        return "热度 温";
    }

    /** 11.8.5：当前排序键对应的名次表。默认不排序时仍按涨幅名次 */
    HashMap<String, Integer> rankMap() {
        // 11.9.10：资金名次没算出来（还没回数）时退回涨幅名次——否则「排名前N」会把整表滤空
        if (_skey == 4) return _rkFlow.isEmpty() ? _rk : _rkFlow;
        return _skey == 1 ? _rkCap : _skey == 2 ? _rkAmt : _skey == 3 ? _rkSc : _rk;
    }

    /** 11.9.10：主力净额（元）。没取到 → NaN 沉底——补 0 会让「没数据」排到正中间冒充「资金持平」 */
    double flowOf(String code) {
        double[] v = _flowMap.get(code);
        if (v == null || v.length < 1 || Double.isNaN(v[0])) return Double.NaN;
        return v[0];
    }

    /** 11.8.5：排序键取值（比较用），缺数据给 NaN 让它沉底 */
    double sortVal(String code) {
        // 11.9.10：主力净额不依赖报价——有资金数据就能排，别因为报价缺一格把整列踢出去
        if (_skey == 4) return flowOf(code);
        double[] v = _bq.get(code);
        if (v == null || v.length < 3 || v[2] <= 0 || v[1] <= 0) return Double.NaN;
        if (_skey == 1) return capOf(code);
        if (_skey == 2) { double[] a = _bq.get(code); return a != null && a.length > 4 ? a[4] : 0; }
        if (_skey == 3) {                       // 11.9.1：结构分，缺这一格就沉底（NaN）
            int sc = scoreOf(code);
            return sc < 0 ? Double.NaN : sc;
        }
        return (v[2] / v[1] - 1) * 100;
    }

    /** 11.9.1：结构分（缓存行 score，0-100）。先查整表缓存，再退当前页行；都没有 → -1 当缺 */
    int scoreOf(String code) {
        JSONObject o = _rm.get(code);
        if (o != null && o.has("score")) return o.optInt("score", -1);
        for (int i = 0; i < _ps.size(); i++) {
            JSONObject p = _ps.get(i);
            if (p != null && code.equals(p.optString("code", "")))
                return p.has("score") ? p.optInt("score", -1) : -1;
        }
        return -1;
    }

    /** 11.8.2：流通市值（亿）。没有报价或接口没给 → 0（当缺，不当 0 亿） */
    double capOf(String code) {
        double[] v = _bq.get(code);
        return v != null && v.length >= 7 ? v[6] : 0;
    }

    /** 11.8.2：市值档判定（用流通市值：短线能不能进出看的是可流通的那部分） */
    boolean capOk(double mc) {
        if (_cap == 1) return mc > 0 && mc < 50;
        if (_cap == 2) return mc >= 50 && mc < 200;
        if (_cap == 3) return mc >= 200;
        return true;
    }

    /** 11.8.2：市值文字。缺了写「—」，不写 0 亿 */
    String capTxt(String code) {
        double mc = capOf(code);
        if (mc <= 0) return "流通 —";
        return "流通 " + capShort(code);
    }

    /** 11.8.3：列内短市值（列头已写「流通市值」，行里不再重复「流通」二字） */
    String capShort(String code) {
        double mc = capOf(code);
        if (mc <= 0) return "--";
        return mc >= 1000 ? Fmt.fmt(mc / 100, 1) + "千亿" : Fmt.fmt(mc, 0) + "亿";
    }

    /** 报价时刻 → 「12-04 收盘」这种能看懂的词；取不到就空串 */
    static String qtWord(double qt) {
        try {
            String s = String.valueOf((long) qt);
            if (s.length() < 12) return "";
            return s.substring(4, 6) + "-" + s.substring(6, 8);
        } catch (Throwable t) { return ""; }
    }

    String _nameOf(String code) {
        for (int i = 0; i < _ps.size(); i++) {
            JSONObject o = _ps.get(i);
            if (code.equals(o.optString("code", ""))) {
                String nm = o.optString("name", "");
                return nm.isEmpty() ? code : nm;
            }
        }
        // 11.8.6：本机没有这只票时退回报价里带回来的名称（科创板全靠这条）
        String qn = PickTrack.quoteName(code);
        return qn.isEmpty() ? code : qn;
    }

    /** 11.7.8：一条公告。11.7.9：点开在应用内读正文（不再甩给浏览器），读不到才给外部退路 */
    View annRow(final String[] h) {
        final String name = h[0], day = h[1], title = h[2], art = h[3], code = h[4];
        final boolean risk = Data.annRisk(title);
        String d = day.length() >= 10 ? day.substring(5) : day;
        String t = title.length() > 26 ? title.substring(0, 26) + "…" : title;
        TextView t1 = Ui.t(this, Ui.TS_MICRO, risk ? Palette.WARN : Palette.TXT3);
        t1.setText((risk ? "⚠ " : "· ") + name + " " + d + " " + t + "  ›");
        t1.setLineSpacing(dp(2), 1f);
        t1.setPadding(0, dp(2), 0, dp(2));
        t1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAnn(name, title, art, code); }
        });
        return t1;
    }

    static String annUrl(String code, String art) {
        return "https://data.eastmoney.com/notices/detail/" + code + "/" + art + ".html";
    }

    /**
     * 11.7.9：应用内看公告正文。
     * 手机浏览器打开东财详情页常常只看到导航/加载不出来，所以正文走接口直读；浏览器只作为退路。
     */
    void showAnn(final String name, final String title, final String art, final String code) {
        final TextView body = Ui.t(this, Ui.TS_NOTE, Palette.TXT2);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(dp(14), dp(10), dp(14), dp(10));
        body.setText("正在取正文…");
        ScrollView sc = new ScrollView(this);
        sc.addView(body);

        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                .setTitle(name + " · " + title)
                .setView(sc)
                .setPositiveButton("原文网页", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (art == null || art.length() < 5) return;
                        try {
                            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(annUrl(code, art))));
                        } catch (Throwable ignore) { }
                    }
                })
                .setNeutralButton("个股详情", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        try { startActivity(Router.detail(BlockActivity.this, Data.BID, code)); } catch (Throwable ignore) { }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();

        if (art == null || art.length() < 5) {
            body.setText("这条公告没有正文编号，点「原文网页」看不了就点「个股详情」——那里有最新一条公告。");
            return;
        }
        new Thread(new Runnable() { @Override public void run() {
            String t = null;
            try { t = Data.annBody(BlockActivity.this, art); } catch (Throwable ignore) { }
            final String ft = t;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isFinishing()) return;
                body.setText(ft != null ? ft
                        : "正文没取到（接口没返回或网络不通）。\n点「原文网页」用浏览器打开，或点「个股详情」看最新一条。");
            } });
        } }).start();
        dlg.setCanceledOnTouchOutside(true);
    }

    /**
     * 11.7.5：观察板块强度榜——把本机缓存里所有票按板块归堆，样本 ≥5 的板块排队。
     * 这是「你正在看的这些板块里谁最强」，不是全市场排名；board.json 一股一归属、无产业链映射，
     * 真正的「上下游相邻」本机没有可信数据，不编。
     * 纯本地计算，不发网络。
     */
    void addRankLines(HashMap<String, JSONObject> rm) {
        final java.util.HashMap<String, java.util.ArrayList<Double>> m =
                new java.util.HashMap<String, java.util.ArrayList<Double>>();
        java.util.Iterator<String> it = rm.keySet().iterator();
        while (it.hasNext()) {
            String code = it.next();
            JSONObject r = rm.get(code);
            if (r == null || !r.has("chgp")) continue;
            double chg = r.optDouble("chgp", Double.NaN);
            if (Double.isNaN(chg)) continue;
            String k = Data.bkName(this, code);
            if (k.isEmpty()) continue;
            java.util.ArrayList<Double> a = m.get(k);
            if (a == null) { a = new java.util.ArrayList<Double>(); m.put(k, a); }
            a.add(chg);
        }
        final java.util.ArrayList<String> ks = new java.util.ArrayList<String>();
        final java.util.HashMap<String, Double> meds = new java.util.HashMap<String, Double>();
        final java.util.HashMap<String, Integer> ns = new java.util.HashMap<String, Integer>();
        for (String k : m.keySet()) {
            java.util.ArrayList<Double> a = m.get(k);
            if (a.size() < 5) continue;                       // 样本不足不排队
            java.util.Collections.sort(a);
            int n = a.size();
            double med = n % 2 == 1 ? a.get(n / 2) : (a.get(n / 2 - 1) + a.get(n / 2)) / 2;
            ks.add(k); meds.put(k, med); ns.put(k, n);
        }
        if (ks.size() < 2) return;                            // 只有一个板块谈不上「比」
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                int c = Double.compare(meds.get(b), meds.get(a));
                return c != 0 ? c : a.compareTo(b);
            }
        });
        int mine = ks.indexOf(_bk);
        // 11.7.8：本板块不在榜也照列前 5——否则 0 只样本的板块页一条横向参照都没有
        LinearLayout rb = secCard("横向对比");
        if (mine < 0) kv(rb, "观察板块强度", "本板块样本不足 5 只，未进榜（下面列本机最强的几个）", Palette.TXT4);
        else kv(rb, "观察板块强度", "本板块第 " + (mine + 1) + "/" + ks.size(), Palette.TXT3);
        int show = Math.min(ks.size(), 5);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < show; i++) {
            String k = ks.get(i);
            if (b.length() > 0) b.append("\n");
            b.append(i + 1).append(" ").append(k).append(" ").append(sgn(meds.get(k)))
                    .append("%（").append(ns.get(k)).append(" 只）");
            if (k.equals(_bk)) b.append(" ← 本板块");
        }
        if (mine >= show && mine >= 0) {
            b.append("\n").append(mine + 1).append(" ").append(_bk).append(" ").append(sgn(meds.get(_bk)))
                    .append("%（").append(ns.get(_bk)).append(" 只） ← 本板块");
        }
        kv(rb, "榜单", b.toString().replace("\n", " ／ "), Palette.TXT2);
    }

    /** 11.8.1：一张分区卡——左侧 2dp 色条 + 卡片底 + 小标题，块间留白。返回内部容器 */
    LinearLayout secCard(String tag) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        olp.topMargin = dp(6);
        outer.setLayoutParams(olp);

        View bar = new View(this);
        bar.setBackgroundColor(Palette.ACCENT_40);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(2), LinearLayout.LayoutParams.MATCH_PARENT);
        blp.rightMargin = dp(8);
        outer.addView(bar, blp);

        LinearLayout box = Dz.cardDense(this, Palette.CARD);   // 11.21.0：统一密排卡骨架
        outer.addView(box, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // 11.21.0：入场淡入，与首页三卡同一套节奏（0/60/120/180ms）。只在前四张做——
        // 一屏往下七八张，全做就变成「等它一张张亮」，反而拖慢阅读。
        if (_cardN < 4) Dz.fadeIn(outer, 60 * _cardN);
        _cardN++;

        TextView t = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        t.setText(tag);
        t.setPadding(0, 0, 0, dp(3));
        box.addView(t);
        LinearLayout host = _sink != null ? _sink : _head;
        host.addView(outer);
        return box;
    }

    /** 11.8.1：卡内一行「标签 + 值」。标签固定宽，值占满剩余，长句自然折行 */
    void kv(LinearLayout box, String label, String value, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(2), 0, dp(2));
        TextView l = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        l.setText(label);
        l.setSingleLine(true);
        r.addView(l, new LinearLayout.LayoutParams(dp(60), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView v = Ui.t(this, Ui.TS_NOTE, color);
        v.setText(value);
        v.setLineSpacing(dp(2), 1f);
        r.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r);
    }

    /** 11.8.1：卡内主数字（放大加粗）+ 一行副信息 */
    void big(LinearLayout box, String main, int color, String sub) {
        TextView m = Ui.t(this, Ui.TS_TITLE, color);
        m.setText(main);
        m.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(m);
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
            s.setText(sub);
            s.setLineSpacing(dp(2), 1f);
            s.setPadding(0, dp(1), 0, dp(2));
            box.addView(s);
        }
    }

    static String sgn(double v) { return Double.isNaN(v) ? "--" : (v >= 0 ? "+" : "") + Fmt.fmt(v, 2); }


    /** 11.7.1：今日名单覆盖到的其他板块（按只数降序，最多 8 个，排除当前页） */
    List<String> siblingBlocks(String cur) {
        final java.util.HashMap<String, Integer> c = new java.util.HashMap<String, Integer>();
        try {
            synchronized (Data.PKP) {
                for (int i = 0; i < Data.PKP.size(); i++) {
                    JSONObject p = Data.PKP.get(i);
                    String code = p.optString("code", "");
                    if (code.isEmpty()) continue;
                    String k = p.optString("bname", "");
                    if (k.isEmpty()) k = Data.bkName(this, code);
                    if (k.isEmpty() || k.equals(cur)) continue;
                    Integer v = c.get(k);
                    c.put(k, v == null ? 1 : v + 1);
                }
            }
        } catch (Throwable ignore) { }
        List<String> ks = new ArrayList<String>(c.keySet());
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                int x = c.get(a), y = c.get(b);
                return x != y ? y - x : a.compareTo(b);
            }
        });
        if (ks.size() > 8) return new ArrayList<String>(ks.subList(0, 8));
        return ks;
    }

    /** 今日名单：{总数, 本板块只数} */
    int[] pkStat(String bk) {
        int[] a = new int[]{0, 0};
        try {
            synchronized (Data.PKP) {
                for (int i = 0; i < Data.PKP.size(); i++) {
                    JSONObject p = Data.PKP.get(i);
                    String code = p.optString("code", "");
                    if (code.isEmpty()) continue;
                    a[0]++;
                    String k = p.optString("bname", "");
                    if (k.isEmpty()) k = Data.bkName(this, code);
                    if (bk.equals(k)) a[1]++;
                }
            }
        } catch (Throwable ignore) { }
        return a;
    }

    /** 量格文案：与池行同口径（非交易日 = 日线两日量对；交易日 = 同刻量比） */
    String volCell(JSONObject rj, Diagnose dg) {
        double amt = rj.optDouble("amt", 0);
        boolean off = dg != null && dg.offDay();
        if (off) {
            double vrd = rj.optDouble("vrd", 0), vq = rj.optDouble("vq", 0), vpt = rj.optDouble("vpt", 0);
            if (vrd > 0 && vq > 0) {
                return Diagnose.mulTxt(vrd) + " · "
                        + (vpt > 0 ? Diagnose.volPair(vq, vpt) : Diagnose.volTxt(vq));
            }
            return vq > 0 ? Diagnose.volTxt(vq) : (amt > 0 ? "额 " + Diagnose.amtTxt(amt) : "");
        }
        double vr = rj.optDouble("vr1p", 0), vt = rj.optDouble("vt", 0), vp = rj.optDouble("vp", 0);
        if (vr > 0 && vt > 0) return Diagnose.mulTxt(vr) + " · " + Diagnose.volPair(vt, vp);
        double v1 = rj.optDouble("volr1", 0);
        if (v1 > 0) return Diagnose.mulTxt(v1) + " · 全天";
        return amt > 0 ? "额 " + Diagnose.amtTxt(amt) : "";
    }

    @Override protected void onCreate(Bundle b) {
        Crash.note("板块");
        super.onCreate(b);

        // 11.4.0：新版只认 "bk"（board.json 的细分行业名）；旧字段留着兜底，避免老入口崩
        String bk = getIntent().getStringExtra("bk");
        if (bk == null || bk.trim().isEmpty()) {
            String ind = getIntent().getStringExtra("ind");
            String bn = getIntent().getStringExtra("bname");
            bk = (ind != null && !ind.trim().isEmpty()) ? ind.trim() : (bn == null ? "" : bn.trim());
        }
        bk = bk == null ? "" : bk.trim();
        final String self = getIntent().getStringExtra("code") == null ? "" : getIntent().getStringExtra("code");
        String nm = getIntent().getStringExtra("nm");
        if (nm == null || nm.trim().isEmpty()) nm = bk;

        Data.ensureBk(this);
        BoardFlow.load(this);   // 11.10.0：全市场资金名次（收盘快照，只读包内文件）
        // 11.21.3：没带板块名就什么都列不出来。原来这里的后续逻辑会走到「表里没有「」」——
        // 引号里是空的，看着像软件坏了。空名是入口的问题（谁把页面起起来的），就当场说清并给路。
        if (bk.isEmpty()) {
            LinearLayout r0 = new LinearLayout(this);
            r0.setOrientation(LinearLayout.VERTICAL);
            r0.setBackgroundColor(Palette.BG);
            r0.setPadding(dp(14), dp(14), dp(14), dp(20));
            TextView h0 = Ui.t(this, Ui.TS_H1, Palette.TXT0, true);
            h0.setText("板块");
            r0.addView(h0);
            TextView m0 = Ui.t(this, Ui.TS_BODY, Palette.TXT2);
            m0.setText("这次进来没带板块名（入口少了参数），所以没有成分可列。\n"
                    + "板块页只按表内 " + Data.bkBlockN() + " 个细分行业 / " + Data.bkTotal()
                    + " 只票列成分，得先选一个板块。");
            m0.setLineSpacing(dp(3), 1f);
            m0.setPadding(0, dp(10), 0, dp(14));
            r0.addView(m0);
            TextView go = Ui.t(this, Ui.TS_TITLE2, Palette.ACCENT);
            go.setText("去板块总览（题材 / 细分行业） ›");
            go.setPadding(0, dp(8), 0, dp(8));
            go.setMinHeight(dp(44));
            go.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { startActivity(Router.theme(BlockActivity.this)); finish(); }
                    catch (Throwable ignore) { }
                }
            });
            r0.addView(go);
            ScrollView sc00 = new ScrollView(this);
            sc00.addView(r0);
            setContentView(sc00);
            return;
        }
        final boolean ready = Data.bkReady();
        final int total = ready ? Data.bkCount(this, bk) : 0;
        // 11.21.0：名字在表里查不到（题材组合名、旧表改名、带后缀）时，给「相近板块」候选。
        // 只做提示与手动跳转，不自动换名——自动换名等于悄悄换掉「这个板块」的口径。
        final java.util.List<String> near = (!ready || total > 0) ? null : Data.bkNear(bk, 3);
        List<JSONObject> ps = ready ? Data.peers(this, bk, self) : new ArrayList<JSONObject>();

        int nList = 0, nPool = 0, nCache = 0, nAll = 0;
        for (int i = 0; i < ps.size(); i++) {
            String tg = ps.get(i).optString("tag", "");
            if ("名单".equals(tg)) nList++;
            else if ("池".equals(tg)) nPool++;
            else if ("缓存".equals(tg)) nCache++;
            else nAll++;
        }
        final int local = nList + nPool + nCache;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(10), dp(14), dp(20));

        // 11.6.8：本机样本强度（只算三段有行情的票）。这不是板块涨幅——样本小，标题必须写清几只。
        java.util.HashMap<String, JSONObject> rm = rowsMap();
        Stat st = stat(ps, rm);
        int[] pkx = pkStat(bk);
        // 11.6.8：页面级共享（row 里要用），并从池行带进来的那只票算「本板块第 k/n」
        _rm = rm;
        _self = self;
        try {
            JSONObject selfRow = rm.get(self);
            double myCh = selfRow == null ? Double.NaN : selfRow.optDouble("chgp", Double.NaN);
            if (!Double.isNaN(myCh) && !Double.isInfinite(myCh)) {
                int k = 0, n = 0;
                for (int i = 0; i < ps.size(); i++) {
                    JSONObject o = ps.get(i);
                    if ("全市场".equals(o.optString("tag", ""))) continue;
                    double ch = o.optDouble("chg", Double.NaN);
                    if (Double.isNaN(ch) || Double.isInfinite(ch)) continue;
                    n++;
                    if (ch > myCh) k++;
                }
                if (n > 0) { _rankK = k + 1; _rankN = n + 1; }   // +1：self 不在 ps 里
            }
        } catch (Throwable ignore) { }

        // ── 标题行 ──
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.tap(Ui.t(this, Ui.TS_TITLE2, Palette.ACCENT));
        back.setText("‹ 返回");
        back.setPadding(0, dp(4), dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        h.addView(back);
        TextView title = Ui.t(this, Ui.TS_H1, Palette.TXT0, true);
        title.setText(nm.isEmpty() ? "板块" : nm);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(title);
        // 11.7.1：相邻板块——名单压在几个板块时，直接跳，不用退回首页再点
        final List<String> sib = siblingBlocks(bk);
        if (sib.size() > 0) {
            TextView jmp = Ui.t(this, Ui.TS_TINY, Palette.ACCENT);
            jmp.setText("同名单板块 ›");
            jmp.setPadding(dp(6), dp(4), dp(6), dp(4));
            jmp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    final String[] items = new String[sib.size()];
                    for (int i = 0; i < sib.size(); i++) items[i] = sib.get(i);
                    new android.app.AlertDialog.Builder(BlockActivity.this)
                            .setTitle("今日名单的板块")
                            .setItems(items, new android.content.DialogInterface.OnClickListener() {
                                @Override public void onClick(android.content.DialogInterface d, int w) {
                                    android.content.Intent it = new android.content.Intent(BlockActivity.this, BlockActivity.class);
                                    it.putExtra("bk", items[w]);
                                    it.putExtra("nm", items[w]);
                                    startActivity(it);
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }
            });
            h.addView(jmp);
        }
        TextView cnt = Ui.t(this, Ui.TS_TINY, total > 0 || !ready ? Palette.TXT4 : Palette.WARN);
        // 11.21.0：0 只时原来写「全市场 0 只」——读起来像「全市场没有股票」，实际是「本机表里没有这个板块」
        cnt.setText(!ready ? "板块表未载入" : (total > 0 ? ("全市场 " + total + " 只") : "本机表查无此板块"));
        h.addView(cnt);
        root.addView(h);

        // ── 11.8.8：页面骨架改成「一行定调 + 我的暴露 + 列表」，体检卡全部下移到列表之后并默认折叠。
        // 原来列表上方有 2 行口径说明 + 2 行样本统计 + 6 张卡 + 集中度警示，约 24 行才看到第一只股票。
        _bk = bk;
        // 12-10：进页时把当日龙虎榜读进来（只读本机缓存/包内，不联网），行内席位标签与上榜统计都靠它
        try { Lhb.load(this); } catch (Throwable ignore) { }
        _head = new LinearLayout(this);
        _head.setOrientation(LinearLayout.VERTICAL);
        _head.setPadding(0, dp(1), 0, dp(4));
        root.addView(_head);
        // 定调行：全板块中位 + 涨跌家数 + 成交额 + 热度档 + 涨龙/额龙，一行说完「这个板块今天怎么样」
        _qLine = new TextView(this);
        if (total > 0) {
            _qLine.setText("全板块 " + total + " 只 取行情中…");
        } else {
            // 11.21.0：0 成分时不再写「取行情中」——那会让人一直等一个永远不会来的回执。
            // 这一格只说真相：表里有 397 个板块、没有你点的这个，并给一条能走的路。
            _qLine.setText(ready
                    ? ("本机板块表（" + Data.bkTotal() + " 只 / " + Data.bkBlockN() + " 个板块）里没有「" + bk
                        + "」——不是行情慢，是名字对不上表。点此重新拉表 ›")
                    : ("板块表没读到：" + Data.bkErr() + "。点此去设置拉表 ›"));
            _qLine.setTextColor(Palette.WARN);
            _qLine.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 表不在手上，重试用处不大；这一步直接把人送到「数据源」这个能真正修它的地方
                    try {
                        startActivity(Router.settings(BlockActivity.this));
                    } catch (Throwable ignore) { }
                }
            });
        }
        _qLine.setTextSize(Ui.TS_BODY);
        if (total > 0) _qLine.setTextColor(Palette.TXT4);   // 0 只那条用警示色，别被这里刷回灰
        _qLine.setLineSpacing(dp(2), 1f);
        _qLine.setPadding(0, dp(2), 0, dp(3));
        _head.addView(_qLine);

        // 11.21.0：相近板块候选。表里没有「通信·算力」这种题材组合名，但表里有「通信」——
        // 把候选摆出来让人自己点，比自动替换安全：点下去的是他确认过的那个板块。
        if (near != null && !near.isEmpty()) {
            LinearLayout nr = new LinearLayout(this);
            nr.setOrientation(LinearLayout.HORIZONTAL);
            nr.setGravity(Gravity.CENTER_VERTICAL);
            TextView tip = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
            tip.setText("相近板块：");
            nr.addView(tip);
            for (int i = 0; i < near.size(); i++) {
                final String bnm = near.get(i);
                TextView go = Ui.t(this, Ui.TS_TINY, Palette.ACCENT);
                go.setText(bnm + "›");
                go.setPadding(dp(2), dp(3), dp(8), dp(3));
                go.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent it = new android.content.Intent(BlockActivity.this, BlockActivity.class);
                            it.putExtra("bk", bnm);
                            it.putExtra("nm", bnm);
                            startActivity(it);
                        } catch (Throwable ignore) { }
                    }
                });
                nr.addView(go);
            }
            _head.addView(nr);
        }

        // 12-10：本板块今日上榜一行。回答「这个板块的钱是谁在买」——游资 / 机构 / 北向各几只。
        // 只陈列，不排序、不给结论；点这行进资金观察页看逐只席位。
        TextView _lb = new TextView(this);
        final int[] lc = {0, 0, 0, 0};   // 上榜总数 / 游资 / 机构 / 北向
        for (int i = 0; i < ps.size(); i++) {
            String cd = ps.get(i).optString("code", "");
            Lhb.F lf = Lhb.ok() ? Lhb.of(cd) : null;
            if (lf == null) continue;
            lc[0]++;
            String vd = Lhb.verdict(lf);
            if (vd.startsWith("游资")) lc[1]++;
            else if (vd.startsWith("机构")) lc[2]++;
            else if (vd.startsWith("北向")) lc[3]++;
        }
        if (lc[0] > 0) {
            _lb.setText("本板块今日上榜 " + lc[0] + " 只 ｜ 游资 " + lc[1] + " · 机构 " + lc[2]
                    + " · 北向 " + lc[3] + " ｜ 看逐只席位 ›");
            _lb.setTextSize(Ui.TS_TINY);
            _lb.setTextColor(Palette.ACCENT);
            _lb.setPadding(0, dp(1), 0, dp(3));
            _lb.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { startActivity(Router.lhb(BlockActivity.this)); }
                    catch (Throwable ignore) { }
                }
            });
            _head.addView(_lb);
        }

        // 12-10（P1）：资金点名行。回答「这块的净流入是板块性买盘，还是一两只票的钱」。
        // 口径写死：产线盘后逐票主力净额（stockflow.json），与上方东财当日累计实时口径不同源，不混用、不平均。
        try { StockFlow.load(this); } catch (Throwable ignore) { }
        if (StockFlow.ok() && !Double.isNaN(StockFlow.mf(bk))) {
            double mfv = StockFlow.mf(bk);
            String[][] tp = StockFlow.top(bk);
            HashMap<String, String> nmOf = new HashMap<String, String>();
            for (int i = 0; i < ps.size(); i++) {
                String cd0 = ps.get(i).optString("code", "");
                String nn = ps.get(i).optString("name", "");
                if (!cd0.isEmpty() && !nn.isEmpty()) nmOf.put(cd0, nn);
            }
            StringBuilder fb = new StringBuilder();
            fb.append("盘后资金 ").append(StockFlow.date()).append(" ｜ 合计 ")
              .append(mfv > 0 ? "净流入 " : mfv < 0 ? "净流出 " : "")
              .append(Num.amtSigned(Math.abs(mfv)))
              .append(" ｜ 流入 ").append(StockFlow.inN(bk)).append("/").append(StockFlow.totN(bk)).append(" 只");
            double t1 = Double.NaN;
            if (tp != null && tp.length > 0 && tp[0] != null) {
                fb.append(" ｜ 前三 ");
                int lim = Math.min(3, tp.length);
                for (int i = 0; i < lim; i++) {
                    if (tp[i] == null) continue;
                    if (i > 0) fb.append("、");
                    String cd0 = tp[i][0];
                    String nn = nmOf.get(cd0);
                    if (nn == null || nn.isEmpty()) nn = PickTrack.quoteName(cd0);
                    if (nn == null || nn.isEmpty()) nn = cd0;
                    double v = Double.parseDouble(tp[i][1]);
                    fb.append(nn).append(" ").append(Num.amtSigned(v));
                    if (mfv > 0 && v > 0) fb.append("(").append(Num.pct(v / mfv * 100, 0)).append(")");
                    if (i == 0) t1 = v;
                }
            }
            // 集中度判定：单只占板块净额 ≥60% 就是「一只票定板块」，这是要看见的风险，不是推荐理由
            TextView lf2 = new TextView(this);
            String conc;
            boolean warn = false;
            if (mfv > 0 && !Double.isNaN(t1) && t1 > 0) {
                double sh = t1 / mfv * 100;
                if (sh >= 60) { warn = true; conc = " ｜ ⚠ 单只占 " + Num.pct(sh, 0) + "：这块的净流入主要来自这一只票，不是板块性买盘"; }
                else conc = " ｜ 单只最高占 " + Num.pct(sh, 0) + "（不到 60%，属板块性买盘）";
            } else if (mfv < 0) {
                conc = " ｜ 板块整体净流出，点名的这几只是流出最少（或逆势流入）的";
            } else conc = "";
            lf2.setText(fb.toString() + conc);
            lf2.setTextSize(Ui.TS_TINY);
            lf2.setTextColor(warn ? Palette.WARN : Palette.TXT3);
            lf2.setLineSpacing(dp(2), 1f);
            lf2.setPadding(0, dp(1), 0, dp(3));
            _head.addView(lf2);
        }

        // 我的暴露行：只在确实有名单/池落在本板块时出现，一行说完，含「押注单一」风险提示
        _mineLine = new TextView(this);
        _mineLine.setVisibility(TextView.GONE);
        _mineLine.setTextSize(Ui.TS_TINY);
        _mineLine.setTextColor(Palette.TXT3);
        _mineLine.setLineSpacing(dp(2), 1f);
        _mineLine.setPadding(0, 0, 0, dp(3));
        _head.addView(_mineLine);
        String mine = mineLine(bk, pkx, local);
        if (!mine.isEmpty()) {
            _mineLine.setText(mine);
            _mineLine.setTextColor(mine.startsWith("⚠") ? Palette.WARN : Palette.TXT3);
            _mineLine.setVisibility(TextView.VISIBLE);
        }

        if (!ready || ps.isEmpty()) {
            TextView empty = Ui.t(this, Ui.TS_BODY, Palette.TXT2);
            empty.setText(ready
                    ? ("板块表里没有「" + bk + "」的成分。\n产线表按东财细分行业分 397 个板块，"
                       + "如果这个名字是从旧缓存里带过来的，两边分类对不上就会出现空页。")
                    : "板块表（assets/board.json）读不到，页面看不了。\n重装当前版本、或在设置里拉一次表后再进来。");
            empty.setLineSpacing(dp(3), 1f);
            empty.setPadding(0, dp(16), 0, 0);
            root.addView(empty);
            ScrollView sc0 = new ScrollView(this);
            sc0.addView(root);
            setContentView(sc0);
            return;
        }

        // ── 11.8.11：条件条。首屏只留「筛选」「排序」两个入口 + 搜索，
        //    选项进底部面板与下拉——平铺胶囊得横滑才知道有什么，也看不出当前选了几项 ──
        _ps = ps;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(5));
        bar.addView(facBtn());
        bar.addView(sortBtn());
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("搜名称/代码");
        et.setHintTextColor(Palette.TXT5);
        et.setTextSize(Ui.TS_MICRO);
        et.setTextColor(Palette.TXT1);
        et.setSingleLine(true);
        et.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_BTN, this));
        et.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        elp.leftMargin = dp(6);
        et.setLayoutParams(elp);
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                _q = e == null ? "" : e.toString().trim();
                renderBody();
            }
        });
        bar.addView(et);
        root.addView(bar);

        // 11.8.11：生效条件条。只有真有条件时才占一行——一条一个 ✕，点即撤，不必再开面板
        _chipRow = new LinearLayout(this);
        _chipRow.setOrientation(LinearLayout.HORIZONTAL);
        _chipRow.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.HorizontalScrollView chipS = new android.widget.HorizontalScrollView(this);
        chipS.setHorizontalScrollBarEnabled(false);
        chipS.addView(_chipRow, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        root.addView(chipS);
        syncFac();

        // 11.8.3：列头——名次 / 板块成分 / 流通市值 / 现价·涨跌。
        // 11.8.2 把名次和市值塞在行内，字小又不对齐，看着像没有；这里先立列头，再让每行对齐到列。
        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.HORIZONTAL);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        hd.setPadding(dp(11), dp(1), dp(11), dp(4));
        // 11.8.9：名次列撤掉（含成交额排序入口）——三列：成分 / 流通市值 / 现价·涨跌
        hd.addView(hcell("板块成分", 0, Gravity.LEFT));
        hd.addView(sortHead("流通市值", dp(62), Gravity.RIGHT, 1));
        hd.addView(sortHead("现价 · 涨跌", dp(66), Gravity.RIGHT, 0));
        root.addView(hd);

        _body = new LinearLayout(this);
        _body.setOrientation(LinearLayout.VERTICAL);
        root.addView(_body);

        // ── 列表之后：板块体检（默认收起）。强度/结构/热度/横向对比都是「体检」，不是「今天买什么」──
        _exam = new LinearLayout(this);
        _exam.setOrientation(LinearLayout.VERTICAL);
        _exam.setVisibility(LinearLayout.GONE);
        root.addView(foldHead("板块体检", "强度 · 结构 · 热度 · 横向对比", _exam));
        root.addView(_exam);

        _ann = new LinearLayout(this);
        _ann.setOrientation(LinearLayout.VERTICAL);
        _ann.setVisibility(LinearLayout.GONE);
        root.addView(foldHead("消息面", "本板块公司公告", _ann));
        root.addView(_ann);

        // ── 页尾：口径说明默认收起。解释性文字不再占首屏 ──
        _note = new LinearLayout(this);
        _note.setOrientation(LinearLayout.VERTICAL);
        _note.setVisibility(LinearLayout.GONE);
        root.addView(foldHead("口径说明", "覆盖范围 · 名次与龙一 · 分类来源", _note));
        root.addView(_note);

        TextView noteTv = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        noteTv.setText("全市场口径：" + (ready ? ("产线板块表 " + Data.bkTotal() + " 只，本板块 " + total + " 只")
                : "板块表（board.json）没读到，页面为空") +
                "；本机有行情的 " + local + " 只，其余只列名称。点一行看详情。");
        noteTv.setLineSpacing(dp(2), 1f);
        noteTv.setPadding(0, dp(2), 0, dp(4));
        _note.addView(noteTv);
        if (ready && local == 0) {
            TextView why = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
            why.setText("本机对这 " + total + " 只都没有日线缓存——不是没消息，是没在盯；消息面照常查。");
            why.setLineSpacing(dp(2), 1f);
            why.setPadding(0, 0, 0, dp(4));
            _note.addView(why);
        }
        TextView foot = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        foot.setText("名次＝当前排序口径的排名（默认涨跌幅，只排有报价的票）；点列头可换按涨跌幅/市值/成交额排，排序时不分段；"
                + "涨龙＝涨幅第一（金）、额龙＝成交额第一（蓝），挂在票名前的单字徽标上，定调行同时给出全称；"
                + "排序入口：列头「流通市值」「现价·涨跌」，或胶囊组「排序 涨幅/市值/成交额」（点徽标也可）；"
                + "市值＝流通市值，与价格同一次请求取回。"
                + "分类来源：产线 board.json（东财细分行业，397 个；5194 只，零空值）。"
                + "细分行业当日涨幅本地没有数据源，页面上不显示；一级板块涨幅见详情页「环境」卡。");
        foot.setLineSpacing(dp(2), 1f);
        foot.setPadding(0, dp(2), 0, 0);
        _note.addView(foot);

        // 卡片本体建好后再挂到折叠容器里（顺序：热度 → 强度/结构/我的 → 横向对比，最后是名单分布）
        _sink = _exam;
        addHeatCard();
        addProLines(ps, rm);
        addRankLines(rm);
        _sink = null;
        String dist = distLine(bk);
        if (!dist.isEmpty()) {
            TextView dv = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
            dv.setText(dist);
            dv.setLineSpacing(dp(2), 1f);
            dv.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, this));
            dv.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = dp(6);
            dv.setLayoutParams(dlp);
            _exam.addView(dv);
        }
        _sink = _ann;
        addAnnCard(ps);
        _sink = null;

        renderBody();
        loadBlockQuotes();

        // 11.21.0：行情看门狗。取行情是异步的，失败分支只覆盖「请求回了但为空」；
        // 真正卡住的（线程没跑起来、请求挂死）原来没有任何出口，页面就一直写「取行情中」。
        // 20 秒还没把这一行改掉，就明说是「无回执」，并给一次手点重试。
        _qWatch = new android.os.Handler(android.os.Looper.getMainLooper());
        _qWatch.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || _qLine == null) return;
                CharSequence t = _qLine.getText();
                if (t == null || t.toString().indexOf("取行情中") < 0) return;
                _qLine.setText("行情 20 秒无回执（网络/接口问题）· 点此重试");
                _qLine.setTextColor(Palette.WARN);
                _qLine.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        _qLine.setText("全板块 " + _ps.size() + " 只 取行情中…");
                        _qLine.setTextColor(Palette.TXT4);
                        loadBlockQuotes();
                    }
                });
            }
        }, 20000);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        setContentView(sc);
    }

    /** 11.8.11：筛选入口。文字带生效条数，选项不铺在页面上——铺开就得横滑才知道有什么 */
    TextView facBtn() {
        TextView t = new TextView(this);
        t.setTextSize(Ui.TS_MICRO);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFilterSheet(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        t.setLayoutParams(lp);
        _facBtn = t;
        return t;
    }

    int facCount() {
        return (_filter != 0 ? 1 : 0) + (_rank != 0 ? 1 : 0) + (_cap != 0 ? 1 : 0);
    }

    /** 11.8.11：一处刷新——入口文字、按钮描边、条件条。任何筛选改动都只调它 + renderBody */
    void syncFac() {
        int n = facCount();
        if (_facBtn != null) {
            _facBtn.setText(n > 0 ? ("筛选 " + n) : "筛选");
            _facBtn.setTextColor(n > 0 ? Palette.ACCENT : Palette.TXT4);
            _facBtn.setBackground(Ui.bg(n > 0 ? Palette.ACCENT_20 : Palette.CARD,
                    n > 0 ? Palette.ACCENT_40 : Palette.LINE, Ui.R_BTN, this));
        }
        if (_sortBtn != null) {
            String k = !_sortOn ? "默认" : _skey == 2 ? "成交额" : _skey == 1 ? "市值"
                    : _skey == 3 ? "结构分" : _skey == 4 ? "主力" : "涨幅";
            _sortBtn.setText("排序 " + k + (_sortOn && _sasc ? " ▴" : " ▾"));
            _sortBtn.setTextColor(_sortOn ? Palette.ACCENT : Palette.TXT4);
            _sortBtn.setBackground(Ui.bg(Palette.CARD, _sortOn ? Palette.ACCENT_40 : Palette.LINE, Ui.R_BTN, this));
        }
        if (_chipRow != null) fillChips();
    }

    /** 11.8.11：生效条件条。统一「维度 值」，不用记胶囊的排列顺序；一条一个 ✕，点即撤 */
    void fillChips() {
        _chipRow.removeAllViews();
        if (facCount() == 0) {
            _chipRow.setVisibility(LinearLayout.GONE);
            return;
        }
        _chipRow.setVisibility(LinearLayout.VISIBLE);
        if (_filter != 0) _chipRow.addView(chip(_filter == 1 ? "范围 有行情" : "范围 名单+池", 1));
        if (_rank != 0) _chipRow.addView(chip("名次 前" + _rank, 2));
        if (_cap != 0) _chipRow.addView(chip("市值 " + capName(_cap), 3));
        if (facCount() > 1) {
            TextView c = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
            c.setText("清空");
            c.setPadding(dp(6), dp(3), dp(6), dp(3));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    _filter = 0; _rank = 0; _cap = 0;
                    syncFac(); renderBody();
                }
            });
            _chipRow.addView(c);
        }
    }

    /** 一个条件一整块：点它等于撤掉它（which 1 范围 / 2 名次 / 3 市值） */
    TextView chip(String txt, final int which) {
        TextView t = Ui.t(this, Ui.TS_MICRO, Palette.ACCENT);
        t.setText(txt + "  ✕");
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(Ui.bg(Palette.ACCENT_9, Palette.ACCENT_33, Ui.R_BTN, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(5);
        t.setLayoutParams(lp);
        t.setContentDescription("取消条件：" + txt);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (which == 1) _filter = 0;
                else if (which == 2) _rank = 0;
                else _cap = 0;
                syncFac(); renderBody();
            }
        });
        return t;
    }

    /** 11.8.11：底部筛选面板。三组勾选即时生效，不用点确定——改一项立刻看到列表变，
     *  也不用横滑找选项。排序不在这里：那是高频单值，留在外面做下拉。 */
    void showFilterSheet() {
        final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        LinearLayout rootBox = new LinearLayout(this);
        rootBox.setOrientation(LinearLayout.VERTICAL);

        View mask = new View(this);
        mask.setBackgroundColor(Palette.MASK);
        mask.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        rootBox.addView(mask, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Palette.CARD);
        float r = dp(14);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setPadding(dp(14), dp(4), dp(14), dp(14));
        rootBox.addView(panel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 手柄：给一个「这是从下面拉出来的」提示，不加也能关
        View grip = new View(this);
        android.graphics.drawable.GradientDrawable gb = new android.graphics.drawable.GradientDrawable();
        gb.setColor(Palette.LINE);
        gb.setCornerRadius(dp(2));
        grip.setBackground(gb);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(38), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(6);
        glp.bottomMargin = dp(8);
        panel.addView(grip, glp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.t(this, Ui.TS_TITLE2, Palette.TXT1);
        title.setText("筛选");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);
        panel.addView(head);

        final java.util.ArrayList<TextView> opts = new java.util.ArrayList<TextView>();
        final java.util.ArrayList<int[]> ids = new java.util.ArrayList<int[]>();

        sheetGroup(panel, opts, ids, 1, "范围", new String[]{"全部", "只看有行情", "只看名单+池"}, new int[]{0, 1, 2});
        if (_ps != null && _ps.size() >= 50) {
            sheetGroup(panel, opts, ids, 2, "名次（按本板块涨幅）", new String[]{"全部", "前10", "前20", "前50"}, new int[]{0, 10, 20, 50});
        } else if (_ps != null && _ps.size() >= 20) {
            sheetGroup(panel, opts, ids, 2, "名次（按本板块涨幅）", new String[]{"全部", "前10", "前20"}, new int[]{0, 10, 20});
        } else {
            sheetGroup(panel, opts, ids, 2, "名次（按本板块涨幅）", new String[]{"全部", "前10"}, new int[]{0, 10});
        }
        sheetGroup(panel, opts, ids, 3, "流通市值", new String[]{"全部", "<50亿", "50-200亿", "≥200亿"}, new int[]{0, 1, 2, 3});

        TextView reset = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
        reset.setText("重置全部");
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, dp(12), 0, dp(6));
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                _filter = 0; _rank = 0; _cap = 0;
                syncFac(); renderBody();
                for (int k = 0; k < opts.size(); k++) {
                    int[] id = ids.get(k);
                    boolean on = id[0] == 1 ? _filter == id[1]
                            : id[0] == 2 ? _rank == id[1] : _cap == id[1];
                    styleOpt(opts.get(k), on);
                }
            }
        });
        panel.addView(reset);

        TextView done = Ui.t(this, Ui.TS_BODY, Palette.ON_LIGHT);
        done.setText("完成");
        done.setGravity(Gravity.CENTER);
        done.setPadding(0, dp(10), 0, dp(10));
        done.setBackground(Ui.bg(Palette.ACCENT, Palette.ACCENT, Ui.R_BTN, this));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(8);
        done.setLayoutParams(dlp);
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        panel.addView(done);

        for (int k = 0; k < opts.size(); k++) {
            int[] id = ids.get(k);
            boolean on = id[0] == 1 ? _filter == id[1]
                    : id[0] == 2 ? _rank == id[1] : _cap == id[1];
            styleOpt(opts.get(k), on);
        }

        d.setContentView(rootBox);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Palette.CLEAR));
            w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.BOTTOM);
        }
        d.show();
    }

    /** 面板里的一排选项。grp：1 范围 / 2 名次 / 3 市值；点一下即时改状态并就地刷选中态 */
    void sheetGroup(LinearLayout panel, final java.util.ArrayList<TextView> opts,
                    final java.util.ArrayList<int[]> ids, final int grp, String label,
                    String[] names, int[] vals) {
        TextView lb = Ui.t(this, Ui.TS_TINY, Palette.TXT5);
        lb.setText(label);
        lb.setPadding(dp(1), dp(12), 0, dp(6));
        panel.addView(lb);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < names.length; i++) {
            final int val = vals[i];
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(Ui.TS_TINY);
            t.setPadding(dp(11), dp(6), dp(11), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            t.setLayoutParams(lp);
            t.setTag(Integer.valueOf(grp * 1000 + (val == 50 ? 50 : val)));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (grp == 1) _filter = val;
                    else if (grp == 2) _rank = val;
                    else _cap = val;
                    // 11.8.5 规则保留：挑前 N 就该按名次连排，否则前 10 会跳着显示
                    if (grp == 2 && val > 0 && !_sortOn) setSort(0, false);
                    syncFac();
                    renderBody();
                    for (int k = 0; k < opts.size(); k++) {
                        int[] id = ids.get(k);
                        boolean on = id[0] == 1 ? _filter == id[1]
                                : id[0] == 2 ? _rank == id[1] : _cap == id[1];
                        styleOpt(opts.get(k), on);
                    }
                }
            });
            row.addView(t);
            opts.add(t);
            ids.add(new int[]{grp, val});
        }
        panel.addView(row);
    }

    void styleOpt(TextView t, boolean on) {
        t.setTextColor(on ? Palette.ACCENT : Palette.TXT2);
        t.setBackground(Ui.bg(on ? Palette.ACCENT_20 : Palette.CARD2,
                on ? Palette.ACCENT_40 : Palette.LINE, Ui.R_BTN, this));
    }

    /** 11.8.5：可点列头。点一次按该列降序，再点升序，第三次回默认（分段 + 涨幅降序）。
     *  箭头只出现在当前排序列上，其余列头保持灰——一眼看出这张表按什么排。 */
    TextView sortHead(String txt, int w, int gravity, final int key) {
        final TextView t = Ui.t(this, Ui.TS_MICRO, _sortOn && _skey == key ? Palette.ACCENT : Palette.TXT5);
        t.setText(headTxt(txt, key));
        t.setGravity(gravity);
        t.setSingleLine(true);
        if (w > 0) t.setLayoutParams(new LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT));
        else t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean asc = _sortOn && _skey == key && !_sasc;
                sortBy(key, asc);
            }
        });
        _heads.add(t);
        t.setTag(Integer.valueOf(key));
        return t;
    }

    final java.util.ArrayList<TextView> _heads = new java.util.ArrayList<TextView>();

    static String headTxt(String base, int key) { return base; }

    void refreshHeads() {
        for (int i = 0; i < _heads.size(); i++) {
            TextView t = _heads.get(i);
            Object k = t.getTag();
            int key = k instanceof Integer ? ((Integer) k).intValue() : -1;
            String base = key == 0 ? "现价 · 涨跌" : key == 1 ? "流通市值" : "名次";
            boolean on = _sortOn && _skey == key;
            t.setText(base + (on ? (_sasc ? " \u25b4" : " \u25be") : ""));
            t.setTextColor(on ? Palette.ACCENT : Palette.TXT5);
        }
    }

    /** 11.8.3：列头单元格。w<=0 表示吃剩余宽度（板块成分那一列） */
    TextView hcell(String txt, int w, int gravity) {
        TextView t = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        t.setText(txt);
        t.setGravity(gravity);
        t.setSingleLine(true);
        if (w > 0) t.setLayoutParams(new LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT));
        else t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return t;
    }

    static String capName(int v) {
        return v == 1 ? "<50亿" : v == 2 ? "50-200亿" : v == 3 ? "≥200亿" : "全部";
    }

    /** 11.7.1：列表主体。筛选与搜索都只改这一块的输入，不改统计口径 */
    void renderBody() {
        calcRank();
        _body.removeAllViews();
        List<JSONObject> view = new ArrayList<JSONObject>();
        String q = _q == null ? "" : _q.toLowerCase();
        int missCap = 0, missRank = 0;
        for (int i = 0; i < _ps.size(); i++) {
            JSONObject o = _ps.get(i);
            String tg = o.optString("tag", "");
            String cd0 = o.optString("code", "");
            if (_filter == 1 && "全市场".equals(tg)) continue;
            if (_filter == 2 && !("名单".equals(tg) || "池".equals(tg))) continue;
            // 11.8.2：排名档——只认有报价的名次；缺报价的票无法定位，直接不算命中，单独计数
            if (_rank > 0) {
                Integer r = rankMap().get(cd0);
                if (r == null) { missRank++; continue; }
                if (r.intValue() > _rank) continue;
            }
            // 11.8.2：市值档——缺市值的票不猜，隐藏并计数
            if (_cap != 0) {
                double mc = capOf(cd0);
                if (mc <= 0) { missCap++; continue; }
                if (!capOk(mc)) continue;
            }
            if (!q.isEmpty()) {
                String hit = o.optString("name", "") + " " + o.optString("code", "");
                if (!hit.toLowerCase().contains(q)) continue;
            }
            view.add(o);
        }
        if (view.isEmpty()) {
            TextView none = new TextView(this);
            String why = "";
            if (_rank > 0) why += " 排名前" + _rank;
            if (_cap != 0) why += " 市值" + capName(_cap);
            none.setText(_filter != 0 || !q.isEmpty() || _rank > 0 || _cap != 0
                    ? "当前条件下没有票（" + why.trim() + "）——取消一个条件再看" + (missCap > 0 ? "；另有 " + missCap + " 只因缺报价判不了市值" : "")
                    : "这个板块本机没有可显示的票");
            none.setTextSize(Ui.TS_NOTE);
            none.setTextColor(Palette.TXT4);
            none.setPadding(0, dp(10), 0, dp(10));
            _body.addView(none);
            return;
        }

        // 11.8.5：排序态走单列表——排序与四段分组不能同时成立（按市值升序排，名单段会把票硬堆到最前）。
        // 来源不丢：行内状态行照写「今日名单/自选池/扫描缓存」，只是不再分段落。
        if (_sortOn) {
            final java.util.ArrayList<JSONObject> hot = new java.util.ArrayList<JSONObject>();
            final java.util.ArrayList<JSONObject> cold = new java.util.ArrayList<JSONObject>();
            // 11.9.10：资金还没回数时不能把所有票打成「无数据」沉底——那会让点完排序的页面看起来像坏了。
            // 先按原顺序照常显示，取到数后 renderBody 会重绘成真排名。
            boolean pending = (_skey == 4 && _flowMap.isEmpty());
            if (pending) {
                hot.addAll(view);
            } else {
                for (int i = 0; i < view.size(); i++) {
                    JSONObject o = view.get(i);
                    if (Double.isNaN(sortVal(o.optString("code", "")))) cold.add(o); else hot.add(o);
                }
            }
            if (!pending) java.util.Collections.sort(hot, new java.util.Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    double va = sortVal(a.optString("code", "")), vb = sortVal(b.optString("code", ""));
                    int r = Double.compare(va, vb);
                    if (_sasc) r = -r;
                    return r != 0 ? r : a.optString("code", "").compareTo(b.optString("code", ""));
                }
            });
            String kn = _skey == 1 ? "流通市值" : _skey == 2 ? "成交额"
                    : _skey == 3 ? "结构分（0-100，缺分的不参与排序）"
                    : _skey == 4 ? ("主力净额（当日累计" + (_flowSrc.isEmpty() ? "，取数中" : "，" + _flowSrc) + "）")
                    : "涨跌幅";
            TextView st = new TextView(this);
            String tail;
            if (_skey == 4 && _flowMap.isEmpty())
                tail = " · 资金取数中，回来自动重排";
            else if (_skey == 4)
                tail = " · " + hot.size() + " 只有数" + (cold.isEmpty() ? "" : "，另 " + cold.size() + " 只无资金数据排在末位");
            else tail = " · " + hot.size() + " 只";
            st.setText("按 " + kn + (_sasc ? " 升序" : " 降序") + tail + "（点「排序」换口径，列头再点一次回分段）");
            st.setTextSize(Ui.TS_MICRO);
            st.setTextColor(Palette.ACCENT);
            st.setPadding(0, dp(2), 0, dp(5));
            _body.addView(st);
            for (int i = 0; i < hot.size(); i++) _body.addView(row(hot.get(i)));
            if (!cold.isEmpty()) {
                TextView ct2 = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
                ct2.setText((_skey == 4 ? "无资金数据 " : "无报价 ") + cold.size() + " 只（不参与排序）");
                ct2.setPadding(0, dp(12), 0, dp(4));
                _body.addView(ct2);
                for (int i = 0; i < cold.size(); i++) _body.addView(rowThin(cold.get(i)));
            }
            return;
        }

        String[] TAGN = {"名单", "池", "缓存", "全市场"};
        String[] TAGD = {"今日名单里同板块", "自选池里同板块", "扫过但没进池/名单", "全市场其余（无日线缓存）"};
        // 11.8.2：四段标题按语义分色 + 符号，滑下来一眼知道自己在哪一段（原来四段同色同字号）
        int[] TAGCOL = {Palette.KEY, Palette.ACCENT, Palette.TXT3, Palette.TXT4};
        String[] TAGSYM = {"\u25cf ", "\u25cf ", "\u25cb ", "\u00b7 "};
        int[] TAGX = new int[4];
        for (int i = 0; i < view.size(); i++) {
            String tg = view.get(i).optString("tag", "");
            if ("名单".equals(tg)) TAGX[0]++;
            else if ("池".equals(tg)) TAGX[1]++;
            else if ("缓存".equals(tg)) TAGX[2]++;
            else TAGX[3]++;
        }
        // 11.5.15：第四段默认只铺前 ALL_CAP 只，其余折起来——那一段本机无行情，滑完也判断不了什么
        final int ALL_CAP = 20;
        final List<JSONObject> restAll = new ArrayList<JSONObject>();
        // 11.7.6：无行情段先排「查得到名字」的，连名字都没有的（只在板块表里出现代码）沉到最后
        final List<JSONObject> coldOrder = new ArrayList<JSONObject>();
        for (int i = 0; i < view.size(); i++) {
            JSONObject o = view.get(i);
            if ("全市场".equals(o.optString("tag", ""))) coldOrder.add(o);
        }
        java.util.Collections.sort(coldOrder, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                boolean ea = a.optString("name", "").isEmpty(), eb = b.optString("name", "").isEmpty();
                if (ea != eb) return ea ? 1 : -1;
                return a.optString("code", "").compareTo(b.optString("code", ""));
            }
        });
        for (int t = 0; t < TAGN.length; t++) {
            if (TAGX[t] == 0) continue;
            TextView sec = Ui.t(this, Ui.TS_TINY, TAGCOL[t]);
            // 11.6.8：段标题带段内中位数，一眼看出这一段整体强弱
            String md = secMedian(view, TAGN[t]);
            sec.setText(TAGSYM[t] + TAGD[t] + " · " + TAGX[t] + " 只" + (md.isEmpty() ? "" : " ｜ 中位 " + md));
            sec.setPadding(0, dp(t == 0 ? 2 : 12), 0, dp(5));
            _body.addView(sec);
            int shown = 0;
            List<JSONObject> src = t == 3 ? coldOrder : view;
            for (int i = 0; i < src.size(); i++) {
                JSONObject o = src.get(i);
                if (!TAGN[t].equals(o.optString("tag", ""))) continue;
                if (t == 3) {
                    if (shown >= ALL_CAP) { restAll.add(o); continue; }
                    shown++;
                }
                _body.addView(t == 3 ? rowThin(o) : row(o));
            }
            if (t == 3 && !restAll.isEmpty()) {
                final TextView more = Ui.t(this, Ui.TS_NOTE, Palette.ACCENT);
                more.setText("展开其余 " + restAll.size() + " 只（无日线缓存，只给报价）");
                more.setPadding(dp(11), dp(9), dp(11), dp(9));
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int at = _body.indexOfChild(more);
                        if (at < 0) return;
                        for (int k = 0; k < restAll.size(); k++) _body.addView(rowThin(restAll.get(k)), at + k);
                        _body.removeView(more);
                    }
                });
                _body.addView(more);
            }
        }
        // 11.8.2：报价与名次已在 renderBody 开头参与构建（calcRank 在 onResume/applyBlockQuotes 里算），
        // 这里不再回补——原来「末尾再 applyBlockQuotes」会与「报价到达后重绘」互相调用。
    }

    /**
     * F：今日名单的板块分布。8 只分在 5 个板块 → 实际只有 5 个独立赌注。
     * 只统计名单（PKP），不动池子——池子是自选，不是今天押的注。
     */
    String distLine(String bk) {
        final HashMap<String, Integer> c = new HashMap<String, Integer>();
        int n = 0;
        try {
            synchronized (Data.PKP) {
                for (int i = 0; i < Data.PKP.size(); i++) {
                    JSONObject p = Data.PKP.get(i);
                    String code = p.optString("code", "");
                    if (code.isEmpty()) continue;
                    String k = p.optString("bname", "");
                    if (k.isEmpty()) k = Data.bkName(this, code);
                    if (k.isEmpty()) continue;
                    Integer v = c.get(k);
                    c.put(k, v == null ? 1 : v + 1);
                    n++;
                }
            }
        } catch (Throwable ignore) { }
        if (n <= 0) return "";
        List<String> ks = new ArrayList<String>(c.keySet());
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                int x = c.get(a), y = c.get(b);
                if (x != y) return y - x;
                return a.compareTo(b);
            }
        });
        StringBuilder sb = new StringBuilder();
        int here = c.containsKey(bk) ? c.get(bk) : 0;
        // 11.7.6：本板块 0 只时必须先说清「不在这里」，否则读者会把整张名单的分布当成这个板块的
        if (here > 0) {
            sb.append("今日名单 ").append(n).append(" 只，压在 ").append(c.size()).append(" 个板块上（本板块 ")
                    .append(here).append(" 只）：");
        } else {
            sb.append("本板块 0 只 ｜ 今日名单 ").append(n).append(" 只压在别的 ").append(c.size()).append(" 个板块上：");
        }
        int lim = Math.min(6, ks.size());
        for (int i = 0; i < lim; i++) {
            if (i > 0) sb.append("、");
            sb.append(ks.get(i)).append("×").append(c.get(ks.get(i)));
        }
        if (ks.size() > lim) sb.append(" 等 ").append(ks.size()).append(" 个");
        return sb.toString();
    }

    /** 有本地行情的票：两行（名称+代码 / 状态+量），右侧价格与涨跌。点击进详情（按当前口径） */
    View row(final JSONObject o) {
        final String code = o.optString("code", "");
        String name = o.optString("name", "");
        if (name.isEmpty() || name.equals(code)) name = PickTrack.quoteName(code);
        if (name.isEmpty()) name = code;

        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(11), dp(9), dp(11), dp(9));
        // 11.6.8：从池行点进来那只票给淡描边，滑到哪都知道「我那只」在这
        boolean me = code.equals(_self);
        c.setBackground(Ui.bg(Palette.CARD, me ? Palette.ACCENT_40 : Palette.LINE, Ui.R_CARD, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        c.setLayoutParams(lp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // 11.8.9：#n 名次去掉——那是个抽象序数，占 24dp 又不告诉你任何身份。
        // 腾出来的位置换成「涨」「额」两个单字徽标：涨龙（涨幅第一，金）/ 额龙（成交额第一，蓝）。
        // 名次仍在内部算（前10/20/50 靠它筛），只是不再顶在每只票前面。
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        if (code.equals(_chgLead)) {
            TextView chgChip = leadChip("涨", "涨幅第一，点这里按涨幅排", Palette.KEY);
            chgChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { sortBy(0, false); }
            });
            nameRow.addView(chgChip);
        }
        if (code.equals(_amtLead)) {
            TextView amtChip = leadChip("额", "成交额第一，点这里按成交额排", Palette.ACCENT);
            amtChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { sortBy(2, false); }
            });
            nameRow.addView(amtChip);
        }
        TextView nmv = Ui.t(this, Ui.TS_TITLE2, Palette.TXT0, true);
        nmv.setText(name + "  " + code);
        nmv.setSingleLine(true);
        nmv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameRow.addView(nmv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // 11.9.10：按主力净额排序时行内必须看得见这只票的净额——只给顺序不给数是「排名」，
        // 看得见数才叫「按资金排」。只在资金口径下出现，别的排序不占位，列头三列结构不变。
        if (_skey == 4) {
            double fv = flowOf(code);
            TextView ft = new TextView(this);
            boolean fm = Double.isNaN(fv);
            ft.setText(fm ? Words.MISS : Num.amtSigned(fv / 1e8));
            ft.setTextSize(Ui.TS_TINY);
            ft.setTextColor(fm ? Palette.TXT5 : Num.c(fv / 1e8));
            ft.setPadding(dp(4), 0, dp(2), 0);
            nameRow.addView(ft);
        }
        left.addView(nameRow);

        // 11.6.8：状态与量沿用池行同一套出口（Diagnose），这页不再只有价格
        JSONObject rj = _rm.get(code);
        Diagnose dg = rj == null ? null : Diagnose.of(rj);
        TextView sub = new TextView(this);
        String hs = Store.holdSince(this, code);
        StringBuilder sb = new StringBuilder();
        String tg = o.optString("tag", "");
        // 11.8.12：「全市场」不是「扫描缓存」——四段里前三位是本机有行情的来源，第四段是仅有报价的票，
        // 标签写错，用户会以为这只票在扫描结果里（数据来源与「有价」是两件事）。
        sb.append("名单".equals(tg) ? "今日名单" : "池".equals(tg) ? "自选池"
                : "缓存".equals(tg) ? "扫描缓存" : "全市场");
        if (dg != null && dg.sub != null && !dg.sub.isEmpty()) sb.append(" · ").append(dg.sub);
        if (!hs.isEmpty()) sb.append(" · T+").append(Math.max(0, Store.daysSince(this, hs)));
        double net = o.optDouble("net", Double.NaN);
        if (!Double.isNaN(net) && !Double.isInfinite(net)) {
            sb.append(" · 净期望 ").append(Num.pct(net));
        }
        // 12-10：今日上榜的票补一句席位性质——同一个板块里，游资主导和机构主导是两回事。
        // 只取 verdict 的第一段，行是单行的，写长了会把后面的净期望挤掉。
        Lhb.F lf = Lhb.ok() ? Lhb.of(code) : null;
        if (lf != null) {
            String vd = Lhb.verdict(lf);
            int dot = vd.indexOf(" · ");
            if (dot > 0) vd = vd.substring(0, dot);
            if (!vd.isEmpty()) sb.append(" · 榜上·").append(vd);
        }
        if (me && _rankN > 0) sb.append(" · 本板块第 ").append(_rankK).append("/").append(_rankN);
        sub.setText(sb.toString());
        sub.setTextSize(Ui.TS_MICRO);
        sub.setTextColor(Palette.TXT4);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(2), 0, 0);
        left.addView(sub);

        // 量格：与池行同口径（非交易日走日线两日量对，单位只写一次）
        if (rj != null) {
            String vt = volCell(rj, dg);
            if (!vt.isEmpty()) {
                TextView vv = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
                vv.setText(vt);
                vv.setSingleLine(true);
                vv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                vv.setPadding(0, dp(2), 0, 0);
                left.addView(vv);
            }
        }
        c.addView(left);

        // 11.8.3：市值独立成列（右对齐、固定宽）——原来缩在名字下面一行，扫不到、也对不齐
        TextView cpv = Ui.t(this, Ui.TS_TINY, capOf(code) > 0 ? Palette.TXT3 : Palette.TXT5);
        cpv.setText(capShort(code));
        cpv.setGravity(Gravity.RIGHT);
        cpv.setSingleLine(true);
        cpv.setPadding(0, 0, dp(6), 0);
        cpv.setLayoutParams(new LinearLayout.LayoutParams(dp(62), LinearLayout.LayoutParams.WRAP_CONTENT));
        c.addView(cpv);

        double px = o.optDouble("price", Double.NaN);
        double chg = o.optDouble("chg", Double.NaN);
        // 11.8.12：先取全板块实时报价，再退回本机缓存行。原来这里只读缓存：筛选/排序后列表走单列表，
        // 「全市场其余」的票从 rowThin（读 _bq）换成 row（只读缓存），于是价格与涨跌成了「—」——
        // 这就是「筛选之后有的刷新不出来」的直接原因。
        double[] qv = _bq.get(code);
        if (qv != null && qv.length >= 3 && qv[2] > 0 && qv[1] > 0) {
            px = qv[2];
            chg = (qv[2] / qv[1] - 1) * 100;
        }
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.RIGHT);
        TextView pv = Ui.t(this, Ui.TS_TITLE2, Palette.TXT1);
        pv.setText(Double.isNaN(px) || Double.isInfinite(px) ? "--" : Fmt.fmt(px, 2));
        pv.setGravity(Gravity.RIGHT);
        right.addView(pv);
        TextView cv = new TextView(this);
        // 11.8.13：停牌票（连续 3 轮无价、报价时刻停在往日）价格保留上一次的，涨跌位写「停牌」，
        // 不再显示成「—」让人以为数据没取到；冷却 10 分钟自动重试，复牌当天自己回来
        boolean sus = PickTrack.susMarked(code) && (qv == null || qv.length < 3 || qv[2] <= 0);
        if (sus) {
            cv.setText("停牌");
            cv.setTextColor(Palette.TXT4);
        } else if (Double.isNaN(chg) || Double.isInfinite(chg)) {
            cv.setText("--");
            cv.setTextColor(Palette.TXT4);
        } else {
            cv.setText(Num.pct(chg));
            cv.setTextColor(chg > 0 ? Palette.UP : chg < 0 ? Palette.DOWN : Palette.TXT3);
        }
        cv.setTextSize(Ui.TS_TINY);
        cv.setGravity(Gravity.RIGHT);
        cv.setPadding(0, dp(2), 0, 0);
        right.addView(cv);
        right.setLayoutParams(new LinearLayout.LayoutParams(dp(66), LinearLayout.LayoutParams.WRAP_CONTENT));
        c.addView(right);

        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(Router.detail(BlockActivity.this, Data.BID, code));
                } catch (Throwable ignore) { }
            }
        });
        return c;
    }

    /** 全市场其余：只有名称与代码的细行。11.8.0：右侧补实时价格与涨跌（本机没缓存也能看到） */
    View rowThin(final JSONObject o) {
        final String code = o.optString("code", "");
        String name = o.optString("name", "");
        if (name.isEmpty() || name.equals(code)) name = PickTrack.quoteName(code);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(11), dp(6), dp(11), dp(6));

        TextView t = Ui.t(this, Ui.TS_NOTE, Palette.TXT2);
        t.setText((name.isEmpty() ? code + "  · 仅代码" : name + "  " + code));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 11.9.9：列头是三列（成分 / 流通市值 / 现价·涨跌），这行原来只画了两列，
        // 「流通市值」整列空着，看着像表头写错了。补上短市值，缺就 "--"。
        TextView mv = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
        mv.setText(capShort(code));
        mv.setSingleLine(true);
        mv.setGravity(Gravity.RIGHT);
        mv.setPadding(0, 0, dp(6), 0);
        mv.setLayoutParams(new LinearLayout.LayoutParams(dp(62), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(mv);

        TextView px = new TextView(this);
        double[] v = _bq.get(code);
        if (v != null && v.length >= 3 && v[2] > 0 && v[1] > 0) {
            double chg = (v[2] / v[1] - 1) * 100;
            px.setText(Fmt.fmt(v[2], 2) + "  " + sgn(chg) + "%");
            px.setTextColor(chg > 0 ? Palette.UP : chg < 0 ? Palette.DOWN : Palette.TXT3);
        } else {
            // 11.8.13：停牌票不再写「—」，明确说停牌（价格位此时为空是正常的：本来就没成交）
            px.setText(PickTrack.susMarked(code) ? "停牌" : "--");
            px.setTextColor(Palette.TXT4);
        }
        px.setTextSize(Ui.TS_NOTE);
        px.setSingleLine(true);
        px.setPadding(dp(6), 0, 0, 0);
        px.setLayoutParams(new LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));
        px.setGravity(Gravity.RIGHT);
        r.addView(px);
        _bqCell.put(code, px);

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v2) {
                try { startActivity(Router.detail(BlockActivity.this, Data.BID, code)); } catch (Throwable ignore) { }
            }
        });
        return r;
    }

    // 11.18.4：远端表落地即重画（板块热度/板块资金/席位这些都走这条路）。
    // 以前只在 onCreate 读一次表，static ok 一为真就不再重读，页面会一直停在旧日期。
    long seenStamp = 0;
    Runnable landHk = null;

    @Override protected void onResume() {
        super.onResume();
        if (landHk == null) landHk = new Runnable() {
            @Override public void run() {
                // 已经在关/已重建过的那一份不再重画（拉表回执里自己会 recreate 一次）
                if (isFinishing()) return;
                try { recreate(); } catch (Throwable ignore) { }
            }
        };
        WrSync.watchLand(landHk);
        if (seenStamp == 0) seenStamp = WrSync.STAMP;
        else if (seenStamp != WrSync.STAMP) { seenStamp = WrSync.STAMP; recreate(); }
    }

    @Override protected void onPause() {
        super.onPause();
        if (landHk != null) WrSync.unwatchLand(landHk);
        if (_qWatch != null) { _qWatch.removeCallbacksAndMessages(null); _qWatch = null; }
    }
}
