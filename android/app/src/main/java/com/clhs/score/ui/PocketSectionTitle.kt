package com.clhs.score.ui

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PocketSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    color: Color = Color.Unspecified,
) {
    Text(
        text = title,
        modifier = modifier.semantics { heading() },
        style = if (compact) {
            MaterialTheme.typography.titleMediumEmphasized
        } else {
            MaterialTheme.typography.titleLargeEmphasized
        },
        color = color,
    )
}
