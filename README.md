<div align="center">

# 🎧 Play & Type

**Keep your audio floating right over Google Docs, Word, or Notes while you type.**

*A lightweight, distraction-free Android floating player built for transcription — now with **audio-only video playback**.*

<br/>

![Platform](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Version](https://img.shields.io/badge/Version-10.0-E84A27?style=for-the-badge)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20M3-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![CPU](https://img.shields.io/badge/CPU-32--bit%20%26%2064--bit-0A66C2?style=for-the-badge)
![Privacy](https://img.shields.io/badge/100%25%20Offline-Zero%20Ads-1E8E3E?style=for-the-badge)

</div>

---

> [!TIP]
> **Got an MP4 or screen recording to transcribe?** Open it directly with **Play & Type** — no need to convert it to MP3 first. It skips video rendering completely and plays **audio only** inside the exact same floating bar.

## 🎛️ The Floating Dock at a Glance

```text
╭──────────────────── ▬▬▬▬▬ ────────────────────╮
│  [ − | 1.3× | + ]                   [Hide] [×]│  ← Drag from top bar
│   01:24  ━━━━━━━━●━━━━━━━━━━━━━━━  14:08      │  ← Bold, high-contrast timers
│  [⚙]        [⟲ 4s]  [ ❚❚ ]  [4s ⟳]   [1.0×]  ▌│  ← Drag right edge to widen
╰───────────────────────────────────────────────╯
```

Everything stays **always on top** without stealing keyboard focus (`FLAG_NOT_FOCUSABLE`), so your cursor stays right inside your document while you rewind, pause, or tweak speed.

---

## ✨ What Makes It Great for Transcription

| Feature | Details |
| :--- | :--- |
| 🪟 **Always-on floating dock** | Floats smoothly above **Google Docs**, **Microsoft Word**, **Notes**, or any app without closing your keyboard. |
| 🎬 **Audio & video (audio-only)** | Pick or *Open with* **MP3, WAV, M4A, MP4, MKV, MOV, WebM**, and more — videos play **audio only** to save battery. |
| 🔇 **Silent video guard** | Automatically warns you if a video has no audio track instead of playing dead silence. |
| ⏪ **Quick skip & auto-rewind** | Choose **2s, 3s, 4s, 5s, 10s, or 15s** skip steps, plus optional **auto-rewind on resume** (**Off, 1s, 2s, 3s**). |
| ⚡ **Smart speed controls** | **0.5× – 2.0×** in **0.1×** steps via **`−` / `+`**, tap to cycle, **long-press to reset** to `1.0×` (**150–500ms**). |
| 🔁 **One-tap `1.0×` toggle** | Playing at `1.3×`? Tap the quick toggle chip to dip to `1.0×`, then tap again to jump straight back to `1.3×`. |
| ⏱️ **High-contrast timers** | Bold monospace elapsed & total timecodes with a draggable seek bar for pinpoint scrubbing. |
| ↔️ **Horizontal width resizing** | Drag the right-edge handle (or use the **Bar Width** slider) to widen the dock without distorting buttons. |
| 🎨 **Light & Dark themes** | **Light Paper** (default) and **Dark Studio** styles with **65%–100%** opacity control. |
| 🚀 **Direct *"Open with"*** | Launch any audio or video file straight from your file manager into the floating bar — skips the main app entirely. |
| 📚 **Local recent library** | Saves resume positions, playback speed, and real waveform previews on your device (with video icons for video files). |
| 🔒 **Private & offline-first** | Uses Android's zero-permission system file picker. **No internet, no account, no broad storage permissions.** |

---

## 🎯 Handy Controls

- **Top bar:** Drag anywhere along the top grip to move the floating dock around your screen.
- **Hide button:** Pauses audio and tucks the dock away — tap the notification anytime to pop right back where you left off.
- **Settings gear (`⚙`):** Jumps straight into floating-bar customization.
- **Close (`×`):** Stops playback, removes the overlay, and clears the notification cleanly.
- **Quick editor shortcuts:** Open **Google Docs** or **Microsoft Word** directly from the app with Play & Type pinned on top.

---

## 📂 Supported Media Formats

| Category | Formats |
| :--- | :--- |
| 🎵 **Audio** | `MP3` · `M4A` · `AAC` · `WAV` · `OGG` · `FLAC` · `AMR` · `3GP` · `Opus` |
| 🎥 **Video *(audio-only)*** | `MP4` · `MKV` · `MOV` · `WebM` · `3GP` · `M4V` · `AVI` |

> [!NOTE]
> Uses Android's built-in `MediaPlayer` with **no video surface attached**, so exact codec support depends on your device. Because it's pure Kotlin with no restricted native libraries, the APK runs on both **32-bit and 64-bit** Android devices (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`).

---

## 📥 Getting the App

Download the latest **`PlayAndType-*.apk`** from the **Releases** section on the right side of this repository and install it on any Android **7.0+** device.

<details>
<summary><b>🔐 Permissions Used (Click to expand)</b></summary>

Play & Type asks for two required permissions during first-launch setup:

- **Display over other apps** (`SYSTEM_ALERT_WINDOW`) — Lets the floating dock sit on top of your editor.
- **Notifications** (`POST_NOTIFICATIONS` on Android 13+) — Shows the minimal playback status notification (`Play & Type playing`, `Play & Type paused`, or `Play & Type paused & hidden`) and tap-to-resume when hidden.

Standard background permissions:
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PLAYBACK` — Keeps playback alive while you type in other apps.
- `WAKE_LOCK` — Supports the optional *Keep screen awake while floating* toggle.

**Not requested:** Internet · Location · Camera · Microphone · Broad Storage (`READ_MEDIA_*`)

</details>

<details>
<summary><b>🛠️ Tech Stack (Click to expand)</b></summary>

- **Language:** Kotlin
- **UI:** Jetpack Compose + Material Design 3 + programmatic `WindowManager` overlay
- **Local storage:** Room (recent files & resume positions) + DataStore Preferences (overlay settings)
- **Media:** Android `MediaPlayer`, `MediaMetadataRetriever`, `MediaExtractor` (waveforms & audio-track detection), `MediaSession` foreground service
- **CI/CD:** GitHub Actions workflow (`.github/workflows/android-release.yml`) for automated APK builds & releases
- **Min SDK:** API 24 (Android 7.0)

</details>

---

<div align="center">
<sub>Built for fast, focused mobile transcription — press play, stay in your doc, and type away.</sub>
</div>
