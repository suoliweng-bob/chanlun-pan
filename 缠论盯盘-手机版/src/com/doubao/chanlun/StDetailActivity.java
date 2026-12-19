package com.doubao.chanlun;

import android.app.Activity;

import java.util.List;
import android.view.View;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.EditText;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

public class StDetailActivity extends Activity {

    // ===== 实时价（8.9.4）：详情页显示盘中实时价，30 秒跟一次。
    // 8.39.1：快照价不等于昨收——以前把快照直接标成「昨收 X」，实时涨跌也算在快照上，
    //   两个数都对不上行情软件。改为由快照价与当日涨跌幅反推昨收，实时涨跌按反推的昨收算。 =====
    TextView pxBig, pxLive;
    double pxBase, pxChg, pxPrev;
    String pxCode;
    android.os.Handler pxH;
    TextView kHub;   // 10.7.29：K 线图例下面那行「日线中枢 x ~ y」，单独一行 12sp 主题蓝加粗
    // 11.8.2：持仓条的三段要能被实时价刷新，到期天数要跟主窗口同源（原来硬编码 T+4）
    TextView holdGainTv, holdStopTv, holdDueTv;
    double holdCostV, holdStopV;
    int holdDayV, holdWinV = 2;

    void refreshLive() {
        final String c = pxCode;
        final double base = pxBase, prev = pxPrev;
        if (c == null || c.isEmpty() || base <= 0) return;
        // 休市不打接口：非交易时段只显示快照，省掉每 30 秒一次的空请求
        if (!Data.isTradingSession()) {
            if (pxLive != null) pxLive.setText(prev > 0
                    ? "昨收 " + Fmt.fmt(prev, 2) + "　快照 " + Fmt.fmt(base, 2) + "（非交易时段）"
                    : "快照 " + Fmt.fmt(base, 2) + "（非交易时段）");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                double now = 0;
                try {
                    double[] q = PickTrack.quote(c);
                    if (q != null && q.length > 2) now = q[2];
                } catch (Throwable ignore) { }
                final double n = now;
                try {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (pxBig == null || pxLive == null) return;
                            if (n > 0) {
                                double ref = prev > 0 ? prev : base;
                                double live = (n / ref - 1) * 100;
                                pxShow(pxBig, n, live);
                                holdRefresh(n);   // 11.8.2：持仓浮盈/距止损跟着实时价走
                                String hm = Fmt.now();
                                pxLive.setText((prev > 0 ? "昨收 " + Fmt.fmt(prev, 2) + " " + pct(live)
                                        : "快照 " + Fmt.fmt(base, 2) + " " + pct(live))
                                        + "  ·  " + (hm.length() >= 16 ? hm.substring(11, 16) : "") + " 实时");
                                pxLive.setTextColor(Palette.TXT5);
                            } else {
                                pxLive.setText("快照 " + Fmt.fmt(base, 2) + " " + pct(pxChg) + "（未取到实时价）");
                            }
                        }
                    });
                } catch (Throwable ignore) { }
            }
        }).start();
    }

    // 11.18.4：表落地即重画（详情页的逐票资金节奏 stockflow 也会被这一轮换掉）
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
        else if (seenStamp != WrSync.STAMP) { seenStamp = WrSync.STAMP; recreate(); return; }
        if (pxH == null) pxH = new android.os.Handler(android.os.Looper.getMainLooper());
        pxH.removeCallbacksAndMessages(null);
        pxH.postDelayed(new Runnable() {
            @Override public void run() {
                refreshLive();
                if (pxH != null) pxH.postDelayed(this, 30000);
            }
        }, 300);
    }

    @Override protected void onPause() {
        super.onPause();
        if (landHk != null) WrSync.unwatchLand(landHk);
        if (pxH != null) pxH.removeCallbacksAndMessages(null);
    }

    /** 判决唯一出口（8.9.0）：0 不做 / 1 观察 / 2 可做。
     *  页头动作词、结论块、一句话读法必须都走这里，任何地方都不许再各判一次。 */
    static int verdict(boolean stale, boolean envBad, int net) {
        // 8.44.0：envBad（环境分很弱）不再一票否决。环境差是「这只票排到后面」，
        // 不是「这只票不存在」；真正决定不做的只剩老化与扣完成本为负这两条数值事实。
        if (stale) return 0;
        if (net >= Data.actOn()) return 2;
        if (net >= 0) return 1;
        return 0;
    }

    /**
     * 11.5.11（D-08）：三态 -> 动作词，全工程唯一实现。
     * 之前「可做/观察/不做」在详情页、ScanLog、Grade 各有一份，语义一旦漂移就会出现
     * 「名单说可做、详情说观察」这种自相矛盾。现在文案只在这里，t7 有断言盯着。
     */
    static String actWord(int vd) {
        if (vd == 2) return Data.PROV == 1 ? "预备" : "可做";
        return vd == 1 ? "观察" : "不做";
    }

    LinearLayout root;
    final java.util.HashMap<String, TextView> secTitle = new java.util.HashMap<String, TextView>();
    /** 10.7.36：首屏三行定调（一句话 / 关键位 / 分档读法）。先建后填——结构档与判决要到后段才算出来 */
    TextView ddL1, ddL2, ddL3;
    ScrollView scv;   // 10.7.36：定调卡里的锚点跳转要用
    /** 9.1.3：K 线组末尾的锚点——「缠论结构位」整张卡在页面构建完后搬到这里（紧跟 K 线图） */
    View kEndMark;
    LinearLayout sink;   // 8.9.34：折叠区写入目标，null=直接写页面
    String code;
    String biPtsStr = "";   // 9.9.0：本票笔顶点（日线）
    String buyStr = "";

    TextView topTitle;

    @Override
    protected void onCreate(Bundle b) {
        Crash.note("个股详情");
        super.onCreate(b);
        WrSync.applyCache(this);   // 8.11.0：先对齐口径（从通知/小组件直达本页时静态口径可能是旧的）
        code = getIntent().getStringExtra("code");
        // 8.11.0：缓存口径和当前不一致 → 后台按当前口径重算一遍，页面先用带警示的旧数据顶上
        if (Store.cacheStale(this) && !Store.cache(this).isEmpty()) {
            RefreshService.startOnce(this, true);
        }
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(8), dp(14), dp(18));
        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        scv = sc;   // 10.7.36：锚点跳转用

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Palette.BG);
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(android.view.Gravity.CENTER_VERTICAL);
        h.setBackgroundColor(Palette.CELL);
        h.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = Ui.tap(Ui.t(this, Ui.TS_TITLE2, Palette.ACCENT));
        back.setText("‹ 返回");
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { finish(); }
        });
        h.addView(back);
        topTitle = new TextView(this);
        topTitle.setText("个股详情");
        topTitle.setTextSize(Ui.TS_H1);
        topTitle.setTextColor(Palette.TXT0);
        topTitle.setTypeface(null, Typeface.BOLD);
        topTitle.setMaxLines(1);
        topTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        topTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        h.addView(topTitle);
        // 8.17.0：口径徽标。从通知/桌面小件直达本页时看不出这是哪套算的；点一下换另一套看同一只票。
        final TextView biMark = new TextView(this);
        biMark.setText(Data.BID == 1 ? "笔" : "6%");
        biMark.setTextSize(Ui.TS_MICRO);
        biMark.setTextColor(Palette.BG);
        biMark.setBackgroundColor(Data.BID == 1 ? Palette.KEY : Palette.ACCENT);
        biMark.setPadding(dp(6), dp(2), dp(6), dp(2));
        biMark.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                final android.app.Activity me = StDetailActivity.this;
                new android.app.AlertDialog.Builder(me)
                    .setTitle("换一套口径看这只票")
                    .setMessage("当前：" + Data.biTag() + "\n换过去以后，这只票会按另一套的笔和判定重算一遍，两边结论本来就允许不同。")
                    .setPositiveButton("换过去", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface di, int w) {
                            int d = Data.switchBiTarget(me);
                            me.startActivity(Router.detail(me, d, code));
                            me.finish();
                        }
                    })
                    .setNegativeButton("算了", null).show();
            }
        });
        LinearLayout.LayoutParams bmlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bmlp.rightMargin = dp(8);
        biMark.setLayoutParams(bmlp);
        h.addView(biMark);
        final TextView rf = new TextView(this);
        rf.setText("↻ 刷新");
        rf.setTextSize(Ui.TS_BODY);
        rf.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点/状态不用跌色
        rf.setPadding(dp(6), dp(8), dp(12), dp(8));
        rf.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { refreshOne(rf); }
        });
        h.addView(rf);

        if (Store.find(this, code) == null) {
            final TextView addSelf = new TextView(this);
            addSelf.setText("＋自选");
            addSelf.setTextSize(Ui.TS_BODY);
            addSelf.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点/状态不用跌色
            addSelf.setPadding(dp(4), dp(8), dp(8), dp(8));
            addSelf.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    Store.upsert(StDetailActivity.this, code, "observe", false);
                    // 11.5.6：加完就在后台把这只票的昨量取回来，回池即有倍率（单只、约 0.3 秒）
                    new Thread(new Runnable() { @Override public void run() {
                        try { DataPrev.ensureP5(code); } catch (Throwable ignore) { }
                    } }).start();
                    addSelf.setVisibility(android.view.View.GONE);
                    android.widget.Toast.makeText(StDetailActivity.this, "已加入自选（观察）", android.widget.Toast.LENGTH_SHORT).show();
                }
            });
            h.addView(addSelf);
        }

        TextView cmp = Ui.t(this, Ui.TS_BODY, Palette.CODE);
        cmp.setText("横向对比 ›");
        cmp.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                startActivity(Router.list(StDetailActivity.this));
            }
        });
        h.addView(cmp);
        outer.addView(h);
        // 8.17.0：另一套口径对这只票的结论。两套各自独立判断，允许不一致，这里只做并排事实展示。
        TextView side = new TextView(this);
        side.setTextSize(Ui.TS_MICRO);
        side.setPadding(dp(14), dp(6), dp(14), dp(6));
        JSONObject op = Data.otherPick(code);
        if (op == null) {
            side.setText(Data.sideReady()
                    ? "另一套（" + Data.biTagOf(1 - Data.BID) + "）：当天候选池里没有它（格子表每只票都有格子，缺的是入池）"
                    : "另一套（" + Data.biTagOf(1 - Data.BID) + "）：名单还没同步，等一下再看");
            side.setTextColor(Palette.TXT4);
        } else {
            int ot = op.optInt("t1", 2), ob = op.optInt("b", 0);
            double on = op.optDouble("net", 0);
            boolean okd = op.optInt("ok", 0) == 1;
            side.setText("另一套（" + Data.biTagOf(1 - Data.BID) + "）：" + (okd ? "可做" : "只看不做")
                    + " · 结构" + "ABC".charAt(Math.max(0, Math.min(2, ot))) + " · 加分" + ob
                    + " · 净期望 " + Num.pct(on));
            side.setTextColor(okd ? Palette.KEY : Palette.TXT4);
        }
        side.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                final android.app.Activity me = StDetailActivity.this;
                new android.app.AlertDialog.Builder(me)
                    .setTitle("换一套口径看这只票")
                    .setMessage("当前：" + Data.biTag()
                            + "\n换过去以后，笔、结构档、判定全部按另一套重算，这一行的结论也会跟着变。")
                    .setPositiveButton("换过去", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface di, int w) {
                            int d = Data.switchBiTarget(me);
                            me.startActivity(Router.detail(me, d, code));
                            me.finish();
                        }
                    })
                    .setNegativeButton("算了", null).show();
            }
        });
        outer.addView(side);
        // 11.3.0：所属板块提到页面顶部。原来「行业 x（+0.86%）地域 y」埋在中段「环境 · 板块/资金/避雷」
        // 卡里，要往下翻三屏；判断"这只票在赌什么"应该是第一层信息。中段那张卡保留（还带地域/题材/主力），
        // 这里只做摘要，且名字与涨跌都只从缓存取——不为了顶栏再发一次网络请求。
        try {
            JSONObject hr = cacheRow(code);
            String hind = hr == null ? "" : hr.optString("ind", "");
            String hbn = "";
            try {
                synchronized (Data.PKP) {
                    for (int i = 0; i < Data.PKP.size(); i++) {
                        JSONObject p = Data.PKP.get(i);
                        if (code.equals(p.optString("code", ""))) { hbn = p.optString("bname", ""); break; }
                    }
                }
            } catch (Throwable ignore2) { }
            double hbchg = hr == null ? Double.NaN : hr.optDouble("bchg", Double.NaN);
            // 11.4.0：名字统一取 board.json 的细分行业；表里没有才回退缓存 ind / 名单 bname
            TextView hchip = Ui.bkChip(this, code, hind.isEmpty() ? hbn : hind, hbchg);
            if (hchip != null) {
                LinearLayout bkRow = new LinearLayout(this);
                bkRow.setOrientation(LinearLayout.HORIZONTAL);
                bkRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
                bkRow.setPadding(dp(14), dp(2), dp(14), dp(5));
                TextView lb = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
                lb.setText("板块 ");
                bkRow.addView(lb);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = dp(6);
                hchip.setLayoutParams(clp);
                bkRow.addView(hchip);
                // 强弱只在真有板块涨跌时写：缺 bchg 时宁可只留名字，不补 0 造一个「跟随板块」
                double hpx = hr == null ? 0 : hr.optDouble("price", 0);
                if (!Double.isNaN(hbchg) && hpx > 0 && hr != null) {
                    double hchg = hr.optDouble("chgp", 0);
                    String hpos = hchg - hbchg > 1 ? "强于板块" : (hchg - hbchg < -1 ? "弱于板块" : "跟随板块");
                    TextView sv = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
                    sv.setText(Num.pct(hbchg) + " · " + hpos);
                    bkRow.addView(sv);
                }
                outer.addView(bkRow);
            }
        } catch (Throwable ignore) { }
        outer.addView(WinBar.build(this));   // 9.0.0：样本窗口，与口径同级
        outer.addView(poolStateBar());
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);
        build();
    }

    /** 池状态条：明确告诉用户这只票在不在股票池、要加怎么加（首页/观察区点进来时最容易被误会） */
    TextView poolStateBar() {
        TextView t = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
        t.setPadding(dp(10), dp(4), dp(10), dp(6));
        String[] pf = Store.find(this, code);
        if (pf == null) {
            t.setText("股票池：不在池 · 本页只看，不会自动入池（要加请点上方「＋自选」）");
            t.setBackgroundColor(Palette.NOTE_OFF);
        } else {
            t.setText("股票池：已在池 · " + stName(pf[1]) + " · 入池来源见「说明」页池变动记录");
            t.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点/状态不用跌色
            t.setBackgroundColor(Palette.NOTE_ON);
        }
        return t;
    }

    static String stName(String st) {
        if ("hold".equals(st)) return "持有";
        if ("reduce".equals(st)) return "减仓";
        if ("cleared".equals(st)) return "已清";
        if ("main".equals(st)) return "主线";
        if ("watch".equals(st)) return "观察";
        if ("board".equals(st)) return "打板";
        if ("observe".equals(st)) return "观察";
        return st == null || st.isEmpty() ? "在池" : st;
    }

    int computeTry = 0;
    String[] kt1;    // 8.40.5：个股详情页 1 分档的横轴时刻（与 kh[4] 对齐）
    boolean[] kf1;   // 8.40.6：其中哪些根是补出来的

    /** 缓存里没有这只票时现场算一只，最多 3 次 */
    /** 9.10.2：诊断「数据不全」处点按——复用现算链路，只算这一只 */
    void retryOne() {
        if (code == null || code.isEmpty()) return;
        computeTry = 0;
        build();
        autoCompute();
    }

    void autoCompute() {
        if (computeTry >= 3) {
            head(code, Palette.STOP, 16, true);
            body("算这只票失败 3 次（多为网络或接口限流）。\n请回设置页点一次「深刷」再进来，或过 1 分钟重试。");
            return;
        }
        computeTry++;
        body("正在算这只票的结构（入口不在缓存里，现算约 3 秒）…第 " + computeTry + " 次");
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    Data.charWarm(code);   // 股性要 600 根日线，先预热（1 个请求）
                } catch (Throwable ignore) { }
                try {
                    Data.quickOne(StDetailActivity.this, code);   // 先轻量取（1~2 秒，请求少，不容易被限流）
                } catch (Exception e0) {
                    try {
                        // 不再自动入池：refresh 内部会临时把这只票纳入本次计算（不落库）
                        Data.refresh(StDetailActivity.this, true, code);   // 轻量失败再退回全量深算
                    } catch (Exception e) {
                        err = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage());
                    }
                }
                final String fe = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (fe != null) {
                            body("算结构失败：" + fe
                                    + "\n点右上「↻ 刷新」可再试；连续失败多为接口限流（等 1 分钟）或该票停牌。");
                        } else {
                            build();
                            WidgetProvider.updateAll(StDetailActivity.this);
                        }
                    }
                });
            }
        }).start();
    }

    /** 只重算这一只：行情+日线+30/60分+资金+板块，其它票不动 */
    void refreshOne(final TextView btn) {
        if (btn.getText().toString().contains("刷新中")) return;
        btn.setText("↻ 刷新中…");
        btn.setTextColor(Palette.CODE);
        btn.setEnabled(false);
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    Data.refresh(StDetailActivity.this, true, code);
                    WidgetProvider.updateAll(StDetailActivity.this);
                } catch (Exception e) {
                    err = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage());
                }
                final String fe = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        btn.setText("↻ 刷新");
                        btn.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点/状态不用跌色
                        btn.setEnabled(true);
                        if (fe != null) {
                            android.widget.Toast.makeText(StDetailActivity.this, "单票刷新失败：" + fe,
                                    android.widget.Toast.LENGTH_SHORT).show();
                        } else {
                            build();
                            String info = "";
                            try {
                                JSONObject j = new JSONObject(Store.cache(StDetailActivity.this));
                                String u = j.optString("updated", "");
                                JSONArray ra = j.optJSONArray("rows");
                                for (int i = 0; ra != null && i < ra.length(); i++) {
                                    JSONObject oo = ra.getJSONObject(i);
                                    if (!code.equals(oo.optString("code"))) continue;
                                    info += (u.length() >= 19 ? u.substring(11, 19) : u)
                                            + " ｜ " + Nz.d(oo, "price", 2)
                                            + " ｜ ZG " + Nz.d(oo, "zg", 2)
                                            + " / ZD " + Nz.d(oo, "zd", 2);
                                    break;
                                }
                            } catch (Exception ignore) { }
                            String suffix = Data.isTradingSession() ? ""
                                    : "（休市：价格不变正常，结构已按最新K线重算）";
                            android.widget.Toast.makeText(StDetailActivity.this,
                                    "已刷新 " + info + suffix, android.widget.Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    void build() {
        root.removeAllViews();
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            String temp = j.optString("temp", "中性");
            String upd = j.optString("updated", "");
            JSONArray ra = j.optJSONArray("rows");
            if (ra == null) {
                root.addView(States.blank(this, "还没有数据", "回设置页点「立即刷新」"));
                return;
            }
            for (int k = 0; k < ra.length(); k++) {
                JSONObject o = ra.getJSONObject(k);
                if (!code.equals(o.optString("code"))) continue;
                if (o.has("err")) {
                    if (computeTry < 2) { autoCompute(); return; }
                    head(code, Palette.TXT0, 18, true);
                    root.addView(States.fail(this, o.optString("err"), "点右上「↻ 刷新」"));
                    return;
                }
                render(o, temp, upd);
                return;
            }
            head(code, Palette.TXT0, 18, true);
            autoCompute();   // 不在缓存里（刚从扫描/观察区点进来）：直接现算这一只
            return;
        } catch (Exception e) {
            body("读取失败：" + e.getMessage());
        }
    }

    void render(JSONObject o, String temp, String upd) {
        Lhb.load(this);   // 11.11.0：龙虎榜包内表（只读，取不到就整张卡不出现）
        // X1 四维倾向：板块热度 / 资金净额 / 承接档 / 妖股分层，只读包内表，取不到留空不造数
        try { Strong.load(this); } catch (Throwable ignore) { }
        try { BoardHot.load(this); } catch (Throwable ignore) { }
        try { StockFlow.load(this); } catch (Throwable ignore) { }
        biPtsStr = o.optString("bps", "");
        buyStr = o.optString("buy", "");
        // 8.40.2：六块各包一张卡、标题可单独折叠——每块开始前记一次 root 子视图数，末尾统一按区间包装
        int[] cuts = new int[10];
        int nc = 0;
        String st = o.optString("status");
        // 8.11.0：这份结构是另一套口径算的 → 明说，别让人当成当前口径的读数
        if (Store.cacheStale(this) && !Store.cache(this).isEmpty()) {
            line("⚠ 这份还是「" + Data.biTagOf(Store.cacheBi(this)) + "」算的，正在按「"
                    + Data.biTagFull() + "」重算 · 点右上「↻ 刷新」可立刻重算这一只", Palette.WARN, 10.5f);
        }
        double price = o.optDouble("price"), chg = o.optDouble("chgp");
        double zg = o.optDouble("zg"), zd = o.optDouble("zd"), ma20 = o.optDouble("ma20"), tg = o.optDouble("target");
        // 8.19.4：已确认中枢（不含当前这一笔）。为 0 表示未成形，回落到延展口径
        double zgc = o.optDouble("zgC", 0), zdc = o.optDouble("zdC", 0);
        double ma5 = o.optDouble("ma5");
        JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
        double sup0 = su != null && su.length() > 0 ? su.optDouble(0) : 0;
        double res0 = re != null && re.length() > 0 ? re.optDouble(0) : 0;
        double res1 = re != null && re.length() > 1 ? re.optDouble(1) : 0;
        String buy = o.optString("buy"), wt = o.optString("wt"), reso = o.optString("reso");
        String sell = o.optString("sell");

        String dnm = o.optString("name");
        boolean dhas = o.optBoolean("hasname", !dnm.equals(code));
        head((dhas ? dnm + "  " : "") + code, Palette.TXT1, 19, true);
        if (topTitle != null) topTitle.setText(dhas ? dnm : code);
        // 8.39.1：胶囊行改成自适应换行——买点文案一长，窄屏原来会横向溢出被裁掉
        Flow chipsRow = new Flow(this);
        chipsRow.setPadding(0, dp(4), 0, dp(1));
        chipsRow.addView(tag(statusCn(st), statusColor(st)));
        // 9.3.5：买点就一种色（金＝动手），二买/三买/背驰靠文字区分，不靠颜色跳
        int bcol = Palette.KEY;
        chipsRow.addView(tag("● 买点 " + buy, bcol));
        if (!"无".equals(sell)) chipsRow.addView(tag("卖点 " + sell, Palette.STOP));
        String b30t = o.optString("buy30");
        chipsRow.addView(tag("30m " + (b30t.isEmpty() ? "--" : b30t), Palette.ACCENT));
        root.addView(chipsRow);
        topVerdict();   // 10.7.36：三行定调（内容稍后回填）

        // 现价
        TextView px = new TextView(this);
        px.setTextSize(Ui.TS_HUGE);
        pxShow(px, price, chg);
        px.setTypeface(null, Typeface.BOLD);
        px.setPadding(0, dp(2), 0, 0);
        root.addView(px);
        // 8.9.4：大字永远是「现在多少钱」，下面一行给昨收基准；盘中每 30 秒跟一次
        pxBig = px; pxBase = price; pxChg = chg; // 涨跌幅字段缺失时不要拿现价当昨收，宁可只说「快照」
        pxPrev = o.has("chgp") ? Tech.prevClose(price, chg) : 0; pxCode = code;
        pxLive = new TextView(this);
        pxLive.setText(pxPrev > 0 ? "昨收 " + Fmt.fmt(pxPrev, 2) + "（非交易时段）"
                : "快照 " + Fmt.fmt(price, 2) + "（非交易时段）");
        pxLive.setTextSize(Ui.TS_MICRO);
        pxLive.setTextColor(Palette.TXT5);
        pxLive.setPadding(0, dp(1), 0, 0);
        root.addView(pxLive);
        // 持仓条插在这里（见下 9.10.8 块）
        // 9.10.8：持仓条移到首屏（原来在「为什么」卡后面，第五屏才看得到，等于没做）。
        // 位置紧跟现价下面：持仓的人第一眼要看的就是成本、浮盈、离止损还有几个点。
        // 9.10.9：改 Flow 自动折行——六段拼一行约 600dp，窄屏右侧「还有几天到期」会被裁掉。
        String hsNow = Store.holdSince(this, code);
        if (!hsNow.isEmpty()) {
            int hdn0 = Math.max(0, Store.daysSince(this, hsNow));
            double cost0 = Store.holdCost(this, code);
            int pos0 = Store.holdPos(this, code);
            double stop0 = o.optDouble("stop", 0);
            java.util.List<String> segs = new java.util.ArrayList<String>();
            java.util.List<Integer> cols = new java.util.ArrayList<Integer>();
            segs.add("持仓 T+" + hdn0);
            cols.add(Palette.TXT0);
            if (pos0 > 0 && pos0 < 100) {
                segs.add(pos0 == 25 ? "底仓 25%" : pos0 == 50 ? "半仓 50%" : "重仓 75%");
                cols.add(Palette.TXT2);
            }
            if (cost0 > 0) {
                segs.add("成本 " + Fmt.fmt(cost0, 2));
                cols.add(Palette.TXT2);
            }
            if (cost0 > 0 && price > 0) {
                double g0 = (price / cost0 - 1) * 100;
                segs.add("浮" + Num.pct(g0));
                cols.add(Num.c(g0));
            }
            if (stop0 > 0 && price > 0) {
                double dd0 = (price - stop0) / price * 100;
                segs.add(dd0 >= 0
                        ? ("距止损 " + Fmt.fmt(dd0, 1) + "%（" + Fmt.fmt(stop0, 2) + "）")
                        : ("已破止损 " + Fmt.fmt(-dd0, 1) + "%（" + Fmt.fmt(stop0, 2) + "）"));
                cols.add(dd0 >= 0 ? Palette.TXT5 : Palette.STOP);
            }
            segs.add(hdn0 >= 4 ? "已到 T+4" : "还有 " + (4 - hdn0) + " 天到期");
            cols.add(hdn0 >= 4 ? Palette.WARN : Palette.TXT5);
            holdCostV = cost0;
            holdStopV = stop0;
            holdDayV = hdn0;

            Flow hl = new Flow(this);
            hl.setPadding(dp(9), dp(5), dp(9), dp(5));
            hl.setBackground(Ui.bg(Palette.BAR, Palette.BAR_LINE, Ui.R_BTN, this));
            LinearLayout.LayoutParams hllp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hllp.topMargin = dp(6);
            hl.setLayoutParams(hllp);
            for (int i = 0; i < segs.size(); i++) {
                TextView t = Ui.t(this, Ui.TS_BODY, cols.get(i).intValue());
                t.setText(i == 0 ? segs.get(i) : "· " + segs.get(i));
                if (i == 0) t.setTypeface(null, Typeface.BOLD);
                String sg0 = segs.get(i);
                if (sg0.startsWith("浮")) holdGainTv = t;
                else if (sg0.startsWith("距止损") || sg0.startsWith("已破止损")) holdStopTv = t;
                if (i == segs.size() - 1) holdDueTv = t;
                // 必须显式给 LinearLayout.LayoutParams：Flow.addView 走 ViewGroup 默认参数，
                // onMeasure 里强转 LinearLayout.LayoutParams 会 ClassCastException（点进详情页直接崩）
                t.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                hl.addView(t);
            }
            root.addView(hl);
        }

        if (upd != null && upd.length() >= 16) {
            line("更新 " + upd.substring(5, 16) + "  ·  ↻ 只重算这一只", Palette.CODE, 10.5f);
        }
        showNote();
        showScanSave(o);
        // 8.39.3：缺数据显示 --，不再用 0.00 冒充（高低/换手/成交任一缺失都能一眼看出）
        line("高 " + Nz.d(o, "high", 2) + " 低 " + Nz.d(o, "low", 2)
                + " 换手 " + Nz.d(o, "turn", 2) + "% 成交 " + Nz.d(o, "amt", 2) + "亿",
                Palette.CODE, 10.5f);

        // 8.9.37：日 / 60分 / 30分 三个周期原地切换——中枢带跟着周期走，止损位始终用日线执行线
        final KChart kchart = new KChart(this);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150));
        klp.topMargin = dp(6);
        kchart.setLayoutParams(klp);
        root.addView(kchart);
        final LinearLayout kbar = new LinearLayout(this);
        kbar.setOrientation(LinearLayout.HORIZONTAL);
        kbar.setPadding(0, dp(4), 0, 0);
        // 8.40.5：档位从 5 个变 6 个（加「1 分」），窄屏会顶出右边缘——套一层横向滚动，文字不用缩
        android.widget.HorizontalScrollView kbarS = new android.widget.HorizontalScrollView(this);
        kbarS.setHorizontalScrollBarEnabled(false);
        kbarS.addView(kbar, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        root.addView(kbarS);
        final TextView kcD60 = kchip("日 60", true);
        final TextView kcD120 = kchip("日 120", false);
        final TextView kcM60 = kchip("60 分", false);
        final TextView kcM30 = kchip("30 分", false);
        final TextView kcW = kchip("周线", false);
        final TextView kcM1 = kchip("1 分", false);   // 8.40.5：当日 1 分钟（数据源最小粒度）
        kbar.addView(kcD60);
        kbar.addView(kcD120);
        kbar.addView(kcM60);
        kbar.addView(kcM30);
        kbar.addView(kcM1);
        kbar.addView(kcW);
        final TextView kleg = new TextView(this);
        kleg.setTextSize(Ui.TS_MICRO);
        kleg.setTextColor(Palette.TXT5);
        kleg.setPadding(0, dp(3), 0, 0);
        kleg.setText("正在取日线…");
        root.addView(kleg);
        // 10.7.29：中枢从图例行里搬出来单独一行。原先放在「日线 120 根 · MA5 …」这条 10.5sp 注脚里，
        // 即便加粗放大 25% 也还是一句话的尾巴，扫一眼抓不到；现在单独一行 12sp、主题蓝、加粗。
        kHub = new TextView(this);
        kHub.setTextSize(Ui.TS_BODY);
        kHub.setTypeface(null, android.graphics.Typeface.BOLD);
        kHub.setTextColor(Palette.ACCENT);
        kHub.setPadding(0, dp(4), 0, 0);
        kHub.setText("");
        root.addView(kHub);
        final TextView kohlc = new TextView(this);
        kohlc.setTextSize(Ui.TS_MICRO);
        kohlc.setTextColor(Palette.CODE);
        kohlc.setPadding(0, dp(1), 0, 0);
        root.addView(kohlc);
        // 9.1.3：K 线组到此为止；放一个零高锚点，「缠论结构位」卡构建完再搬到它后面
        kEndMark = new View(this);
        kEndMark.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0));
        root.addView(kEndMark);

        final String kcode = code;
        final double kzg = zg, kzd = zd, kstop0 = o.optDouble("stop", 0);
        final double kzgc = zgc > 0 && zdc > 0 ? zgc : zg, kzdc = zgc > 0 && zdc > 0 ? zdc : zd;
        final double kzg60 = o.optDouble("zg60", 0), kzd60 = o.optDouble("zd60", 0);
        final double kzg30 = o.optDouble("zg30", 0), kzd30 = o.optDouble("zd30", 0);
        final double[][][] kh = new double[5][][];   // 8.40.5：0 日线 / 1 60分 / 2 30分 / 3 周线 / 4 1分
        // 8.9.52：周线中枢自己算（服务端没有周线级）
        // 8.9.54：{主 zg, 主 zd, 延展 zg, 延展 zd}——主口径只用已确认笔，延展口径把当前未确认的最后一笔也算进去
        final double[] wkz = new double[]{0, 0, 0, 0};
        final boolean[] wkPartial = new boolean[]{false};
        View.OnClickListener kcl = new View.OnClickListener() {
            @Override public void onClick(View v) {
                final int lvl = (v == kcM60) ? 1 : (v == kcM30 ? 2 : (v == kcM1 ? 4 : (v == kcW ? 3 : 0)));
                boolean big = (v == kcD120);
                final int showNn = lvl == 0 ? (big ? 120 : 60) : (lvl == 3 ? 120 : (lvl == 4 ? 120 : 80));
                setChip(kcD60, lvl == 0 && !big);
                setChip(kcD120, lvl == 0 && big);
                setChip(kcM60, lvl == 1);
                setChip(kcM30, lvl == 2);
                setChip(kcM1, lvl == 4);
                setChip(kcW, lvl == 3);
                if (kh[lvl] != null) {
                    applyK(kchart, kleg, kohlc, kh[lvl], showNn, lvl, kzgc, kzdc, kzg60, kzd60, kzg30, kzd30,
                            wkz[0], wkz[1], kstop0, wkz[2], wkz[3], wkPartial[0], kzg, kzd);
                    return;
                }
                kleg.setText("正在取 " + (lvl == 1 ? "60 分" : (lvl == 2 ? "30 分" : (lvl == 4 ? "1 分" : "周线"))) + " 数据…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        // 8.40.5：1 分档只取当天（时间轴才读得懂），OHLC 与时刻一起回来
                        final Data.MinK mk1 = lvl == 4 ? Data.dayMin(kcode, 1, 400) : null;
                        final String[] tm1 = mk1 == null ? null : mk1.t;
                        final boolean[] fm1 = mk1 == null ? null : mk1.isFill;
                        final double[][] got = lvl == 4 ? (mk1 == null ? null : mk1.k)
                                : (lvl == 3 ? Data.ohlcWeek(kcode, 200)
                                           : Data.ohlcMin(kcode, lvl == 1 ? 60 : 30, 160));
                        final String lvn = lvl == 1 ? "60 分" : (lvl == 2 ? "30 分" : (lvl == 4 ? "1 分" : "周线"));
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (got == null) {
                                    kleg.setText(lvn + "数据取不到，先看日线");
                                    setChip(kcW, false);
                                    setChip(kcD60, true);
                                    return;
                                }
                                kh[lvl] = got;
                                if (lvl == 4) { kt1 = tm1; kf1 = fm1; }
                                if (lvl == 3) {
                                    double[] z = weekZS(got);
                                    wkz[0] = z[0];
                                    wkz[1] = z[1];
                                    wkz[2] = z[2];
                                    wkz[3] = z[3];
                                    wkPartial[0] = Tech.weekPartial(got);
                                }
                                applyK(kchart, kleg, kohlc, got, showNn, lvl, kzgc, kzdc, kzg60, kzd60, kzg30, kzd30,
                                        wkz[0], wkz[1], kstop0, wkz[2], wkz[3], wkPartial[0], kzg, kzd);
                            }
                        });
                    }
                }).start();
            }
        };
        kcD60.setOnClickListener(kcl);
        kcD120.setOnClickListener(kcl);
        kcM60.setOnClickListener(kcl);
        kcM30.setOnClickListener(kcl);
        kcM1.setOnClickListener(kcl);
        kcW.setOnClickListener(kcl);
        new Thread(new Runnable() {
            @Override public void run() {
                // 8.40.7：取不到就顶上一次成功的（与指数页同一套兜底），并在图例里说明
                double[][] k0 = Data.ohlc(kcode, 260);   // 多取 140 根只为把 MA120 算出来
                boolean fcache = false;
                String fts = "";
                if (k0 == null || k0[3].length < 30) {
                    String[] ts = new String[1];
                    k0 = Data.kcacheGet(StDetailActivity.this, kcode, 240, 260, ts);
                    fcache = k0 != null;
                    fts = ts[0] == null ? "" : ts[0];
                } else {
                    Data.kcachePut(StDetailActivity.this, kcode, 240, k0);
                }
                final double[][] kk = k0;
                final boolean fCache = fcache;
                final String fts1 = fts;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (kk == null) { kleg.setText("日线数据取不到（也没有缓存可顶）"); return; }
                        if (fCache) kleg.setText("日线 " + kk[3].length + " 根 · 缓存 " + fts1 + "（接口没取到）");
                        kh[0] = kk;
                        applyK(kchart, kleg, kohlc, kk, 60, 0, kzgc, kzdc, kzg60, kzd60, kzg30, kzd30,
                                wkz[0], wkz[1], kstop0, wkz[2], wkz[3], wkPartial[0], kzg, kzd);
                    }
                });
            }
        }).start();

        // ===== T+1 档位 + 次日纪律 =====
        String actv = Data.actOf(o);
        String holdv = Data.holdTxt(o.optString("hold", ""));
        int bnv = o.optInt("bonus");
        double fd = o.optDouble("faildist");
        double fpx = o.optDouble("fp", 0); String fsrc = o.optString("fc", "");
        // 9.3.5：档位是「读数」不是「好坏」，按规范归三级灰；只有 C 档（最差）标橙
        int t1c = actv.equals("C") ? Palette.WARN : Palette.TXT3;
        int w1 = o.optInt("t1w"), w2 = o.optInt("t2w"), w3 = o.optInt("t3w"), w4 = o.optInt("t4w");
        int wsel = "T+2".equals(holdv) ? w2 : ("T+3".equals(holdv) ? w3 : ("T+4".equals(holdv) ? w4 : w1));
        String ptv = Data.plainTag(actv, o.optString("sell", "无"));
        // ===== 一句话读法：结构 / 加分 / 结论（与电脑版浮层同一套话术）=====
        String t1v = o.optString("t1", "C");
        double f5v = o.optDouble("f5", 0), vrv = o.optDouble("vr", 0);
        double cgv = o.optDouble("chgp", 0), bcv = o.optDouble("bchg", 0), nasv = Data.nasChg;
        // 结构档文案按实际成因分支：B 有两种成因（向上笔但没站上 MA5 / 向下笔刚站上 MA5），
        // 原来只写前一种，用户看到「电脑说向下笔、手机说向上笔」以为两端算法不一致。
        boolean upBi = "向上笔".equals(o.optString("d", ""));
        double ma5v = o.optDouble("ma5", 0), pv5 = o.optDouble("price", 0);
        boolean above5 = ma5v > 0 && pv5 > ma5v;
        String structWhy;
        // 只说形态，不说好坏：三档历史 T+4 净期望 −0.01/−0.01/+0.03%，前后半段还翻符号，A 不比 C 好
        double thr0 = Data.failThr(fsrc);
        if ("A".equals(t1v)) structWhy = "向上笔、站上 MA5、离失效过线";
        else if ("B".equals(t1v)) {
            structWhy = (upBi ? (above5 ? "向上笔且站上 MA5、离失效过线" : "向上笔但没站上 MA5")
                    : (above5 ? "向下笔但刚站上 MA5" : "向下笔且破了 MA5"));
            if (fd > 0 && fd < thr0) structWhy = structWhy + "、贴着失效位";
        } else {
            if (fd > 0 && fd < thr0) structWhy = (upBi ? "向上笔" : "向下笔") + "、贴着失效位（不到 " + Fmt.fmt(thr0, 0) + "%）";
            else structWhy = (upBi ? "向上笔、站上 MA5，但离失效未过线" : "向下笔、已破 MA5");
        }
        StringBuilder rdx = new StringBuilder("【一句话读法】\n结构 ").append(t1v).append("（")
                .append(upBi ? "日线向上笔" : "日线向下笔").append("）：").append(structWhy)
                // 8.39.2：失效位只给距离，价格统一在结构位卡给，别再出现第二个 10.20
                .append("（距失效 ").append(Num.pct(fd, 1))
                .append(fsrc.isEmpty() ? "" : "，按" + fsrc + "算").append("）\n");
        // 8.41.0：加分轴换血。旧五项（5日主力 / 纳指 / 量比>2.5 / 涨幅>6% / 板块翻红）经 520 万笔样本复核，
        // 高分组超额反而为负（4 分档 −0.081pp），纳指项超额 0.000（纯择时），资金项与笔向项留一法为负贡献，
        // 全部撤掉。新轴只留「赔率空间」与「缩量回踩」两个维度、累进式记分，命中数与计分同域 0~4。
        int spN = (fd >= 7 ? 1 : 0) + (fd >= 15 ? 1 : 0) + (fd >= 25 ? 1 : 0);
        boolean shrink = vrv > 0 && vrv < 1.0 && above5;
        int hitN = spN + (shrink ? 1 : 0);
        rdx.append("命中 ").append(hitN).append("/4 项 → 计 ").append(bnv).append("/4：\n");
        rdx.append("· 空间 距失效 ").append(Num.pct(fd, 1)).append("（过 ")
                .append(spN).append("/3 档：≥7% · ≥15% · ≥25%）\n");
        rdx.append("· 缩量回踩 量比 ").append(vrv > 0 ? Fmt.fmt(vrv, 1) : "缺")
                .append(above5 ? "、收盘站上 MA5" : "、收盘未站 MA5")
                .append(shrink ? " → 中\n" : " → 未中\n");
        rdx.append("→ ").append(ptv.isEmpty() ? actv : ptv);
        // 8.19.4：失效位取 fp（笔低点），不再是中枢下沿 zd；zd 只当中枢用
        double zdv0 = o.optDouble("fp", 0) > 0 ? o.optDouble("fp", 0) : o.optDouble("zd", 0);
        double stv = o.optDouble("stop", 0), amv = o.optDouble("atrm", 0);
        // 8.39.2：同一页只留一处给点位——止损/失效的价格全在「缠论结构位」卡，这里只说规则
        if (stv > 0) {
            rdx.append("；止损按「结构位卡」执行")
                    .append(amv > 0 ? "（" + Fmt.fmt(amv, 1) + "×ATR）" : "")
                    .append("，跌破即走");
            if (zdv0 > 0) rdx.append("；结构失效位只判走坏，不当止损");
        } else if (zdv0 > 0) {
            rdx.append("；结构失效位见结构位卡（破了才算走坏，不是机械止损）");
        }
        // ===== 个股期望胜率（主链路：格档 + 五项修正；股性 7.28.16 起权重归零，只展示不参与）=====
        final String[] BN = {"T+1", "T+2", "T+3", "T+4"};
        int[] wv = {w1, w2, w3, w4};
        int[] exv = new int[]{Data.expOf(t1v, bnv, "T+1"), Data.expOf(t1v, bnv, "T+2"),
                Data.expOf(t1v, bnv, "T+3"), Data.expOf(t1v, bnv, "T+4")};
        // 位置 + 市场两项修正：逐期合并后按「合计」封顶 ±0.30pp
        int[] mne = MktEnv.mktNetAdj();
        int[] ap = Data.ampPos(o.optString("code"));
        int pa = ap == null ? 0 : ap[3];
        int[] pmAdj = new int[4];
        for (int k = 0; k < 4; k++) {
            pmAdj[k] = Data.adjCap(pa + (mne == null ? 0 : mne[k]));
            exv[k] += pmAdj[k];
        }
        // 主档按「净期望最高」挑；拉长持有期必须多赚 0.05pp 以上，否则多担风险不划算
        int bi = 2;
        int bestNet = Integer.MIN_VALUE;
        for (int k = 2; k <= 4; k++) {
            int nv = exv[k - 1] - Data.COST;
            int nb = exv[bi - 1] - Data.COST;
            if (nv >= nb + 5) bi = k;
            if (nv > bestNet) bestNet = nv;
        }
        // v9.0.0：可做判定只有一个权威——服务端 pick.json 的 picks 行（结构档×加分档格子表 + 近一年）。
        // 名单里有这只票就照名单的窗口与净期望；本机 exv 只留作缺失时的兜底，避免"名单说可做、详情说观察"。
        JSONObject pk = Data.pickOf(o.optString("code"));
        int srvOk = -1, srvNet = Integer.MIN_VALUE;
        int srvHold = -1;
        if (pk != null && pk.has("hold")) {
            srvHold = Math.max(1, Math.min(4, pk.optInt("hold", 0)));
            bi = srvHold;   // 名单给的窗口就是主行窗口，净期望值沿用服务端那个数
            srvOk = pk.optInt("ok", -1);
            srvNet = (int) Math.round(pk.optDouble("net") * 100);
        }
        int gross = exv[bi - 1], net = gross - Data.COST;
        if (srvNet != Integer.MIN_VALUE) { net = srvNet; gross = net + Data.COST; }
        // 9.1.0：主行净期望换成**本股自己**的实测值（9.1.4 起不设样本量门槛，有样本就用）。
        // 原来这里读名单的 net，而名单的 net 是「结构档×加分档」的格子值，同格八只票共用一个数，
        // 首页与详情全一样，看着像没刷新。动作词（vd）仍由服务端名单决定，两个出口不互相改。
        int[] ownv = StockNet.holds(o.optString("code"), Data.WIN);
        // 9.1.8/9.1.9：名单没给窗口时，短窗固定 T+1，130/250 按边际挑，全样本固定 T+4
        if (ownv != null && srvNet == Integer.MIN_VALUE) bi = StockNet.holdOf(Data.WIN, ownv);
        boolean ownNet = false;
        int cellNet = net;
        int ownMilli = 0;          // 9.2.2：本股值存 0.001%（毫分），净期望固定三位小数显示；上面 net 仍按 0.01% 参与判定比较
        if (ownv != null) {
            ownMilli = ownv[bi - 1];
            net = (int) Math.round(ownMilli / 10.0);
            gross = net + Data.COST;
            ownNet = true;
        }
        // 11.8.2：持仓条的到期天数在这里按主窗口回填——原来硬编码 T+4，与正文「持到 T+bi」分家
        holdWinV = bi;
        holdDue(bi);
        // 8.9.0：持有期只有一个口径——主窗口 bi，服务端 hold 不再单独显示
        rdx.append("（主窗口 ").append(BN[bi - 1]).append("，历史 ")
                .append(Fmt.fmt(Data.wrPct(wv[bi - 1]), 1)).append("%）");
        // 9.2.4：rdtxt 延后到所有明细追加完再生成（原来此处就定型，后面追加的说明会丢）
        // 8.9.19：股性只做风险刻画——同一格档下，β/回撤/放量真实性决定「亏起来有多快」，不参与排序
        String pft = Data.profTxt(o.optString("code"));
        final String pftv = pft;
        // 8.9.20：止损距离与该股常态波动对照——回答「这止损设得对不对」，不改止损位
        String snt = Data.stopNote(o.optString("code"), stv > 0 && price > 0 ? (stv / price - 1) * 100 : 0);
        final String sntv = snt;
        // 8.19.4：这一行是不是「当前口径」算的。行里有 bi 戳且与当前不符，就不许再显示数字，
        // 只能提示重扫——以前这份是 6% 的，页面按「笔」展示，中枢/结构/胜率全错。
        boolean calBad = o.has("bi") && o.optInt("bi", Data.BID) != Data.BID;
        double[] pr = calBad ? null : Data.predWin(o, bi);
        boolean wrMiss = pr == null;
        double p = calBad ? 0 : (pr == null ? Data.wrPct(wv[bi - 1]) : pr[0]);
        // 唯一出口：主行只给一个净期望 + 一个动作词，别处不再出现第二个绝对收益数
        // 8.46.9 补充：后面那三口径卡（净中值/踩雷率/四天上限）是**格子历史分布**，不是这只票的收益预期，
        // 所以放在判定卡外面、也不改这里的主行数字。判断「这笔能赚多少」仍然只有主行这一个数。
        int ma = mne == null ? 0 : mne[bi - 1];
        // 近一年体检门（v7.28.32）：同一个窗口在最近一年还是负的，就别做——窗口会老化，
        // 全样本净期望是 5 年摊平的结果，不能当成"现在还有效"。只降不升，绝不因此放宽 ACT_ON。
        int t1i = Data.t1idx(t1v);
        int rg0 = calBad ? Integer.MIN_VALUE : Data.recentExp(t1i, bnv, bi - 1);
        int rnet = rg0 == Integer.MIN_VALUE ? Integer.MIN_VALUE : rg0 - Data.COST;
        boolean stale = rnet != Integer.MIN_VALUE && rnet <= 0;
        // 市场环境门（v7.28.33）：同样的加分档，在沪深300 跌/平/涨 三档里期望完全不同——只降不升
        boolean envBad = EnvScore.total() <= -4;
        // 8.9.0：唯一判决出口。页头动作词、结论块、一句话读法全部只引用 vd，禁止第二处独立判断
        int vd = srvOk >= 0 ? (srvOk == 1 ? 2 : 1) : verdict(stale, envBad, net);
        // 8.20.2：稳健期望（按样本量向 0 收缩）不够正时，可做降为观察——正期望可能只是小样本噪声
        int rbstNet = Data.expShrunk(bnv, bi) - Data.COST;
        // 8.21.0：中位是事件级真值时直接查表；-1.00%/笔 以下才降观察（中位为负＝均值靠尾部撑）
        int medEst = Data.expMed(bnv, bi);
        boolean medTrue = Data.medIsTrue(bnv, bi);
        int cv10 = Data.cvMed(bnv, bi);
        if (medEst != Integer.MIN_VALUE && medEst - Data.COST <= -100 && vd == 2) vd = 1;
        // 8.21.1：样本薄（SE 超过成本量级）的格只展示，不参与可做
        boolean thin = Data.thinCell(bnv);
        if (thin && vd == 2) vd = 1;
        // 8.45.0：稳健期望不为正不再把「可做」降成「观察」，改成扣 1 分进评分构成。
        // 它衡量的是「均值会不会只是小样本噪声」，属于分数高低的证据，不是能不能出现的开关；
        // 真正还留着降级的两条（中位极负、样本太薄）说的是「这格子根本谈不上有证据」，性质不同。
        int rbScore = rbstNet <= 0 ? -1 : 0;
        // 12 / 14（P2 收尾）：两条语义补在判定卡里，不动判定本身——
        // ① 结构没给买点时，「可做」说的是「这只票值得做」，不等于「现在有买点」；
        //    不自动降级，是因为服务端名单才是可做的权威，详情页单方面降级会出现「名单说可做、详情说观察」。
        // ② 盘中结构序列按上一收盘算、价格是实时快照，两个时点混在一屏必须写出来。
        String buyv = buy == null ? "" : buy.trim();
        boolean noBuy = buyv.isEmpty() || buyv.startsWith("无");
        // 8.20.0（P0-1）：盘中结构未确认，只给「预备」不给「可做」——别拿半成品 K 下结论
        String act = actWord(vd);      // 11.5.11（D-08）：动作词唯一出口，别处不许再拼「可做/观察/不做」
        // 9.3.5：判决只占动作色。以前「可做=绿、不做=红」，与红涨绿跌正好反着读
        int actc = vd == 2 ? (Data.PROV == 1 ? Palette.WARN : Palette.KEY)
                : (vd == 1 ? Palette.WARN : Palette.TXT4);
        boolean noCatch = o.optInt("nocatch", 0) == 1;
        if (noCatch && vd >= 1) { act = "买不进"; actc = Palette.STOP; }
        // 8.46.9：三口径数据先备好（本格优先，薄格退全样本）
        java.util.List<String[]> mxRows = null;
        int[] mx = calBad ? null : Data.maxCell(Data.t1idx(t1v), bnv);
        boolean mxOwn = !calBad && Data.maxCellOwn(Data.t1idx(t1v), bnv);
        if (mx != null && mx[5] > 0) {
            mxRows = new java.util.ArrayList<String[]>();
            // 8.46.14：薄格把样本数写在短语里——C|2 那格 231 笔撑出 +14.78%，不标就是误导
            String _fv = Data.maxFew(Data.t1idx(t1v), bnv) ? "·仅" + mx[5] + "笔" : "";
            mxRows.add(new String[]{"净中值", sgv(mx[0]), mx[0] >= 0 ? "1" : "0", "典型一笔" + _fv});
            mxRows.add(new String[]{"四天不赚率", Fmt.fmt(mx[1] / 100.0, 1) + "%", mx[1] <= 5000 ? "2" : "0", "挑最高那天也不赚"});
            mxRows.add(new String[]{"四天上限", sgv(mx[2]), "2", "四天最高的中位"});
        }
        // 8.9.34：判定卡——全页唯一的色底块，结论、净期望、算式只在这里出现一次
        LinearLayout vcard = new LinearLayout(this);
        vcard.setOrientation(LinearLayout.VERTICAL);
        vcard.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable vg = new GradientDrawable();
        vg.setColor((actc & 0x00FFFFFF) | 0x1C000000);
        vg.setCornerRadius(dp(10));
        vg.setStroke(dp(1), (actc & 0x00FFFFFF) | 0x5A000000);
        vcard.setBackground(vg);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = dp(8);
        vcard.setLayoutParams(vlp);
        LinearLayout vr1 = new LinearLayout(this);
        vr1.setOrientation(LinearLayout.HORIZONTAL);
        vr1.setGravity(Gravity.CENTER_VERTICAL);
        TextView vact = Ui.t(this, Ui.TS_H1, actc);
        vact.setText(act);
        vact.setTypeface(null, Typeface.BOLD);
        TextView vnet = new TextView(this);
        // 9.2.2：净期望固定两位（Fmt 已修复，最少两位、精度给到毫分）
        final boolean thinN = ownNet && StockNet.thin(o.optString("code"), Data.WIN);
        // 11.9.4：净期望的符号与位数统一走 Num（原来这行与上面的「另一套」各写一套，0 值一个带 + 一个不带）
        vnet.setText((thinN ? "≈" : "") + "净期望 " + (ownNet
                ? Num.pct(ownMilli / 1000.0)
                : Num.pct(net / 100.0)));
        // 9.2.4：用 padding 拉开与动作词的间距，不再塞前导空格——窄屏换行时不会留一截悬空空白
        vnet.setPadding(dp(8), 0, 0, 0);
        vnet.setTextSize(Ui.TS_H1);
        vnet.setTypeface(null, Typeface.BOLD);
        vnet.setTextColor(actc);
        TextView vwr = new TextView(this);
        // 9.1.0：主行既然给了本股净期望，胜率也换成同一口径（本股该窗 T+4 净>0 占比），
        // 两个数同源才不会出现「净期望是本股的、胜率是格子的」混搭。
        int ownWr = ownNet ? StockNet.wr(o.optString("code"), Data.WIN) : -1;
        // 9.2.4：右侧只留「窗口·胜率」，去掉多余空格——主行两段 21sp 已经吃掉大半宽度
        vwr.setText(calBad ? "口径不符"
                : (BN[bi - 1] + "·") + (ownWr >= 0 ? "胜率 " + ownWr + "%"
                : (wrMiss ? "胜率 --" : "胜率 " + Math.round(p) + "%")));
        vwr.setTextSize(Ui.TS_MICRO);
        vwr.setTextColor(Palette.CODE);
        vwr.setGravity(Gravity.RIGHT);
        vwr.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        vr1.addView(vact);
        vr1.addView(vnet);
        vr1.addView(vwr);
        vcard.addView(vr1);
        TextView vbuy = Ui.t(this, Ui.TS_BODY, noBuy ? Palette.WARN : Palette.KEY);
        vbuy.setText("结构买点 " + (noBuy
                ? "暂无（「可做」= 这只票值得做，不是现在就有买点）" : buyv)
                + (Data.PROV == 1 ? " ｜ 结构按上一收盘，价格为实时" : ""));
        vbuy.setPadding(0, dp(3), 0, 0);
        vcard.addView(vbuy);
        if (thinN) {
            TextView vtn = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
            vtn.setText("≈ 该窗口样本不足 5 笔，均值波动大，只作参考");
            vtn.setPadding(0, dp(4), 0, 0);
            vcard.addView(vtn);
        }
        // 8.39.4：主算式固定一行，条件提示各自成行（D-08）。原来一句最多拼 10 个后缀，
        // 10.5sp 窄屏折成三四行后断句全乱；现在只显示与本票相关的提示，每条圆点开头
        TextView vcalc = new TextView(this);
        if (ownNet) {
            int gM = ownMilli + Data.COST * 10;
            vcalc.setText("毛(ABC加权) " + Num.pct(gM / 1000.0) + " − 双边成本 "
                    + Num.share(Data.COST / 100.0) + " = 净 " + Num.pct(ownMilli / 1000.0));
        } else {
            vcalc.setText("毛(ABC加权) " + Num.pct(gross / 100.0) + " − 双边成本 "
                    + Num.share(Data.COST / 100.0) + " = 净 " + Num.pct(net / 100.0));
        }
        vcalc.setTextSize(Ui.TS_MICRO);
        vcalc.setTextColor(Palette.CODE);
        vcalc.setPadding(0, dp(3), 0, 0);
        vcard.addView(vcalc);
        // 9.1.0：主行是本股自己的数，就必须写明它是什么；9.1.4 起不再报笔数（用户要求不用「笔」做量纲）
        // 9.2.4：卡内只留结论，长说明与数值细节移到折叠区，避免小字堆成一片
        if (ownNet) {
            TextView vown = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
            vown.setText("本股实测 · " + Data.winName() + " · T+" + bi
                    + "　同格 " + Num.pct(cellNet / 100.0));
            vown.setPadding(0, dp(3), 0, 0);
            vcard.addView(vown);
            rdx.append("\n本股口径（").append(Data.biShort()).append("）：该股在").append(Data.winName())
                    .append("内的实测均值，T+").append(bi).append(" 取本股值")
                    .append(StockNet.asofTxt().isEmpty() ? "" : "（样本至 " + StockNet.asofTxt() + "）")
                    .append("；同格 ").append(Data.cellOf(o).isEmpty() ? "--" : Data.cellOf(o))
                    .append(" 为格子历史值 ").append(cellNet >= 0 ? "+" : "")
                    .append(Fmt.fmt(cellNet / 100.0, 2)).append("%");
        }
        java.util.List<String> hints = new java.util.ArrayList<String>();
        java.util.List<String> foldHints = new java.util.ArrayList<String>();
        if (calBad)
            hints.add("这份不是当前口径算的，先重扫");
        if (noCatch)
            hints.add(o.optString("ncWhy", "涨停封板") + "，次日大概率买不进");
        // 11.5.11（D-08）：不再拿 net 跟阈值二次比——直接看判决结果 vd，服务端覆盖时也不会说反
        if (vd == 1) hints.add("观察＝数据不够判，不是判它不行");
        if (medEst != Integer.MIN_VALUE) {
            hints.add("中位 " + Fmt.fmt(medEst / 100.0, 2) + "%"
                    + (medTrue ? "（" + Data.medN(bnv, bi) + "例）" : "（粗估）")
                    + (medTrue && medEst - Data.COST <= 0 ? "，薄利" : ""));
            foldHints.add("盈亏平衡 " + Fmt.fmt(Data.bpPct(bnv, bi), 1) + "%"
                    + (cv10 != Integer.MIN_VALUE ? "，尾10% " + Fmt.fmt(cv10 / 100.0, 2) + "%" : ""));
        }
        if (thin)
            hints.add("样本薄（需 " + Data.needN() + " 条），只展示不参与可做");
        if (rbstNet <= 0)
            foldHints.add("稳健期望(样本收缩) " + Fmt.fmt(rbstNet / 100.0, 2) + "% ≤0");
        if (pmAdj[bi - 1] != pa + (mne == null ? 0 : mne[bi - 1]))
            foldHints.add("位置+市场已封顶 ±0.30");
        foldHints.add("结构基准 " + Data.sbaseTxt(o.optString("sbase")) + " 收盘");
        // 9.2.4：卡内最多留 2 条提示，其余随明细进折叠区。提示条数一多，色底块就变成一坨小字，
        // 主结论（动作+净期望）反而被淹没——这是「不整齐」的主要来源，不是字太小。
        int hinKeep = Math.min(2, hints.size());
        for (int _i = hinKeep; _i < hints.size(); _i++) foldHints.add(hints.get(_i));
        for (int _i = 0; _i < hinKeep; _i++) {
            TextView _ht = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
            _ht.setText("· " + hints.get(_i));
            _ht.setPadding(0, dp(3), 0, 0);
            vcard.addView(_ht);
        }
        for (int _i = 0; _i < foldHints.size(); _i++) {
            rdx.append("\n· ").append(foldHints.get(_i));
        }
        // 8.32.2：分桶实测超额（量比档×涨幅档）——9.2.4 起移入折叠区，卡内不再堆小字
        if (Data.BUCKET_OK) {
            double _bvr = o.optDouble("vr", 0), _bch = o.optDouble("chgp", 0);
            int _hid = Data.holdIdx(BN[bi - 1]);
            double _balp = Data.bucketAlpOf(_bvr, _bch, _hid);
            if (_balp == _balp) {
                double _bmed = Data.bucketMedOf(_bvr, _bch, _hid);
                int _bbh = Data.bucketBhOf(_bvr, _bch, _hid);
                String _bsig = _bbh == 2 ? "（BH5%显著）" : _bbh == 1 ? "（BH10%显著）"
                        : _bbh == -1 ? "（BH10%显著更差）" : _bbh == -2 ? "（BH5%显著更差）" : "";
                rdx.append("\n· 分桶超额（").append(Data.bucketLblOf(_bvr, _bch)).append("）")
                        .append(Num.pct(_balp)).append(_bsig)
                        .append(_bmed == _bmed ? "，桶中位 " + Fmt.fmt(_bmed, 2) + "%" : "");
            }
        }
        // 8.38.4：同池超额 + 按日聚类区间——9.2.4 起移入折叠区
        if (!calBad) {
            int _alp = Data.alphaOf(t1v, bnv, BN[bi - 1]);
            int _ase = Data.alphaSe(t1v, bnv, BN[bi - 1]);
            double _med = Data.medOf(t1v, bnv, BN[bi - 1]);
            StringBuilder _al = new StringBuilder("同池超额 ");
            _al.append(Num.sig(_alp / 100.0, 2)).append("pp");
            if (Data.alphaStale()) _al.append("（表未刷新，暂时内置老值）");
            else if (_ase != Integer.MIN_VALUE && _ase > 0) {
                double _lo = (_alp - 1.96 * _ase) / 100.0, _hi = (_alp + 1.96 * _ase) / 100.0;
                _al.append("（按日聚类 95% ").append(Fmt.fmt(_lo, 2)).append("~").append(Fmt.fmt(_hi, 2))
                        .append(_lo > 0 || _hi < 0 ? "，不含 0" : "，含 0 不显著").append("）");
            } else _al.append("（按日聚类区间待刷新）");
            if (_med == _med) _al.append("，同池中位 ").append(Num.pct(_med));
            if (ma != 0) _al.append("，已按近20日行情校准 ").append(Num.sig(ma / 100.0, 2)).append("pp");
            rdx.append("\n· ").append(_al);
        }
        final String rdtxt = rdx.toString();   // 9.2.4：所有明细追加完再定型，搬进折叠区
        // 10.7.36：回填首屏三行定调。用的全是本方法里已经算好的变量（结构档 structWhy / fd / 止损 / 目标 / 失效 / 判决 vd），
        // 不新增任何计算，也不改判定；判定卡仍是唯一给「动作词 + 净期望」的地方。
        if (ddL1 != null) {
            ddL1.setText("一句话｜结构 " + t1v + "：" + structWhy);   // 距失效统一放第二行，别在同一张卡里说两遍
            // 8.39.2 / F-127：点位全页只留结构位卡一处，这里只给距离，不给价
            double ddStop = stv > 0 && price > 0 ? (stv / price - 1) * 100 : 0;
            double ddTgt = tg > 0 && price > 0 ? (tg / price - 1) * 100 : 0;
            StringBuilder b2 = new StringBuilder("关键位｜距止损 ")
                    .append(stv > 0 ? Num.pct(ddStop, 1) : "--")
                    .append("  ·  距目标 ")
                    .append(tg > 0 ? Num.pct(ddTgt, 1) : "--")
                    .append("  ·  距失效 ")
                    .append(zdv0 > 0 ? Num.pct(fd, 1) : "--")
                    .append("　（止损位见结构位卡）");
            ddL2.setText(b2.toString());
            String l3 = vd == 2 ? ("读法｜" + t1v + " 档 · 值得细读：结构与期望都过关，动作见下方判定卡")
                    : (vd == 1 ? ("读法｜" + t1v + " 档 · 只看结构：期望或体检不过关，别当买点")
                    : ("读法｜" + t1v + " 档 · 不必细读：结构已坏或期望为负"));
            ddL3.setText(l3);
            ddL3.setTextColor(vd == 2 ? Palette.KEY : (vd == 1 ? Palette.WARN : Palette.TXT4));
        }
        // 8.32.5：弱市闸门说明只在首页横幅显示，详情页不再重复（用户要求去掉）
        root.addView(vcard);
        // 观察要点：位置/资金/承接/节奏事实回显 + 条件式观察信号；条件陈列，非买卖指令、非评级、非目标价。
        root.addView(watchCard());
        // 8.46.12：三口径（净中值 / 踩雷率 / 四天上限）——这个格子的历史分布，不是这只票的结论。
        // 放在判定卡**外面**：判定卡里只有一个绝对收益数（主行净期望），这三个是分布量，
        // 混进色底块会让人以为又多了一个「这笔能赚多少」。缺表就整块不画，不留空。
        // 版式从「三行列表」改成「三格横排」：三行时左标签占 66dp、值占 64dp，说明被挤成两行，
        // 三行高度不齐；三格等宽居中后一眼能比，高度也只有两行。
        if (!calBad && mxRows != null) {
            LinearLayout mbox = new LinearLayout(this);
            mbox.setOrientation(LinearLayout.VERTICAL);
            mbox.setPadding(dp(12), dp(9), dp(12), dp(9));
            GradientDrawable mbg = new GradientDrawable();
            mbg.setColor(Palette.WHITE_4);
            mbg.setCornerRadius(dp(12));
            mbg.setStroke(dp(1), Palette.LINE);
            mbox.setBackground(mbg);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(8);
            mbox.setLayoutParams(mlp);

            TextView mt = new TextView(this);
            // 8.46.11：这三个数是 T+4 口径，主行净期望用的是名单给的窗口（可能是 T+1）。
            // 窗口不同就必须写在标题里，否则一屏同时出现 −0.27% 和 +0.11% 会被当成自相矛盾。
            mt.setText("格子 " + "ABC".charAt(Data.t1idx(t1v)) + bnv + " 的历史分布 · T+4 口径"
                    + (bi == 4 ? "" : "（主行 T+" + bi + "，窗口不同）") + " · "
                    + (mxOwn ? (mx[5] >= 10000 ? mx[5] / 10000 + "万" : String.valueOf(mx[5])) + " 笔"
                              : "本格样本不足，取全样本"));
            mt.setTextSize(Ui.TS_MICRO);
            mt.setTextColor(Palette.CODE);
            mt.setPadding(0, 0, 0, dp(8));
            mbox.addView(mt);

            LinearLayout mrow = new LinearLayout(this);
            mrow.setOrientation(LinearLayout.HORIZONTAL);
            mrow.setGravity(Gravity.CENTER_VERTICAL);
            for (int _i = 0; _i < mxRows.size(); _i++) {
                String[] _r = mxRows.get(_i);
                // 每格：上面小标签，下面大数字；数字色只分「负/正/中性」三档，不做渐变
                LinearLayout _cell = new LinearLayout(this);
                _cell.setOrientation(LinearLayout.VERTICAL);
                _cell.setGravity(Gravity.CENTER_HORIZONTAL);
                _cell.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                TextView _lab = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
                _lab.setText(_r[0]);
                _lab.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView _val = new TextView(this);
                _val.setText(_r[1]);
                _val.setTextSize(Ui.TS_H1);
                _val.setTypeface(null, Typeface.BOLD);
                _val.setTextColor(_r[2].charAt(0) == '0' ? Palette.STOP
                        : (_r[2].charAt(0) == '1' ? Palette.DONE : Palette.TXT1));
                _val.setGravity(Gravity.CENTER_HORIZONTAL);
                _val.setPadding(0, dp(2), 0, 0);
                _cell.addView(_lab);
                _cell.addView(_val);
                mrow.addView(_cell);
                // 格与格之间一条 1px 竖线，比空白更能看出这是三格
                if (_i < mxRows.size() - 1) {
                    View _sp = new View(this);
                    LinearLayout.LayoutParams _slp = new LinearLayout.LayoutParams(dp(1), dp(26));
                    _slp.leftMargin = dp(2);
                    _slp.rightMargin = dp(2);
                    _sp.setLayoutParams(_slp);
                    _sp.setBackgroundColor(Palette.LINE);
                    mrow.addView(_sp);
                }
            }
            mbox.addView(mrow);

            // 说法放脚注一行，不再和数字抢位置
            StringBuilder _say = new StringBuilder();
            for (int _i = 0; _i < mxRows.size(); _i++) {
                if (_i > 0) _say.append("　");
                _say.append(mxRows.get(_i)[0]).append("＝").append(mxRows.get(_i)[3]);
            }
            TextView mfoot = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            mfoot.setText(_say.toString());
            mfoot.setPadding(0, dp(8), 0, 0);
            mbox.addView(mfoot);
            TextView mfoot2 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            mfoot2.setText("上限是事后才知道的数，买入时算不出来——只看顶在哪，不当收益预期，也不拿来排序。");
            mfoot2.setPadding(0, dp(2), 0, 0);
            mbox.addView(mfoot2);
            root.addView(mbox);
        }
        // 8.19.0：模型线「第二意见」——只展示，不改可做判定、不改排序、不进台账
        if (ModelPick.on(this)) {
            LinearLayout mcard = new LinearLayout(this);
            mcard.setOrientation(LinearLayout.VERTICAL);
            mcard.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable mg = new GradientDrawable();
            mg.setColor(Palette.SUB);
            mg.setCornerRadius(dp(10));
            mg.setStroke(dp(1), Palette.STROKE_SOFT);
            mcard.setBackground(mg);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(8);
            mcard.setLayoutParams(mlp);
            TextView mt = Ui.t(this, Ui.TS_TITLE2, ModelPick.hit(code) ? Palette.TXT2 : Palette.CODE);
            mt.setText(ModelPick.title(code));
            mt.setTypeface(null, Typeface.BOLD);
            mcard.addView(mt);
            TextView mdd = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
            mdd.setText(ModelPick.detail(code));
            mdd.setPadding(0, dp(3), 0, 0);
            mcard.addView(mdd);
            root.addView(mcard);
        }
        renderX1(root, o);   // X1：四维倾向（板块×资金×承接×妖股），只读回显，非评级
        renderX2(root, o);   // X2：同类历史样本推演（settled 归档，事后回溯）
        // 8.46.19：净期望 · 样本窗口（可切换 + 全部窗口展开表）。纯展示。
        // 9.1.0：改成「本股六档」——cell 取不到也不影响，本股数据按代码直接查。
        // 三层画像与它共用同一个窗口：切换器一动，两块一起按新档重画。
        final LinearLayout profBox = new LinearLayout(this);
        profBox.setOrientation(LinearLayout.VERTICAL);
        final JSONObject fO = o;
        final int fBi = bi, fNet = net;
        WinTable.add(root, this, Data.cellOf(o), o.optString("code"), new WinTable.OnPick() {
            @Override
            public void pick(String key) {
                renderProf(profBox, fO, fBi, fNet, WinTable.winIdx(key));
            }
        });
        root.addView(profBox);
        renderProf(profBox, o, bi, net,
                WinTable.winIdx(Store.prefs(this).getString(WinTable.KEY, "all")));
        // 8.9.34：六个依据格——结构/加分/位置/市场/体检/风险，等宽等高，扫左列就够
        String posTag = ap == null ? "无数据" : (ap[2] > 0 ? "冲高" : (ap[2] < 0 ? "超跌" : "中间段"));
        String mkTag = ma >= 5 ? "偏强" : (ma <= -5 ? "偏弱" : "中性");
        // 8.39.2：依据格＝摘要层（只给档与标签），折叠区＝展开层（给数字与算法）。
        // 同一组数字只出现一次：体检的毛/净/n 在折叠区，止损的绝对价在结构位卡，格子里只给相对现价的跌幅
        grid2(new String[]{"结构", "加分", "位置", "市场", "体检", "风险"},
              new String[]{
                  t1v + (upBi ? " ↑笔" : " ↓笔") + (fd > 0 && fd < thr0 ? "·贴失效" : ""),
                  bnv + "/4（中 " + hitN + "/5）",
                  posTag,
                  mkTag,
                  rnet == Integer.MIN_VALUE ? "无数据" : (stale ? "老化" : "站得住"),
                  (stv > 0 && price > 0 ? "止损 " + Fmt.fmt((stv / price - 1) * 100, 1) + "%" : "止损未设")},
              // 9.3.5：每格颜色只说一件事——冲高注意（橙）/超跌机会（蓝）/偏强涨（红）/偏弱跌（绿）/
              // 体检老化注意（橙）/止损没设是刹车（琥珀红）。不再拿「绿」当「好」。
              new int[]{t1c, Palette.TXT3,
                  ap == null ? Palette.TXT2 : (ap[2] > 0 ? Palette.WARN : (ap[2] < 0 ? Palette.ACCENT : Palette.TXT2)),
                  ma >= 5 ? Palette.UP : (ma <= -5 ? Palette.DOWN : Palette.TXT2),
                  stale ? Palette.WARN : Palette.TXT1,
                  stv > 0 ? Palette.TXT2 : Palette.STOP});

        // 8.9.34：明细折叠——体检/盈亏分布/构成/修正/位置/大盘/状态偏好不再和结论抢位置
        final LinearLayout foldBody = new LinearLayout(this);
        foldBody.setOrientation(LinearLayout.VERTICAL);
        foldBody.setVisibility(View.GONE);
        foldBody.setPadding(0, dp(2), 0, dp(4));
        final String foldOn = "展开明细：体检 / 盈亏分布 / 构成 / 修正 / 位置 / 大盘 / 状态偏好  \u25be";
        final String foldOff = "收起明细  \u25b4";
        final TextView tgl = new TextView(this);
        tgl.setText(foldOn);
        tgl.setTextSize(Ui.TS_MICRO);
        tgl.setTextColor(Palette.ACCENT);
        tgl.setPadding(0, dp(8), 0, dp(2));
        tgl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = foldBody.getVisibility() == View.VISIBLE;
                foldBody.setVisibility(open ? View.GONE : View.VISIBLE);
                tgl.setText(open ? foldOn : foldOff);
            }
        });
        root.addView(tgl);
        root.addView(foldBody);
        sink = foldBody;
        line(rdtxt, t1c, 10.5f);
        if (pftv.length() > 0) line(pftv, Palette.CODE, 10.5f);
        if (sntv.length() > 0) line(sntv, Palette.CODE, 10.5f);

        if (rg0 != Integer.MIN_VALUE) {
            int rgn = Data.recentN(t1i, bnv);
            // 9.0.5：写清是「近250个交易日」，不是自然年；窗口可切，此处跟着当前档改字
            String rtxt = Data.winName() + "体检（结构" + t1v + "｜加分" + bnv + "，同窗口 T+" + bi + "）：毛 "
                    + (rg0 >= 0 ? "+" : "") + Fmt.fmt(rg0 / 100.0, 2) + "% ｜ 净 " + (rnet >= 0 ? "+" : "")
                    + Fmt.fmt(rnet / 100.0, 2) + "%（n=" + rgn + "）"
                    + (stale ? "　→ 这个窗口在所选样本期内是负的，按不做处理" : "　→ 窗口还站得住");
            line(rtxt, stale ? Palette.KEY : Palette.TXT5, 10.5f);
        }
        String ootv = Data.ooTxt(t1v, bnv);
        if (ootv.length() > 0) line(ootv, Palette.STOP, 10.5f);
        // 8.40.10：ATR 目标 / 空间盈亏比（跟下面那行「赔率」不是一回事：那是历史盈亏均值比，这是价位空间比）
        double[] atrF = atrPlan(o, price);
        double atgtF = atrF[0], rrF = atrF[1];
        if (atgtF > 0 || rrF > 0)
            // 8.46.16：用户 2026-12-01 拍板「要均值」——固定 T+4 到期卖、不设止盈。
            // 这行原来只写「现价+1.5×ATR」，容易被当成止盈价去挂单；实测 +1.5% 止盈会把均值从 +0.26% 砍到 −1.10%，
            // 所以补「只是空间刻度」四个字，把口径写在数字旁边。
            line("ATR 目标 " + (atgtF > 0 ? Fmt.fmt(atgtF, 2) : "--") + "（现价+1.5×ATR·只是空间刻度）   ｜   空间盈亏比 "
                    + (rrF > 0 ? "1 : " + Fmt.fmt(rrF, 2) : "--")
                    + (rrF >= 1.5 ? "（≥1.5 够）" : (rrF > 0 ? "（不到 1.5）" : "")),
                    rrF >= 1.5 ? Palette.TXT3 : Palette.TXT5, 10.5f);
        String envtxt = MktEnv.mktEnvTxt(bnv);
        if (envtxt.length() > 0) line(envtxt, envBad ? Palette.STOP : Palette.TXT5, 10.5f);
        // 8.45.0：评分构成——净期望 + 三个扣项 + 环境，和名单行同一套写法，挪到详情页能对上账
        int sts = StateTac.state(Data.MKTC);
        line("评分构成：净 " + Num.pct(net / 100.0)
                + " ｜ 态档 " + StTacActivity.pm(GateB.score(sts, bnv))
                + " ｜ 稳健 " + StTacActivity.pm(rbScore)
                + " ｜ 环境 " + StTacActivity.pm(EnvScore.total())
                + "（" + EnvScore.note() + "）", Palette.TXT5, 10.5f);
        // 涨跌幅分布：赚的时候大概赚多少、亏的时候大概亏多少
        int[] po = Data.payoff(t1v, bi);
        double[] sv = Data.stockVol(o.optString("code"), t1v, bi);
        double vm = sv == null ? 1.0 : sv[0];
        if (po != null && po[1] != 0) {
            double ratio = Math.abs(po[0] / (double) po[1]);
            String vtag = sv == null ? "" : "（本票波动 ×" + Fmt.fmt(vm, 2) + "）";
            int[] cr = Data.condRange(o.optString("t1", "C"), bi);
            line("赢时 " + (po[0] >= 0 ? "+" : "") + Fmt.fmt(po[0] * vm / 100.0, 1) + "% 均 ｜ 常见 "
                    + (cr[0] >= 0 ? "+" : "") + Fmt.fmt(cr[0] * vm / 100.0, 1) + "% ~ "
                    + (cr[2] >= 0 ? "+" : "") + Fmt.fmt(cr[2] * vm / 100.0, 1) + "%（中位 "
                    + (cr[1] >= 0 ? "+" : "") + Fmt.fmt(cr[1] * vm / 100.0, 1) + "%）",
                    ratio >= 1.3 ? Palette.KEY : Palette.TXT5, 10.5f);
            line("亏时 " + Fmt.fmt(po[1] * vm / 100.0, 1) + "% 均 ｜ 常见 "
                    + Fmt.fmt(cr[3] * vm / 100.0, 1) + "% ~ " + Fmt.fmt(cr[5] * vm / 100.0, 1) + "%（中位 "
                    + Fmt.fmt(cr[4] * vm / 100.0, 1) + "%）   ｜   赔率 " + Fmt.fmt(ratio, 2) + vtag,
                    Palette.TXT5, 10.5f);
        }
        // 8.9.0：期间浮盈不再在此单列（与下方「能摸到多少」同源，只保留后者）
        int[] mf = Data.mfOf(vm, bi);
        // 构成：一行说清净期望是怎么拼出来的（格档 + 修正 + 股性 + 位置/市场）
        double basv2 = Data.BASE_WIN[bi - 1] / 100.0;
        StringBuilder sub = new StringBuilder("构成 格档 ");
        if (pr != null) {
            sub.append(Math.round(pr[6])).append("% + 本票修正 ").append(pr[7] >= 0 ? "+" : "").append(Math.round(pr[7]))
                    .append(" + 股性 0（体检归零） + 位置/市场 ").append(pmAdj[bi - 1] >= 0 ? "+" : "")
                    .append(Fmt.fmt(pmAdj[bi - 1] / 100.0, 2));
            // 8.19.5：股性缺数据只影响「本票自身胜率」这一项展示，格档与修正照常
            if (pr.length > 9 && pr[9] == 1) {
                sub.append("（本票近 ").append(Math.round(pr[10])).append(" 日 ").append(Math.round(pr[2]))
                        .append("% vs 全市场 ").append(Fmt.fmt(basv2, 1)).append("%）");
            } else {
                sub.append("（本票日线未取到，自身胜率不显示；格档与修正不受影响）");
            }
        } else {
            sub.append(Fmt.fmt(Data.wrPct(wv[bi - 1]), 1)).append("%（本机日线未取到，仅按格档；结构档 ").append(t1v).append(" 来自服务端）");
        }
        line(sub.toString(), Palette.TXT5, 10.5f);
        // 修正：位置 + 市场合并成一行，并说明合计封顶（8.39.2：单项数值已在依据格，这行只说合计与封顶）
        line("修正 位置（" + posTag + "）＋市场（" + mkTag + "）→ 合计 "
                + (pmAdj[bi - 1] >= 0 ? "+" : "") + Fmt.fmt(pmAdj[bi - 1] / 100.0, 2)
                + "pp（单项见上方依据格，合计封顶 ±0.30）", Palette.TXT5, 10.5f);
        if (ap != null) {
            String tag = ap[2] > 0 ? "冲高" : (ap[2] < 0 ? "超跌" : "中间段");
            line("今日位置 " + tag + "（今日 " + (ap[0] >= 0 ? "+" : "") + Fmt.fmt(ap[0] / 100.0, 1)
                    + "% / 5日 " + (ap[1] >= 0 ? "+" : "") + Fmt.fmt(ap[1] / 100.0, 1) + "%）"
                    + (ap[2] == 0 ? "，中间段不做修正" : ""),
                    ap[2] > 0 ? Palette.KEY : (ap[2] < 0 ? Palette.DOWN : Palette.TXT5), 10.5f);
        }
        String mkl = MktEnv.mktLabel();
        if (mkl != null) {
            double[] mad = MktEnv.mktAdj();
            StringBuilder mb = new StringBuilder("大盘基调 ").append(mkl);
            mb.append(" → 同状态后续 T+1 ").append(Math.round((Data.BASE_WIN[0] + mad[0] * 100) / 100.0)).append("%");
            mb.append(" / T+3 ").append(Math.round((Data.BASE_WIN[2] + mad[2] * 100) / 100.0)).append("%");
            mb.append("，比全市场 ").append(Num.sig(mad[2], 1)).append("pp");
            line(mb.toString(), Num.c(mad[2]), 10.5f);
        }
        // 状态化选股偏好：当前状态下这只票是顺风还是逆风（前后半段同号的结论才收）
        Object[] rf = MktEnv.regimeFit(vm, Data.stockM20(o.optString("code")), o.optDouble("volr", 1));
        if (rf != null) {
            int fs = (Integer) rf[0];
            String rtxt = "状态偏好 " + (fs > 0 ? "顺风" : (fs < 0 ? "逆风" : "中性"))
                    + "：" + rf[1] + "（当前状态：" + Data.REGIME_TXT[MktEnv.regimeState()] + "）";
            line(rtxt, fs > 0 ? Palette.KEY : (fs < 0 ? Palette.STOP : Palette.TXT5), 10.5f);
        }
        // 逐票剧本：这只票自己的点位 + 板块 + 资金 + 大盘格，不用统一话术
        sink = null;
        cuts[nc++] = root.getChildCount();   // 8.40.2：这一块从哪开始（整段包成卡、标题可单独折叠）
        cardTitle("这只票怎么做（" + o.optString("name") + " · 现价 " + Fmt.fmt(price, 2) + "）", Palette.KEY, "sec_how");
        // 8.9.3：结论先行。原来这句话在页尾单独开一张「结论」卡，用户要滑到最后才知道怎么做
        // 9.7.5（P0）：全页最该被看见的一句，原来 13pt 和旁边说明只差一档，滑过去就没了
        line(verdict(o, buy, wt, reso), Palette.KEY, 16);
        // 9.7.6（P1）：统计与结构的主从关系不能靠用户猜——一句话钉死
        line("统计只回答值不值得做；买不买、在哪儿买，看下面的结构位", Palette.TXT5, 10.5f);
        // 8.39.2：净期望只在上方判定卡出现一次，这里不再复述百分比（同一屏两个 +0.42% 会让人以为是两个数）
        if (vd == 0) {
            if (stale) {
                body("【结论】不买。全样本净期望看着还行，但同一个窗口在所选样本期内是 "
                        + (rnet >= 0 ? "+" : "") + Fmt.fmt(rnet / 100.0, 2) + "%（已扣成本），"
                        + "这个格子已经老化，不按老数据下单。");
            } else if (envBad) {
                body("【结论】不做。长样本摊平的净期望还正，但环境分 " + EnvScore.total()
                        + "（市场 " + EnvScore.mkt() + "｜状态 " + EnvScore.state()
                        + "｜宽度 " + EnvScore.width() + "｜情绪 " + EnvScore.emo()
                        + "），属于名单里该排到最后的那一档。");
            } else {
                body("【结论】不买。扣完双边成本是倒亏的，数值见上方判定卡。");
            }
        } else if (vd == 2) {
            body("【结论】可以做。今日 14:50–15:00 尾盘照价买，不等回踩，持到 " + BN[bi - 1] + " 收盘卖"
                    + (stv > 0 ? "；买入即设止损，跌破即按规则离场（止损位见结构位卡）。" : "。"));
        } else {
            body("【结论】先不买，观察。净期望落在 0~+" + Data.actOnTxt() + "% 的观察区——"
                    + "是数据不够判它，不是判它不行。");
        }
        // 为什么：只挑这只票当前真正显著的两三条，没显著项就说没有
        StringBuilder rz = new StringBuilder();
        if (ap != null && ap[2] > 0)
            rz.append("今天 ").append(Fmt.fmt(ap[0] / 100.0, 1)).append("%、5日 ")
              .append(Fmt.fmt(ap[1] / 100.0, 1)).append("% 已是冲高位置，历史同类到期少赚 0.6pp；");
        else if (ap != null && ap[2] < 0)
            rz.append("今天 ").append(Fmt.fmt(ap[0] / 100.0, 1)).append("% 属超跌位，历史同类到期多赚 0.5pp，"
                    + "但要它先止跌；");
        if (ma < 0) rz.append("大盘这一格历史上偏弱 ").append(Fmt.fmt(ma / 100.0, 2)).append("pp；");
        if (bcv < -1) rz.append("板块 ").append(Fmt.fmt(bcv, 2)).append("% 在跌；");
        double mny0 = o.optDouble("main", 0);
        if (Math.abs(mny0) < 0.1) rz.append("5 日主力几乎没动（").append(Fmt.fmt(mny0, 2)).append(" 亿）；");
        String rzt = rz.toString();
        if (rzt.endsWith("；")) rzt = rzt.substring(0, rzt.length() - 1);
        // 9.3.6：为什么是解释、不是动作——挪到卡片最后、默认收起（见卡尾 whyT / whyBox）
        final String whyTxt = rzt.isEmpty()
                ? "没有单一显著原因，位置、板块、资金、大盘都在中性区，靠期望值本身决定。"
                : rzt + "。";
        // 8.9.3：笔延伸判定从已删的【缠论】段挪到这里（买点分支要用）
        boolean zExtend = zg > 0 && zd > 0 && zg <= zd;
        // 买：缠论买卖点优先，再按现价在中枢的哪一侧给条件
        StringBuilder cb = new StringBuilder("【怎么买】");
        if (vd == 2) {
            cb.append("这只票今天判「可做」，按战法直接做：14:50–15:00 尾盘照价买，不等回踩")
              .append(zg > 0 ? "（回踩 ZG 只在首笔买进后再谈加仓，不作首笔买点）" : "")
              .append("；");
            if (stv > 0) cb.append("买入即设止损，跌破即按规则离场（止损位见结构位卡）；");
            if (tg > 0) cb.append("期间摸到上一压力先减一半；");
        } else {
        // 8.39.2：正文只说条件与规则，ZG/ZD/MA5 的具体价一律交给结构位卡，不在这里念第二遍
        if (buy != null && buy.length() > 0 && !"无".equals(buy)) cb.append("日线买点「").append(buy).append("」；");
        if (zExtend) {
            cb.append("中枢还没成形（笔延伸），不给位置买点；要么等三笔重叠出中枢再谈，"
                    + "要么只按结构失效位管（点位见结构位卡），破了不接。");
        } else if (zd > 0 && price > 0 && price < zd) {
            cb.append("现价已在中枢下方（三卖或结构走坏），等重新站回 ZD 再谈（点位见结构位卡），下沿下面不接。");
        } else if (zg > 0 && price > 0 && price > zg) {
            cb.append("现价在中枢上方，只做回踩 ZG 不破再跟（未回抽确认前不算三买），追高不做。");
        } else if (zg > 0 && zd > 0) {
            cb.append("中枢内不追：要么回落到 ZD 附近出底分型再试，要么站上 ZG 回踩不破再跟。");
        } else if (ma5 > 0) {
            cb.append("连 MA5 都没站上，结构不成立，不接。");
        } else {
            cb.append("结构位没算出来，今天不做位置判断。");
        }
        }
        seg("怎么买", Palette.KEY, cutTag(cb.toString()));
        // 走：8.9.0 只保留两条执行线——机械止损（跌破就走）+ 时间到期；缠论结构降为参考
        // 8.39.1：到价提醒已下线，措辞不再承诺推送
        // 8.39.2：止损价只写在结构位卡，这句只讲"跌破就走"，同一数字不再出现第四次
        StringBuilder cs = new StringBuilder("【怎么卖】");
        String sl = o.optString("sell", "无"), b30 = o.optString("buy30", "无");
        cs.append("到 ").append(BN[bi - 1]).append(" 收盘到期卖，不论赚亏；");
        if (tg > 0) cs.append("期间摸到上一压力可先减一半；");
        // 9.3.9：ZD 是中枢下沿，破了走势类型就变了——它是结构离场线，不是提示。与止损同权、谁先到按谁走
        if (zd > 0) cs.append("日线跌破 ZD 即结构离场（与止损同权，哪个先到按哪个走）；");
        if (sl.length() > 0 && !"无".equals(sl)) cs.append("缠论卖点「").append(sl).append("」仅作参考");
        if (cs.toString().endsWith("；")) cs.setLength(cs.length() - 1);
        seg("怎么卖", Palette.STOP, cutTag(cs.append("。").toString()));
        // 9.3.6：止损从「卖」里拆出来单列——它是刹车，不是择时，混在卖点里会被当成可选动作
        StringBuilder ct = new StringBuilder("【跌破就走】");
        if (stv > 0) ct.append("跌破止损即走、不抢反弹（止损位见结构位卡）");
        else ct.append("止损位未算出（ATR 不足），这条缺失，只按时间卖");
        // 9.3.9：这句必须写——尾盘买进当日不能卖，止损价不是保证成交价
        ct.append("。T+1 下当日买进当日卖不掉：次日跳空低开时实际亏损会大于止损位，仓位按最坏跳空算，别按止损位倒推满仓");
        seg("跌破就走", Palette.WARN, cutTag(ct.append("。").toString()));

        // 8.40.10：ATR 目标与盈亏比——8.35.3 就一直在算、也存进了 JSON，但从来没有上屏（承诺的"折叠区展示"没落地）
        // 9.3.6：原来「划不划算」「能摸到多少」两段说的都是同一件事——空间，合成一段
        double[] atrP = atrPlan(o, price);
        double atgt0 = atrP[0], rrv0 = atrP[1];
        StringBuilder cr = new StringBuilder("【空间多大】");
        boolean crHas = false;
        if (atgt0 > 0) {
            cr.append("ATR 目标 ").append(Fmt.fmt(atgt0, 2));
            if (price > 0) cr.append("（").append(pct((atgt0 / price - 1) * 100)).append("）");
            crHas = true;
        }
        if (rrv0 > 0) {
            if (crHas) cr.append("，");
            cr.append("盈亏比 1 : ").append(Fmt.fmt(rrv0, 2))
                    .append(rrv0 >= 1.5 ? "（≥1.5，空间够撑止损）" : "（不到 1.5，赚的空间撑不住止损）");
            crHas = true;
        }
        if (mf != null && mf[0] > 0) {
            if (crHas) cr.append("；");
            cr.append("持有期内平均能摸到 +").append(Fmt.fmt(mf[0] / 100.0, 1)).append("%，摸 3% 的概率 ")
                    .append(mf[3] / 10).append("%");
            if (net > 0) cr.append("，到期大概还能留下 ").append(Math.round(net * 100.0 / mf[0])).append("%");
            else cr.append("，但到日期望是负的，摸到的会还回去，所以不设止盈、只按到期卖");
            crHas = true;
        }
        seg("空间多大", Palette.TARGET, crHas ? cutTag(cr.append("。").toString())
                : "ATR 不足或止损没算出来，这一版算不了盈亏比。");
        // 8.9.16：区间文案之外补一行真实基线（一次性统计落盘，n<30 不出数）
        String bl = BaseStat.line();
        if (bl.length() > 0) body(bl);
        // 9.3.6：为什么放到卡尾、默认收起——动作先说完，解释想看再点
        final LinearLayout whyBox = new LinearLayout(this);
        whyBox.setOrientation(LinearLayout.VERTICAL);
        whyBox.setVisibility(View.GONE);
        final TextView whyT = new TextView(this);
        whyT.setText("为什么  \u25be");
        whyT.setTextSize(Ui.TS_MICRO);
        whyT.setTextColor(Palette.TXT4);
        whyT.setPadding(0, dp(8), 0, dp(2));
        whyT.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = whyBox.getVisibility() == View.VISIBLE;
                whyBox.setVisibility(open ? View.GONE : View.VISIBLE);
                whyT.setText(open ? "为什么  \u25be" : "为什么  \u25b4");
            }
        });
        sink = whyBox;
        body(whyTxt);
        sink = null;
        root.addView(whyT);
        root.addView(whyBox);

        // ===== 9.8.0 诊断（默认收起：动作说完就够了，依据想深看再点）=====
        cuts[nc++] = root.getChildCount();
        Diagnose dg = Diagnose.of(o);
        cardTitle("诊断（状态 / 依据 / 何时作废）", Palette.ACCENT, "sec_diag");
        TextView dsub = Ui.t(this, Ui.TS_BODY, Palette.TXT5);
        dsub.setTag("cardsub");
        dsub.setText(Tint.of(dg.sub));
        dsub.setPadding(0, dp(1), 0, dp(2));
        root.addView(dsub);
        // 9.10.19：与弹层、全池页统一——六段分开排，不再一整块同色正文
        View.OnClickListener tap = dg.thin ? new View.OnClickListener() {
            @Override public void onClick(View v) { retryOne(); }
        } : null;
        LinearLayout dbody = Ui.diagBlocks(this, dg.blocks, dg.thin, tap);
        dbody.setPadding(0, dp(2), 0, 0);
        (sink != null ? sink : root).addView(dbody);
        if (dg.thin) {
            // 9.10.2：数据不全不只告知——点一下只重算这一只，不用回首页整池深刷
            TextView rtry = Ui.t(this, Ui.TS_BODY, Palette.CODE);
            rtry.setText("只重算这一只  \u203a");
            rtry.setPadding(0, dp(4), 0, dp(2));
            rtry.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { retryOne(); }
            });
            root.addView(rtry);
        }
        Store.diagLog(this, code, dg.sub, o.optDouble("price"));   // 9.9.0：埋点，供日后对账
        Store.setLastSub(this, code, dg.sub);                       // 9.10.16：基线与流水同步

        // ===== 结构位（大字） =====
        cuts[nc++] = root.getChildCount();
        // 9.1.3：这张卡建完会被搬到 K 线图正下方（promoteStruct），标签只用来定位
        cardTitle("缠论结构位（哪里买 / 哪里卖 / 哪里清仓）", Palette.M30, "sec_struct");
        LinearLayout box = panel();
        double zd30v = o.optDouble("zd30");
        double zd0 = o.optDouble("zd0");
        // 9.3.6：原来七个格子一列混排（支撑→加→减→止损→失效→走坏→目标），进场离场交错。
        // 现在分两段：上排「在哪买」，下排「什么情况走」。
        java.util.List<Object[]> enter = new java.util.ArrayList<Object[]>();
        java.util.List<Object[]> exit = new java.util.ArrayList<Object[]>();
        if (sup0 > 0) enter.add(new Object[]{"回踩 · 支撑", Double.valueOf(sup0), Integer.valueOf(Palette.KEY), "破位不接", Boolean.valueOf(price < sup0)});
        if (zg > 0) enter.add(new Object[]{"加 · 站上ZG", Double.valueOf(zg), Integer.valueOf(Palette.KEY), "放量才加", Boolean.FALSE});
        if (tg > 0) enter.add(new Object[]{"目标 · 下一压力", Double.valueOf(tg), Integer.valueOf(Palette.TARGET), "冲不过先减", Boolean.FALSE});
        if (ma5 > 0) exit.add(new Object[]{"减 · 破MA5", Double.valueOf(ma5), Integer.valueOf(Palette.STOP), "失守减半", Boolean.valueOf(price < ma5)});
        double stv2 = o.optDouble("stop", 0), amv2 = o.optDouble("atrm", 0);
        // 9.5.6（P1-10）：标签按止损实际来源给，不再一律叫「机械执行」
        int stk = o.optInt("stopk", 0);
        String stLab = stk == 1 ? "止损 · 结构位" : stk == 2 ? "止损 · ATR"
                : stk == 3 ? "止损 · 失效位" : stk == 4 ? "止损 · 中枢下沿" : "止损 · 机械执行";
        if (stv2 > 0) {
            // 9.10.6：副标签从「1.5×ATR」补到「1.5×ATR · 距 2.8%」——有成本价之后，这里才是可执行的量
            String stNote0 = amv2 > 0 ? (Fmt.fmt(amv2, 1) + "×ATR") : "跌破就走";
            if (price > 0) {
                double dd0 = (price - stv2) / price * 100;
                stNote0 += dd0 >= 0 ? (" · 距 " + Fmt.fmt(dd0, 1) + "%") : (" · 已破 " + Fmt.fmt(-dd0, 1) + "%");
            }
            exit.add(new Object[]{stLab, Double.valueOf(stv2), Integer.valueOf(Palette.STOP),
                    stNote0, Boolean.valueOf(price <= stv2)});
        }
        if (zd30v > 0) exit.add(new Object[]{"短线失效 · 30分ZD", Double.valueOf(zd30v), Integer.valueOf(Palette.WARN), "日内会变", Boolean.valueOf(price < zd30v)});
        if (zd > 0) exit.add(new Object[]{"走坏 · 日线ZD", Double.valueOf(zd), Integer.valueOf(Palette.STOP), "只标结构，不作卖出线", Boolean.valueOf(price < zd)});
        if (!enter.isEmpty()) { segLabel(box, "进场 · 在哪买", Palette.KEY); cellRows(box, enter, price); }
        if (!exit.isEmpty()) { segLabel(box, "离场 · 什么情况走", Palette.STOP); cellRows(box, exit, price); }
        root.addView(box);
        body("支撑 " + arrTxt(su).trim() + "    ｜    压力 " + arrTxt(re).trim());

        // ===== 结构：一张表看三个周期（8.9.2：原「中枢 / 60分 / 30分 / 日线结构」5 张卡合并）=====
        cuts[nc++] = root.getChildCount();   // 8.40.1 起这几块默认收起；8.40.2 改为各自独立折叠
        String stSub = nz(o.optString("d", "--"));
        if (stSub.length() > 14) stSub = stSub.substring(0, 14) + "…";
        if (zgc > 0 && zdc > 0) stSub += " · 中枢 " + Fmt.fmt(zdc, 2) + "~" + Fmt.fmt(zgc, 2);
        else if (zg > 0 && zd > 0) stSub += " · 中枢 " + Fmt.fmt(zd, 2) + "~" + Fmt.fmt(zg, 2);
        cardTitle("结构 · 三个周期", Palette.DAILY, null, stSub);
        LinearLayout stb = panel();
        stb.addView(levelHeader());
        stb.addView(levelRow("日线", Palette.DAILY, nz(o.optString("d", "--")),
                zgc > 0 && zdc > 0
                        ? Fmt.fmt(zdc, 2) + "~" + Fmt.fmt(zgc, 2) + "（确认）"
                          + (o.optInt("zsn", 0) > 3 ? " · 延伸" + o.optInt("zsn") + "段" : "")
                          + (zg > 0 && (Math.abs(zg - zgc) > 0.015 || Math.abs(zd - zdc) > 0.015)
                             ? "\n延展 " + Fmt.fmt(zd, 2) + "~" + Fmt.fmt(zg, 2) : "")
                        : (zg > 0 ? Fmt.fmt(zg, 2) + " / " + Fmt.fmt(zd, 2) : "--"),
                "买 " + nz(buy) + " · 卖 " + nz(sell)));
        if (o.optDouble("zg60") > 0 || o.optString("dir60", "").length() > 0)
            stb.addView(levelRow("60分", Palette.ACCENT, nz(o.optString("dir60", "--")),
                    o.optDouble("zg60") > 0 ? Nz.d(o, "zg60", 2) + " / " + Nz.d(o, "zd60", 2) : "--",
                    "买 " + nz(o.optString("buy60"))));
        stb.addView(levelRow("30分", Palette.M30, nz(o.optString("dir30", "--")),
                o.optDouble("zg30") > 0 ? Nz.d(o, "zg30", 2) + " / " + Nz.d(o, "zd30", 2) : "--",
                "买 " + nz(o.optString("buy30"))));
        tap(stb, "笔 / 中枢 / ZG / ZD 是什么？点这里", HelpActivity.termTip());
        root.addView(stb);
        double zgU = zgc > 0 && zdc > 0 ? zgc : zg, zdU = zgc > 0 && zdc > 0 ? zdc : zd;
        String posIn = zgU > 0 && zdU > 0
                ? (price > zgU ? "现价在中枢上方（强势段）" : price < zdU ? "现价在中枢下方（弱势段）" : "现价在中枢内部（震荡段）")
                : "中枢未成形";
        // 8.11.0：严格笔的中点常被挤得极窄（招商南油 3.65/3.60 只有 1.4%），带宽和笔数必须写在第一眼，
        // 否则会被读成「箱体特别紧」，实际是笔太稀
        String biTxt = Data.biTag() + " " + o.optInt("npts", 0) + " 笔"
                + (zgU > zdU && zdU > 0 ? " · 带宽 " + String.format("%.1f%%", (zgU - zdU) / price * 100) : "")
                + (zgc > 0 && zdc > 0 ? "（确认口径，不随当日极值漂）" : "");
        // 9.5.0：线段只作展示与对照，不参与买点判定（笔中枢仍是判定口径）
        String segTxt = "";
        int segN = o.optInt("segn", 0);
        if (segN > 0) {
            // 9.5.1：段起点日期换成段中枢——日期在 K 线图上看得出来，中枢数值看不出来
            double szg = o.optDouble("szg", 0), szd = o.optDouble("szd", 0);
            segTxt = "  ·  段 " + (o.optInt("segd", 0) > 0 ? "向上" : "向下") + " 第" + segN + "段"
                    + (szg > 0 && szd > 0 ? " · 段中枢 " + Fmt.fmt(szg, 2) + "~" + Fmt.fmt(szd, 2)
                       : " · 段中枢未成形");
        }
        lineHi(posIn + "  ·  " + biTxt + segTxt, Palette.TXT2, 10.5f, "中枢", Palette.ACCENT);
        // 周线 / 两周期 / 背驰 / 均线 / MACD 压成两行（原来占两张卡）
        StringBuilder sbx = new StringBuilder("周线 ").append(nz(wt));
        if (o.optDouble("ma20w") > 0) sbx.append("（MA20周 ").append(Nz.d(o, "ma20w", 2)).append("）");
        sbx.append("   两周期 ").append(nz(o.optString("reso2")))
           .append("   背驰 ").append(nz(o.optString("div")))
           .append("（力度比 ").append(Nz.d(o, "divr", 2)).append("，后段/前段柱面积均值）");
        line(sbx.toString(), Palette.TXT2, 10.5f);
        line("MA5 " + Nz.d(o, "ma5", 2) + " / MA10 " + Nz.d(o, "ma10", 2)
                + " / MA20 " + Nz.d(o, "ma20", 2) + " / MA60 " + Nz.d(o, "ma60", 2)
                + "   现价 " + Fmt.fmt(price, 2) + (ma20 > 0 && price > ma20 ? "（MA20 上方）" : "（MA20 下方）")
                + "   MACD 柱 " + Nz.d(o, "hist", 2) + "（前 " + Nz.d(o, "hist_prev", 2) + "）"
                + "   DIF " + Nz.d(o, "dif", 2), Palette.TXT5, 10.5f);
        // 最近 5 日 ZD 走向（中枢下移=走坏，上移=抬升）
        final LinearLayout trendBox = new LinearLayout(this);
        trendBox.setOrientation(LinearLayout.VERTICAL);
        trendBox.setPadding(0, dp(4), 0, 0);
        root.addView(trendBox);
        final String fcode = code;
        new Thread(new Runnable() {
            @Override public void run() {
                final double[] zs5 = Data.zdSeries(fcode, 5);
                runOnUiThread(new Runnable() {
                    @Override public void run() { fillTrend(trendBox, zs5); }
                });
            }
        }).start();


        // 11.11.0：龙虎榜席位。判的是席位不是人，只在上榜当天存在，标题必须带日期
        Lhb.F lf = Lhb.of(code);
        if (lf != null) {
            cuts[nc++] = root.getChildCount();
            // 11.16.0：副标题在卡展开时会被 packSection 隐藏，日期不能挂这里——已挪进正文首行
            cardTitle("资金观察 · 席位性质", Palette.KEY, "sec_lhb", "买卖对照 · 席位历史");
            buildLhb(lf);
        }

        // 消息（11.8.2：与板块页并轨——近 3 个交易日多条、每条可点开读正文）
        cuts[nc++] = root.getChildCount();
        cardTitle("消息面", Palette.TARGET, "sec_ann", "近 3 个交易日");
        View annSubV = root.getChildAt(root.getChildCount() - 1);
        TextView annSub = annSubV instanceof TextView ? (TextView) annSubV : null;
        LinearLayout annBox = new LinearLayout(this);
        annBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(annBox);
        loadAnn(annBox, annSub);

        // 环境：板块 + 资金 + 避雷（8.9.3 三块合并成一张卡，不再各开一张）
        cuts[nc++] = root.getChildCount();
        cardTitle("环境 · 板块 / 资金 / 避雷 / 评分", Palette.ACCENT);
        double bchg = o.optDouble("bchg"), bflow = o.optDouble("bflow");
        // 9.7.4：环境三项全空＝没取到。这个判断要提前——后面「强于板块」「评分档位」「情绪」都得靠它闭嘴，
        // 否则 bchg 缺省成 0，个股涨 6.7% 就被写成「强于板块」，凭空造出一个结论。
        boolean envMiss = o.optString("ind", "").isEmpty() && o.optString("reg", "").isEmpty()
                && o.optString("con", "").isEmpty() && !o.optBoolean("hasflow", false);
        String pos = (price == 0 || !o.has("bchg") || envMiss) ? "--"
                : (chg - bchg > 1 ? "强于板块" : (chg - bchg < -1 ? "弱于板块" : "跟随板块"));
        // 9.3.10：三项全空是「没取到」，不是「没有」——先说明，别让一屏空行被当成结论
        if (envMiss)
            {
                String enve = o.optString("enerr", "");
                line("环境数据未取到" + (enve.isEmpty() ? "（接口未返回）" : "（" + enve + "）")
                        + "——点右上「↻ 刷新」只刷新这一只", Palette.WARN, 10.5f);
            }
        body("行业 " + nz(o.optString("ind")) + "（" + Nz.pct(o, "bchg") + "）   地域 " + nz(o.optString("reg")) + "\n"
                + "板块主力 " + (envMiss ? "--" : Nz.d(o, "bflow", 2) + "亿") + "   " + pos + "\n"
                + "题材 " + nz(o.optString("con")));

        // 资金（归入环境块）
        line("资金", Palette.KEY, 10.5f);
        double volr = o.optDouble("volr");
        String fdate = o.optString("fdate", "");
        boolean hasFlow = o.optBoolean("hasflow", false);
        body((hasFlow ? "个股主力 " + Nz.d(o, "main", 2) + "亿（占成交 " + Nz.d(o, "mainr", 1) + "%）"
                : "资金数据缺失（接口未返回，评分不扣该分）")
                + (fdate.isEmpty() ? "" : "  〔" + fdate + (fdate.equals(Fmt.now().substring(0, 10)) ? "" : " 非交易日数据") + "〕") + "\n"
                // 量能缺失时不再贴「缩量」标签（0 是默认值不是真值）
                + "量能 " + Nz.d(o, "volr", 2) + " 倍（今日额÷前5日均额）"
                // 9.7.7（P2）：阈值不只藏在一个词里，把分界线一起写出来
                + (o.has("volr") ? (volr >= 1.3 ? " 放量（≥1.30×）" : volr < 0.8 ? " 缩量（<0.80×）" : " 平量（0.80~1.30×）") : ""));
        // 盘口补充（原 30 分卡里的三项，8.9.2 移到资金块，不再单开卡）
        StringBuilder vwx = new StringBuilder();
        double vwv = o.optDouble("vwap");
        if (vwv > 0) vwx.append("日内均价 ").append(Fmt.fmt(vwv, 2)).append("（偏离 ").append(Nz.pct(o, "vwdev")).append("）");
        if (!o.optString("seg").isEmpty()) {
            if (vwx.length() > 0) vwx.append("   ");
            vwx.append("分时四段 ").append(o.optString("seg"));
        }
        double vrx = o.optDouble("vr");
        if (vrx > 0) {
            if (vwx.length() > 0) vwx.append("   ");
            vwx.append("同期量比 ").append(Nz.d(o, "vr", 2));
        }
        if (vwx.length() > 0) line(vwx.toString(), Palette.TXT5, 10.5f);
        // 15（P2）：盘中分时本来就该有数，空了就是接口没返回——和「今天没有分时」分开说
        if (Data.PROV == 1 && o.optString("seg").isEmpty()) {
            line("分时四段 缺（分时接口未返回，点右上「↻ 刷新」）", Palette.WARN, 10.5f);
        }

        // A股状态（归入环境块）
        line("状态 / 避雷", Palette.WARN, 10.5f);
        String lim = o.optString("lim"), gap = o.optString("gap"), lb = o.optString("lb"), warn = o.optString("warn");
        StringBuilder as = new StringBuilder();
        as.append("今日").append(lim.isEmpty() ? "非涨跌停" : lim);
        if (!lb.isEmpty()) as.append("   ").append(lb);
        if (!gap.isEmpty()) as.append("   ").append(gap);
        as.append("\n避雷：").append(warn.isEmpty() ? "无明显雷区" : warn);
        if (!o.optString("lhb").isEmpty()) as.append("\n龙虎榜：").append(o.optString("lhb"));
        if (lim.contains("涨停")) as.append("\n涨停当日不追：等次日回踩不破涨停价/分时均价再看");
        body(as.toString());

        // 情绪
        // 8.9.3：情绪 / 评分 / 仓位三张卡合并为一张「评分与风险」
        // 9.7.6（P1）：0-100 的总分与「情绪」合成值删掉——权重是经验值，却是伪精确的客观长相。
        // 分项明细原样保留：市场广度、个股结构各自扣了几分，这些才是可核对的。
        line("评分构成 / 仓位（口径，非建议）", Palette.TXT5, 10.5f);
        String edet = nz(o.optString("emo_det"));
        if (envMiss) body("环境分项缺失，这一块本次不下结论");
        else body("情绪分项 " + edet.replace(" ｜ ", "\n"));
        line("结构评分分项", Palette.ACCENT, 10.5f);
        if (envMiss) body("暂缺（环境分项没取到，缺省值 0 不是真实分）");
        else body(nz(o.optString("score_det")) + "\n（只列加减项，不给 0-100 总分：权重是经验值，不是测量值）");

        // 仓位
        line("仓位口径", Palette.WARN, 10.5f);
        // 9.3.9：离场线有两条——机械止损（ATR）与结构离场（日线 ZD），同权，谁先到按谁走。
        // 8.39.2 时期只有止损一条，ZD 只在止损算不出时兜底；现在两边口径统一
        double exitP = stv2 > 0 ? stv2 : 0;
        if (exitP > 0 && price > exitP) {
            double entry = sup0 > exitP ? sup0 : price;
            double riskPct = (entry - exitP) / price * 100;
            double pos1 = Math.min(30.0, 1.0 / riskPct * 100.0);
            double pos2 = Math.min(50.0, 2.0 / riskPct * 100.0);
            // 9.7.7（P2）：原来「单笔风险 x%」和「止损距 x%」是同一个数写两遍，合并成一行
            body("换算：止损距 " + String.format("%.2f%%", riskPct) + "（买点→止损位），终点即上方 ATR 止损；每 1% 账户风险对应约 "
                    + String.format("%.0f%%", pos1) + " 仓位；能忍 2% 就是 " + String.format("%.0f%%", pos2)
                    + "。用不用、用多少，自己定\n"
                    + "两段式（若采用）：回踩买点先半仓，站上 ZG 补；破 MA5 减半，跌破止损位或日线 ZD 清");
        } else if (zd > 0 && price > zd) {
            double entry = sup0 > zd ? sup0 : price;
            double riskPct = (entry - zd) / price * 100;
            double pos1 = Math.min(30.0, 1.0 / riskPct * 100.0);
            double pos2 = Math.min(50.0, 2.0 / riskPct * 100.0);
            body("止损位未算出，暂按中枢下沿 ZD 计风险（结构失效口径，非机械止损）\n"
                    + "换算：止损距 " + String.format("%.2f%%", riskPct) + "，每 1% 账户风险对应约 "
                    + String.format("%.0f%%", pos1) + " 仓位；能忍 2% 就是 " + String.format("%.0f%%", pos2)
                    + "。用不用、用多少，自己定");
        } else {
            body("止损位与中枢都没算出来，不给仓位口径：先等结构修复");
        }


        // 观察区轨迹：存进观察区后每天记下的价与状态（看它是怎么一步步破掉的）
        String sh = Store.scanHist(this, code);
        if (!sh.trim().isEmpty()) {
            java.util.List<Double> pv = new java.util.ArrayList<Double>();
            StringBuilder desc = new StringBuilder();
            for (String ln : sh.split("\n")) {
                ln = ln.trim();
                if (ln.isEmpty()) continue;
                String[] q = ln.split("\\|", -1);
                if (q.length < 3) continue;
                double v0 = 0;
                try { v0 = Double.parseDouble(q[1]); } catch (Exception ignore) { }
                if (v0 <= 0) continue;
                pv.add(Double.valueOf(v0));
                if (desc.length() > 0) desc.append(" ／ ");
                desc.append(q[0].length() >= 10 ? q[0].substring(5) : q[0]).append(" ").append(Fmt.fmt(v0, 2)).append(q[2]);
            }
            if (pv.size() >= 2) {
                cuts[nc++] = root.getChildCount();
                cardTitle("观察区轨迹（每天记的价与状态）", Palette.CODE);
                LinearLayout tb2 = panel();
                TextView tt = Ui.t(this, Ui.TS_MICRO, Palette.TXT2);
                tt.setText(Tint.of(desc.toString()));
                tb2.addView(tt);
                double[] arr2 = new double[pv.size()];
                for (int i = 0; i < arr2.length; i++) arr2[i] = pv.get(i).doubleValue();
                ZDChart cc = new ZDChart(this, arr2);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
                lp2.topMargin = dp(3);
                cc.setLayoutParams(lp2);
                tb2.addView(cc);
                TextView tz = new TextView(this);
                double f0 = arr2[0], fn = arr2[arr2.length - 1];
                // 11.10.2 规范 R1：两个价给中性色，只有变化幅度带红绿；无基准时写 -- 且不染色
                android.text.SpannableStringBuilder zb = new android.text.SpannableStringBuilder();
                Ui.sg(zb, "存进来时 ", Palette.TXT5);
                Ui.sg(zb, Fmt.fmt(f0, 2), Palette.TXT1);
                Ui.sg(zb, " → 现在 ", Palette.TXT5);
                Ui.sg(zb, Fmt.fmt(fn, 2), Palette.TXT1);
                if (f0 > 0) {
                    Ui.sg(zb, "（", Palette.TXT5);
                    Ui.sg(zb, Fmt.fmt((fn / f0 - 1) * 100, 1) + "%", Num.c(fn - f0));
                    Ui.sg(zb, "）", Palette.TXT5);
                } else {
                    Ui.sg(zb, "（--）", Palette.TXT5);
                }
                tz.setText(zb);
                tz.setTextSize(Ui.TS_MICRO);
                tb2.addView(tz);
                root.addView(tb2);
            }
        }

        cuts[nc++] = root.getChildCount();   // 页尾（规则参考）不作卡片，只当分段终点
        head("规则参考（非投资建议）", Palette.TXT5, 11, true);
        // 8.39.2：卖点口径和【走】对齐——止损是唯一卖出线，ZD 只判结构；原来这里写的是「跌破中枢就清仓」，
        // 和同页「ZD 不作卖出线」直接打架
        body(rule(buy, o.optString("d")) + "\n"
                + "卖点：三卖/中枢下方/动能转弱＝不接、反弹减；失守 MA5 减半；跌破止损位即走（ZD 只判结构走坏）\n"
                + "数据时点 " + (upd.length() >= 16 ? upd.substring(5, 16) : "未标注（本次接口没回时间戳）") + "，公开接口可能延迟");
        sections(cuts, nc);
        promoteStruct();   // 9.1.3：结构位卡紧跟 K 线图
        ovBlock(code);      // T+1 三档对照（强榜留痕）：无对照数据则不挂区块
    }

    /**
     * 8.40.2：详情页六块各包一张卡、标题行点击单独折叠。
     * 8.40.1 是「一刀切」——点一次后四块一起开合，读完环境想收起时会把消息面也带走；
     * 这里改成按项折叠，默认前两块（这只票怎么做 / 缠论结构位）展开、后四块收起，首屏还是一屏。
     * 实现仍用「子视图索引范围」：从最后一段往前把 [cuts[s], cuts[s+1]) 移进容器，
     * 各块内部渲染一行没改（render 是单一大方法，逐块改内部容易漏）。
     */
    void sections(int[] cuts, int nc) {
        if (nc < 2) return;
        int secN = nc - 1;                       // 最后一段是页尾（规则参考），不包卡
        for (int s = secN - 1; s >= 0; s--) {
            int from = cuts[s];
            int to = Math.min(cuts[s + 1], root.getChildCount());
            if (to - from < 1) continue;         // 这一段没有视图（比如没进过观察区，没有轨迹块）
            // 9.8.0：诊断段默认收起——副标题已经给了一句摘要，展开是自愿动作
            View fv = root.getChildAt(from);
            boolean op = s < 2 && !(fv != null && "sec_diag".equals(String.valueOf(fv.getTag())));
            packSection(from, to, op);
        }
    }

    /** 把 root 的 [from,to) 整段搬进一张卡：左侧色条取该块标题色，标题右端 ▾/▸ 单独折叠 */
    void packSection(int from, int to, boolean open) {
        final int cnt = to - from;
        List<View> kids = new java.util.ArrayList<View>();
        for (int i = 0; i < cnt; i++) kids.add(root.getChildAt(from + i));
        root.removeViews(from, cnt);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.R_CARD);
        g.setColor(Palette.CARD2);              // 比页面底色浅一层：块与块靠「一张卡」分开
        g.setStroke(dp(1), Palette.LINE);
        card.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        card.setLayoutParams(lp);

        TextView title = kids.get(0) instanceof TextView ? (TextView) kids.get(0) : null;
        int accent = title == null ? Palette.ACCENT : title.getCurrentTextColor();
        View bar = new View(this);
        bar.setBackgroundColor(accent);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                dp(3), LinearLayout.LayoutParams.MATCH_PARENT);
        blp.topMargin = dp(9);
        blp.bottomMargin = dp(9);
        card.addView(bar, blp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(9), 0, dp(9), dp(8));
        card.addView(col, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        for (int i = 0; i < kids.size(); i++) col.addView(kids.get(i));

        if (title != null) {
            final TextView t2 = title;
            Object tgKey = t2.getTag();
            if (tgKey != null) secTitle.put(String.valueOf(tgKey), t2);   // 11.8.2：锚点跳转要靠它自动展开
            final String base = t2.getText().toString();
            // 9.7.5：副标题不算正文——收起时它是唯一的说明，必须留着
            View subTmp = null;
            final List<View> bv = new java.util.ArrayList<View>();
            for (View c : kids.subList(1, kids.size())) {
                String tg = String.valueOf(c.getTag());
                if (tg.startsWith("cardsub")) subTmp = c; else bv.add(c);
            }
            final View subV = subTmp;
            final boolean[] st = new boolean[]{open};
            t2.setPadding(0, dp(10), dp(4), dp(4));
            t2.setText(base + (open ? "   ▾" : "   ▸"));
            for (View v : bv) v.setVisibility(open ? View.VISIBLE : View.GONE);
            if (subV != null) subV.setVisibility(open ? View.GONE : View.VISIBLE);
            t2.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    st[0] = !st[0];
                    for (View c : bv) c.setVisibility(st[0] ? View.VISIBLE : View.GONE);
                    if (subV != null) subV.setVisibility(st[0] ? View.GONE : View.VISIBLE);
                    t2.setText(base + (st[0] ? "   ▾" : "   ▸"));
                }
            });
        }
        root.addView(card, from);
    }

    /** 一键把这只票的快照存进扫描观察区，之后只看“扫出后走没走出来” */
    void showScanSave(final JSONObject o) {
        final TextView tv = new TextView(this);
        tv.setText("存入扫描观察区（记下今天的价位，之后对比着看）›");
        tv.setTextSize(Ui.TS_MICRO);
        tv.setTextColor(Palette.CODE);
        tv.setPadding(0, dp(4), 0, dp(2));
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                double sup0 = 0, res0 = 0;
                JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
                if (su != null && su.length() > 0) sup0 = su.optDouble(0);
                if (re != null && re.length() > 0) res0 = re.optDouble(0);
                Store.scanAdd(StDetailActivity.this, code, o.optString("name"), o.optDouble("price"),
                        o.optString("buy"), o.optDouble("zd"), o.optDouble("zg"), sup0, res0);
                tv.setText("已存入观察区（共 " + Store.scanCount(StDetailActivity.this) + " 只）›");
                tv.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点/状态不用跌色
            }
        });
        root.addView(tv);
        // 15（P2）：三种「没有」长一个样，用户没法判断要不要重取——页尾给一行对照，只此一处
        TextView lg = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        lg.setText("读法：-- 本次无值（不适用或未取到）  ｜  缺 接口失败，可点刷新再取  ｜  0.00 真实为零");
        lg.setPadding(0, dp(6), 0, 0);
        root.addView(lg);
    }

    /** 自己的备注（一句话逻辑），点一下可编辑 */
    void showNote() {
        final TextView n = new TextView(this);
        final TextView[] holder = new TextView[]{n};
        String v = Store.note(this, code);
        n.setText(v.isEmpty() ? "备注：点这里写一句自己的逻辑" : "备注：" + v);
        n.setTextSize(Ui.TS_BODY);
        n.setTextColor(v.isEmpty() ? Palette.CODE : Palette.KEY);
        n.setPadding(0, dp(4), 0, dp(2));
        n.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final EditText et = new EditText(StDetailActivity.this);
                et.setText(Store.note(StDetailActivity.this, code));
                et.setHint("例如：三买回踩确认，破21.93走");
                new AlertDialog.Builder(StDetailActivity.this)
                        .setTitle("备注")
                        .setView(et)
                        .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                String sv = et.getText().toString().trim();
                                Store.setNote(StDetailActivity.this, code, sv);
                                holder[0].setText(sv.isEmpty() ? "备注：点这里写一句自己的逻辑" : "备注：" + sv);
                                holder[0].setTextColor(sv.isEmpty() ? Palette.CODE : Palette.KEY);
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(n);
    }

    /** 日线结构位变动说明：让“为什么几天不变”一眼看明白 */
    String zdHint(double old, double now) {
        if (old > 0 && Math.abs(now - old) >= 0.005) {
            return "上次 " + Fmt.fmt(old, 2) + " → 现在 " + Fmt.fmt(now, 2)
                    + (now > old ? "（上移，结构转强）" : "（下移，结构转弱）");
        }
        return "未变：日线用 6% 摆动阈值，要出现新的 6% 转折才移动（不是每天变）";
    }

    /** 大字结构位一行：标签 / 数值 / 距现价 / 说明 */
    void levelRow(LinearLayout p, String label, double v, int color, double price, String note) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(3), 0, dp(3));

        TextView lb = Ui.t(this, Ui.TS_BODY, Palette.CODE);
        lb.setText(label);
        lb.setLayoutParams(new LinearLayout.LayoutParams(dp(112), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(lb);

        TextView vv = Ui.t(this, Ui.TS_H1, color);
        vv.setText(Fmt.fmt(v, 2));
        vv.setTypeface(null, Typeface.BOLD);
        vv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(vv);

        TextView dv = Ui.t(this, Ui.TS_MICRO, color);
        dv.setText(pc(v, price));
        dv.setGravity(Gravity.RIGHT);
        dv.setLayoutParams(new LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(dv);
        p.addView(r);

        if (note != null && !note.isEmpty()) {
            TextView nt = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
            nt.setText("      " + note);
            nt.setPadding(dp(112), 0, 0, dp(3));
            p.addView(nt);
        }
    }

    void kv(LinearLayout p, String k, String v, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(2), 0, dp(2));
        TextView kk = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
        kk.setText(k);
        kk.setLayoutParams(new LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(kk);
        TextView vv = Ui.t(this, Ui.TS_BODY, color);
        vv.setText(v);
        vv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(vv);
        p.addView(r);
    }

    /** 结构表表头（8.9.2） */
    LinearLayout levelHeader() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, 0, 0, dp(2));
        r.addView(cellTxt("周期", Palette.TXT5, 0.7f));
        r.addView(cellTxt("笔向", Palette.TXT5, 1.0f));
        r.addView(cellTxt("中枢 ZG / ZD", Palette.TXT5, 1.35f));
        r.addView(cellTxt("买卖点", Palette.TXT5, 1.55f));
        return r;
    }

    /** 结构表一行（8.9.2）：周期 / 笔向 / 中枢 / 买卖点，三个周期同构，摊平才看得出一致性 */
    LinearLayout levelRow(String lv, int color, String dir, String zs, String bs) {
        // 11.5.10（D-10）：窄屏（<380dp）四列挤在一行会被折成三行再上省略号，
        // 「买 B1 · 卖 --」这类关键信息最先被吃掉。窄屏改成「两行两列」：
        // 第一行 级别 + 方向，第二行 中枢 + 买卖点（买卖点单独占宽，长句能完整落下）。
        boolean narrow = getResources().getConfiguration().screenWidthDp < 380;
        LinearLayout out = new LinearLayout(this);
        out.setOrientation(LinearLayout.VERTICAL);
        if (!narrow) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setPadding(0, dp(3), 0, dp(3));
            r.addView(cellTxt(lv, color, 0.7f));
            r.addView(cellTxt(dir, Palette.TXT2, 1.0f));
            r.addView(zsCell(zs, 1.35f));
            r.addView(cellTxt(bs, Palette.TXT4, 1.55f));
            out.addView(r);
            return out;
        }
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setPadding(0, dp(4), 0, 0);
        r1.addView(cellTxt(lv, color, 0.8f));
        r1.addView(cellTxt(dir, Palette.TXT2, 2.2f));
        out.addView(r1);
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setPadding(0, 0, 0, dp(4));
        r2.addView(zsCell(zs, 1.0f));
        r2.addView(cellTxt(bs, Palette.TXT4, 1.8f));
        out.addView(r2);
        return out;
    }

    /** 10.7.22：中枢这一格（ZG~ZD 两个价）单独放大加粗上蓝，作为一行的视觉锚点 */
    TextView zsCell(String zs, float w) {
        TextView zc = cellTxt(zs, zs != null && !zs.equals("--") ? Palette.ACCENT : Palette.TXT5, w);
        zc.setTextSize(Ui.TS_BODY);
        zc.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return zc;
    }

    TextView cellTxt(String t, int c, float w) {
        TextView v = Ui.t(this, Ui.TS_MICRO, c);
        v.setText(t == null || t.isEmpty() ? "--" : t);
        v.setSingleLine(false);
        v.setMaxLines(3);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w));
        return v;
    }

    /** 8.9.37：按周期绑定 K 线——中枢带用该周期的 ZG/ZD，止损仍是日线执行位 */
    void applyK(KChart kc, TextView leg, TextView oh, double[][] k, int n, int lvl,
                double zgD, double zdD, double zg60, double zd60, double zg30, double zd30,
                double zgw, double zdw, double stop, double zgw2, double zdw2, boolean wPart,
                double zgExt, double zdExt) {
        double zgv, zdv;
        if (lvl == 4) {
            // 8.40.5：1 分档的中枢现算，阈值/最小宽度与指数页同一套（当日 240 根实测成形）
            double[] z1 = Tech.minZS(k, IndexActivity.TH_1M, 3, IndexActivity.MINW_1M);
            zgv = z1[0]; zdv = z1[1];
        } else {
            zgv = lvl == 0 ? zgD : (lvl == 1 ? zg60 : (lvl == 2 ? zg30 : zgw));
            zdv = lvl == 0 ? zdD : (lvl == 1 ? zd60 : (lvl == 2 ? zd30 : zdw));
        }
        // 周线/1 分不画止损与失效线：那是日线执行位，塞进分钟图只会把蜡烛压扁
        kc.times = lvl == 4 ? kt1 : null;
        kc.setFilled(lvl == 4 ? kf1 : null);
        kc.bindFull(k, n, zgv, zdv, lvl >= 3 ? 0 : stop, lvl >= 3 ? 0 : zdv);
        // 9.10.13：30/60 分也画笔线——顶点在本地按当前 K 数组现算，索引与图同源，不会错位。
        // 周线/1 分仍不画：周线笔数太少，1 分是当日拼的，画上去只是噪声。
        if (lvl == 0) {
            kc.bindBi(biPtsStr, buyStr);
        } else if (lvl == 1 || lvl == 2) {
            kc.bindBi(Data.bpsOfK(k), null);   // 分钟级不贴买点标签：该周期买卖点看「结构表」，不靠图上的 B1/B2
        } else {
            kc.bindBi(null, null);
        }
        kc.unit = lvl == 3 ? "周" : "";
        kc.maExtra = lvl == 3 ? 10 : 0;
        kc.partial = lvl == 3 && wPart;
        String lv = lvl == 0 ? (n >= 120 ? "日线 120 根" : "日线 60 根")
                : (lvl == 1 ? "60 分 80 根" : (lvl == 2 ? "30 分 80 根"
                : (lvl == 4 ? "1 分 " + n + " 根（当日）" : "周线 120 根")));
        CharSequence m = kc.maNow();
        // 10.7.20：整行改 Spannable，均线段落保留自己的颜色（原来是 String 拼接，颜色信息活不下来）
        android.text.SpannableStringBuilder lg = new android.text.SpannableStringBuilder(lv);
        if (m != null && m.length() > 0) lg.append(" · ").append(m);
        // 10.7.24 曾把中枢塞进图例行做加粗放大，实测仍是一句话的尾巴；10.7.29 改为图例下面独立一行。
        // 10.7.29：中枢改成图例下面独立一行（见 kHub），这里不再往注脚里塞
        String lvName = lvl == 0 ? "日线" : (lvl == 1 ? "60 分" : (lvl == 2 ? "30 分" : (lvl == 3 ? "周线" : "1 分")));
        if (kHub != null) {
            if (zgv > 0 && zdv > 0) {
                kHub.setText(lvName + "中枢 " + Fmt.fmt(zdv, 2) + " ~ " + Fmt.fmt(zgv, 2));
                kHub.setTextColor(Palette.ACCENT);
                kHub.setTypeface(null, android.graphics.Typeface.BOLD);
            } else {
                kHub.setText(lvName + "中枢未成形");
                kHub.setTextColor(Palette.TXT5);
                kHub.setTypeface(null, android.graphics.Typeface.NORMAL);
            }
        }
        if (lvl == 4 && kf1 != null) {
            int fc = 0;
            for (boolean b : kf1) if (b) fc++;   // 8.40.6：补出来的分钟数明说
            if (fc > 0) lg.append(" · 补 ").append(String.valueOf(fc)).append(" 分钟");
        }
        if (lvl == 3 && zgw2 > 0 && zdw2 > 0) {
            double d = Math.max(Math.abs(zgw2 - zgw), Math.abs(zdw2 - zdw)) / Math.max(zgw, 1e-6);
            if (d > 0.02) lg.append("（末笔延展 → ").append(Fmt.fmt(zdw2, 2)).append("~").append(Fmt.fmt(zgw2, 2)).append("）");
        } else if (lvl == 0 && zgExt > 0 && zdExt > 0) {
            // 日线：带子画「已确认」，图例补「延展」，两者差多少一眼可见（以前只有延展，数字每天漂）
            double d = Math.max(Math.abs(zgExt - zgv), Math.abs(zdExt - zdv)) / Math.max(zgv, 1e-6);
            if (d > 0.015) lg.append("（末笔延展 → ").append(Fmt.fmt(zdExt, 2)).append("~").append(Fmt.fmt(zgExt, 2)).append("）");
        }
        leg.setText(lg);
        oh.setText(kc.ohlcTxt());

    }

    /**
     * 8.9.52：周线中枢。
     * 8.9.55：笔改严格笔（Data.biStrict：包含合并 + 顶底分型 + 最小间隔 4 根），不再用 2.2×周振幅的阈值。
     * 8.9.54：返回 {主 zg, 主 zd, 延展 zg, 延展 zd}。
     * 主口径只用已确认笔（zigzag 最后一点是当前极值、没有被反向走势确认，用它算中枢边界会随价格漂，
     * 实测上证差 1.4%、广立微 19%、中金黄金 35%、东方日升 76%）。
     */
    static double[] weekZS(double[][] k) {
        try {
            // 8.9.55：周线改严格笔（包含处理 + 顶底分型 + 最小间隔 4 根）
            List<double[]> p = Tech.biStrict(k[1], k[2], 4);
            if (p == null || p.size() < 4) return new double[]{0, 0, 0, 0};
            double px = k[3][k[3].length - 1];
            double[] a = wBand(p, px);
            List<double[]> q = p.size() >= 5 ? p.subList(0, p.size() - 1) : p;
            double[] b = wBand(q, px);
            return new double[]{b[0], b[1], a[0], a[1]};
        } catch (Throwable e) { return new double[]{0, 0, 0, 0}; }
    }

    /** 最后 4 个笔点的重叠区，宽度不足 2% 视为未成形 */
    static double[] wBand(List<double[]> p, double px) {
        if (p == null || p.size() < 4) return new double[]{0, 0};
        double[] q0 = p.get(p.size() - 4), q1 = p.get(p.size() - 3),
                 q2 = p.get(p.size() - 2), q3 = p.get(p.size() - 1);
        double zd = Math.max(Math.min(q0[2], q1[2]), Math.max(Math.min(q1[2], q2[2]), Math.min(q2[2], q3[2])));
        double zg = Math.min(Math.max(q0[2], q1[2]), Math.min(Math.max(q1[2], q2[2]), Math.max(q2[2], q3[2])));
        if (zg <= zd || (zg - zd) / (px <= 0 ? 1 : px) < 0.02) return new double[]{0, 0};
        return new double[]{Tech.round2(zg), Tech.round2(zd)};
    }

    /** 8.9.35：K 线周期/根数切换胶囊 */
    TextView kchip(String t, boolean on) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(Ui.TS_NOTE);
        tv.setPadding(dp(10), dp(3), dp(10), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        setChip(tv, on);
        return tv;
    }

    void setChip(TextView tv, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(6));
        g.setColor(on ? Palette.ACCENT_20 : Palette.WHITE_7);
        g.setStroke(dp(1), on ? Palette.ACCENT_53 : Palette.WHITE_16);
        tv.setBackground(g);
        tv.setTextColor(on ? Palette.ACCENT : Palette.CODE);
    }

    /** 8.9.34：2 列依据格——每格固定「2 字标签 / 值」，扫左列就能定位，不用读句子 */
    void grid2(String[] labels, String[] vals, int[] cols) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(5);
        box.setLayoutParams(blp);
        for (int i = 0; i < labels.length; i += 2) {
            LinearLayout rr = new LinearLayout(this);
            rr.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = i; k < i + 2; k++) {
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setPadding(dp(9), dp(6), dp(9), dp(6));
                GradientDrawable g = new GradientDrawable();
                g.setColor(Palette.CELL);
                g.setCornerRadius(dp(7));
                g.setStroke(dp(1), Palette.CELL_LINE);
                cell.setBackground(g);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                clp.rightMargin = dp(5);
                clp.topMargin = dp(4);
                cell.setLayoutParams(clp);
                if (k < labels.length) {
                    TextView lb = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
                    lb.setText(labels[k]);
                    cell.addView(lb);
                    TextView vv = Ui.t(this, Ui.TS_TITLE2, cols[k]);
                    vv.setText(vals[k]);
                    vv.setTypeface(null, Typeface.BOLD);
                    vv.setMaxLines(2);
                    cell.addView(vv);
                }
                rr.addView(cell);
            }
            box.addView(rr);
        }
        (sink != null ? sink : root).addView(box);
    }

    /** 11.11.0：龙虎榜席位卡。金额走中性色，只有涨跌幅带红绿（11.10.2 规范 R5）。 */
    void buildLhb(final Lhb.F f) {
        LinearLayout box = panel();

        // 11.16.0：席位画像原来只有资金观察页会 load，直接进详情页是空的，所有席位都退化成
        // 「名字 + 净额」。这里补一次（Seat.load 幂等，已加载就直接返回）。
        Seat.load(this);

        // 11.16.0：日期写进正文。榜单与画像都是 T 日盘后口径，不能让人当实时；
        // cardTitle 的副标题在展开后会被隐藏，挂那儿等于没写。
        android.text.SpannableStringBuilder sday = new android.text.SpannableStringBuilder();
        Ui.sg(sday, Lhb.date() + " 盘后", Palette.TXT4);
        if (Seat.ok() && !Seat.date().isEmpty()) {
            boolean lag = !Seat.date().equals(Lhb.date());
            Ui.sg(sday, "　·　席位画像 " + Seat.date(), lag ? Palette.WARN : Palette.TXT5);
            if (lag) Ui.sg(sday, "（滞后）", Palette.WARN);
        }
        TextView dayTv = new TextView(this);
        dayTv.setText(sday);
        dayTv.setTextSize(Ui.TS_MICRO);
        dayTv.setPadding(0, dp(2), 0, dp(1));
        box.addView(dayTv);

        TextView vd = Ui.t(this, Ui.TS_BODY, Palette.TXT1);
        vd.setText(Lhb.verdict(f));
        vd.setTypeface(null, Typeface.BOLD);
        box.addView(vd);

        // 11.15.0：卡头给结构位，免得为了看「几板、什么板块、离 MA20 多远」再退回列表。
        // 连板与板块是量不是涨跌，不用红绿（R5）。
        android.text.SpannableStringBuilder sh = new android.text.SpannableStringBuilder();
        boolean any = false;
        if (f.lb > 0) { Ui.sg(sh, f.lb + "板", Palette.KEY); any = true; }
        String bkm = Data.bkName(this, code);
        if (bkm != null && bkm.length() > 0) {
            Ui.sg(sh, (any ? "  ·  " : "") + bkm, Palette.TXT4);
            any = true;
        }
        if (!Double.isNaN(f.m20)) {
            Ui.sg(sh, (any ? "  ·  " : "") + "MA20 ", Palette.TXT5);
            Ui.sg(sh, Num.pct(f.m20), f.m20 >= 0 ? Palette.ACCENT : Palette.TXT4);
            any = true;
        }
        if (any) {
            TextView th = new TextView(this);
            th.setText(sh);
            th.setTextSize(Ui.TS_MICRO);
            th.setPadding(0, dp(3), 0, 0);
            box.addView(th);
        }

        int negBuy = 0;
        for (int i = 0; i < f.b.size(); i++) if (f.b.get(i).v < 0) negBuy++;
        android.text.SpannableStringBuilder s1 = new android.text.SpannableStringBuilder();
        Ui.sg(s1, "买五 ", Palette.TXT5);
        Ui.sg(s1, "机构 " + Num.amtSigned(f.org / 1e4), Palette.TXT1);
        if (f.orgn > 0) Ui.sg(s1, " " + f.orgn + "家", Palette.TXT5);
        Ui.sg(s1, "  北向 " + Num.amtSigned(f.north / 1e4), Palette.TXT1);
        if (f.northn > 0) Ui.sg(s1, " " + f.northn + "家", Palette.TXT5);
        Ui.sg(s1, "  营业部 " + Num.amtSigned(f.brk / 1e4), Palette.TXT1);
        if (f.brkn > 0) Ui.sg(s1, " " + f.brkn + "家", Palette.TXT5);
        // 11.16.0：买五榜是「按买入额排序的前五」，里面可能混着净卖出——不点明的话，
        // 汇总的营业部净额和下面的明细加不起来，看着像算错。
        if (negBuy > 0) Ui.sg(s1, "　含 " + negBuy + " 笔净卖", Palette.WARN);
        TextView t1 = new TextView(this);
        t1.setText(s1);
        t1.setTextSize(Ui.TS_MICRO);
        t1.setPadding(0, dp(4), 0, 0);
        box.addView(t1);

        double sellOrg = f.orgs, sellBrk = f.brks, sellNorth = f.norths;
        android.text.SpannableStringBuilder s2 = new android.text.SpannableStringBuilder();
        Ui.sg(s2, "卖五 ", Palette.TXT5);
        if (sellOrg != 0) Ui.sg(s2, "机构 " + Num.amtSigned(sellOrg / 1e4) + "  ", Palette.TXT1);
        if (sellNorth != 0) Ui.sg(s2, "北向 " + Num.amtSigned(sellNorth / 1e4) + "  ", Palette.TXT1);
        if (sellBrk != 0) Ui.sg(s2, "营业部 " + Num.amtSigned(sellBrk / 1e4), Palette.TXT1);
        if (sellOrg == 0 && sellNorth == 0 && sellBrk == 0) Ui.sg(s2, "无净卖出", Palette.TXT5);
        TextView t2 = new TextView(this);
        t2.setText(s2);
        t2.setTextSize(Ui.TS_MICRO);
        t2.setPadding(0, dp(2), 0, 0);
        box.addView(t2);

        android.text.SpannableStringBuilder s3 = new android.text.SpannableStringBuilder();
        // 占比不是涨跌，不带正负号（R5）
        if (f.top1 >= 0) Ui.sg(s3, "单席占 " + Num.pct(f.top1 * 100, 0).replace("+", "") + "　", Palette.TXT2);
        if (!Double.isNaN(f.prob))
            Ui.sg(s3, "买五3日胜率 " + Fmt.fmt(f.prob, 1) + "%", Palette.TXT5);
        TextView t3 = new TextView(this);
        t3.setText(s3);
        t3.setTextSize(Ui.TS_MICRO);
        t3.setPadding(0, dp(2), 0, 0);
        box.addView(t3);

        // 11.16.0：买卖对照。原来只遍历 f.b，卖侧明细一条没上屏——而 75/76 只上榜票的卖侧
        // 都有 4~5 条明细躺在 lhb.json 里。同一席位两边都出现时合并成一行，净额直接可见，
        // 不必让人自己拿买五减卖五。
        final java.util.LinkedHashMap<String, double[]> jm = new java.util.LinkedHashMap<String, double[]>();
        final java.util.LinkedHashMap<String, String> jk = new java.util.LinkedHashMap<String, String>();
        for (int i = 0; i < f.b.size(); i++) {
            Lhb.S x = f.b.get(i);
            jm.put(x.n, new double[]{x.v, 0});
            jk.put(x.n, x.k);
        }
        for (int i = 0; i < f.s.size(); i++) {
            Lhb.S x = f.s.get(i);
            double[] cur = jm.get(x.n);
            if (cur != null) cur[1] = x.v;
            else {
                jm.put(x.n, new double[]{0, x.v});
                jk.put(x.n, x.k);
            }
        }
        java.util.ArrayList<String> ks = new java.util.ArrayList<String>(jm.keySet());
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                double[] pa = jm.get(a), pb = jm.get(b);
                double wa = Math.max(Math.abs(pa[0]), Math.abs(pa[1]));
                double wb = Math.max(Math.abs(pb[0]), Math.abs(pb[1]));
                return Double.compare(wb, wa);
            }
        });

        TextView hd = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        hd.setText("买卖对照　（同席位两边都出现时合并成一行）");
        hd.setPadding(0, dp(7), 0, dp(1));
        box.addView(hd);

        LinearLayout hrow = new LinearLayout(this);
        hrow.setOrientation(LinearLayout.HORIZONTAL);
        TextView h0 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        h0.setText("席位");
        h0.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hrow.addView(h0);
        TextView h1 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        h1.setText("买");
        h1.setGravity(Gravity.RIGHT);
        h1.setLayoutParams(new LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT));
        hrow.addView(h1);
        TextView h2 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        h2.setText("卖");
        h2.setGravity(Gravity.RIGHT);
        h2.setLayoutParams(new LinearLayout.LayoutParams(dp(62), LinearLayout.LayoutParams.WRAP_CONTENT));
        hrow.addView(h2);
        box.addView(hrow);

        for (int i = 0; i < ks.size(); i++) {
            String nmx = ks.get(i);
            double[] v = jm.get(nmx);
            box.addView(pairRow(nmx, jk.get(nmx), v[0], v[1]));
        }

        // 11.15.0：这只票最近几个交易日被上榜做了几次。单日榜单看不出持续性，10 日才看得出。
        Money.F mf = Money.byCode(code);
        if (mf != null) {
            Money.F w5 = Money.win(mf, 5);
            android.text.SpannableStringBuilder sl = new android.text.SpannableStringBuilder();
            Ui.sg(sl, "近 ", Palette.TXT5);
            if (w5 != null) {
                Ui.sg(sl, "5 日上榜 " + w5.n + " 次 · 净 ", Palette.TXT4);
                Ui.sg(sl, Num.amtSigned(w5.net / 1e4), Num.c(w5.net));
                Ui.sg(sl, "  ·  买 " + w5.din + " 天卖 " + w5.dout + " 天", Palette.TXT4);
            } else {
                Ui.sg(sl, "5 日只上榜这 1 次", Palette.TXT4);
            }
            TextView tl = new TextView(this);
            tl.setText(sl);
            tl.setTextSize(Ui.TS_MICRO);
            tl.setPadding(0, dp(5), 0, 0);
            box.addView(tl);
        }

        TextView go = Ui.t(this, Ui.TS_MICRO, Palette.ACCENT);
        go.setText("看当日全部上榜票与近 5 日资金 ›");
        go.setPadding(0, dp(4), 0, 0);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(Router.lhb(StDetailActivity.this));
                } catch (Throwable e) { }
            }
        });
        box.addView(go);

        TextView note = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        note.setText("席位名来自交易所披露；「游资/大户」是营业部的合并口径，不指认具体主体。"
                + "散户与私募无席位，判不出。手法、次日、超额都是该席位的历史统计，不是本票胜率。");
        note.setPadding(0, dp(5), 0, 0);
        box.addView(note);

        (sink != null ? sink : root).addView(box);
    }

    /** 11.16.0：买卖对照行。买、卖两列固定宽度右对齐，同席位两边合并成一行；
     *  第二行必须交代这个席位「是什么、靠不靠谱」，三种情况都不许留白。 */
    LinearLayout pairRow(String name, String kind, double buy, double sell) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, dp(3), 0, 0);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);

        TextView n = Ui.t(this, Ui.TS_MICRO, Palette.TXT2);
        n.setText(name == null ? "" : name);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        n.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(n);

        TextView b = Ui.t(this, Ui.TS_MICRO, buy == 0 ? Palette.TXT5 : Palette.TXT1);
        b.setText(buy == 0 ? "--" : Num.amtSigned(buy / 1e4));
        b.setGravity(Gravity.RIGHT);
        b.setSingleLine(true);
        b.setFontFeatureSettings("tnum");
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(b);

        TextView s = Ui.t(this, Ui.TS_MICRO, sell == 0 ? Palette.TXT5 : Palette.TXT4);
        s.setText(sell == 0 ? "--" : Num.amtSigned(sell / 1e4));
        s.setGravity(Gravity.RIGHT);
        s.setSingleLine(true);
        s.setFontFeatureSettings("tnum");
        s.setLayoutParams(new LinearLayout.LayoutParams(dp(62), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(s);

        outer.addView(r);

        CharSequence nt = seatNote(name, kind, buy, sell);
        if (nt.length() > 0) {
            TextView t2 = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            t2.setText(nt);
            outer.addView(t2);
        }
        return outer;
    }

    /** 席位说明。三种情况都要说清楚：有画像 / 没画像 / 通道席位。
     *  分段染色：手法与次数中性色，次日才用涨跌色，不整行一个色。 */
    CharSequence seatNote(String name, String kind, double buy, double sell) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        if (buy != 0 && sell != 0) {
            Ui.sg(sb, "净 " + Num.amtSigned((buy + sell) / 1e4) + "　", Palette.TXT5);
        }
        if (Seat.channel(name)) {
            Ui.sg(sb, "通道席位 · 同日买卖来自不同客户，不贴手法", Palette.TXT5);
            return sb;
        }
        Seat.F sf = Seat.get(name);
        if (sf == null) {
            Ui.sg(sb, "上榜不足 " + Seat.minN() + " 次，不给画像", Palette.TXT5);
            return sb;
        }
        String lb = Seat.label(name);
        Ui.sg(sb, lb, Palette.TXT5);
        String nx = Seat.next(name);
        if (!"--".equals(nx)) Ui.sg(sb, " · " + nx, Num.c(sf.cl));
        if (!Double.isNaN(sf.ex)) Ui.sg(sb, " · 超额 " + Num.sig(sf.ex, 1) + "pp", Palette.TXT4);
        Ui.sg(sb, " · 上榜 " + sf.n + " 次", Palette.TXT5);
        // 该席位近 10 日在这只票上来了几次：单日榜单看不出持续性
        double[] s10 = Money.seat(name);
        if (s10 != null && s10[0] >= 2) {
            Ui.sg(sb, " · 10日 " + (int) s10[0] + " 次 " + Num.amtSigned(s10[1] / 1e4), Palette.TXT4);
        }
        return sb;
    }

    int _cardN = 0;   // 11.21.1：本次挂载已画的卡数（前四张做入场淡入）

    LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Palette.CARD2);
        g.setCornerRadius(dp(10));
        g.setStroke(dp(1), Palette.LINE);
        p.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        p.setLayoutParams(lp);
        // 11.21.1：入场淡入，与首页/板块页同一套节奏（前四张 0/60/120/180ms）。
        // 详情页有十来张卡，只做前四张——越往下越像「等它一张张亮」，反而慢。
        if (_cardN < 4) Dz.fadeIn(p, 60 * _cardN);
        _cardN++;
        return p;
    }

    /** 9.3.6：结构位卡的分段小标题（进场 / 离场） */
    void segLabel(LinearLayout box, String t, int col) {
        TextView v = Ui.t(this, Ui.TS_MICRO, col);
        v.setText(t);
        v.setPadding(0, dp(7), 0, dp(1));
        box.addView(v);
    }

    /** 9.3.6：一格两列铺开——从原 cells 循环体抽出，进场/离场两段共用 */
    void cellRows(LinearLayout box, java.util.List<Object[]> cells, double price) {
        for (int i = 0; i < cells.size(); i += 2) {
            LinearLayout rr = new LinearLayout(this);
            rr.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(4);
            rr.setLayoutParams(rlp);
            for (int k = i; k < i + 2; k++) {
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setPadding(dp(8), dp(5), dp(8), dp(5));
                GradientDrawable cg = new GradientDrawable();
                cg.setColor(Palette.CELL);
                cg.setCornerRadius(dp(6));
                cg.setStroke(dp(1), Palette.CELL_LINE);
                cell.setBackground(cg);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                clp.rightMargin = dp(5);
                cell.setLayoutParams(clp);
                if (k < cells.size()) {
                    Object[] cc = cells.get(k);
                    int col = ((Integer) cc[2]).intValue();
                    boolean brk = cc[4] != null && ((Boolean) cc[4]).booleanValue();
                    if (brk) {
                        cg.setColor(Palette.BREAK);
                        cg.setStroke(dp(1), Palette.BREAK_LINE);
                        cell.setBackground(cg);
                    }
                    TextView lb = Ui.t(this, Ui.TS_BODY, Palette.CODE);
                    lb.setText(String.valueOf(cc[0]));
                    cell.addView(lb);
                    LinearLayout lr = new LinearLayout(this);
                    lr.setOrientation(LinearLayout.HORIZONTAL);
                    lr.setGravity(Gravity.CENTER_VERTICAL);
                    TextView vv2 = Ui.t(this, Ui.TS_H1, col);
                    vv2.setText(Fmt.fmt(((Double) cc[1]).doubleValue(), 2));
                    vv2.setTypeface(null, Typeface.BOLD);
                    vv2.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                    TextView dv2 = Ui.t(this, Ui.TS_BODY, col);
                    dv2.setText(pc(((Double) cc[1]).doubleValue(), price));
                    dv2.setGravity(Gravity.RIGHT);
                    lr.addView(vv2);
                    lr.addView(dv2);
                    cell.addView(lr);
                    TextView nt2 = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
                    nt2.setText(String.valueOf(cc[3]));
                    cell.addView(nt2);
                }
                rr.addView(cell);
            }
            box.addView(rr);
        }
    }

    void cardTitle(String t, int color) { cardTitle(t, color, null); }

    /** 9.7.5（P0）：折叠卡的副标题——收起时留着，展开后自动让位给正文。
     *  原来结构卡、消息面卡收起后只剩一个标题条，第一眼像页面坏了。 */
    void cardTitle(String t, int color, String tag, String sub) {
        cardTitle(t, color, tag);
        if (sub == null || sub.trim().isEmpty()) return;
        TextView sv = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        sv.setText(sub.trim());
        sv.setPadding(0, dp(1), 0, dp(2));
        sv.setTag(tag == null ? "cardsub" : "cardsub:" + tag);
        (sink != null ? sink : root).addView(sv);
    }

    /**
     * 卡标题按语义分色（不是装饰）：金=动手、青=短线周期、棕=日线周期、蓝=状态/入口、紫=消息、灰=编号。
     * 五张卡必须两两不同色——同页出现两个同色标题，说明有一处语义没归位。
     */
    void cardTitle(String t, int color, String tag) {
        TextView tv = Ui.t(this, Ui.TS_BODY, color);
        tv.setText(Tint.of(t));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(12), 0, dp(2));
        if (tag != null) tv.setTag(tag);
        (sink != null ? sink : root).addView(tv);
    }

    /**
     * 9.1.3：把「缠论结构位」那张卡搬到 K 线图正下方。
     * 页面是单一大方法顺序 addView 建的，结构位卡用到的变量（zg/zd/止损/中枢）要到后半段才算出来，
     * 所以不能把代码挪前——只能建成卡之后再整张搬（sections() 折叠包装完再搬，避免打乱区间索引）。
     */
    void promoteStruct() {
        if (kEndMark == null) return;
        View tv = root.findViewWithTag("sec_struct");
        if (tv == null) return;
        View card = tv;
        while (card != null && card.getParent() != root) card = (View) card.getParent();
        if (card == null || card == kEndMark) return;
        root.removeView(card);
        int idx = root.indexOfChild(kEndMark);
        root.addView(card, idx + 1);
    }

    /**
     * 10.7.36：首屏三行定调。
     *
     * 原来首屏是「胶囊 → 现价 → K 线 → 判定卡」，一句话读法在折叠区，关键位在结构位卡里，
     * 要滚两三屏才知道「这只票到底该不该看」。这里先摆三行：一句话、关键位三个数、分档读法，
     * 后面每一块仍按自己的折叠卡走，点锚点直接跳过去。
     *
     * 只做版式：数值全部由 render() 回填，本方法不算任何东西。
     */
    void topVerdict() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(11), dp(7), dp(11), dp(7));
        c.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CARD, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(7);
        c.setLayoutParams(lp);

        ddL1 = ddLine(Palette.TXT2, 0);
        ddL2 = ddLine(Palette.TXT2, dp(2));
        ddL3 = ddLine(Palette.TXT4, dp(2));
        ddL1.setText("一句话｜取数中…");
        ddL2.setText("关键位｜--");
        ddL3.setText("读法｜--");
        c.addView(ddL1);
        c.addView(ddL2);
        c.addView(ddL3);

        // 锚点行：只跳转不新增内容，跳不过去也不报错（标签找不到就什么都不做）
        Flow jumps = new Flow(this);
        jumps.setPadding(0, dp(4), 0, 0);
        // 11.15.1：顺序改成跟页面往下滚的顺序一致（怎么做 → 诊断 → 结构位 → 资金观察 → 消息），
        // 原来是「结构位 诊断 消息」，和实际卡片次序对不上，第一个链接反而不是最上面那张卡。
        jumps.addView(ddJump("→ 怎么做", "sec_how"));
        jumps.addView(ddJump("→ 诊断", "sec_diag"));
        jumps.addView(ddJump("→ 结构位", "sec_struct"));
        // 11.15.2：改成页内锚点，直接滚到下面的「资金观察 · 席位性质」卡。
        // 11.15.1 跳的是独立的资金观察页，等于把人从这只票上带走；这张卡本来就在本页。
        // 只有今天确实上了榜（卡才会渲染）才给入口，没上榜不留死链。
        if (Lhb.ok() && Lhb.of(code) != null) jumps.addView(ddJump("→ 资金观察", "sec_lhb"));
        jumps.addView(ddJump("→ 消息", "sec_ann"));
        c.addView(jumps);
        root.addView(c);
    }

    TextView ddLine(int color, int topPad) {
        TextView t = Ui.t(this, Ui.TS_BODY, color);
        t.setLineSpacing(dp(2), 1f);
        if (topPad > 0) t.setPadding(0, topPad, 0, 0);
        return t;
    }

    TextView ddJump(final String label, final String tag) {
        TextView t = Ui.t(this, Ui.TS_MICRO, Palette.ACCENT);
        t.setText(label);
        t.setPadding(0, dp(2), dp(12), dp(2));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scrollToTag(tag); }
        });
        return t;
    }

    /** 滚到某个 block 的标题（tag 由 cardTitle 打在标题 TextView 上）；找不到就静默 */
    void scrollToTag(String tag) {
        if (scv == null) return;
        try {
            TextView tt = secTitle.get(tag);
            // 11.8.2：目标卡若是收起的，跳过去只看到标题条——先展开再滚
            if (tt != null && tt.getText().toString().indexOf("\u25b8") >= 0) tt.performClick();
            View v = root.findViewWithTag(tag);
            if (v == null) return;
            int y = 0;
            View c = v;
            while (c != null && c != root) { y += c.getTop(); c = (View) c.getParent(); }
            scv.smoothScrollTo(0, Math.max(0, y - dp(6)));
        } catch (Throwable ignore) { }
    }

    /** 近 5 日评分轨迹 */
    String scoreTrend() {
        String h = Store.histOf(this, code);
        if (h.isEmpty()) return "";
        String[] x = h.split("\\|");
        StringBuilder b = new StringBuilder("\n近5日评分 ");
        int from = Math.max(0, x.length - 5);
        for (int i = from; i < x.length; i++) {
            String[] p = x[i].split(",");
            if (p.length < 3) continue;
            if (i > from) b.append(" → ");
            b.append(p[0].length() >= 10 ? p[0].substring(5) : p[0]).append(" ").append(p[1]);
        }
        if (x.length >= 2) {
            try {
                int a = Integer.parseInt(x[from].split(",")[1]);
                int z = Integer.parseInt(x[x.length - 1].split(",")[1]);
                b.append(z > a ? "（抬升）" : z < a ? "（走弱）" : "（持平）");
            } catch (Exception ignore) { }
        }
        return b.toString();
    }

    String verdict(JSONObject o, String buy, String wt, String reso) {
        double price = o.optDouble("price"), zd = o.optDouble("zd"), ma20 = o.optDouble("ma20");
        int score = o.optInt("score"), emo = o.optInt("emo");
        String warn = o.optString("warn"), div = o.optString("div"), reso2 = o.optString("reso2");
        if (warn.contains("ST")) return "ST/退市风险标的，基本面不可控：直接回避，不做结构交易。";
        String sell = o.optString("sell");
        if ("三卖".equals(sell)) return "三卖：反抽没回到中枢、随后破 ZD 且失守 MA20，反弹到 ZD/MA20 就该减，不接飞刀。";
        if ("中枢下方".equals(sell)) return "已在中枢下方但还没出现反抽确认：只当结构走坏处理，不当中枢卖点，下沿下面不接。";
        if ("动能转弱".equals(sell)) return "动能转弱（不是背驰确认）：红柱缩小+价走弱，有仓减半，等回到 MA20 上方再说。";
        if (div.startsWith("顶背驰") && buy.contains("三买")) return "三买但已顶背驰：只减不加，冲压力位先落一半，破 MA20 清。";
        if ("周期不同向".equals(reso2)) return "日线有买点、30分已破位：两周期不同向，先减，等 30分站回 MA20 且不破 ZD 再补。";
        boolean broke = zd > 0 && price < zd;
        boolean belowMa = ma20 > 0 && price < ma20;
        if (broke) return "已跌破失效位 ZD，结构作废：不接、不加，等重新站回 ZD 且放量再看。";
        if (buy.contains("三买") && "共振".equals(reso)) return "三买 + 周线共振，趋势段：持有，回踩 ZG/MA20 不破可加，破 ZD 离场。";
        if (buy.contains("三买") && "逆势".equals(reso)) return "三买但周线逆势：只做反弹，轻仓、快进快出，冲卖点不过先减。";
        if (buy.contains("中枢上方")) return "价格在中枢上方但没有回抽确认：这不算三买，等回踩 ZG 不破再谈，追高不做。";
        if (buy.contains("二买")) return "二买（底部已抬高）：等放量站上最近一笔高点再加，跌回前一低点作废。";
        if (buy.contains("回升")) return "柱在回升但底部没抬高：不构成二买，只当反弹看，等回踩不破前低再说。";
        if (buy.contains("超跌")) return "超跌反弹（缺趋势与背驰确认，不是一买）：分批小仓、破近期低点或 ZD 止损，不追高。";
        if (buy.contains("背驰")) return "背驰预警 + " + (belowMa ? "已破 MA20：" : "未破 MA20：") + "反弹减、不新开仓，等柱缩短后再看。";
        if (belowMa) return "无买点且失守 MA20：空仓等结构修复（站回 MA20 + 柱抬）再介入。";
        if (score >= 55 && emo >= 55) return "无明确买点但趋势与情绪尚可：持有观察，等回踩 ZG/MA20 的确认。";
        return "结构未成形，只观察，不做主动加仓。";
    }

    /** 11.8.2：详情页消息面与板块页并轨。
     *  旧实现一次只取最新 1 条、把结果写进 prefs 后永不过期——第二天进来还是昨天那条，而且点不开。
     *  现在走 Data.annList（近 3 个交易日、带 art_code、进程内缓存），每条可点，在应用内读正文。
     *  「接口失败」与「真没有公告」必须分开说，别把取数失败说成没有消息。 */
    void loadAnn(final LinearLayout box, final TextView sub) {
        final TextView head = new TextView(this);
        head.setText("读取中…");
        head.setTextSize(Ui.TS_MICRO);
        head.setTextColor(Palette.TXT4);
        head.setLineSpacing(dp(2), 1f);
        box.addView(head);
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.List<String[]> l = null;
                try { l = Data.annList(StDetailActivity.this, code, 3); } catch (Throwable ignore) { }
                final java.util.List<String[]> fl = l;
                runOnUiThread(new Runnable() { @Override public void run() {
                    box.removeAllViews();
                    if (fl == null) {
                        head.setText("公告接口没取到（不等于没有公告）：点右上「↻ 刷新」");
                        head.setTextColor(Palette.WARN);
                        box.addView(head);
                        if (sub != null) sub.setText("接口失败");
                        return;
                    }
                    if (fl.isEmpty()) {
                        head.setText("近 3 个交易日无公告");
                        head.setTextColor(Palette.TXT4);
                        box.addView(head);
                        if (sub != null) sub.setText("近 3 个交易日无");
                        return;
                    }
                    int n = Math.min(fl.size(), 5);
                    head.setText("近 3 个交易日 " + fl.size() + " 条"
                            + (fl.size() > n ? "（列前 " + n + " 条）" : "")
                            + " ｜ 点一条读正文");
                    head.setTextColor(Palette.TXT4);
                    box.addView(head);
                    for (int i = 0; i < n; i++) box.addView(annRow(fl.get(i)));
                    if (sub != null) {
                        String d0 = fl.get(0)[0];
                        sub.setText((d0.length() >= 10 ? d0.substring(5) : d0) + " · " + fl.size() + " 条");
                    }
                } });
            }
        }).start();
    }

    View annRow(final String[] it) {
        final String day = it[0], title = it[1], art = it.length > 2 ? it[2] : "";
        final boolean risk = Data.annRisk(title);
        TextView t1 = Ui.t(this, Ui.TS_MICRO, risk ? Palette.WARN : Palette.TXT3);
        t1.setText((risk ? "⚠ " : "· ") + (day.length() >= 10 ? day.substring(5) : day) + "  " + title + "  \u203a");
        t1.setLineSpacing(dp(2), 1f);
        t1.setPadding(0, dp(2), 0, dp(2));
        t1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAnn(title, art); }
        });
        return t1;
    }

    static String annUrl(String c, String art) {
        return "https://data.eastmoney.com/notices/detail/" + c + "/" + art + ".html";
    }

    /** 应用内读公告正文：手机浏览器打开东财详情页常常只有导航，正文走接口直读，网页只作退路 */
    void showAnn(final String title, final String art) {
        final TextView body = new TextView(this);
        body.setTextSize(Ui.TS_BODY);
        body.setTextColor(Palette.TXT2);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(dp(14), dp(10), dp(14), dp(10));
        body.setText("正在取正文…");
        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sc)
                .setPositiveButton("原文网页", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (art == null || art.length() < 5) return;
                        try {
                            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(annUrl(code, art))));
                        } catch (Throwable ignore) { }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
        if (art == null || art.length() < 5) {
            body.setText("这条公告没有正文编号：「原文网页」跳不过去，只能回个股页看最新一条。");
            return;
        }
        new Thread(new Runnable() { @Override public void run() {
            String t = null;
            try { t = Data.annBody(StDetailActivity.this, art); } catch (Throwable ignore) { }
            final String ft = t;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (isFinishing()) return;
                body.setText(ft != null ? ft
                        : "正文没取到（接口没返回或网络不通）。\n点「原文网页」用浏览器打开。");
            } });
        } }).start();
    }

    String idxText() {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray ia = j.optJSONArray("idx");
            if (ia == null) return "--";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < ia.length(); i++) {
                JSONObject o = ia.getJSONObject(i);
                if (i > 0) b.append("  ");
                b.append(o.optString("name")).append(" ").append(Nz.pct(o, "chgp"));
            }
            return b.toString();
        } catch (Exception e) { return "--"; }
    }

    void head(String t, int color, int size, boolean bold) {
        TextView tv = Ui.t(this, size, color);
        tv.setText(Tint.of(t));
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(6), 0, dp(2));
        root.addView(tv);
    }

    /** 0.01% → 带符号百分比（详情页三口径用） */
    static String sgv(int v) {
        return Num.pct(v / 100.0);
    }

    /** 9.7.8（P3）：术语点一下才展开解释——正文里塞定义会把每屏都撑成教科书 */
    void tap(LinearLayout box, String t, String msg) {
        TextView tv = Ui.t(this, Ui.TS_MICRO, Palette.SUB);
        tv.setText(Tint.of(t));
        tv.setPadding(0, dp(4), 0, dp(2));
        tv.getPaint().setFlags(tv.getPaint().getFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(StDetailActivity.this)
                        .setTitle("术语")
                        .setMessage(msg)
                        .setPositiveButton("知道了", null).show();
            }
        });
        box.addView(tv);
    }

    /** 11.8.3：正文分区——左色条 + 语义小标题 + 正文。
     *  「这只票怎么做」原来四段【怎么买】【怎么卖】【跌破就走】【空间多大】全是同色同号的长句，
     *  读起来连成一片；这里复用板块页 secCard 的视觉语言，把每段的动作词提到行首、按语义分色。 */
    void seg(String tag, int color, String text) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(0, dp(7), 0, 0);
        View bar = new View(this);
        bar.setBackgroundColor(color);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(2), LinearLayout.LayoutParams.MATCH_PARENT);
        blp.topMargin = dp(1);
        blp.bottomMargin = dp(1);
        box.addView(bar, blp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(8), 0, 0, 0);
        TextView h = Ui.t(this, Ui.TS_MICRO, color);
        h.setText(tag);
        h.setTypeface(null, Typeface.BOLD);
        col.addView(h);
        TextView b = Ui.t(this, Ui.TS_BODY, Palette.TXT2);
        b.setText(Tint.of(text));
        b.setLineSpacing(dp(2), 1f);
        b.setPadding(0, dp(1), 0, 0);
        col.addView(b);
        box.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        (sink != null ? sink : root).addView(box);
    }

    /** 去掉正文自带的【xx】前缀——标题已经写在卡片小标题上，正文里不再重复一遍 */
    static String cutTag(String t) {
        if (t == null) return "";
        int i = t.indexOf("\u3011");
        return i >= 0 && t.startsWith("\u3010") ? t.substring(i + 1).trim() : t;
    }

    TextView body(String t) {
        TextView tv = Ui.t(this, Ui.TS_BODY, Palette.TXT2);
        tv.setText(Tint.of(t));
        tv.setLineSpacing(dp(2), 1f);
        tv.setPadding(0, dp(2), 0, 0);
        (sink != null ? sink : root).addView(tv);
        return tv;
    }

    /** 5 日 ZD 迷你折线 + 一行数值，判断中枢在上移还是下移 */
    void fillTrend(LinearLayout box, double[] zs) {
        int n = 0;
        for (double v : zs) if (v > 0) n++;
        if (n < 2) return;
        double[] v = new double[n];
        int j = 0;
        for (double x : zs) if (x > 0) v[j++] = x;
        double first = v[0], last = v[n - 1];
        double chg = first > 0 ? (last / first - 1) * 100 : 0;
        TextView t = new TextView(this);
        StringBuilder sb = new StringBuilder("ZD 近" + n + "个收盘日 ");
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(" → ");
            sb.append(Fmt.fmt(v[i], 2));
        }
        // 11.10.2：点位序列不再整串染涨跌色（Tint.of 已给数字亮白），涨跌只在尾部标一次
        if (v[0] > 0 && chg != 0) sb.append("  ").append(Num.pct(chg));
        t.setText(Tint.of(sb.toString()));
        t.setTextSize(Ui.TS_MICRO);
        box.addView(t);

        ZDChart cv2 = new ZDChart(this, v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(62));
        lp.topMargin = dp(3);
        cv2.setLayoutParams(lp);
        box.addView(cv2);
        TextView note = Ui.t(this, Ui.TS_BODY, Palette.CODE);
        note.setText((chg >= 0 ? "中枢在抬升：ZD 抬高 " + Fmt.fmt(chg, 1) + "%，回踩可以接"
                : "中枢在下移：ZD 走低 " + Fmt.fmt(chg, 1) + "%，支撑逐级失守，别越跌越买")
                + "（按已收盘日K算，不含今日盘中K）");
        box.addView(note);
    }

    /** 8.9.34/8.9.35：日 K 迷你图——支持 60 / 120 根切换、密度自适应、MA5/MA20/MA120。
     *  只回答“现在在什么位置”，不做缩放手势，避免和上下滚动打架。 */
    /** 小胶囊：状态/买点/周期，一行排开不占两行 */
    TextView tag(String t, int c) {
        TextView tv = Ui.t(this, Ui.TS_BODY, c);
        tv.setText(Tint.of(t));
        GradientDrawable g = new GradientDrawable();
        g.setColor((c & 0x00FFFFFF) | 0x2A000000);
        g.setCornerRadius(dp(6));
        g.setStroke(dp(1), (c & 0x00FFFFFF) | 0x44000000);
        tv.setBackground(g);
        tv.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(5);
        tv.setLayoutParams(lp);
        return tv;
    }

    /** X1 四维倾向（附录 D.1）：板块热度 × 资金净额 × 承接档 × 妖股分层；只回显原值与取值日期，不出黑盒总分、非综合评级。 */
    static final class X1Dim {
        final String name, val, date, tag;
        X1Dim(String n, String v, String d, String t) { name = n; val = v; date = d; tag = t; }
    }

    private int x1Color(String tag) {
        if ("up".equals(tag)) return Palette.KEY;
        if ("dn".equals(tag)) return Palette.STOP;
        if ("na".equals(tag)) return Palette.TXT5;
        return Palette.TXT4;
    }

    private String x1TagText(String tag) {
        if ("up".equals(tag)) return "偏强";
        if ("dn".equals(tag)) return "偏弱";
        if ("na".equals(tag)) return "缺数";
        return "中性";
    }

    private String x1Day(String d) {
        if (d == null || d.length() != 8) return d == null ? "" : d;
        return d.substring(4, 6) + "-" + d.substring(6, 8);
    }

    void renderX1(LinearLayout root, JSONObject o) {
        String ind = o == null ? "" : o.optString("ind", "");
        String c = code;
        java.util.List<X1Dim> dims = new java.util.ArrayList<X1Dim>();

        // ① 板块热度：所属板块均幅 m1、上涨占比 up
        BoardHot.B b = BoardHot.byName(ind);
        if (b == null) {
            dims.add(new X1Dim("板块", "—", "", "na"));
        } else {
            String t = (b.m1 >= 0 && b.up >= 50) ? "up" : (b.m1 <= 0 && b.up < 50) ? "dn" : "fl";
            String val = "均幅 " + Num.pct(b.m1) + " · 上涨占比 " + Num.share(b.up);
            dims.add(new X1Dim("板块", val, BoardHot.date(), t));
        }

        // ② 资金净额：今日大单净额（亿），±0.1 亿分界
        double sf = StockFlow.net(c);
        if (Double.isNaN(sf)) {
            dims.add(new X1Dim("资金", "—", "", "na"));
        } else {
            String t = sf > 0.1 ? "up" : (sf < -0.1 ? "dn" : "fl");
            dims.add(new X1Dim("资金", Num.amtSigned(sf), StockFlow.date(), t));
        }

        // ③ 承接档：强榜行 tier（1/2 承接好，4 偏弱，3 中性）；未进强榜无档可判
        Strong.Row sr = Strong.byCode(c);
        if (sr == null) {
            dims.add(new X1Dim("承接", "未在强榜", "", "na"));
        } else {
            int t = sr.tier;
            String tg = t <= 2 ? "up" : (t == 4 ? "dn" : "fl");
            dims.add(new X1Dim("承接", "第 " + t + " 档", Strong.date(), tg));
        }

        // ④ 妖股分层：在池回显 tier/stage；未入池是有效中性（fl，不计缺数）；demon 未加载才 —
        if (Strong.demonOk()) {
            Strong.DmItem dm = null;
            for (Strong.DmItem it : Strong.demonItems()) if (c.equals(it.c)) { dm = it; break; }
            if (dm == null) {
                dims.add(new X1Dim("妖股", "未入池", "", "fl"));
            } else {
                boolean high = dm.tier != null && dm.tier.matches(".*(run|lead|high|强|主).*");
                String val = (dm.tier == null || dm.tier.isEmpty() ? "—" : dm.tier) + " · "
                        + (dm.stage == null || dm.stage.isEmpty() ? "—" : dm.stage);
                dims.add(new X1Dim("妖股", val, Strong.date(), high ? "up" : "fl"));
            }
        } else {
            dims.add(new X1Dim("妖股", "—", "", "na"));
        }

        // 合成三态：任一维缺数 → 强制中性（参考）并标依据不足；齐四维再数强/弱
        java.util.List<String> missing = new java.util.ArrayList<String>();
        int up = 0, dn = 0;
        for (X1Dim d : dims) {
            if ("na".equals(d.tag)) missing.add(d.name);
            else if ("up".equals(d.tag)) up++;
            else if ("dn".equals(d.tag)) dn++;
        }
        String concl, cCls, note = "";
        if (!missing.isEmpty()) {
            concl = "中性（参考）"; cCls = "na";
            note = "依据不足：" + String.join("、", missing) + " 维缺数";
        } else if (up >= 2 && up > dn) { concl = "偏强"; cCls = "up"; }
        else if (dn >= 2 && dn > up) { concl = "偏弱"; cCls = "dn"; }
        else { concl = "中性（参考）"; cCls = "fl"; }

        int nStrong = Strong.pullback().size() + Strong.shouyin().size();
        int nDm = Strong.demonItems().size();
        boolean small = (nStrong + nDm) < 40;
        if (small) note = note.isEmpty() ? "样本不足（n=" + (nStrong + nDm) + "），不下结论" : note + " · 样本不足";

        // N2 价资背离：涨幅 × 当日净额交叉结构对照；独立一行，不改四维三态合成，不排主力定性，不推断后续涨跌
        boolean hasChgp = o != null && o.has("chgp");
        double chgpV = hasChgp ? o.optDouble("chgp") : Double.NaN;
        double sfV = StockFlow.net(c);
        String divLabel, divCls, divTxt;
        if (!hasChgp || Double.isNaN(sfV)) { divLabel = "—"; divCls = "na"; divTxt = "缺数"; }
        else {
            boolean pu = chgpV >= 0;
            String flw = sfV > 0.1 ? "in" : (sfV < -0.1 ? "out" : "flat");
            if ("flat".equals(flw)) { divLabel = "资金中性"; divCls = "fl"; divTxt = "中性"; }
            else if (pu && "out".equals(flw)) { divLabel = "背离·价强流出"; divCls = "fl"; divTxt = "背离"; }
            else if (!pu && "in".equals(flw)) { divLabel = "背离·价弱流入"; divCls = "fl"; divTxt = "背离"; }
            else if (pu && "in".equals(flw)) { divLabel = "一致·价强流入"; divCls = "up"; divTxt = "一致"; }
            else { divLabel = "一致·价弱流出"; divCls = "dn"; divTxt = "一致"; }
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Palette.SUB); g.setCornerRadius(dp(10)); g.setStroke(dp(1), Palette.STROKE_SOFT);
        card.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8); card.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView conclTv = Ui.t(this, Ui.TS_H1, x1Color(cCls));
        conclTv.setText(concl);
        conclTv.setTypeface(null, Typeface.BOLD);
        head.addView(conclTv);
        TextView title = Ui.t(this, Ui.TS_TITLE2, Palette.TXT5);
        title.setText("  四维倾向 · 参考非评级");
        title.setPadding(dp(6), 0, 0, 0);
        head.addView(title);
        if (small) {
            TextView sm = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
            sm.setText(" small");
            head.addView(sm);
        }
        card.addView(head);

        for (X1Dim d : dims) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, 0);
            TextView nm = Ui.t(this, Ui.TS_BODY, Palette.TXT4);
            nm.setText(d.name);
            nm.setLayoutParams(new LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(nm);
            TextView val = Ui.t(this, Ui.TS_BODY, Palette.TXT1);
            val.setText(d.val);
            val.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(val);
            if (!d.date.isEmpty()) {
                TextView dt = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
                dt.setText(x1Day(d.date));
                dt.setPadding(0, 0, dp(6), 0);
                row.addView(dt);
            }
            row.addView(tag(x1TagText(d.tag), x1Color(d.tag)));
            card.addView(row);
        }
        LinearLayout divRow = new LinearLayout(this);
        divRow.setOrientation(LinearLayout.HORIZONTAL);
        divRow.setGravity(Gravity.CENTER_VERTICAL);
        divRow.setPadding(0, dp(4), 0, 0);
        TextView divNm = Ui.t(this, Ui.TS_BODY, Palette.TXT4);
        divNm.setText("价资");
        divNm.setLayoutParams(new LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT));
        divRow.addView(divNm);
        TextView divVal = Ui.t(this, Ui.TS_BODY, Palette.TXT1);
        divVal.setText(divLabel);
        divVal.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        divRow.addView(divVal);
        divRow.addView(tag(divTxt, x1Color(divCls)));
        card.addView(divRow);
        if (!note.isEmpty()) {
            TextView nt = Ui.t(this, Ui.TS_MICRO, Palette.WARN);
            nt.setText(note);
            nt.setPadding(0, dp(4), 0, 0);
            card.addView(nt);
        }
        TextView foot = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        foot.setText("口径：板块取均幅与上涨占比；资金取大单净额（±0.1 亿分界）；承接取强榜档位；妖股取在池分层；价资为涨幅×净额结构对照。倾向为四维并列参考，非买卖指令、非综合评级。");
        foot.setPadding(0, dp(4), 0, 0);
        card.addView(foot);
        root.addView(card);
    }

    private String x2PoolLabel(String p) {
        if ("pb".equals(p)) return "回踩";
        if ("sy".equals(p)) return "首阴";
        return p == null || p.isEmpty() ? "—" : p;
    }

    private String x2Pct(Double v) { return v == null ? "—" : Num.pct(v); }

    /** N3 分位：线性插值；样本不足 40 由调用方判 small，不传分位 */
    private Double x2Pctile(java.util.List<Double> a, double p) {
        java.util.List<Double> b = new java.util.ArrayList<Double>();
        for (Double v : a) if (v != null && !Double.isNaN(v)) b.add(v);
        if (b.isEmpty()) return null;
        java.util.Collections.sort(b);
        if (b.size() == 1) return b.get(0);
        double idx = (b.size() - 1) * p;
        int lo = (int) Math.floor(idx), hi = (int) Math.ceil(idx);
        if (lo == hi) return b.get(lo);
        return b.get(lo) + (b.get(hi) - b.get(lo)) * (idx - lo);
    }

    private LinearLayout x2Card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Palette.SUB); g.setCornerRadius(dp(10)); g.setStroke(dp(1), Palette.STROKE_SOFT);
        card.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8); card.setLayoutParams(lp);
        return card;
    }

    private void x2StatRow(LinearLayout card, String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, 0);
        TextView kk = Ui.t(this, Ui.TS_BODY, Palette.TXT4);
        kk.setText(k);
        kk.setLayoutParams(new LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(kk);
        TextView vv = Ui.t(this, Ui.TS_BODY, Palette.TXT1);
        vv.setText(v);
        vv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(vv);
        card.addView(row);
    }

    /** X2 同类历史样本推演（附录 D.2）：样本仅 track.settled 归档；同 tier/prev_lu/pool 过滤；在线在榜样本不混入。 */
    void renderX2(LinearLayout root, JSONObject o) {
        String c = code;
        Strong.Row sr = null; String poolKey = "";
        for (Strong.Row r : Strong.pullback()) if (c.equals(r.code)) { sr = r; poolKey = "pb"; break; }
        if (sr == null) for (Strong.Row r : Strong.shouyin()) if (c.equals(r.code)) { sr = r; poolKey = "sy"; break; }
        Strong.DmItem dm = null;
        for (Strong.DmItem it : Strong.demonItems()) if (c.equals(it.c)) { dm = it; break; }

        Integer tier = null, prevLu = null; String pool = ""; boolean hasKey = false;
        if (sr != null) { tier = sr.tier; prevLu = sr.prevLu; pool = poolKey; hasKey = true; }
        else if (dm != null) { pool = dm.pool == null || dm.pool.isEmpty() ? "pb" : dm.pool; hasKey = true; }

        java.util.List<Strong.TSettled> settled = Strong.settled();
        LinearLayout card = x2Card();
        TextView title = Ui.t(this, Ui.TS_TITLE2, Palette.CODE);
        title.setText("同类历史样本 · 事后回溯");
        card.addView(title);

        if (!hasKey || settled.isEmpty()) {
            TextView empty = Ui.t(this, Ui.TS_BODY, Palette.TXT5);
            empty.setText("当前票未进强榜 / 妖池，无同档历史样本。");
            empty.setPadding(0, dp(4), 0, 0);
            card.addView(empty);
            root.addView(card);
            return;
        }

        java.util.List<Strong.TSettled> F = new java.util.ArrayList<Strong.TSettled>();
        for (Strong.TSettled s : settled) {
            if (tier != null && s.tier != tier.intValue()) continue;
            if (prevLu != null && s.prevLu != prevLu.intValue()) continue;
            if (!pool.isEmpty() && !pool.equals(s.pool)) continue;
            F.add(s);
        }
        if (F.isEmpty()) {
            String cond = "第 " + (tier == null ? "—" : tier) + " 档 · 前档 " + (prevLu == null ? "—" : prevLu)
                    + " · " + x2PoolLabel(pool);
            TextView empty = Ui.t(this, Ui.TS_BODY, Palette.TXT5);
            empty.setText("同档（" + cond + "）历史归档样本不足。");
            empty.setPadding(0, dp(4), 0, 0);
            card.addView(empty);
            root.addView(card);
            return;
        }

        // T+1：nx1 净收益、l1/h1 最低最高；均幅算术平均，区间取样本最小/最大
        java.util.List<Double> nx1 = new java.util.ArrayList<Double>(), l1 = new java.util.ArrayList<Double>(), h1 = new java.util.ArrayList<Double>();
        for (Strong.TSettled s : F) {
            nx1.add(s.nx1);
            if (s.l1 != null) l1.add(s.l1);
            if (s.h1 != null) h1.add(s.h1);
        }
        int n1 = nx1.size();
        double sum1 = 0; int up1 = 0; Double nx1min = null, nx1max = null;
        for (int i = 0; i < n1; i++) {
            double v = nx1.get(i); sum1 += v;
            if (v > 0) up1++;
            if (nx1min == null || v < nx1min) nx1min = v;
            if (nx1max == null || v > nx1max) nx1max = v;
        }
        Double avg1 = n1 > 0 ? sum1 / n1 : null;
        Double upRate1 = n1 > 0 ? Math.round(1000.0 * up1 / n1) / 10.0 : null;
        Double l1min = l1.isEmpty() ? null : java.util.Collections.min(l1);
        Double h1max = h1.isEmpty() ? null : java.util.Collections.max(h1);
        Double p25_1 = n1 >= 40 ? x2Pctile(nx1, 0.25) : null, p75_1 = n1 >= 40 ? x2Pctile(nx1, 0.75) : null;

        // T+4：nx4 净幅度、hi4/dd4 区间、ok4 达标；nx4 全 null 显 —
        java.util.List<Double> nx4 = new java.util.ArrayList<Double>(), hi4 = new java.util.ArrayList<Double>(), dd4 = new java.util.ArrayList<Double>();
        int ok4 = 0;
        for (Strong.TSettled s : F) {
            if (s.nx4 != null) nx4.add(s.nx4);
            if (s.ok4) ok4++;
            if (s.hi4 != null) hi4.add(s.hi4);
            if (s.dd4 != null) dd4.add(s.dd4);
        }
        int n4 = nx4.size();
        Double avg4 = n4 > 0 ? sum(nx4) / n4 : null;
        Double okRate = n4 > 0 ? Math.round(1000.0 * ok4 / n4) / 10.0 : null;
        Double hi4max = hi4.isEmpty() ? null : java.util.Collections.max(hi4);
        Double dd4min = dd4.isEmpty() ? null : java.util.Collections.min(dd4);
        Double p25_4 = n4 >= 40 ? x2Pctile(nx4, 0.25) : null, p75_4 = n4 >= 40 ? x2Pctile(nx4, 0.75) : null;

        java.util.List<String> dates = new java.util.ArrayList<String>();
        for (Strong.TSettled s : F) if (s.d != null && !s.d.isEmpty()) dates.add(s.d);
        java.util.Collections.sort(dates);

        boolean small = n1 < 40;
        String cond = "第 " + (tier == null ? "—" : tier) + " 档 · 前档 " + (prevLu == null ? "—" : prevLu)
                + " · " + x2PoolLabel(pool);
        TextView condTv = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
        condTv.setText("条件：" + cond + (small ? "  small" : ""));
        condTv.setPadding(0, dp(3), 0, 0);
        card.addView(condTv);

        // 当下对照：本股当前事实，与下方事后归档样本分区陈列
        TextView nowSeg = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
        nowSeg.setText("当下对照（本股事实）");
        nowSeg.setPadding(0, dp(6), 0, 0);
        card.addView(nowSeg);
        double pxNow = o != null ? o.optDouble("price", 0) : 0;
        double chNow = (o != null && o.has("chgp")) ? o.optDouble("chgp", Double.NaN) : Double.NaN;
        String nowPrice = pxNow > 0 ? Fmt.fmt(pxNow, 2) : "—";
        if (!Double.isNaN(chNow)) nowPrice = nowPrice + "  " + Num.pct(chNow);
        x2StatRow(card, "现价", nowPrice);

        TextView seg1 = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
        seg1.setText("历史归档样本 · T+1（次日 · 收盘毛收益）");
        seg1.setPadding(0, dp(6), 0, 0);
        card.addView(seg1);
        x2StatRow(card, "样本量", n1 + " 只");
        x2StatRow(card, "上涨占比", upRate1 == null ? "—" : Fmt.fmt(upRate1, 1) + "%");
        x2StatRow(card, "均幅", x2Pct(avg1));
        x2StatRow(card, "四分位", "[" + x2Pct(p25_1) + ", " + x2Pct(p75_1) + "]");
        x2StatRow(card, "净收益区间", "[" + x2Pct(nx1min) + ", " + x2Pct(nx1max) + "]");
        x2StatRow(card, "次日振幅", "[" + x2Pct(l1min) + ", " + x2Pct(h1max) + "]");

        TextView seg4 = Ui.t(this, Ui.TS_MICRO, Palette.TXT3);
        seg4.setText("历史归档样本 · T+4（四日窗口）");
        seg4.setPadding(0, dp(6), 0, 0);
        card.addView(seg4);
        if (n4 == 0) {
            x2StatRow(card, "样本量", "—");
            x2StatRow(card, "达标占比", "—");
            x2StatRow(card, "四分位", "—");
            x2StatRow(card, "净幅度区间", "—");
        } else {
            x2StatRow(card, "样本量", n4 + " 只");
            x2StatRow(card, "达标占比", okRate == null ? "—" : Fmt.fmt(okRate, 1) + "%");
            x2StatRow(card, "均幅", x2Pct(avg4));
            x2StatRow(card, "四分位", "[" + x2Pct(p25_4) + ", " + x2Pct(p75_4) + "]");
            x2StatRow(card, "净幅度区间", "[" + x2Pct(dd4min) + ", " + x2Pct(hi4max) + "]");
        }

        String win = dates.isEmpty() ? "" : x1Day(dates.get(0));
        String lose = dates.isEmpty() ? "" : x1Day(dates.get(dates.size() - 1));
        TextView note = Ui.t(this, Ui.TS_MICRO, Palette.TXT5);
        note.setText("口径：同档（第 N 档 · 前档 N 板 · 池型）归档样本；T+1 为次日收盘毛收益，T+4 为四日窗口；在线在榜样本不混入；n<40 标 small 不下结论。时间窗："
                + (win.isEmpty() ? "—" : win) + (lose.isEmpty() || lose.equals(win) ? "" : " ~ " + lose)
                + " · 事后归档样本，历史表现非预测，不构成买卖建议。");
        note.setPadding(0, dp(4), 0, 0);
        card.addView(note);
        root.addView(card);
    }

    private double sum(java.util.List<Double> a) {
        double s = 0; for (Double v : a) s += v; return s;
    }

    /** 10.7.22：同一行里把关键词加粗上色——「中枢」这种结构词原来是灰字里的普通两字，扫过去看不见 */
    void lineHi(String t, int c, float size, String hi, int hc) {
        TextView tv = new TextView(this);
        String src = Tint.of(t).toString();
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(src);
        int i = 0;
        while (hi != null && hi.length() > 0 && (i = src.indexOf(hi, i)) >= 0) {
            sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), i, i + hi.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.ForegroundColorSpan(hc), i, i + hi.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            i += hi.length();
        }
        tv.setText(sb);
        tv.setTextSize(size);
        tv.setTextColor(c);
        tv.setPadding(0, dp(2), 0, 0);
        (sink != null ? sink : root).addView(tv);
    }

    void line(String t, int c, float size) {
        TextView tv = Ui.t(this, size, c);
        tv.setText(Tint.of(t));
        tv.setPadding(0, dp(2), 0, 0);
        (sink != null ? sink : root).addView(tv);
    }

    /** T+1 三档对照（强榜留痕）：早/午/收客观量价快照；承接分层/收最低仅收盘档，缺档留 —。 */
    void ovBlock(String code) {
        Strong.Row r = Strong.byCode(code);
        if (r == null) return;
        if (!r.morning.set && !r.noon.set && !r.close.set) return;
        cardTitle("T+1 三档对照", Palette.KEY, "sec_ov");
        ovSlotLine("早盘 10:00", r.morning, false);
        ovSlotLine("午盘 11:35", r.noon, false);
        ovSlotLine("收盘 15:05", r.close, true);
    }

    void ovSlotLine(String label, Strong.OV ov, boolean isClose) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        Ui.sg(b, label + " ", Palette.TXT2);
        if (!ov.set) {
            Ui.sg(b, "--", Palette.TXT5);
            lineSp(b);
            return;
        }
        int cc = ov.chgp > 0 ? Palette.UP : (ov.chgp < 0 ? Palette.DOWN : Palette.TXT2);
        Ui.sg(b, StrongActivity.signed(ov.chgp) + "%", cc);
        java.util.List<String> vol = new java.util.ArrayList<String>();
        if (ov.vr > 0) vol.add("量" + Fmt.fmt(ov.vr, 2));
        if (ov.turn > 0) vol.add("换" + Fmt.fmt(ov.turn, 1));
        if (!vol.isEmpty()) Ui.sg(b, "（" + Fmt.join(vol, "·") + "）", Palette.TXT5);
        java.util.List<String> px = new java.util.ArrayList<String>();
        if (ov.o > 0) px.add("开" + Fmt.fmt(ov.o, 2));
        if (ov.h > 0) px.add("高" + Fmt.fmt(ov.h, 2));
        if (ov.lo > 0) px.add("低" + Fmt.fmt(ov.lo, 2));
        if (!px.isEmpty()) Ui.sg(b, "  " + Fmt.join(px, " "), Palette.TXT5);
        java.util.List<String> mk = new java.util.ArrayList<String>();
        if (ov.brkMa5) mk.add("破MA5");
        if (isClose) {
            if (ov.lowClose) mk.add("收最低");
            if (!ov.ovTier.isEmpty()) mk.add(StrongActivity.tierLabel(ov.ovTier));
        }
        if (!mk.isEmpty()) Ui.sg(b, "  " + Fmt.join(mk, " · "), Palette.TXT1);
        lineSp(b);
    }

    void lineSp(android.text.SpannableStringBuilder b) {
        TextView tv = Ui.t(this, Ui.TS_MICRO, Palette.TXT1);
        tv.setText(b);
        tv.setPadding(0, dp(2), 0, 0);
        (sink != null ? sink : root).addView(tv);
    }

    String arrTxt(JSONArray a) {
        if (a == null || a.length() == 0) return " --";
        StringBuilder b = new StringBuilder(" ");
        for (int i = 0; i < a.length(); i++) {
            if (i > 0) b.append(" / ");
            b.append(Fmt.fmt(a.optDouble(i), 2));
        }
        return b.toString();
    }

    /** 8.40.10：ATR 目标 + 空间盈亏比。老缓存里没有 atgt/rr 字段时，按 8.35.3 的同一口径现场补算
     *  （目标 = 现价 + 1.5×ATR；盈亏比 = (目标-现价)/(现价-止损)，止损在下方才成立），
     *  否则新装/刚升级的用户看到的永远是「--」，看起来就像"数据没同步" */
    double[] atrPlan(JSONObject o, double price) {
        double atgt = o.optDouble("atgt", 0), rr = o.optDouble("rr", 0);
        if (atgt <= 0) {
            double atr = o.optDouble("atr", 0);
            if (atr > 0 && price > 0) atgt = Tech.round2(price + 1.5 * atr);
        }
        if (rr <= 0 && atgt > 0) {
            double stp = o.optDouble("stop", 0);
            if (stp > 0 && price > stp) rr = Tech.round2((atgt - price) / (price - stp));
        }
        return new double[]{atgt, rr};
    }

    /** 8.40.8：现价行按配色规范分层——价格一级白 #FFFFFF，涨跌幅只表方向用红绿、字号降一档 */
    /** 11.8.2：持仓条到期天数按主窗口写——与正文「持到 T+bi 收盘」同一个 bi */
    void holdDue(int win) {
        if (holdDueTv == null) return;
        boolean due = holdDayV >= win;
        holdDueTv.setText(due ? "已到 T+" + win + "（到期日，按规则卖）"
                : "还有 " + (win - holdDayV) + " 天到期（T+" + win + "）");
        holdDueTv.setTextColor(due ? Palette.WARN : Palette.TXT5);
    }

    /** 11.8.2：实时价到了，持仓条的浮盈与距止损一起刷新，别只动大字 */
    void holdRefresh(double p) {
        if (p <= 0) return;
        if (holdGainTv != null && holdCostV > 0) {
            double g = (p / holdCostV - 1) * 100;
            holdGainTv.setText("· 浮" + Num.pct(g));
            holdGainTv.setTextColor(Num.c(g));
        }
        if (holdStopTv != null && holdStopV > 0) {
            double dd = (p - holdStopV) / p * 100;
            holdStopTv.setText(dd >= 0
                    ? "· 距止损 " + Fmt.fmt(dd, 1) + "%（" + Fmt.fmt(holdStopV, 2) + "）"
                    : "· 已破止损 " + Fmt.fmt(-dd, 1) + "%（" + Fmt.fmt(holdStopV, 2) + "）");
            // 11.9.5：破止损是「警示」，不是「今天跌」——借涨跌色会跟跌幅撞色，改用 STOP
            holdStopTv.setTextColor(dd >= 0 ? Palette.TXT5 : Palette.STOP);
        }
    }

    void pxShow(TextView tv, double price, double pv) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        String p = Fmt.fmt(price, 2);
        b.append(p);
        b.setSpan(new ForegroundColorSpan(Palette.TXT1), 0, p.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!Double.isNaN(pv)) {
            int st = b.length();
            b.append(" ").append(pct(pv));
            b.setSpan(new ForegroundColorSpan(Num.c(pv)), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new RelativeSizeSpan(0.56f), st, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tv.setText(b);
    }

    String pct(double v) { return (v >= 0 ? "+" : "") + String.format("%.2f", v) + "%"; }
    String hf(double v) { return (v >= 0 ? "+" : "") + String.format("%.1f", v) + "%"; }

    String pc(double target, double price) {
        if (price == 0) return "--";
        double p = (target - price) / price * 100;
        return (p >= 0 ? "+" : "") + String.format("%.1f", p) + "%";
    }

    String nz(String s) { return s == null || s.isEmpty() ? "--" : s; }

    String statusCn(String s) {
        if ("hold".equals(s)) return "持仓";
        if ("reduce".equals(s)) return "减仓";
        if ("cleared".equals(s)) return "已清";
        return "观察";
    }

    int statusColor(String s) {
        if ("hold".equals(s)) return Palette.UP;
        if ("reduce".equals(s)) return Palette.WARN;
        if ("cleared".equals(s)) return Palette.DONE;
        return Palette.ACCENT;
    }

    String rule(String buy, String d) {
        // 8.39.2：战法句里不再写"止损 ZD 下方"——全页的止损只有一个（ATR 机械止损，见结构位卡），
        // ZD 在这页只判结构走坏；写"ZD 止损"会让同一只票出现两条互相打架的卖出线
        if (buy.contains("三买")) return "已在 ZG 上方：持有看回踩 ZG 不破；空仓等回踩 ZG 缩量止跌，跌破 ZD 即结构告破";
        if (buy.contains("二买")) return "回踩不破前低：突破最近一笔高点可加，跌回 ZD 以下作废";
        if (buy.contains("一买")) return "下跌笔末端柱抬：可分批试，破近期低点或 ZD 即结构告破";
        if (buy.contains("背驰")) return "不新开仓；有仓者反弹减，收盘失守 MA20 清";
        if (d.contains("向上")) return "向上笔未确认买点：等回踩 ZG/MA20 不破再看";
        if (d.contains("向下")) return "向下笔中：不接，等笔结束（柱抬+不破前低）";
        return "结构未成形：只观察";
    }

    static String ovWatchLabel(String t) {
        if ("strong".equals(t)) return "走强";
        if ("hold".equals(t)) return "稳住";
        if ("flat".equals(t)) return "小阴";
        if ("down".equals(t)) return "偏弱";
        if ("weak".equals(t)) return "破位";
        if ("broken".equals(t)) return "走坏";
        return "";
    }

    /* 观察要点：位置/资金/承接/节奏事实回显 + 条件式观察信号。条件陈列，非买卖指令、非评级、非目标价；缺档显 —，不补 0、不造数。 */
    /** N4 事实行：原值 + 时点；条件信号另由 watchSigBlock 集中陈列，事实与条件分层 */
    private LinearLayout watchFactRow(String label, java.util.List<String> facts, String date) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        TextView top = Ui.t(this, Ui.TS_BODY, Palette.TXT0);
        StringBuilder sb = new StringBuilder(label).append("：")
                .append(facts.isEmpty() ? "—" : android.text.TextUtils.join(" · ", facts));
        if (date != null && !date.isEmpty()) sb.append("  (").append(date).append(")");
        top.setText(sb.toString());
        r.addView(top);
        return r;
    }

    private LinearLayout watchSigBlock(java.util.List<String> sigs) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        TextView h = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
        h.setText("条件观察（事实触发后的观察方向，非买卖指令、非目标价、非评级）");
        h.setPadding(0, dp(4), 0, dp(2));
        r.addView(h);
        for (String s : sigs) {
            TextView t = Ui.t(this, Ui.TS_MICRO, Palette.TXT4);
            t.setText("· " + s);
            t.setPadding(0, dp(2), 0, dp(2));
            r.addView(t);
        }
        return r;
    }

    private LinearLayout watchCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.WHITE_4);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Palette.LINE);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        card.setLayoutParams(lp);

        TextView title = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
        title.setText("观察要点 · 条件陈列非指令");
        title.setPadding(0, 0, 0, dp(6));
        card.addView(title);

        Strong.DRow d = Strong.latestByCode(code);
        Strong.Row row = Strong.byCode(code);
        String day = Strong.date();
        String fo = StockFlow.date();
        java.util.List<String> sigs = new java.util.ArrayList<String>();

        // N1 客观位置参照位：缓存 price/ma5/ma20/offHigh 现算上下参照位距离；缺参照位显 —，不补 0、不造数
        java.util.List<String> pos = new java.util.ArrayList<String>();
        JSONObject ho0 = cacheRow(code);
        double px0 = ho0 != null ? ho0.optDouble("price", 0) : 0;
        double m5 = ho0 != null ? ho0.optDouble("ma5", 0) : 0;
        double m20 = ho0 != null ? ho0.optDouble("ma20", 0) : 0;
        double oh = ho0 != null ? ho0.optDouble("offHigh", Double.NaN) : Double.NaN;
        java.util.List<String> upR = new java.util.ArrayList<String>();
        java.util.List<String> dnR = new java.util.ArrayList<String>();
        if (!Double.isNaN(oh) && px0 > 0) upR.add("距20日高 " + hf(oh));
        if (px0 > 0 && m5 > 0) dnR.add("MA5 " + hf((px0 / m5 - 1) * 100));
        if (px0 > 0 && m20 > 0) dnR.add("MA20 " + hf((px0 / m20 - 1) * 100));
        if (!upR.isEmpty()) pos.add("上方 " + String.join(" · ", upR));
        if (!dnR.isEmpty()) pos.add("下方 " + String.join(" · ", dnR));
        if (pos.isEmpty() && d != null && d.hasVol) {
            if (d.ma5d != 0) pos.add("MA5" + (d.ma5d >= 0 ? "上 " : "下 ") + Math.abs(d.ma5d) + "%");
            if (d.dd != 0) pos.add("距高 " + (d.dd >= 0 ? "+" : "") + Fmt.fmt(d.dd, 1) + "%");
        }
        card.addView(watchFactRow("位置", pos, day));
        sigs.add("位置：参照位为客观位置；跌破 MA20 / 20 日低则下方参照失效，站上 20 日高则上方参照失效。");

        java.util.List<String> hist = new java.util.ArrayList<String>();
        JSONObject ho = cacheRow(code);
        if (ho != null) {
            double hc5 = ho.optDouble("c5", Double.NaN), hc10 = ho.optDouble("c10", Double.NaN),
                   hc20 = ho.optDouble("c20", Double.NaN), hoh = ho.optDouble("offHigh", Double.NaN);
            if (!Double.isNaN(hc5)) hist.add("近5日 " + hf(hc5));
            if (!Double.isNaN(hc10)) hist.add("近10日 " + hf(hc10));
            if (!Double.isNaN(hc20)) hist.add("近20日 " + hf(hc20));
            if (!Double.isNaN(hoh)) hist.add("距前高 " + hf(hoh));
        }
        card.addView(watchFactRow("历史位置", hist, day));
        sigs.add("历史位置：入池前近 N 日走势与位置为截至当日事实回显，不推断后续；窗口不足显 —。");

        java.util.List<String> fund = new java.util.ArrayList<String>();
        if (row != null && row.f5 != 0) fund.add("5日主力 " + Fmt.fmt(row.f5, 2) + "亿");
        double net = StockFlow.net(code);
        if (!Double.isNaN(net)) fund.add("当日净额 " + (net >= 0 ? "+" : "") + Fmt.fmt(net, 2) + "亿");
        card.addView(watchFactRow("资金", fund, fo));
        sigs.add("资金：净额回流→观察承接；持续净流出→留意退潮（对应上行净额原值与时点）。");

        java.util.List<String> hold = new java.util.ArrayList<String>();
        String ol = ovWatchLabel(d != null ? d.ovt : "");
        if (!ol.isEmpty()) hold.add(ol);
        card.addView(watchFactRow("承接", hold, day));
        sigs.add("承接：稳住 / 走强→维持跟踪；走弱 / 走坏→降低关注。");

        java.util.List<String> pace = new java.util.ArrayList<String>();
        if (d != null) {
            if (d.lu > 0) pace.add("昨 " + d.lu + " 板");
            if (d.streak > 1) pace.add("连续 " + d.streak + " 天");
            for (String ar : d.actRole) pace.add(ar);
        }
        card.addView(watchFactRow("节奏", pace, day));
        sigs.add("节奏：连板后首阴看承接，断板看能否收复。");

        card.addView(watchSigBlock(sigs));
        return card;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /** 11.3.0：从扫描缓存取本票那一行（顶栏板块摘要用）。取不到返回 null——顶栏宁可不显示，也不发网络 */
    JSONObject cacheRow(String code) {
        try {
            String s = Store.cache(this);
            if (s == null || s.length() < 2) return null;
            JSONArray ra = new JSONObject(s).optJSONArray("rows");
            if (ra == null) return null;
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.optJSONObject(i);
                if (o != null && code.equals(o.optString("code", ""))) return o;
            }
        } catch (Throwable ignore) { }
        return null;
    }

    /** 8.46.19：三层画像卡按样本窗口重画。win 0=全样本 1=近250日 2=近60日（与切换器同源）。 */
    private static long ASK_PROF = 0L;   // 9.0.6：画像补拉节流，别每次重画都去拉 5.8MB

    private void renderProf(final LinearLayout box, final JSONObject o, final int bi, final int net, final int win) {
        box.removeAllViews();
        // 9.0.6：以前这里只看内存，冷启动必然是空，只能干等一次联网同步（断网就永远空）。
        // 现在后台先读本机缓存/安装包内置，读不到再拉一次；解析放子线程，不卡页面。
        if (!Prof.ok(Data.BID)) loadProfAsync(box, o, bi, net, win);
        String pc = Data.profCard(o.optString("code"), bi, net, win);
        String[] wn = {"全样本", "近250日", "近60日"};
        if (pc != null && !pc.trim().isEmpty()) {
            LinearLayout pcard = new LinearLayout(this);
            pcard.setOrientation(LinearLayout.VERTICAL);
            pcard.setPadding(dp(10), dp(8), dp(10), dp(8));
            pcard.setBackground(Ui.bg(Palette.SUB, Palette.STROKE_SOFT, Ui.R_BTN, this));
            LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            plp2.topMargin = dp(8);
            pcard.setLayoutParams(plp2);
            TextView pt0 = Ui.t(this, Ui.TS_BODY, Palette.CODE);
            pt0.setText("三层画像 · " + wn[Math.max(0, Math.min(2, win))] + "（并列参考，不参与判定）");
            pt0.setTypeface(null, Typeface.BOLD);
            pcard.addView(pt0);
            TextView pb0 = Ui.t(this, Ui.TS_BODY, Palette.TXT2);
            pb0.setText(pc);
            pb0.setPadding(0, dp(3), 0, 0);
            pcard.addView(pb0);
            box.addView(pcard);
        } else {
            // 8.46.18：表没载入时说明一句。严格笔画像不再内置，首装离线只显示这行，不静默缺块。
            String pm = Data.profMissNote(Data.BID);
            // 9.0.6：表已载入但这只票不在画像池时，以前整块静默消失，看着也像「没加载完」
            if (pm.isEmpty() && Prof.ok(Data.BID))
                pm = "这只票不在画像池（" + Prof.poolSize(Data.BID) + " 只），暂无自身画像";
            if (pm != null && !pm.isEmpty()) {
                TextView pmiss = Ui.t(this, Ui.TS_MICRO, Palette.CODE);
                pmiss.setText(pm);
                pmiss.setPadding(dp(10), dp(6), dp(10), 0);
                box.addView(pmiss);
            }
        }
    }

    /** 9.0.6：画像表后台载入：本机缓存 > 安装包内置 > 现拉一次，成功后重画这张卡。 */
    private void loadProfAsync(final LinearLayout box, final JSONObject o,
                               final int bi, final int net, final int win) {
        final int d = Data.BID;
        long now = System.currentTimeMillis();
        if (now - ASK_PROF < 5L * 60 * 1000) return;   // 5 分钟内只试一次，避免反复拉
        ASK_PROF = now;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try { ok = WrSync.loadProf(StDetailActivity.this, d); } catch (Throwable ignore) { }
                if (!ok) {
                    // 本机和安装包都没有：拉一次（拉完 WrSync 会把当前口径那份灌进内存）
                    try {
                        WrSync.refresh(StDetailActivity.this, true, new Runnable() {
                            @Override public void run() {
                                try { WrSync.loadProf(StDetailActivity.this, d); } catch (Throwable ignore) { }
                                redrawProf(box, o, bi, net, win);
                            }
                        });
                        return;
                    } catch (Throwable ignore) { }
                }
                redrawProf(box, o, bi, net, win);
            }
        }, "prof-load").start();
    }

    private void redrawProf(final LinearLayout box, final JSONObject o,
                            final int bi, final int net, final int win) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!isFinishing()) renderProf(box, o, bi, net, win);
            }
        });
    }
}