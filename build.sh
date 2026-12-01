#!/usr/bin/env bash
# 无 Gradle 构建：aapt2 -> javac -> d8 -> zipalign -> apksigner。
# 依赖：JDK 17、Android SDK（platforms;android-37.1、build-tools;36.0.0）。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
PLATFORM="${PLATFORM:-$ANDROID_HOME/platforms/android-37.1/android.jar}"
BT="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.0.0}"
D8="$BT/d8"
APKSIGNER="$BT/apksigner"

if [ "$(uname -m)" = "aarch64" ] && [ -x /opt/tools/arm64-tools/build-tools/aapt2 ]; then
  AAPT2="${AAPT2:-/opt/tools/arm64-tools/build-tools/aapt2}"
  ZIPALIGN="${ZIPALIGN:-/opt/tools/arm64-tools/build-tools/zipalign}"
else
  AAPT2="${AAPT2:-$BT/aapt2}"
  ZIPALIGN="${ZIPALIGN:-$BT/zipalign}"
fi

XPOSED_JAR="${XPOSED_JAR:-$HERE/libs/api-82.jar}"
LIBXPOSED_JAR="${LIBXPOSED_JAR:-$HERE/libs/libxposed-api-102.jar}"
DEXKIT_JAR="${DEXKIT_JAR:-$HERE/libs/dexkit.jar}"
OKHTTP_JAR="${OKHTTP_JAR:-$HERE/libs/okhttp.jar}"
OKIO_JAR="${OKIO_JAR:-$HERE/libs/okio.jar}"
KOTLIN_STDLIB_JAR="${KOTLIN_STDLIB_JAR:-/root/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.4.0/4e9f4b531dce5c7dee58ed2de9a8b9a763c8dc6c/kotlin-stdlib-2.4.0.jar}"
KS="${KEYSTORE:-$HERE/keystore.jks}"
OUT="$HERE/out"
WORK="$HERE/build"
APK_NAME="${APK_NAME:-QQBotBridge-10.4.0.apk}"

[ -f "$PLATFORM" ] || { echo "缺少 android.jar: $PLATFORM" >&2; exit 1; }
[ -f "$XPOSED_JAR" ] || { echo "缺少 Xposed API: $XPOSED_JAR" >&2; exit 1; }

rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/stage" "$OUT"

if [ ! -f "$KS" ]; then
  echo "[*] 生成签名证书"
  keytool -genkeypair -keystore "$KS" -alias qqbotlsp -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass qqbotlsp -keypass qqbotlsp \
    -dname "CN=QQ Bot Bridge, O=Local, C=CN" >/dev/null 2>&1
fi

echo "[*] aapt2 compile"
"$AAPT2" compile --dir "$HERE/res" -o "$WORK/res.zip"

echo "[*] aapt2 link"
"$AAPT2" link -I "$PLATFORM" \
  --manifest "$HERE/AndroidManifest.xml" \
  -A "$HERE/assets" \
  -o "$WORK/base.apk" \
  --min-sdk-version 29 --target-sdk-version 36 \
  --version-code 98 --version-name 10.4.0 \
  "$WORK/res.zip"

echo "[*] javac"
find "$HERE/src" -name '*.java' | sort > "$WORK/sources.txt"
javac -nowarn -source 17 -target 17 -encoding UTF-8 \
  -cp "$PLATFORM:$XPOSED_JAR:$LIBXPOSED_JAR:$DEXKIT_JAR:$KOTLIN_STDLIB_JAR:$OKHTTP_JAR:$OKIO_JAR" \
  -d "$WORK/classes" @"$WORK/sources.txt"

echo "[*] d8"
find "$WORK/classes" -name '*.class' | sort > "$WORK/classes.txt"
# DexKit 是 Kotlin 库，运行时要 kotlin 标准库；一起打进 dex
cd "$WORK/classes"
cp "$DEXKIT_JAR" dexkit.jar && unzip -o -q dexkit.jar && rm dexkit.jar
cp "$KOTLIN_STDLIB_JAR" kotlin-stdlib.jar && unzip -o -q kotlin-stdlib.jar && rm kotlin-stdlib.jar
cp "$OKHTTP_JAR" okhttp.jar && unzip -o -q okhttp.jar && rm okhttp.jar
cp "$OKIO_JAR" okio.jar && unzip -o -q okio.jar && rm okio.jar
cd "$HERE"
find "$WORK/classes" -name '*.class' | grep -v -E 'META-INF|module-info' | sort > "$WORK/classes.txt"
"$D8" --lib "$PLATFORM" --min-api 29 --output "$WORK/dex" @"$WORK/classes.txt"

echo "[*] package"
cp "$WORK/base.apk" "$WORK/unsigned.apk"
( cd "$WORK/dex" && zip -q -X "$WORK/unsigned.apk" classes*.dex )
if [ -d "$HERE/libs/jni" ]; then
  mkdir -p "$WORK/lib"
  cp -R "$HERE/libs/jni/." "$WORK/lib/"
  ( cd "$WORK" && zip -q -r -X "$WORK/unsigned.apk" lib )
fi
if [ -d "$HERE/META-INF" ]; then
  cp -R "$HERE/META-INF" "$WORK/stage/"
  ( cd "$WORK/stage" && zip -q -r "$WORK/unsigned.apk" META-INF )
fi

echo "[*] align + sign"
"$ZIPALIGN" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$APKSIGNER" sign --ks "$KS" --ks-pass pass:qqbotlsp --key-pass pass:qqbotlsp \
  --ks-key-alias qqbotlsp --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled false --out "$OUT/$APK_NAME" "$WORK/aligned.apk"

echo "[+] $OUT/$APK_NAME"
ls -lh "$OUT/$APK_NAME"
