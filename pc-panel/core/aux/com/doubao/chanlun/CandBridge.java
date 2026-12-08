package com.doubao.chanlun;

import android.content.Context;
import java.util.List;

/**
 * PC 侧旁路：Universe.pool 是包私有的，手机端不需要对外暴露，
 * 但 PC 的"今日候选"要复用同一份召回漏斗（scan_cand.json + 腾讯批量 + 硬过滤）。
 * 放在 core/aux 而不是 core/src，sync_core.sh 覆盖不到，手机端代码一字不改。
 */
public class CandBridge {
    public static List<String[]> pool(Context ctx) throws Exception {
        return Universe.pool(ctx);
    }
    public static int base(){ return Universe.lastBase; }
    public static int live(){ return Universe.lastLive; }
    public static int deep(){ return Universe.lastDeep; }
    /** B5：硬过滤淘汰明细（按原因聚合 + 样例），页面漏斗第 2 段点开读这一份 */
    public static org.json.JSONArray drop(){ return Universe.lastDrop; }
    public static int cut(){ return Universe.lastCut; }
    /** B5：因 π 排不进前 60 被截断的名单（没被规则否定，只是名额不够） */
    public static org.json.JSONArray cutList(){ return Universe.lastCutList; }
}
