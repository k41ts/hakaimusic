# Reference YouTube source — YMusic

Evidence: dex string tables and `smali/öꝋÔ.smali` (the request builder), `smali/Òꝍṍ.smali`
(key harvesting).

---

## 1. Endpoints — CONFIRMED

All base URLs observed as string constants, with `?prettyPrint=false`:

```
https://www.youtube.com/youtubei/v1/search
https://www.youtube.com/youtubei/v1/browse
https://www.youtube.com/youtubei/v1/player
https://www.youtube.com/youtubei/v1/next
https://www.youtube.com/youtubei/v1/browse/edit_playlist
https://www.youtube.com/youtubei/v1/playlist/create
https://www.youtube.com/youtubei/v1/playlist/get_add_to_playlist
https://www.youtube.com/youtubei/v1/like/like
https://www.youtube.com/youtubei/v1/like/dislike
https://www.youtube.com/youtubei/v1/like/removelike
https://www.youtube.com/youtubei/v1/subscription/subscribe?key=
https://www.youtube.com/youtubei/v1/subscription/unsubscribe?key=
https://www.youtube.com/youtubei/v1/account/account_menu
https://charts.youtube.com/youtubei/v1/browse?alt=json&prettyPrint=false
```

The `öꝋÔ` class logs one line per call — `"/search query = "`, `"/browse browseId = "`,
`"/browse continue"`, `"/next playlistId = "`, `"/player videoId = "` — which confirms these are
actually invoked and shows the parameter each one takes.

## 2. Client identity — CONFIRMED

Two client profiles appear in the same builder:

| | WEB | IOS |
|---|---|---|
| `clientName` | `WEB` | `IOS` |
| `clientVersion` | `2.20240509.00.00` | `19.29.1` |
| `osVersion` | — | `17.5.1.21F90` |
| platform | `DESKTOP`, `Macintosh`, `Apple`, `Chrome` `87.0.4280.88`, `10_15_7` | iOS device fields |
| User-Agent | `Mozilla/5.0 (Macintosh; Intel Mac OS X 11_0_1) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/87.0.4280.88 Safari/537.36` | — |

A flag string `" useIOSClient"` selects between them. **INFERRED**: the iOS profile is used for
`/player` where the WEB response is less usable, which is the well-known pattern; the switch itself
is behind obfuscated control flow.

Other context fields observed: `CONN_CELLULAR_4G`, `USER_INTERFACE_THEME_DARK`.

## 3. Keys and session material — CONFIRMED

A hardcoded public WEB key is present:

```
AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8
```

but the app prefers a key scraped from a live YouTube page:

```
(?is)"INNERTUBE_API_KEY"[\s\n]*?:[\s\n]*?"(?<key>[^"]*?)"
INNERTUBE_CONTEXT_CLIENT_NAME['"]?[\s\n]*?:[\s\n]*?["']?(?<value>\d+?)
INNERTUBE_CONTEXT_CLIENT_VERSION['"]?[\s\n]*?:[\s\n]*?['"](?<value>[^'"]+)["']
(?s)(?:X-YouTube-Identity-Token|ID_TOKEN)['"]?[\s\n]*?:[\s\n]*?['"]?...
```

with failure string `"Can't find INNERTUBE_API_KEY"`, cached as `KEY_LAST_INNERTUBE_API_KEY` and
`KEY_LAST_VISITOR_DATA`. So the client version is never stale for long: it is re-read from YouTube.

## 4. Headers — CONFIRMED

```
X-Goog-Api-Key            x-goog-visitor-id
X-Youtube-Client-Name     x-goog-authuser
X-Youtube-Client-Version  x-goog-pageid
x-youtube-identity-token  x-youtube-sts
x-youtube-page-cl         x-youtube-page-label
x-youtube-utc-offset      x-youtube-variants-checksum
X-Google-GFE-Can-Retry
```

The `x-goog-authuser` / `x-goog-pageid` / identity-token headers belong to the signed-in paths
(like, subscribe, playlist edit), which HakaiMusic 1.0 does not implement.

## 5. Response parsing — CONFIRMED (shape only)

The app carries JSON path expressions as literal strings, e.g.

```
rendererContext,commandContext,onTap,innertubeCommand,commandMetadata,webCommandMetadata,url
metadata,lockupMetadataViewModel,metadata,contentMetadataViewModel,metadataRows,*,metadataParts,*,text,commandRuns,*,onTap,innertubeCommand
$commandRuns,*,onTap,innertubeCommand
0onTap,innertubeCommand,reelWatchEndpoint,videoId
```

i.e. a generic path-walker over the renderer tree rather than typed models per renderer. That is a
deliberate resilience choice: YouTube renames renderers often, and a path walker degrades instead of
failing to deserialize.

**How HakaiMusic implements the equivalent**: `kotlinx.serialization` with `JsonElement` traversal
helpers — typed at the boundary we control (our domain models), tolerant in the middle
(`ignoreUnknownKeys`, nullable everything, path lookups that return null instead of throwing).

## 6. Stream URLs — CONFIRMED

`signatureCipher`, `adaptiveFormats`, `streamingData`, `itag`, `lmt` all appear. But per
`playback.md`, the primary supply of *playable* URLs is the WebView player response, not a
reimplemented cipher. **CONFIRMED on device**: the WEB player response contains no usable `url` at all — all 27 formats
for a test track carried `signatureCipher` only. The iOS `/player` route that would have returned
direct URLs is refused today (HTTP 400 `FAILED_PRECONDITION`). Playable audio therefore comes from
the WebView player itself; see `docs/reference/playback.md` §7.

## 7. Confidence summary

| Claim | Confidence |
|---|---|
| The four core endpoints exist and are called | CONFIRMED |
| WEB client identity and version string | CONFIRMED |
| API key harvested from a live page and cached | CONFIRMED |
| iOS client profile exists in the builder | CONFIRMED |
| iOS client is used specifically for `/player` | **FALSIFIED on 2026-08-31** — an iOS-profile `/player` call now returns HTTP 400 `FAILED_PRECONDITION`, with and without an API key. Whatever the reference build did, that route is closed today. |
| Exact request body JSON per endpoint | UNKNOWN — bodies are assembled in obfuscated smali |
| Whether signed-in endpoints are reachable anonymously | UNKNOWN |
