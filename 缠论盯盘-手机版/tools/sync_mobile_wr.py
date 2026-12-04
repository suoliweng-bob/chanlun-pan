import json, io, re, os, shutil, sys

BASE = '/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版'
TOOLS = os.path.join(BASE, 'tools')
tab = json.load(io.open(os.path.join(TOOLS, 'winrate.json'), encoding='utf-8'))

gmap = {'A': 0, 'B': 1, 'C': 2}
wr = [[[] for _ in range(5)] for _ in range(3)]
wrn = [[0] * 5 for _ in range(3)]
for g, gi in gmap.items():
    for bi in range(5):
        c = tab['cells'].get('%s|%d' % (g, bi))
        if not c:
            raise SystemExit('missing cell %s|%d' % (g, bi))
        wr[gi][bi] = [int(round(float(c[str(w)]))) for w in (1, 2, 3, 4)]
        wrn[gi][bi] = int(c['n'])
wrb = [[int(round(float(tab['byb'][str(bi)][str(w)]))) for w in (1, 2, 3, 4)] for bi in range(5)]

lines = ['    static final int[][][] WR = {']
for gi, g in enumerate('ABC'):
    lines.append('        {   // %s 档' % g)
    for bi in range(5):
        lines.append('            {%s},' % ', '.join(str(x) for x in wr[gi][bi]))
    lines.append('        },')
lines.append('    };')
lines.append('    static final int[][] WRN = {')
for gi, g in enumerate('ABC'):
    lines.append('        {%s},   // %s' % (', '.join(str(x) for x in wrn[gi]), g))
lines.append('    };')
lines.append('    static final int[][] WRB = {')
for bi in range(5):
    lines.append('        {%s},' % ', '.join(str(x) for x in wrb[bi]))
lines.append('    };')
new_block = '\n'.join(lines)

p = os.path.join(BASE, 'src/com/doubao/chanlun/Data.java')
s = io.open(p, encoding='utf-8').read()
if not os.path.exists(p + '.bak-wr51254'):
    shutil.copy2(p, p + '.bak-wr51254')

i = s.index('    static final int[][][] WR = {')
j = s.index('    static final int[][] WRB = {')
k = s.index('\n    };', j) + len('\n    };')
old_block = s[i:k]
s2 = s[:i] + new_block + s[k:]
io.open(p, 'w', encoding='utf-8', newline='\n').write(s2)
print('replaced %d chars -> %d chars' % (len(old_block), len(new_block)))
print('version in table:', tab['meta']['version'], 'sample', tab['meta']['sample'], 'stocks', tab['meta']['stocks'])
