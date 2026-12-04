package com.doubao.chanlun;

/**
 * 8.6.0 配色唯一来源。改色先改这里，再改《配色规范.md》，两边必须一致。
 *
 * 一条规则：亮度 = 先看什么，颜色 = 什么意思。
 *   一级（白）  票名、现价、买价      —— 第一眼
 *   二级（中灰）做不做、点位          —— 第二眼
 *   三级（灰）  原因、解释            —— 细看
 *   四级（暗灰）注脚、时间、次要      —— 需要时
 *   代码（冷灰）6 位代码、序号        —— 注解，不是内容
 *
 * 动作色（必须一眼分开，混一个就是钱的事）：
 *   金      = 可做 / T+N / 时点   → 动手
 *   琥珀红  = 止损 / 破位 / 空仓  → 刹车
 *   橙      = 测试中 / 未定稿     → 注意
 * 涨跌色（只表示方向，不做装饰）：
 *   红 = 涨，绿 = 跌（A 股习惯）
 *   已了结绿 #3FC773 单独一档，不表示涨跌
 * 结构色（表示"看哪里"）：
 *   紫 = 目标位 / 压力位 / 板块消息分类
 *   青 = 30 分钟级别
 *   棕 = 日线 / 中期级别
 *   蓝 = 量能状态、可点入口
 *   负面色 #E06C75 = 数据异常 / 资金流出（比涨红更暗，避免和"涨"混）
 */
public final class Palette {

    // ---- 明度五档
    public static final int TXT1 = 0xFFFFFFFF;   // 一级：票名、现价、买价
    public static final int TXT2 = 0xFFCBD7E2;   // 二级：正文
    public static final int TXT3 = 0xFFBCC9D6;   // 三级：结构档、加分
    public static final int TXT4 = 0xFF95A3B1;   // 四级：解释句
    public static final int TXT5 = 0xFF7E8B99;   // 五级：注脚、时间
    public static final int CODE = 0xFF9AA9B8;   // 代码（比四级更冷，提示这是编号不是内容）

    // ---- 动作色
    public static final int KEY = 0xFFFFC24B;    // 金：可做 / T+N / 时点
    public static final int STOP = 0xFFFF8A65;   // 琥珀红：止损 / 破位 / 全部空仓
    public static final int WARN = 0xFFFFA83C;   // 橙：测试中 / 未定稿 / 需确认

    // ---- 涨跌
    public static final int UP = 0xFFFF6B6B;     // 红：涨
    public static final int DOWN = 0xFF35D98A;   // 绿：跌
    public static final int DONE = 0xFF3FC773;   // 已了结绿（清仓完成，不表示涨跌）

    // ---- 结构色
    public static final int TARGET = 0xFFB48CE8; // 紫：目标位 / 压力位 / 板块消息分类
    public static final int M30 = 0xFF6FD0C0;    // 青：30 分钟级别
    public static final int DAILY = 0xFFC89F6A;  // 棕：日线 / 中期级别
    public static final int ACCENT = 0xFF4EA6FF; // 蓝：量能状态 / 可点入口
    public static final int BAD = 0xFFE06C75;    // 负面色：数据异常 / 资金流出

    // ---- 背景（不属语义色，同一页面内不超过 3 档）
    public static final int BG = 0xFF0F141B;
    public static final int CARD = 0xFF161D26;
    public static final int LINE = 0xFF2A3542;

    private Palette() { }
}
