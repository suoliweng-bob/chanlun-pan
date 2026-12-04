package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * 「缺口未补」执行模块（7.36.0）。
 *
 * 双通道：
 *   双创（300/301/688/689）→ 15:05 出终选，15:05-15:30 盘后定价按收盘价成交
 *   主板               → 14:45 出名单，14:50 前后盘中成交
 *
 * 判定：今日最低 > 昨收（向上跳空未回补）、收红、涨幅 1%~9%、尾盘未封板。
 * 只在 GapTac.OPEN 允许的「板块×档位」格子里开仓，其余一律不出票并说明原因。
 */
public class GapLocal {

    static final String K_CAND = "gap_cand";     // 当日候选
    static final String K_TRACK = "gap_track";   // 台账（含结算）
    static final String K_MOCK = "gap_mock";      // 8.9.41：模拟数据（只给页面预览用，不参与任何判定）
    static final String K_MOCK_ON = "gap_mock_on";
    static final String K_MOCK_STEP = "gap_mock_step";   // 8.9.42：模拟走到第几步，0..5
    /** 8.9.41：只在战法页前台打开，离开即关，避免其他页面误读模拟数据 */
    static volatile boolean MOCK = false;
    static final String K_FAIL = "gap_fail";     // 8.9.40：本轮取数失败。失败不能 mark 成「跑完」，否则页面显示 ✓ 实际没跑
    static final String K_DAYS = "gap_days";     // 8.9.39：每日摘要（空仓日也要留痕，否则回看分不清「没票」和「没跑」）
    static final int MAXTRACK = 300;

    public static volatile String stage = "";

    /** build / review 的线程里调，不要在 UI 线程直接调 */
    public static void tick(Context c, String slot) {
        try {
            if ("pm".equals(slot)) settle(c);
            if ("op".equals(slot)) return;
            scan(c, slot);
            if ("rv".equals(slot) || "pm".equals(slot)) record(c, slot);
        } catch (Throwable ignore) { } finally { stage = ""; }
    }

    // ---------------- 扫描 ----------------
    static void scan(Context c, String slot) throws Exception {
        // 8.46.0：停用线从「今天整日不出票」改成「今天配额减半」。
        // 满 20 笔滚动为负确实说明这套口径近期不灵，但「不灵」不等于「今天一只都不给」：
        // 名单照扫照出、条数砍半、每票标 -2 分，让它自己排到后面，而不是在扫描第一步就锁死。
        // 原来这里直接 return 一张空名单，页面上分不清「今天没票」还是「被这套口径自己关了」。
        boolean tacWeak = stopped(c);
        if (tacWeak) stage = "缺口未补：近 20 笔累计为负 → 今日配额减半" + "（" + slotName2(slot) + "）";
        String day = today();
        int mk = GapTac.mkt5();
        stage = "缺口未补 全市场快照";
        List<String[]> raw = snap(c);
        List<JSONObject> items = new ArrayList<JSONObject>();
        // 8.9.38：剔除要能被看见。八类原因各计一个数，另留前 8 只样本供页面展开
        // 8.42.2：首因口径——一票只记第一个拦住它的原因，故各类之和 + 通过 = 扫描总数（口径可对账）
        int cSt = 0, cGap = 0, cChg = 0, cRed = 0, cLim = 0, cStar = 0, cGrid = 0, cCap = 0, cNoPx = 0;
        JSONArray rejs = new JSONArray();
        for (int i = 0; i < raw.size(); i++) {
            String[] s = raw.get(i);           // code,name,price,chg,open,high,low,prev
            String code = s[0], name = s[1];
            double px = Fmt.num(s[2]), chg = Fmt.num(s[3]);
            double op = Fmt.num(s[4]), hi = Fmt.num(s[5]), lo = Fmt.num(s[6]), pv = Fmt.num(s[7]);
            // 8.42.2：原来这行静默 continue，导致「扫描数 − 各类之和」对不上，现在单独计数
            if (px <= 0 || pv <= 0 || lo <= 0 || op <= 0) { cNoPx++; continue; }
            double gap = (lo / pv - 1) * 100;
            String why = null;
            if (name.contains("退") || name.contains("ST")) { cSt++; why = "ST/退市"; }
            else if (gap < GapTac.GAP_MIN) { cGap++; why = "缺口不足 " + p1(gap) + "%"; }
            else if (chg < GapTac.CHG_LO) { cChg++; why = "涨幅 " + p2(chg) + "% 低于 1%"; }
            else if (chg > GapTac.CHG_HI) { cChg++; why = "涨幅 " + p2(chg) + "% 超过 9%"; }
            else if (px <= op) { cRed++; why = "收绿（现价≤今开）"; }
            else if (px >= limitPx(code, name, pv) - 0.005) { cLim++; why = "封板买不到"; }
            else if (GapTac.chOf(code) < 0) { cStar++; why = "688/689 不参与"; }
            if (why != null) {
                if (rejs.length() < 8) {
                    JSONObject ro = new JSONObject();
                    ro.put("name", name);
                    ro.put("code", code);
                    ro.put("why", why);
                    rejs.put(ro);
                }
                continue;
            }
            int ch = GapTac.chOf(code);
            JSONObject o = new JSONObject();
            o.put("code", code);
            o.put("name", name);
            o.put("px", round2(px));
            o.put("chg", round2(chg));
            o.put("gap", round2(gap));
            o.put("chan", ch);
            o.put("mk", mk);
            o.put("stop", round2(pv));      // 8.9.44：失效位＝昨收，跌回昨收就是缺口补上，战法前提没了
            items.add(o);
        }
        Collections.sort(items, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return a.optDouble("gap", 0) > b.optDouble("gap", 0) ? -1 : 1;
            }
        });
        // 8.43.1：格子开关从「整格不出」改成权重——关着的格子照样留在候选里，只是排到后面，
        // 由通道配额和合计封顶自然裁掉。原来这里 continue 等于在候选阶段先否决一次，
        // 后面还有别的判据再否一次，出票数变化时分不清是哪道闸砍的。
        for (int i = 0; i < items.size(); i++) {
            JSONObject o = items.get(i);
            int w = GapTac.open(o.optInt("chan"), mk) ? 1 : 0;
            if (w == 0) cGrid++;          // 计数保留，含义从「剔除」改成「未入选」
            o.put("gw", w);
            o.put("pen", tacWeak ? -2 : 0);   // 战法自检：近 20 笔为负 → 每票扣 2 分（展示用）
        }
        Collections.sort(items, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                int wa = a.optInt("gw", 0), wb = b.optInt("gw", 0);
                if (wa != wb) return wb - wa;                                 // 开着的格子先占位
                return a.optDouble("gap", 0) > b.optDouble("gap", 0) ? -1 : 1;
            }
        });
        // 每条通道各自限只数，合计封顶；8.46.0 起停用线只压这两个数（3/4 → 2/2）
        int perCh = tacWeak ? Math.max(1, GapTac.PER_CH - 1) : GapTac.PER_CH;
        int tot = tacWeak ? Math.max(1, GapTac.TOTAL / 2) : GapTac.TOTAL;
        int[] used = new int[]{0, 0};
        int total = 0;
        JSONArray out = new JSONArray();
        for (int i = 0; i < items.size(); i++) {
            JSONObject o = items.get(i);
            int ch = o.optInt("chan");
            if (used[ch] >= perCh || total >= tot) { cCap++; continue; }
            used[ch]++;
            total++;
            o.put("ok", 1);
            out.put(o);
        }
        JSONObject rj = new JSONObject();
        rj.put("st", cSt);
        rj.put("gap", cGap);
        rj.put("chg", cChg);
        rj.put("red", cRed);
        rj.put("lim", cLim);
        rj.put("star", cStar);
        rj.put("grid", cGrid);
        rj.put("cap", cCap);
        rj.put("nopx", cNoPx);
        JSONObject j = new JSONObject();
        j.put("day", day);
        j.put("slot", slot);
        j.put("mk", mk);
        j.put("ts", Fmt.now());
        j.put("items", out);
        j.put("scanned", raw.size());
        j.put("tacweak", tacWeak ? 1 : 0);   // 停用线命中：出票照旧，条数已砍半
        j.put("perch", perCh);
        j.put("tot", tot);
        j.put("rej", rj);
        j.put("rejs", rejs);
        j.put("slots", slotRow(c, day, slot, raw.size(), out.length(), 0));
        Store.prefs(c).edit().putString(K_CAND, j.toString()).apply();
        markDay(c, raw.size(), out.length(), 0);
    }

    /** 槽位中文名（scan 里写 stage 用，页面有自己的 slotName，这里只给日志口径） */
    static String slotName2(String slot) {
        if ("op".equals(slot)) return "开盘";
        if ("am".equals(slot)) return "上午";
        if ("pm".equals(slot)) return "下午";
        if ("rv".equals(slot)) return "收盘";
        return slot;
    }

    /** 8.9.44：当日各槽位跑过哪些、各扫出几只。以前只留最后一槽，时间轴中间两格永远是空的 ✗ */
    static JSONArray slotRow(Context c, String day, String slot, int scanned, int n, int stopped) {
        JSONArray out = new JSONArray();
        try {
            JSONObject prev = new JSONObject(Store.prefs(c).getString(K_CAND, "{}"));
            if (day.equals(prev.optString("day", ""))) {
                JSONArray ps = prev.optJSONArray("slots");
                if (ps != null) {
                    for (int i = 0; i < ps.length(); i++) {
                        JSONObject p = ps.optJSONObject(i);
                        if (p == null) continue;
                        if (slot.equals(p.optString("s", ""))) continue;
                        out.put(p);
                    }
                }
            }
            JSONObject cur = new JSONObject();
            cur.put("s", slot);
            cur.put("scanned", scanned);
            cur.put("n", n);
            cur.put("stop", stopped);
            out.put(cur);
        } catch (Throwable ignore) { }
        return out;
    }

    /** 8.9.40：本轮没取到数。独立存，不动 K_CAND——上午成功、下午失败时不能把上午的候选冲掉 */
    static void failDay(Context c, String why) {
        try {
            JSONObject o = new JSONObject();
            o.put("day", today());
            o.put("ts", Fmt.now());
            o.put("why", why);
            Store.prefs(c).edit().putString(K_FAIL, o.toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 8.9.39：每天一条摘要，同日覆盖；只留最近 120 个交易日 */
    static void markDay(Context c, int scanned, int n, int stopped) {
        try {
            String day = today();
            JSONArray a = arr(c, K_DAYS);
            JSONArray b = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !day.equals(o.optString("day"))) b.put(o);
            }
            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("scanned", scanned);
            o.put("n", n);
            o.put("stopped", stopped);
            o.put("ts", Fmt.now());
            b.put(o);
            JSONArray out = new JSONArray();
            int from = Math.max(0, b.length() - 120);
            for (int i = from; i < b.length(); i++) out.put(b.get(i));
            Store.prefs(c).edit().putString(K_DAYS, out.toString()).apply();
        } catch (Throwable ignore) { }
    }

    static String p1(double v) { return String.format(java.util.Locale.US, "%.1f", v); }

    static String p2(double v) { return String.format(java.util.Locale.US, "%.2f", v); }

    // ---------------- 记账 ----------------
    static void record(Context c, String slot) throws Exception {
        String day = today();
        JSONObject j = obj(c, K_CAND);
        if (!day.equals(j.optString("day"))) return;
        int mk = j.optInt("mk", 2);
        JSONArray items = j.optJSONArray("items");
        if (items == null) return;
        JSONArray tr = arr(c, K_TRACK);
        int chWant = "rv".equals(slot) ? GapTac.CH_MAIN : GapTac.CH_CY;
        // 11:32 预览和 14:45/15:05 的差距：只记该槽位对应通道
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            if (o.optInt("chan") != chWant) continue;
            String code = o.optString("code");
            if (hasCode(tr, day, code)) continue;
            double[] q = PickTrack.quote(code);
            double px = (q != null && q[2] > 0) ? q[2] : o.optDouble("px", 0);
            if (px <= 0) continue;
            JSONObject r = new JSONObject();
            r.put("day", day);
            r.put("chan", chWant);
            r.put("code", code);
            r.put("name", o.optString("name"));
            r.put("gap", o.optDouble("gap", 0));
            r.put("chg", o.optDouble("chg", 0));
            r.put("mk", mk);
            r.put("px", round2(px));
            r.put("ok", 1);
            tr.put(r);
        }
        tr = trim(tr);
        Store.prefs(c).edit().putString(K_TRACK, tr.toString()).apply();
    }

    /** 8.9.45：把某笔标成「看到了但没买」。规则账与执行账分开，停用线只认执行账 */
    static void markSkip(Context c, String day, String code, boolean skip) {
        try {
            JSONArray tr = new JSONArray(Store.prefs(c).getString(K_TRACK, "[]"));
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null) continue;
                if (!day.equals(o.optString("day", ""))) continue;
                if (!code.equals(o.optString("code", ""))) continue;
                if (skip) o.put("skip", 1);
                else o.remove("skip");
                break;
            }
            Store.prefs(c).edit().putString(K_TRACK, tr.toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 某笔是否被标成没买 */
    static boolean skipped(JSONObject o) { return o != null && o.optInt("skip", 0) == 1; }

    // ---------------- 停用线（页面声明变代码） ----------------
    /** 最近 20 笔已结算：返回 {笔数, 累计收益, 其中赢的笔数}；台账末尾最新，从后往前取 */
    static double[] roll20(Context c) {
        double n = 0, sum = 0, win = 0;
        try {
            JSONArray tr = arr(c, K_TRACK);
            java.util.List<Double> rs = new java.util.ArrayList<Double>();
            for (int i = tr.length() - 1; i >= 0 && rs.size() < 20; i--) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || !o.has("ret")) continue;
                if (o.optInt("skip", 0) == 1) continue;    // 8.9.45：标了「没买」的笔不进停用线判定
                rs.add(o.optDouble("ret", 0));
            }
            n = rs.size();
            for (int i = 0; i < rs.size(); i++) {
                sum += rs.get(i);
                if (rs.get(i) > 0) win++;
            }
        } catch (Throwable ignore) { }
        return new double[]{n, sum, win};
    }

    /** 连续 20 笔滚动为负 → 自动停用；不满 20 笔不判，避免样本不足误停 */
    static boolean stopped(Context c) {
        double[] r = roll20(c);
        return r[0] >= 20 && r[1] < 0;
    }

    // ---------------- 结算（次日 15:05） ----------------
    static void settle(Context c) {
        try {
            String day = today();
            JSONArray tr = arr(c, K_TRACK);
            boolean ch = false;
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || o.has("ret")) continue;
                if (day.equals(o.optString("day"))) continue;        // 当天不结算
                double px = o.optDouble("px", 0);
                if (px <= 0) continue;
                double[] q = PickTrack.quote(o.optString("code"));
                if (q == null || q[2] <= 0) continue;
                double ret = (q[2] / px - 1) * 100 - GapTac.COST;
                o.put("exit", round2(q[2]));
                o.put("ret", round2(ret));
                o.put("exit_day", day);
                ch = true;
            }
            if (ch) Store.prefs(c).edit().putString(K_TRACK, tr.toString()).apply();
        } catch (Throwable ignore) { }
    }

    // ---------------- 页面 ----------------
    public static String txt(Context c) {
        StringBuilder b = new StringBuilder();
        try {
            int mk = GapTac.mkt5();
            b.append("【缺口未补 · 双通道】").append(GapTac.VER).append("\n");
            b.append("今天状态：").append(GapTac.MKT_LB[mk]).append("（沪深300 20 日 "
                    ).append(Fmt.fmt(Data.MKTC != null ? Data.MKTC[2] / 100.0 : 0, 2)).append("%）\n");
            b.append("买法：双创收盘后在券商挂「盘后固定价格交易」，按收盘价成交；主板 14:50 前后照价买入。\n");
            b.append("范围：688/689 暂不参与（开关关闭，以后再加）；ST、退市、封板票一律不取。\n");
            b.append("卖法：次日卖出、扣 0.15%；回测 T+1 ").append(Fmt.fmt(GapTac.ALL[0], 3))
                    .append("%/").append(Fmt.fmt(GapTac.ALL[1], 3)).append("%，T+2 ")
                    .append(Fmt.fmt(GapTac.T2[0], 3)).append("%/").append(Fmt.fmt(GapTac.T2[1], 3)).append("%\n");

            for (int ch = 0; ch < 2; ch++) {
                b.append("\n").append(GapTac.CH_NAME[ch]).append("：");
                if (GapTac.open(ch, mk)) b.append("开仓（日级 ").append(Fmt.fmt(GapTac.DMEAN[ch][mk], 2))
                        .append("%/日，t ").append(Fmt.fmt(GapTac.TV[ch][mk], 1))
                        .append(" 不显著，按小仓验证）\n");
                else b.append("不开仓\n  ").append(GapTac.whyClosed(ch, mk)).append("\n");
            }
            b.append("\n").append(StateTac.onlySig()).append("\n");

            JSONObject j = obj(c, K_CAND);
            if (today().equals(j.optString("day"))) {
                JSONArray items = j.optJSONArray("items");
                int n = items == null ? 0 : items.length();
                b.append("\n今日候选 ").append(n).append(" 只（").append(timeOf(j.optString("ts")))
                        .append(" 扫 ").append(j.optInt("scanned", 0)).append(" 只）\n");
                if (n == 0) {
                    boolean any = GapTac.open(0, mk) || GapTac.open(1, mk);
                    b.append("  ").append(any
                            ? "没有票同时满足：向上跳空未回补、收红、涨幅 1%~9%、未封板。空仓也是一种结论。"
                            : "两个通道今天都不开，空仓。").append("\n");
                }
                for (int i = 0; i < n; i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    int ch = o.optInt("chan");
                    b.append("  ").append(o.optString("name")).append(" ").append(o.optString("code"))
                            .append("  ").append(Fmt.fmt(o.optDouble("px", 0), 2))
                            .append("（涨 ").append(Fmt.fmt(o.optDouble("chg", 0), 2))
                            .append("%，缺口 ").append(Fmt.fmt(o.optDouble("gap", 0), 2))
                            .append("%）→ ").append(ch == 0 ? "今日 15:05 盘后挂单" : "今日 14:50 前盘中买")
                            .append("\n");
                }
            } else {
                b.append("\n今日候选：还没扫（11:32 起自动跑）\n");
            }

            JSONArray tr = arr(c, K_TRACK);
            int done = 0, win = 0;
            double sum = 0;
            int[] per = new int[2];
            double[] ps = new double[2];
            for (int i = 0; i < tr.length(); i++) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || !o.has("ret")) continue;
                double r = o.optDouble("ret", 0);
                done++; sum += r;
                int ch = o.optInt("chan");
                per[ch]++; ps[ch] += r;
                if (r > 0) win++;
            }
            b.append("\n已结算 ").append(done).append(" 笔");
            if (done > 0) b.append("，笔均 ").append(Fmt.fmt(sum / done, 3)).append("%，胜率 ")
                    .append(Fmt.fmt(win * 100.0 / done, 1)).append("%");
            b.append("\n");
            for (int ch = 0; ch < 2; ch++) {
                if (per[ch] == 0) continue;
                b.append("  ").append(GapTac.CH_NAME[ch]).append("：").append(per[ch]).append(" 笔，笔均 ")
                        .append(Fmt.fmt(ps[ch] / per[ch], 3)).append("%（回测 ")
                        .append(Fmt.fmt(GapTac.ALL[ch], 3)).append("%）\n");
            }
            double[] r20 = roll20(c);
            if (r20[0] >= 20) {
                b.append("停用线：最近 ").append((int) r20[0]).append(" 笔已结算累计 ")
                        .append(Fmt.fmt(r20[1], 2)).append("%，赢 ").append((int) r20[2]).append(" 笔 → ")
                        .append(r20[1] < 0 ? "已停用，今天不出票（等状态或滚动转正再恢复）" : "未触发，正常出票")
                        .append("\n");
            } else {
                b.append("停用线：满 20 笔才判（已结算 ").append((int) r20[0])
                        .append(" 笔），暂不触发。\n");
            }
            if (stopped(c)) {
                b.append("今日已按停用线停：不扫描、不出票；清单为空不是没票，是主动停。\n");
            }
            b.append("注：只有这一条战法过了门槛，其余 14 类已停用（见战法库方案），不在此列。");
        } catch (Throwable e) {
            b.append("缺口未补读取失败：").append(e.getMessage());
        }
        return b.toString();
    }

    // ---------------- 数据 ----------------
    static List<String[]> snap(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            // 8.36.x：全市场清单走内置 universe.json，实时价走腾讯批量（东财 clist 手机端解析不到）
            String txt = WrSync.assetTxt(c, "universe.json");
            if (txt == null) return out;
            JSONArray all = new JSONObject(txt).optJSONArray("u");
            if (all == null) return out;
            List<String> codes = new ArrayList<String>();
            for (int i = 0; i < all.length(); i++) {
                JSONArray row = all.optJSONArray(i);
                if (row != null && row.length() >= 1) codes.add(row.optString(0));
            }
            for (int s = 0; s < codes.size(); s += 60) {
                StringBuilder url = new StringBuilder("https://qt.gtimg.cn/q=");
                int e = Math.min(s + 60, codes.size());
                for (int i = s; i < e; i++) {
                    if (i > s) url.append(",");
                    String cd = codes.get(i);
                    url.append(Data.mkt(cd)).append(cd);
                }
                String t = Data.http(url.toString(), null, "GBK");
                for (String line : t.split(";")) {
                    line = line.trim();
                    if (!line.startsWith("v_")) continue;
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String mkcode = line.substring(2, eq);
                    String code = mkcode.length() > 2 ? mkcode.substring(2) : mkcode;
                    String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                    if (f.length <= 34) continue;
                    // code,name,price,chg,open,high,low,prev（与旧 clist 八字段同构）
                    out.add(new String[]{code, f[1], f[3], f[32], f[5], f[33], f[34], f[4]});
                }
                try { Thread.sleep(60); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }
        return out;
    }

    static double limitPx(String code, String name, double pv) {
        boolean st = name != null && name.contains("ST");
        double lim = 0.10;
        if (code.startsWith("30") || code.startsWith("688") || code.startsWith("689")) lim = 0.20;
        else if (code.startsWith("8") || code.startsWith("4")) lim = 0.30;
        if (st) lim = 0.05;
        return Math.round(pv * (1 + lim) * 100) / 100.0;
    }

    static JSONObject obj(Context c, String k) {
        if (MOCK) {
            try {
                JSONObject m = new JSONObject(Store.prefs(c).getString(K_MOCK, "{}"));
                JSONObject v = m.optJSONObject(k);
                if (v != null) return v;
            } catch (Throwable ignore) { }
        }
        try { return new JSONObject(Store.prefs(c).getString(k, "{}")); }
        catch (Throwable e) { return new JSONObject(); }
    }

    static JSONArray arr(Context c, String k) {
        if (MOCK) {
            try {
                JSONObject m = new JSONObject(Store.prefs(c).getString(K_MOCK, "{}"));
                JSONArray v = m.optJSONArray(k);
                if (v != null) return v;
            } catch (Throwable ignore) { }
        }
        try { return new JSONArray(Store.prefs(c).getString(k, "[]")); }
        catch (Throwable e) { return new JSONArray(); }
    }

    static boolean mockOn(Context c) {
        try { return Store.prefs(c).getBoolean(K_MOCK_ON, false); } catch (Throwable e) { return false; }
    }

    static void setMock(Context c, String json, int step) {
        Store.prefs(c).edit().putString(K_MOCK, json).putBoolean(K_MOCK_ON, true)
                .putInt(K_MOCK_STEP, step).apply();
        MOCK = true;
    }

    static int mockStep(Context c) {
        try { return Store.prefs(c).getInt(K_MOCK_STEP, 0); } catch (Throwable e) { return 0; }
    }

    static void clearMock(Context c) {
        Store.prefs(c).edit().remove(K_MOCK).putBoolean(K_MOCK_ON, false).apply();
        MOCK = false;
    }

    static boolean hasCode(JSONArray a, String day, String code) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && day.equals(o.optString("day")) && code.equals(o.optString("code"))) return true;
        }
        return false;
    }

    static JSONArray trim(JSONArray a) {
        try {
            int drop = a.length() - MAXTRACK;
            if (drop <= 0) return a;
            JSONArray b = new JSONArray();
            for (int i = drop; i < a.length(); i++) b.put(a.get(i));
            return b;
        } catch (Throwable e) { return a; }
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd").format(new Date()); }

    static String timeOf(String ts) { return ts != null && ts.length() >= 16 ? ts.substring(11, 16) : "--:--"; }

    static double round2(double v) { return Math.round(v * 100) / 100.0; }
}
