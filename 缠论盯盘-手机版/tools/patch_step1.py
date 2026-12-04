# -*- coding: utf-8 -*-
"""第一步四项：手动扫描换取样源 / 阈值统一 / 板块≤3 / 自动候选补算30分。"""
import io

# ---------- 1) AutoCand.snapshot 变 public ----------
P = 'src/com/doubao/chanlun/AutoCand.java'
s = io.open(P, encoding='utf-8').read()
s = s.replace('    static List<String[]> snapshot(Context ctx) {',
              '    public static List<String[]> snapshot(Context ctx) {', 1)

# 前 20 名补算 30 分钟共振
old = """                    // ④ 同板块最多 2 只 + 上限 10 只"""
new = """                    // 前 20 名补算 30 分钟共振（手动扫描里最有用的一环，成本很低）
                    int m30 = Math.min(idx.size(), 20);
                    for (int k = 0; k < m30; k++) {
                        Data.Row r30 = kk.get(idx.get(k).intValue());
                        try {
                            Data.kl30(r30);
                            int add = 0;
                            if (r30.buy30 != null && (r30.buy30.contains("三买") || r30.buy30.contains("回踩上"))) add += 8;
                            if (r30.buy30 != null && r30.buy30.contains("破位")) add -= 12;
                            if (r30.buy60 != null && r30.buy60.contains("破位")) add -= 6;
                            int pos = idx.get(k).intValue();
                            ss.set(pos, Integer.valueOf(ss.get(pos).intValue() + add));
                        } catch (Throwable ignore) { }
                        try { Thread.sleep(200); } catch (Throwable ignore) { }
                    }
                    Collections.sort(idx, new Comparator<Integer>() {
                        @Override public int compare(Integer a, Integer b) {
                            return ss.get(b.intValue()) - ss.get(a.intValue());
                        }
                    });

                    // ④ 同板块最多 2 只 + 上限 10 只"""
assert old in s
s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('autocand ok')

# ---------- 2) ScanActivity：取样源 + 板块 ----------
P = 'src/com/doubao/chanlun/ScanActivity.java'
s = io.open(P, encoding='utf-8').read()

old = """        ui("第一步：拉全市场涨幅榜…");"""
new = """        ui("第一步：拉全市场快照（按成交额×量比预筛）…");"""
assert old in s
s = s.replace(old, new, 1)

old = """                    try { Data.loadMarket(ScanActivity.this); } catch (Exception ignore) { }   // 先更新市场温度（涨跌家数/涨停/外围）
                    try { cand = fetchSina(); srcName = "新浪涨幅榜"; } catch (Exception e1) { cand = null; }
                    if (cand == null || cand.isEmpty()) {
                        try { cand = fetchEast(); srcName = "东财涨幅榜"; } catch (Exception e2) { cand = new ArrayList<String[]>(); }
                    }"""
new = """                    try { Data.loadMarket(ScanActivity.this); } catch (Exception ignore) { }   // 先更新市场温度（涨跌家数/涨停/外围）
                    // 取样源统一成「全市场快照 + 预筛」：不再按涨幅榜挑当天最热的票
                    try {
                        List<String[]> sn = AutoCand.snapshot(ScanActivity.this);
                        cand = new ArrayList<String[]>();
                        for (String[] c : sn) {
                            cand.add(new String[]{c[0], c[1], c[2], c[3], c[4], "",
                                    "成交 " + Data.fmt(Data.num(c[5]) / 1e8, 2) + "亿 · 量比 " + Data.fmt(Data.num(c[6]), 1),
                                    c[5]});
                        }
                        srcName = "全市场快照（按成交额×量比取前 " + cand.size() + " 只）";
                    } catch (Exception e0) { cand = null; }
                    if (cand == null || cand.isEmpty()) {
                        try { cand = fetchSina(); srcName = "新浪涨幅榜(备用)"; } catch (Exception e1) { cand = null; }
                    }
                    if (cand == null || cand.isEmpty()) {
                        try { cand = fetchEast(); srcName = "东财涨幅榜(备用)"; } catch (Exception e2) { cand = new ArrayList<String[]>(); }
                    }"""
assert old in s
s = s.replace(old, new, 1)

old = """                    // ——— 第四步：取前 15 只的所属板块 + 板块涨幅（每只 1 请求，供“板块热度”排序）———
                    int heatN = Math.min(kept.size(), 15);"""
new = """                    // ——— 第四步：取前 30 只的所属板块 + 板块涨幅（每只 1 请求，供“板块热度”排序与同板块限额）———
                    int heatN = Math.min(kept.size(), 30);"""
assert old in s
s = s.replace(old, new, 1)

old = """                    final String tsNow = Data.now();
                    if (!kept.isEmpty()) Store.setLastScan(ScanActivity.this, Data.rowsToJson(kept), tsNow);"""
new = """                    // 同板块最多 3 只（避免一次扫出一堆同题材）
                    List<Integer> allowed = new ArrayList<Integer>();
                    java.util.HashMap<String, Integer> bcnt = new java.util.HashMap<String, Integer>();
                    for (int k = 0; k < idxs.size(); k++) {
                        int i = idxs.get(k).intValue();
                        String ind = kept.get(i).ind == null ? "" : kept.get(i).ind;
                        if (!ind.isEmpty()) {
                            Integer u0 = bcnt.get(ind);
                            int u = u0 == null ? 0 : u0.intValue();
                            if (u >= 3) continue;
                            bcnt.put(ind, Integer.valueOf(u + 1));
                        }
                        allowed.add(idxs.get(k));
                    }
                    idxs.clear();
                    idxs.addAll(allowed);

                    final String tsNow = Data.now();
                    if (!kept.isEmpty()) Store.setLastScan(ScanActivity.this, Data.rowsToJson(kept), tsNow);"""
assert old in s
s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('scan ok')
