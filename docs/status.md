# Status — what is built, what is unverified

Written 2026-08-31. Kept honest on purpose: the difference between *implemented* and *verified on a
device* matters more here than a tidy checklist.

---

## Verified on this machine

| Check | Result |
|---|---|
| `:app:testDebugUnitTest` | 79 tests, 0 failures |
| `:app:lintDebug` (`warningsAsErrors = true`) | clean |
| `:app:compileDebugKotlin` | clean, no warnings |
| `:app:compileDebugAndroidTestKotlin` | clean |
| `:app:assembleDebug` | `app-debug.apk`, 25.7 MB |
| `:app:assembleRelease` (R8 full mode + resource shrinking) | `app-release-unsigned.apk`, 3.1 MB |
| Ads / analytics in `releaseRuntimeClasspath` | none — zero matches for firebase, admob, applovin, play-services, crashlytics |
| Room schema export | `app/schemas/…/1.json` present |

## Verified on a real device — 2026-08-31

Infinix X6853, Android 15 (SDK 35), WebView 151.0.7922.200.

| Check | Evidence |
|---|---|
| App installs and launches | `com.hakai.music.debug` |
| Deep link routes and starts playback | `am start -a VIEW -d "https://www.youtube.com/watch?v=..."` reaches the player |
| Resolver reaches the player response | `PLAYER_RESPONSE keys=[playabilityStatus, videoDetails, streamingData]`, `playability: OK`, 26 adaptive + 1 progressive format |
| Engine fallback fires | `[PLAYER] falling back to WebView engine after ERROR_CODE_IO_UNSPECIFIED` |
| **Audio actually plays** | `dumpsys audio` → `AAudio ... state:started usage=USAGE_MEDIA 48 kHz stereo` from the app uid; Chromium holds audio focus |
| Lock-screen / notification controls, pause, skip | reported working by the user before this session, unchanged after |

Playback of a YouTube track is served by the **WebView engine**, not ExoPlayer — see
`docs/reference/playback.md` §7 for why, with evidence. ExoPlayer remains primary and is tried first
for every item; it serves local and downloaded files.

## Still not verified

Nothing below has been observed running.

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:installDebug && adb shell am start -n com.hakai.music.debug/com.hakai.music.MainActivity
```

Manual checklist still outstanding:

- [ ] search returns results, pagination loads more on scroll
- [ ] first sound within the 2 s warm target (currently ~6 s cold: the page has to load before the
      engine swap can happen)
- [ ] press Home — audio continues
- [ ] screen off — audio continues
- [ ] Bluetooth headset controls, headset unplug pauses
- [ ] incoming call pauses, then resumes
- [ ] rotate the device — playback and queue survive
- [ ] kill and reopen the app — queue restores at the right position
- [ ] skipping through a queue keeps playing the *right* track (preload was disabled because it
      hijacked the current video; queue advance needs its own pass)
- [ ] download a track, then play it in airplane mode
- [ ] TalkBack pass over Home, Now Playing, Queue
- [ ] font scale 200% — no clipped or unreachable controls

```bash
cd E:/coding/personal/HakaiMusic && ./gradlew :app:connectedDebugAndroidTest
```

## Implemented

- Compose UI, Material 3, monochrome dark and light schemes, pixel display face, waveform seek bar
- Navigation: Home, Search, Search Results, Now Playing, Queue, Library, Playlist, Channel,
  Downloads, Settings, with loading / empty / error / offline / content states throughout
- Room: tracks, playlists, playlist_tracks, favorites, history, queue, downloads, settings —
  explicit migrations only, schema exported, no destructive fallback
- `MediaLibraryService` + `MediaSession`, foreground playback, audio focus, becoming-noisy handling,
  Android Auto browse tree (Favorites, History)
- Two engines behind one session: ExoPlayer with lazy stream resolution, headless WebView engine as
  the fallback, `PlayerManager` swapping between them
- WebView bridge: session-scoped, single `postMessage` channel, opcode commands, validated payloads,
  callbacks marshalled onto the player looper before touching state
- InnerTube source: search with continuation, browse, next, player; client key and version scraped
  from a live page with a baked-in fallback; renderer-tree scanning parser
- Retry with exponential backoff and jitter, permanent failures never retried, per-source circuit breaker
- Downloads: WorkManager, HTTP Range resume, pause / cancel / retry, process-death recovery,
  free-space check, partial-file sweep, Room index
- Config: baked default, Room-cached, versioned, validated, SHA-256 verification before any remote
  script is injected
- Deep links: youtube.com, m., music., youtu.be, `hakaimusic://` — strict validation, 18 tests

## Deliberately out of scope for 1.0

| Thing | Why |
|---|---|
| UMP / SABR segment protocol | The reference app implements it; reproducing it is a large native-scale effort, and the WebView engine now carries playback outright. |
| ffmpeg | A 2.6 MB native blob for a mux step we have not proven we hit, and upstream `ffmpeg-kit` distribution is discontinued. Progressive audio needs no mux. |
| Signed-in features (like, subscribe, remote playlists) | Requires account handling the product does not ask for. |
| Native hooking (bytehook / shadowhook) | Present in the reference app; no legitimate need here. |

## Known risks

1. **InnerTube changes without notice.** Search or playback can break on YouTube's schedule. The
   blast radius is confined to `source/youtube/`.
2. **PoToken / attestation.** If stream URLs start requiring a token the embedded player mints, the
   WebView path is where that gets solved. Whether the current resolver clears it is **unproven
   until it runs on a device**.
3. **Search-filter `params` tokens** are pinned opaque strings. They are stable in practice but not
   derivable, so a change there fails the filtered searches specifically.
4. **The WebView is the single point of failure for YouTube playback**, now confirmed rather than
   suspected: the WEB player response is cipher-only, so ExoPlayer has no URL to play and the audio
   comes from the page. That is the same bet the reference app makes.
5. **Cold start to first sound is ~6 s**, because the watch page must load, the resolver must fail,
   and the engine must swap. Warming the WebView earlier is the obvious lever and has not been done.
