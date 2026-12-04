package com.doubao.chanlun;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;

/**
 * 10.7.41：拉表完整性校验的纯函数（不依赖 Android，可进 JVM 单测）。
 *
 * 为什么必须按「原始字节」算 md5：
 *   Data.http() 返回的是已解码的 String，若先解码再 getBytes("UTF-8")，遇到非法字节/BOM
 *   会被替换成 U+FFFD，与产线对文件算出的 md5 对不上，校验就变成了永远失败的摆设。
 *   所以这里只吃 byte[]，解码交给调用方在「校验通过之后」做。
 *
 * 口径约定（与 tools/build_cdn_map.py 一致）：原始文件字节，不做 trim、不做换行归一。
 */
final class Digest {

    private Digest() { }

    /** 32 位小写 md5；输入为空返回空串 */
    static String md5(byte[] b) {
        if (b == null || b.length == 0) return "";
        try {
            MessageDigest d = MessageDigest.getInstance("MD5");
            byte[] r = d.digest(b);
            StringBuilder sb = new StringBuilder(32);
            for (byte x : r) {
                int v = x & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 现算摘要（给未带清单的进程内场景用） */
    static String md5(String s) {
        if (s == null) return "";
        try {
            return md5(s.getBytes("UTF-8"));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 长度比对。expect<=0 表示清单未提供，放行（降级为「无指纹」） */
    static boolean lenOk(byte[] b, long expect) {
        if (expect <= 0) return true;
        return b != null && b.length == expect;
    }

    /** 指纹比对。expect 为空表示清单未提供，放行 */
    static boolean md5Ok(byte[] b, String expect) {
        String e = expect == null ? "" : expect.trim();
        if (e.isEmpty()) return true;
        return md5(b).equalsIgnoreCase(e);
    }

    /**
     * 轻结构校验（第 4 关）。按表大小分档，避免为了校验去解析 8.4MB 的台账：
     *   小表（< 1MB）：必须能 new JSONObject 解析
     *   大表（>= 1MB）：只查首尾字符 + 必备字段名，不整表解析
     *   prof.txt：非 JSON，直接放行
     */
    static boolean jsonOk(String name, String s) {
        if (s == null || s.trim().isEmpty()) return false;
        if (name != null && name.endsWith(".txt")) return true;
        String t = s.trim();
        if (t.length() < 2 || t.charAt(0) != '{' || t.charAt(t.length() - 1) != '}') return false;
        long bytes = t.length();
        try { bytes = t.getBytes("UTF-8").length; } catch (Throwable ignore) { }
        if (bytes >= 1024L * 1024L) {
            // 大表：只看结构骨架。必备字段名都取自各表头部，任一命中即认为没被截断
            return t.contains("\"") && (t.contains("ver") || t.contains("date") || t.contains("day")
                    || t.contains("rows") || t.contains("items") || t.contains("list"));
        }
        try {
            new JSONObject(t);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 整张表的校验：返回失败原因码（"" = 通过） */
    static String check(String name, byte[] b, JSONObject spec) {
        if (b == null || b.length == 0) return "empty";
        long size = spec == null ? 0 : spec.optLong("bytes", 0);
        if (!lenOk(b, size)) return "size";
        String md5 = spec == null ? "" : spec.optString("md5", "");
        if (!md5Ok(b, md5)) return "md5";
        String s;
        try {
            s = new String(b, "UTF-8");
        } catch (Throwable t) {
            return "charset";
        }
        return jsonOk(name, s) ? "" : "json";
    }

    /** 读 APK 内置指纹清单 assets/tbl_digest.json；缺失/损坏返回 null（＝降级为仅结构校验） */
    static JSONObject load(android.content.Context c) {
        if (c == null) return null;
        InputStream in = null;
        try {
            in = c.getAssets().open("tbl_digest.json");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            String s = new String(bo.toByteArray(), "UTF-8").trim();
            if (s.isEmpty()) return null;
            return new JSONObject(s);
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignore) { }
        }
    }
}
