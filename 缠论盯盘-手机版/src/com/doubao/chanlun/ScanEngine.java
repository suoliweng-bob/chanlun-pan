package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;

/**
 * 全市场缠论选票引擎（8.36.3 起从 ScanActivity 抽出，UI 与逻辑解耦）。
 *
 * 手动扫描（ScanActivity）与后台自动扫描共用同一套核心：
 *   一级（Universe，腾讯批量）：内置 π 候选 → 实时硬过滤 → π 头部 60 只
 *   二级（逐只日线）：硬风险过滤；无买点/负结构保留并限制最高为观察
 *   三级：前 20 只同批 30 分+板块精算；四级：五维判定、排序与同板块限额
 *
 * 自动：交易日 15:05 后后台跑一次，当天只跑一次（手动先跑则后台不重复），
 *   结果只存 lastScan，不自动加入观察区（入区仍由用户手动）。
 */
public class ScanEngine {

    interface Progress { void on(String s); }
    interface ResultCb { void done(Result r); }

    static class Result {
        final List<Data.Row> rows = new ArrayList<Data.Row>();
        final List<Double> amts = new ArrayList<Double>();
        final List<Integer> scores = new ArrayList<Integer>();
        final List<Integer> order = new ArrayList<Integer>();
        int nCand, nPass, nKill, nNoBuy, nWeak, nPrecise, nRiskFail;
        double piMed = -1;
        boolean ok = false;
        String failMsg = null;
        // 9.10.29：判定层三级计数（页面标题直接用，不再自己数）
        int nOk = 0, nRel = 0, nObs = 0;
    }

    static final String K_DONE = "scan_auto_done";   // 当天已扫（手动/自动）标记，存日期
    static final int CAND_MAX = 40;
    static final int FINAL_MAX = 20;                 // 日线初排后，进入统一30分钟+板块精算的数量
    static final int AUTO_HM = 1505;                 // 收盘后自动扫描时点

    static volatile boolean running = false;
    static volatile String stage = "";

    static boolean isRunning() { return running; }
    static String stage() { return stage; }

    static int hm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
    }

    static boolean tradeDay() {
        int wd = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK);
        return wd != 1 && wd != 7;
    }

    static boolean doneToday(Context c) {
        return Fmt.now().substring(0, 10).equals(Store.prefs(c).getString(K_DONE, ""));
    }

    static void markDone(Context c) {
        Store.prefs(c).edit().putString(K_DONE, Fmt.now().substring(0, 10)).apply();
    }

    /** 后台每个 tick 调一次：交易日 15:05 后、当天没扫过才自动跑（auto=true 才写扫描台账） */
    static void maybeRun(Context c) {
        if (running || !tradeDay() || hm() < AUTO_HM || doneToday(c)) return;
        runOnce(c, null, null, true);
    }

    /** 手动/自动统一入口：跑一次完整扫描，成功后标记当天已扫并落 lastScan；cb 可空。
     *  返回是否真正启动，避免页面在另一轮扫描进行中一直停在「扫描中」。 */
    static boolean runOnce(final Context c, final Progress p, final ResultCb cb) {
        return runOnce(c, p, cb, false);
    }

    /**
     * 10.3.0：auto 只用于在台账里标「自动 / 手动」。
     * 当天不管哪一轮先跑成，都记一条台账（后来再扫成功覆盖同一天）；
     * 扫描成功后把「可做 + 相对最优」自动存进观察区（ScanFeed），不再逐只手动保存。
     */
    static boolean runOnce(final Context c, final Progress p, final ResultCb cb, final boolean auto) {
        if (running) return false;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                Result r = null;
                try {
                    r = build(c, p);
                    if (r != null && r.failMsg == null) {
                        markDone(c);
                        String meta = "统一选票 · " + (Data.BID == 1 ? "严格笔" : "6%笔")
                                + " · " + Data.winName();
                        Store.setLastScan(c, Data.rowsToJson(r.rows), Fmt.now(), meta);
                        try { ScanLog.record(c, r, auto); } catch (Throwable ignore) { }
                        try { ScanFeed.save(c, r); } catch (Throwable ignore) { }
                    } else {
                        try { ScanLog.recordFail(c, r == null ? "扫描未返回结果" : r.failMsg, auto); }
                        catch (Throwable ignore) { }
                    }
                } catch (Throwable ignore) { }
                finally {
                    running = false;
                    stage = "";
                    if (cb != null) cb.done(r);
                }
            }
        }).start();
        return true;
    }

    /** 同步执行（线程内），返回完整结果；不直接碰任何 Activity */
    static Result build(Context c, Progress p) {
        Result out = new Result();
        try {
            try { Data.loadMarket(c); } catch (Exception ignore) { }
            List<String[]> cand = null;
            String srcName = "";
            try {
                cand = Universe.pool(c);
                srcName = "内置 " + Universe.lastBase + " → 实时过滤 " + Universe.lastLive
                        + " → π 头部 " + Universe.lastDeep + " 只";
            } catch (Exception e0) { cand = null; }
            if (cand == null || cand.isEmpty()) {
                try { cand = fetchSina(c); srcName = "新浪涨幅榜(备用)"; } catch (Exception e1) { cand = null; }
            }
            if (cand == null || cand.isEmpty()) {
                try { cand = fetchEast(c); srcName = "东财涨幅榜(备用)"; } catch (Exception e2) { cand = new ArrayList<String[]>(); }
            }
            if (cand.isEmpty()) {
                out.failMsg = "腾讯实时行情与备用源都没取到数据（多为网络或限流），本轮未出结果。";
                return out;
            }
            prog(p, "第一步完成（" + srcName + "）：" + cand.size() + " 只候选，第二步逐只算日线结构…");
            out.nCand = cand.size();

            int n = cand.size(), pass = 0, killZD = 0, killHot = 0, killTop = 0, noBuy = 0, weakStruct = 0;
            for (int i = 0; i < n; i++) {
                String[] c0 = cand.get(i);
                stage = "第二步 " + (i + 1) + "/" + n;
                prog(p, "第二步 " + (i + 1) + "/" + n + "：" + c0[1]);
                try {
                    Data.Row r = new Data.Row();
                    r.scanStage = 0;
                    r.scanIssue = "未进入最终精算";
                    r.scanListed = false;
                    r.code = c0[0];
                    r.name = c0[1];
                    r.price = Double.valueOf(c0[2]);
                    r.chgp = Double.valueOf(c0[3]);
                    r.turn = Double.valueOf(c0[4]);
                    r.ind = c0[5] == null ? "" : c0[5];
                    double amt = Double.valueOf(c0[7]);
                    Data.kline(r);
                    if (r.err != null) continue;
                    // 8.40.15：次新硬剔（日线不足 60 根，笔/中枢不可靠）
                    if (r.warn != null && r.warn.contains("次新")) continue;

                    if (r.zd > 0 && r.price < r.zd) { killZD++; continue; }
                    if (r.warn != null && r.warn.contains("过热")) { killHot++; continue; }
                    String sell = r.sell == null ? "无" : r.sell;
                    // 9.4.1：卖点名改后同权保留——中枢下方/动能转弱与三卖一样属顶部风险，不能因为改名就放进来
                    if (sell.contains("三卖") || sell.contains("中枢下方") || sell.contains("动能转弱")
                            || sell.contains("跌破中枢下沿")) { killTop++; continue; }

                    // 候选池只做风险过滤（破 ZD / 过热 / 顶部背驰）。
                    // 无买点、负结构保留作研究样本并单独计数，但 Grade 会限制其最高只能观察；
                    // 最终精算容量与同板块限额也都有独立原因，不再把不同淘汰口径混为一项。
                    String buy = r.buy == null ? "无" : r.buy;
                    if (!buy.contains("买") && !buy.contains("背驰")) noBuy++;

                    Data.target(r);
                    Data.t1grade(r);
                    Data.grade(r);
                    int s0 = structScore(c, r, amt);
                    if (s0 < 0) weakStruct++;
                    out.rows.add(r);
                    out.amts.add(Double.valueOf(amt));
                    r.amt = amt;
                    out.scores.add(Integer.valueOf(s0));
                    pass++;
                } catch (Exception ignore) { }
                try { Thread.sleep(300); } catch (Exception ignore) { }
            }
            out.nPass = pass;
            out.nNoBuy = noBuy;
            out.nWeak = weakStruct;
            out.nKill = killZD + killHot + killTop;   // 风险剔除与无买点/负结构观察分开计数
            out.nRiskFail = out.nKill;
            prog(p, "第二步完成：通过风险过滤 " + pass + " 只（破ZD " + killZD + " / 过热 " + killHot
                    + " / 顶部 " + killTop + "；另有无买点 " + noBuy + " / 负结构 " + weakStruct + "），第三步统一精算…");

            List<Double> ps = new ArrayList<Double>();
            for (int k = 0; k < out.rows.size(); k++) {
                double pv = Data.piOf(out.rows.get(k));
                if (pv > 0) ps.add(Double.valueOf(pv));
            }
            if (!ps.isEmpty()) {
                Collections.sort(ps);
                out.piMed = ps.get(ps.size() / 2).doubleValue();
            }

            // 10.0.1：先按日线结构初排，再对同一批最终候选补齐30分钟与板块。
            // 没进精算或30分钟数据不完整的票保留观察，但不与完整精算票争可做。
            List<Integer> finalIdx = new ArrayList<Integer>();
            for (int i = 0; i < out.rows.size(); i++) finalIdx.add(Integer.valueOf(i));
            Collections.sort(finalIdx, new Comparator<Integer>() {
                @Override public int compare(Integer a, Integer b) {
                    return out.scores.get(b.intValue()) - out.scores.get(a.intValue());
                }
            });
            int kn = Math.min(out.rows.size(), FINAL_MAX);
            for (int q = 0; q < kn; q++) {
                final int i = finalIdx.get(q).intValue();
                Data.Row r = out.rows.get(i);
                r.scanIssue = "30分钟数据不完整";
                stage = "第三步 " + (q + 1) + "/" + kn;
                prog(p, "第三步 " + (q + 1) + "/" + kn + " 算30分：" + r.name);
                try {
                    Data.kl30(r);
                    int add = 0;
                    if (r.buy30 != null && (r.buy30.contains("三买") || r.buy30.contains("回踩上"))) add += 8;
                    if (r.buy30 != null && r.buy30.contains("破位")) add -= 12;
                    if (r.buy60 != null && r.buy60.contains("破位")) add -= 6;
                    out.scores.set(i, Integer.valueOf(out.scores.get(i).intValue() + add));
                    if (r.m30 != null && !r.m30.contains("取数失败") && !r.m30.contains("数据不足")
                            && !r.m30.contains("笔太少")) {
                        r.scanStage = 1;
                        r.scanIssue = "";
                    }
                } catch (Exception ignore) { }
                try { Thread.sleep(240); } catch (Exception ignore) { }
            }
            for (Data.Row r : out.rows) if (r.scanStage == 1) out.nPrecise++;

            // 同一批 finalIdx 补板块，杜绝「前45有30分、前30有板块」的信息错位。
            for (int q2 = 0; q2 < kn; q2++) {
                final int i = finalIdx.get(q2).intValue();
                Data.Row r = out.rows.get(i);
                stage = "第四步 " + (q2 + 1) + "/" + kn;
                prog(p, "第四步 " + (q2 + 1) + "/" + kn + " 取板块：" + r.name);
                try {
                    String[] bd = Data.boardOf(r.code);
                    if (bd != null && !bd[0].isEmpty()) { r.ind = bd[0]; r.bchg = Fmt.num(bd[1]); }
                    out.scores.set(i, Integer.valueOf(out.scores.get(i).intValue() + VolPick.boardAdj(c, r)));
                } catch (Exception ignore) { }
                try { Thread.sleep(170); } catch (Exception ignore) { }
            }

            // 最终结构分写进 Row，供 lastScan 恢复和 Grade 的负结构限级使用。
            for (int i = 0; i < out.rows.size(); i++) {
                out.rows.get(i).score = out.scores.get(i).intValue();
            }

            // 五维判定在最终排序前；缺买点、负结构、未精算与期望缺失均有明确上限。
            Grade.apply(out.rows);

            List<Integer> idxs = new ArrayList<Integer>();
            for (int i = 0; i < out.rows.size(); i++) idxs.add(Integer.valueOf(i));
            Collections.sort(idxs, new Comparator<Integer>() {
                @Override public int compare(Integer a, Integer b) {
                    int ia = a.intValue(), ib = b.intValue();
                    int c = Grade.cmp(out.rows.get(ia), out.rows.get(ib));
                    if (c != 0) return c;
                    int sa = out.scores.get(ia), sb = out.scores.get(ib);
                    if (sa != sb) return sb - sa;
                    return out.amts.get(ib) > out.amts.get(ia) ? 1 : -1;
                }
            });
            // 同板块最多 3 只；把限额结果持久化，重进页面与首次扫描完全一致。
            HashMap<String, Integer> bcnt = new HashMap<String, Integer>();
            for (int k = 0; k < idxs.size(); k++) {
                int i = idxs.get(k).intValue();
                Data.Row r = out.rows.get(i);
                String ind = r.ind == null ? "" : r.ind;
                if (!ind.isEmpty()) {
                    Integer u0 = bcnt.get(ind);
                    int u = u0 == null ? 0 : u0.intValue();
                    if (u >= 3) {
                        r.scanListed = false;
                        r.scanExclude = "同板块最多 3 只";
                        continue;
                    }
                    bcnt.put(ind, Integer.valueOf(u + 1));
                }
                r.scanListed = true;
                out.order.add(idxs.get(k));
            }
            for (int k = 0; k < out.order.size(); k++) {
                int gr = out.rows.get(out.order.get(k).intValue()).grade;
                if (gr == 0) out.nOk++;
                else if (gr == 1) out.nRel++;
                else if (gr == 2) out.nObs++;
            }
            prog(p, "判定完成：可做 " + out.nOk + " 只 · 相对最优 " + out.nRel + " 只 · 观察 " + out.nObs + " 只");
            RankFeatureLog.write(c, out.rows, idxs, out.order, srcName); // 只记录，不影响判定
            out.ok = true;
        } catch (Exception e) {
            out.failMsg = "扫描失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "（" + e.getMessage() + "）");
        }
        return out;
    }

    static void prog(Progress p, String s) { if (p != null) p.on(s); }

    /** 结构质量分：买点类型 + 中枢 + 强势段 + 距支撑/压力 + 成交额换手 + 笔方向 */
    static int structScore(Context c, Data.Row r, double amt) {
        String b = r.buy == null ? "无" : r.buy;
        int s = 40;
        if (b.contains("三买")) s += 28;
        else if (b.contains("二买")) s += 22;
        else if (b.contains("一买")) s += 16;
        else if (b.contains("背驰")) s += 8;
        else return -1;

        if (r.zg > 0 && r.zd > 0) s += 8;
        if (r.zg > 0 && r.price > r.zg) s += 6;
        if (r.support != null && r.support.length > 0) {
            double d = (r.price / r.support[0] - 1);
            if (d >= 0 && d < 0.02) s += 5;
        }
        if (r.resist != null && r.resist.length > 0) {
            double d = (r.resist[0] / r.price - 1);
            if (d > 0.04) s += 5;
        }
        if (amt > 3e8) s += 5;
        if (r.turn >= 3 && r.turn <= 12) s += 4;
        if (r.turn > 15) s -= 3;
        if (r.dir != null && r.dir.contains("向上")) s += 4;
        s += VolPick.base(c, r);
        return s;
    }

    static List<String[]> fetchSina(Context c) throws Exception {
        List<String[]> cand = new ArrayList<String[]>();
        for (int page = 1; page <= 3; page++) {
            if (cand.size() >= CAND_MAX) break;
            String u = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/Market_Center.getHQNodeData"
                    + "?page=" + page + "&num=100&sort=changepercent&asc=0&node=hs_a&symbol=&_s_r_a=page";
            String t = Data.http(u, "https://finance.sina.com.cn/", "UTF-8");
            JSONArray arr = new JSONArray(t);
            for (int i = 0; i < arr.length() && cand.size() < CAND_MAX; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String code = o.optString("code");
                String name = o.optString("name");
                double price = Fmt.num(o.optString("trade"));
                double chg = o.optDouble("changepercent", 0);
                double turn = o.optDouble("turnoverratio", 0);
                double amt = o.optDouble("amount", 0);
                if (!pass1(c, code, name, price, chg, turn, amt)) continue;
                cand.add(new String[]{code, name, String.valueOf(price), String.valueOf(chg),
                        String.valueOf(turn), "", "成交 " + Fmt.fmt(amt / 1e8, 2) + "亿 · 换手 "
                        + Fmt.fmt(turn, 1) + "%", String.valueOf(amt)});
            }
            try { Thread.sleep(250); } catch (Exception ignore) { }
        }
        return cand;
    }

    static List<String[]> fetchEast(Context c) throws Exception {
        List<String[]> cand = new ArrayList<String[]>();
        String u = "https://push2.eastmoney.com/api/qt/clist/get?pn=1&pz=100&po=1&np=1&fltt=2&invt=2&fid=f3"
                + "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f12,f14,f2,f3,f8,f10,f62,f100";
        String t = Data.http(u, "https://quote.eastmoney.com/", "UTF-8");
        JSONObject j = new JSONObject(t);
        JSONObject d = j.optJSONObject("data");
        if (d == null) return cand;
        JSONArray arr = d.optJSONArray("diff");
        if (arr == null) {
            JSONObject dd = d.optJSONObject("diff");
            if (dd == null) return cand;
            arr = new JSONArray();
            Iterator<String> it = dd.keys();
            while (it.hasNext()) arr.put(dd.optJSONObject(it.next()));
        }
        for (int i = 0; i < arr.length() && cand.size() < CAND_MAX; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String code = o.optString("f12");
            String name = o.optString("f14");
            double price = Fmt.num(o.optString("f2"));
            double chg = Fmt.num(o.optString("f3"));
            double turn = Fmt.num(o.optString("f8"));
            if (!pass1(c, code, name, price, chg, turn, 1e9)) continue;
            cand.add(new String[]{code, name, String.valueOf(price), String.valueOf(chg),
                    String.valueOf(turn), o.optString("f100"), "换手 " + Fmt.fmt(turn, 1) + "%",
                    String.valueOf(1e9)});
        }
        return cand;
    }

    static boolean pass1(Context c, String code, String name, double price, double chg, double turn, double amt) {
        if (code == null || code.length() != 6 || name == null || name.isEmpty()) return false;
        if (code.startsWith("688") || code.startsWith("8") || code.startsWith("4")) return false;
        if (name.contains("ST") || name.contains("退")) return false;
        if (name.startsWith("N") || name.startsWith("C")) return false;
        if (price < 3 || price > 150) return false;
        double[] op = Opt.cur(c);
        if (chg < op[0] || chg > op[1]) return false;
        if (turn < op[2] || turn > op[3]) return false;
        if (amt < op[4] * 1e8) return false;
        return true;
    }
}
