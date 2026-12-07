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
        drag.pointer.x = 160
        XCTAssertEqual(drag.reorder(in: repacked, scrollOffset: 0), 2)
        XCTAssertEqual(drag.order, ["wide", "small", "drag"])
    }

    func testContinuingPastTallerNeighborDoesNotUndoSwapWhileFingerIsInside() {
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
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.y = 245
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.y = 170
        XCTAssertEqual(drag.reorder(in: repacked, scrollOffset: 0), 0)
        XCTAssertEqual(drag.order, ["weather", "calendar"])
    }

    func testRowAboveCannotStealTargetWhileFingerIsOverBlockedCardOrGap() {
        let start = CGPoint(x: 110, y: 80)
        var drag = HomeWidgetDrag(
            id: "weather", order: ["above", "weather", "calendar"], index: 1,
            start: start, startPointer: start, pointer: CGPoint(x: 110, y: 175), windowPoint: .zero
        )
        let above = CGRect(x: 0, y: 0, width: 50, height: 140)
        let initial = [
            "above": above,
            "weather": CGRect(x: 60, y: 40, width: 100, height: 80),
            "calendar": CGRect(x: 60, y: 122, width: 200, height: 200),
        ]
        XCTAssertEqual(drag.reorder(in: initial, scrollOffset: 0), 2)
        let repacked = [
            "above": above,
            "calendar": CGRect(x: 60, y: 40, width: 200, height: 200),
            "weather": CGRect(x: 60, y: 350, width: 100, height: 80),
        ]
        drag.pointer.y = 195
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.x = 55
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        XCTAssertEqual(drag.order, ["above", "calendar", "weather"])
    }

    func testHalfWidthWidgetCanSwapBackByReenteringFullWidthNeighborsNewFrame() {
        var drag = HomeWidgetDrag(
            id: "half", order: ["half", "full"], index: 0,
            start: CGPoint(x: 200, y: 40), startPointer: CGPoint(x: 10, y: 25),
            pointer: CGPoint(x: 10, y: 250), windowPoint: .zero
        )
        let initial = [
            "half": CGRect(x: 0, y: 0, width: 400, height: 80),
            "full": CGRect(x: 0, y: 90, width: 800, height: 240),
        ]
        XCTAssertEqual(drag.reorder(in: initial, scrollOffset: 0), 1)
        let repacked = [
            "full": CGRect(x: 0, y: 0, width: 800, height: 240),
            "half": CGRect(x: 0, y: 250, width: 400, height: 80),
        ]
        drag.pointer.y = 230
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer.y = 245
        XCTAssertNil(drag.reorder(in: repacked, scrollOffset: 0))
        drag.pointer = CGPoint(x: 400, y: 120)
        XCTAssertEqual(drag.reorder(in: repacked, scrollOffset: 0), 0)
        XCTAssertEqual(drag.order, ["half", "full"])
    }
}
