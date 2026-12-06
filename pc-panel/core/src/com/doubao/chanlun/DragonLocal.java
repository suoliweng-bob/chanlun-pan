package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;

/**
 * 龙头族（7.35.0，纸面跑阶段）。
 *
 * 三族都只做 T+1：事件日 D 收盘判定 → D+1 开盘买 → D+1 收盘卖，扣 0.15%。
 *   龙头首阴：D 日昨日连板≥2、今日未涨停、今日跌幅≤−4%
 *   断板次日：D 日昨日涨停、今日未封、今日涨跌幅 −2%~+6%
 *   二板+深低开：D 日连板≥2、D+1 开盘≤昨收−3%（开盘那一刻才成立）
 *
 * 数据全部本地滚动：15:05 用东财全市场快照判涨停 → 存 dragon_pool（只留 6 日）→ 生成次日候选。
 * 纸面跑阶段只记录、不参与「今日名单」，也不写自选。
 */
public class DragonLocal {

    static final String K_POOL = "dragon_pool";      // {"2026-11-27":[{"c","n","p","ch","h"}]}
    static final String K_NEXT = "dragon_next";      // 次日候选 {base_day, items[]}
    static final String K_TRACK = "dragon_track";    // 纸面记录 [{day,base,fam,code,name,bp,open,exit,ret,ok,why}]
    // 11.0.1：结算价存根 {day:{code:close}}，只留 6 日。用于「昨天没结算成功，今天补」——
    // PickTrack.quote 只给实时价，昨天的收盘价拿不回来，只能当天顺手存一份。
    static final String K_CLOSE = "dragon_close";
    static final int MAXDAY = 6;                     // 池子只留 6 个交易日
    static final int MAXTRACK = 400;
    static final int PAGES = 20;                     // 20 页 × 100 只，按成交额降序

    public static volatile String stage = "";

    // ---------------- 15:05：判涨停、存池、生成次日候选 ----------------
    public static void pump(Context c) {
        try { pump0(c); } catch (Throwable ignore) { } finally { stage = ""; }
    }

    static void pump0(Context c) throws Exception {
        int t = hm();
        // 10.7.32：两个窗口——收盘后 15:12 起主跑；次日 08:30~09:15 补算（昨夜手机没跑时的唯一补救）
        boolean afterClose = t >= 1512;
        boolean preOpen = t >= 830 && t < 915;
        if (!afterClose && !preOpen) return;
        String baseDay = preOpen ? prevWeekday() : today();
        if (preOpen && !needCatchUp(c, baseDay)) return;   // 上一交易日已生成过就不重复跑
        String day = baseDay;
        JSONObject pool = obj(c, K_POOL);
        JSONArray prev = latestBefore(pool, day);
        HashMap<String, Integer> prevH = hist(prev);
        HashMap<String, Double> prevPx = pxMap(prev);
        // 11.0.0：昨日全市场最高连板（空间板基准）。prevH 为空时 maxH=0，顶部的 top 一律为 0。
        int maxH = 0;
        for (Integer v : prevH.values()) {
            if (v != null && v.intValue() > maxH) maxH = v.intValue();
        }

        stage = "龙头族 全市场快照";
        List<String[]> snap = snap(c);
        if (snap.isEmpty()) return;                  // 取不到就保持原样，不覆盖正确结果
        // 10.7.32：盘前补算必须自检——若快照的涨跌幅全是 0（源在盘前不返回上一交易日涨幅），
        // 直接放弃并写明原因，绝不拿一堆 0% 硬判涨停
        int nlim = 0;
        for (int i = 0; i < snap.size(); i++) {
            String[] s0 = snap.get(i);
            if (Fmt.num(s0[3]) >= th(s0[0], s0[1])) nlim++;
        }
        if (preOpen && (nlim < 5 || snap.size() < 800)) {
            JSONObject bad = new JSONObject();
            bad.put("base_day", day);
            bad.put("m20", Fmt.fmt(Data.MKTC != null ? Data.MKTC[2] / 10000.0 * 100 : 0, 2));
            bad.put("why", "盘前补算失败：行情快照里只有 " + nlim + " 只涨停（共 " + snap.size()
                    + " 只），源在盘前没有返回上一交易日涨幅。今天不生成候选，请 15:12 前保持手机联网重算。");
            bad.put("items", new JSONArray());
            saveObj(c, K_NEXT, bad);
            return;
        }

        // 11.0.0：空间板识别的前提是「池够全」——昨日池太薄算出的 maxH 会偏低，
        // 把跟随票误标成空间板。宁可整批不标（tok=0），也不给别人一个错的 top。
        boolean topOk = prevH.size() >= DragonTac.TOP_MIN_POOL && snap.size() >= DragonTac.TOP_MIN_SNAP;

        HashMap<String, Double> chg = new HashMap<String, Double>();
        JSONArray lim = new JSONArray();
        // 11.1.0：连板高度的第二数据源。本地口径是「昨日池 h + 1」，池只要断一天
        // （手机没跑、或那天全市场无涨停）高度就退化成 1，空间板（h == 全市场最高）随之全错；
        // 08:30 盘前补算则必然断档。收盘后与盘前补算都拉一次当日涨停池，用官方 lbc 覆盖本地推算值。
        // 拿不到（不足 20 只、或返回日期不是目标日）就整批退回本地口径，不做半用。
        HashMap<String, Integer> ext = (afterClose || preOpen) ? ztPool(day) : new HashMap<String, Integer>();
        boolean extOk = ext.size() >= 20;
        for (int i = 0; i < snap.size(); i++) {
            String[] s = snap.get(i);
            double ch = Fmt.num(s[3]);
            chg.put(s[0], ch);
            if (ch >= th(s[0], s[1])) {
                JSONObject o = new JSONObject();
                o.put("c", s[0]);
                o.put("n", s[1]);
                o.put("p", Fmt.num(s[2]));
                o.put("ch", ch);
                Integer ph = prevH.get(s[0]);
                Integer eh = extOk ? ext.get(s[0]) : null;
                // hs=1 表示高度取自涨停池 lbc（可自愈），hs=0 表示本地「昨日池+1」推算
                o.put("h", eh != null ? eh.intValue() : (ph == null ? 1 : ph.intValue() + 1));
                o.put("hs", eh != null ? 1 : 0);
                lim.put(o);
            }
        }
        pool.put(day, lim);
        trimPool(pool);
        saveObj(c, K_POOL, pool);

        // —— 次日候选 ——
        double m20 = Data.MKTC != null ? Data.MKTC[2] / 10000.0 : 0;
        JSONArray items = new JSONArray();
        String why = "";
        if (m20 > DragonTac.HOT / 100.0) {
            why = "沪深300 20 日 +" + Fmt.fmt(m20 * 100, 2) + "%，属强涨档：龙头族按规则关闭"
                    + "（该档三族只有 +0.16/+0.28，赔率撑不住），明日只记录不出票";
        } else {
            // 首阴 / 断板：看「昨日连板」与今日状态
            for (String cd : prevH.keySet()) {
                if (!chg.containsKey(cd)) continue;         // 今日不在快照（成交额太小或停牌）
                boolean limToday = hasCode(lim, cd);
                if (limToday) continue;
                double ch = chg.get(cd).doubleValue();
                int h = prevH.get(cd).intValue();
                int fam = DragonTac.UNFAM;
                // 10.7.31（12-03 二轮）：首阴门槛提到连板≥3。2 板首阴 +0.23，+0.3% 滑点就转负
                if (h >= 3 && ch <= -4) fam = DragonTac.SHOU;
                // 10.7.31：断板只收昨日连板≥3（3 板 +0.42~+0.60、≥4 板 +1.49~+1.78）；
                // 1 板最好的格子也只有 +0.47、"1 板+跌≤-4%" 只剩 +0.05，2 板 +0.08~+0.32，全部退出。
                else if (h >= 3 && ch <= 6) fam = DragonTac.BROKEN;
                // 8.43.1：不属三族的票不再在这里 continue——候选池只负责召回，
                // 形态不合族就打个「未归族」标签照样列出来，靠 capRank 的分数排到后面。
                // 它没有战法背书，落地阶段不会生成纸面记录（见 exec0）。
                JSONObject o = new JSONObject();
                o.put("fam", fam);
                o.put("code", cd);
                o.put("name", nameOf(lim, prev, cd));
                o.put("bp", prevPx.containsKey(cd) ? prevPx.get(cd).doubleValue() : 0);
                o.put("ch", ch);
                o.put("h", h);
                // 11.0.0：h 是「昨日连板高度」，maxH 也是昨日全市场最大值，同一把尺子。
                // 并列最高都标 1（同日两只 5 板断板），不去重。
                o.put("top", (DragonTac.TOP_ON && topOk && h == maxH) ? 1 : 0);
                o.put("cur", chg.containsKey(cd) ? 1 : 0);
                items.put(o);
            }
            // 二板+：今日连板≥2，明日开盘再看低开幅度
            // 10.7.31：样本库无涨停日行情，低开族只剩 8 个可复算样本 → CAP=0 时不再生成候选
            for (int i = 0; DragonTac.CAP[DragonTac.LOWOPEN] > 0 && i < lim.length(); i++) {
                JSONObject o = lim.optJSONObject(i);
                if (o == null || o.optInt("h") < 2) continue;
                JSONObject x = new JSONObject();
                x.put("fam", DragonTac.LOWOPEN);
                x.put("code", o.optString("c"));
                x.put("name", o.optString("n"));
                x.put("bp", o.optDouble("p", 0));
                x.put("ch", o.optDouble("ch", 0));
                x.put("h", o.optInt("h"));
                items.put(x);
            }
            items = capRank(items);
        }

        JSONObject nx = new JSONObject();
        nx.put("base_day", day);
        nx.put("m20", Fmt.fmt(m20 * 100, 2));
        nx.put("why", why);
        // 11.0.0：mh 永远写真实值（池为空写 0）；tok=0 表示这一批的 top 不可信，页面要明说。
        nx.put("mh", maxH);
        nx.put("tok", (DragonTac.TOP_ON && topOk) ? 1 : 0);
        // 11.1.0：hs=1 表示本批连板高度来自涨停池 lbc（断档也能自愈），0 表示纯本地推算
        nx.put("hs", extOk ? 1 : 0);
        nx.put("items", items);
        saveObj(c, K_NEXT, nx);

        // 11.0.1：收盘后把「今天该结算的纸面记录」的收盘价存一份。
        // 只做 afterClose——盘前补算时快照是昨收，存进去会把补账算错。
        if (afterClose) cacheClose(c, day, snap);
    }

    /**
     * 11.1.0：连板高度第二数据源——东方财富涨停池的 lbc（连板数）。
     *
     * 为什么要它：本地高度是「昨日池 h + 1」，只认自己写过的池。池断一天（手机没跑、
     * 或那天全市场无涨停），次日全市场高度都会退化成 1，空间板（h == 昨日最高）直接失效；
     * 08:30 盘前补算时池多半也是空的。这是纯推算无法自愈的缺口。
     *
     * 口径核对（2026-12-03 实测）：接口返回 tc=88、qdate=20261203，
     * 首条 000158 常山北明 lbc=6、fbt=92500 → lbc 就是「含今日在内的连续涨停天数」，
     * 与本地 h 同义，可直接覆盖。
     *
     * 失败处理：返回不足 20 只、qdate 与目标日不符（接口在非交易日会回上一交易日），
     * 一律当失败，调用方整批退回本地口径，绝不用半天数据混着算。
     */
    static HashMap<String, Integer> ztPool(String day) {
        HashMap<String, Integer> out = new HashMap<String, Integer>();
        try {
            String d = day.replace("-", "");
            String u = "https://push2ex.eastmoney.com/getTopicZTPool?ut=7eea3edcaed734bea9cbfc24409ed989"
                    + "&dpt=wz.ztzt&Pageindex=0&pagesize=600&sort=fbt:asc&date=" + d;
            String s = Data.http(u, "https://quote.eastmoney.com/", "UTF-8", 4000, 6000);
            return parseZt(s, Integer.parseInt(d));
        } catch (Throwable ignore) { }
        return out;
    }

    /**
     * 11.1.0：涨停池解析（纯函数，可单测）——把接口 JSON 拆成 code → lbc。
     * qdate 必须等于目标日：接口在非交易日/参数失效时会返回「最近一个交易日」的池，
     * 那种数据按今天用就会把昨日高度当今日，比不用更坏。缺 lbc 的条目直接跳过。
     */
    static HashMap<String, Integer> parseZt(String s, int ymd) {
        HashMap<String, Integer> out = new HashMap<String, Integer>();
        try {
            if (s == null || s.length() == 0 || ymd <= 0) return out;
            JSONObject j = new JSONObject(s);
            JSONObject dt = j.optJSONObject("data");
            if (dt == null) return out;
            if (dt.optInt("qdate", 0) != ymd) return out;
            JSONArray a = dt.optJSONArray("pool");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String cd = o.optString("c", "");
                int lbc = o.optInt("lbc", 0);
                if (cd.length() > 0 && lbc > 0) out.put(cd, Integer.valueOf(lbc));
            }
        } catch (Throwable ignore) { }
        return out;
    }

    /**
     * 11.0.1：结算价存根。
     * 纸面记录在 D 日生成、D+1 收盘结算；若 D+1 那天手机没跑/没网，settle 就漏了，
     * 而 PickTrack.quote 只给实时价，事后拿不回当天收盘价 → 这笔永久没结果。
     * 15:12 的快照里就有收盘价，顺手存 6 天，次日即可补账。
     */
    static void cacheClose(Context c, String day, List<String[]> snap) {
        try {
            JSONObject close = obj(c, K_CLOSE);
            JSONObject m = new JSONObject();
            HashMap<String, String> px = new HashMap<String, String>();
            for (int i = 0; i < snap.size(); i++) {
                String[] s = snap.get(i);
                if (s != null && s.length > 2) px.put(s[0], s[2]);
            }
            JSONArray tr = arr(c, K_TRACK);
            int n = 0;
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null) continue;
                if (!day.equals(o.optString("day"))) continue;   // 只存今天买入的那批
                String code = o.optString("code");
                String p = px.get(code);
                if (p == null) continue;
                double v = Fmt.num(p);
                if (v <= 0) continue;
                m.put(code, v);
                n++;
            }
            if (n == 0) return;                                  // 今天没记录就不写空的
            close.put(day, m);
            trimPool(close);                                     // 与池同样只留 6 日
            saveObj(c, K_CLOSE, close);
        } catch (Throwable ignore) { }
    }

    // ---------------- 9:31：按开盘价落地（族三在这里才判低开） ----------------
    public static void exec(Context c) {
        try { exec0(c); } catch (Throwable ignore) { } finally { stage = ""; }
    }

    static void exec0(Context c) throws Exception {
        String day = today();
        JSONObject nx = obj(c, K_NEXT);
        String base = nx.optString("base_day", "");
        if (base.isEmpty() || base.equals(day)) return;         // 没东西可执行
        if (gapDays(base, day) > 4) return;                     // 隔了太久（漏档），不拿旧候选硬做
        JSONArray items = nx.optJSONArray("items");
        if (items == null || items.length() == 0) return;
        JSONArray tr = arr(c, K_TRACK);
        if (hasDay(tr, day)) return;                            // 当天只执行一次

        stage = "龙头族 记开盘";
        List<JSONObject> rows = new ArrayList<JSONObject>();
        List<JSONObject> low = new ArrayList<JSONObject>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            int fam = it.optInt("fam");
            String code = it.optString("code");
            double[] q = PickTrack.quote(code);
            if (q == null || q[0] <= 0) continue;
            double op = q[0], pc = q[1];
            if (pc <= 0) continue;
            double oo = (op / pc - 1) * 100;
            if (fam == DragonTac.UNFAM) continue;      // 8.43.1：未归族只出现在候选里，不落纸面记录
            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("base", base);
            o.put("fam", fam);
            o.put("code", code);
            o.put("name", it.optString("name"));
            // 11.0.0：把候选阶段的空间板判定带进纸面记录，否则逐笔页无法拆「空间板 / 非空间板」。
            // tok 一并记下——识别未启用期（tok=0）的 top 不可信，统计时要单列。
            o.put("top", it.optInt("top", 0));
            o.put("mh", nx.optInt("mh", 0));
            o.put("tok", nx.optInt("tok", 0));
            o.put("bp", round2(pc));
            o.put("open", round2(op));
            o.put("oo", round2(oo));
            // 11.0.2：可成交性。开盘价贴在涨停价上 → 排队买不到，记 ok=0 但要留痕，
            // 不能悄悄消失（"少了一笔"和"没成交"是两件事，页面上要分得开）。
            double zt = q.length > 4 ? q[4] : 0;
            o.put("zt", round2(zt));
            if (DragonTac.unbuyable(op, zt)) {
                o.put("ok", 0);
                o.put("why", "开盘即涨停（" + Fmt.fmt(zt, 2) + "），一字板/秒板按买不到处理，不计入");
                rows.add(o);
                continue;
            }
            if (fam == DragonTac.LOWOPEN) {
                o.put("ok", oo <= -3 ? 1 : 0);
                if (oo > -3) o.put("why", "开盘只低开 " + Fmt.fmt(oo, 2) + "%，没到 −3%，这族不做");
                low.add(o);
            } else {
                o.put("ok", 1);
                rows.add(o);
            }
        }
        // 族三只留低开最深的那 1 只
        Collections.sort(low, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                double x = a.optDouble("oo", 0), y = b.optDouble("oo", 0);
                return x < y ? -1 : (x > y ? 1 : 0);
            }
        });
        int taken = 0;
        for (int i = 0; i < low.size(); i++) {
            JSONObject o = low.get(i);
            if (o.optInt("ok") == 1 && taken < DragonTac.CAP[DragonTac.LOWOPEN]) { taken++; rows.add(o); }
            else if (o.optInt("ok") == 0) rows.add(o);          // 记下「不够低」的，不占名额
        }
        for (int i = 0; i < rows.size(); i++) tr.put(rows.get(i));
        trimTrack(tr);
        saveArr(c, K_TRACK, tr);
    }

    // ---------------- 15:05：当日收盘结算（T+1 收盘卖） ----------------
    public static void settle(Context c) {
        try { settle0(c); } catch (Throwable ignore) { }
    }

    static void settle0(Context c) throws Exception {
        if (hm() < 1512) return;                 // 10.7.32：与 pm 槽一致，收盘定稿后再结算
        String day = today();
        JSONArray tr = arr(c, K_TRACK);
        JSONObject close = obj(c, K_CLOSE);
        boolean ch = false;
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null) continue;
            if (o.has("ret")) continue;
            if (o.optInt("ok") != 1) continue;
            double op = o.optDouble("open", 0);
            if (op <= 0) continue;
            String d = o.optString("day", "");
            double ex;
            boolean back = false;
            if (day.equals(d)) {
                double[] q = PickTrack.quote(o.optString("code"));
                if (q == null || q[2] <= 0) continue;      // 当天网络抖动就等下一轮，不标丢失
                ex = q[2];
            } else {
                // 11.0.1：补账。原来只结算 day==today，漏一天就永久没结果（丢的不是数字，是这一笔）。
                // 用当天 15:12 存下的收盘价补；存根也没有（那天压根没跑）就标 lost，明说不可补。
                JSONObject m = close.optJSONObject(d);
                double v = m == null ? 0 : m.optDouble(o.optString("code"), 0);
                if (v <= 0) {
                    o.put("lost", 1);
                    ch = true;
                    continue;
                }
                ex = v;
                back = true;
            }
            double ret = (ex / op - 1) * 100 - DragonTac.COST;
            o.put("exit", round2(ex));
            o.put("ret", round2(ret));
            if (back) o.put("bck", 1);
            ch = true;
        }
        if (ch) saveArr(c, K_TRACK, tr);
    }

    /**
     * 10.7.33：给首页/战法页一句「为什么没出候选」。
     * 空串表示有候选（不用解释）；否则返回可直接展示的一句话。
     */
    public static String note(Context c) {
        try {
            JSONObject nx = obj(c, K_NEXT);
            String why = nx.optString("why", "");
            if (why != null && !why.isEmpty()) return why;
            if (nx.optString("base_day", "").isEmpty()) {
                return "还没有判定：15:12 收盘后跑一次才有次日候选";
            }
            JSONArray it = nx.optJSONArray("items");
            if (it == null || it.length() == 0) {
                return "本次判定无候选：昨日没有「连板≥3 且今日未封」的票";
            }
            return "";
        } catch (Throwable e) { return ""; }
    }

    /** 10.7.35：纸面逐笔原件（只读副本语义——调用方不改）。战法页「看逐笔」页用它逐笔复核汇总。 */
    public static JSONArray trackOf(Context c) {
        try { return arr(c, K_TRACK); } catch (Throwable e) { return new JSONArray(); }
    }

    /**
     * 10.7.34：当日龙头族候选 code → 族简称（首阴 / 断板 / 低开）。
     * 只给名单页做「战法候选」角标用，不改任何判定，也不把候选并进今日名单
     * （纸面跑阶段的口径仍是「只记录、不参与今日名单」）。
     */
    public static HashMap<String, String> famToday(Context c) {
        HashMap<String, String> m = new HashMap<String, String>();
        try {
            JSONObject nx = obj(c, K_NEXT);
            if (nx == null || nx.optString("base_day", "").isEmpty()) return m;
            JSONArray it = nx.optJSONArray("items");
            if (it == null) return m;
            final String[] SN = {"首阴", "断板", "低开"};
            for (int i = 0; i < it.length(); i++) {
                JSONObject o = it.optJSONObject(i);
                if (o == null) continue;
                int f = o.optInt("fam", DragonTac.UNFAM);
                if (f < 0 || f > 2) continue;             // 未归族不标
                String code = o.optString("code", "");
                if (code.isEmpty()) continue;
                // 11.0.0：角标后缀。断板族标「空间板5板」；首阴只标「最高板」（不改排序，不给优先级称谓）。
                // tok=0 时一律不标——识别未启用期宁可不标，也不给一个可能错的 top。
                String tag = SN[f];
                if (nx.optInt("tok", 0) == 1 && o.optInt("top", 0) == 1) {
                    if (f == DragonTac.BROKEN) tag = tag + "·空间板" + o.optInt("h", 0) + "板";
                    else if (f == DragonTac.SHOU) tag = tag + "·最高板";
                }
                m.put(code, tag);
            }
        } catch (Throwable ignore) { }
        return m;
    }

    // ---------------- 页面文本 ----------------
    public static String txt(Context c) {
        StringBuilder b = new StringBuilder();
        try {
            JSONObject nx = obj(c, K_NEXT);
            JSONArray items = nx.optJSONArray("items");
            int n = items == null ? 0 : items.length();
            b.append("【龙头族 · 纸面跑】").append(DragonTac.VER).append("\n");
            b.append("规则：次日开盘买、当日收盘卖、扣 0.15%；强涨档（沪深300 20 日 >+")
                    .append(Fmt.fmt(DragonTac.HOT, 1)).append("%）整体不做。\n");
            String base = nx.optString("base_day", "");
            if (base.isEmpty()) {
                b.append("状态：还没有候选（需要 15:05 跑过一次，第二天起才有「昨日涨停」可比）\n");
            } else {
                // 11.1.0：连板高度来源写在同一行，不加块——hs=0 时高度是本地推算，空间板可信度打折
                b.append("最近一次判定：").append(base).append(" 收盘 → 次日候选 ").append(n).append(" 只")
                        .append(nx.optInt("hs", 0) == 1 ? "（高度源：涨停池）" : "（高度源：本地推算）").append("\n");
                // 11.0.0：识别未启用时明说（错标比不标更坏，但静默不标会让人以为功能没做）
                if (nx.optInt("tok", 0) == 0) {
                    b.append("  空间板识别未启用（昨日池/快照未达 ").append(DragonTac.TOP_MIN_POOL)
                            .append(" 只 / ").append(DragonTac.TOP_MIN_SNAP)
                            .append(" 只），本批 top 一律按 0 处理，昨日最高 ").append(nx.optInt("mh", 0))
                            .append(" 板\n");
                }
                String why = nx.optString("why", "");
                if (!why.isEmpty()) b.append("  ").append(why).append("\n");
                for (int i = 0; i < n; i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    int fam = o.optInt("fam");
                    b.append("  ").append(DragonTac.NAME[fam]).append(" ").append(o.optString("name"))
                            .append(" ").append(o.optString("code"))
                            .append(" 昨收 ").append(Fmt.fmt(o.optDouble("bp", 0), 2))
                            .append(" 今日 ").append(Fmt.fmt(o.optDouble("ch", 0), 2)).append("%");
                    if (fam == DragonTac.LOWOPEN) b.append("（明日低开>3% 才成立）");
                    // 11.0.0：空间板标记。断板族给「空间板(5板)」，首阴族只写「最高板」——
                    // 首阴的 top 不改排序，也就不给它一个看起来像优先级的称谓。
                    else if (o.optInt("top", 0) == 1) {
                        if (fam == DragonTac.BROKEN) b.append(" · 空间板(").append(o.optInt("h", 0)).append("板)");
                        else if (fam == DragonTac.SHOU) b.append(" · 最高板");
                    }
                    b.append("\n");
                }
            }
            JSONArray tr = arr(c, K_TRACK);
            int done = 0, okn = 0;
            double sum = 0, sumOk = 0;
            int[] per = new int[3];
            double[] perSum = new double[3];
            int[] perOk = new int[3];
            // 11.0.0：断板族按空间板 / 非空间板拆两档（只统计 tok=1 的记录，识别未启用期单列）
            int bTop = 0, bTopOk = 0, bNon = 0, bOff = 0;
            double bTopSum = 0, bNonSum = 0;
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || !o.has("ret")) continue;
                double r = o.optDouble("ret", 0);
                int fam = o.optInt("fam");
                if (fam >= DragonTac.UNFAM) continue;     // 8.43.1：未归族没有回测基线，不进分族统计
                done++;
                sum += r;
                per[fam]++;
                perSum[fam] += r;
                if (r > 0) { okn++; perOk[fam]++; sumOk += r; }
                if (fam == DragonTac.BROKEN) {
                    if (o.optInt("tok", 0) == 0) bOff++;
                    else if (o.optInt("top", 0) == 1) { bTop++; bTopSum += r; if (r > 0) bTopOk++; }
                    else { bNon++; bNonSum += r; }
                }
            }
            b.append("\n纸面结算：").append(done).append(" 笔");
            if (done > 0) {
                b.append("，平均 ").append(Fmt.fmt(sum / done, 3)).append("%/笔，胜率 ")
                        .append(Fmt.fmt(okn * 100.0 / done, 1)).append("%");
                // 11.0.1：成本双档。0.15 是回测基线（理想值），0.40 才是"到实盘还剩多少"。
                double rr = sum / done - DragonTac.COST_GAP;
                b.append("\n真实成本（双边 ").append(Fmt.fmt(DragonTac.COST_REAL, 2)).append("%）：笔均 ")
                        .append(Fmt.fmt(rr, 3)).append("%/笔").append(rr > 0 ? "，仍为正" : "，已转负")
                        .append("；上面那行 0.15% 口径只用于与回测对照");
            }
            // 11.0.1：补账与丢账都要说清，否则「样本数少了」看不出为什么
            int bckN = 0, lostN = 0;
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null) continue;
                if (o.optInt("bck", 0) == 1) bckN++;
                if (o.optInt("lost", 0) == 1) lostN++;
            }
            if (bckN > 0) b.append("\n其中 ").append(bckN).append(" 笔为次日补账（用当天存下的收盘价结算）");
            if (lostN > 0) b.append("\n另有 ").append(lostN).append(" 笔漏结算且缺当日收盘价，无法补账（不进统计）");
            b.append("\n");
            b.append("\n对账目标：30 个交易日或 60 笔，符号一致率 ≥70%、笔均落在回测 ±0.40pp 内才放开。\n");
            for (int f = 0; f < 3; f++) {
                if (per[f] == 0) continue;
                b.append("  ").append(DragonTac.NAME[f]).append("：").append(per[f]).append(" 笔，平均 ")
                        .append(Fmt.fmt(perSum[f] / per[f], 3)).append("%（回测 ")
                        .append(Fmt.fmt(DragonTac.EXP[f], 3)).append("%），胜率 ")
                        .append(Fmt.fmt(perOk[f] * 100.0 / per[f], 1)).append("%\n");
            }
            // 11.0.0：断板族两档。n<3 只给笔数不给均值——1 笔就报"平均"等于编结论。
            if (bTop + bNon > 0) {
                b.append("  断板分档：\n");
                b.append("    空间板　：").append(bTop).append(" 笔");
                if (bTop >= 3) b.append("，笔均 ").append(Fmt.fmt(bTopSum / bTop, 3))
                        .append("%（回测 +").append(Fmt.fmt(DragonTac.EXP_TOP, 2)).append("%）");
                else b.append("（不足 3 笔，不给均值）");
                b.append("\n    非空间板：").append(bNon).append(" 笔");
                if (bNon >= 3) b.append("，笔均 ").append(Fmt.fmt(bNonSum / bNon, 3))
                        .append("%（回测 +").append(Fmt.fmt(DragonTac.EXP_TOP_NON, 2)).append("%）");
                else b.append("（不足 3 笔，不给均值）");
                b.append("\n");
                if (bOff > 0) b.append("    （另有 ").append(bOff).append(" 笔为识别未启用期，未分档）\n");
            }
            b.append("\n三族回测口径：\n");
            for (int f = 0; f < 3; f++) b.append("  ").append(DragonTac.line(f)).append("\n");
            b.append("  ").append("每族上限 ").append(DragonTac.CAP[0]).append("/")
                    .append(DragonTac.CAP[1]).append("/").append(DragonTac.CAP[2])
                    .append(" 只，合计 ≤").append(DragonTac.TOTAL_CAP).append(" 只\n");
            b.append("注：纸面跑阶段只记录、不并入今日名单，也不写自选。");
        } catch (Throwable e) {
            b.append("龙头族读取失败：").append(e.getMessage());
        }
        return b.toString();
    }

    // ---------------- 数据 ----------------
    static List<String[]> snap(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        for (int pn = 1; pn <= PAGES; pn++) {
            try {
                String u = "https://push2.eastmoney.com/api/qt/clist/get?pn=" + pn
                        + "&pz=100&po=1&np=1&fltt=2&invt=2&fid=f6"
                        + "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f12,f14,f2,f3";
                String t = Data.http(u, "https://quote.eastmoney.com/", "UTF-8");
                JSONObject j = new JSONObject(t);
                JSONObject d = j.optJSONObject("data");
                if (d == null) continue;
                JSONArray arr = d.optJSONArray("diff");
                if (arr == null) {
                    JSONObject dd = d.optJSONObject("diff");
                    if (dd == null) continue;
                    arr = new JSONArray();
                    java.util.Iterator<String> it = dd.keys();
                    while (it.hasNext()) arr.put(dd.optJSONObject(it.next()));
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String code = o.optString("f12");
                    if (code == null || code.length() != 6) continue;
                    out.add(new String[]{code, o.optString("f14"),
                            String.valueOf(Fmt.num(o.optString("f2"))),
                            String.valueOf(Fmt.num(o.optString("f3")))});
                }
            } catch (Throwable ignore) { }
            try { Thread.sleep(100); } catch (Throwable ignore) { }
        }
        return out;
    }

    /** 涨停幅度阈值（%） */
    static double th(String code, String name) {
        boolean st = name != null && name.toUpperCase().contains("ST");
        if (code.startsWith("30") || code.startsWith("688") || code.startsWith("689")) return 19.5;
        if (code.startsWith("8") || code.startsWith("4")) return 29.5;
        return st ? 4.5 : 9.5;
    }

    /** 10.7.32：上一个工作日（不查节假日日历，节假日由"快照自检"兜住） */
    static String prevWeekday() {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.add(java.util.Calendar.DAY_OF_MONTH, -1);
            while (c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SATURDAY
                    || c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY) {
                c.add(java.util.Calendar.DAY_OF_MONTH, -1);
            }
            return f.format(c.getTime());
        } catch (Throwable e) { return today(); }
    }

    /** 10.7.32：盘前补算前先看上一交易日的候选有没有生成过 */
    static boolean needCatchUp(Context c, String day) {
        return !day.equals(obj(c, K_NEXT).optString("base_day", ""));
    }

    /** 10.7.32：今天有没有落下纸面记录（用于 op 槽只在成功后 mark） */
    static boolean trackedToday(Context c) {
        try { return hasDay(arr(c, K_TRACK), today()); } catch (Throwable e) { return false; }
    }

    static JSONArray capRank(JSONArray items) {
        try {
            List<JSONObject> byFam0 = new ArrayList<JSONObject>();
            List<JSONObject> byFam1 = new ArrayList<JSONObject>();
            List<JSONObject> byFam2 = new ArrayList<JSONObject>();
            List<JSONObject> byUnf = new ArrayList<JSONObject>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                int f = o.optInt("fam");
                if (f == DragonTac.SHOU) byFam0.add(o);
                else if (f == DragonTac.BROKEN) byFam1.add(o);
                else if (f == DragonTac.LOWOPEN) byFam2.add(o);
                else byUnf.add(o);                 // 8.43.1：未归族单独一桶，不许混进二板+
            }
            // 首阴：先按昨日连板高度降序（3 板 +2.00、≥4 板 +3.63 明显强于 2 板 +0.92），同高度再按跌幅升序
            // 11.0.0：这一支**故意不加 top**。首阴的数据方向是反的（×非最高且≥4 板 +2.19、t4.05，
            // ×最高只有 +1.31），加 top 首键会把证据更强的一类排后面。top 只写进记录、做统计，不改排序。
            Collections.sort(byFam0, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    int ha = a.optInt("h", 0), hb = b.optInt("h", 0);
                    if (ha != hb) return hb - ha;
                    return a.optDouble("ch", 0) < b.optDouble("ch", 0) ? -1 : 1;
                }
            });
            // 断板：11.0.0 起先按空间板（仅 ≥4 板提权）、再按昨日高度降序、同高度按涨幅降序。
            // 排序逻辑在 DragonTac.rankBroken（纯函数，JVM 单测覆盖），这里只做搬运。
            Collections.sort(byFam1, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return DragonTac.rankBroken(
                            a.optInt("top", 0), a.optInt("h", 0), a.optDouble("ch", 0),
                            b.optInt("top", 0), b.optInt("h", 0), b.optDouble("ch", 0));
                }
            });
            // 板数高、成交额大的排前面（这里只能用板数）
            Collections.sort(byFam2, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return a.optInt("h", 0) > b.optInt("h", 0) ? -1 : 1;
                }
            });
            JSONArray out = new JSONArray();
            int total = 0;
            for (int f = 0; f < 3; f++) {
                List<JSONObject> src = f == 0 ? byFam0 : (f == 1 ? byFam1 : byFam2);
                // 10.7.30：有低开候选时先给它留 1 个名额——低开族笔均 +1.50（三族最高），以前排最后常被挤掉
                int reserve = (f < 2 && byFam2.size() > 0) ? 1 : 0;
                int cap = Math.min(DragonTac.CAP[f], DragonTac.TOTAL_CAP - total - reserve);
                if (f == 2) cap = Math.min(cap, 6);       // 族三候选留 6 只，等明日开盘再筛 1 只
                int b1 = 0;                               // 断板族里 1 板已经放了几只
                int put = 0;
                for (int i = 0; i < src.size() && put < cap; i++) {
                    JSONObject o = src.get(i);
                    if (f == 1 && o.optInt("h", 0) <= 1) {          // 10.7.30：1 板最多 CAP_B1 只
                        if (b1 >= DragonTac.CAP_B1) continue;
                        b1++;
                    }
                    out.put(o);
                    put++;
                    if (f < 2) total++;
                }
            }
            // 未归族排在三族之后，按板数降序，最多留 3 只供参考（只是让人看见候选里还有它们）
            Collections.sort(byUnf, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return a.optInt("h", 0) > b.optInt("h", 0) ? -1 : 1;
                }
            });
            for (int i = 0; i < byUnf.size() && i < 3; i++) out.put(byUnf.get(i));
            return out;
        } catch (Throwable e) { return items; }
    }

    // ---------------- 存取 ----------------
    static JSONObject obj(Context c, String k) {
        try { return new JSONObject(Store.prefs(c).getString(k, "{}")); }
        catch (Throwable e) { return new JSONObject(); }
    }

    static JSONArray arr(Context c, String k) {
        try { return new JSONArray(Store.prefs(c).getString(k, "[]")); }
        catch (Throwable e) { return new JSONArray(); }
    }

    static void saveObj(Context c, String k, JSONObject o) {
        try { Store.prefs(c).edit().putString(k, o.toString()).apply(); } catch (Throwable ignore) { }
    }

    static void saveArr(Context c, String k, JSONArray a) {
        try { Store.prefs(c).edit().putString(k, a.toString()).apply(); } catch (Throwable ignore) { }
    }

    static void trimPool(JSONObject pool) {
        try {
            List<String> ks = new ArrayList<String>();
            java.util.Iterator<String> it = pool.keys();
            while (it.hasNext()) ks.add(it.next());
            Collections.sort(ks);
            while (ks.size() > MAXDAY) {
                pool.remove(ks.remove(0));
            }
        } catch (Throwable ignore) { }
    }

    static void trimTrack(JSONArray a) {
        try {
            while (a.length() > MAXTRACK) {
                JSONArray b = new JSONArray();
                for (int i = 1; i < a.length(); i++) b.put(a.get(i));
                a = b;
                break;
            }
        } catch (Throwable ignore) { }
    }

    static JSONArray latestBefore(JSONObject pool, String day) {
        try {
            String best = "";
            java.util.Iterator<String> it = pool.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.compareTo(day) < 0 && k.compareTo(best) > 0) best = k;
            }
            if (best.isEmpty()) return null;
            return pool.optJSONArray(best);
        } catch (Throwable e) { return null; }
    }

    static HashMap<String, Integer> hist(JSONArray a) {
        HashMap<String, Integer> m = new HashMap<String, Integer>();
        if (a == null) return m;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            m.put(o.optString("c"), o.optInt("h", 1));
        }
        return m;
    }

    static HashMap<String, Double> pxMap(JSONArray a) {
        HashMap<String, Double> m = new HashMap<String, Double>();
        if (a == null) return m;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            m.put(o.optString("c"), o.optDouble("p", 0));
        }
        return m;
    }

    static boolean hasCode(JSONArray a, String code) {
        if (a == null) return false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && code.equals(o.optString("c"))) return true;
        }
        return false;
    }

    static String nameOf(JSONArray cur, JSONArray prev, String code) {
        if (cur != null) {
            for (int i = 0; i < cur.length(); i++) {
                JSONObject o = cur.optJSONObject(i);
                if (o != null && code.equals(o.optString("c"))) return o.optString("n");
            }
        }
        if (prev != null) {
            for (int i = 0; i < prev.length(); i++) {
                JSONObject o = prev.optJSONObject(i);
                if (o != null && code.equals(o.optString("c"))) return o.optString("n");
            }
        }
        return code;
    }

    static boolean hasDay(JSONArray a, String day) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && day.equals(o.optString("day"))) return true;
        }
        return false;
    }

    static int gapDays(String a, String b) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd");
            return (int) Math.round((f.parse(b).getTime() - f.parse(a).getTime()) / 86400000.0);
        } catch (Throwable e) { return 99; }
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd").format(new Date()); }

    static int hm() {
        try {
            SimpleDateFormat f = new SimpleDateFormat("HHmm");
            return Integer.parseInt(f.format(new Date()));
        } catch (Throwable e) { return 0; }
    }

    static double round2(double v) { return Math.round(v * 100) / 100.0; }
}
