#!/bin/bash
# 严格笔历史回放：把 zigzag 存档里那 20 个交易日，用严格笔逐日重算一遍
# 目的：让两套口径有同日期、同批次结构的对照样本
set -u
cd "$(dirname "$0")" || exit 1

DAYS="20261102 20261103 20261104 20261105 20261106 20261109 20261110 20261111 20261112 20261113 20261116 20261117 20261118 20261119 20261120 20261123 20261124 20261125 20261126 20261127"

cp -f pick_hist_strict.jsonl /tmp/pick_hist_strict_before_replay.jsonl 2>/dev/null
: > pick_hist_strict.jsonl

n=0
for d in $DAYS; do
  n=$((n+1))
  echo "[$n] $d ..."
  python3 pick.py --bi strict --asof "$d" --out "/tmp/p_strict_$d.json" \
      --hist pick_hist_strict.jsonl --no-tactic > "/tmp/replay_$d.log" 2>&1
  rc=$?
  if [ $rc -ne 0 ]; then
    echo "   FAIL rc=$rc  见 /tmp/replay_$d.log"
  else
    tail -1 "/tmp/replay_$d.log"
  fi
done

echo "== 存档天数 =="
wc -l pick_hist_strict.jsonl
echo "== 台账 =="
python3 track.py --bi strict 2>&1 | tail -3
echo "== 自检 =="
python3 check_bi.py
