# HakaiMusic web — design record

Style: **true black, lit by the cover**. Started as true-black flat (design-taste-frontend app style,
seed 960037117); revised the same day at Kai's request toward a streaming-service look: pictures that
fill the screen and fade into the black.

## Direction
- One black ground (#000). The chrome (top bar, sidebar, player bar) stays flat, divided by 1px
  #1a1a1a rules. The light comes from pictures, and gradients appear only as black scrims over them:
  - **Home billboard:** the featured song's 720p frame across the full width of the page, darkened from
    the left under the words and faded to black at the foot so the first row overlaps it. It shows the
    last song played, or the top new release for someone new.
  - **Playlist and channel headers:** the first cover blurred into a glow behind the header, sinking to
    black.
  - **Now playing:** a full-screen view that slides up over everything but the player bar. The song's
    picture is blurred across the whole screen, with the large cover and controls on the left and Up
    next on the right. It opens from the player bar or the mini player, and Escape closes it.
- No glass, no coloured gradients: every gradient is black over a picture.
- Surfaces rise by lightness alone: #000 ground, #111 surface, #1a1a1a hover, #2a2a2a raised.
  Only things that float (menus, dialogs, the tablet drawer) carry a shadow.
- **The face: the playing song's own colour.** `lib/coverHue.ts` reads the cover (i.ytimg.com allows
  CORS) and sets `--accent` to its dominant saturated hue at hsl(h 70% 66%), which holds 6:1 or more on
  black. Grey covers fall back to the phone app's lime #c6f24e. The accent marks only what is playing:
  the seek fill, the playing row or card title, the equaliser, the mini player's progress.
  It never goes on buttons, tabs or nav.
- Primary actions are inverted: a white pill or circle with black text and icons. Secondary actions
  are pills outlined by a 1px #444 line.
- **The signature element:** Up next shows the clock time each song will start if the queue plays
  through. It stops at the first song whose length is unknown and shows a dash from there.

## Type
- Inter Variable, self-hosted via @fontsource-variable/inter, for everything. The HAKAI wordmark is
  Inter at its black weight with 0.2em tracking; the phone app sets it the same way. No pixel face.
- Sizes: 12 meta, 14 body, 16 section, 18 now-playing title, 24 page title, 32 playlist name.
  Weights 500 / 600 / 700, with 700 only on the playlist name. Tabular figures on times and counts.

## Artwork
- Every cover is square, like a record sleeve, never a 16:9 video frame. Songs found through
  YouTube Music carry real album art (googleusercontent), requested at 226px for cards and rows and
  720px for the now-playing cover. A track that only has a video thumbnail (older playlist entries)
  shows hqdefault cropped to its centre, scaled past the 4:3 frame's black bars, or hq720 when large.
- A user playlist shows a 2×2 mosaic of its first four covers, as the phone app does, or one cover
  when it has fewer than four songs.
- Radii: artwork 4–6px, cover 8–10px, tiles 12px, dialogs 16px, controls fully round.

## Layout
- Desktop and tablet (above 760px): columns 232 / fluid; rows 56 top bar / fluid / 80 player bar. There
  is no right-hand column: Now playing is a full-screen view. The player bar collapses to zero height
  until a song is loaded.
- Phone (760px and below): a 52px top bar with the wordmark and account, a bottom nav with three
  destinations, a mini player above it, and a full-screen player sheet.
- Page gutter 32px, or 16px on phones. Shelves scroll sideways with hidden scrollbars and have arrow
  buttons in their header on desktop.

## Behaviour
- **Song radio.** Playing a song from search does not queue the rest of the search. The song plays
  alone, and autoplay continues with the artist (`lib/radio.ts`): two of the artist's own songs for
  each related song, deduplicated by title. Remasters and lyric uploads count as the same song, and
  trailers and reaction videos are skipped. Playlists, albums and shelves still play as lists.
- `window.prompt` and `window.confirm` are gone. `state/dialog.tsx` provides `askText` and
  `askConfirm` on a native `<dialog>`, which traps focus and closes on Escape.
- Motion is limited to feedback: press scale, hover fades, a slow zoom of a card's picture on hover,
  the Now playing slide, and the equaliser. All of it respects prefers-reduced-motion.

## Wrapped
- **Web (`/wrapped`):** one page. Period tabs, previous and next arrows, then the minutes over the
  top song's glow, the top artists, the top songs, listening by hour, and a few extra stats.
- **Phone:** a story, one full-screen card at a time. Each card has its own flat field of colour:
  black, lime #C6F24E, blue #2347F0, pink #FF5CA8 and orange #FF6A1F, with ink #0B0B0B or paper
  #F7F7F2. Text is the system sans at its black weight, tracked −0.04em.
  - Cards advance after 7s, a held finger pauses, and a tap on the left third goes back. The
    intro and the last card wait for a tap.
  - Motion:
    - Each card slides in a quarter-width with a fade and a 0.94 scale-in.
    - Lines rise 36dp in a stagger.
    - Numbers count up.
    - The top artist's photo springs in, damping 0.55.
    - Song rows tilt in.
    - The hour bars grow on springs, 28ms apart.
    - The intro's record turns.
    - The minutes card has a live equaliser.
    - Every duration follows Android's animation scale. At 0, everything sits still.
  - Status and navigation icons turn dark over the light cards.
- **The kept card:** lime, 9:16, laid out in units of the card's width. It shows the top artist's
  photo, the minutes, and the top five artists and songs. It saves to Pictures/HakaiMusic or goes
  to the share sheet, rendered in software so the photos come along.
- **Artist photos** come from the artist's YouTube Music page: the header banner, which Google crops
  to a square around the face when asked (`=w800-h800-p`). A song without an artist page is looked
  up by name, exact matches only. Without a photo, the artist's top song cover stands in. Channel
  pages on the web use the same photo.
- One artist page credited under two names ("Tulus", "Muhammad Tulus") counts as one artist, shown
  by the name it is credited under most.
