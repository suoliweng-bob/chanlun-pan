package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;

/**
 * 11.11.1：龙虎榜页（独立入口）。
 *
 * 为什么单开一页：详情页卡片只有 1.5% 的票能看到（76/5194），用户点十只九只半是空的，
 * 等于「有功能但看不见」。这一页把当日上榜的票全列出来，从「碰运气」变成「主动看」。
 *
 * 判的仍是席位不是人：机构专用 / 股通专用 是交易所给的名字，其余营业部是合并口径，
 * 页面顶部必须常驻这句，不能只写在详情页卡片里。
 */
public class LhbActivity extends Activity {

    static final int BY_NET = 0, BY_TOP = 1, BY_KIND = 2;
    int sort = BY_NET;
    LinearLayout list;
    final TextView[] chips = new TextView[3];

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Lhb.load(this);

        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(Palette.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(24));
        sc.addView(root);

        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.HORIZONTAL);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(4), dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView ti = new TextView(this);
        ti.setText("龙虎榜 · 席位性质");
        ti.setTextSize(15);
        ti.setTypeface(null, Typeface.BOLD);
        ti.setTextColor(Palette.TXT0);
        hd.addView(ti);
        root.addView(hd);

        TextView sub = new TextView(this);
        if (!Lhb.ok()) {
            sub.setText("包内没有 lhb.json（产线未跑或当日不入包），本页无数据");
        } else {
            sub.setText(Lhb.date() + " 盘后 · " + Lhb.n() + " 只上榜 · 席位名来自交易所");
        }
        sub.setTextSize(10.5f);
        sub.setTextColor(Palette.TXT5);
        sub.setPadding(0, dp(2), 0, dp(6));
        root.addView(sub);

        LinearLayout cr = new LinearLayout(this);
        cr.setOrientation(LinearLayout.HORIZONTAL);
        cr.setPadding(0, dp(2), 0, dp(6));
        String[] cn = {"净额", "单席占比", "性质"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            TextView c = new TextView(this);
            c.setText(cn[i]);
            c.setTextSize(11);
            c.setPadding(dp(10), dp(5), dp(10), dp(5));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    sort = k;
                    paintChips();
                    buildList();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            chips[i] = c;
            cr.addView(c);
        }
        root.addView(cr);

        TextView note = new TextView(this);
        note.setText("「游资/大户」是营业部合并口径，不指认具体主体；散户无专用席位、私募走机构专用，两者判不出。金额为买侧/卖侧净额，席位表是当日口径。");
        note.setTextSize(10.5f);
        note.setTextColor(Palette.TXT5);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, 0, 0, dp(8));
        root.addView(note);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        setContentView(sc);
        paintChips();
        buildList();
    }

    void paintChips() {
        for (int i = 0; i < chips.length; i++) {
            TextView c = chips[i];
            if (c == null) continue;
            boolean on = i == sort;
            c.setTextColor(on ? Palette.ACCENT : Palette.TXT3);
            c.setBackground(Ui.bg(on ? Palette.ACCENT_20 : Palette.CARD,
                    on ? Palette.ACCENT_53 : Palette.LINE, Ui.R_CHIP, this));
        }
    }

    void buildList() {
        if (list == null) return;
        list.removeAllViews();
        if (!Lhb.ok()) return;
        ArrayList<String> cs = Lhb.codes();
        Collections.sort(cs, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                Lhb.F x = Lhb.of(a), y = Lhb.of(b);
                if (x == null || y == null) return 0;
                if (sort == BY_TOP) {
                    double p = (x.top1 < 0 ? -1 : x.top1), q = (y.top1 < 0 ? -1 : y.top1);
                    int r = Double.compare(q, p);
                    if (r != 0) return r;
                } else if (sort == BY_KIND) {
                    int r = Double.compare(lead(y), lead(x));
                    if (r != 0) return r;
                }
                return Double.compare(Math.abs(y.net), Math.abs(x.net));
            }
        });
        for (int i = 0; i < cs.size(); i++) list.addView(row(cs.get(i), Lhb.of(cs.get(i))));
    }

    /** 主导方净额：谁最大谁主导，排序时用它把「游资主导」的排前面 */
    static double lead(Lhb.F f) {
        return Math.max(f.brk, Math.max(f.org, f.north));
    }

    View row(final String code, final Lhb.F f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        box.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CARD, this));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(5);
        box.setLayoutParams(blp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(f.nm == null || f.nm.isEmpty() ? code : f.nm);
        nm.setTextSize(13);
        nm.setTypeface(null, Typeface.BOLD);
        nm.setTextColor(Palette.TXT0);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);
        TextView cd = new TextView(this);
        cd.setText(code);
        cd.setTextSize(10.5f);
        cd.setTextColor(Palette.TXT5);
        cd.setPadding(0, 0, dp(8), 0);
        r1.addView(cd);
        TextView ch = new TextView(this);
        ch.setText(Num.pct(f.chg));
        ch.setTextSize(13);
        ch.setTypeface(null, Typeface.BOLD);
        ch.setTextColor(Num.c(f.chg));
        r1.addView(ch);
        box.addView(r1);

        TextView vd = new TextView(this);
        vd.setText(Lhb.verdict(f));
        vd.setTextSize(11);
        vd.setTextColor(Palette.TXT2);
        vd.setSingleLine(true);
        vd.setPadding(0, dp(2), 0, 0);
        box.addView(vd);

        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        Ui.sg(sb, "买 ", Palette.TXT5);
        Ui.sg(sb, "机 " + Num.amtSigned(f.org / 1e4) + "  ", Palette.TXT1);
        Ui.sg(sb, "北 " + Num.amtSigned(f.north / 1e4) + "  ", Palette.TXT1);
        Ui.sg(sb, "游 " + Num.amtSigned(f.brk / 1e4), Palette.TXT1);
        TextView t = new TextView(this);
        t.setText(sb);
        t.setTextSize(10.5f);
        t.setPadding(0, dp(2), 0, 0);
        box.addView(t);

        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(LhbActivity.this, StDetailActivity.class)
                        .putExtra("code", code));
            }
        });
        return box;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
