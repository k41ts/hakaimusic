package com.hakai.music.core.util

import javax.inject.Inject
import javax.inject.Singleton

/** Injected so time-dependent behaviour (history, retry backoff, stream expiry) is testable. */
interface Clock {
    fun nowMillis(): Long
    fun elapsedRealtimeMillis(): Long
}

@Singleton
class SystemClock @Inject constructor() : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
    override fun elapsedRealtimeMillis(): Long = android.os.SystemClock.elapsedRealtime()
}
