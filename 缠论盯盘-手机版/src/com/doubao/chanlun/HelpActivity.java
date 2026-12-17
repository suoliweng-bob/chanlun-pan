package com.doubao.chanlun;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** 内置使用说明：读 res/raw/help.txt，按行渲染（# 大标题 / ## 小节 / 其余正文） */
public class HelpActivity extends Activity {

    /** 术语定义唯一来源：笔 / 中枢 / ZG / ZD / 背驰（详情页弹窗与帮助页共用） */
    static String termTip() {
        return "笔：连续不重叠的 K 线连成的极值连线，一次未被破坏的上下算一笔；被反向破坏就算结束。\n\n"
                + "中枢：连续三段走势重叠出来的价格区间。ZG 是区间上沿，ZD 是下沿。\n"
                + "　价格在区间里＝震荡；跌破 ZD＝结构走坏；站上 ZG 且放量＝突破确认。\n\n"
                + "ZD / ZG 与止损的区别：ZD 是 K 线走出来的结构位，止损是 ATR 算出来的波动位。"
                + "两个都会用，谁先到按谁走——所以别把 ZD 当成止损的备用值。\n\n"
                + "背驰：同一方向第二段的力度比第一段弱。力度用面积比，缩 25% 以上且创新极值才算，"
                + "缩 10%~25% 只算弱背驰，缩了但价没创新极值不认。";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(10), dp(14), dp(24));

        TextView back = Ui.tap(new TextView(this));
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(Palette.ACCENT);   // 11.10.2 R4：可点不用跌色
        back.setPadding(0, dp(6), 0, dp(6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        root.addView(back);

        // 8.40.0：分级上色样例从主页（复盘弹窗顶部）搬到这里——它是「看配色长什么样」的说明，不是每天要看的东西
        TextView sample = new TextView(this);
        sample.setText("看分级上色样例（固定 3 只，不读实盘） ›");
        sample.setTextSize(Ui.TS_BODY);
        sample.setTextColor(Palette.ACCENT);
        sample.setPadding(0, dp(2), 0, dp(6));
        sample.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSample(); }
        });
        root.addView(sample);

        String txt = readRaw();
        for (String raw : txt.split("\n")) {
            String line = raw == null ? "" : raw;
            String tr = line.trim();
            if (line.startsWith("# ")) {
                TextView t = new TextView(this);
                t.setText(tr.substring(2));
                t.setTextSize(21);
                t.setTextColor(Palette.TXT0);
                t.setTypeface(null, Typeface.BOLD);
                t.setPadding(0, dp(2), 0, dp(2));
                root.addView(t);
            } else if (line.startsWith("## ")) {
                TextView t = new TextView(this);
                t.setText(tr.substring(3));
                t.setTextSize(17);
                t.setTextColor(Palette.KEY);
                t.setTypeface(null, Typeface.BOLD);
                t.setPadding(0, dp(14), 0, dp(3));
                root.addView(t);
            } else if (tr.isEmpty()) {
                View sp = new View(this);
                sp.setLayoutParams(new LinearLayout.LayoutParams(1, dp(6)));
                root.addView(sp);
            } else {
                TextView t = new TextView(this);
                boolean sub = line.startsWith(" ");
                t.setText(tr);
                t.setTextSize(13.6f);
                t.setTextColor(Palette.TXT2);
                t.setLineSpacing(dp(3), 1.0f);
                t.setPadding(sub ? dp(8) : 0, dp(3), 0, dp(3));
                root.addView(t);
            }
        }

        // 11.21.11：页面入口表。以前这些「谁能进哪页」只活在各自调用点里，用户看不到，
        // 于是「首页有一个、设置里又有一个」没人发现。现在表在 NavDest 里登记，这里直接照着渲染，
        // 一个页面一行——正门在前，上下文入口在后。改表即改这里，不会两份文案对不上。
        TextView mh = Ui.t(this, Ui.TS_H2, Palette.KEY, true);
        mh.setText("页面入口表（每个页面只有一个正门）");
        mh.setPadding(0, dp(14), 0, dp(3));
        root.addView(mh);

        TextView mn = Ui.t(this, Ui.TS_NOTE, Palette.TXT4);
        mn.setText("正门是正常流程里的入口；括号里的「也可从」是你正看着别页时顺手点进来的路径，不算重复入口。"
                + "没登记在表里的跳转，构建阶段就会失败。首页顶部那条「今天先卖 / 出票」只是状态摘要，"
                + "点它去追踪页看那几笔是什么，不算第二个入口；一个页面只挂一个导航标签。");
        mn.setLineSpacing(dp(3), 1.0f);
        mn.setPadding(0, dp(2), 0, dp(6));
        root.addView(mn);

        for (String row : NavDest.mapLines()) {
            TextView rt = Ui.t(this, Ui.TS_TITLE2, Palette.TXT2);
            rt.setText("· " + row);
            rt.setLineSpacing(dp(3), 1.0f);
            rt.setPadding(0, dp(2), 0, dp(2));
            root.addView(rt);
        }

        // 数据版本：胜率表 + 股性表各自来源（内置 / 线上）
        TextView vt = new TextView(this);
        vt.setText("数据版本：" + Data.TBL_VER + " ｜ 股性 " + Data.profSrcTxt());
        vt.setTextSize(12f);
        vt.setTextColor(Palette.ACCENT);
        vt.setPadding(0, dp(12), 0, dp(2));
        root.addView(vt);

        // 应用版本：装的是哪一版（versionName + code），排查问题时对表用；与上面的数据版本不是一回事
        String appVer = "";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            appVer = pi.versionName + "（" + pi.versionCode + "）";
        } catch (Throwable ignore) { }
        TextView av = new TextView(this);
        av.setText("应用版本：" + appVer);
        av.setTextSize(12f);
        av.setTextColor(Palette.ACCENT);
        av.setPadding(0, dp(3), 0, dp(2));
        root.addView(av);

        // P1-11：数据源状态。失败不许再静默——以前远程表拉不到，页面只显示「--」，和「真的没有」一样
        TextView st = new TextView(this);
        st.setText(WrSync.statTxt(this));
        st.setTextSize(12f);
        st.setTextColor(WrSync.srcBad(this) ? Palette.WARN : Palette.CODE);
        st.setPadding(0, dp(3), 0, dp(2));
        root.addView(st);

        // 9.7.2（P2-13）：参数指纹上屏。它变了就说明表是按另一套参数算的——
        // 页面上看得见，比事后翻日志有用
        String pj = WrSync.assetTxt(this, "param_fp.json");
        if (pj != null) {
            String pfp = "";
            try { pfp = new org.json.JSONObject(pj).optString("pfp", ""); } catch (Throwable ignore) { }
            if (!pfp.isEmpty()) {
                TextView pt = new TextView(this);
                pt.setText("参数指纹 " + pfp + "（判定线/成本/背驰阈值/ATR 倍数的合集，变了就说明表要重算）");
                pt.setTextSize(12f);
                pt.setTextColor(Palette.TXT5);
                pt.setPadding(0, dp(3), 0, dp(2));
                root.addView(pt);
            }
        }

        // 9.7.0：净期望的成本口径必须写出来——分档后同一个数比原来的含义更保守，不说清楚会被当成改坏了
        TextView ct = new TextView(this);
        ct.setText("成本口径：按近 250 日日均成交额分三档扣 —— <0.5亿 0.50pp ｜ 0.5~3亿 0.30pp ｜ >3亿 0.15pp");
        ct.setTextSize(12f);
        ct.setTextColor(Palette.TXT5);
        ct.setPadding(0, dp(3), 0, dp(2));
        root.addView(ct);

        // 9.7.8（P3）：术语速查。详情页点「是什么」弹的就是同一段文字，不另写一份
        TextView tt = new TextView(this);
        tt.setText("术语速查（详情页点术语可弹同款）\n" + termTip());
        tt.setTextSize(12f);
        tt.setTextColor(Palette.TXT5);
        tt.setPadding(0, dp(8), 0, dp(2));
        root.addView(tt);

        // 观察区按入池日分块：说明口径，避免把“均”误读成当日涨幅
        TextView ot = new TextView(this);
        ot.setText("观察区：顶部一行日期条，写着“全部 / 11-27 / 11-26 / 更早”和各组只数，"
                + "点哪天就只看那天的票，其他日期不占位置；看完点“全部”回来。"
                + "每只票显示 入池 D+n（入池后第几个交易日）、入池价 → 现价、入池以来涨跌。"
                + "v7.27 之前入池的票没有日期与入池价，统一归在“更早”。");
        ot.setTextSize(12f);
        ot.setTextColor(Palette.ACCENT);
        ot.setPadding(0, dp(6), 0, dp(2));
        root.addView(ot);

        // 池变动记录：谁在哪一行把票加进/移出了池子，出问题时可回溯
        TextView at = new TextView(this);
        at.setText("## 池变动记录（最近 40 条）");
        at.setTextSize(17);
        at.setTextColor(Palette.KEY);
        at.setTypeface(null, Typeface.BOLD);
        at.setPadding(0, dp(16), 0, dp(3));
        root.addView(at);

        String au = Store.poolAuditOf(this);
        TextView aTip = new TextView(this);
        aTip.setText("每行：月-日 时:分 · 动作 · 代码 ← 调用位置。股票池里莫名多出或少掉一只票，先看这里。");
        aTip.setTextSize(12f);
        aTip.setTextColor(Palette.CODE);
        aTip.setPadding(0, dp(2), 0, dp(6));
        root.addView(aTip);

        TextView al = new TextView(this);
        if (au.trim().isEmpty()) {
            al.setText("（还没有记录。装好这版后，任何入池/改状态/移出都会各记一行。）");
            al.setTextColor(Palette.TXT5);
            al.setTextSize(Ui.TS_BODY);
        } else {
            StringBuilder ab = new StringBuilder();
            int n = 0;
            for (String x : au.split("\\|\\|")) {
                if (x.trim().isEmpty()) continue;
                ab.append("· ").append(x.trim()).append("\n");
                if (++n >= 40) break;
            }
            al.setText(ab.toString().trim());
            al.setTextColor(Palette.TXT2);
            al.setTextSize(Ui.TS_NOTE);
        }
        al.setLineSpacing(dp(2), 1.0f);
        al.setTextIsSelectable(true);
        root.addView(al);

        TextView clrAudit = new TextView(this);
        clrAudit.setText("清空这些记录 ›");
        clrAudit.setTextSize(12f);
        clrAudit.setTextColor(Palette.ACCENT);
        clrAudit.setPadding(0, dp(10), 0, 0);
        clrAudit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.clearPoolAudit(HelpActivity.this);
                recreate();
            }
        });
        root.addView(clrAudit);

        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(Palette.BG);
        sc.addView(root);
        setContentView(sc);
    }

    String readRaw() {
        try {
            InputStream in = getResources().openRawResource(R.raw.help);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "# 说明读取失败\n请在安装包里确认 res/raw/help.txt 是否存在。";
        }
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    /** 分级上色样例：文案来自 SimData（原在主页，8.40.0 位移） */
    void showSample() {
        TextView tv = new TextView(this);
        tv.setTextSize(13.2f);
        tv.setTextColor(Palette.TXT1);
        tv.setLineSpacing(dp(4), 1f);
        int pd = dp(14);
        tv.setPadding(pd, pd, pd, pd);
        tv.setBackgroundColor(Palette.BG);
        tv.setText(Tint.of(SimData.sampleReport()));
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        new AlertDialog.Builder(this).setTitle("分级上色样例").setView(sc)
                .setPositiveButton("关闭", null).show();
    }
}
