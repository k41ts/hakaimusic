package com.hakai.music.core.logging

import android.util.Log
import com.hakai.music.BuildConfig

/**
 * Structured logging. Tags are fixed so log output can be filtered per subsystem.
 *
 * Secrets never reach this class: callers must not pass cookies, tokens, authorization
 * headers, PO tokens, stream URLs or credentials into any message.
 */
enum class LogArea(val tag: String) {
    SEARCH("[SEARCH]"),
    RESOLVE("[RESOLVE]"),
    PLAYER("[PLAYER]"),
    FOCUS("[FOCUS]"),
    DOWNLOAD("[DOWNLOAD]"),
    WEBVIEW("[WEBVIEW]"),
    DATABASE("[DATABASE]"),
    CONFIG("[CONFIG]"),
    CLOUD("[CLOUD]"),
    UPDATE("[UPDATE]"),
}

object HakaiLog {

    private const val TAG = "HakaiMusic"

    fun debug(area: LogArea, message: () -> String) {
        if (BuildConfig.DEBUG) Log.d(TAG, "${area.tag} ${message()}")
    }

    fun info(area: LogArea, message: () -> String) {
        if (BuildConfig.DEBUG) Log.i(TAG, "${area.tag} ${message()}")
    }

    fun warn(area: LogArea, message: String, throwable: Throwable? = null) {
        Log.w(TAG, "${area.tag} $message", throwable)
    }

    fun error(area: LogArea, message: String, throwable: Throwable? = null) {
        Log.e(TAG, "${area.tag} $message", throwable)
    }
}
