package com.clhs.score.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.clhs.score.data.FakeData
import com.clhs.score.data.MockGradeSystem
import com.clhs.score.data.buildGradeAnalysis
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.GradesUiState
import com.clhs.score.viewmodel.SimulatorCreditUiState

@Preview(name = "Grade load failure after Snackbar", widthDp = 390, heightDp = 844)
@Preview(name = "Grade load failure dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grade load failure large text", widthDp = 320, heightDp = 900, fontScale = 2f)
@Composable
private fun GradesLoadFailurePreview() {
    GradeLoadFailurePreviewContent(
        GradesUiState(
            structure = FakeData.structure,
            selectedYearValue = FakeData.CURRENT_YEAR_VALUE,
            selectedExamValue = FakeData.CURRENT_EXAM_VALUE,
            loadErrorMessage = "成績載入失敗，請稍後再試。",
        ),
    )
}

@Preview(name = "Exam list load failure", widthDp = 390, heightDp = 844)
@Composable
private fun GradesStructureFailurePreview() {
    GradeLoadFailurePreviewContent(
        GradesUiState(loadErrorMessage = "考試清單載入失敗，請稍後再試。"),
    )
}

@Composable
private fun GradeLoadFailurePreviewContent(state: GradesUiState) {
    ScoreTheme {
        GradesScreen(
            state = state,
            creditState = SimulatorCreditUiState(),
            snackbarHost = {},
            onSelectYear = {}, onSelectExam = {}, onReload = {}, onToggleSubject = {},
            onStartGradeReminder = {}, onStopGradeReminder = {}, onSetNotificationsEnabled = {},
            onGradeReminderPrerequisiteFailed = {}, onDismissGradeReminderChanges = {},
            onOpenPersonal = {}, onOpenScoreSimulator = {}, onOpenCreditSettings = {},
            onOpenSubjectTrend = {}, onExportGrades = {},
        )
    }
}

@Preview(name = "Credit settings loading", widthDp = 390)
@Composable
private fun CreditSettingsLoadingPreview() {
    CreditSettingsStatePreview(SimulatorCreditUiState(isLoading = true))
}

@Preview(name = "Credit settings read failure", widthDp = 390)
@Preview(name = "Credit settings recovery large text", widthDp = 320, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CreditSettingsRecoveryPreview() {
    CreditSettingsStatePreview(
        SimulatorCreditUiState(error = "舊設定不適用，請重新確認學分", canRestoreDefaults = true),
    )
}

@Composable
private fun CreditSettingsStatePreview(state: SimulatorCreditUiState) {
    ScoreTheme {
        Surface {
            Column(Modifier.padding(24.dp)) {
                SimulatorCreditPanel(
                    report = MockGradeSystem.generateReport(),
                    state = state,
                    onEdit = { _, _ -> },
                    onToggleFixed = {},
                    onInfer = {},
                    onCandidate = {},
                    onSave = {},
                    onReset = {},
                    onRetry = {},
                )
            }
        }
    }
}

@Preview(name = "Grade subjects", widthDp = 390, heightDp = 844)
@Preview(name = "Grade subjects dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grade subjects large text", widthDp = 320, heightDp = 900, fontScale = 2f)
@Composable
private fun GradeSubjectsBrowsingPreview() {
    val report = FakeData.latestReport()
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    ScoreTheme {
        Surface {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                CompactSubjectsList(
                    analyses = analysis.subjects,
                    appliedCredits = credits,
                    onSelectSubject = {},
                )
            }
        }
    }
}

@Preview(name = "Subject detail light", widthDp = 390, heightDp = 844)
@Preview(name = "Subject detail dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Subject detail large text", widthDp = 320, heightDp = 900, fontScale = 2f)
@Composable
private fun SubjectDetailSheetPreview() {
    val report = FakeData.latestReport()
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    ScoreTheme {
        Surface {
            SubjectDetailContent(
                analysis = analysis.subjects.first(),
                credit = 4,
                onOpenTrend = {},
                onOpenSimulator = {},
                onClose = {},
            )
        }
    }
}

@Preview(name = "Grades analysis light", widthDp = 390, heightDp = 1200)
@Preview(name = "Grades analysis dark", widthDp = 390, heightDp = 1200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grades analysis large text", widthDp = 320, heightDp = 1400, fontScale = 2f)
@Composable
private fun GradesAnalysisTabPreview() {
    val report = FakeData.latestReport()
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    val trend = com.clhs.score.data.buildGradeTrend(FakeData.trendReports())
    ScoreTheme {
        Surface {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                GradesAnalysisTab(
                    report = report,
                    analysis = analysis,
                    summaryDisplay = com.clhs.score.data.gradeSummaryDisplay(report, credits, true),
                    appliedCredits = credits,
                    canOpenComparison = true,
                    isLoadingTrend = false,
                    trendError = null,
                    trend = trend,
                    onSelectSubject = {},
                    onOpenScoreSimulator = {},
                    onOpenSubjectTrend = {},
                    onOpenExamComparison = {},
                    onOpenCreditSettings = {},
                )
            }
        }
    }
}

@Preview(name = "Exam comparison light", widthDp = 390, heightDp = 844)
@Preview(name = "Exam comparison dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExamComparisonPreview() {
    val structure = FakeData.structure
    val latestTerm = structure.last()
    val baseRef = com.clhs.score.data.HistoryExamRef(latestTerm, latestTerm.exams[1])
    val targetRef = com.clhs.score.data.HistoryExamRef(latestTerm, latestTerm.exams[2])
    val comparison = com.clhs.score.data.buildExamPairComparison(
        baseLabel = "114-上 第二次段考",
        base = FakeData.previousReport(),
        targetLabel = "114-上 期末考",
        target = FakeData.latestReport(),
    )
    ScoreTheme {
        ExamComparisonContent(
            state = com.clhs.score.viewmodel.ExamComparisonUiState(
                baseRef = baseRef,
                targetRef = targetRef,
                comparison = comparison,
            ),
            structure = structure,
            onBack = {},
            onSelectBase = {},
            onSelectTarget = {},
            onSwap = {},
            onRetry = {},
        )
    }
}

@Preview(name = "Subject ranks large text", widthDp = 320, heightDp = 600, fontScale = 2f)
@Preview(name = "Subject ranks large text dark", widthDp = 320, heightDp = 600, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SubjectRanksLargeTextPreview() {
    val analysis = buildGradeAnalysis(MockGradeSystem.generateReport()).subjects.first()
    ScoreTheme {
        Surface {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                SubjectCard(
                    analysis = analysis.copy(subject = analysis.subject.copy(
                        classRank = 31,
                        classRankCount = 38,
                        yearRank = 184,
                        yearRankCount = 226,
                    )),
                    expanded = false,
                    onToggle = {},
                )
            }
        }
    }
}
