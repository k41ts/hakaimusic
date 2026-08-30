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

  function emitProgress() {
    if (!player) return;
    post("PROGRESS", {
      videoId: currentVideoId(),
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
      return;
    }
    if (!res || !res.videoDetails) return;
    var videoId = res.videoDetails.videoId;
    if (!videoId || !wantedPlayerResponses[videoId]) return;
    delete wantedPlayerResponses[videoId];
    post("PLAYER_RESPONSE", {
      videoId: videoId,
      playabilityStatus: res.playabilityStatus || null,
      videoDetails: res.videoDetails,
      streamingData: res.streamingData || null
    });
  }

  function attach(p) {
    player = p;
    try {
      p.addEventListener("onStateChange", function () {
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
      emitProgress();
      deliverPlayerResponse();
    }, 500);
    post("CONNECTED", { href: String(location.href) });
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
          player.loadVideoByPlayerVars({
            video_id: cmd.videoId,
            start: typeof cmd.startSeconds === "number" ? cmd.startSeconds : 0,
            autoplay: cmd.playWhenReady !== false,
            pause_at_start: cmd.playWhenReady === false
          });
          return OK;

        case "PRELOAD":
          if (typeof cmd.videoId !== "string" || cmd.videoId.length !== 11) return ERR;
          if (typeof player.preloadVideoByPlayerVars !== "function") return ERR;
          player.preloadVideoByPlayerVars({ video_id: cmd.videoId }, undefined, 60);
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
          player.setVolume(Math.round(cmd.volume * 100));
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
