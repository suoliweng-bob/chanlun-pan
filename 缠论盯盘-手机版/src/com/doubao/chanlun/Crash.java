package com.doubao.chanlun;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 10.7.4：崩溃留痕。
 *
 * 云上没有真机也没有 adb，用户一报「直接退出」我拿不到任何一行堆栈，
 * 只能靠猜——猜错一次就是又发一版。这里把未捕获异常的堆栈写到应用私有目录，
 * 下次打开时首页先摊出来给人看，一眼就知道是哪一行、什么异常。
 * 只在自家进程里兜底，不 try/catch 吞异常：该崩还是崩，只是崩之前把话留下。
 */
public class Crash {
    static final String F = "crash.txt";
    /** 10.7.17：崩之前最后落在哪个页面/哪一步。堆栈只告诉你哪一行，不告诉你用户在干什么 */
    static volatile String where = "启动";

    /** 每进一个页面/关键步骤记一笔，开销只有一个字段赋值 */
    public static void note(String s) { where = s == null ? "" : s; }

    public static void install(final Context c) {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    PrintWriter pw = new PrintWriter(sw);
                    pw.println("time=" + Fmt.now());
                    pw.println("thread=" + t.getName());
                    pw.println("where=" + where);
                    try {
                        android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                        pw.println("version=" + pi.versionName + " (" + pi.versionCode + ")");
                    } catch (Throwable ignore) { pw.println("version=?"); }
                    try {
                        pw.println("device=" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                                + " / Android " + android.os.Build.VERSION.RELEASE + " / SDK " + android.os.Build.VERSION.SDK_INT);
                    } catch (Throwable ignore) { }
                    try {
                        Runtime rt = Runtime.getRuntime();
                        long mx = rt.maxMemory() / 1048576, used = (rt.totalMemory() - rt.freeMemory()) / 1048576;
                        pw.println("mem=" + used + "MB / 上限 " + mx + "MB");
                    } catch (Throwable ignore) { }
                    e.printStackTrace(pw);
                    pw.flush();
                    FileOutputStream fo = new FileOutputStream(new File(c.getFilesDir(), F), false);
                    fo.write(sw.toString().getBytes("UTF-8"));
                    fo.close();
                } catch (Throwable ignore) { }
                if (old != null) old.uncaughtException(t, e);
            }
        });
    }

    public static String last(Context c) {
        try {
            File f = new File(c.getFilesDir(), F);
            if (!f.exists()) return "";
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(b);
            in.close();
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
        } catch (Throwable t) { return ""; }
    }

    public static void clear(Context c) {
        try { new File(c.getFilesDir(), F).delete(); } catch (Throwable ignore) { }
    }
}
