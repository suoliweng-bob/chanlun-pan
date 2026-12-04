# -*- coding: utf-8 -*-
"""按当前参数档重打标「加分档 braw / b」与「量价形态 vp」。

重要：两个载体里的旧基线不一样，必须分别处理，混用会把表算歪。

  1) nfq_samples*.npz 的 b5/b —— 由 mkt_nfq.py / _samples_strict.py 生成，
     里面 b 是**硬编码**：vr>2.5、ch>6（无上界），从来没读过 p_vr / p_ch。
  2) _cand2_<bi>.jsonl 第 4 列 braw —— 由 pick.py 回放生成，用的是**当时的参数档**
     （vr>2.5、ch∈[0,3]）。winrate2 → wr_*.json → 手机端判定表都从它来。

所以：npz 用 BASE_NFQ 反算，cand2 用 BASE_CAND 反算，两边都换成同一套新口径后，
线上现算的 b 与历史表的 b 轴才真正同义。

幂等性（8.34.4 修）：这套变换是「减旧基线 + 加新基线」，**不是幂等的**。
  同一份数据被跑两遍，等于把 (新-旧) 的差额加了两次，b 轴会静默漂移。
  所以每次写回时把当次参数写进 npz 的 tag_cfg；下次同参数直接跳过。
  历史遗留：8.33 期间 retag_b.py 与 retag_params.py 先后各跑过一次（两者旧基线不同），
  当前两份 npz 的 b5 已不能确认处于哪一层，需要重采集一次才能归零（见《迭代日志》8.34.4）。

用法：
  python3 retag_params.py --npz            # 预演 npz 影响
  python3 retag_params.py --npz --apply
  python3 retag_params.py --cand --apply   # 重打标 _cand2_*.jsonl（自动备份）
"""
import json
import os
import sys
import shutil
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import params  # noqa: E402

# npz 里的旧口径（硬编码在 mkt_nfq.py / _samples_strict.py 第 325 / 307 行）
BASE_NFQ = dict(p_vr=2.5, ch_lo=None, ch_hi=None, ch_gt=6.0)
# _cand2 里的旧口径（老参数档 p_vr=2.5、p_ch=[0,3]）
BASE_CAND = dict(p_vr=2.5, ch_lo=0.0, ch_hi=3.0, ch_gt=None)


def new_cfg(bi):
    p = params.load(bi)
    return dict(p_vr=float(p["p_vr"]), ch_lo=float(p["p_ch"][0]), ch_hi=float(p["p_ch"][1]),
                ch_gt=None, vp_ch1=float(p["vp_ch1"]), vp_ch2=float(p["vp_ch2"]),
                vp_vr=float(p["vp_vr"]))


def p3(cfg, vr):
    return (vr > cfg["p_vr"]).astype(np.int16)


def p4(cfg, ch):
    if cfg.get("ch_gt") is not None:          # 旧 npz 口径：ch > 6，无上界
        return (ch > cfg["ch_gt"]).astype(np.int16)
    return ((ch >= cfg["ch_lo"]) & (ch <= cfg["ch_hi"])).astype(np.int16)


def compress(braw):
    return np.where(braw >= 5, 3, np.minimum(braw, 4)).astype(np.int8)


def vp_of(cfg, vr, ch):
    quiet = (vr > 0) & (vr < 1)
    v = np.zeros(len(ch), np.int8)
    v[(ch > cfg["vp_ch2"]) & (ch <= cfg["vp_ch1"]) & quiet] = 2
    v[(ch > cfg["vp_ch1"]) & quiet] = 1
    v[vr > cfg["vp_vr"]] = 3
    return v


def cfg_tag(cfg):
    # 8.34.5：带上 ch_gt，否则旧 npz 的 ch>6（无上界）口径无法和区间口径区分
    d = {k: cfg[k] for k in ("p_vr", "ch_lo", "ch_hi", "ch_gt")}
    return "tag=%s" % json.dumps(d, sort_keys=True)


def cfg_from_tag(have):
    """把 tag_cfg 字符串还原成变换用的基线配置。null 还原成 None。"""
    j = json.loads(have[4:])

    def num(k):
        return None if j.get(k) is None else float(j[k])

    return dict(BASE_NFQ, p_vr=float(j["p_vr"]), ch_lo=num("ch_lo"),
                ch_hi=num("ch_hi"), ch_gt=num("ch_gt"))


def do_npz(apply):
    for fn, bi in (("nfq_samples.npz", "zigzag"), ("nfq_samples_strict.npz", "strict")):
        path = os.path.join(HERE, fn)
        z = np.load(path)
        fields = {k: z[k] for k in z.files}
        vr = fields["vr"].astype(np.float64)
        ch = fields["ch"].astype(np.float64)
        braw_old = fields["b5"].astype(np.int16)
        cfg = new_cfg(bi)
        tag = cfg_tag(cfg)
        have = fields.get("tag_cfg")
        have = str(have[0]) if have is not None and len(have) else ""
        if have == tag:
            print("== %s 已按当前参数打标（%s），跳过——重打一次会二次偏移" % (fn, tag))
            continue
        if have == "" and np.array_equal(braw_old.astype(np.int8), fields["b"].astype(np.int8)):
            # 8.46.16：mkt_nfq / _samples_strict（8.41.0 起）直接产出 b/b5，二者同义、已按当前参数档算好，
            # 且刻意不写 tag_cfg。此情形下 b5 与 b 全表相等——旧五项口径下 b5 是命中数(0~5)、compress 会把
            # 5 压成 3，两者不可能全表相等，故可据此判定「已是当前口径、无需重打」，只补记 tag 供下次跳过。
            print("== %s 无 tag_cfg 但 b5==b（mkt_nfq 新口径直出），跳过重打标，补记 %s" % (fn, tag))
            if apply:
                fields["tag_cfg"] = np.array([tag])
                np.savez_compressed(path, **fields)
            continue
        base = BASE_NFQ
        if have.startswith("tag="):
            # 有标记：基线就是上次打标时的参数，减它再加当前，因此可重复执行
            try:
                base = cfg_from_tag(have)
            except Exception:
                base = BASE_NFQ
        elif apply:
            print("== %s 拒绝重打标：没有 tag_cfg 标记，b5 处于未知基线。" % fn)
            print("   8.33 期间 retag_b.py 与 retag_params.py 各写过一次，两者旧基线不同（[0,3] vs ch>6），")
            print("   再叠加一次会把 b 轴继续推偏。正确做法：重采集样本库（清掉 b5/b 再由 mkt_nfq 生成）后再打标。")
            sys.exit(3)
        braw_new = np.clip(braw_old - p3(base, vr) - p4(base, ch)
                           + p3(cfg, vr) + p4(cfg, ch), 0, 5).astype(np.int8)
        b_new = compress(braw_new)
        vp_new = vp_of(cfg, vr, ch)
        print("== %s (%s)" % (fn, bi))
        print("   b 变动 %d (%.2f%%) | braw 变动 %d | vp 变动 %d"
              % (int((b_new != fields["b"]).sum()), 100.0 * (b_new != fields["b"]).mean(),
                 int((braw_new != braw_old).sum()), int((vp_new != fields["vp"]).sum())))
        print("   b 分布 旧 %s" % np.bincount(fields["b"].astype(int), minlength=5).tolist())
        print("   b 分布 新 %s" % np.bincount(b_new.astype(int), minlength=5).tolist())
        if apply:
            bak = path.replace(".npz", ".npz.bak-pretag")
            if not os.path.exists(bak):
                shutil.copy2(path, bak)
            fields["b"], fields["b5"], fields["vp"] = b_new, braw_new, vp_new
            fields["tag_cfg"] = np.array([tag])
            np.savez_compressed(path, **fields)
            print("   已写回（备份 %s）" % os.path.basename(bak))


def do_cand(apply):
    for bi in ("zigzag", "strict"):
        src = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
        if not os.path.exists(src):
            print("跳过 %s（无 _cand2）" % bi)
            continue
        cfg = new_cfg(bi)
        out_lines, nchg, n = [], 0, 0
        for ln in open(src, encoding="utf-8"):
            p = ln.rstrip("\n").split("\t")
            if len(p) < 6:
                out_lines.append(ln)
                continue
            n += 1
            braw = int(float(p[3]))
            vr = float(p[5])
            ch = float(p[4])
            nb = braw - int(vr > BASE_CAND["p_vr"]) - int(0.0 <= ch <= 3.0) \
                + int(vr > cfg["p_vr"]) + int(cfg["ch_lo"] <= ch <= cfg["ch_hi"])
            nb = max(0, min(5, nb))
            if nb != braw:
                nchg += 1
            p[3] = str(nb)
            out_lines.append("\t".join(p) + "\n")
        print("== _cand2_%s.jsonl  行 %d  braw 变动 %d (%.2f%%)"
              % (bi, n, nchg, 100.0 * nchg / max(n, 1)))
        if apply:
            bak = src + ".bak-pretag"
            if not os.path.exists(bak):
                shutil.copy2(src, bak)
            with open(src, "w", encoding="utf-8") as f:
                f.writelines(out_lines)
            print("   已写回（备份 %s）" % os.path.basename(bak))


if __name__ == "__main__":
    apply = "--apply" in sys.argv
    if "--cand" in sys.argv:
        do_cand(apply)
    else:
        do_npz(apply)
