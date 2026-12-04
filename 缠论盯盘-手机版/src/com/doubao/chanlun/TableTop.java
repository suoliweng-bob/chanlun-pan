package com.doubao.chanlun;

/**
 * 全表过门 4 条（tail_scan.json 全样本体检，TS-20261128）
 *
 * 15 族 × 四态里只有这 4 条笔级净 >0 且过样本门槛（n≥1200、前后半段同号、3 年中≥2 年同号）。
 * 逐条按日聚合成等权组合重算后差别极大：两条买不到（收盘封板）、一条不显著、一条日级已转负。
 * 所以页面必须同时给笔级与日级两个数——只写笔级会让人以为这 4 条都能做。
 */
final class TableTop {
    static final String VER = "TS-20261128";

    /** {族·板块, 笔级净%, 笔级胜率%, 日级均值%/日, 日级 t, 日数, 结论} */
    static final String[][] R = {
            {"首板封死·双创", "+2.35", "55.3", "+3.58", "6.3", "90", "买不到（收盘封板）"},
            {"首板封死·主板", "+1.48", "56.2", "+1.68", "7.2", "90", "买不到（收盘封板）"},
            {"缺口未补·双创", "+0.48", "48.9", "+0.10", "0.3", "88", "不显著，小仓验证"},
            {"缺口未补·主板", "+0.35", "49.8", "-0.16", "-0.7", "90", "日级为负，已关"}
    };

    /** 4 条过门的完整说明：笔级 → 日级 → 能不能做 */
    static String txt() {
        StringBuilder b = new StringBuilder();
        b.append("【全表过门 4 条】15 族×四态只这 4 条笔级净>0，按日聚合后差别很大：\n");
        for (int i = 0; i < R.length; i++) {
            String[] r = R[i];
            b.append(i + 1).append(". ").append(r[0])
                    .append(" 笔 ").append(r[1]).append("%/胜").append(r[2]).append("% → 日级 ")
                    .append(r[3]).append("%/日 t").append(r[4]).append("（").append(r[5]).append("日）｜")
                    .append(r[6]).append("\n");
        }
        return b.toString();
    }
}
