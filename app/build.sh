#!/usr/bin/env bash
# Manual build: aapt2 + javac + d8 + zipalign + apksigner. No Gradle, no dependencies.
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(pwd)"
SDK="$ROOT/tools/sdk"
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
if [ -x "$ROOT/tools/jdk/bin/java" ]; then
  export JAVA_HOME="$ROOT/tools/jdk"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

# --- Android SDK pieces (downloaded once) ---
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  mkdir -p "$SDK/cmdline-tools"
  if [ ! -f "$ROOT/tools/cmdline-tools.zip" ]; then
    curl -L --fail -o "$ROOT/tools/cmdline-tools.zip" \
      https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  fi
  rm -rf "$ROOT/tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  (cd "$ROOT/tools" && unzip -q cmdline-tools.zip)
  mv "$ROOT/tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [ ! -f "$SDK/platforms/android-34/android.jar" ] || [ ! -x "$SDK/build-tools/34.0.0/aapt2" ]; then
  yes | "$SDKMANAGER" --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
  "$SDKMANAGER" --sdk_root="$SDK" "platforms;android-34" "build-tools;34.0.0"
fi

BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
BUILD="$ROOT/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "== aapt2 compile/link =="
"$BT/aapt2" compile --dir res -o "$BUILD/res.zip"
"$BT/aapt2" link -o "$BUILD/app-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java "$BUILD/gen" \
  "$BUILD/res.zip"

echo "== javac =="
find src "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "== d8 =="
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name '*.class')

echo "== package =="
cp "$BUILD/app-unsigned.apk" "$BUILD/app-with-dex.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/app-with-dex.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/app-with-dex.apk" "$BUILD/app-aligned.apk"

echo "== sign =="
# Signing keystore is NOT in this repo. Point FG_KEYSTORE at your own
# keystore and set FG_KS_PASS to its password; if the file does not exist
# a fresh one is generated with that password (your APK then cannot
# upgrade over the official release build, which uses the author's key).
KEYSTORE="${FG_KEYSTORE:-$ROOT/familyguard-release.keystore}"
: "${FG_KS_PASS:?set FG_KS_PASS to your keystore password}"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -alias familyguard \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$FG_KS_PASS" -keypass "$FG_KS_PASS" \
    -dname "CN=FamilyGuard, O=FamilyGuard"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias familyguard \
  --ks-pass "pass:$FG_KS_PASS" --key-pass "pass:$FG_KS_PASS" \
  --out "$ROOT/FamilyGuard.apk" "$BUILD/app-aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --verbose "$ROOT/FamilyGuard.apk"
"$BT/aapt" dump badging "$ROOT/FamilyGuard.apk" | head -5
ls -lh "$ROOT/FamilyGuard.apk"
