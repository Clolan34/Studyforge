#!/usr/bin/env bash
set -euo pipefail
edition="${1:-4}"
case "$edition" in 1|2|3|4) ;; *) echo 'Choose edition 1, 2, 3, or 4.'; exit 2;; esac
version="$edition.0.0"
number="$((edition * 100))"
abis="${READFORGE_ABIS:-android-arm,android-arm64,android-x64}"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
tools="$ANDROID_HOME/build-tools/35.0.0"
out="${READFORGE_OUT:-out}"
mkdir -p "$out"
qa_dir="${READFORGE_QA_KEY_DIR:-$out/.qa}"
mkdir -p "$qa_dir"; chmod 700 "$qa_dir"
key="$qa_dir/readforge-test.jks"
if [ ! -s "$key" ]; then
  umask 077
  keytool -genkeypair -noprompt -storetype JKS -keystore "$key" -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname 'CN=ReadForge QA,O=Development Test Build,C=US'
fi
flutter build apk --release --no-pub --build-name "$version" --build-number "$number" \
  --dart-define="READFORGE_EDITION=$edition" --target-platform "$abis"
apk="$out/ReadForge-AI-$version-QA.apk"
"$tools/zipalign" -f -P 16 4 build/app/outputs/flutter-apk/app-release.apk "$qa_dir/aligned.apk"
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out "$apk" "$qa_dir/aligned.apk"
rm -f "$qa_dir/aligned.apk" "$apk.idsig"
"$tools/apksigner" verify --verbose "$apk"
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt" dump badging "$apk" > "$out/ReadForge-AI-$version-apk.txt"
grep -q "^package: name='com.readforge.app' versionCode='$number' versionName='$version'" "$out/ReadForge-AI-$version-apk.txt"
grep -q "^sdkVersion:'26'" "$out/ReadForge-AI-$version-apk.txt"
if [ "${READFORGE_INCLUDE_BUNDLE:-0}" = "1" ]; then
  flutter build appbundle --release --no-pub --build-name "$version" --build-number "$number" \
    --dart-define="READFORGE_EDITION=$edition" --target-platform "$abis"
  cp build/app/outputs/bundle/release/app-release.aab "$out/ReadForge-AI-$version-Unsigned.aab"
fi
