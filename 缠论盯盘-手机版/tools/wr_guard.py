# -*- coding: utf-8 -*-
"""winrate.json / wr_live.json 落盘护栏（9.10.27）。

为什么要有这个：
  2026-12-03 有人为了看用法执行了 `python3 gen_winrate.py --help`。该脚本不认参数、
  入口即执行，把线上 winrate.json（42914B / 2521952 样本 / date=20261201）覆盖成
  旧口径小表（2129B / 22407 样本 / date=2026-11-26）。事后全项目 find，只剩被覆盖的
  那份和 .candidate.json，**没有任何字节级备份**——因为旧实现是
  `os.replace(a.out, "winrate_prev.json")`：单槽、移动而非复制、下一次写入再踩一次。
  结果这张表不可恢复。

  这张表不是手机分发表（手机只拉 wr_zigzag / wr_strict，cdn_map 18 项里没有它）。
  它真正的用途是：
    - bt_portfolio v2/v3/v4 复刻线上决策用的 R250EXP 源；
    - allpool / pack_t1 / compare_bi 的「全市场旧表」基准；
    - gen_drift 写 ints.DRIFT、optwin 注入 rg* 的落点；
    - PC 面板 wr_live.json 的同源伙伴（F-076 守的就是这条）。
  所以它坏掉时页面看不出来，却会让回测静默算偏——缺格按 0 补，不报错。

本模块只做三件事，不改任何口径、不改任何阈值：
  1) snapshot(path)        —— 按 version 留档 <stem>.prev.<version>.json，保留 keep 份；
  2) atomic_dump(obj,path) —— 先写 .tmp 再 os.replace，避免半截文件；
  3) write_status(...)     —— 每次运行都写 winrate.status.json 并追加 jsonl，
                              让「未过门 / 降级」成为可读状态，而不是靠文件名猜。
"""
import glob
import io
import json
import os
import time

HERE = os.path.dirname(os.path.abspath(__file__))
STATUS = os.path.join(HERE, 'winrate.status.json')
STATUS_LOG = os.path.join(HERE, 'winrate.status.jsonl')
KEEP = 7


def _version_of(path):
    """读文件里的 version；读不出来就用修改时间兜底，绝不让快照因解析失败而丢失。"""
    try:
        with io.open(path, encoding='utf-8') as f:
            v = json.load(f).get('version')
        if v:
            return str(v).replace('/', '_').replace(' ', '_')
    except Exception:
        pass
    return 'unknown-%d' % int(os.path.getmtime(path))


def snapshot(path, keep=KEEP):
    """把现有文件按版本号复制一份留档，并清掉超量的旧档。返回快照路径或 None。

    与旧实现的区别：旧的是 os.replace（移动、源消失、只剩一份）；
    这里是 copy2（源不动、按版本累积）。写入失败时源文件仍然完整可用。
    """
    if not os.path.exists(path):
        return None
    d, name = os.path.split(path)
    stem = name[:-5] if name.endswith('.json') else name
    dst = os.path.join(d, '%s.prev.%s.json' % (stem, _version_of(path)))
    try:
        if os.path.abspath(dst) != os.path.abspath(path):
            with io.open(path, 'rb') as src, io.open(dst, 'wb') as out:
                out.write(src.read())
    except Exception:
        return None
    # 只清理同一 stem 的 prev 档，按修改时间保留最新 keep 份
    olds = sorted(glob.glob(os.path.join(d, stem + '.prev.*.json')), key=os.path.getmtime, reverse=True)
    for p in olds[keep:]:
        try:
            os.remove(p)
        except Exception:
            pass
    return dst


def atomic_dump(obj, path):
    """先写 .tmp 再 rename：中途崩了也不会留下半截 JSON。"""
    tmp = path + '.tmp'
    with io.open(tmp, 'w', encoding='utf-8') as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)
    return path


def write_status(version, passed, gate=None, samples=None, date=None,
                 formal=None, out=None, note=None, extra=None, status_path=None):
    """记录本次落盘的真实状态。过门/未过门都写，覆盖 winrate.status.json 并追加 jsonl。

    degraded=True 的含义：正式表存在，但它不是一次「过门」写入的产物
    （门未过时脚本只写 candidate，正式表留在旧版；若正式表被外部改动则更严重）。
    """
    gate = gate or []
    failed = [g.get('name') for g in gate if g.get('hard', True) and not g.get('ok')]
    formal_exists = bool(formal and os.path.exists(formal))
    st = {
        'ts': time.strftime('%Y-%m-%d %H:%M:%S'),
        'version': version,
        'passed': bool(passed),
        'degraded': bool(formal_exists and not passed),
        'samples': samples,
        'date': str(date) if date else None,
        'gate': {
            'ok': bool(all(g.get('ok') for g in gate if g.get('hard', True))) if gate else bool(passed),
            'failed': failed,
            'items': gate,
        },
        'formal': os.path.basename(formal) if formal else None,
        'written': os.path.basename(out) if out else None,
    }
    if note:
        st['note'] = note
    if extra:
        st.update(extra)
    path = status_path or STATUS
    atomic_dump(st, path)
    try:
        with io.open(path[:-5] + '.jsonl' if path.endswith('.json') else path + '.jsonl', 'a', encoding='utf-8') as f:
            f.write(json.dumps(st, ensure_ascii=False) + '\n')
    except Exception:
        pass
    return st
