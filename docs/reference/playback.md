# Reference playback — YMusic WebView player

Everything here is read out of `res/raw/ymix_js.txt` (the bundled bridge script, 85 KB, webpack
bundle, `ymixVersion: 1769572491095`) and `smali/com/kapp/youtube/player2/`.

---

## 1. The core mechanism — CONFIRMED

YMusic does **not** reimplement YouTube's signature deciphering, `n` parameter transform, or
PoToken minting. It loads the real YouTube player in a headless WebView and drives it:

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

`isMainFrame` and `origin` are passed so native can reject messages from an iframe or a foreign
origin. **INFERRED**: that is their purpose; the check itself lives in obfuscated smali.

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

## 7. Consequences for HakaiMusic

1. A headless WebView is **not optional**. It is the only observed way this app gets playable
   stream URLs. In HakaiMusic it fills two roles: the `StreamResolver` implementation, and the
   fallback `PlaybackEngine`.
2. ExoPlayer stays the primary engine, playing the URLs the resolver produces and all local and
   downloaded files. When a resolved URL is rejected, `PlayerManager` swaps in the WebView engine
   for that item.
3. Our bridge keeps YMusic's proven shape — one `postMessage` channel, numeric opcodes, batch
   command, session-prefixed events — with our own names and a validated payload schema.
4. The UMP/SABR native path is out of scope for 1.0. If direct URLs stop working entirely, the
   WebView engine is the answer, not a SABR reimplementation.
