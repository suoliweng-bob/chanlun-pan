package com.doubao.chanlun;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 强势观察榜（2026-12-15）：回踩承接 + 首阴回调两段只读陈列。
 * 数据来自 Strong（assets/pullback.json / shouyin.json，固定地址指针下发）。
 * 只做形态观察，不进首选、不出买卖点、不承诺收益；缺表给空态，不补 0。
 */
public class StrongActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, UP = Palette.UP, DN = Palette.DOWN,
            BL = Palette.ACCENT, HD = Palette.CELL, DIV = Palette.DIV,
            KEY = Palette.KEY, PUR = Palette.TARGET, STOP = Palette.STOP;

    LinearLayout paneToday, paneChain, paneLink, paneTrack, paneCyb, paneLow;
    TextView status, note;
    final List<TextView> tabs = new ArrayList<TextView>();
    int curTab = 0;
    static final String[] TAB_NAMES = {"今日观察", "题材链", "跨批对照", "台账跟踪", "创业板次日", "低价观察"};
    /** 状态归类标签，顺序与 Strong.ST_* 对齐；只读复用产线已有档位/角色。 */
    static final String[] ST_LABEL = {"延续强势", "企稳承接", "走弱掉队", "破位走坏", "待观察"};

    final Handler h = new Handler(Looper.getMainLooper());

    long seenStamp = 0;
    Runnable landHk = null;
    boolean qBusy = false, qTried = false;   // P1：盘中快照只拉一轮，不轮询

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WrSync.applyCache(this);
        // T6：当日主力净额按 code 关联 stockflow.json（盘后收盘快照，只读）；缺表/缺票不显，不补 0。
        try { StockFlow.load(this); } catch (Throwable ignore) { }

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
        t.setText("强势观察");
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
            @Override public void onClick(View v) { WrSync.refresh(StrongActivity.this, true, null); }
        });
        hd.addView(rf);
        outer.addView(hd);

        LinearLayout tabBar = Ui.chipRow(this);
        tabBar.setPadding(dp(12), dp(2), dp(12), dp(6));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            TextView c = Ui.chip(this, TAB_NAMES[i], i == 0, BL);
            c.setLayoutParams(Ui.chipLp(this, 34));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { switchTab(idx); }
            });
            tabBar.addView(c);
            tabs.add(c);
        }
        outer.addView(tabBar);

        ScrollView sc = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(8), dp(12), dp(16));

        paneToday = mkPane(); paneChain = mkPane(); paneLink = mkPane(); paneTrack = mkPane(); paneCyb = mkPane(); paneLow = mkPane();
        body.addView(paneToday); body.addView(paneChain); body.addView(paneLink); body.addView(paneTrack); body.addView(paneCyb); body.addView(paneLow);

        status = mk(11, GY, false);
        status.setPadding(0, dp(2), 0, dp(4));
        paneToday.addView(status);

        note = mk(10, GY2, false);
        note.setText("两段口径：回踩承接 / 高标回踩 = 昨有连板、今日未封板（高标回踩可控区间，1 板温和整理）；首阴回调 = 连板≥2 后首根大跌 ≤-4%。仅形态观察，非成妖概率；梯队为相对关注度分档。不构成投资建议，不指导实盘买卖。");
        note.setPadding(0, 0, 0, dp(8));
        paneToday.addView(note);

        sc.addView(body);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        render();
    }

    LinearLayout mkPane() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        return p;
    }

    /** 切换分段：只显隐对应容器，数据已在 Strong 静态缓存，不重新 load。 */
    void switchTab(int idx) {
        curTab = idx;
        LinearLayout[] panes = {paneToday, paneChain, paneLink, paneTrack, paneCyb, paneLow};
        for (int i = 0; i < panes.length; i++) {
            panes[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            Ui.chipState(tabs.get(i), i == idx, BL);
        }
    }

    void render() {
        Strong.load(this);
        for (LinearLayout p : new LinearLayout[]{paneToday, paneChain, paneLink, paneTrack, paneCyb, paneLow}) p.removeAllViews();
        paneToday.addView(status);
        paneToday.addView(note);

        if (!Strong.ok() && !Strong.dailyOk()) {
            status.setText("强势观察表未取到");
            paneToday.addView(States.blank(this, "暂无强势观察标的",
                    "等产线收盘出表后由固定地址下发；今日观察 / 题材链 / 跨批对照分段陈列"));
            paneChain.addView(States.blank(this, "题材链尚未生成", "缺表留空，不补 0、不造数"));
            paneLink.addView(States.blank(this, "跨批对照尚未生成", "缺表留空，不补 0、不造数"));
            renderCyb(paneCyb);
            renderLow(paneLow);
            fillTrack();
            refreshTabs();
            return;
        }
        status.setText(Strong.ok() ? Strong.head() : "逐日对比 " + fmtDay(Strong.dailyAsof()));
        renderOverview(paneToday);
        renderEvents(paneToday, "strong");
        renderTodayGroups(paneToday);

        if (Strong.dailyOk()) {
            renderChains();
            renderDaily();
        } else {
            paneChain.addView(States.blank(this, "题材链尚未生成", "缺表留空，不补 0、不造数；收盘出表后随对比表下发"));
            paneLink.addView(States.blank(this, "跨批对照尚未生成", "缺表留空，不补 0、不造数"));
        }
        renderCyb(paneCyb);
        renderLow(paneLow);
        fillTrack();
        refreshTabs();
        if (!qTried) { qTried = true; quoteRefresh(); }
    }

    /** P1：后台拉腾讯快照回填强榜/妖股在册票的现价/涨幅；只读快照，不改台账分层档位。 */
    void quoteRefresh() {
        if (qBusy) return;
        qBusy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> codes = new ArrayList<String>();
                    for (Strong.Row r : Strong.pullback()) codes.add(r.code);
                    for (Strong.Row r : Strong.shouyin()) codes.add(r.code);
                    for (Strong.DmItem it : Strong.demonItems()) codes.add(it.c);
                    java.util.Map<String, double[]> q = Data.strongQuoteMap(codes);
                    for (Strong.Row r : Strong.pullback()) { double[] qq = q.get(r.code); if (qq != null) { r.price = qq[0]; r.ch = qq[1]; } }
                    for (Strong.Row r : Strong.shouyin()) { double[] qq = q.get(r.code); if (qq != null) { r.price = qq[0]; r.ch = qq[1]; } }
                    for (Strong.DmItem it : Strong.demonItems()) { double[] qq = q.get(it.c); if (qq != null) { it.price = qq[0]; it.chgp = qq[1]; } }
                } catch (Throwable ignore) { }
                h.post(new Runnable() { public void run() { qBusy = false; render(); } });
            }
        }).start();
    }

    /** T4 台账跟踪：接 strong_track.json 已了结样本（事后回溯，非成妖概率）；缺表留空不造数。 */
    void fillTrack() {
        if (!Strong.trackOk()) {
            paneTrack.addView(States.blank(this, "台账跟踪待接入",
                    "缺 strong_track.json 表，先占位；后续补解析层后再陈列在榜 / 已了结 / 待跟踪样本。历史表现为事后回溯，非成妖概率。"));
            return;
        }
        Strong.TStat t = Strong.overallStat();
        if (t != null) {
            StringBuilder b = new StringBuilder("样本 ").append(t.n1).append(" 只 · 上涨率 ")
                    .append(Fmt.fmt(t.upRate1, 1)).append("% · 次日均幅 ").append(signed(t.avgNx1)).append("%");
            if (t.small) b.append("（样本不足，仅陈列不下结论）");
            if (Strong.watchPending() > 0) b.append(" · 仍在跟踪 ").append(Strong.watchPending()).append(" 只");
            TextView s = mk(11, GY, false);
            s.setText(b.toString());
            s.setPadding(0, 0, 0, dp(6));
            paneTrack.addView(s);
        }
        List<Strong.TWatch> watch = Strong.watch();
        List<Strong.TWatch> act = new ArrayList<Strong.TWatch>();
        List<Strong.TWatch> warn = new ArrayList<Strong.TWatch>();
        List<Strong.TWatch> arch = new ArrayList<Strong.TWatch>();
        for (Strong.TWatch w : watch) {
            if ("archived".equals(w.stage)) arch.add(w);
            else if ("warn".equals(w.stage)) warn.add(w);
            else act.add(w);
        }
        watchBlock(paneTrack, "跟踪中 · " + act.size(), act);
        watchBlock(paneTrack, "预警 · " + warn.size(), warn);
        watchBlock(paneTrack, "已归档 · " + arch.size(), arch);

        List<Strong.TSettled> all = Strong.settled();
        if (all.isEmpty() && watch.isEmpty()) {
            paneTrack.addView(States.blank(this, "暂无跟踪样本", "入选样本进入跟踪池后在此陈列，缺数留空不补 0。"));
            return;
        }
        List<Strong.TSettled> good = new ArrayList<Strong.TSettled>(), bad = new ArrayList<Strong.TSettled>(), idle = new ArrayList<Strong.TSettled>();
        for (Strong.TSettled s : all) {
            int g = Strong.settledGroup(s);
            if (g == Strong.ST_STRONG) good.add(s);
            else if (g == Strong.ST_BAD) bad.add(s);
            else idle.add(s);
        }
        settledBlock(paneTrack, "复盘 · 走强 / 稳住", good);
        settledBlock(paneTrack, "复盘 · 走弱 / 走坏", bad);
        settledBlock(paneTrack, "复盘 · 未分档", idle);
    }

    void watchBlock(LinearLayout pane, String title, List<Strong.TWatch> rows) {
        if (rows.isEmpty()) return;
        TextView h = mk(13, TX, true);
        h.setText(title + " 只");
        h.setPadding(0, dp(8), 0, dp(4));
        pane.addView(h);
        for (Strong.TWatch w : rows) pane.addView(watchRow(w));
    }

    View watchRow(final Strong.TWatch w) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(5);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(w.nm + "  " + w.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        if (w.nx1 != null) {
            TextView nx = mk(13, chColor(w.nx1), true);
            nx.setText("T+1 " + signed(w.nx1) + "%");
            l1.addView(nx);
        }
        card.addView(l1);

        // meta 顺序对齐 PC 台账行：阶段 · 状态 · 第N天 · 入池日 · 池型 · 板块（纯展示，不改判定口径）
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(3), 0, 0);
        TextView stg = mk(10, stageColor(w.stage), true);
        stg.setText(stageLabel(w.stage));
        stg.setPadding(dp(6), dp(1), dp(6), dp(1));
        meta.addView(stg);
        TextView st = mk(10, statusColor(w.curStatus), true);
        st.setText(statusLabel(w.curStatus));
        st.setPadding(dp(6), dp(1), dp(6), dp(1));
        meta.addView(st);
        TextView day = mk(10, GY2, false);
        day.setText("第 " + w.dayNo + " 天");
        day.setPadding(dp(6), dp(1), dp(6), dp(1));
        meta.addView(day);
        if (!w.d0.isEmpty()) {
            TextView d0 = mk(10, GY2, false);
            d0.setText("入池 " + fmtDay(w.d0));
            d0.setPadding(dp(6), dp(1), dp(6), dp(1));
            meta.addView(d0);
        }
        if (!w.pool.isEmpty()) {
            TextView pk = mk(10, GY2, false);
            pk.setText(w.pool);
            pk.setPadding(dp(6), dp(1), dp(6), dp(1));
            meta.addView(pk);
        }
        if (!w.board.isEmpty()) {
            TextView bk = mk(10, BL, true);
            bk.setText(w.board);
            bk.setPadding(dp(6), dp(1), dp(6), dp(1));
            bk.setClickable(true);
            bk.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = Router.block(StrongActivity.this);
                    i.putExtra("bname", w.board);
                    i.putExtra("code", w.c);
                    i.putExtra("nm", w.nm);
                    startActivity(i);
                }
            });
            meta.addView(bk);
        }
        card.addView(meta);

        if (!w.traj.isEmpty()) {
            // T10/D1：轨迹点收成迷你折线/点条；点击弹逐日明细（日期/涨幅/量比/距MA5），不标指令价位。
            TrajMini mini = new TrajMini(this, w.traj);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = dp(3);
            mini.setLayoutParams(mp);
            card.addView(mini);
        }

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, w.c));
            }
        });
        return card;
    }

    static String statusLabel(String st) {
        if ("strong".equals(st)) return "走强";
        if ("hold".equals(st)) return "承接";
        if ("weak".equals(st)) return "走弱";
        if ("bad".equals(st)) return "破位";
        return "待观察";
    }

    int statusColor(String st) {
        if ("strong".equals(st)) return KEY;
        if ("hold".equals(st)) return BL;
        if ("weak".equals(st)) return DN;
        if ("bad".equals(st)) return STOP;
        return GY2;
    }

    void settledBlock(LinearLayout pane, String title, List<Strong.TSettled> rows) {
        if (rows.isEmpty()) return;
        TextView h = mk(13, TX, true);
        h.setText(title + " · " + rows.size() + " 只");
        h.setPadding(0, dp(8), 0, dp(4));
        pane.addView(h);
        for (Strong.TSettled s : rows) pane.addView(settledRow(s));
    }

    View settledRow(final Strong.TSettled s) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(5);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(s.nm + "  " + s.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        if (!s.ovt.isEmpty()) {
            TextView og = mk(10, tierColor(s.ovt), true);
            og.setText(tierLabel(s.ovt));
            og.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(og);
        }
        TextView nx = mk(13, chColor(s.nx1), true);
        nx.setText("T+1 " + signed(s.nx1) + "%");
        l1.addView(nx);

        // 回溯行（跨日 / 板数 / 主力 / 走妖标记，事后回溯）默认收起，角标切换。
        final LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.GONE);
        final TextView toggle = mk(10, BL, true);
        toggle.setText("▸");
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = back.getVisibility() == View.VISIBLE;
                back.setVisibility(now ? View.GONE : View.VISIBLE);
                toggle.setText(now ? "▸" : "▾");
            }
        });
        l1.addView(toggle);
        card.addView(l1);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(3), 0, 0);
        if (!s.board.isEmpty()) {
            TextView bk = mk(10, BL, true);
            bk.setText(s.board);
            bk.setPadding(dp(6), dp(1), dp(6), dp(1));
            bk.setClickable(true);
            bk.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = Router.block(StrongActivity.this);
                    i.putExtra("bname", s.board);
                    i.putExtra("code", s.c);
                    i.putExtra("nm", s.nm);
                    startActivity(i);
                }
            });
            meta.addView(bk);
        }
        card.addView(meta);

        StringBuilder s2 = new StringBuilder();
        s2.append(fmtDay(s.d)).append(" → ").append(fmtDay(s.d1));
        if (s.prevLu > 0) s2.append(" · 昨").append(s.prevLu).append("板");
        s2.append(" · 5日主力 ").append(Fmt.fmt(s.f5, 2)).append("亿");
        if (s.hi4 != null || s.dd4 != null) {
            String hi = s.hi4 == null ? "—" : signed(s.hi4) + "%";
            String dd = s.dd4 == null ? "—" : signed(s.dd4) + "%";
            s2.append(" · 区间高 ").append(hi).append(" / 低 ").append(dd);
        }
        if (s.ok4) s2.append(" · 走妖");
        TextView m2 = mk(10, GY2, false);
        m2.setText("回溯 · " + s2.toString());
        m2.setPadding(0, dp(3), 0, 0);
        back.addView(m2);
        card.addView(back);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, s.c));
            }
        });
        return card;
    }

    /** 分段角标：今日只数 / 链节点数 / 逐日只数 / 台账只数 / 创业板次日只数。 */
    void refreshTabs() {
        int t1 = Strong.pullback().size() + Strong.shouyin().size();
        int t2 = 0;
        for (Strong.DChain ch : Strong.dailyChains()) t2 += ch.nodes.size();
        int t3 = 0;
        for (Strong.DDay d : Strong.dailyDays()) t3 += d.rows.size();
        String[] labels = {TAB_NAMES[0] + " " + t1, TAB_NAMES[1] + " " + t2,
                TAB_NAMES[2] + " " + t3, TAB_NAMES[3] + " " + Strong.settled().size(),
                TAB_NAMES[4] + " " + (Strong.cyb().size() + Strong.cybRisk().size()),
                TAB_NAMES[5] + " " + Strong.low().size()};
        for (int i = 0; i < tabs.size(); i++) tabs.get(i).setText(labels[i]);
    }

    /** T3 跨批对照：上半 DLink 小结卡，下半按日折叠分组；日组内按梯队→板数→涨幅排序；不进选型、不出买卖点。 */
    void renderDaily() {
        // T9/G6：按日期建批次索引，供承接档迁移矩阵昨×今计数（关联键=code）。
        Map<String, List<Strong.DRow>> daysMap = new HashMap<String, List<Strong.DRow>>();
        for (Strong.DDay dd : Strong.dailyDays()) {
            List<Strong.DRow> rs = new ArrayList<Strong.DRow>(dd.rows);
            daysMap.put(dd.d, rs);
        }
        List<Strong.DLink> links = Strong.dailyLinks();
        for (int i = links.size() - 1; i >= 0; i--) renderLink(links.get(i), daysMap);   /* 时间新的对照排前面，与 PC 对齐 */

        List<Strong.DDay> days = Strong.dailyDays();
        for (int i = days.size() - 1; i >= 0; i--) {
            final Strong.DDay dd = days.get(i);
            final boolean open = (i == days.size() - 1); // 默认仅最新一批展开，其余收起
            final LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setVisibility(open ? View.VISIBLE : View.GONE);
            final String base = fmtDay(dd.d) + " · " + dd.n + " 只（回踩 " + dd.pb + " / 首阴 " + dd.sy + "）";
            final TextView dh = mk(12, TX, true);
            dh.setText((open ? "▾ " : "▸ ") + base);
            dh.setPadding(0, dp(10), 0, dp(4));
            dh.setClickable(true);
            dh.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean now = box.getVisibility() == View.VISIBLE;
                    box.setVisibility(now ? View.GONE : View.VISIBLE);
                    dh.setText((now ? "▸ " : "▾ ") + base);
                }
            });
            paneLink.addView(dh);
            List<Strong.DRow> ordered = new ArrayList<Strong.DRow>(dd.rows);
            ordered.sort(rowCmp);
            for (Strong.DRow r : ordered) box.addView(dRow(r));
            paneLink.addView(box);
        }
    }

    /** 跨批日组内排序：梯队 tier 1→4 在前，板数 lu 高在前，涨幅 ch 高在前；仅陈列排序，不改筛选口径。 */
    static final Comparator<Strong.DRow> rowCmp = new Comparator<Strong.DRow>() {
        @Override public int compare(Strong.DRow a, Strong.DRow b) {
            int t = Integer.compare(a.tier, b.tier);
            if (t != 0) return t;
            int l = Integer.compare(b.lu, a.lu);
            if (l != 0) return l;
            return Double.compare(b.ch, a.ch);
        }
    };

    /* ===== 跨批对照分层重排：摘要条 + 高度对比 + 矩阵 + T+1 档卡；点按格弹本组票名 ===== */
    void renderLink(Strong.DLink lk, Map<String, List<Strong.DRow>> daysMap) {
        List<Strong.DRow> prevRows = daysMap.get(lk.dp);
        List<Strong.DRow> curRows = daysMap.get(lk.dc);
        if (prevRows == null) prevRows = new ArrayList<Strong.DRow>();
        if (curRows == null) curRows = new ArrayList<Strong.DRow>();

        Map<String, Strong.DRow> cur = new HashMap<String, Strong.DRow>();
        for (Strong.DRow r : curRows) if (!r.c.isEmpty()) cur.put(r.c, r);
        final String[] keys = {"1", "2", "3", ">=4"}, cols = {"1", "2", "3", ">=4", "out"};
        Map<String, Map<String, Integer>> m = new HashMap<String, Map<String, Integer>>();
        for (String pk : keys) { Map<String, Integer> row = new HashMap<String, Integer>(); for (String ck : cols) row.put(ck, 0); m.put(pk, row); }
        int prevN = 0, repeatN = 0;
        for (Strong.DRow r : prevRows) {
            String pk = mtxTierKey(r.tier), ck = cur.containsKey(r.c) ? mtxTierKey(cur.get(r.c).tier) : "out";
            Map<String, Integer> row = m.get(pk); if (row == null) continue;
            row.put(ck, row.get(ck) + 1); prevN++; if (!"out".equals(ck)) repeatN++;
        }
        final int outN = prevN - repeatN;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8); card.setLayoutParams(cp);

        TextView day = mk(11, TX, true);
        day.setText(fmtDay(lk.dp) + " → " + fmtDay(lk.dc));
        card.addView(day);

        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.addView(linkPill("昨 " + prevN + " → 今 " + lk.nCur));
        pills.addView(linkPill("复现率 " + Math.round(lk.repeatRate * 100) + "%"));
        pills.addView(linkPill("接力 " + lk.relay.size() + " 组"));
        pills.addView(linkPill("留存 " + repeatN + " · 掉出 " + outN));
        card.addView(pills);

        TextView fn = mk(10, GY2, false);
        fn.setText("复现 " + lk.repeat.size() + " · 同板接力 " + lk.relay.size() + " 组 · 掉出 " + outN);
        fn.setPadding(0, dp(2), 0, 0); card.addView(fn);

        card.addView(linkHgtCard(prevRows, curRows));

        View mtx = matrixBlock(lk, daysMap, m, prevRows, cur, prevN, repeatN);
        if (mtx != null) card.addView(mtx);

        if (!lk.repeat.isEmpty()) {
            TextView rp = mk(10, BL, false);
            rp.setText("复现：" + joinCodes(lk.repeat));
            rp.setPadding(0, dp(3), 0, 0); card.addView(rp);
        }
        for (Strong.Relay rel : lk.relay) {
            TextView rl = mk(10, GY2, false);
            rl.setText("接力 · " + rel.board + "：" + joinCodes(rel.prev) + " → " + joinCodes(rel.cur));
            rl.setPadding(0, dp(2), 0, 0); card.addView(rl);
        }

        View ov = linkOvtCard(lk.ovtStat, prevRows);
        if (ov != null) card.addView(ov);

        paneLink.addView(card);
    }

    private TextView linkPill(String s) {
        TextView t = mk(10, GY, false);
        t.setText(s);
        t.setBackgroundColor(Palette.CHIP_BG);
        t.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6); lp.topMargin = dp(4);
        t.setLayoutParams(lp);
        return t;
    }

    /** 高度对比：昨/今两行 × 四档横条；点按格弹本组票名。 */
    private View linkHgtCard(List<Strong.DRow> prevRows, List<Strong.DRow> curRows) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(6), dp(8), dp(6));
        box.setBackgroundColor(Palette.CELL);
        TextView title = mk(10, TX, true); title.setText("连板高度前后对比"); box.addView(title);

        int[] pc = new int[4], cc = new int[4];
        for (Strong.DRow r : prevRows) pc[Math.min(r.tier, 4) - 1]++;
        for (Strong.DRow r : curRows) cc[Math.min(r.tier, 4) - 1]++;
        int max = 1; for (int x : pc) if (x > max) max = x; for (int x : cc) if (x > max) max = x;
        String[] lab = {"1板", "2板", "3板", "≥4板"};

        LinearLayout head = new LinearLayout(this); head.setOrientation(LinearLayout.HORIZONTAL);
        head.addView(mtxHead("昨＼今", 0f));
        for (int k = 0; k < 4; k++) head.addView(mtxHead(lab[k], 1f));
        box.addView(head);

        box.addView(hgtRow("昨日", pc, prevRows, max));
        box.addView(hgtRow("今日", cc, curRows, max));
        return box;
    }

    private LinearLayout hgtRow(String lab, int[] cnt, List<Strong.DRow> rows, int max) {
        LinearLayout rr = new LinearLayout(this); rr.setOrientation(LinearLayout.HORIZONTAL);
        rr.addView(mtxHead(lab, 0f));
        String[] keys = {"1", "2", "3", ">=4"};
        for (int k = 0; k < 4; k++) {
            final int n = cnt[k];
            final String key = keys[k];
            List<Strong.DRow> grp = pickLu(rows, key);
            LinearLayout cell = mtxStockCell(n, false, grp);
            cell.setClickable(true);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    linkPickDialog(lab + " · " + key + "板", pickLu(rows, key));
                }
            });
            rr.addView(cell);
        }
        return rr;
    }

    /** T+1 去向档卡：六档条带，均幅红绿、胜率、只数；小样本置灰标 *；点按弹本组票名。 */
    private View linkOvtCard(Map<String, Strong.OvStat> ovt, List<Strong.DRow> prevRows) {
        if (ovt == null || ovt.isEmpty()) return null;
        String[] order = {"strong", "hold", "flat", "down", "weak", "broken"};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(6), dp(8), dp(6));
        box.setBackgroundColor(Palette.CELL);
        LinearLayout th = new LinearLayout(this); th.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = mk(10, TX, true); title.setText("昨日票 T+1 去向");
        TextView note = mk(9, GY2, false); note.setText("事后回溯 · 非未来传导 · 观察参考非指令");
        th.addView(title); th.addView(note); box.addView(th);

        for (String k : order) {
            final Strong.OvStat st = ovt.get(k); if (st == null) continue;
            final String kk = k;
            TextView row = mk(10, st.small ? GY2 : TX, false);
            row.setText(tierLabel(kk) + "  " + st.n + " 只  均 " + signed(st.avg1) + "%  胜率 "
                    + Math.round(st.win) + "%" + (st.small ? " *" : ""));
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    linkPickDialog(tierLabel(kk), pickOvt(prevRows, kk));
                }
            });
            box.addView(row);
        }
        return box;
    }

    private List<Strong.DRow> pickTier(List<Strong.DRow> rows, String key) {
        List<Strong.DRow> out = new ArrayList<Strong.DRow>();
        for (Strong.DRow r : rows) if (mtxTierKey(r.tier).equals(key)) out.add(r);
        return out;
    }
    /* 高度卡按板高 lu（prev_lu 连板数）分组，与后端 height_dist 同口径；非 tier 承接档 */
    private List<Strong.DRow> pickLu(List<Strong.DRow> rows, String key) {
        List<Strong.DRow> out = new ArrayList<Strong.DRow>();
        for (Strong.DRow r : rows) if (hgtKey(r.lu).equals(key)) out.add(r);
        return out;
    }
    private List<Strong.DRow> pickOvt(List<Strong.DRow> rows, String key) {
        List<Strong.DRow> out = new ArrayList<Strong.DRow>();
        for (Strong.DRow r : rows) if (key.equals(r.ovt)) out.add(r);
        return out;
    }
    private List<Strong.DRow> pickMtx(List<Strong.DRow> prevRows, Map<String, Strong.DRow> cur, String pk, String ck) {
        List<Strong.DRow> out = new ArrayList<Strong.DRow>();
        for (Strong.DRow r : prevRows) {
            if (!mtxTierKey(r.tier).equals(pk)) continue;
            if ("out".equals(ck)) { if (!cur.containsKey(r.c)) out.add(r); }
            else { Strong.DRow c = cur.get(r.c); if (c != null && mtxTierKey(c.tier).equals(ck)) out.add(r); }
        }
        return out;
    }

    /** 半屏票名列表：本地回查，空组显「无」；点票名进详情，不接下单链路。 */
    private void linkPickDialog(String title, List<Strong.DRow> rows) {
        final Dialog dg = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        int sh = getResources().getDisplayMetrics().heightPixels;
        int half = (int) (sh * 0.56);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        View mask = new View(this); mask.setBackgroundColor(Palette.MASK);
        mask.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dg.dismiss(); } });
        root.addView(mask, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(CARD);
        float r = getResources().getDisplayMetrics().density * 14;
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, half));
        root.addView(panel);

        LinearLayout head = new LinearLayout(this); head.setOrientation(LinearLayout.HORIZONTAL);
        head.setPadding(dp(16), dp(10), dp(12), dp(6));
        TextView t = mk(13, TX, true); t.setText(title);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(t);
        TextView close = mk(16, GY2, false); close.setText("✕");
        close.setPadding(dp(10), dp(2), dp(2), dp(2));
        close.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dg.dismiss(); } });
        head.addView(close); panel.addView(head);

        TextView note = mk(9, GY2, false);
        note.setText("本组票名为本地回查陈列；观察参考，非买卖指令、非目标价、不承诺收益。");
        note.setPadding(dp(16), 0, dp(16), dp(6)); panel.addView(note);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        if (rows == null || rows.isEmpty()) {
            TextView e = mk(10, GY2, false); e.setText("本组无票（缺数显 —，不补 0）");
            e.setPadding(dp(16), dp(6), dp(16), dp(6)); list.addView(e);
        } else {
            for (final Strong.DRow x : rows) {
                LinearLayout pl = new LinearLayout(this); pl.setOrientation(LinearLayout.HORIZONTAL);
                pl.setPadding(dp(16), dp(6), dp(16), dp(6));
                TextView nm = mk(12, TX, false); nm.setText(x.nm + "  " + x.c);
                nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                pl.addView(nm);
                TextView ch = mk(12, chColor(x.ch), true); ch.setText(signed(x.ch) + "%");
                pl.addView(ch);
                pl.setClickable(true);
                pl.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        startActivity(Router.detail(StrongActivity.this, x.c));
                        dg.dismiss();
                    }
                });
                list.addView(pl);
            }
        }
        sv.addView(list); panel.addView(sv);

        dg.setContentView(root); dg.show();
    }

    /** T9/G6 档位键：tier≥4 归一 ≥4，缺档按 ≥4（与 PC tierKey 同口径），不造空。 */
    static String mtxTierKey(int tier) { return tier >= 4 ? ">=4" : String.valueOf(tier); }
    /* 板高键：lu=prev_lu，≥4 归一 >=4 */
    static String hgtKey(int lu) { return lu >= 4 ? ">=4" : String.valueOf(lu); }

    /** 承接档迁移矩阵：昨档（纵）× 今档（横）计数；格内不塞均幅/胜率（小样本纪律）；点按格弹票名。 */
    private View matrixBlock(Strong.DLink lk, Map<String, List<Strong.DRow>> daysMap,
                             Map<String, Map<String, Integer>> m, List<Strong.DRow> prevRows,
                             Map<String, Strong.DRow> cur, int prevN, int repeatN) {
        if (prevRows.isEmpty()) return null;
        final String[] keys = {"1", "2", "3", ">=4"}, cols = {"1", "2", "3", ">=4", "out"};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(4); box.setLayoutParams(bp);

        String[] headLab = {"1", "2", "3", "≥4", "掉出"};
        LinearLayout hr = mtxRow();
        hr.addView(mtxHead("昨＼今", 0f));
        for (String h : headLab) hr.addView(mtxHead(h, 1f));
        box.addView(hr);

        for (int i = 0; i < keys.length; i++) {
            final String pk = keys[i];
            LinearLayout rr = mtxRow();
            rr.addView(mtxHead(pk + "板", 0f));
            Map<String, Integer> row = m.get(pk);
            for (final String ck : cols) {
                final int n = row == null ? 0 : row.get(ck);
                boolean out = "out".equals(ck);
                List<Strong.DRow> grp = pickMtx(prevRows, cur, pk, ck);
                LinearLayout cell = mtxStockCell(n, out, grp);
                cell.setClickable(true);
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        linkPickDialog(pk + "板 → " + ("out".equals(ck) ? "掉出" : ck + "板"),
                                pickMtx(prevRows, cur, pk, ck));
                    }
                });
                rr.addView(cell);
            }
            box.addView(rr);
        }

        TextView cap = mk(9, GY2, false);
        cap.setPadding(0, dp(3), 0, 0);
        cap.setText("承接档迁移：昨批 " + prevN + " 只 → 今批在榜 " + repeatN +
                " 只、掉出 " + (prevN - repeatN) + " 只；* 格内 n<40 为小样本只陈列不下结论。"
                + "迁移为两批之间事后分布，非未来传导，不构成买卖建议。");
        box.addView(cap);
        return box;
    }

    private LinearLayout mtxRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView mtxHead(String text, float weight) {
        TextView t = mk(9, GY2, false);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(20), weight);
        if (weight == 0f) lp.width = dp(34);
        t.setLayoutParams(lp);
        t.setText(text);
        return t;
    }

    private TextView mtxCell(int n, boolean out) {
        TextView t = mk(10, n == 0 ? GY2 : (n < 40 ? GY : TX), n >= 40);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(20), 1f);
        t.setLayoutParams(lp);
        String txt = String.valueOf(n);
        if (n > 0 && n < 40) txt = n + "*";
        if (out && n > 0) t.setTextColor(STOP);
        t.setText(txt);
        return t;
    }

    /** 对照格：计数行 + 直显票名清单（nm+c + 涨幅，点票名进详情）；空组不出清单行。 */
    private LinearLayout mtxStockCell(int n, boolean out, List<Strong.DRow> rows) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(mtxCell(n, out));
        if (rows == null) return box;
        for (final Strong.DRow x : rows) {
            LinearLayout pl = new LinearLayout(this);
            pl.setOrientation(LinearLayout.HORIZONTAL);
            pl.setPadding(dp(2), dp(1), dp(2), dp(1));
            TextView nm = mk(9, TX, false);
            nm.setText(x.nm + " " + x.c);
            nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            pl.addView(nm);
            TextView ch = mk(9, chColor(x.ch), true);
            ch.setText(signed(x.ch) + "%");
            pl.addView(ch);
            pl.setClickable(true);
            pl.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    startActivity(Router.detail(StrongActivity.this, x.c));
                }
            });
            box.addView(pl);
        }
        return box;
    }

    /** T2 题材链纵向流：按板块归并，链头标状态，节点按日串联；只读观察，弱 edge 不进选型。 */
    void renderChains() {
        List<Strong.DChain> chains = Strong.dailyChains();
        if (chains == null || chains.isEmpty()) {
            paneChain.addView(States.blank(this, "题材链尚未生成", "缺表留空，不补 0、不造数"));
            return;
        }
        TextView head = mk(12, TX, true);
        head.setText("题材链 · 板块接力（只读观察，弱 edge 不进选型）");
        head.setPadding(0, dp(10), 0, dp(4));
        paneChain.addView(head);
        TextView leg = mk(10, GY2, false);
        leg.setText("角色：龙头 / 补涨 / 反包 / 新面孔 / 掉队；灰色梯队为背景档。按妖股四态 / 台账三档分桶：接力延续 / 预警走弱 / 观察单点 / 已归档，后两桶默认收起。");
        leg.setPadding(0, dp(2), 0, dp(4));
        paneChain.addView(leg);

        List<Strong.DChain> relay = new ArrayList<Strong.DChain>(), ebb = new ArrayList<Strong.DChain>(),
                solo = new ArrayList<Strong.DChain>(), arch = new ArrayList<Strong.DChain>();
        for (Strong.DChain ch : chains) {
            String st = ch.stage == null ? "" : ch.stage;
            String gd = ch.grade == null ? "" : ch.grade;
            if ("archived".equals(st)) arch.add(ch);
            else if ("warn".equals(st) || "ST_BAD".equals(gd)) ebb.add(ch);
            else if ("strong".equals(st) || "ST_STRONG".equals(gd)) relay.add(ch);
            else solo.add(ch);
        }
        chainBucket(paneChain, "接力 / 延续 · " + relay.size() + " 条", relay, TX, false);
        chainBucket(paneChain, "预警 / 走弱 · " + ebb.size() + " 条", ebb, GY, false);
        chainBucket(paneChain, "观察中 / 单点 · " + solo.size() + " 条", solo, GY2, true);
        chainBucket(paneChain, "已归档 · " + arch.size() + " 条", arch, GY2, true);
    }

    /** 四态文案/配色，复用妖股池口径：active 观察中 / strong 走强中 / warn 预警 / archived 已归档。 */
    static String stageLabel(String st) {
        if ("strong".equals(st)) return "走强中";
        if ("warn".equals(st)) return "预警";
        if ("archived".equals(st)) return "已归档";
        return "观察中";
    }

    int stageColor(String st) {
        if ("strong".equals(st)) return KEY;
        if ("warn".equals(st)) return DN;
        if ("archived".equals(st)) return GY2;
        return GY;
    }

    /** 题材链分桶：桶头 + 容器；collapsed 时整桶默认收起（孤立新面孔降噪），点开展开。 */
    void chainBucket(LinearLayout pane, String title, List<Strong.DChain> list, int headColor, boolean collapsed) {
        if (list.isEmpty()) return;
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        final TextView h = mk(12, headColor, true);
        h.setText((collapsed ? "▸ " : "▾ ") + title);
        h.setPadding(0, dp(8), 0, dp(4));
        h.setClickable(true);
        h.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = box.getVisibility() == View.VISIBLE;
                box.setVisibility(now ? View.GONE : View.VISIBLE);
                h.setText((now ? "▸ " : "▾ ") + title);
            }
        });
        pane.addView(h);
        for (Strong.DChain ch : list) box.addView(chainCard(ch));
        pane.addView(box);
    }

    View chainCard(Strong.DChain ch) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8);
        card.setLayoutParams(cp);

        Set<String> days = new HashSet<String>();
        for (Strong.DNode n : ch.nodes) days.add(n.d);
        String st = stateLabel(ch.state);
        final int nodeN = ch.nodes.size();
        final boolean open = nodeN < 4; // 长链（≥4 节点）默认收起降噪，短链直接展开
        StringBuilder baseB = new StringBuilder(ch.board);
        if (!"active".equals(ch.stage) && !ch.stage.isEmpty()) baseB.append(" · ").append(stageLabel(ch.stage));
        if (ch.single) baseB.append(" · 单点观察");
        if (!st.isEmpty()) baseB.append(" · ").append(st);
        baseB.append("　").append(nodeN).append(" 节点 / ").append(days.size()).append(" 天");
        final String base = baseB.toString();
        final TextView h = mk(12, TX, true);
        h.setText((open ? "▾ " : "▸ ") + base);
        h.setClickable(true);
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(open ? View.VISIBLE : View.GONE);
        h.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = box.getVisibility() == View.VISIBLE;
                box.setVisibility(now ? View.GONE : View.VISIBLE);
                h.setText((now ? "▸ " : "▾ ") + base);
            }
        });
        card.addView(h);

        // 对齐 PC：节点先按日期升序，同日期按角色 rank（龙头→反包→补涨→新面孔→掉队）；不改口径，仅陈列排序。
        List<Strong.DNode> ordered = new ArrayList<Strong.DNode>(ch.nodes);
        ordered.sort(new Comparator<Strong.DNode>() {
            @Override public int compare(Strong.DNode a, Strong.DNode b) {
                String da = a.d == null ? "" : a.d, db = b.d == null ? "" : b.d;
                int byDay = da.compareTo(db);
                if (byDay != 0) return byDay;
                return roleRank(a.actRole) - roleRank(b.actRole);
            }
        });
        for (Strong.DNode n : ordered) box.addView(chainNode(n));
        card.addView(box);
        return card;
    }

    /** 角色排序 rank，口径同 PC chainRoleRank：龙头 0 / 反包 1 / 补涨 2 / 新面孔 3 / 掉队 4，缺角色 5。 */
    static int roleRank(List<String> roles) {
        int r = 5;
        if (roles == null) return r;
        for (String x : roles) {
            int o;
            if ("龙头".equals(x)) o = 0;
            else if ("反包".equals(x)) o = 1;
            else if ("补涨".equals(x)) o = 2;
            else if ("新面孔".equals(x)) o = 3;
            else if ("掉队".equals(x)) o = 4;
            else continue;
            if (o < r) r = o;
        }
        return r;
    }

    View chainNode(final Strong.DNode n) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int mainColor = n.alive ? TX : GY2;
        TextView nm = mk(12, mainColor, false);
        nm.setText(fmtDay(n.d) + " " + n.nm + " " + n.c + (n.alive ? "" : " 离榜"));
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(nm);
        for (String a : n.actRole) row.addView(roleTag(a, n.alive ? actColor(a) : GY2));
        TextView ch = mk(12, n.alive ? chColor(n.ch) : GY2, true);
        ch.setText(signed(n.ch) + "%");
        row.addView(ch);
        TextView dayTag = mk(9, GY2, false);
        dayTag.setText("当日");
        row.addView(dayTag);

        // 回溯行（量能偏离 + T+1/T+4，事后回溯）默认收起，角标切换；角标点击不进详情。
        final LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.GONE);
        final TextView toggle = mk(10, BL, true);
        toggle.setText("▸");
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = back.getVisibility() == View.VISIBLE;
                back.setVisibility(now ? View.GONE : View.VISIBLE);
                toggle.setText(now ? "▸" : "▾");
            }
        });
        row.addView(toggle);
        card.addView(row);

        StringBuilder s1 = new StringBuilder();
        if (!n.tierRole.isEmpty()) s1.append(n.tierRole);
        if (n.lu > 0) s1.append(s1.length() > 0 ? " · " : "").append("昨").append(n.lu).append("板");
        if (n.streak > 1) s1.append(s1.length() > 0 ? " · " : "").append("在榜 ").append(n.streak).append(" 批");
        if (!n.ovt.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append("承接 ").append(tierLabel(n.ovt));
        if (!n.stage.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(stageLabel(n.stage));
        if (!n.prevNode.isEmpty()) {
            String pv = "接自 " + tagCode(n.prevNode) + (n.edge.isEmpty() ? "" : "（" + edgeLabel(n.edge) + "）");
            s1.append(s1.length() > 0 ? " · " : "").append(pv);
        }
        if (s1.length() > 0) {
            TextView meta1 = mk(10, n.alive ? GY : GY2, false);
            meta1.setText(s1.toString());
            meta1.setPadding(0, dp(2), 0, 0);
            card.addView(meta1);
        }

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(n.f5, 2)).append("亿");
        if (n.vr != 0) {
            s2.append(" · 量比 ").append(Fmt.fmt(n.vr, 2));
            s2.append(" · 距MA5 ").append(Fmt.fmt(n.ma5d, 1)).append("%");
            s2.append(" · 距20高 ").append(Fmt.fmt(n.dd, 1)).append("%");
        }
        if (n.nx1 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+1 ").append(signed(n.nx1)).append("%");
        if (n.nx4 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+4 ").append(signed(n.nx4)).append("%");
        if (s2.length() > 0) {
            TextView meta2 = mk(10, GY2, false);
            meta2.setText("回溯 · " + s2.toString());
            meta2.setPadding(0, dp(2), 0, 0);
            back.addView(meta2);
        }
        card.addView(back);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, n.c));
            }
        });
        return card;
    }

    int actColor(String a) {
        if ("龙头".equals(a)) return KEY;
        if ("补涨".equals(a)) return PUR;
        if ("反包".equals(a)) return UP;
        if ("新面孔".equals(a)) return BL;
        if ("掉队".equals(a)) return STOP;
        return GY2;
    }

    TextView roleTag(String a, int color) {
        TextView t = mk(10, color, true);
        t.setText(a);
        t.setPadding(dp(6), dp(1), dp(6), dp(1));
        return t;
    }

    static String stateLabel(String s) {
        if ("continue".equals(s)) return "延续";
        if ("diverge".equals(s)) return "分歧";
        if ("reversal".equals(s)) return "反包";
        if ("relay".equals(s)) return "接力";
        if ("ebb".equals(s)) return "退潮";
        return "";
    }

    static String edgeLabel(String e) {
        if ("L1".equals(e)) return "同票回归";
        if ("L2".equals(e)) return "同板接力";
        return "";
    }

    View dRow(final Strong.DRow r) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(6);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(r.nm + "  " + r.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        for (String a : r.actRole) {
            TextView tag = roleTag(a, actColor(a));
            l1.addView(tag);
        }
        if (!r.demon.isEmpty()) {
            TextView dm = mk(11, demonColor(r.demon), true);
            dm.setText("走妖 " + r.demon);
            dm.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(dm);
        }
        TextView ch = mk(13, chColor(r.ch), true);
        ch.setText(signed(r.ch) + "%");
        l1.addView(ch);

        // 回溯行（量能偏离 + T+1/T+4，事后回溯）默认收起，角标切换；角标点击不进详情。
        final LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.GONE);
        final TextView toggle = mk(10, BL, true);
        toggle.setText("▸");
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = back.getVisibility() == View.VISIBLE;
                back.setVisibility(now ? View.GONE : View.VISIBLE);
                toggle.setText(now ? "▸" : "▾");
            }
        });
        l1.addView(toggle);
        card.addView(l1);

        StringBuilder s1 = new StringBuilder();
        if (!r.tierRole.isEmpty()) s1.append(r.tierRole);
        if (!r.board.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(r.board);
        if (r.lu > 0) s1.append(s1.length() > 0 ? " · " : "").append("昨").append(r.lu).append("板");
        if (r.streak > 1) s1.append(s1.length() > 0 ? " · " : "").append("在榜 ").append(r.streak).append(" 批");
        if (!r.ovt.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append("承接 ").append(tierLabel(r.ovt));
        if (r.actRole.isEmpty() && !r.role.isEmpty())
            s1.append(s1.length() > 0 ? " · " : "").append(joinTags(r.role));
        if (s1.length() > 0) {
            TextView meta1 = mk(11, GY, false);
            meta1.setText(s1.toString());
            meta1.setPadding(0, dp(3), 0, 0);
            card.addView(meta1);
        }

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(r.f5, 2)).append("亿");
        if (r.hasVol) {
            s2.append(" · 量比 ").append(Fmt.fmt(r.vr, 2));
            s2.append(" · 距MA5 ").append(Fmt.fmt(r.ma5d, 1)).append("%");
            s2.append(" · 距20高 ").append(Fmt.fmt(r.dd, 1)).append("%");
        }
        if (r.nx1 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+1 ").append(signed(r.nx1)).append("%");
        if (r.nx4 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+4 ").append(signed(r.nx4)).append("%");
        if (s2.length() > 0) {
            TextView meta2 = mk(10, GY2, false);
            meta2.setText("回溯 · " + s2.toString());
            meta2.setPadding(0, dp(2), 0, 0);
            back.addView(meta2);
        }
        card.addView(back);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, r.c));
            }
        });
        return card;
    }

    List<Strong.DRow> latestRows() {
        List<Strong.DDay> days = Strong.dailyDays();
        return days.isEmpty() ? new ArrayList<Strong.DRow>() : days.get(days.size() - 1).rows;
    }

    /** 顶部状态总览：按最新一批的档位/角色归类计数，一眼看出这批偏强还是偏弱。 */
    /** P2 盘中异动事件流：触板 / 放量 / 破位按时间回看；只读浏览，不回改台账档位。scope=strong 只看回踩/首阴在册事件。 */
    void renderEvents(LinearLayout pane, String scope) {
        List<Strong.EvtGroup> groups = Strong.groups(scope);
        TextView h = mk(13, TX, true);
        h.setText("盘中异动  " + (Strong.intradayLive() ? "交易时段" : "盘后")
                + " · 在册 " + Strong.intradayN() + " 只 · 事件 " + groups.size());
        h.setPadding(0, dp(8), 0, dp(4));
        pane.addView(h);
        if (groups.isEmpty()) {
            TextView e = mk(11, GY2, false);
            e.setText("盘中暂无异动（盘后或在册票未触发触板 / 放量 / 破位 / 开板 / 回落 / 突破）");
            e.setPadding(dp(2), dp(2), dp(2), dp(6));
            pane.addView(e);
            return;
        }
        for (Strong.EvtGroup g : groups) pane.addView(evtCard(g));
    }

    View evtCard(final Strong.EvtGroup g) {
        final Strong.Evt e = g.rep;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(5);
        card.setLayoutParams(cp);

        // 新旧高亮：5 分钟内标「新」，≥60 分钟淡化；不删行，仅降视觉权重。
        long ms = evtMs(e);
        long age = ms > 0 ? System.currentTimeMillis() - ms : Long.MAX_VALUE;
        boolean isNew = age >= 0 && age < 5 * 60000;
        boolean isOld = age >= 60 * 60000;
        if (isOld) card.setAlpha(0.6f);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);

        // #646 方向簇双编码：偏强 ↑ / 偏弱 ↓ / 中性 ·，色+形并列，避免仅靠颜色判多空。
        String dir = dirOf(g.types);
        TextView dirTag = mk(12, "up".equals(dir) ? UP : ("down".equals(dir) ? DN : GY2), true);
        dirTag.setText("up".equals(dir) ? "↑" : ("down".equals(dir) ? "↓" : "·"));
        dirTag.setPadding(0, 0, dp(4), 0);
        l1.addView(dirTag);

        for (String t : g.types) {
            TextView chip = mk(10, evtColor(t), true);
            chip.setText(evtLabel(t));
            chip.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(chip);
        }

        TextView nm = mk(13, TX, false);
        String pool = evPoolTag(e.pool);
        nm.setText(e.nm + "  " + e.c + (pool.isEmpty() ? "" : " · " + pool));
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        if (isNew) { TextView nt = mk(9, KEY, true); nt.setText("新"); nt.setPadding(dp(3), 0, dp(3), 0); l1.addView(nt); }
        TextView tm = mk(10, GY2, false);
        tm.setText(evtTime(e));
        tm.setPadding(0, 0, dp(6), 0);
        l1.addView(tm);
        TextView ch = mk(13, chColor(e.chgp), true);
        ch.setText(signed(e.chgp) + "%");
        l1.addView(ch);
        card.addView(l1);

        // #647 事件后演变：事件时→现价涨幅差值（百分点）；偏强事件标守住/失守；缺快照不显，不造值。
        JSONObject last = Strong.lastOf(e.c);
        StringBuilder m2 = new StringBuilder();
        if (e.vr > 0) m2.append("量比 ").append(Fmt.fmt(e.vr, 2));
        String rel = evtRel(e);
        if (!rel.isEmpty()) { if (m2.length() > 0) m2.append(" · "); m2.append(rel); }
        if (last != null && last.has("chgp") && e.chgp != 0) {
            double diff = last.optDouble("chgp", 0) - e.chgp;
            if (m2.length() > 0) m2.append(" · ");
            m2.append((diff >= 0 ? "+" : "")).append(Fmt.fmt(diff, 2));
            if ("up".equals(dir) && last.has("p") && e.p > 0) {
                m2.append(" · ").append(last.optDouble("p", 0) >= e.p ? "守住" : "失守");
            }
        }
        TextView m2v = mk(10, GY2, false);
        m2v.setText(m2.length() > 0 ? m2.toString() : "—");
        m2v.setPadding(0, dp(3), 0, 0);
        card.addView(m2v);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, e.c));
            }
        });
        return card;
    }

    /** #652 方向簇：含强不含弱=up，含弱不含强=down，并存/中性=flat；口径同 PC。 */
    static String dirOf(List<String> types) {
        boolean u = false, d = false;
        for (String t : types) {
            if ("limit".equals(t) || "volbreak".equals(t)) u = true;
            else if ("break".equals(t) || "pullhigh".equals(t) || "blown".equals(t)) d = true;
        }
        if (u && !d) return "up";
        if (d && !u) return "down";
        return "flat";
    }

    static String evPoolTag(String p) {
        if ("pullback".equals(p)) return "回踩";
        if ("shouyin".equals(p)) return "首阴";
        if ("cyb".equals(p)) return "创业";
        if ("low".equals(p)) return "低价";
        if ("demon".equals(p)) return "妖股";
        return "";
    }

    static long evtMs(Strong.Evt e) {
        if (e.qt != null && e.qt.length() >= 12) {
            try { return new java.text.SimpleDateFormat("yyyyMMddHHmm", java.util.Locale.US).parse(e.qt).getTime(); }
            catch (Exception ignore) { }
        }
        return e.ts > 0 ? e.ts : 0;
    }

    /** 相对时间：<1 分钟「刚刚」、<60 分钟「X 分钟前」；≥60 分钟留空；缺时间返空。口径同 PC。 */
    static String evtRel(Strong.Evt e) {
        long ms = evtMs(e);
        if (ms <= 0) return "";
        long diff = System.currentTimeMillis() - ms;
        if (diff < 0) return "刚刚";
        long min = diff / 60000;
        if (min < 1) return "刚刚";
        if (min < 60) return min + " 分钟前";
        return "";
    }

    static String evtLabel(String t) {
        if ("limit".equals(t)) return "板";
        if ("volume".equals(t)) return "量";
        if ("break".equals(t)) return "破";
        if ("blown".equals(t)) return "开板";
        if ("pullhigh".equals(t)) return "回落";
        if ("volbreak".equals(t)) return "突破";
        return t == null ? "" : t;
    }

    int evtColor(String t) {
        if ("limit".equals(t)) return UP;
        if ("volume".equals(t)) return KEY;
        if ("break".equals(t)) return BL;
        if ("blown".equals(t)) return UP;
        if ("pullhigh".equals(t)) return PUR;
        if ("volbreak".equals(t)) return BL;
        return GY2;
    }

    String evtTime(Strong.Evt e) {
        if (e.qt != null && e.qt.length() >= 12) {
            return e.qt.substring(8, 10) + ":" + e.qt.substring(10, 12);
        }
        if (e.ts > 0) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(e.ts);
            return String.format(java.util.Locale.US, "%02d:%02d",
                    cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE));
        }
        return "—";
    }

    void renderOverview(LinearLayout pane) {
        List<Strong.DRow> latest = latestRows();
        if (!latest.isEmpty()) {
            int[] cnt = new int[5];
            for (Strong.DRow d : latest) cnt[Strong.statusCode(d)]++;
            StringBuilder b = new StringBuilder();
            for (int st = 0; st < 5; st++) {
                if (cnt[st] == 0) continue;
                if (b.length() > 0) b.append(" · ");
                b.append(ST_LABEL[st]).append(" ").append(cnt[st]);
            }
            TextView s = mk(11, GY, false);
            s.setText(b.toString());
            s.setPadding(0, 0, 0, dp(6));
            pane.addView(s);
        }
        addSummary(pane);
    }

    /** 今日观察按状态分堆：同一堆内紧凑排列，点击进个股详情；明细指标压在卡片后两行。 */
    /** 创业板次日观察：低位未连板 + 资金/公告/题材事实陈列；独立于强榜两池与妖股池，纯观察不出买卖点。 */
    void renderCyb(LinearLayout pane) {
        List<Strong.Row> rows = Strong.cyb();
        List<Strong.Row> risk = Strong.cybRisk();
        if (rows.isEmpty() && risk.isEmpty()) {
            pane.addView(States.blank(this, "创业板次日观察尚未生成", "低位未连板 · 次日观察；缺表留空，不补 0、不造数"));
            return;
        }
        TextView head = mk(11, GY2, false);
        head.setText("低位未连板 · 次日观察，纯陈列不构成买卖建议；资金为席位/资金流事实标注。");
        head.setPadding(0, dp(2), 0, dp(6));
        pane.addView(head);
        for (Strong.Row r : rows) pane.addView(cybRow(r, false));
        if (!risk.isEmpty()) {
            TextView g = mk(11, STOP, true);
            g.setText("公告风险区 · 命中减持/解禁/预亏/问询/停牌/退市风险，仅陈列类别与日期，不做利好利空叙事");
            g.setPadding(dp(2), dp(6), dp(2), dp(3));
            pane.addView(g);
            for (Strong.Row r : risk) pane.addView(cybRow(r, true));
        }
    }

    /** 2~4 元低价专项观察：价格区间圈定 + ST/退/深跌/流动性/贴新低/公告硬事件严格剔除；独立观察池，纯陈列不出买卖点。 */
    void renderLow(LinearLayout pane) {
        List<Strong.Row> rows = Strong.low();
        if (rows.isEmpty()) {
            pane.addView(States.blank(this, "低价专项观察尚未生成", "2~4元 · 严格剔除 · 次日观察；缺表留空，不补 0、不造数"));
            return;
        }
        TextView head = mk(11, GY2, false);
        head.setText("2~4元 · 严格剔除风险后次日观察；低价不等于低估，纯陈列不构成买卖建议。资金为席位/资金流事实标注。");
        head.setPadding(0, dp(2), 0, dp(6));
        pane.addView(head);
        for (Strong.Row r : rows) pane.addView(cybRow(r, false));
    }

    View cybRow(final Strong.Row r, final boolean risk) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(risk ? HD : CARD);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(5);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(r.name + "  " + r.code);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        if (r.price > 0) {
            TextView px = mk(12, GY, false);
            px.setText(Fmt.fmt(r.price, 2));
            px.setPadding(0, 0, dp(6), 0);
            l1.addView(px);
        }
        TextView ch = mk(13, chColor(r.ch), true);
        ch.setText(signed(r.ch) + "%");
        l1.addView(ch);
        // 四类资金角色标签（事实标注，非硬门槛）；未上榜/无资金方向则不显对应标签。
        cybRoleChip(l1, "游资", PUR, r.youzi);
        cybRoleChip(l1, "主力", BL, r.main);
        cybRoleChip(l1, "机构", KEY, r.org);
        cybRoleChip(l1, "北向", UP, r.north);
        card.addView(l1);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(3), 0, 0);
        if (!r.bname.isEmpty()) {
            TextView bk = mk(10, BL, true);
            bk.setText(r.bname);
            bk.setPadding(dp(6), dp(1), dp(6), dp(1));
            bk.setClickable(true);
            bk.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = Router.block(StrongActivity.this);
                    i.putExtra("bname", r.bname);
                    i.putExtra("code", r.code);
                    i.putExtra("nm", r.name);
                    startActivity(i);
                }
            });
            meta.addView(bk);
        }
        for (String h : r.hard) cybHardChip(meta, h);
        StringBuilder s1 = new StringBuilder();
        if (!r.themeName.isEmpty()) s1.append(r.themeName);
        if (r.hotRank != null) s1.append(s1.length() > 0 ? " · " : "").append("热度 #").append(r.hotRank);
        if (r.zt != null) s1.append(s1.length() > 0 ? " · " : "").append("涨停 ").append(r.zt);
        if (!r.soft.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(joinTags(r.soft));
        if (s1.length() > 0) {
            TextView m = mk(10, GY, false);
            m.setText(s1.toString());
            m.setMaxLines(2);
            m.setEllipsize(TextUtils.TruncateAt.END);
            m.setPadding(dp(6), 0, 0, 0);
            meta.addView(m);
        }
        if (meta.getChildCount() > 0) card.addView(meta);

        String pos = posTagText(r.ma5d, r.dd);
        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(r.f5, 2)).append("亿");
        s2.append(" · 量比 ").append(Fmt.fmt(r.vr, 2));
        s2.append(" · 20日均额 ").append(Fmt.fmt(r.amt, 2)).append("亿");
        if (!pos.isEmpty()) s2.append(" · ").append(pos);
        TextView m2 = mk(10, GY2, false);
        m2.setText(s2.toString());
        m2.setPadding(0, dp(2), 0, 0);
        card.addView(m2);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, r.code));
            }
        });
        return card;
    }

    private void cybRoleChip(LinearLayout row, String label, int color, boolean on) {
        if (!on) return;
        TextView t = mk(10, color, true);
        t.setText(label);
        t.setPadding(dp(6), dp(1), dp(6), dp(1));
        row.addView(t);
    }

    /** 公告硬事件红标（风险区事实类别，非利好利空叙事）。 */
    private void cybHardChip(LinearLayout row, String label) {
        TextView t = mk(10, STOP, true);
        t.setText(label);
        t.setPadding(dp(6), dp(1), dp(6), dp(1));
        row.addView(t);
    }

    void renderTodayGroups(LinearLayout pane) {
        List<Strong.Row> all = new ArrayList<Strong.Row>();
        all.addAll(Strong.pullback());
        all.addAll(Strong.shouyin());
        if (all.isEmpty()) {
            TextView e = mk(11, GY2, false);
            e.setText("今日无标的");
            e.setPadding(dp(2), dp(2), 0, dp(6));
            pane.addView(e);
            return;
        }
        List<List<Strong.Row>> buckets = new ArrayList<List<Strong.Row>>();
        for (int i = 0; i < 5; i++) buckets.add(new ArrayList<Strong.Row>());
        for (Strong.Row r : all) buckets.get(Strong.statusCode(Strong.latestByCode(r.code))).add(r);
        for (int st = 0; st < 5; st++) {
            List<Strong.Row> rows = buckets.get(st);
            if (rows.isEmpty()) continue;
            TextView h = mk(13, TX, true);
            h.setText(ST_LABEL[st] + " · " + rows.size() + " 只");
            h.setPadding(0, dp(8), 0, dp(4));
            pane.addView(h);
            for (Strong.Row r : rows) pane.addView(rowCompact(r));
        }
    }

    View rowCompact(final Strong.Row r) {
        Strong.DRow d = Strong.latestByCode(r.code);
        int st = Strong.statusCode(d);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(5);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(r.name + "  " + r.code);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        TextView tag = mk(10, stColor(st), true);
        tag.setText(ST_LABEL[st]);
        tag.setPadding(dp(6), dp(1), dp(6), dp(1));
        l1.addView(tag);
        if (r.ch >= 9.5) {
            TextView hit = mk(10, KEY, true);
            hit.setText("板");
            hit.setPadding(dp(6), dp(1), dp(6), dp(1));
            hit.setTooltipText("逼近涨停提示；沿用既有闸门，不追封板，非买点");
            l1.addView(hit);
        }
        if (r.price > 0) {
            TextView px = mk(12, GY, false);
            px.setText(Fmt.fmt(r.price, 2));
            px.setPadding(0, 0, dp(6), 0);
            l1.addView(px);
        }
        TextView ch = mk(13, chColor(r.ch), true);
        ch.setText(signed(r.ch) + "%");
        l1.addView(ch);

        // 回溯行（量能偏离 + T+1 三档对照）默认收起，角标切换；角标点击不进详情。
        final LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.GONE);
        final TextView toggle = mk(10, BL, true);
        toggle.setText("▸");
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = back.getVisibility() == View.VISIBLE;
                back.setVisibility(now ? View.GONE : View.VISIBLE);
                toggle.setText(now ? "▸" : "▾");
            }
        });
        l1.addView(toggle);
        card.addView(l1);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(3), 0, 0);
        // T11：板块名标签回链板块视图（BlockActivity 按 bname/code 定位）；只读定位，不跨页带指令。
        if (!r.bname.isEmpty()) {
            TextView bk = mk(10, BL, true);
            bk.setText(r.bname);
            bk.setPadding(dp(6), dp(1), dp(6), dp(1));
            bk.setClickable(true);
            bk.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = Router.block(StrongActivity.this);
                    i.putExtra("bname", r.bname);
                    i.putExtra("code", r.code);
                    i.putExtra("nm", r.name);
                    startActivity(i);
                }
            });
            meta.addView(bk);
        }
        StringBuilder s1 = new StringBuilder();
        if (!r.pool.isEmpty()) s1.append("pb".equals(r.pool) ? "回踩" : "首阴");
        if (r.prevLu > 0) s1.append(s1.length() > 0 ? " · " : "").append("昨").append(r.prevLu).append("板");
        if (r.hotFund) s1.append(s1.length() > 0 ? " · " : "").append("资金确认");
        if (d != null && !d.actRole.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(joinTags(d.actRole));
        if (d != null && d.streak > 1) s1.append(s1.length() > 0 ? " · " : "").append("连续").append(d.streak).append("天");
        if (!r.tags.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(joinTags(r.tags));
        if (s1.length() > 0) {
            TextView m = mk(10, GY, false);
            m.setText(s1.toString());
            m.setMaxLines(2);
            m.setEllipsize(TextUtils.TruncateAt.END);
            m.setPadding(dp(6), 0, 0, 0);
            meta.addView(m);
        }
        if (meta.getChildCount() > 0) card.addView(meta);

        // T14 位置标常驻次行（对齐 PC stPosTags）：MA5 上/下 + 距离%、距高 · 贴高/回落/远离；
        // 末根客观位置回显，缺值/零值不显，不补 0、不写指令价位。
        String pos = posTagText(r.ma5d, r.dd);
        if (!pos.isEmpty()) {
            TextView mPos = mk(10, GY2, false);
            mPos.setText(pos);
            mPos.setPadding(dp(6), dp(2), 0, 0);
            card.addView(mPos);
        }

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(r.f5, 2)).append("亿");
        s2.append(" · 量比 ").append(Fmt.fmt(r.vr, 2));
        s2.append(" · 20日均额 ").append(Fmt.fmt(r.amt, 2)).append("亿");
        TextView m2 = mk(10, GY2, false);
        m2.setText("回溯 · " + s2.toString());
        m2.setPadding(0, dp(2), 0, 0);
        back.addView(m2);

        // T6：当日主力净额（盘后收盘快照，StockFlow 按 code 关联）。与上面 5 日主力分开标时点；
        // 近 3/5 日净额方向序列表内缺失，留空不造；NaN＝缺数据不显，不补 0。
        double net = StockFlow.net(r.code);
        if (!Double.isNaN(net)) {
            TextView mNet = mk(10, chColor(net), true);
            mNet.setText("当日主力 " + signed(net) + "亿");
            mNet.setPadding(0, dp(2), 0, 0);
            back.addView(mNet);
        }

        if (r.morning.set || r.noon.set || r.close.set) {
            TextView ov = mk(10, GY2, false);
            ov.setText(ovText(r));
            ov.setPadding(0, dp(3), 0, 0);
            back.addView(ov);
        }
        card.addView(back);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, r.code));
            }
        });
        return card;
    }

    int stColor(int st) {
        switch (st) {
            case Strong.ST_STRONG: return KEY;
            case Strong.ST_HOLD: return BL;
            case Strong.ST_WEAK: return DN;
            case Strong.ST_BAD: return STOP;
            default: return GY2;
        }
    }

    /** P0 今日段速读汇总：由今日 rows 与最新批台账现算（涨跌/量比/最高板/角色计数/最强最弱）；只陈列事实计数与极值，不下强弱结论，缺数不显。 */
    void addSummary(LinearLayout pane) {
        List<Strong.Row> all = new ArrayList<Strong.Row>();
        all.addAll(Strong.pullback());
        all.addAll(Strong.shouyin());
        List<Strong.DRow> latest = latestRows();
        if (all.isEmpty() && latest.isEmpty()) return;
        int up = 0, dn = 0, vrHot = 0;
        Strong.Row mx = null, mn = null;
        for (Strong.Row r : all) {
            if (r.ch > 0) up++; else if (r.ch < 0) dn++;
            if (r.vr > 1) vrHot++;
            if (mx == null || r.ch > mx.ch) mx = r;
            if (mn == null || r.ch < mn.ch) mn = r;
        }
        StringBuilder b = new StringBuilder();
        if (!all.isEmpty()) {
            b.append("涨 ").append(up).append(" · 跌 ").append(dn).append(" · 量比>1 ").append(vrHot);
        }
        if (!latest.isEmpty()) {
            Strong.DRow hi = null; int strongN = 0, weakN = 0;
            for (Strong.DRow d : latest) {
                if (hi == null || d.lu > hi.lu) hi = d;
                List<String> ar = d.actRole;
                if (ar.contains("龙头") || ar.contains("补涨") || ar.contains("反包")) strongN++;
                if (ar.contains("掉队")) weakN++;
            }
            if (hi != null && hi.lu > 0) {
                b.append(b.length() > 0 ? " · " : "").append("高板 ").append(hi.nm).append(" ").append(hi.lu).append("板");
            }
            if (strongN > 0) b.append(b.length() > 0 ? " · " : "").append("强角色 ").append(strongN);
            if (weakN > 0) b.append(b.length() > 0 ? " · " : "").append("掉队 ").append(weakN);
        }
        if (mx != null) b.append(b.length() > 0 ? " · " : "").append("最强 ").append(mx.name).append(" ").append(signed(mx.ch)).append("%");
        if (mn != null) b.append(b.length() > 0 ? " · " : "").append("最弱 ").append(mn.name).append(" ").append(signed(mn.ch)).append("%");
        TextView s = mk(10, GY, false);
        s.setText(b.toString());
        s.setPadding(0, 0, 0, dp(6));
        pane.addView(s);
    }

    /** T+1 三档对照：早盘 10:00 · 午盘 11:35 · 收盘 15:05；缺档显 —，早/午附量比，收盘附量比/换手、承接分层与破MA5·收最低标记。 */
    SpannableStringBuilder ovText(Strong.Row r) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        b.append("T+1 ");
        appendSlot(b, "早盘", r.morning, true, false);
        b.append(" · ");
        appendSlot(b, "午盘", r.noon, true, false);
        b.append(" · ");
        appendSlot(b, "收盘", r.close, true, true);
        if (r.close.set && !r.close.ovTier.isEmpty()) {
            String lab = tierLabel(r.close.ovTier);
            SpannableString ts = new SpannableString(" " + lab);
            ts.setSpan(new ForegroundColorSpan(tierColor(r.close.ovTier)), 0, ts.length(), 0);
            b.append(ts);
        }
        List<String> marks = new ArrayList<String>();
        if (r.close.set && r.close.brkMa5) marks.add("破MA5");
        if (r.close.set && r.close.lowClose) marks.add("收最低");
        if (!marks.isEmpty()) {
            b.append("  ");
            b.append(joinTags(marks));
        }
        if (!r.close.set) b.append("（收盘后定稿）");
        return b;
    }

    /** 收盘档承接分层文案；未知档位回落空串。 */
    static String tierLabel(String t) {
        if ("strong".equals(t)) return "走强";
        if ("hold".equals(t)) return "稳住";
        if ("flat".equals(t)) return "小阴";
        if ("down".equals(t)) return "偏弱";
        if ("weak".equals(t)) return "破位";
        if ("broken".equals(t)) return "走坏";
        return "";
    }

    /** 收盘档承接分层颜色；未知档位回落灰。 */
    static int tierColor(String t) {
        if ("strong".equals(t) || "broken".equals(t)) return UP;
        if ("hold".equals(t)) return BL;
        if ("down".equals(t) || "weak".equals(t)) return DN;
        return GY2;
    }

    void appendSlot(SpannableStringBuilder b, String label, Strong.OV ov, boolean withVr, boolean withTurn) {
        if (!ov.set) { b.append(label + " —"); return; }
        b.append(label + " ");
        String pct = signed(ov.chgp) + "%";
        SpannableString sp = new SpannableString(pct);
        sp.setSpan(new ForegroundColorSpan(chColor(ov.chgp)), 0, pct.length(), 0);
        b.append(sp);
        List<String> vol = new ArrayList<String>();
        if (withVr && ov.vr > 0) vol.add("量" + Fmt.fmt(ov.vr, 2));
        if (withTurn && ov.turn > 0) vol.add("换" + Fmt.fmt(ov.turn, 1));
        if (!vol.isEmpty()) b.append("（").append(joinTags(vol)).append("）");
    }

    static String joinTags(List<String> tags) {        StringBuilder b = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) b.append(" · ");
            b.append(tags.get(i));
        }
        return b.toString();
    }

    /** 接力/复现代码反查名称：命中显「名称(代码)」，未命中保留代码，不造名。 */
    static String tagCode(String c) {
        String nm = Strong.nameOf(c);
        return nm.isEmpty() ? c : nm + "(" + c + ")";
    }

    static String joinCodes(List<String> cs) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < cs.size(); i++) {
            if (i > 0) b.append(" · ");
            b.append(tagCode(cs.get(i)));
        }
        return b.toString();
    }

    int chColor(double ch) {
        if (ch > 0) return UP;
        if (ch < 0) return DN;
        return GY;
    }

    static String tierLabel(int tier) {
        if (tier == 1) return "高标龙头";
        if (tier == 2) return "高标回踩";
        if (tier == 3) return "中等承接";
        return "温和观察";
    }

    int tierColor(int tier) {
        if (tier == 1) return BL;
        if (tier == 2) return TX;
        if (tier == 3) return GY2;
        return GY;
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v);
    }

    /** G2 位置标：MA5 上/下 + 距高远近档（|距高|≤3% 贴高 / ≤8% 回落 / >8% 远离）；仅描述距离，不下指令性价位；缺值（0）不补。口径同 PC stPosTags。 */
    static String posTagText(double ma5d, double dd) {
        StringBuilder sb = new StringBuilder();
        if (ma5d != 0) sb.append("MA5").append(ma5d >= 0 ? "上" : "下").append(" ").append(Fmt.fmt(ma5d, 1)).append("%");
        if (dd != 0) {
            if (sb.length() > 0) sb.append(" · ");
            double a = Math.abs(dd);
            String near = a <= 3 ? "贴高" : (a <= 8 ? "回落" : "远离");
            sb.append("距高 ").append(Fmt.fmt(dd, 1)).append("% · ").append(near);
        }
        return sb.toString();
    }

    /** 8 位日期 → MM-DD；格式不符原样返回。 */
    static String fmtDay(String d) {
        if (d != null && d.length() == 8) return d.substring(4, 6) + "-" + d.substring(6, 8);
        return d == null ? "" : d;
    }

    /** 走妖分层颜色：≥20/≥15 红，≥10 蓝，其余灰。 */
    int demonColor(String demon) {
        if (">=20%".equals(demon) || ">=15%".equals(demon)) return UP;
        if (">=10%".equals(demon)) return BL;
        return GY2;
    }

    TextView mk(int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onResume() {
        super.onResume();
        if (landHk == null) landHk = new Runnable() {
            @Override public void run() {
                if (isFinishing()) return;
                try { recreate(); } catch (Throwable ignore) { }
            }
        };
        WrSync.watchLand(landHk);
        if (seenStamp == 0) seenStamp = WrSync.STAMP;
        else if (seenStamp != WrSync.STAMP) { seenStamp = WrSync.STAMP; recreate(); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (landHk != null) WrSync.unwatchLand(landHk);
    }
}
