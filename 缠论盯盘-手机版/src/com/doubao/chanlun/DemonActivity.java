package com.doubao.chanlun;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 妖股池独立台账（2026-12-18，assets/demon_pool.json）：与强榜三池物理隔离，只做形态观察。
 *
 * 分层：core 重点跟踪（高标 + 净额支撑）/ watch 观察苗子；四态：观察中 / 走强中 / 预警 / 已归档。
 * 入池分层与留剔规则由历史妖股回放标定；分层/成妖为 T+4 事后回溯，非成妖概率、非买点。
 * 只读陈列：不进首选、不出买卖点、不承诺收益；缺表给空态，不补 0、不造数。
 */
public class DemonActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, UP = Palette.UP, DN = Palette.DOWN,
            BL = Palette.ACCENT, HD = Palette.CELL, KEY = Palette.KEY, PUR = Palette.TARGET, STOP = Palette.STOP;

    LinearLayout body;
    TextView status, note;
    final Handler h = new Handler(Looper.getMainLooper());
    boolean qBusy = false, qTried = false;   // P1：盘中快照只拉一轮，不轮询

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
        t.setText("妖股池");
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
            @Override public void onClick(View v) { WrSync.refresh(DemonActivity.this, true, null); }
        });
        hd.addView(rf);
        outer.addView(hd);

        ScrollView sc = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(8), dp(12), dp(16));

        status = mk(11, GY, false);
        status.setPadding(0, dp(2), 0, dp(4));
        body.addView(status);

        note = mk(10, GY2, false);
        note.setText("重点跟踪=高标(≥3板尤其≥4)+净额 Q3/Q4；观察苗子=承接尚可、净额非 Q1。四态：观察中 / 走强中 / 预警 / 已归档。"
                + "仅形态观察，分层/成妖为 T+4 事后回溯，非成妖概率、非买点；不构成投资建议，不指导实盘买卖。");
        note.setPadding(0, 0, 0, dp(8));
        body.addView(note);

        sc.addView(body);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        render();
    }

    void render() {
        Strong.load(this);
        try { StockFlow.load(this); } catch (Throwable ignore) { }
        for (int i = 1; i < body.getChildCount(); i++) body.removeViews(1, body.getChildCount() - 1);

        List<Strong.DmItem> items = Strong.demonItems();
        if (!Strong.demonOk() && items.isEmpty()) {
            status.setText("妖股池表未取到");
            body.addView(States.blank(this, "暂无妖股观察标的",
                    "等产线收盘出表后由固定地址下发；重点跟踪 / 观察苗子 / 不入池留档分段陈列"));
            return;
        }

        String d = Strong.demonAsof();
        if (d.length() == 8) d = d.substring(4, 6) + "-" + d.substring(6, 8);
        StringBuilder sb = new StringBuilder("截至 ").append(d).append(" ｜ 在池 ").append(items.size()).append(" 只");
        if (Strong.demonPending() > 0) sb.append(" · 跟踪中 ").append(Strong.demonPending());
        if (Strong.demonBooked() > 0) sb.append(" · 已归档 ").append(Strong.demonBooked());
        if (Strong.demonSmall()) sb.append("（样本不足，仅陈列不下结论）");

        // 速读条：板高分段计数 + 末根量价位置计数（有轨迹口径，缺档不计）。
        int[] hn = new int[5]; int vrHot = 0, maUp = 0, nearHi = 0;
        for (Strong.DmItem it : items) {
            if (it.height >= 4) hn[4]++; else if (it.height == 3) hn[3]++;
            else if (it.height == 2) hn[2]++; else if (it.height == 1) hn[1]++;
            if (it.traj == null || it.traj.isEmpty()) continue;
            Strong.TTraj t = it.traj.get(it.traj.size() - 1);
            if (t.volR != null && t.volR >= 1.2) vrHot++;
            if (t.vsMa5 != null && t.vsMa5 > 0) maUp++;
            if (t.vsHigh != null && t.vsHigh >= -2) nearHi++;
        }
        sb.append(" ｜ 四板+ ").append(hn[4]).append(" · 三板 ").append(hn[3]).append(" · 二板 ").append(hn[2]).append(" · 一板 ").append(hn[1]);
        sb.append(" · 放量 ").append(vrHot).append(" · MA5上 ").append(maUp).append(" · 贴高 ").append(nearHi);
        status.setText(sb.toString());

        // 板高分段：四板+(≥4)/三板(3)/二板(2)/一板(1)，其余归其他；重点/苗子分层保留在行内标签。
        List<Strong.DmItem> h4 = new ArrayList<Strong.DmItem>(), h3 = new ArrayList<Strong.DmItem>(),
                h2 = new ArrayList<Strong.DmItem>(), h1 = new ArrayList<Strong.DmItem>(), h0 = new ArrayList<Strong.DmItem>();
        for (Strong.DmItem it : items) {
            if (it.height >= 4) h4.add(it);
            else if (it.height == 3) h3.add(it);
            else if (it.height == 2) h2.add(it);
            else if (it.height == 1) h1.add(it);
            else h0.add(it);
        }
        renderEvents(body, "demon");
        groupBlock("四板+", h4);
        groupBlock("三板", h3);
        groupBlock("二板", h2);
        groupBlock("一板", h1);
        groupBlock("其他板高", h0);

        List<Strong.DmAvoid> avoid = Strong.demonAvoid();
        if (!avoid.isEmpty()) {
            final LinearLayout avoidBox = new LinearLayout(this);
            avoidBox.setOrientation(LinearLayout.VERTICAL);
            avoidBox.setVisibility(View.GONE);
            final TextView h = mk(13, TX, true);
            h.setText("▸ 不入池留档 · " + avoid.size() + " 只");
            h.setPadding(0, dp(10), 0, dp(4));
            h.setClickable(true);
            h.setOnClickListener(new View.OnClickListener() {
                boolean open = false;
                @Override public void onClick(View v) {
                    open = !open;
                    avoidBox.setVisibility(open ? View.VISIBLE : View.GONE);
                    h.setText((open ? "▾ " : "▸ ") + "不入池留档 · " + avoid.size() + " 只");
                }
            });
            body.addView(h);
            for (Strong.DmAvoid a : avoid) {
                TextView row = mk(10, GY2, false);
                row.setText(a.nm + "  " + a.c + " ｜ 高 " + a.height + " 板 · 净额 " + a.netQ);
                row.setPadding(dp(2), dp(2), dp(2), dp(2));
                avoidBox.addView(row);
            }
            body.addView(avoidBox);
        }
        if (!qTried) { qTried = true; quoteRefresh(); }
    }

    /** P1：后台拉腾讯快照回填妖股在册票现价/涨幅；只读快照，不改台账分层档位。 */
    void quoteRefresh() {
        if (qBusy) return;
        qBusy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> codes = new ArrayList<String>();
                    for (Strong.DmItem it : Strong.demonItems()) codes.add(it.c);
                    java.util.Map<String, double[]> q = Data.strongQuoteMap(codes);
                    for (Strong.DmItem it : Strong.demonItems()) {
                        double[] qq = q.get(it.c);
                        if (qq != null) { it.price = qq[0]; it.chgp = qq[1]; }
                    }
                } catch (Throwable ignore) { }
                h.post(new Runnable() { public void run() { qBusy = false; render(); } });
            }
        }).start();
    }

    /** P2 盘中异动事件流：触板 / 放量 / 破位按时间回看；只读浏览，不回改台账分层档位。scope=demon 只看妖股池在册事件。 */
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

        long ms = evtMs(e);
        long age = ms > 0 ? System.currentTimeMillis() - ms : Long.MAX_VALUE;
        boolean isNew = age >= 0 && age < 5 * 60000;
        boolean isOld = age >= 60 * 60000;
        if (isOld) card.setAlpha(0.6f);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);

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

        String condTxt = evtCond(g.types.get(0));
        if (!condTxt.isEmpty()) {
            TextView cond = mk(10, GY2, false);
            cond.setText(condTxt);
            cond.setPadding(0, dp(3), 0, 0);
            card.addView(cond);
        }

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
                startActivity(Router.detail(DemonActivity.this, e.c));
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

    static String evtCond(String t) {
        if ("limit".equals(t)) return "触发条件：涨幅≥9.5% 触板";
        if ("volume".equals(t)) return "触发条件：量比≥2.0 放量";
        if ("break".equals(t)) return "触发条件：跌破入榜日MA5";
        if ("blown".equals(t)) return "触发条件：摸板未封住";
        if ("pullhigh".equals(t)) return "触发条件：高点回落≥3%";
        if ("volbreak".equals(t)) return "触发条件：放量创当日新高";
        return "";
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

    void groupBlock(String title, List<Strong.DmItem> rows) {
        if (rows.isEmpty()) return;
        TextView h = mk(13, TX, true);
        h.setText(title + " · " + rows.size() + " 只");
        h.setPadding(0, dp(8), 0, dp(4));
        body.addView(h);
        for (Strong.DmItem it : rows) body.addView(itemCard(it));
    }

    View itemCard(final Strong.DmItem it) {
        final Strong.DRow d = Strong.latestByCode(it.c);
        final Strong.Row row = Strong.byCode(it.c);
        final double net = StockFlow.net(it.c);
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
        nm.setText(it.nm + "  " + it.c);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);

        TextView tier = mk(10, "core".equals(it.tier) ? KEY : BL, true);
        tier.setText("core".equals(it.tier) ? "重点" : "苗子");
        tier.setPadding(dp(6), dp(1), dp(6), dp(1));
        l1.addView(tier);

        String pl = poolLabel(it.pool);
        if (!pl.isEmpty()) {
            TextView pool = mk(10, GY2, true);
            pool.setText(pl);
            pool.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(pool);
        }

        if (d != null && !d.actRole.isEmpty()) {
            TextView role = mk(10, BL, true);
            role.setText(d.actRole.get(0));
            role.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(role);
        }

        TextView st = mk(10, stageColor(it.stage), true);
        st.setText(stageLabel(it.stage));
        st.setPadding(dp(6), dp(1), dp(6), dp(1));
        l1.addView(st);

        if (!it.curStatus.isEmpty()) {
            TextView hd = mk(10, holdColor(it.curStatus), true);
            hd.setText(statusLabel(it.curStatus));
            hd.setPadding(dp(6), dp(1), dp(6), dp(1));
            l1.addView(hd);
        }

        if (it.price > 0) {
            TextView px = mk(12, GY, false);
            px.setText(Fmt.fmt(it.price, 2));
            px.setPadding(0, 0, dp(6), 0);
            l1.addView(px);
        }
        TextView ch = mk(13, chColor(it.chgp), true);
        ch.setText(signed(it.chgp) + "%");
        l1.addView(ch);
        if (it.chgp >= 9.5) {
            TextView hit = mk(10, KEY, true);
            hit.setText("板");
            hit.setPadding(dp(6), dp(1), dp(6), dp(1));
            hit.setTooltipText("逼近涨停提示；沿用既有闸门，不追封板，非买点");
            l1.addView(hit);
        }

        if (it.nx1 != null) {
            TextView nx = mk(13, chColor(it.nx1), true);
            nx.setText("T+1 " + signed(it.nx1) + "%");
            l1.addView(nx);
        }
        card.addView(l1);

        StringBuilder m1 = new StringBuilder();
        m1.append("高 ").append(it.height).append(" 板 · 净额 ").append(it.netQ)
                .append(" · 第 ").append(it.dayNo).append(" 天 · 入池 ").append(fmtDay(it.d0));
        String pos = posBrief(it);
        if (!pos.isEmpty()) m1.append(" · ").append(pos);
        TextView meta1 = mk(10, GY, false);
        meta1.setText(m1.toString());
        meta1.setPadding(0, dp(3), 0, 0);
        card.addView(meta1);

        LinearLayout condRow = condTagsRow(it);
        if (condRow != null) card.addView(condRow);

        Flow fund = new Flow(this);
        fund.setPadding(0, dp(2), 0, 0);
        boolean hasFund = false;
        if (row != null && row.f5 != 0) {
            addFundSeg(fund, "5日主力 " + fundSigned(row.f5) + "亿", row.f5);
            hasFund = true;
        }
        if (!Double.isNaN(net)) {
            addFundSeg(fund, "当日净额 " + fundSigned(net) + "亿", net);
            hasFund = true;
        }
        if (d != null && !ovtLabel(d.ovt).isEmpty()) {
            addFundSeg(fund, ovtLabel(d.ovt), 0);
            hasFund = true;
        }
        if (hasFund) card.addView(fund);

        if (!it.traj.isEmpty()) {
            // T10/D1：轨迹点收成迷你折线/点条；点击弹逐日明细（日期/涨幅/量比/距MA5），不标指令价位。
            TrajMini mini = new TrajMini(this, it.traj);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = dp(3);
            mini.setLayoutParams(mp);
            card.addView(mini);
        }

        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(DemonActivity.this, it.c));
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showPreview(it);
                return true;
            }
        });
        return card;
    }

    static String stageLabel(String st) {
        if ("strong".equals(st)) return "走强中";
        if ("warn".equals(st)) return "预警";
        if ("archived".equals(st)) return "已归档";
        return "观察中";
    }

    int stageColor(String st) {
        if ("strong".equals(st)) return KEY;
        if ("warn".equals(st)) return DN;
        if ("archived".equals(st)) return STOP;
        return GY2;
    }

    static String statusLabel(String st) {
        if ("strong".equals(st)) return "走强";
        if ("hold".equals(st)) return "稳住";
        if ("weak".equals(st)) return "走弱";
        if ("bad".equals(st)) return "破位";
        if ("idle".equals(st)) return "刚入池";
        return "待观察";
    }

    static String poolLabel(String p) {
        if ("pb".equals(p)) return "回踩";
        if ("sy".equals(p)) return "首阴";
        return "";
    }

    int holdColor(String st) {
        if ("strong".equals(st)) return KEY;
        if ("hold".equals(st)) return BL;
        if ("weak".equals(st) || "bad".equals(st)) return DN;
        return GY2;
    }

    /** 最新一条轨迹的位置/量比短串；缺档跳过，全缺返空串，不补 0、不造数。 */
    static String posBrief(Strong.DmItem it) {
        if (it.traj == null || it.traj.isEmpty()) return "";
        Strong.TTraj t = it.traj.get(it.traj.size() - 1);
        List<String> p = new ArrayList<String>();
        if (t.d != null && !t.d.isEmpty()) p.add(fmtDay(t.d));
        if (t.ch != null) p.add("今日 " + signed(t.ch) + "%");
        if (t.vsMa5 != null) p.add((t.vsMa5 >= 0 ? "MA5上 " : "MA5下 ") + Math.abs(t.vsMa5) + "%");
        if (t.vsHigh != null) p.add("距高 " + signed(t.vsHigh) + "%");
        if (t.volR != null) p.add("量比 " + String.format(java.util.Locale.US, "%.2f", t.volR));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(p.get(i));
        }
        return sb.toString();
    }

    /** 客观量价位置对照标签行：放量/平量/缩量、MA5上/下、贴高/离高；末根事实回显，非评级、非买点；缺档不打标签。 */
    LinearLayout condTagsRow(Strong.DmItem it) {
        if (it.traj == null || it.traj.isEmpty()) return null;
        Strong.TTraj t = it.traj.get(it.traj.size() - 1);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, 0);
        boolean any = false;
        if (t.volR != null) {
            if (t.volR >= 1.2) { row.addView(tagChip("放量", KEY)); }
            else if (t.volR >= 0.8) { row.addView(tagChip("平量", GY)); }
            else { row.addView(tagChip("缩量", GY2)); }
            any = true;
        }
        if (t.vsMa5 != null) {
            row.addView(tagChip(t.vsMa5 > 0 ? "MA5上" : "MA5下", t.vsMa5 > 0 ? KEY : DN));
            any = true;
        }
        if (t.vsHigh != null) {
            row.addView(tagChip(t.vsHigh >= -2 ? "贴高" : "离高", t.vsHigh >= -2 ? GY : GY2));
            any = true;
        }
        return any ? row : null;
    }

    TextView tagChip(String lab, int col) {
        TextView c = mk(10, col, true);
        c.setText(lab);
        c.setPadding(dp(6), dp(1), dp(6), dp(1));
        return c;
    }

    void addFundSeg(Flow f, String t, double v) {
        TextView seg = mk(10, v > 0 ? UP : (v < 0 ? DN : GY2), false);
        seg.setText(t);
        seg.setPadding(dp(8), 0, 0, 0);
        seg.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        f.addView(seg);
    }

    static String fundSigned(double v) {
        return (v >= 0 ? "+" : "") + Fmt.fmt(v, 2);
    }

    static String ovtLabel(String t) {
        if ("strong".equals(t)) return "走强";
        if ("hold".equals(t)) return "稳住";
        if ("flat".equals(t)) return "小阴";
        if ("down".equals(t)) return "偏弱";
        if ("weak".equals(t)) return "破位";
        if ("broken".equals(t)) return "走坏";
        return "";
    }

    LinearLayout prevRow(String label, java.util.List<String> facts, String signal) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        StringBuilder sb = new StringBuilder(label).append("：")
                .append(facts.isEmpty() ? "—" : android.text.TextUtils.join(" · ", facts));
        TextView top = mk(12, TX, false);
        top.setText(sb.toString());
        r.addView(top);
        TextView sig = mk(10, Palette.CODE, false);
        sig.setText(signal);
        sig.setPadding(0, dp(2), 0, dp(3));
        r.addView(sig);
        return r;
    }

    private static String hf1(double v) { return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.1f", v) + "%"; }

    /** 从扫描缓存取本票那一行；取不到返回 null——宁可不显示，也不发网络、不造数。 */
    private JSONObject cacheRow(String code) {
        try {
            String s = Store.cache(this);
            if (s == null || s.length() < 2) return null;
            org.json.JSONArray ra = new JSONObject(s).optJSONArray("rows");
            if (ra == null) return null;
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.getJSONObject(i);
                if (o != null && code.equals(o.optString("code", ""))) return o;
            }
        } catch (Throwable ignore) { }
        return null;
    }

    /** 长按半屏要点条：四行事实回查同源字段，条件陈列非指令；单击仍进详情。 */
    void showPreview(final Strong.DmItem it) {
        final Strong.DRow d = Strong.latestByCode(it.c);
        final Strong.Row row = Strong.byCode(it.c);
        final double net = StockFlow.net(it.c);

        final Dialog dg = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        int sh = getResources().getDisplayMetrics().heightPixels;
        int half = (int) (sh * 0.56);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        View mask = new View(this);
        mask.setBackgroundColor(Palette.MASK);
        mask.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dg.dismiss(); }
        });
        root.addView(mask, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.CARD);
        float r = getResources().getDisplayMetrics().density * 14;
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, half));
        root.addView(panel);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(10), dp(12), dp(6));
        TextView title = mk(13, TX, true);
        title.setText(it.nm + "  " + it.c);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(title);
        TextView go = mk(11, BL, false);
        go.setText("看 K 线 ›");
        go.setPadding(dp(8), dp(3), dp(8), dp(3));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(DemonActivity.this, it.c));
                dg.dismiss();
            }
        });
        head.addView(go);
        TextView close = mk(16, GY2, false);
        close.setText("✕");
        close.setPadding(dp(10), dp(2), dp(2), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dg.dismiss(); }
        });
        head.addView(close);
        panel.addView(head);

        TextView note = mk(10, GY2, false);
        note.setText("观察信号为形态条件陈列，非买卖指令、非评级；缺档显 —，不补 0。");
        note.setPadding(dp(16), 0, dp(16), dp(6));
        panel.addView(note);

        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), 0, dp(16), dp(20));

        java.util.List<String> pos = new java.util.ArrayList<String>();
        if (d != null && d.hasVol) {
            if (d.ma5d != 0) pos.add("MA5" + (d.ma5d >= 0 ? "上 " : "下 ") + Math.abs(d.ma5d) + "%");
            if (d.dd != 0) pos.add("距高 " + (d.dd >= 0 ? "+" : "") + Fmt.fmt(d.dd, 1) + "%");
        } else {
            String pb = posBrief(it);
            if (!pb.isEmpty()) pos.add(pb);
        }
        box.addView(prevRow("位置", pos, "站上 MA5 且缩量企稳→继续观察；跌破前低、放量下杀→留意走弱"));

        java.util.List<String> hist = new java.util.ArrayList<String>();
        JSONObject ho = cacheRow(it.c);
        if (ho != null) {
            double hc5 = ho.optDouble("c5", Double.NaN), hc10 = ho.optDouble("c10", Double.NaN),
                   hc20 = ho.optDouble("c20", Double.NaN), hoh = ho.optDouble("offHigh", Double.NaN);
            if (!Double.isNaN(hc5)) hist.add("近5日 " + hf1(hc5));
            if (!Double.isNaN(hc10)) hist.add("近10日 " + hf1(hc10));
            if (!Double.isNaN(hc20)) hist.add("近20日 " + hf1(hc20));
            if (!Double.isNaN(hoh)) hist.add("距前高 " + hf1(hoh));
        }
        box.addView(prevRow("历史位置", hist, "入池前近 N 日走势与位置为截至当日事实回显，不推断后续；窗口不足显 —"));

        java.util.List<String> fund = new java.util.ArrayList<String>();
        if (row != null && row.f5 != 0) fund.add("5日主力 " + fundSigned(row.f5) + "亿");
        if (!Double.isNaN(net)) fund.add("当日净额 " + fundSigned(net) + "亿");
        box.addView(prevRow("资金", fund, "资金回流→观察承接；持续净流出→留意退潮"));

        java.util.List<String> hold = new java.util.ArrayList<String>();
        if (d != null && !ovtLabel(d.ovt).isEmpty()) hold.add(ovtLabel(d.ovt));
        if (!it.curStatus.isEmpty()) hold.add(statusLabel(it.curStatus));
        String tb = posBrief(it);
        if (!tb.isEmpty()) hold.add("轨迹 " + tb);
        box.addView(prevRow("承接", hold, "稳住/走强→维持跟踪；走弱/走坏→降低关注"));

        java.util.List<String> pace = new java.util.ArrayList<String>();
        if (d != null) {
            if (d.lu > 0) pace.add("昨 " + d.lu + " 板");
            if (d.streak > 1) pace.add("连续 " + d.streak + " 天");
            for (String ar : d.actRole) pace.add(ar);
        }
        String paceLab = "入池第 " + it.dayNo + " 天";
        if (it.d0 != null && !it.d0.isEmpty()) paceLab += "（" + fmtDay(it.d0) + "）";
        pace.add(paceLab);
        box.addView(prevRow("节奏", pace, "连板后首阴看承接，断板看能否收复"));

        sc.addView(box);
        panel.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        dg.setContentView(root);
        Window w = dg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Palette.CLEAR));
            w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.BOTTOM);
        }
        dg.setCanceledOnTouchOutside(true);
        dg.show();
    }

    int chColor(double ch) { return ch > 0 ? UP : (ch < 0 ? DN : GY); }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v);
    }

    static String fmtDay(String d) {
        return d != null && d.length() == 8 ? d.substring(4, 6) + "-" + d.substring(6, 8) : (d == null ? "" : d);
    }

    TextView mk(int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
