package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;

/**
 * 11.11.0：龙虎榜席位（assets/lhb.json，产线 tools/gen_lhb.py 生成）。
 *
 * 判的是「席位」，不是「人」。这一条必须钉住，否则整个功能就变成猜身份：
 *   机构专用 / 沪股通专用 / 深股通专用 是交易所给的席位名，属事实；
 *   其余营业部统一记「游」，是「游资/大户」的合并口径——单看名字分不出是谁，不硬分；
 *   散户没有专用席位，私募用机构专用就归机构，两者都判不出来，本版不做。
 *
 * 口径与产线必须一致（改一处等于改两处，请同步）：
 *   金额单位万元；neg 表示净卖出。买侧与卖侧分开聚合，不再相加（东财同一席位两边都会列，
 *   产线已按「名+席位码+买额+卖额」去重，否则一笔钱会被算两次）。
 *   top1 = 买侧单席位最大净买 / 买侧合计，>= 0.5 说明这笔钱基本是一家在出。
 *   prob = 买侧净买额加权的「该席位历史买后 3 日上涨概率」，是席位的历史表现，不是本票的胜率。
 *
 * 只读包内文件，不联网。数据是 T 日盘后发布的，界面必须标日期，不能让人当实时。
 */
public final class Lhb {

    public static final class S {
        public String n = "";   // 席位短名
        public String k = "";   // 机 / 北 / 游
        public double v;        // 净额（万元）
    }

    public static final class F {
        public String nm = "", why = "";
        public double chg, net, amt;
        public double org, north, brk;          // 买侧：机构 / 北向 / 营业部 净额（万元）
        public double orgs, norths, brks;       // 卖侧
        public int orgn, northn, brkn;          // 买侧席位数
        public double top1 = -1;                // 买侧单席占比，-1 = 不可算
        public double prob = Double.NaN;        // 买侧加权 3 日胜率（%）
        public int lb = -1;                     // 11.13.0 连板高度（含当日连续涨停天数），-1 = 无日线
        public double m20 = Double.NaN;         // 11.14.1 收盘相对 MA20 的偏离（%），NaN = 不足 20 根日线
        public ArrayList<S> b = new ArrayList<S>(), s = new ArrayList<S>();
    }

    static boolean ok = false;
    static String date = "";
    static int n = 0;
    static final HashMap<String, F> M = new HashMap<String, F>();

    public static boolean ok() { return ok; }
    public static String date() { return date; }
    public static int n() { return n; }

    /** 11.11.1：列表页要遍历，按代码字典序返回（稳定顺序，页面自己再排） */
    public static java.util.ArrayList<String> codes() {
        java.util.ArrayList<String> a = new java.util.ArrayList<String>(M.keySet());
        java.util.Collections.sort(a);
        return a;
    }

    public static F of(String code) {
        return code == null ? null : M.get(code);
    }

    static long fmtime = 0;

    /**
     * T-77：当日扫描优先，没有才用包内那份。
     * 按 mtime 判断要不要重读 —— 服务常驻，扫完一轮不重启就能看见新日期。
     */
    public static boolean load(Context c) {
        java.nio.file.Path f = LhbScan.latest();
        if (f != null) {
            long m = f.toFile().lastModified();
            if (m != fmtime) {
                try {
                    if (parse(new String(java.nio.file.Files.readAllBytes(f),
                            java.nio.charset.StandardCharsets.UTF_8))) {
                        fmtime = m;
                        return true;
                    }
                } catch (Throwable e) {
                    System.err.println("LHB 读当日扫描失败: " + e);
                }
            } else if (ok) {
                return true;
            }
        }
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetTxt(c, "lhb.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        return parse(s);
    }

    static boolean parse(String s) {
        try {
            JSONObject j = new JSONObject(s);
            date = j.optString("date", "");
            n = j.optInt("n", 0);
            M.clear();
            JSONObject st = j.optJSONObject("stocks");
            Iterator<String> it = st == null ? null : st.keys();
            while (it != null && it.hasNext()) {
                String code = it.next();
                JSONObject o = st.optJSONObject(code);
                if (o == null) continue;
                F f = new F();
                f.nm = o.optString("nm", "");
                f.why = o.optString("why", "");
                f.chg = o.optDouble("chg", 0);
                f.net = o.optDouble("net", 0);
                f.amt = o.optDouble("amt", 0);
                f.org = o.optDouble("org", 0);
                f.north = o.optDouble("north", 0);
                f.brk = o.optDouble("brk", 0);
                f.orgs = o.optDouble("orgs", 0);
                f.norths = o.optDouble("norths", 0);
                f.brks = o.optDouble("brks", 0);
                f.orgn = o.optInt("orgn", 0);
                f.northn = o.optInt("northn", 0);
                f.brkn = o.optInt("brkn", 0);
                f.top1 = o.has("top1") ? o.optDouble("top1", -1) : -1;
                if (o.has("prob") && !o.isNull("prob")) f.prob = o.optDouble("prob", Double.NaN);
                f.lb = o.optInt("lb", -1);
                if (o.has("m20") && !o.isNull("m20")) f.m20 = o.optDouble("m20", Double.NaN);
                seat(o.optJSONArray("b"), f.b);
                seat(o.optJSONArray("s"), f.s);
                M.put(code, f);
            }
            ok = !M.isEmpty();
            return ok;
        } catch (Throwable t) {
            ok = false;
            return false;
        }
    }

    static void seat(JSONArray a, ArrayList<S> to) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            JSONArray r = a.optJSONArray(i);
            if (r == null || r.length() < 3) continue;
            S x = new S();
            x.n = r.optString(0, "");
            x.k = r.optString(1, "游");
            x.v = r.optDouble(2, 0);
            to.add(x);
        }
    }

    /** 「游资主导 · 机构分歧 · 单席占 61%」——每段都有出处，不写笼统评语 */
    public static String verdict(F f) {
        if (f == null) return "";
        StringBuilder sb = new StringBuilder();
        double bo = f.org, bn = f.north, bb = f.brk;
        if (bo == 0 && bn == 0 && bb == 0) return "买侧无净买入席位";
        if (bb >= bo && bb >= bn) sb.append("游资主导");
        else if (bn >= bo) sb.append("北向主导");
        else sb.append("机构主导");
        // 机构一边买一边卖，净额就小了 —— 这叫分歧，不叫机构没参与
        if (f.orgn > 0 && f.orgs < 0 && Math.abs(bo + f.orgs) < Math.abs(bo) * 0.6 + 1000) {
            sb.append(" · 机构分歧");
        }
        if (bn + f.norths < 0) sb.append(" · 北向减仓");
        if (f.top1 >= 0.5) sb.append(" · 单席占 ").append(Num.pct(f.top1 * 100, 0));
        return sb.toString();
    }

    /** 席位性质的中文，页面上 `游` 太窄，明细行用这个词 */
    public static String kName(String k) {
        if ("机".equals(k)) return "机构";
        if ("北".equals(k)) return "北向";
        return "游资/大户";
    }
}
