import XCTest
@testable import CLHSPocket

final class HomeWidgetDragTests: XCTestCase {
    private func drag(centers: [CGPoint], from index: Int, grab: CGPoint? = nil) -> HomeWidgetDrag {
        let slots = HomeWidgetDragSlots(id: "drag", originIndex: index, candidates: [])
        slots.setCenters(centers.map(Optional.some))
        let start = centers[index]
        let pointer = grab ?? start
        return HomeWidgetDrag(
            id: "drag", index: index, initialScroll: 0, start: start,
            startPointer: pointer, pointer: pointer, windowPoint: .zero, slots: slots
        )
    }

    func testReorderUsesFixedSlotsWithoutMovingAgainUnderAStationaryPreview() {
        var drag = drag(centers: [
            CGPoint(x: 150, y: 50), CGPoint(x: 150, y: 160), CGPoint(x: 200, y: 160),
        ], from: 0)
        drag.pointer.y = 160
        XCTAssertEqual(drag.reorder(at: 0), 1)
        XCTAssertNil(drag.reorder(at: 0))
        drag.pointer.x = 178
        XCTAssertNil(drag.reorder(at: 0), "The next slot is only six points closer")
        drag.pointer.x = 200
        XCTAssertEqual(drag.reorder(at: 0), 2)
        XCTAssertEqual(drag.index, 2)
    }

    func testShortCardContinuesPastTallerNeighborAndSwapsBackAtItsOriginalSpot() {
        let grid = DashboardGrid(columns: 4, spacing: 10, rowUnit: 80)
        let width: CGFloat = 200
        let original = grid.frames(for: [
            CGRect(x: 0, y: 0, width: 4, height: 1),
            CGRect(x: 0, y: 1, width: 4, height: 2),
        ], width: width) { index, _ in index == 1 ? 240 : 80 }
        let moved = grid.frames(for: [
            CGRect(x: 0, y: 0, width: 4, height: 2),
            CGRect(x: 0, y: 2, width: 4, height: 1),
        ], width: width) { index, _ in index == 0 ? 240 : 80 }
        var drag = drag(centers: [
            CGPoint(x: original[0].midX, y: original[0].midY),
            CGPoint(x: moved[1].midX, y: moved[1].midY),
        ], from: 0)
        drag.pointer.y = 180
        XCTAssertEqual(drag.reorder(at: 0), 1)
        drag.pointer.y = 195
        XCTAssertTrue(moved[0].contains(drag.pointer))
        XCTAssertNil(drag.reorder(at: 0))
        drag.pointer.y = 190
        XCTAssertNil(drag.reorder(at: 0))
        XCTAssertEqual(drag.index, 1)
        drag.pointer = drag.startPointer
        XCTAssertTrue(moved[0].contains(drag.pointer))
        XCTAssertEqual(drag.reorder(at: 0), 0)
    }

    func testContinuingDownDoesNotSelectTheUpperRow() {
        var drag = drag(centers: [
            CGPoint(x: 75, y: 40), CGPoint(x: 110, y: 130), CGPoint(x: 110, y: 330),
        ], from: 1)
        drag.pointer.y = 240
        XCTAssertEqual(drag.reorder(at: 0), 2)
        drag.pointer.y = 260
        XCTAssertNil(drag.reorder(at: 0))
        drag.pointer = CGPoint(x: 55, y: 280)
        XCTAssertNil(drag.reorder(at: 0))
        XCTAssertEqual(drag.index, 2)
    }

    func testCoincidentSlotsUseFartherInsertionAndDoNotSwitchWhileHeld() {
        var drag = drag(centers: [
            CGPoint(x: 100, y: 40), CGPoint(x: 100, y: 130), CGPoint(x: 100, y: 130),
        ], from: 0)
        XCTAssertEqual(drag.reorder(at: 90), 2)
        XCTAssertNil(drag.reorder(at: 130))
    }

    func testHalfWidthCardCanSwapWithFullWidthCardAndSwapBack() {
        var drag = drag(centers: [
            CGPoint(x: 200, y: 40), CGPoint(x: 200, y: 290),
        ], from: 0, grab: CGPoint(x: 10, y: 25))
        drag.pointer.y = 250
        XCTAssertEqual(drag.reorder(at: 0), 1)
        drag.pointer.y = 230
        XCTAssertNil(drag.reorder(at: 0))
        drag.pointer.y = 245
        XCTAssertNil(drag.reorder(at: 0))
        drag.pointer = CGPoint(x: 400, y: 120)
        XCTAssertEqual(drag.reorder(at: 0), 0)
    }

    func testFullWidthPreviewOverLeftHalfCardSwapsEvenWithFingerInEmptySpace() {
        let grid = DashboardGrid(columns: 4, spacing: 10, rowUnit: 80)
        let wide = CGRect(x: 0, y: 0, width: 4, height: 1)
        let half = CGRect(x: 0, y: 0, width: 2, height: 1)
        let original = grid.frames(for: [wide, half.offsetBy(dx: 0, dy: 1)], width: 400) { _, _ in 80 }
        let swapped = grid.frames(for: [half, wide.offsetBy(dx: 0, dy: 1)], width: 400) { _, _ in 80 }
        let leftCard = original[1]
        var drag = drag(centers: [
            CGPoint(x: original[0].midX, y: original[0].midY),
            CGPoint(x: swapped[1].midX, y: swapped[1].midY),
        ], from: 0, grab: CGPoint(x: 385, y: 40))
        drag.pointer = CGPoint(x: 365, y: 130)
        XCTAssertFalse(leftCard.contains(drag.pointer))
        XCTAssertTrue(leftCard.contains(drag.center))
        XCTAssertEqual(drag.reorder(at: 0), 1)
    }
}
