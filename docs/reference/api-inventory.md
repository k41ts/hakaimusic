# API inventory — YMusic reference

Three distinct claims are kept apart on purpose:

- **In strings** — the literal appears in the APK.
- **Called** — there is call-site evidence (a log line naming the endpoint and its parameter, a
  dedicated builder method, or a reachable code path).
- **Required** — HakaiMusic 1.0 needs it.

| API / endpoint | Method | Caller | Purpose | In strings | Called | Required for 1.0 |
|---|---|---|---|---|---|---|
| `/youtubei/v1/search` | POST | source layer | search + continuation | yes | yes (`"/search query = "`) | yes |
| `/youtubei/v1/browse` | POST | source layer | playlist, channel, home browse | yes | yes (`"/browse browseId = "`, `"/browse continue"`) | yes |
| `/youtubei/v1/player` | POST | source / playback | player response, streaming data | yes | yes (`"/player videoId = "`) | yes |
| `/youtubei/v1/next` | POST | source / player | related, autoplay, playlist watch | yes | yes (`"/next playlistId = "`) | yes |
| `charts.youtube.com/youtubei/v1/browse` | POST | source layer | charts | yes | unverified | no |
| `/youtubei/v1/like/like` | POST | account | like a video/playlist | yes | yes (log strings) | no — no account in 1.0 |
| `/youtubei/v1/like/dislike` | POST | account | dislike | yes | yes | no |
| `/youtubei/v1/like/removelike` | POST | account | remove rating | yes | yes | no |
| `/youtubei/v1/subscription/subscribe` | POST | account | subscribe | yes | yes | no |
| `/youtubei/v1/subscription/unsubscribe` | POST | account | unsubscribe | yes | yes | no |
| `/youtubei/v1/playlist/create` | POST | account | create remote playlist | yes | yes | no |
| `/youtubei/v1/playlist/get_add_to_playlist` | POST | account | add-to-playlist sheet | yes | yes | no |
| `/youtubei/v1/browse/edit_playlist` | POST | account | edit remote playlist | yes | yes | no |
| `/youtubei/v1/account/account_menu` | POST | account | account menu | yes | unverified | no |
| `www.youtube.com/getAccountSwitcherEndpoint` | GET | account | account switching | yes | unverified | no |
| `www.youtube.com/embed` | GET (WebView) | playback | hosts the real player | yes | yes (`Ò.smali`) | yes |
| `raw.githubusercontent.com/Khang-NT/YMusicContents/.../js/*.js` | GET | config | remote injected scripts | yes | unverified | no — our own config host |
| `raw.githubusercontent.com/Khang-NT/YMusicContents/master/v1/translators.json` | GET | config | remote translator table | yes | unverified | no |

## Non-endpoint surfaces

| Surface | Evidence | Required for 1.0 |
|---|---|---|
| `window.ymusicAction(json)` opcodes 0–16 | `res/raw/ymix_js.txt` | yes — our own equivalent |
| `ymixChannelAndroid.postMessage(what, payload, isMainFrame, origin)` | `WebViewYtPlayer$JsInterface` | yes — our own equivalent |
| UMP/SABR segment protocol + `X-Response-Itag` family | dex strings | no |
| ffmpeg CLI invocation (stderr parsed) | dex strings + `libffmpeg.so` | no |
| Firebase Analytics / Remote Config / Messaging | manifest + properties files | never |
| AppLovin ads | manifest + classes | never |

## Notes on method

The literal `youtubei` strings alone would not justify the "Called" column. What does is that the
request builder class keeps a per-endpoint log string that names the endpoint *and* its parameter
(`"/search query = "`, `"/player videoId = "`), which only exists at an actual call site. Rows
marked *unverified* have the URL but no such evidence, and are recorded as strings only.
