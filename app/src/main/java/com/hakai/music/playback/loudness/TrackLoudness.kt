package com.hakai.music.playback.loudness

import kotlin.math.pow

/**
 * Per-track playback gain, derived from the loudness YouTube already measured for the track.
 *
 * A player response carries `playerConfig.audioConfig.loudnessDb`: how much louder than YouTube's
 * own reference level this upload is. Two uploads of the same song, mastered or re-encoded
 * differently, carry different numbers — which is exactly why moving between uploaders means
 * moving between volumes unless something attenuates by that difference.
 *
 * The value arrives from whichever path resolved the track, so it is kept here rather than on any
 * one resolver: the direct resolver, the WebView resolver and the WebView playback engine all see a
 * player response, and the engine that ends up playing may not be the one that fetched it.
 */
object TrackLoudness {

    /**
     * Attenuation only, never amplification. Raising a quiet track would raise its noise floor and
     * spend headroom the mastering engineer deliberately left, so a track quieter than the
     * reference is simply left alone.
     */
    const val MAX_GAIN = 1f

    /** A floor, so an absurd or mis-parsed measurement cannot mute a track outright. */
    const val MIN_GAIN = 0.1f

    private const val CAPACITY = 128

    private val measured = object : LinkedHashMap<String, Double>(CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Double>): Boolean = size > CAPACITY
    }

    @Synchronized
    fun record(trackId: String, loudnessDb: Double?) {
        if (loudnessDb == null || !loudnessDb.isFinite()) return
        measured[trackId] = loudnessDb
    }

    /** For a song played from another upload: the level is that upload's, not its own. */
    @Synchronized
    fun copy(from: String, to: String) {
        measured[from]?.let { measured[to] = it }
    }

    /** [MAX_GAIN] when nothing has been measured for this track, so an unknown track plays as-is. */
    @Synchronized
    fun gainFor(trackId: String?): Float = gain(trackId?.let { measured[it] })

    @Synchronized
    fun clear() = measured.clear()

    /** dB above the reference to a linear multiplier, clamped into [[MIN_GAIN], [MAX_GAIN]]. */
    fun gain(loudnessDb: Double?): Float {
        if (loudnessDb == null || !loudnessDb.isFinite()) return MAX_GAIN
        val linear = 10.0.pow(-loudnessDb / 20.0)
        return linear.coerceIn(MIN_GAIN.toDouble(), MAX_GAIN.toDouble()).toFloat()
    }
}
