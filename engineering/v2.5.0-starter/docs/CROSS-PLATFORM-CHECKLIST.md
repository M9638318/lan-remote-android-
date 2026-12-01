# LAN Touchpad 2.5.0 — paired code and UI verification checklist

## Message-contract checks

| Feature | Android sends/receives | Windows sends/receives | Invariant |
|---|---|---|---|
| Multi-touch | `touch_frame`, `touch_cancel` | validate, map physical coordinates, call native DLL | stable pointer ID; full contact set; release on cancel/disconnect |
| H.264 | `video_config`, binary `0x03` AU | negotiate encoder, emit SPS/PPS + complete AU | same stream ID, dimensions, keyframe, timestamp; JPEG fallback |
| File resume | `file_resume_offer/query/state`, `file_chunk_ack`, `file_resume_complete`, binary `0x04` | same messages and chunk digest semantics | identical UUID bytes, chunk size, SHA-256 algorithm and inclusive range endpoints |
| Gamepad profile | local JSON; sends canonical XUSB logical names | maps canonical names to vgamepad | no screen pixel positions on wire; release held state before profile switch |
| Display geometry | `monitor_geometry`; maps view-local to normalized | reports physical monitor bounds/DPI | physical pixels only at Windows injection boundary; negative origins retained |

## Input-state conflict matrix

- Switching relative touchpad / direct pointer / multitouch / gamepad sends `state_reset` before the new mode starts.
- Activity pause, touch `ACTION_CANCEL`, socket close, monitor switch and reconnect each clear all active pointer IDs.
- An UP frame is injected before the Android pointer ID is removed from local active state.
- Duplicate sequence numbers are ignored; stale sequence numbers must not resurrect old contacts.
- The Windows touch injector has a single serialized owner; no concurrent `InjectTouchInput` calls from screen, mouse or gamepad worker threads.
- A touch injection failure disables only multitouch for that session and reports capability/error; it must not stop WebSocket, JPEG display or mouse input.

## Video-state conflict matrix

- Exactly one video transport is active per session: `jpeg` or `h264_annexb`.
- `video_config` must arrive before the first `0x03` frame. Unknown stream IDs are dropped.
- Decoder reset/size change requires new SPS/PPS and an IDR before dependent P/B frames are rendered.
- When H.264 is unavailable or broken, server and client renegotiate or switch to JPEG; no attempt to parse H.264 bytes as JPEG.
- Video frame queues are bounded; a slow decoder drops stale frames rather than queuing seconds of video.
- Encoder and decoder callbacks never update Android Views or Tk widgets directly from worker threads.

## File-state conflict matrix

- Only one owner writes a given transfer ID's `.part` file at a time.
- Chunk index is zero-based; `missing_ranges` endpoints are inclusive on both ends.
- Chunk ACK means durable file write + durable manifest update, not merely socket receive.
- Duplicate chunks are accepted only when their chunk digest matches the saved digest.
- A full-file hash failure never produces a final filename or a 100% success status.
- On reconnect, use the same transfer UUID and immutable `(name,size,full_hash,chunk_size)` metadata. Any mismatch requires a new transfer ID.
- A canceled transfer deletes both `.part` and manifest; a disconnected transfer preserves both.

## Display and responsive-layout test matrix

| Class | Representative viewport | Orientation | Font scale | Expected behavior |
|---|---:|---|---:|---|
| Small phone | 320×568 dp | portrait | 1.0 / 1.5 / 2.0 | vertical scroll; labels wrap; no horizontal clipping |
| Typical phone | 393×873 dp | portrait | 1.0 / 1.3 / 2.0 | screen preview and primary controls visible; input remains reachable |
| Phone landscape | 873×393 dp | landscape | 1.0 / 1.5 | bounded control panel scroll; preview keeps usable minimum width |
| 7–8 inch tablet | 600–839 dp width | both | 1.0 / 1.5 / 2.0 | medium split layout; no hard-coded 350dp panel overflow |
| Large tablet | >=840 dp width | both | 1.0 / 1.5 / 2.0 | expanded workspace; screen + controls side by side |
| Desktop window | 1200+ dp | resizable | 1.0 / 1.5 | reflow on resize and multi-window changes |

Also test IME open/closed, display cutouts, system bars, 3-button navigation, gesture navigation, multi-window, split screen, very short landscape windows, font fallback and long Chinese/English labels.

## Windows display matrix

- One 1920×1080 monitor at 100%.
- One 2560×1440 monitor at 150%.
- Two monitors side-by-side with secondary at negative X origin.
- Two monitors vertically stacked with negative Y origin.
- Mixed 100% / 125% / 150% DPI.
- Monitor hot-plug while connected.
- Remote monitor switch while pointer is down, while gamepad button is held and while video encoder is active.
- DPI-aware coordinate round-trip: normalized 0, 0.5, 1 maps to first pixel, midpoint and last pixel of monitor's physical bounds.

## CI and test gates

1. Android: `gradle -p android :app:assembleDebug` plus Kotlin compile of every new class.
2. Android resources: parse every XML; compare required IDs across `layout/` and `layout-land/`; ensure any code `findViewById` ID exists in all applicable qualifiers.
3. Windows: `python -m py_compile windows/*.py`; unit tests for resume store, protocol validation and encoder command builder.
4. Native: CMake x64 Release build of `LanTouchInjector.dll`; verify exports `LT_Initialize`, `LT_Inject`, `LT_LastError`, `LT_Shutdown`.
5. Packaging: PyInstaller includes optional DLL and FFmpeg only when bundled; a build without native DLL still launches and advertises fallback capability accurately.
6. Cross-run: Android connects to current Windows server, negotiates v2 fallback, then negotiates v3 capabilities. Test all failure and cancellation paths, not only happy path.

## Current package scope

The Android files in this package are foundational modules. They are not yet connected to the existing `MainActivity`, `WebSocketManager`, `ScreenView` and XML layouts. The Windows modules/native helper are likewise not yet connected to `windows/server.py`, `gui.py`, the build batch file or CI workflow. Do not treat this package as a finished 2.5.0 APK/EXE. Integration, compilation and real hardware testing are still required.
