package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * T-74：个股当日主力净额——把「板块的钱」拆到「票」。
 *
 * 为什么要有这个类。
 *
 * 板块页早就有「净额 亿」这一列，但它是**一个板块一个数**：看得见"食品饮料净流入 27.9 亿"，
 * 看不见这 27.9 亿在谁身上。产线算板块净额时本来就是 Σ 成分，明细在内存里算完就丢了，
 * 只留下一个 top1（单票占比）——那是个比例，连是哪只票都说不出来。
 * 于是「这钱在哪些票里」这个问题，界面上无解。
 *
 * 数据来源与口径：assets/stockflow.json，产线 gen_flow.py 按交易日产出，
 * 个股净额 = 新浪 MoneyFlow 的 netamount（元 → 亿），板块净额 = Σ 成分。
 * 两边同一天、同一份明细，所以 Σ成分 == boardflow 的 mf 是**恒等式**，不是巧合；
 * 页面上的板块净额和成分净额相加必须相等，这条可以直接当断言写。
 *
 * 一条边界：这是「主力净额」（大单口径），不是全市场资金净流入，也不能和成交额相除当比率用。
 * 停牌/取不到就是没有，不给 0 —— 0 会被读成"资金持平"。
 */
public final class StockFlow {

    static volatile boolean ok = false;
    static volatile String d = "";
    static volatile int n = 0;
    static volatile Map<String, Double> S = Collections.emptyMap();     // code -> 净额(亿)
    static volatile Map<String, JSONObject> B = Collections.emptyMap(); // 板块 -> {top,in,n,tot,mf}

    public static boolean ok() { return ok; }
    public static String date() { return d; }
    public static int n() { return n; }

    /** 个股净额（亿）；没有就是 null，调用方不许当 0。 */
    public static Double of(String code) {
        if (code == null) return null;
        return S.get(code);
    }

    /** 该板块的净额明细（top3 票 + 流入家数）；没有返回 null。 */
    public static JSONObject board(String name) {
        return name == null ? null : B.get(name);
    }

    public static void putMeta(JSONObject o) {
        o.put("fo", d);
        o.put("fon", n);
    }

    /** 一次读全量（129KB），之后走内存。日期跟着文件走，不跟本地时钟。 */
    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetTxt(c, "stockflow.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            JSONObject j = new JSONObject(s);
            d = j.optString("d", "");
            n = j.optInt("n", 0);
            Map<String, Double> m = new HashMap<String, Double>();
            JSONObject so = j.optJSONObject("s");
            Iterator<?> it = so == null ? null : so.keys();
            while (it != null && it.hasNext()) {
                String k = String.valueOf(it.next());
                m.put(k, Double.valueOf(so.optDouble(k, 0)));
            }
            Map<String, JSONObject> bm = new HashMap<String, JSONObject>();
            JSONObject bo = j.optJSONObject("b");
            Iterator<?> it2 = bo == null ? null : bo.keys();
            while (it2 != null && it2.hasNext()) {
                String k = String.valueOf(it2.next());
                JSONObject o = bo.optJSONObject(k);
                if (o != null) bm.put(k, o);
            }
            if (m.isEmpty()) return false;
            S = m;
            B = bm;
            ok = true;
            return true;
        } catch (Throwable e) {
            System.err.println("STOCKFLOW 读取失败: " + e);
            return false;
        }
    }
}
