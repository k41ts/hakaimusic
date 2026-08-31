// Strips the ad-carrying fields out of every player response before the page's own player reads it.
//
// This must run at document start. The watch page assigns `ytInitialPlayerResponse` while the
// document is still parsing, so anything injected at onPageFinished (which is when hakai_bridge.js
// arrives) is far too late to touch the first track.
//
// Only ad fields are removed. `streamingData`, `videoDetails` and `playabilityStatus` are never
// touched, because the resolver and the WebView engine both depend on them.
(function () {
  'use strict';
  if (window.__hakaiSanitizerInstalled) return;
  window.__hakaiSanitizerInstalled = true;

  var AD_FIELDS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams'];

  var stats = { calls: 0, stripped: 0, fields: {}, hits: [], failures: [] };
  window.__hakaiSanitizerStats = stats;

  // A field we could not strip is the case that matters: it means an ad survived into the player,
  // so it is recorded and logged rather than swallowed, and shows up in the on-device readout.
  function failed(where, error) {
    stats.failures.push(where + ':' + error);
    console.log('[HakaiSanitizer] FAILED at ' + where + ': ' + error);
  }

  function looksLikePlayerResponse(value) {
    return !!value && typeof value === 'object' &&
      ('streamingData' in value || 'playabilityStatus' in value || 'videoDetails' in value);
  }

  function sanitize(response, where) {
    if (!looksLikePlayerResponse(response)) return response;
    stats.calls++;
    var removed = [];
    for (var i = 0; i < AD_FIELDS.length; i++) {
      var field = AD_FIELDS[i];
      if (response[field] != null) {
        try {
          delete response[field];
          removed.push(field);
          stats.fields[field] = (stats.fields[field] || 0) + 1;
        } catch (e) {
          failed(where + '/' + field, e);
        }
      }
    }
    // Emptied rather than deleted: the player treats a missing annotations list as a hard error.
    try {
      if (response.annotations) { response.annotations = []; removed.push('annotations'); }
    } catch (e) {
      failed(where + '/annotations', e);
    }
    try {
      if (response.endscreen) { delete response.endscreen; removed.push('endscreen'); }
    } catch (e) {
      failed(where + '/endscreen', e);
    }

    if (removed.length) {
      stats.stripped++;
      stats.hits.push(where + ':' + removed.join(','));
      console.log('[HakaiSanitizer] stripped ' + removed.join(',') + ' at ' + where);
    } else {
      console.log('[HakaiSanitizer] clean response at ' + where);
    }
    return response;
  }
  window.__hakaiSanitize = sanitize;

  // 1. The bootstrap assignment the watch page makes inline while parsing.
  var initial;
  try {
    Object.defineProperty(window, 'ytInitialPlayerResponse', {
      configurable: true,
      get: function () { return initial; },
      set: function (value) { initial = sanitize(value, 'ytInitialPlayerResponse'); },
    });
  } catch (e) {
    failed('ytInitialPlayerResponse/defineProperty', e);
  }

  function isPlayerUrl(url) {
    return typeof url === 'string' && /\/youtubei\/v1\/player(\?|$)/.test(url);
  }

  // 2. Subsequent navigations fetch /player over XHR; the player reads .response / .responseText.
  var open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__hakaiPlayerCall = isPlayerUrl(url);
    return open.apply(this, arguments);
  };

  // The replacement has to keep the type the caller asked for. An XHR opened with
  // responseType 'json' hands the player an object; giving it a JSON string instead would break
  // the page rather than clean it.
  function redefine(xhr, parsed) {
    var asJson = xhr.responseType === 'json';
    var value = asJson ? parsed : JSON.stringify(parsed);
    try {
      Object.defineProperty(xhr, 'response', { configurable: true, get: function () { return value; } });
      if (!asJson) {
        Object.defineProperty(xhr, 'responseText', {
          configurable: true,
          get: function () { return value; },
        });
      }
    } catch (e) {
      failed('xhr/redefine', e);
    }
  }

  // Reading `responseText` on a 'json' or 'blob' XHR throws, which silently skipped exactly the
  // requests the modern watch page makes. The parsed `response` is read directly in that case.
  function bodyOf(xhr) {
    if (xhr.responseType === 'json') return xhr.response;
    if (xhr.responseType === '' || xhr.responseType === 'text') {
      var raw = xhr.responseText;
      return raw ? JSON.parse(raw) : null;
    }
    return null;
  }

  var send = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function () {
    var xhr = this;
    if (xhr.__hakaiPlayerCall) {
      xhr.addEventListener('readystatechange', function () {
        if (xhr.readyState !== 4) return;
        try {
          var parsed = bodyOf(xhr);
          if (!parsed) return;
          redefine(xhr, sanitize(parsed, 'xhr/' + (xhr.responseType || 'text')));
        } catch (e) {
          failed('xhr/read', e);
        }
      });
    }
    return send.apply(this, arguments);
  };

  // 3. The same call is made through fetch on some page versions.
  var nativeFetch = window.fetch;
  if (nativeFetch) {
    window.fetch = function (input) {
      var url = typeof input === 'string' ? input : (input && input.url);
      var result = nativeFetch.apply(this, arguments);
      if (!isPlayerUrl(url)) return result;
      return result.then(function (response) {
        return response.clone().json().then(function (parsed) {
          return new Response(JSON.stringify(sanitize(parsed, 'fetch')), {
            status: response.status,
            statusText: response.statusText,
            headers: response.headers,
          });
        }).catch(function () { return response; });
      });
    };
  }

  console.log('[HakaiSanitizer] installed');
})();
