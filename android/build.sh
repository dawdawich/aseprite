#!/usr/bin/env bash
# Builds Aseprite for Android without Gradle.
#
#   android/build.sh [x86_64|arm64-v8a ...]    (default: arm64-v8a)
#
# Environment variables:
#   ANDROID_HOME   Android SDK (default: ~/Library/Android/sdk or ~/Android/Sdk)
#   SKIA_DIR       Skia compiled with android/build-skia.sh
#   GEN_EXE        "gen" utility compiled for the host (see android/README.md)
#   BUILD_DIR      Output directory (default: build-android)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ -z "${ANDROID_HOME:-}" ]; then
  for d in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    [ -d "$d" ] && ANDROID_HOME="$d"
  done
fi
: "${ANDROID_HOME:?Android SDK not found}"
: "${SKIA_DIR:?Set SKIA_DIR}"
: "${GEN_EXE:?Set GEN_EXE}"
BUILD_DIR="${BUILD_DIR:-$ROOT/build-android}"
NDK="${ANDROID_NDK:-$ANDROID_HOME/ndk/27.0.12077973}"
TOOLS="$ANDROID_HOME/build-tools/${BUILD_TOOLS_VERSION:-35.0.0}"
PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
CMAKE_BIN="$ANDROID_HOME/cmake/3.22.1/bin"
ABIS=("$@")
[ ${#ABIS[@]} -eq 0 ] && ABIS=(arm64-v8a)

"$ROOT/android/apply-patches.sh"

APK_DIR="$BUILD_DIR/apk"
rm -rf "$APK_DIR"
mkdir -p "$APK_DIR/lib" "$APK_DIR/classes" "$APK_DIR/assets"

for ABI in "${ABIS[@]}"; do
  case "$ABI" in
    arm64-v8a) SKIA_ARCH=arm64 ;;
    x86_64)    SKIA_ARCH=x64 ;;
    *) echo "Unsupported ABI: $ABI"; exit 1 ;;
  esac
  "$CMAKE_BIN/cmake" -S "$ROOT" -B "$BUILD_DIR/$ABI" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$CMAKE_BIN/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM=android-26 \
    -DANDROID_STL=c++_static \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=BOTH \
    -DCMAKE_BUILD_TYPE=RelWithDebInfo \
    -DLAF_BACKEND=skia \
    -DLAF_WITH_EXAMPLES=OFF \
    -DSKIA_DIR="$SKIA_DIR" \
    -DSKIA_LIBRARY_DIR="$SKIA_DIR/out/Android-$SKIA_ARCH" \
    -DGEN_EXE="$GEN_EXE" \
    -DENABLE_NEWS=OFF \
    -DENABLE_UPDATER=OFF
  "$CMAKE_BIN/ninja" -C "$BUILD_DIR/$ABI" aseprite

  mkdir -p "$APK_DIR/lib/$ABI"
  "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded \
    -o "$APK_DIR/lib/$ABI/libaseprite.so" "$BUILD_DIR/$ABI/lib/libaseprite.so"
done

cp -R "$BUILD_DIR/${ABIS[0]}/bin/data" "$APK_DIR/assets/data"

javac -nowarn --release 11 -classpath "$PLATFORM" -d "$APK_DIR/classes" \
  "$ROOT"/android/java/laf/android/*.java
(cd "$APK_DIR" && "$TOOLS/d8" --release --min-api 26 --lib "$PLATFORM" --output . \
  $(find classes -name '*.class'))

"$TOOLS/aapt2" compile --dir "$ROOT/android/res" -o "$APK_DIR/res.zip"
"$TOOLS/aapt2" link -o "$APK_DIR/unaligned.apk" -I "$PLATFORM" \
  --manifest "$ROOT/android/AndroidManifest.xml" -A "$APK_DIR/assets" "$APK_DIR/res.zip"
(cd "$APK_DIR" && zip -qr unaligned.apk classes.dex lib)
"$TOOLS/zipalign" -f -P 16 4 "$APK_DIR/unaligned.apk" "$APK_DIR/aligned.apk"

KEYSTORE="$HOME/.android/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
    -keyalg RSA -keysize 2048 -validity 10000
fi
"$TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
  --out "$BUILD_DIR/aseprite.apk" "$APK_DIR/aligned.apk"
echo "APK: $BUILD_DIR/aseprite.apk"
