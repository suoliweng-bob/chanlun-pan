package com.doubao.chanlun;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * 数据热更新：装完 APK 后也能换成新算出来的表。
 *
 * 8.38.0 起取数走公网：assets/cdn_map.json 内置「逻辑文件名 -> 公网完整 URL」，
 * 手机在 4G/外网直接拉，不依赖电脑开机或同一局域网。设置里的旧电脑地址（wr_url）
 * 仅作备用，不再是必需。
 *
 * 表来源优先级：本机缓存（上次拉成功的那份） > APK 内置表。
 * 拉不到、格式不对、版本相同都不动现有表，不影响原有逻辑。
 */
public class WrSync {

    public static final String K_URL = "wr_url";
    public static final String K_LIVE = "wr_live";            // 6% 阈值（zigzag）那份判定表
    public static final String K_LIVES = "wr_live_strict";    // 8.18.0 标准缠论笔那份，与上面互不影响
    public static final String K_TRY = "wr_try";
    /** 9.1.2：上次成功刷新的自然日（yyyyMMdd）。样本每天收盘后每票多一笔，跨日必须重拉一次 */
    public static final String K_DAY = "wr_try_day";
    /** 9.3.2：表（判定/净期望/画像/分桶/闸门/战法）统一的新鲜度 TTL —— 日更表，6 小时足够 */
    static final long TTL_MS = 6L * 3600 * 1000;
    public static final String K_PROF = "prof_live";
    public static final String K_PROFT = "prof_try";
    public static final String K_PICK = "pick_live";
    public static final String K_PICKT = "pick_try";
    public static final String K_MODEL = ModelPick.K_LIVE;      // 8.19.0 模型线（第二意见，不参与判定）
    public static final String K_PICKS = "pick_strict_live";   // 8.10.0 严格笔那套名单，与上面互不影响
    public static final String K_BUCKET = "bucket_live";        // 8.32.0 分桶超额表（zigzag）
    public static final String K_BUCKETS = "bucket_strict_live"; // 8.32.0 分桶超额表（strict）
    public static final String K_REGIME = "regime_live";        // 8.32.0 弱市闸门（两口径共用）
    public static final String K_PROFZ = "profiles_live";       // 8.34.0 个股画像（zigzag）
    public static final String K_PROFS = "profiles_strict_live"; // 8.34.0 个股画像（strict）
    public static final String K_MAX = "maxexp_live";           // 8.46.9 三口径展示表（净中值/踩雷率/四天上限）
    /** 12-10：六张展示类表（板块热/板块净额/席位/龙虎榜/多日资金/主题链）的本机缓存键。
     *  以前这几张只读包内 APK，装一次包就冻结在打包那天——包是 11:13 打的、产线 20:04 才翻牌，
     *  结果首页上闸门写着 12-09、下面板块热度还停在 12-08。改成走指针后与判定表同一节奏。 */
    public static final String K_TBL = "tbl_live_";             // 表全文，键名 = K_TBL + 文件名
    public static final String K_TBLMD5 = "tbl_md5_";           // 上次落地时的指纹，键名同上
    /** 9.2.5：连续失败次数与最后一次失败时间——弱网下按 5/15/30 分钟退避，别每切一页打一轮 */
    public static final String K_FAILN = "wr_fail_n";
    public static final String K_FAILTS = "wr_fail_ts";
    /** 11.18.3：上一轮是否被预算截断（有表记 (skip)）。置 1 时允许 10 分钟后当日补拉一轮，
     *  那一轮预算放宽到 220 秒；全落地（没有 skip）就清 0。 */
    public static final String K_REDO = "wr_redo";
    /** 9.2.5：本机缓存的「文件名 -> URL」映射。指针表拉到后就落这里，优先级高于 APK 内置表 */
    public static final String K_CDNMAP = "cdnmap_live";
    /**
     * 12-11：水位＝本机已确认的最高数据日（指针顶层 asof）。
     * ghfast / gh-proxy 对分支引用有 CDN 缓存，raw 一断就会端出旧版指针；包内表更旧，
     * 是打包那天的。低于水位的东西一律不许落盘覆盖——否则页面"拉表成功"但数据退回昨天。
     */
    public static final String K_WM = "wr_wm_asof";
    /** 本轮是否出现过"指针读得通但旧于水位"（拒绝覆盖，不是网络失败） */
    static volatile boolean STALE_MIRROR = false;
    /** 本轮有多少张回落到包内旧表时被拦下（本机表继续用） */
    static volatile int STALE_HIT = 0;
    /** 9.2.5：映射指针地址（一份同构的 cdn_map JSON）。留空＝不启用，行为与旧版完全一致 */
    public static final String K_PTRURL = "cdnmap_url";
    /**
     * 9.2.5：内置的指针地址。配好一个「地址永久不变」的托管点（latest.json）后填这里，
     * 以后换表只覆盖那份文件，不必再重打包 APK。pref 里有值则优先用 pref（便于临时改）。
     */
    static final String PTR_URL_DEFAULT =
            "https://raw.githubusercontent.com/suoliweng-bob/chanlun-ptr/main/ptr/latest.json";
    /**
     * 11.16.8：手机走移动网络时 raw.githubusercontent.com 常被拦（能连 CDN、连不到 raw），
     * 指针一失败就退回旧的 CDN 短链，拉回来的是上一批表，被新指纹判成「不符」——
     * 表现就是「落地 3/16 · 不符」这种半新半旧的状态。这里按顺序再试两个只读镜像，
     * 第一个能拿到 JSON 的就用它（拼表地址时用命中的那个前缀，不是写死的 raw）。
     */
    static final String[] PTR_URL_MIRRORS = {
            "https://ghfast.top/https://raw.githubusercontent.com/suoliweng-bob/chanlun-ptr/main/ptr/latest.json",
            "https://gh-proxy.com/https://raw.githubusercontent.com/suoliweng-bob/chanlun-ptr/main/ptr/latest.json"
    };
    /** 11.16.8：本轮有多少张是「指针没地址、用包内内置表兜底」的，回执里单独交代 */
    static volatile int ASSET_HIT = 0;
    /**
     * 11.16.9：指针三个地址全都没通，就认为「这一轮到不了远端」，后续 13 张直接走包内表，
     * 不再逐张等 8～12 秒超时——否则 13 张串行要 150 秒以上，100 秒预算一用完，
     * 排在后面的名单/分桶/闸门全被记成 skip，页面就停在上一两天的旧名单上。
     */
    static volatile boolean REMOTE_DEAD = false;
    /** 9.2.5：同一进程内只允许一轮在跑，避免切页时并发起多个线程把 CDN 打满 */
    static volatile boolean RUNNING = false;

    /** 11.18.3：界面用它在点击前判断「上一轮还在跑」，避免点击被 mutex 静默吞掉 */
    public static boolean isRunning() {
        return RUNNING;
    }
    /** 9.2.5：本轮起始时间。线程异常退出没来得及复位时，3 分钟后自动解除，不会永久卡死刷新 */
    static volatile long RUN_TS = 0L;

    /** 10.7.39：上一轮拉表的结果回执（成功落地几张 + 名单有没有换）。
     *  以前拉完只说「当前表 xxx」，失败与「服务端本来就这份」在界面上没法区分，等于静默 */
    public static volatile String LAST = "";

    /** 11.18.4：表代数。每轮有表落地 +1，落地 0 张不加。
     *  页面用它判断「屏幕上这份是不是已经过期」——比逐张比日期省事，也不怕哪天表结构变了。 */
    public static volatile long STAMP = 0;

    /** 11.18.4：正在前台那一页注册的「表落了，重画」。onResume 挂、onPause 摘，
     *  所以后台/被压住的页面不会被无端重建。 */
    static volatile Runnable ON_LAND = null;

    public static void watchLand(Runnable r) { ON_LAND = r; }

    public static void unwatchLand(Runnable r) { if (ON_LAND == r) ON_LAND = null; }

    /** 10.7.41：一键拉表的张数（不含战法表两张——它们走战法页「检查更新」，另行交代口径） */
    /** 12-10：16 张核心（判定/净期望/画像/股性/名单×2/模型/展示/台账×2/分桶×2/闸门）
     *  + 7 张展示类（板块热/板块净额/席位/龙虎榜/多日资金/主题链/逐票资金 stockflow）
     *  + 2 张强势观察榜（pullback 回踩承接 / shouyin 首阴回调）
     *  + 1 张强榜 T+1 三档对照（strong_overlay，早盘/午盘/收盘快照）
     *  + 1 张强榜逐日走妖对比（strong_daily，跨批关联与走妖分层）
     *  + 1 张盘中派生（intraday，在册轨迹 + 触板/放量/破位事件流）= 27 张 */
    static final int PULL_TOTAL = 27;

    /** 11.18.6：拉表心跳落盘。手机端没有常驻线程，"后台是否还在拉"只能靠这条记录回答：
     *  上次拉完的时刻 + 结果 + 是否拿到新表。重启后也读得到，不用等这一轮跑完才有数。 */
    public static final String K_HB = "wr_hb_at", K_HBMSG = "wr_hb_msg", K_HBOK = "wr_hb_ok";

    /** 10.7.41：上一轮失败明细（表名+原因码），供设置页「完整性」段显示；重启后从 pref 读回 */
    public static volatile String LAST_FAIL = "";
    public static final String K_LASTFAIL = "last_fail_detail";

    /** 10.7.41：指纹清单。DIGEST=包内那份；DIGEST_MEM=指针带来的（优先） */
    static org.json.JSONObject DIGEST = null, DIGEST_MEM = null;
    public static final String K_DIGEST = "cdnmap_digest";

    /** 取某张表的指纹规格：指针带来的优先，其次包内清单；都没有返回 null（降级为仅结构校验） */
    static org.json.JSONObject specOf(Context c, String name) {
        if (DIGEST_MEM != null) {
            org.json.JSONObject v = DIGEST_MEM.optJSONObject(name);
            if (v != null) return v;
        }
        if (DIGEST == null) DIGEST = Digest.load(c);
        if (DIGEST == null) return null;
        org.json.JSONObject files = DIGEST.optJSONObject("files");
        return files == null ? null : files.optJSONObject(name);
    }

    /** 11.16.8：内置表专用指纹——只认包内 tbl_digest，不认指针带来的（两者可能不是同一批）。 */
    static org.json.JSONObject specAsset(Context c, String name) {
        if (DIGEST == null) DIGEST = Digest.load(c);
        if (DIGEST == null) return null;
        org.json.JSONObject f2 = DIGEST.optJSONObject("files");
        return f2 == null ? null : f2.optJSONObject(name);
    }

    /**
     * 10.7.41：拉一张表并校验，四关全过才返回文本；任何一关不过返回 null 且不动任何缓存。
     * 这是本轮唯一的取表入口——此前 12 处「非空就 putString」是「拉回来是半截/错误页也照存」的根因。
     */
    static String fetch(Context c, String name, String url, String[] why) {
        why[0] = "";
        if (REMOTE_DEAD) return assetFallback(c, name, "ptr-fail", why);
        if (url == null || url.trim().isEmpty()) {
            // 11.16.8：指针没给地址（或指针拉失败已被清空）时，不再静默留空，
            // 直接回落到包内同一批表——它们是同一批产线产物、指纹自洽，
            // 界面看到的是「停在发版日」的完整表，而不是半新半旧的混排。
            return assetFallback(c, name, "nourl", why);
        }
        org.json.JSONObject spec = specOf(c, name);
        if (spec == null) why[1] = "nospec";
        long size = spec == null ? 0 : spec.optLong("bytes", 0);
        boolean big = size >= 1024L * 1024L;
        byte[] b;
        try {
            // 11.16.5：同指针那处，弱网下 4 秒连不上就等于这张表没有
            b = Data.httpRaw(url.trim(), big ? 8000 : 6000, big ? 25000 : 12000);
        } catch (Throwable t) {
            return assetFallback(c, name, "http", why);
        }
        String bad = Digest.check(name, b, spec);
        if (!bad.isEmpty()) return assetFallback(c, name, bad, why);
        try {
            return new String(b, "UTF-8").trim();
        } catch (Throwable t) {
            why[0] = "charset";
            return null;
        }
    }

    /** 11.16.8：任一失败路径（无地址 / 连不上 / 内容不符 / 编码坏）都回落到包内同表。
     *  内置也没有才算真失败，why 记原始原因，回执里仍看得见「哪张是靠内置顶上的」。 */
    static String assetFallback(Context c, String name, String why0, String[] why) {
        // 12-11：包内表是打包那天的，可能比本机已经拉到的旧（水位更高）。
        // 这种情况绝不许用它落盘覆盖——页面上"拉表成功"却退回昨天，比报错更难查。
        // 只当这张这次没拿到，本机缓存继续用，原因记 asset-old，回执里单独计数。
        String bd = bakedDate(c);
        String wm = wmOf(c);
        if (!bd.isEmpty() && !wm.isEmpty() && bd.compareTo(wm) < 0) {
            why[0] = "asset-old";
            STALE_HIT++;
            return null;
        }
        String a = assetTxt(c, name);
        if (a != null && a.trim().length() > 1) {
            byte[] ab;
            try { ab = a.getBytes("UTF-8"); } catch (Throwable t) { ab = null; }
            String ba = ab == null ? "charset" : Digest.check(name, ab, specAsset(c, name));
            if (ba.isEmpty()) { why[0] = "asset"; ASSET_HIT++; return a.trim(); }
        }
        why[0] = why0;
        return null;
    }

    /** 表名去掉 .json 后缀，回执里省字数 */
    static String shortName(String n) {
        if (n == null) return "";
        return n.endsWith(".json") ? n.substring(0, n.length() - 5) : n;
    }

    /** 失败明细拼成一行：a(md5)、b(empty) */
    static String joinBad(java.util.List<String> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) b.append("、");
            b.append(l.get(i));
        }
        return b.toString();
    }

    /** 整轮预算：常规 140 秒；上一轮有表被截断时的补拉轮放宽到 220 秒，
     *  让画像(2.8MB×2)/净期望(1.9MB×2)/台账(15.9MB)这些大件有机会落地。
     *  11.18.3：核心三张（名单/闸门/分桶，合计 49KB）不受这个预算约束，单独先拉。 */
    static volatile long BUDGET_MS = 140000L;

    static boolean timeLeft(long t0) {
        return System.currentTimeMillis() - t0 < BUDGET_MS;
    }

    /** 8.18.0：两份判定表在内存里的副本，切口径时直接换，不用再等网络 */
    static String LIVE_Z = null, LIVE_S = null;

    /** 8.32.1：两份分桶表在内存里的副本（key 与上面的判定表同源，切口径直接换） */
    static String BUCKET_Z = null, BUCKET_S = null;

    /** 8.32.1：读 APK 内置表（assets 下那几份 json）。读不到返回 null，不影响任何既有逻辑。 */
    static String assetTxt(Context c, String name) {
        if (c == null || name == null || name.isEmpty()) return null;
        java.io.InputStream in = null;
        try {
            in = c.getAssets().open(name);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            String s = new String(bo.toByteArray(), "UTF-8");
            return s.trim().isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignore) { }
        }
    }

    /**
     * 12-10：展示类表的统一入口——本机拉下来的那份优先，没有才读包内。
     * 只负责「给哪一份文本」，解析仍在各表自己的类里，所以不涉及任何表结构改动。
     */
    public static String assetText(Context c, String name) {
        if (c == null || name == null || name.isEmpty()) return null;
        String t = Store.prefs(c).getString(K_TBL + name, "");
        if (t != null && t.trim().length() > 1) return t.trim();
        return assetTxt(c, name);
    }

    /** 12-10：这份表现在是「远端拉到的」还是「包内兜底」，页面表头标来源用 */
    public static String srcOf(Context c, String name) {
        String t = c == null ? "" : Store.prefs(c).getString(K_TBL + name, "");
        return (t == null || t.trim().isEmpty()) ? "包内兜底" : "远端";
    }

    /** 12-10：指针里的 md5 与上次落地时记的一致就不必再下一遍（PC 侧「同版 N 张」用的就是这个判据） */
    static boolean md5Same(Context c, String name) {
        org.json.JSONObject spec = specOf(c, name);
        if (spec == null) return false;
        String md5 = spec.optString("md5", "");
        if (md5.length() != 32) return false;
        return md5.equals(Store.prefs(c).getString(K_TBLMD5 + name, ""));
    }

    /** 8.38.0：公网映射（assets/cdn_map.json），逻辑文件名 -> 公网完整 URL。
     *  取代旧的「局域网电脑目录 + 文件名」，手机在 4G/外网也能直接拉，不依赖电脑开机。 */
    static org.json.JSONObject CDN_MAP = null;

    /** 9.2.5：失败退避 5 / 15 / 30 分钟封顶。成功一轮立刻清零。 */
    static long failBackoff(int n) {
        if (n <= 1) return 5L * 60 * 1000;
        if (n == 2) return 15L * 60 * 1000;
        return 30L * 60 * 1000;
    }

    static void loadCdnMap(Context c) {
        if (CDN_MAP != null) return;
        // 10.7.39：优先级改成「配了指针才用本机缓存，没配指针一律以 APK 内置为准」。
        // 原先是缓存无条件优先：每次发版重新上传的表换了新短链，而手机里那份旧映射一直压在上面，
        // 拉表拉回来的永远是上一批发版对应的旧表 —— 界面看上去「拉了但没更新」，其实是拉对了地址、地址是旧的。
        // 指针（latest.json）是故意配的远程改表通道，配了才让缓存压过内置。
        String pu = Store.prefs(c).getString(K_PTRURL, "");
        boolean usePtr = pu != null && !pu.trim().isEmpty();
        if (usePtr) {
            String live = Store.prefs(c).getString(K_CDNMAP, null);
            if (live != null && live.length() > 20) {
                try { CDN_MAP = new org.json.JSONObject(live); return; } catch (Throwable ignore) { }
            }
        }
        // 10.7.41：指针带来的指纹优先（换表不发版时也能校验）
        String dgp = Store.prefs(c).getString(K_DIGEST, "");
        if (dgp != null && dgp.trim().length() > 10) {
            try { DIGEST_MEM = new org.json.JSONObject(dgp); } catch (Throwable ignore) { }
        }
        String s = assetTxt(c, "cdn_map.json");
        if (s != null) {
            try {
                CDN_MAP = new org.json.JSONObject(s);
                // 包内这份同步写回缓存：以后断网/指针失效时兜底用的也是当前这批短链
                if (!usePtr) {
                    String old = Store.prefs(c).getString(K_CDNMAP, null);
                    if (old == null || !old.equals(s)) Store.prefs(c).edit().putString(K_CDNMAP, s).apply();
                }
                return;
            } catch (Throwable t) { CDN_MAP = null; }
        }
        String live2 = Store.prefs(c).getString(K_CDNMAP, null);
        if (live2 != null && live2.length() > 20) {
            try { CDN_MAP = new org.json.JSONObject(live2); } catch (Throwable ignore) { }
        }
    }

    /**
     * 9.2.5：拉一次指针表。两种格式都认：
     *   ① 扁平映射 {"pick.json":"https://…"}（与 assets/cdn_map.json 同构）
     *   ② 带元信息 {"gen_time":…,"tables":{"pick.json":{"url":…,"md5":…}}}（产线 gen_latest.py 产物）
     * 存下来的一律压平成 ①，loadCdnMap 只认一种形状。
     */
    static boolean pullPointer(Context c) {
        String pref = Store.prefs(c).getString(K_PTRURL, "");
        java.util.ArrayList<String> cand = new java.util.ArrayList<String>();
        if (pref != null && !pref.trim().isEmpty()) cand.add(pref.trim());
        if (PTR_URL_DEFAULT != null && !PTR_URL_DEFAULT.trim().isEmpty()
                && !cand.contains(PTR_URL_DEFAULT.trim())) cand.add(PTR_URL_DEFAULT.trim());
        for (int i = 0; i < PTR_URL_MIRRORS.length; i++) {
            String m = PTR_URL_MIRRORS[i];
            if (m != null && !m.trim().isEmpty() && !cand.contains(m.trim())) cand.add(m.trim());
        }
        for (int i = 0; i < cand.size(); i++) {
            if (pullOne(c, cand.get(i))) return true;
        }
        return false;
    }

    /** 11.16.8：对单个候选地址拉一次指针；成功即写缓存并返回 true（拼表地址用这个命中前缀）。 */
    static boolean pullOne(Context c, String pu) {
        if (pu == null || pu.trim().isEmpty()) return false;
        pu = pu.trim();
        try {
            // 11.16.5：手机走移动网络，4 秒连接超时会把「能拿到」变成「拿不到」
            String t = Data.http(pu.trim(), null, "UTF-8", 8000, 12000);
            if (t == null || t.trim().length() < 20) return false;
            org.json.JSONObject j = new org.json.JSONObject(t.trim());
            // 12-11 硬闸门：这个源给的指针旧于本机水位就不采纳，继续试下一个源。
            // 镜像（ghfast/gh-proxy）会缓存分支旧版，以前"第一个能返回 JSON 的就用"，
            // raw 一断就把映射换成旧 URL、再按旧指纹校验通过，整包表静默退回昨天。
            String as = j.optString("asof", "").trim();
            String wm = wmOf(c);
            if (!wm.isEmpty() && as.matches("\\d{8}") && as.compareTo(wm) < 0) {
                STALE_MIRROR = true;
                return false;
            }
            org.json.JSONObject map = j.optJSONObject("tables");
            if (map == null) map = j;
            org.json.JSONObject flat = new org.json.JSONObject();
            // 10.7.41：压平时原来把 md5 丢了，指针链一配，完整性校验就整轮失效。
            // 现在 md5/bytes 另存一份（K_DIGEST），地址仍压平成老格式，loadCdnMap 不用改。
            org.json.JSONObject dg = new org.json.JSONObject();
            java.util.Iterator<String> it = map.keys();
            while (it.hasNext()) {
                String k = it.next();
                org.json.JSONObject v = map.optJSONObject(k);
                String u = v == null ? map.optString(k, "") : v.optString("url", "");
                u = (u == null) ? "" : u.trim();
                // 11.16.5：指针里的表名是相对名（仓库布局 ptr/<表名>.json）。以前原样存进映射，
                // cdnUrl() 回 "board.json"，httpRaw 只会抛异常，而 fetch 把异常 catch 掉记 why=http，
                // 表现成「指针配了、状态显示已配置、页面还是旧表」——最难查的那种。
                // 口径与 PC 端 PtrPull.resolve() 的 http 分支一致：按指针自身目录拼绝对地址。
                if (!u.isEmpty() && u.indexOf("://") < 0) {
                    String base = pu.trim();
                    int sl = base.lastIndexOf('/');
                    base = (sl > 8) ? base.substring(0, sl + 1) : base + "/";
                    u = base + u;
                }
                if (!u.isEmpty()) flat.put(k, u);
                if (v != null && !v.optString("md5", "").trim().isEmpty()) {
                    org.json.JSONObject one = new org.json.JSONObject();
                    one.put("md5", v.optString("md5", "").trim());
                    one.put("bytes", v.optLong("bytes", 0));
                    dg.put(k, one);
                }
            }
            if (flat.length() == 0) return false;
            Store.prefs(c).edit().putString(K_CDNMAP, flat.toString()).apply();
            if (dg.length() > 0) {
                Store.prefs(c).edit().putString(K_DIGEST, dg.toString()).apply();
                DIGEST_MEM = dg;
            }
            CDN_MAP = flat;
            bumpWm(c, as);
            return true;
        } catch (Throwable ignore) { return false; }
    }

    /**
     * P1-11：数据源状态一句话。远程指针配没配、连续失败几次、最近什么时候失败。
     * 以前这些只记在 pref 里、没有人看——失败表现就是页面「--」，和「真的没有」分不开。
     */
    static String statTxt(Context c) {
        String pu = Store.prefs(c).getString(K_PTRURL, "");
        if (pu == null || pu.trim().isEmpty()) pu = PTR_URL_DEFAULT;
        boolean online = pu != null && !pu.trim().isEmpty();
        int fn = Store.prefs(c).getInt(K_FAILN, 0);
        long ft = Store.prefs(c).getLong(K_FAILTS, 0L);
        String day = Store.prefs(c).getString(K_DAY, "");
        StringBuilder b = new StringBuilder();
        b.append(online ? "远程表 已配置指针" : "远程表 未配置（只用内置表，换表要重新打包）");
        if (day != null && !day.trim().isEmpty()) b.append(" ｜ 上次拉表成功 ").append(day.trim());
        if (fn > 0) {
            b.append(" ｜ 连续失败 ").append(fn).append(" 次");
            if (ft > 0) {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
                b.append("（最近 ").append(f.format(new java.util.Date(ft))).append("）");
            }
        }
        if (fn >= 3) b.append(" ｜ 数据源异常，页面数字可能不是最新");
        return b.toString();
    }

    /** 连续失败 ≥3 次：说明页用告警色 */
    static boolean srcBad(Context c) {
        return Store.prefs(c).getInt(K_FAILN, 0) >= 3;
    }

    /** 12-11：本机水位（yyyyMMdd），没拉成功过就是空 */
    static String wmOf(Context c) {
        String s = Store.prefs(c).getString(K_WM, "");
        return (s != null && s.matches("\\d{8}")) ? s : "";
    }

    /** 水位只准前进：同 asof 二次修数（21:30 定稿班）不算前进，但表级 md5 仍会照常落地 */
    static void bumpWm(Context c, String as) {
        if (as == null || !as.matches("\\d{8}")) return;
        String cur = wmOf(c);
        if (cur.isEmpty() || as.compareTo(cur) > 0)
            Store.prefs(c).edit().putString(K_WM, as).apply();
    }

    /** 包内兜底表的日期：assets/snapshot_date.txt。读不到返回空（老包可能没有这张）。 */
    static String bakedDate(Context c) {
        String s = assetTxt(c, "snapshot_date.txt");
        if (s == null) return "";
        s = s.trim();
        return s.matches("\\d{8}") ? s : "";
    }

    /** 按逻辑文件名查公网完整 URL；映射缺失/未加载返回空串 */
    static String cdnUrl(Context c, String fn) {
        loadCdnMap(c);
        if (CDN_MAP == null) return "";
        return CDN_MAP.optString(fn, "");
    }

    /** 8.32.1：把指定口径的分桶表灌进容器。内存副本为空就不动，容器保持原样。 */
    static void useBucketMem(int d) {
        String s = (d == 1) ? BUCKET_S : BUCKET_Z;
        if (s == null || s.trim().isEmpty()) return;
        Data.applyBucket(s);
    }

    /** 8.32.1：载入某口径的分桶表 = 本机缓存（优先） > APK 内置。成功返回 true。
     *  以前只有网络这一条路：手机没连电脑那个 WiFi 时 BUCKET_OK 恒为 false，详情页整行不出现。 */
    static boolean loadBucket(Context c, int d) {
        String s = Store.prefs(c).getString(d == 1 ? K_BUCKETS : K_BUCKET, null);
        if (s == null || s.trim().isEmpty()) s = assetTxt(c, Data.biFileFor(d, "bucket_alpha"));
        if (d == 1) BUCKET_S = s; else BUCKET_Z = s;
        if (s == null || s.trim().isEmpty()) return false;
        return Data.applyBucket(s.trim());
    }

    /** 8.32.1：载入弱市闸门 = 本机缓存（优先） > APK 内置。表缺失时闸门默认放行。 */
    static boolean loadRegime(Context c) {
        String s = Store.prefs(c).getString(K_REGIME, null);
        if (s == null || s.trim().isEmpty()) s = assetTxt(c, "regime.json");
        if (s == null || s.trim().isEmpty()) return false;
        return Data.applyRegime(s.trim());
    }

    /** 8.34.0：载入某口径的个股画像 = 本机缓存（优先） > APK 内置。760KB 级，只在第一次用到时解析。 */
    static boolean loadProf(Context c, int d) {
        if (Prof.ok(d)) return true;
        String s = Store.prefs(c).getString(d == 1 ? K_PROFS : K_PROFZ, null);
        if (s == null || s.trim().isEmpty()) s = assetTxt(c, Data.profFileFor(d));
        if (s == null || s.trim().isEmpty()) return false;
        return Data.applyProf(d, s.trim());
    }

    /** 8.18.0：把指定口径的判定表灌进容器。没有这份就不动，容器里的数仍标记为原来那套口径。 */
    static void useWr(int d) {
        String s = (d == 1) ? LIVE_S : LIVE_Z;
        if (s == null || s.trim().isEmpty()) return;
        Data.applyWr(s);
    }

    /** 判定表缓存 key：与文件清单同源，改 wrFileFor 一处即可 */
    static String wrKey(int d) { return d == 1 ? K_LIVES : K_LIVE; }

    /** 8.46.2：统一取表 = 本机缓存（优先） > APK 内置快照。两处都没有返回 null。
     *  与 loadBucket/loadRegime/loadProf 同一套语义，只是这三张早就有内置兜底，
     *  而名单/判定表/模型线/股性表一直只读缓存——首装、清缓存、断网时是空的。 */
    static String tbl(Context c, String key, String asset) {
        String s = Store.prefs(c).getString(key, null);
        if (s == null || s.trim().isEmpty()) s = assetTxt(c, asset);
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }

    /** 8.46.2：包里那份快照的表日期（assets/snapshot_date.txt，打包时由产线写入）。
     *  老包没有这个文件，返回空串，界面按「未知」显示。 */
    static String snapshotDate(Context c) {
        String s = assetTxt(c, "snapshot_date.txt");
        return s == null ? "" : s.trim();
    }

    /** 本机缓存套上去：进页面前调用，保证用的是最新一份 */
    public static void applyCache(Context c) {
        Data.syncBi(c);   // 8.11.0：先把口径对齐，再灌数据，否则会把另一套的名单灌进主容器
        Data.syncWin(c);  // 9.0.0：样本窗口也先对齐，避免首帧按全样本算完再跳档
        // 9.1.0：按票的六档净期望（约 0.54MB/口径），本机缓存优先、包里那份兜底。
        // 同一口径只解析一次，之后各页面直接读内存。
        StockNet.ensure(c);
        // 8.18.0：判定表按口径取那一份，不许拿另一套顶
        // 8.46.2：读不到缓存时退到包里那份，不再空着
        LIVE_Z = tbl(c, K_LIVE, "wr_zigzag.json");
        LIVE_S = tbl(c, K_LIVES, "wr_strict.json");
        useWr(Data.BID);
        // 9.0.6：画像（2.9MB）不在这里解析——主线程解析会拖慢每个页面 onCreate。
        // 改由详情页第一次要画画像时后台 loadProf：本机缓存优先，没有再用安装包内置那份。
        String p = tbl(c, K_PROF, "prof.txt");
        if (p != null) Data.applyProf(p);
        String k = tbl(c, K_PICK, "pick.json");
        if (k != null) {
            Data.applyPick(k);
            Data.noteSidePick(0, k);   // 8.17.0：另存一份对照，供详情页看「另一套怎么判」
        }
        // 8.10.0：严格笔那套，缺文件就当没有，不影响上面
        // 8.19.0：模型线，缺文件就空着，界面自动不画
        String mb = tbl(c, K_MODEL, "model_pick.json");
        if (mb != null) ModelPick.apply(mb);
        String ks = tbl(c, K_PICKS, "pick_strict.json");
        if (ks != null) {
            Data.applyPickStrict(ks);
            Data.noteSidePick(1, ks);
        }
        // 8.32.1：分桶表两口径都备好（本机缓存优先，没有就用 APK 内置），再按当前口径灌进容器
        loadBucket(c, 0);
        loadBucket(c, 1);
        useBucketMem(Data.BID);
        // 8.32.1：弱市闸门（两口径共用同一份），同样缓存优先、内置兜底
        loadRegime(c);
        // 8.46.9：三口径展示表，只喂展示，不参与判定；缺表就不显示那三行
        String mxs = tbl(c, K_MAX, "maxexp.json");
        if (mxs != null) Data.applyMaxExp(mxs);
    }

    /** 8.38.0：股性表公网地址（prof.txt，留空即不拉） */
    public static String profUrl(Context c) { return cdnUrl(c, "prof.txt"); }

    /** 8.38.0：战法名单公网地址（pick.json） */
    public static String pickUrl(Context c) { return cdnUrl(c, "pick.json"); }

    /** 8.38.0：严格笔名单公网地址（pick_strict.json） */
    public static String strictUrl(Context c) { return cdnUrl(c, "pick_strict.json"); }

    /** 名单追踪：6% 阈值读 track.json，严格笔读 track_strict.json（8.12.0 两套台账物理隔离） */
    public static String trackUrl(Context c) { return trackUrlOf(c, Data.BID); }

    /** 8.38.0：指定口径的台账公网地址。后台刷新一次拉两份，不靠当前 BID 决定 */
    public static String trackUrlOf(Context c, int d) {
        return cdnUrl(c, Data.biFileFor(d, "track"));
    }

    /** 台账缓存 key：与页面里的 K() 同源，改后缀规则只改 Data.biFileFor 一处 */
    static String trackKey(int d) { return Data.biFileFor(d, "track").replace('.', '_'); }

    /** 8.38.0：判定表公网地址，按口径走 Data.wrFileFor 对照表（wr_zigzag/wr_strict.json） */
    public static String wrUrlOf(Context c, int d) { return cdnUrl(c, Data.wrFileFor(d)); }

    /** 8.46.9：三口径展示表公网地址（maxexp.json，两口径共用） */
    public static String maxexpUrl(Context c) { return cdnUrl(c, "maxexp.json"); }

    /** 8.38.0：弱市闸门公网地址（regime.json，两口径共用） */
    public static String regimeUrl(Context c) { return cdnUrl(c, "regime.json"); }

    /** 8.38.0：个股画像公网地址，按口径分两份（profiles_zigzag/profiles_strict.json） */
    public static String profUrlOf(Context c, int d) { return cdnUrl(c, Data.profFileFor(d)); }

    /** 9.1.0：按票六档净期望公网地址，按口径分两份（stock_net_zigzag/stock_net_strict.json） */
    public static String stockNetUrlOf(Context c, int d) { return cdnUrl(c, StockNet.fileOf(d)); }

    /** 8.38.0：分桶超额表公网地址，按口径走 biFileFor（bucket_alpha/_strict.json） */
    public static String bucketUrlOf(Context c, int d) {
        return cdnUrl(c, Data.biFileFor(d, "bucket_alpha"));
    }

    /** 8.38.0：模型线公网地址。产线文件名为 model_pick.json（旧链路写的 model.json 已弃用） */
    public static String modelUrl(Context c) { return cdnUrl(c, "model_pick.json"); }

    /** 8.38.0：战法表公网地址，按口径走 tactics.json / tactics_strict.json */
    public static String tacUrl(Context c) {
        return cdnUrl(c, Data.BID == 1 ? "tactics_strict.json" : "tactics.json");
    }

    public static String url(Context c) {
        String u = Store.prefs(c).getString(K_URL, "");
        return u == null ? "" : u.trim();
    }

    public static void setUrl(Context c, String u) {
        Store.prefs(c).edit().putString(K_URL, u == null ? "" : u.trim()).apply();
    }

    /**
     * 后台拉一次表（8.38.0 起走公网 cdn_map，不依赖局域网地址）。成功后写缓存并回调
     * （主线程），失败静默、沿用旧表。同一进程内 6 小时内不重复拉，除非 force。
     */
    public static void refresh(final Context c, final boolean force, final Runnable done) {
        long last = Store.prefs(c).getLong(K_TRY, 0L);
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
        String lastDay = Store.prefs(c).getString(K_DAY, "");
        // 9.1.2：按票净期望表的样本每天收盘后每只票多一笔 → 跨自然日必须重拉一次，
        // 不能被 6 小时节流拖到第二天。同一天内仍按 6 小时节流，避免每次切页都打网络。
        boolean newDay = !today.equals(lastDay);
        long now = System.currentTimeMillis();
        // 9.3.2：统一「表什么时候该重拉」——三档锚点，其余一律走 TTL：
        //   ① 跨自然日：必拉（产线每天重算）
        //   ② 23:30 之后、且今天还没在 23:30 后拉过：必拉
        //   ③ 同一天其余时间：6 小时 TTL（表是日更，切页不该反复打网络）
        if (!force && !newDay) {
            java.util.Calendar c0 = java.util.Calendar.getInstance();
            int hm = c0.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c0.get(java.util.Calendar.MINUTE);
            // 12-10：20:40 之后今日还没在 20:40 后拉过 → 必拉。
            // 产线 19:59–20:04 才翻 snapshot、20:30 那班才把当日表推到固定地址；
            // 没有这个锚点，手机要白等到 23:30 那一轮才拿到当天的板块/席位。
            if (hm >= 20 * 60 + 40) {
                c0.set(java.util.Calendar.HOUR_OF_DAY, 20);
                c0.set(java.util.Calendar.MINUTE, 40);
                c0.set(java.util.Calendar.SECOND, 0);
                c0.set(java.util.Calendar.MILLISECOND, 0);
                if (last < c0.getTimeInMillis()) newDay = true;
            }
            if (hm >= 23 * 60 + 30) {
                c0.set(java.util.Calendar.HOUR_OF_DAY, 23);
                c0.set(java.util.Calendar.MINUTE, 30);
                c0.set(java.util.Calendar.SECOND, 0);
                c0.set(java.util.Calendar.MILLISECOND, 0);
                if (last < c0.getTimeInMillis()) newDay = true;
            }
        }
        if (!force && !newDay && now - last < TTL_MS) {
            // 11.18.3：上一轮有表被预算截断（skip）时，10 分钟后允许当日补拉一轮，
            // 不必苦等 6 小时 TTL——弱网下让「剩下那几张」自己续上，而不是卡到明天。
            boolean redo = Store.prefs(c).getInt(K_REDO, 0) == 1;
            if (!(redo && now - last > 10L * 60 * 1000)) return;
        }
        // 9.2.5：失败退避 + 单轮互斥
        int failn = Store.prefs(c).getInt(K_FAILN, 0);
        long failts = Store.prefs(c).getLong(K_FAILTS, 0L);
        if (!force && failn > 0 && now - failts < failBackoff(failn)) return;
        if (RUNNING && now - RUN_TS < 3L * 60 * 1000) return;
        RUNNING = true;
        RUN_TS = now;
        // 11.18.3：补拉轮放宽预算，让画像/台账这些大件有机会落地；常规轮 140 秒
        BUDGET_MS = (Store.prefs(c).getInt(K_REDO, 0) == 1) ? 220000L : 140000L;
        /** 10.7.41：本轮落地张数（16 张口径，不再是「4 张核心表」） */
        final int[] okc = {0};
        final int[] samec = {0};                  // 12-10：指纹没变、免下载的张数（「只拉变动的」）
        final boolean[] pickOk = {false};         // 名单（pick）有没有真的换掉
        final java.util.ArrayList<String> fails = new java.util.ArrayList<String>();
        final java.util.ArrayList<String> nospec = new java.util.ArrayList<String>();
        final long t0 = System.currentTimeMillis();
        Store.prefs(c).edit().putLong(K_TRY, now).apply();
        new Thread(new Runnable() {
            @Override public void run() {
                // 9.2.5：先把映射指针拉一遍（没配就是空转）。必须在取各表地址之前。
                // 11.16.8：三个候选（自定义 / raw / 两个镜像）都没拉到，就不再拿上次缓存的
                // 旧短链去拉表——旧短链给的是上一批表，会被新指纹判成「不符」，
                // 形成「一半新一半旧」又说不清的状态。清掉映射与指纹，让 fetch 回落到包内表。
                ASSET_HIT = 0;
                REMOTE_DEAD = false;
                STALE_MIRROR = false;
                STALE_HIT = 0;
                boolean ptrOk = pullPointer(c);
                if (!ptrOk) {
                    if (STALE_MIRROR) {
                        // 12-11：指针读得通、但都比本机水位旧（镜像缓存）——保留本机映射与指纹，
                        // 本轮继续用本机表。以前这里清映射走包内表，等于整包退回打包那天。
                        REMOTE_DEAD = false;
                    } else {
                        CDN_MAP = new org.json.JSONObject();
                        DIGEST_MEM = null;
                        Store.prefs(c).edit().remove(K_CDNMAP).remove(K_DIGEST).apply();
                        // 11.16.9：指针都拉不到，这一轮不必再逐张试远端（每张要等 8～12 秒）
                        REMOTE_DEAD = true;
                    }
                }
                // 10.7.41：口径快照。拉表途中用户在别的页切口径时，只写缓存不即时 apply，
                // 交给 recreate()/applyCache() 统一灌，避免「一半新口径、一半旧口径」混排。
                final int bid0 = Data.BID;
                String[] wy = {"", ""};
                String nm;

                // 11.18.3（12-10）：核心三张先拉。名单/闸门/分桶决定首屏「今天做什么」，
                // 三张合计约 49KB，几十毫秒就能落地。此前它们排在净期望(1.9MB×2)+画像(2.8MB×2)
                // 之后，弱网下一轮预算在前面那几张大的上就耗尽，这三张全被 (skip) 跳过，
                // 界面于是出现「判定已到当天、名单/闸门/分桶还停在昨天」的半同步态。
                // 这一小节对这三张不设整轮预算，保证点一下拉表先拿到结论。
                boolean corePick = false, coreRegime = false, coreBucket = false;
                {
                    wy[0] = ""; wy[1] = "";
                    String kb = fetch(c, "pick.json", pickUrl(c), wy);
                    if (kb == null) { fails.add("名单(" + wy[0] + ")"); }
                    else if (Data.applyPick(kb) == null) { fails.add("名单(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add("名单");
                        Store.prefs(c).edit().putString(K_PICK, kb).apply();
                        Data.noteSidePick(0, kb);
                        pickOk[0] = true; okc[0]++; corePick = true;
                    }
                }
                {
                    wy[0] = ""; wy[1] = "";
                    String rg = fetch(c, "regime.json", regimeUrl(c), wy);
                    if (rg == null) { fails.add("闸门(" + wy[0] + ")"); }
                    else if (!Data.applyRegime(rg)) { fails.add("闸门(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add("闸门");
                        Store.prefs(c).edit().putString(K_REGIME, rg).apply();
                        okc[0]++; coreRegime = true;
                    }
                }
                {
                    wy[0] = ""; wy[1] = "";
                    String bkf = Data.biFileFor(bid0, "bucket_alpha");
                    String bn = shortName(bkf);
                    String bj = fetch(c, bkf, bucketUrlOf(c, bid0), wy);
                    if (bj == null) { fails.add(bn + "(" + wy[0] + ")"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(bn);
                        Store.prefs(c).edit().putString(bid0 == 1 ? K_BUCKETS : K_BUCKET, bj).apply();
                        if (bid0 == 1) BUCKET_S = bj; else BUCKET_Z = bj;
                        Data.applyBucket(bj);
                        okc[0]++; coreBucket = true;
                    }
                }

                // 11.18.4（12-10）：展示类七张跟在核心三张后面拉。
                // 原位置在第 ⑨ 段，前面要过掉 判定(102KB)+净期望(3.8MB)+画像(5.6MB)+股性，
                // 弱网下一轮预算在这里就耗光，七张整批 (skip) —— 用户看到的就是
                // 「闸门/名单/分桶已是今天，板块热度还写截至 12-09，资金观察也停在昨天」。
                // 七张合计 253KB，紧接核心三张只多几百毫秒，换掉整批长期落后的风险。
                String[] dispN = {"boardhot.json", "boardflow.json", "seats.json",
                        "lhb.json", "lhb5.json", "chain.json", "stockflow.json",
                        "pullback.json", "shouyin.json", "strong_overlay.json",
                        "strong_daily.json", "intraday.json", "cyb_next.json", "low_next.json"};
                boolean[] dispDone = new boolean[dispN.length];
                for (int i = 0; i < dispN.length; i++) {
                    nm = dispN[i];
                    String dn = cdnUrl(c, nm);
                    if (dn == null || dn.trim().isEmpty()) { fails.add(shortName(nm) + "(nourl)"); continue; }
                    if (md5Same(c, nm)) { samec[0]++; okc[0]++; dispDone[i] = true; continue; }
                    wy[0] = ""; wy[1] = "";
                    String db = fetch(c, nm, dn, wy);
                    if (db == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    org.json.JSONObject dsp = specOf(c, nm);
                    Store.prefs(c).edit()
                            .putString(K_TBL + nm, db)
                            .putString(K_TBLMD5 + nm, dsp == null ? "" : dsp.optString("md5", ""))
                            .apply();
                    if ("boardhot.json".equals(nm) || "chain.json".equals(nm)) { BoardHot.ok = false; BoardHot.load(c); }
                    if ("boardflow.json".equals(nm)) { BoardFlow.ok = false; BoardFlow.load(c); }
                    if ("seats.json".equals(nm)) { Seat.ok = false; Seat.load(c); }
                    if ("lhb.json".equals(nm)) { Lhb.ok = false; Lhb.load(c); }
                    if ("lhb5.json".equals(nm)) { Money.ok = false; Money.load(c); }
                    if ("stockflow.json".equals(nm)) { StockFlow.ok = false; StockFlow.load(c); }
                    if ("pullback.json".equals(nm) || "shouyin.json".equals(nm) || "strong_overlay.json".equals(nm) || "strong_daily.json".equals(nm) || "intraday.json".equals(nm) || "cyb_next.json".equals(nm) || "low_next.json".equals(nm)) { Strong.load(c); }
                    okc[0]++; dispDone[i] = true;
                }

                // ① 判定表两份（各写各的缓存，只有当前口径那份生效）
                for (int d = 0; d < 2; d++) {
                    nm = d == 1 ? "wr_strict.json" : "wr_zigzag.json";
                    String wu = wrUrlOf(c, d);
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    wy[0] = ""; wy[1] = "";
                    String wb = fetch(c, nm, wu, wy);
                    if (wb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    if (d == 1) LIVE_S = wb; else LIVE_Z = wb;
                    Store.prefs(c).edit().putString(wrKey(d), wb).apply();
                    if (d == bid0) Data.applyWr(wb);
                    okc[0]++;
                }

                // ② 按票六档净期望两份
                for (int d = 0; d < 2; d++) {
                    nm = StockNet.fileOf(d);
                    String nu = stockNetUrlOf(c, d);
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    wy[0] = ""; wy[1] = "";
                    String nb = fetch(c, nm, nu, wy);
                    if (nb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    Store.prefs(c).edit().putString(d == 1 ? StockNet.K_S : StockNet.K_Z, nb).apply();
                    if (d == bid0) StockNet.apply(nb, d);
                    okc[0]++;
                }

                // ③ 个股画像两份（最重的表，排在判定表之后：先把「今天能不能做」的判断落地）
                for (int d = 0; d < 2; d++) {
                    nm = Data.profFileFor(d);
                    String qu = profUrlOf(c, d);
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    wy[0] = ""; wy[1] = "";
                    String qb = fetch(c, nm, qu, wy);
                    if (qb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    Store.prefs(c).edit().putString(d == 1 ? K_PROFS : K_PROFZ, qb).apply();
                    if (d == bid0) Data.applyProf(d, qb);
                    okc[0]++;
                }

                // ④ 股性表（非 JSON，第 4 关跳过解析）
                nm = "prof.txt";
                if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String pb = fetch(c, nm, profUrl(c), wy);
                    if (pb == null) { fails.add(nm + "(" + wy[0] + ")"); }
                    else if (Data.applyProf(pb) <= 0) { fails.add(nm + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(nm);
                        Store.prefs(c).edit().putString(K_PROF, pb).apply();
                        okc[0]++;
                    }
                }

                // ⑤ 战法名单（当日可做票）——11.18.3 起已在最前面优先拉过，这里只兜没落成的情况
                nm = "pick.json";
                if (corePick) { /* 前置小节已落地，跳过重复下载 */ }
                else if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String kb = fetch(c, nm, pickUrl(c), wy);
                    if (kb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); }
                    else if (Data.applyPick(kb) == null) { fails.add(shortName(nm) + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                        Store.prefs(c).edit().putString(K_PICK, kb).apply();
                        Data.noteSidePick(0, kb);   // 对照副本，与主容器无关
                        pickOk[0] = true;
                        okc[0]++;
                    }
                }

                // ⑥ 严格笔名单
                nm = "pick_strict.json";
                if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String sb = fetch(c, nm, strictUrl(c), wy);
                    if (sb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); }
                    else if (Data.applyPickStrict(sb) == null) { fails.add(shortName(nm) + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                        Store.prefs(c).edit().putString(K_PICKS, sb).apply();
                        Data.noteSidePick(1, sb);
                        okc[0]++;
                    }
                }

                // ⑦ 模型线（第二意见，不参与判定）
                nm = "model_pick.json";
                if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String mj = fetch(c, nm, modelUrl(c), wy);
                    if (mj == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); }
                    else if (!ModelPick.apply(mj)) { fails.add(shortName(nm) + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                        Store.prefs(c).edit().putString(K_MODEL, mj).apply();
                        okc[0]++;
                    }
                }

                // ⑧ 三口径展示表
                nm = "maxexp.json";
                if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String xb = fetch(c, nm, maxexpUrl(c), wy);
                    if (xb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); }
                    else if (!Data.applyMaxExp(xb)) { fails.add(shortName(nm) + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                        Store.prefs(c).edit().putString(K_MAX, xb).apply();
                        okc[0]++;
                    }
                }

                // ⑨ 展示类七张——11.18.4 起已在最前面紧跟核心三张拉过，这里只兜「那一轮没落成」的残项
                for (int i = 0; i < dispN.length; i++) {
                    if (dispDone[i]) continue;
                    nm = dispN[i];
                    String dn = cdnUrl(c, nm);
                    if (dn == null || dn.trim().isEmpty()) { fails.add(shortName(nm) + "(nourl)"); continue; }
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    if (md5Same(c, nm)) { samec[0]++; okc[0]++; continue; }
                    wy[0] = ""; wy[1] = "";
                    String db = fetch(c, nm, dn, wy);
                    if (db == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    org.json.JSONObject dsp = specOf(c, nm);
                    Store.prefs(c).edit()
                            .putString(K_TBL + nm, db)
                            .putString(K_TBLMD5 + nm, dsp == null ? "" : dsp.optString("md5", ""))
                            .apply();
                    // 解析各自在自己类里，这里只是把「这份文本」塞进去重算一次；不动任何表结构
                    if ("boardhot.json".equals(nm) || "chain.json".equals(nm)) { BoardHot.ok = false; BoardHot.load(c); }
                    if ("boardflow.json".equals(nm)) { BoardFlow.ok = false; BoardFlow.load(c); }
                    if ("seats.json".equals(nm)) { Seat.ok = false; Seat.load(c); }
                    if ("lhb.json".equals(nm)) { Lhb.ok = false; Lhb.load(c); }
                    if ("lhb5.json".equals(nm)) { Money.ok = false; Money.load(c); }
                    if ("stockflow.json".equals(nm)) { StockFlow.ok = false; StockFlow.load(c); }
                    if ("pullback.json".equals(nm) || "shouyin.json".equals(nm) || "strong_overlay.json".equals(nm) || "strong_daily.json".equals(nm) || "intraday.json".equals(nm) || "cyb_next.json".equals(nm) || "low_next.json".equals(nm)) { Strong.load(c); }
                    okc[0]++;
                }

                // ⑩ 台账两份（大表，独立失败互不影响）
                for (int d = 0; d < 2; d++) {
                    nm = Data.biFileFor(d, "track");
                    String tu = trackUrlOf(c, d);
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    wy[0] = ""; wy[1] = "";
                    String tb = fetch(c, nm, tu, wy);
                    if (tb == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    Store.prefs(c).edit().putString(trackKey(d), tb).apply();
                    okc[0]++;
                }

                // ⑪ 分桶表两份——当前口径那份已在最前面优先拉过，这里只补另一口径
                for (int d = 0; d < 2; d++) {
                    nm = Data.biFileFor(d, "bucket_alpha");
                    String bu = bucketUrlOf(c, d);
                    if (d == bid0 && coreBucket) { continue; }
                    if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); continue; }
                    wy[0] = ""; wy[1] = "";
                    String bj = fetch(c, nm, bu, wy);
                    if (bj == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); continue; }
                    if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                    Store.prefs(c).edit().putString(d == 1 ? K_BUCKETS : K_BUCKET, bj).apply();
                    if (d == 1) BUCKET_S = bj; else BUCKET_Z = bj;
                    if (d == bid0) Data.applyBucket(bj);
                    okc[0]++;
                }

                // ⑫ 弱市闸门（一份，两口径共用）——11.18.3 起已在最前面优先拉过
                nm = "regime.json";
                if (coreRegime) { /* 前置小节已落地，跳过重复下载 */ }
                else if (!timeLeft(t0)) { fails.add(shortName(nm) + "(skip)"); }
                else {
                    wy[0] = ""; wy[1] = "";
                    String rg = fetch(c, nm, regimeUrl(c), wy);
                    if (rg == null) { fails.add(shortName(nm) + "(" + wy[0] + ")"); }
                    else if (!Data.applyRegime(rg)) { fails.add(shortName(nm) + "(apply)"); }
                    else {
                        if ("nospec".equals(wy[1])) nospec.add(shortName(nm));
                        Store.prefs(c).edit().putString(K_REGIME, rg).apply();
                        okc[0]++;
                    }
                }

                // 9.2.5：整轮跑完再判成败。有落地就记「今天已拉」并清失败计数；
                // 一张都没落地才记失败并退避——绝不把失败写成「今天已拉」，那会让旧值卡一整天。
                if (okc[0] > 0) {
                    Store.prefs(c).edit().putString(K_DAY, today).putInt(K_FAILN, 0).apply();
                } else {
                    Store.prefs(c).edit().putInt(K_FAILN, failn + 1)
                            .putLong(K_FAILTS, System.currentTimeMillis()).apply();
                }
                // 11.18.3：把「被预算截断」与「真失败」分开记账。截断记 K_REDO，10 分钟后
                // 自动补拉一轮（预算放宽到 220 秒）；真失败仍走 5/15/30 分钟退避。
                int skipN = 0;
                StringBuilder skipNames = new StringBuilder();
                for (int i = 0; i < fails.size(); i++) {
                    String f = fails.get(i);
                    if (!f.endsWith("(skip)")) continue;
                    skipN++;
                    if (skipNames.length() > 0) skipNames.append("、");
                    skipNames.append(f.substring(0, f.length() - 6));
                }
                Store.prefs(c).edit().putInt(K_REDO, skipN > 0 ? 1 : 0).apply();
                // 10.7.41：回执改 16 张口径 + 逐张失败原因。以前只数 4 张，「4/4」读着像全好了
                // 11.16.8：产线本来就不产 profiles_strict / track 两份，这几项永远 nourl，
                // 留在分母里等于让「满额」永远达不成；这里按「有地址或有内置表的张数」算分母。
                int realTotal = PULL_TOTAL;
                for (int i = 0; i < fails.size(); i++) {
                    if (fails.get(i).endsWith("(nourl)")) realTotal--;
                }
                StringBuilder lb = new StringBuilder();
                lb.append("落地 ").append(okc[0]).append("/").append(realTotal);
                if (samec[0] > 0) lb.append(" · 同版 ").append(samec[0]);
                if (ASSET_HIT > 0) lb.append(" · 内置兜底 ").append(ASSET_HIT).append(" 张");
                if (REMOTE_DEAD) lb.append(" · 指针未通");
                // 12-11：这两种不是"失败"，是"拒绝退回旧版"，必须让用户看得见
                if (!ptrOk && STALE_MIRROR) lb.append(" · 指针滞后已拒绝（本机 ").append(wmOf(c)).append("）");
                if (STALE_HIT > 0) lb.append(" · 包内旧表拦下 ").append(STALE_HIT).append(" 张");
                if (okc[0] == realTotal) {
                    if (nospec.isEmpty()) lb.append(" · 指纹全对");
                    else lb.append(" · 无指纹 ").append(nospec.size()).append("：").append(joinBad(nospec));
                } else if (okc[0] == 0) {
                    lb.append(" · 全部取数失败，沿用旧表");
                    if (!fails.isEmpty()) lb.append("：").append(joinBad(fails));
                } else {
                    lb.append(" · 不符 ").append(fails.size()).append("：").append(joinBad(fails)).append(" · 旧表仍在用");
                    if (!nospec.isEmpty()) lb.append(" · 未校验 ").append(nospec.size()).append("：").append(joinBad(nospec));
                }
                lb.append(pickOk[0] ? " · 名单已换" : " · 名单没换");
                if (skipN > 0) {
                    lb.append(" · 超时跳过 ").append(skipN).append(" 张：").append(skipNames);
                    lb.append("（10 分钟后自动补一轮）");
                }
                // 11.18.3：核心三张的落地情况单独点名——首屏结论就是这三张，不再埋在一串张数里
                lb.append(" · 结论 ").append(corePick ? "名单✓" : "名单✗")
                        .append(coreRegime ? "闸门✓" : "闸门✗")
                        .append(coreBucket ? "分桶✓" : "分桶✗");
                LAST = lb.toString();
                Store.prefs(c).edit().putLong(K_HB, System.currentTimeMillis())
                        .putString(K_HBMSG, LAST).putBoolean(K_HBOK, okc[0] > 0).apply();
                LAST_FAIL = fails.isEmpty() ? "" : joinBad(fails);
                Store.prefs(c).edit().putString(K_LASTFAIL, LAST_FAIL).apply();
                RUNNING = false;
                // 11.18.4：先把手上的表代数提一格，再叫前台页重画——顺序反了页面会拿旧代数判定「没变」。
                if (okc[0] > 0) {
                    STAMP++;
                    final Runnable hk = ON_LAND;
                    if (hk != null) new Handler(Looper.getMainLooper()).post(hk);
                }
                if (done != null) {
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { done.run(); }
                    });
                }
            }
        }, "wr-sync").start();
    }

    /** 10.7.41：包内（或指针）指纹清单的版本串，界面用它交代「按哪一批指纹校验的」 */
    public static String digestVer(Context c) {
        org.json.JSONObject spec = specOf(c, "__none__");   // 仅触发一次加载
        if (DIGEST == null) DIGEST = Digest.load(c);
        return DIGEST == null ? "" : DIGEST.optString("ver", "");
    }

    /**
     * 11.18.6：后台拉表一行。手机端没有常驻循环，所以只说事实：上次拉完的时刻、结果、拿没拿到新表；
     * 超过 6 小时没拉过才加一句"建议点此拉取"——不按固定节拍报"已停"，那会把"手机闲着"误报成故障。
     * 从未拉过返回空串，不占版面。
     */
    public static String hbLine(Context c) {
        if (RUNNING) return "正在拉表…";
        android.content.SharedPreferences p = Store.prefs(c);
        long at = p.getLong(K_HB, 0L);
        if (at <= 0) return "";
        boolean ok = p.getBoolean(K_HBOK, false);
        long age = System.currentTimeMillis() - at;
        if (age < 0) age = 0;
        String hm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date(at));
        if (age <= 45L * 60000L) return "上次拉表 " + hm + (ok ? " 成功" : " 未拿到新表");
        if (age <= 6L * 3600000L)
            return "上次拉表 " + hm + "（" + (age / 60000L) + " 分前）" + (ok ? "" : " · 未拿到新表");
        return "上次拉表 " + hm + "（" + (age / 3600000L) + " 小时前）· 建议点此拉取";
    }

    /**
     * 10.7.41：完整性一行（接在设置页 wrFull 末尾，不新增控件行）。
     * 形如：完整性 16/16 · 指纹 20261204-0033 ／ 完整性 14/16 · 不符：wr_zigzag(md5)、track(empty)
     * 什么都没拉过且无失败记录时返回空串，不占版面。
     */
    public static String chkLine(Context c) {
        String last = LAST == null ? "" : LAST.trim();
        String fail = Store.prefs(c).getString(K_LASTFAIL, "");
        String ver = digestVer(c);
        boolean bad = fail != null && !fail.trim().isEmpty();
        if (last.isEmpty()) {
            if (!bad) return "";
            return "完整性 不符：" + fail.trim() + (ver.isEmpty() ? "" : " · 指纹 " + ver);
        }
        int i = last.indexOf(" · ");
        String head = i > 0 ? last.substring(0, i).trim() : last;
        StringBuilder b = new StringBuilder("完整性 ").append(head);
        if (ver != null && !ver.isEmpty()) b.append(" · 指纹 ").append(ver);
        if (bad) b.append(" · 不符：").append(fail.trim());
        return b.toString();
    }

    /** 表状态一句话，给设置页显示 */
    public static String status(Context c) {
        String s = Store.prefs(c).getString(wrKey(Data.BID), null);
        String src = (s == null || s.isEmpty()) ? "包内快照" : "公网缓存";
        String u = url(c);
        String note = Data.wrCalNote();
        // 8.46.2：包里那份的日期也报出来——这样一眼能判断「是今天的表」还是「发版那天的表」，
        // 不用去猜为什么数字跟服务器对不上。
        String snap = snapshotDate(c);
        // 8.39.0：前两段（哪天 / 表与口径 / 分桶 / 闸门）统一由 Fresh.line 出，
        // 这里只补 Fresh 不管的「取数通道」细节——否则徽标和这行又会各说各的日期。
        return Fresh.line(c)
                + "｜" + src + "｜公网自动更新" + (u.isEmpty() ? "" : ("，备用 " + u))
                + (snap.isEmpty() ? "" : ("｜包内快照 " + snap))
                + "｜股性 " + Data.profSrcTxt()
                + (note.isEmpty() ? "" : "｜" + note);
    }

    /** 8.32.1：分桶表载入状态——没载入时详情页整行不出现，这里必须能看见「为什么」 */
    public static String bucketState(Context c) {
        if (!Data.BUCKET_OK) return "未载入（表缺失）";
        String v = Data.BUCKET_VER;
        if (v == null || v.isEmpty()) v = "已载入";
        return v.replace("BUCKET-", "");
    }

    /** 8.32.1：闸门载入状态——弱市/正常/未载入（未载入＝放行） */
    public static String regimeState(Context c) {
        if (!Data.REGIME_OK) return "未载入（放行）";
        String d = Data.REGIME_DATE == null ? "" : Data.REGIME_DATE;
        return (Data.REGIME_WEAK ? "弱市 " : "正常 ") + d;
    }

    /** 8.38.3：数据新鲜度一句话，Give 首屏一个「是不是都到最新同一版」的明确答案。
     *  口径：判定表/分桶/闸门/名单 四类必须同日，取四者日期最大值当参照，
     *  落后的点名列出；不猜「应该到哪一天」，只如实说现存文件是否同版。
     *  profiles（个股画像）带 T+4 确认窗口、天然滞后一档，属正常边界，故不计入。 */
    /**
     * 8.39.0：数据新鲜度徽标——算法已搬进 Fresh，这里只留转发，避免又长出第二套口径。
     * 老调用点（详情页/说明页）不必改，取到的仍是同一份事实。
     */
    public static String freshBadge(Context c) {
        return Fresh.head(c);
    }

    /** 取版本串里的 8 位日期（off 为起始偏移）；不是纯数字返回空串 */
    static String dateHead(String v, int off) {
        if (v == null) return "";
        String s = v.trim();
        if (s.length() < off + 8) return "";
        String d = s.substring(off, off + 8);
        for (int i = 0; i < 8; i++) {
            char ch = d.charAt(i);
            if (ch < '0' || ch > '9') return "";
        }
        return d;
    }
}
