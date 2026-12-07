import PocketShared
import XCTest
@testable import CLHSPocket

@MainActor
final class ScheduleWidgetOptionsTests: XCTestCase {
    private let suite = "ScheduleWidgetOptionsTests"
    private var defaults: UserDefaults!
    /// Wednesday 2026-11-18 10:35: period 3 is in progress.
    private let lessonTime = PlatformClock.parseDemoClock("2026-11-18T10:35")!
    /// After Wednesday's last lesson.
    private let afterSchool = PlatformClock.parseDemoClock("2026-11-18T17:30")!

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: suite)
        defaults.removePersistentDomain(forName: suite)
    }

    private func snapshot(at date: Date) throws -> ScheduleSnapshot {
        guard case let .available(json) = DemoPlatformData().scheduleSnapshot(scheduleNow: date, deviceNow: date) else {
            throw XCTSkip("the demo timetable has no snapshot at \(date)")
        }
        return try XCTUnwrap(ScheduleSnapshot.decode(Data(json.utf8)))
    }

    func testDefaultOptionsKeepTheExistingGlance() throws {
        let snapshot = try snapshot(at: lessonTime)
        var plain = snapshot.glance(at: lessonTime)
        let configured = snapshot.glance(at: lessonTime, options: ScheduleWidgetOptions())
        XCTAssertNil(plain.dayToggle)
        plain.dayToggle = configured.dayToggle
        XCTAssertEqual(plain, configured, "widgets placed before configuration look the same")
    }

    func testAfterSchoolWithoutNextDayTheFinishedDayStaysUntilMidnight() throws {
        let snapshot = try snapshot(at: afterSchool)
        let moving = snapshot.glance(at: afterSchool, options: ScheduleWidgetOptions())
        XCTAssertEqual(moving.state, .dayDone)
        XCTAssertNotNil(moving.next, "by default the widget already shows the next school day")

        let staying = snapshot.glance(at: afterSchool, options: ScheduleWidgetOptions(nextDayAfterSchool: false))
        XCTAssertNil(staying.next)
        XCTAssertFalse(staying.agenda.isEmpty)
        XCTAssertTrue(staying.agenda.allSatisfy { $0.epochDay == staying.entryDay })
        XCTAssertEqual(staying.restText, "今日課程已結束")
        XCTAssertEqual(staying.dayToggle?.label, "明天", "the finished day can still look ahead")
        XCTAssertTrue(staying.keepsFinishedDay)
        XCTAssertEqual(staying.listed, staying.agenda, "the medium widget keeps listing today's lessons")
        XCTAssertFalse(moving.keepsFinishedDay)
    }

    func testTimeOffLeavesTimesOutOfTheSummary() throws {
        let snapshot = try snapshot(at: lessonTime)
        let glance = snapshot.glance(at: lessonTime, options: ScheduleWidgetOptions())
        let current = try XCTUnwrap(glance.current)
        XCTAssertTrue(glance.summary.contains(current.endText))
        XCTAssertFalse(glance.summary(showsTime: false).contains(current.endText))
        XCTAssertTrue(glance.summary(showsTime: false).contains(current.subject))

        let after = try self.snapshot(at: afterSchool).glance(at: afterSchool, options: ScheduleWidgetOptions())
        let next = try XCTUnwrap(after.next)
        XCTAssertTrue(after.summary.contains(next.startText))
        XCTAssertFalse(after.summary(showsTime: false).contains(next.startText))
    }

    func testTomorrowButtonShowsTheNextSchoolDayAndResetsTheNextDay() throws {
        let snapshot = try snapshot(at: lessonTime)
        let today = snapshot.glance(at: lessonTime, options: ScheduleWidgetOptions())
        let toggle = try XCTUnwrap(today.dayToggle)
        XCTAssertEqual(toggle.label, "明天")
        XCTAssertTrue(toggle.forward)

        ScheduleWidgetDay.toggle(day: toggle.day, defaults: defaults)
        XCTAssertEqual(ScheduleWidgetDay.shownOn(defaults), toggle.day)
        let tomorrow = snapshot.glance(at: lessonTime, options: ScheduleWidgetOptions(), nextDayShownOn: ScheduleWidgetDay.shownOn(defaults))
        XCTAssertTrue(tomorrow.previewsNextDay)
        XCTAssertNil(tomorrow.current)
        XCTAssertFalse(tomorrow.agenda.isEmpty)
        XCTAssertTrue(tomorrow.agenda.allSatisfy { $0.epochDay == toggle.day + 1 })
        XCTAssertTrue(tomorrow.headline.hasPrefix("明天"), tomorrow.headline)
        XCTAssertEqual(tomorrow.dayToggle?.label, "今天")

        // A flag from an earlier day is ignored, so the widget is back on today.
        let stale = snapshot.glance(at: lessonTime, options: ScheduleWidgetOptions(), nextDayShownOn: toggle.day - 1)
        XCTAssertFalse(stale.previewsNextDay)

        ScheduleWidgetDay.toggle(day: toggle.day, defaults: defaults)
        XCTAssertNil(ScheduleWidgetDay.shownOn(defaults))
    }

    func testPauseIsMirroredForControlCenterAndClearedWithTheSession() async {
        let mirror = UserDefaults(suiteName: suite + ".mirror")!
        mirror.removePersistentDomain(forName: suite + ".mirror")
        let center = PocketNotificationCenter(
            scheduler: SystemNotificationScheduler(),
            capabilities: NotificationCapabilityStore(defaults: defaults),
            defaults: defaults,
            pauseMirror: mirror
        )
        XCTAssertFalse(CoursePause.isPaused(at: lessonTime, defaults: mirror))
        center.coursePausedUntilMillis = PocketPlatform.shared.coursePauseEndMillis(nowMillis: lessonTime.epochMillis)
        XCTAssertTrue(CoursePause.isPaused(at: lessonTime, defaults: mirror))
        XCTAssertFalse(CoursePause.isPaused(at: lessonTime.addingTimeInterval(86_400), defaults: mirror), "it ends at midnight")
        center.coursePausedUntilMillis = 0
        XCTAssertFalse(CoursePause.isPaused(at: lessonTime, defaults: mirror))
    }

    func testIntentPauseNeedsASession() async {
        let coordinator = PocketPlatformCoordinator(defaults: defaults)
        coordinator.removeSearchIndex = {}

        await coordinator.sessionChanged(signedIn: false)
        coordinator.notifications.coursePausedUntilMillis = 0
        await coordinator.setCoursePause(true, now: lessonTime)
        XCTAssertFalse(coordinator.notifications.isCoursePaused(at: lessonTime), "a guest has no reminders to pause")

        await coordinator.sessionChanged(signedIn: true)
        await coordinator.setCoursePause(true, now: lessonTime)
        XCTAssertTrue(coordinator.notifications.isCoursePaused(at: lessonTime))
        coordinator.notifications.coursePausedUntilMillis = 0
        await coordinator.sessionChanged(signedIn: false)
    }
}
