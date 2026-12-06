package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 扫描召回（8.35.0 重写）：股票清单与 π 候选随 APK 内置（assets/scan_cand.json），
 * 实时价走腾讯批量（qt.gtimg.cn，60 只一组），不再依赖东财 clist / 新浪列表。
 *
 * 漏斗：内置 π 候选（按 π 降序）→ 腾讯批量实时价 → 实时硬过滤（保持 π 降序）
 *      → 取 π 头部 DEEP_MAX 只做日线深度结构（手机算力/时间约束，召回 KPI 仍由完整候选集承担）。
 *
 * 返回与旧 AutoCand.pool 同构，scan() 后续 kline/硬剔/打分流程不用改：
 *   {code, name, price, chg%, turn, ind, 描述, amount(元)}
 */
public class Universe {

    static final int CHUNK = 60;
    static final int DEEP_MAX = 60;          // 进入逐只日线深度分析的上限（按 π 降序取头部）
    static final double PRICE_LO = 3, PRICE_HI = 150;
    static final double CH_LO = -3, CH_HI = 5.5;
    static final double TURN_LO = 1, TURN_HI = 30;
    static final double MIN_AMT_YI = 0.5;

    // 本次漏斗各层数量，供页面状态文字如实展示
    public static int lastBase = 0, lastLive = 0, lastDeep = 0;

    static class Base {
        String code, name;
        double pi;
    }

    static List<String[]> pool(Context ctx) throws Exception {
        lastBase = lastLive = lastDeep = 0;
        String txt = WrSync.assetTxt(ctx, "scan_cand.json");
        if (txt == null) throw new RuntimeException("scan_cand.json 缺失");
        JSONObject j = new JSONObject(txt);
        JSONArray arr = j.optJSONArray("cand");
        if (arr == null || arr.length() == 0) throw new RuntimeException("候选为空");
        List<Base> base = new ArrayList<Base>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Base c = new Base();
            c.code = o.optString("code");
            c.name = o.optString("name");
            c.pi = o.optDouble("pi", 0);
            base.add(c);
        }
        lastBase = base.size();

        // 腾讯批量行情：60 只一组，GBK 解码，字段位置与 ScanPool 已验证的口径一致
        Map<String, String[]> quotes = new HashMap<String, String[]>();
        for (int s = 0; s < base.size(); s += CHUNK) {
            StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
            int e = Math.min(s + CHUNK, base.size());
            for (int i = s; i < e; i++) {
                if (i > s) u.append(",");
                u.append(Data.mkt(base.get(i).code)).append(base.get(i).code);
            }
            String t = Data.http(u.toString(), null, "GBK");
            for (String line : t.split(";")) {
                line = line.trim();
                if (!line.startsWith("v_")) continue;
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                if (f.length > 49) quotes.put(line.substring(2, eq), f);
            }
        }

        // 实时硬过滤（价/涨幅/换手/成交额/量比）；base 已按 π 降序，过滤后顺序不变
        List<String[]> out = new ArrayList<String[]>();
        for (Base c : base) {
            String[] f = quotes.get(Data.mkt(c.code) + c.code);
            if (f == null) continue;
            // 8.40.15：除权除息日（XD/DR/XR）一律不选。除权当天价格机械下移 3~10%，
            // 会被 ampPos 判成「超跌」再加 0.20 分，属于系统性假信号，不是概率问题。
            String rn = f.length > 1 && f[1] != null ? f[1].trim() : "";
            if (rn.contains("XD") || rn.contains("DR") || rn.contains("XR")) continue;
            double px = Fmt.num(f[3]);
            double ch = Fmt.num(f[32]);
            double turn = Fmt.num(f[38]);
            double amtWan = Fmt.num(f[37]);       // 成交额，单位万元
            double vr = Fmt.num(f[49]);           // 量比
            if (px < PRICE_LO || px > PRICE_HI) continue;
            if (ch < CH_LO || ch > CH_HI) continue;
            if (turn < TURN_LO || turn > TURN_HI) continue;
            if (amtWan < MIN_AMT_YI * 1e4) continue;
            if (vr < 1) continue;
            double amt = amtWan * 1e4;
            String desc = "成交 " + Fmt.fmt(amt / 1e8, 2) + "亿 · 量比 " + Fmt.fmt(vr, 1)
                    + " · π " + Fmt.fmt(c.pi, 0) + "%";
            out.add(new String[]{c.code, c.name, f[3], f[32], f[38], "", desc, String.valueOf(amt),
                    f.length > 33 ? f[33] : "", f.length > 34 ? f[34] : ""});
        }
        lastLive = out.size();
        if (out.isEmpty()) throw new RuntimeException("实时过滤后无候选");
        // 取 π 头部 DEEP_MAX 只进入逐只日线深度分析；完整候选集仍在包内，召回 KPI 不受影响
        if (out.size() > DEEP_MAX) out = new ArrayList<String[]>(out.subList(0, DEEP_MAX));
        lastDeep = out.size();
        return out;
    }
}
