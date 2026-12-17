import XCTest

@MainActor
final class PocketPerformanceUITests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
    }

    func testColdLaunch() {
        launchDemo()
        app.terminate()
        let options = XCTMeasureOptions()
        options.iterationCount = 5
        options.invocationOptions = [.manuallyStop]
        measure(metrics: [XCTApplicationLaunchMetric()], options: options) {
            app.launch()
            stopMeasuring()
            XCTAssertTrue(element("home-greeting").waitForExistence(timeout: 10))
            app.terminate()
        }
    }

    func testHomeScroll() {
        launchDemo()
        measureScroll(in: app.scrollViews.firstMatch)
    }

    func testScheduleScroll() {
        launchDemo()
        let tabBar = app.tabBars.firstMatch
        let collapsed = tabBar.buttons.matching(NSPredicate(format: "value == %@", "Collapsed")).firstMatch
        if collapsed.exists { collapsed.tap() }
        let tab = tabBar.buttons["課表"]
        let sidebar = app.cells["課表"].firstMatch
        let schedule = tab.exists && tab.isHittable ? tab
            : (sidebar.exists && sidebar.isHittable ? sidebar : app.buttons["課表"].firstMatch)
        tap(schedule)
        XCTAssertTrue(element("schedule-range").waitForExistence(timeout: 10))
        measureScroll(in: app.scrollViews.firstMatch)
    }

    private func launchDemo() {
        #if DEBUG
        app.launchArguments = [
            "-dataMode", "demo", "-resetLocalState", "YES", "-hasCompletedOnboarding", "YES",
            "-session", "demo", "-lockAuth", "succeed", "-platform.liveActivity", "NO",
        ]
        #endif
        app.terminate()
        app.launch()
        let home = element("home-greeting")
        let next = app.buttons["onboarding-next"]
        XCTAssertTrue(firstElement(withIdentifiers: ["home-greeting", "onboarding-next"]).waitForExistence(timeout: 10))
        if next.exists {
            tap(next)
            tap(next)
            let skip = app.buttons["onboarding-notifications-skip"]
            let proceed = app.buttons["onboarding-notifications-continue"]
            XCTAssertTrue(firstElement(withIdentifiers: ["onboarding-notifications-skip", "onboarding-notifications-continue"])
                .waitForExistence(timeout: 10))
            tap(skip.exists ? skip : proceed)
            tap(app.buttons["onboarding-demo"])
        }
        XCTAssertTrue(home.waitForExistence(timeout: 10))
    }

    private func measureScroll(in scrollView: XCUIElement) {
        XCTAssertTrue(scrollView.waitForExistence(timeout: 10))
        let options = XCTMeasureOptions()
        options.iterationCount = 5
        measure(metrics: [XCTOSSignpostMetric.scrollingAndDecelerationMetric], options: options) {
            scrollView.swipeUp(velocity: .fast)
            scrollView.swipeDown(velocity: .fast)
        }
    }

    private func element(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: identifier).firstMatch
    }

    private func firstElement(withIdentifiers identifiers: [String]) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier IN %@", identifiers)).firstMatch
    }

    private func tap(_ element: XCUIElement) {
        XCTAssertTrue(element.waitForExistence(timeout: 10), element.debugDescription)
        element.tap()
    }
}
