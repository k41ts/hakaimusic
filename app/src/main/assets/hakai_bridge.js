/*
 * HakaiMusic WebView bridge.
 *
 * Runs inside the YouTube embed page. It does two jobs:
 *   1. hands the native side the player response, so stream URLs come from YouTube's own player
 *      rather than from a reimplemented signature cipher;
 *   2. drives the embedded player when the WebView is acting as the playback engine.
 *
 * Everything crossing the boundary carries the session id it was created with. A WebView that
 * outlives its session can therefore never mutate the state of a newer one.
 */
(function () {
  "use strict";

  if (window.__hakaiBridgeInstalled) {
    return "already-installed";
  }
  window.__hakaiBridgeInstalled = true;

  var SESSION_ID = window.__hakaiSessionId;
  var OK = "ok";
  var ERR = "error";

  var player = null;
  var pollTimer = null;
  var wantedPlayerResponses = Object.create(null);
  var lastDiag = null;
  // The level native asked for, 0..100, or null until it says. The page remembers its own volume
  // and mute across loads (and mutes itself when autoplay is refused), so setting it once is not
  // enough: it is re-applied whenever the page has drifted from it.
  var wantedVolume = null;

  // The poll runs twice a second; repeating an unchanged diagnostic would bury everything else.
  function diag(payload) {
    var key = JSON.stringify(payload);
    if (key === lastDiag) return;
    lastDiag = key;
    post("DIAG", payload);
  }

  function post(type, payload) {
    if (!window.hakaiBridge) return;
    try {
      window.hakaiBridge.postMessage(
        SESSION_ID,
        type,
        JSON.stringify(payload === undefined ? {} : payload),
        window.self === window.top
      );
    } catch (e) {
      // A failed post must never break the page; the native side times out instead.
    }
  }

  function reportError(where, detail) {
    post("FAILED", { where: String(where), detail: String(detail) });
  }

  function findPlayer() {
    var el = document.getElementById("movie_player");
    return el && typeof el.getPlayerState === "function" ? el : null;
  }

  var STATE_BY_CODE = {
    "-1": "IDLE",
    "0": "ENDED",
    "1": "READY",
    "2": "READY",
    "3": "BUFFERING",
    "5": "READY"
  };

  function currentVideoId() {
    try {
      var res = player.getPlayerResponse();
      return res && res.videoDetails ? res.videoDetails.videoId : null;
    } catch (e) {
      return null;
    }
  }

  function emitState() {
    if (!player) return;
    var code = String(player.getPlayerState());
    post("STATE_CHANGED", {
      state: STATE_BY_CODE[code] || "IDLE",
      playing: code === "1",
      videoId: currentVideoId()
    });
  }

  function mediaElement() {
    return document.querySelector("#movie_player video") || document.querySelector("video");
  }

  function isMuted() {
    try {
      if (player.isMuted && player.isMuted()) return true;
    } catch (e) { /* not ready */ }
    var v = mediaElement();
    return !!(v && v.muted);
  }

  function applyVolume() {
    if (!player || wantedVolume === null) return;
    try {
      if (wantedVolume > 0) {
        if (player.unMute) player.unMute();
        var v = mediaElement();
        if (v && v.muted) v.muted = false;
      }
      player.setVolume(wantedVolume);
    } catch (e) {
      reportError("volume", e && e.message);
    }
  }

  function enforceVolume() {
    if (!player || wantedVolume === null) return;
    var drifted;
    try {
      drifted = Math.abs((player.getVolume() || 0) - wantedVolume) > 1 || (wantedVolume > 0 && isMuted());
    } catch (e) {
      return;
    }
    if (drifted) {
      diag({ where: "volume", wanted: wantedVolume, muted: isMuted() });
      applyVolume();
    }
  }

  function emitProgress() {
    if (!player) return;
    var code = player.getPlayerState();
    post("PROGRESS", {
      videoId: currentVideoId(),
      playing: code === 1,
      muted: isMuted(),
      positionMs: Math.round((player.getCurrentTime() || 0) * 1000),
      durationMs: Math.round((player.getDuration() || 0) * 1000),
      bufferedFraction: player.getVideoLoadedFraction() || 0
    });
  }

  function deliverPlayerResponse() {
    if (!player) return;
    var res;
    try {
      res = player.getPlayerResponse();
    } catch (e) {
      diag({ where: "getPlayerResponse", threw: String(e && e.message) });
      return;
    }
    if (!res) {
      diag({ where: "getPlayerResponse", result: "null", state: player.getPlayerState() });
      return;
    }
    if (!res.videoDetails) {
      var ps = res.playabilityStatus || {};
      diag({
        where: "getPlayerResponse",
        result: "no-videoDetails",
        keys: Object.keys(res),
        status: ps.status || null,
        reason: ps.reason || null,
        subreason: (ps.errorScreen && ps.errorScreen.playerErrorMessageRenderer &&
                    ps.errorScreen.playerErrorMessageRenderer.subreason)
                   ? JSON.stringify(ps.errorScreen.playerErrorMessageRenderer.subreason).slice(0, 300)
                   : null,
        href: String(location.href),
        state: player.getPlayerState()
      });
      return;
    }
    var videoId = res.videoDetails.videoId;
    diag({
      where: "getPlayerResponse",
      result: "ok",
      videoId: videoId,
      wanted: Object.keys(wantedPlayerResponses),
      hasStreamingData: !!res.streamingData,
      adaptiveCount: res.streamingData && res.streamingData.adaptiveFormats ? res.streamingData.adaptiveFormats.length : 0,
      progressiveCount: res.streamingData && res.streamingData.formats ? res.streamingData.formats.length : 0,
      playability: res.playabilityStatus ? res.playabilityStatus.status : null
    });
    if (!videoId || !wantedPlayerResponses[videoId]) return;
    delete wantedPlayerResponses[videoId];
    post("PLAYER_RESPONSE", {
      videoId: videoId,
      playabilityStatus: res.playabilityStatus || null,
      videoDetails: res.videoDetails,
      streamingData: res.streamingData || null,
      // Only the audio config, not the whole playerConfig: it is the loudness measurement the
      // normaliser needs, and the rest of that object is page plumbing this app has no use for.
      playerConfig: res.playerConfig && res.playerConfig.audioConfig
        ? { audioConfig: res.playerConfig.audioConfig }
        : null
    });
  }

  function attach(p) {
    player = p;
    // The watch page starts its own playback. Muting the moment the bridge attaches keeps this
    // surface silent: it exists to report the player response, and audio is ExoPlayer's job.
    // The fallback engine re-enables volume explicitly when it takes over.
    try { p.setVolume(0); } catch (e) { /* player not ready for volume yet */ }
    try {
      p.addEventListener("onStateChange", function () {
        enforceVolume();
        emitState();
        deliverPlayerResponse();
      });
      p.addEventListener("onError", function (code) {
        reportError("player", code);
      });
    } catch (e) {
      reportError("attach", e && e.message);
    }
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = setInterval(function () {
      enforceVolume();
      emitProgress();
      deliverPlayerResponse();
    }, 500);
    post("CONNECTED", {
      href: String(location.href),
      state: p.getPlayerState(),
      hasGetPlayerResponse: typeof p.getPlayerResponse === "function",
      hasLoadVideoByPlayerVars: typeof p.loadVideoByPlayerVars === "function",
      hasPreload: typeof p.preloadVideoByPlayerVars === "function"
    });
    emitState();
  }

  (function waitForPlayer(attempt) {
    var p = findPlayer();
    if (p) {
      attach(p);
    } else if (attempt < 120) {
      setTimeout(function () {
        waitForPlayer(attempt + 1);
      }, 250);
    } else {
      reportError("waitForPlayer", "timeout");
    }
  })(0);

  /**
   * Native entry point. Returns "ok"/"error" synchronously so the native side gets immediate
   * validation instead of discovering a malformed command through a missing event.
   */
  window.hakaiCommand = function (raw) {
    if (!player) return ERR;
    var cmd;
    try {
      cmd = JSON.parse(raw);
    } catch (e) {
      return ERR;
    }
    if (!cmd || cmd.sessionId !== SESSION_ID) return ERR;
    if (cmd.type !== "BATCH") {
      post("DIAG", { where: "command", type: cmd.type, state: player.getPlayerState() });
    }

    try {
      switch (cmd.type) {
        case "BATCH":
          if (!Array.isArray(cmd.actions)) return ERR;
          cmd.actions.forEach(function (action) {
            window.hakaiCommand(JSON.stringify(action));
          });
          return OK;

        case "LOAD":
          if (typeof cmd.videoId !== "string" || cmd.videoId.length !== 11) return ERR;
          wantedPlayerResponses[cmd.videoId] = true;
          var start = typeof cmd.startSeconds === "number" ? cmd.startSeconds : 0;
          // The host navigates to the watch page for the requested id, so most of the time the
          // right video is already loaded. Re-loading it through loadVideoByPlayerVars resets the
          // watch-page player to UNSTARTED and it never recovers, so only switch when the video
          // genuinely differs, and then through the public loadVideoById.
          if (currentVideoId() === cmd.videoId) {
            if (start > 0) player.seekTo(start, true);
          } else if (typeof player.loadVideoById === "function") {
            player.loadVideoById({ videoId: cmd.videoId, startSeconds: start });
          } else {
            return ERR;
          }
          if (cmd.playWhenReady === false) player.pauseVideo();
          else player.playVideo();
          return OK;

        case "PRELOAD":
          if (typeof cmd.videoId !== "string" || cmd.videoId.length !== 11) return ERR;
          // Deliberately inert on the watch page. preloadVideoByPlayerVars belongs to the embed
          // player; on a watch page it swaps the video that is currently playing, which is how the
          // next queue item used to steal playback from the current one. The page buffers ahead on
          // its own, so there is nothing worth risking here.
          return OK;

        case "REQUEST_PLAYER_RESPONSE":
          if (typeof cmd.videoId !== "string" || cmd.videoId.length !== 11) return ERR;
          wantedPlayerResponses[cmd.videoId] = true;
          deliverPlayerResponse();
          return OK;

        case "SET_PLAY_WHEN_READY":
          if (typeof cmd.playWhenReady !== "boolean") return ERR;
          if (cmd.playWhenReady) player.playVideo();
          else player.pauseVideo();
          return OK;

        case "SEEK_TO":
          if (typeof cmd.positionSeconds !== "number") return ERR;
          player.seekTo(cmd.positionSeconds, true);
          return OK;

        case "SET_SPEED":
          if (typeof cmd.speed !== "number") return ERR;
          player.setPlaybackRate(Math.min(2, Math.max(0.25, cmd.speed)));
          return OK;

        case "SET_VOLUME":
          if (typeof cmd.volume !== "number" || cmd.volume < 0 || cmd.volume > 1) return ERR;
          wantedVolume = Math.round(cmd.volume * 100);
          applyVolume();
          return OK;

        case "STOP":
          player.stopVideo();
          return OK;

        default:
          return ERR;
      }
    } catch (e) {
      reportError(cmd.type, e && e.message);
      return ERR;
    }
  };

  return "installed";
})();
