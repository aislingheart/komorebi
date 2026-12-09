<div align="center">

<img src="docs/assets/banner.png" width="100%" alt="Komorebi — Command Palette & Extension Runtime for Android" />

# Komorebi

**A fast, extensible command palette, universal launcher, and Raycast / Vicinae extension runtime for Android.**

[![Release](https://img.shields.io/github/v/release/aislingheart/komorebi?style=flat-square&color=5b7bb2)](https://github.com/aislingheart/komorebi/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/aislingheart/komorebi/total?style=flat-square&color=2e7d5b)](https://github.com/aislingheart/komorebi/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-2e7d5b?style=flat-square&logo=android&logoColor=white)](https://github.com/aislingheart/komorebi/releases/latest)
[![Website & Demos](https://img.shields.io/badge/Website-Live%20Demos-f2b93b?style=flat-square)](https://aislingheart.github.io/Portfolio/#/komorebi)
[![License](https://img.shields.io/badge/License-MIT-d4a238?style=flat-square)](LICENSE)

[**Website & Interactive Demos**](https://aislingheart.github.io/Portfolio/#/komorebi) · [Screenshots](#screenshots) · [Features](#features) · [Installation](#installation) · [Permissions](#permissions) · [Building](#building-from-source) · [Credits](#credits)

</div>

## Screenshots

<p align="center">
  <img src="docs/screenshots/search-overlay.png" width="250" alt="Command Palette" />
  <img src="docs/screenshots/search-calculator.png" width="250" alt="Live Calculator and Currency Converter" />
  <img src="docs/screenshots/extensions-store.png" width="250" alt="Raycast and Vicinae Extensions Store" />
</p>
<p align="center">
  <img src="docs/screenshots/settings.png" width="250" alt="Komorebi Settings" />
  <img src="docs/screenshots/search-settings.png" width="250" alt="Search and Launcher Settings" />
</p>

## Features

### Universal Command Palette
- **Instant Search:** Search apps, shortcuts, contacts, files, system settings, web engines, and supported third-party app providers from one overlay.
- **Inline Controls & Updates:** Toggle settings, adjust brightness or volume, and check or install Komorebi updates right inside search results.
- **Offline Photo & Document Search:** Index and search photos (ML Kit vision + OCR) and whole-device documents completely on-device, with background indexing, live progress notifications, and configurable auto-index intervals (Hourly, 6h, 12h, Daily, Weekly).
- **Context-Aware Ranking:** Adapts to your recent launches to surface your most relevant apps, tools, and commands first.

### Raycast & Vicinae Extensions
- **Built-in Store Browser:** Defaults to the **Komorebi Store** alongside the **Raycast Store** and **Vicinae Store**, with automatic Android compatibility analysis (`Full` / `Partial Support`).
- **Native Jetpack Compose Runtime & `@komorebi/android` Bridge:** Runs `@raycast/api`, `@vicinae/api`, `@komorebi/health`, and `@komorebi/android` extensions (`ContentProvider`, intents/broadcasts, runtime permissions with per-authority user approval) inline or full-screen.
- **OAuth & Deep Linking:** Supports `komorebi://oauth` and `raycast://oauth` callbacks for authenticated extensions.

### Built-in Tools & Calculator
- **Live Calculator & Converter:** Evaluate math, units, dates, timezones, and live currency conversions (with offline fallback) as you type.
- **Productivity Tools:** Clipboard history with pinning, reusable web quicklinks, dynamic text snippets, and an emoji & kaomoji picker.
- **Quick Utilities:** Native internet speed test, nearby bus times, QR code generator, UUID / password / ISO-8601 generators, flashlight, timers, alarms, lock screen, and screenshots.

### On-Device Assistant & Health Connect
- **Local Actions & Routines:** Trigger system toggles, media controls, audio/display changes, notification digests, calendar events, tasks, screen text extraction, and routines.
- **Private Health Connect Queries:** Query steps, sleep, heart rate, weight, and exercise sessions directly on-device without external servers.

### Triggers & Material 3 UI
- **Open From Anywhere:** Launch as your **Default Assistant** (`ACTION_ASSIST`), via the **Universal Search Gesture** with an **origin-based AGSL wave reveal**, or from the home-screen widget.
- **Pixel-Inspired Design:** Material 3 Expressive layout with dynamic color, optional blur, custom app icons, per-app language, haptics, and full JSON backup/restore.

## Installation

1. Download the latest APK from [**GitHub Releases**](https://github.com/aislingheart/komorebi/releases/latest):
   - **`app-arm64-v8a-release.apk`** — recommended for most modern Android phones (smaller download).
   - **`app-release.apk`** — universal APK (`arm64-v8a`, `armeabi-v7a`, `x86_64`).
2. Install on any device running **Android 8.0 (API 26) or newer**.

> [!NOTE]
> On **Android 13+**, if Android blocks enabling the **Universal Search Gesture** (Accessibility) or **Notification Listener**, open **Settings → Apps → Komorebi → ⋮ → Allow restricted settings**, then try again.

## Permissions

Komorebi only requests permissions for features you choose to enable:

| Feature | Permission / Service | Purpose |
| --- | --- | --- |
| Universal Search Gesture & Screen Actions | Accessibility Service | Launch from any app, extract screen text, lock screen, or take screenshots |
| Notification Digest & Media Controls | Notification Listener | Summarize notifications and control active media playback |
| Default Assistant | Voice Interaction / Assist | Launch from the system assistant gesture or power/home button hold |
| Health Queries | Health Connect | Read local steps, sleep, heart rate, weight, and workout data on-device |
| Advanced System Toggles *(Optional)* | **Shizuku** or **Root** | Run privileged system commands without a PC |

## Building from Source

**Prerequisites:** JDK 21 and Android SDK (configured via `ANDROID_HOME` or `local.properties`).

```bash
git clone https://github.com/aislingheart/komorebi.git
cd komorebi

# Build a debug APK
./gradlew :app:assembleDebug

# Run unit tests
./gradlew :app:testDebugUnitTest
```

Signed release builds automatically read `~/.android/komorebi-signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) when present; otherwise `./gradlew :app:assembleRelease` produces unsigned APKs.

## Credits

Developed by [Aisling](https://aislingheart.github.io/Portfolio/) and built with inspiration and foundations from:

- [**Essentials**](https://github.com/sameerasw/essentials) by Sameera Sandakelum — foundational Android codebase and Material 3 architecture.
- [**Vicinae**](https://github.com/vicinaehq/vicinae) — launcher design and `@vicinae/api` extension ecosystem.
- [**Raycast Extensions**](https://github.com/raycast/extensions) — `@raycast/api` compatibility and community catalog.
- [**emojis.json**](https://gist.github.com/oliveratgithub/0bf11a9aff0d6da7b46f1490f86a71eb) & [**generate-kaomoji**](https://github.com/kurochenko/generate-kaomoji) — emoji and kaomoji datasets.

## License

Licensed under the [**MIT License**](LICENSE).
