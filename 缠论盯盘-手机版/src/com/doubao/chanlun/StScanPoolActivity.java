package com.doubao.chanlun;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 扫描观察区：把扫出来的票按日期存下来，之后只看“扫出后有没有走出来”。
 * 每次进入拉一次批量行情（1 个请求），对比：扫出价 → 现价、现价 vs ZD/ZG。
 */
public class StScanPoolActivity extends Activity {

    android.widget.ListView listBox;
    RowAdapter adapter;
    TextView status;
    LinearLayout caps;
    TextView emptyBtn;
    LinearLayout outer;
    LinearLayout sugBox;
    String[][] items = new String[0][];
    String query = "";


    @Override protected void onCreate(Bundle b) {
        Crash.note("全池扫描");
        super.onCreate(b);
        WrSync.applyCache(this);   // 8.11.0：先对齐口径
        getWindow().setBackgroundDrawable(new ColorDrawable(Palette.BG));

        // 10.7.29：滚动容器从 ScrollView 换成 ListView——只有 ListView 会真正回收行 View
        android.widget.ListView lv = new android.widget.ListView(this);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setBackgroundColor(Palette.BG);
        lv.setClipToPadding(false);
        lv.setPadding(dp(12), dp(10), dp(12), dp(20));
        outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(2), dp(10), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        TextView title = new TextView(this);
        title.setText("观察区 · " + Data.biShort());
        title.setTextSize(16);
        title.setTextColor(Color.WHITE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        title.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final android.app.Activity me = StScanPoolActivity.this;
                int d = Data.switchBiTarget(me);
                me.startActivity(Router.same(me, d, Router.K_SCANPOOL));
                me.finish();
            }
        });
        head.addView(back);
        head.addView(title);
        outer.addView(head);

        TextView tip = new TextView(this);
        tip.setText("每天扫出来的票自动存进来，按日期往回翻：今天一组，历史一天一组，点日期展开。"
                + "只观察——点卡片看详情，长按可删。不动主池，不做别的。");
        tip.setTextSize(11);
        tip.setTextColor(Palette.CODE);
        tip.setPadding(0, dp(8), 0, dp(8));
        outer.addView(tip);

        // 今日扫描那一轮的一行摘要 + 台账入口（自动/手动都算，台账一天一条）
        JSONObject tl = ScanLog.today(this);
        TextView logLine = new TextView(this);
        if (tl != null && tl.optString("fail", "").isEmpty()) {
            logLine.setText("今日 " + tl.optString("t", "--:--") + " " + tl.optString("src", "")
                    + "扫描 · 合格池 " + tl.optInt("nPass", 0) + " · 可做 " + tl.optInt("nOk", 0)
                    + " · 达线 " + tl.optInt("nRow", 0) + "    扫描台账 ›");
            logLine.setTextColor(Palette.TXT2);
        } else if (tl != null) {
            logLine.setText("今日扫描未完成（" + tl.optString("fail", "") + "）    扫描台账 ›");
            logLine.setTextColor(Palette.WARN);
        } else {
            logLine.setText("今日还没有扫描记录（15:05 自动或手动扫一次才有）    扫描台账 ›");
            logLine.setTextColor(Palette.TXT5);
        }
        logLine.setTextSize(11);
        logLine.setPadding(0, 0, 0, dp(8));
        logLine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.scanLog(StScanPoolActivity.this));
            }
        });
        outer.addView(logLine);

        status = new TextView(this);
        status.setTextSize(Ui.TS_BODY);
        status.setTextColor(Palette.TXT2);
        status.setPadding(0, dp(2), 0, dp(8));
        outer.addView(status);
        caps = Ui.caps(this, new String[][]{{"--", "在池", ""}, {"--", "今日上破", ""},
                {"--", "今日下破", ""}, {"--", "最危险距ZD", ""}});
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(2);
        clp.bottomMargin = dp(6);
        caps.setLayoutParams(clp);
        outer.addView(caps);

        listBox = lv;
        adapter = new RowAdapter();
        lv.addHeaderView(outer, null, false);   // 顶部说明、口径胶囊、状态行跟着列表一起滚，但不参与回收
        lv.setAdapter(adapter);

        setContentView(lv);
        load();
    }

    @Override protected void onResume() {
        super.onResume();
        try {
            int[] hy = Store.scanHygiene(this);
            if (hy[0] + hy[1] > 0)
                android.widget.Toast.makeText(this, "已自动归档 " + (hy[0] + hy[1]) + " 条（超期 " + hy[0] + " / 超量 " + hy[1] + "）",
                        android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) { }
        load();
        try { refreshSug(); } catch (Throwable ignore) { }
        new Thread(new Runnable() {
            @Override public void run() {
                try { ScanLearn.run(StScanPoolActivity.this); } catch (Throwable ignore) { }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { refreshSug(); } catch (Throwable ignore) { }
                    }
                });
            }
        }).start();
    }

    /** 建议条：采用 / 忽略 两个按钮，采用后才写入生效参数 */
    void refreshSug() {
        if (sugBox == null) return;
        sugBox.removeAllViews();
        try {
            final JSONObject p = Opt.pending(this);
            if (p == null) return;
            boolean learn = "learn".equals(p.optString("kind"));
            String tag = learn ? "回收学习" : p.optString("tag", "中性");
            int col = learn ? Palette.KEY : ("偏强".equals(tag) ? Palette.DOWN : ("偏弱".equals(tag) ? Palette.WARN : Palette.TXT3));
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Palette.SECTION);
            bg.setCornerRadius(dp(6));
            bg.setStroke(dp(1), Palette.SHEET_EDGE);
            card.setBackgroundDrawable(bg);
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            card.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView t = new TextView(this);
            t.setText((learn ? "学习建议 · 回收学习   " : "条件建议 · " + tag + "   ") + Opt.line(p));
            t.setTextSize(Ui.TS_BODY);
            t.setTextColor(col);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(t);

            TextView w = new TextView(this);
            w.setText(p.optString("why", "") + "\n当前生效：" + Opt.curLine(this));
            w.setTextSize(10.5f);
            w.setTextColor(Palette.CODE);
            w.setPadding(0, dp(3), 0, dp(6));
            card.addView(w);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView ok = new TextView(this);
            ok.setText("采用");
            ok.setTextSize(Ui.TS_BODY);
            ok.setTextColor(Palette.BG);
            GradientDrawable okb = new GradientDrawable();
            okb.setColor(Palette.DOWN);
            okb.setCornerRadius(dp(14));
            ok.setBackgroundDrawable(okb);
            ok.setPadding(dp(16), dp(5), dp(16), dp(5));
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Opt.accept(StScanPoolActivity.this);
                    toast("已采用：" + Opt.curLine(StScanPoolActivity.this) + "\n下次扫描/自动候选按这个跑");
                    refreshSug();
                }
            });
            TextView no = new TextView(this);
            no.setText("忽略");
            no.setTextSize(Ui.TS_BODY);
            no.setTextColor(Palette.CODE);
            no.setPadding(dp(16), dp(5), dp(8), dp(5));
            no.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Opt.ignore(StScanPoolActivity.this);
                    toast("已忽略，保持现在的条件（今天不再提示）");
                    refreshSug();
                    refreshSug();
                }
            });
            row.addView(ok);
            row.addView(no);
            card.addView(row);
            sugBox.addView(card);
        } catch (Throwable ignore) { }
    }

    void toast(String s) {
        try { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) { }
    }

    void load() {
        String raw = Store.scanPool(this).trim();
        if (raw.isEmpty()) {
            items = new String[0][];
            render();
            status.setText("观察区是空的。去选票页扫一次，把想跟的存进来（带日期和当时的点位）。");
            if (emptyBtn == null) {
                emptyBtn = Ui.primaryBtn(this, "去全市场选票 ›", Palette.ACCENT);
                emptyBtn.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
                emptyBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        startActivity(Router.scan(StScanPoolActivity.this));
                    }
                });
                outer.addView(emptyBtn);
            }
            return;
        }
        String[] lines = raw.split("\n");
        List<String[]> keep = new ArrayList<String[]>();
        java.util.ArrayList<String> qids = new java.util.ArrayList<String>();
        for (String ln : lines) {
            String[] p = ln.trim().split("\\|");
            if (p.length < 6) continue;
            keep.add(p);
            qids.add(Data.mkt(p[0]) + p[0]);
        }
        items = keep.toArray(new String[0][]);
        final java.util.ArrayList<String> fids = qids;
        status.setText("更新现价中…");
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.Map<String, String[]> quotes = new java.util.HashMap<String, String[]>();
                try {
                    String t = Data.qtGet(fids);   // 10.7.11：分片，全池不再因 URL 过长整批为空
                    for (String line : t.split(";")) {
                        line = line.trim();
                        if (!line.startsWith("v_")) continue;
                        int eq = line.indexOf('=');
                        if (eq < 0) continue;
                        String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                        if (f.length > 34) quotes.put(line.substring(2, eq), f);
                    }
                } catch (Exception ignore) { }
                java.util.Map<String, String[]> bm = new java.util.HashMap<String, String[]>();
                try {
                    org.json.JSONObject bc = Store.boards(StScanPoolActivity.this);
                    for (int i = 0; i < keep.size() && i < 40; i++) {
                        String cd = keep.get(i)[0];
                        String v = bc.optString(cd, "");
                        String[] bd = null;
                        long ts = 0;
                        if (v.contains("|")) {
                            String[] tt = v.split("\\|", -1);
                            if (tt.length >= 2 && !tt[0].isEmpty()) bd = new String[]{tt[0], tt[1]};
                            if (tt.length >= 3) ts = (long) num(tt[2]);
                        }
                        if (bd == null || System.currentTimeMillis() - ts > 1800000L) {
                            try {
                                String[] fresh = Data.boardOf(cd);
                                if (fresh != null && !fresh[0].isEmpty()) {
                                    bd = fresh;
                                    Store.setBoard(StScanPoolActivity.this, cd, fresh[0] + "|" + fresh[1] + "|" + System.currentTimeMillis());
                                }
                            } catch (Throwable ignore) { }
                        }
                        if (bd != null) bm.put(cd, bd);
                    }
                } catch (Throwable ignore) { }
                if (!bm.isEmpty()) boardMap = bm;
                final java.util.Map<String, String[]> qq = quotes;
                runOnUiThread(new Runnable() {
                    @Override public void run() { render(qq); }
                });
            }
        }).start();
    }

    void render() { render(new java.util.HashMap<String, String[]>()); }

    java.util.Map<String, String[]> boardMap = new java.util.HashMap<String, String[]>();

    final java.util.Map<String, Double> lastNow = new java.util.HashMap<String, Double>();
    int statusFilter = 0;   // 0 全部 1 已破 2 在等 3 走强
    String dayFilter = "";  // 只看某天（MM-dd），空=全部
    java.util.Set<String> dclosed = new java.util.HashSet<String>();  // 收起的日期组
    LinearLayout dRow;      // 日期条
    java.util.List<TextView> spChips = new ArrayList<TextView>();

    /** 一键清掉“现价已跌破 ZD”的失效信号（先确认，不会动主池） */
    void cleanBroken() {
        final List<String> kill = new ArrayList<String>();
        final List<String> names = new ArrayList<String>();
        for (int i = 0; i < items.length; i++) {
            String[] p = items[i];
            if (p.length < 6) continue;
            Double nv = lastNow.get(p[0]);
            double zd = num(p[5]);
            if (nv != null && zd > 0 && nv.doubleValue() < zd) {
                kill.add(p[0]);
                names.add(p.length > 2 ? p[2] : p[0]);
            }
        }
        if (kill.isEmpty()) {
            android.widget.Toast.makeText(this, lastNow.isEmpty() ? "还没取到现价，先等它刷新一下" : "没有已破 ZD 的票，都很干净",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清掉已破失效位的 " + kill.size() + " 只")
                .setMessage(String.join("、", names) + "\n\n这些票现价已经在 ZD 之下，信号作废；从观察区删掉，主池不受影响。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        for (int i = 0; i < kill.size(); i++) Store.scanRemove(StScanPoolActivity.this, kill.get(i));
                        load();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    TextView stChip(String name, final int m) {
        TextView b = Ui.chip(this, name, statusFilter == m, Palette.ACCENT);
        b.setTag(String.valueOf(m));
        b.setLayoutParams(Ui.chipLp(this, 34));
        spChips.add(b);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                statusFilter = m;
                for (int i = 0; i < spChips.size(); i++) {
                    TextView bb = spChips.get(i);
                    Ui.chipState(bb, bb.getTag() != null && Integer.parseInt(String.valueOf(bb.getTag())) == statusFilter, Palette.ACCENT);
                }
                if (cachedQuotes.isEmpty()) load(); else render(cachedQuotes);
            }
        });
        return b;
    }


    /** 复用最近一次行情，切筛选不用重新请求 */
    java.util.Map<String, String[]> cachedQuotes = new java.util.HashMap<String, String[]>();

    java.util.Map<String, String[]> lastNow2Quotes() { return cachedQuotes; }

    /** 状态简写：破/强/等/旧，历史行里用 */
    String shortTag(String tag) {
        if (tag.contains("破")) return "破";
        if (tag.contains("走强")) return "强";
        if (tag.contains("旧")) return "旧";
        if (tag.contains("未动")) return "平";
        return "等";
    }

    /** 把历史压成 “11-20等 · 11-24破 · 11-25破” 一行，最多 4 条 */
    String briefHist(String hist) {
        java.util.List<String> ls = new ArrayList<String>();
        for (String ln : hist.split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split("\\|", -1);
            if (p.length < 3) continue;
            ls.add(p[0].substring(5) + p[2]);
        }
        StringBuilder sb = new StringBuilder();
        int start = Math.max(0, ls.size() - 4);
        for (int i = start; i < ls.size(); i++) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(ls.get(i));
        }
        return sb.toString();
    }

    // ——— FN-04：变更提示（状态切换 / 中枢位移 / 行情陈旧）———
    // 三条判据全部来自页面已有的东西：扫描历史、卡片里回写的当前中枢、行情数组的 f[30]。
    // 不额外发请求、不重算等级，也不把「非当日价」当成风险结论——只说明这张卡用的是哪个时点的价。

    /** 行情时点：腾讯/东财/中证三路都已统一成 yyyyMMddHHmmss，截成 MM-dd HH:mm */
    String quoteStamp(String[] f) {
        if (f == null || f.length <= 30 || f[30] == null) return "";
        String t = f[30].trim();
        if (t.length() < 12) return "";
        return t.substring(4, 6) + "-" + t.substring(6, 8) + " "
                + t.substring(8, 10) + ":" + t.substring(10, 12);
    }

    /**
     * 这个价有多新。只认三种情况，其余返回空串（收盘后拿到 15:00 的价是正常的，不算陈旧）：
     * 无时点 / 非当日的价 / 盘中超过 30 分钟没更新。
     */
    String staleNote(String[] f) {
        String qd = f != null && f.length > 30 && f[30] != null ? f[30].trim() : "";
        if (qd.length() < 12) return "行情无时点";
        String today = Fmt.now().substring(0, 10).replace("-", "");
        String stamp = quoteStamp(f);
        if (!qd.startsWith(today)) return "行情停在 " + stamp + "（非当日）";
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            int wd = c.get(java.util.Calendar.DAY_OF_WEEK);
            int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
            boolean session = wd >= 2 && wd <= 6
                    && ((m >= 9 * 60 + 25 && m <= 11 * 60 + 35) || (m >= 12 * 60 + 55 && m <= 15 * 60 + 5));
            if (!session) return "";
            int qm = Integer.parseInt(qd.substring(8, 10)) * 60 + Integer.parseInt(qd.substring(10, 12));
            if (m - qm >= 30) return "行情 " + stamp + " 后未更新";
        } catch (Throwable ignore) { }
        return "";
    }

    /** 最近两条扫描状态不一样才算“切换”；同状态不报，避免每张卡都喊变更 */
    String histTurn(String hist) {
        String prev = "", last = "";
        for (String ln : hist.split("\n")) {
            String[] q = ln.trim().split("\\|", -1);
            if (q.length < 3) continue;
            prev = last;
            last = q[2];
        }
        if (last.isEmpty() || prev.isEmpty() || prev.equals(last)) return "";
        if ("破".equals(last)) return "新转破";
        if ("强".equals(last)) return "新转强";
        if ("旧".equals(last)) return "转旧";
        return "回中枢";
    }

    /** 后台深刷回写的当前中枢 vs 扫出时的中枢，位移超过 0.5% 才算变化 */
    String hubMove(double zd0, double zg0, double zd1, double zg1) {
        double a = zd0 > 0 && zd1 > 0 ? (zd1 / zd0 - 1) * 100 : 0;
        double b = zg0 > 0 && zg1 > 0 ? (zg1 / zg0 - 1) * 100 : 0;
        if (Math.abs(a) < 0.5 && Math.abs(b) < 0.5) return "";
        if (a >= 0.5 && b >= 0.5) return "中枢上移";
        if (a <= -0.5 && b <= -0.5) return "中枢下移";
        return "中枢变化";
    }

    /** 阶段：0 已破 1 走强 2 在等 3 旧信号（用每日历史里的最新状态判断） */
    int stageOf(String[] p) {
        String h = Store.scanHist(this, p[0]).trim();
        String last = "";
        for (String ln : h.split("\n")) {
            String[] q = ln.split("\\|", -1);
            if (q.length >= 3) last = q[2];
        }
        if ("破".equals(last)) return 0;
        if ("强".equals(last)) return 1;
        if ("旧".equals(last)) return 3;
        return 2;
    }

    /** 已连续破位几天（从历史末尾往前数） */
    int brokeDays(String[] p) {
        String h = Store.scanHist(this, p[0]).trim();
        int n = 0;
        String[] ls = h.split("\n");
        for (int i = ls.length - 1; i >= 0; i--) {
            String[] q = ls[i].trim().split("\\|", -1);
            if (q.length < 3) continue;
            if ("破".equals(q[2])) n++;
            else break;
        }
        return n;
    }

    /** 风险度：现价距 ZD 的百分比（越小越危险）；无价/无 ZD → 999 排最后 */
    double riskOf(String[] p, java.util.Map<String, String[]> qs) {
        if (p == null || p.length < 6) return 999;
        String[] f = qs.get(Data.mkt(p[0]) + p[0]);
        double now = f != null ? num(f[3]) : 0, zd = num(p[5]);
        if (now <= 0 || zd <= 0) return 999;
        return (now / zd - 1) * 100;
    }

    /** 中枢位置条：颜色看现价落在 ZD~ZG 的哪一段 */
    android.view.View posBar(double zd, double zg, double now) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(5));
        blp.topMargin = dp(5);
        blp.bottomMargin = dp(2);
        bar.setLayoutParams(blp);

        if (zd <= 0 || zg <= zd || now <= 0) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Palette.TILE);
            g.setCornerRadius(dp(3));
            bar.setBackground(g);
            return bar;
        }
        double pos = (now - zd) / (zg - zd);
        int tint;
        String side;
        if (now < zd) { pos = 0; tint = Palette.UP; side = "下破"; }
        else if (now > zg) { pos = 1; tint = Palette.DOWN; side = "上破"; }
        else { tint = Palette.ACCENT; side = "中枢内"; }
        if (pos < 0.02) pos = 0.02;
        if (pos > 0.98) pos = 0.98;

        GradientDrawable g0 = new GradientDrawable();
        g0.setColor(Palette.TILE);
        g0.setCornerRadius(dp(3));
        bar.setBackground(g0);

        android.view.View left = new android.view.View(this);
        GradientDrawable gl = new GradientDrawable();
        gl.setColor(tint);
        gl.setCornerRadius(dp(3));
        left.setBackground(gl);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, dp(5), (float) pos));
        bar.addView(left);

        android.view.View right = new android.view.View(this);
        right.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), (float) (1 - pos)));
        bar.addView(right);
        return bar;
    }

    String arrow(double old, double now) {
        if (old <= 0 || now <= 0) return "";
        double d = (now / old - 1) * 100;
        if (Math.abs(d) < 0.5) return "=" ;
        return (d > 0 ? " ↑" : " ↓") + Fmt.fmt(Math.abs(d), 1) + "%";
    }

    boolean matches(String[] p) {
        if (query == null || query.isEmpty()) return true;
        String code = p.length > 0 ? p[0] : "", name = p.length > 2 ? p[2] : "";
        return code.toLowerCase(java.util.Locale.CHINA).contains(query)
                || name.toLowerCase(java.util.Locale.CHINA).contains(query);
    }

    // ---------------- 10.7.29：第 7 项的彻底方案 ----------------
    // 旧做法：命中多少条就建多少张卡（每张 8~12 个 View），全部 addView，一屏之外也全部 measure/layout。
    // 观察区到一两百条就明显卡；10.7.28 只做了「先画 30 张」的补丁，治标不治本。
    // 这里换成平台自带 ListView + BaseAdapter：活着的只有「一屏 + 几行」的 View，滚动时复用同一批，
    // 只改文字和可见性，不再新建、不再 addView。不引 androidx——本工程只对 android.jar 编译。

    static class Row {
        int type;                   // 0 日期头 / 1 票卡 / 2 空提示
        String text;
        boolean closed;
        String gday;
        String name, code, tag, l2, l3, lb, l4, hist, hitTxt;
        int tagColor, lbColor, l4Color;
        boolean inPool, hasL4, hasHist, hasHit;
        double bzd, bzg, bnow;
        java.util.List<String> chg;
        java.util.List<Integer> chgC;
    }

    final java.util.List<Row> rows = new ArrayList<Row>();

    static class Holder {
        LinearLayout card, top, bar, bt;
        TextView nm, ip, tg, l2, l3, lb, l4, lc, lh, lk, del, det;
    }

    class RowAdapter extends android.widget.BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 3; }
        @Override public int getItemViewType(int i) { return rows.get(i).type; }
        @Override public boolean isEnabled(int i) { return false; }
        @Override public View getView(int i, View cv, android.view.ViewGroup parent) {
            Row r = rows.get(i);
            if (r.type == 0) {
                TextView tv = (cv instanceof TextView) ? (TextView) cv : rowText(0);
                tv.setText(r.text);
                final String gd = r.gday;
                final boolean cl = r.closed;
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (cl) dclosed.remove(gd); else dclosed.add(gd);
                        render(cachedQuotes);
                    }
                });
                return tv;
            }
            if (r.type == 2) {
                TextView tv = (cv instanceof TextView) ? (TextView) cv : rowText(2);
                tv.setText(r.text);
                return tv;
            }
            Object tag = cv == null ? null : cv.getTag();
            Holder h;
            if (tag instanceof Holder) { h = (Holder) tag; }
            else {
                h = makeCard();
                cv = h.card;
                cv.setTag(h);
            }
            bind(h, r);
            return cv;
        }
    }

    /** 日期头 / 空提示：两种都是纯文本，单独一套，避免和卡片抢复用池 */
    TextView rowText(int type) {
        TextView t = new TextView(this);
        if (type == 0) {
            t.setTextSize(Ui.TS_BODY);
            t.setTextColor(Palette.TXT3);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            t.setPadding(dp(2), dp(12), dp(6), dp(4));
        } else {
            t.setTextSize(Ui.TS_BODY);
            t.setTextColor(Palette.CODE);
            t.setPadding(0, dp(14), 0, dp(8));
        }
        t.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        t.setBackgroundColor(Palette.BG);
        return t;
    }

    /** 卡片骨架建一次，之后只改内容。子 View 数量固定，隐藏的行用 GONE，不 addView/removeAllViews */
    Holder makeCard() {
        Holder h = new Holder();
        h.card = new LinearLayout(this);
        h.card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Palette.CARD);
        gd.setCornerRadius(dp(10));
        gd.setStroke(dp(1), Palette.EDGE);
        h.card.setBackground(gd);
        h.card.setPadding(dp(9), dp(7), dp(9), dp(7));
        android.widget.AbsListView.LayoutParams clp = new android.widget.AbsListView.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        h.card.setLayoutParams(clp);

        h.top = new LinearLayout(this);
        h.top.setOrientation(LinearLayout.HORIZONTAL);
        h.top.setGravity(Gravity.CENTER_VERTICAL);
        h.ip = new TextView(this);
        h.ip.setText("已入池");
        h.ip.setTextSize(10.5f);
        h.ip.setTextColor(Palette.DOWN);
        h.ip.setPadding(0, 0, dp(6), 0);
        h.ip.setVisibility(View.GONE);
        h.nm = new TextView(this);
        h.nm.setTextSize(14);
        h.nm.setTextColor(Color.WHITE);
        h.nm.setTypeface(null, android.graphics.Typeface.BOLD);
        h.nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.tg = new TextView(this);
        h.tg.setTextSize(Ui.TS_BODY);
        h.top.addView(h.ip);
        h.top.addView(h.nm);
        h.top.addView(h.tg);
        h.card.addView(h.top);

        h.l2 = new TextView(this);
        h.l2.setTextSize(11);
        h.l2.setTextColor(Palette.TXT2);
        h.l2.setPadding(0, dp(3), 0, 0);
        h.card.addView(h.l2);

        h.l3 = new TextView(this);
        h.l3.setTextSize(Ui.TS_BODY);
        h.l3.setTextColor(Palette.CODE);
        h.card.addView(h.l3);

        h.lb = new TextView(this);
        h.lb.setTextSize(12f);
        h.lb.setPadding(0, dp(2), 0, 0);
        h.card.addView(h.lb);

        h.l4 = new TextView(this);
        h.l4.setTextSize(Ui.TS_BODY);
        h.l4.setVisibility(View.GONE);
        h.card.addView(h.l4);

        h.bar = new LinearLayout(this);
        h.bar.setOrientation(LinearLayout.VERTICAL);
        h.card.addView(h.bar);

        h.lc = new TextView(this);
        h.lc.setTextSize(12f);
        h.lc.setPadding(0, dp(3), 0, dp(1));
        h.lc.setClickable(true);
        h.lc.setVisibility(View.GONE);
        h.card.addView(h.lc);

        h.lh = new TextView(this);
        h.lh.setTextSize(12f);
        h.lh.setTextColor(Palette.CODE);
        h.lh.setPadding(0, dp(2), 0, dp(2));
        h.lh.setVisibility(View.GONE);
        h.card.addView(h.lh);

        h.lk = new TextView(this);
        h.lk.setTextSize(12f);
        h.lk.setTextColor(Palette.TXT5);
        h.lk.setPadding(0, dp(1), 0, dp(1));
        h.lk.setVisibility(View.GONE);
        h.card.addView(h.lk);

        h.bt = new LinearLayout(this);
        h.bt.setOrientation(LinearLayout.HORIZONTAL);
        h.bt.setGravity(Gravity.END);
        h.del = Ui.btn(this, "删除", Palette.STOP);
        h.det = Ui.btn(this, "详情", Palette.TXT2);
        h.bt.addView(h.del);
        h.bt.addView(h.det);
        h.card.addView(h.bt);
        return h;
    }

    void bind(final Holder h, final Row r) {
        final String code = r.code;
        h.nm.setText(r.name + "  " + r.code);
        h.ip.setVisibility(r.inPool ? View.VISIBLE : View.GONE);
        h.tg.setText(r.tag);
        h.tg.setTextColor(r.tagColor);
        h.l2.setText(r.l2);
        h.l3.setText(r.l3);
        if (r.lb == null || r.lb.isEmpty()) h.lb.setVisibility(View.GONE);
        else { h.lb.setVisibility(View.VISIBLE); h.lb.setText(r.lb); h.lb.setTextColor(r.lbColor); }
        if (r.hasL4) {
            h.l4.setVisibility(View.VISIBLE);
            h.l4.setText(r.l4);
            h.l4.setTextColor(r.l4Color);
        } else h.l4.setVisibility(View.GONE);
        h.bar.removeAllViews();
        h.bar.addView(posBar(r.bzd, r.bzg, r.bnow));
        if (r.chg != null && !r.chg.isEmpty()) {
            SpannableStringBuilder cs = new SpannableStringBuilder();
            cs.append("变更 ");
            cs.setSpan(new ForegroundColorSpan(Palette.TXT5), 0, cs.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            for (int ci = 0; ci < r.chg.size(); ci++) {
                if (ci > 0) {
                    int sp0 = cs.length();
                    cs.append(" ｜ ");
                    cs.setSpan(new ForegroundColorSpan(Palette.TXT5), sp0, cs.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                int cp0 = cs.length();
                cs.append(r.chg.get(ci));
                cs.setSpan(new ForegroundColorSpan(r.chgC.get(ci).intValue()), cp0, cs.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            cs.append("  ›");
            cs.setSpan(new ForegroundColorSpan(Palette.ACCENT), cs.length() - 1, cs.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            h.lc.setText(cs);
            h.lc.setVisibility(View.VISIBLE);
        } else h.lc.setVisibility(View.GONE);
        if (r.hasHist) { h.lh.setVisibility(View.VISIBLE); h.lh.setText(r.hist); }
        else h.lh.setVisibility(View.GONE);
        if (r.hasHit) { h.lk.setVisibility(View.VISIBLE); h.lk.setText(r.hitTxt); }
        else h.lk.setVisibility(View.GONE);
        h.lc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StScanPoolActivity.this, Data.BID, code));
            }
        });
        h.del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(StScanPoolActivity.this)
                        .setTitle("从观察区删除")
                        .setMessage(r.name + " " + r.code + "？")
                        .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                Store.scanRemove(StScanPoolActivity.this, r.code);
                                load();
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        });
        h.det.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StScanPoolActivity.this, Data.BID, code));
            }
        });
    }

    void render(java.util.Map<String, String[]> quotes) {
        cachedQuotes = quotes;
        rows.clear();
        if (items.length == 0) {
            status.setText("观察区是空的。去选票页扫一次，把想跟的存进来（带日期和当时的点位）。");
            if (emptyBtn == null) {
                emptyBtn = Ui.primaryBtn(this, "去全市场选票 ›", Palette.ACCENT);
                emptyBtn.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
                emptyBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        startActivity(Router.scan(StScanPoolActivity.this));
                    }
                });
                outer.addView(emptyBtn);
            }
            adapter.notifyDataSetChanged();
            return;
        }
        int broke = 0, up = 0, gone = 0, pricedAll = 0;
        double sumAll = 0;
        String today = Fmt.now().substring(0, 10);
        try { fillDays(); } catch (Throwable ignore) { }

        final java.util.Map<String, String[]> qs = quotes;
        int cUp = 0, cDn = 0; double cWorst = 999;
        for (String[] x : items) {
            if (x.length < 7) continue;
            String[] xf = quotes.get(Data.mkt(x[0]) + x[0]);
            double xn = xf != null && xf.length > 3 ? num(xf[3]) : 0;
            double xzd = num(x[5]), xzg = num(x[6]);
            if (xn <= 0) continue;
            if (xzg > 0 && xn > xzg) cUp++;
            if (xzd > 0 && xn < xzd) cDn++;
            if (xzd > 0) { double rr = (xn / xzd - 1) * 100; if (rr < cWorst) cWorst = rr; }
        }
        Ui.capSet(caps, 0, String.valueOf(items.length), Palette.TXT2);
        Ui.capSet(caps, 1, String.valueOf(cUp), Palette.DOWN);
        Ui.capSet(caps, 2, String.valueOf(cDn), Palette.UP);
        Ui.capSet(caps, 3, cWorst >= 999 ? "--" : Fmt.fmt(cWorst, 1) + "%",
                cWorst < 3 ? Palette.WARN : (cWorst >= 999 ? Palette.TXT5 : Palette.TXT2));
        List<Integer> order = new ArrayList<Integer>();
        for (int t = 0; t < items.length; t++) order.add(Integer.valueOf(t));
        java.util.Collections.sort(order, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                String[] pa = items[a.intValue()], pb = items[b.intValue()];
                String dt1 = pa.length > 1 ? pa[1] : "", dt2 = pb.length > 1 ? pb[1] : "";
                if (!dt1.equals(dt2)) return dt2.compareTo(dt1);
                int ka = stageOf(pa), kb2 = stageOf(pb);
                if (ka != kb2) return ka - kb2;
                if (ka == 0) {
                    int bd1 = brokeDays(pa), bd2 = brokeDays(pb);
                    if (bd1 != bd2) return bd2 - bd1;
                }
                return Double.compare(riskOf(pa, qs), riskOf(pb, qs));
            }
        });
        String lastDay = "";
        int shown = 0;
        java.util.LinkedHashMap<String, String> histWrites = new java.util.LinkedHashMap<String, String>();
        for (int oi = 0; oi < order.size(); oi++) {
            int i = order.get(oi).intValue();
            final String[] p = items[i];
            if (!matches(p)) continue;
            String gdate = p.length > 1 ? p[1] : "";
            final String gday = dayOf(gdate);
            if (!dayFilter.isEmpty() && !dayFilter.equals(gday)) continue;
            if (!gday.equals(lastDay)) {
                lastDay = gday;
                int cnt = 0, bcnt = 0, ucnt = 0, priced = 0;
                double sum = 0;
                for (String[] x : items) {
                    if (x.length < 2 || !matches(x)) continue;
                    String xd = x[1];
                    String xday = dayOf(xd);
                    if (!xday.equals(gday)) continue;
                    cnt++;
                    double xp = num(x[3]);
                    String[] xf = quotes.get(Data.mkt(x[0]) + x[0]);
                    double xn = xf != null && xf.length > 3 ? num(xf[3]) : 0;
                    double xzd = x.length > 5 ? num(x[5]) : 0, xzg = x.length > 6 ? num(x[6]) : 0;
                    if (xn > 0 && xp > 0) { sum += (xn / xp - 1) * 100; priced++; }
                    if (xn > 0 && xzd > 0 && xn < xzd) bcnt++;
                    else if (xn > 0 && xzg > 0 && xn > xzg) ucnt++;
                }
                boolean closedH = dclosed.contains(gday);
                StringBuilder hd = new StringBuilder();
                hd.append(gdate.startsWith(today) ? "今天 · " : "历史 · ");
                hd.append("更早".equals(gday) ? "更早扫出" : gday + " " + wkOf(gday));
                hd.append(" · ").append(cnt).append(" 只");
                if (priced > 0) hd.append(" · 均 ").append(sum / priced >= 0 ? "+" : "")
                        .append(Fmt.fmt(sum / priced, 2)).append("%");
                if (ucnt > 0) hd.append(" · 强 ").append(ucnt);
                if (bcnt > 0) hd.append(" · 破 ").append(bcnt);
                hd.append(closedH ? "    ▾ 展开" : "    ▴ 收起");
                Row hr = new Row();
                hr.type = 0;
                hr.gday = gday;
                hr.closed = closedH;
                hr.text = hd.toString();
                rows.add(hr);
            }
            if (dclosed.contains(gday)) continue;
            String code = p[0], date = p[1], name0 = p.length > 2 ? p[2] : code;
            final String name = (p.length > 9 && "auto".equals(p[9])) ? name0 + " ·自动" : name0;
            double p0 = num(p[3]), zd = p.length > 5 ? num(p[5]) : 0, zg = p.length > 6 ? num(p[6]) : 0;
            String buy = p.length > 4 ? p[4] : "";
            String[] f = quotes.get(Data.mkt(code) + code);
            double now = f != null ? num(f[3]) : 0;
            if (now > 0) lastNow.put(code, Double.valueOf(now));
            double chgP = f != null ? num(f[32]) : 0;
            long age = days(date, today);

            String tag; int tagColor;
            if (now > 0 && zd > 0 && now < zd) { tag = "已破 ZD·失效"; tagColor = Palette.UP; broke++; }
            else if (now > 0 && zg > 0 && now > zg) { tag = "站上 ZG·走强"; tagColor = Palette.DOWN; up++; }
            else if (age >= 7) { tag = age + "天未动"; tagColor = Palette.CODE; }
            else { tag = "等信号"; tagColor = Palette.CODE; }
            if (age > 10) { tag = age + "天·旧信号"; tagColor = Palette.CODE; gone++; }

            // 状态轨迹：同一天只更新不重复记。10.7.29 起不再逐行写 prefs，先攒着，最后一笔提交
            if (now > 0) histWrites.put(code, Store.histMerged(Store.scanHist(this, code),
                    Fmt.fmt(now, 2), shortTag(tag)));
            if (now > 0 && p0 > 0) { sumAll += (now / p0 - 1) * 100; pricedAll++; }
            shown++;

            Row r = new Row();
            r.type = 1;
            r.code = code;
            r.name = name;
            r.inPool = Store.find(this, code) != null;
            r.tag = tag;
            r.tagColor = tagColor;
            double vsBase = p0 > 0 && now > 0 ? (now / p0 - 1) * 100 : 0;
            r.l2 = "扫出 " + date.substring(5) + " ｜ 扫出价 " + Fmt.fmt(p0, 2)
                    + " ｜ 现价 " + (now > 0 ? Fmt.fmt(now, 2) + "  (" + (vsBase >= 0 ? "+" : "") + Fmt.fmt(vsBase, 2) + "% vs扫出)" : "取价失败")
                    + (now > 0 ? "  当日 " + (chgP >= 0 ? "+" : "") + Fmt.fmt(chgP, 2) + "%" : "");
            StringBuilder sb = new StringBuilder("买点 ").append(buy.isEmpty() ? "--" : buy);
            if (zd > 0) sb.append(" ｜ ZD ").append(Fmt.fmt(zd, 2))
                    .append(now > 0 ? "（距 " + Fmt.fmt((zd / now - 1) * 100, 1) + "%）" : "");
            if (zg > 0) sb.append(" ｜ ZG ").append(Fmt.fmt(zg, 2))
                    .append(now > 0 ? "（距 " + ((zg / now - 1) * 100 >= 0 ? "+" : "")
                            + Fmt.fmt((zg / now - 1) * 100, 1) + "%）" : "");
            r.l3 = sb.toString();
            String[] bd = boardMap.get(code);
            if (bd == null) {
                r.lb = "板块 取不到（网络问题，下拉重试）";
                r.lbColor = Palette.CODE;
            } else {
                double bc = num(bd[1]);
                r.lb = "板块 " + bd[0] + " " + (bc >= 0 ? "+" : "") + Fmt.fmt(bc, 2) + "% ｜ "
                        + (bc > 1 ? "强" : bc > 0 ? "温" : "弱")
                        + (bc > 0 ? "  · 第5分已中" : "  · 第5分没中");
                r.lbColor = bc > 0 ? Palette.KEY : Palette.CODE;
            }
            double nzd = p.length > 9 ? num(p[9]) : 0, nzg = p.length > 10 ? num(p[10]) : 0;
            String at = p.length > 11 ? p[11] : "";
            if (nzd > 0 || nzg > 0) {
                StringBuilder z = new StringBuilder("当前 ");
                if (nzd > 0) z.append("ZD ").append(Fmt.fmt(nzd, 2)).append(arrow(zd, nzd));
                if (nzg > 0) z.append("  ZG ").append(Fmt.fmt(nzg, 2)).append(arrow(zg, nzg));
                if (!at.isEmpty()) z.append("  （").append(at).append(" 更新）");
                r.l4 = z.toString();
                r.hasL4 = true;
                r.l4Color = (nzd > 0 && zd > 0 && Math.abs(nzd - zd) / zd > 0.005) ? Palette.KEY : Palette.CODE;
            }
            r.bzd = nzd > 0 ? nzd : zd;
            r.bzg = nzg > 0 ? nzg : zg;
            r.bnow = now;
            String hist = Store.scanHist(this, code);
            java.util.List<String> chg = new ArrayList<String>();
            java.util.List<Integer> chc = new ArrayList<Integer>();
            String turn = histTurn(hist);
            if (!turn.isEmpty()) { chg.add(turn); chc.add(Palette.WARN); }
            String mv = hubMove(zd, zg, nzd, nzg);
            if (!mv.isEmpty()) { chg.add(mv); chc.add(Palette.KEY); }
            String stale = now > 0 ? staleNote(f) : "";
            if (!stale.isEmpty()) { chg.add(stale); chc.add(Palette.WARN); }
            r.chg = chg;
            r.chgC = chc;
            if (!hist.trim().isEmpty()) {
                r.hist = "轨迹 " + briefHist(hist);
                r.hasHist = true;
            }
            String[] hit = ScanLog.hit(this, code);
            if (hit != null && hit[1].length() >= 10 && hit[2].length() >= 10) {
                r.hitTxt = "台账第 " + hit[0] + " 天 · 首记 " + hit[1].substring(5)
                        + " · 最近 " + hit[2].substring(5);
                r.hasHit = true;
            }
            rows.add(r);
        }
        Store.scanHistAddBatch(this, histWrites);
        if (shown == 0) {
            Row n = new Row();
            n.type = 2;
            n.text = "没有符合当前搜索、日期和状态筛选的记录。清除搜索或切回“全部”即可恢复。";
            rows.add(n);
        }
        adapter.notifyDataSetChanged();
        status.setText("显示 " + shown + " / " + items.length + " 只（上限 30，超期自动归档）"
                + (pricedAll > 0 ? " ｜ 均 " + (sumAll / pricedAll >= 0 ? "+" : "") + Fmt.fmt(sumAll / pricedAll, 2) + "%" : "")
                + " ｜ 破 " + broke + " ｜ 强 " + up
                + (gone > 0 ? " ｜ 旧信号 " + gone : "")
                + "\n按日期分组；每只要看的是：扫出价 → 现在，走出来没有"
                + (ScanLearn.line(this).isEmpty() ? "" : "\n" + ScanLearn.line(this)));
    }


    void cleanOld() {
        new AlertDialog.Builder(this)
                .setTitle("清理旧信号")
                .setMessage("删掉扫出超过 7 天的票？主池不受影响。")
                .setPositiveButton("清理", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Store.scanPrune(StScanPoolActivity.this, 7);
                        load();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    long days(String from, String to) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
            return (f.parse(to).getTime() - f.parse(from).getTime()) / 86400000L;
        } catch (Exception e) { return 0; }
    }

    double num(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /** 扫出时间 "yyyy-MM-dd HH:mm" → 分组用的 "MM-dd"；格式不符归“更早”，避免截错位把年份当日期 */
    String dayOf(String ts) {
        if (ts == null) return "更早";
        String t = ts.trim();
        if (t.length() >= 10 && t.charAt(4) == '-' && t.charAt(7) == '-') return t.substring(5, 10);
        if (t.length() == 5 && t.charAt(2) == '-') return t;           // 已经是 MM-dd
        return "更早";
    }

    /** MM-dd → 中文星期（年份按今天算） */
    String wkOf(String mmdd) {
        try {
            String y = Fmt.now().substring(0, 4);
            return Wk.wkCn(y + mmdd.substring(0, 2) + mmdd.substring(3, 5));
        } catch (Throwable e) { return ""; }
    }

    /** 某天内出现了几个扫出批次 */
    int dayBatches(String gday) {
        java.util.Set<String> set = new java.util.HashSet<String>();
        for (String[] x : items) {
            if (x.length < 2) continue;
            String d = x[1];
            String dd = dayOf(d);
            if (dd.equals(gday)) set.add(d);
        }
        return set.size();
    }

    /** 日期条：全部 + 每个入池/扫出日（倒序，更早垫底） */
    void fillDays() {
        if (dRow == null) return;
        dRow.removeAllViews();
        java.util.List<String> ds = new java.util.ArrayList<String>();
        boolean older = false;
        for (String[] p : items) {
            if (p.length < 2) continue;
            String d = p[1];
            String dd = dayOf(d);
            if ("更早".equals(dd)) { older = true; continue; }
            if (!ds.contains(dd)) ds.add(dd);
        }
        java.util.Collections.sort(ds, java.util.Collections.reverseOrder());
        if (older) ds.add("更早");
        TextView all = Ui.chip(this, "全部 " + items.length, dayFilter.isEmpty(), Palette.ACCENT);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
        alp.rightMargin = dp(6);
        all.setLayoutParams(alp);
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dayFilter = ""; render(cachedQuotes); }
        });
        dRow.addView(all);
        for (int k = 0; k < ds.size(); k++) {
            final String d = ds.get(k);
            int c = 0;
            for (String[] p : items) {
                if (p.length < 2) continue;
                String dd = dayOf(p[1]);
                if (dd.equals(d)) c++;
            }
            TextView b = Ui.chip(this, d + " " + c, d.equals(dayFilter), Palette.ACCENT);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            blp.rightMargin = dp(6);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dayFilter = d.equals(dayFilter) ? "" : d;
                    render(cachedQuotes);
                }
            });
            dRow.addView(b);
        }
    }
}
