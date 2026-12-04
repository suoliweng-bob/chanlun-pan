# -*- coding: utf-8 -*-
"""观察区自治：超期归档 + 总量上限 30（用户确认的 1+2）"""
import io

P = 'src/com/doubao/chanlun/Store.java'
s = io.open(P, encoding='utf-8').read()
if 'scanHygiene' not in s:
    anchor = '    /** 清除超过 N 天的旧信号 */'
    assert anchor in s
    code = '''    /** 观察区自治：①扫出超 7 个自然日（≈ T+4 观察窗）自动归档；②总量上限 30 条，超出移最旧。
     *  归档写 scan_arch（code|ts|name|扫价|末价|原因），最多 200 条，留给「结局回收」当原料。
     *  只动观察区，主池不受影响。返回 {超期移出, 超量移出}。 */
    public static int[] scanHygiene(Context c) {
        java.util.Map<String, Double> px = new java.util.HashMap<String, Double>();
        try {
            org.json.JSONArray rows = new org.json.JSONObject(cache(c)).optJSONArray("rows");
            if (rows != null) for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject o = rows.getJSONObject(i);
                if (o.has("err")) continue;
                px.put(o.optString("code"), o.optDouble("price"));
            }
        } catch (Throwable ignore) { }
        String today = Data.now().substring(0, 10);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
        java.util.List<String[]> keep = new java.util.ArrayList<String[]>();
        java.util.List<String> arch = new java.util.ArrayList<String>();
        int old = 0, over = 0;
        for (String ln : scanPool(c).split("\\n")) {
            ln = ln.trim();
            if (ln.isEmpty()) continue;
            String[] p = ln.split("\\\\|", -1);
            if (p.length < 2) continue;
            long dd = -1;
            try { dd = (f.parse(today).getTime() - f.parse(p[1]).getTime()) / 86400000L; } catch (Exception ignore) { }
            if (dd > 7) { old++; arch.add(archLine(p, px, "超期")); }
            else keep.add(p);
        }
        int MAX = 30;
        while (keep.size() > MAX) {
            int mi = 0;
            for (int i = 1; i < keep.size(); i++)
                if (keep.get(i)[1].compareTo(keep.get(mi)[1]) < 0) mi = i;
            arch.add(archLine(keep.remove(mi), px, "超量"));
            over++;
        }
        if (old + over > 0) {
            java.util.List<String> lines = new java.util.ArrayList<String>();
            for (String[] p : keep) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < p.length; i++) { if (i > 0) sb.append("|"); sb.append(p[i]); }
                lines.add(sb.toString());
            }
            setScanPool(c, join(lines));
            java.util.List<String> al = new java.util.ArrayList<String>();
            for (String ln : str(c, "scan_arch", "").split("\\n")) {
                ln = ln.trim();
                if (!ln.isEmpty()) al.add(ln);
            }
            al.addAll(arch);
            while (al.size() > 200) al.remove(0);
            setStr(c, "scan_arch", join(al));
        }
        return new int[]{old, over};
    }

    static String archLine(String[] p, java.util.Map<String, Double> px, String why) {
        Double last = px.get(p[0]);
        return p[0] + "|" + p[1] + "|" + (p.length > 2 ? p[2] : "") + "|" + (p.length > 3 ? p[3] : "")
                + "|" + (last == null || last <= 0 ? "" : String.format("%.2f", last)) + "|" + why;
    }

'''
    s = s.replace(anchor, code + anchor, 1)
    io.open(P, 'w', encoding='utf-8').write(s)
    print('store ok')

# 观察区 onResume 自动跑一次
P = 'src/com/doubao/chanlun/ScanPoolActivity.java'
s = io.open(P, encoding='utf-8').read()
old = """    @Override protected void onResume() {
        super.onResume();
        load();"""
new = """    @Override protected void onResume() {
        super.onResume();
        try {
            int[] hy = Store.scanHygiene(this);
            if (hy[0] + hy[1] > 0)
                Toast.makeText(this, "已自动归档 " + (hy[0] + hy[1]) + " 条（超期 " + hy[0] + " / 超量 " + hy[1] + "）",
                        Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) { }
        load();"""
assert old in s
s = s.replace(old, new, 1)
# 状态行加上限提示
s = s.replace('status.setText("共 " + items.length + " 只"', 'status.setText("共 " + items.length + " 只（上限 30，超期自动归档）"', 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('pool ok')

# 自动候选写完也清一次
P = 'src/com/doubao/chanlun/AutoCand.java'
s = io.open(P, encoding='utf-8').read()
if 'scanHygiene' not in s:
    key = 'Store.setScanPool(ctx'
    idx = s.find(key)
    assert idx > -1
    end = s.index('\n', idx)
    s = s[:end + 1] + '                        Store.scanHygiene(ctx);\n' + s[end + 1:]
    io.open(P, 'w', encoding='utf-8').write(s)
    print('autocand ok')
else:
    print('autocand skip')
