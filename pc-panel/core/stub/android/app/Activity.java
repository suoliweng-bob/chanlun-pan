package android.app;

import android.content.Context;

/**
 * PC 端桩：Data 里有两个切笔口径的开关方法以 Activity 为参数（内部只用 SharedPreferences）。
 */
public class Activity extends Context {

    public Activity() {
        super();
    }

    public void runOnUiThread(Runnable r) {
        if (r != null) r.run();
    }

    public void finish() {
    }

    public void setTitle(CharSequence s) {
    }

    public android.content.Context getApplicationContext() {
        return this;
    }
}
