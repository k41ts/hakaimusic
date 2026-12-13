package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.Track
import kotlin.math.abs

/**
 * Scores candidates against a [TasteProfile], then picks a list that is varied as well as relevant.
 *
 * The model is a weighted sum of independent signals, and that is deliberate: every recommendation
 * can be explained by pointing at which signals fired and by how much. There is no training, no
 * embedding and no model file. This is a content-based and behavioural ranker — it has no data about
 * other listeners and makes no claim to the collaborative signals large services use.
 *
 *     score = sessionArtist + recentArtist + longTermArtist + curatedArtist + searchedArtist
 *           + language + style + trackAffinity
 *           + candidateSource + sourceAgreement + discovery
 *           + uploader                                  ← small, and capped by the penalty below
 *           − excessiveUploader − rejectedTrack − rejectedArtist − skipped
 *           + musicPriority
 *           − contentTypePenalty − duplicateTrack − artistRepetition − uploaderRepetition
 *
 * Two things are hard rules rather than weights: a freshly rejected track is dropped from the pool
 * entirely, and the per-artist and per-uploader caps are enforced while picking. Everything else is
 * a number that can be tuned in [RecommendationWeights].
 */
object RecommendationRanker {

    /** How much each kind of resemblance counts toward `currentTrackSimilarity`. */
    private const val RELATED_SHARE = 0.5
    private const val LANGUAGE_SHARE = 0.3
    private const val STYLE_SHARE = 0.2

    /**
     * @param includeHeard whether tracks already played on this device may appear. Top Daily wants
     * the familiar in the mix; Curated is only interested in what is new.
     * @param excludeTrackIds tracks the caller already has on screen or in the queue.
     */
    fun rank(
        candidates: List<Candidate>,
        profile: TasteProfile,
        limit: Int,
        weights: RecommendationWeights = RecommendationWeights(),
        includeHeard: Boolean = true,
        excludeTrackIds: Set<String> = emptySet(),
        excludeNormalizedIds: Set<String> = emptySet(),
        context: QueueContext? = null,
    ): RankedRecommendations {
        if (candidates.isEmpty() || limit <= 0) return RankedRecommendations(emptyList(), emptyList())

        // The same track found by several strategies is one candidate with several sources, not
        // several candidates — and the agreement between them is itself evidence.
        val merged = LinkedHashMap<String, Candidate>()
        candidates.forEach { candidate ->
            val existing = merged[candidate.track.id]
            merged[candidate.track.id] = existing?.merge(candidate) ?: candidate
        }

        val eligible = merged.values
            .filterNot { it.track.id in excludeTrackIds }
            .filterNot { profile.isRejected(it.track.id) }
            .filter { includeHeard || it.track.id !in profile.heardTrackIds }
            .map { candidate -> score(candidate, profile, weights, context) }
            // Both the exact song and every variant of it: a queue seeded on 群青 should not
            // offer the live take of 群青 three tracks later.
            .filterNot { candidate ->
                candidate.identity.aliasTrackIds.any { it in excludeNormalizedIds } ||
                    candidate.identity.baseAliasIds.any { it in excludeNormalizedIds }
            }
            .filter { candidate ->
                // A surface may refuse anything below a music threshold outright. Search leaves it
                // null, because a search for "YOASOBI interview" means what it says.
                val floor = weights.musicClassificationThreshold ?: return@filter true
                // A surface that wants songs never wants an hour-long compilation, however musical
                // its title reads: that is a playlist upload, not a pick.
                candidate.classification.musicScore >= floor &&
                    candidate.classification.type != ContentType.COMPILATION
            }

        return select(collapseDuplicates(eligible).toMutableList(), profile, limit, weights, context)
    }

    /**
     * Collapses uploads that are the same underlying song.
     *
     * Four video ids for `Tabun` — the official audio, a lyric video, a Topic upload and a
     * re-upload — are one track, and a queue containing all four is the failure this layer exists
     * to prevent. The survivor is chosen by provenance ([SourceQuality]), not by score, so a fan
     * re-upload found by three strategies still loses to YouTube's own Topic upload. The losers hand
     * their candidate sources to the survivor, because they are evidence about the same song.
     *
     * Meaningful variants keep their own identity and are never collapsed: a live take is a
     * different recording, and the listener chose it.
     */
    private fun collapseDuplicates(candidates: List<ScoredCandidate>): List<ScoredCandidate> {
        val groups = LinkedHashMap<String, ScoredCandidate>()
        // Every alias a group answers to. A bilingual upload registers both halves of its title, so
        // a later English-only upload of the same song finds the group through the English half.
        val aliasToGroup = mutableMapOf<String, String>()

        candidates.forEach { candidate ->
            val identity = candidate.identity
            val groupKey = identity.aliasTrackIds.firstNotNullOfOrNull { aliasToGroup[it] }
            val existing = groupKey?.let(groups::get)

            if (existing == null) {
                val key = identity.normalizedTrackId
                groups[key] = candidate
                identity.aliasTrackIds.forEach { aliasToGroup.putIfAbsent(it, key) }
                return@forEach
            }

            // With no artist to key on, the title alone carries the identity, so the durations have
            // to agree before two uploads are believed to be the same recording.
            val durationsMatch = ContentClassifier.durationsMatch(
                existing.candidate.track.durationMs,
                candidate.candidate.track.durationMs,
            )
            if (!existing.identity.isSameTrackAs(identity, durationsMatch)) {
                groups[identity.normalizedTrackId + "::" + identity.trackId] = candidate
                return@forEach
            }

            // Provenance decides; a tie falls to the better-scoring upload, so the choice is never
            // just whichever strategy happened to return first.
            val winner = when {
                candidate.quality > existing.quality -> candidate
                candidate.quality < existing.quality -> existing
                candidate.score > existing.score -> candidate
                else -> existing
            }
            val loser = if (winner === existing) candidate else existing
            groups[groupKey] = winner.copy(
                candidate = winner.candidate.copy(
                    sources = winner.candidate.sources + loser.candidate.sources,
                    seeds = winner.candidate.seeds + loser.candidate.seeds,
                ),
                collapsed = winner.collapsed + loser.collapsed + 1,
            )
            // The absorbed upload's aliases now point at this group too, so a third representation
            // matching either side joins the same song rather than starting a new one.
            identity.aliasTrackIds.forEach { aliasToGroup.putIfAbsent(it, groupKey) }
        }
        return groups.values.toList()
    }

    /**
     * Greedy selection with diversity applied as it goes.
     *
     * Re-sorting a finished list cannot fix diversity — it can only reorder the same crowded set.
     * Charging the repetition penalty *while* picking is what makes an artist's third track have to
     * beat someone else's first.
     *
     * Exploration slots are reserved rather than sprinkled: a fixed share of the list is filled only
     * from tracks the user has never played, so discovery cannot be crowded out by familiar material
     * that scores higher on every other signal.
     */
    private fun select(
        scored: MutableList<ScoredCandidate>,
        profile: TasteProfile,
        limit: Int,
        weights: RecommendationWeights,
        context: QueueContext?,
    ): RankedRecommendations {
        // Score order with no diversity applied at all. Kept only so an explanation can say where
        // a candidate would have landed had nothing been rearranged.
        val preDiversityRank = scored
            .sortedByDescending { it.score + it.contextScore }
            .withIndex()
            .associate { (index, candidate) -> candidate.identity.trackId to index + 1 }

        val explorationSlots = (limit * weights.explorationRatio).toInt()
        val chosen = mutableListOf<Track>()
        val explanations = mutableListOf<RecommendationExplanation>()
        val perArtist = mutableMapOf<String, Int>()
        val perUploader = mutableMapOf<String, Int>()
        val chosenNormalizedIds = mutableSetOf<String>()
        var unheardTaken = 0

        /** Candidates a cap turned away. Kept, because a cap must not leave the list short. */
        val cappedOut = mutableListOf<ScoredCandidate>()

        // The context signals are weighted by *where* a candidate would land. The opening
        // positions answer "what follows this song"; by the tail the question has widened back out
        // to "what does this listener like". One list, a changing question.
        fun adjusted(it: ScoredCandidate) =
            it.score +
                it.contextScore * contextWeightAt(chosen.size, weights) -
                repetitionPenalty(it, perArtist, perUploader, chosenNormalizedIds, context, weights)

        fun take(candidate: ScoredCandidate, viaExplorationSlot: Boolean) {
            // Measured before the counters move, so it is the number this slot was won with.
            val position = chosen.size
            val effective = adjusted(candidate)
            val penalty = repetitionPenalty(
                candidate, perArtist, perUploader, chosenNormalizedIds, context, weights,
            )
            candidate.identity.primaryArtist?.let { perArtist[it] = (perArtist[it] ?: 0) + 1 }
            candidate.identity.uploader?.lowercase()?.let {
                perUploader[it] = (perUploader[it] ?: 0) + 1
            }
            chosenNormalizedIds += candidate.identity.normalizedTrackId
            val unheard = candidate.identity.trackId !in profile.heardTrackIds
            if (unheard) unheardTaken += 1
            chosen += candidate.candidate.track
            explanations += candidate.explain(
                isExploration = viaExplorationSlot && unheard,
                isUnheard = unheard,
                context = context,
                stage = stageAt(position, weights),
                rankBeforeDiversity = preDiversityRank[candidate.identity.trackId] ?: 0,
                effectiveScore = effective,
                contextWeight = contextWeightAt(position, weights),
                repetitionPenalty = penalty,
            )
        }

        while (chosen.size < limit && scored.isNotEmpty()) {
            val remainingSlots = limit - chosen.size
            val explorationOnly = remainingSlots <= explorationSlots - unheardTaken

            // One pass for both maxima: each pick used to copy the pool through a filter and, when
            // that came back empty, score it all a second time.
            var bestAny: ScoredCandidate? = null
            var bestAnyScore = Double.NEGATIVE_INFINITY
            var bestUnheard: ScoredCandidate? = null
            var bestUnheardScore = Double.NEGATIVE_INFINITY
            for (candidate in scored) {
                val value = adjusted(candidate)
                if (value > bestAnyScore) {
                    bestAny = candidate
                    bestAnyScore = value
                }
                if (explorationOnly && candidate.identity.trackId !in profile.heardTrackIds &&
                    value > bestUnheardScore
                ) {
                    bestUnheard = candidate
                    bestUnheardScore = value
                }
            }
            val best = (if (explorationOnly) bestUnheard ?: bestAny else bestAny) ?: break

            scored.remove(best)

            val artist = best.identity.primaryArtist
            val uploader = best.identity.uploader?.lowercase()
            val overArtistCap = artist != null && (perArtist[artist] ?: 0) >= weights.maxPerArtist

            // An artist publishes on their own channel, so a per-uploader cap counts their own
            // catalogue against them. That is what broke the opening run on a real device:
            // three tracks from "YOASOBI and Echoes" filled the uploader cap, every further YOASOBI
            // song was set aside, and unrelated long-term artists took positions four and five.
            // The cap exists to stop one *channel* dominating with unrelated content, which is a
            // different thing from an artist's own songs.
            val overUploaderCap = !best.isCurrentArtistWithinRun(perArtist, context, weights) &&
                uploader != null && (perUploader[uploader] ?: 0) >= weights.maxPerUploader

            if (overArtistCap || overUploaderCap) {
                cappedOut += best
                continue
            }

            take(best, explorationOnly)
        }

        // A pool with only a handful of uploaders would otherwise hand back a list far shorter than
        // asked for. Diversity is a preference over a full list, not a reason to return three
        // tracks — so the uploader cap is relaxed to fill what is left, in score order. The artist
        // cap is not: six tracks by one artist is the failure this is all here to prevent.
        if (chosen.size < limit && cappedOut.isNotEmpty()) {
            cappedOut.sortedByDescending(::adjusted).forEach { candidate ->
                if (chosen.size >= limit) return@forEach
                val artist = candidate.identity.primaryArtist
                if (artist != null && (perArtist[artist] ?: 0) >= weights.maxPerArtist) return@forEach
                take(candidate, viaExplorationSlot = false)
            }
        }

        return RankedRecommendations(chosen, explanations)
    }

    /**
     * How much of the context score counts at [position].
     *
     * Full strength through the opening window, then a straight fade to the tail. Outside a queue
     * the window is zero and this is always the tail value, which is why Home is unaffected.
     */
    private fun contextWeightAt(position: Int, weights: RecommendationWeights): Double {
        if (weights.queueContextWindow <= 0) return weights.queueContextTail
        if (position < weights.queueContextWindow) return 1.0
        val fadeSpan = weights.queueContextFade - weights.queueContextWindow
        if (fadeSpan <= 0) return weights.queueContextTail
        val through = (position - weights.queueContextWindow).toDouble() / fadeSpan
        return (1.0 - through * (1.0 - weights.queueContextTail)).coerceAtLeast(weights.queueContextTail)
    }

    /** 1 = contextual head, 2 = widening, 3 = broad tail. Recorded for the debug surface. */
    private fun stageAt(position: Int, weights: RecommendationWeights): Int = when {
        weights.queueContextWindow <= 0 -> 0
        position < weights.queueContextWindow -> 1
        position < weights.queueContextFade -> 2
        else -> 3
    }

    private fun repetitionPenalty(
        candidate: ScoredCandidate,
        perArtist: Map<String, Int>,
        perUploader: Map<String, Int>,
        chosenNormalizedIds: Set<String>,
        context: QueueContext?,
        weights: RecommendationWeights,
    ): Double {
        // Collapsing runs before this, so a duplicate here survived as a distinct key — a near miss
        // rather than an exact match. It is still not worth a slot.
        if (candidate.identity.normalizedTrackId in chosenNormalizedIds) {
            return weights.duplicateTrackPenalty
        }
        // An unknown artist is not one artist: capping every unattributed upload together would
        // throw away most of the pool for no diversity gain.
        val uploaderCount = candidate.identity.uploader?.lowercase()?.let { perUploader[it] } ?: 0
        val artistCount = candidate.identity.primaryArtist?.let { perArtist[it] } ?: 0

        // Several tracks in a row by the artist that is playing is what a queue is *for*. Both
        // penalties are held off until that run is satisfied — the uploader one included, because
        // the channel in question is usually the artist's own.
        if (candidate.isCurrentArtistWithinRun(perArtist, context, weights)) return 0.0

        return (weights.artistRepetition + weights.sameArtistQueuePenalty) * artistCount +
            weights.uploaderRepetition * uploaderCount
    }

    /**
     * Whether this candidate is the artist currently playing, and their run is not yet spent.
     *
     * The one place both diversity rules ask the same question, so they cannot drift apart.
     */
    private fun ScoredCandidate.isCurrentArtistWithinRun(
        perArtist: Map<String, Int>,
        context: QueueContext?,
        weights: RecommendationWeights,
    ): Boolean {
        val artist = identity.primaryArtist ?: return false
        if (context?.artists?.contains(artist) != true) return false
        return (perArtist[artist] ?: 0) < weights.currentArtistRun
    }

    private fun score(
        candidate: Candidate,
        profile: TasteProfile,
        weights: RecommendationWeights,
        context: QueueContext?,
    ): ScoredCandidate {
        val identity = TrackMetadata.of(candidate.track)
        val classification = ContentClassifier.classify(candidate.track)
        val contributions = mutableListOf<SignalContribution>()
        val reasons = mutableListOf<String>()

        fun add(signal: String, value: Double) {
            if (value != 0.0) contributions += SignalContribution(signal, value)
        }

        // --- taste, by artist -------------------------------------------------------------------
        val session = identity.artists.maxAffinity(profile.sessionArtistAffinity)
        val recent = identity.artists.maxAffinity(profile.recentArtistAffinity)
        val longTerm = identity.artists.maxAffinity(profile.artistAffinity)
        val curated = identity.artists.maxAffinity(profile.curatedArtistAffinity)
        val searched = identity.artists.maxAffinity(profile.searchedArtistAffinity)

        add("sessionArtist", weights.sessionArtist * session)
        add("recentArtist", weights.recentArtist * recent)
        add("longTermArtist", weights.longTermArtist * longTerm)
        add("curatedArtist", weights.curatedArtist * curated)
        add("searchedArtist", weights.searchedArtist * searched)

        identity.displayArtist?.let { name ->
            when {
                session > 0.0 -> reasons += "Because you are listening to $name"
                recent > 0.0 || longTerm > 0.0 -> reasons += "Because you listen to $name"
                else -> Unit
            }
            if (curated > 0.0) reasons += "Because you saved tracks by $name"
        }

        // --- taste, by language and style -------------------------------------------------------
        add(
            "sessionLanguage",
            weights.sessionLanguage * (profile.sessionLanguageAffinity[identity.language] ?: 0.0),
        )
        add(
            "recentLanguage",
            weights.recentLanguage * (profile.recentLanguageAffinity[identity.language] ?: 0.0),
        )
        add(
            "longTermLanguage",
            weights.longTermLanguage * (profile.languageAffinity[identity.language] ?: 0.0),
        )

        val sessionStyle = identity.styles.sumOf { profile.sessionStyleAffinity[it] ?: 0.0 }
        val longStyle = identity.styles.sumOf { profile.styleAffinity[it] ?: 0.0 }
        add("sessionStyle", weights.sessionStyle * sessionStyle)
        add("longTermStyle", weights.longTermStyle * longStyle)
        if (sessionStyle > 0.0 || longStyle > 0.0) {
            identity.styles.firstOrNull()?.let { reasons += "Matches the $it you have been playing" }
        }

        // --- the track itself -------------------------------------------------------------------
        add("trackAffinity", weights.trackAffinity * (profile.trackAffinity[identity.trackId] ?: 0.0))

        // --- where it came from -----------------------------------------------------------------
        candidate.sources.forEach { source ->
            when (source) {
                CandidateSource.RELATED_TRACK -> {
                    add("relatedTrack", weights.relatedTrackSource)
                    reasons += "Related to something you played"
                }

                CandidateSource.RELATED_ARTIST -> add("relatedArtist", weights.relatedArtistSource)
                CandidateSource.GENRE -> add("genre", weights.genreSource)
                CandidateSource.LANGUAGE -> add("language", weights.languageSource)
                CandidateSource.LIBRARY, CandidateSource.FALLBACK -> Unit
            }
        }
        if (candidate.sources.size > 1) {
            add("sourceAgreement", weights.sourceAgreement * (candidate.sources.size - 1))
        }

        val heard = identity.trackId in profile.heardTrackIds
        if (!heard) {
            add("discovery", weights.discovery)
            reasons += "New to you"
        }

        // --- uploader: a weak signal, and capped ------------------------------------------------
        val uploaderAffinity = identity.uploader
            ?.lowercase()
            ?.let { profile.uploaderAffinity[it] }
            ?: 0.0
        add("uploader", weights.uploader * uploaderAffinity)
        val excess = uploaderAffinity - weights.excessiveUploaderThreshold
        if (excess > 0.0) {
            // The channel already dominates this listener's history. More of it is not discovery.
            add("excessiveUploader", -weights.excessiveUploaderPenalty * excess)
        }

        // --- negatives --------------------------------------------------------------------------
        add(
            "rejectedTrack",
            -weights.rejectedTrack * (profile.rejectedTracks[identity.trackId] ?: 0.0),
        )
        add(
            "rejectedArtist",
            -weights.rejectedArtist * identity.artists.maxAffinity(profile.rejectedArtists),
        )
        add("skipped", -weights.skipped * (profile.skippedTracks[identity.trackId] ?: 0.0))

        // --- music first ------------------------------------------------------------------------
        // Scaled by confidence, so an uncertain guess moves the score far less than a title that
        // says "Interview" outright. Centred on 0.5 so neutral evidence neither helps nor hurts.
        val musicPriority = weights.musicPriority *
            (classification.musicScore - 0.5) * 2.0 * classification.confidence
        add("musicPriority", musicPriority)

        weights.contentTypePenalty[classification.type]?.let { penalty ->
            // What the listener has actually chosen to sit through can soften this. It cannot
            // reverse it on a couple of plays: the learned share is a fraction of one type's
            // attention, and the weight on it is small.
            val learned = profile.contentTypeAffinity[classification.type] ?: 0.0
            val softened = (penalty - weights.learnedContentTypeWeight * learned).coerceAtLeast(0.0)
            add("contentTypePenalty", -softened * classification.confidence)
            if (softened > 0.0) reasons += "Not a music upload (${classification.type.name})"
        }

        // --- what is playing right now ----------------------------------------------------------
        // Kept out of `contributions` sum below and carried separately, because the selection loop
        // weights it by position: strong at the head of the queue, faded by the tail.
        val contextContributions = mutableListOf<SignalContribution>()
        if (context != null) {
            val sameArtist = identity.artists.any { it in context.artists }
            if (sameArtist) {
                contextContributions += SignalContribution("currentArtist", weights.currentArtist)
                identity.displayArtist?.let {
                    reasons += "Same artist as the track playing now"
                }
            }

            // Resemblance short of being the same artist: the catalogue's own adjacency, then the
            // weak language and style signals.
            var similarity = 0.0
            if (CandidateSource.RELATED_TRACK in candidate.sources) similarity += RELATED_SHARE
            if (identity.language.relatesTo(context.language)) similarity += LANGUAGE_SHARE
            if (identity.styles.any { it in context.styles }) similarity += STYLE_SHARE
            if (similarity > 0.0 && !sameArtist) {
                contextContributions += SignalContribution(
                    "currentTrackSimilarity",
                    weights.currentTrackSimilarity * similarity,
                )
                if (weights.currentTrackSimilarity > 0.0) reasons += "Similar to what is playing"
            }

            // Nothing at all tying this candidate to what is playing: not the artist, not the
            // catalogue's adjacency, not the scene. Until now that cost nothing, so a long-term
            // favourite from an unrelated genre only had to out-score the small bonus a relevant
            // candidate earned — which it comfortably did, and that is how a phonk track reached
            // the head of a J-pop queue. Charged through the context score rather than the base
            // one, so it is at full strength where the queue is still answering "what follows
            // this song" and has faded to a quarter by the tail, where taste and exploration are
            // supposed to take over.
            if (similarity == 0.0 && !sameArtist) {
                contextContributions += SignalContribution(
                    "unrelatedToContext",
                    -weights.unrelatedContextPenalty,
                )
            }
        }

        return ScoredCandidate(
            candidate = candidate,
            identity = identity,
            classification = classification,
            quality = SourceQuality.of(candidate.track, classification),
            score = contributions.sumOf { it.value },
            contextScore = contextContributions.sumOf { it.value },
            contributions = (contributions + contextContributions)
                .sortedByDescending { abs(it.value) },
            reasons = reasons.distinct(),
        )
    }

    private fun List<String>.maxAffinity(affinity: Map<String, Double>): Double =
        maxOfOrNull { affinity[it] ?: 0.0 } ?: 0.0

    private data class ScoredCandidate(
        val candidate: Candidate,
        val identity: TrackIdentity,
        val classification: ContentClassification,
        /** Provenance, used to pick a winner when several uploads are the same song. */
        val quality: Double,
        val score: Double,
        /** Weighted by position at selection time rather than folded into [score]. */
        val contextScore: Double = 0.0,
        val contributions: List<SignalContribution>,
        val reasons: List<String>,
        val collapsed: Int = 0,
    ) {
        fun explain(
            isExploration: Boolean,
            isUnheard: Boolean,
            context: QueueContext?,
            stage: Int,
            rankBeforeDiversity: Int,
            effectiveScore: Double,
            contextWeight: Double,
            repetitionPenalty: Double,
        ) = RecommendationExplanation(
            trackId = identity.trackId,
            title = candidate.track.title,
            artist = identity.displayArtist,
            uploader = identity.uploader,
            score = score,
            sources = candidate.sources,
            contributions = contributions,
            reasons = reasons,
            isExploration = isExploration,
            isUnheard = isUnheard,
            normalizedTrackId = identity.normalizedTrackId,
            contentType = classification.type,
            musicScore = classification.musicScore,
            classificationConfidence = classification.confidence,
            classificationReasons = classification.reasons,
            collapsedDuplicates = collapsed,
            queueContextArtist = context?.artists?.firstOrNull(),
            queueContextStage = stage,
            queueContextScore = contextScore,
            rankBeforeDiversity = rankBeforeDiversity,
            effectiveScore = effectiveScore,
            contextWeight = contextWeight,
            repetitionPenalty = repetitionPenalty,
            seeds = candidate.seeds,
            relatedToContextSeed = context != null &&
                CandidateSource.RELATED_TRACK in candidate.sources &&
                context.trackId in candidate.seeds,
        )
    }
}
