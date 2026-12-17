# -*- coding: utf-8 -*-
"""5.0 补丁：多源回退 + 循环不死 + 心跳 + 20:30 后 5 分钟重试"""
import io, sys

P = "core/src/com/doubao/chanlun/PtrPull.java"
S = "core/Serve.java"

def patch(path, pairs):
    s = io.open(path, encoding="utf-8").read()
    for old, new in pairs:
        if old not in s:
            sys.exit("MISS in %s: %s" % (path, old[:60]))
        n = s.count(old)
        if n != 1:
            sys.exit("DUP(%d) in %s: %s" % (n, path, old[:60]))
        s = s.replace(old, new)
    io.open(path, "w", encoding="utf-8", newline="").write(s)
    print("patched", path)

ptr_pairs = []

# 1) 新增 SRC 字段
ptr_pairs.append((
"""    /** 连续失败次数：≥3 就在顶栏标黄，别让它静默 */
    public static volatile int FAILN = 0;""",
"""    /** 连续失败次数：≥3 就在顶栏标黄，别让它静默 */
    public static volatile int FAILN = 0;
    /** 最近一次真正读通的源（多源回退后可能不是配置里的那个地址） */
    public static volatile String SRC = "";"""))

# 2) cands() + readLoc 超时放宽
ptr_pairs.append((
"""    /** 读一处"指针或表"的正文：http 走网络，其余按本地文件读 */
    static String readLoc(String loc) throws Exception {
        if (isHttp(loc)) return Data.http(loc, null, "UTF-8", 6000, 9000);
        return new String(Files.readAllBytes(java.nio.file.Paths.get(loc.trim())), StandardCharsets.UTF_8);
    }""",
"""    /**
     * 5.0：一条指针配多个源。raw.githubusercontent.com 在国内是**间歇可达**，
     * 通的时候一切正常、断的时候静默等下一个节拍——这正是"有时候能更新、忽然停在某天"的来源。
     * 这里按同一条路径派生镜像，逐个试，第一个读通的就用它的 base 换算表地址。
     */
    static java.util.List<String> cands(String url) {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
        String t = url == null ? "" : url.trim();
        if (t.isEmpty()) return new java.util.ArrayList<>();
        s.add(t);
        String raw = "https://raw.githubusercontent.com/";
        if (t.startsWith(raw)) {
            String[] p = t.substring(raw.length()).split("/", 4);
            if (p.length >= 3 && !p[0].isEmpty() && !p[1].isEmpty() && !p[2].isEmpty()) {
                String path = (p.length > 3) ? p[3] : "latest.json";
                s.add("https://cdn.jsdelivr.net/gh/" + p[0] + "/" + p[1] + "@" + p[2] + "/" + path);
                s.add("https://ghproxy.net/" + t);
            }
        }
        return new java.util.ArrayList<>(s);
    }

    /** 读一处"指针或表"的正文：http 走网络，其余按本地文件读 */
    static String readLoc(String loc) throws Exception {
        if (isHttp(loc)) return Data.http(loc, null, "UTF-8", 8000, 16000);
        return new String(Files.readAllBytes(java.nio.file.Paths.get(loc.trim())), StandardCharsets.UTF_8);
    }"""))

# 3) 单源读 → 多源循环
ptr_pairs.append((
"""            String txt;
            try {
                txt = readLoc(url);
            } catch (Throwable t) {
                FAILN++;
                LAST = "指针拉取失败（第 " + FAILN + " 次）";
                // 4.5.28：把异常原文留在回执里。之前这里只写一句话，detail 是空的，
                // 换个网络环境就完全看不出是 DNS、证书、还是被站点挡了 UA。
                writeDetail(data, url, null, LAST, 0, 0, 0, brief(t));
                return LAST;
            }
            if (txt == null || txt.trim().length() < 10) {
                FAILN++;
                LAST = "指针内容为空";
                return LAST;
            }""",
"""            String txt = null;
            String usePtr = url;
            java.util.List<String> cs = cands(url);
            StringBuilder why = new StringBuilder();
            for (String c : cs) {
                long c0 = System.currentTimeMillis();
                try {
                    String got = readLoc(c);
                    long ms = System.currentTimeMillis() - c0;
                    if (got != null && got.trim().length() >= 10) {
                        txt = got;
                        usePtr = c;
                        SRC = c;
                        if (why.length() > 0) why.append(" | ");
                        why.append(hostOf(c)).append(" ok ").append(ms).append("ms");
                        break;
                    }
                    throw new java.io.IOException("内容为空");
                } catch (Throwable t) {
                    long ms = System.currentTimeMillis() - c0;
                    if (why.length() > 0) why.append(" | ");
                    why.append(hostOf(c)).append(" 失败 ").append(ms).append("ms: ").append(brief(t));
                }
            }
            if (txt == null || txt.trim().length() < 10) {
                FAILN++;
                LAST = "指针拉取失败（第 " + FAILN + " 次"
                        + (cs.size() > 1 ? "·" + cs.size() + " 个源都不通" : "") + "）";
                // 4.5.28/5.0：失败也刷新明细，别让面板继续展示上一轮"同版 31 张"当成正常
                writeDetail(data, url, null, LAST, 0, 0, 0, why.toString());
                return LAST;
            }"""))

# 4) 表地址按“真正读通的那个源”换算
ptr_pairs.append(("String u = resolve(url, u0);", "String u = resolve(usePtr, u0);"))

# 5) 明细带 src；新增 hostOf
ptr_pairs.append((
"""            DETAIL = new JSONObject().put("at", AT).put("url", url)
                    .put("upd", upd).put("same", skip).put("fail", fail)
                    .put("items", det).toString();""",
"""            DETAIL = new JSONObject().put("at", AT).put("url", url).put("src", SRC)
                    .put("upd", upd).put("same", skip).put("fail", fail)
                    .put("items", det).toString();"""))

ptr_pairs.append((
"""    /** 落一份明细：data/ptr/last.json（覆盖）+ data/journal/ptr-<日期>.json（按天追加） */""",
"""    /** 只留域名给回执看：raw.githubusercontent.com / cdn.jsdelivr.net / ghproxy.net */
    static String hostOf(String u) {
        try {
            String t = u.trim();
            int p = t.indexOf("://");
            if (p < 0) return "local";
            String rest = t.substring(p + 3);
            int q = rest.indexOf('/');
            return q < 0 ? rest : rest.substring(0, q);
        } catch (Throwable t) { return "?"; }
    }

    /** 落一份明细：data/ptr/last.json（覆盖）+ data/journal/ptr-<日期>.json（按天追加） */"""))

patch(P, ptr_pairs)

serve_pairs = []

serve_pairs.append((
"""    static void worker() {
        while (!STOP) {
            long t0 = System.currentTimeMillis();""",
"""    /**
     * 5.0：循环本身必须活着。
     * 12-10 19:34 那轮抛了个未捕获异常，整个更新循环就这么死了：HTTP 还活着、页面还能打开，
     * 但 panel.json 冻在那一刻、15 分钟一拍的拉表也一起停——表现就是"数据不会自动更新"。
     * 所以这里兜住任何 Throwable，落一份 data/worker.err，30 秒后重进，并把每一拍写成心跳 hb.json。
     */
    static void worker() {
        while (!STOP) {
            try {
                workerLoop();
            } catch (Throwable t) {
                System.out.println("  更新循环异常，30 秒后重进: " + t);
                try {
                    Files.write(root.resolve("data/worker.err"),
                            (new java.util.Date() + " " + t + "\\n").getBytes(StandardCharsets.UTF_8),
                            java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND);
                } catch (Throwable ignore) { }
                for (int i = 0; i < 30 && !STOP; i++) {
                    try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                }
            }
        }
    }

    /** 心跳：前端/排查都看这一行，超过 3 拍没跳就是"更新线程已停" */
    static void beat() {
        try {
            JSONObject o = new JSONObject();
            o.put("at", System.currentTimeMillis());
            o.put("cycle", CYCLE);
            o.put("lastscan", STRUCT_AT);
            Files.write(root.resolve("data/hb.json"),
                    o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
    }

    /**
     * 5.0：拉表节拍不再固定 15 分钟。
     *  - 翻牌窗口（20:30 到次日 08:30）压到 5 分钟：产线 20:30 出表，15 分钟一拍太稀，
     *    一次网络抖动就错过整晚，第二天看到的就是"展示表停在昨天"；
     *  - 上次是失败的话同样 5 分钟退避重试，别让一次超时拖到下一拍。
     */
    static long pullGapMs(String hm) {
        boolean flip = hm.compareTo("2030") >= 0 || hm.compareTo("0830") < 0;
        return (flip || PtrPull.FAILN > 0) ? 300000L : 900000L;
    }

    static void workerLoop() {
        while (!STOP) {
            beat();
            long t0 = System.currentTimeMillis();"""))

serve_pairs.append((
"""            if (!live0 && !eodHit && System.currentTimeMillis() - PTR_AT_LAST >= 900000L) {""",
"""            if (!live0 && !eodHit
                    && System.currentTimeMillis() - PTR_AT_LAST >= pullGapMs(
                            new java.text.SimpleDateFormat("HHmm").format(new java.util.Date()))) {"""))

patch(S, serve_pairs)
print("all patches applied")
