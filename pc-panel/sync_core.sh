#!/bin/bash
# 从手机仓库同步算法类到 PC core —— 只读手机源码，不改一个字节。
# 用法：./sync_core.sh [手机仓库根目录]
set -e

APP="${1:-/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版}"
SRC="$APP/src/com/doubao/chanlun"
DST="$(cd "$(dirname "$0")" && pwd)/core/src/com/doubao/chanlun"

[ -d "$SRC" ] || { echo "手机源码目录不存在: $SRC"; exit 1; }
mkdir -p "$DST"

# 白名单：除这四个 Android 类型外不再依赖别的系统类
WL="android.content.Context android.content.SharedPreferences android.os.Handler android.os.Looper"

python3 - "$SRC" "$DST" "$WL" <<'PY'
import os, re, shutil, sys

src, dst, wl = sys.argv[1], sys.argv[2], set(sys.argv[3].split())

# PC 端额外要跳过的：Canvas 自绘、崩溃收集（依赖 PackageManager）
SKIP = {"KChart.java", "KChartView.java", "ZDChart.java", "Crash.java"}

copied, skipped = [], []
for f in sorted(os.listdir(src)):
    if not f.endswith(".java"):
        continue
    text = open(os.path.join(src, f), encoding="utf-8").read()
    imps = re.findall(r"^import\s+(android[\w\.]*)\s*;", text, re.M)
    if f in SKIP or any(i not in wl for i in imps):
        skipped.append(f)
        continue
    shutil.copy2(os.path.join(src, f), os.path.join(dst, f))
    copied.append(f)

print(f"同步 {len(copied)} 个类，跳过 {len(skipped)} 个")
if skipped:
    print("跳过:", ", ".join(skipped[:12]) + (" ..." if len(skipped) > 12 else ""))
PY

echo "完成。下一步：cd core && javac ..."
