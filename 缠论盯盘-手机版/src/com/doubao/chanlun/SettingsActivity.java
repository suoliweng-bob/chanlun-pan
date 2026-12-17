package com.doubao.chanlun;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.EditText;
import android.widget.TextView;

/**
 * 11.20.2：设置独立页（第一步：只搬「刷新 / 推送 / 权限」这三组无状态耦合项）。
 * 11.21.2：口径 / 样本窗 / 池显示项不搬，改为「仍在首页的三项」入口卡——点一下回首页滚到那个控件。
 *
 * 为什么只搬这三组：口径胶囊、池子显示项、样本窗那些控件读写的是首页的字段（biCap/Data.BID/显示位），
 * 直接搬会牵动首页初始化顺序；而刷新间隔/自动刷新/简报/通知权限全是 Store 里的独立键 + 静态服务，
 * 放哪个 Activity 都一样跑，风险最低、收益最直接（首页少一屏配置）。
 * 首页那一块只留「手动刷新」两个按钮和一个入口链接，其余配置点这里进。
 */
public class SettingsActivity extends Activity {

    static final int[] INTS = {60, 180, 300, 900};
    static final String T = "设置 · 刷新与推送";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 16));

        // 顶部返回行（本页只有一屏，不引入 Toolbar）
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.tap(new TextView(this));
        back.setText("‹ 返回");
        back.setTextSize(Ui.TS_NOTE);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);
        TextView ttl = new TextView(this);
        ttl.setText(T);
        ttl.setTextSize(Ui.TS_H2);
        ttl.setTextColor(Palette.TXT1);
        ttl.setTypeface(null, android.graphics.Typeface.BOLD);
        ttl.setPadding(Ui.dp(this, 12), 0, 0, 0);
        bar.addView(ttl);
        root.addView(bar);

        // 11.22.0：首页设置折叠整块移除后，把「立即刷新 / 重算结构」搬到本页最上面——
        // 同一个动作只留一扇门。快刷=只更新价格（1-2 秒）；深刷=重算中枢/买卖点/评分（约 20 秒）。
        LinearLayout cm = Dz.card(this);
        cm.addView(Dz.head(this, "手动刷新", "快刷只更新价格；深刷重算中枢与评分"));
        LinearLayout mr = new LinearLayout(this);
        mr.setOrientation(LinearLayout.HORIZONTAL);
        mr.setPadding(0, Ui.dp(this, 6), 0, 0);
        TextView rf = btn("立即刷新（1-2 秒）", Palette.TXT1);
        rf.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RefreshService.startOnce(SettingsActivity.this, false);
                android.widget.Toast.makeText(SettingsActivity.this,
                        "快刷：只更新价格（1-2 秒）", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        TextView save = btn("重算结构（约 20 秒）", Palette.TXT1);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = Ui.dp(this, 6);
        save.setLayoutParams(slp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RefreshService.startOnce(SettingsActivity.this, true);
                android.widget.Toast.makeText(SettingsActivity.this,
                        "深刷：重算中枢/买卖点/评分（约20秒）", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        mr.addView(rf);
        mr.addView(save);
        cm.addView(mr);
        root.addView(cm);

        LinearLayout c1 = Dz.card(this);
        c1.addView(Dz.head(this, "刷新", ""));
        TextView lb = new TextView(this);
        lb.setText("自动刷新（后台）");
        lb.setTextColor(Palette.TXT0);
        lb.setTextSize(Ui.TS_TITLE2);
        Switch auto = new Switch(this);
        auto.setChecked(Store.auto(this));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Store.setAuto(SettingsActivity.this, on);
                if (on) {
                    RefreshService.startAuto(SettingsActivity.this);
                    AlarmReceiver.schedule(SettingsActivity.this);
                } else {
                    RefreshService.stopAuto(SettingsActivity.this);
                    AlarmReceiver.cancel(SettingsActivity.this);
                }
            }
        });
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        lb.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r1.addView(lb);
        r1.addView(auto);
        c1.addView(r1);

        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb2 = new TextView(this);
        lb2.setText("刷新间隔");
        lb2.setTextColor(Palette.TXT0);
        lb2.setTextSize(Ui.TS_TITLE2);
        lb2.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final Spinner sp = new Spinner(this);
        sp.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"60 秒", "3 分钟", "5 分钟", "15 分钟"}));
        int cur = Store.interval(this);
        for (int i = 0; i < INTS.length; i++) if (INTS[i] == cur) sp.setSelection(i);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                Store.setInterval(SettingsActivity.this, INTS[pos]);
                if (Store.auto(SettingsActivity.this)) {
                    RefreshService.stopAuto(SettingsActivity.this);
                    RefreshService.startAuto(SettingsActivity.this);
                    AlarmReceiver.schedule(SettingsActivity.this);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        r2.addView(lb2);
        r2.addView(sp);
        c1.addView(r2);
        root.addView(c1);

        LinearLayout c2 = Dz.card(this);
        c2.addView(Dz.head(this, "推送", ""));
        LinearLayout r3 = new LinearLayout(this);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb3 = new TextView(this);
        lb3.setText("盘前简报（9:20 推关键位）");
        lb3.setTextColor(Palette.TXT0);
        lb3.setTextSize(Ui.TS_TITLE2);
        lb3.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final TextView stB = new TextView(this);
        stB.setText(Store.briefOn(this) ? "开 ›" : "关 ›");
        stB.setTextSize(Ui.TS_TITLE2);
        stB.setTextColor(Store.briefOn(this) ? Palette.DOWN : Palette.CODE);
        stB.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        stB.setMinHeight(Ui.dp(this, 44));
        stB.setGravity(Gravity.CENTER_VERTICAL);
        stB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = !Store.briefOn(SettingsActivity.this);
                Store.setBriefOn(SettingsActivity.this, now);
                stB.setText(now ? "开 ›" : "关 ›");
                stB.setTextColor(now ? Palette.DOWN : Palette.CODE);
            }
        });
        r3.addView(lb3); r3.addView(stB);
        c2.addView(r3);

        LinearLayout r4 = new LinearLayout(this);
        r4.setOrientation(LinearLayout.HORIZONTAL);
        r4.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb4 = new TextView(this);
        lb4.setText("通知权限");
        lb4.setTextColor(Palette.TXT0);
        lb4.setTextSize(Ui.TS_TITLE2);
        lb4.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        boolean notiOn = true;
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 24 && nm != null) notiOn = nm.areNotificationsEnabled();
        } catch (Throwable ignore) { }
        TextView stN = new TextView(this);
        stN.setText(notiOn ? "已开" : "未开 · 点这里去开 ›");
        stN.setTextSize(Ui.TS_TITLE2);
        stN.setTextColor(notiOn ? Palette.DOWN : Palette.WARN);
        stN.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        stN.setMinHeight(Ui.dp(this, 44));
        stN.setGravity(Gravity.CENTER_VERTICAL);
        stN.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent si = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    si.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(si);
                } catch (Throwable e) {
                    android.widget.Toast.makeText(SettingsActivity.this,
                            "到「设置 → 应用 → 缠论盯盘 → 通知」里打开", android.widget.Toast.LENGTH_LONG).show();
                }
            }
        });
        r4.addView(lb4); r4.addView(stN);
        c2.addView(r4);
        root.addView(c2);

        LinearLayout c3 = Dz.card(this);
        c3.addView(Dz.head(this, "诊断与帮助", ""));
        c3.addView(link("数据体检（逐表核对与失败明细）", new Runnable() {
            @Override public void run() {
                startActivity(Router.diag(SettingsActivity.this));
            }
        }));
        c3.addView(link("使用说明", new Runnable() {
            @Override public void run() {
                startActivity(Router.help(SettingsActivity.this));
            }
        }));
        root.addView(c3);

        // 11.22.0：首页工具行移除，两个低频工具收在这里——备份/恢复（池子走剪贴板）、加桌面卡片。
        LinearLayout c3b = Dz.card(this);
        c3b.addView(Dz.head(this, "工具", "低频、偶尔用一次"));
        c3b.addView(link("备份 / 恢复池子（导出或导入剪贴板）", new Runnable() {
            @Override public void run() { StMainActivity.backupDialog(SettingsActivity.this); }
        }));
        c3b.addView(link("加桌面卡片（小组件引导）", new Runnable() {
            @Override public void run() { StMainActivity.pinGuide(SettingsActivity.this); }
        }));
        root.addView(c3b);

        // —— 11.20.3：数据源（胜率表地址与映射指针）——
        // 这些全是 WrSync/Store 的静态读写，放哪个页面跑都一样；留在首页只是让折叠区多两屏。
        LinearLayout c4 = Dz.card(this);
        c4.addView(Dz.head(this, "数据源", "胜率表"));
        String chk = "";
        try { chk = WrSync.chkLine(this); } catch (Throwable ignore) { }
        TextView stat = new TextView(this);
        stat.setText(chk.isEmpty() ? WrSync.status(this) : WrSync.status(this) + "\n" + chk);
        stat.setTextSize(Ui.TS_MICRO);
        stat.setTextColor(Palette.TXT5);
        stat.setLineSpacing(Ui.dp(this, 2), 1f);
        stat.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 6));
        c4.addView(stat);

        final EditText wrInput = new EditText(this);
        wrInput.setHint("留空也能用（用内置表）；要远程换表就点右边「自动找」");
        wrInput.setHintTextColor(Palette.TXT5);
        wrInput.setTextColor(Palette.TXT0);
        wrInput.setTextSize(Ui.TS_BODY);
        wrInput.setSingleLine(true);
        wrInput.setText(WrSync.url(this));
        wrInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        wrInput.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout wrRow = new LinearLayout(this);
        wrRow.setOrientation(LinearLayout.HORIZONTAL);
        wrRow.setGravity(Gravity.CENTER_VERTICAL);
        wrRow.addView(wrInput);
        TextView wrAuto = btn("自动找", Palette.TXT4);
        wrAuto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.setEnabled(false);
                android.widget.Toast.makeText(SettingsActivity.this, "正在同一 WiFi 里找电脑面板…约 3 秒",
                        android.widget.Toast.LENGTH_SHORT).show();
                LanFind.find(SettingsActivity.this, new LanFind.Cb() {
                    @Override public void on(String base, String dbg) {
                        v.setEnabled(true);
                        if (base == null) {
                            new android.app.AlertDialog.Builder(SettingsActivity.this)
                                    .setTitle("没找到电脑面板")
                                    .setMessage(dbg + "\n\n逐条确认：\n"
                                            + "1. 电脑开着、面板服务在跑\n"
                                            + "2. 手机和电脑连同一个 WiFi（不是移动数据）\n"
                                            + "3. 电脑防火墙放行 8899 入站\n"
                                            + "4. 路由器若开了「设备隔离 / AP 隔离」，两台机器互相看不见，要关掉\n\n"
                                            + "也可以在上面手填一次地址，填过就一直记住。")
                                    .setPositiveButton("知道了", null).show();
                            return;
                        }
                        String u = base + "/wr.json";
                        wrInput.setText(u);
                        WrSync.setUrl(SettingsActivity.this, u);
                        android.widget.Toast.makeText(SettingsActivity.this, "找到 " + base,
                                android.widget.Toast.LENGTH_SHORT).show();
                        WrSync.refresh(SettingsActivity.this, true, null);
                    }
                });
            }
        });
        wrRow.addView(wrAuto);
        TextView wrGo = btn("拉表", Palette.ACCENT);
        wrGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                WrSync.setUrl(SettingsActivity.this, wrInput.getText().toString());
                android.widget.Toast.makeText(SettingsActivity.this, "正在拉表…",
                        android.widget.Toast.LENGTH_SHORT).show();
                WrSync.refresh(SettingsActivity.this, true, null);
            }
        });
        wrRow.addView(wrGo);
        c4.addView(wrRow);

        TextView ptrH = new TextView(this);
        ptrH.setText("映射指针（换表不发版）：填一份 latest.json 的固定地址，留空＝用内置表");
        ptrH.setTextSize(Ui.TS_MICRO);
        ptrH.setTextColor(Palette.TXT5);
        ptrH.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
        c4.addView(ptrH);
        final EditText ptrInput = new EditText(this);
        ptrInput.setHint("https://…/latest.json");
        ptrInput.setHintTextColor(Palette.TXT5);
        ptrInput.setTextColor(Palette.TXT0);
        ptrInput.setTextSize(Ui.TS_BODY);
        ptrInput.setSingleLine(true);
        ptrInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        ptrInput.setText(Store.prefs(this).getString(WrSync.K_PTRURL, ""));
        ptrInput.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout ptrRow = new LinearLayout(this);
        ptrRow.setOrientation(LinearLayout.HORIZONTAL);
        ptrRow.setGravity(Gravity.CENTER_VERTICAL);
        ptrRow.addView(ptrInput);
        TextView ptrGo = btn("保存并拉", Palette.ACCENT);
        ptrGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.prefs(SettingsActivity.this).edit()
                        .putString(WrSync.K_PTRURL, ptrInput.getText().toString().trim()).apply();
                android.widget.Toast.makeText(SettingsActivity.this, "已保存，正在按新映射拉表…",
                        android.widget.Toast.LENGTH_SHORT).show();
                WrSync.refresh(SettingsActivity.this, true, null);
            }
        });
        ptrRow.addView(ptrGo);
        c4.addView(ptrRow);
        root.addView(c4);

        // —— 11.20.3：清单（指数清单改这一份就够，首页/指数页/小组件同源）——
        LinearLayout c5 = Dz.card(this);
        c5.addView(Dz.head(this, "清单", "指数"));
        TextView idxH = new TextView(this);
        idxH.setText("每行 [代码, 名称, 源 tx|em, 东财 secid]，最多 12 条。改完即刻生效，加指数不用重打包。");
        idxH.setTextSize(Ui.TS_MICRO);
        idxH.setTextColor(Palette.TXT5);
        idxH.setLineSpacing(0, 1.25f);
        c5.addView(idxH);
        LinearLayout idxRow = new LinearLayout(this);
        idxRow.setOrientation(LinearLayout.HORIZONTAL);
        idxRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView idxInfo = new TextView(this);
        idxInfo.setText(idxBrief());
        idxInfo.setTextSize(Ui.TS_TINY);
        idxInfo.setTextColor(Palette.TXT3);
        idxInfo.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        idxRow.addView(idxInfo);
        TextView idxGo = btn("编辑清单", Palette.ACCENT);
        idxGo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editIdx(idxInfo); }
        });
        idxRow.addView(idxGo);
        c5.addView(idxRow);
        root.addView(c5);

        // —— 11.20.3：开关与工具 ——
        LinearLayout c6 = Dz.card(this);
        c6.addView(Dz.head(this, "开关与工具", ""));
        final TextView modelTgl = new TextView(this);
        modelTgl.setTextSize(Ui.TS_NOTE);
        modelTgl.setTextColor(Palette.TXT5);
        modelTgl.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        modelTgl.setMinHeight(Ui.dp(this, 44));
        modelTgl.setGravity(Gravity.CENTER_VERTICAL);
        modelTgl.setText(ModelPick.toggleText(this));
        modelTgl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nv = !ModelPick.on(SettingsActivity.this);
                ModelPick.setOn(SettingsActivity.this, nv);
                modelTgl.setText(ModelPick.toggleText(SettingsActivity.this));
                android.widget.Toast.makeText(SettingsActivity.this,
                        nv ? "模型线证据已打开" : "模型线证据已关闭",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        c6.addView(modelTgl);
        c6.addView(link("电池白名单（允许后台刷新）", new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    i.setData(android.net.Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    android.widget.Toast.makeText(SettingsActivity.this,
                            "请到设置-电池-应用耗电管理里允许后台", android.widget.Toast.LENGTH_LONG).show();
                }
            }
        }));
        c6.addView(link("自启动（华为/荣耀）", new Runnable() {
            @Override public void run() {
                if (!openSelfStart()) {
                    android.widget.Toast.makeText(SettingsActivity.this,
                            "请在手机管家-应用启动管理中允许“缠论盯盘”自启动",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            }
        }));
        root.addView(c6);

        // 11.21.2：口径 / 样本窗 / 池显示项三项的落点。它们不搬：读写的是首页自己的字段
        // （biCap / Data.BID / 显示位），搬过来必然出现「设置改了首页不刷新」。
        // 设置页只给入口——点一下回首页并滚到那个控件，改还是在那儿改，状态不会分裂。
        LinearLayout c7 = Dz.card(this);
        c7.addView(Dz.head(this, "仍在首页的三项", ""));
        TextView c7n = new TextView(this);
        c7n.setText("这三项读写首页自己的字段，搬过来会「设置改了首页不刷新」——所以它们留在首页，这里只给入口。");
        c7n.setTextSize(Ui.TS_MICRO);
        c7n.setTextColor(Palette.TXT5);
        c7n.setLineSpacing(Ui.dp(this, 2), 1f);
        c7.addView(c7n);
        c7.addView(link("口径（阈值页 / 严格笔）", new Runnable() {
            @Override public void run() { jumpHome("cap"); }
        }));
        c7.addView(link("样本窗（全样本 / 近 N 日）", new Runnable() {
            @Override public void run() { jumpHome("win"); }
        }));
        c7.addView(link("股票池显示项", new Runnable() {
            @Override public void run() { jumpHome("pool"); }
        }));
        root.addView(c7);

        // 应用版本：页脚一行，排查问题对表用；与数据源卡里的数据版本不是一回事
        String appVer = "";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            appVer = pi.versionName + "（" + pi.versionCode + "）";
        } catch (Throwable ignore) { }
        TextView appVerTv = new TextView(this);
        appVerTv.setText("应用版本 " + appVer);
        appVerTv.setTextSize(Ui.TS_MICRO);
        appVerTv.setTextColor(Palette.TXT5);
        appVerTv.setGravity(Gravity.CENTER);
        appVerTv.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        root.addView(appVerTv);

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(root);
        setContentView(sc);
        Dz.fadeIn(c1, 0);
        Dz.fadeIn(c2, 60);
    }

    /** 小按钮：42dp 高、右留 6dp，跟首页设置区同款 */
    TextView btn(String label, int color) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(Ui.TS_TINY);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(Ui.dp(this, 42));
        Ui.tap(v);   // 11.21.16：42 差 2dp，统一抬到 44
        v.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        v.setBackground(Ui.bg(Palette.ROW, Palette.LINE, Ui.R_BTN, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 6);
        v.setLayoutParams(lp);
        return v;
    }

    String idxBrief() {
        String o = Store.prefs(this).getString("idx_defs", "");
        String[][] a = Data.idx();
        String src = (o == null || o.trim().isEmpty()) ? "内置" : "自定义";
        StringBuilder sb = new StringBuilder(src + " · " + a.length + " 支：");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append("、");
            sb.append(a[i][1]);
        }
        return sb.toString();
    }

    String idxJson() {
        String cur = Store.prefs(this).getString("idx_defs", "");
        if (cur != null && !cur.trim().isEmpty()) return cur;
        String[][] a = Data.idx();
        StringBuilder sb = new StringBuilder("{\"i\":[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(",");
            sb.append("[\"").append(a[i][0]).append("\",\"").append(a[i][1]).append("\",\"")
                    .append(a[i].length > 2 ? a[i][2] : "").append("\",\"")
                    .append(a[i].length > 3 ? a[i][3] : "").append("\"]");
        }
        return sb.append("]}").toString();
    }

    /** 编辑指数清单：校验不过就不落盘，永远留着上一份能用的 */
    void editIdx(final TextView info) {
        final EditText et = new EditText(this);
        et.setText(idxJson());
        et.setTextSize(Ui.TS_TINY);
        et.setTextColor(Palette.TXT0);
        et.setSingleLine(false);
        et.setMinLines(6);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        new android.app.AlertDialog.Builder(this)
                .setTitle("指数清单（JSON）")
                .setView(et)
                .setPositiveButton("应用", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String t = et.getText().toString().trim();
                        if (Data.parseIdx(t) == null) {
                            android.widget.Toast.makeText(SettingsActivity.this,
                                    "格式不对，未保存。要 {\"i\":[[\"sh000001\",\"上证\",\"tx\",\"1.000001\"],…]}",
                                    android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        Store.prefs(SettingsActivity.this).edit().putString("idx_defs", t).apply();
                        Data.reloadIdxDefs(SettingsActivity.this);
                        info.setText(idxBrief());
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    /** 华为/荣耀自启动页；两条候选路径都不通就返回 false，由调用方提示手动路径 */
    boolean openSelfStart() {
        try {
            Intent i = new Intent();
            i.setClassName("com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity");
            startActivity(i); return true;
        } catch (Throwable ignore) { }
        try {
            Intent i = new Intent();
            i.setClassName("com.huawei.systemmanager",
                    "com.huawei.systemmanager.optimize.process.ProtectActivity");
            startActivity(i); return true;
        } catch (Throwable ignore2) { }
        return false;
    }

    /** 一行箭头入口：≥44dp 高，点整行生效 */
    /** 11.21.2：回首页并滚到指定控件。用 CLEAR_TOP+SINGLE_TOP 走 onNewIntent，
     *  不新起一个首页实例——否则返回栈里会叠出第二个首页，底栏与滚动位置全乱。 */
    void jumpHome(final String key) {
        try {
            android.content.Intent it = Router.main(this);
            it.putExtra("scrollTo", key);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(it);
            finish();
        } catch (Throwable ignore) { }
    }

    TextView link(String label, final Runnable r) {
        TextView v = new TextView(this);
        v.setText(label + "  ›");
        v.setTextSize(Ui.TS_BODY);
        v.setTextColor(Palette.ACCENT);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinHeight(Ui.dp(this, 44));
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) { r.run(); }
        });
        return v;
    }
}
