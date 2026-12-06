package com.doubao.chanlun;

import android.content.Context;

/**
 * 8.39.0：数据新鲜度的唯一出口。
 *
 * 之前「数据新不新」有三套算法，各算各的：
 *   1. 首页徽标 WrSync.freshBadge()  —— 看四类文件的日期戳，比谁最新；
 *   2. 状态行 Store.last()          —— 只看本机上次刷新时间，跟表日期无关；
 *   3. 设置页版本行 WrSync.status()  —— 罗列表版本/口径/分桶/闸门，不告诉你落没落后。
 * 三者可以同时给出互相矛盾的结论（表是前天的，但十分钟前刚刷新过 → 徽标说落后，状态行说「上次刷新 10 分钟前」像很新）。
 *
 * 现在事实只在这里算一次，三个位置各自取自己那一层：
 *   head()   —— 徽标，一句话 + 是否最新（给 renderFresh 上色）
 *   line()   —— 一行摘要，管道符分段（给设置页版本行、toast）
 *   detail() —— 逐项点名，缺哪类、落后几天（给「关于/诊断」和长按查看）
 *
 * 只读常量与本地 prefs，不发请求，可在任意线程调用。
 */
public final class Fresh {

    /** 四类随表下发的数据文件，顺序与 dates() 一一对应 */
    public static final String[] NAMES = {"胜率表", "分桶", "闸门", "名单"};

    private Fresh() { }

    /** 四类文件各自的 8 位日期戳；取不到给空串（表示「这类没载入」） */
    public static String[] dates() {
        return new String[]{
                WrSync.dateHead(Data.TBL_VER, 0),        // 20261130-braw...
                WrSync.dateHead(Data.BUCKET_VER, 7),     // BUCKET-20261130-...
                WrSync.dateHead(Data.REGIME_DATE, 0),    // 20261130
                WrSync.dateHead(Data.PKDAY, 0)           // 20261130
        };
    }

    /** 四类里最新的那一天；全缺返回空串 */
    public static String latest() {
        String latest = "";
        for (String d : dates()) {
            if (d.isEmpty()) continue;
            if (d.compareTo(latest) > 0) latest = d;
        }
        return latest;
    }

    /** 已载入的类数 */
    public static int loaded() {
        int n = 0;
        for (String d : dates()) if (!d.isEmpty()) n++;
        return n;
    }

    /** 四类同版到最新——徽标上色、门禁断言都以这个为准 */
    public static boolean sameVer() {
        String[] ds = dates();
        return loaded() == ds.length && allEq(ds);
    }

    private static boolean allEq(String[] ds) {
        for (String d : ds) if (!d.equals(ds[0])) return false;
        return true;
    }

    /** 徽标文案：✓ 开头即「全到最新」，其余都算需要用户看一眼 */
    public static String head(Context c) {
        String[] ds = dates();
        String latest = latest();
        int have = loaded();
        if (have == 0) return "⚠ 数据尚未载入";
        if (have < ds.length) return "⚠ 有文件未载入（" + (ds.length - have) + " 类缺失）";
        if (allEq(ds)) return "✓ 数据已最新 · " + latest;
        StringBuilder bad = new StringBuilder();
        for (int i = 0; i < ds.length; i++) {
            if (ds[i].equals(latest)) continue;
            if (bad.length() > 0) bad.append("、");
            bad.append(NAMES[i]).append(" ").append(ds[i]);
        }
        return "⚠ 未同版：落后 " + bad + "（应到 " + latest + "）";
    }

    /** 一行摘要：可见的三件事一次说完——哪天、哪份表/口径、分桶闸门有没有 */
    public static String line(Context c) {
        return "数据 " + (latest().isEmpty() ? "未载入" : latest())
                + "｜表 " + Data.TBL_VER + "（" + Data.biShort()
                + (Data.WR_CAL.isEmpty() ? "" : "，" + Data.WR_CAL) + "）"
                + "｜分桶 " + WrSync.bucketState(c)
                + "｜闸门 " + WrSync.regimeState(c);
    }

    /** 逐项明细：谁落后、谁没载入、本机上次刷新到几点，都在这里，只此一份 */
    public static String detail(Context c) {
        String[] ds = dates();
        String latest = latest();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ds.length; i++) {
            if (b.length() > 0) b.append("\n");
            b.append(NAMES[i]).append("：");
            if (ds[i].isEmpty()) {
                b.append("未载入");
            } else {
                b.append(ds[i]);
                if (!latest.isEmpty()) {
                    if (ds[i].equals(latest)) b.append("（最新）");
                    else b.append("（落后 ").append(gapDays(ds[i], latest)).append(" 天）");
                }
            }
        }
        long last = Store.last(c);
        b.append("\n本机上次刷新：").append(last == 0 ? "尚未刷新"
                : new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(last)));
        return b.toString();
    }

    /** 两个 20261130 形式日期差几天；解析失败给 0（宁可不说，也不错说） */
    static int gapDays(String from, String to) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd");
            f.setLenient(false);
            long a = f.parse(from).getTime(), z = f.parse(to).getTime();
            return (int) Math.max(0, Math.round((z - a) / 86400000.0));
        } catch (Exception e) {
            return 0;
        }
    }
}
