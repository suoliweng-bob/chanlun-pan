#!/bin/sh
# 本地跑黄金样本（不编译，只比对；改完代码想快速自查时用）
# 用法：tools/golden.sh            比对
#       tools/golden.sh --rebuild  重建基线（只在确认「这次改动就是要改判定」时用）
set -e
cd "$(dirname "$0")/.." || exit 1

JDK=""
for c in "$JAVA_HOME" /home/user/android/jdk-17.0.9+9; do
  if [ -n "$c" ] && [ -x "$c/bin/java" ]; then JDK="$c"; break; fi
done
[ -z "$JDK" ] && { echo "找不到 JDK，设 JAVA_HOME"; exit 1; }

cd pc-panel
if [ "$1" = "--rebuild" ]; then
  rm -f test/golden/20261204/expect.sha256 test/golden/20261204/expect.json \
        test/golden/20261204/expect.data.sha256 test/golden/20261204/expect.meta.json
  echo "已清空基线，下面这次会重新建立"
fi
exec "$JDK/bin/java" -cp "core/out:core/json.jar" com.doubao.chanlun.GoldenTest test/golden/20261204
