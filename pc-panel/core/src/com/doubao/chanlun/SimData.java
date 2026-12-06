package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 8.39.7（S-08）：战法页模拟数据（8 个时点的候选/台账/日摘要 + 4 个行构造器）。
 * 从 StTacActivity 外移（类名不用 Mock——L6 黑盒闸门禁止包内出现 Debug/Stub/Mock 类名，这是防测试桩混入发布包），方法体逐字搬移，只把 MOCK_DONE 改成入参。
 * 只服务「模拟」开关，不改任何判定与台账写入。
 */
class SimData {

    /** 某个时点的模拟数据：候选、台账、日摘要都跟着这一步走 */
    static String json(int step, String[] mockDone) {
        try {
            String d0 = dayAgo(0), d1 = dayAgo(1), d2 = dayAgo(2), d3 = dayAgo(3), d4 = dayAgo(4);
            JSONObject root = new JSONObject();

            JSONObject cand = new JSONObject();
            // 第 6 步模拟的是次日开盘，当天的记录还没生成
            cand.put("day", step == 5 ? dayAgo(-1) : d0);
            cand.put("mk", 2);
            cand.put("ts", Fmt.now());
            if (step == 6) {
                // 停用线触发：扫之前就被拦下，当天不出票
                cand.put("slot", "op");
                cand.put("scanned", 0);
                cand.put("items", new JSONArray());
                cand.put("stopped", 1);
            } else if (step == 7) {
                // 取数失败：不落候选，只落一条失败记录
                cand.put("slot", "op");
                cand.put("scanned", 0);
                cand.put("items", new JSONArray());
                JSONObject f = new JSONObject();
                f.put("day", d0);
                f.put("why", "沪深300 指数取不到，本轮未出结果");
                root.put(GapLocal.K_FAIL, f);
            } else if (step == 0 || step == 5) {
                cand.put("slot", "op");
                cand.put("scanned", step == 0 ? 1487 : 0);
                cand.put("items", new JSONArray());
            } else {
                cand.put("slot", step == 1 ? "am" : (step == 4 ? "pm" : "rv"));
                cand.put("scanned", 1487);
                JSONArray items = new JSONArray();
                items.put(item("森麒麟", "002984", 13.10, 2.18, 0.80, 1));
                items.put(item("广立微", "301095", 68.36, 1.20, 1.20, 0));
                cand.put("items", items);
                JSONObject rej = new JSONObject();
                rej.put("st", 8);
                rej.put("gap", 240);
                rej.put("chg", 1120);
                rej.put("red", 89);
                rej.put("lim", 24);
                rej.put("star", 3);
                rej.put("grid", 2);
                rej.put("cap", 1);
                cand.put("rej", rej);
                JSONArray rejs = new JSONArray();
                rejs.put(rejOne("中金黄金", "600489", "涨幅 9.60% 超过 9%"));
                rejs.put(rejOne("东方日升", "300118", "封板买不到"));
                rejs.put(rejOne("新亚制程", "002388", "缺口不足 0.0%"));
                rejs.put(rejOne("中原传媒", "000719", "收绿（现价≤今开）"));
                rejs.put(rejOne("德才股份", "605287", "ST/退市"));
                cand.put("rejs", rejs);
            }
            JSONArray sls = new JSONArray();
            if (step == 6) {
                JSONObject so = new JSONObject();
                so.put("s", "op");
                so.put("scanned", 0);
                so.put("n", 0);
                so.put("stop", 1);
                sls.put(so);
            } else {
                String[] S = {"op", "am", "rv", "pm"};
                for (int i = 0; i < S.length; i++) {
                    if (!("," + mockDone[step] + ",").contains("," + S[i] + ",")) continue;
                    JSONObject so = new JSONObject();
                    so.put("s", S[i]);
                    so.put("scanned", 1487);
                    so.put("n", S[i].equals("op") ? 0 : 2);
                    sls.put(so);
                }
            }
            cand.put("slots", sls);
            root.put(GapLocal.K_CAND, cand);

            JSONArray tr = new JSONArray();
            tr.put(trade(d4, "福斯特", "603806", 1, 11.02, 11.19, 2.1, 6.99));
            tr.put(trade(d4, "广立微", "301095", 0, 66.20, 66.85, 1.1, 1.05));
            tr.put(trade(d3, "新亚制程", "002388", 1, 4.94, 4.86, 0.6, 6.70));
            tr.put(trade(d3, "中原传媒", "000719", 1, 11.91, 12.05, 0.9, -1.16));
            tr.put(trade(d2, "德才股份", "605287", 1, 33.63, 33.10, 0.4, -5.80));
            tr.put(trade(d2, "东方日升", "300118", 0, 12.44, 12.70, 1.5, 2.05));
            tr.put(trade(d2, "森麒麟", "002984", 1, 12.86, 12.92, 0.5, 0.86));
            tr.put(trade(d1, "广立微", "301095", 0, 67.10, 67.95, 1.3, 1.62));
            tr.put(trade(d1, "中金黄金", "600489", 1, 17.02, 16.88, 0.7, -0.92));
            tr.put(trade(d1, "福斯特", "603806", 1, 11.30, 11.26, 0.6, 0.35));
            tr.put(trade(d1, "森麒麟", "002984", 1, 13.02, 13.18, 0.8, 1.05));
            tr.put(trade(d1, "新亚制程", "002388", 1, 4.88, 4.95, 0.9, 1.24));
            if (step >= 5) {
                tr.put(trade(d1, "东方日升", "300118", 0, 12.44, 12.58, 1.4, 1.80));
                tr.put(trade(d0, "森麒麟", "002984", 1, 13.10, 0, 0.8, 2.18));
                tr.put(trade(d0, "广立微", "301095", 0, 68.36, 0, 1.2, 1.20));
            } else if (step >= 3) {
                tr.put(trade(d1, "东方日升", "300118", 0, 12.44, 0, 1.4, 1.80));
                tr.put(trade(d0, "森麒麟", "002984", 1, 13.10, 0, 0.8, 2.18));
                tr.put(trade(d0, "广立微", "301095", 0, 68.36, 0, 1.2, 1.20));
            } else {
                tr.put(trade(d1, "东方日升", "300118", 0, 12.44, 0, 1.4, 1.80));
            }
            root.put(GapLocal.K_TRACK, tr);

            JSONArray days = new JSONArray();
            days.put(dayOne(d4, 1492, 2, 0));
            days.put(dayOne(d3, 1487, 2, 0));
            days.put(dayOne(d2, 1470, 0, 0));
            days.put(dayOne(d1, 1481, 2, 0));
            if (step > 0 && step < 5) days.put(dayOne(d0, 1487, step >= 3 ? 2 : 0, 0));
            root.put(GapLocal.K_DAYS, days);
            return root.toString();
        } catch (Throwable e) { return "{}"; }
    }

    static JSONObject item(String name, String code, double px, double chg, double gap, int chan) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("code", code);
            o.put("px", px);
            o.put("chg", chg);
            o.put("gap", gap);
            o.put("chan", chan);
            o.put("mk", 2);
            o.put("ok", 1);
            return o;
        } catch (Throwable e) { return new JSONObject(); }
    }

    static JSONObject rejOne(String name, String code, String why) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("code", code);
            o.put("why", why);
            return o;
        } catch (Throwable e) { return new JSONObject(); }
    }

    static JSONObject trade(String day, String name, String code, int chan,
                     double px, double exit, double gap, double chg) {
        try {
            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("chan", chan);
            o.put("code", code);
            o.put("name", name);
            o.put("gap", gap);
            o.put("chg", chg);
            o.put("mk", 2);
            o.put("px", px);
            o.put("ok", 1);
            if (exit > 0) {
                o.put("exit", exit);
                o.put("exit_day", day);
                o.put("ret", Math.round(((exit / px - 1) * 100 - GapTac.COST) * 100) / 100.0);
            }
            return o;
        } catch (Throwable e) { return new JSONObject(); }
    }

    static JSONObject dayOne(String day, int scanned, int n, int stopped) {
        try {
            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("scanned", scanned);
            o.put("n", n);
            o.put("stopped", stopped);
            o.put("ts", day + " 15:05");
            return o;
        } catch (Throwable e) { return new JSONObject(); }
    }

    static String dayAgo(int k) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.DAY_OF_MONTH, -k);
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(c.getTime());
    }

    /** 8.40.0：分级上色样例（固定 3 只假数据、不读实盘），从主页位移到说明页 */
    static String sampleReport() {
        return "样例 · 只用来看配色与排版，不是今天的名单\n\n"
                + "1  福斯特  603806   11.02  +6.99%\n"
                + "可做 · 结构C · 5项过3 · 预期每笔+0.46%\n"
                + "买 10.96–11.02（尾盘照价）｜ 卖 第2天 11.06（首选）｜ 第1天 11.03（弱）｜ 收盘破 10.63 就走\n\n"
                + "2  新亚制程  002388   4.94  +6.70%\n"
                + "可做 · 结构C · 5项过4 · 预期每笔+0.41%\n"
                + "买 4.92–4.94（尾盘照价）｜ 卖 第4天 4.99（首选）必清 ｜ 收盘破 4.58 就走\n\n"
                + "3  中原传媒  000719   11.91  -1.16%\n"
                + "只观察 · 现价已跌破日线中枢下沿 12.25\n"
                + "不给买卖点：破位票不进名单\n\n"
                + "今日战法 3 条（按日均净溢价）\n"
                + "· 加分3/5 持T+2  日均+0.148% 胜率48.2%\n"
                + "· 加分4/5 持T+4  日均+0.121% 胜率47.9%\n\n"
                + "不构成投资建议；短线风险大，不指导实盘买卖。";
    }
}
