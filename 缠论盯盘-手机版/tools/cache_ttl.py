# -*- coding: utf-8 -*-
"""快照类缓存的 TTL 工具（8.34.6 起只作手动排查用，产线不再调用它）。

TTL 的唯一事实源已经搬到 tools/data_sources/*.json 的 freshness 字段，
由 update_all.py 读取并执行；这里保留纯函数，方便人工算新鲜度，
ttl_of(name) 直接从声明里取 TTL，避免文档写一套、代码跑另一套（8.34.5 的老毛病）。

与日线（只增不改、按交易日历增量）不同，names/board/ann/flow/指数这类「快照」会随时间变化，
适合用 TTL：TTL 内直接用本地文件，过期才重拉；重拉失败保留旧文件，绝不用空数据覆盖。

提供：
  is_fresh(path, ttl_sec)        按 mtime 判定是否仍在 TTL 内
  atomic_write(path, obj)        先写 .tmp 再替换，避免半截文件
  load_if_fresh(path, ttl_sec)  TTL 内返回对象，否则 None
  stale_report(patterns, ttl)   扫描一批缓存报告新鲜度（不联网）
  ttl_of(name)                   从 data_sources 声明里取 TTL 小时数，取不到返回 None
"""
import glob
import json
import os
import time


def is_fresh(path, ttl_sec):
    try:
        return (time.time() - os.path.getmtime(path)) <= ttl_sec
    except OSError:
        return False


def atomic_write(path, obj):
    d = os.path.dirname(path)
    if d:
        os.makedirs(d, exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False)
    os.replace(tmp, path)


def load_if_fresh(path, ttl_sec):
    if not is_fresh(path, ttl_sec):
        return None
    try:
        with open(path, encoding="utf-8") as fp:
            return json.load(fp)
    except Exception:
        return None


def stale_report(patterns, ttl_sec):
    rows = []
    for pat in patterns:
        for p in sorted(glob.glob(pat)):
            rows.append((p, is_fresh(p, ttl_sec)))
    return rows


def ttl_of(name):
    """从 data_sources 声明里取该源的 TTL（小时）。取不到或不是 TTL 型返回 None。"""
    import io
    import json
    fp = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                      "data_sources", "%s.json" % name)
    try:
        d = json.load(io.open(fp, encoding="utf-8"))
    except Exception:
        return None
    fr = d.get("freshness") or {}
    if fr.get("type") != "ttl":
        return None
    try:
        return float(fr.get("ttl_hours"))
    except Exception:
        return None
