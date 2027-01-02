# Play & Type

A lightweight floating audio player for Android built for **transcription workflows**. Keep rewind, forward, play/pause, speed controls, and high-contrast timestamps floating right over **Google Docs**, **Microsoft Word**, or any other editor without stealing keyboard focus or switching apps.

## Features

- **Always-on floating dock** — Displays over other apps using `FLAG_NOT_FOCUSABLE` so your keyboard stays active inside your writing app.
- **Centered transport controls** — Rewind, Play/Pause, and Forward stay centered in the dock and space out smoothly as you adjust the width.
- **Customizable skip intervals** — Choose between **2s, 3s, 4s, 5s, 10s, or 15s** jumps, plus optional **auto-rewind on resume** (Off, 1s, 2s, 3s) so you never miss the first syllable after pausing.
- **Fine-grained playback speed (0.5× – 2.0×)**
  - Dedicated **`−`** and **`+`** stepper buttons adjust speed in **0.1×** steps.
  - Tap the speed readout pill to cycle through speeds.
  - **Long-press** the speed readout to reset back to **1.0×** (configurable hold time: **150ms–500ms**).
  - **Quick `1.0×` toggle button** — temporarily drop from a custom speed (e.g., `1.3×`) to `1.0×` and tap again to jump straight back to `1.3×`.
- **High-contrast timestamps** — Bold monospace elapsed and total timecodes with a draggable seek bar for accurate scrubbing.
- **Horizontal width resizing** — Drag the subtle right-edge handle (or use the **Bar Width** slider in Settings) to extend the window width without distorting icons or text.
- **Quick drag & hide controls**
  - Grab the top bar to reposition the floating dock anywhere on screen.
  - **Hide button** temporarily pauses playback and hides the overlay; tap the notification to resume right where you left off.
  - **Settings gear** opens Play & Type directly to the floating bar settings.
  - **Close (`×`) button** completely stops playback, dismisses the overlay, and clears the notification.
- **Direct "Open with" support** — Open any audio or video file straight from your file manager via *Open with → Play & Type* to launch the floating audio-only player immediately without opening the full-screen app.
- **Customizable appearance** — Switch between **Light Paper** (default) and **Dark Studio** themes, adjust opacity (65%–100%), keep the screen awake while floating, and reset bar size/position anytime.
- **Simple status notification** — Clean, distraction-free foreground notification (`Play & Type playing`, `Play & Type paused`, or `Play & Type paused & hidden`).
- **Private & offline-first** — Audio stays completely on your device. Uses the Android system file picker with zero broad storage permissions required.
- **Recent audio library** — Saves imported files locally with automatic resume position and per-track playback speed.
- **Quick editor shortcuts** — Jump straight into Google Docs or Microsoft Word with Play & Type pinned on top.

## Supported Media Formats

Uses Android's built-in `MediaPlayer` with no video surface attached, so video files play **audio only**:
- **Audio:** MP3, M4A, AAC, WAV, OGG, FLAC, AMR, 3GP, and Opus
- **Video (audio-only):** MP4, MKV, MOV, WebM, 3GP, M4V, and AVI (exact codec support depends on the Android device)

## Permissions

Play & Type asks for two required permissions during first-launch setup:

- **Display over other apps** (`SYSTEM_ALERT_WINDOW`) — Required to float the player dock above other apps.
- **Notifications** (`POST_NOTIFICATIONS` on Android 13+) — Required for the foreground playback status notification and tap-to-resume when hidden.

Other standard permissions used:
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PLAYBACK` — Keeps audio playback alive while using other apps.
- `WAKE_LOCK` — Supports the optional *Keep screen awake while floating* setting.

No internet, account, or broad storage permissions are required.

## Tech Stack

- **Language:** Kotlin
- **UI:** Jetpack Compose + Material Design 3 (with programmatic `WindowManager` overlay for the floating dock)
- **Local storage:** Room (recent audio & resume progress) + DataStore Preferences (overlay settings)
- **Media:** Android `MediaPlayer` + `MediaSession` foreground service
- **Minimum Android version:** Android 7.0 (API 24)
