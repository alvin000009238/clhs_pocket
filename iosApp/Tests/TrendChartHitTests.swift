import XCTest
import Accessibility
@preconcurrency import PocketShared
@testable import CLHSPocket

final class TrendChartHitTests: XCTestCase {
    private func point(_ exam: Int32) -> PocketTrendChartPoint {
        PocketTrendChartPoint(examIndex: exam, value: 80, valueText: "80", rawKey: "", classAverage: nil, classRankLabel: nil)
    }

    private func chart(_ series: [(String, [Int32])]) -> PocketTrendChart {
        PocketTrendChart(
            exams: (0..<3).map { PocketTrendExam(termLabel: "114 上", examName: "第\($0 + 1)次段考") },
            series: series.map { PocketTrendSeries(id: $0.0, label: $0.0, colorIndex: 0, points: $0.1.map(point)) },
            classAverageOverlay: [], minValue: 0, maxValue: 100, ticks: [], invertY: false,
            referenceValue: nil, referenceLabel: nil, description: ""
        )
    }

    func testHighlightOfARemovedSubjectIsIgnored() {
        let shown = chart([("數學", [0, 1, 2]), ("英文", [0, 1, 2])])
        XCTAssertNil(TrendLineChart.activeHighlight("國文", in: shown))
        XCTAssertEqual(TrendLineChart.activeHighlight("英文", in: shown), "英文")
        XCTAssertEqual(TrendLineChart.point(inExam: 1, chart: shown, highlighted: "國文")?.series, "數學")
    }

    @MainActor func testAudioGraphReplacesSeriesWhenSelectionChanges() {
        let descriptor = TrendChartDescriptor(chart: chart([("數學", [0, 2])])).makeChartDescriptor()
        XCTAssertEqual(descriptor.series.map(\.name), ["數學"])
        XCTAssertEqual(descriptor.series.first?.dataPoints.map(\.label), ["80", "80"])
        TrendChartDescriptor(chart: chart([("英文", [1])])).updateChartDescriptor(descriptor)
        XCTAssertEqual(descriptor.series.map(\.name), ["英文"])
        XCTAssertEqual(descriptor.series.first?.dataPoints.count, 1)
    }

    @MainActor func testWeightedAverageAudioGraphOmitsUnpublishedPoints() {
        let descriptor = WeightedAverageChartDescriptor(points: [
            PocketTrendOverviewPoint(examName: "第一次段考", averageText: "85.5", average: KotlinDouble(value: 85.5), classRank: nil),
            PocketTrendOverviewPoint(examName: "期末考", averageText: "—", average: nil, classRank: nil)
        ], summary: "已公布一次段考").makeChartDescriptor()
        XCTAssertEqual(descriptor.series.first?.dataPoints.count, 1)
        XCTAssertEqual(descriptor.series.first?.dataPoints.first?.label, "85.5")
        XCTAssertEqual(descriptor.summary, "已公布一次段考")
    }

    func testGradeRotorsIncludeOnlyTheMatchingVisibleSubjects() {
        func subject(_ name: String, order: Int32, belowAverage: Bool, delta: Double?) -> PocketGradeSubjectItem {
            PocketGradeSubjectItem(
                order: order, name: name, scoreText: "", hasScore: true, score: 75,
                isFailing: false, isBelowAverage: belowAverage, hasClassAverage: true,
                classAverageText: "", diff: belowAverage ? -5 : 5, diffText: "",
                hasPreviousDelta: delta != nil, previousDelta: delta ?? 0, previousDeltaText: "", statusText: ""
            )
        }
        let visible = [
            subject("數學", order: 1, belowAverage: true, delta: 4),
            subject("英文", order: 2, belowAverage: false, delta: 0),
            subject("國文", order: 3, belowAverage: true, delta: nil),
            subject("地理", order: 4, belowAverage: false, delta: -2)
        ]
        XCTAssertEqual(GradeSubjectRotor.belowAverage.items(in: visible).map(\.name), ["數學", "國文"])
        XCTAssertEqual(GradeSubjectRotor.improved.items(in: visible).map(\.name), ["數學"])
    }

    func testExamLabelTapPicksWithinItsColumn() {
        let shown = chart([("數學", [0, 2]), ("英文", [0, 1, 2])])
        XCTAssertEqual(TrendLineChart.examColumn(at: 0.6, examCount: 3), 1)
        XCTAssertEqual(TrendLineChart.examColumn(at: -0.4, examCount: 3), 0)
        XCTAssertEqual(TrendLineChart.examColumn(at: 9, examCount: 3), 2)
        XCTAssertNil(TrendLineChart.examColumn(at: 0, examCount: 0))
        // Exam 1 has only 英文; in exam 2 both lines have a point and the highlighted one wins.
        XCTAssertEqual(TrendLineChart.point(inExam: 1, chart: shown, highlighted: nil)?.series, "英文")
        XCTAssertEqual(TrendLineChart.point(inExam: 2, chart: shown, highlighted: "英文")?.series, "英文")
        XCTAssertEqual(TrendLineChart.point(inExam: 2, chart: shown, highlighted: nil)?.series, "數學")
    }

    func testAMissClearsTheSelectionInAndroidOrder() {
        let near = TrendLineChart.Candidate(series: "數學", exam: 0, distance: 20)
        let label = (series: "英文", exam: Int32(2))
        // A point under the finger beats the label; a label beats a point only within the 32pt tolerance.
        XCTAssertEqual(TrendLineChart.resolve(nearest: .init(series: "數學", exam: 0, distance: 3), hitRadius: 4.2, labelPoint: label, bandPoint: nil)?.series, "數學")
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: label, bandPoint: nil)?.series, "英文")
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: nil, bandPoint: nil)?.series, "數學")
        // A label with no point and nothing within 32pt selects nothing, so the old selection is cleared.
        XCTAssertNil(TrendLineChart.resolve(nearest: .init(series: "數學", exam: 0, distance: 40), hitRadius: 4.2, labelPoint: nil, bandPoint: nil))
        XCTAssertNil(TrendLineChart.resolve(nearest: nil, hitRadius: 0, labelPoint: nil, bandPoint: nil))
        XCTAssertNil(TrendLineChart.point(inExam: 1, chart: chart([("數學", [0, 2])]), highlighted: nil))
    }

    @MainActor func testTermBandsSplitBetweenTerms() {
        let exams = ["114-上", "114-上", "114-下", "115-上"].map { PocketTrendExam(termLabel: $0, examName: "期末考") }
        XCTAssertEqual(TrendLineChart.termStarts(exams), [0, 2, 3])
        let xs: [CGFloat] = [10, 50, 90, 130]
        XCTAssertEqual(TrendLineChart.termBoundary(0, xs: xs, width: 160), 0)
        XCTAssertEqual(TrendLineChart.termBoundary(2, xs: xs, width: 160), 70)
        XCTAssertEqual(TrendLineChart.termBoundary(4, xs: xs, width: 160), 160)
    }

    func testASlantedLabelOverTheNextColumnSelectsItsOwnExam() {
        let pivot = CGPoint(x: 100, y: 200)
        let size = CGSize(width: 60, height: 14)
        // A point 10pt into the label's own frame, turned by the label's -36°.
        XCTAssertTrue(TrendLineChart.labelContains(CGPoint(x: 70.94, y: 229.77), pivot: pivot, size: size, index: 1))
        XCTAssertFalse(TrendLineChart.labelContains(CGPoint(x: 130, y: 229.77), pivot: pivot, size: size, index: 1))
        XCTAssertFalse(TrendLineChart.labelContains(CGPoint(x: 60, y: 207), pivot: pivot, size: size, index: 1), "the unrotated frame is not the label")

        let near = TrendLineChart.Candidate(series: "數學", exam: 0, distance: 20)
        let band = (series: "英文", exam: Int32(1))
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: (series: "國文", exam: 2), bandPoint: band)?.series, "國文")
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: nil, bandPoint: band)?.series, "數學", "a point within 32pt beats the band")
        XCTAssertEqual(TrendLineChart.resolve(nearest: nil, hitRadius: 0, labelPoint: nil, bandPoint: band)?.exam, 1)
    }
}
