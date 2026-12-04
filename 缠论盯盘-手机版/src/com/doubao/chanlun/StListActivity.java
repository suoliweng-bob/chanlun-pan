package com.doubao.chanlun;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 多票横向对比：一票一卡（状态条 + 名称代码 + 现价 + 结构位 + 信号），可排序/筛选 */
public class StListActivity extends Activity {

    LinearLayout root, box;
    int sort = 0;     // 0 评分 1 涨幅 2 板块
    int filter = 0;      // 0 全部 1 破位 2 持仓 3 有买点
    String gfilter = ""; // 分组筛选："" 全部 / main 主线 / watch 观察 / board 打板
    int viewMode = 0;    // 0 卡片 1 表格（表格才能一眼横向比）
    java.util.List<TextView> gchips = new java.util.ArrayList<TextView>();
    String dfilter = "";                             // 入池日筛选："" 全部 / yyyymmdd / none 更早
    boolean dtMode = true;                           // 表格与卡片都按“入池”口径显示
    java.util.HashSet<String> gclosed = new java.util.HashSet<String>();   // 被收起的组（点击组头切换）
    final java.util.HashMap<String, double[]> live = new java.util.HashMap<String, double[]>();  // 实时价缓存
    final android.os.Handler liveH = new android.os.Handler();
    Runnable liveTick;
    String liveAt = "";
    final java.util.HashMap<String, TextView[]> cardPx = new java.util.HashMap<String, TextView[]>();
    final java.util.HashMap<String, TextView> tablePx = new java.util.HashMap<String, TextView>();
    TextView sum;

    @Override
    protected void onCreate(Bundle b) {
        Crash.note("观察区");
        super.onCreate(b);
        WrSync.applyCache(this);   // 先用上次拉到的最新表
        ui();
        WrSync.refresh(this, false, new Runnable() {   // 再后台对一次版本
            @Override public void run() { ui(); }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (liveTick == null) liveTick = new Runnable() { @Override public void run() { refreshLive(); } };
        liveH.removeCallbacksAndMessages(null);
        liveH.post(liveTick);
    }

    @Override protected void onPause() {
        super.onPause();
        liveH.removeCallbacksAndMessages(null);
    }

    /** 列表价跟随实时：和到价提醒、详情页同一口径（非交易时段不请求） */
    void refreshLive() {
        if (!Data.isTradingSession()) return;
        new Thread(new Runnable() { @Override public void run() {
            java.util.List<String> cs = new java.util.ArrayList<String>();
            try {
                JSONObject j = new JSONObject(Store.cache(StListActivity.this));
                JSONArray ra = j.optJSONArray("rows");
                for (int i = 0; i < ra.length(); i++) {
                    JSONObject o = ra.getJSONObject(i);
                    if (o.has("err") || o.optInt("tmp", 0) == 1) continue;
                    cs.add(o.optString("code"));
                }
            } catch (Exception ignore) { }
            final java.util.HashMap<String, double[]> m = PickTrack.quoteBatch(cs);
            if (m.isEmpty()) return;
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    liveAt = new java.text.SimpleDateFormat("HH:mm").format(new java.util.Date());
                } catch (Throwable ignore) { }
                live.putAll(m);
                applyLive();
                liveH.removeCallbacksAndMessages(null);
                if (liveTick != null) liveH.postDelayed(liveTick, 30000);
            } });
        } }).start();
    }

    /** 只替换价格文字：不重建视图，滚动位置不会跳回顶部 */
    void applyLive() {
        for (java.util.Map.Entry<String, double[]> en : live.entrySet()) {
            double[] v = en.getValue();
            if (v == null || v[2] <= 0) continue;
            double px = v[2];
            double cg = v[1] > 0 ? (px / v[1] - 1) * 100 : 0;
            int col = cg >= 0 ? Palette.UP : Palette.DOWN;
            TextView[] ref = cardPx.get(en.getKey());
            if (ref != null) {
                ref[0].setText(Fmt.fmt(px, 2));
                ref[0].setTextColor(col);
                ref[1].setText(" " + pct(cg));
                ref[1].setTextColor(col);
            }
            TextView tc = tablePx.get(en.getKey());
            if (tc != null) {
                tc.setText(Fmt.fmt(px, 2) + " " + (cg >= 0 ? "+" : "") + Fmt.fmt(cg, 2) + "%");
                tc.setTextColor(col);
            }
        }
        try { sum.setText(summary()); } catch (Throwable ignore) { }
    }

    void ui() {
        viewMode = Store.prefs(this).getInt("cmp_view", 0);
        dfilter = Store.prefs(this).getString("cmp_dfilter", "");
        Store.backfillAdd(this);   // 老记录：从池变动记录补真实入池日/入池价
        Store.touchTday(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(10), dp(8), dp(10), dp(16));

        ScrollView sc = new ScrollView(this);
        sc.addView(root);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Palette.BG);
        outer.addView(header());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        outer.addView(sc, slp);
        setContentView(outer);
        topTitle.setText("横向对比 · " + Data.biShort() + " · " + Data.pickDateWord());

        root.addView(mktBar());

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(8), 0, 0);
        bar.addView(chip("推荐", 0, true));
        bar.addView(chip("期望", 3, true));
        bar.addView(chip("涨幅", 1, true));
        bar.addView(chip("板块", 2, true));
        root.addView(bar);

        LinearLayout bar2 = new LinearLayout(this);
        bar2.setOrientation(LinearLayout.HORIZONTAL);
        bar2.setPadding(0, dp(6), 0, 0);
        bar2.addView(chip("全部", 0, false));
        bar2.addView(chip("破位", 1, false));
        bar2.addView(chip("持仓", 2, false));
        bar2.addView(chip("有买点", 3, false));

        LinearLayout bar3 = new LinearLayout(this);
        bar3.setOrientation(LinearLayout.HORIZONTAL);
        bar3.setPadding(0, dp(4), 0, dp(4));
        bar3.addView(groupChip("全部分组", ""));
        bar3.addView(groupChip("主线", "main"));
        bar3.addView(groupChip("观察", "watch"));
        bar3.addView(groupChip("打板", "board"));
        root.addView(bar2);
        root.addView(bar3);

        android.widget.HorizontalScrollView dsc = new android.widget.HorizontalScrollView(this);
        dsc.setHorizontalScrollBarEnabled(false);
        dsc.setPadding(0, dp(3), 0, dp(2));
        LinearLayout bar4 = new LinearLayout(this);
        bar4.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(dsc);
        dsc.addView(bar4);
        buildDateChips(bar4);

        LinearLayout sumRow = new LinearLayout(this);
        sumRow.setOrientation(LinearLayout.HORIZONTAL);
        sumRow.setGravity(Gravity.CENTER_VERTICAL);
        sumRow.setPadding(0, dp(8), 0, dp(6));
        sum = new TextView(this);
        sum.setText(summary());
        sum.setTextSize(Ui.TS_NOTE);
        sum.setTextColor(Palette.TXT5);   // 8.40.9：统计行是注脚，不是「代码」
        sum.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        sumRow.addView(sum);
        TextView vm = new TextView(this);
        vm.setText(viewMode == 0 ? "表格 ›" : "卡片 ›");
        vm.setTextSize(Ui.TS_NOTE);
        vm.setTextColor(Palette.ACCENT);
        vm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                viewMode = viewMode == 0 ? 1 : 0;
                Store.prefs(StListActivity.this).edit().putInt("cmp_view", viewMode).apply();
                ui();
            }
        });
        sumRow.addView(vm);
        root.addView(sumRow);

        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        root.addView(box);
        build();
    }

    TextView topTitle;

    /** 顶部市场温度条（读缓存，随刷新更新） */
    View mktBar() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.bg(Palette.BAR, Palette.BAR_LINE, Ui.R_BTN, this));
        box.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        box.setLayoutParams(lp);
        Data.Mk m = Data.marketFromCache(this);
        TextView a = new TextView(this);
        a.setText(Data.mkShort(m));
        a.setTextSize(Ui.TS_BODY);
        a.setTextColor(m.market >= 65 ? Palette.KEY : (m.market >= 45 ? Palette.TXT3 : Palette.STOP));   // 8.40.9：红绿只表涨跌，冷热用金/灰/琥珀红
        a.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView b = new TextView(this);
        b.setText(Data.mkExtra(m, this));
        b.setTextSize(11);
        b.setTextColor(Palette.TXT5);
        b.setPadding(0, dp(2), 0, 0);
        TextView c2 = new TextView(this);
        c2.setText("判定表 " + Data.biShort() + " " + Data.TBL_VER + " ｜ 本池 T+1 基线 "
                + Fmt.fmt(Data.BASE_OV / 10.0, 1) + "%（这只票的超额都跟这个比）"
                + (Data.wrCalNote().isEmpty() ? "" : "\n" + Data.wrCalNote())
                + (Data.tblStaleNote().isEmpty() ? "" : "\n" + Data.tblStaleNote()));
        c2.setTextSize(10);
        c2.setTextColor(Palette.TXT4);
        c2.setPadding(0, dp(3), 0, 0);
        box.addView(a);
        box.addView(b);
        box.addView(c2);
        return box;
    }

    /** 固定顶部栏：‹ 设置页 / 标题 / 点卡片看详情 */
    View header() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setBackgroundColor(Palette.CELL);
        h.setPadding(dp(10), dp(8), dp(10), dp(8));

        TextView back = new TextView(this);
        back.setText("‹ 设置页");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        h.addView(back);

        topTitle = new TextView(this);
        topTitle.setText("横向对比 · " + Data.biShort() + " · " + Data.pickDateWord());
        topTitle.setTextSize(17);
        topTitle.setTextColor(Palette.TXT0);
        topTitle.setTypeface(null, Typeface.BOLD);
        topTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        // 8.12.0：标题即切换入口，在哪一页都能换口径
        topTitle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final android.app.Activity me = StListActivity.this;
                int d = Data.switchBiTarget(me);
                me.startActivity(Router.same(me, d, Router.K_LIST));
                me.finish();
            }
        });
        h.addView(topTitle);

        TextView tip = new TextView(this);
        tip.setText("点卡片看详情 ›");
        tip.setTextSize(10);
        tip.setTextColor(Palette.CODE);
        h.addView(tip);
        return h;
    }

    TextView groupChip(String name, final String g) {
        TextView b = Ui.chip(this, name, gfilter.equals(g), Palette.DOWN);
        b.setTag(g);
        b.setLayoutParams(Ui.chipLp(this, 32));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                gfilter = g;
                for (TextView bb : gchips) {
                    Ui.chipState(bb, gfilter.equals(bb.getTag() == null ? "" : String.valueOf(bb.getTag())), Palette.DOWN);
                }
                ui();
            }
        });
        gchips.add(b);
        return b;
    }


    /** 顶部日期条：全部 / 各入池日（新→旧）/ 更早；点哪天只看哪天 */
    void buildDateChips(LinearLayout bar) {
        java.util.LinkedHashMap<String, Integer> cnt = new java.util.LinkedHashMap<String, Integer>();
        int total = 0;
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray ra = j.optJSONArray("rows");
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.optJSONObject(i);
                if (o == null || o.has("err") || o.optInt("tmp", 0) == 1) continue;
                if (!gpass(o)) continue;
                String d = Store.addDate(this, o.optString("code"));
                if (d == null || d.length() != 8) d = "";
                Integer c = cnt.get(d);
                cnt.put(d, c == null ? 1 : c + 1);
                total++;
            }
        } catch (Exception ignore) { }
        java.util.List<String> keys = new java.util.ArrayList<String>();
        for (String k : cnt.keySet()) if (!k.isEmpty()) keys.add(k);
        java.util.Collections.sort(keys);
        java.util.Collections.reverse(keys);

        bar.addView(dchip("全部 " + total, ""));
        for (String k : keys) {
            String lbl = k.substring(4, 6) + "-" + k.substring(6, 8) + " " + cnt.get(k);
            bar.addView(dchip(lbl, k));
        }
        Integer old = cnt.get("");
        if (old != null && old > 0) bar.addView(dchip("更早 " + old, "none"));
    }

    TextView dchip(String name, final String v) {
        boolean on = v.equals(dfilter);
        TextView b = Ui.chip(this, name, on, Palette.TARGET);
        b.setTextSize(Ui.TS_NOTE);
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v2) {
                dfilter = v;
                Store.prefs(StListActivity.this).edit().putString("cmp_dfilter", dfilter).apply();
                ui();
            }
        });
        return b;
    }

    TextView chip(String name, final int m, final boolean isSort) {
        boolean on = isSort ? (sort == m) : (filter == m);
        TextView b = Ui.chip(this, name, on, Palette.ACCENT);
        b.setLayoutParams(Ui.chipLp(this, 34));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isSort) sort = m; else filter = m;
                ui();
            }
        });
        return b;
    }


    /** 紧凑对比表：一屏看全池，按同一列对齐才叫“对比” */
    View tableHeader() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setPadding(dp(8), dp(3), dp(8), dp(3));
        String[] cols = dtMode ? new String[]{"名称", "现价/日涨", "入池以来", "D", "分"}
                : new String[]{"名称", "价 / 涨跌", "距ZD", "距ZG", "分"};
        float[] ws = dtMode ? new float[]{2.2f, 1.55f, 1.35f, 0.75f, 0.6f}
                : new float[]{2.2f, 1.9f, 1.15f, 1.15f, 0.7f};
        for (int i = 0; i < cols.length; i++) {
            TextView t = new TextView(this);
            t.setText(cols[i]);
            t.setTextSize(10.5f);
            t.setTextColor(Palette.TXT5);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, ws[i]));
            h.addView(t);
        }
        return h;
    }

    View tableRow(JSONObject o) {
        double price = o.optDouble("price"), chg = o.optDouble("chgp");
        double zd = o.optDouble("zd"), zg = o.optDouble("zg");
        boolean broke = zd > 0 && price < zd;
        boolean over = zg > 0 && price > zg;
        String name = o.optString("name");
        if (name.isEmpty()) name = o.optString("code");

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(8), dp(7), dp(8), dp(7));
        r.setBackground(Ui.bg(broke ? Palette.TINT_BREAK : Palette.CARD, broke ? Palette.UP_40 : Palette.CHIP_EDGE, Ui.R_CHIP, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        r.setLayoutParams(lp);

        // 8.40.10：名称下方补一行空间盈亏比——这个字段一直在 JSON 里，对比页从来没显示
        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        nameBox.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2.2f));
        TextView c1 = new TextView(this);
        c1.setText((Store.pinned(this, o.optString("code")) ? "★" : "") + name);
        c1.setTextSize(13);
        c1.setTextColor(Palette.TXT0);
        c1.setSingleLine(true);
        c1.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameBox.addView(c1);
        double rrCmp = o.optDouble("rr", 0);
        if (rrCmp <= 0) {   // 8.40.10：老缓存没有 rr 时按现价与止损现场算，口径同详情页
            double atrV = o.optDouble("atr", 0), stp = o.optDouble("stop", 0);
            double atgt = atrV > 0 && price > 0 ? price + 1.5 * atrV : 0;
            if (atgt > 0 && stp > 0 && price > stp) rrCmp = Tech.round2((atgt - price) / (price - stp));
        }
        if (rrCmp > 0) {
            TextView c1b = new TextView(this);
            c1b.setText("盈亏比 1:" + Fmt.fmt(rrCmp, 1) + (rrCmp >= 1.5 ? " 够" : " 不够"));
            c1b.setTextSize(9.5f);
            c1b.setTextColor(rrCmp >= 1.5 ? Palette.TXT3 : Palette.TXT5);
            c1b.setSingleLine(true);
            nameBox.addView(c1b);
        }
        r.addView(nameBox);

        TextView c2 = new TextView(this);
        c2.setText(Fmt.fmt(price, 2) + " " + (chg >= 0 ? "+" : "") + Fmt.fmt(chg, 2) + "%");
        tablePx.put(o.optString("code"), c2);
        c2.setTextSize(12);
        c2.setTextColor(chg >= 0 ? Palette.UP : Palette.DOWN);
        c2.setSingleLine(true);
        c2.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.9f));
        r.addView(c2);

        TextView c3 = new TextView(this);
        if (dtMode) {
            double sa = Store.sinceAdd(this, o.optString("code"), price);
            boolean hasAp = Store.addPrice(this, o.optString("code")) > 0;
            c3.setText(hasAp ? pct(sa) : "--");
            c3.setTextColor(!hasAp ? Palette.TXT5 : (sa >= 0 ? Palette.UP : Palette.DOWN));
        } else {
            c3.setText(zd > 0 && price > 0 ? Fmt.fmt((price / zd - 1) * 100, 1) + "%" : "--");
            c3.setTextColor(broke ? Palette.STOP : (zd > 0 && price > 0 && (price / zd - 1) < 0.03 ? Palette.KEY : Palette.TXT2));
        }
        c3.setTextSize(Ui.TS_NOTE);
        c3.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f));
        r.addView(c3);

        TextView c4 = new TextView(this);
        if (dtMode) {
            int dn = Store.dn(this, o.optString("code"));
            c4.setText(dn < 0 ? "旧" : "D+" + dn);
            c4.setTextColor(dn == 0 ? Palette.TARGET : (dn < 0 ? Palette.TXT5 : Palette.TXT2));
        } else {
            c4.setText(zg > 0 && price > 0 ? Fmt.fmt((zg / price - 1) * 100, 1) + "%" : "--");
            c4.setTextColor(over ? Palette.DOWN : Palette.TXT2);
        }
        c4.setTextSize(Ui.TS_NOTE);
        c4.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f));
        r.addView(c4);

        TextView c5 = new TextView(this);
        c5.setText(String.valueOf(o.optInt("score")));
        c5.setTextSize(12);
        c5.setTextColor(Palette.TXT2);
        c5.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));
        r.addView(c5);

        final String code = o.optString("code");
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                android.content.Intent di = Router.detail(StListActivity.this, Data.BID, code);
                startActivity(di);
            }
        });
        return r;
    }

    String summary() {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            String up = j.optString("updated", "");
            JSONArray ra = j.optJSONArray("rows");
            int n = 0, ris = 0, fall = 0, broke = 0, over = 0;
            int cntA = 0, cntB = 0, cntC = 0, cntBuy = 0, bestBn = -1;
            String bestAct = "", bestNm2 = "";
            double sumChg = 0, best = -1e9, worst = 1e9;
            String bestN = "", worstN = "";
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.getJSONObject(i);
                if (o.has("err")) continue;
                double[] lv = live.get(o.optString("code"));
                if (lv != null && lv[2] > 0) {
                    o.put("price", lv[2]);
                    if (lv[1] > 0) o.put("chgp", (lv[2] / lv[1] - 1) * 100);
                }
                if (o.optInt("tmp", 0) == 1) continue;
                if (!pass(o)) continue;
                double chg = o.optDouble("chgp"), price = o.optDouble("price"), zd = o.optDouble("zd"), zg = o.optDouble("zg");
                if (price <= 0) continue;
                n++;
                sumChg += chg;
                String nm = o.optString("name");
                if (nm.isEmpty()) nm = o.optString("code");
                if (chg > best) { best = chg; bestN = nm; }
                if (chg < worst) { worst = chg; worstN = nm; }
                if (chg >= 0) ris++; else fall++;
                if (zd > 0 && price < zd) broke++;
                if (zg > 0 && price > zg) over++;
                String actv = Data.actOf(o);
                if ("A".equals(actv)) cntA++;
                else if ("B".equals(actv)) cntB++;
                else if ("C".equals(actv)) cntC++;
                if (!"无".equals(o.optString("buy", "无")) && !o.optString("buy", "").isEmpty()) cntBuy++;
                int bn = o.optInt("bonus", 0);
                if (bn > bestBn || (bn == bestBn && bestNm2.isEmpty())) { bestBn = bn; bestAct = actv; bestNm2 = nm; }
            }
            if (n == 0) return "暂无数据（下次刷新会在设置页给出原因）";
            double avg = sumChg / n;
            // 8.45.1：C 档已从「不做」改成「低分」——它只是分数最低的一档，照样在名单里参与排序
            String concl = "可做 " + cntA + " · 等回踩 " + cntB + " · 低分 " + cntC + " · 买点 " + cntBuy;
            String strongest = bestNm2.isEmpty() ? "" : " ｜ 最强 " + bestNm2 + " " + bestAct + " " + bestBn + "/5";
            String pre = "";
            if (!dfilter.isEmpty()) pre = ("none".equals(dfilter) ? "更早" :
                    dfilter.substring(4, 6) + "-" + dfilter.substring(6, 8) + " " + wkCn(dfilter)) + " · ";
            return pre + n + " 只 · 均 " + (avg >= 0 ? "+" : "") + Fmt.fmt(avg, 2) + "% ｜ 破ZD " + broke + " · 站上ZG " + over
                    + "\n" + concl + strongest
                    + " ｜ 强 " + bestN + " " + Fmt.fmt(best, 1) + "% · 弱 " + worstN + " " + Fmt.fmt(worst, 1) + "%"
                    + (liveAt.isEmpty() ? " ｜ 价取快照" : " ｜ 价 " + liveAt + " 实时");
        } catch (Exception e) {
            return "暂无数据";
        }
    }

    void build() {
        box.removeAllViews();
        cardPx.clear();
        tablePx.clear();
        List<JSONObject> rows = new ArrayList<JSONObject>();
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray ra = j.optJSONArray("rows");
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.getJSONObject(i);
                if (o.has("err")) continue;
                double[] lv = live.get(o.optString("code"));   // 列表价跟随实时，与提醒/详情同口径
                if (lv != null && lv[2] > 0) {
                    o.put("price", lv[2]);
                    if (lv[1] > 0) o.put("chgp", (lv[2] / lv[1] - 1) * 100);
                }
                if (o.optInt("tmp", 0) == 1) continue;   // 点详细临时算的池外票，不进列表
                if (!pass(o)) continue;
                rows.add(o);
            }
        } catch (Exception ignore) { }

        final int mode = sort;
        java.util.Collections.sort(rows, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                boolean pa = Store.pinned(StListActivity.this, a.optString("code"));
                boolean pb = Store.pinned(StListActivity.this, b.optString("code"));
                if (pa != pb) return pa ? -1 : 1;
                if (mode == 0) {   // 推荐：量价形态优先，再按期望，最后看评分
                    int ra = Data.recRank(a), rb = Data.recRank(b);
                    if (ra != rb) return ra - rb;
                    int ea = Data.expOf(a.optString("t1", "C"), a.optInt("bonus"), a.optString("hold", ""));
                    int eb = Data.expOf(b.optString("t1", "C"), b.optInt("bonus"), b.optString("hold", ""));
                    if (ea != eb) return eb - ea;
                    return b.optInt("score") - a.optInt("score");
                }
                if (mode == 3) {   // 期望：直接按建议窗口的历史期望收益排
                    int ea = Data.expOf(a.optString("t1", "C"), a.optInt("bonus"), a.optString("hold", ""));
                    int eb = Data.expOf(b.optString("t1", "C"), b.optInt("bonus"), b.optString("hold", ""));
                    if (ea != eb) return eb - ea;
                    return b.optInt("score") - a.optInt("score");
                }
                if (mode == 1) return Double.compare(b.optDouble("chgp"), a.optDouble("chgp"));
                return Double.compare(b.optDouble("bchg"), a.optDouble("bchg"));
            }
        });

        dtMode = true;
        if (viewMode == 1) box.addView(tableHeader());

        // 按入池日成块：新→旧，无日期垫底；组内保持当前排序
        java.util.LinkedHashMap<String, List<JSONObject>> gs = new java.util.LinkedHashMap<String, List<JSONObject>>();
        for (JSONObject o : rows) {
            String d = Store.addDate(this, o.optString("code"));
            if (d == null || d.length() != 8) d = "";
            List<JSONObject> l = gs.get(d);
            if (l == null) { l = new ArrayList<JSONObject>(); gs.put(d, l); }
            l.add(o);
        }
        List<String> gk = new ArrayList<String>(gs.keySet());
        java.util.Collections.sort(gk, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                if (a.isEmpty()) return 1;      // “更早”永远垫底
                if (b.isEmpty()) return -1;
                return b.compareTo(a);
            }
        });
        for (final String k : gk) {
            List<JSONObject> l = gs.get(k);
            double sum = 0;
            for (JSONObject o : l) {
                sum += k.isEmpty() ? o.optDouble("chgp") : Store.sinceAdd(this, o.optString("code"), o.optDouble("price"));
            }
            double avg = l.isEmpty() ? 0 : sum / l.size();
            boolean closed = gclosed.contains(k);
            box.addView(groupHead(k, l.size(), avg, closed));
            if (closed) continue;
            for (JSONObject o : l) box.addView(viewMode == 1 ? tableRow(o) : card(o));
        }

        if (rows.isEmpty()) {
            // 8.40.1：空态走统一组件（空 / 加载 / 出错三态一套）
            box.addView(States.blank(this,
                    filter == 0 ? "还没有数据" : "当前筛选下没有标的",
                    filter == 0 ? "回设置页点「立即刷新」" : "点「全部」看全池"));
        }
    }

    /** 组头：日期 星期 · 只数 · 入池以来均值（点一下收起/展开这组） */
    View groupHead(final String k, int cnt, double avg, boolean closed) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(6), dp(9), dp(6), dp(7));
        h.setBackground(Ui.bg(Palette.SECTION, Palette.BLOCK_EDGE, Ui.R_CHIP, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(5);
        h.setLayoutParams(lp);

        TextView t = new TextView(this);
        StringBuilder b = new StringBuilder();
        if (k.isEmpty()) {
            b.append("更早（无入池记录）");
        } else {
            b.append(k.substring(4, 6)).append("-").append(k.substring(6, 8)).append(" ").append(wkCn(k));
            if (k.equals(Store.today8())) b.append(" · 今天");
        }
        b.append("  ·  ").append(cnt).append(" 只  ·  均 ").append(pct(avg));
        t.setText(b.toString());
        t.setTextSize(12f);
        t.setTextColor(k.isEmpty() ? Palette.TXT4 : Palette.TXT2);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(t);

        TextView tg = new TextView(this);
        tg.setText(closed ? "展开 ▾" : "收起 ▴");
        tg.setTextSize(10.5f);
        tg.setTextColor(Palette.ACCENT);
        tg.setPadding(dp(6), 0, dp(2), 0);
        h.addView(tg);

        h.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (gclosed.contains(k)) gclosed.remove(k); else gclosed.add(k);
                ui();
            }
        });
        return h;
    }

    static String wkCn(String yyyymmdd) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(f.parse(yyyymmdd));
            String[] w = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            return w[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        } catch (Exception e) { return ""; }
    }

    boolean pass(JSONObject o) {
        if (!gpass(o)) return false;
        if (dfilter == null || dfilter.isEmpty()) return true;
        String d = Store.addDate(this, o.optString("code"));
        if (d == null || d.length() != 8) d = "";
        if ("none".equals(dfilter)) return d.isEmpty();
        return dfilter.equals(d);
    }

    /** 分组 + 状态筛选（不含日期），日期条统计也用它 */
    boolean gpass(JSONObject o) {
        if (!gfilter.isEmpty() && !gfilter.equals(Store.group(this, o.optString("code")))) return false;
        if (filter == 0) return true;
        if (filter == 1) { double zd = o.optDouble("zd"); return zd > 0 && o.optDouble("price") < zd; }
        if (filter == 2) return "hold".equals(o.optString("status"));
        return o.optString("buy").contains("买");
    }

    boolean isNewBuy(String code) {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray a = j.optJSONArray("newbuy");
            if (a == null) return false;
            for (int i = 0; i < a.length(); i++) if (code.equals(a.optString(i))) return true;
        } catch (Exception ignore) { }
        return false;
    }

    View card(JSONObject o) {
        String st = o.optString("status");
        int nc = "hold".equals(st) ? Palette.UP : "reduce".equals(st) ? Palette.WARN
                : "cleared".equals(st) ? Palette.DONE : Palette.ACCENT;
        double price = o.optDouble("price"), chg = o.optDouble("chgp");
        double zd = o.optDouble("zd"), zg = o.optDouble("zg"), tg = o.optDouble("target");
        JSONArray suA = o.optJSONArray("support"), reA = o.optJSONArray("resist");
        String code = o.optString("code"), warn = o.optString("warn");
        String name = o.optString("name");
        boolean has = o.optBoolean("hasname", !name.equals(code));
        if (!has) {
            String lk = lookup(code);
            if (!lk.isEmpty() && !lk.equals(code)) { name = lk; has = true; }
        }
        if (name.isEmpty()) name = code;
        boolean broke = zd > 0 && price < zd;
        boolean isST = warn.contains("ST");

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dp(8);
        wrap.setLayoutParams(wlp);

        View bar = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(broke ? Palette.WARN : nc);
        bg.setCornerRadii(new float[]{dp(6), dp(6), 0, 0, 0, 0, dp(6), dp(6)});
        bar.setBackground(bg);
        bar.setLayoutParams(new LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT));
        wrap.addView(bar);

        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(10), dp(8), dp(10), dp(9));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Palette.CARD2);
        g.setCornerRadii(new float[]{0, 0, dp(8), dp(8), dp(8), dp(8), 0, 0});
        g.setStroke(1, broke ? Palette.WARN : Palette.EDGE_SOFT);
        c.setBackground(g);
        c.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        wrap.addView(c);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvName = new TextView(this);
        tvName.setText(name);
        tvName.setTextSize(16.5f);
        tvName.setTextColor(Palette.TXT0);
        tvName.setTypeface(null, Typeface.BOLD);
        tvName.setSingleLine(true);
        l1.addView(tvName);
        TextView tvCode = new TextView(this);
        tvCode.setText("  " + code);
        tvCode.setTextSize(12f);
        tvCode.setTextColor(Palette.CODE);
        l1.addView(tvCode);
        if (isST) l1.addView(pill("ST", Palette.UP));
        l1.addView(pill(statusCn(st), nc));
        if (isNewBuy(code)) l1.addView(pill("⚡新信号", Palette.UP));
        if (broke && ("hold".equals(st) || "reduce".equals(st))) {
            l1.addView(pill("⚠已破清位", Palette.WARN));
        } else if (!broke && zg > 0 && price > 0 && price < zg && (zg - price) / price < 0.01) {
            l1.addView(pill("贴近加位", Palette.ACCENT));
        }
        View sp1 = new View(this);
        sp1.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        l1.addView(sp1);
        TextView tvPrice = new TextView(this);
        tvPrice.setText(Fmt.fmt(price, 2));
        tvPrice.setTextSize(19);
        tvPrice.setTextColor(chg >= 0 ? Palette.UP : Palette.DOWN);
        tvPrice.setTypeface(null, Typeface.BOLD);
        l1.addView(tvPrice);
        TextView tvChg = new TextView(this);
        tvChg.setText(" " + pct(chg));
        tvChg.setTextSize(Ui.TS_BODY);
        tvChg.setTextColor(chg >= 0 ? Palette.UP : Palette.DOWN);
        l1.addView(tvChg);
        cardPx.put(code, new TextView[]{tvPrice, tvChg});
        c.addView(l1);

        LinearLayout l3 = new LinearLayout(this);
        l3.setOrientation(LinearLayout.HORIZONTAL);
        l3.setPadding(0, dp(6), 0, 0);
        if (zd > 0) l3.addView(kvBig("失效清", Fmt.fmt(zd, 2) + (broke ? " 已破" : ""), broke ? Palette.UP : Palette.WARN));
        if (zg > 0) l3.addView(kvBig("加", Fmt.fmt(zg, 2), Palette.ACCENT));
        c.addView(l3);

        if (dtMode) {
            int dn = Store.dn(this, code);
            double ap = Store.addPrice(this, code);
            double sa = Store.sinceAdd(this, code, price);
            StringBuilder sp = new StringBuilder();
            sp.append("入池 ").append(dn >= 0 ? "D+" + dn : "旧记录");
            if (ap > 0) sp.append("  ").append(Fmt.fmt(ap, 2)).append(" → ").append(Fmt.fmt(price, 2))
                    .append("  ").append(pct(sa));
            else sp.append("  （入池价未记录）");
            TextView tvp = new TextView(this);
            tvp.setText(sp.toString());
            tvp.setTextSize(Ui.TS_NOTE);
            tvp.setTextColor(ap > 0 ? (sa >= 0 ? Palette.UP : Palette.DOWN) : Palette.CODE);
            tvp.setPadding(0, dp(6), 0, 0);
            c.addView(tvp);
        }

        StringBuilder b = new StringBuilder();
        b.append("买点 ").append(o.optString("buy"));
        String sl = o.optString("sell");
        if (!"无".equals(sl)) b.append(" · 卖 ").append(sl);
        TextView tv4 = new TextView(this);
        tv4.setText(b.toString());
        tv4.setTextSize(Ui.TS_BODY);
        tv4.setTextColor(Palette.TXT3);
        tv4.setPadding(0, dp(6), 0, 0);
        c.addView(tv4);

        StringBuilder b2 = new StringBuilder();
        b2.append("分 ").append(o.optInt("score")).append(" · ").append(tierShort(o.optString("tier")));
        String actg = Data.actOf(o);
        if (!actg.isEmpty()) {
            b2.append(" · ").append(actg).append(" ").append(o.optInt("bonus")).append("/4");
            if (o.optInt("heat", 0) != 0) b2.append(" · 过热不追");
            String pt = Data.plainTag(actg, o.optString("sell", "无"));
            if (!pt.isEmpty()) b2.append(" ").append(pt);
            // 8.46.10：hold 在行里是 int（PickLocal 写 put("hold", 4)），统一转成 "T+4" 再比，
            // 否则四处 equals 全不命中、静默落到 t1w——标签写「建议4」、胜率却是 T+1 的。
            String hv = Data.holdTxt(o.optString("hold", ""));
            int wv = "T+2".equals(hv) ? o.optInt("t2w") : "T+3".equals(hv) ? o.optInt("t3w")
                    : "T+4".equals(hv) ? o.optInt("t4w") : o.optInt("t1w");
            if (wv > 0) b2.append(" ").append("不做".equals(hv) ? "低分" : "建议" + hv).append(" ")
                    .append(Fmt.fmt(Data.wrPct(wv), 1)).append("%");
        }
        double vr = o.optDouble("vr");
        if (vr > 0) b2.append(" · 量 ").append(Fmt.fmt(vr, 1));
        // 综合胜率单独一行、金色放大：这一行最该被看到，且每只票因位置/情绪/资金/板块不同而不同
        if (o.optInt("t1w") > 0) {
            // 8.19.4：adjWin 现在返回「%」（47.5），不是 0.1% 整数；以前这里直接拼 "%" 会显示 475%，
            // 星级比较也拿 475 跟 47.7 比，全池一律「★高胜」。
            String[] aw2 = Data.adjWin(o);
            double[] awn = new double[5];
            for (int i = 0; i < 5; i++) {
                try { awn[i] = Double.parseDouble(aw2[i]); } catch (Throwable ignore) { awn[i] = 0; }
            }
            String holdC = Data.holdTxt(o.optString("hold", ""));
            int qh = o.optInt("t1w");
            double qa = 40;
            try {
                // 星级跟「实际能做的持有期」比，不再拿 T+1 比：A股当日买当日不能卖，T+1 只是强弱参考
                int wi = "T+2".equals(holdC) ? 1 : ("T+3".equals(holdC) ? 2 : ("T+4".equals(holdC) ? 3 : -1));
                if (wi < 0) {
                    wi = 1; double best = -1e9;
                    for (int i = 1; i < 4; i++) { if (awn[i] > best) { best = awn[i]; wi = i; } }
                }
                qa = awn[wi];
            } catch (Throwable ignore) { }
            double basv = Data.BASE_OV / 10.0;   // 线上表基准（当日全市场 T+1 胜率），高胜要跟基准比
            String lvl = qa >= basv + 6 ? "★高胜  " : (qa <= basv - 4 ? "偏低  " : "中性  ");
            StringBuilder bw = new StringBuilder(lvl).append("综合胜率 T1* ").append(Fmt.fmt(awn[0], 1)).append("%  T2 ").append(Fmt.fmt(awn[1], 1))
                    .append("%  T3 ").append(Fmt.fmt(awn[2], 1)).append("%  T4 ").append(Fmt.fmt(awn[3], 1)).append("%   ")
                    .append(aw2[4]).append("pp（基准").append(Fmt.fmt(basv, 1)).append("%）  ｜")
                    .append("不做".equals(holdC) ? "低分档" : "建议 " + holdC)
                    .append("   *T1 当日买卖，A股不可交易");
            int exv = Data.expOf(o.optString("t1", "C"), o.optInt("bonus"), holdC);
            int netv = exv - Data.COST;
            bw.append("  开盘买期望 ").append(exv >= 0 ? "+" : "").append(Fmt.fmt(exv / 100.0, 2)).append("%")
              .append(" 净 ").append(netv >= 0 ? "+" : "").append(Fmt.fmt(netv / 100.0, 2)).append("%")
              .append(netv <= 0 ? "（扣成本不做）" : "");
            int exs = Data.excess1(qh);
            bw.append("  超额 ").append(exs >= 0 ? "+" : "").append(Fmt.fmt(exs / 10.0, 1)).append("pp");
            int vpi2 = Data.vpat(o.optDouble("chgp"), o.optDouble("vr"));
            if (vpi2 > 0) bw.append("  ｜").append(Data.VPNAME[vpi2]).append(" ").append(Data.VPWR[vpi2][0]).append("%");
            TextView tw = new TextView(this);
            tw.setText(bw.toString());
            tw.setTextSize(qa >= basv + 6 ? 13f : (qa <= basv - 4 ? 11f : 12f));
            tw.setTextColor(qa >= basv + 6 ? Palette.KEY : (qa <= basv - 4 ? Palette.TXT5 : Palette.KEY));
            if (qa >= basv + 6) tw.setTypeface(tw.getTypeface(), android.graphics.Typeface.BOLD);
            tw.setPadding(0, dp(4), 0, 0);
            c.addView(tw);
        }

        // 超跌反弹档：只有命中历史高胜形态才出现；直接给能下单的买卖点，不做方向预测
        String hit = Data.hiBrief(o);
        if (hit.length() > 0) {
            TextView tvhi = new TextView(this);
            tvhi.setText(hit);
            tvhi.setTextSize(Ui.TS_TINY);
            tvhi.setTextColor(o.optInt("higr") >= 3 ? Palette.WARN : Palette.TXT5);
            tvhi.setPadding(0, dp(3), 0, 0);
            c.addView(tvhi);
        }

        TextView tv5 = new TextView(this);
        tv5.setText(b2.toString());
        tv5.setTextSize(10);
        tv5.setTextColor(Palette.TXT5);
        tv5.setPadding(0, dp(3), 0, 0);
        c.addView(tv5);

        // 8.46.12：三口径迷你行——这个格子的历史分布，和详情页那三格同一张表（maxexp.json）。
        // 只给三个数、不带解释，因为列表是扫的、不是读的；解释在详情页。
        try {
            int _gi = Data.t1idx(o.optString("t1", "C"));
            int _bi = o.optInt("bonus");
            int[] _mx = Data.maxCell(_gi, _bi);
            if (_mx != null && _mx[5] > 0) {
                boolean _own = Data.maxCellOwn(_gi, _bi);
                StringBuilder _mb = new StringBuilder();
                _mb.append(_own ? "T+4 " : "全样本 T+4 ");
                _mb.append("中位 ").append(_mx[0] >= 0 ? "+" : "").append(Fmt.fmt(_mx[0] / 100.0, 2)).append("%");
                _mb.append(" · 不赚 ").append(Fmt.fmt(_mx[1] / 100.0, 1)).append("%");
                _mb.append(" · 上限 ").append(_mx[2] >= 0 ? "+" : "").append(Fmt.fmt(_mx[2] / 100.0, 2)).append("%");
                if (Data.maxFew(_gi, _bi)) _mb.append(" · 样本少");
                TextView tvm = new TextView(this);
                tvm.setText(_mb.toString());
                tvm.setTextSize(10);
                tvm.setTextColor(Palette.TXT5);
                tvm.setPadding(0, dp(2), 0, 0);
                c.addView(tvm);
            }
        } catch (Throwable ignore) { }

        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = Router.detail(StListActivity.this, Data.BID, o.optString("code"));
                startActivity(i);
            }
        });
        return wrap;
    }

    TextView pill(String txt, int color) {
        TextView t = new TextView(this);
        t.setText(txt);
        t.setTextSize(12f);
        t.setTextColor(color);
        int r = Color.red(color), g = Color.green(color), bl = Color.blue(color);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(38, r, g, bl));
        bg.setCornerRadius(dp(4));
        t.setBackground(bg);
        t.setPadding(dp(5), dp(1), dp(5), dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(5);
        t.setLayoutParams(lp);
        return t;
    }

    LinearLayout kvBig(String k, String v, int color) {
        LinearLayout x = new LinearLayout(this);
        x.setOrientation(LinearLayout.HORIZONTAL);
        x.setPadding(0, 0, dp(10), 0);
        TextView kk = new TextView(this);
        kk.setText(k + " ");
        kk.setTextSize(Ui.TS_BODY);
        kk.setTextColor(Palette.CODE);
        x.addView(kk);
        TextView vv = new TextView(this);
        vv.setText(v);
        vv.setTextSize(13);
        vv.setTextColor(color);
        vv.setTypeface(null, Typeface.BOLD);
        x.addView(vv);
        return x;
    }

    String joinA(JSONArray a) {
        if (a == null || a.length() == 0) return "--";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            if (i > 0) b.append(" / ");
            b.append(Fmt.fmt(a.optDouble(i), 2));
        }
        return b.toString();
    }

    String lookup(String code) {
        try {
            JSONObject n = new JSONObject(Store.names(this));
            String v = n.optString(code, "");
            return v.isEmpty() ? code : v;
        } catch (Exception e) { return code; }
    }

    String shortB30(String s) {
        if (s.contains("三买")) return "30m三买";
        if (s.contains("破位")) return "30m破位";
        if (s.contains("回踩")) return "30m踩上";
        return "30m震荡";
    }

    String tierShort(String t) {
        if (t.contains("强势")) return "强势";
        if (t.contains("观察")) return "观察";
        if (t.contains("谨慎")) return "谨慎";
        return "回避";
    }

    String statusCn(String s) {
        if ("hold".equals(s)) return "持仓";
        if ("reduce".equals(s)) return "减仓";
        if ("cleared".equals(s)) return "已清";
        return "观察";
    }

    String pct(double v) { return (v >= 0 ? "+" : "") + String.format("%.1f%%", v); }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
