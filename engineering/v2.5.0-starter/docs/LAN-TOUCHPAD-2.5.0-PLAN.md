# LAN Touchpad 2.5.0 — Android-first implementation plan

Baseline inspected: `M9638318/lan-remote-android-`, branch `v2-development`, commit `3f826b961ccbb8b24fc707467c957f222530d971` (the live branch may advance after this snapshot).

The active Android Gradle project is `android/`; the root `app/` tree is a legacy copy and must not be edited. The current version is 2.4.0. The 2.4 baseline already includes UDP discovery on port 8766, WebSocket on TCP 8765, private-network zero-token connection, glass styling and a first-pass text-size adaptation. This plan is additive and must not reimplement those features.

## Release goal

2.5.0 is a paired Android + Windows protocol release. Android is implemented first, Windows second, then both are reviewed together. The existing JPEG path and legacy v2 messages remain usable until the new capability is explicitly negotiated. A feature is considered complete only after unit tests, CI build, device-level checks and a two-end integration run.

## Delivery sequence

### Phase A — Android implementation (first)

1. **Multi-touch capture and mapping**
   - Replace the current direct-touch-to-wheel conversion only when the server advertises `touch_injection`.
   - Track `MotionEvent` pointer IDs, not pointer indexes. `ACTION_POINTER_UP` must still include the lifting pointer in that frame so Windows can inject the UP transition, then remove it from the active set.
   - Each frame carries the complete active contact set, a monotonically increasing sequence number, monitor ID, normalized monitor-local coordinates, pressure and orientation.
   - On `ACTION_CANCEL`, mode switch, Activity pause, disconnect or monitor change, send `touch_cancel` / `state_reset` and clear all local pointer state. No pointer may remain stuck on Windows.
   - Existing relative touchpad remains available; the user can switch modes. If capability is absent, show a clear fallback rather than silently pretending a wheel is multitouch.

2. **H.264 low-latency decoder**
   - Keep `ScreenView` JPEG decode as the compatibility path.
   - Add a Surface-backed `MediaCodec` AVC decoder. Receive `video_config` containing width, height, SPS and PPS, then access units with sequence, monotonic timestamp and keyframe flag.
   - Use `MediaFormat.KEY_LOW_LATENCY=1` only when API 30+; it is a hint and hardware implementation support must be detected. Avoid a client-side queue: drop stale non-keyframes when decode input is full; request an IDR after loss or decoder reset.
   - Decoder lifecycle belongs to a dedicated worker/Surface owner, not the Activity UI thread. Destroy/recreate on resolution change, Surface loss, disconnect or codec error.
   - H.264 failure returns to JPEG without tearing down the WebSocket session.

3. **Resumable file receive/send state**
   - Persist transfer ID, size, full hash, chunk size, per-chunk hashes and received indexes in app-private storage.
   - Receive into an app-private random-access `.part` file. Only after complete length + SHA-256 validation copy to the Android Storage Access Framework destination. This avoids assuming every SAF provider supports seekable output streams.
   - For Android-to-Windows upload, stage or cache the selected source if the provider cannot reliably seek after reconnect.
   - UI shows paused/interrupted/resuming states, missing chunk count and a resume/cancel action. Never show 100% before final hash validation.

4. **Editable gamepad profiles**
   - Profile positions are normalized within the gamepad surface (0..1), not screen pixels. Persist size, position, mapping, orientation, deadzone and sensitivity.
   - Support multiple profiles, duplicate, rename, delete, import/export JSON, reset-to-default and orientation-specific variants.
   - The editing layer uses drag handles and resize affordances; normal play mode sends the existing logical Xbox button/axis vocabulary. Profile editing is local UI state and does not add Windows-side button names.

5. **Responsive display/UI**
   - Choose compact/medium/expanded layout from available window width (not physical device category alone): compact <600dp, medium 600–839dp, expanded >=840dp. Height class is evaluated independently for landscape short windows and split-screen.
   - In compact mode stack screen and controls; medium mode uses a collapsible side/control panel; expanded mode places remote screen beside a scrollable controls workspace.
   - Use the *actual available window bounds* after system bars, IME and split-screen, not `screenWidthDp` assumptions alone.
   - Keep font scale intact. Rows must wrap/reflow or scroll; avoid fixed-height rows that only grow after measuring children. Every scroll container must have a bounded parent height.
   - All touch and mouse input must use the same rendered-content rectangle as the screen renderer. FIT letterbox bars do not accept absolute input; FILL uses the cropped source region; STRETCH maps full view to full source.

### Phase B — Windows implementation (after Android)

1. **Touch injection helper**
   - Build `windows/native/LanTouchInjector.dll` with MSVC/CMake. It wraps `InitializeTouchInjection` and `InjectTouchInput` and exports a small stable C ABI.
   - Python validates the touch frame, selects the requested monitor, maps 0..1 monitor-local coordinates into virtual-desktop physical pixels (including negative origins), converts pressure to 0..1024 and sends the *complete contact frame* to the native helper.
   - Native helper is optional at packaging time. If missing, unsupported or injection returns an error, server advertises no `touch_injection` capability and the existing mouse/wheel mode remains active.
   - Always release all live pointers on disconnect, `touch_cancel`, invalid sequence, timeouts and server shutdown.

2. **H.264 hardware encoder**
   - Probe the installed FFmpeg build and actual encoder availability at startup: NVENC, QSV, AMF, then libx264. Do not infer encoder availability from the GPU name alone.
   - Capture frames on a bounded producer queue; convert to NV12/YUV420 as required by the encoder. Use zero/low-lookahead, no B-frames, small GOP and a small VBV buffer. Keep only the newest unsent screen frame to bound latency.
   - Stream Annex-B H.264 access units with sequence/timestamp/keyframe metadata. Configure SPS/PPS before first frame and after encoder restart/monitor-size change.
   - JPEG remains the universal fallback, and capability negotiation must select exactly one active video transport per session.
   - The encoder must have an explicit stop/close path and must not block the WebSocket event loop while waiting for stdout or GPU work.

3. **Persistent resume store**
   - Store `.part` plus an atomically updated manifest under `%LOCALAPPDATA%\\LAN Touchpad\\transfers`.
   - Use stable UUID transfer IDs, fixed-size chunks, per-chunk SHA-256, a sliding send window and `file_chunk_ack` messages. Retransmit missing chunks only. Duplicate chunk writes are idempotent only if the digest matches.
   - After reconnect the sender asks for receiver missing ranges; after all chunks arrive, verify full file SHA-256 and atomically rename to the final receive path.
   - Enforce size limit and safe filenames; preserve interrupted partials across process restart; allow explicit cancel/delete and clean expired partials only with an age policy.

4. **Custom gamepad profiles**
   - Windows continues to map the canonical logical input names to `vgamepad` XUSB values. Do not embed Android pixel geometry in Windows code.
   - A profile switch must release all currently held buttons and axes before applying new mapping. A stale axis/button event from the prior profile must not leak into the next profile.

5. **Display geometry and DPI**
   - Set Per-Monitor-V2 awareness in the executable manifest before any Tk/MSS/HWND is created. Runtime API call is only a fallback because a process awareness setting made after creating a window can fail.
   - Enumerate monitor physical bounds, device name, primary flag and DPI. Preserve negative virtual-desktop coordinates.
   - Distinguish logical coordinates, physical pixels and normalized monitor-local coordinates in names/types. Never multiply an already-physical coordinate by DPI scale again.
   - On monitor change, send a new display descriptor, update video resolution, reset touch state and rebase normalized input to the newly selected display.

### Phase C — paired integration and regression review

- Run Android Gradle build and Windows Python/native build separately.
- Run Python unit tests, static protocol tests and Android resource/XML checks.
- Run a message-contract comparison: every Android JSON key, enum and binary header must match the Windows parser exactly.
- Run scenario tests: multi-pointer down/move/up/cancel; lost frame and IDR recovery; JPEG fallback; out-of-order/resend/duplicate file chunks; disconnect/restart resume; monitor switch while a finger is down; mode switch while a gamepad button is held.
- Verify no UI thread performs codec I/O, file hashing, large file copy, network wait or native touch injection.
- Verify `main` and old `v2-development` content remain untouched until the user explicitly chooses to merge the release branch.

## Protocol-v3 contract proposal

### Handshake capabilities

`client_hello` and `hello_ack` continue the v2 handshake. New capabilities are advertised individually:

- `touch_injection`
- `h264_annexb`
- `file_resume_v1`
- `gamepad_profile_v1`
- `monitor_geometry_v2`

The server and client must never infer a capability from the version number alone. Unsupported capabilities are omitted. Older v2 clients continue to use JPEG, mouse, existing file messages and logical gamepad events.

### Multi-touch JSON

```json
{"type":"touch_frame","seq":101,"display":2,"event_time_ms":1234567,"contacts":[{"id":4,"phase":"down","x":0.25,"y":0.60,"pressure":0.7,"orientation_deg":0},{"id":9,"phase":"move","x":0.70,"y":0.50,"pressure":0.5,"orientation_deg":90}]}
{"type":"touch_cancel","display":2,"seq":102,"event_time_ms":1234570}
```

`contacts` is the complete contact set for this frame, including contacts transitioning UP. Valid phases are `down`, `move`, `up`. Coordinates are normalized against the currently selected monitor's physical image rectangle, not the Android view. Contact IDs are stable for the life of a finger. A frame with repeated IDs, invalid normalized coordinates or more than 10 contacts is rejected and triggers state release.

### Video framing proposal

JSON control:

```json
{"type":"video_config","codec":"h264","stream_id":1,"width":1920,"height":1080,"fps":60,"bitrate_mbps":8,"sps":"<base64>","pps":"<base64>","packetization":"annexb-access-unit"}
```

Binary frame:

- byte 0: `0x03` (H.264 access-unit magic)
- bytes 1–4: unsigned big-endian frame sequence
- bytes 5–12: unsigned big-endian presentation timestamp in microseconds
- byte 13: flags (`0x01` = keyframe, `0x02` = contains SPS/PPS)
- bytes 14+: one complete Annex-B access unit

The sender must not split a single access unit across WebSocket messages. If the encoder backend cannot delimit access units reliably, it must use a parser that recognizes AUD/NAL boundaries or choose the JPEG fallback. After packet loss, resolution change or decoder reset, the client requests a fresh IDR.

### Resumable file transfer

Control messages:

```json
{"type":"file_resume_offer","transfer_id":"uuid","name":"archive.zip","size":1048576,"sha256":"<64 hex>","chunk_size":262144,"direction":"to_server"}
{"type":"file_resume_query","transfer_id":"uuid"}
{"type":"file_resume_state","transfer_id":"uuid","missing_ranges":[[2,3],[7,7]]}
{"type":"file_chunk_ack","transfer_id":"uuid","received_ranges":[[0,1],[4,6]],"window":8}
{"type":"file_resume_complete","transfer_id":"uuid","sha256":"<64 hex>"}
```

Binary chunk:

- byte 0: `0x04` (resumable chunk magic)
- bytes 1–16: UUID bytes
- bytes 17–20: unsigned big-endian chunk index
- bytes 21–52: SHA-256 of chunk data
- bytes 53+: chunk payload

A receiver may ack a range only after the `.part` write and manifest update are durably completed. Sender retains at most 8 in-flight chunks initially; this window is tuned from measured RTT and loss, with a hard memory cap. Finalization requires exact total size and full-file SHA-256.

### Display descriptor

```json
{"type":"monitor_geometry","selected":2,"monitors":[{"index":2,"device":"\\\\.\\DISPLAY2","left":-1920,"top":0,"width":1920,"height":1080,"dpi_x":144,"dpi_y":144,"primary":false,"rotation":0}]}
```

`left/top/width/height` are virtual-desktop physical pixel coordinates. Android maps its rendered content to monitor-relative normalized coordinates; Windows maps normalized values exactly once into physical desktop pixels.

## Performance targets (acceptance targets, not guarantees)

- Touch input: pointer frame processing p95 < 16 ms on a healthy LAN; no stale pointer remains after any cancellation path.
- H.264: 1080p30 default; support 1080p60 only when actual encoder, decoder, network and capture budgets sustain it. End-to-end latency measured separately from encoder FPS.
- Video queues: one newest pending capture frame; bounded encoded queue; stale frames dropped before they add input latency.
- File transfer: 256 KiB chunks initially; 8-chunk sliding window; resumed transfer requests only missing ranges; whole-file SHA-256 mandatory.
- Display correctness: input at screen corners and center maps within 1 physical pixel after round-trip normalization, including monitors with negative origin and mixed DPI.

## Non-goals for 2.5.0

Cloud relay, internet exposure, account system, remote audio, video recording, macros, virtual display drivers and multi-controller arbitration are not part of this release scope. The project remains LAN-first.
