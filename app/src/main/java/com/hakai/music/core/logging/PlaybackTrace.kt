package com.hakai.music.core.logging

import android.util.Log
import com.hakai.music.BuildConfig

/**
 * One greppable line per stage of the resolve-to-audio pipeline.
 *
 * Every stage is emitted with the same `HakaiTrace` tag so a single logcat filter shows the whole
 * chain in order. Nothing secret is ever passed in here: callers hand over shapes and counts, and
 * URLs go through [safeUrl], which keeps the host and drops everything that can identify a session.
 */
object PlaybackTrace {

    private const val TAG = "HakaiTrace"

    enum class Stage {
        RESOLVE_REQUEST,
        RESOLVE_CACHE_HIT,
        WEBVIEW_CREATE,
        WEBVIEW_PAGE_STARTED,
        WEBVIEW_PAGE_FINISHED,
        WEBVIEW_SCRIPT_INJECTED,
        BRIDGE_EVENT,
        BRIDGE_REJECTED,
        PLAYER_RESPONSE,
        PLAYABILITY,
        FORMATS,
        FORMAT_SELECTED,
        STREAM_READY,
        RESOLVE_FAILED,
        DATASPEC_IN,
        DATASPEC_OUT,
        EXO_STATE,
        EXO_ERROR,
        EXO_AUDIO,
        DOWNLOAD_RESOLVE,
        DOWNLOAD_HTTP,
        DOWNLOAD_STORED,
        DOWNLOAD_FAILED,
    }

    fun log(stage: Stage, trackId: String?, detail: String) {
        val id = trackId ?: "-"
        Log.i(TAG, "${stage.name} track=$id $detail")
    }

    fun warn(stage: Stage, trackId: String?, detail: String, throwable: Throwable? = null) {
        val id = trackId ?: "-"
        Log.w(TAG, "${stage.name} track=$id $detail", throwable)
    }

    /**
     * A stream URL carries the session material that makes it playable, so only its shape is ever
     * logged: scheme, host, path, and whether the query announces an expiry. In a release build even
     * that is withheld.
     */
    fun safeUrl(url: String): String {
        if (!BuildConfig.DEBUG) return "<redacted>"
        val withoutQuery = url.substringBefore('?')
        val hasExpire = url.contains("expire=")
        val queryLength = url.length - withoutQuery.length
        return "$withoutQuery [queryChars=$queryLength expire=$hasExpire]"
    }
}
