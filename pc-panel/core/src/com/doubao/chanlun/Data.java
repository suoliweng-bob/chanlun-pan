package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Data {

    public static class Row {
        public String code, name, status = "observe", ind = "", reg = "", con = "";
        public double price, prev, chgp, high, low, turn, amt;
        public double pe, pb, mcap;   // 市盈率TTM / 市净率 / 总市值(亿)
        public double ma5, ma10, ma20;
        public double dif, hist, histPrev;
        public String dir = "--", zs = "--", buy = "无";
        public double zg = 0, zd = 0, target = 0;
        public double zgC = 0, zdC = 0;   // 8.19.4：已确认笔算的中枢（不含当前这一笔的极值点）
        public String sbase = "";         // 8.20.0：结构基准日（最后一根已收盘日K，YYYYMMDD）
        public int nocatch = 0;            // 8.20.1：次日大概率买不进（涨停封板/一字板）
        public String ncWhy = "";          // 原因：一字板 / 涨停封板
        public double[] biLows;          // 8.19.4：笔低点（升序），失效位用它，不再用中枢下沿
        public double biLastPx = 0;      // 最后一笔的极值价（未确认）
        public int biLastK = 0;          // 1=顶 -1=底
        public int npts = 0;              // 8.11.0：当前口径下切出多少笔（严格笔会明显少于 6% 阈值）
        public String bps = "";           // 9.9.0：最近 12 个笔顶点 "idx|dir|px;..."，K 线图据此画笔（原来只存了笔数）
        // 9.5.0：线段（笔→段）。segN=段数，segDir=末段方向(1上/-1下)，segD0=末段起点日，segOpen=末段未确认
        public int segN = 0;
        public int segDir = 0;
        public String segD0 = "";
        // 9.5.1：段中枢（最后三段重叠）。只作背景，不当止损——实测 ZD 比笔中枢 ZD 远 13.7%，挂上去等于亏 15% 才走
        public double szg = 0, szd = 0;
        // 9.5.8（P1-6）：中枢延伸段数（含原来的 3 段）。只做标注，不参与任何判定
        public int zsN = 0;
        public double zgB = 0, zdB = 0;   // 中期中枢（12%阈值）
        public double[] support = new double[0], resist = new double[0];
        public double main, mainr;
        public String flowDate = "";
        public String envErr = "";      // 9.3.11：环境取数失败原因（页面直接显示，不再静默吞掉）   // 资金数据日期（休市时为上一交易日）
        public boolean hasFlow;
        public double zd0, zg0, zd30_0;   // 上一轮的结构位（用于显示“变了没/往哪变”）        // 是否取到资金数据（取不到不参与评分，避免误判"流出")
        public double bchg, bflow;      // 板块涨跌 / 板块主力净额(亿)
        public int emo;                 // 情绪总分 0-100（市场 60% + 个股 40%）
        public int emoMarket, emoStock; // 市场温度 / 个股强度
        public String emoDet = "";      // 情绪构成
        public double volr = 1;         // 今日成交额 / 前20日中位额（8.26.0 起；注释原写5日均，已过时）
        public double volr1 = 0;        // 10.5.0：今日成交额 / 昨日成交额（0=未知，不显示，不当成 1）
        public double volrT = 0;        // 10.7.15：同刻校准后的 volr（盘中按已走分钟折算，收盘后等于 volr）
        public double vr1p = 0;         // 10.6.0：同刻量比 = 今日累计量 / 昨日同一时刻累计量（0=未知）
        public boolean vr1full = false; // 10.6.0：该 ratio 是否是全天口径（收盘后/非交易日）
        public double vToday = 0, vPrev = 0; // 10.6.0：今日累计量 / 昨日同刻累计量（股），分子分母都上屏
        public double vwapT = 0, vwapP = 0;  // 10.7.0：今日实时均价 / 昨日均价
        public double volT = 0;              // 11.4.1：今日累计成交量（股），腾讯 f36(手)×100；均价的分母
        public String qDay = "";             // 11.6.5：行情快照所属交易日（腾讯 f30 的日期）
        public double amtP = 0;              // 10.7.0：昨日成交额（亿），由昨日均价×昨日全天量推得
        public double volP = 0;              // 11.6.6：前一交易日全日成交量（股），日线倒数第二根
        public double volrD = 0;             // 11.6.6：日线口径量比 = T 全日量 / T-1 全日量（非交易日唯一可用口径）
        public double ma20w = 0;        // 周线 MA20
        public String wt = "周线--";     // 周线趋势
        public String reso = "";        // 共振/逆势/中性
        public String ann = "";         // 最新公告标题
        public String annDate = "";     // 公告日期
        public String m30 = "--";        // 30分钟结构一句话
        public double zg30, zd30, ma30, sup30, res30;
        public String buy30 = "无", dir30 = "--";  // 30分钟买卖点/笔
        public String m60 = "--";        // 60分钟结构一句话
        public double zg60, zd60, ma60;
        public String buy60 = "无", dir60 = "--";
        public String sell = "无";        // 缠论卖点（三卖/中枢下方/动能转弱/跌破中枢下沿）
        public String reso2 = "";         // 两周期同向性：共振/不同向/仅单周期
        public String div = "无";         // 背驰定量结论
        public String t1 = "B";           // 结构档 A/B/C（距失效+方向+MA5）
        public double faildist = 0;       // 距短线失效位的百分比（正=还在上方）
        public double failPx = 0;         // 失效位价格（与剧本"破位全清"同一根线）
        public String failSrc = "";       // 失效位来源：日线中枢下沿 / 日线支撑 / 30分中枢下沿
        public double atr = 0;            // ATR20（元）：v7.53 起止损位按它让开插针
        public double stop = 0;           // 止损位（8.8.0 C 档）：结构位落在 0.5~1.5 ATR 内用它，否则回落 1.0 ATR
        public double atrMul = 0;         // 止损距离折算的 ATR 倍数（>2.0 视为装饰位，禁止上屏）
        // 9.5.6（P1-10）：止损口径 1=结构位 2=ATR机械 3=失效位兜底 4=中枢下沿兜底 0=老缓存未知
        // 以前页面一律写「机械执行」，哪怕这条止损其实挂在笔低点上——用户以为止损在结构上，实际是 ATR
        public int stopK = 0;
        public double atrTgt = 0;         // ATR 目标位（entry+1.5ATR），8.35.3
        public double rr = 0;             // 盈亏比 = 目标空间 / 止损空间（>0 才有效）
        public double f5 = 0;             // 近 5 个交易日主力净额合计(亿)
        public int bonus = 0;             // 加分 0~4（资金/外围/量能/情绪/板块，五项全中按 3 记）
        // 9.10.29：选票判定层结果（Grade 填，页面只读）。规则见 Grade.java，与 tools/score5.py 同源
        public int[] s5;                  // {形态,量能,强度,位置,分桶} 各 0/1/2
        public int s5tot = 0;             // 五项合计 0~10
        public int grade = 2;             // 0 可做 / 1 相对最优 / 2 观察 / 3 剔除
        public double eshrink = Double.NaN;  // 收缩后净期望（%，T+4）
        public String gwhy = "";          // 分流理由，页面直接显示
        // 10.0.1：选票精算与展示状态。默认兼容 10.0.0 缓存；新扫描会逐只显式赋值。
        public int scanStage = 1;         // 0=未精算/30分钟缺失，1=已完成最终精算
        public String scanIssue = "";     // 未精算原因或数据完整性说明
        public boolean scanListed = true; // 同板块限额后是否进入本轮展示名单
        public String scanExclude = "";   // 未进入展示名单的原因
        public int heat = 0;              // 1=五项全中（过热，历史次日 35.9%）
        public String act = "C";          // 可做度 A/B/C（回溯：≥3 分 T+1 55%、≤1 分 42%）
        public String hold = "不做";       // 建议持有窗口 T+3 / T+2 / T+1 / 不做
        public int t1w, t2w, t3w, t4w;    // T+1~T+4 历史上涨胜率(%)（查表，非预测）
        public String hi = "";            // 超跌反弹档 A/B/C/D（空=不命中）
        public int hiwr, hinet, higr;     // 该档「建议持有期 + 到期收盘卖」历史胜率(%) / 净期望(×100) / 星级
        public int hihold, hin;           // 建议持有交易日数（3=持到 T+4 收盘卖）/ 该档历史事件数
        public double vol20;              // 近 20 日涨跌幅标准差（波动度）
        public double pos60 = -1;         // 60 日区间位置 0~1（π 分档用；-1=数据不足）
        public double divr = 1;           // 力度比（后段柱面积均值/前段），9.5.7 起按跨度归一
        public String lim = "", gap = "", lb = "";  // 涨停跌停 / 跳空 / 连板
        public String warn = "";          // A股避雷
        public double vwap = 0, vwDev = 0; // 日内均价与偏离
        public String seg = "";           // 分时四段
        public double vr = 0;             // 量比（同期）
        public String lhb = "";           // 龙虎榜最近一次
        public int score;
        public String tier = "回避";
        public String scoreDet = "";
        public String err = null;
    }

    // 8.40.7：补全版本号。原来只有 "…AppleWebKit/537.36" 就断了，东财/新浪的 WAF 会当成脚本，
    // 表现就是「偶尔能取、经常被掐连接」
    static final String UA = "Mozilla/5.0 (Linux; Android 13; HUAWEI Mate 30) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36";
    // 日线 / 东财信息缓存：日线 120s、板块资金 300s，避免 1 分钟档被限流
    /** 8.20.0：0=定稿（收盘后/非交易日，结构已确认），1=盘中预备（当日结构未确认，只给预备不给可做） */
    public static int PROV = 0;

    /** 盘中 9:25~15:00 且为工作日 → 预备态；其余时间为定稿态 */
    public static int provNow() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int wd = c.get(java.util.Calendar.DAY_OF_WEEK);
        int hm = c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
        return (wd != 1 && wd != 7 && hm >= 925 && hm < 1500) ? 1 : 0;
    }

    /** 结构基准日展示：20261128 → 11-28 */
    public static String sbaseTxt(String d) {
        if (d == null || d.length() != 8) return "--";
        return d.substring(4, 6) + "-" + d.substring(6, 8);
    }

    // 并发容器：逐票并行取数后，多线程会同时 put/get 这两张表。
    // 原来的 HashMap 在扩容时会丢条目甚至打转（JDK8 后不会打转，但会静默丢 put），
    // 而这里丢一条 = 那只票结构算错，而且不报错——最难查的那种。
    /**
     * 逐票取数的并发度。8 不是随手写的：POC-01 实测 60 只票、1/2/4/8/16/24 线程，
     * 8 线程能把 6.96s 压到 0.89s 且零失败，再往上收益变平、对上游压力变大。
     * 每票内部仍然串行（K线→30分→60分→分时→龙虎榜→资金），所以同时在飞的请求数就是 PAR。
     */
    static final int PAR = 8;

    static final java.util.concurrent.ConcurrentHashMap<String, Object[]> KCACHE
            = new java.util.concurrent.ConcurrentHashMap<String, Object[]>();
    static final java.util.concurrent.ConcurrentHashMap<String, Object[]> ECACHE
            = new java.util.concurrent.ConcurrentHashMap<String, Object[]>();

    /* ---------------- T-100：跨轮磁盘缓存 ----------------
       Runner 是"一轮一个进程"（Serve 每轮 spawn 一次），所以 KCACHE 这类进程内缓存
       实际上从零开始——深刷里 clear 不 clear 都不影响任何东西。
       真正能省下网络请求的，只有落在盘上、下一轮还能读到的缓存。
       只给"按 bar / 按天变"的接口用：30分、60分、龙虎榜。
       日线和分时是每分钟都在变的，仍然每轮现取，不缓存。 */
    static java.io.File cacheDir() {
        String b = System.getProperty("chanlun.base");
        if (b == null || b.isEmpty()) return null;
        java.io.File d = new java.io.File(b, "cache");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 读一份磁盘缓存；过期返回 null。name=子目录名，key=文件名。 */
    static String diskGet(String name, String key, long ttlMs) {
        try {
            java.io.File d = cacheDir();
            if (d == null) return null;
            java.io.File f = new java.io.File(d, name + "/" + key + ".txt");
            if (!f.exists()) return null;
            long ts = f.lastModified();
            if (System.currentTimeMillis() - ts > ttlMs) return null;
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) { return null; }
    }

    static void diskPut(String name, String key, String body) {
        try {
            java.io.File d = cacheDir();
            if (d == null) return;
            java.io.File sub = new java.io.File(d, name);
            if (!sub.exists()) sub.mkdirs();
            java.io.File f = new java.io.File(sub, key + ".txt");
            java.nio.file.Files.write(f.toPath(), body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
    }

    /** 到下一个 bar 边界还有多少毫秒（30分=半点/整点，60分=整点），再留 90 秒给上游定稿。 */
    static long toBarEdgeMs(int barMin) {
        long now = System.currentTimeMillis();
        long min = now / 60000L;
        long left = barMin - (min % barMin);
        return left * 60000L + 90000L;
    }


    /** 10.7.11：批量报价分片。腾讯 q= 接口把代码全拼进 GET，池子一大 URL 就超过服务端上限，
     *  返回空串——四处调用点全都表现为「今天没数据」，且不报错。这里统一按 60 只一片切开取。
     *  @param ids 已经带市场前缀的代码（sh600000 / sz000001） */
    static String qtGet(java.util.List<String> ids) {
        StringBuilder out = new StringBuilder();
        if (ids == null || ids.isEmpty()) return "";
        final int CH = 60;
        for (int s = 0; s < ids.size(); s += CH) {
            int e = Math.min(ids.size(), s + CH);
            StringBuilder q = new StringBuilder("https://qt.gtimg.cn/q=");
            for (int i = s; i < e; i++) { if (i > s) q.append(","); q.append(ids.get(i)); }
            try {
                String t = http(q.toString(), null, "GBK");
                if (t != null && t.length() > 0) out.append(t);
            } catch (Throwable ignore) { }   // 单片失败只丢这一片，不连坐后面
        }
        return out.toString();
    }

    static String http(String url, String referer, String charset) throws Exception {
        return http(url, referer, charset, 8000, 10000);
    }

    /** 8.40.13：超时可指定——多源轮询时不能每跳都吃满 8+10 秒，否则一轮就把 30 秒轻刷档挤爆 */
    static String http(String url, String referer, String charset, int connMs, int readMs) throws Exception {
        long ta = System.currentTimeMillis();
        try {
            return http0(url, referer, charset, connMs, readMs);
        } finally {
            T_NET += System.currentTimeMillis() - ta;
        }
    }

    /**
     * 累计网络等待毫秒。唯一出口是 http()，所有 K 线/分时/资金/公告都从这里过，
     * 于是「一轮里有多少时间在等网络」可以直接读它，不用逐处埋点。
     * 每轮开跑前由 Runner 清零。
     */
    public static long T_NET = 0;
    /** 最近一轮取数段墙钟（报价+市场+票+指数）。并行后 T_NET 会跨线程丢增量，
     *  fetch/struct 那套分解不再自洽，journal 改记这个和并行度。 */
    public static long LAST_MS = 0;

    /* ---------------- 每域名并发观测（T-28） ----------------
     * PAR=8 是"总并发"，不是"单站并发"。8 个 worker 在同一时刻很可能都卡在同一步
     * （比如都在拉 K 线），那就是对同一个站点 8 路并发。POC-01 只验过单域名 8 线程，
     * 现在一轮里混着 qt.gtimg.cn / push2.eastmoney.com / d.10jqka.com.cn 三家，
     * 各家能承受多少、会不会被限速，从来没量过。
     * 这里只做观测：每域名记「当前在飞」「历史峰值」「本轮请求数」，一轮结束打一行日志。
     * 有了这条数据再谈要不要按域名分别限流——没量的限流只是拍脑袋。
     */
    static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>
            H_NOW = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
    static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>
            H_PEAK = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
    static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>
            H_N = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();

    /** 每轮开跑前清一次，否则峰值是"开机以来"的，看不出单轮压力 */
    public static void hostReset() { H_NOW.clear(); H_PEAK.clear(); H_N.clear(); }

    /** 从 URL 里抠主机名，不抛异常（http0 一进来就要用，不能因为解析失败把请求也搭进去） */
    static String hostOf(String url) {
        if (url == null) return "?";
        int a = url.indexOf("://");
        int s = a < 0 ? 0 : a + 3;
        int e = url.indexOf('/', s);
        if (e < 0) e = url.length();
        return s >= e ? "?" : url.substring(s, e);
    }

    static java.util.concurrent.atomic.AtomicInteger hBump(
            java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger> m, String k) {
        java.util.concurrent.atomic.AtomicInteger v = m.get(k);
        if (v == null) {
            m.putIfAbsent(k, new java.util.concurrent.atomic.AtomicInteger());
            v = m.get(k);
        }
        return v;
    }

    /** 峰值只升不降：CAS 循环，避免两个线程同时抬高时把大的那个写丢 */
    static void hPeak(String k, int v) {
        java.util.concurrent.atomic.AtomicInteger p = H_PEAK.get(k);
        if (p == null) {
            H_PEAK.putIfAbsent(k, new java.util.concurrent.atomic.AtomicInteger(v));
            p = H_PEAK.get(k);
        }
        int old;
        do {
            old = p.get();
            if (v <= old) return;
        } while (!p.compareAndSet(old, v));
    }

    /** 一行摘要，按峰值降序：qt.gtimg.cn=8/412 push2.eastmoney.com=8/180 … */
    public static String hostStat() {
        java.util.List<String> ks = new java.util.ArrayList<String>(H_PEAK.keySet());
        final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger> peak = H_PEAK;
        java.util.Collections.sort(ks, new java.util.Comparator<String>() {
            public int compare(String x, String y) {
                return peak.get(y).get() - peak.get(x).get();
            }
        });
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ks.size() && i < 6; i++) {
            String k = ks.get(i);
            if (b.length() > 0) b.append(' ');
            b.append(k).append('=').append(H_PEAK.get(k).get())
             .append('/').append(hBump(H_N, k).get());
        }
        return b.toString();
    }

    private static String http0(String url, String referer, String charset, int connMs, int readMs) throws Exception {
        String _h = hostOf(url);
        java.util.concurrent.atomic.AtomicInteger _now = hBump(H_NOW, _h);
        int _cur = _now.incrementAndGet();
        hPeak(_h, _cur);
        hBump(H_N, _h).incrementAndGet();
        try {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connMs);
        c.setReadTimeout(readMs);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        if (referer != null) c.setRequestProperty("Referer", referer);
        c.setRequestProperty("Connection", "close");
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("http " + code);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        c.disconnect();
        return bo.toString(charset == null ? "UTF-8" : charset);
        } finally {
            _now.decrementAndGet();   // 抛异常也要还回去，否则计数只涨不落，峰值失真
        }
    }

    /**
     * 10.7.41：同 http()，但返回原始字节 —— 拉表完整性校验用。
     * 为什么要字节版：指纹必须在「解码前」的字节上算，先解码再编码遇非法字节/BOM 会被替换，
     * 与产线对文件算出的 md5 对不上，校验就成了永远失败的摆设。
     */
    static byte[] httpRaw(String url, int connMs, int readMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connMs);
        c.setReadTimeout(readMs);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        c.setRequestProperty("Connection", "close");
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("http " + code);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        c.disconnect();
        return bo.toByteArray();
    }

    /**
     * 是否在 A 股交易时段（含集合竞价与尾盘缓冲）。
     *
     * 时区固定东八区，不跟机器走。这台服务可能跑在 UTC 云主机、也可能跑在 Windows 上，
     * 用默认时区时「周一 01:40（北京）」会被算成「周日」，交易时段判断整个反掉——
     * T-24 的 feed 就栽在这上面过，同一个坑不踩第二遍。
     */
    public static boolean isTradingSession() {
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        int w = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (w == java.util.Calendar.SATURDAY || w == java.util.Calendar.SUNDAY) return false;
        int hm = c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
        return (hm >= 915 && hm <= 1135) || (hm >= 1255 && hm <= 1505);
    }

    /**
     * 8.39.9：指数清单（首页横排 / 指数页 / 小组件共用这一份出处，改一处全局一致）。
     * 代码约定：sh/sz 开头走腾讯与新浪；em 开头 = 该指数只有东财有，去掉 em 即 6 位数字，
     * secid 前缀由 EM_SECID 给（中证 2000 在东财属「2.」段，不在沪深「1./0.」段）。
     */
    static final String[][] IDX_BUILTIN = {
            {"sh000001", "上证", "tx", "1.000001"},
            {"sz399001", "深成", "tx", "0.399001"},
            {"sz399006", "创业板", "tx", "0.399006"},
            {"sh000300", "沪深300", "tx", "1.000300"},
            {"em932000", "中证2000", "em", "2.932000"},
            // 10.7.26：恒指走腾讯（qt 的 hkHSI 字段布局与 A 股指数一致，实测 f3 点位 / f32 涨跌幅），
            // K 线走东财 100.HSI（腾讯的 hk 口径接不进现有 kline 通道）；
            // 韩指：东财 100.KS11 在手机上下不来（10.7.26 实测点位全空），
            // 改走新浪国际指数 znb_KOSPI（实测 5518.27 / +169.41 / +3.17%），第四列留东财 secid 只给 K 线用。
            {"hkHSI", "恒生指数", "tx", "100.HSI"},
            // 10.7.28：韩指、日经都统一走东财（与中证2000 同一条通道，secid 第 4 列给），
            // 第 5 列写新浪符号只当兜底：东财全域名取不到时补一格，不至于空着。
            {"emKS11", "韩国综合", "em", "100.KS11", "znb_KOSPI"},
            {"emN225", "日经225", "em", "100.N225", "int_nikkei"}};

    /**
     * 9.3.2：指数清单不再写死。启动时 {@link #loadIdxDefs} 会用 assets/idx.json 或本机覆盖替换；
     * 加载前/配置坏掉时读到的都是内置这份，所以「一份错配置」永远不会把首屏读成空白。
     * 每行四列：代码 / 名称 / 源(tx|em，可空) / 东财 secid（可空，给了就不按段号猜）。
     * 加一个指数 = 在 idx.json 里加一行，不用改代码、不用发版。
     */
    static String[][] IDX = IDX_BUILTIN;
    static boolean idxLoaded = false;
    static final int IDX_MAX = 12;          // 首屏横排最多 12 格，防错配置把首屏撑爆

    public static String[][] idx() { return IDX; }

    /** 10.7.26：指数格里的短名。原来首页写死 {"上证","深成","创业","300","2000"} 按序号取，
     *  清单一旦加行就串位；改成按名称现算，加指数不用再回来改这张表。 */
    static String idxShort(String code, String name) {
        String n = name == null ? "" : name;
        if (n.contains("恒生") || n.contains("恒指")) return "恒指";
        if (n.contains("韩国") || n.contains("KOSPI") || code.toLowerCase().contains("ks11")) return "韩指";
        if (n.contains("创业板")) return "创业";
        if (n.contains("沪深300")) return "300";
        if (n.contains("中证2000")) return "2000";
        if (n.contains("上证")) return "上证";
        if (n.contains("深证成指") || n.contains("深成")) return "深成";
        return n.length() > 4 ? n.substring(0, 4) : n;
    }

    public static void loadIdxDefs(Context c) {
        if (idxLoaded) return;
        idxLoaded = true;
        try {
            String txt = Store.prefs(c).getString("idx_defs", "");
            if (txt == null || txt.trim().isEmpty()) txt = WrSync.assetTxt(c, "idx.json");
            String[][] got = parseIdx(txt);
            if (got != null) IDX = got;
        } catch (Throwable ignore) { }
    }

    /** 9.3.2：设置页改完清单就地重载，不用重启 APP */
    public static void reloadIdxDefs(Context c) { idxLoaded = false; loadIdxDefs(c); }

    /** 解析 {"v":"20261202","i":[["sh000001","上证","tx","1.000001"],…]}；任何一行不合格就丢掉那一行 */
    static String[][] parseIdx(String txt) {
        try {
            if (txt == null || txt.trim().isEmpty()) return null;
            JSONObject j = new JSONObject(txt);
            JSONArray a = j.optJSONArray("i");
            if (a == null) return null;
            java.util.List<String[]> out = new java.util.ArrayList<String[]>();
            java.util.Set<String> seen = new java.util.HashSet<String>();
            for (int k = 0; k < a.length() && out.size() < IDX_MAX; k++) {
                JSONArray r = a.optJSONArray(k);
                if (r == null || r.length() < 2) continue;
                String code = r.optString(0, "").trim();
                String name = r.optString(1, "").trim();
                if (code.length() < 6 || name.isEmpty() || !seen.add(code)) continue;
                out.add(new String[]{code, name, r.optString(2, "").trim(), r.optString(3, "").trim(),
                        r.optString(4, "").trim()});
            }
            return out.isEmpty() ? null : out.toArray(new String[0][]);
        } catch (Throwable ignore) { return null; }
    }

    /** 这一格走哪条源：配置优先，没配就按代码前缀（em=东财，其余腾讯） */
    static String idxSrc(String code) {
        if (code == null) return "tx";
        for (String[] t : IDX) if (t[0].equals(code)) {
            if (t.length > 2 && t[2] != null && !t[2].isEmpty()) return t[2];
            break;
        }
        return code.startsWith("em") ? "em" : "tx";
    }

    /** 能不能塞进腾讯批量行情（tx 源才行；东财独有的那些塞进去只会多一个无效 key） */
    static boolean txIdx(String code) { return "tx".equals(idxSrc(code)); }

    /**
     * 10.7.28：新浪国际指数两种字段表都解，统一折算成腾讯 f[] 下标。
     * znb_ 长表：名称/最新/涨跌额/涨跌幅/…/日期/时间/今开/昨收/最高/最低
     * int_ 短表：名称/最新/涨跌额/涨跌幅（日经），没有昨收和时序——昨收用点位减涨跌额倒算。
     */
    static String[] snParse(String[] p) {
        if (p == null) return null;
        String[] f = new String[40];
        if (p.length >= 12) {
            f[3] = p[1]; f[4] = p[9]; f[5] = p[8];
            f[30] = p[6] + " " + p[7];
            f[32] = p[3]; f[33] = p[10]; f[34] = p[11];
        } else if (p.length >= 4) {
            f[3] = p[1]; f[32] = p[3];
            f[4] = String.valueOf(Fmt.num(p[1]) - Fmt.num(p[2]));
            f[30] = "";
        } else return null;
        return Fmt.num(fs(f, 3)) > 0 ? f : null;
    }

    /** 单只走新浪兜底（只在东财整条断掉时才会被调用，一次请求，别当主源用） */
    static String[] snQuote(String code) {
        try {
            String[] t = null;
            for (String[] x : IDX) if (x[0].equals(code)) { t = x; break; }
            if (t == null || t.length <= 4 || t[4] == null || t[4].isEmpty()) return null;
            String body = http("https://hq.sinajs.cn/list=" + t[4], "https://finance.sina.com.cn/", "GBK");
            int eq = body.indexOf('=');
            if (eq < 0) return null;
            return snParse(body.substring(eq + 1).replace("\"", "").split(",", -1));
        } catch (Throwable ignore) { return null; }
    }

    /** 新浪国际指数的符号：清单第 5 列写了就用（znb_ 长表 / int_ 短表两族），没写按 znb_ + 代码猜 */
    static String sinSym(String[] t) {
        if (t != null && t.length > 4 && t[4] != null && !t[4].isEmpty()) return t[4];
        return "znb_" + (t == null ? "" : t[0].substring(2));
    }

    /** 10.7.27：指数走新浪国际指数（znb_ / int_ 前缀）。韩指、日经——腾讯/东财两路都取不到 */
    static boolean isSnIdx(String code) { return "sn".equals(idxSrc(code)); }

    /** 指数是否走东财（腾讯、新浪都没有 932000 这类中证自编指数） */
    static boolean isEmIdx(String code) { return "em".equals(idxSrc(code)); }

    /** 东财 secid：配置给了就用，否则按代码段推断 —— 新指数只声明一行，不改代码 */
    static String emSecid(String code) { return idxSecid(code); }

    /**
     * 9.2.4：中证官网只认纯代码（932000）。内部代码为标源带 em 前缀，
     * 直接拼进 indexCode 参数会返回 400 Parameter Errors——8.46.7/8.46.8 加的两层
     * 中证官网兜底因此一直空转，东财一断，中证2000 就永久 "--"。
     */
    static String csCode(String code) {
        return code != null && code.startsWith("em") ? code.substring(2) : code;
    }

    /** T-37：北交所判定。8/4 开头的老板段 + 2024 年起统一启用的 920 段。
     *  920 不判成沪市：'9' 在沪深只有 900 沪B，北交所把老代码全迁到了 920。 */
    static boolean isBJ(String code) {
        if (code == null || code.length() < 3) return false;
        return code.startsWith("920") || code.charAt(0) == '8' || code.charAt(0) == '4';
    }

    static String secid(String code) {
        // 8.9.48：指数用带前缀的代码（sh000001 / sz399001 / sz399006），前缀优先
        if (code.startsWith("sh") || code.startsWith("sz")) {
            return (code.startsWith("sh") ? "1." : "0.") + code.substring(2);
        }
        // T-37：东财把北交所挂在 0 市场。实测该市场下北交所快照/K线仍返回空，
        // 所以北交所的行情实际走腾讯/新浪；这里只为拼串一致性，不作为取数依据。
        if (isBJ(code)) return "0." + code;
        return (code.startsWith("6") || code.startsWith("9") ? "1." : "0.") + code;
    }

    static String mkt(String code) {
        if (code.startsWith("sh") || code.startsWith("sz") || code.startsWith("bj")) return code.substring(0, 2);
        if (isBJ(code)) return "bj";
        return code.startsWith("6") || code.startsWith("9") ? "sh" : "sz";
    }

    /** 新浪行情用的 symbol：指数直接就是 sh000001，个股要拼市场前缀 */
    static String sym(String code) {
        if (code.startsWith("sh") || code.startsWith("sz")) return code;
        return mkt(code) + code;
    }

    // ================= 11.4.0：全市场板块归属（board.json）=================
    // 产线的 tools/cache/board.json 原样下发（131KB / 5194 只 / 397 个细分行业），手机只读文件。
    // 为什么不在手机端拉成分：东财 clist 在手机网络下一律取不到（502 / 连接重置），
    // 做成按钮就是点了没反应的死入口。宁可把「一张每天在服务器上刷新的表」塞进包里。
    static java.util.HashMap<String, String> BK_CODE = null;                        // code -> 板块名
    static java.util.HashMap<String, java.util.ArrayList<String>> BK_MEM = null;    // 板块名 -> codes（升序）
    static java.util.HashMap<String, String> UNM = null;                            // code -> 名称（universe.json）
    static boolean BK_TRIED = false;

    /** 懒加载：本机缓存（WrSync 拉到的新表）> 包内 assets。读不到就留空表，界面自动回退 ind，不抛错 */
    static synchronized void ensureBk(Context c) {
        if (BK_TRIED) return;
        BK_TRIED = true;
        java.util.HashMap<String, String> m = new java.util.HashMap<String, String>();
        java.util.HashMap<String, java.util.ArrayList<String>> rev =
                new java.util.HashMap<String, java.util.ArrayList<String>>();
        try {
            String s = WrSync.tbl(c, Store.K_BKMAP, "board.json");
            if (s != null && s.length() > 2) {
                JSONObject o = new JSONObject(s);
                java.util.Iterator<?> it = o.keys();
                while (it.hasNext()) {
                    String k = String.valueOf(it.next()).trim();
                    String v = o.optString(k, "").trim();
                    if (k.length() != 6 || v.isEmpty()) continue;
                    m.put(k, v);
                    java.util.ArrayList<String> a = rev.get(v);
                    if (a == null) { a = new java.util.ArrayList<String>(); rev.put(v, a); }
                    a.add(k);
                }
            }
        } catch (Throwable ignore) { }
        for (java.util.ArrayList<String> a : rev.values()) java.util.Collections.sort(a);
        if (!m.isEmpty()) { BK_CODE = m; BK_MEM = rev; }
    }

    public static boolean bkReady() { return BK_CODE != null && !BK_CODE.isEmpty(); }

    /** 表里一共多少只（全市场口径的覆盖面，页面标题要写出来） */
    public static int bkTotal() { return BK_CODE == null ? 0 : BK_CODE.size(); }

    /** 该票的板块名；表里没有 → 空串，调用方回退 ind */
    public static String bkName(Context c, String code) {
        ensureBk(c);
        if (code == null || BK_CODE == null) return "";
        String v = BK_CODE.get(code);
        return v == null ? "" : v;
    }

    /** 该板块在全市场有多少只 */
    public static int bkCount(Context c, String bk) {
        ensureBk(c);
        if (bk == null || BK_MEM == null) return 0;
        java.util.ArrayList<String> a = BK_MEM.get(bk.trim());
        return a == null ? 0 : a.size();
    }

    /** 全市场清单里的名称（universe.json，4400 只）：板块页给没有本地行情的票补名字 */
    static synchronized void ensureUni(Context c) {
        if (UNM != null) return;
        java.util.HashMap<String, String> m = new java.util.HashMap<String, String>();
        try {
            String s = WrSync.assetTxt(c, "universe.json");
            if (s != null && s.length() > 2) {
                JSONArray u = new JSONObject(s).optJSONArray("u");
                if (u != null) {
                    for (int i = 0; i < u.length(); i++) {
                        JSONArray r = u.optJSONArray(i);
                        if (r == null) continue;
                        String cc = r.optString(0, "");
                        String nn = r.optString(1, "");
                        if (cc.length() == 6 && !nn.isEmpty()) m.put(cc, nn);
                    }
                }
            }
        } catch (Throwable ignore) { }
        UNM = m;
    }

    // 11.8.7：全市场名称表（assets/names.json，code → 名称，5194 只，含科创板 610 只）。
    // universe.json 是「选票扫描池」，PREFIX 只有 60/00/30，科创板天生不在里面；
    // 它被同时当名称字典用，才让 688 的票在板块页只剩代码。名称从此独立成表，各司其职。
    static java.util.HashMap<String, String> NAMES = null;

    static synchronized void ensureNames(Context c) {
        if (NAMES != null) return;
        java.util.HashMap<String, String> m = new java.util.HashMap<String, String>();
        try {
            String s = WrSync.assetTxt(c, "names.json");
            if (s != null && s.length() > 2) {
                JSONObject n = new JSONObject(s).optJSONObject("n");
                if (n != null) {
                    java.util.Iterator<String> it = n.keys();
                    while (it != null && it.hasNext()) {
                        String k = it.next();
                        String v = n.optString(k, "");
                        if (k != null && k.length() == 6 && v != null && !v.isEmpty()) m.put(k, v);
                    }
                }
            }
        } catch (Throwable ignore) { }
        NAMES = m;
    }

    /** 11.8.7：名称三级口径：universe（池内票）→ names.json（全市场）→ 空串 */
    public static String uniName(Context c, String code) {
        if (code == null) return "";
        ensureUni(c);
        String v = UNM == null ? null : UNM.get(code);
        if (v != null && !v.isEmpty()) return v;
        ensureNames(c);
        String w = NAMES == null ? null : NAMES.get(code);
        return w == null ? "" : w;
    }

    /**
     * 11.4.0：全市场同板块（板块页唯一数据源）。
     *
     * 输入板块名一律是 board.json 的细分行业名（白酒Ⅲ、化学制药），不再混东财一级：
     * 一级只有 30 来个、一个板块两百只，点开看等于没筛；细分行业 397 个、中位 7 只才有信息量。
     *
     * 按 code 去重，优先级：今日名单 > 自选池 > 扫描缓存 > 全市场其余（无本地行情）。
     * 前三种按涨跌降序（跌得最多的先看到），最后一种按代码升序。
     * 返回元素字段：code / name / price / chg / tag / net，缺的留 NaN 不补 0。
     */
    public static List<JSONObject> peers(Context ctx, String bk, String self) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        String fbk = bk == null ? "" : bk.trim();
        if (fbk.isEmpty()) return out;
        ensureBk(ctx);
        if (BK_MEM == null) return out;
        java.util.ArrayList<String> codes = BK_MEM.get(fbk);
        if (codes == null || codes.isEmpty()) return out;

        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        if (self != null && !self.isEmpty()) seen.add(self);

        java.util.HashMap<String, JSONObject> pk = new java.util.HashMap<String, JSONObject>();
        synchronized (PKP) {
            for (int i = 0; i < PKP.size(); i++) {
                JSONObject p = PKP.get(i);
                pk.put(p.optString("code", ""), p);
            }
        }
        java.util.HashSet<String> pset = new java.util.HashSet<String>();
        List<String[]> pl = poolList(ctx);
        for (int i = 0; i < pl.size(); i++) pset.add(pl.get(i)[0]);

        java.util.HashMap<String, JSONObject> rmap = new java.util.HashMap<String, JSONObject>();
        try {
            String s = Store.cache(ctx);
            if (s != null && s.length() > 2) {
                JSONArray rows = new JSONObject(s).optJSONArray("rows");
                if (rows != null) {
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject o = rows.optJSONObject(i);
                        if (o != null) rmap.put(o.optString("code", ""), o);
                    }
                }
            }
        } catch (Throwable ignore) { }

        java.util.ArrayList<JSONObject> hot = new java.util.ArrayList<JSONObject>();
        java.util.ArrayList<JSONObject> cold = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < codes.size(); i++) {
            String c = codes.get(i);
            if (c == null || c.isEmpty() || seen.contains(c)) continue;
            seen.add(c);
            JSONObject p = pk.get(c);
            JSONObject r = rmap.get(c);
            if (p != null) {
                hot.add(peerRow(c, p.optString("name", ""), p.optDouble("price", Double.NaN),
                        p.optDouble("ch", Double.NaN), "名单", p.optDouble("net", Double.NaN)));
            } else if (r != null && (pset.contains(c) || r.optDouble("price", 0) > 0)) {
                String nm = r.optString("name", "");
                if (nm.isEmpty()) nm = uniName(ctx, c);
                hot.add(peerRow(c, nm, r.optDouble("price", Double.NaN),
                        r.optDouble("chgp", Double.NaN), pset.contains(c) ? "池" : "缓存", Double.NaN));
            } else {
                String nm = uniName(ctx, c);
                cold.add(peerRow(c, nm.isEmpty() ? c : nm, Double.NaN, Double.NaN, "全市场", Double.NaN));
            }
        }
        java.util.Collections.sort(hot, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                double x = a.optDouble("chg", Double.NaN), y = b.optDouble("chg", Double.NaN);
                boolean nx = Double.isNaN(x) || Double.isInfinite(x);
                boolean ny = Double.isNaN(y) || Double.isInfinite(y);
                if (nx && ny) return 0;
                if (nx) return 1;
                if (ny) return -1;
                return Double.compare(y, x);
            }
        });
        out.addAll(hot);
        out.addAll(cold);
        return out;
    }

    /**
     * 11.3.0：同板块并集（旧版口径，11.4.0 起板块页不再使用，保留给对照与回退）。
     *
     * 只取本机三处：今日名单（PKP）→ 自选池 → 扫描缓存 rows，按 code 去重，优先级同序。
     *
     * 两套分类不混：ind 是东财一级（食品饮料），bname 是产线申万三级（白酒Ⅲ）。
     * ind 非空就按 ind 匹配池与缓存；bname 非空就按 bname 匹配名单。同一只票两个都命中只记一次。
     *
     * 返回元素字段：code / name / price / chg / tag / net，缺的都留空字符串或 NaN，绝不补 0。
     */
    public static List<JSONObject> peersLocal(Context ctx, String ind, String bname, String self) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        if (self != null && !self.isEmpty()) seen.add(self);

        java.util.HashMap<String, JSONObject> rmap = new java.util.HashMap<String, JSONObject>();
        try {
            String s = Store.cache(ctx);
            if (s != null && s.length() > 2) {
                JSONArray rows = new JSONObject(s).optJSONArray("rows");
                if (rows != null) {
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject o = rows.optJSONObject(i);
                        if (o != null) rmap.put(o.optString("code", ""), o);
                    }
                }
            }
        } catch (Throwable ignore) { }

        // ① 今日名单：只有 bname（申万三级），价格与涨跌取名单自身的 price/ch
        synchronized (PKP) {
            for (int i = 0; i < PKP.size(); i++) {
                JSONObject p = PKP.get(i);
                String c = p.optString("code", "");
                if (c.isEmpty() || seen.contains(c)) continue;
                if (!sameBk(bname, p.optString("bname", ""))) continue;
                out.add(peerRow(c, p.optString("name", ""), p.optDouble("price", Double.NaN),
                        p.optDouble("ch", Double.NaN), "名单", p.optDouble("net", Double.NaN)));
                seen.add(c);
            }
        }

        // ② 自选池：板块归属只能读缓存行的 ind，没扫到的票不硬猜
        List<String[]> pl = poolList(ctx);
        for (int i = 0; i < pl.size(); i++) {
            String c = pl.get(i)[0];
            if (seen.contains(c)) continue;
            JSONObject r = rmap.get(c);
            if (r == null) continue;
            if (!sameBk(ind, r.optString("ind", ""))) continue;
            out.add(peerRow(c, r.optString("name", ""), r.optDouble("price", Double.NaN),
                    r.optDouble("chgp", Double.NaN), "池", Double.NaN));
            seen.add(c);
        }

        // ③ 缓存里其余同板块的票（扫过但没进池、也没进名单）
        try {
            if (!ind.isEmpty() && !rmap.isEmpty()) {
                List<String> keys = new ArrayList<String>(rmap.keySet());
                java.util.Collections.sort(keys);
                for (int i = 0; i < keys.size(); i++) {
                    String c = keys.get(i);
                    if (seen.contains(c)) continue;
                    JSONObject r = rmap.get(c);
                    if (r == null || !sameBk(ind, r.optString("ind", ""))) continue;
                    if (r.optDouble("price", 0) <= 0) continue;
                    out.add(peerRow(c, r.optString("name", ""), r.optDouble("price", Double.NaN),
                            r.optDouble("chgp", Double.NaN), "缓存", Double.NaN));
                    seen.add(c);
                }
            }
        } catch (Throwable ignore) { }
        return out;
    }

    /** 板块名比对：空值不相等——空字符串不等于"别的空板块" */
    static boolean sameBk(String a, String b) {
        if (a == null || b == null) return false;
        a = a.trim();
        b = b.trim();
        return !a.isEmpty() && a.equals(b);
    }

    /** 板块页的一行。价格/涨跌/净期望缺失就不写这个键（org.json 不允许 NaN），页面读不到就写「—」 */
    static JSONObject peerRow(String code, String name, double px, double chg, String tag, double net) {
        JSONObject o = new JSONObject();
        try {
            o.put("code", code);
            o.put("name", name);
            o.put("tag", tag);
            if (!Double.isNaN(px) && !Double.isInfinite(px)) o.put("price", px);
            if (!Double.isNaN(chg) && !Double.isInfinite(chg)) o.put("chg", chg);
            if (!Double.isNaN(net) && !Double.isInfinite(net)) o.put("net", net);
        } catch (Throwable ignore) { }
        return o;
    }

    public static List<String[]> poolList(Context ctx) {
        List<String[]> out = new ArrayList<>();
        for (String line : Store.pool(ctx).split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] p = line.split(":");
            String code = p[0].trim();
            if (code.length() != 6) continue;
            String st = p.length > 1 ? p[1].trim() : "observe";
            String pin = p.length > 2 ? p[2].trim() : "0";
            String gp = p.length > 3 ? p[3].trim() : "";
            out.add(new String[]{code, st, pin, gp});
        }
        return out;
    }

    /** 主入口（默认深刷）：抓取并计算，返回完整 JSON */
    public static String refresh(Context ctx) throws Exception { return refresh(ctx, true); }

    /**
     * deep=true 深刷：重算日线/30分/分时/板块/资金/公告（20 秒级）
     * deep=false 快刷：只拉行情，结构位沿用上次深刷结果，用新价重算评分与情绪（1-2 秒）
     */
    public static String refresh(Context ctx, boolean deep) throws Exception { return refresh(ctx, deep, null); }

    /** only!=null：只重算这一只，其余票沿用上次结果（单票刷新，其它不动） */
    public static String refresh(Context ctx, boolean deep, String only) throws Exception {
        java.util.Map<String, JSONObject> oldMap = new java.util.HashMap<String, JSONObject>();
        try {
            JSONObject oj = new JSONObject(Store.cache(ctx));
            JSONArray or = oj.optJSONArray("rows");
            if (or != null) for (int i = 0; i < or.length(); i++) {
                JSONObject oo = or.getJSONObject(i);
                if (!oo.has("err")) oldMap.put(oo.optString("code"), oo);
            }
        } catch (Exception ignore) { }
        if (deep) {
            if (only == null) {
                // T-100：深刷不再"一律清空"。日线/分时这类每分钟都在变的东西必须重取，
                // 但 30分/60分/周线/龙虎榜是按 bar 或按天变的：
                //   30分 bar 半小时才收一根、60分一小时一根、周线一周一根、龙虎榜 12 小时一次。
                // 原来每轮全清，等于每分钟把它们各重拉一遍——14 只票 × 4 个接口 × 每分钟，
                // 这就是"取数 5.6 秒、票 4.4 秒"的主要来源。
                // 保留它们，让各自的 TTL（_30 180s / _60 300s / _wk 600s / _lh 12h）说话。
                java.util.Iterator<String> it0 = KCACHE.keySet().iterator();
                while (it0.hasNext()) {
                    String k = it0.next();
                    if (k.endsWith("_30") || k.endsWith("_60") || k.endsWith("_m30")
                            || k.endsWith("_m60") || k.endsWith("_wk") || k.endsWith("_lh")) continue;
                    it0.remove();
                }
            } else {
                java.util.Iterator<String> it = KCACHE.keySet().iterator();
                while (it.hasNext()) {
                    String k = it.next();
                    if (k.startsWith(only)) it.remove();   // 单票：只清这只的缓存
                }
            }
        }

        long _p0 = System.currentTimeMillis();
        List<String[]> pool = poolList(ctx);
        // only 指向的票若不在池里（观察区/自动选股里点进来的），只为本次算一遍，
        // 不写进股票池——以前为了能算会把它 upsert 进池，等于点一下「详细」就悄悄加了自选
        boolean tmpOnly = false;
        if (only != null) {
            boolean hasOnly = false;
            for (String[] pc0 : pool) if (only.equals(pc0[0])) { hasOnly = true; break; }
            if (!hasOnly) { pool.add(new String[]{only, "observe", "0", ""}); tmpOnly = true; }
        }
        // 10.7.11：改走分片
        java.util.ArrayList<String> ids = new java.util.ArrayList<String>();
        for (int i = 0; i < pool.size(); i++) ids.add(mkt(pool.get(i)[0]) + pool.get(i)[0]);
        // 指数（科创50 只喂市场模块，不上首页横排，所以不放进 IDX）
        ids.add("sh000688");
        for (String[] t : IDX) if (txIdx(t[0])) ids.add(t[0]);
        long _p1 = System.currentTimeMillis();
        String qt = qtGet(ids);
        long _p2 = System.currentTimeMillis();

        java.util.Map<String, String[]> quotes = new java.util.HashMap<>();
        for (String line : qt.split(";")) {
            line = line.trim();
            if (!line.startsWith("v_")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String key = line.substring(2, eq);
            String body = line.substring(eq + 1).replace("\"", "");
            String[] f = body.split("~");
            if (f.length > 40) quotes.put(key, f);
        }

        loadMarket(ctx);
        long _p3 = System.currentTimeMillis();
        // 实时指数涨跌 → 市场模块（缓存命中时也保持最新）
        try {
            String[] si = quotes.get("sh000001"), ci = quotes.get("sz399006"), ki = quotes.get("sh000688");
            String[] zi = quotes.get("sz399001");
            if (si != null && si.length > 32) { mk.sh = Fmt.s2d(si[3]); mk.shc = Fmt.s2d(si[32]); }
            if (ci != null && ci.length > 32) { mk.cyb = Fmt.s2d(ci[3]); mk.cybc = Fmt.s2d(ci[32]); }
            if (zi != null && zi.length > 32) { mk.sz = Fmt.s2d(zi[3]); mk.szc = Fmt.s2d(zi[32]); }
            if (ki != null && ki.length > 32) { mk.kc = Fmt.s2d(ki[3]); mk.kcc = Fmt.s2d(ki[32]); }
            mk.market = marketScore(mk); mk.det = mkDet(mk);
        } catch (Exception ignore) { }
        // 9.2.4：loadMarket 落盘的 mk_json 早于这里的指数回填，写进去的 sh/cyb 是「上一次」的值，
        // 冷启动首次更是 0——首页 marketFromCache 只读 mk_json，于是上证/创业板长期 "--"，
        // 且因为 loadMarket 每次又从这个 0 继承，一旦写坏就自我固化。回填后必须再落一次。
        try { Store.setMarketCache(ctx, mkToJson(mk).toString()); } catch (Throwable ignore) { }

        // 逐票并行：一轮 10 秒里有 9 秒在等网络，串行就是把这 9 秒乘以票数。
        // 结果写回固定下标，最后按 pool 原顺序组装——并发只改"什么时候算完"，不改"排在哪"。
        // 指数和票互不依赖，一起跑。两段各自内部并行（8 + 8），
        // 但打的是不同域名（指数走东财/腾讯，日线走同花顺），不构成同一出口的叠加压力。
        final JSONArray[] idxHolder = new JSONArray[1];
        final java.util.Map<String, String[]> _qIdx = quotes;
        final JSONArray[] _oldIdxBox = new JSONArray[1];
        try { _oldIdxBox[0] = new JSONObject(Store.cache(ctx)).optJSONArray("idx"); } catch (Throwable ignore) { }
        Thread tIdx = new Thread(new Runnable() {
            public void run() {
                try { idxHolder[0] = idxAll(_qIdx, _oldIdxBox[0]); } catch (Throwable ignore) { }
            }
        }, "idx");
        tIdx.start();

        final boolean fDeep = deep;
        final boolean fTmp = tmpOnly;
        JSONObject[] arr = new JSONObject[pool.size()];
        final java.util.concurrent.ExecutorService pool8 =
                java.util.concurrent.Executors.newFixedThreadPool(PAR);
        java.util.List<java.util.concurrent.Future<?>> futs = new java.util.ArrayList<>();
        for (int i = 0; i < pool.size(); i++) {
            final String[] pc = pool.get(i);
            final int idx = i;
            if (only != null && !only.equals(pc[0])) {
                JSONObject po = oldMap.get(pc[0]);
                if (po != null) { arr[idx] = po; continue; }   // 单票刷新：其它票原样带回
            }
            futs.add(pool8.submit(new Runnable() {
                public void run() { arr[idx] = oneTicket(ctx, pc, oldMap, quotes, fDeep, fTmp); }
            }));
        }
        for (java.util.concurrent.Future<?> f : futs) {
            try { f.get(); } catch (Throwable t) { /* oneTicket 自己吞异常并写 err，这里只防御线程池自身故障 */ }
        }
        pool8.shutdown();

        long _p4 = System.currentTimeMillis();
        JSONArray rows = new JSONArray();
        JSONArray failed = new JSONArray();
        for (int i = 0; i < arr.length; i++) {
            JSONObject o = arr[i];
            if (o == null) {   // 线程池提交失败/被中断，不能让它静默消失——空位比错值更难查
                JSONObject e1 = new JSONObject();
                e1.put("code", pool.get(i)[0]);
                e1.put("err", "worker");
                rows.put(e1);
                failed.put(pool.get(i)[0]);
                continue;
            }
            if (o.has("err") && o.optString("err").length() > 0) failed.put(o.optString("code"));
            rows.put(o);
        }
        // 并发把"哪只票失败"摊平成一行，不写出来的话，8 个线程同时失败看起来跟全成功一样
        if (failed.length() > 0) System.out.println("取数失败 " + failed.length() + "/" + pool.size() + " : " + failed);

        // 8.40.13：这里原来对取不到的指数直接 continue——数组就少一格，首页按序号取第 5 格越界，
        // 中证2000 永远回到 "--"，连缓存里上一轮的数也被顶掉。改成：缺的依次退 K 线、退缓存旧值，
        // 都不行才占位 -1，长度恒等于 IDX.length，任何一支取不到都不会让后面的格子错位。
        try { tIdx.join(20000); } catch (InterruptedException ignore) { }
        // 超时或线程异常就退化成空表，下面的 size 判断仍按 IDX.length 摆格子
        JSONArray idx = idxHolder[0] != null ? idxHolder[0] : new JSONArray();

        long _p5 = System.currentTimeMillis();
        if (System.getenv("CHANLUN_TICK") != null) System.out.println("  [phase] 报价 "+( _p2-_p1)+"ms 市场 "+(_p3-_p2)+"ms 票 "+(_p4-_p3)+"ms 指数 "+(_p5-_p4)+"ms");
        JSONObject names = new JSONObject();
        try { names = new JSONObject(Store.names(ctx)); } catch (Exception ignore) { }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.getJSONObject(i);
            if (!o.has("err") && o.optBoolean("hasname",
                    !o.optString("name").equals(o.optString("code"))))
                names.put(o.optString("code"), o.optString("name"));
        }
        Store.setNames(ctx, names.toString());

        JSONObject out = new JSONObject();
        out.put("updated", Fmt.now());
        try { mk.market = marketScore(mk); mk.det = mkDet(mk); out.put("market", mkToJson(mk)); } catch (Exception ignore) { }
        out.put("quote_time", quotes.containsKey("sh000001") ? quotes.get("sh000001")[30] : "");
        // 市场「温度」口径锁死在前三大指数（上证/深成/创业板）：8.39.9 加了沪深300、中证2000 到横排，
        // 它们只做展示，不进温度均值——温度是既有的判定输入，混进小盘指数等于悄悄改口径
        double ti = 0;
        int tn = 0;
        for (int i = 0; i < idx.length() && tn < 3; i++) { ti += idx.getJSONObject(i).optDouble("chgp", 0); tn++; }

        String temp = "中性";
        if (tn > 0) {
            double avg = ti / tn;
            if (avg > 0.8) temp = "偏热";
            else if (avg > 0.2) temp = "偏暖";
            else if (avg < -0.8) temp = "偏冷";
            else if (avg < -0.2) temp = "偏弱";
        }
        // 每日全池快照（复盘用）
        try {
            int n = 0, sum = 0, broke = 0, ris = 0, fall = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.getJSONObject(i);
                if (o.has("err")) continue;
                n++; sum += o.optInt("score");
                if (o.optDouble("zd") > 0 && o.optDouble("price") < o.optDouble("zd")) broke++;
                if (o.optDouble("chgp") >= 0) ris++; else fall++;
            }
            if (n > 0 && only == null) Store.snap(ctx, Fmt.now().substring(0, 10), sum / n, broke, ris, fall);
        } catch (Exception ignore) { }

        out.put("temp", temp);
        // 胜率样本台账：收盘后记账，随后把到期样本回填成 T+1..T+4 涨跌
        try {
            String qtime = quotes.containsKey("sh000001") ? quotes.get("sh000001")[30] : "";
            String qd = qtime.length() >= 8
                    ? qtime.substring(0, 4) + "-" + qtime.substring(4, 6) + "-" + qtime.substring(6, 8) : "";
            String hm = Fmt.now().substring(11, 16);
            if (only == null && qd.length() == 10 && (hm.compareTo("15:00") >= 0 || qtime.contains("1500"))) {
                Samples.record(ctx, rows, qd);
            }
            Samples.backfill(ctx);
        } catch (Exception ignore) { }
        try {
            java.util.HashSet<String> nb = Store.newBuys(ctx, rows);
            JSONArray nba = new JSONArray();
            for (String sc : nb) nba.put(sc);
            out.put("newbuy", nba);
        } catch (Exception ignore) { }
        if (System.getenv("CHANLUN_TICK") != null) System.out.println("  [phase] 合计 "+(System.currentTimeMillis()-_p0)+"ms（指数后到出图 "+(System.currentTimeMillis()-_p5)+"ms）");
        LAST_MS = System.currentTimeMillis() - _p0;
        out.put("rows", rows);
        out.put("idx", idx);
        return out.toString();
    }

    /** 8 支指数一起取（内部并行），按 IDX 原顺序返回，缺的逐级退旧值。 */
    private static JSONArray idxAll(java.util.Map<String, String[]> quotes, JSONArray oldIdx) {
        JSONArray idx = new JSONArray();
        final JSONArray _oldIdx = oldIdx;
        final java.util.Map<String, String[]> _quotes = quotes;
        JSONObject[] idxArr = new JSONObject[IDX.length];
        // 池子开到 IDX.length：只有 12 支，去掉 PAR 上限后一次发完。
        // 之前卡 8 会让 12 个请求排两批，白等一轮。
        final java.util.concurrent.ExecutorService poolIdx =
                java.util.concurrent.Executors.newFixedThreadPool(IDX.length);
        java.util.List<java.util.concurrent.Future<?>> idxFuts = new java.util.ArrayList<>();
        for (int i = 0; i < IDX.length; i++) {
            final String[] t = IDX[i];
            final int ii = i;
            idxFuts.add(poolIdx.submit(new Runnable() {
                public void run() { idxArr[ii] = oneIdx(t, _quotes, _oldIdx); }
            }));
        }
        for (java.util.concurrent.Future<?> f : idxFuts) {
            try { f.get(); } catch (Throwable ignore) { }
        }
        poolIdx.shutdown();
        for (int i = 0; i < idxArr.length; i++) {
            JSONObject o = idxArr[i];
            if (o == null) { try { o = idxObj(IDX[i][0], IDX[i][1], null); } catch (Exception ignore) { } }
            try { idx.put(o); } catch (Throwable ignore) { }
        }
        return idx;
    }

    /** 市场快照的有效期：开市时 5 分钟（要跟上盘面），其余 6 小时（数据本来就不变） */
    private static long marketTtl() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        int hm = c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
        boolean weekday = dow != java.util.Calendar.SATURDAY && dow != java.util.Calendar.SUNDAY;
        boolean open = weekday && hm >= 910 && hm <= 1510;
        return open ? 300000L : 6L * 3600L * 1000L;
    }

    /**
     * 单支指数：能取到实时就用实时，否则退日线快照，再不行退上一轮的旧值。
     * 从原 for 循环体原样搬出，把 idx.put 换成 return——四级兜底逻辑一个字没动。
     */
    private static JSONObject oneIdx(String[] t, java.util.Map<String, String[]> quotes, JSONArray oldIdx) {
        String[] f = quotes.get(t[0]);
        // 腾讯没有的自编指数（中证2000 等）在这里补实时：
        // 放在每支指数自己身上，才能 12 个请求（4 补 + 8 取）一次性并发，
        // 而不是先串一段补指再串一段取数。
        if (f == null && !txIdx(t[0])) {
            try { f = emQuote(t[0]); } catch (Throwable ignore) { }
        }
        JSONObject o = null;
        // 8.40.2：与 idxQuotes() 同一出口，保证全量刷新和 30 秒轻刷写进去的格子字段一致
        if (f != null) { try { o = idxObj(t[0], t[1], f); } catch (Exception ignore) { } }
        if (o == null || o.optDouble("price") <= 0) {
            JSONObject k = emKlineSnap(t[0]);
            if (k != null) { try { k.put("name", t[1]); } catch (Throwable ignore) { } o = k; }
        }
        boolean _nk = o != null && "kline".equals(o.optString("src"));
        if ((o == null || o.optDouble("price") <= 0 || _nk) && oldIdx != null) {
            JSONObject ov = findIdx(oldIdx, t[0], IDX);
            // 11.4.4：新的是日线、旧的才是实时时，用旧的——不然盘中一次抖动就把点位改成昨收
            if (ov != null && ov.optDouble("price") > 0 && (!_nk || "kline".equals(ov.optString("src")))) {
                // 8.40.14：这一格是沿用的旧值，标出来；写缓存时 setCacheKeepIdx 会优先用磁盘上更新的真值
                try { ov.put("stale", 1); } catch (Throwable ignore) { }
                stampLast(ov);
                o = ov;
            }
        }
        if (o == null) { try { o = idxObj(t[0], t[1], null); } catch (Exception ignore) { } }
        // 11.8.13：占位（price=-1）也要带上最后一次真值，页面才不会在断网时退回 "--"
        try { carryLast(o, oldIdx == null ? null : findIdx(oldIdx, t[0], IDX)); } catch (Throwable ignore) { }
        return o;
    }

    /**
     * 单票一轮：取数 + 结构 + 判定。从原来的 for 循环体原样搬出来，只把 rows.put 换成 return。
     * 任何异常都收敛成 r.err，绝不让它冒到线程池——一个票失败不该带走整轮。
     */
    private static JSONObject oneTicket(Context ctx, String[] pc, java.util.Map<String, JSONObject> oldMap,
                                        java.util.Map<String, String[]> quotes, boolean deep, boolean tmpOnly) {
        long _t0 = System.currentTimeMillis();
        JSONObject prev0 = oldMap.get(pc[0]);
        Row r = new Row();
        r.code = pc[0];
        r.status = pc[1];
        if (prev0 != null) {
            r.zd0 = prev0.optDouble("zd", 0);
            r.zg0 = prev0.optDouble("zg", 0);
            r.zd30_0 = prev0.optDouble("zd30", 0);
        }
        try {
            fill(r, quotes.get(mkt(r.code) + r.code));
            JSONObject prev = oldMap.get(r.code);
            if (!deep && prev != null && prev.optDouble("zd") > 0) {
                mergeStruct(r, prev);      // 结构位沿用上次深刷
                // 9.3.10：环境/资金三项沿用的是上一份缓存，上一份若为空就会一直空——必须补取一次
                if (r.ind.isEmpty() || r.reg.isEmpty() || r.con.isEmpty() || !r.hasFlow) {
                    try { emInfo(r); } catch (Exception ignore) { }
                }
                score(r);
                emo(r);
            } else {
                kline(r);
                kl30(r);
                kl60(r);
                intraday(r);
                lhb(r);
                emInfo(r);
                score(r);
                target(r);
                t1grade(r);
                grade(r);
                emo(r);
            }
            if (r.err == null && r.score > 0 && r.price > 0)
                Store.hist(ctx, r.code, Fmt.now().substring(0, 10), r.score, r.price, r.zd);
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName() + ":" + e.getMessage();
        }
        // toJson 可能抛（它做格式化），但线程池里不能抛：抛出去这只票就变成空位
        JSONObject ro;
        try {
            ro = toJson(r);
        } catch (Exception e) {
            ro = new JSONObject();
            ro.put("code", r.code);
            ro.put("err", "toJson:" + e.getMessage());
        }
        if (tmpOnly) ro.put("tmp", 1);
        if (System.getenv("CHANLUN_TICK") != null)
            System.out.println("  [tick] " + r.code + " " + Thread.currentThread().getName()
                    + " " + (System.currentTimeMillis() - _t0) + "ms err=" + r.err);
        return ro;
    }

    /** 最新一条公告（详情页按需调用） */
    /** 8.8.0 C 档：轻量到价。只取池内现价改写缓存，不重算结构（30 秒级轮询专用，1 个请求） */
    public static boolean tickPrices(Context ctx) {
        DataPrev.attach(ctx);   // 11.5.9：昨量已搬进 DataPrev，这里只把 Context 交给它
        // 11.5.8（D-03）：页面轮询已接管时让位。页面 pxTick/dxTick 每 10 秒走 PickTrack.quoteBatch，
        // 服务这边开市时每 30 秒也会取同一批票，两边叠加就是 30 秒内 4 次重复请求
        // （东财本来就常 502，先后乱序还会让数值回跳）。25 秒 ≈ 2 个页面周期：
        // 页面在后台停掉轮询后，最多 25 秒服务就自动接回来，不会出现「不动了」。
        if (PickTrack.quoteRecent(25000)) return false;
        try {
            String cache = Store.cache(ctx);
            if (cache == null || cache.length() < 20) return false;
            JSONObject j = new JSONObject(cache);
            JSONArray rows = j.optJSONArray("rows");
            if (rows == null || rows.length() == 0) return false;
            java.util.ArrayList<String> tids = new java.util.ArrayList<String>();
            for (int i = 0; i < rows.length(); i++) {
                String c = rows.getJSONObject(i).optString("code");
                if (c.length() != 6) return false;
                tids.add(mkt(c) + c);
            }
            String qt = qtGet(tids);   // 10.7.11：分片，池子大时不再整批拿不到
            java.util.HashMap<String, Double> px = new java.util.HashMap<>();
            for (String line : qt.split(";")) {
                line = line.trim();
                if (!line.startsWith("v_")) continue;
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(2, eq);
                if (key.length() < 8) continue;
                String body = line.substring(eq + 1).replace("\"", "");
                String[] f = body.split("~");
                if (f.length > 32) px.put(key.substring(2), Fmt.s2d(f[3]));
            }
            if (px.isEmpty()) return false;
            final java.util.HashMap<String, Double> pxF = px;
            // 8.40.14：只改 price 字段，且写前在锁内重读最新缓存——
            // 原来这里是「整份读出来改完再整份写回」，中间若有深刷写入就被盖掉
            return Store.editCache(ctx, new Store.CacheEdit() {
                @Override public void edit(JSONObject j) throws Exception {
                    JSONArray rs = j.optJSONArray("rows");
                    if (rs == null) return;
                    for (int i = 0; i < rs.length(); i++) {
                        JSONObject o = rs.getJSONObject(i);
                        Double v = pxF.get(o.optString("code"));
                        if (v != null && v > 0) o.put("price", v);
                    }
                }
            });
        } catch (Throwable e) { return false; }
    }

    /** 东财实时快照的候选节点：push2 偶尔对同一台机器回 502/空体，换节点重试比报错好 */
    static final String[] EM_QHOST = {"push2.eastmoney.com", "82.push2.eastmoney.com", "90.push2.eastmoney.com"};
    static final String[] EM_KHOST = {"push2his.eastmoney.com", "1.push2his.eastmoney.com", "82.push2his.eastmoney.com"};
    /** 8.40.7：上一次成功的东财 K 线域名——东财按域名做频控，主域被断连时记住能用的那个，下次先用它 */
    static volatile String emKHost = null;

    /**
     * 8.40.13：stock/get 的 ut 有两套——项目里 slist/get、clist 一直用 bd1d9 这套且能用，
     * 而这里原来只写 fa5fd 老 token。ut 失效时东财不报错，直接回 {"data":null}，
     * 于是「取不到」被静默当成「没这个指数」，中证2000 从上线起就没显示过。
     * 现在两个都试，谁先给 data 用谁。
     */
    static final String[] EM_UT = {"bd1d9ddb04089700cf9c27f6f7426281", "fa5fd1943c7b386f172d6893dbfba10b"};
    /** 8.40.13：上一次成功的实时快照域名，下次先打它，别每次都从主域白等一轮 */
    static volatile String emQHost = null;

    /** 11.8.13：东财批量取全球指数（一次拿回全部 em 源），失败返回空表，调用方照旧逐只退 */
    /**
     * 11.9.2：主力净流入（东财 ulist.np 的 f62 净额 / f184 净占比），与指数报价同一批主机。
     *
     * 为什么只用这个口径：腾讯 ff_/zjlx_ 全部 pv_none_match，appstock/fund 路径报「方法不存在」，
     * 新浪 hq 403；东财 push2 的 fflow 单票接口在构建机不可达。f62 是**当日累计**主力净额（元），
     * 盘中一直在变，收盘后即全日——界面必须写清「当日累计」，不能当「5 日主力」用。
     * 取不到就返回空表，调用方显示「取不到」，绝不补 0。
     */
    static java.util.Map<String, double[]> emFlowBatch(java.util.List<String> codes) {
        java.util.Map<String, double[]> out = new java.util.HashMap<String, double[]>();
        if (codes == null || codes.isEmpty()) return out;
        for (int off = 0; off < codes.size(); off += 80) {
            int end = Math.min(off + 80, codes.size());
            StringBuilder secs = new StringBuilder();
            for (int i = off; i < end; i++) {
                if (secs.length() > 0) secs.append(",");
                secs.append(idxSecid(codes.get(i)));
            }
            for (String h : EM_QHOST) {
                boolean got = false;
                for (String ut : EM_UT) {
                    try {
                        String u = "https://" + h + "/api/qt/ulist.np/get?ut=" + ut + "&fltt=2&invt=2"
                                + "&fields=f12,f62,f184&secids=" + secs
                                + "&_=" + System.currentTimeMillis();
                        String t = http(u, "https://quote.eastmoney.com/", "UTF-8", 4000, 6000);
                        JSONObject j = new JSONObject(t).optJSONObject("data");
                        JSONArray arr = j == null ? null : j.optJSONArray("diff");
                        if (arr == null || arr.length() == 0) continue;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String c = o.optString("f12", "");
                            if (c.length() != 6 || !o.has("f62")) continue;
                            double main = Fmt.num(o.optString("f62", "0"));
                            double ratio = Fmt.num(o.optString("f184", "0"));
                            out.put(c, new double[]{main, ratio});
                            got = true;
                        }
                        if (got) break;
                    } catch (Throwable ignore) { }
                }
                if (got) break;
            }
        }
        return out;
    }

    /**
     * 11.9.10：主力净额（新浪 MoneyFlow 单票接口）→ {净额(元), 超大单流入(元), 超大单流出(元)}
     *
     * 为什么换源：东财 push2 这一族域名在云主机/构建机 100% 不可达（连根路径都 000，
     * 换 1./48./push2delay 子域同样不通），11.9.2 起 f62 就没在真机上取到过。
     * 新浪这个接口实测 20 只并发 0.61 秒、单只一次请求、直接给元为单位的当日净额。
     *
     * 口径纪律：新浪 netamount 与东财 f62 算法不同，**同一张榜单只能一个源**。
     * 所以整批成功才采用，整批一只都没拿到才回退 emFlowBatch——绝不半新半东拼一张榜。
     */
    static java.util.Map<String, double[]> sinaFlowBatch(java.util.List<String> codes) {
        final java.util.Map<String, double[]> got =
                new java.util.concurrent.ConcurrentHashMap<String, double[]>();
        if (codes == null || codes.isEmpty()) return got;
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(6);
        java.util.ArrayList<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (final String c : codes) {
            fs.add(ex.submit(new Runnable() {
                @Override public void run() {
                    try {
                        String u = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php"
                                + "/MoneyFlow.ssi_ssfx_flzjtj?daima=" + sinaSym(c);
                        String t = http(u, "https://vip.stock.finance.sina.com.cn/moneyflow/", "UTF-8", 4000, 6000);
                        JSONObject o = new JSONObject(t);
                        if (!o.has("netamount")) return;
                        double na = o.optDouble("netamount", Double.NaN);
                        if (Double.isNaN(na) || Double.isInfinite(na)) return;
                        got.put(c, new double[]{na,
                                o.optDouble("r0_in", Double.NaN), o.optDouble("r0_out", Double.NaN)});
                    } catch (Throwable ignore) { }
                }
            }));
        }
        ex.shutdown();
        try { ex.awaitTermination(12, java.util.concurrent.TimeUnit.SECONDS); } catch (Throwable ignore) { }
        return got;
    }

    /** 新浪代码前缀：沪 5/6/9，北 4/8，其余深。已带前缀的原样返回 */
    static String sinaSym(String code) {
        if (code == null || code.length() < 6) return code;
        if (code.startsWith("sh") || code.startsWith("sz") || code.startsWith("bj")) return code;
        if (isBJ(code)) return "bj" + code;            // T-37：920/8/4 走北交所
        char c0 = code.charAt(0);
        if (c0 == '6' || c0 == '9' || c0 == '5') return "sh" + code;
        return "sz" + code;
    }

    static java.util.Map<String, String[]> emQuoteBatch(java.util.List<String> codes) {
        java.util.Map<String, String[]> out = new java.util.HashMap<String, String[]>();
        if (codes == null || codes.isEmpty()) return out;
        StringBuilder secs = new StringBuilder();
        for (String c : codes) {
            if (secs.length() > 0) secs.append(",");
            secs.append(idxSecid(c));
        }
        for (String h : EM_QHOST) {
            for (String ut : EM_UT) {
                try {
                    String u = "https://" + h + "/api/qt/ulist.np/get?ut=" + ut + "&fltt=2&invt=2"
                            + "&fields=f2,f3,f4,f12,f13,f14,f124&secids=" + secs
                            + "&_=" + System.currentTimeMillis();
                    String t = http(u, "https://quote.eastmoney.com/", "UTF-8", 4000, 6000);
                    JSONObject j = new JSONObject(t).optJSONObject("data");
                    JSONArray arr = j == null ? null : j.optJSONArray("diff");
                    if (arr == null || arr.length() == 0) continue;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String code = "em" + o.optString("f12", "");
                        double px = Fmt.num(o.optString("f2", "0"));
                        if (px <= 0) continue;
                        String[] f = new String[40];
                        java.util.Arrays.fill(f, "");
                        f[1] = o.optString("f14", "");
                        f[3] = String.valueOf(px);
                        double cz = Fmt.num(o.optString("f4", "0"));   // 涨跌额
                        f[4] = String.valueOf(px - cz);                 // 昨收自算
                        f[32] = String.valueOf(Fmt.num(o.optString("f3", "0")));   // 涨跌幅
                        try {
                            long ts = Long.parseLong(o.optString("f124", "0").trim());
                            if (ts > 1000000000L) {
                                java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat(
                                        "yyyyMMddHHmmss", java.util.Locale.CHINA);
                                sf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
                                f[30] = sf.format(new java.util.Date(ts * 1000L));
                            }
                        } catch (Exception ignore) { }
                        out.put(code, f);
                    }
                    if (!out.isEmpty()) { emQHost = h; return out; }
                } catch (Throwable ignore) { }
            }
        }
        return out;
    }

    /**
     * 8.39.9：东财单只（这里只用于中证2000 这类腾讯/新浪都没有的指数）。
     * 返回值故意拼成腾讯那套 f[] 的下标（f[1]名称 / f[3]现价 / f[30]时间 / f[32]涨跌幅），
     * 这样 refresh() 里指数是一张表、一套解析，不需要为「哪个源」分叉。
     */
    static String[] emQuote(String code) {
        String sec = emSecid(code);
        java.util.List<String> hs = new java.util.ArrayList<String>();
        if (emQHost != null) hs.add(emQHost);
        for (String h : EM_QHOST) if (!hs.contains(h)) hs.add(h);
        for (String ut : EM_UT) {
            for (String h : hs) {
                String[] f = emQuoteAt(h, ut, sec);
                if (f != null) { emQHost = h; return f; }
            }
        }
        // 8.46.7：东财全域名失败（部分网络只剩 IPv6 出口、或域名被频控）时退中证官网。
        // 中证2000 是东财独占的，东财一断这条就永远 "--"，所以必须有一路不依赖东财的源。
        return csQuote(code);
    }

    /**
     * 8.46.7：中证指数官网兜底（只用于东财也拿不到的中证自编指数）。
     * 该接口返回的是日线记录（字段名与东财完全不同），这里折算成跟腾讯 f[] 同样的下标，
     * 保证 refresh() 里指数永远只有一套解析，不按数据源分叉。
     */
    static String[] csQuote(String code) {
        try {
            java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA);
            sf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
            long now = System.currentTimeMillis();
            String end = sf.format(new java.util.Date(now));
            String start = sf.format(new java.util.Date(now - 10L * 24 * 3600 * 1000));
            String u = "https://www.csindex.com.cn/csindex-home/perf/index-perf?indexCode=" + csCode(code)
                    + "&startDate=" + start + "&endDate=" + end;
            String t = http(u, "https://www.csindex.com.cn/", "UTF-8", 4000, 6000);
            JSONObject j = new JSONObject(t);
            JSONArray arr = j.optJSONArray("data");
            if (arr == null || arr.length() == 0) return null;
            JSONObject d = arr.optJSONObject(arr.length() - 1);   // 取区间内最后一个交易日
            if (d == null) return null;
            double px = Fmt.num(d.optString("close", "0"));
            if (px <= 0) return null;
            String[] f = new String[40];
            java.util.Arrays.fill(f, "");
            f[1] = d.optString("indexNameCn", "");
            f[3] = String.valueOf(px);
            f[30] = d.optString("tradeDate", "").replace("-", "") + "150000";
            f[32] = d.optString("changePct", "0");
            f[4] = String.valueOf(px - Fmt.num(d.optString("change", "0")));   // 昨收 = 收盘 - 涨跌额
            f[5] = d.optString("open", "");
            f[33] = d.optString("high", "");
            f[34] = d.optString("low", "");
            return f;
        } catch (Throwable ignore) { return null; }
    }

    /** 单次试探：任一环节不对就返回 null（ut 失效、data 为 null、点位<=0 都算没取到） */
    static String[] emQuoteAt(String h, String ut, String sec) {
        try {
            // 8.40.2：补 f44 最高 / f45 最低 / f46 今开 / f60 昨收——指数页顶部要显示「今天」，
            // 而日线盘中不含当日这一根，只能靠实时快照
            String u = "https://" + h + "/api/qt/stock/get?ut=" + ut + "&secid=" + sec
                    + "&fields=f43,f57,f58,f86,f169,f170,f44,f45,f46,f60,f59&invt=2&fltt=2";
            // 8.40.13：多源轮询，单跳不许吃满默认 8+10 秒
            String t = http(u, "https://quote.eastmoney.com/", "UTF-8", 4000, 6000);
            JSONObject j = new JSONObject(t);
            JSONObject d = j.optJSONObject("data");
            if (d == null) return null;
            double px = Fmt.num(d.optString("f43", "0"));
            if (px <= 0) return null;
            String[] f = new String[40];
            java.util.Arrays.fill(f, "");
            f[1] = d.optString("f58", "");
            f[3] = String.valueOf(px);
            f[30] = d.optString("f86", "");
            // 东财 f86 是 Unix 秒，转成和腾讯一致的 yyyyMMddHHmmss，页面截「时点」时才不分叉
            try {
                long ts = Long.parseLong(f[30].trim());
                if (ts > 1000000000L) {
                    java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat(
                            "yyyyMMddHHmmss", java.util.Locale.CHINA);
                    sf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
                    f[30] = sf.format(new java.util.Date(ts * 1000L));
                }
            } catch (Exception ignore) { }
            f[32] = String.valueOf(Fmt.num(d.optString("f170", "0")));
            f[4] = d.optString("f60", "");    // 昨收
            f[5] = d.optString("f46", "");    // 今开
            f[33] = d.optString("f44", "");   // 最高
            f[34] = d.optString("f45", "");   // 最低
            return f;
        } catch (Throwable ignore) { return null; }
    }

    /**
     * 8.40.13：K 线兜底。东财 kline 接口不带 ut（不是 stock/get 那条路），
     * 实测比实时快照稳得多——实时接口挂了还能靠它把点位和涨跌幅算出来。
     * 取最近 2 根日线：最后一根收盘=现价，前一根收盘=前收，涨跌幅自己算。
     */
    /** 8.40.13：K 线兜底要吃任意一支指数，secid 分段落在这（em=2. / sh=1. / sz=0.） */
    static String idxSecid(String code) {
        for (String[] t : IDX) if (t[0].equals(code) && t.length > 3 && t[3] != null && !t[3].isEmpty())
            return t[3];
        if (code.startsWith("em")) return "2." + code.substring(2);
        if (code.startsWith("sh")) return "1." + code.substring(2);
        if (code.startsWith("sz")) return "0." + code.substring(2);
        if (code.startsWith("bj")) return "0." + code.substring(2);
        return secid(code);
    }

    static JSONObject emKlineSnap(String code) {
        String base = "https://" + EM_KHOST[0] + "/api/qt/stock/kline/get?secid=" + idxSecid(code)
                + "&fields1=f1&fields2=f51,f52,f53,f54,f55,f56&klt=101&fqt=0&end=20500101&lmt=2";
        String t = null;
        java.util.List<String> hs = new java.util.ArrayList<String>();
        if (emKHost != null) hs.add(emKHost);
        for (String h : EM_KHOST) if (!hs.contains(h)) hs.add(h);
        for (int round = 0; round < 2 && t == null; round++) {
            for (String h : hs) {
                try {
                    String r = http(base.replace(EM_KHOST[0], h), "https://quote.eastmoney.com/", "UTF-8", 4000, 6000);
                    if (r != null && r.contains("klines")) { t = r; emKHost = h; break; }
                } catch (Throwable ignore) { }
            }
            if (t == null && round == 0) { try { Thread.sleep(300); } catch (Throwable ignore) { } }
        }
        if (t == null) return null;
        try {
            JSONArray ks = new JSONObject(t).getJSONObject("data").optJSONArray("klines");
            if (ks == null || ks.length() == 0) return null;
            String[] last = ks.getString(ks.length() - 1).split(",");
            if (last.length < 5) return null;
            double px = Fmt.num(last[2]);
            if (px <= 0) return null;
            double prev = 0;
            if (ks.length() >= 2) {
                String[] p = ks.getString(ks.length() - 2).split(",");
                if (p.length >= 3) prev = Fmt.num(p[2]);
            }
            JSONObject o = new JSONObject();
            o.put("code", code);
            o.put("name", "");
            o.put("price", px);
            o.put("chgp", prev > 0 ? (px / prev - 1) * 100 : 0);
            o.put("time", last[0].replace("-", "") + "150000");
            o.put("open", Fmt.num(last[1]));
            o.put("high", Fmt.num(last[3]));
            o.put("low", Fmt.num(last[4]));
            if (prev > 0) o.put("prev", prev);
            o.put("src", "kline");
            stampLast(o);
            return o;
        } catch (Throwable ignore) { return null; }
    }

    /**
     * 8.39.9：现取一遍指数（IDX 清单）。腾讯一次批量拿 sh/sz，中证2000 单独走东财。
     * 拿不到的项跳过而不是填 0——缺数据就少一格，不能显示假点位。
     */
    static JSONArray idxQuotes() {
        JSONArray out = new JSONArray();
        java.util.Map<String, String[]> m = new java.util.HashMap<String, String[]>();
        try {
            StringBuilder q = new StringBuilder("https://qt.gtimg.cn/q=");
            int n = 0;
            for (String[] t : IDX) if (txIdx(t[0])) { if (n++ > 0) q.append(","); q.append(t[0]); }
            if (n > 0) {
                String qt = http(q.toString(), null, "GBK");
                for (String line : qt.split(";")) {
                    line = line.trim();
                    if (!line.startsWith("v_")) continue;
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String key = line.substring(2, eq);
                    String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                    if (f.length > 32) m.put(key, f);
                }
            }
        } catch (Throwable ignore) { }
        // 10.7.27：新浪国际指数单独一批（qt.gtimg 不认这些代码）。返回的字段顺序与腾讯不同，
        // 这里折算成同一套 f[] 下标，后面的 idxObj / kline 兜底一行都不用改。
        try {
            StringBuilder q = new StringBuilder();
            java.util.Map<String, String> sym2code = new java.util.HashMap<String, String>();
            int n = 0;
            for (String[] t : IDX) {
                if (!isSnIdx(t[0])) continue;
                String sym = sinSym(t);
                sym2code.put(sym, t[0]);
                if (n++ > 0) q.append(",");
                q.append(sym);
            }
            if (n > 0) {
                String sn = http("https://hq.sinajs.cn/list=" + q, "https://finance.sina.com.cn/", "GBK");
                for (String line : sn.split(";")) {
                    line = line.trim();
                    int eq0 = line.indexOf("hq_str_");
                    int eq = line.indexOf('=');
                    if (eq0 < 0 || eq < eq0) continue;
                    String code0 = sym2code.get(line.substring(eq0 + 7, eq));
                    if (code0 == null) continue;
                    String[] f = snParse(line.substring(eq + 1).replace("\"", "").split(",", -1));
                    if (f == null) continue;
                    m.put(code0, f);
                }
            }
        } catch (Throwable ignore) { }
        // 11.8.13：em 源（中证2000 / 韩指 / 日经）先走一次批量，取不到再逐只——原来逐个 stock/get，
        // 单只接口对 100.* 段经常给 data:null，一格一格试就表现为「点位全空」
        java.util.ArrayList<String> ems = new java.util.ArrayList<String>();
        for (String[] t : IDX) if (isEmIdx(t[0])) ems.add(t[0]);
        if (!ems.isEmpty()) {
            try { m.putAll(emQuoteBatch(ems)); } catch (Throwable ignore) { }
        }
        for (String[] t : IDX) {
            String[] f = m.get(t[0]);
            if (f == null) f = emQuote(t[0]);
            if (f == null) f = snQuote(t[0]);   // 10.7.28：东财全断时用清单第 5 列的新浪符号补一格
            // 取不到也要占位（price 给 -1）：首页按 IDX 次序逐格取，少一条会让后面的指数错位显示成别人的点位
            JSONObject o = null;
            try { o = idxObj(t[0], t[1], f); } catch (Throwable ignore) { }
            // 8.40.13：实时接口拿不到就退到 K 线（kline 不带 ut，最稳的一条），点位时点标成当日收盘
            if (o == null || o.optDouble("price") <= 0) {
                JSONObject k = emKlineSnap(t[0]);
                if (k != null) {
                    if (o != null && !o.optString("name").isEmpty()) {
                        try { k.put("name", o.optString("name")); } catch (Throwable ignore) { }
                    }
                    o = k;
                }
            }
            if (o == null) {
                try { o = idxObj(t[0], t[1], null); } catch (Throwable ignore) { }
            }
            try { out.put(o); } catch (Throwable ignore) { }
        }
        return out;
    }

    /** 安全取 f[] 的第 i 项（腾讯 / 东财两套源都按腾讯下标对齐，缺位给空串） */
    static String fs(String[] f, int i) {
        if (f == null || i < 0 || i >= f.length || f[i] == null) return "";
        return f[i];
    }

    /**
     * 11.8.13：把「最近一次真的取到的点位」固定保存在格子里，永不写成 -1。
     * 为什么单独存一份：price 取不到时要占位 -1（首页按 IDX 次序逐格取，少一格就串位），
     * 而这个 -1 一旦进了缓存，下一轮「沿用旧值」就无从谈起——旧值本身就是 -1。
     * last/lastT 只在真有价时更新，页面读不到 price 就退它，并标出是哪一天的点位。
     */
    static void stampLast(JSONObject o) {
        if (o == null) return;
        try {
            double p = o.optDouble("price", -1);
            if (p > 0) { o.put("last", p); o.put("lastT", o.optString("time", "")); }
        } catch (Throwable ignore) { }
    }

    /** 11.8.13：新格没取到价时，把旧格里的 last（或旧 price）承接过来，保证「旧值」不随占位一起丢 */
    static void carryLast(JSONObject o, JSONObject old) {
        if (o == null) return;
        try {
            if (o.optDouble("last", 0) > 0) return;
            if (old == null) return;
            double lp = old.optDouble("last", 0);
            if (lp > 0) {
                o.put("last", lp);
                o.put("lastT", old.optString("lastT", ""));
                return;
            }
            double op = old.optDouble("price", -1);
            if (op > 0) { o.put("last", op); o.put("lastT", old.optString("time", "")); }
        } catch (Throwable ignore) { }
    }

    /**
     * 8.40.2：指数一格的统一出口（首页 / 指数页 / 小组件共用）。
     * 除现价、涨跌幅外补 open/high/low/prev/time 五项——新浪日线盘中不含当日那一根，
     * 指数页大字原来读的是「昨天收盘」，今天多少完全没体现。这五项就是让页面能说清「今天」。
     */
    static JSONObject idxObj(String code, String name, String[] f) throws Exception {
        JSONObject o = new JSONObject();
        double px = f == null ? -1 : Fmt.num(fs(f, 3));
        o.put("code", code);
        o.put("name", name);
        o.put("price", px > 0 ? px : -1);
        stampLast(o);
        // 11.4.4：涨跌幅不再无条件信 f[32]。港股/国际指数的字段布局与 A 股不同——
        // 实测 hkHSI 的 f[32] 是「涨跌额」(-6.52)、f[33] 才是「涨跌幅」(-0.03)，
        // 旧写法把 -6.52 当 -6.52% 显示，恒指就凭空跌了六个点。这里用「点位÷昨收」自算做裁判：
        // 源给的数与自算差到 1 个百分点以上，就说明这个源字段错位，改以自算为准。
        double _prev = Fmt.num(fs(f, 4));
        double _cg = px > 0 ? Fmt.num(fs(f, 32)) : 0;
        if (px > 0 && _prev > 0) {
            double _own = (px / _prev - 1) * 100;
            if (Math.abs(_own - _cg) > 1.0) _cg = Math.round(_own * 100) / 100.0;
        }
        o.put("chgp", _cg);
        o.put("time", fs(f, 30));
        if (px > 0) {
            o.put("open", Fmt.num(fs(f, 5)));
            o.put("high", Fmt.num(fs(f, 33)));
            o.put("low", Fmt.num(fs(f, 34)));
            o.put("prev", Fmt.num(fs(f, 4)));
        }
        return o;
    }

    /** 8.40.13：在旧 idx 数组里按代码找一格；老缓存没写 code 字段就按清单序号回落 */
    static JSONObject findIdx(JSONArray a, String code, String[][] manifest) {
        if (a == null) return null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && code.equals(o.optString("code", ""))) return o;
        }
        for (int i = 0; i < manifest.length && i < a.length(); i++)
            if (manifest[i][0].equals(code)) return a.optJSONObject(i);
        return null;
    }

    /** 8.40.2：从缓存里按代码取一格指数快照（指数页顶部据此显示实时价，不再等全量刷新） */
    public static JSONObject idxSnap(Context ctx, String code) {
        try {
            String cache = Store.cache(ctx);
            if (cache == null || cache.length() < 20) return null;
            JSONArray a = new JSONObject(cache).optJSONArray("idx");
            if (a == null) return null;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && code.equals(o.optString("code", ""))) return o;
            }
            // 旧缓存还没写 code 字段：按 IDX 清单序号回落（8.39.9 起的次序）
            for (int i = 0; i < IDX.length && i < a.length(); i++)
                if (IDX[i][0].equals(code)) return a.optJSONObject(i);
        } catch (Throwable ignore) { }
        return null;
    }

    /**
     * 8.39.9：指数轻量刷新（30 秒级，1 个请求）。
     * 只改缓存里的 idx 数组，不重算个股结构——原来指数只在全量刷新时顺带更新，
     * 两次全量之间首页横排是冻住的，看起来像「没刷新」。
     */
    public static boolean tickIdx(Context ctx) {
        // 8.40.14：页面、后台、小组件三处都会调这里，串起来跑——同一时刻只发一份指数请求，
        // 东财按机器频控，并发打反而更容易被掐
        synchronized (IDXLOCK) {
            return tickIdxLocked(ctx);
        }
    }

    /** 8.40.14：指数取数串行化的锁（进程内） */
    static final Object IDXLOCK = new Object();

    static boolean tickIdxLocked(Context ctx) {
        try {
            String cache = Store.cache(ctx);
            if (cache == null || cache.length() < 20) return false;
            final JSONArray idx = idxQuotes();
            int ok = 0;
            for (int i = 0; i < idx.length(); i++) {
                JSONObject o = idx.optJSONObject(i);
                if (o != null && o.optDouble("price") > 0) ok++;
            }
            if (ok == 0) {
                // 一个都没取到：不动点位，只把失败次数 +1（页面据此说「最近失败 N 次」，调度据此退避）
                Store.editCache(ctx, new Store.CacheEdit() {
                    @Override public void edit(JSONObject j) {
                        try { j.put("ifail", j.optInt("ifail", 0) + 1); } catch (Throwable ignore) { }
                    }
                });
                return false;               // 一个都没取到就别动缓存，别把上一轮的数抹成 --
            }
            Store.editCache(ctx, new Store.CacheEdit() {
                @Override public void edit(JSONObject j) throws Exception {
                    // 逐格合并：这一轮取到的覆盖，没取到的沿用缓存旧值（网络抖一下不至于整排变 --）
                    // 8.40.13：旧数组按「代码」对齐而不是按下标——老缓存可能是短的，按下标会把中证2000 对上别人的点位
                    JSONArray old = j.optJSONArray("idx");
                    JSONArray merged = new JSONArray();
                    for (int i = 0; i < idx.length(); i++) {
                        JSONObject nw = idx.optJSONObject(i);
                        // 11.4.4：日线兜底（src=kline）不算实时。它给的是「上一交易日收盘」，
                        // 拿它覆盖实时值，指数就在「实时↔昨收」之间来回跳；宁可沿用旧值并标 stale
                        boolean good = nw != null && nw.optDouble("price") > 0
                                && !"kline".equals(nw.optString("src"));
                        if (good) { nw.remove("stale"); stampLast(nw); merged.put(nw); continue; }
                        JSONObject ov = nw == null ? null : findIdx(old, nw.optString("code", ""), IDX);
                        if (ov != null && ov.optDouble("price") > 0) {
                            ov.put("stale", 1);  // 8.40.14：沿用旧值要能认出来，页面标「沿用」而不是当实时价
                            stampLast(ov);
                            merged.put(ov);
                            continue;
                        }
                        // 11.8.13：连旧值都没有时仍然要留住 last——占位 -1 可以写，但「最后一次真值」不能跟着丢
                        if (nw != null) { carryLast(nw, ov); merged.put(nw); }
                    }
                    j.put("idx", merged);
                    j.put("ifail", 0);
                    j.put("iok", Fmt.now());   // 8.40.14：最近一次取到指数的时间
                }
            });
            return true;
        } catch (Throwable e) { return false; }
    }

    /** 8.40.14：指数取数健康度——页面顶部口径行用，调度也用（连续失败就退避） */
    public static int idxFail(Context ctx) {
        try { return new JSONObject(Store.cache(ctx)).optInt("ifail", 0); } catch (Throwable e) { return 0; }
    }

    /** 8.40.5：一天之内的分钟 K（OHLC 四行 + 与之一一对应的时间标签） */
    public static class MinK {
        public double[][] k;
        public String[] t;
        public String day = "";
        public boolean[] isFill;   // 8.40.6：与 k[3] 逐根对齐，true = 这根是补出来的
        public int filled;         // 补出来的根数（0 表示整天数据是连续的）
    }

    /**
     * 8.40.5：分钟 K 只取「最近一个交易日」。
     * 跨日混在一起时，图上时间轴会从前一天下午直接接今天上午，看不出当天的节奏；
     * 周末/节假日取到的就是上一个交易日，仍然是一整天的图。
     */
    public static MinK dayMin(String code, int scale, int maxN) {
        try {
            JSONArray a = bars(code, scale, maxN);
            if (a == null || a.length() < 1) return null;
            String day = "";
            JSONObject last = a.optJSONObject(a.length() - 1);
            if (last != null) {
                String d = last.optString("day", "");
                day = d.length() >= 10 ? d.substring(0, 10) : d;
            }
            int from = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optString("day", "").startsWith(day)) { from = i; break; }
            }
            int n = a.length() - from;
            if (n < 1) return null;
            MinK m = new MinK();
            m.day = day;
            m.k = new double[4][n];
            m.t = new String[n];
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(from + i);
                m.k[0][i] = Fmt.num(o.optString("open"));
                m.k[1][i] = Fmt.num(o.optString("high"));
                m.k[2][i] = Fmt.num(o.optString("low"));
                m.k[3][i] = Fmt.num(o.optString("close"));
                String d = o.optString("day", "");
                m.t[i] = d.length() >= 16 ? d.substring(11, 16) : d;
            }
            if (scale == 1) fillGaps(m);   // 8.40.6：补成完整的分钟网格
            return m;
        } catch (Throwable e) { return null; }
    }

    /** 8.40.7：K 线本地兜底缓存的文件（files/kline/<code>_<scale>.json） */
    static java.io.File kcacheFile(android.content.Context c, String code, int scale) {
        java.io.File d = new java.io.File(c.getFilesDir(), "kline");
        if (!d.exists()) d.mkdirs();
        return new java.io.File(d, code + "_" + scale + ".json");
    }

    /**
     * 9.3.1：收盘定稿是否还没做。
     * 以前 RefreshService 在非交易时段直接 return，收盘后再也不刷新——15:00 之后打开的
     * 一直是盘中最后一轮的数，当天完整收盘数据从来没在手机上落过。
     * 现在：交易日 + 已过 15:05 + 今天没定稿过 → 补一次全量深刷，然后记下「今天已定稿」。
     */
    public static boolean needSettle(android.content.Context c) {
        try {
            if (todayWeekend()) return false;
            String now = Fmt.now();
            if (now.length() < 16) return false;
            if (now.substring(11, 16).compareTo("15:05") < 0) return false;
            return !now.substring(0, 10).equals(Store.settledDay(c));
        } catch (Throwable ignore) { return false; }
    }

    public static void markSettled(android.content.Context c) {
        try { Store.setSettledDay(c, Fmt.now().substring(0, 10)); } catch (Throwable ignore) { }
    }

    /**
     * 9.3.1：定稿盘面缓存是「哪天的」。页面据此说「缓存是 12-01 的，今天还没重算」，
     * 而不是把昨天的结构当今天的结果继续画。
     * 返回空串表示：有缓存且就是今天的，或今天还没到 9:15（盘前本该看上一交易日）。
     */
    public static String cacheStaleNote(android.content.Context c) {
        try {
            String s = Store.cache(c);
            if (s == null || s.length() < 20) return "";
            String up = new JSONObject(s).optString("updated", "");
            if (up.length() < 10) return "";
            String d = up.substring(0, 10), today = Fmt.now().substring(0, 10);
            if (d.equals(today) || todayWeekend()) return "";
            String now = Fmt.now();
            if (now.length() >= 16 && now.substring(11, 16).compareTo("09:15") < 0) return "";
            return "缓存是 " + d.substring(5) + " 的，今天还没重算";
        } catch (Throwable ignore) { return ""; }
    }

    /** 9.3.2：这份落盘日线是哪天的；老文件只有 MM-dd HH:mm 也认 */
    static String kcacheDay(android.content.Context c, String code, int scale) {
        try {
            java.io.File f = kcacheFile(c, code, scale);
            if (!f.exists() || f.length() < 40) return "";
            char[] b = new char[400];
            int n;
            java.io.InputStreamReader ir = new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8");
            try { n = ir.read(b); } finally { ir.close(); }
            String head = new String(b, 0, Math.max(n, 0));
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"asof\"\\s*:\\s*\"([^\"]+)\"").matcher(head);
            if (m.find()) return m.group(1);
            m = java.util.regex.Pattern.compile("\"ts\"\\s*:\\s*\"([^\"]+)\"").matcher(head);
            if (m.find()) return m.group(1);
            return "";
        } catch (Throwable ignore) { return ""; }
    }

    /** 9.3.2：今天这一轮的日线落盘是否已经全齐（齐了就不再每次开屏都去读 200 个文件头） */
    public static boolean needKline(android.content.Context c) {
        try { return !Fmt.now().substring(0, 10).equals(Store.kSettledDay(c)); }
        catch (Throwable ignore) { return false; }
    }

    public static void markKline(android.content.Context c) {
        try { Store.setKSettledDay(c, Fmt.now().substring(0, 10)); } catch (Throwable ignore) { }
    }

    /**
     * 9.3.1/9.3.2：把池内与指数的日线落盘（kcachePut），供次日冷启动直接读。
     * 改成「增量 + 分批」：盘上已经是今天的直接跳过，一次最多补 SETTLE_BATCH 只。
     * 池子从 55 扩到 200 也不会一次打 200 个请求把手机拖住——没补完的下一轮接着补。
     * 返回还差几只（0 = 全齐）。
     */
    static final int SETTLE_BATCH = 20;

    public static int settleKline(android.content.Context c) {
        if (c == null) return 0;
        int done = 0, left = 0;
        String today = Fmt.now().substring(0, 10);
        String md = today.substring(5);
        try {
            for (String code : klineTargets(c)) {
                String d = kcacheDay(c, code, 240);
                if (d.startsWith(today) || d.startsWith(md)) continue;   // 已是今天的
                if (done >= SETTLE_BATCH) { left++; continue; }
                try {
                    double[][] k = ohlcMin(code, 240, 200);
                    if (k != null && k.length == 4 && k[3].length >= 30) { kcachePut(c, code, 240, k); done++; }
                    else left++;
                } catch (Throwable ignore) { left++; }
            }
        } catch (Throwable ignore) { }
        return left;
    }

    /**
     * 9.3.1：冷启动预热——把盘上那份日线灌回内存 KCACHE。
     * KCACHE 是进程内的，进程一死就空，于是每次重开都要把全池 K 线重拉一遍（20~40 秒）。
     * 只在内存里没有该格时灌，不覆盖刚取到的新数据。
     */
    static final int WARM_BATCH = 60;      // 开屏只灌这么多，其余进页面时按需补

    public static void warmKline(android.content.Context c) {
        if (c == null) return;
        try {
            int warmed = 0;
            for (String code : klineTargets(c)) {
                if (warmed >= WARM_BATCH) break;
                String key = code + "_m240";
                if (KCACHE.containsKey(key)) continue;
                String[] ts = new String[1];
                double[][] k = kcacheGet(c, code, 240, 200, ts);
                if (k == null || k.length != 4 || k[3].length < 30) continue;
                KCACHE.put(key, new Object[]{System.currentTimeMillis(), k});
                warmed++;
            }
        } catch (Throwable ignore) { }
    }

    /** 定稿/预热的作用对象：池内代码 + 五支指数，上限 60 个，防止池子异常时拖太久 */
    static java.util.List<String> klineTargets(android.content.Context c) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        try {
            for (String line : Store.pool(c).split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                String code = t.split(":")[0].trim();
                if (code.length() == 6) out.add(code);
                if (out.size() >= 200) break;   // 9.3.2：池子扩容上限，预热/定稿都分批，不会再拖住开屏
            }
        } catch (Throwable ignore) { }
        for (String[] t : IDX) if (!out.contains(t[0])) out.add(t[0]);
        return out;
    }

    /** 8.40.7：取到就顺手存一份，下次取不到顶上用 */
    public static void kcachePut(android.content.Context c, String code, int scale, double[][] k) {
        if (c == null || k == null || k[3].length < 5) return;
        try {
            JSONArray rows = new JSONArray();
            for (int i = 0; i < k[3].length; i++) {
                JSONObject o = new JSONObject();
                o.put("o", k[0][i]); o.put("h", k[1][i]);
                o.put("l", k[2][i]); o.put("c", k[3][i]);
                rows.put(o);
            }
            JSONObject top = new JSONObject();
            // 9.3.2：asof 放最前面 —— 判「这份是哪天的」只读文件头几百字节，不用整份解析
            top.put("asof", new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date()));
            top.put("ts", new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                    .format(new java.util.Date()));
            top.put("k", rows);
            java.io.OutputStreamWriter w = new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(kcacheFile(c, code, scale)), "UTF-8");
            try { w.write(top.toString()); } finally { w.close(); }
        } catch (Throwable ignore) { }
    }

    /**
     * 8.40.7：读兜底缓存。ts[0] 回填落盘时间，页面据此标「缓存 · 时间」；
     * 读不到返回 null，绝不拿半截数据充数。
     */
    public static double[][] kcacheGet(android.content.Context c, String code, int scale, int n, String[] ts) {
        if (c == null) return null;
        try {
            java.io.File f = kcacheFile(c, code, scale);
            if (!f.exists() || f.length() < 40) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            try {
                char[] b = new char[4096];
                int m;
                while ((m = r.read(b)) > 0) sb.append(b, 0, m);
            } finally { r.close(); }
            JSONObject top = new JSONObject(sb.toString());
            if (ts != null && ts.length > 0) ts[0] = top.optString("ts", "");
            JSONArray rows = top.optJSONArray("k");
            if (rows == null || rows.length() < 5) return null;
            int m = rows.length();
            double[][] k = new double[4][m];
            for (int i = 0; i < m; i++) {
                JSONObject o = rows.getJSONObject(i);
                k[0][i] = o.optDouble("o"); k[1][i] = o.optDouble("h");
                k[2][i] = o.optDouble("l"); k[3][i] = o.optDouble("c");
            }
            return Tech.kSlice(k, n);
        } catch (Throwable e) { return null; }
    }

    /** 1 分钟 K 的时点在一天网格里排第几：0=09:31 … 119=11:30，120=13:01 … 239=15:00 */
    static int mSlot(String t) {
        if (t == null || t.length() < 5) return -1;
        try {
            int hh = Integer.parseInt(t.substring(0, 2));
            int mm = Integer.parseInt(t.substring(3, 5));
            int v = hh * 60 + mm;
            if (v >= 571 && v <= 690) return v - 571;        // 09:31–11:30
            if (v >= 781 && v <= 900) return 120 + v - 781;  // 13:01–15:00
        } catch (Throwable ignore) { }
        return -1;
    }

    static String slotText(int i) {
        int v = i < 120 ? 571 + i : 781 + (i - 120);
        return String.format("%02d:%02d", v / 60, v % 60);
    }

    /**
     * 8.40.6：把一天里的缺口补成完整的分钟网格。
     * 新浪和东财都只返回「有成交」的分钟，缺的那几分钟原本会被直接挤掉——图按索引等距画，
     * 横轴却照旧标时刻，实际跳了 3 分钟也看不出来，越到冷门票/指数越明显。
     * 补法：缺的分钟沿用上一根收盘价画一根一字线（这几分钟没有成交，价格本来就不动），
     * 只在 isFill 上打标，图上淡画，一眼能认出哪段是补的。取到真数据后整段替换，不用管旧值。
     */
    static void fillGaps(MinK m) {
        int n = m.k[3].length;
        if (n < 1) return;
        int[] slot = new int[n];
        int last = -1;
        boolean seq = true;
        for (int i = 0; i < n; i++) {
            slot[i] = mSlot(m.t[i]);
            if (slot[i] < 0 || slot[i] != i) seq = false;
            if (slot[i] > last) last = slot[i];
        }
        if (last < 0) return;                 // 时刻认不出来（不是 1 分档的格式），原样返回
        if (seq) {                            // 已经连续：不重建，省一次拷贝
            m.isFill = new boolean[n];
            m.filled = 0;
            return;
        }
        int total = last + 1;
        if (total > 240) return;              // 超过一天的分钟数，说明时刻不是交易时段，别硬补
        double[][] nk = new double[4][total];
        String[] nt = new String[total];
        boolean[] nf = new boolean[total];
        int j = 0;
        double px = -1;
        for (int i = 0; i < total; i++) {
            nt[i] = slotText(i);
            if (j < n && slot[j] == i) {
                for (int r = 0; r < 4; r++) nk[r][i] = m.k[r][j];
                px = m.k[3][j];
                j++;
            } else {
                double v = px > 0 ? px : m.k[0][0];   // 开盘头几根就缺：拿当天第一根开盘价顶上
                for (int r = 0; r < 4; r++) nk[r][i] = v;
                nf[i] = true;
            }
        }
        int c = 0;
        for (int i = 0; i < total; i++) if (nf[i]) c++;
        // 补出来的比真数据还多，多半是这只票当天大部分时间没成交（停牌/复牌/极冷门），
        // 硬补会画出一整屏假的一字线——这种情况下原样返回，宁可缺也不要假
        if (c > Math.max(30, total / 2)) return;
        m.k = nk;
        m.t = nt;
        m.isFill = nf;
        m.filled = c;
    }

    /**
     * 8.39.9：K 线统一入口（新浪口径的 JSONArray：day/open/high/low/close）。
     * 中证2000 没有新浪代码，改走东财 kline（klt 101/60/30），其余仍走新浪。
     * 上层 ohlcMin / ohlcWeek 因此不必知道数据来自哪一家。
     */
    static JSONArray bars(String code, int scale, int n) throws Exception {
        // 10.7.26：hk 开头的指数（恒指）实时报价走腾讯，但 K 线没有对应通道——统一走东财 secid，
        // 与中证2000 同一条路，不给它再开一条源。
        if (isEmIdx(code) || code.startsWith("hk") || isSnIdx(code)) {
            int klt = scale == 240 ? 101 : scale;
            String u = "https://" + EM_KHOST[0] + "/api/qt/stock/kline/get?secid=" + emSecid(code)
                    + "&fields1=f1&fields2=f51,f52,f53,f54,f55,f56&klt=" + klt
                    + "&fqt=0&end=20500101&lmt=" + n;
            // 8.40.7：域名轮询 + 整轮重试。东财对密集请求是直接掐连接（RemoteDisconnected），
            // 连着重试只会更糟，所以两轮之间停 350ms；上次成功的域名排最前，省掉无效尝试
            String t = null;
            java.util.List<String> hs = new java.util.ArrayList<String>();
            if (emKHost != null) hs.add(emKHost);
            for (String h : EM_KHOST) if (!hs.contains(h)) hs.add(h);
            for (int round = 0; round < 2 && t == null; round++) {
                for (String h : hs) {
                    try {
                        String r = http(u.replace(EM_KHOST[0], h), "https://quote.eastmoney.com/", "UTF-8");
                        if (r != null && r.contains("klines")) { t = r; emKHost = h; break; }
                    } catch (Throwable ignore) { }
                }
                if (t == null && round == 0) {
                    try { Thread.sleep(350); } catch (Throwable ignore) { }
                }
            }
            if (t == null || !t.contains("klines")) return csBars(code, scale, n);   // 8.46.8：东财不通就退中证官网
            JSONArray ks = new JSONObject(t).getJSONObject("data").optJSONArray("klines");
            JSONArray out = new JSONArray();
            if (ks == null) return out;
            for (int i = 0; i < ks.length(); i++) {
                // 东财顺序：日期,开,收,高,低,量
                String[] p = ks.getString(i).split(",");
                if (p.length < 5) continue;
                JSONObject o = new JSONObject();
                // 8.40.5：日线是 "2026-11-30"、分钟线带 " 09:31"，原样保留——以前统一截 10 位，分钟档的时间轴就没了
                o.put("day", p[0]);
                o.put("open", p[1]);
                o.put("high", p[3]);
                o.put("low", p[4]);
                o.put("close", p[2]);
                if (p.length > 5) o.put("volume", p[5]);
                out.put(o);
            }
            return out;
        }
        String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                + sym(code) + "&scale=" + scale + "&ma=no&datalen=" + n;
        return new JSONArray(http(u, "https://finance.sina.com.cn/", "UTF-8"));
    }

    /**
     * 8.46.8：中证官网日线兜底。
     * 背景：中证2000 只有东财一家，而东财在本机/本网络只剩 IPv6 出口连不上，
     * 于是指数详情页连 K 线都拉不到，只显示「取数失败」。中证官网给的是区间日线，
     * 拉一段按 n 截尾即可，字段折算成与东财 kline 完全相同的 {day,open,high,low,close,volume}。
     * 只支持日线（scale=240）：官网没有分钟接口，分钟档返回 null，让上层照旧走缓存。
     */
    static JSONArray csBars(String code, int scale, int n) {
        if (scale != 240) return null;
        try {
            java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA);
            sf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
            long now = System.currentTimeMillis();
            String end = sf.format(new java.util.Date(now));
            // 要 n 根日线，按 1.45 倍日历日放宽（周末+节假日吃掉约三成），最少给 200 天
            int span = Math.max(200, (int) (n * 1.45) + 20);
            String start = sf.format(new java.util.Date(now - span * 24L * 3600 * 1000L));
            String u = "https://www.csindex.com.cn/csindex-home/perf/index-perf?indexCode=" + csCode(code)
                    + "&startDate=" + start + "&endDate=" + end;
            String t = http(u, "https://www.csindex.com.cn/", "UTF-8", 4000, 8000);
            JSONArray arr = new JSONObject(t).optJSONArray("data");
            if (arr == null || arr.length() == 0) return null;
            JSONArray out = new JSONArray();
            int from = Math.max(0, arr.length() - n);
            for (int i = from; i < arr.length(); i++) {
                JSONObject d = arr.optJSONObject(i);
                if (d == null) continue;
                String day = d.optString("tradeDate", "");
                // 官网是 20261201，东财是 2026-12-01；统一成带横线的，画图的时间轴才对得上
                if (day.length() == 8) {
                    day = day.substring(0, 4) + "-" + day.substring(4, 6) + "-" + day.substring(6, 8);
                }
                JSONObject o = new JSONObject();
                o.put("day", day);
                o.put("open", d.optString("open", ""));
                o.put("high", d.optString("high", ""));
                o.put("low", d.optString("low", ""));
                o.put("close", d.optString("close", ""));
                o.put("volume", d.optString("tradingVol", ""));
                out.put(o);
            }
            return out.length() > 0 ? out : null;
        } catch (Throwable ignore) { return null; }
    }

    /** 只算一只的日线结构位（不动池子、不写缓存），后台刷新观察区用 */
    public static Row structOnly(String code) {
        Row r = new Row();
        r.code = code;
        try { kline(r); } catch (Exception e) { r.err = String.valueOf(e.getMessage()); }
        return r;
    }

    /** 8.9.37：分时级别的开高低收（60 / 30 分钟，新浪 scale=60/30）。
     *  原来 kl60/kl30 只解析 high/low/close，画蜡烛没有开盘价，所以单独走这一条，不动原有结构判定。 */
    public static double[][] ohlcMin(String code, int scale, int n) {
        String key = code + "_m" + scale;
        try {
            Object[] ck = KCACHE.get(key);
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 300000) {
                return Tech.kSlice((double[][]) ck[1], n);
            }
            // 8.39.9：统一走 bars()（新浪；中证2000 自动切东财）
            JSONArray a = bars(code, scale, 200);
            if (a == null) return null;
            int m = a.length();
            if (m < 30) return null;
            double[][] out = new double[4][m];
            for (int i = 0; i < m; i++) {
                JSONObject o = a.getJSONObject(i);
                out[0][i] = Fmt.num(o.optString("open"));
                out[1][i] = Fmt.num(o.optString("high"));
                out[2][i] = Fmt.num(o.optString("low"));
                out[3][i] = Fmt.num(o.optString("close"));
            }
            KCACHE.put(key, new Object[]{System.currentTimeMillis(), out});
            return Tech.kSlice(out, n);
        } catch (Exception e) { return null; }
    }


    /**
     * 8.9.52：周线（日线聚合，按 ISO 自然周）。新浪 1100 根日线 ≈ 4.4 年 → 约 230 周。
     * 周线不能拿日线阈值直接切：个股平均周振幅 8%~14%，6% 阈值会在同一根上双记顶底，
     * 232 周能切出 380+ 个点。所以笔阈值走 Tech.weekThr() 自适应。
     */
    public static double[][] ohlcWeek(String code, int weeks) {
        String key = code + "_wk";
        try {
            Object[] ck = KCACHE.get(key);
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 600000) {
                return Tech.kSlice((double[][]) ck[1], weeks);
            }
            // 8.39.9：统一走 bars()（新浪；中证2000 自动切东财），这里不再自己拼地址
            JSONArray a = bars(code, 240, 1100);
            if (a == null) return null;
            int m = a.length();
            if (m < 100) return null;
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd");
            java.util.Calendar cal = java.util.Calendar.getInstance();
            java.util.ArrayList<Integer> ks = new java.util.ArrayList<Integer>();
            java.util.HashMap<Integer, double[]> agg = new java.util.HashMap<Integer, double[]>();
            for (int i = 0; i < m; i++) {
                JSONObject o = a.getJSONObject(i);
                String ds = o.optString("day");
                if (ds.length() < 8) continue;
                int yw;
                try {
                    cal.setTime(sdf.parse(ds));
                    yw = cal.get(java.util.Calendar.YEAR) * 100 + cal.get(java.util.Calendar.WEEK_OF_YEAR);
                } catch (Throwable e) { continue; }
                double op = Fmt.num(o.optString("open")), hi = Fmt.num(o.optString("high")),
                        lo = Fmt.num(o.optString("low")), cl = Fmt.num(o.optString("close"));
                double[] w = agg.get(yw);
                if (w == null) {
                    agg.put(yw, new double[]{op, hi, lo, cl});
                    ks.add(yw);
                } else {
                    w[1] = Math.max(w[1], hi);
                    w[2] = Math.min(w[2], lo);
                    w[3] = cl;
                }
            }
            int n = ks.size();
            if (n < 20) return null;
            double[][] out = new double[5][n];
            for (int i = 0; i < n; i++) {
                double[] w = agg.get(ks.get(i));
                out[0][i] = w[0]; out[1][i] = w[1]; out[2][i] = w[2]; out[3][i] = w[3];
                out[4][i] = 1;
            }
            // 8.9.54：残周标记。最后一根如果就是本周、而本周还没走完，它的 high/low 只覆盖了几天，
            // 拿它算中枢等于用半根 K 判断"站上 / 跌破"。标记 0 后调用方自己决定丢不丢。
            try {
                java.util.Calendar nw = java.util.Calendar.getInstance();
                int tw = nw.get(java.util.Calendar.YEAR) * 100 + nw.get(java.util.Calendar.WEEK_OF_YEAR);
                int dow = nw.get(java.util.Calendar.DAY_OF_WEEK);   // 1=周日 7=周六
                boolean mid = dow >= 2 && dow <= 6;
                if (mid && ks.get(n - 1) == tw) out[4][n - 1] = 0;
            } catch (Throwable e) { }
            KCACHE.put(key, new Object[]{System.currentTimeMillis(), out});
            return Tech.kSlice(out, weeks);
        } catch (Throwable e) { return null; }
    }

    /**
     * 8.9.55：严格笔（周线专用）。包含关系合并 → 顶底分型 → 顶底交替 + 最小间隔。
     * 与 zigzag 的差别：zigzag 只要价格穿过阈值就记点，震荡段反复穿越会切出大量假笔
     * （个股日线 400 根：东方日升 zigzag 99 点、严格笔 27 点）；严格笔必须先形成分型，
     * 且两个分型之间至少隔 need-1 根合并后的 K，所以笔更长、更少，中枢覆盖的时间更长。
     * 返回 {原始下标, 1=顶/-1=底, 价格}，与 zigzagG 同格式，调用方无需改。
     */

    /** 8.9.54：周线最后一根是不是"本周未收完"的残周 */

    /**
     * 8.9.52：周线笔阈值 = 2.2 × 平均周振幅，夹在 6%~22%。
     * 依据：232 周实测，上证/深成/创业板套同一公式分别落在 6%/7%/8%，个股多在 17%~22%。
     * 直接沿用日线 6% 会把同一根 K 的双顶双底都记成笔点。
     */

    /** 8.9.34：取最近 n 根日 K 的开高低收（给详情页画蜡烛）。返回 {o,h,l,c}，长度对齐；
     *  老缓存（没有第 7 位 oo）时开盘价退回前一根收盘，跳空日会略失真。 */
    public static double[][] ohlc(String code, int n) {
        try {
            if (!KCACHE.containsKey(code)) structOnly(code);
            Object[] ck = KCACHE.get(code);
            if (ck == null) return null;
            double[] h = (double[]) ck[1], l = (double[]) ck[2], c = (double[]) ck[3];
            double[] o = ck.length > 6 ? (double[]) ck[6] : null;
            int m = Math.min(Math.min(h.length, l.length), c.length);
            int k = Math.min(n, m);
            if (k < 2) return null;
            double[][] out = new double[4][k];
            for (int i = 0; i < k; i++) {
                int j = m - k + i;
                out[1][i] = h[j];
                out[2][i] = l[j];
                out[3][i] = c[j];
                if (o != null && o.length > j) out[0][i] = o[j];
                else out[0][i] = j > 0 ? c[j - 1] : c[j];
            }
            return out;
        } catch (Exception e) { return null; }
    }

    /** 最近 n 个交易日的日线 ZD（逐日重算当前口径的中枢），用于看中枢在上移还是下移 */
    public static double[] zdSeries(String code, int n) {
        double[] out = new double[n];
        try {
            if (!KCACHE.containsKey(code)) structOnly(code);
            Object[] ck = KCACHE.get(code);
            if (ck == null) return out;
            double[] h = (double[]) ck[1], l = (double[]) ck[2];
            int m = h.length;
            for (int k = 0; k < n; k++) {
                int end = m - (n - 1 - k);
                if (end < 40) continue;
                double[] hh = new double[end], ll = new double[end];
                System.arraycopy(h, 0, hh, 0, end);
                System.arraycopy(l, 0, ll, 0, end);
                List<double[]> pts = biPts(hh, ll);
                if (pts.size() < 4) continue;
                double[] p0 = pts.get(pts.size() - 4), p1 = pts.get(pts.size() - 3),
                         p2 = pts.get(pts.size() - 2), p3 = pts.get(pts.size() - 1);
                double zd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
                out[k] = Tech.round2(zd);
            }
        } catch (Exception ignore) { }
        return out;
    }

    /** 所属板块 + 板块涨幅（东财 slist 第一个板块）；失败返回 null */
    /** 个股自身：该股历史上同结构档（A/B/C）的 T+1..T+4 上涨胜率，返回 [w1,w2,w3,w4,n]
     *  8.26.0：**当前未接入展示**。200 根 K 线里起点只有约 32 个，再按结构档筛后常不足 10 个，
     *  独立样本（步长=持有期后）约 8 个，胜率精确度 ±18pp——不足以支撑「这只票的历史胜率」这句话。
     *  算法已按准确性要求修好（步长 4、Beta 收缩），等取数窗口拉长到 500 根以上再接回界面。 */
    public static int[] selfWin(String code, String t1) {
        int[] out = new int[5];
        try {
            Object[] ck = KCACHE.get(code);
            if (ck == null) return out;
            double[] hh = (double[]) ck[1], ll = (double[]) ck[2], cc = (double[]) ck[3];
            int n = cc.length;
            if (n < 90) return out;
            int[] win = new int[4], cnt = new int[4];
            // 8.26.0：步长 2→4（持有 4 天、步长 2 根时窗口重叠 75%，等权计数把独立样本虚增 4 倍）
            for (int i = 70; i < n - 4; i += 4) {
                double[] h1 = new double[i + 1], l1 = new double[i + 1];
                System.arraycopy(hh, 0, h1, 0, i + 1);
                System.arraycopy(ll, 0, l1, 0, i + 1);
                // 8.18.2：原来这里写死 Tech.zigzag(h1,l1,0.06)，切到严格笔口径后仍在用 6% 阈值切笔，
                // 算出来的「该股同结构档历史胜率」跟判定表口径不一致。改走 biPts() 跟当前口径走。
                java.util.List<double[]> pts = biPts(h1, l1);
                if (pts.size() < 4) continue;
                double zd = 0, zg = 1e9;
                for (int k = pts.size() - 4; k < pts.size() - 1; k++) {
                    double a = pts.get(k)[2], b = pts.get(k + 1)[2];
                    double lo = Math.min(a, b), hi = Math.max(a, b);
                    if (lo > zd) zd = lo;
                    if (hi < zg) zg = hi;
                }
                if (zg <= zd || zd <= 0) continue;
                double price = cc[i], fail = 0;
                for (double[] p : pts) if (p[1] < 0.5 && p[2] < price && p[2] > fail) fail = p[2];
                if (fail <= 0) continue;
                double faild = (price / fail - 1) * 100;
                boolean up = pts.get(pts.size() - 2)[1] < 0.5;
                double ma5v = 0;
                for (int k = i - 4; k <= i; k++) ma5v += cc[k];
                ma5v /= 5;
                String g;
                if (up && price > ma5v && faild >= 3) g = "A";
                else if ((!up && !(price > ma5v)) || faild < 3) g = "C";
                else g = "B";
                if (!g.equals(t1)) continue;
                for (int w = 1; w <= 4; w++) {
                    cnt[w - 1]++;
                    if (cc[i + w] > price) win[w - 1]++;
                }
            }
            // 8.26.0：Beta 收缩（先验 50%、权重 20 笔）。原为裸比例 win/cnt，
            // cnt 常只有 8~32 个，100/32≈3.1pp 的分辨率会让人把噪声当胜率。
            for (int w = 0; w < 4; w++)
                if (cnt[w] > 0) out[w] = (int) Math.round((win[w] + 10) * 100.0 / (cnt[w] + 20));
            int mx = 0;
            for (int w = 0; w < 4; w++) mx = Math.max(mx, cnt[w]);
            out[4] = mx;
        } catch (Throwable ignore) { }
        return out;
    }

    /** 全市场基准：T+1~T+4 上涨率（0.01%，250 万条样本 2021-2026 实测），股性偏差以它为基准 */
    static final int[] BASE_WIN = {4835, 4795, 4827, 4832};
    /** 股性收缩强度：样本 10 个有效事件以下大幅收缩，以上逐步相信自己 */
    static final double CHAR_SHRINK = 10.0;
    /** 7.28.16 体检结论：滚动样本外相关 −0.02（320 票口径 −0.021、事件池 11.98 万对 −0.018），
     *  两套口径的最优收缩都是「不用个股信息」→ 权重归零。
     *  胜率仍照算并展示「本票近 250 日胜率」，但不进胜率与期望算式（详见《因子体检报告.md》）。 */
    static final double CHAR_CAP = 0.0;

    /** 股性用的日线收盘（新浪 600 根，内存缓存）——结构缓存只有 ~140 根，算 250 日胜率样本不够 */
    static final java.util.HashMap<String, double[]> CHARC = new java.util.HashMap<String, double[]>();

    /** 后台预热某只票的 600 根日线（只在内存里，界面线程不碰网络） */
    public static void charWarm(String code) {
        if (code == null || code.length() != 6) return;
        synchronized (CHARC) { if (CHARC.containsKey(code)) return; }
        try {
            String sym = isBJ(code) ? "bj" + code
                    : ((code.startsWith("6") || code.startsWith("5")) ? "sh" + code : "sz" + code);
            String s = http("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                    + sym + "&scale=240&ma=no&datalen=600", "https://finance.sina.com.cn", "UTF-8");
            JSONArray a = new JSONArray(s);
            int n = a.length();
            if (n < 250) return;
            double[] c = new double[n];
            for (int i = 0; i < n; i++) c[i] = a.getJSONObject(i).optDouble("close", 0);
            synchronized (CHARC) { CHARC.put(code, c); }
        } catch (Throwable ignore) { }
    }

    /** 股性：该股近 250 日（全部交易日，不筛结构档）T+band 上涨率相对全市场的偏差
     *  @return {偏差pp(已收缩), 该股自身胜率%, 事件数, 有效样本} ；日线未取到返回 null */
    public static double[] stockChar(String code, int band) {
        try {
            double[] cc;
            synchronized (CHARC) { cc = CHARC.get(code); }
            if (cc == null) {
                Object[] ck = KCACHE.get(code);
                if (ck == null) return null;
                double[] kc = (double[]) ck[3];
                // 8.19.5：结构缓存约 140 根，原来 250 根硬门槛让所有票恒返回 null，
                // 详情页一律「胜率 --（股性不足）」。股性权重 CHAR_CAP=0 不进算式，
                // 这里只用于展示「本票近期胜率」，120 根起算并在页面标出实际天数。
                if (kc.length < 120) return null;
                cc = kc;
            }
            int n = cc.length;
            if (n < 120) return null;
            int hit = 0, cnt = 0;
            int from = Math.max(1, n - 250);
            for (int i = from; i < n - band; i++) {
                if (cc[i] <= 0) continue;
                cnt++;
                if (cc[i + band] > cc[i]) hit++;
            }
            if (cnt < 20) return null;
            double rate = hit * 100.0 / cnt;
            double neff = cnt / (double) band;
            double lam = neff / (neff + CHAR_SHRINK);
            int bi = Math.max(0, Math.min(3, band - 1));
            double dev = (rate - BASE_WIN[bi] / 100.0) * lam;
            if (dev > CHAR_CAP) dev = CHAR_CAP;
            if (dev < -CHAR_CAP) dev = -CHAR_CAP;
            return new double[]{dev, rate, cnt, neff, n};
        } catch (Throwable ignore) { return null; }
    }

    /** 市场九宫格：沪深300「20日动量（跌/平/涨）」×「20日波动历史分位（低/中/高）」→ 同状态个股 T+1~T+4 上涨率（0.1%）
     *  样本 250 万条、2024-08~2026-11；前段/后段分别复算偏差 &lt;0.6pp，时间稳健 */
    static final int[][] MKT18 = {
        // 每格两行：量缩 / 量放；行序 = (动量:跌0 平1 涨2)*6 + 波动(低0 中1 高2)*2 + 量能(缩0 放1)
        {489, 498, 493, 485}, {489, 498, 493, 485},   // 跌+低波
        {427, 401, 387, 384}, {571, 558, 562, 541},   // 跌+中波
        {577, 599, 642, 662}, {571, 575, 593, 614},   // 跌+高波
        {456, 417, 410, 401}, {461, 491, 496, 507},   // 平+低波
        {410, 421, 412, 411}, {433, 407, 384, 382},   // 平+中波
        {472, 545, 529, 504}, {448, 462, 457, 445},   // 平+高波
        {494, 511, 509, 509}, {520, 531, 557, 576},   // 涨+低波
        {485, 488, 503, 471}, {434, 431, 440, 433},   // 涨+中波
        {515, 490, 484, 510}, {453, 408, 413, 410}    // 涨+高波
    };
    /** {趋势 0跌1平2涨, 波动档 0低1中2高, 20日动量×100, 波动分位×100}；null=没取到 */
    // ---- 个股波动倍数：同样一次交易，高波动票赢时涨得多、亏时也亏得多 ----
    // 全市场各结构档「平均绝对收益」基准（0.01%，254.8 万条 / 556 个交易日）
    static final int[][] VOLBASE = {{321, 460, 566, 649}, {214, 308, 387, 453}, {216, 309, 382, 445}};
    // 8.26.0：VOL_SHRINK 150→40 —— 折成独立样本后有效 n 只有 15~60，沿用 150 会把倍数过度压向 1.0
    static final double VOL_CAP_LO = 0.5, VOL_CAP_HI = 2.0, VOL_SHRINK = 40;

    /** 本票波动倍数：近 250 个交易日平均 |k 日涨跌| / 全市场同档基准，收缩后夹在 0.5~2.0
     *  @return {倍数, 原始倍数, 事件数} ；日线不够返回 null */
    static double[] stockVol(String code, String t1, int band) {
        try {
            double[] c;
            synchronized (CHARC) { c = CHARC.get(code); }
            if (c == null) {
                Object[] ck = KCACHE.get(code);
                if (ck == null) return null;
                c = (double[]) ck[3];
            }
            int n = c == null ? 0 : c.length;
            if (n < band + 60) return null;
            int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
            double base = VOLBASE[gi][band - 1] / 10000.0;
            if (base <= 0) return null;
            int from = Math.max(0, n - 1 - 250), cnt = 0;
            double s = 0;
            for (int i = from; i + band < n; i++) {
                if (c[i] <= 0) continue;
                s += Math.abs(c[i + band] / c[i] - 1);
                cnt++;
            }
            // 8.26.0：起点重叠 band 倍（band=4 时每根都算一次），独立样本按 cnt/band 折算。
            // 原实现直接拿 cnt 当独立样本量，λ 被高估 4 倍（63% vs 实际 29%），收缩等于没生效。
            if (cnt < 60) return null;
            int neff = Math.max(1, cnt / Math.max(1, band));
            double raw = (s / cnt) / base;
            double m = 1 + (raw - 1) * (neff / (neff + VOL_SHRINK));
            if (m < VOL_CAP_LO) m = VOL_CAP_LO;
            if (m > VOL_CAP_HI) m = VOL_CAP_HI;
            return new double[]{m, raw, cnt};
        } catch (Throwable ignore) { return null; }
    }

    // ---- 涨跌幅分布（0.01%）：只讲「赚多少 / 亏多少」，和胜率一起才构成期望 ----
    // 样本 254.8 万条 / **557 个交易日 20240805~20261123** / 不复权 / 当日收盘买、T+N 收盘卖 / 毛收益（未扣 0.15% 成本）
    // 8.26.0 更正：以前这里写「1430 个交易日 20210104~20261127」——1430 是 day 日历数组长度，
    // 实际事件样本从 day 869（20240805）起，只覆盖一轮上涨 + 一轮回落。所有全期均值都是这段行情的均值。
    // 7.48.0 复核：按 f（相对当日收盘的未来涨幅）重算，{364,-292,-464,574} 等 12 行逐格一致 ——
    // 说明这张表本来就是收盘口径，旧注释写的「T+1 开盘买」是错的，已改。
    // 每行 = {赢时平均涨幅, 亏时平均跌幅, 10% 分位, 90% 分位}；行序 = 结构档(A/B/C)*4 + 持有期-1
    static final int[][] PAYOFF = {
            {364, -292, -464, 574}, {531, -404, -655, 807}, {653, -496, -814, 972}, {754, -565, -935, 1107},  // A 急涨超跌
            {227, -213, -318, 325}, {330, -298, -453, 475}, {415, -370, -562, 608}, {497, -421, -644, 729},    // B 温和反弹
            {230, -212, -319, 333}, {337, -292, -450, 483}, {418, -357, -554, 602}, {490, -412, -650, 706}};   // C 其余

    // ---- 赢/亏的条件分布（0.01%，毛）：赢了大概赚多少、亏了大概亏多少，给范围而不是一个平均数 ----
    // 样本同 PAYOFF（254.8 万条）；每行 = {赢 P25, 赢 P50, 赢 P75, 亏 P25, 亏 P50, 亏 P75}，行序 = 期-1。
    // 全市场条件分布的形状很稳，档间差异主要在幅度，所以按「本档赢均/全样本赢均」缩放。
    static final int[][] CONDM = {
            {69, 152, 302, -288, -156, -74},
            {98, 218, 437, -400, -214, -100},
            {120, 269, 541, -494, -266, -124},
            {139, 312, 632, -579, -311, -144}};
    static final int[] AVGW = {240, 350, 434, 508};
    static final int[] AVGL = {-218, -300, -368, -424};

    /** 该事件档该期的赢/亏范围（0.01% 毛），band = 1..4 */
    static int[] condRange(String t1, int band) {
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        int bi = band < 1 ? 1 : (band > 4 ? 4 : band);
        int[] p = PAYOFF[gi * 4 + (bi - 1)];
        int[] c = CONDM[bi - 1];
        double kw = p[0] / (double) AVGW[bi - 1];
        double kl = p[1] / (double) AVGL[bi - 1];
        int[] o = new int[6];
        for (int i = 0; i < 3; i++) o[i] = (int) Math.round(c[i] * kw);
        for (int i = 3; i < 6; i++) o[i] = (int) Math.round(c[i] * kl);
        return o;
    }

    /** 涨跌幅分布 {赢均, 亏均, P10, P90}（0.01%）；band = 1..4 */
    static int[] payoff(String t1, int band) {
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        int bi = band < 1 ? 1 : (band > 4 ? 4 : band);
        return PAYOFF[gi * 4 + (bi - 1)];
    }

    // ---- 期间最大浮盈：「能摸到几个点」，和「能留住几个点」是两件事 ----
    // 样本 21.4 万条（320 只活跃票 / 700 个交易日）/ 次日开盘买 / 持有 T+1~T+4 期间最高收盘
    // 7.28.17 细化到 10 档：浮盈 1.20% → 4.32% 严格单调，摸 3% 概率 13% → 51%，前后半段同样单调
    // 但到期净期望几乎不动（+0.02% ~ +0.28%，留存 2~7%）：能摸到 ≠ 能留住
    // 每行 4 期 × {均值, 中位, P90, 摸到 3% 概率×10}，单位 0.01%
    static final int[][] MF = {
            {6, 0, 135, 13, 53, 38, 215, 47, 89, 63, 280, 85, 120, 83, 339, 126},   // 档1
            {6, 0, 174, 29, 65, 45, 272, 82, 111, 75, 354, 135, 151, 100, 426, 184},   // 档2
            {5, 0, 198, 40, 74, 51, 305, 103, 126, 85, 401, 163, 170, 111, 483, 216},   // 档3
            {7, 0, 229, 60, 87, 55, 358, 139, 146, 93, 469, 202, 196, 123, 561, 256},   // 档4
            {4, 0, 248, 70, 94, 63, 395, 163, 160, 106, 515, 232, 215, 139, 615, 291},   // 档5
            {7, 0, 278, 87, 102, 69, 430, 179, 170, 111, 553, 252, 227, 147, 658, 309},   // 档6
            {8, 0, 303, 102, 114, 75, 482, 203, 192, 125, 620, 282, 257, 166, 741, 342},   // 档7
            {12, 4, 345, 125, 131, 90, 543, 242, 217, 147, 695, 327, 288, 194, 832, 389},   // 档8
            {18, 5, 401, 155, 154, 104, 639, 280, 252, 168, 835, 367, 334, 224, 996, 428},   // 档9
            {24, 12, 472, 189, 180, 125, 746, 322, 291, 202, 963, 407, 383, 266, 1139, 467}};   // 档10（倍数封顶 2.0，取 9/10 档均值，避免高估）
    /** 浮盈表组界：波动倍数×100，共 10 档（十分位切分；7.28.17 由 5 档细化，浮盈 1.20%→4.32% 单调） */
    static final int[] MFGB = {52, 65, 76, 88, 100, 115, 134, 159, 185};

    /** 期间最大浮盈 {均值, 中位, P90, 摸 3% 概率×10}，单位 0.01%；vm = 本票波动倍数 */
    static int[] mfOf(double vm, int band) {
        int gi = 0;
        for (int i = 0; i < 9; i++) if (vm * 100 >= MFGB[i]) gi = i + 1;
        int bi = band < 1 ? 1 : (band > 4 ? 4 : band);
        int o = (bi - 1) * 4;
        return new int[]{MF[gi][o], MF[gi][o + 1], MF[gi][o + 2], MF[gi][o + 3]};
    }

    // ---- 涨跌幅位置：冲高回吐 / 超跌反弹（只做两端，中间不加权重）----
    // 21.4 万条实测（次日开盘买、T+4 收盘卖、已扣 0.15%）：
    //   冲高（当日 >7% 或 近 5 日 >10%，占 6.2%）→ 到期 −0.55%，前后半段 −0.66/−0.47 同号
    //   超跌（当日 <−7% 或 近 5 日 <−10%，占 4.5%）→ 到期 +0.49%，前后半段 +0.46/+0.52 同号
    //   其余 → +0.10%；中间 89% 的样本落在 ±0.2pp 内，属噪声，不参与加权
    //   7.28.18 收口：实测效应是 −0.55 / +0.49，但主信号（格档胜率）标准误约 ±1.0pp，
    //   拿同量级的三阶标签去翻转结论等于抛硬币，所以修正一律压到 ±0.30pp。
    static final int AMP_UP = -30, AMP_DN = 20;

    /** 位置 + 市场两项修正的合计上限（0.01%）：修正不许超过主信号误差的一半 */
    static final int ADJ_CAP = 30;

    /** 可做线（0.01%）：8.44.0 起不再决定入选，只决定详情页「可做 / 观察」这一档。
     *  入选只剩一条数值底线「净期望 > 0」，名次交给 net/ATR 与各项扣分。
     *  9.5.2：6% 口径 30 → 66。实测（tools/audit_net_lb.py 分 10 档）表内值与实际到期收益
     *  系统性差 2.2 倍：表内 0.30 档实际只有 +0.05~0.20%，表内 0.67 档才对应 +0.30%。
     *  也就是说 0.30 这条线承诺的收益比实际高一倍多，「可做」两个字名不副实。
     *  取 66（≈0.66%）＝表内值与实际到期唯一对得上的位置（+0.30%，约两倍双边成本）。
     *  严格笔（BID==1）不动：0.50 是 8.22.0 季度等权实测得出（0.50→+0.67%），度量口径不同，不能同比缩放。 */
    static final int ACT_ON = 66;

    /** 8.22.0 门槛分设：walk-forward 季度等权实测（tools/act_scan.py）
     *  严格笔 0.30→+0.52%、0.40→+0.60%、0.50→+0.67%（正季 71%），取 0.50
     *  6% 阈值口径各档季均都在 0 附近波动（0.30→-0.05%、0.50→-0.02%、0.80→-0.01%），
     *  抬门槛不改善，故保持 0.30 不动；且台账 net 上限 +0.78%，设到 0.8 以上名单必为空
     */
    /** 复牌/异常段的降档门槛（原字面量 50，同样进 fp） */
    static final int ACT_ON_BID1 = 50;
    static int actOn() { return BID == 1 ? ACT_ON_BID1 : ACT_ON; }
    static String actOnTxt() { return BID == 1 ? "0.50" : "0.66"; }

    /** 机械止损的 ATR 倍数（8.9.0 锁定）：379 条名单 / 344 可用 / 299 票复校后定为 1.0。
     *  0.8 → 触发 39.0%、被洗 44%；1.2 → 触发 18.9%、保护不足；1.0 → 触发 27.6%，
     *  与旧口径 27.3% 基本重合，同时把旧口径 0.29~6.62 的离散收成固定值。
     *  这是基线锁定值，要改必须走人工标注，自动优化不得回滚。 */
    static final double ATR_STOP_MUL = 1.0;

    // ---- 判定阈值（这几项直接决定"背驰/中枢"怎么认，改数值等于改口径）----
    // Journal.fp() 会把下面每一项都算进参数指纹：只要有人动了数字，fp 立刻变，
    // 复盘时一眼能看出"这一轮的判定和上一轮不是同一套口径"。
    /** 面积缩 ≥25%（后段/前段 < 0.75）且价创新极值 → 认背驰 */
    static final double DIV_STRONG = 0.75;
    /** 面积缩 10%~25%（< 0.90）→ 认弱背驰；再大就不算背驰 */
    static final double DIV_WEAK = 0.90;
    /** 比面积的两段各自跨度下限（根）：低于这个长度，一根柱子的噪声就能翻转结论 */
    static final int DIV_MIN_SPAN = 3;
    /** 中枢基准段数：最近 3 段笔的交集。三买门槛、止损位都用这个数，延伸段只标注不改判定 */
    static final int ZS_SEG = 3;
    /** 日线「已确认中枢」的最小宽度（÷现价）：窄于 1.2% 不画，否则 0.3% 也成一条带子 */
    static final double ZS_WIDTH_MIN = 0.012;


    /** 涨跌幅位置 {当日涨幅, 近5日涨幅（0.01%）, 标签 -1超跌/0正常/+1冲高, 净期望修正（0.01%）}；日线不够返回 null */

    // ---- 状态化选股偏好：HMM 3 状态 × 6 套规则交叉回测（320 票 / 700 天 / T+1 开盘买、T+4 收盘卖、扣 0.15%）----
    // 只收「前后半段同号」的结论，符号相反的一律不用。
    //   状态1 高波：选高波动股 +0.59pp（前 +0.43 / 后 +0.74，胜率 48.8%）｜放量 −0.31pp（前 −0.31 / 后 −0.31）
    //   状态0 中波上行：追动量 −1.06pp（前 −0.84 / 后 −1.27）｜放量 −0.40pp（前 −0.45 / 后 −0.35）｜缩量 +0.14pp（前 +0.27 / 后 +0.00）
    //   状态2 低波：全池 −0.15%，六套规则全为负（最好的低波档也只有 −0.01）→ 宁可空仓
    // 用现有 18 格的波动/动量档近似 HMM 状态，不额外引入模型。
    static final String[] REGIME_TXT = {
            "中波/上行：别追已涨透的（20日 >30%）和放量票，偏好缩量横盘",
            "高波：偏好高波动票（弹性大），避开量比 >2 的放量追高",
            "低波：全池历史 −0.15%，六套规则全负，宁可空仓"};

    /** 当前市场状态档：0 中波上行 / 1 高波 / 2 低波（−1 = 还没取到） */

    /** 近 20 日涨幅（0.01%）；日线不够返回 0 */

    /** 当前状态下这只票的顺逆风 {+1顺风/0中性/−1逆风, 说明}；状态未取到返回 null */

    // ---- 市场格净期望差（0.01%，T+1~T+4）：该格平均毛收益 − 全市场平均毛收益 ----
    // 口径：不复权 254.8 万样本 / 2021-01~2026-11 / 同日开盘买、到期收盘卖 / 已扣 0.15% 成本后的「差」。
    // 质量戳 MKTD = 该格覆盖的独立交易日数（不是样本数）：同一天几千只票高度相关，
    // 有效样本其实是「天数」。天数 < 30 的格一律不用，回落到 9 格（去掉量能维）。
    // 处置：按 n/(n+25) 收缩（n=天数）、前后半段符号相反的再减半、最终封顶 ±1.5pp。
    static final int[][] MKTN = {
            {-11, -10, -12, -7}, {0, 0, 0, 0},            // 跌+低波+量缩/量放
            {-23, -66, -99, -129}, {7, 14, 33, 41},        // 跌+中波+量缩/量放
            {5, 1, 12, 16}, {33, 71, 100, 130},            // 跌+高波+量缩/量放
            {0, 0, 3, 7}, {-3, -5, -10, -13},              // 平+低波+量缩/量放
            {-23, -33, -57, -89}, {-24, -54, -90, -105},   // 平+中波+量缩/量放
            {0, 11, 20, 34}, {-2, -3, -10, -19},           // 平+高波+量缩/量放
            {3, 10, 13, 17}, {14, 32, 53, 65},             // 涨+低波+量缩/量放
            {10, 14, 24, 21}, {-3, -7, -8, -10},           // 涨+中波+量缩/量放
            {9, 3, 5, 20}, {10, 13, 22, 22}};              // 涨+高波+量缩/量放
    static final int[] MKTD = {38, 0, 38, 30, 4, 71, 28, 5, 18, 60, 3, 61, 30, 39, 5, 58, 12, 56};
    static final int[][] MKTN9 = {
            {-11, -10, -12, -7}, {-12, -38, -51, -66}, {33, 68, 100, 129},
            {-1, -3, -2, -1}, {-30, -58, -98, -124}, {-2, 0, -4, -7},
            {12, 34, 51, 64}, {-1, -4, -3, -6}, {10, 12, 20, 23}};
    static final int[] MKTD9 = {38, 68, 75, 33, 78, 64, 69, 63, 68};

    static int[] MKTC = null;
    /** 动量临界时的混合行（null=不用混合） */
    static int[] MKTX = null;

    /** 20 日收益标准差（与回测同口径：r_i = c[i+1]/c[i]-1，取 20 个） */

    /** 预热市场格（后台线程调用；只在内存里缓存，界面线程不碰网络） */
    static void mktWarm() {
        try {
            String s = http("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol=sh000300&scale=240&ma=no&datalen=600",
                    "https://finance.sina.com.cn", "UTF-8");
            JSONArray a = new JSONArray(s);
            int n = a.length();
            if (n < 120) return;
            double[] c = new double[n], v = new double[n];
            for (int i = 0; i < n; i++) {
                c[i] = a.getJSONObject(i).optDouble("close", 0);
                v[i] = a.getJSONObject(i).optDouble("volume", 0);
            }
            double m20 = c[n - 1] / c[n - 21] - 1;
            double m60 = n > 61 && c[n - 61] > 0 ? c[n - 1] / c[n - 61] - 1 : 0;
            double vol = Tech.volOf(c, n - 1);
            int cnt = 0, below = 0;
            for (int k = Math.max(61, n - 250); k < n; k++) {
                double x = Tech.volOf(c, k);
                if (x > 0) { cnt++; if (x < vol) below++; }
            }
            double p = cnt > 0 ? (double) below / cnt : 0.5;
            // 量能：20 日均量在过去 250 个交易日中的分位
            double q = Tech.q20(v, n - 1);
            int qc = 0, qb = 0;
            for (int k = Math.max(61, n - 250); k < n; k++) {
                double x = Tech.q20(v, k);
                if (x > 0) { qc++; if (x < q) qb++; }
            }
            double pq = qc > 0 ? (double) qb / qc : 0.5;
            int tr = m20 < -0.02 ? 0 : (m20 > 0.02 ? 2 : 1);
            int vb = p < 0.33 ? 0 : (p > 0.67 ? 2 : 1);
            int bq = pq < 0.5 ? 0 : 1;
            // 动量临界（1.8%~2.2%）时与「平」格按比例混合，避免格子抖动
            MKTC = new int[]{tr, vb, (int) Math.round(m20 * 10000), (int) Math.round(p * 100), bq, (int) Math.round(pq * 100), (int) Math.round(m60 * 10000)};
            if (Math.abs(m20) > 0.018 && Math.abs(m20) < 0.022) {
                double t = (Math.abs(m20) - 0.018) / 0.004;
                int[] r1 = MKT18[((m20 > 0 ? 2 : 0) * 3 + vb) * 2 + bq];
                int[] r0 = MKT18[(3 + vb) * 2 + bq];
                int[] mix = new int[4];
                for (int k = 0; k < 4; k++) mix[k] = (int) Math.round(t * r1[k] + (1 - t) * r0[k]);
                MKTX = mix;
            } else {
                MKTX = null;
            }
        } catch (Throwable ignore) { }
    }

    /** 20 日均量（v[k-19..k]） */

    /** 市场因子（pp，T+1~T+4）：该状态基准 − 全市场基准，封顶 ±8pp；没取到返回 null */


    /** 市场格净期望差（0.01%，T+1~T+4）；没取到返回 null。18 格覆盖天数不足回落到 9 格。
     *  临界动量（1.8%~2.2%）与「平」格按比例混合，和胜率表同一防抖规则。 */

    /** 市场格净期望差是否用的 18 格（否则说的就是 9 格回落值） */


    /** 取某格的市场基准行（0.1%）。质量门：该格覆盖交易日 < 30 天就与同动量/波动下的另一量能格按天数加权合并，
     *  等于退回 9 格；避免 3~5 天的稀薄格给出 +6pp 这种假信号。 */

    /** 当日市场基准行（0.1%）：动量临界 1.8%~2.2% 时与「平」格按比例混合，格子不抖 */
    static int[] mktRow() {
        int[] st = MKTC;
        if (st == null) return null;
        int vb = st[1], bq = st[4];
        int[] r1 = cellRow(st[0] * 3 + vb, bq);
        double m20 = st[2] / 10000.0;
        if (Math.abs(m20) > 0.018 && Math.abs(m20) < 0.022) {
            double t = (Math.abs(m20) - 0.018) / 0.004;
            int[] rp = cellRow(3 + vb, bq);
            int[] mix = new int[4];
            for (int k = 0; k < 4; k++) mix[k] = (int) Math.round(t * r1[k] + (1 - t) * rp[k]);
            return mix;
        }
        return r1;
    }

    /** 市场格质量说明：18 格 / 9 格回落 + 该格覆盖交易日数 */

    /** 市场一句话：涨+中波（20日 +1.9%，波动 51 分位） */

    /** 个股期望胜率：格档（已按本票五项修正）+ 股性偏差
     *  @return {p%, 股性偏差pp, 该股胜率%(无股性为 -1), 事件数, 下限%, 有效样本, 格档原值%, 五项修正pp, 市场因子pp, 有股性?, 样本天数}
     *  8.19.5 起股性缺失不再返回 null——格档+位置/市场照常出数，只有「本票自身胜率」标为未知 */
    public static double[] predWin(JSONObject o, int band) {
        String key = band == 2 ? "t2w" : (band == 3 ? "t3w" : (band == 4 ? "t4w" : "t1w"));
        int p0i = o.optInt(key);                 // 0.1% 单位（475 = 47.5%）
        try {
            String[] aw = adjWin(o);
            double v = Double.parseDouble(aw[band - 1]);   // 8.19.4 起 adjWin 返回 %
            if (v > 0) p0i = (int) Math.round(v * 10);
        } catch (Throwable ignore) { }
        double p0 = wrPct(p0i);                  // 先换成 %，后面才能和 pp 修正相加
        double raw = wrPct(o.optInt(key));
        double[] ch = stockChar(o.optString("code"), band);
        boolean hasChar = ch != null;
        // 8.19.5：股性取不到 ≠ 胜率算不出。格档(t1w..t4w)+位置/市场不依赖股性，
        // 原来这里整体 return null，页面只剩「胜率 --（股性不足）」。
        if (ch == null) ch = new double[]{0, -1, 0, 0, 0};
        double mk = 0;
        double[] ma = MktEnv.mktAdj();
        if (ma != null && band >= 1 && band <= 4) mk = ma[band - 1];
        double adj2 = ch[0] + mk;      // 股性(±3) + 市场(±8)，合计封顶 ±10pp，避免叠加过猛
        if (adj2 > 10) adj2 = 10;
        if (adj2 < -10) adj2 = -10;
        double p = p0 + adj2;
        if (p < 5) p = 5;
        if (p > 95) p = 95;
        double neff = Math.max(ch[3], 1);
        double low = p - 0.84 * Math.sqrt(Math.max(p, 1) * Math.max(100 - p, 1) / neff);
        return new double[]{p, ch[0], ch[1], ch[2], Math.max(low, 0), neff, p0, p0 - raw, mk,
                hasChar ? 1 : 0, hasChar ? ch[4] : 0};
    }

    /** 综合胜率：格子基线 + 位置/情绪/量能/主力/板块五项修正，返回 [t1,t2,t3,t4,修正合计,修正明细] */
    public static String[] adjWin(JSONObject o) {
        // 8.19.4：表里是 0.1% 单位，先换成 % 再叠加 pp 修正——clampW 的 10~90 是「10%~90%」，
        // 以前拿 475 进去被夹到 90，全池综合胜率一律显示 90%。
        double t1 = o.optInt("t1w") / 10.0, t2 = o.optInt("t2w") / 10.0,
               t3 = o.optInt("t3w") / 10.0, t4 = o.optInt("t4w") / 10.0;
        double price = o.optDouble("price", 0), zd = o.optDouble("zd", 0), zg = o.optDouble("zg", 0);
        int delta = 0;
        StringBuilder why = new StringBuilder();
        int pos = 0;
        if (price > 0 && zd > 0 && zg > zd) {
            if (price < zd) { pos = -8; why.append("已破ZD -8；"); }
            else {
                double r = (price - zd) / (zg - zd);
                if (r < 0.15) { pos = 3; why.append("贴ZD +3；"); }
                else if (r < 0.5) { pos = 1; why.append("中枢下半 +1；"); }
                else if (r > 0.85) { pos = -4; why.append("贴ZG追高 -4；"); }
            }
        }
        int emo = o.optInt("emo", 50);
        int e = emo >= 70 ? -3 : emo >= 45 ? 1 : -2;
        why.append("情绪" + emo + (e > 0 ? " +" : " ") + e + "；");
        // 8.31.0：量比 / 主力 / 板块三项的 pp 加减**在这里停用**——它们已经是「加分五项」的分子，
        // 格子表本身就是按这五项分档算出来的，再叠一遍等于同一变量计两次分（实测会把页面胜率
        // 与格子真值拉开 0.2~0.4pp）。位置、情绪、量价形态三项不在这五项里，保留。
        // 量比方向与主力/板块的原始结论仍然生效，但只通过加分档进表，不再二次修正。
        double vr = o.optDouble("vr", 0);
        int v = 0;
        // 量价形态（缩量涨停次日 65%、超额 +18pp；放量 43%、−5.5pp）——与加分五项不重叠（缩量涨停的 vr<1 拿不到量比分）
        int vpx = vpat(o.optDouble("chgp"), vr);
        int vpd = vpx == 1 ? 10 : (vpx == 3 ? -5 : 0);
        if (vpd != 0) why.append(VPNAME[vpx] + (vpd > 0 ? " +" : " ") + vpd + "；");
        int f = 0;
        int b = 0;
        delta = pos + e + v + f + b + vpd;

        double a1 = Fmt.clampW(t1 + delta), a2 = Fmt.clampW(t2 + Math.round(delta * 0.7f)),
               a3 = Fmt.clampW(t3 + Math.round(delta * 0.5f)), a4 = Fmt.clampW(t4 + Math.round(delta * 0.4f));
        return new String[]{String.valueOf(a1), String.valueOf(a2), String.valueOf(a3), String.valueOf(a4),
                (delta > 0 ? "+" : "") + delta, why.toString()};
    }

    /** 估值分级配色：亏损红、低估绿、合理黄、偏贵橙、高估红 */


    /** 建议持有期：固定 T+4（8.46.9）。
     *  520 万条全样本实测每笔净收益：T+1 −0.009% / T+2 +0.085% / T+3 +0.137% / T+4 +0.259%；
     *  每日 top8 按该窗口期望选票、再按同窗口结算：T+1 +0.014% / T+4 +0.294%。
     *  逐格 argmax 只有 +0.173%——250 日格子噪声吃掉 0.09pp，所以不做逐格选窗，直接锁 T+4。
     *  注：本重载当前仅被 bestHoldTxt 调用、无外部调用，保留以统一口径。 */
    public static int bestHold(JSONObject o) {
        return 4;
    }

    public static String bestHoldTxt(JSONObject o) {
        int k = bestHold(o);
        int b1 = expRaw(o.optString("t1", "C"), o.optInt("bonus"), "T+1");
        int ex = expRaw(o.optString("t1", "C"), o.optInt("bonus"), "T+" + k);
        int dd = ex - b1;
        return "T+" + k + " 最优，比 T+1 多 " + (dd >= 0 ? "+" : "") + Fmt.fmt(dd / 100.0, 2)
                + "pp（修正前口径，只用来选持有期，不当收益预期）";
    }

    /** 综合胜率上下限，单位 %（不是 0.1%） */

    /** 超跌反弹档一句话：只给可执行口径——T+1 开盘买、到期收盘卖、不设止盈止损。没命中返回空串。 */
    public static String hiTxt(JSONObject o) {
        String h = o.optString("hi", "");
        if (h.length() == 0) return "";
        int g = o.optInt("higr");
        int hold = o.optInt("hihold", 3);
        int wr = o.optInt("hiwr"), net = o.optInt("hinet"), n = o.optInt("hin");
        StringBuilder sb = new StringBuilder("事件档 ").append(h).append("（历史归类，不代表今天位置）");
        for (int i = 0; i < g; i++) sb.append("★");
        if (wr > 0) {
            if (h.startsWith("A"))
                sb.append(" ｜2026 至今 54.7% 净+0.08%（含 2024 两波才是 ")
                  .append(Fmt.fmt(wr / 10.0, 1)).append("% 净")
                  .append(Num.pct(net / 100.0)).append("）");
            else
                sb.append(" ｜历史 ").append(Fmt.fmt(wr / 10.0, 1)).append("% 净")
                  .append(Num.pct(net / 100.0));
        }
        if (n > 0) sb.append(" n=").append(n);
        return sb.toString();
    }

    /** 列表卡用的短版：只留买点、卖点、历史胜率三件事。 */
    public static String hiBrief(JSONObject o) {
        String h = o.optString("hi", "");
        if (h.length() == 0) return "";
        int g = o.optInt("higr"), hold = o.optInt("hihold", 3);
        int wr = o.optInt("hiwr"), net = o.optInt("hinet");
        StringBuilder sb = new StringBuilder("超跌反弹 ").append(h);
        for (int i = 0; i < g; i++) sb.append("★");
        sb.append(" ｜T+1 开盘买 · 持").append(hold).append("日 T+").append(hold + 1).append(" 收盘卖 ｜");
        if (wr > 0) sb.append("历史 ").append(Fmt.fmt(wr / 10.0, 1)).append("% 净")
                .append(Num.pct(net / 100.0));
        return sb.toString();
    }

    /** 备用买点说明（早盘没上车时怎么办），没命中返回空串。 */
    public static String hiAltTxt(JSONObject o) {
        if (o.optString("hi", "").length() == 0) return "";
        return "备用买点：早盘没上车，若 14:50 涨幅在 2~5% 且量能没失控，可按尾盘价接"
                + "（胜率比早盘低 0~6pp，D 档不要这样接）；涨幅≥5% 或当日转跌，放弃。别买在收盘后追价。";
    }

    /** 五项全中（过热）提示行；没命中返回空串。数字来自不复权全样本 n=2,173。 */
    public static String heatTxt(JSONObject o) {
        if (o.optInt("heat", 0) == 0) return "";
        return "过热：五项加分全中（资金+纳指+量比+涨幅+板块）。历史同类 2,173 例，次日只有 35.9%（净 −1.87%）、"
                + "持 4 日 41.0%，比基准低 12pp。已按 3 分记，不按 4 分的高胜率看，别追高。";
    }

    /** 第二行：口径与例外说明（详情页用）。 */
    public static String hiNoteTxt(JSONObject o) {
        String h = o.optString("hi", "");
        if (h.length() == 0) return "";
        String s = "口径：不复权重建 5,216 只、2021-01~2026-11、同类事件 40 交易日去重；买入按 T+1 开盘价、卖出按到期收盘价、"
                + "已扣双边 0.15%。回测里回踩挂单只成 68.7%、胜率掉到 64.3%，止盈止损把 A 档从 +5.08% 砍到 +1.02%，"
                + "所以不挂限价、不止盈止损。买点只认 T+1 开盘价；回踩版胜率只有 48%，"
                + "比直接买低，只当错过后的补救，不当主推。";
        if (h.startsWith("A"))
            s += "A 档注意：一半事件挤在 2024 年那两波（同年 78.3%/+8.07%），剔除后只有 62.2%/+1.88、"
                    + "2026 年至今 54.7%/+0.08%，别按 70% 期待。";
        return s;
    }

    public static String[] boardOf(String code) {
        try {
            String u = "https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3"
                    + "&secid=" + secid(code) + "&pn=1&pz=40&po=1&np=1"
                    + "&ut=bd1d9ddb04089700cf9c27f6f7426281";
            String t = http(u, null, "UTF-8");
            int a = t.indexOf('{'), b = t.lastIndexOf('}');
            if (a < 0) return null;
            JSONObject j = new JSONObject(t.substring(a, b + 1));
            JSONObject d = j.optJSONObject("data");
            JSONArray diff = d == null ? null : d.optJSONArray("diff");
            if (diff == null || diff.length() == 0) return null;
            JSONObject f0 = diff.getJSONObject(0);
            return new String[]{f0.optString("f14"), f0.optString("f3")};
        } catch (Exception e) { return null; }
    }

    public static String[] fetchAnn(String code) {
        try {
            String s = http("https://np-anotice-stock.eastmoney.com/api/security/ann?sr=-1&page_size=1&page_index=1"
                    + "&ann_type=A&client_source=web&stock_list=" + code, "https://data.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            if (d == null) return null;
            JSONArray l = d.optJSONArray("list");
            if (l == null || l.length() == 0) return null;
            JSONObject o = l.optJSONObject(0);
            String dt = o.optString("notice_date", "");
            if (dt.length() >= 10) dt = dt.substring(0, 10);
            return new String[]{o.optString("title", ""), dt};
        } catch (Exception e) { return null; }
    }

    /** 11.7.4：近 N 日公告清单，返回 {{日期 yyyy-MM-dd, 标题},...}（板块页聚合用；失败返回 null，不拿空当无） */
    static final java.util.HashMap<String, java.util.List<String[]>> ANN_CACHE = new java.util.HashMap<String, java.util.List<String[]>>();

    public static java.util.List<String[]> annList(Context c, String code, int days) {
        String key = code + "@" + days;
        synchronized (ANN_CACHE) {
            if (ANN_CACHE.containsKey(key)) return ANN_CACHE.get(key);
        }
        java.util.List<String[]> out = null;
        try {
            String s = http("https://np-anotice-stock.eastmoney.com/api/security/ann?sr=-1&page_size=30&page_index=1"
                    + "&ann_type=A&client_source=web&stock_list=" + code, "https://data.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            JSONArray l = d == null ? null : d.optJSONArray("list");
            if (l == null) return null;
            // 11.7.7：口径改成「近 days 个交易日」——周末不计数，否则周一早上会把上周五的公告漏掉。
            // 日期比较也不用 SimpleDateFormat 解析 notice_date（东财返回的是「2026-12-05 00:00:00」这种
            // 空格分隔格式，按 ISO 的 'T' 解析会全部失败、被当成过期静默丢掉——11.7.6 就是这么空白的）。
            java.util.Calendar cut = java.util.Calendar.getInstance();
            int cnt = 0;
            while (cnt < days) {
                cut.add(java.util.Calendar.DAY_OF_MONTH, -1);
                int dow = cut.get(java.util.Calendar.DAY_OF_WEEK);
                if (dow != java.util.Calendar.SATURDAY && dow != java.util.Calendar.SUNDAY) cnt++;
            }
            String cutoff = new java.text.SimpleDateFormat("yyyyMMdd").format(cut.getTime());
            out = new java.util.ArrayList<String[]>();
            int rows = 0;
            for (int i = 0; i < l.length(); i++) {
                JSONObject o = l.optJSONObject(i);
                if (o == null) continue;
                rows++;
                String raw = o.optString("notice_date", "").trim();
                if (raw.length() < 10) continue;
                String day = raw.substring(0, 10);                  // 2026-12-05
                String d8 = day.replace("-", "");
                if (d8.length() != 8 || d8.compareTo(cutoff) < 0) continue;
                String t = o.optString("title", "").trim();
                if (t.isEmpty()) continue;
                out.add(new String[]{day, t, o.optString("art_code", "")});   // 11.7.8：第三位带 art_code，页面用它拼原文链接
            }
            // 接口给了数据却一条都认不出来：当作取数异常，不冒充「没有公告」
            if (out.isEmpty() && rows > 0) out = null;
        } catch (Throwable t) { out = null; }
        synchronized (ANN_CACHE) { ANN_CACHE.put(key, out); }
        return out;
    }

    /** 11.7.9：公告正文（东财 content 接口，notice_content 本身是纯文本）。失败返回 null，页面说失败不说空 */
    static final java.util.HashMap<String, String> ANN_BODY = new java.util.HashMap<String, String>();

    public static String annBody(Context c, String art) {
        if (art == null || art.length() < 6) return null;
        synchronized (ANN_BODY) {
            if (ANN_BODY.containsKey(art)) return ANN_BODY.get(art);
        }
        // T-108：公告正文落盘。正文是不变的历史文件（art_code 唯一），
        // 却原来每轮每票都要重取一次——`ann` 段 700ms 全是它。
        // 这里按 art 缓存 7 天：重取清单照旧（清单会变），正文不再重打。
        String cached = diskGet("annbody", art, 7L * 24 * 3600 * 1000);
        if (cached != null && cached.trim().length() > 0) {
            synchronized (ANN_BODY) { ANN_BODY.put(art, cached); }
            return cached;
        }
        String out = null;
        try {
            String s = http("https://np-cnotice-stock.eastmoney.com/api/content/ann?art_code=" + art
                    + "&client_source=web&page_index=1", "https://data.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            if (d != null) {
                String t = d.optString("notice_content", "");
                if (t != null && !t.trim().isEmpty()) {
                    t = t.replace("\u00a0", " ").replace("\r", "");
                    t = t.replaceAll("[ \\t]{3,}", "\n");     // 正文用大段空格排版，压成换行更好读
                    t = t.replaceAll("\\n[ \\t]*\\n+", "\n");
                    t = t.trim();
                    if (t.length() > 6000) t = t.substring(0, 6000) + "\n\n（正文过长已截断，完整内容点「原文网页」）";
                    out = t;
                }
            }
        } catch (Throwable t) { out = null; }
        synchronized (ANN_BODY) { ANN_BODY.put(art, out); }
        if (out != null && out.length() > 40) diskPut("annbody", art, out);
        return out;
    }

    /** 风险向关键词（只做字面匹配并标 ⚠，不判断利空利好的幅度） */
    static final String[] ANN_RISK = {"减持", "立案", "问询", "处罚", "诉讼", "冻结", "质押", "退市",
            "终止", "下修", "减值", "预亏", "预减", "违规", "异常波动", "风险提示"};

    public static boolean annRisk(String t) {
        if (t == null) return false;
        for (int i = 0; i < ANN_RISK.length; i++) if (t.indexOf(ANN_RISK[i]) >= 0) return true;
        return false;
    }

    /** 从腾讯行情取名称（新增股票用） */
    /** 按代码/名称/拼音搜索 A 股，返回 {{code,name},...}（东财 suggest） */
    public static List<String[]> search(String q) {
        List<String[]> out = new ArrayList<String[]>();
        // 主源：腾讯 smartbox（稳定、支持中文与拼音，返回的 unicode 转义用 JSON 解开）
        try {
            String u = "https://smartbox.gtimg.cn/s3/?q=" + java.net.URLEncoder.encode(q, "UTF-8") + "&t=all";
            String t = http(u, "https://stockapp.finance.qq.com/", "GBK");
            int a = t.indexOf('"'), b = t.lastIndexOf('"');
            if (a > 0 && b > a) {
                String body = t.substring(a + 1, b);
                JSONObject jo = new JSONObject("{\"v\":\"" + body + "\"}");
                String v = jo.optString("v", "");
                for (String part : v.split("\\^")) {
                    String[] f = part.split("~");
                    if (f.length < 3) continue;
                    if (!f[0].equals("sh") && !f[0].equals("sz")) continue;   // 只留 A 股主板/创业板
                    if (!f[1].matches("\\d{6}")) continue;
                    out.add(new String[]{f[1], f[2]});
                }
            }
            if (!out.isEmpty()) return out;
        } catch (Exception ignore) { }
        // 备用：东财 suggest（偶尔被 jsonp 包裹，先剥壳）
        try {
            String u = "https://searchapi.eastmoney.com/api/suggest/get?input="
                    + java.net.URLEncoder.encode(q, "UTF-8")
                    + "&type=14&token=D43BF722C8E33BDC906FB84D85E326E8&count=8";
            String t = http(u, "https://quote.eastmoney.com/", "UTF-8");
            int a2 = t.indexOf('{'), b2 = t.lastIndexOf('}');
            if (a2 > 0 && b2 > a2) t = t.substring(a2, b2 + 1);
            JSONObject j = new JSONObject(t);
            JSONObject tb = j.optJSONObject("QuotationCodeTable");
            JSONArray d = tb == null ? null : tb.optJSONArray("Data");
            if (d == null) return out;
            for (int i = 0; i < d.length(); i++) {
                JSONObject o = d.getJSONObject(i);
                String code = o.optString("Code", "");
                String name = o.optString("Name", "");
                String cls = o.optString("Classify", "");
                if (!code.matches("\\d{6}") || name.isEmpty()) continue;
                if (!cls.contains("AStock") && !cls.contains("Index")) continue;
                out.add(new String[]{code, name});
            }
        } catch (Exception ignore) { }
        return out;
    }

    public static String fetchName(String code) {
        try {
            String t = http("https://qt.gtimg.cn/q=" + mkt(code) + code, null, "GBK");
            int eq = t.indexOf('=');
            if (eq < 0) return "";
            String[] f = t.substring(eq + 1).replace("\"", "").split("~");
            return f.length > 2 ? f[1] : "";
        } catch (Exception ignore) { return ""; }
    }



    /** 单票轻量取数：只取行情 + 日线结构（不跑 30/60 分、资金、板块），1~2 秒出数。
     *  给观察区/搜索点开的票用——不在主池也能看到中枢、买点、胜率。 */
    public static void quickOne(Context ctx, String code) throws Exception {
        String qt = http("https://qt.gtimg.cn/q=" + mkt(code) + code, null, "GBK");
        JSONObject oj = null;
        for (String line : qt.split(";")) {
            line = line.trim();
            if (!line.startsWith("v_")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String[] f = line.substring(eq + 1).replace("\"", "").split("~");
            if (f.length < 40) continue;
            Row r = new Row();
            r.code = code;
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
        if (Store.find(ctx, code) == null) oj.put("tmp", 1);   // 池外的票：算完只给详情页看，不进列表
        rows.put(oj);
        JSONObject nc = new JSONObject();
        nc.put("rows", rows);
        Store.setCache(ctx, nc.toString());
    }

    static void fill(Row r, String[] f) {
        if (f == null) throw new RuntimeException("无行情");
        r.name = f[1];
        r.price = Fmt.num(f[3]);
        r.prev = Fmt.num(f[4]);
        r.chgp = Fmt.num(f[32]);
        r.high = Fmt.num(f[33]);
        r.low = Fmt.num(f[34]);
        r.amt = Fmt.num(f[37]) / 10000.0; // 万元 -> 亿元
        // 11.4.1：今日累计成交量（手 → 股）。均价的分母、同刻比的分子都要它，
        // 以前只取额不取量，均价只能去日线里凑，日线又常常没有今天这一根。
        r.volT = f.length > 36 ? Fmt.num(f[36]) * 100.0 : 0;
        // 11.6.5：快照属于哪个交易日——腾讯 f30「yyyyMMddHHmmss」。非交易日/盘前，快照就是上一个
        // 交易日那一笔，靠它才能把「收 T / 前 T-1」和「今 / 昨」分开；不许用本机日期顶替。
        r.qDay = "";
        try {
            if (f.length > 30) {
                String ts = f[30] == null ? "" : f[30].trim().replace("-", "");
                if (ts.length() >= 8) r.qDay = ts.substring(0, 8);
            }
        } catch (Throwable ignore) { }
        r.turn = Fmt.num(f[38]);
        r.pe = f.length > 39 ? Fmt.num(f[39]) : 0;      // 市盈率TTM（腾讯第40位）
        r.mcap = f.length > 45 ? Fmt.num(f[45]) : 0;    // 总市值(亿)
        r.pb = f.length > 46 ? Fmt.num(f[46]) : 0;      // 市净率
    }

    static double[] closes;

    static void kline(Row r) throws Exception {
        Object[] ck = KCACHE.get(r.code);
        if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 120000) {
            useKline(r, (double[]) ck[1], (double[]) ck[2], (double[]) ck[3], (double[]) ck[4], (String[]) ck[5]);
            if (ck.length > 7) vwapCalc(r, (double[]) ck[7], (double[]) ck[4], (String[]) ck[5]);
            return;
        }
        String url = "https://d.10jqka.com.cn/v6/line/hs_" + r.code + "/01/last.js";
        String t = http(url, "https://stockpage.10jqka.com.cn/", "UTF-8");
        int a = t.indexOf('{'), b = t.lastIndexOf('}');
        if (a < 0 || b <= a) throw new RuntimeException("日线空");
        JSONObject j = new JSONObject(t.substring(a, b + 1));
        String data = j.optString("data", "");
        if (data.isEmpty()) throw new RuntimeException("日线空");
        String[] lines = data.split(";");
        int n = lines.length;
        double[] h = new double[n], l = new double[n], c = new double[n], o = new double[n], v = new double[n], am = new double[n];
        String[] ds = new String[n];
        int m = 0;
        for (String ln : lines) {
            String[] p = ln.split(",");
            if (p.length < 6) continue;
            try {
                o[m] = Double.parseDouble(p[1]);
                h[m] = Double.parseDouble(p[2]);
                l[m] = Double.parseDouble(p[3]);
                c[m] = Double.parseDouble(p[4]);
                v[m] = Double.parseDouble(p[5]);
                am[m] = p.length > 6 ? Double.parseDouble(p[6]) : 0;
                ds[m] = p[0];
                m++;
            } catch (Exception ignore) { }
        }
        if (m < 30) throw new RuntimeException("日线不足");
        double[] hh = new double[m], ll = new double[m], cc = new double[m], aa = new double[m];
        double[] oo = new double[m];
        String[] dd = new String[m];
        System.arraycopy(h, 0, hh, 0, m);
        System.arraycopy(l, 0, ll, 0, m);
        System.arraycopy(c, 0, cc, 0, m);
        System.arraycopy(o, 0, oo, 0, m);      // 8.9.34：开盘价也留一份，画日 K 蜡烛要用（以前解析完就丢掉，只能拿前收近似）
        System.arraycopy(am, 0, aa, 0, m);
        System.arraycopy(ds, 0, dd, 0, m);
        double[] vv = new double[m];
        System.arraycopy(v, 0, vv, 0, m);
        KCACHE.put(r.code, new Object[]{System.currentTimeMillis(), hh, ll, cc, aa, dd, oo, vv});
        vwapCalc(r, vv, aa, dd);          // 10.7.14：先算均价，calcKline 里不再依赖 30 分 K
        calcKline(r, hh, ll, cc, aa, dd);
    }

    /** 11.4.1：这一根是不是「今天」。
     *  为什么需要：同花顺 last.js 盘中**不含当天**（2026-12-04 09:39 实测末根仍是 20261203），
     *  旧代码把 m-1 一律当今天、m-2 当昨天，于是今额=昨额、昨额=前昨额、今均价=昨均价，
     *  盘中的「今/昨」全部错位一天。所有按日线取今昨的地方都必须先过这一关。 */
    static boolean dayIsToday(String s) {
        try {
            if (s == null) return false;
            String d = s.trim().replace("-", "");
            if (d.length() < 8) return false;
            String now = Fmt.now().substring(0, 10).replace("-", "");
            return d.substring(0, 8).equals(now);
        } catch (Throwable t) { return false; }
    }

    static boolean lastIsToday(String[] ds, int m) {
        return m >= 1 && ds != null && ds.length >= m && dayIsToday(ds[m - 1]);
    }

    /**
     * 11.6.5：日线末根是否就是「行情快照所属那一天」。
     *
     * 旧判据只问「末根是不是今天」：非交易日必然为否，于是分子用快照额（其实是 T 日）、
     * 分母用日线末根（也是 T 日）——同一天相除，量比恒 1.00×、今昨数字一模一样。
     * 改成问「末根 == 快照日」：周末末根 12-04、快照也是 12-04，就把它当「今天」，
     * 「昨天」自然落到 12-03，较昨与均价回到真实比值。
     * 快照日缺失（旧缓存/接口没给 f30）时退回旧判据，行为不变。
     */
    static boolean lastIsQuoteDay(Row r, String[] ds, int m) {
        if (m < 1 || ds == null || ds.length < m) return false;
        String q = (r == null || r.qDay == null) ? "" : r.qDay.trim().replace("-", "");
        if (q.length() < 8) return lastIsToday(ds, m);
        String d = ds[m - 1] == null ? "" : ds[m - 1].trim().replace("-", "");
        return d.length() >= 8 && d.substring(0, 8).equals(q.substring(0, 8));
    }

    /** 11.6.5：这份行情是不是「今天的」（非交易日/盘前为否）。页面文案按它切「今/昨」与「收/前」 */
    static boolean quoteIsToday(Row r) {
        String q = (r == null || r.qDay == null) ? "" : r.qDay.trim();
        if (q.length() < 8) return true;          // 没有快照日：不改变原有显示
        return q.substring(0, 8).equals(todayYmd());
    }

    /** 10.7.14：均价取真值。日线每根都带「成交额(元)」和「成交量(股)」，两者一除就是当日 VWAP，
     *  精度不需要近似（600519 20261202：58.98亿 / 3,982,832股 = 1480.74，收盘 1481.78，对得上）。
     *  11.4.1 修正：日线末根不是今天时，昨天要往后退一根；今天的均价改用实时额÷实时量
     *  （腾讯同一条记录里的两个字段，时点一致，不会出现「今天的额除昨天的量」这种怪数）。 */
    static void vwapCalc(Row r, double[] v, double[] am, String[] ds) {
        try {
            if (v == null || am == null) return;
            int m = Math.min(v.length, am.length);
            if (m < 1) return;
            int shift = lastIsQuoteDay(r, ds, m) ? 0 : 1;   // 11.6.5：末根==快照日（非交易日即 T 日）就当今天
            // 11.6.6：日线两日量对——非交易日唯一站得住的口径。
            // shift=0：末根就是 T（周末/盘后），T-1 是 m-2；shift=1：末根还停在 T-1，T 量取快照。
            // 单位都是股（同花顺日线第 6 列实测为股，与腾讯 f36×100 同级），不做任何折算。
            try {
                double qT = shift == 0 ? v[m - 1] : r.volT;
                double qP = shift == 0 ? (m >= 2 ? v[m - 2] : 0) : v[m - 1];
                if (qT > 0 && qP > 0) {
                    r.volP = qP;
                    double rr = qT / qP;
                    if (rr > 0 && rr < 100) r.volrD = Tech.round2(rr);
                }
            } catch (Throwable ignore) { }
            // 11.5.1：昨天那一根 = m-2（末根是今天）或 m-1（末根是昨天）。
            // 旧写法 m-1-shift 两种情况都少一天：盘中止损/均价一直拿「前天」当昨天。
            int y = m - 2 + shift;
            if (y >= 0 && y < v.length && v[y] > 0 && am[y] > 0) r.vwapP = Tech.round2(am[y] / v[y]);
            // 今日：实时优先（自洽）；实时缺了且日线确实有今天这根，才退回日线
            if (r.amt > 0 && r.volT > 0) r.vwapT = Tech.round2(r.amt * 1e8 / r.volT);
            else if (shift == 0 && v[m - 1] > 0 && am[m - 1] > 0) r.vwapT = Tech.round2(am[m - 1] / v[m - 1]);
        } catch (Throwable ignore) { }
    }

    static void useKline(Row r, double[] h, double[] l, double[] c, double[] am, String[] ds) {
        try { calcKline(r, h, l, c, am, ds); } catch (Exception ignore) { }
    }

    static void calcKline(Row r, double[] h, double[] l, double[] c, double[] am, String[] ds) {
        int m = h.length;
        // 8.20.0（P0-1 前视偏差）：不再把「当日未收盘的 K」补进结构序列。
        // 旧逻辑盘中把实时高低/最新价写进末根（或追加一根），于是笔的端点、中枢 ZG/ZD、
        // 买点、失效位全天随分钟跳动；同一只票 11:32 是「三买」、15:05 收盘后可能变成「无」，
        // 回测也因此系统性偏乐观且不可复现。现在结构统一锚在「最后一根已收盘日 K」，
        // 当日实时价只进位置修正、到价提醒与展示，不参与切笔。
        r.sbase = ds[m - 1] == null ? "" : ds[m - 1].trim();
        PROV = provNow();
        closes = new double[m];
        System.arraycopy(c, 0, closes, 0, m);
        r.ma5 = Tech.ma(closes, 5);
        r.ma10 = Tech.ma(closes, 10);
        r.ma20 = Tech.ma(closes, 20);
        // π 先验的「位置」维：取最近 60 根的极值，与 tools/label_build_full.py 同口径。
        // 注意（9.7.3）：日线序列盘中不含当日这一根（8.20.0），所以盘中这里实际是「上一收盘为止的 60 根」——
        // 训练侧是收盘后含当日，两者在收盘时刻重合，盘中只是同一公式的延续，不会因当日极值来回跳。
        try {
            if (m >= 60) {
                double mn60 = Double.MAX_VALUE, mx60 = -Double.MAX_VALUE;
                for (int i = m - 60; i < m; i++) {
                    if (l[i] < mn60) mn60 = l[i];
                    if (h[i] > mx60) mx60 = h[i];
                }
                r.pos60 = mx60 > mn60 ? (c[m - 1] - mn60) / (mx60 - mn60) : -1;
            }
        } catch (Throwable ignore) { }

        // —— 超跌反弹档（口径见 tools/wrhi.json：不复权重建样本，事件按 40 交易日去重）——
        // 只承诺 T+2~T+4：T+1 的溢价约七成来自急跌反弹窗口，剔除后回落到基准附近，不能当承诺。
        try {
            double chg1 = r.chgp;
            if (chg1 == 0 && m >= 2 && closes[m - 2] > 0) chg1 = (closes[m - 1] / closes[m - 2] - 1) * 100;
            if (m >= 21 && r.ma20 > 0) {
                double s1 = 0, s2 = 0;
                for (int i = m - 20; i < m; i++) {
                    double cc = (i > 0 && closes[i - 1] > 0) ? (closes[i] / closes[i - 1] - 1) * 100 : 0;
                    s1 += cc; s2 += cc * cc;
                }
                double mu = s1 / 20, sd = Math.sqrt(Math.max(s2 / 20 - mu * mu, 0));
                r.vol20 = Tech.round2(sd);
                double bias = (closes[m - 1] / r.ma20 - 1) * 100;
                double vr = r.volr > 0 ? r.volr : 1;
                int k = 0;
                if (bias < -8 && vr > 0.8 && vr <= 1.5) {
                    if (chg1 > 6 && sd > 3.5) k = 1;
                    else if (chg1 > 3 && chg1 <= 6 && sd > 3.5) k = 2;
                    else if (chg1 <= -3 && sd < 1.5) k = 3;
                    else if (chg1 > 6 && sd > 2.5 && sd <= 3.5) k = 4;
                }
                if (k > 0) {
                    r.hi = HI_TAG[k]; r.hiwr = HI_WR[k]; r.hinet = HI_NET[k]; r.higr = HI_STAR[k];
                    r.hihold = HI_HOLD[k]; r.hin = HI_N[k];
                }
            }
        } catch (Exception ignore) { }

        // MACD
        double[] ema12 = Tech.ema(closes, 12), ema26 = Tech.ema(closes, 26);
        double[] dif = new double[m], dea = new double[m], hist = new double[m];
        for (int i = 0; i < m; i++) dif[i] = ema12[i] - ema26[i];
        dea = Tech.emaArr(dif, 9);
        for (int i = 0; i < m; i++) hist[i] = (dif[i] - dea[i]) * 2;
        r.dif = Tech.round2(dif[m - 1]);
        r.hist = Tech.round2(hist[m - 1]);
        r.histPrev = Tech.round2(hist[m - 2]);

        // 量能真伪：今日成交额 / 前 20 日中位额
        // 8.26.0：原用前 5 日均额 —— 5 个点的均值遇一字板、停牌、长假必失真，且对单日异常无抵抗。
        // 中位数向下更稳，同一只票的 volr 会整体略升（约 +1~3%），放量/缩量判定阈值未动。
        // 11.4.1：日线没有今天时，“今日额”取实时额 r.amt；中位样本仍是 m-21..m-2（不含 m-1，
        // 因为 m-1 就是昨天，不能既当分子又进分母）。
        int dshift = lastIsQuoteDay(r, ds, m) ? 0 : 1;   // 11.6.5：同上，避免非交易日今昨同源
        // 11.5.1：两个下标必须分开写清楚，混着用就会整体错一天。
        //   last = 末根；yIdx = 昨天；今天那根只在 dshift==0 时存在（= last）。
        int last = m - 1;
        int yIdx = m - 2 + dshift;
        // 单位：r.amt 是亿元（fill 里 f[37] 万元 /1e4），am[] 是元（日线第 7 列）。
        // 11.4.1 在这里把两者直接相除，量能倍数额外小了 1e8 倍——这就是「量能一格不动/归零」的来源。
        double todayAmt = (dshift == 1) ? r.amt * 1e8 : (last >= 0 ? am[last] : 0);
        java.util.ArrayList<Double> histA = new java.util.ArrayList<Double>();
        for (int i = Math.max(0, yIdx - 20); i < yIdx; i++) if (am[i] > 0) histA.add(am[i]);
        if (!histA.isEmpty() && todayAmt > 0) {
            java.util.Collections.sort(histA);
            int sz = histA.size();
            double medA = (sz % 2 == 1) ? histA.get(sz / 2)
                    : (histA.get(sz / 2 - 1) + histA.get(sz / 2)) / 2.0;
            if (medA > 0) r.volr = Tech.round2(todayAmt / medA);
        }
        // 10.7.15：同刻校准。volr 的分母是「前20日中位【全天】额」，盘中分子只走了一部分，
        // 于是上午永远显示"缩量"（9:45 时 0.3× 是正常的，不是缩量）。按已开盘分钟折算分母，
        // 与各家软件"量比"同一思路：分母 = 中位额 ÷ 全天分钟 × 已走分钟
        {
            int emv = tradeMin(Fmt.now());
            if (r.volr > 0 && emv >= 5 && emv < 240) r.volrT = Tech.round2(r.volr * 240.0 / emv);
            else r.volrT = r.volr;
        }

        // 10.5.0：较昨日。volr 是「较20日中位」，和「较昨」是两回事——昨天缩成地量，较昨能 2.5× 而较中位只 0.9×
        // 11.4.1：分子一律是「今天」（日线没有今天时为实时额），分母是「昨天」（yIdx 那根）。
        // 旧写法 am[m-1]/am[m-2] 在没有今天的日线里算出来是「昨/前昨」，正是池行两个数都像全天量的来源。
        {
            double todayAmt2 = (dshift == 1) ? r.amt : (last >= 0 ? am[last] / 1e8 : 0);
            double prevAmt = (yIdx >= 0 && am[yIdx] > 0) ? am[yIdx] / 1e8 : 0;
            boolean ok = prevAmt > 0 && prevAmt < 5000;
            if (ok && todayAmt2 > 0) {                   // 量级自检：与今天不该差 100 倍以上
                double q = prevAmt / todayAmt2;
                if (q < 0.01 || q > 100) ok = false;
            }
            if (ok) r.amtP = Tech.round2(prevAmt);
            if (todayAmt2 > 0 && prevAmt > 0) {
                r.volr1 = Tech.round2(todayAmt2 / prevAmt);
            } else if (r.amtP <= 0 && r.amt > 0 && yIdx >= 1 && am[yIdx] > 0) {
                // 兜底：按「今日额 ÷ 较昨倍数」折
                r.amtP = Tech.round2(r.amt / (am[yIdx] / am[yIdx - 1]));
            }
        }

        // 周线趋势（按自然周聚合收盘）
        java.util.LinkedHashMap<String, Double> wk = new java.util.LinkedHashMap<String, Double>();
        for (int i = 0; i < m; i++) {
            if (ds[i] == null || ds[i].length() < 8) continue;
            String key = ds[i].substring(0, 6);
            wk.put(key, c[i]);
        }
        double[] wc = new double[wk.size()];
        int wi = 0;
        for (Double dv : wk.values()) wc[wi++] = dv;
        if (wc.length >= 21) {
            double m20 = 0, p20 = 0;
            for (int i = wc.length - 20; i < wc.length; i++) m20 += wc[i];
            m20 /= 20;
            for (int i = wc.length - 21; i < wc.length - 1; i++) p20 += wc[i];
            p20 /= 20;
            boolean up = m20 > p20;
            if (r.price > m20 && up) r.wt = "周线多头";
            else if (r.price < m20 && !up) r.wt = "周线空头";
            else r.wt = "周线震荡";
            r.ma20w = Tech.round2(m20);
        }

        // 切笔：跟当前口径走（8.11.0 前写死 6% zigzag）
        List<double[]> pts = biPts(h, l);
        r.npts = pts.size();
        // 9.9.0：顶点序列落盘。图上要画的笔原来只存了一个数量，谁也还原不出来
        StringBuilder bp = new StringBuilder();
        for (int i = Math.max(0, pts.size() - 12); i < pts.size(); i++) {
            double[] q = pts.get(i);
            if (bp.length() > 0) bp.append(';');
            bp.append((int) q[0]).append('|').append((int) q[1]).append('|').append(Tech.round2(q[2]));
        }
        r.bps = bp.toString();
        if (!pts.isEmpty()) {
            double[] lastPt = pts.get(pts.size() - 1);
            r.dir = lastPt[1] == 1 ? "向下笔" : "向上笔";
            r.biLastPx = lastPt[2];
            r.biLastK = lastPt[1] == 1 ? 1 : -1;
            java.util.ArrayList<Double> lo = new java.util.ArrayList<Double>();
            for (double[] q : pts) if (q[1] != 1 && q[2] > 0) lo.add(q[2]);
            java.util.Collections.sort(lo);
            r.biLows = new double[lo.size()];
            for (int i = 0; i < lo.size(); i++) r.biLows[i] = lo.get(i);
        }
        double zg = 0, zd = 0;
        boolean extend = false;
        if (pts.size() >= 4) {
            double[] p0 = pts.get(pts.size() - 4), p1 = pts.get(pts.size() - 3),
                     p2 = pts.get(pts.size() - 2), p3 = pts.get(pts.size() - 1);
            double[] seg0 = {Math.min(p0[2], p1[2]), Math.max(p0[2], p1[2])};
            double[] seg1 = {Math.min(p1[2], p2[2]), Math.max(p1[2], p2[2])};
            double[] seg2 = {Math.min(p2[2], p3[2]), Math.max(p2[2], p3[2])};
            zd = Math.max(seg0[0], Math.max(seg1[0], seg2[0]));
            zg = Math.min(seg0[1], Math.min(seg1[1], seg2[1]));
            extend = zg <= zd;
            // 9.5.8（P1-6）：中枢延伸段数——从尾部往前，段的高低点都还在 [ZD,ZG] 内就计入。
            // 只标不改判定：三买门槛、止损位一律仍用最近 3 段。实测 796 只：
            // 3 段 92.6% / 4~6 段 3.5% / ≥9 段 0 只——6% 的笔一旦离开中枢就断，
            // 「把延伸很久的中枢当成刚形成」这条担心在本参数下基本不成立，所以不做「升级」。
            int zsN = ZS_SEG;
            if (!extend) {
                for (int k = pts.size() - 5; k >= 0; k--) {
                    double a0 = pts.get(k)[2], b0 = pts.get(k + 1)[2];
                    double lo0 = Math.min(a0, b0), hi0 = Math.max(a0, b0);
                    if (lo0 >= zd - 1e-9 && hi0 <= zg + 1e-9) zsN++; else break;
                }
            }
            r.zsN = extend ? 0 : zsN;
            r.zs = String.format("ZG %.2f / ZD %.2f%s%s", zg, zd,
                    extend ? " 笔延伸" : "", zsN > ZS_SEG ? "，延伸" + zsN + "段" : "");
            r.zg = Tech.round2(zg);
            r.zd = Tech.round2(zd);
        }
        // 8.19.4：日线中枢补「已确认」一档，与周线 weekZS 同一套口径（主=只用走完的笔，延展=含进行中那一点）。
        // 为什么必须分开：zigzag 的最后一个端点是当前极值、还没被反向走势确认，用它算边界会随价格漂——
        // 周线实测东方日升差 76%，日线这页也一样，用户看到的就是「中枢数字天天变」。
        // 另外补 1.2% 宽度门限（60/30 分早就有，日线一直没有，窄到 0.3% 也会画一条带子）。
        if (pts.size() >= 5) {
            double[] c0 = pts.get(pts.size() - 5), c1 = pts.get(pts.size() - 4),
                     c2 = pts.get(pts.size() - 3), c3 = pts.get(pts.size() - 2);
            double zdC = Math.max(Math.min(c0[2], c1[2]), Math.max(Math.min(c1[2], c2[2]), Math.min(c2[2], c3[2])));
            double zgC = Math.min(Math.max(c0[2], c1[2]), Math.min(Math.max(c1[2], c2[2]), Math.max(c2[2], c3[2])));
            if (zgC > zdC && r.price > 0 && (zgC - zdC) / r.price >= ZS_WIDTH_MIN) {
                r.zgC = Tech.round2(zgC);
                r.zdC = Tech.round2(zdC);
            }
        }

        failLevel(r);   // 8.19.4：失效位（最近下方笔低点）先算，止损位才有得参考

        // ATR20 + 止损位（v8.8.0 C 档）：结构位只在 0.5~1.5 ATR 区间内采用，落在装饰区就回落 1.0 ATR
        // 理由：2.0 ATR 以上的止损位回测 18 个买点 0 触发，等于没设；1.0 ATR 触发 33%、亏 6%，是可用档
        try {
            // 8.26.0：改成 Wilder RMA(20)（ATR 的原始定义）。原为 20 根 TR 算术平均，
            // 窗口每滚一根就有一进一出、各影响 1/20=5%，止损位会随之上下跳；
            // RMA 是递推式，新旧样本按 19:1 衰减，不会因为丢一根极值就跳掉 5%。
            int fromA = Math.max(1, m - 90);
            double atrA = 0, seedA = 0; int seenA = 0;
            for (int i = fromA; i < m; i++) {
                double tr = Math.max(h[i] - l[i], Math.max(Math.abs(h[i] - c[i - 1]), Math.abs(l[i] - c[i - 1])));
                if (seenA < 20) {
                    seedA += tr; seenA++;
                    if (seenA == 20) atrA = seedA / 20;
                } else {
                    atrA = (atrA * 19 + tr) / 20;
                }
            }
            if (atrA <= 0 && seenA > 0) atrA = seedA / seenA;   // 不足 20 根 TR 时退化为可用均值
            if (atrA > 0) r.atr = Tech.round2(atrA);
        } catch (Exception ignore) { }
        double pxSt = r.price > 0 ? r.price : (m > 0 ? c[m - 1] : 0);
        if (r.atr > 0 && pxSt > 0) {
            // 8.19.4：结构位改笔低点（原用中枢下沿，可能落在失效位上方）
            double sPx = r.failPx > 0 ? r.failPx : (r.zd > 0 ? r.zd : 0);
            double vPx = pxSt - ATR_STOP_MUL * r.atr;
            double dS = sPx > 0 ? (pxSt - sPx) / r.atr : 9;
            if (sPx > 0 && sPx < pxSt && dS >= 0.5 && dS <= 1.5) { r.stop = Tech.round2(sPx); r.stopK = 1; }
            else { r.stop = Tech.round2(vPx); r.stopK = 2; }
            if (r.stop >= pxSt) { r.stop = Tech.round2(vPx); r.stopK = 2; }
            if (r.stop <= 0) { r.stop = 0; r.stopK = 0; }
            if (r.stop > 0) r.atrMul = Tech.round2((pxSt - r.stop) / r.atr);
        } else if (r.failPx > 0) {
            r.stop = Tech.round2(r.failPx); r.stopK = 3;
        } else if (r.zd > 0) {
            r.stop = Tech.round2(r.zd); r.stopK = 4;
        }

        // 8.35.3：ATR 目标位 + 盈亏比（结构 target 之外的补充，评估这笔交易划不划算）。
        // 短线 T+1~T+4 时间短，取 1.5 ATR；止损在下方且有效时才算盈亏比。
        if (r.atr > 0 && pxSt > 0) {
            r.atrTgt = Tech.round2(pxSt + 1.5 * r.atr);
            double risk = pxSt - r.stop;
            double reward = r.atrTgt - pxSt;
            if (risk > 0 && reward > 0) r.rr = Tech.round2(reward / risk);
        }

        // 中期结构（12% 阈值的大中枢，只看作背景，不参与评分）
        try {
            List<double[]> pb = Tech.zigzag(h, l, 0.12);
            if (pb.size() >= 4) {
                double[] b0 = pb.get(pb.size() - 4), b1 = pb.get(pb.size() - 3),
                         b2 = pb.get(pb.size() - 2), b3 = pb.get(pb.size() - 1);
                double zdb = Math.max(Math.min(b0[2], b1[2]), Math.max(Math.min(b1[2], b2[2]), Math.min(b2[2], b3[2])));
                double zgb = Math.min(Math.max(b0[2], b1[2]), Math.min(Math.max(b1[2], b2[2]), Math.max(b2[2], b3[2])));
                if (zgb > zdb) { r.zgB = Tech.round2(zgb); r.zdB = Tech.round2(zdb); }
            }
        } catch (Exception ignore) { }

        double low20 = l[m - 1];
        for (int i = Math.max(0, m - 20); i < m; i++) low20 = Math.min(low20, l[i]);

        // 支撑 / 压力
        List<Double> sup = new ArrayList<Double>(), res = new ArrayList<Double>();
        for (double[] p : pts) {
            if (p[1] == 0 && p[2] < r.price) {
                double sv = Tech.round2(p[2]);
                if (!sup.contains(sv)) sup.add(sv);
            }
            if (p[1] == 1 && p[2] > r.price) {
                double rv = Tech.round2(p[2]);
                if (!res.contains(rv)) res.add(rv);
            }
        }
        java.util.Collections.sort(sup, java.util.Collections.reverseOrder());
        java.util.Collections.sort(res);
        r.support = Tech.topN(sup, 2);
        r.resist = Tech.topN(res, 3);
        if (r.support.length == 0) r.support = new double[]{Tech.round2(low20)};
        if (r.resist.length == 0) r.resist = new double[]{Tech.round2(r.price * 1.03)};

        // 买点（9.4.1 P0-1：名字说什么，条件就必须真判什么）
        // 旧口径把「价格站上 ZG + 站上 MA20 + 红柱」直接叫三买，等于把突破当回抽确认；
        // 二买没有任何前低约束，实质只是「向上笔 + 柱回升」；一买缺趋势与背驰前提。
        // 现在：够条件的给缠论名，不够的给描述名（中枢上方 / 回升 / 超跌反弹），不冒用买点名义。
        boolean histRise = r.hist > r.histPrev;
        boolean oversold = low20 > 0 && (r.price / low20 - 1) < 0.12;
        // 最近两个已完成底点（时间倒序取），用于判「回抽有没有进中枢」与「底部是否抬高」
        double lowLast = 0, lowPrev = 0;
        int nLow = 0;
        for (int i = pts.size() - 1; i >= 0; i--) {
            double[] q = pts.get(i);
            if (q[1] == 0 && q[2] > 0) {
                if (nLow == 0) { lowLast = q[2]; nLow = 1; }
                else { lowPrev = q[2]; break; }
            }
        }
        // 三买三要件：价格在 ZG 之上、最近底点回落到 ZG 附近（≤1.02×ZG）、且没跌回中枢（≥0.995×ZD）
        boolean pbIn = zg > 0 && lowLast > 0 && lowLast <= zg * 1.02 && lowLast >= zd * 0.995;
        // 二买要「底部抬高」：最近底点高于前一底点 0.5% 以上
        boolean lowRise = lowPrev > 0 && lowLast > lowPrev * 1.005;
        if (zg > 0 && r.price > zg && r.price > r.ma20 && r.hist > 0 && pbIn) r.buy = "三买";
        else if (zg > 0 && r.price > zg && r.price > r.ma20 && r.hist > 0) r.buy = "中枢上方";
        else if (r.dir.equals("向下笔") && histRise && r.price > c[m - 3] && oversold) r.buy = "超跌反弹";
        else if (r.dir.equals("向上笔") && histRise && r.price > r.ma20 && lowRise) r.buy = "二买";
        else if (r.dir.equals("向上笔") && histRise && r.price > r.ma20) r.buy = "回升";
        else if (!histRise && r.price < c[m - 2]) r.buy = "背驰预警";
        else r.buy = "无";

        // 缠论卖点（同一原则）：三卖要有「反抽不回中枢」，单纯跌破只叫中枢下方
        double highLast = 0;
        for (int i = pts.size() - 1; i >= 0; i--) {
            double[] q = pts.get(i);
            if (q[1] == 1 && q[2] > 0) { highLast = q[2]; break; }
        }
        // 反抽确认：最近顶点到过 ZD 附近（≥0.98×ZD）但没回到 ZG 上方
        boolean rbIn = zg > 0 && highLast > 0 && highLast >= zd * 0.98 && highLast <= zg;
        if (zg > 0 && r.price < zd && r.price < ma20_cur(r) && r.hist < 0 && rbIn) r.sell = "三卖";
        else if (zg > 0 && r.price < zd && r.price < ma20_cur(r) && r.hist < 0) r.sell = "中枢下方";
        else if (r.price < ma20_cur(r) && r.hist < r.histPrev && r.hist < 0) r.sell = "动能转弱";
        else if (zg > 0 && r.price < zd) r.sell = "跌破中枢下沿";
        else r.sell = "无";
        // —— 背驰定量（同向两笔的 MACD 柱面积比较）——
        try { divCalc(r, pts, hist); } catch (Exception ignore) { }

        // —— A股实战标记：涨跌停 / 连板 / 跳空 / 避雷 ——
        try { aStock(r, c, h, l, am, m); } catch (Exception ignore) { }
        try { catchGate(r); } catch (Exception ignore) { }

        if (r.buy.equals("三买") || r.buy.equals("二买") || r.buy.contains("超跌")) {
            if (r.wt.equals("周线空头")) r.reso = "逆势";
            else if (r.wt.equals("周线多头")) r.reso = "共振";
            else r.reso = "中性";
        }

        // 9.5.0：线段。段是「笔 → 段 → 段中枢」的一层，不参与买点判定（本轮只做展示与对照），
        // 但要让它先跑起来，才能对比「笔中枢」与「段中枢」差多少。见 doc/P0-2-线段与级别-方案.md
        try {
            if (pts.size() >= 6) {
                List<double[]> biC = Tech.cleanBi(pts);
                List<double[]> sg = Tech.seg(pts);
                if (!sg.isEmpty()) {
                    double[] segLast = sg.get(sg.size() - 1);
                    int si = (int) segLast[0], ei = (int) segLast[1];
                    r.segN = sg.size();
                    r.segDir = (int) segLast[2];
                    if (si >= 0 && si < biC.size()) {
                        int kk = (int) biC.get(si)[0];
                        if (kk >= 0 && kk < ds.length && ds[kk] != null) r.segD0 = ds[kk];
                    }
                    double[] sz = Tech.segZS(pts, true, r.price, 0.012);
                    if (sz != null) { r.szg = sz[0]; r.szd = sz[1]; }
                }
            }
        } catch (Throwable ignore) { }
    }

    /** 9.4.3：旧缓存里的「级别」口径值映射成新名，避免升级后一天内读到旧字符串判不出信号 */
    static String mapReso2(String v) {
        if (v == null) return "";
        if (v.equals("双级别共振")) return "两周期共振";
        if (v.equals("级别冲突")) return "周期不同向";
        if (v.equals("仅30分信号")) return "仅30分";
        if (v.equals("仅日线信号")) return "仅日线";
        return v;
    }

    /** 快刷：把上次深刷的结构字段套到新 Row 上（价格/涨跌已由实时行情更新） */
    static void mergeStruct(Row r, JSONObject o) {
        r.name = o.optString("name", "");
        r.ma5 = o.optDouble("ma5"); r.ma10 = o.optDouble("ma10"); r.ma20 = o.optDouble("ma20");
        r.dif = o.optDouble("dif"); r.hist = o.optDouble("hist"); r.histPrev = o.optDouble("hist_prev");
        r.dir = o.optString("d", "--"); r.zs = o.optString("zs", "--"); r.zsN = o.optInt("zsn", 0);
        r.npts = o.optInt("npts", 0);
        r.bps = o.optString("bps", "");
        r.segN = o.optInt("segn", 0); r.segDir = o.optInt("segd", 0); r.segD0 = o.optString("seg0", "");
        r.szg = o.optDouble("szg", 0); r.szd = o.optDouble("szd", 0);
        r.buy = o.optString("buy", "无"); r.sell = o.optString("sell", "无");
        r.zg = o.optDouble("zg"); r.zd = o.optDouble("zd"); r.target = o.optDouble("target");
        r.zgB = o.optDouble("zgB"); r.zdB = o.optDouble("zdB");
        JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
        if (su != null) { r.support = new double[su.length()]; for (int i = 0; i < su.length(); i++) r.support[i] = su.optDouble(i); }
        if (re != null) { r.resist = new double[re.length()]; for (int i = 0; i < re.length(); i++) r.resist[i] = re.optDouble(i); }
        r.main = o.optDouble("main"); r.mainr = o.optDouble("mainr"); r.flowDate = o.optString("fdate", "");
        r.hasFlow = o.optBoolean("hasflow", r.main != 0);
        r.ind = o.optString("ind", ""); r.reg = o.optString("reg", ""); r.con = o.optString("con", "");
        r.bchg = o.optDouble("bchg"); r.bflow = o.optDouble("bflow");
        r.volr = o.optDouble("volr"); if (o.has("volr1")) r.volr1 = o.optDouble("volr1");
        if (o.has("vr1p")) {
            r.vr1p = o.optDouble("vr1p"); r.vr1full = o.optInt("vr1full", 0) == 1;
            r.vToday = o.optDouble("vt", 0); r.vPrev = o.optDouble("vp", 0);
        }
        // 11.6.6：这几个键必须与 vr1p 平级读。11.6.5 写到外面却从这里读，周末没有 vr1p 键时
        // 快照日/均价/昨额全部读回 0——写对了读不回来，等于没修。
        r.qDay = o.optString("qd", "");       // 快照所属交易日
        if (o.has("wvt")) r.vwapT = o.optDouble("wvt", 0);
        if (o.has("wvp")) r.vwapP = o.optDouble("wvp", 0);
        if (o.has("amtp")) r.amtP = o.optDouble("amtp", 0);
        if (o.has("vpt")) r.volP = o.optDouble("vpt", 0);
        if (o.has("vrd")) r.volrD = o.optDouble("vrd", 0);
        if (o.has("vq")) r.volT = o.optDouble("vq", 0);
        if (o.has("p60")) r.pos60 = o.optDouble("p60");
        r.ma20w = o.optDouble("ma20w"); r.wt = o.optString("wt", "周线--");
        r.reso = o.optString("reso", "");
        r.m30 = o.optString("m30", "--"); r.zg30 = o.optDouble("zg30"); r.zd30 = o.optDouble("zd30");
        r.ma30 = o.optDouble("ma30"); r.sup30 = o.optDouble("sup30"); r.res30 = o.optDouble("res30");
        r.buy30 = o.optString("buy30", "无"); r.dir30 = o.optString("dir30", "--");
        // 9.4.3：旧缓存里存的是「双级别共振/级别冲突/仅30分信号/仅日线信号」，读出来先映射成新名
        r.reso2 = mapReso2(o.optString("reso2", ""));
        r.m60 = o.optString("m60", "--"); r.zg60 = o.optDouble("zg60"); r.zd60 = o.optDouble("zd60");
        r.ma60 = o.optDouble("ma60"); r.buy60 = o.optString("buy60", "无"); r.dir60 = o.optString("dir60", "--");
        r.div = o.optString("div", "无"); r.divr = o.optDouble("divr", 1);
        r.t1 = o.optString("t1", "B"); r.faildist = o.optDouble("faildist");
        r.failPx = o.optDouble("fp"); r.failSrc = o.optString("fc", "");
        r.atr = o.optDouble("atr"); r.stop = o.optDouble("stop"); r.atrMul = o.optDouble("atrm");
        r.stopK = o.optInt("stopk", 0);
        r.atrTgt = o.optDouble("atgt"); r.rr = o.optDouble("rr");
        if (r.stop <= 0 && r.failPx > 0) r.stop = r.failPx;
        r.f5 = o.optDouble("f5"); r.bonus = o.optInt("bonus");
        r.act = actOf(o); r.hold = holdTxt(o.optString("hold", ""));
        r.t1w = o.optInt("t1w"); r.t2w = o.optInt("t2w"); r.t3w = o.optInt("t3w"); r.t4w = o.optInt("t4w");
        r.lim = o.optString("lim", ""); r.gap = o.optString("gap", ""); r.lb = o.optString("lb", "");
        r.warn = o.optString("warn", "");
        r.vwap = o.optDouble("vwap"); r.vwDev = o.optDouble("vwdev");
        r.seg = o.optString("seg", ""); r.vr = o.optDouble("vr"); r.lhb = o.optString("lhb", "");
    }

    /** MACD 面积背驰：取最近两个有效同向段（各自跨度>=3根）比较柱面积 */
    static void divCalc(Row r, List<double[]> pts, double[] hist) {
        int n = pts.size();
        if (n < 5) { r.div = "无（笔不足）"; return; }
        int k2 = -1;
        for (int k = n - 2; k >= 1; k--) {
            if (pts.get(k + 1)[0] - pts.get(k)[0] >= DIV_MIN_SPAN) { k2 = k; break; }
        }
        int k1 = -1;
        for (int k = k2 - 2; k >= 1; k -= 2) {
            if (pts.get(k + 1)[0] - pts.get(k)[0] >= DIV_MIN_SPAN) { k1 = k; break; }
        }
        if (k1 < 0 || k2 < 0) { r.div = "无（无有效同向笔）"; return; }
        boolean down = pts.get(k2)[1] == 1;   // 顶->底 为向下段
        double a1 = 0, a2 = 0;
        for (int i = (int) pts.get(k1)[0]; i <= (int) pts.get(k1 + 1)[0] && i < hist.length; i++)
            a1 += down ? -Math.min(hist[i], 0) : Math.max(hist[i], 0);
        for (int i = (int) pts.get(k2)[0]; i <= (int) pts.get(k2 + 1)[0] && i < hist.length; i++)
            a2 += down ? -Math.min(hist[i], 0) : Math.max(hist[i], 0);
        if (a1 <= 0) { r.div = "无（前段无同向柱）"; return; }
        if (a2 <= 0) { r.div = "后段无同向柱（MACD已翻" + (down ? "多" : "空") + "）"; return; }
        // 9.5.7（P1-5）：面积按跨度归一。两段只要求 ≥3 根，长段面积天然更大，
        // 直接比 a2/a1 会系统性低估长段背驰（清单 P1-5）。实测 444 只：
        // 逐票 16.7% 判定翻转，但总量分布稳定（底背驰 37.6%→40.1%）——不是整体变严或变松，
        // 是各票各走各的，正是修口径该有的样子。
        double L1 = Math.max(1, (int) pts.get(k1 + 1)[0] - (int) pts.get(k1)[0] + 1);
        double L2 = Math.max(1, (int) pts.get(k2 + 1)[0] - (int) pts.get(k2)[0] + 1);
        r.divr = (a2 / L2) / (a1 / L1);
        boolean newExtreme = down
                ? pts.get(k2 + 1)[2] < pts.get(k1 + 1)[2]
                : pts.get(k2 + 1)[2] > pts.get(k1 + 1)[2];
        int cut = (int) ((1 - r.divr) * 100);
        // 9.7.7（P2）：把判定线写进文案，别让人猜「%」是相对什么
        if (r.divr < DIV_STRONG && newExtreme) r.div = (down ? "底背驰" : "顶背驰") + " 面积缩" + cut + "%（判据：缩≥25% 且创新极值）";
        else if (r.divr < DIV_WEAK && newExtreme) r.div = (down ? "底背驰(弱)" : "顶背驰(弱)") + " 面积缩" + cut + "%（判据：缩10%~25%，弱）";
        else if (r.divr < DIV_WEAK) r.div = "面积缩 " + cut + "%（价未创新极值，不认背驰）";
        else r.div = "无（后段更强）";
    }

    /** 日内：VWAP + 分时四段 + 同期量比（新浪 5 分钟 400 根 ≈ 8 天） */
    static void intraday(Row r) {
        try {
            Object[] ck = KCACHE.get(r.code + "_v");
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 300000) {
                r.vwap = (Double) ck[1];
                r.seg = (String) ck[2];
                r.vr = (Double) ck[3];
                if (r.price > 0 && r.vwap > 0) r.vwDev = Tech.round2((r.price / r.vwap - 1) * 100);
                return;
            }
            String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                    + mkt(r.code) + r.code + "&scale=5&ma=no&datalen=400";
            String t = http(u, "https://finance.sina.com.cn/", "UTF-8");
            JSONArray a = new JSONArray(t);
            if (a.length() < 20) return;
            int n = a.length();
            String lastDay = a.getJSONObject(n - 1).optString("day", "");
            String d0 = lastDay.substring(0, 10);
            String hmLast = lastDay.substring(11, 16).replace(":", "");

            // 当日累计
            double vAmt = 0, vVol = 0;
            double[] segAmt = new double[4], segVol = new double[4];
            double[] segClose = new double[4];
            double openDay = 0, lastClose = 0;
            int cnt = 0;
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(i);
                String d = o.optString("day", "");
                if (!d.startsWith(d0)) continue;
                double cl = Fmt.num(o.optString("close")), vol = Fmt.num(o.optString("volume")), am = Fmt.num(o.optString("amount"));
                if (cnt == 0) openDay = Fmt.num(o.optString("open"));
                cnt++;
                vAmt += am; vVol += vol;
                String hm = d.substring(11, 16).replace(":", "");
                int k = hm.length() >= 4 ? Integer.parseInt(hm) : 0;
                int si = k <= 1030 ? 0 : k <= 1130 ? 1 : k <= 1400 ? 2 : 3;
                segAmt[si] += am; segVol[si] += vol; segClose[si] = cl;
            }
            if (vVol <= 0 || cnt < 6) return;
            r.vwap = Tech.round2(vAmt / vVol);

            // 四段涨跌（段末收盘对比上一段末收盘，首段对比当日开盘）
            double base = openDay > 0 ? openDay : segClose[0];
            double[] segChg = new double[4];
            double prev = base;
            for (int i = 0; i < 4; i++) {
                if (segClose[i] > 0) { segChg[i] = (segClose[i] / prev - 1) * 100; prev = segClose[i]; }
            }
            String[] nm = {"早盘", "午前", "午后", "尾盘"};
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                if (segVol[i] <= 0) continue;
                if (sb.length() > 0) sb.append("  ");
                sb.append(nm[i]).append(String.format("%+.2f%%", segChg[i]))
                  .append("(").append((int) (segVol[i] / vVol * 100)).append("%)");
            }
            r.seg = sb.toString();

            // 同期量比：当日累计量 ÷ 前 5 日同时点累计量均值
            java.util.HashMap<String, Double> byDay = new java.util.HashMap<String, Double>();
            java.util.TreeSet<String> ds = new java.util.TreeSet<String>();
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(i);
                String d = o.optString("day", "");
                if (d.length() < 16) continue;
                String dd = d.substring(0, 10);
                if (dd.equals(d0)) continue;
                String hm = d.substring(11, 16).replace(":", "");
                if (hm.compareTo(hmLast) > 0) continue;   // 只累到当天同一时刻
                double vol = Fmt.num(o.optString("volume"));
                byDay.put(dd, (byDay.containsKey(dd) ? byDay.get(dd) : 0) + vol);
                ds.add(dd);
            }
            double sum = 0; int k5 = 0;
            for (String dd : ds) { sum += byDay.get(dd); k5++; if (k5 >= 5) break; }
            if (k5 > 0 && sum > 0) {
                r.vr = Tech.round2(vVol / (sum / k5));
            }
            KCACHE.put(r.code + "_v", new Object[]{System.currentTimeMillis(),
                    Double.valueOf(r.vwap), r.seg, Double.valueOf(r.vr)});
            if (r.price > 0) r.vwDev = Tech.round2((r.price / r.vwap - 1) * 100);
        } catch (Exception ignore) { }
    }

    /** 龙虎榜：最近一次上榜（12 小时缓存） */
    static void lhb(Row r) {
        try {
            Object[] ck = KCACHE.get(r.code + "_lh");
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 43200000) {
                r.lhb = (String) ck[1];
                return;
            }
            String dc = diskGet("lhb", r.code, 43200000L);
            if (dc != null) { r.lhb = dc; return; }
            String u = "https://datacenter-web.eastmoney.com/api/data/v1/get?reportName=RPT_DAILYBILLBOARD_DETAILSNEW"
                    + "&columns=SECURITY_CODE,TRADE_DATE,EXPLANATION,BILLBOARD_NET_AMT&filter=(SECURITY_CODE%3D%22"
                    + r.code + "%22)&pageNumber=1&pageSize=1&sortColumns=TRADE_DATE&sortTypes=-1&source=WEB&client=WEB";
            String t = http(u, "https://data.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(t);
            JSONObject res = j.optJSONObject("result");
            String out;
            if (res == null || res.optJSONArray("data") == null || res.optJSONArray("data").length() == 0) {
                out = "近一年未上龙虎榜";
            } else {
                JSONObject o = res.optJSONArray("data").getJSONObject(0);
                String d = o.optString("TRADE_DATE", "");
                String day = d.length() >= 10 ? d.substring(5, 10) : d;
                double net = o.optDouble("BILLBOARD_NET_AMT", 0) / 100000000.0;
                String why = o.optString("EXPLANATION", "");
                if (why.length() > 26) why = why.substring(0, 26) + "…";
                out = "最近上榜 " + day + " " + why + "｜净" + (net >= 0 ? "买" : "卖") + Fmt.fmt(Math.abs(net), 2) + "亿";
            }
            r.lhb = out;
            diskPut("lhb", r.code, out);
            KCACHE.put(r.code + "_lh", new Object[]{System.currentTimeMillis(), out});
        } catch (Exception ignore) { }
    }

    /** 涨停/跌停、连板、跳空、避雷 */
    /** 8.20.1（P0-2 成交可行性）：入选日就封死涨停的票，次日开盘极可能买不进。
     *  台账里若混进这类样本，等于假设能在涨停价成交，会把最热那批的收益算成真的。
     *  创业板/科创板 20cm、主板 10cm，阈值按代码前缀分档。 */
    static void catchGate(Row r) {
        if (r.chgp <= 0 || r.price <= 0 || r.high <= 0) return;
        String c = r.code == null ? "" : r.code;
        boolean wide = c.startsWith("30") || c.startsWith("68") || c.startsWith("301") || c.startsWith("688");
        double lim = wide ? 19.5 : 9.7;
        if (r.chgp < lim) return;
        // 收在最高价附近（封板），或当天振幅 <1%（一字/T字）
        boolean sealed = r.price >= r.high * 0.998;
        boolean oneWord = r.low > 0 && (r.high - r.low) / r.high < 0.01;
        if (!sealed && !oneWord) return;
        r.nocatch = 1;
        r.ncWhy = oneWord ? "一字板" : "涨停封板";
    }

    static void aStock(Row r, double[] c, double[] h, double[] l, double[] am, int m) {
        double limPct = 9.7;
        if (isBJ(r.code)) limPct = 29.6;                 // T-37：北交所 30%
        else if (r.code.startsWith("300") || r.code.startsWith("301") || r.code.startsWith("688") || r.code.startsWith("689")) limPct = 19.6;
        String limWord = isBJ(r.code) ? "涨停30cm" : "涨停20cm";
        if (r.chgp >= limPct) r.lim = (r.chgp >= limPct + 3 ? limWord : "涨停");
        else if (r.chgp <= -limPct) r.lim = "跌停";
        int lb = 0;
        for (int i = m - 1; i > 0 && i > m - 8; i--) {
            double d = (c[i] / c[i - 1] - 1) * 100;
            if (d >= limPct - 0.3) lb++; else break;
        }
        if (lb >= 2) r.lb = lb + "连板";
        if (m >= 2) {
            if (l[m - 1] > h[m - 2]) r.gap = "上跳空 " + Fmt.fmt(l[m - 1] - h[m - 2], 2) + "%";
            else if (h[m - 1] < l[m - 2]) r.gap = "下跳空";
        }
        List<String> w = new ArrayList<String>();
        if (r.name != null && (r.name.toUpperCase().contains("ST") || r.name.contains("退"))) w.add("ST/退市风险");
        if (m < 60) w.add("次新(" + m + "日)");
        if (m > 21 && c[m - 22] > 0 && (r.price / c[m - 22] - 1) > 0.6) w.add("20日涨" + (int) ((r.price / c[m - 22] - 1) * 100) + "%过热");
        if (r.price > 0 && r.price < 2) w.add("低价<2元");
        double a20 = 0; int k = 0;
        for (int i = Math.max(0, m - 20); i < m; i++) { a20 += am[i]; k++; }
        if (k > 0 && a20 / k < 0.5) w.add("日均额<0.5亿");
        if (r.turn > 25) w.add("换手>25%");
        r.warn = Fmt.join(w, "  ");
    }

    /** 30 分钟级别：中枢 + 买卖点（新浪 30 分钟，scale=30） */
    /** 60 分钟级别（比 30 分钟更稳，看趋势是否还在） */
    static void kl60(Row r) {
        try {
            Object[] ck = KCACHE.get(r.code + "_60");
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 300000) {
                calc60(r, (double[]) ck[1], (double[]) ck[2], (double[]) ck[3]);
                return;
            }
            String t = diskGet("m60", r.code, toBarEdgeMs(60));
            if (t == null) {
                String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                        + mkt(r.code) + r.code + "&scale=60&ma=no&datalen=200";
                t = http(u, "https://finance.sina.com.cn/", "UTF-8");
                diskPut("m60", r.code, t);
            }
            JSONArray a = new JSONArray(t);
            int n = a.length();
            if (n < 40) { r.m60 = "60分钟数据不足"; return; }
            double[] h = new double[n], l = new double[n], c = new double[n];
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(i);
                h[i] = Fmt.num(o.optString("high"));
                l[i] = Fmt.num(o.optString("low"));
                c[i] = Fmt.num(o.optString("close"));
            }
            KCACHE.put(r.code + "_60", new Object[]{System.currentTimeMillis(), h, l, c});
            calc60(r, h, l, c);
        } catch (Exception e) {
            r.m60 = "60分钟取数失败";
        }
    }

    static void calc60(Row r, double[] h, double[] l, double[] c) {
        int n = h.length;
        double m20 = 0;
        for (int i = n - 20; i < n; i++) m20 += c[i];
        m20 /= 20;
        r.ma60 = Tech.round2(m20);
        List<double[]> p = Tech.zigzagG(h, l, 0.03, 3);
        if (p.size() < 3) { r.m60 = "60分钟笔太少（波动太小），仅参考"; return; }
        r.dir60 = p.get(p.size() - 1)[1] == 1 ? "向下笔" : "向上笔";
        double zg = 0, zd = 0;
        if (p.size() >= 4) {
            double[] q0 = p.get(p.size() - 4), q1 = p.get(p.size() - 3), q2 = p.get(p.size() - 2), q3 = p.get(p.size() - 1);
            zd = Math.max(Math.min(q0[2], q1[2]), Math.max(Math.min(q1[2], q2[2]), Math.min(q2[2], q3[2])));
            zg = Math.min(Math.max(q0[2], q1[2]), Math.min(Math.max(q1[2], q2[2]), Math.max(q2[2], q3[2])));
            if (zg > zd && (zg - zd) / (c[n - 1] == 0 ? 1 : c[n - 1]) >= 0.012) { r.zg60 = Tech.round2(zg); r.zd60 = Tech.round2(zd); }
        }
        if (r.zg60 > 0 && r.price > r.zg60 && r.price > r.ma60) r.buy60 = "60分三买";
        else if (r.zd60 > 0 && r.price < r.zd60) r.buy60 = "60分破位";
        else if ("向上笔".equals(r.dir60) && r.price > r.ma60) r.buy60 = "60分回踩上";
        else r.buy60 = "60分震荡";
        StringBuilder b = new StringBuilder();
        b.append(r.buy60).append(" ｜ ").append(r.dir60);
        if (r.zg60 > 0) b.append(" ｜ 60分中枢 ").append(Fmt.fmt(r.zg60, 2)).append("/").append(Fmt.fmt(r.zd60, 2));
        b.append(" ｜ MA20(60m) ").append(Fmt.fmt(r.ma60, 2));
        r.m60 = b.toString();
    }

    /** 10.6.0：从 9:30 起已走过的交易分钟（0~240），午休与开盘前按边界夹住 */
    static int tradeMin(String now) {
        if (now == null || now.length() < 16) return -1;
        try {
            int hh = Integer.parseInt(now.substring(11, 13));
            int mm = Integer.parseInt(now.substring(14, 16));
            int m = hh * 60 + mm;
            if (m < 9 * 60 + 30) return 0;
            if (m <= 11 * 60 + 30) return m - (9 * 60 + 30);
            if (m < 13 * 60) return 120;
            if (m <= 15 * 60) return 120 + (m - 13 * 60);
            return 240;
        } catch (Throwable t) { return -1; }
    }


    /**
     * 10.6.0：同刻量比 = 今日累计成交量 / 昨日同一时刻累计成交量。    /**
     * 10.6.0：同刻量比 = 今日累计成交量 / 昨日同一时刻累计成交量。
     * 为什么不能用「今日累计 / 昨日全天」：盘中分子只走了四分之一天，分母是一整天的量，
     * 算出来必然 0.2~0.3×，看着像极度缩量，其实是时间没走完——那是错的口径，不是缩量。
     * 昨天那一根正在进行的位置按分钟比例折算（30 分 K 粒度），误差几个百分点。
     */
    static void vr1Same(Row r, double[] v, String[] dy) {
        vr1Same(r, v, dy, null);
    }

    /** 10.7.0：带收盘价数组的版本——多算「今日实时均价 / 昨日均价」与昨日成交额 */
    static void vr1Same(Row r, double[] v, String[] dy, double[] c) {
        // 11.4.1：不再一进来就把 vwapT/vwapP 清零。旧写法清零后紧跟 `if (n < 2) return;`，
        // 30 分 K 缺根时均价被抹掉且不重算，池行就只剩一个金额——这是「均价没算出来」的直接原因。
        // 现在局部算，算得出才覆盖，算不出保留日线那份。
        double vwapT2 = 0, vwapP2 = 0;
        try {
            int n = Math.min(v.length, dy.length);
            if (n < 2) return;
            String lastDay = dy[n - 1] == null ? "" : dy[n - 1].substring(0, Math.min(10, dy[n - 1].length()));
            if (lastDay.length() < 10) return;
            // 11.4.1：30 分 K 里没有今天这根，就别拿昨天冒充今天（盘前/接口延迟都会这样）
            if (!dayIsToday(lastDay)) return;
            // 今日均价：实时额÷实时量（同源同刻，一定自洽）。放在早退之前算，后面的 return 不影响它
            if (r.amt > 0 && r.volT > 0) vwapT2 = r.amt * 1e8 / r.volT;
            // 前一天：往前找到第一个不同的日期
            String prevDay = "";
            int i = n - 1;
            while (i >= 0) {
                String d = dy[i] == null ? "" : dy[i].substring(0, Math.min(10, dy[i].length()));
                if (!lastDay.equals(d) && d.length() == 10) { prevDay = d; break; }
                i--;
            }
            if (prevDay.isEmpty()) return;
            int prevStart = i;
            while (prevStart > 0) {
                String d = dy[prevStart - 1] == null ? "" : dy[prevStart - 1].substring(0, Math.min(10, dy[prevStart - 1].length()));
                if (!prevDay.equals(d)) break;
                prevStart--;
            }
            int todayStart = i + 1;
            while (todayStart > 0) {
                String d = dy[todayStart - 1] == null ? "" : dy[todayStart - 1].substring(0, Math.min(10, dy[todayStart - 1].length()));
                if (!lastDay.equals(d)) break;
                todayStart--;
            }
            double todaySum = 0;
            for (int k = todayStart; k < n; k++) todaySum += Math.max(0, v[k]);
            double prevSum = 0;
            for (int k = prevStart; k <= i; k++) prevSum += Math.max(0, v[k]);
            // 10.7.7：均价与昨额必须真的在早退之前算。10.7.2 只改了注释、块还在早退之后，
            // 昨量缺失（次新股、停牌、30 分 K 缺根）时昨额又被吞掉，池行就只剩「今天一个数」。
            // 11.4.1：结果先进局部变量，最后统一决定是否覆盖（见函数尾）。
            double pv = 0, pc = 0;
            if (c != null && c.length >= n) {
                for (int k = prevStart; k <= i; k++) {
                    double vv = Math.max(0, v[k]);
                    if (vv <= 0) continue;
                    pv += vv; pc += vv * c[k];
                }
                if (pv > 0) {
                    vwapP2 = pc / pv;
                    if (r.amtP <= 0) r.amtP = Tech.round2(vwapP2 * pv / 1e8);
                }
            }
            // 今日均价：优先实时额÷实时量（同源同刻）；实时缺了才用 30 分 K 累计量
            if (vwapT2 <= 0 && r.amt > 0 && todaySum > 0) vwapT2 = r.amt * 1e8 / todaySum;
            if (todaySum <= 0 || prevSum <= 0) return;

            boolean closed = !lastDay.equals(Fmt.now().substring(0, 10));
            int em = closed ? 240 : tradeMin(Fmt.now());
            if (em < 5) return;                    // 开盘 5 分钟内分母太小，倍数乱跳，宁可不给
            if (em >= 240) {                       // 收盘后：两个口径自然重合
                r.vr1p = Tech.round2(todaySum / prevSum); r.vr1full = true;
                r.vToday = todaySum; r.vPrev = prevSum; return;
            }
            // 昨日同刻：整根累加 + 正在进行那一根按分钟折算。
            // 一根几分钟不写死 30——按「昨日实际有几根」反推，遇到数据源缺根也不会错位
            int perDay = i - prevStart + 1;
            if (perDay < 2) return;
            double perBar = 240.0 / perDay;
            int bars = (int) (em / perBar);
            double frac = em - bars * perBar;
            double prevSame = 0;
            for (int k = prevStart; k <= i && (k - prevStart) < bars; k++) prevSame += Math.max(0, v[k]);
            int pk = prevStart + bars;
            if (frac > 0.5 && pk <= i) prevSame += Math.max(0, v[pk]) * frac / perBar;
            if (prevSame <= 0) return;
            r.vr1p = Tech.round2(todaySum / prevSame);
            r.vToday = todaySum; r.vPrev = prevSame;   // 分子分母都留着上屏：只给倍数，你没法判断是 8 亿还是 800 万在比
        } catch (Throwable ignore) { } finally {
            // 11.4.1：算得出才覆盖，算不出保留日线那份——绝不再「清零后早退」把均价抹掉
            if (vwapT2 > 0) r.vwapT = Tech.round2(vwapT2);
            if (vwapP2 > 0) r.vwapP = Tech.round2(vwapP2);
        }
    }

    static void kl30(Row r) {
        try {
            Object[] ck = KCACHE.get(r.code + "_30");
            if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 180000) {
                calc30(r, (double[]) ck[1], (double[]) ck[2], (double[]) ck[3]);
                if (ck.length > 5) vr1Same(r, (double[]) ck[4], (String[]) ck[5], (double[]) ck[3]);
                return;
            }
            String t = diskGet("m30", r.code, toBarEdgeMs(30));
            if (t == null) {
                String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                        + mkt(r.code) + r.code + "&scale=30&ma=no&datalen=200";
                t = http(u, "https://finance.sina.com.cn/", "UTF-8");
                diskPut("m30", r.code, t);
            }
            JSONArray a = new JSONArray(t);
            int n = a.length();
            if (n < 40) { r.m30 = "30分钟数据不足"; return; }
            double[] h = new double[n], l = new double[n], c = new double[n];
            double[] v = new double[n];
            String[] dy = new String[n];
            for (int i = 0; i < n; i++) {
                JSONObject o = a.getJSONObject(i);
                h[i] = Fmt.num(o.optString("high"));
                l[i] = Fmt.num(o.optString("low"));
                c[i] = Fmt.num(o.optString("close"));
                // 10.6.0：30 分 K 里本来就带 volume，之前整条丢掉；同刻量比全靠它，不用新增请求
                v[i] = Fmt.num(o.optString("volume"));
                dy[i] = o.optString("day", "");
            }
            KCACHE.put(r.code + "_30", new Object[]{System.currentTimeMillis(), h, l, c, v, dy});
            calc30(r, h, l, c);
            vr1Same(r, v, dy, c);
        } catch (Exception e) {
            r.m30 = "30分钟取数失败";
        }
    }

    static void calc30(Row r, double[] h, double[] l, double[] c) {
        int n = h.length;
        double m20 = 0;
        for (int i = n - 20; i < n; i++) m20 += c[i];
        m20 /= 20;
        r.ma30 = Tech.round2(m20);
        List<double[]> p = Tech.zigzagG(h, l, 0.03, 3);
        if (p.size() < 3) { r.m30 = "30分钟笔太少（波动太小），仅参考"; return; }
        r.dir30 = p.get(p.size() - 1)[1] == 1 ? "向下笔" : "向上笔";
        double zg = 0, zd = 0;
        String narrow = "";
        if (p.size() >= 4) {
            double[] q0 = p.get(p.size() - 4), q1 = p.get(p.size() - 3), q2 = p.get(p.size() - 2), q3 = p.get(p.size() - 1);
            zd = Math.max(Math.min(q0[2], q1[2]), Math.max(Math.min(q1[2], q2[2]), Math.min(q2[2], q3[2])));
            zg = Math.min(Math.max(q0[2], q1[2]), Math.min(Math.max(q1[2], q2[2]), Math.max(q2[2], q3[2])));
            double width = (zg - zd) / (c[n - 1] == 0 ? 1 : c[n - 1]);
            if (zg > zd && width >= 0.012) { r.zg30 = Tech.round2(zg); r.zd30 = Tech.round2(zd); }
            else if (zg > zd) narrow = "；(30分中枢仅" + String.format("%.1f%%", width * 100) + "宽，视为震荡)";
        }
        double sp = 0, rs = 0;
        for (double[] q : p) {
            if (q[1] == 0 && q[2] < r.price && q[2] > sp) sp = q[2];
            if (q[1] == 1 && q[2] > r.price && (rs == 0 || q[2] < rs)) rs = q[2];
        }
        if (sp > 0) r.sup30 = Tech.round2(sp);
        if (rs > 0) r.res30 = Tech.round2(rs);
        if (r.zg30 > 0 && r.price > r.zg30 && r.price > r.ma30) r.buy30 = "30分三买";
        else if (r.zd30 > 0 && r.price < r.zd30) r.buy30 = "30分破位";
        else if (r.dir30.equals("向上笔") && r.price > r.ma30) r.buy30 = "30分回踩上";
        else r.buy30 = "30分震荡";
        StringBuilder b = new StringBuilder();
        b.append(r.buy30).append(" ｜ ").append(r.dir30);
        if (r.zg30 > 0) b.append(" ｜ 30分中枢 ").append(Fmt.fmt(r.zg30, 2)).append("/").append(Fmt.fmt(r.zd30, 2));
        b.append(" ｜ MA20(30m) ").append(Fmt.fmt(r.ma30, 2)).append(narrow);
        r.m30 = b.toString();
        // 两周期同向性（9.4.3：原叫「双级别」，但日线/30分是采样周期不同，不是缠论的级别关系）
        boolean dBuy = r.buy.contains("买") && !r.buy.equals("无");
        boolean sBuy = r.buy30.contains("三买") || r.buy30.contains("回踩上");
        boolean sBreak = r.buy30.contains("破位");
        if (dBuy && sBuy) r.reso2 = "两周期共振";
        else if (dBuy && sBreak) r.reso2 = "周期不同向";
        else if (sBuy) r.reso2 = "仅30分";
        else if (dBuy) r.reso2 = "仅日线";
        else r.reso2 = "无信号";
    }

    /** 带最小转角间隔的 zigzag（分钟级别用，避免单根K内反复翻转） */

    /** 6% 阈值 zigzag，返回 {索引, 1=顶/0=底, 价格} */

    static double ma20_cur(Row r) { return r.ma20; }







    /** 东财：行业/地域/概念 + 主力资金 */
    static void emInfo(Row r) throws Exception {
        // T-101：环境/资金三项（行业/地域/概念/主力净额/主力占比）是"分钟内不必重取"的东西。
        // 原来只在进程内 ECACHE 放 5 分钟——Runner 每轮换进程，等于每轮都重打两只接口 ×14 只票。
        // 落到盘上，跨轮复用。
        String dc = diskGet("em", r.code, 300000L);
        if (dc != null) {
            try {
                org.json.JSONObject j = new org.json.JSONObject(dc);
                String ind = j.optString("ind", "");
                if (!ind.isEmpty()) {
                    r.ind = ind;
                    r.reg = j.optString("reg", "");
                    r.con = j.optString("con", "");
                    r.bchg = j.optDouble("bchg", 0);
                    r.bflow = j.optDouble("bflow", 0);
                    r.main = j.optDouble("main", 0);
                    r.mainr = j.optDouble("mainr", 0);
                    ECACHE.put(r.code, new Object[]{System.currentTimeMillis(), r.ind, r.reg, r.con,
                            Double.valueOf(r.bchg), Double.valueOf(r.bflow),
                            Double.valueOf(r.main), Double.valueOf(r.mainr)});
                    return;
                }
            } catch (Throwable ignore) { }
        }
        Object[] ec = ECACHE.get(r.code);
        // 9.3.11：缓存里行业是空的不算命中——否则一次失败会在 5 分钟内反复复读同一个空值
        boolean ecOk = ec != null && System.currentTimeMillis() - (Long) ec[0] < 300000
                && ec[1] != null && !((String) ec[1]).isEmpty();
        if (ecOk) {
            r.ind = (String) ec[1];
            r.reg = (String) ec[2];
            r.con = (String) ec[3];
            r.bchg = (Double) ec[4];
            r.bflow = (Double) ec[5];
            r.main = (Double) ec[6];
            r.mainr = (Double) ec[7];
            return;
        }
        r.envErr = "";
        try { emInfoFetch(r); } catch (Throwable e) {
            r.envErr = e.getClass().getSimpleName() + ":" + (e.getMessage() == null ? "" : e.getMessage());
        }
        // 只有真取到行业才进缓存；取空不写，下次还会重试
        if (!r.ind.isEmpty()) {
            ECACHE.put(r.code, new Object[]{System.currentTimeMillis(), r.ind, r.reg, r.con,
                    Double.valueOf(r.bchg), Double.valueOf(r.bflow), Double.valueOf(r.main), Double.valueOf(r.mainr)});
            try {
                org.json.JSONObject j = new org.json.JSONObject();
                j.put("ind", r.ind); j.put("reg", r.reg); j.put("con", r.con);
                j.put("bchg", r.bchg); j.put("bflow", r.bflow);
                j.put("main", r.main); j.put("mainr", r.mainr);
                diskPut("em", r.code, j.toString());
            } catch (Throwable ignore) { }
        }
    }

    static void emInfoFetch(Row r) throws Exception {
        try {
            // 9.3.10：这个接口不带 ut 会被直接断连（实测「Remote end closed」），行业/地域/概念三项全空
            String s = http("https://push2.eastmoney.com/api/qt/stock/get?secid=" + secid(r.code)
                    + "&fields=f127,f128,f129&ut=fa5fd1943c7b386f172d6893dbfba10b", "https://quote.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            if (d != null) {
                r.ind = d.optString("f127", "");
                r.reg = d.optString("f128", "");
                r.con = d.optString("f129", "");
            } else {
                r.envErr = "stock/get data=null";
            }
        } catch (Exception e) {
            r.envErr = "stock/get " + e.getClass().getSimpleName();
        }
        try {
            String s = http("https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3,f62"
                    + "&secid=" + secid(r.code) + "&pn=1&pz=40&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281",
                    "https://quote.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            if (d != null) {
                JSONArray diff = d.optJSONArray("diff");
                if (diff == null) {
                    JSONObject dd = d.optJSONObject("diff");
                    if (dd != null) {
                        diff = new JSONArray();
                        java.util.Iterator<String> it = dd.keys();
                        while (it.hasNext()) diff.put(dd.optJSONObject(it.next()));
                    }
                }
                if (diff != null) {
                    // 行业兜底：stock/get 常被限流，slist 第一个板块就是个股所属行业
                    if (r.ind.isEmpty() && diff.length() > 0) {
                        JSONObject f0 = diff.optJSONObject(0);
                        String nm0 = f0.optString("f14", "");
                        if (!nm0.isEmpty() && !nm0.contains("板块")) {
                            r.ind = nm0;
                            r.bchg = Tech.round2(f0.optDouble("f3", 0));
                            r.bflow = Tech.round2(f0.optDouble("f62", 0) / 100000000.0);
                        }
                    }
                    for (int i = 0; i < diff.length(); i++) {
                        JSONObject o = diff.optJSONObject(i);
                        String nm = o.optString("f14", "");
                        if (!r.ind.isEmpty() && nm.equals(r.ind)) {
                            r.bchg = Tech.round2(o.optDouble("f3", 0));
                            r.bflow = Tech.round2(o.optDouble("f62", 0) / 100000000.0);
                        }
                        if (r.con.isEmpty() && !nm.isEmpty() && !nm.contains("板块") && !nm.equals(r.ind)) {
                            r.con = nm;
                        }
                        // 9.3.10：stock/get 挂掉时地域也空——slist 里「广东板块 / 深圳特区」就是地域
                        if (r.reg.isEmpty() && (nm.endsWith("板块") || nm.endsWith("特区"))) r.reg = nm;
                    }
                }
            }
        } catch (Exception ignore) { }
        boolean sinaFlow = false;
        try {
            String s = http("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=6&sort=opendate&asc=0&daima="
                    + mkt(r.code) + r.code, "https://vip.stock.finance.sina.com.cn/", "UTF-8");
            JSONArray fa = new JSONArray(s);
            if (fa.length() > 0) {
                JSONObject fo = fa.getJSONObject(0);
                r.main = Tech.round2(fo.optDouble("netamount", 0) / 100000000.0);
                r.mainr = Tech.round2(fo.optDouble("ratioamount", 0) * 100);
                r.flowDate = fo.optString("opendate", "");
                r.hasFlow = true;
                sinaFlow = true;
                double sum = 0;
                for (int q = 0; q < Math.min(5, fa.length()); q++) sum += fa.getJSONObject(q).optDouble("netamount", 0) / 100000000.0;
                r.f5 = Tech.round2(sum);
            }
        } catch (Exception ignore) { }
        if (!sinaFlow) try {
            String s = http("https://push2.eastmoney.com/api/qt/ulist.np/get?secids=" + secid(r.code)
                    + "&fields=f12,f62,f184&fltt=2&invt=2", "https://quote.eastmoney.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data");
            if (d != null) {
                JSONArray diff = d.optJSONArray("diff");
                if (diff != null && diff.length() > 0) {
                    JSONObject o = diff.optJSONObject(0);
                    r.main = Tech.round2(o.optDouble("f62", 0) / 100000000.0);
                    r.mainr = Tech.round2(o.optDouble("f184", 0));
                    r.hasFlow = true;
                }
            }
        } catch (Exception ignore) { }
    }

    static void score(Row r) {
        int s = 0;
        List<String> det = new ArrayList<>();
        String b = r.buy == null ? "" : r.buy;
        if (b.contains("三买")) { s += 30; det.add("三买30"); }
        else if (b.contains("二买")) { s += 25; det.add("二买25"); }
        else if (b.contains("一买")) { s += 20; det.add("一买20"); }
        else if (b.contains("背驰")) { s += 10; det.add("背驰10"); }
        if (r.ma5 > r.ma10 && r.ma10 > r.ma20) { s += 20; det.add("均线多头20"); }
        else if (r.price > r.ma20) { s += 10; det.add("MA20上10"); }
        if (r.hasFlow) { if (r.main > 0) { s += 15; det.add("资金流入15"); } else { s -= 5; det.add("资金流出-5"); } }
        else det.add("资金缺(不扣分)");
        if (r.hist > r.histPrev) { s += 15; det.add("柱抬15"); }
        if (r.dir.contains("向上")) { s += 10; det.add("向上笔10"); }
        if ("共振".equals(r.reso)) { s += 8; det.add("周线共振8"); }
        if ("逆势".equals(r.reso)) { s -= 8; det.add("周线逆势-8"); }
        if (r.volr >= 1.3) { s += 5; det.add("放量" + Fmt.fmt(r.volr, 1) + "+5"); }
        else if (r.volr > 0 && r.volr < 0.8) { s -= 5; det.add("缩量" + Fmt.fmt(r.volr, 1) + "-5"); }
        if (r.reso2.equals("两周期共振")) { s += 6; det.add("两周期共振6"); }
        else if (r.reso2.equals("周期不同向")) { s -= 6; det.add("周期不同向-6"); }
        else if (r.reso2.equals("仅30分信号")) { s += 3; det.add("仅30分信号3"); }
        if (r.div.startsWith("底背驰")) { s += 8; det.add("底背驰8"); }
        else if (r.div.startsWith("顶背驰")) { s -= 10; det.add("顶背驰-10"); }
        if (r.warn.contains("ST")) { s -= 30; det.add("ST回避-30"); }
        if (r.warn.contains("过热")) { s -= 10; det.add("过热-10"); }
        if (r.warn.contains("流动性") || r.warn.contains("日均额")) { s -= 8; det.add("流动性-8"); }
        if (r.warn.contains("次新")) { s -= 5; det.add("次新-5"); }
        s = Math.max(0, Math.min(100, s));
        r.score = s;
        r.tier = s >= 70 ? "强势·可持可加" : s >= 55 ? "观察·持有" : s >= 40 ? "谨慎·不加" : "回避";
        r.scoreDet = Fmt.join(det, "  ");
    }


    // ============ 市场情绪：全市场广度 / 涨跌停 / 连板 / 指数 / 外围 ============
    public static class Mk {
        public String date = "", det = "";
        public int up, down, flat, zt, dt, maxlb, up5, dn5;
        public double sh, shc, cyb, cybc, kc, kcc, mom5, nas, dji, spx, hsi, a50;
        // 11.8.14：深成指也进市场模块。原来首页深成格只能靠缓存 idx 兜，兜里没有就写死 "--"，
        // 而同批行情里 sz399001 本来就有——白白空一格。
        public double sz, szc;
        public int market = 50;
        public boolean ok = false;
        public long ts = 0;
    }

    static Mk mk = new Mk();

    // ——— π 先验（8.34.8）：板块×涨幅×波动×位置 四维 63 格，来源 tools/pi_full.json ———
    // 只回答一件事：历史上落在这一格的票，4 日内先摸 +5% 的比例是多少。是分档先验，不是逐票预测。
    static java.util.HashMap<String, double[]> PI = null;   // "b|c|a|p" → {p_up, p_dn, n}
    static double PI_BASE_UP = 0, PI_UP_TH = 5, PI_DN_TH = -3;
    static String PI_VER = "";
    static boolean PI_OK = false;
    static final double[] PI_CH_EDGES = {-3, 0, 2, 5.5, 9.5};
    static final String[] PI_POS_LBL = {"低位", "中位", "高位"};
    static final String[] PI_ATR_LBL = {"低波", "高波"};

    /** 读内置 π 表；读不到就保持 PI_OK=false，所有调用方都要能接受「没有 π」 */
    static void loadPi(android.content.Context c) {
        if (PI_OK || c == null) return;
        String s = WrSync.assetTxt(c, "pi.json");
        if (s == null) return;
        try {
            JSONObject j = new JSONObject(s);
            JSONArray a = j.optJSONArray("cells");
            java.util.HashMap<String, double[]> m = new java.util.HashMap<String, double[]>();
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optInt("n", 0) <= 0) continue;
                m.put(o.optInt("b") + "|" + o.optInt("c") + "|" + o.optInt("a") + "|" + o.optInt("p"),
                        new double[]{o.optDouble("u", 0), o.optDouble("d", 0), o.optInt("n", 0)});
            }
            if (m.isEmpty()) return;
            PI = m;
            PI_BASE_UP = j.optDouble("base_up", 0);
            PI_UP_TH = j.optDouble("up_th", 5);
            PI_DN_TH = j.optDouble("dn_th", -3);
            PI_VER = j.optString("v", "");
            PI_OK = true;
        } catch (Throwable ignore) { }
    }

    /** 板块：创业板 30 开头记 1，其余（60/00）记 0 —— 与标签口径一致 */
    static int piBoard(String code) {
        return code != null && code.startsWith("30") ? 1 : 0;
    }

    static int piCh(double chg) {
        for (int i = 0; i < PI_CH_EDGES.length; i++) if (chg < PI_CH_EDGES[i]) return i;
        return PI_CH_EDGES.length;
    }

    static int piPos(double pos) {
        if (pos < 0) return 1;                     // 数据不足按中位，不假装知道
        return pos < 0.34 ? 0 : (pos < 0.67 ? 1 : 2);
    }

    static int piAtr(Row r) {
        return (r.atr > 0 && r.price > 0 && r.atr / r.price >= 0.035) ? 1 : 0;
    }

    /** 该票落在 π 表哪一格；无表返回 null */
    static double[] piCell(Row r) {
        if (!PI_OK || r == null || r.price <= 0) return null;
        return PI.get(piBoard(r.code) + "|" + piCh(r.chgp) + "|" + piAtr(r) + "|" + piPos(r.pos60));
    }

    /** 4 日内先摸 +5% 的历史概率(%)；-1 = 无表或该格无样本 */
    static double piOf(Row r) {
        double[] v = piCell(r);
        return v == null ? -1 : v[0] * 100;
    }

    /** 详情页一行：π 是多少、同格多少笔、基准多少、哪一格 */
    static String piLine(Row r) {
        if (!PI_OK) return "π 先验：未加载（assets/pi.json 缺失，不影响其他结论）";
        double[] v = piCell(r);
        if (v == null) return "π 先验：该格样本不足，不显示";
        String gap = Fmt.fmt(v[0] * 100 - PI_BASE_UP, 1);
        return "π 先验 " + Fmt.fmt(v[0] * 100, 1) + "%（基准 " + Fmt.fmt(PI_BASE_UP, 1) + "%，"
                + (gap.startsWith("-") ? "低 " + gap.substring(1) : "高 " + gap) + "pct）"
                + "｜4 日内先摸 +" + Fmt.fmt(PI_UP_TH, 0) + "%｜同格 " + (int) v[2] + " 笔"
                + "｜" + PI_POS_LBL[piPos(r.pos60)] + "·" + PI_ATR_LBL[piAtr(r)]
                + "｜先验，不是逐票预测";
    }

    static void loadMarket(android.content.Context ctx) {
        try { loadPi(ctx); } catch (Throwable ignore) { }
        String cache = Store.marketCache(ctx);
        if (cache != null && cache.length() > 10) {
            try {
                JSONObject o = new JSONObject(cache);
                mk = mkFromJson(o);
                // 有效期按「数据会不会变」定，不按固定 300 秒：
                // 盘中 5 分钟算新鲜；收市后这张表（全市场涨跌/涨停/跌停/跨境）当天就不再变，
                // 每轮重取就是白等 4 秒——实测它在非交易时段占了整轮的 57%。
                boolean good = o.optInt("up", 0) + o.optInt("down", 0) > 100;
                long _age = System.currentTimeMillis() - o.optLong("ts", 0);
                boolean _hit = good && _age < marketTtl();
                if (System.getenv("CHANLUN_TICK") != null)
                    System.out.println("  [mk] good=" + good + " age=" + (_age / 1000) + "s ttl="
                            + (marketTtl() / 1000) + "s hit=" + _hit);
                if (_hit) return;
            } catch (Exception ignore) { }
        }
        final Mk m = new Mk();
        m.date = Fmt.now().substring(0, 10);
        Thread[] ths = new Thread[]{
                new Thread() { public void run() { try { mkFenbu(m); } catch (Exception ignore) { } } },
                new Thread() { public void run() { try { mkLimit(m); } catch (Exception ignore) { } } },
                new Thread() { public void run() { try { mkIdx15(m); } catch (Exception ignore) { } mktWarm(); } },
                new Thread() { public void run() { try { mkWorld(m); } catch (Exception ignore) { } } }
        };
        for (Thread t : ths) t.start();
        for (Thread t : ths) { try { t.join(12000); } catch (Exception ignore) { } }
        // 保留实时指数涨跌（由 analyze 填）
        m.sh = mk.sh; m.shc = mk.shc; m.cyb = mk.cyb; m.cybc = mk.cybc; m.kc = mk.kc; m.kcc = mk.kcc;
        m.sz = mk.sz; m.szc = mk.szc;
        // 9.2.4：取不到就沿用磁盘上还有效的旧值，绝不用 0 覆盖——否则一次网络抖动就把指数
        // 写成 0，而下次又从这个 0 继承，失败结果被固化，页面从此永远 "--"。
        try {
            JSONObject old = new JSONObject(Store.marketCache(ctx));
            if (m.sh <= 0) { m.sh = old.optDouble("sh", 0); m.shc = old.optDouble("shc", 0); }
            if (m.cyb <= 0) { m.cyb = old.optDouble("cyb", 0); m.cybc = old.optDouble("cybc", 0); }
            if (m.kc <= 0) { m.kc = old.optDouble("kc", 0); m.kcc = old.optDouble("kcc", 0); }
            if (m.sz <= 0) { m.sz = old.optDouble("sz", 0); m.szc = old.optDouble("szc", 0); }
            if (m.up + m.down == 0) {
                m.up = old.optInt("up", 0); m.down = old.optInt("down", 0); m.flat = old.optInt("flat", 0);
            }
        } catch (Throwable ignore) { }
        m.market = marketScore(m);
        m.det = mkDet(m);
        m.ok = (m.up + m.down) > 100;
        m.ts = System.currentTimeMillis();
        mk = m;
        try { Store.setMarketCache(ctx, mkToJson(m).toString()); } catch (Exception ignore) { }
    }

    /** 涨跌家数分布（东财：-11..11 档，1~11 为上涨家数，-1~-11 为下跌家数） */
    static void mkFenbu(Mk m) throws Exception {
        String u = "https://push2ex.eastmoney.com/getTopicZDFenBu?ut=7eea3edcaed734bea9cbfc24409ed989&dpt=wz.ztzt&date="
                + m.date.replace("-", "");
        JSONObject o = new JSONObject(http(u, "https://quote.eastmoney.com/", "UTF-8"));
        JSONObject d = o.optJSONObject("data");
        if (d == null) return;
        JSONArray f = d.optJSONArray("fenbu");
        if (f == null) return;
        int up = 0, dn = 0, fl = 0, u5 = 0, d5 = 0;
        for (int i = 0; i < f.length(); i++) {
            JSONObject e = f.getJSONObject(i);
            java.util.Iterator<String> it = e.keys();
            while (it.hasNext()) {
                String k = it.next();
                int b;
                try { b = Integer.parseInt(k); } catch (Exception ignore) { continue; }
                int v = e.optInt(k, 0);
                if (b > 0) up += v;
                else if (b < 0) dn += v;
                else fl += v;
                if (b >= 5) u5 += v;
                if (b <= -5) d5 += v;
            }
        }
        m.up = up; m.down = dn; m.flat = fl; m.up5 = u5; m.dn5 = d5;
    }

    /** 涨停数 / 跌停数 / 最高连板 */
    static void mkLimit(Mk m) throws Exception {
        String base = "https://push2ex.eastmoney.com/";
        String day = m.date.replace("-", "");
        try {
            JSONObject o = new JSONObject(http(base + "getTopicZTPool?ut=7eea3edcaed734bea9cbfc24409ed989&dpt=wz.ztzt&Pageindex=0&pagesize=5&sort=fbt:asc&date=" + day, base, "UTF-8"));
            JSONObject d = o.optJSONObject("data");
            if (d != null) m.zt = d.optInt("tc", 0);
        } catch (Exception ignore) { }
        try {
            JSONObject o2 = new JSONObject(http(base + "getTopicDTPool?ut=7eea3edcaed734bea9cbfc24409ed989&dpt=wz.ztzt&Pageindex=0&pagesize=5&sort=fund:asc&date=" + day, base, "UTF-8"));
            JSONObject d2 = o2.optJSONObject("data");
            if (d2 != null) m.dt = d2.optInt("tc", 0);
        } catch (Exception ignore) { }
        try {
            JSONObject o3 = new JSONObject(http(base + "getTopicZTPool?ut=7eea3edcaed734bea9cbfc24409ed989&dpt=wz.ztzt&Pageindex=0&pagesize=12&sort=lbc:desc&date=" + day, base, "UTF-8"));
            JSONObject d3 = o3.optJSONObject("data");
            JSONArray p = d3 == null ? null : d3.optJSONArray("pool");
            int mx = 0;
            if (p != null) for (int i = 0; i < p.length(); i++) mx = Math.max(mx, p.getJSONObject(i).optInt("lbc", 0));
            m.maxlb = mx;
        } catch (Exception ignore) { }
    }

    /** 近两周：上证近 5 日涨幅（衡量情绪是在升还是在退） */
    static void mkIdx15(Mk m) throws Exception {
        String s = http("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol=sh000001&scale=240&ma=no&datalen=15",
                "https://finance.sina.com.cn", "UTF-8");
        JSONArray a = new JSONArray(s);
        if (a.length() < 6) return;
        double c0 = a.getJSONObject(a.length() - 6).optDouble("close", 0);
        double c1 = a.getJSONObject(a.length() - 1).optDouble("close", 0);
        if (c0 > 0 && c1 > 0) m.mom5 = (c1 / c0 - 1) * 100;
    }

    /** 外围：纳指/道指/标普（隔夜）+ 恒指 + A50 期指 */
    static void mkWorld(Mk m) throws Exception {
        m.nas = lastChg("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=usIXIC,day,,,3,qfq", "usIXIC");
        m.dji = lastChg("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=usDJI,day,,,3,qfq", "usDJI");
        m.spx = lastChg("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=usINX,day,,,3,qfq", "usINX");
        m.hsi = lastChg("https://web.ifzq.gtimg.cn/appstock/app/hkfqkline/get?param=hkHSI,day,,,3,qfq", "hkHSI");
        try {
            String s = http("https://hq.sinajs.cn/list=hf_CHA50CFD", "https://finance.sina.com.cn", "GBK");
            int q1 = s.indexOf('"'), q2 = s.lastIndexOf('"');
            if (q1 > 0 && q2 > q1) {
                String[] f = s.substring(q1 + 1, q2).split(",");
                if (f.length > 7) {
                    double p = 0, pre = 0;
                    try { p = Double.parseDouble(f[0]); } catch (Exception ignore) { }
                    try { pre = Double.parseDouble(f[7]); } catch (Exception ignore) { }
                    if (p > 0 && pre > 0) m.a50 = (p / pre - 1) * 100;
                }
            }
        } catch (Exception ignore) { }
    }

    static double lastChg(String url, String key) {
        try {
            JSONObject o = new JSONObject(http(url, null, "UTF-8"));
            JSONObject d = o.optJSONObject("data");
            JSONObject k = d == null ? null : d.optJSONObject(key);
            JSONArray a = k == null ? null : k.optJSONArray("day");
            if (a == null || a.length() < 2) return 0;
            double c0 = a.getJSONArray(a.length() - 2).optDouble(2, 0);
            double c1 = a.getJSONArray(a.length() - 1).optDouble(2, 0);
            if (c0 <= 0 || c1 <= 0) return 0;
            return (c1 / c0 - 1) * 100;
        } catch (Exception e) { return 0; }
    }

    /** 市场温度 0~100：广度 + 涨跌停 + 连板高度 + 指数 + 近两周动量 + 外围 */

    static String mkDet(Mk m) {
        StringBuilder b = new StringBuilder();
        if (m.up + m.down > 0) b.append("涨 ").append(m.up).append(" / 跌 ").append(m.down).append(" / 平 ").append(m.flat);
        if (m.zt > 0 || m.dt > 0) b.append(" ｜ 涨停 ").append(m.zt).append(" / 跌停 ").append(m.dt)
                .append(m.maxlb > 0 ? " ｜ 最高 " + m.maxlb + " 板" : "");
        b.append(" ｜ 上证 ").append(Fmt.fmt(m.shc, 2)).append("% 创 ").append(Fmt.fmt(m.cybc, 2)).append("%");
        b.append(" ｜ 近两周(5日) ").append(Fmt.fmt(m.mom5, 1)).append("% ").append(mkPhase(m));
        b.append(" ｜ 外围 纳 ").append(Fmt.fmt(m.nas, 1)).append(" 道 ").append(Fmt.fmt(m.dji, 1)).append(" 标 ").append(Fmt.fmt(m.spx, 1))
                .append(" 恒 ").append(Fmt.fmt(m.hsi, 1)).append(" A50 ").append(Fmt.fmt(m.a50, 1));
        return b.toString();
    }

    /** 一行短版：市场分 + 涨跌家数 + 涨跌停 + 连板 */
    static String mkShort(Mk m) {
        if (!m.ok) return "市场数据缺失（接口未返回，相关项不计分）";
        return "市场 " + m.market + " 分 · " + mkPhase(m) + " ｜ 涨 " + m.up + " / 跌 " + m.down
                + " ｜ 涨停 " + m.zt + " / 跌停 " + m.dt
                + (m.maxlb > 0 ? " ｜ 最高 " + m.maxlb + " 板" : "");
    }

    /** 一行补充：指数 + 近两周动量 + 外围 */
    static String mkExtra(Mk m, android.content.Context c) {
        String base = "近两周 " + (m.mom5 > 0 ? "+" : "") + Fmt.fmt(m.mom5, 1) + "% ｜ 纳 " + (m.nas > 0 ? "+" : "") + Fmt.fmt(m.nas, 1)
                + "% ｜ 恒 " + (m.hsi > 0 ? "+" : "") + Fmt.fmt(m.hsi, 1) + "% ｜ A50 " + Num.pct(m.a50, 1);
        // 9.3.1：缓存跨日才多说一句。正常情况下不占位置，一旦拿的是昨天的结构就必须说清楚。
        String sn = c == null ? "" : cacheStaleNote(c);
        return sn.isEmpty() ? base : base + "\n" + sn;
    }

    /** 市场阶段：升温 / 走平 / 退潮（按 5 日动量 + 广度） */
    static String mkPhase(Mk m) {
        int ud = m.up + m.down;
        double br = ud > 0 ? m.up / (double) ud : 0.5;
        if (m.mom5 >= 1 && br >= 0.5) return "升温";
        if (m.mom5 <= -1 || br < 0.35) return "退潮";
        return "走平";
    }

    static JSONObject mkToJson(Mk m) throws Exception {
        JSONObject o = new JSONObject();
        o.put("date", m.date); o.put("ts", m.ts);
        o.put("up", m.up); o.put("down", m.down); o.put("flat", m.flat);
        o.put("zt", m.zt); o.put("dt", m.dt); o.put("maxlb", m.maxlb);
        o.put("up5", m.up5); o.put("dn5", m.dn5);
        o.put("sh", m.sh); o.put("shc", m.shc); o.put("cyb", m.cyb); o.put("cybc", m.cybc);
        o.put("sz", m.sz); o.put("szc", m.szc);
        o.put("kc", m.kc); o.put("kcc", m.kcc);
        o.put("mom5", m.mom5); o.put("nas", m.nas); o.put("dji", m.dji); o.put("spx", m.spx);
        o.put("hsi", m.hsi); o.put("a50", m.a50);
        o.put("market", m.market); o.put("det", m.det); o.put("ok", m.ok);
        return o;
    }

    /** 界面用：从缓存读市场数据（不触发抓取） */
    static int[] ampPos(String code) {
        try {
            double[] c;
            synchronized (CHARC) { c = CHARC.get(code); }
            if (c == null) {
                Object[] ck = KCACHE.get(code);
                if (ck == null) return null;
                c = (double[]) ck[3];
            }
            int n = c == null ? 0 : c.length;
            if (n < 7 || c[n - 2] <= 0 || c[n - 6] <= 0) return null;
            double a = (c[n - 1] / c[n - 2] - 1) * 100;
            double m5 = (c[n - 1] / c[n - 6] - 1) * 100;
            int flag = 0, adj = 0;
            if (a > 7 || m5 > 10) { flag = 1; adj = AMP_UP; }
            else if (a < -7 || m5 < -10) { flag = -1; adj = AMP_DN; }
            return new int[]{(int) Math.round(a * 100), (int) Math.round(m5 * 100), flag, adj};
        } catch (Throwable ignore) { return null; }
    }
    static double stockM20(String code) {
        try {
            double[] c;
            synchronized (CHARC) { c = CHARC.get(code); }
            if (c == null) {
                Object[] ck = KCACHE.get(code);
                if (ck == null) return 0;
                c = (double[]) ck[3];
            }
            int n = c == null ? 0 : c.length;
            if (n < 21 || c[n - 21] <= 0) return 0;
            return (c[n - 1] / c[n - 21] - 1) * 100;
        } catch (Throwable ignore) { return 0; }
    }
    static int marketScore(Mk m) {
        int s = 50;
        int ud = m.up + m.down;
        if (ud > 0) {
            double br = m.up / (double) ud;
            if (br >= 0.65) s += 18;
            else if (br >= 0.55) s += 10;
            else if (br >= 0.45) s += 0;
            else if (br >= 0.35) s -= 10;
            else s -= 18;
        }
        if (m.zt >= 80 && m.dt <= 10) s += 10;
        else if (m.zt >= 50) s += 5;
        else if (m.zt >= 30) s += 2;
        else if (m.zt > 0 && m.zt < 15) s -= 6;
        if (m.dt >= 50) s -= 20;
        else if (m.dt >= 20) s -= 12;
        else if (m.dt >= 10) s -= 5;
        if (m.maxlb >= 5) s += 8;
        else if (m.maxlb >= 4) s += 5;
        else if (m.maxlb > 0 && m.maxlb <= 2) s -= 6;
        double ia = (m.shc + m.cybc) / 2;
        if (ia >= 1) s += 10;
        else if (ia >= 0.3) s += 5;
        else if (ia <= -1) s -= 10;
        else if (ia <= -0.3) s -= 5;
        if (m.mom5 >= 2) s += 8;
        else if (m.mom5 >= 0.5) s += 4;
        else if (m.mom5 <= -2) s -= 8;
        else if (m.mom5 <= -0.5) s -= 4;
        double w = (m.nas + m.dji + m.spx) / 3;
        if (w >= 1) s += 6;
        else if (w <= -1) s -= 8;
        if (m.a50 >= 0.5) s += 4;
        else if (m.a50 <= -0.5) s -= 4;
        if (m.hsi >= 1) s += 3;
        else if (m.hsi <= -1) s -= 3;
        return Math.max(0, Math.min(100, s));
    }
    static int adjCap(int v) {
        if (v > ADJ_CAP) return ADJ_CAP;
        if (v < -ADJ_CAP) return -ADJ_CAP;
        return v;
    }

    static int[] cellRow(int base9, int bq) {
        int row = base9 * 2 + bq;
        if (MKTD[row] >= 30) return MKT18[row];
        int other = base9 * 2 + (bq == 0 ? 1 : 0);
        int a = MKTD[row], b = MKTD[other];
        if (a + b == 0) return MKT18[row];
        int[] out = new int[4];
        for (int k = 0; k < 4; k++) out[k] = (int) Math.round((a * MKT18[row][k] + b * MKT18[other][k]) / (double) (a + b));
        return out;
    }

    static Mk marketFromCache(android.content.Context ctx) {
        String c = Store.marketCache(ctx);
        if (c != null && c.length() > 10) {
            try { return mkFromJson(new JSONObject(c)); } catch (Exception ignore) { }
        }
        return mk;
    }

    static Mk mkFromJson(JSONObject o) {
        Mk m = new Mk();
        m.date = o.optString("date", ""); m.ts = o.optLong("ts", 0);
        m.up = o.optInt("up"); m.down = o.optInt("down"); m.flat = o.optInt("flat");
        m.zt = o.optInt("zt"); m.dt = o.optInt("dt"); m.maxlb = o.optInt("maxlb");
        m.up5 = o.optInt("up5"); m.dn5 = o.optInt("dn5");
        m.sh = o.optDouble("sh"); m.shc = o.optDouble("shc"); m.cyb = o.optDouble("cyb"); m.cybc = o.optDouble("cybc");
        m.sz = o.optDouble("sz"); m.szc = o.optDouble("szc");
        m.kc = o.optDouble("kc"); m.kcc = o.optDouble("kcc");
        m.mom5 = o.optDouble("mom5"); m.nas = o.optDouble("nas"); m.dji = o.optDouble("dji");
        m.spx = o.optDouble("spx"); m.hsi = o.optDouble("hsi"); m.a50 = o.optDouble("a50");
        m.market = o.optInt("market", 50); m.det = o.optString("det", ""); m.ok = o.optBoolean("ok", false);
        return m;
    }

    static void emo(Row r) {
        int e = 40;
        java.util.List<String> d = new ArrayList<String>();
        if (r.bchg > 0) { e += 15; d.add("板块红15"); }
        else if (r.bchg < 0) { e -= 10; d.add("板块绿-10"); }
        if (r.mainr > 1) { e += 15; d.add("主力买15"); }
        else if (r.mainr < -1) { e -= 15; d.add("主力卖-15"); }
        if (r.chgp - r.bchg > 2) { e += 15; d.add("强于板块15"); }
        else if (r.chgp - r.bchg < -2) { e -= 10; d.add("弱于板块-10"); }
        if (r.turn >= 3 && r.turn <= 12) { e += 10; d.add("换手适中10"); }
        else if (r.turn > 20) { e -= 10; d.add("换手过热-10"); }
        else if (r.turn < 1) { e -= 5; d.add("换手清淡-5"); }
        if (r.price > r.ma20) { e += 10; d.add("站上MA20 10"); }
        if (r.volr >= 1.5) { e += 15; d.add("放量" + Fmt.fmt(r.volr, 1) + " 15"); }
        else if (r.volr > 0 && r.volr < 0.7) { e -= 10; d.add("缩量" + Fmt.fmt(r.volr, 1) + "-10"); }
        e = Math.max(0, Math.min(100, e));
        int ms = marketScore(mk);
        r.emoMarket = ms;
        r.emoStock = e;
        r.emo = (int) Math.round(ms * 0.6 + e * 0.4);
        r.emoDet = "市场 " + ms + "（" + mk.det + "）｜个股 " + e + "（" + Fmt.join(d, "  ") + "）";
    }

    /** 按 (结构档, 加分) 的 T+1~T+4 历史上涨胜率（表 20261127-nfq2510571） */
    static int[][][] WR = {
        {   // A 档
                {46, 46, 45, 45},
                {46, 46, 46, 45},
                {46, 46, 46, 46},
                {48, 46, 44, 44},
                {51, 50, 50, 48}
        },
        {   // B 档
                {48, 47, 48, 48},
                {48, 48, 49, 49},
                {55, 53, 52, 49},
                {65, 59, 58, 54},
                {0, 0, 0, 0}
        },
        {   // C 档
                {47, 46, 46, 46},
                {47, 47, 47, 48},
                {61, 65, 68, 68},
                {56, 44, 43, 44},
                {0, 0, 0, 0}
        }
    };
    static int[][] WRN = {
        {170587, 196062, 57465, 14259, 2401},
        {137700, 63647, 2315, 935, 0},
        {3707534, 855152, 1225, 493, 0}
    };
    static int[][] WRB = {
            {47, 46, 46, 46},
            {47, 47, 47, 47},
            {47, 46, 46, 46},
            {49, 46, 45, 44},
            {51, 50, 50, 48}
    };
    /** 近一年窗口体检（最近 250 个交易日，20251118 起；【当日收盘买】口径，毛收益，单位 0.01%）
     *  只做体检展示 + 「近一年同窗口为负就不做」的降级门，不参与净期望计算、不改 ACT_ON。
     *  7.48.0 由 tools/gen_close_tables.py 全样本重算（样本 239388/468462/337903/88313/8078 条）。
     *  与旧表的差别只在窗口起点（20251112→20251118），旧表实际也是收盘口径。 */
    static int[][] RG = {
        {-29, -47, -58, -72},
        {-14, -25, -36, -42},
        {5, 6, -1, -2},
        {34, 48, 51, 42},
        {46, 51, 81, 105},
    };
    /** 同窗口胜率，单位 0.1%（473 = 47.3%） */
    static int[][] RGW = {
        {443, 427, 428, 425},
        {454, 443, 444, 443},
        {474, 472, 466, 464},
        {515, 507, 494, 491},
        {483, 468, 472, 492},
    };
    static int[] RGN = {239388, 468462, 337903, 88313, 8078};
    static int RGD = 250;
    static String RGCUT = "20251118";

    /** 近 250 个交易日「当日收盘买」口径（＝尾盘照价买），加分档 × 窗口，单位 0.01%。
     *  上面 RG 是次日开盘买口径，比收盘口径系统性高 0.2~0.3pp/窗口——拿它判「尾盘买还值不值得」会偏乐观。
     *  v8.9.22 起时效门改用本表，RG 只留作对照展示。来源 winrate.json → ints.R250B。 */
    static int[][] R250B = {
            {-12, -25, -36, -42},
            {1, 2, -1, -2},
            {13, 11, 17, 27},
            {31, 16, -10, -46},
            {49, 6, 54, 67}
    };

    /** 市场档 × 加分档（v7.48.0）：沪深300 20 日涨幅 ±2% 分三档，同格 T+4 净期望（0.01%，当日收盘买）。
     *  15 格 / 样本见 MKT2N / MKT2F=前后半段同号（false 只展示，不做门）。
     *  只做环境体检与「环境不对就降级」，不参与净期望算式、不动 ACT_ON。
     *  7.48.0 由 tools/gen_close_tables.py 全样本重算。旧表（v7.28.33）经复核是 100% 开盘口径
     *  （15/15 逐格复现，偏差 0），与本表平均差 0.31pp —— 那 0.31pp 就是隔夜跳空。 */
    static final int[][] MKT2 = {
            {48, 46, -8, 0, 0},
            {-37, -25, -12, -72, 10},
            {61, 53, 63, -46, 0}};
    static final int[][] MKT2N = {
            {654891, 163865, 4227, 0, 0},
            {2676553, 745387, 44875, 10502, 1487},
            {684377, 205609, 11903, 4325, 0}};
    static final boolean[][] MKT2F = {
            {false, true, false, false, false},
            {true, true, true, true, false},
            {false, true, true, true, false}};
    static final String[] MKT2LB = {"跌<-2%", "平-2~+2%", "涨>+2%"};

    /** 当前市场档：0 跌 / 1 平 / 2 涨（-1 = 沪深300 还没取到）
     *  8.21.1：st[2] 是「20 日涨幅 ×10000」，即百分数（2.50 表示 +2.50%）。
     *  MKT2 表按 ±2% 建（gen_close_tables.py 用小数 0.02 = 2%），
     *  这里原来拿 0.02 去比百分数，实际成了 ±0.02%——平市档只剩 0.2% 样本，
     *  「平市+加分≤1 不做」从未触发，「涨市+加分≥3 不做」却在涨幅 0.02% 以上全触发。已改正。 */

    // 8.44.0：原来的「市场环境门（1=不做/0=不拦）」已删除，判定并进 EnvScore（新文件）。
    // 这里只留注释说明去向，避免以后有人照着旧注释又加回一道闸。

    /** 近一年同窗口毛期望（0.01%）；该档样本 <30 返回 Integer.MIN_VALUE（缺数据，不要当 0）
     *  v8.9.22：改用 R250B（当日收盘买口径）——用户是尾盘照价买，用开盘口径判时效会偏乐观。 */
    static int recentExp(int t1, int bonus, int h) {
        // 9.0.0：同一套逻辑，只换样本窗。W6E 有这一档就直接用（n>0 才算有数据）；
        // 选的是短窗而该格在短窗里没票时返回缺数据，不悄悄回落到 250 日——那会让窗口名骗人。
        if (W6E != null && WIN >= 0 && WIN < W6E.length && t1 >= 0 && t1 <= 2 && bonus >= 0 && bonus <= 4) {
            int n6 = W6N[WIN][t1][bonus];
            if (n6 > 0 && W6E[WIN][t1][bonus] != null) return W6E[WIN][t1][bonus][h];
            if (WIN < 5) return Integer.MIN_VALUE;
        }
        // 8.19.4：以前签名是 (bi, h)，页面传 (主窗口, 窗口-1)——把「窗口号」当「加分档」，
        // T+4 永远读加分4那一行（内置表 +124 → 体检恒为 +1.09%）。现在按 结构档×加分档×窗口 取。
        if (bonus < 0 || bonus > 4 || h < 0 || h > 3) return Integer.MIN_VALUE;
        if (t1 >= 0 && t1 <= 2 && R250EXP != null && R250EXP.length == 3 && R250EXP[t1] != null
                && WRN != null && WRN.length == 3 && WRN[t1] != null && WRN[t1].length > bonus
                && WRN[t1][bonus] >= 30)
            return R250EXP[t1][bonus][h];
        if (R250B == null || R250B.length < 5 || R250B[bonus] == null || R250B[bonus].length < 4)
            return Integer.MIN_VALUE;
        return R250B[bonus][h];
    }

    /** 近一年同格样本量（0 = 缺数据） */
    static int recentN(int t1, int bonus) {
        // 9.0.0：样本窗口是全局口径，先按当前档取；该档没有样本就报 0（缺数据），不借全样本的量
        if (W6N != null && WIN >= 0 && WIN < W6N.length && t1 >= 0 && t1 <= 2 && bonus >= 0 && bonus <= 4) {
            int n6 = W6N[WIN][t1][bonus];
            if (n6 > 0 || WIN < 5) return n6;
        }
        if (t1 >= 0 && t1 <= 2 && WRN != null && WRN.length == 3 && WRN[t1] != null
                && WRN[t1].length > bonus) return WRN[t1][bonus];
        if (RGN != null && RGN.length > bonus) return RGN[bonus];
        return 0;
    }

    /** 结构档字母 → 行号 0/1/2 */
    static int t1idx(String t1) { return "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2); }

    /** 近一年同窗口「次日开盘买」口径毛期望（只作展示对照，不参与判定） */
    static int recentOpenExp(int bi, int h) {
        if (RG == null || RG.length < 5 || bi < 0 || bi > 4) return Integer.MIN_VALUE;
        if (RGN == null || RGN.length < 5 || RGN[bi] < 30) return Integer.MIN_VALUE;
        if (h < 0 || h > 3) return Integer.MIN_VALUE;
        return RG[bi][h];
    }

    /** 近一年同窗口净期望（0.01%，已扣双边成本） */
    static int recentNet(int t1, int bonus, int h) {
        int g = recentExp(t1, bonus, h);
        return g == Integer.MIN_VALUE ? Integer.MIN_VALUE : g - COST;
    }

    /** 收缩后胜率（向加分档收缩，样本 <200 的格子用这张）（表 20261127-nfq2510571） */
    static int[][][] WS = {
        {   // A 档
            {46, 45, 44, 44},
            {46, 46, 46, 45},
            {48, 48, 48, 47},
            {49, 47, 46, 46},
            {49, 42, 42, 40},
        },
        {   // B 档
            {47, 46, 47, 46},
            {47, 47, 48, 47},
            {48, 48, 49, 49},
            {46, 47, 47, 49},
            {47, 38, 40, 45},
        },
        {   // C 档
            {47, 46, 46, 46},
            {47, 47, 47, 47},
            {48, 48, 48, 49},
            {49, 48, 47, 49},
            {49, 42, 42, 44},
        },
    };
    /** 同格子期望收益（收盘口径），单位 0.01%（63 = +0.63%）（表 20261127-nfq2510571） */
    /** 8.20.3：格均值涨幅/跌幅（0.01%），来自 winrate2 的 up/dn；用于盈亏平衡胜率与中位估算 */
    static int[][][] WUP = null, WDN = null;
    /** 8.21.0：事件级真中位数（%）与最差10%均值（%）[结构档][加分档][窗口]，缺失为 NaN */
    static double[][][] MED = null, CV10 = null;
    /** 8.21.0：各格参与中位计算的样本数 [结构档][加分档] */
    static int[][] MN = null;
    /** 8.21.1：样本薄标记 [结构档][加分档]（1=SE 超过成本量级，只展示不参与可做） */
    static int[][] THIN = null;
    /** 8.31.0：超额（0.01%）与它的按日聚类 SE [结构档][加分档][窗口]，随每日表下发 */
    static int[][][] ALPHA_SE = null;

    /** 8.21.1：各窗口按 SE 判据所需样本量 T+1..T+4 */
    static int[] NEEDN = null;
    /** 8.31.0：下列表全部随每日 wr_zigzag.json 下发，不再吃打包那天的常量。
     *  缺字段（老 APK 拉了新表 / 表里没有）时对应 XXX_OK 为 false，页面显示「待刷新」。 */
    static boolean ALPHA_OK = false, MED_OK = false, BH_OK = false, PC_OK = false, WRL_OK = false;
    /** 8.31.0：成本后胜率 P(收益>成本)（0.1%）[结构档][加分档][窗口] */
    static int[][][] PCOST = null;
    /** 8.31.0：胜率的按日聚类 95% 区间（0.1%）——同日事件高度相关，Wilson 会窄 3~6 倍 */
    static int[][][] WRLO = null, WRHI = null;
    /** 8.31.0：双边成本（%） */
    static final double COST_PCT = 0.15;

    /** 8.32.0：分桶实测超额表（量比5档×涨幅5档×T+1~T+4），两套口径各一份，随每日表热更新。
     *  单位与产线 JSON 相同：alp/med 是百分数（%），不是 0.01% 整数。 */
    static double[][][] BUCKET_ALP = null;    // [vr档][ch档][窗口]
    static double[][][] BUCKET_MED = null;
    static int[][][] BUCKET_BH = null;
    static double[] BUCKET_VR_EDGES = null, BUCKET_CH_EDGES = null;
    static String[] BUCKET_VR_LBL = null, BUCKET_CH_LBL = null;
    static boolean BUCKET_OK = false;
    static String BUCKET_VER = "";              // 8.32.1：分桶表版本号，设置页显示「用的是哪一份」

    /** 8.32.0：弱市闸门（regime.json，两套口径共用）。表缺失时 REGIME_OK=false，默认放行。 */
    static boolean REGIME_OK = false, REGIME_WEAK = false;
    /** 10.7.41：宽度是按多少只票算出来的（regime.json 的 stocks 字段，界面要能交代口径） */
    static int REGIME_STOCKS = 0;
    static double REGIME_BREADTH = Double.NaN, REGIME_THRESHOLD = 0.40;
    static String REGIME_DATE = "";


    static int[][][] WEXP = {
        {   // A 档
                {7, 11, 14, 15},
                {6, 8, 10, 6},
                {10, 10, 11, 11},
                {18, -5, -23, -39},
                {39, 45, 67, 70}
        },
        {   // B 档
                {7, 11, 15, 23},
                {8, 17, 25, 32},
                {51, 49, 45, 36},
                {160, 133, 92, -4},
                {0, 0, 0, 0}
        },
        {   // C 档
                {1, 1, 3, 7},
                {4, 12, 15, 16},
                {142, 292, 404, 512},
                {38, -37, -48, -30},
                {0, 0, 0, 0}
        }
    };
    /** 8.26.0：超额 alpha（0.01%）= 该格 T+h 均值 − **该事件当日**全样本 T+h 均值（按天加权）。
     *  回答「这个正期望里有多少是选股给的、多少是当天行情给的」——
     *  实测 A2 T+4 的 +0.91% 里有 +0.76% 是当日行情，只剩 +0.15% 是结构档自己挣的；
     *  C1/B2 的 alpha 只有 +0.04%/+0.00%，显示值几乎全是 beta。样本同 WEXP（557 个交易日）。 */
    static int[][][] ALPHA = {
        {   // A 档
                {-8, -18, -24, -31},
                {-5, -14, -20, -29},
                {0, -18, -28, -42},
                {6, -36, -72, -101},
                {42, 39, 43, 44}
        },
        {   // B 档
                {0, 2, 2, 5},
                {-2, -4, -4, -1},
                {4, -19, -23, -44},
                {31, -160, -242, -260},
                {0, 0, 0, 0}
        },
        {   // C 档
                {-1, -1, -1, -1},
                {-2, -2, -3, -2},
                {-6, -18, 8, 25},
                {-66, -135, -150, -156},
                {0, 0, 0, 0}
        }
    };
    /** 8.26.0：事件级真中位（%），与 WEXP 同一样本同一格。
     *  均值回答「全都做一遍的总账」，中位回答「典型一笔」——两者并列才不误导：
     *  60 格里 58 格中位 < 均值，扣 0.15% 成本后没有一格中位为正。 */
    static double[][][] MEDB = {
        {   // A 档
            {-0.26, -0.48, -0.71, -0.86},
            {-0.17, -0.30, -0.38, -0.49},
            {-0.04, -0.13, -0.15, -0.24},
            {-0.09, -0.22, -0.38, -0.58},
            {0.00, -1.17, -1.44, -2.25},
        },
        {   // B 档
            {0.00, -0.20, -0.14, -0.20},
            {0.00, -0.12, -0.07, -0.10},
            {0.00, 0.00, 0.00, 0.05},
            {-0.16, -0.12, -0.18, 0.00},
            {-0.82, -1.40, -1.82, -0.28},
        },
        {   // C 档
            {0.00, -0.19, -0.17, -0.23},
            {0.00, -0.09, -0.08, -0.10},
            {0.00, 0.00, 0.00, 0.00},
            {0.00, -0.08, -0.21, -0.11},
            {-0.08, -0.99, -1.15, -1.36},
        },
    };

    /** 次日开盘追的上涨胜率（0.1%），8.23.0 起由表直算 */
    static int[][][] OWR = {
        {   // A 档
                {48, 47, 47, 47},
                {48, 47, 47, 46},
                {48, 47, 47, 46},
                {52, 49, 47, 46},
                {50, 51, 51, 49}
        },
        {   // B 档
                {49, 48, 48, 48},
                {49, 49, 49, 49},
                {58, 56, 54, 52},
                {72, 65, 61, 58},
                {0, 0, 0, 0}
        },
        {   // C 档
                {48, 47, 47, 47},
                {47, 47, 48, 48},
                {64, 70, 71, 72},
                {66, 62, 57, 55},
                {0, 0, 0, 0}
        }
    };
    /** 次日开盘追（错过尾盘才用）：open 买 → T+N 收盘卖，0.01%。8.23.0 起由表直算，不再是打包常量 */
    static int[][][] OEXP = {
        {   // A 档
                {24, 30, 33, 33},
                {19, 23, 23, 19},
                {30, 31, 33, 32},
                {77, 66, 49, 32},
                {46, 61, 86, 86}
        },
        {   // B 档
                {15, 19, 23, 30},
                {16, 24, 32, 40},
                {96, 101, 95, 87},
                {280, 275, 233, 137},
                {0, 0, 0, 0}
        },
        {   // C 档
                {8, 8, 9, 12},
                {7, 15, 18, 18},
                {188, 344, 464, 569},
                {245, 198, 196, 210},
                {0, 0, 0, 0}
        }
    };

    /** 按加分档查 T+1~T+4 的历史上涨胜率。
     *  第 49 轮：结构档 t1 归零（142,391 样本，A/B/C 三档 T+4 净期望 −0.01/−0.01/+0.03%，前后半段还翻符号），
     *  胜率不再按 t1 分档，只用加分档表 WRB。g 参数保留以兼容调用点。 */
    static int[] winRate(String g, int bonus) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        return WRB[bi];
    }


    static final String[] VPNAME = {"其他", "缩量涨停", "缩量大涨", "放量"};

    // ---- 线上表热更新：APK 内置表只是兜底，装完后每天可换新表 ----
    /** 当前生效的表版本（内置或线上） */
    static String TBL_VER = "20261127-nfq2510571";
    /** 8.19.4：B 档安全边际（%），来自线上表 params.st_b_fail（严格笔 10，6% 阈值 0） */
    static double ST_B_FAIL = 0;
    /** 8.18.0：当前容器里这份判定表属于哪个口径（"zigzag" / "strict"；空串=APK 内置常量）。
     *  切换口径时若该口径的表还没拉下来，页面据此提示「该口径判定表未加载」，
     *  不许拿另一套的数字冒充。 */
    static String WR_CAL = "";
    /** 全样本 T+1 基线，单位 0.1pp（477 = 47.7%） */
    static int BASE_OV = 477;
    /** v9.0.0：结构档×加分档 近 250 日格子净期望（0.01%，3×5×4），来源 winrate.json ints.R250EXP。
     *  与电脑端 CELL_R250、服务器 pick.py 同一张表——可做判定只认这一张，WEXP 全样本表只作对照。 */
    /** 8.29.0：60 格多重比较（Benjamini-Hochberg）校正后的「同池同期超额」显著性。
     *  值 = 0 不显著 / ±1 FDR0.10 显著 / ±2 FDR0.05 显著，正负号 = alpha 方向（+ 表示强于同一交易日全样本平均）。
     *  超额 = 本格收益 − 当日全样本同窗口均值（剥掉当日行情与创业板 beta），按日聚合后做日级 t 检验。
     *  结论：FDR0.05 下 16 格显著、**全部为负**（加分3/4 与 A|0、A|1 的 T+4），没有一格显著为正——
     *  即净期望为正的格子靠的是行情，不是选股。来源 bh_8290.py / bh_8290.json（表 20261127-nfq2510571）。 */
    static int[][][] BHSIG = {
        {   // A 档
            {0, 0, -1, -2},
            {0, 0, 0, -2},
            {0, 0, 0, -1},
            {-2, -2, -2, -2},
            {0, 0, -2, 0},
        },
        {   // B 档
            {0, 0, 0, 0},
            {0, 0, 0, 0},
            {0, 0, 0, 0},
            {0, 0, 0, 0},
            {0, 0, 0, 0},
        },
        {   // C 档
            {0, 0, -1, -2},
            {0, 0, 0, 0},
            {0, 0, 0, 0},
            {-2, -2, -2, -2},
            {-2, -2, -2, -2},
        },
    };

    /** 8.29.0：本格在 60 格多重比较（BH）校正后的「同池同期超额」显著性。
     *  0 不显著 / ±1 FDR10 显著 / ±2 FDR5 显著；负值＝比当日同池平均更差。 */
    static int bhOf(String g, int b, String hold) {
        int gi = "A".equals(g) ? 0 : ("B".equals(g) ? 1 : 2);
        int k = holdIdx(hold);
        if (BHSIG == null || gi > 2 || b < 0 || b > 4 || k < 1 || k > 4) return 0;
        return BHSIG[gi][b][k - 1];
    }

    /** 8.41.0：内置一份近 250 日「分数×结构档」期望（0.01%，当日收盘买），离线也能按新口令查表；
     *  拉到线上 winrate.json 时仍以线上为准。B 档只有 0~3、C 档只有 0~2，缺格补 0 并由 WRN=0 兜住「无样本」。 */
    static int[][][] R250EXP = {
        {   // A 档
                {0, -4, -9, -20},
                {10, 11, 10, 8},
                {15, 15, 23, 32},
                {35, 31, 13, -20},
                {49, 6, 54, 67}
        },
        {   // B 档
                {-7, -19, -28, -34},
                {-9, -18, -18, -10},
                {-6, -51, -74, -74},
                {160, 133, 92, -4},
                {0, 0, 0, 0}
        },
        {   // C 档
                {-12, -26, -37, -42},
                {0, 2, -3, -4},
                {142, 292, 404, 512},
                {38, -37, -48, -30},
                {0, 0, 0, 0}
        }
    };

    /** 8.27.0：市况漂移（0.01%，[h0,h1,h3]）= 近20日全样本均值 − 近250日全样本均值，来源 winrate.json ints.DRIFT。
     *  只给 T+4（b3）与隔夜（b4）做水平校准（×0.5）；b1/b2 不校准——回放显示这两档的高估是结构性的，
     *  漂移归零要外推到 λ=1.5~3.5，不成立。只改展示与判定数值，不动 ACT_ON，也不参与选持有期。 */
    static int[] DRIFT = null;
    static int DRIFT_DATE = 0;
    static final double DRIFT_LAM = 0.5;

    /** 该档该持有期的市况漂移（0.01%，已乘收缩系数）；只有加分3 的 T+4 与加分4 的隔夜 T+1 生效 */
    static int driftOf(int bi, int k) {
        if (DRIFT == null || DRIFT.length < 3) return 0;
        // 8.27.0 只校准回放验证过的两格：加分3 的 T+4（h=3）、加分4 的隔夜 T+1（h=0）。
        // 其余窗口（含 A|3 的 T+3 argmax）没有 λ 扫描证据，一律不动，避免用未验证的修正去改名单。
        if (bi == 3 && k == 4) return (int) Math.round(DRIFT[2] * DRIFT_LAM);
        if (bi == 4 && k == 1) return (int) Math.round(DRIFT[0] * DRIFT_LAM);
        return 0;
    }

    /** 近 30 个交易日 T+1 基线，单位 0.1pp（弱市里 48% 的票其实是超额 +6.8pp） */
    static int BASE_30 = 413;
    static String BASE_DAY = "20261019";

    /** 用线上表覆盖内置常量；成功返回版本号，格式不对返回 null（不动内置表） */
    /** 三档按样本量加权的格均值涨幅/跌幅（%），无表返回 null */
    static double[] upDn(int bi, int band) {
        if (WUP == null || WDN == null || WRN == null) return null;
        int b = Math.max(0, Math.min(4, bi)), h = Math.max(0, Math.min(3, band - 1));
        double su = 0, sd = 0, w = 0;
        for (int g = 0; g < 3; g++) {
            int n = WRN[g][b];
            if (n <= 0) continue;
            su += WUP[g][b][h] * n; sd += WDN[g][b][h] * n; w += n;
        }
        if (w <= 0) return null;
        return new double[]{su / w / 100.0, sd / w / 100.0};   // %
    }

    /** 盈亏平衡胜率（%）：|dn|/(up+|dn|)；无表返回 -1 */
    static double bpPct(int bi, int band) {
        double[] ud = upDn(bi, band);
        if (ud == null || ud[0] + Math.abs(ud[1]) <= 0) return -1;
        return Math.abs(ud[1]) / (ud[0] + Math.abs(ud[1])) * 100;
    }

    /** 粗估中位期望（0.01%）：盈利段按 0.6 折（A股短线右偏），亏损段按均值。仅作提示，非真值 */
    static int expMedEst(int bi, int band) {
        double[] ud = upDn(bi, band);
        if (ud == null) return Integer.MIN_VALUE;
        double wr = 0, w = 0;
        int b = Math.max(0, Math.min(4, bi)), h = Math.max(0, Math.min(3, band - 1));
        for (int g = 0; g < 3; g++) {
            int n = WRN[g][b];
            if (n <= 0) continue;
            wr += WR[g][b][h] / 10.0 * n; w += n;
        }
        if (w <= 0) return Integer.MIN_VALUE;
        double p = wr / w / 100.0;
        double est = p * 0.6 * ud[0] - (1 - p) * Math.abs(ud[1]);
        return (int) Math.round(est * 100);
    }

    /** 8.21.0：真中位有效？（该格有样本且非 NaN） */
    static boolean medIsTrue(int bi, int band) {
        return medSum(bi, band) != null;
    }

    static double[] medSum(int bi, int band) {
        if (MED == null) return null;
        int b = Math.max(0, Math.min(4, bi)), h = Math.max(0, Math.min(3, band - 1));
        double s = 0, w = 0;
        for (int g = 0; g < 3; g++) {
            double v = MED[g][b][h];
            if (v != v) continue;                       // NaN 跳过
            int n = MN == null ? 0 : MN[g][b];
            if (n <= 0) continue;
            s += v * n;
            w += n;
        }
        return w > 0 ? new double[]{s / w, w} : null;
    }

    /** 8.21.0：中位期望（0.01%）：有事件级真值用真值，没有回落 8.20.3 的估算 */
    static int expMed(int bi, int band) {
        double[] ms = medSum(bi, band);
        if (ms != null) return (int) Math.round(ms[0] * 100);
        return expMedEst(bi, band);
    }

    /** 8.21.0：该格中位对应的样本量（万例以下照实显示）；无真值返回 0 */
    static int medN(int bi, int band) {
        double[] ms = medSum(bi, band);
        return ms == null ? 0 : (int) Math.round(ms[1]);
    }

    /** 8.21.0：最差 10% 均值（0.01%，负数）；无真值返回 Integer.MIN_VALUE */
    static int cvMed(int bi, int band) {
        if (CV10 == null || MED == null) return Integer.MIN_VALUE;
        int b = Math.max(0, Math.min(4, bi)), h = Math.max(0, Math.min(3, band - 1));
        double s = 0, w = 0;
        for (int g = 0; g < 3; g++) {
            double v = CV10[g][b][h];
            if (v != v) continue;
            int n = MN == null ? 0 : MN[g][b];
            if (n <= 0) continue;
            s += v * n;
            w += n;
        }
        return w > 0 ? (int) Math.round(s / w * 100) : Integer.MIN_VALUE;
    }

    /** 8.21.1：该加分档是否样本薄（有样本的结构档全部标薄才算）——薄格只展示，不参与可做 */
    static boolean thinCell(int bi) {
        if (THIN == null) return false;
        int b = Math.max(0, Math.min(4, bi));
        boolean any = false;
        for (int g = 0; g < 3; g++) {
            int n = MN == null ? 0 : MN[g][b];
            if (n <= 0) continue;
            any = true;
            if (THIN[g][b] == 0) return false;
        }
        return any;
    }

    /** 8.21.1：样本薄所需条数（T+4 窗口），用于页面提示；无表返回 0 */
    static int needN() {
        return (NEEDN == null || NEEDN.length < 4) ? 0 : NEEDN[3];
    }

    /** 隔夜口径：当日收盘买 → 次日开盘卖（T+1）。真值由 tools/gen_oo_bi.py 直算入表（OOWR/OOEXP），
     *  这里只是表缺失时的兜底。全池实测 −0.21% / 胜率 31.3%，15 个格子无一为正——
     *  用户的纪律是「次日冲高才卖」，所以这行的用途是反证「开盘不能直接走」。 */
    static int[][][] OOWR = new int[3][5][4];
    static int[][][] OOEXP = new int[3][5][4];
    static {
        for (int g = 0; g < 3; g++) {
            for (int b = 0; b < 5; b++) {
                OOWR[g][b][0] = 313;   // 31.3%
                OOEXP[g][b][0] = -21;  // −0.21%
            }
        }
    }

    /** 隔夜走一句：净期望 + 胜率 + 该不该开盘就卖（负期望时直接给结论） */
    static String ooTxt(String g, int b) {
        if (OOEXP == null || OOWR == null || OOEXP.length < 3 || OOWR.length < 3) return "";
        int gi = "A".equals(g) ? 0 : ("B".equals(g) ? 1 : 2);
        if (b < 0 || b >= 5) return "";
        int e = OOEXP[gi][b][0];
        int w = OOWR[gi][b][0];
        if (e == 0 && w == 0) return "";
        return "隔夜走（当日收盘买→次日开盘卖）：净 " + (e >= 0 ? "+" : "") + Fmt.fmt(e / 100.0, 2)
                + "% ｜ 胜率 " + Fmt.fmt(w / 10.0, 1) + "%"
                + (e < 0 ? "　→ 别开盘卖，等盘中冲高；分批也一样（全池：开盘卖一半 T+4 −0.04%，整笔 +0.12%）" : "　→ 可开盘走");
    }

    /** 8.46.19：六档样本窗口（判定表 CS/CSL）。纯展示用，不参与任何判定。 */
    static JSONObject CS_WIN;
    static JSONArray CS_LAB;

    // ================= 9.0.0：样本窗口成为全局口径 =================
    // 一套判定逻辑，只换「用多长的样本期算净期望」。WIN 由用户选，所有取数走这里，
    // 判定函数签名一个都不改——这样 20 多个调用点不用动，加窗口也不用改判定。
    static final String[] WIN_KEY = {"r10", "r22", "r66", "r130", "r250", "all"};
    static final String[] WIN_NAME = {"近10日", "近22日", "近66日", "近130日", "近250日", "全样本"};
    static final String[] WIN_DAY = {"10 个交易日", "22 个交易日", "66 个交易日", "130 个交易日", "250 个交易日", "全部交易日"};
    // 9.0.2：默认 近250日（下标 4），不是全样本。8.x 的判定一直读 R250EXP，
    // 默认成 all 会把「默认口径」从 250 日悄悄换成两年，60 个格×期里有 27 个正负号会翻——那是行为变更，不是展示。
    static int WIN = 4;
    static int[][][][] W6E;                   // [档][结构档][加分档][持有期] 净期望 0.01%
    static int[][][][] W6A;                   // 同池超额 0.01%
    static int[][][][] W6M;                   // 净中位 0.01%
    static int[][][] W6N;                     // 笔数
    static int[][][] W6D;                     // 覆盖交易日数

    static String applyWr(String json) {
        try {
            JSONObject j = new JSONObject(json);
            String v = j.optString("version", "");
            int[][][] wr = r3(j.optJSONArray("WR"));
            int[][][] ws = r3(j.optJSONArray("WS"));
            int[][][] we = r3(j.optJSONArray("WEXP"));
            int[][] wrn = r2(j.optJSONArray("WRN"));
            int[][] vpw = r2(j.optJSONArray("vpwr"));
            int[] vpn = r1(j.optJSONArray("vpn"));
            int[] vpx = r1(j.optJSONArray("vpex"));
            if (v.isEmpty() || wr == null || wr.length != 3 || ws == null || we == null) return null;
            if (wrn == null || wrn.length != 3 || vpw == null || vpw.length < 4) return null;
            WR = wr; WS = ws; WEXP = we; WRN = wrn;
            int[][][] owr = r3(j.optJSONArray("OWR"));
            int[][][] oex = r3(j.optJSONArray("OEXP"));
            int[][][] r25e = r3(j.optJSONArray("R250EXP"));
            if (r25e != null && r25e.length == 3) R250EXP = r25e;
            int[] drf = r1(j.optJSONArray("DRIFT"));
            if (drf != null && drf.length == 3) {
                DRIFT = drf;
                DRIFT_DATE = j.optInt("DRIFT_DATE", 0);
            }
            if (owr != null && owr.length == 3) OWR = owr;
            if (oex != null && oex.length == 3) OEXP = oex;
            int[][][] oowr = r3(j.optJSONArray("OOWR"));
            int[][][] ooex = r3(j.optJSONArray("OOEXP"));
            if (oowr != null && oowr.length == 3) OOWR = oowr;
            if (ooex != null && ooex.length == 3) OOEXP = ooex;
            int[][] rg = r2(j.optJSONArray("rg"));
            int[][] rgw = r2(j.optJSONArray("rgw"));
            int[] rgn = r1(j.optJSONArray("rgn"));
            if (rg != null && rg.length == 5 && rgw != null && rgw.length == 5
                    && rgn != null && rgn.length == 5) {
                RG = rg; RGW = rgw; RGN = rgn;
                RGD = j.optInt("rgdays", RGD);
                String rc = j.optString("rgcut", RGCUT);
                if (!rc.isEmpty()) RGCUT = rc;
            }
            int[][] r25 = r2(j.optJSONArray("R250B"));
            if (r25 != null && r25.length == 5) R250B = r25;
            int[][] wrb = r2(j.optJSONArray("WRB"));
            if (wrb != null && wrb.length == 5) WRB = wrb;
            VPWR = vpw;
            if (vpn != null && vpn.length >= 4) VPN = vpn;
            if (vpx != null && vpx.length >= 4) VPEX = vpx;
            BASE_OV = j.optInt("base", BASE_OV);
            BASE_30 = j.optInt("base30", BASE_30);
            BASE_DAY = j.optString("baseday", BASE_DAY);
            TBL_VER = v;
            WR_CAL = j.optString("caliber", "");
            JSONObject pp = j.optJSONObject("params");
            ST_B_FAIL = pp == null ? 0 : pp.optDouble("st_b_fail", 0);
        try {
            JSONArray a1 = j.optJSONArray("WUP"), a2 = j.optJSONArray("WDN");
            if (a1 != null && a2 != null) {
                int[][][] u = new int[3][5][4], d = new int[3][5][4];
                for (int g = 0; g < 3 && g < a1.length(); g++) {
                    JSONArray r1 = a1.getJSONArray(g), r2 = a2.getJSONArray(g);
                    for (int b = 0; b < 5; b++) {
                        JSONArray c1 = r1.getJSONArray(b), c2 = r2.getJSONArray(b);
                        for (int h = 0; h < 4; h++) {
                            u[g][b][h] = c1.optInt(h); d[g][b][h] = c2.optInt(h);
                        }
                    }
                }
                WUP = u; WDN = d;
            }
        } catch (Throwable ignore) { }
        try {
            JSONArray m1 = j.optJSONArray("MED"), m2 = j.optJSONArray("CV10"), m3 = j.optJSONArray("MN");
            if (m1 != null) {
                double[][][] md = new double[3][5][4], cv = new double[3][5][4];
                for (int g = 0; g < 3; g++)
                    for (int b = 0; b < 5; b++)
                        for (int h = 0; h < 4; h++) { md[g][b][h] = Double.NaN; cv[g][b][h] = Double.NaN; }
                for (int g = 0; g < 3 && g < m1.length(); g++) {
                    JSONArray r1 = m1.getJSONArray(g);
                    JSONArray r2 = (m2 != null && g < m2.length()) ? m2.optJSONArray(g) : null;
                    for (int b = 0; b < 5 && b < r1.length(); b++) {
                        JSONArray c1 = r1.getJSONArray(b);
                        JSONArray c2 = (r2 != null && b < r2.length()) ? r2.optJSONArray(b) : null;
                        for (int h = 0; h < 4 && h < c1.length(); h++) {
                            if (!c1.isNull(h)) md[g][b][h] = c1.optDouble(h);
                            if (c2 != null && h < c2.length() && !c2.isNull(h)) cv[g][b][h] = c2.optDouble(h);
                        }
                    }
                }
                int[][] nn = new int[3][5];
                if (m3 != null) for (int g = 0; g < 3 && g < m3.length(); g++) {
                    JSONArray r = m3.getJSONArray(g);
                    for (int b = 0; b < 5 && b < r.length(); b++) nn[g][b] = r.optInt(b);
                }
                MED = md; CV10 = cv; MN = nn; MED_OK = true;
            }
        } catch (Throwable ignore) { }
        // 8.31.0：超额 / 超额SE / 成本后胜率 / 按日聚类区间 / 多重比较结论，全部读每日表。
        // 这几项以前是打包那天的硬编码常量（ALPHA、MEDB、BHSIG），样本一更新就对不上：
        // 审计时发现 60 格里有 11 格符号已反、平均偏差 15bp（正好一个双边成本）。
        try {
            int[][][] a1 = r3(j.optJSONArray("ALPHA"));
            if (a1 != null && a1.length == 3) { ALPHA = a1; ALPHA_OK = true; }
            int[][][] a2 = r3(j.optJSONArray("ALPHA_SE"));
            if (a2 != null && a2.length == 3) ALPHA_SE = a2;
        } catch (Throwable ignore) { }
        try {
            int[][][] p1 = r3(j.optJSONArray("PCOST"));
            if (p1 != null && p1.length == 3) { PCOST = p1; PC_OK = true; }
        } catch (Throwable ignore) { }
        try {
            int[][][] w1 = r3(j.optJSONArray("WRLO")), w2 = r3(j.optJSONArray("WRHI"));
            if (w1 != null && w2 != null && w1.length == 3 && w2.length == 3) {
                WRLO = w1; WRHI = w2; WRL_OK = true;
            }
        } catch (Throwable ignore) { }
        try {
            int[][][] b1 = r3(j.optJSONArray("BHSIG"));
            if (b1 != null && b1.length == 3) { BHSIG = b1; BH_OK = true; }
        } catch (Throwable ignore) { }

        try {
            JSONArray t1 = j.optJSONArray("THIN"), t2 = j.optJSONArray("NEED");
            if (t1 != null) {
                int[][] th = new int[3][5];
                for (int g = 0; g < 3 && g < t1.length(); g++) {
                    JSONArray r = t1.getJSONArray(g);
                    for (int b = 0; b < 5 && b < r.length(); b++) th[g][b] = r.optInt(b);
                }
                THIN = th;
            }
            if (t2 != null) {
                int[] nd = new int[t2.length()];
                for (int h = 0; h < nd.length; h++) nd[h] = t2.optInt(h);
                NEEDN = nd;
            }
        } catch (Throwable ignore) { }

        // 8.46.19：六档样本窗口（判定表 CS/CSL）。只做展示，不读进任何判定链路。
        try {
            JSONObject cs = j.optJSONObject("CS");
            JSONArray csl = j.optJSONArray("CSL");
            if (cs != null && cs.length() > 0 && csl != null && csl.length() > 0) {
                CS_WIN = cs;
                CS_LAB = csl;
                buildWin6(cs, csl);
            }
        } catch (Throwable ignore) { }

            return v;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 9.0.0：把 CS/CSL 摊成按 [档][结构档][加分档][持有] 索引的数组，判定就不用每格拼字符串查表。 */
    static void buildWin6(JSONObject cs, JSONArray csl) {
        try {
            int W = csl.length();
            W6E = new int[W][3][5][];
            W6A = new int[W][3][5][];
            W6M = new int[W][3][5][];
            W6N = new int[W][3][5];
            W6D = new int[W][3][5];
            for (int w = 0; w < W; w++) {
                String key = csl.optString(w);
                for (int gi = 0; gi < 3; gi++) {
                    String g = gi == 0 ? "A" : (gi == 1 ? "B" : "C");
                    for (int b = 0; b < 5; b++) {
                        JSONObject c = cs.optJSONObject(g + "|" + b);
                        if (c == null) continue;
                        JSONObject o = c.optJSONObject(key);
                        if (o == null) continue;
                        W6E[w][gi][b] = arr4(o.optJSONArray("e"));
                        W6A[w][gi][b] = arr4(o.optJSONArray("a"));
                        W6M[w][gi][b] = arr4(o.optJSONArray("m"));
                        W6N[w][gi][b] = o.optInt("n");
                        W6D[w][gi][b] = o.optInt("d");
                    }
                }
            }
        } catch (Throwable t) {
            W6E = null; W6N = null;   // 形状不对就整体退回 8.x 的 250 日口径，页面不崩
        }
    }

    static int[] arr4(JSONArray a) {
        if (a == null || a.length() < 4) return null;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) o[i] = (int) Math.round(a.optDouble(i));
        return o;
    }

    /** 当前窗口名（页面标题/说明用） */
    static String winName() { return WIN >= 0 && WIN < WIN_NAME.length ? WIN_NAME[WIN] : "全样本"; }

    /** 当前窗口覆盖的交易日数（0 = 该格在该窗没样本） */
    static int winDays(int gi, int bi) {
        if (W6D == null || WIN < 0 || WIN >= W6D.length) return 0;
        return W6D[WIN][Math.max(0, Math.min(2, gi))][Math.max(0, Math.min(4, bi))];
    }

    /** 切换样本窗口：只改全局标记 + 落盘，不重算数据（数据是现成的六档）。 */
    static void setWin(android.content.Context c, int w) {
        WIN = Math.max(0, Math.min(5, w));
        Store.prefs(c).edit().putInt("win_idx", WIN).apply();
    }

    static void syncWin(android.content.Context c) {
        int v = Store.prefs(c).getInt("win_idx", 4);
        WIN = (v >= 0 && v <= 5) ? v : 5;
    }

    /** 8.46.19：某格（如 "A|2"）的六档样本窗口数据；没有返回 null，页面整块不画。 */
    static JSONObject cellWin(String cell) {
        if (CS_WIN == null || cell == null || cell.isEmpty()) return null;
        return CS_WIN.optJSONObject(cell);
    }

    /** 8.46.19：窗口键顺序（r10/r22/r66/r130/r250/all），由表带下来，前端不写死。 */
    static JSONArray cellWinLabels() { return CS_LAB; }

    // ================= 9.1.6：两套口径各一份净期望表 =================
    // 6% 阈值页读 wr_zigzag + stock_net_zigzag；严格笔页读 wr_strict + stock_net_strict。
    // 判定链路本来就跟口径走，净期望现在也跟口径走，两页各自自洽；表里 caliber 对不上就不画，宁可空着。
    static JSONObject NET_CS;
    static JSONArray NET_CSL;
    static int NET_BID = -1;

    static synchronized void loadNetCells(Context c) {
        int d = BID;
        if (NET_BID == d && NET_CS != null) return;
        NET_CS = null;
        NET_CSL = null;
        NET_BID = d;
        String key = d == 1 ? WrSync.K_LIVES : WrSync.K_LIVE;
        String asset = d == 1 ? "wr_strict.json" : "wr_zigzag.json";
        String want = d == 1 ? "strict" : "zigzag";
        String s = null;
        try { s = Store.prefs(c).getString(key, null); } catch (Throwable ignore) { }
        if (s == null || s.trim().isEmpty()) s = WrSync.assetTxt(c, asset);
        try {
            JSONObject j = new JSONObject(s == null ? "" : s.trim());
            String cal = j.optString("caliber", want);
            if (!want.equals(cal)) return;      // 缓存串了口径：不画，等下一次拉表
            JSONObject cs = j.optJSONObject("CS");
            JSONArray csl = j.optJSONArray("CSL");
            if (cs != null && cs.length() > 0 && csl != null && csl.length() > 0) {
                NET_CS = cs;
                NET_CSL = csl;
            }
        } catch (Throwable ignore) { }
    }

    static JSONObject netCellWin(String cell) {
        return NET_CS == null || cell == null || cell.isEmpty() ? null : NET_CS.optJSONObject(cell);
    }

    static JSONArray netCellWinLabels() { return NET_CSL; }

    /** 9.1.0：名单行的结构格子（如 "A|2"）。
     *  服务端 pick.json 行带 cell；本机扫描行只存 t1（0/1/2）与 b，更老的缓存连 cell 都没有——
     *  以前详情页只读 o.optString("cell")，本机行永远为空，六档卡整块 return 不画（问题一）。 */
    static String cellOf(JSONObject o) {
        if (o == null) return "";
        String c = o.optString("cell", "");
        if (!c.isEmpty() && c.indexOf('|') > 0) return c;
        String t1 = o.optString("t1", "").trim();
        int gi;
        if ("A".equals(t1)) gi = 0;
        else if ("B".equals(t1)) gi = 1;
        else if ("C".equals(t1)) gi = 2;
        else gi = o.optInt("t1", -1);
        if (gi < 0 || gi > 2) return "";
        int b = o.has("b") ? o.optInt("b", 0) : o.optInt("bonus", 0);
        if (b < 0 || b > 4) return "";
        return (gi == 0 ? "A" : gi == 1 ? "B" : "C") + "|" + b;
    }

    static int[] r1(JSONArray a) {
        if (a == null) return null;
        int[] o = new int[a.length()];
        for (int i = 0; i < o.length; i++) o[i] = a.optInt(i);
        return o;
    }

    static int[][] r2(JSONArray a) {
        if (a == null) return null;
        int[][] o = new int[a.length()][];
        for (int i = 0; i < o.length; i++) {
            int[] row = r1(a.optJSONArray(i));
            if (row == null) return null;
            o[i] = row;
        }
        return o;
    }

    static int[][][] r3(JSONArray a) {
        if (a == null) return null;
        int[][][] o = new int[a.length()][][];
        for (int i = 0; i < o.length; i++) {
            int[][] m = r2(a.optJSONArray(i));
            if (m == null) return null;
            o[i] = m;
        }
        return o;
    }

    static double[] doubles(JSONArray a) {
        if (a == null) return null;
        double[] o = new double[a.length()];
        for (int i = 0; i < o.length; i++) o[i] = a.optDouble(i);
        return o;
    }

    static String[] strings(JSONArray a) {
        if (a == null) return null;
        String[] o = new String[a.length()];
        for (int i = 0; i < o.length; i++) o[i] = a.optString(i);
        return o;
    }

    /** 本票相对「近 30 日基线」的超额胜率 T+1，单位 0.1pp（正数=强于当前市况） */
    static int excess1(int t1w) {
        return t1w * 10 - BASE_30;
    }

    /** 建议持有窗口上「次日开盘买入」的期望收益，单位 0.01%（63 = +0.63%） */
    /** 双边交易成本（佣金+印花税+滑点），单位 0.01%，即 0.15%。净期望 = 期望 − COST。 */
    static final int COST = 15;

    // ---- 超跌反弹档（口径：不复权重建样本 5,216 只 / 2021-01~2026-11 / 事件按 40 交易日去重）----
    // 数字来源 bt2.json：买法 P1（T+1 开盘直接买）、卖法 S1（到期收盘卖、不设止盈止损）。
    // 基准（全量 669.7 万样本、不抽样）：持 1/2/3 日收盘卖 48.03 / 48.10 / 48.15%，净期望≈0。
    // 之所以不设止盈止损：A 档 +4%/−3% 口径把 70.7%/+5.08% 砍到 60.0%/+1.02%，右尾被剪掉。
    // 之所以不等回踩：A 档回踩 −0.5% 挂单只成 68.7%，胜率掉到 64.3%、净掉到 +3.18%，漏掉的正是最强那批。
    static final String[] HI_TAG = {"", "A急涨超跌", "B温和反弹", "C缩量阴跌", "D中波超跌"};
    static final int[] HI_HOLD = {0, 3, 3, 3, 2};            // 建议持有交易日数（买在 T+1 开盘）
    static final int[] HI_WR = {0, 707, 673, 621, 643};      // 该持有期胜率，单位 0.1%
    static final int[] HI_NET = {0, 508, 379, 136, 250};      // 净期望（已扣双边 0.15%），0.01%
    static final int[] HI_N = {0, 7324, 8748, 1636, 968};    // 事件数（40 交易日去重后）
    // 星级=稳定性，不是收益：B 最稳（最大单月占比 16%，剔除后 T+2~T+4 仍有 52.8~62.9）；
    // A 收益最高但 36% 事件挤在 2024-02，剔除后 T+4 掉到 55.1，故只给 2 星；C 净期望薄、D 样本少。
    // 星级=稳定性，不是收益：B 最稳（2024 剔除后 63.7%/+2.50，且 2025、2026 都能站住）；
    // A 全样本 70.7% 有水分——3,272 个事件占一半挤在 2024 那两波（78.3%/+8.07%），
    // 剔除后只有 62.2%/+1.88、2026 年至今 54.7%/+0.08，故降到 1 星，只当机会不靠它吃饭。
    static final int[] HI_STAR = {0, 1, 3, 2, 2};
    /** 扣掉成本后的净期望（0.01%）。<=0 表示扣成本后不赚钱，不该做。 */
    static int netOf(String t1, int bonus, String hold) {
        return expOf(t1, bonus, hold) - COST;
    }

    /** 8.27.0：展示与判定用的期望 = 原始格均值 + 市况漂移（只对 T+4 / 隔夜档，×0.5）。 */
    static int expOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        return expRaw(t1, bonus, hold) + driftOf(bi, holdIdx(hold));
    }

    /** 8.27.0：原始格均值（不含市况漂移）。选持有期只能用它——漂移会把窗口判断带偏。 */
    static int expRaw(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        // 8.26.0：恢复 t1 分档。原「第 49 轮 t1 归零」是按样本量合并三档，但 C 档占 90%，
        // A 档（7.3%）被淹没：A2 的 alpha +0.15% 与 B2 的 +0.00% 置信区间不重叠，t1 有预测力。
        // 分档优先近 250 日表（cell250），缺表回退全样本 WEXP；样本薄的格由 expShrunk 另做收缩。
        int[] e = cell250(gi, bi);
        if (e == null || e.length < 4) e = WEXP[gi][bi];
        int k = holdIdx(hold);
        return e != null && e.length > k ? e[k] : 0;
    }

    /** hold 字符串 → 0..3 */
    /** 8.46.10：兼容两种写法——"T+4" 与纯数字 "4"。
     *  PickLocal 一直往行里写 `put("hold", 4)`（int），而这里原来只认 "T+4" 字符串，
     *  于是所有读取方都落到 return 0（T+1 列）：列表页按 T+1 排序、按 t1w 显示胜率，
     *  详情页也一度按 T+1 出数。8.46.9 之前 hold 恒为 1，两套写法数值恰好都是 1，
     *  所以一直没暴露；口径一改成 4 就全错位了。 */
    static int holdIdx(String hold) {
        if (hold == null) return 0;
        String h = hold.trim();
        if ("T+2".equals(h) || "2".equals(h)) return 1;
        if ("T+3".equals(h) || "3".equals(h)) return 2;
        if ("T+4".equals(h) || "4".equals(h)) return 3;
        return 0;
    }

    /** 8.46.10：把行里的 hold 统一成 "T+1".."T+4"；认不出返回 "不做"（与 Row.hold 默认值同一套语义）。 */
    static String holdTxt(String hold) {
        if (hold == null) return "不做";
        String h = hold.trim();
        if (h.isEmpty() || "不做".equals(h)) return "不做";
        if (h.startsWith("T+")) return h;
        if ("1".equals(h) || "2".equals(h) || "3".equals(h) || "4".equals(h)) return "T+" + h;
        return "不做";
    }

    /** 8.26.0：该格超额 alpha（0.01%）。与 expOf 并列展示，用来把「行情」从「选股」里剥出来。
     *  8.31.0：优先读每日表下发的 ALPHA；表里没有才回退到内置常量（alphaStale() 会提示「待刷新」）。 */
    static int alphaOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        if (ALPHA == null || ALPHA.length <= gi) return 0;
        int[] a = ALPHA[gi][bi];
        int k = holdIdx(hold);
        return a != null && a.length > k ? a[k] : 0;
    }

    /** 8.31.0：超额是不是还在用内置老常量（表没下发 / 字段缺） */
    static boolean alphaStale() { return !ALPHA_OK; }

    // ---------------- 8.32.0 分桶实测超额表 ----------------
    /** 灌入分桶表（bucket_alpha.json / bucket_alpha_strict.json）。格式不对返回 false，不动现有数据。 */
    static boolean applyBucket(String json) {
        try {
            JSONObject j = new JSONObject(json);
            JSONArray a = j.optJSONArray("alp");
            if (a == null || a.length() != 5) return false;
            double[][][] alp = new double[5][5][4], med = new double[5][5][4];
            int[][][] bh = new int[5][5][4];
            for (int vi = 0; vi < 5; vi++) {
                JSONArray row = a.getJSONArray(vi);
                if (row.length() != 5) return false;
                for (int gi = 0; gi < 5; gi++) {
                    JSONArray cell = row.getJSONArray(gi);
                    if (cell.length() != 4) return false;
                    for (int k = 0; k < 4; k++)
                        alp[vi][gi][k] = cell.isNull(k) ? Double.NaN : cell.getDouble(k);
                }
            }
            JSONArray m = j.optJSONArray("med"), b = j.optJSONArray("bh");
            for (int vi = 0; vi < 5; vi++)
                for (int gi = 0; gi < 5; gi++)
                    for (int k = 0; k < 4; k++) {
                        med[vi][gi][k] = Double.NaN; bh[vi][gi][k] = 0;
                        if (m != null && vi < m.length()) {
                            JSONArray r2 = m.optJSONArray(vi);
                            if (r2 != null && gi < r2.length()) {
                                JSONArray c2 = r2.optJSONArray(gi);
                                if (c2 != null && k < c2.length() && !c2.isNull(k))
                                    med[vi][gi][k] = c2.getDouble(k);
                            }
                        }
                        if (b != null && vi < b.length()) {
                            JSONArray r2 = b.optJSONArray(vi);
                            if (r2 != null && gi < r2.length()) {
                                JSONArray c2 = r2.optJSONArray(gi);
                                if (c2 != null && k < c2.length()) bh[vi][gi][k] = c2.getInt(k);
                            }
                        }
                    }
            JSONObject meta = j.optJSONObject("meta");
            if (meta == null) return false;
            double[] ve = doubles(meta.optJSONArray("vr_edges")), ce = doubles(meta.optJSONArray("ch_edges"));
            String[] vl = strings(meta.optJSONArray("vr_labels")), cl = strings(meta.optJSONArray("ch_labels"));
            if (ve == null || ve.length != 4 || ce == null || ce.length != 4
                    || vl == null || vl.length != 5 || cl == null || cl.length != 5) return false;
            BUCKET_ALP = alp; BUCKET_MED = med; BUCKET_BH = bh;
            BUCKET_VR_EDGES = ve; BUCKET_CH_EDGES = ce;
            BUCKET_VR_LBL = vl; BUCKET_CH_LBL = cl;
            BUCKET_VER = j.optString("version", "");
            BUCKET_OK = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 与 np.digitize 同口径：返回 0..4，边界值归右档（边数 ≤ x 的个数） */
    static int edgeIdx(double x, double[] edges) {
        int i = 0;
        for (double e : edges) if (e <= x) i++;
        return i;
    }

    /** 分桶超额（%）；表没下发或该桶无样本返回 NaN */
    static double bucketAlpOf(double vr, double ch, int holdIdx) {
        if (!BUCKET_OK) return Double.NaN;
        int vi = edgeIdx(vr, BUCKET_VR_EDGES), gi = edgeIdx(ch, BUCKET_CH_EDGES);
        return BUCKET_ALP[vi][gi][holdIdx];
    }

    /** 分桶中位（%）；无样本返回 NaN */
    static double bucketMedOf(double vr, double ch, int holdIdx) {
        if (!BUCKET_OK) return Double.NaN;
        int vi = edgeIdx(vr, BUCKET_VR_EDGES), gi = edgeIdx(ch, BUCKET_CH_EDGES);
        return BUCKET_MED[vi][gi][holdIdx];
    }

    /** 分桶 BH 标记（0/±1/±2）；表没下发返回 0 */
    static int bucketBhOf(double vr, double ch, int holdIdx) {
        if (!BUCKET_OK) return 0;
        int vi = edgeIdx(vr, BUCKET_VR_EDGES), gi = edgeIdx(ch, BUCKET_CH_EDGES);
        return BUCKET_BH[vi][gi][holdIdx];
    }

    /** 分桶标签，如「量比0.8~1.2·涨幅2~4」；表没下发返回空串 */
    static String bucketLblOf(double vr, double ch) {
        if (!BUCKET_OK) return "";
        int vi = edgeIdx(vr, BUCKET_VR_EDGES), gi = edgeIdx(ch, BUCKET_CH_EDGES);
        return "量比" + BUCKET_VR_LBL[vi] + "·涨幅" + BUCKET_CH_LBL[gi];
    }

    // ---------------- 8.32.0 弱市闸门 ----------------
    /** 灌入 regime.json；格式不对返回 false，不动现有状态（闸门默认放行） */
    static boolean applyRegime(String json) {
        try {
            JSONObject j = new JSONObject(json);
            double breadth = j.getDouble("breadth"), threshold = j.getDouble("threshold");
            REGIME_BREADTH = breadth;
            REGIME_THRESHOLD = threshold;
            REGIME_WEAK = j.optInt("weak", 0) != 0;
            REGIME_DATE = j.optString("date", "");
            REGIME_STOCKS = j.optInt("stocks", 0);   // 10.7.41：样本数，0 表示表里没给
            REGIME_OK = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 弱市闸门是否生效（弱市）。表没下发时返回 false（默认放行，不阻断） */
    static boolean regimeWeak() { return REGIME_OK && REGIME_WEAK; }

    /** 9.10.22：横幅拆两行。主行给结论，次行给「凭什么」和「什么时候解除」——
     *  全 App 每张诊断卡都带反证，最重的一条横幅原来反而只有结论。 */
    static String regimeHead() {
        if (!regimeWeak()) return "";
        return "弱市闸门 · 只观察不下手";
    }

    static String regimeBasis() {
        if (!regimeWeak()) return "";
        double b = REGIME_BREADTH * 100, t = REGIME_THRESHOLD * 100;
        // 9.10.23：闸门没写这份宽度是哪天的。表上周的也在照样拦人，用户无从判断该不该信
        String d = REGIME_DATE == null ? "" : REGIME_DATE.trim();
        if (d.length() == 8) d = d.substring(4, 6) + "-" + d.substring(6, 8);
        return "市场宽度 " + Fmt.fmt(b, 1) + "%，低于 " + Fmt.fmt(t, 0) + "% 阈值"
                + (d.isEmpty() ? "" : "（截至 " + d + "）")
                + "　解除：宽度回到 " + Fmt.fmt(t, 0) + "% 以上";
    }

    /**
     * 10.7.41：闸门次行（10.5sp 一行）——把「闸门现在什么状态、凭什么、什么时候解除」写全。
     *
     * 原来非弱市时这行是常量「今日判定表结论 · 逐只依据点「全部诊断 ›」」，一个数字都没有；
     * 而 regime.json 里的宽度/阈值/日期/样本数其实都已经解析进来了，只是解除态不显示。
     * 现在三态都出事实：拦截中 / 已解除 / 未取到。字段缺了就少写一段，不编数。
     */
    static String regimeGateLine() {
        if (!REGIME_OK) return "闸门表未取到，本次不据此拦人 ｜ 点整块拉表";
        StringBuilder b = new StringBuilder();
        b.append(REGIME_WEAK ? "闸门拦截中" : "闸门已解除");
        double br = REGIME_BREADTH * 100, th = REGIME_THRESHOLD * 100;
        if (REGIME_BREADTH == REGIME_BREADTH) {   // NaN 检查：表里没给宽度就不写这段
            // 11.8.14：宽度是什么口径以前一个字都没写。gen_regime.py:53 的 breadth = 收盘价站上
            // 20 日均线的只数 / 有日线的只数——写进去，用户才知道这个 26.7% 跟「涨 439 跌 4926」不是一回事
            b.append(" · 宽度 ").append(Fmt.fmt(br, 1)).append("%（站上20日线占比）")
                    .append(REGIME_WEAK ? "＜阈值 " : " ≥ 阈值 ").append(Fmt.fmt(th, 1)).append("%");
        }
        String tail = "（";
        boolean any = false;
        String d = REGIME_DATE == null ? "" : REGIME_DATE.trim();
        if (d.length() == 8) {
            tail += "截至 " + d.substring(4, 6) + "-" + d.substring(6, 8);
            any = true;
            int lag = dayGap(d, PKDAY);
            if (lag > 0) tail += " · 落后 " + lag + " 天";
        }
        if (REGIME_STOCKS > 0) {
            if (any) tail += " · ";
            tail += REGIME_STOCKS + " 只";
            any = true;
        }
        tail += "）";
        if (any) b.append(tail);
        if (REGIME_WEAK) {
            b.append(" · 解除：回到 ").append(Fmt.fmt(th, 1)).append("% 以上");
        } else {
            b.append(" ｜ 逐只依据「全部诊断 ›」");
        }
        return b.toString();
    }

    /** 两个 yyyyMMdd 相差的自然日数；任一不合法返回 0（不猜） */
    static int dayGap(String from, String to) {
        try {
            if (from == null || to == null || from.length() != 8 || to.length() != 8) return 0;
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
            f.setLenient(false);
            long a = f.parse(from).getTime(), b = f.parse(to).getTime();
            if (b <= a) return 0;
            return (int) Math.round((b - a) / 86400000.0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 9.10.23：首页压缩版温度行——一行说完冷热，涨跌家数交给闸门的宽度，外围只在真异动时出现 */
    static String mkShortHome(Mk m) {
        if (!m.ok) return "市场数据缺失（接口未返回，相关项不计分）";
        return m.market + " 分 · " + mkPhase(m) + (m.maxlb > 0 ? " ｜ 最高 " + m.maxlb + " 板" : "");
    }

    /** 9.10.24：四个"家数"同一行——先全市场涨跌，再涨停跌停（都是家数，才排得起来） */
    static String mkBreadthHome(Mk m) {
        if (!m.ok) return "";
        return "涨 " + m.up + "　跌 " + m.down + "　｜　涨停 " + m.zt + "　跌停 " + m.dt;
    }

    /** 9.10.24：第三行——中期动量 + 外围，原来被"仅异动才出"取代的那批全部放回 */
    static String mkOuterHome(Mk m) {
        if (!m.ok) return "";
        return "近两周 " + (m.mom5 > 0 ? "+" : "") + Fmt.fmt(m.mom5, 1) + "%　｜　纳 "
                + (m.nas > 0 ? "+" : "") + Fmt.fmt(m.nas, 1) + "%　恒 "
                + (m.hsi > 0 ? "+" : "") + Fmt.fmt(m.hsi, 1) + "%　A50 "
                + Num.pct(m.a50, 1);
    }

    /** 给页面的一句话，非弱市/表缺失返回空串 */
    static String regimeTxt() {
        if (!regimeWeak()) return "";
        return "弱市闸门：市场宽度 " + Fmt.fmt(REGIME_BREADTH * 100, 1) + "%（阈值 "
                + Fmt.fmt(REGIME_THRESHOLD * 100, 0) + "%），只观察不下手";
    }

    /** 8.31.0：该格超额的按日聚类标准误（0.01%），表里没有返回 MIN_VALUE */
    static int alphaSe(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        if (ALPHA_SE == null || ALPHA_SE.length <= gi) return Integer.MIN_VALUE;
        int[] a = ALPHA_SE[gi][bi];
        int k = holdIdx(hold);
        return a != null && a.length > k ? a[k] : Integer.MIN_VALUE;
    }

    /** 8.31.0：成本后胜率 P(收益>0.15%)（0.1%）；表里没有返回 MIN_VALUE */
    static int pcostOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        if (PCOST == null || PCOST.length <= gi) return Integer.MIN_VALUE;
        int[] a = PCOST[gi][bi];
        int k = holdIdx(hold);
        return a != null && a.length > k ? a[k] : Integer.MIN_VALUE;
    }

    /** 8.31.0：胜率的 95% 区间（0.1%，按日聚类）；表里没有返回 MIN_VALUE */
    static int wrLoOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        if (WRLO == null || WRLO.length <= gi) return Integer.MIN_VALUE;
        int[] a = WRLO[gi][bi];
        int k = holdIdx(hold);
        return a != null && a.length > k ? a[k] : Integer.MIN_VALUE;
    }

    static int wrHiOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        if (WRHI == null || WRHI.length <= gi) return Integer.MIN_VALUE;
        int[] a = WRHI[gi][bi];
        int k = holdIdx(hold);
        return a != null && a.length > k ? a[k] : Integer.MIN_VALUE;
    }

    /** 8.26.0：该格事件级真中位（%）。均值答「全都做一遍」，中位答「典型一笔」。
     *  8.31.0：优先读每日表的 MED（事件级真值），没有才回退内置 MEDB。 */
    static double medOf(String t1, int bonus, String hold) {
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        int gi = "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2);
        int k = holdIdx(hold);
        if (MED != null && MED.length > gi && k >= 0) {
            double[] m = MED[gi][bi];
            if (m != null && m.length > k && m[k] == m[k]) return m[k];
        }
        if (MEDB == null || MEDB.length <= gi) return Double.NaN;
        double[] m = MEDB[gi][bi];
        return m != null && m.length > k ? m[k] : Double.NaN;
    }


    /** 8.20.2（P0-3 第一步）：样本收缩后的稳健期望（0.01%）。
     *  每档先按 λ=n/(n+200) 向 0 收缩再按样本量加权——小格（几百样本）的优势会被压掉，
     *  大格（上万样本）几乎不动。用来回答「这个正期望有多少是小样本噪声」。 */
    static int expShrunk(int bi, int band) {
        int b = Math.max(0, Math.min(4, bi)), h = Math.max(0, Math.min(3, band - 1));
        // 8.26.0：缺表时回退到分档表，不再返回 0（返回 0 会被读成「期望为零→不做」，把票误杀）
        if (WEXP == null || WEXP.length < 3 || WRN == null) {
            int[] e = cell250(2, b);
            return e != null && e.length > h ? e[h] : 0;
        }
        double sum = 0, wsum = 0;
        for (int g = 0; g < 3; g++) {
            int n = WRN[g][b];
            double lam = n / (n + 200.0);
            // 8.26.0：分母同步乘 λ。原实现分子乘 n×λ、分母只加 n，加权结果被系统性压低
            sum += WEXP[g][b][h] * n * lam;
            wsum += n * lam;
        }
        return wsum > 0 ? (int) Math.round(sum / wsum) : 0;
    }

    /** t1 归零后的净期望行·当日收盘买（三档按 WRN 样本量加权，0.01%）；这是排序主键 */
    static int[] wexpM(int bi) {
        if (WEXP == null || WEXP.length < 3) return winExp("C", bi);
        int[] out = new int[4];
        for (int h = 0; h < 4; h++) {
            long s = 0, w = 0;
            for (int gi = 0; gi < 3; gi++) {
                int n = WRN[gi][bi];
                s += (long) WEXP[gi][bi][h] * n;
                w += n;
            }
            out[h] = w > 0 ? (int) Math.round((double) s / w) : 0;
        }
        return out;
    }


    /** 同格子·次日开盘追买（对照用，不参与排序）：三档按 WRN 样本量加权（0.01%） */
    static int[] oexpM(int bi) {
        if (OEXP == null || OEXP.length < 3) return winExp("C", bi);
        int[] out = new int[4];
        for (int h = 0; h < 4; h++) {
            long s = 0, w = 0;
            for (int gi = 0; gi < 3; gi++) {
                int n = WRN[gi][bi];
                s += (long) OEXP[gi][bi][h] * n;
                w += n;
            }
            out[h] = w > 0 ? (int) Math.round((double) s / w) : 0;
        }
        return out;
    }

    /** 推荐排序档（按「次日开盘买入」实测口径，收盘口径的数字买不到）
     *  缩量大涨 +0.61% 最优 / 其他 +0.13% / 放量 +0.44% 但波动大 / 缩量涨停 −0.59% 最差（涨幅全在隔夜跳空里） */
    static int recRank(JSONObject o) {
        int v = vpat(o.optDouble("chgp"), o.optDouble("vr"));
        if (v == 2) return 0;
        if (v == 0) return 1;
        if (v == 3) return 2;
        return 3;
    }

    /** 量价形态档：0 其他 / 1 缩量涨停 / 2 缩量大涨 / 3 放量
     *  85 万条全市场样本（2024-04~2026-11）：缩量涨停次日 65%、超额 +18pp；放量 43%、超额 −5.5pp */
    static int vpat(double chg, double vr) {
        if (chg > 9.5 && vr > 0 && vr < 1) return 1;
        if (chg > 6 && chg <= 9.5 && vr > 0 && vr < 1) return 2;
        if (vr > 3) return 3;
        return 0;
    }

    /** 形态档一句话（无形态时返回 null）：胜率 + 相对同日均值基线的超额 */
    static String vpatTxt(double chg, double vr) {
        int i = vpat(chg, vr);
        if (i <= 0) return null;
        int ex = VPEX[i];
        if (i == 1) {
            return "缩量涨停 · 当日收盘买 " + VPWR[1][0] + "%（超额 +" + Fmt.fmt(ex / 10.0, 1) + "pp）、"
                    + "T+1 期望 " + Fmt.fmt(wexpM(0)[0] / 100.0, 2) + "%；"
                    + "若错过尾盘、次日开盘追，只剩 " + (OWR != null ? OWR[0][0][0] : 41) + "%、期望 "
                    + Fmt.fmt((OEXP != null ? OEXP[0][0][0] : -59) / 100.0, 2) + "%（隔夜跳空吃掉了）";
        }
        if (i == 3) {
            // 创业板 11,220 条四段切分：+1.19 / −0.03 / −0.16 / −0.65（单调衰减），近 250 个交易日 −0.40%。
            // 两年均值 +0.18% 已不代表当下，不能再当现状引用；结论（只做隔夜）不变。
            return VPNAME[3] + " · 次日 " + VPWR[3][0] + "%（基线 " + VPWR[0][0] + "%"
                    + (ex != 0 ? "，超额 " + Num.sig(ex / 10.0, 1) + "pp" : "") + "）"
                    + "｜这类票只有次日能拿（近一年 T+1 净 −0.40%、两年均值 +0.18%，T+2 起转为负），别过夜";
        }
        return VPNAME[i] + " · 次日 " + VPWR[i][0] + "%（基线 " + VPWR[0][0] + "%"
                + (ex != 0 ? "，超额 " + Num.sig(ex / 10.0, 1) + "pp" : "") + "）";
    }

    /** 量价形态档 T+1~T+4 胜率（表 20261127-nfq2510571）：0 其他 / 1 缩量涨停 / 2 缩量大涨 / 3 放量 */
    static int[][] VPWR = {
        {48, 47, 47, 47},   // 其他
        {65, 58, 55, 52},   // 缩量涨停
        {48, 47, 46, 51},   // 缩量大涨
        {44, 41, 41, 40},   // 放量
    };
    static int[] VPN = {2493632, 9224, 4609, 41790};
    /** 相对同日全市场基线的超额胜率 T+1，单位 0.1pp（180 = +18.0pp） */
    static int[] VPEX = {0, 184, -9, -57};

    /** 同格子的 T+1~T+4 期望收益，单位 0.01%（63 = +0.63%）：胜率 × 平均涨幅 −(1−胜率) × 平均跌幅 */
    static int[] winExp(String g, int bonus) {
        int gi = "A".equals(g) ? 0 : ("B".equals(g) ? 1 : 2);
        int bi = bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus);
        if (WEXP == null || WEXP.length <= gi) return new int[4];
        return WEXP[gi][bi];
    }

    /** v9.0.0：结构档×加分档的四个窗口净期望（0.01%），近 250 日优先——这是可做判定的唯一口径 */
    static int[] cell250(int gi, int bi) {
        // 9.0.0：cell250 的名字保留（调用点多），实际取当前样本窗；缺表才退回 250 日
        if (W6E != null && WIN >= 0 && WIN < W6E.length
                && gi >= 0 && gi < 3 && bi >= 0 && bi < 5
                && W6E[WIN][gi][bi] != null && W6N[WIN][gi][bi] > 0)
            return W6E[WIN][gi][bi];
        if (R250EXP != null && R250EXP.length > gi && R250EXP[gi] != null && R250EXP[gi].length > bi)
            return R250EXP[gi][bi];
        if (WEXP != null && WEXP.length > gi && WEXP[gi] != null && WEXP[gi].length > bi)
            return WEXP[gi][bi];
        return new int[4];
    }

    /** 8.46.9：三口径展示表（0.01%）。cells[结构档][加分档] = {净中值, 踩雷率, 四天上限中位, 净期望, 四天上限均值, n}。
     *  来源 maxexp.json，只用于展示，**不进任何判定**——判定的唯一口径仍是 cell250。
     *  为什么要有这张表：净期望 T+4 +0.26% 是均值，11 格 T+4 中位全为负（典型一笔在亏）；
     *  四天上限是「买入时就知道哪天最高」的理论上限，不可实现，只让人看清上限在哪。 */
    static int[][][] MAXEXP = null;
    /** 全局那组（格子太薄时兜底） */
    static int[] MAXEXP_ALL = null;
    static long MAXEXP_ASOF = 0;
    static int MAXEXP_N = 0;

    /** 8.46.9：灌三口径表。返回 true 表示容器已更新。 */
    static boolean applyMaxExp(String s) {
        if (s == null || s.trim().isEmpty()) return false;
        try {
            JSONObject j = new JSONObject(s);
            JSONObject a = j.optJSONObject("all");
            int[] al = null;
            if (a != null) {
                al = new int[6];
                al[0] = a.optInt("e_med", 0);
                al[1] = a.optInt("neg", 0);
                al[2] = a.optInt("m_med", 0);
                al[3] = a.optInt("e_mean", 0);
                al[4] = a.optInt("m_mean", 0);
                al[5] = a.optInt("n", 0);
            }
            JSONObject cs = j.optJSONObject("cells");
            int[][][] r = new int[3][5][];
            if (cs != null) {
                for (int g = 0; g < 3; g++) {
                    JSONObject row = cs.optJSONObject("ABC".substring(g, g + 1));
                    if (row == null) continue;
                    for (int b = 0; b < 5; b++) {
                        JSONArray ar = row.optJSONArray(String.valueOf(b));
                        if (ar == null || ar.length() < 6) continue;
                        int[] v = new int[6];
                        for (int i = 0; i < 6; i++) v[i] = ar.optInt(i, 0);
                        r[g][b] = v;
                    }
                }
            }
            if (al == null && r[0][0] == null) return false;
            MAXEXP = r;
            MAXEXP_ALL = al;
            MAXEXP_ASOF = j.optLong("asof", 0);
            MAXEXP_N = j.optInt("samples", 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 8.46.9：本格三口径；缺格退回全局那组（此时第二项起仍是全样本口径，界面标「全局」）。 */
    static int[] maxCell(int gi, int bi) {
        if (MAXEXP != null && gi >= 0 && gi < 3 && bi >= 0 && bi < 5
                && MAXEXP[gi] != null && MAXEXP[gi][bi] != null)
            return MAXEXP[gi][bi];
        return MAXEXP_ALL;
    }

    /** 8.46.14：这格历史样本太薄（n<1000）。C|2 只有 231 笔、中位 +14.78%，
     *  直接摆出来会被当成常态；真正的问题不是数字错，是样本撑不起这个数。 */
    static boolean maxFew(int gi, int bi) {
        int[] c = maxCell(gi, bi);
        return c != null && c[5] > 0 && c[5] < 1000;
    }

    /** 8.46.9：这格是不是真按本格算的（false＝退回全局或整张表没载入） */
    static boolean maxCellOwn(int gi, int bi) {
        return MAXEXP != null && gi >= 0 && gi < 3 && bi >= 0 && bi < 5
                && MAXEXP[gi] != null && MAXEXP[gi][bi] != null;
    }

    /** 持有窗口（1..4）：固定 4（T+4 收盘卖），8.46.9。
     *  520 万条全样本每笔净收益 T+1 −0.009% / T+2 +0.085% / T+3 +0.137% / T+4 +0.259%；
     *  每日 top8 选票实测 T+1 +0.014% / T+4 +0.294%，T+4 同时胜率更高（46.0% vs 45.2%）。
     *  逐格 argmax 仅 +0.173%，因 250 日单格样本噪声过大，故放弃逐格选窗。
     *  COST 对各窗口为同一常数，比较中抵消。 */
    static int bestHold(int gi, int bi) {
        return 4;
    }

    /** 8.40.15：成本按成交额分档。格子表按固定 0.15% 双边扣，对小票偏乐观——
     *  滑点和冲击成本在 2 亿以下的票上远不止 0.15%，统一口径会让排序系统性偏向低流动性。 */
    static double costPct(double amtYuan) {
        if (amtYuan <= 0) return 0.15;
        if (amtYuan < 2e8) return 0.25;
        if (amtYuan < 5e8) return 0.18;
        return 0.15;
    }

    /**
     * 8.40.15：短线质量分 0~3。**不进加分档 b**——b 是 cell250 / GateB 的查表键，
     * 改 b 等于让冻结的表与新特征错配，必须先重算表。这里只用于排序与展示。
     *   ① 尾盘承接：收盘价在当日区间的位置 CLV ≥ 0.7（收在最高一段）
     *   ② 相对强度：个股涨幅 − 中证2000 涨幅 ≥ 1.5pp
     *   ③ 缩量回踩：今日量比 ≤1.2、收阳、且站在 MA5 上（缩量回踩后再放量是最经典的短线结构）
     */
    static int shortQ(Row r, double idxChg) {
        int q = 0;
        if (r.high > r.low && r.price > 0) {
            double clv = (r.price - r.low) / (r.high - r.low);
            if (clv >= 0.7) q++;
        }
        if (r.chgp - idxChg >= 1.5) q++;
        if (r.volr > 0 && r.volr <= 1.2 && r.chgp > 0 && r.ma5 > 0 && r.price >= r.ma5) q++;
        return q;
    }

    /** 8.40.15：本地情绪指标（涨停数 / 最高连板）——情绪冰点闸门用 */
    static int mktZt() { return mk != null && mk.ok ? mk.zt : -1; }

    static int mktMaxLb() { return mk != null && mk.ok ? mk.maxlb : -1; }

    static double nasChg = 0;
    static String nasDay = "";

    /** 隔夜纳斯达克涨跌%（每天只请求一次；抓不到按 0 处理，不加分也不扣） */
    static double nas() {
        String today = Fmt.now().substring(0, 10);
        if (today.equals(nasDay)) return nasChg;
        nasDay = today;
        nasChg = 0;
        try {
            String s = http("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=usIXIC,day,,,3,qfq",
                    "https://gu.qq.com/", "UTF-8");
            JSONObject j = new JSONObject(s);
            JSONObject d = j.optJSONObject("data").optJSONObject("usIXIC");
            JSONArray k = d.optJSONArray("qfqday");
            if (k == null) k = d.optJSONArray("day");
            if (k != null && k.length() >= 2) {
                JSONArray a1 = k.optJSONArray(k.length() - 1), a0 = k.optJSONArray(k.length() - 2);
                double c1 = a1.optDouble(2), c0 = a0.optDouble(2);
                if (c0 > 0) nasChg = Tech.round2((c1 / c0 - 1) * 100);
            }
        } catch (Exception ignore) { }
        return nasChg;
    }

    /** 8.41.0：加分项换血（结构变了，不只是换指标）。
     *  旧五项里三项没有选股区分度，且是同一批样本量出来的：
     *    隔夜纳指>1%  —— 命中日同日等权基准也涨 0.552%，超额 0.000%，是择时被当成了选股；
     *    量比>2.5     —— 命中组比未命中组净收益低 0.28pp（放量追高的反面）；
     *    当日涨>6%    —— 低 0.08pp，是「已经涨了」的事后描述；
     *    板块翻红     —— 命中/未命中超额差 0.008pp，等于噪声。
     *  留一法再砍两项：5日资金 0~1 亿在最好的那批票里是负贡献（+0.245%→+0.185%），
     *  笔向向上单项差 0.002 且几乎恒真。两样都不再进评分。
     *  新结构只有两个维度，把「空间」做成累进分——赔率是连续量，不该二值化：
     *    距失效位 ≥7 / ≥15 / ≥25% 各 1 分；
     *    缩量回踩（0<量比<1.0 且收盘站上 MA5）1 分。
     *  近 250 日超额 b0..b4 = −0.014 +0.039 +0.190 +0.350 +0.602
     *  全样本（门禁口径）   = −0.004 +0.009 +0.044 +0.096 +0.368（严格单调） */
    static void grade(Row r) {
        int b = 0;
        if (r.faildist >= 7) b++;
        if (r.faildist >= 15) b++;
        if (r.faildist >= 25) b++;
        if (r.volr > 0 && r.volr < 1.0 && r.ma5 > 0 && r.price > r.ma5) b++;
        r.bonus = b;
        // 8.41.0：档位含义随新评分轴重排。b>=2 才进 A（该档近250日超额 +0.19% 起），
        // b=1 到 B（+0.04%），b=0 到 C 低分档（−0.01%）——都是排序里的一档，不再等于「不做」。
        // 8.46.9：持有窗口统一 T+4（与 bestHold 同口径）。原来这里与 bestHold 各写各的，
        // 一边说"由 bestHold 定"、一边四行全写死 T+1，是名数不同源的老毛病。
        if (b >= 3) { r.act = "A"; r.hold = "T+4"; }
        else if (b == 2) { r.act = "A"; r.hold = "T+4"; }
        else if (b == 1) { r.act = "B"; r.hold = "T+4"; }
        else { r.act = "C"; r.hold = "T+4"; }
        int[] wr = winRate(r.t1, b);
        r.t1w = wr[0]; r.t2w = wr[1]; r.t3w = wr[2]; r.t4w = wr[3];
    }

    /** 8.19.4：判定表里的胜率是 0.1% 单位（482 = 48.2%）。任何按 % 显示、或要加减 pp 修正的地方，
     *  必须先过这里，禁止把 482 直接拼上 "%" 或当 47.5% 参与运算。 */
    static double wrPct(int v) { return v / 10.0; }

    /** 建议持有窗口对应的历史胜率；不做时给 T+1 */
    static int wrOf(Row r, String hold) {
        if ("T+2".equals(hold)) return r.t2w;
        if ("T+3".equals(hold)) return r.t3w;
        if ("T+4".equals(hold)) return r.t4w;
        return r.t1w;
    }

    /** 8.9.18：不依赖电脑端 act 字段。数据里没有 act 时，用本机已有判据现推。
     *  8.45.1：判据改成「净期望为正与否」——ok 就是 net>0，所以 ok=1 即 A；
     *  没有 ok 字段的旧数据用 net>0 兜底；其余 C（低分档，照样在名单里参与排序）。 */
    static String actOf(JSONObject o) {
        String a = o.optString("act", "");
        if (a.length() > 0) return a;
        if (o.optInt("ok", 0) == 1) return "A";
        if (o.optDouble("net", 0) > 0) return "A";
        return "C";
    }

    /** 结构与卖点压成一句白话结论（与电脑版一致：A=可做、B=等回踩、C=不做、有卖点=回避） */
    static String plainTag(String act, String sell) {
        if (sell != null && !sell.isEmpty() && !"无".equals(sell)) return "回避";
        if ("A".equals(act)) return "可做";
        if ("B".equals(act)) return "等回踩";
        if ("C".equals(act)) return "低分";
        return "";
    }

    /** 8.19.4：结构失效位 = 最近下方笔低点（与产线 engine/score.fail_dist 同一口径）。
     *  兜底顺序：笔低点 → 日线中枢下沿 → 日线支撑 → 30分中枢下沿。 */
    static void failLevel(Row r) {
        double fail = 0;
        String fsrc = "";
        if (r.biLows != null && r.biLows.length > 0 && r.price > 0) {
            double best = 0;
            for (int i = 0; i < r.biLows.length; i++)
                if (r.biLows[i] < r.price && r.biLows[i] > best) best = r.biLows[i];
            if (r.biLastK < 0 && r.biLastPx > 0 && r.biLastPx < r.price && r.biLastPx > best) best = r.biLastPx;
            if (best > 0) { fail = best; fsrc = "最近下方笔低点"; }
        }
        if (fail <= 0 && r.zd > 0) { fail = r.zd; fsrc = "日线中枢下沿"; }
        if (fail <= 0 && r.support != null && r.support.length > 0 && r.support[0] > 0) { fail = r.support[0]; fsrc = "日线支撑"; }
        if (fail <= 0 && r.zd30 > 0) { fail = r.zd30; fsrc = "30分中枢下沿"; }
        r.failPx = Tech.round2(fail);
        r.failSrc = fsrc;
        r.faildist = (fail > 0 && r.price > 0) ? Tech.round2((r.price / fail - 1) * 100) : 0;
    }

    static void t1grade(Row r) {
        // T+1 档位：回溯 990 条样本得出，A 组胜率 53%（全池基线 44.6%）；C 组是双弱+贴失效
        // 失效位口径（2026-11-27 统一）：日线中枢下沿 → 日线支撑 → 30分中枢下沿。
        // 原来是 zd30 优先、支撑兜底，导致「同一页两个失效位」：档位用 30 分 ZD，剧本清仓用日线 ZD。
        failLevel(r);
        double fail = r.failPx;
        String fsrc = r.failSrc;
        boolean up = "向上笔".equals(r.dir);
        boolean aboveMa5 = r.ma5 > 0 && r.price > r.ma5;
        // 阈值分基准：日线中枢下沿通常离现价 6~20%，仍用 3% 等于永不触发「贴失效」，故放宽到 5%
        double thr = failThr(fsrc);
        if (up && aboveMa5 && r.faildist >= thr) r.t1 = "A";
        else if ((!up && !aboveMa5) || r.faildist < thr) r.t1 = "C";
        else if (ST_B_FAIL > 0 && r.faildist < ST_B_FAIL) r.t1 = "C";   // 8.19.4：严格笔 B 档也要够安全边际
        else r.t1 = "B";
    }

    /** 「贴失效」阈值：按失效位基准给，日线中枢下沿 5%，其余 3% */
    static double failThr(String src) {
        return "日线中枢下沿".equals(src) ? 5.0 : 3.0;
    }

    static void target(Row r) {
        // 目标 = 站上 ZG 之后的上方最近压力（用户指定口径，与问答一致）；无压力时兜底中枢量度升幅
        double base = r.zg > 0 ? Math.max(r.zg, r.price) : r.price;
        if (r.resist != null) {
            for (int i = 0; i < r.resist.length; i++) {
                if (r.resist[i] > base + 0.001) { r.target = Tech.round2(r.resist[i]); return; }
            }
        }
        if (r.zg > r.zd && r.zd > 0) r.target = Tech.round2(r.zg + (r.zg - r.zd));
    }

    static JSONObject toJson(Row r) throws Exception {
        JSONObject o = new JSONObject();
        o.put("code", r.code);
        String nmv = r.name == null ? "" : r.name.trim();
        boolean hasName = !nmv.isEmpty() && !nmv.equals(r.code);
        o.put("name", hasName ? nmv : r.code);
        o.put("hasname", hasName);
        o.put("status", r.status);
        o.put("price", r.price);
        o.put("prev", r.prev);
        o.put("chgp", r.chgp);
        o.put("high", r.high);
        o.put("low", r.low);
        o.put("turn", r.turn);
        o.put("amt", r.amt);
        o.put("pe", r.pe);
        o.put("pb", r.pb);
        o.put("mcap", r.mcap);
        o.put("hi", r.hi);
        o.put("hiwr", r.hiwr);
        o.put("hinet", r.hinet);
        o.put("higr", r.higr);
        o.put("hihold", r.hihold);
        o.put("hin", r.hin);
        o.put("ma5", r.ma5);
        o.put("ma10", r.ma10);
        o.put("ma20", r.ma20);
        if (r.pos60 >= 0) o.put("p60", r.pos60);   // 11.7.2：60 日区间位置，板块页要算分位中位
        o.put("dif", r.dif);
        o.put("hist", r.hist);
        o.put("hist_prev", r.histPrev);
        o.put("d", r.dir);
        o.put("zs", r.zs); o.put("zsn", r.zsN);
        o.put("npts", r.npts);
        o.put("bps", r.bps);
        o.put("segn", r.segN); o.put("segd", r.segDir); o.put("seg0", r.segD0);
        o.put("szg", r.szg); o.put("szd", r.szd);
        o.put("buy", r.buy);
        o.put("zg", r.zg);
        o.put("zd", r.zd); o.put("zd0", r.zd0); o.put("zg0", r.zg0); o.put("zd300", r.zd30_0);
        o.put("zgC", r.zgC); o.put("zdC", r.zdC);
        o.put("target", r.target);
        o.put("atgt", r.atrTgt); o.put("rr", r.rr);
        o.put("atr", r.atr); o.put("stop", r.stop); o.put("atrm", r.atrMul); o.put("stopk", r.stopK);
        o.put("support", arr(r.support));
        o.put("resist", arr(r.resist));
        o.put("main", r.main);
        o.put("mainr", r.mainr);
        o.put("fdate", r.flowDate); o.put("hasflow", r.hasFlow);
        o.put("ind", r.ind); o.put("enerr", r.envErr);
        o.put("reg", r.reg);
        o.put("con", r.con);
        o.put("volr", r.volr);
        if (r.volr1 > 0) o.put("volr1", r.volr1);
        if (r.volrT > 0) o.put("volrt", r.volrT);   // 10.7.15：同刻校准倍数
        if (r.vr1p > 0) {
            o.put("vr1p", r.vr1p); if (r.vr1full) o.put("vr1full", 1);   // 10.6.0：同刻量比
            o.put("vt", r.vToday); o.put("vp", r.vPrev);                 // 今日量 / 昨同刻量（股）
        }
        // 11.6.5：均价与昨额从 vr1p 块里搬出来独立落盘。原先 30 分 K 没算出来（vr1p=0）就整组丢失，
        // 重进 App 均价变「—」，昨额只能靠 amt/volr1 反推——那正是「今=昨」的制造机。
        o.put("qd", r.qDay);                                             // 快照所属交易日
        if (r.vwapT > 0) o.put("wvt", r.vwapT);                          // 今日（或 T 日）均价
        if (r.vwapP > 0) o.put("wvp", r.vwapP);                          // 昨（或前一交易日）均价
        if (r.amtP > 0) o.put("amtp", r.amtP);                           // 昨（或前一交易日）成交额（亿）
        if (r.volP > 0) o.put("vpt", r.volP);                            // 11.6.6：前一交易日全日量（股）
        if (r.volrD > 0) o.put("vrd", r.volrD);                          // 11.6.6：日线两日量比
        if (r.volT > 0) o.put("vq", r.volT);                             // 11.6.6：快照当日累计量（股），T 的绝对量
        o.put("ma20w", r.ma20w);
        o.put("wt", r.wt);
        o.put("reso", r.reso);
        o.put("bchg", r.bchg);
        o.put("bflow", r.bflow);
        o.put("emo", r.emo); o.put("emo_m", r.emoMarket); o.put("emo_s", r.emoStock);
        o.put("emo_det", r.emoDet);
        o.put("m30", r.m30);
        o.put("zgB", r.zgB);
        o.put("zdB", r.zdB);
        o.put("zg30", r.zg30);
        o.put("zd30", r.zd30);
        o.put("ma30", r.ma30);
        o.put("sup30", r.sup30);
        o.put("res30", r.res30);
        o.put("buy30", r.buy30);
        o.put("m60", r.m60); o.put("zg60", r.zg60); o.put("zd60", r.zd60); o.put("ma60", r.ma60);
        o.put("buy60", r.buy60); o.put("dir60", r.dir60);
        o.put("sell", r.sell);
        o.put("dir30", r.dir30);
        o.put("reso2", r.reso2);
        o.put("div", r.div);
        o.put("t1", r.t1); o.put("faildist", r.faildist);
        o.put("fp", r.failPx); o.put("fc", r.failSrc);
        o.put("f5", r.f5); o.put("bonus", r.bonus); o.put("act", r.act); o.put("hold", r.hold);
        if (r.heat != 0) o.put("heat", r.heat);
        o.put("t1w", r.t1w); o.put("t2w", r.t2w); o.put("t3w", r.t3w); o.put("t4w", r.t4w);
        // 8.19.4：这一行是按哪套口径算的。扫描中途切口径会把两套的数混进同一份缓存，
        // 页面据此拒显（以前只在缓存级盖戳，戳对、内容错，拦不住）。
        o.put("bi", BID); o.put("wcal", WR_CAL); o.put("sbase", r.sbase);
        o.put("nocatch", r.nocatch); o.put("ncWhy", r.ncWhy);
        o.put("divr", r.divr);
        o.put("lim", r.lim);
        o.put("gap", r.gap);
        o.put("lb", r.lb);
        o.put("warn", r.warn);
        o.put("seg", r.seg);
        o.put("vr", r.vr);
        o.put("lhb", r.lhb);
        o.put("vwap", r.vwap);
        o.put("vwdev", r.vwDev);
        o.put("score", r.score);
        o.put("tier", r.tier);
        o.put("score_det", r.scoreDet);
        if (r.err != null) o.put("err", r.err);
        return o;
    }

    static JSONArray arr(double[] a) {
        JSONArray j = new JSONArray();
        for (double v : a) {
            try { j.put(v); } catch (Exception ignore) { }
        }
        return j;
    }


    /** 选票结果存一份到本机，下次进页面直接回看（不重扫） */
    public static String rowsToJson(java.util.List<Row> rows) {
        try {
            org.json.JSONArray a = new org.json.JSONArray();
            for (Row r : rows) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("code", r.code); o.put("name", r.name); o.put("price", r.price);
                o.put("prev", r.prev); o.put("chgp", r.chgp); o.put("turn", r.turn); o.put("amt", r.amt);
                o.put("buy", r.buy); o.put("buy30", r.buy30); o.put("buy60", r.buy60);
                o.put("zg", r.zg); o.put("zd", r.zd); o.put("ma30", r.ma30); o.put("target", r.target);
                o.put("ind", r.ind); o.put("bchg", r.bchg); o.put("m30", r.m30); o.put("score", r.score);
                org.json.JSONArray su = new org.json.JSONArray(), re = new org.json.JSONArray();
                if (r.support != null) for (double d : r.support) su.put(d);
                if (r.resist != null) for (double d : r.resist) re.put(d);
                o.put("support", su); o.put("resist", re);
                // 9.10.29：判定层结果一并落盘，重进页面不必重扫也能按三级显示
                o.put("t1", r.t1); o.put("bonus", r.bonus);
                o.put("s5tot", r.s5tot); o.put("grade", r.grade); o.put("gwhy", r.gwhy);
                o.put("scan_stage", r.scanStage); o.put("scan_issue", r.scanIssue);
                o.put("scan_listed", r.scanListed); o.put("scan_exclude", r.scanExclude);
                if (!Double.isNaN(r.eshrink)) o.put("eshrink", r.eshrink);
                if (r.s5 != null) {
                    org.json.JSONArray q = new org.json.JSONArray();
                    for (int v : r.s5) q.put(v);
                    o.put("s5", q);
                }
                a.put(o);
            }
            return a.toString();
        } catch (Exception e) { return ""; }
    }

    public static java.util.List<Row> rowsFromJson(String s) {
        java.util.List<Row> rows = new java.util.ArrayList<Row>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                Row r = new Row();
                r.code = o.optString("code"); r.name = o.optString("name");
                r.price = o.optDouble("price"); r.prev = o.optDouble("prev");
                r.chgp = o.optDouble("chgp"); r.turn = o.optDouble("turn"); r.amt = o.optDouble("amt");
                r.buy = o.optString("buy", "无"); r.buy30 = o.optString("buy30", "无");
                r.buy60 = o.optString("buy60", "无");
                r.zg = o.optDouble("zg"); r.zd = o.optDouble("zd");
                r.ma30 = o.optDouble("ma30"); r.target = o.optDouble("target");
                r.ind = o.optString("ind"); r.bchg = o.optDouble("bchg");
                r.m30 = o.optString("m30", "--"); r.score = o.optInt("score");
                org.json.JSONArray su = o.optJSONArray("support"), re = o.optJSONArray("resist");
                if (su != null) { r.support = new double[su.length()];
                    for (int k = 0; k < su.length(); k++) r.support[k] = su.optDouble(k); }
                if (re != null) { r.resist = new double[re.length()];
                    for (int k = 0; k < re.length(); k++) r.resist[k] = re.optDouble(k); }
                // 9.10.29：判定层结果（缺字段的老缓存按观察处理，不冒充可做）
                r.t1 = o.optString("t1", r.t1);
                r.bonus = o.optInt("bonus", 0);
                r.s5tot = o.optInt("s5tot", 0);
                r.grade = o.optInt("grade", 2);
                r.gwhy = o.optString("gwhy", "");
                r.scanStage = o.optInt("scan_stage", 1);
                r.scanIssue = o.optString("scan_issue", "");
                r.scanListed = o.optBoolean("scan_listed", true);
                r.scanExclude = o.optString("scan_exclude", "");
                r.eshrink = o.has("eshrink") ? o.optDouble("eshrink") : Double.NaN;
                org.json.JSONArray q5 = o.optJSONArray("s5");
                if (q5 != null) { r.s5 = new int[q5.length()];
                    for (int k = 0; k < q5.length(); k++) r.s5[k] = q5.optInt(k); }
                rows.add(r);
            }
        } catch (Exception ignore) { }
        return rows;
    }

    // ===== 股性表（prof.json 压缩内置，每票 15 字符：代码6+β×10+日波动×10+流动性档+回撤档+放量档+T+1胜率）=====
    static final int PREC = 15;
    static final String[] PROF_SEG = {
        "0000010210412480000020726343450000061030242480000070935142490000080824121450000090821133470000100439153440000110733232490000120925132450000140727142470000171240243470000190426121460000200636252490000212442453500000250324122490000261438333490000270617211470000280215111480000291134242480000300620131460000310726142470000321937352480000341532343480000351027243460000361236152460000370534231480000391231232480000420626131500000450824131490000480942242450000491122122480000501226242480000550823112460000561042132480000580623231490000590326131460000601933332460000610622142470000621537342490000631527433480000650729233470000661736343480000680526122460000690622133450000702050342500000780246153460000880311212470000890312112460000900522133460000960422141470000990822142480001001226412470001510727232480001530520122480001550930251470001560826321490001570719322470001581028343480001590527142480001660613312470003010728222490003330213412500003381935432480004000724332480004010416132450004020826132470004030422133460004040523122480004070430231490004081528321490004090823132480004100827332480004110525121490004151026212470004171138331490004190420121490004200828232460004210319132470004220928243470004230216312480004250825332470004262545452480004280732232470004290216212490004300524132480004880422141430004980216212480005010519132460005030628242460005040632142460005050334131480005061746352490005070416111460005091335142480005102753352480005130419212480005140721133460005160725223460005170426123460005180630132470005191227332470005200532142450005210522232460005230833232480005240624131480005250331332470005260728132460005280720232470005290316122490005300439432500005310723131480005321028132480005331245352480005342046252480005360833243480005370728132460005380209312490005391036242480005410516112480005430420212480005440413113480005451136152460005461436143470005471246353480005480518121470005500417112480005511435242480005520420212460005530724133470005540329141480005551431252500005570415122460005580625142470005591337443490005600736332460005610926141480005630514212440005640825242450005650728132480005660542251470005671029133460005680220442450005700721122490005711240242460005720633152460005730630223490005760730232480005810718222480005820827232490005861438151480005890514111460005900722131480005910625322460005920549452490005931052231490005950535332480005960527342460005970518111470005980212212470005990627242480006000928142470006011038231480006032348451480006050620122480006070833232480006080539222480006090537141480006100433151500006121431233480006150521121460006170524333460006190620131480006201141332450006230916213480006250413332440006260730122470006280937333490006291226233460006301934342470006310727133450006320541151480006330926142480006350533231500006362349453500006370524131470006390738151470006500515112460006510211412490006520620121460006551023141480006560325332420006572448453490006590832142460006610824322450006630628142490006650829232490006680640142480006690230122480006701540231490006721534232490006760633341490006770636152470006780344442500006790730231460006800823232470006811137353490006821024233470006830725233460006850719213470006860918222480006881343251480006900624312460006910836143490006920631121470006950934142470006970726222480006980417111490007001346432490007010832231490007020425131490007030638332460007050519132480007070523132490007080319223480007090618212450007101038232470007110940342460007121232332480007130423111490007150626122490007160530222480007170620121460007180721123470007190319213490007201140142470007210525132480007220534232490007230625232470007251432542470007260414112470007271126222450007280715213470007290220213480007310524122480007331429233480007350633252480007360528132470007372035342480007381028243460007390728221480007500815212460007511838143470007520524121470007530731142470007550417112480007560628222470007570824132470007581529232470007590741231490007610621132450007621331253460007660934351470007671036241480007680824322480007761221313480007771030141470007780618223460007790433143480007821231221480007831426323460007850525132480007860321332490007880428122480007890415132450007900726122490007910928121460007921128432470007930421132440007950922122480007960629152470007970728141470007980236241480007990824242470008000414111460008010826242480008021037332480008030930141470008071131432480008090425132460008101129323480008112648352490008120523132480008130527132480008151644332480008160927132480008181335252480008190428332470008200232132460008210628153470008220626142470008232048443510008250821132450008260636151450008280412112470008291029221480008300829243460008311635432490008330737242470008370926222490008380244152480008391034232470008480216213460008500628141480008520624141480008560626132490008580215432440008590946231490008600320222470008620630141470008630736141480008680521132460008690316112470008750824242460008760319223440008770718142450008781933352490008801635243490008810923131480008820623132460008830315212460008850413112480008860523142490008871333332480008880721212490008891642332480008900648153490008920949351470008930832342470008950212312470008970419122450008980617123450008990730142470009000312112460009011136253480009020621222480009030722142460009050730142480009060618112470009080333141460009090331133480009100725133480009110534141480009120432141470009130321122460009150419132470009171334242490009190624221490009200832131480009210420212470009221528131490009231329242480009251234241490009260827143450009270521111450009280520122470009290824132490009300425131470009310825131480009320720243470009331029332480009351128241470009361129143490009370219221470009381636443490009480626122480009491338232500009500227122470009510826212490009520830141460009530524131480009550630151480009570518113480009580517122470009590722143450009602643352490009621532313490009630519333460009651033212470009660323131470009671028212480009680234242480009691531242480009701230233500009720226111470009731140252480009751437441480009771935443490009780731133480009801237252450009811135351450009830223312450009850424131490009871124233470009882443451500009890621112480009900529252480009930840342490009950240342480009971227241480009980221211460009990213211460012010325222500012020828141500012031141251480012050417122500012060530152470012070627142500012080840251490012090629141490012100938241500012110840251520012121535252480012130210111450012150634132480012160842341500012170628132470012180824121500012190228322490012200525152480012211130251470012220522142480012231439151470012251143251490012260833121500012270210212440012280726112500012290943231490012300631141480012310830141490012330933242470012340632131500012360822132470012370734151460012380524152470012390625131470012550733151490012560827133480012571337143470012580743343460012591239151500012600731131500012661342242490012672250352480012681036153480012690831142470012701445353500012770524141490012780732141490012790520121480012801231241460012821132233500012831233342480012850721153460012860320212480012871936333490012881336232480012890318112460012961032141470012981428253490012990536141500013000932143490013011034352470013060929133490013080822213490013092349552490013111031151470013120521141460013130631122480013141134232490013161037252470013170741332480013180236331480013190727131480013220421132460013230326132480013240826112480013250526141480013261242243500013280225232470013300950352480013311351353500013321332151470013330626132490013350629141450013361032151490013371844342480013380220131480013391943352480013560519131470013580734222500013592245253490013601343242480013650841151460013660632131500013670724122480013680632131490013690829143460013731231142500013761239152460013780630133490013790828243470013800824132490013820723131480013860823131470013870824131480013881034251490013892348451490013900623142470013910413132440013930940251470013950525141490013960930153450014000751353490016961334243480018720218212500018961348252490019140418112460019650214212480019790524332480020010323322490020030217212500020040419222480020050426132480020061126142480020070315222440020082245453470020090839353490020100817132470020111023313470020121130132490020140215112490020151540342470020160520131460020171029251490020190621132460020200625233470020211030232460020220622122480020231331142480020240416132410020251442332470020260927231480020270217432460020281535442480020290540342470020300828121470020310836332490020320215212490020330520112500020340721133480020350319232470020361436252470020370825133460020380436233460020390321211480020400526132460020410429222480020421130322450020430427222480020441134343460020450930343470020462246352480020470734153470020481334342470020491627333480020501230433480020511135233480020521128142440020530725132460020541027142480020551027132480020561634342470020571327142500020580837331480020590525132480020600416112450020610413112460020621134221480020630820223480020640830322470020651022232480020660729152470020671028131470020681337141470020690226132470020720836133480020730718131460020741124343480020750821142450020760832222480020771535332490020780518312480020791428242480020802750452490020811645343460020820342152470020831440231470020840736241480020850925243470020860336432470020880833332480020900924131490020910619113470020920429243460020931029241510020940725242470020950928222490020960620132480020970822252480020980524132480020990730131470021000222212480021010517133470021020524132460021030625132470021040832253470021050628142480021061532243500021070729121490021081026131470021090329141460021100722233450021110620122460021120939253470021141634142490021151140352490021160420133480021170722142480021191742342490021200516212460021211028153470021220623222460021231030243490021240432332440021251330243460021261737352480021270623212450021280626322470021291033",
        "3234700213014292534700213113404524700213208321424800213306261314600213412382424800213510321524800213612291334800213714332315000213822403424900213907202214700214007201324800214111453334900214202154124800214406261414800214512252234500214608282424400214807314234900214913494534800215011402534700215113332524800215210212324800215310322534600215407212114600215518393524700215624445434900215706223124600215819372434800215904231314900216013332424800216112332424800216207281314900216308352524800216406394325000216506413535000216607241324800216716393434900216804221324500216913362534800217009222224900217115302424900217206424214700217311413514900217415333324700217508341524700217612302534600217711331434800217808311424800217912253134700218009282224700218108473534800218216312524700218312312434700218408251324900218520404334900218605181234800218704353314800218809311314800218910261324900219010282434900219107191214600219214413534800219307321424800219411352325000219514333534900219606373435000219714362424800219803291514800219907361324800220006251324500220112432424900220212394534800220316363424800220407201314600220505332325100220608201224700220702411514700220813452534600220905302324800221009271414700221105261124700221209333434800221321432524900221406281334800221508242324700221602171124700221711331534500221808392514800221907282214500222106261514600222222454535000222305193324800222406181224800222512311524700222606242124600222708281514800222807301514900222911393524800223010213334800223207261324700223303192214700223404211214600223508422424800223609163224800223718332424800223806322324800223907172224600224016423534700224112264234700224202355224900224312271414800224405292224600224518363524700224609363214900224708231334800224810332335000224908294334700225010302234900225108292424800225202142224400225306281314800225413372434700225512281514700225610321424700225809302224700225907331324600226111344434900226204182124700226311332434600226408392414800226509313324800226614272224600226702151124700226810272434700226907221424600227011292424700227111283434800227219443524800227319383424700227404261224600227502233234800227610212434600227707332324900227808312514700227906332424700228124495524900228205151214700228318342434700228409272414800228508382334600228608302214800228704151124600228912372325100229022452534800229108333324800229209323225000229302202124800229407323524700229513321424800229609231414900229718463524800229814352424900229903182124700230008443424900230111321224800230206201314600230315372324800230403173334600230505221234600230605271324400230706313424700230908413424800231003363324500231102183134600231208251434700231310333234800231406241324600231508283524900231609311324900231709373224700231808262424700231912331424600232007261534800232105281424900232208252224800232308361534600232413333524700232610392524800232702141214600232814332524800232907372314900233004211214800233108281324800233202122124800233305261214800233410251324800233519353524800233707221314900233814332424900233910331424800234012243334800234209493534900234306384334900234406201214800234509312314800234613361424900234708363534900234815432415000234906272125000235008361324900235106192124700235202123124600235322454534800235409444334900235508301424800235608301514400235709331324900235808281424800236004291314600236110513534800236210292314900236308281414800236424453524900236508302224700236610282414900236707231324800236810292524800236909261434900237006281414800237118345334800237203201234800237309232324800237407301224700237507221224600237606233124900237707261324500237816423534800237912343524800238013332434900238104181214800238204251324600238309311524900238426505525000238504202214400238608241225000238709272324600238813413314900238908273334800239004211224600239106171214800239210291334800239305181424800239408341514900239504291424900239617444424900239706301414700239808251414800239906201234600240012363524800240107191314700240214303524900240308342234800240406241214800240510252424700240607231225000240714424524800240804241324600240924454534900241009222424700241208332414900241311443534900241412283334700241508184134900241608242424800241818412424900241905243215000242008282314800242112403434800242208313124600242306182124700242404211224600242510373324800242615352414700242706321424700242825525424800242920403424700243006313235000243104301524600243214424314800243408262424700243626474434900243709363334800243810281314700243908233114700244013372334900244107231234900244208301414800244309322224800244408253224600244506342214800244614372524900244815322414800244911261324800245109311425000245211282225000245310332424700245408241514800245509362524600245612283424800245706321324900245806252314700245910273524600246015314524700246102171124800246207251324800246324455425000246513363524800246615324534800246711332424900246806242134800246904261434800247010372424700247106442514700247211314134600247408382524900247519335324700247609261424700247811341524700247906231114900248006251214600248104171224800248207201324400248308231224900248427484524800248508301224600248607261224800248711374534800248809302534800248907211314600249003452424900249123544535000249208301414800249308293234700249407251324800249506231224700249607281324600249712343524700249812422424800250007142134800250107331524400250611403514600250702112134600250802172224600251005272224900251105182124800251206391524900251311301534700251405431534700251516382524700251608211224800251711303434800251819362534800251909412524800252010363214900252107201314400252212342324700252309231224800252406271314800252608252224600252709302424800252802351124800252907272324600253008231314800253106333434600253211323414900253310221224800253416372314700253507332314800253623524534900253709242324700253806241124900253910282224900254008211314700254105312224600254205321514600254303261314800254410302534800254512342534700254609321424900254705361534800254805363414700254905373414800255006221234500255106211214800255224513514900255306302425000255407281424700255511253434800255606211314700255702182134700255811324534700255911301434900256010351524800256104191224900256210241414800256303182124800256408261524800256509514524900256605231324800256704182224600256802262234600256906321324600257005201224800257107291224900257203201424600257306171224500257408271424800257511412414800257606251234900257710281124800257813433314800257920484434800258009443415000258106361524600258207313324800258308242324800258407323235000258518463424800258603231324800258709282224800258807221314800258908352314700259009241324800259109341424800259203261424600259306272324900259404184134700259509242524700259607372524900259706272214800259803211324700259907241324700260016323314900260108232234800260207284334800260305202124700260507232334800260611332214700260708312414400260805212224900260908221314700261111303324800261204292424800261309311324800261406292324800261506261324800261606201234800261714332424800262002361514900262208281424600262308383434700262411333524800262512293524900262607242224700262705291324900262810321324600262905341514800263008311414500263114462334900263210361424900263308281314800263404381534600263514342334800263620545525200263706341424700263810342134800263907414424800264009352314800264104171224500264205283234900264314292434900264404211224800264522422534800264605191324700264711392424800264804283124900264909261324900265004241224800265108292314800265210392324800265310332214800265420382534800265518463424900265603221214600265710322524800265808261314800265909281314700266009251314900266103201214800266208211324600266310291324700266411302524600266608231324900266709532515000266803232134600266911361414900267008232434600267105221324700267207261324800267307142124600267410432415000267504201124700267608261424600267704311424700267806291314800267905362414900268109282324900268208402514900268311313424700268509334434800268607311324900268706331114900268805211214800268905221314800269007182224800269106331524600269208311414800269308342334700269403321524800269505262334800269603423325100269704223224600269808261324800270007281414700270104162224500270207402514800270311443424900270504201324700270614332324700270706221324700270813404325000270914364534700271208323334800271310402514900271402204224700271506291524700271622453514800271702331524400271812402235000271907291425000272109302324700272206171224800272309361414900272405383325000272514331534900272602381524600272702212224800272806322324800272912321324800273014352534800273204181324800273316402534900273412342525000273514362534800273608162224700273702181134600273816383534700273903303324800274121433415000274208311424700274306301334700274516333224800274602182124800274711384334900274808322224900274902242324600275208311314800275303201224700275509301314800275611353524800275715412424900275805201224800275911452524800276009281315000276105181134600276209291214700276304251214900276508252414800276606341424700276707291414900276814363325100276907321524800277110353324800277206331514700277307252324700277413422224800277508301424700277708261424800277808261414700277914393525000278005281214800278217371534800278306221315000278511362434800278606241214700278718442434900278806401534900278906381414900279005261324700279108251424800279214523524800279309281224500279510402324800279621472524700279709182234700279806291325000279906251314700280008341514800280110221314900280208251314800280312342434800280515382534800280611351414900280702142124700280907311525000281009341424800281109413324900281212374424900281305281324800281520424325000281607321534700281706211235000281804161124900281910302324900282005312324800282114364124700282204231314300282309261414800282419442514800282508261214700282608291224700282712403325000282803351424800282911362524700283010401514900283113322324900283204212124800283308231124800283507241215000283",
        "6093614148002837224445348002838163524248002839021321347002840022823247002841112631348002842164935249002843144234349002845132922148002846112915147002847022414248002848112912250002849133624248002850113432248002851284945348002852052513148002853083613250002855103524248002856044614250002857113214148002858092814148002859224635249002860103522248002861133424249002862093314149002863082212248002864052724250002865134645347002866123325249002867031821147002868083015245002869073314247002870093023148002871143414148002872052411248002873042213349002875103015246002876143221148002877062923248002878043224148002879093314247002880062513246002881103832149002882093224248002883042113349002884041411149002885214325349002886143823348002887092714248002888093313250002889043032149002890072512249002891062624146002892062423148002893052612148002895092622350002896083733348002897224535149002899082914147002900053413247002901062011249002902184124249002903194725348002905063424248002906082422248002907082811248002908082614248002909093513349002910083514149002911022023349002912103623249002913194533148002915083324148002916264655348002917082613249002918113515348002919113514149002920102633346002921113615147002922203935248002923062914247002925153222149002926071411248002927154014350002928102824346002929164544348002930083015347002931125545149002932031711247002933072413148002935113214149002936021021243002937133525249002938214445147002939081522247002940064024248002941062123248002942082613148002943184935347002945112932246002946022421348002947183725350002948021921248002949063423347002950062713248002951104214248002952063314347002953092712348002955093122349002956052824248002957244835349002958021221244002959032222248002960072822149002961123215347002962103624350002963114313150002965143625347002966021431248002967102212247002968072213248002969155025248002970183825147002971114425348002972103014149002973043223247002975265134249002976134115249002977073515347002978112314147002979123633350002980195434350002981062923149002982022511149002983103422250002984051923147002985072924248002986032614349002987072725347002988133524148002989174214148002990154635248002991031813247002992143125246002993203825248002995084335347002996092113249002997092313248002998082813149002999042412149003000021411246003001063614246003002072915346003003072613149003004113924250003005073114347003006042933248003007114024149003008062112150003009083925248003010032823149003011073013249003012051613247003013063221150003015082213248003016052714148003017072724250003018185425250003019153324248003020082814148003021123834348003022122824249003023063223249003025072313248003026163824249003027082714248003028082613150003029083124249003030063211149003031244835348003032073832250003033134223250003035073114246003036164925250003037093011148003038092624147003039052413147003040113524248003041114514149003042073014248003043174025249003816021531246300001122932248300002122533247300003092623246300004164115147300005154635148300006105542247300007154144349300008093023248300009062422246300010095235348300011082314248300012102231249300013062512146300014132943248300015051832345300016123423248300017194843347300018163613150300019143114149300020073313246300021062013146300022041811147300024122932248300025092712246300026041921345300027073614246300030063022147300031153633348300032112713348300033173044347300034112824147300035092825348300036102615248300037203834248300039072812247300040073414249300041153123348300042265135348300043113324248300044034425347300045144135348300046153024348300047133424150300048082414246300049093934346300050103223250300051084425247300052124133149300053153925348300054244443348300055093015348300056103923348300057143414248300058185254348300059122151347300061103834148300062114014150300063144734248300065144335248300066133014348300067134323347300068104315147300069065235147300070051622343300071135135347300072073213347300073132534348300074102513148300075102514349300076073215148300077174034347300078083615249300079092422249300080072814147300081083614347300082143814147300083174232348300084073314149300085194844349300086044225247300087023015147300088173834148300091042213146300092102613348300093134435347300094063224248300095093113349300096113211247300097114113349300098122624348300099112914150300100103425348300101123125348300102145235148300103083313147300105063613149300106073023148300107093223247300109143014247300110072913148300111094325248300112134124250300113154134149300115154244347300118134545347300119062111348300120134033249300121113523149300122083033346300123074415347300124112342249300125073413146300126092614247300127132614348300128163415347300129114215248300130142924248300131235035249300132082613148300133144343248300134122914148300135072713147300136225545248300137174325248300138042213247300139265945147300140062213247300141093615148300142133433347300143093014246300144041623245300145133523349300146051621346300147084025246300148102723249300149104223246300150092413149300151224224246300152054115347300153193824149300154113822149300155073014148300157084015246300158072713246300159102714247300160061712248300161113213347300162114415248300163104413249300164025835248300165093314150300166204734248300167063615245300168102513347300169082913345300170184435347300171102622347300172051913348300173062414249300174163625248300175072513246300176062215147300177102824249300179255635248300180092614246300181052022246300182144144248300183112413248300184223934349300185082623246300187072612147300188072613148300189084934150300190072513247300191075125248300192144235248300193081912250300194061811248300195123114148300196214325246300197094023147300198042813246300199193631349300200083414150300201194334148300203082713346300204123924346300205033514246300206102412247300207122934247300209266144148300210083214347300211092813147300212045015348300213102623249300214164624248300215093714147300217102523348300218072012248300219122813249300220092614148300221164224249300222163324346300223305555348300224142933347300225114212248300226113124349300227194024249300228093015149300229153725348300230061711248300231143313248300232112513248300233072212245300234113823150300235082714249300236244734249300237023433246300238102814148300239082412148300240062113247300241123013148300242113414248300243205334249300244154433345300245083715348300246134813248300247072613247300248113314348300249173714249300250123615348300251073745349300252173524149300253123424348300254103114147300255094135346300256082213246300257173825347300258103624247300259134015348300260204935349300261082314347300263184025250300264064724247300265145325149300266062714147300267103213247300268083013147300269134415349300270184314246300271102713347300272072313150300274153655247300275092813347300276093423247300277164025248300278112814348300279123215249300281082613348300283204725249300284072013346300285305645349300286143214348300287123323248300288082414248300289062712147300290085225346300291135034348300292123123248300293083123248300294051914245300295073013347300296123634348300298051921245300299103633248300300065635251300301043512147300302245035348300303153725248300304163524349300305093013148300306072313350300307113332349300308294955350300310123123148300311063123148300313024323349300314103222248300315123334348300316194334347300317054124247300318072414146300319204635249300320102413249300321164615146300322204325247300323194635350300324164234250300326031811348300327183223348300328154125249300329072714148300331254935248300332043213247300333154023347300334073314250300335073014249300337143925149300338024215246300339133234349300340123114347300341102513348300342105135250300343092913148300345084624247300346184445348300347113133245300348112824248300349123315249300350072514249300351153415148300352084015347300353133624149300354123624249300355072013347300357082422249300358112722246300359082813246300360071813248300363144234348300364185144348300365102414348300366092613149300368154024348300369134634150300370082113248300371082213149300373244235249300374062114247300375092513148300376073014346300377184334347300378174334348300380133014247300381082412347300382224625347300383153834249300384082214249300385025215149300386103414247300387072213150300388051712147300389113114248300390174945348300393143725348300394306055348300395254835349300396052414248300397143214248300398234435249300399173514247300400184525148300401143824348300402122614250300403113124348300404113823249300405102713149300406051911147300407103012248300408274855149300409183625348300410163514248300411104023148300412082513148300413104154348300414103614149300415102323347300416143323249300417112713249300418184644347300419083214349300420174534248300421134535347300422072614147300423103615147300424113214248300425061713346300426124734148300427124915248300428132722248300429143324248300430094615148300432143334349300433194145147300434083631348300435103715246300436124324347300437114115248300438144245248300439062111248300440093622250300441082011248300442174444348300443082514348300444104525249300445113414248300446093015246300447103114250300448113515148300449123614147300450153345347300451092714346300452052412249300453041811249300454174443346300455123725348300456195335347300457122724247300458193632349300459112933348300460103012249300461105735249300462062312249300463062113247300464133914249300465103215348300466092822249300467113422149300468113435347300469134635249300470041712249300471063014148300472063313347300473154133249300474142733348300475305645349300476284855247300477084415247300478153823248300479082614250300480234934247300481123414247300482062813246300483034221149300484102713250300485063013246300486114224348300487163722246300488134123248300489256544149300490163925247300491224424348300492103415246300493173734248300494093033248300496122933348300497174024347",
        "3004980218322463004992346353483005000528152483005010630143503005023053553493005032154443483005041136321503005051042252483005061141141463005071127141463005081854331493005090930151483005100927131483005110728141443005120724142473005131026141483005140823143503005151227132483005160850352483005171030132503005182250252483005190526112483005201742253483005211234142473005221849242493005230828121483005251027142473005270518122483005281048353493005290419213463005301045343473005311331221483005320924243473005331035252493005341344353483005350926142493005361138152463005371536243493005381431132483005391243352473005400847252473005411328141503005420930143483005430824132493005451640151483005460929143473005471737253483005483060452493005490929131503005500641221483005511437152473005521139242483005531751253483005541633142473005550826123463005560935322493005571740152493005581637333483005590832123483005602143241493005611557343483005621232232473005631536152483005640828141473005651029142483005662243252483005672754452483005681638343483005690724143483005703062453473005712248252473005721436142493005731023253463005750625122493005762041353483005770629131483005781339151473005790930131473005801134242463005811137343483005821137141463005830824122473005841437252463005851137153493005861938152483005871132152463005881039141483005890843252483005901432141493005910836152473005921544222483005932853343473005940837152473005950719133473005961332122493005970924131493005981033252473005990842132493006000830152483006010826222453006022545343503006031133132493006042751543493006050933152483006062152251493006071644343483006081038242483006091333152483006100722131493006110830231473006121137243483006131846423483006140830142493006151541141493006161340242483006171543252473006181833252473006191540251483006202759453493006210825142473006221032253493006231836333493006241641353473006250721132483006261754141493006271027241483006280622312493006291338242493006311028131483006322151253493006330622232483006341538243493006350830141483006360418113483006370932233483006381340342473006390734131473006400937141463006410628143463006421038232483006431131122483006441026152473006450925131493006471537232493006481635152473006491744133483006501734142483006510640153483006521340253483006530623131463006540934222493006551638343483006562146243483006572044341483006581449151483006590730142483006601032353483006612040433483006620826133463006631138252463006640821122473006650732141483006662653552483006671034131473006681650153473006691033142473006701035152483006712652353473006723056453473006730725131463006741229243483006750623131483006761228233463006770334322483006781026243483006792144352483006801236252473006811433242473006821231252473006831039151463006842859452513006850826213473006861842232483006871946332483006881442233483006891845242493006900832142483006911235232503006920932211493006931834342473006940825133473006950840242493006961337153493006971833131483006981433153473006991030252473007001534132483007011124131493007020725122483007030638252463007050521131473007062651353503007070930152483007081130232493007092045343493007101040141483007111138152493007120927142493007131228142493007151441151493007160550152463007171032133503007181137342483007190731142463007201759252483007211053353473007220627142493007231238241463007241436352463007251434322473007262246252483007271634143493007290518121483007301336143483007312451253483007320720132463007330531133493007351734243483007361549141503007371341153473007381537342483007391948343503007401038342483007410730242503007430823141483007451742153493007460936212483007472042333493007481630332483007491450151493007501124542473007512160453473007521536143493007531244251483007551031142473007561138251493007572757451483007581238141483007591333423483007600317423483007610223212503007621544353483007631236352473007651446331453007661442252493007671536131473007681228132473007691737353463007700421322483007710827132483007720725252463007731234352483007741845152473007751236252463007762150352473007771233253483007780929142483007791250353473007801350253493007811343253473007821838353463007830421222473007840824143493007851248353493007861439241503007871129133513007881345342473007891031142453007901838352493007910520131483007921242252483007931126232513007951547232463007960621142453007971024132473007981444241483008000822132483008011436143483008021839232483008031936453463008041142132493008050936142483008062657452503008071236151483008081036142483008091036252493008101232152473008112647352493008121548252483008130928132483008142856353483008151026232483008161646253483008170930132463008181338152483008192252152483008201842343473008212153352493008220927143483008230925131503008240428231483008251644333483008260727131503008271334332483008281341141483008291044322503008301240142493008311037152473008320224322483008330625122503008341342133503008352656352503008362043251473008371340151483008380928142493008390544241473008401441242473008411129142463008422048252483008432552342493008441034151503008451032233503008461946352483008470622133493008481027143473008490840133483008500933252473008510722131503008522453341493008531844232493008541143151483008551234232473008560524131473008572956553473008580729141473008590724142473008600731213493008611534141463008621652352483008631340252493008640729122503008650930131483008660930312473008670828132473008682355251483008690720142483008703057351483008710732132483008721437343473008731840252473008750735242473008760829152473008771041121503008781244121493008790931152473008800933143493008811332152493008821229153463008830621121483008841231142483008851145252473008860828131493008871140152473008880517122463008891139141483008901229241463008911126141483008920730242483008930831242473008940935122473008951646242493008960624233453008970735151473008980624132483008990930142503009001654353483009010637131473009021336142473009032662453483009040931141483009051342353473009060729132473009071643133483009080419132473009091641231503009100726252473009111556352463009121449152473009131937243483009150522122493009161342242483009171031242473009180934241473009191531343483009201439231503009211636151503009220837141483009230825131493009251230241483009260922151473009270744242483009281026142473009291138121493009301329143493009311145131503009321233151503009331231131463009351442141483009362653251493009370835151473009381646253493009391849242493009401031253503009410832151483009420824142463009432859253493009451235252483009461034142473009470830143483009481342151483009491743132483009500926132483009512247253513009521140252473009531642452473009550634141483009561232151493009570721233473009580721121493009592151253473009600830142483009610941232493009620621132483009631332151473009642152352503009651138151473009660830123503009670230131473009681234143483009691845353493009700840151483009711025142483009720629332483009730725142473009752952351503009762147341493009771033132493009780825141493009790221242473009801541352483009810843232483009821233152463009830936122503009841444252483009851443152503009861856253483009870834241473009881228152513009890632132473009902656331483009911741252483009920839142483009930721141483009940522141473009951129151473009961038243473009970742242463009981134122493009990416212463010001042342453010011037141483010021844252493010031240131513010040229141453010051660351483010060924131483010071036142493010081150242503010090722141483010100744332503010110928153463010121638251473010132553353483010150933212473010161338153473010170741242473010182855353483010190533151483010200931132493010212654352483010220931151483010231240252493010241234141473010250837241483010261737152483010271237142483010281335142483010291329313483010300358152473010311636242493010320926132483010331135132473010350727142473010360827141483010370827141483010380626141453010390420223473010401144151503010411941231503010420939151503010431045152503010452249251493010461545233503010471344332473010480624121473010491031121483010501231153483010511747242483010521047442483010530838151473010551443142493010560836142483010571240151483010580519121493010590730131493010601137222483010610434251483010620727141463010630824142483010650620121493010660838251483010671643131503010680838251473010691133242483010702248253493010712246342483010720935113503010730931151483010750939153493010761235253463010770937241473010780824142463010790752351493010801651442483010811041141513010821029152483010830831143483010851845231483010862653352503010870828212493010880624121483010890630132483010900824121483010911027141473010920448131503010932051252493010952246342473010961137251493010970929142503010981131141493010992448252493011001030132503011011027231483011020730142483011030620121473011050830141493011061136151493011071539131503011081032131493011090417111493011101237253483011111348142493011121034132483011130927141493011151944132493011160525142483011171053153473011181235141483011191246251483011201542152483011211535221483011221241232503011232758251493011251239142493011260828141493011271846242483011282149253493011291034132493011300535142483011310923141493011322052342483011331844251493011350927141493011360741151483011371340151483011380932141483011411533143483011481142143493011490729151483011502252351483011510635133463011521334241473011531031132473011550835253463011560625141473011571436133493011580837151483011591244252483011601640252473011611335131483011621134151483011630827142493011652352443503011660828121503011670721131503011680726112493011691940152493011700820132493011711757452483011721742153483011730720142483011750722122483011762459353473011771333142483011781445242493011790735132483011801031141493011810839152503011822352252483011832561352483011850824122513011860931151493011870531241483011881852252483011892050251503011901048342493011912253251503011921129152483011931038",
        "1324830119508271224930119627573524930119714431414930119810321414930119908291225030120026503524830120109441534830120215331335030120310241435030120530664534830120607211214930120707362414730120811281425030120914463514930121010352424730121103372314830121211301414730121312431514830121508191224830121610372524730121727594534930121814574125030121919342524730122008301514730122110281524930122212391514830122307231215030122511482534830122612462334830122711441525030122820471534830122907241514730123018533534730123117532424830123220643514830123310281524830123407512225030123524532534730123611353324830123710461515030123815281434830123905281234630124612371524630124823512514830125123563524830125218473324930125507351424930125611412424730125710421524830125808251324930125918422514830126008251334830126110413424630126210363315030126310321424830126515442324930126610351524830126705171234530126811301524630126918373234830127008341414930127209231314930127311362315130127508322434730127607351424930127706251324730127811291424930127908391414930128015331414930128115412434930128223563524830128308251515030128522462425030128613462324830128707241224930128809372234830128909211325030129008261224930129114372424730129216533534730129315383425030129509391414930129606181314730129719413424830129808231314830129912311434830130010291415030130106222224630130206422424730130309291214730130512301324930130616573524830130722523514830130828514534830130905281324930131013522424830131106322334830131226572515030131311584425030131412422315030131513341424830131619433424830131721521534730131809281335030131923603514930132011251334830132119512314930132215432434930132318411434830132514301514730132623502514730132707241424830132821421534930132913341414930133012351424930133109292214930133205161124830133311401414730133507261324730133610311314830133711321224830133826552534830133908221314830134514372524830134816433434830134915381524730135308221414930135508261324830135613371324830135710433514730135814363534630135912301315030136019422415030136108342414830136223572515030136316432514830136514391434930136622473324830136707301514830136809362434730136925512514830137006181314830137106241334830137210301215130137326653514930137608251114830137726533514830137811431524830137923472534730138010321315030138110272114730138219412425030138312331414830138609221224930138722472525030138809271434730138924482534830139009351315030139117433534830139226543514830139314352214730139508392315030139630694534730139714321514630139814402424830139912361425030140809452524830141313484534730141814321435030141926532314930142118513514930142816473335030142908231334830143909311415030144613371315130144812361324930144908391514630145608251315030145821402534930145908281325030146821541534730146909291414830147916392514730148628663514930148713333324930148813452514630148923522514930149109201414730149806242424730149915361414830150020441324830150106241414630150214473435030150309241414830150508301314830150707221324730150807161225030150911321424730151016393334730151129594525030151211321514930151312573534630151508301324830151610401334830151713412524830151810351514830151908241325030152002603324830152211281514730152513362514730152629624534830152816411434930152916583534830153122531524630153309271314830153510321534730153626494314830153814371514930153907261314830154820411514730155015534534730155110333424730155208271424830155516331424930155613351524830155710321434930155808231314830155908201214830156011382434830156323472534630156512331424830156624452414930156713331424930156824442524930157113372134830157507312524730157717341534830157807302315030158020492534730158112281414730158408281414530158505211224830158609271524630158711311324830158818491524830158912261234930159016361514530159120523434830159211342324830159511421524630159612422424630159806231224830159917481514530160012311524830160108251514730160208261414730160320462435030160613363314730160722472414830160813312534830160907331524830161125563534630161309241414830161608241314830161715401524630161809332424830162211271514630162624483435030162819412424930162919522534930163022512534730163115331524830163208201514730163306291224730163611432514630163812352434630165608242414630165810433524830166221462534630166508221314730166628704534730166712501534530166808291514530167817402534830168012421314730168220493534730168311341324730168717421534730169615522414630213208243234760000002143124760000402112124660000605161314660000702151124960000803112124560000902132224660001010243334460001102203124660001202192124960001502123124860001602114124560001703141124860001802113124860001902143124860002002142124760002110282414760002206161224260002302182114760002502123124860002611393324660002702163124860002802194324660002907203324660003008154124660003107224124860003205352424660003303202214560003502121124560003602115124860003708202124960003805172224860003902192124860004806213224460005003133124660005105181214860005206271324760005305311524860005403161124860005505201334560005602151134760005704212224660005810331434660005904242224660006003213124860006107142134760006203132124860006311312424860006405142124860006602233224860006710271434760007108221325060007206242324660007303161214660007503301424760007610381524760007816412434760007903142134860008004241524660008106221224960008205281424860008402281414860008502142224560008803322324860008910254324860009408292214760009510262324660009610263324760009704241314960009804182115060009906211324960010012232324960010106221324860010316404414760010404143224560010527524535060010606201324660010703291334660010810403424660010909163134660011020443434860011114294334960011308332534860011418353524860011509243424660011603151124660011706181334660011812434524860011904241414860012008202334660012104403214960012303232114660012503141124760012612322424660012702394424960012805201325060012907251324660013009291324860013110252324760013202162234760013305231324660013509341424860013604201214460013705251315060013803141324660014116343434960014310263314860014806261324860014904271324860015008224134860015111412524760015213402524760015302182124760015508172234760015608433414860015707183234260015805302524760015907251234760016012303414860016103162224560016212443334760016306312324860016505281314560016609232224660016706231324760016803141124960016903141114760017006182224860017114252324860017222504414960017309281434860017624455514960017702123124860017805322314760017906271324760018007411514860018206161224860018326475515060018417402524860018507252424760018617464314860018704311514360018803323234660018905293124860019104321414860019207351424760019502201224960019605173124660019703171324660019810321424760019904302324660020107282224960020205302214860020312312425060020618475425060020706362424960020812292434560021005152114860021107192124860021208241414660021507292224760021604222324660021705191324660021808241314860021911323414860022106172234260022211311314860022303171214760022616372524760022708462424760022811422325060022904282224760023011361534860023107221324560023206271324860023303213124860023418421424960023506201224860023604301124860023718392424860023803291324660023905221434660024105342435060024303311424660024616463424960024803161234460024905231214860025003301434860025109261225060025204262224660025512321324860025602313234560025705261324860025802223214760025919434534860026105344225060026210271514760026505241314860026608281434760026707263124860026811291424960026902131124560027107262424860027206372434860027306211424660027607204214660027806232224660027902211214660028004402424860028107342314860028202222134760028304131124760028407241424660028502173124860028705201224860028810302424960028903311424460029208221214860029308393314860029505272225060029803182134860029904272434660030005181124560030120432324860030204411534860030306311324760030502111124860030707261334260030805191214660030906224124760031004342334760031208253225060031305332314860031505202224560031606313334760031809271334860031907291424960032007202124560032206271124760032302162124860032509282524360032608241424860032704333324860032806221424660032904192124760033014304134960033113353534960033202112124660033304262225060033504161214660033608281314760033706401324960033817362524860033903272324660034003391534560034310482524960034521473425060034608303324760034804232124760035002212124960035104192124760035211292224760035322503524960035406363314860035607261124760035805231214960035907291314960036012363424960036110212224660036221373514960036315382534660036503181224860036614302334960036714473524960036802142134760036908142124560037009401514660037105403324860037208222224860037304192324760037508211424760037610391524860037702122124960037817413524860037913391325060038004172124860038105361314760038206311424960038308252424660038604221214760038806222124960038907301434860039008172124660039114433424860039220383534960039504232114560039613503524660039720483534960039802152124660039908262424760040010332124860040304472434860040506271214860040604174134860040802413524960040908302324860041015434535060041506243324760041609242534760041810334534760041904201124860042002141114660042202181314660042305261314760042505151214760042605263424760042804273125060042904221224960043308261324760043511302524760043602193224460043809263524760043907231414660044406211314860044612272424860044807271324860044907271224960045208282434760045507221215060045611262424860045812261324760045920372424760046019354524860046102132124660046305231424860046703293224760046810321424860046906201414660047007371424860047510341434660047606291415060047708281424460047809252524660047905262224960048008242324960048107382524860048216343224760048302182124860048606262324860048723495535060048803442324860048916354414760049016362534860049104381524560049306281314860049505181214660049606211234760049721373334860049822484524860049",
        "9113233248600500153725247600501103535248600502041922147600503082913247600505042613248600506073634149600507052013245600508052523249600509102713248600510103224348600511021021247600512061812344600513063615248600515062024246600516102923346600517081813247600518041723243600519021551247600520163724248600521082331246600522214345249600523072013248600525072412247600526051612147600527092813247600528031611247600529031321247600530073614346600531223925348600533072313247600535021421346600536072623148600537064225246600538062613247600539104323149600540093833149600543052213148600545234625247600546042621246600547143545248600548021311247600549224145348600550113324248600551052111148600552184135249600556123734148600557031911246600558062732148600559031822346600560072213349600561072413249600562103023248600563183433347600566022021249600567052224343600568022413348600569072623346600570112233348600571092314249600572041721247600573022822250600575051821145600576082822147600577153335248600578113524248600579092512149600580113235248600581042414247600582021421247600583022423247600584234354248600585031632246600586083015244600587051822147600588112935246600589174425247600590153825146600592093434250600593053533349600594043013248600595123234247600596163525348600597021311245600598032422149600600021331247600601224243249600602113523149600603062713147600604062712148600605113423246600606082422344600609062322145600610083424350600611093322246600612021612248600613063324349600615092713147600616052012146600617043122246600618092814248600619072934248600620062314246600621102222148600622062313246600623052712248600624062213247600626062513247600628042222249600629064034248600630073123149600633113033249600635052524247600637103034348600638072213247600639031411348600640092722249600641184744249600642031621249600643072422248600644073424249600645092724247600648041411246600649052413246600650062413248600651082724348600653062012346600654103223248600655051811247600657072813347600658082414148600660021631149600661052612246600662042013146600663042422248600664073844248600665062812248600666163825346600667244945348600668052414147600671053113148600673194334249600674021331248600675052012147600676073214147600678053715250600679041812148600681022112247600682072613248600683164825148600684072613147600685092722247600686063125244600688052421246600689052312150600690021541247600691063314248600692062313146600693074835148600694031922348600697042422251600698063323248600699133343347600702062324246600703174135247600704061321246600706062514248600707154435247600708112914347600710072322248600711203635247600712073013247600713041911248600714144425349600715073643247600716062313148600717031321247600718061912348600719083414147600720041413245600721074434248600722045034250600724092814147600725072614149600726144325347600727072511247600728092223148600729021812247600730094315249600731051912245600732123132246600733062424345600734074115348600735063513148600736093014247600737082531249600738051912147600739091721346600740042512247600741031521148600742061812248600743093313346600744103623348600745053535347600746052813247600748082714246600749052614249600750021921248600751092413145600753022612148600754042222246600755052012147600756083214248600757021621248600758043614349600759024525245600760042032148600761082422248600763062032347600764072324147600765082424247600768102713250600769144115150600770153523349600771031913247600773133425348600774072714149600775123224148600776133635249600777022512247600778062924147600779052423247600780062212148600782061813344600783084325248600784062513146600785084125249600787041311346600789062122249600790062012248600791124215148600792033923149600793043213147600794051712246600795021531246600796052013348600797112814248600798052312146600800073414147600801042732249600802063834348600803022122350600805061812248600807082513148600808082224344600809022143245600810062514246600812042622147600814042823149600815084124147600816081821245600817041712349600818022714348600819082614147600820031221245600821123724245600822042212247600824052112148600825063742249600826062713247600827021421249600828044324248600829063924149600830072312246600831083214148600833052213246600834031511148600835102714247600838063834248600839092634346600841123215246600843073014249600844023314147600845092622347600846102914149600847103414148600848061913247600850083025149600851133322248600853052632247600854062012249600855103515249600857114024150600858042313247600859041823347600860093214148600861021512246600862092323247600863042833247600864102222246600865064235349600866052014347600867052021248600868103514247600869214845248600871043024146600872031721246600873041924246600874041311249600875163434247600876083014147600877133425246600879104135249600880103024349600881033522246600882042623246600883072312149600884112733247600885112631248600886021331247600887021241248600888153324248600889092413250600892073831148600893113033247600894041911146600895123034247600897052112148600900020951248600901021621248600903042923149600905021031242600906102122348600908021221248600909133133248600916082624247600917021512147600918061421346600919021241250600925021211245600926021231250600927081911147600928021521247600929082613146600930051833245600933082222346600935042213246600936093923147600938022542148600939042212247600941021241248600955073013247600956052413247600958081531246600959072222247600960102613248600961224235149600962103412149600963062724247600965053015145600966062514345600967082933348600968022322247600969083213148600970062022247600971022221248600973103013250600975032012247600976021912247600977073233251600979042813246600980112613249600981062713246600982063213348600983042313250600984083313247600985032721248600986134135348600987031711247600988174143248600989022833249600990092915248600992043013247600993021421248600995091721249600996053424247600997022211349600998031421147600999091832347601000021521247601001033022347601002082412247601003062413346601005051512341601006021031244601007031812250601008031812246601009021431147601010032715345601011053113248601012082243247601015023623148601016073223246601018021221247601019031921346601020183735247601021051932248601022052012246601026092614246601033021311246601038062312247601058052332148601061142824248601065031212247601066081921246601068102613146601069163835249601077021531247601083032321248601086044133349601088021841250601089062614148601096072414246601098021421348601099091831347601100082932247601101063422248601106103225246601107021821248601108112021248601111072032246601112102513245601113062013246601116073525349601117071431348601118113833249601121102612148601126224235349601127082335346601128021231247601133154525146601136081923346601137133023248601138223754248601139021721246601155072723247601156061821349601158020911245601162092023244601163051512247601166021141248601168193543250601169021141247601177072822248601179143534247601186031021345601187021921247601188022941249601199062311247601200031211147601208265145249601211061741248601212204435247601216052222246601218063124348601222061921246601225022131249601226103015146601228031411246601229021331247601231244635247601233123432248601236061411247601238052024145601279062514146601288021541150601298021321249601311071712247601318051752348601319061932347601326021521348601328021241249601330022612248601333021221345601336102232247601339032721149601360112633347601366042623147601368041611248601369032313247601375081521348601377081622246601388112813146601390051732346601398021351148601399102824246601456051421246601500051712247601512062312248601515092613247601518031411246601519163134348601528021321248601555071621246601566024134250601567092925246601568031611245601577021221248601579063434247601588062512344601595073734348601598031921249601599063243248601600133244148601601072142247601606073434249601607021021246601608102624247601609163223249601611123124148601615113335347601616073113147601618051621245601619082914246601628072032247601633021423245601636133224247601658021141247601665021531248601666042621246601668021041348601669051932244601677102422347601678113423246601686041612246601688091832346601689113144247601696122322346601698103735348601699052832246601700093823249601702093015246601717062133248601718042215246601727102122346601728021731247601766021441247601777082724348601778133525345601788071421348601789112914147601798092312348601799082735347601800021222345601801041911246601808022323247601811033233348601816021131247601818021031246601825021421248601827031411247601828052413146601838021331248601857022342249601858123623348601860021221244601865102425244601866041821246601868062232344601869235345250601872114342349601877082233245601878061321246601880041421243601881081622247601882082421348601886072621350601888052333346601890072623348601898022832246601899152953250601900032222249601901071431246601908062914245601916021231245601918032721246601919021641149601921031621248601928021321248601929103734248601933052824248601939021341251601949062922248601952022321147601956062523248601958193834249601963021721247601965042123244601966041312148601968051912146601969073314148601975073633247601985021041246601988021441249601990061321246601991123734247601992062413244601995091832248601996093013147601997021221248601998021331248601999073322150603000093024249603001154424149603002224634149603004082622249603005193835248603006072712348603007113515348603008033215247603009113632247603010113214248603011194635250603012123113248603013072513247603014052221246603015093414148603016053615249603017093615247603018041913247603019163042347603020123512249603021043715146603022062313149603023093614146603025112313247603026113725146603027032022246603028083423149603029052512249603030103224146603031194325247603032153724248603033072714246603035051613247603036072913148603037063624148603038083013349603039113734347",
        "6030401538252496030410621132496030421542241496030430215122486030451746252486030480730121476030490517121476030501028142466030511234222496030522148253476030530215111476030550421111476030570630143466030581336242486030590626141486030600324132476030612350353496030620722132486030632140352476030650843243486030660620122496030672852353476030681537332506030690630153486030700628133486030710418111506030721123131476030730526122516030750621131486030760725142486030771230232456030781342352486030790829142476030800626131486030810626232486030821036223476030832752551496030850925142466030860622142476030870926312486030881330132486030890631232476030901545151476030910623142476030920829152486030931233243466030950936153466030960428221496030971132152486030980626132486030990627332506031000621122476031010428131476031020524121466031030641251516031050530243496031060834141486031070414122486031081033252476031090928141476031101438342486031110414111476031121131222476031130329142466031152452252486031160529131486031170524143456031181344422506031191242353486031200837121496031210738251486031220545352496031230936242486031242447353496031251332141496031260723132486031271543422476031280213112476031290525311496031300937132486031310937351486031321332122486031350735241486031360321131486031370937153486031381042342486031391134131496031501637142496031510331231506031530415122466031551340253506031561434233506031581436242486031590531131486031601327333476031610727131486031620736242476031631751251496031650527132506031661133231476031670212112486031680725141466031690830151486031700220112466031711237353486031720731141506031730725132496031751840211496031760623132486031770832131496031780734232476031791240453466031800521132486031810823132486031820320131506031830624112496031851230253466031862353451506031870418132486031880831133476031890632152486031900622142486031911234152486031920930131486031930424123466031940420113476031950215212486031961431152486031970823233456031980225312466031990219112496032001337352496032010629132516032020319141486032032144252486032050417121486032060728231486032070320121486032080523132496032090418111476032100418132476032111242253486032120936242486032130414111466032140421131506032150526232506032160544151486032171033132496032180619141476032191129232486032201436352486032210842242486032220832132476032230828131466032251134212486032261341151496032270417122476032282044443496032290520133466032300531242486032310416122486032321240241486032330322312496032350314112486032361135442506032370319112486032380520141486032390830142466032481037153446032551032121486032562753452496032571330143486032581025112486032591126512506032601430253476032610537222476032620825142476032660828132486032671836253486032681036413506032691845353496032700835231506032711027132476032720547152496032730526232486032750926133486032760624112496032770319132476032780649342496032790524232486032800630141476032811029152486032820625141496032832142343486032840626133466032851642143486032861245343486032880215312476032890830121486032901734252486032910626141466032930828151456032961634342486032971336333486032980823212476032990415122496033000823242456033010825113536033031236231486033051131342476033062244353486033070521141506033082039352486033090722122496033100415122476033111439132516033121025141486033130833143476033151334152486033161843252486033170224212476033180343242496033191440252496033200930142496033210723121486033221436152496033230215212476033241339353476033250521142496033260522132486033270733142486033281838332496033290622121486033300942321476033310635152486033320625123486033330528111486033340528152456033350835121486033360834231466033371237322496033380624212486033390827132486033411332332486033440830142486033450321312486033480523132466033500423132496033510623111506033520626151486033531549253496033550733122486033560832132486033570516132486033581140353486033590537152466033601040252466033630425133466033650220122466033660337441516033670722132476033680217212506033690424322466033700627151486033730936132506033751337232496033760727141466033770224132456033780337153466033791029342476033801534141496033811035342476033820328251476033831124131476033850622132486033861242232506033870625112486033890735231516033900625132486033910530221506033920625252456033930227242476033950430231476033960939241486033980439151486033991742251476034001036153466034020530151446034060621131476034071752253466034080421121506034090423151476034161130233466034180624221476034210934142506034290335141476034351746153466034390630132476034440723322486034560827232466034581340141506034592355342476034661043412496034770526222486034860726332486034881136152466034890829131486034961236242496034991232151486035000833231486035011125432486035050830242476035060427122496035070930253466035080419122476035110518131486035150317122476035161945352476035170422222476035180419131466035190728111496035200626132456035271733142486035280734341486035290221232486035301232242486035331244442476035350523152456035360431232496035380847352486035510318122476035560627142476035570729132446035580321112496035590734131466035650422212506035660417132476035670733152466035680325242486035690419122476035770926132486035780634142486035790926143486035800444223506035830826232486035850630151476035860525221506035870218211496035881738342496035890418232466035900728142476035951233133496035961027352466035981146342486035990524133476036000620112496036011553352496036020928131496036050521222466036060627342486036071032132476036081045242496036090316111466036101233141486036110718133476036121429252476036130924242486036151030142476036160337151496036171023121496036181954352506036190239351476036261550443496036280724233486036292356452506036300628141476036331331241486036361041342476036371038141496036380929233506036390418132486036480617111476036501541342486036551139152496036560621122496036571145231496036580217212476036591228342476036601637231496036611134132486036621232333486036632044353496036650434142486036661335322496036671342443476036680733251486036690735132486036760417122466036770529132496036782144352496036791238231496036800830131486036811231141506036820537142486036830937351496036851034131486036860833353486036871143332496036882240253486036890214112486036901235342486036930431132476036960744253486036970224123486036981145253486036991232232496037000822132486037010826132506037031038351486037060328212506037070420212466037080223222476037090834151486037110322121466037120927243496037131330212486037160738241486037170630141486037180426152476037190521122466037211035232486037220830141466037250942221496037261434132486037270634122486037281233333486037290728143506037300936331486037330925243476037370830253486037382248352506037390827121486037550526132486037571850253496037580935153476037590524142496037660324211476037670635243486037680520122486037732056351486037760824112476037771134232496037780860352486037790834153476037860924252486037870324141496037880520122496037890726121466037900934132496037970624121466037980936142486037991831452466038001642253486038010422142466038031342241496038061531331476038080425131496038090725241446038100724131496038110619131486038130337142486038150631152466038160322222506038170524132486038180730131476038190930122496038220534152486038230948352486038250622131486038261033152466038280330153476038290936151496038330222241466038360421142476038380633122486038390525131486038430243151476038480423132476038550416113486038560421121496038580516112466038591538332476038600620122496038610636142486038630534142466038660216123466038671232232486038680421112486038690420122496038710525222466038761237253466038770224121486038780730152466038790731143486038801135132506038811540352506038820928223476038830219222476038850621223476038860528112466038871034351496038880829232486038890522132476038901942251496038931638513486038950832132486038960219132466038971039252486038980531122496038990215213476039001030142476039011130232486039030836131486039061139352486039080623133486039090826131486039121434141496039151026223486039161133141466039170525122486039180930152486039190429232466039202143443486039220932152476039260635231496039270820231476039280839332496039291750352486039311542252476039331438243486039362345353476039371034141516039381548253486039390220312486039480929132496039490635141506039502151252496039551033333486039561036223486039581242242486039590935141476039601035243486039660725142466039670321111496039680533133496039691028142486039700419121486039761134232496039771130142476039781440243486039791836331506039801235222506039820822131476039830830223496039851534242486039862948553486039870516122486039881235152466039892245353486039901234311506039911539333506039920838251486039931934442486039951027112496039970827232476039980421212496039990732232496050010622131476050030634141486050050517122486050062148353506050070629122486050080422122476050090217121486050110326123486050160728121466050180831243496050201230232506050280732131486050330429142506050500620132476050550532142486050561132151486050581545332516050602445252486050660724121486050681036142466050691242143486050770625141476050800725112486050860933152466050880928151476050890225133486050900432242486050980524111496050990431142506051001237252496051080323142466051112241352486051160427141456051171033452476051181136242506051220424121486051231036243486051280828152476051331536242486051360635231496051380621132486051510526131486051550728142496051580824123496051620939142486051660927132476051670837132496051681541233496051690226232496051770834131496051781344253506051790540342486051800626131496051830722131496051860930142486051880733253486051890836221486051961441252496051981140242496051990322142466052081332142486052181230142496052221036252476052280927133476052551052152516052581438232506052590518122496052660320132486052680426141496052771232142476052860835152476052871651",
        "34250605288124925149605289204625348605296022411148605298083213249605299054015248605300042312148605303144514149605305112724247605318134024349605319092513248605333082824146605336053215246605337042013247605338022623249605339042813249605358204335348605365103515248605366124425347605368021712145605369042312147605376254835248605377042411346605378092824250605388063413247605389123414150605398093723248605399093414148605488094544249605499042435248605500062314249605507032113248605555092813148605566114015248605567052213249605577074332351605580134015249605588163414148605589214035250605598104435148605599042814247688001255635248688002193942349688003225235247688004115033151688005133725247688006183725247688007123015248688008305055248688009031421247688010194925248688011144223250688012234354348688013092815247688015072114249688016081921347688017195144348688018164144247688019244544348688020306325349688021113514249688022063315247688023133823349688025306544249688026134222349688027193735247688028265935350688029082521249688030123213348688031256635147688032082815147688033094715248688035254934250688036063242146688037245544249688038083313249688039204725248688041213954246688045184423349688046164522147688047163634248688048307145349688049173832147688050062323146688051144015148688052194034246688053123614247688055153714247688056194815349688057173811249688058122913247688059204835349688060102813148688061174212150688062143625344688063123025246688065092623346688066056215347688067092513350688068134525346688069124425149688070123315248688071184733348688072224854349688073164522348688075051713348688076041912147688077153514147688078103522351688079235125148688080123315249688081143915347688082234945249688083123623348688084143815248688085072914147688087063013249688088132924249688089082815148688090255635348688091133814148688092112813149688093143215148688095164025346688096124515249688097204333149688098082713247688099163742247688100082213148688101062813248688102165235249688103194023348688105134123147688106114725247688107183924348688108133614247688109114615248688110265445348688111122843246688112195025249688113102513248688114154032245688115134524349688116132924248688117123315147688118143915246688119123615246688120214544348688121085215246688122163535248688123305535348688125215425148688126204445347688127224535148688128112112249688129113013148688130164114348688131143831248688132102814348688133163713246688135235234248688136124713148688137126132249688138214424249688139092322249688141305945147688143256845150688146156045249688147285835149688148163615246688150254925349688151072513247688152124013248688153143215247688155153715148688156104114249688157123315248688158225234347688159214115249688160114724349688161072213247688162112713248688163133914149688165153824347688166074225146688167306645348688168184325349688169073133248688170245225348688171163915248688172265635348688173193614247688175144724249688176124114347688177092913246688178143513248688179204625349688180113133346688181204225149688182224325349688183285444348688184082412246688185144333247688186112915248688187122922247688188102523248688189083613347688190153214247688191184725249688192134033248688193092713247688195256035349688196063915246688197123712246688198072514346688199153824249688200255245349688201083015149688202184433348688203114324250688205286435248688206214624248688207194822148688208133024347688209204323348688210194425147688211092112249688212082714245688213123031247688215123615250688216205224250688217102914149688218184324250688219102213248688220254943247688221184715247688222194733349688223133534245688225133814146688226184325248688227175835348688228204925348688229174915247688230163011349688231184525348688232072514346688233306035248688234245235247688235142932249688236092514246688237063312248688238133922146688239184324347688244104524248688246124015246688247062812348688248184224345688249234435347688251073315148688252163122249688253143712249688255123314349688256234454149688257305535149688258265635348688259142914148688260307235348688261285324349688262244425148688265134513246688266103733249688267082615248688268105835248688269122615247688270165335248688271031931146688272154515248688273164015347688275174025247688276082812145688277144014347688278032214347688279194232248688280093715247688281123525248688282144815348688283164415248688285072012147688286225435248688288093214148688289052212248688290163713148688291154715348688292124415348688293164422148688295154325348688296133914250688297093124248688298062313146688299153124348688300305935348688301163735348688302123614246688303062923247688305092914247688306153522246688307225325148688308286235249688309134213250688310123013247688311154015348688312255025349688313305845348688314083415248688315144231247688316185124247688317093013147688318193835346688319163822349688320163822348688321132924346688322174944249688323226325247688325134023148688326143625146688327153424347688328266125349688329103113250688330123414249688331154333247688332214525247688333235635146688334082412250688335134315248688336113925347688337204525347688338103113149688339133615148688343224835147688345114213149688347295655248688348102915148688349072424246688350124014348688351102812248688352234724349688353194825348688355113113149688356144624147688357092412348688358123113347688359245325150688360124024249688361265454349688362285535247688363062112346688365155225348688366062013246688367114214150688368245735347688369143714246688370092512249688371245625347688372244845249688373092912247688375154525248688376245125247688377133212349688378214434249688379224825249688380244625248688381245124249688382164425347688383234825349688385214134246688386164835249688387195635148688388254635149688389061812248688390164035246688391142713349688392265235148688393113315248688395092613248688396224034347688398123415247688399123715246688400204734349688401244725249688403265435248688408123125146688409245545347688410092824247688411154235348688416305725149688418164825248688419255625249688420092413248688425051412344688426103114348688428123522248688429083615147688432206144249688433225335248688435164215346688439132414249688443142911148688448124224348688449234625347688450184215150688455123715250688456205025347688458173813148688459041311248688466082513349688468071813348688469183332248688472123135347688475091921247688478275525246688479164413250688480205015348688484183724346688485256034250688486184124150688488134114148688489133014148688496086315146688498286055350688499184234348688500155025346688501113215347688502245434147688503255335246688505102212246688506073221348688507226044349688508254824249688509102513248688510143915148688511174215350688512204323348688513073614247688515275125347688516134535247688517133823250688518183833147688519256245351688520102913245688521285745349688522082815147688523186025347688525295545349688526061612148688528092813149688529082714249688530276535349688531255035349688533092314148688535265435349688536234733249688538071822246688539154115347688543093834248688545265535346688548184935246688549195835347688550133414248688551245115148688552104324347688553113725246688556194325345688557122915249688558133113248688559204435348688560123614348688561093023248688562103115149688563082613249688565112914349688566062011249688567112524347688568114235248688569032211248688570061712248688571113413248688573153614348688575062313145688576082615150688577133715348688578093233348688579102614247688580143514247688581062112148688582183925247688583164825148688584184825346688585185844250688586113413247688588112514249688589163113247688590143615247688591153624348688592123515147688593225124349688595183814348688596225844347688597103215248688598234725248688599113035246688600173913248688601204524248688602092913248688603265735347688605184324247688606051913248688607174615248688608164045247688609153114248688610265825248688611174522248688612133112347688613084015247688615153735347688616082113250688617042532247688618184315347688619184015347688620193823349688621123322248688622026014349688623082914247688625264925349688626143925248688627306045249688628225024348688629245545148688630305545348688631123215348688633123014247688635296725347688636154325248688638102813347688639103415246688646144223250688648164325346688651123815148688652245235248688653173422148688655286434349688656123815349688657092715147688658134215247688659112714148688660103325347688661286535348688662296735247688663164525248688665153213148688667124414148688668296035249688669164925350688670134715248688671123814349688676224334247688677245425348688678184734148688679195115347688680113715347688681092413150688682124415349688683183615248688685174625348688686204532348688687082313348688689204825350688690194032247688691265635347688692143324146688693265615346688695102514147688696072923247688697123415348688698204232247688699245424348688700244935248688701133214249688702276045348688707102914247688708122914248688709203915347688710145122248688711245025347688712113214246688716143314347688717134025344688718123113249688719195215247688720275425248688721174215348688722093113248688726144535346688727224725147688728183834346688729244535348688733264515348688737123215348688739041412147688750122513248688755072513346688757235035147688758133623248688759144615345688765133825145688766306745348688767133812250688768143913250688772093533348688775123445245688776143715147688777184244247688778153025247688779132824348688781185022148688783225045346688785235225348688786204315348688787225234248688788214415248688789072714147688790153915347688793123615346688795174645147688796145325246688798163423348688799123823348688800285235349688802215145148688805133714147688807285925248688808306845247688809245835348688811164915147688813307325246688816092814246688818155135246688819072114247688820306545247688981193553348"
    };

    static String PROF = null;

    /** 线上股性表（从电脑面板拉到的；13 字符旧格式与 15 字符新格式都接受） */
    static String PROF_LIVE = null;
    static int PROF_LEN = 0;

    /** 套用线上股性表：定长 13 或 15、按代码升序，否则丢弃继续用内置。返回条数，失败返回 0 */
    static int applyProf(String body) {
        if (body == null) return 0;
        String t = body.trim();
        int rl = 0;
        if (t.length() % PREC == 0 && t.length() >= PREC * 100) rl = PREC;
        else if (t.length() % 13 == 0 && t.length() >= 13 * 100) rl = 13;
        if (rl == 0) return 0;
        int n = t.length() / rl;
        for (int i = 1; i < n; i++) {
            if (t.substring((i - 1) * rl, (i - 1) * rl + 6).compareTo(t.substring(i * rl, i * rl + 6)) >= 0)
                return 0;
        }
        PROF_LIVE = t;
        PROF_LEN = rl;
        return n;
    }

    static int profRec() { return (PROF_LIVE != null && PROF_LEN > 0) ? PROF_LEN : PREC; }

    static String profSrcTxt() {
        if (PROF_LIVE != null) return "线上 " + (PROF_LIVE.length() / profRec()) + " 只";
        return "内置 " + profStr().length() / PREC + " 只";
    }

    static String profStr() {
        if (PROF_LIVE != null) return PROF_LIVE;
        if (PROF == null) {
            StringBuilder sb = new StringBuilder(96000);
            for (String s : PROF_SEG) sb.append(s);
            PROF = sb.toString();
        }
        return PROF;
    }

    /** 二分查股性：返回 {β×10, 日波动×10, 流动性档, 回撤档, 放量档, 该股T+1胜率, 命中} */
    static int[] profOf(String code) {
        if (code == null || code.length() < 6) return null;
        String c6 = code.length() > 6 ? code.substring(code.length() - 6) : code;
        String t = profStr();
        int rl = profRec();
        int lo = 0, hi = t.length() / rl - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int pos = mid * rl;
            int cmp = t.substring(pos, pos + 6).compareTo(c6);
            if (cmp == 0) {
                if (rl < PREC) {
                    // 13 字符旧表：没有回撤档与放量档，用 0 占位（页面据此不显示）
                    return new int[]{
                            Integer.parseInt(t.substring(pos + 6, pos + 8)),
                            Integer.parseInt(t.substring(pos + 8, pos + 10)),
                            t.charAt(pos + 10) - '0',
                            0,
                            0,
                            Integer.parseInt(t.substring(pos + 11, pos + 13)),
                            1};
                }
                return new int[]{
                        Integer.parseInt(t.substring(pos + 6, pos + 8)),
                        Integer.parseInt(t.substring(pos + 8, pos + 10)),
                        t.charAt(pos + 10) - '0',
                        t.charAt(pos + 11) - '0',
                        t.charAt(pos + 12) - '0',
                        Integer.parseInt(t.substring(pos + 13, pos + 15)),
                        1};
            }
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }

    static String liqTxt(int lv) {
        if (lv <= 1) return "难进";
        if (lv == 2) return "偏薄";
        if (lv == 3) return "正常";
        if (lv == 4) return "充足";
        return "厚";
    }

    /** 回撤档 → 文案（近 250 日最大回撤的档位，不是预测） */
    static String mddTxt(int lv) {
        if (lv == 2) return "回撤较浅";
        if (lv == 3) return "回撤中等";
        if (lv == 4) return "回撤偏深";
        if (lv == 5) return "回撤很深";
        return "回撤浅";
    }

    /** 放量真实性档 → 文案：这只票历史上「放量之后」到底涨不涨 */
    static String vtTxt(int lv) {
        if (lv == 3) return "放量多为真突破";
        if (lv == 1) return "放量后常走弱";
        return "放量中性";
    }

    /** 详情页股性一行：只讲这只票自己的性格，不做胜率预测 */
    static String profTxt(String code) {
        int[] p = profOf(code);
        if (p == null) return "";
        double beta = p[0] / 10.0, vol = p[1] / 10.0;
        String el = beta >= 1.24 ? "高弹性" : (beta >= 0.84 ? "偏高" : (beta >= 0.57 ? "中性" : "低弹性"));
        StringBuilder sb = new StringBuilder("股性：");
        sb.append(el).append(" β").append(Fmt.fmt(beta, 2))
                .append(" ｜ 日波动 ").append(Fmt.fmt(vol, 1)).append("%");
        if (p[3] > 0) sb.append(" ｜ ").append(mddTxt(p[3]));
        if (p[4] > 0) sb.append(" ｜ ").append(vtTxt(p[4]));
        sb.append(" ｜ 20日额").append(liqTxt(p[2]))
                .append(" ｜ 该股历史T+1 ").append(p[5]).append("%（仅事实，跨期相关0.20，不用于选股）");
        return sb.toString();
    }

    /** 放量注释：给加分明细里的「量比>2.5」用；该票 vt 档偏低时提醒别把放量当利好 */
    static String vtNote(String code) {
        int[] p = profOf(code);
        if (p == null || p[4] <= 0) return "";
        if (p[4] == 1) return "（该票历史放量后 3 日偏弱，量比这一分要打折看）";
        if (p[4] == 3) return "（该票历史放量多为真突破）";
        return "";
    }

    /** 名单风险敞口：给出今日名单的 β 中位数与最高，回答「是不是同一类票」 */
    static String poolBetaTxt(List<String> codes) {
        if (codes == null || codes.isEmpty()) return "";
        List<Double> bs = new ArrayList<Double>();
        double hiB = 0;
        String hiC = "";
        for (String c : codes) {
            int[] p = profOf(c);
            if (p == null) continue;
            double b = p[0] / 10.0;
            bs.add(b);
            if (b > hiB) { hiB = b; hiC = c; }
        }
        if (bs.size() < 2) return "";
        Collections.sort(bs);
        double med = bs.size() % 2 == 1 ? bs.get(bs.size() / 2)
                : (bs.get(bs.size() / 2 - 1) + bs.get(bs.size() / 2)) / 2;
        double hi = bs.get(bs.size() - 1);
        int same = 0;
        for (double b : bs) if (b >= 1.24) same++;
        StringBuilder sb = new StringBuilder("名单 ").append(bs.size()).append(" 只 ｜ β 中位 ")
                .append(Fmt.fmt(med, 2)).append(" 最高 ").append(Fmt.fmt(hi, 2));
        if (hiC.length() >= 6) sb.append("（").append(hiC).append("）");
        if (same >= 3) sb.append(" ｜ ").append(same).append(" 只属高弹性档，回撤会同向放大");
        else if (hi < 0.84) sb.append(" ｜ 整体低弹性，涨跌都偏钝");
        return sb.toString();
    }

    // ===== 止损生存率（v7.23 新增）：样本库 254.9 万条 MAE 实测，250 日线性衰减加权 =====
    // 口径：T+1~T+4 逐日最低价相对买入价（样本日收盘）的累计最深，与胜率表同一批样本。
    // 只回答「这个止损会不会被常态波动扫掉」，不改止损位（ATR 1.0 仍锁定）、不进排序。
    static final int[] HIT3 = {40, 49, 53, 57, 61};        // 4 日内触及 -3% 的概率 %
    static final int[] MAEMED = {227, 281, 310, 337, 375}; // 4 日内最深中位（÷100 得 %）
    static final int[] MAEP25 = {427, 523, 574, 630, 722}; // 4 日内最深 p25（÷100 得 %）

    /** β 五分档（边界取自 prof.json 全市场分位） */
    static int betaLv(double beta) {
        if (beta < 0.53) return 0;
        if (beta < 0.77) return 1;
        if (beta < 1.03) return 2;
        if (beta < 1.43) return 3;
        return 4;
    }

    /** 止损距离 × 该档常态波动：太浅必被日常波动扫，太深等于没设 */
    static String stopNote(String code, double stopPct) {
        int[] p = profOf(code);
        if (p == null || stopPct >= 0) return "";
        int lv = betaLv(p[0] / 10.0);
        double d = -stopPct, med = MAEMED[lv] / 100.0, q = MAEP25[lv] / 100.0;
        StringBuilder sb = new StringBuilder("止损 ").append(Fmt.fmt(-d, 1)).append("% ");
        if (d > q) {
            sb.append("偏紧：该档 4 日内 75% 会探到 ").append(Fmt.fmt(q, 1))
                    .append("% 以下，被扫属常态波动、不等于走坏");
        } else if (d >= med) {
            sb.append("在常态区间：该档一半日子会探到 ").append(Fmt.fmt(med, 1))
                    .append("% 附近，触发多属正常回踩");
        } else {
            sb.append("偏松：该档 4 日内 ").append(HIT3[lv])
                    .append("% 会先摸 -3%，浮亏主要靠时间扛（3% 止损不加滑点时期望仅 +0.03pp）");
        }
        return sb.toString();
    }

    // ================= 战法表（11:40 每日战法 + T+N 高溢价名单，pick.json）=================
    // 口径：tactic.py 从全样本算「市场档 × 加分档 × 次日跳空 × 持有期」的净溢价，
    // 只收 n≥1200、前后半段同号、3 年中≥2 年同号、笔均净>0 的战法；pick.py 再套位置修正与避雷。
    static String PKVER = "", PKDAY = "", PKMKT = "", PKCONC = "";
    static String PKST = "", PKBANNER = "", PKNOTE = "", PKONLYSIG = "", PKBUY = "", PKBATCH = "";
    static String PKTS = "";   // 10.7.33：时点条「距今多久」用，pick.json 的 ts
    static int PKOBS = 0;
    static double PKM20 = 0, PKNAS = 0, PKACT = 0.30;
    static int PKNCAND = 0, PKNNAME = 0;
    static int PKMAXLINE = 2;
    static final List<String> PKTAC = new ArrayList<String>();
    /** 战法结构化字段：{名称, 日均净溢价, 胜率, 赔率, 样本数}，给精简视图拼短行用 */
    static final List<String[]> PKT = new ArrayList<String[]>();
    static final List<String> PKROW = new ArrayList<String>();       // 全部（兼容旧页面）
    static final List<String> PKROW_OK = new ArrayList<String>();    // 过门槛可执行
    static final List<String> PKROW_W = new ArrayList<String>();     // 只观察
    // 9.10.28：相对最优。打分达标（≥6，C 档 ≥7）但收缩后期望仍为负——
    // 结构是当日最好的，绝对期望却不为正，所以既不能进「可做」，也不该混进「观察」。
    static final List<String> PKREL = new ArrayList<String>();
    static final List<JSONObject> PKP = new ArrayList<JSONObject>(); // 结构化名单（三行排版用）

    /** v9.0.0：按代码取服务端名单行（可做判定的唯一权威口径）；不在名单里返回 null */
    static JSONObject pickOf(String code) {
        if (code == null || code.isEmpty()) return null;
        for (int i = 0; i < PKP.size(); i++) {
            JSONObject o = PKP.get(i);
            if (o != null && code.equals(o.optString("code"))) return o;
        }
        return null;
    }

    /**
     * 8.24.0 起：首页行「股票后面」的净期望短标签。
     * 8.24.1：胶囊只放「净+0.46%」，窗口拆到代码行尾（名称行宽度不够，8.24.0 把「净 +0.46%·T+2」塞进去被压成两行）。
     * 口径只有一处：名单里有这只票就用名单的 net/hold（与详情页判定卡同一个数），名单里没有才用本机格档估算并加「≈」。
     * 返回 {数字文本, 正负("1"=非负), 是否服务端("1"=名单), 窗口文本("T+4")}；连 t1 都没有就返回 null。
     */
    /** 8.24.9：首页与详情页共用同一套净期望口径——用户实测两处数字不一样，根因是首页估算路径
     *  只算了格档期望（expOf），漏了详情页的「位置 + 市场」两项修正（pmAdj），窗口也用了另一个挑法。
     *  返回 {net（0.01% 为单位）, 窗口 1..4, 是否名单 1/0}；连 t1 都没有则返回 null。 */
    static int[] netPick(JSONObject o) {
        if (o == null) return null;
        String code = o.optString("code");
        JSONObject pk = pickOf(o.optString("code"));
        int hold = 4, srvNet = Integer.MIN_VALUE;
        boolean srv = false;
        if (pk != null && pk.has("net")) {
            hold = Math.max(1, Math.min(4, pk.optInt("hold", 4)));
            srvNet = (int) Math.round(pk.optDouble("net") * 1000);   // 9.1.2：统一 0.001% 为单位
            srv = true;
        }
        // 9.1.2：本股自己的样本优先（笔数 ≥30）。算法与 9.0.x 完全一致（同一批回放明细、同一个 0 点、
        // 同一套扣成本和窗口），唯一差别是样本范围从「整格所有票」缩到「这只票自己的每一笔」。
        // 单位 0.001%：0.01% 会把每只票的差异抹成 0/±1，界面上就是一片 0.00%。
        int[] own = StockNet.holds(code, WIN);
        if (own != null) {
            int bi = hold;
            // 9.1.8/9.1.9：短窗（10/22/66）固定 T+1，130/250 才挑，全样本固定 T+4
            if (!srv) bi = StockNet.holdOf(WIN, own);
            return new int[]{own[bi - 1], bi, 2};
        }
        if (srv) return new int[]{srvNet, hold, 1};
        String t1 = o.optString("t1", "");
        if (t1.isEmpty()) return null;
        int bnv = o.optInt("bonus", 0);
        int[] exv = new int[]{expRaw(t1, bnv, "T+1"), expRaw(t1, bnv, "T+2"),
                expRaw(t1, bnv, "T+3"), expRaw(t1, bnv, "T+4")};
        int[] mne = MktEnv.mktNetAdj();
        int[] ap = ampPos(o.optString("code"));
        int pa = ap == null ? 0 : ap[3];
        for (int k = 0; k < 4; k++) exv[k] += adjCap(pa + (mne == null ? 0 : mne[k]));
        int[] netv = new int[4];
        for (int k = 0; k < 4; k++) netv[k] = exv[k] - COST;
        // 对称边际规则：T+1 显著(≥0.05pp)优于 T+2 则回退 T+1，否则从 T+2 起，再按 +5 延长（与 DetailActivity 同）
        int bi = netv[0] >= netv[1] + 5 ? 1 : 2;
        for (int k = bi + 1; k <= 4; k++) {
            if (netv[k - 1] >= netv[bi - 1] + 5) bi = k;
        }
        // 本机估算的四个数本来按 0.01% 算，出口统一乘 10 换成 0.001%
        return new int[]{(exv[bi - 1] - COST + driftOf(bnv, bi)) * 10, bi, 0};
    }

    static String[] netTag(JSONObject o) {
        int[] np = netPick(o);
        if (np == null) return null;
        int net = np[0], hold = np[1];
        // 8.24.6：只给数字，不拼「≈」——前缀由界面按 srv 标志决定，避免出现「净≈+0.21%」这种顺序错乱
        // 9.2.3：展示统一两位小数（Fmt 已支持任意位，按用户要求固定两位）
        String s = Num.pct(net / 1000.0);
        // 9.1.2：只剩两种来源——名单（1，不带「≈」）与本机格档+位置/市场修正（0，带「≈」）
        return new String[]{s, net >= 0 ? "1" : "0", np[2] >= 1 ? "1" : "0", "T+" + hold};
    }

    static final List<JSONObject> PKDIP = new ArrayList<JSONObject>(); // 8.4.0 超跌事件（测试中）
    static int PKPROV = 0; // 8.5.0 超跌名单口径：1=盘中预判(待收盘确认) 0=收盘定稿

    /** 热更新：解析 pick.json；格式不对返回 null，不动现有内容 */
    static String applyPick(String json) {
        JZ = json;
        String v = parsePick(json);
        if (v != null && BID == 1 && !JS.isEmpty()) parsePick(JS);   // 当前口径是严格笔 → 解析完立刻换回去
        return v;
    }

    /** 解析体：把 json 灌进 PKP / PKROW 等容器（8.11.0 起两套口径共用同一个容器） */
    static String parsePick(String json) {
        try {
            JSONObject j = new JSONObject(json);
            String v = j.optString("ver", "");
            JSONArray ta = j.optJSONArray("tactics");
            JSONArray pa = j.optJSONArray("picks");
            if (v.isEmpty() || pa == null) return null;
            List<String> tl = new ArrayList<String>();
            List<String[]> PT = new ArrayList<String[]>();
            if (ta != null) {
                for (int i = 0; i < ta.length(); i++) {
                    JSONObject o = ta.getJSONObject(i);
                    // 8.9.45：战法表加近一年口径，两年等权看不出近期衰减
                    double p1 = o.optDouble("perday_1y", Double.NaN);
                    String one = Double.isNaN(p1) ? ""
                            : " ｜ 近一年 日均" + Fmt.fmt(p1, 3) + "% 胜率" + Fmt.fmt(o.optDouble("wr_1y"), 1) + "%";
                    tl.add(o.optString("name") + " ｜ 日均" + Fmt.fmt(o.optDouble("perday"), 3) + "% ｜ 胜率"
                            + Fmt.fmt(o.optDouble("wr"), 1) + "% ｜ 赔率" + Fmt.fmt(o.optDouble("pay"), 2)
                            + " ｜ n" + o.optInt("n") + one);
                    PT.add(new String[]{o.optString("name"), Fmt.fmt(o.optDouble("perday"), 3),
                            Fmt.fmt(o.optDouble("wr"), 1), Fmt.fmt(o.optDouble("pay"), 2), "" + o.optInt("n"),
                            Double.isNaN(p1) ? "" : Fmt.fmt(p1, 3),
                            Double.isNaN(p1) ? "" : Fmt.fmt(o.optDouble("wr_1y"), 1)});
                }
            }
            List<String> rl = new ArrayList<String>();
            for (int i = 0; i < pa.length(); i++) {
                JSONObject o = pa.getJSONObject(i);
                int b = o.optInt("b"), t = o.optInt("t1");
                String cls = t == 0 ? "A" : (t == 1 ? "B" : "C");
                rl.add(o.optString("code") + " " + o.optString("name")
                        + " ｜ " + Fmt.fmt(o.optDouble("price"), 2) + " " + pctTxt(o.optDouble("ch"))
                        + " ｜ 结构" + cls + " 加分" + b + "/5"
                        + (o.has("q") ? " q" + o.optInt("q") : "")
                        + " ｜ 净期望" + pctTxt(o.optDouble("net"))
                        + (o.optInt("pos", 0) > 0 ? " ｜ 仓位" + o.optInt("pos") + "%" : "")
                        + (o.has("lcb") ? " ｜ LCB" + pctTxt(o.optDouble("lcb")) + "（参考）" : "")
                        + (o.optDouble("stop", 0) > 0 ? " ｜ 止损" + Fmt.fmt(o.optDouble("stop"), 2) : "")
                        + (o.optString("dt", "").isEmpty() ? "" : " ｜ " + o.optString("dt"))
                        + (o.optInt("ok") == 1 ? ""
                        : (o.optString("why", "").isEmpty() ? "" : ("（" + o.optString("why") + "）")))
                        + (o.has("now") ? " ｜ 现价" + Fmt.fmt(o.optDouble("now"), 2) + " " + pctTxt(o.optDouble("chg2"))
                        + (o.optInt("broken") == 1 ? " 破位" : "") : "")
                        + "\n    " + o.optString("how"));
            }
            PKVER = v;
            PKDAY = j.optString("day", "");
            PKMKT = j.optString("mktlb", "");
            PKCONC = j.optString("concl", "");
            PKST = j.optString("state", "");
            PKBANNER = j.optString("banner", "");
            PKNOTE = j.optString("note", "");
            PKONLYSIG = j.optString("only_sig", "");
            PKBUY = j.optString("buy", "");
            PKBATCH = j.optString("batch", "");
            PKTS = j.optString("ts", "");
            PKOBS = j.optInt("obs", 0);
            PKM20 = j.optDouble("m20", 0);
            PKNAS = j.optDouble("nas", 0);
            PKNCAND = j.optInt("n_cand", 0);
            PKNNAME = j.optInt("n_name", 0);
            PKACT = j.optDouble("act_on", 0.30);
            try { if (j.has("max_line")) PKMAXLINE = j.optInt("max_line", 2); } catch (Exception e) {}
            PKTAC.clear();
            PKTAC.addAll(tl);
            PKT.clear();
            PKT.addAll(PT);
            PKROW.clear();
            PKROW.addAll(rl);
            PKDIP.clear();
            PKPROV = j.optInt("prov", 0);
            JSONArray da = j.optJSONArray("dip");
            if (da != null) {
                for (int i = 0; i < da.length(); i++) {
                    JSONObject o = da.optJSONObject(i);
                    if (o != null) PKDIP.add(o);
                }
            }
            PKROW_OK.clear(); PKROW_W.clear(); PKP.clear(); PKREL.clear();
            for (int i = 0; i < pa.length(); i++) {
                JSONObject o = pa.getJSONObject(i);
                PKP.add(o);
                String line = rl.get(i);
                if (o.optInt("ok") == 1) {
                    PKROW_OK.add(line);
                } else if (o.optInt("grade", 9) == 1) {
                    // 9.10.28：相对最优单独一栏。用完整行（含净期望），不用观察区的四项简写——
                    // 它的全部意义就是「结构最好但绝对期望为负」，把净期望藏掉就自相矛盾。
                    PKREL.add("[" + o.optInt("s5tot", 0) + "分] " + line);
                } else {
                    // 7.42.0 观察行压成四项：位置 / 结构档 / 日级 t 与日均；不写净期望、不写 why 长句
                    int t2 = o.optInt("t1"), b2 = o.optInt("b");
                    String c2 = t2 == 0 ? "A" : (t2 == 1 ? "B" : "C");
                    String bf = o.optString("dts", "");
                    if (bf.isEmpty()) bf = o.optString("dt", "");
                    PKROW_W.add(o.optString("code") + " " + o.optString("name")
                            + " " + Fmt.fmt(o.optDouble("price"), 2) + " " + pctTxt(o.optDouble("ch"))
                            + " ｜ " + c2 + b2 + " ｜ " + (bf.isEmpty() ? "无日级样本" : bf) + " ？");
                }
            }
            return v;
        } catch (Throwable ignore) {
            return null;
        }
    }

    // ================= 全局切笔口径（8.11.0）=================
    // 整个 App 一次只跑一套：BID=0 用 6% 阈值 zigzag（线上出票口径，pick.json）
    //                     BID=1 用标准缠论笔（包含合并→分型→顶底交替+最小间隔 4 根，pick_strict.json）
    // 两套各自独立、不合并、不加权、不互相修正；切换后名单、中枢、买点、支撑压力全跟着变
    static int BID = 0;
    static String JZ = "", JS = "";    // 两份原始 json 缓存（哪份还没拉到就是空）

    static String biTag() { return BID == 1 ? "标准缠论笔" : "6% 阈值"; }
    static String biShort() { return BID == 1 ? "严格笔" : "6% 阈值"; }
    static String biTagOf(int d) { return d == 1 ? "标准缠论笔" : "6% 阈值"; }
    static String biTagFull() { return BID == 1 ? "标准缠论笔（严格笔）" : "6% 阈值（zigzag）"; }

    /** 8.12.0：某套口径本地那份名单有几只可做；还没拉到返回 -1（首页口径条用，只做展示） */
    static int pickCountOf(int b) {
        String s = b == 1 ? JS : JZ;
        if (s == null || s.isEmpty()) return -1;
        try {
            org.json.JSONArray a = new org.json.JSONObject(s).optJSONArray("picks");
            return a == null ? 0 : a.length();
        } catch (Throwable e) { return -1; }
    }

    /**
     * 8.12.0 口径相关文件名唯一入口：biFile("track") → track.json（6% 阈值）/ track_strict.json（严格笔）。
     * 以后新增任何按口径分家的文件，一律走这里，不要在页面里手写 "_strict"，
     * 否则哪天改后缀规则就要满地找字符串。
     */
    static String biFile(String base) { return biFileFor(BID, base); }

    /** 8.14.0：不依赖当前口径的版本——后台要一次把两套都更新，不能靠临时改 BID 去骗文件名 */
    static String biFileFor(int d, String base) { return d == 1 ? (base + "_strict.json") : (base + ".json"); }

    /** 8.34.0：个股画像文件名。同一套里带口径后缀，所以单独一张对照表，只有一处。 */
    static String profFileFor(int d) { return d == 1 ? "profiles_strict.json" : "profiles_zigzag.json"; }

    /** 8.34.0：个股画像灌入（格式不对不动现有数据）。 */
    static boolean applyProf(int d, String json) { return Prof.apply(d, json); }

    /** 8.34.0：当前口径的画像是否就位。没就位时详情页不画这张卡，也不报错。 */
    static boolean profOk() { return Prof.ok(BID); }

    static String profVer() { return Prof.ver(BID); }

    /** 8.34.2：当前口径画像池的票数（从表里读，供「该股不在池」提示用）。 */
    static int profPool() { return Prof.poolSize(BID); }

    /** 8.34.0：画像卡文案。并行展示用，不参与可做/观察判定，也不改任何净期望数字。 */
    static String profCard(String code, int bi, int netC) {
        return profCard(code, bi, netC, 0);
    }

    /** 8.46.19：按样本窗口出画像卡（0=全样本 1=近250日 2=近60日），跟随详情页切换器。 */
    static String profCard(String code, int bi, int netC, int win) {
        try {
            return Prof.card(code, bi, netC, win);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 8.46.18：画像表没载入时的一句话说明。
     *  严格笔那份自 8.46.18 起不进包（省 0.93MB），首装未联网时页面要说明白，
     *  否则用户只看到「三层画像」整块消失，会当成功能坏了。 */
    static String profMissNote(int d) {
        if (Prof.ok(d)) return "";
        return d == 1
                ? "严格笔画像未装到本机（2.9MB）：先读本机缓存，没有就联网补拉，完成后自动显示"
                : "画像表未载入（2.9MB）：先读本机缓存，没有就联网补拉，完成后自动显示";
    }

    /** 8.18.0：判定表文件名不能套 biFileFor——那会拼出 wr.json / wr_strict.json，
     *  而 6% 阈值那份在服务端叫 wr_zigzag.json。这里单独给一张对照表，只有一处。 */
    static String wrFileFor(int d) { return d == 1 ? "wr_strict.json" : "wr_zigzag.json"; }

    /** 8.18.0：容器里这份判定表是不是当前口径的。内置常量（WR_CAL 空）视为可用。 */
    static boolean wrCalOk() { return WR_CAL.isEmpty() || WR_CAL.equals(BID == 1 ? "strict" : "zigzag"); }

    /** 口径对不上时给页面的一句人话，对得上返回空串 */
    static String wrCalNote() {
        if (wrCalOk()) return "";
        String c = WR_CAL.isEmpty() ? "内置" : (WR_CAL.equals("strict") ? "标准缠论笔" : "6% 阈值");
        return "现在这张判定表是「" + c + "」那一套，本口径的表还没拉到，胜率/期望别当本口径看";
    }

    /** 8.18.0：判定表日期距今天数。版本号前 8 位是 YYYYMMDD，解析不了返回 -1 */
    static int tblAgeDays() {
        if (TBL_VER == null || TBL_VER.length() < 8) return -1;
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
            f.setLenient(false);
            java.util.Date d = f.parse(TBL_VER.substring(0, 8));
            return (int) ((System.currentTimeMillis() - d.getTime()) / 86400000L);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 表过期一句话，没过期返回空串。旧表最容易误导，宁可多一句 */
    static String tblStaleNote() {
        int a = tblAgeDays();
        if (a < 0 || a <= 2) return "";
        return "判定表是 " + a + " 天前的（" + TBL_VER.substring(0, 8) + "），今天的还没拉到，胜率可能已偏";
    }



    /** 切换口径：把对应那份缓存重新灌进 PKP；返回 false = 那份还没拉到，界面只能显示空 */
    static boolean setBi(int d) {
        BID = d;
        WrSync.useWr(d);   // 8.18.0：判定表跟着口径换，不然切过去看的还是另一套的胜率
        WrSync.useBucketMem(d);   // 8.32.1：分桶表也跟着口径换，否则严格笔页面会读到 6% 阈值那份的分桶数
        String s = (d == 1) ? JS : JZ;
        if (s.isEmpty()) return false;
        return parsePick(s) != null;
    }

    /** 只把口径标记跟本机设置对齐，不解析数据（数据随后由 applyCache 灌，避免进页面拿到别的口径的名单） */
    static void syncBi(android.content.Context c) {
        int bm = Store.prefs(c).getInt("bi_mode", 0) == 1 ? 1 : 0;
        if (bm != BID) BID = bm;
    }

    /** 本地日线切笔：跟当前口径走，统一返回 {索引, 1=顶/0=底, 价格}
     *  8.16.0：具体算法交给 BiEngine（ZzBiEngine / StBiEngine），这里只做口径选择，
     *  以后给某一套换笔算法，改它自己的引擎类即可，不会碰到另一套。 */
    /**
     * 9.10.13：给任意周期的 K 线数组生成画笔串（"idx|dir|px;…"），供分钟图叠笔。
     * 索引就是该数组的下标——KChart 用全数组长度编号，不切片，所以换周期也不会错位。
     */
    public static String bpsOfK(double[][] k) {
        try {
            if (k == null || k.length < 3 || k[0] == null) return "";
            int m = k[0].length;
            if (m < 20) return "";
            double[] h = new double[m], l = new double[m];
            for (int i = 0; i < m; i++) { h[i] = k[1][i]; l[i] = k[2][i]; }
            List<double[]> pts = biPts(h, l);
            StringBuilder b = new StringBuilder();
            for (int i = Math.max(0, pts.size() - 10); i < pts.size(); i++) {
                double[] q = pts.get(i);
                if (b.length() > 0) b.append(';');
                b.append((int) q[0]).append('|').append((int) q[1]).append('|').append(Tech.round2(q[2]));
            }
            return b.toString();
        } catch (Throwable t) { return ""; }
    }

    static List<double[]> biPts(double[] h, double[] l) {
        return BiEngine.now().pts(h, l);
    }

    /**
     * T-18：K 线接口的取数入口。命中 KCACHE 就直接返回，不重跑 calcKline。
     * 未命中才调 kline(Row)——它内部会写回 KCACHE，所以这里取的是同一份缓存，
     * 不会出现「接口一份、盯盘一份」的双口径。
     * 返回 KCACHE 的原始数组 {ts, h, l, c, am, ds, o, v}。
     */
    static Object[] klineRaw(String code) throws Exception {
        Object[] ck = KCACHE.get(code);
        if (ck != null && System.currentTimeMillis() - (Long) ck[0] < 120000) return ck;
        Row r = new Row();
        r.code = code;
        kline(r);
        return KCACHE.get(code);
    }

    /**
     * 最近中枢：最近 3 段笔的交集，再往前数延伸了几段。
     * 与 calcKline 里那段是同一套算法，抽出来给 K 线接口复用——
     * 两边各写一份迟早会在某个阈值上分叉。
     * 返回 {zg, zd, 段数, 起始笔索引, 结束笔索引}，不成立（上下文不足或交集为空）返回 null。
     */
    static double[] zsOf(List<double[]> pts) {
        if (pts == null || pts.size() < 4) return null;
        int N = pts.size();
        double[] p0 = pts.get(N - 4), p1 = pts.get(N - 3), p2 = pts.get(N - 2), p3 = pts.get(N - 1);
        double zd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
        double zg = Math.min(Math.max(p0[2], p1[2]), Math.min(Math.max(p1[2], p2[2]), Math.max(p2[2], p3[2])));
        if (zg <= zd) return null;
        int zsN = 3;
        for (int k = N - 5; k >= 0; k--) {
            double a0 = pts.get(k)[2], b0 = pts.get(k + 1)[2];
            if (Math.min(a0, b0) >= zd - 1e-9 && Math.max(a0, b0) <= zg + 1e-9) zsN++;
            else break;
        }
        return new double[]{zg, zd, zsN, (int) p0[0], (int) p3[0]};
    }

    // ================= 严格笔名单（8.10.0 起，8.11.0 并入全局口径）=================
    static String SPVER = "", SPDAY = "", SPTS = "", SPBI = "";
    static int SPNCAND = 0, SPNAME = 0;
    static final List<JSONObject> SPP = new ArrayList<JSONObject>();   // 严格笔名单原始行（对照页用）

    // ================= 8.17.0：另一套口径的名单（只读对照）=================
    // 为什么单独存：PKP 是「当前口径正在用」的容器，两套共用一个，切口径就被覆盖。
    // 想在详情页看到「另一套对这只票怎么判」，就必须有一份不随口径切换而丢失的副本。
    // ZPP = 6% 阈值那份，SPP = 严格笔那份（SPP 早就有了，这里只补 ZPP 与统一查询口）。
    static final List<JSONObject> ZPP = new ArrayList<JSONObject>();

    /** 只填对照列表，绝不碰 PKP / PKROW（那两个是当前口径的活容器） */
    static int noteSidePick(int d, String json) {
        try {
            JSONObject j = new JSONObject(json);
            JSONArray pa = j.optJSONArray("picks");
            if (pa == null) return 0;
            List<JSONObject> L = (d == 1) ? SPP : ZPP;
            List<JSONObject> tmp = new ArrayList<JSONObject>();
            for (int i = 0; i < pa.length(); i++) {
                JSONObject o = pa.optJSONObject(i);
                if (o != null) tmp.add(o);
            }
            if (tmp.isEmpty()) return 0;
            synchronized (L) { L.clear(); L.addAll(tmp); }
            return tmp.size();
        } catch (Throwable t) { return 0; }
    }

    /** 另一套对这只票的结论；未同步返回 null */
    static JSONObject otherPick(String code) {
        if (code == null || code.isEmpty()) return null;
        List<JSONObject> L = (BID == 1) ? ZPP : SPP;
        synchronized (L) {
            for (int i = 0; i < L.size(); i++) {
                JSONObject o = L.get(i);
                if (code.equals(o.optString("code", ""))) return o;
            }
        }
        return null;
    }

    /** 另一套名单是否已同步（空 = 还没拉到） */
    static boolean sideReady() {
        List<JSONObject> L = (BID == 1) ? ZPP : SPP;
        synchronized (L) { return !L.isEmpty(); }
    }

    /** 解析 pick_strict.json；格式不对返回 null。BID==1 时同时灌进主容器 PKP */
    static String applyPickStrict(String json) {
        JS = json;
        String v = null;
        try {
            JSONObject j = new JSONObject(json);
            JSONArray pa = j.optJSONArray("picks");
            if (pa == null) return null;
            SPP.clear();
            for (int i = 0; i < pa.length(); i++) {
                JSONObject o = pa.optJSONObject(i);
                if (o != null) SPP.add(o);
            }
            SPVER = j.optString("ver", "");
            SPDAY = j.optString("day", "");
            SPTS = j.optString("ts", "");
            SPBI = j.optString("bi", "");
            SPNCAND = j.optInt("n_cand", 0);
            SPNAME = j.optInt("n_name", 0);
            v = SPVER.isEmpty() ? "strict" : SPVER;
        } catch (Throwable ignore) {
            return null;
        }
        if (BID == 1) {
            String pv = parsePick(json);
            if (pv != null) v = pv;
        }
        return v;
    }

    /** 两套名单重合的代码集合（只做计数展示，不做任何合并判断） */
    static List<String> biOverlap() {
        List<String> r = new ArrayList<String>();
        for (int i = 0; i < SPP.size(); i++) {
            String c = SPP.get(i).optString("code", "");
            if (c.isEmpty()) continue;
            if (pickOf(c) != null) r.add(c);
        }
        return r;
    }

    static String pctTxt(double v) {
        return Num.pct(v);
    }

    /** 战法弹窗整段文本：每行都由 pick.json 的字段拼出，不用通用话术 */
    /** 战法名瘦身：只留「加分档 + 持有期」，市场档与次日低开条件全局只用说一次 */
    static String tacShort(String name) {
        String bonus = "", hold = "";
        String[] ps = name.split("[|｜]");
        for (int i = 0; i < ps.length; i++) {
            String q = ps[i].trim();
            if (q.startsWith("加分")) bonus = q;
            else if (q.startsWith("持T")) hold = q;
        }
        if (bonus.isEmpty() && hold.isEmpty()) return name;
        return (bonus + " " + hold).trim();
    }

    /** 结论行（主视图顶部，单独放大加粗）：今天到底做不做 */
    /** 今天 yyyyMMdd（本地时区），用来判断这份名单是不是今天的 */
    static String todayYmd() {
        return new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
    }

    /** 今天是不是周末——休市最常见的情形；法定节假日离线判断不了，按工作日处理 */
    static boolean todayWeekend() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int d = c.get(java.util.Calendar.DAY_OF_WEEK);
        return d == java.util.Calendar.SATURDAY || d == java.util.Calendar.SUNDAY;
    }

    /** 名单日期的人话写法：11-27；今天非交易日则标出「上一交易日」 */
    static String pickDateWord() {
        String dd = PKDAY;
        if (dd == null || dd.length() != 8) return "未同步";
        String s = dd.substring(4, 6) + "-" + dd.substring(6, 8);
        if (!PKDAY.equals(todayYmd())) s += todayWeekend() ? " 上一交易日" : " 未更新";
        return s;
    }

    static String pickHead() {
        if (PKROW.isEmpty()) return "战法表未同步";
        StringBuilder b = new StringBuilder();
        if (!PKBATCH.isEmpty()) b.append(PKBATCH).append(" 档 · ");
        b.append(PKDAY.isEmpty() ? "未同步" : PKDAY).append(" · ")
                .append(PKBUY.isEmpty() ? "未标注" : ("close".equals(PKBUY) ? "收盘买" : "开盘买"))
                .append(" · ").append(mktWord()).append("（").append(PKST.isEmpty() ? PKMKT : PKST).append("）")
                .append("（沪深300 20日 ").append(pctTxt(PKM20)).append("）");
        boolean stale = !PKDAY.isEmpty() && !PKDAY.equals(todayYmd());
        b.append("\n");
        // 9.10.28：三段式。原口径只有「可做 / 空仓」两态，相对最优会被当成空仓，
        // 而它其实是「今天结构最好的几只、只是绝对期望为负」，两者信息量完全不同。
        // 11.8.14：闸门在拦人时，这句「可做 N 只」跟上面「只观察不下手」直接顶牛。
        // 名单并不清空（8.44.0 起就不清空），所以保留数量，但把「可做」限定成结构口径
        boolean gate = regimeWeak();
        if (!PKROW_OK.isEmpty()) {
            b.append(gate ? "结构过线 " : "可做 ").append(PKROW_OK.size()).append(" 只");
            if (gate) b.append("（闸门拦截中，仅结构达标，非买入信号）");
        } else {
            b.append("今日无可做");
        }
        if (!PKREL.isEmpty()) {
            b.append(" · 相对最优 ").append(PKREL.size()).append(" 只（结构达标，绝对期望为负）");
        }
        if (PKROW_OK.isEmpty() && PKREL.isEmpty()) b.append(" · 今天空仓，没有一只过线");
        if (Math.abs(PKNAS) > 1e-9) b.append(" · 隔夜纳指 ").append(pctTxt(PKNAS));
        // 数据行（8.2.0）：这份名单是哪天的、名称补全没有 —— 防止「跑两次不一样」的猜疑
        String dd = PKDAY;
        if (dd.length() == 8) dd = dd.substring(4, 6) + "-" + dd.substring(6, 8);
        b.append("\n");
        if (stale) b.append(todayWeekend() ? "今天休市，按上一交易日读" : "这份还没更新，先按它读").append(" ｜ ");
        b.append("数据 ").append(dd.isEmpty() ? "未同步" : dd).append(" 收盘");
        if (PKNCAND > 0) b.append(" ｜ 候选 ").append(PKNCAND).append(" 只");
        if (PKNNAME > 0 && PKNCAND > 0) b.append(" ｜ 名称 ").append(PKNNAME).append("/").append(PKNCAND);

        return b.toString();
    }

    /** 主视图：一屏讲完「今天做什么」，统计依据放到 pickDetail */
    /**
     * 名单正文（v7.53.2）：一只票三行——谁/什么价 · 能不能做 · 买卖点。
     * 不再把结构、加分、净期望、样本笔数、条件全塞进一句话里。
     */
    static String pickBrief() {
        if (PKROW.isEmpty()) return "还没拉到战法表。\n\n在「设置」里填面板地址，同目录放 pick.json；"
                + "每天 11:40 自动出表。";
        StringBuilder b = new StringBuilder();
        int n = 0;
        if (PKROW_OK.isEmpty()) {
            if (PKREL.isEmpty()) {
                b.append("今日空仓 —— 没有一只过打分线，这是结论不是漏跑。\n");
                if (!PKCONC.isEmpty()) b.append(PKCONC).append("\n");
            } else {
                // 9.10.28：相对最优不是空仓，不能用空仓文案盖过去。
                // 顺带去掉原来那段「差多少到 +0.30% 可做线」——act_on 已不参与判定，
                // 且 net 是百分数、line 是基点，两者相减本来就差 100 倍，是错的。
                b.append("今日无可做；相对最优 ").append(PKREL.size())
                        .append(" 只，结构达标但绝对期望为负，只代表当日最好。\n");
            }
        }
        // 8.9.19：名单层面的风险敞口——5 只都是高弹性票，等于把同一个波动押 5 次
        if (!PKROW_OK.isEmpty()) {
            List<String> cds = new ArrayList<String>();
            for (int i = 0; i < PKP.size(); i++) {
                JSONObject o = PKP.get(i);
                if (o.optInt("ok") == 1 && o.optInt("far") != 1) cds.add(o.optString("code"));
            }
            String pb = poolBetaTxt(cds);
            if (pb.length() > 0) b.append(pb).append("\n\n");
        }
        for (int i = 0; i < PKP.size(); i++) {
            JSONObject o = PKP.get(i);
            if (o.optInt("ok") != 1 || o.optInt("far") == 1) continue;
            n++;
            if (n > 1) b.append("\n");
            b.append(n).append("  ").append(o.optString("name")).append("  ").append(o.optString("code"))
                    .append("   ").append(Fmt.fmt(o.optDouble("price"), 2)).append("  ")
                    .append(pctTxt(o.optDouble("ch"))).append("\n");
            String bn = o.optString("bname", "");
            b.append("可做 ｜ ");
            if (!bn.isEmpty() && !"未分类".equals(bn)) b.append(bn).append(" ｜ ");
            b.append("结构").append(clsOf(o.optInt("t1"))).append(" ｜ 5项过").append(o.optInt("b"))
                    .append(" ｜ 预期每笔").append(pctTxt(o.optDouble("net"))).append("\n");
            // 8.2.1：来源单独一行，避免括号被拆到下一行（窄屏一行放不下）
            b.append("　＝ ").append(netSrc(o)).append("\n");
            b.append(pickPlan(o));
            b.append("\n").append(pickVerdict(o));
        }
        if (!PKT.isEmpty()) {
            b.append(n > 0 ? "\n\n" : "\n");
            b.append("今日战法 ").append(PKT.size()).append(" 条（按日均净溢价）");
            int top = Math.min(PKT.size(), 3);
            for (int i = 0; i < top; i++) {
                String[] r = PKT.get(i);
                b.append("\n· ").append(tacShort(r[0]))
                        .append("  日均+").append(r[1]).append("% 胜率").append(r[2]).append("%");
                if (r.length > 6 && !r[6].isEmpty()) {
                    b.append("（近一年 ").append(pctTxt(Double.parseDouble(r[6]))).append("%）");
                }
            }
            if (PKT.size() > top) b.append("\n  其余 ").append(PKT.size() - top).append(" 条更弱");
        }
        // 9.10.28：相对最优单列，不混进观察区——否则它会变成「观察」的同义词，标签就废了
        if (!PKREL.isEmpty()) {
            b.append("\n\n相对最优 ").append(PKREL.size()).append(" 只（结构达标、期望为负，只代表当日最好）");
            int rm = Math.min(PKREL.size(), 5);
            for (int i = 0; i < rm; i++) {
                String[] ln = PKREL.get(i).split("\n");
                b.append("\n· ").append(ln[0]);
            }
            if (PKREL.size() > rm) b.append("\n  其余 ").append(PKREL.size() - rm).append(" 只见主页");
        }
        int nwAll = PKROW_W.size();
        dipBlock(b);
        int nw = 0;
        for (int i = 0; i < PKP.size(); i++) {
            JSONObject o = PKP.get(i);
            if (o.optInt("ok") == 1 && o.optInt("far") != 1) continue;
            if (o.optInt("grade", 9) == 1) continue;   // 9.10.28：相对最优已在上面单列
            nw++;
            if (nw > 8) break;
            if (nw == 1) b.append("\n\n只观察 ").append(nwAll).append(" 只（战法全市场口径，给位置不下手）");
            b.append("\n").append(nw).append("  ").append(o.optString("name")).append("  ")
                    .append(o.optString("code")).append("  ").append(Fmt.fmt(o.optDouble("price"), 2))
                    .append("  ").append(pctTxt(o.optDouble("ch"))).append("\n   只观察");
            String why = o.optString("why", "");
            if (!why.isEmpty()) b.append(" · ").append(why);
        }
        b.append("\n\n不构成投资建议；短线风险大，不指导实盘买卖。");
        return b.toString();
    }

    /**
     * 8.5.0 第三块：明日开盘（超跌事件）。
     * 独立于「可做」——可做是今天尾盘买，这块是明早开盘买，买点不同，不能混一张清单。
     * prov=1 盘中预判只做提示、不给买点；prov=0 收盘定稿才给买点。
     */
    static void dipBlock(StringBuilder b) {
        if (PKDIP.isEmpty()) {
            if (PKPROV == 1) {
                b.append("\n\n明日开盘（超跌事件）：盘中预判暂无票");
            }
            return;
        }
        b.append("\n\n明日开盘（超跌事件）").append(PKDIP.size()).append(" 只 · ")
         .append(PKPROV == 1 ? "盘中预判，待收盘确认" : "收盘定稿");
        if (PKPROV == 1) {
            b.append("\n　现在只是预判：下午可能拉回、也可能封死跌停。15:05 重跑定稿后再决定明早买哪只，先别下单。");
        } else {
            b.append("\n　买点：明早开盘照价 · 卖点：T+2 收盘，最晚 T+3 · 单只不超过 5% 仓位");
        }
        for (int i = 0; i < PKDIP.size(); i++) {
            JSONObject o = PKDIP.get(i);
            b.append("\n").append(i + 1).append("  ").append(o.optString("name"))
             .append("  ").append(o.optString("code"))
             .append("  ").append(Fmt.fmt(o.optDouble("price"), 2))
             .append("  ").append(pctTxt(o.optDouble("ch"))).append("\n")
             .append("   跌").append(pctTxt(Math.abs(o.optDouble("ch"))))
             .append(" ｜ 5日").append(pctTxt(o.optDouble("m5")))
             .append(" ｜ 前日").append(pctTxt(o.optDouble("pch")))
             .append(" ｜ 成交").append(Fmt.fmt(o.optDouble("amt"), 1)).append("亿")
             .append("\n   ").append(PKPROV == 1 ? "预判中，等收盘定稿" : "明早开盘买 · T+2 收盘卖");
        }
    }

    /**
     * 判决行（8.0.1）：说人话的四段——大盘怎么样 / 今天几只 / 量能 / 守哪条线。
     * 只用 pick.json 里已有字段，不引入新数据、不做新判断。
     */
    static String pickVerdict(JSONObject o) {
        StringBuilder s = new StringBuilder();
        s.append(o.optDouble("vr", 1.0) >= 1.0 ? "放量" : "缩量");
        double p = o.optDouble("price", 0), zg = o.optDouble("zg", 0), zd = o.optDouble("zd", 0);
        double st = o.optDouble("stop", 0);
        if (zg > 0 && p >= zg) s.append(" ｜ 已站上 ").append(Fmt.fmt(zg, 2));
        else if (zd > 0 && p > zd) s.append(" ｜ 在参考位 ").append(Fmt.fmt(zd, 2)).append(" 上方");
        else if (zd > 0) s.append(" ｜ 已跌破参考位 ").append(Fmt.fmt(zd, 2));
        if (st > 0) s.append("（止损 ").append(Fmt.fmt(st, 2)).append("）");
        String ev = evTags(o);
        if (!ev.isEmpty()) s.append(" ｜ 事件 ").append(ev);
        return s.toString();
    }

    /** 第三行（8.0.2）：接货区 · 卖出阶梯 · 作废线。卖价 = 买价 ×(1+该档同格平均净收益) */
    /** 个股事件标签（8.0.4）：硬事件已挡在可做之外，这里只列软事件类别，最多 2 个 */
    static String evTags(JSONObject o) {
        try {
            if (o.optInt("evchk", 0) != 1) return "";
            JSONObject e = o.optJSONObject("ev");
            if (e == null) return "";
            JSONArray a = e.optJSONArray("s");
            if (a == null || a.length() == 0) return "";
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<String>();
            for (int i = 0; i < a.length() && set.size() < 2; i++) {
                String t = a.optString(i, "");
                if (!t.isEmpty()) set.add(t);
            }
            StringBuilder b = new StringBuilder();
            for (String k : set) {
                if (b.length() > 0) b.append("/");
                b.append(k);
            }
            return b.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    static String pickPlan(JSONObject o) {
        double p = o.optDouble("price", 0), zd = o.optDouble("zd", 0), stop = o.optDouble("stop", 0);
        double lo = p * 0.995;
        if (zd > 0 && lo < zd) lo = zd;
        StringBuilder s = new StringBuilder();
        boolean closeBuy = PKBUY.isEmpty() || "close".equals(PKBUY);
        if (closeBuy) {
            // 8.2.0：买价区间=尾盘最后几分钟的波动范围，不是「等跌下来」的埋伏价；实测放宽买带只会接到更差的票
            s.append("买\u00A0").append(Fmt.fmt(lo, 2)).append("–").append(Fmt.fmt(p, 2)).append("（尾盘照价）");
        } else {
            s.append("买\u00A0次日开盘≤").append(Fmt.fmt(p, 2)).append("（高开1%就放弃）");
        }
        if (stop > 0) s.append(" ｜ 收盘破\u00A0").append(Fmt.fmt(stop, 2)).append("\u00A0就走");
        // 8.2.0：买点与卖出阶梯分两行——中文可在任意字符断行，挤一行会把「第4天」拆开
        s.append("\n").append(pickSell(o, p));
        return s.toString();
    }

    /** 卖出阶梯（8.2.0）：首选档排最前，其余按天数升序；「第N天」代替 T+N，弱档说明白 */
    static String pickSell(JSONObject o, double price) {
        JSONObject lad = o.optJSONObject("lad");
        int firstK = o.optInt("hold", 2);
        if (lad == null || lad.length() == 0) return "卖 第" + firstK + "天";
        boolean firstOk = lad.optJSONObject(String.valueOf(firstK)) != null;
        StringBuilder s = new StringBuilder();
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 1; k <= 4; k++) {
                JSONObject h = lad.optJSONObject(String.valueOf(k));
                if (h == null) continue;
                boolean isFirst = firstOk && k == firstK;
                if ((pass == 0) != isFirst) continue;
                if (s.length() > 0) s.append(" ｜ ");
                s.append("第").append(k).append("天\u00A0").append(Fmt.fmt(h.optDouble("tgt", price), 2));
                if (isFirst) s.append("（首选）");
                else if (h.optInt("weak", 0) == 1) s.append("（弱）");
                if (k == 4) s.append("\u00A0必清");
            }
        }
        return "卖 " + s;
    }

    /** T+1 弱档实数（8.0.5）：不藏，也不推荐；来自 pick.json 的 lad.1 */
    static String weakTxt() {
        for (int i = 0; i < PKP.size(); i++) {
            JSONObject o = PKP.get(i);
            if (o.optInt("ok") != 1 || o.optInt("far") == 1) continue;
            JSONObject lad = o.optJSONObject("lad");
            if (lad == null) continue;
            JSONObject h = lad.optJSONObject("1");
            if (h == null) continue;
            return "第1天 " + Fmt.fmt(h.optDouble("tgt", 0), 2) + "（弱）笔均 " + pctTxt(h.optDouble("avg", 0))
                    + "、日均 " + pctTxt(h.optDouble("perday", 0))
                    + "、胜率 " + String.format(java.util.Locale.US, "%.1f%%", h.optDouble("wr", 0))
                    + "（样本 " + h.optInt("n", 0) + " 笔）——不过质量门，所以不列首选；"
                    + "想第 1 天落袋就按这个价走，别当主卖点。";
        }
        return "本格无 T+1 样本，不编卖价。";
    }

    /** 今日可做票的行业线分布（8.0.3 起同线最多 max_line 只） */
    static String pickLines() {
        java.util.LinkedHashMap<String, Integer> cnt = new java.util.LinkedHashMap<String, Integer>();
        int n = 0;
        for (int i = 0; i < PKP.size(); i++) {
            JSONObject o = PKP.get(i);
            if (o.optInt("ok") != 1 || o.optInt("far") == 1) continue;
            n++;
            String bn = o.optString("bname", "");
            if (bn.isEmpty()) bn = "未分类";
            Integer c0 = cnt.get(bn);
            cnt.put(bn, c0 == null ? 1 : (c0 + 1));
        }
        if (n == 0) return "今天空仓";
        StringBuilder s = new StringBuilder();
        for (String k : cnt.keySet()) {
            if (s.length() > 0) s.append(" · ");
            s.append(k).append(" ").append(cnt.get(k));
        }
        s.append("（共 ").append(n).append(" 只，同线最多 ").append(PKMAXLINE).append(" 只）");
        return s.toString();
    }

    /** 期望来源：`同格历史+0.30% ＋低位+0.20%`，短到不折行、又能看出加在哪 */
    static String netSrc(JSONObject o) {
        double avg = o.optDouble("tac_avg", Double.NaN), adj = o.optDouble("adj", 0);
        if (Double.isNaN(avg)) return "同格历史";
        StringBuilder s = new StringBuilder("同格历史\u00A0");
        s.append(pctTxt(avg));
        if (Math.abs(adj) < 0.005) return s.toString();
        int flag = o.optInt("flag", 0);
        String tag = flag == 1 ? "追高" : (flag == -1 ? "低位" : "位置");
        if (adj > 0) s.append("\u00A0＋").append(tag).append(pctTxt(adj));
        else s.append("\u00A0−").append(tag).append(pctTxt(Math.abs(adj)).replace("+", ""));
        return s.toString();
    }

    /** 市场档白话：跌/涨/其余 */
    static String mktWord() {
        String band = PKST.isEmpty() ? PKMKT : PKST;
        if (band.indexOf("跌") >= 0) return "大盘在跌";
        if (band.indexOf("涨") >= 0) return "大盘在涨";
        return "大盘横着走";
    }

    static String clsOf(int t1) {
        return t1 == 0 ? "A" : (t1 == 1 ? "B" : "C");
    }

    /** 统计依据（二级页）：口径、今日结论、全表过门、观察全量、复核话术 */
    static String pickDetail() {
        if (PKROW.isEmpty()) return "还没拉到战法表。\n\n怎么用：电脑面板起 wr.json 服务后，"
                + "在「设置」里填地址；同一目录放 pick.json，每天 11:40 由定时任务生成。";
        StringBuilder b = new StringBuilder();
        b.append("表版本 ").append(PKVER).append(" ｜ 名单日 ").append(PKDAY)
                .append(" ｜ 买入口径 ").append(PKBUY.isEmpty() ? "未标注"
                        : ("close".equals(PKBUY) ? "收盘买（尾盘照价）" : "开盘买（次日开盘）"))
                .append("\n（7.48.0 起排序主键、近一年窗口、市场档表都已切「当日收盘买」；"
                        + "只有『错过尾盘次日开盘追』那组对照数还是开盘口径，页面会单独标出来）")
                .append("\n市场状态 ").append(mktWord()).append("（").append(PKST.isEmpty() ? PKMKT : PKST).append("）")
                .append("（沪深300 20日 ").append(pctTxt(PKM20))
                .append("，隔夜纳指 ").append(pctTxt(PKNAS)).append("）");
        if (!PKBANNER.isEmpty()) b.append("\n").append(PKBANNER);
        if (!PKNOTE.isEmpty()) b.append("\n").append(PKNOTE);
        b.append("\n\n【怎么读名单】")
                .append("\n· 买点：买价区间＝当日尾盘最后几分钟的波动范围（现价−0.5% 到现价），到点照价买，不追高")
                .append("\n· 卖点：第k天 ＝ 现价×(1+该格该档历史平均)；首选档排最前，第4天「必清」；"
                        + "第1天标「弱」——该格第1天日均只有第2天的 2/3、一半年份不赚钱，只作参考")
                .append("\n· 破位：收盘跌破「破」价，次日开盘全清；盘中插针不动")
                .append("\n· 预期：同格历史 ＋ 位置修正（追高 −0.30%、低位 +0.20%），过门槛才算可做")
                .append("\n· 外围/事件：外围只接隔夜纳指；个股公告只接「硬事件」黑名单"
                        + "（减持/解禁/预亏/问询/停牌/退市风险，近 10 日），软事件只做标签、不打分")
                .append("\n\n【为什么买价和收盘价差不多】")
                .append("\n实测 2,534,164 笔（2021-01~2026-11，有次日K线的全部入场点，已扣 0.15% 成本）：")
                .append("\n· 挂现价：92.2% 能接到；挂低 0.5%：79.5%；挂低 1%：63.4%；挂低 2%：只剩 37.8%")
                .append("\n· 挂低不代表更赚：挂低 0.5% 的 T+2 是 +0.04%，挂低 2% 变 −0.04%——"
                        + "区间越宽，接到的越是当天跌坏的票")
                .append("\n· 加分 3 的票：当日尾盘照价买 T+2 +0.33%；改成次日开盘买只剩 +0.05%")
                .append("\n所以买价只能贴着收盘价：这套优势只存在于尾盘那一刻，错过就空仓，"
                        + "别在次日追，也别把区间放宽去「等便宜」")
                .append("\n· 同一个加分档换市况可能反向：加分4 在平市第2天 +0.30%，在涨市第2天 −1.41%，"
                        + "所以名单只在「当前市况」这一格里成立，市况一变必须重算")
                .append("\n\n【这页的字怎么读】")
                .append("\n· 结构A/B/C：这票在缠论中枢的位置分类，决定它归哪一格")
                .append("\n· 5项过N：量能/资金/结构/涨跌位置/事件 五项里过了几项，越高排越前")
                .append("\n· 同格历史：同结构档＋同加分档这一格，历史上每笔平均收益（笔数见统计页）")
                .append("\n· 低位修正 +0.20%：当前在低位，历史上低位入场更好，固定加分")
                .append("\n· 追高扣分 −0.30%：当前已冲高，历史上追高更差，固定扣分")
                .append("\n· 门槛：预期每笔 ≥ 门槛值才算可做，不够的进观察区")
                .append("\n· 弱（第1天）：历史笔均 +0.10%、胜率 43%，只作参考，不当主卖点")
                .append("\n· 必清：第 4 天必须走，不留第 5 天")
                .append("\n· 收盘破 x.xx 就走：收盘价跌破就走，盘中砸一下拉回不算；判决行的「参考位」只是位置标记，止损以这个价为准")
                .append("\n\n【今日分布】").append(pickLines())
                .append("\n\n【T+1 实数】").append(weakTxt())
                .append("\n\n【结论】").append(PKCONC);
        if (!PKTAC.isEmpty()) {
            b.append("\n\n【今日战法】按日均净溢价排");
            for (int i = 0; i < PKTAC.size(); i++) b.append("\n").append(i + 1).append(". ").append(PKTAC.get(i));
        }
        b.append("\n\n").append(TableTop.txt());
        if (!PKROW_OK.isEmpty()) {
            b.append("\n\n【今日可执行 ").append(PKROW_OK.size()).append(" 只】打分达标且收缩后期望为正，条件不满足就放弃");
            for (int i = 0; i < PKROW_OK.size(); i++) b.append("\n").append(i + 1).append(". ").append(PKROW_OK.get(i));
        }
        if (!PKREL.isEmpty()) {
            b.append("\n\n【相对最优 ").append(PKREL.size()).append(" 只】五项打分达标，但收缩后净期望为负——"
                    + "只代表当日结构最好，不代表能赚；要下手请自己另有依据");
            for (int i = 0; i < PKREL.size(); i++) b.append("\n").append(i + 1).append(". ").append(PKREL.get(i));
        }
        if (PKROW_OK.isEmpty() && PKREL.isEmpty()) {
            b.append("\n\n【今日空仓】没有一只过打分线。空仓是结论，不是漏跑；"
                    + "下面观察区只给位置与日级 t，不下手。"
                    + "状态一变（四态任一格门槛转正）会自动恢复出票，不用手动开闸；"
                    + "每天 11:40 出表、15:05 复算，隔几天再看也行。");
        }
        if (!PKROW_W.isEmpty()) {
            b.append("\n\n【观察 ").append(PKROW_W.size()).append(" 只】分数或结构未达可做线，只列位置与 t 值；"
                    + "标「？」为不确定，不给买卖指令；单只原因见该票详情");
            int wmax = Math.min(PKROW_W.size(), 12);
            for (int i = 0; i < wmax; i++) b.append("\n").append(i + 1).append(". ").append(PKROW_W.get(i));
            if (PKROW_W.size() > wmax) b.append("\n…另有 ").append(PKROW_W.size() - wmax).append(" 只，见详情页");
        }
        if (!PKONLYSIG.isEmpty()) b.append("\n").append(PKONLYSIG);
        b.append("\n\n【口径】候选净期望原为笔级统计（同一天多票当独立样本，显著性偏高）。"
                + "按日聚合成等权组合后复核：尾盘买入口径下各格日级 t 值普遍 <2，不显著；"
                + "唯一显著的是首板封死族（t 6~12），但收盘封板买不到。请按小仓验证对待，不按名单满仓。");
        b.append("\n全部为历史样本统计，不构成投资建议；短线风险大，不指导实盘买卖。");
        return b.toString();
    }

}
