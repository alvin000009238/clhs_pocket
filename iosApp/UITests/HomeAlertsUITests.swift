import XCTest

/// The floating course and grade alert stack on 首頁, matching Android's overview alert panel.
@MainActor
final class HomeAlertsUITests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
    }

    private func launch(session: String = "demo", contentSize: String? = nil) {
        let appearance = ProcessInfo.processInfo.environment["APPEARANCE"] ?? "light"
        app.launchArguments = [
            "-disableTips",
            "-appearance", appearance,
            "-resetLocalState", "YES", "-hasCompletedOnboarding", "YES", "-session", session,
            "-dataMode", "demo", "-demoClock", "2026-11-18T10:35", "-lockAuth", "succeed",
            "-platform.liveActivity", "NO",
        ]
        if let contentSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", contentSize]
        }
        // Xcode can pre-launch the app with only the scheme's arguments (see PocketShellUITests).
        app.terminate()
        app.launch()
        if app.buttons["onboarding-next"].exists {
            app.terminate()
            app.launch()
        }
        XCTAssertFalse(app.buttons["onboarding-next"].exists, "launch arguments were not applied")
        // Hidden alerts are scene state, which a relaunch restores.
        if session == "demo", bell.waitForExistence(timeout: 5) { bell.tap() }
    }

    private var panel: XCUIElement { app.descendants(matching: .any).matching(identifier: "home-alerts").firstMatch }
    private var control: XCUIElement { app.buttons["home-alerts-stack"] }
    private var bell: XCUIElement { app.buttons["home-alerts-bell"] }
    private var cards: XCUIElementQuery { app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'home-alert-'")) }

    func testStackHideRestoreAndOpen() throws {
        launch()
        XCTAssertTrue(control.waitForExistence(timeout: 10), "a signed-in student sees the alert stack")
        XCTAssertTrue(control.label.hasPrefix("展開另外"), "alerts start stacked, as on Android")
        let stackedFrame = control.frame
        XCTAssertGreaterThanOrEqual(stackedFrame.width, 44)
        XCTAssertGreaterThanOrEqual(stackedFrame.height, 44)
        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "顯示較少", timeout: 3))
        XCTAssertGreaterThan(control.frame.width, stackedFrame.width)
        XCTAssertEqual(control.frame.maxX, stackedFrame.maxX, accuracy: 1)
        let count = cards.count
        XCTAssertGreaterThan(count, 1)
        XCTAssertFalse(bell.exists)

        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "展開另外 \(count - 1) 則通知", timeout: 3))
        panel.swipeDown()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "顯示較少", timeout: 3), "dragging down expands the stack")

        cards.element(boundBy: 0).swipeLeft()
        XCTAssertTrue(bell.waitForExistence(timeout: 3))
        XCTAssertEqual(bell.label, "有 1 則通知已隱藏")
        XCTAssertEqual(cards.count, count - 1)

        bell.tap()
        XCTAssertTrue(bell.waitForNonExistence(timeout: 3))
        XCTAssertEqual(cards.count, count)

        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "展開另外 \(count - 1) 則通知", timeout: 3))
        cards.element(boundBy: 0).swipeRight()
        XCTAssertTrue(bell.waitForExistence(timeout: 3), "swiping the front of a stack hides the whole stack")
        XCTAssertEqual(bell.label, "有 \(count) 則通知已隱藏")
        XCTAssertFalse(panel.exists)

        bell.tap()
        XCTAssertTrue(control.waitForExistence(timeout: 3))
        app.buttons["home-edit"].tap()
        XCTAssertTrue(control.waitForNonExistence(timeout: 3), "the stack is hidden while editing the layout")
        app.buttons["dashboard-done"].tap()
        XCTAssertTrue(control.waitForExistence(timeout: 5))

        let grade = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'home-alert-grade'")).firstMatch
        XCTAssertTrue(grade.exists)
        grade.tap()
        // iPad shows the tabs in a top bar, not a tab bar.
        let grades = app.tabBars.firstMatch.exists ? app.tabBars.buttons["成績"] : app.buttons["成績"].firstMatch
        XCTAssertTrue(grades.wait(for: \.isSelected, toEqual: true, timeout: 5))
    }

    func testExpandedListShowsTheWholeFirstAlertAtMaximumTextSize() {
        XCUIDevice.shared.orientation = .portrait
        launch(contentSize: "UICTContentSizeCategoryAccessibilityXXXL")
        XCTAssertTrue(control.waitForExistence(timeout: 10))
        let first = cards.firstMatch
        let firstCardHeight = first.frame.height
        XCTAssertGreaterThan(firstCardHeight, 44)
        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "顯示較少", timeout: 3))
        let list = panel.scrollViews.firstMatch
        XCTAssertTrue(list.exists)
        XCTAssertGreaterThanOrEqual(list.frame.height + 1, firstCardHeight)
        XCTAssertTrue(list.frame.insetBy(dx: -1, dy: -1).contains(first.frame))
        XCTAssertLessThanOrEqual(first.frame.maxY, control.frame.minY + 1)
        if let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            try? app.windows.firstMatch.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/expanded.png"))
        }
    }

    func testBellRestoresAHiddenBackCard() throws {
        launch()
        XCTAssertTrue(control.waitForExistence(timeout: 10))
        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "顯示較少", timeout: 3))
        let count = cards.count
        cards.element(boundBy: 1).swipeLeft()
        XCTAssertTrue(bell.waitForExistence(timeout: 3))
        bell.tap()
        XCTAssertTrue(bell.waitForNonExistence(timeout: 3))
        XCTAssertEqual(cards.count, count, "the bell restores every hidden alert")
    }

    func testGuestSeesNoAlerts() throws {
        launch(session: "guest")
        XCTAssertTrue(app.buttons["home-edit"].waitForExistence(timeout: 10))
        XCTAssertFalse(panel.exists)
        XCTAssertFalse(bell.exists)
    }

    func testDiagonalDismissDoesNotAlsoCollapseTheAlertList() {
        launch()
        XCTAssertTrue(control.waitForExistence(timeout: 10))
        control.tap()
        XCTAssertTrue(control.wait(for: \.label, toEqual: "顯示較少", timeout: 3))
        let count = cards.count
        guard count > 2 else { XCTFail("Need at least three demo alerts"); return }
        let card = cards.element(boundBy: 1)
        let list = panel.scrollViews.firstMatch
        let window = app.windows.firstMatch
        let visible = card.frame.intersection(list.frame).intersection(window.frame)
        guard visible.height >= 44 else { XCTFail("The second alert is not reachable"); return }
        let start = window.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0)).withOffset(
            CGVector(dx: visible.minX - window.frame.minX + visible.width * 0.15,
                     dy: visible.midY - window.frame.minY)
        )
        let end = start.withOffset(CGVector(dx: visible.width * 0.58, dy: -40))
        start.press(forDuration: 0.05, thenDragTo: end)
        XCTAssertTrue(bell.waitForExistence(timeout: 3))
        XCTAssertEqual(bell.label, "有 1 則通知已隱藏")
        XCTAssertEqual(cards.count, count - 1)
        XCTAssertEqual(control.label, "顯示較少")
    }

    /// Expanded, stacked and one hidden with the bell, for side-by-side comparison with Android.
    func testCaptureStates() throws {
        guard let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] else { throw XCTSkip("needs SHOT_DIR") }
        func capture(_ name: String) {
            sleep(1)
            try? app.windows.firstMatch.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/" + name + ".png"))
        }
        launch()
        XCTAssertTrue(control.waitForExistence(timeout: 10))
        capture("stacked")
        control.tap()
        capture("expanded")
        cards.element(boundBy: 1).swipeLeft()
        XCTAssertTrue(bell.waitForExistence(timeout: 3))
        capture("hidden-bell")
        bell.tap()
    }
}
