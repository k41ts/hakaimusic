# Sonora, compared

Written 2026-09-07. The map below is how the two stood **before** the tenth pass; what changed
since is in [What has been taken](#what-has-been-taken).

[sonorahq/sonora](https://github.com/sonorahq/sonora) is a native desktop music client — Rust, GPUI
(Zed's renderer), GPL-3.0 — that unifies Spotify (via librespot), YouTube Music (via a `ytmusic-rs`
wrapper over yt-dlp) and local files behind one interface. It runs on macOS, Linux and Windows.

It is not a competitor to HakaiMusic and it is not a source of code. Different language, different
toolkit, different playback model, different platform. This document exists for one reason: Sonora
is deep in exactly the places HakaiMusic is shallow, and it is worth knowing which of its ideas are
worth taking and which are not.

Confidence labels follow the convention of the rest of `docs/reference/`. Claims about Sonora are
**CONFIRMED** where its source was read directly and **INFERRED** where they follow from module
names and structure without the file being read line by line. Claims about HakaiMusic were read
from this repository at the date above.

## Licence — read this before taking anything

Sonora is GPL-3.0. HakaiMusic has no LICENCE file at all.

Copying Sonora's code, or transliterating it into Kotlin, would pull HakaiMusic under GPL-3.0.
Everything below is written as *an approach to reimplement from scratch* against independent
sources — the InnerTube player response, ICU, the LRC format, Android platform APIs — not as a port.
Sonora's heuristic constants are quoted as starting points to recalibrate, not as a table to copy.

## The map

| Area | HakaiMusic | Sonora |
|---|---|---|
| Platform | Android, minSdk 26, one Gradle module | Desktop Rust + GPUI, 11 crates |
| Sources | YouTube only — InnerTube `WEB` for discovery, VISIONOS → ANDROID_VR → IOS for streams | Spotify + YouTube Music + local files |
| Music metadata | Parsed out of the title by `TrackIdentity`; artist-vs-uploader resolved heuristically | Talks to YouTube **Music** (`ytmusic::Client::Music`) — real artist and album (CONFIRMED) |
| Playback | Two engines behind one MediaSession: ExoPlayer and a headless WebView | rodio/cpal, one pipeline (CONFIRMED) |
| **Lyrics** | **none** | LRCLIB, NetEase, KuGou, Musixmatch; LRC and TTML; line- and word-level; scoring and quality filtering (CONFIRMED) |
| **Romanisation** | **none** — and cross-script identity is recorded as unsolved in [`../status.md`](../status.md) | Japanese, Chinese, Korean, Cyrillic, Greek, Arabic; per line, timings untouched (CONFIRMED) |
| **Loudness normalisation** | **none** | reads `loudness_db` off the format, applies `10^(-db/20)` with a ceiling (CONFIRMED) |
| Preloading the next track | in the bridge protocol, disabled — it hijacked the playing video | preloads ~10 s before the end (CONFIRMED) |
| Previous button | always jumps — `seekToPreviousMediaItem()` | 3 s window: restart the track first, jump only if you are inside it (CONFIRMED) |
| Shuffle | delegated to ExoPlayer's shuffle order | keeps the source order and restores it when shuffle is turned off (CONFIRMED) |
| Recommendations | a full local engine — three taste horizons, five candidate strategies, ~20 weights, a debug panel | nothing comparable; a simple `suggest()` that appends similar tracks (CONFIRMED) |
| Offline downloads | resumable, HTTP Range, WorkManager, process-death recovery | none (INFERRED — nothing in the crate list) |
| Account sync | Firestore — playlists, listening events, feedback, tombstones | none (INFERRED) |
| Settings | theme, brightness, monochrome artwork, audio quality, account | ~35, including `reduce_motion`, `motion_pace`, `battery_saver`, lyrics scale (CONFIRMED) |
| Localisation | `en`, `id` | 11 languages with a coverage table |
| Themes | Aurora and Monochrome, fixed | user-loadable custom themes |

The shape of it: **HakaiMusic is far deeper at discovery and personalisation** — recommendations,
track identity, offline, sync. **Sonora is far deeper at the act of listening** — lyrics,
romanisation, loudness, breadth of settings. Everything worth taking sits on that second side.

## What has been taken

Items 1, 2, 3, 6 and part of 4 were implemented in the tenth pass — see
[`../status.md`](../status.md) for what was built, what it found, and what has and has not been run
on a device. **Item 5 was not attempted**, for the reason recorded there: it needs renderer shapes
that have to be observed against the live API rather than guessed at.

The sections below are kept as written: they are the reasoning that led to the work, and the
still-open parts (TTML, word-level karaoke, `WEB_REMIX`) are described here rather than anywhere
else.

## Worth taking, ordered by value over effort

### 1. Loudness normalisation from `loudnessDb`

The player response HakaiMusic **already fetches** carries `playerConfig.audioConfig.loudnessDb`
(and `perceptualLoudnessDb`). Sonora reads it and applies `gain = 10^(-db/20)`, capped so it never
amplifies.

`source/youtube/PlayerResponseParser.kt` currently reads `playabilityStatus`, `videoDetails` and
`streamingData` and nothing else. One more field, and every track carries its own levelling number.
Without it, moving between uploaders means moving between volumes.

The honest catch: the ExoPlayer path is easy (`player.volume`), the WebView path is not.
`SET_VOLUME` exists in `playback/bridge/BridgeProtocol.kt:68`, but `WebViewPlaybackEngine` does not
advertise `COMMAND_SET_VOLUME` — which is why ducking is skipped for it as well
(`playback/focus/PlaybackFocusController.kt:171`). YouTube is played by the WebView engine here, so
this only becomes audible once that command is wired through. The same work fixes ducking.

Touches `source/youtube/PlayerResponseParser.kt`, `ResolvedStream` in `source/api/StreamResolver.kt`,
`playback/engines/WebViewPlaybackEngine.kt`, `playback/PlayerManager.kt`, and a toggle in
`core/config/UserPreferences.kt`.

### 2. Previous restarts before it goes back

`playback/MediaControllerPlaybackController.kt:105` calls `seekToPreviousMediaItem()`, which always
jumps. Sonora uses a 3-second window. Media3 already offers it: `seekToPrevious()` plus
`setMaxSeekToPreviousPositionMs(3000)`. One call swapped, one builder line added.

### 3. Romanised aliases in `TrackIdentity`

[`../status.md`](../status.md) records cross-script identity as unsolved: `群青`, `Gunjou`, `Gunjo`
and `BLUE` are one song that shares no text. `TrackIdentity` already has the right mechanism —
`aliasTrackIds`, one track under several normalised names.

Sonora adds a romanised lane beside the original text and never touches the timings. Android offers
`android.icu.text.Transliterator` for free, but it was **not** used: `Any-Latin` reads Han as pinyin
and cannot be told not to, and a domain package with no Android imports is worth keeping. What
shipped is a plain-Kotlin table (`Romanizer`) covering exactly the phonetic scripts, which lets
kanji be refused outright.

What it solves: `YOASOBI「あの夢をなぞって」` meets its romaji upload; Hangul and Cyrillic titles come
along for free.

What it does not solve: kanji. Any general transliterator reads Han as pinyin — `群青` becomes
`qunqing`, not `gunjou`.
Japanese kanji readings need a dictionary, which is exactly why Sonora carries a separate
`japanese.rs` rather than routing everything through `deunicode`. So 群青/Gunjou stays split, and
that is the safe failure — the same reason the artist-plus-duration heuristic was reverted earlier.

Touches `domain/recommendation/TrackIdentity.kt`, with tests alongside the existing ones in
`app/src/test/java/com/hakai/music/domain/MusicFirstQueueTest.kt`.

### 4. Synced lyrics

The largest feature hole here. The valuable part of Sonora's lyrics layer is not the code, it is
**how it decides which result is the right one**:

- Several providers with fallback. LRCLIB is free and needs no key; NetEase and KuGou cover Asian
  catalogue that LRCLIB misses.
- Matching: strip parentheses, brackets and everything after `" - "`; compare case-insensitively on
  alphanumerics only; split artists on `,`, `&` and `;` and match any one of them.
- Duration tolerance: a bonus within 3 seconds, a penalty past 10, and candidates outside the
  threshold discarded outright.
- Scoring: title, artist and album each contribute, synced ranks far above plain, word-level far
  above line-level, and lyrics covering less than ~60% of the song's duration take a heavy penalty
  as truncated.
- Quality filter: reject synced lyrics dominated by repeated-character all-caps shouting.
- Deduplicate across sources by fingerprinting the content.

This lands on top of something HakaiMusic already has. `TrackIdentity` does artist/title splitting,
decoration stripping and aliasing — precisely the input a lyrics matcher needs. The display belongs
in `presentation/screens/player/NowPlayingScreen.kt`.

A first pass is the provider layer, an LRC parser and a line-synced view. TTML and word-level
karaoke are a second pass, not the first.

### 5. The YouTube Music client (`WEB_REMIX`)

Sonora does not guess the artist from the title; it asks YouTube Music. [`../status.md`](../status.md)
already names this as the correct fix for real artist, album and genre metadata, and holds it back
because it touches the source layer. Sonora is evidence that the direction is right — and it is also
what eventually settles 群青/Gunjou, because the metadata carries the song's identity instead of
making the title text carry it.

`source/youtube/InnerTubeClient.kt` already has the client enum and context builder that would hold
`WEB_REMIX` (name id 67, origin `music.youtube.com`) without restructuring anything.

### 6. Cheap, later, one at a time

- **Restore order when shuffle is turned off.** Sonora keeps the source list and re-sorts against it.
- **Preload ~10 s before the end.** HakaiMusic disabled preload because it hijacked the playing
  video; Sonora loads into a separate slot. The same lever also attacks the ~6 s cold start recorded
  in [`../status.md`](../status.md).
- **`reduce_motion` and `motion_pace` settings.** `presentation/HakaiApp.kt` runs 260 ms shell
  animations, and the TalkBack and 200%-font-scale checks are still open on the manual checklist.
- **A startup-screen setting**, and lyrics text scale if lyrics ever ship.

## Not worth taking

- **The spectrum visualiser.** `android.media.audiofx.Visualizer` demands `RECORD_AUDIO`, and it
  would not capture audio coming out of the WebView process anyway. A permission that contradicts
  the README's privacy claim — six permissions, no storage — bought for decoration.
- **MP4 edit-list trimming (`crates/music/src/youtube/trim.rs`).** Sonora parses the `elst` box to
  drop AAC encoder delay. On Android, `Mp4Extractor` and `GaplessInfoHolder` already handle this on
  the ExoPlayer path, and the WebView path cannot be reached at all. Nothing gained.
- **The multi-provider architecture.** Sonora's value is unifying Spotify, YouTube and local files.
  HakaiMusic is deliberately one source; `MediaSource` is already the seam if that ever changes.

## Notes for whoever picks one of these up

- **Loudness** — play two tracks with very different `loudnessDb` back to back, read `PlaybackTrace`
  for the applied gain, confirm no volume jump; turn the setting off and confirm the gain returns to
  1.0.
- **Previous** — press it at 1 s (must go back) and at 10 s (must restart).
- **Romanised aliases** — unit tests pairing a kana title with its romaji upload; on device, a queue
  seeded from a kana track no longer shows the same song twice. Keep a regression test proving kanji
  titles stay **separate**, so pinyin never merges two different songs.
- **Lyrics** — MockWebServer for the providers, unit tests for matching, scoring and the quality
  filter; on device, a track with lyrics, a track without (empty state), and offline behaviour.

The usual gates:

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:testDebugUnitTest :app:lintDebug
```

`:app:lintDebug` already fails on `MissingOnRenderProcessGone` in
`playback/bridge/YouTubeWebViewHost.kt`, recorded in [`../status.md`](../status.md) and unrelated to
anything here.
