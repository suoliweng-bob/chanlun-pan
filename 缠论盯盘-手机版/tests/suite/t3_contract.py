# -*- coding: utf-8 -*-
"""契约测试：14 个分发产物 vs App 端解析器期望。

这一层不关心算法对不对，只关心「喂给手机的东西手机认得下」。
App 侧解析逻辑（Data.applyWr / WrSync / ModelPick.apply / pickBrief）在 t4 里复刻验证，
这里是第一道门：字段名、维度、类型、取值域。

历史踩过的坑直接写成断言：
  · WRB 写成 5 个数字 → App 的 r2() 判 null 丢弃（必须 5×4）
  · WEXP 用浮点 → 手机按整数读，必须 int
  · 名单缺 code/price → 详情页空白
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.join(os.path.dirname(os.path.dirname(HERE)), "tools")

P = F = 0
FAILS = []
WARN = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def warn(name, msg):
    WARN.append("%s：%s" % (name, msg))


def load(name):
    p = os.path.join(TOOLS, name)
    if not os.path.exists(p):
        return None
    try:
        return json.load(open(p, encoding="utf-8"))
    except Exception as e:
        warn(name, "解析失败 %s" % e)
        return None


def shape(v):
    if isinstance(v, list):
        return [len(v)] + (shape(v[0]) if v and isinstance(v[0], list) else [])
    return []


def ints(v):
    if isinstance(v, list):
        return all(ints(x) for x in v)
    return isinstance(v, int) and not isinstance(v, bool)


def main():
    # ---------- 判定表两份 ----------
    for caliber, fn in (("zigzag", "wr_zigzag.json"), ("strict", "wr_strict.json")):
        w = load(fn)
        ok("%s 判定表存在且可解析" % fn, isinstance(w, dict))
        if not isinstance(w, dict):
            continue
        ok("%s schema=wr-app" % fn, w.get("schema") == "wr-app", w.get("schema"))
        ok("%s 口径与文件名一致" % fn, w.get("caliber") == caliber, w.get("caliber"))
        ok("%s 带版本号（用于过期判定）" % fn, isinstance(w.get("version"), str) and len(w["version"]) >= 8)
        ok("%s WR 为 3×5×4" % fn, shape(w.get("WR")) == [3, 5, 4], shape(w.get("WR")))
        ok("%s WS 为 3×5×4" % fn, shape(w.get("WS")) == [3, 5, 4], shape(w.get("WS")))
        ok("%s WEXP 为 3×5×4" % fn, shape(w.get("WEXP")) == [3, 5, 4], shape(w.get("WEXP")))
        ok("%s WRN 为 3×5" % fn, shape(w.get("WRN")) == [3, 5], shape(w.get("WRN")))
        ok("%s WRB 为 5×4（写成 5 个数字会被 App 丢弃）" % fn, shape(w.get("WRB")) == [5, 4], shape(w.get("WRB")))
        ok("%s vpwr 至少 4 行" % fn, isinstance(w.get("vpwr"), list) and len(w["vpwr"]) >= 4, shape(w.get("vpwr")))
        ok("%s 胜率类字段全为整数" % fn, ints(w.get("WR")) and ints(w.get("WS")) and ints(w.get("WRB")))
        ok("%s 期望字段全为整数" % fn, ints(w.get("WEXP")))
        ok("%s 样本量为非负整数" % fn, ints(w.get("WRN")))
        flat = w.get("WR")[0][0][0]
        ok("%s 胜率取值在 0~1000（千分比）" % fn, isinstance(flat, int) and 0 <= flat <= 1000, flat)
        # 8.46.19：六档样本窗口（详情页「净期望 · 样本窗口」的数据源，纯展示不参与判定）
        csl = w.get("CSL") or []
        ok("%s CSL 六档且顺序固定" % fn,
           csl == ["r10", "r22", "r66", "r130", "r250", "all"], csl)
        cs = w.get("CS") or {}
        ok("%s CS 覆盖 15 格" % fn, isinstance(cs, dict) and len(cs) == 15, len(cs) if isinstance(cs, dict) else -1)
        bad = []
        for _k, _v in (cs or {}).items():
            for _wn in csl:
                _o = (_v or {}).get(_wn) or {}
                if len(_o.get("e") or []) != 4 or len(_o.get("w") or []) != 4 \
                        or len(_o.get("s") or []) != 4 \
                        or (int(_o.get("n") or 0) == 0) != (int(_o.get("d") or 0) == 0):
                    bad.append("%s/%s" % (_k, _wn))
                    break
        ok("%s CS 每格每档带 e/w/s 四元素、n 与 d 同时为 0 或同时为正" % fn, not bad, bad[:4])
        # 9.0.0：判定也按窗口取数了，a（同池超额）/ase（其SE）/m（净中位）必须每格每档齐全，
        # 缺一个就会让「选短窗」那一档退化成 0，等于用 0 冒充数据。
        bad2 = []
        for _k, _v in (cs or {}).items():
            for _wn in csl:
                _o = (_v or {}).get(_wn) or {}
                for _f in ("a", "ase", "m"):
                    if len(_o.get(_f) or []) != 4:
                        bad2.append("%s/%s/%s" % (_k, _wn, _f))
                        break
        ok("%s CS 每档含 a/ase/m 四元素（窗口内同池超额与中位齐全）" % fn, not bad2, bad2[:4])
        # 全样本档必须与全样本字段同值：这是「换窗口只换样本期、不换口径」的自证
        _dr = []
        for _k, _v in (cs or {}).items():
            _o = (_v or {}).get("all") or {}
            _c = (w.get("cells") or {}).get(_k) or {}
            if _o and _c and [round(float(x), 2) for x in (_o.get("e") or [])] != _c.get("exp"):
                _dr.append(_k)
        ok("%s CS.all 与全样本 exp 逐格相等" % fn, not _dr, _dr[:4])
        ok("%s CS 块体积 < 120KB（六档扩字段后上限）" % fn,
           len(json.dumps(cs, ensure_ascii=False)) < 120 * 1024,
           len(json.dumps(cs, ensure_ascii=False)))

    # ---------- 名单两份 ----------
    seen_code = set()
    for caliber, fn in (("zigzag", "pick.json"), ("strict", "pick_strict.json")):
        d = load(fn)
        ok("%s 名单存在且可解析" % fn, isinstance(d, dict))
        if not isinstance(d, dict):
            continue
        ok("%s 带口径标记" % fn, d.get("bi") == caliber, d.get("bi"))
        ok("%s 带交易日" % fn, isinstance(d.get("day"), int) and len(str(d["day"])) == 8, d.get("day"))
        ok("%s 带版本号" % fn, isinstance(d.get("ver"), str) and len(d["ver"]) > 3)
        rows = d.get("rows") or []
        ok("%s rows 为数组" % fn, isinstance(rows, list))
        if rows:
            need = ("code", "name", "price")
            ok("%s 每行都有 code/name/price" % fn, all(all(k in r for k in need) for r in rows))
            ok("%s 价格为正数" % fn, all(isinstance(r["price"], (int, float)) and r["price"] > 0 for r in rows))
            ok("%s 代码为 6 位字符串" % fn, all(isinstance(r["code"], str) and len(r["code"]) == 6 for r in rows))
            for r in rows:
                seen_code.add(r["code"])
        else:
            warn(fn, "当前无名单（空仓/非交易日），行级契约以 model 线替代验证")

    # ---------- 台账两份 ----------
    for caliber, fn in (("zigzag", "track.json"), ("strict", "track_strict.json")):
        t = load(fn)
        ok("%s 台账存在且可解析" % fn, isinstance(t, dict))
        if not isinstance(t, dict):
            continue
        ok("%s 口径标记" % fn, t.get("bi") == caliber, t.get("bi"))
        ok("%s 天数 > 0" % fn, isinstance(t.get("n_days"), int) and t["n_days"] > 0)
        ok("%s days 为非空数组" % fn, isinstance(t.get("days"), list) and len(t["days"]) > 0)
        ok("%s all 汇总含 n_days" % fn, isinstance(t.get("all"), dict) and "n_days" in t["all"])
        ok("%s 汇总里的净期望是可解析数值" % fn,
           all(isinstance(v, (int, float)) for k, v in t["all"].items() if k.endswith("_t2") or k.endswith("_t4")))

    # ---------- 战法表 ----------
    tac = load("tactics.json")
    ok("tactics.json 可解析", isinstance(tac, dict))
    if isinstance(tac, dict):
        ok("战法表带版本", isinstance(tac.get("ver"), str))
        ok("战法表带过门统计", "pass_n" in tac and "fail_n" in tac)
        ok("战法表 passed 为数组", isinstance(tac.get("passed"), list))
        ok("战法表当前市场档存在", tac.get("mkt_now") is not None)

    ts = load("tactics_strict.json")
    ok("tactics_strict.json 可解析（严格笔口径战法库）", isinstance(ts, dict))
    if isinstance(ts, dict):
        ok("严格笔战法表标明口径", ts.get("caliber") == "strict", ts.get("caliber"))
        ok("严格笔战法表带版本与样本量", isinstance(ts.get("ver"), str) and ts.get("samp", 0) > 1000000,
           ts.get("samp"))
        ok("严格笔战法表过门数 > 0（不是空表）", ts.get("pass_n", 0) > 0, ts.get("pass_n"))
        ok("严格笔战法表成本与其他表一致 0.15", ts.get("cost") == 0.15)
        rows_ts = ts.get("passed") or []
        ok("严格笔战法行字段齐全", all(all(k in r for k in ("mkt", "blo", "bhi", "hold", "perday", "avg", "wr", "pay", "n"))
                                for r in rows_ts), len(rows_ts))
        ok("严格笔战法每门样本 ≥2000（质量门）", all(r.get("n", 0) >= 2000 for r in rows_ts))

    # ---------- 模型线 ----------
    m = load("model_pick.json")
    ok("model_pick.json 可解析", isinstance(m, dict))
    if isinstance(m, dict):
        ok("模型线带 cost（与产线同口径）", m.get("cost") == 0.15, m.get("cost"))
        ok("模型线带市场档与 20 日涨幅", isinstance(m.get("mkt"), str) and isinstance(m.get("mkt20"), (int, float)))
        ok("模型线 gate 为布尔", isinstance(m.get("gate"), bool))
        ok("模型线 rows 为数组", isinstance(m.get("rows"), list))
        ok("模型线带风险声明（不构成投资建议）", "不构成投资建议" in (m.get("risk") or ""))
        ok("模型线带 stats 统计卡", isinstance(m.get("stats"), dict))
        J = (m.get("stats") or {}).get("J_反转+低波动")
        ok("统计卡 J 六项关键值齐全", isinstance(J, dict) and all(
            k in J for k in ("n", "t2", "wr2", "ex", "t", "trust")))
        ok("统计卡 J 带分年净", isinstance((J or {}).get("y"), dict) and len(J["y"]) >= 3)
        if m["gate"]:
            ok("出票时每行带 hit 数组（证明命中来源）",
               all(isinstance(r.get("hit"), list) and r["hit"] for r in m["rows"]), m["rows"][:1])
            ok("出票时每行带止损线且低于现价",
               all(r.get("stop") is not None and r["stop"] < r["price"] for r in m["rows"]))
            ok("出票行数不超过 10", len(m["rows"]) <= 10, len(m["rows"]))
        else:
            ok("空仓时必须写明原因", len(m.get("note") or "") > 8, m.get("note"))
            ok("空仓时 rows 必须为空", m["rows"] == [])

    # ---------- 参数档 / schema / 抽样校验 ----------
    for fn in ("profile/zigzag.json", "profile/strict.json"):
        d = load(fn)
        ok("%s 可解析" % fn, isinstance(d, dict))
        if isinstance(d, dict):
            ok("%s 带 schema 版本（整数标记）" % fn, isinstance(d.get("schema"), int) and d["schema"] > 0, d.get("schema"))
            ok("%s 带参数（top/act_on/pct 等）" % fn, any(k in d for k in ("top", "act_on", "pct")))
    sch = load("profile/schema.json")
    ok("profile/schema.json 可解析且有字段定义", isinstance(sch, dict) and isinstance(sch.get("fields"), (dict, list)))
    sc = load("sample_check_strict.json")
    ok("sample_check_strict.json 可解析", isinstance(sc, dict))
    if isinstance(sc, dict):
        ok("样本外校验带 is/oos 两段", "is" in sc and "oos" in sc)

    # ---------- 分发清单 ----------
    mf = load("manifest.json")
    ok("manifest.json 可解析", isinstance(mf, dict))
    if isinstance(mf, dict):
        ok("清单版本格式 YYYYMMDD-HHMM", isinstance(mf.get("ver"), str) and "-" in mf["ver"], mf.get("ver"))
        files = mf.get("files") or []
        ok("清单文件数 = 28（11.5.13：补齐 wr_*/prof.txt/maxexp 四张，与 cdn_map 并集口径对齐）",
           len(files) == 28, len(files))
        names = [f.get("name") for f in files]
        need = {"pick.json", "pick_strict.json", "track.json", "track_strict.json",
                "tactics.json", "tactics_strict.json", "model_pick.json", "winrate2_zigzag.json", "winrate2_strict.json",
                "winrate_zigzag_pool.json", "winrate_strict.json",
                "bucket_alpha.json", "bucket_alpha_strict.json", "regime.json",
                "profile/zigzag.json", "profile/strict.json", "profile/schema.json",
                "sample_check_zigzag.json", "sample_check_strict.json",
                "profiles_zigzag.json", "profiles_strict.json",
                "stock_net_zigzag.json", "stock_net_strict.json",
                "wr_zigzag.json", "wr_strict.json", "prof.txt", "maxexp.json"}
        ok("清单覆盖 28 个必需文件名", need.issubset(set(names)), sorted(need - set(names)))
        # 11.5.13：判定表原本只走 App 直连、不进 manifest，导致它没有口径归属也没有 md5 守卫。
        # 进清单不等于双写——写表的还是同一个产线脚本，两个清单只是两个分发渠道。
        ok("判定表进清单且口径归属正确",
           any(f.get("name") == "wr_zigzag.json" and f.get("caliber") == "zigzag" for f in files)
           and any(f.get("name") == "wr_strict.json" and f.get("caliber") == "strict" for f in files))
        # 名单单一来源：pipeline 不许自己再抄一份
        try:
            import importlib.util as _u
            _sp = _u.spec_from_file_location("pl", os.path.join(os.path.dirname(__file__), "..", "..", "tools", "pipeline.py"))
            _pl = _u.module_from_spec(_sp); _sp.loader.exec_module(_pl)
            ok("pipeline 清单与 manifest.DEFAULT 同源", _pl.MANIFEST_FILES is _pl.manifest.DEFAULT, len(_pl.MANIFEST_FILES))
        except Exception as e:
            ok("pipeline 清单与 manifest.DEFAULT 同源", False, str(e)[:60])
        ok("每个文件都有 url", all(str(f.get("url", "")).startswith("http") for f in files))
        ok("每个文件都有 md5 与 size", all(len(str(f.get("md5", ""))) == 32 and f.get("size", 0) > 0 for f in files))
        ok("caliber 字段只出现 zigzag/strict/shared",
           all(f.get("caliber") in ("zigzag", "strict", "shared") for f in files),
           sorted({f.get("caliber") for f in files}))
        # 清单与实际文件一致（md5 + size）
        um = load("url_map.json") or {}
        ok("url_map 覆盖清单全部文件", all(f["name"] in um for f in files),
           [f["name"] for f in files if f["name"] not in um])

    print()
    print("契约测试：PASS %d / FAIL %d / 提醒 %d" % (P, F, len(WARN)))
    for w in WARN:
        print("  提醒 %s" % w)
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
