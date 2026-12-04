package com.doubao.chanlun;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 单元测试（JVM 直跑，无需 Android）
 *
 * 覆盖真正可测的纯逻辑单元：四态状态机 StateTac、档位闸门 GateB、过门表 TableTop、
 * 战法库 TacTable、股性参考 BaseStat、配色 Palette、龙头族 DragonTac、缺口族 GapTac。
 *
 * 不覆盖：任何依赖 Android SDK 的类（Data / Activity / WrSync / ModelPick 的
 * SharedPreferences 部分），它们由白盒静态检查、契约测试与端到端链路测试覆盖。
 *
 * 运行：bash tests/suite/run_java_unit.sh
 */
public class TestMain {

    static int pass = 0, fail = 0;
    static List<String> fails = new ArrayList<String>();

    static void ok(String name, boolean cond) {
        if (cond) { pass++; System.out.println("PASS " + name); }
        else { fail++; fails.add(name); System.out.println("FAIL " + name); }
    }

    static void eq(String name, Object a, Object b) {
        ok(name + "（期望 " + b + "，实际 " + a + "）", a == null ? b == null : a.equals(b));
    }

    public static void main(String[] a) {
        stateTac();
        gateB();
        tableTop();
        tacTable();
        baseStat();
        palette();
        dragonTac();
        gapTac();
        rankFeatureJson();
        prune();
        System.out.println();
        System.out.println("JVM 单元测试：PASS " + pass + " / FAIL " + fail);
        if (fail > 0) {
            for (String s : fails) System.out.println("  未过：" + s);
            System.exit(1);
        }
    }

    // ---------------- StateTac：四态分档边界 ----------------
    static void stateTac() {
        eq("空数据按最保守（低波）处理", StateTac.state(null), StateTac.LO);
        eq("长度不足按最保守处理", StateTac.state(new int[]{0, 0, 999}), StateTac.LO);

        // 主升：20日 > +3%（300bp）且 60日 > +5%（500bp）
        eq("主升边界 301/501", StateTac.state(new int[]{0, 0, 301, 0, 0, 0, 501}), StateTac.UP);
        ok("301/500 不算主升（60日差 1bp）", StateTac.state(new int[]{0, 0, 301, 0, 0, 0, 500}) != StateTac.UP);
        ok("300/501 不算主升（20日差 1bp）", StateTac.state(new int[]{0, 0, 300, 0, 0, 0, 501}) != StateTac.UP);
        // 主跌：20日 < -3% 且 60日 < -5%
        eq("主跌边界 -301/-501", StateTac.state(new int[]{0, 0, -301, 0, 0, 0, -501}), StateTac.DN);
        ok("-300 不算主跌", StateTac.state(new int[]{0, 0, -300, 0, 0, 0, -501}) != StateTac.DN);
        // 中间区按 20 日波动分位 50 切高低波
        eq("中间区 vp>50 → 高波", StateTac.state(new int[]{0, 0, 10, 51, 0, 0, 10}), StateTac.HI);
        eq("中间区 vp=50 → 低波", StateTac.state(new int[]{0, 0, 10, 50, 0, 0, 10}), StateTac.LO);
        eq("缺 m60 时按 0 处理（不误判主升主跌）", StateTac.state(new int[]{0, 0, 400, 51, 0}), StateTac.HI);

        ok("低波态只观察", StateTac.obs(StateTac.LO) && !StateTac.obs(StateTac.UP));
        ok("高波态可执行", StateTac.exec(StateTac.HI) && StateTac.exec(StateTac.UP));
        ok("主跌态不可执行", !StateTac.exec(StateTac.DN) && !StateTac.exec(StateTac.LO));

        Set<String> names = new HashSet<String>();
        for (int i = 0; i < 4; i++) {
            names.add(StateTac.name(i));
            ok("状态 " + i + " 有横幅", StateTac.banner(i) != null && StateTac.banner(i).length() > 10);
            ok("状态 " + i + " 有今日结论", StateTac.today(i) != null && StateTac.today(i).length() > 10);
        }
        eq("四态名字唯一", names.size(), 4);
        eq("未知状态名", StateTac.name(9), "未知");

        Set<String> banners = new HashSet<String>();
        Set<String> todays = new HashSet<String>();
        for (int i = 0; i < 4; i++) { banners.add(StateTac.banner(i)); todays.add(StateTac.today(i)); }
        eq("四态横幅各不相同", banners.size(), 4);
        eq("四态今日结论各不相同", todays.size(), 4);
        ok("唯一显著格子标注首板封死", StateTac.onlySig().contains("首板封死"));
    }

    // ---------------- GateB：档位闸门 ----------------
    static void gateB() {
        eq("越界态返回 null", GateB.of(-1, 0), null);
        eq("越界态返回 null（4）", GateB.of(4, 0), null);
        eq("越界加分档返回 null", GateB.of(0, 6), null);
        ok("合法格有数据", GateB.of(0, 0) != null && GateB.of(3, 5) != null);
        eq("表长度 = 4 态 × 6 档", GateB.R.length, 24);

        int agree = 0;
        for (int st = 0; st < 4; st++) {
            for (int b = 0; b < 6; b++) {
                int[] r = GateB.of(st, b);
                boolean exp = r[0] > 0 && r[1] >= 10;
                if (GateB.weak(st, b) == exp) agree++;
            }
        }
        eq("weak 判定与原始表逐格一致", agree, 24);
        ok("非法格 why 给降级说明", GateB.why(9, 0).contains("无样本"));
        ok("合法格 why 带 t 值", GateB.why(0, 3).contains("t "));
        ok("briefS 是紧凑写法", GateB.briefS(0, 3).startsWith("t"));
        eq("非法格 brief 写无样本", GateB.brief(0, 6), "无样本");
        ok("brief 带日数与日级", GateB.brief(0, 3).contains("日级") && GateB.brief(0, 3).contains("日"));
    }

    // ---------------- TableTop：全表过门 4 条 ----------------
    static void tableTop() {
        eq("过门条数", TableTop.R.length, 4);
        boolean cols = true;
        for (String[] r : TableTop.R) { if (r.length != 7) cols = false; if (r[6] == null || r[6].isEmpty()) cols = false; }
        ok("每条 7 列且都有结论", cols);
        ok("族名带板块分隔", TableTop.R[0][0].contains("·"));
        String txt = TableTop.txt();
        ok("说明含 4 条编号", txt.contains("1.") && txt.contains("2.") && txt.contains("3.") && txt.contains("4."));
        ok("说明点出笔级与日级两个口径", txt.contains("笔 ") && txt.contains("日级 "));
        ok("第 1 条标注买不到", TableTop.R[0][6].contains("买不到"));
        ok("第 4 条标注已关", TableTop.R[3][6].contains("已关"));
    }

    // ---------------- TacTable：内置战法表结构 ----------------
    static void tacTable() {
        ok("表版本非空", TacTable.VER != null && TacTable.VER.startsWith("TAC-"));
        ok("样本量合理", TacTable.SAMP > 1000000);
        String[] rows = TacTable.T.split(";");
        ok("表非空", rows.length >= 100);

        boolean ten = true, num = true, sorted = true, sane = true, legal = true;
        double last = Double.MAX_VALUE;
        for (String row : rows) {
            String[] p = row.split(",");
            if (p.length != 10) { ten = false; continue; }
            try {
                int mkt = Integer.parseInt(p[0]), blo = Integer.parseInt(p[1]), bhi = Integer.parseInt(p[2]);
                int oo = Integer.parseInt(p[3]), hold = Integer.parseInt(p[4]);
                double per = Double.parseDouble(p[5]), avg = Double.parseDouble(p[6]);
                double wr = Double.parseDouble(p[7]), pay = Double.parseDouble(p[8]);
                int n = Integer.parseInt(p[9]);
                if (mkt < 0 || mkt > 3 || oo < -1 || oo > 1 || hold < 1 || hold > 4 || blo > bhi) legal = false;
                if (wr <= 0 || wr > 100 || pay <= 0 || n <= 0) sane = false;
                if (per > last + 1e-9) sorted = false;
                last = per;
            } catch (Exception e) { num = false; }
        }
        ok("每行 10 字段", ten);
        ok("字段全部可解析", num);
        ok("按单日收益降序排列", sorted);
        ok("胜率/赔率/样本量在合理区间", sane);
        ok("mkt/oo/hold/blo-bhi 取值合法", legal);
    }

    // ---------------- BaseStat：股性参考行 ----------------
    static void baseStat() {
        eq("统计截止日 8 位", BaseStat.AS_OF.length(), 8);
        ok("样本量达出数门槛（≥30）", BaseStat.N >= 30);
        String s = BaseStat.line();
        ok("参考行非空", s != null && s.length() > 10);
        ok("参考行写 T+2 口径", s.contains("T+2"));
        ok("参考行带胜率", s.contains("胜率"));
        ok("参考行为参考口径而非建议", s.contains("【参考】"));
        ok("日期格式化为 MM-DD", s.contains(monthDay()));
    }

    static String monthDay() {
        return BaseStat.AS_OF.substring(4, 6) + "-" + BaseStat.AS_OF.substring(6);
    }

    // ---------------- Palette：配色唯一来源 ----------------
    static void palette() {
        int[] cols = {Palette.TXT1, Palette.TXT2, Palette.TXT3, Palette.TXT4, Palette.TXT5,
                Palette.CODE, Palette.KEY, Palette.STOP, Palette.WARN, Palette.UP, Palette.DOWN};
        boolean alpha = true;
        for (int c : cols) { if ((c >>> 24) != 0xFF) alpha = false; }
        ok("颜色全部不透明", alpha);
        Set<Integer> uniq = new HashSet<Integer>();
        for (int c : cols) uniq.add(c);
        eq("11 个语义色互不重复", uniq.size(), 11);
        ok("涨为红（红分量大于绿）", red(Palette.UP) > green(Palette.UP));
        ok("跌为绿（绿分量大于红）", green(Palette.DOWN) > red(Palette.DOWN));
        ok("一级文字最亮", lum(Palette.TXT1) > lum(Palette.TXT2));
        ok("注脚比正文暗", lum(Palette.TXT5) < lum(Palette.TXT2));
        ok("动作色与涨跌色分开（金≠涨红）", Palette.KEY != Palette.UP);
    }

    static int red(int c) { return (c >> 16) & 0xFF; }
    static int green(int c) { return (c >> 8) & 0xFF; }
    static int lum(int c) { return (red(c) * 299 + green(c) * 587 + ((c) & 0xFF) * 114) / 1000; }

    // ---------------- DragonTac：龙头族冻结参数 ----------------
    static void dragonTac() {
        // 11.0.0：jvm 副本此前停在 11-28 版（三族、TOTAL_CAP=4），与线上 12-03 版不一致，
        // 单测一直在测旧参数。本次同步后按线上实际断言。
        eq("四族（含未归族）", DragonTac.NAME.length, 4);
        eq("族名唯一", new HashSet<String>(Arrays.asList(DragonTac.NAME)).size(), 4);
        eq("合计上限 3 只", DragonTac.TOTAL_CAP, 3);
        eq("名额 首阴1/断板2/低开0", DragonTac.CAP[0] + "," + DragonTac.CAP[1] + "," + DragonTac.CAP[2], "1,2,0");
        eq("强涨关闭线 +5%（11.1.0 hot_scan walk-forward）", DragonTac.HOT, 5.0);
        eq("成本口径 0.15%", DragonTac.COST, 0.15);
        boolean rl = true;
        for (String r : DragonTac.RULE) if (r == null || r.isEmpty()) rl = false;
        ok("四族各有一条可读规则", rl);
        for (int i = 0; i < 3; i++) {
            String s = DragonTac.line(i);
            ok("族 " + DragonTac.NAME[i] + " 说明含净/胜/赔/n", s.contains("净 ") && s.contains("胜 ") && s.contains("n="));
        }
        spaceTop();
        costDual();
        tradability();
        baseExpTest();
    }

    // ---------------- 11.0.2：可成交性 ----------------
    static void tradability() {
        ok("开盘=涨停 → 买不到", DragonTac.unbuyable(11.00, 11.00));
        ok("开盘贴在涨停上（差 <0.001）→ 买不到", DragonTac.unbuyable(10.9995, 11.00));
        ok("开盘低于涨停一分 → 可买", !DragonTac.unbuyable(10.99, 11.00));
        ok("取不到涨停价（0）→ 不误判", !DragonTac.unbuyable(11.00, 0));
        ok("开盘 0（停牌/无数据）→ 不误判", !DragonTac.unbuyable(0, 11.00));
    }

    // ---------------- 11.2.0：回测基线（baseExp） ----------------
    static void baseExpTest() {
        eq("断板·空间板 → 1.80", DragonTac.baseExp(DragonTac.BROKEN, 1, 1), 1.80);
        eq("断板·非空间板 → 0.79", DragonTac.baseExp(DragonTac.BROKEN, 0, 1), 0.79);
        ok("断板·识别未启用 → 无对照", Double.isNaN(DragonTac.baseExp(DragonTac.BROKEN, 0, 0)));
        eq("首阴 → 0.85", DragonTac.baseExp(DragonTac.SHOU, 0, 0), 0.85);
        eq("低开 → 1.50", DragonTac.baseExp(DragonTac.LOWOPEN, 0, 0), 1.50);
        ok("未归族 → 无对照", Double.isNaN(DragonTac.baseExp(DragonTac.UNFAM, 0, 1)));
    }

    // ---------------- 11.0.1：成本双档 ----------------
    static void costDual() {
        eq("真实成本 0.40%", DragonTac.COST_REAL, 0.40);
        eq("两档差额 0.25pp", DragonTac.COST_GAP, 0.25);
        ok("0.15 口径 +1.80 → 真实 +1.55", Math.abs(DragonTac.retReal(1.80) - 1.55) < 1e-9);
        ok("0.15 口径 +0.20 → 真实转负", DragonTac.retReal(0.20) < 0);
        ok("真实口径不改变已存 ret（只做换算，不落第二份数据）",
                Math.abs(DragonTac.retReal(1.0) - (1.0 - DragonTac.COST_GAP)) < 1e-9);
    }

    // ---------------- 11.0.0：空间板排序键 ----------------
    static void spaceTop() {
        ok("空间板开关默认开", DragonTac.TOP_ON);
        eq("top 提权门槛 4 板", DragonTac.TOP_MIN_H, 4);

        // 1. 4 板空间板 应排在 5 板跟随之前（top 只在高位当首键的核心意图）
        ok("4板空间板 先于 5板跟随",
                DragonTac.rankBroken(1, 4, 1.0, 0, 5, 2.0) < 0);
        // 2. 3 板空间板 不应越过 4 板跟随（3 板无独立样本，不提权）
        ok("3板空间板 不越 4板跟随",
                DragonTac.rankBroken(1, 3, 1.0, 0, 4, 2.0) > 0);
        // 3. 同高度同涨幅 等价（排序稳定，不抖动）
        eq("同高度同涨幅等价", DragonTac.rankBroken(0, 5, 2.0, 0, 5, 2.0), 0);
        // 4. 同为空间板时仍按高度、再按涨幅
        ok("同为空间板比高度", DragonTac.rankBroken(1, 6, 0.0, 1, 5, 5.0) < 0);
        ok("同高度比涨幅（涨得多在前）", DragonTac.rankBroken(1, 5, 3.0, 1, 5, 1.0) < 0);
        // 5. top=0（识别未启用）时退化为 h → ch
        ok("top=0 退化为高度优先", DragonTac.rankBroken(0, 5, 1.0, 0, 4, 9.0) < 0);
        ok("top=0 同高度按涨幅", DragonTac.rankBroken(0, 5, 1.0, 0, 5, 2.0) > 0);
        // 6. 回测基线常量（页面并排对照用）
        ok("空间板回测笔均为正且高于非空间板", DragonTac.EXP_TOP > DragonTac.EXP_TOP_NON && DragonTac.EXP_TOP_NON > 0);
    }

    // ---------------- GapTac：缺口族 ----------------
    static void gapTac() {
        eq("创业板归口", GapTac.chOf("300001"), 0);
        eq("主板归口", GapTac.chOf("600000"), 1);
        eq("科创板当前不参与", GapTac.chOf("688001"), -1);
        eq("空代码按主板处理", GapTac.chOf(null), 1);
        ok("频段下限为正（缺口至少 0.1%）", GapTac.GAP_MIN >= 0.1);
        ok("涨幅上限低于涨停（9%）", GapTac.CHG_HI <= 9.0);
        ok("合计只数不超过 4", GapTac.TOTAL <= 4);
        ok("每通道上限不超过合计", GapTac.PER_CH <= GapTac.TOTAL);

        boolean openSane = true;
        for (int ch = 0; ch <= 1; ch++) {
            for (int mk = 0; mk <= 3; mk++) {
                String why = GapTac.whyClosed(ch, mk);
                if (why == null || !why.contains("不开")) openSane = false;
                String line = GapTac.line(ch, mk);
                if (line == null || !line.contains("日级") || !line.contains("笔级")) openSane = false;
            }
        }
        ok("8 个格子说明完整（日级+笔级）", openSane);
        eq("越界态一律不开", GapTac.open(0, 9), false);
        Data.MKTC = null;
        eq("无行情时按最低波保守判定", GapTac.mkt5(), StateTac.LO);
    }

    // ---------------- RankFeatureJson：决策快照序列化黄金用例 ----------------
    static void rankFeatureJson() {
        eq("快照 schema 固定", RankFeatureJson.SCHEMA, "rank_features_v1");
        eq("NaN 不写非法 JSON 数字", RankFeatureJson.num(Double.NaN), "null");
        eq("正无穷不写非法 JSON 数字", RankFeatureJson.num(Double.POSITIVE_INFINITY), "null");
        eq("负无穷不写非法 JSON 数字", RankFeatureJson.num(Double.NEGATIVE_INFINITY), "null");
        eq("负零归一", RankFeatureJson.num(-0.0), "0");
        eq("缺失不填 0", RankFeatureJson.num(Double.NaN).equals("0"), false);
        eq("数值使用点号且不受 Locale 影响", RankFeatureJson.num(12.5), "12.5");
        eq("中文字符串保留", RankFeatureJson.quote("测试"), "\"测试\"");
        eq("引号和反斜杠转义", RankFeatureJson.quote("a\"b\\c"), "\"a\\\"b\\\\c\"");
        eq("换行转义", RankFeatureJson.quote("a\nb"), "\"a\\nb\"");
        eq("null 字符串不是空串", RankFeatureJson.quote(null), "null");
    }

    // ---------------- Prune：台账清理判据（P2-10） ----------------
    static void prune() {
        eq("日期转月（带横线）", Prune.monthOf("2026-12-03"), "202612");
        eq("日期转月（带斜线）", Prune.monthOf("2026/12/03"), "202612");
        eq("日期转月（纯数字）", Prune.monthOf("20261203"), "202612");
        eq("只给到月也能认", Prune.monthOf("202612"), "202612");
        eq("空日期认不出", Prune.monthOf(""), "");
        eq("脏日期认不出（不当成 2026 年）", Prune.monthOf("abcd-12-03"), "");
        ok("上月早于下限", Prune.older("202607", "202608"));
        ok("同月不算过期", !Prune.older("202608", "202608"));
        ok("下月不算过期", !Prune.older("202609", "202608"));
        ok("月份长度不对按过期", Prune.older("2026", "202608"));
        ok("单票键最近日期早于下限→删", Prune.hitOlder("6|2026-05-02|2026-07-11", "202608"));
        ok("单票键最近日期在下限同月→留", !Prune.hitOlder("6|2026-05-02|2026-08-01", "202608"));
        ok("单票键最近日期在新月→留", !Prune.hitOlder("3|2026-11-02|2026-12-01", "202608"));
        ok("单票键脏值→删（不留永久垃圾）", Prune.hitOlder("坏值", "202608"));
        ok("单票键空值→删", Prune.hitOlder("", "202608"));
    }
}
