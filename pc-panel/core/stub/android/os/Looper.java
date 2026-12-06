package android.os;

/**
 * PC 端桩：只有一个"主线程"。
 */
public class Looper {

    private static final Looper MAIN = new Looper();

    public static Looper getMainLooper() {
        return MAIN;
    }

    public static Looper myLooper() {
        return MAIN;
    }

    public static void prepare() {
    }

    public static void loop() {
    }

    public void quit() {
    }
}
