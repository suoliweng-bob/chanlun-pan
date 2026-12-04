#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.38.0 校验：688 暂不参与 + 今日执行结论（按日级门槛）+ 唯一显著说明"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(cond, msg):
    global ok, fail
    if cond: ok += 1
    else:
        fail += 1
        print('FAIL ' + msg)
def rd(n): return io.open(os.path.join(S, n), encoding='utf-8').read()

gt = rd('GapTac.java'); gl = rd('GapLocal.java')
st = rd('StateTac.java'); pl = rd('PickLocal.java'); da = rd('Data.java')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()

# 688 开关
A('public static final boolean ALLOW_STAR = false;' in gt, '688 开关默认关闭')
A('if (code.startsWith("688") || code.startsWith("689")) return ALLOW_STAR ? CH_CY : -1;' in gt, '688/689 返回 -1')
A('return code.startsWith("30") ? CH_CY : CH_MAIN;' in gt, '300/301 仍走双创')
A('if (ch < 0) continue;' in gl, '缺口扫描跳过 -1 板块')
A('688/689 暂不参与（开关关闭，以后再加）' in gl, '页面写明 688 暂不参与')

# 今日结论
A('static String today(int st)' in st, 'StateTac 有今日结论')
A('今日只做双创缺口小仓验证' in st and 't 0.3 不显著' in st, '主升结论带日级与不显著')
A('今日空仓' in st, '主跌给空仓结论')
A('今日缺口关闭' in st, '震高给关闭结论')
A('今日只观察' in st, '震低给观察结论')
A('static String onlySig()' in st, '唯一显著说明单独成句')
A('首板封死族' in st and '买不到' in st, '唯一显著说明点明买不到')

# 输出与展示
A('out.put("note", StateTac.today(st));' in pl, '名单输出带今日结论')
A('out.put("only_sig", StateTac.onlySig());' in pl, '名单输出带唯一显著说明')
A('static String PKST = "", PKBANNER = "", PKNOTE = "", PKONLYSIG = "";' in da, 'Data 存 note 与 only_sig')
A('PKNOTE = j.optString("note", "");' in da, '解析 note')
A('if (!PKNOTE.isEmpty()) b.append("\\n").append(PKNOTE);' in da, '页面显示 note')
A('if (!PKONLYSIG.isEmpty()) b.append("\\n").append(PKONLYSIG);' in da, '页面显示 only_sig')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 131, 'versionCode >= 131')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 38, 0), 'versionName >= 7.38.0')

print('7.38.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
