package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 9.8.0：单票诊断。
 *
 * 只做三件事：说清现在是什么状态、给依据、给「什么信号会让这句话作废」。
 * 不产出买卖结论——判定链（名单/批次）是唯一出口，这里再下一个判断就是 8.9.0 禁止的第二处独立判断。
 * 判据与阈值见交付文档「单票诊断规则表.html」，改动请先改表。
 */
public class Diagnose {

    public String verdict = "";   // 一句结论（描述性，不含买卖指令）
    public String sub = "";       // 折叠摘要
    public String text = "";      // 分段正文
    public boolean thin = false;  // 数据不足，本次不做诊断
    public int ord = 50;          // 9.9.1：横向比较的排序键（小=先看），只由结构与位置决定
    // 9.10.16：全池页要按配色规范分「票/做不做/为什么」三层，得把原料单独摊出来，
    // 不能靠切 text——切正文等于让 UI 依赖字符串格式，改一句话版面就崩
    public String cls = "";       // 六类结构名
    // 10.5.0：量·资金陈列用（只显示，不参与判定与排序）
    public double amt = 0;        // 今日成交额（亿）
    public double volr1 = 0;      // 今日量 / 昨日量（0=算不出）
    public boolean hasV1 = false;
    public double vr1p = 0, vToday = 0, vPrev = 0;   // 10.6.0：同刻量比 + 今日量 / 昨同刻量（股）
    public boolean vr1full = false;                   // 该倍数是否全天口径
    public double vwapT = 0, vwapP = 0, amtP = 0;    // 10.7.0：今日实时均价 / 昨日均价 / 昨日成交额（亿）
    public String qDay = "";                         // 11.6.5：行情快照所属交易日（决定「今/昨」还是「收/前」）
    public double hi = 0, lo = 0;                     // 10.7.0：今日最高 / 最低
    public double pc = 0;                             // 10.7.13：昨收，振幅的分母
    public double main = 0, mainr = 0, f5 = 0;
    public String fdate = "";     // 资金所属交易日 yyyyMMdd
    public boolean hasFlow = false;
    public String posName = "";   // 中枢位置全称
    public String posShort = "";  // 中枢位置简称（卡片用）
    public String flowShort = ""; // 价量资简称
    public String contra = "";    // 反证句：什么条件下上面全作废
    public double zd = 0, zg = 0, pos = 0;   // 中枢下沿/上沿/分位
    /** 9.10.18：正文按段给 UI，不再让弹层去切 text——《结构》《位置》…本来就是六个独立判断 */
    public java.util.List<String[]> blocks = new java.util.ArrayList<String[]>();

    public static Diagnose of(JSONObject o) {
        Diagnose g = new Diagnose();
        double price = o.optDouble("price", 0);

        // 中枢口径：确认中枢优先，取不到退回当前中枢（规则表 §1 脚注）
        double zdC = o.optDouble("zdC", 0), zgC = o.optDouble("zgC", 0);
        double zd = zdC > 0 ? zdC : o.optDouble("zd", 0);
        double zg = zgC > 0 ? zgC : o.optDouble("zg", 0);
        boolean conf = zdC > 0 && zgC > 0;

        int npts = o.optInt("npts", 0);
        int zsn = o.optInt("zsn", 0);
        String dir = o.optString("d", "--");
        boolean up = dir.contains("上") || o.optInt("segd", 0) > 0;

        String err = o.optString("err", "");
        boolean nocatch = o.optInt("nocatch", 0) == 1;
        boolean envMiss = o.optString("ind", "").isEmpty() && o.optString("reg", "").isEmpty()
                && o.optString("con", "").isEmpty() && !o.optBoolean("hasflow", false);
        // 9.10.2：修正。nocatch=1 的语义是「次日大概率买不进（一字板/涨停封板）」，不是「没抓到数据」；
        // 早先把它算进 thin，涨停票会被判成「数据不全，不做诊断」——这跟事实相反，数据是全的。
        g.thin = !err.isEmpty() || price <= 0;

        // ===== 结构归类（6 类，命中即停）=====
        String cls;
        if (zg <= 0 || zd <= 0 || npts < 3) cls = "无结构";
        else if (price < zd) cls = "破位";
        else if (price > zg) cls = "突破";
        else if (zsn >= 3) cls = "中枢震荡";
        else cls = up ? "上升笔" : "下降笔";

        // ===== 位置分档 =====
        double pos = (zg > zd) ? (price - zd) / (zg - zd) : 0;
        String posName = pos < 0 ? "已破下沿" : pos < 0.33 ? "中枢下沿区"
                : pos < 0.67 ? "中枢中段" : pos <= 1.0 ? "中枢上沿区" : "上沿之上";
        double dUp = zg > 0 ? (zg / price - 1) * 100 : 0;     // 距上沿（正=还有空间）
        double dDn = zd > 0 ? (zd / price - 1) * 100 : 0;     // 距下沿（负=下方空间）

        // 10.5.0：把「量·资金」的原料单独留在 g 上，UI 不切字符串（切正文等于让版面依赖文案）
        g.amt = o.optDouble("amt", 0);
        g.hasV1 = o.has("volr1") && o.optDouble("volr1", 0) > 0;
        g.volr1 = o.optDouble("volr1", 0);
        g.vr1p = o.optDouble("vr1p", 0);
        g.vr1full = o.optInt("vr1full", 0) == 1;
        g.vToday = o.optDouble("vt", 0);
        g.vPrev = o.optDouble("vp", 0);
        g.vwapT = o.optDouble("wvt", 0); g.vwapP = o.optDouble("wvp", 0); g.amtP = o.optDouble("amtp", 0);
        // 11.6.5：快照日。非交易日/盘前，「今天」其实不存在，文案要说「收 T / 前 T-1」
        g.qDay = o.optString("qd", "");
        // 11.6.5：删掉「昨额 = 今额 / 较昨倍数」这条兜底。分子分母同源相除，
        // 非交易日恰好都指向 T 日，乘回来就是今额本身——「今=昨」就是这么被坐实的。
        // 缺就不显示，宁可少一个数。
        g.hi = o.optDouble("high", 0); g.lo = o.optDouble("low", 0); g.pc = o.optDouble("prev", 0);
        g.main = o.optDouble("main", 0);
        g.mainr = o.optDouble("mainr", 0);
        g.f5 = o.optDouble("f5", 0);
        g.fdate = o.optString("fdate", "");
        g.hasFlow = o.optBoolean("hasflow", false);

        // ===== 价量资一致性 =====
        boolean hasVol = o.has("volr");
        double volr = o.optDouble("volr", 0);
        // 10.7.15：盘中用同刻校准值（收盘后两者相等），否则上午会把正常量能读成"缩量"
        double volrT = o.optDouble("volrt", volr);
        boolean volrSame = volrT > 0 && Math.abs(volrT - volr) > 0.005;
        if (volrT > 0) volr = volrT;
        boolean hasFlow = o.optBoolean("hasflow", false);
        double main = o.optDouble("main", 0), mainr = o.optDouble("mainr", 0);
        boolean hasB = o.has("bchg");
        double bchg = o.optDouble("bchg", 0), chgp = o.optDouble("chgp", 0);
        String flowWord = "量价资未取到";
        if (hasVol && hasFlow) {
            if (volr >= 1.30 && main > 0) flowWord = "量价资同向（放量、资金净流入）";
            else if (volr >= 1.30 && main < 0) flowWord = "放量但资金在走";
            else if (volr < 0.80 && main < 0 && chgp > 0) flowWord = "缩量上行、资金在走";
            else if (volr < 0.80 && main < 0) flowWord = "缩量阴跌、没有承接";
            else if (volr < 0.80 && main > 0) flowWord = "缩量净流入（筹码偏紧，需连看 2~3 日）";
            else if (main > 0) flowWord = "温和净流入（量未放大）";
            else flowWord = "量价平平";
        }

        // ===== 期望与风险 =====
        int hwr = o.optInt("hiwr", 0), hnet = o.optInt("hinet", 0), hn = o.optInt("hin", 0);
        double rr = o.optDouble("rr", 0), atgt = o.optDouble("atgt", 0), tgt = o.optDouble("target", 0);
        double faildist = o.optDouble("faildist", 0);
        String lim = o.optString("lim", ""), gap = o.optString("gap", ""), lhb = o.optString("lhb", "");

        // ===== 结论（按 §8 固定顺序：风险否决 → 结构 → 位置 → 一致性）=====
        if (g.thin) {
            g.verdict = "本次数据不全（" + (err.isEmpty() ? "缺报价或抓取未完成" : "接口报错") + "），不做诊断";
        } else if ("破位".equals(cls)) {
            g.verdict = "已跌破中枢下沿，结构作废——先别动，等重新站回 ZD 并放量再看";
        } else if (lim.contains("一") || lim.contains("连")) {
            g.verdict = "封板中，买不进也卖不掉——位置与期望这一页都不作数，先看开板后怎么走";
        } else if ("无结构".equals(cls)) {
            g.verdict = "笔与中枢还没成形——结构判断不成立，这只票现在只看不算";
        } else if ("突破".equals(cls)) {
            g.verdict = "已站上中枢上沿——按突破口径看，回抽不破 ZG 才算站稳";
        } else {
            String act = pos < 0.33 ? "位置占优，看能否守住 ZD"
                    : pos < 0.67 ? "不上不下，等方向选出来"
                    : "位置不占优，等回踩再看，不建议追";
            g.verdict = "日线" + cls + "，" + posName + "，" + flowWord + "——" + act;
        }
        g.cls = cls; g.posName = posName; g.zd = zd; g.zg = zg; g.pos = pos;
        // 9.8.1：摘要要给池行用，必须是成词短语而不是截断——"缩量上行、资金在"这种断句等于没写
        String posShort = pos < 0 ? "已破下沿" : pos < 0.33 ? "下沿区" : pos < 0.67 ? "中段" : pos <= 1 ? "上沿区" : "上沿之上";
        String flowShort = flowWord.startsWith("量价资同向") ? "放量流入"
                : flowWord.startsWith("放量但") ? "放量出货"
                : flowWord.startsWith("缩量上行") ? "缩量上行"
                : flowWord.startsWith("缩量阴跌") ? "缩量阴跌"
                : flowWord.startsWith("缩量净流入") ? "缩量流入"
                : flowWord.startsWith("温和") ? "温和流入"
                : flowWord.startsWith("量价资未取到") ? "资金缺" : "量价平平";
        // 9.9.1：排序键。下沿区先看（止损距离最短），破位/无结构/缺数据沉底——这不是推荐度
        if (g.thin) g.ord = 100;
        else if ("破位".equals(cls)) g.ord = 90;
        else if ("无结构".equals(cls)) g.ord = 80;
        else if ("突破".equals(cls)) g.ord = 40;
        else g.ord = (int) Math.max(0, Math.min(30, pos * 30));

        g.posShort = posShort; g.flowShort = flowShort;
        g.sub = "无结构".equals(cls) ? "结构未成形 · 只看不算"
                : "破位".equals(cls) ? "已破下沿 · 先别动"
                : "突破".equals(cls) ? "上沿之上 · 看回抽" : posShort + " · " + flowShort;

        // ===== 正文分段 =====
        StringBuilder b = new StringBuilder();

        // ① 结构
        StringBuilder s1 = new StringBuilder();
        if ("无结构".equals(cls)) {
            s1.append("笔数 ").append(npts).append("，中枢边界没算出来——不下结构结论");
        } else {
            s1.append("日线").append(dir.isEmpty() ? "--" : dir);
            s1.append("；中枢 ").append(Fmt.fmt(zd, 2)).append("~").append(Fmt.fmt(zg, 2))
              .append(conf ? "（确认）" : "（当前）");
            if (zsn > 0) s1.append("，已延伸 ").append(zsn).append(" 段")
                    .append(zsn > 3 ? "（>3 段，越久越脆）" : "");
            String d60 = o.optString("dir60", ""), d30 = o.optString("dir30", "");
            if (!d60.isEmpty() || !d30.isEmpty()) {
                s1.append("；60 分 ").append(d60.isEmpty() ? "--" : d60)
                  .append("、30 分 ").append(d30.isEmpty() ? "--" : d30)
                  .append(d60.equals(dir) && d30.equals(dir) ? "（与日线同向）" : "（与日线不同向）");
            }
            String div = o.optString("div", "");
            if (!div.isEmpty()) s1.append("；背驰 ").append(div);
        }
        g.blocks.add(new String[]{"结构", s1.toString()});
        b.append("【结构】").append(s1).append("\n");

        // ② 位置
        if ("无结构".equals(cls)) {
            g.blocks.add(new String[]{"位置", "中枢未成形，位置无意义"});
            b.append("【位置】中枢未成形，位置无意义\n");
        } else {
            String s2 = "现价 " + Fmt.fmt(price, 2)
                    + "；距上沿 " + Fmt.fmt(dUp, 2) + "%、距下沿 " + Fmt.fmt(dDn, 2)
                    + "%，" + posName + "（中枢分位 " + Fmt.fmt(pos * 100, 0) + "%）";
            g.blocks.add(new String[]{"位置", s2});
            b.append("【位置】").append(s2).append("\n");
        }

        // ③ 价量资
        if (envMiss || !hasFlow) {
            g.blocks.add(new String[]{"价量资", "--（资金/板块未取到，本节不下结论）"});
            b.append("【价量资】--（资金/板块未取到，本节不下结论）\n");
        } else {
            StringBuilder s3 = new StringBuilder();
            if (hasVol) {
                s3.append("量能 ").append(Fmt.fmt(volr, 2)).append(volrSame ? "×（较20日中位同刻，" : "×（较20日中位，")
                  .append(volr >= 1.30 ? "放量" : volr < 0.80 ? "缩量" : "平量").append("）");
                if (g.amt > 0) s3.append("，成交 ").append(amtTxt(g.amt));
                if (g.vr1p > 0) {
                    s3.append(g.vr1full ? ("，较" + g.prevWord() + "日 ") : ("，较" + g.prevWord() + "日同刻 "))
                      .append(Fmt.fmt(g.vr1p, 2)).append("×（").append(g.todayWord()).append(" ").append(volTxt(g.vToday))
                      .append(" / ").append(g.prevWord()).append(" ").append(volTxt(g.vPrev)).append("）");
                } else if (g.hasV1) {
                    s3.append("，较" + g.prevWord() + "日全天 ").append(Fmt.fmt(g.volr1, 2)).append("×");
                }
            }
            s3.append(s3.length() > 0 ? "；" : "").append("主力 ").append(Fmt.fmt(main, 2)).append(" 亿（占成交 ")
              .append(Fmt.fmt(mainr, 1)).append("%）");
            if (Math.abs(g.f5) > 0) s3.append("，近5日 ").append(Fmt.fmt(g.f5, 1)).append(" 亿");
            if (!g.fdate.isEmpty()) s3.append("，数据 ").append(mdTxt(g.fdate));
            if (hasB) {
                s3.append("；板块 ").append(Fmt.fmt(bchg, 2)).append("%（个股 ").append(Fmt.fmt(chgp, 2)).append("%，")
                  .append(chgp - bchg >= 0 ? "强于板块）" : "弱于板块）");
            }
            g.blocks.add(new String[]{"价量资", s3.toString()});
            b.append("【价量资】").append(s3).append("\n");
        }

        // ④ 期望（只陈列，不判断好坏）
        StringBuilder s4 = new StringBuilder();
        if (hn > 0) {
            String cnt = hn < 30 ? "同类 " + hn + " 次（样本少，仅供参考）" : "同类 " + hn + " 次";
            s4.append(cnt).append("，收盘卖胜率 ").append(hwr).append("%；净期望 ")
             .append(Fmt.fmt(hnet / 100.0, 2)).append("%（已扣成本）");
            if (rr > 0) s4.append("；赔率 1 : ").append(Fmt.fmt(rr, 2));
            if (atgt > 0) s4.append("；ATR 目标 ").append(Fmt.fmt(atgt, 2));
            if (tgt > 0) s4.append("、压力目标 ").append(Fmt.fmt(tgt, 2));
            g.blocks.add(new String[]{"期望", s4.toString()});
            b.append("【期望】").append(s4).append("\n");
        } else {
            g.blocks.add(new String[]{"期望", "--（该档没有历史样本，不摆净期望）"});
            b.append("【期望】--（该档没有历史样本，不摆净期望）\n");
        }

        // ⑤ 风险
        StringBuilder s5 = new StringBuilder();
        if (faildist > 0) s5.append("距失效位 −").append(Fmt.fmt(faildist, 2)).append("%（跌破即结构作废）");
        s5.append(s5.length() > 0 ? "；" : "").append("T+1：当日买进当日卖不掉，隔夜跳空自己承担");
        if (nocatch) s5.append("；次日大概率买不进（")
                .append(o.optString("ncWhy", "一字板/封板")).append("）");
        if (!gap.isEmpty()) s5.append("；跳空 ").append(gap);
        if (!lim.isEmpty()) s5.append("；").append(lim);
        if (!lhb.isEmpty()) s5.append("；龙虎榜 ").append(lhb);
        g.blocks.add(new String[]{"风险", s5.toString()});
        b.append("【风险】").append(s5).append("\n");

        // ⑥ 反证（这一节是诊断最有用的一句：什么情况下上面全作废）
        String contra;
        if ("破位".equals(cls)) contra = "重新站回 " + Fmt.fmt(zd, 2) + " 上方且放量 2 日 → 破位失败，结构重排";
        else if ("突破".equals(cls)) contra = "跌回 " + Fmt.fmt(zg, 2) + " 下方且放量 → 突破失败，按中枢上沿回落处理";
        else if (pos >= 0.67) contra = "放量 ≥1.30× 站上 " + Fmt.fmt(zg, 2) + " 且主力转净流入 → 改按突破处理，本节作废";
        else if (pos < 0.33) contra = "缩量跌破 " + Fmt.fmt(zd, 2) + " 且次日不收回 → 承接失败，不再等反弹";
        else if (!up) contra = "放量站上 MA20 且日线笔转向上 → 结构改善，可重新评估";
        else contra = "量能回到 1.30× 以上但价格不创新高 → 转弱确认";
        g.contra = contra;
        g.blocks.add(new String[]{"反证", contra});
        b.append("【反证】").append(contra).append("\n");

        b.append("（只描述状态与条件，不构成买卖建议）");
        g.text = b.toString();
        return g;
    }

    /** 10.7.13：振幅 =（高−低）/昨收，与交易所及各家行情软件口径一致。
     *  昨收缺失时才退到除最低价（旧口径）——两者只在跳空日有差，缺数据宁可用旧式也不能显示 0 */
    public double amp() {
        if (hi <= 0 || lo <= 0 || hi <= lo) return 0;
        double base = pc > 0 ? pc : lo;
        return base > 0 ? (hi - lo) / base * 100 : 0;
    }

    /** 10.5.0：成交额说人话。>=1亿 给一位小数，<1亿 给万，缺数返回空 */
    public static String amtTxt(double a) {
        if (a <= 0) return "";
        if (a >= 1) return Fmt.fmt(a, 1) + "亿";
        return Fmt.fmt(a * 10000, 0) + "万";
    }

    /** 10.6.0：成交量说人话（入参是股）。1 手=100 股，显示用万手 */
    /** 11.6.5：非交易日/盘前，「今天」其实是最后交易日 T，文案改「收/前」；交易日仍是「今/昨」 */
    public boolean offDay() {
        String q = qDay == null ? "" : qDay.trim();
        return q.length() >= 8 && !q.substring(0, 8).equals(Data.todayYmd());
    }

    public String todayWord() { return offDay() ? "收" : "今"; }

    public String prevWord() { return offDay() ? "前" : "昨"; }

    public static String volTxt(double sh) {
        if (sh <= 0) return "--";
        double wan = sh / 100.0 / 10000.0;      // 万手
        if (wan >= 100) return Fmt.fmt(wan, 0) + "万手";
        if (wan >= 1) return Fmt.fmt(wan, 1) + "万手";
        return Fmt.fmt(sh / 100.0, 0) + "手";
    }

    // ══ 11.5.7：量比的唯一拼装出口 ══
    // 三条规矩：① 倍数与「今/昨」只有一份拼法，页面不许各写各的；
    // ② 昨量不可用时一律不给倍率（分母不完整＝没有倍率，不是倍率小）；
    // ③ 单位后缀只写一次。
    /** 股 -> 不带单位的万手数字 */
    public static String numWan(double sh) {
        double wan = sh / 100.0 / 10000.0;
        return wan >= 100 ? Fmt.fmt(wan, 0) : Fmt.fmt(wan, 1);
    }

    /** 纯倍数原子（已算好的比值）：<=0 返回空串。页面所有「×」都从这里出 */
    public static String mulTxt(double k) {
        return k > 0 ? Fmt.fmt(k, 2) + "×" : "";
    }

    /** 倍率原子（由量算）：不可用时返回空串，调用方据此换文案 */
    public static String volMul(double vol, double prev) {
        if (vol <= 0 || prev <= 0) return "";
        return mulTxt(vol / prev);
    }

    /** 今/昨同刻量原子：「1287/1054万手」；昨量缺失时退化为「今1287万手」 */
    public static String volPair(double vol, double prev) {
        if (vol <= 0) return "--";
        if (prev <= 0) return "今" + volTxt(vol);
        return numWan(vol) + "/" + numWan(prev) + "万手";
    }

    /** 行内量文案（倍数在前）：首页池行、战法候选卡统一用它 */
    public static String volLine(double vol, double prev) {
        String m = volMul(vol, prev);
        return m.isEmpty() ? volPair(vol, prev) : m + " · " + volPair(vol, prev);
    }

    /** 10.5.0：资金日期 20261202 -> 12-02；不是交易日格式就原样返回 */
    public static String mdTxt(String d) {
        if (d == null || d.length() != 8) return d == null ? "" : d;
        return d.substring(4, 6) + "-" + d.substring(6, 8);
    }
}
