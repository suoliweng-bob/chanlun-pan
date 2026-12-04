package com.doubao.chanlun;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 9.0.0：样本窗口条——和「口径（6% 阈值 / 严格笔）」并列的第二个全局开关。
 * 选中哪一档，全站净期望、判定、体检、持有期、排序都按那一档的样本期取数。
 * 只做取值，不改规则；切完直接重建页面，避免半张卡还挂着旧窗口的数。
 */
public class WinBar {

    static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static View build(final Activity a) {
        Context c = a;
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(c, 3), 0, dp(c, 3));

        TextView t = new TextView(c);
        t.setText("样本窗 · " + Data.winName() + "（" + Data.WIN_DAY[Data.WIN] + "）▾");
        t.setTextSize(11.5f);
        t.setTextColor(Palette.ACCENT);
        t.setTypeface(null, Typeface.BOLD);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String[] items = new String[Data.WIN_NAME.length];
                for (int i = 0; i < items.length; i++)
                    items[i] = Data.WIN_NAME[i] + "（" + Data.WIN_DAY[i] + "）";
                new AlertDialog.Builder(a)
                        .setTitle("用多长的样本期算净期望")
                        .setSingleChoiceItems(items, Data.WIN, new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                if (which == Data.WIN) return;
                                Data.setWin(a, which);
                                a.recreate();   // 判定/体检/排序都建在 onCreate 里，整页重来最干净
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        row.addView(t);
        return row;
    }
}
