package com.doubao.chanlun;

import java.util.ArrayList;
import java.util.List;

/**
 * 8.39.0：从 Data 拆出的纯技术算法（K 线形态 / 笔段 / 均线 / 排序统计）。
 *
 * 拆的理由：Data 5302 行、229 个静态方法，改一个取样口径要在一屏里滚很久，
 * 而这些算法对 Context、prefs、表格版本一无所知，是典型纯函数——留在 Data 里
 * 只会让「数据层」和「算法层」互相背锅。这里不碰任何 static 状态，进出都是 double[]。
 *
 * 口径不变：方法体逐字搬移，没有一行逻辑改动；Data 原位删除，调用方改为 Tech.xxx。
 */
final class Tech {
    private Tech() { }

    // 1 分档中枢阈值/最小宽度（原 IndexActivity.TH_1M/MINW_1M，2026-12-25 指数页清理时迁出，口径不变）
    static final double TH_1M = 0.0013, MINW_1M = 0.001;


    static double[][] kSlice(double[][] a, int n) {
        int m = a[3].length;
        int k = Math.min(n, m);
        if (k < 2) return null;
        double[][] r = new double[4][k];
        for (int i = 0; i < 4; i++) System.arraycopy(a[i], m - k, r[i], 0, k);
        return r;
    }

    static double[] topN(List<Double> l, int n) {
        int k = Math.min(n, l.size());
        double[] o = new double[k];
        for (int i = 0; i < k; i++) o[i] = l.get(i);
        return o;
    }

    static double lowest(double[] l, int a, int b) {
        double v = 1e9;
        for (int i = a; i < b; i++) v = Math.min(v, l[i]);
        return v;
    }

    /** 均线：样本不足时返回 0（全项目「无值」的既有约定，见 q20），绝不去索引负数把刷新整段打崩 */
    static double ma(double[] c, int n) {
        if (c == null || n <= 0 || c.length < n) return 0;
        double s = 0;
        for (int i = c.length - n; i < c.length; i++) s += c[i];
        return round2(s / n);
    }

    static double[] ema(double[] c, int n) {
        if (c == null || c.length == 0) return new double[0];
        double[] o = new double[c.length];
        double k = 2.0 / (n + 1);
        o[0] = c[0];
        for (int i = 1; i < c.length; i++) o[i] = c[i] * k + o[i - 1] * (1 - k);
        return o;
    }

    static double[] emaArr(double[] c, int n) {
        if (c == null || c.length == 0) return new double[0];
        double[] o = new double[c.length];
        double k = 2.0 / (n + 1);
        o[0] = c[0];
        for (int i = 1; i < c.length; i++) o[i] = c[i] * k + o[i - 1] * (1 - k);
        return o;
    }

    static double q20(double[] v, int k) {
        if (k - 19 < 0) return 0;
        double s = 0;
        for (int i = k - 19; i <= k; i++) s += v[i];
        return s / 20.0;
    }

    static double volOf(double[] c, int k) {
        int from = k - 20;
        if (from < 1) return 0;
        double m = 0;
        double[] r = new double[20];
        for (int i = 0; i < 20; i++) { r[i] = c[from + i + 1] / c[from + i] - 1; m += r[i]; }
        m /= 20;
        double s = 0;
        for (int i = 0; i < 20; i++) s += (r[i] - m) * (r[i] - m);
        return Math.sqrt(s / 20);
    }

    public static List<double[]> biStrict(double[] h, double[] l, int need) {
        List<double[]> out = new ArrayList<double[]>();
        int n = h.length;
        if (n < 10) return out;
        if (need < 2) need = 2;
        // 1) 包含关系合并：向上合并取高高，向下合并取低低
        double[] mh = new double[n], ml = new double[n];
        int[] mp = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            if (m == 0) { mh[0] = h[i]; ml[0] = l[i]; mp[0] = i; m = 1; continue; }
            int a = m - 1;
            boolean in = (mh[a] >= h[i] && ml[a] <= l[i]) || (h[i] >= mh[a] && l[i] <= ml[a]);
            if (in) {
                boolean up = m >= 2 && mh[a] > mh[a - 1];
                if (up) { mh[a] = Math.max(mh[a], h[i]); ml[a] = Math.max(ml[a], l[i]); }
                else { mh[a] = Math.min(mh[a], h[i]); ml[a] = Math.min(ml[a], l[i]); }
                mp[a] = i;
            } else {
                mh[m] = h[i]; ml[m] = l[i]; mp[m] = i; m++;
            }
        }
        // 2) 分型 + 连笔
        int lastMi = -1;
        for (int i = 1; i < m - 1; i++) {
            int kd = 0;
            if (mh[i] > mh[i - 1] && mh[i] > mh[i + 1] && ml[i] > ml[i - 1] && ml[i] > ml[i + 1]) kd = 1;
            else if (mh[i] < mh[i - 1] && mh[i] < mh[i + 1] && ml[i] < ml[i - 1] && ml[i] < ml[i + 1]) kd = -1;
            if (kd == 0) continue;
            double v = kd == 1 ? mh[i] : ml[i];
            if (out.isEmpty()) {
                out.add(new double[]{mp[i], kd, v});
                lastMi = i;
                continue;
            }
            double[] last = out.get(out.size() - 1);
            int lk = (int) last[1];
            if (kd == lk) {
                // 同向分型：保留更极端的那个
                if ((kd == 1 && v > last[2]) || (kd == -1 && v < last[2])) {
                    out.set(out.size() - 1, new double[]{mp[i], kd, v});
                    lastMi = i;
                }
            } else if (i - lastMi >= need && ((kd == 1 && v > last[2]) || (kd == -1 && v < last[2]))) {
                out.add(new double[]{mp[i], kd, v});
                lastMi = i;
            }
        }
        return out;
    }

    public static boolean weekPartial(double[][] k) {
        try {
            return k != null && k.length > 4 && k[4].length > 0 && k[4][k[4].length - 1] < 0.5;
        } catch (Throwable e) { return false; }
    }

    public static double weekThr(double[][] k) {
        try {
            int n = k[3].length;
            int from = Math.max(0, n - 120);
            double s = 0;
            int c = 0;
            for (int i = from; i < n; i++) {
                if (k[3][i] <= 0) continue;
                s += (k[1][i] - k[2][i]) / k[3][i];
                c++;
            }
            if (c < 20) return 0.10;
            double th = s / c * 2.2;
            if (th < 0.06) th = 0.06;
            if (th > 0.22) th = 0.22;
            return th;
        } catch (Throwable e) { return 0.10; }
    }

    /**
     * 8.40.5：分钟级中枢——最近四个笔点的重叠区，阈值与最小宽度由调用方给。
     * 与指数页 calc() 同一套取法，抽出来给个股详情页的 1 分钟档用。
     */
    static double[] minZS(double[][] k, double th, int gap, double minw) {
        double[] r = new double[]{0, 0};
        if (k == null || k[3].length < 30) return r;
        try {
            List<double[]> pts = zigzagG(k[1], k[2], th, gap);
            if (pts == null || pts.size() < 4) return r;
            double[] p0 = pts.get(pts.size() - 4), p1 = pts.get(pts.size() - 3),
                     p2 = pts.get(pts.size() - 2), p3 = pts.get(pts.size() - 1);
            double zd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
            double zg = Math.min(Math.max(p0[2], p1[2]), Math.min(Math.max(p1[2], p2[2]), Math.max(p2[2], p3[2])));
            double px = k[3][k[3].length - 1];
            if (zg > zd && (zg - zd) / (px == 0 ? 1 : px) >= minw) {
                r[0] = round2(zg);
                r[1] = round2(zd);
            }
        } catch (Throwable ignore) { }
        return r;
    }

    static List<double[]> zigzag(double[] h, double[] l, double pct) {
        List<double[]> out = new ArrayList<double[]>();
        if (h.length < 10) return out;
        int mode = 0, hi = 0, lo = 0, n = h.length;
        for (int i = 0; i < n; i++) {
            if (mode >= 0) {
                if (h[i] >= h[hi]) hi = i;
                if (h[hi] > 0 && (h[hi] - l[i]) / h[hi] >= pct) {
                    out.add(new double[]{hi, 1, h[hi]});
                    mode = -1; lo = i;
                } else mode = 1;
            }
            if (mode < 0) {
                if (l[i] <= l[lo]) lo = i;
                if (l[lo] > 0 && (h[i] - l[lo]) / l[lo] >= pct) {
                    out.add(new double[]{lo, 0, l[lo]});
                    mode = 1; hi = i;
                }
            }
        }
        if (mode > 0 && !out.isEmpty() && out.get(out.size() - 1)[1] == 0)
            out.add(new double[]{n - 1, 1, h[n - 1]});
        else if (mode < 0 && !out.isEmpty() && out.get(out.size() - 1)[1] == 1)
            out.add(new double[]{n - 1, 0, l[n - 1]});
        return out;
    }

    static List<double[]> zigzagG(double[] h, double[] l, double pct, int gap) {
        List<double[]> out = new ArrayList<double[]>();
        int n = h.length;
        if (n < 10) return out;
        int mode = 0, hi = 0, lo = 0, last = -999;
        for (int i = 0; i < n; i++) {
            if (mode >= 0) {
                if (h[i] >= h[hi]) hi = i;
                if (h[hi] > 0 && (h[hi] - l[i]) / h[hi] >= pct && i - last >= gap) {
                    out.add(new double[]{hi, 1, h[hi]});
                    mode = -1; lo = i; last = i;
                } else mode = 1;
            }
            if (mode < 0) {
                if (l[i] <= l[lo]) lo = i;
                if (l[lo] > 0 && (h[i] - l[lo]) / l[lo] >= pct && i - last >= gap) {
                    out.add(new double[]{lo, 0, l[lo]});
                    mode = 1; hi = i; last = i;
                }
            }
        }
        if (mode > 0 && !out.isEmpty() && out.get(out.size() - 1)[1] == 0)
            out.add(new double[]{n - 1, 1, h[n - 1]});
        else if (mode < 0 && !out.isEmpty() && out.get(out.size() - 1)[1] == 1)
            out.add(new double[]{n - 1, 0, l[n - 1]});
        return out;
    }






    // ================= 9.5.0：线段（笔 → 段） =================
    // 为什么要有这一层：工程里只有笔。笔是价格锯齿，噪声大；缠论的级别是
    // 「笔→线段→中枢→走势」递归出来的。没有线段，就只能拿日线/30分/60分三张图冒充级别，
    // 而它们只是采样频率不同。与 tools/seg.py 同一套规则，两边算出来必须一致。

    /** 清理笔序列：同一根 K 上出现多个端点时只留一个，保证 K 线递增 + 顶底交替。
     *  6% 阈值笔在「同日振幅够大」时会把同一根 K 记成顶→底→顶，直接进段算法会方向错乱。 */
    static List<double[]> cleanBi(List<double[]> bi) {
        List<double[]> out = new ArrayList<double[]>();
        int n = bi.size(), i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && bi.get(j + 1)[0] == bi.get(i)[0]) j++;
            if (out.isEmpty()) {
                int want = (int) bi.get(i)[1];
                double[] pick = null;
                for (int k = i; k <= j; k++) {
                    double[] x = bi.get(k);
                    if ((int) x[1] != want) continue;
                    if (pick == null || (want == 1 ? x[2] > pick[2] : x[2] < pick[2])) pick = x;
                }
                if (pick != null) out.add(pick);
            } else {
                double[] q = out.get(out.size() - 1);
                int want = (int) q[1] == 1 ? 0 : 1;
                double[] pick = null;
                for (int k = i; k <= j; k++) {
                    double[] x = bi.get(k);
                    if ((int) x[1] != want) continue;
                    if (pick == null || (want == 0 ? x[2] < pick[2] : x[2] > pick[2])) pick = x;
                }
                if (pick != null && pick[0] > q[0]) out.add(pick);
            }
            i = j + 1;
        }
        return out;
    }

    /** 段结束判定：上升结构被破坏才算结束。
     *  up=true：段终点必须是段内最高顶。出现「顶比前顶低」且随后「底比前底低」即破坏，
     *  段结束在那个更高的前顶。向下段对称。
     *  比严格特征序列宽松一档：后者做包含合并时会把早期高点吞掉，实测把「一路下跌」
     *  判成「向上段结束于更低的顶」。宁可少切一段，也不切出方向矛盾的段。 */
    /** 段终点必须与方向一致：向上段的终点价要高于起点价（向下段反之）。
     *  不加这条会切出「向上段 23.89→21.74」这种自我矛盾的段——页面写「向上」、价格却跌 9%。 */
    static boolean segOk(List<double[]> bi, int s, int k, boolean up) {
        if (k - s < 3) return false;
        double a = bi.get(s)[2], b = bi.get(k)[2];
        return up ? (b - a > 0) : (b - a < 0);
    }

    static int segEnd(List<double[]> bi, int s, boolean up) {
        int n = bi.size();
        int lastTopK = -1, lastBotK = -1, pendK = -1;
        double lastTopPx = 0, lastBotPx = 0, pendPx = 0;
        for (int k = s + 1; k < n; k++) {
            double[] p = bi.get(k);
            if (up) {
                if ((int) p[1] == 1) {
                    if (lastTopK >= 0 && p[2] < lastTopPx) { pendK = lastTopK; pendPx = lastTopPx; }
                    else if (pendK >= 0 && p[2] > pendPx) { pendK = -1; }
                    lastTopK = k; lastTopPx = p[2];
                } else {
                    if (pendK >= 0 && lastBotK >= 0) {
                        if (p[2] < lastBotPx) {
                            if (segOk(bi, s, pendK, true)) return pendK;
                            pendK = -1;
                        } else {
                            pendK = -1;
                        }
                    }
                    lastBotK = k; lastBotPx = p[2];
                }
            } else {
                if ((int) p[1] == 0) {
                    if (lastBotK >= 0 && p[2] > lastBotPx) { pendK = lastBotK; pendPx = lastBotPx; }
                    else if (pendK >= 0 && p[2] < pendPx) { pendK = -1; }
                    lastBotK = k; lastBotPx = p[2];
                } else {
                    if (pendK >= 0 && lastTopK >= 0) {
                        if (p[2] > lastTopPx) {
                            if (segOk(bi, s, pendK, false)) return pendK;
                            pendK = -1;
                        } else {
                            pendK = -1;
                        }
                    }
                    lastTopK = k; lastTopPx = p[2];
                }
            }
        }
        return -1;
    }

    /** 笔 → 段。返回 {起点下标, 终点下标, 1=向上/-1=向下, 起点价, 终点价}。
     *  下标是 cleanBi 之后的 list 下标；末段是「进行中」的段（价格可能还没走出来）。 */
    public static List<double[]> seg(List<double[]> raw) {
        List<double[]> bi = cleanBi(raw);
        List<double[]> out = new ArrayList<double[]>();
        int n = bi.size();
        if (n < 4) return out;
        int s = 0;
        int dir = bi.get(2)[2] > bi.get(0)[2] ? 1 : -1;
        // 首段方向可能判反（只看 bi[0]→bi[2]，遇到头肩顶/双底就错），正向不成段就反向再试一次
        if (segEnd(bi, 0, dir > 0) < 0) dir = -dir;
        int guard = 0;
        while (s + 3 < n && guard < n * 4) {
            guard++;
            int e = segEnd(bi, s, dir > 0);
            if (e < 0 || e - s < 3) break;
            out.add(new double[]{s, e, dir, bi.get(s)[2], bi.get(e)[2]});
            s = e;
            dir = -dir;
        }
        // 收尾：剩余笔不成段时不能一律新开一段，否则会造出方向与价格矛盾的段
        // （601006 实测：向下段 6.87→5.86 结束后又跌到 4.94，却被标成「向上段 5.86→4.94」）。
        // 同向 → 上一段没走完，延长其终点；反向 → 才新开一段。
        if (s < n - 1) {
            double tail = bi.get(n - 1)[2];
            if (!out.isEmpty()) {
                double[] last = out.get(out.size() - 1);
                if ((tail - last[4]) * last[2] >= 0) {
                    out.set(out.size() - 1, new double[]{last[0], n - 1, last[2], last[3], tail});
                } else {
                    out.add(new double[]{s, n - 1, -last[2], bi.get(s)[2], tail});
                }
            } else {
                out.add(new double[]{s, n - 1, dir, bi.get(s)[2], tail});
            }
        }
        return out;
    }

    /** 段中枢：最后三段的价格区间取重叠，返回 {zg, zd}；无重叠或宽度 < minw 返回 null。
     *  口径与笔中枢一致（三段重叠），区别只在「段」比「笔」粗一个量级。
     *  confirm=true 时去掉末段——末段还没被反向结构确认，用它算边界会随价格漂（笔中枢踩过这个坑）。 */
    public static double[] segZS(List<double[]> biRaw, boolean confirm, double px, double minw) {
        List<double[]> bi = cleanBi(biRaw);
        List<double[]> sg = seg(bi);
        if (sg.size() < (confirm ? 4 : 3)) return null;
        int k = sg.size() - (confirm ? 1 : 0);
        double[] q = new double[]{sg.get(k - 3)[3], sg.get(k - 3)[4], sg.get(k - 2)[4], sg.get(k - 1)[4]};
        double zd = Math.max(Math.min(q[0], q[1]), Math.max(Math.min(q[1], q[2]), Math.min(q[2], q[3])));
        double zg = Math.min(Math.max(q[0], q[1]), Math.min(Math.max(q[1], q[2]), Math.max(q[2], q[3])));
        if (zg <= zd) return null;
        if (px > 0 && (zg - zd) / px < minw) return null;
        return new double[]{round2(zg), round2(zd)};
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /** 8.39.1：由现价与当日涨跌幅反推昨收。
     *  详情页小字原来直接把快照价标成「昨收」，实时涨跌也拿快照当基准，两个数都和行情软件对不上。
     *  涨跌幅缺失或 ≤-99.9% 时返回 0，调用方据此改口叫「快照」，不硬算。 */
    static double prevClose(double price, double chgPct) {
        if (price <= 0 || Double.isNaN(chgPct) || chgPct <= -99.9) return 0;
        return price / (1 + chgPct / 100.0);
    }
}
