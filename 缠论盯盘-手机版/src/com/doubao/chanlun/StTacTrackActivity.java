package com.doubao.chanlun;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 10.7.35：龙头族「纸面逐笔」。
 *
 * 解决的问题：战法页只给一句「纸面结算：N 笔，平均 X%」，无法核对这个平均数是怎么来的
 * ——是 3 笔还是 60 笔、哪几笔是亏的、有没有「开盘没低开够、根本没成交」被算进胜率。
 *
 * 口径与 DragonLocal.txt 的汇总完全同源：同一份 K_TRACK、同一套「扣 0.15%、只认已结算」，
 * 页面自己再从逐笔重算一遍均值并在页脚并排显示，两边不一致就是账本坏了，不再靠人去对。
 */
public class StTacTrackActivity extends Activity {

    static final int BG = Palette.BG, CARD = Palette.CARD, TX = Palette.TXT0,
            GY = Palette.TXT4, GY2 = Palette.TXT5, UP = Palette.UP, DN = Palette.DOWN,
            BL = Palette.ACCENT, HD = Palette.CELL, OR = Palette.WARN, KY = Palette.KEY;

    LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);

        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.HORIZONTAL);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        hd.setBackgroundColor(HD);
        hd.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = Ui.tap(new TextView(this));
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(BL);
        back.setPadding(0, dp(3), dp(10), dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        hd.addView(back);
        TextView t = new TextView(this);
        t.setText("龙头族 · 纸面逐笔");
        t.setTextSize(17);
        t.setTextColor(TX);
        t.setTypeface(null, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        hd.addView(t);
        TextView ver = new TextView(this);
        ver.setText(DragonTac.VER);
        ver.setTextSize(Ui.TS_NOTE);
        ver.setTextColor(GY2);
        hd.addView(ver);
        outer.addView(hd);

        ScrollView sc = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(10), dp(8), dp(10), dp(20));
        sc.addView(list);
        outer.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(outer);
        render();
    }

    void render() {
        list.removeAllViews();
        JSONArray tr = DragonLocal.trackOf(this);

        // 已结算（有 ret）才进统计，与 DragonLocal.txt 同一过滤；未归族不进分族统计（8.43.1）
        List<JSONObject> settled = new ArrayList<JSONObject>();
        List<JSONObject> pending = new ArrayList<JSONObject>();
        List<JSONObject> bad = new ArrayList<JSONObject>();
        List<JSONObject> lost = new ArrayList<JSONObject>();
        double sum = 0;
        int win = 0;
        int bck = 0;
        // 11.1.1：与回测对不对得上。基线按「实际笔数」加权，无对照的笔（未归族 / tok=0）只计实际、不计基线。
        double baseSum = 0;
        int baseN = 0;
        int[][] per = new int[3][2];              // [族][0=笔数 1=胜数]
        double[] perSum = new double[3];
        for (int i = 0; i < tr.length(); i++) {
            JSONObject o = tr.optJSONObject(i);
            if (o == null) continue;
            int fam = o.optInt("fam", DragonTac.UNFAM);
            boolean hasRet = o.has("ret");
            boolean okBuy = o.optInt("ok", 1) == 1;
            // 11.0.1：漏结算且没有当日收盘价 → 单列，不混进「待结算」假装还会出结果
            if (okBuy && !hasRet && o.optInt("lost", 0) == 1) { lost.add(o); continue; }
            if (!okBuy) { bad.add(o); continue; }
            if (hasRet) {
                settled.add(o);
                if (o.optInt("bck", 0) == 1) bck++;
                double r = o.optDouble("ret", 0);
                sum += r;
                if (r > 0) win++;
                double be = DragonTac.baseExp(fam, o.optInt("top", 0), o.optInt("tok", 0));
                if (!Double.isNaN(be)) { baseSum += be; baseN++; }
                if (fam >= 0 && fam < 3) {
                    per[fam][0]++;
                    perSum[fam] += r;
                    if (r > 0) per[fam][1]++;
                }
            } else {
                pending.add(o);
            }
        }

        if (settled.isEmpty() && pending.isEmpty() && bad.isEmpty() && lost.isEmpty()) {
            TextView e = new TextView(this);
            e.setText("还没有纸面记录，15:12 收盘后开始记。\n\n"
                    + "记的是：15:12 用当日收盘判定族 → 次日开盘价买、次日收盘价卖、扣 0.15%。"
                    + "现在为空说明还没跑满一天，不是数据丢了。");
            e.setTextSize(13.5f);
            e.setTextColor(GY);
            e.setLineSpacing(dp(4), 1f);
            list.addView(e);
            return;
        }

        // —— 汇总（与战法页那一行同口径）——
        // 11.1.1：四组分母。占比用「全部记录」当分母，含没成交与缺价——只用已结算当分母会虚高。
        int nAll = settled.size() + pending.size() + bad.size() + lost.size();
        String denom = "\n待结算 " + pending.size() + " · 没成交 " + bad.size()
                + (nAll > 0 ? "（" + Fmt.fmt(bad.size() * 100.0 / nAll, 1) + "%）" : "")
                + " · 缺价 " + lost.size();
        // 11.1.1：回测基线对照，仅样本够时给，不足就说不足（不给小样本编结论）
        String vsBase = "";
        if (!settled.isEmpty()) {
            if (settled.size() >= 10 && baseN >= 10) {
                double base = baseSum / baseN;
                double act = sum / settled.size();
                vsBase = "（回测基线 " + signed(base) + "%，差 " + signed(act - base) + "pp" + (baseN < settled.size() ? "，含 " + (settled.size() - baseN) + " 笔无对照" : "") + "）";
            } else {
                vsBase = "（样本不足 10 笔，暂不给回测对照）";
            }
        }
        // 11.1.1：近 20 笔滚动，判断近期漂移最直接的一行
        String near = "";
        if (settled.size() >= 20) {
            List<JSONObject> rs = new ArrayList<JSONObject>(settled);
            sortDesc(rs);
            double ns = 0; int nw = 0;
            for (int i = 0; i < 20; i++) {
                double r = rs.get(i).optDouble("ret", 0);
                ns += r;
                if (r > 0) nw++;
            }
            near = "\n近 20 笔：笔均 " + signed(ns / 20) + "% · 胜率 " + pct(nw, 20);
        }
        String head = settled.isEmpty()
                ? "还没有已结算记录 · 待结算 " + pending.size() + " 笔"
                : "已结算 " + settled.size() + " 笔 · 笔均 " + signed(sum / settled.size())
                  + "% · 胜率 " + pct(win, settled.size()) + vsBase
                  // 11.0.1：成本双档，同一控件第二行，不新增块
                  + "\n真实成本 0.40% 口径：笔均 " + signed(sum / settled.size() - DragonTac.COST_GAP)
                  + (sum / settled.size() - DragonTac.COST_GAP > 0 ? "，仍为正" : "，已转负")
                  + (bck > 0 ? "（含 " + bck + " 笔次日补账）" : "")
                  + denom + near;
        TextView s = new TextView(this);
        s.setText(head);
        s.setTextSize(14.5f);
        s.setTextColor(TX);
        s.setTypeface(null, Typeface.BOLD);
        list.addView(s);
        list.addView(card(sub("规则：次日开盘买、当日收盘卖、扣 0.15%；强涨档整体不做。"
                + "\n下面是逐笔，按族分组、日期倒序。点战法页「记录 → 看逐笔」随时回到这里。")));

        // —— 分族 ——
        for (int f = 0; f < 3; f++) {
            List<JSONObject> mine = new ArrayList<JSONObject>();
            for (int i = 0; i < settled.size(); i++) {
                JSONObject o = settled.get(i);
                if (o.optInt("fam", DragonTac.UNFAM) == f) mine.add(o);
            }
            if (mine.isEmpty() && f > 0) continue;
            String sub2 = per[f][0] == 0 ? "没有已结算"
                    : per[f][0] + " 笔 · 笔均 " + signed(perSum[f] / per[f][0])
                      + "% · 胜率 " + pct(per[f][1], per[f][0])
                      + "（回测 " + Fmt.fmt(DragonTac.EXP[f], 3) + "%）";
            list.addView(secTitle(DragonTac.NAME[f], sub2));
            // 11.0.0：断板族在族内再拆两档，给「笔均与回测对不对得上」一个可直接看的入口。
            if (f == DragonTac.BROKEN && !mine.isEmpty()) {
                int bt = 0, bn = 0, bo = 0;
                double bts = 0, bns = 0;
                for (int i = 0; i < mine.size(); i++) {
                    JSONObject o = mine.get(i);
                    double r = o.optDouble("ret", 0);
                    if (o.optInt("tok", 0) == 0) bo++;
                    else if (o.optInt("top", 0) == 1) { bt++; bts += r; }
                    else { bn++; bns += r; }
                }
                StringBuilder sb = new StringBuilder();
                sb.append("空间板 ").append(bt).append(" 笔");
                if (bt >= 3) sb.append(" · 笔均 ").append(signed(bts / bt)).append("%（回测 +")
                        .append(Fmt.fmt(DragonTac.EXP_TOP, 2)).append("%）");
                else sb.append("（不足 3 笔，不给均值）");
                sb.append("\n非空间板 ").append(bn).append(" 笔");
                if (bn >= 3) sb.append(" · 笔均 ").append(signed(bns / bn)).append("%（回测 +")
                        .append(Fmt.fmt(DragonTac.EXP_TOP_NON, 2)).append("%）");
                else sb.append("（不足 3 笔，不给均值）");
                if (bo > 0) sb.append("\n另有 ").append(bo).append(" 笔为识别未启用期，未分档");
                list.addView(sub(sb.toString()));
            }
            if (mine.isEmpty()) {
                list.addView(sub("　这一族还没有跑满一笔"));
                continue;
            }
            sortDesc(mine);
            for (int i = 0; i < mine.size(); i++) list.addView(row(mine.get(i)));
        }

        // —— 待结算（今天买了、还没到收盘卖） ——
        if (!pending.isEmpty()) {
            sortDesc(pending);
            list.addView(secTitle("待结算", pending.size() + " 笔 · 今日开盘已买，收盘后再算"));
            for (int i = 0; i < pending.size(); i++) list.addView(row(pending.get(i)));
        }

        // —— 缺价未结算（11.0.1）：漏了结算且当天收盘价没存下，永久拿不到结果 ——
        if (!lost.isEmpty()) {
            sortDesc(lost);
            list.addView(secTitle("缺价未结算", lost.size() + " 笔 · 漏了结算且当天收盘价没存下，无法补账（不计入胜率）"));
            for (int i = 0; i < lost.size(); i++) list.addView(row(lost.get(i)));
        }

        // —— 没成立（开不够低开 / 没成交），单列，不进胜率 ——
        if (!bad.isEmpty()) {
            sortDesc(bad);
            // 11.1.1：分开「开盘即涨停」（11.0.2 起）与「开盘没够低开」——两者性质完全不同
            int bZt = 0;
            for (int i = 0; i < bad.size(); i++)
                if (bad.get(i).optString("why", "").indexOf("开盘即涨停") >= 0) bZt++;
            list.addView(secTitle("没成交", bad.size() + " 笔（开盘即涨停 " + bZt + " / 其它 "
                    + (bad.size() - bZt) + "）· 不计入胜率"));
            for (int i = 0; i < bad.size(); i++) list.addView(row(bad.get(i)));
        }

        // —— 自检：逐笔重算 vs 汇总，差 0.01% 以上就明说 ——
        String chk;
        if (settled.isEmpty()) {
            chk = "自检：暂无已结算样本";
        } else {
            double avg = sum / settled.size();
            String line = "自检：逐笔 " + settled.size() + " 笔均值 " + signed(avg) + "%";
            String txt = DragonLocal.txt(this);
            int p = txt.indexOf("平均 ");
            double shown = Double.NaN;
            if (p >= 0) {
                int e2 = txt.indexOf("%/笔", p);
                if (e2 > p) {
                    try { shown = Double.parseDouble(txt.substring(p + 3, e2)); } catch (Throwable ignore) { }
                }
            }
            if (Double.isNaN(shown)) chk = line + "（汇总行未取到，无法并排核对）";
            else if (Math.abs(shown - avg) < 0.01) chk = line + " = 汇总 " + signed(shown) + "% ✓";
            else chk = "⚠ 账本不一致：逐笔 " + signed(avg) + "% ≠ 汇总 " + signed(shown)
                    + "%（差 " + Fmt.fmt(Math.abs(shown - avg), 3) + "pp），先别看结论";
        }
        TextView f = new TextView(this);
        f.setText(chk);
        f.setTextSize(Ui.TS_NOTE);
        f.setTextColor(chk.startsWith("⚠") ? OR : GY2);
        f.setLineSpacing(dp(3), 1f);
        f.setPadding(0, dp(10), 0, 0);
        list.addView(f);
    }

    void sortDesc(List<JSONObject> a) {
        Collections.sort(a, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                return y.optString("day", "").compareTo(x.optString("day", ""));
            }
        });
    }

    /** 一行一笔：12-03 顺鑫农业 000860 ｜ 开 11.70 → 收 11.66 ｜ 净 -0.49% */
    View row(JSONObject o) {
        int fam = o.optInt("fam", DragonTac.UNFAM);
        boolean hasRet = o.has("ret");
        boolean okBuy = o.optInt("ok", 1) == 1;
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(CARD);
        gd.setCornerRadius(dp(8));
        gd.setStroke(dp(1), Palette.EDGE);
        r.setBackground(gd);
        r.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        r.setLayoutParams(lp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView d = new TextView(this);
        d.setText(dayWord(o.optString("day", "")) + "  ");
        d.setTextSize(12);
        d.setTextColor(GY2);
        l1.addView(d);
        TextView nm = new TextView(this);
        nm.setText(o.optString("name", "") + " " + o.optString("code", ""));
        nm.setTextSize(13);
        nm.setTextColor(TX);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l1.addView(nm);
        // 11.1.1：单笔也要能看出是哪一档，否则分段统计没法人工复现
        String famTxt = fam >= 0 && fam < 3 ? DragonTac.NAME[fam] : "未归族";
        if (fam == DragonTac.BROKEN || fam == DragonTac.SHOU) {
            if (o.optInt("tok", 0) != 1) famTxt += "·未启用";
            else if (o.optInt("top", 0) == 1)
                famTxt += fam == DragonTac.BROKEN ? "·空间板" + o.optInt("h", 0) + "板" : "·最高板";
        }
        TextView famTag = new TextView(this);
        famTag.setText(famTxt);
        famTag.setTextSize(9.5f);
        famTag.setTextColor(fam == DragonTac.SHOU ? KY : (fam == DragonTac.BROKEN ? BL : OR));
        l1.addView(famTag);
        r.addView(l1);

        LinearLayout l2 = new LinearLayout(this);
        l2.setOrientation(LinearLayout.HORIZONTAL);
        l2.setGravity(Gravity.CENTER_VERTICAL);
        l2.setPadding(0, dp(2), 0, 0);
        TextView px = new TextView(this);
        String op = o.optDouble("open", 0) > 0 ? Fmt.fmt(o.optDouble("open", 0), 2) : "--";
        String ex = o.optDouble("exit", 0) > 0 ? Fmt.fmt(o.optDouble("exit", 0), 2) : "--";
        String oo = o.has("oo") ? signed(o.optDouble("oo", 0)) + "%" : "--";
        px.setText("开 " + op + "（" + oo + "）→ 收 " + ex);
        px.setTextSize(12);
        px.setTextColor(GY);
        px.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        l2.addView(px);
        TextView ret = new TextView(this);
        if (!okBuy) {
            ret.setText("没成交");
            ret.setTextColor(GY2);
        } else if (hasRet) {
            double rr = o.optDouble("ret", 0);
            ret.setText(signed(rr) + "%");
            ret.setTextColor(rr > 0 ? UP : (rr < 0 ? DN : GY));
        } else {
            if (o.optInt("lost", 0) == 1) { ret.setText("无法补账"); ret.setTextColor(GY2); }
            else { ret.setText("待结算"); ret.setTextColor(OR); }
        }
        ret.setTextSize(13);
        ret.setTypeface(null, Typeface.BOLD);
        l2.addView(ret);
        r.addView(l2);

        String why = o.optString("why", "");
        if (why != null && !why.isEmpty()) {
            TextView w = new TextView(this);
            w.setText(why);
            w.setTextSize(Ui.TS_NOTE);
            w.setTextColor(GY2);
            w.setPadding(0, dp(2), 0, 0);
            r.addView(w);
        }
        return r;
    }

    View secTitle(String name, String sub2) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(12), 0, dp(4));
        TextView a = new TextView(this);
        a.setText(name);
        a.setTextSize(13.5f);
        a.setTextColor(TX);
        a.setTypeface(null, Typeface.BOLD);
        r.addView(a);
        TextView b = new TextView(this);
        b.setText("  " + sub2);
        b.setTextSize(Ui.TS_NOTE);
        b.setTextColor(GY);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(b);
        return r;
    }

    int _cardN = 0;   // 11.21.1：前四张卡做入场淡入

    View card(View v) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.bg(Palette.NOTE_OFF, Palette.EDGE, Ui.R_CARD, this));
        c.setPadding(dp(8), dp(6), dp(8), dp(6));
        c.addView(v);
        // 11.21.1：战法实测页卡片入场淡入，前四张递进
        if (_cardN < 4) Dz.fadeIn(c, 60 * _cardN);
        _cardN++;
        return c;
    }

    TextView sub(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Ui.TS_NOTE);
        t.setTextColor(GY2);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }

    static String pct(int a, int b) {
        if (b <= 0) return "--";
        return String.format(java.util.Locale.US, "%.1f", a * 100.0 / b) + "%";
    }

    static String signed(double v) {
        return (v >= 0 ? "+" : "") + Fmt.fmt(v, 2);
    }

    /** 2026-12-03 → 12-03 */
    static String dayWord(String d) {
        if (d == null || d.length() < 10) return d == null ? "" : d;
        return d.substring(5, 10);
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
