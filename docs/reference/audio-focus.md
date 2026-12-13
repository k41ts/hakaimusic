# Audio focus

Written 2026-09-02.

## The problem

Playing a video in another app — WhatsApp, Instagram, a browser — silenced HakaiMusic. That is
Android's default: an app that starts media requests `AUDIOFOCUS_GAIN`, everyone else is told they
lost focus, and a well-behaved player pauses. Media3's `setAudioAttributes(..., handleAudioFocus =
true)` implements exactly that policy, and nothing else in the app had a say in it.

It also only ever covered ExoPlayer. When the WebView engine is the active player — which is the
normal path for a YouTube track, see [playback.md](playback.md) §7 — Media3's focus handling was not
in the picture at all.

## The policy

`playback/focus/PlaybackFocusController` owns focus now; `handleAudioFocus` is off.

| Event | What happens |
|---|---|
| Playback starts (`onIsPlayingChanged(true)`) | Request `AUDIOFOCUS_GAIN`, usage `MEDIA`, content `MUSIC` |
| Focus lost, device **not** in a telephony mode | **Keep playing.** The two streams mix; the user decides which to stop |
| Focus lost, device **in** a telephony mode | Pause, and remember that this pause was ours |
| `LOSS_TRANSIENT_CAN_DUCK` | Duck to 30% if the active player supports `COMMAND_SET_VOLUME`, otherwise keep playing |
| Focus regained | Un-duck; resume **only** if the pause above was ours |
| Queue emptied / player idle | Abandon focus |

Keeping playback alive through a media focus loss is a deliberate departure from the platform
convention. It is what was asked for, and it is applied uniformly to both engines.

## Telling a call apart from a video

Android tells a focus listener **what** happened to focus, never **who** took it. There is no
supported way to identify the app that grabbed focus, and `READ_PHONE_STATE` — which would give real
call state — is a dangerous permission this app does not ask for and does not want.

What is available without any permission is `AudioManager.getMode()`. The device moves into a
telephony mode for a call and does not for another app's video:

- `MODE_RINGTONE` — a call is ringing
- `MODE_IN_CALL` — a cellular call is up
- `MODE_IN_COMMUNICATION` — a VoIP call is up (WhatsApp calls, Meet, Discord)
- `MODE_CALL_SCREENING` (4, API 30+) — the call is being screened

That is the whole heuristic. Its known limits, stated plainly:

- **It is a mode check, not caller identification.** Any app that puts the device into a
  communication mode counts as a call, because from the listener's side it is one.
- **Mode and focus are not delivered atomically.** The mode is sometimes set slightly after the
  focus callback runs, so a loss that does not look like telephony is re-examined at +300 ms and
  +900 ms before it is accepted as competing media. A ring that lands outside that window would be
  treated as another app's audio for as long as it takes the platform to catch up.
- **A VoIP call that never changes the audio mode would be missed.** Nothing in the platform
  guarantees an app sets the mode.

Nothing here inspects the foreground app, the notification stream or the process list. If the
distinction has to be better than this, it needs `READ_PHONE_STATE`, and that is a product decision
rather than an implementation one.

## The WebView half

Chromium runs its own focus policy inside the WebView and will pause the video element when another
app takes focus, no matter what this app decided. `WebViewPlaybackEngine.reassertPlaybackIntent`
handles that: when the page reports paused while the engine's own `playWhenReady` is still true, it
re-sends the play command, at most three times per load.

The guard is that every pause originating inside HakaiMusic — the user, the notification, the media
button, the focus controller during a call — goes through `handleSetPlayWhenReady(false)` first and
clears the intent. So the engine only argues with a pause that nothing in this app asked for.

## What is not affected

Media buttons, Bluetooth and headset controls, the media notification and the lock-screen controls
all run through `MediaSession` and are untouched by any of this. `setHandleAudioBecomingNoisy(true)`
still pauses when headphones are unplugged.
