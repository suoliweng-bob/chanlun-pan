# -*- coding: utf-8 -*-
"""全功能静态校验：确认关键链路都在（不能靠“看起来改过”），并检查 APK 里真的打进去了。"""
import io, os, re, subprocess, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'src', 'com', 'doubao', 'chanlun')
APK = os.path.join(ROOT, '缠论盯盘.apk')
fails = []


def read(f):
    return io.open(os.path.join(SRC, f), encoding='utf-8').read()


def chk(name, cond, detail=''):
    print(('PASS  ' if cond else 'FAIL  ') + name + (('  ' + detail) if detail and not cond else ''))
    if not cond:
        fails.append(name)


# —— 1. 胜率：三档（格子/个股自身/综合修正） ——
d = read('Data.java')
chk('Data.adjWin 存在（五项修正）', 'public static String[] adjWin(' in d)
chk('Data.selfWin 存在（个股自身胜率）', 'public static int[] selfWin(' in d)
chk('adjWin 五项都在', all(k in d for k in ['贴ZD', '破ZD', '换手', '量比', '主力', '板块']))
da = read('DetailActivity.java')
chk('详情页有综合胜率行', '综合胜率（按本票位置' in da)
chk('详情页有 ★高胜 分级', '★高胜' in da)
chk('详情页有个股自身行', '个股自身（同结构' in da)
la = read('ListActivity.java')
chk('列表有综合胜率独立行', '综合胜率 T1' in la)
chk('列表有 ★高胜 分级', '★高胜' in la)

# —— 2. 自动候选（收盘后进观察区） ——
ac = read('AutoCand.java')
chk('AutoCand 有当日去重日期键', 'K_DATE = "autocand_date"' in ac)
chk('AutoCand 收盘后 15:05 才跑', 'hm >= 1505' in ac)
chk('AutoCand 硬剔已破 ZD', 'r.price < r.zd' in ac)
chk('AutoCand 加分门槛 ≥2', 'r.bonus < 2' in ac)
chk('AutoCand 同板块 ≤2', 'u >= 2' in ac)
chk('AutoCand 上限 10', 'KEEP_MAX = 10' in ac)
chk('AutoCand 写入观察区带 |auto 标记', ac.count('|auto') >= 2)
chk('AutoCand 取资金与板块后再算加分', 'flow(r)' in ac and 'Data.boardOf(r.code)' in ac and ac.index('flow(r)') < ac.index('Data.grade(r)'))
ma = read('MainActivity.java')
chk('主页 onResume 触发自动候选', 'AutoCand.shouldRun(this)' in ma)
chk('主页状态行显示今日候选数', 'autocand_n' in ma)
sp = read('ScanPoolActivity.java')
chk('观察区识别自动行并标注', '"auto".equals(p[9])' in sp and '·自动' in sp)

# —— 3. 条件建议：只提示、确认后才生效 ——
opt = read('Opt.java')
chk('Opt 有 pending（待确认）', 'public static JSONObject pending(' in opt)
chk('Opt accept 才写生效键', 'public static void accept(' in opt and 'setDbl(c, K_CHG_MIN' in opt)
chk('Opt ignore 只记流水不生效', 'public static void ignore(' in opt)
chk('Opt 温度三档', all(k in opt for k in ['偏强', '中性', '偏弱']))
chk('Opt 保留近 10 日快照', 'Math.max(0, out.length() - 10)' in opt)
sc = read('ScanActivity.java')
chk('手动扫描走动态阈值', 'Opt.cur(this)' in sc)
chk('自动候选也走动态阈值', 'Opt.cur(ctx)' in ac)
chk('观察区有建议条与两个按钮', 'refreshSug' in sp and '"采用"' in sp and '"忽略"' in sp)

# —— 4. 版本与包体 ——
sh = io.open(os.path.join(ROOT, 'build.sh'), encoding='utf-8').read()
chk('版本号 7.3 / code 65', '--version-code 65 --version-name "7.3"' in sh)
try:
    z = zipfile.ZipFile(APK)
    dex = z.read('classes.dex')
    names = set(re.findall(rb'com/doubao/chanlun/([A-Za-z0-9_]+)', dex))
    ok_cls = all(n in names for n in [b'AutoCand', b'Opt', b'Samples', b'Data'])
    chk('APK 内包含 AutoCand/Opt/Samples 类', ok_cls, str(sorted(x.decode() for x in names)[:12]))
except Exception as e:
    chk('APK 可读', False, str(e))

print('\n合计：FAIL %d' % len(fails))
if fails:
    print('失败项：' + '；'.join(fails))
    sys.exit(1)
