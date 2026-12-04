package com.doubao.chanlun;

/** 8.39.5：从 StDetailActivity 外移的迷你 ZD 折线（D-10）。纯搬移，方法体一字未改。 */
class ZDChart extends android.view.View {
    double[] v;
    ZDChart(android.content.Context c, double[] v) { super(c); this.v = v; }
    @Override protected void onDraw(android.graphics.Canvas cv) {
        super.onDraw(cv);
        int n = v.length;
        if (n < 2) return;
        double mn = v[0], mx = v[0];
        for (double x : v) { if (x < mn) mn = x; if (x > mx) mx = x; }
        if (mx - mn < 0.02) { mn -= 0.5; mx += 0.5; }
        float pad = 8;
        float w = getWidth() - pad * 2, h = getHeight() - pad * 2;
        android.graphics.Paint p = new android.graphics.Paint();
        p.setAntiAlias(true);
        p.setStrokeWidth(3);
        p.setColor(Palette.AXIS);
        cv.drawLine(pad, getHeight() - pad, pad + w, getHeight() - pad, p);
        p.setColor(Palette.ACCENT);
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = pad + w * i / (n - 1);
            ys[i] = (float) (pad + h * (1 - (v[i] - mn) / (mx - mn)));
            if (i > 0) cv.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i], p);
        }
        for (int i = 0; i < n; i++) {
            p.setColor(i == n - 1 ? (v[n - 1] >= v[0] ? Palette.DOWN : Palette.UP) : Palette.ACCENT);
            cv.drawCircle(xs[i], ys[i], 4, p);
        }
    }
}
