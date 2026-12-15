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
import com.clhs.score.data.buildImprovementImpacts
import com.clhs.score.data.mergeDuplicateSubjects
import com.clhs.score.ui.theme.ScoreTheme
import com.clhs.score.viewmodel.GradesUiState
import com.clhs.score.viewmodel.SimulatorCreditUiState
import com.clhs.score.viewmodel.SubjectTrendUiState
import com.clhs.score.viewmodel.TrendMetric
import com.clhs.score.viewmodel.buildSubjectFamilyOptions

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

@Preview(name = "Credit settings", widthDp = 390, heightDp = 720)
@Preview(name = "Credit settings large text", widthDp = 320, heightDp = 760, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CreditSettingsLoadedPreview() {
    val report = MockGradeSystem.generateReport()
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    CreditSettingsStatePreview(
        SimulatorCreditUiState(isLoaded = true, inputs = credits.mapValues { it.value.toString() }),
    )
}

@Preview(name = "Grade subjects", widthDp = 390, heightDp = 844)
@Preview(name = "Grade subjects dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grade subjects large text", widthDp = 320, heightDp = 900, fontScale = 2f)
@Composable
private fun GradeSubjectsBrowsingPreview() {
    val report = duplicateSubjectPreviewReport()
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    ScoreTheme {
        Surface {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                CompactSubjectsList(
                    analyses = analysis.subjects,
                    onSelectSubject = {},
                )
            }
        }
    }
}

@Preview(name = "Subject detail light", widthDp = 390, heightDp = 1150)
@Preview(name = "Subject detail dark", widthDp = 390, heightDp = 1150, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Subject detail large text", widthDp = 320, heightDp = 2200, fontScale = 2f)
@Composable
private fun SubjectDetailSheetPreview() {
    val report = duplicateSubjectPreviewReport()
    val subjectName = report.subjects.first().subjectName
    val closeStandardsReport = report.copy(standards = report.standards.map { standard ->
        if (standard.subjectName == subjectName) {
            standard.copy(bottom = 43.0, back = 53.0, average = 67.0, front = 82.0, top = 87.0)
        } else {
            standard
        }
    })
    val previous = FakeData.previousReport()
    val matchingPrevious = previous.copy(subjects = previous.subjects.map { subject ->
        if (subject.subjectName == "國文") subject.copy(subjectName = subjectName) else subject
    })
    val analysis = buildGradeAnalysis(closeStandardsReport, matchingPrevious, "第二次段考")
    ScoreTheme {
        Surface {
            Column {
                SubjectDetailDismissHandle()
                SubjectDetailContent(
                    analysis = analysis.subjects.first(),
                    credit = 4,
                    onOpenTrend = {},
                    onOpenSimulator = {},
                )
            }
        }
    }
}

private fun duplicateSubjectPreviewReport(): com.clhs.score.data.GradeReport {
    val report = FakeData.latestReport()
    val first = report.subjects.first()
    val names = listOf("選修物理-力學", "選修物理-電磁學")
    return report.copy(
        subjects = names.map { first.copy(subjectName = it) } + report.subjects.drop(1),
        standards = names.map { report.standards.first().copy(subjectName = it) } + report.standards.drop(1),
    ).mergeDuplicateSubjects()
}

@Preview(name = "Grades analysis light", widthDp = 390, heightDp = 1500)
@Preview(name = "Grades analysis dark", widthDp = 390, heightDp = 1500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grades analysis large text", widthDp = 320, heightDp = 2350, fontScale = 2f)
@Preview(name = "Grades analysis tablet", widthDp = 960, heightDp = 820)
@Composable
private fun GradesAnalysisTabPreview() = GradesAnalysisPreviewContent()

@Preview(name = "Grades analysis class ranks only", widthDp = 390, heightDp = 844)
@Composable
private fun GradesAnalysisRankOnlyPreview() {
    val reports = FakeData.trendReports().map { (name, exam) ->
        name to exam.copy(examSummary = exam.examSummary?.copy(averageScoreDisplay = "--"))
    }
    GradesAnalysisPreviewContent(reports)
}

@Preview(name = "Grades analysis mixed availability", widthDp = 390, heightDp = 844)
@Composable
private fun GradesAnalysisMixedAvailabilityPreview() {
    val reports = FakeData.trendReports().map { (name, exam) ->
        name to when (name) {
            "第一次段考" -> exam.copy(examSummary = exam.examSummary?.copy(classRank = null))
            "第二次段考" -> exam.copy(examSummary = exam.examSummary?.copy(averageScoreDisplay = "--"))
            else -> exam
        }
    }
    GradesAnalysisPreviewContent(reports)
}

@Composable
private fun GradesAnalysisPreviewContent(
    reports: List<Pair<String, com.clhs.score.data.GradeReport>> = FakeData.trendReports(),
    report: com.clhs.score.data.GradeReport = duplicateSubjectPreviewReport(),
) {
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    val trend = com.clhs.score.data.buildGradeTrend(reports)
    ScoreTheme {
        Surface {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                GradesAnalysisTab(
                    analysis = analysis,
                    summaryDisplay = com.clhs.score.data.gradeSummaryDisplay(report, credits, true),
                    appliedCredits = credits,
                    canOpenComparison = true,
                    isLoadingTrend = false,
                    trendError = null,
                    trend = trend,
                    onSelectSubject = {},
                    onOpenScoreSimulator = { _, _ -> },
                    onOpenSubjectTrend = {},
                    onOpenExamComparison = {},
                    onOpenCreditSettings = {},
                )
            }
        }
    }
}

@Preview(name = "Grade improvement missing score", widthDp = 390, heightDp = 1500)
@Composable
private fun GradeImprovementMissingScorePreview() {
    val report = FakeData.latestReport()
    GradesAnalysisPreviewContent(
        report = report.copy(subjects = report.subjects.mapIndexed { index, subject ->
            if (index == 1) subject.copy(scoreDisplay = "", score = null) else subject
        }),
    )
}

@Preview(name = "Grade improvement narrow", widthDp = 340)
@Preview(name = "Grade improvement large text", widthDp = 320, fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun GradeImprovementCardsPreview() {
    val baseReport = FakeData.latestReport()
    val report = baseReport.copy(standards = baseReport.standards.map {
        if (it.subjectName == "國文") it.copy(top = 90.5) else it
    })
    val analysis = buildGradeAnalysis(report)
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    val impacts = buildImprovementImpacts(analysis, credits).mapIndexed { index, item ->
        if (index == 0) item.copy(subject = item.subject.copy(subjectName = "選修物理-波動、光及聲音"))
        else item
    }
    ScoreTheme {
        Surface {
            Column(Modifier.padding(16.dp)) {
                ImprovementImpactCard(
                    impacts = impacts,
                    hasValidCredits = true,
                    needsCreditAttention = true,
                    onOpenSimulatorForSubject = { _, _ -> },
                    onOpenCreditSettings = {},
                )
            }
        }
    }
}

@Preview(name = "Subject trend legend light", widthDp = 390, heightDp = 844)
@Preview(name = "Subject trend legend dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Subject trend legend large text", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Preview(name = "Subject trend legend tablet", widthDp = 960, heightDp = 820)
@Composable
private fun SubjectTrendLegendPreview() {
    val reports = FakeData.trendReports().map { it.second }
    val families = buildSubjectFamilyOptions(reports)
    val selectedNames = setOf("國文", "英文", "數學")
    ScoreTheme {
        Surface {
            SubjectTrendContent(
                state = SubjectTrendUiState(
                    selectedYearValues = setOf(FakeData.CURRENT_YEAR_VALUE),
                    selectedSubjectKeys = families.filter { it.baseName in selectedNames }.flatMap { it.memberKeys }.toSet(),
                    metric = TrendMetric.RAW_SCORE,
                    reports = reports,
                ),
                structure = FakeData.structure,
                onBack = {},
                onToggleSubject = {},
                onToggleFamily = {},
                onSetYears = {},
                onSetMetric = {},
                onSetShowClassAverageOverlay = {},
            )
        }
    }
}

@Preview(name = "Grades report light", widthDp = 390, heightDp = 844)
@Preview(name = "Grades report dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Grades report large text", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Preview(name = "Grades report tablet", widthDp = 960, heightDp = 760)
@Preview(name = "Grades report small phone", widthDp = 320, heightDp = 760)
@Composable
private fun GradesReportResponsivePreview() {
    val baseReport = FakeData.latestReport()
    val failingPhysics = baseReport.subjects.first().copy(
        subjectName = "選修物理-力學",
        scoreDisplay = "59.00",
        score = 59.0,
        flunk = true,
    )
    val physicsStandard = baseReport.standards.first().copy(subjectName = failingPhysics.subjectName)
    val duplicateName = "選修物理-電磁學"
    val report = baseReport.copy(
        examSummary = baseReport.examSummary?.copy(flunkCount = 2),
        subjects = listOf(failingPhysics, failingPhysics.copy(subjectName = duplicateName)) + baseReport.subjects.drop(1),
        standards = listOf(physicsStandard, physicsStandard.copy(subjectName = duplicateName)) + baseReport.standards.drop(1),
    ).mergeDuplicateSubjects()
    val analysis = buildGradeAnalysis(report, FakeData.previousReport(), "第二次段考")
    val credits = com.clhs.score.data.SimulatorCredits.defaultCredits(report.subjects).orEmpty()
    ScoreTheme {
        GradesScreen(
            state = GradesUiState(
                structure = FakeData.structure,
                selectedYearValue = FakeData.CURRENT_YEAR_VALUE,
                selectedExamValue = FakeData.CURRENT_EXAM_VALUE,
                report = report,
                analysis = analysis,
            ),
            creditState = SimulatorCreditUiState(
                identity = com.clhs.score.viewmodel.simulatorCreditIdentity(
                    "", FakeData.CURRENT_YEAR_VALUE, FakeData.CURRENT_EXAM_VALUE, report,
                ),
                appliedCredits = credits,
            ),
            snackbarHost = {},
            onSelectYear = {}, onSelectExam = {}, onReload = {}, onToggleSubject = {},
            onStartGradeReminder = {}, onStopGradeReminder = {}, onSetNotificationsEnabled = {},
            onGradeReminderPrerequisiteFailed = {}, onDismissGradeReminderChanges = {},
            onOpenPersonal = {}, onOpenScoreSimulator = {}, onOpenCreditSettings = {},
            onOpenSubjectTrend = {}, onExportGrades = {},
        )
    }
}

@Preview(name = "Simulator long name small phone", widthDp = 340, heightDp = 780)
@Preview(name = "Simulator tablet", widthDp = 960, heightDp = 760)
@Composable
private fun ScoreSimulatorEdgeCasePreview() {
    val baseReport = FakeData.latestReport()
    val longFailSubject = baseReport.subjects.first().copy(
        subjectName = "選修化學-化學反應與平衡一",
        scoreDisplay = "59.00",
        score = 59.0,
        flunk = false,
    )
    val longPassingSubject = baseReport.subjects[1].copy(
        subjectName = "選修物理-力學二與熱學",
        scoreDisplay = "86.00",
        score = 86.0,
        flunk = false,
    )
    val report = baseReport.copy(
        subjects = listOf(longFailSubject, longPassingSubject) + baseReport.subjects.drop(2),
    )
    ScoreSimulatorPreviewContent(report)
}

@Preview(name = "Simulator duplicate and unpublished subjects", widthDp = 390, heightDp = 844)
@Composable
private fun ScoreSimulatorDuplicateSubjectsPreview() {
    val report = FakeData.latestReport()
    val original = report.subjects.first().copy(subjectName = "選修數學")
    val unpublished = original.copy(subjectName = "英文", scoreDisplay = "", score = null)
    val duplicate = original.copy(subjectName = "選修<br/>數學")
    ScoreSimulatorPreviewContent(report.copy(subjects = listOf(unpublished, original, duplicate)))
}

@Preview(name = "Score simulator merged subjects", widthDp = 390, heightDp = 900)
@Composable
private fun ScoreSimulatorMergedSubjectsPreview() = ScoreSimulatorPreviewContent(duplicateSubjectPreviewReport())

@Composable
private fun ScoreSimulatorPreviewContent(report: com.clhs.score.data.GradeReport) {
    val credits = report.subjects.associate { com.clhs.score.data.cleanSubjectName(it.subjectName) to 2 }
    ScoreTheme {
        ScoreSimulatorScreen(
            state = GradesUiState(
                structure = FakeData.structure,
                selectedYearValue = FakeData.CURRENT_YEAR_VALUE,
                selectedExamValue = FakeData.CURRENT_EXAM_VALUE,
                report = report,
            ),
            creditState = SimulatorCreditUiState(
                identity = com.clhs.score.viewmodel.simulatorCreditIdentity(
                    "", FakeData.CURRENT_YEAR_VALUE, FakeData.CURRENT_EXAM_VALUE, report,
                ),
                appliedCredits = credits,
            ),
            snackbarHostState = androidx.compose.material3.SnackbarHostState(),
            onEditCredits = {},
            onBack = {},
            needsCreditAttention = true,
        )
    }
}

@Preview(name = "Exam comparison light", widthDp = 390, heightDp = 844)
@Preview(name = "Exam comparison dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Exam comparison large text", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Preview(name = "Exam comparison tablet", widthDp = 960, heightDp = 760)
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
