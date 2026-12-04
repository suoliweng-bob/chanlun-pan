package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 11.5.9（D-05 第一步）：昨同刻量整套——取数、按时刻累加、落盘，从 Data 里搬出来。
 *
 * 为什么先搬这一块：它在 Data 内部完全自闭环（P5 三张表 + 1 分钟 K 解析 + 磁盘），
 * 对外只有「给个 code，还我一个昨同刻量」和「批量补几只」两种调用，页面侧零逻辑。
 * Data 已 7300+ 行，改任何一处都要全文搜索；把闭环整块搬走是风险最低的拆法。
 *
 * 规矩与搬之前完全一致，不许在这条边界上做任何口径改动：
 *   ① 只用真实成交量的整根，按「结束时刻 ≤ 现在」对齐；
 *   ② 不插值、不按分钟折算、不在本地推进；
 *   ③ 昨日根数不足（半日市/长停复牌/取数不全）一律不给倍率；
 *   ④ 拿不到就返回 0，调用方据此不显示倍率，绝不用估算顶。
 */
final class DataPrev {

    private DataPrev() { }

    // ══ 11.5.4：昨同刻量取「昨日 1 分钟 K 中，时刻 ≤ 现在 的那些根累加」══
    // 规矩：只用真实成交量的整根，按时刻对齐，不在根内插值、不按比例折算。
    // 为什么不数根数：昨日实测 238 根（不是 240），按索引对齐收盘就凑不满；按时刻对齐则天然正确。
    static final class P5 {
        final double[] v;   // 每根成交量（股）
        final int[] t;      // 每根的结束时刻 HHmm，例 931 / 1130 / 1500
        P5(double[] v, int[] t) { this.v = v; this.t = t; }
    }
    static final java.util.concurrent.ConcurrentHashMap<String, P5> P5C =
            new java.util.concurrent.ConcurrentHashMap<String, P5>();
    static final java.util.concurrent.ConcurrentHashMap<String, String> P5DAY =
            new java.util.concurrent.ConcurrentHashMap<String, String>();
    // 11.5.6：同一只票同一时刻只允许一个线程去拉，避免轮询与即补撞车重复请求
    static final java.util.Set<String> P5BUSY = java.util.concurrent.ConcurrentHashMap.newKeySet();
    // 11.5.7：昨日 1 分钟根的完整性下限。正常交易日约 238 根，半日市约 120 根，
    // 长停复牌/取数不全时更少。低于这个数说明分母不完整——宁可不出倍率，也不能让倍率虚高。
    static final int P5_MIN_ROWS = 180;

    /** "yyyy-MM-dd HH:mm:ss" -> HHmm */
    static int hmOf(String now) {
        try {
            return Integer.parseInt(now.substring(11, 13)) * 100 + Integer.parseInt(now.substring(14, 16));
        } catch (Throwable t) { return -1; }
    }

    /**
     * 昨同刻量（股）：昨日所有「结束时刻 ≤ 现在」的 1 分钟根累加。
     * 拿不到、跨日、还没开盘一律返回 0 —— 调用方据此不显示倍率，绝不用估算顶。
     */
    static double prevSameVol(String code, int nowHm) {
        try {
            if (code == null || nowHm < 0) return 0;
            P5 p = P5C.get(code);
            String d = P5DAY.get(code);
            if (p == null || d == null || p.v.length == 0) return 0;
            if (!d.equals(Fmt.now().substring(0, 10))) return 0;
            // 11.5.7：昨日根数不足＝昨日不是完整交易日（半日市/长停复牌/取数不全），
            // 分母偏小会把倍率算虚高，这里直接不给倍率，页面退化为「只显示今日量」。
            if (p.v.length < P5_MIN_ROWS) return 0;
            double s = 0;
            for (int i = 0; i < p.v.length; i++) if (p.t[i] <= nowHm) s += Math.max(0, p.v[i]);
            return s > 0 ? s : 0;
        } catch (Throwable t) { return 0; }
    }

    /** 11.5.7：昨日量拿到了但根数不全——页面据此标注「昨量不全」，与「没取到」区分开 */
    static boolean prevVolIncomplete(String code) {
        try {
            if (code == null) return false;
            P5 p = P5C.get(code);
            String d = P5DAY.get(code);
            if (p == null || d == null) return false;
            if (!d.equals(Fmt.now().substring(0, 10))) return false;
            return p.v.length > 0 && p.v.length < P5_MIN_ROWS;
        } catch (Throwable t) { return false; }
    }

    // ══ 11.5.8（D-04）：昨量落盘 ══
    // 原来是纯内存，进程一被杀（切后台被回收、手动清理）整池就要重拉，60 只约 3.4MB、首屏要等网络。
    // 现在一只一个文件、按日期分目录：冷启动直接读本地，跨日自动换目录并清掉旧的。
    static android.content.Context CTX;
    static String P5_CLEAN_DAY = "";

    static java.io.File p5Dir() {
        if (CTX == null) return null;
        try {
            String today = Fmt.now().substring(0, 10);
            java.io.File root = new java.io.File(CTX.getFilesDir(), "p5");
            java.io.File d = new java.io.File(root, today);
            if (!d.exists()) d.mkdirs();
            if (!today.equals(P5_CLEAN_DAY)) {          // 一天只清一次：只留当天
                P5_CLEAN_DAY = today;
                java.io.File[] olds = root.listFiles();
                if (olds != null) for (java.io.File o : olds) {
                    if (o.isDirectory() && !o.getName().equals(today)) deleteTree(o);
                }
            }
            return d;
        } catch (Throwable t) { return null; }
    }

    static void deleteTree(java.io.File f) {
        try {
            java.io.File[] kids = f.listFiles();
            if (kids != null) for (java.io.File k : kids) deleteTree(k);
            f.delete();
        } catch (Throwable ignore) { }
    }

    /** 落一只：{d:写入日, v:[量], t:[结束时刻]}，量取整到股 */
    static void p5Save(String code, double[] v, int[] t) {
        java.io.File d = p5Dir();
        if (d == null) return;
        java.io.FileOutputStream fo = null;
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("d", Fmt.now().substring(0, 10));
            org.json.JSONArray av = new org.json.JSONArray(), at = new org.json.JSONArray();
            for (int i = 0; i < v.length; i++) { av.put(Math.round(v[i])); at.put(t[i]); }
            o.put("v", av);
            o.put("t", at);
            fo = new java.io.FileOutputStream(new java.io.File(d, code + ".json"));
            fo.write(o.toString().getBytes("UTF-8"));
        } catch (Throwable ignore) { }
        finally { try { if (fo != null) fo.close(); } catch (Throwable ignore) { } }
    }

    /** 读回一只；日期不是今天、字段不齐一律当没数据（宁可重拉，也不拿隔夜数据冒充） */
    static boolean p5Load(String code) {
        java.io.File d = p5Dir();
        if (d == null) return false;
        java.io.FileInputStream fi = null;
        try {
            java.io.File f = new java.io.File(d, code + ".json");
            if (!f.exists() || f.length() < 20) return false;
            byte[] b = new byte[(int) f.length()];
            fi = new java.io.FileInputStream(f);
            int n = fi.read(b);
            if (n <= 0) return false;
            org.json.JSONObject o = new org.json.JSONObject(new String(b, 0, n, "UTF-8"));
            String today = Fmt.now().substring(0, 10);
            if (o == null || !today.equals(o.optString("d", ""))) return false;
            org.json.JSONArray av = o.optJSONArray("v"), at = o.optJSONArray("t");
            if (av == null || at == null || av.length() != at.length() || av.length() < 10) return false;
            double[] v = new double[av.length()];
            int[] t = new int[at.length()];
            for (int i = 0; i < av.length(); i++) { v[i] = av.optDouble(i); t[i] = at.optInt(i); }
            P5C.put(code, new P5(v, t));
            P5DAY.put(code, today);
            return true;
        } catch (Throwable e) { return false; }
        finally { try { if (fi != null) fi.close(); } catch (Throwable ignore) { } }
    }

    /** 取昨日 1 分钟 K（量 + 时刻）。同一天内只真正请求一次，其余直接命中 */
    static boolean ensureP5(String code) {
        if (code == null || code.length() == 0) return false;
        String today = Fmt.now().substring(0, 10);
        if (today.equals(P5DAY.get(code)) && P5C.get(code) != null) return true;
        if (!P5BUSY.add(code)) return false;      // 已经有人在拉了，这一轮直接放过
        try {
            if (P5C.get(code) == null && p5Load(code)) return true;   // 11.5.8：先读本地，命中就不打网络
            String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                    + Data.mkt(code) + code + "&scale=1&ma=no&datalen=520";
            String t = Data.http(u, "https://finance.sina.com.cn/", "UTF-8");
            JSONArray a = new JSONArray(t);
            if (a.length() < 10) return false;
            String prev = "";
            for (int i = a.length() - 1; i >= 0; i--) {
                String d = a.getJSONObject(i).optString("day", "");
                if (d.length() < 16) continue;
                String dd = d.substring(0, 10);
                if (!dd.equals(today)) { prev = dd; break; }
            }
            if (prev.isEmpty()) return false;
            java.util.ArrayList<double[]> rows = new java.util.ArrayList<double[]>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String d = o.optString("day", "");
                if (d.length() < 16 || !d.startsWith(prev)) continue;
                int hm = Integer.parseInt(d.substring(11, 13)) * 100 + Integer.parseInt(d.substring(14, 16));
                rows.add(new double[]{Fmt.num(o.optString("volume")), hm});
            }
            if (rows.size() < 10) return false;
            double[] vv = new double[rows.size()];
            int[] tt = new int[rows.size()];
            for (int i = 0; i < rows.size(); i++) { vv[i] = rows.get(i)[0]; tt[i] = (int) rows.get(i)[1]; }
            P5C.put(code, new P5(vv, tt));
            P5DAY.put(code, today);
            p5Save(code, vv, tt);                 // 11.5.8：落盘，下次冷启动直接读
            return true;
        } catch (Throwable e) { return false; }
        finally { P5BUSY.remove(code); }
    }

    /** 只补缺的，每次最多补 maxNew 只：首屏 60 只不会一口气打出 60 个请求 */
    static void ensureP5Batch(java.util.Collection<String> codes, int maxNew) {
        if (codes == null || codes.isEmpty()) return;
        int done = 0;
        for (String c : codes) {
            if (done >= maxNew) break;
            if (P5C.get(c) != null && Fmt.now().substring(0, 10).equals(P5DAY.get(c))) continue;
            if (ensureP5(c)) done++;
        }
    }
    /** 落盘需要 Context（application context，避免持有 Activity） */
    static void attach(android.content.Context c) {
        if (CTX == null && c != null) CTX = c.getApplicationContext();
    }
}
