package com.clhs.score

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.clhs.score.ui.PocketOverflowMenuPositionProvider
import com.clhs.score.ui.PocketOverflowMenuState
import com.clhs.score.ui.calculateOverflowMenuTransformOrigin
import com.clhs.score.ui.mapOverflowMenuTransformOriginToPaddedLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketOverflowMenuStateTest {
    @Test
    fun anchorReleaseKeepsMenuOpenAndEndsPointerOwnership() {
        val expansion = mutableListOf<Boolean>()
        var executions = 0
        val state = PocketOverflowMenuState { expansion += it }
        state.items += item(Rect(100f, 200f, 300f, 250f)) { executions++ }

        state.start(Offset(120f, 220f))
        assertEquals(listOf(true), expansion)
        state.finish(execute = true, keepOpen = true)
        state.finish(execute = false)
        state.finish(execute = true)

        assertEquals(listOf(true), expansion)
        assertEquals(0, executions)
        assertFalse(state.dragging)
        assertNull(state.pointer)
    }

    @Test
    fun releaseRunsOnlyTheEnabledItemUnderTheFinalPointerOnce() {
        val expansion = mutableListOf<Boolean>()
        val actions = mutableListOf<String>()
        val state = PocketOverflowMenuState { expansion += it }
        state.items += item(Rect(100f, 200f, 300f, 250f)) { actions += "first" }
        state.items += item(Rect(100f, 250f, 300f, 300f)) { actions += "second" }

        state.start(Offset(120f, 220f))
        state.pointer = Offset(120f, 270f)
        state.finish(execute = true)
        state.finish(execute = true)

        assertEquals(listOf("second"), actions)
        assertEquals(listOf(true, false), expansion)
    }

    @Test
    fun outsideDisabledAndCancelledReleasesNeverExecute() {
        var executions = 0
        val expansion = mutableListOf<Boolean>()
        val state = PocketOverflowMenuState { expansion += it }
        val target = item(Rect(100f, 200f, 300f, 250f)) { executions++ }
        state.items += target

        state.start(Offset(99f, 220f))
        state.finish(execute = true)
        target.enabled = false
        state.start(Offset(120f, 220f))
        state.finish(execute = true)
        target.enabled = true
        state.start(Offset(120f, 220f))
        state.finish(execute = false)

        assertEquals(0, executions)
        assertEquals(listOf(true, false, true, false, true, false), expansion)
    }

    @Test
    fun releaseUsesCurrentEnablementAndAction() {
        val actions = mutableListOf<String>()
        val state = PocketOverflowMenuState {}
        val target = item(Rect(100f, 200f, 300f, 250f)) { actions += "stale" }
        state.items += target
        state.start(Offset(120f, 220f))
        target.onClick = { actions += "current" }
        state.finish(execute = true)
        state.start(Offset(120f, 220f))
        target.enabled = false
        state.finish(execute = true)

        assertEquals(listOf("current"), actions)
    }

    @Test
    fun positionProviderCoversAnchorTopRightAndCompensatesShadowPadding() {
        var calculatedCard = IntRect.Zero
        val provider = PocketOverflowMenuPositionProvider(
            contentOffset = DpOffset.Zero,
            density = Density(1f),
            shadowPaddingHorizontalPx = 8,
            shadowPaddingTopPx = 6,
            shadowPaddingBottomPx = 12,
            marginPx = 8,
            onPositionCalculated = { _, cardBounds -> calculatedCard = cardBounds },
        )
        val anchor = IntRect(left = 260, top = 40, right = 308, bottom = 88)
        val popupOffset = provider.calculatePosition(
            anchorBounds = anchor,
            windowSize = IntSize(400, 800),
            layoutDirection = LayoutDirection.Ltr,
            popupContentSize = IntSize(216, 318), // 200x300 card + 8px horizontal, 6px top, 12px bottom
        )

        assertEquals(IntRect(left = 108, top = 40, right = 308, bottom = 340), calculatedCard)
        assertEquals(IntOffset(100, 34), popupOffset)
        val origin = calculateOverflowMenuTransformOrigin(anchor, calculatedCard, LayoutDirection.Ltr)
        assertEquals(1f, origin.pivotFractionX, 0.001f)
        assertEquals(0f, origin.pivotFractionY, 0.001f)
        val paddedOrigin = mapOverflowMenuTransformOriginToPaddedLayer(
            cardOrigin = origin,
            cardWidth = calculatedCard.width,
            cardHeight = calculatedCard.height,
            shadowPaddingHorizontalPx = 12,
            shadowPaddingTopPx = 10,
            shadowPaddingBottomPx = 14,
        )
        assertEquals((12f + 200f) / 224f, paddedOrigin.pivotFractionX, 0.001f)
        assertEquals(10f / 324f, paddedOrigin.pivotFractionY, 0.001f)
    }

    @Test
    fun positionProviderFlipsUpwardWhenNearBottomOfWindow() {
        var calculatedCard = IntRect.Zero
        val provider = PocketOverflowMenuPositionProvider(
            contentOffset = DpOffset.Zero,
            density = Density(1f),
            shadowPaddingHorizontalPx = 8,
            shadowPaddingTopPx = 6,
            shadowPaddingBottomPx = 12,
            marginPx = 8,
            onPositionCalculated = { _, cardBounds -> calculatedCard = cardBounds },
        )
        val anchor = IntRect(left = 300, top = 700, right = 348, bottom = 748)
        provider.calculatePosition(
            anchorBounds = anchor,
            windowSize = IntSize(400, 800),
            layoutDirection = LayoutDirection.Ltr,
            popupContentSize = IntSize(216, 318),
        )

        assertEquals(IntRect(left = 148, top = 448, right = 348, bottom = 748), calculatedCard)
        val origin = calculateOverflowMenuTransformOrigin(anchor, calculatedCard, LayoutDirection.Ltr)
        assertEquals(1f, origin.pivotFractionX, 0.001f)
        assertEquals(1f, origin.pivotFractionY, 0.001f)
    }

    @Test
    fun dragHighlightStaysInactiveUntilExplicitlyActivatedAndResetsOnFinish() {
        val state = PocketOverflowMenuState {}
        state.start(Offset(100f, 100f), highlightActive = false)
        assertFalse(state.dragHighlightActive)
        state.dragHighlightActive = true
        assertTrue(state.dragHighlightActive)
        state.finish(execute = false)
        assertFalse(state.dragHighlightActive)
    }

    private fun item(bounds: Rect, onClick: () -> Unit) = PocketOverflowMenuState.Item().also {
        it.bounds = { bounds }
        it.enabled = true
        it.onClick = onClick
    }
}
