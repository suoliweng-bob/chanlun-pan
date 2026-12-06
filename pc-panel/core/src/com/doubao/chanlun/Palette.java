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
    /** 8.40.0：首屏主文字（原来 24 处写死 #F2F6FA，与 TXT1 并存两套白）
     *  8.40.8：规范只有一档一级白 #FFFFFF，TXT0 归并为 TXT1，仅保留常量名给旧调用点 */
    public static final int TXT0 = 0xFFFFFFFF;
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

    // ---- 页面内层次（9.3.5：详情页 13 处写死底色/描边收口到这里，页面里不许再出现 0xFF…）
    public static final int CARD2 = 0xFF141C25;       // 卡底（比页面底浅一层）
    public static final int CELL = 0xFF111A24;        // 卡内格子底
    public static final int CELL_LINE = 0xFF223142;   // 卡内格子描边
    public static final int SUB = 0xFF101820;         // 再深一档（模型卡 / 画像卡）
    public static final int NOTE_OFF = 0xFF131B24;    // 提示条：未入池
    public static final int NOTE_ON = 0xFF12202E;     // 提示条：已入池（11.10.2 R4：原绿底随「绿只表跌」改蓝黑底）
    public static final int BREAK = 0xFF2A1518;       // 结构位已破的底
    public static final int BREAK_LINE = 0xFF5C2A2A;  // 结构位已破的描边
    public static final int STROKE_SOFT = 0x2E9AA9B8; // 半透明描边

    // ---- 背景（不属语义色，同一页面内不超过 3 档）
    public static final int BG = 0xFF0F141B;
    public static final int CARD = 0xFF161D26;
    public static final int LINE = 0xFF2A3542;

    // ---- 10.7.23（P2-9 颜色收口）：18 个页面里 130 处写死色值按「这个颜色在表达什么」搬到这里。
    // 值与原来逐位相同（个别近色归并到同一档），以后改色只改这一处，页面里不再出现 0x…。改完同步《配色规范.md》。
    /** 表格：表头底 / 行底（选票、对比这类来回读的表，靠交替底色分行走） */
    public static final int HEADER = 0xFF1A2632;
    public static final int ROW = 0xFF121C26;
    /** 按钮 / 胶囊：未选中时的底，选中态用 ACCENT 或 KEY 盖上去 */
    public static final int BTN = 0xFF1A232E;
    /** 描边三档：卡片 / 按钮胶囊 / 列表行 */
    public static final int EDGE = 0xFF20303F;
    public static final int EDGE_HARD = 0xFF33414F;
    public static final int EDGE_SOFT = 0xFF1E2732;

    // ---- 语义底色：胶囊、标签、行底。只表达「什么情况」，不再表达「涨还是跌」
    public static final int TINT_UP = 0xFF43302F;      // 偏正/偏涨的胶囊底
    public static final int TINT_DOWN = 0xFF22403A;    // 偏负/偏跌的胶囊底
    public static final int TINT_WARN = 0xFF241A10;    // 警示胶囊底（配橙描边）
    public static final int TINT_BREAK = 0xFF22141A;   // 已破位那一行的底
    public static final int TINT_IDLE = 0xFF2A3644;    // 空仓 / 未持有标签底
    public static final int TINT_HOLD = 0xFF1F2A36;    // 持仓
    public static final int TINT_REDUCE = 0xFF2A2318;  // 减仓
    public static final int TINT_CLEARED = 0xFF1A2822; // 已清仓
    public static final int TINT_NONE = 0xFF1A2430;    // 无记录
    public static final int HOLD = 0xFF2E7D5B;         // 持有中（T+4 到期条深绿；不表示跌）

    // ---- 亮底上的深字：选中胶囊、金色按钮
    public static final int ON_LIGHT = 0xFF0B1017;
    public static final int ON_KEY = 0xFF1A1206;
    public static final int ON_UP = 0xFF07202B;
    public static final int ON_DOWN = 0xFF062018;

    // ---- 透明 / 遮罩 / 图上标签底条
    public static final int CLEAR = 0x00000000;
    public static final int MASK = 0x99000000;
    public static final int SCRIM = 0xD90B1219;

    // ---- 同色带透明度：命名 = 语义色_不透明度%，用于图上叠色、浅底、淡描边
    public static final int ACCENT_9 = 0x164EA6FF;
    public static final int ACCENT_18 = 0x2E4EA6FF;
    public static final int ACCENT_20 = 0x334EA6FF;
    public static final int ACCENT_33 = 0x554EA6FF;
    public static final int ACCENT_40 = 0x664EA6FF;
    public static final int ACCENT_53 = 0x884EA6FF;
    public static final int ACCENT_54 = 0x8A4EA6FF;
    public static final int ACCENT_75 = 0xC04EA6FF;
    public static final int KEY_13 = 0x22FFC24B;
    public static final int KEY_27 = 0x44FFC24B;
    public static final int KEY_40 = 0x66FFC24B;
    public static final int STOP_27 = 0x44FF8A65;
    public static final int UP_20 = 0x33FF6B6B;
    public static final int UP_33 = 0x55FF6B6B;
    public static final int UP_40 = 0x66FF6B6B;
    public static final int DOWN_40 = 0x6635D98A;   // 11.9.4：弱化档绿跌，补上与 UP_40 对称的一档
    public static final int UP_53 = 0x88FF6B6B;
    public static final int DOWN_33 = 0x5535D98A;
    public static final int WARN_12 = 0x1FFFA83C;
    public static final int WARN_33 = 0x55FFA83C;
    public static final int WARN_53 = 0x88FFA83C;
    public static final int WHITE_4 = 0x0AFFFFFF;
    public static final int WHITE_7 = 0x12FFFFFF;
    public static final int WHITE_8 = 0x14FFFFFF;
    public static final int WHITE_16 = 0x2AFFFFFF;
    public static final int WHITE_20 = 0x33FFFFFF;

    // ---- 黑底蒙层档（图例底、渐变收边、阴影），命名 = 不透明度%
    public static final int SHADOW_8 = 0x1C000000;
    public static final int SHADOW_16 = 0x2A000000;
    public static final int SHADOW_27 = 0x44000000;
    public static final int SHADOW_33 = 0x55000000;
    public static final int SHADOW_35 = 0x5A000000;
    public static final int SHADOW_40 = 0x66000000;

    // ---- K 线网格（10.7.23 只做登记，未改观感；下一版与 LINE 合并时删掉）
    public static final int GRID = 0xCC8FA3C8;
    /** 10.7.24 复核：下面这组是「差得能看出来」的原值，不参与上面对归并——改色时别把它们合掉。 */
    public static final int CHIP_BG = 0xFF1E2A36;     // 胶囊/筛选片未选中底（比 BTN 亮一档）
    public static final int CHIP_LINE = 0xFF2E4256;   // 胶囊描边
    public static final int CHIP_EDGE = 0xFF22323F;   // 破位行未破时的描边
    public static final int BLOCK_EDGE = 0xFF243342;  // 分组块 / 表头块描边
    public static final int SHEET_EDGE = 0xFF2A3846;  // 全池页卡片描边（比 EDGE 深）
    public static final int AXIS = 0xFF3A4A5C;        // 坐标轴 / 按下态描边
    public static final int PANEL = 0xFF15181D;       // 内嵌面板底
    public static final int SECTION = 0xFF16202B;     // 分组块底
    public static final int TILE = 0xFF1B2530;        // 方块/格子底
    public static final int DIV = 0xFF202A36;         // 分隔线
    public static final int STROKE_10 = 0x1A95A3B1;   // 极淡描边（未选中）
    public static final int STROKE_27 = 0x4495A3B1;   // 淡描边（未选中，深一档）

    /** 10.7.26：这 8 个原来写成 6 位十六进制（Android 当 alpha=00），等于「只有描边、底全透明」。
     *  补回 FF 之后底才真的画出来；值本身没改，只是把 alpha 写明。 */
    public static final int BAR = 0xFF161E2A;          // 今日条 / 口径栏底
    public static final int BAR_LINE = 0xFF2A3A4C;      // 今日条描边
    public static final int FLAT = 0xFF141A20;          // 口径胶囊未选中底
    public static final int FLAT_LINE = 0xFF2A3540;     // 口径胶囊未选中描边
    public static final int TINT_KEY_DIM = 0xFF11200F;  // 混口径（金描边）时的极暗底
    public static final int TINT_KEY = 0xFF241E14;      // 金描边按钮的暗底
    public static final int TINT_STOP = 0xFF2A1815;     // 琥珀红描边按钮的暗底


    private Palette() { }
}
