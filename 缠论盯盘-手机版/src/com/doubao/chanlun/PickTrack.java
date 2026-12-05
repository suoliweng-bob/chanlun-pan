package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 名单跟踪闭环（7.31.0）：
 *   15:05 定稿 → 把当日名单写进 track（记当日收盘价、低开上限、持有期、失效位）
 *   次日 09:31 → 读开盘价，判「低开≤X%」条件是否满足，不满足记为「条件不成立，不买」
 *   T+N 收盘   → 自动结算该笔净溢价（扣 0.15% 双边成本），逐日累计真实命中率
 * 全部存 prefs 的 pick_track_json，只追加不清空历史。
 */
public class PickTrack {

    static final String K = "pick_track_json";
    static final double COST = 0.15;          // 双边成本（%）
    static final int MAXITEMS = 240;          // 最多留 240 个交易日

    static JSONArray load(Context c) {
        try { return new JSONArray(Store.prefs(c).getString(K, "[]")); }
        catch (Throwable e) { return new JSONArray(); }
    }

    static void save(Context c, JSONArray a) {
        try { Store.prefs(c).edit().putString(K, a.toString()).apply(); } catch (Throwable ignore) { }
    }

    /**
     * 8.40.15：最近 n 笔已结算的净收益合计（%）。连亏降档用——比加止损更符合已有回测：
     * 止损会切掉右尾（A 档 +5.08% → +1.02%），降暴露不会。样本不足 3 笔返回 0（不降档）。
     */
    public static double recentNet(Context c, int n) {
        try {
            JSONArray a = load(c);
            java.util.ArrayList<Double> rets = new java.util.ArrayList<Double>();
            for (int i = a.length() - 1; i >= 0 && rets.size() < n; i--) {
                JSONObject d = a.optJSONObject(i);
                JSONArray ls = d == null ? null : d.optJSONArray("list");
                if (ls == null) continue;
                for (int k = ls.length() - 1; k >= 0 && rets.size() < n; k--) {
                    JSONObject x = ls.optJSONObject(k);
                    if (x != null && x.has("ret")) rets.add(Double.valueOf(x.optDouble("ret", 0)));
                }
            }
            if (rets.size() < 3) return 0;
            double s = 0;
            for (int i = 0; i < rets.size(); i++) s += rets.get(i).doubleValue();
            return s;
        } catch (Throwable e) { return 0; }
    }

    /** 15:05 定稿后调用：把当日名单落成待跟踪记录 */
    public static void addDay(Context c, JSONArray picks, String day, String tacVer) {
        try {
            JSONArray a = load(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && day.equals(o.optString("day"))) return;   // 当天只记一次
            }
            JSONObject d = new JSONObject();
            d.put("day", day);
            d.put("tac", tacVer == null ? "" : tacVer);
            JSONArray ls = new JSONArray();
            for (int i = 0; i < picks.length(); i++) {
                JSONObject p = picks.getJSONObject(i);
                if (p.optInt("ok") != 1) continue;                         // 只跟达线的，未达线不跟
                JSONObject x = new JSONObject();
                x.put("code", p.optString("code"));
                x.put("name", p.optString("name"));
                x.put("base", p.optDouble("price"));      // 定稿日收盘价
                x.put("oo", p.optInt("oo_cap", -1));
                x.put("hold", p.optInt("hold", 1));
                x.put("net", p.optDouble("net"));
                x.put("b", p.optInt("b"));
                x.put("mkt", p.optInt("mkt", -1));
                ls.put(x);
            }
            d.put("list", ls);
            a.put(d);
            while (a.length() > MAXITEMS) {
                JSONArray b = new JSONArray();
                for (int i = 1; i < a.length(); i++) b.put(a.get(i));
                a = b;
            }
            save(c, a);
        } catch (Throwable ignore) { }
    }

    /** 次日 09:31：记开盘价 + 判低开条件 */
    public static void recordOpen(Context c) {
        try {
            String today = Fmt.now().substring(0, 10);
            JSONArray a = load(c);
            boolean dirty = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                String day = d.optString("day");
                if (day.compareTo(today) >= 0) continue;                   // 只处理历史记录
                JSONArray ls = d.optJSONArray("list");
                if (ls == null) continue;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.getJSONObject(k);
                    if (x.has("open")) continue;                           // 已记过
                    double[] q = quote(x.optString("code"));
                    if (q == null || q[0] <= 0) continue;
                    double base = x.optDouble("base");
                    int oo = x.optInt("oo", -1);
                    double open = q[0];
                    double vr = q.length > 3 ? q[3] : 0;
                    // 8.40.16：开盘分级确认。原来只有一条「低开≤X%」的上限，
                    // 高开多少、低开多少、开盘有没有承接全都不看，等于把隔夜风险原样吃下。
                    double gap = base > 0 ? (open / base - 1) * 100 : 0;
                    int ok = 1;
                    String why;
                    if (oo >= 0 && base > 0 && open > base * (1 + oo / 100.0)) {
                        ok = 0; why = "高开超过战法上限";
                    } else if (gap > 3) {
                        ok = 0; why = "高开 " + Fmt.fmt(gap, 1) + "%，不追";
                    } else if (gap < -2) {
                        ok = 0; why = "低开 " + Fmt.fmt(gap, 1) + "%，跳空破结构";
                    } else if (vr > 0 && vr < 1.0) {
                        ok = 0; why = "开盘量能不足（量比 " + Fmt.fmt(vr, 1) + "）";
                    } else if (gap < -0.5) {
                        ok = 1; why = "低开 " + Fmt.fmt(gap, 1) + "% 打折买";
                    } else if (vr > 0 && vr < 1.5) {
                        ok = 1; why = "开盘正常，量能偏弱（" + Fmt.fmt(vr, 1) + "）";
                    } else {
                        ok = 1; why = "开盘正常";
                    }
                    x.put("open", round2(open));
                    x.put("okopen", ok);
                    x.put("ogap", round2(gap));
                    x.put("ovr", round2(vr));
                    x.put("owhy", why);
                    x.put("od", today);
                    dirty = true;
                }
            }
            if (dirty) save(c, a);
        } catch (Throwable ignore) { }
    }

    /** 到期结算：T+N 收盘 - 开盘 - 成本 */
    public static void settle(Context c) {
        try {
            String today = Fmt.now().substring(0, 10);
            JSONArray a = load(c);
            boolean dirty = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                String day = d.optString("day");
                JSONArray ls = d.optJSONArray("list");
                if (ls == null) continue;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.getJSONObject(k);
                    if (x.has("ret") || !x.has("open") || x.optInt("okopen", 0) != 1) continue;
                    int hold = Math.max(1, x.optInt("hold", 1));
                    // 粗筛：自然日不足 hold 天的先跳过，省请求
                    if (days(day, today) < hold) continue;
                    double exit = barClose(x.optString("code"), day, hold);
                    if (exit <= 0) continue;
                    double open = x.optDouble("open");
                    double ret = (exit / open - 1) * 100 - COST;
                    x.put("exit", round2(exit));
                    x.put("ret", round2(ret));
                    dirty = true;
                }
            }
            if (dirty) save(c, a);
        } catch (Throwable ignore) { }
    }

    /** 9:31 执行卡：今天哪只能买、开盘上限多少、持有几天 */
    public static String execTxt(Context c) {
        try {
            String today = Fmt.now().substring(0, 10);
            JSONArray a = load(c);
            for (int i = a.length() - 1; i >= 0; i--) {
                JSONObject d = a.getJSONObject(i);
                JSONArray ls = d.optJSONArray("list");
                if (ls == null || ls.length() == 0) continue;
                StringBuilder b = new StringBuilder();
                int cnt = 0;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.getJSONObject(k);
                    if (!today.equals(x.optString("od", ""))) continue;
                    double base = x.optDouble("base"), open = x.optDouble("open");
                    int oo = x.optInt("oo", -1);
                    double cap = oo < 0 ? 0 : base * (1 + oo / 100.0);
                    boolean okb = x.optInt("okopen", 0) == 1;
                    b.append("\n  ").append(x.optString("name")).append(" ")
                            .append(oo < 0 ? "开盘不限" : "上限 " + Fmt.fmt(cap, 2))
                            .append("（今开 ").append(Fmt.fmt(open, 2))
                            .append(x.optString("owhy", "").isEmpty() ? "" : "，" + x.optString("owhy"))
                            .append("）→ ")
                            .append(okb ? "可买" : "不买")
                            .append("，T+").append(x.optInt("hold", 1)).append(" 收盘卖");
                    cnt++;
                }
                if (cnt > 0) return "\n\n【9:31 执行卡 · " + today.substring(5) + "】" + b.toString();
            }
            return "";
        } catch (Throwable e) { return ""; }
    }

    /** 跟踪统计：满足条件/已结算/平均溢价/胜率，全部由记录字段算，不写死 */
    public static String txt(Context c) {
        try {
            JSONArray a = load(c);
            int days = 0, n = 0, okOpen = 0, done = 0, win = 0;
            double sum = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                JSONArray ls = d.optJSONArray("list");
                if (ls == null || ls.length() == 0) continue;
                days++;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.getJSONObject(k);
                    n++;
                    if (x.has("open")) { if (x.optInt("okopen", 0) == 1) okOpen++; }
                    if (x.has("ret")) {
                        done++;
                        double r = x.optDouble("ret");
                        sum += r;
                        if (r > 0) win++;
                    }
                }
            }
            if (n == 0) return "\n\n【名单跟踪】还没有可跟踪的记录：等某个 15:05 定稿出了达线票，"
                    + "次日 9:31 会自动记开盘、到期自动结算。";
            StringBuilder b = new StringBuilder("\n\n【名单跟踪】");
            b.append(days).append(" 个名单日 / ").append(n).append(" 只达线票");
            if (okOpen > 0 || done > 0) b.append("；条件成立 ").append(okOpen).append(" 只");
            if (done > 0) {
                b.append("；已结算 ").append(done).append(" 笔，平均净 ")
                        .append(sum / done >= 0 ? "+" : "").append(Fmt.fmt(sum / done, 2)).append("%，胜率 ")
                        .append(Fmt.fmt(win * 100.0 / done, 1)).append("%");
            } else {
                b.append("；到期前不出结论");
            }
            b.append("\n（口径：T+1 开盘买、T+N 收盘卖、扣 0.15%；不满足低开条件的记为「不买」，不计入结算）");
            return b.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    // ---------------- 取数 ----------------

    /** 腾讯快照：{今开, 昨收, 现价}；取不到返回 null */
    static double[] quote(String code) {
        try {
            String s = Data.http("https://qt.gtimg.cn/q=" + Data.mkt(code) + code, null, "GBK");
            int a = s.indexOf('"'), b = s.lastIndexOf('"');
            if (a < 0 || b <= a) return null;
            String[] p = s.substring(a + 1, b).split("~");
            if (p.length < 6) return null;
            // 8.40.16：带出量比（腾讯第 50 位），开盘确认要看承接强弱
            // 11.0.2：带出涨停价 / 跌停价（腾讯第 34 / 35 项，即 p[33]/p[34]），
            // 用于判断「开盘价已在涨停上」——一字板与秒板按买不到处理。前 4 位不变，老调用方不受影响。
            return new double[]{Fmt.num(p[5]), Fmt.num(p[4]), Fmt.num(p[3]),
                    p.length > 49 ? Fmt.num(p[49]) : 0,
                    p.length > 33 ? Fmt.num(p[33]) : 0,
                    p.length > 34 ? Fmt.num(p[34]) : 0};
        } catch (Throwable e) { return null; }
    }

    // ══ 11.5.8：批量实时价的「最近一次」共用 ══
    // 背景：页面 pxTick 每 10 秒取一次，RefreshService 开市时每 30 秒也取一次，
    // 同一批票在 30 秒内被打 4 次，既费流量又容易撞腾讯/东财的频控（先后乱序还会让数值回跳）。
    // 做法：① 3 秒内同一批票直接复用上一次结果（同秒撞车合并）；
    //       ② 暴露「多久前刚取过」，让服务侧判断前台已接管时不必再取（见 Data.tickPrices）。
    static volatile long QT_TS = 0;
    static volatile java.util.HashMap<String, double[]> QT_LAST = null;
    static final Object QT_LOCK = new Object();
    static final long QT_REUSE = 3000;
    // 11.8.6：片宽与并发。实测腾讯一次 80 只稳定返回且全带名称；120 只的板块从
    // 4 次串行（1.30s）降到 2 次（0.69s），并发 3 后 0.37s。片宽不能无限放大：
    // 长 URL 会被网关截断，80 是实测稳定的上界。
    static final int QT_SHARD = 80;
    static final int QT_WORKERS = 3;
    /** 11.8.6：code → 名称，取自腾讯 qt 第 1 位。板块页对「本机无缓存」的票（尤其科创板）只能靠它 */
    static final java.util.HashMap<String, String> QT_NAMES = new java.util.HashMap<String, String>();

    /** 11.8.6：报价里带回来的名称；没有返回空串，调用方决定怎么兜底 */
    static String quoteName(String code) {
        if (code == null || code.length() != 6) return "";
        synchronized (QT_NAMES) { String v = QT_NAMES.get(code); return v == null ? "" : v; }
    }

    /**
     * 11.8.13：停牌票不再每轮重取。
     * 腾讯对停牌股照样返回一行，但现价是 0、成交是 0，报价时刻停在最后一个交易日——
     * 原来 10 秒一轮照样打包去问，既费流量，页面又拿这批 0 值判成「没数据」继续显示 --。
     * 判定条件收敛到「现价 0 且报价时刻不是今天」，才不会把 9:15 集合竞价前的正常 0 值误判；
     * 连续 3 次才落标记（一次抖动不算），标记后 10 分钟自动重试一次，复牌当天就能自己回来。
     */
    static final java.util.HashMap<String, long[]> QT_SUS = new java.util.HashMap<String, long[]>();

    /** 这只票是否处于「停牌冷却」：连续 3 次无价且最近 10 分钟内已经试过 */
    static boolean isSus(String code) {
        if (code == null) return false;
        synchronized (QT_SUS) {
            long[] st = QT_SUS.get(code);
            return st != null && st[0] >= 3 && System.currentTimeMillis() - st[1] < 600000L;
        }
    }

    /** 停牌标记的「见过几次」——页面据此在价格下面写「停牌」，不是停在 -- */
    static boolean susMarked(String code) {
        if (code == null) return false;
        synchronized (QT_SUS) {
            long[] st = QT_SUS.get(code);
            return st != null && st[0] >= 3;
        }
    }

    /** 距离上一次成功取批量实时价过了多久（毫秒）；从没取过返回 MAX */
    static long quoteAge() {
        long t = QT_TS;
        return t <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() - t;
    }

    /** 最近 ms 毫秒内是否刚取过（服务侧据此让位给前台轮询） */
    static boolean quoteRecent(long ms) { return quoteAge() < ms; }

    /** 批量实时价：一次请求取多只，返回 code -> {今开,昨收,现价,成交量(股),成交额(亿)}；失败返回空表 */
    static java.util.HashMap<String, double[]> quoteBatch(java.util.List<String> codes) {
        java.util.HashMap<String, double[]> m = new java.util.HashMap<String, double[]>();
        if (codes == null || codes.isEmpty()) return m;
        // 11.8.13：停牌冷却期内的票直接跳过，不再打包去问——返回表里就没有它们，
        // 页面照旧用上一次的价（缓存兜底），并在价格下面写「停牌」，到点自动重试
        java.util.ArrayList<String> live = new java.util.ArrayList<String>();
        for (String c : codes) if (!isSus(c)) live.add(c);
        if (live.isEmpty()) return m;
        codes = live;
        synchronized (QT_LOCK) {
            java.util.HashMap<String, double[]> last = QT_LAST;
            if (last != null && quoteAge() < QT_REUSE) {
                // 11.8.12：命中一只不算命中整批。旧写法只要 m 非空就 return，剩下的票这一轮直接没有价
                // （板块页按批判刷时，池子里的票恰好在上轮缓存里，这一批的其他票就整批被丢）。
                // 现在：命中就留，缺的那几只单独补一次请求。
                java.util.ArrayList<String> miss = new java.util.ArrayList<String>();
                for (String c : codes) {
                    double[] v = last.get(c);
                    if (v != null) m.put(c, v); else miss.add(c);
                }
                if (miss.isEmpty()) return m;
                return fetchQuoteBatch(miss, m);
            }
            return fetchQuoteBatch(codes, m);
        }
    }

    /** 11.8.6：一次请求最多 80 只，返回 code → 数组；名称顺手进 QT_NAMES */
    static java.util.HashMap<String, double[]> fetchShard(java.util.List<String> codes) {
        java.util.HashMap<String, double[]> m = new java.util.HashMap<String, double[]>();
        try {
            java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
            for (String c : codes) {
                if (c == null || c.length() == 0) continue;
                ids.add(Data.mkt(c) + c);
            }
            if (ids.isEmpty()) return m;
            // 10.7.11：原来写到 60 只就 break，第 61 只起被静默丢掉；改成全量分片
            String s = Data.qtGet(ids);
            for (String seg : s.split(";")) {
                int a = seg.indexOf('"'), b = seg.lastIndexOf('"');
                if (a < 0 || b <= a) continue;
                String[] p = seg.substring(a + 1, b).split("~");
                if (p.length < 6) continue;
                // 11.4.1：带出成交量与成交额，池行的「今天」两个数才能跟着 30 秒刷新走
                double px = Fmt.num(p[3]);
                double vol = p.length > 36 ? Fmt.num(p[36]) * 100 : 0;      // 手 → 股
                double amt = p.length > 37 ? Fmt.num(p[37]) * 1e4 : 0;      // 万 → 元
                // 量级自检：均价 = 额/量，若跟现价差 30% 以上，多半是索引对错了，宁可不要
                if (vol > 0 && amt > 0 && px > 0) {
                    double vw = amt / vol;
                    if (vw < px * 0.7 || vw > px * 1.3) { vol = 0; amt = 0; }
                }
                if (amt > 0) amt = amt / 1e8;
                // 11.6.1：带上报价时刻（腾讯 qt 第 30 位，yyyyMMddHHmmss，14 位数字 double 存得下）。
                // 盘后/周末接口照样返回最近一次快照，但那是哪一天的价必须说清——否则又把昨收
                // 当「今天」写在页面上（11.5.17 已经栽过一次）。
                double qt = p.length > 30 ? Fmt.num(p[30]) : 0;
                // 11.8.13：停牌/长期无成交识别——现价 0 且报价时刻停在往日，说明这只票今天压根没成交过。
                // 判据必须带「时刻不是今天」：9:15 集合竞价前的 0 值是今天的时间戳，不能被误判成停牌。
                long qtDay = qt > 1000000 ? (long) (qt / 1000000L) : 0;
                String td = Data.todayYmd();
                synchronized (QT_SUS) {
                    if (px > 0) {
                        QT_SUS.remove(p[2]);
                    } else if (qtDay > 0 && !String.valueOf(qtDay).equals(td)) {
                        long[] st = QT_SUS.get(p[2]);
                        if (st == null) QT_SUS.put(p[2], new long[]{1, System.currentTimeMillis()});
                        else { st[0] = Math.min(9, st[0] + 1); st[1] = System.currentTimeMillis(); }
                    }
                }
                // 11.8.2：顺带带出市值——腾讯 qt 第 44 位流通市值、第 45 位总市值（单位：亿）。
                // 实测 000063：流通 1085.44 / 总 1289.16，与行情软件一致。量级不合理就当没有，不硬给。
                double mcf = p.length > 44 ? Fmt.num(p[44]) : 0;
                double mct = p.length > 45 ? Fmt.num(p[45]) : 0;
                if (mcf <= 0 || mcf > 200000) mcf = 0;
                if (mct <= 0 || mct > 200000) mct = 0;
                // 11.8.6：第 1 位就是名称。板块页里本机无缓存的票（科创板 610 只尤甚）唯一的名字来源。
                String nm = p.length > 1 ? p[1].trim() : "";
                if (!nm.isEmpty()) {
                    synchronized (QT_NAMES) { QT_NAMES.put(p[2], nm); }
                }
                m.put(p[2], new double[]{Fmt.num(p[5]), Fmt.num(p[4]), px, vol, amt, qt, mcf, mct});
            }
        } catch (Throwable e) { }
        return m;
    }

    /**
     * 11.8.6：分片 + 并发取数（调用方已持 QT_LOCK，所以同一时刻只有一轮在跑）。
     * 原来 30 只/片、串行：120 只的板块 4 个往返 1.30s；610 只要 21 个往返 6.9s。
     * 现在 80 只/片、3 路并发：120 只 2 个往返 0.37s，610 只 8 个往返 1.10s（实测）。
     * 单片刻失败不影响其他片，最后只把真正拿到的写进「最近一轮」。
     */
    static java.util.HashMap<String, double[]> fetchQuoteBatch(java.util.List<String> codes,
                                                               java.util.HashMap<String, double[]> m) {
        java.util.ArrayList<String> all = new java.util.ArrayList<String>();
        for (String c : codes) {
            if (c == null || c.length() == 0) continue;
            if (!all.contains(c)) all.add(c);
        }
        if (all.isEmpty()) return m;
        java.util.ArrayList<java.util.List<String>> shards = new java.util.ArrayList<java.util.List<String>>();
        for (int i = 0; i < all.size(); i += QT_SHARD) {
            shards.add(new java.util.ArrayList<String>(all.subList(i, Math.min(all.size(), i + QT_SHARD))));
        }
        int nw = Math.min(QT_WORKERS, shards.size());
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(nw);
        java.util.ArrayList<java.util.concurrent.Future<java.util.HashMap<String, double[]>>> fs =
                new java.util.ArrayList<java.util.concurrent.Future<java.util.HashMap<String, double[]>>>();
        try {
            for (int i = 0; i < shards.size(); i++) {
                final java.util.List<String> part = shards.get(i);
                fs.add(ex.submit(new java.util.concurrent.Callable<java.util.HashMap<String, double[]>>() {
                    @Override public java.util.HashMap<String, double[]> call() { return fetchShard(part); }
                }));
            }
            for (int i = 0; i < fs.size(); i++) {
                try {
                    java.util.HashMap<String, double[]> r = fs.get(i).get(8, java.util.concurrent.TimeUnit.SECONDS);
                    if (r != null) m.putAll(r);
                } catch (Throwable ignore) { }
            }
        } finally {
            ex.shutdown();
        }
        if (!m.isEmpty()) {
            // 11.8.12：缓存按「轮」累积，不按「批」覆盖。原来每取一批就把整份 QT_LAST 换成这一批，
            // 下一批再查时上批的票全不在，于是反复发请求、覆盖面忽大忽小。10 秒内的合并足够覆盖
            // 一次页面加载；超过 8000 只（全市场也就 5194）直接重置，避免长期吃内存。
            java.util.HashMap<String, double[]> nxt = new java.util.HashMap<String, double[]>();
            if (QT_LAST != null && quoteAge() < 10000) nxt.putAll(QT_LAST);
            nxt.putAll(m);
            if (nxt.size() > 8000) { nxt.clear(); nxt.putAll(m); }
            QT_LAST = nxt;
            QT_TS = System.currentTimeMillis();
        }
        return m;
    }

    /** 新浪日线：取「记录日之后第 hold 根」的收盘价；没有返回 0 */
    static double barClose(String code, String day, int hold) {
        try {
            String s = Data.http("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                    + Data.mkt(code) + code + "&scale=240&ma=no&datalen=40", "https://finance.sina.com.cn", "UTF-8");
            JSONArray arr = new JSONArray(s);
            int at = -1;
            for (int i = 0; i < arr.length(); i++) {
                String d0 = arr.getJSONObject(i).optString("day", "");
                if (d0.startsWith(day)) { at = i; break; }
            }
            if (at < 0 || at + hold >= arr.length()) return 0;
            return arr.getJSONObject(at + hold).optDouble("close", 0);
        } catch (Throwable e) { return 0; }
    }

    static int days(String a, String b) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
            long x = f.parse(a).getTime(), y = f.parse(b).getTime();
            return (int) Math.round((y - x) / 86400000.0);
        } catch (Throwable e) { return 0; }
    }

    static double round2(double v) { return Math.round(v * 100) / 100.0; }
}
