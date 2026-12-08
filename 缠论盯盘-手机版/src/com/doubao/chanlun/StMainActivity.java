package com.doubao.chanlun;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class StMainActivity extends Activity {

    TextView status;
    TextView spotT, slotT, quotaT;   // 10.7.33 时点条 / 槽位进度；10.7.34 名额构成
    TextView dateTag;      // 8.9.46：首屏右上角的「日期 · 时段」
    TextView todayBar;     // 8.9.47：今天先卖几笔 / 出了几只票，点进战法页
    LinearLayout expBox;   // 8.46.12：四天不赚率小卡（左数值右说明），点开看三个数怎么来的
    LinearLayout gateBox;  // 9.10.22：闸门横幅容器（主行结论 + 次行依据/解除）
    boolean gatePh;        // 10.7.38：横幅当前是「没有结论」的占位态（次行不显示依据，改提示重试）
    TextView gateSub;
    TextView expBar;       // 里面的数值
    LinearLayout biCap;    // 8.19.7：口径胶囊（标题行右侧，两段式）
    TextView cap0, cap1;   // 0=6% 阈值，1=严格笔；实心那段就是当前口径
    LinearLayout poolBox;
    TextView mkv;
    View mkBar;           // 9.10.25：温度条左侧冷热竖条
    String freshBadge = ""; // 数据新鲜度一句话，并入闸门次行
    String expRate = "";    // 四天不赚率，并入今日条右侧
    TextView verdictT;
    TextView freshT;       // 8.38.3：数据是否同版到最新，一句话给结论
    LinearLayout idxRow;
    // 11.9.0：板块热度（5 个榜单 / 18 个大主题 / 点进去看三级细分）
    LinearLayout hotBox, hotTabs, hotRow;
    TextView hotSub;
    String hotMode = "最强";
    EditText addInput;
    Switch auto;
    Spinner sp;
    static final int[] INTS = {60, 180, 300, 900};
    // 8.40.0：设置折叠标题（内容变多：刷新 / 简报 / 间隔 / 胜率表 / 模型线 / 卡片 / 后台权限）
    static final String SET_TITLE = "设置：刷新 · 盘前简报 · 胜率表 · 卡片 · 后台权限";

    @Override
    protected void onCreate(Bundle b) {
        Crash.note("主池");
        poolX = Store.prefs(this).getBoolean("poolx", true);
        pAmt = Store.prefs(this).getBoolean("poolamt", true);
        pVr = Store.prefs(this).getBoolean("poolvr", true);
        pSum = Store.prefs(this).getBoolean("poolsum", true);
        pVwap = Store.prefs(this).getBoolean("poolvwap", false);
        pHl = Store.prefs(this).getBoolean("poolhl", false);
        super.onCreate(b);
        // 8.11.0：先把口径定下来，applyCache 才会把对应那份名单灌进主容器。
        // 整个 App 一次只跑一套，不是页内对照。
        // 9.3.2：指数清单先落地（assets/idx.json 或本机覆盖），后面所有页面都读这一份
        Data.loadIdxDefs(this);
        int bm = Store.prefs(this).getInt("bi_mode", -1);
        Data.BID = (bm == 1) ? 1 : 0;
        WrSync.applyCache(this);
        WrSync.refresh(this, false, new Runnable() { @Override public void run() { renderFresh(); } });
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));
        ScrollView sc = new ScrollView(this);
        sc.addView(root);

        // 8.9.46：首屏第一眼要给「现在是什么时候」，不是「装的是哪个版本」
        LinearLayout ttl = new LinearLayout(this);
        ttl.setOrientation(LinearLayout.HORIZONTAL);
        ttl.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        String ver = "";
        try { ver = "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignore) { }
        t.setText("缠论盯盘");
        t.setTextColor(Palette.TXT0);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        ttl.addView(t);
        TextView vt = new TextView(this);
        vt.setText("  " + ver);
        vt.setTextColor(Palette.TXT5);
        vt.setTextSize(10);
        ttl.addView(vt);
        // 11.16.4：标题行再给一格「表是哪天的」。这套信息以前只在帮助页一行版本号里，
        // 19:00 窗口没到、和 19:00 那轮没发成，首页长得一模一样——旧表当今天用，看不出来。
        tblDayT = new TextView(this);
        tblDayT.setTextSize(10);
        tblDayT.setPadding(dp(8), 0, 0, 0);
        paintTblDay();
        tblDayT.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(StMainActivity.this).setTitle("数据是哪一天的")
                        .setMessage("手机端的表每晚 19:00 之后更新一次。\n\n"
                                + "· 白天看到昨天的日期，正常：今天的还没算完。\n"
                                + "· 过了 19:30 这里还是旧日期，说明那轮没发成（或没传上去），"
                                + "不是你手机上没拉到。\n\n"
                                + "点「检查更新」可以强制重拉一次。")
                        .setPositiveButton("知道了", null).show();
            }
        });
        ttl.addView(tblDayT);
        // 8.19.7：日期挪到下面状态行（那边本来就有「上次刷新 · 非交易日」），标题行右侧让给口径胶囊
        View tsp = new View(this);
        tsp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        ttl.addView(tsp);
        biCap = new LinearLayout(this);
        biCap.setOrientation(LinearLayout.HORIZONTAL);
        biCap.setPadding(dp(2), dp(2), dp(2), dp(2));
        biCap.setBackground(Ui.bg(Palette.FLAT, Palette.FLAT_LINE, Ui.R_BTN, this));
        cap0 = capSeg(); cap1 = capSeg();
        biCap.addView(cap0); biCap.addView(cap1);
        cap0.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (Data.BID != 0) applyBi(0); }
        });
        cap1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (Data.BID != 1) applyBi(1); }
        });
        cap0.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { askBi(); return true; }
        });
        cap1.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { askBi(); return true; }
        });
        ttl.addView(biCap);
        root.addView(ttl);

        status = new TextView(this);
        status.setTextColor(Palette.TXT2);
        status.setTextSize(12);
        status.setPadding(0, dp(6), 0, dp(6));
        // 9.0.1：首页也给样本窗入口——和口径胶囊同一片区域，切完整页重建
        root.addView(WinBar.build(this));

        // 今日状态卡：交易日、数据时间、缓存与后台状态集中展示，刷新仍沿用原入口。
        LinearLayout todayCard = new LinearLayout(this);
        todayCard.setOrientation(LinearLayout.VERTICAL);
        todayCard.setPadding(dp(10), dp(6), dp(10), dp(7));
        todayCard.setBackground(Ui.bg(Palette.CARD, Palette.EDGE, Ui.R_CARD, this));
        TextView stateTitle = new TextView(this);
        stateTitle.setText("今日状态 · 数据与后台");
        stateTitle.setTextSize(Ui.TS_BODY); stateTitle.setTextColor(Palette.TXT0);
        stateTitle.setTypeface(null, Typeface.BOLD);
        todayCard.addView(stateTitle);
        // 10.7.33：时点条——这一版是几点的、多久以前、下次什么时候重算；跨日直接变橙
        spotT = new TextView(this);
        spotT.setTextSize(10.5f);
        spotT.setTextColor(Palette.TXT4);
        spotT.setPadding(0, dp(3), 0, 0);
        todayCard.addView(spotT);
        // 第二行：战法槽位进度 +（没出候选时）原因，静默不再无声
        slotT = new TextView(this);
        slotT.setTextSize(10.5f);
        slotT.setTextColor(Palette.CODE);
        slotT.setLineSpacing(dp(1), 1f);
        slotT.setPadding(0, dp(1), 0, dp(2));
        todayCard.addView(slotT);
        // 10.7.34：名额构成——可做/相对最优/观察各几只、名额卡在哪、与战法候选重合几只
        quotaT = new TextView(this);
        quotaT.setTextSize(10.5f);
        quotaT.setTextColor(Palette.TXT4);
        quotaT.setLineSpacing(dp(1), 1f);
        quotaT.setPadding(0, 0, 0, dp(2));
        todayCard.addView(quotaT);

        // 11.6.4：名单入口不再放「今日状态 · 数据与后台」卡里——那张卡讲的是后台状态，
        // 名单是结论。入口改到下面的闸门卡内（见 gbox），本卡只留名额构成一行。
        final List<JSONObject> pkRows = pickRows();
        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.CENTER_VERTICAL);
        stRow.addView(status, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final TextView rfb = new TextView(this);
        rfb.setText("刷新");
        rfb.setTextSize(12);
        rfb.setTextColor(Palette.CODE);
        rfb.setGravity(Gravity.CENTER);
        rfb.setPadding(dp(9), dp(3), dp(9), dp(3));
        rfb.setBackground(Ui.bg(Palette.ROW, Palette.ACCENT_20, Ui.R_BTN, this));
        LinearLayout.LayoutParams rflp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rflp.leftMargin = dp(6);
        rfb.setLayoutParams(rflp);
        rfb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RefreshService.startOnce(StMainActivity.this, false);
                toast("快刷：只更新价格（1-2 秒）");
                refreshStatus();
            }
        });
        rfb.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                RefreshService.startOnce(StMainActivity.this, true);
                toast("深刷：重算中枢/买卖点/评分（约20秒，长按触发）");
                return true;
            }
        });
        stRow.addView(rfb);
        todayCard.addView(stRow);
        LinearLayout.LayoutParams todayLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        todayLp.bottomMargin = dp(8); todayCard.setLayoutParams(todayLp);
        root.addView(todayCard);

        // —— 9.10.25：闸门提到最上，是首屏唯一的大块（今天做不做）；温度降为无底色读数条 ——
        verdictT = new TextView(this);
        verdictT.setTextSize(15);
        verdictT.setVisibility(View.GONE);
        String vtext = Data.regimeHead();
        boolean go = false;
        if (vtext.isEmpty()) {
            try { vtext = new JSONObject(Store.cache(this)).optString("concl", ""); } catch (Exception ignore) { }
            // 10.7.38：缓存里没有结论时，判定表自带的结论（pick.json 的 concl）也算数。
            // 之前只认扫描缓存：跨日 / 换口径后缓存键对不上、当天又没跑扫描，横幅整块就消失了。
            if (vtext == null || vtext.trim().isEmpty()) vtext = Data.PKCONC == null ? "" : Data.PKCONC.trim();
            go = gateGo(vtext);
        }
        // 10.7.38：两条都没有，也不许把首屏最大那块拿走——数据缺失要明说，不能静默消失
        boolean vph = vtext.isEmpty();
        if (vph) vtext = "今天还没有判定结论 · 点这里拉一轮表";
        gateSub = new TextView(this);
        gateSub.setTextSize(10.5f);
        gateSub.setLineSpacing(dp(2), 1f);
        gateSub.setPadding(0, dp(4), 0, 0);
        LinearLayout gbox = new LinearLayout(this);
        gbox.setOrientation(LinearLayout.VERTICAL);
        gbox.setPadding(dp(12), dp(9), dp(12), dp(9));
        gbox.setVisibility(View.GONE);
        // 11.6.4：闸门卡拆两段——「结论区」可点=拉表（维持 9.10.26 的手感），
        // 「名单行」独立整宽、点=进名单页。两段热区不重叠，不再靠「点得准」区分。
        LinearLayout gateHead = new LinearLayout(this);
        gateHead.setOrientation(LinearLayout.VERTICAL);
        gateHead.addView(verdictT);
        gateHead.addView(gateSub);
        gbox.addView(gateHead);
        gateBox = gbox;
        gatePh = vph;
        gbox.setVisibility(View.VISIBLE);   // 10.7.38：永不隐藏
        verdictT.setText(vtext);
        verdictT.setVisibility(View.VISIBLE);
        if (vph) {
            verdictT.setTextColor(Palette.TXT3);   // 占位不摆结论色，避免看起来像「今天不能做」
            verdictT.setTypeface(null, Typeface.NORMAL);
            gbox.setBackground(Ui.bg(Palette.ROW, Palette.LINE, Ui.R_BTN, this));
        } else {
            verdictT.setTextColor(go ? Palette.KEY : Palette.STOP);
            verdictT.setTypeface(null, Typeface.BOLD);
            gbox.setBackground(Ui.bg(go ? Palette.TINT_KEY : Palette.TINT_STOP, go ? Palette.KEY_27 : Palette.STOP_27, Ui.R_BTN, this));
        }
        LinearLayout.LayoutParams gatelp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gatelp.bottomMargin = dp(8);
        gbox.setLayoutParams(gatelp);
        // 9.10.26：新鲜度徽标并进次行后，徽标自带的「点击=强制拉表」跟着丢了。
        // 11.6.4：拉表热区从「整卡」收窄到「结论区」（verdictT + gateSub 那两行），
        // 与下方名单行彻底分开——这是 11.6.1「点名单变成拉表」的结构性解法。
        gateHead.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toast("正在拉表…");
                WrSync.refresh(StMainActivity.this, true, new Runnable() {
                    @Override public void run() { pullDone("拉表完成"); }
                });
            }
        });
        // 11.6.4：名单入口挂进闸门卡（用户反馈：名单是结论，应该跟「今天做不做」放一起）。
        // 弱市时闸门说「只观察不下手」，而名单里仍可能有好几只打分靠前的票——所以文案点明
        // 这是「打分卡」排序结果，避免被读成「闸门放开了」。整行宽 40dp，独立热区。
        if (!pkRows.isEmpty()) {
            TextView pgo = new TextView(this);
            pgo.setText("名单 " + pkRows.size() + " 只（打分卡）· 看逐只明细 ›");
            pgo.setTextSize(11.5f);
            pgo.setTextColor(Palette.ACCENT);
            pgo.setGravity(Gravity.CENTER_VERTICAL);
            pgo.setPadding(dp(10), dp(0), dp(10), dp(0));
            pgo.setMinHeight(dp(40));
            pgo.setBackground(Ui.bg(Palette.ROW, Palette.ACCENT_20, Ui.R_BTN, this));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            plp.topMargin = dp(8);
            pgo.setLayoutParams(plp);
            pgo.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { startActivity(Router.pick(StMainActivity.this)); } catch (Throwable ignore) { }
                }
            });
            gbox.addView(pgo);
        }
        root.addView(gbox);

        // —— 温度读数条：不铺卡片底，左侧 3dp 竖条表示冷热（金/灰/琥珀红）——
        mkv = new TextView(this);
        Data.Mk mm = Data.marketFromCache(this);
        mkv.setTextSize(12);
        mkv.setPadding(0, dp(2), 0, dp(2));
        mkShow(mm);
        LinearLayout mkWrap = new LinearLayout(this);
        mkWrap.setOrientation(LinearLayout.HORIZONTAL);
        mkWrap.setGravity(Gravity.CENTER_VERTICAL);
        mkBar = new View(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                dp(3), LinearLayout.LayoutParams.MATCH_PARENT);
        barLp.rightMargin = dp(8);
        mkBar.setLayoutParams(barLp);
        mkv.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        mkWrap.addView(mkBar);
        mkWrap.addView(mkv);
        // 温度分与闸门是两套口径，点一下讲清关系，不点开也不占版面
        mkv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new android.app.AlertDialog.Builder(StMainActivity.this)
                        .setTitle("温度分与弱市闸门不是一回事")
                        .setMessage("温度分：把涨跌停、涨跌家数、动量综合成一个体感分，只表示市场冷热。\n\n"
                                + "弱市闸门：按单独一份 regime 表算「市场宽度」，用来决定今天做不做，是执行口径。\n\n"
                                + "两者分母不同、算法不同，数值不必一致。冲突时以闸门为准；"
                                + "宽度那份表若过期，闸门次行会标出截至日期。")
                        .setPositiveButton("知道了", null).show();
            }
        });
        LinearLayout.LayoutParams mklp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mklp.bottomMargin = dp(8);
        mkWrap.setLayoutParams(mklp);
        root.addView(mkWrap);

        // freshT 不再独立成块：新鲜度结论并入闸门次行（renderFresh → renderGateSub）
        renderFresh();

        // —— 指数横评：上证 / 深成 / 创业板 / 沪深300 / 中证2000，点位与涨跌幅带正负号、按涨跌着色 ——
        // 8.39.9：清单改由 Data.IDX 驱动，格数不再写死；本容器是「竖排的行」，每行最多放 3 格
        idxRow = new LinearLayout(this);
        idxRow.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        idxRow.setLayoutParams(ilp);
        root.addView(idxRow);

        // —— 11.9.0 板块热度：5 个榜单 × 前 5 个大主题，点格子进主题页 ——
        // 11.9.3：这里原来没 load，renderHot 一进来就判 ok()==false，首页永远写「热表未取到」
        try { BoardHot.load(this); } catch (Throwable ignore) { }
        hotBox = new LinearLayout(this);
        hotBox.setOrientation(LinearLayout.VERTICAL);
        hotBox.setPadding(dp(10), dp(9), dp(10), dp(10));
        hotBox.setBackground(Ui.bg(Palette.CARD, Palette.LINE, Ui.R_CARD, this));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(8);
        hotBox.setLayoutParams(hlp);
        root.addView(hotBox);
        LinearLayout hh = new LinearLayout(this);
        hh.setOrientation(LinearLayout.HORIZONTAL);
        hh.setGravity(Gravity.CENTER_VERTICAL);
        TextView ht = new TextView(this);
        ht.setText("板块热度");
        ht.setTextSize(13);
        ht.setTextColor(Palette.TXT1);
        ht.setTypeface(null, Typeface.BOLD);
        hh.addView(ht);
        TextView hs = new TextView(this);
        hs.setText("  " + (BoardHot.ok() ? BoardHot.head() : "热表未取到"));
        hs.setTextSize(10);
        hs.setTextColor(Palette.TXT5);
        hotSub = hs;
        hs.setMaxLines(1);
        hs.setEllipsize(android.text.TextUtils.TruncateAt.END);
        {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            hs.setLayoutParams(lp);
        }
        hh.addView(hs);
        TextView hall = new TextView(this);
        hall.setText("全部主题 ›");
        hall.setTextSize(11);
        hall.setTextColor(Palette.ACCENT);
        hall.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openHot(""); }
        });
        hh.addView(hall);
        hotBox.addView(hh);

        hotTabs = new LinearLayout(this);
        hotTabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        htlp.topMargin = dp(7);
        hotTabs.setLayoutParams(htlp);
        hotBox.addView(hotTabs);

        hotRow = new LinearLayout(this);
        hotRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(7);
        hotRow.setLayoutParams(rlp);
        hotBox.addView(hotRow);
        renderHot();

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        TextView rf = mkBtn("立即刷新");
        rf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RefreshService.startOnce(StMainActivity.this, false);
                toast("快刷：只更新价格（1-2 秒）");
                refreshStatus();
            }
        });
        TextView save = mkBtn("重算结构");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RefreshService.startOnce(StMainActivity.this, true);
                toast("深刷：重算中枢/买卖点/评分（约20秒）");
            }
        });
        row1.addView(rf);
        row1.addView(save);

        // —— 主入口（一行三个，去掉冗余按钮行）——
        LinearLayout rowNav = new LinearLayout(this);
        rowNav.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams navlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        navlp.topMargin = dp(8);
        rowNav.setLayoutParams(navlp);
        TextView scanB = mkBtn("选票");
        scanB.setTypeface(null, Typeface.BOLD);
        scanB.setTextColor(Palette.KEY);
        scanB.setBackground(Ui.bg(Palette.TINT_KEY, Palette.KEY_40, Ui.R_BTN, this));
        {   // 10.7.16：类型不对就跳过设权重，不让布局阶段崩
            android.view.ViewGroup.LayoutParams _p = scanB.getLayoutParams();
            if (_p instanceof LinearLayout.LayoutParams) ((LinearLayout.LayoutParams) _p).weight = 2;
        }
        scanB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.scan(StMainActivity.this));
            }
        });
        TextView poolB = mkBtn("观察区");
        poolB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.scanPool(StMainActivity.this));
            }
        });
        TextView cmp = mkBtn("对比");
        cmp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.list(StMainActivity.this));
            }
        });
        TextView trkB = mkBtn("追踪");
        trkB.setTextColor(Palette.KEY);                                   // 盘中最常切：持仓/追踪，单独用琥珀强调
        trkB.setBackground(Ui.bg(Palette.TINT_KEY, Palette.KEY_40, Ui.R_BTN, this));
        trkB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.track(StMainActivity.this));
            }
        });
        TextView tacB = mkBtn("战法");
        tacB.setTextColor(Palette.ACCENT);                                   // 每天都要进：单独用蓝描边
        tacB.setBackground(Ui.bg(Palette.ROW, Palette.ACCENT_40, Ui.R_BTN, this));
        tacB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.tac(StMainActivity.this));
            }
        });
        tacB.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (PickLocal.isRunning()) { toast("本机重算中：" + PickLocal.stage()); return true; }
                PickLocal.run(StMainActivity.this, "man");
                toast("已开始本机重算（约 1~2 分钟，完成后回到此页看）");
                return true;
            }
        });
        rowNav.addView(scanB);
        rowNav.addView(poolB);
        rowNav.addView(cmp);
        rowNav.addView(trkB);
        rowNav.addView(tacB);
        // 8.40.0：末位不再留 8dp 右外边距，五个按钮与卡片两边对齐
        {
            android.view.ViewGroup.LayoutParams _p = tacB.getLayoutParams();
            if (_p instanceof LinearLayout.LayoutParams) ((LinearLayout.LayoutParams) _p).rightMargin = 0;
        }
        root.addView(rowNav);

        // 8.9.47：把战法页「今天该做什么」压成一行放在首屏——每天第一个动作是卖昨天的，不是看指数
        todayBar = new TextView(this);
        todayBar.setTextSize(13);
        todayBar.setTextColor(Palette.TXT2);
        todayBar.setPadding(dp(10), dp(7), dp(10), dp(7));
        todayBar.setBackground(Ui.bg(Palette.BAR, Palette.BAR_LINE, Ui.R_BTN, this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        todayBar.setLayoutParams(tlp);
        todayBar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(Router.tac(StMainActivity.this));
            }
        });
        root.addView(todayBar);

        // 9.10.25：不赚率不再独立成卡，缩成今日条右侧的小字（fillExpBar → renderTodayBar）；
        // 长按今日条仍可看三口径说明，信息一个不删，只省一整行
        todayBar.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                new android.app.AlertDialog.Builder(StMainActivity.this)
                        .setTitle("这三个数是什么意思")
                        .setMessage(sExpNote())
                        .setPositiveButton("知道了", null).show();
                return true;
            }
        });

        // 8.19.7：口径胶囊已挪到标题行右侧（见上），这里只剩刷新两段文字
        refreshBiBar();
        // 第一次装：没有选过口径，进软件先把两条路摆出来
        if (bm < 0) root.post(new Runnable() { @Override public void run() { askBi(); } });

        LinearLayout setBox = new LinearLayout(this);
        setBox.setOrientation(LinearLayout.VERTICAL);
        setBox.setVisibility(View.GONE);   // 默认收起：首屏直接看到股票池
        // 8.9.46：刷新/重算从首屏主位挪进来——盘中偶尔点，不该占掉一整行视觉重量
        setBox.addView(sec("刷新"));
        TextView mh = new TextView(this);
        mh.setText("手动刷新");
        mh.setTextColor(Palette.CODE);
        mh.setTextSize(12);
        mh.setPadding(0, dp(4), 0, dp(4));
        setBox.addView(mh);
        setBox.addView(row1);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb = new TextView(this);
        lb.setText("自动刷新（后台）");
        lb.setTextColor(Palette.TXT0);
        lb.setTextSize(13);
        lb.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        auto = new Switch(this);
        auto.setChecked(Store.auto(this));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean checked) {
                Store.setAuto(StMainActivity.this, checked);
                if (checked) {
                    RefreshService.startAuto(StMainActivity.this);
                    AlarmReceiver.schedule(StMainActivity.this);
                } else {
                    RefreshService.stopAuto(StMainActivity.this);
                    AlarmReceiver.cancel(StMainActivity.this);
                }
                refreshStatus();
            }
        });
        row2.addView(lb);
        row2.addView(auto);
        setBox.addView(row2);

        setBox.addView(sec("推送"));
        LinearLayout rowB = new LinearLayout(this);
        rowB.setOrientation(LinearLayout.HORIZONTAL);
        rowB.setGravity(Gravity.CENTER_VERTICAL);
        TextView lbB = new TextView(this);
        lbB.setText("盘前简报（9:20 推关键位）");
        lbB.setTextColor(Palette.TXT0);
        lbB.setTextSize(13);
        lbB.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final TextView stB = new TextView(this);
        stB.setText(Store.briefOn(this) ? "开 ›" : "关 ›");
        stB.setTextSize(13);
        stB.setTextColor(Store.briefOn(this) ? Palette.DOWN : Palette.CODE);
        stB.setPadding(dp(6), dp(6), dp(4), dp(6));
        stB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = !Store.briefOn(StMainActivity.this);
                Store.setBriefOn(StMainActivity.this, now);
                stB.setText(now ? "开 ›" : "关 ›");
                stB.setTextColor(now ? Palette.DOWN : Palette.CODE);
            }
        });
        rowB.addView(lbB);
        rowB.addView(stB);
        setBox.addView(rowB);

        // 9.10.14：通知权限状态。诊断变化提醒走系统通知，权限没给就是静默失败，
        // 用户只会觉得「这功能没做」——这里把状态摆出来，没开点一下直接去开。
        LinearLayout rowN = new LinearLayout(this);
        rowN.setOrientation(LinearLayout.HORIZONTAL);
        rowN.setGravity(Gravity.CENTER_VERTICAL);
        TextView lbN = new TextView(this);
        lbN.setText("通知权限");
        lbN.setTextColor(Palette.TXT0);
        lbN.setTextSize(13);
        lbN.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        boolean notiOn = true;
        try {
            android.app.NotificationManager _nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 24 && _nm != null) notiOn = _nm.areNotificationsEnabled();
        } catch (Throwable ignore) { }
        TextView stN = new TextView(this);
        stN.setText(notiOn ? "已开" : "未开 · 点这里去开 ›");
        stN.setTextSize(13);
        stN.setTextColor(notiOn ? Palette.DOWN : Palette.WARN);
        stN.setPadding(dp(6), dp(6), dp(4), dp(6));
        stN.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent si = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    si.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(si);
                } catch (Throwable e) {
                    toast("到「设置 → 应用 → 缠论盯盘 → 通知」里打开");
                }
            }
        });
        rowN.addView(lbN);
        rowN.addView(stN);
        setBox.addView(rowN);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb2 = new TextView(this);
        lb2.setText("刷新间隔");
        lb2.setTextColor(Palette.TXT0);
        lb2.setTextSize(13);
        lb2.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        sp = new Spinner(this);
        String[] opts = {"60 秒", "3 分钟", "5 分钟", "15 分钟"};
        sp.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, opts));
        int cur = Store.interval(this);
        for (int i = 0; i < INTS.length; i++) if (INTS[i] == cur) sp.setSelection(i);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                Store.setInterval(StMainActivity.this, INTS[pos]);
                if (Store.auto(StMainActivity.this)) {
                    RefreshService.stopAuto(StMainActivity.this);
                    RefreshService.startAuto(StMainActivity.this);
                    AlarmReceiver.schedule(StMainActivity.this);
                }
                refreshStatus();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        row3.addView(lb2);
        row3.addView(sp);
        setBox.addView(row3);

        // —— 设置折叠：自动刷新 / 盘前简报 / 刷新间隔 三行原来横在股票池前面，首次进页要多滚一屏 ——
        final LinearLayout setBoxRef = setBox;
        final TextView setT = new TextView(this);
        setT.setText(SET_TITLE + "  ▸");
        setT.setTextSize(Ui.TS_NOTE);
        setT.setTextColor(Palette.TXT5);
        setT.setPadding(0, dp(6), 0, dp(2));
        setT.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hide = setBoxRef.getVisibility() == View.GONE;
                setBoxRef.setVisibility(hide ? View.VISIBLE : View.GONE);
                setT.setText(SET_TITLE + (hide ? "  ▴" : "  ▸"));
            }
        });

        // 8.40.0：操作说明从常驻一行长字改成点「?」看（原来这一行比池子标题还长）
        // 9.1.1：同屏几只票都是 0.00% 时最容易被误读成「没生效」，这里常驻四个字把口径钉住。
        TextView hint = new TextView(this);
        hint.setText("股票池  ?   净期望＝本股实测");
        hint.setTextColor(Palette.TXT5);
        hint.setTextSize(11);
        hint.setPadding(0, dp(10), 0, dp(4));
        hint.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hint.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(StMainActivity.this)
                        .setTitle("股票池怎么用")
                        .setMessage("点状态切换：等信号 → 已买 → 观察 → 放弃\n"
                                + "★ 置顶：置顶的票排在前面，且参与排序\n"
                                + "✕ 删除：从池子移除（不影响观察区历史）\n"
                                + "代码后面的数字＝净期望%（该票在所选窗口内 T+N 的实测均值，已扣 0.15%）\n"
                                + "　· 净期望跟着口径走：阈值页用阈值表，严格笔页用严格笔表，两边各算各的（已扣 0.15%）\n"
                                + "　· 六档一律用本股自己的实测均值，不再按样本量退回同格；前缀 ≈ 表示本股表里没有这只票、走本机估算\n"
                                + "　· 同一屏几只票都显示 0.00%，是各自的真实值就在 0 附近，不是同一个数\n"
                                + "　· 要看差异明显的档位，到详情页切近66/130/250日看胜率")
                        .setPositiveButton("知道了", null).show();
            }
        });
        // 9.9.1：全池横向比较的入口。池标题原本是一整行 TextView，这里包一层横排把按钮放到右端
        LinearLayout hdRow = new LinearLayout(this);
        hdRow.setOrientation(LinearLayout.HORIZONTAL);
        hdRow.setGravity(Gravity.CENTER_VERTICAL);
        hdRow.addView(hint);
        TextView allDiag = new TextView(this);
        allDiag.setText("全部诊断 ›");
        allDiag.setTextSize(10.5f);
        allDiag.setTextColor(Palette.ACCENT);
        allDiag.setPadding(dp(8), dp(10), 0, dp(4));
        allDiag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(StMainActivity.this, DiagListActivity.class));
            }
        });
        // 11.15.2：原来这里还有一个独立的「T+4·开」键，和「显示 N/6」里的 T+4 重复。
        // 一个开关管一件事，T+4 只留在「显示」里，标题行不再摆第二个键。
        // 11.15.1：逐项显示。一个入口 + 「N/6」，关掉几项一眼可见，不会出现"以为没有其实被藏了"
        dTg = new TextView(this);
        dTg.setTextSize(10.5f);
        dTg.setPadding(dp(8), dp(10), 0, dp(4));
        dTg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMenu(); }
        });
        hdRow.addView(dTg);
        applyShow();
        hdRow.addView(allDiag);
        root.addView(hdRow);

        poolBox = new LinearLayout(this);
        poolBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(poolBox);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(0, dp(6), 0, 0);
        addInput = new EditText(this);
        addInput.setHint("输入代码或名称，如 300613 / 富瀚微");
        addInput.setHintTextColor(Palette.TXT5);
        addInput.setTextColor(Palette.TXT0);
        addInput.setTextSize(13);
        addInput.setSingleLine(true);
        addInput.setInputType(InputType.TYPE_CLASS_TEXT);
        addInput.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView add = mkBtn("添加");
        add.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(42)));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doAdd(); }
        });
        addRow.addView(addInput);
        addRow.addView(add);
        root.addView(addRow);

        // —— 工具入口（小字链接，不再占按钮行）——
        LinearLayout rowTools = new LinearLayout(this);
        rowTools.setOrientation(LinearLayout.HORIZONTAL);
        rowTools.setPadding(0, dp(12), 0, dp(2));
        rowTools.addView(mkLink("资金观察", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(StMainActivity.this, LhbActivity.class)); }
        }));
        rowTools.addView(mkLink("复盘", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(StMainActivity.this, HistoryActivity.class)); }
        }));
        rowTools.addView(mkLink("说明", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(StMainActivity.this, HelpActivity.class)); }
        }));
        rowTools.addView(mkLink("备份/恢复", new View.OnClickListener() {
            @Override public void onClick(View v) { backupDialog(); }
        }));
        root.addView(rowTools);
        // 8.40.0：设置整组下沉到池子之后——首屏先给「今天该做什么 + 池子」，配置类不再插在中间
        root.addView(setT);
        root.addView(setBoxRef);
        // —— 胜率表地址：填电脑面板那个「http://<电脑局域网IP>:8899/wr.json」就能每天自动换表 ——
        setBox.addView(sec("数据源"));
        // 10.7.40：标题行回到老版本的长度——只放一句短状态（✓ 数据已最新 · 20261203 / ⚠ 未同版…），
        // 完整那张表（版本/口径/通道/快照日）挪到展开区第一行小字。之前把 WrSync.status() 整个塞进标题，
        // 十几个分段挤成一大坨，读不出「表到底新不新」，也把「地址与映射 ▸」挤到换行看不见。
        TextView wrh = new TextView(this);
        wrh.setText("胜率表（" + Fresh.head(this) + "）  ▸ 地址与映射");
        wrh.setTextSize(11);
        wrh.setTextColor(Palette.TXT5);
        wrh.setPadding(0, dp(12), 0, dp(2));
        setBox.addView(wrh);

        // 9.2.5：地址设置整组（备用地址 + 映射指针）一起折叠，点标题一次开合
        final LinearLayout wrBox = new LinearLayout(this);
        wrBox.setOrientation(LinearLayout.VERTICAL);
        // 10.7.40：展开区第一行给完整状态（版本/口径/通道/包内快照日/股性表），标题行不再兼这一职
        TextView wrFull = new TextView(this);
        // 10.7.41：完整性只追加一段，不新增行——「拉了几张、按哪批指纹、哪张不符」都在这里
        String chk = "";
        try { chk = WrSync.chkLine(this); } catch (Throwable ignore) { }
        wrFull.setText(chk.isEmpty() ? WrSync.status(this) : WrSync.status(this) + "\n" + chk);
        wrFull.setTextSize(10.5f);
        wrFull.setTextColor(Palette.TXT5);
        wrFull.setLineSpacing(dp(2), 1f);
        wrFull.setPadding(0, dp(2), 0, dp(2));
        wrBox.addView(wrFull);

        final LinearLayout wrRow = new LinearLayout(this);
        wrRow.setOrientation(LinearLayout.HORIZONTAL);
        wrRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText wrInput = new EditText(this);
        wrInput.setHint("留空也能用（用内置表）；要远程换表就点右边「自动找」");
        wrInput.setHintTextColor(Palette.TXT5);
        wrInput.setTextColor(Palette.TXT0);
        wrInput.setTextSize(12);
        wrInput.setSingleLine(true);
        wrInput.setText(WrSync.url(this));
        wrInput.setInputType(InputType.TYPE_CLASS_TEXT);
        wrInput.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView wrGo = mkBtn("拉表");
        wrGo.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(42)));
        wrGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                WrSync.setUrl(StMainActivity.this, wrInput.getText().toString());
                toast("正在拉表…");
                WrSync.refresh(StMainActivity.this, true, new Runnable() {
                    @Override public void run() { pullDone("拉表完成"); }
                });
            }
        });
        wrRow.addView(wrInput);
        TextView wrAuto = mkBtn("自动找");        wrAuto.setTextSize(11);
        wrAuto.setLayoutParams(new LinearLayout.LayoutParams(dp(62), dp(42)));
        wrAuto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.setEnabled(false);
                toast("正在同一 WiFi 里找电脑面板…约 3 秒");
                LanFind.find(StMainActivity.this, new LanFind.Cb() {
                    @Override public void on(String base, String dbg) {
                        v.setEnabled(true);
                        if (base == null) {
                            Toast.makeText(StMainActivity.this, dbg, Toast.LENGTH_SHORT).show();
                            new AlertDialog.Builder(StMainActivity.this)
                                    .setTitle("没找到电脑面板")
                                    .setMessage(dbg + "\n\n逐条确认：\n"
                                            + "1. 电脑开着、面板服务在跑\n"
                                            + "2. 手机和电脑连同一个 WiFi（不是移动数据）\n"
                                            + "3. 电脑防火墙放行 8899 入站\n"
                                            + "4. 路由器若开了「设备隔离 / AP 隔离」，两台机器互相看不见，要关掉\n\n"
                                            + "也可以在上面手填一次地址，填过就一直记住。")
                                    .setPositiveButton("知道了", null)
                                    .show();
                            return;
                        }
                        String u = base + "/wr.json";
                        wrInput.setText(u);
                        WrSync.setUrl(StMainActivity.this, u);
                        toast("找到 " + base);
                        WrSync.refresh(StMainActivity.this, true, new Runnable() {
                            @Override public void run() { pullDone("已按找到的地址拉表"); }
                        });
                    }
                });
            }
        });
        wrRow.addView(wrAuto);
        wrRow.addView(wrGo);
        wrBox.addView(wrRow);
        // 9.2.5：映射指针——填一次「地址永不变」的 latest.json，以后换表只覆盖那份文件，
        // 不用再重打包 APK。留空就完全按老路子走（内置 cdn_map），不影响任何现有逻辑。
        TextView ptrH = new TextView(this);
        ptrH.setText("映射指针（换表不发版）：填一份 latest.json 的固定地址，留空＝用内置表");
        ptrH.setTextSize(11);
        ptrH.setTextColor(Palette.TXT5);
        ptrH.setPadding(0, dp(10), 0, dp(2));
        wrBox.addView(ptrH);
        LinearLayout ptrRow = new LinearLayout(this);
        ptrRow.setOrientation(LinearLayout.HORIZONTAL);
        ptrRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText ptrInput = new EditText(this);
        ptrInput.setHint("https://…/latest.json");
        ptrInput.setHintTextColor(Palette.TXT5);
        ptrInput.setTextColor(Palette.TXT0);
        ptrInput.setTextSize(12);
        ptrInput.setSingleLine(true);
        ptrInput.setInputType(InputType.TYPE_CLASS_TEXT);
        ptrInput.setText(Store.prefs(this).getString(WrSync.K_PTRURL, ""));
        ptrInput.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView ptrGo = mkBtn("保存并拉");
        ptrGo.setTextSize(11);
        ptrGo.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(42)));
        ptrGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.prefs(StMainActivity.this).edit()
                        .putString(WrSync.K_PTRURL, ptrInput.getText().toString().trim()).apply();
                toast("已保存，正在按新映射拉表…");
                WrSync.refresh(StMainActivity.this, true, new Runnable() {
                    @Override public void run() { pullDone("已按新映射拉表"); }
                });
            }
        });
        ptrRow.addView(ptrInput);
        ptrRow.addView(ptrGo);
        wrBox.addView(ptrRow);

        // 9.3.2：指数清单也能改——加一个指数不必重打包，改这份就够（首页/指数页/小组件同源）
        TextView idxH = new TextView(this);
        idxH.setText("每行 [代码, 名称, 源 tx|em, 东财 secid]，最多 12 条。改完即刻生效，加指数不用重打包。");
        idxH.setTextSize(10.5f);
        idxH.setTextColor(Palette.TXT5);
        idxH.setPadding(0, dp(4), 0, 0);
        idxH.setLineSpacing(0, 1.25f);
        LinearLayout idxRow = new LinearLayout(this);
        idxRow.setOrientation(LinearLayout.HORIZONTAL);
        idxRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView idxInfo = new TextView(this);
        idxInfo.setText(idxBrief());
        idxInfo.setTextSize(11);
        idxInfo.setTextColor(Palette.TXT3);
        idxInfo.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView idxGo = mkBtn("编辑清单");
        idxGo.setTextSize(11);
        idxGo.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(42)));
        idxGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editIdxDialog(idxInfo); }
        });
        idxRow.addView(idxInfo);
        idxRow.addView(idxGo);
        setBox.addView(wrBox);
        wrBox.setVisibility(android.view.View.GONE);   // 默认收起：主屏只答「今天做哪只」
        // 9.3.3：清单单独一节，不再埋在「地址设置」折叠里——加指数是常做的事，不该藏在两层之下
        // 10.7.37：9.3.3 那一版把「清单」插在了「胜率表 ▸ 地址与映射」标题和它的内容之间，
        // 点标题展开后，「备用地址 / 拉表 / 自动找 / 映射指针」整组跑到「清单」块下面去，
        // 看起来就是「拉表按钮没了」。顺序改回：标题 → 折叠内容 → 清单。
        setBox.addView(sec("清单"));
        setBox.addView(idxRow);
        setBox.addView(idxH);

        // 8.19.0：模型线证据开关（默认开）。关掉只是不显示，判定与名单一律不受影响
        setBox.addView(sec("开关与工具"));
        final TextView modelTgl = new TextView(this);
        modelTgl.setTextSize(11);
        modelTgl.setTextColor(Palette.TXT5);
        modelTgl.setPadding(0, dp(10), 0, dp(2));
        modelTgl.setText(ModelPick.toggleText(this));
        modelTgl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nv = !ModelPick.on(StMainActivity.this);
                ModelPick.setOn(StMainActivity.this, nv);
                modelTgl.setText(ModelPick.toggleText(StMainActivity.this));
                toast(nv ? "模型线证据已打开" : "模型线证据已关闭");
            }
        });
        setBox.addView(modelTgl);
        wrh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hide = wrBox.getVisibility() == android.view.View.GONE;
                wrBox.setVisibility(hide ? android.view.View.VISIBLE : android.view.View.GONE);
            }
        });

        LinearLayout rowTools2 = new LinearLayout(this);
        rowTools2.setOrientation(LinearLayout.HORIZONTAL);
        rowTools2.setPadding(0, dp(2), 0, dp(2));
        rowTools2.addView(mkLink("电池白名单", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                try { startActivity(i); } catch (Exception e) { toast("请到设置-电池-应用耗电管理里允许后台"); }
            }
        }));
        rowTools2.addView(mkLink("自启动", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent i = new Intent();
                    i.setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity");
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        Intent i = new Intent();
                        i.setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity");
                        startActivity(i);
                    } catch (Exception e2) {
                        toast("请在手机管家-应用启动管理中允许“缠论盯盘”自启动");
                    }
                }
            }
        }));
        rowTools2.addView(mkLink("加卡片", new View.OnClickListener() {
            @Override public void onClick(View v) { pinGuide(); }
        }));
        setBox.addView(rowTools2);

        setContentView(sc);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);

        if (Store.auto(this)) {
            RefreshService.startAuto(this);
            AlarmReceiver.schedule(this);
        }
        rebuildPool();
        refreshStatus();
    }

    // ================= 8.11.0 全局口径：进去选一次，之后首页顶部随时能改 =================
    // 8.12.0：条上同时摆两套的当日只数，不用来回切才知道另一套有几只；有本地缓存的标「已算」
    void refreshBiBar() {
        if (cap0 == null || cap1 == null) return;
        int nz = Data.pickCountOf(0), ns = Data.pickCountOf(1);
        boolean s = Data.BID == 1;
        cap0.setText(nz < 0 ? "6%阈值 ?" : ("6%阈值 " + nz));
        cap1.setText(ns < 0 ? "严格笔 ?" : ("严格笔 " + ns));
        styleSeg(cap0, !s, Palette.ACCENT);
        styleSeg(cap1, s, Palette.DOWN);
        // 两套名单不是同一天（某一套跑失败/还没跑）时，两段只数不可比，胶囊描边转琥珀
        boolean mix = !Data.PKDAY.isEmpty() && !Data.SPDAY.isEmpty() && !Data.PKDAY.equals(Data.SPDAY);
        biCap.setBackground(mix ? Ui.bg(Palette.TINT_KEY_DIM, Palette.KEY_40, Ui.R_BTN, this) : Ui.bg(Palette.FLAT, Palette.FLAT_LINE, Ui.R_BTN, this));
        biCap.setContentDescription(mix ? "当前口径 " + Data.biTagFull() + "，两套名单非同日" : "当前口径 " + Data.biTagFull());
    }

    /** 胶囊的一段：实心＝当前口径，透明＝另一套（数字是各自当日候选只数） */
    TextView capSeg() {
        TextView v = new TextView(this);
        v.setTextSize(10.5f);
        v.setTypeface(null, Typeface.BOLD);
        v.setPadding(dp(9), dp(4), dp(9), dp(4));
        v.setGravity(Gravity.CENTER);
        return v;
    }

    void styleSeg(TextView v, boolean on, int c) {
        // 8.40.11：未选中段原来底色/描边全透明，在深色条里跟选中段糊成一片，看着像「两个都没状态」
        v.setTextColor(on ? Palette.BG : Palette.TXT3);
        v.setBackground(on ? Ui.bg(c, c, Ui.R_BTN, this) : Ui.bg(Palette.CLEAR, Palette.LINE, Ui.R_BTN, this));
    }

    void askBi() {
        final boolean chosen = Store.prefs(this).getInt("bi_mode", -1) >= 0;
        int nz = Data.pickCountOf(0), ns = Data.pickCountOf(1);
        final String z = nz < 0 ? "名单未拉到" : ("候选 " + nz + " 只");
        final String st = ns < 0 ? "名单未拉到" : ("候选 " + ns + " 只");
        // 8.32.3：原 AlertDialog 用 setMessage+setItems 组合，部分 ROM 上选项行不渲染（首装直接卡死）。
        // 改为自定义弹窗，两个选项显式画出来，不依赖平台 ListView 测量。
        final android.app.Dialog dlg = new android.app.Dialog(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_CARD, this));
        TextView vtitle = new TextView(this);
        vtitle.setText(chosen ? "换一套口径" : "进软件先选一套口径");
        vtitle.setTextSize(18);
        vtitle.setTypeface(null, Typeface.BOLD);
        vtitle.setTextColor(Palette.TXT0);
        box.addView(vtitle);
        TextView vmsg = new TextView(this);
        // 8.40.0：说明从三句压成一句（标题右侧胶囊就是开关，长按可再打开本说明）
        vmsg.setText("两套各算各的：池子、中枢宽窄、判定表都不同，票和胜率不混算。"
                + "右上胶囊＝开关，实心那段是当前口径。");
        vmsg.setTextSize(Ui.TS_BODY);
        vmsg.setTextColor(Palette.CODE);
        vmsg.setLineSpacing(dp(2), 1f);
        vmsg.setPadding(0, dp(8), 0, dp(12));
        box.addView(vmsg);
        biOptRow(box, "6% 阈值（zigzag）", z + "　候选多、中枢窄、进出快", Palette.ACCENT, 0, dlg);
        biOptRow(box, "标准缠论笔（严格笔）", st + "　候选少、中枢宽、只认成形笔", Palette.DOWN, 1, dlg);
        if (chosen) {
            TextView vcancel = new TextView(this);
            vcancel.setText("取消");
            vcancel.setTextSize(13);
            vcancel.setTextColor(Palette.CODE);
            vcancel.setGravity(Gravity.CENTER);
            vcancel.setPadding(0, dp(10), 0, 0);
            vcancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); }
            });
            box.addView(vcancel);
            dlg.setCancelable(true);
        } else {
            dlg.setCancelable(false);
        }
        dlg.setContentView(box);
        dlg.show();
    }

    /** 8.32.3：口径弹窗里的一个选项行（标题+副说明），点了关弹窗并应用该口径 */
    /** 10.7.5：池行新增陈列总开关。闪退排查期间先关掉，退回 10.6.0 的池行；
     *  确认稳定后再一档一档打开，不要一次全开——一次全开再崩就不知道是哪个。 */
    // 10.7.6：拆三档放行，一次只开一档——整块一起开崩了也不知道是哪句
    // 11.15.1：三个写死的档位常量已改成实例开关（pAmt / pHl / pVwap），接到池标题行「显示 N/6」

    /** 10.7.2：池行小字片段——亮度分档靠这里统一，页面里不再各写 setTextColor */
    /** 11.15.1：等宽数字。不等宽时 30 秒一刷，12.34 → 9.87 宽度变化会把整行往左带一下 */
    void tnum(TextView v) {
        try { v.setFontFeatureSettings("tnum"); } catch (Throwable ignore) { }
    }

    TextView pcell(String t, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(10f);
        v.setSingleLine(true);
        v.setIncludeFontPadding(false);
        v.setTextColor(color);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        tnum(v);
        // 10.7.9：显式给布局参数。父容器可能是 Flow，也可能是 LinearLayout，两边都吃得下这型
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return v;
    }

    /** 10.7.0：成交额 今/昨，单位亿，只写一次；缺一边就只写有的那个 */
    /** 11.4.1：成交额改成「今x.x/昨y.y亿」。
     *  旧写法「8.3/6.1亿」看不出哪边是今天——盘中读者会把左边当"今天的量到现在为止"，
     *  而它其实是缓存里上一个交易日的全天额。加两个字，四种歧义一次消掉。 */
    /** 11.4.1：1 位小数时 0.9 亿要涨到 1.0 才变，盘中看着像不动。10 亿以内给两位 */
    String amt1(double v) { return Fmt.fmt(v, v < 10 ? 2 : 1); }

    String amtPair(double t, double p) { return amtPair(t, p, false); }

    /** 11.6.5：非交易日/盘前，T 日前缀用「收」、T-1 用「前」，不再冒充「今/昨」 */
    String amtPair(double t, double p, boolean off) {
        String a = off ? "收" : "今", b = off ? "前" : "昨";
        if (t > 0 && p > 0) return a + amt1(t) + "/" + b + amt1(p) + "亿";
        if (t > 0) return a + amt1(t) + "亿";
        if (p > 0) return b + amt1(p) + "亿";
        return "";
    }

    void biOptRow(LinearLayout box, String head, String sub, int color, final int which, final android.app.Dialog dlg) {
        TextView opt = new TextView(this);
        opt.setText(head + "\n" + sub);
        opt.setTextSize(13.5f);
        opt.setTextColor(color);
        opt.setPadding(dp(12), dp(10), dp(12), dp(10));
        opt.setBackground(Ui.bg(Palette.BTN, Palette.EDGE_HARD, Ui.R_BTN, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        opt.setLayoutParams(lp);
        opt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); applyBi(which); }
        });
        box.addView(opt);
    }

    void applyBi(int d) {
        if (d == Data.BID) { recreate(); return; }
        {
            Store.prefs(this).edit().putInt("bi_mode", d).apply();
            boolean ok = Data.setBi(d);
            // 切到严格笔但本机还没拉过那份名单 → 立刻强拉一次，不等 6 小时节流
            if (d == 1 && !ok) WrSync.refresh(this, true, null);
            // 8.12.0：两套本地缓存各存各的。切到已经算过的那套直接可用；
            // 只有这套还没有自己的缓存（或口径戳对不上）才重算，避免每次切换都白等 20~40 秒
            boolean needCalc = !Store.hasCache(this, d);
            if (needCalc) RefreshService.startOnce(this, true);
            toast(!ok ? ("已切到 " + Data.biTagFull() + "，正在补拉这份名单，先按本地算")
                    : needCalc ? ("已切到 " + Data.biTagFull() + "，这套还没算过，正在重算（20~40 秒）")
                    : ("已切到 " + Data.biTagFull() + "，用的是这套自己的缓存"));
        }
        // 8.14.0：首页也分家了——不是 recreate 自己，而是进另一套首页
        startActivity(Router.same(this, d, Router.K_MAIN));
        finish();
    }

    final java.util.HashMap<String, double[]> livePx = new java.util.HashMap<String, double[]>();
    final java.util.HashMap<String, TextView[]> poolPx = new java.util.HashMap<String, TextView[]>();
    // 11.4.1：{昨日成交额(亿), 昨日均价}。实时刷新只改「今天」那几个数，昨日的参照值从这里取
    final java.util.HashMap<String, double[]> poolPrev = new java.util.HashMap<String, double[]>();

    final android.os.Handler pxH = new android.os.Handler();
    Runnable pxTick;
    // 11.5.6：上一次画出来的票集合，用来算「这次新增了谁」
    final java.util.HashSet<String> p5Known = new java.util.HashSet<String>();


    /** 池内现价跟随实时：一次批量取，失败就退回快照价（不明说实时） */
    void refreshLivePx() {
        // 11.8.13：非交易时段不再整段跳过——原来周末/节假日这里第一行就 return，
        // 指数一次都不刷，缺口一旦形成就永久留到下一个交易日。非交易时段只刷指数（10 分钟一次），
        // 不动池内报价，交易逻辑一行没变。
        if (!Data.isTradingSession()) { idxTickIdle(); return; }
        // 11.5.6：只给「屏幕上真的画出来的行」补昨量，每轮最多补 6 只
        final java.util.List<String> vis = new java.util.ArrayList<String>(poolPx.keySet());
        new Thread(new Runnable() { @Override public void run() {
            try { DataPrev.ensureP5Batch(vis, 6); } catch (Throwable ignore) { }
            java.util.List<String> cs = new java.util.ArrayList<String>();
            for (String[] pr : Data.poolList(StMainActivity.this)) cs.add(pr[0]);
            final java.util.HashMap<String, double[]> m = PickTrack.quoteBatch(cs);
            // 8.39.9：指数也在这条线上走一遍——原来指数只在全量刷新时更新，
            // 两次全量之间横排一直是旧点位，看起来就是「没刷新」
            final boolean idxOk = Data.tickIdx(StMainActivity.this);
            if (m.isEmpty() && !idxOk) return;
            runOnUiThread(new Runnable() { @Override public void run() {
                livePx.putAll(m);
                applyLivePx();
                if (idxOk) { try { renderMarket(); } catch (Throwable ignore) { } }
                pxH.removeCallbacksAndMessages(null);
                if (pxTick != null) pxH.postDelayed(pxTick, 10000);
            } });
        } }).start();
    }

    long idxIdleAt = 0L;

    /** 11.8.13：非交易时段的指数保活——60 秒一轮巡检、真正取数按 10 分钟节流。
     *  只写缓存并重画指数卡，不碰池内报价；周末挂一晚也不会把接口刷爆。 */
    void idxTickIdle() {
        pxH.removeCallbacksAndMessages(null);
        if (pxTick != null) pxH.postDelayed(pxTick, 60000);
        long now = System.currentTimeMillis();
        if (now - idxIdleAt < 600000L) return;
        idxIdleAt = now;
        new Thread(new Runnable() { @Override public void run() {
            final boolean ok = Data.tickIdx(StMainActivity.this);
            if (!ok) return;
            runOnUiThread(new Runnable() { @Override public void run() {
                try { renderMarket(); } catch (Throwable ignore) { }
            } });
        } }).start();
    }

    /** 只改价文本，不重建池子：避免每 30 秒滚动位置跳回顶部 */
    void applyLivePx() {        int nowHm = DataPrev.hmOf(Fmt.now());   // 11.5.4：一轮只取一次时刻
        for (java.util.Map.Entry<String, double[]> en : livePx.entrySet()) {
            double[] v = en.getValue();
            if (v == null || v.length < 3 || v[2] <= 0) {
                // 11.8.13：停牌票不再每轮去问，价保持上一次的；涨跌位写「停牌」，不装成 -- 也不装成实时
                if (v != null && PickTrack.susMarked(en.getKey())) {
                    TextView[] r0 = poolPx.get(en.getKey());
                    if (r0 != null && r0.length > 1 && r0[1] != null) {
                        r0[1].setText("停牌");
                        r0[1].setTextColor(Palette.TXT4);
                    }
                }
                continue;
            }
            TextView[] ref = poolPx.get(en.getKey());
            if (ref == null) continue;
            double cg = v[1] > 0 ? (v[2] / v[1] - 1) * 100 : 0;
            int col = Num.c(cg);
            if (ref[0] != null) {
                ref[0].setText(Fmt.fmt(v[2], 2));
                ref[0].setTextColor(col);
            }
            if (ref[1] != null) {
                ref[1].setText(Num.pct(cg));
                ref[1].setTextColor(col);
            }
            // 11.4.1：金额和均价也走这条 30 秒的线。原来只刷价格，
            // 所以早上看到「8.3 亿」其实是缓存里昨天收盘的全天额，一天都不动
            double amtP = 0, vwapP = 0;
            double[] pv = poolPrev.get(en.getKey());
            if (pv != null) { amtP = pv[0]; vwapP = pv[1]; }
            // 11.5.4：昨同刻量 = 昨日 1 分钟 K 中「时刻 ≤ 现在」的整根累加。拿不到就不给倍率
            double prevVol = DataPrev.prevSameVol(en.getKey(), nowHm);
            double amt = v.length > 4 ? v[4] : 0;
            double vol = v.length > 3 ? v[3] : 0;
            if (ref.length > 2 && ref[2] != null && amt > 0) {
                ref[2].setText(amtPair(amt, amtP));
            }
            if (ref.length > 3 && ref[3] != null && amt > 0 && vol > 0) {
                ref[3].setText(Fmt.fmt(amt * 1e8 / vol, 2));
            }
            // 11.4.1：成交量本身（诊断摘要行右端「1.62× · 1287/1054万手」）也要跟着走，
            // 否则金额动了、量还停在扫描那一刻，两个数互相打脸
            if (ref.length > 4 && ref[4] != null && vol > 0) {
                // 11.5.7：拼装收口到 Diagnose.volLine，页面不再自己拼「×」和「万手」
                ref[4].setText(Diagnose.volLine(vol, prevVol));
            }
        }
    }

    // 11.15.1：池行逐项显示开关。原来 POOL_AMT / POOL_VWAP / POOL_HL 是写死的常量，
    // 想少看两行只能等我发版；现在接到池标题行的「显示 N/6」里，用户自己开关，立刻重画。
    boolean pAmt = true, pVr = true, pSum = true, pVwap = false, pHl = false;
    TextView dTg;   // 池标题行唯一的显示入口「显示 N/6」（11.15.2 起 T+4 也并入这里）
    // 10.7.19：池行最后一行（均价/高低/振幅）可以整行收起——平时看状态和量能就够，要细看再展开
    boolean poolX = true;
    // 10.7.19：首屏只画这么多行，剩下的点"再看"追加。原先把整池一次性 addView，
    // 600 只时布局耗时和内存都在主线程上堆着，低端机容易卡死
    int poolLimit = 60;

    /** 当前开着几项（含 T+4）。标题上常驻这个数，藏了东西不至于看不见 */
    int showN() {
        int n = 0;
        if (pAmt) n++;
        if (pVr) n++;
        if (pSum) n++;
        if (pVwap) n++;
        if (pHl) n++;
        if (poolX) n++;
        return n;
    }

    void applyShow() {
        if (dTg != null) {
            dTg.setText("显示 " + showN() + "/6");
            dTg.setTextColor(showN() >= 6 ? Palette.ACCENT : Palette.TXT4);
        }
        if (poolBox != null) rebuildPool();   // onCreate 阶段 poolBox 还没建，跳过，后面的首画照常
    }

    void saveShow() {
        Store.prefs(this).edit()
                .putBoolean("poolamt", pAmt).putBoolean("poolvr", pVr).putBoolean("poolsum", pSum)
                .putBoolean("poolvwap", pVwap).putBoolean("poolhl", pHl).putBoolean("poolx", poolX)
                .apply();
    }

    void showMenu() {
        final String[] it = {"极简：只剩名字 + 代码", "标准：额 · 量比 · 摘要 · T+4",
                "详尽：六项全开", "逐项勾选…"};
        new AlertDialog.Builder(this).setTitle("股票池显示")
                .setItems(it, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (w == 3) { pickEach(); return; }
                        if (w == 0) { pAmt = false; pVr = false; pSum = false; pVwap = false; pHl = false; poolX = false; }
                        if (w == 1) { pAmt = true; pVr = true; pSum = true; pVwap = false; pHl = false; poolX = true; }
                        if (w == 2) { pAmt = true; pVr = true; pSum = true; pVwap = true; pHl = true; poolX = true; }
                        saveShow();
                        applyShow();
                    }
                }).show();
    }

    void pickEach() {
        final String[] nm = {"成交额（今 / 昨）", "量比 · 量", "诊断摘要一句话",
                "均价（今 / 昨）", "最高 · 最低 · 振幅", "T+4 中位 · 上限"};
        final boolean[] sel = {pAmt, pVr, pSum, pVwap, pHl, poolX};
        new AlertDialog.Builder(this).setTitle("逐项显示")
                .setMultiChoiceItems(nm, sel, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override public void onClick(DialogInterface d, int w, boolean c) { sel[w] = c; }
                })
                .setPositiveButton("应用", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        pAmt = sel[0]; pVr = sel[1]; pSum = sel[2];
                        pVwap = sel[3]; pHl = sel[4]; poolX = sel[5];
                        saveShow();
                        applyShow();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    void rebuildPool() {
        poolBox.removeAllViews();
        poolPx.clear();
        poolPrev.clear();
        JSONObject nm = new JSONObject();
        try { nm = new JSONObject(Store.names(this)); } catch (Exception ignore) { }
        java.util.HashMap<String, double[]> pxq = new java.util.HashMap<String, double[]>();
        java.util.HashMap<String, JSONObject> rowq = new java.util.HashMap<String, JSONObject>();
        try {
            JSONObject cj = new JSONObject(Store.cache(this));
            JSONArray cr = cj.optJSONArray("rows");
            for (int i = 0; i < cr.length(); i++) {
                JSONObject o = cr.getJSONObject(i);
                String cd = o.optString("code");
                if (!nm.has(cd)) nm.put(cd, o.optString("name", ""));
                rowq.put(cd, o);   // 8.24.0：行内净期望要读 t1/bonus，先留一份
                if (o.optDouble("price") > 0) pxq.put(cd, new double[]{o.optDouble("price"), o.optDouble("chgp")});
            }
        } catch (Exception ignore) { }
        for (java.util.Map.Entry<String, double[]> en : livePx.entrySet()) {   // 实时价优先
            double[] v = en.getValue();
            if (v != null && v[2] > 0) pxq.put(en.getKey(), new double[]{v[2], v[1] > 0 ? (v[2] / v[1] - 1) * 100 : 0});
        }
        List<String[]> rows = Data.poolList(this);
        // 8.24.1：置顶真的置顶。8.9.x 起 ★ 只改写池子里的 pin 位、只换图标，从不参与排序，
        // 点一下除了星变实心没有任何反馈——桌面卡片（WidgetProvider）反而排了。这里补上，稳定排序不动同组内顺序。
        java.util.Collections.sort(rows, new java.util.Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                boolean pa = a != null && a.length > 2 && "1".equals(a[2]);
                boolean pb = b != null && b.length > 2 && "1".equals(b[2]);
                if (pa == pb) return 0;
                return pa ? -1 : 1;
            }
        });
        final java.util.Map<String, String> prevMap = Store.diagPrevMap(this);
        final int[] changedN = new int[]{0};
        int _drawn = 0;
        for (final String[] pr : rows) {
            // 10.7.19：首屏只画 poolLimit 行，剩下的点下面「再看」追加
            if (_drawn >= poolLimit) break;
            _drawn++;
            final String code = pr[0];
            // 11.4.1：这两个引用要留到行尾交给 poolPx，实时刷新才能改到金额和均价
            TextView _amtTv = null, _vwapTv = null, _volTv = null;
            // 11.5.7：pr[1] 原读入 status 但从未渲染（状态已并入摘要行与右侧竖条），删掉死变量
            final boolean pinV = "1".equals(pr[2]);
            String name = nm == null ? "" : nm.optString(code, "").trim();
            boolean hasName = !name.isEmpty() && !name.equals(code);
            if (!hasName) name = code;

            // 8.46.13：卡片外包一层竖排——上面仍是原来那行，下面加一条全宽小字挂三口径。
            // 横排里已经挤了 名字/代码/净期望/价格/状态/★/✕，左侧只剩约 118dp，塞不进去。
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable rgd = new GradientDrawable();
            rgd.setColor(Palette.CARD);
            rgd.setCornerRadius(dp(10));
            rgd.setStroke(dp(1), Palette.LINE);
            card.setBackground(rgd);
            card.setPadding(dp(10), dp(7), dp(6), dp(7));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            card.setLayoutParams(rlp);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            card.addView(row);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            // 8.24.9：名字独占一行，行内不再有任何其他控件——五次被裁（8.24.1~8.24.8）的根因都是
            // 「134dp 里塞一个可变宽名字 + 一个可变宽数字」，现在数字搬到代码行，这一行只剩名字。
            TextView nmv = new TextView(this);
            nmv.setText(pinV ? "\u2191 " + name : name);
            nmv.setTextSize(15);
            nmv.setTextColor(Palette.TXT0);
            nmv.setTypeface(null, Typeface.BOLD);
            nmv.setSingleLine(true);
            nmv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nmv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout nmRow = new LinearLayout(this);
            nmRow.setOrientation(LinearLayout.HORIZONTAL);
            nmRow.setGravity(Gravity.CENTER_VERTICAL);
            nmRow.addView(nmv);
            // 9.10.5：持仓且有成本价时，名字右侧挂浮盈；名字让出约 54dp，仍远好过原来的三个按钮
            final String _hs0 = Store.holdSince(this, code);
            double _cost = Store.holdCost(this, code);
            int _pos = Store.holdPos(this, code);
            if (!_hs0.isEmpty() && _pos > 0 && _pos < 100) {
                TextView ptag = new TextView(this);
                ptag.setText(_pos == 25 ? "底" : _pos == 50 ? "半" : "重");
                ptag.setTextSize(9f);
                ptag.setTextColor(Palette.TXT3);
                ptag.setSingleLine(true);
                ptag.setPadding(dp(3), 0, 0, 0);
                nmRow.addView(ptag);
            }
            double[] _pq = pxq.get(code);
            if (!_hs0.isEmpty() && _cost > 0 && _pq != null && _pq[0] > 0) {
                double _gain = (_pq[0] / _cost - 1) * 100;
                boolean _up = _gain >= 0;
                TextView gpill = new TextView(this);
                gpill.setText("浮" + Num.pct(_gain, 1));
                gpill.setTextSize(9f);
                gpill.setTextColor(_up ? Palette.UP : Palette.DOWN);
                gpill.setSingleLine(true);
                gpill.setGravity(Gravity.CENTER);
                gpill.setBackground(Ui.bg(Palette.BTN, _up ? Palette.TINT_UP : Palette.TINT_DOWN, Ui.R_BTN, this));
                gpill.setPadding(dp(4), dp(1), dp(4), dp(1));
                LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                glp.leftMargin = dp(5);
                gpill.setLayoutParams(glp);
                nmRow.addView(gpill);
            }
            left.addView(nmRow);
            String[] nt = Data.netTag(rowq.get(code));
            // 8.24.9：净期望挪到代码行——这一行只有 6 位代码，横向空间富余，带「%」也不会被裁；
            // 名字行交还给名字独占（8.24.1~8.24.8 五次被裁，全是名字行塞不下两个可变宽元素）。
            LinearLayout hrow = new LinearLayout(this);
            hrow.setOrientation(LinearLayout.HORIZONTAL);
            hrow.setGravity(Gravity.CENTER_VERTICAL);
            TextView cdv = new TextView(this);
            cdv.setText(hasName ? code : "名称待取 " + code);
            cdv.setTextSize(11);
            cdv.setTextColor(Palette.TXT5);
            hrow.addView(cdv);
            // 10.7.18：诊断对象在这里先建好，整行所有陈列都从它取数。
            // 原来成交额、较昨、高低、均价各自去 JSON 里 optDouble，同一只票要摸十几次 map，
            // 池子一大就是主线程上的纯浪费；而 Diagnose.of 本来就要把这份 JSON 过一遍。
            final JSONObject _dj = rowq.get(code);
            final Diagnose _dg0 = _dj == null ? null : Diagnose.of(_dj);
            // 11.4.0：板块名换 board.json 的细分行业（与名单 bname 同一套），表缺失才回退 ind。
            // 位置不变：贴代码后、纯蓝小字，代码行余量约 50dp，超了由 bkChip 自己截断。
            if (_dj != null) {
                TextView bkc = Ui.bkChip(this, code, _dj.optString("ind", ""),
                        _dj.optDouble("bchg", Double.NaN));
                if (bkc != null) {
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    blp.leftMargin = dp(4);
                    bkc.setLayoutParams(blp);
                    hrow.addView(bkc);
                }
            }
            // 10.7.0：成交额（今/昨，亿）紧跟代码——「多少亿」先看规模，再看净期望
            double _aT = 0, _aP = 0;
            try {
                if (_dg0 != null) { _aT = _dg0.amt; _aP = _dg0.amtP; }
            } catch (Throwable ignore) { }   // 10.7.3：新增的陈列字段一律不许把首页拖死
            if (pAmt && (_aT > 0 || _aP > 0)) {
                TextView atv = new TextView(this);
                atv.setText(amtPair(_aT, _aP, _dg0 != null && _dg0.offDay()));
                atv.setTextSize(10f);
                atv.setSingleLine(true);
                atv.setTextColor(Palette.TXT5);
                atv.setPadding(dp(6), 0, 0, 0);
                tnum(atv);
                hrow.addView(atv);
                _amtTv = atv;
            }
            // 11.4.1：昨额/昨均价留给 30 秒刷新当参照——今天那两个数每次重画，昨天的不动
            try {
                double _vpn = _dg0 != null ? _dg0.vPrev : 0;
                poolPrev.put(code, new double[]{_aP, _dg0 != null ? _dg0.vwapP : 0, _vpn});
            } catch (Throwable ignore) { }
            if (nt != null) {
                boolean pos = "1".equals(nt[1]);
                TextView npill = new TextView(this);
                // 「≈」保留：它是「本机估算 vs 名单真值」的分界；窗口 T+N 与「净」字在池标题行说明一次。
                npill.setText(("1".equals(nt[2]) ? "" : "≈") + nt[0]);
                npill.setTextColor(pos ? Palette.UP : Palette.DOWN);
                npill.setTextSize(9f);
                npill.setSingleLine(true);
                npill.setGravity(Gravity.CENTER);
                npill.setBackground(Ui.bg(Palette.BTN, pos ? Palette.TINT_UP : Palette.TINT_DOWN, Ui.R_BTN, this));
                npill.setPadding(dp(5), dp(1), dp(5), dp(1));
                tnum(npill);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                nlp.leftMargin = dp(6);
                npill.setLayoutParams(nlp);
                hrow.addView(npill);
            }
            left.addView(hrow);
            // 9.8.1：诊断摘要上池行——扫一眼就知道这只票处在什么状态，不用点进详情翻到第五屏
            if (_dj != null && _dg0 != null) {
                // 10.7.3：一只票只算一次诊断（现已被 10.7.18 提到行首，见上）
                LinearLayout drow = new LinearLayout(this);
                drow.setOrientation(LinearLayout.HORIZONTAL);
                drow.setGravity(Gravity.CENTER_VERTICAL);
                drow.setPadding(0, dp(2), 0, 0);
                TextView dtv = new TextView(this);
                dtv.setText(_dg0.sub);
                dtv.setTextSize(10.5f);
                dtv.setTextColor(!_dj.optString("err", "").isEmpty() || _dj.optDouble("price", 0) <= 0
                        ? Palette.WARN : Palette.TXT5);
                // 9.9.0：不再单行省略——摘要被截成「上沿区 · 缩量…」等于没写，宁可换行占两行
                dtv.setSingleLine(false);
                dtv.setMaxLines(2);
                dtv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                // 11.15.1：摘要可关。关掉不等于把入口也关掉——留 weight 占位，右边的「诊断 ›」仍在原地
                boolean _anyD = false;
                if (pSum) {
                    drow.addView(dtv);
                    _anyD = true;
                } else {
                    View _sp = new View(this);
                    _sp.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), 1));
                    drow.addView(_sp);
                }
                // 10.5.0：量信息上池行——摘要右端「1.62× · 8.4亿」，右对齐、暗色，不抢名字和结论。
                // 口径：倍数 = 今日成交额 / 昨日成交额（volr 是「较20日中位」，不是较昨，别混）。
                double _amt = _dj.optDouble("amt", 0);
                boolean _hv1 = _dj.has("volr1") && _dj.optDouble("volr1", 0) > 0;
                double _vr = _dj.optDouble("vr1p", 0);
                boolean _hf = _dj.optInt("vr1full", 0) == 1;
                double _vt = _dj.optDouble("vt", 0), _vp = _dj.optDouble("vp", 0);
                // 11.6.6：非交易日走日线两日量对（T 全日量 vs T-1 全日量），同刻量比在周末没有「今天」可比
                double _vrd = _dj.optDouble("vrd", 0), _vpt = _dj.optDouble("vpt", 0);
                double _vq = _dj.optDouble("vq", 0);
                // 11.6.5：非交易日/盘前，「今天」不存在——量能格只给倍数（收 T ÷ 前 T-1），
                // 不再并列「今x/昨y万手」；额那一段已经在代码行按「收/前」交代过了。
                boolean _off = _dg0 != null && _dg0.offDay();
                if (pVr && (_amt > 0 || _hv1 || _vr > 0 || _vrd > 0)) {
                    StringBuilder vb = new StringBuilder();
                    if (_off) {
                        // 11.6.6：非交易日只有一条口径——T 与 T-1 都是全天量，两个绝对量一起上屏，
                        // 只给倍数等于让人猜 8 亿还是 800 万在比。同刻量比周末没有「今天」，绝不回退到它。
                        if (_vrd > 0) {
                            // 11.6.7：池行宽度只够一行，「收 X / 前 Y」会把状态列挤成两行、顶掉「诊断 ›」。
                            // 量对改走 volPair（单位只写一次）：1.18× · 11.9/10.1万手。
                            // 「收/前」的完整说法留在诊断页与详情页，池行靠上一行的额序（收…/前…）承接。
                            vb.append(Diagnose.mulTxt(_vrd));
                            if (_vq > 0) vb.append(" · ")
                                    .append(_vpt > 0 ? Diagnose.volPair(_vq, _vpt) : Diagnose.volTxt(_vq));
                        } else {
                            vb.append("量 —");   // 日线不足两根：宁可缺，不拿同刻假数顶
                        }
                    } else if (_vr > 0) {
                        // 10.6.0：同刻口径。倍数在前，今日量在后——池行只给一眼能比的数
                        vb.append(Diagnose.mulTxt(_vr));
                        // 11.5.7：今/昨那一段收口到 volPair，单位后缀只写一次
                        if (_vt > 0) vb.append(" · ").append(Diagnose.volPair(_vt, _vp));
                    } else if (_hv1) {
                        vb.append(Diagnose.mulTxt(_dj.optDouble("volr1", 0))).append(" · 全天");
                        if (_amt > 0) vb.append(" · ").append(Diagnose.amtTxt(_amt));
                    } else {
                        vb.append("--");
                        if (_amt > 0) vb.append(" · ").append(Diagnose.amtTxt(_amt));
                    }
                    TextView vtv = new TextView(this);
                    vtv.setText(vb.toString());
                    vtv.setTextSize(10f);
                    vtv.setSingleLine(true);
                    // 11.6.7：宁可显「…」也别硬裁半个字——量格是最后一个被压的元素，兜底交给它
                    vtv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    double _rv = _off ? _vrd : (_vr > 0 ? _vr : _dj.optDouble("volr1", 0));
                    vtv.setTextColor(_rv >= 1.30 ? Palette.KEY : Palette.TXT5);
                    vtv.setPadding(dp(6), 0, 0, 0);
                    tnum(vtv);
                    drow.addView(vtv);
                    _volTv = vtv;          // 11.4.1：留引用，30 秒线直接改这一格
                    _anyD = true;
                }
                // 9.10.14：变了就标一个「变」，不用进全池页才知道今天哪只换了状态
                String _sub = _dg0.sub;
                String _last = Store.lastSub(this, code);
                if (_last.isEmpty()) Store.setLastSub(this, code, _sub);   // 头一次见这票：只播种基线
                if (Store.changed(this, code) || (!_last.isEmpty() && !_last.equals(_sub))) {
                    changedN[0]++;
                    TextView chg = new TextView(this);
                    chg.setText("变");
                    chg.setTextSize(9f);
                    chg.setTextColor(Palette.WARN);   // 橙＝需注意，不是金＝动手
                    chg.setGravity(Gravity.CENTER);
                    chg.setBackground(Ui.bg(Palette.TINT_WARN, Palette.WARN_53, Ui.R_BTN, this));
                    chg.setPadding(dp(4), 0, dp(4), 0);
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    clp.leftMargin = dp(4);
                    chg.setLayoutParams(clp);
                    drow.addView(chg);
                    _anyD = true;
                }
                // 9.8.2：诊断入口。点它只开弹层，不进详情页——这是「扫」和「读」两条路
                TextView dbtn = new TextView(this);
                dbtn.setText("诊断 ›");
                dbtn.setTextSize(10.5f);
                dbtn.setTextColor(Palette.ACCENT);
                dbtn.setPadding(dp(8), dp(1), dp(2), dp(1));
                dbtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Store.clearChanged(StMainActivity.this, code);   // 看过了就不再标
                        DiagSheet.show(StMainActivity.this, _dj);
                    }
                });
                // 11.15.1：摘要和量都关了、也没有「变」时，这一行只剩一个链接，不再单独占一行
                if (_anyD) {
                    drow.addView(dbtn);
                    left.addView(drow);
                }

                // 10.7.0：均价与当日振幅。均价是「今天买的人平均成本」，最高最低给当天波动范围。
                // 只放池行，诊断页不加（那边已经很长）。
                Diagnose _gd = _dg0;
                try {
                boolean _shV = pVwap;    // 11.4.1：缺值不再整段消失，写「—」，至少能看出是没取到而不是没这项
                boolean _shH = pHl && _gd.hi > 0;
                if (_shV || _shH) {
                    // 10.7.2：按《配色规范》分亮度——标签五级灰（注脚）、数字三级灰并加粗（要读的数），
                    // 昨日均价再暗一档（是参照不是内容）。原来整行一个 TXT5，均价和名称分不开，等于没显示
                    Flow pf = new Flow(this);
                    pf.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    pf.setPadding(0, dp(1), 0, 0);
                    if (_shV) {
                        pf.addView(pcell("均 ", Palette.TXT5, false));
                        TextView vtv = pcell(_gd.vwapT > 0 ? Fmt.fmt(_gd.vwapT, 2) : "--", Palette.TXT3, true);
                        pf.addView(vtv);
                        _vwapTv = vtv;
                        if (_gd.vwapP > 0) {
                            pf.addView(pcell(_gd.offDay() ? " · 前 " : " · 昨 ", Palette.TXT5, false));
                            pf.addView(pcell(Fmt.fmt(_gd.vwapP, 2), Palette.TXT4, false));
                        }
                    }
                    if (_shH) {
                        pf.addView(pcell("　高 ", Palette.TXT5, false));
                        pf.addView(pcell(Fmt.fmt(_gd.hi, 2), Palette.TXT3, true));
                    }
                    if (_shH && _gd.lo > 0) {
                        pf.addView(pcell(" 低 ", Palette.TXT5, false));
                        pf.addView(pcell(Fmt.fmt(_gd.lo, 2), Palette.TXT3, true));
                    }
                    // 振幅 =（高-低）/低：当天摆动幅度，不跟昨收挂钩，跳空不算进去
                    if (_shH && _gd.lo > 0 && _gd.hi > _gd.lo) {
                        // 10.7.13：改除昨收，和行情软件、交易所口径一致（原来除最低价，跳空日会偏）
                        double amp = _gd.amp();
                        pf.addView(pcell("　幅 ", Palette.TXT5, false));
                        pf.addView(pcell(Fmt.fmt(amp, 1) + "%", amp >= 7 ? Palette.WARN : Palette.TXT4, amp >= 7));
                    }
                    left.addView(pf);
                }
                } catch (Throwable ignore) { }   // 10.7.3：这一行是纯陈列，出错宁可少一行，不许整页崩
            }
            // 8.25.0：分组不再占一行（首页信息密度优先），改成「长按票行 → 选分组」，数据与列表页筛选不动。

            left.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent di = Router.detail(StMainActivity.this, code);
                    di.putExtra("code", code);
                    startActivity(di);
                }
            });
            final String lname = name;
            left.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    // 9.10.4：★ 与 ✕ 从这里进——分组、置顶、删除三个都在长按里，行内不再摆按钮
                    final String[] ops = {"填持仓成本价", "设仓位", "设分组", pinV ? "取消置顶" : "置顶到最前", "从池中删除"};
                    new AlertDialog.Builder(StMainActivity.this)
                            .setTitle(lname + " · " + code)
                            .setItems(ops, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    if (w == 1) {
                                        final int cp = Store.holdPos(StMainActivity.this, code);
                                        final String[] pn = {"25%（底仓）", "50%（半仓）", "75%（重仓）", "100%（满仓）", "清除仓位"};
                                        int sel = cp == 25 ? 0 : cp == 50 ? 1 : cp == 75 ? 2 : (cp >= 100 || cp == 0) ? 3 : 3;
                                        new AlertDialog.Builder(StMainActivity.this)
                                                .setTitle(lname + " · 仓位")
                                                .setSingleChoiceItems(pn, sel, new DialogInterface.OnClickListener() {
                                                    @Override public void onClick(DialogInterface dd, int ww) {
                                                        int v = ww == 4 ? 0 : new int[]{25, 50, 75, 100}[ww];
                                                        Store.setHoldPos(StMainActivity.this, code, v);
                                                        if (v > 0 && Store.holdSince(StMainActivity.this, code).isEmpty()) {
                                                            Store.setHold(StMainActivity.this, code, true);
                                                            toast("已记持仓（今天 T+0）· 仓位 " + v + "%");
                                                        } else {
                                                            toast(ww == 4 ? "已清除仓位" : "仓位 " + v + "%");
                                                        }
                                                        rebuildPool();
                                                        dd.dismiss();
                                                    }
                                                }).show();
                                    } else if (w == 0) {
                                        double cur = Store.holdCost(StMainActivity.this, code);
                                        final android.widget.EditText et = new android.widget.EditText(StMainActivity.this);
                                        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                                                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
                                        et.setHint("买入均价，如 12.35");
                                        if (cur > 0) et.setText(Fmt.fmt(cur, 2));
                                        et.setPadding(dp(16), dp(10), dp(16), dp(10));
                                        new AlertDialog.Builder(StMainActivity.this)
                                                .setTitle(lname + " · 持仓成本价")
                                                .setMessage("只用于算浮盈和距止损，不参与任何口径。清空＝删除成本价。")
                                                .setView(et)
                                                .setNegativeButton("取消", null)
                                                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                                                    @Override public void onClick(DialogInterface dd, int ww) {
                                                        String t = et.getText().toString().trim();
                                                        double v = 0;
                                                        try { v = Double.parseDouble(t); } catch (Throwable ignore) { }
                                                        Store.setHoldCost(StMainActivity.this, code, v);
                                                        if (v > 0 && Store.holdSince(StMainActivity.this, code).isEmpty()) {
                                                            Store.setHold(StMainActivity.this, code, true);
                                                            toast("已记持仓（今天 T+0）· 成本 " + Fmt.fmt(v, 2));
                                                        } else if (v > 0) {
                                                            toast("成本 " + Fmt.fmt(v, 2));
                                                        } else {
                                                            toast("已清除成本价");
                                                        }
                                                        rebuildPool();
                                                        WidgetProvider.updateAll(StMainActivity.this);
                                                    }
                                                }).show();
                                    } else if (w == 2) {
                                        final String[] ks = {"main", "watch", "board", ""};
                                        final String[] nms = {"主线", "观察", "打板", "未分组"};
                                        new AlertDialog.Builder(StMainActivity.this)
                                                .setTitle(lname + " 设分组")
                                                .setItems(nms, new DialogInterface.OnClickListener() {
                                                    @Override public void onClick(DialogInterface dd, int ww) {
                                                        Store.setGroup(StMainActivity.this, code, ks[ww]);
                                                        rebuildPool();
                                                        WidgetProvider.updateAll(StMainActivity.this);
                                                        toast("分组：" + nms[ww]);
                                                    }
                                                }).show();
                                    } else if (w == 3) {
                                        Store.togglePin(StMainActivity.this, code);
                                        rebuildPool();
                                        WidgetProvider.updateAll(StMainActivity.this);
                                        toast(pinV ? "已取消置顶" : "已置顶，排到最前");
                                    } else {
                                        new AlertDialog.Builder(StMainActivity.this)
                                                .setTitle("删除确认")
                                                .setMessage("确定把 " + lname + "（" + code + "）从自选池删除？\n卡片上会同步消失，删除后只能手动再加回来。")
                                                .setNegativeButton("取消", null)
                                                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                                    @Override public void onClick(DialogInterface dd, int ww) {
                                                        Store.remove(StMainActivity.this, code);
                                                        stripCache(code);
                                                        rebuildPool();
                                                        WidgetProvider.updateAll(StMainActivity.this);
                                                        toast("已删除 " + lname);
                                                    }
                                                }).show();
                                    }
                                }
                            }).show();
                    return true;
                }
            });
            row.addView(left);

            // 11.4.1：先挂一份兜底引用（没有快照价时金额/均价照样能刷新），有价格再覆盖成完整的
            poolPx.put(code, new TextView[]{null, null, _amtTv, _vwapTv, _volTv});
            double[] pq = pxq.get(code);
            if (pq != null && pq[0] > 0) {
                boolean up = pq[1] >= 0;
                LinearLayout pxCol = new LinearLayout(this);
                pxCol.setOrientation(LinearLayout.VERTICAL);
                pxCol.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams pxp = new LinearLayout.LayoutParams(dp(68), LinearLayout.LayoutParams.WRAP_CONTENT);
                pxp.rightMargin = dp(6);
                pxCol.setLayoutParams(pxp);
                TextView pv = new TextView(this);
                pv.setText(Fmt.fmt(pq[0], 2));
                pv.setTextSize(15);
                pv.setTextColor(up ? Palette.UP : Palette.DOWN);
                pv.setTypeface(null, Typeface.BOLD);
                pv.setGravity(Gravity.CENTER);
                tnum(pv);
                pxCol.addView(pv);
                TextView pcv = new TextView(this);
                pcv.setText(Num.pct(pq[1]));
                pcv.setTextSize(10.5f);
                pcv.setTextColor(up ? Palette.UP : Palette.DOWN);
                pcv.setGravity(Gravity.CENTER);
                tnum(pcv);
                pxCol.addView(pcv);
                poolPx.put(code, new TextView[]{pv, pcv, _amtTv, _vwapTv, _volTv});
                row.addView(pxCol);
            }

            // 9.10.4：行内三个常驻控件（60dp 持仓块 + 40dp ★ + 40dp ✕）收成一条竖色条。
            // 名字行让出约 140dp；置顶/删除移进长按菜单，✕ 贴着持仓块的误触没了。
            // 竖条本身还能点：空仓点一下＝记持仓，持仓点一下＝清仓（和原来一致，步数没变多）。
            final String hs = Store.holdSince(StMainActivity.this, code);
            final int hdn = hs.isEmpty() ? -1 : Store.daysSince(StMainActivity.this, hs);
            final boolean hExp = hdn >= 4;
            TextView barTv = new TextView(this);
            barTv.setGravity(Gravity.CENTER);
            barTv.setTextSize(8.5f);
            barTv.setTextColor(Palette.TXT1);
            // 9.10.6：到期之外再补一种红——已跌破止损，别等到第 4 天才提示
            JSONObject _r0 = rowq.get(code);
            double _stop0 = _r0 == null ? 0 : _r0.optDouble("stop", 0);
            double[] _px0 = pxq.get(code);
            final boolean hBroken = !hs.isEmpty() && _stop0 > 0 && _px0 != null && _px0[0] > 0 && _px0[0] <= _stop0;
            barTv.setText(hs.isEmpty() ? "" : (hExp ? "到\n期" : hBroken ? "破\n位" : "T\n" + Math.max(0, hdn)));
            barTv.setLineSpacing(0f, 0.9f);
            GradientDrawable bgd = new GradientDrawable();
            bgd.setColor(hs.isEmpty() ? Palette.TINT_IDLE : (hExp ? Palette.UP : hBroken ? Palette.UP : Palette.HOLD));
            bgd.setCornerRadius(dp(2));
            barTv.setBackground(bgd);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    hs.isEmpty() ? dp(3) : dp(15), dp(30));
            blp.rightMargin = dp(5);
            barTv.setLayoutParams(blp);
            barTv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String now = Store.holdSince(StMainActivity.this, code);
                    if (now.isEmpty()) {
                        Store.setHold(StMainActivity.this, code, true);
                        toast("已记持仓 · 今天算 T+0，T+4 到期");
                    } else {
                        int d = Store.daysSince(StMainActivity.this, now);
                        Store.setHold(StMainActivity.this, code, false);
                        toast("已清仓" + (d >= 0 ? " · 持有 T+" + d : ""));
                    }
                    rebuildPool();
                    WidgetProvider.updateAll(StMainActivity.this);
                }
            });
            row.addView(barTv);

            // 8.46.13：三口径小字（和详情页三格、列表页迷你行同一张 maxexp.json）。
            // 取的是「这只票所在格子」的历史分布；票不在名单里、或那格没样本时退回全样本，并在前面写清楚。
            // 10.7.21/22：这行是池卡真正的最下面一行（T+4 中位…），由标题行「T+4」开关单独收起
            try {
                JSONObject ro = rowq.get(code);
                int _gi = Data.t1idx(ro == null ? "" : ro.optString("t1", ""));
                int _bi = ro == null ? -1 : ro.optInt("bonus", -1);
                int[] _mx = Data.maxCell(_gi, _bi);
                if (_mx != null && _mx[5] > 0) {
                    boolean _own = Data.maxCellOwn(_gi, _bi);
                    StringBuilder _sb = new StringBuilder();
                    _sb.append(_own ? "T+4 " : "全样本 T+4 ");
                    _sb.append("中位 ").append(Num.pct(_mx[0] / 100.0));
                    _sb.append(" · 不赚 ").append(Fmt.fmt(_mx[1] / 100.0, 1)).append("%");
                    _sb.append(" · 上限 ").append(Num.pct(_mx[2] / 100.0));
                    if (Data.maxFew(_gi, _bi)) _sb.append(" · 样本少");
                    TextView mxl = new TextView(this);
                    mxl.setText(_sb.toString());
                    mxl.setTextSize(10);
                    mxl.setTextColor(Palette.TXT5);
                    mxl.setSingleLine(true);
                    mxl.setPadding(0, dp(4), 0, 0);
                    if (poolX) card.addView(mxl);
                }
            } catch (Throwable ignore) { }

            poolBox.addView(card);
        }
        ensureNames(rows, nm);
        TextView cnt = new TextView(this);
        // 9.10.15：变了多少只写在计数行——省得为了看有没有变专门进全池页
        cnt.setText("共 " + rows.size() + " 只" + (changedN[0] > 0 ? " · " + changedN[0] + " 只诊断有变" : "")
                + (rows.size() > poolLimit ? " · 已显示 " + Math.min(poolLimit, rows.size()) : ""));
        cnt.setTextColor(Palette.TXT5);
        cnt.setTextSize(10);
        cnt.setPadding(0, dp(4), 0, 0);
        poolBox.addView(cnt);
        // 10.7.19：分屏渲染。一次画 60 行，看完这一段再追加，避免整池一次性布局
        if (rows.size() > poolLimit) {
            TextView more = new TextView(this);
            more.setText("再看 " + Math.min(60, rows.size() - poolLimit) + " 只（还有 " + (rows.size() - poolLimit) + "）");
            more.setTextSize(11);
            more.setTextColor(Palette.ACCENT);
            more.setGravity(Gravity.CENTER);
            more.setPadding(0, dp(8), 0, dp(8));
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    poolLimit += 60;
                    rebuildPool();
                }
            });
            poolBox.addView(more);
        }
        // 11.5.6：只给「这次新进屏幕的票」补昨量（加自选通常就 1 只，约 0.3 秒后台完成）。
        // 不放在无条件预取上：改分组、翻页、从详情返回都不会产生 diff，也就不会发请求。
        java.util.ArrayList<String> fresh = new java.util.ArrayList<String>();
        for (String c : poolPx.keySet()) if (!p5Known.contains(c)) fresh.add(c);
        p5Known.clear();
        p5Known.addAll(poolPx.keySet());
        if (!fresh.isEmpty()) {
            final java.util.List<String> fl = fresh;
            new Thread(new Runnable() { @Override public void run() {
                try { DataPrev.ensureP5Batch(fl, 4); } catch (Throwable ignore) { }
            } }).start();
        }
    }

    void stripCache(String code) {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray ra = j.optJSONArray("rows");
            JSONArray nr = new JSONArray();
            for (int i = 0; i < ra.length(); i++) {
                JSONObject o = ra.getJSONObject(i);
                if (!code.equals(o.optString("code"))) nr.put(o);
            }
            j.put("rows", nr);
            Store.setCache(this, j.toString());
        } catch (Exception ignore) { }
    }

    /** 名称缺失的票异步补名（同一只 6 小时内只试一次，避免请求风暴） */
    /** 输入名称/拼音：搜索后弹候选列表 */
    void searchAndAdd(final String q) {
        toast("搜索“" + q + "”…");
        new Thread(new Runnable() {
            @Override public void run() {
                final List<String[]> r = Data.search(q);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (r.isEmpty()) { toast("没搜到，换个关键词或输入 6 位代码"); return; }
                        String[] items = new String[r.size()];
                        for (int i = 0; i < r.size(); i++) items[i] = r.get(i)[1] + "  " + r.get(i)[0];
                        new AlertDialog.Builder(StMainActivity.this)
                                .setTitle("选择要加入的股票")
                                .setItems(items, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int which) {
                                        String cd = r.get(which)[0], nm2 = r.get(which)[1];
                                        if (Store.find(StMainActivity.this, cd) != null) {
                                            toast("已在股票池里：" + nm2);
                                            return;
                                        }
                                        Store.upsert(StMainActivity.this, cd, "observe", false);
                                        try {
                                            JSONObject o = new JSONObject(Store.names(StMainActivity.this));
                                            o.put(cd, nm2);
                                            Store.setNames(StMainActivity.this, o.toString());
                                        } catch (Exception ignore) { }
                                        addInput.setText("");
                                        rebuildPool();
                                        toast("已添加 " + nm2 + " " + cd);
                                        RefreshJob.runNow(StMainActivity.this);
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    void ensureNames(List<String[]> rows, JSONObject nm) {
        for (String[] pr : rows) {
            final String cd = pr[0];
            String v = nm == null ? "" : nm.optString(cd, "").trim();
            if (!v.isEmpty() && !v.equals(cd)) continue;
            long last = Store.prefs(this).getLong("nt_" + cd, 0);
            if (System.currentTimeMillis() - last < 6L * 3600 * 1000) continue;
            Store.prefs(this).edit().putLong("nt_" + cd, System.currentTimeMillis()).apply();
            new Thread(new Runnable() {
                @Override public void run() {
                    final String got = Data.fetchName(cd);
                    if (got == null || got.trim().isEmpty()) return;
                    try {
                        JSONObject o = new JSONObject(Store.names(StMainActivity.this));
                        o.put(cd, got.trim());
                        Store.setNames(StMainActivity.this, o.toString());
                    } catch (Exception ignore) { }
                    runOnUiThread(new Runnable() {
                        @Override public void run() { rebuildPool(); }
                    });
                }
            }).start();
        }
    }

    String groupCn(String g) {
        if ("main".equals(g)) return "主线";
        if ("watch".equals(g)) return "观察";
        if ("board".equals(g)) return "打板";
        return "未分组";
    }

    int groupColor(String g) {
        if ("main".equals(g)) return Palette.UP;
        if ("watch".equals(g)) return Palette.ACCENT;
        if ("board".equals(g)) return Palette.TARGET;
        return Palette.CODE;
    }

    /** 备份/恢复：池子导出到剪贴板，或从剪贴板导入 */
    void backupDialog() {
        new AlertDialog.Builder(this)
                .setTitle("池子备份 / 恢复")
                .setItems(new String[]{"导出池子到剪贴板（含分组）", "从剪贴板导入（覆盖同代码状态）"}, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            String txt = Store.pool(StMainActivity.this);
                            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("缠论盯盘池", txt));
                            toast("已复制 " + txt.split("\n").length + " 行，粘到微信收藏/文件即可");
                        } else {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) { toast("剪贴板是空的"); return; }
                            String txt = String.valueOf(cm.getPrimaryClip().getItemAt(0).getText());
                            int ok = 0;
                            for (String ln : txt.split("\n")) {
                                String[] p = ln.trim().split(":");
                                if (p.length < 1 || !p[0].matches("\\d{6}")) continue;
                                String st = p.length > 1 && !p[1].isEmpty() ? p[1] : "observe";
                                String pin = p.length > 2 && "1".equals(p[2]) ? "1" : "0";
                                String g = p.length > 3 ? p[3] : "";
                                Store.setLine(StMainActivity.this, p[0], st, pin, g);
                                ok++;
                            }
                            rebuildPool();
                            WidgetProvider.updateAll(StMainActivity.this);
                            toast(ok > 0 ? "已导入 " + ok + " 只" : "没识别到 6 位代码");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 8.40.0：加卡片说明从主页常驻文本改成点按钮弹一次（原来占两行，天天看得见没人看） */
    void pinGuide() {
        new AlertDialog.Builder(this)
                .setTitle("加桌面卡片")
                .setMessage("长按桌面空白 → 服务卡片/小组件 → 找到“缠论盯盘”拖到桌面。\n\n"
                        + "点卡片右上“刷新”＝手动更新；点某只票＝看完整读数"
                        + "（买点/卖点/失效位/清仓位/评分构成/板块题材/主力）。")
                .setPositiveButton("去放卡片", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { requestPin(); }
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    void requestPin() {
        try {
            AppWidgetManager awm = AppWidgetManager.getInstance(this);
            if (Build.VERSION.SDK_INT >= 26 && awm.isRequestPinAppWidgetSupported()) {
                Intent cb = new Intent(this, StMainActivity.class);
                PendingIntent pi = PendingIntent.getActivity(this, 11, cb,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                awm.requestPinAppWidget(new ComponentName(this, WidgetProvider.class), null, pi);
                toast("已请求添加，按桌面弹出的提示确认");
            } else {
                toast("这个桌面不支持一键添加，请长按桌面→窗口小工具→缠论盯盘");
            }
        } catch (Exception e) {
            toast("请长按桌面→窗口小工具→缠论盯盘 手动添加");
        }
    }

    void doAdd() {
        String s = addInput.getText().toString().trim();
        if (s.isEmpty()) { toast("先输入代码或名称"); return; }
        String code = null;
        if (s.matches("\\d{6}")) code = s;
        else {
            try {
                JSONObject nm = new JSONObject(Store.names(this));
                java.util.Iterator<String> it = nm.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = nm.optString(k, "");
                    if (v.contains(s)) { code = k; break; }
                }
            } catch (Exception ignore) { }
        }
        if (code == null) { searchAndAdd(s); return; }
        String[] exist = Store.find(this, code);
        if (exist != null) { toast("已在股票池里：" + code); return; }
        Store.upsert(this, code, "observe", false);
        addInput.setText("");
        final String fc = code;
        new Thread(new Runnable() {
            @Override public void run() {
                final String nm = Data.fetchName(fc);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!nm.isEmpty()) {
                            try {
                                JSONObject o = new JSONObject(Store.names(StMainActivity.this));
                                o.put(fc, nm);
                                Store.setNames(StMainActivity.this, o.toString());
                            } catch (Exception ignore) { }
                        }
                        rebuildPool();
                        toast("已添加 " + (nm.isEmpty() ? fc : nm));
                        RefreshJob.runNow(StMainActivity.this);
                    }
                });
            }
        }).start();
    }

    TextView mkLink(String s, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(Palette.CODE);
        t.setPadding(dp(2), dp(6), dp(12), dp(6));
        t.setOnClickListener(l);
        return t;
    }

    /** 11:40 战法弹窗：顶部一句话结论，下面只留「做什么」，依据收进「统计」 */
    void showTactics() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView head = new TextView(this);
        head.setTextSize(15.5f);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setTextColor(Palette.TXT0);
        int pd = dp(14);
        head.setPadding(pd, pd, pd, dp(2));
        final TextView tv = new TextView(this);
        tv.setTextSize(13.2f);
        tv.setTextColor(Palette.TXT0);
        tv.setLineSpacing(dp(4), 1f);
        tv.setPadding(pd, dp(4), pd, dp(6));
        box.setBackgroundColor(Palette.PANEL);
        tv.setTextIsSelectable(true);
        setTacTxt(head, tv);
        ScrollView sc = new ScrollView(this);
        box.addView(head);
        box.addView(tv);
        sc.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("今日战法 · " + (Data.PKDAY.isEmpty() ? "未同步" : Data.PKDAY))
                .setView(sc)
                .setPositiveButton("关闭", null)
                .setNegativeButton("重算", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { pickRecalc(head, tv); }
                })
                .setNeutralButton("统计", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { showStats(); }
                })
                .show();
        WrSync.applyCache(this);
        setTacTxt(head, tv);
        WrSync.refresh(this, false, new Runnable() {
            @Override public void run() { setTacTxt(head, tv); }
        });
    }

    /** 统计依据（二级页）：全部长文本集中在这里，主界面不再堆 */
    void showStats() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.PANEL);
        // 8.5.1 分成两层：第一层只留「今天要不要下手」，其余诊断折叠，点开才看
        TextView today = new TextView(this);
        today.setText(Tint.of("今天\n\n" + PickLocal.statusTxt(this) + "\n\n" + Data.pickDetail()));
        today.setTextSize(Ui.TS_BODY);
        today.setTextColor(Palette.TXT0);
        today.setLineSpacing(dp(3), 1f);
        int pd = dp(14);
        today.setPadding(pd, dp(8), pd, dp(6));
        today.setTextIsSelectable(true);
        root.addView(today);

        final TextView more = new TextView(this);
        more.setTextSize(Ui.TS_BODY);
        more.setTextColor(Palette.ACCENT);
        more.setPadding(pd, dp(8), pd, dp(8));
        more.setText("回顾与体检（执行统计 / 复盘 / 追踪 / 体检 / 缺口 / 龙头）展开\u203a");

        final LinearLayout below = new LinearLayout(this);
        below.setOrientation(LinearLayout.VERTICAL);
        below.setVisibility(View.GONE);
        TextView tv = new TextView(this);
        tv.setText(Tint.of(PickTrack.execTxt(this) + PickLocal.reviewTxt(this)
                + PickTrack.txt(this) + PickLocal.healthTxt(this)
                + "\n" + GapLocal.txt(this) + "\n" + DragonLocal.txt(this)));
        tv.setTextSize(Ui.TS_BODY);
        tv.setTextColor(Palette.TXT2);
        tv.setLineSpacing(dp(3), 1f);
        tv.setPadding(pd, 0, pd, pd);
        tv.setTextIsSelectable(true);
        below.addView(tv);

        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = below.getVisibility() == View.VISIBLE;
                below.setVisibility(open ? View.GONE : View.VISIBLE);
                more.setText(open
                        ? "回顾与体检（执行统计 / 复盘 / 追踪 / 体检 / 缺口 / 龙头）展开\u203a"
                        : "回顾与体检（执行统计 / 复盘 / 追踪 / 体检 / 缺口 / 龙头）收起\u2303");
            }
        });

        ScrollView sc = new ScrollView(this);
        sc.addView(below);
        root.addView(more);
        root.addView(sc);
        new AlertDialog.Builder(this)
                .setTitle("统计依据")
                .setView(root)
                .setPositiveButton("关闭", null)
                .setNegativeButton("战法表更新", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        toast("正在检查战法表…");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final String msg = PickLocal.checkUpdate(StMainActivity.this);
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        toast(msg);
                                        if (msg.startsWith("已是最新") && PickLocal.hasUpdate(StMainActivity.this)) {
                                            new AlertDialog.Builder(StMainActivity.this)
                                                    .setTitle("回滚到内置战法表？")
                                                    .setMessage("当前用的是更新表 " + PickLocal.tacVer(StMainActivity.this)
                                                            + "。如果实盘发现不对劲，可以退回内置版本。")
                                                    .setPositiveButton("回滚", new DialogInterface.OnClickListener() {
                                                        @Override public void onClick(DialogInterface d0, int w0) {
                                                            toast(PickLocal.rollback(StMainActivity.this));
                                                        }
                                                    })
                                                    .setNegativeButton("保留", null)
                                                    .show();
                                        }
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    /** 重算：先选档位（快速只算手上这几只，标准跑全市场） */
    void pickRecalc(final TextView head, final TextView tv) {
        if (PickLocal.isRunning()) { toast("正在跑：" + PickLocal.stage()); return; }
        new AlertDialog.Builder(this)
                .setTitle("重算哪一档")
                .setItems(new String[]{"快速重算 · 只算手上这几只（约 5 秒）",
                        "标准重算 · 全市场扫一遍（约 1~2 分钟）"}, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            PickLocal.quick(StMainActivity.this);
                            toast("快速重算已开始，几秒后再点开看现价");
                            new android.os.Handler().postDelayed(new Runnable() {
                                @Override public void run() { setTacTxt(head, tv); }
                            }, 6000);
                        } else {
                            PickLocal.run(StMainActivity.this, "man");
                            toast("标准重算已开始（约 1~2 分钟），完成后回到此页看");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 战法正文：顶部一句话结论 + 精简正文；长文本全部收进「统计」 */
    void setTacTxt(TextView head, TextView tv) {
        boolean local = false;
        try { local = PickLocal.applyIfToday(this); } catch (Throwable ignore) { }
        // 打开战法页也算一次触发：过了 11:32 / 15:05 而当天还没跑，就顺手跑一次
        if (!local) { try { PickLocal.maybeRun(this); } catch (Throwable ignore) { } }
        head.setText(Tint.head(Data.pickHead()));
        String st = PickLocal.statusTxt(this);
        int nl = st.indexOf('\n');
        String first = nl > 0 ? st.substring(0, nl) : st;
        tv.setText(Tint.of(Data.pickBrief() + (first.isEmpty() ? "" : "\n\n" + first)));
    }

    TextView mkBtn(String s) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextSize(13);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setTextColor(Ui.TXT2);
        b.setBackground(Ui.btnBg(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
        lp.rightMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * 9.3.3/9.3.4：设置页分节小标题。
     * 光靠字号差（10.5 vs 13）真机上看还是一整片，所以左边压一条 2dp 竖线——
     * 竖线是这个 App 里「段落开始」的唯一记号，扫一眼就知道到下一块了。
     */
    LinearLayout sec(String t) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(15), 0, dp(4));
        View bar = new View(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(2), dp(11));
        blp.rightMargin = dp(7);
        bar.setLayoutParams(blp);
        bar.setBackgroundColor(Palette.CODE);
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(11);
        v.setTextColor(Palette.TXT3);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setLetterSpacing(0.08f);
        row.addView(bar);
        row.addView(v);
        return row;
    }

    static String statusCn(String s) {
        if ("hold".equals(s)) return "持仓";
        if ("reduce".equals(s)) return "减仓";
        if ("cleared".equals(s)) return "已清";
        return "观察";
    }

    static int statusBg(String s) {
        // 8.9.46：状态是「操作标签」，不该用涨跌的红绿；压低饱和，红色只留给价格
        if ("hold".equals(s)) return Palette.TINT_HOLD;
        if ("reduce".equals(s)) return Palette.TINT_REDUCE;
        if ("cleared".equals(s)) return Palette.TINT_CLEARED;
        return Palette.TINT_NONE;
    }

    /** 标签灰 + 数字上色，一行里拼多段家数用 */
    private static void num(SpannableStringBuilder b, String label, String val, int color) {
        int a = b.length(); b.append(label);
        b.setSpan(new ForegroundColorSpan(Palette.TXT4), a, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int c = b.length(); b.append(val);
        b.setSpan(new ForegroundColorSpan(color), c, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** 9.10.25：温度读数条三行——大分数(17sp) / 家数(12sp 红绿) / 外围(11sp 灰)；竖条冷热色 */
    void mkShow(Data.Mk mm) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        int hot = mm.market >= 65 ? Palette.KEY : (mm.market >= 45 ? Palette.TXT2 : Palette.STOP);
        if (mkBar != null) mkBar.setBackgroundColor(hot);
        if (mm.ok) {
            // 行1：放大的分数（全屏唯一放大数）+ 阶段 + 右侧连板高度
            int s1 = b.length(); b.append(String.valueOf(mm.market));
            b.setSpan(new ForegroundColorSpan(Palette.TXT1), s1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new StyleSpan(Typeface.BOLD), s1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new android.text.style.RelativeSizeSpan(17f / 12f), s1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int s2 = b.length(); b.append(" 分 · " + Data.mkPhase(mm));
            b.setSpan(new ForegroundColorSpan(Palette.TXT3), s2, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (mm.maxlb > 0) {
                int s3 = b.length(); b.append("　最高 " + mm.maxlb + " 板");
                b.setSpan(new ForegroundColorSpan(Palette.TXT4), s3, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            // 行2：全市场家数，先宽度（涨/跌）后极端情绪（涨停/跌停）
            b.append("\n");
            num(b, "涨 ", String.valueOf(mm.up), Palette.UP);
            num(b, "　跌 ", String.valueOf(mm.down), Palette.DOWN);
            int g1 = b.length(); b.append("　｜　");
            b.setSpan(new ForegroundColorSpan(Palette.TXT5), g1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            num(b, "涨停 ", String.valueOf(mm.zt), Palette.UP);
            num(b, "　跌停 ", String.valueOf(mm.dt), Palette.DOWN);
            // 行3：中期动量 + 外围，解释层全灰
            String ou = Data.mkOuterHome(mm);
            if (!ou.isEmpty()) {
                b.append("\n");
                int o1 = b.length(); b.append(ou);
                b.setSpan(new ForegroundColorSpan(Palette.TXT3), o1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        } else {
            int s0 = b.length(); b.append("市场数据缺失（接口未返回，相关项不计分）");
            b.setSpan(new ForegroundColorSpan(Palette.TXT4), s0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        String sn = Data.cacheStaleNote(this);
        if (sn != null && !sn.isEmpty()) {
            b.append("\n");
            int a6 = b.length(); b.append(sn);
            b.setSpan(new ForegroundColorSpan(Palette.WARN), a6, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        mkv.setText(b);
    }

    /** 11.8.13：20261204150000 → 12-04，首页指数格标「这是哪天的点位」用；取不到就给空 */
    String mmdd(String tm) {
        if (tm == null || tm.length() < 8) return "";
        return tm.substring(4, 6) + "-" + tm.substring(6, 8);
    }

    /** 9.10.25：指数五格一行等分（原来 3+2 两行，末行断裂）；每格 名称/点位/涨跌 三行 */
    /** 11.9.0：5 个榜单切换 + 前 5 个大主题格子（数据来自 assets/boardhot.json，静态、不联网） */
    void renderHot() {
        if (hotRow == null || hotTabs == null) return;
        if (hotSub != null) {
            hotSub.setText("  " + (BoardHot.ok()
                    ? (BoardHot.head() + " ｜ " + hotMode + "：" + BoardHot.modeTip(hotMode))
                    : "热表未取到（assets/boardhot.json 缺）"));
        }
        hotTabs.removeAllViews();
        for (int i = 0; i < BoardHot.MODES.length; i++) {
            final String m = BoardHot.MODES[i];
            boolean on = m.equals(hotMode);
            TextView c = new TextView(this);
            c.setText(m);
            c.setTextSize(11);
            c.setTextColor(on ? Palette.KEY : Palette.TXT4);
            c.setPadding(dp(9), dp(3), dp(9), dp(3));
            c.setBackground(Ui.bg(on ? Palette.TINT_KEY : Palette.ROW,
                    on ? Palette.KEY_40 : Palette.FLAT_LINE, Ui.R_CHIP, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { hotMode = m; renderHot(); }
            });
            hotTabs.addView(c);
        }
        hotRow.removeAllViews();
        if (!BoardHot.ok()) {
            TextView t = new TextView(this);
            t.setText("板块热表没读到：assets/boardhot.json 缺失，重装当前版本即可");
            t.setTextSize(11);
            t.setTextColor(Palette.TXT5);
            hotRow.addView(t);
            return;
        }
        java.util.List<BoardHot.T> l = BoardHot.themes(hotMode);
        int n = Math.min(5, l.size());
        for (int i = 0; i < n; i++) {
            final BoardHot.T t = l.get(i);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setPadding(dp(7), dp(7), dp(6), dp(7));
            cell.setBackground(Ui.bg(Palette.ROW, Palette.LINE, Ui.R_BTN, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < n - 1) lp.rightMargin = dp(5);
            cell.setLayoutParams(lp);

            TextView n1 = new TextView(this);
            n1.setText(t.shortName());
            n1.setTextSize(11);
            n1.setTextColor(Palette.TXT1);
            n1.setTypeface(null, Typeface.BOLD);
            n1.setSingleLine(true);
            n1.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(n1);

            TextView n2 = new TextView(this);
            n2.setTextSize(13);
            n2.setSingleLine(true);
            if (Words.MODE_AMT.equals(hotMode)) {
                // 11.9.4：额是规模、不是好坏 → 只给亮白，不染涨跌；位数据量级统一给
                n2.setText(Num.amt(t.amt));
                n2.setTextColor(Palette.TXT0);
            } else if ("涨停".equals(hotMode)) {
                n2.setText(Num.cnt(t.zt, "家"));
                n2.setTextColor(t.zt > 0 ? Palette.UP : Palette.TXT3);
            } else if (Words.MODE_ONB.equals(hotMode)) {
                n2.setText(Num.cnt(t.onb, "天"));
                n2.setTextColor(t.onb >= 3 ? Palette.KEY : Palette.TXT2);
            } else if (Words.MODE_SCORE.equals(hotMode)) {
                n2.setText(Num.cnt(t.score));
                n2.setTextColor(t.score >= 60 ? Palette.KEY : Palette.TXT2);
            } else {
                n2.setText(Num.pct(t.m1));
                n2.setTextColor(Num.c(t.m1));
            }
            cell.addView(n2);

            TextView n3 = new TextView(this);
            // 11.9.4：这里原来写 m5>=0?UP_40:TXT5 —— 下跌被染成一档「无数据灰」，
            // 5 日跌的格子看着像缺值。改为同一语义色阶的弱化档（绿跌 40%）。
            n3.setText("5日 " + Num.pct(t.m5));
            n3.setTextSize(10);
            n3.setTextColor(Num.cw(t.m5));
            n3.setSingleLine(true);
            cell.addView(n3);

            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openHot(t.id); }
            });
            hotRow.addView(cell);
        }
    }

    /** 进主题页；id 为空＝只看全量 18 个主题 */
    void openHot(String id) {
        try {
            android.content.Intent it = new android.content.Intent(this, ThemeActivity.class);
            if (id != null && id.length() > 0) it.putExtra("theme", id);
            it.putExtra("mode", hotMode);
            startActivity(it);
        } catch (Throwable ignore) { }
    }

    void renderMarket() {
        Data.Mk mm = Data.marketFromCache(this);
        idxRow.removeAllViews();
        JSONArray idx = null;
        try { idx = new JSONObject(Store.cache(this)).optJSONArray("idx"); } catch (Exception ignore) { }
        String[][] fall = {{"上证", mm.sh > 0 ? Fmt.fmt(mm.sh, 2) : "--", Fmt.fmt(mm.shc, 2)},
                // 11.8.14：深成原来写死 "--"，而同批行情里 sz399001 一直有取——白白空一格
                {"深成", mm.sz > 0 ? Fmt.fmt(mm.sz, 2) : "--", Fmt.fmt(mm.szc, 2)},
                {"创业板", mm.cyb > 0 ? Fmt.fmt(mm.cyb, 2) : "--", Fmt.fmt(mm.cybc, 2)}};
        final int total = Data.IDX.length;
        // 10.7.26：①上证/深成原来 10sp 名字 + 11sp 点位，在卡里跟注脚一个量级，等于看不出来；
        //          ②指数从 5 个扩到 7 个（加恒指、韩指），一行挤 7 格每格只有 45dp，价格会被截。
        // 改法：每行 4 格换行，名字 11sp、点位 14sp 加粗、涨跌幅 12sp 加粗。
        LinearLayout line = null;
        for (int i = 0; i < total; i++) {
            if (i % 4 == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = i == 0 ? 0 : dp(5);
                idxRow.addView(line, rlp);
            }
            String nm = Data.idxShort(Data.IDX[i][0], Data.IDX[i][1]);
            String px = "--", chg = "--";
            boolean kfall = false, oldV = false;
            if (i < fall.length && "--".equals(px)) { px = fall[i][1]; chg = fall[i][2]; nm = fall[i][0]; }
            JSONObject o = idx == null ? null : Data.findIdx(idx, Data.IDX[i][0], Data.IDX);
            if (o != null) {
                double pr = o.optDouble("price");
                // 11.8.13：实时价缺失时退「最近一次真值」，并在名字旁标出是哪天的点位——
                // 断网/周末/源被掐时这一格仍然是数字，而不是一片 "--"
                if (pr <= 0) {
                    double lp = o.optDouble("last", 0);
                    if (lp > 0) { pr = lp; oldV = true; }
                }
                if (pr > 0) {
                    px = Fmt.fmt(pr, 2);
                    chg = Fmt.fmt(o.optDouble("chgp"), 2);
                    kfall = "kline".equals(o.optString("src"));
                }
            }
            final String nmTag = nm + (kfall ? " 日" : (oldV ? " " + mmdd(o.optString("lastT", "")) : ""));
            double cv = 0;
            try { cv = Double.parseDouble(chg); } catch (Exception ignore) { }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setPadding(dp(2), dp(7), dp(2), dp(7));
            box.setBackground(Ui.bg(cv > 0 ? Palette.TINT_UP : (cv < 0 ? Palette.TINT_DOWN : Palette.CARD),
                    cv > 0 ? Palette.UP_40 : (cv < 0 ? Palette.DOWN_33 : Palette.LINE), Ui.R_CHIP, this));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            blp.rightMargin = (i % 4 == 3 || i == total - 1) ? 0 : dp(5);
            box.setLayoutParams(blp);
            final int idxSel = i;
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent ii = new Intent(StMainActivity.this, IndexActivity.class);
                    ii.putExtra("idx", idxSel);
                    startActivity(ii);
                }
            });

            TextView l0 = new TextView(this);
            l0.setText(nmTag);
            l0.setTextSize(11);
            l0.setTextColor(kfall ? Palette.TXT5 : Palette.TXT3);
            l0.setGravity(Gravity.CENTER);
            l0.setSingleLine(true);
            box.addView(l0);

            TextView l1 = new TextView(this);
            l1.setText(px);
            l1.setTextSize(14);
            l1.setTypeface(null, Typeface.BOLD);
            l1.setTextColor(Palette.TXT1);
            l1.setGravity(Gravity.CENTER);
            l1.setIncludeFontPadding(false);
            l1.setSingleLine(true);
            box.addView(l1);

            TextView l2 = new TextView(this);
            String sign = (!"--".equals(chg) && cv > 0) ? "+" : "";
            l2.setText(chg.equals("--") ? "--" : sign + chg + "%");
            l2.setTextSize(12);
            l2.setTypeface(null, Typeface.BOLD);
            l2.setTextColor(cv > 0 ? Palette.UP : (cv < 0 ? Palette.DOWN : Palette.TXT4));
            l2.setGravity(Gravity.CENTER);
            l2.setIncludeFontPadding(false);
            l2.setSingleLine(true);
            box.addView(l2);
            line.addView(box);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        pxH.removeCallbacksAndMessages(null);
    }


    /** 10.7.39：拉表回执 + 成功后重建首页。
     *  原来拉完只 toast「当前表 xxx」，界面其它数字不动，用户没法判断是「没拉到」还是「服务端就是这份」。
     *  现在说清三件事：落地几张、名单换没换、名单是哪天的哪一版；有表落地就 recreate() 让整页按新表重算。 */
    void pullDone(String head) {
        // 10.7.41：拉表是后台线程回调，页面可能已经退出/重建，这里先确认还活着再动 UI
        if (isFinishing()) return;
        if (android.os.Build.VERSION.SDK_INT >= 17 && isDestroyed()) return;
        String r = WrSync.LAST == null ? "" : WrSync.LAST.trim();
        StringBuilder b = new StringBuilder(head);
        if (!r.isEmpty()) b.append("｜").append(r);
        if (!Data.PKDAY.isEmpty() && Data.PKDAY.length() == 8) {
            b.append("｜名单 ").append(Data.PKDAY.substring(4, 6)).append("-").append(Data.PKDAY.substring(6));
            if (Data.PKTS.length() >= 16) b.append(" ").append(Data.PKTS.substring(11, 16));
            b.append(" 版");
        }
        toast(b.toString());
        if (r.startsWith("落地 0")) return;   // 一张都没落地：别重建，白屏比旧页更糟
        try { recreate(); } catch (Throwable ignore) { }
    }

    /** 9.10.25：新鲜度不再独立成块，结论并进闸门次行；点闸门仍可强制拉表 */
    void renderFresh() {
        try { freshBadge = WrSync.freshBadge(this); } catch (Throwable t) { freshBadge = ""; }
        renderGateSub();
    }

    /** 闸门次行：依据 + 新鲜度（正常绿勾，落后转橙），同屏一行交代完 */
    void renderGateSub() {
        if (gateBox == null || gateBox.getVisibility() != View.VISIBLE) return;
        if (gatePh) {   // 10.7.38：占位态没有「依据」可讲，直说怎么补
            gateSub.setText("名单与结论都还没生成（今天没跑扫描，或缓存换了口径键）　点整块强制拉表");
            gateSub.setTextColor(Palette.TXT5);
            return;
        }
        // 10.7.41：次行改说事实。原来非弱市是一句常量（一个数字都没有），解除态等于没有依据；
        // 现在三态都出宽度/阈值/截至日/样本数，字段缺了就少写一段，不编数。
        // 绿色「✓ 数据已最新」徽标仍接在行尾，颜色规则不变。
        String basis = Data.regimeGateLine();
        SpannableStringBuilder b = new SpannableStringBuilder(basis);
        b.setSpan(new ForegroundColorSpan(Palette.TXT5), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!freshBadge.isEmpty()) {
            int s = b.length(); b.append("　").append(freshBadge);
            b.setSpan(new ForegroundColorSpan(freshBadge.startsWith("✓") ? Palette.DONE : Palette.WARN),
                    s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        gateSub.setText(b);
    }

    /** 9.3.2：当前生效的是哪份清单——配置覆盖 / 内置 */
    String idxBrief() {
        String o = Store.prefs(this).getString("idx_defs", "");
        String[][] a = Data.idx();
        String src = (o == null || o.trim().isEmpty()) ? "内置" : "自定义";
        StringBuilder sb = new StringBuilder(src + " · " + a.length + " 支：");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append("、");
            sb.append(a[i][1]);
        }
        return sb.toString();
    }

    /** 9.3.2：编辑指数清单。校验不过就不落盘，永远留着上一份能用的 */
    void editIdxDialog(final TextView info) {
        final EditText et = new EditText(this);
        et.setText(idxJson());
        et.setTextSize(11);
        et.setTextColor(Palette.TXT0);
        et.setSingleLine(false);
        et.setMinLines(6);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        new AlertDialog.Builder(this)
                .setTitle("指数清单（JSON）")
                .setView(et)
                .setPositiveButton("应用", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String t = et.getText().toString().trim();
                        if (Data.parseIdx(t) == null) {
                            toast("格式不对，未保存。要 {\"i\":[[\"sh000001\",\"上证\",\"tx\",\"1.000001\"],…]}");
                            return;
                        }
                        Store.prefs(StMainActivity.this).edit().putString("idx_defs", t).apply();
                        Data.reloadIdxDefs(StMainActivity.this);
                        info.setText(idxBrief());
                        renderFresh();
                        toast("已应用，共 " + Data.idx().length + " 支");
                    }
                })
                .setNeutralButton("恢复内置", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Store.prefs(StMainActivity.this).edit().remove("idx_defs").apply();
                        Data.reloadIdxDefs(StMainActivity.this);
                        info.setText(idxBrief());
                        renderFresh();
                        toast("已恢复内置清单");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    String idxJson() {
        String cur = Store.prefs(this).getString("idx_defs", "");
        if (cur != null && !cur.trim().isEmpty()) return cur;
        String[][] a = Data.idx();
        StringBuilder sb = new StringBuilder("{\"i\":[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(",");
            sb.append("[\"").append(a[i][0]).append("\",\"").append(a[i][1]).append("\",\"")
                    .append(a[i].length > 2 ? a[i][2] : "").append("\",\"")
                    .append(a[i].length > 3 ? a[i][3] : "").append("\"]");
        }
        return sb.append("]}").toString();
    }

    protected void onResume() {
        super.onResume();
        // 9.3.1：先把盘上那份日线灌回内存——KCACHE 只在进程内，进程一死就得把全池 K 线重拉一遍
        try { Data.warmKline(this); } catch (Throwable ignore) { }
        if (pxTick == null) pxTick = new Runnable() { @Override public void run() { refreshLivePx(); } };
        pxH.removeCallbacksAndMessages(null);
        pxH.post(pxTick);
        try { rebuildPool(); } catch (Throwable ignore) { }
        try { renderMarket(); } catch (Throwable ignore) { }
        try { renderFresh(); } catch (Throwable ignore) { }
        try { refreshStatus(); } catch (Throwable ignore) { }
        try { autoPeek(); } catch (Throwable ignore) { }
        // 收盘后自动候选：每个交易日只跑一次，静默后台，结果进观察区
        try {
            if (AutoCand.shouldRun(this)) {
                toast("收盘后自动筛选今日候选，约 1~2 分钟，完成后进观察区");
                AutoCand.run(this, new Runnable() {
                    @Override public void run() {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                try { refreshStatus(); } catch (Throwable ignore) { }
                                int n = Store.prefs(StMainActivity.this).getInt("autocand_n", -1);
                                if (n > 0) toast("自动候选已生成 " + n + " 只，去看观察区");
                            }
                        });
                    }
                });
            }
        } catch (Throwable ignore) { }
    }

    /**
     * 9.10.22：动作判断只看句首 12 字并排除否定词。
     * 原来整句 contains("可做")：文案改成「尚可做」会被判成可做，「不建议下手」又三个词都不命中而落到琥珀红。
     * 判定必须对着结论的开头，不能对着整句正文。
     */
    static boolean gateGo(String t) {
        if (t == null || t.isEmpty()) return false;
        String h = t.length() > 12 ? t.substring(0, 12) : t;
        if (h.contains("不") || h.contains("勿") || h.contains("别") || h.contains("只观察")) return false;
        return h.contains("可做") || h.contains("可以做") || h.contains("下手");
    }

    /**
     * 9.10.20：打开就在盘口时段，先补一次快刷。
     * 原来「自动」默认是关的，早上点开看到的是昨天 15:00 的价，状态行那句「上次刷新」没人会去读。
     * 这里不新增开关，只在「盘口 + 缓存超 2 分钟 + 自动本来没开」三个条件同时成立时刷一次，
     * 避免与后台自动刷新叠两路（深刷 20~40 秒，叠了容易被接口掐）。
     */
    void autoPeek() {
        if (Store.auto(this)) return;                    // 后台自动在跑，别叠
        long last = Store.last(this);
        if (System.currentTimeMillis() - last < 2 * 60 * 1000L) return;
        java.util.Calendar c = java.util.Calendar.getInstance();
        int wd = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (wd == 1 || wd == 7) return;                   // 周末没有新价可拿
        int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        boolean am = m >= 9 * 60 + 25 && m <= 11 * 60 + 32;
        boolean pm = m >= 12 * 60 + 58 && m <= 15 * 60 + 3;
        if (!am && !pm) return;
        RefreshService.startOnce(this, false);
        toast("盘口时段，先补一次最新价");
    }

    /** 8.40.11：给刚 append 的那一段上色（from 到末尾） */
    void mark(SpannableStringBuilder b, int from, int c) {
        b.setSpan(new ForegroundColorSpan(c), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** 11.16.4：标题行的「数据 MM-DD」胶囊。没有版本串就整格隐藏，不摆一个空壳 */
    TextView tblDayT;

    void paintTblDay() {
        if (tblDayT == null) return;
        String v = Data.TBL_VER == null ? "" : Data.TBL_VER.trim();
        int age = Data.tblAgeDays();
        if (age < 0 || v.length() < 8) { tblDayT.setVisibility(View.GONE); return; }
        tblDayT.setVisibility(View.VISIBLE);
        String md = v.substring(4, 6) + "-" + v.substring(6, 8);
        if (age <= 0) {
            tblDayT.setText("数据 今日");
            tblDayT.setTextColor(Palette.DONE);
        } else if (age == 1) {
            // 昨天：白天属正常（19:00 才换），不吓人；过了 19:30 还是它会变橙（见下一条分支的 age>=2）
            tblDayT.setText("数据 " + md);
            tblDayT.setTextColor(Palette.TXT4);
        } else {
            tblDayT.setText("数据 " + md + " · 陈旧");
            tblDayT.setTextColor(Palette.WARN);
        }
    }

    void refreshStatus() {
        long last = Store.last(this);
        paintTblDay();
        String tm = last == 0 ? "尚未刷新" : new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(last));
        // 8.9.46：首行先说「这是哪一天、处在什么时段」，再说数据多新
        // 8.19.7：日期从标题行挪到这里；非交易日不再重复（dayTag 已带）
        // 8.40.11：原来整段一个 TXT2 灰，数据新不新、有没有跌破清位看着都一样——改成逐段分层上色
        SpannableStringBuilder b = new SpannableStringBuilder();
        int p0 = b.length();
        b.append(dayTag()).append(PickLocal.tradeDay() ? tagLine() : "");
        mark(b, p0, Palette.TXT4);
        boolean stale30 = last == 0 || (System.currentTimeMillis() - last) > 30L * 60L * 1000L;
        int p1 = b.length();
        b.append(" ｜ 数据时间 ").append(tm)
                .append(last == 0 ? " · 待刷新" : (stale30 ? " · 历史缓存" : " · 已更新"));
        mark(b, p1, stale30 ? Palette.WARN : Palette.TXT5);
        if (!Store.auto(this)) {
            int p2 = b.length();
            b.append(" · 自动关");
            mark(b, p2, Palette.STOP);
        } else {
            int p2 = b.length();
            int iv = Store.interval(this);
            b.append(" · 自动 ").append(iv % 60 == 0 ? (iv / 60) + " 分钟" : iv + " 秒");
            mark(b, p2, Palette.TXT5);
        }
        try {
            if (AutoCand.done(this)) {
                int acn = Store.prefs(this).getInt("autocand_n", -1);
                int q0 = b.length();
                b.append("\n今日自动候选 ");
                mark(b, q0, Palette.TXT4);
                if (acn < 0) {
                    int q1 = b.length();
                    b.append("无");
                    mark(b, q1, Palette.TXT5);
                } else {
                    int q1 = b.length();
                    b.append(String.valueOf(acn));
                    mark(b, q1, Palette.TXT3);
                    int q2 = b.length();
                    b.append(" 只（成交额榜取样，只补看）");
                    mark(b, q2, Palette.TXT5);
                }
                if (AutoCand.isRunning()) {
                    int q3 = b.length();
                    b.append(" · 生成中…");
                    mark(b, q3, Palette.WARN);
                }
            } else if (AutoCand.isRunning()) {
                int q0 = b.length();
                b.append("\n今日自动候选生成中…");
                mark(b, q0, Palette.WARN);
            }
        } catch (Throwable ignore) { }
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            JSONArray ra = j.optJSONArray("rows");
            int ok = 0, bad = 0, sus = 0;
            for (int k = 0; k < ra.length(); k++) {
                JSONObject o = ra.getJSONObject(k);
                if (o.has("err")) continue;
                ok++;
                double price = o.optDouble("price"), zd = o.optDouble("zd");
                // 11.8.14：现价 0 / 已判停牌的票不能算「价格正常」。原来只判 err，
                // 停牌票照样计进「有效 N 只（价格正常）」，跟事实不符。
                if (price <= 0 || PickTrack.susMarked(o.optString("code"))) { sus++; continue; }
                if (zd > 0 && price < zd) bad++;
            }
            // 8.19.6：明确是「股票池」的只数，别和下面口径条的「候选 N 只」混读
            int r0 = b.length();
            b.append("\n股票池 有效 ");
            mark(b, r0, Palette.TXT5);
            int r1 = b.length();
            b.append(String.valueOf(ok));
            mark(b, r1, Palette.TXT3);
            int r2 = b.length();
            b.append(sus > 0 ? (" 只（其中停牌 " + sus + " 只） ｜ 跌破清位 ") : " 只（价格正常） ｜ 跌破清位 ");
            mark(b, r2, Palette.TXT5);
            int r3 = b.length();
            b.append(String.valueOf(bad));
            if (bad > 0) {
                mark(b, r3, Palette.STOP);
                b.setSpan(new StyleSpan(Typeface.BOLD), r3, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                mark(b, r3, Palette.TXT5);
            }
            int r4 = b.length();
            b.append(" 只");
            mark(b, r4, Palette.TXT5);
        } catch (Exception ignore) { }
        status.setText(b);
        if (spotT != null) {
            spotT.setText(Spot.line());
            spotT.setTextColor(Spot.stale() ? Palette.WARN : Palette.TXT4);
        }
        if (slotT != null) {
            String d = Spot.detail(this);
            slotT.setText(d);
            // 有过点未跑的槽位就用橙色提示，正常状态保持冷灰
            slotT.setTextColor(d.contains("✕") ? Palette.WARN : Palette.CODE);
        }
        if (quotaT != null) {
            String q = "";
            try { q = Spot.quota(this); } catch (Throwable ignore) { }
            quotaT.setText(q);
            quotaT.setVisibility(q == null || q.isEmpty() ? View.GONE : View.VISIBLE);
        }
        renderTodayBar();
        fillExpBar();
        try { renderMarket(); } catch (Throwable ignore) { }
    }

    /** 今天该做什么：先卖几笔、再看出了几只票。只读本机台账与当日候选，不联网 */
    String todayLine() {
        String today = GapLocal.today();
        JSONArray tr = GapLocal.arr(this, GapLocal.K_TRACK);
        int sell = 0;
        String first = "";
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null || o.has("ret")) continue;
            if (today.equals(o.optString("day", ""))) continue;
            if (GapLocal.skipped(o)) continue;
            sell++;
            if (first.isEmpty()) first = o.optString("name", "");
        }
        JSONObject cand = GapLocal.obj(this, GapLocal.K_CAND);
        boolean todayCand = today.equals(cand.optString("day", ""));
        int n = 0;
        JSONArray items = cand.optJSONArray("items");
        if (todayCand && items != null) n = items.length();
        boolean stopped = todayCand && cand.optInt("stopped", 0) == 1;

        String head;
        if (!PickLocal.tradeDay()) {
            head = sell > 0 ? "休市 · 昨天买的 " + sell + " 笔下个交易日开盘卖" : "休市 · 今天不用动手";
            return head + " \u203a";
        }
        if (PickLocal.isRunning()) return "重算中 · " + (PickLocal.stage().isEmpty() ? "准备" : PickLocal.stage()) + " \u203a";
        if (sell > 0) {
            head = "今天先卖 " + sell + " 笔" + (first.isEmpty() ? "" : "（" + first + " 等）");
            if (n > 0) head += " · 再买 " + n + " 只";
            else if (stopped) head += " · 停用不出票";
            else head += " · 还没出票";
            return head + " \u203a";
        }
        if (stopped) return "今天按停用线停 · 不出票 \u203a";
        if (n > 0) return "今天出票 " + n + " 只 · " + slotCn(cand.optString("slot", "")) + " \u203a";
        if (todayCand) return "今天已扫 " + cand.optInt("scanned", 0) + " 只 · 0 只命中 \u203a";
        return "今天还没跑 · 到点自动跑 \u203a";
    }

    /** 9.10.25：不赚率存成字符串，并入今日条右侧；数据没载入就留空，不补 0 */
    void fillExpBar() {
        int[] a = Data.MAXEXP_ALL;
        expRate = (a != null && a[5] > 0) ? "不赚率 " + Fmt.fmt(a[1] / 100.0, 1) + "%" : "";
        renderTodayBar();
    }

    /** 今日条：左侧动作（今天先卖/出票），右侧不赚率小字；同一条里两个层级 */
    void renderTodayBar() {
        if (todayBar == null) return;
        String line = todayLine();
        SpannableStringBuilder b = new SpannableStringBuilder(line);
        b.setSpan(new ForegroundColorSpan(todayColor()), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!expRate.isEmpty()) {
            int s = b.length(); b.append("　").append(expRate);
            b.setSpan(new ForegroundColorSpan(Palette.TXT5), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        todayBar.setText(b);
    }

    String sExpNote() {
        int[] a = Data.MAXEXP_ALL;
        if (a == null) return "三口径表还没载入。首次启动需联网拉一次，之后走本机缓存。";
        String n = a[5] >= 10000 ? (a[5] / 10000) + " 万" : String.valueOf(a[5]);
        StringBuilder b = new StringBuilder();
        b.append("同一批 ").append(n).append(" 笔样本，次日开盘买、收盘卖、扣 0.15% 双边，4 天窗口。\n\n");
        b.append("净中值 ").append(sg(a[0])).append("：按 T+4 卖，一半比这好、一半比这差。这是典型一笔，不是平均。\n\n");
        b.append("净期望 ").append(sg(a[3])).append("：平均值。比中值高，说明少数暴涨票把均值拉起来了。\n\n");
        b.append("四天不赚率 ").append(Fmt.fmt(a[1] / 100.0, 1))
         .append("%：四天里挑最高那天卖，仍然不赚的比例。\n")
         .append("这个数没有随机买入的基准可比，只能看它本身高不高，不替它下「好/坏」的结论。\n\n");
        b.append("四天上限中位 ").append(sg(a[2])).append("：四天挑最高那天的中位。这是事后才知道的数，");
        b.append("买入时算不出来，只能看上限在哪，不能当收益预期，更不能拿来排序。\n\n");
        b.append("一句话：这套方法赚的是尾部，不是每笔。");
        return b.toString();
    }

    /** 0.01% → 带符号百分比 */
    static String sg(int v) {
        return Num.pct(v / 100.0);
    }

    int todayColor() {
        String t = todayBar == null ? "" : todayBar.getText().toString();
        if (t.startsWith("今天先卖") || t.startsWith("今天出票")) return Palette.KEY;
        if (t.contains("停") || t.contains("重算中")) return Palette.WARN;
        return Palette.TXT2;
    }

    static String slotCn(String s) {
        if ("op".equals(s)) return "09:31 建档";
        if ("am".equals(s)) return "11:32 名单";
        if ("rv".equals(s)) return "14:45 复核";
        if ("pm".equals(s)) return "15:05 定稿";
        return "";
    }

    /** 今天几号星期几；非交易日单独标出来，免得把上周五的涨幅当成今天 */
    String dayTag() {
        String d = new java.text.SimpleDateFormat("MM-dd EEE", java.util.Locale.CHINA)
                .format(new java.util.Date());
        return d + (PickLocal.tradeDay() ? "" : " · 非交易日");
    }

    /** 当前时段：盘前 / 盘中 / 午休 / 盘后 */
    String tagLine() {
        if (!PickLocal.tradeDay()) return " ｜ 非交易日";
        java.util.Calendar c = java.util.Calendar.getInstance();
        int hm = c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
        if (hm < 915) return " ｜ 盘前";
        if (hm <= 1130) return " ｜ 盘中";
        if (hm < 1300) return " ｜ 午休";
        if (hm <= 1500) return " ｜ 盘中";
        return " ｜ 盘后";
    }

    /** 11.2.2：首屏名单入口的数据源——当前口径的 picks（pick.json 灌进 Data.PKP）。
     *  后台解析会 clear/addAll，这里只拷 8 个引用，抢不到就当没名单；不让首页跟着抛异常。 */
    static List<JSONObject> pickRows() {
        List<JSONObject> r = new ArrayList<JSONObject>();
        try {
            synchronized (Data.PKP) { r.addAll(Data.PKP); }
        } catch (Throwable ignore) { }
        return r;
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
