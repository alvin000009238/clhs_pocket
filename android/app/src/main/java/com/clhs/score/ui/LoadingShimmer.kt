package com.clhs.score.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate

@Composable
internal fun rememberLoadingShimmerProgress(label: String): State<Float> =
    rememberInfiniteTransition(label = label).animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_300, easing = LinearEasing),
        ),
        label = "$label-progress",
    )

@Composable
internal fun LoadingShimmerBlock(
    progress: State<Float>,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    highlightColor: Color = Color.White.copy(alpha = 0.20f),
    shape: Shape = MaterialTheme.shapes.large,
) {
    val colors = remember(highlightColor) {
        listOf(highlightColor.copy(alpha = 0f), highlightColor, highlightColor.copy(alpha = 0f))
    }
    Spacer(
        modifier = modifier
            .clip(shape)
            .background(color)
            .drawWithCache {
                val shimmerWidth = size.width * 0.55f
                val shimmerBrush = Brush.linearGradient(
                    colors = colors,
                    start = Offset.Zero,
                    end = Offset(shimmerWidth, size.height),
                )
                onDrawBehind {
                    val startX = (size.width + shimmerWidth) * progress.value - shimmerWidth
                    translate(left = startX, top = 0f) {
                        drawRect(brush = shimmerBrush, size = Size(shimmerWidth, size.height))
                    }
                }
            },
    )
}
