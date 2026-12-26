package com.clhs.score.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.clhs.score.data.GradeStandard
import com.clhs.score.data.SubjectScore
import com.clhs.score.data.hasValidScore

internal fun SubjectScore.scoreDisplayText(): String =
    scoreDisplay.ifBlank { if (hasValidScore()) "%.1f".format(scoreValue) else "--" }

@Composable
internal fun ClassGradeStandards(
    score: Double?,
    standard: GradeStandard,
    showStandardDeviation: Boolean = true,
) {
    val marks = listOf(
        "底標" to standard.bottom,
        "後標" to standard.back,
        "均標" to standard.average,
        "前標" to standard.front,
        "頂標" to standard.top,
    )
    val reached = score?.let { currentScore ->
        marks.asReversed()
            .filter { (_, value) -> value != null && currentScore >= value }
            .maxByOrNull { (_, value) -> value ?: Double.NEGATIVE_INFINITY }
    }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("班級五標", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            marks.forEach { mark ->
                val (label, value) = mark
                val isReached = mark == reached
                val shape = MaterialTheme.shapes.medium
                Column(
                    modifier = Modifier.weight(1f)
                        .background(if (isReached) colors.primaryContainer else Color.Transparent, shape)
                        .semantics(mergeDescendants = true) {
                            if (isReached) stateDescription = "本次已達"
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isReached) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = value?.takeIf { it.isFinite() }?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "--",
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (isReached) colors.onPrimaryContainer else colors.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (showStandardDeviation) {
            Text(
                text = "標準差 ${standard.standardDeviation?.toString() ?: "--"}",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
    }
}
