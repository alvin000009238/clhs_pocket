@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.clhs.score.ui.overview

import com.clhs.score.ui.rememberPocketOverflowMenuState
import com.clhs.score.ui.PocketOverflowDropdownMenu
import com.clhs.score.ui.pocketOverflowMenuAnchor
import com.clhs.score.ui.PocketOverflowMenuItem

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.layout.LazyLayout
import androidx.compose.foundation.lazy.layout.LazyLayoutItemProvider
import androidx.compose.foundation.lazy.layout.LazyLayoutMeasurePolicy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.clhs.score.domain.overview.*
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.ui.theme.PocketMotion
import com.clhs.score.ui.theme.PocketVisual
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Only visible cells are composed; the drag overlay remains outside the lazy item lifecycle. */
@Composable
internal fun OverviewWidgetGrid(
    widgets: List<OverviewWidgetInstance>, editing: Boolean, enabled: Boolean,
    onBeginEdit: () -> Unit, onMove: (String, Int) -> Unit,
    onChange: (OverviewWidgetInstance) -> Unit, onConfigure: (OverviewWidgetInstance) -> Unit,
    onRemove: (String) -> Unit, onDuplicate: (OverviewWidgetInstance) -> Unit,
    modifier: Modifier = Modifier, revealWidgetId: String? = null, onWidgetRevealed: () -> Unit = {},
    header: @Composable () -> Unit = {},
    onScrollOffsetChanged: (Float) -> Unit = {},
    onScrollStateReady: (ScrollableState) -> Unit = {},
    legacyOrder: Boolean = false, onVisualOrderReady: (Int, List<String>) -> Unit = { _, _ -> },
    content: @Composable (OverviewWidgetInstance) -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var scrollOffset by rememberSaveable { mutableFloatStateOf(0f) }
    var maxScroll by remember { mutableFloatStateOf(0f) }
    val onScrollOffsetLatest by rememberUpdatedState(onScrollOffsetChanged)
    LaunchedEffect(Unit) {
        snapshotFlow { scrollOffset }.collect { onScrollOffsetLatest(it) }
    }
    val clearance = with(density) { com.clhs.score.ui.navigation.LocalNavigationClearance.current.toPx() }
    var viewportHeight by remember { mutableFloatStateOf(0f) }
    var headerHeight by remember { mutableIntStateOf(0) }
    var draggedId by remember { mutableStateOf<String?>(null) }
    var resizingId by remember { mutableStateOf<String?>(null) }
    var resizePosition by remember { mutableStateOf(Offset.Zero) }
    var resizeSize by remember { mutableStateOf(Offset.Zero) }
    var resizeTarget by remember { mutableStateOf<OverviewWidgetSize?>(null) }
    var dragPosition by remember { mutableStateOf(Offset.Zero) }
    var dragSize by remember { mutableStateOf(Offset.Zero) }
    var grabOffset by remember { mutableStateOf(Offset.Zero) }
    var pointerPosition by remember { mutableStateOf(Offset.Zero) }
    var secondFingerScrolling by remember { mutableStateOf(false) }
    var updateDrag by remember { mutableStateOf<(() -> Unit)?>(null) }
    val currentEditing by rememberUpdatedState(editing)
    val currentEnabled by rememberUpdatedState(enabled)
    val scroll = rememberScrollableState { delta ->
        val old = scrollOffset.coerceIn(0f, maxScroll)
        scrollOffset = (old - delta).coerceIn(0f, maxScroll)
        old - scrollOffset
    }
    LaunchedEffect(scroll) { onScrollStateReady(scroll) }
    val scrollAnchor = remember { OverviewScrollAnchor() }

    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val columns = OverviewLayoutEngine.columns(maxWidth.value, density.fontScale)
        val placements = remember(widgets, columns, legacyOrder) {
            OverviewLayoutEngine.arrange(widgets.map { widget ->
                if (OverviewWidgetDefinitions[widget.type]?.multiple == false)
                    widget.copy(size = OverviewWidgetSize(4, 1)) else widget
            }, columns, legacyOrder)
        }
        if (legacyOrder) SideEffect {
            onVisualOrderReady(columns, placements.map { it.id })
        }
        var naturalHeights by remember(columns, maxWidth, density.fontScale) { mutableStateOf<Map<String, Int>>(emptyMap()) }
        val visible = remember(widgets) { widgets.filter { it.enabled } }
        val singletonIds = remember(visible) {
            visible.filter { OverviewWidgetDefinitions[it.type]?.multiple == false }.mapTo(HashSet()) { it.id }
        }
        val resizableBySpan = remember(placements, singletonIds) {
            placements.filterNot { it.id in singletonIds }.sortedBy { it.rows }
        }
        val gap = with(density) { OverviewSpacing.cardGap.toPx() }
        val rowHeight = with(density) {
            val contentRow = OverviewSpacing.rowUnit(fontScale)
            val editorRow = EditorMenuRegion + EditorResizeHandle
            (if (editing) maxOf(contentRow, editorRow) else contentRow).toPx()
        }
        val availableWidth = with(density) { maxWidth.toPx() }
        val cellWidth = (availableWidth - gap * (columns - 1)) / columns
        val widthPitch = cellWidth + gap
        val heightPitch = rowHeight + gap
        val activeHeightPitch by rememberUpdatedState(heightPitch)
        val rowCount = placements.maxOfOrNull { it.row + it.rows } ?: 0
        /** Singletons keep their natural height; resizable widgets share the extra height they need across their rows. */
        fun rowGeometry(natural: Map<String, Int>, fit: Map<String, Int>): Pair<List<Float>, List<Float>> {
            val rows = MutableList(rowCount) { 0f }
            placements.forEach { p ->
                if (p.id in singletonIds) rows[p.row] = maxOf(rows[p.row], (natural[p.id] ?: rowHeight.roundToInt()).toFloat())
                else repeat(p.rows) { row -> rows[p.row + row] = maxOf(rows[p.row + row], rowHeight) }
            }
            resizableBySpan.forEach { p ->
                val needed = fit[p.id]?.toFloat() ?: return@forEach
                val span = p.row until p.row + p.rows
                val current = span.sumOf { rows[it].toDouble() }.toFloat() + gap * (p.rows - 1)
                if (needed > current) span.forEach { rows[it] += (needed - current) / p.rows }
            }
            val tops = mutableListOf(headerHeight.toFloat())
            rows.forEach { height -> tops.add(tops.last() + height + gap) }
            return tops to rows
        }
        fun spanHeight(p: OverviewPlacement, rows: List<Float>): Float =
            (p.row until p.row + p.rows).sumOf { rows.getOrElse(it) { rowHeight }.toDouble() }.toFloat() + gap * (p.rows - 1)
        var rowTops by remember { mutableStateOf(listOf(0f)) }
        val activeNaturalHeights by rememberUpdatedState(naturalHeights)
        fun topOf(p: OverviewPlacement): Float = rowTops.getOrElse(p.row) { p.row * activeHeightPitch }
        // Row height reserves space; each card keeps its own natural or selected height.
        fun heightOf(p: OverviewPlacement): Float =
            activeNaturalHeights[p.id]?.toFloat() ?: (p.rows * activeHeightPitch - gap)
        val activePlacements by rememberUpdatedState(placements)
        val activeWidgets by rememberUpdatedState(widgets)
        val onMoveLatest by rememberUpdatedState(onMove)
        val onChangeLatest by rememberUpdatedState(onChange)
        val onBeginEditLatest by rememberUpdatedState(onBeginEdit)
        val overlay = (draggedId ?: resizingId)?.let { id -> visible.firstOrNull { it.id == id } }
        val revealMotion = PocketMotion.selection<Float>()
        val onWidgetRevealedLatest by rememberUpdatedState(onWidgetRevealed)
        LaunchedEffect(revealWidgetId, placements, naturalHeights, viewportHeight, maxScroll, headerHeight) {
            val placement = placements.firstOrNull { it.id == revealWidgetId } ?: return@LaunchedEffect
            if (viewportHeight <= 0f || visible.any {
                OverviewWidgetDefinitions[it.type]?.multiple == false && it.id !in naturalHeights
            }) return@LaunchedEffect
            // Wait for measurement to include the new cell before clamping its destination.
            val expectedMaxScroll = (rowTops.last() + clearance - viewportHeight).coerceAtLeast(0f)
            if (maxScroll != expectedMaxScroll) return@LaunchedEffect
            val target = (topOf(placement) - headerHeight).coerceIn(0f, maxScroll)
            scroll.animateScrollBy(scrollOffset - target, revealMotion)
            onWidgetRevealedLatest()
        }
        com.clhs.score.ui.navigation.RegisterRootScroll {
            if (scrollOffset > 0f) scroll.animateScrollBy(scrollOffset, revealMotion)
        }
        LaunchedEffect(draggedId, columns, widthPitch, heightPitch) {
            val id = draggedId ?: return@LaunchedEffect
            var lastFrame = 0L
            while (isActive) withFrameNanos { frame ->
                val elapsed = if (lastFrame == 0L) 0f else (frame - lastFrame) / 1_000_000_000f
                lastFrame = frame
                val edge = with(density) { 64.dp.toPx() }
                val speed = when {
                    secondFingerScrolling -> 0f
                    pointerPosition.y < edge -> -((edge - pointerPosition.y) / edge).coerceIn(0f, 1f)
                    pointerPosition.y > viewportHeight - edge -> ((pointerPosition.y - viewportHeight + edge) / edge).coerceIn(0f, 1f)
                    else -> 0f
                }
                val old = scrollOffset
                scrollOffset = (old + speed * with(density) { 640.dp.toPx() } * elapsed).coerceIn(0f, maxScroll)
                if (scrollOffset != old) updateDrag?.invoke()
            }
        }
        val latestVisible by rememberUpdatedState(visible)
        val latestPlacements by rememberUpdatedState(placements)
        val latestWidgets by rememberUpdatedState(widgets)
        val latestEditing by rememberUpdatedState(editing)
        val latestEnabled by rememberUpdatedState(enabled)
        val latestHeader by rememberUpdatedState(header)
        val latestContent by rememberUpdatedState(content)
        val latestDraggedId by rememberUpdatedState(draggedId)
        val latestResizingId by rememberUpdatedState(resizingId)
        val latestWidthPitch by rememberUpdatedState(widthPitch)
        val latestHeaderHeight by rememberUpdatedState(headerHeight)
        val latestRowTops by rememberUpdatedState(rowTops)
        val latestHeightPitch by rememberUpdatedState(heightPitch)
        val provider = remember {
            object : LazyLayoutItemProvider {
                override val itemCount: Int get() = latestVisible.size * 2 + 1
                override fun getKey(index: Int): Any {
                    val currentVisible = latestVisible
                    return when {
                        index < currentVisible.size -> "card:${currentVisible[index].id}"
                        index == currentVisible.size -> "overview-header"
                        else -> "fit:${currentVisible[index - currentVisible.size - 1].id}"
                    }
                }
                @Composable override fun Item(index: Int, key: Any) {
                    val currentVisible = latestVisible
                    if (index == currentVisible.size) {
                        Box { latestHeader() }
                        return
                    }
                    if (index > currentVisible.size) {
                        Box(Modifier.fillMaxWidth().clearAndSetSemantics {
                            hideFromAccessibility()
                            testTag = OverviewFitProbeTag
                        }) { latestContent(currentVisible[index - currentVisible.size - 1]) }
                        return
                    }
                    val widget = currentVisible[index]
                    val currentEditing = latestEditing
                    val animated = if (currentEditing) {
                        val placement = latestPlacements[index]
                        val rowTop = latestRowTops.getOrElse(placement.row) { placement.row * latestHeightPitch }
                        val target = IntOffset(
                            (placement.column * latestWidthPitch).roundToInt(),
                            (rowTop - latestHeaderHeight).roundToInt(),
                        )
                        val offset = animateIntOffsetAsState(target, PocketMotion.selection(), label = "元件位置").value
                        IntOffset(offset.x - target.x, offset.y - target.y)
                    } else {
                        IntOffset.Zero
                    }
                    val canMove = latestEnabled
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        alpha = if (widget.id == latestDraggedId || widget.id == latestResizingId) 0f else 1f
                        translationX = animated.x.toFloat()
                        translationY = animated.y.toFloat()
                    }, propagateMinConstraints = true) {
                        OverviewWidgetHost(widget, currentEditing, canMove, latestWidgets,
                            onMoveLatest, onChangeLatest, onConfigure, onRemove, onDuplicate,
                            latestContent)
                    }
                }
            }
        }
        val scrollBucketState = remember(heightPitch) {
            derivedStateOf { (scrollOffset / heightPitch.coerceAtLeast(1f)).toInt() }
        }
        LazyLayout(itemProvider = { provider }, modifier = Modifier.fillMaxSize()
            // A gesture belongs to the viewport, not a lazy cell that can be recreated
            // when its index or size changes while the pointer is still down.
            .pointerInput(columns, widthPitch) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled) return@awaitEachGesture
                    val placement = activePlacements.firstOrNull { p ->
                        val left = p.column * widthPitch
                        val top = topOf(p) - scrollOffset
                        down.position.x in left..(left + p.columns * widthPitch - gap) &&
                            down.position.y in top..(top + heightOf(p))
                    } ?: return@awaitEachGesture
                    val widget = activeWidgets.firstOrNull { it.id == placement.id } ?: return@awaitEachGesture
                    val definition = OverviewWidgetDefinitions[widget.type]
                    if (!currentEditing && widget.type in setOf("calendar", "announcements")) {
                        awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        // Cancel the row's click on a long hold; ordinary taps still navigate.
                        do {
                            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                            changes.forEach { it.consume() }
                        } while (changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    val origin = Offset(placement.column * widthPitch, topOf(placement) - scrollOffset)
                    // The top-end menu owns its entire hold-and-drag stream.
                    val menuHandle = with(density) { EditorMenuRegion.toPx() }
                    if (currentEditing &&
                        down.position.x >= origin.x + placement.columns * widthPitch - gap - menuHandle &&
                        down.position.y < origin.y + menuHandle
                    ) return@awaitEachGesture
                    val handle = with(density) { EditorResizeHandle.toPx() }
                    val resize = currentEditing && definition?.multiple == true && widget.config() != null &&
                        down.position.x >= origin.x + placement.columns * widthPitch - gap - handle &&
                        down.position.y >= origin.y + heightOf(placement) - handle
                    if (resize) {
                        val resizeHeightPitch = activeHeightPitch
                        down.consume()
                        resizingId = widget.id
                        resizePosition = origin
                        val startSize = widget.size
                        val startPixels = Offset(placement.columns * widthPitch - gap, heightOf(placement))
                        resizeSize = startPixels
                        resizeTarget = startSize
                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        try {
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes
                                    .firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                if (!currentEnabled) break
                                val delta = change.position - down.position
                                val sizes = requireNotNull(definition).sizes
                                resizeSize = Offset(
                                    (startPixels.x + delta.x).coerceIn(sizes.minOf { it.columns }.coerceAtMost(columns) * widthPitch - gap,
                                        sizes.maxOf { it.columns }.coerceAtMost(columns) * widthPitch - gap),
                                    (startPixels.y + delta.y).coerceIn(sizes.minOf { it.rows } * resizeHeightPitch - gap,
                                        sizes.maxOf { it.rows } * resizeHeightPitch - gap),
                                )
                                val desiredColumns = startSize.columns + delta.x / widthPitch
                                val desiredRows = startSize.rows + delta.y / resizeHeightPitch
                                val nearest = requireNotNull(definition).sizes.minBy { size ->
                                    val x = size.columns - desiredColumns
                                    val y = size.rows - desiredRows
                                    x * x + y * y
                                }
                                if (nearest != resizeTarget) {
                                    resizeTarget = nearest
                                    activeWidgets.firstOrNull { it.id == widget.id }?.let {
                                        onChangeLatest(it.copy(size = nearest))
                                    }
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                            }
                        } finally {
                            resizingId = null
                            resizeTarget = null
                        }
                    } else {
                        val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        if (!currentEnabled) return@awaitEachGesture
                        if (!currentEditing) onBeginEditLatest()
                        draggedId = widget.id
                        grabOffset = press.position - origin
                        dragPosition = origin
                        dragSize = Offset(placement.columns * widthPitch - gap, heightOf(placement))
                        pointerPosition = press.position
                        // Freeze reference geometry: moving the placeholder must not
                        // feed its repacked position back into the next reorder.
                        val original = activeWidgets
                        val from = original.indexOfFirst { it.id == widget.id }
                        val centers = activePlacements.map { p ->
                            DragSlot(original.indexOfFirst { it.id == p.id }, false,
                                Offset(p.column * widthPitch + (p.columns * widthPitch - gap) / 2f,
                                    topOf(p) + heightOf(p) / 2f))
                        }
                        val rowStarts = activePlacements.groupBy { it.row }.values.map { row ->
                            val index = row.minOf { p -> original.indexOfFirst { it.id == p.id } }
                            DragSlot((index - if (index > from) 1 else 0).coerceAtLeast(0), true,
                                Offset(0f, topOf(row.first()) - gap / 2f))
                        } + DragSlot(original.lastIndex, true, Offset(0f, rowTops.last() - gap / 2f))
                        val dragHalfSize = Offset((placement.columns * widthPitch - gap) / 2f, heightOf(placement) / 2f)
                        val small = minOf(widget.size.columns, columns) < columns && definition?.multiple == true
                        val threshold = with(density) { 16.dp.toPx() }
                        var accepted = centers.first { it.index == from }.copy(ownRow = widget.ownRow)
                        updateDrag = {
                            val center = dragPosition + dragHalfSize + Offset(0f, scrollOffset)
                            val rowSlot = if (small) rowStarts.minByOrNull { kotlin.math.abs(it.center.y - center.y) } else null
                            val retainRow = small && accepted.ownRow && accepted.center.x == 0f && kotlin.math.abs(accepted.center.y - center.y) < threshold * 2f
                            val nearest = when {
                                retainRow -> accepted
                                rowSlot != null && kotlin.math.abs(rowSlot.center.y - center.y) < threshold -> rowSlot
                                else -> centers.minBy { (it.center - center).getDistanceSquared() }
                            }
                            val changed = nearest.index != accepted.index || nearest.ownRow != accepted.ownRow
                            val sufficientlyCloser = nearest.ownRow || accepted.ownRow ||
                                (nearest.center - center).getDistance() + threshold < (accepted.center - center).getDistance()
                            if (changed && sufficientlyCloser) {
                                accepted = nearest
                                activeWidgets.firstOrNull { it.id == widget.id }?.let {
                                    if (it.ownRow != nearest.ownRow) onChangeLatest(it.copy(ownRow = nearest.ownRow))
                                }
                                onMoveLatest(widget.id, nearest.index)
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        try {
                            while (true) {
                                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                                val change = changes.firstOrNull { it.id == press.id } ?: break
                                val delta = change.positionChange()
                                change.consume()
                                if (!change.pressed || !currentEnabled) break
                                val secondary = changes.firstOrNull { it.id != press.id && it.pressed }
                                secondFingerScrolling = secondary != null
                                if (secondary != null) scrollOffset = (scrollOffset - secondary.positionChange().y).coerceIn(0f, maxScroll)
                                changes.filter { it.id != press.id }.forEach { it.consume() }
                                dragPosition += delta
                                pointerPosition = dragPosition + grabOffset
                                updateDrag?.invoke()
                            }
                        } finally {
                            updateDrag = null
                            secondFingerScrolling = false
                            draggedId = null
                        }
                    }
                }
            }
            .scrollable(scroll, Orientation.Vertical)
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange({ scrollOffset.coerceIn(0f, maxScroll) }, { maxScroll })
                scrollBy { _, y -> scope.launch { scroll.scrollBy(-y) }; true }
                collectionInfo = CollectionInfo(placements.maxOfOrNull { it.row + it.rows } ?: 0, columns)
            }, measurePolicy = remember(columns, widthPitch, heightPitch, gap, clearance, rowHeight, placements, visible) {
                LazyLayoutMeasurePolicy { constraints ->
                val nextViewportHeight = constraints.maxHeight.toFloat()
                if (viewportHeight != nextViewportHeight) viewportHeight = nextViewportHeight
                val headerCells = compose(visible.size).map {
                    it.measure(Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth))
                }
                val nextHeaderHeight = headerCells.maxOfOrNull { it.height } ?: 0
                if (headerHeight != nextHeaderHeight) headerHeight = nextHeaderHeight
                // Original singleton sections keep their natural content height. There are
                // bounded in number, so measuring them outside the viewport stays bounded.
                val natural = HashMap<String, List<androidx.compose.ui.layout.Placeable>>(placements.size)
                val singletonHeights = HashMap<String, Int>(placements.size)
                val fit = HashMap<String, Int>(placements.size)
                placements.forEachIndexed { index, p ->
                    val width = (p.columns * widthPitch - gap).roundToInt().coerceAtLeast(1)
                    if (OverviewWidgetDefinitions[visible[index].type]?.multiple == false) {
                        val cells = compose(index).map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
                        natural[p.id] = cells
                        singletonHeights[p.id] = cells.maxOfOrNull { it.height } ?: 0
                    } else {
                        val cells = compose(visible.size + 1 + index)
                        fit[p.id] = cells.maxOfOrNull { it.measure(Constraints(width, width)).height } ?: 0
                    }
                }
                val (measuredTops, measuredRows) = rowGeometry(singletonHeights, fit)
                if (rowTops != measuredTops) rowTops = measuredTops
                val heights = HashMap<String, Int>(placements.size)
                for (p in placements) {
                    heights[p.id] = singletonHeights[p.id] ?: spanHeight(p, measuredRows).roundToInt().coerceAtLeast(1)
                }
                if (naturalHeights != heights) naturalHeights = heights
                val extent = (measuredTops.lastOrNull() ?: 0f) - gap
                val nextMaxScroll = (extent + gap + clearance - constraints.maxHeight).coerceAtLeast(0f)
                if (maxScroll != nextMaxScroll) maxScroll = nextMaxScroll
                val bucketSize = heightPitch.coerceAtLeast(1f)
                var currentBucket = scrollBucketState.value
                val columnsChanged = scrollAnchor.columns != 0 && scrollAnchor.columns != columns
                val currentOffset = Snapshot.withoutReadObservation { scrollOffset }
                var clampedOffset = currentOffset.coerceIn(0f, nextMaxScroll)
                // A column change repacks rows; keep the widget being read at the same viewport position.
                if (columnsChanged) {
                    placements.firstOrNull { it.id == scrollAnchor.id }?.let {
                        clampedOffset = (measuredTops[it.row] + scrollAnchor.delta).coerceIn(0f, nextMaxScroll)
                    }
                    currentBucket = (clampedOffset / bucketSize).toInt()
                }
                if (currentOffset != clampedOffset) scrollOffset = clampedOffset
                val bucketStart = currentBucket * bucketSize
                val bucketEnd = (currentBucket + 1) * bucketSize
                val measured = ArrayList<MeasuredWidget>(placements.size)
                placements.forEachIndexed { index, p ->
                    val worldTop = measuredTops[p.row]
                    val height = heights.getValue(p.id)
                    // Retain the active gesture owner after reordering moves its cell.
                    val visibleInBucket = p.id == draggedId || p.id == resizingId ||
                        (worldTop + height >= bucketStart - heightPitch && worldTop <= bucketEnd + constraints.maxHeight + heightPitch)
                    if (visibleInBucket) {
                        val cells = natural[p.id] ?: run {
                            val width = (p.columns * widthPitch - gap).roundToInt().coerceAtLeast(1)
                            compose(index).map { it.measure(Constraints.fixed(width, height)) }
                        }
                        measured += MeasuredWidget(p, cells, worldTop)
                    }
                }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val offset = scrollOffset.coerceIn(0f, nextMaxScroll)
                    scrollAnchor.columns = columns
                    var anchor: OverviewPlacement? = null
                    if (offset > measuredTops[0]) {
                        for (p in placements) {
                            if (measuredTops[p.row + p.rows] - gap > offset) {
                                val current = anchor
                                if (current == null || p.row < current.row || (p.row == current.row && p.column < current.column)) {
                                    anchor = p
                                }
                            }
                        }
                    }
                    scrollAnchor.id = anchor?.id
                    scrollAnchor.delta = anchor?.let { offset - measuredTops[it.row] } ?: 0f
                    val roundedOffset = offset.roundToInt()
                    headerCells.forEach { it.placeRelative(0, -roundedOffset) }
                    measured.forEach { entry ->
                        val x = (entry.placement.column * widthPitch).roundToInt()
                        val y = (entry.worldTop - offset).roundToInt()
                        entry.cells.forEach { it.placeRelative(x, y) }
                    }
                }
            }
            })
        if (overlay != null) {
            val resizing = resizingId != null
            OverviewWidgetPreview(
                resizing = resizing,
                position = { if (resizing) resizePosition else dragPosition },
                size = { if (resizing) resizeSize else dragSize },
            ) { content(overlay) }
        }
    }
}

@Composable
private fun OverviewWidgetPreview(
    resizing: Boolean, position: () -> Offset, size: () -> Offset,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    // Pointer motion only places this layer; resize recomposes this preview alone.
    val pixels = size()
    Box(Modifier.offset { position().let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
        .wrapContentSize(Alignment.TopStart, unbounded = true)
        .size(with(density) { pixels.x.toDp() }, with(density) { pixels.y.toDp() })
        .graphicsLayer { scaleX = if (resizing) 1f else 1.02f; scaleY = scaleX }
        .clearAndSetSemantics { testTag = if (resizing) "overview-resize-preview" else "overview-drag-preview" }
        .border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)) {
        content()
    }
}

@Composable
private fun OverviewWidgetHost(
    widget: OverviewWidgetInstance, editing: Boolean, enabled: Boolean,
    widgets: List<OverviewWidgetInstance>, onMove: (String, Int) -> Unit,
    onChange: (OverviewWidgetInstance) -> Unit, onConfigure: (OverviewWidgetInstance) -> Unit,
    onRemove: (String) -> Unit, onDuplicate: (OverviewWidgetInstance) -> Unit,
    content: @Composable (OverviewWidgetInstance) -> Unit,
) {
    val definition = OverviewWidgetDefinitions[widget.type]
    var menu by remember { mutableStateOf(false) }
    val overflowMenu = rememberPocketOverflowMenuState { menu = it }
    val haptics = LocalHapticFeedback.current
    val title = definition?.title ?: "不支援的元件"
    val index = widgets.indexOfFirst { it.id == widget.id }
    val outline by animateColorAsState(if (editing) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
        PocketMotion.microVisualState(), label = "編輯元件輪廓")
    val hostShape = when (widget.type) { "schedule" -> PocketVisual.heroShape; "weather", "youbike", "countdown", "date_time" -> PocketVisual.metricShape; else -> MaterialTheme.shapes.large }
    Box(Modifier.fillMaxSize().then(if (definition?.multiple == false) Modifier else Modifier.clip(hostShape))
        .border(2.dp, outline, hostShape)
        .semantics(mergeDescendants = editing) {
            if (editing && enabled) customActions = buildList {
                if (index > 0) add(CustomAccessibilityAction("上移$title") { onMove(widget.id, index - 1); true })
                if (index < widgets.lastIndex) add(CustomAccessibilityAction("下移$title") { onMove(widget.id, index + 1); true })
                if (widget.config() != null) add(CustomAccessibilityAction("設定$title") { onConfigure(widget); true })
                definition?.takeIf { it.multiple }?.sizes?.forEach { size -> add(CustomAccessibilityAction("尺寸 ${size.columns} × ${size.rows}") {
                    onChange(widget.copy(size = size)); true
                }) }
                add(CustomAccessibilityAction("移除$title") { onRemove(widget.id); true })
            }
        }, propagateMinConstraints = true) {
        // Resizable cells are measured with their rows as the minimum height; the content fills it.
        Box(Modifier.padding(if (editing && definition?.multiple == false && widget.type != "schedule") 8.dp else 0.dp),
            propagateMinConstraints = true) { content(widget) }
        if (editing) Box(Modifier.matchParentSize()) {
            // Intercepts content navigation while leaving drag gestures on the parent.
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.08f))
                .pointerInput(widget.id, widget.configuration) { detectTapGestures(onTap = {
                    if (widget.config() != null && enabled) onConfigure(widget)
                }) })
            Box(Modifier.align(Alignment.TopEnd)) {
                FilledTonalIconButton(onClick = { menu = true }, enabled = enabled,
                    modifier = Modifier.pocketOverflowMenuAnchor(overflowMenu, enabled).padding(EditorMenuPadding)) {
                    OutlinedRoundedSymbol("more_vert", contentDescription = "$title 元件選單")
                }
                PocketOverflowDropdownMenu(state = overflowMenu, expanded = menu, onDismissRequest = { menu = false }) {
                    if (widget.config() != null) PocketOverflowMenuItem(
                        text = { Text("設定") },
                        leadingIcon = { OutlinedRoundedSymbol("settings", contentDescription = null) },
                        onClick = { menu = false; onConfigure(widget) },
                    )
                    definition?.takeIf { it.multiple }?.sizes?.forEach { size ->
                        PocketOverflowMenuItem(
                            text = { Text("${size.columns} × ${size.rows}") },
                            leadingIcon = { OutlinedRoundedSymbol("dashboard_customize", contentDescription = null) },
                            trailingIcon = if (size == widget.size) {
                                { OutlinedRoundedSymbol("check", contentDescription = "已選取") }
                            } else null,
                            onClick = { menu = false; onChange(widget.copy(size = size)) },
                        )
                    }
                    if (index > 0) PocketOverflowMenuItem(
                        text = { Text("上移") },
                        leadingIcon = { OutlinedRoundedSymbol("keyboard_arrow_up", contentDescription = null) },
                        onClick = { menu = false; onMove(widget.id, index - 1) },
                    )
                    if (index < widgets.lastIndex) PocketOverflowMenuItem(
                        text = { Text("下移") },
                        leadingIcon = { OutlinedRoundedSymbol("keyboard_arrow_down", contentDescription = null) },
                        onClick = { menu = false; onMove(widget.id, index + 1) },
                    )
                    if (definition?.multiple == true && widget.config() != null) PocketOverflowMenuItem(
                        text = { Text("複製") },
                        leadingIcon = { OutlinedRoundedSymbol("add", contentDescription = null) },
                        onClick = { menu = false; onDuplicate(widget) },
                    )
                    PocketOverflowMenuItem(
                        text = { Text("移除", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { OutlinedRoundedSymbol("close", tint = MaterialTheme.colorScheme.error, contentDescription = null) },
                        onClick = { menu = false; onRemove(widget.id) },
                    )
                }
            }
            if (definition?.multiple == true && widget.config() != null) {
                Box(Modifier.align(Alignment.BottomEnd).size(EditorResizeHandle)
                    .semantics { contentDescription = "調整$title 大小" },
                    contentAlignment = Alignment.BottomEnd) {
                    Text("◢", modifier = Modifier.padding(end = 8.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private val EditorMenuPadding = 4.dp
private val EditorMenuRegion = 48.dp + EditorMenuPadding * 2
private val EditorResizeHandle = 48.dp
internal const val OverviewFitProbeTag = "overview-fit-probe"

private data class DragSlot(val index: Int, val ownRow: Boolean, val center: Offset)

private class MeasuredWidget(
    val placement: OverviewPlacement,
    val cells: List<androidx.compose.ui.layout.Placeable>,
    val worldTop: Float,
)

/** First widget at the top of the viewport and its scroll distance into it; plain fields, written during measure. */
private class OverviewScrollAnchor(var columns: Int = 0, var id: String? = null, var delta: Float = 0f)
