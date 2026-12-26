package com.clhs.score.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.roundToInt

fun formatRank(rank: Double?, count: Int?, showCount: Boolean): String {
    if (rank == null) return "--"
    val rankText = floor(rank).toInt().toString()
    return if (showCount && count != null && count > 0) "$rankText/$count" else rankText
}

fun formatRank(rank: Int?, count: Int?, emptyValue: String = "--"): String {
    if (rank == null) return emptyValue
    if (count == null || count <= 0) return "$rank"
    return "$rank / $count"
}

fun subjectPercentLabel(rank: Int?, count: Int?, scope: String = "班級"): String {
    if (rank == null || rank <= 0 || count == null || count <= 0) return "--"
    val percent = ((rank.toDouble() / count) * 100.0).roundToInt().coerceIn(1, 100)
    return "${scope}前 $percent%"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AccountIconButton(
    onClick: () -> Unit,
    showUpdateBadge: Boolean = false,
    animateShape: Boolean = false,
) {
    IconButton(onClick = hapticClick(onClick), shapes = if (animateShape) IconButtonDefaults.shapes() else
        androidx.compose.material3.IconButtonShapes(CircleShape, CircleShape)) {
        Box {
            OutlinedRoundedSymbol(
                icon = "account_circle",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                contentDescription = if (showUpdateBadge) "個人與設定，有新版本" else "個人與設定",
            )
            if (showUpdateBadge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .background(MaterialTheme.colorScheme.error, CircleShape),
                )
            }
        }
    }
}

@Composable
internal fun PublicMessageCard(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    androidx.compose.material3.Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.largeIncreased,
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.material3.Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
            androidx.compose.material3.Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.foundation.layout.Column(
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material3.Button(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth(),
                    shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                ) {
                    androidx.compose.material3.Text(actionLabel)
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    androidx.compose.material3.FilledTonalButton(
                        onClick = onSecondaryAction,
                        modifier = Modifier.fillMaxWidth(),
                        shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                    ) {
                        androidx.compose.material3.Text(secondaryActionLabel)
                    }
                }
            }
        }
    }
}

fun distributionColor(label: String): Color = when (label) {
    "90-100" -> Color(0xFF4F8F63)
    "80-89" -> Color(0xFF4B8F86)
    "70-79" -> Color(0xFF5A789A)
    "60-69" -> Color(0xFFC47A2C)
    "50-59" -> Color(0xFFC26A45)
    else -> Color(0xFFB75E62)
}
