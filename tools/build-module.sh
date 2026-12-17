#!/usr/bin/env bash
# 打包 LSPosed 模块 APK
set -euo pipefail

SDK=/home/user/sdk
BT=$SDK/android-14
PLATFORM=$SDK/android-34/android.jar
export JAVA_HOME=$SDK/jdk-17.0.21.1+2
JAVAC=$JAVA_HOME/bin/javac

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC=$ROOT/modules/wxdump
OUT=$ROOT/build-module
DIST=$ROOT/dist

VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0.0}
APK_NAME="WeChatArchive-RootModule-v${VERSION_NAME}.apk"

rm -rf "$OUT"; mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$DIST"

echo "[1/5] 编译资源"
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res" >/dev/null

echo "[2/5] 链接资源"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLATFORM" \
  --manifest "$SRC/AndroidManifest.xml" --java "$OUT/gen" \
  -A "$SRC/assets" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "$OUT"/res/*.flat

echo "[3/5] 编译 Java"
# 桩类只用于编译，绝不进 APK（否则会遮蔽 LSPosed 运行时的真实 API）
mkdir -p "$OUT/stubclasses"
find "$SRC/stubs" -name '*.java' > "$OUT/stub.txt"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLATFORM" -classpath "$PLATFORM" \
  -d "$OUT/stubclasses" @"$OUT/stub.txt" 2>&1 | grep -v 'bootstrap class path' | grep -v 'source value 8' | grep -v 'target value 8' | grep -v 'To suppress' || true

find "$SRC/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$PLATFORM" -classpath "$PLATFORM:$OUT/stubclasses" \
  -d "$OUT/classes" @"$OUT/sources.txt" 2>&1 | grep -v 'bootstrap class path' | grep -v 'source value 8' | grep -v 'target value 8' | grep -v 'To suppress' || true

echo "[4/5] 转 dex 并组装"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt" >/dev/null
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[5/5] 签名"
KS=$ROOT/tools/wxdump.jks
if [ ! -f "$KS" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -alias wxdump \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass wxdump2026 -keypass wxdump2026 \
    -dname "CN=WeChatDump, OU=Personal, O=ShengQing, L=Linfen, ST=Shanxi, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias wxdump \
  --ks-pass pass:wxdump2026 --key-pass pass:wxdump2026 \
  --min-sdk-version 24 --v1-signing-enabled true --v2-signing-enabled true \
  --out "$DIST/$APK_NAME" "$OUT/aligned.apk"

ls -lh "$DIST/$APK_NAME"
