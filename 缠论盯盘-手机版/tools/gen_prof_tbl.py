# -*- coding: utf-8 -*-
"""把 prof.json 压成手机端内置定长表（每票 15 字符）并生成 Java 片段

记录格式（定长 15，按代码升序）：
  code(6) + beta×10(2) + vol×10(2) + liq档(1) + mdd档(1) + vt档(1) + T+1胜率(2)

v8.9.19 起 13→15：补上 mdd（250 日最大回撤档）与 vt（放量真实性档）。
13 字符旧表仍可被 applyProf 接受（向后兼容），只是拿不到后两项。
"""
import json, os

HERE = os.path.dirname(os.path.abspath(__file__))
p = json.load(open(os.path.join(HERE, "prof.json")))
st = p["stocks"]

REC = 15


def liq_lv(x):
    if x < 1:
        return 1
    if x < 3:
        return 2
    if x < 10:
        return 3
    if x < 30:
        return 4
    return 5


def mdd_lv(x):
    """最大回撤档：1 浅（>-33%）… 5 深（<=-60%）。
    阈值取全市场分位（p90 -33 / p75 -42 / p50 -51 / p25 -60），保证五档都有人。"""
    if x <= -60:
        return 5
    if x <= -51:
        return 4
    if x <= -42:
        return 3
    if x <= -33:
        return 2
    return 1


def vt_lv(x):
    """放量真实性档：3 真放量、2 中性、1 假放量。
    阈值 ±0.7 取分布 p25/p75（实测 ±2 会把 94% 挤进中性档，失去区分度）。"""
    if x >= 0.7:
        return 3
    if x <= -0.7:
        return 1
    return 2


recs = []
for code in sorted(st):
    v = st[code]
    b = max(1, min(99, int(round(v.get("beta", 1.0) * 10))))
    vol = max(1, min(99, int(round(v.get("vol", 0) * 10))))
    lv = liq_lv(v.get("liq", 0))
    md = mdd_lv(v.get("mdd", 0))
    vt = vt_lv(v.get("vt", 0))
    wr = max(20, min(80, int(round(v.get("wr", 47.8)))))
    recs.append("%s%02d%02d%d%d%d%02d" % (code, b, vol, lv, md, vt, wr))

tbl = "".join(recs)
assert all(len(r) == REC for r in recs), "记录长度不一致"
assert [r[:6] for r in recs] == sorted(r[:6] for r in recs), "未按代码升序"
print("records", len(recs), "chars", len(tbl), "rec", REC)

N = 8
size = (len(tbl) + N - 1) // N
segs = [tbl[i * size:(i + 1) * size] for i in range(N)]
segs = [s for s in segs if s]
print("segments", len(segs), "each", len(segs[0]), "max literal", max(len(s) for s in segs))

# 线上热更新用：裸表，无换行，15 字符/票
open(os.path.join(HERE, "prof.txt"), "w").write(tbl)
print("-> prof.txt", len(tbl), "chars")

java = []
java.append("    // ===== 股性表（prof.json 压缩内置，每票 %d 字符：代码6+β×10+日波动×10+流动性档+回撤档+放量档+T+1胜率）=====" % REC)
java.append("    static final int PREC = %d;" % REC)
java.append("    static final String[] PROF_SEG = {")
for i, s in enumerate(segs):
    java.append('        "%s"%s' % (s, "," if i < len(segs) - 1 else ""))
java.append("    };")
java.append("""
    static String PROF = null;

    /** 线上股性表（从电脑面板拉到的；13 字符旧格式与 15 字符新格式都接受） */
    static String PROF_LIVE = null;
    static int PROF_LEN = 0;

    /** 套用线上股性表：定长 13 或 15、按代码升序，否则丢弃继续用内置。返回条数，失败返回 0 */
    static int applyProf(String body) {
        if (body == null) return 0;
        String t = body.trim();
        int rl = 0;
        if (t.length() % PREC == 0 && t.length() >= PREC * 100) rl = PREC;
        else if (t.length() % 13 == 0 && t.length() >= 13 * 100) rl = 13;
        if (rl == 0) return 0;
        int n = t.length() / rl;
        for (int i = 1; i < n; i++) {
            if (t.substring((i - 1) * rl, (i - 1) * rl + 6).compareTo(t.substring(i * rl, i * rl + 6)) >= 0)
                return 0;
        }
        PROF_LIVE = t;
        PROF_LEN = rl;
        return n;
    }

    static int profRec() { return (PROF_LIVE != null && PROF_LEN > 0) ? PROF_LEN : PREC; }

    static String profSrcTxt() {
        if (PROF_LIVE != null) return "线上 " + (PROF_LIVE.length() / profRec()) + " 只";
        return "内置 " + profStr().length() / PREC + " 只";
    }

    static String profStr() {
        if (PROF_LIVE != null) return PROF_LIVE;
        if (PROF == null) {
            StringBuilder sb = new StringBuilder(96000);
            for (String s : PROF_SEG) sb.append(s);
            PROF = sb.toString();
        }
        return PROF;
    }

    /** 二分查股性：返回 {β×10, 日波动×10, 流动性档, 回撤档, 放量档, 该股T+1胜率, 命中} */
    static int[] profOf(String code) {
        if (code == null || code.length() < 6) return null;
        String c6 = code.length() > 6 ? code.substring(code.length() - 6) : code;
        String t = profStr();
        int rl = profRec();
        int lo = 0, hi = t.length() / rl - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int pos = mid * rl;
            int cmp = t.substring(pos, pos + 6).compareTo(c6);
            if (cmp == 0) {
                if (rl < PREC) {
                    // 13 字符旧表：没有回撤档与放量档，用 0 占位（页面据此不显示）
                    return new int[]{
                            Integer.parseInt(t.substring(pos + 6, pos + 8)),
                            Integer.parseInt(t.substring(pos + 8, pos + 10)),
                            t.charAt(pos + 10) - '0',
                            0,
                            0,
                            Integer.parseInt(t.substring(pos + 11, pos + 13)),
                            1};
                }
                return new int[]{
                        Integer.parseInt(t.substring(pos + 6, pos + 8)),
                        Integer.parseInt(t.substring(pos + 8, pos + 10)),
                        t.charAt(pos + 10) - '0',
                        t.charAt(pos + 11) - '0',
                        t.charAt(pos + 12) - '0',
                        Integer.parseInt(t.substring(pos + 13, pos + 15)),
                        1};
            }
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }

    static String liqTxt(int lv) {
        if (lv <= 1) return "难进";
        if (lv == 2) return "偏薄";
        if (lv == 3) return "正常";
        if (lv == 4) return "充足";
        return "厚";
    }

    /** 回撤档 → 文案（近 250 日最大回撤的档位，不是预测） */
    static String mddTxt(int lv) {
        if (lv == 2) return "回撤较浅";
        if (lv == 3) return "回撤中等";
        if (lv == 4) return "回撤偏深";
        if (lv == 5) return "回撤很深";
        return "回撤浅";
    }

    /** 放量真实性档 → 文案：这只票历史上「放量之后」到底涨不涨 */
    static String vtTxt(int lv) {
        if (lv == 3) return "放量多为真突破";
        if (lv == 1) return "放量后常走弱";
        return "放量中性";
    }

    /** 详情页股性一行：只讲这只票自己的性格，不做胜率预测 */
    static String profTxt(String code) {
        int[] p = profOf(code);
        if (p == null) return "";
        double beta = p[0] / 10.0, vol = p[1] / 10.0;
        String el = beta >= 1.24 ? "高弹性" : (beta >= 0.84 ? "偏高" : (beta >= 0.57 ? "中性" : "低弹性"));
        StringBuilder sb = new StringBuilder("股性：");
        sb.append(el).append(" β").append(fmt(beta, 2))
                .append(" ｜ 日波动 ").append(fmt(vol, 1)).append("%");
        if (p[3] > 0) sb.append(" ｜ ").append(mddTxt(p[3]));
        if (p[4] > 0) sb.append(" ｜ ").append(vtTxt(p[4]));
        sb.append(" ｜ 20日额").append(liqTxt(p[2]))
                .append(" ｜ 该股历史T+1 ").append(p[5]).append("%（仅事实，跨期相关0.20，不用于选股）");
        return sb.toString();
    }

    /** 放量注释：给加分明细里的「量比>2.5」用；该票 vt 档偏低时提醒别把放量当利好 */
    static String vtNote(String code) {
        int[] p = profOf(code);
        if (p == null || p[4] <= 0) return "";
        if (p[4] == 1) return "（该票历史放量后 3 日偏弱，量比这一分要打折看）";
        if (p[4] == 3) return "（该票历史放量多为真突破）";
        return "";
    }

    /** 名单风险敞口：给出今日名单的 β 中位数与最高，回答「是不是同一类票」 */
    static String poolBetaTxt(List<String> codes) {
        if (codes == null || codes.isEmpty()) return "";
        List<Double> bs = new ArrayList<Double>();
        double hiB = 0;
        String hiC = "";
        for (String c : codes) {
            int[] p = profOf(c);
            if (p == null) continue;
            double b = p[0] / 10.0;
            bs.add(b);
            if (b > hiB) { hiB = b; hiC = c; }
        }
        if (bs.size() < 2) return "";
        Collections.sort(bs);
        double med = bs.size() % 2 == 1 ? bs.get(bs.size() / 2)
                : (bs.get(bs.size() / 2 - 1) + bs.get(bs.size() / 2)) / 2;
        double hi = bs.get(bs.size() - 1);
        int same = 0;
        for (double b : bs) if (b >= 1.24) same++;
        StringBuilder sb = new StringBuilder("名单 ").append(bs.size()).append(" 只 ｜ β 中位 ")
                .append(fmt(med, 2)).append(" 最高 ").append(fmt(hi, 2));
        if (hiC.length() >= 6) sb.append("（").append(hiC).append("）");
        if (same >= 3) sb.append(" ｜ ").append(same).append(" 只属高弹性档，回撤会同向放大");
        else if (hi < 0.84) sb.append(" ｜ 整体低弹性，涨跌都偏钝");
        return sb.toString();
    }
""")
out = os.path.join(HERE, "prof_java.txt")
open(out, "w").write("\n".join(java))
print("->", out, os.path.getsize(out) / 1024, "KB")
