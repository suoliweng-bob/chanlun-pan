package com.doubao.chanlun;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 8.46.19：详情页「净期望 · 样本窗口」。
 * 9.1.0：从「同格六档」改成「本股六档」——每只票显示它自己在那个窗口里的实测均值；
 * 该窗本股笔数不足（<30）时才退回同格的格子值，并在行尾标明「本格」。
 * 9.1.1：近10/22 两档不再把「本股 N 笔」摆到行尾（几笔的均值容易被当结论），要对照请切 66/130/250。
 * 9.1.4：六档一律用本股实测均值——取消「不足 30 笔退回同格」的门槛，界面也不再出现「N 笔」这种量纲。
 *
 * 交互不变：六档切换（记上次选择）+ 全部窗口全景表（9.1.0 起默认展开）。
 * 全部数字只做事实陈列：正负按涨跌色，行尾给笔数（本股）或笔数/交易日（同格）。
 */
class WinTable {

    static final String KEY = "win_sel";        // prefs 里记住上次选的档
    static final String[] LAB = {"近10日", "近22日", "近66日", "近130日", "近250日", "全样本"};
    static final String[] HOLD = {"T+1", "T+2", "T+3", "T+4"};

    static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 9.1.2：表内单位改 0.001%（千分之一百分点），显示三位小数；两位会把每票差异压成 0.00 */
    /** 11.9.5：净期望原来是「手工加 + 号 + 两位小数」且不带单位，与全站口径不一致；
     *  走 Num.pct 后零值不再带 +、并且明确标 %（表内单位本来就是百分数）。 */
    static String num(double v) {
        return Num.pct(v / 1000.0);
    }

    /** 同格 wr 表 e 单位是 %，这里统一 ×1000 换成 0.001%（毫分），与本股表同单位 */
    static JSONArray x10(JSONArray src) {
        JSONArray a = new JSONArray();
        for (int i = 0; src != null && i < src.length(); i++) {
            try { a.put(src.optDouble(i, 0) * 1000.0); } catch (Throwable ignore) { }
        }
        return a;
    }

    static int col(double v) {
        return Num.c(v);
    }

    /** 切换回调：让页面把「三层画像」也跟着同一档重画（8.46.19 起两块共用一套窗口）。 */
    interface OnPick { void pick(String key); }

    /** 窗口键 → 画像三档下标：10/22/66 用近60，130/250 用近250，全样本用全样本 */
    static int winIdx(String k) {
        if ("all".equals(k)) return 0;
        if ("r250".equals(k) || "r130".equals(k)) return 1;
        return 2;
    }

    static void add(LinearLayout root, Activity a, String cell) {
        add(root, a, cell, null, null);
    }

    static void add(LinearLayout root, Activity a, String cell, OnPick cb) {
        add(root, a, cell, null, cb);
    }

    /** 9.1.0：带票代码的版本——能取到本股数据就画本股，取不到退回同格。 */
    static void add(LinearLayout root, Activity a, String cell, String code, final OnPick cb) {
        Data.loadNetCells(a);          // 9.1.5：同格对照固定读 6% 阈值那份
        JSONObject cs = winData(code, cell);
        JSONArray keys = Data.netCellWinLabels();
        if (cs == null || keys == null || keys.length() == 0) return;
        boolean hasOwn = false;
        for (int i = 0; i < 6; i++) if (StockNet.holds(code, i) != null) hasOwn = true;

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 8));
        card.setBackground(Ui.bg(Palette.SUB, Palette.STROKE_SOFT, Ui.R_BTN, a));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 8);
        card.setLayoutParams(lp);

        TextView t0 = new TextView(a);
        t0.setText(hasOwn ? ("净期望 · 样本窗口 · 本股 " + nz(code))
                : ("净期望 · 样本窗口（同格 " + cell + "）"));
        t0.setTextSize(12);
        t0.setTypeface(null, Typeface.BOLD);
        t0.setTextColor(Palette.CODE);
        card.addView(t0);

        // 9.0.4：说清口径单位是「交易日」，不是自然日——近10日 = 最近 10 个交易日
        TextView t0b = new TextView(a);
        // 9.1.2：样本每天收盘后按当日收盘价多进一笔，这里把这张表算到哪天写出来
        String asof = StockNet.asofTxt();
        t0b.setText((hasOwn
                ? "该股在该窗口内每次入选的实测均值（已扣 0.15%）· " + Data.biShort() + "口径；短窗固定 T+1；窗口越短波动越大"
                : "六档都按交易日切：近10日＝最近 10 个交易日（不含周末与节假日）")
                + (asof.isEmpty() ? "" : "　· 样本至 " + asof));
        t0b.setTextSize(10);
        t0b.setTextColor(Palette.TXT4);
        t0b.setPadding(0, dp(a, 2), 0, 0);
        card.addView(t0b);

        // ---- 六档切换条
        SharedPreferences sp = Store.prefs(a);
        String sel = sp.getString(KEY, "all");
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(a, 6), 0, 0);
        card.addView(bar);

        // ---- 选中档的四个持有期
        LinearLayout vals = new LinearLayout(a);
        vals.setOrientation(LinearLayout.HORIZONTAL);
        vals.setPadding(0, dp(a, 6), 0, 0);
        card.addView(vals);

        TextView meta = new TextView(a);
        meta.setTextSize(10);
        meta.setTextColor(Palette.TXT5);
        meta.setPadding(0, dp(a, 3), 0, 0);
        card.addView(meta);

        // ---- 六行全景表（9.1.0：默认展开，不用再点）
        LinearLayout table = new LinearLayout(a);
        table.setOrientation(LinearLayout.VERTICAL);
        table.setPadding(0, dp(a, 6), 0, 0);
        table.setVisibility(View.VISIBLE);
        card.addView(table);

        // 9.2.1：把每档怎么挑持有期、数据口径写清楚——只陈列不判断
        TextView rule = new TextView(a);
        rule.setText("近10/22/66 样本少、不挑持有期，一律 T+1；近130/250 按对称边际挑"
                + "（T+1 比 T+2 高 0.05pp 才回退，之后每延一档再高 0.05pp）；"
                + "全样本固定 T+4（8.x 老逻辑：全样本 T+4 四档最高，逐格挑只多 0.17%、噪声里挑不出来）；"
                + "每档给均值/中位/p90 三个统计量，只陈列、不做达线判断，+0.30% 由你自己对照");
        rule.setTextSize(9.5f);
        rule.setTextColor(Palette.TXT5);
        rule.setPadding(0, dp(a, 5), 0, 0);
        card.addView(rule);

        TextView more = new TextView(a);
        more.setTextSize(10);
        more.setTextColor(Palette.TXT4);
        more.setPadding(0, dp(a, 6), 0, 0);
        more.setText("全部窗口 ▴");
        card.addView(more);

        root.addView(card);

        final LinearLayout fBar = bar, fVals = vals, fTable = table;
        final TextView fMeta = meta, fMore = more;
        final JSONObject fCs = cs;
        final JSONArray fKeys = keys;
        final String fCell = cell;

        for (int i = 0; i < fKeys.length(); i++) {
            final String k = fKeys.optString(i);
            final TextView chip = new TextView(a);
            chip.setText(labelOf(k, i));
            chip.setTextSize(10);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(a, 4), 0, dp(a, 4));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = dp(a, 3);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Store.prefs(a).edit().putString(KEY, k).apply();
                    // 9.0.0：这一档同时成为全局样本窗——判定、体检、排序都按它取数
                    for (int _i = 0; _i < Data.WIN_KEY.length; _i++)
                        if (Data.WIN_KEY[_i].equals(k)) Data.setWin(a, _i);
                    paint(a, fBar, fVals, fMeta, fCs, fKeys, k, fCell);
                    if (cb != null) cb.pick(k);
                }
            });
            fBar.addView(chip);
        }

        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean open = fTable.getVisibility() != View.VISIBLE;
                fTable.setVisibility(open ? View.VISIBLE : View.GONE);
                fMore.setText(open ? "全部窗口 ▴" : "全部窗口 ▾");
            }
        });

        buildTable(a, fTable, fCs, fKeys);
        paint(a, fBar, fVals, fMeta, fCs, fKeys, sel, fCell);
    }

    static String nz(String code) {
        return code == null ? "" : code;
    }

    /**
     * 9.1.0：拼这块要画的数。每条窗口：
     * 本股笔数 ≥30 → 用本股（own=1）；否则该窗有同格数据 → 用同格并标「本格」；
     * 两者都没有但本股有几笔 → 照实给本股并标笔数（own=0, thin=1）。
     */
    static JSONObject winData(String code, String cell) {
        JSONArray keys = Data.netCellWinLabels();
        if (keys == null || keys.length() == 0) return null;
        JSONObject cellCs = Data.netCellWin(cell);
        JSONObject out = new JSONObject();
        boolean any = false;
        for (int i = 0; i < keys.length(); i++) {
            String k = keys.optString(i);
            int[] own = StockNet.win(code, i);
            JSONObject co = cellCs == null ? null : cellCs.optJSONObject(k);
            JSONObject row = new JSONObject();
            try {
                if (own != null && own[12] > 0) {
                    // 9.2.1：mean/median/p90 三统计量，单位毫分；挑窗仍按均值
                    int[] ee = new int[]{own[0], own[1], own[2], own[3]};
                    int h = StockNet.holdFor(i, ee);
                    row.put("e", arr(own));
                    row.put("n", own[12]);
                    row.put("wr", own[13]);
                    row.put("own", 1);
                    row.put("hld", h);
                    row.put("net", ee[h - 1]);
                    row.put("med", own[4 + h - 1]);
                    row.put("p90", own[8 + h - 1]);
                } else if (co != null && co.optInt("n") > 0) {
                    JSONArray xe = x10(co.optJSONArray("e"));
                    row.put("e", xe);
                    row.put("n", co.optInt("n"));
                    row.put("d", co.optInt("d"));
                    row.put("s", co.optJSONArray("s"));
                    row.put("own", 0);
                    int[] ee = new int[]{(int) Math.round(xe.optDouble(0, 0)),
                            (int) Math.round(xe.optDouble(1, 0)),
                            (int) Math.round(xe.optDouble(2, 0)),
                            (int) Math.round(xe.optDouble(3, 0))};
                    int h = StockNet.holdFor(i, ee);
                    row.put("hld", h);
                    row.put("net", ee[h - 1]);
                    // 同格表有中位 m（%），没有 p90
                    JSONArray cm = co.optJSONArray("m");
                    row.put("med", cm == null ? 0 : Math.round(cm.optDouble(h - 1, 0) * 1000));
                    row.put("p90", 0);
                    row.put("wr", co.optJSONArray("w") == null ? 0
                            : (int) Math.round(co.optJSONArray("w").optDouble(h - 1, 0)));
                } else {
                    continue;
                }
                out.put(k, row);
                any = true;
            } catch (Throwable ignore) { }
        }
        return any ? out : null;
    }

    static JSONArray arr(int[] v) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < 4; i++) a.put(v[i]);
        return a;
    }

    static String labelOf(String k, int i) {
        for (int j = 0; j < LAB.length; j++) if (k.equals(keyAt(j))) return LAB[j];
        return k;
    }

    static String keyAt(int i) {
        switch (i) {
            case 0: return "r10";
            case 1: return "r22";
            case 2: return "r66";
            case 3: return "r130";
            case 4: return "r250";
            default: return "all";
        }
    }

    /** 重画：选中态、四个数、笔数/胜率（本股）或笔数/交易日（同格）。不写任何评价性文字。 */
    static void paint(Activity a, LinearLayout bar, LinearLayout vals, TextView meta,
                      JSONObject cs, JSONArray keys, String sel, String cell) {
        for (int i = 0; i < bar.getChildCount(); i++) {
            TextView chip = (TextView) bar.getChildAt(i);
            boolean on = keys.optString(i).equals(sel);
            chip.setTextColor(on ? Palette.TXT1 : Palette.TXT4);
            chip.setBackground(Ui.bg(on ? Palette.STROKE_SOFT : Palette.CLEAR,
                    on ? Palette.CLEAR : Palette.STROKE_SOFT, Ui.R_BTN, a));
        }
        JSONObject o = cs.optJSONObject(sel);
        if (o == null && keys.length() > 0) o = cs.optJSONObject(keys.optString(0));
        if (o == null) return;
        JSONArray e = o.optJSONArray("e");
        boolean empty = o.optInt("n") <= 0;   // 该窗该格没有候选：显示「—」，不拿 0.00 冒充数据
        vals.removeAllViews();
        for (int h = 0; h < 4; h++) {
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            box.setLayoutParams(blp);
            TextView hl = new TextView(a);
            hl.setText(HOLD[h]);
            hl.setTextSize(9);
            hl.setGravity(Gravity.CENTER);
            hl.setTextColor(Palette.TXT5);
            box.addView(hl);
            TextView vv = new TextView(a);
            double x = e == null ? 0 : e.optDouble(h, 0);
            vv.setText(empty ? "--" : num(x));
            vv.setTextSize(13);
            vv.setGravity(Gravity.CENTER);
            vv.setTextColor(empty ? Palette.TXT5 : col(x));
            box.addView(vv);
            vals.addView(box);
        }
        boolean own = o.optInt("own", 0) == 1;
        if (own) {
            // 9.1.4：不再报笔数——只说胜率，同格留作对照
            meta.setText("胜率 " + o.optInt("wr") + "%　同格 " + cell + " 作对照");
        } else {
            meta.setText("本格 " + o.optInt("d") + " 个交易日"
                    + "　SE ±" + Fmt.fmt(o.optJSONArray("s") == null ? 0 : maxSe(o), 2));
        }
    }

    static double maxSe(JSONObject o) {
        JSONArray s = o.optJSONArray("s");
        double m = 0;
        for (int i = 0; s != null && i < s.length(); i++) m = Math.max(m, s.optDouble(i, 0));
        return m;
    }

    static String fmtInt(int v) {
        return String.format("%,d", v);
    }

    /**
     * 9.2.1：六行全景表——每档同一套算法、只陈列不判断：
     * 第一行：窗口 · 挑中 T+k 均值 · 胜率/交易日
     * 第二行：同持有期的中位与 p90
     * 第三行：四档均值原值（数据全留）。
     */
    static void buildTable(Activity a, LinearLayout table, JSONObject cs, JSONArray keys) {
        for (int i = 0; i < keys.length(); i++) {
            String k = keys.optString(i);
            JSONObject o = cs.optJSONObject(k);
            if (o == null) continue;
            JSONArray e = o.optJSONArray("e");
            boolean empty = o.optInt("n") <= 0;
            boolean own = o.optInt("own", 0) == 1;
            int hld = o.optInt("hld", 4);
            int net = o.optInt("net", 0);
            int med = o.optInt("med", 0);
            int p90 = o.optInt("p90", 0);

            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, dp(a, 3), 0, dp(a, 3));

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);

            TextView lb = new TextView(a);
            lb.setText(labelOf(k, i));
            lb.setTextSize(9.5f);
            lb.setTextColor(Palette.TXT4);
            lb.setWidth(dp(a, 46));
            row.addView(lb);

            TextView hv = new TextView(a);
            hv.setTypeface(Typeface.MONOSPACE);
            hv.setTextSize(10f);
            hv.setText(empty ? "--" : HOLD[hld - 1] + " " + num(net));
            hv.setTextColor(empty ? Palette.TXT5 : col(net));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            hv.setLayoutParams(hlp);
            row.addView(hv);

            TextView tail = new TextView(a);
            tail.setTypeface(Typeface.MONOSPACE);
            tail.setTextSize(9.5f);
            tail.setPadding(dp(a, 6), 0, 0, 0);
            tail.setText(empty ? "" : (own ? o.optInt("wr") + "%"
                    : o.optInt("d") + "日"));
            tail.setTextColor(Palette.TXT5);
            row.addView(tail);

            box.addView(row);

            TextView mp = new TextView(a);
            mp.setTypeface(Typeface.MONOSPACE);
            mp.setTextSize(8.5f);
            mp.setTextColor(Palette.TXT5);
            mp.setPadding(dp(a, 46), 0, 0, 0);
            mp.setText(empty ? "" : "中位 " + num(med) + "　p90 " + num(p90));
            box.addView(mp);

            TextView four = new TextView(a);
            four.setTypeface(Typeface.MONOSPACE);
            four.setTextSize(8.5f);
            four.setTextColor(Palette.TXT5);
            four.setPadding(dp(a, 46), 0, 0, 0);
            StringBuilder sb = new StringBuilder();
            for (int h = 0; h < 4; h++) {
                double x = e == null ? 0 : e.optDouble(h, 0);
                sb.append(String.format("%9s", empty ? "--" : num(x)));
            }
            four.setText(sb.toString());
            box.addView(four);

            table.addView(box);
        }
    }

}
