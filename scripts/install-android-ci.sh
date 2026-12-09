#!/usr/bin/env bash
set -euo pipefail
: "${RUNNER_TEMP:?Needs a CI runner scratch area}"
sdk="$RUNNER_TEMP/readforge-android-sdk"
work="$RUNNER_TEMP/readforge-sdk-staging"
mkdir -p "$sdk/platforms" "$sdk/build-tools" "$sdk/ndk" "$sdk/cmake" "$work"
pull() {
  local archive="$1" sha="$2" dir="$work/$3"
  mkdir -p "$dir"
  curl -fsSL --retry 3 --max-time 360 "https://dl.google.com/android/repository/$archive" -o "$dir/payload.zip"
  printf '%s  %s\n' "$sha" "$dir/payload.zip" | sha1sum -c -
  unzip -q "$dir/payload.zip" -d "$dir"
  rm "$dir/payload.zip"
}
pull platform-35_r02.zip 0bb560a90a7a2cbd0dd8348224d518b638fe7949 platform
mv "$(dirname "$(find "$work/platform" -name android.jar -print -quit)")" "$sdk/platforms/android-35"
pull build-tools_r34-linux.zip d6d58e0c6925a9e4d9a541e84cd1f405c2f9d2a9 buildtools34
mv "$(dirname "$(find "$work/buildtools34" -name aapt -print -quit)")" "$sdk/build-tools/34.0.0"
pull build-tools_r35_linux.zip 2cfaa0bbb2336e9ec18ed3ecea84fa2e2af607bc buildtools
mv "$(dirname "$(find "$work/buildtools" -name aapt -print -quit)")" "$sdk/build-tools/35.0.0"
pull platform-tools_r37.0.4-linux.zip ea47cb02c83c6194957d618fe62c3d68bccd7f38 platformtools
mv "$work/platformtools/platform-tools" "$sdk/platform-tools"
pull android-ndk-r27-linux.zip 5e5cd517bdb98d7e0faf2c494a3041291e71bdcc ndk
mv "$work/ndk/android-ndk-r27" "$sdk/ndk/27.0.12077973"
pull cmake-3.22.1-linux.zip fd0a48b4a758310df8c7aa51f59840ed48fe7ed8 cmake
mv "$work/cmake" "$sdk/cmake/3.22.1"
test -x "$sdk/cmake/3.22.1/bin/cmake"
test -f "$sdk/platforms/android-35/android.jar"
test -x "$sdk/build-tools/35.0.0/apksigner"
test -x "$sdk/ndk/27.0.12077973/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\n' "$sdk" "$sdk" >> "$GITHUB_ENV"
printf '%s\n' "$sdk/platform-tools" >> "$GITHUB_PATH"
