package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 9.9.1：全池诊断横向比较。
 *
 * 解决的是「今天这 8 只里先看哪只」——单只诊断再准，一只一只点过去也比不出来。
 * 排序只用客观状态：结构有效性与中枢分位（下沿在前），破位/无结构/数据不全沉底。
 * 不出推荐分、不给星级——排序是「先看谁」，不是「买谁」。
 */
public class DiagListActivity extends Activity {

    // 9.10.10：筛选。票一多，按「全部」排下来找一只持仓票要翻好几屏
    int filter = 0;
    // 10.4.0：分组维度——和上面的状态筛选叠加生效（主线+持仓、主线+有变都能组合）
    int gfilter = 0;
    static final String[] GKEY = {"", "main", "watch", "board", "\u0000none"};
    static final String[] GNAME = {"全部分组", "主线", "观察", "打板", "未分组"};
    LinearLayout listBox;
    TextView[] chipV = new TextView[5];
    // 11.4.3：这一页原来只读缓存里的 chgp，而池行那条 10 秒线早就在刷实时——
    // 同一只票两个页面两个数，看的人只会以为哪个算错了。这里接同一条批量取价，只改涨跌那一格。
    final java.util.HashMap<String, TextView> dxChgTv = new java.util.HashMap<String, TextView>();
    final java.util.HashMap<String, double[]> dxLive = new java.util.HashMap<String, double[]>();
    // 11.5.2：量那一行也要跟着 10 秒动。只刷涨跌幅、量停在扫描那一刻，同一张卡上两个数会互相打脸
    final java.util.HashMap<String, TextView[]> dxVolTv = new java.util.HashMap<String, TextView[]>();
    final java.util.HashMap<String, Double> dxPrevVol = new java.util.HashMap<String, Double>();
    final android.os.Handler dxH = new android.os.Handler();
    Runnable dxTick;
    TextView[] gchipV = new TextView[5];

    @Override protected void onCreate(Bundle b) {
        Crash.note("全池诊断");
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(10), dp(14), dp(20));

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
        title.setText("全池诊断");
        title.setTextSize(16);
        title.setTextColor(Palette.TXT0);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(title);
        root.addView(h);

        TextView note = new TextView(this);
        note.setText("按下沿→上沿排，破位与数据不全沉底。这是「先看谁」，不是「买谁」。");
        note.setTextSize(10.5f);
        note.setTextColor(Palette.TXT5);
        note.setPadding(0, dp(2), 0, dp(8));
        root.addView(note);

        // 9.10.21：这道页在排序、分档、标变化，却不写数字是什么时候的。
        // 缓存两小时前也照样排序，看着像实时——凡是拿旧价做横向比较，就必须把「旧到什么时候」摊开
        long lts = Store.last(this);
        TextView ts = new TextView(this);
        if (lts <= 0) {
            ts.setText("数据截至：尚未刷新 — 这一页的排序基于空缓存");
            ts.setTextColor(Palette.WARN);
        } else {
            long mins = Math.max(0, (System.currentTimeMillis() - lts) / 60000L);
            String hm = new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(lts));
            String ago = mins < 1 ? "刚刚" : mins < 60 ? (mins + " 分钟前")
                    : (mins / 60) + " 小时 " + (mins % 60) + " 分钟前";
            ts.setText("数据截至 " + hm + " · " + ago);
            ts.setTextColor(mins > 30 ? Palette.WARN : Palette.TXT5);
        }
        ts.setTextSize(10.5f);
        ts.setPadding(0, dp(4), 0, 0);
        root.addView(ts);

        // 9.10.10：四个筛选 chip，只筛不排——排序口径仍是「先看谁」
        LinearLayout fr = new LinearLayout(this);
        fr.setOrientation(LinearLayout.HORIZONTAL);
        fr.setPadding(0, 0, 0, dp(6));
        final String[] fn = {"全部", "持仓", "破位", "数据不全", "有变"};
        for (int i = 0; i < fn.length; i++) {
            final int idx = i;
            final TextView t = Ui.chip(this, fn[i], false, Palette.ACCENT);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(26));
            flp.rightMargin = dp(6);
            t.setLayoutParams(flp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { filter = idx; applyFilter(); }
            });
            chipV[i] = t;
            fr.addView(t);
        }
        root.addView(fr);

        // 10.4.0：分组行。主池里长按设的「主线/观察/打板」在诊断页一直用不上，这里接上。
        // 只筛不排——排序口径仍是「先看谁」，分组只决定看哪一批。
        android.widget.HorizontalScrollView gsc = new android.widget.HorizontalScrollView(this);
        gsc.setHorizontalScrollBarEnabled(false);
        gsc.setPadding(0, 0, 0, dp(6));
        LinearLayout gr = new LinearLayout(this);
        gr.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < GNAME.length; i++) {
            final int gi = i;
            final TextView t = Ui.chip(this, GNAME[i], false, Palette.KEY);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(26));
            glp.rightMargin = dp(6);
            t.setLayoutParams(glp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { gfilter = gi; applyFilter(); }
            });
            gchipV[i] = t;
            gr.addView(t);
        }
        gsc.addView(gr);
        root.addView(gsc);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        filter = 0;
        applyFilter();
        refreshDx();

        // 9.10.1：流水进度。对账要攒够交易日才有意义，先把「已经记了多少」摊开，不假装有话可说
        TextView stat = new TextView(this);
        stat.setText("诊断流水 · 点开看已记录的情况（对账需 ≥20 个交易日）›");
        stat.setTextSize(10.5f);
        stat.setTextColor(Palette.ACCENT);   // 蓝＝可点入口
        stat.setPadding(0, dp(10), 0, 0);
        stat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new android.app.AlertDialog.Builder(DiagListActivity.this)
                        .setTitle("诊断流水")
                        .setMessage(Store.diagStat(DiagListActivity.this)
                                + "\n\n只记流水，不算胜率：单条记录的 T+4 表现要等日期走过之后才对得上，"
                                + "现在给任何「命中率」都是编的。")
                        .setPositiveButton("知道了", null).show();
            }
        });
        root.addView(stat);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        setContentView(sc);
    }

    /** 11.4.3：拉一次批量实时价，只改涨跌那一格（不重建列表、不动排序） */
    void refreshDx() {
        // 11.5.3：只给这一屏画出来的卡片补昨日 5 分钟 K
        final java.util.List<String> vis = new java.util.ArrayList<String>(dxVolTv.keySet());
        new Thread(new Runnable() { @Override public void run() {
            try { DataPrev.ensureP5Batch(vis, 6); } catch (Throwable ignore) { }
            try {
                java.util.List<String> cs = new java.util.ArrayList<String>();
                for (String[] pr : Data.poolList(DiagListActivity.this)) cs.add(pr[0]);
                if (cs.isEmpty()) return;
                final java.util.HashMap<String, double[]> m = PickTrack.quoteBatch(cs);
                if (m.isEmpty()) return;
                runOnUiThread(new Runnable() { @Override public void run() {
                    dxLive.putAll(m);
                    applyDx();
                    dxH.removeCallbacksAndMessages(null);
                    if (dxTick != null) dxH.postDelayed(dxTick, 10000);
                } });
            } catch (Throwable ignore) { }
        } }).start();
    }

    /** 只改文本与颜色：涨跌是实时，排序与分档仍是缓存那一份，两者不互相污染 */
    void applyDx() {
        for (java.util.Map.Entry<String, double[]> en : dxLive.entrySet()) {
            TextView t = dxChgTv.get(en.getKey());
            if (t == null) continue;
            double[] v = en.getValue();
            if (v == null || v[2] <= 0 || v[1] <= 0) continue;
            double cg = (v[2] / v[1] - 1) * 100;
            t.setText((cg > 0 ? "+" : "") + Fmt.fmt(cg, 2) + "%");
            t.setTextColor(cg > 0 ? Palette.UP : cg < 0 ? Palette.DOWN : Palette.TXT3);
        }
        // 11.5.2：量同步走实时。今量用腾讯累计量（股），昨同刻量按分钟本地推进，倍率重算
        int nowHm = DataPrev.hmOf(Fmt.now());
        for (java.util.Map.Entry<String, TextView[]> en : dxVolTv.entrySet()) {
            double[] v = dxLive.get(en.getKey());
            TextView[] ref = en.getValue();
            if (v == null || ref == null || ref.length < 3 || v.length < 4 || v[3] <= 0) continue;
            double prev = DataPrev.prevSameVol(en.getKey(), nowHm);   // 11.5.4：按时刻对齐的整根累加
            // 11.5.7：昨量根数不全与「没取到」分开标——不全时宁可显示「昨量不全」，也不能给倍率
            boolean inc = DataPrev.prevVolIncomplete(en.getKey());
            if (ref[0] != null) ref[0].setText(Diagnose.volTxt(v[3]));
            if (ref[1] != null) ref[1].setText(prev > 0 ? Diagnose.volTxt(prev) : (inc ? "昨量不全" : "--"));
            if (ref[2] != null) {
                String m = Diagnose.volMul(v[3], prev);       // 倍率原子，与首页/战法同一份拼法
                if (!m.isEmpty()) {
                    ref[2].setText(m);
                    ref[2].setTextColor(volColor(v[3] / prev));
                } else {
                    ref[2].setText(inc ? "--" : "--");
                    ref[2].setTextColor(Palette.TXT5);
                }
            }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (dxTick == null) dxTick = new Runnable() { @Override public void run() {
            if (Data.isTradingSession()) refreshDx();
        } };
        dxH.removeCallbacksAndMessages(null);
        dxH.postDelayed(dxTick, 10000);
    }

    @Override protected void onPause() {
        dxH.removeCallbacksAndMessages(null);
        super.onPause();
    }

    /** 10.5.0：量比配色。放量金/缩量灰，平量走三级灰——避免满屏红绿 */
    int volColor(double v) {
        return v >= 1.30 ? Palette.KEY : v < 0.80 ? Palette.TXT3 : Palette.TXT3;
    }

    /** 当前分组是否命中；gfilter=0 全部分组，4 只留没归组的 */
    boolean grpOk(String code) {
        if (gfilter == 0) return true;
        String g = Store.group(this, code);
        if (g == null) g = "";
        if (gfilter == 4) return g.isEmpty();
        return GKEY[gfilter].equals(g);
    }

    void applyFilter() {
        for (int i = 0; i < chipV.length; i++) {
            if (chipV[i] == null) continue;
            boolean on = i == filter;
            chipV[i].setTextColor(on ? Palette.ON_LIGHT : Palette.TXT2);
            chipV[i].setBackground(Ui.bg(on ? Palette.ACCENT : Palette.CHIP_BG,
                    on ? Palette.ACCENT : Palette.CHIP_LINE, 8, this));
        }
        for (int i = 0; i < gchipV.length; i++) {
            if (gchipV[i] == null) continue;
            boolean on = i == gfilter;
            gchipV[i].setTextColor(on ? Palette.ON_LIGHT : Palette.TXT2);
            gchipV[i].setBackground(Ui.bg(on ? Palette.KEY : Palette.CHIP_BG,
                    on ? Palette.KEY : Palette.CHIP_LINE, 8, this));
        }
        listBox.removeAllViews();
        dxChgTv.clear();
        dxVolTv.clear();
        dxPrevVol.clear();
        List<JSONObject> list = load();
        int shown = 0;
        for (int i = 0; i < list.size(); i++) {
            JSONObject o = list.get(i);
            if (!grpOk(o.optString("code", ""))) continue;
            Diagnose g = Diagnose.of(o);
            if (filter == 1 && Store.holdSince(this, o.optString("code", "")).isEmpty()) continue;
            if (filter == 2 && g.ord != 90) continue;
            if (filter == 3 && !g.thin) continue;
            if (filter == 4) {   // 9.10.19：与池行「变」同一口径——上次看到的 vs 现在
                String last = Store.lastSub(this, o.optString("code", ""));
                boolean chg = Store.changed(this, o.optString("code", ""))
                        || (!last.isEmpty() && !last.equals(g.sub));
                if (!chg) continue;
            }
            listBox.addView(card(o));
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(list.isEmpty() ? "缓存里没有可诊断的票。先去首页刷一次，或池子是空的。"
                    : (gfilter != 0 && filter != 0
                        ? "「" + GNAME[gfilter] + "」+「" + (filter < 5 ? new String[]{"全部","持仓","破位","数据不全","有变"}[filter] : "全部") + "」下没有票。降低任一条件再试。"
                        : (gfilter != 0 ? "「" + GNAME[gfilter] + "」下没有票。回首页长按个股可设分组。" : "这个筛选下没有票。换成「全部」看。")));
            empty.setTextSize(12);
            empty.setTextColor(Palette.TXT2);
            empty.setPadding(0, dp(20), 0, 0);
            listBox.addView(empty);
        }
    }

    /** 取缓存 rows 中属于股票池的票，按诊断排序 */
    List<JSONObject> load() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            String s = Store.cache(this);
            if (s == null || s.length() < 2) return out;
            JSONArray rows = new JSONObject(s).optJSONArray("rows");
            if (rows == null) return out;
            java.util.HashSet<String> pool = new java.util.HashSet<String>();
            List<String[]> pl = Data.poolList(this);
            for (int i = 0; i < pl.size(); i++) pool.add(pl.get(i)[0]);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.getJSONObject(i);
                String cd = o.optString("code", "");
                if (!pool.isEmpty() && !pool.contains(cd)) continue;
                out.add(o);
            }
            if (out.isEmpty()) {   // 池子对不上（换过口径/刚刷新）时退回全部，不让页面空着
                for (int i = 0; i < rows.length(); i++) out.add(rows.getJSONObject(i));
            }
            Collections.sort(out, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    int x = Diagnose.of(a).ord, y = Diagnose.of(b).ord;
                    if (x != y) return x - y;
                    return a.optString("code").compareTo(b.optString("code"));
                }
            });
        } catch (Throwable ignore) { }
        return out;
    }

    /**
     * 9.10.16：按《配色规范》重排。三层明度一行都不混：
     *   白=哪只票什么价 ／ 三级灰=做不做（结构档、分位）／ 四级灰=为什么（结论、反证）
     * 卡片里不出现金：金是「动手」，诊断页给结论就已经越界，再上金色等于替用户按下按钮。
     * 破位是刹车语义，用琥珀红整卡压暗；数据不全用橙——那是「还不能下结论」，不是坏。
     */
    View card(final JSONObject o) {
        Diagnose g = Diagnose.of(o);
        final String code = o.optString("code", "");
        boolean brk = "破位".equals(g.cls);

        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(brk ? Palette.BREAK : Palette.CARD);
        bg.setCornerRadius(Ui.R_CARD);
        bg.setStroke(dp(1), brk ? Palette.BREAK_LINE : Palette.LINE);
        c.setBackground(bg);
        c.setPadding(dp(11), dp(8), dp(11), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(7);
        c.setLayoutParams(lp);

        // ── 第一层：票（白） ──
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(o.optString("name", code));
        nm.setTextSize(13);
        nm.setTextColor(Palette.TXT0);
        nm.setTypeface(null, android.graphics.Typeface.BOLD);
        top.addView(nm);
        TextView cd = new TextView(this);
        cd.setText("  " + code);
        cd.setTextSize(10.5f);
        cd.setTextColor(Palette.CODE);
        cd.setPadding(0, dp(2), 0, 0);
        top.addView(cd);
        // 11.4.0：板块贴代码后，纯蓝小字，名字取 board.json 细分行业。只陈列，不进五维、不进排序——
        // 同板块扎堆是集中度信息，不是加分项
        TextView bk = Ui.bkChip(this, code, o.optString("ind", ""), o.optDouble("bchg", Double.NaN));
        if (bk != null) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(5);
            bk.setLayoutParams(blp);
            top.addView(bk);
        }

        // 10.4.1：涨跌幅 + 阴阳。阴=收<开，跌=对比昨收——两者不是一回事：
        // 高开回落到仍红盘，是「红盘收阴」，恰好是冲高回落的信息，两个都放才有用。
        final String _code = code;
        double px = o.optDouble("price", 0), op = o.optDouble("open", 0), cg = o.optDouble("chgp", 0);
        double[] _lv = dxLive.get(_code);
        if (_lv != null && _lv[2] > 0) {           // 实时价优先，昨收同源于同一次请求
            px = _lv[2];
            if (_lv[1] > 0) cg = (_lv[2] / _lv[1] - 1) * 100;
        }
        if (px > 0) {
            TextView cv = new TextView(this);
            cv.setText((cg > 0 ? "+" : "") + Fmt.fmt(cg, 2) + "%");
            cv.setTextSize(12);
            cv.setTextColor(cg > 0 ? Palette.UP : cg < 0 ? Palette.DOWN : Palette.TXT3);
            cv.setTypeface(null, android.graphics.Typeface.BOLD);
            cv.setPadding(dp(7), dp(1), 0, 0);
            top.addView(cv);
            dxChgTv.put(_code, cv);
            if (op > 0) {
                TextView yv = new TextView(this);
                yv.setText(px < op ? "阴" : "阳");
                yv.setTextSize(10);
                yv.setTextColor(Palette.TXT4);
                yv.setPadding(dp(3), dp(2), 0, 0);
                top.addView(yv);
            }
        }
        View sp = new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(sp);
        // T+N 是规范的「时点」档，唯一允许出现在这里的金
        String hs = Store.holdSince(this, code);
        if (!hs.isEmpty()) {
            TextView hn = new TextView(this);
            hn.setText("T+" + Math.max(0, Store.daysSince(this, hs)));
            hn.setTextSize(11);
            hn.setTextColor(Palette.KEY);
            hn.setTypeface(null, android.graphics.Typeface.BOLD);
            hn.setPadding(dp(6), 0, dp(6), 0);
            top.addView(hn);
        }
        TextView cls = new TextView(this);
        cls.setText(g.thin ? "数据不全" : g.cls);
        cls.setTextSize(10.5f);
        cls.setTextColor(g.thin ? Palette.WARN : brk ? Palette.STOP
                : "突破".equals(g.cls) ? Palette.ACCENT
                : "无结构".equals(g.cls) ? Palette.TXT5 : Palette.TXT3);
        top.addView(cls);
        c.addView(top);

        // ── 第二层：做不做（三级灰，数字比词亮一档） ──
        Flow r2 = new Flow(this);
        r2.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        r2.setPadding(0, dp(5), 0, 0);
        if (g.thin) {
            r2.addView(seg("中枢与分位 --（本次数据不全，不补 0）", Palette.TXT4, 10.5f, false));
        } else if (g.zd <= 0 || g.zg <= 0) {
            r2.addView(seg("中枢尚未成形 · 只看不算", Palette.TXT4, 10.5f, false));
        } else {
            r2.addView(seg("中枢 ", Palette.TXT4, 10.5f, false));
            r2.addView(seg(Fmt.fmt(g.zd, 2) + "~" + Fmt.fmt(g.zg, 2), Palette.TXT3, 12f, true));
            r2.addView(seg("　分位 ", Palette.TXT4, 10.5f, false));
            r2.addView(seg(Fmt.fmt(Math.max(0, g.pos) * 100, 0) + "%", Palette.TXT3, 12f, true));
            r2.addView(seg(" " + g.posShort, Palette.TXT3, 10.5f, false));
            // 9.10.21：这一页是用来决定先看哪只的，持仓票的「距止损」比中枢分位更该先看到
            double pxs = o.optDouble("price", 0), stp = o.optDouble("stop", 0);
            if (!Store.holdSince(this, code).isEmpty() && stp > 0 && pxs > 0) {
                double dd = (pxs - stp) / pxs * 100;
                r2.addView(seg("　", Palette.TXT4, 10.5f, false));
                r2.addView(seg(dd >= 0 ? ("距止损 " + Fmt.fmt(dd, 1) + "%") : ("已破止损 " + Fmt.fmt(-dd, 1) + "%"),
                        dd >= 0 && dd < 3 ? Palette.WARN : dd < 0 ? Palette.STOP : Palette.TXT3, 10.5f, dd < 3));
            }
            if (g.flowShort != null && !g.flowShort.isEmpty()) {
                int fc = g.flowShort.contains("流入") ? Palette.ACCENT
                        : g.flowShort.contains("出货") || g.flowShort.contains("阴跌") ? Palette.BAD
                        : g.flowShort.contains("缺") ? Palette.TXT5 : Palette.TXT3;
                r2.addView(seg("　" + g.flowShort, fc, 10.5f, false));
            }
        }
        c.addView(r2);

        // ── 量·资金（10.5.0，纯陈列：不进五维、不进排序，只回答「现在是放量还是缩量、钱进还是出」）──
        Flow r3 = new Flow(this);
        r3.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        r3.setPadding(0, dp(2), 0, 0);
        boolean any3 = false;
        // 10.6.0：同刻口径优先——盘中拿「今天的累计量」比「昨天到这一刻的累计量」，
        // 分子分母都上屏，倍数才有意义（8 亿比 800 万 和 8 亿比 6 亿，是两件事）
        if (g.vr1p > 0) {
            r3.addView(seg(g.todayWord() + " ", Palette.TXT5, 10f, false));
            TextView tvT = seg(Diagnose.volTxt(g.vToday), Palette.TXT3, 11f, true);
            r3.addView(tvT);
            if (g.amt > 0) r3.addView(seg("（" + Diagnose.amtTxt(g.amt) + "）", Palette.TXT5, 9.5f, false));
            r3.addView(seg("　" + g.prevWord() + (g.vr1full ? " " : "同刻 "), Palette.TXT5, 10f, false));
            TextView tvP = seg(Diagnose.volTxt(g.vPrev), Palette.TXT3, 11f, true);
            r3.addView(tvP);
            r3.addView(seg("　", Palette.TXT5, 10f, false));
            TextView tvX = seg(Diagnose.mulTxt(g.vr1p), volColor(g.vr1p), 11f, true);
            r3.addView(tvX);
            dxVolTv.put(_code, new TextView[]{tvT, tvP, tvX});
            dxPrevVol.put(_code, g.vPrev);
            any3 = true;
        } else if (g.hasV1) {
            r3.addView(seg("成交 ", Palette.TXT5, 10f, false));
            r3.addView(seg(Diagnose.amtTxt(g.amt), Palette.TXT3, 11f, true));
            r3.addView(seg("　较" + g.prevWord() + "日全天 ", Palette.TXT5, 10f, false));
            r3.addView(seg(Diagnose.mulTxt(g.volr1), volColor(g.volr1), 11f, true));
            any3 = true;
        } else if (g.amt > 0) {
            r3.addView(seg("成交 ", Palette.TXT5, 10f, false));
            r3.addView(seg(Diagnose.amtTxt(g.amt), Palette.TXT3, 11f, true));
            // 11.5.7：昨量根数不全与「压根没取到」分开说，不拿 1.00× 或「—」搪塞
            r3.addView(seg("　" + (DataPrev.prevVolIncomplete(_code) ? "昨量不全" : "较" + g.prevWord() + "日同刻 —"), Palette.TXT5, 10f, false));
            any3 = true;
        }
        if (g.hasFlow) {
            int mc = g.main > 0 ? Palette.UP : g.main < 0 ? Palette.DOWN : Palette.TXT3;
            r3.addView(seg("　主力 ", Palette.TXT5, 10f, false));
            r3.addView(seg((g.main > 0 ? "+" : "") + Fmt.fmt(g.main, 2) + "亿", mc, 11f, true));
            r3.addView(seg("（" + Fmt.fmt(g.mainr, 1) + "%）", Palette.TXT5, 10f, false));
            if (Math.abs(g.f5) > 0) {
                r3.addView(seg(" · 5日 ", Palette.TXT5, 10f, false));
                r3.addView(seg((g.f5 > 0 ? "+" : "") + Fmt.fmt(g.f5, 1) + "亿",
                        g.f5 > 0 ? Palette.UP : Palette.DOWN, 10f, false));
            }
            if (!g.fdate.isEmpty()) {
                // 资金是日频：不是今天的就灰显日期，避免把昨天的钱当成今天流入
                boolean today = g.fdate.equals(Store.today8());
                r3.addView(seg(" " + Diagnose.mdTxt(g.fdate), today ? Palette.TXT5 : Palette.WARN, 9.5f, false));
            }
            any3 = true;
        }
        if (!any3) {
            r3.addView(seg("成交与资金 --（本次未取到，不补 0）", Palette.TXT5, 10f, false));
        }
        c.addView(r3);

        // ── 第三层：为什么（四级灰） ──
        TextView vd = new TextView(this);
        vd.setText(Tint.of(g.verdict));
        vd.setTextSize(11.5f);
        vd.setTextColor(Palette.TXT4);
        vd.setLineSpacing(dp(2), 1f);
        vd.setMaxLines(2);
        vd.setPadding(0, dp(3), 0, 0);
        c.addView(vd);

        if (!g.contra.isEmpty()) {
            Flow r4 = new Flow(this);
            r4.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            r4.setPadding(0, dp(2), 0, 0);
            r4.addView(seg("反证 ", Palette.WARN, 10f, false));
            r4.addView(seg(Tint.of(g.contra), Palette.TXT5, 10f, false));
            c.addView(r4);
        }

        // 变化行：跟池页同一个基线（上次看到的状态），不再按「非今天」算
        String prev = Store.lastSub(this, code);
        if (!prev.isEmpty() && !prev.equals(g.sub)) {
            Flow r5 = new Flow(this);
            r5.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            r5.setPadding(0, dp(2), 0, 0);
            r5.addView(seg("较上次 ", Palette.TXT5, 10f, false));
            r5.addView(seg(prev, Palette.TXT5, 10f, false));
            r5.addView(seg(" → ", Palette.ACCENT, 10f, false));
            r5.addView(seg(g.sub, Palette.TXT3, 10f, true));
            c.addView(r5);
        }

        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.clearChanged(DiagListActivity.this, code);
                DiagSheet.show(DiagListActivity.this, o);
            }
        });
        return c;
    }

    TextView seg(CharSequence t, int color, float size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(size);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        // Flow 内部强转 LinearLayout.LayoutParams，不显式给会崩
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return v;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
