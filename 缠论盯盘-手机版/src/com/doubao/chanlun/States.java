package com.doubao.chanlun;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 8.40.1：空 / 加载 / 出错三态统一。
 * 之前各页各写一段灰字：字号 12 或 12.5、有没有缩进、有没有提示句都不一致。
 * 现在统一成一张居中卡片：主句一行到位的结论 + 一句「接下来怎么办」。
 */
class States {

    static LinearLayout box(Context c, int color, String title, String tip) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, Ui.SP4), Ui.dp(c, 18), Ui.dp(c, Ui.SP4), Ui.dp(c, 18));
        b.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, c));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(Ui.TS_BODY);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        b.addView(t);
        if (tip != null && !tip.isEmpty()) {
            TextView s = new TextView(c);
            s.setText(tip);
            s.setTextSize(Ui.TS_NOTE);
            s.setTextColor(Palette.TXT5);
            s.setGravity(Gravity.CENTER);
            s.setPadding(0, Ui.dp(c, Ui.SP2), 0, 0);
            b.addView(s);
        }
        return b;
    }

    /** 没数据：告诉人这是「空」不是「坏」 */
    static LinearLayout blank(Context c, String title, String tip) {
        return box(c, Palette.TXT2, title, tip);
    }

    /** 正在算：首次重算要 1~2 分钟，先说清楚，免得以为卡住 */
    static LinearLayout loading(Context c, String what) {
        return box(c, Palette.CODE, "正在" + what + "…", "首次计算约 1~2 分钟，可先退出此页");
    }

    /** 出错：把原因和下一步放在一起 */
    static LinearLayout fail(Context c, String why, String tip) {
        return box(c, Palette.STOP, "出错了：" + why, tip);
    }
}
