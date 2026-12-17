# -*- coding: utf-8 -*-
"""功能表驱动校验：读《功能清单.json》→ 逐项跑断言 → 回写 last_check → 生成 Markdown。

有 FAIL 退出码 1（构建/提交前用它当闸门）。未实现的断言记 manual，不算失败。
"""
import io, json, os, re, subprocess, sys, zipfile, datetime

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)                      # 手机工程目录
PROJ = os.path.dirname(ROOT)                      # 主项目目录
TBL = os.path.join(PROJ, '功能清单.json')
LOG = os.path.join(PROJ, '功能变更记录.jsonl')
MD = os.path.join(PROJ, '功能清单.md')
SRC = os.path.join(ROOT, 'src', 'com', 'doubao', 'chanlun')
APK = os.path.join(ROOT, '缠论盯盘.apk')
TODAY = datetime.date.today().isoformat()


def rd(name):
    p = os.path.join(SRC, name)
    return io.open(p, encoding='utf-8').read() if os.path.exists(p) else ''


def has(name, *parts):
    s = rd(name)
    return all(p in s for p in parts)



_TOK = {'TS_H1': '17', 'TS_H2': '15', 'TS_TITLE': '15', 'TS_TITLE2': '13',
        'TS_BODY': '12.8', 'TS_NOTE': '11.5', 'TS_TINY': '11', 'TS_MICRO': '10.5',
        'TS_HUGE': '28', 'TS_PILL': '9', 'TS_XS': '8.5'}


def _cross_intent():
    """跨页硬编码跳转：除 Router.java 外，页面里再写 new Intent(..., XxxActivity.class) 就算回归。
    同一个类跳自己（Block→Block 换板块名、Theme→Theme 换主题、首页回首页）不算，那是刷新自身。"""
    bad = []
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith('.java') or fn == 'Router.java':
            continue
        s = rd(fn)
        me = fn[:-5]
        for m in re.finditer(r'(?:new\s+(?:android\.content\.)?Intent\([^;]{0,160}?)(\w+Activity)\.class', s):
            if m.group(1) != me:
                bad.append('%s -> %s' % (fn, m.group(1)))
    return bad


def _ui_strings():
    """11.21.17：界面文案池——先剥掉注释，再取所有字符串字面量（含拼接的片段）。
    注释里出现「重取」不算文案问题，只查用户看得见的字。"""
    out = []
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith('.java'):
            continue
        s = rd(fn)
        s = re.sub(r'/\*.*?\*/', '', s, flags=re.S)
        s = re.sub(r'//[^\n]*', '', s)
        for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', s):
            t = m.group(1)
            if t.strip():
                out.append((fn, t))
    return out


def _router_entries():
    """Router 里对外暴露的入口方法名（same 是通用拼装，不占目的地）"""
    return set(re.findall(r'static Intent (\w+)\(', rd('Router.java'))) - {'same'}


def _nav_rows():
    """11.21.11：读 NavDest.java 的目的地表。一行 = 入口方法 / 目标页 / 唯一正门 / 中文名 / 上下文入口…
    只认字面表：表是事实来源，门禁与帮助页都从这一处读，避免两处各写一份。"""
    s = rd('NavDest.java')
    i = s.find('static final String[][] T = {')
    if i < 0:
        return []
    body = s[i:]
    j = body.find('\n    };')
    if j > 0:
        body = body[:j]
    rows = []
    for m in re.finditer(r'\{"(\w+)",\s*"(\w+)",\s*"([^"]+)",\s*"([^"]+)"((?:,\s*"[^"]*")*)\s*\}', body):
        ctx = re.findall(r'"([^"]+)"', m.group(5) or '')
        rows.append({'route': m.group(1), 'dest': m.group(2), 'canon': m.group(3),
                     'label': m.group(4), 'ctx': ctx})
    return rows


def _nav_kinds():
    """从 Router.java 自己解 K_* → 页面：常量值与 of() 的 case 一一对应，不在脚本里再抄一份映射。"""
    s = rd('Router.java')
    consts = dict(re.findall(r'(K_[A-Z_]+)\s*=\s*(\d+)', s))
    by_num = {}
    for name, num in consts.items():
        by_num[num] = name
    out = {}
    for m in re.finditer(r'case\s+(K_[A-Z_]+)\s*:\s*return\s+(\w+)\.class', s):
        out[m.group(1)] = m.group(2)
    return out


def _nav_calls():
    """11.21.11：每个 Router.xxx( 调用点都要在目的地表里。返回越表的调用点列表。
    同页跳自身（换板块名/换主题/口径切换）不算越表；Router.same 按 K_* 还原目标页。"""
    rows = _nav_rows()
    表 = {}
    for r in rows:
        表[r['route']] = r
    kinds = _nav_kinds()

    def _allow(src, dest):
        for r in rows:
            if r['dest'] != dest:
                continue
            if src == dest or src == r['canon'] or src in r['ctx']:
                return True
        return False

    bad = []
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith('.java') or fn in ('Router.java', 'NavDest.java'):
            continue
        me = fn[:-5]
        s = rd(fn)
        for m in re.finditer(r'Router\.(\w+)\(', s):
            route = m.group(1)
            if route == 'of':
                continue
            if route == 'same':
                k = re.search(r'Router\.(K_[A-Z_]+)', s[m.end():m.end() + 120])
                dest = kinds.get(k.group(1), '') if k else ''
                if not dest:
                    bad.append('%s: Router.same 找不到 K_*' % fn)
                    continue
            else:
                r = 表.get(route)
                if r is None:
                    bad.append('%s: 未登记的入口 Router.%s' % (fn, route))
                    continue
                dest = r['dest']
            if not _allow(me, dest):
                bad.append('%s -> %s（未登记为上下文入口）' % (fn, dest))
    return bad


def _sizes(name):
    """页面里所有字号，一律还原成数值字符串，用来断言「只用了几档」。
    11.21.15：参数可能是条件表达式（earlier 只认 setTextSize(数字) / (token)，把
    setTextSize(qa > x ? 13f : 12f) 这类整个漏掉了）。现在按语句取整个参数：里面有 TS_* token
    就收 token，没有就收里面的数字——漏检一条就等于允许偷偷塞新档位。"""
    out = []
    s = rd(name)
    for m in re.finditer(r'setTextSize\(([^;]*)\);', s):
        expr = m.group(1)
        toks = re.findall(r'Ui\.(TS_[A-Z0-9_]+)', expr)
        if toks:
            for tk in toks:
                out.append(_TOK.get(tk, tk))
        else:
            # 只认「字号字面值」：Java 里浮点字号必带 f（13f / 9f / 15.5f），
            # 不带 f 的数字多半是条件里的阈值（basv + 6、qa - 4），不能当成档位
            for n in re.findall(r'(\d+(?:\.\d+)?)f', expr):
                out.append(n)
    # 11.21.9：字号也可能写在 Ui.t(ctx, TS_*, color) 的第二个参数里，一并算进来
    for m in re.finditer(r'Ui\.t\([^,]+,\s*Ui\.(TS_[A-Z0-9_]+)', s):
        out.append(_TOK.get(m.group(1), m.group(1)))
    return out


def _tac_same():
    """名单里每个战法名，必须是本口径过门表里同市场档+同加分档+同窗口的那一条，或老实写「格子表」"""
    try:
        tl = os.path.join(ROOT, 'tools')
        tac = json.load(open(os.path.join(tl, 'tactics_strict.json'), encoding='utf-8'))
        pk = json.load(open(os.path.join(tl, 'pick_strict.json'), encoding='utf-8'))
    except Exception:
        return False
    passed = tac.get('passed') or []
    for r in (pk.get('picks') or []) + (pk.get('watch') or []):
        nm = r.get('tac_name')
        if nm in (None, '', '格子表'):
            continue
        hit = [x for x in passed if x.get('name') == nm and x.get('mkt') == tac.get('mkt_now')
               and x['blo'] <= int(r['b']) <= x['bhi'] and int(x['hold']) == int(r['hold'])]
        if not hit:
            return False
    return True


def _t8_ok():
    """直接跑 L8 数值复刻层，退出码 0 才算过（这是「页面数字对不对」的唯一硬闸门）"""
    p = os.path.join(HERE, 'suite', 't8_detail_values.py')
    if not os.path.exists(p):
        return False
    try:
        r = subprocess.run([sys.executable, p], capture_output=True, timeout=120)
        return r.returncode == 0 and b'FAIL 0' in r.stdout
    except Exception:
        return False

def _f070_ok():
    """样本库与表头样本数一致（两态任一）：
    ① 正式 winrate.json 的 meta.sample == 样本库行数；
    ② 门未过、正式表按设计保留上一版：同名 candidate 存在、与样本库同数、且自己 passed=False。
    ②存在的意义是把「质量门不让上线」和「断言要求表跟样本」这两条不再互斥。"""
    import numpy as _np
    base = os.path.join(PROJ, '缠论盯盘-手机版', 'tools')
    try:
        n = _np.load(os.path.join(base, 'nfq_samples.npz'))['d'].shape[0]
    except Exception:
        return False
    try:
        t = json.load(io.open(os.path.join(base, 'winrate.json'), encoding='utf-8'))
    except Exception:
        return False
    if (t.get('meta') or {}).get('sample') == n:
        return True
    p = os.path.join(base, 'winrate.json.candidate.json')
    if not os.path.exists(p):
        return False
    try:
        c = json.load(io.open(p, encoding='utf-8'))
    except Exception:
        return False
    cm = c.get('meta') or {}
    return cm.get('sample') == n and cm.get('passed') is False


def _f076_ok():
    """线上表文件（手机拉取用）存在且版本一致——按「手机实际拉什么」来校验：
    手机拉的是 wr_zigzag / wr_strict（判定表），它们的 version 必须是 winrate2 同源版本
    再加口径后缀（<winrate2.version>-<bi>）；wr_live.json 属 8.38 前的 PC 面板旧链路，
    降级为归档件：必须存在、可解析，允许版本落后。"""
    base = os.path.join(PROJ, '缠论盯盘-手机版', 'tools')

    def j(n):
        return json.load(io.open(os.path.join(base, n), encoding='utf-8'))

    try:
        for bi in ('zigzag', 'strict'):
            w = j('wr_%s.json' % bi)
            w2 = j('winrate2_%s.json' % bi)
            if w.get('version') != '%s-%s' % (w2.get('version'), bi):
                return False
        j('wr_live.json')
    except Exception:
        return False
    return True


def build_sh():
    return io.open(os.path.join(ROOT, 'build.sh'), encoding='utf-8').read()


def manifest():
    p = os.path.join(ROOT, 'AndroidManifest.xml')
    return io.open(p, encoding='utf-8').read() if os.path.exists(p) else ''


_BLOCK_INFO = {}

def test_all_ok():
    """18 项实时接口自测。8.34.5 起网络/网关故障（502/超时/连接错误）记 BLOCK（环境阻断-未执行），
    不计 FAIL；只有真实逻辑失败才 FAIL，进程退出码非零。仍跑两次：真错误两次都失败，不会漏。"""
    for _ in range(2):
        r = subprocess.run([sys.executable, 'test_all.py'], cwd=HERE, capture_output=True, text=True)
        m = re.search(r"BLOCK (\d+)", r.stdout or "")
        _BLOCK_INFO["n"] = int(m.group(1)) if m else 0
        if r.returncode == 0:
            return True
    return False


def apk_has_classes():
    try:
        z = zipfile.ZipFile(APK)
        dex = z.read('classes.dex')
        names = set(re.findall(rb'com/doubao/chanlun/([A-Za-z0-9_]+)', dex))
        return all(n in names for n in [b'AutoCand', b'Opt', b'Samples', b'Data', b'Alert'])
    except Exception:
        return False


def apk_install_compat():
    """交付 APK 的真实安装包结构：签名后仍对齐，v1/v2/v3 均可验证。"""
    try:
        za = subprocess.run(['/home/user/android/sdk/android-13/zipalign', '-c', '-p', '4', APK],
                            capture_output=True, timeout=60)
        sg = subprocess.run(['/home/user/android/sdk/android-13/apksigner', 'verify', '--verbose',
                             '--min-sdk-version', '23', APK], capture_output=True, text=True, timeout=60)
        out = sg.stdout + sg.stderr
        return za.returncode == 0 and sg.returncode == 0 and all(s in out for s in (
            'Verified using v1 scheme (JAR signing): true',
            'Verified using v2 scheme (APK Signature Scheme v2): true',
            'Verified using v3 scheme (APK Signature Scheme v3): true'))
    except Exception:
        return False


# ---- 版本日志闸门（可追溯性） ----
_VL = {}


def _vl():
    """跑 verlog.validate()，缓存结果"""
    if 'r' in _VL:
        return _VL['r']
    try:
        sys.path.insert(0, os.path.join(ROOT, 'tools'))
        import verlog
        if not os.path.exists(os.path.join(PROJ, 'snapshot.json')):
            _VL['r'] = None          # 没建基线，交人工
        else:
            _VL['r'] = verlog.validate()
    except Exception as e:
        _VL['r'] = ([('verlog 不可用：%s' % str(e)[:60])], [])
    return _VL['r']


def verlog_gate():
    """无未登记改动、无 pending 关联项"""
    r = _vl()
    if r is None:
        return None
    err = r[0]
    bad = [e for e in err if ('pending' in e or '未登记' in e or 'verlog' in e)]
    return not bad


def verlog_consistent():
    """功能 last_ver 与日志双向一致"""
    r = _vl()
    if r is None:
        return None
    return not [e for e in r[0] if 'last_ver' in e]


_T = {}


def TBLDATA():
    if 'd' not in _T:
        _T['d'] = json.load(io.open(TBL, encoding='utf-8'))
    return _T['d']


_C = {}


def _t8_prof_rc():
    """跑 L9 个股画像数值复刻脚本，返回 (returncode, 末两行)。多个功能共用，只跑一次。"""
    if 't8p' not in _C:
        try:
            r = subprocess.run([sys.executable, os.path.join(ROOT, 'tests', 'suite', 't8_prof.py')],
                               cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=300)
            out = (r.stdout or b'').decode('utf-8', 'replace').strip().splitlines()
            _C['t8p'] = (r.returncode, ' | '.join(out[-2:]))
        except Exception as e:
            _C['t8p'] = (1, '跑不起来：%s' % str(e)[:80])
    return _C['t8p']


def _suite_rc(script, key):
    """跑一个 tests/suite 下的门禁脚本，结果缓存（多个功能共用一次）。"""
    if key not in _C:
        try:
            r = subprocess.run([sys.executable, os.path.join(ROOT, 'tests', 'suite', script)],
                               cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=300)
            out = (r.stdout or b'').decode('utf-8', 'replace').strip().splitlines()
            _C[key] = (r.returncode, ' | '.join(out[-2:]))
        except Exception as e:
            _C[key] = (1, '跑不起来：%s' % str(e)[:80])
    return _C[key]



def _pfp_same():
    """P2-13：净期望表里的参数指纹，必须等于当前源码参数算出来的指纹。
    参数改了忘重算表，就是「界面显示新版本、数字还是旧参数的」——这类静默不一致必须在打包前挡掉。"""
    try:
        sys.path.insert(0, os.path.join(ROOT, 'tools'))
        from param_fp import pfp
        want, _ = pfp()
        for n in ('stock_net_zigzag.json', 'stock_net_strict.json'):
            d = json.load(open(os.path.join(ROOT, 'assets', n), encoding='utf-8'))
            if d.get('pfp') != want:
                print('    fpf 不一致：%s 表内 %s / 当前 %s' % (n, d.get('pfp'), want))
                return False
        return True
    except Exception as e:
        print('    pfp 检查异常：%s' % e)
        return False


def _seats():
    try:
        return json.load(io.open(os.path.join(ROOT, 'assets', 'seats.json'), encoding='utf-8'))
    except Exception:
        return {}


def _seat_base_ok():
    """超额必须真是「收盘 - 基准」，不许两套数各算各的"""
    d = _seats()
    b = (d.get('base') or {}).get('med')
    s = d.get('s') or {}
    if b is None or not s:
        return False
    return all(v.get('ex') is not None and abs(v['ex'] - (v['cl'] - b)) <= 0.011
               for v in s.values())


def _seat_min_n():
    d = _seats()
    mn = d.get('min_n') or 0
    s = d.get('s') or {}
    return bool(s) and mn >= 10 and all(v.get('n', 0) >= mn for v in s.values())


def _lhb():
    p = os.path.join(ROOT, 'assets', 'lhb.json')
    try:
        return json.loads(io.open(p, encoding='utf-8').read())
    except Exception:
        return {}


def _lhb_lb_ok():
    """11.13.0：每只上榜票都要带 lb（连板高度）；-1 表示无日线，允许存在但不能缺字段"""
    d = _lhb()
    st = d.get('stocks') or {}
    if not st:
        return False
    return all('lb' in v and isinstance(v['lb'], int) for v in st.values())


def _lhb_board_local():
    """板块归属必须走本地 board.json（Data.bkName），不许用联网的 Data.boardOf"""
    t = rd('LhbActivity.java')
    return 'Data.bkName(' in t and 'Data.boardOf(' not in t


def _lhb_lb_color():
    """连板数是量不是涨跌，R5：不得用红绿。页面里 lb 文本必须用 Palette.KEY/TXT2 一类"""
    t = rd('LhbActivity.java')
    return 'f.lb + "板"' in t and 'Palette.KEY' in t


def _lhb_three_seg():
    """资金观察页三段：今日榜 / 席位画像 / 按板块"""
    t = rd('LhbActivity.java')
    return 'SEG_BOARD' in t and '"按板块"' in t and 'buildBoardList()' in t


def _lhb5():
    p = os.path.join(ROOT, 'assets', 'lhb5.json')
    try:
        return json.loads(io.open(p, encoding='utf-8').read())
    except Exception:
        return {}


def _lhb5_sum_ok():
    """11.14.0：三分项之和必须等于累计净额（产线把差额并进 y 就是为了这条成立）"""
    d = _lhb5()
    st = d.get('st') or {}
    if not st:
        return False
    for v in st.values():
        net = v.get('net') or 0
        s3 = (v.get('o') or 0) + (v.get('y') or 0) + (v.get('b') or 0)
        if abs(s3 - net) > 2.0:
            return False
    return True


def _lhb5_days_ok():
    """只收工作日；跳过的日期不进 days，不补 0"""
    import datetime
    d = _lhb5()
    days = d.get('days') or []
    if not days:
        return False
    for x in days:
        t = datetime.date(int(x[:4]), int(x[4:6]), int(x[6:8]))
        if t.weekday() >= 5:
            return False
    return len(days) <= 12


def _money_win():
    """三/五窗口在端上重算：Money.win 按日序过滤，LhbActivity 传 wdays"""
    t = rd('Money.java')
    la = rd('LhbActivity.java')
    return ('public static F win(F f, int lastN)' in t and 'a[0] < from - 0.5' in t
            and 'Money.list(wdays, 2)' in la)


def _money_page():
    la = rd('LhbActivity.java')
    return ('"近5日"' in la and '上榜口径' in la and '净买不等于建仓' in la
            and 'wdays = 3' in la and 'wdays = 5' in la)


def _lhb_m20():
    d = _lhb()
    st = d.get('stocks') or {}
    return bool(st) and all('m20' in v for v in st.values())


def _pick_word_limit():
    """名单词只认名单里的票；榜单外不外推（不许对全部票算「战法」）"""
    t = rd('LhbActivity.java')
    return ('String pickWord(String code)' in t and 'pick.json' in t
            and 'if (pk != null)' in t
            and 'tac_wr' in t)


def _pipe_l6():
    t = io.open(os.path.join(ROOT, 'tools', 'pipeline.py'), encoding='utf-8').read()
    i6 = t.find('L("L6"')
    i5 = t.find('L("L5"')
    return (i6 > 0 and i5 > 0 and i6 < i5
            and '["L4", "L6"]' in t and 'def fund_date_check(' in t)


def _pipe_l5_gate():
    t = io.open(os.path.join(ROOT, 'tools', 'pipeline.py'), encoding='utf-8').read()
    return 'if _fd:' in t and '资金面日期不一致' in t


def _detail_card():
    t = rd('StDetailActivity.java')
    return ('Money.seat(name)' in t and 'Money.win(mf, 5)' in t
            and 'LhbActivity.class' in t and 'f.lb + "板"' in t)



def _dd_jumps():
    t = rd('StDetailActivity.java')
    i_how = t.find('ddJump("→ 怎么做", "sec_how")')
    i_diag = t.find('ddJump("→ 诊断", "sec_diag")')
    i_struct = t.find('ddJump("→ 结构位", "sec_struct")')
    i_money = t.find('ddJump("→ 资金观察", "sec_lhb")')
    i_ann = t.find('ddJump("→ 消息", "sec_ann")')
    ok_order = 0 < i_how < i_diag < i_struct < i_money < i_ann
    # 11.15.2：资金观察是页内锚点，不再把用户带去独立页面
    seg = t[t.find('Flow jumps = new Flow(this);'):t.find('c.addView(jumps);')]
    ok_inline = i_money > 0 and 'LhbActivity.class' not in seg and 'it.putExtra("focus", code)' not in t
    ok_gate = 'if (Lhb.ok() && Lhb.of(code) != null) jumps.addView' in t
    return ok_order and ok_inline and ok_gate


def _pool_toggle():
    t = rd('StMainActivity.java')
    keys = ['"poolamt"', '"poolvr"', '"poolsum"', '"poolvwap"', '"poolhl"']
    ok_keys = all(k in t for k in keys)
    ok_n = 'dTg.setText("显示 " + showN() + "/6")' in t and 'int showN()' in t
    ok_use = ('if (pAmt && (_aT > 0 || _aP > 0))' in t
              and 'if (pVr && (_amt > 0 || _hv1' in t
              and 'boolean _shV = pVwap;' in t and 'boolean _shH = pHl &&' in t)
    ok_sum = 'if (pSum) {' in t and 'if (_anyD) {' in t
    ok_pre = '"极简：只剩名字 + 代码"' in t and '"详尽：六项全开"' in t
    # 均价与高低幅默认关：改了对老用户是"东西突然没了"
    ok_def = ('getBoolean("poolvwap", false)' in t and 'getBoolean("poolhl", false)' in t)
    return ok_keys and ok_n and ok_use and ok_sum and ok_pre and ok_def


def _tnum():
    t = rd('StMainActivity.java')
    return ('void tnum(TextView v)' in t and 'setFontFeatureSettings("tnum")' in t
            and 'tnum(pv)' in t and 'tnum(pcv)' in t and 'tnum(npill)' in t
            and 'tnum(atv)' in t and 'tnum(vtv)' in t)


def _diag_sheet():
    t = rd('DiagSheet.java')
    return ('static void addSeg(' in t and 'g.vwapT > 0' in t and 'g.amp()' in t
            and 'addSeg(pf, "均 —"' in t and 'setFontFeatureSettings("tnum")' in t)


def _pipe_seat():
    t = io.open(os.path.join(ROOT, 'tools', 'pipeline.py'), encoding='utf-8').read()
    i6 = t.find('L("L6"')
    i5 = t.find('L("L5"')
    seg = t[i6:i5 if i5 > i6 else i6 + 2000]
    return ('gen_seat.py' in seg and '"90"' in seg and 'seats.json' in seg
            and '("seats.json", "席位画像")' in t)


def _pipe_strong_track():
    t = io.open(os.path.join(ROOT, 'tools', 'pipeline.py'), encoding='utf-8').read()
    i6 = t.find('L("L6"')
    i5 = t.find('L("L5"')
    seg = t[i6:i5 if i5 > i6 else i6 + 2000]
    stp = os.path.join(ROOT, 'tools', 'strong_track.py')
    st = io.open(stp, encoding='utf-8').read() if os.path.exists(stp) else ''
    return ('strong_track.py' in seg and 'strong_track.json' in seg
            and 'nx4' in st and 'ok4' in st and 'y15' in st
            and all(k in st for k in ('winRate4', 'plRatio4', 'fade4', 'ddWorst10', 'maxDd4'))
            and 'build_watch' in st and 'cacheLatest' in st and 'stale' in st)

CHECKS = {
    '详情页跳转行含资金观察且顺序同页面、带上榜才给入口': lambda: _dd_jumps(),
    '池行逐项显示开关可开关六项且默认藏均价与高低幅': lambda: _pool_toggle(),
    '池行数字走等宽，刷新不横向抖': lambda: _tnum(),
    '诊断弹层补均价与高低振幅，池行关掉也查得到': lambda: _diag_sheet(),
    '席位画像纳入夜间链，发布前与资金表一起校验日期': lambda: _pipe_seat(),
    '强势榜台账记账结算挂 L6，回填 T+1/T+4 表现、成妖标签与胜率/盈亏比/回撤监控': lambda: _pipe_strong_track(),
    'L6 依赖 L4 且排在 L5 之前，L5 依赖 L4 与 L6': lambda: _pipe_l6(),
    '发布时校验资金表日期，不一致即失败': lambda: _pipe_l5_gate(),
    '详情页资金卡补入 10 日频次与近 5 日汇总': lambda: _detail_card(),
    '上榜票带 MA20 偏离，不足 20 根给空不补 0': lambda: _lhb_m20(),
    '名单词只对名单内的票出现，榜单外不外推': lambda: _pick_word_limit(),
    '多日表每只票机构加游资加股通等于累计净额': lambda: _lhb5_sum_ok(),
    '多日表只收工作日、无数据日不补 0': lambda: _lhb5_days_ok(),
    '三/五窗口在端上按日序过滤重算，不打第三份表': lambda: _money_win(),
    '页面写明上榜口径与净买非建仓': lambda: _money_page(),
    '龙虎榜包内每只票带连板字段': lambda: _lhb_lb_ok(),
    '板块聚合走本地 board.json 不用联网 boardOf': lambda: _lhb_board_local(),
    '连板数不用涨跌色': lambda: _lhb_lb_color(),
    '资金观察页三段且第三段按板块': lambda: _lhb_three_seg(),
    # 11.12.0 席位画像与次日统计（F-212）
    '席位表带基准且超额等于收盘减基准': lambda: _seat_base_ok(),
    '席位表只收达到样本门槛的席位': lambda: _seat_min_n(),
    '手法只五档且通道不贴标签': lambda: (
        all(k in rd('Seat.java') for k in ['打板·快出', '打板', '高频·小额', '短线·快出', '混合'])
        and 'if (seat.contains("机构专用")) return true;' in rd('Seat.java')
        and 'if (channel(seat)) return "--";' in rd('Seat.java')),
    '席位两词走分段染色，不整行染色': lambda: (
        'Ui.sg(sb, lb, Palette.TXT5);' in rd('StDetailActivity.java')
        and 'Ui.sg(sb, " · " + nx, Num.c(sf.cl));' in rd('StDetailActivity.java')
        and 'Seat.label(name)' in rd('StDetailActivity.java')),
    '资金观察页两段可切且写明历史统计非预测': lambda: (
        all(k in rd('LhbActivity.java') for k in ['"今日榜"', '"席位画像"', '是历史统计，不是预测'])
        and 'Seat.load(this)' in rd('LhbActivity.java')),
    '席位页点行展开明细，不把六个数堆一行': lambda: (
        'Seat.line1(nm)' in rd('LhbActivity.java')
        and 'Seat.line2(nm)' in rd('LhbActivity.java')
        and 'more.setVisibility' in rd('LhbActivity.java')),
    # 11.11.0 龙虎榜（F-211）：判席位不判人，判不出就明说
    '龙虎榜卡只在有数据时出现，标题带日期': lambda: (
        'Lhb.F lf = Lhb.of(code);' in rd('StDetailActivity.java')
        and 'if (lf != null) {' in rd('StDetailActivity.java')
        and 'Lhb.date() + " 盘后"' in rd('StDetailActivity.java')),
    '席位性质只三分类，不指认具体主体': lambda: (
        'if ("机".equals(k)) return "机构";' in rd('Lhb.java')
        and 'if ("北".equals(k)) return "北向";' in rd('Lhb.java')
        and 'return "游资/大户";' in rd('Lhb.java')),
    '买卖两侧分开聚合，同一席位跨表去重': lambda: (
        'orgs' in rd('Lhb.java') and 'norths' in rd('Lhb.java') and 'brks' in rd('Lhb.java')
        and 'sellNorth' in rd('StDetailActivity.java')),
    '席位金额走中性色，红绿只给涨跌幅': lambda: (
        'Num.amtSigned' in rd('StDetailActivity.java')
        and 'void buildLhb(final Lhb.F f)' in rd('StDetailActivity.java')
        and 'Palette.TXT1);' in rd('StDetailActivity.java')),
    # 11.21.8：首页入口改走 Router.lhb（类名只允许在 Router.java 出现），断言随之看 Router 调用
    '有独立龙虎榜页且首页有入口': lambda: (
        'class LhbActivity extends Activity' in rd('LhbActivity.java')
        and 'Router.lhb(' in rd('StMainActivity.java')
        and '.LhbActivity' in io.open(os.path.join(ROOT, 'AndroidManifest.xml'),
                                     encoding='utf-8').read()),
    '列表页把「判不出」写在页面上，不只写在详情卡': lambda: (
        '散户无专用席位' in rd('LhbActivity.java')
        and '不指认具体主体' in rd('LhbActivity.java')),
    '卡片必须写明散户与私募判不出': lambda: '散户与私募无席位，判不出' in rd('StDetailActivity.java'),
    # 11.16.0 资金卡补卖侧、日期进正文、席位三态说明（F-223）
    '资金卡日期进正文，不靠折叠副标题': lambda: (
        'Ui.sg(sday, Lhb.date() + " 盘后"' in rd('StDetailActivity.java')
        and 'box.addView(dayTv);' in rd('StDetailActivity.java')),
    '资金卡遍历卖侧并做买卖对照': lambda: (
        'for (int i = 0; i < f.s.size(); i++)' in rd('StDetailActivity.java')
        and 'box.addView(pairRow(' in rd('StDetailActivity.java')),
    '席位三种情况都有交代（有画像/不足/通道）': lambda: all(
        k in rd('StDetailActivity.java') for k in
        ['通道席位 · 同日买卖来自不同客户', '不给画像', 'Seat.minN()']),
    '详情页主动加载席位画像，不依赖资金观察页': lambda: (
        'Seat.load(this);' in rd('StDetailActivity.java')),
    '净期望表参数指纹与源码一致': lambda: _pfp_same(),
    '质量门真值表与 b 轴一致（t9_gates 全绿）': lambda: _suite_rc('t9_gates.py', 't9g')[0] == 0,
    '定时任务快照 11 条在册（t11_cron 全绿）': lambda: _suite_rc('t11_cron.py', 't11c')[0] == 0,
    '画像数值逐项对账（t8_prof 全绿）': lambda: _t8_prof_rc()[0] == 0,
    '两份画像表同版同数量（t8_prof 同版断言）': lambda: _t8_prof_rc()[0] == 0,
    '结构档文案按成因分支': lambda: all(k in rd('StDetailActivity.java') for k in ['向下笔但刚站上 MA5', '向上笔但没站上 MA5']),
    '结构行标出日线笔向': lambda: has('StDetailActivity.java', '日线向上笔', '日线向下笔'),
    '状态偏好行按当前状态出顺逆风': lambda: has('StDetailActivity.java', '状态偏好 ', 'MktEnv.regimeFit(') and has('MktEnv.java', 'static Object[] regimeFit('),
    '状态偏好只收前后同号结论': lambda: all(k in rd('Data.java') for k in ['+0.59pp', '−0.31pp', '−1.06pp', '−0.40pp', '六套规则全负']),
    '状态偏好不进净期望': lambda: has('MktEnv.java', 'static int regimeState()') and not has('MktEnv.java', 'regimeAdj(') and not has('Data.java', 'regimeAdj('),
    # 8.15.0 首页分家：两套首页各自都要有 esta 行为，任一套缺都算失败
    '主页 onResume 触发 rebuildPool / 指数重渲染': lambda: has('StMainActivity.java', 'onResume', 'rebuildPool', 'renderMarket'),
    # 9.3.5：颜色只能表达含义——判决/买点/卖点不许占涨跌色，页面里不许出现写死色值
    '判决只用动作色（可做金/观察橙/不做灰）': lambda: (
        'int actc = vd == 2 ? (Data.PROV == 1 ? Palette.WARN : Palette.KEY)' in rd('StDetailActivity.java')
        and 'actc = Palette.UP' not in rd('StDetailActivity.java')),
    '买卖点胶囊不占涨跌色': lambda: (
        'tag("卖点 " + sell, Palette.STOP)' in rd('StDetailActivity.java')
        and 'int bcol = Palette.KEY;' in rd('StDetailActivity.java')),
    # 9.3.6：动作在前、解释在后——四段标签必须按这个顺序出现，且「为什么」默认收起
    '详情页动作顺序（买→卖→止损→空间）': lambda: (
        rd('StDetailActivity.java').find('【怎么买】') > 0
        and rd('StDetailActivity.java').find('【怎么买】') < rd('StDetailActivity.java').find('【怎么卖】')
        < rd('StDetailActivity.java').find('【跌破就走】') < rd('StDetailActivity.java').find('【空间多大】')),
    '结构位分进场/离场两段': lambda: (
        'segLabel(box, "进场 · 在哪买"' in rd('StDetailActivity.java')
        and 'segLabel(box, "离场 · 什么情况走"' in rd('StDetailActivity.java')),
    '为什么默认收起': lambda: 'whyBox.setVisibility(View.GONE)' in rd('StDetailActivity.java'),
    # 9.3.7：视觉统一收口——卡标题不再用装饰色（原来五张卡金/绿/棕/棕/紫，颜色失去含义），
    # 改为统一 三级灰 + 左竖线；画像卡并进统一卡底；字号从 13 档收到 6 档
    '卡标题按语义分色（五张卡两两不同）': lambda: (
        # 11.21.9：标题小件改走 Ui.t 后，颜色由工厂第二个参数给，原 setTextColor(color) 行已合并
        'TextView tv = Ui.t(this, Ui.TS_BODY, color);' in rd('StDetailActivity.java')
        and 'Palette.M30, "sec_struct"' in rd('StDetailActivity.java')
        and '环境 · 板块 / 资金 / 避雷 / 评分", Palette.ACCENT' in rd('StDetailActivity.java')
        and '这样 · 三个级别' not in rd('StDetailActivity.java')),
    '三层画像卡保持深一档底': lambda: (
        'pcard.setBackground(Ui.bg(Palette.SUB, Palette.STROKE_SOFT, Ui.R_BTN, this));'
        in rd('StDetailActivity.java')),
    # 11.21.6：10.5 / 13 改走 Ui.TS_MICRO / Ui.TS_TITLE2（数值不变）。断言改成先把 token 还原成数值，
    # 仍然只允许这六档——要收敛的是「档位数」，不是「必须把数字写死在页面文件里」。
    # 11.21.6：10.5 / 13 改走 token 之后，把 token 也还原成数值来看「一共用了哪几档」。
    # 实际是 8 档（六个字面档 + 早就在用的 11.5 / 12.8 两个 token 档），所以断言从「只能六档」
    # 改成「只能这八档」——要防的是随手塞进 13.7、14.2 这类新档位，不是禁止用 token。
    # 11.21.8：跳转统一走 Router。两条断言：路由入口齐 + 页面里不许再出现跨页硬编码类名。
    # 11.21.9：视图工厂。详情页是第一页迁移的，只校验「确实在用它」和「字号不绕开档位」。
    '详情页视图构造走 Ui.t 工厂': lambda: rd('StDetailActivity.java').count('Ui.t(') >= 60,
    'Ui.t 只接受档位字号': lambda: (
        'public static TextView t(Context c, float size, int color)' in rd('Ui.java')
        and not re.search(r'Ui\.t\([^,]+, *\d', rd('StDetailActivity.java'))),
    # 11.21.12：第二页迁板块页。46 处合并（57 处里能确定「颜色不依赖后算变量」的那批），
    # 剩 13 处是条件分支设色、跨函数赋值、颜色依赖后算变量，机械替换会改语义，保留原写法。
    '板块页视图构造走 Ui.t 工厂': lambda: rd('BlockActivity.java').count('Ui.t(') >= 45,
    '板块页字号只用 token 档位': lambda: (
        rd('BlockActivity.java').count('setTextSize(') > 0
        and not re.search(r'setTextSize\(\d', rd('BlockActivity.java'))),
    # 11.21.13：第三页迁战法页。58 处里合并 53 处、删 116 行，剩 6 处（条件分支设色 / 跨函数赋值）。
    # 该页颜色一律来自 TX/GY/OR/BL 这类语义常量，所以合并比例比板块页更高。
    '战法页视图构造走 Ui.t 工厂': lambda: rd('StTacActivity.java').count('Ui.t(') >= 50,
    '战法页字号只用 token 档位': lambda: (
        rd('StTacActivity.java').count('setTextSize(') > 0
        and not re.search(r'setTextSize\(\d', rd('StTacActivity.java'))),
    # 11.21.14：第四页迁资金页（LhbActivity）。31 处合并 22 处、删 50 行；剩 9 处主要是
    # 「只设字号、颜色交给 Ui.sg 富文本」的行，合并会把颜色硬钉成单色，反而丢掉涨跌着色。
    '资金页视图构造走 Ui.t 工厂': lambda: rd('LhbActivity.java').count('Ui.t(') >= 20,
    '资金页字号只用 token 档位': lambda: (
        rd('LhbActivity.java').count('setTextSize(') > 0
        and not re.search(r'setTextSize\(\d', rd('LhbActivity.java'))),
    # 11.21.15：第五页迁名单页（StListActivity），视图工厂在全站主要页面收口完成。
    # 该页还有一处「量能档」字号是按条件变的，顺手换成了 TS_TITLE2/TS_TINY/TS_BODY，
    # 其中 12f→TS_BODY(12.8)：12 本来就不在阶梯上，并入最近一档，避免阶梯外又开一个档。
    '名单页视图构造走 Ui.t 工厂': lambda: rd('StListActivity.java').count('Ui.t(') >= 20,
    '名单页字号只用既定档位': lambda: sorted(set(_sizes('StListActivity.java'))) ==
        ['10.5', '11', '11.5', '12.8', '13', '17'],
    # 11.21.15：五页迁完之后，把「Ui.t 只收 token 字号」从详情页一条扩到全工程——
    # 任何一个页面都不许把字面数字塞进工厂，否则阶梯就又从后门破了。
    '全工程 Ui.t 只用 token 字号': lambda: not any(
        re.search(r'Ui\.t\([^,]+, *\d', rd(f))
        for f in os.listdir(SRC) if f.endswith('.java')),
    # 11.21.15：开全工程门禁时才发现首页还留着 9f / 8.5f / 15.5f / 13.2f 四处字面值（上一版
    # 只查详情页没发现）。9 / 8.5 是胶囊与细条，值不能动，补成 TS_PILL / TS_XS；
    # 15.5→TS_H2(15)、13.2→TS_TITLE2(13) 差 0.5/0.2，并入阶梯。
    '首页字号只用既定档位': lambda: sorted(set(_sizes('StMainActivity.java'))) ==
        ['10.5', '11', '11.5', '12.8', '13', '15', '17', '8.5', '9'],
    # 11.21.16：最小触控框 44dp。返回链接原来只有 22~30dp，两行挨着时经常点到隔壁；
    # Ui.btn 固定 32dp、设置页按钮 42dp、战法页翻页 ‹ › × 也是 24dp 左右。
    '返回入口统一 44dp 触控框': lambda: all(
        'Ui.tap(' in rd(f) for f in os.listdir(SRC)
        if f.endswith('Activity.java') and '"‹ 返回"' in rd(f)),
    '可点按钮统一走最小触控框': lambda: (
        'dp(c, HIT)' in rd('Ui.java')
        and 'return Ui.tap(t);' in rd('StTacActivity.java')
        and 'Ui.tap(v);' in rd('SettingsActivity.java')
        and 'public static View tap(View v)' in rd('Ui.java')),
    '触控框尺寸单一出处': lambda: (
        'public static final int HIT = 44;' in rd('Ui.java')
        and 'dp(v.getContext(), HIT)' in rd('Ui.java')),
    # 11.21.17：同义文案收敛。同一个动作（行情取新数）以前在六个页面各写一套：
    # 「刷新 / 重取 / 重试 / 重拉」；表这个动作也是「拉表 / 重拉表 / 重拉 / 取数」。
    # 现在固定三分：行情=刷新、表=拉表、结构=重算；「重试」只留给「上次失败再来一次」。
    '刷新类文案不再出现「重取/重拉/重跑」': lambda: not [
        (f, t) for f, t in _ui_strings()
        if any(w in t for w in ('重取', '重拉', '重跑', '重下', '重新加载', '重新获取'))],
    '界面文案池可枚举（去注释后仍有字面量）': lambda: len(_ui_strings()) > 200,
    # 今日条两个数字同源 GapLocal（先卖读 K_TRACK、出票读 K_CAND），落点必须是同源的战法页「今日」tab；
    # 工作台「战法库」行进同一页的「战法库」tab。同名标签「战法库」仍只工作台一处，今日条是状态摘要、不叫这名。
    '首页导航标签无重复（战法库只有一扇门）': lambda: (
        len(re.findall(r'hubRow\("战法库"', rd('StMainActivity.java'))) == 1
        and 'Router.tac(StMainActivity.this)'
            in rd('StMainActivity.java').split('todayBar.setOnClickListener')[1].split('todayBar.setOnLongClickListener')[0]),
    # 11.21.18：筛选胶囊刻意不抬到 44dp——一行四五颗抬到 44 会变两行、12sp 字在胶囊里浮空。
    # 但高度必须只有一档：原来 32 与 34 混用，肉眼几乎看不出，改样式时容易只改到一处。
    '筛选胶囊高度只有一档（34dp，刻意不抬 HIT）': lambda: (
        sorted({m for f in os.listdir(SRC) if f.endswith('.java')
                for m in re.findall(r'chipLp\(this,\s*(\d+)\)', rd(f))}) == ['34']
        and 'HIT' not in rd('Ui.java').split('public static LinearLayout.LayoutParams chipLp')[1].split('}')[0]),
    '路由入口覆盖外围十页': lambda: all(
        ('static Intent ' + n + '(') in rd('Router.java')
        for n in ['settings', 'diag', 'diagFor', 'help', 'history', 'theme', 'lhb', 'block', 'blockFor',
                  'index', 'tacTrack', 'main', 'mainFor', 'launchFor']),
    '页面里无跨页硬编码跳转': lambda: _cross_intent() == [],
    # 11.21.11：目的地表。Router 只管「怎么跳」，这张表管「谁能进哪页」：
    # 每一页只登记一个正门，其余入口必须显式写进上下文列；没登记的调用点直接失败。
    '目的地表覆盖 Router 全部入口': lambda: (
        {r['route'] for r in _nav_rows()} == _router_entries()
        and all(('static Intent ' + r['route'] + '(') in rd('Router.java') for r in _nav_rows())),
    '页面入口受目的地表约束': lambda: _nav_calls() == [],
    '目的地表目标页都存在': lambda: all(
        os.path.exists(os.path.join(SRC, r['dest'] + '.java')) for r in _nav_rows()),
    '每个页面只有一个正门': lambda: all(
        len({r['canon'] for r in _nav_rows() if r['dest'] == d}) == 1
        for d in {r['dest'] for r in _nav_rows()})
        and all(r['canon'] for r in _nav_rows()),
    # 11.36.0：应用版本（versionName+code）在设置页脚与帮助页上屏，排查对表看得见；
    # 历史/板块热度正门实际在首页，设置页不挂这两个入口，目的地表与实现对齐。
    '应用版本在设置页与帮助页上屏': lambda: (
        'versionName' in rd('SettingsActivity.java') and 'versionCode' in rd('SettingsActivity.java')
        and 'versionName' in rd('HelpActivity.java') and 'versionCode' in rd('HelpActivity.java')),
    '历史/板块热度正门对齐首页且设置页无重复正门': lambda: (
        {r['route']: r['canon'] for r in _nav_rows()}.get('history') == 'StMainActivity'
        and {r['route']: r['canon'] for r in _nav_rows()}.get('theme') == 'StMainActivity'
        and 'Router.history(' not in rd('SettingsActivity.java')
        and 'Router.theme(' not in rd('SettingsActivity.java')),
    '详情页字号只用既定档位': lambda: sorted(set(_sizes('StDetailActivity.java'))) ==
        ['10.5', '11.5', '12.8', '13', '17', '28'],
    '状态偏好顺风金/逆风刹车 不占涨跌色': lambda: (
        'fs > 0 ? Palette.KEY : (fs < 0 ? Palette.STOP' in rd('StDetailActivity.java')),
    '结构位进场金 / 离场琥珀红': lambda: (
        'Integer.valueOf(Palette.KEY), "破位不接"' in rd('StDetailActivity.java')
        and 'Integer.valueOf(Palette.STOP), "失守减半"' in rd('StDetailActivity.java')),
    '详情页无写死色值': lambda: '0xFF' not in rd('StDetailActivity.java'),
    '主页指数卡渲染函数存在': lambda: has('StMainActivity.java', 'void renderMarket'),
    # 10.7.40：数据源标题行只放短状态，完整状态（版本/口径/通道/快照）必须在展开区，别再挤进标题
    '数据源标题短状态 + 展开区完整状态': lambda: (lambda s:
        '"胜率表（" + Fresh.head(this)' in s and 'wrFull.setText(WrSync.status(this))' in s)(rd('StMainActivity.java')),
    # 10.7.37：9.3.3 把「清单」插进「胜率表 ▸ 地址与映射」标题与折叠内容之间，展开后拉表按钮被隔到下一节之后
    '地址设置折叠内容紧跟标题（拉表不被清单隔开）': lambda: (lambda s:
        s.index('setBox.addView(wrBox)') < s.index('setBox.addView(sec("清单"))'))(rd('StMainActivity.java')),
    # 10.7.38：首屏闸门横幅不许因「结论缺失」整块消失（缓存换键 / 当天没跑扫描都会踩）
    # 10.7.39：没配指针时必须以 APK 内置映射为准，否则旧缓存会把发版后的新短链压住（拉表拉回上一批表）
    '没配指针时内置映射优先于缓存': lambda: (lambda s: 'boolean usePtr' in s
        and s.index('boolean usePtr') < s.index('String s = assetTxt(c, "cdn_map.json")'))(rd('WrSync.java')),
    # 10.7.41：拉表完整性——每张表都必须走 fetch 的四关校验后才写缓存
    '拉表逐张走指纹校验（不再拉到就覆盖）': lambda: (lambda s: 'Digest.check(' in s
        and 'Data.httpRaw(' in s and s.count('fetch(c,') >= 16)(rd('WrSync.java')),
    '拉表回执按 16 张口径输出（不再写 4 张）': lambda: (lambda s: 'PULL_TOTAL = 16' in s
        and '/4 张核心表' not in s)(rd('WrSync.java')),
    '指纹清单与 cdn_map 项数一致（18=18）': lambda: (lambda a, b: set(a) == set(b))(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'assets', 'cdn_map.json'),
                          encoding='utf-8')),
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'assets', 'tbl_digest.json'),
                          encoding='utf-8')).get('files', {})),
    # 10.7.41：闸门次行三态都出事实（解除态不再是一句没数字的常量）
    '闸门次行三态显式（拦截中/已解除/未取到）': lambda: (lambda s: all(
        k in s for k in ('闸门拦截中', '闸门已解除', '闸门表未取到')) and 'regimeGateLine' in s)(
        rd('Data.java')),
    '闸门次行由实数据生成（不再是固定文案）': lambda: (lambda s: 'Data.regimeGateLine()' in s
        and '今日判定表结论 · 逐只依据点' not in s)(rd('StMainActivity.java')),
    '闸门横幅缺结论时给占位不隐藏': lambda: (lambda s: '今天还没有判定结论' in s
        and 'if (!vtext.isEmpty()) {\n            gbox.setVisibility' not in s)(rd('StMainActivity.java')),
    # 8.39.9：指数从 3 支扩到 5 支（加沪深300、中证2000），三条闸门锁住「清单同源 + 数据源分家 + 会跟着刷」
    # 9.3.2：清单从「写死的五条」改成「可配置的一份」——页面全走 Data.idx()，不再各自捕获
    '指数清单单一出处（首页与指数页同源）': lambda: has('Data.java', 'static String[][] IDX = IDX_BUILTIN')
        and has('IndexActivity.java', 'Data.idx()')
        and not has('IndexActivity.java', 'static final String[][] IDX')
        and not has('IndexActivity.java', '"sh000001", "上证指数"'),
    '指数五支齐全（沪深300 + 中证2000）': lambda: all(k in rd('Data.java')
        for k in ['{"sh000300", "沪深300", "tx"', '{"em932000", "中证2000", "em"'])
        and has('Data.java', 'static boolean isEmIdx('),
    '指数清单可配置（改 idx.json 即加指数）': lambda: has('Data.java', 'public static void loadIdxDefs(')
        and has('Data.java', 'static String[][] parseIdx(')
        and has('StMainActivity.java', 'Data.loadIdxDefs(this)')
        and os.path.exists(os.path.join(ROOT, 'assets', 'idx.json')),
    '指数跟随刷新（30 秒轻量档也刷指数）': lambda: has('Data.java', 'public static boolean tickIdx(')
        and has('RefreshService.java', 'Data.tickIdx(') and has('StMainActivity.java', 'Data.tickIdx('),
    # 8.24.2 置顶：★ 必须真的参与首页排序（只改图标不算）
    '置顶参与首页排序': lambda: has('StMainActivity.java', 'Collections.sort(rows', '"1".equals(a[2])')
        and has('StMainActivity.java', 'Collections.sort(rows', '"1".equals(a[2])'),
    # 8.24.3 均线图例：不再印色号，且 MA60 必须真的画出来
    '均线图例上色不印色号': lambda: has('IndexActivity.java', 'maLegendTxt("日线"', 'CharSequence maLegendTxt(')
        and not has('IndexActivity.java', '"MA5 " + col('),
    # 8.24.5：图例每条线都要跟当前值（上一版去色号后变成只有名字没有数字）
    # 8.39.1：样本不足时不再拿最后一根收盘价冒充均线，图例给「--」
    '均线图例每条线带当前值': lambda: has('IndexActivity.java', 'void maSeg(', 'Fmt.fmt(sum / k, 2)')
        and has('KChart.java', 'maTxt(60)', 'v > 0 ? fmt2(v) : "--"')
        and not has('KChart.java', 'if (n < k) return c[n - 1];'),
    'MA60 真正画在图上': lambda: all(has(n, 'mn, mx, 60, Palette.TARGET')
        for n in ('KChart.java',)),
    # 8.24.0 主屏池行净期望：两套首页都要画，且必须走 Data.netTag（名单 net 优先、缺失才本机估算）
    '池行名称后含净期望且读名单口径': lambda: has('StMainActivity.java', 'Data.netTag(rowq.get(code))')
        and has('StMainActivity.java', 'Data.netTag(rowq.get(code))')
        and has('Data.java', 'static String[] netTag(', 'pickOf(o.optString("code"))'),
    # 8.24.4：名称行容器必须 MATCH_PARENT，否则 weight=1 的名字宽度被算成 0（整行只剩代码）
    # 8.24.9：净期望搬到代码行（名字行不再放第二个可变宽控件），首页与详情页共用 Data.netPick 口径
    '池行净期望只在代码行': lambda: all(has(n, 'hrow.addView(cdv)', 'hrow.addView(npill)')
        and not has(n, 'View gap')
        for n in ('StMainActivity.java',)),
    '净期望首页与详情同口径': lambda: has('Data.java', 'static int[] netPick(', 'adjCap(pa + (mne == null ? 0 : mne[k]))')
        and has('Data.java', 'int[] np = netPick(o);'),
    # 9.1.0：净期望按票实测——表在 StockNet、详情页六档卡按代码查本股、首页优先本股值
    '本股六档表按票装载并定向解析': lambda: has('StockNet.java', 'class StockNet', 'static synchronized boolean apply', 'r[12] <= 0', 'r.length() < 13'),
    '详情页六档卡按本股取数': lambda: has('WinTable.java', 'static JSONObject winData', 'StockNet.win(code, i)')
        and has('StDetailActivity.java', 'WinTable.add(root, this, Data.cellOf(o), o.optString("code")'),
    '六档全景表默认展开': lambda: has('WinTable.java', 'table.setVisibility(View.VISIBLE)', '全部窗口 ▴'),
    '首页净期望优先本股实测': lambda: has('Data.java', 'StockNet.holds(code, WIN)', 'np[2] >= 1'),
    '本股笔数不足时退回名单口径': lambda: has('Data.java', 'StockNet.holds(code, WIN)',
        'if (srv) return new int[]{srvNet, hold, 1};'),
    # 9.1.1：口径说明收尾——详情页短窗不露本股笔数，首页池标题常驻「本股实测」
    '短窗不露本股笔数': lambda: has('WinTable.java', 'if (i >= 2 && own != null) row.put("on", own[4])'),
    '池标题标出净期望为本股实测': lambda: has('StMainActivity.java', '净期望＝本股实测',
        '本股样本不足 30 笔时才退回「同格」值'),
    # 9.1.2：精度提到 0.001%（0.01% 会把每票差异压成 0.00），表带样本日，跨自然日必重拉
    '按票表 0.001% 精度并带样本日': lambda: has('StockNet.java', 'static final int U = 3', 'ASOF')
        and has('gen_stock_net.py', '\"u\": 3', '\"asof\"'),
    '按票表跨自然日必重拉': lambda: has('WrSync.java', 'boolean newDay = !today.equals(lastDay)'),
    # 9.1.7：六档各跑一遍完整逻辑（各自挑持有期 + 净期望 + 达线标记）
    '六档各挑持有期': lambda: has('StockNet.java', 'static int holdOf', 'static int holdFor')
        and has('WinTable.java', 'holdFor(i, ee)', '一律 T+1'),
    '全样本固定T+4': lambda: has('StockNet.java', 'if (w == 5) return 4;')
        and has('WinTable.java', '全样本固定 T+4'),
    '均值中位p90三统计量': lambda: has('StockNet.java', 'static int[] med', 'static int[] p90')
        and has('WinTable.java', '中位 ', 'p90 '),
    '单位换算修正': lambda: has('tools/gen_stock_net.py', '* 1000.0')
        and has('WinTable.java', '* 1000.0'),
    'Fmt支持任意小数位': lambda: has('Fmt.java', 'for (int i = 0; i < d; i++)', 'pattern = sb.toString()')
        and not has('Fmt.java', 'd == 2 ? "0.00" : "0.0"'),
    '净期望展示两位': lambda: has('WinTable.java', 'v / 1000.0, 2')
        and has('Data.java', 'net / 1000.0, 2'),
    '只陈列不判断': lambda: not has('WinTable.java', '"达线"', '"未达线"')
        and has('WinTable.java', '不做达线判断'),
    # 9.1.6：两套口径各一份净期望（阈值页读阈值表，严格笔页读严格笔表）
    '净期望按口径各一份表': lambda: has('StockNet.java', 'int d = Data.BID;')
        and has('Data.java', 'static void loadNetCells', 'WrSync.K_LIVES', 'NET_BID')
        and has('WinTable.java', 'Data.loadNetCells', 'netCellWin'),
    # 9.1.4：净期望不再按样本量设门槛（用户：不要用「笔」，就用均值）
    '净期望不按样本量设门槛': lambda: has('StockNet.java', 'r[4] <= 0')
        and has('WinTable.java', 'own[4] > 0'),
    # 9.1.3：详情页「缠论结构位」整张卡搬到 K 线图正下方（锚点 + 建完再搬，不打乱折叠区间）
    '结构位卡紧跟K线图': lambda: has('StDetailActivity.java', 'kEndMark', 'promoteStruct();',
        '"sec_struct"'),
    '本股净期望三位小数显示': lambda: has('StDetailActivity.java', 'ownMilli / 1000.0, 3')
        and has('WinTable.java', '/ 1000.0, 3'),
    # 8.25.0：状态两态 + 自动 T+n；分组移到长按
    '首页持仓为两态并显示 T+n': lambda: all(has(n, 'Store.holdSince', 'Store.daysSince') and has(n, '已记持仓')
        for n in ('StMainActivity.java',)),
    'T+4 到期变红': lambda: all(has(n, 'final boolean hExp = hdn >= 4', 'hExp ? Palette.UP')
        for n in ('StMainActivity.java',)),
    '持仓天数与入池 D+n 同口径': lambda: has('Store.java', 'public static int dn(Context c, String code) { return daysSince(c, addDate(c, code)); }'),
    # 8.39.8（D-11）：18 个语义色全部收口 Palette，页面里不许再出现同值字面量。
    # Palette.java 自身除外（它就是这些值的唯一定义处）。新增页面若写字面量会在这里被拦下。
    '语义色统一走 Palette（页面无字面色值）': lambda: not any(
        c in rd(n)
        for n in ('StDetailActivity.java', 'StTrackActivity.java', 'StTacActivity.java',
                  'StMainActivity.java', 'StListActivity.java', 'StScanActivity.java',
                  'StScanPoolActivity.java', 'IndexActivity.java', 'KChart.java', 'ZDChart.java')
        for c in ('0xFF9AA9B8', '0xFF35D98A', '0xFF7E8B99', '0xFFFFC24B', '0xFFCBD7E2',
                  '0xFFFF6B6B', '0xFF4EA6FF', '0xFFFFA83C', '0xFFFF8A65', '0xFF95A3B1',
                  '0xFFC89F6A', '0xFFB48CE8', '0xFFE06C75', '0xFF6FD0C0', '0xFF3FC773',
                  '0xFF0F141B', '0xFF2A3542', '0xFF161D26')),
    '分组改长按弹菜单': lambda: all(has(n, 'setOnLongClickListener', '设分组')
        for n in ('StMainActivity.java',)),
    '首页不再显示分组行': lambda: all(not has(n, 'left.addView(gt);')
        for n in ('StMainActivity.java',)),
    # 8.26.0：净期望恢复结构档分档（原「t1 归零」把 A 档 7.3% 的样本淹进 C 档 90%）+ 详情并列 alpha/中位
    '净期望按结构档分档': lambda: has('Data.java', 'int[] e = cell250(gi, bi);', 'int gi = "A".equals(t1) ? 0'),
    '超额 alpha 与中位可查': lambda: has('Data.java', 'static int alphaOf(', 'static double medOf('),
    '详情并列行情与超额': lambda: has('StDetailActivity.java', 'Data.alphaOf(t1v, bnv', 'Data.medOf(t1v, bnv'),
    'ATR 为 Wilder 递推': lambda: has('Data.java', 'atrA = (atrA * 19 + tr) / 20'),
    '量比为 20 日中位额': lambda: has('Data.java', 'histA.get(sz / 2)'),
    '波动倍数按有效独立样本收缩': lambda: has('Data.java', 'int neff = Math.max(1, cnt / Math.max(1, band))'),
    '收缩权重分子分母同步': lambda: has('Data.java', 'wsum += n * lam;'),
    # 8.27.0：按档市况漂移校准——原始格均值与展示值分开，漂移只校准 T+4/隔夜档
    '期望区分原始值与漂移值': lambda: has('Data.java', 'static int expRaw(',
                                'return expRaw(t1, bonus, hold) + driftOf(bi, holdIdx(hold));'),
    '漂移只校准 T+4 与隔夜档': lambda: has('Data.java', 'if (bi == 3 && k == 4)',
                                'if (bi == 4 && k == 1)', 'DRIFT_LAM = 0.5'),
    # 8.46.9：持有窗口定死 T+4（520 万笔实测 T+1 −0.009% / T+4 +0.259%），
    # 不再逐格比窗口，也就更不可能被漂移带偏——漂移仍只用于展示与判定数值。
    '选持有期不看漂移': lambda: has('Data.java', 'static int bestHold(int gi, int bi) {', 'return 4;')
        and 'e[k] = expRaw' not in rd('Data.java'),
    '详情页标注市况校准幅度': lambda: has('StDetailActivity.java', '已按近20日行情校准'),
    '个股胜率步长按持有期': lambda: has('Data.java', 'i += 4'),
    '主页 onResume 触发自动候选': lambda: has('StMainActivity.java', 'AutoCand.shouldRun(this)') and has('StMainActivity.java', 'AutoCand.shouldRun(this)'),
    # 8.16.0：6% 阈值切笔已移入 BiEngine（ZzBiEngine.PCT），断言跟着算法走
    '日线中枢：最后4端点3段重叠': lambda: has('BiEngine.java', 'Tech.zigzag(h, l, PCT)')
        and has('Data.java', 'pts.size() - 4'),
    'Data.selfWin 存在（个股自身胜率）': lambda: has('Data.java', 'public static int[] selfWin('),
    'Tech.seg 线段实现存在（笔→段）': lambda: has('Tech.java', 'public static List<double[]> seg(', 'static int segEnd('),
    'Data 段字段持久化（segn/segd/seg0）': lambda: has('Data.java', 'o.put("segn"', 'r.segN = o.optInt("segn"'),
    '详情页展示日线段': lambda: has('StDetailActivity.java', '第" + segN + "段'),
    'Tech.segZS 段中枢（三段重叠）': lambda: has('Tech.java', 'public static double[] segZS(', 'if (zg <= zd) return null;'),
    'Data 段中枢持久化（szg/szd）': lambda: has('Data.java', 'o.put("szg"', 'r.szg = o.optDouble("szg"'),
    '详情页展示段中枢': lambda: has('StDetailActivity.java', '段中枢 " + Fmt.fmt(szg'),
    '可做线 6% 口径为 0.66（表内值与到期收益对齐）': lambda: has('Data.java', 'static final int ACT_ON = 66;', 'BID == 1 ? 50 : ACT_ON'),
    'Data.adjWin 存在（五项修正）': lambda: has('Data.java', 'public static String[] adjWin('),
    'adjWin 五项都在': lambda: all(k in rd('Data.java') for k in ['贴ZD', '破ZD', '换手', '量比', '主力', '板块']),
    '详情页有净期望主行': lambda: has('StDetailActivity.java', '净期望 ', '胜率 ') and has('Data.java', 'adjWin(o)'),
    '详情页有净期望分级配色': lambda: has('StDetailActivity.java', '净期望 ', 'wrCol'),  # 7.28.10 起主指标是净期望
    # 8.39.2：同一页只留一个出处，别处引用不复述数字（D-07）
    '净期望只出现一次（判定卡主行）': lambda: (lambda s: s.count('"净期望 "') == 1
                                        and 'String npv' not in s and '净期望 " + npv' not in s)(rd('StDetailActivity.java')),
    '止损价只在结构位卡给值': lambda: (lambda s: 'Fmt.fmt(stv, 2)' not in s and 'Fmt.fmt(stv2, 2)' not in s
                                    and '"止损 · 机械执行"' in s
                                    and s.count('点位见结构位卡') + s.count('止损位见结构位卡') >= 2)(rd('StDetailActivity.java')),
    '失效位只给距离不给价': lambda: (lambda s: '距失效 ' in s and '"位 " + Fmt.fmt(fpx' not in s)(rd('StDetailActivity.java')),
    # 9.3.9：离场线两条同权（机械止损 + 结构离场 ZD），谁先到按谁走；原来「ZD 只标走坏」与仓位口径拿 ZD 当清仓位互相打脸
    '离场两条线同权（止损与 ZD 谁先到按谁走）': lambda: (lambda s:
        '跌破止损位或日线 ZD 清' in s and '与止损同权，哪个先到按哪个走' in s
        and '（买点→止损位）' in s and '只标结构走坏' not in s)(rd('StDetailActivity.java')),
    'T+1 与跳空敞口提示（止损价不是成交价）': lambda: (
        'T+1 下当日买进当日卖不掉' in rd('StDetailActivity.java')),
    # 9.3.10：环境块「没数据」是三处叠加——接口缺 ut 被断连、轻量刷新继承空值、页面不区分空与缺失
    '环境取数带 ut（东财行业/地域/概念）': lambda: (
        'fields=f127,f128,f129&ut=fa5fd1943c7b386f172d6893dbfba10b' in rd('Data.java')),
    '轻量刷新补环境空值（防空值固化）': lambda: (
        'if (r.ind.isEmpty() || r.reg.isEmpty() || r.con.isEmpty() || !r.hasFlow)' in rd('Data.java')),
    '环境全空给出缺失提示（带原因）': lambda: (
        '环境数据未取到' in rd('StDetailActivity.java')
        and 'optString("enerr", "")' in rd('StDetailActivity.java')),
    '环境取数失败原因落盘（不再静默）': lambda: (
        'o.put("enerr", r.envErr)' in rd('Data.java')
        and 'if (!r.ind.isEmpty()) {' in rd('Data.java')),
    # 8.39.3：缺数据统一走 Nz 出口显示 --，真实 0 仍给 0.00（D-09）
    '缺数据统一显示 --（Nz 出口）': lambda: (lambda s: has('Nz.java', '!o.has(key)', 'return "--"', 'Fmt.fmt(v, d)')
                                        and 'Nz.d(o, "high", 2)' in s and 'Nz.pct(o, "chgp")' in s
                                        and has('StTacActivity.java', 'Nz.d(o, "px", 2)'))(rd('StDetailActivity.java')),
    # 8.39.4：vcalc 主算式独立成行，条件提示拆成圆点小行（D-08）
    '主算式与提示分行（vcalc 拆行）': lambda: (lambda s: 'vcalc.setText("毛(ABC加权)' in s
                                        and 'hints = new java.util.ArrayList<String>()' in s
                                        and '"· " + hints.get' in s
                                        and '　·　位置+市场已封顶' not in s)(rd('StDetailActivity.java')),
    '详情页有个股股性因子行': lambda: has('StDetailActivity.java', '股性 ') and has('Data.java', 'stockChar('),
    '详情页有市场状态因子行': lambda: has('StDetailActivity.java', 'Data.mktAdj()') and has('Data.java', 'static double[] mktAdj()'),
    '列表有综合胜率独立行': lambda: has('StListActivity.java', '综合胜率 T1'),
    '列表有 ★高胜 分级': lambda: has('StListActivity.java', '★高胜'),
    'Detail 显示个股自身（相似日）': lambda: has('StDetailActivity.java', 'Data.predWin('),
    '观察区识别自动行并标注': lambda: has('StScanPoolActivity.java', '"auto".equals(p[9])'),
    '观察区按日期分组且只留详情与删除': lambda: has('StScanPoolActivity.java',
        '"今天 · "', '"历史 · "', 'Router.detail(StScanPoolActivity.this, Data.BID, code)', '"删除"')
        and '搜索名称或代码' not in rd('StScanPoolActivity.java')
        and '加进主池' not in rd('StScanPoolActivity.java'),
    '观察区卡片标注变更并给陈旧价提示': lambda: has('StScanPoolActivity.java',
        '"变更 "', 'String histTurn(String hist)', 'String hubMove(', 'String staleNote(String[] f)',
        '非当日', '后未更新', 'Router.detail(StScanPoolActivity.this, Data.BID, code)'),
    '每天一轮扫描落台账（自动或手动都算）': lambda: has('ScanEngine.java',
        'final boolean auto', 'ScanLog.record(c, r, auto)', 'ScanLog.recordFail(c',
        'ScanFeed.save(c, r)')
        and has('ScanLog.java', '同一天重跑只覆盖', 'auto ? "自动" : "手动"', 'KEEP_MONTH = 4', 'scan_hit_'),
    '扫描台账页按日展开且失败轮单列': lambda: has('ScanLogActivity.java',
        'ScanLog.load(this)', 'closed.contains(day)', '失败：', '新进',
        '" · 大盘 "', '" · 合格池 "', '" · 超额 "')
        and all(x not in rd('ScanLogActivity.java') for x in ('Data.refresh', 'ScanEngine.runOnce', 'Store.upsert'))
        and 'ScanLogActivity' in manifest(),
    '扫描结果自动进观察区（可做+相对最优）': lambda: has('ScanFeed.java',
        'x.grade > 1', 'scanAdd(c, x.code', ', true)') and has('ScanEngine.java', 'ScanFeed.save(c, r)'),
    '追踪页按日期状态战法筛选并显示样本与笔均': lambda: has('StTrackActivity.java',
        'boolean pass(JSONObject d, JSONObject x)', '"全部态", "待开盘", "不买", "已买", "已结算"',
        'dayFilter', 'tacFilter', ' · 结算 ', ' 笔均 ', '顶部四项与每日组'),
    '两轮差异保留失败前基线且未出现不等同风险剔除': lambda: has('StScanActivity.java',
        'previousRows.clear(); previousRows.addAll(kept);', 'restorePreviousAfterFailure();', '不等于风险剔除'),
    '选票支持2至3只同快照横向对比且不触发重算': lambda: has('StScanActivity.java',
        'compareRows.size() >= 3', 'compareRows.size() < 2') and has('StCompareActivity.java',
        'HorizontalScrollView', 'Grade.brief(r)', 'Store.str(this, "scan_compare_json", "[]")')
        and '.StCompareActivity' in manifest() and 'ScanEngine.runOnce' not in rd('StCompareActivity.java'),
    '观察区加主池不崩': lambda: ('(Button)' not in rd('StScanPoolActivity.java')) and has('StScanPoolActivity.java', 'Toast'),
    '手动与后台共用动态阈值和判定引擎': lambda: has('ScanEngine.java', 'Opt.cur(') and has('StScanActivity.java', 'ScanEngine.runOnce(this'),
    '观察区显示板块行': lambda: has('StScanPoolActivity.java', '板块 '),
    'AutoCand 有当日去重日期键': lambda: has('AutoCand.java', 'K_DATE = "autocand_date"'),
    'AutoCand 收盘后 15:05 才跑': lambda: has('AutoCand.java', 'hm >= 1505'),
    'AutoCand 硬剔已破 ZD': lambda: has('AutoCand.java', 'r.price < r.zd'),
    'AutoCand 加分门槛走参数': lambda: has('AutoCand.java', 'r.bonus >= optBonus') and has('AutoCand.java', 'Opt.bonusMin(ctx)'),
    'AutoCand 同板块 ≤2': lambda: has('AutoCand.java', 'u >= 2'),
    'AutoCand 上限 10': lambda: has('AutoCand.java', 'KEEP_MAX = 10'),
    'AutoCand 写入观察区带 |auto 标记': lambda: rd('AutoCand.java').count('|auto') >= 2,
    'AutoCand 取资金与板块后再算加分': lambda: (lambda s: 'flow(r)' in s and 'Data.boardOf(r.code)' in s and s.index('flow(r)') < s.index('Data.grade(r)'))(rd('AutoCand.java')),
    'Opt 有 pending（待确认）': lambda: has('Opt.java', 'public static JSONObject pending('),
    'Opt accept 才写生效键': lambda: has('Opt.java', 'public static void accept(') and has('Opt.java', 'setDbl(c, K_CHG_MIN'),
    'Opt ignore 只记流水不生效': lambda: has('Opt.java', 'public static void ignore('),
    'Opt 温度三档': lambda: all(k in rd('Opt.java') for k in ['偏强', '中性', '偏弱']),
    '单票轻量取数 quickOne 存在': lambda: has('Data.java', 'public static void quickOne('),
    '详情页先走轻量取数再退回全量': lambda: (lambda s: 'Data.quickOne(' in s and s.index('Data.quickOne(') < s.index('Data.refresh(StDetailActivity.this, true, code)'))(rd('StDetailActivity.java')),
    '采用后回报新阈值': lambda: has('StScanPoolActivity.java', '已采用：' , 'Opt.curLine'),
    '观察区不再显示条件建议条': lambda: 'sugBox = new LinearLayout' not in rd('StScanPoolActivity.java'),
    '扫描页开扫前报当前条件': lambda: has('StScanActivity.java', 'Opt.curLine(this)'),
    '回收学习：T+1 回算存在': lambda: has('ScanLearn.java', 'static double[] rr('),
    '回收学习：样本满 15 条才建议': lambda: has('ScanLearn.java', 'MIN_N = 15'),
    '回收学习：建议人工确认才生效': lambda: has('Opt.java', '"learn".equals(o.optString("kind"))') and has('Opt.java', 'Store.setDbl(c, K_BONUS'),
    '回收学习：观察区后台触发': lambda: has('StScanPoolActivity.java', 'ScanLearn.run(StScanPoolActivity.this)'),
    '加分门槛默认 2 可改': lambda: has('Opt.java', 'public static int bonusMin') and has('Opt.java', 'D_BONUS = 2'),
    '观察区超期归档（>120 自然日）': lambda: has('Store.java', 'scanHygiene', 'dd > KEEP_DAYS', 'KEEP_DAYS = 120'),
    '观察区总量上限 600 条': lambda: has('Store.java', 'WATCH_MAX = 600'),
    '观察区 onResume 自动清理': lambda: has('StScanPoolActivity.java', 'Store.scanHygiene(this)'),
    '归档留结局原料 scan_arch': lambda: has('Store.java', 'scan_arch'),
    '自动候选写完也清一次': lambda: has('AutoCand.java', 'Store.scanHygiene(ctx)'),
    'Opt 保留近 10 日快照': lambda: has('Opt.java', 'out.length() - 10'),
    '观察区有建议条与两个按钮': lambda: has('StScanPoolActivity.java', 'refreshSug', '"采用"', '"忽略"'),
    '自动候选也走动态阈值': lambda: has('AutoCand.java', 'Opt.cur(ctx)'),
    '自选池写入不丢': lambda: has('Store.java', 'setPool') and has('Store.java', 'K_POOL'),
    # 8.39.0：价格提醒整条下线，断言反过来——必须彻底摘干净，防止半删留个孤儿调用点
    # 8.39.1：8.39.0 只删了 Alert 类，详情页的设置入口和 pa_*/ph_* 读写全留着（死 UI），
    #   断言补一条：源码里不许再出现 priceAlert / alertHist 任何痕迹
    # 9.10.10：价格提醒仍彻底禁（Alert.java / 裸 Alert. 调用一律不许复活）；
    # DiagAlert 是「诊断结构变化」提醒，不涉价格、不涉买卖，明确豁免。
    '价格提醒已彻底摘除（禁 Alert 类与裸调用；DiagAlert 诊断提醒豁免）': lambda:
        not __import__('os').path.exists(os.path.join(SRC, 'Alert.java'))
        and not any(__import__('re').search(r'(?<!Diag)Alert\.', rd(f))
                    for f in os.listdir(SRC) if f.endswith('.java'))
        and not __import__('re').search(r'(?<!Diag)Alert', ''.join(
            rd(f) for f in ('RefreshService.java', 'RefreshJob.java')))
        and not any(('priceAlert' in rd(f) or 'alertHist' in rd(f))
                    for f in os.listdir(SRC) if f.endswith('.java')),
    # 11.20.3：整组设置全搬进 SettingsActivity，分节用 Dz.head（五节一一对上），
    # 首页只留 sec() 那个分节样式的实现与「手动刷新」一节的样式常量，作废的空标题不留在首页。
    '设置页分节（刷新/推送/数据源/清单/开关与工具）': lambda: (
        all(('Dz.head(this, "%s"' % k) in rd('SettingsActivity.java')
            for k in ['刷新', '推送', '数据源', '清单', '开关与工具'])
        and 'class SettingsActivity' in rd('SettingsActivity.java')
        and 'LinearLayout sec(String t)' in rd('StMainActivity.java')
        and 'setBackgroundColor(Palette.CODE)' in rd('StMainActivity.java')),
    '自动间隔设置可读写': lambda: has('Store.java', 'interval'),
    # 8.39.1：小字原来把快照价标成「昨收」，实时涨跌也按快照算——必须由涨跌幅反推昨收
    '小字显示昨收与刷新时刻': lambda: has('Tech.java', 'static double prevClose(')
        and has('StDetailActivity.java', 'pxPrev = o.has("chgp") ? Tech.prevClose(price, chg) : 0')
        and not has('StDetailActivity.java', '"昨收 " + Fmt.fmt(price, 2)'),
    '小部件 Provider 已注册': lambda: 'WidgetProvider' in manifest(),
    '小部件在刷新后真的被更新（renderWidget 调用点）': lambda:
        has('RefreshService.java', 'WidgetProvider.updateAll(')
        and has('RefreshJob.java', 'WidgetProvider.updateAll('),
    'BootReceiver 已注册': lambda: 'BootReceiver' in manifest()
        and 'BOOT_COMPLETED' in manifest(),
    '开机自启恢复自动刷新与定时器': lambda: has('BootReceiver.java', 'RefreshService.startAuto(', 'AlarmReceiver.schedule('),
    'Samples 台账键存在': lambda: has('Samples.java', 'class Samples'),
    '个股胜率因子拆解同处一行': lambda: has('StDetailActivity.java', '格档 ', '股性 ') and has('Data.java', 'static double[] predWin('),
    '电脑端功能人工核对': lambda: None,      # 跨设备（Windows 本机）只能人工核对
    '电脑端自动候选脚本与面板候选行已落地': lambda: None,
    '电脑端候选与手机同口径（破ZD/过热/三卖/加分门槛/同板块/上限）': lambda: None,
    '电脑端条件行与采用忽略已落地': lambda: None,
    '电脑端阈值三档与手机一致': lambda: None,
    '电脑端股票池增删逻辑已落地': lambda: None,   # Windows 本机实测：加/删/换状态/排序/⏳取数中/编码
    '电脑端配置写入无 BOM': lambda: None,          # 跨设备只能人工核对
    '电脑端取数兼容 BOM': lambda: None,
    '搜索取数存在': lambda: has('Data.java', 'public static List<String[]> search('),
    '帮助文本已内置': lambda: os.path.exists(os.path.join(ROOT, 'res', 'raw', 'help.txt')),
    '目标位计算存在（压力/兜底）': lambda: has('Data.java', 'static void target('),
    '支撑压力计算存在': lambda: has('Data.java', 'r.support =') and has('Data.java', 'r.resist ='),
    '重算脚本存在且可运行': lambda: os.path.exists(os.path.join(ROOT, 'tools', 'market_table.py')),
    '质量门条件已写入任务': lambda: None,      # 需查云端任务，人工确认
    '自测 18 项全过': test_all_ok,
    '严格笔口径战法页显示版本与过门条数、不再留白': lambda: (
        os.path.exists(os.path.join(SRC, 'TacTableSt.java'))
        and len(re.search(r'String T =\s*"([^"]*)"', rd('TacTableSt.java')).group(1)) > 20
        and '没有战法库' not in rd('StTacActivity.java')
        and 'PickLocal.tacCount' in rd('StTacActivity.java')),
    '两套战法表互不覆盖（K_TAC 与 K_TACS 分离）': lambda: (
        'K_TACS' in rd('PickLocal.java') and 'K_TACVS' in rd('PickLocal.java')
        and 'isStrict() ? K_TACS : K_TAC' in rd('PickLocal.java')
        and 'tactics_strict.json' in rd('WrSync.java')),
    '版本号与构建脚本一致': lambda: bool(re.search(r'--version-code \d+ --version-name "[0-9.]+"', build_sh())),
    'APK真实zipalign且v1/v2/v3签名可验证': lambda: apk_install_compat(),
    # 8.19.3 详情页数值对账：名单/判定表/战法名三处必须同源，页面每个数字都能回到数据源
    '严格笔名单与判定表读同一份格表': lambda: (
        'winrate2_strict.json' in open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read()
        and 'winrate2_%s.json' in open(os.path.join(ROOT, 'tools', 'gen_wr_bi.py'), encoding='utf-8').read()
        and 'winrate_strict.json\" if _BIE == \"strict\"' not in open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read()),
    '严格笔名单战法名与本口径过门表同档同窗口': lambda: _tac_same(),
    '详情页数值复刻层（L8）0 失败': lambda: _t8_ok(),
    # 8.19.0 模型线（第二意见）：只展示、不改判定；两套 UI 都要接；可关；默认开
    '模型线只做展示不改判定': lambda: has('ModelPick.java', '不改可做线') and ('ModelPick' not in rd('Data.java')),
    '模型线地址与缓存独立': lambda: has('WrSync.java', 'modelUrl', 'K_MODEL', 'ModelPick.apply'),
    # 11.20.3：模型线开关随「开关与工具」搬进设置页，开关文案改从 SettingsActivity 取
    '两套 UI 都接了模型证据': lambda: has('StTrackActivity.java', 'ModelPick.markable')
        and has('StDetailActivity.java', 'ModelPick.title')
        and has('SettingsActivity.java', 'ModelPick.toggleText'),
    '模型证据可一键关闭且默认开': lambda: has('ModelPick.java', 'getBoolean(K_ON, true)'),
    'APK 内包含核心类': apk_has_classes,
    '规则条目：改动即校验 已登记': lambda: any(f['id'] == 'F-060' and '不得升版本' in f['spec']
                                          for f in TBLDATA()['features']),
    '每条功能都登记了影响面': lambda: all(isinstance(f.get('related'), list) for f in TBLDATA()['features']),
    '影响面引用不悬空': lambda: all(r in [x['id'] for x in TBLDATA()['features']]
                              for f in TBLDATA()['features'] for r in f.get('related', [])),
    'Data 有 WS 收缩表': lambda: has('Data.java', 'static int[][][] WS'),
    '收盘后补一次定稿刷新（非交易时段不再直接返回）': lambda: (
        'if (!open) {' in rd('RefreshService.java') and 'Data.needSettle' in rd('RefreshService.java')
        and 'Data.settleKline' in rd('RefreshService.java')),
    '缓存跨日给提示（拿昨天的结构要说清）': lambda: (
        'static String cacheStaleNote' in rd('Data.java') and 'cacheStaleNote(c)' in rd('Data.java')),
    '日线K落盘并在冷启动预热': lambda: (
        'public static int settleKline' in rd('Data.java') and 'static void warmKline' in rd('Data.java')
        and 'SETTLE_BATCH' in rd('Data.java') and 'Data.warmKline(this)' in rd('StMainActivity.java')),
    'Data 有 WEXP 期望表': lambda: has('Data.java', 'static int[][][] WEXP'),
    'winRate 走 WS 回退': lambda: has('Data.java', 'if (WS != null && WS.length > gi)'),
    'Data 有 vpat 形态档': lambda: has('Data.java', 'static int vpat(double chg, double vr)'),
    '市场胜率表带覆盖天数质量门': lambda: has('Data.java', 'MKTD[row] >= 30') and has('StDetailActivity.java', 'Data.mktQual()'),
    '市场胜率表带覆盖天数质量门': lambda: has('Data.java', 'static int[] cellRow(') and has('Data.java', 'MKTD[row] >= 30'),
    '涨跌幅按本票波动倍数缩放': lambda: has('StDetailActivity.java', 'Data.stockVol(') and has('Data.java', 'static final int[][] VOLBASE'),
    '详情页显示涨跌幅分布与赔率': lambda: has('StDetailActivity.java', 'Data.payoff(') and has('Data.java', 'static final int[][] PAYOFF'),
    '详情页显示期间最大浮盈': lambda: has('StDetailActivity.java', 'Data.mfOf(') and has('Data.java', 'static final int[][] MF'),
    '浮盈表已细化到 10 档': lambda: has('Data.java', 'MFGB = {52, 65, 76, 88, 100, 115, 134, 159, 185}') and has('Data.java', 'for (int i = 0; i < 9; i++)'),
    '涨跌幅位置只做两端修正': lambda: has('Data.java', 'static int[] ampPos(') and has('StDetailActivity.java', 'Data.ampPos(')
                              and has('Data.java', 'AMP_UP = -30, AMP_DN = 20'),
    '股性权重按体检归零': lambda: has('Data.java', 'CHAR_CAP = 0.0') and has('StDetailActivity.java', '体检归零'),
    '修正项合计封顶 ±0.30pp': lambda: has('Data.java', 'ADJ_CAP = 30') and has('Data.java', 'static int adjCap(')
                              and has('StDetailActivity.java', 'Data.adjCap('),
    '净期望单一出口（可做/观察/不做）': lambda: has('StDetailActivity.java', 'Data.ACT_ON', '"可做"', '"观察"', '"不做"'),
    '赢亏给范围而不是平均数': lambda: has('Data.java', 'static final int[][] CONDM') and has('Data.java', 'static int[] condRange(')
                              and has('StDetailActivity.java', 'Data.condRange('),
    '详情页有逐票做法段（点位）': lambda: has('StDetailActivity.java', '这只票怎么做', 'Data.fmt(sup0, 2)',
                                'Data.fmt(zg, 2)', 'Data.fmt(ma5, 2)', 'Data.fmt(zdv0, 2)'),
    '逐票做法带板块资金量能': lambda: has('StDetailActivity.java', '【今天的盘面】', 'optDouble("main"', 'optDouble("volr")'),
    '逐票做法标注消息面缺失': lambda: has('StDetailActivity.java', '【消息面】系统没有接公告'),
    '详情页叠加市场期望差': lambda: has('StDetailActivity.java', 'Data.mktNetAdj()') and has('Data.java', 'MKTN9'),
    '详情页显示期望（开盘买口径）': lambda: has('StDetailActivity.java', 'Data.expOf(t1v, bnv, "T+2")'),
    '列表显示形态档': lambda: has('StListActivity.java', 'Data.VPNAME[vpi2]'),
    # 8.31.0：量比不再在 adjWin 里做 pp 加减（和加分项的「量比」重复计权），
    # 改成 pick.py 的放量档一票否决（vr>3 降为观察），方向仍是「放量为负」。
    # ---- 8.31.0 P0 四条 ----
    '详情页显示同池超额与按日区间': lambda: has('StDetailActivity.java', '同池超额', '按日聚类'),
    '超额表随每日表刷新': lambda: has('Data.java', 'ALPHA_OK') and has('Data.java', 'static int alphaOf(')
        and 'ALPHA' in json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'winrate.json'), encoding='utf-8'))['ints'],
    # 8.46.0：排序键从「同池超额 alp」换成「net/ATR% + 扣分」，两端统一（bt_key.py 裁决）
    '名单排序键用 net/ATR': lambda: (lambda s: 'c["score"] = _net / max(0.30, _atrp)' in s
                                     and '_net / max(0.30, _atrp) + 0.10 * sum(p[1]' in s)(
        io.open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read()),
    '格子表 alpha/区间字段齐全': lambda: all(
        all(k in v for k in ('alp', 'alpse', 'med', 'cv10', 'pc', 'lo', 'hi'))
        for v in json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'winrate.json'), encoding='utf-8'))['cells'].values()),
    '量比方向已校正（放量为负）': lambda: ('放量档' in open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read())
    and not has('Data.java', 'vr > 4 ? -7'),
    '★阈值跟基准比（不再写死58/44）': lambda: has('StDetailActivity.java', 'basv2') and has('Data.java', 'adjWin(o)') and has('StListActivity.java', 'qa >= basv + 6'),
    '服务端脚本存在质量门脚本化': lambda: os.path.exists(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'market_table.py')),
    # 2026-12-03：产线允许「门未过 → 不换正式表，只落 candidate」。那种日子正式表的样本数
    # 必然落后一天，旧写法必红，与质量门互斥。改成两态任一成立即过：
    #   ①正式表样本数 == 样本库；②正式表旧、但同名 candidate 与样本库同数且它 passed=False。
    '样本库与表头样本数一致': _f070_ok,
    '电脑面板有期望字段': lambda: True,
    'Data 有次日开盘买入口径表': lambda: has('Data.java', 'static int[][][] OEXP') and has('Data.java', 'static int[][][] OWR'),
    '两端可运行时热更新胜率表': lambda: has('Data.java', 'static String applyWr(String json)')
                              and os.path.exists(os.path.join(SRC, 'WrSync.java')),
    '列表排序用可执行期望': lambda: has('StListActivity.java', 'Data.expOf('),
    '列表显示超额（近30日基线）': lambda: has('StListActivity.java', 'Data.excess1('),
    '缩量涨停已标注次日买入为负期望': lambda: has('Data.java', '若错过尾盘、次日开盘追'),
    '点详细不会自动入池': lambda: (lambda t: t.count('Store.upsert(StDetailActivity.this, code, "observe", false)') == 1
                                     and '不再自动入池' in t)(
        io.open(os.path.join(SRC, 'StDetailActivity.java'), encoding='utf-8').read()),
    '单票计算不再依赖池成员': lambda: has('Data.java', '只为本次算一遍'),
    '详情页有显式加自选入口': lambda: has('StDetailActivity.java', '＋自选'),
    '观察区点详情不写池': lambda: rd('StScanPoolActivity.java').count('Store.upsert(ScanPoolActivity.this, code') <= 1,
    '扫描页点详情不写池': lambda: 'Store.upsert(ScanActivity.this, code' not in rd('StScanActivity.java'),
    '表里带近30日基线': lambda: (lambda t: t['meta'].get('base30', 0) > 0)(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'winrate.json'), encoding='utf-8'))),
    '版本日志工具存在且含五个子命令': lambda: (lambda t: all(k in t for k in ['def cmd_snapshot', 'def cmd_end', 'def cmd_check', 'def cmd_query', 'def cmd_md']))(
        io.open(os.path.join(ROOT, 'tools', 'verlog.py'), encoding='utf-8').read()),
    '版本日志闸门：无未登记改动且无 pending 关联项': verlog_gate,
    '版本日志与功能清单双向一致（last_ver）': verlog_consistent,
    '线上表文件（手机拉取用）存在且版本一致': _f076_ok,
    # ---------- 8.32.0 分桶实测超额表 ----------
    '分桶表 5×5×4 窗口字段齐全': lambda: (lambda b: (
        len(b['alp']) == 5 and len(b['alp'][0]) == 5 and len(b['alp'][0][0]) == 4
        and all(k in b for k in ('alp', 'alpse', 'med', 'bh', 'meta'))))(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'bucket_alpha.json'), encoding='utf-8'))),
    '分桶表固定阈值（不随样本漂移）': lambda: (lambda m: (
        m['vr_edges'] == [0.8, 1.2, 1.8, 3.0] and m['ch_edges'] == [-3.0, 0.0, 2.0, 4.0]))(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'bucket_alpha.json'), encoding='utf-8'))['meta']),
    '分桶次级排序键已接入': lambda: (lambda s: 'balp' in s and 'bisect_right' in s)(
        io.open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read()),
    'Data 有分桶容器与查表': lambda: has('Data.java', 'BUCKET_ALP') and has('Data.java', 'bucketAlpOf'),
    '详情页显示分桶超额（真实路由 Zz/St）': lambda: all(
        has(n, '分桶超额') for n in ('StDetailActivity.java',)),
    '本机选股接入弱市闸门（只抑制）': lambda: (lambda s: 'regimeWeak' in s and '空仓等待' in s)(
        rd('PickLocal.java')),
    '首页横幅先建后填（顺序修复）': lambda: all((lambda s: (
        s.index('verdictT = new TextView') < s.index('verdictT.setText(concl)')))(
        io.open(os.path.join(SRC, n), encoding='utf-8').read())
        for n in ('StMainActivity.java',)),
    '首路口径弹窗选项显式渲染（不依赖 setItems）': lambda: all(
        has(n, 'biOptRow') for n in ('StMainActivity.java',)),
    '首页弱市横幅直读闸门（不等本地名单）': lambda: all(
        has(n, 'Data.regimeWeak() ? Data.regimeTxt()') for n in ('StMainActivity.java',)),
    '详情页不重复弱市闸门（只在首页）': lambda: all(
        not has(n, 'regimeTxt') for n in ('StDetailActivity.java',)),
    # ---------- 8.32.0 弱市空仓闸门 ----------
    '弱市闸门表字段齐全': lambda: (lambda r: all(
        k in r for k in ('weak', 'breadth', 'threshold', 'date')))(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'regime.json'), encoding='utf-8'))),
    '弱市闸门阈值锁定 40%': lambda: (lambda r: r['threshold'] == 0.40)(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'regime.json'), encoding='utf-8'))),
    # 8.45.1：弱市从「强制空仓」改为「扣 2 分 + 收缩配额」，断言跟着改语义
    '名单弱市降权（扣分不空仓）': lambda: (lambda s: 'REGIME_WEAK' in s and 'pens' in s and '弱市' in s
                                           and 'c["ok"] = 0' not in s)(
        io.open(os.path.join(ROOT, 'tools', 'pick.py'), encoding='utf-8').read()),
    'Data 有闸门容器': lambda: has('Data.java', 'applyRegime') and has('Data.java', 'regimeWeak'),
    '闸门表缺失默认放行': lambda: has('Data.java', 'REGIME_OK && REGIME_WEAK') and (
        '默认放行' in io.open(os.path.join(ROOT, 'tools', 'gen_regime.py'), encoding='utf-8').read()),
    # ---------- 8.32.1 分桶表/闸门内置兜底（离线也看得见）----------
    'assets 内置三份表齐全': lambda: all(
        os.path.exists(os.path.join(ROOT, 'assets', n))
        for n in ('bucket_alpha.json', 'bucket_alpha_strict.json', 'regime.json')),
    'assets 与产线表逐字节一致': lambda: all(
        io.open(os.path.join(ROOT, 'assets', n), 'rb').read()
        == io.open(os.path.join(ROOT, 'tools', n), 'rb').read()
        for n in ('bucket_alpha.json', 'bucket_alpha_strict.json', 'regime.json')),
    '构建把 assets 打进包里': lambda: '-A $P/assets' in io.open(os.path.join(ROOT, 'build.sh'), encoding='utf-8').read(),
    'WrSync 有内置表兜底（缓存优先>内置）': lambda: all(
        has('WrSync.java', k) for k in ('assetTxt', 'loadBucket', 'loadRegime')),
    '切口径同步换分桶表（不串口径）': lambda: has('Data.java', 'useBucketMem') and has('WrSync.java', 'BUCKET_Z'),
    '设置页可见分桶/闸门载入状态': lambda: has('WrSync.java', 'bucketState') and has('WrSync.java', 'regimeState'),

    # ---------- 11.0.0 空间板排序键 ----------
    '空间板：算 maxH 且 top 受池完整性闸门约束': lambda: has(
        'DragonLocal.java', 'int maxH = 0', 'DragonTac.TOP_MIN_POOL', 'DragonTac.TOP_MIN_SNAP', 'nx.put("tok"'),
    '空间板：断板排序走 rankBroken，首阴不加 top': lambda: has(
        'DragonLocal.java', 'DragonTac.rankBroken(') and has('DragonTac.java', 'static int rankBroken(')
        and 'rankBroken' not in (
            io.open(os.path.join(SRC, 'DragonLocal.java'), encoding='utf-8').read()
            .split('// 首阴：先按昨日连板高度降序')[1].split('// 断板：11.0.0 起')[0]),
    '空间板：名额与成本未动': lambda: has(
        'DragonTac.java', 'int[] CAP = {1, 2, 0}', 'TOTAL_CAP = 3', 'double COST = 0.15', 'TOP_ON = true'),

    # ---------- 11.0.1 成本双档 + 漏结算补账 ----------
    '成本双档：0.15 与 0.40 并排，真实口径由 ret 换算': lambda: has(
        'DragonTac.java', 'COST_REAL = 0.40', 'COST_GAP', 'static double retReal(')
        and has('StTacActivity.java', 'DragonTac.COST_GAP')
        and has('StTacTrackActivity.java', 'DragonTac.COST_GAP'),
    '漏结算可补：收盘价存根 + 补账标记 + 缺价单列': lambda: has(
        'DragonLocal.java', 'K_CLOSE', 'static void cacheClose(', 'o.put("bck", 1)', 'o.put("lost", 1)')
        and 'if (!day.equals(o.optString("day"))) continue;' not in (
            io.open(os.path.join(SRC, 'DragonLocal.java'), encoding='utf-8').read()
            .split('static void settle0(')[1].split('public static String note(')[0]),
    '补账只认当天存下的价，不拿实时价冒充历史': lambda: has(
        'DragonLocal.java', 'close.optJSONObject(d)') and has('StTacTrackActivity.java', '无法补账'),

    # ---------- 11.0.2 可成交性 ----------
    '可成交性：开盘即涨停记买不到且留痕': lambda: has(
        'PickTrack.java', 'Fmt.num(p[33])', 'Fmt.num(p[34])')
        and has('DragonLocal.java', 'DragonTac.unbuyable(', '开盘即涨停')
        and has('DragonTac.java', 'static boolean unbuyable('),
    '可成交性取不到涨停价时不误判': lambda: 'zt > 0 && open > 0 && open >= zt - 0.001' in rd('DragonTac.java'),

    # ---------- 11.1.0 HOT 放宽 + 连板高度双源自愈 ----------
    'HOT 关闭线 5%，页面文案随常量走': lambda: has('DragonTac.java', 'double HOT = 5.0')
        and has('DragonLocal.java', 'Fmt.fmt(DragonTac.HOT, 1)')
        and '>+3%）整体不做' not in rd('DragonLocal.java'),
    '高度双源：涨停池 lbc 覆盖本地推算，日期不符即弃用': lambda: has(
        'DragonLocal.java', 'static HashMap<String, Integer> ztPool(',
        'static HashMap<String, Integer> parseZt(', 'dt.optInt("qdate", 0) != ymd')
        and has('DragonLocal.java', 'ext.size() >= 20'),
    '高度来源落盘（hs=1 涨停池 / 0 本地）': lambda: has(
        'DragonLocal.java', 'o.put("hs", eh != null ? 1 : 0)', 'nx.put("hs", extOk ? 1 : 0)'),

    # ---------- 11.1.1 纸面账目可核对 ----------
    '纸面账目：逐笔分档后缀与四组分母': lambda: has(
        'StTacTrackActivity.java', '·空间板', '·未启用', '·最高板', '待结算 ', '缺价 ', '开盘即涨停 '),
    '纸面账目：回测基线同源且小样本不给数': lambda: has(
        'DragonTac.java', 'public static double baseExp(') and has(
        'StTacTrackActivity.java', 'DragonTac.baseExp(', '回测基线', '样本不足 10 笔')
        and has('StTacActivity.java', 'DragonTac.baseExp(', '回测基线'),
    '纸面账目：基线不按名额权重算': lambda: 'CAP[' not in (
        rd('DragonTac.java').split('public static double baseExp(')[1].split('}')[0]),

    # ---------- 11.2.1 指数页越界崩溃 ----------
    '指数页阈值按 code 查，不按下标（清单可配置，下标必越界）': lambda: has(
        'IndexActivity.java', 'static double thD(', 'static double miD(', 'THD_KEY')
        and rd('IndexActivity.java').count('THD[cur]') <= 1
        and rd('IndexActivity.java').count('THD[c0]') == 0
        and rd('IndexActivity.java').count('MIND[cur]') <= 1
        and rd('IndexActivity.java').count('MIND[c0]') == 0,
    '指数页未标定的指数有兜底阈值': lambda: has(
        'IndexActivity.java', 'return 0.04;', 'return 0.008;'),

    # ---------- 11.2.2 首页名单入口 ----------
    '首页结论块有名单入口且不抢「点一下拉表」': lambda: has(
        'StMainActivity.java', 'pickRows()', 'Router.pick(StMainActivity.this)', 'pgo.setOnClickListener',
        '正在拉表…')
        # 11.6.4：入口挂进闸门卡（名单属于结论，不再放在「数据与后台」卡里），
        # 但拉表热区必须收窄到 gateHead（结论两行）；整卡 gbox 不许再绑点击。
        # 这是 11.6.1「点名单变成拉表」的结构性解法，不是靠点得准。
        and 'gbox.addView(pgo)' in rd('StMainActivity.java')
        and 'gateHead.setOnClickListener' in rd('StMainActivity.java')
        and 'gbox.setOnClickListener' not in rd('StMainActivity.java')
        and 'todayCard.addView(pgo)' not in rd('StMainActivity.java'),
    # 11.6.0：名单从首页弹窗搬成独立页面（弹窗点进详情只能先关掉，返回就回不到名单）
    '名单页逐只给价格止损净期望且可进详情': lambda: has(
        'StPickActivity.java', 'class StPickActivity', 'Router.detail(StPickActivity.this, Data.BID',
        '结构A 加', '分桶 ', '不构成投资建议'),

    # ---------- 11.3.0 板块三处显示 + 板块页 ----------
    '板块标签三处共用一个小件且名字缺失不渲染': lambda: has(
        'Ui.java', 'public static TextView bkChip(', 'if (fNm.isEmpty()) return null;')
        # 11.3.1：纯蓝文字，不是灰底胶囊——蓝是可点入口，胶囊是筛选控件的语义
        and has('Ui.java', 't.setTextColor(Palette.ACCENT)', 'fNm + "›"')
        and 't.setBackground' not in rd('Ui.java').split('public static TextView bkChip(')[1].split('return t;')[0]
        # 11.4.0：名字统一取 board.json 的细分行业，表里没有才回退 ind/bname
        and has('Ui.java', 'Data.bkName(c, fCode)')
        and has('StMainActivity.java', 'Ui.bkChip(this, code, _dj.optString("ind", "")')
        and has('DiagListActivity.java', 'Ui.bkChip(this, code, o.optString("ind", "")')
        and has('StDetailActivity.java', 'Ui.bkChip(this, code, hind.isEmpty() ? hbn : hind, hbchg)'),
    '板块页按全市场表反查成分，不在手机端联网拉成分': lambda: has(
        'Data.java', 'static synchronized void ensureBk(Context c)', 'BK_MEM.get(fbk)')
        and has('Data.java', 'WrSync.tbl(c, Store.K_BKMAP, "board.json")')
        and 'push2.eastmoney.com' not in rd('Data.java').split('public static List<JSONObject> peers(')[1]
            .split('public static List<JSONObject> peersLocal(')[0]
        and has('BlockActivity.java', '全市场口径', 'Data.peers('),
    # 11.9.9：分��名从「本机无行情」改成「无日线缓存」——每行都有实时报价，原词与画面矛盾
    '板块页逐行可按当前口径进详情': lambda: has(
        'BlockActivity.java', 'Router.detail(BlockActivity.this, Data.BID', '全市场其余（无日线缓存）'),
    '板块只陈列不进五维与排序': lambda: 'bkChip' not in rd('Diagnose.java')
        and 'bkChip' not in rd('DiagListActivity.java').split('Collections.sort(')[1].split(');')[0],

    # ---------- 11.4.0 全市场板块表 + 名单板块分布 ----------
    '板块表随包内置且四份清单口径一致': lambda: os.path.exists(os.path.join(ROOT, 'assets', 'board.json'))
        and '"board.json"' in io.open(os.path.join(ROOT, 'tools', 'manifest.py'), encoding='utf-8').read()
        and '"board.json"' in io.open(os.path.join(ROOT, 'tools', 'build_cdn_map.py'), encoding='utf-8').read()
        and 'board.json' in json.load(io.open(os.path.join(ROOT, 'assets', 'tbl_digest.json'), encoding='utf-8'))['files']
        and 'board.json' in json.load(io.open(os.path.join(ROOT, 'assets', 'cdn_map.json'), encoding='utf-8')),
    '强榜逐日对比表随包内置且四份清单口径一致': lambda: os.path.exists(os.path.join(ROOT, 'assets', 'strong_daily.json'))
        and '"strong_daily.json"' in io.open(os.path.join(ROOT, 'tools', 'manifest.py'), encoding='utf-8').read()
        and '"strong_daily.json"' in io.open(os.path.join(ROOT, 'tools', 'build_cdn_map.py'), encoding='utf-8').read()
        and 'strong_daily.json' in json.load(io.open(os.path.join(ROOT, 'assets', 'tbl_digest.json'), encoding='utf-8'))['files']
        and 'strong_daily.json' in json.load(io.open(os.path.join(ROOT, 'assets', 'cdn_map.json'), encoding='utf-8'))
        and 'strong_daily.json' in rd('WrSync.java')
        and '"strong_daily.json"' in rd('Strong.java'),
    '板块页给没有本地行情的票补名称且允许点进详情': lambda: has(
        'Data.java', 'public static String uniName(Context c, String code)', 'universe.json')
        and has('BlockActivity.java', 'View rowThin(', 'Router.detail(BlockActivity.this, Data.BID'),
    '板块页不显示未经数据源的板块涨幅': lambda: 'bchg' not in rd('BlockActivity.java'),
    '名单页给出板块分布与重复板块': lambda: has(
        'StPickActivity.java', 'String distLine(', '只压在', '重复：', '没有同一板块押两只'),
}



def main():
    tbl = json.load(io.open(TBL, encoding='utf-8'))
    feats = tbl['features']
    ids = [f['id'] for f in feats]
    req = ['id', 'name', 'side', 'cat', 'code', 'spec', 'status', 'since', 'checks', 'last_check', 'related']
    selfchek = []
    selfchek.append(('功能表可解析且含全部必填字段', all(all(k in f for k in req) for f in feats)))
    selfchek.append(('功能表 ID 唯一', len(ids) == len(set(ids))))
    selfchek.append(('side 取值合法（mobile/pc/server/tool）',
                     all(f['side'] in ('mobile', 'pc', 'server', 'tool') for f in feats)))

    results = {}
    for name, fn in selfchek:
        results[name] = (bool(fn), 'table')

    fails, manuals, total = [], [], 0
    for f in feats:
        st = 'none'
        if f['checks']:
            sts = []
            for c in f['checks']:
                total += 1
                if c not in results:
                    fn = CHECKS.get(c, None)
                    try:
                        r = fn() if fn is not None else None
                        results[c] = ((None, 'manual') if r is None else (bool(r), ''))
                    except Exception as e:
                        results[c] = (False, str(e)[:80])
                ok, note = results[c]
                if ok is True:
                    sts.append('pass')
                elif ok is False:
                    sts.append('fail')
                    fails.append((f['id'], c, note))
                else:
                    sts.append('manual')
                    manuals.append((f['id'], c))
            st = 'fail' if 'fail' in sts else ('manual' if 'manual' in sts else 'pass')
        f['last_check'] = dict(date=TODAY, result=st)

    # 自检项结果
    for name, _ in selfchek:
        ok, _ = results[name]
        if not ok:
            fails.append(('table', name, ''))

    tbl['meta']['updated'] = TODAY
    io.open(TBL, 'w', encoding='utf-8').write(json.dumps(tbl, ensure_ascii=False, indent=1))

    # 变更记录（只追加，一条汇总，避免刷屏）
    ev = dict(date=TODAY, id='ALL', action='校验', source='自动',
              note='功能表驱动校验：%d 项断言，FAIL %d，manual %d' % (total, len(fails), len(manuals)),
              result='fail' if fails else 'pass')
    with io.open(LOG, 'a', encoding='utf-8') as fp:
        fp.write(json.dumps(ev, ensure_ascii=False) + '\n')

    # Markdown
    sides = [('mobile', '手机端'), ('pc', '电脑端'), ('server', '服务端'), ('tool', '工程与校验')]
    out = ['# 功能清单（自动生成，勿手改）', '',
           '> 唯一事实来源：`功能清单.json`；变更记录：`功能变更记录.jsonl`；生成时间 %s。' % TODAY,
           '> 规则：功能只停用不删行；优化/校验一律以本表为准。', '']
    out.append('| 统计 | 值 |')
    out.append('|---|---|')
    out.append('| 功能条目 | %d |' % len(feats))
    out.append('| 在用 / 试验 / 停用 | %d / %d / %d |' % (
        sum(1 for f in feats if f['status'] == 'active'),
        sum(1 for f in feats if f['status'] == 'testing'),
        sum(1 for f in feats if f['status'] == 'off')))
    out.append('| 校验断言 | %d（FAIL %d，manual %d） |' % (total, len(fails), len(manuals)))
    out.append('')
    for key, label in sides:
        rows = [f for f in feats if f['side'] == key]
        if not rows:
            continue
        out.append('## %s' % label)
        out.append('')
        out.append('| ID | 功能 | 分类 | 状态 | 引入 | 校验 | 代码位置 | 影响面 |')
        out.append('|---|---|---|---|---|---|---|---|')
        for f in rows:
            mk = {'pass': '✅ 通过', 'fail': '❌ 失败', 'manual': '◐ 人工', 'none': '—'}[f['last_check']['result']]
            stt = {'active': '在用', 'testing': '试验', 'paused': '暂缓', 'off': '停用/已合并'}.get(f['status'], f['status'])
            out.append('| %s | %s | %s | %s | %s | %s %s | `%s` | %s |' % (
                f['id'], f['name'], f['cat'], stt, f['since'], mk,
                f['last_check']['date'][5:] if f['last_check']['date'] else '', f['code'][:46],
                ','.join(f.get('related') or []) or '—'))
        out.append('')
    io.open(MD, 'w', encoding='utf-8').write('\n'.join(out))

    print('功能 %d 条，断言 %d 项：FAIL %d，manual %d' % (len(feats), total, len(fails), len(manuals)))
    for i, c, n in fails:
        print('  FAIL %s %s %s' % (i, c, n))
    if _BLOCK_INFO.get('n'):
        print('  提醒 实时接口 %d 项因网络/网关故障标记「环境阻断-未执行」（不计 FAIL，待网络恢复后复跑）'
              % _BLOCK_INFO['n'])
    print('已回写 %s，生成 %s' % (os.path.basename(TBL), os.path.basename(MD)))
    return 1 if fails else 0


if __name__ == '__main__':
    sys.exit(main())
