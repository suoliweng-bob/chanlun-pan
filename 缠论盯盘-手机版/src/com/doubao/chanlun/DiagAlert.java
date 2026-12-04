package com.doubao.chanlun;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 9.10.10：诊断变化提醒。
 *
 * 两件事：
 * 1）全池写一次诊断流水——原来只有点进详情页才记，没点过的票永远没有历史，变化就无从比较；
 * 2）把「结构变了」的票汇总成一条通知：破位、突破、位置跨区，这三类才推，量资每天在翻不动它。
 *
 * 不推买卖结论，通知正文只写「从哪到哪」。
 */
public class DiagAlert {

    static final int NID = 1002;

    /** 深刷完成后调用：写流水 + 有重要变化就推一条 */
    public static void afterRefresh(Context c) {
        try {
            String cs = Store.cache(c);
            if (cs == null || cs.length() < 2) return;
            JSONObject j = new JSONObject(cs);
            JSONArray rows = j.optJSONArray("rows");
            if (rows == null || rows.length() == 0) return;

            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.getJSONObject(i);
                String code = o.optString("code", "");
                if (code.isEmpty()) continue;
                Diagnose d = Diagnose.of(o);
                if (d.thin) continue;
                String prev = Store.lastSub(c, code);
                Store.diagLog(c, code, d.sub, o.optDouble("price", 0));   // 全池也记，不再只记点开过的
                if (!prev.isEmpty() && !prev.equals(d.sub)) Store.markChanged(c, code);  // 留到用户看过
                Store.setLastSub(c, code, d.sub);                          // 9.10.16：基线与流水同步推进
                if (prev.isEmpty() || prev.equals(d.sub)) continue;
                if (!important(prev, d.sub)) continue;
                if (n >= 5) continue;
                sb.append("\n").append(o.optString("name", code)).append(" ").append(code)
                        .append("：").append(brief(prev)).append(" → ").append(brief(d.sub));
                n++;
            }
            if (n == 0) return;
            String day = Fmt.now().substring(0, 10);
            if (day.equals(Store.diagAlertDay(c))) return;    // 一天只推一次，别每轮深刷都响
            Store.setDiagAlertDay(c, day);
            notify(c, n, sb.toString());
        } catch (Throwable ignore) {
        }
    }

    /** 只推结构类变化：破位、突破、位置跨区。量资方向翻转不推——每天翻，推了等于没推 */
    static boolean important(String a, String b) {
        String a1 = a.contains("·") ? a.substring(0, a.indexOf('·')).trim() : a.trim();
        String b1 = b.contains("·") ? b.substring(0, b.indexOf('·')).trim() : b.trim();
        if (!a1.equals(b1)) return true;                    // 位置档变了
        if (b1.contains("已破") || b1.contains("上沿之上")) return true;
        return false;                                       // 只有量资变了，不推
    }

    /** 通知里去掉量资那段，只留位置档——一行能多塞两只票 */
    static String brief(String s) {
        int p = s.indexOf('·');
        return p > 0 ? s.substring(0, p).trim() : s;
    }

    static void notify(Context c, int n, String body) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    RefreshService.CH, "盯盘后台", NotificationManager.IMPORTANCE_LOW));
        }
        Intent i = new Intent(c, DiagListActivity.class);
        int fl = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent p = PendingIntent.getActivity(c, 9, i, fl);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, RefreshService.CH)
                : new Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle(n + " 只票诊断结构有变")
                .setContentText("点开看全池比较（只陈述变化，不判断好坏）")
                .setStyle(new Notification.BigTextStyle().bigText(
                        n + " 只票诊断结构有变" + body + "\n\n只陈述「从哪到哪」，不判断好坏。"))
                .setAutoCancel(true)
                .setContentIntent(p);
        nm.notify(NID, b.build());
    }
}
