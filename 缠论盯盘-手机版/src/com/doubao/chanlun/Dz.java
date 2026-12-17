package com.doubao.chanlun;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 11.19.0：卡片骨架统一件。
 * 以前每张卡自己 setPadding / setBackground，四页内边距四个样。这里只留一个工厂：
 *   card() 给标准内边距 + 卡底 + 细描边；
 *   head() 给「标题左 + 右侧时间戳/统计」一行，标题粗白、右侧小灰、超长截断。
 * 换卡不改视觉，只把散在各处的 padding 收进来；后续页面的卡可以直接复用。
 */
public class Dz {

    /** 标准卡：内边距 12/10/12/11，卡底 CARD + 描边 LINE + 圆角 R_CARD */
    public static LinearLayout card(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 11));
        v.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, c));
        return v;
    }

    /** 标题行：左标题（15sp 粗白）+ 右小字（10.5sp 灰，可空），带 0dp~ 下间距 */
    public static LinearLayout head(Context c, String title, String right) {
        LinearLayout h = new LinearLayout(c);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(Ui.TS_H2);
        t.setTextColor(Palette.TXT1);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        h.addView(t);
        TextView r = new TextView(c);
        r.setText(right == null ? "" : right);
        r.setTextSize(Ui.TS_MICRO);
        r.setTextColor(Palette.TXT5);
        r.setMaxLines(1);
        r.setEllipsize(TextUtils.TruncateAt.END);
        r.setGravity(Gravity.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        r.setLayoutParams(lp);
        h.addView(r);
        return h;
    }

    /** 卡内小分隔（1px 线，上下 6dp），用来把「结论」和「注脚」隔开 */
    public static android.view.View rule(Context c) {
        android.view.View v = new android.view.View(c);
        v.setBackgroundColor(Palette.CELL_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1));
        lp.topMargin = Ui.dp(c, 6);
        lp.bottomMargin = Ui.dp(c, 6);
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * 11.19.1：骨架格。数据没到时不摆「未取到」一行字就完事——先给 5 个同形状的空格，
     * 尺寸跟真格子一致（名字/数值/次行三条，7dp/14dp/9dp），到数据后填进去，版面不跳。
     */
    public static void skeletonCells(Context c, LinearLayout row, int n) {
        for (int i = 0; i < n; i++) {
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setPadding(Ui.dp(c, 7), Ui.dp(c, 7), Ui.dp(c, 6), Ui.dp(c, 7));
            cell.setBackground(Ui.bg(Palette.ROW, Palette.LINE, Ui.R_BTN, c));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < n - 1) lp.rightMargin = Ui.dp(c, 5);
            cell.setLayoutParams(lp);
            int[] hs = {7, 14, 9};
            for (int k = 0; k < 3; k++) {
                android.view.View bar = new android.view.View(c);
                bar.setBackground(Ui.bg(Palette.CELL, Palette.CELL_LINE, 4, c));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        k == 1 ? Ui.dp(c, 34) : LinearLayout.LayoutParams.MATCH_PARENT,
                        Ui.dp(c, hs[k]));
                blp.topMargin = Ui.dp(c, k == 0 ? 0 : 4);
                bar.setLayoutParams(blp);
                cell.addView(bar);
            }
            row.addView(cell);
        }
    }

    /** 11.21.0：密排卡。资金页/板块页那种「一屏要塞七八组」的列表卡，内边距收到 10/8，
     *  底色调仍由调用方给（板块用 CARD、资金用 CARD2），描边圆角与标准卡一致。 */
    public static LinearLayout cardDense(Context c, int bg) {
        return cardDense(c, bg, Palette.LINE);
    }

    /** 同上，描边色可变：列表里「当前聚焦那一行」用蓝描边，其余细线 */
    public static LinearLayout cardDense(Context c, int bg, int stroke) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        v.setBackground(Ui.bg(bg, stroke, Ui.R_CARD, c));
        return v;
    }

    /** 11.21.0：入场淡入 160ms，delay 用来做 40ms 递进（卡片一个个亮起来，不是整屏闪）。
     *  只用于首屏挂载时；render 重画不调用，避免下拉刷新后满屏重闪。 */
    public static void fadeIn(android.view.View v, int delayMs) {
        try {
            v.setAlpha(0f);
            v.animate().alpha(1f).setStartDelay(delayMs).setDuration(160).start();
        } catch (Throwable ignore) { }
    }
}
