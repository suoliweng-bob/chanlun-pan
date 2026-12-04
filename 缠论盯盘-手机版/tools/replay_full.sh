#!/bin/bash
# 561 天（2024-08-05 起）× 两套口径 全量回放
# 两套并行跑（机器 2 核，各占一核）；台账重算仍串行，避免内存打架。
# 产出：tools/_replay_zigzag.jsonl、tools/_replay_strict.jsonl、track_*_replay.json
cd "$(dirname "$0")" || exit 1
START=20240805

dates=$(python3 -c "
import json
rows = json.load(open('cache/bars_nfq/000001.json'))
print(' '.join(str(int(r[0])) for r in rows if int(r[0]) >= $START))
")
N=$(echo $dates | wc -w)
echo "=== 回放窗口 $START 起，共 $N 个交易日，两套并行 $(date '+%H:%M:%S') ===" | tee -a /tmp/replay_progress.log

run_bi() {
  bi=$1
  out="_replay_$bi.jsonl"
  log="/tmp/replay_$bi.log"
  rm -f "$out"
  rm -f "_cand2_$bi.jsonl"
  : > "$log"
  i=0
  t0=$(date +%s)
  fail=0
  for d in $dates; do
    i=$((i + 1))
    python3 pick.py --bi "$bi" --asof "$d" --out "/tmp/rp_${bi}_$d.json" \
            --hist "$out" --no-tactic --dump-cand >> "$log" 2>&1
    rc=$?
    if [ $rc -ne 0 ]; then
      fail=$((fail + 1))
      echo "[$bi $i] $d FAIL rc=$rc，重试" >> /tmp/replay_fail.log
      python3 pick.py --bi "$bi" --asof "$d" --out "/tmp/rp_${bi}_$d.json" \
              --hist "$out" --no-tactic --dump-cand >> "$log" 2>&1
      [ $? -ne 0 ] && echo "[$bi $i] $d 重试仍失败" >> /tmp/replay_fail.log
    fi
    if [ $((i % 40)) -eq 0 ]; then
      echo "[$bi $i/$N] $d 存档 $(wc -l < "$out") 行 用时 $(($(date +%s) - t0))s" >> /tmp/replay_progress.log
    fi
  done
  echo "[$bi 完成] $i 天，失败 $fail 次，存档 $(wc -l < "$out") 行，总用时 $(($(date +%s) - t0))s" >> /tmp/replay_progress.log
}

run_bi zigzag &
run_bi strict &
wait
echo "=== 两套回放完成，开始重算台账 $(date '+%H:%M:%S') ===" | tee -a /tmp/replay_progress.log

cp pick_hist.jsonl /tmp/pick_hist_before_full.jsonl 2>/dev/null
cp pick_hist_strict.jsonl /tmp/pick_hist_strict_before_full.jsonl 2>/dev/null
for bi in zigzag strict; do
  python3 track.py --bi "$bi" --hist "_replay_$bi.jsonl" --out "track_${bi}_replay.json" >> /tmp/replay_track.log 2>&1
  echo "[track $bi] rc=$? $(ls -lh track_${bi}_replay.json 2>/dev/null | awk '{print $5}')" | tee -a /tmp/replay_progress.log
done
echo "=== 全部完成 $(date '+%H:%M:%S') ===" | tee -a /tmp/replay_progress.log
