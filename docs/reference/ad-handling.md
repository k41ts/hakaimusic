# Ad handling — where YouTube ads come from, what YMusic does, and what HakaiMusic needs

Investigated 2026-08-31 against `4498_ymusic_arm64.apk` (`com.kapp.youtube.final`, versionCode 4498).
Method: `unzip` + `strings` + `baksmali 3.0.9` disassembly of `classes.dex` / `classes2.dex`, the
plaintext JS shipped in `res/`, the scripts YMusic downloads at runtime, and live InnerTube
`/player` requests.

Every claim is labelled **CONFIRMED** (a literal quoted from something read, or a request actually
made), **INFERRED** (observation plus a stated bridge), or **UNKNOWN**.

---

## 0. Headline

**YMusic does not solve ads by choosing a different InnerTube client.** **CONFIRMED**: neither dex
contains `ANDROID_VR`, `ANDROID_TESTSUITE`, `TVHTML5`, `IOS`, `ANDROID_MUSIC` or `WEB_REMIX`
anywhere. The only client identities in the app are `WEB` and `WEB_EMBEDDED_PLAYER` — the bundled
YMix script `res/-x.txt` contains the literals `clientName:"WEB"`, `clientNameId:1`, and
`FAKE_CLIENT_VER:"2.20251009.00.00"`. YMusic runs the real web player and filters what it is fed.

**HakaiMusic's new direct-client path removes the ads structurally, but not as reliably as it
looks.** With `ANDROID_VR` the ad placement keys really are absent and the URLs really are plain —
but on this machine **one request out of eight succeeded**; the other seven returned
`playabilityStatus.status = LOGIN_REQUIRED`, reason `"Sign in to confirm you're not a bot"`.
The WebView fallback is therefore likely to be the common path, not the rare one, until that is
solved. §4 and §5 give the numbers.

---

## 1. Which ads does HakaiMusic surface, and on which path?

**INFERRED — in-player ads produced by the watch page's own player, on the WebView fallback path
only.**

Bridged from three facts. `docs/reference/playback.md` §7 and `docs/status.md` record that audio came
from the WebView playing `https://www.youtube.com/watch?v=<id>`. `YouTubeWebViewHost.createWebView()`
never attaches the WebView to a window, so no overlay could be seen or clicked. What is left is the
audio `player_ias` emits — which is exactly where YouTube splices ads, driven by `adPlacements` /
`adSlots` / `playerAds` in the player response.

On the new `DirectStreamResolver` path there is no page player at all: ExoPlayer reads a
`videoplayback` URL directly. Nothing can splice an ad into it. **CONFIRMED** for the one video that
was successfully fetched (§4).

**UNKNOWN:** whether a companion renderer is also built in the detached DOM. It cannot be heard or
seen, so it is not the user-visible problem either way.

---

## 2. What YMusic actually does, layer by layer

The layer that does the work is **PlayerResponse sanitisation**, reached through **JS injected into
the main document**, and sequenced by a **blanket `.js` block with a magic-parameter escape hatch**.

### 2.1 Advertising SDK — not relevant

**CONFIRMED.** `classes.dex` contains AppLovin MAX
(`Lcom/applovin/mediation/MaxDebuggerAdUnitDetailActivity;`), Firebase, and
`play-services-ads-identifier.properties`. These are YMusic's own monetisation and analytics.
Nothing here touches YouTube's ads.

### 2.2 WebView request interception — a blanket `.js` 404

**CONFIRMED.** The `WebViewClient` for `WebViewYtPlayer` is the obfuscated class `LÒȍꝋ;`
(`.super Landroid/webkit/WebViewClient;`). Its `shouldInterceptRequest` has exactly four branches,
in order:

1. **URL equals `"https://www.youtube.com/embed"`** — fetch the HTML over OkHttp with
   `CacheControl.FORCE_NETWORK`, then rewrite it:
   - `(?i)http-equiv\s*=\s*"Content-Security-Policy"` → `origin-csp` (the page CSP is defused);
   - insert, after `(?i)<\s*(head|body)[^>]*>`, an inline script setting `window.ymusicSessionId`,
     `window.isAndroid = true`, `window.androidOsVer`, `window.mainAppVer = 4498`,
     `window.enablePlayerCache`, then extra JS from `GeneralConfig` and **the YMix player script**
     (config fields `ymixJsSrc` / `ymixJsVer`, bundled fallback in `res/-x.txt`);
   - strip every `<link[^>]*?as="script"[^>]*>` preload tag.
2. **URL contains `/ymusicForward` or `/api/timedtext`** — proxy natively: read `url`, `method` and
   base64 `body` query parameters, replay through OkHttp, stream back. YMix's escape from the page's
   network sandbox.
3. **URL contains `soundtouch.js`** — serve YMusic's own copy (`text/javascript`, 200 OK).
4. **URL matches `.*\.js([?#].*)*$` and does NOT contain `_doNotBlock=42`** — return
   `WebResourceResponse("text/plain", null, 404, "Not found", null, <empty stream>)`.

Otherwise `super.shouldInterceptRequest`.

The block is **not** a curated list — it is every JavaScript file on every host. **CONFIRMED**:
`grep -w` for `doubleclick`, `remote.js`, `endscreen.js`, `annotations_module.js`,
`player_remote_ad.vflset`, `adPlacements`, `adSlots`, `playerAds` and `MutationObserver` returns zero
matches across both dex string pools.

### 2.3 `_doNotBlock` — the allow/deny policy in full

**CONFIRMED**, and the two halves match. Native, in `LÒȍꝋ;->shouldInterceptRequest`:

```
const-string v0, "_doNotBlock=42"
invoke-static {v2, v0, v7}, LÒоο;->ỡ(Ljava/lang/CharSequence;Ljava/lang/String;Z)Z
move-result v0
if-nez v0, :cond_1f8      # contains it -> fall through to super, i.e. allowed
```

JS, in `res/-x.txt` (webpack module 190):

```js
{ WV_CHANNEL:{FORM_NAV:"webview_form_nav"},
  MAGIC_JS_QUERY:{NAME:"_doNotBlock",VALUE:"42"},
  FAKE_CLIENT_VER:"2.20251009.00.00" }
```

Policy: **deny every `.js` the page requests for itself; allow only the `.js` YMix re-requests under
its own control**, marked `?_doNotBlock=42`.

### 2.4 `player_ias.vflset` — blocked, then re-fetched and re-injected

**CONFIRMED.** The main player script is neither exempted nor left dead. `res/-x.txt` patches script
insertion:

```js
var l = Element.prototype.appendChild;
Element.prototype.appendChild = function(n){ return n instanceof HTMLScriptElement && a(n), l.apply(this, arguments) };
var c = Element.prototype.insertBefore;
Element.prototype.insertBefore = function(n){ return n instanceof HTMLScriptElement && a(n), c.apply(this, arguments) };
new MutationObserver(function(n){ n.forEach(function(n){ if("childList"===n.type) for(var r=n.addedNodes,t=0;t<r.length;t++){ var e=r[t]; e instanceof HTMLScriptElement && a(e) } }) })
  .observe(document,{childList:!0,subtree:!0});
```

Every `<script>` is caught, fetched by YMix with the magic parameter, pushed through
`transformScript`, and re-inserted:

```js
this.transformScript = function(n,r,t){
  r && r.indexOf("/base.js") > -1 && (_this.baseJsUrl = r);
  var e = n;
  for (var i=0;i<_this.scriptTransformers.length;i++){ e = (0,_this.scriptTransformers[i])(e, r) }
  return _this.trustedTypes.createScript(e)
}
```

So: **blocked on the page's own request, then re-fetched and transformed by YMix.** The player still
runs. `scriptTransformers` starts empty; the bundled script registers exactly one (§2.6).

### 2.5 DOM modification — cosmetic, and on the browsing surfaces only

**CONFIRMED.** YMusic downloads three scripts at runtime; the URLs are dex literals:

```
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/disable_spf.js
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/inject_watch.js
https://raw.githubusercontent.com/Khang-NT/YMusicContents/debug/v1/js/inject_ytmusic.bin.js
```

All three were fetched and read. `inject_watch.js` injects CSS hiding `#player-container-id`,
`ytm-promoted-sparkles-web-renderer { display:none !important }` and
`ytm-companion-ad-renderer { display:none !important }`. `inject_ytmusic.bin.js` mocks out the
`music.youtube.com` player UI and scrapes `/youtubei/v1/next`. Two of them do hide ad renderers — but
only visually, on the `m.youtube.com` / `music.youtube.com` browsing WebViews. **Neither touches
`adPlacements`, `adSlots`, `playerAds`, nor the playback player.** Not the mechanism.

### 2.6 PlayerResponse sanitisation — this is the mechanism

**CONFIRMED**, in `res/-x.txt`. The sanitiser is `function c(n)`. It builds a separate copy for
YMusic's own use, then **mutates the original in place**:

```js
var h = Object.assign({}, n);
// ... h.streamingData deciphered via window.ymixSigDe / window.ymixNDe, captions given a pot= token ...
r.cachePlayerResponse(h),
  delete n.adPlacements,
  delete n.adSlots,
  delete n.playerAds,
  n.annotations = [],
  delete n.endscreen,
```

`h` is the harvested copy. `n` continues on to the page's player. Answering the question directly:
**both, deliberately** — harvest a deciphered clone, and strip the ad fields from the object the
player consumes.

Wired into both entry points a player response has:

1. **The inline bootstrap**, via the one registered script transformer:

```js
r.registerScriptTransformer(function(n,r){
  if (null==r && n.includes("var ytInitialPlayerResponse")) {
    var t = "transformInitPlayerRes";
    window[t] = c;
    n = n + ";\n" + "ytInitialPlayerResponse = window.".concat(t,"(ytInitialPlayerResponse);")
  }
  return n
});
```

2. **XHR**, via a proxied `XMLHttpRequest` whose handler tests the URL with
   `function o(n){ return n && /\/player(\?|$)/.test(n) }` and rewrites the response:

```js
var r = "json"===i.responseType ? i.response : JSON.parse(i.responseText);
r = c(r),
Object.defineProperty(i,"response",{ value:"json"===i.responseType ? r : JSON.stringify(r), configurable:!0 })
```

The blanket `.js` block exists to guarantee no page script runs before these hooks are installed. It
is a *sequencing* device, not the ad filter.

### 2.7 Player configuration — a secondary touch

**CONFIRMED.** `function f(n)` mutates the outgoing `/player` **request**:

```js
n.racyCheckOk = !0, n.contentCheckOk = !0,
i(n, "playbackContext.contentPlaybackContext.isInlinePlaybackNoAd", !0);
```

plus po-token injection and `delete n.serializedThirdPartyEmbedConfig`. `isInlinePlaybackNoAd` asks
the server not to attach ads at all. **UNKNOWN** how much it contributes alone; §2.6 makes it
redundant either way.

### 2.8 Context, not ad handling

**CONFIRMED.** YMusic also ships a downloadable native extraction plugin
(`Lextractorplugin/glennio/com/internal/api/ie_api/ytvideo/worker/utils/YTSignatureDecoder$SignatureDecodeException;`),
a UMP/SABR source (`Lcom/kapp/youtube/player2/UmpDecoderSource$UmpRedirect;`) and
`libnative_functions.so`. That is the download and offline path, not ad handling.

---

## 3. Why YMusic's blocking is not portable

The risk test on the WebView fallback path is **"does the watch page's own player need this to
produce audio?"** — because there, the page's player *is* the audio source.

| Resource YMusic 404s | Needed by the page's player? | If HakaiMusic blocked it |
|---|---|---|
| `player_ias.vflset/.../base.js` | **Yes — it is the player** | Playback dies. YMusic survives only via the `_doNotBlock=42` re-fetch; HakaiMusic has no such machinery. |
| `desktop_polymer.js`, `spf.js`, watch-page app JS | Yes — builds `#movie_player`, which `hakai_bridge.js` waits for via `document.getElementById("movie_player")` | The bridge never attaches; `waitForPlayer` times out at 120 attempts. |
| `remote.js`, `endscreen.js`, `annotations_module.js` | No | Probably safe, but **YMusic names none of them**. Not the mechanism. |
| every other `.js` | Varies | Not separable without YMix's re-fetch layer. |

**Blanket or selective `.js` blocking must not be attempted in HakaiMusic.** It is fatal to both the
resolver and to fallback playback.

---

## 4. The direct-client path — measured

Live `POST https://www.youtube.com/youtubei/v1/player?prettyPrint=false`, client
`ANDROID_VR` / `1.60.19` with `deviceMake: "Oculus"`, `deviceModel: "Quest 3"`,
`androidSdkVersion: 32`, VR User-Agent. Eight requests across six video ids.

**CONFIRMED — the one success, `dQw4w9WgXcQ` (3:33, monetised official music video):**

- `playabilityStatus.status = "OK"`;
- 26 adaptive + 1 progressive format, **27 of 27 carrying a plain `url`**, 4 audio-only;
- top-level keys: `responseContext, playabilityStatus, streamingData, playbackTracking, captions,
  videoDetails, playerConfig, storyboards, trackingParams, attestation, adBreakHeartbeatParams`;
- **`adPlacements`, `adSlots` and `playerAds` are all absent.**

**One correction to the structural claim.** It is not true that ad-related keys are absent entirely:
`adBreakHeartbeatParams: "Q0FBJTNE"` is present at top level even in the OK response. **INFERRED**
that it is harmless here: it is an opaque heartbeat token, carries no creatives and no cue points,
and is only meaningful to a player that reads the player response — which ExoPlayer never does. It
does not put an ad in the audio. But "the ad keys are not even present" should be narrowed to "the
three placement keys are not present".

**The reliability finding, and it is the important one. CONFIRMED:** only the **first** request of
the session returned `OK`. The other seven — `kJQP7kiw5Fk`, `JGwWNGJdvx8`, `fJ9rUzIMcZQ`,
`OPf0YbXqDm0`, `9bZkp7q19f0`, and repeat attempts — all returned:

```json
{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you’re not a bot","contextParams":"Q0FFU0FnZ0I="}
```

Reusing the `visitorData` minted by the successful response (520 chars, passed in
`context.client.visitorData`) did **not** clear it. **INFERRED**: `ANDROID_VR` without a valid
`poToken` is bot-checked quickly and per-IP, not per-video. Whether a warmed `visitorData` obtained
from a `/visitor_id` call, or a real `poToken`, restores it is **UNKNOWN** — not tested.

Consequence for the ad question: the direct path removes ads *when it works*, but on this evidence it
will frequently not work, and each failure lands on the WebView fallback, which still plays the watch
page and still surfaces ads. The structural fix is real but partial.

**UNKNOWN — questions 1 asked and I could not answer:** whether the `ANDROID_VR` response carries
placement keys for a long (>10 min) monetised video or for a topic-channel "Provided to YouTube by"
art track. Every attempt after the first was bot-checked, and the search endpoint needed to find an
art-track id was not reachable. The claim currently rests on **one** video.

Recipe to close it, run from an IP that is not yet flagged, one request per id with a pause between:
issue the `ANDROID_VR` `/player` call for (a) a >10-minute monetised upload, (b) an art track from a
`- Topic` channel, (c) a track from a small monetised channel, and assert
`set(resp) & {"adPlacements","adSlots","playerAds"} == set()` alongside
`playabilityStatus.status == "OK"`. Anything else and the structural claim needs qualifying.

---

## 5. Fallback-only mitigation

Scoped strictly to the residual case: `DirectStreamResolver` fails, `FallbackStreamResolver` hands
over to `WebViewStreamResolver`, and the watch page plays in the WebView. On current evidence (§4)
this case is not rare.

Deleting `adPlacements`, `adSlots` and `playerAds` touches none of `playabilityStatus`,
`videoDetails` or `streamingData`. `YouTubeWebViewHost.RawPlayerResponse.toJsonObject()` forwards
only those three fields, so the harvest is byte-identical before and after. YMusic ships exactly this
deletion in production against a live player — direct evidence that the player tolerates it.

The obstacle is **timing**. `hakai_bridge.js` is injected from `onPageFinished`:

```kotlin
override fun onPageFinished(view: WebView, url: String) { ... scope.launch { injectBridge(view) } }
```

By then `ytInitialPlayerResponse` is assigned and the player has very likely issued its
`/youtubei/v1/player` XHR. Injection order — not the deletion — is where the risk is.

**Proposal, lowest risk.** A small, separate asset (e.g. `hakai_sanitizer.js`), injected at document
start via `androidx.webkit.WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("https://www.youtube.com"))`,
guarded by `WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)`. If the feature
is absent, skip it and behave exactly as today — so the failure mode is "ads come back", never
"playback breaks". The script, everything in `try/catch` falling through to the original:

- `function sanitize(r){ if(r){ delete r.adPlacements; delete r.adSlots; delete r.playerAds; } return r; }`
- wrap `XMLHttpRequest.prototype.open` to remember the URL; on `loadend`, if it matches
  `/\/player(\?|$)/`, parse, sanitize, and
  `Object.defineProperty(xhr,"response",{value:…,configurable:true})` — YMusic's shape from §2.6,
  minus the deciphering HakaiMusic does not need;
- wrap `window.fetch` for the same pattern;
- `Object.defineProperty(window,"ytInitialPlayerResponse",{configurable:true,get(){return v},set(x){v=sanitize(x)}})`
  to cover the inline bootstrap without rewriting any script.

It never reads or writes `streamingData` and never blocks, delays or rewrites a response body other
than the three deleted keys, so it cannot break
`WebView Resolver → PlayerResponse → streamingData → ExoPlayer`, nor the fallback engine's own audio.

Keep it **out of** `hakai_bridge.js`: the bridge runs 500 ms poll timers and must keep being injected
at `onPageFinished`. Keep it bundled-asset-only — the `ConfigProvider.fetchVerifiedBridgeScript()`
remote path should not govern it, so a config fetch failure cannot leave the page half-patched.

Higher-risk alternative, only if the feature check fails on target devices: YMusic's §2.2 approach —
override `shouldInterceptRequest`, fetch the watch page over OkHttp, neutralise the CSP `<meta>`,
splice the sanitiser after `<head>`. That puts HakaiMusic in the business of proxying the main
document: cookies, redirects, consent interstitials, `Content-Encoding`, charset.

**Not recommended:** any `.js` blocking (§3, fatal); porting YMix's script-transformer layer (it
exists only to make blanket blocking survivable); sanitising in `WebViewStreamResolver` or in the
bridge's `PLAYER_RESPONSE` payload (that is the harvested copy, not what produces sound); adblock
libraries, EasyList or domain blocking — out of scope by direction, and **CONFIRMED** YMusic uses
none of them.

---

## 6. Open questions

- **UNKNOWN** whether `ANDROID_VR` ever returns placement keys for other video classes (§4). One
  video is not a proof.
- **UNKNOWN** whether a warmed `visitorData` or a real `poToken` clears the
  `"Sign in to confirm you're not a bot"` wall. This determines how often the fallback runs, and
  therefore how much §5 matters.
- **UNKNOWN** whether the remote `ymixJsSrc` build registers `scriptTransformers` beyond the one
  bundled in `res/-x.txt`. Only the bundled fallback was read.
- **UNKNOWN** how much `isInlinePlaybackNoAd` (§2.7) contributes alone.
- Nothing in §5 has been run on a device.
