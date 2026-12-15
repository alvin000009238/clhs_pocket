package com.clhs.score.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/** Feedback belongs to user callbacks, never recomposition or background work. */
@Composable
internal fun hapticClick(onClick: () -> Unit): () -> Unit {
    val haptics = LocalHapticFeedback.current
    val currentOnClick by rememberUpdatedState(onClick)
    return remember(haptics) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            currentOnClick()
        }
    }
}

@Composable
internal fun hapticToggle(onChange: (Boolean) -> Unit): (Boolean) -> Unit {
    val haptics = LocalHapticFeedback.current
    val currentOnChange by rememberUpdatedState(onChange)
    return remember(haptics) {
        { checked ->
            haptics.performHapticFeedback(
                if (checked) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
            )
            currentOnChange(checked)
        }
    }
}
