package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 结局回收（第 3 层）：观察区归档出来的票，用日线回算「T+1 涨没涨、4 日内最高多少」，
 * 统计扫出来的真实命中率，反推加分门槛该收紧还是放宽。
 * 只出建议，必须点「采用」才改 opt_bonus_min —— 自动学习但人工确认。
 *
 * 归档行格式：code|ts|name|扫出价|移出时价|超期或超量[|T+1收益%|4日最高%]
 */
public class ScanLearn {
    static final String K_ARCH = "scan_arch";
    static final String K_STAT = "learn_stat";          // 最近一次统计（JSON，给界面显示）
    static final String K_SUGL = "opt_sug_learn";       // 学习建议（与市场温度建议分开存）
    static final String K_ACL = "opt_act_learn";
    static final int MIN_N = 15;                        // 满 15 条才给建议

    /** 后台跑：补算未算的样本，然后统计并生成建议 */
    public static void run(Context c) {
        try {
            List<String> lines = archLines(c);
            if (lines.isEmpty()) { stat(c, lines); return; }
            boolean changed = false;
            int budget = 8;                                     // 每次最多补算 8 条，避免一口气打 200 个请求被限流
            for (int i = 0; i < lines.size() && budget > 0; i++) {
                String[] p = lines.get(i).split("\\|", -1);
                if (p.length < 6) continue;
                if (p.length >= 7 && !p[6].isEmpty()) continue;       // 算过了
                double[] r = rr(p[0], p[1], p[3]);
                if (r == null) continue;                              // 未到期/取不到，下次再算
                lines.set(i, lines.get(i) + "|" + f1(r[0]) + "|" + f1(r[1]));
                changed = true;
                budget--;
            }
            if (changed) Store.setStr(c, K_ARCH, join(lines));
            stat(c, lines);
        } catch (Throwable ignore) { }
    }

    /** 已回收样本的一句话（给观察区/设置页显示，没有样本返回 ""） */
    public static String line(Context c) {
        try {
            JSONObject o = new JSONObject(Store.str(c, K_STAT, "{}"));
            int n = o.optInt("n", 0);
            if (n == 0) return "";
            return String.format("已回收 %d 条：T+1 命中 %s ｜ T+1 平均 %s ｜ 4 日内最高平均 %s",
                    n, pct(o.optDouble("p1", 0)), pm(o.optDouble("avg", 0)), pm(o.optDouble("best", 0)));
        } catch (Throwable e) { return ""; }
    }

    /** T+1 收益率 + 4 日内最高收益率（%），未到期返回 null */
    static double[] rr(String code, String ts, String entryS) {
        double entry = num(entryS);
        if (entry <= 0) return null;
        try {
            String t = Data.http("https://d.10jqka.com.cn/v6/line/hs_" + code + "/01/last.js",
                    "https://stockpage.10jqka.com.cn/", "UTF-8");
            int a = t.indexOf('{'), b = t.lastIndexOf('}');
            if (a < 0 || b <= a) return null;
            String data = new JSONObject(t.substring(a, b + 1)).optString("data");
            if (data.isEmpty()) return null;
            String[] bar = data.split(";");
            String day = ts.length() >= 10 ? ts.substring(0, 10).replace("-", "") : "";
            int idx = -1;
            for (int i = 0; i < bar.length; i++) {
                String[] f = bar[i].split(",");
                if (f.length < 5 || f[0].isEmpty()) continue;
                if (f[0].equals(day)) { idx = i; break; }
            }
            if (idx < 0 || idx + 1 >= bar.length) return null;        // 还没有下一个交易日
            int cnt = Math.min(4, bar.length - 1 - idx);
            double c1 = 0, best = 0;
            for (int k = 0; k < cnt; k++) {
                String[] f = bar[idx + 1 + k].split(",");
                if (f.length < 5) return null;
                double cl = num(f[4]);
                if (cl <= 0) return null;
                double r = (cl / entry - 1) * 100;
                if (k == 0) c1 = r;
                if (r > best) best = r;
            }
            return new double[]{c1, best};
        } catch (Throwable e) {
            return null;
        }
    }

    /** 统计 + 出建议（人工确认后才生效） */
    static void stat(Context c, List<String> lines) {
        int n = 0, win = 0, oldN = 0, oldWin = 0;
        double sum = 0, best = 0;
        for (String ln : lines) {
            String[] p = ln.split("\\|", -1);
            if (p.length < 7 || p[6].trim().isEmpty()) continue;
            double r1 = num(p[6]);
            n++;
            sum += r1;
            if (p.length >= 8 && !p[7].trim().isEmpty()) best += num(p[7]);
            if (r1 > 0) win++;
            if ("超期".equals(p[5])) { oldN++; if (r1 > 0) oldWin++; }
        }
        JSONObject st = new JSONObject();
        try {
            st.put("d", Opt.today());
            st.put("n", n);
            if (n > 0) {
                st.put("p1", round(win * 1.0 / n));
                st.put("avg", round(sum / n));
                st.put("best", round(best / n));
                st.put("oldN", oldN);
                st.put("oldP1", oldN > 0 ? round(oldWin * 1.0 / oldN) : 0);
            }
            Store.setStr(c, K_STAT, st.toString());
            if (n < MIN_N) return;
            // 今天已有未处理的学习建议就别重算（免得一进一出数字跳）
            try {
                JSONObject old = new JSONObject(Store.str(c, K_SUGL, "{}"));
                if (Opt.today().equals(old.optString("date"))
                        && Store.str(c, K_ACL, "").isEmpty()) return;
            } catch (Throwable ignore) { }

            double p1 = win * 1.0 / n;
            int curB = Opt.bonusMin(c), target = 0;
            String why = "";
            if (p1 < 0.45 && curB < 3) {
                target = 3;
                why = String.format("回收 %d 条样本，T+1 上涨 %s（平均 %s），命中率偏低 → 建议加分门槛从 %d 提到 3，宁缺勿滥",
                        n, pct(p1), pm(sum / n), curB);
            } else if (p1 >= 0.55 && curB > 1) {
                target = 1;
                why = String.format("回收 %d 条样本，T+1 上涨 %s（平均 %s），命中率不错 → 建议加分门槛从 %d 降到 1，多放一些票进来",
                        n, pct(p1), pm(sum / n), curB);
            } else {
                return;   // 中间区间：维持现状，不打扰
            }
            JSONObject s = new JSONObject();
            s.put("date", Opt.today());
            s.put("kind", "learn");
            s.put("tag", "回收学习");
            s.put("from", curB);
            s.put("bonus", target);
            s.put("n", n);
            s.put("p1", round(p1));
            s.put("why", why);
            Store.setStr(c, K_SUGL, s.toString());
            Store.setStr(c, K_ACL, "");
        } catch (Throwable ignore) { }
    }

    static List<String> archLines(Context c) {
        List<String> out = new ArrayList<String>();
        for (String ln : Store.str(c, K_ARCH, "").split("\n")) {
            ln = ln.trim();
            if (!ln.isEmpty()) out.add(ln);
        }
        return out;
    }

    static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append("\n"); sb.append(l.get(i)); }
        return sb.toString();
    }

    static double num(String s) {
        try { return Double.parseDouble(s.trim()); } catch (Exception e) { return 0; }
    }

    static double round(double v) { return Math.round(v * 100) / 100.0; }

    static String f1(double v) { return String.format("%.1f", v); }

    static String pct(double v) { return String.format("%.0f%%", v * 100); }

    static String pm(double v) { return String.format("%s%.1f%%", v >= 0 ? "+" : "", v); }
}
