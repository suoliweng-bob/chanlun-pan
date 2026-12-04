# -*- coding: utf-8 -*-
"""个股客观统计生成器（描述性，不预测、不切季度）。

数据层标志来自 data_manifest.json（覆盖/截断/停牌/幸存者偏差）。
单票：python3 gen_stock_profile.py 300118 [zigzag|strict]
批量（创业板全部）：python3 gen_stock_profile.py --batch [zigzag|strict]
"""
import os
import sys
import json
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
HOLDS = ("T+1", "T+2", "T+3", "T+4")
WINDOWS = (("全样本", None), ("近250日", 250), ("近60日", 60))
# 样本门槛按目标标准误反推：个股 T+1 std 中位 3.58
#   SE<=0.5 -> n>=51(N_MED)；SE<=0.3 -> n>=142(N_HIGH)
N_MED = 51
N_HIGH = 142
DEFAULT_COST = 0.15
_COST_CACHE = None


def load_cost():
    global _COST_CACHE
    if _COST_CACHE is None:
        p = os.path.join(HERE, "stock_cost.json")
        _COST_CACHE = json.load(open(p, encoding="utf-8")) if os.path.exists(p) else {}
    return _COST_CACHE


def load_z(bi):
    name = "nfq_samples.npz" if bi == "zigzag" else "nfq_samples_strict.npz"
    return np.load(os.path.join(HERE, name))


def block_stats(F, d, okcol, cost_rt):
    out = {}
    for k in range(4):
        m = okcol[:, k] & np.isfinite(F[:, k])
        x, dd = F[m, k], d[m]
        if len(x) == 0:
            out[k] = None
            continue
        ds = np.bincount(dd, weights=x)
        dc = np.bincount(dd)
        day_mean = (ds / np.maximum(dc, 1))[dc > 0]
        out[k] = dict(
            n=len(x), days=len(day_mean),
            day_mean=round(float(day_mean.mean()), 3),
            median=round(float(np.median(x)), 3),
            net_day_mean=round(float(day_mean.mean()) - cost_rt, 3),
            net_median=round(float(np.median(x)) - cost_rt, 3),
            winrate=round(float((x > 0).mean()), 4),
            q25=round(float(np.percentile(x, 25)), 2),
            q75=round(float(np.percentile(x, 75)), 2),
            tail10=round(float(np.percentile(x, 10)), 2),
            best10=round(float(np.percentile(x, 90)), 2),
        )
    return out


def extract_arrays(z):
    """一次性解压并绑定全部数组，避免 NpzFile 反复读 zip。"""
    A = {k: z[k] for k in ("f", "d", "t", "b", "day", "codes", "sk")}
    A["ok"] = z["ok"] if "ok" in z.files else np.ones((len(A["sk"]), 4), np.int8)
    return A


def compute_profile(code, bi, A, manifest, code_idx=None):
    codes, sk = A["codes"], A["sk"]
    F, d = A["f"], A["d"]
    t, b = A["t"], A["b"]
    ok, day = A["ok"], A["day"]
    if code_idx is not None:
        idx = code_idx.get(code)
        if idx is None:
            return None
    else:
        sel = np.array([str(codes[i]) == code for i in sk])
        if sel.sum() == 0:
            return None
        idx = np.where(sel)[0]
    Fs, ds, ts, bs, oks = F[idx], d[idx], t[idx], b[idx], ok[idx]
    dmax = int(ds.max())
    cost_rt = float(load_cost().get(code, {}).get("cost_rt", DEFAULT_COST))
    windows = {}
    for wname, lb in WINDOWS:
        wm = np.ones(len(idx), bool) if lb is None else ds > (dmax - lb)
        windows[wname] = block_stats(Fs, ds, wm.reshape(-1, 1) & (oks > 0), cost_rt)
    last_i = int(np.argmax(ds))
    ct, cb = int(ts[last_i]), int(bs[last_i])
    cellname = "ABC"[ct] + "|" + str(cb)
    in_cell = (ts == ct) & (bs == cb)
    n_cell = int(in_cell.sum())
    cell_own = {"cell": cellname, "n": n_cell}
    if n_cell >= N_MED:
        cell_own["confidence"] = "high" if n_cell >= N_HIGH else "medium"
        for k in range(4):
            mm = in_cell & (oks[:, k] > 0)
            x = Fs[mm, k]
            cell_own[HOLDS[k]] = dict(
                mean=round(float(x.mean()), 3),
                median=round(float(np.median(x)), 3),
                winrate=round(float((x > 0).mean()), 4))
    else:
        cell_own["confidence"] = "insufficient"
    minfo = next((r for r in manifest["stocks"] if r["code"] == code), None)
    # peer 参照（同格全样本，持有期数组）
    peer = None
    pf = os.path.join(HERE, "winrate2_zigzag.json" if bi == "zigzag" else "winrate2_strict.json")
    if os.path.exists(pf):
        pcell = (json.load(open(pf, encoding="utf-8")).get("cells") or {}).get(cellname)
        if pcell:
            peer = dict(n=pcell.get("n"), exp=pcell.get("exp"),
                        wr=pcell.get("wr"), med=pcell.get("med"))
    return dict(
        code=code, bi=bi,
        first=int(day[ds].min()), last=int(day[ds].max()),
        events=int(len(idx)), cost_rt=round(cost_rt, 3),
        windows=windows, cell_own=cell_own,
        peer=peer, data_quality=minfo,
    )


def print_profile(p):
    print("# %s 客观画像（%s）数据 %s~%s 自有事件 %d"
          % (p["code"], p["bi"], p["first"], p["last"], p["events"]))
    for wname, st in p["windows"].items():
        print("\n== %s" % wname)
        for k in range(4):
            s = st[k]
            if s:
                print("  %s 毛日等权 %+.3f(净%+.3f) 中位 %+.3f(净%+.3f) 胜率 %.1f%% 25/75 %+.2f/%+.2f n=%d"
                      % (HOLDS[k], s["day_mean"], s["net_day_mean"], s["median"],
                         s["net_median"], 100 * s["winrate"], s["q25"], s["q75"], s["n"]))
    co = p["cell_own"]
    print("\n== 当前格 %s 自有 n=%d 置信度=%s"
          % (co["cell"], co["n"], co["confidence"]))
    if co["confidence"] == "insufficient":
        print("  样本不足 n<%d，该格自有值不展示，以个股整体画像与 peer 为准" % N_MED)
    for k in HOLDS:
        if k in co:
            print("  %s 均值 %+.3f 中位 %+.3f 胜率 %.0f%%"
                  % (k, co[k]["mean"], co[k]["median"], 100 * co[k]["winrate"]))
    if p.get("peer"):
        print("\n== 同格 peer 参照（n=%s）" % p["peer"]["n"])
        print("  均值 %s ｜ 胜率 %s ｜ 中位 %s"
              % (p["peer"]["exp"], p["peer"]["wr"], p["peer"]["med"]))
    q = p["data_quality"]
    if q:
        print("\n[数据层] 截断=%s 长期停牌缺口=%d 最大间隔=%d天 ｜ %s"
              % (q["truncated"], q["long_gaps"], q["max_gap"], q["survivorship"]))
    print("[成本] 该股双边成本 %.3f%%（显式费用+平方根冲击），净=毛−成本" % p["cost_rt"])


def main():
    argv = sys.argv[1:]
    bi = "strict" if "strict" in argv else "zigzag"
    manifest = json.load(open(os.path.join(HERE, "data_manifest.json"), encoding="utf-8"))
    z = load_z(bi)
    A = extract_arrays(z)
    if "--batch" in argv:
        raw_codes, sk = A["codes"], A["sk"]
        # 8.46.3：原来只取 30 开头的创业板（`startswith("30")`），主板/中小板一只都没有，
        # 结果画像只覆盖 1396 只，名单 12 只里有 10 只点进去画像是空的。改成全市场，
        # 并强制把当日名单里的票排在最前——保证它们一定被算到，不受任何上限截断影响。
        codes = sorted({str(c) for c in raw_codes})
        hot = []
        try:
            pkf = "pick.json" if bi == "zigzag" else "pick_strict.json"
            pk = json.load(open(os.path.join(HERE, pkf), encoding="utf-8"))
            hot = [str(x.get("code")) for x in (pk.get("picks") or []) if x.get("code")]
            codes = sorted(set(codes) | set(hot), key=lambda c: (c not in hot, c))
            print("当日名单 %d 只已置顶；画像范围 %d 只（全市场）" % (len(hot), len(codes)))
        except Exception as e:
            print("名单读取失败，按全市场顺序生成：%s" % e)
        # 一次性建立 code -> 事件索引
        code_idx = {}
        for i, s in enumerate(sk):
            code_idx.setdefault(str(raw_codes[s]), []).append(i)
        code_idx = {k: np.array(v) for k, v in code_idx.items()}
        profiles = {}
        for c in codes:
            p = compute_profile(c, bi, A, manifest, code_idx)
            if p:
                profiles[c] = p
        out = os.path.join(HERE, "stock_profiles%s.json" % ("" if bi == "zigzag" else "_strict"))
        json.dump(dict(bi=bi, n=len(profiles), profiles=profiles),
                  open(out, "w", encoding="utf-8"), ensure_ascii=False)
        print("批量写出 %d 只画像 -> %s" % (len(profiles), out))
    else:
        code = next((a for a in argv if a not in ("zigzag", "strict", "--batch")), "300118")
        print_profile(compute_profile(code, bi, A, manifest))


if __name__ == "__main__":
    main()
