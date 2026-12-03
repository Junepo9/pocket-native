# Pocket Native (fork)

Fork of [whovian64/pocket-native](https://github.com/whovian64/pocket-native) with the
Android SDK target lowered from 30/34 to 29 so the app builds and runs on
Android 10 devices (e.g. Huawei/Honor 9s).

See the upstream repository for full documentation, build instructions and
the compatibility list.

Changes in this fork:
- `scripts/android/AndroidManifest.xml`: minSdkVersion/targetSdkVersion 29
- `scripts/android/make_apk.sh`: d8 --min-api 29
- `scripts/android/Containerfile`: ANDROID_API 29, SDK_PLATFORM 29
- `.github/workflows/ci.yml`: aarch64-linux-android29-clang linker
- `engine/core/src/memory/physical.rs`: memfd_create via syscall on Android
  (libc has no wrapper at API 29)
