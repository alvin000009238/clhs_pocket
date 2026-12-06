package com.clhs.score.ui.overview

import com.clhs.score.ui.pocketFloatingShadow

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

private val headerTimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.TAIWAN)
private val headerDateFormat = DateTimeFormatter.ofPattern("M/d", Locale.TAIWAN)

@androidx.compose.ui.tooling.preview.Preview(name = "首頁浮動時間", widthDp = 390, heightDp = 100)
@androidx.compose.ui.tooling.preview.Preview(name = "首頁浮動時間深色", widthDp = 390, heightDp = 100,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FloatingClockPreview() {
    com.clhs.score.ui.theme.ScoreTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                OverviewDateTimeHeader(
                now = LocalDateTime.of(2026, 10, 31, 15, 30), scrollOffset = 1000f,
                expandedWidth = 358.dp, expandedLeft = 16.dp, expandedTop = 64.dp,
                expandedHeight = 96.dp, dockTop = 8.dp, dockWidth = 128.dp,
                forceCompact = true,
                )
            }
        }
    }
}

private fun overviewDateStacked(expandedWidth: Dp, timeWidth: Dp, fontScale: Float): Boolean =
    expandedWidth - timeWidth < 152.dp * fontScale

/** Expanded card height; the taller card leaves room when the date stacks under the clock. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun overviewDateHeaderHeight(now: LocalDateTime, expandedWidth: Dp): Dp {
    val density = LocalDensity.current
    val timeWidth = with(density) {
        rememberTextMeasurer().measure(now.format(headerTimeFormat), MaterialTheme.typography.displaySmallEmphasized
            .copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false).size.width.toDp()
    }
    return (if (overviewDateStacked(expandedWidth, timeWidth, density.fontScale)) 96.dp else 80.dp) * density.fontScale
}

/** One surface morphs from the first content card into a floating clock; it never owns the viewport. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OverviewDateTimeHeader(
    now: LocalDateTime, scrollOffset: Float, expandedWidth: Dp, expandedLeft: Dp,
    expandedTop: Dp, expandedHeight: Dp, dockTop: Dp, dockWidth: Dp,
    modifier: Modifier = Modifier,
    forceCompact: Boolean = false,
) {
    val currentScroll by rememberUpdatedState(scrollOffset)
    OverviewDateTimeHeader(
        now = now,
        scrollOffset = { currentScroll },
        expandedWidth = expandedWidth,
        expandedLeft = expandedLeft,
        expandedTop = expandedTop,
        expandedHeight = expandedHeight,
        dockTop = dockTop,
        dockWidth = dockWidth,
        modifier = modifier,
        forceCompact = forceCompact,
    )
}

/** One surface morphs from the first content card into a floating clock; it never owns the viewport. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OverviewDateTimeHeader(
    now: LocalDateTime, scrollOffset: () -> Float, expandedWidth: Dp, expandedLeft: Dp,
    expandedTop: Dp, expandedHeight: Dp, dockTop: Dp, dockWidth: Dp,
    modifier: Modifier = Modifier,
    forceCompact: Boolean = false,
) {
    val density = LocalDensity.current
    val compactStyle = if (dockWidth < 128.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium
    val compactLineHeight = with(density) { compactStyle.lineHeight.toDp() }
    val compactHeight = (compactLineHeight + 16.dp).coerceAtLeast(48.dp)
    // Dock when the two bottom edges meet, so shrinking does not reveal an empty card-sized slot.
    val travel = (expandedTop + expandedHeight - dockTop - compactHeight).coerceAtLeast(0.dp)
    var docked by remember {
        mutableStateOf(
            with(density) {
                val initial = scrollOffset()
                initial > 0f && initial >= travel.toPx()
            },
        )
    }
    val currentScrollOffset by rememberUpdatedState(scrollOffset)
    LaunchedEffect(density, travel) {
        snapshotFlow { currentScrollOffset() }.collect { current ->
            with(density) {
                if (current > 0f && current >= travel.toPx()) docked = true
                else if (current <= (travel - 16.dp).coerceAtLeast(0.dp).toPx()) docked = false
            }
        }
    }
    // A bouncy spring crosses the clamped endpoint, then widens the pill again on its return swing.
    val animated by animateFloatAsState(if (docked || forceCompact) 1f else 0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "date-card-morph")
    val fraction = animated.coerceIn(0f, 1f)
    val height = lerp(expandedHeight, compactHeight, fraction)
    val width = lerp(expandedWidth, dockWidth, fraction)
    val time = remember(now) { now.format(headerTimeFormat) }
    val date = remember(now) { "${now.monthValue} 月 ${now.dayOfMonth} 日" }
    val weekday = remember(now) { now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.TAIWAN) }
    val textMeasurer = rememberTextMeasurer()
    val expandedTypography = MaterialTheme.typography.displaySmallEmphasized
    val compactPrefix = remember(now) { "${now.format(headerDateFormat)}  " }
    val compactText = remember(compactPrefix, time) { compactPrefix + time }
    val (fittedStyle, compactLayout) = remember(textMeasurer, compactText, compactStyle, dockWidth, density) {
        var style = compactStyle.copy(fontFeatureSettings = "tnum")
        var layout = textMeasurer.measure(compactText, style, maxLines = 1, softWrap = false)
        val available = with(density) { (dockWidth - 24.dp).toPx() }
        while (layout.size.width > available && style.fontSize > 10.sp) {
            style = style.copy(fontSize = (style.fontSize.value - 1f).coerceAtLeast(10f).sp)
            layout = textMeasurer.measure(compactText, style, maxLines = 1, softWrap = false)
        }
        style to layout
    }
    val expandedTime = remember(textMeasurer, time, expandedTypography, density) {
        textMeasurer.measure(time, expandedTypography.copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
    }
    val timeStyle = lerp(expandedTypography, fittedStyle, fraction)
        .copy(fontFeatureSettings = "tnum")
    val timeLayout = textMeasurer.measure(time, timeStyle, maxLines = 1, softWrap = false)
    val compactLeft = with(density) { (dockWidth.toPx() - compactLayout.size.width).toDp() / 2 }
    val prefixWidth = with(density) { compactLayout.getHorizontalPosition(compactPrefix.length, true).toDp() }
    val timeWidth = with(density) { expandedTime.size.width.toDp() }
    val stacked = overviewDateStacked(expandedWidth, timeWidth, density.fontScale)
    val headerShape = RoundedCornerShape(lerp(28.dp, height / 2, fraction))
    Surface(
        modifier = Modifier.offset {
            val travelPx = travel.toPx()
            val headerScroll = currentScrollOffset().coerceIn(0f, travelPx)
            val expandedY = expandedTop.toPx() - headerScroll
            val dockY = dockTop.toPx()
            IntOffset(
                x = lerp(expandedLeft, 16.dp, fraction).roundToPx(),
                y = (expandedY + (dockY - expandedY) * fraction).roundToInt(),
            )
        }
            .size(width, height).then(modifier).pocketFloatingShadow(headerShape, fraction)
            .clearAndSetSemantics { contentDescription = "$date，$weekday，$time" },
        shape = headerShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box {
            // Keep one clock throughout the morph; swapping faded text changes its position mid-flight.
            Text(time,
                modifier = Modifier.offset(lerp(20.dp, compactLeft + prefixWidth, fraction),
                    lerp(if (stacked) 0.dp else (expandedHeight - with(density) { expandedTime.size.height.toDp() }) / 2,
                        (compactHeight - with(density) { compactLayout.size.height.toDp() }) / 2, fraction))
                    .requiredSize(with(density) { timeLayout.size.width.toDp() },
                        with(density) { timeLayout.size.height.toDp() }),
                style = timeStyle, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            Column(Modifier.offset { IntOffset((if (stacked) 20.dp else timeWidth + 40.dp).roundToPx(),
                (if (stacked) expandedHeight - 48.dp * density.fontScale else (expandedHeight - 46.dp * density.fontScale) / 2).roundToPx()) }
                .width((expandedWidth - if (stacked) 40.dp else timeWidth + 60.dp).coerceAtLeast(1.dp)).alpha((1f - fraction * 2).coerceAtLeast(0f)),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(date, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text(weekday, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(compactPrefix,
                modifier = Modifier.offset(compactLeft,
                    (height - with(density) { compactLayout.size.height.toDp() }) / 2)
                    .requiredSize(prefixWidth, with(density) { compactLayout.size.height.toDp() })
                    .alpha(((fraction - .6f) / .4f).coerceIn(0f, 1f)),
                style = fittedStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
