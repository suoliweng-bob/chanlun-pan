#!/usr/bin/env bash
# JVM 单元测试：把不依赖 Android 的纯逻辑类编成普通 class 直跑
set -e
cd "$(dirname "$0")/jvm"
JDK=/home/user/android/jdk-17.0.9+9/bin
OUT=/tmp/jvmcls
rm -rf "$OUT" && mkdir -p "$OUT"
ROOT=$(cd ../../.. && pwd)
"$JDK/javac" -encoding UTF-8 -nowarn -d "$OUT" \
  BaseStat.java DragonTac.java GapTac.java GateB.java Palette.java StateTac.java \
  TableTop.java TacTable.java Data.java TestMain.java \
  "$ROOT/src/com/doubao/chanlun/Prune.java" \
  "$ROOT/src/com/doubao/chanlun/RankFeatureJson.java"
"$JDK/java" -cp "$OUT" com.doubao.chanlun.TestMain
