#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""版本日志 + 可追溯性（方案 B 核心）

目的：回答三个问题——这一版改了哪些文件、动了哪些功能、关联项有没有跟着改。
机制不是"靠记"，是文件 sha1 指纹比对 + 文件→功能反向索引 + related 闭包强制结论。

子命令：
  snapshot            把当前工作区指纹记为基线（不清日志）
  end                 结束一版：比对基线 → 反查功能 → 展开闭包 → 追加版本日志 → 更新基线
  check               闸门：未登记改动 / 关联项 pending / last_ver 不一致 → 退出码 1
  query <ID>          某功能历史被哪几版动过
  md                  由 jsonl 重新生成《版本日志.md》
  dirty               只打印未登记改动

配置文件 verlog.json（项目根）：
  roots:   [{name, path, globs[], skip[]}]   要跟踪的目录
  pc_snap: 电脑端指纹文件名（由 verlog_pc.ps1 在 Windows 生成，拷回项目根）
  meta_skip: 每次校验都会变的元数据文件（不算改动）

退出码：0 干净；1 有问题。
"""
import glob
import hashlib
import io
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
PROJ = os.path.dirname(os.path.dirname(HERE))          # 主项目目录
CFG = os.path.join(PROJ, 'verlog.json')
SNAP = os.path.join(PROJ, 'snapshot.json')
LOG = os.path.join(PROJ, '版本日志.jsonl')
MD = os.path.join(PROJ, '版本日志.md')
TBL = os.path.join(PROJ, '功能清单.json')
CHG = os.path.join(PROJ, '功能变更记录.jsonl')

VALID_IMPACT = ('changed', 'no-change', 'pending')


# ---------- 基础 ----------
def now():
    return time.strftime('%Y-%m-%d %H:%M')


def jread(p, d=None):
    if not os.path.exists(p):
        return d
    return json.load(io.open(p, encoding='utf-8'))


def sha1(p):
    h = hashlib.sha1()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 16), b''):
            h.update(b)
    return h.hexdigest()


def cfg():
    c = jread(CFG)
    if not c:
        print('缺 verlog.json')
        sys.exit(2)
    return c


def scan(root_path, globs, skip):
    """返回 {相对项目根的路径: sha1}"""
    out = {}
    for g in globs:
        for p in glob.glob(os.path.join(root_path, g), recursive=True):
            if not os.path.isfile(p):
                continue
            base = os.path.basename(p)
            if any(s in p.replace('\\', '/') for s in skip):
                continue
            if base.endswith('.bak') or '.bak-' in base or '.bak_' in base:
                continue
            rel = os.path.relpath(p, PROJ).replace('\\', '/')
            out[rel] = sha1(p)
    return out


def fingerprint():
    c = cfg()
    files = {}
    for r in c['roots']:
        rp = os.path.join(PROJ, r['path'])
        if os.path.isdir(rp):
            files.update(scan(rp, r['globs'], r.get('skip', [])))
    # 电脑端指纹（另一台机器生成，拷回项目根）
    pcs = c.get('pc_snap')
    if pcs:
        d = jread(os.path.join(PROJ, pcs))
        if d and d.get('files'):
            for k, v in d['files'].items():
                files['pc:' + k] = v
            files['__pc_ts__'] = d.get('ts', '')
    for m in c.get('meta_skip', []):
        files.pop(m, None)
    return files


def diff(old, new):
    ch, add, rm = [], [], []
    for k, v in new.items():
        if k == '__pc_ts__':
            continue
        if k not in old:
            add.append(k)
        elif old[k] != v:
            ch.append(k)
    for k in old:
        if k != '__pc_ts__' and k not in new:
            rm.append(k)
    return sorted(ch), sorted(add), sorted(rm)


# ---------- 文件 → 功能 反向索引 ----------
_SPLIT = None


def index():
    """{token: [feature_id...]}；token 含文件名、去扩展名、代码符号"""
    global _SPLIT
    t = jread(TBL, {'features': []})
    idx = {}
    for f in t['features']:
        toks = set()
        for raw in [f.get('code', ''), f.get('spec', '')]:
            for tk in raw.replace('/', ' ').replace(';', ' ').replace(',', ' ').replace('，', ' ').split():
                tk = tk.strip('`()（）[]:：。、"\'')
                if not tk or len(tk) < 3:
                    continue
                toks.add(tk)
                if '.' in tk:
                    toks.add(tk.split('.')[0])
        for tk in toks:
            idx.setdefault(tk, []).append(f['id'])
    return idx


def hit_features(files):
    idx = index()
    hit = {}
    for f in files:
        base = os.path.basename(f)
        keys = {f, base, base.rsplit('.', 1)[0]}
        if f.startswith('pc:'):
            keys.add(f[3:])
            keys.add(os.path.basename(f[3:]).rsplit('.', 1)[0])
        for k in keys:
            for fid in idx.get(k, []):
                hit.setdefault(fid, set()).add(os.path.basename(f))
    return hit


def features_by_id():
    return {f['id']: f for f in jread(TBL, {'features': []})['features']}


def closure(ids):
    """related 传递闭包（两层够用，防环）"""
    fb = features_by_id()
    out = set(ids)
    for _ in range(1):   # 只展开一层：直接 related 才算「关联项」，传两层会把无关功能全卷进来
        new = set()
        for i in out:
            for r in (fb.get(i, {}).get('related') or []):
                if r not in out:
                    new.add(r)
        out |= new
    return out


# ---------- 校验 ----------
def log_rows():
    if not os.path.exists(LOG):
        return []
    return [json.loads(l) for l in io.open(LOG, encoding='utf-8') if l.strip()]


def validate(rows=None, check_dirty=True):
    """返回 (errors, warns)"""
    rows = rows if rows is not None else log_rows()
    fb = features_by_id()
    err, warn = [], []

    seen = {}
    for r in rows:
        v = r.get('ver')
        if not v:
            err.append('有条目缺 ver')
            continue
        if v in seen:
            err.append('版本重复：%s' % v)
        seen[v] = r
        for k in ('code', 'date', 'trigger', 'files', 'features', 'impact', 'checks'):
            if k not in r:
                err.append('%s 缺字段 %s' % (v, k))
        for im in r.get('impact', []):
            if im.get('r') not in VALID_IMPACT:
                err.append('%s 关联项 %s 结论非法：%s' % (v, im.get('id'), im.get('r')))
            if im.get('r') == 'pending':
                err.append('%s 关联项 %s 仍 pending（未给结论不许交付）' % (v, im.get('id')))
            if im.get('r') in ('changed', 'no-change') and not (im.get('why') or '').strip():
                err.append('%s 关联项 %s 缺 why' % (v, im.get('id')))
        for i in r.get('features', []):
            if i not in fb:
                err.append('%s 引用了不存在的功能 %s' % (v, i))

    # 反向：功能 last_ver 必须等于日志里最后一次触及它的版本
    last = {}
    for r in rows:
        touched = set(r.get('features', []))
        touched |= {im['id'] for im in r.get('impact', []) if im.get('r') == 'changed'}
        for i in touched:
            last[i] = r.get('ver')
    no_lv = []
    for fid, f in fb.items():
        lv = f.get('last_ver')
        if not lv:
            no_lv.append(fid)
        elif last.get(fid) and lv != last.get(fid):
            err.append('%s last_ver=%s，但日志最后触及是 %s' % (fid, lv, last.get(fid)))
        elif not last.get(fid):
            warn.append('%s last_ver=%s，日志中无对应记录' % (fid, lv))
    if no_lv:
        warn.append('%d 条功能未纳入版本日志（历史待补齐，不阻断）：%s'
                    % (len(no_lv), ','.join(no_lv[:8]) + ('…' if len(no_lv) > 8 else '')))

    if check_dirty:
        cur = fingerprint()
        old = jread(SNAP, {})
        ch, add, rm = diff(old.get('files', {}), cur) if old else ([], [], [])
        if ch or add or rm:
            err.append('有未登记的改动：改 %d / 新增 %d / 删除 %d → 跑 verlog.py end 登记'
                       % (len(ch), len(add), len(rm)))
            for x in (ch + add)[:12]:
                err.append('    改动未登记：%s' % x)
    return err, warn


# ---------- 命令 ----------
def cmd_snapshot(a):
    fp = fingerprint()
    jread  # noqa
    json.dump({'ts': now(), 'files': fp}, io.open(SNAP, 'w', encoding='utf-8'),
              ensure_ascii=False, indent=0, sort_keys=True)
    print('基线已记：%d 个文件 @ %s' % (len([k for k in fp if k != '__pc_ts__']), now()))


def opt(a, name, default=None):
    for i, x in enumerate(a):
        if x == '--' + name:
            return a[i + 1] if i + 1 < len(a) else ''
        if x.startswith('--' + name + '='):
            return x.split('=', 1)[1]
    return default


# ---------- 8.9.53：版本号三段规则 ----------
# 前段：底层基线（选股框架 / 数据口径），不轻易动
# 中段：新增一个能独立用的功能模块 → 中段 +1、末位归零
# 末位：已有模块的修补、参数微调、文案、bug 修复
def last_ver():
    try:
        for ln in reversed(open(LOG, encoding='utf-8').read().strip().split('\n')):
            if not ln.strip():
                continue
            return json.loads(ln).get('ver', '')
    except Exception:
        pass
    return ''


def check_ver_rule(ver, kind):
    """返回错误文本；空串表示通过。kind=feat 新模块 / fix 修补 / 空=只警告"""
    def parts(v):
        try:
            a = [int(x) for x in v.split('.')]
            while len(a) < 3:
                a.append(0)
            return a[:3]
        except Exception:
            return None
    cur = parts(ver)
    if cur is None:
        return '版本号格式应为 X.Y.Z，收到 %s' % ver
    prev = parts(last_ver())
    if prev is None:
        return ''
    if kind == 'feat':
        if cur[2] != 0:
            return ('新模块（--kind feat）末位必须归零：应写成 %d.%d.0，收到 %s'
                    % (cur[0], cur[1] + 1 if cur[1] <= prev[1] else cur[1], ver))
        if cur[1] <= prev[1] and cur[0] == prev[0]:
            return ('新模块（--kind feat）中段必须 +1：上一版 %s，本轮应 ≥ %d.%d.0'
                    % (last_ver(), prev[0], prev[1] + 1))
    elif kind == 'fix':
        if cur[1] != prev[1] or cur[0] != prev[0]:
            return ('修补（--kind fix）只加末位：上一版 %s，本轮应为 %d.%d.%d'
                    % (last_ver(), prev[0], prev[1], prev[2] + 1))
        if cur[2] != prev[2] + 1:
            return '修补（--kind fix）末位应连续 +1：上一版 %s，本轮应为 %d.%d.%d' % (
                last_ver(), prev[0], prev[1], prev[2] + 1)
    return ''


def cmd_end(a):
    ver = opt(a, 'ver')
    if not ver:
        print('用法：verlog.py end --ver 7.13 --code 76 --trigger "一句话" [--features F-077] '
              '[--impact impact.json] [--why-file f.json] [--rollback a.java.bak]')
        return 2
    vk = opt(a, 'kind', '')
    verr = check_ver_rule(ver, vk)
    if verr:
        print('ERR 版本号规则：%s' % verr)
        print('    规则：新模块升中段并归零（8.10.0），修补只加末位（8.9.53）。见《版本号规则.md》')
        return 2
    if not vk:
        print('  提示：未声明 --kind feat|fix，跳过版本号规则校验')
    cur = fingerprint()
    old = jread(SNAP, {})
    if not old:
        print('没有基线，先跑 verlog.py snapshot（或首次就把它当作基线）')
        return 2
    ch, add, rm = diff(old['files'], cur)
    # 只有「内容变了」才算触及功能；首次纳入指纹的新文件需显式声明（否则每次建基线都误伤）
    changed = ch
    hit = hit_features(ch)

    declared = [x for x in (opt(a, 'features', '') or '').split(',') if x]
    hit_ids = set(hit)
    decl_set = set(declared)
    unknown = decl_set - set(features_by_id())
    if unknown:
        print('声明了不存在的功能：%s' % ','.join(sorted(unknown)))
        return 2

    close = closure(hit_ids | decl_set)
    impfile = opt(a, 'impact')
    manual = {}
    if impfile and os.path.exists(impfile):
        for x in jread(impfile, []):
            manual[x['id']] = x

    impact = []
    for fid in sorted(close):
        if fid in manual:
            impact.append(manual[fid])
        elif fid in hit_ids:
            impact.append({'id': fid, 'r': 'changed',
                           'why': '指纹命中：%s' % ','.join(sorted(hit[fid])[:4])})
        else:
            impact.append({'id': fid, 'r': 'pending', 'why': ''})

    # 文件清单（含"为什么"）
    whyf = opt(a, 'why-file')
    why = {}
    if whyf and os.path.exists(whyf):
        why = jread(whyf, {})
    explicit = [x for x in (opt(a, 'files', '') or '').split(',') if x]
    if explicit:
        changed = [f for f in explicit if f in cur]
        miss = [f for f in explicit if f not in cur]
        if miss:
            print('以下文件不在当前指纹里（路径写错？）：%s' % ','.join(miss))
        hit = hit_features(changed)
    files = [{'p': f, 'sha1': cur[f][:12], 'why': why.get(os.path.basename(f.replace('pc:', '')), '')} for f in changed]
    files += [{'p': f, 'sha1': cur[f][:12], 'why': '新纳入指纹（不计入触及）', 'new': True} for f in add]

    # 校验结果：取功能变更记录里最后一条「校验」
    checks = {'total': 0, 'fail': 0}
    if os.path.exists(CHG):
        for l in io.open(CHG, encoding='utf-8'):
            try:
                r = json.loads(l)
            except Exception:
                continue
            if r.get('action') == '校验':
                note = r.get('note', '')
                import re
                m = re.search(r'(\d+) 项断言.*FAIL (\d+)', note)
                if m:
                    checks = {'total': int(m.group(1)), 'fail': int(m.group(2))}

    row = {
        'ver': ver,
        'code': int(opt(a, 'code', '0') or 0),
        'date': opt(a, 'date', now()),
        'trigger': opt(a, 'trigger', ''),
        'files': files,
        'features': sorted(hit_ids | decl_set),
        'impact': impact,
        'checks': checks,
        'rollback': [x for x in (opt(a, 'rollback', '') or '').split(',') if x],
        'pc': opt(a, 'pc', ''),
        'removed': rm,
    }
    rows = log_rows()
    if rows and rows[-1].get('ver') == ver:
        prev = rows[-1]
        # 同版本重跑：文件清单必须按路径并集，不能拿本次的小 diff 覆盖上一轮的大清单。
        # 8.45.1 / 8.46.0 就是这样只剩 tests/verify_tbl.py 的——第一轮记了 12 个文件，
        # 之后只改了 verify_tbl.py 再 end 一次，changed 非空就走了覆盖分支，原清单丢失。
        merged = {f['p']: dict(f) for f in (prev.get('files') or [])}
        for f in row['files']:
            old = merged.get(f['p'])
            if old:
                old.update({k: v for k, v in f.items() if v})
                merged[f['p']] = old
            else:
                merged[f['p']] = dict(f)
        order = [f['p'] for f in (prev.get('files') or [])] + [f['p'] for f in row['files']]
        seen_p = []
        for p in order:
            if p not in seen_p:
                seen_p.append(p)
        row['files'] = [merged[p] for p in seen_p]
        row['features'] = sorted(set(row['features']) | set(prev.get('features', [])))
        im = {i['id']: i for i in prev.get('impact', [])}
        im.update({i['id']: i for i in row['impact']})
        order = [i['id'] for i in prev.get('impact', [])] + [i['id'] for i in row['impact']]
        seen = []
        for k in order:
            if k not in seen:
                seen.append(k)
        row['impact'] = [im[k] for k in seen]
        rows[-1] = row
    else:
        rows = rows + [row]
    json.dump({}, io.open(os.devnull, 'w'))  # noop
    with io.open(LOG, 'w', encoding='utf-8') as fp:
        for r in rows:
            fp.write(json.dumps(r, ensure_ascii=False) + '\n')

    # 回写功能的 last_ver
    fb = features_by_id()
    tbl = jread(TBL)
    touched = set(row['features']) | {i['id'] for i in impact if i['r'] == 'changed'}
    for f in tbl['features']:
        if f['id'] in touched:
            f['last_ver'] = ver
    json.dump(tbl, io.open(TBL, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

    cmd_md(a)
    err, warn = validate(rows, check_dirty=False)
    if not err:
        json.dump({'ts': now(), 'files': cur}, io.open(SNAP, 'w', encoding='utf-8'),
                  ensure_ascii=False, indent=0, sort_keys=True)
    else:
        print('  （有未结项，基线不更新，差异保留到下次 end）')
    print('已登记 %s：改 %d 文件 / 新纳入 %d，触及 %d 功能，关联项 %d 条' %
          (ver, len([f for f in files if not f.get('new')]), len(add), len(row['features']), len(impact)))
    if add:
        print('  新增文件需显式声明对应功能（--features），否则只记指纹不入影响面')
    for x in err:
        print('  ERR %s' % x)
    if err:
        print('→ 关联项还有 pending，补齐后重跑（或改 impact 文件再 end --fix）')
        return 1
    return 0


def cmd_check(a):
    err, warn = validate()
    for w in warn:
        print('WARN %s' % w)
    for e in err:
        print('FAIL %s' % e)
    print('verlog check：%d 问题，%d 提醒' % (len(err), len(warn)))
    return 1 if err else 0


def cmd_query(a):
    if not a:
        print('用法：verlog.py query F-071')
        return 2
    key = a[0]
    n = 0
    for r in log_rows():
        touched = key in r.get('features', []) or any(
            i['id'] == key and i['r'] == 'changed' for i in r.get('impact', []))
        if not touched:
            continue
        n += 1
        print('%s (code %s, %s) %s' % (r['ver'], r.get('code'), r.get('date'), r.get('trigger', '')))
        for f in r.get('files', []):
            print('    %s  %s' % (f['p'], f.get('why', '')))
        for i in r.get('impact', []):
            if i['id'] == key:
                print('    → 本项：%s %s' % (i['r'], i.get('why', '')))
    print('%s 共 %d 版记录' % (key, n))
    return 0


def cmd_md(a=None):
    rows = log_rows()
    if not rows:
        return 0
    out = ['# 版本日志（自动生成，勿手改）', '',
           '> 来源：`版本日志.jsonl`；指纹基线：`snapshot.json`；生成 %s。' % now(),
           '> 分工：本文件记「改了什么、影响谁」；`迭代日志.md` 记「为什么改」。',
           '> 关联项结论三态：changed 跟着改 / no-change 看过不受影响 / pending 未处理（会阻断校验）。', '']
    out.append('| 版本 | code | 日期 | 触发 | 文件 | 功能 | 校验 |')
    out.append('|---|---|---|---|---|---|---|')
    for r in reversed(rows):
        out.append('| %s | %s | %s | %s | %d | %s | %d 项/FAIL %d |' % (
            r['ver'], r.get('code', ''), r.get('date', ''), r.get('trigger', ''),
            len(r.get('files', [])), ','.join(r.get('features', [])) or '—',
            r.get('checks', {}).get('total', 0), r.get('checks', {}).get('fail', 0)))
    out.append('')
    for r in reversed(rows):
        out.append('## %s（code %s）· %s' % (r['ver'], r.get('code', ''), r.get('date', '')))
        out.append('')
        out.append('**触发**：%s' % (r.get('trigger') or '—'))
        if r.get('backfill'):
            out.append('')
            out.append('> %s' % r['backfill'])
        out.append('')
        if r.get('files'):
            out.append('**改动文件**（sha1 前 12 位）')
            out.append('')
            out.append('| 文件 | sha1 | 改了什么 |')
            out.append('|---|---|---|')
            for f in r['files']:
                out.append('| `%s` | %s | %s |' % (
                    f['p'], ('`%s`' % f['sha1']) if f.get('sha1') else '—（补录无指纹）',
                    f.get('why') or '—'))
            out.append('')
        else:
            out.append('（无源文件改动：仅表/配置/文档）')
            out.append('')
        out.append('**触及功能**：%s' % (', '.join(r.get('features', [])) or '—'))
        out.append('')
        if r.get('impact'):
            out.append('**关联项结论**')
            out.append('')
            out.append('| 功能 | 结论 | 说明 |')
            out.append('|---|---|---|')
            mk = {'changed': '✅ 跟着改', 'no-change': '➖ 不受影响', 'pending': '⏳ 待处理'}
            for i in r['impact']:
                out.append('| %s | %s | %s |' % (i['id'], mk.get(i['r'], i['r']), i.get('why') or '—'))
            out.append('')
        out.append('**校验**：%d 项断言，FAIL %d ｜ **回滚点**：%s ｜ **电脑端**：%s' % (
            r.get('checks', {}).get('total', 0), r.get('checks', {}).get('fail', 0),
            ', '.join('`%s`' % x for x in r.get('rollback', [])) or '—',
            r.get('pc') or '—'))
        out.append('')
    io.open(MD, 'w', encoding='utf-8').write('\n'.join(out))
    print('已生成 %s（%d 版）' % (os.path.basename(MD), len(rows)))
    return 0


def cmd_dirty(a):
    cur = fingerprint()
    old = jread(SNAP, {})
    ch, add, rm = diff(old.get('files', {}), cur) if old else ([], sorted(cur), [])
    for k in ch:
        print('改  %s' % k)
    for k in add:
        print('增  %s' % k)
    for k in rm:
        print('删  %s' % k)
    print('共 %d 处未登记' % (len(ch) + len(add) + len(rm)))
    return 0


CMDS = {'snapshot': cmd_snapshot, 'end': cmd_end, 'check': cmd_check,
        'query': cmd_query, 'md': cmd_md, 'dirty': cmd_dirty}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in CMDS:
        print(__doc__)
        return 2
    try:
        return CMDS[sys.argv[1]](sys.argv[2:])
    except BrokenPipeError:      # 管道给 head 时不算错
        return 0


if __name__ == '__main__':
    sys.exit(main())
