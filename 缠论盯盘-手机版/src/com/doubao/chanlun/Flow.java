package com.doubao.chanlun;

import android.view.View;
import android.widget.LinearLayout;

/** 8.39.1：极简流式布局——胶囊放不下就折行，不再横向溢出；只用于一排胶囊，不做通用组件。
 *  8.39.6：从 StDetailActivity 内部类外移（D-10 收尾）。纯搬移，方法体一字未改。 */
class Flow extends android.view.ViewGroup {
    Flow(android.content.Context c) { super(c); }
    /** 10.7.9：闪退根因。原来没写这三个方法，addView 传进来没设 LayoutParams 的子 View 时，
     *  ViewGroup 默认生成的是 ViewGroup.LayoutParams，onMeasure 里强转 LinearLayout.LayoutParams 就抛
     *  ClassCastException——测量发生在布局阶段，try/catch 包不住，整页直接崩。
     *  池行新加的 pcell() 正好是「不设 LayoutParams 的 TextView」，所以 10.7.2 一加就崩。 */
    @Override protected android.view.ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
    @Override protected boolean checkLayoutParams(android.view.ViewGroup.LayoutParams p) {
        return p instanceof LinearLayout.LayoutParams;
    }
    @Override protected android.view.ViewGroup.LayoutParams generateLayoutParams(android.view.ViewGroup.LayoutParams p) {
        return new LinearLayout.LayoutParams(p);
    }
    /** 拿边距：拿不到就按 0 处理，绝不强转 */
    static LinearLayout.LayoutParams lp(View ch) {
        android.view.ViewGroup.LayoutParams p = ch.getLayoutParams();
        return p instanceof LinearLayout.LayoutParams ? (LinearLayout.LayoutParams) p : null;
    }
    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        int maxW = Math.max(0, w - getPaddingLeft() - getPaddingRight());
        int lineW = 0, lineH = 0, totalH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            measureChild(ch, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            LinearLayout.LayoutParams lp = lp(ch);
            int mw = lp == null ? 0 : lp.leftMargin + lp.rightMargin;
            int cw = ch.getMeasuredWidth();
            int chh = ch.getMeasuredHeight() + (lp == null ? 0 : lp.topMargin + lp.bottomMargin);
            if (lineW > 0 && lineW + cw + mw > maxW) { totalH += lineH; lineW = 0; lineH = 0; }
            lineW += cw + mw;
            if (chh > lineH) lineH = chh;
        }
        totalH += lineH;
        setMeasuredDimension(w, totalH + getPaddingTop() + getPaddingBottom());
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int maxW = Math.max(0, r - l - getPaddingLeft() - getPaddingRight());
        int x = getPaddingLeft(), y = getPaddingTop(), lineH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            LinearLayout.LayoutParams lp = lp(ch);
            int ml = lp == null ? 0 : lp.leftMargin, mt = lp == null ? 0 : lp.topMargin;
            int mw = lp == null ? 0 : lp.leftMargin + lp.rightMargin;
            int cw = ch.getMeasuredWidth();
            if (x > getPaddingLeft() && x + cw + mw - getPaddingLeft() > maxW) {
                x = getPaddingLeft(); y += lineH; lineH = 0;
            }
            ch.layout(x + ml, y + mt, x + ml + cw, y + mt + ch.getMeasuredHeight());
            x += cw + mw;
            int chh = ch.getMeasuredHeight() + (lp == null ? 0 : lp.topMargin + lp.bottomMargin);
            if (chh > lineH) lineH = chh;
        }
    }
}
