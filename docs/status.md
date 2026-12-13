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

## Verified on a real device — 2026-09-02

Infinix X6853, Android 15 (SDK 35). Second implementation pass: track actions, audio focus,
recommendations, themes.

| Check | Evidence |
|---|---|
| Three-dot action menu on Home, Library, Playlist, Search, Channel, Top Daily, Curated | `More actions for <title>` nodes present in the view hierarchy on every reusable track list |
| Tapping the overflow does not start playback | Session stayed idle; the sheet opened naming the exact row tapped |
| Play next | Queue read back as `… Justin Timbrlake (playing) → BARUDAK PHONK TERROR → …` — inserted directly after the current item, current track not restarted |
| Add to queue | `CLUB PHONK` read back as the last item in the queue; playback did not start |
| Favorite | Added from the sheet on Home, appeared under Library → Liked (Room, survives navigation) |
| Download | Fired from the sheet, `[DOWNLOAD] download completed`, track listed as **Saved** under Downloads |
| Duplicate downloads prevented | Reopening the sheet for the same track shows a disabled **Downloaded** |
| Competing media does **not** pause playback | Launched a system video player over the music: `[FOCUS] FOCUS_LOSS change=-2 mode=0`, session stayed `PLAYING`, position advanced 104790 → 115683 ms |
| A user pause is not undone by focus | Paused manually, ran the same interruption: `FOCUS_GAIN resume=false`, session still `PAUSED` at the same position |
| Media buttons | `KEYCODE_MEDIA_PAUSE` → PAUSED, `PLAY` → PLAYING, `NEXT` → new item at position 0, `PREVIOUS` → responded |
| Top Daily is personalised, and says so | `recommendations: pool=30 familiar=13 heard=13 meaningful=21 topDaily=22 curated=12`, header reads **Top Daily** |
| Recommendations move without a restart | The Top Daily order changed between screens after each track was played, with no relaunch |
| Theme switch | Settings → **Monochrome** repainted the whole interface (pixel wordmark, white accent, tighter corners) and back to **Aurora**; playback, queue and downloads unaffected |
| Theme persists | Brightness and style survived force-stop and relaunch |

### Not verified in this pass

- **Incoming phone call, and resume after it.** A real call cannot be originated from a script and
  will not be faked. The telephony branch of `PlaybackFocusController` is untested on hardware; the
  log lines that would confirm it are `FOCUS_LOSS … mode=1|2|3` followed by `PAUSED_FOR_TELEPHONY`,
  then `FOCUS_GAIN resume=true`. See [reference/audio-focus.md](reference/audio-focus.md).
- **WhatsApp and Instagram specifically.** The interruption was produced with a system video player.
  It is the same audio-focus class, but those two apps were not installed and driven.
- **Bluetooth and wired headset controls.** Media-button key events were tested, which is what those
  transports send, but no physical headset was attached.
- **The two-genre adaptation experiment** (listen to Indonesian jazz, then to J-pop, watch the rows
  move). The shift logic is covered deterministically by `RecommendationEngineTest`; the sustained
  real-listening run was not done.

### Pre-existing, unrelated, still failing

`:app:lintDebug` fails on `MissingOnRenderProcessGone` in `playback/bridge/YouTubeWebViewHost.kt`.
The file was not touched in this pass; the rule fires from `androidx.webkit` on a `WebViewClient`
that does not override `onRenderProcessGone`. Unit tests (106, 0 failures) and
`:app:compileDebugKotlin` are clean.

## Third pass — 2026-09-02: Not Interested, accounts, cloud sync

### Verified on a real device (Infinix X6853, Android 15)

| Check | Evidence |
|---|---|
| Database migration 3 → 4 on real data | App launched after the upgrade with `familiar=23 heard=23 meaningful=28` — the listening log survived the `eventId` backfill rather than being dropped |
| "Not interested" appears only on recommendations | Present in the sheet from Top Daily and Curated; absent from Recently played, Library, Playlist, Search and Channel |
| The track leaves the row | `Disco Lines & Tinashe — No Broke Boys` disappeared from Top Daily on the next emission, with no list state of its own |
| Feedback persists | Still absent after force-stop and relaunch |
| Undo | `HEAVENLY JUMPSTYLE` rejected, Undo tapped, track back in the row |
| Playback is not interrupted | Session stayed `PLAYING` across a rejection, position 11867 → 26777 ms |
| Confirmation strip | "Removed from your recommendations" with Undo, drawn above the floating navigation |

### Verified against a real Firebase project — 2026-09-02

Project `hkaimsc`, wired up entirely through the Firebase CLI. Android apps for
`com.hakai.music` and `com.hakai.music.debug` registered with the debug SHA-1,
`google-services.json` placed in `app/` (git-ignored), `firebase/firestore.rules` deployed.

| Check | Evidence |
|---|---|
| Firebase initialises | `FirebaseInitProvider: FirebaseApp initialization successful`; a Firestore cache database appears at `databases/firestore.[DEFAULT].hkaimsc.(default)` |
| Google sign-in | Credential Manager picker shown, account chosen, `[CLOUD] signed in` |
| Sync runs | `[CLOUD] sync complete` on sign-in, on app start and from **Sync now** |
| Push actually reached Firestore | Every syncable row carries `syncedAt`, which is only written after the Firestore batch commits: 59/59 listening events, 8/8 feedback rows, 1/1 tombstone |
| Pull actually works — round trip | The playlist `JPOP` was deleted straight out of the local database, the app restarted, and it came back from Firestore with the same id, title and membership |
| Idempotency | Repeated syncs produced no duplicate rows; stable client-generated ids are the document ids |
| Offline changes queue | With Wi-Fi and mobile data off, a rejection was recorded and sat at `syncedAt IS NULL`; the app was fully usable throughout |
| Changes sync when the connection returns | Network restored, sync ran, the queued row came back `syncedAt IS NOT NULL` |
| Offline playback of a download | With no network at all, a downloaded track played — `state=PLAYING`, and `dumpsys audio` shows `PlaybackFocusController` holding GAIN with `USAGE_MEDIA` |
| Signing out keeps device data | After sign out: 5 downloads, 1 playlist, 59 listening events, 8 feedback rows, 2 favourites, 34 history rows — and all 5 `.webm` files (~40 MB) still on disk |
| Security rules | `firebase deploy --only firestore:rules` compiled and released to `cloud.firestore` |

**Not verified:** a genuine second physical device. The pull path was proven by deleting local rows
and letting the cloud restore them, which is the same code path a second device runs, but no second
handset was signed in. Rules were deployed, not exercised by a hostile client.

### A bug this pass found and fixed

The `JPOP` playlist held the same track three times. `addToPlaylist` appended without checking
membership, so `playlistId + trackId` was a convention rather than an invariant. Fixed at both ends:
the repository now skips tracks already present, and migration 4 → 5 collapses existing duplicates
and adds a unique index so the database enforces it.

### Pre-existing, unrelated, still failing

`:app:lintDebug` fails on `MissingOnRenderProcessGone` in `playback/bridge/YouTubeWebViewHost.kt`.
The file was not touched in this pass; the rule fires from `androidx.webkit` on a `WebViewClient`
that does not override `onRenderProcessGone`. Unit tests (106, 0 failures) and
`:app:compileDebugKotlin` are clean.

## Third pass — 2026-09-02: Not Interested, accounts, cloud sync

### Verified on a real device (Infinix X6853, Android 15)

| Check | Evidence |
|---|---|
| Database migration 3 → 4 on real data | App launched after the upgrade with `familiar=23 heard=23 meaningful=28` — the listening log survived the `eventId` backfill rather than being dropped |
| "Not interested" appears only on recommendations | Present in the sheet from Top Daily and Curated; absent from Recently played, Library, Playlist, Search and Channel |
| The track leaves the row | `Disco Lines & Tinashe — No Broke Boys` disappeared from Top Daily on the next emission, with no list state of its own |
| Feedback persists | Still absent after force-stop and relaunch |
| Undo | `HEAVENLY JUMPSTYLE` rejected, Undo tapped, track back in the row |
| Playback is not interrupted | Session stayed `PLAYING` across a rejection, position 11867 → 26777 ms |
| Confirmation strip | "Removed from your recommendations" with Undo, drawn above the floating navigation |

### Not verified — blocked on a Firebase project

`google-services.json` is not in this repository, so **no part of Firebase has been exercised at
runtime**: not sign-in, not Firestore, not the security rules. The code is written and compiles, and
the app runs correctly without it (cloud sync reports itself unavailable), but nothing below has
been observed working and none of it is claimed to:

- Google sign-in through Credential Manager
- Firestore reads and writes
- Playlist / listening-history / feedback synchronisation
- First-login merge
- The rules in `firebase/firestore.rules`
- Cross-device behaviour of any kind

To unblock: create a Firebase project, add Android apps for `com.hakai.music` and
`com.hakai.music.debug`, register the debug signing SHA-1
`41:2B:86:D0:3A:A4:83:A9:4F:10:08:54:87:97:C6:19:6A:06:DC:AF`, enable Google as a sign-in provider,
deploy `firebase/firestore.rules`, and drop `google-services.json` into `app/`. The Gradle plugin
picks it up automatically from there — see [reference/cloud-sync.md](reference/cloud-sync.md).

### Pre-existing, unrelated, still failing

`:app:lintDebug` still fails on `MissingOnRenderProcessGone` in
`playback/bridge/YouTubeWebViewHost.kt`, a file untouched by this pass. Unit tests: 111, 0 failures.

## Fourth pass — 2026-09-02: recommendation engine rewrite

The engine was uploader-centric because `Track.artist` holds the **uploading channel**, not the
artist. Full write-up in [reference/recommendations.md](reference/recommendations.md).

### Verified on a real device (Infinix X6853, Android 15)

| Check | Evidence |
|---|---|
| Seeds are artists, not channels | Before: `artists=[Golden Network, PHONK Club, Phonk Club]`. After: `artists=[joji, ado, ariana grande]` |
| Candidates come from several strategies | `candidate pool: 40 raw from 4 related, 3 artist, 2 style, 0 language` |
| Uploader is now a weak signal | Debug panel on a real recommendation: `uploader +0.02` against `curatedArtist +1.50` |
| Artist and uploader are separated | `Joji - Glimpse Of Us` → `artist: Joji`, `uploader: LatinHype` |
| Session adaptation (TEST B) | Playing a Japanese track moved `language=LATIN` → `language=JAPANESE`, fired a language query (`0 language` → `1 language`), pool 40 → 48, and Curated came back led by `Ado - AiAiA / THE FIRST TAKE` |
| Long-term taste survives (TEST C) | Joji and Ariana Grande stayed in Top Daily alongside the Japanese material |
| Exploration (TEST E) | Debug panel marks reserved picks: `score: 2.318  (exploration slot)` |
| Diversity (TEST F) | Top Daily spanned Joji, THE FIRST TAKE, Ariana Grande and YOASOBI rather than one channel |
| You Might Also Like | New Home row, seeded by what is playing: `alsoLike seed=… candidates=8 ranked=7`, rendered as "Because you played …" |
| Debug surface | Settings → Recommendation debug lists every candidate with sources, per-signal contributions and reasons |

TEST A (uploader independence), TEST D (negative feedback), the per-artist and per-uploader caps and
the metadata parser are covered by unit tests — 115 total, 0 failures.

### Not done, and why

- **Real artist / album / genre metadata.** Would need the YouTube Music InnerTube client
  (`WEB_REMIX`), which is a change to the source layer and was left alone. The title parser and
  related-track lookups are what stand in.
- **Collaborative filtering.** No cross-user data exists. The interfaces accept it later; nothing
  fake was built.
- **Track rows still show the uploader** as the subtitle. The parsed artist is now known and could
  be displayed instead — a small, separate UI change.

## Fifth pass — 2026-09-02: music-first candidates, track identity, queue

Extends the existing engine; no second engine, profile or ranker was created. Detail in
[reference/recommendations.md](reference/recommendations.md).

### Verified on a real device (Infinix X6853, Android 15)

The scenario from the brief, run end to end: search **YOASOBI Tabun**, play the first result, read
the queue.

| Check | Evidence |
|---|---|
| Search still shows every version | Result page listed the Official MV, a lyric upload, a live cut and a fan upload — explicit intent is respected |
| Queue is not a mirror of search | `QUEUE seed=8iuLXODzL04 normalized=yoasobi::tabun candidates=48 ranked=20` |
| No duplicate uploads of the played song | Queue contained exactly one Tabun |
| Different songs, not different uploads | Tabun → Joji LOVE YOU LESS → **YOASOBI「あの夢をなぞって」** → Joji Sanctuary → **YOASOBI「優しい彗星」** → Clean Bandit Baby → Phyllis Hyman → Joji Past Won't Leave My Bed → Chris Brown → **YOASOBI「アイドル」** |
| No interviews, vlogs or reactions | None reached the queue at the 0.5 music floor |
| Session and long-term mixed | Three YOASOBI songs from the seed, interleaved with the device's long-term taste |
| Artist diversity held | YOASOBI 3, Joji 3, under the queue cap of 4 |
| Home surfaces unaffected | `topDaily=25 curated=12 artists=[joji, yoasobi, ado] session=[yoasobi, joji]` |
| Uploader separation intact | Seeds are artists; `Joji - Glimpse Of Us` still reads artist `Joji`, uploader `LatinHype` |
| Playback regression | pause 108112 → play 111045 → next 2794 |

### Two real bugs this pass found on the device

- **`Clean Bandit - Rockabye (Official Video)` and `… (Lyrics) feat. Sean Paul` both appeared.** A
  trailing `feat.` clause outside the brackets was part of the title key. Now stripped; covered by a
  test using those exact titles.
- **No YOASOBI songs reached the queue at first.** Their official uploads are titled
  `YOASOBI「アイドル」`, not `Artist - Title`, so every one parsed as artist-unknown and earned no
  artist affinity. `Artist「Song」` is now recognised as a credit.

### Tests

132 tests, 0 failures (was 115).

A note on the environment rather than the code: the Robolectric-backed classes failed mid-pass with
`UnsatisfiedLinkError: Failed creating temp file … conscrypt_openjdk_jni-windows-x86_64…dll` because
drive `C:` had 218 MB free and 32 stale conscrypt extractions (84 MB) were sitting in `%TEMP%` from
earlier runs. Clearing those artefacts and re-running gave a clean suite. The drive is still
effectively full — worth freeing space before the next build.

## Sixth pass — 2026-09-02: queue context

The queue was contextually wrong even though it was technically correct: after `YOASOBI - Tabun` it
opened with Joji and Clean Bandit, because long-term taste was leading. `QueueContext` plus
position-weighted context signals fix the ordering. Detail in
[reference/recommendations.md](reference/recommendations.md).

### Tests

141 tests, 0 failures (was 132). Nine new ones pin the behaviour:

- the playing artist takes the first five positions
- long-term taste does not open the queue but still appears in the tail
- related artists come after the current artist and before long-term taste
- the same pool queued after a different seed produces a different head
- a run of the current artist is allowed, then the cap applies
- session taste outranks long-term taste in a queue
- Home is unaffected by the queue parameters
- deduplication still applies inside a queue
- the debug explanation reports context artist, stage and context score

### Verified on the device

Infinix X6853, Android 15. Search `YOASOBI Tabun`, play the first result, read the queue.

| | Before this pass | After |
|---|---|---|
| Queue after `YOASOBI - Tabun` | Joji → YOASOBI → Joji → YOASOBI → Clean Bandit → Phyllis Hyman → Joji → Chris Brown | **YOASOBI「アイドル」 → YOASOBI「優しい彗星」 → YOASOBI「あの夢をなぞって」** → Joji LOVE YOU LESS → Joji Sanctuary → Clean Bandit → … |

The contextual head is three consecutive YOASOBI songs, then the queue widens into this device's
long-term taste, which is exactly the intended shape. Logs confirm the context:
`QUEUE seed=8iuLXODzL04 artists=[yoasobi] normalized=yoasobi::tabun candidates=48 ranked=20`.

Dynamic re-seeding was also observed live: a top-up logged
`QUEUE seed=Y4nEEZwckuU normalized=yoasobi::群青`, i.e. the extender rebuilt its context around the
track that had become current rather than reusing the original seed's ranking.

**Only three YOASOBI songs followed, not five or six.** That is a pool limit, not a ranking failure —
after deduplication the artist search yielded that many distinct YOASOBI songs. Raising
`PER_ARTIST_LIMIT` for the queue surface would widen it.

### Not visually confirmed

The queue explanations were added to Settings → Recommendation debug in the same pass, and the phone
dropped off USB before that panel could be opened. The data is unit-tested and the section compiles;
seeing it on screen is outstanding.

## Seventh pass — 2026-09-02: candidate pool quality

The queue ordering was right but only three distinct current-artist songs ever reached it. The pool
was instrumented before anything was changed.

### Root cause, measured not guessed

`CandidatePoolDiagnostics` reports per-stage and per-source attrition. On the device it found two
things, one of them a silent failure:

1. **`getRelated` returned nothing, always.** YouTube replaced `compactVideoRenderer` with
   `lockupViewModel`, and `RendererParser` only knew the old names — so the strategy this project's
   own docs call "the strongest, because it needs no metadata" contributed **zero** candidates.
   The device log was unambiguous:
   `related 8iuLXODzL04 -> 0 results; renderers=lockupViewModel=24, lockupMetadataViewModel=24 …`
2. **One search page for the current artist.** Eight results collapsed to three or four distinct
   songs once duplicate uploads, compilations and the seed itself were removed.

### Before and after

| Metric | Before | After lockup parser | After 3-page artist search |
|---|---|---|---|
| `related → results` | 0 | 24 | 24 |
| raw candidates | 48 | 96 | 112–120 |
| unique tracks | 38 | 67 | 82–99 |
| **unique current-artist songs** | **3–4** | 3 | **10–15** |

Queue heads on the device, three different seeds:

| Seed | Consecutive current-artist tracks before widening |
|---|---|
| `YOASOBI「アイドル」` | 6 |
| `YOASOBI「群青」` | 6 |
| `YOASOBI「怪物」` | 10 |

### Changed

- `RendererParser` — reads `lockupViewModel` (additive; the old renderers still work, so search is
  untouched). Video id from `contentId`, then any nested `videoId`, then the `/vi/<id>/` segment of
  the thumbnail URL.
- `RendererParser.rendererHistogram` + a warning when a related lookup parses zero results, so the
  next shape change announces itself instead of going silent.
- `DefaultRecommendationRepository.searchPages` — three pages for the playing artist, queue only.
- `TrackIdentity.baseTrackId` — a queue seeded on a song no longer offers its own live take.
- Title normalisation: bilingual `A・B` / `A / B` titles, and `lirik`.
- `QueueAutoExtender` — reads the queue *after* generating candidates. Filtering against the
  pre-call snapshot let the startup batch and the first top-up both land, putting one song in twice.

**No ranking weight, dedup rule or music floor was touched.**

### Tried and backed out

Merging the same recording across scripts (`群青` / `Gunjou` / `Gunjo`) using artist + duration.
The tests immediately showed the hazard: different songs by one artist with similar runtimes merged,
which hides a song entirely — worse than showing a duplicate. Reverted rather than shipped.

### Remaining limitation

Cross-script identity is unsolved. `群青`, `Gunjou`, `Gunjo` and `BLUE` are one song, and the source
offers no transliteration; kanji readings are not something to invent. A queue can therefore still
show one song twice under different spellings. Real artist metadata (the YouTube Music `WEB_REMIX`
client) is what would settle it.

### Not verified

The `QueueAutoExtender` race fix — the last change — compiles and the suite passes, but the phone
dropped off USB before it could be seen on the device.

## Eighth pass — 2026-09-02: the uploader cap was breaking the artist run

Reported symptom: `YOASOBI → YOASOBI → Joji/Zayn → YOASOBI`.

### Root cause — diversity, not ranking

Reproduced deterministically before anything was changed. The test built eight YOASOBI tracks all
from `YOASOBI and Echoes` (the channel they actually publish on) plus two long-term artists, and
produced exactly the reported shape:

```
[yoasobi, yoasobi, yoasobi, zayn malik, joji, yoasobi, yoasobi, yoasobi]
```

`maxPerUploader` is 3 and the QUEUE surface never overrode it — it raised `maxPerArtist` to 6 and
left the uploader cap at its default. An artist publishes on their own channel, so the cap counted
YOASOBI's own catalogue against them: after three tracks every further YOASOBI song was set aside as
"capped", the loop took the next best scorers (Zayn, Joji), and the set-aside tracks returned
through the fill pass — which is why the run resumes at position six.

**Not ranking** (the YOASOBI candidates scored far higher), **not exploration** (its slots are
reserved at the end of the list, not position four), **not the top-up** (a single generation
reproduces it).

### The fix

The uploader cap and the uploader repetition penalty no longer apply to the artist that is playing
while their `currentArtistRun` is unspent. The cap exists to stop one *channel* dominating with
unrelated content; an artist's own songs are not that. One shared predicate,
`isCurrentArtistWithinRun`, so the cap and the penalty cannot drift apart.

No weight was changed: `currentArtist` 6.0, `currentTrackSimilarity` 1.5, `currentArtistRun` 5,
exploration 0.2, music floor, dedup and page counts are all untouched.

### Diagnostics added

`RecommendationExplanation.rankBeforeDiversity` — where a candidate stood on score alone. Comparing
it with the final position answers "did it out-rank them, or did diversity move it" without
re-running anything. Shown in Settings → Recommendation debug.

### Tests

145, 0 failures (was 143). The reproduction test is kept as a regression guard.

### Not verified on the device

The phone went `offline` on USB again before this could be installed. The fix is proven against the
reproduction, not against hardware.

## Ninth pass — 2026-09-02: title aliases, and the Aurora wordmark

### Track identity — bilingual titles

**Root cause.** The bilingual rule added earlier *deleted* the English half of `A・B`, which worked
when both uploads were bilingual and failed when one was English-only — and in the 群青 queue it was
the direct cause of `「あの夢をなぞって・Tracing that Dream」` and `"Tracing That Dream Lyrics"`
appearing as two entries.

**The change.** `TrackIdentity` now carries `aliasTrackIds`: one track, several legitimate
normalised names. A bilingual title contributes both halves; everything else contributes one.
`isSameTrackAs` matches on exact alias equality, and `collapseDuplicates` groups through an alias
index so a third representation matching either half joins the same song.

"Bilingual" is decided by **script**, not punctuation: the two sides must be in different writing
systems. `Rock / Pop Mix` is one title containing a slash and yields one alias. A hyphen is never a
bilingual separator — it is the artist separator.

| Title | Identity |
|---|---|
| `YOASOBI「あの夢をなぞって・Tracing That Dream」` | `yoasobi::あの夢をなぞって` + alias `yoasobi::tracingthatdream` |
| `YOASOBI - Tracing That Dream Lyrics` | `yoasobi::tracingthatdream` |
| → | **same track** |
| `YOASOBI「群青」` vs `YOASOBI - Gunjou` | **still distinct** — no shared text |

Provenance still picks the survivor, and variants are untouched: a live take shares no alias with the
studio version because the variant suffix is part of every alias.

**Explicitly not done:** `群青` / `Gunjou` / `Gunjo` / `BLUE`. They share no text, and the
artist-plus-duration heuristic that would bridge them was tested earlier and merged different songs.
Keeping them separate is the safer failure.

### Aurora wordmark

The HAKAI mark used the theme's display face, which in Aurora meant heavy sans caps fighting the
gradient behind it. `HakaiDecor.wordmark` now carries the mark's own style: Aurora sets it in
regular-weight caps with 0.42em tracking at 22sp, letting width rather than weight carry it.
Monochrome keeps Silkscreen — there the pixel face *is* the wordmark. Tracking is in `em`, so it
scales with the user's font size rather than drifting apart.

### Verified on the device

| Check | Result |
|---|---|
| 群青 queue | `「あの夢をなぞって・Tracing that Dream」` appears once; the English-only lyric upload collapsed into it |
| Live variant preserved | `あの夢をなぞって … [4K] live @ Boston` still listed separately |
| アイドル queue | Six YOASOBI tracks, no unexpected merges |
| Aurora wordmark | Wide-tracked caps, legible on the gradient, layout unchanged |
| Monochrome wordmark | Still Silkscreen, unaffected |

152 tests, 0 failures (was 145).

## Tenth pass — 2026-09-07: what was worth taking from Sonora

Four ideas from [sonorahq/sonora](https://github.com/sonorahq/sonora) reimplemented from scratch —
see [reference/sonora-comparison.md](reference/sonora-comparison.md) for the full comparison and the
licence note. No Sonora code was copied; it is Rust and GPL-3.0, and this is Kotlin.

### Loudness normalisation

The player response already being fetched carries `playerConfig.audioConfig.loudnessDb`.
`PlayerResponseParser.loudnessDb` reads it, `TrackLoudness` turns it into `10^(-db/20)` clamped to
0.1–1.0 (attenuation only — a quiet track is left alone rather than having its noise floor raised),
and `VolumeController` applies it to whichever engine is active. Setting: **Match volume between
tracks**, on by default.

Two things had to be fixed for it to be audible at all:

- **`WebViewPlaybackEngine` did not advertise `COMMAND_SET_VOLUME`.** The bridge has had a
  `SET_VOLUME` command all along, but the engine never claimed the capability, so every caller that
  checks it skipped the engine that actually plays YouTube. It now implements `handleSetVolume` and
  reports its level in `State`.
- **Ducking and normalisation were fighting over the same field.** `PlaybackFocusController` set
  `volume = 1f` on un-duck, which would have erased the track's gain. Both now go through
  `VolumeController`, which multiplies them. Ducking also works on the WebView engine for the first
  time, which the old code documented as impossible.

### Previous restarts before it goes back

`MediaControllerPlaybackController.skipToPrevious` called `seekToPreviousMediaItem()`, which always
jumped. It now calls `seekToPrevious()`, with `setMaxSeekToPreviousPositionMs(3000)` on the player.
`COMMAND_SEEK_TO_PREVIOUS` and `COMMAND_SEEK_TO_NEXT` were added to the WebView engine, without
which the call was not permitted there.

### Romanised aliases — the cross-script problem, partly

`TrackIdentity.aliasTrackIds` now also carries a Latin reading of the title. `Romanizer` is a
plain-Kotlin table: hiragana, katakana, hangul (by Revised Romanization arithmetic) and Cyrillic.
`YOASOBI「たぶん」` and `YOASOBI - Tabun` are now one song.

**Kanji is deliberately refused**, and a title containing any is romanised not at all rather than
partly. `群青` is *gunjou* in Japanese and *qúnqīng* in Chinese; ICU's `Any-Latin` — and every
library on the same data — answers pinyin for both, which would merge different songs. Merging two
songs is worse than leaving one split, so `群青` / `Gunjou` stay separate exactly as before. A
regression test pins that.

Where a glyph is spelled more than one way, every spelling becomes an alias rather than one being
chosen: `を` yields *wo* and *o*, `ー` yields the doubled vowel and the dropped one.

### Synced lyrics

New, from nothing. LRCLIB as the first provider — no key, no account, nothing to ship in the APK.
`LyricsProvider` is a multibound set, so a second provider is one `@Binds @IntoSet` away.

The valuable half is `LyricsMatcher`, which decides whether what came back is this song:

- A candidate must **identify**: the title agrees, or the artist agrees *and* the durations are
  within 3 s. Scoring alone cannot do this — a perfectly synced sheet for a different song of the
  same length out-scores everything on quality and is still wrong.
- A duration more than 10 s out is discarded outright.
- Synced beats plain by 200; a sheet whose last line lands before 60% of the song is rejected as a
  stub; sheets that are mostly transcribed shouting are rejected.

`LrcParser` handles multiple timestamps per line, `[offset:]`, fractions at whatever width they are
written, and brackets inside the words. Cached in Room (`lyrics`, migration 5 → 6), including
misses — with a 30-day expiry, because sheets get contributed — so a track heard once shows its
words with no network at all. Two settings: **Show lyrics** and **Romanise lyrics**.

The panel sits under the transport controls: three lines collapsed, a full sheet on tap where a line
can be tapped to seek, and a refresh that discards a wrong match and looks again.

**Not done in this pass:** TTML, and word-level (karaoke) timing. Both are a second pass on top of
this one, not part of it.

### Shuffle now does something on the WebView engine

Found while working on the above rather than looked for. `handleSetShuffleModeEnabled` recorded the
flag and `advanceAfterEnd` walked the list in order, so on the engine that plays YouTube the shuffle
button had no effect at the end of a track. There is now a permutation held *beside* the playlist —
Sonora's idea — so turning shuffle off restores the queue the user built with nothing to undo.
Manual skip on that engine still follows list order; only auto-advance is shuffle-aware.

### Motion follows the device

`rememberMotionScale` reads `Settings.Global.ANIMATOR_DURATION_SCALE`, so Android's own
**Remove animations** takes the 260 ms shell transitions and the lyrics auto-scroll with it. An
in-app toggle beside the system one would have been asking twice.

### Verified

| Check | Result |
|---|---|
| `:app:testDebugUnitTest` | **211 tests, 0 failures** (was 158) |
| `:app:compileDebugKotlin` | clean |
| `:app:compileDebugAndroidTestKotlin` | clean |
| `:app:assembleDebug` | `app-debug.apk`, 30.6 MB |
| Room schema export | `6.json` present |
| `:app:lintDebug` | **still fails**, on the same pre-existing `MissingOnRenderProcessGone` in `playback/bridge/YouTubeWebViewHost.kt`. No new findings from this pass. |

New tests: `TrackLoudnessTest` (8), `RomanizerTest` (17), `LyricsTest` (24), plus four loudness cases
in `PlayerResponseParserTest` and a `migrationFiveToSixAddsLyricsAndKeepsTheLibrary` case.

### Not verified — nothing here has run on a device

This pass has been compiled and unit-tested, and **nothing more**. In particular:

- **No lyrics request has ever been made.** `LrcLibProvider` has not been run against the real
  service; the response shape is from LRCLIB's published API, and the parser and matcher are tested
  against fixtures, not against what the service actually returns. Confidence: INFERRED.
- **No `loudnessDb` has been observed in a real player response.** The field is documented and
  widely relied on, and `PlayerResponseParser` is tested against fixtures — but whether the clients
  this app uses (VISIONOS, ANDROID_VR, IOS) include `playerConfig` at all has not been checked on a
  device, and the bridge only forwards it if the *baked* `hakai_bridge.js` is in use rather than a
  remote one. If it is absent, the gain is 1.0 and nothing changes.
- **The WebView engine's new volume path has not made a sound.** `handleSetVolume`, ducking on that
  engine, and the loudness gain reaching the page are all unexercised.
- **`seekToPrevious` at 1 s versus 10 s** has not been pressed.
- **Shuffle on the WebView engine** is covered by no test and has not been heard.
- The lyrics panel has not been rendered — no Compose test, no screenshot, no TalkBack pass.

### Still to take from Sonora, and why not now

The **YouTube Music `WEB_REMIX` client** (item 5 of the comparison) was not attempted. It needs a
parser for renderer shapes — `musicResponsiveListItemRenderer` and the rest — that cannot be
observed from this machine, and this repository has already been bitten once by exactly that:
`getRelated` returned zero for an unknown length of time because `compactVideoRenderer` had become
`lockupViewModel` and the parser was written against a shape nobody had looked at. Writing a second
such parser blind, against an API this pass cannot call, would be guesswork labelled as work. It
needs a session with a device attached and real responses to read.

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
