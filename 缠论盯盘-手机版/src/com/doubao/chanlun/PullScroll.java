package com.doubao.chanlun;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.ScrollView;

/**
 * 11.19.1：下拉刷新（不引依赖）。
 * 项目里没有 androidx，SwipeRefreshLayout 用不了，所以自己看手势：
 * 只要「已经在顶部 + 手指往下拖超过 72dp」，抬手就算一次刷新。
 * 关键是不消费事件——照常把事件交给 ScrollView，点点点、滑动、点卡片都不受影响，
 * 只在 ACTION_UP 那一瞬判断要不要补一次拉表。够用，且不会把列表点击搞坏。
 */
public class PullScroll extends ScrollView {

    public interface OnPull { void onPull(); }
    public interface OnMove { void onMove(int y); }

    private OnPull cb;
    private OnMove mv;
    private float downY;
    private boolean armed;
    private final int TH;

    public PullScroll(Context c) {
        super(c);
        TH = Ui.dp(c, 72);
        setFillViewport(true);
    }

    public void setOnPull(OnPull p) { cb = p; }

    public void setOnMove(OnMove m) { mv = m; }

    @Override protected void onScrollChanged(int x, int y, int ox, int oy) {
        super.onScrollChanged(x, y, ox, oy);
        if (mv != null) { try { mv.onMove(y); } catch (Throwable ignore) { } }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        try {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = e.getY(); armed = false; break;
                case MotionEvent.ACTION_MOVE:
                    if (getScrollY() <= 0 && e.getY() - downY > TH) armed = true;
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean fire = armed && getScrollY() <= 0
                            && e.getActionMasked() == MotionEvent.ACTION_UP;
                    armed = false;
                    if (fire && cb != null) cb.onPull();
                    break;
                default: break;
            }
        } catch (Throwable ignore) { }
        return super.onTouchEvent(e);
    }
}
