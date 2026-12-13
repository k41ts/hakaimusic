package com.hakai.music.domain.recommendation

/** How one strategy's contribution breaks down by artist attribution. */
data class SourceCounts(
    val total: Int,
    val currentArtist: Int,
    val unknownArtist: Int,
    val otherArtist: Int,
)

/**
 * Where the candidates went.
 *
 * "48 candidates" is not a useful number: several of those are the same song, several are not music,
 * and several are the track already playing. This counts the stages separately so the question
 * "how many current-artist tracks entered, and where did they disappear" has an answer.
 */
data class CandidatePoolReport(
    val bySource: Map<CandidateSource, SourceCounts>,
    val rawCandidates: Int,
    /** Distinct underlying songs, after collapsing uploads of the same track. */
    val uniqueTracks: Int,
    val uniqueCurrentArtistTracks: Int,
    val unknownArtistCandidates: Int,
    val droppedAsDuplicate: Int,
    val droppedAsNonMusic: Int,
    val droppedAsSeed: Int,
    /** Current-artist songs that survive every filter — what the ranking actually gets to choose. */
    val usableCurrentArtistTracks: Int,
) {
    fun summary(): String = buildString {
        append("raw=$rawCandidates unique=$uniqueTracks ")
        append("currentArtistUnique=$uniqueCurrentArtistTracks usable=$usableCurrentArtistTracks ")
        append("unknownArtist=$unknownArtistCandidates ")
        append("dropped[dupe=$droppedAsDuplicate nonMusic=$droppedAsNonMusic seed=$droppedAsSeed]")
    }

    fun perSource(): String = bySource.entries.joinToString(" ") { (source, counts) ->
        "${source.name}[total=${counts.total} cur=${counts.currentArtist} " +
            "unk=${counts.unknownArtist} other=${counts.otherArtist}]"
    }
}

/**
 * Measures the candidate pipeline without changing it.
 *
 * Deliberately a separate, pure function rather than instrumentation threaded through the ranker:
 * the ranker's job is to rank, and a diagnostic that alters the thing it measures is worse than no
 * diagnostic. It re-derives the same identities and classifications the ranker will, which costs a
 * little work and keeps the two from drifting apart.
 */
object CandidatePoolDiagnostics {

    fun analyse(
        candidates: List<Candidate>,
        context: QueueContext?,
        musicFloor: Double?,
        excludeNormalizedIds: Set<String> = emptySet(),
        excludeTrackIds: Set<String> = emptySet(),
    ): CandidatePoolReport {
        val bySource = mutableMapOf<CandidateSource, MutableList<TrackIdentity>>()
        val seenSongs = mutableSetOf<String>()
        val currentArtistSongs = mutableSetOf<String>()
        val usableCurrentArtistSongs = mutableSetOf<String>()

        var unknownArtist = 0
        var droppedAsDuplicate = 0
        var droppedAsNonMusic = 0
        var droppedAsSeed = 0

        candidates.forEach { candidate ->
            val identity = TrackMetadata.of(candidate.track)
            val isCurrentArtist = context != null && identity.artists.any { it in context.artists }

            candidate.sources.forEach { source ->
                bySource.getOrPut(source) { mutableListOf() } += identity
            }
            if (identity.artists.isEmpty()) unknownArtist += 1

            val excluded = identity.trackId in excludeTrackIds ||
                identity.aliasTrackIds.any { it in excludeNormalizedIds } ||
                identity.baseAliasIds.any { it in excludeNormalizedIds }
            if (excluded) {
                droppedAsSeed += 1
                return@forEach
            }

            // Counted once per *song*, not per upload: four uploads of one track are one candidate
            // as far as a queue is concerned.
            val firstTimeSeen = seenSongs.add(identity.normalizedTrackId)
            if (!firstTimeSeen) {
                droppedAsDuplicate += 1
                return@forEach
            }
            if (isCurrentArtist) currentArtistSongs += identity.normalizedTrackId

            val classification = ContentClassifier.classify(candidate.track)
            val passesFloor = musicFloor == null || classification.musicScore >= musicFloor
            if (!passesFloor) {
                droppedAsNonMusic += 1
                return@forEach
            }
            if (isCurrentArtist) usableCurrentArtistSongs += identity.normalizedTrackId
        }

        return CandidatePoolReport(
            bySource = bySource.mapValues { (_, identities) -> identities.counts(context) },
            rawCandidates = candidates.size,
            uniqueTracks = seenSongs.size,
            uniqueCurrentArtistTracks = currentArtistSongs.size,
            unknownArtistCandidates = unknownArtist,
            droppedAsDuplicate = droppedAsDuplicate,
            droppedAsNonMusic = droppedAsNonMusic,
            droppedAsSeed = droppedAsSeed,
            usableCurrentArtistTracks = usableCurrentArtistSongs.size,
        )
    }

    private fun List<TrackIdentity>.counts(context: QueueContext?): SourceCounts {
        val current = count { identity -> identity.artists.any { context?.artists?.contains(it) == true } }
        val unknown = count { it.artists.isEmpty() }
        return SourceCounts(
            total = size,
            currentArtist = current,
            unknownArtist = unknown,
            otherArtist = size - current - unknown,
        )
    }
}
