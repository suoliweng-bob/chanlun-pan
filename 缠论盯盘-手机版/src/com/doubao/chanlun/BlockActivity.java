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
    String _self = "";
    int _rankK = 0, _rankN = 0;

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
        return (m >= 0 ? "+" : "") + Fmt.fmt(m, 2) + "%";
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
        final boolean ready = Data.bkReady();
        final int total = Data.bkCount(this, bk);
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
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(4), dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        h.addView(back);
        TextView title = new TextView(this);
        title.setText(nm.isEmpty() ? "板块" : nm);
        title.setTextSize(16);
        title.setTextColor(Palette.TXT0);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(title);
        TextView cnt = new TextView(this);
        cnt.setText(ready ? ("全市场 " + total + " 只") : "板块表未载入");
        cnt.setTextSize(11);
        cnt.setTextColor(Palette.TXT4);
        h.addView(cnt);
        root.addView(h);

        // ── 口径：一句话说清覆盖面和"不显示板块涨幅"的原因 ──
        TextView note = new TextView(this);
        note.setText("全市场口径：" + (ready ? ("产线板块表 " + Data.bkTotal() + " 只，本板块 " + total + " 只")
                : "板块表（board.json）没读到，页面为空") +
                "；本机有行情的 " + local + " 只，其余只列名称。点一行看详情。");
        note.setTextSize(10.3f);
        note.setTextColor(Palette.TXT4);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, dp(3), 0, dp(7));
        root.addView(note);

        // ── 11.6.8：本板块强度（本机样本口径） ──
        if (st.n >= 5) {
            TextView sv = new TextView(this);
            sv.setText("本机 " + st.n + " 只样本：中位 " + (st.med >= 0 ? "+" : "") + Fmt.fmt(st.med, 2)
                    + "% ｜ " + st.up + " 涨 " + st.dn + " 跌");
            sv.setTextSize(11);
            sv.setTextColor(st.med > 0 ? Palette.UP : st.med < 0 ? Palette.DOWN : Palette.TXT3);
            sv.setPadding(0, dp(2), 0, dp(3));
            root.addView(sv);
        } else if (st.n > 0) {
            TextView sv = new TextView(this);
            sv.setText("本机只有 " + st.n + " 只样本，不够给中位数（至少 5 只）——" + st.up + " 涨 " + st.dn + " 跌");
            sv.setTextSize(10.5f);
            sv.setTextColor(Palette.TXT4);
            sv.setPadding(0, dp(2), 0, dp(3));
            root.addView(sv);
        }
        if (st.amtN > 0) {
            TextView av = new TextView(this);
            av.setText("样本成交额 收 " + Fmt.fmt(st.amtT, 2) + " / 前 " + Fmt.fmt(st.amtP, 2)
                    + " 亿（" + st.amtN + " 只，两日都有才算）");
            av.setTextSize(10.5f);
            av.setTextColor(Palette.TXT4);
            av.setPadding(0, 0, 0, dp(4));
            root.addView(av);
        }

        // ── 11.6.8：名单在本板块的集中度（押注单一 = 风险信息，不是推荐） ──
        if (pkx[0] >= 2 && pkx[1] > 0) {
            double share = pkx[1] * 1.0 / pkx[0];
            boolean heavy = share > 0.5;
            TextView cv = new TextView(this);
            cv.setText(heavy
                    ? "⚠ 名单 " + pkx[1] + "/" + pkx[0] + " 只压在本板块——押注单一，一只走坏就全受影响"
                    : "名单 " + pkx[1] + "/" + pkx[0] + " 只在本板块（占比 " + Math.round(share * 100) + "%）");
            cv.setTextSize(10.5f);
            cv.setTextColor(heavy ? Palette.WARN : Palette.TXT4);
            cv.setLineSpacing(dp(2), 1f);
            cv.setPadding(0, 0, 0, dp(6));
            root.addView(cv);
        }

        // ── 今日名单分布（F）：这一张名单压在几个板块上 ──
        String dist = distLine(bk, self);
        if (!dist.isEmpty()) {
            TextView dv = new TextView(this);
            dv.setText(dist);
            dv.setTextSize(10.6f);
            dv.setTextColor(Palette.TXT3);
            dv.setLineSpacing(dp(2), 1f);
            dv.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, this));
            dv.setPadding(dp(10), dp(8), dp(10), dp(8));
            root.addView(dv);
            TextView gap = new TextView(this);
            gap.setText("");
            gap.setHeight(dp(7));
            root.addView(gap);
        }

        if (!ready || ps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(ready
                    ? ("板块表里没有「" + bk + "」的成分。\n产线表按东财细分行业分 397 个板块，"
                       + "如果这个名字是从旧缓存里带过来的，两边分类对不上就会出现空页。")
                    : "板块表（assets/board.json）读不到，页面看不了。\n重装当前版本、或在设置里拉一次表后再进来。");
            empty.setTextSize(12);
            empty.setTextColor(Palette.TXT2);
            empty.setLineSpacing(dp(3), 1f);
            empty.setPadding(0, dp(16), 0, 0);
            root.addView(empty);
            ScrollView sc0 = new ScrollView(this);
            sc0.addView(root);
            setContentView(sc0);
            return;
        }

        // ── 四段：名单 / 池 / 缓存 / 全市场其余。顺序即优先级 ──
        String[] TAGN = {"名单", "池", "缓存", "全市场"};
        String[] TAGD = {"今日名单里同板块", "自选池里同板块", "扫过但没进池/名单", "全市场其余（本机无行情）"};
        int[] TAGX = {nList, nPool, nCache, nAll};
        // 11.5.15：第四段（全市场其余）默认只铺前 ALL_CAP 只，其余折起来。
        // 汽车零部件这类 120 只的板块，前两段往往只有个位数，剩下 110 多行细行要一路滑到底，
        // 而这一段的票本机连行情都没有——滑完也判断不了什么，折叠不影响任何结论。
        final int ALL_CAP = 20;
        final List<JSONObject> restAll = new ArrayList<JSONObject>();
        for (int t = 0; t < TAGN.length; t++) {
            if (TAGX[t] == 0) continue;
            TextView sec = new TextView(this);
            // 11.6.8：段标题带段内中位数，一眼看出这一段整体强弱，不用逐个读
            String md = secMedian(ps, TAGN[t]);
            sec.setText(TAGD[t] + " · " + TAGX[t] + " 只" + (md.isEmpty() ? "" : " ｜ 中位 " + md));
            sec.setTextSize(11);
            sec.setTextColor(Palette.TXT4);
            sec.setPadding(0, dp(t == 0 ? 2 : 12), 0, dp(5));
            root.addView(sec);
            int shown = 0;
            for (int i = 0; i < ps.size(); i++) {
                JSONObject o = ps.get(i);
                if (!TAGN[t].equals(o.optString("tag", ""))) continue;
                if (t == 3) {
                    if (shown >= ALL_CAP) { restAll.add(o); continue; }
                    shown++;
                }
                root.addView(t == 3 ? rowThin(o) : row(o));
            }
            if (t == 3 && !restAll.isEmpty()) {
                final TextView more = new TextView(this);
                more.setText("展开其余 " + restAll.size() + " 只（本机无行情，只能看名字）");
                more.setTextSize(11.5f);
                more.setTextColor(Palette.ACCENT);
                more.setPadding(dp(11), dp(9), dp(11), dp(9));
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // 展开后插在按钮原位，按钮自己退场——顺序与折叠前完全一致
                        int at = root.indexOfChild(more);
                        if (at < 0) return;
                        for (int k = 0; k < restAll.size(); k++) root.addView(rowThin(restAll.get(k)), at + k);
                        root.removeView(more);
                    }
                });
                root.addView(more);
            }
        }

        TextView foot = new TextView(this);
        foot.setText("分类来源：产线 board.json（东财细分行业，397 个；5194 只，零空值）。"
                + "细分行业当日涨幅本地没有数据源，页面上不显示；一级板块涨幅见详情页「环境」卡。");
        foot.setTextSize(9.5f);
        foot.setTextColor(Palette.CODE);
        foot.setPadding(0, dp(12), 0, 0);
        root.addView(foot);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        setContentView(sc);
    }

    /**
     * F：今日名单的板块分布。8 只分在 5 个板块 → 实际只有 5 个独立赌注。
     * 只统计名单（PKP），不动池子——池子是自选，不是今天押的注。
     */
    String distLine(String bk, String self) {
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
        sb.append("今日名单 ").append(n).append(" 只，压在 ").append(c.size()).append(" 个板块上");
        int here = c.containsKey(bk) ? c.get(bk) : 0;
        if (here > 0) sb.append("（本板块 ").append(here).append(" 只）");
        sb.append("：");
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
        TextView nmv = new TextView(this);
        nmv.setText(name + "  " + code);
        nmv.setTextSize(13);
        nmv.setTextColor(Palette.TXT0);
        nmv.setTypeface(null, Typeface.BOLD);
        nmv.setSingleLine(true);
        nmv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        left.addView(nmv);

        // 11.6.8：状态与量沿用池行同一套出口（Diagnose），这页不再只有价格
        JSONObject rj = _rm.get(code);
        Diagnose dg = rj == null ? null : Diagnose.of(rj);
        TextView sub = new TextView(this);
        String hs = Store.holdSince(this, code);
        StringBuilder sb = new StringBuilder();
        String tg = o.optString("tag", "");
        sb.append("名单".equals(tg) ? "今日名单" : "池".equals(tg) ? "自选池" : "扫描缓存");
        if (dg != null && dg.sub != null && !dg.sub.isEmpty()) sb.append(" · ").append(dg.sub);
        if (!hs.isEmpty()) sb.append(" · T+").append(Math.max(0, Store.daysSince(this, hs)));
        double net = o.optDouble("net", Double.NaN);
        if (!Double.isNaN(net) && !Double.isInfinite(net)) {
            sb.append(" · 净期望 ").append(net >= 0 ? "+" : "").append(Fmt.fmt(net, 2)).append("%");
        }
        if (me && _rankN > 0) sb.append(" · 本板块第 ").append(_rankK).append("/").append(_rankN);
        sub.setText(sb.toString());
        sub.setTextSize(10f);
        sub.setTextColor(Palette.TXT4);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(2), 0, 0);
        left.addView(sub);

        // 量格：与池行同口径（非交易日走日线两日量对，单位只写一次）
        if (rj != null) {
            String vt = volCell(rj, dg);
            if (!vt.isEmpty()) {
                TextView vv = new TextView(this);
                vv.setText(vt);
                vv.setTextSize(10f);
                vv.setTextColor(Palette.TXT5);
                vv.setSingleLine(true);
                vv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                vv.setPadding(0, dp(2), 0, 0);
                left.addView(vv);
            }
        }
        c.addView(left);

        double px = o.optDouble("price", Double.NaN);
        double chg = o.optDouble("chg", Double.NaN);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.RIGHT);
        TextView pv = new TextView(this);
        pv.setText(Double.isNaN(px) || Double.isInfinite(px) ? "—" : Fmt.fmt(px, 2));
        pv.setTextSize(13);
        pv.setTextColor(Palette.TXT1);
        pv.setGravity(Gravity.RIGHT);
        right.addView(pv);
        TextView cv = new TextView(this);
        if (Double.isNaN(chg) || Double.isInfinite(chg)) {
            cv.setText("—");
            cv.setTextColor(Palette.TXT4);
        } else {
            cv.setText((chg > 0 ? "+" : "") + Fmt.fmt(chg, 2) + "%");
            cv.setTextColor(chg > 0 ? Palette.UP : chg < 0 ? Palette.DOWN : Palette.TXT3);
        }
        cv.setTextSize(11);
        cv.setGravity(Gravity.RIGHT);
        cv.setPadding(0, dp(2), 0, 0);
        right.addView(cv);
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

    /** 全市场其余：只有名称与代码的细行。120 只的板块也不会把页面撑得看不完 */
    View rowThin(final JSONObject o) {
        final String code = o.optString("code", "");
        String name = o.optString("name", "");
        if (name.isEmpty()) name = code;
        TextView t = new TextView(this);
        t.setText(name + "  " + code);
        t.setTextSize(11.5f);
        t.setTextColor(Palette.TXT2);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(dp(11), dp(7), dp(11), dp(7));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(Router.detail(BlockActivity.this, Data.BID, code));
                } catch (Throwable ignore) { }
            }
        });
        return t;
    }
}
