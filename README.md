# PC Connect

PC Connect is a standalone Android-to-Windows remote desktop project. The Android client and Windows host live in separate source trees (`android/` and `windows/`).

## Repository layout

- `android/` — Kotlin, Jetpack Compose Android client (minimum API 26, target API 35).
- `windows/` — C# WPF Windows host (Windows 10/11, .NET 8).

## Implemented capabilities

- **LAN Discovery:** UDP port `48250` discovery with TLS SHA-256 fingerprint announcement.
- **One-Time Pairing & Trusted Reconnect:** ECDSA P-256 TLS certificate identity, 6-digit pairing PIN with rate limiting, manual **Accept/Reject** approval on Windows, pinned `certSha256` + revocable auth tokens, and automatic reconnect for already-verified devices.
- **Encrypted Control & Media Channels:** Dual TLS `1.2/1.3` streams (`48251` control, `48252` media) with live latency (`PING`/`PONG`) and FPS telemetry.
- **Live Desktop Streaming & Battery Controls:** Win32 `BitBlt` JPEG capture on Windows with `Battery` / `Saver` / `Balanced` / `Sharp` presets and **Don't screen-share** (control-only) mode.
- **Mouse & Keyboard Input:** Precision Direct Touch (with `1×–3×` pinch-to-zoom), Trackpad mode, View-Only safety lock, Win32 `SetCursorPos` + `SendInput`, Unicode typing, and Windows shortcut macros.
- **Clipboard Sync, Audio & File Saving:** Bidirectional text clipboard sync, WASAPI loopback PCM16 audio streaming, and SHA-256-verified file transfer from PC to Android `Downloads/PC Connect`.
- **UI/UX & Diagnostics:** Transparent neon-tech branding, Light/Dark/System themes, experimental sensor-landscape HUD mode, interactive 5-step Walkthrough, and built-in **Help / Troubleshoot** diagnostics.

Built by Sami.
