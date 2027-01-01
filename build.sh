#!/usr/bin/env bash
# Manual lightweight Android build: aapt2 + javac + d8 + zipalign + apksigner.
#
# Signing (Phase 3): set MOI_KEYSTORE / MOI_KS_PASS / MOI_KEY_ALIAS /
# MOI_KEY_PASS in the environment for a private release keystore.
# Local default: ~/workspace/private-signing/modern-overlay-info/
# debug.keystore when it exists (same certificate as every shipped
# build, so installs update in place), else the legacy in-tree
# ./debug.keystore for local builds only. Never share the keystore:
# whoever holds it can sign same-certificate updates.
set -euo pipefail
cd "$(dirname "$0")"
VERSION_CODE=27
VERSION_NAME=1.1.25-beta
TC="$HOME/workspace/toolchain"
# Toolchain first; else existing JAVA_HOME/ANDROID_HOME; else common SDKs.
if [ -x "$TC/jdk-17.0.21.1+2/bin/javac" ]; then
  JAVA_HOME="$TC/jdk-17.0.21.1+2"
elif [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  JAVA_HOME="$(dirname "$(dirname "$(command -v javac)")")"
fi
SDK=""
for cand in "$TC/android-sdk" "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" \
    "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" /opt/android-sdk; do
  if [ -n "$cand" ] && [ -d "$cand/platforms" ]; then SDK="$cand"; break; fi
done
[ -n "$SDK" ] || { echo "Android SDK not found (set ANDROID_HOME)"; exit 1; }
BT="$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)"
BT="${BT%/}"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
[ -f "$ANDROID_JAR" ] || ANDROID_JAR="$(ls "$SDK"/platforms/*/android.jar | sort -V | tail -1)"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

rm -rf build && mkdir -p build/classes build/gen
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java build/gen \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --min-sdk-version 26 --target-sdk-version 35 \
  build/res.zip
find app/src/main/java build/gen -name '*.java' > build/sources.txt
CP="$ANDROID_JAR:libs/jars/shizuku-api.jar:libs/jars/shizuku-provider.jar:libs/jars/shizuku-aidl.jar:libs/jars/shizuku-shared.jar"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$CP" -d build/classes @build/sources.txt
# Phase 6: R8 is OPTIONAL (MOI_R8=1). r8.jar ships in SDK
# cmdline-tools; keep rules in proguard-rules.pro (no obfuscation,
# app + Shizuku classes kept). Default stays the proven d8 path
# until an R8 build is device-proven; if R8/jar is missing the
# MOI_R8=1 build fails loudly instead of silently shipping d8.
if [ "${MOI_R8:-0}" = "1" ]; then
  R8_JAR=""
  for cand in "$SDK/cmdline-tools/latest/lib/r8.jar" \
      "$SDK"/cmdline-tools/*/lib/r8.jar; do
    [ -f "$cand" ] && { R8_JAR="$cand"; break; }
  done
  [ -n "$R8_JAR" ] || { echo "MOI_R8=1 but r8.jar not found in SDK"; exit 1; }
  echo "R8 shrink (opt-in): $R8_JAR"
  (cd build/classes && zip -qr ../app-classes.jar .)
  mkdir -p build/r8
  "$JAVA_HOME/bin/java" -cp "$R8_JAR" com.android.tools.r8.R8 \
    --release --lib "$ANDROID_JAR" \
    --pg-conf proguard-rules.pro --output build/r8 \
    build/app-classes.jar \
    libs/jars/shizuku-api.jar libs/jars/shizuku-provider.jar \
    libs/jars/shizuku-aidl.jar libs/jars/shizuku-shared.jar
  cp build/r8/classes.dex build/classes.dex
else
  "$BT/d8" --lib "$ANDROID_JAR" --output build \
    $(find build/classes -name '*.class') \
    libs/jars/shizuku-api.jar libs/jars/shizuku-provider.jar \
    libs/jars/shizuku-aidl.jar libs/jars/shizuku-shared.jar
fi
cd build && zip -q unsigned.apk classes.dex && cd ..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
PRIVATE_KS="$HOME/workspace/private-signing/modern-overlay-info/debug.keystore"
MOI_KEYSTORE="${MOI_KEYSTORE:-}"
if [ -z "$MOI_KEYSTORE" ]; then
  if [ -f "$PRIVATE_KS" ]; then MOI_KEYSTORE="$PRIVATE_KS";
  else MOI_KEYSTORE="debug.keystore"; fi
fi
MOI_KEY_ALIAS="${MOI_KEY_ALIAS:-androiddebugkey}"
MOI_KS_PASS="${MOI_KS_PASS:-android}"
MOI_KEY_PASS="${MOI_KEY_PASS:-$MOI_KS_PASS}"
[ -f "$MOI_KEYSTORE" ] || { echo "Keystore not found: $MOI_KEYSTORE (set MOI_KEYSTORE)"; exit 1; }
echo "Signing with keystore: $MOI_KEYSTORE (alias $MOI_KEY_ALIAS)"
"$BT/apksigner" sign --ks "$MOI_KEYSTORE" --ks-key-alias "$MOI_KEY_ALIAS" \
  --ks-pass "pass:$MOI_KS_PASS" --key-pass "pass:$MOI_KEY_PASS" \
  --out "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" build/aligned.apk
cp "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" ModernOverlayInfo-beta-new-ui.apk
cp "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" ModernOverlayInfo-new-ui.apk
"$BT/apksigner" verify --verbose "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" | head -5 || true
"$BT/aapt2" dump badging "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" | head -3 || true
ls -lh "ModernOverlayInfo-v${VERSION_NAME}-new-ui.apk" ModernOverlayInfo-beta-new-ui.apk ModernOverlayInfo-new-ui.apk
