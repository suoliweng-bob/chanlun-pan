package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;

/**
 * PC 端入口：跑一次与手机完全相同的取数与判定，写出 panel.json，并顺手渲染 web/index.html。
 *
 * 用法：
 *   java -cp out:json.jar com.doubao.chanlun.Runner <数据目录> <assets目录> [池子] [pick模式]
 * 池子格式：每行 code:status:pin:group
 * pick模式：auto（默认，当天没算过才算）/ force（强制重算）/ skip（不选股）
 *
 * 出 HTML 需要工作目录下有 web/template.html；没有就只出 panel.json。
 */
public class Runner {

    /** T-05：出图阶段各段耗时，buildViewObj 里写，main 里读进 journal.cost */
    static long T_ROWS, T_CAND, T_BOARD, T_MONEY, T_BT, T_TRACK, T_HIST, T_PICK;
    static long T_VD, T_KL, T_AN;

    /** 前端用得到的字段，要和 panel_lib.py 的 KEEP 保持一致 */
    private static final String[] KEEP = {
        "code", "name", "price", "prev", "chgp", "high", "low", "amt", "turn",
        "d", "dir", "zs", "buy", "sell", "zg", "zd", "target", "stop", "atr", "hold",
        "support", "resist", "zg30", "zd30", "ma30", "vr", "volrt",
        "zg60", "zd60", "ma60", "buy60", "dir60", "buy30", "dir30", "sup30", "res30", "bonus",
        "t1", "tier", "score", "score_det", "t1w", "t2w", "t3w", "t4w",
        "main", "mainr", "bchg", "bflow", "pe", "pb", "mcap",
        "ind", "con", "reg", "lhb", "lb", "prev_lu", "height", "gap", "emo", "emo_det", "err", "errMsg",
    };

    /** 代码 → 细分行业（assets/board.json），候选票补行业、板块算候选数都靠它 */
    private static java.util.Map<String, String> BMAP = null;
    private static java.util.Map<String, String> bmap(Context ctx) {
        if (BMAP != null) return BMAP;
        BMAP = new java.util.HashMap<String, String>();
        try {
            java.io.InputStream is = ctx.getAssets().open("board.json");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int k;
            while ((k = is.read(buf)) > 0) bo.write(buf, 0, k);
            is.close();
            JSONObject j = new JSONObject(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            java.util.Iterator<String> it = j.keys();
            while (it.hasNext()) {
                String c = it.next();
                BMAP.put(c, j.optString(c, ""));
            }
        } catch (Throwable t) {
            System.err.println("BMAP 失败: " + t);
        }
        return BMAP;
    }

    /**
     * 阶段打点（T-45 / FR-124）。Serve 逐行读本进程 stdout，见到 `STAGE i n 名称`
     * 就把进度推到页面上。只打点、不改任何判定，日志里多几行也不影响既有解析
     * （Serve 匹配的是 "OK " 前缀，其它行只做回显）。
     */
    static void stage(int i, int n, String name) {
        System.out.println("STAGE " + i + " " + n + " " + name);
        System.out.flush();
    }

    public static void main(String[] args) throws Exception {
        File base = new File(args.length > 0 ? args[0] : "data");
        File assets = new File(args.length > 1 ? args[1] : "assets");
        String pool = args.length > 2 ? args[2] : "300118:observe:0\n002129:observe:0\n600519:observe:0";
        String pickMode = args.length > 3 ? args[3] : "auto";
        // T-106 单票刷新（点了票立刻算）：只更新 view.json，不写历史、不写账本——
        // 否则每点一次票就多一条"轮次"，复盘时这些都成了脏数据。
        String onlyEnv = System.getenv("CHANLUN_ONLY");
        boolean onlyMode = onlyEnv != null && onlyEnv.trim().length() >= 6;

        // 第 3 个参数既可以是一串池子内容，也可以是一个池子文件路径。
        // 以前只认内容：传 "pool.txt" 会被当成"一只叫 pool.txt 的票"，池子整个空掉，
        // 而且不报错——只是 rows=0 静静地写进去。Serve 那边一直是读文件的，两处口径也不一致。
        if (!pool.contains(":") && new File(pool).isFile()) {
            pool = new String(Files.readAllBytes(new File(pool).toPath()), StandardCharsets.UTF_8).trim();
        }

        if (!base.exists()) base.mkdirs();
        // T-109：这句原来在 ANN_ONLY 分支之后——预跑进程里 cacheDir() 返回 null，
        // 于是"正文落盘 7 天"这条在预跑中整条失效：正文既读不到盘上的，也不写盘，
        // 预跑跑完等于什么都没留下（真机 annbody 只有 1 个文件就是这么来的）。
        // 所有模式都必须先声明数据目录，缓存路径才有根。
        System.setProperty("chanlun.base", base.getAbsolutePath());

        // T-108：公告预跑（slow 组）。公告正文一天要 8 秒（冷取），落盘后跨日仍有约 4 秒（清单会变）。
        // 这活不该卡在盘中：给一个"只跑公告"的模式，收盘后 / 开机时先把它跑掉，
        // 盘中第一轮就全是命中。只写 data/ann 与 data/cache/annbody，不碰 panel/view/账本。
        if (System.getenv("CHANLUN_ANN_ONLY") != null) {
            Context ctx = new Context(base);
            try { DataPrev.attach(ctx); } catch (Throwable ignore) { }
            String[] lines0 = pool.split("\r?\n");
            String qday = Fmt.now().substring(0, 10).replace("-", "");
            long t0 = System.currentTimeMillis();
            int ok = 0, ng = 0, filled = 0;
            for (String line : lines0) {
                String code = line.trim().split(":")[0].trim();
                if (code.length() != 6) continue;
                try {
                    JSONObject o = annOf(base, ctx, code, qday);
                    if (o != null && !o.has("err")) ok++; else ng++;
                    // T-109：清单命中时 annOf 直接返回旧对象，正文永远不会被补。
                    // 盘中清单是当天早就取好的，于是"预跑"在真机上等于什么都没做。
                    // 这里补一遍：凡是带 art 却没有 b 的，按 art 去取正文（有盘上缓存就直接用）。
                    filled += annBackfill(base, ctx, code);
                } catch (Throwable t) { ng++; }
            }
            System.out.println("ANNPREWARM ok=" + ok + " fail=" + ng + " body=" + filled
                    + " ms=" + (System.currentTimeMillis() - t0) + " day=" + qday);
            return;
        }
        if (!assets.exists()) {
            System.err.println("assets 目录不存在: " + assets.getAbsolutePath());
            System.exit(2);
        }

        Context.init(base, assets);
        // T-100：Data 里那层跨轮磁盘缓存要知道数据目录在哪（Runner 每轮是新进程，
        // 进程内缓存等于没有，只能靠盘上的东西省请求）
        System.setProperty("chanlun.base", base.getAbsolutePath());
        Context ctx = new Context(base);

        // 空池是最难查的一类错：整轮"成功"，rows=0 静静写进 panel/journal，看起来只是今天没票。
        // 宁可在这里退出，也不要让一轮空结果进事实源。
        if (!pool.matches("(?s).*\\d{6}.*")) {
            System.err.println("池子解析不出任何 6 位代码，拒绝运行。传入的是: "
                    + (pool.length() > 80 ? pool.substring(0, 80) + "..." : pool));
            System.exit(2);
        }
        Store.setPool(ctx, pool);

        // 判定表（wr_zigzag / maxexp 等）平时由手机端页面先灌；纯命令行不会自动调，
        // 少了这步六档净期望全是空的。这里补一次，缓存优先、包内兜底。
        try {
            WrSync.applyCache(ctx);
        } catch (Throwable t) {
            System.err.println("CACHE 失败: " + t);
        }

        // 每域名并发峰值只算本轮。必须在取数之前清——T_NET=0 那一句在 refresh 之后，
        // 第一次接在这个位置，统计刚跑完就被自己抹掉了，白测一轮。
        Data.hostReset();
        long t0 = System.currentTimeMillis();
        stage(1, 7, "取数");
        String json = null;
        String err = null;
        try {
            // T-106：选中即算。环境变量给了票就只重算这一只，其余票沿用上次结果——
            // 点了票要立刻出判定，不该等到下一个整分钟。
            String only1 = System.getenv("CHANLUN_ONLY");
            if (only1 != null && only1.trim().length() >= 6) {
                json = Data.refresh(ctx, true, only1.trim().split(",")[0]);
            } else {
                json = Data.refresh(ctx, true);
            }
        } catch (Throwable t) {
            err = t.toString();
            t.printStackTrace();
        }
        long ms = System.currentTimeMillis() - t0;
        Data.T_NET = 0;   // 只清零，不再读：并行下这个累加值会丢增量，墙钟改用 Data.LAST_MS

        if (json == null) {
            System.err.println("FAIL " + err + " ms=" + ms);
            System.exit(1);
        }

        long tw0 = System.currentTimeMillis();
        File out = new File(base, "panel.json");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), "UTF-8")) {
            w.write(json);
        }
        long tPanel = System.currentTimeMillis() - tw0;
        System.out.println("OK ms=" + ms + " bytes=" + json.length() + " -> " + out.getAbsolutePath());

        // 选股：一天算一次，结果落 data/pick.json；行情轮询不必每轮重算
        stage(2, 7, "选股");
        long tk0 = System.currentTimeMillis();
        JSONObject pick = loadOrRunPick(base, ctx, pickMode);
        T_PICK = System.currentTimeMillis() - tk0;

        stage(3, 7, "视图");
        long tp0 = System.currentTimeMillis();
        JSONObject track = trackUpdate(base, pick, json);
        long tp1 = System.currentTimeMillis();
        JSONObject view = buildViewObj(base, json, ms, pick, ctx);
        T_TRACK = tp1 - tp0;
        if (track != null) view.put("track", track);
        // T-107：逐日主力净额归档（本机口径）。放在视图建好之后、落盘之前：
        // 归的是"这一天的数"，跟历史/账本无关，失败了也不该影响页面。
        try { FlowArch.archive(base, view); } catch (Throwable t) { System.err.println("FLOW 归档失败: " + t); }
        stage(4, 7, "历史");
        long th0 = System.currentTimeMillis();
        if (!onlyMode) saveHist(base, view);
        T_HIST = System.currentTimeMillis() - th0;
        // 同一份视图也落盘：serve.py 直接把它当 /api/panel 返回，保证"页面直出"与"服务模式"是同一份数据
        long tw1 = System.currentTimeMillis();
        stage(5, 7, "写盘");
        try {
            writeUtf8(new File(base, "view.json"), view.toString());
        } catch (Throwable t) {
            System.err.println("view.json 失败: " + t);
        }
        long tView = System.currentTimeMillis() - tw1;

        stage(6, 7, "账本");
        // 事实源：一行 = 一轮完整结果。放在最后——因为 cost 要含出图阶段的耗时；
        // 也因为一轮没走到这里就说明它没成，规范要求「失败不写」，这样天然对齐。
        // 写失败不影响已经出好的页面：缺一轮可以补，脏一行会污染所有复盘。
        try {
            // total 用真实墙钟，不自洽成"各项和"——那样恒等，等于什么都没说。
            // 六项归不完的部分（选股复用判断、追踪、出页面）会落进 Journal 里算的 other。
            long wall = System.currentTimeMillis() - t0;
            JSONObject cp = new JSONObject();
            cp.put("total", wall);
            cp.put("refresh", Data.LAST_MS);
            cp.put("par", Data.PAR);
            cp.put("board", T_BOARD);
            cp.put("money", T_MONEY);
            cp.put("write", tPanel + tView);
            String ymd = new java.text.SimpleDateFormat("yyyyMMdd").format(new Date());
            // cycle 由 append 在锁内重新分配（并写回 rec），这里传 1 只是占位；
            // 日志读 rec 里的真实值，别用本地算的那个
            JSONObject rec = Journal.record(json, ms, 1, ymd, pick, cp, ctx);
            // T-30：收盘后别把同一份收盘数据一行行灌进事实源。
            // 判据是「非交易时段 + 跟上一轮完全一样」，两个条件都要满足：
            // 盘中就算某分钟数值没变也照写，保住「一分钟一轮」的语义；
            // 收盘后有变化（比如 15:10 拿到定版价）照样写。
            boolean dup = !com.doubao.chanlun.Data.isTradingSession()
                    && Journal.sameData(Journal.lastRec(base), rec);
            boolean wrote = !onlyMode && !dup && Journal.append(base, rec);
            // skip 分支别打 cycle：这一轮压根没走 append，rec 里的 cycle 还是占位的 1，
            // 打出来会让人以为"轮次倒回 1 了"
            System.out.println("TIMING split vd=" + T_VD + " kl=" + T_KL + " ann=" + T_AN);
        System.out.println("TIMING rows=" + T_ROWS + " cand=" + T_CAND + " board=" + T_BOARD
                + " money=" + T_MONEY + " bt=" + T_BT + " pick=" + T_PICK + " track=" + T_TRACK
                + " hist=" + T_HIST + " refresh=" + Data.LAST_MS + " total=" + wall);
        System.out.println("JOURNAL " + (onlyMode ? "skip（单票刷新·不记账本）" : dup ? "skip（非交易时段·数据未变）" : wrote ? "append" : "skip（同 cycle）")
                    + (dup ? "" : " cycle=" + rec.optInt("cycle")) + " date=" + rec.optString("date")
                    + " fp=" + rec.optString("fp") + " rows=" + rec.optJSONArray("rows").length()
                    + " cost=" + cp.optLong("total") + "ms(refresh=" + Data.LAST_MS + " par=" + Data.PAR + " board=" + T_BOARD
                    + " money=" + T_MONEY + " write=" + (tPanel + tView) + ")");
            System.out.println("HOST peak/req " + Data.hostStat());
        } catch (Throwable t) {
            System.err.println("JOURNAL 失败（本轮不出事实源，页面照常）: " + t);
        }

        stage(7, 7, "出页面");
        // 顺手出页面：Windows 侧只装 JDK 就能跑，不需要 Python
        File tpl = new File("web/template.html");
        if (tpl.exists()) {
            try {
                String html = new String(Files.readAllBytes(tpl.toPath()), StandardCharsets.UTF_8)
                        .replace("%%DATA%%", view.toString().replace("</", "<\\/"))
                        .replace("%%HIST%%", histJs(base));
                File page = new File("web/index.html");
                writeUtf8(page, html);
                System.out.println("HTML " + (int) (html.length() / 1024.0) + "KB -> " + page.getAbsolutePath());
            } catch (Throwable t) {
                System.err.println("HTML 生成失败: " + t);
            }
        }

        // 出图阶段会再对同一批票取一次 K 线/分时（HTML 里要画小图）。这一步在 view.json
        // 落盘之后才跑，它的失败清单原本会被丢掉——"失败 N 项"就永远只报前半段。
        // 它失败不影响盯盘，但这一轮确实没取齐，补回去更诚实。
        if (!FAILS.isEmpty()) {
            JSONObject vf = view.optJSONObject("feed");
            if (vf != null) {
                JSONArray fa = new JSONArray();
                for (String t : FAILS) fa.put(t);
                vf.put("failed", fa);
                try { writeUtf8(new File(base, "view.json"), view.toString()); }
                catch (Throwable ignore) { }
            }
        }
    }

    /** 当天没算过就现算，算过直接复用 data/pick.json；skip 只读不跑（文件在就用，哪怕不是今天） */
    private static JSONObject loadOrRunPick(File base, Context ctx, String mode) {
        File pf = new File(base, "pick.json");
        String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        boolean skip = "skip".equals(mode);
        try {
            if (!"force".equals(mode) && pf.exists()) {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(pf.toPath()), StandardCharsets.UTF_8));
                // 4.5.11：当天这份如果是旧版产出的（没有逐只去向），就别复用——
                // 否则升级后页面要"显示 —"一直等到明天才有人名单，用户会当成没修好。
                boolean noTrace = o.optJSONArray("trace") == null || o.optJSONArray("trace").length() == 0;
                if (!skip && noTrace && o.optInt("n_cand", 0) > 0) {
                    System.out.println("PICK 重跑：当天快照缺逐只去向（旧版产出）n_cand=" + o.optInt("n_cand"));
                } else if (skip || today.equals(o.optString("day", ""))) {
                    System.out.println("PICK 复用" + (skip ? "（skip）" : "当天结果") + " n_pick=" + o.optInt("n_pick"));
                    return o;
                }
            }
        } catch (Throwable ignore) { }
        if (skip) { System.out.println("PICK skip：没有可复用的 pick.json"); return null; }

        long t = System.currentTimeMillis();
        try {
            PickLocal.run(ctx, "man");
            while (PickLocal.isRunning() && System.currentTimeMillis() - t < 300000) {
                Thread.sleep(300);
            }
        } catch (Throwable e) {
            System.err.println("PICK 失败: " + e);
            fail("选股");
            return null;
        }
        long pms = System.currentTimeMillis() - t;
        String js = Store.prefs(ctx).getString("pick_local_json", "");
        if (js == null || js.length() < 50) {
            System.err.println("PICK 无结果 ms=" + pms);
            return null;
        }
        try {
            JSONObject o = new JSONObject(js);
            try (Writer w = new OutputStreamWriter(new FileOutputStream(pf), "UTF-8")) {
                w.write(js);
            }
            System.out.println("PICK ms=" + pms + " n_pick=" + o.optInt("n_pick")
                    + " n_cand=" + o.optInt("n_cand") + " state=" + o.optString("state"));
            return o;
        } catch (Throwable e) {
            System.err.println("PICK 解析失败: " + e);
            return null;
        }
    }

    /** 选股结果 -> 前端要的字段 */
    private static JSONObject slimPick(JSONObject p) {
        JSONObject o = new JSONObject();
        String[] keep = {"day", "ts", "ver", "tac_ver", "st", "state", "banner", "note", "concl",
                         "n_cand", "n_pick", "n_skip", "n_far", "n_broke", "act_on", "pos_cap",
                         "freeze", "zt", "maxlb", "mkt", "mktlb", "batch", "src",
                         "env_sc"};   // env_sc 给 /api/shell 的 env.score 用，和 journal 同一个数
        for (String k : keep) {
            if (p.has(k) && !p.isNull(k)) o.put(k, p.get(k));
        }
        if (p.has("skip_stat")) o.put("skip_stat", p.get("skip_stat"));
        JSONArray ta = p.optJSONArray("tactics");
        o.put("tactics", ta != null ? ta : new JSONArray());
        JSONArray pa = p.optJSONArray("picks");
        o.put("picks", pa != null ? pa : new JSONArray());
        // T-115：逐只去向必须一路带到 view.json。/api/cand 的 pick 段是白名单拷贝，
        // 这里漏一个字段，前端就永远显示"—"——和 ① 里 rowsJson 漏 prev/high/low 是同一类坑。
        if (p.has("trace")) o.put("trace", p.get("trace"));
        return o;
    }

    /**
     * 板块热度 + 当日主力净额 -> 前端视图。
     * 两份都是 assets 里的收盘快照，不联网，所以日期必须原样带出去，界面不能当实时写。
     */
    /**
     * 12.7：热度四项压成短键。中文名每个板块重复一遍，189 个板块白付 8KB 流量；
     * 换成 m1/ar/up/zt 四个键，前端照键还原中文。顺序不参与约定，键本身说话。
     */
    private static JSONArray compShort(JSONArray src) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        for (int i = 0; i < src.length(); i++) {
            JSONArray r = src.optJSONArray(i);
            if (r == null || r.length() < 3) continue;
            String k = r.optString(0, "");
            String sk = "涨幅中位".equals(k) ? "m1" : "额环比".equals(k) ? "ar"
                    : "上涨占比".equals(k) ? "up" : "涨停家数".equals(k) ? "zt" : k;
            JSONArray y = new JSONArray();
            y.put(sk);
            y.put(Math.round(r.optDouble(1, 0) * 100.0) / 100.0);
            y.put(Math.round(r.optDouble(2, 0) * 10.0) / 10.0);
            out.put(y);
        }
        return out;
    }

    /** 12.7：板块形态码。数组顺序即优先级，前端行内只显示第一个。
     *  阈值全用硬值、各写一行理由：改成"当天分位数自适应"会让同一个板块今天叫龙头、
     *  明天叫普涨，标签就不再可比——这类标签的价值全在跨天稳定。
     *  mf 为 NaN 表示这个板块今天没有资金数据（不参评），涉及净额的形态一律不出。 */
    private static JSONArray shapes(BoardHot.B b, double mf) {
        JSONArray a = new JSONArray();
        boolean hasMf = !Double.isNaN(mf);
        // 价涨钱走：当日涨幅 >=1%，而板块净额 <=-3 亿。3 亿是"当日显著"的量级；
        // 5 亿以下单票就能把板块名次翻转，所以这里只说方向，不说"出逃"
        if (b.m1 >= 1 && hasMf && mf <= -3) a.put("walk");
        // 龙头分化：有 >=2 家涨停，但上涨占比 <50%。涨停越多、上涨越少 = 只有头部在动
        if (b.zt >= 2 && b.up < 50) a.put("lead");
        // 缩量上涨：涨了，但成交额环比 <=0.9（amtR 是中位倍数，缩一成以上）
        if (b.m1 > 0 && b.amtR > 0 && b.amtR <= 0.9) a.put("shrink");
        // 高位回落：5 日涨 >=5%，当日已转跌 —— 涨过一波开始退
        if (b.m5 >= 5 && b.m1 <= 0) a.put("fade");
        // 低位启动：5 日还是 <=0，当日 >=2%
        if (b.m5 <= 0 && b.m1 >= 2) a.put("pick");
        return a;
    }

    /** 12.7：板块快照落盘 data/boardhist/<YYYYMMDD>.json（轮动的唯一事实来源）。
     *  一天一份、同名覆盖：产线给的是收盘口径，同名就是同一份内容，盘中重跑也不会写坏。
     *  每行用数组不用对象——189 个板块 × 20 天，键名重复 189 遍纯属浪费。
     *  行序：名 / 热度 / 当日涨幅中位 / 5日 / 上涨占比 / 额环比 / 涨停 / 在榜 / 净额 */
    private static final int BOARD_HIST_KEEP = 20;   // 拍板3：板块序列保留最近 20 个交易日

    private static void writeBoardHist(File base, String ymd, JSONArray bs) {
        if (ymd == null || ymd.length() != 8 || bs == null) return;
        try {
            JSONArray rows = new JSONArray();
            for (int i = 0; i < bs.length(); i++) {
                JSONObject x = bs.optJSONObject(i);
                if (x == null) continue;
                JSONArray r = new JSONArray();
                r.put(x.optString("n", ""));
                r.put(x.has("s") ? x.optDouble("s") : JSONObject.NULL);
                r.put(x.has("m1") ? x.optDouble("m1") : JSONObject.NULL);
                r.put(x.has("m5") ? x.optDouble("m5") : JSONObject.NULL);
                r.put(x.has("u") ? x.optDouble("u") : JSONObject.NULL);
                r.put(x.has("a") ? x.optDouble("a") : JSONObject.NULL);
                r.put(x.optInt("zt", 0));
                r.put(x.optInt("onb", 0));
                r.put(x.has("mf") ? x.optDouble("mf") : JSONObject.NULL);
                rows.put(r);
            }
            JSONObject o = new JSONObject();
            o.put("d", ymd);
            o.put("n", rows.length());
            o.put("b", rows);
            File dir = new File(base, "boardhist");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, ymd + ".json");
            File tmp = new File(dir, ymd + ".json.tmp");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
            try {
                fo.write(o.toString().getBytes(StandardCharsets.UTF_8));
                fo.flush();
                fo.getFD().sync();
            } finally { fo.close(); }
            java.nio.file.Files.move(tmp.toPath(), dst.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            pruneDailyDir(dir, BOARD_HIST_KEEP);
        } catch (Throwable e) {
            // 落盘失败不能连累当轮板面：页面照出，历史缺哪天由接口如实标缺失
            System.err.println("BOARDHIST 落盘失败: " + e);
        }
    }

    /** 按日期文件名（YYYYMMDD.json）只保留最近 keep 份，其余最旧档删除；写历史失败不影响当日主产物。 */
    private static void pruneDailyDir(File dir, int keep) {
        try {
            if (dir == null || !dir.isDirectory()) return;
            java.util.TreeMap<String, File> fm = new java.util.TreeMap<String, File>();
            File[] fs = dir.listFiles();
            for (int i = 0; fs != null && i < fs.length; i++) {
                String n = fs[i].getName();
                if (!n.endsWith(".json") || n.length() != 13) continue;
                String dd = n.substring(0, 8);
                if (!dd.matches("[0-9]{8}")) continue;
                fm.put(dd, fs[i]);
            }
            while (fm.size() > keep) {
                File oldest = fm.remove(fm.firstKey());
                if (oldest != null) oldest.delete();
            }
        } catch (Throwable e) {
            System.err.println("历史档剔除失败: " + e);
        }
    }

    private static JSONObject buildBoards(File base, Context ctx) {
        try {
            if (!BoardHot.load(ctx)) return null;
            // T-76：子进程也得知道 data 在哪，否则读不到 Serve 扫出来的当日资金
            FlowScan.setDirs(null, base.toPath());   // base 就是 data 目录本身，不是项目根
            LhbScan.setDirs(null, base.toPath());    // 同上：子进程的 args[0] 是 data 目录
            BoardFlow.load(ctx);
            // T-73：本进程是 Serve 拉起的子 JVM，Live 的内存态不共享，只能读 Serve 落盘的那份
            Live.loadFromDisk(base.toPath());

            String d = BoardHot.date();
            // 资金口径与本轮热度快照是不是同一天（收盘扫描会把资金推进到当天）
            boolean sameDay = BoardFlow.ok() && d.equals(BoardFlow.date());
            String day = d.length() == 8 ? d.substring(4, 6) + "-" + d.substring(6, 8) : d;

            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("date", d);
            o.put("head", BoardHot.head());
            o.put("flowDay", BoardFlow.ok() && BoardFlow.date().length() == 8
                    ? BoardFlow.date().substring(4, 6) + "-" + BoardFlow.date().substring(6, 8) : "");

            JSONArray ts = new JSONArray();
            for (BoardHot.T t : BoardHot.themes(Words.MODE_SCORE)) {
                JSONObject x = new JSONObject();
                x.put("id", t.id);
                x.put("n", t.name);
                x.put("s", round1(t.score));
                x.put("m1", round2(t.m1));
                // 12.7：5 日涨幅。m1 高而 m5 低 = 今天刚启动，反过来是涨过一波在回落——短线先看这一对
                x.put("m5", round2(t.m5));
                x.put("u", round1(t.up));
                x.put("c", t.n);
                x.put("zt", t.zt);
                x.put("nb", t.nb);
                BoardFlow.F f = BoardFlow.theme(t.id);
                if (f != null) {
                    x.put("mf", round2(f.mf));
                    x.put("in", f.in);
                    x.put("dn", f.n);
                }
                ts.put(x);
            }
            o.put("themes", ts);

            JSONArray bs = new JSONArray();
            java.util.List<BoardHot.B> all = new java.util.ArrayList<BoardHot.B>();
            for (BoardHot.T t : BoardHot.themes(Words.MODE_SCORE)) {
                all.addAll(BoardHot.boards(t.id, Words.MODE_SCORE));
            }
            for (BoardHot.B b : all) {
                JSONObject x = new JSONObject();
                x.put("n", b.name);
                x.put("t", b.theme);
                x.put("s", round1(b.score));
                x.put("m1", round2(b.m1));
                x.put("m5", round2(b.m5));
                x.put("u", round1(b.up));
                x.put("a", round2(b.amtR));
                x.put("c", b.n);
                x.put("zt", b.zt);
                x.put("onb", b.onb);
                // 12.7：热度分的四项百分位原样带出去，前端点开板块拆成横条看这分靠什么堆起来的
                if (b.compRaw != null) x.put("comp", compShort(b.compRaw));
                BoardFlow.F f = BoardFlow.of(b.name);
                double mf = Double.NaN;
                if (f != null) {
                    mf = f.mf;
                    x.put("mf", round2(f.mf));
                    x.put("in", f.in);
                    x.put("dn", f.n);
                    if (f.top1 >= 0) x.put("t1", round2(f.top1));
                }
                // 12.7：形态码。热度分只回答"今天多热"，不回答"这是哪一种热"——
                // 同样是 80 分，普涨和"一只票拉停、其余在跌"是两种完全不同的短线环境。
                // 码在服务端算（阈值只有一处），文案在前端表里（改文不用重编译）。
                //
                // T-76：形态码是「钱 × 价」的联合判断，两个口径必须同一天。收盘资金扫描上线后，
                // mf 可能已经是今天、而涨幅中位还是产线快照那一天（12-04），这时算出来的码
                // 是"昨天的价 + 今天的钱"，看着像结论其实是拼接。宁可这一栏空着，也不出拼接结论。
                JSONArray sh = sameDay ? shapes(b, mf) : new JSONArray();
                if (sh.length() > 0) x.put("sh", sh);
                // T-73：今日现价扫描出来的中位与上涨占比。和上面那批字段不同日——m1 是产线
                // 快照（上一交易日收盘），lm1 是此刻扫的全市场。分开命名，前端分两列，
                // 谁都不许拿一个去填另一个。
                Live.Agg la = Live.get(b.name);
                if (la != null) {
                    x.put("lm1", round2(la.m1));
                    x.put("lu", round1(la.up));
                }
                bs.put(x);
            }
            // 每个板块今天有几只进了候选池（读 cand.json，没有就跳过）
            java.util.Map<String, Integer> cmap = new java.util.HashMap<String, Integer>();
            try {
                File cf = new File(base, "cand.json");
                if (cf.exists()) {
                    JSONObject cd = new JSONObject(new String(Files.readAllBytes(cf.toPath()), StandardCharsets.UTF_8));
                    JSONArray dl = cd.optJSONArray("d");
                    for (int i = 0; dl != null && i < dl.length(); i++) {
                        JSONArray x = dl.optJSONArray(i);
                        if (x == null || x.length() < 8) continue;
                        String ind = x.optString(7, "");
                        if (ind.isEmpty()) continue;
                        Integer c = cmap.get(ind);
                        cmap.put(ind, c == null ? 1 : c + 1);
                    }
                }
            } catch (Throwable ignore) { }
            for (int i = 0; i < bs.length(); i++) {
                JSONObject x = bs.optJSONObject(i);
                if (x == null) continue;
                Integer c = cmap.get(x.optString("n", ""));
                if (c != null) x.put("cn", c);
            }
            o.put("boards", bs);
            // 今日扫描的元信息：前端据此说清"这一列是什么时候的价"，取数失败要能被看见
            Live.putMeta(o);
            // 12.7：每天留一份板块快照。轮动（新进/连榜/掉出）现在全系统算不出来——
            // 每一轮都只看当天截面，昨天的榜到第二天就没了。攒历史只能从今天开始，
            // 晚接一天就少一天，所以先落盘，界面下一轮再接。
            // 12.76：档名必须跟随"净额"的来源，而不是热度表的日期。
            // 以前用 d（=BoardHot.date()，产线热度表常比本机资金慢一天），
            // 装的却是当轮 BoardFlow 的净额，于是每一份快照的内容都比档名晚一天——
            // 下游按档名比历史会误判（12-08 被当成 12-07 的重复就是这么来的）。
            String snapD = d;
            try {
                String bfD = BoardFlow.ok() ? BoardFlow.date() : null;
                if (bfD != null && bfD.matches("[0-9]{8}") && bfD.compareTo(d) > 0) snapD = bfD;
                // 盘中不落"今天"：资金是实时累加值，收盘前写进去就是半成品历史。
                java.time.LocalDate nd = java.time.LocalDate.now();
                String today8 = nd.toString().replace("-", "");
                java.time.LocalTime nt = java.time.LocalTime.now();
                if (snapD.equals(today8) && (nt.getHour() * 100 + nt.getMinute()) < 1505) snapD = d;
            } catch (Throwable ignore) { snapD = d; }
            writeBoardHist(base, snapD, bs);
            return o;
        } catch (Throwable e) {
            System.err.println("BOARD 失败: " + e);
            fail("板块表");
            return null;
        }
    }

    /**
     * 龙虎榜 + 席位画像 -> 前端视图。
     * 都是 T 日盘后发布的表，日期原样带出去，界面不能当实时。
     */
    private static JSONObject buildMoney(Context ctx) {
        try {
            if (!Lhb.load(ctx)) return null;
            Seat.load(ctx);

            String d = Lhb.date();
            String day = d.length() == 10 ? d.substring(5) : (d.length() == 8 ? d.substring(4, 6) + "-" + d.substring(6, 8) : d);
            String sd = Seat.date();
            String seatDay = sd.length() == 10 ? sd.substring(5) : (sd.length() == 8 ? sd.substring(4, 6) + "-" + sd.substring(6, 8) : day);

            JSONArray list = new JSONArray();
            java.util.ArrayList<String> cs = Lhb.codes();
            for (String code : cs) {
                Lhb.F f = Lhb.of(code);
                if (f == null) continue;
                JSONObject o = new JSONObject();
                o.put("c", code);
                o.put("n", f.nm);
                o.put("chg", round2(f.chg));
                o.put("net", round1(f.net));
                o.put("amt", round1(f.amt));
                o.put("org", round1(f.org));
                o.put("north", round1(f.north));
                o.put("brk", round1(f.brk));
                if (!Double.isNaN(f.prob)) o.put("prob", round1(f.prob));
                if (f.lb >= 0) o.put("lb", f.lb);
                if (!Double.isNaN(f.m20)) o.put("m20", round1(f.m20));
                o.put("why", f.why == null ? "" : f.why);
                o.put("b", seatArr(f.b));
                o.put("s", seatArr(f.s));
                list.put(o);
            }

            JSONObject seats = new JSONObject();
            if (Seat.ok()) {
                java.util.ArrayList<String> ns = Seat.names();
                for (String nm : ns) {
                    JSONObject x = new JSONObject();
                    x.put("l", Seat.label(nm));
                    x.put("a", Seat.line1(nm));
                    x.put("b", Seat.line2(nm));
                    x.put("c", Seat.line3(nm));
                    if (Seat.channel(nm)) x.put("ch", 1);
                    Seat.F f = Seat.get(nm);
                    if (f != null) x.put("n", f.n);
                    seats.put(nm, x);
                }
            }

            JSONObject o = new JSONObject();
            o.put("day", day);
            o.put("seatDay", seatDay);
            o.put("n", list.length());
            o.put("list", list);
            o.put("seats", seats);
            return o;
        } catch (Throwable e) {
            System.err.println("MONEY 失败: " + e);
            fail("资金/龙虎榜");
            return null;
        }
    }

    private static JSONArray seatArr(java.util.List<Lhb.S> src) {
        JSONArray a = new JSONArray();
        if (src == null) return a;
        for (Lhb.S s : src) {
            JSONArray one = new JSONArray();
            one.put(s.n);
            one.put(s.k);
            one.put(round1(s.v));
            a.put(one);
        }
        return a;
    }


    /**
     * 该票所在格子的六档样本窗口净期望。
     * 直接读判定表 wr_*.json 里的 CS 浮点原值（单位 %），不走 W6E ——
     * W6E 是给判定用的整数容器（round 成 0.01% 整数，±0.5% 内会被抹平），展示会失真。
     * 手机端 WinTable 也是读这份原值，这里保持同一份数字。
     */
    // 诊断正文的【期望】段读的是被 round 抹平的通道（hin=0 会显示"没有历史样本"），
    // 而六档表里同一档明明有样本。这里用六档表的原值把那一句补回来——只补文字，不动判定。
    private static String fixDtx(String dtx, JSONObject sx) {
        if (dtx == null || sx == null || !dtx.contains("该档没有历史样本")) return dtx;
        try {
            JSONArray n = sx.optJSONArray("n");
            JSONArray e = sx.optJSONArray("e");
            if (n == null || e == null || n.length() < 5) return dtx;
            int cnt = n.optInt(4, 0);
            JSONArray row = e.optJSONArray(4);
            if (cnt <= 0 || row == null || row.length() < 4) return dtx;
            String q = (cnt < 30 ? "同类 " + cnt + " 次（样本少，仅供参考）" : "同类 " + cnt + " 次")
              + "，近250日净期望 T+1 " + Fmt.fmt(row.optDouble(0, 0), 2) + "%"
              + " / T+2 " + Fmt.fmt(row.optDouble(1, 0), 2) + "%"
              + " / T+3 " + Fmt.fmt(row.optDouble(2, 0), 2) + "%"
              + " / T+4 " + Fmt.fmt(row.optDouble(3, 0), 2) + "%"
              + "（已扣成本；同档全部样本历史，不是这一只的）";
            return dtx.replace("--（该档没有历史样本，不摆净期望）", q);
        } catch (Throwable t) { return dtx; }
    }

    private static JSONObject sixOf(JSONObject r) {
        try {
            String cell = Data.cellOf(r);
            if (cell == null || cell.length() < 3) return null;
            JSONObject cw = Data.cellWin(cell);
            JSONArray lab = Data.cellWinLabels();
            if (cw == null || lab == null || lab.length() == 0) return null;

            JSONArray e = new JSONArray(), nn = new JSONArray(), dd = new JSONArray();
            JSONArray names = new JSONArray();
            for (int i = 0; i < lab.length(); i++) {
                String k = lab.optString(i);
                names.put(Data.WIN_NAME[i < Data.WIN_NAME.length ? i : 0]);
                JSONObject o = cw.optJSONObject(k);
                if (o == null) {
                    e.put(JSONObject.NULL);
                    nn.put(0);
                    dd.put(0);
                    continue;
                }
                JSONArray src = o.optJSONArray("e");
                JSONArray x = new JSONArray();
                for (int j = 0; src != null && j < 4 && j < src.length(); j++) {
                    x.put(round2(src.optDouble(j, 0)));
                }
                e.put(x.length() == 4 ? x : JSONObject.NULL);
                nn.put(o.optInt("n", 0));
                dd.put(o.optInt("d", 0));
            }
            JSONObject o = new JSONObject();
            o.put("cell", cell);
            o.put("lab", names);
            o.put("e", e);
            o.put("n", nn);
            o.put("d", dd);
            o.put("win", Data.WIN);
            o.put("winName", Data.WIN_NAME[Math.max(0, Math.min(5, Data.WIN))]);
            return o;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 日线 K 线：走 Data.bars（东财/腾讯，与手机端同一条通道），按交易日落盘缓存，同一天不重复取 */
    /** 日线按 ISO 周聚合成周线，时间轴取该周最后一个交易日 */
    private static JSONArray weekAgg(JSONArray day, int weeks) throws Exception {
        if (day == null || day.length() == 0) return null;
        java.util.LinkedHashMap<String, Object[]> m = new java.util.LinkedHashMap<String, Object[]>();
        for (int i = 0; i < day.length(); i++) {
            JSONObject b = day.optJSONObject(i);
            if (b == null) continue;
            String d = b.optString("day", "");
            if (d.length() < 10) continue;
            double o = b.optDouble("open", 0), h = b.optDouble("high", 0),
                   l = b.optDouble("low", 0), c = b.optDouble("close", 0);
            if (o <= 0 || c <= 0) continue;
            java.time.LocalDate ld;
            try { ld = java.time.LocalDate.parse(d.substring(0, 10)); } catch (Throwable t) { continue; }
            String key = ld.getYear() + "-W" + String.format("%02d", ld.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear()));
            // 量能（T-69）：周线量 = 当周各日量之和，不做平均——"这周放量没"看总量才对
            double vv = b.optDouble("volume", 0);
            Object[] a = m.get(key);
            if (a == null) a = new Object[]{d, o, h, l, c, vv};
            else {
                a[0] = d;
                a[2] = Math.max((Double) a[2], h);
                a[3] = Math.min((Double) a[3], l);
                a[4] = c;
                a[5] = ((Double) a[5]) + vv;
            }
            m.put(key, a);
        }
        java.util.ArrayList<Object[]> all = new java.util.ArrayList<Object[]>(m.values());
        int s0 = Math.max(0, all.size() - weeks);
        JSONArray out = new JSONArray();
        for (int i = s0; i < all.size(); i++) {
            Object[] a = all.get(i);
            JSONObject o = new JSONObject();
            o.put("day", a[0]);
            o.put("open", a[1]); o.put("high", a[2]); o.put("low", a[3]); o.put("close", a[4]);
            o.put("volume", a[5]);
            out.put(o);
        }
        return out;
    }

    /**
     * 近 3 个交易日公告 + 前 3 条正文。跟手机端详情页读的是同一套接口（Data.annList / Data.annBody）。
     * 一天一次落 data/ann/<code>.json，按行情日失效。
     */
    /**
     * T-109：给已缓存的公告清单补正文。返回补了几条。
     * 为什么单独一个方法：annOf 只在"清单没命中"时才顺手取正文，而盘中的清单是当天
     * 早就取好的——预跑阶段永远走不到那段，正文就一直是空的，每轮还得现取。
     */
    private static int annBackfill(File base, Context ctx, String code) {
        File f = new File(new File(base, "ann"), code + ".json");
        if (!f.exists()) return 0;
        JSONObject o;
        try {
            o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable t) { return 0; }
        if (o.optInt("err", 0) == 1) return 0;
        JSONArray a = o.optJSONArray("a");
        if (a == null || a.length() == 0) return 0;
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            String art = x.optString("art", "");
            if (art.isEmpty() || x.optString("b", "").length() > 0) continue;
            String b = null;
            try { b = Data.annBody(ctx, art); } catch (Throwable ignore) { }
            if (b == null || b.trim().isEmpty()) continue;
            b = b.trim();
            if (b.length() > 1800) b = b.substring(0, 1800) + "…";
            try { x.put("b", b); n++; } catch (Throwable ignore) { }
        }
        if (n > 0) {
            try {
                o.put("ts", System.currentTimeMillis());
                writeUtf8(f, o.toString());
            } catch (Throwable ignore) { }
        }
        return n;
    }

    private static JSONObject annOf(File base, Context ctx, String code, String qday) {
        if (code == null || code.isEmpty()) return null;
        File dir = new File(base, "ann");
        File f = new File(dir, code + ".json");
        JSONObject old = null;
        try {
            if (f.exists()) {
                old = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                // 今日缓存可直接复用：d 是行情日，a 是公告数组。
                // 原来这里判的是 old.has("v") —— 那是 K 线文件（T-69 加了成交量 v）的条件，
                // 抄到公告这里就成了恒假：公告文件里从来没有 v，于是每轮都重新联网取 14 只票的
                // 公告列表 + 前 3 条正文，实测 rows 段 10s 里有 9.4s 是这块（真机更久）。
                // 只有 err=1（上一轮取数失败）才允许重取，别把失败也缓存成"今天没有公告"。
                boolean errBefore = old.optInt("err", 0) == 1;
                if (qday.equals(old.optString("d", "")) && old.has("a")) {
                    // 取数失败的那份也别每轮重打：5 分钟内不再试，页面上它就是"取不到"，
                    // 比每分钟为 14 只票白跑一次 0.8s 划算。
                    if (!errBefore) return old;
                    if (System.currentTimeMillis() - old.optLong("ts", 0L) < 300000L) return old;
                }
            }
        } catch (Throwable ignore) { }
        try {
            java.util.List<String[]> ls = Data.annList(ctx, code, 3);
            JSONObject c = new JSONObject();
            c.put("d", qday);
            if (ls == null) {
                c.put("err", 1);           // 取数失败 ≠ 没有公告
                c.put("a", new JSONArray());
            } else {
                JSONArray a = new JSONArray();
                for (int i = 0; i < ls.size(); i++) {
                    String[] e = ls.get(i);
                    JSONObject x = new JSONObject();
                    x.put("day", e[0]);
                    x.put("t", e[1]);
                    if (e.length > 2 && e[2] != null && !e[2].isEmpty()) {
                        x.put("art", e[2]);
                        if (i < 3) {
                            String b = null;
                            try { b = Data.annBody(ctx, e[2]); } catch (Throwable ignore) { }
                            if (b != null && !b.trim().isEmpty()) {
                                b = b.trim();
                                if (b.length() > 1800) b = b.substring(0, 1800) + "…";
                                x.put("b", b);
                            }
                        }
                    }
                    a.put(x);
                }
                c.put("a", a);
            }
            if (!dir.exists()) dir.mkdirs();
            c.put("ts", System.currentTimeMillis());
            writeUtf8(f, c.toString());
            return c;
        } catch (Throwable e) {
            System.err.println("ANN " + code + " 失败: " + e);
            fail("公告 " + code);
            return old;
        }
    }

    /** 新浪 5 分钟线用的 symbol：跟手机端 Data.intraday 同一套前缀 */
    private static String sinaSym(String code) {
        if (code.startsWith("6")) return "sh" + code;
        if (Data.isBJ(code)) return "bj" + code;        // T-37：8/4 + 920
        if (code.startsWith("9")) return "sh" + code;   // 900 沪B
        return "sz" + code;
    }

    private static String httpGet(String url, String ref) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
        if (ref != null) c.setRequestProperty("Referer", ref);
        java.io.InputStream is = c.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int k;
        while ((k = is.read(b)) > 0) bo.write(b, 0, k);
        is.close();
        c.disconnect();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * 当日分时：新浪分钟线，取最后一天的全部 bar，顺带累计出均价（VWAP）。
     *
     * T-94 三处改动：
     * ① 粒度从 scale=5（48 根）升到 scale=1（240 根）——同一接口同一域名，只换参数；
     *    拿不到就退回 5 分钟，宁可粗也不要空着。
     * ② 补 o/h/l 三个数组和 o0（今开）：前端要画"今开/日高/日低"和十字光标读数，
     *    只靠收盘价算出来的是"最高收盘"，不是真最高。
     * ③ 当天缓存原来"同一天就永不重拉"——盘中十点打开详情看到的是九点半那一份。
     *    改成 10 分钟内复用，超过就重取；跨日一律重取。
     */
    private static JSONObject minuteOf(File base, String code, String qday) {
        if (code == null || code.isEmpty()) return null;
        File dir = new File(base, "minute");
        File f = new File(dir, code + ".json");
        JSONObject old = null;
        try {
            if (f.exists()) {
                old = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                long age = System.currentTimeMillis() - f.lastModified();
                if (qday.equals(old.optString("d", "")) && age < 10L * 60 * 1000) return old;
            }
        } catch (Throwable ignore) { }
        try {
            JSONObject c = minuteFetch(code, qday, 1, 300);
            if (c == null) c = minuteFetch(code, qday, 5, 60);
            if (c == null) return old;
            c.put("d", qday);          // 行情日（缓存失效用）
            if (!dir.exists()) dir.mkdirs();
            writeUtf8(f, c.toString());
            return c;
        } catch (Throwable e) {
            System.err.println("MIN " + code + " 失败: " + e);
            fail("分时 " + code);
            return old;
        }
    }

    /** 拉一次分钟线并折成 {day,t,p,o,h,l,v,av,o0}；拿不到返回 null（调用方决定要不要退回旧缓存） */
    private static JSONObject minuteFetch(String code, String qday, int scale, int datalen) {
        try {
            String u = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                    + sinaSym(code) + "&scale=" + scale + "&ma=no&datalen=" + datalen;
            JSONArray a = new JSONArray(httpGet(u, "https://finance.sina.com.cn/"));
            if (a.length() < 6) return null;
            JSONObject lastB = a.optJSONObject(a.length() - 1);
            if (lastB == null) return null;
            String d0 = lastB.optString("day", "");
            if (d0.length() < 10) return null;
            d0 = d0.substring(0, 10);
            JSONArray t = new JSONArray(), pp = new JSONArray(), oo = new JSONArray(),
                      hh = new JSONArray(), ll = new JSONArray(), vv = new JSONArray(), av = new JSONArray();
            double cumA = 0, cumV = 0, o0 = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String d = o.optString("day", "");
                if (!d.startsWith(d0)) continue;
                double cl = o.optDouble("close", 0), vol = o.optDouble("volume", 0), am = o.optDouble("amount", 0);
                double op = o.optDouble("open", 0), hi = o.optDouble("high", 0), lo = o.optDouble("low", 0);
                if (cl <= 0) continue;
                if (o0 <= 0 && op > 0) o0 = op;
                if (hi <= 0) hi = cl;
                if (lo <= 0) lo = cl;
                cumA += am; cumV += vol;
                t.put(d.length() >= 16 ? d.substring(11, 16) : d);
                pp.put(round2(cl));
                oo.put(round2(op > 0 ? op : cl));
                hh.put(round2(hi));
                ll.put(round2(lo));
                vv.put(Math.round(vol));
                av.put(round2(cumV > 0 ? cumA / cumV : cl));
            }
            if (pp.length() < 6) return null;
            JSONObject c = new JSONObject();
            c.put("day", d0);          // 这条分时属于哪一天
            c.put("t", t); c.put("p", pp); c.put("v", vv); c.put("av", av);
            c.put("o", oo); c.put("h", hh); c.put("l", ll);
            c.put("o0", round2(o0));
            c.put("sc", scale);        // 粒度：1=分钟，5=五分钟（前端只用来标注）
            return c;
        } catch (Throwable e) {
            System.err.println("MIN " + code + " scale=" + scale + " 失败: " + e);
            return null;
        }
    }

    private static JSONObject klineOf(File base, String code, String qday) { return klineOf(base, code, qday, 240); }

    /** scale: 240=日 60=60分 30=30分 1000=周（日线自己聚合，不多打一次接口） */
    private static JSONObject klineOf(File base, String code, String qday, int scale) {
        if (code == null || code.isEmpty()) return null;
        JSONObject old = null;
        try {
            File dir = new File(base, "kline");
            int want = scale == 240 ? 60 : (scale == 1000 ? 40 : 60);
            File f = new File(dir, code + (scale == 240 ? "" : "-" + scale) + ".json");
            if (f.exists()) {
                old = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                if (qday.equals(old.optString("d", ""))) return old;
            }
            JSONArray ks = scale == 1000 ? weekAgg(Data.bars(code, 240, 320), want)
                                         : Data.bars(code, scale, want);
            // 断网/接口挂：退回上一份缓存（前端会显示它的交易日期，不冒充今天）
            if (ks == null || ks.length() < 5) {
                if (old != null) { old.put("stale", 1); return old; }
                return null;
            }
            JSONArray t = new JSONArray(), oo = new JSONArray(), hh = new JSONArray(),
                      ll = new JSONArray(), cc = new JSONArray(), vv = new JSONArray();
            String last = "";
            for (int i = 0; i < ks.length(); i++) {
                JSONObject b = ks.optJSONObject(i);
                if (b == null) continue;
                String d = b.optString("day", "");
                double op = b.optDouble("open", 0), hi = b.optDouble("high", 0),
                       lo = b.optDouble("low", 0), cl = b.optDouble("close", 0);
                if (op <= 0 || cl <= 0 || hi <= 0 || lo <= 0) continue;
                if (scale == 240) t.put(d.length() >= 10 ? d.substring(5, 10) : d);
                else t.put(d.length() >= 16 ? d.substring(5, 16) : d);
                oo.put(round2(op)); hh.put(round2(hi)); ll.put(round2(lo)); cc.put(round2(cl));
                vv.put((long) b.optDouble("volume", 0));
                last = d;
            }
            if (cc.length() < 5) { if (old != null) { old.put("stale", 1); return old; } return null; }
            JSONObject c = new JSONObject();
            c.put("d", qday);
            c.put("last", last);
            c.put("t", t); c.put("o", oo); c.put("h", hh); c.put("l", ll); c.put("c", cc);
            c.put("v", vv);
            if (!dir.exists()) dir.mkdirs();
            writeUtf8(f, c.toString());
            return c;
        } catch (Throwable e) {
            System.err.println("KLINE " + code + " 失败: " + e);
            fail("K线 " + code);
            return old;
        }
    }

    /** JSON null 在 JSONObject 里是 JSONObject.NULL，不是 java null，opt() 判不出来 */
    private static boolean has(JSONObject o, String k) {
        return o != null && o.has(k) && !o.isNull(k);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** panel.json 全量 -> 前端要的最小视图 */
    /**
     * 数据新鲜度：判断"屏幕上这份数据是不是当前的"。
     * 三种情况最容易被误读：周末看（正常，但要说明）、盘中断了（危险，要红）、
     * 收盘后仍是上一交易日（最常见，节假日可忽略）。所以分级而不是一刀切。
     */
    /**
     * 本轮取数失败清单。契约里 feed.failed 一直写着"失败的代码列表"，但服务端从来只回空数组——
     * 也就是说断网时前端那句"失败 N 项"永远不会出现。这里真的记一下。
     *
     * 只记"整段没拿到"和"某只票某类数据没拿到"两类，上限 12 条：
     * 60 只票全失败时列 60 条没人看，退化成 "等 48 项" 反而更清楚。
     */
    static final java.util.List<String> FAILS = new java.util.concurrent.CopyOnWriteArrayList<>();
    static void fail(String tag) {
        if (tag == null || tag.isEmpty()) return;
        if (FAILS.contains(tag)) return;
        if (FAILS.size() >= 12) { FAILS.add("还有更多"); return; }
        FAILS.add(tag);
    }
    static void clearFails() { FAILS.clear(); }

    static JSONObject buildFeed(String qt, String mdate) {
        JSONObject o = new JSONObject();
        try {
            o.put("qt", qt);
            // 日期要说"这份数据的日期"，不是"今天跑的日子"，否则周末会写成当天
            String md = mdate == null ? "" : mdate;
            if (qt != null && qt.length() >= 8)
                md = qt.substring(0, 4) + "-" + qt.substring(4, 6) + "-" + qt.substring(6, 8);
            // 固定东八区：A 股的开盘/收盘永远是北京时间。用机器默认时区的话，
            // 云主机（UTC）或用户改过时区的机器上"现在几点"会整体偏掉，
            // 分级就会把周一凌晨说成"周末"——这个坑本轮真踩到过。
            LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
            LocalDateTime t = null;
            if (qt != null && qt.length() >= 12) {
                try {
                    t = LocalDateTime.parse(qt.substring(0, 12),
                            DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
                } catch (Throwable ignore) { }
            }
            long age = t == null ? -1 : Duration.between(t, now).toMinutes();
            o.put("age", age);
            DayOfWeek dw = now.getDayOfWeek();
            boolean weekend = dw == DayOfWeek.SATURDAY || dw == DayOfWeek.SUNDAY;
            boolean sameDay = t != null && t.toLocalDate().equals(now.toLocalDate());
            int hhmm = now.getHour() * 100 + now.getMinute();
            String level, msg;
            if (t == null) {
                level = "warn"; msg = "没有行情时间戳，数据源可能没连上";
            } else if (weekend) {
                level = "info"; msg = "非交易日（周末）· 显示 " + md + " 收盘";
            } else if (hhmm < 915) {
                level = "info"; msg = "未开盘 · 显示 " + md + " 收盘";
            } else if (hhmm <= 1510) {
                if (sameDay && age >= 0 && age <= 15) { level = "ok"; msg = "盘中 · " + age + " 分钟前"; }
                else { level = "warn"; msg = "盘中行情已 " + (age < 0 ? "取不到" : age + " 分钟未更新") + "，屏幕上不是最新价"; }
            } else {
                if (sameDay) { level = "ok"; msg = "今日收盘数据"; }
                else { level = "warn"; msg = "今天没取到行情，仍是 " + md + " 的数据（若今日休市可忽略）"; }
            }
            o.put("level", level);
            o.put("msg", msg);
        } catch (Throwable e) {
            o.put("level", "info"); o.put("msg", "");
        }
        return o;
    }

    /**
     * 判定层：一只票的全部「结论字段」，纯计算、不联网、不读本地状态。
     *
     * 界面（buildViewObj）和黄金样本（GoldenTest）共用这一份，避免出现两套口径。
     * 不含：分组 g（依赖本地股票池状态）、K 线/公告（显示用，依赖 IO）。
     *
     * 改动这里 = 改动判定结果，黄金样本会立刻报 FAIL。
     */
    static JSONObject verdictOf(JSONObject r) {
        JSONObject o = new JSONObject();
        for (String k : KEEP) {
            if (r.has(k) && !r.isNull(k)) o.put(k, r.get(k));
        }
        // 判定表里的胜率是 0.1% 单位（482 = 48.2%），统一转成 % 再给前端
        for (String k : new String[]{"t1w", "t2w", "t3w", "t4w"}) {
            if (o.has(k)) o.put(k, round1(o.optDouble(k) / 10.0));
        }
        JSONObject sx = sixOf(r);
        if (sx != null) o.put("six", sx);
        try {
            Diagnose dg = Diagnose.of(r);
            if (dg != null) {
                o.put("dv", dg.verdict == null ? "" : dg.verdict);
                o.put("dtx", fixDtx(dg.text, sx));
                o.put("dcls", dg.cls == null ? "" : dg.cls);
                o.put("dpos", dg.posName == null ? "" : dg.posName);
                if (dg.thin) o.put("dthin", 1);
            }
        } catch (Throwable ignore) { }
        return o;
    }

    private static JSONObject buildViewObj(File base, String json, long ms, JSONObject pick, Context ctx) {
        JSONObject src = new JSONObject(json);
        JSONObject out = new JSONObject();
        JSONObject mk = src.optJSONObject("market");
        String date = mk != null ? mk.optString("date", "") : "";
        // 行情时点（YYYYMMDD）——K 线缓存按它失效，周日跑不会把周五的线存成周日
        String qt = src.optString("quote_time", "");
        // 日期也听行情时点的：周末跑时 market.date 会被写成当天（12-06），
        // 而数据其实是 12-04 收盘，两者摆在一起就是"页面说 12-06、数据是 12-04"。
        if (qt.length() >= 8) date = qt.substring(0, 4) + "-" + qt.substring(4, 6) + "-" + qt.substring(6, 8);
        if (date.isEmpty()) date = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        String view_day = qt.length() >= 8 ? qt.substring(0, 8) : date.replace("-", "");

        out.put("date", date);
        String qtime = src.optString("quote_time", "");
        out.put("quote_time", qtime);
        JSONObject fd = buildFeed(qtime, date);
        JSONArray fa = new JSONArray();
        for (String t : FAILS) fa.put(t);
        fd.put("failed", fa);
        out.put("feed", fd);
        out.put("temp", src.optString("temp", ""));
        out.put("market", mk != null ? mk : new JSONObject());
        out.put("idx", src.optJSONArray("idx") != null ? src.optJSONArray("idx") : new JSONArray());

        long tr = System.currentTimeMillis();
        JSONArray rows = src.optJSONArray("rows");
        JSONArray slim = new JSONArray();
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                if (r == null) continue;
                long q0 = System.currentTimeMillis();
                JSONObject o = verdictOf(r);
                o.put("g", Store.group(ctx, r.optString("code", "")));
                T_VD += System.currentTimeMillis() - q0;
                String ccode = r.optString("code", "");
                long q1 = System.currentTimeMillis();
                JSONObject kl = klineOf(base, ccode, view_day);
                if (kl != null) o.put("k", kl);
                JSONObject kw = klineOf(base, ccode, view_day, 1000);
                if (kw != null) o.put("kw", kw);
                JSONObject k60 = klineOf(base, ccode, view_day, 60);
                if (k60 != null) o.put("k60", k60);
                JSONObject k30 = klineOf(base, ccode, view_day, 30);
                if (k30 != null) o.put("k30", k30);
                JSONObject kmn = minuteOf(base, ccode, view_day);
                if (kmn != null) o.put("kmin", kmn);
                T_KL += System.currentTimeMillis() - q1;
                long q2 = System.currentTimeMillis();
                JSONObject an = annOf(base, ctx, ccode, view_day);
                if (an != null) o.put("ann", an);
                T_AN += System.currentTimeMillis() - q2;
                slim.put(o);
            }
        }
        out.put("rows", slim);
        T_ROWS = System.currentTimeMillis() - tr;
        out.put("cost_ms", ms);
        if (pick != null) out.put("pick", slimPick(pick));
        // 候选先跑：板块行要读 cand.json 算"这个板块今天有几只进了候选"
        long tc = System.currentTimeMillis();
        JSONObject cd = buildCand(base, ctx, false);
        if (cd != null) out.put("cand", cd);
        T_CAND = System.currentTimeMillis() - tc;
        long tb = System.currentTimeMillis();
        JSONObject bd = buildBoards(base, ctx);
        if (bd != null) out.put("board", bd);
        T_BOARD = System.currentTimeMillis() - tb;
        long tm = System.currentTimeMillis();
        JSONObject mn = buildMoney(ctx);
        if (mn != null) out.put("money", mn);
        T_MONEY = System.currentTimeMillis() - tm;
        long tt = System.currentTimeMillis();
        JSONObject bt = buildBT(ctx);
        if (bt != null) out.put("bt", bt);
        T_BT = System.currentTimeMillis() - tt;
        return out;
    }


    /**
     * 今日候选（观察区）：走手机端同一条召回漏斗 Universe.pool ——
     * 800 只内置 π 候选 → 腾讯批量实时价 → 价格/涨幅/换手/成交额/量比 硬过滤 → 取头部 60。
     * 这一步只说明"雷达今天扫到什么"，不代表入选；入选要过闸门，是 pick 的事。
     * 拉一次 14 组 HTTP 约 3 秒，所以落 data/cand.json，30 分钟内复用。
     */
    /** 老缓存没有第 8 位行业，读到就补上并写回，省一次 3 秒的联网 */
    private static boolean candFill(JSONObject o, Context ctx) {
        JSONArray d = o.optJSONArray("d");
        if (d == null) return false;
        boolean ch = false;
        java.util.Map<String, String> m = bmap(ctx);
        for (int i = 0; i < d.length(); i++) {
            JSONArray x = d.optJSONArray(i);
            if (x == null) continue;
            if (x.length() >= 8) continue;
            x.put(m.getOrDefault(x.optString(0, ""), ""));
            ch = true;
        }
        return ch;
    }

    private static JSONObject buildCand(File base, Context ctx, boolean force) {
        File cf = new File(base, "cand.json");
        JSONObject cached = null;
        try {
            if (cf.exists()) cached = new JSONObject(new String(Files.readAllBytes(cf.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
        String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        if (!force && cached != null && today.equals(cached.optString("day", ""))) {
            long age = System.currentTimeMillis() - cached.optLong("ms", 0);
            if (age >= 0 && age < 30L * 60 * 1000) {
                if (candFill(cached, ctx)) {
                    try { writeUtf8(cf, cached.toString()); } catch (Throwable ignore) { }
                }
                return cached;
            }
        }
        try {
            java.util.List<String[]> list = CandBridge.pool(ctx);
            JSONArray d = new JSONArray();
            for (String[] r : list) {
                JSONArray x = new JSONArray();
                x.put(r[0]);
                x.put(r[1]);
                x.put(round2(Fmt.num(r[2])));
                x.put(round2(Fmt.num(r[3])));
                x.put(round2(Fmt.num(r[4])));
                x.put(round2(Fmt.num(r.length > 7 ? r[7] : "0") / 1e8));
                x.put(r.length > 6 ? r[6] : "");
                x.put(bmap(ctx).getOrDefault(r[0], ""));
                d.put(x);
            }
            JSONObject o = new JSONObject();
            o.put("day", today);
            o.put("ts", new SimpleDateFormat("HH:mm").format(new Date()));
            o.put("ms", System.currentTimeMillis());
            o.put("base", CandBridge.base());
            o.put("live", CandBridge.live());
            o.put("n", list.size());
            o.put("d", d);
            // B5（12-08）：漏斗第 2 段"为什么被刷掉"要能点开。这里只是把上游算好的
            // 明细抄一份进 cand.json；不重算、不改判定。
            o.put("drop", CandBridge.drop());
            o.put("cut", CandBridge.cut());
            o.put("cutList", CandBridge.cutList());
            try { writeUtf8(cf, o.toString()); } catch (Throwable ignore) { }
            System.out.println("CAND base=" + CandBridge.base() + " live=" + CandBridge.live() + " n=" + list.size());
            return o;
        } catch (Throwable t) {
            System.err.println("CAND 失败: " + t);
            fail("候选池");
            if (cached != null) { cached.put("stale", 1); return cached; }
            return null;
        }
    }

    /**
     * 回测工坊：手机端产线 track_full.json 压成的 assets/track_bt.json。
     * 只做展示与聚合，不重算、不改口径——caliber 原样带出去。
     */
    private static JSONObject buildBT(Context ctx) {
        try {
            java.io.InputStream is = ctx.getAssets().open("track_bt.json");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int k;
            while ((k = is.read(buf)) > 0) bo.write(buf, 0, k);
            is.close();
            JSONObject src = new JSONObject(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            JSONArray days = src.optJSONArray("days");
            if (days == null || days.length() == 0) return null;

            JSONObject o = new JSONObject();
            o.put("ts", src.optString("ts", ""));
            o.put("cal", src.optString("caliber", ""));
            o.put("from", src.optString("from", ""));
            o.put("to", src.optString("to", ""));
            o.put("n", src.optInt("n_days", days.length()));
            JSONObject all = src.optJSONObject("all");
            if (all != null) o.put("all", all);

            // 按年 / 按月聚合：只用 do（入选）的逐票 T+2，基准与合格池用当天均值再平均
            java.util.Map<String, java.util.List<Double>> yrDo = new java.util.LinkedHashMap<String, java.util.List<Double>>();
            java.util.Map<String, java.util.List<Double>> moDo = new java.util.LinkedHashMap<String, java.util.List<Double>>();
            java.util.Map<String, double[]> yrB = new java.util.LinkedHashMap<String, double[]>();
            java.util.Map<String, double[]> moB = new java.util.LinkedHashMap<String, double[]>();
            java.util.Map<String, Integer> yrPick = new java.util.LinkedHashMap<String, Integer>();
            java.util.Map<String, Integer> moPick = new java.util.LinkedHashMap<String, Integer>();

            JSONArray dl = new JSONArray();
            for (int i = 0; i < days.length(); i++) {
                JSONObject d = days.optJSONObject(i);
                if (d == null) continue;
                String day = d.optString("d", "");
                if (day.length() < 8) continue;
                String y = day.substring(0, 4), m = day.substring(0, 4) + "-" + day.substring(4, 6);

                JSONArray rs = d.optJSONArray("rows"), rr = new JSONArray();
                for (int j = 0; rs != null && j < rs.length(); j++) {
                    JSONObject r = rs.optJSONObject(j);
                    if (r == null) continue;
                    JSONArray a = new JSONArray();
                    a.put(r.optString("c", ""));
                    a.put(r.optString("n", ""));
                    a.put(r.optString("t", ""));
                    a.put(has(r, "p") ? (Object) round2(r.optDouble("p")) : JSONObject.NULL);
                    a.put(has(r, "t2") ? (Object) round2(r.optDouble("t2")) : JSONObject.NULL);
                    a.put(r.optString("s", ""));
                    rr.put(a);
                    if ("do".equals(r.optString("t")) && has(r, "t2")) {
                        double v = r.optDouble("t2");
                        yrDo.computeIfAbsent(y, z -> new java.util.ArrayList<Double>()).add(v);
                        moDo.computeIfAbsent(m, z -> new java.util.ArrayList<Double>()).add(v);
                    }
                }
                double b2 = has(d, "b2") ? d.optDouble("b2") : Double.NaN;
                if (!Double.isNaN(b2)) {
                    double[] ab = yrB.computeIfAbsent(y, z -> new double[2]);
                    ab[0] += b2; ab[1] += 1;
                    double[] mb = moB.computeIfAbsent(m, z -> new double[2]);
                    mb[0] += b2; mb[1] += 1;
                }
                int pk = d.optInt("pick", 0);
                yrPick.merge(y, pk, Integer::sum);
                moPick.merge(m, pk, Integer::sum);

                JSONObject row = new JSONObject();
                row.put("d", day);
                row.put("mk", d.optString("mkt", ""));
                row.put("pl", d.optInt("pool", 0));
                row.put("ql", d.optInt("qual", 0));
                row.put("pk", pk);
                if (has(d, "b2")) row.put("b2", round2(d.optDouble("b2")));
                if (has(d, "q2")) row.put("q2", round2(d.optDouble("q2")));
                JSONObject dp = d.optJSONObject("dp");
                if (dp != null && has(dp, "t2")) row.put("d2", round2(dp.optDouble("t2")));
                if (rr.length() > 0) row.put("r", rr);
                dl.put(row);
            }
            o.put("days", dl);

            JSONArray yr = new JSONArray();
            for (String y : yrDo.keySet()) {
                java.util.List<Double> l = yrDo.get(y);
                double s2 = 0; for (double v : l) s2 += v;
                double[] ab = yrB.getOrDefault(y, new double[]{0, 0});
                JSONObject q = new JSONObject();
                q.put("k", y);
                q.put("n", l.size());
                q.put("do2", round2(s2 / l.size()));
                q.put("pick", yrPick.getOrDefault(y, 0));
                if (ab[1] > 0) q.put("b2", round2(ab[0] / ab[1]));
                yr.put(q);
            }
            o.put("yr", yr);

            JSONArray mon = new JSONArray();
            for (String m : moDo.keySet()) {
                java.util.List<Double> l = moDo.get(m);
                double s2 = 0; for (double v : l) s2 += v;
                double[] mb = moB.getOrDefault(m, new double[]{0, 0});
                JSONObject q = new JSONObject();
                q.put("k", m);
                q.put("n", l.size());
                q.put("do2", round2(s2 / l.size()));
                if (mb[1] > 0) q.put("b2", round2(mb[0] / mb[1]));
                mon.put(q);
            }
            o.put("mon", mon);
            return o;
        } catch (Throwable t) {
            System.err.println("BT 失败: " + t);
            fail("回测统计");
            return null;
        }
    }
    // ===== 历史快照：一天一份 data/hist/<交易日>.json，同一天覆盖 =====
    private static final int HIST_KEEP_JS = 20;

    /** 先写 .tmp 再原子替换：断电/杀进程只会留个 .tmp，不会把正本写成半个文件 */
    private static void writeUtf8(File f, String s) throws Exception {
        File dir = f.getAbsoluteFile().getParentFile();
        File tmp = new File(dir, f.getName() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8")) {
            w.write(s); w.flush();
        }
        try {
            Files.move(tmp.toPath(), f.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable e) {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 追踪台账：入选的票往后走到底赚没赚。
     *
     * 不用手机端 PickTrack 的运行时报价——那套要求次日 09:31 在场记开盘价，PC 端做不到。
     * 这里用日线自己结算：入选日收盘 = 基准，次日开盘 = 买价，T+hold 收盘 = 卖价，扣 0.15% 双边。
     * 与手机端口径一致（它最终也是拿日线 barClose 算卖出），但不依赖"当天有没有开机"。
     */
    private static final Object TRK_LOCK = new Object();

    private static JSONObject trackUpdate(File base, JSONObject pick, String mkJson) {
        synchronized (TRK_LOCK) {
            try {
                File f = new File(base, "track.json");
                JSONObject db = new JSONObject();
                if (f.exists()) {
                    try {
                        db = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                    } catch (Throwable ignore) { }
                }
                JSONArray days = db.optJSONArray("days");
                if (days == null) days = new JSONArray();

                String qday = "";
                try {
                    JSONObject mk = new JSONObject(mkJson).optJSONObject("market");
                    String qt = mk != null ? mk.optString("quote_time", "") : "";
                    if (qt.length() >= 8) qday = qt.substring(0, 8);
                } catch (Throwable ignore) { }
                if (qday.isEmpty()) qday = new SimpleDateFormat("yyyyMMdd").format(new Date());

                // 一、当天入选落账（同一天只记一次；只跟达线的票，与手机端 PickTrack.addDay 一致）
                String day = pick == null ? "" : pick.optString("day", "");
                JSONArray pl = pick == null ? null : pick.optJSONArray("picks");
                if (day.length() >= 10 && pl != null && pl.length() > 0) {
                    boolean has = false;
                    for (int i = 0; i < days.length(); i++) {
                        JSONObject d = days.optJSONObject(i);
                        if (d != null && day.equals(d.optString("day"))) { has = true; break; }
                    }
                    if (!has) {
                        JSONArray ls = new JSONArray();
                        for (int i = 0; i < pl.length(); i++) {
                            JSONObject p = pl.optJSONObject(i);
                            if (p == null || p.optInt("ok", 0) != 1) continue;
                            JSONObject x = new JSONObject();
                            x.put("code", p.optString("code"));
                            x.put("name", p.optString("name"));
                            x.put("base", round2(p.optDouble("price", 0)));
                            x.put("hold", Math.max(1, p.optInt("hold", 1)));
                            x.put("net", round2(p.optDouble("net", 0)));
                            x.put("b", p.optInt("b", 0));
                            x.put("st", "待开盘");
                            ls.put(x);
                        }
                        if (ls.length() > 0) {
                            JSONObject d = new JSONObject();
                            d.put("day", day);
                            d.put("tac", pick.optString("tac_ver", ""));
                            d.put("list", ls);
                            days.put(d);
                        }
                    }
                }

                // 二、结算：只看最近 10 个交易日内的，更老的标"超期"不再请求
                String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
                int settled = 0, open = 0, bad = 0;
                for (int i = 0; i < days.length(); i++) {
                    JSONObject d = days.optJSONObject(i);
                    if (d == null) continue;
                    String dd = d.optString("day");
                    JSONArray ls = d.optJSONArray("list");
                    if (ls == null) continue;
                    long ageDays = daysBetween(dd, today);
                    for (int k = 0; k < ls.length(); k++) {
                        JSONObject x = ls.optJSONObject(k);
                        if (x == null) continue;
                        if (x.has("ret")) { settled++; continue; }
                        if (ageDays > 20) { x.put("st", "超期未结算"); bad++; continue; }
                        int hold = Math.max(1, x.optInt("hold", 1));
                        JSONObject kk = klineOf(base, x.optString("code"), qday);
                        if (kk == null || kk.optJSONArray("c") == null) { open++; continue; }
                        JSONArray t = kk.optJSONArray("t"), o = kk.optJSONArray("o"), c = kk.optJSONArray("c");
                        String key = dd.length() >= 10 ? dd.substring(5) : dd;
                        int at = -1;
                        for (int m = 0; m < t.length(); m++) if (key.equals(t.optString(m))) { at = m; break; }
                        if (at < 0) { open++; continue; }
                        if (at + 1 >= c.length()) { x.put("st", "待开盘"); open++; continue; }
                        double bo = o.optDouble(at + 1, 0);
                        if (bo <= 0) { open++; continue; }
                        x.put("bday", t.optString(at + 1));
                        x.put("open", round2(bo));
                        if (at + hold >= c.length()) {
                            x.put("st", "持有中 T+" + hold);
                            open++;
                            continue;
                        }
                        double ex = c.optDouble(at + hold, 0);
                        if (ex <= 0) { open++; continue; }
                        x.put("exit", round2(ex));
                        x.put("ret", round2((ex / bo - 1) * 100 - 0.15));
                        x.put("st", "已结算");
                        settled++;
                    }
                }

                // 三、统计 + 落盘
                double sum = 0; int win = 0, n = 0;
                for (int i = 0; i < days.length(); i++) {
                    JSONObject d = days.optJSONObject(i);
                    JSONArray ls = d == null ? null : d.optJSONArray("list");
                    for (int k = 0; ls != null && k < ls.length(); k++) {
                        JSONObject x = ls.optJSONObject(k);
                        if (x == null || !x.has("ret")) continue;
                        double r = x.optDouble("ret", 0);
                        sum += r; n++;
                        if (r > 0) win++;
                    }
                }
                db.put("days", days);
                db.put("ts", new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()));
                writeUtf8(f, db.toString());

                JSONObject out = new JSONObject();
                out.put("n", n);
                out.put("avg", n > 0 ? round2(sum / n) : 0);
                out.put("win", n > 0 ? round1(win * 100.0 / n) : 0);
                out.put("settled", settled);
                out.put("open", open);
                out.put("bad", bad);
                out.put("days", days);
                return out;
            } catch (Throwable e) {
                System.err.println("TRACK 失败: " + e);
                return null;
            }
        }
    }

    private static long daysBetween(String a, String b) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd");
            return Math.round((f.parse(b).getTime() - f.parse(a).getTime()) / 86400000.0);
        } catch (Throwable e) { return 0; }
    }

    /** 历史快照里的战法块：picks 只留展示字段（why/how 这些长文本一天几 KB，回看用不上） */
    private static JSONObject slimHistPick(JSONObject p) {
        try {
            JSONObject o = new JSONObject(p.toString());
            JSONArray pa = p.optJSONArray("picks"), out = new JSONArray();
            for (int i = 0; pa != null && i < pa.length(); i++) {
                JSONObject x = pa.optJSONObject(i);
                if (x == null) continue;
                JSONObject y = new JSONObject();
                String[] ks = {"code", "name", "price", "ch", "net", "q", "stop", "hold", "tac_name", "far", "ok"};
                for (String k : ks) if (x.has(k) && !x.isNull(k)) y.put(k, x.get(k));
                out.put(y);
            }
            o.put("picks", out);
            return o;
        } catch (Throwable e) { return p; }
    }

    private static void saveHist(File base, JSONObject view) {
        // 按"行情时点"归档，不按运行日期：周日跑出来的还是周五收盘，不能存成周日
        String day = view.optString("date", "");
        String qt = view.optString("quote_time", "");
        if (qt.length() >= 8) day = qt.substring(0, 4) + "-" + qt.substring(4, 6) + "-" + qt.substring(6, 8);
        if (day == null || day.length() < 8) return;
        try {
            File dir = new File(base, "hist");
            if (!dir.exists()) dir.mkdirs();
            JSONObject mk = view.optJSONObject("market");

            // 快照 = 顶栏 + 票卡 + 战法 + 板块前五 + 龙虎榜摘要，不含席位（那 2 万字节没必要天天存）
            JSONObject h = new JSONObject();
            h.put("date", day);
            h.put("ts", new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()));
            h.put("temp", view.optString("temp", ""));
            h.put("market", mk != null ? mk : new JSONObject());
            h.put("idx", view.optJSONArray("idx") != null ? view.optJSONArray("idx") : new JSONArray());
            h.put("rows", view.optJSONArray("rows") != null ? view.optJSONArray("rows") : new JSONArray());
            if (view.optJSONObject("pick") != null) h.put("pick", slimHistPick(view.optJSONObject("pick")));

            JSONObject bd = view.optJSONObject("board");
            if (bd != null) {
                JSONObject b2 = new JSONObject();
                b2.put("date", bd.optString("date", ""));
                b2.put("day", bd.optString("day", bd.optString("date", "")));
                b2.put("head", bd.optString("head", ""));
                b2.put("flowDay", bd.optString("flowDay", ""));
                JSONArray th = bd.optJSONArray("themes"), t2 = new JSONArray();
                for (int i = 0; th != null && i < 5 && i < th.length(); i++) t2.put(th.opt(i));
                b2.put("themes", t2);
                h.put("board", b2);
            }

            JSONObject mn = view.optJSONObject("money");
            if (mn != null) {
                JSONObject m2 = new JSONObject();
                m2.put("day", mn.optString("day", ""));
                m2.put("n", mn.optInt("n", 0));
                JSONArray ls = mn.optJSONArray("list"), l2 = new JSONArray();
                for (int i = 0; ls != null && i < ls.length(); i++) {
                    JSONObject o = ls.optJSONObject(i);
                    if (o == null) continue;
                    JSONObject q = new JSONObject();
                    for (String k : new String[]{"n", "chg", "net", "org", "north"}) if (o.has(k)) q.put(k, o.get(k));
                    l2.put(q);
                }
                m2.put("list", l2);
                h.put("money", m2);
            }

            writeUtf8(new File(dir, day + ".json"), h.toString());

            File idxf = new File(dir, "index.json");
            JSONArray old = idxf.exists()
                    ? new JSONArray(new String(Files.readAllBytes(idxf.toPath()), StandardCharsets.UTF_8))
                    : new JSONArray();
            JSONObject row = new JSONObject();
            row.put("d", day);
            row.put("ts", h.optString("ts"));
            row.put("temp", h.optString("temp"));
            row.put("up", mk != null ? mk.optInt("up") : 0);
            row.put("dn", mk != null ? mk.optInt("down") : 0);
            row.put("zt", mk != null ? mk.optInt("zt") : 0);
            row.put("dt", mk != null ? mk.optInt("dt") : 0);
            row.put("rn", h.optJSONArray("rows").length());
            row.put("pn", view.optJSONObject("pick") != null ? view.optJSONObject("pick").optInt("n_pick", -1) : -1);
            row.put("ps", view.optJSONObject("pick") != null ? view.optJSONObject("pick").optString("state", "") : "");

            java.util.List<JSONObject> ls = new java.util.ArrayList<>();
            ls.add(row);
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.optJSONObject(i);
                if (o != null && !day.equals(o.optString("d"))) ls.add(o);
            }
            ls.sort((a, b) -> b.optString("d").compareTo(a.optString("d")));
            JSONArray sorted = new JSONArray();
            for (int i = 0; i < ls.size() && i < 500; i++) sorted.put(ls.get(i));
            writeUtf8(idxf, sorted.toString());
            System.out.println("HIST " + day + " rows=" + h.optJSONArray("rows").length() + " 累计 " + sorted.length() + " 天");
        } catch (Throwable t) {
            System.err.println("HIST 失败: " + t);
        }
    }

    /** 内联最近 N 天快照 + 全量索引，file:// 下也能时间旅行（本地 fetch 会被 CORS 拦） */
    private static String histJs(File base) {
        try {
            File dir = new File(base, "hist");
            File idxf = new File(dir, "index.json");
            if (!idxf.exists()) return "{\"map\":{},\"idx\":[]}";
            JSONArray idx = new JSONArray(new String(Files.readAllBytes(idxf.toPath()), StandardCharsets.UTF_8));
            JSONObject map = new JSONObject();
            for (int i = 0, n = 0; i < idx.length() && n < HIST_KEEP_JS; i++) {
                JSONObject o = idx.optJSONObject(i);
                if (o == null) continue;
                String d = o.optString("d", "");
                File f = new File(dir, d + ".json");
                if (d.isEmpty() || !f.exists()) continue;
                map.put(d, new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
                n++;
            }
            JSONObject o = new JSONObject();
            o.put("map", map);
            o.put("idx", idx);
            return o.toString().replace("</", "<\\/");
        } catch (Throwable t) {
            System.err.println("HIST js 失败: " + t);
            return "{\"map\":{},\"idx\":[]}";
        }
    }
}
