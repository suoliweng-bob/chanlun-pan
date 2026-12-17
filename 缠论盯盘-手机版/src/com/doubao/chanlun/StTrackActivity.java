package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 名单追踪（8.36.3 起改读本机 PickTrack 台账，不再依赖电脑面板 track.json）。
 *
 * 数据全部来自本机 prefs 的 pick_track_json：15:05 定稿落名单 → 次日 9:31 记开盘、判低开条件
 * → T+hold 收盘自动结算（扣 0.15%）。本页只做展示与状态分档，不重新取数计算。
 * 状态：待开盘 / 不买（高开超上限）/ 持有中 / 已结算。
 */
public class StTrackActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, UP = Palette.UP, DN = Palette.DOWN,
            BL = Palette.ACCENT, HD = Palette.CELL, OR = Palette.WARN;

    LinearLayout list;
    TextView status;
    LinearLayout caps;
    LinearLayout filterBox;
    int stFilter;               // 0 全部 1 待开盘 2 不买 3 已买 4 已结算
    String dayFilter = "";      // yyyy-MM-dd
    String tacFilter = "";      // 战法名
    final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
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
        TextView back = Ui.tap(new TextView(this));
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(BL);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView t = new TextView(this);
        t.setText("名单追踪");
        t.setTextSize(17);
        t.setTextColor(TX);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hd.addView(t);
        TextView rf = new TextView(this);
        rf.setText("刷新");
        rf.setTextSize(13);
        rf.setTextColor(BL);
        rf.setPadding(dp(8), dp(4), 0, dp(4));
        rf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refresh(); }
        });
        hd.addView(rf);
        outer.addView(hd);

        ScrollView sc = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(8), dp(12), dp(16));

        caps = Ui.caps(this, new String[][]{{"--", "名单日", ""}, {"--", "达线票", ""},
                {"--", "已结算", ""}, {"--", "笔均净", ""}});
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = 2;
        clp.bottomMargin = dp(6);
        caps.setLayoutParams(clp);
        body.addView(caps);

        TextView tbNote = mk(10, GY, false);
        // 8.39.1：原来写「另一套在另一份台账里」是双页时代的遗留——PickTrack 只有一份台账，两套笔共用
        tbNote.setText("台账只有一份（两套笔共用），当前显示「" + Data.biTag() + "」这套的战法名。　点这里切另一套 ›");
        tbNote.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Activity me = StTrackActivity.this;
                int d = Data.switchBiTarget(me);
                me.startActivity(Router.same(me, d, Router.K_TRACK));
                me.finish();
            }
        });
        tbNote.setPadding(0, dp(2), 0, dp(6));
        body.addView(tbNote);

        // 10.2.0：扫描台账入口——每天 15:05 自动扫描那一轮的存底（手动扫描不入账）
        TextView logEntry = mk(11, Palette.ACCENT, false);
        logEntry.setText("扫描台账 · 每天自动扫描存底 ›");
        logEntry.setPadding(0, 0, 0, dp(6));
        logEntry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.scanLog(StTrackActivity.this));
            }
        });
        body.addView(logEntry);

        status = mk(11, GY, false);
        status.setPadding(0, dp(4), 0, dp(2));
        body.addView(status);

        // FN-05：筛选条（日期 / 状态 / 战法），选项每次从台账现算，不另存一份名单
        filterBox = new LinearLayout(this);
        filterBox.setOrientation(LinearLayout.VERTICAL);
        filterBox.setPadding(0, dp(2), 0, dp(2));
        body.addView(filterBox);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(6), 0, 0);
        body.addView(list);

        sc.addView(body);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        renderAll();
    }

    /** 手动刷新：补记开盘/结算（后台线程），完成后重渲染 */
    void refresh() {
        status.setText("正在补记开盘与结算…");
        new Thread(new Runnable() {
            @Override public void run() {
                boolean bad = false;
                try { PickTrack.recordOpen(StTrackActivity.this); } catch (Throwable e) { bad = true; }
                try { PickTrack.settle(StTrackActivity.this); } catch (Throwable e) { bad = true; }
                final boolean f = bad;
                h.post(new Runnable() { @Override public void run() {
                    renderAll();
                    // 8.39.1：补记失败以前是静默吞掉，按钮像没反应；现在明确告诉用户这次没补成
                    if (f) status.setText("本次补记失败（多为取不到行情），台账未变动，稍后再点一次刷新。");
                } });
            }
        }).start();
    }

    void renderAll() {
        JSONArray a = PickTrack.load(this);
        list.removeAllViews();
        if (a.length() == 0) {
            filterBox.removeAllViews();
            status.setText("还没有可跟踪的记录");
            // 8.40.1：空态统一（原来只有顶部一行长句，列表区是空的）
            list.addView(States.blank(this, "还没有可跟踪的记录",
                    "等某个 15:05 定稿出了达线票，次日 9:31 自动记开盘、到期自动结算"));
            Ui.capSet(caps, 0, "0", 0);
            Ui.capSet(caps, 1, "0", 0);
            Ui.capSet(caps, 2, "0", 0);
            Ui.capSet(caps, 3, "--", 0);
            return;
        }

        buildFilters(a);

        int nDays = 0, nAll = 0, nDone = 0, nWin = 0, nTotal = 0;
        double sumRet = 0;
        java.util.List<Object[]> groups = new java.util.ArrayList<Object[]>();
        for (int i = a.length() - 1; i >= 0; i--) {          // 最新名单日排最上
            JSONObject d = a.optJSONObject(i);
            JSONArray ls = d == null ? null : d.optJSONArray("list");
            if (ls == null) continue;
            JSONArray keep = new JSONArray();
            for (int k = 0; k < ls.length(); k++) {
                JSONObject x = ls.optJSONObject(k);
                if (x == null) continue;
                nTotal++;
                if (!pass(d, x)) continue;
                keep.put(x);
            }
            if (keep.length() == 0) continue;
            groups.add(new Object[]{d, keep});
            nDays++;
            for (int k = 0; k < keep.length(); k++) {
                JSONObject x = keep.optJSONObject(k);
                if (x == null) continue;
                nAll++;
                if (x.has("ret")) {
                    nDone++;
                    double r = x.optDouble("ret", 0);
                    sumRet += r;
                    if (r > 0) nWin++;
                }
            }
        }
        // 8.39.7（T-05）：原来直接写 Palette.TXT2 / Palette.ACCENT / Palette.DOWN 魔法值，
        //   与本页顶部常量并存；统一走 Palette，改色才有一处生效
        Ui.capSet(caps, 0, String.valueOf(nDays), Palette.TXT2);
        Ui.capSet(caps, 1, String.valueOf(nAll), Palette.ACCENT);
        Ui.capSet(caps, 2, String.valueOf(nDone), Palette.DOWN);
        Ui.capSet(caps, 3, nDone > 0 ? signed(sumRet / nDone) + "%" : "--",
                nDone > 0 ? (sumRet >= 0 ? DN : UP) : GY);

        StringBuilder sb = new StringBuilder();
        sb.append("口径：T+1 开盘买、T+N 收盘卖、扣 0.15%；高开超上限记「不买」不计结算。");
        if (nDone > 0) sb.append("　已结算胜率 ").append(Fmt.fmt(nWin * 100.0 / nDone, 1))
                .append("%，笔均＝各笔净收益简单平均。");
        if (!dayFilter.isEmpty() || !tacFilter.isEmpty() || stFilter != 0) {
            sb.append("\n筛选后 ").append(nAll).append(" / ").append(nTotal)
                    .append(" 只，顶部四项与每日组都按筛选后统计。");
        }
        status.setText(sb.toString());

        if (groups.isEmpty()) {
            list.addView(States.blank(this, "当前筛选没有记录",
                    "换一个日期、状态或战法，或点上方「全部」恢复"));
            return;
        }
        for (int i = 0; i < groups.size(); i++) {
            list.addView(dayBlock((JSONObject) groups.get(i)[0], (JSONArray) groups.get(i)[1]));
        }
    }

    /** 筛选条：日期取最近 5 个名单日，战法取台账里出现过的名字；选中项变了就整页重画 */
    void buildFilters(JSONArray a) {
        filterBox.removeAllViews();
        java.util.List<String> days = new java.util.ArrayList<String>();
        java.util.List<String> tacs = new java.util.ArrayList<String>();
        int nDay = 0;
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject d = a.optJSONObject(i);
            JSONArray ls = d == null ? null : d.optJSONArray("list");
            if (ls == null || ls.length() == 0) continue;
            nDay++;
            String dy = d.optString("day", "");
            if (!dy.isEmpty() && !days.contains(dy) && days.size() < 5) days.add(dy);
            String t = d.optString("tac", "");
            if (!t.isEmpty() && !tacs.contains(t) && tacs.size() < 4) tacs.add(t);
        }
        if (!dayFilter.isEmpty() && !days.contains(dayFilter)) dayFilter = "";
        if (!tacFilter.isEmpty() && !tacs.contains(tacFilter)) tacFilter = "";

        LinearLayout r1 = chipRow();
        r1.addView(fchip("全部日 " + nDay, dayFilter.isEmpty(), new View.OnClickListener() {
            @Override public void onClick(View v) { dayFilter = ""; renderAll(); }
        }));
        for (final String dy : days) {
            r1.addView(fchip(dy.length() > 5 ? dy.substring(5) : dy, dy.equals(dayFilter),
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dayFilter = dy.equals(dayFilter) ? "" : dy;
                    renderAll();
                }
            }));
        }

        LinearLayout r2 = chipRow();
        String[] stName = {"全部态", "待开盘", "不买", "已买", "已结算"};
        for (int i = 0; i < stName.length; i++) {
            final int mode = i;
            r2.addView(fchip(stName[i], stFilter == mode, new View.OnClickListener() {
                @Override public void onClick(View v) { stFilter = mode; renderAll(); }
            }));
        }

        if (tacs.size() > 1) {
            LinearLayout r3 = chipRow();
            r3.addView(fchip("全部战法", tacFilter.isEmpty(), new View.OnClickListener() {
                @Override public void onClick(View v) { tacFilter = ""; renderAll(); }
            }));
            for (final String t : tacs) {
                r3.addView(fchip(t, t.equals(tacFilter), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        tacFilter = t.equals(tacFilter) ? "" : t;
                        renderAll();
                    }
                }));
            }
        }
    }

    /** 一行横向可滑的 chip 容器（日期/战法选项个数不固定，均分会被挤没） */
    LinearLayout chipRow() {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(2));
        s.addView(row, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        filterBox.addView(s);
        return row;
    }

    TextView fchip(String label, boolean on, View.OnClickListener l) {
        TextView b = Ui.chip(this, label, on, Palette.ACCENT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    /** 一条记录是否通过当前筛选；「已买」= 次日开盘记到了且没被判不买（持有中 + 已结算） */
    boolean pass(JSONObject d, JSONObject x) {
        if (!dayFilter.isEmpty() && !dayFilter.equals(d.optString("day", ""))) return false;
        if (!tacFilter.isEmpty() && !tacFilter.equals(d.optString("tac", ""))) return false;
        String st = stateOf(x);
        if (stFilter == 1 && !"待开盘".equals(st)) return false;
        if (stFilter == 2 && !"不买".equals(st)) return false;
        if (stFilter == 3 && x.optInt("okopen", 0) != 1) return false;
        if (stFilter == 4 && !"已结算".equals(st)) return false;
        return true;
    }

    View dayBlock(JSONObject d, JSONArray rs) {
        int n = rs.length();
        LinearLayout blk = new LinearLayout(this);
        blk.setOrientation(LinearLayout.VERTICAL);
        blk.setBackgroundColor(CARD);
        blk.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        blk.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = mk(15, TX, true);
        String tac = d.optString("tac", "");
        t.setText(dayWord(d.optString("day", "")) + (tac.isEmpty() ? "" : "  · " + tac));
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(t);
        // FN-05：每日组带样本数与笔均净收益，样本口径跟卡片一致（只算本组、只算已结算）
        int dDone = 0;
        double dSum = 0;
        for (int k = 0; k < n; k++) {
            JSONObject y = rs.optJSONObject(k);
            if (y != null && y.has("ret")) { dDone++; dSum += y.optDouble("ret", 0); }
        }
        TextView cnt = mk(11, GY, false);
        StringBuilder cn = new StringBuilder().append(n).append(" 只");
        if (dDone > 0) cn.append(" · 结算 ").append(dDone)
                .append(" 笔均 ").append(signed(dSum / dDone)).append("%");
        cnt.setText(cn.toString());
        head.addView(cnt);
        blk.addView(head);

        for (int k = 0; k < n; k++) {
            JSONObject x = rs.optJSONObject(k);
            if (x != null) blk.addView(row(x));
        }
        return blk;
    }

    View row(final JSONObject x) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));

        String st = stateOf(x);
        int stc = stateColor(st);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        String code = x.optString("code", "");
        // isDo = 确认可做并买入（次日 okopen=1）；待开盘/高开不买为 false
        boolean isDo = x.optInt("okopen", 0) == 1;
        TextView nm = mk(13, isDo ? TX : GY2, false);
        nm.setText(x.optString("name", "") + "  " + code);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        // 模型 J 第二意见：命中只画一个次级灰 ◎，与 isDo 独立、不参与任何判定
        if (ModelPick.markable(this, code)) {
            TextView mkm = mk(12, ModelPick.COL, false);
            mkm.setText("\u25ce");
            mkm.setPadding(dp(6), 0, 0, 0);
            l1.addView(mkm);
        }
        TextView stv = mk(12, stc, true);
        StringBuilder right = new StringBuilder(st);
        if (x.has("ret")) right.append("  ").append(signed(x.optDouble("ret", 0))).append("%");
        stv.setText(right.toString());
        l1.addView(stv);
        r.addView(l1);

        // 价格链：定稿收盘 → 次日开盘 → T+hold 卖出
        TextView meta = mk(11, GY2, false);
        StringBuilder m = new StringBuilder();
        double base = x.optDouble("base", 0);
        m.append("定稿 ").append(Fmt.fmt(base, 2));
        if (x.has("open")) m.append(" → 开盘 ").append(Fmt.fmt(x.optDouble("open", 0), 2));
        // 8.39.1：待开盘时把「开盘上限」写出来——原来只说「高开超上限不买」，却不给上限是多少
        else if (base > 0) {
            int oo = x.optInt("oo", -1);
            m.append(" · 开盘上限 ").append(oo < 0 ? "不限" : Fmt.fmt(base * (1 + oo / 100.0), 2));
        }
        m.append(" → T+").append(x.optInt("hold", 1));
        if (x.has("exit")) m.append(" 卖 ").append(Fmt.fmt(x.optDouble("exit", 0), 2));
        if ("不买".equals(st)) m.append("（高开超上限，未买）");
        meta.setText(m.toString());
        meta.setPadding(0, dp(2), 0, 0);
        r.addView(meta);

        View div = new View(this);
        div.setBackgroundColor(Palette.DIV);
        r.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));

        r.setClickable(true);
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StTrackActivity.this, x.optString("code", "")));
            }
        });
        return r;
    }

    String stateOf(JSONObject x) {
        if (!x.has("open")) return "待开盘";
        if (x.optInt("okopen", 1) == 0) return "不买";
        if (!x.has("ret")) return "持有中";
        return "已结算";
    }

    int stateColor(String st) {
        if ("待开盘".equals(st)) return GY;
        if ("不买".equals(st)) return OR;
        if ("持有中".equals(st)) return BL;
        return DN;
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v);
    }

    /** yyyy-MM-dd → MM-DD 周X */
    String dayWord(String ymd) {
        try {
            java.util.Date dt = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(ymd);
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(dt);
            String[] w = {"日", "一", "二", "三", "四", "五", "六"};
            return ymd.substring(5) + " 周" + w[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        } catch (Exception e) { return ymd; }
    }

    TextView mk(int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
