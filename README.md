# HakaiMusic

Native Android music client for YouTube content. Kotlin, Jetpack Compose, Media3.
No advertisements, no analytics, no account required.

Built from zero. The YMusic APK was used only as a technical reference — findings are written up in
[`docs/reference/`](docs/reference/), never copied into this codebase.

---

## Build

Requirements: JDK 21, Android SDK with platform 37 and build-tools 37. `local.properties` must point
at the SDK (`sdk.dir=...`).

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:assembleDebug
```

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:testDebugUnitTest :app:lintDebug
```

Release builds are unsigned until `keystore.properties` exists at the repo root with
`storeFile`, `storePassword`, `keyAlias`, `keyPassword`. That file is gitignored.

## Install and run

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:installDebug && adb shell am start -n com.hakai.music.debug/com.hakai.music.MainActivity
```

## Architecture

```
presentation/  Compose screens, view models, navigation, theme
domain/        models, repository interfaces — no Android imports
data/          Room entities/DAOs, repository implementations, mappers
source/        MediaSource abstraction; youtube/ (InnerTube) and fake/ (tests only)
playback/      MediaLibraryService, PlayerManager, engines, WebView bridge
download/      resolver, WorkManager worker, storage
core/          network, config, logging, error model, utils
```

Dependency direction is one way: `UI → ViewModel → Repository → MediaSource / Room`. The UI never
touches YouTube networking or the WebView.

### Playback

Two engines behind one media session:

- **ExoPlayer** (default) plays a stream URL resolved lazily when the item opens, via a
  `ResolvingDataSource` over the internal `hakai://track/<id>` scheme.
- **WebView engine** (fallback) drives the real YouTube player in a headless WebView, implemented as
  a Media3 `SimpleBasePlayer` so the session cannot tell the two apart.

`PlayerManager` starts on ExoPlayer, swaps to the WebView engine when a source-level error says the
resolved URL is unusable, and returns to ExoPlayer on the next item.

The same headless WebView is also the **stream resolver**: it asks the embedded player for its own
player response, so stream URLs arrive already signed and no signature cipher is reimplemented here.
That strategy is documented, with evidence, in [`docs/reference/playback.md`](docs/reference/playback.md).

## Privacy

No analytics, no advertising id, no profiling, no ad SDK. Verified against the release dependency
graph. Library, history and queue never leave the device. Cookies, tokens, authorization headers,
PO tokens and stream URLs are never logged.

## Documentation

| File | Contents |
|---|---|
| [`docs/reference/architecture.md`](docs/reference/architecture.md) | Reference app component map and what HakaiMusic does instead |
| [`docs/reference/playback.md`](docs/reference/playback.md) | The WebView player strategy and full bridge protocol |
| [`docs/reference/youtube-source.md`](docs/reference/youtube-source.md) | InnerTube endpoints, client identity, headers |
| [`docs/reference/downloads.md`](docs/reference/downloads.md) | Download pipeline, schema, ffmpeg decision |
| [`docs/reference/api-inventory.md`](docs/reference/api-inventory.md) | Endpoint inventory: in strings / called / required |
| [`docs/status.md`](docs/status.md) | What is implemented, what is unverified, what is out of scope |

Findings carry confidence labels — **CONFIRMED**, **INFERRED**, **UNKNOWN** — and inferences are
never written as facts.
