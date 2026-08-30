# Reference architecture — YMusic

Reference build: `4498_ymusic_arm64.apk`, package `com.kapp.youtube.final`.

Method: the APK was decoded with apktool 3.0.3 (smali + resources + manifest). `jadx` 1.5.6 was
tried first and hangs on this machine after `Resetting disk code cache`, so all findings below come
from smali, decoded resources, and the bundled bridge script — not from Java sources.

Confidence labels: **CONFIRMED** = read directly out of the APK. **INFERRED** = a reasonable reading
of the evidence that was not directly observed. **UNKNOWN** = not established.

---

## 1. Process and component map — CONFIRMED

Services declared in the manifest:

| Component | Kind | Notes |
|---|---|---|
| `com.kapp.youtube.player.PlayerService` | service | `foregroundServiceType="mediaPlayback"`, `exported=false`, handles `android.intent.action.MEDIA_BUTTON` |
| `com.kapp.youtube.java.services.PluginDownloadService` | service | download plugin lifecycle |
| `com.kapp.youtube.java.services.TaskManagerService` | service | background task queue |
| `com.kapp.youtube.pulse.PulseService` | service | app-internal heartbeat |
| `androidx.media.session.MediaButtonReceiver` | receiver | media button routing |
| `SquareWidget` / `WideWidget` / `CompactWidget` | receiver | home-screen widgets |

Also present and deliberately **not** reproduced in HakaiMusic: Firebase Analytics / Messaging /
Remote Config, `com.google.android.gms.permission.AD_ID`, and the AppLovin ad SDK.

Permissions of note: `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS`,
legacy `READ/WRITE_EXTERNAL_STORAGE`, plus several HakaiMusic will not request
(`QUERY_ALL_PACKAGES`, `READ_PHONE_STATE`, `ACCESS_COARSE_LOCATION`, `REQUEST_INSTALL_PACKAGES`,
`AD_ID`).

## 2. Playback stack — CONFIRMED

Classes under `com.kapp.youtube.player2`:

| Class | Role |
|---|---|
| `WebViewYtPlayer` (obfuscated body in `Ò.smali`) | headless WebView running the real YouTube player |
| `WebViewYtPlayer$JsInterface` | the `@JavascriptInterface` bridge object |
| `UniPlayerImpl` | unified player facade over the engines |
| `UmpDecoderSource` | UMP/SABR streaming decoder for direct playback |
| `CaptchaWebViewDialog` | surfaces a captcha challenge to the user |
| `HttpResponseCodeException` | HTTP failure type in the playback path |
| `RewindPlaylistManager` | queue history |
| `ui.AudioFocusDialog`, `ui.LocalPlayerView` | audio focus UI, local video surface |

So YMusic runs **two** playback paths: the WebView player, and a native path that speaks
YouTube's UMP/SABR segment protocol (`Sabr cache hit`, `X-Response-Itag`, `X-Head-Seqnum`,
`Parse ump media header failure`, a `segments(itag, lmt, seg_index)` SQLite cache).

See `playback.md` for the bridge protocol.

## 3. Content source — CONFIRMED

All discovery goes through `https://www.youtube.com/youtubei/v1/*` with the **WEB** client identity.
The API key and visitor data are harvested from a YouTube web page at runtime by regex, and cached
under `KEY_LAST_INNERTUBE_API_KEY` / `KEY_LAST_VISITOR_DATA`. See `youtube-source.md`.

## 4. Downloads — CONFIRMED

A separate SQLite database with `HackedDownloads`, `ConversionTasks` and `FormatInfos` tables, plus
a bundled `libffmpeg.so` (2.6 MB) for conversion. See `downloads.md`.

## 5. Native libraries — CONFIRMED

`libffmpeg.so`, `libnative_functions.so`, `libbytehook.so`, `libshadowhook.so`,
`libshadowhook_nothing.so`, `libffconfig.so` (0 bytes).

bytehook/shadowhook are PLT/inline hooking frameworks. **INFERRED**: they are used to intercept
native calls (likely inside the media/ffmpeg layer). HakaiMusic will not use native hooking.

## 6. What HakaiMusic takes from this

| YMusic mechanism | HakaiMusic equivalent |
|---|---|
| WebView running the real YouTube player | `playback/engines/WebViewPlaybackEngine` + `source/youtube` resolver — same idea, our own protocol |
| `UniPlayerImpl` facade over engines | `playback/PlayerManager` selecting a `PlaybackEngine` |
| UMP/SABR native decoder | **not** reproduced in 1.0; Media3 plays resolved progressive streams and local files |
| InnerTube WEB client with harvested key | `source/youtube/InnerTubeClient`, key harvested the same way |
| ffmpeg conversion pipeline | avoided in 1.0 by preferring a progressive audio stream; see `downloads.md` |
| Firebase / AppLovin / AD_ID | removed entirely — product requirement, not a runtime patch |
