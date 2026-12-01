# Android-first integration map

This package contains source modules for the 2.5.0 first engineering pass. They are deliberately placed beside the active Android source tree and under the Windows package. They do **not** replace the existing application files yet.

## Android files in this package

| File | Purpose | Existing file to integrate into | Not yet done |
|---|---|---|---|
| `TouchFrameProtocol.kt` | Translate MotionEvent pointer IDs into a v3 JSON touch frame | `MainActivity.kt`, `WebSocketManager.kt` | Not wired to screen touch listener; UI still uses existing direct-touch handler |
| `AdaptiveViewport.kt` | Window width class and correct FIT/FILL/STRETCH input mapping | `MainActivity.kt`, `ScreenView.kt` | Existing layouts still need compact/medium/expanded reflow and tests |
| `GamepadProfileStore.kt` | Persistent normalized layouts and mapping profiles | gamepad panel and settings UI | Drag/resize editor and import/export screen not wired |
| `ResumableTransferLedger.kt` | Durable receive-side .part, chunk hash, missing ranges, whole-file validation | `WebSocketManager.kt`, `MainActivity.kt` | Upload staging, v3 wire messages and SAF final copy not wired |
| `H264SurfaceDecoder.kt` | MediaCodec AVC decoder to a caller-owned Surface | `ScreenView.kt`, `WebSocketManager.kt` | Surface/SurfaceView, access-unit parser and JPEG/H.264 negotiation not wired |

## Windows files in this package

| File | Purpose | Existing file to integrate into | Not yet done |
|---|---|---|---|
| `protocol_v3.py` | Validate multi-touch JSON and map monitor-local coords | `server.py` | No `touch_frame` / `touch_cancel` dispatch yet |
| `touch_injector.py` + `native/touch_injector.cpp` | Native InjectTouchInput wrapper | `server.py`, `build_exe.bat`, CI | Native DLL not compiled here or bundled; not invoked from server |
| `display_geometry.py` + `app.manifest` | PMv2 and physical monitor bounds | `server.py`, GUI boot path, PyInstaller | Must be called before any HWND; existing `mss` monitor snapshot still needs integration |
| `video_capabilities.py` | FFmpeg encoder probing and low-latency command builder | `server.py` capture pipeline | No FFmpeg binary bundled, no frame pump/AU parser yet |
| `resume_store.py` | Durable Windows-side chunk ledger | `server.py` file handlers | Existing v2 sequential file messages still active until v3 integration |

## Critical integration order

1. Add protocol-v3 validators and unit tests first.
2. Wire Android touch frame capture; temporarily keep server capability disabled.
3. Build and test native injection DLL on Windows; only then advertise `touch_injection`.
4. Integrate display geometry before touching the capture/input coordinate pipelines.
5. Integrate Windows resume store, then Android receive ledger, then sender window/ACK logic; do not mix v2 `file_id` (32-bit) and v3 UUID transfer IDs.
6. Integrate H.264 on Windows after capability probe, then Android decoder + Surface. Keep JPEG fallback active until both sides pass loopback testing.
7. Wire gamepad profile editor UI after profile storage is tested; logical gamepad event names stay unchanged.
8. Run the cross-platform checklist and device test matrix before incrementing release metadata to 2.5.0.

## Safety switches

The server must advertise only capabilities whose implementation is both present and healthy. A DLL load failure must not crash server startup. An FFmpeg encoder probe failure must select JPEG. A MediaCodec error must release the decoder and request JPEG or a new IDR. A file-resume manifest corruption must fail the transfer visibly, not silently mark it complete.
