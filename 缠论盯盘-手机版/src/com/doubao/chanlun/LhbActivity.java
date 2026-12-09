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
 * 11.11.1：龙虎榜页（独立入口）。11.12.0 升为两段：今日榜 / 席位画像。
 *
 * 为什么单开一页：详情页卡片只有 1.5% 的票能看到（76/5194），用户点十只九只半是空的，
 * 等于「有功能但看不见」。这一页把当日上榜的票全列出来，从「碰运气」变成「主动看」。
 *
 * 判的仍是席位不是人：机构专用 / 股通专用 是交易所给的名字，其余营业部是合并口径，
 * 页面顶部必须常驻这句，不能只写在详情页卡片里。
 *
 * 11.12.0 加的两件：席位的手法标签（打板/快出/高频）和它买过的票「次日怎么走」（中位）。
 * 数字全部来自 assets/seats.json 的 90 日回溯，是历史统计不是预测，页面上必须写这句。
 */
public class LhbActivity extends Activity {

    static final int BY_NET = 0, BY_TOP = 1, BY_KIND = 2, BY_LB = 3;
    static final int SEG_TODAY = 0, SEG_SEAT = 1, SEG_BOARD = 2, SEG_5D = 3;
    int sort = BY_NET;
    int seg = SEG_TODAY;
    String focus = "";              // 11.15.1：从详情页「→ 资金观察」带过来的代码，落到它所在的那一段并滚过去
    ScrollView scv;
    View focusView;
    LinearLayout list;
    LinearLayout listSeat;
    LinearLayout listBoard;
    LinearLayout listMoney;
    int wdays = 5;                 // 多日资金窗口：3 或 5 个交易日
    TextView lb3, lb5;
    java.util.HashMap<String, String> pickSet = null;   // 11.14.1 名单代码 -> 「T+4 46.1%」
    LinearLayout sortBar;
    final TextView[] chips = new TextView[4];
    final TextView[] segs = new TextView[4];

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Lhb.load(this);
        Seat.load(this);
        // 11.15.1：这只票在今日榜就去今日榜，只在多日榜里就去近5日，都没有就留在今日榜（由页面提示）
        if (!focus.isEmpty()) {
            if (Lhb.of(focus) == null) {
                Money.load(this);
                if (Money.byCode(focus) != null) seg = SEG_5D;
            }
        }

        focus = getIntent().getStringExtra("focus") == null ? "" : getIntent().getStringExtra("focus");
        ScrollView sc = new ScrollView(this);
        scv = sc;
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
        ti.setText("资金观察 · 席位性质");
        ti.setTextSize(15);
        ti.setTypeface(null, Typeface.BOLD);
        ti.setTextColor(Palette.TXT0);
        hd.addView(ti);
        root.addView(hd);

        TextView sub = new TextView(this);
        if (!Lhb.ok()) {
            sub.setText("包内没有 lhb.json（产线未跑或当日不入包），本页无数据");
        } else {
            sub.setText(Lhb.date() + " 盘后 · " + Lhb.n() + " 只上榜 · 席位名来自交易所" + (Lhb.src.isEmpty() ? "" : " · " + Lhb.src));
        }
        sub.setTextSize(10.5f);
        sub.setTextColor(Palette.TXT5);
        sub.setPadding(0, dp(2), 0, dp(6));
        root.addView(sub);

        // 段切换：今日榜 / 席位画像
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setPadding(0, 0, 0, dp(6));
        String[] sn = {"今日榜", "席位画像", "按板块", "近5日"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView c = new TextView(this);
            c.setText(sn[i]);
            c.setTextSize(12);
            c.setPadding(dp(14), dp(6), dp(14), dp(6));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    seg = k;
                    paintSegs();
                    showSeg();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            c.setLayoutParams(lp);
            segs[i] = c;
            sr.addView(c);
        }
        root.addView(sr);

        // 今日榜的排序档
        sortBar = new LinearLayout(this);
        sortBar.setOrientation(LinearLayout.HORIZONTAL);
        sortBar.setPadding(0, dp(2), 0, dp(6));
        String[] cn = {"净额", "单席占比", "性质", "连板"};
        for (int i = 0; i < 4; i++) {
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
            sortBar.addView(c);
        }
        root.addView(sortBar);

        TextView note = new TextView(this);
        note.setText("「游资/大户」是营业部合并口径，不指认具体主体；散户无专用席位、私募走机构专用，两者判不出。"
                + "手法与次日数字来自 " + (Seat.ok() ? Seat.date() : "--") + " 的 90 日回溯，是历史统计，不是预测；"
                + "卖出只有进卖五才看得见，所以「现身率」是下限，只能说明跑得快，不能说明会持有。");
        note.setTextSize(10.5f);
        note.setTextColor(Palette.TXT5);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, 0, 0, dp(8));
        root.addView(note);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        listSeat = new LinearLayout(this);
        listSeat.setOrientation(LinearLayout.VERTICAL);
        root.addView(listSeat);

        listBoard = new LinearLayout(this);
        listBoard.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBoard);

        listMoney = new LinearLayout(this);
        listMoney.setOrientation(LinearLayout.VERTICAL);
        root.addView(listMoney);

        setContentView(sc);
        paintSegs();
        paintChips();
        showSeg();
    }

    void paintSegs() {
        for (int i = 0; i < segs.length; i++) {
            TextView c = segs[i];
            if (c == null) continue;
            boolean on = i == seg;
            c.setTextColor(on ? Palette.ACCENT : Palette.TXT3);
            c.setBackground(Ui.bg(on ? Palette.ACCENT_20 : Palette.CARD,
                    on ? Palette.ACCENT_53 : Palette.LINE, Ui.R_CHIP, this));
        }
    }

    void showSeg() {
        sortBar.setVisibility(seg == SEG_TODAY ? View.VISIBLE : View.GONE);
        list.setVisibility(seg == SEG_TODAY ? View.VISIBLE : View.GONE);
        listSeat.setVisibility(seg == SEG_SEAT ? View.VISIBLE : View.GONE);
        listBoard.setVisibility(seg == SEG_BOARD ? View.VISIBLE : View.GONE);
        listMoney.setVisibility(seg == SEG_5D ? View.VISIBLE : View.GONE);
        if (seg == SEG_TODAY) buildList();
        else if (seg == SEG_SEAT) buildSeatList();
        else if (seg == SEG_BOARD) buildBoardList();
        else buildMoneyList();
        scrollToFocus();
    }

    /** 11.15.1：滚到被指定的那只票。视图可能还没完成布局，所以 post 一次。 */
    void scrollToFocus() {
        if (focusView == null || scv == null) return;
        final View v = focusView;
        scv.post(new Runnable() {
            @Override public void run() {
                try { scv.smoothScrollTo(0, Math.max(0, v.getTop() - dp(8))); } catch (Throwable ignore) { }
            }
        });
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

    /** 11.13.0：按板块聚合。组头给「几只 / 合计净额 / 均涨 / 连板只数」，点开才展开明细，
     *  免得 76 只票全铺出来。板块归属走 Data.bkName（本地 board.json，零联网）。 */
    void buildBoardList() {
        if (listBoard == null) return;
        listBoard.removeAllViews();
        if (!Lhb.ok()) return;
        final java.util.LinkedHashMap<String, ArrayList<String>> g =
                new java.util.LinkedHashMap<String, ArrayList<String>>();
        for (String c : Lhb.codes()) {
            String bk = Data.bkName(this, c);
            if (bk == null || bk.length() == 0) bk = "未归类";
            ArrayList<String> a = g.get(bk);
            if (a == null) { a = new ArrayList<String>(); g.put(bk, a); }
            a.add(c);
        }
        ArrayList<String> ks = new ArrayList<String>(g.keySet());
        Collections.sort(ks, new Comparator<String>() {
            @Override public int compare(String x, String y) {
                return Double.compare(netOf(g.get(y)), netOf(g.get(x)));
            }
        });
        for (String k : ks) listBoard.addView(boardGroup(k, g.get(k)));
    }

    double netOf(ArrayList<String> cs) {
        double s = 0;
        for (String c : cs) {
            Lhb.F f = Lhb.of(c);
            if (f != null) s += f.net;
        }
        return s;
    }

    View boardGroup(final String bk, final ArrayList<String> cs) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        box.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CARD, this));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(5);
        box.setLayoutParams(blp);

        double net = 0, chg = 0;
        int cnt = 0, nlb = 0, mx = 0;
        for (String c : cs) {
            Lhb.F f = Lhb.of(c);
            if (f == null) continue;
            net += f.net;
            chg += f.chg;
            cnt++;
            if (f.lb > 0) { nlb++; if (f.lb > mx) mx = f.lb; }
        }

        TextView hd = new TextView(this);
        android.text.SpannableStringBuilder hb = new android.text.SpannableStringBuilder();
        Ui.sg(hb, bk, Palette.TXT0);
        Ui.sg(hb, "  " + cs.size() + " 只", Palette.TXT4);
        hb.append("  ");
        Ui.sg(hb, Num.amtSigned(net / 1e4), Num.c(net));
        Ui.sg(hb, "  均涨 " + Num.pct(cnt > 0 ? chg / cnt : 0), Palette.TXT3);
        if (nlb > 0) Ui.sg(hb, "  " + nlb + "只连板·最高" + mx + "板", Palette.KEY);
        hd.setText(hb);
        hd.setTextSize(12);
        hd.setSingleLine(true);
        hd.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(hd);

        final LinearLayout kids = new LinearLayout(this);
        kids.setOrientation(LinearLayout.VERTICAL);
        kids.setPadding(0, dp(6), 0, 0);
        kids.setVisibility(View.GONE);
        if (!"未归类".equals(bk)) {
            TextView go = new TextView(this);
            go.setText("查看该板块全部明细 ›");
            go.setTextSize(11.5f);
            go.setTextColor(Palette.ACCENT);
            go.setPadding(0, 0, 0, dp(6));
            go.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try {
                        android.content.Intent it = new android.content.Intent(LhbActivity.this, BlockActivity.class);
                        it.putExtra("bk", bk);
                        startActivity(it);
                    } catch (Throwable e) { }
                }
            });
            kids.addView(go);
        }
        for (String c : cs) {
            Lhb.F f = Lhb.of(c);
            if (f != null) kids.addView(row(c, f));
        }
        box.addView(kids);

        hd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                kids.setVisibility(kids.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });
        return box;
    }

    /** 11.14.0：第四段「近 N 日」——同一批上榜票按多日重算，看谁在被反复做。
     *  口径三句话常驻页顶，不只写文档：上榜口径（进前五才看得见）、净买不是建仓、席位不是人。 */
    void buildMoneyList() {
        if (listMoney == null) return;
        listMoney.removeAllViews();
        if (!Money.load(this)) {
            listMoney.addView(note("多日表未取到：包内 lhb5.json 缺失或解析失败"));
            return;
        }

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(6));
        lb3 = chip("近3日", wdays == 3);
        lb5 = chip("近5日", wdays == 5);
        lb3.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { wdays = 3; buildMoneyList(); }
        });
        lb5.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { wdays = 5; buildMoneyList(); }
        });
        bar.addView(lb3);
        bar.addView(lb5);
        TextView dt = new TextView(this);
        dt.setText("  截至 " + Money.mmdd(Money.date()) + "（" + Money.dayCount() + " 个交易日明细）" + (Money.src.isEmpty() ? "" : " · " + Money.src));
        dt.setTextSize(11);
        dt.setTextColor(Palette.TXT4);
        bar.addView(dt);
        listMoney.addView(bar);

        listMoney.addView(note("上榜口径：只有进买卖前五的席位才看得见，净额是下限，不是全市场主力净额；净买不等于建仓"));

        ArrayList<Money.F> ls = Money.list(wdays, 2);
        if (ls.isEmpty()) {
            listMoney.addView(note("近 " + wdays + " 日没有重复上榜的票（只上过一次的不算「在做」）"));
            return;
        }
        int cap = Math.min(ls.size(), 60);
        for (int i = 0; i < cap; i++) listMoney.addView(row5(ls.get(i)));
        if (ls.size() > cap) {
            listMoney.addView(note("另有 " + (ls.size() - cap) + " 只上榜 2 次及以上的票未显示，可缩短到近 3 日看更集中的"));
        }
    }

    TextView chip(String txt, boolean on) {
        TextView t = new TextView(this);
        t.setText(txt);
        t.setTextSize(11.5f);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        t.setTextColor(on ? Palette.NOTE_ON : Palette.TXT3);
        t.setBackground(Ui.bg(on ? Palette.ACCENT : Palette.CARD2,
                on ? Palette.ACCENT : Palette.LINE, Ui.R_CHIP, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    TextView note(String txt) {
        TextView t = new TextView(this);
        t.setText(txt);
        t.setTextSize(11);
        t.setTextColor(Palette.TXT4);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    View row5(final Money.F f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        boolean hit5 = focus.length() > 0 && focus.equals(f.code);
        box.setBackground(Ui.bg(Palette.CARD2, hit5 ? Palette.ACCENT : Palette.LINE, Ui.R_CARD, this));
        if (hit5) focusView = box;
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(5);
        box.setLayoutParams(blp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(f.nm.isEmpty() ? f.code : f.nm);
        nm.setTextSize(13);
        nm.setTypeface(null, Typeface.BOLD);
        nm.setTextColor(Palette.TXT0);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);

        TextView cd = new TextView(this);
        cd.setText(f.code);
        cd.setTextSize(10.5f);
        cd.setTextColor(Palette.TXT5);
        cd.setPadding(0, 0, dp(8), 0);
        r1.addView(cd);

        if (f.lb > 0) {
            TextView lbt = new TextView(this);
            lbt.setText(f.lb + "板");
            lbt.setTextSize(11);
            lbt.setTypeface(null, Typeface.BOLD);
            lbt.setTextColor(Palette.KEY);
            lbt.setPadding(dp(6), 0, dp(2), 0);
            r1.addView(lbt);
        }
        TextView ch = new TextView(this);
        ch.setText(Num.pct(f.chg));
        ch.setTextSize(13);
        ch.setTypeface(null, Typeface.BOLD);
        ch.setTextColor(Num.c(f.chg));
        r1.addView(ch);
        box.addView(r1);

        android.text.SpannableStringBuilder b2 = new android.text.SpannableStringBuilder();
        if (!f.bk.isEmpty()) Ui.sg(b2, f.bk + " · ", Palette.TXT4);
        Ui.sg(b2, "上榜 " + f.n + " 次 · ", Palette.TXT3);
        Ui.sg(b2, "净 " + Num.amtSigned(f.net / 1e4), Num.c(f.net));
        TextView t2 = new TextView(this);
        t2.setText(b2);
        t2.setTextSize(11);
        t2.setSingleLine(true);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t2.setPadding(0, dp(2), 0, 0);
        box.addView(t2);

        android.text.SpannableStringBuilder b3 = new android.text.SpannableStringBuilder();
        Ui.sg(b3, "机构 ", Palette.TXT4);
        Ui.sg(b3, Num.amtSigned(f.o / 1e4), Num.c(f.o));
        Ui.sg(b3, "  游资 ", Palette.TXT4);
        Ui.sg(b3, Num.amtSigned(f.y / 1e4), Num.c(f.y));
        Ui.sg(b3, "  股通 ", Palette.TXT4);
        Ui.sg(b3, Num.amtSigned(f.b / 1e4), Num.c(f.b));
        Ui.sg(b3, "  ｜ 买 " + f.din + " 天卖 " + f.dout + " 天", Palette.TXT4);
        TextView t3 = new TextView(this);
        t3.setText(b3);
        t3.setTextSize(11);
        t3.setSingleLine(true);
        t3.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(t3);

        StringBuilder sb = new StringBuilder();
        for (double[] a : f.d) {
            int di = (int) a[0];
            if (sb.length() > 0) sb.append(" · ");
            sb.append(Money.mmdd(Money.day(di))).append(" ")
              .append(a[1] >= 0 ? "+" : "").append(fmt1(a[1] / 1e4));
        }
        TextView t4 = new TextView(this);
        t4.setText(sb.toString());
        t4.setTextSize(11);
        t4.setTextColor(Palette.TXT4);
        t4.setSingleLine(true);
        t4.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(t4);

        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    android.content.Intent it = new android.content.Intent(LhbActivity.this, StDetailActivity.class);
                    it.putExtra("code", f.code);
                    startActivity(it);
                } catch (Throwable e) { }
            }
        });
        return box;
    }

    static String fmt1(double v) {
        long x = Math.round(v * 10);
        if (x < 0) return "-" + (Math.abs(x) / 10) + "." + (Math.abs(x) % 10);
        return (x / 10) + "." + (x % 10);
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
                } else if (sort == BY_LB) {
                    int r = Integer.compare(y.lb, x.lb);
                    if (r != 0) return r;
                }
                return Double.compare(Math.abs(y.net), Math.abs(x.net));
            }
        });
        for (int i = 0; i < cs.size(); i++) list.addView(row(cs.get(i), Lhb.of(cs.get(i))));
    }

    /** 席位画像段：按样本量降序，点一行展开三行明细 */
    void buildSeatList() {
        if (listSeat == null) return;
        listSeat.removeAllViews();
        if (!Seat.ok()) {
            TextView t = new TextView(this);
            t.setText("包内没有 seats.json（产线未跑），本段无数据");
            t.setTextSize(11);
            t.setTextColor(Palette.TXT5);
            listSeat.addView(t);
            return;
        }
        for (final String nm : Seat.names()) {
            final Seat.F f = Seat.get(nm);
            if (f == null) continue;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(10), dp(7), dp(10), dp(7));
            box.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CARD, this));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.bottomMargin = dp(5);
            box.setLayoutParams(blp);

            LinearLayout r1 = new LinearLayout(this);
            r1.setOrientation(LinearLayout.HORIZONTAL);
            r1.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = new TextView(this);
            n.setText(nm);
            n.setTextSize(12);
            n.setTextColor(Palette.TXT0);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            n.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r1.addView(n);
            TextView lb = new TextView(this);
            lb.setText(Seat.label(nm));
            lb.setTextSize(10.5f);
            lb.setTextColor(Palette.KEY);
            lb.setPadding(0, 0, dp(8), 0);
            r1.addView(lb);
            TextView nx = new TextView(this);
            nx.setText(Seat.next(nm));
            nx.setTextSize(11);
            nx.setTextColor(Seat.channel(nm) ? Palette.TXT5 : Num.c(f.cl));
            r1.addView(nx);
            box.addView(r1);

            TextView l1 = new TextView(this);
            l1.setText(Seat.line1(nm));
            l1.setTextSize(10.5f);
            l1.setTextColor(Palette.TXT3);
            l1.setPadding(0, dp(2), 0, 0);
            box.addView(l1);

            final LinearLayout more = new LinearLayout(this);
            more.setOrientation(LinearLayout.VERTICAL);
            more.setVisibility(View.GONE);
            TextView l2 = new TextView(this);
            l2.setText(Seat.line2(nm));
            l2.setTextSize(10.5f);
            l2.setTextColor(Palette.TXT3);
            l2.setPadding(0, dp(2), 0, 0);
            more.addView(l2);
            TextView l3 = new TextView(this);
            l3.setText(Seat.line3(nm));
            l3.setTextSize(10.5f);
            l3.setTextColor(Palette.TXT5);
            l3.setPadding(0, dp(2), 0, 0);
            more.addView(l3);
            box.addView(more);

            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    more.setVisibility(more.getVisibility() == View.GONE ? View.VISIBLE : View.GONE);
                }
            });
            listSeat.addView(box);
        }
    }

    /** 主导方净额：谁最大谁主导，排序时用它把「游资主导」的排前面 */
    static double lead(Lhb.F f) {
        return Math.max(f.brk, Math.max(f.org, f.north));
    }

    /** 买五里能画出画像的席位的次收盘中位；没有就 NaN */
    static double nextMed(Lhb.F f) {
        if (f == null || f.b == null) return Double.NaN;
        ArrayList<Double> v = new ArrayList<Double>();
        for (int i = 0; i < f.b.size(); i++) {
            Lhb.S s = f.b.get(i);
            if (Seat.channel(s.n)) continue;
            Seat.F sf = Seat.get(s.n);
            if (sf != null) v.add(sf.cl);
        }
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        int m = v.size() / 2;
        return v.size() % 2 == 1 ? v.get(m) : (v.get(m - 1) + v.get(m)) / 2;
    }

    /** 11.14.1：这只票今天在不在名单里。只回一个词，不给推断 ——
     *  名单是「结构档 × 加分档 → 格子期望」算出来的，榜单外的票没算过结构档，不能外推。 */
    String pickWord(String code) {
        if (pickSet == null) {
            pickSet = new java.util.HashMap<String, String>();
            for (String fn : new String[]{"pick.json", "pick_strict.json"}) {
                try {
                    String js = WrSync.assetTxt(this, fn);
                    if (js == null) continue;
                    org.json.JSONArray pa = new org.json.JSONObject(js).optJSONArray("picks");
                    for (int i = 0; pa != null && i < pa.length(); i++) {
                        org.json.JSONObject o = pa.optJSONObject(i);
                        if (o == null) continue;
                        String c = o.optString("code", "");
                        if (c.isEmpty() || pickSet.containsKey(c)) continue;
                        int hold = o.optInt("hold", 4);
                        double wr = o.optDouble("tac_wr", Double.NaN);
                        pickSet.put(c, Double.isNaN(wr) ? "T+" + hold : "T+" + hold + " " + Num.pct(wr, 1));
                    }
                } catch (Throwable ignore) { }
            }
        }
        return pickSet.get(code);
    }

    View row(final String code, final Lhb.F f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        boolean hit = focus.length() > 0 && focus.equals(code);
        box.setBackground(Ui.bg(Palette.CARD2, hit ? Palette.ACCENT : Palette.LINE, Ui.R_CARD, this));
        if (hit) focusView = box;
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
        if (f.lb > 0) {
            TextView lbt = new TextView(this);
            lbt.setText(f.lb + "板");
            lbt.setTextSize(11);
            lbt.setTypeface(null, Typeface.BOLD);
            lbt.setTextColor(Palette.KEY);
            lbt.setPadding(dp(6), 0, dp(2), 0);
            r1.addView(lbt);
        }
        TextView ch = new TextView(this);
        ch.setText(Num.pct(f.chg));
        ch.setTextSize(13);
        ch.setTypeface(null, Typeface.BOLD);
        ch.setTextColor(Num.c(f.chg));
        r1.addView(ch);
        box.addView(r1);

        TextView vd = new TextView(this);
        String bkm = Data.bkName(this, code);
        if (bkm != null && bkm.length() > 0) {
            android.text.SpannableStringBuilder vb = new android.text.SpannableStringBuilder();
            Ui.sg(vb, bkm + " · ", Palette.TXT4);
            vb.append(Lhb.verdict(f));
            vd.setText(vb);
        } else {
            vd.setText(Lhb.verdict(f));
        }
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
        if (!Double.isNaN(f.m20)) {
            Ui.sg(sb, "  ·  MA20 ", Palette.TXT5);
            Ui.sg(sb, Num.pct(f.m20), f.m20 >= 0 ? Palette.ACCENT : Palette.TXT4);
        }
        String pk = pickWord(code);
        if (pk != null) {
            Ui.sg(sb, "  ·  在名单 ", Palette.TXT5);
            Ui.sg(sb, pk, Palette.KEY);
        }
        double nm2 = nextMed(f);
        if (!Double.isNaN(nm2)) {
            Ui.sg(sb, "  ·  买五席位次日 ", Palette.TXT5);
            Ui.sg(sb, Num.pct(nm2), Num.c(nm2));
        }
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
