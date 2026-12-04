package com.clhs.score.ui

import androidx.compose.ui.unit.dp
import com.clhs.score.data.FakeData
import com.clhs.score.data.SimulatorCredits
import com.clhs.score.data.requiredSimulatorAverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreSimulatorAdaptiveLayoutTest {
    @Test
    fun targetReversalReportsRequiredAverageWithoutClamping() {
        assertEquals(110.0, requiredSimulatorAverage("220".toBigDecimal(), "0".toBigDecimal(), 2)!!.toDouble(), 0.001)
        assertNull(requiredSimulatorAverage("220".toBigDecimal(), "0".toBigDecimal(), 0))
        assertEquals("73.34", requiredSimulatorAverage("220".toBigDecimal(), "0".toBigDecimal(), 3)!!.toPlainString())
    }

    @Test
    fun wideWindowsUseConstrainedContentWidth() {
        assertFalse(scoreSimulatorUsesWideLayout(599.dp))
        assertTrue(scoreSimulatorUsesWideLayout(600.dp))
        assertTrue(scoreSimulatorUsesWideLayout(840.dp))
    }

    @Test
    fun reversalKeepsExcludedSubjectsOutOfTheCalculation() {
        val original = FakeData.latestReport().subjects.first()
        val math = original.copy(subjectName = "數", scoreDisplay = "80", score = 80.0)
        val english = original.copy(subjectName = "英", scoreDisplay = "", score = null)
        val custom = ScoreSimulatorEditorState(adjustedScores = emptyMap(), checkedSubjects = setOf("數"))
            .selectMode(SimulatorMode.CustomGroup)
        val reversal = custom.selectMode(SimulatorMode.TargetReversal)

        assertTrue(reversal.isTargetReversalEnabled)
        assertTrue(reversal.isCustomGroupEnabled)
        val included = listOf(math, english).filter { it.subjectName in reversal.checkedSubjects }
        assertNull(SimulatorCredits.calculate(included).issue)
        assertEquals(SimulatorCredits.Issue.INVALID_SCORE, SimulatorCredits.calculate(listOf(math, english)).issue)
        assertFalse(reversal.selectMode(SimulatorMode.Free).isCustomGroupEnabled)
    }

    @Test
    fun reversalAndCustomGroupCanBeTurnedOffIndependently() {
        val combined = ScoreSimulatorEditorState(
            adjustedScores = mapOf("國文" to 86.0),
            checkedSubjects = setOf("國文"),
            lockedSubjects = setOf("國文"),
            isCustomGroupEnabled = true,
            isTargetReversalEnabled = true,
            targetAverage = "85",
        )

        val reversalOnly = combined.selectMode(SimulatorMode.CustomGroup)
        assertEquals(combined.copy(isCustomGroupEnabled = false), reversalOnly)
        assertEquals(combined, reversalOnly.selectMode(SimulatorMode.CustomGroup))

        val customOnly = combined.selectMode(SimulatorMode.TargetReversal)
        assertEquals(combined.copy(isTargetReversalEnabled = false, lockedSubjects = emptySet()), customOnly)
    }

}
