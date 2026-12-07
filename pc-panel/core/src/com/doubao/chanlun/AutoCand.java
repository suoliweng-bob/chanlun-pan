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
 * 收盘后自动候选：每天收盘后（15:05 之后）静默跑一次全市场涨幅榜，
 * 过四道过滤（破ZD剔除 / 顶部剔除 / 加分<2 剔除 / 同板块最多2只），
 * 取前 10 只写进观察区，避免每天手动扫。
 */
public class AutoCand {
    // 取样源：全市场快照 + 本地预筛（不再用“涨幅榜前 40”，那样只会挑到当天最热的票）
    static final double CHG_LO = -3.0, CHG_HI = 6.0;     // 不要求它今天涨，只要没破位
    static final double TURN_LO = 1.0, TURN_HI = 18.0;
    static final double AMT_MIN = 80000000d;             // 成交额 ≥ 8000 万
    static final double VR_MIN = 1.0;                    // 量比 ≥ 1
    static final int SNAP_PAGES = 10;                    // 东财按成交额降序翻 10 页 = 1000 只
    static final int POOL_MAX = 120;                     // 预筛后取前 120 只算日线结构（约 60~90 秒）
    static final int KEEP_MAX = 10;                      // 观察区最多留 10 只
    static final String K_DATE = "autocand_date";
    static volatile boolean running = false;

    public static boolean isRunning() { return running; }

    public static boolean done(Context c) {
        try {
            return Fmt.now().substring(0, 10).equals(Store.prefs(c).getString(K_DATE, ""));
        } catch (Throwable e) {
            return false;
        }
    }

    /** 交易日 15:05 之后才跑 */
    public static boolean shouldRun(Context c) {
        try {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int wd = cal.get(java.util.Calendar.DAY_OF_WEEK);
            int hm = cal.get(java.util.Calendar.HOUR_OF_DAY) * 100 + cal.get(java.util.Calendar.MINUTE);
            return wd != 1 && wd != 7 && hm >= 1505 && !done(c);
        } catch (Throwable e) {
            return false;
        }
    }

    public static void run(final Context ctx, final Runnable onDone) {
        if (running || done(ctx)) {
            if (onDone != null) onDone.run();
            return;
        }
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Opt.snap(ctx);
                    Opt.suggest(ctx);
                    List<String[]> cand = pool(ctx);
                    int optBonus = Opt.bonusMin(ctx);
                    List<Data.Row> kept = new ArrayList<Data.Row>();
                    List<Integer> sco = new ArrayList<Integer>();
                    for (int i = 0; i < cand.size(); i++) {
                        String[] c0 = cand.get(i);
                        try {
                            Data.Row r = new Data.Row();
                            r.code = c0[0];
                            r.name = c0[1];
                            r.price = Fmt.num(c0[2]);
                            r.chgp = Fmt.num(c0[3]);
                            r.turn = Fmt.num(c0[4]);
                            r.ind = c0[5] == null ? "" : c0[5];
                            double amt = Fmt.num(c0[7]);
                            Data.kline(r);
                            if (r.err != null) continue;
                            // 8.40.15：次新硬剔（日线不足 60 根，笔/中枢不可靠，最容易被诱多）
                            if (r.warn != null && r.warn.contains("次新")) continue;
                            if (r.zd > 0 && r.price < r.zd) continue;                          // ① 已破日线 ZD
                            if (r.warn != null && r.warn.contains("过热")) continue;            // ② 20 日涨超 60%
                            String sell = r.sell == null ? "无" : r.sell;
                            if (sell.contains("三卖") || sell.contains("顶背驰")) continue;     // ② 顶部风险
                            Data.target(r);
                            Data.t1grade(r);
                            int s0 = score(r, amt);
                            if (s0 < 0) continue;                                              // 无买点，先剔（省请求）
                            // 加分两项要现取：资金（f5）与板块（bchg），漏了会白丢两分、候选全被门槛挡掉
                            flow(r);
                            try {
                                String[] bd = Data.boardOf(r.code);
                                if (bd != null && bd[0] != null && !bd[0].isEmpty()) {
                                    r.ind = bd[0];
                                    r.bchg = Fmt.num(bd[1]);
                                }
                            } catch (Throwable ignore) { }
                            Data.grade(r);
                            // 8.43.1：加分门槛从「候选池淘汰」改成「排序加权」——达不到门槛的照样进 kept，
                            // 只是不加这 10 分，靠下面的 sco 排到后面，交给 KEEP_MAX 和同板块 2 只的容量规则裁。
                            // 原来这里 continue 掉的票，主链路 ScanEngine 还会再评估一遍，等于同一批票
                            // 被两套判据各否一次；候选池只该做物理过滤，不该做质量否决。
                            int okB = r.bonus >= optBonus ? 10 : 0;
                            kept.add(r);
                            sco.add(Integer.valueOf(s0 + r.bonus * 5 + okB));
                        } catch (Throwable ignore) { }
                        try { Thread.sleep(150); } catch (Throwable ignore) { }
                    }

                    final List<Data.Row> kk = kept;
                    final List<Integer> ss = sco;
                    List<Integer> idx = new ArrayList<Integer>();
                    for (int i = 0; i < kk.size(); i++) idx.add(Integer.valueOf(i));
                    Collections.sort(idx, new Comparator<Integer>() {
                        @Override public int compare(Integer a, Integer b) {
                            return ss.get(b.intValue()) - ss.get(a.intValue());
                        }
                    });

                    // 前 20 名补算 30 分钟共振（手动扫描里最有用的一环，成本很低）
                    int m30 = Math.min(idx.size(), 20);
                    for (int k = 0; k < m30; k++) {
                        Data.Row r30 = kk.get(idx.get(k).intValue());
                        try {
                            Data.kl30(r30);
                            int add = 0;
                            if (r30.buy30 != null && (r30.buy30.contains("三买") || r30.buy30.contains("回踩上"))) add += 8;
                            if (r30.buy30 != null && r30.buy30.contains("破位")) add -= 12;
                            if (r30.buy60 != null && r30.buy60.contains("破位")) add -= 6;
                            int pos = idx.get(k).intValue();
                            ss.set(pos, Integer.valueOf(ss.get(pos).intValue() + add));
                        } catch (Throwable ignore) { }
                        try { Thread.sleep(200); } catch (Throwable ignore) { }
                    }
                    Collections.sort(idx, new Comparator<Integer>() {
                        @Override public int compare(Integer a, Integer b) {
                            return ss.get(b.intValue()) - ss.get(a.intValue());
                        }
                    });

                    // ④ 同板块最多 2 只 + 上限 10 只
                    List<Data.Row> out = new ArrayList<Data.Row>();
                    HashMap<String, Integer> bc = new HashMap<String, Integer>();
                    for (int k = 0; k < idx.size() && out.size() < KEEP_MAX; k++) {
                        Data.Row r = kk.get(idx.get(k).intValue());
                        String ind = r.ind == null ? "" : r.ind;
                        Integer used = bc.get(ind);
                        int u = used == null ? 0 : used.intValue();
                        if (!ind.isEmpty() && u >= 2) continue;
                        bc.put(ind, Integer.valueOf(u + 1));
                        out.add(r);
                    }

                    if (!out.isEmpty()) {
                        Store.setLastScan(ctx, Data.rowsToJson(out), Fmt.now());
                    }
                    // 写观察区：先清掉上一轮的自动行（带 |auto 标记），再把本轮的追加进去
                    try {
                        String ts = Fmt.now();
                        ts = ts.length() >= 16 ? ts.substring(0, 16) : ts.substring(0, 10);
                        java.util.List<String> lines = new ArrayList<String>();
                        for (String ln : Store.scanPool(ctx).split("\n")) {
                            ln = ln.trim();
                            if (ln.isEmpty() || ln.contains("|auto")) continue;
                            lines.add(ln);
                        }
                        for (int i = 0; i < out.size(); i++) {
                            Data.Row r = out.get(i);
                            String sup = (r.support != null && r.support.length > 0) ? String.valueOf(r.support[0]) : "0";
                            String res = (r.resist != null && r.resist.length > 0) ? String.valueOf(r.resist[0]) : "0";
                            lines.add(r.code + "|" + ts + "|" + r.name + "|" + r.price + "|"
                                    + (r.buy == null ? "无" : r.buy) + "|" + r.zd + "|" + r.zg + "|" + sup + "|" + res + "|auto");
                        }
                        Store.setScanPool(ctx, joinLines(lines));
                        Store.scanHygiene(ctx);
                    } catch (Throwable ignore) { }
                    Store.prefs(ctx).edit().putString(K_DATE, Fmt.now().substring(0, 10))
                            .putInt("autocand_n", out.size()).apply();
                } catch (Throwable ignore) {
                    // 失败也记日期，避免每次打开 App 都重跑一遍白耗流量；当天可手动扫描补
                    try {
                        Store.prefs(ctx).edit().putString(K_DATE, Fmt.now().substring(0, 10))
                                .putInt("autocand_n", 0).apply();
                    } catch (Throwable ignore2) { }
                } finally {
                    running = false;
                    if (onDone != null) onDone.run();
                }
            }
        }).start();
    }

    /** 近 5 日主力净额（新浪资金流），补给加分第 ① 项用 */
    static void flow(Data.Row r) {
        try {
            String s = Data.http("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/MoneyFlow.ssl_qsfx_zjlrqs"
                    + "?page=1&num=6&sort=opendate&asc=0&daima=" + Data.mkt(r.code) + r.code,
                    "https://vip.stock.finance.sina.com.cn/", "UTF-8");
            JSONArray fa = new JSONArray(s);
            if (fa.length() > 0) {
                JSONObject fo = fa.getJSONObject(0);
                r.main = Math.round(fo.optDouble("netamount", 0) / 1e8 * 100) / 100.0;
                r.hasFlow = true;
                double sum = 0;
                for (int q = 0; q < Math.min(5, fa.length()); q++) {
                    sum += fa.getJSONObject(q).optDouble("netamount", 0) / 1e8;
                }
                r.f5 = Math.round(sum * 100) / 100.0;
            }
        } catch (Throwable ignore) { }
    }

    static String joinLines(List<String> ls) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ls.size(); i++) {
            if (i > 0) b.append("\n");
            b.append(ls.get(i));
        }
        return b.toString();
    }

    static int score(Data.Row r, double amt) {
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
            double d = r.price / r.support[0] - 1;
            if (d >= 0 && d < 0.02) s += 5;
        }
        if (r.resist != null && r.resist.length > 0) {
            double d = r.resist[0] / r.price - 1;
            if (d > 0.04) s += 5;
        }
        if (amt > 3e8) s += 5;
        if (r.turn >= 3 && r.turn <= 12) s += 4;
        if (r.turn > 15) s -= 3;
        if (r.dir != null && r.dir.contains("向上")) s += 4;
        return s;
    }

    /** 预筛：不追高，只要结构与流动性（涨幅 -3%~6%、量比≥1、成交额≥8000万） */
    /** 全市场快照（东财 clist，按成交额降序）→ 本地预筛 → 按 成交额×量比 取前 120 */
    static List<String[]> pool(Context ctx) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            for (int pn = 1; pn <= SNAP_PAGES; pn++) {
                String u = "https://push2.eastmoney.com/api/qt/clist/get?pn=" + pn + "&pz=100&po=1&np=1&fltt=2&invt=2&fid=f6"
                        + "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f12,f14,f2,f3,f8,f10,f6,f100";
                String t = Data.http(u, "https://quote.eastmoney.com/", "UTF-8");
                JSONObject j = new JSONObject(t);
                JSONObject d = j.optJSONObject("data");
                if (d == null) continue;
                JSONArray arr = d.optJSONArray("diff");
                if (arr == null) {
                    JSONObject dd = d.optJSONObject("diff");
                    if (dd == null) continue;
                    arr = new JSONArray();
                    Iterator<String> it = dd.keys();
                    while (it.hasNext()) arr.put(dd.optJSONObject(it.next()));
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String code = o.optString("f12");
                    String name = o.optString("f14");
                    double price = Fmt.num(o.optString("f2"));
                    double chg = Fmt.num(o.optString("f3"));
                    double turn = Fmt.num(o.optString("f8"));
                    double vr = Fmt.num(o.optString("f10"));
                    double amt = Fmt.num(o.optString("f6"));
                    if (!passPool(ctx, code, name, price, chg, turn, amt, vr)) continue;
                    out.add(new String[]{code, name, String.valueOf(price), String.valueOf(chg),
                            String.valueOf(turn), o.optString("f100"),
                            "成交 " + Fmt.fmt(amt / 1e8, 2) + "亿 · 换手 " + Fmt.fmt(turn, 1) + "% · 量比 " + Fmt.fmt(vr, 1),
                            String.valueOf(amt), String.valueOf(vr)});
                }
                try { Thread.sleep(120); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }

        // 按 成交额 × min(量比,5) 排序，取前 POOL_MAX 只去算日线（控制耗时）
        final java.util.HashMap<String, Double> w = new java.util.HashMap<String, Double>();
        for (String[] c : out) {
            double amt = Fmt.num(c[7]);
            double vr = Fmt.num(c[8]);
            w.put(c[0], amt * Math.min(vr <= 0 ? 1 : vr, 5.0));
        }
        Collections.sort(out, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                double x = w.get(a[0]) == null ? 0 : w.get(a[0]);
                double y = w.get(b[0]) == null ? 0 : w.get(b[0]);
                return y > x ? 1 : (y < x ? -1 : 0);
            }
        });
        if (out.size() > POOL_MAX) out = new ArrayList<String[]>(out.subList(0, POOL_MAX));
        return out;
    }

    static boolean passPool(Context ctx, String code, String name, double price, double chg, double turn, double amt, double vr) {
        if (code == null || code.length() != 6 || name == null || name.isEmpty()) return false;
        if (code.startsWith("688") || Data.isBJ(code)) return false;   // T-37：科创 + 北交所(8/4/920) 不进选股池
        if (name.contains("ST") || name.contains("退")) return false;
        if (name.startsWith("N") || name.startsWith("C")) return false;
        if (price < 3 || price > 150) return false;
        double[] op = Opt.cur(ctx);                           // 阈值跟随「条件建议」的生效值
        if (chg < CHG_LO || chg > op[1]) return false;        // 关键：不追高，也不要求当天上涨
        if (turn < TURN_LO || turn > op[3]) return false;
        if (amt < op[4] * 1e8) return false;
        if (vr > 0 && vr < VR_MIN) return false;
        return true;
    }
}
