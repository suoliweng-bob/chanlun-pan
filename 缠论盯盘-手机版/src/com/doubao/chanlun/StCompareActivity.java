package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** 选票快照的 2～3 只同表对比；只读，不重新计算等级或排序。 */
public class StCompareActivity extends Activity {
    final List<Data.Row> rows = new ArrayList<Data.Row>();
    LinearLayout root;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        WrSync.applyCache(this);
        getWindow().setBackgroundDrawable(new ColorDrawable(Palette.BG));
        try { rows.addAll(Data.rowsFromJson(Store.str(this, "scan_compare_json", "[]"))); } catch (Exception ignore) {}
        while (rows.size() > 3) rows.remove(rows.size() - 1);

        ScrollView sc = new ScrollView(this);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(24)); sc.addView(root);
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.btn(this, "‹ 返回", Palette.ACCENT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        head.addView(back);
        TextView title = new TextView(this); title.setText("选票对比 · " + rows.size() + " 只");
        title.setTextSize(17); title.setTextColor(Color.WHITE); title.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(title); root.addView(head);
        TextView clear = Ui.btn(this, "清空对比", Palette.WARN);
        clear.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Store.setStr(StCompareActivity.this, "scan_compare_json", "[]"); finish();
        }});
        root.addView(clear);

        if (rows.size() < 2) {
            TextView empty = Ui.tap(new TextView(this));
            empty.setText("至少选择 2 只才能对比。返回选票页，在卡片上点“对比”，最多选择 3 只。");
            empty.setTextSize(Ui.TS_BODY); empty.setTextColor(Palette.TXT2); empty.setPadding(0, dp(18), 0, 0);
            root.addView(empty); setContentView(sc); return;
        }
        TextView note = new TextView(this);
        note.setText("来自同一选票缓存快照，价格为该轮扫描值。左右滑动查看全部股票；点股票名进入详情。");
        note.setTextSize(Ui.TS_BODY); note.setTextColor(Palette.CODE); note.setPadding(0, dp(6), 0, dp(8));
        root.addView(note);

        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.setFillViewport(true);
        LinearLayout table = new LinearLayout(this); table.setOrientation(LinearLayout.VERTICAL); hs.addView(table);
        String[] names = new String[rows.size()];
        for (int i = 0; i < rows.size(); i++) names[i] = rows.get(i).name + "\n" + rows.get(i).code;
        addRow(table, "指标", names, true);
        addRow(table, "现价 / 涨幅", values(new Field() { public String get(Data.Row r) {
            return price(r.price) + "\n" + signed(r.chgp, 2); }}), false);
        addRow(table, "等级 / 五维", values(new Field() { public String get(Data.Row r) {
            return r.s5 == null ? "旧缓存无五维" : Grade.lbl(r.grade) + " · " + r.s5tot + "分\n" + Grade.brief(r); }}), false);
        addRow(table, "收缩期望", values(new Field() { public String get(Data.Row r) {
            return finite(r.eshrink) ? signed(r.eshrink, 2) : "-- 缺数据"; }}), false);
        addRow(table, "结构 / 买点", values(new Field() { public String get(Data.Row r) {
            return safe(r.t1) + " · " + safe(r.buy) + "\n结构分 " + r.score; }}), false);
        addRow(table, "ZG / ZD", values(new Field() { public String get(Data.Row r) {
            return "ZG " + price(r.zg) + "\nZD " + price(r.zd); }}), false);
        addRow(table, "距失效", values(new Field() { public String get(Data.Row r) { return signed(r.faildist, 1); }}), false);
        addRow(table, "板块", values(new Field() { public String get(Data.Row r) {
            return r.ind == null || r.ind.isEmpty() ? "板块未知" : r.ind + "\n" + signed(r.bchg, 2); }}), false);
        addRow(table, "精算状态", values(new Field() { public String get(Data.Row r) {
            if (r.scanStage != 1) return "未精算\n" + (r.scanIssue == null || r.scanIssue.isEmpty() ? "数据不完整" : r.scanIssue);
            return "已精算\n" + (r.m30 == null ? "30分钟状态未知" : r.m30); }}), false);
        addRow(table, "成交 / 换手", values(new Field() { public String get(Data.Row r) {
            return (r.amt > 0 ? Fmt.fmt(r.amt / 1e8, 2) + "亿" : "--") + "\n"
                    + (r.turn > 0 ? Fmt.fmt(r.turn, 1) + "%" : "--"); }}), false);
        addRow(table, "限级原因", values(new Field() { public String get(Data.Row r) {
            return r.gwhy == null || r.gwhy.isEmpty() ? "--" : r.gwhy; }}), false);
        root.addView(hs);
        TextView risk = new TextView(this); risk.setText("对比仅整理同一时点的规则与历史数据，不构成投资建议。");
        risk.setTextSize(Ui.TS_NOTE); risk.setTextColor(Palette.TXT5); risk.setPadding(0, dp(10), 0, 0); root.addView(risk);
        setContentView(sc);
    }

    interface Field { String get(Data.Row r); }
    String[] values(Field f) { String[] v = new String[rows.size()]; for (int i = 0; i < rows.size(); i++) v[i] = f.get(rows.get(i)); return v; }
    static boolean finite(double v) { return !Double.isNaN(v) && !Double.isInfinite(v); }
    static String price(double v) { return finite(v) && v > 0 ? Fmt.fmt(v, 2) : "--"; }
    static String signed(double v, int d) { return finite(v) ? (v > 0 ? "+" : "") + Fmt.fmt(v, d) + "%" : "--"; }
    static String safe(String s) { return s == null || s.isEmpty() ? "--" : s; }

    void addRow(LinearLayout table, String label, String[] values, boolean header) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(header ? Palette.HEADER : Palette.ROW);
        row.addView(cell(label, dp(92), header ? Palette.KEY : Palette.CODE, header));
        for (int i = 0; i < values.length; i++) {
            final int k = i;
            TextView v = cell(values[i], dp(154), header ? Palette.TXT0 : Palette.TXT1, header);
            if (header) v.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { startActivity(Router.detail(StCompareActivity.this, rows.get(k).code)); }
            });
            row.addView(v);
        }
        table.addView(row);
    }

    TextView cell(String text, int width, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(Ui.TS_BODY); v.setTextColor(color);
        v.setWidth(width); v.setMinHeight(dp(44)); v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(7), dp(6), dp(7), dp(6)); v.setMaxLines(5);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        return v;
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
