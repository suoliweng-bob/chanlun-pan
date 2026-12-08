package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 扫描召回（8.35.0 重写）：股票清单与 π 候选随 APK 内置（assets/scan_cand.json），
 * 实时价走腾讯批量（qt.gtimg.cn，60 只一组），不再依赖东财 clist / 新浪列表。
 *
 * 漏斗：内置 π 候选（按 π 降序）→ 腾讯批量实时价 → 实时硬过滤（保持 π 降序）
 *      → 取 π 头部 DEEP_MAX 只做日线深度结构（手机算力/时间约束，召回 KPI 仍由完整候选集承担）。
 *
 * 返回与旧 AutoCand.pool 同构，scan() 后续 kline/硬剔/打分流程不用改：
 *   {code, name, price, chg%, turn, ind, 描述, amount(元)}
 */
public class Universe {

    static final int CHUNK = 60;
    static final int DEEP_MAX = 60;          // 进入逐只日线深度分析的上限（按 π 降序取头部）
    static final double PRICE_LO = 3, PRICE_HI = 150;
    static final double CH_LO = -3, CH_HI = 5.5;
    static final double TURN_LO = 1, TURN_HI = 30;
    static final double MIN_AMT_YI = 0.5;
    // 被规则刷掉的样例，每条原因最多留这么多只：800 只全留会把 cand.json 从十几 KB
    // 撑到 50KB+，而看的人要的是"哪条规则刷掉多少人"，不是逐只 676 行。
    static final int EX_LIMIT = 15;

    // 本次漏斗各层数量，供页面状态文字如实展示
    public static int lastBase = 0, lastLive = 0, lastDeep = 0, lastCut = 0;
    /** 硬过滤淘汰明细：[{k:原因, n:只数, ex:[[code,name,"关键数值"],…]}]，按只数降序 */
    public static JSONArray lastDrop = new JSONArray();
    /** 名额截断名单：[[code,name,"π","成交亿"],…]，这些票没被任何规则否定，只是 π 排不进前 60 */
    public static JSONArray lastCutList = new JSONArray();

    static class Base {
        String code, name;
        double pi;
    }

    static List<String[]> pool(Context ctx) throws Exception {
        lastBase = lastLive = lastDeep = lastCut = 0;
        lastDrop = new JSONArray();
        lastCutList = new JSONArray();
        Map<String, Integer> dropCnt = new LinkedHashMap<String, Integer>();
        Map<String, List<String[]>> dropEx = new LinkedHashMap<String, List<String[]>>();
        String txt = WrSync.assetTxt(ctx, "scan_cand.json");
        if (txt == null) throw new RuntimeException("scan_cand.json 缺失");
        JSONObject j = new JSONObject(txt);
        JSONArray arr = j.optJSONArray("cand");
        if (arr == null || arr.length() == 0) throw new RuntimeException("候选为空");
        List<Base> base = new ArrayList<Base>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Base c = new Base();
            c.code = o.optString("code");
            c.name = o.optString("name");
            c.pi = o.optDouble("pi", 0);
            base.add(c);
        }
        lastBase = base.size();

        // 腾讯批量行情：60 只一组，GBK 解码，字段位置与 ScanPool 已验证的口径一致
        Map<String, String[]> quotes = new HashMap<String, String[]>();
        for (int s = 0; s < base.size(); s += CHUNK) {
            StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
            int e = Math.min(s + CHUNK, base.size());
            for (int i = s; i < e; i++) {
                if (i > s) u.append(",");
                u.append(Data.mkt(base.get(i).code)).append(base.get(i).code);
            }
            String t = Data.http(u.toString(), null, "GBK");
            for (String line : t.split(";")) {
                line = line.trim();
                if (!line.startsWith("v_")) continue;
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                if (f.length > 49) quotes.put(line.substring(2, eq), f);
            }
        }

        // 实时硬过滤（价/涨幅/换手/成交额/量比）；base 已按 π 降序，过滤后顺序不变
        List<String[]> out = new ArrayList<String[]>();
        for (Base c : base) {
            String[] f = quotes.get(Data.mkt(c.code) + c.code);
            if (f == null) {
                note(dropCnt, dropEx, "取不到实时行情", new String[]{c.code, c.name, "腾讯批量未返回"});
                continue;
            }
            // 8.40.15：除权除息日（XD/DR/XR）一律不选。除权当天价格机械下移 3~10%，
            // 会被 ampPos 判成「超跌」再加 0.20 分，属于系统性假信号，不是概率问题。
            String rn = f.length > 1 && f[1] != null ? f[1].trim() : "";
            double px = Fmt.num(f[3]);
            double ch = Fmt.num(f[32]);
            double turn = Fmt.num(f[38]);
            double amtWan = Fmt.num(f[37]);       // 成交额，单位万元
            double vr = Fmt.num(f[49]);           // 量比
            // 一只票可能同时踩好几条，只记先命中的那条——否则 1 只票会在三个原因里各算一次，
            // 计数加起来会超过"少掉的总只数"，页面自己对不上账。
            String[] smp = new String[]{c.code, c.name,
                    Fmt.fmt(px, 2) + " · " + Fmt.fmt(ch, 2) + "% · 换手 " + Fmt.fmt(turn, 2)
                            + "% · 量比 " + Fmt.fmt(vr, 2) + " · 成交 " + Fmt.fmt(amtWan / 1e4, 2) + "亿"};
            if (rn.contains("XD") || rn.contains("DR") || rn.contains("XR")) {
                note(dropCnt, dropEx, "除权除息日（XD/DR/XR）", smp); continue;
            }
            if (px < PRICE_LO) { note(dropCnt, dropEx, "价太低（<" + Fmt.fmt(PRICE_LO, 0) + " 元）", smp); continue; }
            if (px > PRICE_HI) { note(dropCnt, dropEx, "价太高（>" + Fmt.fmt(PRICE_HI, 0) + " 元）", smp); continue; }
            if (ch < CH_LO) { note(dropCnt, dropEx, "跌太多（<" + Fmt.fmt(CH_LO, 1) + "%）", smp); continue; }
            if (ch > CH_HI) { note(dropCnt, dropEx, "涨太多（>" + Fmt.fmt(CH_HI, 1) + "%）", smp); continue; }
            if (turn < TURN_LO) { note(dropCnt, dropEx, "换手太低（<" + Fmt.fmt(TURN_LO, 0) + "%）", smp); continue; }
            if (turn > TURN_HI) { note(dropCnt, dropEx, "换手太高（>" + Fmt.fmt(TURN_HI, 0) + "%）", smp); continue; }
            if (amtWan < MIN_AMT_YI * 1e4) { note(dropCnt, dropEx, "成交太薄（<" + Fmt.fmt(MIN_AMT_YI, 1) + " 亿）", smp); continue; }
            if (vr < 1) { note(dropCnt, dropEx, "缩量（量比 <1）", smp); continue; }
            double amt = amtWan * 1e4;
            String desc = "成交 " + Fmt.fmt(amt / 1e8, 2) + "亿 · 量比 " + Fmt.fmt(vr, 1)
                    + " · π " + Fmt.fmt(c.pi, 0) + "%";
            out.add(new String[]{c.code, c.name, f[3], f[32], f[38], "", desc, String.valueOf(amt),
                    f.length > 33 ? f[33] : "", f.length > 34 ? f[34] : "", String.valueOf(c.pi)});
        }
        lastLive = out.size();
        if (out.isEmpty()) throw new RuntimeException("实时过滤后无候选");
        // 取 π 头部 DEEP_MAX 只进入逐只日线深度分析；完整候选集仍在包内，召回 KPI 不受影响
        if (out.size() > DEEP_MAX) {
            for (int i = DEEP_MAX; i < out.size(); i++) {
                String[] x = out.get(i);
                JSONArray e = new JSONArray();
                e.put(x[0]);
                e.put(x[1]);
                e.put(Fmt.fmt(Fmt.num(x.length > 10 ? x[10] : "0"), 0));
                e.put(Fmt.fmt(Fmt.num(x[7]) / 1e8, 2));
                lastCutList.put(e);
            }
            lastCut = lastCutList.length();
            out = new ArrayList<String[]>(out.subList(0, DEEP_MAX));
        }
        lastDeep = out.size();
        lastDrop = dropJson(dropCnt, dropEx);
        return out;
    }

    /** 记一条淘汰：计数 +1，样例留前 EX_LIMIT 只 */
    private static void note(Map<String, Integer> cnt, Map<String, List<String[]>> ex, String k, String[] s) {
        Integer c = cnt.get(k);
        cnt.put(k, c == null ? 1 : c + 1);
        List<String[]> l = ex.get(k);
        if (l == null) { l = new ArrayList<String[]>(); ex.put(k, l); }
        if (l.size() < EX_LIMIT) l.add(s);
    }

    /** 淘汰明细按只数降序出，页面上第一眼看到的就是最狠的那条规则 */
    private static JSONArray dropJson(Map<String, Integer> cnt, Map<String, List<String[]>> ex) {
        JSONArray out = new JSONArray();
        List<String> ks = new ArrayList<String>(cnt.keySet());
        final Map<String, Integer> cf = cnt;
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            public int compare(String a, String b) { return cf.get(b) - cf.get(a); }
        });
        for (String k : ks) {
            JSONObject o = new JSONObject();
            o.put("k", k);
            o.put("n", cnt.get(k));
            JSONArray ea = new JSONArray();
            List<String[]> l = ex.get(k);
            if (l != null) {
                for (String[] s : l) {
                    JSONArray a = new JSONArray();
                    a.put(s[0]);
                    a.put(s[1]);
                    a.put(s[2]);
                    ea.put(a);
                }
            }
            o.put("ex", ea);
            out.put(o);
        }
        return out;
    }
}
