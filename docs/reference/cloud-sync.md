# Accounts and cloud sync

Written 2026-09-02.

## The shape of it

```
UI  →  AuthRepository        →  FirebaseAuthRepository   →  Credential Manager + Firebase Auth
UI  →  CloudSyncRepository   →  DefaultCloudSyncRepository
                                  ├─ Room DAOs                (local, the source of truth)
                                  └─ FirestoreUserDataSource  (the only class that speaks Firestore)
```

No Compose file imports a Firebase type. `FirestoreUserDataSource` is the single place Firestore is
touched, and `FirebaseGateway` is the single place that knows whether Firebase exists in this build
at all.

**Local-first, not Firebase-first.** Every screen reads and writes Room. A sync reconciles Room with
the cloud in the background, on WorkManager, under a network constraint. Playback, search, the
queue, downloads and the recommendation engine never wait on it and behave identically when it never
succeeds.

## Firebase is optional at build time

`google-services.json` is not in the repository. The `com.google.gms.google-services` plugin is
applied only when that file exists (`app/build.gradle.kts`), because the plugin fails the build
outright when it is missing. `BuildConfig.FIREBASE_CONFIGURED` records which way it went, and
`FirebaseGateway` reports `isConfigured = false` for a build without it. In that state:

- the Account section says cloud sync is unavailable and the sign-in button is disabled;
- `syncNow()` returns false immediately with status `DISABLED`;
- everything else in the app is unchanged.

To turn it on: create a Firebase project, add an Android app with the applicationId
`com.hakai.music` (and `com.hakai.music.debug` for debug builds), register the signing SHA-1 for
Google Sign-In, and drop `google-services.json` into `app/`.

## Collections

```
users/{uid}
  playlists/{playlistId}
      title, createdAt, updatedAt,
      trackIds: [trackId, …]            ordered, deduplicated
      tracks:   [{id, title, artist, channelId, thumbnailUrl, durationMs}, …]
  listeningEvents/{eventId}
      trackId, startedAt, playDurationMs, completed,
      track: {id, title, artist, channelId, thumbnailUrl, durationMs}
  notInterested/{feedbackId}
      trackId, artist, createdAt, section
  deletions/{entityId}
      entityType, deletedAt
```

`{eventId}` and `{feedbackId}` are UUIDs generated on the device when the record is created, and
they are the document ids. Pushing the same record twice lands on the same document, so a retried or
repeated sync cannot duplicate history — that is the whole idempotency story, and it needs no
server-side deduplication.

Track metadata rides along with both playlists and events. Without it a second device would receive
ids it has no rows for, and since the listening log is joined to `tracks` before the ranking reads
it, an inherited history would contribute nothing.

**No audio.** Firestore holds metadata only. Downloaded files never leave the device, and Firebase
Storage is not used at all.

## What a sync does

`DefaultCloudSyncRepository.syncNow()` — one pass at a time, guarded by a mutex — pulls, then
pushes.

**Pull**

1. Tombstones first, so a playlist deleted elsewhere is not written back a moment later. Each is
   applied locally and recorded as already-synced.
2. Playlists. A cloud playlist is skipped if this device has a tombstone for it, or if the local
   copy has a newer `updatedAt`. Otherwise it replaces the local one whole, membership included,
   deduplicated on the way in.
3. Listening events. Tracks are upserted first (the log is foreign-keyed to them), then the events
   go in with `INSERT OR IGNORE` — an event already present is left alone. The first pull reads
   the newest 1,000; later ones read only what started since the last pull, less three days for a
   device that uploads late. The point reached is kept per account in `settings`
   (`cloud_events_pulled_through:{uid}`). The pulled songs are also folded into the `history`
   table, which Recently played reads, taking the later play time and the larger play count;
   without this, songs played on the web counted for Wrapped here but never showed in history.
4. Feedback, minus anything this device has a tombstone for.

**Push**

Anything with `syncedAt IS NULL`, plus playlists whose `updatedAt` is newer than their `syncedAt`.
Events go up in batches of 400; a pass is meant to finish, not to page forever.

**When**

On sign-in; each time the app comes back to the screen while signed in, at most once every two
minutes; a minute after a song played here finishes, with songs in that minute sharing one pass; and
every six hours. Each runs under WorkManager with a network constraint.

## Conflicts

**Last write wins, per playlist, on `updatedAt`.** A playlist is one document including its ordered
membership, so two devices editing the same playlist resolve to whichever edit is newer, whole.

This is a deliberate choice for a prototype, and its cost is stated plainly: if two devices edit the
*same* playlist while both are offline, the older set of edits is lost when they reconcile. Merging
two divergent orderings per track needs operational transforms or a per-operation change log, which
is far more machinery than this app has any use for. Two devices editing *different* playlists never
conflict.

The listening log and the feedback log cannot conflict at all: both are append-only and both carry
client-generated ids.

## First sign-in

There is no separate migration path — first sign-in runs the same pass.

Local rows have never been pushed, so all of them go up. Cloud rows come down and overwrite a local
playlist only when the cloud copy is genuinely newer. Nothing local is discarded to make room for
the cloud copy, and nothing is duplicated, because every record is keyed by an id that was generated
once when the record was created.

## Signing out

Ends the Firebase session and cancels the sync schedule. It deletes nothing: not downloads, not
playlists, not the listening log, not the feedback log. The account session and the device-local
data are separate things, and the code keeps them separate — `signOut()` touches neither Room nor
the download directory.

## Security

`firebase/firestore.rules`. Everything is under `users/{uid}` and the only grant is
`request.auth.uid == uid`; a final catch-all denies everything else. No client-supplied uid is
trusted anywhere — the uid used for reads and writes comes from the signed-in Firebase session on
the device, and the server checks it against the authenticated token regardless.
