package com.doubao.chanlun;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * T10/D1：在册轨迹迷你图（强榜台账行 / 妖股池行通用）。
 *
 * 口径对齐 PC dmTrajHtml：
 * - 有效点 = ch 非 null 且非 NaN；有效点 <2 回落点条（一排等距圆点），≥2 收成迷你折线。
 * - 折线 X 按索引均分，Y 按 ch 最小/最大归一；缺数值点跳过连线、不画点；极差为 0 时按 1 兜底。
 * - 圆点按 status 上色；折线用 ACCENT；只画形态与状态，不标指令性价位、不画买卖点。
 * - 手机无 hover：点击迷你图弹逐日明细 Toast（日期 / 涨幅 / 量比 / 距 MA5），缺档显 "—"，不补 0。
 */
public class TrajMini extends View {

    private final List<Strong.TTraj> traj;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TrajMini(Context ctx, List<Strong.TTraj> traj) {
        super(ctx);
        this.traj = traj;
        setClickable(true);
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showTip(); }
        });
    }

    /** 状态色：与 StrongActivity / DemonActivity 既有档位映射一致，只读复用产线 status。 */
    static int statusColor(String st) {
        if ("strong".equals(st)) return Palette.KEY;
        if ("hold".equals(st)) return Palette.ACCENT;
        if ("weak".equals(st)) return Palette.DOWN;
        if ("bad".equals(st)) return Palette.STOP;
        return Palette.TXT5;
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private float xAt(int i, int n, float W) {
        float pad = dp(2);
        return pad + (W - 2 * pad) * i / Math.max(1, n - 1);
    }

    private float yAt(double ch, double mn, double rng, float H) {
        float pad = dp(2);
        return H - pad - (H - 2 * pad) * (float) ((ch - mn) / rng);
    }

    @Override protected void onMeasure(int wms, int hms) {
        int h = (int) dp(18);
        setMeasuredDimension(View.MeasureSpec.getSize(wms), h);
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        if (traj == null || traj.isEmpty()) return;
        int n = traj.size();
        int valid = 0;
        double mn = Double.NaN, mx = Double.NaN;
        for (Strong.TTraj t : traj) {
            if (t.ch != null && !Double.isNaN(t.ch)) {
                valid++;
                if (Double.isNaN(mn) || t.ch < mn) mn = t.ch;
                if (Double.isNaN(mx) || t.ch > mx) mx = t.ch;
            }
        }
        float W = getWidth();
        float H = getHeight();
        if (valid < 2) {
            // 点条档：等距圆点，按 status 上色；单点 / 缺数值都走这里。
            for (int i = 0; i < n; i++) {
                float x = n > 1 ? xAt(i, n, W) : W / 2f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(statusColor(traj.get(i).status));
                cv.drawCircle(x, H / 2f, dp(2.5f), p);
            }
            return;
        }
        double rng = mx - mn;
        if (rng == 0) rng = 1;

        // 折线：只连有效点，缺值点不参与连线。
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1.2f));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(Palette.ACCENT);
        float px = 0, py = 0;
        boolean pen = false;
        for (int i = 0; i < n; i++) {
            Strong.TTraj t = traj.get(i);
            if (t.ch == null || Double.isNaN(t.ch)) { pen = false; continue; }
            float x = xAt(i, n, W), y = yAt(t.ch, mn, rng, H);
            if (pen) cv.drawLine(px, py, x, y, p);
            px = x; py = y; pen = true;
        }
        // 状态圆点叠在折线上。
        for (int i = 0; i < n; i++) {
            Strong.TTraj t = traj.get(i);
            if (t.ch == null || Double.isNaN(t.ch)) continue;
            p.setStyle(Paint.Style.FILL);
            p.setColor(statusColor(t.status));
            cv.drawCircle(xAt(i, n, W), yAt(t.ch, mn, rng, H), dp(2.4f), p);
        }
    }

    private void showTip() {
        if (traj == null || traj.isEmpty()) return;
        StringBuilder b = new StringBuilder();
        for (Strong.TTraj t : traj) {
            if (b.length() > 0) b.append('\n');
            b.append(fmtDay(t.d)).append("  ");
            b.append(t.ch == null ? "—" : signed(t.ch) + "%");
            b.append("  量比 ").append(t.volR == null ? "—" : fmt2(t.volR));
            b.append("  距MA5 ").append(t.vsMa5 == null ? "—" : signed(t.vsMa5) + "%");
        }
        Toast.makeText(getContext(), b.toString(), Toast.LENGTH_LONG).show();
    }

    static String fmtDay(String d) {
        return d != null && d.length() == 8 ? d.substring(4, 6) + "-" + d.substring(6, 8) : (d == null ? "" : d);
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + String.format(Locale.US, "%.2f", v);
    }

    static String fmt2(double v) { return String.format(Locale.US, "%.2f", v); }
}
