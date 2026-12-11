# LNTMOBI

Adaptive, non-root, non-overclock performance optimizer for mid-to-low-end Android 10+ (API 29+) devices.

## Core Principles
- **0% Root, 0% Overclocking:** Safe across OEMs (Xiaomi/HyperOS, Samsung/OneUI, Oppo/Realme, Vivo, Tecno/Infinix, AOSP).
- **Root-Cause Diagnostics:** Detects real bottlenecks (physical RAM pressure, swap/virtual RAM I/O, thermal throttling, background network/notification noise, low storage) instead of placebo RAM cleaning.
- **Zero-Overhead Design:** Event-driven, local VPN bypass (`addDisallowedApplication`) for priority apps, lightweight XML ViewBinding UI.
- **Persistence & Safety:** Snapshot/atomic rollback, Quick Settings Tile, foreground service resilience.

## Workflow
- Local: Code & architecture only.
- CI/CD: All Android builds, unit tests, and APK artifacts run on GitHub Actions.

## Roadmap
- `a.0.1.0`: MVP Core — Project scaffold + `DeviceProfiler` (5-signal root-cause diagnostics) + minimal Dashboard UI.
- `a.0.2.0`: Anti-Drop-1-FPS Engine — Bypass Local `VpnService` Blocker + `NotificationListener` Shield + Quick Settings Tile.
- `a.0.3.0`: `OemAdapter` + App Whitelist/Blocklist + Failsafe Auto-Rollback.
- `a.0.4.0`: Optional Shizuku Deep Boost module (Android 12+ Game Mode / Downscale / AOT compile).
