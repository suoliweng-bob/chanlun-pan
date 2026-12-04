# -*- coding: utf-8 -*-
"""把历史样本的加分档 b / 量价形态 vp 按当前参数档重打标。

为什么必须做：mkt_nfq.py 里 b 是硬编码的（vr>2.5、ch>6），从来没读过 profile 的
p_vr / p_ch。线上 pick.py 却用 PROF 现算 b，于是「查表的 b」和「表的 b 轴」不是同一个
定义——8.33.0 改 p_vr/p_ch 后错位更大，属于静默错位，必须重打标。

做法（精确、不动 K 线）：样本里已存 vr / ch，b5 是未压缩的 5 项和。只需把变动项的
旧判定减掉、新判定加回：
  braw_new = braw_old - (vr>p_vr_old) - (ch 落在 p_ch_old 区间) + (vr>p_vr_new) + (ch 落在 p_ch_new 区间)
  b        = 3 if braw>=5 else min(braw,4)   # 与 score.compress 一致（v7.20 锁定）
vp：1=涨幅>vp_ch1 且缩量 / 2=vp_ch2<涨幅<=vp_ch1 且缩量 / 3=量比>vp_vr / 0=其他

用法：python3 retag_b.py [--apply]
不带 --apply 只报告变化，不写文件。
"""
import os
import sys
import json
import shutil
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import params  # noqa: E402

OLD = dict(p_vr=2.5, p_ch=(0.0, 3.0), vp_ch1=9.5, vp_ch2=6.0, vp_vr=3.0)


def compress(braw):
    """与 engine/score.compress 完全一致。"""
    return np.where(braw >= 5, 3, np.minimum(braw, 4)).astype(np.int8)


def retag(npz_path, bi, apply=False):
    z = np.load(npz_path)
    fields = {k: z[k] for k in z.files}
    vr = fields["vr"].astype(np.float64)
    ch = fields["ch"].astype(np.float64)
    braw_old = fields["b5"].astype(np.int16)
    p = params.load(bi)
    new = dict(p_vr=float(p["p_vr"]), p_ch=(float(p["p_ch"][0]), float(p["p_ch"][1])),
               vp_ch1=float(p["vp_ch1"]), vp_ch2=float(p["vp_ch2"]), vp_vr=float(p["vp_vr"]))

    def flags(cfg):
        f3 = (vr > cfg["p_vr"]).astype(np.int16)
        f4 = ((ch >= cfg["p_ch"][0]) & (ch <= cfg["p_ch"][1])).astype(np.int16)
        return f3, f4

    o3, o4 = flags(OLD)
    n3, n4 = flags(new)
    braw_new = np.clip(braw_old - o3 - o4 + n3 + n4, 0, 5).astype(np.int8)
    b_new = compress(braw_new)

    def vp_of(cfg):
        quiet = (vr > 0) & (vr < 1)
        v = np.zeros(len(ch), np.int8)
        v[(ch > cfg["vp_ch2"]) & (ch <= cfg["vp_ch1"]) & quiet] = 2
        v[(ch > cfg["vp_ch1"]) & quiet] = 1
        v[vr > cfg["vp_vr"]] = 3
        return v

    vp_new = vp_of(new)
    vp_old = fields["vp"]

    print("== %s (%s)" % (os.path.basename(npz_path), bi))
    print("   参数 %s" % json.dumps(new, ensure_ascii=False))
    print("   加分档 b 变动: %d / %d (%.2f%%)" %
          (int((b_new != fields["b"]).sum()), len(b_new),
           100.0 * (b_new != fields["b"]).mean()))
    print("   braw（未压缩）变动: %d (%.2f%%)" %
          (int((braw_new != braw_old).sum()), 100.0 * (braw_new != braw_old).mean()))
    print("   vp 形态档变动: %d (%.2f%%)" %
          (int((vp_new != vp_old).sum()), 100.0 * (vp_new != vp_old).mean()))
    ho = np.bincount(fields["b"].astype(int), minlength=5)
    hn = np.bincount(b_new.astype(int), minlength=5)
    print("   加分档分布 旧 %s" % ho.tolist())
    print("   加分档分布 新 %s" % hn.tolist())
    print("   形态档分布 旧 %s / 新 %s" % (
        np.bincount(vp_old.astype(int), minlength=4).tolist(),
        np.bincount(vp_new.astype(int), minlength=4).tolist()))

    if apply:
        bak = npz_path.replace(".npz", ".npz.bak-pretag")
        if not os.path.exists(bak):
            shutil.copy2(npz_path, bak)
        fields["b"] = b_new
        fields["b5"] = braw_new
        fields["vp"] = vp_new
        np.savez_compressed(npz_path, **fields)
        print("   已写回 %s（备份 %s）" % (os.path.basename(npz_path), os.path.basename(bak)))


if __name__ == "__main__":
    apply = "--apply" in sys.argv
    retag(os.path.join(HERE, "nfq_samples.npz"), "zigzag", apply)
    print()
    retag(os.path.join(HERE, "nfq_samples_strict.npz"), "strict", apply)
