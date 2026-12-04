# -*- coding: utf-8 -*-
"""第 3 层：结局回收 → 反校准加分门槛（人工确认才生效）"""
import io

# ---------- Opt：加分门槛参数 + 学习建议与市场建议并存 ----------
P = 'src/com/doubao/chanlun/Opt.java'
s = io.open(P, encoding='utf-8').read()
if 'K_BONUS' not in s:
    s = s.replace('''    static final String K_MH = "mkt_hist";           // 近 10 日市场快照''',
                  '''    static final String K_MH = "mkt_hist";           // 近 10 日市场快照
    static final String K_BONUS = "opt_bonus_min";   // 加分门槛（回收学习可建议改）
    static final String K_SUGL = "opt_sug_learn", K_ACL = "opt_act_learn";''', 1)
    s = s.replace('double D_CHG_MIN = 2.0, D_CHG_MAX = 7.5, D_TURN_MIN = 2.0, D_TURN_MAX = 18.0, D_AMT = 0.8;',
                  'double D_CHG_MIN = 2.0, D_CHG_MAX = 7.5, D_TURN_MIN = 2.0, D_TURN_MAX = 18.0, D_AMT = 0.8;\n    static final double D_BONUS = 2;', 1)
    s = s.replace('''                Store.dbl(c, K_AMT, D_AMT)
        };
    }''', '''                Store.dbl(c, K_AMT, D_AMT),
                Store.dbl(c, K_BONUS, D_BONUS)
        };
    }

    /** 加分门槛：自动候选/手动扫描的第三道过滤（默认 2，回收学习建议过才会变） */
    public static int bonusMin(Context c) {
        return (int) Math.round(Store.dbl(c, K_BONUS, D_BONUS));
    }''', 1)
    # pending：先学习建议，再市场建议
    s = s.replace('''    public static JSONObject pending(Context c) {
        try {
            String act = Store.str(c, K_ACT, "");
            if (!act.isEmpty()) return null;
            String ex = Store.str(c, K_SUG, "");
            if (ex.isEmpty()) return null;
            JSONObject o = new JSONObject(ex);
            if (!today().equals(o.optString("date"))) return null;
            return o;
        } catch (Throwable e) {
            return null;
        }
    }''', '''    public static JSONObject pending(Context c) {
        try {
            JSONObject ln = pending1(c, K_SUGL, K_ACL);
            if (ln != null) return ln;
            return pending1(c, K_SUG, K_ACT);
        } catch (Throwable e) {
            return null;
        }
    }

    static JSONObject pending1(Context c, String kSug, String kAct) {
        try {
            if (!Store.str(c, kAct, "").isEmpty()) return null;
            String ex = Store.str(c, kSug, "");
            if (ex.isEmpty()) return null;
            JSONObject o = new JSONObject(ex);
            if (!today().equals(o.optString("date"))) return null;
            return o;
        } catch (Throwable e) {
            return null;
        }
    }''', 1)
    # accept：按 kind 分支
    s = s.replace('''            JSONObject o = pending(c);
            if (o == null) return;
            Store.setDbl(c, K_CHG_MIN, o.optDouble("chg_min", D_CHG_MIN));''',
'''            JSONObject o = pending(c);
            if (o == null) return;
            if ("learn".equals(o.optString("kind"))) {
                Store.setDbl(c, K_BONUS, o.optDouble("bonus", D_BONUS));
                Store.setStr(c, K_ACL, "applied");
                log(c, o, 1);
                return;
            }
            Store.setDbl(c, K_CHG_MIN, o.optDouble("chg_min", D_CHG_MIN));''', 1)
    s = s.replace('''            JSONObject o = pending(c);
            if (o == null) return;
            Store.setStr(c, K_ACT, "ignored");''',
'''            JSONObject o = pending(c);
            if (o == null) return;
            if ("learn".equals(o.optString("kind"))) {
                Store.setStr(c, K_ACL, "ignored");
                log(c, o, 0);
                return;
            }
            Store.setStr(c, K_ACT, "ignored");''', 1)
    # line：学习建议用自己的说法
    s = s.replace('''    public static String line(JSONObject o) {
        if (o == null) return "";''',
'''    public static String line(JSONObject o) {
        if (o == null) return "";
        if ("learn".equals(o.optString("kind")))
            return String.format("加分门槛 %d → %d（%d 条回收样本，T+1 涨 %s）",
                    o.optInt("from", 2), o.optInt("bonus", 2), o.optInt("n", 0),
                    pct(o.optDouble("p1", 0)));''', 1)
    # curLine 带上加分门槛
    s = s.replace('''        return String.format("涨幅 %.1f~%.1f%% ｜ 换手 %.0f~%.0f%% ｜ 成交额≥%.1f亿", p[0], p[1], p[2], p[3], p[4]);''',
'''        return String.format("涨幅 %.1f~%.1f%% ｜ 换手 %.0f~%.0f%% ｜ 成交额≥%.1f亿 ｜ 加分≥%d",
                p[0], p[1], p[2], p[3], p[4], bonusMin(c));''', 1)
    io.open(P, 'w', encoding='utf-8').write(s)
    print('opt ok')

# ---------- AutoCand：加分门槛走参数 ----------
P = 'src/com/doubao/chanlun/AutoCand.java'
s = io.open(P, encoding='utf-8').read()
if 'Opt.bonusMin' not in s:
    s = s.replace('''                            if (r.bonus < 2) continue;                                         // ③ 只留 B 以上（加分≥2）''',
'''                            if (r.bonus < optBonus) continue;                                  // ③ 加分门槛（默认 2，回收学习可改）''', 1)
    # 在扫描循环前定义 optBonus
    s = s.replace('''                            if (s0 < 0) continue;                                              // 无买点，先剔（省请求）''',
'''                            if (s0 < 0) continue;                                              // 无买点，先剔（省请求）''', 1)
    key = 'int optBonus = Opt.bonusMin(ctx);'
    # 插在 passPool 方法体第一段（找 "List<Data.Row> kept" 前）
    idx = s.find('List<Data.Row> kept')
    assert idx > 0
    line_start = s.rfind('\n', 0, idx) + 1
    s = s[:line_start] + 'int optBonus = Opt.bonusMin(ctx);\n' + s[line_start:]
    io.open(P, 'w', encoding='utf-8').write(s)
    print('autocand ok')

# ---------- 观察区：后台跑回收学习 + 学习建议渲染 ----------
P = 'src/com/doubao/chanlun/ScanPoolActivity.java'
s = io.open(P, encoding='utf-8').read()
if 'ScanLearn.run' not in s:
    s = s.replace('''        load();
        try { refreshSug(); } catch (Throwable ignore) { }
    }''', '''        load();
        try { refreshSug(); } catch (Throwable ignore) { }
        new Thread(new Runnable() {
            @Override public void run() {
                try { ScanLearn.run(ScanPoolActivity.this); } catch (Throwable ignore) { }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { refreshSug(); } catch (Throwable ignore) { }
                    }
                });
            }
        }).start();
    }''', 1)
    # 学习建议的标题与配色
    s = s.replace('''            String tag = p.optString("tag", "中性");
            int col = "偏强".equals(tag) ? 0xFF5BD8A0 : ("偏弱".equals(tag) ? 0xFFE8A05B : 0xFF9AB0C0);''',
'''            boolean learn = "learn".equals(p.optString("kind"));
            String tag = learn ? "回收学习" : p.optString("tag", "中性");
            int col = learn ? 0xFFFFD86B : ("偏强".equals(tag) ? 0xFF5BD8A0 : ("偏弱".equals(tag) ? 0xFFE8A05B : 0xFF9AB0C0));''', 1)
    s = s.replace('''            t.setText("条件建议 · " + tag + "   " + Opt.line(p));''',
'''            t.setText((learn ? "学习建议 · 回收学习   " : "条件建议 · " + tag + "   ") + Opt.line(p));''', 1)
    s = s.replace('''            w.setText(p.optString("why", "") + "\\n当前生效：" + Opt.curLine(this));''',
'''            w.setText(p.optString("why", "") + "\\n当前生效：" + Opt.curLine(this));''', 1)
    io.open(P, 'w', encoding='utf-8').write(s)
    print('pool ok')

# ---------- 观察区状态行加一句回收进度 ----------
P = 'src/com/doubao/chanlun/ScanPoolActivity.java'
s = io.open(P, encoding='utf-8').read()
if 'ScanLearn.line' not in s:
    s = s.replace('''                + "\\n按批次（扫出时间）排；每只要看的是：扫出价 → 现在，走出来没有");''',
'''                + "\\n按批次（扫出时间）排；每只要看的是：扫出价 → 现在，走出来没有"
                + (ScanLearn.line(this).isEmpty() ? "" : "\\n" + ScanLearn.line(this)));''', 1)
    io.open(P, 'w', encoding='utf-8').write(s)
    print('status ok')
