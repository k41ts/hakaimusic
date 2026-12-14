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

## Publishing an update

Installed apps update themselves from GitHub Releases: they look for a newer release when they
open (at most every six hours) and from Settings > App updates, download the APK, check its
SHA-256, and hand it to Android's installer.

```bash
scripts/release.sh --dry-run   # build and show the release notes
scripts/release.sh             # publish v1.0.<commit count> with the debug APK
```

The version code is the commit count, so commit and push before releasing. The APK is signed with
this computer's debug key (`~/.android/debug.keystore`), the key the installed apps were signed
with; Android only installs an update signed with the same key. Keep a copy of that keystore: if it
is lost, installed apps can no longer be updated and have to be reinstalled.

## Architecture

```
presentation/  Compose screens, view models, navigation, theme
domain/        models, repository interfaces — no Android imports
data/          Room entities/DAOs, repository implementations, mappers
source/        MediaSource abstraction; youtube/ (InnerTube), lyrics/ (LRCLIB), fake/ (tests only)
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

`PlayerManager` starts on ExoPlayer, swaps to the WebView engine when a source-level error says no
usable URL exists, and returns to ExoPlayer on the next item.

On current YouTube the WEB player response is cipher-only — verified on device — so a YouTube track
is played by the WebView engine, while ExoPlayer serves local files and downloads. The measurements
behind that are in [`docs/reference/playback.md`](docs/reference/playback.md) §7.

Volume belongs to one place, `playback/loudness/VolumeController`: it multiplies the track's own
loudness gain — read from the player response's `playerConfig.audioConfig.loudnessDb` — by the
ducking factor, so coming back from a duck restores *that track's* level rather than 1.0.

### Lyrics

Synced lyrics are fetched from LRCLIB, matched locally, and cached in Room. Only the parsed title
and artist leave the device, and only when lyrics are switched on. `LyricsMatcher` is the part that
matters: a candidate has to identify as this song before its quality is scored at all, because a
well-made sheet for the wrong song outscores a rough one for the right song every time.

Titles in kana, hangul and Cyrillic get a Latin reading beside them. Kanji does not — its reading
needs a dictionary, and guessing it merges songs that are not the same. See
[`Romanizer`](app/src/main/java/com/hakai/music/domain/recommendation/Romanizer.kt).

## Privacy

No analytics, no advertising id, no profiling, no ad SDK. Verified against the release dependency
graph. Library, history and queue never leave the device. Cookies, tokens, authorization headers,
PO tokens and stream URLs are never logged.

Two things do leave the device, both stated rather than buried:

- **Lyrics lookups** send the parsed track title and artist to LRCLIB, and only while the **Show
  lyrics** setting is on. No identifier of any kind goes with them, and the answer is cached so the
  same track is not asked about twice. Turning the setting off stops every request.
- **Cloud sync**, when the user signs in, and only then. See
  [`docs/reference/cloud-sync.md`](docs/reference/cloud-sync.md).

## Documentation

| File | Contents |
|---|---|
| [`docs/reference/architecture.md`](docs/reference/architecture.md) | Reference app component map and what HakaiMusic does instead |
| [`docs/reference/playback.md`](docs/reference/playback.md) | The WebView player strategy and full bridge protocol |
| [`docs/reference/youtube-source.md`](docs/reference/youtube-source.md) | InnerTube endpoints, client identity, headers |
| [`docs/reference/downloads.md`](docs/reference/downloads.md) | Download pipeline, schema, ffmpeg decision |
| [`docs/reference/api-inventory.md`](docs/reference/api-inventory.md) | Endpoint inventory: in strings / called / required |
| [`docs/reference/sonora-comparison.md`](docs/reference/sonora-comparison.md) | Sonora (Rust desktop client) side by side, and which of its ideas are worth taking |
| [`web/README.md`](web/README.md) | The web client: Vite + React, InnerTube proxy, IFrame playback, same Firestore schema |
| [`docs/status.md`](docs/status.md) | What is implemented, what is unverified, what is out of scope |

Findings carry confidence labels — **CONFIRMED**, **INFERRED**, **UNKNOWN** — and inferences are
never written as facts.
