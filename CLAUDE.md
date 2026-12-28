# Ilay for X — Native Android (Kotlin + Jetpack Compose)

Direct first-party X (Twitter) client for Android built on the Bloom Material 3 Expressive architecture.

- **Repository**: `https://github.com/Muneeb1195/IlayX`
- **Namespace**: `com.bennybar.luli_for_reddit` (retained for source/R compatibility)
- **Application ID**: `com.aistudio.ilayforx.k7m2px`
- **SDK**: `minSdk = 33`, `targetSdk = 36`, `compileSdk = 37`, JDK 21 (Java 17 bytecode)

## Build & Test

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PenableAbiSplits=true   # split-ABI + universal release APKs
```

## Architecture

- `AppContainer.kt` — Manual DI singleton graph (`app.session`, `app.client`, `app.repository`, `app.endpointRegistry`, `app.txIdProvider`, `app.hiddenBrowser`, feature modules, and per-account stores).
- `core/net/` — Direct first-party X web/GraphQL stack (`XClient`, `XEndpointRegistry`, `XClientTransactionIdProvider`, `XHiddenBrowser`, `XWebViewSupport`, `WebSessionCookies`, `LinkPreviewResolver`, `GitHubReleaseChecker`, `XMediaUploader`).
- `core/storage/` — `Prefs` (SharedPreferences) and `SecureStore` (Android Keystore AES256-SIV/GCM `EncryptedSharedPreferences`, excluded from cloud backup & device transfer).
- `data/` — `XRepository`, `XGraphQLParser`, `XNotificationParser`, `XDmParser`, `XSearchParser`, `XPollParser`.
- `feature/` — Jetpack Compose screens for Auth (`LoginScreen`, `WebLoginScreen`), Home, Feeds/Threads/Articles, Search/Explore, Lists/Communities, Notifications/DMs, Composer/Drafts, Digest, AI Summaries/Translation, Media viewer, Settings, and in-app `XWebScreen`.

## Release Pipeline

- `.github/workflows/ci.yml` — Runs unit tests and builds a debug APK on PRs and pushes to `main` (Node 24 actions).
- `.github/workflows/release.yml` — Runs unit tests, injects ephemeral signing credentials from GitHub Secrets (`SIGNING_KEY_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) or falls back to `debug.keystore.base64`, builds signed `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal` release APKs (`-PenableAbiSplits=true`) with `SHA256SUMS.txt`, cleans up signing files, and publishes a GitHub Release on `v*` tags.
