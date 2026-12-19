package com.doubao.chanlun;

/**
 * 11.21.11：目的地表。
 *
 * 11.21.8 把跳转收进 Router 之后，「怎么跳」统一了，但「谁有资格跳到哪」还散在 22 个文件里：
 * 同一个页面可能有五六个入口（详情页实测 17 个来源），时间一长就会长出「首页一个、设置里又一个、
 * 帮助里再来一个」的重复入口——用户看到的是同一件事有三扇门，代码里则是没人知道哪扇是正门。
 *
 * 这张表把每个目的地登记成一行：唯一的正门（canonical）+ 允许的上下文入口。含义分两层：
 *   · 正门：这个功能在正常流程里从哪进——帮助页「页面入口表」直接按这一列渲染；
 *   · 上下文入口：用户当时正在看别的页面，顺手点进去也合理（详情页从板块、龙虎榜进），
 *     这类不算重复入口，但必须写进表里，没登记就进不来（门禁 F-226 会拦）。
 *
 * 只登记事实，不改跳转行为：Router 该怎么跳还是怎么跳；新增调用点若不在表内，构建直接失败，
 * 逼着改的人先想清楚「这是正门还是上下文」，而不是随手再开一个入口。
 *
 * 同页跳自身（板块页换板块名、主题页换主题、口径切换回首页）不需要登记，属刷新自身。
 */
final class NavDest {

    /**
     * 列：0 入口方法（Router 里的方法名）｜1 目标页面｜2 唯一正门｜3 中文名｜4.. 允许的上下文入口
     * 同一目标页可以有多个入口方法（detail / detailFor 是 Activity 与 Context 两种签名）。
     */
    static final String[][] T = {
            // 首页与启动壳
            {"launchFor", "MainActivity", "系统", "启动壳", "RefreshService"},
            {"main", "StMainActivity", "MainActivity", "首页", "SettingsActivity"},
            {"mainFor", "StMainActivity", "MainActivity", "首页"},
            // 每天的主线
            {"pick", "StPickActivity", "StMainActivity", "名单"},
            {"scan", "StScanActivity", "StMainActivity", "重新扫描", "StScanPoolActivity"},
            {"scanPool", "StScanPoolActivity", "StMainActivity", "观察区", "StScanActivity"},
            {"list", "StListActivity", "StMainActivity", "自选对比", "StDetailActivity"},
            {"listFor", "StListActivity", "StMainActivity", "自选对比", "WidgetProvider"},
            {"track", "StTrackActivity", "StMainActivity", "追踪"},
            {"tac", "StTacActivity", "StMainActivity", "战法库"},
            {"tacTrack", "StTacTrackActivity", "StTacActivity", "战法追踪"},
            {"strong", "StrongActivity", "StMainActivity", "强势观察"},
            {"demon", "DemonActivity", "StMainActivity", "妖股池"},
            // 行情与外盘
            {"detail", "StDetailActivity", "StPickActivity", "个股详情",
                    "BlockActivity", "DiagSheet", "HistoryActivity", "LhbActivity", "ScanLogActivity",
                    "StCompareActivity", "StListActivity", "StMainActivity", "StScanActivity",
                    "StScanPoolActivity", "StTacActivity", "StTrackActivity", "ThemeActivity",
                    "StrongActivity", "DemonActivity"},
            {"detailFor", "StDetailActivity", "StPickActivity", "个股详情", "WidgetProvider"},
            {"compare", "StCompareActivity", "StScanActivity", "双口径对比"},
            {"scanLog", "ScanLogActivity", "StScanPoolActivity", "扫描日志", "StTrackActivity"},
            {"lhb", "LhbActivity", "StMainActivity", "龙虎榜", "BlockActivity", "StDetailActivity"},
            {"block", "BlockActivity", "StMainActivity", "板块", "LhbActivity", "ThemeActivity", "StrongActivity"},
            {"blockFor", "BlockActivity", "StMainActivity", "板块", "Ui"},
            {"index", "IndexActivity", "StMainActivity", "指数"},
            // 设置与说明
            {"settings", "SettingsActivity", "StMainActivity", "设置", "BlockActivity"},
            {"help", "HelpActivity", "SettingsActivity", "帮助", "StMainActivity"},
            {"history", "HistoryActivity", "StMainActivity", "历史"},
            {"theme", "ThemeActivity", "StMainActivity", "主题", "BlockActivity"},
            {"diag", "DiagListActivity", "SettingsActivity", "数据诊断", "StMainActivity"},
            {"diagFor", "DiagListActivity", "SettingsActivity", "数据诊断", "DiagAlert"},
    };

    /** 表外来源的中文名：它们不是页面，但确实是入口（桌面小件、板块胶囊、后台服务），帮助页要读得懂 */
    static final String[][] EDGE = {
            {"MainActivity", "启动壳"},
            {"WidgetProvider", "桌面小件"},
            {"Ui", "板块胶囊"},
            {"DiagSheet", "诊断弹层"},
            {"DiagAlert", "诊断提醒"},
            {"RefreshService", "后台服务"},
    };

    private NavDest() { }

    /** 按入口方法找行；找不到返回 null（门禁会因此失败） */
    static String[] row(String route) {
        if (route == null) return null;
        for (String[] r : T) if (route.equals(r[0])) return r;
        return null;
    }

    /** 入口方法 → 目标页面简单类名 */
    static String targetOfRoute(String route) {
        String[] r = row(route);
        return r == null ? "" : r[1];
    }

    /** 目标页面 → 唯一正门（多个入口方法指向同一页时取第一条登记） */
    static String canonical(String dest) {
        for (String[] r : T) if (r[1].equals(dest)) return r[2];
        return "";
    }

    /** 目标页面 → 中文名；表外来源（桌面小件等）也翻成中文，翻不到就用原名 */
    static String label(String dest) {
        for (String[] r : T) if (r[1].equals(dest)) return r[3];
        for (String[] e : EDGE) if (e[0].equals(dest)) return e[1];
        return dest;
    }

    /**
     * 这次跳转允不允许：同页跳自身、正门、或表里登记过的上下文入口。
     * 只做判断，不改行为——真正拦人的是构建门禁，运行时不做拦截（避免一个登记漏项就让页面点不开）。
     */
    static boolean allowed(String from, String dest) {
        if (from == null || dest == null || from.isEmpty() || dest.isEmpty()) return false;
        if (from.equals(dest)) return true;
        for (String[] r : T) {
            if (!r[1].equals(dest)) continue;
            if (from.equals(r[2])) return true;
            for (int k = 4; k < r.length; k++) if (from.equals(r[k])) return true;
        }
        return false;
    }

    /**
     * 帮助页「页面入口表」正文：每个页面一行，先给正门，再给上下文入口。
     * 只读 T，不另存一份文案——否则表改了说明不改，两份又对不上。
     */
    static String[] mapLines() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        java.util.List<String> seen = new java.util.ArrayList<String>();
        for (String[] r : T) {
            String dest = r[1];
            if (seen.contains(dest)) continue;   // detail / detailFor 同一页只出一行
            seen.add(dest);
            StringBuilder sb = new StringBuilder();
            sb.append(label(dest)).append(" ← ").append(label(r[2]));
            java.util.List<String> ctx = new java.util.ArrayList<String>();
            for (String[] x : T) {
                if (!x[1].equals(dest)) continue;
                for (int k = 4; k < x.length; k++) {
                    String nm = label(x[k]);
                    if (!nm.equals(x[k]) && !ctx.contains(nm)) ctx.add(nm);
                }
            }
            if (!ctx.isEmpty()) {
                sb.append("（也可从 ");
                for (int i = 0; i < ctx.size(); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(ctx.get(i));
                }
                sb.append(" 进）");
            }
            out.add(sb.toString());
        }
        return out.toArray(new String[0]);
    }
}
