package com.doubao.chanlun;

import android.app.Activity;
import android.content.Intent;

/**
 * 页面路由：口径 → 页面类。
 *
 * 8.39.0 起口径不再对应两套页面代码：原先 Zz*（6% 阈值）与 St*（严格笔）是同一份逻辑的两个副本，
 * 逐行 diff 后差异只有类名（详情页 2,189 行差 60 行，全是 Xxx.this），而两边运行时都读 Data.BID。
 * 合并成一套后，本类七个功能面恒定返回同一个类，口径完全由 Data.BID 决定；
 * 这样改一处即两口径同步，也才对得上「代码一份 / 数据两份 / 开关一处」的既有约定。
 *
 * 约定不变：页面里不许写 if (BID == 1) 自己挑类，也不许硬编码 new Intent(..., Xxx.class)，一律走这里。
 */
class Router {
    static final int K_TRACK = 1, K_SCAN = 2, K_SCANPOOL = 3, K_LIST = 4,
            K_TAC = 5, K_DETAIL = 6, K_MAIN = 7, K_COMPARE = 8, K_SCANLOG = 9, K_PICK = 10;

    /** d 保留在签名里是为了不改调用点；页面已合并成一套，口径只由 Data.BID 决定 */
    static Class<?> of(int kind, int d) {
        switch (kind) {
            case K_TRACK:    return StTrackActivity.class;
            case K_SCAN:     return StScanActivity.class;
            case K_SCANPOOL: return StScanPoolActivity.class;
            case K_LIST:     return StListActivity.class;
            case K_TAC:      return StTacActivity.class;
            case K_DETAIL:   return StDetailActivity.class;
            case K_MAIN:     return StMainActivity.class;
            case K_COMPARE:  return StCompareActivity.class;
            case K_SCANLOG:  return ScanLogActivity.class;
            case K_PICK:     return StPickActivity.class;
            default:         return null;
        }
    }

    /** 跳到同一功能面的另一套（口径由 d 指定） */
    static Intent same(Activity a, int d, int kind) {
        Class<?> c = of(kind, d);
        return c == null ? null : new Intent(a, c);
    }

    /** 带股票代码的跳转（详情页用） */
    static Intent detail(Activity a, int d, String code) {
        Intent i = new Intent(a, of(K_DETAIL, d));
        i.putExtra("code", code);
        return i;
    }


    /** 通知、桌面小件这类没有 Activity 的地方用：按当前口径拼 Intent（可能要 NEW_TASK） */
    static Intent detailFor(android.content.Context c, String code) {
        Intent i = new Intent(c, of(K_DETAIL, Data.BID));
        i.putExtra("code", code);
        return i;
    }


    static Intent listFor(android.content.Context c) { return new Intent(c, of(K_LIST, Data.BID)); }

    // ---- 便捷入口：一律按当前口径 ----
    static Intent track(Activity a) { return same(a, Data.BID, K_TRACK); }
    static Intent scan(Activity a) { return same(a, Data.BID, K_SCAN); }
    static Intent scanPool(Activity a) { return same(a, Data.BID, K_SCANPOOL); }
    static Intent list(Activity a) { return same(a, Data.BID, K_LIST); }
    static Intent tac(Activity a) { return same(a, Data.BID, K_TAC); }
    static Intent compare(Activity a) { return same(a, Data.BID, K_COMPARE); }
    static Intent scanLog(Activity a) { return same(a, Data.BID, K_SCANLOG); }
    /** 11.6.0：今日名单整页。名单内容来自 Data.PKP，不需要传参，口径由 Data.BID 决定 */
    static Intent pick(Activity a) { return same(a, Data.BID, K_PICK); }
    static Intent detail(Activity a, String code) { return detail(a, Data.BID, code); }

    // ---- 11.21.8：外围页面（设置/诊断/帮助/历史/主题/资金/板块/指数/战法追踪/首页）也走这里 ----
    // 原先这十页在各自调用点各写一遍 new Intent(..., XxxActivity.class)，共 32 处，谁都能随手改目的地。
    // 归到 Router 之后，门禁可以断言「除本文件外出现跨页 XxxActivity.class 即失败」。
    static Intent settings(Activity a) { return new Intent(a, SettingsActivity.class); }
    static Intent diag(Activity a) { return new Intent(a, DiagListActivity.class); }
    static Intent diagFor(android.content.Context c) { return new Intent(c, DiagListActivity.class); }
    static Intent help(Activity a) { return new Intent(a, HelpActivity.class); }
    static Intent history(Activity a) { return new Intent(a, HistoryActivity.class); }
    static Intent theme(Activity a) { return new Intent(a, ThemeActivity.class); }
    static Intent lhb(Activity a) { return new Intent(a, LhbActivity.class); }
    static Intent block(Activity a) { return new Intent(a, BlockActivity.class); }
    static Intent blockFor(android.content.Context c) { return new Intent(c, BlockActivity.class); }
    static Intent index(Activity a, int idx) {
        Intent i = new Intent(a, IndexActivity.class);
        i.putExtra("idx", idx);
        return i;
    }
    static Intent tacTrack(Activity a) { return new Intent(a, StTacTrackActivity.class); }
    /** 2026-12-15：强势观察榜（回踩承接 / 首阴回调），第三套独立口径 */
    static Intent strong(Activity a) { return new Intent(a, StrongActivity.class); }
    /** 2026-12-18：妖股池独立台账（分层 / 四态 / 轨迹，只读观察，与强榜三池隔离） */
    static Intent demon(Activity a) { return new Intent(a, DemonActivity.class); }
    /** 首页自身实例（回首页/桌面小件/通知），不带参数，调用方自己加 flags 与 extras */
    static Intent main(Activity a) { return new Intent(a, StMainActivity.class); }
    static Intent mainFor(android.content.Context c) { return new Intent(c, StMainActivity.class); }
    /** 通知壳用的启动页 */
    static Intent launchFor(android.content.Context c) { return new Intent(c, MainActivity.class); }
}
