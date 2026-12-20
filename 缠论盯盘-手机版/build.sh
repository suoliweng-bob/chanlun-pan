#!/bin/bash
# 9.1.8：近10/22/66 三档固定 T+1，不挑持有期
# 9.2.3：净期望展示统一两位，战法回测等其他精度不动
# 9.2.2：修 Fmt 写死精度（传3只显示1位），净期望固定三位、最少两位
# 9.2.1：修 100 倍单位 bug（×10→×1000），六档各给均值/中位/p90
# 9.2.0：净期望只陈列不判断，去掉达线/未达线标记，数据全保留
# 9.1.9：全样本净期望退回 8.x 逻辑，固定 T+4
# 9.1.8：短窗（近10/22/66）净期望固定 T+1，长窗才挑持有期
# 9.1.7：六档净期望各自跑完整逻辑（各挑持有期 + 达线标记）
# 9.1.6：两套口径各一份净期望（阈值 / 严格笔）
# 9.1.5：净期望固定 6% 阈值口径，不随页面切到严格笔
# 9.1.4：净期望去掉样本量门槛、主行与六档不再出现「笔」
# 9.1.3：详情页「缠论结构位」卡搬到 K 线图正下方
# 9.1.2：按票净期望精度提到 0.001%（不再全 0.00%），表带样本日、跨自然日必重拉
# 9.1.1：净期望口径说明收尾（池标题常驻「本股实测」+ 说明弹窗），近10/22 档不再露本股笔数
# 9.1.0：净期望改成按票实测（本股六档 + 首页行各显其值），并修详情页六档卡不显示
set -e
SDK=/home/user/android/sdk
BT=$SDK/android-13
PLAT=$SDK/android-33-ext4
P=/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版
OUT=$P/build
rm -rf $OUT && mkdir -p $OUT/res $OUT/gen $OUT/classes $OUT/dex $OUT/apk

echo "[1/5] aapt2 compile"
$BT/aapt2 compile --dir $P/res -o $OUT/res/res.zip

echo "[2/5] aapt2 link"
$BT/aapt2 link -o $OUT/apk/base.apk -I $PLAT/android.jar \
  --manifest $P/AndroidManifest.xml \
  --java $OUT/gen \
  -A $P/assets \
  --min-sdk-version 26 --target-sdk-version 33 \
  --version-code 1332 --version-name "11.37.29" \
  -R $OUT/res/res.zip --auto-add-overlay

echo "[3/5] javac"
mkdir -p $OUT/classes
JAVAC=/home/user/android/jdk-17.0.9+9/bin/javac
$JAVAC -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath $PLAT/android.jar \
  -classpath $OUT/gen \
  -d $OUT/classes \
  $OUT/gen/com/doubao/chanlun/R.java \
  $P/src/com/doubao/chanlun/*.java 2>$OUT/javac.err || true
if grep -q "error:" $OUT/javac.err; then echo "== JAVAC FAILED =="; grep "error:" -A2 $OUT/javac.err; exit 1; fi

echo "[4/5] d8"
$BT/d8 --min-api 26 --lib $PLAT/android.jar --output $OUT/dex $OUT/classes/com/doubao/chanlun/*.class

echo "[5/5] package"
cd $OUT/apk
cp base.apk unsigned.apk
cd $OUT/dex
zip -q -j $OUT/apk/unsigned.apk classes.dex
cd $OUT/apk
# 安装兼容：签名前必须真正做 ZIP 对齐；此前仅复制文件，名字虽叫 aligned 实际未对齐。
$BT/zipalign -f -p 4 unsigned.apk aligned.apk
$BT/zipalign -c -p 4 aligned.apk
KS=$P/keys/chanlun.jks
if [ ! -f $KS ]; then
  keytool -genkeypair -keystore $KS -alias chanlun -storepass chanlun123 -keypass chanlun123 \
    -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=Chanlun Panel, O=Doubao, C=CN" >/dev/null 2>&1
fi
$BT/apksigner sign --ks $KS --ks-pass pass:chanlun123 --key-pass pass:chanlun123 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out $P/缠论盯盘.apk aligned.apk
$BT/apksigner verify --print-certs $P/缠论盯盘.apk | head -3
$BT/zipalign -c -p 4 $P/缠论盯盘.apk
ls -lh $P/缠论盯盘.apk
# ===== 8.46.2 发版前双闸（本地 vs 服务器）：md5 一致 + 每日表日期 == 目标交易日 =====
# 打包出去的表必须和服务器上正在被手机读的那份逐字节相同，否则会出现「新包 + 旧数据」的混合态。
# 临时跳过：SKIP_CDN=1 bash build.sh
if [ -f "$P/tools/verify_cdn.py" ] && [ "$SKIP_CDN" != "1" ]; then
  echo "[6/7] 服务器一致性校验"
  # 11.16.5：指针（固定地址）内置后，手机默认走 GitHub raw，内置 cdn_map 只是兜底。
  # 「内置表必须与 CDN 上那份逐字节相同」这条前提已经失效（CDN 是每天换随机短链的旧链路，早已停更），
  # 此时只校验内置表自洽（指纹 vs 磁盘），不再比远程，否则每次发版都会被一条过期的护栏拦住。
  if grep -q 'chanlun-ptr/main/ptr/latest.json' "$P/src/com/doubao/chanlun/WrSync.java"; then
    echo "  · 指针已内置，跳过 CDN 比对，只校验内置表自洽"
    python3 "$P/tools/verify_cdn.py" --quiet --no-remote || { echo "‼ 内置表与指纹不自洽，本轮构建作废"; exit 1; }
  else
    python3 "$P/tools/verify_cdn.py" --quiet || { echo "‼ 服务器上的表与本地不一致（或已过期），本轮构建作废；先重传并回写 url_map"; exit 1; }
  fi
fi
# ===== 功能表驱动校验（失败则不交付）=====
if [ -f "$P/tests/verify_tbl.py" ]; then
  echo "[7/7] 功能表校验"
  python3 "$P/tests/verify_tbl.py" || { echo "‼ 功能表校验未通过，本轮构建作废"; exit 1; }
fi
