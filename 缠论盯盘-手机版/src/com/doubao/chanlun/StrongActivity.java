package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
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

    LinearLayout paneToday, paneChain, paneLink, paneTrack;
    TextView status, note;
    final List<TextView> tabs = new ArrayList<TextView>();
    int curTab = 0;
    static final String[] TAB_NAMES = {"今日观察", "题材链", "跨批对照", "台账跟踪"};
    /** 状态归类标签，顺序与 Strong.ST_* 对齐；只读复用产线已有档位/角色。 */
    static final String[] ST_LABEL = {"延续强势", "企稳承接", "走弱掉队", "破位走坏", "待观察"};

    final Handler h = new Handler(Looper.getMainLooper());

    long seenStamp = 0;
    Runnable landHk = null;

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

        paneToday = mkPane(); paneChain = mkPane(); paneLink = mkPane(); paneTrack = mkPane();
        body.addView(paneToday); body.addView(paneChain); body.addView(paneLink); body.addView(paneTrack);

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
        LinearLayout[] panes = {paneToday, paneChain, paneLink, paneTrack};
        for (int i = 0; i < panes.length; i++) {
            panes[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            Ui.chipState(tabs.get(i), i == idx, BL);
        }
    }

    void render() {
        Strong.load(this);
        for (LinearLayout p : new LinearLayout[]{paneToday, paneChain, paneLink, paneTrack}) p.removeAllViews();
        paneToday.addView(status);
        paneToday.addView(note);

        if (!Strong.ok() && !Strong.dailyOk()) {
            status.setText("强势观察表未取到");
            paneToday.addView(States.blank(this, "暂无强势观察标的",
                    "等产线收盘出表后由固定地址下发；今日观察 / 题材链 / 跨批对照分段陈列"));
            paneChain.addView(States.blank(this, "题材链尚未生成", "缺表留空，不补 0、不造数"));
            paneLink.addView(States.blank(this, "跨批对照尚未生成", "缺表留空，不补 0、不造数"));
            fillTrack();
            refreshTabs();
            return;
        }
        status.setText(Strong.ok() ? Strong.head() : "逐日对比 " + fmtDay(Strong.dailyAsof()));
        renderOverview(paneToday);
        renderTodayGroups(paneToday);

        if (Strong.dailyOk()) {
            renderChains();
            renderDaily();
        } else {
            paneChain.addView(States.blank(this, "题材链尚未生成", "缺表留空，不补 0、不造数；收盘出表后随对比表下发"));
            paneLink.addView(States.blank(this, "跨批对照尚未生成", "缺表留空，不补 0、不造数"));
        }
        fillTrack();
        refreshTabs();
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
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(6);
        card.setLayoutParams(cp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(13, TX, false);
        nm.setText(w.nm + "  " + w.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        TextView st = mk(10, statusColor(w.curStatus), true);
        st.setText(statusLabel(w.curStatus));
        st.setPadding(dp(6), dp(1), dp(6), dp(1));
        l1.addView(st);
        TextView day = mk(11, GY2, false);
        day.setText("第 " + w.dayNo + " 天");
        l1.addView(day);
        if (w.nx1 != null) {
            TextView nx = mk(13, chColor(w.nx1), true);
            nx.setText("T+1 " + signed(w.nx1) + "%");
            l1.addView(nx);
        }
        card.addView(l1);

        if (!w.traj.isEmpty()) {
            StringBuilder s2 = new StringBuilder();
            for (Strong.TTraj t : w.traj) {
                if (s2.length() > 0) s2.append(" → ");
                s2.append(fmtDay(t.d));
                if (t.ch != null) s2.append(" ").append(signed(t.ch)).append("%");
                s2.append("·").append(statusLabel(t.status));
            }
            TextView m2 = mk(10, GY2, false);
            m2.setText(s2.toString());
            m2.setPadding(0, dp(3), 0, 0);
            card.addView(m2);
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
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(6);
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
        card.addView(l1);

        StringBuilder s2 = new StringBuilder();
        s2.append(fmtDay(s.d)).append(" → ").append(fmtDay(s.d1));
        if (s.prevLu > 0) s2.append(" · 昨").append(s.prevLu).append("板");
        s2.append(" · 5日主力 ").append(Fmt.fmt(s.f5, 2)).append("亿");
        if (s.ok4) s2.append(" · 走妖");
        TextView m2 = mk(10, GY2, false);
        m2.setText(s2.toString());
        m2.setPadding(0, dp(3), 0, 0);
        card.addView(m2);

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(StrongActivity.this, s.c));
            }
        });
        return card;
    }

    /** 分段角标：今日只数 / 链节点数 / 逐日只数；台账占位标待接入。 */
    void refreshTabs() {
        int t1 = Strong.pullback().size() + Strong.shouyin().size();
        int t2 = 0;
        for (Strong.DChain ch : Strong.dailyChains()) t2 += ch.nodes.size();
        int t3 = 0;
        for (Strong.DDay d : Strong.dailyDays()) t3 += d.rows.size();
        String[] labels = {TAB_NAMES[0] + " " + t1, TAB_NAMES[1] + " " + t2,
                TAB_NAMES[2] + " " + t3, TAB_NAMES[3] + " " + Strong.settled().size()};
        for (int i = 0; i < tabs.size(); i++) tabs.get(i).setText(labels[i]);
    }

    /** T3 跨批对照：上半 DLink 小结卡，下半按日 DRow 平铺；不进选型、不出买卖点。 */
    void renderDaily() {
        for (Strong.DLink lk : Strong.dailyLinks()) renderLink(lk);

        List<Strong.DDay> days = Strong.dailyDays();
        for (int i = days.size() - 1; i >= 0; i--) {
            Strong.DDay dd = days.get(i);
            TextView dh = mk(12, TX, true);
            dh.setText(fmtDay(dd.d) + " · " + dd.n + " 只（回踩 " + dd.pb + " / 首阴 " + dd.sy + "）");
            dh.setPadding(0, dp(10), 0, dp(4));
            paneLink.addView(dh);
            for (Strong.DRow r : dd.rows) paneLink.addView(dRow(r));
        }
    }

    void renderLink(Strong.DLink lk) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8);
        card.setLayoutParams(cp);

        TextView line = mk(11, GY, false);
        line.setText(fmtDay(lk.dp) + " → " + fmtDay(lk.dc) + "：昨 " + lk.nPrev +
                " 只 · 今 " + lk.nCur + " 只；同票复现 " + lk.repeat.size() +
                "（" + Math.round(lk.repeatRate * 100) + "%），同板接力 " +
                lk.relay.size() + " 组（" + Math.round(lk.relayRate * 100) + "%）");
        card.addView(line);

        if (!lk.repeat.isEmpty()) {
            TextView rp = mk(10, BL, false);
            rp.setText("复现：" + joinTags(lk.repeat));
            rp.setPadding(0, dp(2), 0, 0);
            card.addView(rp);
        }
        for (Strong.Relay rel : lk.relay) {
            TextView rl = mk(10, GY2, false);
            rl.setText("接力 · " + rel.board + "：" + joinTags(rel.prev) + " → " + joinTags(rel.cur));
            rl.setPadding(0, dp(2), 0, 0);
            card.addView(rl);
        }
        if (!lk.ovtStat.isEmpty()) {
            TextView os = mk(10, GY2, false);
            StringBuilder sb = new StringBuilder("昨日票 T+1 去向：");
            boolean first = true;
            for (Map.Entry<String, Strong.OvStat> e : lk.ovtStat.entrySet()) {
                Strong.OvStat st = e.getValue();
                if (!first) sb.append(" · ");
                first = false;
                sb.append(tierLabel(e.getKey())).append(" ").append(st.n)
                        .append(" 只 均 ").append(signed(st.avg1)).append("%")
                        .append(" 胜率 ").append(Math.round(st.win)).append("%");
                if (st.small) sb.append("*");
            }
            os.setText(sb.toString());
            os.setPadding(0, dp(2), 0, 0);
            card.addView(os);
        }
        paneLink.addView(card);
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
        leg.setText("角色：龙头 / 补涨 / 反包 / 新面孔 / 掉队；灰色梯队为背景档。板块接力弱 edge，仅观察不进选型。");
        leg.setPadding(0, dp(2), 0, dp(4));
        paneChain.addView(leg);
        for (Strong.DChain ch : chains) paneChain.addView(chainCard(ch));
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
        TextView h = mk(12, TX, true);
        String st = stateLabel(ch.state);
        h.setText(ch.board + (st.isEmpty() ? "" : " · " + st) + "　"
                + ch.nodes.size() + " 节点 / " + days.size() + " 天");
        card.addView(h);

        for (Strong.DNode n : ch.nodes) card.addView(chainNode(n));
        return card;
    }

    View chainNode(final Strong.DNode n) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = mk(12, TX, false);
        nm.setText(fmtDay(n.d) + " " + n.nm + " " + n.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(nm);
        for (String a : n.actRole) row.addView(roleTag(a, actColor(a)));
        TextView ch = mk(12, chColor(n.ch), true);
        ch.setText(signed(n.ch) + "%");
        row.addView(ch);
        card.addView(row);

        StringBuilder s1 = new StringBuilder();
        if (!n.tierRole.isEmpty()) s1.append(n.tierRole);
        if (!n.ovt.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append("承接 ").append(tierLabel(n.ovt));
        if (!n.prevNode.isEmpty()) {
            String pv = "接自 " + n.prevNode + (n.edge.isEmpty() ? "" : "（" + edgeLabel(n.edge) + "）");
            s1.append(s1.length() > 0 ? " · " : "").append(pv);
        }
        TextView meta1 = mk(10, GY, false);
        meta1.setText(s1.toString());
        meta1.setPadding(0, dp(2), 0, 0);
        card.addView(meta1);

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(n.f5, 2)).append("亿");
        if (n.vr != 0) {
            s2.append(" · 量比 ").append(Fmt.fmt(n.vr, 2));
            s2.append(" · 距MA5 ").append(Fmt.fmt(n.ma5d, 1)).append("%");
            s2.append(" · 距20高 ").append(Fmt.fmt(n.dd, 1)).append("%");
        }
        if (n.nx1 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+1 ").append(signed(n.nx1)).append("%");
        if (n.nx4 != null) s2.append(s2.length() > 0 ? " · " : "").append("T+4 ").append(signed(n.nx4)).append("%");
        TextView meta2 = mk(10, GY2, false);
        meta2.setText(s2.toString());
        meta2.setPadding(0, dp(2), 0, 0);
        card.addView(meta2);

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
        card.addView(l1);

        StringBuilder s1 = new StringBuilder();
        if (!r.tierRole.isEmpty()) s1.append(r.tierRole);
        if (!r.board.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(r.board);
        if (r.lu > 0) s1.append(s1.length() > 0 ? " · " : "").append("昨").append(r.lu).append("板");
        if (!r.ovt.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append("承接 ").append(tierLabel(r.ovt));
        if (r.actRole.isEmpty() && !r.role.isEmpty())
            s1.append(s1.length() > 0 ? " · " : "").append(joinTags(r.role));
        TextView meta1 = mk(11, GY, false);
        meta1.setText(s1.toString());
        meta1.setPadding(0, dp(3), 0, 0);
        card.addView(meta1);

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(r.f5, 2)).append("亿");
        if (r.hasVol) {
            s2.append(" · 量比 ").append(Fmt.fmt(r.vr, 2));
            s2.append(" · 距MA5 ").append(Fmt.fmt(r.ma5d, 1)).append("%");
            s2.append(" · 距20高 ").append(Fmt.fmt(r.dd, 1)).append("%");
        }
        TextView meta2 = mk(10, GY2, false);
        meta2.setText(s2.toString());
        meta2.setPadding(0, dp(2), 0, 0);
        card.addView(meta2);

        if (r.nx1 != null || r.nx4 != null) {
            StringBuilder s3 = new StringBuilder();
            if (r.nx1 != null) s3.append("T+1 ").append(signed(r.nx1)).append("%");
            if (r.nx4 != null) s3.append(s3.length() > 0 ? " · " : "").append("T+4 ").append(signed(r.nx4)).append("%");
            TextView meta3 = mk(10, GY2, false);
            meta3.setText(s3.toString());
            meta3.setPadding(0, dp(2), 0, 0);
            card.addView(meta3);
        }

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
    void renderOverview(LinearLayout pane) {
        List<Strong.DRow> latest = latestRows();
        if (latest.isEmpty()) { addSummary(pane); return; }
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

    /** 今日观察按状态分堆：同一堆内紧凑排列，点击进个股详情；明细指标压在卡片后两行。 */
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
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8);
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
        TextView ch = mk(13, chColor(r.ch), true);
        ch.setText(signed(r.ch) + "%");
        l1.addView(ch);
        card.addView(l1);

        StringBuilder s1 = new StringBuilder();
        if (!r.bname.isEmpty()) s1.append(r.bname);
        if (r.prevLu > 0) s1.append(s1.length() > 0 ? " · " : "").append("昨").append(r.prevLu).append("板");
        if (r.hotFund) s1.append(s1.length() > 0 ? " · " : "").append("资金确认");
        if (d != null && !d.actRole.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(joinTags(d.actRole));
        if (d != null && d.streak > 1) s1.append(s1.length() > 0 ? " · " : "").append("连续").append(d.streak).append("天");
        if (!r.tags.isEmpty()) s1.append(s1.length() > 0 ? " · " : "").append(joinTags(r.tags));
        if (s1.length() > 0) {
            TextView m = mk(10, GY, false);
            m.setText(s1.toString());
            m.setPadding(0, dp(3), 0, 0);
            card.addView(m);
        }

        StringBuilder s2 = new StringBuilder();
        s2.append("5日主力 ").append(Fmt.fmt(r.f5, 2)).append("亿");
        s2.append(" · 量比 ").append(Fmt.fmt(r.vr, 2));
        s2.append(" · 20日均额 ").append(Fmt.fmt(r.amt, 2)).append("亿");
        if (r.ma5d != 0) s2.append(" · 距MA5 ").append(Fmt.fmt(r.ma5d, 1)).append("%");
        if (r.dd != 0) s2.append(" · 距20高 ").append(Fmt.fmt(r.dd, 1)).append("%");
        TextView m2 = mk(10, GY2, false);
        m2.setText(s2.toString());
        m2.setPadding(0, dp(2), 0, 0);
        card.addView(m2);

        if (r.morning.set || r.noon.set || r.close.set) {
            TextView ov = mk(10, GY2, false);
            ov.setText(ovText(r));
            ov.setPadding(0, dp(3), 0, 0);
            card.addView(ov);
        }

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

    /** P0 今日段速读汇总：上涨/下跌/量比>1/最强最弱，由今日 rows 现算，缺数不补 0。 */
    void addSummary(LinearLayout pane) {
        List<Strong.Row> all = new ArrayList<Strong.Row>();
        all.addAll(Strong.pullback());
        all.addAll(Strong.shouyin());
        if (all.isEmpty()) return;
        int up = 0, dn = 0, vrHot = 0;
        Strong.Row mx = all.get(0), mn = all.get(0);
        for (Strong.Row r : all) {
            if (r.ch > 0) up++; else if (r.ch < 0) dn++;
            if (r.vr > 1) vrHot++;
            if (r.ch > mx.ch) mx = r;
            if (r.ch < mn.ch) mn = r;
        }
        TextView s = mk(10, GY, false);
        s.setText("上涨 " + up + " · 下跌 " + dn + " · 量比>1 " + vrHot
            + " · 最强 " + mx.name + " " + signed(mx.ch) + "%"
            + " · 最弱 " + mn.name + " " + signed(mn.ch) + "%");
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
