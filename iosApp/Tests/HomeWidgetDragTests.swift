import XCTest
@testable import CLHSPocket

final class HomeWidgetDragTests: XCTestCase {
    func testReorderUsesRepackedFramesWithoutMovingAgainUnderAStationaryFinger() {
        func frame(_ x: CGFloat, _ y: CGFloat) -> CGRect {
            CGRect(x: x - 20, y: y - 20, width: 40, height: 40)
        }
        let start = CGPoint(x: 150, y: 50)
        var drag = HomeWidgetDrag(
            id: "drag", order: ["drag", "wide", "small"], index: 0,
            start: start, startPointer: start, pointer: CGPoint(x: 150, y: 160), windowPoint: .zero
        )
        XCTAssertEqual(drag.reorder(in: ["drag": frame(150, 50), "wide": frame(150, 160), "small": frame(250, 270)], scrollOffset: 0), 1)
        let repacked = ["wide": frame(150, 50), "drag": frame(50, 160), "small": frame(150, 160)]
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.x = 175
        XCTAssertEqual(drag.reorder(in: repacked, scrollOffset: 0), 2)
        XCTAssertEqual(drag.order, ["wide", "small", "drag"])
    }
}
