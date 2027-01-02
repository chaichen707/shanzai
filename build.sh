#!/bin/bash
# 手动构建 APK：aapt2 + ecj(javac) + d8 + zipalign + apksigner（无需 Gradle）
# 固定签名：项目目录下 shanzai.jks（别名 shanzai），保证每次构建签名一致，可直接覆盖安装。
set -eo pipefail
export LANG=C.UTF-8 LC_ALL=C.UTF-8
export JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8"

# ======== 签名配置：优先环境变量 SHANZAI_KS_PASS；为空时读项目根目录 .shanzai_pass（单行） ========
KS_FILE="${SHANZAI_KEYSTORE:-$(cd "$(dirname "$0")" && pwd)/shanzai.jks}"
KS_ALIAS="${SHANZAI_KEY_ALIAS:-shanzai}"
KS_PASS="${SHANZAI_KS_PASS:-}"
if [ -z "$KS_PASS" ]; then
  PASS_FILE="$(cd "$(dirname "$0")" && pwd)/.shanzai_pass"
  if [ -f "$PASS_FILE" ]; then
    KS_PASS="$(head -n 1 "$PASS_FILE" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
  fi
fi
if [ -z "$KS_PASS" ]; then
  echo "错误：未提供签名密码（环境变量 SHANZAI_KS_PASS 与项目根目录 .shanzai_pass 均为空）" >&2
  exit 1
fi
KEY_PASS="${SHANZAI_KEY_PASS:-$KS_PASS}"
# =====================================================================

SDK=/root/android-sdk
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
DIR="$(cd "$(dirname "$0")" && pwd)"
APP=$DIR/app
OUT=/root/ghdl-build
mkdir -p "$OUT"
cd "$APP"

# ---- 版本号：读 AndroidManifest.xml，强制 versionCode 每次递增 ----
VERSION_CODE=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' AndroidManifest.xml | head -1)
VERSION_NAME=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -1)
[ -n "$VERSION_CODE" ] || { echo "错误：AndroidManifest.xml 中未找到 versionCode" >&2; exit 1; }
LAST_FILE="$DIR/.last_version_code"
if [ -f "$LAST_FILE" ]; then
  LAST_CODE=$(cat "$LAST_FILE" 2>/dev/null | tr -dc '0-9')
  [ -n "$LAST_CODE" ] || LAST_CODE=0   # P3-11：损坏时按 0 处理，避免 -le 报错误导
  if [ "$VERSION_CODE" -le "$LAST_CODE" ]; then
    echo "错误：versionCode 必须递增（上次构建 $LAST_CODE，当前 $VERSION_CODE）。请先改大 app/AndroidManifest.xml 的 android:versionCode。" >&2
    exit 1
  fi
fi

# ---- 固定 keystore 必须已存在，绝不自动生成新密钥 ----
if [ ! -f "$KS_FILE" ]; then
  echo "错误：未找到固定 keystore：$KS_FILE" >&2
  echo "请先放置固定 keystore，勿自动生成（把 shanzai.jks 放入项目目录，或用 SHANZAI_KEYSTORE 指定持久路径）。" >&2
  exit 1
fi

echo "[0/7] 版本 $VERSION_NAME (versionCode $VERSION_CODE)  签名: $KS_FILE (alias=$KS_ALIAS)"

echo "[1/7] 编译资源"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"

echo "[2/7] 链接资源生成基础 APK（同时生成 R.java）"
mkdir -p "$OUT/gen"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest AndroidManifest.xml \
  --java "$OUT/gen" \
  --min-sdk-version 21 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "$OUT/res.zip" --auto-add-overlay

echo "[3/7] 编译 Java（ECJ，兼容 d8）"
rm -rf "$OUT/classes"; mkdir -p "$OUT/classes"
# BUG-037：ecj 编译器 JAR 属于构建供应链，必须校验完整性；摘要取自本机已验证的 3.33.0 产物
ECJ_SHA256="f7686c4960cf70c2ebc5c500a73a8cfc04541b730c18f1c5c21329889b137f45"
if [ ! -f "$OUT/ecj.jar" ]; then
  curl -sSL -o "$OUT/ecj.jar" https://repo1.maven.org/maven2/org/eclipse/jdt/ecj/3.33.0/ecj-3.33.0.jar
fi
ACTUAL_ECJ_SHA=$(sha256sum "$OUT/ecj.jar" | awk '{print $1}')
if [ "$ACTUAL_ECJ_SHA" != "$ECJ_SHA256" ]; then
  echo "错误：ecj.jar 摘要校验失败（$ACTUAL_ECJ_SHA），拒绝使用" >&2
  exit 1
fi
java -jar "$OUT/ecj.jar" -source 1.8 -target 1.8 -bootclasspath "$AJAR" \
  -encoding UTF-8 -nowarn -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
test -f "$OUT/classes/com/qwen/ghdownloader/MainActivity.class"

echo "[4/7] 转换为 DEX"
mkdir -p "$OUT/dex"
cd "$OUT/classes"
"$BT/d8" --release --lib "$AJAR" --min-api 21 --output "$OUT/dex" $(find . -name '*.class')
cd "$APP"

echo "[5/7] 打包 DEX 并对齐"
cd "$OUT/dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
zip -q -j "$OUT/unsigned.apk" classes.dex
cd "$APP"
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/7] 使用固定 keystore 签名（v1 + v2）"
APK_OUT="$DIR/GitHub多线程下载.apk"
SHANZAI_KS_PASS="$KS_PASS" SHANZAI_KEY_PASS="$KEY_PASS" \
"$BT/apksigner" sign \
  --ks "$KS_FILE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass env:SHANZAI_KS_PASS --key-pass env:SHANZAI_KEY_PASS \
  --v1-signing-enabled true --v2-signing-enabled true \
  --min-sdk-version 21 \
  --out "$APK_OUT" "$OUT/aligned.apk"

echo "[7/7] 验证签名并打印证书指纹"
"$BT/apksigner" verify --verbose --print-certs "$APK_OUT" | grep -E "Verifies|Verified using v1|Verified using v2|Signer #1 certificate DN|Signer #1 certificate SHA-256|Signer #1 certificate SHA-1"
echo "$VERSION_CODE" > "$LAST_FILE"
ls -la "$APK_OUT"
echo BUILD_DONE
