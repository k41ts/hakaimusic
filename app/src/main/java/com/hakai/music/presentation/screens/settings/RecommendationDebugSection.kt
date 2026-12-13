package com.hakai.music.presentation.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.domain.recommendation.RecommendationExplanation
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme

/**
 * Why the recommendations look the way they do.
 *
 * A debug surface, shown only in debug builds. It exists because "the recommendations are bad" is
 * not actionable on its own — this turns it into "this track scored 0.97, mostly from
 * sessionArtist, and it came from RELATED_TRACK". Scores are developer-facing and are never shown
 * anywhere a user would meet them.
 */
@Composable
fun RecommendationDebugSection(viewModel: RecommendationDebugViewModel = hiltViewModel()) {
    val explanations by viewModel.explanations.collectAsStateWithLifecycle()
    val queueExplanations by viewModel.queueExplanations.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm)) {
        SectionHeader(title = "Recommendation debug")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = HakaiTheme.spacing.minTouchTarget)
                .clickable { expanded = !expanded },
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                text = if (expanded) {
                    "Hide the ranked candidates"
                } else {
                    "Show why ${explanations.size} home and ${queueExplanations.size} queue " +
                        "candidates were ranked"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm)) {
                if (queueExplanations.isNotEmpty()) {
                    Text(
                        text = "Last queue, in order",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    queueExplanations.forEach { explanation -> ExplanationCard(explanation) }
                    Text(
                        text = "Home",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                explanations.forEach { explanation -> ExplanationCard(explanation) }
                if (explanations.isEmpty() && queueExplanations.isEmpty()) {
                    Text(
                        text = "Nothing ranked yet. Open Home and let the recommendations load.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplanationCard(explanation: RecommendationExplanation) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
            )
            .padding(HakaiTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
    ) {
        Text(
            text = explanation.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        DebugLine("artist", explanation.artist ?: "unknown (title had no credit)")
        DebugLine("uploader", explanation.uploader ?: "—")
        DebugLine("normalizedTrackId", explanation.normalizedTrackId)
        DebugLine(
            "contentType",
            "${explanation.contentType.name}  music=%.2f  confidence=%.2f".format(
                explanation.musicScore,
                explanation.classificationConfidence,
            ),
        )
        if (explanation.classificationReasons.isNotEmpty()) {
            DebugLine("classifiedBy", explanation.classificationReasons.joinToString(" · "))
        }
        if (explanation.collapsedDuplicates > 0) {
            DebugLine("duplicatesCollapsed", explanation.collapsedDuplicates.toString())
        }
        if (explanation.queueContextStage > 0) {
            DebugLine(
                "queueContext",
                "artist=" + (explanation.queueContextArtist ?: "unknown") +
                    "  stage=" + explanation.queueContextStage +
                    "  contextScore=%.2f".format(explanation.queueContextScore),
            )
        }
        if (explanation.rankBeforeDiversity > 0) {
            DebugLine("rankBeforeDiversity", explanation.rankBeforeDiversity.toString())
        }
        DebugLine("sources", explanation.sources.joinToString(", ") { it.name })
        DebugLine("score", "%.3f".format(explanation.score) + if (explanation.isExploration) "  (exploration slot)" else "")
        if (explanation.positives.isNotEmpty()) {
            DebugLine(
                "positive",
                explanation.positives.joinToString("  ") { "${it.signal} +%.2f".format(it.value) },
            )
        }
        if (explanation.negatives.isNotEmpty()) {
            DebugLine(
                "negative",
                explanation.negatives.joinToString("  ") { "${it.signal} %.2f".format(it.value) },
            )
        }
        if (explanation.reasons.isNotEmpty()) {
            DebugLine("reasons", explanation.reasons.joinToString(" · "))
        }
    }
}

@Composable
private fun DebugLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
