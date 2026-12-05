package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import org.json.JSONObject;

/**
 * 8.9.48 指数详细页：点首页指数卡进来。
 * 8.9.49 加结构：日线 / 60分 / 30分三个周期的笔与中枢。
 * 8.39.9 从 3 个扩到 5 个：加沪深300、中证2000。清单只认 Data.IDX 一份出处，
 *   首页横排、本页标签、缓存里的 idx 数组顺序天然一致，点第几格就进第几支。
 *
 * 阈值为什么和个股不一样：个股日线用 6%，是因为个股波动大。指数拿 6% 去切会上不了笔——
 * 实测 200 根日线（2026-01-30 ~ 11-30），上证 6% 只切出 7 个转折点，中枢永远"笔延伸"；
 * 创业板 6% 正好 38 点。所以各指数各定一档，口径是「200 根日线切出 30~40 个转折点」：
 * 上证 3%（31 点）/ 深成 4%（43 点）/ 创业板 6%（38 点）/ 沪深300 3%（37 点）/ 中证2000 5%（39 点）。
 * 60 分、30 分仍沿用个股口径（3% + 间隔 3 根），实测上证 8 点、深成 18 点、创业板 28 点，够用。
 */
public class IndexActivity extends Activity {

    /** 与首页横排同一份清单（Data.idx()）：9.3.2 起清单可配置，必须每次现取，不能 static final 捕获 */
    static String[][] IDX() { return Data.idx(); }

    /**
     * 日线笔阈值 / 中枢最小宽度：**按 code 查，不按下标**。
     *
     * 11.2.1 修崩溃：原来写的是 `THD[cur]`、`MIND[cur]` 两个 5 元素数组，
     * 但指数清单从那以后扩到了 8 个（10.7.26 加恒指，10.7.28 加韩指、日经，且清单已配置化），
     * 点第 6 个以后必然 ArrayIndexOutOfBoundsException（真机：length=5; index=6，
     * 点位在 IndexActivity$5.run，即日线在后台线程算 calc 的那一句）。
     * 按下标的另一个隐患是清单改序后静默串位——10.7.26 首页短名就踩过一次，这里同样不能用下标。
     *
     * 未标定的（恒指 / 韩指 / 日经）用 0.04 / 0.008 兜底：比 A 股中位略宽一档，宁可粗，不能崩。
     */
    static final String[] THD_KEY = {"sh000001", "sz399001", "sz399006", "sh000300", "em932000"};
    static final double[] THD_VAL = {0.03, 0.04, 0.06, 0.03, 0.05};
    static final double[] MIND_VAL = {0.006, 0.008, 0.012, 0.007, 0.009};

    static double thD(String code) {
        for (int i = 0; i < THD_KEY.length; i++) if (THD_KEY[i].equals(code)) return THD_VAL[i];
        return 0.04;
    }

    static double miD(String code) {
        for (int i = 0; i < THD_KEY.length; i++) if (THD_KEY[i].equals(code)) return MIND_VAL[i];
        return 0.008;
    }
    /** 60 分 / 30 分：与个股同口径 */
    static final double TH_M = 0.03, MINW_M = 0.012;
    /** 周线中枢最小宽度：周线区间天然比日线宽，实测三指数 5.6%~24%，取 2.5% 起步 */
    static final double MINW_W = 0.025;
    /** 1 分钟阈值：2026-12-01 用上证近 240 根实测，0.13% 切 29 个笔点、末段中枢 0.15% 成形，和日线「200 根切 31 点」同量级；最小中枢宽度 0.1% */
    static final double TH_1M = 0.0013, MINW_1M = 0.001;

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            TX2 = Palette.TXT2, GY = Palette.CODE, GY2 = Palette.TXT5,
            UP = Palette.UP, DN = Palette.DOWN, BL = Palette.ACCENT, OR = Palette.WARN,
            GOLD = Palette.DAILY, TEAL = Palette.M30;

    int cur = 0;
    LinearLayout lvlSeg;        // 8.40.0：图上方周期分段控件
    int lvl = 0;                 // 0=日线 1=60分 2=30分 3=周线，点结构表某一行切换
    double[][] kD, k60, k30, kW, k1;   // 8.40.4：k1 = 当日 1 分钟
    String cacheTag = "";               // 8.40.7：这份图是不是缓存顶上的（非空就在图下注明）
    String[] t1;                       // 8.40.5：1 分钟档的横轴时刻
    boolean[] f1;                      // 8.40.6：其中哪些根是补出来的（无成交/接口没给）
    St stD, st60, st30, stW, st1;
    double[][] k;
    String err = "";

    LinearLayout tabs, body, stBox;
    TextView bigPx, bigChg, ohTxt, kLastTxt, rangeTxt, posBox, indBox, noteTxt, maLegend;
    KChartView chart;
    final Handler h = new Handler(Looper.getMainLooper());
    // 8.40.2：顶部以 30 秒实时快照为准（新浪日线盘中不含当日，只读日线会一直显示昨天收盘）
    JSONObject snapObj;
    boolean snapOn = false;     // 快照可用（有现价 + 昨收）
    boolean ghost = false;      // 日线图尾补了一根「今日盘中合成」K

    /** 一个周期的结构结论 */
    static class St {
        String dir = "--";
        double zg, zd;      // 主中枢：只由「已确认笔」定（8.9.54 起周线如此，其余周期仍是含末笔口径）
        double zg2, zd2;    // 延展口径：把最后一笔（当前极值，尚未被反向确认）也算进去
        int npts;
        String since = "";
        boolean narrowed;   // 有重叠但宽度不足
        boolean partial;    // 周线最后一根是残周
        String errMsg = "";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WrSync.applyCache(this);   // 8.11.0：先对齐口径（指数页日线中枢跟着口径走）
        cur = getIntent().getIntExtra("idx", 0);
        // 8.39.10：上界跟着 IDX 长度走。原来写死 >2，点第 4/5 格（沪深300、中证2000）会被钳回上证
        if (cur < 0 || cur >= IDX().length) cur = 0;

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(12), dp(14), dp(12), dp(6));
        TextView back = new TextView(this);
        back.setText("\u2039 返回");
        back.setTextSize(13);
        back.setTextColor(BL);
        back.setPadding(dp(4), dp(4), dp(12), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        head.addView(back);
        TextView ttl = new TextView(this);
        ttl.setText("指数");
        ttl.setTextSize(16);
        ttl.setTextColor(TX);
        ttl.setTypeface(null, Typeface.BOLD);
        ttl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(ttl);
        outer.addView(head);

        // 8.39.9：指数从 3 个扩到 5 个，等分一行会把「中证2000」压成两行字，
        // 改成横向滚动、标签各自撑开自己的字宽——再加指数也不用调这里
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(12), dp(2), dp(12), dp(6));
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabs);
        outer.addView(tabScroll);

        ScrollView sc = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(2), dp(12), dp(20));
        sc.addView(body);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);

        buildTabs();
        buildBody();
        load();
    }

    void buildTabs() {
        tabs.removeAllViews();
        for (int i = 0; i < IDX().length; i++) {
            TextView t = new TextView(this);
            t.setText(IDX()[i][1]);
            t.setTextSize(Ui.TS_BODY);
            t.setGravity(Gravity.CENTER);
            boolean on = i == cur;
            t.setTextColor(on ? Palette.ACCENT : GY);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            g.setColor(on ? Palette.ACCENT_20 : Palette.CLEAR);
            g.setStroke(dp(1), on ? Palette.ACCENT_53 : Palette.WHITE_20);
            t.setBackground(g);
            t.setPadding(dp(10), dp(6), dp(10), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = i < IDX().length - 1 ? dp(6) : 0;
            t.setLayoutParams(lp);
            final int idx = i;
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx == cur) return;
                    cur = idx;
                    buildTabs();
                    load();
                }
            });
            tabs.addView(t);
        }
    }

    void buildBody() {
        body.removeAllViews();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, dp(4), 0, dp(2));

        bigPx = new TextView(this);
        bigPx.setText("--");
        bigPx.setTextSize(30);
        bigPx.setTextColor(TX);
        bigPx.setTypeface(null, Typeface.BOLD);
        top.addView(bigPx);

        bigChg = new TextView(this);
        bigChg.setText("--");
        bigChg.setTextSize(15);
        bigChg.setPadding(dp(10), dp(8), 0, 0);
        top.addView(bigChg);
        body.addView(top);

        ohTxt = new TextView(this);
        ohTxt.setText("");
        ohTxt.setTextSize(Ui.TS_NOTE);
        ohTxt.setTextColor(GY2);
        ohTxt.setPadding(0, dp(2), 0, dp(2));
        body.addView(ohTxt);

        // 8.40.2：图最后一根是哪天，明说一句——盘中日线不含当日，容易被当成「今天的收盘」
        kLastTxt = new TextView(this);
        kLastTxt.setText("");
        kLastTxt.setTextSize(10.5f);
        kLastTxt.setTextColor(GY2);
        kLastTxt.setPadding(0, 0, 0, dp(6));
        body.addView(kLastTxt);

        // 8.40.0：周期切换从「结构表某一行」提到图上方——一眼看得见图在哪个周期，也能直接点
        lvlSeg = new LinearLayout(this);
        lvlSeg.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = dp(2);
        segLp.bottomMargin = dp(4);
        body.addView(lvlSeg, segLp);
        buildLvlSeg();

        chart = new KChartView(this);
        int hgt = dp(250);
        body.addView(chart, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, hgt));

        LinearLayout lg = new LinearLayout(this);
        lg.setOrientation(LinearLayout.HORIZONTAL);
        lg.setPadding(0, dp(4), 0, 0);
        TextView lst = new TextView(this);
        maLegend = lst;
        lst.setText(maLegendTxt("日线", kD == null ? null : kD[3]));
        lst.setTextSize(10);
        lst.setTextColor(GY2);
        lg.addView(lst);
        body.addView(lg);

        rangeTxt = new TextView(this);
        rangeTxt.setTextSize(Ui.TS_BODY);
        rangeTxt.setTextColor(TX2);
        rangeTxt.setPadding(0, dp(10), 0, 0);
        body.addView(rangeTxt);

        // ===== 结构：三个周期 =====
        stBox = new LinearLayout(this);
        stBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sg = new GradientDrawable();
        sg.setCornerRadius(dp(10));
        sg.setColor(CARD);
        stBox.setBackground(sg);
        stBox.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12);
        stBox.setLayoutParams(slp);
        stBox.addView(cardTitle("结构 · 日线 / 60分 / 30分"));
        stBox.addView(waitRow());
        body.addView(stBox);

        posBox = new TextView(this);
        posBox.setTextSize(Ui.TS_NOTE);
        posBox.setTextColor(TX2);
        posBox.setPadding(0, dp(8), 0, 0);
        body.addView(posBox);

        indBox = new TextView(this);
        indBox.setTextSize(11);
        indBox.setTextColor(Palette.TXT4);
        indBox.setLineSpacing(dp(3), 1f);
        indBox.setMinHeight(dp(96));       // 8.40.0：加载态与读到数据后高度一致，切换指数时下方不跳
        indBox.setPadding(dp(10), dp(9), dp(10), dp(9));
        GradientDrawable ig = new GradientDrawable();
        ig.setCornerRadius(dp(10));
        ig.setColor(CARD);
        indBox.setBackground(ig);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(10);
        indBox.setLayoutParams(ilp);
        indBox.setText("");
        body.addView(indBox);

        // 8.40.0：口径说明默认收起（8 行长文，天天看不看），点标题再展开
        final TextView noteTgl = new TextView(this);
        noteTgl.setText("口径说明（笔阈值分档 / 中枢 / 周线严格笔）  ▸");
        noteTgl.setTextSize(10.5f);
        noteTgl.setTextColor(GY2);
        noteTgl.setPadding(0, dp(10), 0, 0);

        noteTxt = new TextView(this);
        noteTxt.setTextSize(10.5f);
        noteTxt.setTextColor(GY2);
        noteTxt.setVisibility(View.GONE);
        noteTxt.setPadding(0, dp(4), 0, 0);
        noteTgl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hide = noteTxt.getVisibility() == View.GONE;
                noteTxt.setVisibility(hide ? View.VISIBLE : View.GONE);
                noteTgl.setText(hide ? "口径说明（笔阈值分档 / 中枢 / 周线严格笔）  ▾"
                        : "口径说明（笔阈值分档 / 中枢 / 周线严格笔）  ▸");
            }
        });
        noteTxt.setText("日线取 200 根（约 10 个月），60 分 200 根覆盖约 2 个月，30 分覆盖约 1 个月。\n"
                + "笔阈值按指数分档：上证 3%、深成 4%、创业板 6%（个股是 6%，上证用 6% 会上不了笔）。\n"
                + "中枢是最近四个笔点的重叠区，只描述当前位置，不含止损与买卖点——指数不交易。\n"
                + "周线用严格笔：先做包含关系合并（向上取高高、向下取低低），再取顶底分型，"
                + "两个分型之间至少隔 4 根合并后的 K 才成一笔——没有阈值这种拍出来的参数。"
                + "实测 232 周：上证 19 笔、深成 19、创业板 20、东方日升 14、广立微 19、中金黄金 22。\n"
                + "周线中枢同样只用已确认笔，最后一笔的单列「末笔延展」，因为那一点还没被反向走势确认。\n"
                + "点结构表任一行，K 线切到那个周期（上方点位始终是日线收盘，别把分钟线的涨跌读成当日涨跌）。\n"
                + "位置不预示后续：用 1430 个交易日实测，创业板指在中枢上方时双创票次日净均值 +0.03%（t 0.36），"
                + "内部 -0.15%、下方 -0.19%，都不显著。这一档只用来认现在站在哪，别拿它当出票开关。");
        body.addView(noteTgl);
        body.addView(noteTxt);
    }

    TextView cardTitle(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(Ui.TS_NOTE);
        v.setTextColor(GOLD);
        v.setTypeface(null, Typeface.BOLD);
        v.setPadding(0, 0, 0, dp(6));
        return v;
    }

    LinearLayout levelHeader() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, 0, 0, dp(2));
        r.addView(cellTxt("周期", GY2, 0.62f));
        r.addView(cellTxt("笔向", GY2, 1.05f));
        r.addView(cellTxt("中枢 ZG / ZD", GY2, 1.55f));
        r.addView(cellTxt("位置", GY2, 1.15f));
        return r;
    }

    LinearLayout levelRow(String lv, int color, String dir, String zs, String pos, int posCol) {
        final int lvIdx = "日线".equals(lv) ? 0 : ("60分".equals(lv) ? 1 : ("30分".equals(lv) ? 2 : 3));
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4));
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setLvl(lvIdx); }
        });
        r.addView(cellTxt(lv, color, 0.62f));
        r.addView(cellTxt(dir, TX2, 1.05f));
        r.addView(cellTxt(zs, TX2, 1.55f));
        r.addView(cellTxt(pos, posCol, 1.15f));
        if (lvIdx == lvl) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(6));
            bg.setColor(Palette.WHITE_8);
            r.setBackground(bg);
        }
        return r;
    }

    LinearLayout waitRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4));
        r.addView(cellTxt("算笔中\u2026", GY2, 1f));
        return r;
    }

    TextView cellTxt(String t, int c, float w) {
        TextView v = new TextView(this);
        v.setText(t == null || t.isEmpty() ? "--" : t);
        v.setTextSize(10);
        v.setTextColor(c);
        v.setSingleLine(false);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w));
        return v;
    }

    String col(int c) { return String.format("#%06X", 0xFFFFFF & c); }

    /**
     * 8.24.3：均线图例只上色、不再把色号当文字印出来（以前显示「MA5 #FFA83C」，看着像乱码）。
     * 8.24.5：名字后面补上当前值——上一版把色号去掉后，图例只剩「MA5  MA20  MA60」，用户看到的是一条没有数字的图例。
     * 只列图上真的画了的线：日线 MA5/MA20/MA60；周线多一条 MA10（季线）。
     */
    CharSequence maLegendTxt(String tag, double[] cl) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        if (tag != null && tag.length() > 0) b.append(tag).append(" · ");
        maSeg(b, "MA5", Palette.KEY, cl, 5);
        b.append("  ");
        maSeg(b, "MA20", Palette.ACCENT, cl, 20);
        b.append("  ");
        maSeg(b, "MA60", Palette.TARGET, cl, 60);
        if (lvl == 3) {
            b.append("  ");
            maSeg(b, "MA10", Palette.M30, cl, 10);
        }
        b.append("   蓝带 = 中枢");
        return b;
    }

    /** 一条均线：名字上色，值跟同色后面；序列不够 N 根就不写值（不拿最后一根冒充均线） */
    void maSeg(android.text.SpannableStringBuilder b, String name, int color, double[] cl, int k) {
        int s0 = b.length();
        b.append(name);
        b.setSpan(new android.text.style.ForegroundColorSpan(color), s0, b.length(), 0);
        if (cl == null || cl.length < k || k <= 0) return;
        double sum = 0;
        for (int i = cl.length - k; i < cl.length; i++) sum += cl[i];
        int s1 = b.length();
        b.append(" ").append(Fmt.fmt(sum / k, 2));
        b.setSpan(new android.text.style.ForegroundColorSpan(Palette.TXT2), s1, b.length(), 0);
    }

    void load() {
        err = "";
        cacheTag = "";
        ghost = false;
        chart.ghostLast = false;
        snapOn = false;
        // 8.40.2：先用缓存里的 30 秒快照把顶部填上（不等日线），日线回来只补图和结构
        snapObj = Data.idxSnap(this, IDX()[cur][0]);
        chart.bindFull(new double[4][0], 0, 0, 0, 0, 0);
        bigPx.setText("--");
        bigChg.setText("加载中\u2026");
        bigChg.setTextColor(GY2);
        ohTxt.setText("");
        if (kLastTxt != null) kLastTxt.setText("");
        // 缓存里已有这一格就先把顶部点亮（秒开），日线回来再补图与结构
        // 11.8.14：这里原来要求 price>0 才画，cache 里只有 last 时整页空着；applySnap 内部已做退让
        if (snapObj != null && (snapObj.optDouble("price", 0) > 0 || snapObj.optDouble("last", 0) > 0)) applySnap();
        rangeTxt.setText("");
        posBox.setText("");
        if (indBox != null) indBox.setText("");
        if (stBox != null) {
            while (stBox.getChildCount() > 1) stBox.removeViewAt(1);
            stBox.addView(waitRow());
        }
        final String sym = IDX()[cur][0];
        final int c0 = cur;
        new Thread(new Runnable() {
            @Override public void run() {
                // 8.40.7：取不到就顶上一次成功的（东财对同一 IP 有频控、中证2000 又只有它一家，
                // 断网/被掐时会连续刷不出来），页面上标「缓存 · 时间」而不是直接报错空屏
                double[][] r = null;
                try { r = Data.ohlcMin(sym, 240, 200); } catch (Throwable ignore) { r = null; }
                boolean fc = false;
                String fcts = "";
                if (r == null || r[3].length < 30) {
                    String[] ts = new String[1];
                    r = Data.kcacheGet(IndexActivity.this, sym, 240, 200, ts);
                    fc = r != null;
                    fcts = ts[0] == null ? "" : ts[0];
                } else {
                    Data.kcachePut(IndexActivity.this, sym, 240, r);
                }
                if (r == null || r[3].length < 30) {
                    h.post(new Runnable() { @Override public void run() { fail("取数失败（也没有缓存可顶）"); } });
                    return;
                }
                final double[][] rf = r;   // 内部类只能用 final 引用
                cacheTag = fc ? ("缓存 " + (fcts.isEmpty() ? "" : "· " + fcts)) : "";
                // 11.2.1：用捕获的 sym 查阈值，不用下标，也不读可能已被切走的 cur
                final St d = calc(rf, thD(sym), 0, miD(sym));
                h.post(new Runnable() {
                    @Override public void run() {
                        if (IndexActivity.this.isFinishing()) return;
                        if (c0 != cur) return;
                        k = rf;
                        paint(rf, d);
                    }
                });
                // 结构：60分 / 30分（顺便把两份 K 留下，切周期时不再取数）
                final double[][] r60 = Data.ohlcMin(sym, 60, 200);
                final double[][] r30 = Data.ohlcMin(sym, 30, 200);
                final St s60 = calc(r60, TH_M, 3, MINW_M);
                final St s30 = calc(r30, TH_M, 3, MINW_M);
                // 周线：阈值按该指数自身周振幅自适应，不能用日线那套固定档
                final double[][] rW = Data.ohlcWeek(sym, 240);
                final St sW = rW == null ? new St() : calcW(rW, Tech.weekThr(rW), 3, MINW_W);
                // 8.40.4：1 分钟档（数据源最小粒度就是 1 分钟，取最近 240 根 = 一个交易日的量）
                // 8.40.5：只取当天（跨日会让时间轴从昨天下午直接接今天上午）
                final Data.MinK mk1 = Data.dayMin(sym, 1, 400);
                final double[][] r1 = mk1 == null ? null : mk1.k;
                final String[] t1v = mk1 == null ? null : mk1.t;
                final boolean[] f1v = mk1 == null ? null : mk1.isFill;
                final St s1 = r1 == null ? new St() : calc(r1, TH_1M, 3, MINW_1M);
                h.post(new Runnable() {
                    @Override public void run() {
                        if (IndexActivity.this.isFinishing()) return;
                        if (c0 != cur) return;
                        kD = rf; k60 = r60; k30 = r30; kW = rW; k1 = r1; t1 = t1v; f1 = f1v;
                        stD = d; st60 = s60; st30 = s30; stW = sW; st1 = s1;
                        rebindChart();
                        fillStruct(d, s60, s30, sW, rf[3][rf[3].length - 1], ma(rf[3], 60));
                        fillInd(rf, d);
                    }
                });
            }
        }).start();
    }

    void fail(String msg) {
        err = msg;
        bigPx.setText("--");
        bigChg.setText(msg);
        bigChg.setTextColor(OR);
    }

    /**
     * 8.40.2：把缓存里那一格指数快照写到顶部三段——
     * 第一行现价 + 涨跌额 + 涨跌幅，第二行今开 / 高 / 低 / 昨收 + 时点。
     * 只读缓存（由 RefreshService / 本页 30 秒循环写），不在这里发请求。
     */
    void applySnap() {
        JSONObject s = snapObj;
        if (s == null) return;
        double px = s.optDouble("price", -1);
        // 11.8.14：只修了首页没修这页——断网/接口没通时这里取不到价就直接 return，大字永远空。
        // 缓存里既然存着 last（最近一次真取到的点位），就退它，并标清是哪一天的点位。
        boolean fromLast = false;
        if (px <= 0) {
            double lp = s.optDouble("last", 0);
            if (lp > 0) { px = lp; fromLast = true; }
        }
        if (px <= 0) return;
        snapOn = true;
        double pv = s.optDouble("prev", 0), op = s.optDouble("open", 0),
                hi = s.optDouble("high", 0), lo = s.optDouble("low", 0);
        bigPx.setText(Fmt.fmt(px, 2));
        if (pv > 0) {
            double d = px - pv, pc = d / pv * 100;
            boolean up = d >= 0;
            bigPx.setTextColor(up ? UP : DN);
            bigChg.setText((d >= 0 ? "+" : "") + Fmt.fmt(d, 2) + "   "
                    + (pc >= 0 ? "+" : "") + Fmt.fmt(pc, 2) + "%");
            bigChg.setTextColor(up ? UP : DN);
            StringBuilder b = new StringBuilder();
            if (op > 0) b.append("今开 ").append(Fmt.fmt(op, 2));
            if (hi > 0) b.append(b.length() > 0 ? " ｜ " : "").append("高 ").append(Fmt.fmt(hi, 2));
            if (lo > 0) b.append(b.length() > 0 ? " ｜ " : "").append("低 ").append(Fmt.fmt(lo, 2));
            b.append(b.length() > 0 ? " ｜ " : "").append("昨收 ").append(Fmt.fmt(pv, 2));
            String tm = s.optString("time", "");
            if (tm.length() >= 12) b.append(" ｜ ").append(tm.substring(8, 10))
                    .append(":").append(tm.substring(10, 12));
            // 8.40.13：这一格若是日线兜底来的（实时快照接口没通），说明清楚，别当成实时价看
            if ("kline".equals(s.optString("src"))) b.append(" ｜ 日线兜底");
            // 8.40.14：本轮没取到、沿用上一次成功点位时也标出来，别让人当实时价
            if (s.optInt("stale", 0) == 1 && tm.length() >= 12)
                b.append(" ｜ 沿用 ").append(tm.substring(8, 10)).append(":").append(tm.substring(10, 12));
            // 11.8.14：退的是 last 而不是本轮快照时，写清点位日期（mmdd），别当成今天的价
            String lt = s.optString("lastT", "");
            if (fromLast) b.append(" ｜ 缓存点位").append(lt.length() >= 8
                    ? " " + lt.substring(4, 6) + "-" + lt.substring(6, 8) : "");
            // 8.40.14：口径行——把「忽有忽无」变成能看懂的三种状态 + 最近失败次数
            String cal = "kline".equals(s.optString("src")) ? "日线"
                    : (fromLast || s.optInt("stale", 0) == 1 ? "缓存" : "实时");
            b.append("\n指数 ").append(cal).append(" ｜ 最近失败 ")
                    .append(Data.idxFail(IndexActivity.this)).append(" 次");
            ohTxt.setText(b.toString());
        } else {
            bigPx.setTextColor(TX);
            bigChg.setText("--");
            bigChg.setTextColor(GY2);
            ohTxt.setText("这一格没拿到昨收，只显示现价");
        }
    }

    /** 8.40.2：页面在前台时 30 秒拉一次指数（复用 Data.tickIdx，写的是同一份缓存，不与首页打架） */
    final Runnable snapLoop = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            new Thread(new Runnable() {
                @Override public void run() {
                    final String code = IDX()[cur][0];
                    try { Data.tickIdx(IndexActivity.this); } catch (Throwable ignore) { }
                    final JSONObject s = Data.idxSnap(IndexActivity.this, code);
                    h.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || !code.equals(IDX()[cur][0])) return;
                            if (s != null) { snapObj = s; applySnap(); }
                            h.postDelayed(snapLoop, 30000);
                        }
                    });
                }
            }).start();
        }
    };

    @Override protected void onResume() {
        super.onResume();
        h.removeCallbacks(snapLoop);
        h.postDelayed(snapLoop, 800);      // 进页面补一次（缓存可能是别处刚写的），之后 30 秒一跳
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(snapLoop);
    }

    void paint(double[][] r, St ds) {
        int n = r[3].length;
        double last = r[3][n - 1];

        // 8.40.2：盘中新浪日线不含当日这一根。快照的昨收 == 图最后一根收盘，说明今天还没进日线，
        // 就用实时开 / 高 / 低 / 现价补一根只作显示的合成 K——切笔结论 d 已按原始数组算完，这根不参与
        ghost = snapObj != null && snapObj.optDouble("price", 0) > 0
                && snapObj.optDouble("open", 0) > 0 && snapObj.optDouble("prev", 0) > 0
                && Math.abs(snapObj.optDouble("prev") - last) <= Math.max(last * 0.0005, 0.01);
        if (ghost) {
            double[][] r2 = new double[4][n + 1];
            for (int i = 0; i < 4; i++) System.arraycopy(r[i], 0, r2[i], 0, n);
            r2[0][n] = snapObj.optDouble("open", last);
            r2[1][n] = Math.max(snapObj.optDouble("high", last), snapObj.optDouble("price", last));
            r2[2][n] = snapObj.optDouble("low", last);
            r2[3][n] = snapObj.optDouble("price", last);
            r = r2;
        }
        // 顶部说「现在多少钱」：优先快照，没快照才退回日线最后一根（并在下面一行说清那是哪根）
        if (snapObj != null && snapObj.optDouble("price", 0) > 0) {
            applySnap();
        } else {
            double prev = r[3][r[3].length - 2];
            double pc = (last / prev - 1) * 100;
            boolean up = pc >= 0;
            bigPx.setText(Fmt.fmt(last, 2));
            bigPx.setTextColor(up ? UP : DN);
            bigChg.setText((up ? "+" : "") + Fmt.fmt(pc, 2) + "%");
            bigChg.setTextColor(up ? UP : DN);
            ohTxt.setText("开 " + Fmt.fmt(r[0][r[3].length - 1], 2) + " ｜ 高 " + Fmt.fmt(r[1][r[3].length - 1], 2)
                    + " ｜ 低 " + Fmt.fmt(r[2][r[3].length - 1], 2) + " ｜ 收 " + Fmt.fmt(last, 2));
        }
        if (kLastTxt != null) {
            // 8.40.7：缓存顶上的就直说，别人会以为是实时数据
            if (!cacheTag.isEmpty())
                kLastTxt.setText(cacheTag + " ｜ 接口没取到，先用上次成功的 K");
            else
                kLastTxt.setText(ghost
                        ? "30 秒实时 ｜ 图尾浅色＝今日盘中合成（未收，不进切笔）"
                        : "30 秒实时 · 现价与开高低昨收每 30 秒刷新");
        }

        kD = r; stD = ds;
        rebindChart();

        StringBuilder b = new StringBuilder();
        int[] per = {5, 20, 60};
        int m = r[3].length;
        double nowPx = r[3][m - 1];          // 有合成 K 时就是现价
        for (int i = 0; i < per.length; i++) {
            int p = per[i];
            if (m <= p) continue;
            double v = (nowPx / r[3][m - 1 - p] - 1) * 100;
            b.append(i == 0 ? "" : "   ")
                    .append(p).append("日 ").append(v >= 0 ? "+" : "").append(Fmt.fmt(v, 2)).append("%");
        }
        rangeTxt.setText(b.toString());
    }

    /** 按当前周期重画图。日线看 70 根、分钟周期看 100 根 */
    void rebindChart() {
        double[][] kk = lvl == 0 ? kD : (lvl == 1 ? k60 : (lvl == 2 ? k30 : (lvl == 4 ? k1 : kW)));
        St st = lvl == 0 ? stD : (lvl == 1 ? st60 : (lvl == 2 ? st30 : (lvl == 4 ? st1 : stW)));
        if (kk == null || kk[3].length < 10) return;
        int show = lvl == 0 ? 70 : (lvl == 3 ? 120 : (lvl == 4 ? 120 : 100));
        double zg = st == null ? 0 : st.zg, zd = st == null ? 0 : st.zd;
        // 8.40.5：1 分钟档画横轴时刻；其它档不画
        chart.times = lvl == 4 ? t1 : null;
        chart.setFilled(lvl == 4 ? f1 : null);
        chart.bindFull(kk, Math.min(show, kk[3].length), zg, zd, 0, 0);
        // 8.40.2：合成的那根只在日线周期出现（60/30/周线数组里没有它）
        chart.ghostLast = ghost && lvl == 0;
        chart.maExtra = lvl == 3 ? 10 : 0;   // 8.24.3：周线补一条 MA10（季线）——详情页有、指数页没有，图例却写了
        if (maLegend != null) {
            String tag = lvl == 0 ? "日线" : (lvl == 1 ? "60 分" : (lvl == 2 ? "30 分" : (lvl == 4 ? "1 分" : "周线")));
            String txt = String.valueOf(maLegendTxt(tag, kk[3]));
            // 8.40.6：有补出来的分钟就明说，别让人把一字线当成真成交
            int fc = 0;
            if (lvl == 4 && f1 != null) for (boolean b : f1) if (b) fc++;
            if (fc > 0) txt += " · 补 " + fc + " 分钟";
            maLegend.setText(txt);
        }
    }

    /** 点结构表某一行切周期；只换图，不换上方点位（分钟周期的「涨跌幅」会被误读成当日涨跌） */
    void setLvl(int l) {
        if (l == lvl) return;
        double[][] t = l == 0 ? kD : (l == 1 ? k60 : (l == 2 ? k30 : (l == 4 ? k1 : kW)));
        if (t == null || t[3].length < 10) {         // 该周期没取到，保持当前
            // 8.40.4：开盘头几分钟 1 分钟只有几根，点了没反应会像卡住——明说一句
            if (l == 4) android.widget.Toast.makeText(this,
                    "1 分钟数据还不够（刚开盘或接口没返回）", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        lvl = l;
        rebindChart();
        buildLvlSeg();
        if (stD != null && st60 != null && st30 != null)
            fillStruct(stD, st60, st30, stW, kD[3][kD[3].length - 1], ma(kD[3], 60));
    }

    /** 8.40.0：日线 / 60分 / 30分 / 周线 四段，等宽高亮，点哪段切哪段（和结构表点击同一个入口） */
    static final String[] LVL_NAME = {"日线", "60 分", "30 分", "周线", "1 分"};

    void buildLvlSeg() {
        if (lvlSeg == null) return;
        lvlSeg.removeAllViews();
        for (int i = 0; i < LVL_NAME.length; i++) {
            TextView t = new TextView(this);
            t.setText(LVL_NAME[i]);
            t.setTextSize(Ui.TS_NOTE);
            t.setGravity(Gravity.CENTER);
            boolean on = i == lvl;
            t.setTextColor(on ? TX : GY2);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(8));
            g.setColor(on ? Palette.ACCENT_20 : Palette.CLEAR);
            g.setStroke(dp(1), on ? Palette.ACCENT_53 : Palette.WHITE_20);
            t.setBackground(g);
            t.setPadding(0, dp(5), 0, dp(5));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            lp.rightMargin = i < LVL_NAME.length - 1 ? dp(6) : 0;
            t.setLayoutParams(lp);
            final int l = i;
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setLvl(l); }
            });
            lvlSeg.addView(t);
        }
    }

    /** 按阈值切笔 + 取最近四个笔点的重叠区。gap=0 用日线口径，>0 用带间隔的分钟口径 */
    static St calc(double[][] k, double th, int gap, double minw) {
        St s = new St();
        if (k == null || k[3].length < 30) { s.errMsg = "笔太少"; return s; }
        double[] h = k[1], l = k[2], c = k[3];
        List<double[]> pts;
        try {
            // 8.11.0：日线跟全局口径走（严格笔 / 6% 阈值都行）；60 分、30 分仍是阈值口径，分钟级没有严格笔实现
            pts = gap > 0 ? Tech.zigzagG(h, l, th, gap)
                    : (Data.BID == 1 ? Data.biPts(h, l) : Tech.zigzag(h, l, th));
        } catch (Throwable e) { s.errMsg = "算笔失败"; return s; }
        s.npts = pts.size();
        if (pts == null || pts.size() < 2) { s.errMsg = "笔太少"; return s; }
        double[] lastPt = pts.get(pts.size() - 1);
        s.dir = lastPt[1] == 1 ? "向下笔" : "向上笔";
        if (pts.size() >= 4) {
            double[] p0 = pts.get(pts.size() - 4), p1 = pts.get(pts.size() - 3),
                     p2 = pts.get(pts.size() - 2), p3 = pts.get(pts.size() - 1);
            double zd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
            double zg = Math.min(Math.max(p0[2], p1[2]), Math.min(Math.max(p1[2], p2[2]), Math.max(p2[2], p3[2])));
            double px = c[c.length - 1];
            if (zg > zd) {
                if ((zg - zd) / (px == 0 ? 1 : px) >= minw) {
                    s.zg = Tech.round2(zg);
                    s.zd = Tech.round2(zd);
                } else s.narrowed = true;
            }
        }
        return s;
    }

    /**
     * 8.9.54：周线专用。主中枢只用「已确认笔」——zigzag 的最后一个点永远是当前极值，
     * 还没被反向走势确认，拿它算中枢会让边界随价格漂。实测同一批数据：
     * 上证 3741→3795、广立微 68.87→81.70、中金黄金 17.56→23.65、东方日升 8.47→14.96，
     * 四个里三个差 20% 以上。所以主口径去掉末笔，同时把含末笔的算出来做「延展」对照。
     */
    static St calcW(double[][] k, double th, int gap, double minw) {
        St s = new St();
        if (k == null || k[3].length < 30) { s.errMsg = "笔太少"; return s; }
        List<double[]> pts;
        try {
            // 8.9.55：周线改严格笔（包含处理 + 分型 + 最小间隔 4 根）
            pts = Tech.biStrict(k[1], k[2], 4);
        } catch (Throwable e) { s.errMsg = "算笔失败"; return s; }
        if (pts == null || pts.size() < 2) { s.errMsg = "笔太少"; return s; }
        s.npts = pts.size();
        s.dir = pts.get(pts.size() - 1)[1] == 1 ? "向下笔" : "向上笔";
        s.partial = Tech.weekPartial(k);
        double px = k[3][k[3].length - 1];
        double[] a = band4(pts, px, minw);
        s.zg2 = a[0]; s.zd2 = a[1];
        List<double[]> q = pts.size() >= 5 ? pts.subList(0, pts.size() - 1) : pts;
        double[] bd = band4(q, px, minw);
        s.zg = bd[0]; s.zd = bd[1];
        if (s.zg <= 0 && bd[2] > 0) s.narrowed = true;
        return s;
    }

    /** 最后 4 个笔点的重叠区；返回 {zg, zd, 是否过窄} */
    static double[] band4(List<double[]> pts, double px, double minw) {
        if (pts == null || pts.size() < 4) return new double[]{0, 0, 0};
        double[] p0 = pts.get(pts.size() - 4), p1 = pts.get(pts.size() - 3),
                 p2 = pts.get(pts.size() - 2), p3 = pts.get(pts.size() - 1);
        double zd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
        double zg = Math.min(Math.max(p0[2], p1[2]), Math.min(Math.max(p1[2], p2[2]), Math.max(p2[2], p3[2])));
        if (zg <= zd) return new double[]{0, 0, 0};
        if ((zg - zd) / (px == 0 ? 1 : px) < minw) return new double[]{0, 0, 1};
        return new double[]{Tech.round2(zg), Tech.round2(zd), 0};
    }

    /** 周线中枢：表格里只放单行主口径，延展与残周的解释走 wkNote()，避免表格被撑高 */
    static String zsTxtW(St s) {
        if (s.errMsg.length() > 0) return s.errMsg;
        if (s.zg <= 0) return s.narrowed ? "太窄" : (s.zg2 > 0 ? "待定" : "无重叠");
        String b = Fmt.fmt(s.zg, 2) + " / " + Fmt.fmt(s.zd, 2);
        if (s.partial) b += " *";
        return b;
    }

    /** 周线口径说明：末笔延展差多少、残周影响什么 */
    static String wkNote(St s) {
        StringBuilder b = new StringBuilder();
        // 已确认笔还不够 4 个点、但把未确认的最后一笔算进去就出现了重叠区——这种"中枢完全取决于最后一笔"最危险
        if (s.zg <= 0) {
            if (s.zg2 > 0 && s.zd2 > 0)
                b.append("\n周线已确认笔还没构成中枢；把尚未确认的最后一笔算进去才出现 ")
                 .append(Fmt.fmt(s.zg2, 2)).append(" / ").append(Fmt.fmt(s.zd2, 2))
                 .append("——这个箱体成不成立，全看最后一笔往哪走。");
            if (s.partial) b.append("\n周线最后一根是本周残周（只含已过的几个交易日）。");
            return b.toString();
        }
        if (s.zg2 > 0 && s.zd2 > 0) {
            double d = Math.max(Math.abs(s.zg2 - s.zg), Math.abs(s.zd2 - s.zd)) / Math.max(s.zg, 1e-6);
            if (d > 0.02) {
                b.append("\n周线中枢取的是已确认笔：").append(Fmt.fmt(s.zg, 2)).append(" / ").append(Fmt.fmt(s.zd, 2))
                 .append("。最后一笔还没被反向走势确认，把它算进去是 ")
                 .append(Fmt.fmt(s.zg2, 2)).append(" / ").append(Fmt.fmt(s.zd2, 2))
                 .append("（差 ").append(String.format("%.0f%%", d * 100))
                 .append("）——价格再走几周中枢边界就会动，别把它当固定箱体。");
            }
        }
        if (s.partial)
            b.append("\n周线最后一根是本周残周（只含已过的几个交易日），高低点不是整周的。");
        return b.toString();
    }

    void fillStruct(St d, St s60, St s30, St sW, double px, double ma60) {
        if (stBox == null) return;
        while (stBox.getChildCount() > 1) stBox.removeViewAt(1);
        stBox.addView(levelHeader());
        stBox.addView(levelRow("日线", GOLD, d.dir, zsTxt(d), posTxt(d, px), posCol(d, px)));
        stBox.addView(levelRow("60分", BL, s60.dir, zsTxt(s60), posTxt(s60, px), posCol(s60, px)));
        stBox.addView(levelRow("30分", TEAL, s30.dir, zsTxt(s30), posTxt(s30, px), posCol(s30, px)));
        stBox.addView(levelRow("周线", Palette.TARGET, sW.errMsg.length() > 0 ? "无" : sW.dir,
                zsTxtW(sW), posTxt(sW, px), posCol(sW, px)));

        StringBuilder b = new StringBuilder();
        if (d.zg > 0) {
            String p = px > d.zg ? "现价在中枢上方（强势段）" : px < d.zd ? "现价在中枢下方（弱势段）" : "现价在中枢内部（震荡段）";
            b.append(p).append(" · 中枢宽 ").append(String.format("%.1f%%", (d.zg - d.zd) / px * 100))
             .append(" · 日线共 ").append(d.npts).append(" 个笔点");
            // 中枢只反映最近几笔，别把「站上小中枢」读成趋势反转
            if (ma60 > 0 && px > d.zg && px < ma60)
                b.append("\n站上中枢但仍在 MA60（").append(Fmt.fmt(ma60, 2)).append("）下方：这是反弹段，不是趋势反转。");
            else if (ma60 > 0 && px < d.zd && px > ma60)
                b.append("\n跌破中枢但仍在 MA60 上方：大周期没坏，只是这一段在回。");
        } else if (d.narrowed) {
            b.append("最近四笔有重叠但宽度不足 ")
                    .append(String.format("%.1f%%", miD(IDX()[cur][0]) * 100))
                    .append("%（按震荡处理，不画带）");
        } else {
            b.append("中枢未成形（笔延伸）—— 只有两个笔点，重叠区还没出来");
        }
        b.append("\n三周期 ");
        int up = 0, dn = 0;
        String[] ds = {d.dir, s60.dir, s30.dir, sW.dir};
        for (String x : ds) { if ("向上笔".equals(x)) up++; else if ("向下笔".equals(x)) dn++; }
        if (up == 4) b.append("四个周期全向上（结构一致）");
        else if (dn == 4) b.append("四个周期全向下（结构一致）");
        else if (up >= 3) b.append("多数向上（" + up + "/4）");
        else if (dn >= 3) b.append("多数向下（" + dn + "/4）");
        else b.append("方向不一致（" + up + " 上 / " + dn + " 下）");
        // 日线说站上、周线还在下面——这是最容易读错的一处，单独点明
        if (d.zg > 0 && sW.zg > 0 && px > d.zg && px < sW.zd) {
            b.append("\n日线站上小中枢、周线仍在大中枢下方（周线 ")
             .append(Fmt.fmt(sW.zg, 2)).append(" / ").append(Fmt.fmt(sW.zd, 2))
             .append("）：日线这一段是反弹，不是周线转强。");
        }
        boolean same = d.zg > 0 && s60.zg > 0 && s30.zg > 0
                && Math.abs(d.zg - s60.zg) < d.zg * 0.001 && Math.abs(d.zg - s30.zg) < d.zg * 0.001
                && Math.abs(d.zd - s60.zd) < d.zd * 0.001 && Math.abs(d.zd - s30.zd) < d.zd * 0.001;
        if (same) b.append("\n三个周期落在同一个中枢 "
                + Fmt.fmt(d.zg, 2) + " / " + Fmt.fmt(d.zd, 2)
                + "：这次不是算错，最近几个极值在三个周期上重合（60 分只覆盖约 2 个月，够不到更早的中枢）。");
        else if (s60.zg > 0 && d.zg > 0 && s60.zg != d.zg)
            b.append("\n日线与 60 分中枢不同：日线 ")
              .append(Fmt.fmt(d.zg, 2)).append(" / ").append(Fmt.fmt(d.zd, 2))
              .append("，60 分 ").append(Fmt.fmt(s60.zg, 2)).append(" / ").append(Fmt.fmt(s60.zd, 2));
        b.append(wkNote(sW));
        posBox.setText(b.toString());
    }

    String zsTxt(St s) {
        if (s.errMsg.length() > 0) return s.errMsg;
        if (s.zg > 0) return Fmt.fmt(s.zg, 2) + " / " + Fmt.fmt(s.zd, 2);
        if (s.narrowed) return "太窄";
        return "未成形";
    }

    String posTxt(St s, double px) {
        if (s.errMsg.length() > 0 || s.zg <= 0) return "--";
        if (px > s.zg) return "上方";
        if (px < s.zd) return "下方";
        return "内部";
    }

    int posCol(St s, double px) {
        if (s.errMsg.length() > 0 || s.zg <= 0) return GY2;
        if (px > s.zg) return UP;
        if (px < s.zd) return DN;
        return OR;
    }


    /** 指标：MACD 柱 / 面积背驰 / MA / 周线 / 量能。volume 与日期单独取一次（ohlcMin 只回 OHLC） */
    void fillInd(final double[][] r, final St d) {
        indBox.setText("指标加载中\u2026");
        final String sym = IDX()[cur][0];
        final int c0 = cur;
        new Thread(new Runnable() {
            @Override public void run() {
                final String txt = indTxt(sym, r, d);
                h.post(new Runnable() {
                    @Override public void run() {
                        if (IndexActivity.this.isFinishing()) return;
                        if (c0 != cur) return;
                        indBox.setText(txt);
                    }
                });
            }
        }).start();
    }

    String indTxt(String sym, double[][] r, St d) {
        double[] c = r[3];
        int n = c.length;
        // MACD(12,26,9)
        double[] e12 = Tech.ema(c, 12), e26 = Tech.ema(c, 26);
        double[] dif = new double[n], dea, hist = new double[n];
        for (int i = 0; i < n; i++) dif[i] = e12[i] - e26[i];
        dea = Tech.emaArr(dif, 9);
        for (int i = 0; i < n; i++) hist[i] = (dif[i] - dea[i]) * 2;
        StringBuilder b = new StringBuilder();
        b.append("MACD 柱 ").append(Fmt.fmt(hist[n - 1], 2))
         .append("（前 ").append(Fmt.fmt(hist[n - 2], 2)).append("）")
         .append("   DIF ").append(Fmt.fmt(dif[n - 1], 2))
         .append("   DEA ").append(Fmt.fmt(dea[n - 1], 2));

        // 背驰：与个股同口径（最近两个有效同向笔段比 MACD 面积）
        // 11.2.1：阈值跟 sym 走。原来读当前 cur，后台跑完时用户已切指数就会拿新指数的阈值算旧指数
        String dv = divOf(Data.BID == 1 ? Data.biPts(r[1], r[2]) : Tech.zigzag(r[1], r[2], thD(sym)), hist);
        b.append("\n背驰 ").append(dv);

        // MA
        b.append("\nMA5 ").append(Fmt.fmt(ma(c, 5), 2))
         .append(" / MA10 ").append(Fmt.fmt(ma(c, 10), 2))
         .append(" / MA20 ").append(Fmt.fmt(ma(c, 20), 2))
         .append(" / MA60 ").append(Fmt.fmt(ma(c, 60), 2))
         .append("   现价 ").append(Fmt.fmt(c[n - 1], 2))
         .append(c[n - 1] > ma(c, 20) ? "（MA20 上方）" : "（MA20 下方）");

        // 8.9.54 周线指标：MA 与面积背驰。用户原话"周线做不了假"，最不该假的恰恰是长均线和周线 MACD
        try {
            double[][] wk = Data.ohlcWeek(sym, 140);
            if (wk != null && wk[3].length >= 60) {
                double[] wc = wk[3];
                double[] w12 = Tech.ema(wc, 12), w26 = Tech.ema(wc, 26);
                double[] wdif = new double[wc.length], whist = new double[wc.length];
                for (int i = 0; i < wc.length; i++) wdif[i] = w12[i] - w26[i];
                double[] wdea = Tech.emaArr(wdif, 9);
                for (int i = 0; i < wc.length; i++) whist[i] = (wdif[i] - wdea[i]) * 2;
                b.append("\n周线 MA5 ").append(Fmt.fmt(ma(wc, 5), 2))
                 .append(" / MA10 ").append(Fmt.fmt(ma(wc, 10), 2))
                 .append(" / MA20 ").append(Fmt.fmt(ma(wc, 20), 2))
                 .append(" / MA60 ").append(Fmt.fmt(ma(wc, 60), 2))
                 .append("   （").append(wc.length).append(" 周）");
                b.append("\n周线背驰 ")
                 .append(divOf(Tech.zigzagG(wk[1], wk[2], Tech.weekThr(wk), 3), whist));
                if (Tech.weekPartial(wk)) b.append("   本周未收，末根只含几天");
            }
        } catch (Throwable e) { }

        // 周线 + 量能：要日期与成交量，单独取（8.39.9：走 Data.bars，中证2000 自动切东财）
        try {
            org.json.JSONArray a = Data.bars(sym, 240, 200);
            if (a == null) a = new org.json.JSONArray();
            int m = a.length();
            // 按自然周聚合（必须用日历周，不能按字符串截取月份）
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd");
            java.util.Calendar cal = java.util.Calendar.getInstance();
            java.util.LinkedHashMap<Integer, Double> wk = new java.util.LinkedHashMap<Integer, Double>();
            double[] vol = new double[m];
            for (int i = 0; i < m; i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                String ds = o.optString("day");
                vol[i] = o.optDouble("volume", 0);
                if (ds.length() < 8) continue;
                try {
                    cal.setTime(sdf.parse(ds));
                    int yw = cal.get(java.util.Calendar.YEAR) * 100
                            + cal.get(java.util.Calendar.WEEK_OF_YEAR);
                    wk.put(yw, i < c.length ? c[i] : 0);
                } catch (Throwable ignore) { }
            }
            // 周线多空：周收盘 MA20 vs 前一周 MA20
            if (wk.size() >= 21) {
                double[] wc = new double[wk.size()];
                int wi = 0;
                for (Double x : wk.values()) wc[wi++] = x;
                int L = wc.length;
                double m20 = 0, p20 = 0;
                for (int i = L - 20; i < L; i++) m20 += wc[i];
                m20 /= 20;
                for (int i = L - 21; i < L - 1; i++) p20 += wc[i];
                p20 /= 20;
                boolean upTrend = m20 > p20;
                String wt = c[n - 1] > m20 && upTrend ? "周线多头"
                        : (c[n - 1] < m20 && !upTrend ? "周线空头" : "周线震荡");
                b.append("\n").append(wt).append("（MA20周 ").append(Fmt.fmt(m20, 2)).append("）");
            }
            // 量比：今日量 ÷ 前 5 日均量
            if (m >= 7) {
                double a5 = 0;
                for (int i = m - 6; i < m - 1; i++) a5 += vol[i];
                a5 /= 5;
                if (a5 > 0 && vol[m - 1] > 0) {
                    double vr = vol[m - 1] / a5;
                    b.append("   量能 ").append(Fmt.fmt(vr, 2)).append(" 倍")
                     .append(vr >= 1.3 ? "（放量）" : vr < 0.8 ? "（缩量）" : "（平量）");
                }
            }
        } catch (Throwable ignore) {
            b.append("\n周线 / 量能取数失败（只影响这两项）");
        }
        return b.toString();
    }

    static double ma(double[] c, int k) {
        int n = c.length;
        if (n < k) return c[n - 1];
        double s = 0;
        for (int i = n - k; i < n; i++) s += c[i];
        return s / k;
    }

    /** 与 Data.divCalc 同口径，这里不依赖 Row，只回一句结论 */
    static String divOf(List<double[]> pts, double[] hist) {
        int n = pts.size();
        if (n < 5) return "无（笔不足）";
        int k2 = -1;
        for (int k = n - 2; k >= 1; k--) {
            if (pts.get(k + 1)[0] - pts.get(k)[0] >= 3) { k2 = k; break; }
        }
        int k1 = -1;
        for (int k = k2 - 2; k >= 1; k -= 2) {
            if (pts.get(k + 1)[0] - pts.get(k)[0] >= 3) { k1 = k; break; }
        }
        if (k1 < 0 || k2 < 0) return "无（无有效同向笔）";
        boolean down = pts.get(k2)[1] == 1;
        double a1 = 0, a2 = 0;
        for (int i = (int) pts.get(k1)[0]; i <= (int) pts.get(k1 + 1)[0] && i < hist.length; i++)
            a1 += down ? -Math.min(hist[i], 0) : Math.max(hist[i], 0);
        for (int i = (int) pts.get(k2)[0]; i <= (int) pts.get(k2 + 1)[0] && i < hist.length; i++)
            a2 += down ? -Math.min(hist[i], 0) : Math.max(hist[i], 0);
        if (a1 <= 0) return "无（前段无同向柱）";
        if (a2 <= 0) return "后段无同向柱（MACD 已翻" + (down ? "多" : "空") + "）";
        double r2 = a2 / a1;
        boolean newEx = down
                ? pts.get(k2 + 1)[2] < pts.get(k1 + 1)[2]
                : pts.get(k2 + 1)[2] > pts.get(k1 + 1)[2];
        int cut = (int) ((1 - r2) * 100);
        if (r2 < 0.75 && newEx) return (down ? "底背驰 " : "顶背驰 ") + cut + "%";
        if (r2 < 0.9 && newEx) return (down ? "底背驰(弱) " : "顶背驰(弱) ") + cut + "%";
        if (r2 < 0.9) return "柱缩 " + cut + "%（价未创新极值）";
        return "无（后段更强）";
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
