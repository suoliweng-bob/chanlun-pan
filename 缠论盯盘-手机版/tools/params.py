#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""参数层：读档、合并、校验、对比。

为什么单独一个文件：
  以前参数散在 pick.py 的默认值和 profile/*.json 两处，谁生效看运气。
  现在统一由这里读：内置默认（与线上一致）→ 覆盖 profile/<bi>.json → 按 schema.json 校验。
  校验只报错不拦死（缺字段用默认、越界打警告），免得一个笔误把整条产线停掉。

三层的含义（schema.json 里标了 layer）：
  taste 口味参数   改完立刻生效，不用重算任何表
  judge 判据参数   改完必须重跑当期格子表，否则档位和期望对不上
  algo  算法参数   改的是行为，必须出对照报告再上
  impl=false       框架留位、算法未接，写进档里不生效（会单独列出来提醒）

用法：
  python3 params.py zigzag              # 打印生效参数 + 校验结果
  python3 params.py zigzag --check      # 只校验，有问题返回 1
  python3 params.py zigzag --todo       # 只看还没接上的参数
  python3 params.py --diff zigzag strict  # 两套逐项对比
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PROF_DIR = os.path.join(HERE, "profile")
SCHEMA_P = os.path.join(PROF_DIR, "schema.json")

# 内置默认：与 profile 档同步（8.33.0 参数重定后取值），profile 缺失时兜底
DEFAULTS = {
    "top": 8, "act_on": 0.30, "max_ch": 5.5, "min_amt": 0.5, "max_amt": 25.0,
    "min_atr": 3.0, "max_line": 2, "min_amp": 0.0, "pct": 0.06,
    "st_fail": 3.0, "p_f5": [0, 1], "p_nasp": 1.0, "p_vr": 1.6, "p_ch": [0, 3.7],
    "vp_ch1": 11.0, "vp_ch2": 5.5, "vp_vr": 3.0, "st_b_fail": 0,
}

_TYPES = {
    "int": (int,), "float": (int, float), "str": (str,),
    "float2": (list, tuple), "int2": (list, tuple),
}

# 只对特定口径有意义的参数：不在这个口径里就不算缺
_ONLY_FOR = {"need": {"strict"}}


def schema():
    with open(SCHEMA_P, encoding="utf-8") as f:
        return json.load(f)["fields"]


def prof_path(bi):
    return os.path.join(PROF_DIR, bi + ".json")


def load(bi):
    """生效参数 = 内置默认 ← profile 里的键（跳过下划线开头的注记键）"""
    d = dict(DEFAULTS)
    p = prof_path(bi)
    if os.path.exists(p):
        with open(p, encoding="utf-8") as f:
            d.update({k: v for k, v in json.load(f).items() if not k.startswith("_")})
    return d


def fingerprint(bi):
    """参数指纹：把该口径的生效参数按键名排序后算 sha1 前 12 位。

    为什么需要：格子表是「用某一组参数跑出来的样本」统计出来的，换了参数（比如 st_fail 3→4）
    表就过期了。表里带上指纹，建表/查表时各算一次，对不上就说明「这张表不是这组参数算的」。
    """
    import hashlib, json as _j
    v = load(bi)
    core = {k: v[k] for k in sorted(v) if not str(k).startswith("_")}
    return hashlib.sha1(_j.dumps(core, sort_keys=True, ensure_ascii=False).encode("utf-8")).hexdigest()[:12]


def validate(bi, values=None):
    """返回 (errors, warns, todo)。errors 是硬问题，warns 是可疑值，todo 是未接档参数。"""
    sc = schema()
    d = values if values is not None else load(bi)
    errors, warns, todo = [], [], []

    for k, v in d.items():
        if k.startswith("_"):
            continue
        spec = sc.get(k)
        if spec is None:
            warns.append("未知参数 %s（schema 里没登记，可能拼错或已废弃）" % k)
            continue
        if spec.get("impl") is False:
            todo.append(k)
        t = spec.get("type")
        ok_type = _TYPES.get(t, (object,))
        if t in ("float2", "int2"):
            if not isinstance(v, (list, tuple)) or len(v) != 2:
                errors.append("%s 应为两元组，实为 %r" % (k, v))
                continue
            vals = v
        elif t == "float":
            if isinstance(v, bool) or not isinstance(v, (int, float)):
                errors.append("%s 应为数值，实为 %r" % (k, v))
                continue
            vals = [v]
        else:
            if isinstance(v, bool) or not isinstance(v, ok_type):
                errors.append("%s 应为 %s，实为 %r" % (k, t, v))
                continue
            vals = [v]

        if "enum" in spec and v not in spec["enum"]:
            errors.append("%s 取值 %r 不在 %r 内" % (k, v, spec["enum"]))
        lo, hi = spec.get("min"), spec.get("max")
        if lo is not None or hi is not None:
            for x in vals:
                if isinstance(x, (int, float)):
                    if lo is not None and x < lo:
                        errors.append("%s=%r 低于下限 %r" % (k, x, lo))
                    if hi is not None and x > hi:
                        errors.append("%s=%r 高于上限 %r" % (k, x, hi))

    # 必填项缺失检查（有默认值的算齐全）
    for k, spec in sc.items():
        if spec.get("layer") == "meta":
            continue
        if k not in d and k not in DEFAULTS:
            only = _ONLY_FOR.get(k)
            if only and bi not in only:
                continue
            warns.append("缺少参数 %s" % k)

    # 交叉约束：这两条错了会直接改掉名单，属于必须一致的关系
    if d.get("vp_ch1") is not None and d.get("vp_ch2") is not None:
        if d["vp_ch1"] < d["vp_ch2"]:
            warns.append("vp_ch1(%.2f) < vp_ch2(%.2f)，量能档分界反了" % (d["vp_ch1"], d["vp_ch2"]))
    if isinstance(d.get("p_ch"), (list, tuple)) and len(d["p_ch"]) == 2:
        if d["p_ch"][0] > d["p_ch"][1]:
            warns.append("p_ch 区间左端点大于右端点")
    if d.get("caliber") and d["caliber"] != bi:
        errors.append("caliber=%r 与文件名 %r 不一致，容易串台" % (d["caliber"], bi))
    return errors, warns, todo


def show(bi):
    d = load(bi)
    errors, warns, todo = validate(bi, d)
    sc = schema()
    print("=== %s 生效参数（来源：内置默认 ← %s）===" % (bi, os.path.basename(prof_path(bi))))
    for layer, title in (("taste", "口味（改完即生效）"),
                         ("judge", "判据（改完须重跑格子表）"),
                         ("algo", "算法（改完须出对照报告）"),
                         ("meta", "元信息")):
        ks = [k for k, s in sc.items() if s.get("layer") == layer and k in d]
        if not ks:
            continue
        print("-- %s" % title)
        for k in sorted(ks):
            mark = "  " if sc[k].get("impl", True) else "空"
            print("  %s %-14s %-22r %s" % (mark, k, d[k], sc[k].get("desc", "")))
    if todo:
        print("-- 已留位未接档：%s" % ", ".join(sorted(set(todo))))
    for w in warns:
        print("[警告] %s" % w)
    for e in errors:
        print("[错误] %s" % e)
    print("结论：%s" % ("通过" if not errors else "%d 个错误" % len(errors)))
    return 0 if not errors else 1


def diff(b1, b2):
    d1, d2 = load(b1), load(b2)
    sc = schema()
    ks = sorted(set(d1) | set(d2))
    print("%-14s %-18s %-18s %s" % ("参数", b1, b2, "层"))
    same = 0
    for k in ks:
        if k.startswith("_") or k in ("comment", "schema"):
            continue
        v1, v2 = d1.get(k), d2.get(k)
        lay = sc.get(k, {}).get("layer", "?")
        if v1 == v2:
            same += 1
            continue
        print("%-14s %-18r %-18r %s" % (k, v1, v2, lay))
    print("（其余 %d 项相同）" % same)
    return 0


def _fp_cmd(argv):
    if len(argv) >= 2 and argv[0] == "--fp":
        print(fingerprint(argv[1]))
        return True
    return False


def main():
    args = [x for x in sys.argv[1:]]
    if not args:
        print(__doc__)
        return 2
    if "--fp" in args:
        i = args.index("--fp")
        if i + 1 >= len(args):
            print("用法：params.py --fp zigzag|strict")
            return 2
        print(fingerprint(args[i + 1]))
        return 0
    if "--diff" in args:
        i = args.index("--diff")
        b1, b2 = args[i + 1], args[i + 2]
        return diff(b1, b2)
    bi = args[0]
    d = load(bi)
    errors, warns, todo = validate(bi, d)
    if "--todo" in args:
        for k in sorted(set(todo)):
            print("%-14s %s" % (k, schema()[k].get("desc", "")))
        return 0
    if "--check" in args:
        for e in errors:
            print("[错误] %s" % e)
        for w in warns:
            print("[警告] %s" % w)
        print("%s：%s" % (bi, "通过" if not errors else "不通过"))
        return 0 if not errors else 1
    return show(bi)


if __name__ == "__main__":
    sys.exit(main())
