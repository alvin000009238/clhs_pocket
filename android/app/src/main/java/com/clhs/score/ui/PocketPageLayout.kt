package com.clhs.score.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.clhs.score.ui.navigation.navigationContentPadding
import com.clhs.score.ui.theme.PocketVisual

internal object PocketSpacing {
    val page = 16.dp
    val item = 12.dp
    val section = 20.dp
    val summary = 20.dp
}

// Apply inside the scrolling content so floating controls do not clip the viewport.
@Composable
internal fun pocketPagePadding(insets: PaddingValues): PaddingValues =
    readingContentPadding(
        navigationContentPadding(
            PaddingValues(
                start = PocketSpacing.page,
                end = PocketSpacing.page,
                top = insets.calculateTopPadding() + 8.dp,
                bottom = insets.calculateBottomPadding() + PocketSpacing.page,
            ),
        ),
    )

@Composable
internal fun SettingsSummary(
    active: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = PocketVisual.heroShape,
        color = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Column(content = content)
    }
}
