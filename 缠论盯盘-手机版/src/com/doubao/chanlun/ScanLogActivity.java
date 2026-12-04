package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 扫描台账（10.2.0）：按日回看每天 15:05 自动扫描那一轮扫到了什么。
 *
 * 数据全部来自本机 ScanLog（一天一条，手动扫描不入账），只读不重算：
 * 扫了多少只 / 可做几只 / 达线几只，以及当轮候选代码、等级、名称。
 * 「被扫到多次」只陈述事实，不代表更强，也不参与任何判定。
 */
public class ScanLogActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, BL = Palette.ACCENT, HD = Palette.CELL,
            OR = Palette.WARN;

    LinearLayout list;
    LinearLayout caps;
    TextView status;
    final java.util.Set<String> closed = new java.util.HashSet<String>();  // 收起的日期

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        WrSync.applyCache(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);

        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.HORIZONTAL);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        hd.setBackgroundColor(HD);
        hd.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(BL);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView t = new TextView(this);
        t.setText("扫描台账");
        t.setTextSize(17);
        t.setTextColor(TX);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hd.addView(t);
        outer.addView(hd);

        ScrollView sc = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(8), dp(12), dp(16));

        caps = Ui.caps(this, new String[][]{{"—", "记录天数", ""}, {"—", "可做", ""},
                {"—", "达线", ""}, {"—", "超额", ""}});
        body.addView(caps);

        TextView note = mk(10, GY, false);
        note.setText("一天一条：当天哪一轮扫描先跑成记哪一轮，自动/手动都算，重扫覆盖同一天。点日期展开当轮名单。");
        note.setPadding(0, dp(4), 0, dp(4));
        body.addView(note);

        status = mk(11, GY, false);
        status.setPadding(0, dp(2), 0, dp(4));
        body.addView(status);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);

        TextView foot = mk(10, GY2, false);
        foot.setText("口径：大盘/合格池/可做/超额为当日扫描当轮数；超额取该日名单已结算部分的平均净收益（含双边成本），未结算显示「—」。\n"
                + "台账只记录「扫到了什么」，不判断好坏；失败轮单独标出，不当作「本轮无票」。");
        foot.setPadding(0, dp(10), 0, dp(4));
        body.addView(foot);

        sc.addView(body);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        render();
    }

    void render() {
        JSONArray a = ScanLog.load(this);          // 升序，末尾最新
        list.removeAllViews();
        if (a.length() == 0) {
            status.setText("");
            list.addView(States.blank(this, "还没有扫描台账",
                    "当天第一次扫描跑完就会记一条（自动 15:05 或手动扫都算）。"));
            Ui.capSet(caps, 0, "0", 0);
            Ui.capSet(caps, 1, "—", 0);
            Ui.capSet(caps, 2, "—", 0);
            Ui.capSet(caps, 3, "—", 0);
            return;
        }
        JSONObject last = a.optJSONObject(a.length() - 1);
        boolean lastOk = last != null && last.optString("fail", "").isEmpty();
        Ui.capSet(caps, 0, String.valueOf(a.length()), Palette.TXT2);
        Ui.capSet(caps, 1, lastOk ? String.valueOf(last.optInt("nOk", 0)) : "失败", Palette.DOWN);
        Ui.capSet(caps, 2, lastOk ? String.valueOf(last.optInt("nRow", 0)) : "—", Palette.KEY);
        String lastNet = lastOk ? ScanLog.net(this, last.optString("day", "")) : "";
        Ui.capSet(caps, 3, lastNet.isEmpty() ? "—" : lastNet,
                lastNet.startsWith("-") ? Palette.UP : Palette.DOWN);
        status.setText("共 " + a.length() + " 天 · 最近 "
                + (last == null ? "" : last.optString("day", "") + " " + last.optString("t", "")));

        // 新进判定要按时间正序比前一天，先算好再倒序渲染
        java.util.Map<String, java.util.Set<String>> prevOf = new java.util.HashMap<String, java.util.Set<String>>();
        java.util.Set<String> prev = new java.util.HashSet<String>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject d = a.optJSONObject(i);
            if (d == null) continue;
            prevOf.put(d.optString("day"), new java.util.HashSet<String>(prev));
            java.util.Set<String> cur = codesOf(d);
            if (!cur.isEmpty()) prev = cur;
        }

        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject d = a.optJSONObject(i);
            if (d != null) list.addView(dayBlock(d, prevOf.get(d.optString("day"))));
        }
    }

    java.util.Set<String> codesOf(JSONObject d) {
        java.util.Set<String> s = new java.util.HashSet<String>();
        String cs = d.optString("codes", "");
        if (cs.isEmpty()) return s;
        for (String x : cs.split(",")) {
            int p = x.indexOf('|');
            if (p > 0) s.add(x.substring(0, p));
        }
        return s;
    }

    View dayBlock(final JSONObject d, java.util.Set<String> prev) {
        final String day = d.optString("day", "");
        String fail = d.optString("fail", "");
        LinearLayout blk = new LinearLayout(this);
        blk.setOrientation(LinearLayout.VERTICAL);
        blk.setBackgroundColor(CARD);
        blk.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        blk.setLayoutParams(lp);

        boolean isClosed = closed.contains(day);
        TextView h = mk(13, fail.isEmpty() ? TX : OR, true);
        StringBuilder sb = new StringBuilder();
        sb.append(dayWord(day)).append(" · ").append(d.optString("t", "--:--"));
        String src = d.optString("src", "");
        if (!src.isEmpty()) sb.append(" ").append(src);
        if (!fail.isEmpty()) {
            sb.append(" · 失败：").append(fail);
        } else {
            // 8.4.1 每日块口径：大盘 / 合格池 / 可做 / 超额
            sb.append(" · 大盘 ").append(d.optString("mkt", "—"));
            sb.append(" · 合格池 ").append(d.optInt("nPass", 0));
            sb.append(" · 可做 ").append(d.optInt("nOk", 0));
            String net = ScanLog.net(ScanLogActivity.this, day);
            sb.append(" · 超额 ").append(net.isEmpty() ? "—" : net);
        }
        sb.append(fail.isEmpty() ? (isClosed ? "    ▸ 展开" : "    ▾ 收起") : "");
        h.setText(sb.toString());
        h.setPadding(0, 0, 0, dp(2));
        if (!fail.isEmpty()) {
            blk.addView(h);
            return blk;                                  // 失败轮没有名单，不展开
        }
        h.setClickable(true);
        h.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (closed.contains(day)) closed.remove(day); else closed.add(day);
                render();
            }
        });
        blk.addView(h);

        if (!isClosed) blk.addView(rowsOf(d, prev));
        return blk;
    }

    View rowsOf(JSONObject d, java.util.Set<String> prev) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        String cs = d.optString("codes", "");
        if (cs.isEmpty()) {
            TextView e = mk(11, GY2, false);
            e.setText("这一轮没有留下名单");
            e.setPadding(0, dp(4), 0, dp(2));
            box.addView(e);
            return box;
        }
        String[] arr = cs.split(",");
        for (int i = 0; i < arr.length; i++) {
            String[] p = arr[i].split("\\|", -1);
            if (p.length < 2) continue;
            final String code = p[0];
            int g = 0;
            try { g = Integer.parseInt(p[1]); } catch (Exception ignore) { }
            String name = p.length > 2 ? p[2] : "";
            boolean fresh = prev != null && !prev.contains(code);

            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(5), 0, dp(5));

            TextView nm = mk(12.5f, g == 0 ? TX : GY, false);
            nm.setText((name.isEmpty() ? code : name + "  " + code));
            nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(nm);

            if (p.length > 3 && !p[3].isEmpty() && !"0.00".equals(p[3])) {
                TextView px = mk(11, Palette.TXT4, false);
                px.setText(p[3]);
                px.setPadding(0, 0, dp(8), 0);
                r.addView(px);
            }

            if (fresh) {
                TextView f = mk(10, Palette.ACCENT, false);
                f.setText("新进");
                f.setPadding(0, 0, dp(6), 0);
                r.addView(f);
            }
            TextView gv = mk(11, gradeColor(g), true);
            gv.setText(gradeName(g));
            r.addView(gv);

            r.setClickable(true);
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    startActivity(Router.detail(ScanLogActivity.this, Data.BID, code));
                }
            });
            box.addView(r);
        }
        return box;
    }

    static String gradeName(int g) {
        if (g == 0) return "可做";
        if (g == 1) return "相对最优";
        if (g == 2) return "观察";
        return "剔除";
    }

    static int gradeColor(int g) {
        if (g == 0) return Palette.DOWN;
        if (g == 1) return Palette.KEY;
        if (g == 2) return Palette.CODE;
        return Palette.STOP;
    }

    /** yyyy-MM-dd → MM-dd 周X */
    String dayWord(String ymd) {
        try {
            java.util.Date dt = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(ymd);
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(dt);
            String[] w = {"日", "一", "二", "三", "四", "五", "六"};
            return ymd.substring(5) + " 周" + w[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        } catch (Exception e) { return ymd; }
    }

    TextView mk(float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
