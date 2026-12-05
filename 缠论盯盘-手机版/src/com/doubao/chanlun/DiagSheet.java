package com.doubao.chanlun;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * 9.8.2：诊断的底部弹层。
 *
 * 为什么不是弹窗：AlertDialog 高度固定、六段要滚、关掉就丢位置，想看下一只还得重新点。
 * 这里半屏起、可拖到全屏，遮罩只盖一半，池子还在底下——换票的路径短，回来也不用重新滚。
 * 内容与详情页诊断卡同源（都走 Diagnose.of），只有渲染不同。
 */
public class DiagSheet {

    public static void show(final Activity a, final JSONObject o) {
        final Diagnose g = Diagnose.of(o);
        final Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        final int sh = a.getResources().getDisplayMetrics().heightPixels;
        final int half = (int) (sh * 0.56), full = (int) (sh * 0.92);
        final int[] cur = new int[]{half};

        LinearLayout rootBox = new LinearLayout(a);
        rootBox.setOrientation(LinearLayout.VERTICAL);

        // 点击遮罩关闭（只吃上半截的空白区）
        View mask = new View(a);
        mask.setBackgroundColor(Palette.MASK);
        mask.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        rootBox.addView(mask, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        final LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.CARD);
        float r = a.getResources().getDisplayMetrics().density * 14;
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, half));
        rootBox.addView(panel);

        // 手柄：拖一下切换半屏/全屏，再往下拖关闭
        LinearLayout grip = new LinearLayout(a);
        grip.setOrientation(LinearLayout.VERTICAL);
        grip.setGravity(Gravity.CENTER_HORIZONTAL);
        grip.setPadding(0, dp(a, 8), 0, dp(a, 4));
        View bar = new View(a);
        GradientDrawable bgb = new GradientDrawable();
        bgb.setColor(Palette.LINE);
        bgb.setCornerRadius(dp(a, 2));
        bar.setBackground(bgb);
        grip.addView(bar, new LinearLayout.LayoutParams(dp(a, 38), dp(a, 4)));
        final float[] dy0 = new float[]{0};
        grip.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { dy0[0] = e.getRawY(); return true; }
                if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dy = e.getRawY() - dy0[0];
                    if (dy > dp(a, 60)) {
                        if (cur[0] == full) { cur[0] = half; } else { d.dismiss(); return true; }
                    } else if (dy < -dp(a, 20)) {
                        cur[0] = full;
                    }
                    // 10.7.16：先判类型再改。父容器哪天换成别的布局，这里会静默失效而不是整页崩
                    android.view.ViewGroup.LayoutParams _p = panel.getLayoutParams();
                    if (_p instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) _p;
                        lp.height = cur[0];
                        panel.setLayoutParams(lp);
                    }
                    return true;
                }
                return true;
            }
        });
        panel.addView(grip);

        // 标题行
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(a, 16), 0, dp(a, 12), dp(a, 6));
        TextView title = new TextView(a);
        title.setText(Tint.of(o.optString("name", o.optString("code")) + "  " + o.optString("code")));
        title.setTextSize(13);
        title.setTextColor(Palette.TXT0);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(title);
        // 9.10.19：弹层里看完想看 K 线，原来得关掉再翻回池子点那只——多一步就是多一次找
        final TextView go = new TextView(a);
        go.setText("看 K 线 ›");
        go.setTextSize(11.5f);
        go.setTextColor(Palette.ACCENT);
        go.setPadding(dp(a, 8), dp(a, 3), dp(a, 8), dp(a, 3));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.clearChanged(a, o.optString("code", ""));
                android.content.Intent it = Router.detail(a, o.optString("code", ""));
                it.putExtra("code", o.optString("code", ""));
                d.dismiss();
                a.startActivity(it);
            }
        });
        head.addView(go);
        TextView close = new TextView(a);
        close.setText("✕");
        close.setTextSize(16);
        close.setTextColor(Palette.TXT5);
        close.setPadding(dp(a, 10), dp(a, 2), dp(a, 2), dp(a, 2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        head.addView(close);
        panel.addView(head);

        // 结论：全层最该被看见的一句
        TextView verdict = new TextView(a);
        verdict.setText(Tint.of(g.verdict));
        verdict.setTextSize(15);
        // 9.10.18：原来是金色。金＝动手，诊断结论着金等于替用户按下按钮——这是全池页同一条判决
        verdict.setTextColor(Palette.TXT2);
        verdict.setTypeface(null, android.graphics.Typeface.BOLD);
        verdict.setLineSpacing(dp(a, 2), 1f);
        verdict.setPadding(dp(a, 16), dp(a, 2), dp(a, 16), dp(a, 8));
        panel.addView(verdict);

        // 11.15.3：池行把均价 / 高低 / 振幅默认藏起来了，这里补一份。
        // 「关掉」不等于「看不到」——只是不在列表里占一行，要查的时候点「诊断 ›」还在。
        // 数字与池行同一口径（Diagnose 同一对象取的，不另算），缺值写「—」不整段消失。
        try {
            if (g.vwapT > 0 || g.vwapP > 0 || g.hi > 0) {
                Flow pf = new Flow(a);
                pf.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 6));
                if (g.vwapT > 0) {
                    addSeg(pf, "均 ", Palette.TXT5, false);
                    addSeg(pf, Fmt.fmt(g.vwapT, 2), Palette.TXT3, true);
                    if (g.vwapP > 0) {
                        addSeg(pf, (g.offDay() ? " · 前 " : " · 昨 ") + Fmt.fmt(g.vwapP, 2), Palette.TXT5, false);
                    }
                } else {
                    addSeg(pf, "均 —", Palette.TXT5, false);
                }
                if (g.hi > 0) {
                    addSeg(pf, "　高 ", Palette.TXT5, false);
                    addSeg(pf, Fmt.fmt(g.hi, 2), Palette.TXT3, true);
                    if (g.lo > 0) {
                        addSeg(pf, " 低 ", Palette.TXT5, false);
                        addSeg(pf, Fmt.fmt(g.lo, 2), Palette.TXT3, true);
                    }
                    double amp = g.amp();
                    if (amp > 0) {
                        addSeg(pf, "　幅 ", Palette.TXT5, false);
                        addSeg(pf, Fmt.fmt(amp, 1) + "%", amp >= 7 ? Palette.WARN : Palette.TXT4, amp >= 7);
                    }
                }
                panel.addView(pf);
            }
        } catch (Throwable ignore) { }   // 这三项是纯陈列，出错宁可少一行，不许弹层崩

        // 9.10.15：弹层也放持仓条——「扫」与「读」必须是同一套数，否则弹层里想清楚的事，回详情页对不上
        String hs = Store.holdSince(a, o.optString("code", ""));
        if (!hs.isEmpty()) {
            int hdn = Math.max(0, Store.daysSince(a, hs));
            double cost = Store.holdCost(a, o.optString("code", ""));
            double px = o.optDouble("price", 0);
            double stop = o.optDouble("stop", 0);
            int pos = Store.holdPos(a, o.optString("code", ""));
            java.util.List<String> segs = new java.util.ArrayList<String>();
            java.util.List<Integer> cols = new java.util.ArrayList<Integer>();
            segs.add("持仓 T+" + hdn);
            cols.add(Integer.valueOf(Palette.TXT0));
            if (pos > 0 && pos < 100) {
                segs.add(pos == 25 ? "底仓 25%" : pos == 50 ? "半仓 50%" : "重仓 75%");
                cols.add(Integer.valueOf(Palette.TXT2));
            }
            if (cost > 0) {
                segs.add("成本 " + Fmt.fmt(cost, 2));
                cols.add(Integer.valueOf(Palette.TXT2));
            }
            if (cost > 0 && px > 0) {
                double g0 = (px / cost - 1) * 100;
                segs.add("浮" + Num.pct(g0));
                cols.add(Integer.valueOf(Num.c(g0)));
            }
            if (stop > 0 && px > 0) {
                double dd = (px - stop) / px * 100;
                segs.add(dd >= 0 ? ("距止损 " + Fmt.fmt(dd, 1) + "%") : ("已破止损 " + Fmt.fmt(-dd, 1) + "%"));
                cols.add(Integer.valueOf(dd >= 0 ? Palette.TXT5 : Palette.STOP));
            }
            Flow hf = new Flow(a);
            GradientDrawable hbg = new GradientDrawable();
            hbg.setColor(Palette.CARD2);
            hbg.setCornerRadius(dp(a, 6));
            hf.setBackground(hbg);
            hf.setPadding(dp(a, 10), dp(a, 5), dp(a, 10), dp(a, 5));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.leftMargin = dp(a, 14);
            hlp.rightMargin = dp(a, 14);
            hlp.bottomMargin = dp(a, 8);
            hf.setLayoutParams(hlp);
            for (int i = 0; i < segs.size(); i++) {
                TextView t = new TextView(a);
                t.setText(i == 0 ? segs.get(i) : "· " + segs.get(i));
                t.setTextSize(12);
                t.setTextColor(cols.get(i).intValue());
                if (i == 0) t.setTypeface(null, android.graphics.Typeface.BOLD);
                // Flow 内部强转 LinearLayout.LayoutParams，不显式给会崩（9.10.9 踩过）
                t.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                hf.addView(t);
            }
            panel.addView(hf);
        }

        // 正文（六段，可滚）
        // 9.10.18：原来整块 12pt 一个颜色，六段判断糊成一段话。按段拆开，段名暗、内容亮、
        // 反证橙——读的时候能一眼跳到自己要查的那一节
        ScrollView sc = new ScrollView(a);
        LinearLayout sbox = Ui.diagBlocks(a, g.blocks, g.thin, null);
        sbox.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 20));
        if (g.blocks.isEmpty()) {
            TextView body = new TextView(a);
            body.setText(Tint.of(g.text));
            body.setTextSize(12);
            body.setTextColor(Palette.TXT3);
            body.setLineSpacing(dp(a, 3), 1f);
            sbox.addView(body);
        }
        sc.addView(sbox);
        panel.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        d.setContentView(rootBox);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Palette.CLEAR));
            w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.BOTTOM);
        }
        d.setCanceledOnTouchOutside(true);
        d.show();
    }

    static void addSeg(Flow f, String t, int color, boolean bold) {
        TextView v = new TextView(f.getContext());
        v.setText(t);
        v.setTextSize(12);
        v.setTextColor(color);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        try { v.setFontFeatureSettings("tnum"); } catch (Throwable ignore) { }
        // Flow 内部强转 LinearLayout.LayoutParams，不显式给会崩（9.10.9 踩过）
        v.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        f.addView(v);
    }

    static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }
}
