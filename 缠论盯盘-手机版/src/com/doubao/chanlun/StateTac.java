package com.doubao.chanlun;

/**
 * 四态市场状态机（STATE-20261128）
 * 主升：沪深300 20 日 > +3% 且 60 日 > +5%
 * 主跌：20 日 < -3% 且 60 日 < -5%
 * 其余为震荡，按 20 日波动在近 250 日中的分位分低波(≤50) / 高波(>50)
 * 分档实测口径：尾盘买、T+1 收盘卖、扣 0.15% 成本，样本 1430 交易日。
 */
final class StateTac {
    static final String VER = "STATE-20261128";
    static final int UP = 0, DN = 1, LO = 2, HI = 3;
    static final String[] NAME = {"主升", "主跌", "震荡·低波", "震荡·高波"};

    /** 各态下「缺口未补·双创」的 T+1 净期望（%），用于页面自证 */
    static final double[] GAP = {2.12, 0.33, -0.01, 0.31};
    /** 各态全池基准（双创，%）——正说明该状态本身有系统性溢价 */
    static final double[] BASE = {0.13, 0.00, -0.08, -0.10};

    static int state(int[] c) {
        if (c == null || c.length < 5) return LO;              // 数据缺失按最保守处理
        int m20 = c[2];
        int m60 = c.length > 6 ? c[6] : 0;
        int vp = c[3];
        if (m20 > 300 && m60 > 500) return UP;
        if (m20 < -300 && m60 < -500) return DN;
        return vp > 50 ? HI : LO;
    }

    /** 8.44.0：只看不动不再由「四态 == 低波」决定，改读环境分（EnvScore，四维合一）。
     *  原来这里 st == LO 就整类判「不出名单」，等于让一个状态位否决掉当天的全部标的；
     *  现在分低只标记「靠后」，具体票能排到哪由它自己的净期望决定。 */
    static boolean obs(int st) { return EnvScore.total() < 0; }

    /** 是否允许执行买点：环境分不为负即可，不再看单一位 */
    static boolean exec(int st) { return EnvScore.total() >= 0; }

    static String name(int st) { return (st >= 0 && st < 4) ? NAME[st] : "未知"; }

    static String banner(int st) {
        if (st == UP) return "当前状态：主升（20日>+3% 且 60日>+5%）。趋势类战法可执行，按名单做，单票不超过 2 成。";
        if (st == DN) return "当前状态：主跌（20日<-3% 且 60日<-5%）。全池负期望，空仓；以下只做记录，不下手。";
        if (st == HI) return "当前状态：震荡·高波。只做缺口未补与超跌反转，不追趋势票、不追新高。";
        return "当前状态：震荡·低波。历史上这段全池负期望，以下只做观察，买点不成立。";
    }

    /** 今日执行结论：一句话，由状态与日级门槛拼出 */
    static String today(int st) {
        if (st == UP) return "今日只做双创缺口小仓验证：日级 +0.10%/日、t 0.3 不显著；主板缺口已关（日级 -0.16）；688 暂不参与。";
        if (st == DN) return "今日空仓：主跌态日级各格全为负，缺口主板 -0.07、双创 -0.08，不开仓。";
        if (st == HI) return "今日缺口关闭：震高态日级双创 -0.23（t -1.4）、主板 -0.18，只观察，不出执行买点。";
        return "今日只观察：震荡·低波态日级双创 -0.19、主板 -0.27，买点不成立。";
    }

    /** 全表唯一显著为正的格子：首板封死（t 6.3~12.1），但收盘封板买不到 */
    static String onlySig() {
        return "唯一日级显著的是首板封死族（+3.58 t6.3 / +1.68 t7.2，日胜率 65%~81%），收盘封板买不到，只做记录。"
                + "\nA 通道（缠论买点）：三买+跳空缺口交集笔级主升 +3.92，按日聚合只有 -0.16（t -0.5），不成立；"
                + "「一买·超跌首阳放量」在主升态全样本 +0.73（t 1.9，69 日），"
                + "经滚动 250 日复核：10 个窗口日均全为正，但日胜率只有 50%、最近窗口日均 +0.01%（t 0.02），"
                + "2026 已转负——靠少数大赢家撑赔率、不靠胜率，仍不上执行。"
                + "\n尾盘口径（当日收盘买）复算：全表 36 条过门，按日聚合后 9 条 t≥2，"
                + "集中在「沪深300 20 日涨>2% × 持 T+3/T+4」；但分年看全是 2024 强、2025 中等、"
                + "2026 趋零或转负（近 250 日只剩 +0.22~+0.40），所以暂不放开执行，每季复核一次。";
    }

    /** 该状态下允许的战法族（页面展示用），低波为空 */
    static String[] allow(int st) {
        if (st == UP) return new String[]{"三买+跳空缺口", "缺口未补（双创/主板）", "平台突破", "MA5 金叉放量"};
        if (st == DN) return new String[]{};
        if (st == HI) return new String[]{"缺口未补（仅双创）", "超跌反弹（小仓，2026 为负）"};
        return new String[]{};
    }

    /** 每票观察话术：只给位置 + 标注不确定，不给买卖指令 */
    static String obsNote(double failPx, double px) {
        String pos;
        if (failPx > 0) {
            pos = px < failPx
                    ? "已跌破失效位 " + Fmt.fmt(failPx, 2) + "，结构走坏"
                    : "失效位 " + Fmt.fmt(failPx, 2) + "，现价在上方 "
                      + Fmt.fmt((px / failPx - 1) * 100, 1) + "%";
        } else {
            pos = "结构位缺数据";
        }
        return pos + "；本状态历史净期望为负，买点不成立，不确定";
    }
}
