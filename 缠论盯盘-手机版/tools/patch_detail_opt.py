# -*- coding: utf-8 -*-
"""修两个体验问题：
1) 观察区点「详细」拿不到数据 —— 加单票轻量取数 quickOne（行情+日线结构，1~2 秒）
2) 「采用/忽略」看不到变化 —— 采用后明确回报新阈值，观察区/扫描页常显当前条件
"""
import io

# ---------- 1) Data.quickOne ----------
P = 'src/com/doubao/chanlun/Data.java'
s = io.open(P, encoding='utf-8').read()
if 'quickOne' not in s:
    anchor = '    static void fill(Row r, String[] f) {'
    assert anchor in s
    add = '''    /** 单票轻量取数：只取行情 + 日线结构（不跑 30/60 分、资金、板块），1~2 秒出数。
     *  给观察区/搜索点开的票用——不在主池也能看到中枢、买点、胜率。 */
    public static void quickOne(Context ctx, String code) throws Exception {
        String qt = http("https://qt.gtimg.cn/q=" + mkt(code) + code, null, "GBK");
        JSONObject oj = null;
        for (String line : qt.split(";")) {
            line = line.trim();
            if (!line.startsWith("v_")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String[] f = line.substring(eq + 1).replace("\\"", "").split("~");
            if (f.length < 40) continue;
            Row r = new Row();
            r.code = code;
            r.t = f[30];
            fill(r, f);
            kline(r);
            target(r);
            t1grade(r);
            grade(r);
            oj = toJson(r);
            break;
        }
        if (oj == null) throw new RuntimeException("取不到行情");
        JSONArray rows = new JSONArray();
        try {
            JSONObject old = new JSONObject(Store.cache(ctx));
            JSONArray or = old.optJSONArray("rows");
            if (or != null) {
                for (int i = 0; i < or.length(); i++) {
                    JSONObject o = or.getJSONObject(i);
                    if (code.equals(o.optString("code"))) continue;
                    rows.put(o);
                }
            }
        } catch (Throwable ignore) { }
        rows.put(oj);
        JSONObject nc = new JSONObject();
        nc.put("rows", rows);
        Store.setCache(ctx, nc.toString());
    }

''' + anchor
    s = s.replace(anchor, add, 1)
    io.open(P, 'w', encoding='utf-8').write(s)
    print('data ok')
else:
    print('data skip')

# ---------- 2) DetailActivity：先轻量，失败再全量 ----------
P = 'src/com/doubao/chanlun/DetailActivity.java'
s = io.open(P, encoding='utf-8').read()
old = """                try {
                    if (Store.find(DetailActivity.this, code) == null)
                        Store.upsert(DetailActivity.this, code, "observe", false);
                    Data.refresh(DetailActivity.this, true, code);
                } catch (Exception e) {"""
new = """                try {
                    Data.quickOne(DetailActivity.this, code);   // 先轻量取（1~2 秒，请求少，不容易被限流）
                } catch (Exception e0) {
                    try {
                        if (Store.find(DetailActivity.this, code) == null)
                            Store.upsert(DetailActivity.this, code, "observe", false);
                        Data.refresh(DetailActivity.this, true, code);   // 轻量失败再退回全量深算
                    } catch (Exception e) {"""
assert old in s
s = s.replace(old, new, 1)
# 补回外层 catch 结构：原 catch 体需要闭合
old2 = """                    } catch (Exception e) {
                    err = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage());
                }"""
if old2 in s:
    s = s.replace(old2, """                    } catch (Exception e) {
                        err = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage());
                    }
                }""", 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('detail ok')

# ---------- 3) 观察区：当前条件常显 + 采用后回报新阈值 ----------
P = 'src/com/doubao/chanlun/ScanPoolActivity.java'
s = io.open(P, encoding='utf-8').read()
s = s.replace("""                    Opt.accept(ScanPoolActivity.this);
                    toast("已采用新条件，下次扫描/自动候选按新阈值跑");""",
"""                    Opt.accept(ScanPoolActivity.this);
                    toast("已采用：" + Opt.curLine(ScanPoolActivity.this) + "\\n下次扫描/自动候选按这个跑");""", 1)
s = s.replace("""                    Opt.ignore(ScanPoolActivity.this);
                    toast("已忽略，今天不再提示");""",
"""                    Opt.ignore(ScanPoolActivity.this);
                    toast("已忽略，保持现在的条件（今天不再提示）");
                    refreshSug();""", 1)

# tip 里加当前条件（常显，便于对照）
old3 = """        TextView tip = new TextView(this);
        tip.setText("这里是你每次扫描的“存底”：按扫出时间分批次，记着当天的买点、ZD/ZG，旁边就是现在的价和表现。不动主池。");"""
new3 = """        TextView tip = new TextView(this);
        tip.setText("这里是你每次扫描的“存底”：按扫出时间分批次，记着当天的买点、ZD/ZG，旁边就是现在的价和表现。不动主池。\\n当前筛选条件："
                + Opt.curLine(this) + "（每天收盘后会出一条建议，要你点“采用”才改）");"""
assert old3 in s
s = s.replace(old3, new3, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('pool ok')

# ---------- 4) 扫描页：开扫前先报当前条件 ----------
P = 'src/com/doubao/chanlun/ScanActivity.java'
s = io.open(P, encoding='utf-8').read()
s = s.replace('ui("第一步：拉全市场快照（按成交额×量比预筛）…");',
              'ui("当前条件：" + Opt.curLine(this) + "\\n第一步：拉全市场快照（按成交额×量比预筛）…");', 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('scan ok')
