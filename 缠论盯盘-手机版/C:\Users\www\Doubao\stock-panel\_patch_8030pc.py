# -*- coding: utf-8 -*-
"""8.0.3 PC：票行带行业线 + 表头副行加分布"""
import io

P = r'C:\Users\www\Doubao\stock-panel\widget.ps1'
bom = io.open(P, 'rb').read()[:3] == b'\xef\xbb\xbf'
s = io.open(P, encoding='utf-8-sig').read()

def rep(old, new):
    global s
    assert s.count(old) == 1, 'MISS %r' % old[:70]
    s = s.replace(old, new, 1)

# 1) 第二行：可做 ｜ 行业 ｜ 结构…
rep("""        Add-Run $l2 (' · 结构' + $t1c + ' 加分' + [int]$c.b + '/5') '#7E8B99' 10 $false""",
    """        try {
          if ($c.bname -and [string]$c.bname -ne '未分类') {
            Add-Run $l2 (' ｜ ' + [string]$c.bname) '#CBD7E2' 9.5 $false
          }
        } catch {}
        Add-Run $l2 (' ｜ 结构' + $t1c + ' ｜ 加分' + [int]$c.b + '/5') '#7E8B99' 10 $false""")

# 2) 表头副行：今日分布（同线最多 2 只）
rep("""    Add-Run $h2 ('名单 ' + $nall + ' 只 · 表版本 ' + [string]$pk.ver + ' · 生成 ' + [string]$pk.ts) '#7E8B99' 9 $false""",
    """    Add-Run $h2 ('名单 ' + $nall + ' 只 · 表版本 ' + [string]$pk.ver + ' · 生成 ' + [string]$pk.ts) '#7E8B99' 9 $false
    try {
      $ln = @{}
      foreach ($c1 in @($okl)) {
        $bk1 = '未分类'
        if ($c1.bname) { $bk1 = [string]$c1.bname }
        $ln[$bk1] = 1 + [int]$ln[$bk1]
      }
      if ($ln.Count -gt 0) {
        $lt = ($ln.GetEnumerator() | Sort-Object Value -Descending | ForEach-Object { $_.Key + $_.Value }) -join '·'
        $ml = 2
        try { if ($null -ne $pk.max_line) { $ml = [int]$pk.max_line } } catch {}
        Add-Run $h2 ('   ｜ 线 ' + $lt + '（同线最多 ' + $ml + ' 只）') '#7E8B99' 9 $false
      }
    } catch {}""")

io.open(P, 'w', encoding='utf-8-sig' if bom else 'utf-8', newline='').write(s)
print('widget.ps1 8.0.3 ok')

# 3) fetch.py 版本
F = r'C:\Users\www\Doubao\stock-panel\fetch.py'
fb = io.open(F, 'rb').read()[:3] == b'\xef\xbb\xbf'
t = io.open(F, encoding='utf-8-sig').read()
n = t.count('8.0.2')
t = t.replace('8.0.2', '8.0.3')
io.open(F, 'w', encoding='utf-8-sig' if fb else 'utf-8', newline='').write(t)
print('fetch.py 8.0.2 -> 8.0.3 x%d' % n)
