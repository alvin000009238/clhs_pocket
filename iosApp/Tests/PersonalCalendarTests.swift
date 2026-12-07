import XCTest
@testable import CLHSPocket

@MainActor
final class PersonalCalendarTests: XCTestCase {
    @MainActor
    func testDeferredCalendarDoesNotReadUntilExplicitlyLoaded() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let file = directory.appendingPathComponent("calendar.json")
        try Data("not a calendar".utf8).write(to: file)
        let calendar = PersonalCalendarStore(url: file, loadImmediately: false)
        XCTAssertFalse(calendar.readFailed)
        calendar.reload()
        XCTAssertTrue(calendar.readFailed)
        XCTAssertEqual(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        #if !targetEnvironment(simulator)
        XCTAssertEqual(try FileManager.default.attributesOfItem(atPath: file.path)[.protectionKey] as? FileProtectionType, .complete)
        #endif
    }
    private var url: URL!

    func testSavingBeforeDeferredLoadDoesNotOverwriteExistingEvents() throws {
        let first = event()
        try PersonalCalendarStore(url: url).save(first, isNew: true)
        let deferred = PersonalCalendarStore(url: url, loadImmediately: false)
        let next = event("考試")
        XCTAssertThrowsError(try deferred.save(next, isNew: true))
        XCTAssertEqual(PersonalCalendarStore(url: url).events.map(\.id), [first.id])
        deferred.reload()
        try deferred.save(next, isNew: true)
        XCTAssertEqual(PersonalCalendarStore(url: url).events.map(\.id), [first.id, next.id])
    }

    override func setUp() {
        url = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
            .appendingPathComponent("personal_calendar.json")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: url.deletingLastPathComponent())
    }

    private func event(_ title: String = "社團", id: String = PersonalCalendarEvent.newID(),
                       time: PersonalCalendarEvent.Time = .allDay(startDate: "2026-12-15", endDateExclusive: "2026-12-16")) -> PersonalCalendarEvent {
        PersonalCalendarEvent(id: id, title: title, time: time)
    }

    func testSavesEditsDeletesAndClearsInAVersionedFileExcludedFromBackup() throws {
        let store = PersonalCalendarStore(url: url)
        var first = event()
        try store.save(first, isNew: true)
        try store.save(event("考試"), isNew: true)
        first.title = "  社團成果  "
        try store.save(first, isNew: false)
        let reopened = PersonalCalendarStore(url: url)
        XCTAssertEqual(reopened.events.map(\.title), ["社團成果", "考試"])
        let json = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any]
        XCTAssertEqual(json?["version"] as? Int, 1)
        XCTAssertEqual(try url.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)

        try reopened.delete(id: first.id)
        XCTAssertEqual(PersonalCalendarStore(url: url).events.map(\.title), ["考試"])
        try reopened.clear()
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertTrue(PersonalCalendarStore(url: url).events.isEmpty)
    }

    func testImportedCountdownsKeepLongTitlesAndStayEditable() throws {
        let long = String(repeating: "長", count: 150)
        let imported = event(long)
        let store = PersonalCalendarStore(url: url)
        XCTAssertThrowsError(try store.save(imported, isNew: true), "a new event keeps the 100 character limit")
        try store.importLegacyCountdowns([imported])

        let reopened = PersonalCalendarStore(url: url)
        XCTAssertFalse(reopened.readFailed)
        XCTAssertEqual(reopened.event(id: imported.id)?.title, long)
        var edited = imported
        edited.title = long + "！"
        XCTAssertThrowsError(try reopened.save(edited, isNew: false), "an edit may not grow past the imported title")
        edited.title = String(long.dropLast())
        try reopened.save(edited, isNew: false)
        XCTAssertEqual(PersonalCalendarStore(url: url).event(id: imported.id)?.title.count, 149)
    }

    func testRestoringTheSameCountdownsAgainDoesNotRecreateDeletedEvents() throws {
        let store = PersonalCalendarStore(url: url)
        let imported = event("畢業旅行")
        try store.importLegacyCountdowns([imported, imported])
        XCTAssertEqual(store.events.map(\.id), [imported.id])

        try store.delete(id: imported.id)
        let restored = PersonalCalendarStore(url: url)
        XCTAssertEqual(restored.importedCountdownIds, [imported.id])
        try restored.importLegacyCountdowns([imported, event("新的倒數")])
        XCTAssertEqual(PersonalCalendarStore(url: url).events.map(\.title), ["新的倒數"])
    }

    func testRejectsInvalidEventsDuplicatesAndMissingEdits() throws {
        let store = PersonalCalendarStore(url: url)
        let saved = event()
        try store.save(saved, isNew: true)
        XCTAssertThrowsError(try store.save(saved, isNew: true)) { XCTAssertEqual($0 as? PersonalCalendarStore.StoreError, .conflict) }
        XCTAssertThrowsError(try store.save(event(), isNew: false)) { XCTAssertEqual($0 as? PersonalCalendarStore.StoreError, .missing) }
        let invalid = [
            event(" "),
            event(String(repeating: "字", count: 101)),
            event(id: "not-a-uuid"),
            event(id: UUID().uuidString.uppercased()),
            event(time: .allDay(startDate: "2026-12-15", endDateExclusive: "2026-12-15")),
            event(time: .timed(startMillis: 2_000, endMillis: 2_000)),
            PersonalCalendarEvent(id: PersonalCalendarEvent.newID(), title: "a", time: .timed(startMillis: 0, endMillis: 1),
                                  location: String(repeating: "x", count: 151)),
            PersonalCalendarEvent(id: PersonalCalendarEvent.newID(), title: "a", time: .timed(startMillis: 0, endMillis: 1),
                                  note: String(repeating: "x", count: 2001)),
        ]
        for item in invalid {
            XCTAssertThrowsError(try store.save(item, isNew: true)) { XCTAssertEqual($0 as? PersonalCalendarStore.StoreError, .invalid) }
        }
        XCTAssertEqual(PersonalCalendarStore(url: url).events, [saved])
    }

    func testUnreadableOrNewerFileIsKeptAndBlocksWritesUntilCleared() throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let newer = Data(#"{"version":2,"events":[]}"#.utf8)
        try newer.write(to: url)
        let store = PersonalCalendarStore(url: url)
        XCTAssertTrue(store.readFailed)
        XCTAssertThrowsError(try store.save(event(), isNew: true)) { XCTAssertEqual($0 as? PersonalCalendarStore.StoreError, .unreadable) }
        XCTAssertEqual(try Data(contentsOf: url), newer, "an unreadable file is never overwritten")
        try store.clear()
        XCTAssertFalse(store.readFailed)
        try store.save(event(), isNew: true)
    }

    func testOpeningAndSavingAnUntouchedFutureEventKeepsItsBounds() {
        let id = PersonalCalendarEvent.newID()
        let start = Int64(Date.now.addingTimeInterval(30 * 86_400).timeIntervalSince1970 * 1000) / 60_000 * 60_000
        let events = [
            PersonalCalendarEvent(id: id, title: "旅行", time: .allDay(startDate: "2030-01-02", endDateExclusive: "2030-01-05")),
            PersonalCalendarEvent(id: id, title: "彩排", time: .timed(startMillis: start, endMillis: start + 5_400_000),
                                  location: "禮堂", note: "帶譜"),
        ]
        for event in events {
            var draft = PersonalEventDraft(event: event)!
            XCTAssertEqual(draft.event(id: id), event)
            draft.title = "改名"
            var renamed = event
            renamed.title = "改名"
            XCTAssertEqual(draft.event(id: id), renamed, "renaming keeps the dates")
            let length = draft.end.timeIntervalSince(draft.start)
            draft.moveStart(to: draft.start.addingTimeInterval(86_400))
            XCTAssertEqual(draft.end.timeIntervalSince(draft.start), length, "moving the start keeps the length")
        }
    }

    // MARK: Agenda

    private func item(_ start: String, _ end: String, allDay: Bool = true, source: CalendarItem.Source = .school) -> CalendarItem {
        let parse: (String) -> Date = { allDay ? SchoolCalendar.day($0)! : SchoolCalendar.dateTime($0)! }
        return CalendarItem(id: UUID().uuidString, sourceId: "x", title: "t", start: parse(start), end: parse(end),
                            isAllDay: allDay, location: nil, source: source)
    }

    func testSearchNeedsEveryTermInTheTitleLocationOrNote() {
        let now = SchoolCalendar.day("2026-12-01")!
        func event(_ title: String, location: String?, note: String = "") -> CalendarItem {
            CalendarItem(id: UUID().uuidString, sourceId: "x", title: title, start: SchoolCalendar.day("2026-12-10")!,
                         end: SchoolCalendar.day("2026-12-11")!, isAllDay: true, location: location, note: note, source: .personal)
        }
        let exam = event("期中考", location: "松風館")
        let gym = event("期中考", location: "體育館", note: "帶 2B 鉛筆")
        let all = [exam, gym]
        func found(_ query: String) -> Set<CalendarItem> { Set(CalendarAgenda.search(all, query: query, now: now).upcoming) }

        XCTAssertEqual(found("期中考 松風館"), [exam], "terms may match different fields")
        XCTAssertEqual(found("期中考\u{3000}松風館"), [exam], "a full-width space separates terms too")
        XCTAssertEqual(found("期中考 2b"), [gym], "notes count and case is ignored")
        XCTAssertEqual(found("期中考 禮堂"), [], "a term matching nothing excludes the event")
        XCTAssertEqual(found("期中考"), Set(all), "a single term behaves as before")
        XCTAssertEqual(found("松風"), [exam])
        XCTAssertEqual(found(" \u{3000} "), [])
    }

    func testEndExclusiveDaysDoNotSpillIntoTheNextDay() {
        let day = SchoolCalendar.day("2026-12-16")!
        let allDay = item("2026-12-14", "2026-12-16")
        XCTAssertEqual(CalendarAgenda.days(of: allDay).map(SchoolCalendar.key), ["2026-12-14", "2026-12-15"])
        XCTAssertTrue(CalendarAgenda.items([allDay], on: day).isEmpty)
        let midnight = item("2026-12-15T22:00", "2026-12-16T00:00", allDay: false)
        XCTAssertEqual(CalendarAgenda.days(of: midnight).map(SchoolCalendar.key), ["2026-12-15"])
        let moment = item("2026-12-16T00:00", "2026-12-16T00:00", allDay: false)
        XCTAssertEqual(CalendarAgenda.items([moment], on: day).count, 1, "a moment at midnight belongs to its own day")
        XCTAssertTrue(CalendarAgenda.items([moment], on: SchoolCalendar.day("2026-12-15")!).isEmpty)
    }

    func testAgendaCoversEveryDayOfCrossDayEventsAndClipsTimes() {
        let today = SchoolCalendar.day("2026-12-01")!
        let trip = item("2026-12-30", "2027-01-02", source: .personal)
        let overnight = item("2026-12-10T22:00", "2026-12-11T02:00", allDay: false)
        let agenda = CalendarAgenda.agenda([trip, overnight], including: today)
        XCTAssertEqual(agenda.map { SchoolCalendar.key($0.day) },
                       ["2026-12-01", "2026-12-10", "2026-12-11", "2026-12-30", "2026-12-31", "2027-01-01"])
        XCTAssertEqual(CalendarAgenda.schedule(overnight, on: SchoolCalendar.day("2026-12-10")!), "22:00 – 24:00")
        XCTAssertEqual(CalendarAgenda.schedule(overnight, on: SchoolCalendar.day("2026-12-11")!), "00:00 – 02:00")
        XCTAssertEqual(CalendarAgenda.schedule(trip, on: SchoolCalendar.day("2026-12-31")!), "2026年12月30日 – 2027年1月1日")
        XCTAssertEqual(CalendarAgenda.supporting(trip, on: today), "2026年12月30日 – 2027年1月1日 · 個人")
    }

    func testWeekTracksUseThreeLanesAndCountTheRest() {
        let week = SchoolCalendar.day("2026-12-13")!
        let long = item("2026-12-12", "2026-12-16")
        let others = (0..<3).map { _ in item("2026-12-14", "2026-12-15") }
        let layout = CalendarAgenda.tracks(weekStart: week, items: [long] + others)
        XCTAssertEqual(layout.tracks.first, .init(start: 0, end: 2, lane: 0, source: .school, isAllDay: true))
        XCTAssertEqual(layout.tracks.count, 3)
        XCTAssertEqual(layout.hidden, [0, 1, 0, 0, 0, 0, 0])
        XCTAssertEqual(CalendarAgenda.spokenLabel(SchoolCalendar.day("2026-12-15")!, isToday: false, items: [long, others[0]]),
                       "2026 年 12 月 15 日 星期二，2 筆校方行程")
    }

    // MARK: Campus pin

    func testCampusPinRequiresABookmarkReplacesAndFollowsIt() {
        XCTAssertNil(CampusPinRule.pin("a", bookmarks: []), "only a bookmarked announcement can be pinned")
        XCTAssertEqual(CampusPinRule.pin("b", bookmarks: ["a", "b"]), "b", "a new pin replaces the old one")
        XCTAssertEqual(CampusPinRule.unpinned("b", id: "a"), "b", "unpinning another id changes nothing")
        XCTAssertNil(CampusPinRule.unpinned("b", id: "b"))
        XCTAssertEqual(CampusPinRule.kept("a", bookmarks: ["a", "b"]), "a")
        XCTAssertNil(CampusPinRule.kept("a", bookmarks: ["b"]), "removing the bookmark removes its pin")
    }
}
