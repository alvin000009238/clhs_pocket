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
}
