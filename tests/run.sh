#!/usr/bin/env bash
# NOTE: org.json here is the android.jar JVM stub (throws); JSON
# roundtrip tests use pure JsonTree instead. No real org.json jar
# exists in the SDK/toolchain and there is no ~/.gradle cache.
set -euo pipefail
cd "$(dirname "$0")/.."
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
export JAVA_HOME
PATH="$JAVA_HOME/bin:$PATH"
export PATH
AJ="$SDK/platforms/android-35/android.jar"
[ -f "$AJ" ] || AJ="$(ls "$SDK"/platforms/*/android.jar | sort -V | tail -1)"
CP="$AJ:libs/jars/shizuku-api.jar:libs/jars/shizuku-provider.jar:libs/jars/shizuku-aidl.jar:libs/jars/shizuku-shared.jar"
rm -rf /tmp/moi-test-classes && mkdir -p /tmp/moi-test-classes /tmp/moi-test-gen
# Generate R (v1.9.7 notification layout) exactly like build.sh.
BT="$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)"; BT="${BT%/}"
"$BT/aapt2" compile --dir app/src/main/res -o /tmp/moi-test-res.zip
"$BT/aapt2" link -o /tmp/moi-test-unsigned.apk -I "$AJ" \
  --manifest app/src/main/AndroidManifest.xml \
  --java /tmp/moi-test-gen /tmp/moi-test-res.zip
find app/src/main/java /tmp/moi-test-gen -name '*.java' > /tmp/moi-sources.txt
echo tests/DebugTests.java >> /tmp/moi-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -classpath "$CP" -d /tmp/moi-test-classes @/tmp/moi-sources.txt
java -cp "/tmp/moi-test-classes:$CP" com.modern.overlayinfo.newui.DebugTests
