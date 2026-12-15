import SwiftUI
import PocketShared
import XCTest
@testable import CLHSPocket

@MainActor
final class SystemIntegrationTests: XCTestCase {
    func testLinksCarryOnlyAValidIdentifier() {
        XCTAssertEqual(PocketDeepLink(url: URL(string: "clhspocket://announcement/45072")!), .announcement("45072"))
        XCTAssertEqual(PocketDeepLink(url: URL(string: "clhspocket://grades/113_2_E2")!), .exam("113_2_E2"))
        XCTAssertEqual(PocketDeepLink(url: URL(string: "clhspocket://calendar/new")!), .newPersonalEvent)
        for link in [PocketDeepLink.announcement("a-1"), .exam("114_1_E4"), .newPersonalEvent] {
            XCTAssertEqual(PocketDeepLink(url: link.url), link)
        }
        let rejected = [
            "clhspocket://announcement", "clhspocket://announcement/a%20b", "clhspocket://announcement/1/2",
            "clhspocket://announcement/\(String(repeating: "1", count: 65))", "clhspocket://grades/113_2_E2?x=1",
            "clhspocket://grades/%E6%88%90", "clhspocket://calendar/edit", "clhspocket://home/1",
        ]
        for text in rejected {
            XCTAssertNil(PocketDeepLink(url: URL(string: text)!), text)
        }
    }

    func testEveryListedExamTravelsInALink() {
        let keys = AppModel(platformCoordinator: PocketPlatformCoordinator(), usesDemoData: true)
            .dataSource.gradeTerms().flatMap { $0.exams.map(\.value) }
        XCTAssertFalse(keys.isEmpty)
        for key in keys {
            XCTAssertEqual(PocketDeepLink.grades(exam: key), .exam(key))
            XCTAssertEqual(PocketDeepLink(url: PocketDeepLink.exam(key).url), .exam(key), key)
        }
        XCTAssertNil(PocketDeepLink(url: URL(string: "clhspocket://grades/a%7Cb%7Cc")!))
    }

    func testCapabilityKeepsATypedDestinationForOneUse() {
        let defaults = UserDefaults(suiteName: "capability-\(UUID())")!
        let store = NotificationCapabilityStore(defaults: defaults)
        let token = store.issue(for: "grade", link: .exam("113_2_E2"))
        XCTAssertEqual(store.link(for: token), .exam("113_2_E2"), "looking does not redeem")
        XCTAssertEqual(store.consume(token), .exam("113_2_E2"))
        XCTAssertNil(store.consume(token))

        // Tokens written by the previous version store a bare host name.
        defaults.set(["old": ["id": "x", "link": "announcements"]], forKey: "platform.notificationCapabilities")
        XCTAssertEqual(store.consume("old"), .announcements)
    }

    func testAnnouncementAlertOpensASingleNewAnnouncement() {
        let latest = [AnnouncementHeadline(id: "3", title: "c"), AnnouncementHeadline(id: "2", title: "b"), AnnouncementHeadline(id: "1", title: "a")]
        XCTAssertEqual(PocketDeepLink.announcement(fresh: latest, seen: ["1", "2"]), .announcement("3"))
        XCTAssertEqual(PocketDeepLink.announcement(fresh: latest, seen: ["1"]), .announcements)
        XCTAssertEqual(PocketDeepLink.grades(exam: "113_2_E2"), .exam("113_2_E2"))
        XCTAssertEqual(PocketDeepLink.grades(exam: "bad key"), .grades)
    }

    func testOpeningIdentifiedLinks() {
        let model = AppModel(platformCoordinator: PocketPlatformCoordinator(), usesDemoData: true)
        model.hasCompletedOnboarding = true
        model.open(.announcement("45072"))
        XCTAssertEqual(model.selectedTab, .campus)
        XCTAssertEqual(model.paths[.campus], [.announcements, .announcement("45072")])

        model.open(.exam("113_2_E1"))
        XCTAssertEqual(model.selectedTab, .grades)
        XCTAssertTrue(model.takeGradesFocus())
        XCTAssertEqual(model.takeGradesFocusExam(), "113_2_E1")

        model.open(.newPersonalEvent)
        XCTAssertEqual(model.paths[.campus], [.calendar])
        XCTAssertEqual(model.takePersonalEventRequest(), PersonalEventPrefill())
        XCTAssertNil(model.takePersonalEventRequest(), "the editor opens once")
    }

    func testAdaptiveAnnouncementsOpenAndResizeInTheirOwnTab() {
        let model = AppModel(platformCoordinator: PocketPlatformCoordinator(), usesDemoData: true)
        model.paths = [.home: [.announcements], .campus: [.announcements]]

        model.selectAnnouncement("45055", in: .home)
        XCTAssertEqual(model.paths[.home], [.announcements, .compactAnnouncement("45055")])
        XCTAssertEqual(model.paths[.campus], [.announcements])

        model.selectAnnouncement("45072", in: .campus)
        model.resizeAnnouncements(showsSplit: true, visibleRoute: .compactAnnouncement("45055"), in: .home)
        XCTAssertEqual(model.paths[.home], [.announcements])
        XCTAssertEqual(model.announcementNavigation(for: .home).selection, "45055")
        XCTAssertEqual(model.paths[.campus], [.announcements, .compactAnnouncement("45072")])

        model.path(for: .campus).wrappedValue.removeLast()
        XCTAssertNil(model.announcementNavigation(for: .campus).selection)
        XCTAssertEqual(model.announcementNavigation(for: .home).selection, "45055")
    }

    func testQuickActionsUseTheLinkRouter() {
        XCTAssertEqual(PocketQuickAction.allCases.map(\.link), [.schedule, .announcements, .calendar, .newPersonalEvent])
        let declared = (Bundle.main.object(forInfoDictionaryKey: "UIApplicationShortcutItems") as? [[String: Any]] ?? [])
            .compactMap { $0["UIApplicationShortcutItemType"] as? String }
        XCTAssertEqual(declared, PocketQuickAction.allCases.map(\.rawValue))
    }

    func testIntentsAnswerNothingWhileRestricted() {
        let defaults = UserDefaults(suiteName: "intents-\(UUID())")!
        XCTAssertTrue(PocketIntentPrivacy.isRestricted(defaults: defaults), "nothing published counts as restricted")
        PocketIntentPrivacy.publish(restricted: false, defaults: defaults)
        XCTAssertFalse(PocketIntentPrivacy.isRestricted(defaults: defaults))
        PocketIntentPrivacy.publish(restricted: true, defaults: defaults)
        XCTAssertTrue(PocketIntentPrivacy.isRestricted(defaults: defaults))
        PocketIntentPrivacy.publish(restricted: false, locked: true, defaults: defaults)
        XCTAssertTrue(PocketIntentPrivacy.isRestricted(defaults: defaults))

        XCTAssertEqual(PocketLessonAnswer.nextLesson(ScheduleGlance(state: .empty, date: .now)).text, "開啟 App 查看")
        XCTAssertEqual(PocketLessonAnswer.today(ScheduleGlance(state: .expired, date: .now)).text, "開啟 App 查看")
    }

    @MainActor
    func testSpotlightClearInvalidatesPendingReplacements() async throws {
        let mutations = SpotlightMutations()
        let starting = expectation(description: "replacement started")
        var release: CheckedContinuation<Void, Never>?
        var indexed = false
        var deleted = false
        mutations.replace { isCurrent in
            await withCheckedContinuation {
                release = $0
                starting.fulfill()
            }
            if isCurrent() { indexed = true }
        }
        await fulfillment(of: [starting], timeout: 2)
        Task { @MainActor in release?.resume() }
        try await mutations.clear { deleted = true }
        XCTAssertFalse(indexed)
        XCTAssertTrue(deleted)
    }

    func testSpotlightClearTimeoutDoesNotAcknowledgeQueuedDeletion() async throws {
        let mutations = SpotlightMutations()
        let starting = expectation(description: "replacement started")
        var release: CheckedContinuation<Void, Never>?
        mutations.replace { _ in
            await withCheckedContinuation {
                release = $0
                starting.fulfill()
            }
        }
        await fulfillment(of: [starting], timeout: 2)
        var deleted = false
        do {
            try await mutations.clear(timeout: .zero) { deleted = true }
            XCTFail("The queued deletion was not confirmed")
        } catch {
            XCTAssertEqual(error as? SpotlightMutations.ClearTimeout, .waitingForEarlierMutations)
        }
        XCTAssertFalse(deleted)
        release?.resume()
        try await mutations.clear {}
        XCTAssertTrue(deleted, "A retry still waits for the timed-out mutation")
    }

    func testNextLessonAnswersFromTheSnapshot() {
        let now = Date()
        let glance = ScheduleSnapshot.sample(now: now).glance(at: now)
        let next = PocketLessonAnswer.nextLesson(glance)
        XCTAssertTrue(next.text.hasPrefix("現在是第"), next.text)
        XCTAssertEqual(next.focusId, glance.current?.id)
        let today = PocketLessonAnswer.today(glance)
        XCTAssertEqual(today.lessons, glance.today)
        XCTAssertTrue(today.text.contains("國語文"), today.text)
    }

    func testSpotlightIndexesOnlySchoolEvents() {
        let now = Date()
        let school = CalendarItem(id: "s", sourceId: "s", title: "段考", start: now, end: now + 3600, isAllDay: true, location: nil, source: .school)
        let old = CalendarItem(id: "o", sourceId: "o", title: "舊", start: now - 90 * 86_400, end: now - 89 * 86_400, isAllDay: true, location: nil, source: .school)
        let personal = CalendarItem(id: "p", sourceId: "p", title: "看牙醫", start: now, end: now + 3600, isAllDay: false, location: nil, source: .personal)
        let entries = PocketSpotlight.calendarEntries([school, old, personal], now: now)
        XCTAssertEqual(entries.map(\.title), ["段考"])
        XCTAssertEqual(PocketSpotlight.link(forIdentifier: entries[0].id), .calendar)
        XCTAssertEqual(PocketSpotlight.link(forIdentifier: "clhspocket://announcement/9"), .announcement("9"))
        XCTAssertNil(PocketSpotlight.announcementEntry(id: "../x", title: "t"))
        XCTAssertFalse(PocketSpotlight.screens.contains { $0.title.contains("出缺勤") || $0.title.contains("獎懲") })
    }

    func testWeekStepMovesWithinListedWeeks() {
        var set: Int?
        let step = PocketWeekStep(offsets: [-1, 0, 2], current: 0) { set = $0 }
        XCTAssertTrue(step.canMove(-1))
        step.move(1)
        XCTAssertEqual(set, 2)
        XCTAssertFalse(PocketWeekStep(offsets: [0], current: 0) { _ in }.canMove(1))
        PocketWeekStep(offsets: [], current: 3) { set = $0 }.move(-1)
        XCTAssertEqual(set, 2, "an unloaded week list does not block the arrows")
    }

    func testSnippetRendersForScreenshots() throws {
        guard let directory = ProcessInfo.processInfo.environment["SHOT_DIR"] else { throw XCTSkip("set SHOT_DIR to render the Siri snippet") }
        let now = Date()
        let glance = ScheduleSnapshot.sample(now: now).glance(at: now)
        for (name, answer) in [("next", PocketLessonAnswer.nextLesson(glance)), ("today", PocketLessonAnswer.today(glance))] {
            for scheme in [ColorScheme.light, .dark] {
                for size in [DynamicTypeSize.large, .accessibility2] {
                    let view = PocketLessonSnippet(answer: answer)
                        .frame(width: 360)
                        .background(scheme == .dark ? Color.black : Color.white)
                        .environment(\.colorScheme, scheme)
                        .dynamicTypeSize(size)
                    let renderer = ImageRenderer(content: view)
                    renderer.scale = 3
                    let image = try XCTUnwrap(renderer.uiImage)
                    let file = "b-siri-\(name)-\(scheme == .dark ? "dark" : "light")\(size == .large ? "" : "-ax").png"
                    try image.pngData()?.write(to: URL(fileURLWithPath: directory).appendingPathComponent(file))
                }
            }
        }
    }
}
