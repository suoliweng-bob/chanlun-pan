package com.doubao.chanlun;

import java.util.ArrayList;
import java.util.List;

/**
 * 8.16.0 笔引擎：两套口径的「怎么画笔」各成一个实现，互不影响。
 *
 * 为什么单独抽：以前写在 Data.biPts 里的 if (BID == 1) 是隐式分叉——
 * 想给严格笔换笔算法（比如改成线段、或改最小间隔），改的是同一个方法，另一套跟着冒险。
 * 抽出来以后：ZzBiEngine 只服务 6% 阈值，StBiEngine 只服务严格笔，谁改谁负责。
 *
 * 输出统一为 {索引, 1=顶/0=底, 价格}，上层不用关心底层是阈值还是分型确认。
 * 注意：周线中枢（DetailActivity.weekZS）**不走这里**——那里是显式指定严格笔，
 * 属于「这次就用严格笔算」，不是「跟随口径」，故意不受 BID 影响。
 */
abstract class BiEngine {

    static BiEngine of(int d) { return d == 1 ? new StBiEngine() : new ZzBiEngine(); }
    static BiEngine now() { return of(Data.BID); }

    abstract String tag();

    /** 日线主笔：{索引, 1=顶/0=底, 价格} */
    abstract List<double[]> pts(double[] h, double[] l);

    // ---------------- 6% 阈值（zigzag）----------------
    static class ZzBiEngine extends BiEngine {
        /** 阈值：0.06 = 6%。改这一套不影响严格笔 */
        static final double PCT = 0.06;

        @Override String tag() { return "zigzag(%.0f%%)".replace("%.0f%%", String.valueOf(PCT * 100)); }

        @Override List<double[]> pts(double[] h, double[] l) {
            List<double[]> r = Tech.zigzag(h, l, PCT);
            if (r == null) return null;
            List<double[]> o = new ArrayList<double[]>(r.size());
            for (int i = 0; i < r.size(); i++) {
                double[] p = r.get(i);
                o.add(new double[]{p[0], p[1] == 1 ? 1 : 0, p[2]});
            }
            return o;
        }
    }

    // ---------------- 标准缠论笔（strict）----------------
    static class StBiEngine extends BiEngine {
        /** 最小间隔根数：包含合并 + 顶底分型交替，间隔不足 4 根不算一笔 */
        static final int NEED = 4;

        @Override String tag() { return "strict(gap=" + NEED + ")"; }

        @Override List<double[]> pts(double[] h, double[] l) {
            List<double[]> r = Tech.biStrict(h, l, NEED);
            if (r == null) return null;
            List<double[]> o = new ArrayList<double[]>(r.size());
            for (int i = 0; i < r.size(); i++) {
                double[] p = r.get(i);
                o.add(new double[]{p[0], p[1] == 1 ? 1 : 0, p[2]});
            }
            return o;
        }
    }
}
