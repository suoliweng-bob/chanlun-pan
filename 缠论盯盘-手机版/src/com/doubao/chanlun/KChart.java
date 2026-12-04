package com.doubao.chanlun;

/** 8.39.5：从 StDetailActivity 外移的 K 线图（D-10 单文件拆分）。纯搬移，方法体一字未改。 */
class KChart extends android.view.View {
    double[] o, h, l, c;
    int showN = 60;
    String[] times;   // 8.40.5：分钟档横轴时刻（与 c 对齐），null=不画
    boolean[] isFill;   // 8.40.6：补出来的那几根，淡画
    double zg, zd, stop, fail;
    String unit = "";      // 8.9.54：周线时均线标签带"周"
    int maExtra = 0;       // 8.9.54：周线额外画一条 MA10（≈季线）
    boolean partial = false; // 8.9.54：最后一根是残周，标灰提示
    String biPts = null;     // 9.9.0：笔顶点 "idx|dir|px;..."
    String biBuy = null;     // 9.9.0：买点原文（"二买"→B2）
    void bindBi(String pts, String buy) { this.biPts = pts; this.biBuy = buy; }
    KChart(android.content.Context ctx) { super(ctx); }
    void bindFull(double[][] k, int n, double zg, double zd, double stop, double fail) {
        this.o = k[0]; this.h = k[1]; this.l = k[2]; this.c = k[3];
        this.showN = Math.max(10, Math.min(n, c.length));
        this.zg = zg; this.zd = zd; this.stop = stop; this.fail = fail;
        invalidate();
    }
    /** 8.40.6：把「哪些根是补出来的」交给图，长度与 c 对齐；null=不淡画 */
    void setFilled(boolean[] f) { this.isFill = f; }
    float y(double v, double mn, double mx, float padT, float hh) {
        return (float) (padT + hh * (1 - (v - mn) / (mx - mn)));
    }
    void drawMA(android.graphics.Canvas cv, android.graphics.Paint p, float padL, float padT, float hh,
                float w, double mn, double mx, int k, int col, int from) {
        int n = c.length;
        if (n <= k || from < k) return;
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(1.4f);
        p.setColor(col);
        float bw = w / showN;
        float px = 0, py = 0;
        for (int i = from; i < n; i++) {
            double s = 0;
            for (int j = i - k + 1; j <= i; j++) s += c[j];
            float x = padL + bw * (i - from + 0.5f);
            float yy = y(s / k, mn, mx, padT, hh);
            if (i > from) cv.drawLine(px, py, x, yy, p);
            px = x; py = yy;
        }
    }
    void rightLabels(android.graphics.Canvas cv, android.graphics.Paint p,
                     float[] ys, String[] ts, int[] cs, int n) {
        // 8.40.7：按 y 升序插入排序（n≤4）；间距不足 11dp 就顺移，整体到底就改成从底部往上排
        for (int i = 1; i < n; i++) {
            float y = ys[i]; String t = ts[i]; int c = cs[i]; int j = i - 1;
            while (j >= 0 && ys[j] > y) { ys[j + 1] = ys[j]; ts[j + 1] = ts[j]; cs[j + 1] = cs[j]; j--; }
            ys[j + 1] = y; ts[j + 1] = t; cs[j + 1] = c;
        }
        float last = -9999;
        for (int i = 0; i < n; i++) {
            if (ys[i] - last < dp(11)) ys[i] = last + dp(11);
            last = ys[i];
        }
        float lim = getHeight() - dp(5);
        if (n > 0 && ys[n - 1] > lim) {
            last = 9999;
            for (int i = n - 1; i >= 0; i--) {
                if (last - ys[i] < dp(11)) ys[i] = last - dp(11);
                last = ys[i];
            }
        }
        p.setStyle(android.graphics.Paint.Style.FILL);
        p.setTextSize(dp(8.5f));
        p.setTextAlign(android.graphics.Paint.Align.RIGHT);
        for (int i = 0; i < n; i++) {
            p.setColor(cs[i]);
            cv.drawText(ts[i], getWidth() - dp(2), ys[i] + dp(3), p);
        }
        p.setTextAlign(android.graphics.Paint.Align.LEFT);
    }

    void dashed(android.graphics.Canvas cv, android.graphics.Paint p, float x1, float x2, float yy, int col) {
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(col);
        p.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(4), dp(3)}, 0));
        cv.drawLine(x1, yy, x2, yy, p);
        p.setPathEffect(null);
    }
    float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    String fmt2(double v) { return String.format("%.2f", v); }
    String ohlcTxt() {
        if (c == null || c.length < 2) return "";
        int n = c.length;
        double pc2 = (c[n - 1] / c[n - 2] - 1) * 100;
        return "开 " + fmt2(o[n - 1]) + "  高 " + fmt2(h[n - 1]) + "  低 " + fmt2(l[n - 1])
                + "  收 " + fmt2(c[n - 1]) + "  " + (pc2 >= 0 ? "+" : "") + String.format("%.2f", pc2) + "%"
                + (partial ? "  ·本周未收，高低点不是整周的" : "");
    }
    /** 10.7.20：图例每一段都按它那条线自己的颜色上色——原来整行一个灰，
     *  图上有黄线/蓝线/紫线，字上完全看不出谁是谁，等于要人背颜色表 */
    CharSequence maNow() {
        if (c == null || c.length < 6) return "";
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        seg(b, "MA5" + unit + " ", maTxt(5), Palette.KEY);
        seg(b, " · MA20" + unit + " ", maTxt(20), Palette.ACCENT);
        seg(b, " · MA60" + unit + " ", maTxt(60), Palette.TARGET);
        if (maExtra > 0) seg(b, " · MA" + maExtra + unit + " ", maTxt(maExtra), Palette.M30);
        return b;
    }

    /** 追加一段并染色：标签用同色（略暗一档的做法在这里会打断"一致"这个要求，所以同色） */
    void seg(android.text.SpannableStringBuilder b, String label, String val, int color) {
        int st = b.length();
        b.append(label).append(val);
        b.setSpan(new android.text.style.ForegroundColorSpan(color), st, b.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    String maTxt(int k) {
        double v = avg(k);
        return v > 0 ? fmt2(v) : "--";
    }
    /** 均线值；样本不足 k 根返回 0（不返回最后一根收盘价，否则次新股会显示一条假均线） */
    double avg(int k) {
        int n = c.length;
        if (n < k) return 0;
        double s = 0;
        for (int i = n - k; i < n; i++) s += c[i];
        return s / k;
    }
    @Override protected void onDraw(android.graphics.Canvas cv) {
        super.onDraw(cv);
        if (c == null || c.length < 10) return;
        int n = c.length;
        int from = Math.max(0, n - showN);
        float padL = dp(36), padR = dp(52), padT = dp(8), padB = dp(16);   // 8.40.7：右侧留标签位、底部留时间轴
        float w = getWidth() - padL - padR, hh = getHeight() - padT - padB;
        if (w <= 0 || hh <= 0) return;
        double mn = l[from], mx = h[from];
        for (int i = from; i < n; i++) { if (l[i] < mn) mn = l[i]; if (h[i] > mx) mx = h[i]; }
        // 8.9.37：切到分钟级别时，日线的中枢/止损可能远在窗口之外，硬塞进来会把蜡烛压成一条线
        double sp0 = Math.max(mx - mn, Math.max(mx * 0.02, 0.01));
        double lim = sp0 * 1.2;
        double zgv = (zg > 0 && zg > mn - lim && zg < mx + lim) ? zg : 0;
        double zdv = (zd > 0 && zd > mn - lim && zd < mx + lim) ? zd : 0;
        double stv = (stop > 0 && stop > mn - lim && stop < mx + lim) ? stop : 0;
        if (zgv > 0) mx = Math.max(mx, zgv);
        if (zdv > 0) mn = Math.min(mn, zdv);
        if (stv > 0) mn = Math.min(mn, stv);
        double sp = mx - mn;
        if (sp <= 0) sp = Math.max(mx * 0.02, 0.01);
        mx += sp * 0.06; mn -= sp * 0.06;
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        // 8.40.7：右侧栏标签先收集再统一画，收盘价/止损/失效按 y 排队避让
        float[] ry = new float[4]; String[] rt = new String[4]; int[] rc = new int[4]; int rn = 0;
        if (zgv > 0 && zdv > 0 && zgv > zdv) {
            float y1 = y(zgv, mn, mx, padT, hh), y2 = y(zdv, mn, mx, padT, hh);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(Palette.ACCENT_9);
            cv.drawRect(padL, y1, padL + w, y2, p);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(1f);
            p.setColor(Palette.ACCENT_33);
            cv.drawRect(padL, y1, padL + w, y2, p);
        }
        // 密度自适应：120 根时每根只有 ~7px，影线收细、实体给最小宽度，否则会糊成一片
        float bw = w / showN;
        boolean thin = bw < dp(9);
        float hw = Math.max(thin ? 1.6f : 2.2f, bw * (thin ? 0.34f : 0.30f));
        for (int i = from; i < n; i++) {
            float x = padL + bw * (i - from + 0.5f);
            boolean up = c[i] >= o[i];
            int cc = up ? Palette.UP : Palette.DOWN;
            if (isFill != null && isFill.length == c.length && isFill[i])   // 8.40.6：补出来的那根淡画
                cc = (cc & 0x00FFFFFF) | 0x55000000;
            p.setColor(cc);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(thin ? 0.8f : 1.1f);
            cv.drawLine(x, y(h[i], mn, mx, padT, hh), x, y(l[i], mn, mx, padT, hh), p);
            float yo = y(o[i], mn, mx, padT, hh), yc = y(c[i], mn, mx, padT, hh);
            p.setStyle(android.graphics.Paint.Style.FILL);
            if (Math.abs(yo - yc) < 1f) cv.drawRect(x - hw, yo - 0.6f, x + hw, yo + 0.6f, p);
            else cv.drawRect(x - hw, Math.min(yo, yc), x + hw, Math.max(yo, yc), p);
        }
        // 8.9.36：左侧价格刻度——最高 / 中枢上沿 ZG / 中枢下沿 ZD / 最低，四档去重防叠字
        p.setStyle(android.graphics.Paint.Style.FILL);
        p.setTextSize(dp(8.5f));
        p.setTextAlign(android.graphics.Paint.Align.RIGHT);
        float[] lv = new float[4];
        String[] lt = new String[4];
        int ln = 0;
        lv[ln] = (float) mx; lt[ln] = fmt2(mx); ln++;
        if (zgv > 0) { lv[ln] = (float) zgv; lt[ln] = fmt2(zgv); ln++; }
        if (zdv > 0) { lv[ln] = (float) zdv; lt[ln] = fmt2(zdv); ln++; }
        lv[ln] = (float) mn; lt[ln] = fmt2(mn); ln++;
        float lastY = -999;
        for (int i = 0; i < ln; i++) {
            float yy2 = y(lv[i], mn, mx, padT, hh);
            if (Math.abs(yy2 - lastY) < dp(10)) continue;
            lastY = yy2;
            p.setColor(Palette.TXT5);
            cv.drawText(lt[i], padL - dp(3), yy2 + dp(3), p);
        }
        // 8.40.7：收盘价改到右侧专用栏——原来贴主图右端内侧，会和「止损 / 失效」虚线标签、底部时间轴挤在一起
        float ylc = y(c[n - 1], mn, mx, padT, hh);
        int ccc = c[n - 1] >= c[from] ? Palette.UP : Palette.DOWN;
        ry[rn] = ylc; rt[rn] = fmt2(c[n - 1]); rc[rn] = ccc; rn++;
        // 8.40.5：分钟档横轴——首 / 1/4 / 半 / 3/4 / 末 五个时刻
        if (times != null && times.length >= n) {
            int tOff = times.length - n;   // times 是全量，图只画末尾 n 根
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setTextSize(dp(8));
            p.setColor(Palette.TXT5);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            int[] at = {from, from + (n - from) / 4, from + (n - from) / 2,
                    from + (n - from) * 3 / 4, n - 1};
            for (int ai = 0; ai < at.length; ai++) {
                int ki = at[ai];
                String lab = times[tOff + ki];
                if (lab == null || lab.isEmpty()) continue;
                float tx = padL + bw * (ki - from + 0.5f);
                float tw = p.measureText(lab);
                tx = Math.max(padL + tw / 2, Math.min(tx, padL + w - tw / 2));
                cv.drawText(lab, tx, getHeight() - dp(4), p);
            }
            p.setTextAlign(android.graphics.Paint.Align.LEFT);
        }

        // 9.9.0：画笔——先把折线画在蜡烛下面一层，再画均线，视觉上笔是骨架、均线是皮肤
        if (biPts != null && !biPts.isEmpty()) {
            String[] segs = biPts.split(";");
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.8f));
            p.setColor(Palette.GRID);
            float px = 0, py = 0; boolean has = false;
            float lx = 0, ly = 0;
            for (int i = 0; i < segs.length; i++) {
                String[] q = segs[i].split("\\|");
                if (q.length < 3) continue;
                int idx; double pv;
                try { idx = Integer.parseInt(q[0].trim()); pv = Double.parseDouble(q[2].trim()); }
                catch (Exception e) { continue; }
                float x = padL + bw * (idx - from + 0.5f);
                float yy = y(pv, mn, mx, padT, hh);
                x = Math.max(padL, Math.min(x, padL + w));
                yy = Math.max(padT, Math.min(yy, padT + hh));
                if (has) cv.drawLine(px, py, x, yy, p);
                px = x; py = yy; has = true;
                lx = x; ly = yy;
            }
            // 买点标签贴在最后一笔端点上，不贴 K 线——贴 K 线会和影线重叠
            if (has && biBuy != null && !biBuy.isEmpty() && !"无".equals(biBuy)) {
                String tag = biBuy.contains("三买") ? "B3" : biBuy.contains("二买") ? "B2"
                        : biBuy.contains("背驰") ? "B?" : "B1";
                p.setStyle(android.graphics.Paint.Style.FILL);
                p.setColor(Palette.KEY);
                p.setTextSize(dp(9));
                p.setTextAlign(android.graphics.Paint.Align.CENTER);
                cv.drawText(tag, lx, Math.max(padT + dp(9), ly - dp(5)), p);
                p.setTextAlign(android.graphics.Paint.Align.LEFT);
            }
        }
        drawMA(cv, p, padL, padT, hh, w, mn, mx, 5, Palette.KEY, from);
        drawMA(cv, p, padL, padT, hh, w, mn, mx, 20, Palette.ACCENT, from);
        // 8.24.3：MA60 是结构判定要用的线（站上/跌破写进结论），图上却从来没画，图例却写着它——补上；
        // 同时删掉只有周线才会画、基本没人看的 MA120（周线另有一条 MA10 当季线）
        drawMA(cv, p, padL, padT, hh, w, mn, mx, 60, Palette.TARGET, from);
        if (maExtra > 0) drawMA(cv, p, padL, padT, hh, w, mn, mx, maExtra, Palette.M30, from);
        if (stv > 0) {
            float ys = y(stv, mn, mx, padT, hh);
            dashed(cv, p, padL, padL + w, ys, Palette.STOP);
            ry[rn] = ys; rt[rn] = "止损 " + fmt2(stv); rc[rn] = Palette.STOP; rn++;
        }
        if (zdv > 0 && (double) Math.abs(zdv - stv) > 1e-6) {
            float yz = y(zdv, mn, mx, padT, hh);
            dashed(cv, p, padL, padL + w, yz, Palette.WARN);
            ry[rn] = yz; rt[rn] = "失效 " + fmt2(zdv); rc[rn] = Palette.WARN; rn++;
        }
        rightLabels(cv, p, ry, rt, rc, rn);
    }
}
