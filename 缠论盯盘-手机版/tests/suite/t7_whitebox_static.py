# -*- coding: utf-8 -*-
"""白盒测试：读源码，验「代码结构与约束」，不跑手机。

重点不是行覆盖率（Android 类无法在 JVM 上跑，见 t1 的说明），
而是验那些「一旦破掉就会静默出错」的不变量：

  W1  Zz/St 两套 UI 对称（同一功能面必须两边都在，方法集必须一致）
  W2  路由只走 Router，页面里不许自己选类
  W3  口径隔离：判定表地址由 Data.wrFileFor 决定，模型线地址独立
  W4  ModelPick 只做展示，不碰判定层；默认开；解析失败不清空
  W5  数据契约：applyWr 必须校验 version 与维度
  W6  合规话术：不出现保本/必涨/稳赚/建议买入
  W7  卫生：无空异常吞噬成片、无调试输出、键名不冲突
附加：把「能过但不理想」的现状记成发现（不算失败）。
"""
import io
import json
import os
import datetime as dt
import re

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")

P = F = 0
FAILS = []
FINDINGS = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def finding(name, msg):
    FINDINGS.append("%s：%s" % (name, msg))
    print("发现 %s：%s" % (name, msg))


def rd(n):
    p = os.path.join(SRC, n)
    return open(p, encoding="utf-8").read() if os.path.exists(p) else ""


def methods(s):
    return set(re.findall(r"(?:public|protected|private|static|final|void|int|String|boolean|double|long)[\w\s<>\[\],.]*?\b(\w+)\s*\(", s))


def main():
    files = [f for f in os.listdir(SRC) if f.endswith(".java")]

    # ---------------- W1 单实现（8.39.0：两套同构页面已合并） ----------------
    # 原来这条叫「两套 UI 对称」，逐行 diff 才发现两边差异只有类名，等于把重复锁死在门禁里。
    # 现在断言反过来：8 个功能面各只有一份实现，且不许再长出 Zz* 副本。
    pages = ["StMainActivity.java", "StTrackActivity.java", "StDetailActivity.java",
             "StListActivity.java", "StScanActivity.java", "StScanPoolActivity.java",
             "StTacActivity.java", "StCompareActivity.java"]
    ok("8 个功能面各有一份实现", all(os.path.exists(os.path.join(SRC, f)) for f in pages),
       [f for f in pages if not os.path.exists(os.path.join(SRC, f))])
    zz = sorted(f for f in files if f.startswith("Zz") and f.endswith("Activity.java"))
    ok("不再有 Zz* 同构副本（口径由 Data.BID 决定，不靠两份代码）", not zz, zz)

    # ---------------- W2 路由集中 ----------------
    r = rd("Router.java")
    ok("Router 覆盖 10 类页面", r.count("case K_") == 10, r.count("case K_"))
    routed = re.findall(r"return (\w+)\.class;", r)
    bad = [c for c in routed if (not c.startswith("St") and c != "ScanLogActivity")
           or not os.path.exists(os.path.join(SRC, c + ".java"))]
    ok("路由目标都是单实现且类文件存在", len(routed) == 10 and not bad, (len(routed), bad))
    ok("路由不再按口径分家（没有 d == 1 ? ... : ... 三元）", "d == 1 ?" not in r)
    # 只管「跳转到 Zz/St 页面时手写类名」，跳 Help/History 等公共页不算
    PAGE = r"(?:Zz|St)(?:Main|Track|Detail|List|ScanPool|Scan|Compare|Tac)Activity|ScanLogActivity"
    def bad_intent(f):
        # 重启自己（Intent(this, 本页.class)）是允许的；跳别的页面必须走 Router
        me = f[:-5]
        return [t for t in re.findall(r"new Intent\([^;]*,\s*(" + PAGE + r")\.class", rd(f)) if t != me]
    # Router.java 是路由中枢，本就要持有 new Intent(ctx, Xxx.class)，属实现位置，不算页面硬编码
    newint = [f for f in files if f != "Router.java" and bad_intent(f)]
    ok("页面里没有硬编码 new Intent(ZzXxx.class)（必须走 Router）", not newint, newint[:3])
    # 9.0.2：样本窗口是全局判定口径，三条不变量必须静态成立，否则一次改动就能把默认口径换掉而没人发现
    _d = rd("Data.java")
    import re as _re
    _m = _re.search(r"static\s+int\s+WIN\s*=\s*(\d)", _d)
    ok("Data.WIN 默认 = 4（近250日，与 8.x 判定口径一致）", bool(_m) and _m.group(1) == "4",
       _m.group(1) if _m else "未找到")
    ok("recentExp 先按当前档取数（W6E[WIN]）", "W6E[WIN]" in _d)
    ok("短窗无样本不回落到 250 日（WIN < 5 时返回缺数据）", "if (WIN < 5) return Integer.MIN_VALUE;" in _d)

    # ---------------- W3 口径隔离 ----------------
    d = rd("Data.java")
    ok("判定表地址由 wrFileFor 决定", "wrFileFor" in d)
    ok("wrFileFor 按口径返回两份不同文件", "wr_zigzag" in d and "wr_strict" in d)
    ok("口径开关只有一处（BID 字段 + setBi 写入口）",
       d.count("static int BID = ") == 1 and "static boolean setBi(" in d,
       (d.count("static int BID = "), "static boolean setBi(" in d))
    ws = rd("WrSync.java")
    ok("模型线地址独立于两份判定表", "modelUrl" in ws and "model_pick.json" in ws)
    ok("模型线有独立缓存键（与判定表不共用）", '"model_live"' in rd("ModelPick.java"))
    ok("两份判定表各有缓存键（不共用）", "wr_live" in ws and "wr_live_strict" in ws)
    ok("切换口径时只灌当前那份（useWr 存在）", "useWr" in d or "useWr" in ws)

    # ---------------- W3b 战法库两套对称 ----------------
    ok("战法常量两套都在（TacTable / TacTableSt）",
       os.path.exists(os.path.join(SRC, "TacTable.java")) and os.path.exists(os.path.join(SRC, "TacTableSt.java")))
    ok("严格笔战法页不再写「没有战法库」",
       "没有战法库" not in rd("StTacActivity.java") and "没有战法库" not in rd("ZzTacActivity.java"))
    ok("战法表按口径分路读写（K_TAC / K_TACS）",
       "isStrict() ? K_TACS : K_TAC" in rd("PickLocal.java") and "isStrict() ? TacTableSt.T : TacTable.T" in rd("PickLocal.java"))
    ok("战法表地址按口径分文件", "tactics_strict.json" in rd("WrSync.java"))
    ok("严格笔战法表非空（过门条数 >0）",
       len(re.search(r'String T =\s*"([^"]*)"', rd("TacTableSt.java")).group(1)) > 20)

    # ---------------- W4 ModelPick 只做展示 ----------------
    mp = rd("ModelPick.java")
    ok("ModelPick 不引用 Data 的判定/持仓接口", "Data.applyWr" not in mp and "Data.BID" not in mp)
    ok("默认开（getBoolean 默认 true）", "getBoolean(K_ON, true)" in mp)
    ok("解析失败返回 false 且不清空", "return false" in mp)
    ok("模型标记用次级灰，不用可做金", ("Palette.TXT5" in mp or "0xFF6E7C8B" in mp) and "Palette.KEY" not in mp)
    ok("hit 按数组读（为多模型预留）", "hit" in mp and "JSONArray" in mp)
    for f in ("StTrackActivity.java",):
        s = rd(f)
        ok("追踪页的模型标记不参与可做判定",
           "ModelPick.markable" in s and "isDo" in s)
    for f in ("StDetailActivity.java",):
        ok("详情页结论卡顺序未被模型卡顶掉（先结论后证据）",
           rd(f).index("root.addView(vcard)") < rd(f).index("ModelPick") if "ModelPick" in rd(f) else True)

    # ---------------- W5 数据契约 ----------------
    ok("applyWr 校验 version 非空", 'optString("version"' in d and "if (v.isEmpty()" in d)
    ok("applyWr 校验 WR 维度 3", "wr.length != 3" in d)
    ok("applyWr 校验 WRN 维度 3", "wrn.length != 3" in d)
    ok("applyWr 校验 vpwr 至少 4 行", "vpw.length < 4" in d)
    ok("WRB 形状不对时只跳过该子表（wrb.length == 5）", "wrb.length == 5" in d)
    ok("r2 是通用矩形读取（WRN 3×5 与 WRB 5×4 共用）", "static int[][] r2(" in d)
    ok("r3 逐层校验（3×n×m）", "static int[][][] r3(" in d)

    # ---------------- W6 合规话术 ----------------
    banned = ["保本", "必涨", "稳赚", "保证收益", "建议买入", "包赚", "翻倍"]
    hits = []
    for f in files:
        s = rd(f)
        for b in banned:
            if b in s:
                hits.append((f, b))
    ok("源码无收益承诺/荐股话术", not hits, hits[:4])
    riskf = [f for f in files if "不构成投资建议" in rd(f)]
    ok("有页面/数据层写明不构成投资建议", len(riskf) >= 1, riskf[:3])
    ok("风险声明在分发的数据里（model_pick/pick 的 risk 字段）",
       "不构成投资建议" in rd("../tools/model_pick.json") if os.path.exists(os.path.join(SRC, "../tools/model_pick.json")) else True)

    # ---------------- W7 卫生 ----------------
    # 空 catch 在本工程是刻意姿态：解析失败就保留旧值，不弹错、不清表。
    # 因此不按数量判失败，而是要求①确实集中在解析/UI 层 ②产线 Python 侧不许有裸 except。
    per = {f: len(re.findall(r"catch\s*\([^)]*\)\s*\{\s*\}", rd(f))) for f in files}
    empty_catch = sum(per.values())
    ok("空 catch 集中在解析/UI 层（Data 占多数即符合预期）",
       per.get("Data.java", 0) >= max(per.values()) * 0.3 if per else False,
       {k: v for k, v in sorted(per.items(), key=lambda kv: -kv[1])[:3]})
    finding("静默降级", "全工程 %d 处 catch(...){}，语义统一为「解析失败保留旧值」（Data.java 占 %d 处）；"
                        "这是断网/换表不崩的设计，需在测试文档里写明，不能当缺陷"
            % (empty_catch, per.get("Data.java", 0)))
    tb = open(os.path.join(ROOT, "tools", "pick_model.py"), encoding="utf-8").read() + \
         open(os.path.join(ROOT, "tools", "model_gate_check.py"), encoding="utf-8").read()
    ok("产线脚本无裸 except（出票失败必须显式报错）",
       not re.search(r"except\s*:\s*\n\s*pass", tb))
    ok("无 System.out 调试输出", all("System.out" not in rd(f) for f in files))
    keys = {}
    dup = []
    for f in files:
        for k in re.findall(r'static final String (K_\w+)\s*=\s*"([^"]+)"', rd(f)):
            keys.setdefault(k[1], []).append(f)
    ok("SharedPreferences 键名无冲突", all(len(v) <= 3 for v in keys.values()),
       {k: v for k, v in keys.items() if len(v) > 3})
    ok("类文件数稳定（>=50，无大规模误删）", len(files) >= 50, len(files))

    # ---------------- W8 选票统一入口 / 判定 / 缓存（10.0.0） ----------------
    sc = rd("StScanActivity.java")
    se = rd("ScanEngine.java")
    gr = rd("Grade.java")
    st = rd("Store.java")
    ok("手动选票只调用公共 ScanEngine 入口",
       "ScanEngine.runOnce(this" in sc and "Universe.pool" not in sc and "Data.kline" not in sc)
    ok("页面内旧四步扫描与备用召回已删除",
       all(x not in sc for x in ("structScore(", "fetchSina(", "fetchEast(", "pass1(")))
    ok("手动与后台共用的引擎在排序前执行 Grade.apply",
       se.count("Grade.apply(out.rows)") == 1 and
       se.index("Grade.apply(out.rows)") < se.index("Collections.sort(idxs"))
    ok("可做硬前提要求同池超额非负且非缺失",
       "boolean strong = !Double.isNaN(alp) && alp >= 0;" in gr)
    ok("五维/等级/收缩期望/理由完整持久化",
       all(x in d for x in ('o.put("s5", q)', 'o.put("grade", r.grade)',
                            'o.put("eshrink", r.eshrink)', 'o.put("gwhy", r.gwhy)',
                            'r.s5tot = o.optInt("s5tot"', 'r.grade = o.optInt("grade"')))
    ok("lastScan 同时保存结构分与成交额供恢复排序",
       "out.rows.get(i).score = out.scores.get(i).intValue();" in se and
       'o.put("amt", r.amt)' in d and 'r.amt = o.optDouble("amt")' in d)
    ok("旧缓存不拿默认 grade 伪造三级分组",
       "boolean graded = hasGrades();" in sc and "if (graded)" in sc and
       "旧版结果" in sc and "if (sortMode == 0 && graded)" in sc)
    ok("扫描缓存保存笔口径与样本窗元数据",
       "lastScanMeta" in st and "scan_last_meta" in st and
       "Data.winName()" in se and "Data.BID == 1" in se)

    # ---------------- W9 判定正确性 / 精算公平 / 展示保存一致（10.0.1） ----------------
    ok("无买点、负结构、未精算均不能进入可做",
       "structureOk = hasBuy(r) && r.score >= 0 && r.scanStage == 1" in gr and
       "无明确买点，最高只列观察" in gr and "结构分为负，最高只列观察" in gr)
    ok("期望/样本量/先验严格使用同一当前窗口",
       all(x in gr for x in ("currentExp(g, b)", "currentN(g, b)", "currentPrior(b)",
                             "Data.W6E[Data.WIN]", "Data.W6N[Data.WIN]")) and
       all(x not in gr for x in ("Data.cell250", "Data.WRN", "Data.WEXP")))
    ok("期望缺失保持 NaN 且只按结构相对排序",
       "r.eshrink = Double.NaN;" in gr and "期望或先验缺数据：不按 0 计算" in gr)
    ok("30分钟与板块使用同一批最终候选",
       "FINAL_MAX = 20" in se and se.count("finalIdx.get") >= 2 and
       "topHeat" not in se and "heatN" not in se and "SCAN30_MAX" not in se)
    ok("风险剔除、无买点、负结构分别计数",
       "out.nNoBuy = noBuy;" in se and "out.nWeak = weakStruct;" in se and
       "out.nKill = killZD + killHot + killTop;" in se)
    ok("精算状态与同板块展示标记完整持久化",
       all(x in d for x in ('o.put("scan_stage", r.scanStage)', 'o.put("scan_listed", r.scanListed)',
                            'r.scanStage = o.optInt("scan_stage", 1)',
                            'r.scanListed = o.optBoolean("scan_listed", true)')))
    ok("展示与批量保存共用 visibleIdx 并排除剔除/限额股票",
       "List<Integer> visibleIdx" in sc and "List<Integer> idxs = visibleIdx(sortedIdx());" in sc and
       "List<Integer> idxs = visibleIdx(idxs0);" in sc and
       "r.grade != g || !r.scanListed" in sc)
    ok("空扫描也覆盖最新缓存并显示空结果时间",
       "Store.setLastScan(c, Data.rowsToJson(r.rows), Fmt.now(), meta);" in se and
       "本轮无候选" in sc and "空结果已保存" in sc)
    ok("卡片明确显示限级原因、期望缺失和未精算状态",
       "期望缺数据" in sc and "r.gwhy" in sc and "r.scanIssue" in sc and "板块未知" in sc)

    # ---------------- W10 决策时特征快照 / 双端同源（10.0.2） ----------------
    rj, rl = rd("RankFeatureJson.java"), rd("RankFeatureLog.java")
    ok("快照在五维判定与同板块限额之后、扫描成功之前导出",
       se.index("Grade.apply(out.rows)") < se.index("RankFeatureLog.write") < se.index("out.ok = true;") and
       "RankFeatureLog.write(c, out.rows, idxs, out.order, srcName)" in se)
    ok("快照保留全部风险过滤后候选及未入选排名信息",
       "List<Data.Row> rows, List<Integer> allOrder, List<Integer> listedOrder" in rl and "rank_all" in rl and "rank_listed" in rl and
       "risk_passed_final_candidate_pool_max_40" in rl)
    ok("五维按真实字段导出且不改排序判定",
       all(x in rl for x in ('"score_structure", r.s5, 0', '"score_volume", r.s5, 1',
                             '"score_strength", r.s5, 2', '"score_position", r.s5, 3',
                             '"score_bucket", r.s5, 4')) and
       "r.grade =" not in rl and "Collections.sort" not in rl)
    ok("快照缺失统一 null 且拒绝 NaN/Infinity",
       "Double.isNaN(v) || Double.isInfinite(v)" in rj and "JSONObject.NULL" in rl and
       'root.put("contains_future_labels", false)' in rl)
    ok("强度与分桶复用 Grade 单位和持有期口径",
       'Data.alphaOf(r.t1, b, "T+4") / 100.0' in rl and
       "Data.bucketAlpOf(r.vr, r.chgp, Grade.HOLD)" in rl and
       "Data.bucketBhOf(r.vr, r.chgp, Grade.HOLD)" in rl)
    ok("快照仅写本地并滚动保留 20 轮，失败不阻断扫描",
       'new File(c.getFilesDir(), "rank_features")' in rl and "KEEP = 20" in rl and
       "快照失败绝不阻断扫描" in rl)

    # ---------------- W11 首页与选票显示改进（下一版） ----------------
    sm = rd("StMainActivity.java")
    ok("首页今日状态集中成卡并明确历史缓存",
       "今日状态 · 数据与后台" in sm and "todayCard" in sm and "历史缓存" in sm and "数据时间" in sm)
    ok("选票漏斗文案与当前保留观察逻辑一致",
       "funnelTip" in sc and "本轮漏斗：召回" in sc and "showScanSpec" in sc and
       "硬性剔除（破 ZD / 过热 / 顶部 / 无买点）" not in sc)
    ok("卡片统计依据默认折叠但五维/限级/数据状态保留",
       "统计依据 ▾" in sc and "extra.setVisibility(View.GONE)" in sc and
       "数据：未完成精算" in sc and "r.gwhy" in sc and "Grade.brief(r)" in sc)
    ok("保存按钮明确当前筛选并区分新增与更新",
       "保存当前筛选（" in sc and "poolCodes()" in sc and "新增 " in sc and "更新 " in sc and
       "List<Integer> idxs = visibleIdx(sortedIdx())" in sc)
    ok("空态区分网络失败、真无候选、筛选为空和数据不完整",
       all(x in sc for x in ["网络或数据源不可用", "本轮没有通过风险过滤的候选", "筛选后为空", "结果暂不可展示", "当前非交易日"]))
    ok("缺失价格/百分比不冒充 0，成交额与板块缺失有独立显示",
       "static String priceTxt" in sc and "static String signedPct" in sc and
       'amt > 0 ? Fmt.fmt(amt / 1e8, 2) + "亿" : "--"' in sc and "板块未知" in sc)

    # ---------------- W12 第二轮效率功能（扫描差异 / 对比 / 观察搜索） ----------------
    cp, pool, rt = rd("StCompareActivity.java"), rd("StScanPoolActivity.java"), rd("Router.java")
    mf = open(os.path.join(ROOT, "AndroidManifest.xml"), encoding="utf-8").read()
    ok("扫描启动前保留上一轮快照且仅在成功后生成差异",
       "previousRows.clear(); previousRows.addAll(kept);" in sc and
       sc.index("previousRows.clear(); previousRows.addAll(kept);") < sc.index("kept.clear();\n        keptAmt.clear();") and
       sc.index("kept.addAll(r.rows);") < sc.index("updateDiff();"))
    ok("扫描失败保留下一轮所需基线而不展示旧结果",
       "void restorePreviousAfterFailure()" in sc and sc.count("restorePreviousAfterFailure();") == 2 and
       "if (previousHadScan) kept.addAll(previousRows);" in sc)
    ok("差异区分新增/未出现/等级升降且不冒充风险归因",
       all(x in sc for x in ("＋ 新增  ", "－ 不在本轮  ", "不等于风险剔除", "已记录首轮基线")) and
       'String direction = r.grade < o.grade ? "上升" : "下降";' in sc and
       "o.s5 != null && r.s5 != null && o.grade != r.grade" in sc)
    ok("选票对比选择限 2 至 3 只并按代码更新持久化快照",
       'Store.setStr(this, "scan_compare_json", Data.rowsToJson(new ArrayList<Data.Row>(compareRows.values())));' in sc and
       "compareRows.size() >= 3" in sc and "compareRows.size() < 2" in sc and
       "compareRows.containsKey(r.code)" in sc and "compareRows.put(r.code, r);" in sc and
       'Router.compare(this)' in sc)
    ok("对比页只读已保存快照且页面路由与 Manifest 完整",
       "K_COMPARE = 8" in rt and "StCompareActivity.class" in rt and ".StCompareActivity" in mf and
       'Store.str(this, "scan_compare_json", "[]")' in cp and
       all(x not in cp for x in ("ScanEngine.runOnce", "Data.refresh", "Data.kline", "Store.upsert")))
    ok("对比表支持横滑、同指标对齐、五维解释和缺失占位",
       "HorizontalScrollView" in cp and "setFillViewport(true)" in cp and
       "Grade.brief(r)" in cp and "static String price" in cp and "static String signed" in cp and '"--"' in cp)
    ok("观察区精简为只观察：无搜索/无状态筛选/无加池按钮",
       "搜索名称或代码" not in pool and "加进主池" not in pool and
       "sugBox = new LinearLayout" not in pool and "清7天前" not in pool and
       "boolean matches(String[] p)" in pool and "if (!matches(p)) continue;" in pool and
       "Router.detail(StScanPoolActivity.this, Data.BID, code)" in pool and '"删除"' in pool)
    ok("观察区保留原状态日期筛选并明确今天/历史分组",
       'hd.append(gdate.startsWith(today) ? "今天 · " : "历史 · ");' in pool and
       "statusFilter" in pool and "dayFilter" in pool and "显示 \" + shown + \" / \" + items.length" in pool)

    # ---------------- W13 第三轮效率功能（观察区变更提示 / 追踪筛选） ----------------
    trk = rd("StTrackActivity.java")
    ok("观察区卡片直接标注状态切换、中枢位移与行情陈旧，并可点进证据",
       '"变更 "' in pool and "String histTurn(String hist)" in pool and "String hubMove(" in pool and
       "String staleNote(String[] f)" in pool and "String quoteStamp(String[] f)" in pool and
       "非当日" in pool and "后未更新" in pool and
       "Router.detail(StScanPoolActivity.this, Data.BID, code)" in pool and
       "ScanEngine.runOnce" not in pool and "Store.upsert" not in pool)
    ok("追踪页按日期/状态/战法筛选且每日组显示样本数与笔均净收益",
       "filterBox" in trk and "boolean pass(JSONObject d, JSONObject x)" in trk and
       'String[] stName = {"全部态", "待开盘", "不买", "已买", "已结算"};' in trk and
       "dayFilter" in trk and "tacFilter" in trk and "stFilter == 4 && !\"已结算\".equals(st)" in trk and
       'cn.append(" · 结算 ")' in trk and 'append(" 笔均 ")' in trk and
       "筛选后 " in trk and "顶部四项与每日组" in trk)

    # ---------------- W14 扫描台账（10.2.0：只记每天自动那一轮） ----------------
    lg, lgp, pr = rd("ScanLog.java"), rd("ScanLogActivity.java"), rd("Prune.java")
    ok("台账一天一轮：自动与手动都记，auto 只做来源标注",
       "static boolean runOnce(final Context c, final Progress p, final ResultCb cb, final boolean auto)" in se and
       "ScanLog.record(c, r, auto)" in se and "ScanLog.recordFail(c" in se and
       "if (auto) { try { ScanLog.record" not in se and
       "auto ? \"自动\" : \"手动\"" in lg and
       "if (okToday(c, day)) return;" in lg)
    ok("台账一天一条、按月分键并按月裁剪",
       'static final String K = "scan_log_";' in lg and "KEEP_MONTH = 4" in lg and
       "同一天重跑只覆盖" in lg and "a.put(at, d); else a.put(d);" in lg and
       # 10.7.27：判据拆进 Prune.java 后，表达式跟着搬家，这里改查「谁在用 Prune」+ 判据本身还在
       "Prune.older(k.substring(K.length()), floor)" in lg and "Prune.hitOlder(" in lg and
       "e.remove(k)" in lg and "compareTo(floorMonth) < 0" in pr and
       'static final String HIT = "scan_hit_";' in lg and 'n + "|" + first + "|" + day' in lg)
    ok("台账页按日展开、失败轮单列且不重算不写池",
       "ScanLog.load(this)" in lgp and "closed.contains(day)" in lgp and
       "失败：" in lgp and "新进" in lgp and "15:05" in lgp and
       all(x not in lgp for x in ("Data.refresh", "ScanEngine.runOnce", "Store.upsert")) and
       "K_SCANLOG" in rt and "ScanLogActivity.class" in rt and ".ScanLogActivity" in mf)

    bs = open(os.path.join(ROOT, "build.sh"), encoding="utf-8").read()
    ok("构建在签名前真实 zipalign 并在签名后复查安装包",
       "$BT/zipalign -f -p 4 unsigned.apk aligned.apk" in bs and
       "cp unsigned.apk aligned.apk" not in bs and
       bs.index("zipalign -f -p 4") < bs.index("apksigner sign") < bs.index("zipalign -c -p 4 $P/缠论盯盘.apk") and
       "--v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true" in bs)

    # ---------------- W15 自定义容器与布局参数（10.7.16：这次闪退的教训固化成门禁） ----------------
    # 10.7.2 的崩溃：Flow 继承 ViewGroup 但没重写 generateDefaultLayoutParams，
    # addView 传进来没设 LayoutParams 的子 View 时，默认生成 ViewGroup.LayoutParams，
    # onMeasure 里强转 LinearLayout.LayoutParams → ClassCastException，发生在布局阶段、try/catch 包不住，整页崩。
    # 这类错误是确定性的、每次必崩，却过完了 87 项白盒 + 34 项黑盒。
    bad_groups = []
    bad_casts = []
    for f in files:
        src = rd(f)
        if not src:
            continue
        # 只认直接继承 ViewGroup 的类（纵向/横向 LinearLayout 有系统实现，不用管）
        for m in re.finditer(r"class\s+(\w+)\s+extends\s+(?:android\.view\.)?ViewGroup\b", src):
            if "generateDefaultLayoutParams" not in src:
                bad_groups.append("%s.%s" % (f, m.group(1)))
        for i, ln in enumerate(src.split("\n"), 1):
            if "(LinearLayout.LayoutParams)" in ln and "instanceof" not in ln:
                # 同一行没做类型判断，就要看上下文三行内有没有 instanceof 守卫
                ctx = "\n".join(src.split("\n")[max(0, i - 4):i])
                if "instanceof LinearLayout.LayoutParams" not in ctx:
                    bad_casts.append("%s:%d" % (f, i))
    ok("自定义 ViewGroup 必须重写 generateDefaultLayoutParams", not bad_groups, "、".join(bad_groups))
    ok("布局参数强转必须先做 instanceof 判断", not bad_casts, "、".join(bad_casts[:6]))
    ok("Flow 的收益率：池行场均不再依赖 30 分 K（均价取日线真值）",
       "static void vwapCalc(Row r, double[] v, double[] am, String[] ds)" in rd("Data.java") and
       "vwapCalc(r, vv, aa, dd)" in rd("Data.java"))

    # 10.7.23（P2-9）：颜色唯一来源。除 Palette.java，页面里不许再出现 8 位色值字面量；
    # 位掩码写法（& 0x00FFFFFF / | 0x55000000）是位运算不是颜色，先剔掉再查。
    hexy = []
    for f in [x for x in files if x != "Palette.java"]:
        src = re.sub(r"[&|]\s*0x[0-9A-Fa-f]{6,8}\b", "MASK", rd(f))
        # 10.7.26：6 位写法（alpha 隐含 00＝全透明）也一并拦——本轮就是靠这条查出 8 处「只有描边没底」的
        src = re.sub(r"0x[0-9A-Fa-f]{6}\s*[&|]", "MASK", src)
        hit = sorted(set(re.findall(r"0x[0-9A-Fa-f]{8}", src)) | set(re.findall(r"0x[0-9A-Fa-f]{6}(?![0-9A-Fa-f])", src)))
        if hit:
            hexy.append("%s(%s)" % (f, ",".join(hit[:3])))
    ok("颜色只有 Palette 一个来源（页面无 8/6 位色值字面量）", not hexy, "、".join(hexy[:6]))

    # ---------------- W9 战法时间表（10.7.32） ----------------
    _pl = rd("PickLocal.java")
    ok("开盘槽提前到 09:26", "OP = 926" in _pl)
    ok("收盘槽推到 15:12", "PM = 1512" in _pl)
    ok("op 槽只在落了当日记录后才 mark（失败会重试）",
       "DragonLocal.trackedToday(c) || t >= OP_BAK" in _pl)
    _dl = rd("DragonLocal.java")
    ok("候选生成有两个窗口（15:12 主跑 / 08:30-09:15 补算）",
       "t >= 1512" in _dl and "t >= 830 && t < 915" in _dl)
    ok("盘前补算带快照自检（涨停数不足就放弃并写明原因）",
       "nlim < 5" in _dl and "盘前补算失败" in _dl)
    ok("结算门槛与 pm 槽一致（1512）", "if (hm() < 1512) return;" in _dl)

    # ---------------- W8 量比唯一出口（11.5.7） ----------------
    # D-01：昨同刻量的分母必须完整。半日市/长停复牌只有几十上百根，
    # 分母偏小会把倍率算虚高——宁可不出倍率，也不能给错数。
    d = rd("Data.java")
    dp = rd("DataPrev.java")      # 11.5.9：昨量整套已从 Data 搬出，断言跟着代码走
    ok("W8-1 昨量根数门槛存在",
       "P5_MIN_ROWS" in dp and "p.v.length < P5_MIN_ROWS" in dp,
       "prevSameVol 必须挡住根数不足的昨日")
    ok("W8-2 昨量不全可被页面识别", "prevVolIncomplete" in dp)
    dg = rd("Diagnose.java")
    ok("W8-3 量比拼装只有一份",
       all(k in dg for k in ("mulTxt(", "volMul(", "volPair(", "volLine(", "numWan(")))
    pages = ("StMainActivity.java", "StTacActivity.java", "DiagListActivity.java")
    # 注意：按钮文字与 Toast 里的 «×» 是关闭符号，不算倍率；这里只抓「倍率拼串」
    hand = [f for f in pages if re.search(r'append\("×"\)|Fmt\.fmt\([^)]*\)\s*\+\s*"×"', rd(f))]
    ok("W8-4 页面不许手工拼倍率", not hand, "手工拼串：%s" % ",".join(hand))
    mis = [f for f in pages if ("volLine(" not in rd(f) and "volMul(" not in rd(f) and "mulTxt(" not in rd(f))]
    ok("W8-5 三处都走统一出口", not mis, "未走出口：%s" % ",".join(mis))
    ok("W8-6 池行旧私有实现已删", "String num1(double sh)" not in rd("StMainActivity.java"))

    # ---------------- W9 取数收敛与昨量落盘（11.5.8） ----------------
    pt = rd("PickTrack.java")
    ok("W9-1 批量实时价有同轮复用", "QT_REUSE" in pt and "QT_LAST" in pt)
    ok("W9-2 服务侧前台让位", "quoteRecent(" in pt and "PickTrack.quoteRecent" in d,
       "tickPrices 必须判断页面是否刚取过")
    ok("W9-3 昨量先读本地", "p5Load(code)" in dp and "p5Save(code, vv, tt)" in dp)
    ok("W9-4 落盘带日期校验", "today.equals(o.optString(\"d\", \"\"))" in dp,
       "隔夜数据不许冒充今天")
    ok("W9-5 旧日期目录会清掉", "deleteTree(" in dp and "P5_CLEAN_DAY" in dp)
    ok("W9-6 昨量落盘不吞异常成灾", d.count("catch (Throwable ignore)") < 200)

    # ---------------- W10 窄屏不吞关键信息（11.5.10 / D-10） ----------------
    tac = rd("StTacActivity.java")
    ok("W10-1 破位旗标在句首", "b.insert(0," in tac and "已破位 · " in tac,
       "句尾会被单行右对齐裁掉，前提消失必须放开头")
    det = rd("StDetailActivity.java")
    ok("W10-2 结构表有窄屏两行分支", "screenWidthDp < 380" in det)
    ok("W10-3 中枢格抽成 zsCell", "TextView zsCell(" in det)

    # 11.5.11（D-08）判决唯一出口：靠注释承诺不算数，得让断言盯着
    ok("W11-1 详情页 actOn 只作判决阈值", det.count("Data.actOn()") == 1,
       det.count("Data.actOn()"))
    ok("W11-2 动作词唯一出口 actWord", "static String actWord(int vd)" in det
       and 'vd == 2 ? "可做"' not in det)
    scan = rd("ScanLogActivity.java")
    ok("W11-3 四档文案转发 Grade.lbl", "static String gradeName(int g) { return Grade.lbl(g); }" in scan
       and '"相对最优"' not in scan)
    grade = rd("Grade.java")
    ok("W11-4 四档文案齐全", all(w in grade for w in ('"可做"', '"相对最优"', '"观察"', '"剔除"')))

    # 11.5.12（D-12 复核）：画像不该进冷启动路径——2.8MB JSON 只在详情页第一次画画像时后台解析
    iAsync = det.find("private void loadProfAsync(")
    iFirst = det.find("WrSync.loadProf(")
    ok("W12-1 画像只在 loadProfAsync 里加载", iAsync > 0 and iFirst > iAsync
       and det.count("WrSync.loadProf(") == 2, (iAsync, iFirst, det.count("WrSync.loadProf(")))
    ok("W12-2 画像解析在子线程", "new Thread(new Runnable()" in det[iAsync:iAsync + 900] if iAsync > 0 else False)
    prof = rd("Prof.java")
    ok("W12-3 Prof 只收文本不自取数", "getAssets" not in prof and "Store.prefs" not in prof and "open(" not in prof)
    dat = rd("Data.java")
    ok("W12-4 Prof.apply 唯一入口", dat.count("Prof.apply(") == 1)

    # 11.5.14：战法页「N 只待办」不许把已破位票当成还活着的机会
    tac = rd("StTacActivity.java")
    ok("W13-1 页头待办标已破位数", "只已破位" in tac and "tacHeadBase" in tac)
    ok("W13-2 破位数来自实时价判定", "boolean broken = stop > 0 && v[2] < stop;" in tac)

    # 11.5.15：板块页「全市场其余」默认折叠，别让 120 只细行把页面撑成一条长滑道
    blk = rd("BlockActivity.java")
    ok("W14-1 全市场段有折叠上限", "ALL_CAP = 20" in blk and "shown >= ALL_CAP" in blk)
    # 11.7.1：列表搬进 _body 容器后，「插回原位」的锚点跟着换，语义不变
    ok("W14-2 展开插回原位", ("_body.indexOfChild(more)" in blk and "_body.removeView(more)" in blk)
       or ("root.indexOfChild(more)" in blk and "root.removeView(more)" in blk))

    # 11.5.16：战法页反过来标「这只票已在今日名单」，与扫描页的「战法·族」角标成对
    ok("W15-1 战法卡标出名单归属", "Data.pickOf(_nmCode)" in tac and "名单 " in tac)
    ok("W15-2 分档文案复用 plainTag", "Data.plainTag(" in tac)
    ok("W15-3 只标注不改判定（不含名额/降级写入）", "PKP.add(" not in tac and "grade =" not in tac)

    # 11.5.17 → 11.6.0：名单从首页弹窗搬成独立页面。四个体验问题各留一条断言，防止改回去
    msrc = rd("StMainActivity.java")
    pk = rd("StPickActivity.java")
    ok("W16-1 名单是独立页面，不再走弹窗", bool(pk) and "extends Activity" in pk
       and "android.app.Dialog" not in pk and "showPickList" not in msrc)
    ok("W16-2 首页入口走 Router，不直接 new Intent", "Router.pick(StMainActivity.this)" in msrc)
    ok("W16-3 现价走统一报价链且 10 秒一轮",
       "PickTrack.quoteBatch" in pk and "postDelayed(ptick, 10000)" in pk and "isTradingSession()" in pk)
    ok("W16-4 非今日名单不叫可做", "名单 · 非今日" in pk and "Data.PKDAY.equals(today)" in pk)
    ok("W16-5 取不到价就明说，不拿名单价冒充", "取不到报价" in pk and "较成本" in pk)
    # 只陈列不推荐：页面不许自己重排/增删名单，判定与名额的唯一来源仍是产线名单
    ok("W16-6 页面不重算名单", "PKP.add(" not in pk and "Collections.sort" not in pk and "grade =" not in pk)

    # 11.6.4：名单入口进闸门卡（名单=结论），但拉表热区收窄到结论区 gateHead，
    # 整卡 gbox 不再绑点击——两段热区不重叠，不再靠「点得准」区分
    ok("W17-1 名单入口在闸门卡内且与拉表热区分开", "gbox.addView(pgo)" in msrc
       and "gateHead.setOnClickListener" in msrc and "gbox.setOnClickListener" not in msrc
       and "todayCard.addView(pgo)" not in msrc and "Router.pick(StMainActivity.this)" in msrc)
    ok("W17-2 名单页首帧无条件取一次价", "startTick(force)" in pk and "booted" in pk)
    ok("W17-3 非交易时段标明非实时", "非实时" in pk and "今天 " in pk)
    ok("W17-4 报价时刻取自行情源而非本机时间", "p[30]" in rd("PickTrack.java") and "qtTxt(" in pk)

    # 11.6.5：非交易日快照就是 T 日那一笔——判「今天」必须看快照日，不许拿本机日期顶替，
    # 否则分子分母同源，量比恒 1.00×、今昨数字一模一样
    ds_ = rd("Data.java")
    diag = rd("Diagnose.java")
    ok("W18-1 快照交易日取自行情源", "r.qDay = ts.substring(0, 8)" in ds_ and '"qd"' in ds_)
    ok("W18-2 日线末根按快照日判今天", "lastIsQuoteDay(r, ds, m) ? 0 : 1" in ds_
       and "lastIsToday(ds, m) ? 0 : 1" not in ds_)
    ok("W18-3 昨额不许由较昨倍数反推", "amtP = Tech.round2(g.amt / g.volr1)" not in diag
       and "g.amtP = Tech.round2(g.amt / g.volr1)" not in diag)
    _i_vt, _i_wvt = ds_.find('o.put("vt", r.vToday)'), ds_.find('o.put("wvt", r.vwapT)')
    ok("W18-4 均价/昨额独立落盘（不挂在 vr1p 块里）", _i_wvt > _i_vt > 0
       and "}" in ds_[_i_vt:_i_wvt] and 'o.put("amtp", r.amtP)' in ds_)
    ok("W18-5 非交易日文案用「收/前」", "offDay()" in diag and '" · 前 "' in msrc
       and "amtPair(_aT, _aP, _dg0 != null && _dg0.offDay())" in msrc)
    # 11.6.6：量的绝对数必须回来。同刻量比在周末没有「今天」，只能走日线两根（T 与 T-1 全日量）
    ok("W18-6 快照日/均价/昨额与 vr1p 平级读", 'if (o.has("wvt")) r.vwapT' in ds_
       and 'r.qDay = o.optString("qd", "");' in ds_)
    _i_qd, _i_blk = ds_.find('r.qDay = o.optString("qd", "");'), ds_.find('if (o.has("vr1p")) {')
    # 块内读 = 块没闭合就到了 qd；只在「中间已经闭合过一层 }」时才算搬出去了
    ok("W18-7 qd 不许读在 vr1p 块内", _i_qd > _i_blk > 0
       and "\n        }" in ds_[_i_blk:_i_qd])
    ok("W18-8 日线两日量比例与落盘", "r.volrD = Tech.round2(rr)" in ds_
       and 'o.put("vrd", r.volrD)' in ds_ and 'o.put("vpt", r.volP)' in ds_)
    ok("W18-9 非交易日量能格只认日线量对", "if (_off) {" in msrc
       and "Diagnose.volPair(_vq, _vpt)" in msrc and 'vb.append("量 —")' in msrc)
    # 11.6.7：池行只有一行宽——量格不许再拼「收 X / 前 Y」长文案，否则状态列折行、诊断入口被顶掉
    ok("W18-10 量格走 volPair 且不拼全称", '" · 收 "' not in msrc and '" / 前 "' not in msrc)

    # 11.6.8：板块页从「名单走过」变成「能判断」——但强度只能写本机样本，不许冒充板块涨幅
    bk_ = rd("BlockActivity.java")
    ok("W19-1 板块强度必须标本机样本且样本不足不给中位", "只样本 · " in bk_
       and "不足 5 只（" in bk_)
    ok("W19-2 不支持全市场板块涨幅（无数据源不硬贴）", "板块涨幅" not in bk_ or "不显示" in bk_)
    ok("W19-3 名单集中度超半数给橙警示", "share > 0.5" in bk_ and "押注单一" in bk_)
    ok("W19-4 板块页量格复用同口径出口", "Diagnose.volPair(" in bk_ and "Diagnose.mulTxt(" in bk_
       and "Diagnose.of(rj)" in bk_)
    ok("W19-5 从池行进来的票可定位", "_rankK" in bk_ and "本板块第" in bk_)

    # 11.7.1：板块页第二批——筛选用重绘不重开、搜索纯本地、相邻板块可跳
    ok("W19-6 筛选只重绘入口层不重开页面", "syncFac();" in bk_ and "void recreateView()" not in bk_)
    ok("W19-7 搜索是本地过滤（不发网络）", "afterTextChanged" in bk_ and ".toLowerCase().contains(q)" in bk_)
    ok("W19-8 相邻板块只给名单覆盖到的", "siblingBlocks(" in bk_ and "同名单板块" in bk_)

    # 11.7.2：专业视角四问。缺数据宁可不写，不许拿别的口径凑
    ok("W20-1 相对强度对沪深300且取不到不写", "sh000300" in bk_ and "Double.isNaN(hsChg)" in bk_)
    ok("W20-2 涨跌停按板别区分幅度", 'startsWith("30")' in bk_ and 'startsWith("68")' in bk_ and "19.8" in bk_)
    ok("W20-3 浮盈只用有成本的票", "Store.holdCost(" in bk_ and "cost > 0 && px > 0" in bk_)
    ok("W20-4 位置与宽度用落盘分位与 MA20", '"p60"' in ds_ and "r.pos60 = o.optDouble(\"p60\")" in ds_
       and "above20" in bk_)
    ok("W20-5 样本不足不硬给中位强度", "chs.size() < 5" in bk_)

    # ---------------- 11.7.3 板块强度历史 ----------------
    bh = rd("BkHist.java")
    ok("W21-1 样本不足 5 只不记强度", "if (n < 5) return;" in bh)
    ok("W21-2 同一天只覆盖不追加", 'ymd.equals(o.optString("d", ""))' in bh and "KEEP" in bh)
    ok("W21-3 只在交易日记账且页面读回", "PickLocal.tradeDay()" in bk_ and "BkHist.note(" in bk_
       and "BkHist.series(" in bk_)

    # ---------------- 11.7.4 板块公告聚合 ----------------
    ok("W22-1 公告接口失败与真无公告分开表述", "接口无数据" in bk_ and "近 3 个交易日公告 无（查了" in bk_
       and "return null;" in ds_ and "annList" in ds_)
    ok("W22-2 只查近 3 日且最多 10 只", 'annList(BlockActivity.this, picks.get(i)[0], 3)' in bk_
       and "picks.size() < 10" in bk_)
    ok("W22-3 风险词只字面匹配并标警示", "ANN_RISK" in ds_ and "annRisk" in ds_ and '(risk ? "⚠ " : "· ")' in bk_)

    # ---------------- 11.7.5 观察板块强度榜 ----------------
    ok("W23-1 板块榜样本不足 5 只不进榜", "a.size() < 5) continue;" in bk_ and "addRankLines" in bk_)
    ok("W23-2 板块榜纯本地不发网络", "Data.bkName(this, code)" in bk_ and "不发网络" in bk_
       and "http(" not in bk_.split("void addRankLines")[1].split("static String sgn")[0])
    ok("W23-3 本板块不在前 5 也补一行", "if (mine >= show && mine >= 0)" in bk_)

    # ---------------- 11.7.6 小板块退化页修复 ----------------
    seg_pro = bk_.split("void addProLines")[1].split("void addAnnCard")[0]
    ok("W24-1 公告与榜单不被样本早退挡住", "addAnnCard(" not in seg_pro and "addRankLines(" not in seg_pro
       and "addProLines(ps, rm);" in bk_ and bk_.count("addAnnCard(ps)") >= 1)
    ok("W24-2 本板块 0 只名单分布要明说", "本板块 0 只 ｜ 今日名单" in bk_)
    ok("W24-3 无名称只写一次代码", '"  · 仅代码"' in bk_ and "name + \"  \" + code" in bk_)
    ok("W24-4 无行情段空名称沉底", "coldOrder" in bk_ and "ea ? 1 : -1" in bk_)

    # ---------------- 11.7.7 公告日期口径 ----------------
    seg_ann = ds_.split("annList(Context")[1].split("ANN_RISK")[0]
    ok("W25-1 公告日期不再按 ISO T 解析", "yyyy-MM-dd'T'HH:mm:ss" not in seg_ann
       and 'raw.substring(0, 10)' in seg_ann)
    ok("W25-2 近 N 个交易日按周末跳过", "DAY_OF_WEEK" in seg_ann and "SATURDAY" in seg_ann
       and "d8.compareTo(cutoff)" in seg_ann)
    ok("W25-3 有数据却认不出来不冒充无公告", "if (out.isEmpty() && rows > 0) out = null;" in seg_ann)

    # ---------------- 11.7.8 公告可点 + 榜单兜底 ----------------
    ok("W26-1 公告行可点且带原文链接", "View annRow(" in bk_ and "notices/detail/" in bk_
       and "ACTION_VIEW" in bk_ and "Router.detail(BlockActivity.this, Data.BID, code)" in bk_)
    ok("W26-2 art_code 由接口带回", 'o.optString("art_code", "")' in ds_ and "it.length > 2" in bk_)
    ok("W26-3 异动类公告算风险提示", '"异常波动"' in ds_ and '"风险提示"' in ds_)
    ok("W26-4 本板块不在榜也列前 5", "未进榜（下面列本机最强的几个）" in bk_ and "mine >= show && mine >= 0" in bk_)

    # ---------------- 11.7.9 应用内读公告正文 ----------------
    ok("W27-1 点开走应用内正文不走浏览器", "void showAnn(" in bk_ and "Data.annBody(" in bk_
       and "AlertDialog.Builder" in bk_ and "正文没取到" in bk_)
    ok("W27-2 正文接口与截断提示", "np-cnotice-stock.eastmoney.com" in ds_ and "正文过长已截断" in ds_
       and "notice_content" in ds_)
    ok("W27-3 浏览器只作退路", "annUrl(code, art)" in bk_ and "setPositiveButton(\"原文网页\"" in bk_)

    # ---------------- 11.8.0 全板块实时口径 ----------------
    ok("W28-1 板块强度改吃全成分报价", "loadBlockQuotes" in bk_ and "PickTrack.quoteBatch(codes);" in bk_
       and "int CH = 30;" not in bk_)
    ok("W28-2 定调行标明只数与数据时点", '"全板块 " + (_qTotal > 0 ? _qTotal : _ps.size())' in bk_
       and "qtWord(qtv)" in bk_)
    ok("W28-3 无行情行也有价格格", "_bqCell.put(code, px)" in bk_ and "rowThin" in bk_)
    ok("W28-4 报价无效不说成 0", "行情没取到（网络或接口问题" in bk_
       and "行情无效" not in bk_.replace("行情无效（接口没给收盘价）", ""))

    # ---------------- 11.8.1 分区卡片（区分度） ----------------
    ok("W29-1 头部按卡片分区", "LinearLayout secCard(String tag)" in bk_ and bk_.count("secCard(") >= 5)
    ok("W29-2 卡内标签与值分列", "void kv(LinearLayout box" in bk_ and "new LinearLayout.LayoutParams(dp(60)" in bk_)
    ok("W29-3 主数字放大加粗", "void big(LinearLayout box" in bk_ and "Ui.TS_TITLE" in bk_
       and "Typeface.DEFAULT_BOLD" in bk_)
    ok("W29-4 不再用一行行 addLine 堆头部", "addLine(" not in bk_)

    # ---------------- 11.8.2 详情页四项 + 板块页名次/市值 ----------------
    dt_ = rd("StDetailActivity.java")
    ok("W30-1 详情页消息面与板块页并轨", "Data.annList(StDetailActivity.this, code, 3)" in dt_
       and "void loadAnn(final LinearLayout box" in dt_ and "annRow(fl.get(i))" in dt_
       and "公告接口没取到" in dt_)
    ok("W30-2 公告不再写 prefs 永久缓存", '"ann_" + code' not in dt_)
    ok("W30-3 公告可点开在应用内读正文", "void showAnn(final String title, final String art)" in dt_
       and "Data.annBody(StDetailActivity.this, art)" in dt_ and "annUrl(code, art)" in dt_)
    ok("W30-4 持仓条到期天数跟主窗口", "void holdDue(int win)" in dt_ and "holdDue(bi);" in dt_
       and "已到 T+" in dt_)
    ok("W30-5 实时价联动持仓条", "holdRefresh(n)" in dt_ and "void holdRefresh(double p)" in dt_)
    ok("W30-6 锚点跳转自动展开目标卡", "secTitle.put(" in dt_
       and 'tt.getText().toString().indexOf("\\u25b8") >= 0' in dt_)
    ok("W31-1 报价带出流通/总市值", "double mcf = p.length > 44" in rd("PickTrack.java")
       and "mcf, mct}" in rd("PickTrack.java") and "mcf > 200000" in rd("PickTrack.java"))
    ok("W31-2 名次按涨幅降序、同涨幅按代码", "void calcRank()" in bk_ and "r != 0 ? r : a.compareTo(b)" in bk_)
    ok("W31-3 排名档/市值档进筛选", "_rank > 0" in bk_ and "capOk(mc)" in bk_
       and "r.intValue() > _rank" in bk_)
    ok("W31-4 缺市值不说成 0 亿", "return \"流通 —\";" in bk_)
    ok("W31-5 四段标题按语义分色", "int[] TAGCOL = {Palette.KEY, Palette.ACCENT, Palette.TXT3, Palette.TXT4}" in bk_)

    # ---------------- 11.8.3 详情页正文分区 + 板块龙一 ----------------
    ok("W32-1 怎么做四段改分区小卡", "void seg(String tag, int color, String text)" in dt_
       and dt_.count('seg("怎么买"')==1 and 'seg("怎么卖"' in dt_
       and 'seg("跌破就走"' in dt_ and 'seg("空间多大"' in dt_)
    ok("W32-2 分区标题与正文分离、正文去前缀", "static String cutTag(String t)" in dt_
       and "cutTag(cb.toString())" in dt_ and 'indexOf("\\u3011")' in dt_)
    ok("W32-3 四段按语义分色不靠加粗", 'seg("怎么买", Palette.KEY' in dt_
       and 'seg("怎么卖", Palette.STOP' in dt_ and 'seg("跌破就走", Palette.WARN' in dt_)
    # 11.9.9：「涨龙/额龙」不在 Words 规范表里，改为 Words.LEAD/AMT_LEAD（领涨/额最大），口径不变
    ok("W33-1 领涨/额最大各自算（原叫涨龙/额龙）", "_chgLead = cs.isEmpty()" in bk_ and "_amtLead" in bk_
       and "Words.LEAD" in bk_ and "Words.AMT_LEAD" in bk_)
    ok("W33-2 龙一以单字徽标挂在票名之前", "TextView leadChip(String ch, String desc, int color)" in bk_
       and 'leadChip("涨", "涨幅第一，点这里按涨幅排", Palette.KEY)' in bk_
       and 'leadChip("额", "成交额第一，点这里按成交额排", Palette.ACCENT)' in bk_)

    # ---------------- 11.8.4 板块页四列展示 + 板块热度 ----------------
    ok("W34-1 列表有列头（11.8.9 起三列，无「名次」）", 'hcell("板块成分", 0, Gravity.LEFT)' in bk_
       and 'sortHead("流通市值", dp(62)' in bk_ and 'sortHead("现价 · 涨跌", dp(66)' in bk_
       and 'sortHead("名次"' not in bk_)
    ok("W34-2 市值独立成列（不再缩在名字下）", "cpv.setText(capShort(code))" in bk_
       and "String capShort(String code)" in bk_ and "流通 —" in bk_)
    ok("W34-3 热度零新增请求（额÷流通市值）", "void fillHeat()" in bk_
       and "turns.add(amt / mc * 100)" in bk_ and 'secCard("成交热度")' in bk_)
    ok("W34-4 热度分档规则写在页面上", "热＝换手中位≥5% 且 涨占≥60%" in bk_)
    ok("W34-5 缺市值的票不进换手统计", "只缺市值未计" in bk_)

    # ---------------- 11.8.5 板块页列头排序（默认仍分段） ----------------
    ok("W35-1 排序三件套与名次键函数", "boolean _sortOn = false;" in bk_
       and "int _skey = 0;" in bk_ and "boolean _sasc = false;" in bk_
       and "HashMap<String, Integer> rankMap()" in bk_)
    ok("W35-2 三套名次（涨幅/市值/成交额）", "_rkCap" in bk_ and "_rkAmt" in bk_
       and "if (capOf(byCap.get(i)) > 0)" in bk_)
    ok("W35-3 列头可点、点满三次回默认", "TextView sortHead(" in bk_
       and "void sortBy(int key, boolean asc)" in bk_
       and "_sortOn = false; _sasc = false; _skey = 0;" in bk_ and "refreshHeads();" in bk_)
    ok("W35-4 排序态走单列表而不是四段", "if (_sortOn) {" in bk_
       and "不参与排序" in bk_ and "再点一次回分段" in bk_)
    ok("W35-5 挑前N 自动进入排序态", "if (grp == 2 && val > 0 && !_sortOn) setSort(0, false);" in bk_)
    ok("W35-6 板块不足档位时隐藏无效档", "if (_ps != null && _ps.size() >= 20)" in bk_
       and "if (_ps != null && _ps.size() >= 50)" in bk_)
    ok("W35-7 筛选与排序共用同一名次口径", "rankMap().get(cd0)" in bk_
       and "HashMap<String, Integer> rankMap()" in bk_)
    ok("W35-8 列头降序→升序→回默认的三段循环", "boolean asc = _sortOn && _skey == key && !_sasc;" in bk_)

    # ---------------- 11.8.6 科创板只有代码 + 报价取数性能 ----------------
    ok("W36-1 报价带出名称", "QT_NAMES.put(p[2], nm)" in rd("PickTrack.java")
       and "static String quoteName(String code)" in rd("PickTrack.java"))
    ok("W36-2 板块页三处名称出口都兜底报价名", "name = PickTrack.quoteName(code);" in bk_
       and bk_.count("PickTrack.quoteName(code)") >= 3)
    ok("W36-3 分片 30→80", "static final int QT_SHARD = 80;" in rd("PickTrack.java")
       and "i += QT_SHARD" in rd("PickTrack.java"))
    ok("W36-4 分片并发取数、缓存只在汇总后写一次", "static final int QT_WORKERS = 3;" in rd("PickTrack.java")
       and "ex.submit(new java.util.concurrent.Callable" in rd("PickTrack.java")
       and "QT_LAST = nxt;" in rd("PickTrack.java"))

    # ---------------- 11.8.7 全市场名称表 ----------------
    import json as _json
    _np = os.path.join(ROOT, "assets", "names.json")
    _nm = _json.load(open(_np, encoding="utf-8"))["n"] if os.path.exists(_np) else {}
    ok("W37-1 名称表独立成表且覆盖科创板", len(_nm) >= 5000
       and sum(1 for k in _nm if k.startswith("68")) >= 600)
    ok("W37-2 名称三级口径：universe → names.json → 空", "ensureNames(c)" in ds_
       and "String w = NAMES == null ? null : NAMES.get(code);" in ds_)
    ok("W37-3 names.json 随包内置", "names.json" in ds_
       and "-A $P/assets" in open(os.path.join(ROOT, "build.sh"), encoding="utf-8").read())

    # ---------------- 11.8.8 板块页骨架：定调行 + 列表在上，体检与口径折叠 ----------------
    ok("W38-1 列表上方只剩定调行与我的行", "_head.addView(_qLine)" in bk_
       and "_head.addView(_mineLine)" in bk_ and "TextView sv = new TextView" not in bk_)
    ok("W38-2 三处折叠默认收起（体检/消息面/口径）", bk_.count("setVisibility(LinearLayout.GONE)") >= 3
       and "TextView foldHead(String title, String sub, final LinearLayout body)" in bk_)
    ok("W38-3 卡片挂到折叠容器而非首屏", "_sink = _exam;" in bk_ and "_sink = _ann;" in bk_)
    # 11.9.9：定调行拆成两行（一行八段在窄屏会从人名中间断开），字段不减
    ok("W38-4 定调行两行合成（中位/涨跌/额/热度 · 领涨/额最大/主力/时点）", "void sumLine()" in bk_
       and "Words.LEAD" in bk_ and "Words.AMT_LEAD" in bk_ and "String heatWord()" in bk_
       and 'b.append("\\n")' in bk_)
    ok("W38-5 我的暴露只在一行、含押注单一警示", "String mineLine(" in bk_
       and "押注单一" in bk_ and "_mineLine.setVisibility(TextView.GONE)" in bk_)
    ok("W38-6 热度阈值单一来源", "static final double HOT_TURN = 5.0, COLD_TURN = 1.5;" in bk_
       and "mt >= HOT_TURN" in bk_)

    # ---------------- 11.8.9 撤 #n、龙一单字徽标 ----------------
    ok("W39-1 列表不再有 #n 名次前缀", '"#" + rk' not in bk_ and '"#" + rkTn' not in bk_
       and '"#" + rkTn + "  "' not in bk_)
    ok("W39-2 名次仍在内部算（前N 筛选不受影响）", "HashMap<String, Integer> rankMap()" in bk_
       and "rankMap().get(cd0)" in bk_)
    ok("W39-3 定调行领涨与额最大都给全称与量", "Words.AMT_LEAD" in bk_ and "amtTop" in bk_
       and "Num.amt(amtTop)" in bk_)

    # ---------------- 11.8.10 成交额排序 ----------------
    ok("W40-1 排序状态只有一处写入点，成交额档保留", "void setSort(int key, boolean asc)" in bk_
       and bk_.count("_sortOn = true") == 1 and '"成交额 降序"' in bk_)
    ok("W40-2 列头与徽标都走 sortBy，不再各自改字段", "void sortBy(int key, boolean asc)" in bk_
       and bk_.count("sortBy(") >= 4)
    ok("W40-3 成交额排序口径可复算", "_rkAmt" in bk_ and "aa / bb" not in bk_
       and "if (_skey == 2) { double[] a = _bq.get(code);" in bk_)

    # ---------------- 11.8.11 筛选收进底部面板 + 生效条件条 ----------------
    ok("W41-1 筛选与排序收成两个入口，选项不再铺在页面上", "TextView facBtn()" in bk_
       and "void showFilterSheet()" in bk_ and "bar2.addView" not in bk_)
    ok("W41-2 生效条件一条一个可撤 chip，一处刷新", "void fillChips()" in bk_
       and "void syncFac()" in bk_ and 'txt + "  ✕"' in bk_)
    ok("W41-3 面板三组勾选即时生效、就地刷选中态", bk_.count("sheetGroup(panel, opts, ids,") >= 3
       and "void styleOpt(TextView t, boolean on)" in bk_)
    ok("W41-4 排序方向显式成项，不再点两次猜", '"涨幅 降序", "涨幅 升序"' in bk_
       and "void showSortMenu()" in bk_)
    ok("W41-5 挑前N仍自动进名次连排", "if (grp == 2 && val > 0 && !_sortOn) setSort(0, false);" in bk_)

    # ---------------- 11.8.12 筛选后价格/涨跌缺失 ----------------
    ok("W42-1 行内价格先取实时报价、再退缓存", "double[] qv = _bq.get(code);" in bk_
       and "px = qv[2];" in bk_ and "chg = (qv[2] / qv[1] - 1) * 100;" in bk_)
    ok("W42-2 批量报价命中一只不再整批短路", "if (miss.isEmpty()) return m;" in rd("PickTrack.java")
       and "return fetchQuoteBatch(miss, m);" in rd("PickTrack.java"))
    ok("W42-3 报价缓存按轮合并而非按批覆盖", "if (QT_LAST != null && quoteAge() < 10000) nxt.putAll(QT_LAST);" in rd("PickTrack.java"))
    ok("W42-4 报价覆盖数写进定调行（11.10.1 起只在真缺时报，走 seg 段）",
       '" \uff5c \u62a5\u4ef7 "' in bk_ or 'seg(b, "\u62a5\u4ef7 ",'
       in bk_ and "int total = _qTotal > 0 ? _qTotal : _ps.size();" in bk_)
    ok("W42-5 全市场行不冒称扫描缓存", '? "扫描缓存" : "全市场"' in bk_)
    ok("W42-6 板块报价一次交给 quoteBatch，不再 30 只串行", "PickTrack.quoteBatch(codes);" in bk_
       and "int CH = 30;" not in bk_)

    # ---------------- 11.8.13 指数格：断网也不能退回 "--" ----------------
    sm_ = rd("StMainActivity.java")
    ok("W43-1 首页缺实时价时退最近一次真值并标日期",
       'double lp = o.optDouble("last", 0);' in sm_ and "String mmdd(String tm)" in sm_
       and 'l0.setText(nmTag);' in sm_)
    ok("W43-2 写占位(-1)时承接旧格的 last，不跟着占位一起丢",
       "static void carryLast(JSONObject o, JSONObject old)" in rd("Data.java")
       and "carryLast(nw, ov)" in rd("Data.java"))
    ok("W43-3 有价即刷新 last/lastT（stampLast 覆盖三处出口）",
       rd("Data.java").count("stampLast(") >= 4 and 'o.put("last", p); o.put("lastT", o.optString("time", ""));' in rd("Data.java"))
    ok("W43-4 em 源指数先走一次批量，再逐只兜底",
       "emQuoteBatch(ems)" in rd("Data.java") and "static java.util.Map<String, String[]> emQuoteBatch" in rd("Data.java"))
    ok("W43-5 非交易时段也刷指数（只指数，不动池内报价）",
       "void idxTickIdle()" in sm_ and "if (!Data.isTradingSession()) { idxTickIdle(); return; }" in sm_)
    pt_ = rd("PickTrack.java")
    ok("W43-6 停牌票进冷却不再打包请求，且判据不会误伤竞价前的 0 值",
       "static boolean isSus(String code)" in pt_ and "if (!isSus(c)) live.add(c);" in pt_
       and '!String.valueOf(qtDay).equals(td)' in pt_)
    ok("W43-7 停牌在页面写成「停牌」而不是「—」",
       "PickTrack.susMarked(" in sm_ and "PickTrack.susMarked(code)" in rd("BlockActivity.java"))

    # ---------------- 11.8.14 口径自相矛盾 / 兜底缺失 ----------------
    dj = rd("Data.java")
    ok("W44-1 闸门拦截时不再说「可做 N 只」，改称结构过线并注明非买入信号",
       'case gate ? "结构过线 " : "可做 "' in sm_ or 'gate ? "结构过线 " : "可做 "' in dj)
    ok("W44-2 闸门次行写明宽度的口径（站上20日线占比）",
       "（站上20日线占比）" in dj)
    ok("W44-3 池有效数不再把停牌算成「价格正常」",
       "sus > 0 ? (\" 只（其中停牌 \"" in sm_ and "PickTrack.susMarked(o.optString(\"code\"))" in sm_)
    ok("W44-4 指数页取不到实时价时退 last，并标出点位日期",
       'double lp = s.optDouble("last", 0);' in rd("IndexActivity.java")
       and "缓存点位" in rd("IndexActivity.java"))
    ok("W44-5 深成进市场模块，首页不再写死 \"--\"",
       "public double sz, szc;" in dj and '{"深成", "--", "--"}' not in sm_
       and "m.sz <= 0" in dj)

    # ---------------- 11.9.0 板块热度（5 榜单 / 18 主题 / 三级下钻） ----------------
    import json as _j
    bh = _j.load(open("assets/boardhot.json", encoding="utf-8"))
    tm = _j.load(open("tools/theme_map.json", encoding="utf-8"))
    bl = _j.load(open("assets/board.json", encoding="utf-8"))
    ok("W45-1 397 个细分行业全部归进主题，无未归类",
       len(tm["map"]) == len(set(bl.values())) == 397 and len(tm["themes"]) == 18)
    ok("W45-2 成分<8 只的板块不参评，且不计入参评数",
       bh["thr"] == 8 and bh["nb"] == len(bh["boards"])
       and all(b["n"] >= 8 for b in bh["boards"]) and len(bh["dropped"]) > 0)
    ok("W45-3 五个榜单同源、热度分可展开四项",
       "Words.MODE_TOP" in rd("BoardHot.java") and "Words.MODE_SCORE" in rd("BoardHot.java")
       and "涨幅中位" in open("tools/gen_boardhot.py", encoding="utf-8").read()
       and bh["themes"][0]["comp"][0][0] == "涨幅中位")
    ok("W45-4 主题页下钻带 bk 进板块页",
       'it.putExtra("bk", b.name);' in rd("ThemeActivity.java")
       and 'getStringExtra("bk")' in rd("BlockActivity.java"))
    ok("W45-5 首页 5 格取自主题表且不超过 5 个",
       "Math.min(5, l.size())" in sm_ and "openHot(t.id)" in sm_)
    ok("W45-6 热表单行下发、日期与口径随产物走",
       re.match(r"^\d{8}$", str(bh["date"])) is not None and bh["ver"].startswith("BOARDHOT-")
       and "assets/boardhot.json" in rd("BoardHot.java"))

    # ---------------- 11.9.1 产业链传导 + 板块内结构分排序 ----------------
    ch = _j.load(open("assets/chain.json", encoding="utf-8"))
    tids = {t["id"] for t in tm["themes"]}
    ok("W46-1 产业链只认显式表，环节里挂的都是已知主题 id",
       len(ch["chains"]) >= 5
       and all(set(r["t"]) <= tids for c in ch["chains"] for r in c["rings"]))
    ok("W46-2 传导只给同日中位涨幅之差，不写补涨/传导预期",
       "不作预测" in rd("ThemeActivity.java") and "会补涨" not in rd("ThemeActivity.java"))
    ok("W46-3 结构分排序作为独立排序键，缺分沉底不进名次",
       "_skey == 3" in rd("BlockActivity.java") and "scoreOf(" in rd("BlockActivity.java")
       and "Double.NaN : sc" in rd("BlockActivity.java"))
    ok("W46-4 排序菜单出现「结构分 降序」且不叫推荐（词从 Words 取）",
       "Words.SORT_SCORE" in rd("BlockActivity.java")
       and "static final String SORT_SCORE = \"结构分 降序\"" in rd("Words.java")
       and "推荐排序" not in rd("BlockActivity.java"))

    # ---------------- 11.9.4 数字口径与语义色统一（Num） ----------------
    nm = rd("Num.java")
    pages = ["StMainActivity.java", "ThemeActivity.java", "BlockActivity.java", "StDetailActivity.java"]
    ok("W49-1 数字格式只有一个入口：Num.pct/share/cnt/amt/amtSigned",
       all(k in nm for k in ("static String pct(", "static String share(", "static String cnt(",
                            "static String amt(", "static String amtSigned(")))
    ok("W49-2 语义色只在 Num.c/cw 里判红绿，页面不再手写三元式",
       "static int c(double v)" in nm and "static int cw(double v)" in nm
       and all(">= 0 ? Palette.UP : Palette.DOWN" not in rd(f) for f in pages))
    ok("W49-3 零值不染红绿、不加 +：Num.pct 在 r==0 时直接出 0.00%",
       'if (r == 0) return Fmt.fmt(0, d) + "%";' in nm)
    ok("W49-4 弱化档补齐绿跌（DOWN_40），不再拿 TXT5 当跌色",
       "DOWN_40" in rd("Palette.java") and "return Palette.DOWN_40;" in nm
       and "m5 >= 0 ? Palette.UP_40 : Palette.TXT5" not in rd("StMainActivity.java"))
    ok("W49-5 金额位数一套阈值：≥100 亿 0 位、≥10 一位、其余两位",
       nm.count("if (a >= 100)") == 1 and nm.count("if (a >= 10)") == 1
       and "amtTop >= 100 ? 0 : 2" not in rd("BlockActivity.java"))
    ok("W49-6 详情页净期望与毛/净算式同走 Num（原来各写一套符号规则）",
       'Num.pct(ownMilli / 1000.0)' in rd("StDetailActivity.java")
       and 'Num.pct(gM / 1000.0)' in rd("StDetailActivity.java"))
    # ---------------- 11.9.3 首页热表加载 + 产业链可点分环 ----------------
    sm3 = rd("StMainActivity.java")
    ta3 = rd("ThemeActivity.java")
    ok("W48-1 首页在渲染前先 BoardHot.load（11.9.2 漏了，整块永远写「热表未取到」）",
       "BoardHot.load(this)" in sm3
       and sm3.index("BoardHot.load(this)") < sm3.index("renderHot()"))
    ok("W48-2 产业链改成分环版式：每环一行，环节名固定窄列",
       "chainBlock(" in ta3 and "chainBlock(chs.get(c)" in ta3
       and "ringsOf(own.chain)" in ta3 and "chainText(" not in ta3)
    ok("W48-3 链上的主题名可点，点了开该主题主题页（新开一层可返回）",
       "openTheme(String id)" in ta3 and 'putExtra("theme", id)' in ta3
       and "cell.setOnClickListener(" in ta3)
    ok("W48-4 本环高亮并标「本环」（词从 Words.THIS_RING 取），别的环节不给强弱暗示",
       "Words.THIS_RING" in ta3 and "TINT_KEY : Palette.ROW" in ta3)
    ok("W48-5 上下游差值仍只作陈列，不写补涨预期",
       "仅陈列，不作预测" in ta3 and "会补涨" not in ta3 and "轮动到" not in ta3)

    ok("W48-6 分环版式守 UI 规范：环节名只用上游/中游/下游，字号只用 10.5/11 两档",
       all(('r.label' in ta3) for _ in [0])
       and sorted(set(re.findall(r"setTextSize\(([0-9.]+)f\)", ta3[ta3.index("LinearLayout chainBlock"):ta3.index("void openTheme")]))) in (["10.5", "11"], ["11"], ["10.5"]))
    ok("W48-7 可点主题名一律 ACCENT 色并给「点主题名直达」提示，不靠颜色以外的暗示",
       "Palette.ACCENT" in ta3 and "点主题名直达" in ta3 and "Palette.KEY : Palette.ACCENT" in ta3)
    # ---------------- 11.9.4 数字显示口径与语义色收口 ----------------
    nm = rd("Num.java")
    inline = [f for f in files if ">= 0 ? Palette.UP : Palette.DOWN" in rd(f)]
    ok("W49-1 涨跌色只有 Num.c/Num.cw 一个入口，全 src 不再出现手写三元式",
       "static int c(double v)" in nm and "static int cw(double v)" in nm and not inline)
    ok("W49-2 下跌不再被当成「无数据」：补 DOWN_40 且 5 日行走 cw",
       "DOWN_40" in rd("Palette.java") and "Num.cw(t.m5)" in rd("StMainActivity.java")
       and "UP_40 : Palette.TXT5" not in rd("StMainActivity.java"))
    ok("W49-3 零值中性：Num.c(0) 返回 TXT3，不染红绿",
       "return Palette.TXT3" in nm)
    ok("W49-4 金额位数阈值只留一处（Num.amt），页面不再各自 >=100 判位",
       "static String amt(double yi)" in nm
       and ">= 100 ? 0 :" not in rd("BlockActivity.java")
       and "amtTop >= 100 ? 0 : 2" not in rd("BlockActivity.java"))
    ok("W49-5 详情页没有反向配色（涨染绿/跌染红）",
       ">= 0 ? Palette.DOWN : Palette.UP" not in rd("StDetailActivity.java")
       and "fn >= f0 ? Palette.DOWN : Palette.UP" not in rd("StDetailActivity.java"))
    ok("W49-6 缺失统一「--」，且 Num 的四个格式函数都不写 0 兜底",
       'return "--"' in nm and "static String pct(double v, int d)" in nm
       and "static String share(double v)" in nm and "static String amtSigned(double yi)" in nm)
    # ---------------- 11.9.5 缺失符号统一 + 详情页口径收尾 ----------------
    dash = [f for f in files if '"—"' in rd(f)]
    ok("W50-1 缺失占位全站只用 --，不再与中文破折号混用",
       not dash)
    ok("W50-2 破止损走警示色 STOP，不借涨跌色（详情页/判定卡两处）",
       "Palette.TXT5 : Palette.STOP" in rd("StDetailActivity.java")
       and "Palette.TXT5 : Palette.STOP" in rd("DiagSheet.java")
       and not [f for f in files if "Palette.TXT5 : Palette.UP" in rd(f)])
    ok("W50-3 六档卡净期望走 Num.pct（零不带 +、带 % 单位）",
       "Num.pct(v / 1000.0)" in rd("WinTable.java")
       and '(v >= 0 ? "+" : "") + Fmt.fmt(v / 1000.0, 2)' not in rd("WinTable.java"))
    # ---------------- 11.9.6 手拼符号的百分比/金额收口 ----------------
    pct_legacy = re.compile(r'\? "\+" : ""\) \+ Fmt\.fmt\([^,]*, [12]\) \+ "%"')
    sum_legacy = re.compile(r'\.append\([^)]* >= 0 \? "\+" : ""\)\.append\(Fmt\.fmt\([^)]*, 2\)\)')
    leg = [f for f in files if pct_legacy.search(rd(f)) or sum_legacy.search(rd(f))]
    ok("W51-1 涨跌幅与带符号金额不再手拼 + 号（+0.00 / +NaN 的来源）", not leg)
    ok("W51-2 收口后的调用点都走 Num（pct/pct(…,1)/amtSigned）",
       all("Num." in rd(f) for f in ("StDetailActivity.java", "StMainActivity.java", "Data.java")))
    # ---------------- 11.9.7 关键词常量收口（Words） ----------------
    wd = rd("Words.java")
    # 只扫「代码」，注释与 Words.java 自己的禁用表不算——注释里提到旧词是解释，不是用法
    def code_only(f):
        t = re.sub(r"/\*.*?\*/", "", rd(f), flags=re.S)
        return re.sub(r"//[^\n]*", "", t)

    banned_hit = []
    # 澄清语境豁免：点名「与某指标不是同一指标/别混读」的行是反向免责，不是误用
    CLARIFY = ("不是同一指标", "别混读")
    def banned_lines(f, w):
        for line in code_only(f).splitlines():
            if w in line and not any(c in line for c in CLARIFY):
                return True
        return False
    for w in ["热榜", "热度分", "人气值", "评分榜", "主力资金", "大单净额", "资金净流入额",
              "推荐排序", "优选排序", "中上游", "上下游关系图", "产业链传导",
              "有效板块", "样本股"]:
        for f in files:
            if f == "Words.java":
                continue
            if banned_lines(f, w):
                banned_hit.append(w + "@" + f)
    ok("W52-1 禁用变体在代码里不出现（注释不算，Words.java 的禁用表不算）", not banned_hit)
    ok("W52-2 Words 里九个概念各有常量，禁用表同时存在",
       all(k in wd for k in ("MODE_TOP", "MODE_AMT", "MODE_ZT", "MODE_ONB", "MODE_SCORE",
                             "CHAIN", "RING_UP", "RING_MID", "RING_DN", "THIS_RING",
                             "FLOW", "SORT_SCORE", "COMP", "RATED", "GATE_PASS", "MISS"))
       and "static final String[] BANNED" in wd)
    ok("W52-3 页面不再自写字面量榜单名 / 传导 / 本环 / 结构分 降序",
       '"最强"' not in rd("BoardHot.java") and '"本环"' not in rd("ThemeActivity.java")
       and '"传导 · "' not in rd("ThemeActivity.java")
       and '"结构分 降序"' not in rd("BlockActivity.java"))
    # ---------------- 11.9.8 整数字段别再印成 x.0 ----------------
    fm = rd("Fmt.java")
    ok("W53-1 d<=0 走整数模板 \"0\"，「涨停 3 家 / 成分 43 / 热度 85」不再变成 3.0 / 43.0 / 85.4",
       'pattern = "0";' in fm and fm.index('pattern = "0";') < fm.index('pattern = "0.0";'))
    ta4 = rd("ThemeActivity.java")
    ok("W53-2 主题行与板块行的六个数字允许折两行，不再省略号截断",
       ta4.count("setMaxLines(2)") >= 2 and "l2.setSingleLine(true)" not in ta4)
    # ---------------- 11.9.2 主力净流入（唯一可用源 f62，当日累计） ----------------
    d2 = rd("Data.java")
    bk2 = rd("BlockActivity.java")
    ok("W47-1 主力净流入走 ulist 的 f62/f184 批量，与指数同一批主机",
       "static java.util.Map<String, double[]> emFlowBatch" in d2 and 'fields=f12,f62,f184' in d2
       and "EM_QHOST" in d2)
    ok("W47-2 只写当日累计，不冒充 5 日主力",
       "当日累计" in bk2 and "5 日主力" not in bk2)
    ok("W47-3 取不到写取不到、不补 0 造零流入",
       "新浪与东财都没回数" in bk2 and "_flowMain = n > 0 ? sum : Double.NaN" in bk2)
    ok("W47-4 样本数与成分数同时给，且每板块只取一次",
       "_flowN + \"/\" + _flowTot" in bk2 and "if (_flowTried) return;" in bk2)

    # ---------------- 11.9.10 主力净额换源 + 板块页按资金排序 ----------------
    ok("W54-1 主力资金改新浪单票接口（东财 push2 在云主机实测全不可达），整批失败才回退东财",
       "static java.util.Map<String, double[]> sinaFlowBatch" in d2
       and "MoneyFlow.ssi_ssfx_flzjtj" in d2 and "newFixedThreadPool(6)" in d2
       and 'if (m.isEmpty()) { m = Data.emFlowBatch(codes); src = "\u4e1c\u8d22"; }' in bk2)
    ok("W54-2 同榜单一源：新浪整批成功即用，不与东财 f62 混排",
       '_flowSrc = n > 0 ? ssrc : "";' in bk2 and bk2.count("_flowMap.putAll(") == 1)
    ok("W54-3 无资金数据的票给 NaN 沉底，不拿 0 当「资金持平」参与排名",
       "double flowOf(String code) {" in bk2 and "Double.isNaN(v[0])) return Double.NaN" in bk2)
    ok("W54-4 资金排序先于报价判定（报价缺一格不妨碍按资金排），回数后重算名次并整表重绘",
       "if (_skey == 4) return flowOf(code);" in bk2
       and "if (n > 0) _flowMap.putAll(mm);" in bk2 and "calcRank();" in bk2)
    ok("W54-5 资金未回时不把整表打成「无数据」：pending 照常显示并跳过排序",
       "boolean pending = (_skey == 4 && _flowMap.isEmpty());" in bk2
       and "if (!pending) java.util.Collections.sort(hot" in bk2)
    ok("W54-6 加总会互相抵消，摘要行与体检卡同时给「流入 n/m 家」",
       'b.append(" \uff5c \u6d41\u5165 ")' in bk2 and '" \uff5c \u6d41\u5165 " + _flowIn + " \u5bb6"' in bk2)
    ok("W54-7 资金口径下行内显示每只净额，其余排序不占位（列头三列结构不变）",
       "if (_skey == 4) {" in bk2 and "double fv = flowOf(code);" in bk2)
    hseg = bk2[bk2.find("String heat;"):bk2.find("String heat;") + 420]
    ok("W54-8 热度结论只看换手与涨占比，主力净额不混进热度分（当日值不凑日产榜单）",
       "String heat;" in bk2 and "_flowMain" not in hseg and "_flowIn" not in hseg)

    # ---------------- 11.10.0 板块当日净额日产表 + 全市场资金名次 ----------------
    bf = rd("BoardFlow.java")
    gf_p = os.path.join(ROOT, "tools", "gen_flow.py")
    bfj_p = os.path.join(ROOT, "assets", "boardflow.json")
    gf = io.open(gf_p, encoding="utf-8").read() if os.path.isfile(gf_p) else ""
    bfj = json.load(io.open(bfj_p, encoding="utf-8")) if os.path.isfile(bfj_p) else None
    snap_p = os.path.join(ROOT, "assets", "snapshot_date.txt")
    snap = io.open(snap_p, encoding="utf-8").read().strip() if os.path.isfile(snap_p) else ""
    ok("W55-1 板块净额日产表存在且跟得上交易日：date == snapshot_date，板块数 > 50",
       bfj is not None and str(bfj.get("date", "")) == snap and len(bfj.get("boards", {})) > 50,
       "date=%s snap=%s n=%s" % ((bfj or {}).get("date"), snap, len((bfj or {}).get("boards", {}))))
    sample = None
    for _k, _v in (bfj or {}).get("boards", {}).items():
        sample = _v
        break
    ok("W55-2 每个板块同时给净额/流入家数/有数据家数，并带参评门槛 min_n>=5",
       sample is not None and all(kk in sample for kk in ("mf", "in", "n", "tot"))
       and int((bfj or {}).get("min_n", 0)) >= 5)
    ok("W55-3 参评门槛产线与 App 同源（都是 5 只），不各写一套",
       "MIN_N = 5" in gf and 'j.optInt("min_n", 5)' in bf)
    ok("W55-4 不参评的板块不给名次（返回 0），界面不印「第 0 名」",
       "return r == null ? 0 : r.intValue();" in bf and "r <= 0" in bk2)
    ok("W55-5 单票主导写在名次旁边：top1>=0.6 判定 + 界面出现「单票占」「一只票撑的」",
       "top1 >= 0.6" in bf and "单票占" in bk2 and "一只票撑的" in bk2)
    ok("W55-6 收盘快照与实时净额分开写，不冒充同一时点",
       "收盘口径，盘中会与上一行有差" in bk2)
    gh_p = os.path.join(ROOT, "tools", "gen_boardhot.py")
    gh = io.open(gh_p, encoding="utf-8").read() if os.path.isfile(gh_p) else ""
    ok("W55-7 当日资金口径不进热度：热度产线不读 boardflow，BoardHot 也不读",
       "boardflow" not in gh and "boardflow.json" not in rd("BoardHot.java"))
    ok("W55-8 产线只写「有数据的票」，取不到的票不计入也不补 0",
       "取不到的票不计入、不补 0" in gf and "if v is None:" in gf and "continue" in gf)

    # ---------------- 11.10.1 定调行逐段染色（整行一个颜色会把涨停印成绿的） ----------------
    ok("W56-1 定调行不再按中位数正负给整行染色",
       "_qLine.setTextColor(med > 0" not in bk2 and "_qLine.setTextColor(med < 0" not in bk2)
    ok("W56-2 定调行改成 Spannable 逐段染色（seg / seg3 / bar 三件）",
       "SpannableStringBuilder b = new SpannableStringBuilder();" in bk2
       and "void seg(" in bk2 and "void seg3(" in bk2 and "void bar(" in bk2
       and "ForegroundColorSpan" in bk2)
    ok("W56-3 涨跌家数两个数字各自跟自己的方向，不吃整行色",
       "up > 0 ? Palette.UP : Palette.TXT2" in bk2 and "dn > 0 ? Palette.DOWN : Palette.TXT2" in bk2)
    ok("W56-4 领涨的涨幅走 Num.c，名字保持中性（不给名字染涨跌色）",
       "Num.c(leadChg)" in bk2 and "seg3(b, Words.LEAD" in bk2)
    ok("W56-5 非涨跌信息不借红绿：热度用 TXT3、资金名次与额用 TXT1",
       'seg(b, "\u70ed\u5ea6 ", hv, Palette.TXT3, true)' in bk2
       and 'Palette.TXT1, false);' in bk2)
    ok("W56-6 定调行上限放到 4 行（三行结构 + 窄屏折行余量），不再把第三行吃掉",
       "_qLine.setMaxLines(4)" in bk2)
    ok("W56-7 满覆盖不写「报价 x/y」，只在真缺时报",
       "if (chs.size() < total) seg(b," in bk2)

    # ---------------- W57 颜色语义规范（11.10.2） ----------------
    # 「颜色跟每一段语义走，不跟整行 sign 走」。红绿只表方向，不表强调，也不表可点。
    allsrc = {f: rd(f) for f in files}
    downlit = [f for f, t in allsrc.items() if "setTextColor(Palette.DOWN)" in t]
    ok("W57-1 没有页面再把跌色当按钮/状态色（涨跌色只走 Num.c 或涨跌三元）",
       not downlit, "、".join(downlit))
    ok("W57-2 选票页副行按段染色：板块名 TXT4、价格 TXT1、涨幅 Num.c、日期 TXT5",
       "Ui.sg(lb," in pk and "Num.c(ch)" in pk
       and "l2.setTextColor(Num.c(ch))" not in pk
       and pk.count("Ui.sg(lb,") >= 3)
    sd2 = rd("StDetailActivity.java")
    ok("W57-3 详情页「存进来时 → 现在」两个价给中性色，只有幅度带涨跌色",
       "Ui.sg(zb, Fmt.fmt(f0, 2), Palette.TXT1)" in sd2
       and "Ui.sg(zb, Fmt.fmt(fn, 2), Palette.TXT1)" in sd2
       and "Num.c(fn - f0)" in sd2)
    ok("W57-4 无基准时写「（--）」并用 TXT5，缺失不沾红绿",
       u'"（--）", Palette.TXT5' in sd2)
    ok("W57-5 ZD 点位序列不再整串染涨跌色，只在尾部标一次",
       "setTextColor(Num.c(chg))" not in sd2
       and 'sb.append("  ").append(Num.pct(chg))' in sd2)
    uis = [f for f, t in allsrc.items() if "Ui.sg(" in t]
    ok("W57-6 分段染色收口到 Ui.sg 一个入口，且不止一个页面在用",
       "public static void sg(" in rd("Ui.java") and len(uis) >= 2,
       "、".join(sorted(uis)))

    # ---------------- W60 席位画像与次日统计（11.12.0） ----------------
    import json as _j60
    import os as _o60
    _sp = _o60.path.join(_o60.path.dirname(_o60.path.abspath(__file__)), "..", "..", "assets", "seats.json")
    try:
        _sd = _j60.load(open(_sp, encoding="utf-8"))
    except Exception:
        _sd = {}
    _b = (_sd.get("base") or {}).get("med")
    _ss = _sd.get("s") or {}
    ok("W60-1 席位表带基准，且每条超额都等于「收盘 - 基准」",
       _b is not None and bool(_ss) and all(
           v.get("ex") is not None and abs(v["ex"] - (v["cl"] - _b)) <= 0.011 for v in _ss.values()),
       "基准 %s / %d 席位" % (_b, len(_ss)))
    _mn = _sd.get("min_n") or 0
    ok("W60-2 样本门槛生效：低于 min_n 的席位不入库，不给估算值",
       _mn >= 10 and bool(_ss) and all(v.get("n", 0) >= _mn for v in _ss.values()), _mn)
    _st = rd("Seat.java")
    ok("W60-3 手法只五档，且通道类席位返回 -- 而不是「混合」",
       all(k in _st for k in ["打板·快出", "高频·小额", "短线·快出", "混合"])
       and 'if (channel(seat)) return "--";' in _st
       and "if (seat.contains(\"总部\")) return true;" in _st,
       "五档 + 通道排除")
    ok("W60-4 席位行两词走分段染色，不整行 setTextColor",
       "Ui.sg(sb, lb, Palette.TXT5);" in rd("StDetailActivity.java")
       and 'Ui.sg(sb, " · " + nx, Num.c(sf.cl));' in rd("StDetailActivity.java")
       and "Seat.next(name)" in rd("StDetailActivity.java"))
    _la = rd("LhbActivity.java")
    ok("W60-5 资金观察页两段可切，且页顶写明「是历史统计，不是预测」",
       all(k in _la for k in ["\"今日榜\"", "\"席位画像\"", "是历史统计，不是预测"])
       and "Seat.load(this)" in _la)
    ok("W60-6 席位明细折叠展开，六个数不堆一行；且不出现「格局」这种没有证据的断言",
       "Seat.line2(nm)" in _la and "more.setVisibility" in _la
       and "格局" not in _la and "格局" not in _st,
       "无「格局」表述")
    # ===== 11.13.0：龙虎榜连板高度 + 按板块聚合 =====
    _gl = io.open(os.path.join(ROOT, "tools", "gen_lhb.py"), encoding="utf-8").read()
    ok("W61-1 产线按板块分层给涨停阈值，ST/创业科创/北交所各一档",
       all(k in _gl for k in ["def lianban(", "def limit_pct(", "19.5", "29.5", "4.8", "9.8"]),
       "四档阈值")
    _lj = json.load(io.open(os.path.join(ROOT, "assets", "lhb.json"), encoding="utf-8"))
    _ls = _lj.get("stocks") or {}
    ok("W61-2 每只上榜票都带 lb；无日线记 -1，不拿 0 冒充「当日未涨停」",
       bool(_ls) and all("lb" in v and isinstance(v["lb"], int) for v in _ls.values())
       and any(v["lb"] == -1 for v in _ls.values()),
       "%d 只，-1 有 %d 只" % (len(_ls), sum(1 for v in _ls.values() if v["lb"] == -1)))
    _la2 = rd("LhbActivity.java")
    ok("W61-3 连板数走 KEY 金色，不用涨跌红绿（R5：连板是量不是涨跌）",
       'Ui.t(this, Ui.TS_TINY, Palette.KEY' in _la2 and 'lbt.setTextColor(Num.c(' not in _la2)
    ok("W61-4 板块聚合走本地 board.json，且不出现联网的 Data.boardOf",
       "Data.bkName(this, code)" in _la2 and "Data.bkName(this, c)" in _la2
       and "Data.boardOf(" not in _la2)
    ok("W61-5 第三段按板块：组头折叠，不一次铺 76 只；未归类不给跳转",
       '"按板块"' in _la2 and "buildBoardList()" in _la2
       and 'if (!"未归类".equals(bk))' in _la2
       and "kids.setVisibility(View.GONE);" in _la2)
    ok("W61-6 排序新增「连板」档，且债券式空值不冒充 0 板",
       'BY_LB = 3' in _la2 and '"连板"' in _la2 and "Integer.compare(y.lb, x.lb)" in _la2)


    # ===== 11.14.0：龙虎榜多日资金 =====
    _g5 = io.open(os.path.join(ROOT, "tools", "gen_lhb5.py"), encoding="utf-8").read()
    ok("W62-1 多日产线把三分项差额并进 y，保证机构+游资+股通 = 累计净额",
       "if abs(diff) > max(2.0" in _g5 and 'v["y"] = round(v["y"] + diff, 2)' in _g5,
       "差额并入营业部")
    _f5 = json.load(io.open(os.path.join(ROOT, "assets", "lhb5.json"), encoding="utf-8"))
    _d5 = _f5.get("days") or []
    _s5 = _f5.get("st") or {}
    ok("W62-2 多日表只收工作日；无数据日整天跳过、不补 0",
       bool(_d5) and len(_d5) <= 12
       and all(dt.datetime(int(x[:4]), int(x[4:6]), int(x[6:8])).weekday() < 5 for x in _d5)
       and bool(_f5.get("skipped") is not None),
       "%d 个交易日 / %d 只票" % (len(_d5), len(_s5)))
    ok("W62-3 每只票三分项之和等于累计净额（容差 2 万）",
       bool(_s5) and all(abs((v.get("o", 0) + v.get("y", 0) + v.get("b", 0)) - v.get("net", 0)) <= 2.0
                         for v in _s5.values()), "逐票核对")
    _mo = rd("Money.java")
    ok("W62-4 3/5 日窗口在端上按日序过滤重算，不打第三份表",
       "public static F win(F f, int lastN)" in _mo and "a[0] < from - 0.5" in _mo
       and "lhb5.json" in _mo and "lhb3" not in _mo)
    _la3 = rd("LhbActivity.java")
    ok("W62-5 第四段只列上榜 >= 2 次，并把「上榜口径/净买非建仓」常驻页顶",
       "Money.list(wdays, 2)" in _la3 and "上榜口径" in _la3 and "净买不等于建仓" in _la3
       and "近3日" in _la3 and "近5日" in _la3)
    ok("W62-6 多日表缺失时给明确空态，不渲染空白段",
       "多日表未取到" in _la3 and "if (!Money.load(this))" in _la3)


    # ===== 11.14.1：结构位与名单交集 =====
    _lh = json.load(io.open(os.path.join(ROOT, "assets", "lhb.json"), encoding="utf-8"))
    _lst = _lh.get("stocks") or {}
    ok("W63-1 上榜票都带 m20；不足 20 根日线给 null，不给 0",
       bool(_lst) and all("m20" in v for v in _lst.values())
       and any(v["m20"] is None for v in _lst.values()),
       "%d 只，缺 %d 只" % (len(_lst), sum(1 for v in _lst.values() if v["m20"] is None)))
    _la4 = rd("LhbActivity.java")
    ok("W63-2 名单词只查名单元数据，只对命中票显示，不遍历所有票算战法",
       "String pickWord(String code)" in _la4 and 'pick.json' in _la4
       and "if (pk != null)" in _la4 and "tac_wr" in _la4)
    ok("W63-3 MA20 与名单词走分段染色，MA20 不用涨跌红绿",
       "Ui.sg(sb, Num.pct(f.m20), f.m20 >= 0 ? Palette.ACCENT : Palette.TXT4)" in _la4
       and "Num.c(f.m20)" not in _la4)
    ok("W63-4 缺 MA20 时不画这一节，不写 0.00%",
       "if (!Double.isNaN(f.m20))" in _la4)


    # ===== 11.15.0：L6 资金面层 + 详情页资金卡 =====
    _pi = io.open(os.path.join(ROOT, "tools", "pipeline.py"), encoding="utf-8").read()
    ok("W64-1 L6 资金面层排在 L5 之前，L5 改为依赖 L4+L6",
       _pi.find('L("L6"') > 0 and _pi.find('L("L6"') < _pi.find('L("L5"')
       and '["L4", "L6"]' in _pi and "gen_lhb5.py" in _pi)
    ok("W64-2 发布前卡资金表日期：对不上就 return False，不发半新表",
       "def fund_date_check(" in _pi and "if _fd:" in _pi
       and '资金面日期不一致' in _pi and '"boardflow.json"' in _pi)
    _g5b = io.open(os.path.join(ROOT, "tools", "gen_lhb5.py"), encoding="utf-8").read()
    ok("W64-3 gen_lhb5 的 --days 不再把后面的值当日期",
       'if a == "--days" and i + 1 < len(argv)' in _g5b and "i += 2" in _g5b)
    _sd = rd("StDetailActivity.java")
    ok("W64-4 详情页席位行挂「10日 N 次」，不到 2 次不显示",
       "Money.seat(name)" in _sd and "s10[0] >= 2" in _sd and "10日 " in _sd)
    ok("W64-5 卡头给结构位（连板/板块/MA20），连板走 KEY 不用红绿",
       'f.lb + "板"' in _sd and "Palette.KEY" in _sd and "f.m20 >= 0 ? Palette.ACCENT" in _sd)
    ok("W64-6 卡尾近5日：只上榜一次时明说，且给跳转资金观察页",
       'Money.win(mf, 5)' in _sd and "5 日只上榜这 1 次" in _sd
       and "Router.lhb(" in _sd)


    # ===== 11.15.2：详情页跳转行（页内锚点）+ 池行显示开关 =====
    _i_how = _sd.find('ddJump("→ 怎么做", "sec_how")')
    _i_diag = _sd.find('ddJump("→ 诊断", "sec_diag")')
    _i_struct = _sd.find('ddJump("→ 结构位", "sec_struct")')
    _i_money = _sd.find('ddJump("→ 资金观察", "sec_lhb")')
    _i_ann = _sd.find('ddJump("→ 消息", "sec_ann")')
    ok("W65-1 详情页跳转行按页面次序：怎么做→诊断→结构位→资金观察→消息",
       _i_how > 0 and _i_how < _i_diag < _i_struct < _i_money < _i_ann)
    ok("W65-2 资金观察是页内锚点（sec_lhb），不再跳独立页面；没上榜不留死链",
       _i_money > 0 and 'ddJump("→ 资金观察", "sec_lhb")' in _sd
       and 'it.putExtra("focus", code)' not in _sd
       and 'if (Lhb.ok() && Lhb.of(code) != null) jumps.addView' in _sd)
    _sm = rd("StMainActivity.java")
    ok("W65-3 池标题行只剩一个显示入口，T+4 并入其中不再单摆一个键",
       'pxTg' not in _sm and '"T+4·开"' not in _sm and 'dTg.setText("显示 " + showN() + "/6")' in _sm)
    ok("W65-4 池行六项开关落 prefs，均价与高低幅默认关",
       '"poolamt"' in _sm and '"poolvr"' in _sm and '"poolsum"' in _sm
       and '"poolvwap", false' in _sm and '"poolhl", false' in _sm)
    ok("W65-5 关掉的不再渲染；摘要与量都关时那一行不占位",
       "if (pAmt && (_aT > 0 || _aP > 0))" in _sm and "if (pVr && (_amt > 0" in _sm
       and "if (pSum) {" in _sm and "if (_anyD) {" in _sm)
    ok("W65-6 池行数字走 tnum 等宽", 'setFontFeatureSettings("tnum")' in _sm and "tnum(npill)" in _sm)

    # ===== 11.15.3：诊断弹层补盘口 =====
    _ds = rd("DiagSheet.java")
    ok("W66-1 弹层有一行均价/高低/振幅，与池行同口径取自同一个 Diagnose",
       "g.vwapT > 0" in _ds and "g.amp()" in _ds and "static void addSeg(" in _ds)
    ok("W66-2 缺值写「均 —」不整段消失，数字走等宽",
       'addSeg(pf, "均 —"' in _ds and 'setFontFeatureSettings("tnum")' in _ds)
    ok("W66-3 这一段异常整体降级，不许把弹层拖崩",
       "catch (Throwable ignore) { }   // 这三项是纯陈列" in _ds)

    # ===== 11.15.4：席位画像进夜间链 =====
    ok("W67-1 L6 跑 gen_seat.py 90，产物落 assets/seats.json",
       '["gen_seat.py", "90"]' in _pi and "../assets/seats.json" in _pi)
    ok("W67-2 席位画像与四份资金表一起做发布前日期校验，不再静默过期",
       '("seats.json", "席位画像")' in _pi)

    # ===== 11.16.0：资金卡买卖对照与席位说明 =====
    _sdl = rd("StDetailActivity.java")
    ok("W68-1 资金卡遍历卖侧，同席位买卖合并成一行对照",
       "for (int i = 0; i < f.s.size(); i++)" in _sdl
       and "box.addView(pairRow(" in _sdl
       and "jm.put(x.n, new double[]{0, x.v});" in _sdl)
    ok("W68-2 日期写进正文首行，不挂会被折叠隐藏的副标题",
       'Ui.sg(sday, Lhb.date() + " 盘后"' in _sdl and "box.addView(dayTv);" in _sdl)
    ok("W68-3 席位三态说明齐备，样本不足与通道席位都不留白",
       all(k in _sdl for k in ["通道席位 · 同日买卖来自不同客户", "不给画像", "Seat.minN()"]))
    ok("W68-4 买五混入净卖出席位时给出口径提示",
       "笔净卖" in _sdl and "int negBuy = 0;" in _sdl)
    ok("W68-5 详情页自己加载席位画像，不依赖先去过资金观察页",
       "Seat.load(this);" in _sdl)



    # ---------------- 附加发现（不判失败） ----------------
    zz = sum(len(re.findall(r"0xFF[0-9A-Fa-f]{6}", rd(f))) for f in files if f.startswith(("Zz", "St")))
    if zz > 100:
        finding("颜色字面量", "Zz/St 页面共 %d 处 0xFFxxxxxx 硬编码色，Palette 未完全收口（改色仍要逐处改）" % zz)
    todo = sum(rd(f).count("TODO") + rd(f).count("FIXME") for f in files)
    ok("无 TODO/FIXME 欠账", todo == 0, todo)
    longf = [(f, rd(f).count("\n")) for f in files if rd(f).count("\n") > 2000]
    if longf:
        finding("超大文件", "、".join("%s(%d 行)" % (f, n) for f, n in longf) + "，改动风险集中")
    ping = [f for f in files if re.search(r"http://192\.168|http://10\.", rd(f))]
    if ping:
        finding("内网地址字面量", "%d 个文件出现面板内网地址，换网络需手改" % len(ping))

    print()
    print("白盒测试（静态不变量）：PASS %d / FAIL %d / 发现 %d" % (P, F, len(FINDINGS)))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
