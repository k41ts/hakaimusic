# Reference playback — YMusic WebView player

Everything here is read out of `res/raw/ymix_js.txt` (the bundled bridge script, 85 KB, webpack
bundle, `ymixVersion: 1769572491095`) and `smali/com/kapp/youtube/player2/`.

---

## 1. The core mechanism — CONFIRMED

> **Corrected 2026-08-31.** This section used to claim YMusic does not reimplement signature
> deciphering or the `n` transform. That is **wrong** — see `ymix-bridge.md`, which found two
> separate decipher implementations. What is true is narrower: YMusic does not *write its own*
> cipher, it cuts YouTube's own routines out of `base.js` at runtime and re-invokes them. PoToken
> minting is a separate matter and is still not established.

YMusic loads the real YouTube player in a headless WebView and drives it:

```
PlayerService
   → WebViewYtPlayer            (Ò.smali)
      → WebView loads https://www.youtube.com/embed
         → page rewrites its own history to /watch?v=<id>
         → injected script (ymix_js) attaches to #movie_player
            → window.ymusicAction(json)      native → JS
            → ymixChannelAndroid.postMessage JS → native
```

The bridge object is registered as `window.ymixChannelAndroid` (the same script also supports iOS
via `window.webkit.messageHandlers.ymixChanelIos`, which is why the bundle is shared).

`WebViewYtPlayer$JsInterface` exposes exactly two methods:

```java
void postMessage(String what, String payloadJson, Boolean isMainFrame, String origin)
void remoteDebug(String tag, String message)
```

`isMainFrame` and `origin` are passed. **UNKNOWN** what they are for: the bridge drops both
arguments — only the channel and payload reach the handler — so the origin check this was once
recorded as INFERRED evidence of does not appear to exist. (Corrected 2026-08-31.)

## 2. Client-identity rewriting — CONFIRMED

The embed page identifies itself as `WEB_EMBEDDED_PLAYER`. The script registers a *script
transformer* that rewrites the player JS before it runs:

```js
n.replace(/"(INNERTUBE_CLIENT_NAME|clientName|client.name|interfaceName)"\s*:\s*"WEB_EMBEDDED_PLAYER"/g, '"$1": "WEB"')
n.replace(/"(INNERTUBE_CLIENT_VERSION|clientVersion|innertubeContextClientVersion|interfaceVersion|INNERTUBE_CONTEXT_CLIENT_VERSION)"\s*:\s*"[^"]+"/g, ...)
```

so the embedded player behaves as the full desktop web client.

## 3. Harvesting the player response — CONFIRMED

```js
getCurrentPlayerRes = () => document.getElementById("movie_player").getPlayerResponse()
postPlayerRes = (res) => { ... { clientName: "WEB", clientNameId: 1,
                                 clientVersion: FAKE_CLIENT_VER,
                                 playerJs: baseJsUrl,
                                 videoDetails, microformat, playabilityStatus,
                                 streamingData: res.streamingData } ... }
```

Native asks for a specific video with opcode 13 (`addWantedPlayerRes`), and when the page produces
that player response the script posts it back over the bridge. **This is how YMusic obtains stream
URLs that are already signed** — the URLs come out of YouTube's own player, not out of a
reimplemented cipher.

PoToken: the script patches `serviceIntegrityDimensions.poToken` into outgoing player requests,
calling `window.generatePoTokenForVideoSync(videoId)` when the existing token is missing or shorter
than 20 characters, and exposes an async `window.generatePoTokenForVideo(videoId, timeout)`.
**UNKNOWN**: where `generatePoToken*` is defined — it is not in `ymix_js.txt`, so it is injected by
another script (remote, or produced by BotGuard on the page). The app's user-facing string
`"YouTube Botguard Token expired, please play some video and try again."` implies the token is a
by-product of real playback.

## 4. Native → JS commands — CONFIRMED

`window.ymusicAction(jsonString)` dispatches on a numeric `what`:

| `what` | Command | Payload keys |
|---|---|---|
| 0 | Load | `videoId`, `startTimeSeconds`, `loop`, `playWhenReady`, `preferVideoQuality`, `volume`, `speed` |
| 1 | Preload | `videoId` (validated to be 11 chars); calls `preloadVideoByPlayerVars(vars, undefined, 60)` |
| 2 | SetPlayWhenReady | `playWhenReady` |
| 3 | SetQuality | `quality` |
| 4 | SeekTo | `positionSeconds` |
| 5 | Stop | — |
| 6 | SetLoop | `enable` |
| 7 | SetCaptionLanguage | `languageCode` |
| 8 | SetAudioTrack | `trackId` |
| 9 | SetCaptionVisible | `visible` |
| 10 | SetVolume | `volume` (0..1, scaled to 0..100) |
| 11 | SetSpeed | `speed` (clamped 0.25..2), optional `pitchSemitones` / `pitchFactor` |
| 12 | Batch | `actions[]`, dispatched recursively |
| 13 | RequestPlayerResponse | `videoId` |
| 14 | SeekToLiveHead | — |
| 15 | SetScaleMode | `scaleMode` (0 cover, 1 fill, else contain) |
| 16 | GeneratePoToken | `videoId`, `timeout` |

Return values are the literal strings `"ok"` / `"error"`, so native gets synchronous validation of
every command.

Underlying player API used: `loadVideoByPlayerVars`, `preloadVideoByPlayerVars`, `playVideo`,
`pauseVideo`, `stopVideo`, `seekTo`, `seekToLiveHead`, `setLoopVideo`, `setVolume`,
`setPlaybackRate`, `getAvailableAudioTracks` / `setAudioTrack`, `getPlayerResponse`,
`getPlayerSize`.

## 5. JS → native events — CONFIRMED

Every event name is prefixed with the session id: `` `${ymusicSessionId}_${event}` ``.

| Event | Meaning |
|---|---|
| `_connected` | bridge ready; payload carries `baseJs` and `ymixVersion` |
| `_state_changed` | player state (`buffering`, `idle`, `ended`, …) |
| `_progress` | position ticks, from `onVideoProgress` |
| `_player_res` | the harvested player response incl. `streamingData` |
| `_quality_changed` | quality switch |
| `_audio_tracks` | available audio tracks |
| `_captions` | caption tracks |
| `_aspect_ratio` | video aspect |
| `_next_contents` | autoplay/next suggestions |
| `_po_token`, `_po_token_v2` | PoToken result (`{videoId, success, token|message}`) |
| `report_error` | unprefixed error channel |

The session id in every message is exactly the mechanism our spec asks for: a stale WebView cannot
mutate the state of a newer playback session.

## 6. Remote scripts — CONFIRMED

Additional scripts are fetched from GitHub:

```
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/disable_spf.js
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/inject_watch.js
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/inject_ytmusic.bin.js
https://raw.githubusercontent.com/Khang-NT/YMusicContents/master/v1/translators.json
```

**UNKNOWN**: whether these are hash-verified before injection. HakaiMusic's config layer verifies a
declared SHA-256 before any remote script is injected, per spec §26.

## 7. Device verification — 2026-08-31, Infinix X6853, Android 15, WebView 151

The sections above were established statically. This one is measured, and it overturns part of the
plan that was built on them.

| Finding | Evidence |
|---|---|
| `/embed` loaded top-level in a WebView refuses to configure | player error **153**, `playabilityStatus.status=ERROR`, reason "Video player configuration error" |
| Adding `origin`, `widget_referrer` and a `Referer` header does not fix it | error becomes **152-4**, "This video is unavailable", whose own error screen links to the watch page |
| `https://www.youtube.com/watch?v=<id>` works | `playabilityStatus: OK`, `videoDetails` and `streamingData` present, 26 adaptive + 1 progressive format |
| **The WEB player response carries no directly playable URL** | every one of the 27 formats has `signatureCipher` and no `url`; the resolver logs `FORMATS withUrl=0 audioOnly=0` |
| `loadVideoByPlayerVars` breaks the watch-page player | state goes `1` (playing) → `-1` (unstarted) and never recovers; `loadVideoById` does not |
| `preloadVideoByPlayerVars` on a watch page swaps the playing video | the next queue item took over playback of the current one |
| The WebView player itself plays fine | `state=READY playing=true`, Chromium takes audio focus, `dumpsys audio` shows an `AAudio` track `state:started`, `USAGE_MEDIA`, 48 kHz stereo |

**The consequence is structural.** The reference app does not feed ExoPlayer with YouTube audio —
it plays *inside* the WebView (`WebViewYtPlayer` / `UniPlayerImpl`), and the harvested player
response feeds its download and SABR pipeline. Reading the harvest as a source of ExoPlayer URLs was
a misreading of the static evidence, and the device proved it.

*(Corrected 2026-08-31: this paragraph previously said `libnative_functions.so` and the segment
cache do the deciphering. `ymix-bridge.md` shows the deciphering happens in **JavaScript**, before
`postMessage` — the response handed to native is already deciphered.)*

HakaiMusic therefore reaches audio the same way the reference does: ExoPlayer stays the primary
engine and plays anything with a real URL (local files, downloads), and YouTube streaming falls to
the WebView engine — which is exactly the fallback the engine abstraction was built for.

## 8. Consequences for HakaiMusic

1. A headless WebView is **not optional**, and on current YouTube it is where the audio actually
   comes from, not merely where URLs are found.
2. ExoPlayer stays the primary engine and is tried first for every item. It serves local and
   downloaded files outright; for a YouTube track whose formats are cipher-only the resolver fails
   fast and `PlayerManager` swaps in the WebView engine for that item.
3. Our bridge keeps YMusic's proven shape — one `postMessage` channel, numeric opcodes, batch
   command, session-prefixed events — with our own names and a validated payload schema.
4. The UMP/SABR native path is out of scope for 1.0. If direct URLs stop working entirely, the
   WebView engine is the answer, not a SABR reimplementation.

## 9. The direct client path — measured 2026-08-31

§7 established that the **WEB** player response is cipher-only. That is a property of the client
identity we ask with, not of YouTube, and asking as a different client was measured directly
against the live API:

| Client | `playabilityStatus` | Formats | With a plain `url` |
|---|---|---|---|
| `WEB` | `UNPLAYABLE` | 0 | 0 |
| `ANDROID` / `IOS` (as sent here) | HTTP 400 | — | — |
| `TVHTML5_SIMPLY_EMBEDDED_PLAYER` | `ERROR` | 0 | 0 |
| **`ANDROID_VR` 1.60.19** | **`OK`** | **27** | **27 (4 audio-only)** |

The `ANDROID_VR` response was verified end to end, not just parsed: a range request against the
returned itag 140 URL answered `HTTP 206` with real ISO-BMFF `audio/mp4` bytes, with and without the
VR user agent. The client is refused with HTTP 400 unless the context also carries
`androidSdkVersion`, `deviceMake`, `deviceModel` and `osVersion` — those fields are part of the
identity, not decoration.

Two consequences, both CONFIRMED:

1. **Downloads become possible at all.** `DownloadWorker` needs a concrete URL to write a file, and
   the cipher-only WEB response never had one. Offline playback was blocked at the root, not merely
   unimplemented.
2. **Ads leave the playback path** for tracks this resolves. The audio is a plain audio stream
   opened by ExoPlayer rather than a watch page played inside a WebView, so there is no page player
   for YouTube to insert an ad into. `adPlacements`, `adSlots` and `playerAds` are absent from the
   `ANDROID_VR` response entirely.

### The limit — this is not a universal replacement

Coverage was measured across seven videos and it is **partial**. One resolved; the rest answered
`LOGIN_REQUIRED` with reason *"Sign in to confirm you're not a bot"*. This is per-video attestation,
not rate limiting: the video that works keeps working on repeat requests while the others keep
failing. Harvesting `visitorData` from a live page and sending it both in the context and as
`X-Goog-Visitor-Id` changed nothing — the failures are a **PoToken** requirement (known risk 2 in
`status.md`), and PoToken is not implemented.

So the resolver is a chain, not a swap:

```text
OfflineFirstStreamResolver   local file for a completed download (playback only)
  └── FallbackStreamResolver
        ├── DirectStreamResolver    ANDROID_VR, one HTTP call, no page   ← when attestation allows
        └── WebViewStreamResolver   the existing page path               ← everything else
```

The WebView path from §7 is untouched and still carries every track the direct path is refused.
Nothing that worked before can stop working: the direct resolver only ever adds a faster, ad-free,
downloadable route in front of it.

**The open question is PoToken.** Minting one in the WebView we already run would widen the direct
path from a minority of tracks to most of them, and would make downloads work for those tracks too.
That is the highest-value next piece of work in this area, and it is not done.
