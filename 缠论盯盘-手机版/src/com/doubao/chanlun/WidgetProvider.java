package com.doubao.chanlun;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class WidgetProvider extends AppWidgetProvider {

    public static final String ACTION_REFRESH = "com.doubao.chanlun.REFRESH";
    public static final String ACTION_PREV = "com.doubao.chanlun.WG_PREV";
    public static final String ACTION_NEXT = "com.doubao.chanlun.WG_NEXT";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) render(ctx, mgr, id);
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            RefreshService.startOnce(ctx, false);   // 卡片刷新＝快刷（1-2 秒）
            updateAll(ctx);
        } else if (ACTION_PREV.equals(intent.getAction())) {
            int p = Store.prefs(ctx).getInt("wg_page", 0);
            Store.prefs(ctx).edit().putInt("wg_page", Math.max(0, p - 1)).apply();
            updateAll(ctx);
        } else if (ACTION_NEXT.equals(intent.getAction())) {
            int p = Store.prefs(ctx).getInt("wg_page", 0);
            Store.prefs(ctx).edit().putInt("wg_page", p + 1).apply();
            updateAll(ctx);
        }
    }

    public static void updateAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, WidgetProvider.class));
        for (int id : ids) render(ctx, mgr, id);
    }

    static int[] BAR = {R.id.w1, R.id.w2, R.id.w3, R.id.w4, R.id.w5, R.id.w6, R.id.w7, R.id.w8, R.id.w9, R.id.w10, R.id.w11, R.id.w12, R.id.w13, R.id.w14};
    static int[] TA = {R.id.t1a, R.id.t2a, R.id.t3a, R.id.t4a, R.id.t5a, R.id.t6a, R.id.t7a, R.id.t8a, R.id.t9a, R.id.t10a, R.id.t11a, R.id.t12a, R.id.t13a, R.id.t14a};
    static int[] TB = {R.id.t1b, R.id.t2b, R.id.t3b, R.id.t4b, R.id.t5b, R.id.t6b, R.id.t7b, R.id.t8b, R.id.t9b, R.id.t10b, R.id.t11b, R.id.t12b, R.id.t13b, R.id.t14b};

    static void render(Context ctx, AppWidgetManager mgr, int id) {
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_main);

        // 点击标题 -> 主界面
        Intent mi = Router.listFor(ctx);
        PendingIntent mp = PendingIntent.getActivity(ctx, 1, mi, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_title, mp);

        // 刷新按钮
        Intent ri = new Intent(ctx, WidgetProvider.class);
        ri.setAction(ACTION_REFRESH);
        PendingIntent rp = PendingIntent.getBroadcast(ctx, 2, ri, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_btn, rp);

        // 翻页（桌面小部件不能滑动，用左右箭头换页）
        Intent pi = new Intent(ctx, WidgetProvider.class);
        pi.setAction(ACTION_PREV);
        Intent ni = new Intent(ctx, WidgetProvider.class);
        ni.setAction(ACTION_NEXT);
        v.setOnClickPendingIntent(R.id.w_prev, PendingIntent.getBroadcast(ctx, 3, pi, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.w_next, PendingIntent.getBroadcast(ctx, 4, ni, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        String cache = Store.cache(ctx);
        String tm = "--";
        String idx = "--";
        List<JSONObject> rows = new ArrayList<>();
        try {
            JSONObject j = new JSONObject(cache);
            String up = j.optString("updated", "");
            tm = up.length() >= 16 ? up.substring(11, 16) : "--";
            StringBuilder sb = new StringBuilder();
            JSONArray ia = j.optJSONArray("idx");
            // 8.39.9：缓存里的 idx 已扩到 5 支（含沪深300、中证2000），小组件只有一行宽，
            // 只放前三大指数；要看全部走 APP 首页或指数页
            for (int k = 0; k < ia.length() && k < 3; k++) {
                JSONObject o = ia.getJSONObject(k);
                double wp = o.optDouble("price");
                if (wp <= 0) continue;               // 这轮没取到的占位（price=-1），别在小部件印 -1.00
                if (sb.length() > 0) sb.append("  ");
                sb.append(o.optString("name")).append(" ")
                        .append(Fmt.fmt(o.optDouble("price"), 2)).append(" ")
                        .append(pct(o.optDouble("chgp")));
            }
            idx = sb.toString();
            JSONArray ra = j.optJSONArray("rows");
            for (int k = 0; k < ra.length(); k++) {
                JSONObject o = ra.getJSONObject(k);
                if (o.has("err")) continue;
                if (o.optInt("tmp", 0) == 1) continue;   // 详情页临时算的池外票，不进小组件（以前会被当成已加池）
                rows.add(o);
            }
        } catch (Exception ignore) { }

        final java.util.HashSet<String> pins = new java.util.HashSet<String>();
        for (String[] pr : Data.poolList(ctx)) if ("1".equals(pr[2])) pins.add(pr[0]);

        // 固定置顶 → 破位/触发 → 评分
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                boolean pa = pins.contains(a.optString("code")), pb = pins.contains(b.optString("code"));
                if (pa != pb) return pa ? -1 : 1;
                return rank(b, ctx) - rank(a, ctx);
            }
        });

        v.setTextViewText(R.id.w_time, tm + " · 自动" + (Store.auto(ctx) ? Store.interval(ctx) + "s" : "关"));
        v.setTextViewText(R.id.w_idx, idx);

        // 卡片高度自适应：按实际格子高度算能放几只（约 46dp/行）
        int minH = 0;
        try {
            android.os.Bundle op = mgr.getAppWidgetOptions(id);
            minH = op.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
        } catch (Exception ignore) { }
        int show = minH > 0 ? (minH - 50) / 40 : 6;
        if (show < 3) show = 3;
        if (show > 14) show = 14;

        int total = rows.isEmpty() ? 1 : (rows.size() + show - 1) / show;
        int page = Store.prefs(ctx).getInt("wg_page", 0);
        if (page > total - 1) page = total - 1;
        if (page < 0) page = 0;
        v.setTextViewText(R.id.w_time, tm + "  " + (page + 1) + "/" + total
                + (Store.auto(ctx) ? "" : " · 自动关"));

        for (int i = 0; i < 14; i++) {
            int k = page * show + i;
            if (k < rows.size() && i < show) {
                JSONObject o = rows.get(k);
                String st = o.optString("status");
                int nc = statusColor(st);
                double price = o.optDouble("price");
                double chg = o.optDouble("chgp");
                boolean up = chg >= 0;
                int pc = up ? Palette.UP : Palette.DOWN;
                double zg = o.optDouble("zg"), zd = o.optDouble("zd"), ma20 = o.optDouble("ma20"), tg = o.optDouble("target");
                int score = o.optInt("score");

                StringBuilder a = new StringBuilder();
                String gp0 = Store.group(ctx, o.optString("code"));
                if ("main".equals(gp0)) a.append("主·");
                else if ("watch".equals(gp0)) a.append("观·");
                else if ("board".equals(gp0)) a.append("板·");
                a.append(o.optString("name")).append("  ");
                a.append(Fmt.fmt(price, 2)).append("  ").append(pct(chg)).append("  ").append(score);
                String ind = o.optString("ind", "");
                if (!ind.isEmpty()) a.append("  ").append(shortName(ind)).append(" ").append(pct(o.optDouble("bchg")));
                a.append(" ›");
                v.setTextViewText(TA[i], a.toString());
                v.setTextColor(TA[i], nc);

                StringBuilder b = new StringBuilder();
                JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
                if (su != null && su.length() > 0) b.append("支").append(Fmt.fmt(su.optDouble(0), 2));
                if (re != null && re.length() > 0) b.append(" 压").append(Fmt.fmt(re.optDouble(0), 2));
                double zd30 = o.optDouble("zd30");
                if (zd30 > 0) b.append(" 清短").append(Fmt.fmt(zd30, 2)).append(price < zd30 ? "破" : "");
                if (zd > 0) {
                    double zdOld = o.optDouble("zd0");
                    String zdir = "";
                    if (zdOld > 0 && Math.abs(zd - zdOld) / zdOld >= 0.005) zdir = zd > zdOld ? "↑" : "↓";
                    b.append(" 清日").append(Fmt.fmt(zd, 2)).append(zdir).append(price < zd ? "破" : "");
                }

                if (o.optString("buy30").contains("破位")) b.append(" ⚠30破");
                if (!o.optString("warn").isEmpty() && o.optString("warn").contains("ST")) b.append(" ST");
                // 8.39.1：到价提醒已下线（Alert 已归档），这里不再读 pa_*，避免显示永远不会更新的「到价」标记
                v.setTextViewText(TB[i], b.toString());
                v.setTextColor(TB[i], price < zd ? Palette.STOP : Palette.TXT2);
                v.setViewVisibility(BAR[i], View.VISIBLE);

                Intent di = Router.detailFor(ctx, o.optString("code"));
                PendingIntent dp = PendingIntent.getActivity(ctx, 100 + i, di, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                v.setOnClickPendingIntent(BAR[i], dp);
                v.setOnClickPendingIntent(TA[i], dp);   // 名称/价格那一行也能点开详情
            } else {
                v.setViewVisibility(BAR[i], View.GONE);
            }
        }
        if (rows.isEmpty()) {
            v.setTextViewText(TA[0], "点刷新加载数据");
            v.setTextColor(TA[0], Palette.TXT2);
        }
        mgr.updateAppWidget(id, v);
    }

    static int rank(JSONObject o, Context ctx) {
        double price = o.optDouble("price"), zd = o.optDouble("zd"), ma20 = o.optDouble("ma20");
        int s = 0;
        if (zd > 0 && price < zd) s += 40;          // 清位已破
        if (ma20 > 0 && price < ma20) s += 20;      // 减位已破
        String st = o.optString("status");
        double bchg = o.optDouble("bchg");
        if (bchg > 0) s += 2;
        if (bchg < 0) s -= 2;
        // 8.25.0：持仓状态写作「h + yyyymmdd」，旧值 hold/reduce 仍兼容
        if (st.startsWith("h") || "hold".equals(st)) s += 8;
        if ("reduce".equals(st)) s += 4;
        String b = o.optString("buy");
        if (b.contains("三买")) s += 6;
        if (b.contains("二买")) s += 4;
        s += o.optInt("score") / 10;
        s += o.optInt("emo") / 20;
        if (o.optDouble("bchg") > 0) s += 3;
        String gp = Store.group(ctx, o.optString("code"));
        if ("main".equals(gp)) s += 12; else if ("watch".equals(gp)) s += 6; else if ("board".equals(gp)) s += 3;
        return s;
    }

    static int statusColor(String st) {
        if (st.startsWith("h") || "hold".equals(st)) return Palette.UP;
        if ("reduce".equals(st)) return Palette.WARN;
        if ("cleared".equals(st)) return Palette.DONE;
        return Palette.ACCENT;
    }

    static String shortName(String s) {
        if (s == null) return "";
        s = s.replace("板块", "").replace("概念", "").replace("设备", "设");
        return s.length() > 4 ? s.substring(0, 4) : s;
    }

    static String pct(double v) {
        return (v >= 0 ? "+" : "") + String.format("%.2f", v) + "%";
    }
}
