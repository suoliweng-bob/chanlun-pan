package com.doubao.chanlun;

/**
 * 11.9.7：界面关键词的唯一出处。
 *
 * 为什么要有这个类：词是「口径」的一部分，但它原来是散在各页里的字面量——
 * 同一个概念换个地方就可能写成别名（热度 / 热度分、主力净流入 / 主力资金），
 * 用户看到两个词会以为是两个东西，而这只是两处代码各写各的。
 *
 * 用法：页面只引用常量，不写字面量；改词改这里一处。
 * BANNED 列的是禁用变体，白盒断言 W52 扫全 src，出现即 FAIL——
 * 规范靠自觉一定会回潮，只能靠断言兜住。
 */
final class Words {
    private Words() { }

    // ---- 板块热度五榜单（同时是 BoardHot.MODES 的顺序，也是数据里的 mode 键，不能改字面量含义）
    public static final String MODE_TOP   = "最强";   // 当日涨幅中位
    public static final String MODE_AMT   = "额度";   // 成交额
    public static final String MODE_ZT    = "涨停";   // 涨停家数
    public static final String MODE_ONB   = "在榜";   // 近 5 日进前 10 天数
    public static final String MODE_SCORE = "热度";   // 0-100 四项加权

    // ---- 产业链
    public static final String CHAIN    = "传导";    // 「传导 · 电子链」
    public static final String RING_UP  = "上游";
    public static final String RING_MID = "中游";
    public static final String RING_DN  = "下游";
    public static final String THIS_RING = "本环";   // 当前主题所在环节的标记

    // ---- 板块与资金
    public static final String FLOW     = "主力净流入";   // 必须连带「当日累计」
    public static final String FLOW_DAY = "当日累计";
    public static final String SORT_SCORE = "结构分 降序";
    public static final String COMP = "成分";     // 板块总只数
    public static final String RATED = "参评";    // 参与热度计算的只数（<8 只不参评）

    // ---- 板块摘要行（原叫「涨龙/额龙」，两个词不在规范表里，改成语义明确的短称）
    public static final String LEAD = "领涨";       // 板块内涨幅第一
    public static final String AMT_LEAD = "额最大";  // 板块内成交额第一

    // ---- 闸门
    public static final String GATE_PASS = "结构过线";   // 闸门拦截期的数量称谓

    // ---- 缺失
    public static final String MISS = "--";

    /**
     * 禁用变体：这些写法一旦出现，说明有人凭记忆写词而不是引用常量。
     * 白盒断言按下表扫，命中即 FAIL。
     */
    public static final String[] BANNED = {
            "热榜", "热度分", "人气值", "评分榜",
            "主力资金", "大单净额", "资金净流入额",
            "推荐排序", "优选排序",
            "中上游", "上下游关系图", "产业链传导",
            "有效板块", "样本股",
    };
}
