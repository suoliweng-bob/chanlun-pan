package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 战法页（8.9.38 起，8.9.39 加盘中态与记录）。
 *
 * 这一页不解释规则，只回答三件事：它今天跑没跑、跑出什么、最近准不准。
 * 数据全部来自本机（K_CAND 当日候选 / K_TRACK 台账 / K_DAYS 日摘要 / PickLocal 槽位），不读服务器 pick.json。
 * 口径：买价是记录时刻现价、卖价是次日结算时现价，属「按规则执行」的模拟账，不是真实成交。
 */
public class StTacActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, UP = Palette.UP, DN = Palette.DOWN,
            BL = Palette.ACCENT, HD = Palette.CELL, OR = Palette.WARN;

    LinearLayout list;
    LinearLayout tabs;
    TextView spotT;   // 10.7.33 时点条
    LinearLayout caps;
    ScrollView sc;
    int tab = 0;              // 0 战法 1 记录
    boolean full = false;     // 盘中态是否展开完整
    boolean rejOpen = false;  // 8.39.1：剔除明细展开态（盘中 30 秒重建时不能把用户展开的又收回）
    boolean procOpen = false; // 8.42.0：本轮过程（四时点 + 剔除）折叠态
    boolean ruleOpen = false; // 8.39.1：规则展开态
    final Handler h = new Handler(Looper.getMainLooper());

    // 11.4.5：战法候选接实时（方案 B）。这一页原来只读扫描时写进 cand 的 px，
    // 盘中价一动不动，也没有涨跌幅/成交额——而「现在还能不能按战法价买」全靠这几个数。
    final java.util.HashMap<String, TextView[]> tacTv = new java.util.HashMap<String, TextView[]>();
    final java.util.HashMap<String, android.view.View> tacCard = new java.util.HashMap<String, android.view.View>();
    final java.util.HashMap<String, double[]> tacSig = new java.util.HashMap<String, double[]>();   // {信号价, 失效位}
    /** 11.5.14：页头「N 只待办」的原文。破位数要等实时价回来才知道，所以先存底再追加 */
    TextView tacHead = null;
    String tacHeadBase = "";
    final java.util.HashMap<String, double[]> tacLive = new java.util.HashMap<String, double[]>();
    final Handler tach = new Handler(Looper.getMainLooper());
    Runnable tacTick;

    /** 8.9.40：盘中每 30 秒自绘一次，倒计时才会走。收盘后不自动刷，避免打断阅读 */
    final Runnable beat = new Runnable() {
        @Override public void run() {
            if (tab == 0 && liveNow() && !mockOn()) {
                render();
                h.postDelayed(this, 30000);
            }
        }
    };

    /** 重算期间每 2.5 秒看一次进度 */
    final Runnable poll = new Runnable() {
        @Override public void run() {
            render();
            if (PickLocal.isRunning()) h.postDelayed(this, 2500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WrSync.applyCache(this);   // 8.11.0：先对齐口径（战法表只在 6% 阈值口径下成立）
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);

        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.HORIZONTAL);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        hd.setBackgroundColor(HD);
        hd.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = new TextView(this);
        back.setText("\u2039 \u8fd4\u56de");
        back.setTextSize(13);
        back.setTextColor(BL);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView t = new TextView(this);
        t.setText("\u6218\u6cd5");
        t.setTextSize(17);
        t.setTextColor(TX);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hd.addView(t);
        TextView rc = new TextView(this);
        rc.setText("\u91cd\u7b97");
        rc.setTextSize(13);
        rc.setTextColor(GY);
        rc.setPadding(dp(8), dp(4), dp(8), dp(4));
        rc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { recalc(); }
        });
        hd.addView(rc);
        outer.addView(hd);

        // 8.42.0：版本横幅移到页脚（footVer），首屏不再让「TAC-xxx｜过门 N 条」占一行

        // 10.7.33：时点条——战法页最容易被误读成"实时"，先把"这是几点的"写在最上面
        spotT = new TextView(this);
        spotT.setTextSize(10.5f);
        spotT.setTextColor(GY);
        spotT.setPadding(dp(11), dp(2), dp(11), 0);
        outer.addView(spotT);

        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(11), dp(6), dp(11), dp(2));
        outer.addView(tabs);

        sc = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(11), dp(7), dp(11), dp(18));
        sc.addView(list);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);
    }

    @Override
    protected void onResume() {
        super.onResume();
        GapLocal.MOCK = GapLocal.mockOn(this);      // 只在本页生效
        // 8.9.44：直接进战法页时主界面的 maybeRun 不会触发，过了时点就只能干等
        if (!GapLocal.mockOn(this)) {
            try { PickLocal.maybeRun(this); } catch (Throwable ignore) { }
        }
        render();
        h.removeCallbacks(beat);
        if (!mockOn()) h.postDelayed(beat, 30000);
        // 11.4.5：实时价走独立的 10 秒线——beat 是全量重建，不能拿它当刷新（会打断阅读与展开态）
        if (tacTick == null) tacTick = new Runnable() { @Override public void run() {
            refreshTac();
            tach.postDelayed(this, 10000);
        } };
        tach.removeCallbacksAndMessages(null);
        refreshTac();
        tach.postDelayed(tacTick, 10000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(beat);
        h.removeCallbacks(poll);
        tach.removeCallbacksAndMessages(null);
        GapLocal.MOCK = false;
    }

    void render() {
        final int sy = sc == null ? 0 : sc.getScrollY();
        if (spotT != null) {
            spotT.setText(Spot.line());
            spotT.setTextColor(Spot.stale() ? OR : GY);
        }
        buildTabs();
        list.removeAllViews();
        // 8.42.0：「模拟跑一遍完整链路」是测试入口，长期占首屏第一行，已移除（模拟数据仍可用于排查，只是不再给按钮）
        if (tab == 0) renderTac();
        else if (tab == 1) renderLib();
        else renderRec();
        if (sy > 0 && sc != null) {
            sc.post(new Runnable() {
                @Override public void run() { sc.scrollTo(0, sy); }
            });
        }
    }

    void recalc() {
        if (mockOn()) {
            Toast.makeText(this, "模拟中不重算，先点 \u00d7 清除", Toast.LENGTH_SHORT).show();
            return;
        }
        if (PickLocal.isRunning()) {
            Toast.makeText(this, "重算中：" + (PickLocal.stage().isEmpty() ? "准备" : PickLocal.stage()),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // 8.39.7（S-06）：周末点重算原来没有任何提示，跑完数字不动像是坏了。
        //   只提示不拦截——用户可能刚改完本机数据想重跑口径，拦下反而更困惑。
        boolean wk = Data.todayWeekend();
        PickLocal.run(this, "man");
        if (wk) {
            Toast.makeText(this, "周末无新行情，重算只是用同一批K线重跑（约 1~2 分钟）",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "已开始本机重算，约 1~2 分钟", Toast.LENGTH_SHORT).show();
        }
        render();
        h.removeCallbacks(poll);
        h.postDelayed(poll, 2000);
    }

    /** 当前时刻：模拟中读该步的时点，否则读真表 */
    int hmx() {
        if (GapLocal.mockOn(this)) {
            int s = Math.max(0, Math.min(MOCK_N - 1, GapLocal.mockStep(this)));
            return MOCK_HM[s];
        }
        return hm();
    }

    /** 某槽位本轮是否已跑完：模拟中按该步的进度表 */
    boolean slotDone(String slot) {
        if (GapLocal.mockOn(this)) {
            int s = Math.max(0, Math.min(MOCK_N - 1, GapLocal.mockStep(this)));
            return ("," + MOCK_DONE[s] + ",").contains("," + slot + ",");
        }
        return PickLocal.done(this, slot);
    }

    boolean mockOn() { return GapLocal.mockOn(this); }

    boolean liveNow() {
        int hm = hmx();
        return (mockOn() || PickLocal.tradeDay()) && hm >= 915 && hm <= 1530;
    }

    void buildTabs() {
        tabs.removeAllViews();
        // 8.42.0：三段主从——今日（做不做/做哪只）、战法库（用哪条/开不开）、记录（过去跑成什么样）
        String[] nm = {"今日", "战法库", "记录"};
        for (int i = 0; i < nm.length; i++) {
            final int k = i;
            TextView a = chip(nm[i], tab == k);
            a.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { tab = k; render(); }
            });
            tabs.addView(a);
        }
    }

    // ==================== 战法 ====================

    void renderTac() {
        int hm = hmx();
        boolean mock = mockOn();
        boolean td = mock || PickLocal.tradeDay();
        boolean stopped = mock ? (GapLocal.mockStep(this) == 6) : GapLocal.stopped(this);
        JSONObject cand = GapLocal.obj(this, GapLocal.K_CAND);
        boolean today = GapLocal.today().equals(cand.optString("day", ""));
        int nCand = 0;
        JSONArray items = cand.optJSONArray("items");
        if (items != null) nCand = items.length();

        // 8.9.39：盘中（9:15–15:30）默认只给「下一步」，其余折叠，免得错过 5 分钟窗口
        boolean live = td && hm >= 915 && hm <= 1530;
        if (live && !full) {
            renderLive(hm, cand, today, nCand, stopped);
            return;
        }

        JSONObject fail = GapLocal.obj(this, GapLocal.K_FAIL);
        boolean failToday = td && GapLocal.today().equals(fail.optString("day", ""));
        String st;
        int stc;
        if (mock) {
            int ms = Math.max(0, Math.min(MOCK_N - 1, GapLocal.mockStep(this)));
            String tail2 = ms == 6 ? " · 今天不出票"
                    : (ms == 7 ? " · 未出结果" : (nCand > 0 ? " · 出票 " + nCand + " 只" : " · 无票"));
            st = "模拟 " + (ms + 1) + "/" + MOCK_N + " · " + MOCK_STEP_NAME[ms] + tail2;
            stc = OR;
        } else if (!td) {
            st = "非交易日 · 下个交易日 09:31 起跑";
            stc = GY2;
        } else if (failToday && !today) {
            st = "取数失败 · " + fail.optString("why", "本轮未出结果");
            stc = OR;
        } else if (PickLocal.isRunning()) {
            st = "重算中 · " + (PickLocal.stage().isEmpty() ? "准备" : PickLocal.stage());
            stc = BL;
        } else if (today && cand.optInt("tacweak", 0) == 1) {
            // 8.46.0：战法自检为负不再整日停扫，只把今天条数砍半
            st = "战法近 20 笔为负 · 配额减半出票 " + cand.optInt("tot", 2) + " 只";
            stc = OR;
        } else if (today && nCand > 0) {
            st = "已出票 " + nCand + " 只 · " + slotName(cand.optString("slot", ""));
            stc = DN;
        } else if (today) {
            st = "已扫 " + cand.optInt("scanned", 0) + " 只 · 0 只命中";
            stc = TX;
        } else if (hm < PickLocal.OP) {
            st = "未到点 · 09:31 开始第一轮";
            stc = GY2;
        } else {
            st = "今天还没跑 · 点右上角刷新看看";
            stc = OR;
        }
        String tsTxt = "";
        try {
            String ts = cand.optString("ts", "");
            if (ts.length() >= 16 && today) tsTxt = " · " + ts.substring(11, 16) + " 更新";
        } catch (Throwable ignore) { }
        TextView s1 = new TextView(this);
        s1.setText("\u25cf  " + st + tsTxt);
        s1.setTextSize(14.5f);
        s1.setTextColor(stc);
        s1.setTypeface(null, Typeface.BOLD);
        s1.setPadding(0, dp(2), 0, dp(2));
        list.addView(s1);
        int nOkT = 0, nAllT = 0, nGapT = 0; double gapT = 0;
        try {
            org.json.JSONArray pa = cand.optJSONArray("items");
            if (pa != null) for (int i = 0; i < pa.length(); i++) {
                org.json.JSONObject o = pa.optJSONObject(i);
                if (o == null) continue;
                nAllT++;
                if (o.optInt("ok", 0) == 1) nOkT++;
                if (o.has("gap")) { gapT += o.optDouble("gap", 0); nGapT++; }
            }
        } catch (Throwable ignore) { }
        // 8.39.7（S-07）：胶囊颜色改走 int 常量，不再写 "Palette.DOWN" 字符串
        caps = Ui.caps(this, new String[][]{
                {String.valueOf(nOkT), "可做", ""},
                {String.valueOf(nAllT), "候选", ""},
                {String.valueOf(pendingSell().size()), "待卖", ""}},
                new int[]{nOkT > 0 ? Palette.DOWN : Palette.TXT5, 0,
                        pendingSell().size() > 0 ? Palette.WARN : Palette.TXT5});
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(4);
        clp.bottomMargin = dp(4);
        caps.setLayoutParams(clp);
        list.addView(caps);

        // 8.41.1：0 可做时补一句人话主因。原来只有四个 0，看不出是市场闸拦了、还是压根没扫出候选。
        if (today && nOkT == 0) {
            String why0 = whyNone(cand, nAllT, nOkT);
            if (!why0.isEmpty()) {
                TextView wn = new TextView(this);
                wn.setText(why0);
                wn.setTextSize(13.5f);
                wn.setTextColor(GY);
                wn.setLineSpacing(dp(3), 1.0f);
                wn.setPadding(0, 0, 0, dp(6));
                list.addView(wn);
            }
        }

        // 8.9.40：每天第一个动作是先卖掉昨天的，不是先买今天的。原来这块只在台账里写「待结算 N 笔」
        List<JSONObject> toSell = pendingSell();
        if (!toSell.isEmpty()) list.addView(sellBlock(toSell));

        if (today && nCand > 0) {
            title("今日候选 " + nCand + " 只", 10);
            for (int i = 0; i < nCand; i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                list.addView(candCard(o));
            }
        }

        // 8.42.0：四个时点与剔除明细收进「本轮过程」折叠——首屏只留结论、待卖与候选
        renderProc(cand, td, nCand, hm);
        renderRule();
        footVer();
    }

    /** 8.42.0：本轮过程（四个时点 + 剔除明细），默认收起；一只候选都没有时自动展开 */
    void renderProc(JSONObject cand, boolean td, int nCand, int hm) {
        int scanned = cand.optInt("scanned", 0);
        JSONObject rj = cand.optJSONObject("rej");
        int sum = 0;
        if (rj != null) {
            // 8.43.1：grid 不再计进「淘汰」——格子关闭现在只是权重 0、排到后面，
            // 票仍然可能入选，算成淘汰会跟实际通过数对不上。其余几项都是真的没进。
            sum = rj.optInt("st") + rj.optInt("gap") + rj.optInt("chg") + rj.optInt("red")
                    + rj.optInt("lim") + rj.optInt("star") + rj.optInt("cap")
                    + rj.optInt("nopx");
        }
        final boolean open0 = procOpen || nCand == 0;
        String head = "本轮过程：扫 " + scanned + " 只 → 通过 " + nCand + " 只"
                + (sum > 0 ? " · 淘汰 " + sum + " 只" : "")
                + (open0 ? "  \u25b4" : "  \u25be");
        final TextView tt = sub(head);
        tt.setTextColor(GY);
        tt.setPadding(0, dp(12), 0, dp(2));
        list.addView(tt);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(open0 ? View.VISIBLE : View.GONE);

        String[][] slots = {{"op", "09:31", "开盘建档"}, {"am", "11:32", "出名单"},
                {"rv", "14:45", "复核"}, {"pm", "15:05", "定稿"}};
        int[] at = {PickLocal.OP, PickLocal.AM, PickLocal.RV, PickLocal.PM};
        JSONArray sl = cand.optJSONArray("slots");
        for (int i = 0; i < 4; i++) {
            boolean done = slotDone(slots[i][0]);
            String note = "";
            JSONObject sr = null;
            if (sl != null) {
                for (int k = 0; k < sl.length(); k++) {
                    JSONObject p = sl.optJSONObject(k);
                    if (p != null && slots[i][0].equals(p.optString("s", ""))) { sr = p; break; }
                }
            }
            if (done && sr != null) {
                note = "扫 " + sr.optInt("scanned", 0) + " 只 → " + sr.optInt("n", 0) + " 只"
                        + (sr.optInt("stop", 0) == 1 ? "（自检为负·配额减半）" : "");
            } else if (done && slots[i][0].equals(cand.optString("slot", ""))) {
                note = "扫 " + cand.optInt("scanned", 0) + " 只 → " + nCand + " 只"
                        + (cand.optInt("tacweak", 0) == 1 ? "（自检为负·配额减半）" : "");
            }
            String mark;
            int mc;
            if (done) { mark = "\u2713"; mc = DN; }
            else if (td && hm >= at[i]) { mark = "\u2026"; mc = GY2; }
            else { mark = "\u25cb"; mc = GY2; }
            box.addView(tl(slots[i][1] + "  " + slots[i][2], mark + (note.isEmpty() ? "" : " " + note), mc));
        }

        if (rj != null) {
            String[] lbs = {"ST / 退市", "缺口不足 0.1%", "涨幅不在 1~9%", "收绿（现价≤今开）",
                    "封板买不到", "688/689 不参与", "所在格位不占先（按权重靠后）", "同通道超出只数上限",
                    "无价 / 停牌"};
            String[] keys = {"st", "gap", "chg", "red", "lim", "star", "grid", "cap", "nopx"};
            int[] vs = new int[lbs.length];
            for (int i = 0; i < lbs.length; i++) vs[i] = rj.optInt(keys[i]);
            for (int i = 0; i < lbs.length; i++) {
                for (int j = i + 1; j < lbs.length; j++) {
                    if (vs[j] > vs[i]) {
                        int tv = vs[i]; vs[i] = vs[j]; vs[j] = tv;
                        String tl0 = lbs[i]; lbs[i] = lbs[j]; lbs[j] = tl0;
                    }
                }
            }
            TextView t0 = sub("按第一个拦住它的原因归类（只记首因；「格位不占先」只表示排到后面，仍可能入选）");
            t0.setTextColor(GY2);
            t0.setPadding(0, dp(8), 0, dp(2));
            box.addView(t0);
            int base = scanned > 0 ? scanned : 1;
            boolean any = false;
            for (int i = 0; i < lbs.length; i++) {
                if (vs[i] <= 0) continue;
                any = true;
                box.addView(kv(lbs[i], vs[i] + " 只 · " + Math.round(vs[i] * 100.0 / base) + "%"));
            }
            if (!any) box.addView(kv("没有淘汰", "全部通过"));
        }
        JSONArray rejs = cand.optJSONArray("rejs");
        if (rejs != null && rejs.length() > 0) {
            TextView t2 = sub("举例（前 " + rejs.length() + " 只）");
            t2.setTextColor(GY2);
            t2.setPadding(0, dp(7), 0, dp(2));
            box.addView(t2);
            for (int i = 0; i < rejs.length(); i++) {
                JSONObject o = rejs.optJSONObject(i);
                if (o == null) continue;
                box.addView(kv(o.optString("name") + " " + o.optString("code"), o.optString("why")));
            }
        }
        tt.setOnClickListener(new View.OnClickListener() {
            boolean open = open0;
            @Override public void onClick(View v) {
                open = !open;
                procOpen = open;
                box.setVisibility(open ? View.VISIBLE : View.GONE);
                tt.setText(tt.getText().toString().replace(open ? "\u25be" : "\u25b4",
                        open ? "\u25b4" : "\u25be"));
            }
        });
        list.addView(box);
    }

    /** 8.42.0：页脚版本小字——版本号对决策无用，缩到最后一行 */
    void footVer() {
        TextView t = new TextView(this);
        t.setText(PickLocal.tacVer(this) + " · 在库 " + PickLocal.tacCount(this) + " 条 · "
                + TacLib.countOn(this) + "/15 格有战法");
        t.setTextSize(10.5f);
        t.setTextColor(GY2);
        t.setPadding(0, dp(16), 0, dp(8));
        list.addView(t);
    }

    /** 8.41.1：0 可做时的一句话主因。按「停用 → 平市总闸 → 震荡观察 → 候选全被拦 → 压根没候选」的顺序说 */
    String whyNone(JSONObject cand, int nAll, int nOk) {
        try {
            if (cand.optInt("tacweak", 0) == 1)
                return "战法自检为负：近 20 笔累计为负，今天配额已减半到 " + cand.optInt("tot", 2)
                        + " 只——没出票是候选本身没达标，不是被关了。";
            if (!cand.has("items") && !cand.has("rej"))
                return "今天还没跑出结果：点右上角「重算」跑一轮（约 1~2 分钟）。";
            int st = StateTac.state(Data.MKTC);
            if (StateTac.obs(st))
                return "环境分 " + EnvScore.total() + "（" + EnvScore.note()
                        + "）：名单照出、整体排后，谁在前面看各自的净期望。";
            if (nAll > 0 && nOk == 0) {
                HashMap<String, Integer> c = new HashMap<String, Integer>();
                JSONArray pa = cand.optJSONArray("items");
                if (pa != null) for (int i = 0; i < pa.length(); i++) {
                    JSONObject o = pa.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("why", "");
                    if (w.isEmpty()) w = "净期望没过 0.30% 门槛";
                    Integer v = c.get(w);
                    c.put(w, v == null ? 1 : v.intValue() + 1);
                }
                String top = ""; int mx = 0;
                for (String k : c.keySet()) {
                    int v = c.get(k).intValue();
                    if (v > mx) { mx = v; top = k; }
                }
                if (!top.isEmpty())
                    return nAll + " 只候选全部没达标，最大一类是「" + top + "」（" + mx + " 只），其余卡在门槛上。";
            }
            if (nAll == 0) {
                JSONObject rj = cand.optJSONObject("rej");
                int scanned = cand.optInt("scanned", 0);
                if (rj != null) {
                    String[][] L = {{"st", "ST / 退市"}, {"gap", "缺口不足 0.1%"}, {"chg", "涨幅不在 1~9%"},
                            {"red", "收绿（现价≤今开）"}, {"lim", "封板买不到"}, {"star", "688/689 不参与"},
                            {"grid", "格位不在结构档（已按权重靠后）"}, {"cap", "市值/流动性"}};
                    String top = ""; int mx = 0, sum = 0;
                    for (String[] p : L) {
                        int v = rj.optInt(p[0], 0);
                        sum += v;
                        if (v > mx) { mx = v; top = p[1]; }
                    }
                    if (mx > 0)
                        return "扫了 " + scanned + " 只，一只都没进候选：最大一类是「" + top + "」（" + mx
                                + " 只命中，八类合计 " + sum + " 项，一只票可同时命中多类）。";
                }
                return "扫了 " + scanned + " 只没出候选：当天规则下没有同时满足缺口/涨幅/结构的票。";
            }
        } catch (Throwable ignore) { }
        return "";
    }

    /** 上一交易日买入、还没结算的票 */
    List<JSONObject> pendingSell() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        JSONArray all = GapLocal.arr(this, GapLocal.K_TRACK);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null || o.has("ret")) continue;
            if (GapLocal.today().equals(o.optString("day", ""))) continue;
            out.add(o);
        }
        return out;
    }

    /** 8.9.40：今天该卖的票——上一交易日买入、还没结算的 */
    View sellBlock(List<JSONObject> rows) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(CARD);
        c.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        c.setLayoutParams(lp);
        TextView h1 = new TextView(this);
        h1.setText("今日先卖 " + rows.size() + " 笔（昨日买入）");
        h1.setTextSize(Ui.TS_BODY);
        h1.setTextColor(OR);
        h1.setTypeface(null, Typeface.BOLD);
        c.addView(h1);
        for (int i = 0; i < rows.size(); i++) {
            final JSONObject o = rows.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(5), 0, 0);
            TextView a = new TextView(this);
            a.setText(o.optString("name") + " " + o.optString("code"));
            a.setTextSize(13);
            a.setTextColor(TX);
            a.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(a);
            TextView b = new TextView(this);
            b.setText("成本 " + Nz.d(o, "px", 2));
            b.setTextSize(Ui.TS_NOTE);
            b.setTextColor(GY);
            r.addView(b);
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openDetail(o.optString("code")); }
            });
            c.addView(r);
        }
        TextView tip = new TextView(this);
        tip.setText("　次日卖出、扣 0.15%，按规则走，不看盘口");
        tip.setTextSize(11);
        tip.setTextColor(GY2);
        tip.setPadding(0, dp(4), 0, 0);
        c.addView(tip);
        return c;
    }

    static final String[] MOCK_STEP_NAME = {"09:31 开盘建档", "11:32 出名单",
            "14:45 复核", "14:50 主板买入", "15:05 定稿", "次日 09:35 结算",
            "停用线触发", "取数失败"};
    static final int[] MOCK_HM = {931, 1132, 1445, 1450, 1505, 935, 930, 931};
    static final String[] MOCK_DONE = {"op", "op,am", "op,am,rv", "op,am,rv", "op,am,rv,pm", "", "", ""};
    static final int MOCK_N = 8;

    /** 8.9.42：模拟不是一张快照，是一条链路——按六个时点逐步推进，看它每一步长什么样 */
    View mockBar() {
        final boolean on = GapLocal.mockOn(this);
        final int step = GapLocal.mockStep(this);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(6));
        g.setColor(on ? OR : Palette.WARN_12);
        g.setStroke(dp(1), on ? OR : Palette.WARN_33);
        row.setBackground(g);
        row.setPadding(dp(10), dp(4), dp(6), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        if (!on) {
            TextView t = new TextView(this);
            t.setText("模拟跑一遍完整链路 \u25b8");
            t.setTextSize(Ui.TS_NOTE);
            t.setTextColor(OR);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(t);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { goStep(0); }
            });
            return row;
        }

        TextView prev = mockBtn("\u2039", Palette.ON_KEY);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (step > 0) goStep(step - 1); }
        });
        row.addView(prev);

        TextView mid = new TextView(this);
        boolean end = step >= MOCK_N - 1;
        mid.setText(end ? "\u2713 链路跑完 · 点此清除"
                : (step + 1) + "/" + MOCK_N + "  " + MOCK_STEP_NAME[step]);
        mid.setTextSize(Ui.TS_NOTE);
        mid.setTextColor(Palette.ON_KEY);
        mid.setGravity(Gravity.CENTER);
        mid.setTypeface(null, Typeface.BOLD);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (end) {
            mid.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { clearMock(); }
            });
        }
        row.addView(mid);

        TextView next = mockBtn("\u203a", Palette.ON_KEY);
        next.setOnClickListener(new View.OnClickListener() {
            // 8.39.1：原来卡在 step<5，停用线/取数失败两步永远走不到，等于模拟链路缺了尾巴
            @Override public void onClick(View v) { if (step < MOCK_N - 1) goStep(step + 1); }
        });
        row.addView(next);

        TextView clr = mockBtn("\u00d7", Palette.ON_KEY);
        clr.setTextSize(17);
        clr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearMock(); }
        });
        row.addView(clr);
        return row;
    }

    TextView mockBtn(String s, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(2), dp(12), dp(2));
        return t;
    }

    void goStep(int step) {
        GapLocal.setMock(this, SimData.json(step, MOCK_DONE), step);
        render();
    }

    void clearMock() {
        GapLocal.clearMock(this);
        Toast.makeText(this, "已清除模拟数据，回到真实", Toast.LENGTH_SHORT).show();
        render();
    }


    /** 8.45.0：扣分项统一显示成 +0 / -1 / -2，正负号都写出来，别让人猜 */
    static String pm(int v) {
        return v > 0 ? "+" + v : String.valueOf(v);
    }

    void openDetail(String code) {
        if (code == null || code.isEmpty()) return;
        Intent i = Router.detail(this, Data.BID, code);
        startActivity(i);
    }

    /** 盘中三行：下一步 + 可买票 + 展开入口 */
    /** 11.4.5：小字行「较信号 +1.8% · 额 3.2亿」；没有实时值时留空，不编数字 */
    String tacSub(double[] lv, double sig, double stop) {
        if (lv == null || lv[2] <= 0) return "";
        StringBuilder b = new StringBuilder();
        if (sig > 0) {
            double d = (lv[2] / sig - 1) * 100;
            b.append("较信号 ").append(d >= 0 ? "+" : "").append(Fmt.fmt(d, 1)).append("%");
        }
        if (lv.length > 4 && lv[4] > 0) {
            if (b.length() > 0) b.append(" · ");
            b.append("额 ").append(Fmt.fmt(lv[4], lv[4] < 10 ? 2 : 1)).append("亿");
        }
        // 11.5.10（D-10）：「已破位」原来挂在句尾，卡片右对齐 + 单行，窄屏先被裁掉的正是这两个字。
        // 前提消失是这行的最高优先级信息，必须放句首——裁剪只会吃尾部。
        if (stop > 0 && lv[2] < stop) {
            b.insert(0, b.length() > 0 ? "已破位 · " : "已破位");
        }
        return b.toString();
    }

    /**
     * 11.5.3：成交「量」——今/昨同刻两个真实量 + 倍率。昨同刻＝昨日 1 分钟 K 按时刻整根累加，不估算。
     * 11.5.7：拼装收口到 Diagnose.volLine，与首页池行同一写法（倍数在前）；
     * 昨量根数不全时 volLine 自动退化，不再出现分母偏小导致的虚高倍率。
     */
    String tacVolTxt(double[] lv, String code) {
        if (lv == null || lv.length < 4 || lv[3] <= 0) return "";
        double prev = DataPrev.prevSameVol(code, DataPrev.hmOf(Fmt.now()));
        return "量 " + Diagnose.volLine(lv[3], prev);
    }

    /** 破位＝战法前提消失（缺口回补），用琥珀提示，不用跌绿——这是规则失效，不是单纯下跌 */
    int tacSubColor(double[] lv, double stop) {
        if (lv != null && lv[2] > 0 && stop > 0 && lv[2] < stop) return OR;
        return GY2;
    }

    /** 11.4.5：拉一次候选票的实时价。战法票是全市场扫的，不一定在池里，必须按候选清单单独取 */
    void refreshTac() {
        if (!Data.isTradingSession()) return;
        final java.util.List<String> cs = new java.util.ArrayList<String>();
        for (String k : tacTv.keySet()) cs.add(k);
        if (cs.isEmpty()) return;
        // 11.5.3：候选票最多八只，一次全补（每票一天只真拉一次）
        DataPrev.ensureP5Batch(cs, 8);
        new Thread(new Runnable() { @Override public void run() {
            try {
                final java.util.HashMap<String, double[]> m = PickTrack.quoteBatch(cs);
                if (m.isEmpty()) return;
                runOnUiThread(new Runnable() { @Override public void run() {
                    tacLive.putAll(m);
                    applyTac();
                } });
            } catch (Throwable ignore) { }
        } }).start();
    }

    /** 只改这三行文本与颜色，不重建卡片：重建会让倒计时和展开态复位 */
    void applyTac() {
        int brokenN = 0;
        for (java.util.Map.Entry<String, TextView[]> en : tacTv.entrySet()) {
            double[] v = tacLive.get(en.getKey());
            if (v == null || v[2] <= 0) continue;
            TextView[] ref = en.getValue();
            double cg = v[1] > 0 ? (v[2] / v[1] - 1) * 100 : 0;
            int col = cg >= 0 ? UP : DN;
            ref[0].setText(Fmt.fmt(v[2], 2));
            ref[0].setTextColor(col);
            ref[1].setText((cg > 0 ? "+" : "") + Fmt.fmt(cg, 2) + "%");
            ref[1].setTextColor(col);
            double sig = 0, stop = 0;
            double[] sg = tacSig.get(en.getKey());
            if (sg != null) { sig = sg[0]; stop = sg[1]; }
            ref[2].setText(tacSub(v, sig, stop));
            ref[2].setTextColor(tacSubColor(v, stop));
            if (ref.length > 3 && ref[3] != null) {
                String vt = tacVolTxt(v, en.getKey());
                ref[3].setText(vt);
                ref[3].setTextColor(tacSubColor(v, stop));
                ref[3].setVisibility(vt.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
            }
            // 破位不只写在字上：卡片左侧描一条琥珀，扫一屏也能看见哪只的前提没了
            android.view.View card = tacCard.get(en.getKey());
            boolean broken = stop > 0 && v[2] < stop;
            if (card != null) card.setBackgroundColor(broken ? Palette.TINT_WARN : CARD);
            if (broken) brokenN++;
        }
        // 11.5.14：页头那个「N 只待办」以前把破位票也算进去，看着像 N 个机会，实际有几个前提已经没了。
        // 候选数不动（动了会让人以为换了票），只在后面补一句到底几只已经失效。
        if (tacHead != null) {
            tacHead.setText(tacHeadBase + (brokenN > 0 ? "（" + brokenN + " 只已破位）" : ""));
        }
    }

    void renderLive(int hm, JSONObject cand, boolean today, int nCand, boolean stopped) {
        if (!today) nCand = 0;          // 昨天留下的候选不能算今天的待办
        tacTv.clear(); tacCard.clear(); tacSig.clear();   // 11.4.5：每次重建重新登记
        List<JSONObject> ts = pendingSell();
        if (!ts.isEmpty()) list.addView(sellBlock(ts));
        String[] nx = next(hm);
        TextView s1 = new TextView(this);
        tacHeadBase = "\u25cf  \u76d8\u4e2d " + hmTxt(hm) + " \u00b7 " + (nCand > 0 ? nCand + " 只待办" : "暂无票");
        s1.setText(tacHeadBase);
        tacHead = nCand > 0 ? s1 : null;   // 没票就不用追加破位数
        s1.setTextSize(13);
        s1.setTextColor(GY);
        list.addView(s1);

        TextView big = new TextView(this);
        big.setText(nx[0]);
        big.setTextSize(19);
        big.setTextColor(TX);
        big.setTypeface(null, Typeface.BOLD);
        big.setPadding(0, dp(10), 0, dp(2));
        list.addView(big);

        if (!nx[1].isEmpty()) {
            TextView cnt = new TextView(this);
            cnt.setText(nx[1]);
            cnt.setTextSize(Ui.TS_BODY);
            cnt.setTextColor(BL);
            cnt.setPadding(0, 0, 0, dp(4));
            list.addView(cnt);
        }

        if (stopped) {
            TextView w = new TextView(this);
            // 8.45.1：原来这句只给结论不给依据。这条停用线仍在（缺口战法自带的 20 笔滚动），
            // 但它和战法库的指针不是同一套，写清楚免得被当成「战法库把它关了」。
            w.setText("缺口战法自检：最近 20 笔已结算累计为负 → 今日配额减半（滚动转正自动恢复，与战法库指针无关）。");
            w.setTextSize(Ui.TS_BODY);
            w.setTextColor(OR);
            w.setPadding(0, dp(8), 0, 0);
            list.addView(w);
        } else if (today && nCand > 0) {
            JSONArray items = cand.optJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                LinearLayout c = new LinearLayout(this);
                c.setOrientation(LinearLayout.HORIZONTAL);
                c.setGravity(Gravity.CENTER_VERTICAL);
                c.setBackgroundColor(CARD);
                c.setPadding(dp(11), dp(10), dp(11), dp(10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(7);
                c.setLayoutParams(lp);
                LinearLayout lf = new LinearLayout(this);
                lf.setOrientation(LinearLayout.VERTICAL);
                lf.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                TextView nm = new TextView(this);
                // 11.5.16：反过来标一次。扫描页早有「战法·族」角标（这只票也是龙头族候选），
                // 但战法页看不到「这只票已经在今日名单里」——同一只票两条来路，得来回翻两个页面才对得上。
                // 只做标注，不参与判定：名单分档仍以服务端 pick.json 为唯一权威。
                String _nmCode = o.optString("code", "");
                String _nmBase = o.optString("name") + " " + _nmCode;
                JSONObject _pk = Data.pickOf(_nmCode);
                String _pkTag = _pk == null ? "" : Data.plainTag(_pk.optString("act"), _pk.optString("sell"));
                if (_pkTag.isEmpty()) {
                    nm.setText(_nmBase);
                } else {
                    android.text.SpannableStringBuilder _nb = new android.text.SpannableStringBuilder(
                            _nmBase + "  ·  名单 " + _pkTag);
                    int _st = _nmBase.length();
                    _nb.setSpan(new android.text.style.ForegroundColorSpan(
                                    "可做".equals(_pkTag) ? Palette.KEY : Palette.TXT3),
                            _st, _nb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    _nb.setSpan(new android.text.style.RelativeSizeSpan(0.78f),
                            _st, _nb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    nm.setText(_nb);
                }
                nm.setTextSize(14);
                nm.setTextColor(TX);
                lf.addView(nm);

                TextView ac = new TextView(this);
                int ch = o.optInt("chan", 0);
                String acT;
                if (ch == 0) {
                    acT = "15:05 盘后挂单";
                    if (hm >= 1505 && hm < 1530) acT += " · 还剩 " + mm(1530, hm) + " 分钟";
                } else {
                    acT = (hm >= 1445 && hm < 1450) ? "还有 " + mm(1450, hm) + " 分钟可买" : "14:50 前买入";
                }
                ac.setText(acT);
                ac.setTextSize(Ui.TS_NOTE);
                ac.setTextColor(ch == 0 ? GY : OR);
                if (hm >= 1445 && hm < 1450 && ch == 1) ac.setTypeface(null, Typeface.BOLD);
                ac.setPadding(0, dp(2), 0, 0);
                lf.addView(ac);

                // 8.45.0：评分构成摊开——这只票为什么排在这儿，四个扣项各扣了多少，一眼能对上
                TextView sc = new TextView(this);
                sc.setText("净 " + (o.optDouble("net", 0) >= 0 ? "+" : "") + Fmt.fmt(o.optDouble("net", 0), 2) + "%"
                        + " ｜ 态档 " + pm(o.optInt("gbs", 0))
                        + " ｜ 体检 " + pm(o.optInt("hbs", 0))
                        + " ｜ 环境 " + pm(o.optInt("env", 0))
                        + " ｜ 排位 " + Fmt.fmt(o.optDouble("risk", 0), 2));
                sc.setTextSize(Ui.TS_NOTE);
                sc.setTextColor(GY);
                sc.setPadding(0, dp(2), 0, 0);
                lf.addView(sc);
                c.addView(lf);
                // 11.4.5：右侧从「一个快照价」改成三行——现价 / 当日涨跌% / 较信号·成交额。
                // 战法票的 px 是信号价，读者真正要判断的是「现在相对信号价高了多少」，
                // 只看当日涨跌幅看不出这个差；成交额用来判断有没有量承接。
                double _sig = o.optDouble("px", 0), _stop = o.optDouble("stop", 0);
                double[] _lv = tacLive.get(o.optString("code", ""));
                double _px = _lv != null && _lv[2] > 0 ? _lv[2] : _sig;
                double _cg = _lv != null && _lv[2] > 0 && _lv[1] > 0 ? (_lv[2] / _lv[1] - 1) * 100 : o.optDouble("chg", 0);
                LinearLayout rt = new LinearLayout(this);
                rt.setOrientation(LinearLayout.VERTICAL);
                rt.setGravity(Gravity.RIGHT);
                TextView px = new TextView(this);
                px.setText(_px > 0 ? Fmt.fmt(_px, 2) : "--");
                px.setTextSize(17);
                px.setTextColor(_cg >= 0 ? UP : DN);
                px.setGravity(Gravity.RIGHT);
                rt.addView(px);
                TextView pv = new TextView(this);
                pv.setText((_cg > 0 ? "+" : "") + Fmt.fmt(_cg, 2) + "%");
                pv.setTextSize(11);
                pv.setTextColor(_cg >= 0 ? UP : DN);
                pv.setGravity(Gravity.RIGHT);
                rt.addView(pv);
                TextView sub = new TextView(this);
                sub.setText(tacSub(_lv, _sig, _stop));
                sub.setTextSize(9.5f);
                sub.setTextColor(tacSubColor(_lv, _stop));
                sub.setGravity(Gravity.RIGHT);
                sub.setSingleLine(true);
                rt.addView(sub);
                TextView vol = new TextView(this);
                vol.setText(tacVolTxt(_lv, o.optString("code", "")));
                vol.setTextSize(9.5f);
                vol.setTextColor(tacSubColor(_lv, _stop));
                vol.setGravity(Gravity.RIGHT);
                vol.setSingleLine(true);
                vol.setVisibility(tacVolTxt(_lv, o.optString("code", "")).isEmpty()
                        ? android.view.View.GONE : android.view.View.VISIBLE);
                rt.addView(vol);
                c.addView(rt);
                final String cd = o.optString("code", "");
                c.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { openDetail(cd); }
                });
                tacTv.put(cd, new TextView[]{px, pv, sub, vol});
                tacCard.put(cd, c);
                tacSig.put(cd, new double[]{_sig, _stop});
                list.addView(c);
            }
        } else {
            TextView w = new TextView(this);
            w.setText(today ? "今天扫过，没有票同时满足四个条件。" : "今天还没跑到出票环节。");
            w.setTextSize(Ui.TS_BODY);
            w.setTextColor(GY);
            w.setPadding(0, dp(8), 0, 0);
            list.addView(w);
        }

        TextView more = new TextView(this);
        more.setText("看完整（时点 / 剔除 / 台账） \u25b8");
        more.setTextSize(12);
        more.setTextColor(BL);
        more.setPadding(0, dp(14), 0, 0);
        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { full = true; render(); }
        });
        list.addView(more);

        TextView small = new TextView(this);
        small.setText("盘中只留下一步，收盘后自动恢复完整视图。");
        small.setTextSize(11);
        small.setTextColor(GY2);
        small.setPadding(0, dp(6), 0, 0);
        list.addView(small);
    }

    /** 返回 {动作, 倒计时} */
    String[] next(int hm) {
        if (hm < 931) return new String[]{"等 09:31 开盘建档", mm(931, hm) + " 分钟后"};
        if (hm < 1132) return new String[]{"等 11:32 出午间名单", mm(1132, hm) + " 分钟后"};
        if (hm < 1445) return new String[]{"等 14:45 复核出主板名单", mm(1445, hm) + " 分钟后"};
        if (hm < 1450) return new String[]{"主板可买窗口", "14:50 前，还有 " + mm(1450, hm) + " 分钟"};
        if (hm < 1505) return new String[]{"主板窗口已过", "等 15:05 双创定稿，" + mm(1505, hm) + " 分钟后"};
        if (hm < 1530) return new String[]{"双创盘后定价窗口", "15:30 前挂单，按收盘价成交"};
        return new String[]{"今天已收工", "明天 09:31 再来"};
    }

    /** 台账 + 规则（完整视图的下半段） */
    // ==================== 战法库（8.42.0） ====================

    void renderLib() {
        List<TacLib.Row> rs = TacLib.list(this);
        HashMap<String, String> pk = TacLib.picks(this);
        double[][][] gg = PickLocal.grid(this);
        final String[] MK = {"跌市", "平市", "涨市"};

        int slots = 0;
        for (int mk = 0; mk <= 2; mk++)
            for (int b = 0; b <= 4; b++)
                if (TacLib.slotKey(pk, rs, mk, b) != null) slots++;

        TextView h = new TextView(this);
        h.setText("当前口径 " + (PickLocal.isStrict() ? "严格笔" : "标准笔")
                + " · 在库 " + rs.size() + " 条 · 15 格中 " + slots + " 格有战法");
        h.setTextSize(Ui.TS_BODY);
        h.setTextColor(TX);
        h.setTypeface(null, Typeface.BOLD);
        h.setPadding(0, dp(2), 0, dp(2));
        list.addView(h);

        TextView hint = sub("每格跟一条主战法，点右侧「换」改成本档别的战法。"
                + "但「跟谁」不等于「做不做」：每格还要过证据线——该格该持有期的笔均 ≥ "
                + Fmt.fmt(PickLocal.TAC_LINE, 2) + "% 才出手。线不到就空着，样本更新后自动恢复。");
        hint.setTextColor(GY2);
        hint.setLineSpacing(dp(2), 1.0f);
        list.addView(hint);

        if (rs.isEmpty()) {
            TextView e = sub("这一套口径还没有可用的战法表（表为空或读取失败），先在设置里更新战法表。");
            e.setTextColor(OR);
            e.setPadding(0, dp(10), 0, 0);
            list.addView(e);
            footVer();
            return;
        }

        for (int mk = 0; mk <= 2; mk++) {
            title(MK[mk], 12);
            // 8.43.1：整档一格都不过线时说清是「本档确实不做」，不是「数据没拉到」。
            // 平市五格历史上全为负，用户看到五个「证据不足」会以为是表没下下来。
            if (gg != null) {
                int live = 0;
                for (int b = 0; b <= 4 && live == 0; b++) {
                    String key = TacLib.slotKey(pk, rs, mk, b);
                    if (key == null) continue;
                    for (int i = 0; i < rs.size(); i++) {
                        TacLib.Row r = rs.get(i);
                        if (key.equals(r.key) && r.hold >= 1 && r.hold <= 4
                                && gg[mk][b][r.hold - 1] >= PickLocal.TAC_LINE) { live++; break; }
                    }
                }
                if (live == 0) {
                    TextView z = sub("本档五格在各自持有期上的笔均都没过 "
                            + Fmt.fmt(PickLocal.TAC_LINE, 2)
                            + "%，本环境整档不出手——不是表没拉到，是这几格历史上确实不赚钱。");
                    z.setTextColor(OR);
                    list.addView(z);
                }
            }
            for (int b = 4; b >= 0; b--) {
                final int fmk = mk, fb = b;
                String key = TacLib.slotKey(pk, rs, mk, b);
                TacLib.Row r = null;
                for (int i = 0; i < rs.size(); i++) {
                    if (key != null && key.equals(rs.get(i).key)) { r = rs.get(i); break; }
                }

                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackgroundColor(CARD);
                card.setPadding(dp(11), dp(8), dp(11), dp(8));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(5);
                card.setLayoutParams(lp);

                LinearLayout lf = new LinearLayout(this);
                lf.setOrientation(LinearLayout.VERTICAL);
                lf.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

                TextView nm = new TextView(this);
                nm.setTextSize(14f);
                nm.setTextColor(r == null ? GY2 : TX);
                nm.setText("加分 " + b + "　" + (r == null ? "这格不做" : shortName(r)));
                lf.addView(nm);
                // 8.43.0：这一格到底出不出手，看的是「该格该持有期的笔均」，不是选了哪条
                double ga = Double.NaN;
                if (gg != null && r != null && r.hold >= 1 && r.hold <= 4) ga = gg[mk][b][r.hold - 1];
                if (!Double.isNaN(ga)) {
                    TextView gl = new TextView(this);
                    gl.setTextSize(Ui.TS_NOTE);
                    gl.setTextColor(ga >= PickLocal.TAC_LINE ? (ga > 0 ? UP : GY2) : OR);
                    gl.setPadding(0, dp(1), 0, 0);
                    gl.setText("该格 " + Fmt.fmt(ga, 2) + "%/笔（线 " + Fmt.fmt(PickLocal.TAC_LINE, 2) + "%）· "
                            + (ga >= PickLocal.TAC_LINE ? "过线，本环境可出手" : "证据不足，本环境不出手"));
                    lf.addView(gl);
                }

                TextView mt = new TextView(this);
                mt.setTextSize(Ui.TS_NOTE);
                mt.setPadding(0, dp(2), 0, 0);
                if (r == null) {
                    mt.setTextColor(GY2);
                    mt.setText("点「换」可从本档战法里挑一条；本档没有覆盖 " + b + " 分的战法时只能空着");
                } else {
                    double sc = 0.5 * r.avg + 0.5 * r.avg1y;
                    boolean weak = r.dt > 0 && r.dt < 1.0;
                    mt.setTextColor(r.avg > 0 ? GY : OR);
                    mt.setText(Fmt.fmt(r.avg, 2) + "%/笔 · 近一年 " + Fmt.fmt(r.avg1y, 2)
                            + "% · " + fmtN(r.n) + " 笔 · t " + Fmt.fmt(r.dt, 2)
                            + (weak ? "（证据偏弱）" : ""));
                    TextView mt2 = new TextView(this);
                    mt2.setTextSize(Ui.TS_NOTE);
                    mt2.setTextColor(GY2);
                    mt2.setPadding(0, dp(1), 0, 0);
                    mt2.setText("综合分 " + Fmt.fmt(sc, 2)
                            + (r.isBest ? " · 默认" : "")
                            + (r.oo >= 0 ? " · 次日低开≤" + r.oo + "%" : "")
                            + " · 日均 " + Fmt.fmt(r.perday, 1) + " 笔");
                    lf.addView(mt2);
                }
                lf.addView(mt);
                card.addView(lf);

                TextView sw = chip("换", true);
                sw.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { pickDialog(fmk, fb, rs); }
                });
                card.addView(sw);
                list.addView(card);
            }
        }

        TextView note = sub("表内口径：笔均净收益、胜率、盈亏比、样本笔数、日级 t 均来自产线 tactics 表，未在手机端补算。"
                + "一格只有一条战法时也显示「换」，因为同一格可能还有别的加分段覆盖它。");
        note.setTextColor(GY2);
        note.setPadding(0, dp(12), 0, 0);
        list.addView(note);
        footVer();
    }

    /** 「b4-4｜持T+4」这种短名，卡片一行放得下 */
    String shortName(TacLib.Row r) {
        return "b" + (r.blo == r.bhi ? String.valueOf(r.blo) : r.blo + "-" + r.bhi)
                + "｜持T+" + r.hold;
    }

    /** 选这一格跟哪条：候选 = 本档所有覆盖该 b 的战法 + 「这格不做」 */
    void pickDialog(final int mkt, final int b, List<TacLib.Row> rs) {
        final List<TacLib.Row> cand = new ArrayList<TacLib.Row>();
        for (int i = 0; i < rs.size(); i++) {
            TacLib.Row r = rs.get(i);
            if (r.mkt == mkt && r.blo <= b && b <= r.bhi) cand.add(r);
        }
        if (cand.isEmpty()) {
            Toast.makeText(this, "本档没有覆盖 " + b + " 分的战法", Toast.LENGTH_SHORT).show();
            return;
        }
        final String cur = TacLib.slotKey(TacLib.picks(this), rs, mkt, b);
        String[] items = new String[cand.size() + 2];
        for (int i = 0; i < cand.size(); i++) {
            TacLib.Row r = cand.get(i);
            items[i] = shortName(r) + "　" + Fmt.fmt(r.avg, 2) + "% · 近1年 " + Fmt.fmt(r.avg1y, 2)
                    + "% · n" + r.n + (r.key.equals(cur) ? "　← 当前" : (r.isBest ? "　默认" : ""));
        }
        items[cand.size()] = "这格先不做";
        items[cand.size() + 1] = "恢复全部默认";

        new android.app.AlertDialog.Builder(this)
                .setTitle("加分 " + b + " 这一格跟谁")
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which < cand.size()) {
                            TacLib.setPick(StTacActivity.this, mkt, b, cand.get(which).key);
                        } else if (which == cand.size()) {
                            TacLib.setPick(StTacActivity.this, mkt, b, TacLib.OFF);
                        } else {
                            TacLib.resetPicks(StTacActivity.this);
                        }
                        render();
                    }
                })
                .show();
    }

    /** 笔数显示：一万以上折成「万」，避免一长串数字挤掉指标 */
    String fmtN(int n) {
        if (n >= 10000) return Fmt.fmt(n / 10000.0, 1) + " 万";
        return String.valueOf(n);
    }

    void renderTrack() {
        title("台账（模拟口径，不是你的真实成交）", 10);
        JSONArray tr = GapLocal.arr(this, GapLocal.K_TRACK);
        int doneN = 0, win = 0, pend = 0;
        double sum = 0;
        int[] per = new int[2];
        double[] ps = new double[2];
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null) continue;
            if (!o.has("ret")) { pend++; continue; }
            double r = o.optDouble("ret", 0);
            doneN++;
            sum += r;
            if (r > 0) win++;
            int ch = o.optInt("chan", 0);
            if (ch < 0 || ch > 1) ch = 0;
            per[ch]++;
            ps[ch] += r;
        }
        double[] r20 = GapLocal.roll20(this);
        String w0 = "", w1 = "";
        int wc = 0;
        for (int i = tr.length() - 1; i >= 0 && wc < 20; i--) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null || !o.has("ret")) continue;
            if (w1.isEmpty()) w1 = o.optString("day", "");
            w0 = o.optString("day", "");
            wc++;
        }
        String l1 = "最近 20 笔 " + (r20[0] > 0 ? signed(r20[1]) + "%" : "--")
                + " ｜ 停用线 0 ｜ " + (r20[0] >= 20
                ? (r20[1] < 0 ? "已触发" : "未触发")
                : "还差 " + (int) (20 - r20[0]) + " 笔判定");
        if (!w0.isEmpty() && w1.length() >= 10) {
            l1 += "\n窗口 " + w0.substring(5) + " ~ " + w1.substring(5);
        }
        list.addView(kv("判定窗口", l1));
        // 8.39.1：台账只留最近 300 笔/240 天，叫「全期」会让人当成上市以来全部
        list.addView(kv("台账期内", doneN == 0 ? "还没有已结算记录"
                : doneN + " 笔 · 笔均 " + signed(sum / doneN) + "% · 胜率 "
                + String.format(java.util.Locale.US, "%.1f", win * 100.0 / doneN) + "%"));
        for (int ch = 0; ch < 2; ch++) {
            if (per[ch] == 0) continue;
            list.addView(kv(GapTac.CH_NAME[ch], per[ch] + " 笔 · 笔均 "
                    + signed(ps[ch] / per[ch]) + "% ｜ 回测 "
                    + String.format(java.util.Locale.US, "%.3f", GapTac.ALL[ch]) + "%"));
        }
        int skipN = 0;
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null || !o.has("ret")) continue;
            if (GapLocal.skipped(o)) skipN++;
        }
        if (skipN > 0) {
            list.addView(kv("执行", "规则 " + doneN + " 笔 ｜ 记你买了 " + (doneN - skipN)
                    + " 笔（没买 " + skipN + " 笔）"));
        }
        if (pend > 0) list.addView(kv("待结算", pend + " 笔（今天买的明天才结算）"));
    }

    void renderRule() {
        final TextView rule = sub("规则：跳空未补 + 收红 + 涨幅 1~9% + 未封板  " + (ruleOpen ? "\u25b4" : "\u25be"));
        rule.setTextColor(GY2);
        rule.setPadding(0, dp(12), 0, dp(2));
        final TextView ruleBody = sub("缺口 = 今日最低 / 昨收 − 1，须 ≥ 0.1%；\n"
                + "只在「板块 × 市场档」开着的格子里出票；\n"
                + "双创走 15:05 盘后固定价格，主板 14:45 出、14:50 前后买；\n"
                + "次日卖出、扣 0.15%。最近 20 笔累计为负自动停用。\n\n"
                + "口径：买价取记录时刻现价（14:45 / 15:05），卖价取次日结算时现价，按 0.15% 双边成本计算。"
                + "这是「若完全按规则执行」的模拟账，不记录实际成交；没买的笔可以在记录页标掉，"
                + "停用线只按你真正买过的笔判定。");
        ruleBody.setTextColor(GY2);
        ruleBody.setVisibility(ruleOpen ? View.VISIBLE : View.GONE);
        ruleBody.setPadding(0, dp(3), 0, 0);
        rule.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ruleOpen = !ruleOpen;
                ruleBody.setVisibility(ruleOpen ? View.VISIBLE : View.GONE);
                rule.setText(ruleOpen ? "规则：跳空未补 + 收红 + 涨幅 1~9% + 未封板  \u25b4"
                        : "规则：跳空未补 + 收红 + 涨幅 1~9% + 未封板  \u25be");
            }
        });
        list.addView(rule);
        list.addView(ruleBody);
    }

    // ==================== 记录 ====================

    void renderRec() {
        // 8.42.0：台账（模拟口径）从战法页首屏搬到记录页——它不参与今天出不出手的决策
        renderTrack();
        JSONArray tr = GapLocal.arr(this, GapLocal.K_TRACK);
        JSONArray days = GapLocal.arr(this, GapLocal.K_DAYS);

        int doneN = 0, win = 0, skipN = 0;
        double sum = 0, winSum = 0, lossSum = 0, worst = 0;
        int winN = 0, lossN = 0, curLose = 0, maxLose = 0;
        Map<String, List<JSONObject>> map = new HashMap<String, List<JSONObject>>();
        List<String> order = new ArrayList<String>();
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null) continue;
            String d = o.optString("day", "");
            if (d.isEmpty()) continue;
            if (!map.containsKey(d)) { map.put(d, new ArrayList<JSONObject>()); order.add(d); }
            map.get(d).add(o);
            if (o.has("ret")) {
                double r = o.optDouble("ret", 0);
                doneN++;
                if (GapLocal.skipped(o)) skipN++;
                sum += r;
                if (r > 0) { win++; winN++; winSum += r; curLose = 0; }
                else {
                    lossN++; lossSum += r; curLose++;
                    if (curLose > maxLose) maxLose = curLose;
                    if (r < worst) worst = r;
                }
            }
        }

        // 顶部汇总
        TextView s = new TextView(this);
        s.setText(doneN == 0 ? "还没有已结算记录" : "已结算 " + doneN + " 笔 · 笔均 " + signed(sum / doneN)
                + "% · 胜率 " + String.format(java.util.Locale.US, "%.1f", win * 100.0 / doneN) + "%");
        s.setTextSize(14);
        s.setTextColor(TX);
        s.setTypeface(null, Typeface.BOLD);
        list.addView(s);
        if (doneN > 0) {
            list.addView(kv("均赢 / 均亏", (winN == 0 ? "--" : signed(winSum / winN) + "%")
                    + " / " + (lossN == 0 ? "--" : signed(lossSum / lossN) + "%")
                    + (lossN == 0 ? "" : "（赢亏比 "
                    + String.format(java.util.Locale.US, "%.2f",
                    Math.abs((winSum / Math.max(1, winN)) / (lossSum / Math.max(1, lossN)))) + "）")));
        }

        if (doneN > 0) {
            list.addView(kv("极端", "最大单笔 " + signed(worst) + "% ｜ 最长连亏 "
                    + (maxLose == 0 ? "0 笔" : maxLose + " 笔")));
        }
        if (skipN > 0) {
            double es = 0;
            int en = 0, ew = 0;
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || !o.has("ret") || GapLocal.skipped(o)) continue;
                double r = o.optDouble("ret", 0);
                es += r; en++;
                if (r > 0) ew++;
            }
            list.addView(kv("执行账", en == 0 ? "没有一笔真的买了"
                    : en + " 笔 · 笔均 " + signed(es / en) + "% · 胜率 "
                    + String.format(java.util.Locale.US, "%.1f", ew * 100.0 / en) + "%"
                    + "（另有 " + skipN + " 笔标了没买，不计入）"));
        }

        // 空仓日：K_DAYS 里有、台账里没有
        List<String> emptyDays = new ArrayList<String>();
        for (int i = 0; i < days.length(); i++) {
            JSONObject o = days.optJSONObject(i);
            if (o == null) continue;
            String d = o.optString("day", "");
            if (d.isEmpty() || map.containsKey(d)) continue;
            emptyDays.add(d);
            map.put(d, new ArrayList<JSONObject>());
            order.add(d);
        }

        Collections.sort(order, new Comparator<String>() {
            @Override public int compare(String a, String b) { return b.compareTo(a); }
        });

        int shown = 0;
        for (int i = 0; i < order.size() && shown < 40; i++, shown++) {
            String d = order.get(i);
            List<JSONObject> rows = map.get(d);
            list.addView(dayHead(d, rows));
            if (rows.isEmpty()) {
                list.addView(dayEmpty(d, days));
            }
            for (int k = 0; k < rows.size(); k++) list.addView(recRow(rows.get(k)));
        }

        list.addView(sub("按天倒序，最多显示最近 40 天；台账只保留最近 300 笔，更早的已截断。"));
        list.addView(sub("空仓日只留一行扫描结论 —— 分不清「没票」和「没跑」，是回看时最容易误判的地方。"
                + "\n没有出现的日期＝那天没跑（进程没起或没到点），不是没票。"));
        dragonPaper();
    }

    /**
     * 10.7.35：龙头族纸面汇总 + 「看逐笔」入口。
     *
     * 汇总原来只有一行「纸面结算 N 笔，平均 X%」，看不出是几笔、哪几笔亏、
     * 有没有「开盘没低开够」的记录被算进胜率。这里给一句汇总 + 一个入口，
     * 逐笔在 StTacTrackActivity 里按族铺开并与这句汇总并排自检（差 >0.01pp 直接报警）。
     */
    void dragonPaper() {
        JSONArray tr = DragonLocal.trackOf(this);
        int done = 0, win = 0, bad = 0;
        double sum = 0;
        // 11.0.0：断板族拆空间板 / 非空间板（只算 tok=1 的记录，未启用期单列）
        int bt = 0, bn = 0, boff = 0;
        double bts = 0, bns = 0;
        // 11.1.1：与回测对不对得上，算法与逐笔页同源（同一个 DragonTac.baseExp），两页不会各算一套
        double baseSum = 0;
        int baseN = 0;
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null) continue;
            if (o.optInt("ok", 1) != 1) { bad++; continue; }
            if (!o.has("ret")) continue;
            double r = o.optDouble("ret", 0);
            sum += r;
            done++;
            if (r > 0) win++;
            double be = DragonTac.baseExp(o.optInt("fam", DragonTac.UNFAM), o.optInt("top", 0), o.optInt("tok", 0));
            if (!Double.isNaN(be)) { baseSum += be; baseN++; }
            if (o.optInt("fam", DragonTac.UNFAM) == DragonTac.BROKEN) {
                if (o.optInt("tok", 0) == 0) boff++;
                else if (o.optInt("top", 0) == 1) { bt++; bts += r; }
                else { bn++; bns += r; }
            }
        }
        list.addView(secTitle2("龙头族纸面", DragonTac.VER));
        // 11.0.1：成本双档。0.15 是回测基线，0.40 是"到实盘还剩多少"，两行同一控件，不新增行。
        double real = done == 0 ? 0 : sum / done - DragonTac.COST_GAP;
        // 11.1.1：回测基线对照（与逐笔页同一行口径），样本不足就明说不足
        String vsBase = "";
        if (done >= 10 && baseN >= 10) {
            double base = baseSum / baseN;
            vsBase = "（回测基线 " + signed(base) + "%，差 " + signed(sum / done - base) + "pp）";
        } else if (done > 0) {
            vsBase = "（样本不足 10 笔，暂不给回测对照）";
        }
        String one = done == 0
                ? "还没有已结算记录（记 " + bad + " 笔没成交）· 15:12 收盘后开始记"
                : "已结算 " + done + " 笔 · 笔均 " + signed(sum / done) + "% · 胜率 "
                  + String.format(java.util.Locale.US, "%.1f", win * 100.0 / done) + "%"
                  + (bad > 0 ? "（另有 " + bad + " 笔没成交，不计入）" : "") + vsBase
                  + "\n真实成本 0.40% 口径：笔均 " + signed(real) + "%"
                  + (real > 0 ? "，仍为正" : "，已转负");
        TextView s = new TextView(this);
        s.setText(one);
        s.setTextSize(Ui.TS_BODY);
        s.setTextColor(GY);
        s.setLineSpacing(dp(2), 1f);
        list.addView(s);

        // 11.0.0：断板族两档。n<3 只给笔数——1 笔就报笔均等于编结论。
        if (bt + bn > 0) {
            StringBuilder sb = new StringBuilder("断板分档：");
            sb.append("空间板 ").append(bt).append(" 笔");
            if (bt >= 3) sb.append("，笔均 ").append(signed(bts / bt)).append("%（回测 +")
                    .append(Fmt.fmt(DragonTac.EXP_TOP, 2)).append("%）");
            else sb.append("（不足 3 笔，不给均值）");
            sb.append("\n　　　　　非空间板 ").append(bn).append(" 笔");
            if (bn >= 3) sb.append("，笔均 ").append(signed(bns / bn)).append("%（回测 +")
                    .append(Fmt.fmt(DragonTac.EXP_TOP_NON, 2)).append("%）");
            else sb.append("（不足 3 笔，不给均值）");
            if (boff > 0) sb.append("\n　　　　　另有 ").append(boff).append(" 笔为识别未启用期，未分档");
            TextView d2 = new TextView(this);
            d2.setText(sb.toString());
            d2.setTextSize(Ui.TS_NOTE);
            d2.setTextColor(GY2);
            d2.setLineSpacing(dp(2), 1f);
            d2.setPadding(0, dp(3), 0, 0);
            list.addView(d2);
        }

        int n = tr.length();
        TextView go = new TextView(this);
        go.setText("看逐笔（" + n + "）›");
        go.setTextSize(Ui.TS_BODY);
        go.setTextColor(BL);
        go.setPadding(0, dp(5), 0, dp(10));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(StTacActivity.this, StTacTrackActivity.class)); }
                catch (Throwable e) {
                    Toast.makeText(StTacActivity.this, "打不开逐笔页：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        list.addView(go);
    }

    View secTitle2(String name, String note) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(14), 0, dp(3));
        TextView a = new TextView(this);
        a.setText(name);
        a.setTextSize(13.5f);
        a.setTextColor(TX);
        a.setTypeface(null, Typeface.BOLD);
        r.addView(a);
        TextView b = new TextView(this);
        b.setText("  " + note);
        b.setTextSize(Ui.TS_NOTE);
        b.setTextColor(GY2);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(b);
        return r;
    }

    View dayHead(String day, List<JSONObject> rows) {
        int n = rows.size();
        double sum = 0;
        int settled = 0;
        for (int i = 0; i < n; i++) {
            JSONObject o = rows.get(i);
            if (o.has("ret")) { sum += o.optDouble("ret", 0); settled++; }
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(13), 0, dp(3));
        TextView a = new TextView(this);
        a.setText(dayLabel(day));
        a.setTextSize(13);
        a.setTextColor(TX);
        a.setTypeface(null, Typeface.BOLD);
        a.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(a);
        TextView b = new TextView(this);
        if (n == 0) b.setText("无票");
        else if (settled == 0) b.setText(n + " 笔 · 待结算");
        else b.setText(n + " 笔 · " + signed(sum) + "%");
        b.setTextSize(Ui.TS_NOTE);
        b.setTextColor(n > 0 && settled > 0 && sum < 0 ? DN : GY);
        r.addView(b);
        return r;
    }

    View dayEmpty(String day, JSONArray days) {
        int scanned = 0, stopped = 0;
        for (int i = 0; i < days.length(); i++) {
            JSONObject o = days.optJSONObject(i);
            if (o != null && day.equals(o.optString("day"))) {
                scanned = o.optInt("scanned", 0);
                stopped = o.optInt("stopped", 0);
                break;
            }
        }
        TextView t = new TextView(this);
        t.setText("　扫 " + scanned + " 只 · 0 命中" + (stopped == 1 ? "（自检为负·配额减半）" : ""));
        t.setTextSize(Ui.TS_NOTE);
        t.setTextColor(GY2);
        t.setPadding(0, dp(2), 0, dp(5));
        return t;
    }

    View recRow(JSONObject o) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(CARD);
        c.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        c.setLayoutParams(lp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(o.optString("name") + " " + o.optString("code"));
        nm.setTextSize(13);
        nm.setTextColor(TX);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);
        TextView ret = new TextView(this);
        if (o.has("ret")) {
            double r = o.optDouble("ret", 0);
            ret.setText(signed(r) + "%");
            ret.setTextColor(r >= 0 ? UP : DN);
        } else {
            ret.setText("待结算");
            ret.setTextColor(GY2);
        }
        ret.setTextSize(13.5f);
        ret.setTypeface(null, Typeface.BOLD);
        r1.addView(ret);
        c.addView(r1);

        double ex = o.optDouble("exit", 0);
        TextView r2 = new TextView(this);
        r2.setText("　买入 " + Nz.d(o, "px", 2) + " → " + (ex > 0 ? "卖出 " + Fmt.fmt(ex, 2) : "次日再结算")
                + " ｜ " + (o.optInt("chan", 0) == 0 ? "双创" : "主板"));
        r2.setTextSize(Ui.TS_NOTE);
        r2.setTextColor(GY);
        r2.setPadding(0, dp(3), 0, 0);
        c.addView(r2);

        TextView r3 = new TextView(this);
        r3.setText("　缺口 " + Nz.d(o, "gap", 2) + "% · 当日 "
                + Nz.pct(o, "chg")
                + (o.optString("exit_day", "").isEmpty() ? "" : " · " + o.optString("exit_day") + " 结算"));
        r3.setTextSize(11);
        r3.setTextColor(GY2);
        r3.setPadding(0, dp(1), 0, 0);
        c.addView(r3);

        final boolean sk = GapLocal.skipped(o);
        final String d = o.optString("day", ""), cd = o.optString("code", "");
        TextView r4 = new TextView(this);
        r4.setText(sk ? "\u3000已标记没买 \u00b7 点此撤销" : "\u3000没买？标一下");
        r4.setTextSize(11);
        r4.setTextColor(sk ? OR : GY2);
        r4.setPadding(0, dp(4), 0, 0);
        r4.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GapLocal.markSkip(StTacActivity.this, d, cd, !sk);
                render();
            }
        });
        c.addView(r4);
        return c;
    }

    // ==================== 通用 ====================

    View candCard(JSONObject o) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(CARD);
        c.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        c.setLayoutParams(lp);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(this);
        nm.setText(o.optString("name") + " " + o.optString("code"));
        nm.setTextSize(13.5f);
        nm.setTextColor(TX);
        nm.setTypeface(null, Typeface.BOLD);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(nm);
        TextView px = new TextView(this);
        px.setText(Nz.d(o, "px", 2) + "  " + Nz.pct(o, "chg"));
        px.setTextSize(13.5f);
        px.setTextColor(o.optDouble("chg", 0) >= 0 ? UP : DN);
        r1.addView(px);
        c.addView(r1);

        int ch = o.optInt("chan", 0);
        String act = ch == GapTac.CH_CY ? "15:05 盘后挂单，按收盘价成交" : "14:50 前照价买入";
        TextView r2 = new TextView(this);
        r2.setText("缺口 " + Nz.d(o, "gap", 2) + "% · 未回补 · "
                + (ch == 0 ? "双创" : "主板"));
        r2.setTextSize(Ui.TS_NOTE);
        r2.setTextColor(GY);
        r2.setPadding(0, dp(3), 0, 0);
        c.addView(r2);

        double sp = o.optDouble("stop", 0);
        if (sp > 0) {
            TextView r4 = new TextView(this);
            r4.setText("失效 跌破 " + Fmt.fmt(sp, 2) + "（昨收，补缺即无效）");
            r4.setTextSize(Ui.TS_NOTE);
            r4.setTextColor(Palette.BAD);
            r4.setPadding(0, dp(2), 0, 0);
            c.addView(r4);
        }

        TextView r3 = new TextView(this);
        r3.setText("\u2192 " + act);
        r3.setTextSize(12);
        r3.setTextColor(BL);
        r3.setPadding(0, dp(2), 0, 0);
        c.addView(r3);

        final String cd = o.optString("code", "");
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDetail(cd); }
        });
        return c;
    }

    TextView chip(String s, boolean on) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Ui.TS_BODY);
        t.setPadding(dp(15), dp(5), dp(15), dp(5));
        t.setTextColor(on ? Palette.ACCENT : GY);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(on ? Palette.ACCENT_20 : Palette.CLEAR);
        g.setStroke(dp(1), on ? Palette.ACCENT_53 : Palette.WHITE_20);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    View tl(String left, String right, int rc) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        TextView a = new TextView(this);
        a.setText(left);
        a.setTextSize(Ui.TS_BODY);
        a.setTextColor(TX);
        a.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(a);
        TextView b = new TextView(this);
        b.setText(right);
        b.setTextSize(12);
        b.setTextColor(rc);
        r.addView(b);
        return r;
    }

    View kv(String k, String v) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        TextView a = new TextView(this);
        a.setText(k);
        a.setTextSize(12);
        a.setTextColor(GY2);
        a.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(a);
        TextView b = new TextView(this);
        b.setText(v);
        b.setTextSize(12);
        b.setTextColor(GY);
        r.addView(b);
        return r;
    }

    void title(String s, int top) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Ui.TS_NOTE);
        t.setTextColor(GY2);
        t.setPadding(0, dp(top), 0, dp(2));
        list.addView(t);
    }

    TextView sub(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Ui.TS_NOTE);
        t.setTextColor(GY2);
        t.setLineSpacing(dp(2), 1f);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    /** 2026-11-27 → 11-27 周四 */
    static String dayLabel(String ymd) {
        try {
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            java.util.Date d = in.parse(ymd);
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(d);
            String[] wd = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            return ymd.substring(5) + " " + wd[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        } catch (Throwable e) { return ymd; }
    }

    static String pct(double v) {
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v) + "%";
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v);
    }

    static String hmTxt(int hm) {
        return String.format(java.util.Locale.US, "%02d:%02d", hm / 100, hm % 100);
    }

    static int mm(int to, int from) {
        int t = (to / 100) * 60 + to % 100, f = (from / 100) * 60 + from % 100;
        return Math.max(0, t - f);
    }

    static String slotName(String slot) {
        if ("op".equals(slot)) return "开盘建档";
        if ("am".equals(slot)) return "11:32 出名单";
        if ("rv".equals(slot)) return "14:45 复核";
        if ("pm".equals(slot)) return "15:05 定稿";
        return "手动重算";
    }

    int hm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
