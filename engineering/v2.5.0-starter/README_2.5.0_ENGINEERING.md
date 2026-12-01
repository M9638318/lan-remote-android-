# LAN Touchpad 2.5.0 engineering starter package

This is an Android-first implementation starter built against the current 2.4.0 `v2-development` code layout. It is **not** a drop-in replacement APK/EXE and must not be extracted over the existing repository as though the features were fully integrated.

## Contents

- `android/app/src/main/java/com/example/lantouchpad/`: five Android-side foundation classes.
- `windows/`: durable resume store, H.264 encoder probing, PMv2 physical display geometry, v3 touch-frame validation and native touch-injection bridge.
- `windows/native/`: CMake project and optional C++ DLL source using the Windows pointer touch injection APIs.
- `tests/`: 16 Python unit tests covering Android/Windows message-contract parity, resumable file storage, touch protocol validation/coordinate mapping and encoder selection/command construction.
- `docs/`: complete phased plan, v3 protocol proposal, integration map and cross-platform regression checklist.

## Baseline

Repository: `M9638318/lan-remote-android-`
Branch snapshot: `v2-development`
Observed version: Android `2.4.0`
Active Android project: `android/` (not the legacy root `app/` directory)

## Current verification

Python tests: 16 passed locally on the package contents.
Python syntax compilation: passed locally with `python -m py_compile windows/*.py tests/*.py`.
Kotlin syntax compilation: passed against local minimal Android API stubs; `AdaptiveViewport` runtime breakpoint checks passed. This does not replace a real Android Gradle/SDK build.
Kotlin/Android Gradle build: not run in this environment; an Android SDK/Gradle build on Windows or GitHub Actions is required.
Native C++ DLL: not built in this environment; it requires Windows + MSVC C++ Build Tools + CMake.
Real MediaCodec / FFmpeg hardware encoder: not tested against the user's actual Android device or Windows GPU.

## Validate the package

From this directory:

```powershell
python -m py_compile windows\*.py tests\*.py
python -m unittest discover -s tests -v
bash verification/verify_kotlin_syntax.sh
```

Build the optional native touch DLL on Windows with Visual Studio C++ Build Tools installed:

```powershell
cd windows\native
build_native_touch.bat
```

Do not advertise `touch_injection` until the DLL builds, loads and passes an actual Windows multi-touch test. Do not advertise H.264 until the selected encoder produces valid Annex-B access units and Android MediaCodec decodes them on the actual device.

## What is still required before 2.5.0 is complete

The new modules have not yet been wired into `MainActivity`, `WebSocketManager`, `ScreenView`, `server.py`, `gui.py`, `build_exe.bat`, the GitHub Actions workflow or the app's XML layouts. The next integration pass must make those changes in this order: Android wiring + Android build; Windows wiring + native/EXE build; protocol comparison; interaction conflict tests; display-size/font-scale test matrix. See `docs/ANDROID-FIRST-INTEGRATION-MAP.md`.
