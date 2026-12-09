#!/usr/bin/env bash
# ptr_http_test.sh - verify the "fixed static directory" delivery channel.
#
# Why this exists: the cheapest way to stop depending on the PC being online is
# to publish the tables to one fixed URL (GitHub raw, Gitee raw, R2, any static
# host) and let the panel pull them on its own 15-minute tick. That only works
# if a pointer served over http can resolve *relative* table names - the format
# push_to_pc.py emits - into absolute URLs on the same host.
#
# 4.5.27 fixed exactly that (before, http pointer + relative name => "no
# address", 31 tables skipped) and also stopped trimming the body on write
# (which made snapshot_date.txt / chain.json look "updated" on every pull).
#
# This test builds a real static directory, serves it over http, points a fresh
# instance at it, and asserts: first pull lands all tables, second pull is a
# no-op. Self-contained: python3 + the packaged jre/jdk only.
#
#   bash tools/ptr_http_test.sh            # uses 8891 by default
#   bash tools/ptr_http_test.sh 8891 8125
set -u
PORT="${1:-8891}"
WEB="${2:-8125}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PHONE="$ROOT/../缠论盯盘-手机版"
SRC="$PHONE/assets"
PTRJSON="$PHONE/dist/ptr/latest.json"
JAVA="${JAVA:-/home/user/android/jdk-17.0.9+9/bin/java}"
JAVAC="${JAVAC:-/home/user/android/jdk-17.0.9+9/bin/javac}"

if [ ! -f "$PTRJSON" ]; then echo "MISSING pointer: $PTRJSON"; exit 2; fi
if [ ! -d "$SRC" ]; then echo "MISSING assets: $SRC"; exit 2; fi

WORK=/tmp/ptr_http_test.$$
STAGE=$WORK/stage
INST=$WORK/inst
mkdir -p "$STAGE" "$INST/data" "$INST/assets" "$INST/core"

# 1) stage: pointer + every table it lists, flat, so the URL layout is /<file>
python3 - "$PTRJSON" "$SRC" "$STAGE" <<'PY'
import json, shutil, sys, os
ptr, src, dst = sys.argv[1], sys.argv[2], sys.argv[3]
l = json.load(open(ptr))
miss = [n for n in l['tables'] if not os.path.exists(os.path.join(src, n))]
for n in l['tables']:
    if os.path.exists(os.path.join(src, n)):
        shutil.copy(os.path.join(src, n), os.path.join(dst, n))
shutil.copy(ptr, os.path.join(dst, 'latest.json'))
print('staged %d tables, missing %d' % (len(l['tables']) - len(miss), len(miss)))
sys.exit(3 if miss else 0)
PY
if [ $? -ne 0 ]; then echo "FAIL stage"; exit 3; fi

cp -r "$ROOT/core/out" "$INST/core/out"
cp "$ROOT/core/json.jar" "$INST/core/json.jar"
echo "http://127.0.0.1:$WEB/latest.json" > "$INST/data/ptr_url.txt"

cleanup() {
  [ -n "${JAVAPID:-}" ] && kill "$JAVAPID" 2>/dev/null
  [ -n "${WEBPID:-}" ] && kill "$WEBPID" 2>/dev/null
  rm -rf "$WORK"
}
trap cleanup EXIT

python3 -m http.server "$WEB" --bind 127.0.0.1 --directory "$STAGE" >/dev/null 2>&1 &
WEBPID=$!
sleep 1
if ! curl -sf --max-time 5 "http://127.0.0.1:$WEB/latest.json" >/dev/null; then
  echo "FAIL static server"; exit 4
fi

"$JAVA" -cp "$INST/core/out:$INST/core/json.jar" com.doubao.chanlun.Serve "$INST" 60 "$PORT" norun >/dev/null 2>&1 &
JAVAPID=$!
for i in $(seq 1 30); do
  sleep 1
  curl -sf --max-time 3 "http://127.0.0.1:$PORT/api/shell" >/dev/null 2>&1 && break
done

jq_py() { python3 -c "
import json,sys
o=json.load(sys.stdin)
print(o.get('$1',''))"; }

CFG=$(curl -s --max-time 10 "http://127.0.0.1:$PORT/api/ptr" | jq_py configured)
if [ "$CFG" != "True" ]; then echo "FAIL configured=$CFG"; exit 5; fi

FIRST=$(curl -s --max-time 180 "http://127.0.0.1:$PORT/api/ptr?run=1" | jq_py last)
echo "1st: $FIRST"
SECOND=$(curl -s --max-time 180 "http://127.0.0.1:$PORT/api/ptr?run=1" | jq_py last)
echo "2nd: $SECOND"

N=$(ls -1 "$INST/assets" | wc -l | tr -d ' ')
echo "files=$N"

ok=0
case "$FIRST" in *"更新 31 张"*) ok=$((ok+1));; *) echo "FAIL first pull not 31";; esac
case "$SECOND" in *"更新 0 张"*) ok=$((ok+1));; *) echo "FAIL second pull not idempotent";; esac
[ "$N" -eq 31 ] && ok=$((ok+1)) || echo "FAIL expected 31 files, got $N"

if [ "$ok" -eq 3 ]; then echo "PASS 3/3 (fixed http directory works: 31 on first pull, 0 on second)"; exit 0; fi
echo "FAIL $ok/3"; exit 1
