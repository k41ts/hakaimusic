# Recommendations

Rewritten 2026-09-02.

This is not machine learning and it is not called AI anywhere in the product. It is a weighted sum
over signals the device already has, and every number in it can be shown to a person and argued
with. It makes no claim to resemble YouTube, YouTube Music or Spotify: those run on proprietary
data, large models and cross-user signals that HakaiMusic does not have and this document does not
pretend to.

## The defect this replaced

The catalogue is ordinary YouTube search. `RendererParser` fills `Track.artist` from
`ownerText` / `longBylineText` — **the channel that uploaded the video**. So:

- "Golden Network" and "PHONK Club" were stored as artists;
- artist affinity was really uploader affinity;
- the one network strategy was `search(artistField)`, i.e. a search for the uploader's name.

Home became a list of one channel's uploads. Logged seeds before the rewrite read
`artists=[Golden Network, PHONK Club, Phonk Club]`; after it they read `artists=[joji, ado, ariana
grande]`.

## The pipeline

```
signals → taste profile → candidate generation → filtering → ranking → diversity + exploration
```

One engine, three surfaces. Top Daily, Curated and You Might Also Like differ only in their
parameters — `includeHeard`, the limit, the seed — never in their algorithm.

| File | Role |
|---|---|
| `TrackIdentity.kt` | Separates artist from uploader. The fix lives here. |
| `TasteProfile.kt` | The signals, in three horizons. |
| `TasteProfileBuilder.kt` | Signals → profile. A pure function. |
| `RecommendationModel.kt` | Candidates, sources, explanations, and every tunable weight. |
| `RecommendationRanker.kt` | Scoring, diversity, exploration. |
| `DefaultRecommendationRepository.kt` | Candidate generation and the surfaces. |

## Metadata: what actually exists

Audited, not assumed. The source gives exactly this:

| Field | Available? |
|---|---|
| video id, title, thumbnail, duration | Yes |
| uploader name, channel id | Yes |
| **artist** | **No** — parsed from the title, or unknown |
| **album** | **No** — nothing in the response carries it |
| **genre** | **No** — approximated by style words in the title |
| **language / region** | **No** — approximated by the script the title is written in |

**Artist parsing.** Music uploads follow `Artist - Title (Official Video)`, and that convention is
the one real source of attribution here. `TrackMetadata` splits on the separator, strips bracketed
decoration, splits credits on `,` `&` `feat.` `x`, and rejects compilation vocabulary so
`Top 50 - Best Hits` yields no artist. When the shape is absent the artist is
`MetadataConfidence.UNKNOWN` and stays empty — **the uploader is never substituted for it**.

Its limits, plainly: a title like `夜に駆ける` has no separator, so its artist is unknown even though
the uploader is YOASOBI. A title like `YOASOBI PLAYLIST All songs - Japanese version` parses a long
non-artist as a credit. Related-tracks lookups are what carry those cases, because they need no
metadata at all — the catalogue is asked what goes with a video id.

**The real fix for artist, album and genre metadata** is the YouTube Music InnerTube client
(`WEB_REMIX` against `music.youtube.com`), whose `musicResponsiveListItemRenderer` carries genuine
artist and album fields. That is a change to the source layer and is **not implemented**; the search
path in `source/youtube/` still speaks to `www.youtube.com` only.

## The taste profile

Three horizons, kept apart so a strong evening cannot erase a year:

- **session** — this sitting, including the track playing *right now* (a listening event is only
  written when a track ends, so the current track is fed in separately);
- **recent** — 12-hour half-life inside a 3-day window;
- **long term** — 14-day half-life.

Signals: artist (parsed), language, style, per-track repeat weight, uploader (its own map, weak),
favourites and playlist membership as *curation*, the user's own searches matched against known
artists, "not interested" feedback, and repeated near-instant abandons.

Positive vs negative is graded, not binary: a 5-second play is a weak negative, a completed play is
a full positive, and an explicit rejection outweighs both.

## Scoring

```
score = 3.0·sessionArtist + 2.0·recentArtist + 1.2·longTermArtist
      + 1.5·curatedArtist + 0.8·searchedArtist
      + 0.9·sessionLanguage + 0.6·recentLanguage + 0.35·longTermLanguage
      + 0.7·sessionStyle + 0.4·longTermStyle
      + 0.8·trackAffinity
      + source bonus (related track 0.7, artist 0.35, genre 0.25, language 0.15)
      + 0.3·(agreeing sources − 1)
      + 0.6·discovery
      + 0.25·uploader                       ← weak on purpose
      − 1.2·excessUploader                  ← charged once a channel exceeds 25% of the profile
      − 2.0·rejectedTrack − 2.5·rejectedArtist − 0.5·skipped
      − 0.6·perArtistRepetition − 0.45·perUploaderRepetition
```

Every number lives in `RecommendationWeights` and can be overridden per call. **They are a starting
point, not a tuned result** — real weights need real usage data.

Two hard rules sit outside the weights: a freshly rejected track is dropped from the pool entirely,
and per-artist (2) and per-uploader (3) caps are enforced while picking. The uploader cap is relaxed
if it would otherwise return a short list; the artist cap is not.

## Candidate generation

Five strategies, run in parallel, each free to fail:

| Source | How |
|---|---|
| `RELATED_TRACK` | `getRelated(seedTrackId)` for recent meaningful plays. Needs no metadata. |
| `RELATED_ARTIST` | Search for artists **parsed from titles** — never for an uploader. |
| `GENRE` | Search for the style words the listening is full of. |
| `LANGUAGE` | A plain query for the dominant script. Latin yields no query, since it names no language. |
| `LIBRARY` | History, favourites and playlists, for the familiar half of Top Daily. |

A track found by several strategies is one candidate with several sources, and the agreement is
worth something. No relationship between any two artists is hard-coded anywhere.

## Diversity and exploration

Diversity is applied *while* picking, not by re-sorting afterwards — a finished crowded list can
only be reordered, not fixed. `explorationRatio` (0.2 by default) reserves slots that only tracks
never played here may fill, so discovery cannot be crowded out by familiar material that scores
higher on every other signal. Exploration candidates are still ranked by taste, so they are adjacent
rather than random.

## Explanations and debug

Every ranked track carries a `RecommendationExplanation`: score, sources, per-signal contributions
and human-readable reasons. Settings → **Recommendation debug** (debug builds only) shows it. A real
entry from the device:

```
Joji - Glimpse Of Us
artist: Joji
uploader: LatinHype
sources: RELATED_ARTIST, LIBRARY
score: 4.603
positive: curatedArtist +1.50  recentArtist +0.84  recentLanguage +0.55
          longTermArtist +0.47  relatedArtist +0.35  longTermLanguage +0.33
          sourceAgreement +0.30  searchedArtist +0.20  uploader +0.02
reasons: Because you listen to Joji · Because you saved tracks by Joji
```

`uploader +0.02` against `curatedArtist +1.50` is the rewrite in one line. Scores are developer
facing; `reasons` is the part fit for a user.

## Music-first: classification, identity and deduplication

Added 2026-09-02, on top of the pipeline above rather than beside it.

### The two defects

1. **The queue mirrored the search page.** Playing a search result queued the whole result list, and
   a search for one song lists five uploads of it. Starting `YOASOBI - Tabun` queued Tabun four more
   times.
2. **"Related to an artist" is not "a song".** An artist's related videos are full of interviews,
   vlogs, reactions and documentaries, and the ranker had no way to tell them from music.

### Classification

`ContentClassifier` gives every candidate a `ContentType`, a `musicScore` (0–1) and a `confidence`.
No single signal decides:

| Signal | Weight | Why |
|---|---|---|
| Title markers | 1.0 | The only rich text available. `Official Audio`, `Interview`, `Reaction`… |
| `- Topic` channel | 1.2 | YouTube generates these for a music release. A fact, not a guess. |
| VEVO channel | 0.8 | A music distributor. |
| Artist credit in the title | 0.5 | Talk content is rarely titled `Artist - Something`. |
| Style words | 0.3 | The same weak genre stand-in the profile uses. |
| Duration | 0.25 | A nudge, never a rule — a 90-second song and a 40-minute set are both music. |

`confidence` scales the effect, so an unmarked title moves the score barely at all and comes back
`UNKNOWN` rather than being guessed at. `musicPriority` is centred on 0.5, so neutral evidence
neither helps nor hurts.

`live at`, `live in`, `live session`, `concert` mark a live recording. A bare `tour` or `festival`
does **not** — those appear in tour vlogs and festival documentaries just as often, and a wrong
guess puts talking into a music queue.

### Underlying track identity

`TrackIdentity.normalizedTrackId` is the song, not the upload:

```
YOASOBI - たぶん                              → yoasobi::たぶん
YOASOBI - たぶん (Official Audio)             → yoasobi::たぶん
YOASOBI - たぶん (Lyrics)                     → yoasobi::たぶん
YOASOBI - たぶん [re-upload]                  → yoasobi::たぶん
YOASOBI - たぶん (Live)                       → yoasobi::たぶん::live      ← kept apart
YOASOBI「アイドル」 Official Music Video       → yoasobi::アイドル
```

Upload-describing words are stripped (`Official Video`, `Lyrics`, `Topic`, `HD`, `4K`, `re-upload`,
subtitle markers). Words that describe a *different recording* are kept as a variant suffix (`live`,
`acoustic`, `remix`, `instrumental`, `cover`…). A trailing `feat.` clause is removed — leaving it in
kept two uploads of `Clean Bandit - Rockabye` apart, a duplicate found in a real device queue.

`Artist「Song」` is recognised as a credit alongside `Artist - Song`. Without it every official
Japanese upload read as having no artist, and a queue seeded from one got no artist affinity at all.

### Deduplication

`collapseDuplicates` runs inside the existing ranker, before selection. The survivor is chosen by
**provenance** (`SourceQuality`: Topic > VEVO > official audio > official > … > re-upload), not by
score, so a fan re-upload found by three strategies still loses to YouTube's own upload. The losers
hand their candidate sources to the survivor. Where the artist is unknown the title alone carries
the identity, so durations must agree within 8 s before two uploads are believed to be one song.

Seeded surfaces also exclude the seed's own identity, which is what stops other uploads of the
track you just started from queueing behind it.

### Surface strictness

One engine; only the parameters differ.

| Surface | Music floor | Notes |
|---|---|---|
| Search | none | Explicit intent is respected. "YOASOBI interview" means what it says. |
| Home / Top Daily / Curated | 0.35 | Strongly music-first. |
| You Might Also Like | 0.5 | |
| Queue | 0.5 | Plus a same-artist spread and a cap of 4 per artist — it plays unasked. |

### Learned content-type preference

`TasteProfile.contentTypeAffinity` counts only *meaningful* plays, so a listener who repeatedly sits
through interviews softens that penalty; a few accidental opens cannot. The weight on it
(`learnedContentTypeWeight`) is deliberately small and cannot reverse the default hierarchy on its
own.

### Queue context: what follows *this* song

The first music-first pass fixed duplicates and non-music but left the queue answering the wrong
question. A real device queue after `YOASOBI - Tabun` read:

```
Tabun → Joji → YOASOBI → Joji → YOASOBI → Clean Bandit → Phyllis Hyman → Joji → Chris Brown
```

Diverse, personalised, and nothing to do with the song that was playing. Long-term taste was leading
because nothing told the ranker that the *current track* is the question.

`QueueContext` carries the playing track's artist keys, song identity, language and styles into
`rank()`. Two signals read it:

| Signal | Queue weight | What it means |
|---|---|---|
| `currentArtist` | 6.0 | Another track by whoever is playing. The largest weight in the model. |
| `currentTrackSimilarity` | 1.5 | Not the same artist, but close: found through this track's related lookup (0.5), same language (0.3), shared style words (0.2). |

**These are weighted by position, not applied flat.** The selection loop scales the context score by
where a candidate would land:

```
positions 1–6    full strength          stage 1  — contextual head
positions 7–12   linear fade            stage 2  — widening
positions 13+    25% of full strength   stage 3  — broad personal taste
```

`queueContextWindow`, `queueContextFade` and `queueContextTail` are ordinary weights, so the shape is
tunable rather than scattered through the code.

The queue also steps the long view back while it does this — `recentArtist` 2.0 → 1.2,
`longTermArtist` 1.2 → 0.5 — so session and current context lead, and long-term taste becomes the
tail rather than the head.

**Same-artist runs are the point.** `currentArtistRun` (5) exempts the playing artist from the
repetition penalty and the cap for that many tracks, after which the normal cap (6 for a queue)
applies. The artist cap was never meant to say "avoid this artist"; it says "avoid *excessive*
repetition once the context is satisfied".

Home, Top Daily and Curated pass no context at all, so every one of these weights is zero there and
their behaviour is unchanged.

`QueueAutoExtender` re-reads the playing track from the session on every top-up and calls
`queueFor` again, so an extension follows whatever is playing then rather than whatever seeded the
queue originally. It also clears its "already queued" memory when the queue shrinks, which is how a
replaced queue is told apart from a consumed one.

### The queue is a recommendation surface

Playing from a list the user chose — a playlist, Top Daily — still queues that list. Playing a
**search result** now plays that one track and fills the queue from `queueFor(seed)`.
`QueueAutoExtender` tops the queue up when fewer than three tracks remain, seeded by what is playing
then, so each extension reflects listening that has happened since the last one.

## Collaborative filtering

**Not implemented, and not faked.** There is no cross-user data on the device and the app has no
user base to draw it from. The interfaces are shaped to accept it later: `CandidateSource` is an
enum a `SIMILAR_LISTENERS` value can join, `Candidate` already carries multiple sources, and the
Firebase sync in `cloud-sync.md` already uploads the per-user listening history such a model would
need. Until that data exists, this is content-based and behavioural only.
