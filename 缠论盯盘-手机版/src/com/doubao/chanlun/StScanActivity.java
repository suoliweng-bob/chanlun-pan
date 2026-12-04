package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;


import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * 全市场缠论选票：本页只负责进度、结果展示与存观察区。
 * 手动与后台都走 ScanEngine：召回 → 风险过滤 → 结构/30分钟 → 五维判定 → 排序缓存。
 */
public class StScanActivity extends Activity {

    LinearLayout listBox;
    TextView status;
    LinearLayout caps;
    TextView saveTopBtn;
    LinearLayout sortBar, fBar;
    TextView go;
    volatile boolean busy = false;
    TextView poolEntry;
    TextView funnelTip;
    TextView diffTip;
    final List<Data.Row> previousRows = new ArrayList<Data.Row>();
    final List<String> diffLines = new ArrayList<String>();
    String previousTs = "";
    boolean previousHadScan = false;
    final java.util.LinkedHashMap<String, Data.Row> compareRows = new java.util.LinkedHashMap<String, Data.Row>();
    TextView compareEntry;

    List<Data.Row> kept = new ArrayList<Data.Row>();
    List<Double> keptAmt = new ArrayList<Double>();
    List<Integer> keptScore = new ArrayList<Integer>();
    int sortMode = 0;   // 0 结构分 1 板块热度 2 涨幅
    java.util.List<TextView> schips = new ArrayList<TextView>();
    int filterMode = 0;   // 0 全部 1 今日上穿ZG
    java.util.List<TextView> fchips = new ArrayList<TextView>();

    // 实时阈值与候选数量统一由 Universe/ScanEngine 管理，页面不另存第二套参数。

    @Override protected void onCreate(Bundle b) {
        Crash.note("选票");
        super.onCreate(b);
        Data.loadPi(this);
        WrSync.applyCache(this);   // 8.11.0：先对齐口径
        getWindow().setBackgroundDrawable(new ColorDrawable(Palette.BG));
        sortMode = Store.scanSort(this);
        filterMode = Store.scanFilter(this);
        if (sortMode > 1) sortMode = 0;
        if (filterMode > 1) filterMode = 0;
        try {
            for (Data.Row r : Data.rowsFromJson(Store.str(this, "scan_compare_json", "[]"))) compareRows.put(r.code, r);
        } catch (Exception ignore) { }

        ScrollView sc = new ScrollView(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(10), dp(12), dp(24));
        sc.addView(outer);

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
        title.setText("选票 · " + Data.biShort() + " · " + Data.winName());
        title.setTextSize(17);
        title.setTextColor(Color.WHITE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        title.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final android.app.Activity me = StScanActivity.this;
                int d = Data.switchBiTarget(me);
                me.startActivity(Router.same(me, d, Router.K_SCAN));
                me.finish();
            }
        });
        head.addView(back);
        final TextView goPool = new TextView(this);
        poolEntry = goPool;
        goPool.setText("观察区 " + Store.scanCount(this) + " ›");
        goPool.setTextSize(Ui.TS_BODY);
        goPool.setTextColor(Palette.ACCENT);
        goPool.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.scanPool(StScanActivity.this));
            }
        });
        saveTopBtn = new TextView(this);
        saveTopBtn.setText("保存当前筛选 ›");
        saveTopBtn.setTextSize(Ui.TS_BODY);
        saveTopBtn.setTextColor(Palette.KEY);
        saveTopBtn.setPadding(0, 0, dp(10), 0);
        saveTopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveTop5(); }
        });
        head.addView(title);
        head.addView(saveTopBtn);
        head.addView(goPool);
        outer.addView(head);
        outer.addView(WinBar.build(this));   // 9.0.0：样本窗口，与口径同级

        funnelTip = new TextView(this);
        funnelTip.setText("扫描流程：市场召回 → 风险过滤 → 前20只同批精算 → 五维判定 → 排序与同板块限额。"
                + "无买点、负结构和未精算保留为观察，不再硬剔除。点这里看完整口径 ›");
        funnelTip.setTextSize(Ui.TS_BODY);
        funnelTip.setTextColor(Palette.CODE);
        funnelTip.setPadding(0, dp(8), 0, dp(8));
        funnelTip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showScanSpec(); }
        });
        outer.addView(funnelTip);

        diffTip = new TextView(this);
        diffTip.setTextSize(Ui.TS_BODY); diffTip.setTextColor(Palette.ACCENT);
        diffTip.setPadding(0, 0, 0, dp(6)); diffTip.setVisibility(View.GONE);
        diffTip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDiff(); }
        });
        outer.addView(diffTip);

        go = Ui.primaryBtn(this, "开始扫描", Palette.DOWN);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scan(); }
        });
        outer.addView(go);

        sortBar = new LinearLayout(this);
        sortBar.setOrientation(LinearLayout.HORIZONTAL);
        sortBar.setPadding(0, dp(6), 0, dp(2));
        sortBar.addView(sortChip("判定", 0));
        sortBar.addView(sortChip("板块热度", 1));
        compareEntry = Ui.chip(this, "对比 0", false, Palette.KEY);
        compareEntry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCompare(); }
        });
        sortBar.addView(compareEntry);
        outer.addView(sortBar);
        fBar = new LinearLayout(this);
        fBar.setOrientation(LinearLayout.HORIZONTAL);
        fBar.setPadding(0, dp(0), 0, dp(2));
        fBar.addView(fChip("全部", 0));
        fBar.addView(fChip("▲今日上穿ZG", 1));
        outer.addView(fBar);
        sortBar.setVisibility(View.GONE);
        fBar.setVisibility(View.GONE);
        saveTopBtn.setVisibility(View.GONE);
        status = new TextView(this);
        status.setText(ScanEngine.tradeDay()
                ? "待扫描。盘中使用实时快照，收盘后使用全天数据。"
                : "当前非交易日：可查看上次结果；重新扫描只表示按最近可取数据分析，不代表今日开市。");
        status.setTextSize(Ui.TS_BODY);
        status.setTextColor(Palette.TXT2);
        status.setPadding(0, dp(8), 0, dp(6));
        outer.addView(status);
        caps = Ui.caps(this, new String[][]{{"—", "候选", ""}, {"—", "过筛", ""},
                {"—", "π中位", ""}, {"—", "剔除", ""}});
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(4);
        caps.setLayoutParams(clp);
        outer.addView(caps);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        outer.addView(listBox);
        restoreLast();
        updateCompareEntry();

        setContentView(sc);
    }

    @Override protected void onResume() {
        super.onResume();
        if (poolEntry != null) poolEntry.setText("观察区 " + Store.scanCount(this) + " ›");
        try {
            compareRows.clear();
            for (Data.Row r : Data.rowsFromJson(Store.str(this, "scan_compare_json", "[]"))) compareRows.put(r.code, r);
        } catch (Exception ignore) { }
        updateCompareEntry();
        if (!kept.isEmpty() && listBox != null) render(sortedIdx());
    }

    void ui(final String s) {
        runOnUiThread(new Runnable() {
            @Override public void run() { status.setText(s); }
        });
    }

    void showScanSpec() {
        new android.app.AlertDialog.Builder(this).setTitle("选票口径与数据范围")
                .setMessage("1. 市场召回：Universe 实时过滤，失败时尝试备用榜。\n"
                        + "2. 风险过滤：排除破 ZD、过热、顶部等硬性风险；无买点和负结构保留观察。\n"
                        + "3. 统一精算：日线初排前 20 只同批补 30 分钟与板块，其他候选明确标记未精算。\n"
                        + "4. 五维判定：形态、量能、强度、位置、分桶；缺期望不按 0 处理。\n"
                        + "5. 展示：等级与规则排序，同板块最多 3 只；相对最优和观察各展示最多 8 只。\n\n"
                        + "页面筛选和排序只改变当前显示，不改扫描缓存；保存只针对当前可见名单。")
                .setPositiveButton("知道了", null).show();
    }

    View emptyState(String title, String detail, String action, final Runnable onAction) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(16), dp(12), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.CARD); bg.setCornerRadius(dp(10)); bg.setStroke(dp(1), Palette.EDGE);
        box.setBackground(bg);
        TextView t = new TextView(this); t.setText(title); t.setTextSize(15); t.setTextColor(Palette.TXT0);
        t.setTypeface(null, android.graphics.Typeface.BOLD); box.addView(t);
        TextView d = new TextView(this); d.setText(detail); d.setTextSize(Ui.TS_BODY); d.setTextColor(Palette.TXT2);
        d.setPadding(0, dp(5), 0, 0); box.addView(d);
        if (action != null && onAction != null) {
            TextView a = Ui.btn(this, action, Palette.ACCENT); a.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onAction.run(); }
            }); box.addView(a);
        }
        return box;
    }

    void showEmptyState(String title, String detail, String action, Runnable onAction) {
        listBox.removeAllViews();
        listBox.addView(emptyState(title, detail, action, onAction));
    }

    /** 只比较前后两轮决策快照；不重算历史，不把“不在本轮”误写成风险剔除。 */
    void updateDiff() {
        diffLines.clear();
        if (!previousHadScan) {
            diffLines.add("本轮已记录为对比基线。下一次扫描后，这里会显示新增、不在本轮和等级变化。");
            diffTip.setText("已记录首轮基线 · 下一轮起显示变化 ›");
            diffTip.setVisibility(View.VISIBLE); return;
        }
        java.util.HashMap<String, Data.Row> old = new java.util.HashMap<String, Data.Row>();
        java.util.HashMap<String, Data.Row> now = new java.util.HashMap<String, Data.Row>();
        for (Data.Row r : previousRows) old.put(r.code, r);
        for (Data.Row r : kept) now.put(r.code, r);
        int added = 0, removed = 0, changed = 0;
        for (Data.Row r : kept) {
            Data.Row o = old.get(r.code);
            if (o == null) { added++; diffLines.add("＋ 新增  " + r.name + " " + r.code + "  " + Grade.lbl(r.grade)); }
            else if (o.s5 != null && r.s5 != null && o.grade != r.grade) {
                changed++;
                String direction = r.grade < o.grade ? "上升" : "下降";
                diffLines.add("↕ 等级" + direction + "  " + r.name + " " + r.code + "  "
                        + Grade.lbl(o.grade) + " → " + Grade.lbl(r.grade));
            }
        }
        for (Data.Row r : previousRows) if (!now.containsKey(r.code)) {
            removed++; diffLines.add("－ 不在本轮  " + r.name + " " + r.code + "（只表示未进入本轮候选，不等于风险剔除）");
        }
        if (diffLines.isEmpty()) diffLines.add("候选与等级均未变化；价格、点位和统计字段仍可能已更新。");
        diffTip.setText("较上轮：新增 " + added + " · 不在本轮 " + removed + " · 等级变化 " + changed + " ›");
        diffTip.setVisibility(View.VISIBLE);
    }

    void showDiff() {
        StringBuilder m = new StringBuilder();
        if (previousHadScan) m.append("上一轮：").append(previousTs).append("\n\n");
        int n = Math.min(diffLines.size(), 60);
        for (int i = 0; i < n; i++) m.append(diffLines.get(i)).append("\n");
        if (diffLines.size() > n) m.append("\n其余 ").append(diffLines.size() - n).append(" 条从略");
        new android.app.AlertDialog.Builder(this).setTitle("两轮扫描变化")
                .setMessage(m.toString()).setPositiveButton("知道了", null).show();
    }

    void updateCompareEntry() {
        if (compareEntry != null) compareEntry.setText("对比 " + compareRows.size());
    }

    void toggleCompare(Data.Row r) {
        if (compareRows.containsKey(r.code)) compareRows.remove(r.code);
        else {
            if (compareRows.size() >= 3) {
                android.widget.Toast.makeText(this, "最多同时对比 3 只，先在对比页移除一只", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            compareRows.put(r.code, r);
        }
        Store.setStr(this, "scan_compare_json", Data.rowsToJson(new ArrayList<Data.Row>(compareRows.values())));
        updateCompareEntry(); render(sortedIdx());
    }

    void openCompare() {
        if (compareRows.size() < 2) {
            android.widget.Toast.makeText(this, "先在选票卡上选择 2～3 只“对比”", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(Router.compare(this));
    }

    void restorePreviousAfterFailure() {
        kept.clear();
        if (previousHadScan) kept.addAll(previousRows);
    }

    /** 结果相关按钮只在有结果时出现；没结果/失败时隐藏并重置胶囊，不留点了没反应的死按钮 */
    void setResultUi(final boolean hasResults) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                int v = hasResults ? View.VISIBLE : View.GONE;
                if (saveTopBtn != null) saveTopBtn.setVisibility(v);
                if (sortBar != null) sortBar.setVisibility(v);
                if (fBar != null) fBar.setVisibility(v);
                if (!hasResults) {
                    Ui.capSet(caps, 0, "—", 0);
                    Ui.capSet(caps, 1, "—", 0);
                    Ui.capSet(caps, 2, "—", 0);
                    Ui.capSet(caps, 3, "—", 0);
                }
            }
        });
    }

    void en() {
        runOnUiThread(new Runnable() {
            @Override public void run() { if (go != null) { go.setEnabled(true); go.setAlpha(1f); } }
        });
    }

    /** 进页面先回看上次扫描的那一批（不重扫，价格是当时的） */
    void restoreLast() {
        try {
            String js = Store.lastScan(this);
            if (js == null || js.isEmpty()) return;
            List<Data.Row> rs = Data.rowsFromJson(js);
            String ts = Store.lastScanTs(this);
            String hm = ts.length() >= 16 ? ts.substring(5, 16) : ts;
            String meta = Store.lastScanMeta(this);
            if (rs.isEmpty()) {
                kept.clear();
                keptAmt.clear();
                keptScore.clear();
                setResultUi(false);
                status.setText("上次扫描 " + hm + " · 本轮无候选\n" + meta
                        + "\n空结果已保存，不会回显更早名单。");
                showEmptyState("上次扫描无候选", "这不是筛选为空，而是风险过滤后没有可展示结果。\n扫描时间：" + ts,
                        "重新扫描", new Runnable() { @Override public void run() { scan(); } });
                return;
            }
            kept = rs;
            keptAmt.clear();
            keptScore.clear();
            for (Data.Row r : kept) {
                keptAmt.add(Double.valueOf(r.amt));
                keptScore.add(Integer.valueOf(r.score));
            }
            boolean graded = hasGrades();
            render(sortedIdx());
            setResultUi(true);
            if (graded) {
                status.setText("上次扫描 " + hm + " · " + rs.size() + " 只"
                        + (meta.isEmpty() ? "" : "\n" + meta)
                        + "\n下面是当时的价和点位；点「开始扫描」重新取现价并判定。");
            } else {
                status.setText("上次扫描 " + hm + " · 旧版结果\n"
                        + "这批缓存没有五维和等级，下面只展示原结构，不把它们伪标成「观察」。"
                        + "点「开始扫描」生成新版结果。");
            }
        } catch (Exception e) {
            kept.clear(); keptAmt.clear(); keptScore.clear(); setResultUi(false);
            status.setText("上次结果读取失败，旧缓存不作为本轮结果展示。");
            showEmptyState("缓存结果不可用", "缓存解析失败或字段不完整。重新扫描会生成新结果，不改变观察区已有记录。",
                    "重新扫描", new Runnable() { @Override public void run() { scan(); } });
        }
    }

    boolean hasGrades() {
        for (Data.Row r : kept) if (r.s5 != null) return true;
        return false;
    }

    void scan() {
        if (busy || ScanEngine.isRunning()) {
            ui("已有一轮扫描在运行，等它完成后再看结果。");
            return;
        }
        busy = true;
        previousRows.clear(); previousRows.addAll(kept);
        previousTs = Store.lastScanTs(this); previousHadScan = !previousTs.isEmpty();
        diffTip.setVisibility(View.GONE);
        Data.loadPi(this);
        go.setEnabled(false);
        go.setAlpha(0.6f);
        listBox.removeAllViews();
        kept.clear();
        keptAmt.clear();
        keptScore.clear();
        ui("当前条件：" + Opt.curLine(this) + "\n第一步：内置 π 候选 + 腾讯批量实时价…");

        // 10.0.0：手动与后台共用同一个引擎。页面只接进度和结果，不再复制一套四步扫描，
        // 否则 Grade、过滤条件与排序只改到其中一边，同一天的两种入口会给出不同名单。
        boolean started = ScanEngine.runOnce(this, new ScanEngine.Progress() {
            @Override public void on(String s) { ui(s); }
        }, new ScanEngine.ResultCb() {
            @Override public void done(final ScanEngine.Result r) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (isFinishing()) return;
                        if (r == null) {
                            ui("扫描未完成：本轮没有返回结果，旧名单不作为本轮结果展示。");
                            restorePreviousAfterFailure();
                            setResultUi(false);
                            showEmptyState("扫描未完成", "引擎未返回结果，可能是任务被中断或数据源异常。请稍后重试；观察区已有记录不受影响。",
                                    "重试扫描", new Runnable() { @Override public void run() { scan(); } });
                            en();
                            return;
                        }
                        if (r.failMsg != null) {
                            ui("数据源连接失败：" + r.failMsg);
                            restorePreviousAfterFailure();
                            setResultUi(false);
                            showEmptyState("网络或数据源不可用", r.failMsg + "\n本轮没有生成新名单。请检查网络、稍后再试，或先查看观察区历史记录。",
                                    "重试扫描", new Runnable() { @Override public void run() { scan(); } });
                            en();
                            return;
                        }
                        kept.addAll(r.rows);
                        keptAmt.addAll(r.amts);
                        keptScore.addAll(r.scores);
                        updateDiff();
                        Ui.capSet(caps, 0, String.valueOf(r.nCand), Palette.TXT2);
                        Ui.capSet(caps, 1, String.valueOf(r.nPass), Palette.DOWN);
                        Ui.capSet(caps, 2, r.piMed > 0 ? Fmt.fmt(r.piMed, 1) + "%" : "—", Palette.ACCENT);
                        Ui.capSet(caps, 3, String.valueOf(r.nKill), Palette.WARN);
                        render(new ArrayList<Integer>(r.order));
                        setResultUi(!kept.isEmpty());
                        Data.Mk mm = Data.marketFromCache(StScanActivity.this);
                        String summary = kept.isEmpty()
                                ? "本轮无候选：风险过滤后没有可展示结果。"
                                : "判定完成：可做 " + r.nOk + " 只 · 相对最优 " + r.nRel
                                  + " 只 · 观察 " + r.nObs + " 只";
                        // 10.7.34：名额构成上屏——名额卡在哪、有几只同时是龙头族候选（候选不占名额）
                        if (!kept.isEmpty()) {
                            int ov = 0;
                            try {
                                HashMap<String, String> fm = DragonLocal.famToday(StScanActivity.this);
                                for (int qi = 0; qi < kept.size(); qi++) {
                                    Data.Row qr = kept.get(qi);
                                    if (qr != null && fm.containsKey(qr.code)) ov++;
                                }
                            } catch (Throwable ignore) { }
                            summary = summary + " ｜ 名额 " + PickLocal.TOTAL
                                    + "（同格 ≤" + PickLocal.PER_TAC + "、同行业 ≤" + PickLocal.IND_CAP + "）"
                                    + (ov > 0 ? " ｜ 与战法候选重合 " + ov + " 只" : "");
                        }
                        status.setText(summary + "\n风险剔除 " + r.nRiskFail + " · 无买点观察 " + r.nNoBuy
                                + " · 负结构观察 " + r.nWeak + " · 完整精算 " + r.nPrecise + " 只"
                                + "\n统一选票 · " + (Data.BID == 1 ? "严格笔" : "6%笔")
                                + " · " + Data.winName() + (ScanEngine.tradeDay() ? "" : " · 非交易日数据")
                                + "\n\n" + Data.mkShort(mm) + "\n" + Data.mkExtra(mm, StScanActivity.this));
                        funnelTip.setText("本轮漏斗：召回 " + r.nCand + " → 风险通过 " + r.nPass
                                + " → 完整精算 " + r.nPrecise + " → 可展示 " + r.order.size()
                                + "。无买点/负结构只限级，不再硬剔除。查看完整口径 ›");
                        if (kept.isEmpty()) {
                            showEmptyState("本轮没有通过风险过滤的候选",
                                    "召回 " + r.nCand + " 只，风险剔除 " + r.nRiskFail + " 只。"
                                            + "这表示当前规则没有可展示标的，不是网络失败，也不是筛选条件隐藏。",
                                    "重新扫描", new Runnable() { @Override public void run() { scan(); } });
                        }
                        en();
                    }
                });
            }
        });
        if (!started) {
            busy = false;
            setResultUi(false);
            en();
            ui("后台扫描已经启动，请稍后回来查看结果。");
        }
    }

    TextView fChip(String name, final int m) {
        TextView b = Ui.chip(this, name, filterMode == m, Palette.DOWN);
        b.setTag(String.valueOf(m));
        b.setLayoutParams(Ui.chipLp(this, 34));
        fchips.add(b);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                filterMode = m;
                Store.setScanFilter(StScanActivity.this, m);
                for (int i = 0; i < fchips.size(); i++) {
                    TextView bb = fchips.get(i);
                    Ui.chipState(bb, bb.getTag() != null && Integer.parseInt(String.valueOf(bb.getTag())) == filterMode, Palette.DOWN);
                    bb.setTextColor(Integer.parseInt(String.valueOf(bb.getTag())) == filterMode ? Palette.BG : Ui.TXT2);
                }
                resort();
            }
        });
        return b;
    }


    boolean scanPass(int k) {
        Data.Row r = kept.get(k);
        if (filterMode == 1) return r.zg > 0 && r.prev > 0 && r.prev < r.zg && r.price > r.zg;
        return true;
    }

    TextView sortChip(String name, final int m) {
        TextView b = Ui.chip(this, name, sortMode == m, Palette.ACCENT);
        b.setTag(String.valueOf(m));
        b.setLayoutParams(Ui.chipLp(this, 34));
        schips.add(b);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sortMode = m;
                Store.setScanSort(StScanActivity.this, m);
                for (int i = 0; i < schips.size(); i++) {
                    TextView bb = schips.get(i);
                    Ui.chipState(bb, bb.getTag() != null && Integer.parseInt(String.valueOf(bb.getTag())) == sortMode, Palette.ACCENT);
                }
                resort();
            }
        });
        return b;
    }


    /** 结构档不再参与排序：第 49 轮回测证明 A/B/C 后续无差异，按它就等于按噪音排 */
    static int t1rank(Data.Row r) {
        return 1;
    }

    List<Integer> sortedIdx() {
        final List<Integer> idxs = new ArrayList<Integer>();
        final boolean graded = hasGrades();
        for (int i = 0; i < kept.size(); i++) idxs.add(Integer.valueOf(i));
        Collections.sort(idxs, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                if (sortMode == 1) {
                    double x = kept.get(a.intValue()).bchg, y = kept.get(b.intValue()).bchg;
                    if (Math.abs(x - y) > 0.01) return y > x ? 1 : -1;
                }
                if (sortMode == 0 && graded) {
                    // 默认排序交给判定层——等级 → 收缩期望 → 总分 → 位置 → 量能。
                    // 老缓存没有判定字段时只按结构分，不拿 grade 的默认值制造假分组。
                    int cg = Grade.cmp(kept.get(a.intValue()), kept.get(b.intValue()));
                    if (cg != 0) return cg;
                }
                int sa = keptScore.get(a.intValue()), sb = keptScore.get(b.intValue());
                if (sa != sb) return sb - sa;
                return keptAmt.get(b.intValue()) > keptAmt.get(a.intValue()) ? 1 : -1;
            }
        });
        return idxs;
    }

    /** 展示与批量保存共用同一名单：剔除项、同板块限额外和每组8只以外都不会被偷偷保存。 */
    List<Integer> visibleIdx(List<Integer> order) {
        List<Integer> out = new ArrayList<Integer>();
        boolean graded = hasGrades();
        int[] cap = {99, 8, 8};
        if (!graded) {
            for (int i = 0; i < order.size(); i++) {
                int k = order.get(i).intValue();
                if (scanPass(k)) out.add(Integer.valueOf(k));
            }
            return out;
        }
        for (int g = 0; g < 3; g++) {
            int used = 0;
            for (int i = 0; i < order.size(); i++) {
                int k = order.get(i).intValue();
                Data.Row r = kept.get(k);
                if (r.grade != g || !r.scanListed || !scanPass(k)) continue;
                if (used >= cap[g]) continue;
                used++;
                out.add(Integer.valueOf(k));
            }
        }
        return out;
    }

    int displayEligibleCount(List<Integer> order) {
        int n = 0;
        for (int i = 0; i < order.size(); i++) {
            int k = order.get(i).intValue();
            Data.Row r = kept.get(k);
            if (r.grade >= 0 && r.grade <= 2 && r.scanListed && scanPass(k)) n++;
        }
        return n;
    }

    void resort() {
        if (kept.isEmpty()) return;
        render(sortedIdx());
    }

    java.util.HashSet<String> poolCodes() {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        for (String ln : Store.scanPool(this).split("\n")) {
            int p = ln.indexOf('|'); if (p > 0) out.add(ln.substring(0, p));
        }
        return out;
    }

    /** 一键保存当前实际展示名单（最多 25 只），不保存剔除项或被限额隐藏的股票。 */
    void saveTop5() {
        if (kept.isEmpty()) {
            android.widget.Toast.makeText(this, "还没有结果，先扫一次", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        List<Integer> idxs = visibleIdx(sortedIdx());
        if (idxs.isEmpty()) {
            android.widget.Toast.makeText(this, "当前筛选为 0 只，未保存；可先清除筛选", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.HashSet<String> before = poolCodes();
        int n = 0, added = 0, updated = 0;
        String batch = Fmt.now();   // 同一批：时间戳一致，观察区里归为一批
        for (int i = 0; i < idxs.size() && n < 25; i++) {
            int k = idxs.get(i).intValue();
            Data.Row r = kept.get(k);
            double sup0 = r.support != null && r.support.length > 0 ? r.support[0] : 0;
            double res0 = r.resist != null && r.resist.length > 0 ? r.resist[0] : 0;
            if (before.contains(r.code)) updated++; else added++;
            Store.scanAdd(this, r.code, r.name, r.price, r.buy, r.zd, r.zg, sup0, res0, batch);
            n++;
        }
        if (poolEntry != null) poolEntry.setText("观察区 " + Store.scanCount(this) + " ›");
        android.widget.Toast.makeText(this, "已处理当前筛选 " + n + " 只：新增 " + added + " · 更新 " + updated,
                android.widget.Toast.LENGTH_LONG).show();
    }

    void render(List<Integer> idxs0) {
        listBox.removeAllViews();
        // 10.7.34：当日龙头族候选取一次，给重合的票打「战法·族」角标（只标注，不改判定/名额）
        HashMap<String, String> fam = null;
        try { fam = DragonLocal.famToday(this); } catch (Throwable ignore) { }
        // 新结果按 可做 / 相对最优 / 观察 重排；展示与批量保存共用 visibleIdx。
        final boolean graded = hasGrades();
        List<Integer> idxs = visibleIdx(idxs0);
        int shown = 0, inG = 0, lastG = -1;
        for (int i = 0; i < idxs.size(); i++) {
            int k = idxs.get(i).intValue();
            Data.Row r0 = kept.get(k);
            if (graded) {
                if (r0.grade != lastG) {
                    lastG = r0.grade;
                    inG = 0;
                    listBox.addView(grpHead(lastG));
                }
            }
            inG++;
            shown++;
            final Data.Row r = r0;
            // 10.7.34：来源角标——只在「这只票同时是龙头族今日候选」时出现，
            // 告诉用户它除了本机扫描还有第二条来路（战法族不占名单名额，见页头名额说明）
            String famTag = fam == null ? null : fam.get(r.code);
            final int sc0 = keptScore.get(k).intValue();
            final double amt = keptAmt.get(k).doubleValue();
            boolean resonate = r.buy30 != null && (r.buy30.contains("三买") || r.buy30.contains("回踩上"));
            boolean b30break = r.buy30 != null && r.buy30.contains("破位");

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(Palette.CARD);
            gd.setCornerRadius(dp(10));
            gd.setStroke(dp(1), Palette.EDGE);
            card.setBackground(gd);
            card.setPadding(dp(9), dp(7), dp(9), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            card.setLayoutParams(lp);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            if (famTag != null && !famTag.isEmpty()) {
                TextView bd = new TextView(this);
                bd.setText("战法·" + famTag);
                bd.setTextSize(9.5f);
                bd.setTextColor(Palette.KEY);
                bd.setPadding(dp(4), dp(1), dp(4), dp(1));
                bd.setBackground(Ui.bg(Palette.NOTE_ON, Palette.STROKE_SOFT, 4, this));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                blp.rightMargin = dp(5);
                bd.setLayoutParams(blp);
                top.addView(bd);
            }
            TextView nm = new TextView(this);
            String pt = Data.plainTag(r.act, r.sell);
            double pv0 = Data.piOf(r);
            String gtag = "  [" + r.act + " " + r.bonus + "/5" + (pt.isEmpty() ? "" : " " + pt)
                    + (pv0 > 0 ? " π" + Fmt.fmt(pv0, 0) + "%" : "") + "]";
            nm.setText(inG + ". " + r.name + "  " + r.code);
            nm.setTextSize(14);
            nm.setTextColor(Color.WHITE);
            nm.setTypeface(null, android.graphics.Typeface.BOLD);
            nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView px = new TextView(this);
            px.setText(r.price > 0 ? Fmt.fmt(r.price, 2) + "  " + (r.chgp >= 0 ? "+" : "") + Fmt.fmt(r.chgp, 2) + "%" : "--");
            px.setTextSize(13);
            px.setTextColor(r.chgp >= 0 ? Palette.UP : Palette.DOWN);
            top.addView(nm);
            top.addView(px);
            card.addView(top);

            // 五维、收缩期望、限级原因与数据完整性直接上卡，页面不另算一遍。
            if (r.s5 != null) {
                TextView gs = new TextView(this);
                int gcol = r.grade == 0 ? Palette.DOWN : (r.grade == 1 ? Palette.KEY : Palette.TXT2);
                gs.setText("[" + Grade.lbl(r.grade) + " " + r.s5tot + "分] " + Grade.brief(r)
                        + (!isFinite(r.eshrink) ? " ｜ 期望缺数据"
                           : " ｜ 收缩期望 " + (r.eshrink >= 0 ? "+" : "") + Fmt.fmt(r.eshrink, 2) + "%")
                        + (r.scanStage == 1 ? "" : " ｜ 未精算"));
                gs.setTextSize(Ui.TS_BODY);
                gs.setTextColor(gcol);
                gs.setPadding(0, dp(3), 0, 0);
                card.addView(gs);
                if (r.gwhy != null && !r.gwhy.isEmpty()) {
                    TextView gw = new TextView(this);
                    gw.setText(r.gwhy);
                    gw.setTextSize(Ui.TS_BODY);
                    gw.setTextColor(Palette.TXT2);
                    gw.setPadding(0, dp(2), 0, 0);
                    card.addView(gw);
                }
            }

            // —— 买卖点横幅（按规则取当前日线信号；卖点同时出现时优先提示风险）——
            String buyv = r.buy == null ? "无" : r.buy;
            String sellv = r.sell == null ? "无" : r.sell;
            String hintv;
            double supB = r.support != null && r.support.length > 0 ? r.support[0] : 0;
            if (buyv.contains("三买")) hintv = "回踩 ZG " + priceTxt(r.zg) + " 试 ｜ 破 " + priceTxt(r.zd) + " 清";
            else if (buyv.contains("二买")) hintv = "现价试半仓 ｜ 跌 " + priceTxt(supB) + " 减 ｜ 破 " + priceTxt(r.zd) + " 清";
            else if (buyv.contains("一买")) hintv = "超跌轻仓试 ｜ 破 " + priceTxt(r.zd) + " 停手";
            else if (buyv.contains("背驰")) hintv = "等 30 分站回 " + priceTxt(r.ma30 > 0 ? r.ma30 : r.zg) + " 再动 ｜ 破 " + priceTxt(r.zd) + " 作废";
            else hintv = "无明确买点 ｜ 只观察";
            if (!"无".equals(sellv)) hintv = "反手信号 ｜ 破 " + priceTxt(r.ma5) + " 减半 ｜ 破 " + priceTxt(r.zd) + " 清";
            String sigLeft = "无".equals(sellv) ? ("无".equals(buyv) ? "○ 无信号" : "● " + buyv) : "⚠ " + sellv + ("无".equals(buyv) ? "" : " ／ " + buyv);
            TextView sig = new TextView(this);
            sig.setText(sigLeft + " ｜ " + hintv);
            sig.setTextSize(Ui.TS_BODY);
            sig.setTypeface(null, android.graphics.Typeface.BOLD);
            boolean risk = !"无".equals(sellv);
            int scl = risk ? Palette.UP : (buyv.contains("一买") ? Palette.DOWN : (buyv.contains("背驰") ? Palette.WARN : ("无".equals(buyv) ? Palette.CODE : Palette.KEY)));
            sig.setTextColor(scl);
            android.graphics.drawable.GradientDrawable sg = new android.graphics.drawable.GradientDrawable();
            sg.setCornerRadius(dp(4));
            sg.setColor(risk ? Palette.UP_20 : ("无".equals(buyv) ? Palette.STROKE_10 : Palette.KEY_13));
            sg.setStroke(1, risk ? Palette.UP_53 : ("无".equals(buyv) ? Palette.STROKE_27 : Palette.KEY_40));
            sig.setBackground(sg);
            sig.setPadding(dp(8), dp(3), dp(8), dp(3));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(5);
            sig.setLayoutParams(slp);
            card.addView(sig);

            final LinearLayout extra = new LinearLayout(this);
            extra.setOrientation(LinearLayout.VERTICAL);
            extra.setVisibility(View.GONE);
            TextView raw = new TextView(this);
            raw.setText("原始标签 " + gtag.trim());
            raw.setTextSize(Ui.TS_NOTE); raw.setTextColor(Palette.CODE);
            extra.addView(raw);

            TextView l2 = new TextView(this);
            boolean crossZG = r.zg > 0 && r.prev > 0 && r.prev < r.zg && r.price > r.zg;
            l2.setText("结构分 " + sc0 + (crossZG ? "  ▲今日上穿ZG" : "")
                    + " ｜ 距失效 " + signedPct(r.faildist, 1)
                    + ("不做".equals(r.hold) ? " ｜ 低分档（T+1 历史胜率 " + pct(Data.wrPct(r.t1w), 1) + "）"
                       : " ｜ 窗口 " + r.hold + " · 历史胜率 " + pct(Data.wrPct(Data.wrOf(r, r.hold)), 1)));
            l2.setTextSize(Ui.TS_BODY);
            l2.setTextColor(crossZG ? Palette.ACCENT : Palette.TXT2);
            l2.setPadding(0, dp(3), 0, 0);
            extra.addView(l2);

            TextView l3 = new TextView(this);
            l3.setText("成交 " + (amt > 0 ? Fmt.fmt(amt / 1e8, 2) + "亿" : "--")
                    + " · 换手 " + (r.turn > 0 ? Fmt.fmt(r.turn, 1) + "%" : "--")
                    + (r.ind == null || r.ind.isEmpty() ? " ｜ 板块未知"
                       : " ｜ " + r.ind + " " + signedPct(r.bchg, 2)));
            l3.setTextSize(Ui.TS_BODY);
            l3.setTextColor(Palette.TXT2);
            extra.addView(l3);

            TextView l4 = new TextView(this);
            l4.setText((r.scanStage == 0 ? "数据：未完成精算" + (r.scanIssue == null || r.scanIssue.isEmpty() ? "" : " · " + r.scanIssue)
                    : "数据：已精算 · " + (r.m30 == null ? "30分钟状态未知" : r.m30))
                    + (r.ind == null || r.ind.isEmpty() ? " · 板块未知" : "")
                    + (resonate ? "  ✅日线+30分共振" : b30break ? "  ⚠30分破位，减分" : ""));
            l4.setTextSize(Ui.TS_BODY);
            l4.setTextColor(resonate ? Palette.DOWN : b30break ? Palette.STOP : Palette.CODE);
            l4.setPadding(0, dp(2), 0, 0);
            card.addView(l4);

            // —— 结构位两列（买/卖、加/清、目标/分）——
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(0, dp(4), 0, 0);
            double sup = r.support != null && r.support.length > 0 ? r.support[0] : 0;
            double res = r.resist != null && r.resist.length > 0 ? r.resist[0] : 0;
            double tg = r.target > 0 ? r.target : (r.zg > 0 && r.zd > 0 ? r.zg + (r.zg - r.zd) : 0);
            addPair(grid, "买(回踩支撑)", sup, Palette.DOWN, r.price, "减(破MA5)", r.ma5, Palette.STOP, r.price);
            addPair(grid, "加(站上ZG)", r.zg, Palette.ACCENT, r.price, "清(ZD)", r.zd, Palette.WARN, r.price);
            addPair(grid, "目标(压力)", tg, Palette.TARGET, r.price, "结构分", sc0, Palette.TXT1, 0);
            extra.addView(grid);
            card.addView(extra);

            LinearLayout bt = new LinearLayout(this);
            bt.setOrientation(LinearLayout.HORIZONTAL);
            bt.setGravity(Gravity.END);
            final TextView moreBtn = Ui.btn(this, "统计依据 ▾", Palette.CODE);
            moreBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean show = extra.getVisibility() != View.VISIBLE;
                    extra.setVisibility(show ? View.VISIBLE : View.GONE);
                    moreBtn.setText(show ? "收起依据 ▴" : "统计依据 ▾");
                }
            });
            bt.addView(moreBtn);
            TextView det = Ui.btn(this, "详情", Palette.TXT2);
            det.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openDetail(r.code, r.name, (TextView) v); }
            });
            TextView cmpBtn = Ui.btn(this, compareRows.containsKey(r.code) ? "移出对比" : "对比", Palette.KEY);
            cmpBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleCompare(r); }
            });
            bt.addView(cmpBtn);
            TextView add = Ui.btn(this, "存观察区", Palette.DOWN);
            add.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    double sup0 = r.support != null && r.support.length > 0 ? r.support[0] : 0;
                    double res0 = r.resist != null && r.resist.length > 0 ? r.resist[0] : 0;
                    Store.scanAdd(StScanActivity.this, r.code, r.name, r.price, r.buy, r.zd, r.zg, sup0, res0);
                    ((TextView) v).setText("已存（" + Store.scanCount(StScanActivity.this) + "）");
                    ((TextView) v).setEnabled(false);
                }
            });
            bt.addView(det);
            bt.addView(add);
            card.addView(bt);

            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openDetail(r.code, r.name, null); }
            });
            listBox.addView(card);
        }
        if (shown == 0) {
            if (!kept.isEmpty() && filterMode != 0) {
                showEmptyState("筛选后为空", "本轮共有 " + kept.size() + " 只候选，但没有符合“今日上穿 ZG”的可展示股票。原扫描结果仍保留。",
                        "清除筛选", new Runnable() { @Override public void run() {
                            if (!fchips.isEmpty()) fchips.get(0).performClick();
                        } });
            } else if (!kept.isEmpty()) {
                showEmptyState("结果暂不可展示", "候选记录存在，但五维、展示资格或精算字段不完整，因此不按正常结果展示。可查看口径或重新扫描。",
                        "查看口径", new Runnable() { @Override public void run() { showScanSpec(); } });
            } else {
                listBox.addView(emptyState("本轮无候选", "风险过滤后没有可展示结果；这与网络失败、休市和筛选为空是不同状态。",
                        "重新扫描", new Runnable() { @Override public void run() { scan(); } }));
            }
        } else if (filterMode == 0 && graded) {
            int rest = Math.max(0, displayEligibleCount(idxs0) - idxs.size());
            if (rest > 0) {
                TextView more = new TextView(this);
                more.setText("另有 " + rest + " 只未显示（相对最优与观察各限 8 只；同板块限额已提前剔除）");
                more.setTextSize(Ui.TS_BODY);
                more.setTextColor(Palette.CODE);
                more.setPadding(0, dp(8), 0, 0);
                listBox.addView(more);
            }
        }
        saveTopBtn.setText("保存当前筛选（" + Math.min(25, idxs.size()) + " 只）");
    }

    /** 该等级在本次可展示名单里的总数（已排除同板块限额，并响应当前筛选） */
    int countGrade(int g) {
        int n = 0;
        for (int k = 0; k < kept.size(); k++) {
            Data.Row r = kept.get(k);
            if (r.grade == g && r.scanListed && scanPass(k)) n++;
        }
        return n;
    }

    /** 三级分组的段标题：左侧竖线 + 名称只数 + 一句含义（竖线是本 App 唯一的段落记号） */
    LinearLayout grpHead(int g) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        View bar = new View(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(3), dp(13));
        blp.rightMargin = dp(6);
        bar.setLayoutParams(blp);
        int col = g == 0 ? Palette.DOWN : (g == 1 ? Palette.KEY : Palette.TXT2);
        bar.setBackgroundColor(col);
        TextView t = new TextView(this);
        String sub = g == 0 ? " 五项达标且收缩期望为正"
                : (g == 1 ? " 结构最好，但绝对期望为负" : " 分数未达可做线");
        t.setText(Grade.lbl(g) + " " + countGrade(g) + " 只" + sub);
        t.setTextSize(12);
        t.setTextColor(col);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(bar);
        row.addView(t);
        return row;
    }

    /**
     * 详情页的数据来自池子缓存，扫描出来的票还没入池会显示“没取到数据”。
     * 所以点详情时：不在池 → 自动加入观察池 → 只算这一只写进缓存 → 打开详情。
     */
    /** 两列结构位：左 key/值/(距现价%)，右 key/值/(距现价%)；price=0 时不显示百分比（用于分数） */
    void addPair(LinearLayout parent, String k1, double v1, int c1, double price,
                 String k2, double v2, int c2, double price2) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, 0);
        row.addView(cell(k1, v1, c1, price));
        if (v2 > 0) row.addView(cell(k2, v2, c2, price2));
        parent.addView(row);
    }

    View cell(String k, double v, int color, double price) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView kl = new TextView(this);
        kl.setText(k + " ");
        kl.setTextSize(Ui.TS_BODY);
        kl.setTextColor(Palette.CODE);
        TextView vl = new TextView(this);
        vl.setText(v <= 0 && price > 0 ? "--" : Fmt.fmt(v, 2));
        vl.setTextSize(Ui.TS_BODY);
        vl.setTextColor(color);
        vl.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(kl);
        box.addView(vl);
        if (price > 0 && v > 0) {
            TextView pl = new TextView(this);
            double pct = (v / price - 1) * 100;
            pl.setText(" " + (pct >= 0 ? "+" : "") + Fmt.fmt(pct, 1) + "%");
            pl.setTextSize(Ui.TS_BODY);
            pl.setTextColor(Palette.CODE);
            box.addView(pl);
        }
        return box;
    }

    void openDetail(final String code, final String name, final TextView btn) {
        final boolean added = false;   // 看详情不再入池（v7.14）：要加进池请用「加入」按钮
        if (btn != null) { btn.setEnabled(false); btn.setText("打开中…"); }
        ui("正在为 " + name + " 算结构（约3秒）…");
        new Thread(new Runnable() {
            @Override public void run() {
                // 不再 upsert：Data.refresh 对池外票只临时纳入，够算结构就行
                String err = null;
                try { Data.refresh(StScanActivity.this, true, code); }
                catch (Exception e) { err = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage()); }
                WidgetProvider.updateAll(StScanActivity.this);
                final String fe = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (btn != null) { btn.setEnabled(true); btn.setText("详情"); }
                        ui(fe == null ? "已打开详情" + (added ? "（已加入观察池，不想要可在池里删掉）" : "")
                                : "算结构失败：" + fe + "（详情页会自动重试）");
                        startActivity(Router.detail(StScanActivity.this, Data.BID, code));
                    }
                });
            }
        }).start();
    }

    static boolean isFinite(double v) { return !Double.isNaN(v) && !Double.isInfinite(v); }
    static String pct(double v, int digits) { return isFinite(v) ? Fmt.fmt(v, digits) + "%" : "--"; }
    static String priceTxt(double v) { return isFinite(v) && v > 0 ? Fmt.fmt(v, 2) : "--"; }
    static String signedPct(double v, int digits) {
        if (!isFinite(v)) return "--";
        return (v > 0 ? "+" : "") + Fmt.fmt(v, digits) + "%";
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
