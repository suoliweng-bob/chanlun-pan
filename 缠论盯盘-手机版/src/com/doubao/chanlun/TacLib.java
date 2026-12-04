package com.doubao.chanlun;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 8.42.0：战法库对象化。
 *
 * 原来战法在界面上只是一个整体版本号（「TAC-xxx｜过门 N 条」），用户既看不见库里有哪几条，
 * 也没法只跟其中一条。这里把 tactics 表的每一条解析成对象（市场档 × 加分档 × 次日条件 × 持有期），
 * 并提供逐条启停——启停状态存 prefs（记「停用」的 key，默认全开，这样新表新增的战法自动是开着的）。
 *
 * 注意：这里的 avg / wr / n / pay / perday 全部来自 tactics.json 的 passed 行，
 * 不补算、不估算；表里没有的字段（例如近一年单独一列）在界面上一律标「表内无」，不出假数。
 */
public class TacLib {

    static final String K_PICK = "tac_pick";            // 标准笔：槽位指针 mkt|b=key，分号分隔
    static final String K_PICKS = "tac_pick_strict";    // 严格笔：独立一份，互不覆盖
    static final String OFF = "off";                    // 该槽显式不用战法（唯一"不用"表达）

    /** 一条战法。字段与 tactics.json 的 passed[] 一一对应 */
    public static class Row {
        public int mkt;
        public int blo, bhi;
        public int oo;          // 次日低开上限，-1 = 无此条件
        public int hold;        // 持有 T+N
        public int n;           // 样本笔数
        public double perday;   // 平均每天出手笔数
        public double avg;      // 笔均净收益 %
        public double wr;       // 胜率 %
        public double pay;      // 盈亏比
        public double dt;       // 8.43.0：日级 t（证据强度，<1 要点明"证据弱"）
        public double avg1y;    // 8.43.0：近一年笔均净收益 %
        public String key;
        public String name;
        public boolean on;      // 8.43.0：是否本档当前主战法（不是"启用/停用"，只是"是不是主力"）
        public boolean isBest;  // 8.43.0：本档综合分最高
    }

    public static String keyOf(int mkt, int blo, int bhi, int oo, int hold) {
        return mkt + "|" + blo + "|" + bhi + "|" + oo + "|" + hold;
    }

    static String pickKey(Context c) {
        return PickLocal.isStrict() ? K_PICKS : K_PICK;
    }

    /** 槽位指针表：键 "mkt|b"，值 战法 key 或 "off" */
    public static java.util.HashMap<String, String> picks(Context c) {
        java.util.HashMap<String, String> m = new java.util.HashMap<String, String>();
        try {
            String v = Store.prefs(c).getString(pickKey(c), "");
            if (v == null || v.trim().isEmpty()) return m;
            for (String x : v.split(";")) {
                if (x == null || x.trim().isEmpty()) continue;
                int i = x.indexOf('=');
                if (i <= 0) continue;
                m.put(x.substring(0, i).trim(), x.substring(i + 1).trim());
            }
        } catch (Throwable ignore) { }
        return m;
    }

    /** 把某个 (市场档, b) 槽指到某条战法；key 传 null 或 "off" = 这档先不做 */
    public static void setPick(Context c, int mkt, int b, String key) {
        try {
            java.util.HashMap<String, String> m = picks(c);
            String k = mkt + "|" + b;
            if (key == null || key.isEmpty() || OFF.equals(key)) m.put(k, OFF);
            else m.put(k, key);
            StringBuilder sb = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : m.entrySet()) {
                if (sb.length() > 0) sb.append(";");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            Store.prefs(c).edit().putString(pickKey(c), sb.toString()).apply();
        } catch (Throwable ignore) { }
    }

    /** 恢复默认：清掉所有手动指针，回到"每槽综合分最高" */
    public static void resetPicks(Context c) {
        try {
            Store.prefs(c).edit().remove(pickKey(c)).apply();
        } catch (Throwable ignore) { }
    }

    static double score(Row r) {
        // 8.43.0：综合分 = 全历史笔均与近一年笔均各半。历史证明方向，近一年证明现在还管用。
        return 0.5 * r.avg + 0.5 * r.avg1y;
    }

    /** 默认主力：覆盖该 b 的行里综合分最高，同分取样本多 */
    static Row defaultPick(List<Row> rows, int mkt, int b) {
        Row best = null;
        double bs = -1e18;
        for (Row r : rows) {
            if (r.mkt != mkt || r.blo > b || r.bhi < b) continue;
            double sc = score(r);
            if (best == null || sc > bs + 1e-9
                    || (Math.abs(sc - bs) <= 1e-9 && r.n > best.n)) {
                bs = sc;
                best = r;
            }
        }
        return best;
    }

    /** 某槽当前实际指向的 key（null = 这档不做） */
    static String slotKey(java.util.Map<String, String> picks, List<Row> rows, int mkt, int b) {
        String v = picks.get(mkt + "|" + b);
        if (v != null) return OFF.equals(v) ? null : v;
        Row r = defaultPick(rows, mkt, b);
        return r == null ? null : r.key;
    }

    /** 某槽当前指向的行，找不到返回 null */
    public static Row pick(Context c, int mkt, int b) {
        List<Row> rows = list(c);
        String k = slotKey(picks(c), rows, mkt, b);
        if (k == null) return null;
        for (Row r : rows) if (k.equals(r.key)) return r;
        return null;
    }

    /** 列表：按 市场档 → 加分下限 → 持有期 排序，读不到的字段留默认值 */
    public static List<Row> list(Context c) {
        List<Row> out = new ArrayList<Row>();
        String body = PickLocal.tacBody(c);
        if (body == null || body.isEmpty()) return out;
        for (String s : body.split(";")) {
            if (s == null) continue;
            String[] p = s.split(",");
            if (p.length < 10) continue;
            try {
                Row r = new Row();
                r.mkt = (int) num(p[0]);
                r.blo = (int) num(p[1]);
                r.bhi = (int) num(p[2]);
                r.oo = (int) num(p[3]);
                r.hold = (int) num(p[4]);
                r.perday = num(p[5]);
                r.avg = num(p[6]);
                r.wr = num(p[7]);
                r.pay = num(p[8]);
                r.n = (int) num(p[9]);
                r.dt = p.length > 10 ? num(p[10]) : 0;      // 8.43.0
                r.avg1y = p.length > 11 ? num(p[11]) : 0;   // 8.43.0
                r.key = keyOf(r.mkt, r.blo, r.bhi, r.oo, r.hold);
                r.name = PickLocal.tacName(r.mkt, r.blo, r.bhi, r.oo, r.hold);
                out.add(r);
            } catch (Throwable ignore) { }
        }
        // 市场档优先（跌→涨按 0..2），同档按加分下限、再按持有期
        java.util.Collections.sort(out, new java.util.Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                if (a.mkt != b.mkt) return a.mkt - b.mkt;
                if (a.blo != b.blo) return a.blo - b.blo;
                if (a.hold != b.hold) return a.hold - b.hold;
                return a.bhi - b.bhi;
            }
        });

        // 8.43.0：15 个槽（3 档 × 5 个 b 段）各有一个"当前主战法"。没有启用/停用二态，
        // 只有"这一档现在跟哪条"。isBest 是默认解（综合分最高），on 是当前解。
        java.util.HashMap<String, String> picks = picks(c);
        HashSet<String> main = new HashSet<String>(), best = new HashSet<String>();
        for (int mk = 0; mk <= 2; mk++) {
            for (int b = 0; b <= 4; b++) {
                String k = slotKey(picks, out, mk, b);
                if (k != null) main.add(k);
                Row d = defaultPick(out, mk, b);
                if (d != null) best.add(d.key);
            }
        }
        for (Row r : out) {
            r.on = main.contains(r.key);
            r.isBest = best.contains(r.key);
        }
        return out;
    }

    /** 有主的槽数（3 市场档 × 5 个 b 段，最多 15） */
    public static int countOn(Context c) {
        List<Row> rows = list(c);
        java.util.HashMap<String, String> pk = picks(c);
        int n = 0;
        for (int mk = 0; mk <= 2; mk++)
            for (int b = 0; b <= 4; b++)
                if (slotKey(pk, rows, mk, b) != null) n++;
        return n;
    }

    /** 15 个槽全都没配时，今天不可能出票——调用方据此给明确提示，而不是显示一排 0 */
    public static boolean anyOn(Context c) {
        return countOn(c) > 0;
    }

    static double num(String s) {
        try { return Double.parseDouble(s.trim()); } catch (Throwable e) { return 0; }
    }
}
