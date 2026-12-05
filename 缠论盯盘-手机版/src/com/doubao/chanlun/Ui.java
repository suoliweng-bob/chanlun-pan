package com.doubao.chanlun;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 界面小件统一：所有 chip/按钮都用 TextView 自绘，
 * 避免系统 Button 默认样式把文字裁掉（截图上“已破/在等/走强”和筛选按钮被切一半就是这个原因）。
 */
public class Ui {

    public static final int BG = Palette.BG;
    public static final int CARD = Palette.CARD;
    public static final int CARD_LINE = Palette.LINE;
    public static final int TXT = Palette.TXT0;
    public static final int TXT2 = Palette.TXT2;
    public static final int TXT3 = Palette.CODE;
    public static final int TXT4 = Palette.TXT5;
    public static final int ACCENT = Palette.ACCENT;
    public static final int UP = Palette.UP;
    public static final int DOWN = Palette.DOWN;
    public static final int WARN = Palette.WARN;
    public static final int KEY = Palette.KEY;
    public static final int STOP = Palette.STOP;   // 8.5.2 止损/停手改琥珀红，避免与可做金混淆

    // 8.40.1：间距 / 圆角 / 字号 token。之前 8/9/10/11/12 混着写，卡片内边距四页四个样
    public static final int SP1 = 4, SP2 = 8, SP3 = 12, SP4 = 16;
    public static final int R_CHIP = 8, R_BTN = 10, R_CARD = 12;
    public static final float TS_TITLE = 15f, TS_BODY = 12.8f, TS_NOTE = 11.5f, TS_TINY = 11f;

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 统一按钮底：深底 + 细描边，按下变亮（所有按钮走这一个） */
    public static android.graphics.drawable.Drawable btnBg(Context c) {
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, bg(Palette.EDGE, Palette.AXIS, 10, c));
        s.addState(new int[]{android.R.attr.state_selected}, bg(Palette.EDGE, Palette.ACCENT, 10, c));
        s.addState(new int[]{}, bg(Palette.BTN, Palette.LINE, 10, c));
        return s;
    }

    /** 统一弹窗底：实心深色，避免系统灰底把文字压糊 */
    public static final int DIALOG = Palette.CARD2;

    /** 圆角背景 */
    public static GradientDrawable bg(int color, int stroke, int radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    /**
     * 11.4.0：板块小字（池行 / 诊断卡 / 详情页顶部三处共用）。
     *
     * 纯文字不带底：蓝在《配色规范》里就是「可点入口」，灰底胶囊是筛选控件的语义，套在板块上
     * 会让人以为那是一排筛选器；金是「动手」，板块只是导航，更不许用。
     *
     * 名字一律取 board.json 的细分行业（Data.bkName）：三处同一套口径，也才和名单里的 bname 对得上。
     * 表缺失或这只票不在表里，才回退调用方给的 fallback（东财一级 ind / 申万 bname）；
     * 三个都没有返回 null，调用方不渲染——不给"板块未知"占位，池行已经够挤。
     */
    public static TextView bkChip(Context c, String code, String fallback, double bchg) {
        final String fCode = code == null ? "" : code.trim();
        String nm = Data.bkName(c, fCode);
        if (nm.isEmpty()) nm = fallback == null ? "" : fallback.trim();
        final String fNm = nm;
        if (fNm.isEmpty()) return null;
        final double fBchg = bchg;
        TextView t = new TextView(c);
        // 「›」是这套界面里「可点」的既有写法；纯蓝本身已经说明是入口，不用再加底色
        t.setText(fNm + "›");
        t.setTextSize(9.5f);
        t.setTextColor(Palette.ACCENT);
        t.setSingleLine(true);
        // 4 个字（≈38dp）+ 「›」刚好，超过就截——池行代码行只剩 50dp 余量，不能让它把成交额挤掉
        t.setMaxWidth(dp(c, 56));
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.LEFT);
        t.setIncludeFontPadding(false);
        // 触区靠 padding 撑到 ~20dp 高：字小但要能点中
        t.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        t.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                try {
                    android.content.Intent i = new android.content.Intent(v.getContext(), BlockActivity.class);
                    i.putExtra("bk", fNm);
                    i.putExtra("code", fCode);
                    i.putExtra("nm", fNm);
                    i.putExtra("bchg", fBchg);
                    v.getContext().startActivity(i);
                } catch (Throwable ignore) { }
            }
        });
        return t;
    }

    /** 筛选/排序 chip：选中实色，未选深底描边 */
    public static TextView chip(Context c, String label, boolean on, int onColor) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        t.setTextColor(on ? Palette.ON_LIGHT : TXT2);
        t.setPadding(dp(c, 8), 0, dp(c, 8), 0);
        t.setBackground(bg(on ? onColor : Palette.CHIP_BG, on ? onColor : Palette.CHIP_LINE, 8, c));
        return t;
    }

    /**
     * 9.10.19：诊断六段统一排法——详情页与弹层共用一份实现。
     * 段名 10pt 暗灰加粗、内容 12pt；反证段名橙、内容降一级；数据不全时内容整体转橙并可点（重算）。
     */
    public static LinearLayout diagBlocks(Context c, java.util.List<String[]> blocks,
                                          boolean warn, android.view.View.OnClickListener tap) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        if (blocks == null) return box;
        for (int i = 0; i < blocks.size(); i++) {
            String[] bk = blocks.get(i);
            boolean last = "反证".equals(bk[0]);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(c, i == 0 ? 0 : 9);
            row.setLayoutParams(rlp);
            TextView hd = new TextView(c);
            hd.setText(bk[0]);
            hd.setTextSize(10);
            hd.setTextColor(last ? Palette.WARN : Palette.TXT5);
            hd.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(hd);
            TextView vv = new TextView(c);
            vv.setText(Tint.of(bk[1]));
            vv.setTextSize(12);
            vv.setTextColor(warn ? Palette.WARN : (last ? Palette.TXT4 : Palette.TXT3));
            vv.setLineSpacing(dp(c, 3), 1f);
            if (tap != null) vv.setOnClickListener(tap);
            row.addView(vv);
            box.addView(row);
        }
        return box;
    }

    /** 一行均分的 chip 容器 */
    public static LinearLayout chipRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    public static LinearLayout.LayoutParams chipLp(Context c, float h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, h), 1);
        lp.rightMargin = dp(c, 6);
        return lp;
    }

    /** 主按钮：实色、圆角、字号大，替换系统灰按钮 */
    public static TextView primaryBtn(Context c, String label, int color) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setTextColor(color == Ui.DOWN ? Palette.ON_DOWN : Palette.ON_UP);
        t.setPadding(0, dp(c, 3), 0, dp(c, 3));
        t.setBackground(bg(color, 0, 10, c));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 46));
        t.setLayoutParams(lp);
        return t;
    }

    /** 卡片内小按钮（详情/存观察区/删除…），统一深底描边，32dp 高 */
    public static TextView btn(Context c, String label, int textColor) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setTextColor(textColor);
        t.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        t.setBackground(bg(Palette.CHIP_BG, Palette.CHIP_LINE, 8, c));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 32));
        lp.leftMargin = dp(c, 6);
        t.setLayoutParams(lp);
        return t;
    }

    /** 刷新 chip 选中态 */
    public static void chipState(TextView t, boolean on, int onColor) {
        Context c = t.getContext();
        t.setTextColor(on ? Palette.ON_LIGHT : TXT2);
        t.setBackground(bg(on ? onColor : Palette.CHIP_BG, on ? onColor : Palette.CHIP_LINE, 8, c));
    }

    /** 一行 4 个指标胶囊：上为数值、下为标签。it[i] = {值, 标签, 颜色(如 "Palette.DOWN"，可空)} */
    public static LinearLayout caps(Context c, String[][] it) {
        // 8.39.7：字符串色号只留给历史调用点，新代码一律走 int 重载（S-07）
        int[] col = new int[it.length];
        for (int i = 0; i < it.length; i++) {
            col[i] = it[i].length > 2 ? color(it[i][2], TXT) : TXT;
        }
        return caps(c, it, col);
    }

    /** 8.39.7：胶囊颜色用 int 常量（Palette.XXX），col 为 null 或 0 的项用默认正文色 */
    public static LinearLayout caps(Context c, String[][] it, int[] col) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < it.length; i++) {
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setPadding(dp(c, 2), dp(c, 6), dp(c, 2), dp(c, 6));
            box.setBackground(bg(Palette.CARD, Palette.EDGE, 9, c));
            TextView v = new TextView(c);
            v.setText(it[i][0]);
            v.setTextSize(14.5f);
            v.setTypeface(null, android.graphics.Typeface.BOLD);
            v.setGravity(Gravity.CENTER);
            v.setSingleLine(true);
            v.setIncludeFontPadding(false);
            int vc = col != null && i < col.length && col[i] != 0 ? col[i] : TXT;
            if (col == null) vc = color(it[i].length > 2 ? it[i][2] : "", TXT);
            v.setTextColor(vc);
            TextView l = new TextView(c);
            l.setText(it[i][1]);
            l.setTextSize(9.5f);
            l.setGravity(Gravity.CENTER);
            l.setSingleLine(true);
            l.setIncludeFontPadding(false);
            l.setTextColor(TXT4);
            l.setPadding(0, dp(c, 2), 0, 0);
            box.addView(v, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            box.addView(l, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            lp.rightMargin = dp(c, i == it.length - 1 ? 0 : 5);
            box.setLayoutParams(lp);
            row.addView(box);
        }
        return row;
    }

    /** 改某个胶囊的数值（颜色传 0 表示不变） */
    public static void capSet(LinearLayout row, int i, String v, int col) {
        if (row == null || i < 0 || i >= row.getChildCount()) return;
        LinearLayout box = (LinearLayout) row.getChildAt(i);
        if (box == null || box.getChildCount() == 0) return;
        TextView t = (TextView) box.getChildAt(0);
        t.setText(v);
        if (col != 0) t.setTextColor(col);
    }

    /** 11.10.2 颜色语义规范 R1/R2：一段文字一个语义一个色。
     *  一个 TextView 里混了多种语义时，用它逐段拼，别再整行 setTextColor。 */
    public static final int SPAN_EX = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;

    public static void sg(SpannableStringBuilder b, String s, int color) {
        if (b == null || s == null || s.length() == 0) return;
        int st = b.length();
        b.append(s);
        b.setSpan(new ForegroundColorSpan(color), st, b.length(), SPAN_EX);
    }

    static int color(String hex, int def) {        if (hex == null || hex.isEmpty()) return def;
        try { return (int) Long.parseLong(hex.replace("0x", "").replace("#", ""), 16); }
        catch (Throwable e) { return def; }
    }
}
