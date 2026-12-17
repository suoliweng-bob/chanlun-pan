package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 11.6.0：今日名单页（原首页「看这 N 只」弹窗整块搬出来）。
 *
 * 为什么必须从 Dialog 改成 Activity：弹窗挂在首页的窗口上，点一只进详情时只能
 * ① dismiss → 返回时弹窗已经没了，落回首页；或 ② hide 再 show → 得自己管生命周期，
 * 系统回收窗口后还还原不回来。独立页面返回走的是 activity 栈，天然回到原处，
 * 滚动位置由 Activity 自己保留，不需要任何补偿逻辑。
 *
 * 顺带解决「看不到当天行情」：弹窗原来只在打开那一刻读名单快照价，之后一动不动。
 * 这里每 10 秒拉一轮现价（走 PickTrack.quoteBatch，与首页池行同一条报价链、同一个
 * 3 秒复用窗口），只改文本；取不到就明写「取不到」，绝不拿名单价冒充今天。
 *
 * 只陈列不推荐：名单的分档、排序、名额全部来自产线名单（Data.PKP），本页不重算、
 * 不排序、不增删，也不出现「建议买/卖」。
 */
public class StPickActivity extends Activity {

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    final android.os.Handler ph = new android.os.Handler();
    Runnable ptick;
    final java.util.HashMap<String, TextView> rows = new java.util.HashMap<String, TextView>();
    final java.util.HashMap<String, Double> cost = new java.util.HashMap<String, Double>();
    TextView liveNote;
    boolean fresh = false;
    String lastKey;
    boolean booted = false;   // 首帧必须拉一次：盘后进页面也要看到「今天收在多少」

    @Override protected void onCreate(Bundle b) {
        Crash.note("名单");
        super.onCreate(b);
        // 直接冷启动（比如以后加深链）时静态池可能是空的，先让缓存落回内存
        try { if (pickRows().isEmpty()) WrSync.applyCache(this); } catch (Throwable ignore) { }
        render();
    }

    static List<JSONObject> pickRows() {
        List<JSONObject> r = new ArrayList<JSONObject>();
        try {
            synchronized (Data.PKP) { r.addAll(Data.PKP); }
        } catch (Throwable ignore) { }
        return r;
    }

    void render() {
        final List<JSONObject> ps = pickRows();
        final String today = Fmt.now().substring(0, 10).replace("-", "");
        fresh = !Data.PKDAY.isEmpty() && Data.PKDAY.equals(today);
        // 11.6.4：休市日拿着最近交易日的名单是正常态，标题不再打橙色「非今日」
        final boolean wk = !fresh && !Data.PKDAY.isEmpty() && !PickLocal.tradeDay()
                && Data.PKDAY.equals(Spot.prevWorkday(today));
        lastKey = Data.PKVER + "|" + Data.PKDAY;
        booted = false;
        final String dayTxt = Data.PKDAY.length() == 8
                ? Data.PKDAY.substring(4, 6) + "-" + Data.PKDAY.substring(6, 8) : "--";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(10), dp(14), dp(20));

        // ── 标题行：返回 / 名单名 / 排序口径 ──
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.tap(new TextView(this));
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(4), dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        h.addView(back);
        TextView title = new TextView(this);
        title.setText(ps.isEmpty() ? "今日名单"
                : (fresh ? ("可做 " + ps.size() + " 只")
                : (wk ? (dayTxt + " 名单 · 周末休市") : (dayTxt + " 名单 · 非今日"))));
        title.setTextSize(16);
        title.setTextColor(fresh || ps.isEmpty() || wk ? Palette.TXT0 : Palette.KEY);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(title);
        TextView ord = new TextView(this);
        ord.setText(fresh ? "净期望 ÷ ATR 排序" : "预期净期望 ÷ ATR 排序");
        ord.setTextSize(10);
        ord.setTextColor(Palette.CODE);
        h.addView(ord);
        root.addView(h);

        if (ps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("本机还没有名单。\n首页「今日状态」块尾的「看这 N 只」只有在拉到名单后才会出现；"
                    + "先在首页点一次拉表，或等收盘定稿。");
            empty.setTextSize(12);
            empty.setTextColor(Palette.TXT2);
            empty.setLineSpacing(dp(3), 1f);
            empty.setPadding(0, dp(14), 0, 0);
            root.addView(empty);
            ScrollView sc0 = new ScrollView(this);
            sc0.addView(root);
            setContentView(sc0);
            return;
        }

        String cell = ps.get(0).optString("cell", "");
        int hold = ps.get(0).optInt("hold", 0);
        TextView sub = new TextView(this);
        sub.setText(fresh
                ? ("同格 " + (cell.isEmpty() ? "--" : cell) + "，行业各一只；当日收盘买、T+" + hold
                    + " 收盘卖；收盘破止损次日开盘清，盘中插针不动。点一行看详情。")
                : ("名单定稿于 " + dayTxt + " 收盘，今天已过建仓日——这 " + ps.size()
                    + " 只现在是持仓，不再是「可做」。按 T+" + hold
                    + " 收盘卖，收盘破止损次日开盘清。点一行看详情。"));
        sub.setTextSize(10.3f);
        sub.setTextColor(Palette.TXT3);
        sub.setLineSpacing(dp(2), 1f);
        sub.setPadding(0, dp(4), 0, dp(8));
        root.addView(sub);

        // 这 N 只压在几个板块上：同板块两只＝一个方向押两次，净期望相加不等于风险相加。
        // 只陈述集中度，不做「换掉谁」的判断。
        String dline = distLine(ps);
        if (!dline.isEmpty()) {
            TextView dv = new TextView(this);
            dv.setText(dline);
            dv.setTextSize(10.3f);
            dv.setTextColor(Palette.TXT2);
            dv.setLineSpacing(dp(2), 1f);
            dv.setBackground(Ui.bg(Palette.BG, Palette.LINE, Ui.R_BTN, this));
            dv.setPadding(dp(9), dp(7), dp(9), dp(7));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.bottomMargin = dp(8);
            dv.setLayoutParams(dlp);
            root.addView(dv);
        }

        rows.clear();
        cost.clear();
        for (int i = 0; i < ps.size(); i++) {
            final JSONObject o = ps.get(i);
            int ok = o.optInt("ok", 1);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(11), dp(9), dp(11), dp(9));
            row.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_BTN, this));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout l1 = new LinearLayout(this);
            l1.setOrientation(LinearLayout.HORIZONTAL);
            l1.setGravity(Gravity.CENTER_VERTICAL);
            TextView nm = new TextView(this);
            nm.setText((i + 1) + "　" + o.optString("name") + "　" + o.optString("code"));
            nm.setTextSize(14);
            nm.setTypeface(null, Typeface.BOLD);
            nm.setTextColor(ok == 1 ? Palette.TXT0 : Palette.TXT3);
            l1.addView(nm, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView net = new TextView(this);
            net.setText(Fmt.fmt(o.optDouble("net"), 2) + "%");
            net.setTextSize(13.5f);
            net.setTypeface(null, Typeface.BOLD);
            net.setTextColor(ok == 1 ? Palette.KEY : Palette.TXT3);
            l1.addView(net);
            row.addView(l1);

            double ch = o.optDouble("ch", 0);
            TextView l2 = new TextView(this);
            // 盘中预判名单的 price 是那一刻的价，不是收盘价，写「现」才对得上
            // 11.10.2 规范 R1/R2：板块名、价格、日期各归各色，只有涨跌幅数字带红绿
            android.text.SpannableStringBuilder lb = new android.text.SpannableStringBuilder();
            Ui.sg(lb, o.optString("bname", "--"), Palette.TXT4);
            Ui.sg(lb, " · " + (Data.PKPROV == 1 ? "现 " : "收 ") + Fmt.fmt(o.optDouble("price"), 2), Palette.TXT1);
            Ui.sg(lb, " · " + Num.pct(ch), Num.c(ch));
            if (!fresh) Ui.sg(lb, "（" + dayTxt + "）", Palette.TXT5);
            l2.setText(lb);
            l2.setTextSize(10.8f);
            l2.setPadding(0, dp(3), 0, 0);
            row.addView(l2);

            String cd = o.optString("code");
            TextView l2b = Ui.tap(new TextView(this));
            // 11.6.1：非交易时段也拉一次——盘后/周末接口照样返回最近一次快照，
            // 只要标明「收 x.xx（12-04 16:14）」，就比什么都不给、或拿名单价冒充今天强
            l2b.setText((Data.isTradingSession() ? "现" : "收") + " — 取价中");
            l2b.setTextSize(10.8f);
            l2b.setTextColor(Palette.TXT3);
            l2b.setPadding(0, dp(2), 0, 0);
            row.addView(l2b);
            if (!cd.isEmpty()) {
                rows.put(cd, l2b);
                double cp = o.optDouble("price", 0);
                // 只有「非今日」才谈得上「较成本」——当天名单还没建仓，成本就是名单价本身
                if (!fresh && cp > 0) cost.put(cd, cp);
            }

            double stop = o.optDouble("stop", 0);
            double balp = o.optDouble("balp", 0);
            boolean bsig = o.optInt("balp_sig", 0) < 0;
            StringBuilder b3 = new StringBuilder();
            b3.append("止损 ").append(stop > 0 ? Fmt.fmt(stop, 2) : "--")
                    .append(" · 结构A 加").append(o.optInt("b", 0)).append("/5")
                    .append(" · T+").append(o.optInt("hold", 0));
            if (bsig) b3.append(" · 分桶 ").append(Fmt.fmt(balp, 2)).append("% 显著更差");
            TextView l3 = new TextView(this);
            l3.setText(b3.toString());
            l3.setTextSize(10.3f);
            l3.setTextColor(bsig ? Palette.STOP : Palette.TXT3);
            l3.setPadding(0, dp(2), 0, 0);
            row.addView(l3);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 独立页面：直接跳，返回由栈负责，不需要 hide/show 的补偿
                    try {
                        startActivity(Router.detail(StPickActivity.this, Data.BID, o.optString("code")));
                    } catch (Throwable ignore) { }
                }
            });
            root.addView(row);
        }

        liveNote = new TextView(this);
        liveNote.setText("取最新报价中…");
        liveNote.setTextSize(9.5f);
        liveNote.setTextColor(Palette.TXT3);
        liveNote.setPadding(0, dp(6), 0, 0);
        root.addView(liveNote);

        TextView foot = new TextView(this);
        foot.setText(Data.PKVER + " · " + Data.PKDAY + " 收盘定稿　｜　信息整理，不构成投资建议");
        foot.setTextSize(9.5f);
        foot.setTextColor(Palette.CODE);
        foot.setPadding(0, dp(7), 0, 0);
        root.addView(foot);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        setContentView(sc);
    }

    /** 今日名单压在几个板块上。8 只分在 5 个板块 → 实际只有 5 个独立赌注 */
    String distLine(List<JSONObject> ps) {
        final HashMap<String, Integer> c = new HashMap<String, Integer>();
        int miss = 0;
        for (int i = 0; i < ps.size(); i++) {
            String bk = ps.get(i).optString("bname", "");
            if (bk.isEmpty()) { miss++; continue; }
            Integer v = c.get(bk);
            c.put(bk, v == null ? 1 : v + 1);
        }
        List<String> dup = new ArrayList<String>();
        for (java.util.Map.Entry<String, Integer> en : c.entrySet()) {
            if (en.getValue() > 1) dup.add(en.getKey());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("分布：").append(ps.size()).append(" 只压在 ").append(c.size()).append(" 个板块上");
        if (dup.isEmpty()) sb.append("，没有同一板块押两只");
        else {
            sb.append("；重复：");
            for (int i = 0; i < dup.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(dup.get(i)).append(" ×").append(c.get(dup.get(i)));
            }
        }
        if (miss > 0) sb.append("（").append(miss).append(" 只无板块名）");
        return sb.toString();
    }

    @Override protected void onResume() {
        super.onResume();
        // 名单可能在别处被刷新（首页那次「拉表」会把 PKP 换掉），版本串变了就整页重建，
        // 免得页面还挂着上一份名单的 8 张卡
        String k = Data.PKVER + "|" + Data.PKDAY;
        if (lastKey != null && !lastKey.equals(k)) render();
        boolean force = !booted;
        booted = true;
        startTick(force);
    }

    @Override protected void onPause() {
        super.onPause();
        ph.removeCallbacksAndMessages(null);
    }

    /** 拉一次报价；交易时段每 10 秒续一轮。
     *  非交易时段只拉这一次——盘后看名单同样需要「今天收在多少」，但绝不说成实时。 */
    void startTick(boolean force) {
        if (rows.isEmpty()) return;
        if (!force && !Data.isTradingSession()) return;
        if (ptick == null) {
            ptick = new Runnable() { @Override public void run() {
                if (isFinishing()) return;
                final boolean ts = Data.isTradingSession();
                final ArrayList<String> cs = new ArrayList<String>(rows.keySet());
                new Thread(new Runnable() { @Override public void run() {
                    final HashMap<String, double[]> m = PickTrack.quoteBatch(cs);
                    runOnUiThread(new Runnable() { @Override public void run() {
                        apply(m);
                        if (ts && !isFinishing()) ph.postDelayed(ptick, 10000);
                    } });
                } }).start();
            } };
        }
        ph.removeCallbacksAndMessages(null);
        ph.post(ptick);
    }

    /** yyyyMMddHHmmss → 「12-04 16:14」；解析不出就返回空串，不猜 */
    static String qtTxt(double qt) {
        long v = (long) qt;
        String s = String.valueOf(v);
        if (s.length() < 12) return "";
        return s.substring(4, 6) + "-" + s.substring(6, 8) + " "
                + s.substring(8, 10) + ":" + s.substring(10, 12);
    }

    /** 只改现价那一行的文本：取不到的票保持「取不到」，绝不写 0、也绝不把名单价当今天 */
    void apply(HashMap<String, double[]> m) {
        if (m == null || m.isEmpty()) {
            if (liveNote != null) liveNote.setText("取不到报价 · 下面是名单价，不是今天的价");
            return;
        }
        final boolean ts = Data.isTradingSession();
        final String today = Fmt.now().substring(0, 10).replace("-", "");
        int got = 0;
        long qtMax = 0;
        for (java.util.Map.Entry<String, double[]> en : m.entrySet()) {
            TextView tv = rows.get(en.getKey());
            double[] v = en.getValue();
            if (tv == null || v == null || v.length < 3 || v[2] <= 0) continue;
            double px = v[2];
            double chg = v[1] > 0 ? (px / v[1] - 1) * 100 : 0;
            Double cp = cost.get(en.getKey());
            StringBuilder b = new StringBuilder();
            // 交易时段写「现」，其余写「收」——盘后说「现」是把收盘价冒充实时
            b.append(ts ? "现 " : "收 ").append(Fmt.fmt(px, 2)).append(" · ")
             .append(Num.pct(chg));
            int col = Num.c(chg);
            if (cp != null && cp > 0) {
                double cg = (px / cp - 1) * 100;
                b.append(" · 较成本 ").append(Num.pct(cg));
                col = Num.c(cg);
            }
            tv.setText(b.toString());
            tv.setTextColor(col);
            if (v.length > 5 && v[5] > qtMax) qtMax = (long) v[5];
            got++;
        }
        if (liveNote != null) {
            if (got == 0) {
                liveNote.setText("取不到报价 · 下面是名单价，不是今天的价");
            } else if (ts) {
                liveNote.setText("现价 " + Fmt.now().substring(11, 19) + " · 10 秒一轮");
            } else {
                String t = qtTxt(qtMax);
                String d = String.valueOf(qtMax);
                boolean isToday = d.length() >= 8 && d.substring(0, 8).equals(today);
                liveNote.setText(t.isEmpty() ? "非交易时段 · 最近一次报价，非实时"
                        : (isToday ? ("今天 " + t.substring(6) + " 收盘价 · 非实时")
                                   : (t + " 的价（最近一次报价）· 非实时")));
            }
        }
    }
}
