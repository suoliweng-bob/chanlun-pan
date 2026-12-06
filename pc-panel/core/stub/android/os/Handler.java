package android.os;

/**
 * PC 端桩：主线程 MessageQueue 不存在，post 直接同步执行。
 */
public class Handler {

    public Handler() {
    }

    public Handler(Looper looper) {
    }

    public boolean post(Runnable r) {
        if (r != null) r.run();
        return true;
    }

    public boolean postDelayed(Runnable r, long delayMillis) {
        if (r != null) r.run();
        return true;
    }

    public void removeCallbacks(Runnable r) {
    }

    public void removeCallbacksAndMessages(Object token) {
    }
}
