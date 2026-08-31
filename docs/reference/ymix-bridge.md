# Reference — the YMix native↔JS bridge and signature/n-param handling

Independent re-derivation from the APK. Nothing here is taken from `architecture.md` or
`playback.md`; where this document disagrees with them, §8 says so explicitly.

## Method and tools

| | |
|---|---|
| Target | `C:\Users\User\Downloads\4498_ymusic_arm64.apk`, `com.kapp.youtube.final`, versionCode 4498 |
| Unpack | `unzip` (no apktool, no jadx) |
| Bytecode | `baksmali 3.0.9` (downloaded as a fat jar, `java -jar baksmali.jar d classes.dex`) — 7844 `.smali` files across `classes.dex` + `classes2.dex` |
| JS | `res/-x.txt` (85 677 bytes), a webpack bundle, read directly and re-indented with a local brace/semicolon formatter. Line numbers below refer to that re-indented copy; every quoted snippet is verbatim from `res/-x.txt`. |
| Other assets checked | `assets/` holds only `changelog.html` and `open_source_license.html`. No JS assets. `res/fu.js` is the IAB OMID SDK, `res/Ox.txt` and `res/rU.txt` are unrelated UI scripts. |

Smali identifiers are obfuscated to non-ASCII names; they are quoted as-is.

---

## 1. WebView configuration — CONFIRMED

`com/kapp/youtube/player2/Ò.smali` (the class the source called `WebViewYtPlayer`).

```smali
invoke-direct {v4, v1}, Landroid/webkit/WebView;-><init>(Landroid/content/Context;)V   # line 2656
invoke-virtual {v0, v2}, Landroid/webkit/WebSettings;->setJavaScriptEnabled(Z)V        # v2 = 1
invoke-virtual {v0, v3}, Landroid/webkit/WebSettings;->setMediaPlaybackRequiresUserGesture(Z)V  # v3 = 0
invoke-virtual {v0, v2}, Landroid/webkit/WebSettings;->setDomStorageEnabled(Z)V        # v2 = 1
# SDK_INT >= 26, in try/catch:
invoke-static {v0}, LöỗỠ;->Ő(Landroid/webkit/WebSettings;)V
    -> invoke-virtual {p0, v0}, Landroid/webkit/WebSettings;->setSafeBrowsingEnabled(Z)V   # v0 = 0
invoke-virtual {v4, v0}, Landroid/webkit/WebView;->setWebViewClient(...)   # v0 = new LÒȍꝋ;
invoke-virtual {v4, v0}, Landroid/webkit/WebView;->setWebChromeClient(...)
```

**Loaded URL — CONFIRMED:** `const-string v0, "https://www.youtube.com/embed"` at lines 1141 and
3008, both immediately followed by `WebView->loadUrl`. `"about:blank"` (line 1112) is the teardown
path. There is no `music.youtube.com` and no local page in this class.

**User agent — CONFIRMED (negative):** there is no `setUserAgentString` call anywhere in
`com/kapp/youtube/player2/`. The only `setUserAgentString` in the whole APK is `ȯṍ.smali:439`,
which belongs to the CAPTCHA-resolution dialog (`"Please resolve this Captcha!"`, `"Resolve
Captcha"`) and sets a desktop Mac UA. The player WebView therefore runs on the platform default UA.
The injected JS reads `navigator.userAgent.includes("Macintosh")` into an `isDesktop` flag, which
is consistent with the UA not being forced.

**Headless — INFERRED.** The WebView is constructed programmatically and given an
`addOnAttachStateChangeListener` (line 2926); I did not trace whether it is attached to a visible
container. `setMediaPlaybackRequiresUserGesture(false)` is the setting a headless autoplay host
needs.

---

## 2. How the YMix JS is injected — CONFIRMED

**Not** `evaluateJavascript`, and **not** `onPageFinished`. It is injected into the HTML by
`shouldInterceptRequest`.

`Òȍꝋ.smali` (`extends WebViewClient`), method
`shouldInterceptRequest(WebView, WebResourceRequest) : WebResourceResponse` (line 79). For a
request whose URL matches `"https://www.youtube.com/embed"` (line 160) the client fetches the page
itself over OkHttp and rewrites the body before handing it back:

```smali
const-string v9, "(?i)http-equiv\\s*=\\s*\"Content-Security-Policy\""   # line 505
const-string v9, "origin-csp"                                          # line 514 — CSP meta neutered
const-string v9, "(?i)<\\s*(head|body)[^>]*>"                          # line 530 — injection point
const-string v5, "<link[^>]*?as=\"script\"[^>]*>"                      # line 565 — preloads stripped
```

The injected prelude is a string template, assembled at lines 415–471:

```
\n                                 \n
window.ymusicSessionId = "<sessionId>";
window.isAndroid = true;
window.androidOsVer = <Build.VERSION.SDK_INT>;
window.mainAppVer = 4498;
window.enablePlayerCache = <bool>;
<GeneralConfig.ȍ — extra JS from remote config>
<the YMix bundle>
```

The bundle itself comes from:

```smali
const-string v22, "ymixJsSrc"
const-string v23, "ymixJsVer"
const-wide  v19, 0x19c02bd5f57L      # = 1769572491095
const       v21, 0x7f100004          # fallback raw-resource id
invoke-virtual/range {v16 .. v23}, LÒớ̩;->ǭ(Ljava/lang/String;Ljava/lang/Long;JILjava/lang/String;Ljava/lang/String;)Ljava/lang/String;
```

i.e. *remote-config URL + version, else the built-in resource, whichever is newer*. `0x19c02bd5f57`
= 1769572491095 is the exact value that appears throughout `res/-x.txt` as the bundle version
constant (`window.ymixVersion`, the `ymusic_re_*` cache key version, the `report_error` prefix).

> **CONFIRMED that the built-in bundle is version 1769572491095 and that `res/-x.txt` carries that
> same constant. INFERRED (strong) that `0x7f100004` resolves to `res/-x.txt`** — I did not parse
> `resources.arsc` to prove the id→file mapping; the version match plus the fact that `-x.txt` is
> the only YMix-shaped resource in the APK is the basis.

**Timing:** because the script is spliced into the served HTML immediately after `<head>`/`<body>`,
it runs at document-start, before any YouTube script. That ordering is what makes §3 work.

**Script rewriting hook — CONFIRMED (`res/-x.txt`, module 39 consumer, lines 400–500 of the
re-indented copy).** The bundle then patches `Element.prototype.appendChild`,
`Element.prototype.insertBefore` and installs a `MutationObserver`, and for every `<script>` it:

1. sets `type="script/blocked"` so the browser will not run it,
2. rewrites the URL (`player_es6.vflset` / `player_es5.vflset` / `player_embed*.vflset` →
   `player_ias.vflset`; `google.com/js/th/` → `https://ymusicapp.com/hello/getScript.js?url=…`),
3. drops `/endscreen.js`, `/annotations_module.js`, `/remote.js`, anything with `doubleclick`,
4. re-fetches it by `XMLHttpRequest` with `?_doNotBlock=42` appended
   (`MAGIC_JS_QUERY: {NAME:"_doNotBlock", VALUE:"42"}`),
5. passes the text through `wvApi.transformScript(source, url)` — the transformer chain — and
6. `eval`s the result, preserving `async`/`defer` ordering itself.

`Òȍꝋ.smali` cooperates: a request matching `".*\\.js([?#].*)*$"` that does **not** contain
`"_doNotBlock=42"` is answered with a synthetic 404 `text/plain` `"Not found"` response (lines
1019–1095). So YouTube JS can only ever reach the page through the transformer.

---

## 3. The `@JavascriptInterface` bridge object — CONFIRMED

Registration, `Ò.smali` lines 2931–2944:

```smali
new-instance v0, Lcom/kapp/youtube/player2/WebViewYtPlayer$JsInterface;
invoke-direct {v0, p0}, ...-><init>(Lcom/kapp/youtube/player2/Ò;)V
const-string v1, "ymixChannelAndroid"
invoke-virtual {v4, v0, v1}, Landroid/webkit/WebView;->addJavascriptInterface(Ljava/lang/Object;Ljava/lang/String;)V
```

`WebViewYtPlayer$JsInterface.smali` exports exactly two methods, both carrying
`.annotation runtime Landroid/webkit/JavascriptInterface;` and `Landroidx/annotation/Keep;`:

```java
@JavascriptInterface void postMessage(String channel, String payload, Boolean isMainFrame, String origin)
@JavascriptInterface void remoteDebug(String scope, String payload)
```

`postMessage` marshals onto the main looper (`Looper.myLooper() == getMainLooper()` → run inline,
else `Handler.post`) and dispatches through `com/kapp/youtube/player2/ö.smali`.

> The parameter names above are from the smali `.method` signature plus the null-check strings the
> Kotlin compiler emits (`"channel"`, `"payload"`, `"scope"`). **UNKNOWN:** I found no code in
> `ö.smali` that reads `isMainFrame` or `origin` — they are captured into the `ö` runnable's
> constructor only as `p1`/`p2` (channel, payload); the third and fourth arguments are not
> forwarded. So the claim that they exist for origin validation is not supported by what I read.

### Direction JS → native

`res/-x.txt`:

```js
this.postMsg = function (n, r) {
  if (window.ymixChannelAndroid)
    window.ymixChannelAndroid.postMessage(n, "string" == typeof r ? r : JSON.stringify(r), isMainFrame, window.origin);
  else if (window.webkit?.messageHandlers?.ymixChanelIos)
    window.webkit.messageHandlers.ymixChanelIos.postMessage(n + "|" + JSON.stringify(r));
}
```

Channel names are `"<ymusicSessionId>_<event>"`; the native dispatcher (`ö.smali`) strips the
session prefix (`"$sessionId"`, `substring`) and switches on the suffix. Confirmed channel suffixes,
from the `const-string` table in `ö.smali` cross-checked against `postMsg` call sites in the bundle:

| Channel | Payload keys | Source line in `res/-x.txt` |
|---|---|---|
| `player_res` | `videoId`, `data` | 95 |
| `state_changed` | `newState` ∈ {`ready`,`error`,`ended`,`buffering`,`idle`}, `playWhenReady`, `code`, `message`, `needReset`, `canRetry` | 1033 |
| `progress` | — | 1019 |
| `captions` | `tracks`, `languageCode`, `displayName`, `actualLanguageCode` | 1025 |
| `quality_changed` | `available`, `quality`, `label`, `actual`, `prefer` | 1168 |
| `aspect_ratio` | `width`, `height` | 1086 |
| `next_contents` | `watchNextContents`, `videoId` | 1104 |
| `audio_tracks` | — | 1198 |
| `connected` | `baseJs`, `ymixVersion` | 1211 |
| `po_token` | `poToken`, `time` | 2226 |
| `po_token_v2` | `videoId`, `success`, `token` / `message` | 1303, 1309 |
| `report_error` (no session prefix) | `message`, `extras` | 139 |

### Direction native → JS

One entry point, `Ò.smali` line 2433:

```smali
const-string v2, "window.ymusicAction("
...
invoke-static {p1}, Lorg/json/JSONObject;->quote(Ljava/lang/String;)Ljava/lang/String;
...
invoke-virtual {v0, p1, v1}, Landroid/webkit/WebView;->evaluateJavascript(Ljava/lang/String;Landroid/webkit/ValueCallback;)V
```

so the wire form is `window.ymusicAction("<json-quoted JSON string>")`. The JS side:

```js
window.ymusicAction = function (r) {
  if (!n) return i.reportError("!ready", ...), "error";
  return A(n, JSON.parse(r));
};
```

Opcodes are numeric, keyed `what` (verbatim from the `switch (r.what)` at line 1232):

| `what` | Fields | Meaning |
|---|---|---|
| 0 | `videoId`,`startTimeSeconds`,`loop`,`playWhenReady`,`preferVideoQuality`,`volume`,`speed` | load (`loadVideoByPlayerVars`, after `history.replaceState(…, "/watch?v=<id>")`) |
| 1 | `videoId` | preload (`preloadVideoByPlayerVars(vars, undefined, 60)`) |
| 2 | `playWhenReady` | play/pause |
| 3 | `quality` | set quality |
| 4 | `positionSeconds` | seek |
| 5 | — | stop |
| 6 | `enable` | loop |
| 7 | `languageCode` | caption language |
| 8 | `trackId` | audio track |
| 9 | `visible` | caption visibility |
| 10 | `volume` | volume |
| 11 | `speed`,`pitchSemitones`,`pitchFactor` | rate/pitch (SoundTouch) |
| 12 | `actions[]` | batch — recurses |
| 13 | `videoId` | **request player response** → `addWantedPlayerRes` |
| 14 | — | seek to live head |
| 15 | `scaleMode` | video object-fit |
| 16 | `videoId`,`timeout` | mint PoToken → `po_token_v2` |

Return value is the string `"ok"` or `"error"`.

Also exposed native→JS but not part of the opcode set: `window.ymusicPlayerReport()`,
`window.handleYtInternalLog(level, tag, msg)`, `window.generatePoTokenForVideo(id, timeout)` /
`…Sync(id)`, `window.transformInitPlayerRes(res)`, `window.mainAppVer`, `window.enablePlayerCache`,
`window.customUnplayableError`, `window.sendPlayerLogRecords`.

---

## 4. How `getPlayerResponse()` is reached and `streamingData` handed to native — CONFIRMED

`res/-x.txt`, class `YMixWebViewApi` (module 39), lines 82–127:

```js
this.getCurrentPlayerRes = function () {
  return document.getElementById("movie_player")?.getPlayerResponse();
};

this.postPlayerRes = function (n) {
  var o = n?.videoDetails?.videoId;
  if (o && _this.wantedPlayerRes.has(o)) {
    var u = n.streamingData,
        a = { clientName: "WEB", clientNameId: 1,
              clientVersion: FAKE_CLIENT_VER /* "2.20251009.00.00" */,
              playerJs: _this.baseJsUrl,
              videoDetails: n.videoDetails, microformat: n.microformat,
              playabilityStatus: n.playabilityStatus, streamingData: u,
              captions: n.captions,
              videoPlaybackUstreamerConfig: n.playerConfig?.mediaCommonConfig
                                             ?.mediaUstreamerRequestConfig
                                             ?.videoPlaybackUstreamerConfig };
    _this.postMsg(`${ymusicSessionId}_player_res`, { videoId: o, data: a });
    _this.wantedPlayerRes.delete(o);
  }
};

this.cachePlayerResponse = function (n) { /* caches when playabilityStatus == "OK", 3 min TTL */ };
this.addWantedPlayerRes = function (n) { /* opcode 13: serve from cache, else from #movie_player */ };
```

**The crucial detail — CONFIRMED:** `cachePlayerResponse` is never called with the response the
page is about to play. It is called from the interceptor `c(n)` (line 2137) with `h`, a *deciphered
clone*:

```js
var h = Object.assign({}, n);
if (h.streamingData &&
    (h.streamingData = deepClone(n.streamingData),
     h.streamingData.adaptiveFormats?.forEach(l),
     h.streamingData.formats?.forEach(l),
     h.streamingData.serverAbrStreamingUrl &&
       (h.streamingData.serverAbrStreamingUrl = u(h.streamingData.serverAbrStreamingUrl))), …)
…
r.cachePlayerResponse(h);          // ← the deciphered clone goes to native
delete n.adPlacements; delete n.adSlots; delete n.playerAds; …
return n;                          // ← the original, still-ciphered, goes to the page
```

`c(n)` is reached two ways, both confirmed:

* a script transformer that appends
  `ytInitialPlayerResponse = window.transformInitPlayerRes(ytInitialPlayerResponse);`
  to whichever inline script defines `var ytInitialPlayerResponse` (line 2210),
* an `XMLHttpRequest` `construct` Proxy that, for any URL matching `/\/player(\?|$)/`, replaces
  `response`/`responseText` with `c(JSON.parse(...))` on `loadend` (line 2245 ff.).

So: **the WebView plays the ciphered response; native receives the deciphered one.**

---

## 5. `window.ymixSigDe` / `window.ymixNDe` — CONFIRMED

Defined by module 861, `mockSignatureDecoder`, which is not a mock of anything native — it performs
**source surgery on YouTube's own `base.js`** and hoists two functions onto `window`. Verbatim from
`res/-x.txt` (whitespace re-indented, identifiers unchanged):

```js
function mockSignatureDecoder() {
  var wvApi = arguments[0] ?? window.ymixWvApi;
  wvApi.registerScriptTransformer(function (script, url) {
    if (url?.includes("/base.js")) {

      // --- n-parameter transform -------------------------------------------
      script = cached("ndee", url, script, function () {
        var initStringArray =
              looseRe(/(\w+)=(\[[\s\S]+?"\]),\w+,\s*\w+,\s*\w+,\s*\w+,\s*\w+,\s*\w+/).exec(script)
           || looseRe(/(\w+)=(["'].+?["']\.split\(["'].["']\))\s*,\s*\w+\s*,\s*\w+\s*,\s*\w+\s*,\s*\w+\s*/).exec(script),
            stringArrayValue;
        if (!initStringArray) return wvApi.reportError("init array not found: " + url), [];
        try { stringArrayValue = eval(initStringArray[2]); }
        catch (e) { return wvApi.reportError("eval init array failure: " + url + " " + e), []; }
        if (!Array.isArray(stringArrayValue))
          return wvApi.reportError("invalid init array: " + url), [];

        var nParamDecodeBlock = looseRe(
          /(\w+)\s*=([^=;]+?\(\1\)),\s*\w+(?:\.set|\[\w+\[(\d+)\]\])\((?:("n")|\w+\[(\d+)\],\s*\1)\)/
        ).exec(script);
        if (!nParamDecodeBlock) return wvApi.reportError("n block not found: " + url), [];
        if (nParamDecodeBlock[5] && "n" != stringArrayValue[parseInt(nParamDecodeBlock[5])])
          return wvApi.reportError("invalid n block: " + url + " " + nParamDecodeBlock[0]), [];

        var nparamPlacement = findAll(script, /;\s*((?:\w+\.)+init\s*=\s*function)/, function (n) {
          var r = n[1];
          return "; window.ymixNDe = function (" + nParamDecodeBlock[1] + ") { return "
                 + nParamDecodeBlock[2] + "; }; " + r;
        });
        if (!nparamPlacement.length) wvApi.reportError("n placement not found: " + url);
        return nparamPlacement;
      });

      // --- signature transform ---------------------------------------------
      script = cached("sigdee", url, script, function () {
        var n = findAll(script,
          /\w+\s*=\s*function\s*\(\w+,\s*\w+,\s*\w+\)\s*{.+?(?:\.set|\[\w+\[\d+\]\])\("alr",\s*"yes"\).+?decodeURIComponent.+?encodeURIComponent.+};/,
          function (n) { return "window.ymixSigDe = " + n[0]; });
        if (!n.length) wvApi.reportError("sig block not found: " + url);
        return n;
      });
    }
    return script;
  });
}
```

(`looseRe` = `utils.ZG`, which relaxes every `\w+` in the pattern to `[\w\$]+`; `findAll` =
`utils.Et`; `cached` = `utils.Oy`, which memoises the *edit list* — index/from/to triples — in
`localStorage` under `ymusic_re_ndee_*` / `ymusic_re_sigdee_*` keyed by `{url, ver:1769572491095}`,
and re-derives it when the URL or the bundle version changes.)

### Answers to the sharpened questions

**1. Where do they come from?** `base.js` is fetched at runtime — by the bundle's own XHR
re-fetcher (§2), not by native code — and the two functions are cut out of it **by JavaScript
regex**, then re-inserted into the same `base.js` source as `window.ymixSigDe = <fn>` /
`window.ymixNDe = function (…) { … }` before the patched source is `eval`ed. Nothing is baked into
the APK. The `ndee` patch is anchored at `;<X>.init = function`, so the definition is placed inside
`base.js`'s own scope, where the helper string array and its closures are in scope. **CONFIRMED.**

**2. What do they take and return?** From the two call sites, `res/-x.txt` lines 2112–2133:

```js
function u(n) {                                     // n = a full googlevideo URL
  var [t, e] = n.split("?", 2);
  if (!t || !e) return n;
  var i = new URLSearchParams(e), o = i.get("s");
  if (o && window.ymixSigDe) {
    i.delete("s");
    var u = i.get("sp") || "sig",
        a = window.ymixSigDe("", u, encodeURIComponent(o));   // → returns a URLSearchParams-like
    i.set(u, a.get(u));
  }
  var l = i.get("n");
  return l && window.ymixNDe && (i.set("n", window.ymixNDe(l)), i.set("_nok", "1")),
         t + "?" + i.toString();
}

function a(n) {                                     // n = a signatureCipher / cipher string
  var r = new URLSearchParams(n), t = r.get("s");
  if (t && window.ymixSigDe) {
    r.delete("s");
    var e = r.get("sp") || "sig",
        i = window.ymixSigDe("", e, encodeURIComponent(t));
    r.set(e, i.get(e));
  }
  var o = r.get("url");
  return o && r.set("url", u(o)), r.toString();
}

function l(n) {                                     // n = one format object
  n.cipher          && (n.cipher          = a(n.cipher));
  n.signatureCipher && (n.signatureCipher = a(n.signatureCipher));
  n.url             && (n.url             = u(n.url));
}
```

* `ymixSigDe(baseUrlOrEmpty, spName, encodeURIComponent(s))` → an object with `.get(spName)`
  yielding the deciphered signature. It is YouTube's own three-argument URL-signing function (the
  one that sets `alr=yes` and round-trips through `decodeURIComponent`/`encodeURIComponent`); YMix
  reuses it by passing an empty base URL and reading the resulting param back out. It takes the
  cipher `s` and returns the signature — **not** a whole URL.
* `ymixNDe(n)` → the transformed `n` value. Takes the `n` param, returns the `n` param.

**3. Is the n transform separate, and applied to every URL?** Separate — two independent regex
patches, two independent `window` functions, two independent `if` branches. It is applied to
**every URL that carries an `n` query parameter**, whether that URL came from `format.url` or from
the `url=` inside a `signatureCipher`, plus `streamingData.serverAbrStreamingUrl`. There is no
condition beyond `l && window.ymixNDe`. When it is applied, `_nok=1` is stamped on the URL as a
marker.

**4. Who calls them?** Only the injected JS. **CONFIRMED (negative):** the strings `ymixSigDe` and
`ymixNDe` do not occur anywhere in `classes.dex` or `classes2.dex` — the only `ymix*` strings in the
bytecode are `ymixChannelAndroid`, `ymixJs`, `ymixJsSrc`, `ymixJsVer`, `ymixJsVariables`,
`ymixVersion`, `latestYmixVer`. Native never calls them by `evaluateJavascript`.

**5. Playback or download?** Both, but by different routes. **CONFIRMED:** the deciphered clone
(§4) is what goes over the bridge on `player_res`; the page keeps the ciphered original and lets
YouTube's own player decipher it internally for in-WebView playback. So the harvest handed to native
is a *usable* streaming payload: every format's `signatureCipher` string has had its `s` replaced by
a valid `sig`/`sp` param and its inner `url` n-transformed. Native still has to concatenate
`url + "&" + sp + "=" + sig` — the `url` **field** is still absent, only the `signatureCipher`
**string** was fixed up.

**Boot ordering — CONFIRMED.** `mockSignatureDecoder` is registered unconditionally at bundle
bootstrap:

```js
!function () {
  if (window.self == window.top) {
    var r = new n.P;                                     // new YMixWebViewApi
    Object.defineProperty(window, "ymixWvApi", { value: r, configurable: !0 });
    t(r);                                                // script interception (§2)
    dn(r);
  }
}()

function dn() {
  var n = arguments[0] ?? window.ymixWvApi, t = window.self == window.top, …;
  t && window.location.origin.includes("youtube.com") && (
    …, sn(n),          // the player-response interceptor of §4
    …, (0, u.j)(n),    // u.j === mockSignatureDecoder
    …
  );
}
```

---

## 6. A second, independent decipher path in native code — CONFIRMED

This is not part of the WebView bridge and is easy to conflate with it, so it is called out
separately.

`ÒꝍṎ.smali` is an HTML-scraping extractor (it regexes `ytInitialData` and
`ytInitialPlayerResponse` out of `https://www.youtube.com/watch?v=…&has_verified=1&bpctr=9999999999`).
When it parses a format's `signatureCipher` it calls a **native, table-driven** decoder:

```smali
const-string v7, "sig" / v11, "s" / v13, "sp"
invoke-virtual {v2, v7, v1}, Löổỏ;->ố(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;   # (s, playerUrl)
… .catch Ljava/lang/Exception; …
instance-of v0, v5, Lextractorplugin/glennio/com/internal/api/ie_api/ytvideo/worker/utils/YTSignatureDecoder$SignatureDecodeException;
const-string v8, "Decode signature failed "
```

`öổỏ.ố(s, playerUrl)` (line 9561) does **not** parse `base.js`. It fetches an opcode recipe:

```smali
# öổỏ.Ổ(playerUrl) : JSONObject          (line 10654)
const-string v3, "KEY_YT_DECODE_ARRAYS_V2"        # SharedPreferences cache, array of {___url, sig, n}
const-string v9, "key_decode_array_expire_at_v2"  # TTL
const-string v10, "Updating decode array of "
const-string v7, "/signature/youtube2?playerURL=" # + URLEncoder.encode(playerUrl, "UTF-8")
new-instance v10, Lextractorlibstatic/glennio/com/net/HttpRequest;
invoke-static {}, Lextractorlibstatic/glennio/com/ExtractorLibInitiator;->getCommunicator()…
```

* `"sig"` is a comma-separated list of integers, interpreted by `ố` as:
  `0` → `new StringBuilder(s).reverse()`; negative → `substring(|v|)`; positive → `öổỏ.ο(i, s)`
  (swap). This is the classic yt-dlp opcode encoding, supplied by YMusic's server rather than
  derived on device.
* `"n"` is a JSON array of single-key objects, dispatched by `öổỏ.ổ(n, playerUrl)` (line 11463) on
  keys hashed to `"r"`, `"p"`, `"d"`, `"sw"`, and two more — an n-transform bytecode, again
  server-supplied.

`ÒṐо.smali` shows the two being used together on a URL, and shows the `_nok` handshake:

```smali
Lokhttp3/HttpUrl;->queryParameter("s")      → Löổỏ;->ố(s, playerUrl) → setQueryParameter("signature", …)
Lokhttp3/HttpUrl;->queryParameter("_nok")   → if absent: Löổỏ;->ổ(n, playerUrl) → setQueryParameter("n", …)
const-string v2, "2.20250221.00.00" ; setQueryParameter("cver", …)
```

So `_nok=1`, stamped by `ymixNDe` in the WebView, tells the native layer *"the n param on this URL
is already transformed, do not transform it again"*. The two paths are designed to interoperate.

**UNKNOWN:** the host that `/signature/youtube2` resolves against. The path is relative and the base
is supplied by `ExtractorLibInitiator.getCommunicator()`, which I did not trace. The only
`ymusicapp.com` URL literal in `classes.dex` is `https://sb-mirror.ymusicapp.com`; I have no evidence
that is the one used here.

---

## 7. Signature / n-param classification

| Mechanism | Classification | Evidence |
|---|---|---|
| **`s` → `sig` (signature decipher), WebView path** | **ALWAYS REQUIRED in practice; conditional in code** | The code is conditional (`if (o && window.ymixSigDe)`, per format, only when the format carries `s`). But the coordinator's device measurement — 27/27 WEB formats with `signatureCipher` and no `url` — means the condition holds for every format. There is no branch anywhere in the bundle that produces a playable URL without it. |
| **`n` transform, WebView path** | **ALWAYS REQUIRED wherever `n` is present** | Unconditional other than `l && window.ymixNDe`, applied to `format.url`, to the `url=` inside every `cipher`/`signatureCipher`, and to `serverAbrStreamingUrl`. YMusic treats it as mandatory enough to stamp `_nok=1` so the native side will not redo it. |
| **`s` and `n`, native table-driven path (`öổỏ.ố` / `.ổ` + `/signature/youtube2`)** | **FALLBACK — for the non-WebView extractor only** | Reached from `ÒꝍṎ`, the watch-page HTML scraper, and from `ÒṐо`. It is a second implementation, fed by a server-side recipe rather than by `base.js`, and it is what runs when there is no WebView in the loop. |
| **`ymixSigDe` / `ymixNDe` called from native** | **DOES NOT EXIST** | Neither identifier appears in either dex. |
| **A "no decipher needed" path** | **NONE FOUND** | I found no code path in the bundle or in `ÒꝍṎ`/`ÒṐо` that emits a stream URL without either running a decipher or receiving an already-deciphered one. |

**The reading the coordinator proposed is correct, and the APK supports it:** for the WEB client,
deciphering is not a fallback or a legacy leftover. It is the only mechanism by which YMusic ever
produces a real `https://…googlevideo.com/videoplayback?…` URL, and YMusic implements it twice over
so that both its WebView path and its scraper path have one.

**Consequence for HakaiMusic's `DownloadWorker` — INFERRED (from the above; not measured here):**
with cipher-only formats, `streamResolver.resolve(trackId, ResolvePurpose.DOWNLOAD)` cannot yield a
writable URL until a decipher step exists. YMusic's two options are the two above: hoist
`ymixSigDe`/`ymixNDe` out of `base.js` inside the WebView (no server dependency, breaks whenever
YouTube reshapes `base.js` past the regexes — which is why every one of those regexes has a
`reportError` beside it), or ship a server that publishes opcode recipes per `playerURL`.

---

## 8. Where this contradicts the existing docs

Read independently, three claims in `docs/reference/playback.md` do not survive contact with the
APK. I have not edited that file.

1. **§1: "YMusic does **not** reimplement YouTube's signature deciphering, `n` parameter
   transform, or PoToken minting."** — **contradicted, twice.** Module 861 of the bundle extracts
   and re-exports both transforms as `window.ymixSigDe` / `window.ymixNDe` (§5), and `öổỏ.ố` /
   `öổỏ.ổ` are a full second implementation in native code driven by a `/signature/youtube2` recipe
   (§6). "Reuses YouTube's own functions rather than reimplementing the algorithm" is true of the
   WebView path; "does not decipher" is not.

2. **§7: "the harvested player response feeds its download and SABR pipeline, where
   `libnative_functions.so` and the segment cache do the deciphering."** — **contradicted.** The
   deciphering happens in JavaScript, in the page, *before* `postMessage` (§4): `cachePlayerResponse`
   receives the clone `h` whose formats have already been through `l()`, while the untouched
   original is what the page plays. Whatever `libnative_functions.so` does, the `player_res` payload
   arrives at native already deciphered.

3. **§1: "`isMainFrame` and `origin` are passed so native can reject messages from an iframe or a
   foreign origin. INFERRED."** — **not supported.** `WebViewYtPlayer$JsInterface.postMessage`
   forwards only `p1` (channel) and `p2` (payload) into the `ö` runnable; arguments 3 and 4 are
   dropped at the bridge. If a check exists it is not there. I did not find one elsewhere; treat as
   **UNKNOWN**, not as an inference.

Minor, non-contradictory: this APK's bundle lives at **`res/-x.txt`** (resource id `0x7f100004`),
not `res/raw/ymix_js.txt`. Same 85 677-byte bundle, same `ymixVersion: 1769572491095` — the
resource-name difference is just how this build was flattened.

Two claims I checked and can **corroborate**: the `WEB_EMBEDDED_PLAYER` → `WEB` identity rewrite
(§2 of playback.md) is a real script transformer in the bundle, and the entry URL really is
`https://www.youtube.com/embed`, loaded top-level (§1 above).
