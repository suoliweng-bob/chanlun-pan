package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 2026-12-15：强势观察榜（产线 tools/strong_scan.py 生成，assets/pullback.json / shouyin.json）。
 *
 * 第三套独立口径，与现有稳健名单物理隔离，只做形态观察，不进首选、不出买卖点、不承诺收益。
 * 两个榜：
 *   · pullback 回踩承接：昨涨停今未封板，1 板温和承接 / 高标断板回踩；
 *   · shouyin 首阴回调：连板≥2 后今日首根大跌 ≤-4%。
 *
 * 历史 edge 依据 strong_backtest.py 对 2021–2026 事件样本的实测；追涨停口径历史为负，未纳入。
 * 表走固定地址指针下发，本机缓存优先、包内兜底；缺表就空态，不补 0、不编造。
 */
public final class Strong {

    public static final class Row {
        public String code = "", name = "", bname = "", pool = "";
        public double price, ch, vr, amt, f5, ma5d, dd;
        public int prevLu;
        public boolean lu;
        public int tier = 4;          // 1 高标龙头(≥4板) / 2 高标回踩(3板) / 3 中等(2板) / 4 观察(1板)
        public boolean hotFund;       // 池内 5 日净额前 25%，资金确认
        public final List<String> tags = new ArrayList<String>();
        // 创业板次日观察：四类资金角色（席位/资金流事实标注，非硬门槛）；缺档留 false，不显。
        public boolean youzi, main, org, north;
        public final List<String> soft = new ArrayList<String>();
        public final List<String> hard = new ArrayList<String>();  // 公告硬事件类别（风险区）
        public boolean risk = false;
        public String theme = "", themeName = "";
        public Double hotScore;
        public Integer hotRank;
        public Integer zt;
        // T+1 三档对照（strong_overlay.json）：缺档/缺票 set=false，不补 0。
        public final OV morning = new OV(), noon = new OV(), close = new OV();
    }

    /** 单档对照快照；p 时点价，chgp 相对昨收毛涨跌，vr/turn 量比/换手，o/h/lo 开盘/最高/最低，brkMa5/lowClose 仅收盘档有意义。 */
    public static final class OV {
        public boolean set = false;
        public double chgp = 0, vr = 0, turn = 0;
        public double p = 0, o = 0, h = 0, lo = 0;
        public boolean brkMa5 = false, lowClose = false;
        public String ovTier = "";   // 收盘档承接分层：strong/hold/flat/down/weak/broken；盘中档为空
    }

    /**
     * P2 盘中异动事件（intraday.json 的 events[]）：触板 limit / 放量 volume / 破位 break。
     * 与 PC 端 /api/strong.events 同一口径；只读浏览，不回改台账 tier/stage/分层结论。
     * 字段：ts 毫秒时点、qt 行情时间串、c 代码、nm 名称、pool 来源池（pullback/shouyin/demon）、
     * type 事件类型、p 时点价、chgp 毛涨跌、vr 量比。缺数留空，不补 0、不造行情。
     */
    public static final class Evt {
        public String c = "", nm = "", pool = "", type = "", qt = "";
        public double p = 0, chgp = 0, vr = 0;
        public long ts = 0;
    }

    /** #652 同票多事件分组：主信息取最新一条，types 并列；对齐 PC renderEventsInto，仅陈列不改口径。 */
    public static final class EvtGroup {
        public Evt rep;
        public final List<String> types = new ArrayList<String>();
    }

    // #652 盘中最新快照 last（watch[c].last）：事件后演变差/守住失守引用；缺快照留空，不补 0、不造行情。
    static final Map<String, JSONObject> LAST = new HashMap<String, JSONObject>();

    static String date = "", src = "", ovDate = "";
    static boolean ok = false;
    // P2 盘中派生段（intraday.json）：events 当日累积事件流；intrN=在册轨迹只数，intrLive=是否交易时段。
    static final List<Evt> EVENTS = new ArrayList<Evt>();
    static String intrDate = "";
    static boolean intrLive = false;
    static int intrN = 0;
    static final List<Row> PB = new ArrayList<Row>();
    static final List<Row> SY = new ArrayList<Row>();
    // 创业板次日观察（cyb_next.json）：低位未连板 + 资金/公告/题材事实标注，独立于强榜两池与妖股池。
    static final List<Row> CYB = new ArrayList<Row>();
    static final List<Row> CYB_RISK = new ArrayList<Row>();
    static String cybAsof = "";
    static boolean cybOk = false;
    // 2~4 元低价专项观察（low_next.json）：价格区间圈定 + 严格风险剔除，独立观察池。
    static final List<Row> LOW = new ArrayList<Row>();
    static String lowAsof = "";
    static boolean lowOk = false;

    // ---- 逐日走妖观察对比（strong_daily.json，台账派生，只读陈列）----
    public static final class DRow {
        public String c = "", nm = "", pool = "", board = "", ovt = "", demon = "";
        public int lu, streak, tier;
        public double ch, f5;
        public Double nx1, nx4;
        public boolean hf;
        public final List<String> role = new ArrayList<String>();
        public String tierRole = "";                 // 梯队背景档（高标回踩/中等承接/温和观察）
        public final List<String> actRole = new ArrayList<String>(); // 五角色：龙头/补涨/反包/新面孔/掉队
        public boolean hasVol = false;   // 仅最新批回填量能/偏离，旧批留空不显
        public double vr, ma5d, dd;
    }

    public static final class DDay {
        public String d = "";
        public int n, pb, sy;
        public final List<DRow> rows = new ArrayList<DRow>();
    }

    public static final class Relay {
        public String board = "";
        public final List<String> prev = new ArrayList<String>();
        public final List<String> cur = new ArrayList<String>();
    }

    public static final class OvStat {
        public int n;
        public boolean small;
        public double avg1, win;
    }

    public static final class DLink {
        public String dp = "", dc = "";
        public int nPrev, nCur;
        public final List<String> repeat = new ArrayList<String>();
        public final List<Relay> relay = new ArrayList<Relay>();
        public double repeatRate, relayRate;
        public final Map<String, OvStat> ovtStat = new HashMap<String, OvStat>();
    }

    /** 题材链节点（与批次行同源）；prevNode 指向昨批同链节点，edge 标 L1 同票 / L2 同板接力。 */
    public static final class DNode {
        public String d = "", c = "", nm = "", board = "";
        public String tierRole = "", ovt = "", demon = "", prevNode = "", edge = "", stage = "";
        public int lu, streak, tier;
        public double ch, f5, vr, ma5d, dd;
        public Double nx1, nx4;
        public boolean alive;
        public final List<String> actRole = new ArrayList<String>();
    }

    public static final class DEdge {
        public String type = "", from = "", to = "", board = "";
    }

    /** 按板块归并的题材链；state: continue/diverge/reversal/relay/ebb，空串＝缺档留空。
     *  stage 复用妖股四态 active/strong/warn/archived；grade 复用台账三档 ST_STRONG/ST_BAD/ST_IDLE。 */
    public static final class DChain {
        public String chainId = "", board = "", state = "";
        public String stage = "", grade = "";
        public int nAlive;
        public boolean single;
        public final List<DNode> nodes = new ArrayList<DNode>();
        public final List<DEdge> edges = new ArrayList<DEdge>();
    }

    // ---- 台账跟踪（strong_track.json：在榜 + 已了结样本事后回溯，非成妖概率）----
    /** 已了结样本：c0 入选日收盘，d1 次日日期，nx1 次日表现，hi4/dd4 四日高低，ok4 是否走妖。 */
    public static final class TSettled {
        public String d = "", d1 = "", c = "", nm = "", pool = "", board = "", ovt = "", demon = "";
        public int tier, prevLu, streak;
        public double ch, f5, c0, nx1;
        public Double nx4, hi4, dd4;   // T+4 净幅度区间上/下沿，缺档 null 不补 0
        public Double o1, c1, l1, h1;   // T+1 开 / 收 / 最低 / 最高（%），缺档 null 不补 0
        public boolean ok4;
    }

    /** 台账总体统计（stat.overall）；small=true 时样本不足，只陈列不下结论。 */
    public static final class TStat {
        public int n1, n4;
        public boolean small;
        public double avgNx1, upRate1;
    }

    /** 逐日轨迹点（watch.items[].traj[]）；缺档留空，不补 0、不显 null。 */
    public static final class TTraj {
        public String d = "", band = "", status = "";
        public Double ch, close, vsMa5, vsHigh, volR;
    }

    /** 跟踪清单条目：stage=active/warn/archived，curStatus 最新一日状态。 */
    public static final class TWatch {
        public String c = "", nm = "", pool = "", board = "", d0 = "", stage = "", curStatus = "";
        public int dayNo;
        public Double nx1;
        public final List<TTraj> traj = new ArrayList<TTraj>();
    }

    /** 妖股池独立台账条目（demon_pool.json）：tier=core 重点跟踪 / watch 观察苗子；四态 stage=active/strong/warn/archived。
     *  与强榜三池物理隔离，只做形态观察；分层/成妖为 T+4 事后回溯，非成妖概率。 */
    public static final class DmItem {
        public String c = "", nm = "", pool = "", d0 = "", tier = "", stage = "", curStatus = "";
        public int height, dayNo;
        public String netQ = "";
        public Double nx1;
        public double price, chgp;            // P1 盘中快照（腾讯报价），缺数留 0 不显示
        public final List<TTraj> traj = new ArrayList<TTraj>();
    }

    /** 不入池留档：高标/净额组合未达观察门槛，仅留档不进跟踪。 */
    public static final class DmAvoid {
        public String c = "", nm = "", netQ = "", pool = "";
        public int height;
    }

    /** 状态归类码：只读复用产线已有 ovt/act_role，不自造阈值、不反推档位。 */
    public static final int ST_STRONG = 0, ST_HOLD = 1, ST_WEAK = 2, ST_BAD = 3, ST_IDLE = 4;

    static final List<DDay> DDAYS = new ArrayList<DDay>();
    static final List<DLink> DLINKS = new ArrayList<DLink>();
    static final List<DChain> DCHAINS = new ArrayList<DChain>();
    static String dAsof = "";
    static boolean dOk = false;

    static final List<TSettled> SETTLED = new ArrayList<TSettled>();
    static final List<TWatch> WATCH = new ArrayList<TWatch>();
    static TStat overall = null;
    static int watchPending = 0, watchBooked = 0;
    static String trackAsof = "";
    static boolean tOk = false;

    // ---- 妖股池独立台账（demon_pool.json，只读陈列，与强榜三池隔离）----
    static final List<DmItem> DM_ITEMS = new ArrayList<DmItem>();
    static final List<DmAvoid> DM_AVOID = new ArrayList<DmAvoid>();
    static String dmAsof = "";
    static boolean dmOk = false, dmSmall = false;
    static int dmPending = 0, dmBooked = 0;
    /** 最新一批按代码索引，供当日名单 join 角色/承接档/连续天数。 */
    static final Map<String, DRow> LATEST = new HashMap<String, DRow>();
    /** 跨全部批次/链节点按代码索引名称，供接力链、复现票代码反查名称（查不到留代码，不造名）。 */
    static final Map<String, String> NAME_BY_CODE = new HashMap<String, String>();

    private Strong() { }

    /** 只读文件，不联网；失败一次不再重试。任一榜读到即算载入成功。 */
    public static boolean load(Context c) {
        PB.clear();
        SY.clear();
        CYB.clear();
        LOW.clear();
        date = "";
        src = "";
        ovDate = "";
        String sp = read(c, "pullback.json");
        String ss = read(c, "shouyin.json");
        if (sp != null && sp.length() > 20) parse(sp, PB, "pb");
        if (ss != null && ss.length() > 20) parse(ss, SY, "sy");
        loadCyb(c);
        loadLow(c);
        mergeOverlay(c);
        loadDaily(c);
        loadTrack(c);
        loadDemon(c);
        loadIntraday(c);
        ok = !PB.isEmpty() || !SY.isEmpty();
        return ok;
    }

    /** 读创业板次日观察（cyb_next.json）；缺表留空，不补 0、不造数。低位未连板，纯观察陈列。 */
    static void loadCyb(Context c) {
        CYB.clear();
        CYB_RISK.clear();
        cybAsof = "";
        cybOk = false;
        String s = read(c, "cyb_next.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            cybAsof = j.optString("day", "");
            JSONArray a = j.optJSONArray("rows");
            for (int i = 0; a != null && i < a.length(); i++) {
                Row r = parseCybRow(a.optJSONObject(i));
                if (r != null) { r.pool = "cyb"; CYB.add(r); }
            }
            JSONArray rk = j.optJSONArray("risk");
            for (int i = 0; rk != null && i < rk.length(); i++) {
                Row r = parseCybRow(rk.optJSONObject(i));
                if (r != null) { r.pool = "cyb"; CYB_RISK.add(r); }
            }
            cybOk = !CYB.isEmpty() || !CYB_RISK.isEmpty();
        } catch (Throwable ignore) { }
    }

    /** 读 2~4 元低价专项观察（low_next.json）；缺表留空，不补 0、不造数。严格剔除，单段观察。 */
    static void loadLow(Context c) {
        LOW.clear();
        lowAsof = "";
        lowOk = false;
        String s = read(c, "low_next.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            lowAsof = j.optString("day", "");
            JSONArray a = j.optJSONArray("rows");
            for (int i = 0; a != null && i < a.length(); i++) {
                Row r = parseCybRow(a.optJSONObject(i));
                if (r != null) { r.pool = "low"; LOW.add(r); }
            }
            lowOk = !LOW.isEmpty();
        } catch (Throwable ignore) { }
    }

    /** 解析单条创业板观察行；公告硬事件入 risk 标记与 hard 类别。缺档留空，不补 0。 */
    static Row parseCybRow(JSONObject o) {
        if (o == null) return null;
        Row r = new Row();
        r.code = o.optString("code", "");
        r.name = o.optString("name", "");
        r.bname = o.optString("bname", "");
        // pool 由调用方标注（cyb / low），解析层不硬编码。
        r.price = o.optDouble("price", 0);
        r.ch = o.optDouble("ch", 0);
        r.vr = o.optDouble("vr", 0);
        r.amt = o.optDouble("amt", 0);
        r.f5 = o.optDouble("f5", 0);
        r.ma5d = o.optDouble("ma5d", 0);
        r.dd = o.optDouble("dd", 0);
        r.prevLu = o.optInt("prev_lu", 0);
        r.youzi = o.optBoolean("youzi", false);
        r.main = o.optBoolean("main", false);
        r.org = o.optBoolean("org", false);
        r.north = o.optBoolean("north", false);
        r.risk = o.optBoolean("risk", false);
        r.theme = o.optString("theme", "");
        r.themeName = o.optString("theme_name", "");
        Object hs = o.opt("hot_score");
        r.hotScore = (hs == null || hs == JSONObject.NULL) ? null : o.optDouble("hot_score", 0);
        Object hr = o.opt("hot_rank");
        r.hotRank = (hr == null || hr == JSONObject.NULL) ? null : o.optInt("hot_rank", 0);
        Object zt = o.opt("zt");
        r.zt = (zt == null || zt == JSONObject.NULL) ? null : o.optInt("zt", 0);
        JSONArray tg = o.optJSONArray("soft");
        for (int k = 0; tg != null && k < tg.length(); k++) {
            String t = tg.optString(k, "");
            if (!t.isEmpty()) r.soft.add(t);
        }
        JSONArray hd = o.optJSONArray("hard");
        for (int k = 0; hd != null && k < hd.length(); k++) {
            String t = hd.optString(k, "");
            if (!t.isEmpty()) r.hard.add(t);
        }
        return r;
    }

    /** 读逐日对比台账（strong_daily.json）；缺表留空，不补 0、不造数。 */
    static void loadDaily(Context c) {
        DDAYS.clear();
        DLINKS.clear();
        DCHAINS.clear();
        NAME_BY_CODE.clear();
        dAsof = "";
        dOk = false;
        String s = read(c, "strong_daily.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            dAsof = j.optString("asof", "");
            JSONArray days = j.optJSONArray("days");
            for (int i = 0; days != null && i < days.length(); i++) {
                JSONObject dj = days.optJSONObject(i);
                if (dj == null) continue;
                DDay dd = new DDay();
                dd.d = dj.optString("d", "");
                dd.n = dj.optInt("n", 0);
                dd.pb = dj.optInt("pb", 0);
                dd.sy = dj.optInt("sy", 0);
                JSONArray rs = dj.optJSONArray("rows");
                for (int k = 0; rs != null && k < rs.length(); k++) {
                    JSONObject o = rs.optJSONObject(k);
                    if (o == null) continue;
                    DRow r = new DRow();
                    r.c = o.optString("c", "");
                    r.nm = o.optString("nm", "");
                    r.pool = o.optString("pool", "");
                    r.board = o.optString("board", "");
                    r.ovt = o.optString("ovt", "");
                    String dm = o.optString("demon", "");
                    r.demon = ("null".equals(dm) || dm == null) ? "" : dm;
                    r.lu = o.optInt("lu", 0);
                    r.streak = o.optInt("streak", 1);
                    r.tier = o.optInt("tier", 4);
                    r.ch = o.optDouble("ch", 0);
                    r.f5 = o.optDouble("f5", 0);
                    r.hf = o.optBoolean("hf", false);
                    Object v1 = o.opt("nx1");
                    r.nx1 = (v1 == null || v1 == JSONObject.NULL) ? null : o.optDouble("nx1", 0);
                    Object v4 = o.opt("nx4");
                    r.nx4 = (v4 == null || v4 == JSONObject.NULL) ? null : o.optDouble("nx4", 0);
                    if (o.has("vr")) {
                        r.hasVol = true;
                        r.vr = o.optDouble("vr", 0);
                        r.ma5d = o.optDouble("ma5d", 0);
                        r.dd = o.optDouble("dd", 0);
                    }
                    JSONArray tg = o.optJSONArray("role");
                    for (int m = 0; tg != null && m < tg.length(); m++) {
                        String t = tg.optString(m, "");
                        if (!t.isEmpty()) r.role.add(t);
                    }
                    r.tierRole = o.optString("tier_role", "");
                    JSONArray ar = o.optJSONArray("act_role");
                    for (int m = 0; ar != null && m < ar.length(); m++) {
                        String t = ar.optString(m, "");
                        if (!t.isEmpty()) r.actRole.add(t);
                    }
                    dd.rows.add(r);
                }
                DDAYS.add(dd);
            }
            JSONArray links = j.optJSONArray("links");
            for (int i = 0; links != null && i < links.length(); i++) {
                JSONObject lj = links.optJSONObject(i);
                if (lj == null) continue;
                DLink lk = new DLink();
                lk.dp = lj.optString("dp", "");
                lk.dc = lj.optString("dc", "");
                lk.nPrev = lj.optInt("n_prev", 0);
                lk.nCur = lj.optInt("n_cur", 0);
                lk.repeatRate = lj.optDouble("repeat_rate", 0);
                lk.relayRate = lj.optDouble("relay_rate", 0);
                JSONArray rep = lj.optJSONArray("repeat");
                for (int m = 0; rep != null && m < rep.length(); m++) lk.repeat.add(rep.optString(m, ""));
                JSONArray ry = lj.optJSONArray("relay");
                for (int m = 0; ry != null && m < ry.length(); m++) {
                    JSONObject ro = ry.optJSONObject(m);
                    if (ro == null) continue;
                    Relay rel = new Relay();
                    rel.board = ro.optString("board", "");
                    JSONArray pv = ro.optJSONArray("prev");
                    JSONArray cu = ro.optJSONArray("cur");
                    for (int q = 0; pv != null && q < pv.length(); q++) rel.prev.add(pv.optString(q, ""));
                    for (int q = 0; cu != null && q < cu.length(); q++) rel.cur.add(cu.optString(q, ""));
                    lk.relay.add(rel);
                }
                JSONObject os = lj.optJSONObject("ovt_stat");
                if (os != null) {
                    Iterator<String> it = os.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        JSONObject og = os.optJSONObject(k);
                        if (og == null) continue;
                        OvStat st = new OvStat();
                        st.n = og.optInt("n", 0);
                        st.small = og.optBoolean("small", false);
                        st.avg1 = og.optDouble("avg1", 0);
                        st.win = og.optDouble("win", 0);
                        lk.ovtStat.put(k, st);
                    }
                }
                DLINKS.add(lk);
            }
            JSONArray chains = j.optJSONArray("chains");
            for (int i = 0; chains != null && i < chains.length(); i++) {
                JSONObject cj = chains.optJSONObject(i);
                if (cj == null) continue;
                DChain ch = new DChain();
                ch.chainId = cj.optString("chain_id", "");
                ch.board = cj.optString("board", "");
                ch.state = cj.optString("state", "");
                ch.stage = cj.optString("stage", "");
                ch.grade = cj.optString("grade", "");
                ch.nAlive = cj.optInt("n_alive", 0);
                ch.single = cj.optBoolean("single", false);
                JSONArray ns = cj.optJSONArray("nodes");
                for (int k = 0; ns != null && k < ns.length(); k++) {
                    JSONObject no = ns.optJSONObject(k);
                    if (no == null) continue;
                    DNode n = new DNode();
                    n.d = no.optString("d", "");
                    n.c = no.optString("c", "");
                    n.nm = no.optString("nm", "");
                    n.board = no.optString("board", "");
                    n.tierRole = no.optString("tier_role", "");
                    n.ovt = no.optString("ovt", "");
                    String dm = no.optString("demon", "");
                    n.demon = ("null".equals(dm) || dm == null) ? "" : dm;
                    n.prevNode = no.optString("prev_node", "");
                    n.edge = no.optString("edge", "");
                    n.stage = no.optString("stage", "");
                    n.alive = no.optBoolean("alive", false);
                    n.lu = no.optInt("lu", 0);
                    n.streak = no.optInt("streak", 1);
                    n.tier = no.optInt("tier", 4);
                    n.ch = no.optDouble("ch", 0);
                    n.f5 = no.optDouble("f5", 0);
                    n.vr = no.optDouble("vr", 0);
                    n.ma5d = no.optDouble("ma5d", 0);
                    n.dd = no.optDouble("dd", 0);
                    Object w1 = no.opt("nx1");
                    n.nx1 = (w1 == null || w1 == JSONObject.NULL) ? null : no.optDouble("nx1", 0);
                    Object w4 = no.opt("nx4");
                    n.nx4 = (w4 == null || w4 == JSONObject.NULL) ? null : no.optDouble("nx4", 0);
                    JSONArray ar = no.optJSONArray("act_role");
                    for (int m = 0; ar != null && m < ar.length(); m++) {
                        String t = ar.optString(m, "");
                        if (!t.isEmpty()) n.actRole.add(t);
                    }
                    ch.nodes.add(n);
                }
                JSONArray es = cj.optJSONArray("edges");
                for (int k = 0; es != null && k < es.length(); k++) {
                    JSONObject eo = es.optJSONObject(k);
                    if (eo == null) continue;
                    DEdge e = new DEdge();
                    e.type = eo.optString("type", "");
                    e.from = eo.optString("from", "");
                    e.to = eo.optString("to", "");
                    e.board = eo.optString("board", "");
                    ch.edges.add(e);
                }
                DCHAINS.add(ch);
            }
            dOk = !DDAYS.isEmpty() || !DCHAINS.isEmpty();
            LATEST.clear();
            if (!DDAYS.isEmpty()) {
                DDay last = DDAYS.get(DDAYS.size() - 1);
                for (DRow r : last.rows) if (!r.c.isEmpty()) LATEST.put(r.c, r);
            }
            for (DDay dd : DDAYS) for (DRow r : dd.rows)
                if (!r.c.isEmpty() && !r.nm.isEmpty()) NAME_BY_CODE.put(r.c, r.nm);
            for (DChain ch : DCHAINS) for (DNode n : ch.nodes)
                if (!n.c.isEmpty() && !n.nm.isEmpty()) NAME_BY_CODE.put(n.c, n.nm);
        } catch (Throwable ignore) { }
    }

    /** 状态归类：优先级 破位走坏 > 走弱掉队 > 延续强势 > 企稳承接 > 待观察。
     *  ovt 是次日收盘承接档，不拿当日 ch 反推；角色与档位都缺档时归待观察，不硬分。 */
    public static int statusCode(DRow r) {
        if (r == null) return ST_IDLE;
        String ovt = r.ovt == null ? "" : r.ovt;
        List<String> ar = r.actRole;
        if (ovt.equals("weak") || ovt.equals("broken")) return ST_BAD;
        if (ar.contains("掉队") || ovt.equals("down")) return ST_WEAK;
        if (ovt.equals("strong") || ar.contains("龙头") || ar.contains("补涨") || ar.contains("反包")) return ST_STRONG;
        if (ovt.equals("hold") || ovt.equals("flat")) return ST_HOLD;
        return ST_IDLE;
    }

    /** 已了结样本分组：走强/走坏/未分档。事后回溯，非成妖概率。 */
    public static int settledGroup(TSettled s) {
        String ovt = s == null ? "" : (s.ovt == null ? "" : s.ovt);
        if (ovt.equals("weak") || ovt.equals("broken") || ovt.equals("down")) return ST_BAD;
        if (ovt.equals("strong") || ovt.equals("hold")) return ST_STRONG;
        return ST_IDLE;
    }

    /** 读台账跟踪（strong_track.json）：已了结样本 + 总体统计 + 待跟踪数；缺表留空，不补 0、不造数。 */
    static void loadTrack(Context c) {
        SETTLED.clear();
        WATCH.clear();
        overall = null;
        watchPending = 0;
        watchBooked = 0;
        trackAsof = "";
        tOk = false;
        String s = read(c, "strong_track.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            trackAsof = j.optString("upd", "");
            JSONObject st = j.optJSONObject("stat");
            if (st != null) {
                JSONObject ov = st.optJSONObject("overall");
                if (ov != null) {
                    TStat t = new TStat();
                    t.n1 = ov.optInt("n1", 0);
                    t.n4 = ov.optInt("n4", 0);
                    t.small = ov.optBoolean("small", false);
                    t.avgNx1 = ov.optDouble("avgNx1", 0);
                    t.upRate1 = ov.optDouble("upRate1", 0);
                    overall = t;
                }
            }
            JSONObject w = j.optJSONObject("watch");
            if (w != null) {
                watchPending = w.optInt("pending", 0);
                watchBooked = w.optInt("booked", 0);
                JSONArray ia = w.optJSONArray("items");
                for (int i = 0; ia != null && i < ia.length(); i++) {
                    JSONObject io = ia.optJSONObject(i);
                    if (io == null) continue;
                    TWatch it = new TWatch();
                    it.c = io.optString("c", "");
                    it.nm = io.optString("nm", "");
                    it.pool = io.optString("pool", "");
                    it.board = io.optString("board", "");
                    it.d0 = io.optString("d0", "");
                    it.stage = io.optString("stage", "");
                    it.curStatus = io.optString("curStatus", "");
                    it.dayNo = io.optInt("dayNo", 0);
                    it.nx1 = optD(io, "nx1");
                    JSONArray ta = io.optJSONArray("traj");
                    for (int k = 0; ta != null && k < ta.length(); k++) {
                        JSONObject to = ta.optJSONObject(k);
                        if (to == null) continue;
                        TTraj tr = new TTraj();
                        tr.d = to.optString("d", "");
                        tr.band = to.optString("band", "");
                        tr.status = to.optString("status", "");
                        tr.ch = optD(to, "ch");
                        tr.close = optD(to, "close");
                        tr.vsMa5 = optD(to, "vsMa5");
                        tr.vsHigh = optD(to, "vsHigh");
                        tr.volR = optD(to, "volR");
                        it.traj.add(tr);
                    }
                    WATCH.add(it);
                }
            }
            JSONArray ss = j.optJSONArray("settled");
            for (int i = 0; ss != null && i < ss.length(); i++) {
                JSONObject o = ss.optJSONObject(i);
                if (o == null) continue;
                TSettled t = new TSettled();
                t.d = o.optString("d", "");
                t.d1 = o.optString("d1", "");
                t.c = o.optString("c", "");
                t.nm = o.optString("nm", "");
                t.pool = o.optString("pool", "");
                t.board = o.optString("board", "");
                t.ovt = o.optString("ovt", "");
                String dm = o.optString("demon", "");
                t.demon = ("null".equals(dm) || dm == null) ? "" : dm;
                t.tier = o.optInt("tier", 4);
                t.prevLu = o.optInt("prev_lu", 0);
                t.streak = o.optInt("streak", 1);
                t.ch = o.optDouble("ch", 0);
                t.f5 = o.optDouble("f5", 0);
                t.c0 = o.optDouble("c0", 0);
                t.nx1 = o.optDouble("nx1", 0);
                t.o1 = optD(o, "o1");
                t.c1 = optD(o, "c1");
                t.l1 = optD(o, "l1");
                t.h1 = optD(o, "h1");
                t.ok4 = o.optBoolean("ok4", false);
                t.hi4 = optD(o, "hi4");
                t.dd4 = optD(o, "dd4");
                Object v4 = o.opt("nx4");
                t.nx4 = (v4 == null || v4 == JSONObject.NULL) ? null : o.optDouble("nx4", 0);
                SETTLED.add(t);
            }
            tOk = !SETTLED.isEmpty() || overall != null;
        } catch (Throwable ignore) { }
    }

    /** 读妖股池独立台账（demon_pool.json）：在池条目 + 不入池留档 + 四态统计；缺表留空，不补 0、不造数。 */
    static void loadDemon(Context c) {
        DM_ITEMS.clear();
        DM_AVOID.clear();
        dmAsof = "";
        dmOk = false;
        dmSmall = false;
        dmPending = 0;
        dmBooked = 0;
        String s = read(c, "demon_pool.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            dmAsof = j.optString("upd", "");
            JSONObject st = j.optJSONObject("stat");
            if (st != null) {
                dmSmall = st.optBoolean("small", false);
                dmPending = st.optInt("pending", 0);
                dmBooked = st.optInt("booked", 0);
                JSONArray av = st.optJSONArray("avoid");
                for (int i = 0; av != null && i < av.length(); i++) {
                    JSONObject ao = av.optJSONObject(i);
                    if (ao == null) continue;
                    DmAvoid a = new DmAvoid();
                    a.c = ao.optString("c", "");
                    a.nm = ao.optString("nm", "");
                    a.height = ao.optInt("height", 0);
                    a.netQ = ao.optString("netQ", "");
                    a.pool = ao.optString("pool", "");
                    DM_AVOID.add(a);
                }
            }
            JSONArray ia = j.optJSONArray("items");
            for (int i = 0; ia != null && i < ia.length(); i++) {
                JSONObject io = ia.optJSONObject(i);
                if (io == null) continue;
                DmItem it = new DmItem();
                it.c = io.optString("c", "");
                it.nm = io.optString("nm", "");
                it.pool = io.optString("pool", "");
                it.d0 = io.optString("d0", "");
                it.tier = io.optString("tier", "");
                it.height = io.optInt("height", 0);
                it.netQ = io.optString("netQ", "");
                it.dayNo = io.optInt("dayNo", 0);
                it.stage = io.optString("stage", "");
                it.curStatus = io.optString("curStatus", "");
                it.nx1 = optD(io, "nx1");
                JSONArray ta = io.optJSONArray("traj");
                for (int k = 0; ta != null && k < ta.length(); k++) {
                    JSONObject to = ta.optJSONObject(k);
                    if (to == null) continue;
                    TTraj tr = new TTraj();
                    tr.d = to.optString("d", "");
                    tr.band = to.optString("band", "");
                    tr.status = to.optString("status", "");
                    tr.ch = optD(to, "ch");
                    tr.close = optD(to, "close");
                    tr.vsMa5 = optD(to, "vsMa5");
                    tr.vsHigh = optD(to, "vsHigh");
                    tr.volR = optD(to, "volR");
                    it.traj.add(tr);
                }
                DM_ITEMS.add(it);
            }
            dmOk = !DM_ITEMS.isEmpty() || st != null;
        } catch (Throwable ignore) { }
    }

    /** 合并 T+1 三档对照快照（strong_overlay.json）；缺表/缺票留空，不补 0、不造数。 */
    static void mergeOverlay(Context c) {
        String s = read(c, "strong_overlay.json");
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            ovDate = j.optString("date", "");
            JSONObject slots = j.optJSONObject("slots");
            if (slots == null) return;
            Map<String, Row> idx = new HashMap<String, Row>();
            for (Row r : PB) idx.put(r.code, r);
            for (Row r : SY) idx.put(r.code, r);
            String[] names = {"morning", "noon", "close"};
            for (String sn : names) {
                JSONObject slot = slots.optJSONObject(sn);
                if (slot == null) continue;
                JSONObject rows = slot.optJSONObject("rows");
                if (rows == null) continue;
                Iterator<String> it = rows.keys();
                while (it.hasNext()) {
                    String code = it.next();
                    Row r = idx.get(code);
                    if (r == null) continue;
                    JSONObject o = rows.optJSONObject(code);
                    if (o == null) continue;
                    OV ov = "morning".equals(sn) ? r.morning : "noon".equals(sn) ? r.noon : r.close;
                    ov.set = true;
                    ov.chgp = o.optDouble("chgp", 0);
                    ov.vr = o.optDouble("vr", 0);
                    ov.turn = o.optDouble("turn", 0);
                    ov.p = o.optDouble("p", 0);
                    ov.o = o.optDouble("o", 0);
                    ov.h = o.optDouble("h", 0);
                    ov.lo = o.optDouble("lo", 0);
                    ov.brkMa5 = o.optBoolean("brkMa5", false);
                    ov.lowClose = o.optBoolean("lowClose", false);
                    String t = o.optString("ovTier", "");
                    if ("null".equals(t)) t = "";
                    ov.ovTier = t;
                }
            }
        } catch (Throwable ignore) { }
    }

    /**
     * P2 读盘中派生表 intraday.json（后端 IntradayScan 落盘，静态版随 ptr/CDN 下发）。
     * 解析当日 events 事件流与在册轨迹只数 / 交易时段标记；缺表给空壳，不补 0、不造行情。
     * 旧数据无 pool 字段时沿用 PC 兜底口径：不进 demon 视图、归入 strong 视图。
     */
    static void loadIntraday(Context c) {
        EVENTS.clear();
        LAST.clear();
        intrDate = "";
        intrLive = false;
        intrN = 0;
        String s = read(c, "intraday.json");
        if (s == null || s.length() < 5) return;
        try {
            JSONObject j = new JSONObject(s);
            intrDate = j.optString("date", "");
            intrLive = j.optBoolean("live", false);
            JSONObject watch = j.optJSONObject("watch");
            intrN = watch == null ? 0 : watch.length();
            if (watch != null) {
                Iterator<String> wk = watch.keys();
                while (wk.hasNext()) {
                    String wc = wk.next();
                    JSONObject w = watch.optJSONObject(wc);
                    if (w != null && w.has("last")) LAST.put(wc, w.optJSONObject("last"));
                }
            }
            JSONArray ev = j.optJSONArray("events");
            for (int i = 0; ev != null && i < ev.length(); i++) {
                JSONObject o = ev.optJSONObject(i);
                if (o == null) continue;
                Evt e = new Evt();
                e.c = o.optString("c", "");
                e.nm = o.optString("nm", "");
                e.pool = o.optString("pool", "");
                e.type = o.optString("type", "");
                e.qt = o.optString("qt", "");
                e.p = o.optDouble("p", 0);
                e.chgp = o.optDouble("chgp", 0);
                e.vr = o.optDouble("vr", 0);
                e.ts = o.optLong("ts", 0);
                if (e.c.isEmpty()) continue;
                EVENTS.add(e);
            }
        } catch (Throwable ignore) { }
    }

    static String read(Context c, String name) {
        try { return WrSync.assetText(c, name); } catch (Throwable ignore) { return null; }
    }

    static void parse(String s, List<Row> out, String pool) {
        try {
            JSONObject j = new JSONObject(s);
            String d = j.optString("day", "");
            if (d.length() > date.length()) date = d;
            JSONArray a = j.optJSONArray("rows");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Row r = new Row();
                r.code = o.optString("code", "");
                r.name = o.optString("name", "");
                r.bname = o.optString("bname", "");
                r.pool = pool;
                r.price = o.optDouble("price", 0);
                r.ch = o.optDouble("ch", 0);
                r.vr = o.optDouble("vr", 0);
                r.amt = o.optDouble("amt", 0);
                r.f5 = o.optDouble("f5", 0);
                r.ma5d = o.optDouble("ma5d", 0);
                r.dd = o.optDouble("dd", 0);
                r.prevLu = o.optInt("prev_lu", 0);
                r.lu = o.optBoolean("lu", false);
                r.tier = o.optInt("tier", 3);
                r.hotFund = o.optBoolean("hot_fund", false);
                JSONArray tg = o.optJSONArray("tags");
                for (int k = 0; tg != null && k < tg.length(); k++) {
                    String t = tg.optString(k, "");
                    if (!t.isEmpty()) r.tags.add(t);
                }
                out.add(r);
            }
        } catch (Throwable ignore) { }
    }

    public static List<Row> pullback() { return PB; }

    public static List<Row> shouyin() { return SY; }

    public static List<Row> cyb() { return CYB; }
    public static List<Row> cybRisk() { return CYB_RISK; }

    public static boolean cybOk() { return cybOk; }

    public static String cybAsof() { return cybAsof; }

    public static List<Row> low() { return LOW; }

    public static boolean lowOk() { return lowOk; }

    public static String lowAsof() { return lowAsof; }

    /** 按代码在回踩/首阴两族中查 Row；未命中返回 null（详情页三档对照只读引用）。 */
    public static Row byCode(String c) {
        if (c == null || c.isEmpty()) return null;
        for (Row r : PB) if (c.equals(r.code)) return r;
        for (Row r : SY) if (c.equals(r.code)) return r;
        return null;
    }

    public static boolean ok() { return ok; }

    public static String date() { return date; }

    /** T+1 对照快照日（8 位），空串＝暂无对照落盘。 */
    public static String ovDate() { return ovDate; }

    public static boolean dailyOk() { return dOk; }
    public static List<DDay> dailyDays() { return DDAYS; }
    public static List<DLink> dailyLinks() { return DLINKS; }
    public static List<DChain> dailyChains() { return DCHAINS; }
    public static String dailyAsof() { return dAsof; }

    public static List<TSettled> settled() { return SETTLED; }
    public static List<TWatch> watch() { return WATCH; }
    public static TStat overallStat() { return overall; }
    public static int watchPending() { return watchPending; }
    public static int watchBooked() { return watchBooked; }
    public static boolean trackOk() { return tOk; }

    public static List<DmItem> demonItems() { return DM_ITEMS; }
    public static List<DmAvoid> demonAvoid() { return DM_AVOID; }
    public static boolean demonOk() { return dmOk; }
    public static boolean demonSmall() { return dmSmall; }
    public static String demonAsof() { return dmAsof; }
    public static int demonPending() { return dmPending; }
    public static int demonBooked() { return dmBooked; }

    /** P2 全量当日事件流（未分池）。 */
    public static List<Evt> events() { return EVENTS; }

    /**
     * 按视图分池事件流，口径与 PC renderEventsInto 一致：
     * scope=demon 只看妖股池在册事件（pool=="demon"）；scope=strong 只看回踩/首阴在册事件（pool!="demon"）。
     */
    public static List<Evt> events(String scope) {
        // N7 同票同类当日去重：键 c+type，保留时点最新一条；不设分级阈值（待规则回测），仅降噪不刷屏
        Map<String, Evt> by = new LinkedHashMap<String, Evt>();
        for (Evt e : EVENTS) {
            if (!("demon".equals(scope) ? "demon".equals(e.pool) : !"demon".equals(e.pool))) continue;
            String k = e.c + "|" + e.type;
            Evt old = by.get(k);
            if (old == null || evtStamp(e).compareTo(evtStamp(old)) > 0) by.put(k, e);
        }
        return new ArrayList<Evt>(by.values());
    }

    /**
     * #652 同票多事件合并分组（对齐 PC）：组内 types 并列，主信息取最新一条；组间按最新时点倒序。
     * 先按 scope 分池、先同票同类去重（沿用 N7），不改变既有分池口径。
     */
    public static List<EvtGroup> groups(String scope) {
        Map<String, EvtGroup> by = new LinkedHashMap<String, EvtGroup>();
        for (Evt e : EVENTS) {
            if (!("demon".equals(scope) ? "demon".equals(e.pool) : !"demon".equals(e.pool))) continue;
            EvtGroup g = by.get(e.c);
            if (g == null) { g = new EvtGroup(); g.rep = e; by.put(e.c, g); }
            if (evtStamp(e).compareTo(evtStamp(g.rep)) > 0) g.rep = e;
            if (!g.types.contains(e.type)) g.types.add(e.type);
        }
        List<EvtGroup> out = new ArrayList<EvtGroup>(by.values());
        out.sort(new Comparator<EvtGroup>() {
            public int compare(EvtGroup a, EvtGroup b) { return evtStamp(b.rep).compareTo(evtStamp(a.rep)); }
        });
        return out;
    }

    /** 盘中最新快照 last（watch[c].last）；缺票返 null，不补 0、不造行情。 */
    public static JSONObject lastOf(String c) { return LAST.get(c); }

    /** 事件时点分钟数（0–1439）；qt 优先，其次 ts；缺时间返 -1。 */
    public static int evtHM(Evt e) {
        if (e.qt != null && e.qt.length() >= 12) return Integer.parseInt(e.qt.substring(8,10))*60 + Integer.parseInt(e.qt.substring(10,12));
        if (e.ts > 0) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(e.ts);
            return cal.get(java.util.Calendar.HOUR_OF_DAY)*60 + cal.get(java.util.Calendar.MINUTE);
        }
        return -1;
    }

    /** 早盘档（浏览层标签，不改交易规则）：09:30–10:00 之间触发；缺时间不进早盘。口径同 PC。 */
    public static boolean isMorning(Evt e) { int hm = evtHM(e); return hm >= 570 && hm < 600; }
    /** N7 去重时点戳：qt(YYYYMMDDHHmm) 字典序可比，其次 ts 毫秒；缺失留空串排最前 */
    private static String evtStamp(Evt e) {
        if (e.qt != null && e.qt.length() >= 12) return e.qt;
        return e.ts > 0 ? String.valueOf(e.ts) : "";
    }
    public static boolean intradayLive() { return intrLive; }
    public static int intradayN() { return intrN; }
    public static String intradayDate() { return intrDate; }

    private static Double optD(JSONObject o, String k) {
        Object v = o.opt(k);
        return (v == null || v == JSONObject.NULL) ? null : o.optDouble(k, 0);
    }
    public static DRow latestByCode(String c) { return c == null ? null : LATEST.get(c); }

    /** 按代码反查跨批次名称；查不到返回空串（端上保留代码，不造名）。 */
    public static String nameOf(String c) {
        if (c == null || c.isEmpty()) return "";
        String nm = NAME_BY_CODE.get(c);
        return nm == null ? "" : nm;
    }

    /** 表头口径一行：哪天的、各榜几只、来源 */
    public static String head() {
        if (!ok) return "强势观察表未取到";
        String d = date;
        if (d.length() == 8) d = d.substring(4, 6) + "-" + d.substring(6, 8);
        String h = "截至 " + d + " ｜ 回踩承接 " + PB.size() + " 只 · 首阴回调 " + SY.size() + " 只";
        if (ovDate.length() == 8) {
            String o = ovDate.substring(4, 6) + "-" + ovDate.substring(6, 8);
            h += " ｜ T+1 对照 " + o;
        }
        return h;
    }
}
