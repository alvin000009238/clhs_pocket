import XCTest

/// iPhone Duo screen tour; SHOT_DIR saves captures, ORIENT and APPEARANCE pick the pose.
@MainActor
final class DuoTourUITests: XCTestCase {
    private var app: XCUIApplication!
    private var orientation: UIDeviceOrientation {
        ProcessInfo.processInfo.environment["ORIENT"] == "landscape" ? .landscapeLeft : .portrait
    }

    override func setUp() async throws {
        continueAfterFailure = true
        app = XCUIApplication()
    }

    private func launch(onboarded: Bool = true, extra: [String] = []) {
        XCUIDevice.shared.orientation = orientation
        app.launchArguments = [
            "-disableTips",
            "-resetLocalState", "YES", "-hasCompletedOnboarding", onboarded ? "YES" : "NO", "-session", "demo",
            "-appearance", ProcessInfo.processInfo.environment["APPEARANCE"] ?? "system",
            "-demoClock", "2026-11-18T10:35", "-dataMode", "demo", "-lockAuth", "succeed",
            "-platform.liveActivity", "NO", "-demoPersonalEvents", "YES",
        ] + extra
        app.terminate()
        app.launch()
        // A process iOS prewarmed without these arguments shows the wrong onboarding state; relaunch it.
        let onboarding = app.buttons["onboarding-next"]
        if onboarded ? onboarding.waitForExistence(timeout: 2) : !onboarding.waitForExistence(timeout: 5) {
            app.terminate()
            app.launch()
        }
        sleep(1)
    }

    private func waitForAny(_ elements: [XCUIElement], timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        repeat {
            if elements.contains(where: \.exists) { return true }
            usleep(250_000)
        } while Date() < deadline
        return false
    }

    private func tab(_ title: String) -> XCUIElement {
        guard app.tabBars.firstMatch.waitForExistence(timeout: 2) else {
            let button = app.buttons[title].firstMatch
            _ = button.waitForExistence(timeout: 10)
            return button
        }
        let button = app.tabBars.buttons[title]
        for _ in 0..<4 where !button.waitForExistence(timeout: 2) || button.value as? String == "Collapsed" {
            let collapsed = app.tabBars.buttons.matching(NSPredicate(format: "value == %@", "Collapsed")).firstMatch
            if collapsed.exists { collapsed.tap() } else { app.swipeDown() }
        }
        return button
    }

    private func tap(_ element: XCUIElement, _ what: String) {
        guard element.waitForExistence(timeout: 6) else { XCTFail("missing \(what)"); return }
        for _ in 0..<5 where !element.isHittable { app.swipeUp(velocity: .slow) }
        element.tap()
        sleep(1)
    }

    private var backButton: XCUIElement? {
        [app.navigationBars.buttons["BackButton"], app.buttons["BackButton"]]
            .first(where: { $0.exists && $0.isHittable })
    }

    /// Pops one page; falls back to the edge swipe when no back button is reachable.
    private func back() {
        if let button = backButton {
            button.tap()
        } else {
            if let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] {
                try? app.debugDescription.write(toFile: dir + "/back-missing.txt", atomically: true, encoding: .utf8)
            }
            let edge = app.coordinate(withNormalizedOffset: CGVector(dx: 0.005, dy: 0.5))
            edge.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)))
        }
        sleep(1)
    }

    /// Pops until the tab's root page, never tapping root toolbar items such as grades-menu.
    private func backToRoot() {
        for _ in 0..<4 {
            guard let button = backButton else { return }
            button.tap()
            sleep(1)
        }
        XCTFail("still on a pushed page after 4 back taps")
    }

    private func rotate(_ to: UIDeviceOrientation) {
        XCUIDevice.shared.orientation = to
        sleep(2)
    }

    private var other: UIDeviceOrientation { orientation == .portrait ? .landscapeLeft : .portrait }

    func testTour() {
        launch()
        capture("01-home")
        app.swipeUp(); capture("02-home-lower"); app.swipeDown(); app.swipeDown()
        tap(app.buttons["home-edit"], "home-edit")
        capture("03-dashboard-editor")
        rotate(other); capture("03b-dashboard-editor-rotated"); rotate(orientation)
        XCTAssertTrue(app.buttons["dashboard-done"].exists, "editor survives rotation")
        tap(app.buttons["dashboard-cancel"], "dashboard-cancel")
        if app.buttons["dashboard-discard"].waitForExistence(timeout: 2) { app.buttons["dashboard-discard"].tap() }

        tab("課表").tap(); sleep(1); capture("10-schedule")
        app.swipeUp(); capture("11-schedule-lower"); app.swipeDown()
        tab("成績").tap(); sleep(1); capture("20-grades")
        if app.buttons["分析"].firstMatch.waitForExistence(timeout: 5) { app.buttons["分析"].firstMatch.tap() }
        tap(app.buttons["grades-simulator"], "simulator"); capture("21-simulator")
        rotate(other); capture("21b-simulator-rotated"); rotate(orientation)
        backToRoot()

        tab("校園").tap(); sleep(1); capture("30-campus")
        tap(app.buttons["campus-公告"], "公告"); capture("31-announcements")
        let announcement = app.buttons["announcement-45055"]
        for _ in 0..<10 where !announcement.exists { app.swipeUp() }
        tap(announcement, "row"); capture("32-announcement-detail")
        backToRoot()
        tap(app.buttons["campus-行事曆"], "行事曆"); capture("33-calendar")
        rotate(other); capture("33b-calendar-rotated"); rotate(orientation)
        app.buttons["calendar-mode-agenda"].tap(); sleep(1); capture("34-agenda")
        app.buttons["calendar-mode-month"].tap(); sleep(1)
        tap(app.buttons["calendar-add"], "calendar-add")
        let title = app.textFields.firstMatch
        if title.waitForExistence(timeout: 3) { title.tap(); title.typeText("旋轉測試") }
        capture("35-editor")
        rotate(other); capture("35b-editor-rotated")
        XCTAssertEqual(app.textFields.firstMatch.value as? String, "旋轉測試", "editor text survives rotation")
        rotate(orientation)
        app.buttons["editor-cancel"].tap()
        if app.buttons["editor-discard"].waitForExistence(timeout: 2) { app.buttons["editor-discard"].firstMatch.tap() }
        XCTAssertTrue(title.waitForNonExistence(timeout: 10), "the calendar editor closes after discarding")
        let calendarBack = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            self.backButton != nil
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [calendarBack], timeout: 5), .completed, "the calendar back button returns")
        backToRoot()
        tap(app.buttons["campus-出缺勤"], "出缺勤")
        XCTAssertTrue(app.buttons["records-semester"].waitForExistence(timeout: 5))
        capture("36-attendance"); backToRoot()

        tap(app.buttons["personal-button"].firstMatch, "personal"); capture("40-personal")
        rotate(other); capture("40b-personal-rotated"); rotate(orientation)
        // 個人 is a sheet: its rows scroll inside it, and 完成 closes it.
        let notifications = app.buttons["settings-通知"]
        for _ in 0..<6 where !notifications.isHittable { app.scrollViews.firstMatch.swipeUp(velocity: .slow) }
        tap(notifications, "通知"); capture("41-settings")
        back()
        let done = app.buttons["完成"].firstMatch
        XCTAssertTrue(done.waitForExistence(timeout: 5), "個人 sheet shows 完成")
        done.tap()
        XCTAssertTrue(done.waitForNonExistence(timeout: 5), "完成 closes the 個人 sheet")
        XCTAssertTrue(app.buttons["personal-button"].firstMatch.isHittable, "tab root is reachable after 完成")
    }

    func testOnboardingLoginAndLock() {
        launch(onboarded: false)
        capture("50-onboarding")
        tap(app.buttons["onboarding-next"], "next"); tap(app.buttons["onboarding-next"], "next")
        let skip = app.buttons["onboarding-notifications-skip"]
        let proceed = app.buttons["onboarding-notifications-continue"]
        XCTAssertTrue(waitForAny([skip, proceed], timeout: 6), "notifications shows an action for the system permission state")
        tap(skip.exists ? skip : proceed, "leave notifications")
        capture("51-onboarding-account")
        tap(app.buttons["onboarding-login"], "login"); capture("52-login")
        rotate(other); capture("52b-login-rotated"); rotate(orientation)
        // A process iOS prewarmed without the launch arguments shows the school login (關閉) instead of the demo form (取消).
        let cancel = app.buttons["取消"].firstMatch
        let close = app.buttons["關閉"].firstMatch
        XCTAssertTrue(waitForAny([cancel, close], timeout: 10), "login sheet shows a close control")
        (cancel.exists ? cancel : close).tap()
        XCTAssertTrue(app.buttons["onboarding-login"].waitForExistence(timeout: 5), "closing the login returns to onboarding")
        launch(extra: ["-appLockEnabled", "YES", "-lockAuth", "manual"])
        capture("53-lock")
    }

    /// Fold and unfold mid-session. XCTest cannot change the iPhone Duo pose, so the test hands off
    /// to the host: it writes `ready-<step>` into POSE_DIR and waits for `go-<step>`, which the host
    /// creates after switching the pose in Device Hub.
    func testFoldTransitionsKeepState() throws {
        guard let poseDir = ProcessInfo.processInfo.environment["POSE_DIR"] else {
            throw XCTSkip("needs POSE_DIR and a host that changes the iPhone Duo pose")
        }
        func handOff(_ step: String) {
            FileManager.default.createFile(atPath: poseDir + "/ready-" + step, contents: nil)
            let go = poseDir + "/go-" + step
            let deadline = Date().addingTimeInterval(240)
            while !FileManager.default.fileExists(atPath: go) && Date() < deadline { sleep(1) }
            XCTAssertTrue(FileManager.default.fileExists(atPath: go), "the host never changed the pose for \(step)")
            sleep(3)
        }
        launch()

        tab("校園").tap()
        tap(app.buttons["campus-行事曆"], "行事曆")
        tap(app.buttons["calendar-add"], "calendar-add")
        let title = app.textFields["editor-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        title.tap(); title.typeText("摺疊測試")
        capture("60-editor-start")
        for step in ["editor-1", "editor-2"] {
            handOff(step)
            capture("61-" + step)
            XCTAssertEqual(app.textFields["editor-title"].value as? String, "摺疊測試", "the editor lost its input at \(step)")
        }
        app.buttons["editor-cancel"].tap()
        if app.buttons["editor-discard"].firstMatch.waitForExistence(timeout: 3) { app.buttons["editor-discard"].firstMatch.tap() }

        tab("成績").tap()
        if app.buttons["分析"].firstMatch.waitForExistence(timeout: 5) { app.buttons["分析"].firstMatch.tap() }
        tap(app.buttons["grades-simulator"], "simulator")
        let slider = app.sliders["simulator-slider-0"]
        XCTAssertTrue(slider.waitForExistence(timeout: 5))
        slider.adjust(toNormalizedSliderPosition: 1)
        let adjusted = slider.value as? String
        capture("62-simulator-start")
        for step in ["simulator-1", "simulator-2"] {
            handOff(step)
            capture("63-" + step)
            XCTAssertTrue(app.buttons["simulator-reset"].isEnabled, "the simulated scores were lost at \(step)")
            XCTAssertEqual(app.sliders["simulator-slider-0"].value as? String, adjusted)
            XCTAssertTrue(app.staticTexts["模擬平均"].exists, "the simulator left the navigation stack at \(step)")
        }
    }

    private func capture(_ name: String) {
        _ = app.wait(for: .runningForeground, timeout: 5)
        // XCUIScreen.main is the outer display on iPhone Duo; it is dark while the device is open.
        let shot = app.windows.firstMatch.screenshot()
        let attachment = XCTAttachment(screenshot: shot); attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
        if let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            try? shot.pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
        }
    }
}
