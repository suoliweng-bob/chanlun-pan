#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.54.0 校验：全端统一一套风格（同一调色板 + 统一按钮 + 统一弹窗主题 + 文字分级）"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0


def A(c, m):
    global ok, fail
    if c:
        ok += 1
    else:
        fail += 1
        print('FAIL ' + m)


def rd(p):
    return io.open(p, encoding='utf-8').read()


files = [f for f in os.listdir(S) if f.endswith('.java')]
body = '\n'.join(rd(os.path.join(S, f)) for f in files)
ui = rd(os.path.join(S, 'Ui.java'))
tint = rd(os.path.join(S, 'Tint.java'))
main = rd(os.path.join(S, 'MainActivity.java'))
detail = rd(os.path.join(S, 'DetailActivity.java'))
styles = rd(os.path.join(P, 'res', 'values', 'styles.xml'))
mani = rd(os.path.join(P, 'AndroidManifest.xml'))

# 1) 同一套调色板：旧散色不再出现
legacy = ['0xFFF2635F', '0xFF4FBF8B', '0xFF5BD8A0', '0xFF7FC8E8', '0xFFE8C070',
          '0xFF93A4B5', '0xFFA3B3C2', '0xFF7C8B99', '0xFFE9EFF6', '0xFF26384A']
left = [c for c in legacy if c in body]
A(not left, '旧散色已清空（残留 %s）' % left)

# 2) 统一常量
for kv, name in [('BG = 0xFF0F141B', 'BG'), ('CARD = 0xFF161D26', 'CARD'),
                 ('CARD_LINE = 0xFF2A3542', 'CARD_LINE'), ('TXT = 0xFFF2F6FA', 'TXT'),
                 ('TXT3 = 0xFF9AA9B8', 'TXT3'), ('TXT4 = 0xFF7E8B99', 'TXT4'),
                 ('ACCENT = 0xFF4EA6FF', 'ACCENT'), ('UP = 0xFFFF6B6B', 'UP'),
                 ('DOWN = 0xFF35D98A', 'DOWN'), ('KEY = 0xFFFFC24B', 'KEY'),
                 ('STOP = 0xFFFFD166', 'STOP')]:
    A(kv in ui, 'Ui.%s 统一值' % name)

# 3) 按钮与弹窗统一
A('public static android.graphics.drawable.Drawable btnBg(Context c)' in ui, '有统一按钮底 btnBg')
A('public static final int DIALOG = 0xFF151A21' in ui, '有统一弹窗底色')
A('Ui.btnBg(this)' in main, '主界面按钮走 btnBg')
A('<style name="AppTheme"' in styles and '@android:style/Theme.Material.NoActionBar' in styles,
  'AppTheme 继承 Material 深色')
A('#0F141B' in styles and '#151A21' in styles and '#FFC24B' in styles, '主题里写死同一底色与强调色')
A('android:alertDialogTheme">@style/AppDialog' in styles, '弹窗单独主题')
A('@style/AppTheme' in mani, 'Manifest 应用统一主题')

# 4) 文字分级仍生效（不许回到单色）
A('static void genericLine' in tint, '通用行多色调')
A('static void stockLine' in tint and 'static void pointLine' in tint, '名单三行各自上色')
A('Tint.of(' in main and 'Tint.of(' in detail, '主界面与详情页都用 Tint')
A(detail.count('Tint.of(') >= 6, '详情页多处接入（实际 %d）' % detail.count('Tint.of('))
A('Tint.head(' in main, '头部结论行上色')

# 5) 版本
b = rd(os.path.join(P, 'build.sh'))
mc = re.search(r'--version-code (\d+)', b)
v = re.search(r'--version-name "([\d.]+)"', b)
A(mc and int(mc.group(1)) >= 149, 'versionCode >= 149')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 54, 0), 'versionName >= 7.54.0')

print('7.54.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
