package com.doubao.chanlun;

/**
 * 8.39.0：行为探针（P0-4 的底座）。
 *
 * 门禁里 398 条手工断言，绝大多数是「去 Java 源码里 grep 某个字符串」。
 * 这种断言有个根本毛病：它验证的是「代码长得像什么」，不是「跑起来对不对」——
 * 所以把 fmt 从 Data 挪到 Fmt，行为一个字没变，12 条断言全红；
 * 而真正把 0.1% 写成 1%（口径错 10 倍）时，只要字符串还在，它照样绿。
 *
 * 这个类的唯一职责：把纯逻辑真跑一遍，把结果按 `键=值` 逐行打到 stdout。
 * Python 门禁读这些行做断言，从此断言跟着行为走，重构不再误报。
 *
 * 只允许调用不依赖 Android 的类（Fmt / Tech / StateTac / GapTac / Palette 等），
 * 一旦探针里出现 Context、prefs、网络，就说明它不该在这里——门禁会在 JVM 上崩。
 */
public class Behave {

    public static void main(String[] a) {
        fmt();
        tech();
        System.out.println("DONE=" + 1);
    }

    /** 定点格式：一处口径，两百处调用都靠它 */
    static void fmt() {
        p("fmt.d2.1234", Fmt.fmt(1.234, 2));
        p("fmt.d1.1234", Fmt.fmt(1.234, 1));
        p("fmt.d2.neg", Fmt.fmt(-1.234, 2));
        p("fmt.d2.zero", Fmt.fmt(0.0, 2));
        p("fmt.d2.tinyneg", Fmt.fmt(-0.001, 2));    // 想看它会不会输出 "-0.00"
        p("fmt.d1.carry", Fmt.fmt(9.96, 1));        // 进位到 10.0 还是要保留一位
        p("fmt.other", Fmt.fmt(3.14159, 0));        // d 既非 2 也非 1 时按一位走
        p("num.bad", Fmt.num("abc"));
        p("num.ok", Fmt.num("12.5"));
        p("peColor.low", Fmt.peColor(8));
        p("peColor.mid", Fmt.peColor(25));
        p("peColor.high", Fmt.peColor(90));
    }

    /** 技术算法：均线/排序/笔段，纯 double[] 进出 */
    static void tech() {
        double[] c = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        p("ema.len", Tech.ema(c, 3).length);
        p("ema.last", Fmt.fmt(Tech.ema(c, 3)[c.length - 1], 3));
        p("ma.last", Fmt.fmt(Tech.ma(c, 3), 3));
        p("ma.short", Fmt.fmt(Tech.ma(c, 100), 3));   // 样本不足时的返回必须可解释
        // kSlice 吃 4 行（高/低/收/额），保留尾部 k 根
        double[][] k4 = {{1, 2, 3, 4, 5}, {1, 2, 3, 4, 5}, {1, 2, 3, 4, 5}, {1, 2, 3, 4, 5}};
        p("kSlice.len", Tech.kSlice(k4, 3)[0].length);
        p("kSlice.keepTail", Tech.kSlice(k4, 3)[0][2]);
        p("kSlice.tooShort", Tech.kSlice(k4, 1) == null);
        p("ema.empty", Tech.ema(new double[0], 5).length);
        p("round2", Tech.round2(1.23456));
        p("lowest", Tech.lowest(new double[]{5, 3, 9, 2, 7}, 0, 4));
        // 8.39.1：昨收反推——涨 2% 的 10.20 应回到 10.00；涨跌幅缺失返回 0，不许拿现价冒充昨收
        p("prev.up2", Fmt.fmt(Tech.prevClose(10.20, 2), 2));
        p("prev.flat", Fmt.fmt(Tech.prevClose(10.00, 0), 2));
        p("prev.down", Fmt.fmt(Tech.prevClose(9.00, -10), 2));
        p("prev.nodata", Tech.prevClose(10.00, 0) > 0 && Tech.prevClose(0, 5) == 0);
    }

    static void p(String k, Object v) {
        System.out.println(k + "=" + v);
    }
}
