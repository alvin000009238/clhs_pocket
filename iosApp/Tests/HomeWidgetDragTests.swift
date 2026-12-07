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

    func testContinuingPastTallerNeighborDoesNotUndoSwapUntilDragReverses() {
        let start = CGPoint(x: 100, y: 40)
        var drag = HomeWidgetDrag(
            id: "weather", order: ["weather", "calendar"], index: 0,
            start: start, startPointer: start, pointer: CGPoint(x: 100, y: 170), windowPoint: .zero
        )
        let initial = [
            "weather": CGRect(x: 0, y: 0, width: 200, height: 80),
            "calendar": CGRect(x: 0, y: 90, width: 200, height: 240),
        ]
        XCTAssertEqual(drag.reorder(in: initial, scrollOffset: 0), 1)
        let repacked = [
            "calendar": CGRect(x: 0, y: 0, width: 200, height: 240),
            "weather": CGRect(x: 0, y: 250, width: 200, height: 80),
        ]
        drag.pointer.y = 195
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.y = 190
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        XCTAssertEqual(drag.order, ["calendar", "weather"])

        drag.pointer.y = 175
        XCTAssertEqual(drag.reorder(in: repacked, scrollOffset: 0), 0)
        XCTAssertEqual(drag.order, ["weather", "calendar"])
    }
}
