import XCTest

/// Walks the app against the shared demo data and records a screenshot of
/// every screen for visual review.
@MainActor
final class PocketShellUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
    }

    private func launch(onboarded: Bool, session: String, dataMode: String = "demo", lockAuth: String = "succeed", extra: [String] = []) {
        app.launchArguments = [
            "-disableTips",
            "-resetLocalState", "YES",
            "-hasCompletedOnboarding", onboarded ? "YES" : "NO",
            "-session", session,
            // TEST_RUNNER_APPEARANCE=dark reruns the flows for the dark-mode screenshots.
            "-appearance", ProcessInfo.processInfo.environment["APPEARANCE"] ?? "system",
            "-demoClock", "2026-11-18T10:35",
            "-dataMode", dataMode,
            "-lockAuth", lockAuth,
            "-privacyDiagnostics", "YES",
            // A Live Activity outlives the app and makes the system relaunch it, which races the
            // unit-test host that the same scheme starts afterwards.
            "-platform.liveActivity", "NO",
        ] + extra
        // Optional Dynamic Type pass, e.g. TEST_RUNNER_CONTENT_SIZE=UICTContentSizeCategoryAccessibilityXL.
        if let size = ProcessInfo.processInfo.environment["CONTENT_SIZE"], !size.isEmpty {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", size]
        }
        // Xcode can pre-launch the app in the background with only the scheme's arguments;
        // end that process so this launch really starts with the arguments above.
        app.terminate()
        app.launch()
        // The first test of a run can attach to the process Xcode pre-launched with only the scheme's
        // arguments, which shows onboarding at the default text size. That process ignored this
        // launch, so start a fresh one and require the arguments to take effect this time.
        if onboarded, app.buttons["onboarding-next"].exists {
            XCTContext.runActivity(named: "Relaunch: the running process did not receive the launch arguments") { _ in
                app.terminate()
                app.launch()
            }
            XCTAssertFalse(app.buttons["onboarding-next"].exists, "launch arguments were not applied")
        }
    }

    /// iPad only: the same screen on the wider landscape grid, then back to portrait.
    private func captureLandscapeOnPad(_ name: String) {
        guard UIDevice.current.userInterfaceIdiom == .pad else { return }
        let window = app.windows.firstMatch
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(waitUntil { window.frame.width > window.frame.height }, "the window never rotated to landscape")
        capture(name)
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(waitUntil { window.frame.height > window.frame.width }, "the window never rotated back to portrait")
    }

    func testOnboardingKeepsAppearanceAndShowsNotificationConfirmation() {
        launch(onboarded: false, session: "demo")
        let next = app.buttons["onboarding-next"]
        XCTAssertTrue(next.waitForExistence(timeout: 10))
        capture("01-onboarding-welcome")
        next.tap()
        let dark = app.buttons["onboarding-appearance-dark"]
        XCTAssertTrue(dark.waitForExistence(timeout: 5))
        capture("01b-onboarding-appearance")
        dark.tap()
        next.tap()
        let allow = app.buttons["onboarding-notifications-allow"]
        XCTAssertTrue(allow.waitForExistence(timeout: 5))
        capture("01c-onboarding-notifications-dark")
        allow.tap()
        let proceed = app.buttons["onboarding-notifications-continue"]
        XCTAssertTrue(proceed.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["已開啟通知"].exists)
        proceed.tap()
        XCTAssertTrue(app.buttons["onboarding-login"].waitForExistence(timeout: 5))
        capture("01d-onboarding-account-dark")
        app.buttons["上一步"].tap()
        XCTAssertTrue(proceed.waitForExistence(timeout: 5))
        app.buttons["上一步"].tap()
        XCTAssertTrue(dark.waitForExistence(timeout: 5))
        XCTAssertTrue(dark.isSelected)
    }

    func testOnboardingReplayKeepsAppNotificationsOffWithSystemPermission() {
        launch(onboarded: true, session: "demo", dataMode: "live", extra: ["-developerEnabled", "YES"])
        let personal = app.buttons["personal-button"].firstMatch
        XCTAssertTrue(personal.waitForExistence(timeout: 10))
        personal.tap()
        open("settings-通知")

        let master = app.switches["notifications-master"]
        XCTAssertTrue(master.waitForExistence(timeout: 5))
        XCTAssertEqual(master.value as? String, "0")
        master.tap()
        if master.value as? String == "0", master.isEnabled {
            master.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        }
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.alerts.buttons.matching(
            NSPredicate(format: "label IN %@", ["Allow", "允許"])
        ).firstMatch
        if allow.waitForExistence(timeout: 3) { allow.tap() }
        XCTAssertTrue(waitUntil(timeout: 5) { master.value as? String == "1" })
        toggle("notifications-master")
        app.navigationBars.buttons.firstMatch.tap()

        open("settings-開發者選項")
        open("developer-replay-onboarding")
        let next = app.buttons["onboarding-next"]
        XCTAssertTrue(next.waitForExistence(timeout: 5))
        next.tap()
        XCTAssertTrue(app.buttons["onboarding-appearance-system"].waitForExistence(timeout: 5))
        next.tap()
        let skip = app.buttons["onboarding-notifications-skip"]
        XCTAssertTrue(skip.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["已開啟通知"].exists)
        skip.tap()
        XCTAssertTrue(app.buttons["onboarding-demo"].waitForExistence(timeout: 5))
        app.buttons["onboarding-demo"].tap()
        XCTAssertTrue(personal.waitForExistence(timeout: 5))
        personal.tap()
        open("settings-通知")
        XCTAssertTrue(master.waitForExistence(timeout: 5))
        XCTAssertEqual(master.value as? String, "0")
    }

    func testOnboardingRestoresAppearanceScrollAtAccessibilitySize() {
        if UIDevice.current.userInterfaceIdiom == .pad { XCUIDevice.shared.orientation = .landscapeLeft }
        defer { XCUIDevice.shared.orientation = .portrait }
        launch(onboarded: false, session: "demo", extra: [
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL",
            "-platform.notificationsEnabled", "NO",
        ])
        let next = app.buttons["onboarding-next"]
        XCTAssertTrue(next.waitForExistence(timeout: 10))
        capture("onboarding-ax-welcome")
        next.tap()
        let appearance = app.buttons["onboarding-appearance-dark"]
        XCTAssertTrue(appearance.waitForExistence(timeout: 5))
        let initialY = appearance.frame.minY
        app.scrollViews.firstMatch.swipeUp()
        let scrolledY = appearance.frame.minY
        XCTAssertLessThan(scrolledY, initialY - 30, "the appearance step must actually scroll at this text size")
        capture("onboarding-ax-appearance")
        next.tap()
        let allow = app.buttons["onboarding-notifications-allow"]
        XCTAssertTrue(allow.waitForExistence(timeout: 5))
        capture("onboarding-ax-notifications")
        app.buttons["onboarding-notifications-skip"].tap()
        XCTAssertTrue(app.buttons["onboarding-login"].waitForExistence(timeout: 5))
        capture("onboarding-ax-account")
        app.buttons["上一步"].tap()
        app.buttons["上一步"].tap()
        XCTAssertTrue(waitUntil { appearance.exists && abs(appearance.frame.minY - scrolledY) <= 2 })
    }

    func testHomeClockDocksWhileScrolling() {
        let orientation: UIDeviceOrientation = UIDevice.current.userInterfaceIdiom == .pad ? .landscapeLeft : .portrait
        defer { XCUIDevice.shared.orientation = .portrait }
        XCUIDevice.shared.orientation = orientation
        launch(onboarded: true, session: "demo")
        let window = app.windows.firstMatch
        XCTAssertTrue(waitUntil { (window.frame.width > window.frame.height) == (orientation == .landscapeLeft) })
        let compactClock = app.staticTexts["home-compact-clock"]
        let home = app.scrollViews.firstMatch
        XCTAssertTrue(app.buttons["home-edit"].waitForExistence(timeout: 10))
        let date = app.descendants(matching: .any)["home-greeting"].firstMatch
        capture("layout-home-date")
        XCTAssertTrue(date.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(date.label.contains("11 月 18 日"), date.label)
        XCTAssertTrue(date.label.contains("星期三"), date.label)
        XCTAssertFalse(compactClock.exists)
        home.swipeUp()
        XCTAssertTrue(compactClock.waitForExistence(timeout: 5))
        XCTAssertGreaterThanOrEqual(compactClock.frame.width, 42, "The docked clock must have room for all four digits.")
        home.swipeDown(velocity: .fast)
        XCTAssertTrue(waitUntil { !compactClock.exists })
    }

    func testGuestFirstShellAndFourIndependentStacks() {
        launch(onboarded: false, session: "guest")
        XCTAssertTrue(app.staticTexts["校園生活需要的資訊，都在這裡。"].waitForExistence(timeout: 10))
        capture("01-onboarding-welcome")
        app.buttons["onboarding-next"].tap()
        XCTAssertTrue(app.buttons["onboarding-appearance-dark"].waitForExistence(timeout: 5))
        capture("01b-onboarding-appearance")
        app.buttons["onboarding-next"].tap()
        XCTAssertTrue(app.buttons["onboarding-notifications-skip"].waitForExistence(timeout: 5))
        capture("01c-onboarding-notifications")
        app.buttons["onboarding-notifications-skip"].tap()
        XCTAssertTrue(app.buttons["onboarding-guest"].waitForExistence(timeout: 5))
        capture("01d-onboarding-account")

        // The login form rejects unknown credentials and accepts the demo account.
        app.buttons["onboarding-login"].tap()
        XCTAssertTrue(app.buttons["login-submit"].waitForExistence(timeout: 5))
        app.buttons["login-submit"].tap()
        XCTAssertTrue(app.staticTexts["login-error"].waitForExistence(timeout: 5))
        capture("01e-login-error")
        app.buttons["取消"].tap()

        app.buttons["onboarding-guest"].tap()
        XCTAssertTrue(app.staticTexts["登入後查看現在與下一節課，掌握今天的課程。"].waitForExistence(timeout: 5))
        capture("02-home-guest")
        captureLandscapeOnPad("02-home-guest-landscape")

        tab("課表").tap()
        XCTAssertTrue(app.staticTexts["登入後查看課表"].waitForExistence(timeout: 5))
        capture("03-schedule-guest-gate")

        app.buttons["guest-gate-demo"].tap()
        XCTAssertTrue(weekRange.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["5 項異動"].exists)
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "本週加課")).firstMatch.exists)
        capture("04-schedule-week")

        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "上課中")).firstMatch.tap()
        XCTAssertTrue(app.buttons["關閉"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["上課中"].exists)
        capture("05-schedule-lesson-sheet")
        app.buttons["關閉"].tap()

        app.swipeUp()
        capture("06-schedule-week-lower")
        app.swipeDown()
        chooseScheduleScope("學期課表", from: "週課表")
        XCTAssertTrue(app.staticTexts["schedule-range"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "本週加課")).firstMatch.exists)
        capture("07-schedule-semester")

        tab("首頁").tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "還有 25 分鐘下課")).firstMatch.waitForExistence(timeout: 5))
        capture("08-home")
        captureLandscapeOnPad("08-home-landscape")
        app.swipeUp()
        capture("09-home-lower")

        tab("成績").tap()
        XCTAssertTrue(app.buttons["exam-picker"].waitForExistence(timeout: 5))
        let latestExam = (app.buttons["exam-picker"].value as? String ?? "")
        capture("10-grades")
        app.swipeUp()
        capture("11-grades-lower")
        app.swipeUp()
        capture("12-grades-subjects")
        app.swipeDown()
        app.swipeDown()
        app.buttons["exam-picker"].tap()
        XCTAssertTrue(app.buttons["第一次段考"].firstMatch.waitForExistence(timeout: 5))
        capture("13-grades-exam-menu")
        app.buttons["第一次段考"].firstMatch.tap()
        XCTAssertNotEqual((app.buttons["exam-picker"].value as? String ?? ""), latestExam)
        let pickedExam = (app.buttons["exam-picker"].value as? String ?? "")

        tab("校園").tap()
        XCTAssertTrue(app.buttons["campus-pinned"].waitForExistence(timeout: 5))
        capture("14-campus")
        app.swipeUp()
        capture("15-campus-lower")
        app.swipeDown()

        // Push inside 校園, leave, and come back: the stack must be preserved.
        app.buttons["campus-公告"].tap()
        XCTAssertTrue(app.navigationBars["公告"].waitForExistence(timeout: 5))
        capture("16-campus-announcements")
        tab("成績").tap()
        XCTAssertEqual((app.buttons["exam-picker"].value as? String ?? ""), pickedExam)
        tab("校園").tap()
        XCTAssertTrue(app.navigationBars["公告"].waitForExistence(timeout: 5))
        app.navigationBars["公告"].buttons.firstMatch.tap()
        XCTAssertTrue(app.buttons["campus-pinned"].waitForExistence(timeout: 5))
        app.buttons["campus-行事曆"].tap()
        XCTAssertTrue(app.navigationBars["行事曆"].waitForExistence(timeout: 5))
        capture("17-campus-calendar")

        // Reselecting the active tab pops its stack back to the root.
        tab("校園").tap()
        XCTAssertTrue(app.buttons["campus-pinned"].waitForExistence(timeout: 5))
        app.buttons["personal-button"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["示範帳號 DEMO-000"].waitForExistence(timeout: 5))
        capture("18-personal")
        app.buttons["sign-out"].tap()
        let confirm = app.buttons["sign-out-confirm"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 5), "signing out must ask for confirmation first")
        XCTAssertTrue(app.staticTexts["示範帳號 DEMO-000"].exists, "the account is still signed in until confirmed")
        capture("18b-sign-out-confirm")
        confirm.tap()
        XCTAssertTrue(app.staticTexts["訪客模式"].waitForExistence(timeout: 5))
        capture("19-personal-guest")
    }

    func testHomeEditingInPlaceRemovesWidget() {
        launch(onboarded: true, session: "demo")
        let greeting = app.descendants(matching: .any)["home-greeting"].firstMatch
        XCTAssertTrue(greeting.waitForExistence(timeout: 10))
        reveal(greeting)
        capture("area-d-home")
        greeting.press(forDuration: 0.9)
        let done = app.buttons["home-edit-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["home-compact-clock"].exists, "日期仍可見時，編輯工具列不應再顯示縮小的時鐘")
        XCTAssertTrue(app.buttons["home-edit-advanced"].isHittable, "在原地編輯時仍可進入調整尺寸的進階編輯")
        let remove = app.buttons["home-remove-widget-schedule"]
        XCTAssertTrue(remove.waitForExistence(timeout: 5))
        reveal(remove)
        capture("area-d-home-edit")
        remove.tap()
        XCTAssertFalse(remove.exists)
        done.tap()
        XCTAssertFalse(app.descendants(matching: .any)["widget-schedule"].exists)
        let advancedEdit = app.buttons["home-edit"]
        XCTAssertTrue(advancedEdit.wait(for: \.isHittable, toEqual: true, timeout: 5), "進階編輯仍可使用")
        advancedEdit.tap()
        XCTAssertTrue(app.buttons["dashboard-done"].waitForExistence(timeout: 5))
    }

    func testNotificationsDeniedShowOffAndDisabledItems() {
        launch(onboarded: true, session: "demo", extra: [
            "-demoNotificationDenied", "YES", "-platform.notificationsEnabled", "YES"
        ])
        app.buttons["personal-button"].firstMatch.tap()
        open("settings-通知")
        XCTAssertTrue(app.buttons["notifications-open-system-settings"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["系統通知權限已關閉。"].exists)
        for id in ["notifications-master", "notifications-course", "notifications-grades", "notifications-announcements"] {
            let toggle = app.switches[id]
            reveal(toggle)
            XCTAssertFalse(toggle.isEnabled)
            XCTAssertEqual(toggle.value as? String, "0", id)
        }
        capture("area-d-notifications-denied")
    }

    func testScheduleCourseRemindersShowPermissionWithoutUnrelatedSettings() {
        launch(onboarded: true, session: "demo", extra: [
            "-demoNotificationDenied", "YES", "-platform.notificationsEnabled", "YES",
            "-platform.courseReminders", "YES"
        ])
        tab("課表").tap()
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-course-reminders"].tap()
        XCTAssertTrue(app.navigationBars["課程提醒"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["notifications-open-system-settings"].waitForExistence(timeout: 5))
        let course = app.switches["notifications-course"]
        reveal(course)
        XCTAssertFalse(course.isEnabled)
        XCTAssertEqual(course.value as? String, "0")
        XCTAssertFalse(app.switches["notifications-grades"].exists)
        XCTAssertFalse(app.switches["notifications-announcements"].exists)
        capture("63-schedule-course-reminders")
    }

    func testScheduleCourseRemindersShowTodayPauseStatus() {
        launch(onboarded: true, session: "demo", extra: [
            "-demoCoursePausedToday", "YES",
            "-platform.notificationsEnabled", "YES",
            "-platform.courseReminders", "YES"
        ])
        tab("課表").tap()
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-course-reminders"].tap()
        XCTAssertTrue(app.staticTexts["今日已關閉，明日自動恢復。"].waitForExistence(timeout: 5))
    }

    func testHomeDashboardCanBeEdited() {
        launch(onboarded: true, session: "demo", extra: ["-demoPersonalEvents", "YES"])
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10))
        reveal(edit)
        edit.tap()
        XCTAssertTrue(app.buttons["dashboard-done"].waitForExistence(timeout: 5))
        capture("20-dashboard-editor")

        // Add a YouBike widget, then configure the weather widget.
        let add = app.buttons["add-widget-youbike"]
        reveal(add)
        add.tap()
        capture("21-dashboard-add")
        for _ in 0..<3 where !app.buttons["dashboard-row-1"].isHittable { app.swipeDown() }
        app.buttons["dashboard-row-1"].tap()
        XCTAssertTrue(app.segmentedControls["widget-size"].waitForExistence(timeout: 5))
        // Any township from the offline catalogue, not just the demo's four places.
        search("weather-search", "台東 池上")
        let township = app.buttons["choice-tw-10014060"]
        XCTAssertTrue(township.waitForExistence(timeout: 5))
        reveal(township)
        township.tap()
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "已選擇：池上")).firstMatch.waitForExistence(timeout: 5))
        let cwa = app.buttons["weather-source-CWA"]
        reveal(cwa)
        cwa.tap()
        XCTAssertTrue(cwa.isSelected)
        capture("22-widget-settings-weather")
        app.navigationBars.buttons.firstMatch.tap()

        // The YouBike widget searches stations instead of a fixed list.
        let bikeRow = editorRow("YouBike")
        reveal(bikeRow)
        bikeRow.tap()
        search("youbike-search", "中壢")
        let station = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "choice-")).firstMatch
        XCTAssertTrue(station.waitForExistence(timeout: 5))
        let stationName = station.label.components(separatedBy: ",").first ?? ""
        reveal(station)
        station.tap()
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "已選擇")).firstMatch.waitForExistence(timeout: 5))
        search("youbike-search", "不存在的站")
        XCTAssertTrue(app.staticTexts["search-empty"].waitForExistence(timeout: 5))
        capture("22b-widget-settings-youbike")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(editorRow(String(stationName.prefix(4))).exists, "the editor row summarises the chosen station")
        // Point the first countdown at a personal event.
        let countdown = app.buttons["dashboard-row-2"]
        let editorList = app.collectionViews.firstMatch
        XCTAssertTrue(editorList.waitForExistence(timeout: 5))
        for _ in 0..<8 where !countdown.isHittable || countdown.frame.midY <= app.navigationBars.firstMatch.frame.maxY {
            editorList.swipeDown(velocity: .slow)
        }
        XCTAssertTrue(countdown.isHittable)
        XCTAssertGreaterThan(countdown.frame.midY, app.navigationBars.firstMatch.frame.maxY)
        countdown.tap()
        XCTAssertTrue(app.segmentedControls["countdown-source"].waitForExistence(timeout: 5))
        app.segmentedControls["countdown-source"].buttons["個人"].tap()
        let personal = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "英文檢定報名截止")).firstMatch
        reveal(personal)
        XCTAssertTrue(personal.isHittable)
        personal.tap()
        capture("23-widget-settings-countdown")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["dashboard-done"].tap()

        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "英文檢定報名截止")).firstMatch.waitForExistence(timeout: 5))
        capture("24-home-customised")
        app.swipeUp()
        capture("25-home-customised-lower")
    }

    func testDashboardListOptionsAndDiscardingADraft() {
        launch(onboarded: true, session: "demo")
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 40))
        reveal(edit)
        edit.tap()
        XCTAssertTrue(app.buttons["dashboard-cancel"].waitForExistence(timeout: 5))

        let announcements = editorRow("公告")
        reveal(announcements)
        announcements.tap()
        let bookmarkedUp = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "priority-up-")).element(boundBy: 2)
        reveal(bookmarkedUp)
        let last = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "priority-")).element(boundBy: 2).label
        bookmarkedUp.tap()
        XCTAssertNotEqual(app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "priority-")).element(boundBy: 2).label, last)
        capture("26-widget-settings-announcements")
        app.navigationBars.buttons.firstMatch.tap()

        let calendar = editorRow("近期行程")
        reveal(calendar)
        calendar.tap()
        toggle("calendar-hide-long")
        XCTAssertTrue(app.otherElements["calendar-max-days"].waitForExistence(timeout: 5) || app.steppers["calendar-max-days"].exists)
        capture("27-widget-settings-calendar")
        app.navigationBars.buttons.firstMatch.tap()

        // Cancelling asks before throwing away the draft; discarding restores the saved home.
        let bikeRows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@", "dashboard-row-", "YouBike"))
        let savedBikes = bikeRows.count
        let add = app.buttons["add-widget-youbike"]
        reveal(add)
        add.tap()
        for _ in 0..<3 where !app.buttons["dashboard-cancel"].isHittable { app.swipeDown() }
        XCTAssertTrue(app.buttons["dashboard-undo"].isEnabled)
        app.buttons["dashboard-cancel"].tap()
        let prompt = app.alerts["要儲存首頁的變更嗎？"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        let keepEditing = prompt.buttons["繼續編輯"]
        XCTAssertTrue(keepEditing.isHittable)
        keepEditing.tap()
        XCTAssertTrue(app.buttons["dashboard-undo"].isEnabled, "continuing must preserve the draft")
        app.buttons["dashboard-cancel"].tap()
        let discard = app.buttons["dashboard-discard"].firstMatch
        XCTAssertTrue(discard.waitForExistence(timeout: 5))
        capture("28-dashboard-discard-dialog")
        discard.tap()
        XCTAssertTrue(edit.waitForExistence(timeout: 5))
        reveal(edit)
        edit.tap()
        XCTAssertTrue(app.buttons["dashboard-cancel"].waitForExistence(timeout: 5))
        XCTAssertEqual(bikeRows.count, savedBikes, "a discarded draft must not reach the saved home")
        XCTAssertFalse(app.buttons["dashboard-undo"].isEnabled)
    }

    func testHomeRevealsAddedWidgetAfterSaving() {
        launch(onboarded: true, session: "demo")
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10))
        edit.tap()
        let done = app.buttons["dashboard-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 10))
        let add = app.buttons["add-widget-youbike"]
        reveal(add)
        XCTAssertTrue(add.isEnabled && add.isHittable)
        add.tap()
        let undo = app.buttons["dashboard-undo"]
        XCTAssertTrue(undo.wait(for: \.isEnabled, toEqual: true, timeout: 10), "Adding YouBike should change the draft")
        done.tap()
        XCTAssertTrue(done.waitForNonExistence(timeout: 15), "Saving should dismiss the editor")
        let bike = app.descendants(matching: .any)["widget-youbike"].firstMatch
        XCTAssertTrue(bike.waitForExistence(timeout: 15), "The saved YouBike widget should appear without a swipe")
        let frame = app.windows.firstMatch.frame
        XCTAssertTrue(waitUntil {
            bike.exists && bike.frame.midY > frame.minY + 100 && bike.frame.midY < frame.maxY - 90
        }, "Home should scroll the newly added widget into view without a swipe")
        capture("home-added-widget-reveal")
    }

    func testHomeRevealsCountdownAddedFromASchoolEvent() {
        launch(onboarded: true, session: "demo")
        let event = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "高二校外教學")).firstMatch
        reveal(event)
        XCTAssertTrue(event.isHittable)
        event.tap()
        XCTAssertTrue(app.staticTexts["event-title"].waitForExistence(timeout: 5))
        let add = app.buttons["event-add-countdown"]
        reveal(add)
        add.tap()
        app.navigationBars.buttons["完成"].tap()

        let countdown = app.descendants(matching: .any).matching(identifier: "widget-countdown")
            .containing(.staticText, identifier: "高二校外教學").firstMatch
        let frame = app.windows.firstMatch.frame
        let revealed = waitUntil {
            countdown.exists && countdown.isHittable && frame.contains(countdown.frame)
        }
        capture("home-school-event-countdown-reveal")
        XCTAssertTrue(revealed, "Home should reveal the school event countdown without a swipe; countdown \(countdown.frame), window \(frame)")
    }

    func testHomeScheduleDistinguishesUnpublishedFailureAndRetainedData() {
        let states = [
            ("unpublished", "學校尚未提供目標週課表"),
            ("failed", "課表載入失敗"),
            ("retained", "更新失敗，顯示上次課表"),
        ]
        for (state, copy) in states {
            launch(onboarded: true, session: "demo", extra: ["-demoHomeSchedule", state])
            let message = app.staticTexts[copy]
            XCTAssertTrue(message.waitForExistence(timeout: 15), copy)
            reveal(message)
            if state != "retained" {
                let emptyTitle = app.staticTexts["近期沒有課程"]
                XCTAssertTrue(emptyTitle.exists)
                XCTAssertLessThan(emptyTitle.frame.maxY, message.frame.minY)
            }
            XCTAssertEqual(app.buttons["home-retry-schedule"].exists, state != "unpublished")
            capture("home-schedule-\(state)")
        }
    }

    func testHomeRetriesFavoritesAndPersonalEventIndependently() {
        launch(onboarded: true, session: "demo", extra: ["-demoHomeReadFailures", "YES"])
        let favorites = app.buttons["home-retry-favorites"]
        let personal = app.buttons["home-retry-personal-event"]
        XCTAssertTrue(favorites.waitForExistence(timeout: 15))
        XCTAssertEqual(favorites.label, "收藏讀取失敗，重試")
        reveal(favorites)
        capture("home-retry-favorites")
        favorites.tap()
        XCTAssertTrue(waitUntil { !favorites.exists })
        reveal(personal)
        XCTAssertTrue(personal.isHittable)
        XCTAssertTrue(app.staticTexts["個人行程暫時無法讀取"].exists)
        capture("home-retry-personal-event")
        personal.tap()
        XCTAssertTrue(waitUntil { !personal.exists })
    }

    func testHomeRecentEventsShowsSchoolRowsAndCanRetryPersonalEvents() {
        launch(onboarded: true, session: "demo", extra: ["-demoHomeReadFailures", "YES"])
        let recent = app.descendants(matching: .any)["widget-calendar"].firstMatch
        let status = recent.staticTexts["暫時無法讀取個人行程"]
        let retry = recent.buttons["home-retry-recent-events"]
        XCTAssertTrue(status.waitForExistence(timeout: 15))
        XCTAssertTrue(recent.buttons.matching(NSPredicate(format: "label CONTAINS %@", "高二校外教學")).firstMatch.exists)
        reveal(retry)
        capture("home-retry-recent-events")
        retry.tap()
        XCTAssertTrue(waitUntil { !status.exists && !retry.exists })
        XCTAssertFalse(app.buttons["home-retry-personal-event"].exists)
        XCTAssertTrue(app.buttons["home-retry-favorites"].exists)
    }

    func testHomeWidgetsReorderByDragging() {
        launch(onboarded: true, session: "demo")
        let greeting = app.descendants(matching: .any)["home-greeting"].firstMatch
        XCTAssertTrue(greeting.waitForExistence(timeout: 15))
        reveal(greeting)
        greeting.press(forDuration: 0.9)
        XCTAssertTrue(app.buttons["home-edit-done"].waitForExistence(timeout: 5))
        let prefix = "home-edit-widget-"
        let widgets = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", prefix))
        // A freshly booted simulator can take well over ten seconds to bring the app up.
        XCTAssertTrue(widgets.firstMatch.waitForExistence(timeout: 40))
        // Widget identifiers in reading order, from one snapshot of the hierarchy. Resolving every match
        // by index re-queries the app once per element, which on a slow simulator overlaps the drop
        // animation and fails when the matches change between reads.
        func snapshotOrder() -> [String]? {
            guard let root = try? app.snapshot() else { return nil }
            var found: [(frame: CGRect, id: String)] = []
            var pending = [root]
            while let node = pending.popLast() {
                if node.identifier.hasPrefix(prefix) { found.append((node.frame, node.identifier)) }
                pending.append(contentsOf: node.children)
            }
            return found
                .sorted { ($0.frame.minY, $0.frame.minX, $0.id) < ($1.frame.minY, $1.frame.minX, $1.id) }
                .map(\.id)
        }
        func order() -> [String] {
            var result: [String]?
            XCTAssertTrue(waitUntil(timeout: 20) { result = snapshotOrder(); return result != nil }, "the home screen can be read")
            return result ?? []
        }
        // Wait for the home screen to settle, so a widget that finishes loading is not taken for a move.
        var before = order()
        for _ in 0..<5 {
            let again = order()
            if again == before { break }
            before = again
        }
        XCTAssertGreaterThanOrEqual(before.count, 3)
        // Drag between two different widgets whose centres are clear of the top bar and the floating
        // tab bar on any phone size: a widget peeking out behind the tab bar counts as hittable, but a
        // drop there lands on the bar and reorders nothing. Identifiers repeat (two countdowns, nested
        // elements), so each is used once.
        let screen = app.windows.firstMatch.frame
        let clear = (screen.minY + 150)...(screen.maxY - 170)
        func reachableWidgets() -> [XCUIElement] {
            var seen = Set<String>()
            return widgets.allElementsBoundByIndex
                .sorted { ($0.frame.minY, $0.frame.minX) < ($1.frame.minY, $1.frame.minX) }
                .filter { clear.contains($0.frame.midY) && $0.isHittable && seen.insert($0.identifier).inserted }
        }
        var reachable = reachableWidgets()
        let viewport = app.scrollViews.firstMatch
        for _ in 0..<12 where reachable.count < 2 {
            viewport.coordinate(withNormalizedOffset: CGVector(dx: 0.48, dy: 0.71))
                .press(forDuration: 0.1, thenDragTo: viewport.coordinate(withNormalizedOffset: CGVector(dx: 0.48, dy: 0.42)),
                       withVelocity: .slow, thenHoldForDuration: 0.4)
            reachable = reachableWidgets()
        }
        guard reachable.count >= 2 else { XCTFail("Two widget centres must be reachable for a drag"); return }
        let moved = reachable[reachable.count - 2].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        let target = reachable[reachable.count - 1].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        moved.press(forDuration: 0.8, thenDragTo: target, withVelocity: .slow, thenHoldForDuration: 1)
        XCTAssertTrue(waitUntil(timeout: 10) { snapshotOrder().map { $0 != before } ?? false },
                      "dragging a widget onto another must change the order")
        let after = order()
        XCTAssertEqual(Set(after), Set(before))
        XCTAssertNotEqual(after, before, "dragging a widget onto another must change the order")
        capture("26-home-reordered")
    }

    func testHomeEditingDragScrollsAtTheBottomEdge() {
        if UIDevice.current.userInterfaceIdiom == .pad { XCUIDevice.shared.orientation = .landscapeLeft }
        defer { XCUIDevice.shared.orientation = .portrait }
        launch(onboarded: true, session: "demo")
        let greeting = app.descendants(matching: .any)["home-greeting"].firstMatch
        XCTAssertTrue(greeting.waitForExistence(timeout: 15))
        reveal(greeting)
        greeting.press(forDuration: 0.9)
        XCTAssertTrue(app.buttons["home-edit-done"].waitForExistence(timeout: 5))
        let cards = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier BEGINSWITH 'home-edit-widget-'")
        )
        let schedule = cards["home-edit-widget-schedule"].firstMatch
        let announcements = cards["home-edit-widget-announcements"].firstMatch
        XCTAssertTrue(schedule.waitForExistence(timeout: 5))
        reveal(schedule)
        let initialGreetingY = greeting.frame.midY
        let edge = app.scrollViews.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.75, dy: 0.97))
        schedule.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.8, thenDragTo: edge, withVelocity: .fast, thenHoldForDuration: 5)
        XCTAssertTrue(waitUntil { greeting.frame.midY < initialGreetingY - 40 }, "holding at the edge scrolls the grid")
        XCTAssertGreaterThan(schedule.frame.midY, announcements.frame.midY, "the widget moves past neighbours while held at the edge")
        capture("home-edge-reordered")
    }

    /// Xcode's accessibility audit on the four root screens: every element needs a description
    /// VoiceOver can read, and controls need a usable hit region.
    func testRootScreensPassTheAccessibilityAudit() throws {
        launch(onboarded: true, session: "demo")
        XCTAssertTrue(app.buttons["home-edit"].waitForExistence(timeout: 10))
        var issues: [String] = []
        // Each root screen is recognised by its own content. The tab's selected trait is not
        // usable for this: on the iPad Air 11-inch the compact top tab bar never reports any tab as
        // selected (it does on the 13-inch), so it would not say which screen is being audited.
        let roots = [("首頁", "home-edit"), ("課表", "schedule-range"), ("成績", "exam-picker"), ("校園", "campus-公告")]
        for (index, (tab, marker)) in roots.enumerated() {
            if index > 0 { self.tab(tab).tap() }
            XCTAssertTrue(app.descendants(matching: .any)[marker].firstMatch.waitForExistence(timeout: 10), "the \(tab) screen never appeared")
            try app.performAccessibilityAudit(for: [.sufficientElementDescription, .hitRegion]) { issue in
                let element = issue.element
                issues.append("\(tab): \(issue.compactDescription) [\(element?.identifier ?? "") | \(element?.label ?? "") | \(element?.elementType.rawValue ?? 0) | \(element?.frame.debugDescription ?? "")]")
                return true
            }
            capture("R\(index)-root")
            if tab == "成績" {
                for page in 2...3 {
                    app.swipeUp()
                    capture("R\(index)-root-\(page)")
                }
            }
        }
        if let directory = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            try? FileManager.default.createDirectory(atPath: directory, withIntermediateDirectories: true)
            try? issues.joined(separator: "\n").write(toFile: directory + "/accessibility-audit.txt", atomically: true, encoding: .utf8)
        }
        XCTAssertTrue(issues.isEmpty, issues.joined(separator: "\n"))
    }

    func testScheduleImageIsSavedToPhotos() {
        launch(onboarded: true, session: "demo", extra: ["-initialTab", "schedule"])
        let menu = app.buttons["schedule-menu"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: 10))
        menu.tap()
        openScheduleMenuGroup("schedule-image-actions")
        let save = app.buttons["schedule-save-photo"].firstMatch
        XCTAssertTrue(save.waitForExistence(timeout: 5))
        save.tap()
        // First use asks for add-only access to Photos.
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for label in ["Allow", "允許", "OK", "好"] {
            let button = springboard.alerts.buttons[label]
            if button.waitForExistence(timeout: label == "Allow" ? 5 : 1) {
                button.tap()
                break
            }
        }
        guard app.alerts.staticTexts["已儲存到照片。"].waitForExistence(timeout: 10) else {
            printPrivacyFailure()
            capture("44-schedule-save-failed")
            return XCTFail("The Photos save confirmation did not appear")
        }
        capture("44-schedule-saved-to-photos")
        app.alerts.buttons["好"].tap()
        menu.tap()
        openScheduleMenuGroup("schedule-image-actions")
        app.buttons["分享課表圖片"].tap()
        capture("44b-schedule-share")
        let shareAction = app.descendants(matching: .any).matching(
            NSPredicate(format: "label IN %@", ["Copy", "Copy Image", "拷貝", "AirDrop", "Save Image", "儲存影像"])
        ).firstMatch
        if !shareAction.exists {
            let more = app.descendants(matching: .any).matching(
                NSPredicate(format: "label IN %@", ["View More", "查看更多"])
            ).firstMatch
            if more.waitForExistence(timeout: 5) { more.tap() }
        }
        XCTAssertTrue(shareAction.waitForExistence(timeout: 10), "the system share sheet offers actions for the exported image")
    }

    func testGradeDetailAndSimulator() {
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        // Subjects are on the 成績 tab; the simulator is under 分析 further down.
        let subject = app.buttons["subject-0"]
        XCTAssertTrue(subject.waitForExistence(timeout: 10))
        reveal(subject)
        subject.tap()
        XCTAssertTrue(app.staticTexts["五標"].waitForExistence(timeout: 5))
        capture("30-subject-detail")
        app.swipeUp()
        capture("31-subject-detail-lower")
        app.navigationBars.buttons.firstMatch.tap()

        app.segmentedControls["grades-tab"].buttons["分析"].tap()
        let simulator = app.buttons["grades-simulator"]
        for _ in 0..<4 where !simulator.isHittable { app.swipeDown() }
        // Keep the button clear of the top bar and the floating tab bar before tapping it.
        reveal(simulator)
        simulator.tap()
        XCTAssertTrue(app.staticTexts["模擬平均"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "原始總分 ")).firstMatch.exists)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "模擬總分 ")).firstMatch.exists)
        XCTAssertFalse(app.staticTexts["非官方試算"].exists)
        XCTAssertFalse(app.buttons["simulator-reset"].isEnabled)
        capture("32-simulator")
        let score = app.buttons["simulator-score-0"]
        reveal(score)
        score.tap()
        let entry = app.alerts.textFields.firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 5))
        entry.tap()
        if let value = entry.value as? String {
            entry.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: value.count))
        }
        entry.typeText("42")
        app.alerts.buttons["套用"].tap()
        let pass = app.buttons["simulator-pass-0"]
        let viewport = app.scrollViews.firstMatch
        for _ in 0..<4 where !pass.isHittable || pass.frame.midY > viewport.frame.maxY - 24 {
            viewport.swipeUp(velocity: .slow)
        }
        XCTAssertTrue(pass.isHittable)
        pass.tap()
        XCTAssertTrue(waitUntil { score.label.contains("60") }, "Quick pick left \(score.label)")
        let slider = app.sliders["simulator-slider-0"]
        reveal(slider)
        slider.adjust(toNormalizedSliderPosition: 1)
        XCTAssertTrue(app.buttons["simulator-reset"].isEnabled)
        capture("33-simulator-adjusted")
        app.buttons["simulator-reset"].tap()
        XCTAssertFalse(app.buttons["simulator-reset"].isEnabled)
        app.buttons["simulator-undo-reset"].tap()
        XCTAssertTrue(app.buttons["simulator-reset"].isEnabled)
        capture("33b-simulator-undo")

        let credits = app.buttons["simulator-credits"]
        for _ in 0..<4 where !credits.isHittable { app.swipeDown() }
        // At accessibility sizes the swipes can leave it hittable but under the navigation bar.
        reveal(credits)
        credits.tap()
        XCTAssertTrue(app.buttons["credits-done"].waitForExistence(timeout: 5))
        capture("34-credits")
        let infer = app.buttons["credits-infer"]
        reveal(infer)
        infer.tap()
        app.swipeUp()
        let candidate = app.buttons["credits-candidate-0"]
        XCTAssertTrue(candidate.waitForExistence(timeout: 10))
        reveal(candidate)
        capture("35-credits-inferred")
        app.buttons["credits-done"].tap()
    }

    func testDeepLinkClosesSheetsOverItsDestination() {
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        let menu = app.buttons["grades-menu"]
        XCTAssertTrue(menu.waitForExistence(timeout: 10))
        menu.tap()
        app.buttons["grades-menu-reminders"].tap()
        let done = app.buttons["完成"].firstMatch
        XCTAssertTrue(done.waitForExistence(timeout: 5), "the reminders sheet covers 成績")
        XCUIDevice.shared.system.open(URL(string: "clhspocket://grades")!)
        XCTAssertTrue(done.waitForNonExistence(timeout: 5), "the link closes the sheet over its destination")
        XCTAssertTrue(menu.waitForExistence(timeout: 5))
        menu.tap()
        app.buttons["grades-menu-reminders"].tap()
        XCTAssertTrue(done.waitForExistence(timeout: 5), "the sheet opens again after the link closed it")
    }

    func testDeepLinkKeepsTheHomeEditorDraft() {
        launch(onboarded: true, session: "demo")
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10))
        reveal(edit)
        edit.tap()
        let done = app.buttons["dashboard-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        let add = app.buttons["add-widget-youbike"]
        reveal(add)
        add.tap()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://schedule")!)
        XCTAssertTrue(done.waitForNonExistence(timeout: 5), "the link uncovers its destination")
        XCTAssertTrue(tab("課表").isSelected)
        tab("首頁").tap()
        XCTAssertTrue(done.waitForExistence(timeout: 5), "the editor comes back on 首頁")
        XCTAssertTrue(app.buttons["dashboard-undo"].isEnabled, "with the unsaved draft")
        done.tap()
        XCTAssertTrue(done.waitForNonExistence(timeout: 5))
    }

    func testSigningOutEndsAKeptHomeDraft() {
        launch(onboarded: true, session: "demo")
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10))
        reveal(edit)
        edit.tap()
        let done = app.buttons["dashboard-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        let add = app.buttons["add-widget-youbike"]
        reveal(add)
        add.tap()
        XCUIDevice.shared.system.open(URL(string: "clhspocket://schedule")!)
        XCTAssertTrue(done.waitForNonExistence(timeout: 5), "the link keeps the draft and uncovers 課表")
        let personal = app.buttons["personal-button"].firstMatch
        let scheduleMenu = app.buttons["schedule-menu"]
        XCTAssertTrue(waitUntil(timeout: 5) { scheduleMenu.isHittable && personal.isHittable },
                      "the Schedule toolbar must be ready before opening Personal")
        personal.tap()
        let screenshot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        screenshot.name = "after-personal-tap"
        screenshot.lifetime = .keepAlways
        self.add(screenshot)
        print("After Personal tap:\n\(app.debugDescription)")
        let signOut = app.buttons["sign-out"]
        XCTAssertTrue(signOut.waitForExistence(timeout: 5), "one tap should open the Personal sheet")
        signOut.tap()
        let confirm = app.alerts.buttons["sign-out-confirm"].firstMatch
        let cancel = app.alerts.buttons["sign-out-cancel"].firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()
        XCTAssertTrue(confirm.waitForNonExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["示範帳號 DEMO-000"].exists, "cancelling must preserve the account")
        signOut.tap()
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        confirm.tap()
        XCTAssertTrue(app.staticTexts["訪客模式"].waitForExistence(timeout: 5))
        let closePersonal = app.navigationBars["個人"].buttons["完成"]
        XCTAssertTrue(closePersonal.waitForExistence(timeout: 5))
        closePersonal.tap()
        XCTAssertTrue(closePersonal.waitForNonExistence(timeout: 5))
        tab("首頁").tap()
        XCTAssertFalse(done.waitForExistence(timeout: 3), "the signed-out account's draft does not come back")
    }

    /// Android's 「本學期加權平均」 card opens 歷次走勢圖; metrics, export and the subject entry follow it.
    func testSubjectTrendMatchesAndroid() {
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        if app.buttons["分析"].firstMatch.waitForExistence(timeout: 5) { app.buttons["分析"].firstMatch.tap() }
        let card = app.buttons["trend-overview"]
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        XCTAssertTrue(card.label.contains("本學期加權平均"), card.label)
        capture("33-trend-card")
        // Android's order: the tool rows sit right under the card, before 各科相對表現.
        let simulator = app.buttons["grades-simulator"]
        XCTAssertTrue(simulator.exists)
        if simulator.frame.minX < card.frame.maxX, simulator.frame.maxX > card.frame.minX {
            XCTAssertGreaterThan(simulator.frame.minY, card.frame.maxY)
            let strengths = app.staticTexts["各科相對表現"]
            if strengths.exists, strengths.frame.minX < simulator.frame.maxX, strengths.frame.maxX > simulator.frame.minX {
                XCTAssertLessThan(simulator.frame.maxY, strengths.frame.minY)
            }
        }
        let strengthsTitle = app.staticTexts["各科相對表現"]
        if strengthsTitle.waitForExistence(timeout: 5) {
            reveal(strengthsTitle)
            let strength = app.descendants(matching: .any).matching(
                NSPredicate(format: "label BEGINSWITH %@", "選修數學甲 ")
            ).firstMatch
            XCTAssertTrue(strength.exists)
            capture("33a-analysis-strengths")
            for _ in 0..<8 where !card.exists || card.frame.minY < app.frame.minY + 120 {
                app.swipeDown(velocity: .slow)
            }
        }
        XCTAssertTrue(card.isHittable)
        card.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 24, dy: 24)).tap()

        XCTAssertTrue(app.navigationBars["歷次走勢圖"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["trend-chart"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["trend-subjects"].exists, "加權平均 needs no subject choice")
        capture("34-trend")
        let rawScore = app.buttons["trend-metric-RAW_SCORE"]
        let metrics = app.scrollViews["trend-metrics"]
        for _ in 0..<4 where !rawScore.isHittable { metrics.swipeLeft() }
        XCTAssertTrue(rawScore.isHittable)
        rawScore.tap()
        let subjects = app.buttons["trend-subjects"]
        XCTAssertTrue(subjects.waitForExistence(timeout: 5))
        let years = app.buttons["trend-years"]
        XCTAssertLessThanOrEqual(rawScore.frame.maxY, years.frame.minY, "學期範圍 must not share the metric row")
        XCTAssertLessThanOrEqual(rawScore.frame.maxY, subjects.frame.minY, "選擇科目 must not share the metric row")
        let windowWidth = app.windows.firstMatch.frame.width
        let chartViewport = app.scrollViews["trend-chart-viewport"]
        if (700..<940).contains(windowWidth) {
            XCTAssertTrue(chartViewport.exists)
            XCTAssertGreaterThan(chartViewport.frame.width, windowWidth * 0.8, "At iPad mini portrait widths, filters must not narrow the chart")
        } else if app.windows.firstMatch.frame.height >= 820, chartViewport.exists, years.frame.minX >= chartViewport.frame.maxX {
            XCTAssertGreaterThan(chartViewport.frame.height, 350, "On tall two-column layouts the chart should use the available space")
        }
        let legend = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'trend-legend-'"))
        XCTAssertEqual(legend.count, 3)
        // As Android, the button counts the subjects in the legend, not their member names.
        XCTAssertTrue(app.buttons["trend-subjects"].label.contains("（3）"), app.buttons["trend-subjects"].label)
        capture("35-trend-raw")
        captureLandscapeOnPad("35-trend-raw-landscape")
        app.buttons["trend-export"].tap()
        XCTAssertTrue(app.images["trend-export-preview"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["trend-export-share"].waitForExistence(timeout: 5))
        capture("36-trend-export")
        app.segmentedControls["trend-export-format"].buttons["PDF 文件"].tap()
        XCTAssertTrue(app.buttons["trend-export-share"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.images["trend-export-preview"].exists)
        app.buttons["關閉"].tap()
        app.buttons["trend-export"].tap()
        XCTAssertTrue(app.images["trend-export-preview"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["trend-export-share"].waitForExistence(timeout: 5))
        app.buttons["關閉"].tap()
        app.navigationBars.buttons.firstMatch.tap()

        let gradesSegment = app.segmentedControls.buttons["成績"]
        if gradesSegment.waitForExistence(timeout: 5) { gradesSegment.tap() }
        let subject = app.buttons["subject-0"]
        XCTAssertTrue(subject.waitForExistence(timeout: 10))
        let subjectWindow = app.windows.firstMatch.frame
        for _ in 0..<10 where subject.frame.minY > subjectWindow.midY {
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
            let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.47))
            start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0)
        }
        if ProcessInfo.processInfo.environment["CONTENT_SIZE"]?.contains("Accessibility") == true {
            let heading = app.staticTexts["各科成績"]
            let filter = app.buttons["grades-filter"]
            let sort = app.buttons["grades-sort"]
            XCTAssertTrue(heading.exists)
            XCTAssertTrue(filter.exists)
            XCTAssertTrue(sort.exists)
            XCTAssertLessThanOrEqual(heading.frame.maxY, filter.frame.minY)
            XCTAssertLessThanOrEqual(filter.frame.maxY, sort.frame.minY)
        }
        XCTAssertTrue(subject.isHittable)
        subject.tap()
        let entry = app.buttons["subject-trend-entry"]
        XCTAssertTrue(entry.waitForExistence(timeout: 5))
        reveal(entry)
        entry.tap()
        // One subject on 原始分 offers the 班級平均 overlay, as on Android.
        XCTAssertTrue(app.buttons["trend-class-average"].waitForExistence(timeout: 10))
        capture("37-trend-subject")
    }

    func testExamPickerAndComparisonCommonSubjectFilter() {
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        let picker = app.descendants(matching: .any)["exam-picker"].firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 10))
        let exam = picker.value as? String
        XCTAssertTrue(exam?.contains("學年度") == true && exam?.contains("學期") == true, picker.debugDescription)
        XCTAssertEqual(exam, "115 學年度 第 1 學期 期末考")
        let previous = app.buttons["exam-previous"]
        let next = app.buttons["exam-next"]
        XCTAssertTrue(previous.exists && next.exists)
        if ProcessInfo.processInfo.environment["CONTENT_SIZE"]?.contains("Accessibility") != true {
            XCTAssertEqual(picker.frame.midY, previous.frame.midY, accuracy: 2)
            XCTAssertEqual(picker.frame.midY, next.frame.midY, accuracy: 2)
        } else if app.windows.firstMatch.frame.width <= 375 {
            XCTAssertGreaterThan(picker.frame.height, 64, "The full exam name must wrap instead of truncating")
        }
        capture("28-grades")
        picker.tap()
        capture("28b-exam-picker")
        let finals = app.buttons.matching(NSPredicate(format: "label == %@", "期末考"))
        // Accessibility can expose menu entries below the visible scroll viewport.
        let olderFinal = finals.matching(NSPredicate(format: "isSelected == false")).firstMatch
        if !olderFinal.isHittable {
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.82))
            let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.46))
            for _ in 0..<5 where !olderFinal.isHittable {
                start.press(forDuration: 0.05, thenDragTo: end)
            }
        }
        XCTAssertTrue(olderFinal.waitForExistence(timeout: 5))
        capture("28b-exam-picker-previous-term")
        olderFinal.tap()
        XCTAssertTrue(waitUntil { (picker.value as? String) == "114 學年度 第 2 學期 期末考" })
        capture("28c-grades-previous-term")
        XCTAssertEqual(previous.value as? String, "114 學年度 第 2 學期 · 第二次段考")
        XCTAssertEqual(next.value as? String, "115 學年度 第 1 學期 · 第一次段考")
        previous.tap()
        XCTAssertTrue(waitUntil { (picker.value as? String) == "114 學年度 第 2 學期 第二次段考" })
        next.tap()
        XCTAssertTrue(waitUntil { (picker.value as? String) == "114 學年度 第 2 學期 期末考" })
        next.tap()
        XCTAssertTrue(waitUntil { (picker.value as? String) == "115 學年度 第 1 學期 第一次段考" })
        picker.tap()
        app.buttons["期末考"].firstMatch.tap()
        app.segmentedControls["grades-tab"].buttons["分析"].tap()
        XCTAssertTrue(waitUntil { (picker.value as? String)?.hasSuffix("期末考") == true })
        capture("layout-analysis-header")
        let comparison = app.buttons["grades-comparison"]
        reveal(comparison)
        comparison.tap()
        let common = app.switches["comparison-only-common"]
        XCTAssertTrue(common.waitForExistence(timeout: 5))
        let window = app.windows.firstMatch.frame
        if window.width >= 700, window.height > window.width {
            let base = app.buttons["comparison-base"]
            XCTAssertTrue(base.exists)
            XCTAssertLessThan(base.frame.height, window.height / 2, "The exam selector should fit its content, not stretch down alongside the scores")
        }
        capture("29-comparison")
        reveal(common)
        common.tap()
        XCTAssertEqual(common.value as? String, "0")
    }

    func testGradeTabsRememberPositionAndRootReselectReturnsToTop() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        let picker = app.descendants(matching: .any)["exam-picker"].firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 10))
        if UIDevice.current.userInterfaceIdiom == .pad {
            XCUIDevice.shared.orientation = .landscapeLeft
            XCTAssertTrue(waitUntil { self.app.windows.firstMatch.frame.width > self.app.windows.firstMatch.frame.height })
        }
        defer { XCUIDevice.shared.orientation = .portrait }
        let segments = app.segmentedControls["grades-tab"]
        func pickerY() -> CGFloat { picker.exists ? picker.frame.minY : -1_000 }
        func scrollPage() {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.72))
                .press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.34)))
        }
        let gradesTop = pickerY()
        scrollPage()
        XCTAssertLessThan(pickerY(), gradesTop - 20)
        let gradesScrolled = pickerY()
        segments.buttons["分析"].tap()
        XCTAssertTrue(picker.isHittable)
        let analysisTop = pickerY()
        let topGap = segments.frame.minY - picker.frame.maxY
        scrollPage()
        XCTAssertLessThan(pickerY(), analysisTop - 20)
        let analysisScrolled = pickerY()
        segments.buttons["成績"].tap()
        XCTAssertEqual(pickerY(), gradesScrolled, accuracy: 10)
        segments.buttons["分析"].tap()
        XCTAssertEqual(pickerY(), analysisScrolled, accuracy: 10)
        tab("成績").tap()
        XCTAssertTrue(waitUntil {
            picker.isHittable && abs(segments.frame.minY - picker.frame.maxY - topGap) < 12
        }, "Exam picker did not return above the pinned tabs")
    }

    func testGradesAreExportedAsCSV() {
        launch(onboarded: true, session: "demo")
        tab("成績").tap()
        app.buttons["grades-menu"].tap()
        let export = app.buttons["grades-menu-export"]
        XCTAssertTrue(export.waitForExistence(timeout: 10))
        export.tap()
        XCTAssertTrue(app.navigationBars["選擇要匯出的考試"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["export-114_1|114_1_E4"].isSelected, "the exam on screen is chosen at first")
        app.buttons["export-114_1|114_1_E1"].tap()
        capture("36-grades-export")
        app.buttons["export-confirm"].tap()
        XCTAssertTrue(app.buttons["export-share"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["export-message"].label, "已匯出 2 次考試。")
        capture("37-grades-exported")
    }

    func testScheduleOverrideAndWeekSwitching() {
        launch(onboarded: true, session: "demo")
        tab("課表").tap()
        let current = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "上課中")).firstMatch
        XCTAssertTrue(current.waitForExistence(timeout: 10))
        current.tap()
        let edit = app.buttons["override-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 5))
        capture("39-schedule-course-detail")
        reveal(edit)
        edit.tap()
        let field = app.textFields["override-subject"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("A\n")
        capture("40-schedule-override-edit")
        reveal(app.buttons["override-save"])
        app.buttons["override-save"].tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "數學A")).firstMatch.waitForExistence(timeout: 5))
        capture("41-schedule-override")

        // 自訂科目 lists every override and restores the school's name.
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-custom-subjects"].tap()
        let restore = app.buttons["custom-subject-restore-數學"]
        XCTAssertTrue(restore.waitForExistence(timeout: 5))
        let customSubject = app.buttons["custom-subject-edit-數學"]
        XCTAssertTrue(customSubject.label.contains("數學A"))
        XCTAssertTrue(customSubject.label.contains("原始名稱：數學"))
        capture("41b-schedule-custom-subjects")
        // Editing from the list, as Android's 自訂 dialog does.
        app.buttons["custom-subject-edit-數學"].tap()
        let name = app.textFields["custom-subject-name"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        XCTAssertEqual(name.value as? String, "數學A")
        name.tap()
        name.typeText("B")
        capture("41c-schedule-custom-subject-edit")
        // On iPad the first tap can land while the keyboard is still settling; the sheet must close.
        let save = app.buttons["custom-subject-save"]
        XCTAssertTrue(waitUntil { save.isHittable && save.isEnabled })
        save.tap()
        if !waitUntil({ !name.exists }), save.exists { save.tap() }
        XCTAssertTrue(waitUntil { customSubject.label.contains("數學AB") })
        restore.tap()
        XCTAssertTrue(app.staticTexts["尚未自訂科目"].waitForExistence(timeout: 5))
        app.buttons["關閉"].tap()
        XCTAssertTrue(waitUntil { !self.app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "數學A")).firstMatch.exists })

        app.buttons["schedule-next-week"].tap()
        XCTAssertTrue(weekRange.label.contains("11/23"))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "上課中")).firstMatch.exists)
        capture("42-schedule-next-week")

        app.buttons["schedule-menu"].tap()
        let imageActions = app.buttons["schedule-image-actions"]
        let groupedMenu = imageActions.exists
        openScheduleMenuGroup("schedule-image-actions")
        XCTAssertTrue(app.buttons["分享課表圖片"].waitForExistence(timeout: 5))
        capture("43-schedule-menu")
        if groupedMenu {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.78)).tap()
            app.buttons["schedule-menu"].tap()
            openScheduleMenuGroup("schedule-class-actions")
        }

        // The demo can show another class and come back to the student's own timetable.
        func classTitle(_ name: String) -> XCUIElement {
            app.staticTexts.matching(NSPredicate(format: "identifier == %@ AND label == %@", "schedule-class", name)).firstMatch
        }
        app.buttons["高二 31 班"].tap()
        XCTAssertTrue(classTitle("高二 31 班").waitForExistence(timeout: 5))
        capture("43b-schedule-other-class")
        XCTAssertTrue(weekRange.label.contains("11/23"))
        chooseScheduleScope("學期課表", from: "週課表")
        XCTAssertTrue(waitUntil { self.app.staticTexts["schedule-range"].label.contains("學年度") })
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "數學")).firstMatch.exists)
        chooseScheduleScope("週課表", from: "學期課表")
        weekRange.tap()
        XCTAssertTrue(waitUntil { self.weekRange.label.contains("11/16") })
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "上課中")).firstMatch.exists)
        app.buttons["schedule-menu"].tap()
        openScheduleMenuGroup("schedule-class-actions")
        app.buttons["我的課表"].tap()
        XCTAssertTrue(classTitle("高二 30 班").waitForExistence(timeout: 5))
        XCTAssertFalse(classTitle("高二 31 班").exists)
    }

    private var weekRange: XCUIElement { app.buttons["schedule-range"] }

    private func chooseScheduleScope(_ scope: String, from current: String) {
        let trigger = app.navigationBars.buttons.matching(identifier: "schedule-scope").firstMatch
        let title = trigger.waitForExistence(timeout: 2) ? trigger : app.navigationBars.buttons[current].firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 5), app.navigationBars.debugDescription)
        title.tap()
        let option = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", scope)).firstMatch
        XCTAssertTrue(option.waitForExistence(timeout: 5), app.debugDescription)
        capture("schedule-title-menu-\(current)")
        option.tap()
    }

    func testScheduleDayViewAndWeekArrowLongPress() {
        launch(onboarded: true, session: "demo")
        tab("課表").tap()
        XCTAssertTrue(weekRange.waitForExistence(timeout: 10))
        let range = weekRange.label
        let className = app.staticTexts["schedule-class"]
        XCTAssertTrue(className.exists)
        XCTAssertTrue(className.label.contains("高二 30 班"), className.label)
        capture("59-schedule-initial")

        // 單日: weekday chips with today chosen, one page per weekday. Accessibility text sizes start
        // in 單日 until the user picks a mode.
        let mode = app.buttons["schedule-display-mode"]
        let weekMode = "目前整週顯示，切換為單日顯示", dayMode = "目前單日顯示，切換為整週顯示"
        XCTAssertTrue([weekMode, dayMode].contains(mode.label))
        if mode.label == weekMode { mode.tap() }
        XCTAssertEqual(mode.label, dayMode)
        let wednesday = app.buttons["schedule-day-3"]
        XCTAssertTrue(wednesday.waitForExistence(timeout: 5))
        XCTAssertTrue(wednesday.isSelected, "today is shown first")
        XCTAssertTrue(wednesday.label.contains("今天"))
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS '上課中'")).firstMatch.exists)
        XCTAssertFalse(app.staticTexts["上課中"].exists)
        XCTAssertFalse(app.staticTexts["本週異動"].exists)
        let wednesdayLesson = app.buttons["schedule-day-row-3-1"]
        let window = app.windows.firstMatch
        XCTAssertTrue(waitUntil(timeout: 5) {
            wednesdayLesson.exists && abs(wednesdayLesson.frame.midX - window.frame.midX) < 10
        }, "Wednesday's lessons are on the visible page")
        XCTAssertGreaterThanOrEqual(wednesday.frame.minX, window.frame.minX)
        XCTAssertLessThanOrEqual(wednesday.frame.maxX, window.frame.maxX)
        if ProcessInfo.processInfo.environment["CONTENT_SIZE"] == "UICTContentSizeCategoryAccessibilityXXXL",
           UIDevice.current.userInterfaceIdiom == .phone {
            let firstLesson = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "schedule-day-row-3-")).firstMatch
            XCTAssertTrue(firstLesson.waitForExistence(timeout: 5))
            if firstLesson.frame.minY >= tab("課表").frame.minY {
                window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8))
                    .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.43)),
                           withVelocity: .slow, thenHoldForDuration: 0.3)
            }
            XCTAssertLessThan(firstLesson.frame.minY, tab("課表").frame.minY, "the first lesson starts above the tab bar")
        }
        capture("60-schedule-day")
        app.buttons["schedule-day-4"].tap()
        XCTAssertTrue(app.buttons["schedule-day-4"].wait(for: \.isSelected, toEqual: true, timeout: 5))
        XCTAssertFalse(wednesday.isSelected)
        let thursdayLesson = app.buttons["schedule-day-row-4-1"]
        XCTAssertTrue(waitUntil(timeout: 5) {
            thursdayLesson.exists && abs(thursdayLesson.frame.midX - window.frame.midX) < 10
        }, "tapping Thursday changes the visible page")
        XCTAssertTrue(wednesday.label.contains("今天"), "today stays marked when a different day is selected")
        capture("schedule-non-today")
        thursdayLesson.swipeRight()
        XCTAssertTrue(wednesday.wait(for: \.isSelected, toEqual: true, timeout: 5), "swiping back selects Wednesday")

        // A long press on a week arrow opens 選擇週次 without stepping the week.
        app.buttons["schedule-next-week"].press(forDuration: 1.0)
        XCTAssertTrue(app.navigationBars["選擇週次"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["schedule-week-2026-11-16"].wait(for: \.isHittable, toEqual: true, timeout: 5))
        capture("61-schedule-week-picker")
        let close = app.buttons["schedule-close-week-picker"]
        XCTAssertTrue(close.wait(for: \.isHittable, toEqual: true, timeout: 5))
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 10), "one tap dismisses the picker")
        XCTAssertTrue(app.navigationBars["選擇週次"].waitForNonExistence(timeout: 5))
        XCTAssertEqual(weekRange.label, range)
        app.buttons["schedule-next-week"].tap()
        let rangeText = weekRange
        XCTAssertTrue(
            waitUntil(timeout: 5, { rangeText.label != range }),
            "a tap after the long press still moves one week"
        )
        app.buttons["schedule-next-week"].press(forDuration: 1.0)
        let selectedWeek = app.buttons["schedule-week-2026-11-23"]
        XCTAssertTrue(selectedWeek.wait(for: \.isHittable, toEqual: true, timeout: 5))
        XCTAssertTrue(selectedWeek.isSelected, "reopening the picker shows the selected week, not just this week")
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 10))

        app.buttons["schedule-display-mode"].tap()
        XCTAssertFalse(app.buttons["schedule-day-3"].exists, "整週 is back")
        weekRange.tap()
        capture("60b-schedule-week")

        chooseScheduleScope("學期課表", from: "週課表")
        XCTAssertTrue(app.staticTexts["schedule-range"].waitForExistence(timeout: 5))
        capture("schedule-semester-week")
        mode.tap()
        XCTAssertTrue(app.buttons["schedule-day-1"].waitForExistence(timeout: 5))
        capture("schedule-semester-day")
    }

    func testScheduleLastLessonClearsFloatingTabBar() {
        launch(onboarded: true, session: "demo")
        tab("課表").tap()
        let mode = app.buttons["schedule-display-mode"]
        XCTAssertTrue(mode.waitForExistence(timeout: 10))
        if mode.label.contains("切換為單日") { mode.tap() }
        let lastLesson = app.buttons["schedule-day-row-3-8"]
        XCTAssertTrue(lastLesson.waitForExistence(timeout: 5))
        let viewport = app.scrollViews.firstMatch
        viewport.swipeUp()
        let bar = app.tabBars.firstMatch
        XCTAssertTrue(bar.exists)
        XCTAssertTrue(waitUntil { lastLesson.frame.maxY <= bar.frame.minY },
                      "The last lesson should clear the tab bar: \(lastLesson.frame), \(bar.frame)")
        XCTAssertTrue(lastLesson.isHittable)
        capture("schedule-day-bottom")
    }

    func testScheduleChangeShowsSemesterAndWeek() {
        launch(onboarded: true, session: "demo")
        tab("課表").tap()
        let added = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "本週加課")).firstMatch
        XCTAssertTrue(added.waitForExistence(timeout: 10))
        reveal(added)
        added.tap()
        XCTAssertTrue(app.staticTexts["加課"].waitForExistence(timeout: 5))
        let semester = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "學期課表", "無排課")).firstMatch
        XCTAssertTrue(semester.exists)
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "本週課表")).firstMatch.exists)
        capture("65-schedule-change-comparison")
    }

    func testScheduleReselectReturnsToTodayAndRefreshRecoversWithoutDroppingCache() {
        launch(onboarded: true, session: "demo", extra: ["-demoScheduleRefreshFailure", "YES"])
        tab("課表").tap()
        let mode = app.buttons["schedule-display-mode"]
        XCTAssertTrue(mode.waitForExistence(timeout: 10))
        if mode.label.contains("切換為單日") { mode.tap() }
        let today = app.buttons["schedule-day-3"]
        XCTAssertTrue(today.wait(for: \.isSelected, toEqual: true, timeout: 5))
        let originalRange = weekRange.label
        app.buttons["schedule-day-4"].tap()
        app.buttons["schedule-next-week"].tap()
        XCTAssertTrue(waitUntil { self.weekRange.label != originalRange })
        app.swipeUp()
        tab("首頁").tap()
        tab("課表").tap()
        XCTAssertNotEqual(weekRange.label, originalRange)
        tab("課表").tap()
        XCTAssertTrue(waitUntil { self.weekRange.label == originalRange })
        XCTAssertTrue(today.wait(for: \.isSelected, toEqual: true, timeout: 5))
        XCTAssertTrue(mode.isHittable)

        let refresh = app.buttons["schedule-refresh"]
        let currentLesson = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "上課中")).firstMatch
        XCTAssertTrue(currentLesson.exists)
        refresh.tap()
        let notice = app.staticTexts["schedule-refresh-notice"]
        XCTAssertTrue(notice.waitForExistence(timeout: 5))
        XCTAssertEqual(notice.label, "無法更新，暫時顯示已儲存的課表")
        XCTAssertTrue(currentLesson.exists)
        capture("64-schedule-refresh-cached")
        app.buttons["schedule-refresh-retry"].tap()
        XCTAssertTrue(notice.waitForNonExistence(timeout: 5))
        XCTAssertTrue(refresh.wait(for: \.isEnabled, toEqual: true, timeout: 5))
        XCTAssertEqual(refresh.label, "更新課表")
        XCTAssertTrue(currentLesson.exists)
    }

    func testScheduleSemesterRefreshRecoversWithoutDroppingCache() {
        launch(onboarded: true, session: "demo", extra: ["-demoScheduleRefreshFailure", "YES"])
        tab("課表").tap()
        let refresh = app.buttons["schedule-refresh"]
        XCTAssertTrue(refresh.waitForExistence(timeout: 10))
        XCTAssertTrue(weekRange.exists)
        capture("schedule-week-refresh")

        chooseScheduleScope("學期課表", from: "週課表")
        let term = app.staticTexts["schedule-range"]
        XCTAssertTrue(term.waitForExistence(timeout: 5))
        let originalTerm = term.label
        let lesson = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "國語文")).firstMatch
        XCTAssertTrue(lesson.exists)
        XCTAssertTrue(refresh.isHittable)
        capture("schedule-semester-refresh")

        refresh.tap()
        let notice = app.staticTexts["schedule-refresh-notice"]
        XCTAssertTrue(notice.waitForExistence(timeout: 5))
        XCTAssertEqual(notice.label, "無法更新，暫時顯示已儲存的課表")
        XCTAssertEqual(term.label, originalTerm)
        XCTAssertTrue(lesson.exists)
        capture("schedule-semester-refresh-cached")

        app.buttons["schedule-refresh-retry"].tap()
        XCTAssertTrue(notice.waitForNonExistence(timeout: 5))
        XCTAssertTrue(refresh.wait(for: \.isEnabled, toEqual: true, timeout: 5))
        XCTAssertEqual(refresh.label, "更新課表")
        XCTAssertEqual(term.label, originalTerm)
        XCTAssertTrue(lesson.exists)
    }

    func testScheduleTermClassAndWeekCanBeChosen() {
        launch(onboarded: true, session: "demo")
        tab("課表").tap()
        XCTAssertTrue(weekRange.waitForExistence(timeout: 10))

        // Any week the school lists, not just two weeks around this one.
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-pick-week"].tap()
        XCTAssertTrue(app.navigationBars["選擇週次"].waitForExistence(timeout: 5))
        capture("45-schedule-week-picker")
        let week = app.buttons["schedule-week-2026-12-14"]
        for _ in 0..<6 where !week.isHittable { app.swipeUp() }
        week.tap()
        XCTAssertTrue(weekRange.label.contains("12/14"), weekRange.label)
        // Week 21 is the last one the school lists.
        XCTAssertFalse(app.buttons["schedule-next-week"].isEnabled)
        app.buttons["schedule-previous-week"].tap()
        XCTAssertTrue(weekRange.label.contains("12/7"))
        capture("46-schedule-chosen-week")
        weekRange.tap()

        // 重新選擇: the previous term, another class and the semester timetable.
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-rechoose"].tap()
        XCTAssertTrue(app.staticTexts["選擇課表範圍"].waitForExistence(timeout: 5))
        capture("47-schedule-choice")
        app.buttons["schedule-choice-year"].tap()
        let older = app.buttons["114學年度第2學期"]
        XCTAssertTrue(older.waitForExistence(timeout: 5))
        older.tap()
        app.buttons["schedule-choice-class"].tap()
        app.buttons["高二 31 班"].tap()
        app.buttons["學期課表"].tap()
        capture("48-schedule-choice-filled")
        app.buttons["schedule-choice-confirm"].tap()
        let range = app.staticTexts["schedule-range"]
        XCTAssertTrue(range.wait(for: \.label, toEqual: "114 學年度 第 2 學期", timeout: 5))
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "高二 31 班")).firstMatch.exists)
        capture("49-schedule-chosen-term")

        // Cancelling a new choice keeps the timetable that was showing.
        app.buttons["schedule-menu"].tap()
        app.buttons["schedule-rechoose"].tap()
        XCTAssertTrue(app.buttons["schedule-choice-cancel"].waitForExistence(timeout: 5))
        app.buttons["schedule-choice-cancel"].tap()
        XCTAssertTrue(range.wait(for: \.label, toEqual: "114 學年度 第 2 學期", timeout: 5))
    }

    func testUnavailableSchoolSystemDoesNotAppearToBeLoading() {
        launch(onboarded: true, session: "demo", extra: ["-demoSchoolSystemCard", "YES"])
        tab("校園").tap()
        let school = app.buttons["campus-school-system"]
        reveal(school)
        school.tap()
        XCTAssertTrue(app.staticTexts["無法開啟校務系統"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["正在載入…"].exists)
        XCTAssertTrue(app.buttons["關閉"].isHittable)
        capture("school-demo-unavailable")
    }

    func testHomeAnnouncementWrapsAtLargestAccessibilityTextSize() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo",
               extra: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        let widget = app.descendants(matching: .any)["widget-announcements"].firstMatch
        let row = widget.descendants(matching: .any).matching(NSPredicate(
            format: "identifier BEGINSWITH %@ AND label CONTAINS %@", "announcement-", "中央研究院高中生命科學研究人才培育計畫"
        )).firstMatch
        reveal(row)
        XCTAssertTrue(row.isHittable)
        if UIDevice.current.userInterfaceIdiom == .phone {
            XCTAssertGreaterThan(row.frame.height, 140, "The long title needs more than two lines at AX-largest")
        }
        capture("home-announcement-ax-largest")
    }

    func testSchoolWebHeaderGivesTheHostItsOwnRowAtLargestAccessibilityTextSize() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo", extra: [
            "-demoSchoolSystemCard", "YES",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL",
        ])
        tab("校園").tap()
        let school = app.buttons["campus-school-system"]
        reveal(school)
        school.tap()
        let host = app.staticTexts["shcloud2.k12ea.gov.tw"]
        XCTAssertTrue(host.waitForExistence(timeout: 5))
        let close = app.buttons["關閉"]
        let reload = app.buttons["重新載入"]
        XCTAssertTrue(close.isHittable)
        XCTAssertTrue(reload.isHittable)
        XCTAssertGreaterThanOrEqual(host.frame.minY, max(close.frame.maxY, reload.frame.maxY))
        capture("school-host-ax-largest")
    }

    func testDemoAnnouncementAttachmentShowsNoticeWithoutLeavingApp() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        let pinned = app.buttons["campus-pinned"]
        XCTAssertTrue(pinned.waitForExistence(timeout: 5))
        pinned.tap()
        let attachment = app.descendants(matching: .any)["attachment-0"].firstMatch
        reveal(attachment)
        XCTAssertTrue(attachment.isHittable)
        attachment.tap()
        let notice = app.alerts["示範附件"]
        XCTAssertTrue(notice.waitForExistence(timeout: 5))
        XCTAssertTrue(notice.staticTexts["沒有實際檔案。"].exists)
        notice.buttons["好"].tap()
        XCTAssertTrue(attachment.isHittable)
    }

    func testCampusAnnouncementsCalendarAndRecords() {
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        XCTAssertTrue(app.buttons["campus-公告"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["campus-school-system"].exists, "demo data has no school system to open")

        // The hub's hero opens the pinned announcement, whose school page has a table the app leaves out.
        let pinned = app.buttons["campus-pinned"]
        XCTAssertTrue(pinned.waitForExistence(timeout: 5))
        XCTAssertTrue(pinned.label.contains("置頂公告"), pinned.label)
        pinned.tap()
        XCTAssertTrue(app.descendants(matching: .any)["announcement-table-notice"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["announcement-share"].exists)
        XCTAssertTrue(app.descendants(matching: .any)["announcement-original"].exists)
        capture("49c-announcement-pinned-detail")
        leaveAnnouncements()
        XCTAssertTrue(app.buttons["campus-公告"].waitForExistence(timeout: 5))

        app.buttons["campus-公告"].tap()
        XCTAssertTrue(announcementFilterControl.waitForExistence(timeout: 5))
        capture("50-announcements")

        // A trailing swipe bookmarks a row without opening it.
        let swiped = app.buttons["announcement-45049"]
        let window = app.windows.firstMatch.frame
        let filterControl = announcementFilterControl
        let searchField = app.searchFields["搜尋公告"]
        func swipeViewport() -> ClosedRange<CGFloat> {
            let top = max(window.minY + 120, filterControl.isHittable ? filterControl.frame.maxY : 0,
                          searchField.isHittable ? searchField.frame.maxY : 0)
            return top...max(top, window.maxY - 110)
        }
        func visibleSwipeHeight(_ frame: CGRect) -> ClosedRange<CGFloat>? {
            let viewport = swipeViewport()
            let start = max(viewport.lowerBound, frame.minY)
            let end = min(viewport.upperBound, frame.maxY)
            return end - start >= 24 ? start...end : nil
        }
        for _ in 0..<16 {
            let frame = swiped.exists ? swiped.frame : .null
            if !frame.isNull, visibleSwipeHeight(frame) != nil { break }
            let viewport = swipeViewport()
            let top = (viewport.lowerBound + 12 - window.minY) / window.height
            let bottom = (viewport.upperBound - 12 - window.minY) / window.height
            let upper = app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: top))
            let lower = app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: bottom))
            if !frame.isNull, frame.midY < viewport.lowerBound {
                upper.press(forDuration: 0.05, thenDragTo: lower, withVelocity: .slow, thenHoldForDuration: 0.1)
            } else {
                lower.press(forDuration: 0.05, thenDragTo: upper, withVelocity: .slow, thenHoldForDuration: 0.1)
            }
        }
        XCTAssertTrue(swiped.exists)
        let swipeBookmark = app.buttons["收藏公告"].firstMatch
        // The swipe action can report a zero frame while it settles; swipe again until it can be tapped.
        for _ in 0..<3 where !(swipeBookmark.exists && swipeBookmark.isHittable) {
            let frame = swiped.frame
            guard let visible = visibleSwipeHeight(frame) else {
                return XCTFail("The announcement must have an unobscured area for the bookmark swipe.")
            }
            let y = ((visible.lowerBound + visible.upperBound) / 2 - frame.minY) / frame.height
            swiped.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: y))
                .press(forDuration: 0.1, thenDragTo: swiped.coordinate(withNormalizedOffset: CGVector(dx: 0.45, dy: y)))
            _ = waitUntil(timeout: 5) { swipeBookmark.exists && swipeBookmark.isHittable }
        }
        XCTAssertTrue(swipeBookmark.isHittable)
        capture("50b-announcements-swipe-bookmark")
        swipeBookmark.tap()
        // Bookmarked rows sort first, so at accessibility sizes the row can move off the screen.
        _ = waitUntil(timeout: 3) { !swiped.exists || swiped.label.contains("已收藏") }
        let saved = announcementRow("announcement-45049")
        XCTAssertTrue(waitUntil { saved.exists && saved.label.contains("已收藏") }, "Previously bookmarked row must show 已收藏")
        XCTAssertFalse(app.buttons["announcement-bookmark"].exists, "the swipe must not open the announcement")

        // Opening an announcement marks it read; bookmarking it fills the 收藏 filter.
        let unreadBefore = unreadAnnouncementFilterLabel()
        announcementRow("announcement-45055").tap()
        XCTAssertTrue(app.buttons["announcement-bookmark"].waitForExistence(timeout: 5))
        app.buttons["announcement-bookmark"].tap()
        capture("52-announcement-detail")
        let keepsAnnouncementList = announcementMenu.isHittable
        if !keepsAnnouncementList { leaveAnnouncements() }
        let filter = announcementFilter()
        XCTAssertTrue(filter.isHittable, app.debugDescription)
        XCTAssertNotEqual(unreadAnnouncementFilterLabel(), unreadBefore)
        selectAnnouncementFilter("收藏")
        XCTAssertTrue(app.buttons["announcement-45055"].waitForExistence(timeout: 5))
        capture("53-announcements-bookmarked")
        selectAnnouncementFilter("全部")

        if UIDevice.current.userInterfaceIdiom == .pad {
            leaveAnnouncements()
        } else {
            tab("校園").tap()
        }
        XCTAssertTrue(app.buttons["campus-行事曆"].waitForExistence(timeout: 5))
        app.buttons["campus-行事曆"].tap()
        XCTAssertTrue(app.buttons["calendar-title"].waitForExistence(timeout: 5))
        capture("55-calendar-month")
        app.buttons["day-2026-11-26"].tap()
        XCTAssertTrue(app.staticTexts["calendar-day-header"].waitForExistence(timeout: 5))
        capture("56-calendar-day")
        app.buttons["calendar-next"].tap()
        XCTAssertEqual(app.buttons["calendar-title"].label, "2026 年 12 月")
        app.buttons["calendar-mode-agenda"].tap()
        capture("57-calendar-list")

        tab("校園").tap()
        app.buttons["campus-出缺勤"].tap()
        XCTAssertTrue(app.buttons["records-semester"].waitForExistence(timeout: 5))
        capture("58-attendance")
        pullToRefreshRecords()
        XCTAssertTrue(app.buttons["records-semester"].exists)
        app.buttons["records-categories"].tap()
        XCTAssertTrue(app.navigationBars["全部分類"].waitForExistence(timeout: 5))
        // At accessibility text sizes the half-height sheet shows only the first categories.
        let leave = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "公假")).firstMatch
        // The first swipe grows the sheet; later ones scroll its list.
        app.navigationBars["全部分類"].swipeUp()
        for _ in 0..<6 where !leave.exists || !leave.isHittable { app.collectionViews.firstMatch.swipeUp(velocity: .slow) }
        XCTAssertTrue(leave.exists, "every category the school counts, not only the highlights")
        capture("58b-attendance-categories")
        app.buttons["關閉"].tap()
        let history = app.buttons["records-history"]
        reveal(history)
        history.tap()
        XCTAssertTrue(app.descendants(matching: .any)["records-history-table"].waitForExistence(timeout: 5))
        let recordedCount = app.staticTexts["病假 二上 4"]
        XCTAssertTrue(recordedCount.exists)
        reveal(recordedCount)
        capture("58c-attendance-history")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["campus-獎懲"].tap()
        XCTAssertTrue(app.staticTexts["依校方分類查看獎懲紀錄"].waitForExistence(timeout: 5))
        capture("59-merits")
        pullToRefreshRecords()
        // 懲處 shows only the penalty, whose approval details open on request.
        app.segmentedControls["records-filter"].buttons["懲處"].tap()
        XCTAssertTrue(waitUntil { !self.app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "協助校園活動")).firstMatch.exists })
        let approval = app.buttons["record-approval-m0"]
        reveal(approval)
        approval.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "核定日期：115/10/16")).firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["銷過日期：115/10/23"].waitForExistence(timeout: 5))
        capture("59b-merits-penalty-approval")

        // Search last: an active search replaces the tab bar on iPad. Go back with the page's own back
        // button: on this scrolled page the minimised tab bar may only expand instead of popping.
        app.navigationBars["獎懲紀錄"].buttons.firstMatch.tap()
        let announcementsEntry = app.buttons["campus-公告"]
        XCTAssertTrue(announcementsEntry.waitForExistence(timeout: 5))
        capture("59c-campus-returned-from-records")
        // The hub preserves its scroll position. At AX sizes the shortcut can be above the viewport.
        for _ in 0..<6 where !announcementsEntry.isHittable { app.swipeDown(velocity: .slow) }
        XCTAssertTrue(announcementsEntry.isHittable, "Scroll the campus hub back to the announcement shortcut before tapping it.")
        announcementsEntry.tap()
        let search = app.searchFields["搜尋公告"]
        let reopenedRow = app.buttons["announcement-45055"]
        XCTAssertTrue(waitUntil(timeout: 5) { reopenedRow.exists && reopenedRow.isHittable },
                      "Reopening announcements after records should display the populated list before searching.")
        capture("59d-announcements-reopened-after-records")
        let announcements = app.collectionViews.firstMatch
        XCTAssertTrue(announcements.waitForExistence(timeout: 5))
        for _ in 0..<6 where !search.isHittable { announcements.swipeDown() }
        XCTAssertTrue(search.isHittable, app.debugDescription)
        search.tap()
        search.typeText("獎助")
        XCTAssertTrue(app.buttons["announcement-45040"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["announcement-45055"].exists)
        capture("54-announcements-search")
    }

    func testSchoolSystemCardOpensAndClosesTheSchoolSite() {
        launch(onboarded: true, session: "demo", extra: ["-demoSchoolSystemCard", "YES"])
        tab("校園").tap()
        let card = app.buttons["campus-school-system"]
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        reveal(card)
        XCTAssertTrue(card.label.contains("欣河智慧校園平台"), card.label)
        XCTAssertTrue(card.label.contains("前往校務系統"), card.label)
        capture("70b-campus-school-system")
        card.tap()
        let close = app.buttons["關閉"]
        XCTAssertTrue(close.waitForExistence(timeout: 5))
        close.tap()
        XCTAssertTrue(card.waitForExistence(timeout: 5))
    }

    func testCampusAdaptiveAnnouncementAndCalendar() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo", extra: [
            "-demoPersonalEvents", "YES", "-demoSchoolSystemCard", "YES", "-demoAnnouncementDelayMs", "750",
        ])
        tab("校園").tap()
        let hub = app.buttons["campus-公告"]
        XCTAssertTrue(hub.waitForExistence(timeout: 10))
        let isAccessibilityText = ProcessInfo.processInfo.environment["CONTENT_SIZE"]?.contains("Accessibility") == true
        let usesWideLayout = UIDevice.current.userInterfaceIdiom == .pad
            && app.windows.firstMatch.frame.width >= 820 && !isAccessibilityText
        if usesWideLayout {
            let pinned = app.buttons["campus-pinned"]
            let merits = app.buttons["campus-獎懲"]
            XCTAssertTrue(pinned.exists)
            XCTAssertTrue(merits.exists)
            XCTAssertLessThan(pinned.frame.maxX, hub.frame.minX)
            XCTAssertEqual(hub.frame.minY, merits.frame.minY, accuracy: 1)
        }
        capture("campus-hub")
        captureLandscapeOnPad("campus-hub-landscape")
        let portal = app.buttons["campus-school-system"]
        reveal(portal)
        XCTAssertTrue(portal.isHittable)
        capture("campus-portal")
        for _ in 0..<5 where !hub.isHittable { app.swipeDown(velocity: .slow) }
        XCTAssertTrue(hub.isHittable)
        hub.tap()

        let filter = announcementFilter()
        XCTAssertTrue(filter.waitForExistence(timeout: 10))
        let first = announcementRow("announcement-45055")
        XCTAssertTrue(first.waitForExistence(timeout: 10), "The initial load survives switching from the provisional list to the split view")
        capture("announcements-list")
        XCTAssertTrue(filter.isHittable)
        XCTAssertTrue(app.searchFields.firstMatch.isHittable)
        XCTAssertTrue(announcementMenu.isHittable)
        first.tap()
        let title = app.staticTexts["announcement-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 10))
        let firstTitle = title.label
        capture("announcements-detail")
        XCTAssertTrue(app.descendants(matching: .any)["announcement-share"].exists)
        if usesWideLayout {
            XCTAssertTrue(filter.isHittable, "opening the detail leaves the filters visible")
            XCTAssertLessThan(filter.frame.maxX, title.frame.minX)
            let second = announcementRow("announcement-45072")
            XCTAssertTrue(second.waitForExistence(timeout: 5))
            second.tap()
            XCTAssertTrue(waitUntil { title.exists && title.label != firstTitle })
            XCTAssertTrue(filter.isHittable)
            leaveAnnouncements()
        } else {
            XCTAssertFalse(filter.isHittable, "a narrow or accessibility layout pushes the detail")
            if UIDevice.current.userInterfaceIdiom == .pad,
               app.windows.firstMatch.frame.width == 744, !isAccessibilityText {
                XCUIDevice.shared.orientation = .landscapeLeft
                XCTAssertTrue(waitUntil { filter.isHittable && title.isHittable }, "expanding shows both panels")
                XCTAssertEqual(title.label, firstTitle, "expanding retains the selected announcement")
                XCTAssertLessThan(filter.frame.maxX, title.frame.minX)
                XCUIDevice.shared.orientation = .portrait
                XCTAssertTrue(waitUntil { !filter.isHittable && title.isHittable }, "shrinking keeps the selected detail open")
                XCTAssertEqual(title.label, firstTitle)
                XCUIDevice.shared.orientation = .landscapeLeft
                XCTAssertTrue(waitUntil { filter.isHittable && title.isHittable }, "re-expanding does not leave a compact detail above the split")
                XCTAssertEqual(title.label, firstTitle)
                XCUIDevice.shared.orientation = .portrait
                XCTAssertTrue(waitUntil { !filter.isHittable && title.isHittable })
                let window = app.windows.firstMatch
                window.coordinate(withNormalizedOffset: CGVector(dx: 0.004, dy: 0.5))
                    .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.75, dy: 0.5)))
            } else {
                leaveAnnouncements()
            }
            XCTAssertTrue(filter.waitForExistence(timeout: 5))
            if isAccessibilityText {
                XCTAssertTrue(filter.isHittable, "the filter stays available at the restored scroll position")
            }
            capture("announcements-returned")
            leaveAnnouncements()
        }
        let calendar = app.buttons["campus-行事曆"]
        XCTAssertTrue(calendar.waitForExistence(timeout: 5))
        calendar.tap()
        let day = app.buttons["day-2026-11-19"]
        XCTAssertTrue(day.waitForExistence(timeout: 5))
        day.tap()
        let add = app.buttons["calendar-add"]
        let dayHeading = app.staticTexts["calendar-day-header"]
        XCTAssertTrue(dayHeading.waitForExistence(timeout: 5))
        XCTAssertTrue(dayHeading.label.contains("11月19日"))
        XCTAssertEqual(add.label, "於 11月19日新增")
        XCTAssertLessThan(add.frame.maxY, day.frame.minY, "新增 stays in the toolbar, clear of the events")
        capture("calendar-month")
        let dayPane = app.descendants(matching: .any)["calendar-day-pane"].firstMatch
        if dayPane.exists {
            XCTAssertLessThan(day.frame.maxX, dayHeading.frame.minX)
        }
        app.buttons["calendar-mode-agenda"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["calendar-agenda"].firstMatch.waitForExistence(timeout: 5))
        if dayPane.exists {
            let yesterday = app.buttons["agenda-day-2026-11-18"]
            let agenda = app.descendants(matching: .any)["calendar-agenda"].firstMatch
            for _ in 0..<5 where !yesterday.isHittable { agenda.swipeDown(velocity: .slow) }
            XCTAssertTrue(yesterday.isHittable)
            yesterday.tap()
            XCTAssertTrue(dayHeading.label.contains("11月18日"))
            XCTAssertEqual(add.label, "於 11月18日新增")
        }
        capture("calendar-agenda")
        add.tap()
        XCTAssertTrue(app.textFields["editor-title"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["日期與時間"].exists)
        if isAccessibilityText, UIDevice.current.userInterfaceIdiom == .phone {
            let start = app.descendants(matching: .any)["editor-start"].firstMatch
            reveal(start)
            XCTAssertTrue(start.isHittable)
            let window = app.windows.firstMatch.frame
            XCTAssertGreaterThan(start.frame.minX, window.minX + 16)
            XCTAssertLessThan(start.frame.maxX, window.maxX - 16)
        }
        capture("calendar-editor")
        let details = app.staticTexts["行程細節"]
        reveal(details)
        XCTAssertTrue(details.isHittable)
        capture("calendar-editor-details")
    }

    private func leaveAnnouncements() {
        let back = app.buttons["BackButton"].firstMatch
        if back.isHittable {
            back.tap()
        } else {
            app.navigationBars.buttons.firstMatch.tap()
        }
    }

    private var announcementMenu: XCUIElement { app.buttons["announcements-menu"].firstMatch }

    func testAnnouncementsScrollEveryPageFilterSearchAndRemind() {
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo", extra: ["-demoAnnouncementLoadMoreFailure", "YES"])
        tab("校園").tap()
        XCTAssertTrue(app.buttons["campus-公告"].waitForExistence(timeout: 10))
        capture("70-campus-hub")
        app.buttons["campus-公告"].tap()
        XCTAssertTrue(announcementFilterControl.waitForExistence(timeout: 10))
        XCTAssertTrue(announcementRow("announcement-45055").waitForExistence(timeout: 10))

        // The second page fails once: the footer offers a retry instead of loading in a loop.
        let retry = app.buttons["announcements-load-more-retry"]
        let list = app.collectionViews.firstMatch
        for _ in 0..<12 where !(retry.exists && retry.isHittable) { list.swipeUp() }
        XCTAssertTrue(retry.waitForExistence(timeout: 5))
        capture("71-announcements-load-more-error")
        retry.tap()
        let end = app.staticTexts["announcements-end"]
        for _ in 0..<30 where !end.exists { list.swipeUp() }
        XCTAssertTrue(end.waitForExistence(timeout: 5), "scrolling reaches the last page")
        capture("72-announcements-end")
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "announcement-4"))

        // A notice from a later page opens and can be bookmarked.
        guard let lateID = rows.allElementsBoundByIndex.last(where: { $0.isHittable })?.identifier else {
            return XCTFail("Expected a later-page announcement")
        }
        let late = app.buttons[lateID]
        let lateFrame = late.frame
        late.tap()
        XCTAssertTrue(app.buttons["announcement-bookmark"].waitForExistence(timeout: 5))
        if !announcementMenu.isHittable {
            leaveAnnouncements()
            guard waitUntil({ late.isHittable && abs(late.frame.midY - lateFrame.midY) < 24 }) else {
                capture("72b-announcements-returned-to-later-page")
                return XCTFail("Back must restore \(lateID) at its previous scroll position (before: \(lateFrame), after: \(late.exists ? late.frame : .null))")
            }
            capture("72b-announcements-returned-to-later-page")
            late.tap()
            XCTAssertTrue(app.buttons["announcement-bookmark"].waitForExistence(timeout: 5))
        }
        app.buttons["announcement-bookmark"].tap()
        if !announcementMenu.isHittable { leaveAnnouncements() }
        // Beside an open detail, the split view exposes the floating button without the button trait.
        let top = app.descendants(matching: .any)["announcements-top"].firstMatch
        XCTAssertTrue(top.waitForExistence(timeout: 5))
        top.tap()

        app.buttons["announcements-menu"].tap()
        XCTAssertTrue(app.buttons["announcements-filters"].waitForExistence(timeout: 5))
        capture("73-announcements-menu")
        app.buttons["announcements-filters"].tap()
        XCTAssertTrue(app.buttons["filter-apply"].waitForExistence(timeout: 5))
        app.buttons["filter-unit"].tap()
        XCTAssertTrue(app.buttons["教學組"].waitForExistence(timeout: 5))
        app.buttons["教學組"].tap()
        capture("74-announcement-filters")
        app.buttons["filter-apply"].tap()
        XCTAssertTrue(app.buttons["announcements-clear-filters"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["announcement-45055"].exists)
        capture("75-announcements-filtered")
        app.buttons["announcements-clear-filters"].tap()
        XCTAssertTrue(announcementRow("announcement-45055").exists)

        selectAnnouncementFilter("收藏")
        XCTAssertGreaterThanOrEqual(rows.count, 1, "the later-page bookmark is listed")
        capture("76-announcements-bookmarks")
        selectAnnouncementFilter("全部")

        app.buttons["announcements-menu"].tap()
        app.buttons["announcements-reminders"].tap()
        XCTAssertTrue(app.switches["reminder-toggle"].waitForExistence(timeout: 5))
        let unit = app.buttons["reminder-unit-101"]
        // With large Dynamic Type the unit list starts below the fold.
        for _ in 0..<6 where !unit.waitForExistence(timeout: 2) || !unit.isHittable { app.swipeUp() }
        XCTAssertTrue(unit.isHittable)
        unit.tap()
        XCTAssertEqual(unit.value as? String, "已選取")
        let allUnits = app.buttons["reminder-unit--1"]
        for _ in 0..<6 where !allUnits.exists { app.swipeDown() }
        XCTAssertEqual(allUnits.value as? String, "未選取")
        capture("77-announcement-reminders")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(announcementFilterControl.waitForExistence(timeout: 5))
        leaveAnnouncements()

        let searchButton = app.buttons["搜尋公告與行事曆"].firstMatch
        XCTAssertTrue(searchButton.waitForExistence(timeout: 5))
        searchButton.tap()
        XCTAssertTrue(app.buttons["quick-期末考"].waitForExistence(timeout: 5))
        capture("78-campus-search")
        app.buttons["quick-期末考"].tap()
        XCTAssertTrue(app.buttons["event-demo-e5"].waitForExistence(timeout: 5))
        capture("79-campus-search-results")
        app.buttons["event-demo-e5"].tap()
        XCTAssertTrue(app.staticTexts["event-title"].waitForExistence(timeout: 5))
        capture("80-calendar-event")
        let addCountdown = app.buttons["event-add-countdown"]
        // At accessibility text sizes the half-height sheet keeps its actions below the fold.
        for _ in 0..<4 where !(addCountdown.exists && addCountdown.isHittable) { app.staticTexts["event-title"].swipeUp() }
        addCountdown.tap()
        XCTAssertTrue(app.buttons["已將「期末考」加入首頁倒數元件"].waitForExistence(timeout: 5))
        app.buttons["完成"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.buttons["campus-行事曆"].waitForExistence(timeout: 5))
        app.buttons["campus-行事曆"].tap()
        let search = app.searchFields.firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("段考")
        let calendarResult = app.buttons["event-demo-e3"]
        XCTAssertTrue(calendarResult.waitForExistence(timeout: 5))
        XCTAssertTrue(calendarResult.label.contains("2026年"), calendarResult.label)
        capture("81-calendar-search")
    }

    func testHomeRevealsNewCountdownAddedFromCampusSearch() {
        launch(onboarded: true, session: "demo")
        let title = "校慶運動會"
        let countdown = app.descendants(matching: .any).matching(identifier: "widget-countdown")
            .containing(.staticText, identifier: title).firstMatch
        XCTAssertFalse(countdown.exists, "this event is not one of the demo countdowns")
        tab("校園").tap()
        app.buttons["campus-search"].tap()
        let suggestion = app.buttons["quick-校慶"]
        XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
        suggestion.tap()
        let event = app.buttons["event-demo-e4"]
        XCTAssertTrue(event.waitForExistence(timeout: 5))
        event.tap()
        let eventTitle = app.staticTexts["event-title"]
        XCTAssertTrue(eventTitle.waitForExistence(timeout: 5))
        XCTAssertEqual(eventTitle.label, title)
        let add = app.buttons["event-add-countdown"]
        for _ in 0..<4 where !add.isHittable { eventTitle.swipeUp() }
        XCTAssertTrue(add.isHittable)
        add.tap()
        XCTAssertTrue(app.buttons["已將「\(title)」加入首頁倒數元件"].waitForExistence(timeout: 5))
        capture("campus-new-countdown-added")
        app.buttons["完成"].tap()
        app.navigationBars["校園搜尋"].buttons.firstMatch.tap()
        tab("首頁").tap()
        let window = app.windows.firstMatch
        XCTAssertTrue(waitUntil { countdown.exists && countdown.isHittable && window.frame.contains(countdown.frame) },
                      "Home reveals the newly added school countdown without a swipe")
        capture("campus-new-countdown-revealed")
    }

    func testDemoCalendarShowsNoSearchMatchesWithLiveBackendAvailable() {
        launch(onboarded: true, session: "demo", dataMode: "live")
        tab("校園").tap()
        open("campus-行事曆")
        let query = "no-matching-calendar-event"
        let search = app.searchFields.firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText(query)
        XCTAssertTrue(app.staticTexts["找不到符合「\(query)」的行程"].waitForExistence(timeout: 5))
    }

    func testCampusSearchSourcesAndClear() {
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        app.buttons["campus-search"].tap()
        let suggestion = app.buttons["quick-期末考"]
        XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["搜尋學校公告與尚未結束的行程"].exists)
        capture("campus-search-empty")
        suggestion.tap()
        let event = app.buttons["event-demo-e5"]
        XCTAssertTrue(event.waitForExistence(timeout: 5))
        XCTAssertTrue(event.label.contains("2027年1月8日"), event.label)
        XCTAssertFalse(suggestion.exists)
        capture("campus-search-all")

        let sourceMenu = app.buttons["campus-search-source"]
        let sourceSegments = app.segmentedControls["campus-search-source"]
        XCTAssertTrue(waitUntil { sourceMenu.isHittable || sourceSegments.isHittable })
        func selectSource(_ label: String) {
            if sourceMenu.isHittable {
                sourceMenu.tap()
                let item = app.buttons[label].firstMatch
                XCTAssertTrue(item.waitForExistence(timeout: 5))
                item.tap()
            } else {
                sourceSegments.buttons[label].tap()
            }
        }
        selectSource("學校公告")
        let announcementHeading = app.staticTexts["campus-search-announcements-heading"]
        XCTAssertTrue(announcementHeading.exists)
        XCTAssertFalse(event.exists)
        selectSource("行事曆")
        XCTAssertTrue(event.exists)
        XCTAssertFalse(announcementHeading.exists)
        capture("campus-search-calendar")
        app.buttons["清除搜尋"].tap()
        XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
        XCTAssertFalse(sourceMenu.exists)
        XCTAssertFalse(sourceSegments.exists)
    }

    func testCampusSearchShortScreenLeavesQuickSearchVisible() throws {
        guard UIDevice.current.userInterfaceIdiom == .phone else {
            throw XCTSkip("Phone landscape exercises the compact-height search layout.")
        }
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        app.buttons["campus-search"].tap()
        let suggestion = app.buttons["quick-期中考"]
        XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
        XCTAssertTrue(suggestion.isHittable)
        XCTAssertFalse(app.keyboards.firstMatch.exists)
        app.textFields["campus-search-field"].tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    }

    func testCalendarMonthPagingSelectsFirstOfMonthAndThenToday() {
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        open("campus-行事曆")
        let next = app.buttons["calendar-next"]
        XCTAssertTrue(next.waitForExistence(timeout: 5))
        next.tap()
        XCTAssertEqual(app.buttons["calendar-add"].label, "於 12月1日新增")
        capture("calendar-next-month")
        app.buttons["calendar-previous"].tap()
        XCTAssertEqual(app.buttons["calendar-add"].label, "於 11月18日新增")
    }

    func testCalendarAgendaReturnsToTodayAfterScrolling() throws {
        guard UIDevice.current.userInterfaceIdiom == .phone else {
            throw XCTSkip("This test covers the scrolling single-column agenda.")
        }
        XCUIDevice.shared.orientation = .portrait
        launch(onboarded: true, session: "demo")
        tab("校園").tap()
        open("campus-行事曆")
        app.buttons["calendar-mode-agenda"].tap()

        let agenda = app.descendants(matching: .any)["calendar-agenda"]
        let add = app.buttons["calendar-add"]
        let today = agenda.staticTexts.containing(NSPredicate(format: "label BEGINSWITH %@", "11月18日")).firstMatch
        let todayLabel = "於 11月18日新增"
        XCTAssertTrue(agenda.waitForExistence(timeout: 5))
        XCTAssertTrue(waitUntil { today.exists && today.isHittable && add.label == todayLabel })

        for attempt in 1...2 {
            for _ in 0..<4 where today.isHittable || add.label == todayLabel {
                agenda.swipeUp(velocity: .slow)
            }
            XCTAssertFalse(today.isHittable, "The agenda must scroll away from today first.")
            XCTAssertNotEqual(add.label, todayLabel)
            capture("calendar-agenda-scrolled-\(attempt)")
            app.buttons["calendar-menu"].tap()
            app.buttons["回到今天"].tap()
            let returned = waitUntil { today.exists && today.isHittable && add.label == todayLabel }
            capture("calendar-agenda-returned-to-today-\(attempt)")
            XCTAssertTrue(returned, "Returning to today must scroll, even when today is already selected; add was \(add.label).")
        }
    }

    func testPersonalCalendarEventsAndCampusPin() {
        launch(onboarded: true, session: "demo", extra: ["-demoPersonalEvents", "YES"])
        func starting(_ text: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        }
        func reveal(_ element: XCUIElement, in container: XCUIElement) {
            for _ in 0..<5 where !(element.exists && element.isHittable) { container.swipeUp() }
        }

        // Home 「近期行程」 lists personal events next to school ones and can add one.
        // The widget container owns the identifiers inside it, so find the button by its label.
        let homeAdd = app.buttons["新增個人行程"]
        XCTAssertTrue(waitUntil { self.app.buttons["personal-button"].firstMatch.exists })
        reveal(homeAdd, in: app.windows.firstMatch)
        XCTAssertTrue(homeAdd.isHittable)
        XCTAssertTrue(starting("社團成果發表彩排").exists)
        capture("88-home-events")

        // Only a bookmarked announcement can be pinned; the manual pin replaces the school pin on the hub.
        tab("校園").tap()
        XCTAssertTrue(app.buttons["campus-公告"].waitForExistence(timeout: 10))
        app.buttons["campus-公告"].tap()
        XCTAssertTrue(announcementFilterControl.waitForExistence(timeout: 5))
        announcementRow("announcement-45055").tap()
        let bookmark = app.buttons["announcement-bookmark"]
        let pin = app.buttons["announcement-pin"]
        XCTAssertTrue(bookmark.waitForExistence(timeout: 5))
        XCTAssertFalse(pin.exists, "an announcement that is not bookmarked has no pin action")
        bookmark.tap()
        XCTAssertTrue(pin.waitForExistence(timeout: 5))
        XCTAssertEqual(pin.label, "釘選到校園頁")
        pin.tap()
        XCTAssertTrue(waitUntil { pin.label == "取消釘選到校園頁" }, pin.label)
        capture("95-announcement-pinned")
        let hasVisibleList = announcementFilter().isHittable
        leaveAnnouncements()
        if !hasVisibleList { tab("校園").tap() }
        let hero = app.buttons["campus-pinned"]
        XCTAssertTrue(hero.waitForExistence(timeout: 5))
        XCTAssertTrue(waitUntil { hero.label.contains("釘選公告") }, hero.label)
        capture("96-campus-manual-pin")
        hero.tap()
        XCTAssertTrue(pin.waitForExistence(timeout: 5))
        XCTAssertEqual(pin.label, "取消釘選到校園頁", "the hero opens the pinned announcement")
        pin.tap()
        XCTAssertTrue(waitUntil { pin.label == "釘選到校園頁" }, pin.label)
        XCTAssertTrue(bookmark.exists, "unpinning keeps the bookmark")
        pin.tap()
        XCTAssertTrue(waitUntil { pin.label == "取消釘選到校園頁" }, pin.label)
        bookmark.tap()
        XCTAssertTrue(waitUntil { !pin.exists }, "removing the bookmark removes the pin")
        leaveAnnouncements()
        XCTAssertTrue(hero.waitForExistence(timeout: 5))
        XCTAssertTrue(waitUntil { hero.label.contains("置頂公告") }, hero.label)

        // Month paging, 回到今天 and the date jump keep the selected day in step.
        app.buttons["campus-行事曆"].tap()
        let title = app.buttons["calendar-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["day-2026-11-19"].label.contains("1 筆個人行程"), app.buttons["day-2026-11-19"].label)
        capture("89-calendar-month")
        app.buttons["calendar-next"].tap()
        XCTAssertTrue(waitUntil { title.label == "2026 年 12 月" }, title.label)
        XCTAssertTrue(app.buttons["day-2026-12-01"].isSelected)
        app.buttons["calendar-today"].tap()
        XCTAssertTrue(waitUntil { title.label == "2026 年 11 月" }, title.label)
        XCTAssertFalse(app.buttons["calendar-today"].exists)
        title.tap()
        XCTAssertTrue(app.datePickers.firstMatch.waitForExistence(timeout: 5))
        app.navigationBars["選擇日期"].buttons["完成"].tap()

        // Add, edit and delete a personal event on the selected day.
        app.buttons["day-2026-11-26"].tap()
        XCTAssertTrue(app.staticTexts["calendar-day-header"].waitForExistence(timeout: 5))
        let add = app.buttons["calendar-add"]
        XCTAssertEqual(add.label, "於 11月26日新增")
        capture("90-calendar-day")
        add.tap()
        let field = app.textFields["editor-title"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["editor-save"].isEnabled, "a personal event needs a title")
        focus(field)
        field.typeText("讀書會")
        capture("91-calendar-editor")
        // Typing can still be committing when the tap lands; save once the title has reached the form.
        XCTAssertTrue(app.buttons["editor-save"].wait(for: \.isEnabled, toEqual: true, timeout: 5))
        XCTAssertTrue(waitUntil { field.value as? String == "讀書會" })
        app.buttons["editor-save"].tap()
        let created = starting("讀書會")
        XCTAssertTrue(created.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["day-2026-11-26"].label.contains("1 筆個人行程"), app.buttons["day-2026-11-26"].label)

        created.tap()
        XCTAssertTrue(app.staticTexts["event-title"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["event-title"].label, "讀書會")
        capture("92-calendar-personal-detail")
        let edit = app.buttons["event-edit"]
        reveal(edit, in: app.staticTexts["event-title"])
        edit.tap()
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("延期")
        XCTAssertTrue(waitUntil { field.value as? String == "讀書會延期" })
        app.buttons["editor-save"].tap()
        let edited = starting("讀書會延期")
        XCTAssertTrue(edited.waitForExistence(timeout: 5))

        // A changed draft asks before it is thrown away.
        add.tap()
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("草稿")
        XCTAssertTrue(waitUntil { field.value as? String == "草稿" })
        app.buttons["editor-cancel"].tap()
        let discard = app.buttons["editor-discard"].firstMatch
        XCTAssertTrue(discard.waitForExistence(timeout: 5))
        discard.tap()
        XCTAssertTrue(waitUntil { !field.exists })
        XCTAssertFalse(starting("草稿").exists)

        edited.tap()
        let delete = app.buttons["event-delete"]
        XCTAssertTrue(app.staticTexts["event-title"].waitForExistence(timeout: 5))
        reveal(delete, in: app.staticTexts["event-title"])
        delete.tap()
        let confirm = app.buttons["event-delete-confirm"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        confirm.tap()
        XCTAssertTrue(waitUntil { !edited.exists })
        XCTAssertFalse(app.buttons["day-2026-11-26"].label.contains("個人行程"), app.buttons["day-2026-11-26"].label)

        // The agenda and search include personal events.
        app.buttons["calendar-mode-agenda"].tap()
        let agenda = app.scrollViews["calendar-agenda"]
        XCTAssertTrue(agenda.waitForExistence(timeout: 5))
        let dayPane = app.scrollViews["calendar-day-pane"]
        if dayPane.exists {
            let eventDay = agenda.buttons["agenda-day-2026-11-19"]
            for _ in 0..<6 where !eventDay.isHittable { agenda.swipeUp() }
            XCTAssertTrue(eventDay.isHittable)
            eventDay.tap()
            XCTAssertTrue(dayPane.buttons.matching(NSPredicate(format: "label CONTAINS %@", "社團成果發表彩排")).firstMatch.waitForExistence(timeout: 5))
        } else {
            app.buttons["calendar-menu"].tap()
            app.buttons["回到今天"].tap()
            let agendaRow = agenda.buttons.matching(NSPredicate(format: "label CONTAINS %@", "社團成果發表彩排")).firstMatch
            for _ in 0..<6 where !agendaRow.isHittable { agenda.swipeUp(velocity: .slow) }
            XCTAssertTrue(agendaRow.isHittable)
        }
        capture("93-calendar-agenda")
        let search = app.searchFields.firstMatch
        for _ in 0..<6 where !search.exists { app.windows.firstMatch.swipeDown() }
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("彩排")
        XCTAssertTrue(starting("社團成果發表彩排").waitForExistence(timeout: 5))
        capture("94-calendar-search")
    }

    func testSettingsScreensAndDeleteData() {
        launch(onboarded: true, session: "demo", extra: ["-deleteAllDiagnostics", "YES"])
        guard app.buttons["personal-button"].firstMatch.waitForExistence(timeout: 10) else {
            printPrivacyFailure()
            return XCTFail("The Personal button did not appear before opening Data Settings")
        }
        app.buttons["personal-button"].firstMatch.tap()
        let notifications = app.buttons["settings-通知"]
        XCTAssertTrue(notifications.waitForExistence(timeout: 5))
        XCTAssertTrue(notifications.label.contains("接收 App 更新與公告推播"))
        XCTAssertTrue(app.staticTexts["外觀"].exists)
        XCTAssertTrue(app.staticTexts["啟動與導覽"].exists)
        let pureBlack = app.switches["pure-black-toggle"]
        if let appearance = ProcessInfo.processInfo.environment["APPEARANCE"], appearance != "system" {
            XCTAssertEqual(pureBlack.isEnabled, appearance == "dark")
        }
        capture("60-personal")
        app.swipeUp()
        capture("61-personal-lower")

        let personalList = app.scrollViews.containing(.button, identifier: "settings-通知").firstMatch
        let personalBar = app.navigationBars["個人"]
        for _ in 0..<8 {
            let rowY = notifications.frame.midY
            if rowY < personalBar.frame.maxY {
                personalList.swipeDown(velocity: .slow)
            } else if !notifications.isHittable || rowY > personalList.frame.maxY - 44 {
                personalList.swipeUp(velocity: .slow)
            } else {
                break
            }
        }
        XCTAssertTrue(notifications.isHittable)
        notifications.tap()
        XCTAssertTrue(app.navigationBars["通知"].waitForExistence(timeout: 5))
        toggle("notifications-master")
        capture("62-settings-notifications")
        app.navigationBars.buttons.firstMatch.tap()

        open("settings-排程暫停時段")
        XCTAssertTrue(app.staticTexts["開始時間"].exists, "the pause window can be set while paused checks are disabled")
        XCTAssertTrue(app.staticTexts["結束時間"].exists)
        let pauseMessage = app.staticTexts["pause-message"]
        XCTAssertTrue(pauseMessage.label.hasPrefix("目前未暫停背景檢查"))
        capture("63a-settings-pause-off")
        toggle("pause-enabled")
        XCTAssertTrue(app.staticTexts["開始時間"].waitForExistence(timeout: 5))
        XCTAssertTrue(pauseMessage.label.hasPrefix("每天"))
        capture("63-settings-pause")
        app.navigationBars.buttons.firstMatch.tap()

        let weatherSource = app.buttons["settings-天氣來源"]
        XCTAssertTrue(weatherSource.label.contains("Open-Meteo"))
        open("settings-天氣來源")
        app.buttons["weather-source-cwa"].tap()
        capture("64-settings-weather")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(weatherSource.label.contains("中央氣象署"))

        let appLock = app.buttons["settings-App 鎖定"]
        XCTAssertTrue(appLock.label.contains("開啟 App 時需要驗證"))
        XCTAssertTrue(appLock.label.contains("已關閉"))
        open("settings-App 鎖定")
        toggle("app-lock-toggle")
        capture("65-settings-app-lock")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(appLock.label.contains("已開啟"))
        reveal(appLock)
        capture("65b-personal-lock-enabled")

        open("settings-關於")
        capture("66-settings-about")
        app.buttons["about-licenses"].tap()
        let huninn = app.buttons["license-Huninn-OFL"]
        XCTAssertTrue(huninn.waitForExistence(timeout: 5))
        capture("66b-settings-licenses")
        huninn.tap()
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "SIL Open Font License")).firstMatch.waitForExistence(timeout: 5),
                      "the bundled licence text must load")
        capture("66c-settings-license-huninn")
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()

        open("settings-資料管理")
        XCTAssertTrue(app.staticTexts["設定、首頁與自訂科目"].exists)
        capture("67e-settings-backup")
        open("data-backup-scope")
        XCTAssertTrue(app.navigationBars["備份範圍"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "App 鎖定")).firstMatch.exists)
        capture("67d-settings-backup-scope")
        app.navigationBars["備份範圍"].buttons["完成"].tap()
        let json = app.buttons["data-json"]
        XCTAssertTrue(json.waitForExistence(timeout: 5))
        json.tap()
        let editor = app.textViews["json-editor"]
        XCTAssertTrue(editor.waitForExistence(timeout: 5))
        XCTAssertTrue(NSPredicate(format: "value CONTAINS %@", "clhs-pocket").evaluate(with: editor) || (editor.value as? String)?.contains("clhs-pocket") == true,
                      "the editor starts with the current settings")
        capture("67a-settings-json-editor")
        let apply = app.buttons["json-apply"]
        reveal(apply)
        apply.tap()
        XCTAssertTrue(app.buttons["import-confirm"].waitForExistence(timeout: 5), "valid JSON is previewed before it is applied")
        XCTAssertTrue(app.staticTexts["目前的設定與首頁配置將被取代。"].exists)
        capture("67b-settings-json-preview")
        app.buttons["import-confirm"].tap()
        XCTAssertTrue(app.staticTexts["json-message"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["json-message"].label, "已套用設定。")
        editor.tap()
        editor.typeText("}}")
        XCTAssertTrue((editor.value as? String)?.contains("}}") == true)
        let doneEditing = app.buttons["完成"].firstMatch
        XCTAssertTrue(doneEditing.waitForExistence(timeout: 5))
        doneEditing.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 5))
        let jsonForm = app.collectionViews.firstMatch
        XCTAssertTrue(jsonForm.waitForExistence(timeout: 5))
        for _ in 0..<6 {
            let bar = app.navigationBars["JSON 編輯"]
            if apply.isHittable, apply.frame.midY > bar.frame.maxY,
               apply.frame.midY < jsonForm.frame.maxY - 30 { break }
            jsonForm.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.82))
                .press(forDuration: 0.05, thenDragTo: jsonForm.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.36)))
        }
        XCTAssertTrue(apply.isHittable)
        apply.tap()
        let invalid = app.staticTexts["json-message"]
        XCTAssertTrue(invalid.wait(for: \.label, toEqual: "這不是壢中 Pocket 的設定備份。", timeout: 5),
                      "broken JSON is rejected, not applied")
        XCTAssertFalse(app.buttons["import-confirm"].exists)
        capture("67c-settings-json-invalid")
        let reset = app.buttons["json-reset"]
        for _ in 0..<6 where !reset.isHittable {
            jsonForm.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.82))
                .press(forDuration: 0.05, thenDragTo: jsonForm.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.36)))
        }
        XCTAssertTrue(reset.isHittable)
        reset.tap()
        XCTAssertTrue(invalid.waitForNonExistence(timeout: 5))
        app.navigationBars.buttons.firstMatch.tap()
        capture("67-settings-data")
        let delete = app.buttons["data-delete"]
        reveal(delete)
        delete.tap()
        let confirm = app.buttons["data-delete-confirm"].firstMatch
        let cancel = app.alerts.buttons["data-delete-cancel"].firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()
        XCTAssertTrue(confirm.waitForNonExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars["資料管理"].exists, "cancelling must leave Data Settings open")
        delete.tap()
        guard confirm.waitForExistence(timeout: 5) else {
            captureDeleteAllFailure()
            return XCTFail("Delete-all confirmation did not appear")
        }
        capture("68-settings-delete-confirm")
        confirm.tap()
        // Clearing Spotlight, reminders and Live Activities can take several seconds on a cold simulator.
        let result = app.alerts.firstMatch
        guard result.waitForExistence(timeout: 45) else {
            captureDeleteAllFailure()
            return XCTFail("Delete-all result alert did not appear")
        }
        let title = result.staticTexts.firstMatch.label
        if title != "已刪除資料並登出。" { captureDeleteAllFailure() }
        XCTAssertEqual(title, "已刪除資料並登出。")
        capture("68a-delete-all-result")
        result.buttons["好"].tap()
        let personal = app.buttons["personal-button"].firstMatch
        XCTAssertTrue(personal.waitForExistence(timeout: 10))
        personal.tap()
        for _ in 0..<3 where !app.staticTexts["訪客模式"].exists { app.swipeDown() }
        XCTAssertTrue(app.staticTexts["訪客模式"].waitForExistence(timeout: 5))
        capture("68b-personal-guest")
        let login = app.buttons["personal-login"]
        XCTAssertEqual(app.buttons.matching(identifier: "personal-login").count, 1)
        reveal(login)
        login.tap()
        XCTAssertTrue(app.buttons["login-fill-demo"].waitForExistence(timeout: 5))
        app.buttons["login-fill-demo"].tap()
        app.buttons["login-submit"].tap()
        XCTAssertTrue(app.staticTexts["示範帳號 DEMO-000"].waitForExistence(timeout: 5))
        capture("69-personal-signed-in-again")
    }

    private func captureDeleteAllFailure() {
        capture("68-delete-all-failure")
        let diagnostics = app.staticTexts["delete-all-diagnostics"].firstMatch
        print("Delete-all diagnostics: \(diagnostics.exists ? diagnostics.label : "not accessible")")
        print(app.debugDescription)
    }

    func testAppLockRowAtLargestAccessibilityTextSize() {
        launch(onboarded: true, session: "demo", extra: [
            "-appLockEnabled", "YES",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"
        ])
        XCTAssertTrue(app.buttons["personal-button"].firstMatch.waitForExistence(timeout: 10))
        app.buttons["personal-button"].firstMatch.tap()
        capture("60-personal-axxxxl")

        if UIDevice.current.userInterfaceIdiom == .pad {
            let settings = app.scrollViews.containing(.button, identifier: "settings-App 鎖定").firstMatch
            XCTAssertGreaterThan(settings.frame.height, app.windows.firstMatch.frame.height * 0.65,
                                 "Personal settings should use most of the iPad window, not a short form sheet")
            captureLandscapeOnPad("60-personal-axxxxl-landscape")
        }

        let appLock = app.buttons["settings-App 鎖定"]
        reveal(appLock)
        XCTAssertTrue(appLock.label.contains("開啟 App 時需要驗證"))
        XCTAssertTrue(appLock.label.contains("已開啟"))
        capture("65b-personal-lock-enabled-axxxxl")
        XCTAssertLessThan(appLock.frame.height, app.windows.firstMatch.frame.height / 2, "the status must not squeeze the copy into a narrow column")
    }

    func testBackupActionsFitAtLargestAccessibilityTextSize() {
        launch(onboarded: true, session: "guest", extra: [
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"
        ])
        let personal = app.buttons["personal-button"].firstMatch
        XCTAssertTrue(personal.waitForExistence(timeout: 10))
        personal.tap()
        open("settings-資料管理")

        let export = app.buttons["data-export"]
        let restore = app.buttons["data-import"]
        XCTAssertTrue(export.waitForExistence(timeout: 5))
        XCTAssertTrue(restore.waitForExistence(timeout: 5))
        XCTAssertEqual(export.label, "儲存備份")
        XCTAssertEqual(restore.label, "從檔案還原")
        XCTAssertEqual(restore.frame.height, export.frame.height, accuracy: 2,
                       "the restore action should fit on one line like the save action")
    }

    func testGeneralSettingsUsageAndDeveloperOptions() {
        launch(onboarded: true, session: "demo")
        XCTAssertTrue(app.buttons["personal-button"].firstMatch.waitForExistence(timeout: 10))
        app.buttons["personal-button"].firstMatch.tap()
        let startOnSchedule = app.switches["start-on-schedule"]
        XCTAssertTrue(startOnSchedule.waitForExistence(timeout: 5))
        reveal(startOnSchedule)
        XCTAssertTrue(startOnSchedule.label.contains("從主畫面開啟時直接顯示課表"))
        toggle("start-on-schedule")
        capture("70-personal-start-on-schedule")
        XCTAssertFalse(app.buttons["settings-開發者選項"].exists, "developer options stay hidden until unlocked")
        pickProfilePhoto()

        XCTAssertTrue(app.buttons["settings-使用統計"].label.contains("各功能使用次數"))
        open("settings-使用統計")
        XCTAssertTrue(app.navigationBars["使用統計"].waitForExistence(timeout: 5))
        let usage = app.collectionViews.firstMatch
        let opens = usage.descendants(matching: .any)["usage-personal_open"].firstMatch
        XCTAssertTrue(usage.waitForExistence(timeout: 5))
        for _ in 0..<8 where !opens.isHittable { usage.swipeUp() }
        XCTAssertTrue(opens.isHittable)
        XCTAssertTrue(opens.label.contains("1 次") || (opens.value as? String)?.contains("1 次") == true, "opening 個人 is counted")
        capture("71-settings-usage")
        app.navigationBars.buttons.firstMatch.tap()

        open("settings-關於")
        XCTAssertTrue(app.descendants(matching: .any)["about-source"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["about-feedback"].exists, "意見回饋 opens the same form as Android")
        let version = app.buttons["about-version"]
        for _ in 0..<10 { version.tap() }
        XCTAssertTrue(app.staticTexts["about-developer-message"].waitForExistence(timeout: 5))
        capture("72-settings-about-developer")
        app.navigationBars.buttons.firstMatch.tap()

        open("settings-開發者選項")
        capture("73a-settings-developer")
        open("developer-storage")
        XCTAssertTrue(app.navigationBars["本機資料與儲存空間"].waitForExistence(timeout: 5))
        let storage = app.windows.firstMatch
        for category in ["gradeCache", "scheduleCache", "settings", "session", "webData", "cache"] {
            let control = app.switches["storage-\(category)"]
            let shouldToggle = ["gradeCache", "scheduleCache", "cache"].contains(category)
            let tapLimit = storage.frame.maxY - 100
            for _ in 0..<6 where !control.exists || (category != "settings" && !control.isHittable)
                || (shouldToggle && control.frame.midY > tapLimit) {
                storage.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.80))
                    .press(forDuration: 0.05, thenDragTo: storage.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.53)))
            }
            XCTAssertTrue(control.exists, category)
            if category == "settings" {
                XCTAssertFalse(control.isEnabled, "settings are only removed by 刪除資料")
            } else {
                XCTAssertTrue(control.wait(for: \.isEnabled, toEqual: true, timeout: 10), category)
                if shouldToggle {
                    XCTAssertLessThanOrEqual(control.frame.midY, tapLimit, category)
                    toggle("storage-\(category)")
                }
            }
        }
        capture("73-settings-developer")
        let clear = app.buttons["storage-clear"]
        reveal(clear)
        clear.tap()
        let confirm = app.buttons["storage-clear-confirm"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        confirm.tap()
        XCTAssertTrue(app.staticTexts["storage-freed"].waitForExistence(timeout: 10))
        let error = app.staticTexts["storage-error"]
        XCTAssertFalse(error.exists, error.exists ? error.label : "every chosen area was cleared")
        capture("73b-settings-developer-cleared")
        XCTAssertTrue(app.buttons["settings-使用統計"].exists || app.switches["storage-cache"].exists, "clearing caches keeps the demo signed in")
        app.navigationBars["本機資料與儲存空間"].buttons["完成"].tap()
        let diagnostics = app.buttons["developer-diagnostics"]
        reveal(diagnostics)
        diagnostics.tap()
        let report = app.staticTexts["developer-report"]
        XCTAssertTrue(report.waitForExistence(timeout: 5))
        XCTAssertFalse(report.label.contains("DEMO-000"), "the diagnostic report never carries the account")
        capture("74-settings-developer-report")
        let disable = app.buttons["developer-disable"]
        reveal(disable)
        disable.tap()
        XCTAssertTrue(app.buttons["settings-使用統計"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["settings-開發者選項"].exists)

        // The preference is read at launch: the app now opens on 課表. The screen's own content
        // proves it. The iPad Air 11-inch compact top tab bar marks no tab button as selected at all
        // (the app is on 課表 and other controls report their selected state), so where tabs report
        // a selection it must be 課表 alone, and on the iPhone tab bar it must be reported.
        launch(onboarded: true, session: "demo", extra: ["-startOnSchedule", "YES"])
        XCTAssertTrue(tab("課表").waitForExistence(timeout: 10))
        XCTAssertTrue(app.navigationBars["週課表"].waitForExistence(timeout: 10), "the app did not open on 課表")
        XCTAssertTrue(weekRange.waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["home-edit"].exists, "首頁 is not showing")
        let selectedTabs = {
            self.app.buttons
                .matching(NSPredicate(format: "isSelected == true AND label IN %@", ["首頁", "課表", "成績", "校園"]))
                .allElementsBoundByIndex.map(\.label)
        }
        if app.tabBars.firstMatch.exists {
            XCTAssertTrue(waitUntil { selectedTabs() == ["課表"] })
        } else {
            XCTAssertTrue(selectedTabs().allSatisfy { $0 == "課表" }, "another tab is marked selected")
        }
    }

    private func search(_ identifier: String, _ text: String) {
        let field = app.textFields[identifier]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        reveal(field)
        field.tap()
        if let value = field.value as? String, !value.isEmpty, value != field.placeholderValue {
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: value.count))
        }
        // Submitting closes the keyboard, which can cover the results at large text sizes.
        field.typeText(text + "\n")
    }

    private func editorRow(_ text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@", "dashboard-row-", text)).firstMatch
    }

    private func open(_ identifier: String) {
        let row = app.buttons[identifier]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        reveal(row)
        row.tap()
    }

    private func openScheduleMenuGroup(_ identifier: String) {
        let group = app.buttons[identifier].firstMatch
        if group.exists { group.tap() }
    }

    /// Picks the first library photo for the avatar, then removes it again.
    private func pickProfilePhoto() {
        let avatar = app.buttons["profile-photo"].firstMatch
        XCTAssertTrue(avatar.waitForExistence(timeout: 5))
        // 個人 is a sheet: swiping down while it is already scrolled to the top dismisses it,
        // so only scroll back up while the avatar is out of reach.
        for _ in 0..<6 where !avatar.isHittable || avatar.frame.midY <= app.navigationBars["個人"].frame.maxY {
            app.scrollViews.firstMatch.swipeDown(velocity: .slow)
        }
        XCTAssertTrue(avatar.isHittable, "the avatar is on screen")
        XCTAssertGreaterThan(avatar.frame.midY, app.navigationBars["個人"].frame.maxY)
        XCTAssertEqual(avatar.label, "設定大頭貼")
        avatar.tap()
        XCTAssertTrue(app.navigationBars["Photos"].waitForExistence(timeout: 40), "the photo picker opens")
        let privacyNotice = app.buttons.matching(NSPredicate(format: "label == %@", "Close")).firstMatch
        if privacyNotice.exists { privacyNotice.tap() }
        let photo = app.images.matching(identifier: "PXGGridLayout-Info").firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: 40), "the seeded library photo is available")
        capture("70a-personal-photo-picker")
        // The picker runs out of process, so its cells report as not hittable; tap where the cell is.
        photo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(app.buttons["更換大頭貼"].firstMatch.waitForExistence(timeout: 15), "the picked photo is shown")
        // The new photo can show while the picker is still closing, so wait until the picker is gone.
        XCTAssertTrue(waitUntil(timeout: 15) { !photo.exists && avatar.isHittable }, "the photo picker closes")
        capture("70b-personal-photo")
        // With a photo set, tapping the avatar offers to change or remove it.
        avatar.tap()
        let remove = app.buttons["profile-photo-remove"].firstMatch
        XCTAssertTrue(remove.waitForExistence(timeout: 5))
        remove.tap()
        XCTAssertTrue(app.buttons["設定大頭貼"].firstMatch.waitForExistence(timeout: 5), "the photo can be removed")
    }

    /// Scrolls until the element can be tapped.
    /// Lists only create the rows near the screen, and at accessibility text sizes the unread and
    /// bookmarked rows sorted to the top push the rest out of it. Searches first-page rows from the
    /// top down; scrolling further would load later pages instead.
    @discardableResult
    private func announcementRow(_ identifier: String) -> XCUIElement {
        let row = app.buttons[identifier]
        if !row.waitForExistence(timeout: 5) {
            let top = app.buttons["announcements-top"]
            if top.exists { top.tap() }
            for _ in 0..<10 where !row.exists { app.swipeUp() }
        }
        reveal(row)
        return row
    }

    private func pullToRefreshRecords() {
        XCTAssertFalse(app.buttons["records-refresh"].exists)
        let records = app.scrollViews.firstMatch
        XCTAssertTrue(records.waitForExistence(timeout: 5))
        records.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.40))
            .press(forDuration: 0.1, thenDragTo: records.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.88)),
                   withVelocity: .slow, thenHoldForDuration: 0.5)
    }

    /// At accessibility text sizes the taller cards can leave the list scrolled past its filter.
    private func announcementFilter() -> XCUIElement {
        let filter = announcementFilterControl
        let list = app.collectionViews.firstMatch
        for _ in 0..<8 where !filter.isHittable {
            guard list.exists else { break }
            list.swipeDown()
        }
        return filter
    }

    private var announcementFilterControl: XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier == %@", "announcement-filter"))
            .firstMatch
    }

    private func selectAnnouncementFilter(_ label: String) {
        let filter = announcementFilter()
        if filter.elementType == .button {
            filter.tap()
            app.buttons[label].firstMatch.tap()
        } else {
            filter.buttons[label].tap()
        }
    }

    private func unreadAnnouncementFilterLabel() -> String {
        let filter = announcementFilter()
        if filter.elementType == .button {
            filter.tap()
            let label = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "未讀")).firstMatch.label
            app.tap()
            return label
        }
        return filter.buttons.element(boundBy: 1).label
    }

    private func reveal(_ element: XCUIElement) {
        let screen = app.windows.firstMatch.frame
        for _ in 0..<8 {
            guard element.exists, element.isHittable else { app.swipeUp(); continue }
            // Hittable rows can still sit under the navigation bar or the floating tab bar.
            if element.frame.midY < screen.minY + 120 {
                app.swipeDown(velocity: .slow)
            } else if element.frame.midY > screen.maxY - 110 {
                app.swipeUp(velocity: .slow)
            } else {
                return
            }
        }
    }

    private func toggle(_ identifier: String) {
        let control = app.switches[identifier]
        XCTAssertTrue(control.waitForExistence(timeout: 5))
        let before = control.value as? String
        control.tap()
        if control.value as? String == before {
            control.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        }
        XCTAssertNotEqual(control.value as? String, before)
    }

    private func tab(_ title: String) -> XCUIElement {
        // The iOS 26 tab bar minimises while scrolled down and then shows only the current tab,
        // as a button whose value is "Collapsed". Scrolling back up does not always restore it,
        // so expand it the way a user does: tap the collapsed bar (this keeps the scroll position
        // and does not reselect the tab). Only a real tab-bar button is ever returned.
        guard app.tabBars.firstMatch.waitForExistence(timeout: 2) else {
            // On iPad the sidebar-adaptable tabs sit in a top bar or sidebar, not in a tab bar.
            // A slow first launch can also land here before the tab bar appears, so wait for the tab.
            let buttons = app.buttons.matching(NSPredicate(format: "label == %@", title))
            let cell = app.cells.matching(NSPredicate(format: "label == %@", title)).firstMatch
            var tabItem: XCUIElement?
            let foundTab = waitUntil(timeout: 10) {
                if let button = buttons.allElementsBoundByIndex.first(where: {
                    $0.frame.midY < self.app.windows.firstMatch.frame.minY + 100 && $0.isHittable
                }) {
                    tabItem = button
                    return true
                }
                if cell.exists && cell.isHittable {
                    tabItem = cell
                    return true
                }
                return false
            }
            if !foundTab { printPrivacyFailure() }
            XCTAssertTrue(foundTab, app.debugDescription)
            return tabItem ?? buttons.firstMatch
        }
        let button = app.tabBars.buttons[title]
        // The collapsed bar's one button carries the current tab's title, so reselecting the
        // current tab must expand the bar first: tapping the collapsed button only expands it.
        for _ in 0..<4 where !button.waitForExistence(timeout: 2) || button.value as? String == "Collapsed" {
            let collapsed = app.tabBars.buttons.matching(NSPredicate(format: "value == %@", "Collapsed")).firstMatch
            if collapsed.exists { collapsed.tap() } else { app.swipeDown() }
        }
        return button
    }

    private func printPrivacyFailure() {
        let cover = app.descendants(matching: .any)["privacy-cover"].firstMatch
        print("App state: \(app.state); privacy cover: \(cover.exists ? cover.value as? String ?? "value unavailable" : "not accessible")")
        print(XCUIApplication(bundleIdentifier: "com.apple.springboard").debugDescription)
        print(app.debugDescription)
    }

    func testAppLockCoversTheAppUntilUnlocked() {
        launch(onboarded: true, session: "demo", lockAuth: "manual", extra: ["-appLockEnabled", "YES"])
        let unlock = app.buttons["lock-unlock"]
        XCTAssertTrue(unlock.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["已鎖定"].exists)
        XCTAssertFalse(app.buttons["home-edit"].isHittable)
        capture("80-lock-screen")
        // `-lockAuth manual` cancels every prompt during the first seconds after launch, so keep
        // asking until a prompt succeeds and the lock screen goes away.
        XCTAssertTrue(waitUntil(timeout: 20) {
            if unlock.exists, unlock.isHittable { unlock.tap() }
            return !unlock.exists
        }, "the lock screen never unlocked")
        XCTAssertTrue(app.tabBars.firstMatch.waitForExistence(timeout: 5) || app.buttons["home-edit"].waitForExistence(timeout: 5))
        XCTAssertFalse(unlock.exists)
        capture("81-unlocked-home")
    }

    /// The personal sheet is a separate presentation; the lock must cover it too.
    func testLockCoversAnOpenSheetAfterReturningFromTheBackground() {
        // `relock`: the launch prompt succeeds, later prompts are cancelled.
        launch(onboarded: true, session: "demo", lockAuth: "relock", extra: ["-appLockEnabled", "YES"])
        let personal = app.buttons["personal-button"].firstMatch
        XCTAssertTrue(personal.waitForExistence(timeout: 10))
        personal.tap()
        let name = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "DEMO-000")).firstMatch
        XCTAssertTrue(name.waitForExistence(timeout: 5))

        // `relock` still lets prompts succeed during launch, so return from the background until
        // the app actually locks instead of guessing when that window ends.
        let unlock = app.buttons["lock-unlock"]
        XCTAssertTrue(waitUntil(timeout: 30) {
            XCUIDevice.shared.press(.home)
            _ = self.app.wait(for: .runningBackground, timeout: 5)
            self.app.activate()
            _ = self.app.wait(for: .runningForeground, timeout: 5)
            return unlock.waitForExistence(timeout: 3)
        }, "returning from the background never locked the app")
        XCTAssertFalse(name.exists, "personal data is still exposed to accessibility while locked")
        XCTAssertFalse(app.buttons["sign-out"].exists)
        XCTAssertFalse(app.navigationBars["個人"].exists)
        capture("84-lock-over-personal-sheet")
    }

    /// Production mode as a guest: the public widgets are fed by the live services. What they
    /// show depends on the network, so this only records the screens.
    func testProductionGuestHomeShowsPublicWidgets() throws {
        try requireLiveNetwork()
        launch(onboarded: true, session: "guest", dataMode: "live")
        let edit = app.buttons["home-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10))
        let loading = app.activityIndicators.firstMatch
        _ = waitUntil(timeout: 15) { !loading.exists }
        capture("85-live-guest-home")
        reveal(edit)
        edit.tap()
        let add = app.buttons["add-widget-youbike"]
        XCTAssertTrue(app.buttons["dashboard-done"].waitForExistence(timeout: 5))
        if add.exists || { app.swipeUp(); return add.exists }() {
            reveal(add)
            add.tap()
        }
        for _ in 0..<3 where !app.buttons["dashboard-done"].isHittable { app.swipeDown() }
        app.buttons["dashboard-done"].tap()
        let bike = app.descendants(matching: .any)["widget-youbike"]
        for _ in 0..<5 where !bike.exists { app.swipeUp() }
        XCTAssertTrue(bike.waitForExistence(timeout: 5))
        _ = waitUntil(timeout: 15) { !bike.activityIndicators.firstMatch.exists }
        capture("86-live-guest-youbike")
    }

    /// Production mode: a guest sees real public data and the school's own sign-in page.
    /// No credentials are entered; the page content depends on the network.
    func testProductionGuestReachesTheSchoolLoginScreen() throws {
        try requireLiveNetwork()
        launch(onboarded: true, session: "guest", dataMode: "live", extra: ["-initialTab", "grades"])
        let login = app.buttons["guest-gate-demo"]
        XCTAssertTrue(login.waitForExistence(timeout: 10))
        capture("82-live-guest-gate")
        login.tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 20) || app.buttons["login-retry"].waitForExistence(timeout: 5))
        // Give the school's page time to render; the screenshot is taken either way.
        let loading = app.staticTexts["正在載入…"]
        _ = waitUntil(timeout: 10) { !loading.exists }
        capture("83-live-school-login")
    }

    /// Flows that talk to the school, weather and YouBike servers are opt-in, so a CI gate never
    /// depends on someone else's service: run them with `TEST_RUNNER_LIVE_NETWORK=1`.
    private func requireLiveNetwork() throws {
        try XCTSkipUnless(
            ProcessInfo.processInfo.environment["LIVE_NETWORK"] == "1",
            "Live-network flow; set TEST_RUNNER_LIVE_NETWORK=1 to run it"
        )
    }

    /// Polls a condition until it holds or the timeout passes; returns whether it held.
    @discardableResult
    /// Taps a text field until it holds keyboard focus; a tap during the sheet's presentation can be dropped.
    private func focus(_ field: XCUIElement) {
        for _ in 0..<3 {
            field.tap()
            if waitUntil(timeout: 3, { field.value(forKey: "hasKeyboardFocus") as? Bool == true }) { return }
        }
        XCTFail("\(field.identifier) never received keyboard focus")
    }

    private func waitUntil(timeout: TimeInterval = 10, _ condition: @escaping () -> Bool) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in condition() }, object: nil)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }

    private func capture(_ name: String) {
        // Queries wait for the app to go idle, so transitions have settled before the frame is taken.
        _ = app.wait(for: .runningForeground, timeout: 5)
        _ = app.windows.firstMatch.exists
        let screenshot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        if let directory = ProcessInfo.processInfo.environment["SHOT_DIR"] {
            try? FileManager.default.createDirectory(atPath: directory, withIntermediateDirectories: true)
            try? screenshot.pngRepresentation.write(to: URL(fileURLWithPath: directory).appendingPathComponent("\(name).png"))
        }
    }
}
