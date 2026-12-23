# Aseprite for Android (experimental)

Port of the full desktop UI. `laf/os/android` implements the window, input and
event queue; `android/java` contains the activity that hosts it.

The changes for the `laf` and `laf/clip` submodules are in `android/patches`.
`android/build.sh` applies them automatically (see `android/apply-patches.sh`).

> The Aseprite EULA allows compiling and modifying the source code only for
> your own personal purpose or to propose a contribution. Do **not** distribute
> the generated APK.

## Requirements

* Android SDK with build-tools 35.0.0, platform 35, NDK 27.0.12077973 and
  CMake 3.22.1
* JDK 11 or newer

## Build

```bash
export SKIA_DIR=$HOME/deps/skia-android   # without spaces
export GEN_EXE=$PWD/build-host/bin/gen
CMAKE=$HOME/Library/Android/sdk/cmake/3.22.1/bin

git submodule update --init --recursive

# 1. Skia (only once)
android/build-skia.sh arm64            # add x64 for the emulator

# 2. Code generator for this computer (only once)
$CMAKE/cmake -S . -B build-host -G Ninja -DCMAKE_MAKE_PROGRAM=$CMAKE/ninja \
  -DCMAKE_BUILD_TYPE=Release -DLAF_BACKEND=none -DLAF_WITH_EXAMPLES=OFF \
  -DENABLE_NEWS=OFF -DENABLE_UPDATER=OFF -DENABLE_SCRIPTING=OFF -DENABLE_WEBP=OFF
$CMAKE/ninja -C build-host gen

# 3. APK
android/build.sh arm64-v8a             # x86_64 for the emulator
adb install -r build-android/aseprite.apk
```

## Touch input

| Gesture                       | Action             |
|-------------------------------|--------------------|
| One finger / stylus           | Left mouse button  |
| Two fingers                   | Pan and zoom       |
| Two-finger tap, stylus button | Right mouse button |
| Three-finger tap              | Undo (Ctrl+Z)      |
| Back                          | Esc                |

Hardware keyboards and mice work as on desktop.

## Files

Documents are stored in `Android/media/local.aseprite`, which doesn't need any
storage permission. Images opened from other apps are copied to that folder.

To browse other folders (e.g. `/storage/emulated/0/Download`) the app asks for
"All files access" on startup. If it was rejected, it can be enabled later in
the system settings (Special app access > All files access).

## Known limitations

* Rendering is done by CPU (Skia raster backend).
* The clipboard is internal, it isn't shared with other apps.
* No network features (news, updates), links aren't opened in the browser.
