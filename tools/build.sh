#!/usr/bin/env bash
# 无 Gradle 手动打包：aapt2 + javac + d8 + zipalign + apksigner
set -euo pipefail

SDK=/home/user/sdk
BT=$SDK/android-14
PLATFORM=$SDK/android-34/android.jar
export JAVA_HOME=$SDK/jdk-17.0.21.1+2
JAVAC=$JAVA_HOME/bin/javac

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC=$ROOT/android
OUT=$ROOT/build
DIST=$ROOT/dist

VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0.0}
PKG=io.github.zxcv10336.wxarchive
APK_NAME="WeChatArchive-v${VERSION_NAME}.apk"

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$DIST"

echo "[1/6] 编译资源"
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res" >/dev/null

echo "[2/6] 链接资源与清单"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest "$SRC/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay \
  "$OUT"/res/*.flat

echo "[3/6] 编译 Java"
find "$SRC/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLATFORM" \
  -classpath "$PLATFORM" \
  -d "$OUT/classes" @"$OUT/sources.txt" 2>&1 | grep -v 'bootstrap class path' | grep -v 'source value 8' | grep -v 'target value 8' | grep -v 'To suppress warnings' || true

echo "[4/6] 转 dex"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt" >/dev/null

echo "[5/6] 组装 APK"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/6] 签名"
KS=${KS_PATH:-$ROOT/tools/wxarchive.jks}
KS_PASS=${KS_PASS:?先 export KS_PASS=你自己签名库的密码}
if [ ! -f "$KS" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -alias wxarchive \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=WeChatArchive, OU=Personal, O=ShengQing, L=Linfen, ST=Shanxi, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias wxarchive \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --min-sdk-version 24 --v1-signing-enabled true --v2-signing-enabled true \
  --out "$DIST/$APK_NAME" "$OUT/aligned.apk"

"$BT/apksigner" verify --print-certs "$DIST/$APK_NAME" | head -3
ls -lh "$DIST/$APK_NAME"
