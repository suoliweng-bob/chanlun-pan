package com.doubao.chanlun;

import android.content.Context;
import android.content.SharedPreferences;

public class Store {
    public static final String PRE = "chanlun";
    public static final String K_POOL = "pool";
    public static final String K_AUTO = "auto";
    public static final String K_INTERVAL = "interval";
    public static final String K_CACHE = "cache";
    public static final String K_LAST = "last";
    public static final String K_BUYSNAP = "buysnap";
    public static final String K_TD = "tdays";   // 交易日序列（新→旧，yyyymmdd），观察区算 D+n 用

    /** 比对上一轮买点快照：返回“从无到有”的票并写入本轮快照；首次生成不标记任何票 */
    public static java.util.HashSet<String> newBuys(Context c, org.json.JSONArray rows) {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        String old = prefs(c).getString(K_BUYSNAP, null);
        org.json.JSONObject oo = null;
        if (old != null) {
            try { oo = new org.json.JSONObject(old); } catch (Exception ignore) { }
        }
        org.json.JSONObject nb = new org.json.JSONObject();
        try {
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject o = rows.optJSONObject(i);
                if (o == null || o.has("err")) continue;
                String code = o.optString("code"), buy = o.optString("buy", "无");
                if (code.isEmpty()) continue;
                nb.put(code, buy);
                if (oo != null && !"无".equals(buy) && !buy.isEmpty()) {
                    String prev = oo.optString(code, "无");
                    if ("无".equals(prev) || prev.isEmpty()) out.add(code);
                }
            }
        } catch (Exception ignore) { }
        prefs(c).edit().putString(K_BUYSNAP, nb.toString()).apply();
        return out;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PRE, Context.MODE_PRIVATE);
    }

    public static String pool(Context c) {
        String p = prefs(c).getString(K_POOL, null);
        if (p == null || p.trim().isEmpty()) {
            p = "300118:hold:0:main\n301095:hold:0:main\n301013:hold:0:main\n000893:hold:0:watch\n002979:hold:0:watch\n600406:reduce:0:watch\n300855:observe:0:watch\n300047:observe:0:\n300613:observe:0:\n000796:observe:0:";
            prefs(c).edit().putString(K_POOL, p).apply();
        }
        return p;
    }

    public static void setPool(Context c, String v) { prefs(c).edit().putString(K_POOL, v).apply(); }

    static String norm(String code, String status, boolean pin, String g, String day, double price) {
        return code + ":" + status + ":" + (pin ? "1" : "0") + ":" + (g == null ? "" : g)
                + ":" + (day == null ? "" : day) + ":" + (price > 0 ? fmtP(price) : "0");
    }

    /** 价格固定两位，避免行里出现浮点尾巴 */
    static String fmtP(double v) { return String.format(java.util.Locale.US, "%.2f", v); }

    static double num0(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return 0; } }

    /** 分组：main 主线 / watch 观察 / board 打板 / 空 */
    public static String group(Context c, String code) {
        String[] p = find(c, code);
        return p == null ? "" : (p.length > 3 ? p[3] : "");
    }

    public static void setGroup(Context c, String code, String g) {
        String[] p = find(c, code);
        if (p == null) return;
        setLine(c, code, p[1], p[2], g);
    }

    static void setLine(Context ctx, String code, String status, String pin, String g) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        boolean hit = false;
        for (String ln : pool(ctx).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split(":");
            if (p[0].equals(code)) {
                lines.add(code + ":" + status + ":" + pin + ":" + (g == null ? "" : g)
                        + ":" + (p.length > 4 ? p[4] : "") + ":" + (p.length > 5 ? p[5] : "0"));
                hit = true;
            } else lines.add(ln);
        }
        if (!hit) lines.add(norm(code, status, "1".equals(pin), g, today8(), priceInCache(ctx, code)));
        setPool(ctx, join(lines));
    }

    /** 备注：每只一句自己的逻辑 */

    /** 扫描观察区：code|日期|名称|扫出价|买点|ZD|ZG|支撑|压力 */


    /** 上一次扫描的结果（JSON）+ 时间 + 判定口径，进选票页先看这个 */
    public static String lastScan(Context c) { return prefs(c).getString("scan_last", ""); }
    public static String lastScanTs(Context c) { return prefs(c).getString("scan_last_ts", ""); }
    public static String lastScanMeta(Context c) { return prefs(c).getString("scan_last_meta", ""); }
    public static void setLastScan(Context c, String json, String ts) {
        setLastScan(c, json, ts, "");
    }
    public static void setLastScan(Context c, String json, String ts, String meta) {
        prefs(c).edit().putString("scan_last", json).putString("scan_last_ts", ts)
                .putString("scan_last_meta", meta == null ? "" : meta).apply();
    }

    public static String scanPool(Context c) { return prefs(c).getString("scan_pool", ""); }

    public static final String K_BOARD = "board_cache";

    /** 11.4.0：全市场代码→板块名（board.json 整表）。与上面的 K_BOARD（code→"名|涨幅|时间戳"）不是一回事 */
    public static final String K_BKMAP = "board_map";

    public static org.json.JSONObject boards(Context c) {
        try { return new org.json.JSONObject(prefs(c).getString(K_BOARD, "{}")); }
        catch (Exception e) { return new org.json.JSONObject(); }
    }

    /** 板块缓存：code -> "板块名|涨幅|毫秒时间戳" */
    public static void setBoard(Context c, String code, String v) {
        org.json.JSONObject j = boards(c);
        try { j.put(code, v); } catch (Exception ignore) { }
        prefs(c).edit().putString(K_BOARD, j.toString()).apply();
    }

    public static void setScanPool(Context c, String v) { prefs(c).edit().putString("scan_pool", v).apply(); }

    /** 通用存取：给参数优化器/建议用（Float/String） */
    public static double dbl(Context c, String k, double d) {
        return (double) prefs(c).getFloat(k, (float) d);
    }

    public static void setDbl(Context c, String k, double v) {
        prefs(c).edit().putFloat(k, (float) v).apply();
    }

    public static String str(Context c, String k, String d) {
        String v = prefs(c).getString(k, d);
        return v == null ? d : v;
    }

    public static void setStr(Context c, String k, String v) {
        prefs(c).edit().putString(k, v).apply();
    }

    public static int scanCount(Context c) {
        String p = scanPool(c).trim();
        return p.isEmpty() ? 0 : p.split("\n").length;
    }

    public static void scanAdd(Context c, String code, String name, double price, String buy,
                               double zd, double zg, double sup, double res) {
        scanAdd(c, code, name, price, buy, zd, zg, sup, res, Fmt.now());
    }

    /** ts 用同一批扫描的时间，保证一次扫描存进来的票落在同一个批次里 */
    public static void scanAdd(Context c, String code, String name, double price, String buy,
                               double zd, double zg, double sup, double res, String ts) {
        scanAdd(c, code, name, price, buy, zd, zg, sup, res, ts, false);
    }

    /**
     * 10.3.0：auto=true 表示这条是扫描结果自动存进来的（第 10 段写 auto），
     * 观察区卡片据此标「·自动」，与手工存的区分。其余字段与手工保存完全一致。
     */
    public static void scanAdd(Context c, String code, String name, double price, String buy,
                               double zd, double zg, double sup, double res, String ts, boolean auto) {
        String t = ts == null || ts.length() < 10 ? Fmt.now() : ts;
        t = t.length() >= 16 ? t.substring(0, 16) : t.substring(0, 10);
        java.util.List<String> lines = new java.util.ArrayList<String>();
        for (String ln : scanPool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            if (ln.startsWith(code + "|")) continue;   // 同代码用新快照覆盖
            lines.add(ln);
        }
        lines.add(code + "|" + t + "|" + name + "|" + price + "|" + buy
                + "|" + zd + "|" + zg + "|" + sup + "|" + res + (auto ? "|auto" : ""));
        setScanPool(c, join(lines));
    }

    /** 后台刷新观察区时，把"当前"结构位写回行尾（第10/11/12段），扫出快照不动 */
    public static void scanUpdate(Context c, String code, double zd, double zg) {
        String hm = Fmt.now();
        hm = hm.length() >= 16 ? hm.substring(5, 16) : "";
        java.util.List<String> lines = new java.util.ArrayList<String>();
        String sp = scanPool(c);
        for (String ln : sp.split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            if (!ln.startsWith(code + "|")) { lines.add(ln); continue; }
            String[] p = ln.split("\\|", -1);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 9; i++) sb.append(i < p.length ? p[i] : "").append("|");
            sb.append(String.format("%.2f", zd)).append("|").append(String.format("%.2f", zg)).append("|").append(hm);
            lines.add(sb.toString());
        }
        setScanPool(c, join(lines));
    }

    /** 观察区每日状态历史：日期|现价|简写状态，最多 10 条 */
    public static String scanHist(Context c, String code) { return prefs(c).getString("sh_" + code, ""); }

    public static void scanHistAdd(Context c, String code, double price, String st) {
        prefs(c).edit().putString("sh_" + code, histMerged(scanHist(c, code), String.format("%.2f", price), st)).apply();
    }

    /** 10.7.29：合并一条当日轨迹（同一天只留最新一条，最多 10 天），不落盘 */
    public static String histMerged(String old, String price, String st) {
        String d = Fmt.now().substring(0, 10);
        java.util.List<String> lines = new java.util.ArrayList<String>();
        if (old != null) for (String ln : old.split("\n")) {
            ln = ln.trim();
            if (!ln.isEmpty()) lines.add(ln);
        }
        String line = d + "|" + price + "|" + st;
        if (!lines.isEmpty() && lines.get(lines.size() - 1).startsWith(d + "|")) lines.set(lines.size() - 1, line);
        else lines.add(line);
        while (lines.size() > 10) lines.remove(0);
        return join(lines);
    }

    /** 观察区一次渲染几十行，逐行 edit().apply() 就是几十次提交；这里合并成一笔 */
    public static void scanHistAddBatch(Context c, java.util.Map<String, String> merged) {
        if (merged == null || merged.isEmpty()) return;
        android.content.SharedPreferences.Editor e = prefs(c).edit();
        for (java.util.Map.Entry<String, String> en : merged.entrySet())
            e.putString("sh_" + en.getKey(), en.getValue());
        e.apply();
    }

    public static void scanRemove(Context c, String code) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        for (String ln : scanPool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            if (ln.startsWith(code + "|")) continue;
            lines.add(ln);
        }
        setScanPool(c, join(lines));
    }

    /** 10.3.0：观察区改成「按日期往回翻的存档」，不再 7 天/30 条就清。
     *  ①扫出超 120 个自然日自动归档；②总量上限 600 条，超出才移最旧。
     *  归档写 scan_arch（code|ts|name|扫价|末价|原因），最多 200 条，留给「结局回收」当原料。
     *  只动观察区，主池不受影响。返回 {超期移出, 超量移出}。 */
    static final int KEEP_DAYS = 120;
    static final int WATCH_MAX = 600;
    public static int[] scanHygiene(Context c) {
        java.util.Map<String, Double> px = new java.util.HashMap<String, Double>();
        try {
            org.json.JSONArray rows = new org.json.JSONObject(cache(c)).optJSONArray("rows");
            if (rows != null) for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject o = rows.getJSONObject(i);
                if (o.has("err")) continue;
                px.put(o.optString("code"), o.optDouble("price"));
            }
        } catch (Throwable ignore) { }
        String today = Fmt.now().substring(0, 10);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
        java.util.List<String[]> keep = new java.util.ArrayList<String[]>();
        java.util.List<String> arch = new java.util.ArrayList<String>();
        int old = 0, over = 0;
        for (String ln : scanPool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split("\\|", -1);
            if (p.length < 2) continue;
            long dd = -1;
            try { dd = (f.parse(today).getTime() - f.parse(p[1]).getTime()) / 86400000L; } catch (Exception ignore) { }
            if (dd > KEEP_DAYS) { old++; arch.add(archLine(p, px, "超期")); }
            else keep.add(p);
        }
        int MAX = WATCH_MAX;
        while (keep.size() > MAX) {
            int mi = 0;
            for (int i = 1; i < keep.size(); i++)
                if (keep.get(i)[1].compareTo(keep.get(mi)[1]) < 0) mi = i;
            arch.add(archLine(keep.remove(mi), px, "超量"));
            over++;
        }
        if (old + over > 0) {
            java.util.List<String> lines = new java.util.ArrayList<String>();
            for (String[] p : keep) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < p.length; i++) { if (i > 0) sb.append("|"); sb.append(p[i]); }
                lines.add(sb.toString());
            }
            setScanPool(c, join(lines));
            java.util.List<String> al = new java.util.ArrayList<String>();
            for (String ln : str(c, "scan_arch", "").split("\n")) {
                ln = ln.trim();
                if (!ln.isEmpty()) al.add(ln);
            }
            al.addAll(arch);
            while (al.size() > 200) al.remove(0);
            setStr(c, "scan_arch", join(al));
        }
        return new int[]{old, over};
    }

    static String archLine(String[] p, java.util.Map<String, Double> px, String why) {
        Double last = px.get(p[0]);
        return p[0] + "|" + p[1] + "|" + (p.length > 2 ? p[2] : "") + "|" + (p.length > 3 ? p[3] : "")
                + "|" + (last == null || last <= 0 ? "" : String.format("%.2f", last)) + "|" + why;
    }

    /** 清除超过 N 天的旧信号 */
    public static void scanPrune(Context c, int days) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        String today = Fmt.now().substring(0, 10);
        for (String ln : scanPool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split("\\|");
            if (p.length < 2) continue;
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
                long d = (f.parse(today).getTime() - f.parse(p[1]).getTime()) / 86400000L;
                if (d <= days) lines.add(ln);
            } catch (Exception ignore) { lines.add(ln); }
        }
        setScanPool(c, join(lines));
    }

    /** 观察票下破触发后是否自动移出观察区（默认开） */
    public static boolean scanAutoRemove(Context c) { return prefs(c).getBoolean("scan_auto_rm", true); }
    public static void setScanAutoRemove(Context c, boolean v) { prefs(c).edit().putBoolean("scan_auto_rm", v).apply(); }

    /** 扫描页记住上次的排序/筛选 */
    public static int scanSort(Context c) { return prefs(c).getInt("scan_sort", 0); }
    public static void setScanSort(Context c, int v) { prefs(c).edit().putInt("scan_sort", v).apply(); }
    public static int scanFilter(Context c) { return prefs(c).getInt("scan_filter", 0); }
    public static void setScanFilter(Context c, int v) { prefs(c).edit().putInt("scan_filter", v).apply(); }

    /** 盘前简报开关（默认开） */
    public static String marketCache(Context c) { return prefs(c).getString("mk_json", ""); }

    public static void setMarketCache(Context c, String v) { prefs(c).edit().putString("mk_json", v).apply(); }

    /** 9.3.1：最近一次「收盘定稿」的自然日（yyyy-MM-dd），一天只做一次 */
    public static String settledDay(Context c) { return prefs(c).getString("settled_day", ""); }

    public static void setSettledDay(Context c, String d) {
        prefs(c).edit().putString("settled_day", d == null ? "" : d).apply();
    }

    /** 9.3.2：日线落盘补齐到哪一天（yyyy-MM-dd）。全齐才记，没齐下一轮接着补 */
    public static String kSettledDay(Context c) { return prefs(c).getString("k_settled_day", ""); }

    public static void setKSettledDay(Context c, String d) {
        prefs(c).edit().putString("k_settled_day", d == null ? "" : d).apply();
    }

    public static boolean briefOn(Context c) { return prefs(c).getBoolean("brief_on", true); }

    public static void setBriefOn(Context c, boolean v) { prefs(c).edit().putBoolean("brief_on", v).apply(); }

    public static String note(Context c, String code) { return prefs(c).getString("note_" + code, ""); }

    public static void setNote(Context c, String code, String v) { prefs(c).edit().putString("note_" + code, v).apply(); }

    /** 池变动审计：记时间、动作、代码、以及调用方（类.方法:行号），最近 40 条，供排查“谁把票加进来了” */
    public static void poolAudit(Context c, String op, String code) {
        try {
            String src = "";
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            for (int i = 2; i < st.length; i++) {
                String cn = st[i].getClassName();
                String mn = st[i].getMethodName();
                if (cn.endsWith("Store")) continue;
                if ("poolAudit".equals(mn)) continue;
                src = cn.substring(cn.lastIndexOf('.') + 1) + "." + mn + ":" + st[i].getLineNumber();
                break;
            }
            String ts = Fmt.now();
            if (ts.length() > 16) ts = ts.substring(5, 16);
            String line = ts + " " + op + " " + code + (src.isEmpty() ? "" : "  ← " + src);
            java.util.List<String> rows = new java.util.ArrayList<String>();
            for (String x : prefs(c).getString("paudit", "").split("\\|\\|")) if (!x.trim().isEmpty()) rows.add(x);
            rows.add(0, line);
            while (rows.size() > 40) rows.remove(rows.size() - 1);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < rows.size(); i++) { if (i > 0) b.append("||"); b.append(rows.get(i)); }
            prefs(c).edit().putString("paudit", b.toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 池变动审计原文（每条之间用 || 分隔） */
    public static String poolAuditOf(Context c) { return prefs(c).getString("paudit", ""); }

    public static void clearPoolAudit(Context c) { prefs(c).edit().remove("paudit").apply(); }

    /** 增或改；已有则更新状态与固定位（保留在末尾顺序） */
    public static void upsert(Context c, String code, String status, boolean pin) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        boolean hit = false;
        for (String ln : pool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split(":");
            if (p[0].equals(code)) {
                lines.add(norm(code, status, pin || (p.length > 2 && "1".equals(p[2])),
                        p.length > 3 ? p[3] : "", p.length > 4 ? p[4] : "",
                        p.length > 5 ? num0(p[5]) : 0));
                hit = true;
            } else lines.add(ln);
        }
        if (!hit) lines.add(norm(code, status, pin, "", today8(), priceInCache(c, code)));
        setPool(c, join(lines));
        poolAudit(c, hit ? "改状态" : "入池", code);
    }

    public static void remove(Context c, String code) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        for (String ln : pool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            if (ln.split(":")[0].equals(code)) continue;
            lines.add(ln);
        }
        setPool(c, join(lines));
        poolAudit(c, "移出", code);
    }

    public static void cycle(Context c, String code) {
        String[] p = find(c, code);
        if (p == null) return;
        String st = p[1];
        String next = "hold".equals(st) ? "reduce" : "reduce".equals(st) ? "observe" : "observe".equals(st) ? "cleared" : "hold";
        upsert(c, code, next, "1".equals(p[2]));
    }

    /** 当前状态，不触发任何写入 */
    public static String state(Context c, String code) {
        String[] p = find(c, code);
        return p == null ? "" : p[1];
    }

    // ===== 8.25.0：持仓只有「有/没有」两态，起始日记在状态串里（h + yyyymmdd）=====
    // 旧值 hold/reduce 视为持仓、日期用入池日兜底；cleared/observe 为空仓。不改池文件格式。
    public static String holdSince(Context c, String code) {
        String[] p = find(c, code);
        if (p == null || p.length < 2) return "";
        String st = p[1];
        if (st.startsWith("h") && st.length() >= 2) {
            String d = st.substring(1);
            return d.length() == 8 ? d : "";
        }
        if ("hold".equals(st) || "reduce".equals(st)) return addDate(c, code);
        return "";
    }

    /** 9.10.5：持仓成本价。只存数字，不参与口径；池行用它算浮盈，详情页算距止损 */
    public static double holdCost(Context c, String code) {
        try { return Double.parseDouble(prefs(c).getString("hc_" + code, "")); } catch (Throwable t) { return 0; }
    }

    public static void setHoldCost(Context c, String code, double v) {
        if (v > 0) prefs(c).edit().putString("hc_" + code, String.valueOf(v)).apply();
        else prefs(c).edit().remove("hc_" + code).apply();
    }

    /** 9.10.7：仓位比例（百分数 25/50/75/100）。只记比例，不折算金额——没有总资金口径，折算就是编数 */
    public static int holdPos(Context c, String code) {
        return prefs(c).getInt("hp_" + code, 0);   // 0＝未设，按满仓看
    }

    public static void setHoldPos(Context c, String code, int p) {
        if (p > 0) prefs(c).edit().putInt("hp_" + code, p).apply();
        else prefs(c).edit().remove("hp_" + code).apply();
    }

    public static void setHold(Context c, String code, boolean on) {
        upsert(c, code, on ? "h" + today8() : "observe", pinned(c, code));
    }

    public static void togglePin(Context c, String code) {
        String[] p = find(c, code);
        if (p == null) return;
        setPin(c, code, !"1".equals(p[2]));   // 直接改写置顶位，upd 的“或”逻辑会吃掉取消操作
    }

    /** 显式设置置顶（能取消）。upd/upsert 只在置顶时合并，不能用于取消。 */
    public static void setPin(Context c, String code, boolean on) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        boolean hit = false;
        for (String ln : pool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split(":");
            if (p[0].equals(code)) {
                lines.add(norm(code, p.length > 1 ? p[1] : "observe", on, p.length > 3 ? p[3] : "",
                        p.length > 4 ? p[4] : "", p.length > 5 ? num0(p[5]) : 0));
                hit = true;
            } else lines.add(ln);
        }
        if (!hit) lines.add(norm(code, "observe", on, "", today8(), priceInCache(c, code)));
        setPool(c, join(lines));
    }

    public static String[] find(Context c, String code) {
        for (String ln : pool(c).split("\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split(":");
            if (p[0].equals(code)) return new String[]{p[0], p.length > 1 ? p[1] : "observe",
                    p.length > 2 ? p[2] : "0", p.length > 3 ? p[3] : "",
                    p.length > 4 ? p[4] : "", p.length > 5 ? p[5] : "0"};
        }
        return null;
    }

    public static boolean pinned(Context c, String code) {
        String[] p = find(c, code);
        return p != null && "1".equals(p[2]);
    }

    // ===== 观察区：入池日 / 入池价 / D+n =====
    public static String today8() { return Fmt.now().substring(0, 10).replace("-", ""); }

    /** 入池日 yyyymmdd；老记录（v7.27 之前）为空 */
    public static String addDate(Context c, String code) {
        String[] p = find(c, code);
        return p == null || p.length < 5 ? "" : p[4];
    }

    public static double addPrice(Context c, String code) {
        String[] p = find(c, code);
        return p == null || p.length < 6 ? 0 : num0(p[5]);
    }

    /** 从缓存快照取该票现价，作为入池基准价 */
    static double priceInCache(Context c, String code) {
        try {
            org.json.JSONObject j = new org.json.JSONObject(cache(c));
            org.json.JSONArray ra = j.optJSONArray("rows");
            if (ra == null) return 0;
            for (int i = 0; i < ra.length(); i++) {
                org.json.JSONObject o = ra.optJSONObject(i);
                if (o != null && code.equals(o.optString("code"))) return o.optDouble("price", 0);
            }
        } catch (Throwable ignore) { }
        return 0;
    }

    /** 交易日序列（新→旧，最多 130 个） */
    public static java.util.List<String> tdays(Context c) {
        java.util.List<String> l = new java.util.ArrayList<String>();
        for (String x : prefs(c).getString(K_TD, "").split(",")) if (!x.trim().isEmpty()) l.add(x.trim());
        return l;
    }

    /** 当天行情已更新才记一笔，避免周末/假期把 D+n 算多 */
    public static void touchTday(Context c) {
        try {
            String t = today8();
            String td = t.substring(0, 4) + "-" + t.substring(4, 6) + "-" + t.substring(6, 8);
            String up = new org.json.JSONObject(cache(c)).optString("updated", "");
            if (!up.startsWith(td)) return;
            java.util.List<String> l = tdays(c);
            if (!l.isEmpty() && l.get(0).equals(t)) return;
            l.remove(t);
            l.add(0, t);
            while (l.size() > 130) l.remove(l.size() - 1);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < l.size(); i++) { if (i > 0) b.append(","); b.append(l.get(i)); }
            setStr(c, K_TD, b.toString());
        } catch (Throwable ignore) { }
    }

    /** 入池第几个交易日：0=当天；无日期返回 -1 */
    public static int dn(Context c, String code) { return daysSince(c, addDate(c, code)); }

    /** 从某个 yyyymmdd 起第几个交易日（今天=0）；给持仓天数复用，口径与入池 D+n 完全一致 */
    public static int daysSince(Context c, String d) {
        if (d == null || d.length() != 8) return -1;
        String t = today8();
        if (d.equals(t)) return 0;
        java.util.List<String> l = tdays(c);
        int i = l.indexOf(t), j = l.indexOf(d);
        if (i >= 0 && j > i) return j - i;
        return wk(d, t);
    }

    /** 交易日序列不够长时的近似：数工作日 */
    static int wk(String a, String b) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd");
            java.util.Calendar x = java.util.Calendar.getInstance(), y = java.util.Calendar.getInstance();
            x.setTime(f.parse(a)); y.setTime(f.parse(b));
            int k = 0;
            while (x.before(y)) {
                x.add(java.util.Calendar.DAY_OF_MONTH, 1);
                int w = x.get(java.util.Calendar.DAY_OF_WEEK);
                if (w != 1 && w != 7) k++;
            }
            return k;
        } catch (Exception e) { return -1; }
    }

    /** 池变动记录里的 "MM-dd" → yyyymmdd（跨年按当前月份回退一年） */
    static String auditDate(String mmdd) {
        try {
            String[] p = mmdd.split("-");
            int mo = Integer.parseInt(p[0]), dy = Integer.parseInt(p[1]);
            java.util.Calendar c = java.util.Calendar.getInstance();
            int y = c.get(java.util.Calendar.YEAR);
            if (mo > c.get(java.util.Calendar.MONTH) + 1) y--;
            return String.format(java.util.Locale.US, "%04d%02d%02d", y, mo, dy);
        } catch (Exception e) { return ""; }
    }

    /** 当日评分快照里的价格（h_<code> 保留 20 日），用来补入池价 */
    public static double histPrice(Context c, String code, String ymd) {
        if (ymd == null || ymd.length() != 8) return 0;
        String dash = ymd.substring(0, 4) + "-" + ymd.substring(4, 6) + "-" + ymd.substring(6, 8);
        for (String x : prefs(c).getString("h_" + code, "").split("\\|")) {
            String[] p = x.split(",");
            if (p.length >= 3 && dash.equals(p[0])) return num0(p[2]);
        }
        return 0;
    }

    /** v7.27.1：老记录没有入池日时，从池变动记录（paudit）回填真实入池日与当日价 */
    public static void backfillAdd(Context c) {
        try {
            if (prefs(c).getBoolean("addbf", false)) return;
            java.util.HashMap<String, String> first = new java.util.HashMap<String, String>();
            for (String ln : prefs(c).getString("paudit", "").split("\\|\\|")) {
                ln = ln.trim();
                if (ln.isEmpty()) continue;
                String[] p = ln.split("\\s+");
                if (p.length < 4 || !"入池".equals(p[2])) continue;
                if (first.containsKey(p[3])) continue;      // 记录是新→旧，第一条即最近一次入池
                String d = auditDate(p[0]);
                if (d.length() == 8) first.put(p[3], d);
            }
            if (first.isEmpty()) return;
            java.util.List<String> lines = new java.util.ArrayList<String>();
            int filled = 0;
            for (String ln : pool(c).split("\n")) {
                ln = ln.trim();
                if (ln.isEmpty()) continue;
                String[] p = ln.split(":");
                if (p.length > 4 && !p[4].isEmpty()) { lines.add(ln); continue; }
                String d = first.get(p[0]);
                if (d == null) { lines.add(ln); continue; }
                double pv = p.length > 5 ? num0(p[5]) : 0;
                if (pv <= 0) pv = histPrice(c, p[0], d);
                lines.add(norm(p[0], p.length > 1 ? p[1] : "observe",
                        p.length > 2 && "1".equals(p[2]), p.length > 3 ? p[3] : "", d, pv));
                filled++;
            }
            if (filled > 0) setPool(c, join(lines));
            prefs(c).edit().putBoolean("addbf", true).apply();
        } catch (Throwable ignore) { }
    }

    /** 入池以来涨跌 %（无入池价返回 0） */
    public static double sinceAdd(Context c, String code, double price) {
        double ap = addPrice(c, code);
        return ap > 0 && price > 0 ? (price / ap - 1) * 100 : 0;
    }

    static String join(java.util.List<String> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) { if (i > 0) b.append("\n"); b.append(l.get(i)); }
        return b.toString();
    }

    /** 追加/更新当日评分快照，保留最近 20 个交易日；格式 date,score,price|... */
    public static void hist(Context c, String code, String date, int score, double price) {
        hist(c, code, date, score, price, 0);
    }

    public static void hist(Context c, String code, String date, int score, double price, double zd) {
        String k = "h_" + code;
        String cur = prefs(c).getString(k, "");
        java.util.List<String> rows = new java.util.ArrayList<String>();
        if (!cur.isEmpty()) {
            for (String x : cur.split("\\|")) if (!x.isEmpty()) rows.add(x);
        }
        String line = date + "," + score + "," + String.format("%.2f", price) + "," + String.format("%.2f", zd);
        if (!rows.isEmpty() && rows.get(rows.size() - 1).startsWith(date + ",")) rows.set(rows.size() - 1, line);
        else rows.add(line);
        while (rows.size() > 20) rows.remove(0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) { if (i > 0) b.append("|"); b.append(rows.get(i)); }
        prefs(c).edit().putString(k, b.toString()).apply();
    }

    /** 每日全池快照：date,avgScore,broke,ris,fall|... 保留 20 日 */
    public static void snap(Context c, String date, int avg, int broke, int ris, int fall) {
        String cur = prefs(c).getString("snap", "");
        java.util.List<String> rows = new java.util.ArrayList<String>();
        if (!cur.isEmpty()) for (String x : cur.split("\\|")) if (!x.isEmpty()) rows.add(x);
        String line = date + "," + avg + "," + broke + "," + ris + "," + fall;
        if (!rows.isEmpty() && rows.get(rows.size() - 1).startsWith(date + ",")) rows.set(rows.size() - 1, line);
        else rows.add(line);
        while (rows.size() > 20) rows.remove(0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) { if (i > 0) b.append("|"); b.append(rows.get(i)); }
        prefs(c).edit().putString("snap", b.toString()).apply();
    }

    public static String snapOf(Context c) { return prefs(c).getString("snap", ""); }

    public static String histOf(Context c, String code) { return prefs(c).getString("h_" + code, ""); }

    public static String names(Context c) { return prefs(c).getString("names", "{}"); }
    public static void setNames(Context c, String v) { prefs(c).edit().putString("names", v).apply(); }

    public static boolean auto(Context c) { return prefs(c).getBoolean(K_AUTO, false); }
    public static void setAuto(Context c, boolean v) { prefs(c).edit().putBoolean(K_AUTO, v).apply(); }

    /**
     * 9.9.0：诊断埋点。每次在详情页看到一次诊断，就把「日期|代码|标签|当时价」记一行。
     * 现在不做任何判断，只为 T+4 之后能回来对账——没有这份流水，命中率永远只是感觉。
     * 同一天同一只票只记一次（反复进出详情页不算新样本）。
     */
    public static void diagLog(Context c, String code, String tag, double px) {
        try {
            String day = Fmt.now().substring(0, 10).replace("-", "");
            String old = prefs(c).getString("dlog", "");
            if (old == null) old = "";
            String head = day + "|" + code + "|";
            if (old.contains(head)) return;
            StringBuilder b = new StringBuilder();
            b.append(head).append(tag == null ? "" : tag).append('|').append(fmtP(px)).append('\n').append(old);
            String s = b.toString();
            if (s.length() > 60000) s = s.substring(0, 60000);
            prefs(c).edit().putString("dlog", s).apply();
        } catch (Throwable ignore) { }
    }

    /** 9.10.14：一次解析出全池「上一非今日标签」。池行 60 只逐行扫 60KB 会卡，先建表再查 */
    public static java.util.Map<String, String> diagPrevMap(Context c) {
        java.util.Map<String, String> m = new java.util.HashMap<String, String>();
        try {
            String s = prefs(c).getString("dlog", "");
            if (s == null || s.isEmpty()) return m;
            String today = Fmt.now().substring(0, 10).replace("-", "");
            String[] lines = s.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String[] p = lines[i].split("\\|");
                if (p.length < 3) continue;
                if (today.equals(p[0])) continue;      // 头部最新，跳过今天的，取第一条历史
                if (!m.containsKey(p[1])) m.put(p[1], p[2]);
            }
        } catch (Throwable ignore) { }
        return m;
    }

    /** 9.10.10：变化提醒当天只推一次的标记 */
    public static String diagAlertDay(Context c) { return prefs(c).getString("dald", ""); }
    public static void setDiagAlertDay(Context c, String d) { prefs(c).edit().putString("dald", d).apply(); }

    /** 9.10.16：该票「上一次已知」的诊断标签。与日期无关——「变」指的是跟我上次看到的不一样，
     *  不是「跟昨天不一样」。原来按「非今天」取历史，装机头一天根本没有非今记录，标永远不出现。 */
    public static String lastSub(Context c, String code) {
        return prefs(c).getString("dsub_" + code, "");
    }
    public static void setLastSub(Context c, String code, String tag) {
        if (code == null || code.isEmpty()) return;
        prefs(c).edit().putString("dsub_" + code, tag == null ? "" : tag).apply();
    }

    /** 9.10.16：「变」要留到我真看过为止。深刷推进基线时打个待看标记，
     *  否则刷新一完基线就更新，标当场消失——等于白做。 */
    public static boolean changed(Context c, String code) { return prefs(c).getBoolean("dflag_" + code, false); }
    public static void markChanged(Context c, String code) { prefs(c).edit().putBoolean("dflag_" + code, true).apply(); }
    public static void clearChanged(Context c, String code) {
        if (prefs(c).getBoolean("dflag_" + code, false)) prefs(c).edit().remove("dflag_" + code).apply();
    }

    /** 9.10.1：该票最近一次「非今天」的诊断标签，用来显示变化；没有历史返回空串 */
    public static String diagPrevTag(Context c, String code) {
        try {
            String s = prefs(c).getString("dlog", "");
            if (s == null || s.isEmpty()) return "";
            String today = Fmt.now().substring(0, 10).replace("-", "");
            String[] lines = s.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String[] p = lines[i].split("\\|");
                if (p.length < 3) continue;
                if (!code.equals(p[1])) continue;
                if (today.equals(p[0])) continue;
                return p[2];
            }
        } catch (Throwable ignore) { }
        return "";
    }

    /** 9.10.1：埋点流水概况——条数、覆盖天数、按标签计数（只陈列，不做胜率） */
    public static String diagStat(Context c) {
        try {
            String s = prefs(c).getString("dlog", "");
            if (s == null || s.isEmpty()) return "还没有诊断流水";
            String[] lines = s.split("\n");
            java.util.LinkedHashMap<String, Integer> cnt = new java.util.LinkedHashMap<String, Integer>();
            String min = "99999999", max = "00000000";
            int n = 0;
            for (int i = 0; i < lines.length; i++) {
                String[] p = lines[i].split("\\|");
                if (p.length < 3 || p[0].length() < 8) continue;
                n++;
                if (p[0].compareTo(min) < 0) min = p[0];
                if (p[0].compareTo(max) > 0) max = p[0];
                String k = p[2].trim();
                Integer v = cnt.get(k);
                cnt.put(k, Integer.valueOf(v == null ? 1 : v.intValue() + 1));
            }
            StringBuilder b = new StringBuilder();
            b.append("流水 ").append(n).append(" 条，覆盖 ").append(min).append(" ~ ").append(max);
            java.util.Iterator<String> it = cnt.keySet().iterator();
            while (it.hasNext()) {
                String k = it.next();
                b.append("\n").append(k).append("：").append(cnt.get(k)).append(" 条");
            }
            return b.toString();
        } catch (Throwable e) { return "流水读取失败"; }
    }

    public static int interval(Context c) { return prefs(c).getInt(K_INTERVAL, 300); }
    public static void setInterval(Context c, int v) { prefs(c).edit().putInt(K_INTERVAL, v).apply(); }

    /** 8.12.0：两套口径各存一份本地缓存，切过去直接用自己那份，不用重算 20~40 秒 */
    public static String cacheKey(int bi) { return bi == 1 ? "cache_strict" : "cache_zigzag"; }

    public static String cache(Context c) {
        String s = prefs(c).getString(cacheKey(Data.BID), "");
        if (s != null && !s.isEmpty()) return s;
        // 一次性迁移：8.11.x 只有一个槽，口径对得上才认，对不上就当作没缓存（会重算一次）
        String old = prefs(c).getString(K_CACHE, "");
        if (old != null && !old.isEmpty()) {
            try {
                if (new org.json.JSONObject(old).optInt("bi", 0) == Data.BID) return old;
            } catch (Throwable ignore) { }
        }
        return "";
    }
    /**
     * 8.11.0：写缓存时盖一个口径戳。
     * 8.12.0：写入落到当前口径自己的槽里，两套互不覆盖；戳仍保留，防手改/迁移残留。
     */
    public static void setCache(Context c, String v) {
        synchronized (CACHE_LOCK) { setCacheLocked(c, v); }
    }

    /** 8.40.14：缓存的写入口统一收口。
     *  起因：深刷要跑 20~40 秒，它开头读到的 idx 是旧的，跑完整份 setCache 会把期间轻刷
     *  写进去的新点位盖回 --，中证2000 于是忽有忽无。这里给「读-改-写」加一把进程内的锁，
     *  写之前重读磁盘最新值，只改自己负责的字段。网络请求不要放进锁里，锁只保护读写这一段。*/
    static final Object CACHE_LOCK = new Object();

    public interface CacheEdit { void edit(org.json.JSONObject j) throws Exception; }

    /** 在锁内完成「读缓存 → 改 → 写回」；缓存为空返回 false */
    public static boolean editCache(Context c, CacheEdit e) {
        synchronized (CACHE_LOCK) {
            try {
                String s = cache(c);
                if (s == null || s.length() < 2) return false;
                org.json.JSONObject j = new org.json.JSONObject(s);
                e.edit(j);
                setCacheLocked(c, j.toString());
                return true;
            } catch (Throwable ignore) { return false; }
        }
    }

    /** 8.40.14：写缓存前把 idx 跟磁盘上的最新值合一次——
     *  本次取到的用本次，本次没取到的沿用磁盘真值（标 stale=1，页面据此说「沿用」而不是假装实时）。
     *  深刷再也不会把轻刷刚取到的点位盖掉。*/
    public static void setCacheKeepIdx(Context c, String v) {
        synchronized (CACHE_LOCK) {
            try {
                org.json.JSONObject nw = new org.json.JSONObject(v);
                org.json.JSONArray a = nw.optJSONArray("idx");
                org.json.JSONArray old = null;
                org.json.JSONObject oj = null;
                try {
                    String cs = cache(c);
                    if (cs != null && cs.length() > 2) {
                        oj = new org.json.JSONObject(cs);
                        old = oj.optJSONArray("idx");
                    }
                } catch (Throwable ignore) { }
                if (a != null && old != null && old.length() > 0) {
                    org.json.JSONArray m = new org.json.JSONArray();
                    for (int i = 0; i < a.length(); i++) {
                        org.json.JSONObject o = a.optJSONObject(i);
                        // stale=1 表示深刷这一格是沿用旧值，不算「本次取到」，仍要去磁盘找更新的
                        boolean good = o != null && o.optDouble("price") > 0
                                && o.optInt("stale", 0) != 1;
                        if (good) { try { o.remove("stale"); } catch (Throwable ignore) { } m.put(o); continue; }
                        org.json.JSONObject ov = o == null ? null
                                : Data.findIdx(old, o.optString("code", ""), Data.IDX);
                        if (ov != null && ov.optDouble("price") > 0) {
                            try { ov.put("stale", 1); } catch (Throwable ignore) { }
                            m.put(ov);
                            continue;
                        }
                        if (o != null) m.put(o);
                    }
                    nw.put("idx", m);
                }
                // 指数取数健康度由 tickIdx 维护，深刷这份新数据没带，别把它冲成 0
                if (oj != null) {
                    if (!nw.has("ifail")) nw.put("ifail", oj.optInt("ifail", 0));
                    if (!nw.has("iok")) nw.put("iok", oj.optString("iok", ""));
                }
                setCacheLocked(c, nw.toString());
            } catch (Throwable ignore) {
                setCacheLocked(c, v);
            }
        }
    }

    static void setCacheLocked(Context c, String v) {
        String body = v;
        int bi = Data.BID;
        try {
            org.json.JSONObject j = new org.json.JSONObject(v);
            // 8.19.4：戳按「行里实际用的口径」盖，不按保存那一刻的口径盖。
            // 扫描中途切口径时，以前会把这批 6% 的数标成「笔」写进 strict 槽，
            // 详情页于是拿 6% 的中枢/结构/胜率当笔口径展示（482%、7.00~7.66 就是这么来的）。
            org.json.JSONArray rs = j.optJSONArray("rows");
            if (rs != null && rs.length() > 0) {
                org.json.JSONObject r0 = rs.optJSONObject(0);
                if (r0 != null && r0.has("bi")) bi = r0.optInt("bi", bi);
            }
            j.put("bi", bi);
            body = j.toString();
        } catch (Throwable ignore) { }
        prefs(c).edit().putString(cacheKey(bi), body)
                .putLong(K_LAST, System.currentTimeMillis()).apply();
    }
    /** 当前口径缓存是哪套算的；槽空返回 -1（当作过期） */
    public static int cacheBi(Context c) {
        String s = cache(c);
        if (s == null || s.isEmpty()) return -1;
        try { return new org.json.JSONObject(s).optInt("bi", 0); } catch (Throwable e) { return -1; }
    }
    public static boolean cacheStale(Context c) { return cacheBi(c) != Data.BID; }
    /** 某套口径本地有没有可用的缓存（首页口径条显示「已算过」用） */
    public static boolean hasCache(Context c, int bi) {
        String s = prefs(c).getString(cacheKey(bi), "");
        if (s == null || s.isEmpty()) return false;
        try { return new org.json.JSONObject(s).optInt("bi", 0) == bi; } catch (Throwable e) { return false; }
    }
    public static long last(Context c) { return prefs(c).getLong(K_LAST, 0); }
}
