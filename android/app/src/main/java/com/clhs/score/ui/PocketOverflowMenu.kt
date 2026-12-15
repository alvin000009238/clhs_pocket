package com.clhs.score.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.ScoreTheme

private val OverflowMenuShadowPaddingTop = PocketFloatingShadowBleedTop
private val OverflowMenuShadowPaddingHorizontal = PocketFloatingShadowBleedHorizontal
private val OverflowMenuShadowPaddingBottom = PocketFloatingShadowBleedBottom
private val OverflowMenuEdgeMargin = PocketFloatingShadowBleedBottom
private val OverflowMenuMinWidth = 200.dp
private val OverflowMenuMaxWidth = 280.dp

@Stable
internal class PocketOverflowMenuState(
    private val setExpanded: (Boolean) -> Unit,
) {
    internal class Item {
        var bounds by mutableStateOf<() -> Rect>({ Rect.Zero })
        var enabled = false
        var onClick: () -> Unit = {}
    }

    internal val items = mutableListOf<Item>()
    internal var pointer by mutableStateOf<Offset?>(null)
    internal var dragging by mutableStateOf(false)
    internal var dragHighlightActive by mutableStateOf(false)
    internal var anchor: LayoutCoordinates? = null

    internal fun start(position: Offset, highlightActive: Boolean = true) {
        dragging = true
        pointer = position
        dragHighlightActive = highlightActive
        setExpanded(true)
    }

    internal fun finish(execute: Boolean, keepOpen: Boolean = false) {
        if (!dragging) return
        val action = if (execute && !keepOpen) items.firstOrNull {
            it.enabled && pointer?.let { position -> it.bounds().contains(position) } == true
        }?.onClick else null
        dragging = false
        pointer = null
        dragHighlightActive = false
        if (!keepOpen) setExpanded(false)
        action?.invoke()
    }
}

internal fun Modifier.pocketOverflowMenuAnchor(
    state: PocketOverflowMenuState,
    enabled: Boolean = true,
): Modifier = this
    .onGloballyPositioned { state.anchor = it }
    .pointerInput(state, enabled) {
        if (!enabled) return@pointerInput
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val coordinates = state.anchor?.takeIf { it.isAttached } ?: return@awaitEachGesture
            // Own down and up before IconButton can turn this stream into another click.
            down.consume()
            var hasDragged = false
            state.start(coordinates.localToScreen(down.position), highlightActive = false)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!coordinates.isAttached || event.changes.any { it.id != down.id && it.pressed }) break
                    val anchorRect = Rect(Offset.Zero, coordinates.size.toSize())
                    if (!hasDragged && ((change.position - down.position).getDistance() > touchSlop || !anchorRect.contains(change.position))) {
                        hasDragged = true
                        state.dragHighlightActive = true
                    }
                    state.pointer = coordinates.localToScreen(change.position)
                    val consumed = change.isConsumed
                    event.changes.forEach { it.consume() }
                    if (consumed) break
                    if (!change.pressed) {
                        val overAnchor = anchorRect.contains(change.position)
                        state.finish(execute = true, keepOpen = overAnchor)
                        break
                    }
                }
            } finally {
                state.finish(execute = false)
            }
        }
    }

internal class PocketOverflowMenuPositionProvider(
    private val contentOffset: DpOffset,
    private val density: Density,
    private val shadowPaddingHorizontalPx: Int,
    private val shadowPaddingTopPx: Int,
    private val shadowPaddingBottomPx: Int,
    private val marginPx: Int,
    private val preferAboveAnchor: Boolean = false,
    private val onPositionCalculated: (anchorBounds: IntRect, cardBounds: IntRect) -> Unit = { _, _ -> },
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val offsetX = with(density) { contentOffset.x.roundToPx() }
        val offsetY = with(density) { contentOffset.y.roundToPx() }
        val cardWidth = (popupContentSize.width - shadowPaddingHorizontalPx * 2).coerceAtLeast(0)
        val cardHeight = (popupContentSize.height - shadowPaddingTopPx - shadowPaddingBottomPx).coerceAtLeast(0)

        val desiredX = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - cardWidth + offsetX
        } else {
            anchorBounds.left - offsetX
        }
        val maxX = (windowSize.width - marginPx - cardWidth).coerceAtLeast(marginPx)
        val cardX = desiredX.coerceIn(marginPx, maxX)

        val desiredY = anchorBounds.top + offsetY
        val fitsBelowTop = desiredY + cardHeight <= windowSize.height - marginPx
        val aboveY = anchorBounds.top - cardHeight - offsetY
        val rawY = if (preferAboveAnchor) {
            if (aboveY >= marginPx) aboveY else anchorBounds.bottom + offsetY
        } else {
            if (fitsBelowTop) desiredY else anchorBounds.bottom - cardHeight - offsetY
        }
        val maxY = (windowSize.height - marginPx - cardHeight).coerceAtLeast(marginPx)
        val cardY = rawY.coerceIn(marginPx, maxY)

        onPositionCalculated(
            anchorBounds,
            IntRect(cardX, cardY, cardX + cardWidth, cardY + cardHeight),
        )
        return IntOffset(cardX - shadowPaddingHorizontalPx, cardY - shadowPaddingTopPx)
    }
}

internal fun calculateOverflowMenuTransformOrigin(
    anchorBounds: IntRect,
    cardBounds: IntRect,
    layoutDirection: LayoutDirection,
): TransformOrigin {
    val pivotX = if (cardBounds.width <= 0) {
        if (layoutDirection == LayoutDirection.Ltr) 1f else 0f
    } else if (layoutDirection == LayoutDirection.Ltr) {
        ((anchorBounds.right - cardBounds.left).toFloat() / cardBounds.width).coerceIn(0f, 1f)
    } else {
        ((anchorBounds.left - cardBounds.left).toFloat() / cardBounds.width).coerceIn(0f, 1f)
    }
    val pivotY = when {
        cardBounds.height <= 0 -> 0f
        cardBounds.top >= anchorBounds.top -> 0f
        cardBounds.bottom <= anchorBounds.bottom -> 1f
        else -> ((anchorBounds.top - cardBounds.top).toFloat() / cardBounds.height).coerceIn(0f, 1f)
    }
    return TransformOrigin(pivotX, pivotY)
}

internal fun mapOverflowMenuTransformOriginToPaddedLayer(
    cardOrigin: TransformOrigin,
    cardWidth: Int,
    cardHeight: Int,
    shadowPaddingHorizontalPx: Int,
    shadowPaddingTopPx: Int,
    shadowPaddingBottomPx: Int,
): TransformOrigin {
    val layerWidth = cardWidth + shadowPaddingHorizontalPx * 2
    val layerHeight = cardHeight + shadowPaddingTopPx + shadowPaddingBottomPx
    val pivotX = if (layerWidth <= 0) {
        cardOrigin.pivotFractionX
    } else {
        ((shadowPaddingHorizontalPx + cardOrigin.pivotFractionX * cardWidth) / layerWidth).coerceIn(0f, 1f)
    }
    val pivotY = if (layerHeight <= 0) {
        cardOrigin.pivotFractionY
    } else {
        ((shadowPaddingTopPx + cardOrigin.pivotFractionY * cardHeight) / layerHeight).coerceIn(0f, 1f)
    }
    return TransformOrigin(pivotX, pivotY)
}

@Composable
internal fun rememberPocketOverflowMenuState(onExpandedChange: (Boolean) -> Unit): PocketOverflowMenuState {
    val currentChange by rememberUpdatedState(onExpandedChange)
    return remember { PocketOverflowMenuState { currentChange(it) } }
}

private val LocalOverflowMenu = staticCompositionLocalOf<PocketOverflowMenuState?> { null }

@Composable
internal fun PocketOverflowDropdownMenu(
    state: PocketOverflowMenuState,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset = DpOffset.Zero,
    preferAboveAnchor: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expandedState = remember { MutableTransitionState(false) }
    expandedState.targetState = expanded

    LaunchedEffect(expanded) { if (!expanded) state.finish(execute = false) }
    DisposableEffect(state) { onDispose { state.finish(execute = false) } }

    if (expandedState.currentState || expandedState.targetState) {
        val density = LocalDensity.current
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        val shadowPaddingHorizontalPx = with(density) { OverflowMenuShadowPaddingHorizontal.roundToPx() }
        val shadowPaddingTopPx = with(density) { OverflowMenuShadowPaddingTop.roundToPx() }
        val shadowPaddingBottomPx = with(density) { OverflowMenuShadowPaddingBottom.roundToPx() }
        val marginPx = with(density) { OverflowMenuEdgeMargin.roundToPx() }
        val transformOriginState = remember {
            mutableStateOf(TransformOrigin(if (layoutDirection == LayoutDirection.Ltr) 1f else 0f, 0f))
        }
        val positionProvider = remember(
            offset,
            preferAboveAnchor,
            density,
            shadowPaddingHorizontalPx,
            shadowPaddingTopPx,
            shadowPaddingBottomPx,
            marginPx,
            layoutDirection,
        ) {
            PocketOverflowMenuPositionProvider(
                contentOffset = offset,
                density = density,
                shadowPaddingHorizontalPx = shadowPaddingHorizontalPx,
                shadowPaddingTopPx = shadowPaddingTopPx,
                shadowPaddingBottomPx = shadowPaddingBottomPx,
                marginPx = marginPx,
                preferAboveAnchor = preferAboveAnchor,
                onPositionCalculated = { anchorBounds, cardBounds ->
                    val cardOrigin = calculateOverflowMenuTransformOrigin(
                        anchorBounds = anchorBounds,
                        cardBounds = cardBounds,
                        layoutDirection = layoutDirection,
                    )
                    transformOriginState.value = mapOverflowMenuTransformOriginToPaddedLayer(
                        cardOrigin = cardOrigin,
                        cardWidth = cardBounds.width,
                        cardHeight = cardBounds.height,
                        shadowPaddingHorizontalPx = shadowPaddingHorizontalPx,
                        shadowPaddingTopPx = shadowPaddingTopPx,
                        shadowPaddingBottomPx = shadowPaddingBottomPx,
                    )
                },
            )
        }

        // A focusable popup would cancel the touch stream still owned by the anchor window.
        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = { state.finish(execute = false); onDismissRequest() },
            properties = PopupProperties(focusable = !state.dragging),
        ) {
            val transition = rememberTransition(expandedState, label = "PocketOverflowMenu")
            val scaleSpec = PocketMotion.selection<Float>()
            val alphaSpec = PocketMotion.microVisualState<Float>()
            val scale by transition.animateFloat(
                transitionSpec = { scaleSpec },
                label = "overflowScale",
            ) { isExpanded -> if (isExpanded) 1f else 0.86f }
            val alpha by transition.animateFloat(
                transitionSpec = { alphaSpec },
                label = "overflowAlpha",
            ) { isExpanded -> if (isExpanded) 1f else 0f }

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                        transformOrigin = transformOriginState.value
                    }
                    .padding(
                        start = OverflowMenuShadowPaddingHorizontal,
                        top = OverflowMenuShadowPaddingTop,
                        end = OverflowMenuShadowPaddingHorizontal,
                        bottom = OverflowMenuShadowPaddingBottom,
                    ),
            ) {
                PocketOverflowMenuSurface {
                    CompositionLocalProvider(LocalOverflowMenu provides state) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
internal fun PocketOverflowMenuSurface(
    modifier: Modifier = Modifier,
    shadowFraction: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = modifier
            .pocketFloatingShadow(shape, fraction = shadowFraction)
            .width(IntrinsicSize.Max)
            .widthIn(min = OverflowMenuMinWidth, max = OverflowMenuMaxWidth),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            content = content,
        )
    }
}

@Composable
internal fun PocketOverflowMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val state = LocalOverflowMenu.current
    val item = remember { PocketOverflowMenuState.Item() }
    val currentClick by rememberUpdatedState(onClick)
    SideEffect { item.enabled = enabled; item.onClick = { currentClick() } }
    DisposableEffect(state, item) {
        state?.items?.add(item)
        onDispose { state?.items?.remove(item) }
    }
    val hovered by remember(state, enabled, item) {
        derivedStateOf {
            enabled &&
                state?.dragHighlightActive == true &&
                state.pointer?.let { item.bounds().contains(it) } == true
        }
    }
    val itemShape = MaterialTheme.shapes.medium
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        hovered -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        hovered -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(itemShape)
            .then(if (hovered) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .onGloballyPositioned { coordinates ->
                item.bounds = {
                    if (!coordinates.isAttached) Rect.Zero else {
                        val clipped = coordinates.boundsInWindow()
                        val origin = coordinates.localToScreen(coordinates.windowToLocal(clipped.topLeft))
                        Rect(origin, clipped.size)
                    }
                }
            }
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides iconColor) {
                leadingIcon()
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            CompositionLocalProvider(LocalContentColor provides textColor) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                    text()
                }
            }
        }
        if (trailingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides iconColor) {
                trailingIcon()
            }
        }
    }
}

@Preview(name = "更多選項 · Light", showBackground = true)
@Preview(name = "更多選項 · Dark", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PocketOverflowMenuPreview() {
    ScoreTheme {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.padding(16.dp)) {
                PocketOverflowMenuSurface {
                    PocketOverflowMenuItem(
                        text = { Text("當前課程通知") },
                        leadingIcon = { OutlinedRoundedSymbol("notifications", contentDescription = null) },
                        onClick = {},
                    )
                    PocketOverflowMenuItem(
                        text = { Text("自訂科目") },
                        leadingIcon = { OutlinedRoundedSymbol("palette", contentDescription = null) },
                        onClick = {},
                    )
                    PocketOverflowMenuItem(
                        text = { Text("重新選擇") },
                        leadingIcon = { OutlinedRoundedSymbol("swap_horiz", contentDescription = null) },
                        onClick = {},
                    )
                    PocketOverflowMenuItem(
                        text = { Text("另存為圖片") },
                        leadingIcon = { OutlinedRoundedSymbol("download", contentDescription = null) },
                        onClick = {},
                    )
                    PocketOverflowMenuItem(
                        text = { Text("新增 Widget") },
                        leadingIcon = { OutlinedRoundedSymbol("dashboard_customize", contentDescription = null) },
                        onClick = {},
                    )
                }
            }
        }
    }
}

@Preview(name = "成績更多選項 · Dark", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PocketOverflowGradesMenuPreview() {
    ScoreTheme {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.padding(16.dp)) {
                PocketOverflowMenuSurface {
                    GradeCreditSettingsMenuItem(needsAttention = true, enabled = true, onClick = {})
                    PocketOverflowMenuItem(
                        text = { Text("段考更新提醒") },
                        leadingIcon = { OutlinedRoundedSymbol("notifications", contentDescription = null) },
                        onClick = {},
                    )
                    PocketOverflowMenuItem(
                        text = { Text("匯出成績") },
                        leadingIcon = { OutlinedRoundedSymbol("download", contentDescription = null) },
                        onClick = {},
                    )
                }
            }
        }
    }
}
