package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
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
    static final int SEG_TODAY = 0, SEG_SEAT = 1, SEG_BOARD = 2, SEG_5D = 3, SEG_NEXT = 4;
    int sort = BY_NET;
    int seg = SEG_TODAY;
    String focus = "";              // 11.15.1：从详情页「→ 资金观察」带过来的代码，落到它所在的那一段并滚过去
    ScrollView scv;
    View focusView;
    LinearLayout list;
    LinearLayout listSeat;
    LinearLayout listBoard;
    LinearLayout listMoney;
    LinearLayout listNext;
    int wdays = 5;                 // 多日资金窗口：3 或 5 个交易日
    TextView lb3, lb5;
    java.util.HashMap<String, String> pickSet = null;   // 11.14.1 名单代码 -> 「T+4 46.1%」
    LinearLayout sortBar;
    TextView chipSort;
    LinearLayout seatBody;
    LinearLayout qRow;
    String qList = "";         // 今日榜 / 近5日 的票筛选（名称或代码）
    String seatQ = "";
    int seatKind = 0;          // 0 全部 / 1 机构专用 / 2 股通 / 3 营业部
    final TextView[] segs = new TextView[5];

    // 11.31.0：资金页各行的实时现价（腾讯 qt，批量走 PickTrack.quoteBatch，自带 3 秒复用缓存）。
    // 取不到就留空，行里不编价格；快照涨幅仍是上榜当日口径，两者分开写、不混算。
    final java.util.HashMap<String, double[]> qPx = new java.util.HashMap<String, double[]>();
    volatile boolean qBusy = false;
    volatile long qTs = 0;
    static final long Q_TTL = 60000;   // 报价缓存 60 秒，过期自动重取；盘后为最近一次收盘价

    /** 批量取实时现价；已有报价（且未过 60 秒）或一轮在跑就不重复请求。回执回来重画当前段。 */
    void ensureQuotes(java.util.List<String> codes) {
        if (codes == null || codes.isEmpty() || qBusy) return;
        boolean all = true;
        for (String c : codes) if (c != null && !qPx.containsKey(c)) { all = false; break; }
        if (all && System.currentTimeMillis() - qTs < Q_TTL) return;
        qBusy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.HashMap<String, double[]> m;
                try { m = PickTrack.quoteBatch(codes); } catch (Throwable t) { m = new java.util.HashMap<String, double[]>(); }
                final java.util.HashMap<String, double[]> mm = m;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        qBusy = false;
                        qPx.clear();
                        if (mm != null) qPx.putAll(mm);
                        qTs = System.currentTimeMillis();
                        if (!isFinishing()) showSeg();
                    }
                });
            }
        }).start();
    }

    /** 实时现价：v[1]=昨收、v[2]=现价；取不到（停牌/无回执）返回 null，由行省略不编数字。 */
    double[] quoteOf(String code) {
        if (code == null) return null;
        return qPx.get(code);
    }

    /** 行内实时现价标签；无报价返回 null。颜色按实时涨跌（红涨绿跌，与快照涨幅同口径）。 */
    TextView pxTag(String code) {
        double[] v = quoteOf(code);
        if (v == null || v.length < 3 || v[2] <= 0) return null;
        TextView t = Ui.t(this, Ui.TS_TITLE2, Palette.TXT0, true);
        t.setText(Fmt.fmt(v[2], 2));
        if (v[1] > 0) t.setTextColor(Num.c((v[2] / v[1] - 1) * 100));
        t.setPadding(dp(6), 0, 0, 0);
        return t;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Lhb.load(this);
        Seat.load(this);
        // 11.24.0：focus 必须先取值再用——11.15.1 原来先用后赋，带 focus 进来那次永远不生效。
        focus = getIntent().getStringExtra("focus") == null ? "" : getIntent().getStringExtra("focus");
        // 11.25.0：默认落在「次日候选」（打板型冲高清单）；带 focus 进来时按原逻辑找票
        if (focus.isEmpty()) seg = SEG_NEXT;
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
        TextView back = Ui.tap(Ui.t(this, Ui.TS_H2, Palette.ACCENT));
        back.setText("‹ 返回");
        back.setPadding(0, dp(4), dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView ti = Ui.t(this, Ui.TS_H2, Palette.TXT0, true);
        ti.setText("资金观察 · 席位性质");
        hd.addView(ti);
        root.addView(hd);

        TextView sub = new TextView(this);
        if (!Lhb.ok()) {
            sub.setText("包内没有 lhb.json（产线未跑或当日不入包），本页无数据");
        } else {
            sub.setText(Lhb.date() + " 盘后 · " + Lhb.n() + " 只上榜 · 席位名来自交易所" + (Lhb.src.isEmpty() ? "" : " · " + Lhb.src));
        }
        sub.setTextSize(Ui.TS_MICRO);
        sub.setTextColor(Palette.TXT5);
        sub.setPadding(0, dp(2), 0, dp(6));
        root.addView(sub);

        // 段切换：今日榜 / 席位画像
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setPadding(0, 0, 0, dp(6));
        String[] sn = {"今日榜", "席位画像", "按板块", "近5日", "次日候选"};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            TextView c = new TextView(this);
            c.setText(sn[i]);
            c.setTextSize(Ui.TS_NOTE);
            c.setPadding(dp(9), dp(6), dp(9), dp(6));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    seg = k;
                    paintSegs();
                    showSeg();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            segs[i] = c;
            sr.addView(c);
        }
        root.addView(sr);

        // 11.24.0：排序档从 4 个常驻 chip 收成「排序：XX ▾」一个按钮（点开弹层选），
        // 口径说明从整段灰字收成「口径说明 ›」，完整原文放弹层。首屏把两排让给列表。
        sortBar = new LinearLayout(this);
        sortBar.setOrientation(LinearLayout.HORIZONTAL);
        sortBar.setGravity(Gravity.CENTER_VERTICAL);
        sortBar.setPadding(0, 0, 0, dp(8));
        chipSort = chip("排序：净额 ▾", false);
        chipSort.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickSort(); }
        });
        sortBar.addView(chipSort);
        TextView why = chip("口径说明 ›", false);
        why.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showNote(); }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = dp(8);
        sortBar.addView(why, wlp);
        root.addView(sortBar);

        // 11.24.1：今日榜与近5日都可能几十只，加一个按名称/代码过滤的搜索框。
        // 只过滤显示，不动 lhb.json/lhb5.json；两段共用同一个关键字。
        qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.VERTICAL);
        qRow.setPadding(0, 0, 0, dp(6));
        EditText qe = new EditText(this);
        qe.setSingleLine(true);
        qe.setTextSize(Ui.TS_NOTE);
        qe.setHint("搜票名/代码（今日榜与近5日共用）");
        qe.setTextColor(Palette.TXT0);
        qe.setHintTextColor(Palette.TXT5);
        qe.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CHIP, this));
        qe.setPadding(dp(10), dp(6), dp(10), dp(6));
        qe.setText(qList);
        qe.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b2, int c2) { }
            @Override public void onTextChanged(CharSequence c, int a, int b2, int c2) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                qList = e.toString().trim();
                if (seg == SEG_TODAY) buildList();
                else if (seg == SEG_5D) buildMoneyList();
            }
        });
        qRow.addView(qe);
        root.addView(qRow);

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

        listNext = new LinearLayout(this);
        listNext.setOrientation(LinearLayout.VERTICAL);
        root.addView(listNext);

        setContentView(sc);
        paintSegs();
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
        if (qRow != null) qRow.setVisibility(
                (seg == SEG_TODAY || seg == SEG_5D) ? View.VISIBLE : View.GONE);
        list.setVisibility(seg == SEG_TODAY ? View.VISIBLE : View.GONE);
        listSeat.setVisibility(seg == SEG_SEAT ? View.VISIBLE : View.GONE);
        listBoard.setVisibility(seg == SEG_BOARD ? View.VISIBLE : View.GONE);
        listMoney.setVisibility(seg == SEG_5D ? View.VISIBLE : View.GONE);
        listNext.setVisibility(seg == SEG_NEXT ? View.VISIBLE : View.GONE);
        if (seg == SEG_TODAY) buildList();
        else if (seg == SEG_SEAT) buildSeatList();
        else if (seg == SEG_BOARD) buildBoardList();
        else if (seg == SEG_5D) buildMoneyList();
        else buildNextList();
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
        LinearLayout box = Dz.cardDense(this, Palette.CARD2);   // 11.21.0：统一密排卡骨架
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
        hd.setTextSize(Ui.TS_BODY);
        hd.setSingleLine(true);
        hd.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(hd);

        final LinearLayout kids = new LinearLayout(this);
        kids.setOrientation(LinearLayout.VERTICAL);
        kids.setPadding(0, dp(6), 0, 0);
        kids.setVisibility(View.GONE);
        if (!"未归类".equals(bk)) {
            TextView go = Ui.t(this, Ui.TS_NOTE, Palette.ACCENT);
            go.setText("查看该板块全部明细 ›");
            go.setPadding(0, 0, 0, dp(6));
            go.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try {
                        android.content.Intent it = Router.block(LhbActivity.this);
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
        TextView dt = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
        dt.setText("  窗口 " + wdays + " 天 ｜ 截至 " + Money.mmdd(Money.date())
                + " ｜ 表内 " + Money.dayCount() + " 天" + (Money.src.isEmpty() ? "" : " · " + Money.src));
        bar.addView(dt);
        listMoney.addView(bar);

        listMoney.addView(note("上榜口径：只有进买卖前五的席位才看得见，净额是下限，不是全市场主力净额；净买不等于建仓"));

        ArrayList<Money.F> ls = Money.list(wdays, 2);
        if (qList.length() > 0) {
            ArrayList<Money.F> f2 = new ArrayList<Money.F>();
            for (Money.F mf : ls) {
                if (mf.code.contains(qList) || (mf.nm != null && mf.nm.contains(qList))) f2.add(mf);
            }
            ls = f2;
        }
        ArrayList<String> qcs = new ArrayList<String>();
        for (Money.F mf : ls) qcs.add(mf.code);
        ensureQuotes(qcs);
        if (ls.isEmpty()) {
            listMoney.addView(note(qList.length() > 0
                    ? ("近 " + wdays + " 日没有匹配「" + qList + "」的重复上榜票")
                    : ("近 " + wdays + " 日没有重复上榜的票（只上过一次的不算「在做」）")));
            return;
        }
        int cap = Math.min(ls.size(), 60);
        for (int i = 0; i < cap; i++) listMoney.addView(row5(ls.get(i)));
        if (ls.size() > cap) {
            listMoney.addView(note("另有 " + (ls.size() - cap) + " 只上榜 2 次及以上的票未显示，可缩短到近 3 日看更集中的"));
        }
    }

    /** 11.25.0：次日冲高候选（打板型）。每只 4 行：名称档位 / 板块与分位 / 席位质量 / 理由，风险另起一行。 */
    void buildNextList() {
        if (listNext == null) return;
        listNext.removeAllViews();
        if (!Lhb.ok()) {
            listNext.addView(note("包内没有 lhb.json（产线未跑或当日不入包），本段无数据"));
            return;
        }
        listNext.addView(note("打板型打分：板块强度 35（板块主力净流入全市场分位 15 + 上榜只数 7 + 均涨 7 + 最高板 6）"
                + " + 席位质量 25 + 结构强度 25 + 资金强度 15（净买占成交额）。"
                + "S 档=当日唯一最高分加冕（分不一定到 75，实测真实数据最高才 68）；A 60–74 / B 45–59，"
                + "全页前 10 只、同一板块最多 2 只，ST 与退市整理已剔除。这是按历史统计排序的观察清单，"
                + "不是涨停概率，也不保证次日上涨；「席位3日胜率」是该席位的历史表现，不是本票的胜率。"
                + "每行开头的「同类」是把全 A 六年日线里形态相同（连板高度相同、当日涨幅同档、距 20 线同档）的样本数出来——"
                + "n 是样本只数，后面是这些样本次日最高较当日收盘的中位涨幅、75% 分位与 ≥5% 的占比"
                + "（用中位而不用均值：均值会被少数连板日拉高，2 板涨停那组均值 6.9% 而中位 9.5%）；它是历史分布，不是本票的概率。"));
        try { StockFlow.load(this); } catch (Throwable ignore) { }
        ArrayList<Tomorrow.C> ls = Tomorrow.build(this, pickMap());
        ArrayList<String> qcs = new ArrayList<String>();
        for (Tomorrow.C o : ls) qcs.add(o.code);
        ensureQuotes(qcs);
        if (ls.isEmpty()) {
            listNext.addView(note("今日没有达到 B 档（45 分）的上榜票——宁可空着，不硬凑"));
            return;
        }
        double mx = 0;
        int nS = 0, nA = 0, nB = 0;
        for (int i = 0; i < ls.size(); i++) {
            Tomorrow.C o = ls.get(i);
            if (o.score > mx) mx = o.score;
            if ("S".equals(o.grade)) nS++;
            else if ("A".equals(o.grade)) nA++;
            else nB++;
        }
        listNext.addView(note("本日榜内最高 " + Fmt.fmt(mx, 0) + " 分；档位 S " + nS + " / A " + nA
                + " / B " + nB + "（S 只加冕当日唯一最高分，否则没有 S；空档=当日没有该级别，不放水凑档）"));
        listNext.addView(note(trkLine()));
        for (int i = 0; i < ls.size(); i++) listNext.addView(nextRow(ls.get(i), i + 1));
    }

    /** 11.27.0：次日候选的「自己准不准」。产线 gen_tomorrow_track.py 每天记账，
     *  下一个交易日收盘后用全 A 日线回填次日开/高/收，这里只做转述——
     *  没有已结算记录就照实说 0 条，不拿别的东西凑一个百分比上来。 */
    String trkLine() {
        org.json.JSONObject tk = null;
        try { tk = Lhb.trkOf(); } catch (Throwable ignore) { }
        if (tk == null) {
            return "跟踪：本包还没有记账数据（产线未跑结算脚本），所以不显示次日胜率";
        }
        int n = tk.optInt("n", 0);
        String last = tk.optString("last", "");
        if (n <= 0) {
            return "跟踪：已从 " + (last.isEmpty() ? "上一交易日" : last) + " 起每天记账，"
                    + "当前已结算 0 条——等下一个交易日收盘后自动回填次日涨幅，"
                    + "没有结算数据就不编胜率";
        }
        return "跟踪：已结算 " + n + " 条 · 次日上涨 " + Num.share(tk.optDouble("upRate", 0))
                + " · 收盘≥9.5% " + Num.share(tk.optDouble("limRate", 0))
                + " · 收盘≥5% " + Num.share(tk.optDouble("bigRate", 0))
                + " · 均涨 " + Num.pct(tk.optDouble("avgNx", 0), 1)
                + " · 次日最高均 " + Num.pct(tk.optDouble("avgHi", 0), 1)
                + "（口径：T 日收盘 → T+1 收盘，只算进榜单的票，不减去大盘）";
    }

    /** 11.29.0：把「连板 + 涨幅档 + 距20线档」压成 3 个字符，与产线 gen_pattern_stats.py 的格子名逐字一致。
     *  三端（手机 / PC / 产线）必须同一条，改一处就要同步另两处。 */
    static String patKey(Tomorrow.C o) {
        String a = (o.lb <= 0) ? "0" : (o.lb == 1 ? "1" : (o.lb == 2 ? "2" : "3"));
        double c = o.chg;
        String b = (c < 0) ? "n" : (c < 3 ? "w" : (c < 7 ? "m" : (c < 9.5 ? "h" : "l")));
        String d = "?";
        if (!Double.isNaN(o.m20)) {
            double v = o.m20;
            d = (v < -5) ? "d" : (v < 0 ? "o" : (v < 10 ? "p" : (v < 25 ? "q" : "r")));
        }
        return a + b + d;
    }

    /** 同类样本的格子；没有（样本<30 或该格子没覆盖）就返回 null，由调用方照实不显示，不编数字。 */
    static double[] patCell(Tomorrow.C o) {
        org.json.JSONObject pt = null;
        try { pt = Lhb.patOf(); } catch (Throwable ignore) { }
        if (pt == null) return null;
        org.json.JSONObject k = pt.optJSONObject("k");
        if (k == null) return null;
        org.json.JSONArray a = k.optJSONArray(patKey(o));
        if (a == null || a.length() < 11) return null;
        double[] r = new double[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.optDouble(i, 0);
        return r;
    }

    View nextRow(final Tomorrow.C o, int idx) {
        LinearLayout box = Dz.cardDense(this, Palette.CARD2);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(5);
        box.setLayoutParams(blp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView rk = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        rk.setText(idx + ".");
        rk.setPadding(0, 0, dp(5), 0);
        r1.addView(rk);
        TextView nm = Ui.t(this, Ui.TS_TITLE2, Palette.TXT0, true);
        nm.setText(o.nm);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r1.addView(nm);
        TextView gd = Ui.t(this, Ui.TS_TINY, o.grade.equals("S") ? Palette.WARN : Palette.KEY, true);
        gd.setText(o.grade + " " + Fmt.fmt(o.score, 0) + "分");
        gd.setPadding(dp(6), 0, dp(6), 0);
        r1.addView(gd);
        TextView ch = Ui.t(this, Ui.TS_TITLE2, Num.c(o.chg), true);
        ch.setText(Num.pct(o.chg));
        r1.addView(ch);
        TextView pxt = pxTag(o.code);
        if (pxt != null) r1.addView(pxt);
        if (o.lb > 0) {
            TextView lbt = Ui.t(this, Ui.TS_TINY, Palette.KEY, true);
            lbt.setText(" " + o.lb + "板");
            r1.addView(lbt);
        }
        box.addView(r1);

        android.text.SpannableStringBuilder b2 = new android.text.SpannableStringBuilder();
        Ui.sg(b2, o.bk, Palette.TXT3);
        if (!Double.isNaN(o.bkMf)) {
            Ui.sg(b2, " ｜ 板块主力净 " + Num.amtSigned(o.bkMf)
                    + (o.bkRankMf > 0 ? ("（第 " + o.bkRankMf + "/" + o.bkMfN + "）") : ""),
                    o.bkMf < 0 ? Palette.WARN : Palette.TXT4);
        } else {
            Ui.sg(b2, " ｜ 板块资金流未覆盖", Palette.WARN);
        }
        Ui.sg(b2, " ｜ 上榜净 " + Num.amtSigned(o.bkNet / 1e4), Palette.TXT4);
        TextView t2 = new TextView(this);
        t2.setText(b2);
        t2.setTextSize(Ui.TS_TINY);
        t2.setSingleLine(true);
        t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t2.setPadding(0, dp(2), 0, 0);
        box.addView(t2);

        android.text.SpannableStringBuilder b3 = new android.text.SpannableStringBuilder();
        double[] pc = patCell(o);
        if (pc != null) {
            Ui.sg(b3, "同类 " + Fmt.fmt(pc[0], 0) + " 只 · 次高中位 " + Num.pct(pc[7], 1)
                    + " · 75%位 " + Num.pct(pc[8], 1)
                    + " · ≥5% " + Num.share(pc[2]) + " ｜ ", Palette.TXT5);
        }
        if (!o.lead.isEmpty()) Ui.sg(b3, o.lead, Palette.TXT3);
        if (!o.pick.isEmpty()) Ui.sg(b3, (b3.length() > 0 ? " ｜ " : "") + "名单 " + o.pick, Palette.KEY);
        Ui.sg(b3, (b3.length() > 0 ? " ｜ " : "") + "净买占额 " + Num.pct(o.netRate, 1),
                o.netRate >= 10 ? Palette.KEY : Palette.TXT4);
        if (!Double.isNaN(o.prob)) {
            Ui.sg(b3, (b3.length() > 0 ? " ｜ " : "") + "席位3日胜率 " + Num.pct(o.prob, 0), Palette.TXT4);
        }
        if (!Double.isNaN(o.nextMed)) {
            Ui.sg(b3, " ｜ 买五次日 " + Num.pct(o.nextMed), Num.c(o.nextMed));
        }
        if (b3.length() > 0) {
            TextView t3 = new TextView(this);
            t3.setText(b3);
            t3.setTextSize(Ui.TS_TINY);
            t3.setSingleLine(true);
            t3.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t3.setPadding(0, dp(2), 0, 0);
            box.addView(t3);
        }

        StringBuilder w = new StringBuilder();
        for (String x : o.why) { if (w.length() > 0) w.append(" · "); w.append(x); }
        TextView t4 = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        t4.setText(w.toString());
        t4.setPadding(0, dp(3), 0, 0);
        box.addView(t4);

        StringBuilder r = new StringBuilder();
        for (String x : o.risk) { if (r.length() > 0) r.append("；"); r.append(x); }
        TextView t5 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        t5.setText("风险：" + r);
        t5.setPadding(0, dp(1), 0, dp(1));
        box.addView(t5);

        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(LhbActivity.this, "").putExtra("code", o.code));
            }
        });
        return box;
    }

    TextView chip(String txt, boolean on) {
        TextView t = Ui.t(this, Ui.TS_NOTE, on ? Palette.NOTE_ON : Palette.TXT3);
        t.setText(txt);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        t.setBackground(Ui.bg(on ? Palette.ACCENT : Palette.CARD2,
                on ? Palette.ACCENT : Palette.LINE, Ui.R_CHIP, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    TextView note(String txt) {
        TextView t = Ui.t(this, Ui.TS_TINY, Palette.TXT4);
        t.setText(txt);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    View row5(final Money.F f) {
        boolean hit5 = focus.length() > 0 && focus.equals(f.code);
        LinearLayout box = Dz.cardDense(this, Palette.CARD2, hit5 ? Palette.ACCENT : Palette.LINE);
        if (hit5) focusView = box;
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(5);
        box.setLayoutParams(blp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = Ui.t(this, Ui.TS_TITLE2, Palette.TXT0, true);
        nm.setText(f.nm.isEmpty() ? f.code : f.nm);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);

        TextView cd = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        cd.setText(f.code);
        cd.setPadding(0, 0, dp(8), 0);
        r1.addView(cd);
        TextView pxt = pxTag(f.code);
        if (pxt != null) r1.addView(pxt);

        if (f.lb > 0) {
            TextView lbt = Ui.t(this, Ui.TS_TINY, Palette.KEY, true);
            lbt.setText(f.lb + "板");
            lbt.setPadding(dp(6), 0, dp(2), 0);
            r1.addView(lbt);
        }
        TextView ch = Ui.t(this, Ui.TS_TITLE2, Num.c(f.chg), true);
        ch.setText(Num.pct(f.chg));
        r1.addView(ch);
        box.addView(r1);

        android.text.SpannableStringBuilder b2 = new android.text.SpannableStringBuilder();
        if (!f.bk.isEmpty()) Ui.sg(b2, f.bk + " · ", Palette.TXT4);
        Ui.sg(b2, "上榜 " + f.n + " 次 · ", Palette.TXT3);
        Ui.sg(b2, "净 " + Num.amtSigned(f.net / 1e4), Num.c(f.net));
        TextView t2 = new TextView(this);
        t2.setText(b2);
        t2.setTextSize(Ui.TS_TINY);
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
        t3.setTextSize(Ui.TS_TINY);
        t3.setSingleLine(true);
        t3.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(t3);

        // 11.24.0：逐日明细原来串成一行、窄屏被省略号吃掉最后几天，而「这几天在买还是在卖」
        // 恰恰要读全。改成按天分格：一格一天（最多 5 格），上行日期、下行净额带色。
        LinearLayout dayRow = new LinearLayout(this);
        dayRow.setOrientation(LinearLayout.HORIZONTAL);
        dayRow.setPadding(0, dp(4), 0, 0);
        int dn = 0;
        for (double[] a : f.d) {
            if (dn >= 5) break;
            dn++;
            int di = (int) a[0];
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            TextView dtt = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            dtt.setText(Money.mmdd(Money.day(di)));
            cell.addView(dtt);
            TextView ntt = Ui.t(this, Ui.TS_TINY, Num.c(a[1]), true);
            ntt.setText(Num.amtSigned(a[1] / 1e4));
            cell.addView(ntt);
            dayRow.addView(cell, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        if (dn > 0) box.addView(dayRow);

        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    android.content.Intent it = Router.detail(LhbActivity.this, "");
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
        if (qList.length() > 0) {
            ArrayList<String> f2 = new ArrayList<String>();
            for (String c : cs) {
                Lhb.F lf = Lhb.of(c);
                String nm2 = lf == null ? "" : lf.nm;
                if (c.contains(qList) || (nm2 != null && nm2.contains(qList))) f2.add(c);
            }
            cs = f2;
        }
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
        if (cs.isEmpty() && qList.length() > 0) {
            list.addView(note("今日榜里没有匹配「" + qList + "」的票：换个字，或清空搜索框"));
            return;
        }
        if (qList.length() > 0 && cs.size() > 0) {
            list.addView(note("筛出 " + cs.size() + " 只（今日榜共 " + Lhb.n() + " 只）"));
        }
        ensureQuotes(cs);
        for (int i = 0; i < cs.size(); i++) list.addView(row(cs.get(i), Lhb.of(cs.get(i))));
    }

    /** 席位画像段：按样本量降序，点一行展开三行明细 */
    void buildSeatList() {
        if (listSeat == null) return;
        listSeat.removeAllViews();
        if (!Seat.ok()) {
            TextView t = Ui.t(this, Ui.TS_TINY, Palette.TXT5);
            t.setText("包内没有 seats.json（产线未跑），本段无数据");
            listSeat.addView(t);
            return;
        }
        // 11.24.0：席位多了只能盲滑。加搜索框 + 通道筛选，只过滤显示，不动 seats.json 与 90 日统计。
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.VERTICAL);
        sr.setPadding(0, 0, 0, dp(6));
        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setTextSize(Ui.TS_NOTE);
        et.setHint("搜席位名，如「机构专用」「章盟主」");
        et.setTextColor(Palette.TXT0);
        et.setHintTextColor(Palette.TXT5);
        et.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CHIP, this));
        et.setPadding(dp(10), dp(6), dp(10), dp(6));
        et.setText(seatQ);
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c2, int a, int b2, int c2n) { }
            @Override public void onTextChanged(CharSequence c2, int a, int b2, int c2n) { }
            @Override public void afterTextChanged(android.text.Editable e2) {
                seatQ = e2.toString().trim();
                if (seatBody != null) fillSeatRows(seatBody);
            }
        });
        sr.addView(et);
        LinearLayout kr = new LinearLayout(this);
        kr.setOrientation(LinearLayout.HORIZONTAL);
        kr.setPadding(0, dp(6), 0, 0);
        String[] kn = {"全部", "机构", "股通", "营业部"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView c = chip(kn[i], seatKind == i);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (seatKind == k) return;
                    seatKind = k;
                    buildSeatList();
                }
            });
            kr.addView(c);
        }
        sr.addView(kr);
        listSeat.addView(sr);
        seatBody = new LinearLayout(this);
        seatBody.setOrientation(LinearLayout.VERTICAL);
        listSeat.addView(seatBody);
        fillSeatRows(seatBody);
    }

    /** 席位是否通过搜索与通道筛选 */
    boolean seatHit(String nm) {
        if (seatQ.length() > 0 && !nm.contains(seatQ) && !Seat.aliasHit(nm, seatQ)) return false;
        if (seatKind == 1) return nm.contains("机构专用");
        if (seatKind == 2) return nm.contains("股通");
        if (seatKind == 3) return !Seat.channel(nm);
        return true;
    }

    void fillSeatRows(LinearLayout body) {
        body.removeAllViews();
        int shown = 0;
        for (final String nm : Seat.names()) {
            if (!seatHit(nm)) continue;
            shown++;
            final Seat.F f = Seat.get(nm);
            if (f == null) continue;
            LinearLayout box = Dz.cardDense(this, Palette.CARD2);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.bottomMargin = dp(5);
            box.setLayoutParams(blp);

            LinearLayout r1 = new LinearLayout(this);
            r1.setOrientation(LinearLayout.HORIZONTAL);
            r1.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = Ui.t(this, Ui.TS_BODY, Palette.TXT0);
            n.setText(nm);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            n.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r1.addView(n);
            // #742：名号灰字旁注（本机私有对照，非官方、可能错配漂移）；无映射留空不补
            String alias = Seat.alias(nm);
            if (!alias.isEmpty()) {
                TextView al = Ui.t(this, Ui.TS_MICRO, Palette.TXT4, false);
                al.setText("· " + alias);
                al.setSingleLine(true);
                al.setEllipsize(android.text.TextUtils.TruncateAt.END);
                al.setPadding(0, 0, dp(6), 0);
                al.setContentDescription("名号「" + alias + "」为市场流传对照，非官方，可能错配漂移");
                r1.addView(al);
            }
            TextView lb = Ui.t(this, Ui.TS_MICRO, Palette.KEY);
            lb.setText(Seat.label(nm));
            lb.setPadding(0, 0, dp(8), 0);
            r1.addView(lb);
            TextView nx = Ui.t(this, Ui.TS_TINY, Seat.channel(nm) ? Palette.TXT5 : Num.c(f.cl));
            nx.setText(Seat.next(nm));
            r1.addView(nx);
            box.addView(r1);

            TextView l1 = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
            l1.setText(Seat.line1(nm));
            l1.setPadding(0, dp(2), 0, 0);
            box.addView(l1);

            final LinearLayout more = new LinearLayout(this);
            more.setOrientation(LinearLayout.VERTICAL);
            more.setVisibility(View.GONE);
            TextView l2 = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
            l2.setText(Seat.line2(nm));
            l2.setPadding(0, dp(2), 0, 0);
            more.addView(l2);
            TextView l3 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            l3.setText(Seat.line3(nm));
            l3.setPadding(0, dp(2), 0, 0);
            more.addView(l3);
            box.addView(more);

            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    more.setVisibility(more.getVisibility() == View.GONE ? View.VISIBLE : View.GONE);
                }
            });
            body.addView(box);
        }
        if (shown == 0) body.addView(note("没有匹配的席位：换个关键字，或把筛选切回「全部」"));
    }

    /** 11.24.0：排序档改成弹层（原来 4 个常驻 chip 只在今日榜有效，白占一排） */
    void pickSort() {
        final String[] nm = {"净额", "单席占比", "性质", "连板"};
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle("今日榜排序口径");
        b.setSingleChoiceItems(nm, sort, new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int which) {
                sort = which;
                if (chipSort != null) chipSort.setText("排序：" + nm[which] + " ▾");
                d.dismiss();
                buildList();
            }
        });
        b.setNegativeButton("取消", null);
        b.show();
    }

    /** 11.24.0：口径说明完整原文。原来常驻页顶 3 行多，每次切段都重读一遍。 */
    void showNote() {
        String n1 = "「游资/大户」是营业部合并口径，不指认具体主体；散户无专用席位、私募走机构专用，两者判不出。";
        String n2 = "手法与次日数字来自 " + (Seat.ok() ? Seat.date() : "--")
                + " 的 90 日回溯，是历史统计，不是预测；卖出只有进卖五才看得见，"
                + "所以「现身率」是下限，只能说明跑得快，不能说明会持有。";
        String n3 = "上榜口径：只有进买卖前五的席位才看得见，净额是下限，不是全市场主力净额；"
                + "净买不等于建仓，同时看「买 N 天卖 M 天」。";
        String n4 = "席位后附的名号是市场流传对照、非官方，同一营业部可能被多个主体共用，"
                + "可能错配或随时间漂移；名号只作名称陈列，不代表本人，也不据此判断实力或买卖方向。";
        new android.app.AlertDialog.Builder(this).setTitle("口径说明")
                .setMessage(n1 + "\n\n" + n2 + "\n\n" + n3 + "\n\n" + n4)
                .setPositiveButton("知道了", null).show();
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
    java.util.HashMap<String, String> pickMap() {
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
        return pickSet;
    }

    String pickWord(String code) {
        String w = pickMap().get(code);
        return w;
    }

    View row(final String code, final Lhb.F f) {
        boolean hit = focus.length() > 0 && focus.equals(code);
        LinearLayout box = Dz.cardDense(this, Palette.CARD2, hit ? Palette.ACCENT : Palette.LINE);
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
        nm.setTextSize(Ui.TS_TITLE2);
        nm.setTypeface(null, Typeface.BOLD);
        nm.setTextColor(Palette.TXT0);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);
        TextView cd = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        cd.setText(code);
        cd.setPadding(0, 0, dp(8), 0);
        r1.addView(cd);
        TextView pxt = pxTag(code);
        if (pxt != null) r1.addView(pxt);
        if (f.lb > 0) {
            TextView lbt = Ui.t(this, Ui.TS_TINY, Palette.KEY, true);
            lbt.setText(f.lb + "板");
            lbt.setPadding(dp(6), 0, dp(2), 0);
            r1.addView(lbt);
        }
        TextView ch = Ui.t(this, Ui.TS_TITLE2, Num.c(f.chg), true);
        ch.setText(Num.pct(f.chg));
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
        vd.setTextSize(Ui.TS_TINY);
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
        t.setTextSize(Ui.TS_MICRO);
        t.setPadding(0, dp(2), 0, 0);
        box.addView(t);

        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.detail(LhbActivity.this, "")
                        .putExtra("code", code));
            }
        });
        return box;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // 11.18.4：远端表落地即重画（板块热度/板块资金/席位这些都走这条路）。
    // 以前只在 onCreate 读一次表，static ok 一为真就不再重读，页面会一直停在旧日期。
    long seenStamp = 0;
    Runnable landHk = null;

    @Override protected void onResume() {
        super.onResume();
        if (landHk == null) landHk = new Runnable() {
            @Override public void run() {
                // 已经在关/已重建过的那一份不再重画（拉表回执里自己会 recreate 一次）
                if (isFinishing()) return;
                try { recreate(); } catch (Throwable ignore) { }
            }
        };
        WrSync.watchLand(landHk);
        if (seenStamp == 0) seenStamp = WrSync.STAMP;
        else if (seenStamp != WrSync.STAMP) { seenStamp = WrSync.STAMP; recreate(); }
    }

    @Override protected void onPause() {
        super.onPause();
        if (landHk != null) WrSync.unwatchLand(landHk);
    }
}
