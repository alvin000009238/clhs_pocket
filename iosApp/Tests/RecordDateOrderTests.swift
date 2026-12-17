import XCTest
@testable import CLHSPocket

final class RecordDateOrderTests: XCTestCase {
    func testSchoolDatesSortAcrossCalendarsWhileInvalidLabelsStayInInputOrder() {
        let labels = ["未提供", "民國115年10月21日（週三）", "2025-11-03", "115/2/30", "2026.12.1", "", "115/10/21"]
        XCTAssertEqual(
            RecordDateOrder.newestFirst(labels, date: { $0 }),
            ["2026.12.1", "民國115年10月21日（週三）", "115/10/21", "2025-11-03", "未提供", "115/2/30", ""]
        )
    }
}
