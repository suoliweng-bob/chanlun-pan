#!/usr/bin/env bash
# T-30：收盘后反复跑轮，不许把同一份数据一行行灌进 journal。
#
#   bash tools/dedup_check.sh
#
# 为什么单独一个脚本：这件事的判据是「非交易时段 + 数据没变」，api_check 用 norun 起服务、
# 根本不跑轮，验不到；而它又必须真跑 Runner 才算数（判据读的是 journal 最后一条 + 新的一轮）。
#
# 只在非交易时段断言。盘中本来就该一分钟一行，去重不该生效——那时候跳过即可，不算失败。
set -u
cd "$(dirname "$0")/.." || exit 1

JDK=""
for c in "${JAVA_HOME:-}" /home/user/android/jdk-17.0.9+9 /usr/lib/jvm/java-17-openjdk-amd64; do
  if [ -n "$c" ] && [ -x "$c/bin/java" ] && [ -x "$c/bin/javac" ]; then JDK="$c"; break; fi
done
if [ -z "$JDK" ]; then echo "x 找不到 JDK"; exit 1; fi

PASS=0; FAIL=0
ok()  { echo "  ok   $1"; PASS=$((PASS+1)); }
bad() { echo "  FAIL $1"; FAIL=$((FAIL+1)); }
eq()  { if [ "$2" = "$3" ]; then ok "$1 = $3"; else bad "$1（要 $3 实 $2）"; fi; }

echo "== 编译"
"$JDK/bin/javac" -encoding UTF-8 -nowarn -cp core/json.jar -d core/out \
  $(find core/src core/stub core/aux -name '*.java') $(find core -maxdepth 1 -name '*.java') || exit 1

# 交易时段判断：与 Data.isTradingSession() 同一口径，固定东八区
HM=$(TZ=Asia/Shanghai date +%H%M | sed 's/^0*//')
DOW=$(TZ=Asia/Shanghai date +%u)
LIVE=0
if [ "$DOW" -le 5 ] && { { [ "$HM" -ge 915 ] && [ "$HM" -le 1135 ]; } || { [ "$HM" -ge 1255 ] && [ "$HM" -le 1505 ]; }; }; then LIVE=1; fi
if [ "$LIVE" = "1" ]; then
  echo "跳过：现在是交易时段（北京 $(TZ=Asia/Shanghai date '+%F %H:%M')），盘中每轮都该写，去重不生效"
  exit 0
fi

T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
POOL=$(cat pool.txt)

run_once() { "$JDK/bin/java" -Dfile.encoding=UTF-8 -cp "core/out:core/json.jar" \
  com.doubao.chanlun.Runner "$T" assets "$POOL" auto 2>&1 | grep JOURNAL; }

echo "== 第 1 轮（空目录，必须写）"
L1=$(run_once); echo "  $L1"
case "$L1" in *" append "*) ok "首轮 append" ;; *) bad "首轮没写：$L1" ;; esac
N1=$(cat "$T"/journal/*.jsonl 2>/dev/null | wc -l)

echo "== 第 2 轮（数据没变，必须跳过）"
L2=$(run_once); echo "  $L2"
case "$L2" in *"skip"*) ok "次轮 skip" ;; *) bad "次轮又写了：$L2" ;; esac
N2=$(cat "$T"/journal/*.jsonl 2>/dev/null | wc -l)
eq "journal 行数没涨" "$N2" "$N1"

# 反向：改掉最后一条里某只票的价格，等于"盘面变了"，必须写
echo "== 第 3 轮（改一个价格，必须写）"
F=$(ls "$T"/journal/*.jsonl | head -1)
python3 - "$F" <<'PY'
import json, io, sys
p = sys.argv[1]
lines = io.open(p, encoding='utf-8').read().rstrip('\n').split('\n')
d = json.loads(lines[-1])
d['rows'][0]['price'] = float(d['rows'][0].get('price') or 0) + 0.01
lines[-1] = json.dumps(d, ensure_ascii=False)
io.open(p, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
PY
L3=$(run_once); echo "  $L3"
case "$L3" in *" append "*) ok "数据变了照样写" ;; *) bad "数据变了却没写：$L3" ;; esac
N3=$(cat "$T"/journal/*.jsonl 2>/dev/null | wc -l)
eq "journal 行数 +1" "$N3" "$((N2+1))"

echo
echo "===== $PASS 通过 / $FAIL 失败 ====="
[ "$FAIL" -eq 0 ]
