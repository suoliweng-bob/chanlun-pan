package com.doubao.chanlun;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

public class RefreshService extends Service {

    public static final String ACTION_ONCE = "once";
    public static final String ACTION_START = "start";
    public static final String ACTION_STOP = "stop";
    static final int NID = 1001;
    static final String CH = "chanlun_bg";

    Handler h = new Handler(Looper.getMainLooper());
    Runnable loop;
    boolean running = false;
    int autoTick = 0;
    /** 8.40.14：全量刷新互斥——深刷要 20~40 秒，30 秒一轮必然叠两路，两路同时打东财更容易被掐 */
    static volatile boolean busy = false;

    public static void startOnce(Context c) { startOnce(c, false); }

    public static void startOnce(Context c, boolean deep) {
        Intent i = new Intent(c, RefreshService.class);
        i.setAction(ACTION_ONCE);
        i.putExtra("deep", deep);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    /** 9.10.2：单票重刷——只重算这一只，其余沿用缓存（诊断「数据不全」处点按触发） */
    public static void startOnly(Context c, String code) {
        Intent i = new Intent(c, RefreshService.class);
        i.setAction(ACTION_ONCE);
        i.putExtra("deep", true);
        i.putExtra("only", code);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void startAuto(Context c) {
        Intent i = new Intent(c, RefreshService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void stopAuto(Context c) {
        Intent i = new Intent(c, RefreshService.class);
        i.setAction(ACTION_STOP);
        c.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // 9.3.2：后台/小组件也要按配置清单取指，不能只在主页面加载
        Data.loadIdxDefs(this);
        NotificationChannel nc = new NotificationChannel(CH, "盯盘后台", NotificationManager.IMPORTANCE_LOW);
        nc.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(nc);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(act)) {
            running = false;
            if (loop != null) h.removeCallbacks(loop);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NID, buildNotification("加载中…", "正在拉取行情"));
        final boolean deepOnce = intent != null && intent.getBooleanExtra("deep", false);
        final String onlyOnce = intent == null ? null : intent.getStringExtra("only");
        if (ACTION_ONCE.equals(act)) {
            new Thread(new Runnable() {
                @Override public void run() {
                    doRefresh(deepOnce, onlyOnce);
                    if (!Store.auto(RefreshService.this)) {
                        stopForeground(true);
                        stopSelf();
                    }
                }
            }).start();
        } else {
            running = true;
            autoTick = 0;
            if (loop == null) loop = new Runnable() {
                @Override public void run() {
                    final boolean open = Data.isTradingSession();
                    autoTick++;
                    try { PickLocal.maybeRun(RefreshService.this); } catch (Throwable ignore) { }
                    try { ScanEngine.maybeRun(RefreshService.this); } catch (Throwable ignore) { }
                    final boolean deep = autoTick % 2 == 1;   // 每 2 档深刷一次（结构位更新更快），其余快刷
                    final int ivSec = Store.interval(RefreshService.this);
                    // 8.8.0 C 档：交易时段固定 30 秒一次轻量到价；全量重算仍按用户设的间隔
                    final int fullEvery = Math.max(1, ivSec / 30);
                    final boolean full = !open || autoTick == 1 || (autoTick % fullEvery == 0);
                    new Thread(new Runnable() {
                        @Override public void run() {
                            if (!open) {
                                // 9.3.1：收盘定稿。以前这里直接 return，非交易时段再也不刷新，
                                // 于是 15:00 之后打开的一直是盘中最后一轮的数，当天完整收盘数据
                                // 从来没在手机上落过。现在过 15:05 补一次全量深刷，并把日线落盘。
                                if (Data.needSettle(RefreshService.this) && !busy) {
                                    busy = true;
                                    try {
                                        Store.setCacheKeepIdx(RefreshService.this,
                                                Data.refresh(RefreshService.this, true));
                                        Data.markSettled(RefreshService.this);
                                    } catch (Throwable ignore) {
                                    } finally { busy = false; }
                                }
                                // 9.3.2：日线落盘改成「一次补 20 只、补完全齐才记账」。
                                // 池子从 55 扩到 200 时，不会因为一次要拉 200 只而把首轮拖死。
                                if (!busy && Data.needKline(RefreshService.this)) {
                                    if (Data.settleKline(RefreshService.this) == 0)
                                        Data.markKline(RefreshService.this);
                                }
                                WidgetProvider.updateAll(RefreshService.this);
                                return;
                            }
                            // 8.40.14：上一轮全量还没跑完，这一轮不做全量（会叠两路一起打东财），
                            // 退成轻刷——深刷那 40 秒里指数和现价照样每 30 秒更新一次
                            if (full && !busy) { doRefresh(deep); return; }
                            // 8.39.9：轻量档除了个股现价，也顺手把指数刷一遍（多 1 个请求），
                            // 否则指数要等下一次全量，首页横排会长时间不动
                            // 8.40.14：连续两次没取到指数（多半被东财掐了）就退到 90 秒一次，
                            // 一取到立刻恢复 30 秒——越失败打得越勤只会更久刷不出来
                            int ifail = Data.idxFail(RefreshService.this);
                            boolean tickIdxNow = ifail < 2 || autoTick % 3 == 0;
                            if (tickIdxNow) Data.tickIdx(RefreshService.this);
                            if (Data.tickPrices(RefreshService.this)) {
                                WidgetProvider.updateAll(RefreshService.this);
                            }
                        }
                    }).start();
                    long next = open ? 30000L : ivSec * 1000L;
                    if (running) h.postDelayed(this, next);
                }
            };
            h.removeCallbacks(loop);
            h.post(loop);
        }
        return START_STICKY;
    }

    void doRefresh(boolean deep) { doRefresh(deep, null); }

    void doRefresh(boolean deep, String only) {
        if (busy) return;          // 8.40.14：上一轮全量还没跑完就别叠加，两路一起打东财只会互相掐
        busy = true;
        try {
            String json = Data.refresh(this, deep, only);
            // 8.40.14：写回时保留磁盘上更新的指数点位，深刷开始时那份可能已经是 --，
            // 整份覆盖会把期间轻刷取到的中证2000 盖掉
            Store.setCacheKeepIdx(this, json);
        } catch (Exception e) {
            try {
                JSONObject j = new JSONObject(Store.cache(this));
                if (j.length() == 0) throw e;
            } catch (Exception ignore) {
                // 保留旧缓存，仅提示
            }
        } finally {
            busy = false;
        }
        if (deep && only == null) {
            refreshScanPool();                 // 深刷顺带把观察区票的“当前”ZD/ZG 更新一遍
            DiagAlert.afterRefresh(this);       // 9.10.10：全池写诊断流水 + 结构有变推一条
        }
        WidgetProvider.updateAll(this);
        Notification n = buildNotification(summary(), (deep ? "深刷 " : "快刷 ") + Fmt.now());
        getSystemService(NotificationManager.class).notify(NID, n);
    }

    /** 观察区后台刷新：只算日线结构位（每只约 1 个请求），把当前 ZG/ZD 写到行尾 */
    void refreshScanPool() {
        String sp = Store.scanPool(this).trim();
        if (sp.isEmpty()) return;
        int n = 0;
        for (String ln : sp.split("\n")) {
            if (!running && !Store.auto(this)) return;
            String[] p = ln.trim().split("\\|", -1);
            if (p.length < 2 || p[0].length() != 6) continue;
            if (n++ >= 20) break;
            try {
                Data.charWarm(p[0]);   // 顺手预热股性用的 600 根日线（已缓存则直接返回）
                Data.Row r = Data.structOnly(p[0]);
                if (r.err == null && r.zd > 0 && r.zg > 0) Store.scanUpdate(this, p[0], r.zd, r.zg);
            } catch (Exception ignore) { } catch (Throwable ignore) { }
            try { Thread.sleep(160); } catch (Exception ignore) { }
        }
    }

    String summary() {
        try {
            JSONObject j = new JSONObject(Store.cache(this));
            String up = j.optString("updated", "");
            JSONArray ra = j.optJSONArray("rows");
            int bad = 0;
            for (int k = 0; k < ra.length(); k++) {
                JSONObject o = ra.getJSONObject(k);
                double price = o.optDouble("price"), zd = o.optDouble("zd");
                if (zd > 0 && price < zd) bad++;
            }
            return "更新 " + (up.length() >= 16 ? up.substring(11, 16) : "--") + "  破清位 " + bad + " 只";
        } catch (Exception e) {
            return "暂无数据";
        }
    }

    Notification buildNotification(String title, String text) {
        Intent mi = new Intent(this, MainActivity.class);
        PendingIntent mp = PendingIntent.getActivity(this, 3, mi, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        return b.setContentTitle("缠论盯盘 · " + title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_app)
                .setOngoing(true)
                .setContentIntent(mp)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        running = false;
        if (loop != null) h.removeCallbacks(loop);
        super.onDestroy();
    }
}
