package com.doubao.chanlun;

import android.content.Context;

/**
 * 10.3.0：扫描结果自动进观察区。
 *
 * 用户 12-03 要求「选票里面选出来的自动保存到观察区，观察区只是观察」：
 * 每轮扫描成功后，把「可做（0）+ 相对最优（1）」直接写进观察区，不用再逐只点「存观察区」。
 * 观察（2）/ 剔除（3）不收——观察区是能做的票的存档，不是全量名单。
 *
 * 同一天重扫只覆盖同一只票的快照，不重复（Store.scanAdd 按 code 覆盖），
 * 历史日期全部保留，观察区按日期往回翻。
 */
public class ScanFeed {

    static final int MAX = 20;                 // 一轮最多自动存 20 只（当前名单上限也是 20）
    static final String FLAG = "auto";

    /** 扫描成功后调用。返回实际写入只数。只有 auto 标记进观察区，不做任何判定或加权。 */
    static int save(Context c, ScanEngine.Result r) {
        if (c == null || r == null || r.rows == null) return 0;
        String ts = Fmt.now();
        int n = 0;
        for (int i = 0; i < r.rows.size() && n < MAX; i++) {
            Data.Row x = r.rows.get(i);
            if (x == null || x.code == null || x.code.isEmpty()) continue;
            if (x.grade > 1) continue;                 // 只收 可做 / 相对最优
            if (x.price <= 0) continue;                // 没价的不存，免得存档里出现 0
            double sup0 = x.support != null && x.support.length > 0 ? x.support[0] : 0;
            double res0 = x.resist != null && x.resist.length > 0 ? x.resist[0] : 0;
            Store.scanAdd(c, x.code, x.name, x.price, x.buy, x.zd, x.zg, sup0, res0, ts, true);
            n++;
        }
        if (n > 0) Store.scanHygiene(c);
        return n;
    }

    /** 当天扫描后观察区里有多少只是今天存进去的（给页面标题用） */
    static int todayCount(Context c) {
        String day = Fmt.now().substring(0, 10);
        int n = 0;
        for (String ln : Store.scanPool(c).split("\n")) {
            String[] p = ln.trim().split("\\|", -1);
            if (p.length > 2 && p[1].startsWith(day) && p.length > 9 && FLAG.equals(p[9])) n++;
        }
        return n;
    }
}
