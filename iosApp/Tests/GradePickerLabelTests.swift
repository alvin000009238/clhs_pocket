import PocketShared
import XCTest
@testable import CLHSPocket

final class GradePickerLabelTests: XCTestCase {
    func testCompactTermUsesReportTitleEvenWhenExamValuesMatch() {
        let current = report(termTitle: "115 學年度 第 1 學期")
        let previous = report(termTitle: "114 學年度第 2 學期")
        XCTAssertEqual(current.examValue, previous.examValue)
        XCTAssertEqual(current.compactTermTitle, "115-上")
        XCTAssertEqual(previous.compactTermTitle, "114-下")
    }

    func testUnparseableTermRetainsFullTitle() {
        let fullTitle = "特別學期"
        XCTAssertEqual(report(termTitle: fullTitle).compactTermTitle, fullTitle)
    }

    private func report(termTitle: String) -> PocketGradeReport {
        PocketGradeReport(
            examValue: "期末考", examTitle: "期末考", termTitle: termTitle,
            averageText: "", totalText: "", deltaText: "", deltaSign: 0, classRankText: "",
            categoryRankText: "", classTopText: "", categoryTopText: "", strengths: [],
            weaknesses: [], subjects: [], trend: [], updatedAtText: "", isLoaded: true
        )
    }
}
