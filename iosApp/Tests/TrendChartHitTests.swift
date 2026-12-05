import XCTest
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
        XCTAssertEqual(TrendLineChart.resolve(nearest: .init(series: "數學", exam: 0, distance: 3), hitRadius: 4.2, labelPoint: label)?.series, "數學")
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: label)?.series, "英文")
        XCTAssertEqual(TrendLineChart.resolve(nearest: near, hitRadius: 4.2, labelPoint: nil)?.series, "數學")
        // A label with no point and nothing within 32pt selects nothing, so the old selection is cleared.
        XCTAssertNil(TrendLineChart.resolve(nearest: .init(series: "數學", exam: 0, distance: 40), hitRadius: 4.2, labelPoint: nil))
        XCTAssertNil(TrendLineChart.resolve(nearest: nil, hitRadius: 0, labelPoint: nil))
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
}
