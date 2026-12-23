#!/usr/bin/env bash
# Downloads and compiles Skia for Android (raster backend only).
#
#   SKIA_DIR=/path/without/spaces/skia android/build-skia.sh [x64|arm64 ...]
#
# The path of SKIA_DIR cannot contain spaces.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ -z "${ANDROID_HOME:-}" ]; then
  for d in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    [ -d "$d" ] && ANDROID_HOME="$d"
  done
fi
: "${ANDROID_HOME:?Android SDK not found}"
: "${SKIA_DIR:?Set SKIA_DIR}"
case "$SKIA_DIR" in *" "*) echo "SKIA_DIR cannot contain spaces"; exit 1 ;; esac
NDK="${ANDROID_NDK:-$ANDROID_HOME/ndk/27.0.12077973}"
NINJA="$ANDROID_HOME/cmake/3.22.1/bin/ninja"
ARCHS=("$@")
[ ${#ARCHS[@]} -eq 0 ] && ARCHS=(arm64)

if [ ! -d "$SKIA_DIR" ]; then
  git clone --depth 1 -b "$(cat "$ROOT/laf/misc/skia-tag.txt")" \
    https://github.com/aseprite/skia.git "$SKIA_DIR"
fi
cd "$SKIA_DIR"
[ -x bin/gn ] || python3 bin/fetch-gn

# Only the dependencies that we need (tools/git-sync-deps downloads several GBs)
for dep in brotli egl-registry expat freetype harfbuzz icu libjpeg-turbo libpng libwebp \
           opengl-registry wuffs zlib; do
  dir="third_party/externals/$dep"
  [ -d "$dir/.git" ] && continue
  spec="$(sed -n "s|.*\"$dir\" *: *\"\(.*\)\",.*|\1|p" DEPS)"
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" fetch -q --depth 1 "${spec%@*}" "${spec##*@}"
  git -C "$dir" checkout -q FETCH_HEAD
done

for arch in "${ARCHS[@]}"; do
  bin/gn gen "out/Android-$arch" --args="
    target_cpu=\"$arch\"
    ndk=\"$NDK\"
    ndk_api=26
    is_debug=false
    is_official_build=true
    skia_use_system_expat=false
    skia_use_system_icu=false
    skia_use_system_libjpeg_turbo=false
    skia_use_system_libpng=false
    skia_use_system_libwebp=false
    skia_use_system_zlib=false
    skia_use_system_freetype2=false
    skia_use_system_harfbuzz=false
    skia_use_freetype=true
    skia_use_harfbuzz=true
    skia_enable_skunicode=true
    skia_enable_skshaper=true
    skia_enable_pdf=false
    skia_enable_skottie=false
    skia_enable_svg=false
    skia_enable_ganesh=false
    skia_enable_graphite=false
    skia_use_vulkan=false
    skia_use_gl=false
    skia_use_dng_sdk=false
    skia_use_piex=false
    skia_use_perfetto=false
    skia_enable_tools=false
    skia_enable_fontmgr_android=true
    extra_cflags_cc=[\"-frtti\"]"
  "$NINJA" -C "out/Android-$arch" skia skshaper skunicode
done
