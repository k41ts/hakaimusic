# HakaiMusic for the web

The browser version of HakaiMusic: search YouTube, play music, and keep the same playlists, history
and "Not interested" feedback as the Android app. Both clients read and write one Firebase project
(`hkaimsc`). Vite, React and TypeScript, deployable to Vercel.

## Run it

```bash
cd web
npm install
cp .env.example .env.local   # then fill in the Firebase web values
npm run dev                  # http://localhost:5173
```

```bash
npm test            # identity + recommendation unit tests
npm run build       # typecheck + production build into dist/
```

Without `.env.local` the app still searches and plays. Sign-in and the library switch themselves off,
the same way the Android build behaves without `google-services.json`.

### Firebase web config

1. Firebase console → project **hkaimsc** → Project settings → *Your apps* → **Add app → Web**.
2. Copy `apiKey` and `appId` into `.env.local`.
3. Authentication → Settings → **Authorized domains**: add your deployed domain (for example
   `your-app.vercel.app`). `localhost` is there already.
4. **Only if sign-in on a phone lands you back signed out.** When a browser blocks the sign-in
   popup, the app falls back to a redirect. A redirect sign-in only completes when the auth domain
   is the same site as the app (checked on the emulators: cross-site it came back signed out,
   same-site it signed in). Safari and recent Chrome treat `hkaimsc.firebaseapp.com` as a third
   party to `your-app.vercel.app`. The fix Firebase documents: set `VITE_FIREBASE_AUTH_DOMAIN` to
   your deployed domain, and add `https://your-app.vercel.app/__/auth/handler` to *Authorized
   redirect URIs* on the *Web client* OAuth ID in Google Cloud console. `vercel.json` already
   forwards `/__/auth/*` to Firebase. That rewrite has not been tried on a real deploy yet, so
   check the popup sign-in on desktop still works after switching.

Google sign-in is already enabled for the Android app, so no provider setup is needed. The
Firestore rules in `../firebase/firestore.rules` already cover a web client: everything lives under
`users/{uid}` and only that uid can read or write it.

### Testing against the emulators

`npm run emulators` (needs Java) starts the Auth and Firestore emulators with the repo's real
`firestore.rules`, under a `demo-hakai` project that never touches production. `npm run
dev:emulator` serves the app on port 5174 pointed at them.

## Deploy (Vercel)

Import the repository in Vercel with **Root Directory = `web`**. Vercel detects Vite. Add the three
`VITE_FIREBASE_*` variables in the project settings, then deploy. `api/yt.ts` and `api/stream.ts`
deploy as functions automatically, and `vercel.json` sends every other path to the SPA.

Audio passes through `api/stream.ts`, so it counts against the plan's function bandwidth: a
four-minute song is about 4 MB. That is plenty for one person on the Hobby plan, but not for a
public site.

## How it fits together

```
src/            React app
  lib/library.ts   every Firestore read/write — the web twin of FirestoreUserDataSource.kt
  lib/recommend.ts taste profile + ranking for Home and autoplay (14-day half-life, like Android)
  lib/identity.ts  song vs. upload: collapses "(Official Video)", "(Lyrics)" etc. into one song
  state/player.tsx queue, engine switching, listening log, Media Session
  state/engines.ts <audio> engine (default) and the optional YouTube IFrame fallback
server/         InnerTube proxy: search, suggestions, related, playlists, channels
  stream.ts      resolves a song's audio and serves it in byte ranges
api/            the Vercel functions wrapping server/ (Vite serves the same handlers in dev)
```

**Why a proxy.** YouTube's InnerTube API refuses browser calls (the CORS preflight comes back 403),
so discovery requests go through `/api/yt`. It only ever returns metadata, and responses are cached
at the CDN (`s-maxage`), so repeat searches don't reach YouTube.

**Why audio comes through the server, and why that means no ads.** Songs play in a plain
`<audio>` element, never in YouTube's player, so there is nowhere for an ad to appear. The
stream url is resolved server-side as the visionOS client, the same identity the Android app's
DirectStreamResolver tries first. Those urls only work for the IP and user agent that asked for
them, so the browser can't fetch them directly: `/api/stream` fetches them and passes the bytes
on, 1 MB per range request, which is how `<audio>` asks for media anyway, so seeking works. Plain
audio also gets the browser's media session, so a phone keeps playing with the screen locked.

**Why Invidious on the deployed site.** YouTube refuses stream requests from data-centre IPs: from
Vercel every song comes back `LOGIN_REQUIRED` (tested 2026-12-13), while the same code on a home
connection works. So a deployed build gets its audio from a public
[Invidious](https://docs.invidious.io/instances/) instance instead, asked straight from the
browser (`src/lib/sources.ts`): the instance list comes from api.invidious.io, and with
`local=true` the instance relays the audio, so the browser still plays a plain `<audio>` element
with no ads. The dev server does the reverse: our own stream first, Invidious as the fallback.
`VITE_AUDIO_PRIMARY=direct|invidious` overrides either. The catch: only a handful of public
instances work at any time, they come and go, the first song of a visit is slower to start (about
10 s in testing) while an instance is found, and the instance's operator can see what you play.

When a song won't stream, the player retries once, then looks for another upload of the same
song. If that fails too it skips the song with a message. Under *Autoplay* in Now Playing there is
an opt-in switch to use YouTube's player for those songs instead; it is off by default because
that player can show ads, and a "YouTube player" badge shows whenever it is in use.

**Sync contract.** Playlists are one document each: `title, createdAt, updatedAt, trackIds[],
tracks[]`, with UUID document ids. Android resolves conflicts last-write-wins on `updatedAt`, so
every web edit bumps it. A delete writes a tombstone in `deletions/` and removes the document in
one batch, so the Android app doesn't bring the playlist back on its next pull. Listening events
use the same fields Android writes, so web listening feeds the phone's recommendations too.

## Known limits

- **The deployed site depends on public Invidious instances.** If none of them answer, songs are
  skipped. On 2026-12-13 one of the four healthiest instances served audio.
- **It depends on the visionOS client staying open.** If YouTube starts requiring a PO token or a
  sign-in for it, as already happened to the IOS and ANDROID_VR clients (tested 2026-12-13), every
  song fails to stream and gets skipped until the client in `server/innertube.ts` is changed.
  The Android app has the same dependency.
- **Safari and iOS are untested.** The audio is AAC in MP4, the most widely supported format,
  but it has only been played in Chromium so far.
- **Background playback on phones is untested on a real device.** `<audio>` with a media session
  is the mechanism browsers keep alive with the screen locked, but it hasn't been tried on one.
- **No downloads or offline audio.** The web app plays streams only.
