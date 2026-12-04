package com.doubao.chanlun;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

/**
 * 弹窗文字分级上色（v7.53.2）。
 * 一屏只给三档明暗：
 *   亮  = 哪只票、什么价、做不做
 *   中  = 点位（买/止损）、关键词（可做、T+2）
 *   灰  = 解释（结构档、加分、原因）
 * 名单按「一只票三行」排版：谁+什么价 / 能不能做 / 买卖点，逐行各管一段信息。
 */
public final class Tint {

    public static final int HI = Palette.TXT1;     // 票名、现价、买价
    public static final int CODE = Palette.CODE;   // 代码（压一档，当注解）
    public static final int UP = Palette.UP;     // 涨（红）
    public static final int DN = Palette.DOWN;     // 跌（绿）
    public static final int KEY = Palette.KEY;    // 可做 / T+N / 档位时点
    public static final int STOP = Palette.STOP;   // 止损 / 停手：8.5.2 从黄(FFD166)改琥珀红，与「可做金」「测试中橙」拉开
    public static final int MID = Palette.TXT3;    // 结构档、加分这类次级信息
    public static final int DIM = Palette.TXT4;    // 解释句
    public static final int BLUE = Palette.ACCENT;   // 量能（放量/缩量）

    private Tint() { }

    public static CharSequence of(String raw) {
        if (raw == null || raw.length() == 0) return "";
        SpannableString s = new SpannableString(raw);
        int pos = 0;
        int n = raw.length();
        while (pos <= n) {
            int nl = raw.indexOf('\n', pos);
            int end = nl < 0 ? n : nl;
            paintLine(s, raw.substring(pos, end), pos);
            if (nl < 0) break;
            pos = nl + 1;
        }
        return s;
    }

    /** 头部结论行：档位时点金色、「N 只可做」放大加粗、空仓用止损黄 */
    public static CharSequence head(String raw) {
        if (raw == null || raw.length() == 0) return "";
        SpannableString s = new SpannableString(raw);
        color(s, 0, raw.length(), HI);
        int i = raw.indexOf(" 档");
        if (i > 0) color(s, Math.max(0, i - 5), i + 2, KEY);
        int j = raw.indexOf("只可做");
        if (j > 0) {
            int k = j;
            while (k > 0 && (Character.isDigit(raw.charAt(k - 1)) || raw.charAt(k - 1) == ' ')) k--;
            color(s, k, j + 3, KEY);
            bold(s, k, j + 3);
            size(s, k, j + 3, 1.25f);
        }
        int g = raw.indexOf("全部空仓");
        if (g >= 0) { color(s, g, g + 4, STOP); bold(s, g, g + 4); }
        return s;
    }

    // ---------------- 逐行分类 ----------------

    static void paintLine(SpannableString s, String line, int off) {
        if (line.length() == 0) return;
        String t = line.trim();
        if (t.length() == 0) return;
        if (isStockLine(line)) { stockLine(s, line, off); return; }
        if (t.startsWith("可做")) { statusLine(s, line, off); return; }
        if (t.indexOf("｜") >= 0 && (t.startsWith("接") || t.startsWith("买") || t.startsWith("卖"))) {
            planLine(s, line, off); return;   // 8.2.0：计划行改以「买」开头
        }
        if (t.startsWith("买")) { pointLine(s, line, off); return; }
        if (t.startsWith("大盘")) { verdictLine(s, line, off); return; }
        if (t.startsWith("接")) { planLine(s, line, off); return; }
        // 其余（说明、详情、战法行）：通用多色调——数字亮、涨跌红绿、关键词分色，
        // 不允许整行只有一种颜色（用户明确要求「不要同一种颜色」）
        genericLine(s, line, off);
    }

    /** 票行：`1  福斯特 603806   11.02  +6.99%` */
    static void stockLine(SpannableString s, String line, int off) {
        // 序号压灰
        int p = 0;
        while (p < line.length() && line.charAt(p) == ' ') p++;
        int q = p;
        while (q < line.length() && Character.isDigit(line.charAt(q))) q++;
        if (q > p) { color(s, off + p, off + q, DIM); size(s, off + p, off + q, 0.9f); }
        // 6 位代码：灰 + 小一号
        int cs = findCode(line);
        if (cs >= 0) {
            color(s, off + cs, off + cs + 6, CODE);
            size(s, off + cs, off + cs + 6, 0.9f);
        }
        // 名称：序号之后到代码之前，亮白加粗放大
        int ns = q;
        while (ns < line.length() && line.charAt(ns) == ' ') ns++;
        int ne = cs > ns ? cs : line.length();
        while (ne > ns && line.charAt(ne - 1) == ' ') ne--;
        if (ne > ns) {
            color(s, off + ns, off + ne, HI);
            bold(s, off + ns, off + ne);
            size(s, off + ns, off + ne, 1.15f);
        }
        // 现价：代码之后第一个数字串
        int ps = cs >= 0 ? cs + 6 : ne;
        while (ps < line.length() && !isDigit(line.charAt(ps))) ps++;
        if (ps < line.length()) {
            int pe = numEnd(line, ps);
            color(s, off + ps, off + pe, HI);
            bold(s, off + ps, off + pe);
            size(s, off + ps, off + pe, 1.12f);
        }
        pct(s, line, off);
    }

    /** 状态行：`可做 · 结构C 加分3/5 · 净期望 +0.46%` */
    static void statusLine(SpannableString s, String line, int off) {
        color(s, off, off + line.length(), MID);
        int i = line.indexOf("可做");
        if (i >= 0) {
            color(s, off + i, off + i + 2, KEY);
            bold(s, off + i, off + i + 2);
            size(s, off + i, off + i + 2, 1.05f);
        }
        // 净期望的数值留亮
        int k = line.indexOf("净期望");
        if (k >= 0) {
            int v = k + 3;
            while (v < line.length() && !isDigit(line.charAt(v)) && line.charAt(v) != '+' && line.charAt(v) != '-') v++;
            if (v < line.length()) {
                int e = numEnd(line, v);
                color(s, off + v, off + e, HI);
                bold(s, off + v, off + e);
            }
        }
        keywords(s, line, off, true);
    }

    /** 点位行：`买 11.02 ｜ 止损 10.63 ｜ 持有 T+2 收盘卖 ｜ 低开≤0%才买` */
    static void pointLine(SpannableString s, String line, int off) {
        color(s, off, off + line.length(), MID);
        // 买价
        int i = line.indexOf("买");
        if (i >= 0) {
            color(s, off + i, off + i + 1, HI);
            bold(s, off + i, off + i + 1);
            int v = i + 1;
            while (v < line.length() && !isDigit(line.charAt(v))) v++;
            if (v < line.length()) {
                int e = numEnd(line, v);
                color(s, off + v, off + e, HI);
                bold(s, off + v, off + e);
                size(s, off + v, off + e, 1.1f);
            }
        }
        // 止损：标签与价格都用琥珀红（8.5.2）
        int k = line.indexOf("止损");
        if (k >= 0) {
            color(s, off + k, off + k + 2, STOP);
            bold(s, off + k, off + k + 2);
            int v = k + 2;
            while (v < line.length() && !isDigit(line.charAt(v))) v++;
            if (v < line.length()) {
                int e = numEnd(line, v);
                color(s, off + v, off + e, STOP);
                bold(s, off + v, off + e);
                size(s, off + v, off + e, 1.08f);
            }
        }
        // T+N：金色
        int h = line.indexOf("T+");
        if (h >= 0) {
            int e = Math.min(h + 3, line.length());
            color(s, off + h, off + e, KEY);
            bold(s, off + h, off + e);
        }
        // 末尾条件（最后一个 ｜ 之后）压灰
        int bar = line.lastIndexOf('\uFF5C');
        if (bar < 0) bar = line.lastIndexOf('|');
        if (bar > 0) color(s, off + bar, off + line.length(), DIM);
    }

    /** 计划行（8.0.2）：`接 14.16–14.23 ｜ 卖 T+2 14.27（首选）｜ T+4 14.31 必清 ｜ 破 12.96`
     *  接/卖标签中场色、区间与价位亮、T+n 与首选金、破位黄。 */
    static void planLine(SpannableString s, String line, int off) {
        color(s, off, off + line.length(), MID);
        mark(s, line, off, "买", HI, true);
        mark(s, line, off, "卖", HI, true);
        mark(s, line, off, "接", HI, true);
        // 价位数字留亮
        int i = 0;
        while (i < line.length()) {
            if (isDigit(line.charAt(i)) && (i == 0 || !isDigit(line.charAt(i - 1)))) {
                int e = numEnd(line, i);
                if (e > i) { color(s, off + i, off + e, HI); i = e; continue; }
            }
            i++;
        }
        // T+n 金
        int h = line.indexOf("T+");
        while (h >= 0) {
            int e = Math.min(h + 3, line.length());
            color(s, off + h, off + e, KEY);
            bold(s, off + h, off + e);
            h = line.indexOf("T+", h + 3);
        }
        // 「第N天」金（8.2.0 白话写法）
        int q = 0;
        while ((q = line.indexOf("第", q)) >= 0) {
            int e = q + 1;
            while (e < line.length() && isDigit(line.charAt(e))) e++;
            if (e > q + 1 && e < line.length() && line.charAt(e) == '天') {
                color(s, off + q, off + e + 1, KEY);
                bold(s, off + q, off + e + 1);
                q = e + 1;
            } else q++;
        }
        mark(s, line, off, "首选", KEY, true);
        mark(s, line, off, "必清", KEY, true);
        mark(s, line, off, "破", STOP, false);
        int b = line.lastIndexOf("破");
        if (b >= 0) color(s, off + b, off + line.length(), STOP);
    }

    /** 判决行（8.0.1）：`大盘横着走 ｜ 今天只 6 只能做 ｜ 缩量 ｜ 没跌破 13.30`
     *  大盘句压灰、只数留亮、量能蓝、破位黄，一条线最多三色。 */
    static void verdictLine(SpannableString s, String line, int off) {
        color(s, off, off + line.length(), MID);
        int i = line.indexOf("大盘");
        if (i >= 0) {
            int e = i + 3;
            while (e < line.length() && line.charAt(e) != ' ') e++;
            color(s, off + i, off + e, DIM);
        }
        mark(s, line, off, "放量", BLUE, true);
        mark(s, line, off, "缩量", BLUE, true);
        mark(s, line, off, "已破", STOP, true);
        // 「今天只 N 只能做」里的 N 留亮
        int k = line.indexOf("今天只");
        if (k >= 0) {
            int v = k + 3;
            while (v < line.length() && !isDigit(line.charAt(v))) v++;
            int e = numEnd(line, v);
            if (e > v) { color(s, off + v, off + e, HI); bold(s, off + v, off + e); }
        }
        // 守位价格（没跌破 / 已站上 后面的数）用中亮
        int g = line.indexOf("没跌破");
        if (g < 0) g = line.indexOf("已站上");
        if (g >= 0) {
            int v = g + 3;
            while (v < line.length() && !isDigit(line.charAt(v))) v++;
            int e = numEnd(line, v);
            if (e > v) { color(s, off + v, off + e, MID); bold(s, off + v, off + e); }
        }
    }

    /** 通用行：浅色底 + 数字亮 + 涨跌红绿 + 关键词分色 + 「标签：」中场色 */
    static void genericLine(SpannableString s, String line, int off) {
        color(s, off, off + line.length(), Palette.TXT2);
        int i = 0;
        while (i < line.length()) {
            if (isDigit(line.charAt(i)) && (i == 0 || !isDigit(line.charAt(i - 1)))) {
                int e = numEnd(line, i);
                if (e > i) {
                    color(s, off + i, off + e, HI);
                    i = e;
                    continue;
                }
            }
            i++;
        }
        pct(s, line, off);
        keywords(s, line, off, false);
        int c = line.indexOf('\uFF1A');
        if (c < 0) c = line.indexOf(':');
        if (c > 0 && c < 12) color(s, off, off + c, MID);
    }

    // ---------------- 工具 ----------------

    static boolean isStockLine(String line) {
        int p = 0;
        while (p < line.length() && line.charAt(p) == ' ') p++;
        int q = p;
        while (q < line.length() && Character.isDigit(line.charAt(q))) q++;
        return q > p && q - p <= 2 && findCode(line) > 0;
    }

    static int findCode(String line) {
        for (int i = 0; i + 6 <= line.length(); i++) {
            if (i > 0 && Character.isDigit(line.charAt(i - 1))) continue;
            boolean all = true;
            for (int k = 0; k < 6; k++) if (!Character.isDigit(line.charAt(i + k))) { all = false; break; }
            if (all && (i + 6 == line.length() || !Character.isDigit(line.charAt(i + 6)))) return i;
        }
        return -1;
    }

    static boolean isDigit(char c) { return c >= '0' && c <= '9'; }

    static int numEnd(String line, int from) {
        int i = from;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (isDigit(c) || c == '.' || c == ',' || c == '%' || c == '+' || c == '-') i++;
            else break;
        }
        return i;
    }

    /** 涨跌幅：第一个带 % 的 token，涨红跌绿并用大一号 */
    static void pct(SpannableString s, String line, int off) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c != '+' && c != '-') continue;
            int e = numEnd(line, i);
            if (e <= i + 1) continue;
            if (line.charAt(e - 1) != '%') continue;
            color(s, off + i, off + e, c == '+' ? UP : DN);
            bold(s, off + i, off + e);
            size(s, off + i, off + e, 1.1f);
            return;
        }
    }

    static void keywords(SpannableString s, String line, int off, boolean status) {
        mark(s, line, off, "只观察", MID, true);
        mark(s, line, off, "不下手", DIM, false);
        mark(s, line, off, "可做", KEY, true);
        mark(s, line, off, "不做", MID, false);
        mark(s, line, off, "空仓", STOP, true);
        mark(s, line, off, "止损", STOP, false);
        mark(s, line, off, "失效", STOP, false);
        if (status) {
            mark(s, line, off, "结构", DIM, false);
            mark(s, line, off, "加分", DIM, false);
        }
        mark(s, line, off, "不构成投资建议", DIM, false);
    }

    static void mark(SpannableString s, String line, int off, String kw, int col, boolean boldIt) {
        int i = line.indexOf(kw);
        while (i >= 0) {
            color(s, off + i, off + i + kw.length(), col);
            if (boldIt) bold(s, off + i, off + i + kw.length());
            i = line.indexOf(kw, i + kw.length());
        }
    }

    static void color(SpannableString s, int a, int b, int col) {
        if (a < 0) a = 0;
        if (b > s.length()) b = s.length();
        if (a >= b) return;
        s.setSpan(new ForegroundColorSpan(col), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static void bold(SpannableString s, int a, int b) {
        if (a < 0 || b > s.length() || a >= b) return;
        s.setSpan(new StyleSpan(Typeface.BOLD), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static void size(SpannableString s, int a, int b, float k) {
        if (a < 0 || b > s.length() || a >= b) return;
        s.setSpan(new RelativeSizeSpan(k), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
