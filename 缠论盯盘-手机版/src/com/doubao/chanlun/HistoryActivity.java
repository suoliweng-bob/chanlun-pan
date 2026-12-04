package com.doubao.chanlun;

import android.app.Activity;
import android.content.Intent;
import android.widget.Button;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** 复盘：近 20 日全池快照 + 单票评分走势 */
public class HistoryActivity extends Activity {

    LinearLayout root;
    static final String SPARK = "\u2581\u2582\u2583\u2584\u2585\u2586\u2587\u2588";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(12), dp(8), dp(12), dp(16));
        ScrollView sc = new ScrollView(this);
        sc.addView(root);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Palette.BG);

        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setBackgroundColor(Palette.CELL);
        h.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = new TextView(this);
        back.setText("\u2039 \u8fd4\u56de");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        h.addView(back);
        TextView t = new TextView(this);
        t.setText("复盘");
        t.setTextSize(17);
        t.setTextColor(Palette.TXT0);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(t);
        TextView exp = new TextView(this);
        exp.setText("导出 CSV ›");
        exp.setTextSize(11);
        exp.setTextColor(Palette.ACCENT);
        exp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exportCsv(); }
        });
        h.addView(exp);
        outer.addView(h);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        build();
    }

    void build() {
        root.removeAllViews();

        cardTitle("近 20 日全池复盘（每日收盘口径）", Palette.ACCENT);
        LinearLayout box = panel();
        String snap = Store.snapOf(this);
        if (snap.isEmpty()) {
            kv(box, "暂无", "还没有存下快照，先点一次“深刷”", Palette.TXT5);
        } else {
            String[] rows = snap.split("\\|");
            for (int i = rows.length - 1; i >= 0; i--) {
                String[] p = rows[i].split(",");
                if (p.length < 5) continue;
                int avg = parseInt(p[1]), broke = parseInt(p[2]), ris = parseInt(p[3]), fall = parseInt(p[4]);
                String d = p[0].length() >= 10 ? p[0].substring(5) : p[0];
                StringBuilder bar = new StringBuilder();
                for (int k = 0; k < avg / 10; k++) bar.append("\u2588");
                kv(box, d, "均分 " + avg + "  " + bar + "   破位 " + broke + "   红" + ris + "/绿" + fall,
                        broke > 0 ? Palette.WARN : Palette.TXT2);
            }
        }
        root.addView(box);

        cardTitle("单票评分走势（近 20 日，左旧右新）", Palette.M30);
        LinearLayout box2 = panel();
        List<String[]> pool = Data.poolList(this);
        boolean any = false;
        for (String[] pr : pool) {
            String code = pr[0];
            String name = lookup(code);
            String h = Store.histOf(this, code);
            if (h.isEmpty()) continue;
            String[] rows = h.split("\\|");
            StringBuilder sp = new StringBuilder();
            int last = 0;
            for (String row : rows) {
                String[] p = row.split(",");
                int sc = p.length > 1 ? parseInt(p[1]) : 0;
                last = sc;
                int idx = Math.max(0, Math.min(7, sc / 13));
                sp.append(SPARK.charAt(idx));
            }
            any = true;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(4), 0, dp(4));
            TextView nm = new TextView(this);
            nm.setText(name);
            nm.setTextSize(12);
            nm.setTextColor(Palette.TXT0);
            nm.setSingleLine(true);
            nm.setLayoutParams(new LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT));
            r.addView(nm);
            TextView sv = new TextView(this);
            sv.setText(sp.toString());
            sv.setTextSize(15);
            sv.setTextColor(last >= 55 ? Palette.DOWN : last >= 40 ? Palette.KEY : Palette.CODE);
            sv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(sv);
            TextView lv = new TextView(this);
            lv.setText("" + last);
            lv.setTextSize(12);
            lv.setTextColor(Palette.TXT2);
            r.addView(lv);
            final String fc = code;
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = Router.detail(HistoryActivity.this, Data.BID, fc);
                    startActivity(i);
                }
            });
            box2.addView(r);
        }
        if (!any) kv(box2, "暂无", "还没有历史评分，连续开几天 App 后自动积累", Palette.TXT5);
        root.addView(box2);

        TextView tip = new TextView(this);
        tip.setText("说明：快照在每次深刷时写入当日（同日覆盖），单票评分按日记录，最多各留 20 个交易日。");
        tip.setTextSize(10);
        tip.setTextColor(Palette.CODE);
        tip.setPadding(0, dp(10), 0, 0);
        root.addView(tip);
    }

    /** 导出全池当日结构位为 CSV，走系统分享（微信/邮件/文件） */
    void exportCsv() {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray rows = j.optJSONArray("rows");
            if (rows == null || rows.length() == 0) { return; }
            StringBuilder b = new StringBuilder("代码,名称,状态,现价,涨跌%,换手%,支撑1,压力1,失效清ZD,加仓ZG,目标,评分,买点,卖点,30分,信号\n");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.getJSONObject(i);
                if (o.has("err")) continue;
                JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
                b.append(o.optString("code")).append(',')
                 .append(q(o.optString("name"))).append(',')
                 .append(o.optString("status")).append(',')
                 .append(Fmt.fmt(o.optDouble("price"), 2)).append(',')
                 .append(Fmt.fmt(o.optDouble("chgp"), 2)).append(',')
                 .append(Fmt.fmt(o.optDouble("turn"), 2)).append(',')
                 .append(su != null && su.length() > 0 ? Fmt.fmt(su.optDouble(0), 2) : "").append(',')
                 .append(re != null && re.length() > 0 ? Fmt.fmt(re.optDouble(0), 2) : "").append(',')
                 .append(Fmt.fmt(o.optDouble("zd"), 2)).append(',')
                 .append(Fmt.fmt(o.optDouble("zg"), 2)).append(',')
                 .append(Fmt.fmt(o.optDouble("target"), 2)).append(',')
                 .append(o.optInt("score")).append(',')
                 .append(q(o.optString("buy"))).append(',')
                 .append(q(o.optString("sell"))).append(',')
                 .append(q(o.optString("buy30"))).append(',')
                 .append(q(o.optString("reso2"))).append('\n');
            }
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "缠论盯盘结构位 " + Fmt.now().substring(0, 10));
            send.putExtra(Intent.EXTRA_TEXT, b.toString());
            startActivity(Intent.createChooser(send, "导出 CSV"));
        } catch (Exception ignore) { }
    }

    String q(String s) { return s == null ? "" : s.replace(",", "，"); }

    String lookup(String code) {
        try {
            JSONObject n = new JSONObject(Store.names(this));
            String v = n.optString(code, "");
            return v.isEmpty() || v.equals(code) ? code : v;
        } catch (Exception e) { return code; }
    }

    void kv(LinearLayout p, String k, String v, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(3), 0, dp(3));
        TextView kk = new TextView(this);
        kk.setText(k);
        kk.setTextSize(Ui.TS_BODY);
        kk.setTextColor(Palette.CODE);
        kk.setLayoutParams(new LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(kk);
        TextView vv = new TextView(this);
        vv.setText(v);
        vv.setTextSize(12);
        vv.setTextColor(color);
        vv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(vv);
        p.addView(r);
    }

    LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Palette.CARD2);
        g.setCornerRadius(dp(10));
        g.setStroke(1, Palette.EDGE_SOFT);
        p.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        p.setLayoutParams(lp);
        return p;
    }

    void cardTitle(String t, int color) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(Ui.TS_BODY);
        tv.setTextColor(color);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(12), 0, dp(4));
        root.addView(tv);
    }

    int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
