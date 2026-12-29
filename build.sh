#!/usr/bin/env bash
set -euo pipefail

# Standalone Android SDK + kotlinc build & test script (zero third-party/Maven dependencies)
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$HOME/workspace/tools/android-build/env.sh"

PKG="com.lapoxa.workcountdown"
MIN_SDK=26
TARGET_SDK=35
VERSION_CODE=6
VERSION_NAME="1.5"

ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
KOTLIN_STDLIB="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
ANNOTATIONS_JAR="$KOTLIN_HOME/lib/annotations-13.0.jar"
KEYSTORE="$SCRIPT_DIR/keystore/debug.keystore"
FONT_FILE="$SCRIPT_DIR/app/src/main/res/font/clash_display_medium.otf"
FONTSHARE_ZIP_URL="https://api.fontshare.com/v2/fonts/download/clash-display"

BUILD_DIR="$SCRIPT_DIR/app/build/sdk-build"
RES_DIR="$BUILD_DIR/res"
GEN_DIR="$BUILD_DIR/gen"
CLASSES_DIR="$BUILD_DIR/classes"
TEST_CLASSES_DIR="$BUILD_DIR/test-classes"
DEX_DIR="$BUILD_DIR/dex"
APK_DIR="$BUILD_DIR/apk"
INTERMEDIATES_DIR="$BUILD_DIR/intermediates"

rm -rf "$BUILD_DIR"
mkdir -p "$RES_DIR" "$GEN_DIR" "$CLASSES_DIR" "$TEST_CLASSES_DIR" "$DEX_DIR" "$APK_DIR" "$INTERMEDIATES_DIR"

echo "=== [1/6] Running ShiftCalculator, CalendarCalculator & VersionComparator boundary tests ==="
kotlinc -jvm-target 17 \
  -d "$TEST_CLASSES_DIR" \
  "$SCRIPT_DIR/app/src/main/java/com/lapoxa/workcountdown/ShiftCalculator.kt" \
  "$SCRIPT_DIR/app/src/main/java/com/lapoxa/workcountdown/CalendarCalculator.kt" \
  "$SCRIPT_DIR/app/src/main/java/com/lapoxa/workcountdown/VersionComparator.kt" \
  "$SCRIPT_DIR/app/src/test/java/com/lapoxa/workcountdown/ShiftCalculatorTest.kt" \
  "$SCRIPT_DIR/app/src/test/java/com/lapoxa/workcountdown/CalendarCalculatorTest.kt" \
  "$SCRIPT_DIR/app/src/test/java/com/lapoxa/workcountdown/VersionComparatorTest.kt"

java -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -cp "$TEST_CLASSES_DIR:$KOTLIN_STDLIB" com.lapoxa.workcountdown.ShiftCalculatorTestKt
java -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -cp "$TEST_CLASSES_DIR:$KOTLIN_STDLIB" com.lapoxa.workcountdown.CalendarCalculatorTestKt
java -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -cp "$TEST_CLASSES_DIR:$KOTLIN_STDLIB" com.lapoxa.workcountdown.VersionComparatorTestKt

echo ""
echo "=== [2/6] Preparing font & compiling Android resources (aapt2 compile & link) ==="
if [ ! -s "$FONT_FILE" ]; then
  echo "Font missing at $FONT_FILE — downloading Clash Display Medium from Fontshare..."
  mkdir -p "$(dirname "$FONT_FILE")"
  TMP_FONT_ZIP="$INTERMEDIATES_DIR/clash-display.zip"
  TMP_FONT_OTF="$INTERMEDIATES_DIR/clash_display_medium.otf"
  if ! command -v curl >/dev/null 2>&1; then
    echo "ERROR: curl not found and font binary is missing: $FONT_FILE" >&2
    echo "Please download Clash Display (Medium OTF) from https://www.fontshare.com/fonts/clash-display" >&2
    echo "and place ClashDisplay-Medium.otf at: $FONT_FILE" >&2
    exit 1
  fi
  if ! curl -fsSL --retry 2 --connect-timeout 15 --max-time 60 "$FONTSHARE_ZIP_URL" -o "$TMP_FONT_ZIP"; then
    rm -f "$TMP_FONT_ZIP"
    echo "ERROR: Failed to download Clash Display from $FONTSHARE_ZIP_URL" >&2
    echo "Please manually download Clash Display Medium OTF from https://www.fontshare.com/fonts/clash-display" >&2
    echo "and place it at: $FONT_FILE" >&2
    exit 1
  fi
  if ! python3 - "$TMP_FONT_ZIP" "$TMP_FONT_OTF" <<'PY'
import sys, zipfile
zip_path, out_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(zip_path, "r") as zf:
    match = next((n for n in zf.namelist() if n.endswith("OTF/ClashDisplay-Medium.otf") or n.endswith("/ClashDisplay-Medium.otf")), None)
    if not match:
        raise SystemExit("ClashDisplay-Medium.otf not found in downloaded archive")
    data = zf.read(match)
    if len(data) < 1000 or not (data.startswith(b"OTTO") or data.startswith(b"\x00\x01\x00\x00")):
        raise SystemExit("Extracted font does not have a valid OpenType/TrueType header")
    with open(out_path, "wb") as f:
        f.write(data)
PY
  then
    rm -f "$TMP_FONT_ZIP" "$TMP_FONT_OTF"
    echo "ERROR: Failed to extract valid ClashDisplay-Medium.otf from Fontshare archive." >&2
    echo "Please manually place ClashDisplay-Medium.otf at: $FONT_FILE" >&2
    exit 1
  fi
  mv "$TMP_FONT_OTF" "$FONT_FILE"
  rm -f "$TMP_FONT_ZIP"
  echo "Downloaded Clash Display Medium -> $FONT_FILE ($(wc -c < "$FONT_FILE") bytes)"
else
  echo "Using existing font: $FONT_FILE"
fi
# Inject package attribute into build-time manifest copy (original manifest kept AGP-compatible)
python3 - "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" "$INTERMEDIATES_DIR/AndroidManifest.xml" "$PKG" <<'PY'
import sys
src, dst, pkg = sys.argv[1], sys.argv[2], sys.argv[3]
xml = open(src, "r", encoding="utf-8").read()
if 'package="' not in xml:
    xml = xml.replace("<manifest ", f'<manifest package="{pkg}" ', 1)
open(dst, "w", encoding="utf-8").write(xml)
PY

aapt2 compile --dir "$SCRIPT_DIR/app/src/main/res" -o "$RES_DIR/compiled_res.zip"

aapt2 link \
  -I "$ANDROID_JAR" \
  --manifest "$INTERMEDIATES_DIR/AndroidManifest.xml" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  -0 otf \
  -0 ttf \
  --auto-add-overlay \
  --java "$GEN_DIR" \
  -o "$APK_DIR/resources.apk" \
  "$RES_DIR/compiled_res.zip"

echo "=== [3/6] Compiling R.java (javac) & Kotlin sources (kotlinc) ==="
javac -source 17 -target 17 \
  -cp "$ANDROID_JAR" \
  -d "$CLASSES_DIR" \
  "$GEN_DIR/com/lapoxa/workcountdown/R.java"

kotlinc -jvm-target 17 \
  -cp "$ANDROID_JAR:$CLASSES_DIR" \
  -d "$CLASSES_DIR" \
  "$SCRIPT_DIR"/app/src/main/java/com/lapoxa/workcountdown/*.kt

echo "=== [4/6] Dexing bytecode + kotlin-stdlib (d8) ==="
mapfile -t CLASS_FILES < <(find "$CLASSES_DIR" -name '*.class' | sort)
D8_INPUTS=("${CLASS_FILES[@]}" "$KOTLIN_STDLIB")
if [ -f "$ANNOTATIONS_JAR" ]; then
  D8_INPUTS+=("$ANNOTATIONS_JAR")
fi

d8 --release \
  --min-api "$MIN_SDK" \
  --lib "$ANDROID_JAR" \
  --output "$DEX_DIR" \
  "${D8_INPUTS[@]}"

ls -lh "$DEX_DIR"/classes*.dex

echo "=== [5/6] Packaging, zipaligning, and signing APK ==="
cp "$APK_DIR/resources.apk" "$APK_DIR/unaligned.apk"
python3 - "$APK_DIR/unaligned.apk" "$DEX_DIR" <<'PY'
import glob, os, sys, zipfile
apk_path, dex_dir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_STORED) as zf:
    for dex in sorted(glob.glob(os.path.join(dex_dir, "classes*.dex"))):
        zf.write(dex, arcname=os.path.basename(dex))
PY

zipalign -p -f 4 "$APK_DIR/unaligned.apk" "$APK_DIR/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android \
    -alias androiddebugkey \
    -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

FINAL_APK="$APK_DIR/work-countdown.apk"
apksigner sign \
  --ks "$KEYSTORE" \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$FINAL_APK" \
  "$APK_DIR/aligned.apk"

echo "=== [6/6] Verifying APK ==="
zipalign -c 4 "$FINAL_APK" && echo "zipalign -c 4: OK"
apksigner verify --verbose --print-certs "$FINAL_APK"
echo "--- aapt2 dump badging ---"
aapt2 dump badging "$FINAL_APK"
echo "--- aapt2 dump permissions ---"
aapt2 dump permissions "$FINAL_APK"
echo "--- APK size ---"
ls -lh "$FINAL_APK"
