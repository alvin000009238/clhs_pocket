package com.clhs.score.ui.overview

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared dashboard rhythm; outer edges align with the floating header. */
internal object OverviewSpacing {
    val page = 16.dp
    val cardGap = 10.dp
    val alertGap = 6.dp
    val content = 16.dp
    val section = 20.dp
    val headerGap = 10.dp

    /** Smallest grid row; rows still grow when a widget's content needs more. */
    fun rowUnit(fontScale: Float): Dp = 24.dp + 60.dp * fontScale.coerceAtLeast(1f)
}
