import Observation
import Security
import os
import UIKit
import XCTest
@testable import CLHSPocket
@preconcurrency import PocketShared

/// The whole iOS data path against local stubs: URLSession transport, Keychain, protected files and
/// the shared core together.
@MainActor
final class PocketBackendTests: XCTestCase {
    private let service = "com.clhs.pocket.ios.tests.\(UUID().uuidString)"
    private var root: URL!
    private var cleaner: FakeWebDataCleaner!

    nonisolated private static let tokenPage = "<form><input type=\"hidden\" name=\"__RequestVerificationToken\" value=\"page-token\"></form>"
    private static let calendar = """
    BEGIN:VCALENDAR
    VERSION:2.0
    BEGIN:VEVENT
    UID:demo-1
    DTSTART;VALUE=DATE:20261120
    DTEND;VALUE=DATE:20261121
    SUMMARY:校慶
    END:VEVENT
    END:VCALENDAR
    """.replacingOccurrences(of: "\n", with: "\r\n")

    override func setUp() {
        root = temporaryDirectory()
        cleaner = FakeWebDataCleaner()
        StubURLProtocol.install { request in
            switch request.url.host {
            case "shcloud2.k12ea.gov.tw":
                Self.schoolPage(request)
            case "calendar.google.com":
                StubURLProtocol.text(Self.calendar, headers: [("Set-Cookie", "public=1; Path=/")])
            default:
                .failure(.notConnectedToInternet)
            }
        }
    }

    nonisolated private static func schoolPage(_ request: StubURLProtocol.Recorded) -> StubURLProtocol.Reply {
        guard request.method == "GET" else { return StubURLProtocol.text("[]") }
        if request.url.path.hasSuffix("/ICampus/Home/Index2") {
            let cookie = request.headers.first { $0.key.caseInsensitiveCompare("Cookie") == .orderedSame }?.value
            let student = switch cookie {
            case "ASP.NET_SessionId=second", "ASP.NET_SessionId=next": "DEMO-002"
            case "ASP.NET_SessionId=third": "DEMO-003"
            case "ASP.NET_SessionId=fourth": "DEMO-004"
            default: "DEMO-001"
            }
            return StubURLProtocol.text("const userInfo = JSON.parse('{\"No\":\"\(student)\"}')")
        }
        return StubURLProtocol.text(tokenPage)
    }

    override func tearDown() {
        SecItemDelete([kSecClass: kSecClassGenericPassword, kSecAttrService: service] as CFDictionary)
        try? FileManager.default.removeItem(at: root)
    }

    private func backend(keychain: KeychainOperations = KeychainOperations()) -> PocketBackend {
        PocketBackend(
            transport: URLSessionTransport(protocolClasses: [StubURLProtocol.self]),
            secureStore: KeychainStore(service: service, operations: keychain),
            fileStore: ProtectedFileStore(root: root),
            webDataCleaner: cleaner
        )
    }

    func testColdGradesCanRetryAfterFailureAndKeepTheirLastSuccessfulReport() async throws {
        let live = PocketLive.shared
        live.clearPrivate()
        defer { live.clearPrivate() }
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        live.putStructure(items: [
            YearTermOption(text: "115 上", value: "115_1", exams: [ExamOption(text: "期末考", value: "期末考")])
        ])
        let key = try XCTUnwrap(live.currentTermExamValues().first)
        XCTAssertFalse(live.hasReport(yearValue: "115_1", examValue: "期末考"))
        StubURLProtocol.install { _ in .failure(.notConnectedToInternet) }
        let firstError = controller.errorRevision
        await controller.loadReport(examValue: key)
        XCTAssertGreaterThan(controller.errorRevision, firstError)
        XCTAssertFalse(live.hasReport(yearValue: "115_1", examValue: "期末考"), "the loading failure leaves an exam eligible for retry")

        StubURLProtocol.install { _ in
            StubURLProtocol.text(#"{"Result":{"StudentNo":"DEMO-001","ExamItem":{"ExamName":"期末考","AVGScoreDisplay":"82.00"},"SubjectExamInfoList":[{"SubjectName":"國文","Score":82}]}}"#)
        }
        await controller.loadReport(examValue: key)
        XCTAssertTrue(live.hasReport(yearValue: "115_1", examValue: "期末考"))

        StubURLProtocol.install { _ in .failure(.notConnectedToInternet) }
        let refreshError = controller.errorRevision
        await controller.loadReport(examValue: key, force: true)
        XCTAssertGreaterThan(controller.errorRevision, refreshError)
        XCTAssertEqual(live.report(yearValue: "115_1", examValue: "期末考")?.subjects.first?.subjectName, "國文")
    }

    private func error<T>(_ body: () async throws -> T) async -> PocketError? {
        do {
            _ = try await body()
            return nil
        } catch {
            return PocketError(error)
        }
    }

    func testSchoolCookiesGoOnlyToTheSchoolHostAndTheSessionSurvivesARestart() async throws {
        let backend = backend()
        let session = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        XCTAssertEqual(session.studentNo, "DEMO-001")
        _ = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) }
        _ = try await backend.call { try await $0.calendar(forceRefresh: true, token: $1) }

        let school = StubURLProtocol.requests.filter { $0.url.host == "shcloud2.k12ea.gov.tw" }
        let publicRequests = StubURLProtocol.requests.filter { $0.url.host != "shcloud2.k12ea.gov.tw" }
        XCTAssertGreaterThanOrEqual(school.count, 2)
        XCTAssertFalse(publicRequests.isEmpty)
        for request in school {
            XCTAssertEqual(request.headers["Cookie"], "ASP.NET_SessionId=web")
        }
        for request in publicRequests {
            XCTAssertNil(request.headers["Cookie"], "public clients never carry school cookies")
            XCTAssertFalse(request.body.contains("page-token"))
        }
        // A cookie set by a public host never reaches the school system.
        _ = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) }
        XCTAssertEqual(StubURLProtocol.requests.last?.headers["Cookie"], "ASP.NET_SessionId=web")

        let restarted = self.backend()
        let restored = try await restarted.restoreSession()
        XCTAssertEqual(restored?.studentNo, "DEMO-001")
        XCTAssertEqual(restored?.apiToken, "page-token")
    }

    func testStoredSessionIsNotRestoredWhileAppLockIsClosed() async throws {
        let backend = backend()
        _ = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let controller = LiveDataController(backend: backend, privacyGeneration: { nil })
        await controller.restoreOnce()
        XCTAssertNil(controller.session)
        XCTAssertFalse(controller.restoreSettled)
        controller.privacyGeneration = { 1 }
        await controller.restoreOnce()
        XCTAssertEqual(controller.session?.studentNo, "DEMO-001")
    }

    func testLogoutRemovesTheSessionCacheAndWebDataAndRevokesTheOldSession() async throws {
        let backend = backend()
        let session = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        _ = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) }
        XCTAssertTrue(FileManager.default.fileExists(atPath: root.appendingPathComponent("private").path))

        try await backend.logout()
        XCTAssertEqual(cleaner.calls, 1)
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.appendingPathComponent("private").path))
        XCTAssertNil(KeychainStore(service: service).read(key: "school.session.v1").text)
        let restored = try await self.backend().restoreSession()
        XCTAssertNil(restored)

        let sent = StubURLProtocol.requests.count
        let stale = await error { try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) } }
        XCTAssertEqual(stale?.kind, .cancelled)
        XCTAssertEqual(StubURLProtocol.requests.count, sent, "a revoked session sends nothing")
    }

    func testFailedCleanupIsReportedAndBlocksRestoreUntilItSucceeds() async throws {
        let session = try await backend().login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        XCTAssertFalse(session.authorizationId.isEmpty)

        var broken = KeychainOperations()
        broken.delete = { _ in errSecInteractionNotAllowed }
        cleaner.succeeds = false
        let failing = backend(keychain: broken)
        _ = try await failing.restoreSession()
        let failure = await error { try await failing.logout() }
        XCTAssertEqual(failure?.kind, .cleanupIncomplete)
        XCTAssertEqual(failure?.cleanupFailures, ["SESSION_DELETE_FAILED", "WEB_DATA_DELETE_FAILED"])

        // The credentials are still in the Keychain, yet a restart must not sign the student back in.
        let blocked = await error { try await self.backend(keychain: broken).restoreSession() }
        XCTAssertEqual(blocked?.kind, .storage)

        cleaner.succeeds = true
        let healthy = backend()
        let restored = try await healthy.restoreSession()
        XCTAssertNil(restored)
        XCTAssertNil(KeychainStore(service: service).read(key: "school.session.v1").text)
        _ = try await healthy.login(studentNo: "DEMO-002", cookies: ["ASP.NET_SessionId": "next"])
    }

    func testExpiredSessionIsRemovedFromMemoryKeychainAndCache() async throws {
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        XCTAssertNotNil(controller.session)
        XCTAssertNotNil(KeychainStore(service: service).read(key: "school.session.v1").text)

        StubURLProtocol.install { _ in StubURLProtocol.text("", status: 401) }
        await controller.refreshPrivate(force: true)
        XCTAssertNil(controller.session, "the school rejected the session")
        // The cleanup is queued behind the request that failed; a logout waits for it.
        try await controller.logout()
        XCTAssertNil(KeychainStore(service: service).read(key: "school.session.v1").text)
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.appendingPathComponent("private").path))
        let restored = try await self.backend().restoreSession()
        XCTAssertNil(restored, "an expired session must not come back at the next launch")
    }

    func testOwnTimetableIsRequestedForTheStudentAndRestoredOffline() async throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Taipei")!
        let weekStart = calendar.date(byAdding: .day, value: 1 - calendar.component(.weekday, from: .now), to: .now)!
        let format = DateFormatter()
        format.calendar = calendar
        format.timeZone = calendar.timeZone
        format.dateFormat = "yyyy-MM-dd"
        let start = format.string(from: weekStart)
        let end = format.string(from: calendar.date(byAdding: .day, value: 6, to: weekStart)!)
        let weeks = """
        [{"DisplayText":"第4週 (\(start)~\(end))","Value":"4","Selected":true,
          "Item":{"WeekNo":"4","StartDateDisplay":"\(start)","EndDateDisplay":"\(end)","IsSelected":true}}]
        """
        let timetable = """
        {"payload":{"weeks":[{"items":[
          {"SubjectName":"數學","WeekDay":"1","SectionSeq":"2","TeacherNameDisplay":"範例教師","ClassroomName":"示範教室"}
        ]}]}}
        """
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let session = try XCTUnwrap(controller.session)
        let tokenPage = Self.tokenPage
        StubURLProtocol.install { request in
            guard request.url.host == "shcloud2.k12ea.gov.tw" else { return .failure(.notConnectedToInternet) }
            if request.method == "GET" { return StubURLProtocol.text(tokenPage) }
            switch request.url.lastPathComponent {
            case "GetYearTermList": return StubURLProtocol.text(#"[{"Text":"115 上","Value":"115_1"}]"#)
            // The whole school's classes; the first one is not the student's.
            case "GetClassNoList": return StubURLProtocol.text(#"[{"Text":"一年 1 班","Value":"101"},{"Text":"二年 30 班","Value":"230"}]"#)
            case "GetWeekNoList": return StubURLProtocol.text(weeks)
            case "GetTimeTable": return StubURLProtocol.text(timetable)
            default: return StubURLProtocol.text("[]")
            }
        }
        await controller.loadSchedule(classValue: "")

        let posts = StubURLProtocol.requests.filter { $0.url.lastPathComponent == "GetTimeTable" }
        XCTAssertFalse(posts.isEmpty)
        for post in posts {
            XCTAssertTrue(post.body.contains("TimetableType=Student"), post.body)
            XCTAssertTrue(post.body.contains("StudentNo=DEMO-001"), post.body)
            XCTAssertFalse(post.body.contains("ClassNo=101"), "never the first class the school lists")
        }

        // Offline at the next launch: the student's timetable comes back from the cache.
        StubURLProtocol.install { _ in .failure(.notConnectedToInternet) }
        let relaunched = self.backend()
        let restoredSession = try await relaunched.restoreSession()
        let restored = try XCTUnwrap(restoredSession)
        XCTAssertEqual(restored.studentNo, session.studentNo)
        let latest = try await relaunched.call { try await $0.latestSchedule(session: restored, token: $1) }
        XCTAssertEqual(latest?.report.items.first?.subjectName, "數學")
        try await controller.logout()
    }

    func testTheChosenTermAndClassAreRequestedAndBecomeTheStudentsTimetable() async throws {
        let timetable = """
        {"payload":{"weeks":[{"items":[
          {"SubjectName":"英語文","WeekDay":"2","SectionSeq":"3","TeacherNameDisplay":"範例教師","ClassroomName":"示範教室"}
        ]}]}}
        """
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let tokenPage = Self.tokenPage
        StubURLProtocol.install { request in
            guard request.url.host == "shcloud2.k12ea.gov.tw" else { return .failure(.notConnectedToInternet) }
            if request.method == "GET" { return StubURLProtocol.text(tokenPage) }
            switch request.url.lastPathComponent {
            case "GetYearTermList": return StubURLProtocol.text(#"[{"Text":"115 上","Value":"115_1"},{"Text":"114 下","Value":"114_2"}]"#)
            case "GetClassNoList": return StubURLProtocol.text(#"[{"Text":"一年 1 班","Value":"101"},{"Text":"二年 30 班","Value":"230"}]"#)
            case "GetTimeTable": return StubURLProtocol.text(timetable)
            default: return StubURLProtocol.text("[]")
            }
        }
        controller.scheduleChoice = .init(yearValue: "114_2", classValue: "230")
        let revision = controller.scheduleRevision
        await controller.loadSchedule(classValue: "230", yearValue: "114_2")

        let classLists = StubURLProtocol.requests.filter { $0.url.lastPathComponent == "GetClassNoList" }
        XCTAssertFalse(classLists.isEmpty)
        XCTAssertTrue(classLists.allSatisfy { $0.body.contains("Year=114") && $0.body.contains("Term=2") }, "classes of the chosen term, not the newest")
        let posts = StubURLProtocol.requests.filter { $0.url.lastPathComponent == "GetTimeTable" }
        XCTAssertFalse(posts.isEmpty)
        for post in posts {
            XCTAssertTrue(post.body.contains("ClassNo=230"), post.body)
            XCTAssertTrue(post.body.contains("TimetableType=Class"), post.body)
            XCTAssertTrue(post.body.contains("Year=114") && post.body.contains("Term=2"), post.body)
            XCTAssertFalse(post.body.contains("StudentNo="), post.body)
        }
        // The chosen class is what the home page, the widget and the reminders plan from.
        XCTAssertGreaterThan(controller.scheduleRevision, revision)
        try await controller.logout()
    }

    func testChangingClassOnSaturdayLoadsTheSelectedWeekAfterRollover() async {
        let live = PocketLive.shared
        let saturday = PocketClock(year: 2026, month: 11, day: 21, dayOfWeek: 6, minuteOfDay: 600)
        let year = "115_1"
        let classCode = "231"
        let request = ScheduleView.LoadRequest(yearValue: year, classValue: classCode, weekOffset: 1, reloadToken: 0)
        let lessons = [ScheduleItem(dayOfWeek: 5, period: 1, subjectName: "數學", teacherName: "", classroom: "")]
        func publishWeek(start: String, end: String) {
            live.putSchedule(classValue: classCode, report: ScheduleReport(
                yearTermValue: year, classNo: classCode, scope: .currentWeek, weekNo: nil,
                weekStartDate: start, weekEndDate: end, items: lessons, changes: nil, subjectOverrides: []
            ))
        }
        func shownWeek() -> PocketSchedule {
            PocketScheduleStore.shared.chosenSchedule(
                scope: .currentWeek, clock: saturday, yearValue: year, classValue: classCode, weekOffset: 1, overrides: "[]"
            )
        }
        PocketData.shared.useLive()
        live.clearSchedules()
        defer {
            live.clearSchedules()
            PocketData.shared.useDemo()
        }
        // The old independent week task translated the offset against this empty class cache.
        XCTAssertEqual(request.schoolWeekOffset(clock: saturday), 1)
        var requested: [Int] = []
        await request.load(clock: { saturday }) {
            publishWeek(start: "2026-11-16", end: "2026-11-22")
            publishWeek(start: "2026-11-23", end: "2026-11-29")
        } loadWeek: { offset in
            requested.append(offset)
            if offset == 2 {
                publishWeek(start: "2026-11-30", end: "2026-12-06")
            }
        }
        XCTAssertEqual(requested, [2])
        XCTAssertEqual(shownWeek().rangeText, "11/30 – 12/4")
        XCTAssertTrue(shownWeek().isAvailable)
    }

    func testSubjectOverridesAreStoredInOrderAndRolledBackWhenTheyCannotBeSaved() async throws {
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let session = try XCTUnwrap(controller.session)
        func stored() async throws -> [String] {
            try await controller.backend.call { try await $0.subjectOverrides(session: session, token: $1) }.compactMap(\.customSubjectName)
        }
        func json(_ name: String) -> String {
            PocketScheduleStore.shared.overridesJson(models: [ScheduleSubjectOverride(
                originalSubjectName: "數學", customSubjectName: name, customTeacherName: nil, customClassroom: nil
            )])
        }
        controller.setSubjectOverrides(json("一"))
        controller.setSubjectOverrides(json("二"))
        controller.setSubjectOverrides(json("三"))
        await controller.subjectOverridesSettled()
        let inOrder = try await stored()
        XCTAssertEqual(inOrder, ["三"], "the last edit is the one that stays")

        // The account store can no longer be written.
        var isDirectory: ObjCBool = false
        let paths = ([root.path] + (FileManager.default.subpaths(atPath: root.path) ?? []).map { root.appendingPathComponent($0).path })
            .filter { FileManager.default.fileExists(atPath: $0, isDirectory: &isDirectory) && isDirectory.boolValue }
        for path in paths { try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: path) }
        defer { for path in paths { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: path) } }
        let before = controller.subjectOverrides
        controller.setSubjectOverrides(json("四"))
        await controller.subjectOverridesSettled()
        XCTAssertEqual(controller.subjectOverrides, before, "an edit that was not stored is taken back")
        XCTAssertNotNil(controller.lastError)
    }

    func testRetryingBookmarkReadClearsTheFailureAfterStorageRecovers() async throws {
        let file = root.appendingPathComponent("settings/announcement-bookmarks.json")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data([0xff]).write(to: file)
        let controller = LiveDataController(backend: backend())
        controller.syncBookmarks([])
        await controller.bookmarksSettled()
        XCTAssertTrue(controller.bookmarksReadFailed)

        try FileManager.default.removeItem(at: file)
        controller.syncBookmarks([])
        await controller.bookmarksSettled()
        XCTAssertFalse(controller.bookmarksReadFailed)
    }

    func testDeleteAllStopsPublicRequestsStillOnTheWireFromWritingAnythingBack() async throws {
        let list = #"[{"pageNum":0,"totalPages":1},{"newsId":"n1","title":"校慶公告","time":"2026/11/18","attr_name":"一般","name":"教務處","top":"0","content_type":"content"}]"#
        // The first announcement request is held back until the test lets it answer.
        let gate = DispatchSemaphore(value: 0)
        let holding = OSAllocatedUnfairLock(initialState: true)
        let sent = expectation(description: "the announcement request is on the wire")
        sent.assertForOverFulfill = false
        StubURLProtocol.install { request in
            guard request.url.path.hasSuffix("news_query_json.php") else { return .failure(.notConnectedToInternet) }
            if holding.withLock({ $0 }) {
                sent.fulfill()
                _ = gate.wait(timeout: .now() + 5)
            }
            return StubURLProtocol.text(list)
        }
        addTeardownBlock { @MainActor in PocketLive.shared.clearAll() }
        let controller = LiveDataController(backend: backend())
        controller.syncBookmarks(["n1"])
        await controller.bookmarksSettled()

        let refresh = Task { await controller.refreshPublic(weatherSource: .openMeteo) }
        await fulfillment(of: [sent], timeout: 5)
        let deletion = Task { try await controller.deleteAllData() }
        try await Task.sleep(for: .milliseconds(100))
        holding.withLock { $0 = false }
        gate.signal()
        try await deletion.value
        await refresh.value

        let left = (FileManager.default.subpaths(atPath: root.path) ?? []).filter {
            var isDirectory: ObjCBool = false
            return FileManager.default.fileExists(atPath: root.appendingPathComponent($0).path, isDirectory: &isDirectory)
                && !isDirectory.boolValue
        }
        XCTAssertEqual(left, [], "the late answer must not put the cache or the read state back")
        XCTAssertTrue(PocketLive.shared.listedAnnouncements.isEmpty)

        // The bookmark selection went with the data: a later refresh lists n1 without saving it again.
        await controller.refreshPublic(weatherSource: .openMeteo)
        XCTAssertEqual(PocketLive.shared.listedAnnouncements.map(\.id), ["n1"])
        let saved = try await controller.backend.call { try await $0.bookmarkedAnnouncements(token: $1) }
        XCTAssertTrue(saved.isEmpty)
    }

    /// Replaying the onboarding into the demo while signed in, then restarting the app.
    func testDemoDoesNotPublishOverAStoredAccountAfterARestart() async throws {
        let now = Date()
        func demoShowing(_ controller: LiveDataController) -> LivePlatformData {
            LivePlatformData(live: controller) { false }
        }

        let guest = LiveDataController(backend: backend())
        XCTAssertEqual(demoShowing(guest).scheduleSnapshot(scheduleNow: now, deviceNow: now), .unknown)

        let signedIn = LiveDataController(backend: backend())
        try await signedIn.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])

        // After a restart nothing is in memory; the session is not restored while the demo shows.
        let restarted = LiveDataController(backend: backend())
        XCTAssertNil(restarted.session)
        let data = demoShowing(restarted)
        XCTAssertEqual(data.scheduleSnapshot(scheduleNow: now, deviceNow: now), .unknown)
        XCTAssertNil(data.announcementHeadlines(at: now))
        let alert = await data.gradeNotification(at: now, settings: PlatformSettings.shared.shared(at: now))
        XCTAssertNil(alert)

        try await signedIn.logout()
        let later = LiveDataController(backend: backend())
        XCTAssertEqual(demoShowing(later).scheduleSnapshot(scheduleNow: now, deviceNow: now), .unknown)
    }

    /// A launch in the background has no announcement list in memory and no screen to load one.
    func testAnnouncementReminderFetchesTheListItselfOnAColdStart() async throws {
        let list = #"[{"pageNum":0,"totalPages":1},{"newsId":"n1","title":"校慶公告","time":"2026/11/18","attr_name":"一般","name":"教務處","top":"0","content_type":"content"}]"#
        StubURLProtocol.install { request in
            request.url.path.hasSuffix("news_query_json.php") ? StubURLProtocol.text(list) : .failure(.notConnectedToInternet)
        }
        addTeardownBlock { @MainActor in
            PocketLive.shared.clearAll()
            PocketData.shared.useDemo()
        }
        PocketData.shared.useLive()
        let controller = LiveDataController(backend: backend())
        let data = LivePlatformData(live: controller) { true }
        let now = Date()
        XCTAssertNil(data.announcementHeadlines(at: now), "nothing is known before the list is fetched")

        await data.loadAnnouncements()
        XCTAssertEqual(data.announcementHeadlines(at: now)?.map(\.id), ["n1"])
        func listRequests() -> Int { StubURLProtocol.requests.filter { $0.url.path.hasSuffix("news_query_json.php") }.count }
        XCTAssertEqual(listRequests(), 1)

        // A list fetched a moment ago is not fetched again; an old one is.
        await data.loadAnnouncements()
        XCTAssertEqual(listRequests(), 1)
        await controller.loadAnnouncementsIfStale(now: now.addingTimeInterval(16 * 60))
        XCTAssertEqual(listRequests(), 2)

        // While the demo is showing the school's list is left alone.
        let aside = LivePlatformData(live: LiveDataController(backend: backend())) { false }
        await aside.loadAnnouncements()
        XCTAssertEqual(listRequests(), 2)
    }

    func testLoginRightAfterLogoutKeepsTheNewAccountAndNothingOfTheOldOne() async throws {
        let controller = LiveDataController(backend: backend())
        try await controller.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "first"])
        let first = try XCTUnwrap(controller.session)

        // As the app does it: logout is started and not awaited, then the next student signs in.
        let revoked = expectation(description: "logout revokes the previous session")
        withObservationTracking { _ = controller.session } onChange: { revoked.fulfill() }
        let logout = Task { try await controller.logout() }
        await fulfillment(of: [revoked], timeout: 5)
        XCTAssertNil(controller.session)
        try await controller.login(studentNo: "DEMO-002", cookies: ["ASP.NET_SessionId": "second"])
        try await logout.value
        XCTAssertEqual(controller.session?.studentNo, "DEMO-002")
        let restored = try await self.backend().restoreSession()
        XCTAssertEqual(restored?.studentNo, "DEMO-002", "the earlier logout must not delete the new session")

        // Switching without logging out first is a full logout too.
        try await controller.login(studentNo: "DEMO-003", cookies: ["ASP.NET_SessionId": "third"])
        XCTAssertEqual(controller.session?.studentNo, "DEMO-003")

        // A logout asked for while a login is still verifying wins: nothing is left signed in.
        let verifying = expectation(description: "the fourth login is awaiting the school's verification response")
        let gate = DispatchSemaphore(value: 0)
        let holdNextVerification = OSAllocatedUnfairLock(initialState: true)
        StubURLProtocol.install { request in
            guard request.url.host == "shcloud2.k12ea.gov.tw" else { return .failure(.notConnectedToInternet) }
            guard request.method == "GET" else { return StubURLProtocol.text("[]") }
            let cookie = request.headers.first { $0.key.caseInsensitiveCompare("Cookie") == .orderedSame }?.value
            if cookie == "ASP.NET_SessionId=fourth", holdNextVerification.withLock({ held in
                defer { held = false }
                return held
            }) {
                verifying.fulfill()
                guard gate.wait(timeout: .now() + 10) == .success else { return .failure(.timedOut) }
            }
            return Self.schoolPage(request)
        }
        let overtaken = Task {
            await self.error { try await controller.login(studentNo: "DEMO-004", cookies: ["ASP.NET_SessionId": "fourth"]) }
        }
        await fulfillment(of: [verifying], timeout: 5)
        // Logout publishes its in-memory revocation before waiting for the queued login to finish.
        withObservationTracking { _ = controller.revision } onChange: { gate.signal() }
        try await controller.logout()
        let interruptedLogin = await overtaken.value
        XCTAssertEqual(interruptedLogin?.kind, .cancelled)
        XCTAssertNil(controller.session)
        let afterLogout = try await self.backend().restoreSession()
        XCTAssertNil(afterLogout)
        try await controller.login(studentNo: "DEMO-003", cookies: ["ASP.NET_SessionId": "third"])
        XCTAssertNotEqual(controller.session?.authorizationId, first.authorizationId)
        XCTAssertNil(controller.subjectOverrides.flatMap { $0 == "[]" ? nil : $0 }, "no overrides carried over")
        try await controller.logout()
    }

    func testExplicitRecordRefreshLoadsNewSemestersWithoutChangingTheSelectedTerm() async throws {
        let (model, _) = try accountModel()
        let live = try XCTUnwrap(model.live)
        try await live.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let updated = OSAllocatedUnfairLock(initialState: false)
        StubURLProtocol.install { request in
            switch request.url.lastPathComponent {
            case "GetStudentYearTermDropdownList":
                let old = #"{"Year":115,"Term":1,"YearTermInfoFullName":"115 上"}"#
                let new = #"{"Year":115,"Term":2,"YearTermInfoFullName":"115 下"}"#
                return StubURLProtocol.text(updated.withLock { $0 } ? "[\(new),\(old)]" : "[\(old)]")
            case "GetTutorShSheAbsentTermStatistics":
                return StubURLProtocol.text(#"{"Status":"Success","Result":{"TermStatisticsList":[]}}"#)
            case "GetTutorShSheAbsentDetails":
                return StubURLProtocol.text(#"{"Status":"Success","Result":{"absentDetailList":[]}}"#)
            case "GetMeritPenaltyDetailsList":
                return StubURLProtocol.text(#"{"Status":"Success","Result":[]}"#)
            default:
                return Self.schoolPage(request)
            }
        }
        XCTAssertTrue(PocketLive.shared.recordSemesters.isEmpty)
        let initial = await live.loadRecords(selected: nil)
        XCTAssertNil(initial)
        let selected = try XCTUnwrap(PocketLive.shared.recordSemesters.first)
        updated.withLock { $0 = true }
        _ = await live.loadRecords(selected: selected)
        XCTAssertEqual(PocketLive.shared.recordSemesters.count, 1)
        let refreshed = await live.loadRecords(selected: selected, refreshSemesters: true)
        XCTAssertNil(refreshed)
        XCTAssertEqual(Set(PocketLive.shared.recordSemesters.map(\.term)), [1, 2])
    }

    func testSchoolRejectionExpiresTheSessionAndPublicFailuresStaySeparate() async throws {
        let backend = backend()
        let session = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        StubURLProtocol.install { request in
            request.url.host == "shcloud2.k12ea.gov.tw" ? StubURLProtocol.text("", status: 401) : StubURLProtocol.text("", status: 503)
        }
        let expired = await error { try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) } }
        XCTAssertEqual(expired?.kind, .authenticationExpired)
        let publicFailure = await error { try await backend.call { try await $0.calendar(forceRefresh: true, token: $1) } }
        XCTAssertEqual(publicFailure?.kind, .publicData)
    }

    func testAutomaticExpirationCleansEveryProjectionAndPersistsFailedCleanup() async throws {
        let (model, platform) = try accountModel()
        let live = try XCTUnwrap(model.live)
        try await live.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let session = try XCTUnwrap(live.session)
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .name: "demo", .value: "cookie", .domain: SchoolWebPolicy.host, .path: "/",
        ]))
        try model.schoolWebCookies.save([cookie], authorization: session.authorizationId)
        let export = try model.privateExports.write("grades.csv", data: Data("demo".utf8))
        try platform.store.save(json: "{}", account: "demo", generation: 1)
        platform.removeSearchIndex = { throw CocoaError(.fileWriteUnknown) }

        StubURLProtocol.install { _ in StubURLProtocol.text("", status: 401) }
        await live.refreshPrivate(force: true)
        let cleanup = try XCTUnwrap(live.expirationCleanup)
        await cleanup.value

        XCTAssertNil(live.session)
        XCTAssertFalse(model.isSignedIn)
        XCTAssertTrue(model.hasPendingCleanup)
        XCTAssertNotNil(model.accountError)
        XCTAssertFalse(FileManager.default.fileExists(atPath: export.path))
        XCTAssertTrue(model.schoolWebCookies.load(authorization: session.authorizationId).isEmpty)
        XCTAssertNil(platform.store.loadAuthority())
        let restartedBackend = backend()
        let (restarted, restartedPlatform) = try accountModel(backend: restartedBackend)
        XCTAssertTrue(restarted.hasPendingCleanup)
        restartedPlatform.removeSearchIndex = {}
        await restarted.prepareUnlockedData()
        XCTAssertFalse(restarted.hasPendingCleanup)
        let restored = try await restartedBackend.restoreSession()
        XCTAssertNil(restored)
    }

    func testMixedDemoClearsProjectionsWithoutRestoringOrDeletingTheSchoolAccount() async throws {
        let (model, platform) = try accountModel()
        let live = try XCTUnwrap(model.live)
        try await live.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let authorization = live.session?.authorizationId
        let schoolExport = try model.privateExports.write("school.csv", data: Data("demo".utf8))
        try platform.store.save(json: "{}", account: "school", generation: 1)

        await model.enterMixedDemo()
        XCTAssertEqual(model.session, .demo)
        XCTAssertNil(model.account)
        XCTAssertNil(live.privacyGeneration())
        XCTAssertFalse(FileManager.default.fileExists(atPath: schoolExport.path))
        XCTAssertNil(platform.store.loadAuthority())
        await platform.sessionChanged(signedIn: true)
        XCTAssertNil(platform.store.loadAuthority(), "mixed demo must not publish any timetable")
        let demoExport = try model.privateExports.write("demo.csv", data: Data("demo".utf8))

        try await model.clearSession()
        XCTAssertEqual(model.session, .guest)
        XCTAssertFalse(FileManager.default.fileExists(atPath: demoExport.path))
        XCTAssertNil(platform.store.loadAuthority())
        XCTAssertEqual(model.account?.session?.authorizationId, authorization)
        let restored = try await backend().restoreSession()
        XCTAssertEqual(restored?.authorizationId, authorization)
    }

    private func accountModel(backend supplied: PocketBackend? = nil) throws -> (AppModel, PocketPlatformCoordinator) {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: service))
        let suite = service
        addTeardownBlock { @MainActor in
            defaults.removePersistentDomain(forName: suite)
            PocketLive.shared.clearAll()
            PocketData.shared.useDemo()
        }
        let directory = root.appendingPathComponent("platform", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let platform = PocketPlatformCoordinator(defaults: defaults)
        platform.store = ScheduleSnapshotStore(directory: directory)
        platform.removeSearchIndex = {}
        let keychain = KeychainStore(service: service)
        return (AppModel(
            defaults: defaults, backend: { supplied ?? self.backend() },
            privateExports: PrivateExports(directory: root.appendingPathComponent("exports", isDirectory: true)),
            schoolWebCookies: SchoolWebCookies(keychain: keychain), platformCoordinator: platform, usesDemoData: false
        ), platform)
    }

    func testCancellingTheSwiftTaskCancelsTheRequest() async throws {
        let backend = backend()
        StubURLProtocol.install { _ in .hang }
        let task = Task { @MainActor in
            await self.error { try await backend.call { try await $0.calendar(forceRefresh: true, token: $1) } }
        }
        while StubURLProtocol.requests.isEmpty {
            try await Task.sleep(for: .milliseconds(10))
        }
        task.cancel()
        let result = await task.value
        XCTAssertEqual(result?.kind, .cancelled)
    }

    func testDeleteAllDataLeavesNothingBehind() async throws {
        let backend = backend()
        let session = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        _ = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) }
        _ = try await backend.call { try await $0.calendar(forceRefresh: true, token: $1) }
        let settings = try await backend.call { try await $0.loadSettings(token: $1) }
        try await backend.call { try await $0.saveSettings(settings: settings, token: $1) }
        XCTAssertTrue(KeychainStore(service: service).write(key: "weather.cwa-api-key.v1", value: "CWA-KEY").succeeded)

        try await backend.deleteAllData()
        let remaining = (try? FileManager.default.subpathsOfDirectory(atPath: root.path)) ?? []
        XCTAssertEqual(remaining, [])
        XCTAssertNil(KeychainStore(service: service).read(key: "weather.cwa-api-key.v1").text)
        XCTAssertNil(KeychainStore(service: service).read(key: "school.session.v1").text)
    }

    func testSameStudentReauthenticationPreservesLocalDataButClearsOldProjections() async throws {
        let backend = backend()
        let (model, platform) = try accountModel(backend: backend)
        XCTAssertFalse(model.lock.isEnabled)
        func signIn(_ value: String) async throws {
            let cookie = try XCTUnwrap(HTTPCookie(properties: [
                .name: "ASP.NET_SessionId", .value: value, .domain: SchoolWebPolicy.host, .path: "/",
            ]))
            let failure = await model.signIn(studentNo: "DEMO-001", cookies: [cookie])
            XCTAssertNil(failure)
        }
        try await signIn("web")
        let before = try XCTUnwrap(model.account?.session)
        let photo = Data("test photo".utf8).base64EncodedString()
        try await backend.call { try await $0.saveProfilePhoto(session: before, base64: photo, token: $1) }
        try await backend.call {
            try await $0.saveSimulatorCredits(session: before, yearValue: "115-1", examValue: "1", settingsJson: "[]", token: $1)
        }
        let export = try model.privateExports.write("old.csv", data: Data())
        try platform.store.save(json: "{}", account: "demo", generation: 1)
        platform.removeSearchIndex = { XCTAssertTrue(PocketIntentPrivacy.isRestricted()) }

        try await signIn("renewed")
        XCTAssertFalse(PocketIntentPrivacy.isRestricted())
        let after = try XCTUnwrap(model.account?.session)
        XCTAssertNotEqual(after.authorizationId, before.authorizationId)
        let storedPhoto = try await backend.call { try await $0.profilePhoto(session: after, token: $1) }
        let credits = try await backend.call {
            try await $0.simulatorCredits(session: after, yearValue: "115-1", examValue: "1", token: $1)
        }
        XCTAssertEqual(storedPhoto, photo)
        XCTAssertEqual(credits, "[]")
        XCTAssertFalse(FileManager.default.fileExists(atPath: export.path))
        XCTAssertNil(platform.store.loadAuthority())
        XCTAssertTrue(model.schoolWebCookies.load(authorization: before.authorizationId).isEmpty)
        XCTAssertEqual(model.schoolWebCookies.load(authorization: after.authorizationId).map(\.value), ["renewed"])
    }

    func testProfilePhotoIsStoredForTheAccountAndRemovedByLogout() async throws {
        let backend = backend()
        let session = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        let photo = try XCTUnwrap(ProfilePhoto.prepared(UIGraphicsImageRenderer(size: CGSize(width: 2000, height: 1000)).pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 2000, height: 1000))
        }))
        XCTAssertEqual(UIImage(data: photo)?.size, CGSize(width: 512, height: 256), "a picked photo is scaled down before it is stored")
        try await backend.call { try await $0.saveProfilePhoto(session: session, base64: photo.base64EncodedString(), token: $1) }
        let stored = try await backend.call { try await $0.profilePhoto(session: session, token: $1) }
        XCTAssertEqual(stored.flatMap { Data(base64Encoded: $0) }, photo)
        XCTAssertTrue(FileManager.default.fileExists(atPath: root.appendingPathComponent("private/profile-photo.json").path),
                      "the photo lives in the protected private area")

        try await backend.call { try await $0.clearLocalData(areas: [.gradeCache, .scheduleCache, .publicCache, .webData], token: $1) }
        let kept = try await backend.call { try await $0.profilePhoto(session: session, token: $1) }
        XCTAssertNotNil(kept, "clearing caches keeps the photo and the session")
        XCTAssertEqual(KeychainStore(service: service).read(key: "school.session.v1").succeeded, true)

        try await backend.logout()
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.appendingPathComponent("private/profile-photo.json").path))
        let next = try await backend.login(studentNo: "DEMO-002", cookies: ["ASP.NET_SessionId": "next"])
        let other = try await backend.call { try await $0.profilePhoto(session: next, token: $1) }
        XCTAssertNil(other, "the next account never sees the previous photo")
    }

    func testClearingCachesThatCannotBeDeletedIsReported() async throws {
        let backend = backend()
        _ = try await backend.login(studentNo: "DEMO-001", cookies: ["ASP.NET_SessionId": "web"])
        cleaner.succeeds = false
        let failure = await error { try await backend.call { try await $0.clearLocalData(areas: [.webData], token: $1) } }
        XCTAssertEqual(failure?.kind, .cleanupIncomplete)
        XCTAssertEqual(failure?.cleanupFailures, ["WEB_DATA_DELETE_FAILED"])
        cleaner.succeeds = true
    }

    func testFeedbackLinkOnlyOpensGoogleForms() {
        XCTAssertNotNil(FeedbackForm.allowedURL(FeedbackForm.target))
        XCTAssertNotNil(FeedbackForm.allowedURL("https://docs.google.com/forms/d/e/example/viewform"))
        for rejected in ["http://forms.gle/AbCdEf", "https://forms.gle/", "https://forms.gle.evil.example/AbCdEf",
                         "https://forms.gle@evil.example/AbCdEf", "https://user@forms.gle/AbCdEf", "https://forms.gle:8443/AbCdEf",
                         "https://docs.google.com/document/d/x", ""] {
            XCTAssertNil(FeedbackForm.allowedURL(rejected), rejected)
        }
    }

    func testSettingsBackupPreviewDistinguishesEmptySubjectListFromMissingSubjects() {
        XCTAssertEqual(ImportPreviewView.subjectFooter(subjectCount: 0, canImportSubjects: true),
                       "開啟此選項會清除目前登入帳號的所有自訂科目；關閉則保留。")
        XCTAssertEqual(ImportPreviewView.subjectFooter(subjectCount: nil, canImportSubjects: true),
                       "備份未包含自訂科目，現有設定會保留。")
        XCTAssertEqual(ImportPreviewView.subjectFooter(subjectCount: 0, canImportSubjects: false),
                       "尚未登入，這次保留現有自訂科目。")
    }

    func testSettingsRestoreWithCorruptDeviceSettingsRequiresResetBeforeRetry() async throws {
        let backend = backend()
        let backup = try await backend.call { try await $0.exportSettingsJson(session: nil, token: $1) }
        let path = "\(FileStoreCompanion.shared.SETTINGS)/app-settings.json"
        XCTAssertTrue(ProtectedFileStore(root: root).write(path: path, text: "{", modifiedAtEpochMillis: 0).succeeded)

        _ = try await backend.call { try await $0.inspectSettingsJson(text: backup, token: $1) }
        let failure = await error {
            _ = try await backend.call { try await $0.restoreSettingsJson(text: backup, includeSubjects: false, session: nil, token: $1) }
        }
        XCTAssertTrue(DataSettingsView.requiresSettingsReset(try XCTUnwrap(failure)))

        try await backend.call { try await $0.resetSettings(token: $1) }
        _ = try await backend.call { try await $0.restoreSettingsJson(text: backup, includeSubjects: false, session: nil, token: $1) }
    }

    func testSettingsImportMirrorsTheCommittedPreferencesToIOS() async throws {
        let backend = backend()
        let (model, _) = try accountModel(backend: backend)
        let backup = try await backend.call { try await $0.exportSettingsJson(session: nil, token: $1) }
        let changed = backup.replacingOccurrences(of: "\"themeMode\": \"SYSTEM\"", with: "\"themeMode\": \"DARK\"")
        model.appearance = .light
        try await model.importSettings(changed, includeSubjects: false, authority: model.settingsRestoreAuthority)
        let stored = try await backend.call { try await $0.loadSettings(token: $1) }
        XCTAssertEqual(stored.themeMode, .dark)
        XCTAssertEqual(model.appearance, .dark)
    }

    func testSettingsBackupRoundTripsThroughAFileAndRejectsForeignOrOversizedFiles() async throws {
        let backend = backend()
        let exported = try await backend.call { try await $0.exportSettingsJson(session: nil, token: $1) }
        let url = root.appendingPathComponent(PocketSettingsFile.defaultFilename)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try Data(exported.utf8).write(to: url)

        let file = try PocketSettingsFile(contentsOf: url)
        let document = try await backend.call { try await $0.inspectSettingsJson(text: file.text, token: $1) }
        XCTAssertEqual(document.app, "clhs-pocket")
        XCTAssertNil(document.subjects)
        let changed = file.text.replacingOccurrences(of: "\"themeMode\": \"SYSTEM\"", with: "\"themeMode\": \"DARK\"")
        XCTAssertNotEqual(changed, file.text)
        let committed = try await backend.call { try await $0.restoreSettingsJson(text: changed, includeSubjects: false, session: nil, token: $1) }
        XCTAssertEqual(committed.themeMode, .dark)
        let applied = try await backend.call { try await $0.loadSettings(token: $1) }
        XCTAssertEqual(applied.themeMode, .dark)

        let foreign = await error { try await backend.call { try await $0.inspectSettingsJson(text: "{\"app\":\"other\"}", token: $1) } }
        XCTAssertEqual(foreign?.kind, .invalidInput)
        try Data(count: PocketSettingsFile.maximumBytes + 1).write(to: url)
        XCTAssertThrowsError(try PocketSettingsFile(contentsOf: url)) {
            XCTAssertEqual($0 as? PocketSettingsFile.ReadError, .tooLarge)
        }
    }
}
