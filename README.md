# Ilay for X

A fast, native Android client for **X (Twitter)** built with Kotlin, Jetpack Compose, and Material 3 Expressive (Bloom). **Ilay for X** connects **100% directly to first-party X web and GraphQL endpoints**—with zero third-party proxy servers, zero Nitter dependencies, and zero external telemetry.

[![Android CI](https://github.com/Muneeb1195/IlayX/actions/workflows/ci.yml/badge.svg)](https://github.com/Muneeb1195/IlayX/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/Muneeb1195/IlayX?display_name=tag)](https://github.com/Muneeb1195/IlayX/releases/latest)

---

## Features

- **Home Timelines & Threads**: Switch between **For You** and **Following** feeds, read full conversation threads with ancestor context, quoted posts, polls, Community Notes, and long-form **X Articles**.
- **Full Participation**: Compose new posts with media attachments, reply in-thread, quote posts, like, repost, bookmark, and save local drafts.
- **Explore, Search & Profiles**: Browse trends, run Top / Latest / People / Media searches with saved search history, and inspect full user profiles (Posts, Replies, Media, Highlights, Likes).
- **X Lists & Communities**: Pin and manage your **X Lists** and **X Communities** directly in the app.
- **Notifications & Direct Messages**: View mentions, replies, likes, reposts, and chat-style **Direct Messages**, with optional periodic background checks via WorkManager (no Firebase or third-party push relays).
- **Daily Digest, AI Summaries & Translation**:
  - **Daily Digest**: Highlights standout posts from the last 24 hours across your feeds.
  - **AI Thread Summaries & Q&A**: Bring your own OpenAI-compatible API key (OpenAI, Groq, OpenRouter, Gemini OpenAI-compat, or local Ollama) with encrypted Keystore storage.
  - **Translation**: Supports X's native translation with optional AI / DeepL / Azure Translator fallback.
- **Rich Media Viewer**: Full-screen zoomable photos, galleries, inline and full-screen Media3 video playback with bitrate fallback, and direct gallery saving.
- **Bloom Material 3 Expressive Design**: Dynamic Material You colors, custom color palettes, AMOLED dark mode, custom fonts, configurable swipe actions, content filters, offline reading cache, multi-account switching, and biometric/PIN App Lock.
- **Self-Healing Direct X Protocol**: Automatically refreshes GraphQL operation hashes (`queryId`), patches missing feature flags on Code 336, generates real `x-client-transaction-id` headers, and falls back to an on-demand headless Chromium session only when an endpoint refresh is required.

---

## Install

Download the latest signed APK from [**GitHub Releases**](https://github.com/Muneeb1195/IlayX/releases/latest) (pick `arm64-v8a` for most modern Android phones, `armeabi-v7a` for older 32-bit devices, `x86_64` for emulators/Chromebooks, or `universal` if unsure—and verify integrity with `SHA256SUMS.txt`), or check for updates anytime in **Settings → Privacy & About → Check for Updates**.

---

## Sign In

1. Tap **Sign in with X** to log in directly on `x.com` inside Ilay's hardened WebView.
   - Your password is sent only to `x.com`.
   - Includes a **Mobile / Desktop** mode toggle, **Verify Session** check, and **Diagnostics** panel if X or a cloud emulator ever interrupts login.
2. Or switch to **Import Cookies** to paste an existing `Cookie` header (`auth_token` + `ct0`) from your browser.

All session cookies and optional AI API keys are stored exclusively on-device using Android Keystore-backed AES256-SIV/GCM encryption (`EncryptedSharedPreferences`) and are excluded from Android cloud backups and device-to-device transfers.

> **Note:** Ilay for X uses X's first-party web endpoints rather than a paid developer API tier. If X changes its web protocol, Ilay's self-healing endpoint registry attempts to adapt automatically, though upstream changes can occasionally require an app update.

---

## Build from Source

Requires **JDK 21** (compiling Java 17 bytecode) and the **Android SDK** (`compileSdk = 37`, `minSdk = 33`).

```bash
# Run JVM unit tests
./gradlew :app:testDebugUnitTest

# Build a single universal debug APK
./gradlew :app:assembleDebug
```

To build signed release APKs locally, place a keystore and `key.properties` in the repository root (both are gitignored):

```properties
storeFile=release.jks
storePassword=YOUR_KEYSTORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

Then run:

```bash
# Single universal release APK
./gradlew :app:assembleRelease

# Split-ABI (arm64-v8a, armeabi-v7a, x86_64) + universal release APKs
./gradlew :app:assembleRelease -PenableAbiSplits=true
```

---

## Automated GitHub CI & Split-ABI Releases

This repository ships with two Node 24-ready GitHub Actions workflows:

1. **Android CI** (`.github/workflows/ci.yml`): Runs on pull requests and pushes to `main`. Executes all JVM unit tests (`:app:testDebugUnitTest`), compiles `:app:assembleDebug`, and uploads the debug APK and test reports as workflow artifacts.
2. **Build & Release APKs** (`.github/workflows/release.yml`): Runs whenever you push a version tag matching `v*` (or trigger manually via **Actions → Build & Release APKs → Run workflow**). It builds and publishes `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal` APKs along with `SHA256SUMS.txt`.

### Zero-Setup Releases & Optional Production Signing

- **Works immediately with zero secrets**: If production signing secrets are not set, the release workflow automatically uses `debug.keystore.base64` if present or generates an ephemeral debug keystore on the runner via `keytool` and notes the signing mode in the release body. (For in-place upgrades across releases, add the four optional signing secrets below.)
- **Optional production release keystore**: For dedicated production signing, generate a keystore locally and add four repository secrets under **Settings → Secrets and variables → Actions**:
  1. Generate a keystore locally (never commit it):
     ```bash
     keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias ilayx
     base64 -w 0 release.jks   # Linux (use `base64 -i release.jks` on macOS)
     ```
  2. Add `SIGNING_KEY_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.
- Cut a release anytime:
  ```bash
  git tag v3.0.0
  git push origin v3.0.0
  ```

---

## Privacy & Security

- **Zero Telemetry**: No analytics servers, crash trackers, ad SDKs, or Google Play Services.
- **Encrypted On-Device Secrets**: X cookies (`auth_token`, `ct0`, `twid`) and optional AI keys stay in Android Keystore-backed `EncryptedSharedPreferences`, excluded from cloud backup and device transfer.
- **Network & WebView Hardening**: Strict TLS verification, blocked private/loopback addresses for external link previews, disabled WebView local file/content URI access, and HTTPS enforcement for remote AI providers.

---

## Tech Stack

Kotlin · Jetpack Compose · Material 3 Expressive · Navigation Compose · OkHttp · kotlinx.serialization · Coil 3 · Media3 (ExoPlayer) · WorkManager · AndroidX Security Crypto · AndroidX WebKit

---

*Not affiliated with X Corp.*
