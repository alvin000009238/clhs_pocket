import XCTest

/// Links with identifiers, Quick Actions and hardware keyboard shortcuts.
@MainActor
final class SystemIntegrationUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
    }

    private func launch(lockAuth: String = "succeed", extra: [String] = []) {
        app.launchArguments = [
            "-resetLocalState", "YES", "-hasCompletedOnboarding", "YES", "-session", "demo",
            "-appearance", ProcessInfo.processInfo.environment["APPEARANCE"] ?? "system",
            "-demoClock", "2026-11-18T10:35", "-dataMode", "demo", "-lockAuth", lockAuth,
            "-platform.liveActivity", "NO",
        ] + extra
        if let size = ProcessInfo.processInfo.environment["CONTENT_SIZE"], !size.isEmpty {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", size]
        }
        app.terminate()
        app.launch()
        // The first launch after install can reuse a process iOS prewarmed without these arguments.
        if app.buttons["onboarding-next"].waitForExistence(timeout: 2) { app.terminate(); app.launch() }
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func showsExam(_ title: String) -> Bool {
        let picker = app.descendants(matching: .any)["exam-picker"]
        return waitUntil { picker.exists && (picker.value as? String ?? "").contains(title) }
    }

    private func waitUntil(timeout: TimeInterval = 10, _ condition: @escaping () -> Bool) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in condition() }, object: nil)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }

    private func capture(_ name: String) {
        _ = app.wait(for: .runningForeground, timeout: 5)
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        if let directory = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            let idiom = UIDevice.current.userInterfaceIdiom == .pad ? "pad" : "phone"
            let suffix = ProcessInfo.processInfo.environment["APPEARANCE"] ?? "light"
            try? FileManager.default.createDirectory(atPath: directory, withIntermediateDirectories: true)
            try? XCUIScreen.main.screenshot().pngRepresentation.write(
                to: URL(fileURLWithPath: directory).appendingPathComponent("b-\(name)-\(idiom)-\(suffix).png")
            )
        }
    }

    func testAnnouncementLinkOpensThatAnnouncement() {
        launch()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://announcement/45072")!)
        XCTAssertTrue(element(containing: "圖書館閉館時間異動").waitForExistence(timeout: 10))
        capture("announcement-link")
    }

    func testExamLinkOpensThatExam() {
        launch()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://grades/113_2_E1")!)
        XCTAssertTrue(showsExam("第一次段考"))
        capture("exam-link")
    }

    func testProtectedLinkWaitsForTheAppLock() {
        launch(lockAuth: "manual", extra: ["-appLockEnabled", "YES"])
        let unlock = app.buttons["lock-unlock"]
        XCTAssertTrue(unlock.waitForExistence(timeout: 10))
        XCUIDevice.shared.system.open(URL(string: "clhspocket://grades/113_2_E1")!)
        let open = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.buttons["Open"]
        if open.waitForExistence(timeout: 2) { open.tap() }
        XCTAssertTrue(unlock.waitForExistence(timeout: 5), "the link does not open behind the lock")
        capture("protected-link-locked")
        XCTAssertTrue(waitUntil(timeout: 20) {
            if unlock.exists, unlock.isHittable { unlock.tap() }
            return !unlock.exists
        }, "the lock screen never unlocked")
        guard showsExam("第一次段考") else {
            capture("protected-link-failed-after-unlock")
            print(app.debugDescription)
            return XCTFail("the link opens that exam after unlocking")
        }
        capture("protected-link-unlocked")
    }

    func testNewPersonalEventLinkOpensTheEditor() {
        launch()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://calendar/new")!)
        XCTAssertTrue(app.navigationBars["新增行程"].waitForExistence(timeout: 10))
        capture("new-event-link")
    }

    func testLinkAsksBeforeDiscardingAnUnsavedEvent() {
        launch()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://calendar/new")!)
        let field = app.textFields["editor-title"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText("草稿")
        XCTAssertTrue(waitUntil { field.value as? String == "草稿" })

        // 繼續編輯 keeps the draft and drops the link.
        XCUIDevice.shared.system.open(URL(string: "clhspocket://grades")!)
        let discard = app.buttons["editor-discard"].firstMatch
        XCTAssertTrue(discard.waitForExistence(timeout: 10), "a link closed an editor with unsaved changes without asking")
        capture("link-discard-prompt")
        // A compact confirmation drops its cancel button; tapping outside it is 繼續編輯.
        let keep = app.buttons["editor-keep"].firstMatch
        let outside = app.otherElements["PopoverDismissRegion"].firstMatch
        for _ in 0..<3 where discard.exists {
            sleep(1)
            if keep.exists, keep.isHittable {
                keep.tap()
            } else if outside.exists {
                outside.tap()
            } else {
                app.navigationBars["新增行程"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            }
            _ = waitUntil(timeout: 3) { !discard.exists }
        }
        XCTAssertTrue(waitUntil { !discard.exists })
        XCTAssertEqual(field.value as? String, "草稿")
        XCTAssertFalse(app.descendants(matching: .any)["exam-picker"].exists)

        // 捨棄變更 closes the editor, then follows the link.
        XCUIDevice.shared.system.open(URL(string: "clhspocket://grades")!)
        XCTAssertTrue(discard.waitForExistence(timeout: 10))
        discard.tap()
        XCTAssertTrue(waitUntil { !field.exists })
        XCTAssertTrue(app.descendants(matching: .any)["exam-picker"].waitForExistence(timeout: 10))
    }

    func testQuickActionOpensTheNewEventEditor() throws {
        launch()
        XCUIDevice.shared.press(.home)
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        // A placed widget carries the app's name too; long-pressing it opens the widget menu instead.
        let icon = springboard.icons.matching(NSPredicate(format: "identifier == %@ AND NOT (value == %@)", "壢中 Pocket", "Widget")).firstMatch
        guard icon.waitForExistence(timeout: 5) else { throw XCTSkip("the app icon is not on the first Home Screen page") }
        // Right after the Home press, SpringBoard can still be settling and drop the long press.
        let action = springboard.buttons["新增個人行程"].firstMatch
        for _ in 0..<3 {
            icon.press(forDuration: 1.2)
            if action.waitForExistence(timeout: 5) { break }
            XCUIDevice.shared.press(.home)
            _ = icon.waitForExistence(timeout: 5)
        }
        XCTAssertTrue(action.exists, "long-pressing the app icon shows the quick actions")
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = "quick-actions"
        shot.lifetime = .keepAlways
        add(shot)
        if let directory = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            let idiom = UIDevice.current.userInterfaceIdiom == .pad ? "pad" : "phone"
            try? XCUIScreen.main.screenshot().pngRepresentation.write(
                to: URL(fileURLWithPath: directory).appendingPathComponent("b-quick-actions-\(idiom)-\(ProcessInfo.processInfo.environment["APPEARANCE"] ?? "light").png")
            )
        }
        action.tap()
        XCTAssertTrue(app.navigationBars["新增行程"].waitForExistence(timeout: 10))
    }

    func testKeyboardShortcutsSwitchTabsAndWeeks() throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad, "the menu-bar shortcuts are an iPad feature")
        launch()
        XCTAssertTrue(app.buttons["home-edit"].waitForExistence(timeout: 10))
        app.typeKey("2", modifierFlags: .command)
        let weekRange = app.buttons["schedule-range"]
        XCTAssertTrue(weekRange.waitForExistence(timeout: 10))
        let before = weekRange.label
        app.typeKey(.rightArrow, modifierFlags: .command)
        XCTAssertTrue(weekRange.wait(for: \.label, toEqual: "11/23–11/27，第 18 週", timeout: 5), "Week didn't advance from \(before)")
        capture("keyboard-next-week")
        app.typeKey("n", modifierFlags: .command)
        XCTAssertTrue(app.navigationBars["新增行程"].waitForExistence(timeout: 10))
    }
}
