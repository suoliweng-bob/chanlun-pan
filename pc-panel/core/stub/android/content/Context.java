package android.content;

import android.content.res.AssetManager;

import java.io.File;

/**
 * PC 端桩：让手机端的算法类在纯 JVM 上跑。
 * 只实现代码里真正用到的四个方法：getFilesDir / getCacheDir / getPackageName / getAssets / getSharedPreferences。
 */
public class Context {

    public static final int MODE_PRIVATE = 0;
    public static final int MODE_APPEND = 1;
    public static final int MODE_WORLD_READABLE = 2;
    public static final int MODE_WORLD_WRITEABLE = 3;

    private static File sFiles = new File("data");
    private static File sAssets = new File("assets");
    private static String sPkg = "com.doubao.chanlun";

    public Context() {
    }

    public Context(File filesDir) {
        sFiles = filesDir;
    }

    /** 启动时指定数据目录与 assets 目录 */
    public static void init(File filesDir, File assetsDir) {
        sFiles = filesDir;
        sAssets = assetsDir;
    }

    public static File filesDirStatic() {
        return sFiles;
    }

    public static File assetsDirStatic() {
        return sAssets;
    }

    public File getFilesDir() {
        if (!sFiles.exists()) sFiles.mkdirs();
        return sFiles;
    }

    public File getCacheDir() {
        File c = new File(sFiles, "cache");
        if (!c.exists()) c.mkdirs();
        return c;
    }

    public File getDir(String name, int mode) {
        File d = new File(sFiles, name);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public String getPackageName() {
        return sPkg;
    }

    public Context getApplicationContext() {
        return this;
    }

    public AssetManager getAssets() {
        return new AssetManager(sAssets);
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return SharedPreferences.of(new File(getFilesDir(), name + ".prefs"));
    }
}
