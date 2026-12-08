import Foundation
import Observation
import UIKit
@preconcurrency import PocketShared

enum HomeScheduleStatus {
    case unpublished, failed

    init?(_ result: any ScheduleFetchResult) {
        switch result {
        case is ScheduleFetchResultUnpublished: self = .unpublished
        case is ScheduleFetchResultFailed: self = .failed
        default: return nil
        }
    }
}

/// Loads real data through `PocketBackend` and publishes it to the shared `PocketLive`
/// store that every facade reads. Views observe `revision` and stay synchronous.
@MainActor
@Observable
final class LiveDataController {
    let backend: PocketBackend
    @ObservationIgnored var privacyGeneration: @MainActor () -> UInt64?
    @ObservationIgnored var onSessionExpired: (@MainActor () -> Task<Void, Never>?)?
    @ObservationIgnored private(set) var expirationCleanup: Task<Void, Never>?
    private(set) var session: AuthenticatedSession?
    /// Bumped after every store change so SwiftUI re-reads the facades.
    private(set) var revision = 0
    /// Bumped whenever the signed-in student's own timetable is stored.
    private(set) var scheduleRevision = 0
    private(set) var homeScheduleStatus: HomeScheduleStatus?
    /// The signed-in student's custom subject names as the schedule store's JSON; nil while signed
    /// out. They live in the account's protected store, which is also what the settings backup reads.
    private(set) var subjectOverrides: String?
    /// The signed-in student's profile photo, kept in the account's private store; nil while signed out.
    private(set) var profilePhoto: Data?
    @ObservationIgnored private var lastGradeCheck: Date?
    @ObservationIgnored private let gradeBaseline = GradeCheckBaseline()
    /// The one restore of the stored session; foreground and background launches share it.
    @ObservationIgnored private var restoring: Task<Void, Never>?
    /// Whether the announcement list in memory came from the school this launch.
    @ObservationIgnored private(set) var announcementsLoaded = false
    private static let gradeCheckInterval: TimeInterval = 15 * 60
    private(set) var isLoadingPublic = false
    private(set) var isLoadingPrivate = false
    private(set) var calendarPending = true
    private(set) var calendarError: String?
    private(set) var calendarHasSkippedRecurringEvents = false
    private(set) var bookmarksReadFailed = false
    /// Whose data `refreshPrivate` is loading, so a new account never waits behind the previous one.
    @ObservationIgnored private var loadingAuthorization: String?
    @ObservationIgnored private var accountWork: Task<Void, Never>?
    /// Bumped by every sign-in, sign-out and expiry, so a login can tell it was overtaken.
    @ObservationIgnored private var accountEpoch = 0
    /// zh-TW message of the most recent failure, safe to show.
    var lastError: String? {
        didSet { if lastError != nil { errorRevision += 1 } }
    }
    private(set) var errorRevision = 0

    init(backend: PocketBackend, privacyGeneration: @escaping @MainActor () -> UInt64? = { 0 }) {
        self.backend = backend
        self.privacyGeneration = privacyGeneration
    }

    private func publish() { revision += 1 }

    @ObservationIgnored private var bookmarkIds: Set<String> = []
    @ObservationIgnored private var bookmarkSync: Task<Void, Never>?

    /// Public requests started before a delete-all belong to the data that was deleted. The number
    /// goes up with every delete; work that began under an older one is cancelled, is waited for
    /// before the files are removed, and may no longer put anything in memory.
    @ObservationIgnored private var publicEpoch = 0
    @ObservationIgnored private var publicWork: Task<Void, Never>?
    @ObservationIgnored private var announcementWork: Task<Void, Never>?
    @ObservationIgnored private var announcementsLoadedAt: Date?

    private func isCurrentPublic(_ epoch: Int) -> Bool { epoch == publicEpoch && !Task.isCancelled }

    /// Keeps a copy of every bookmarked announcement, so one that has left the first page of the
    /// school's list can still be listed and opened. `ids` is the student's current selection.
    func syncBookmarks(_ ids: Set<String>) {
        bookmarkIds = ids
        let earlier = bookmarkSync
        let epoch = publicEpoch
        bookmarkSync = Task {
            await earlier?.value
            guard isCurrentPublic(epoch) else { return }
            let live = PocketLive.shared
            var readFailed = true
            do {
                var stored = try await backend.call { try await $0.bookmarkedAnnouncements(token: $1) }
                readFailed = false
                let known = Set(stored.map(\.id))
                let listed = live.listedAnnouncements
                let changes = stored.filter { !ids.contains($0.id) } + listed.filter { ids.contains($0.id) && !known.contains($0.id) }
                for item in changes {
                    guard isCurrentPublic(epoch) else { return }
                    _ = try await backend.call { try await $0.toggleAnnouncementBookmark(announcement: item, token: $1) }
                }
                if !changes.isEmpty {
                    readFailed = true
                    stored = try await backend.call { try await $0.bookmarkedAnnouncements(token: $1) }
                    readFailed = false
                }
                guard isCurrentPublic(epoch) else { return }
                live.savedAnnouncements = stored
            } catch {
                // The bookmark itself is kept by the app; only the offline copy is missing.
            }
            guard isCurrentPublic(epoch) else { return }
            bookmarksReadFailed = readFailed
            publish()
        }
    }

    func bookmarksSettled() async { await bookmarkSync?.value }

    /// Announcements, calendar, weather and YouBike need no account.
    func refreshPublic(weatherSource: WeatherSource, force: Bool = false) async {
        // A second caller waits for the refresh in flight instead of starting another.
        if let publicWork { return await publicWork.value }
        let epoch = publicEpoch
        let work = Task { await loadPublic(weatherSource: weatherSource, force: force, epoch: epoch) }
        publicWork = work
        await work.value
        if epoch == publicEpoch { publicWork = nil }
    }

    private func loadPublic(weatherSource: WeatherSource, force: Bool, epoch: Int) async {
        isLoadingPublic = true
        defer {
            if epoch == publicEpoch { isLoadingPublic = false }
            publish()
        }
        let live = PocketLive.shared
        await fetchAnnouncements(epoch: epoch)
        guard isCurrentPublic(epoch) else { return }
        syncBookmarks(bookmarkIds)
        await bookmarkSync?.value
        guard isCurrentPublic(epoch) else { return }
        publish()
        do {
            let snapshot = try await backend.call { try await $0.calendar(forceRefresh: force, token: $1) }
            guard isCurrentPublic(epoch) else { return }
            live.putEvents(items: snapshot.feed.events)
            calendarError = nil
            calendarHasSkippedRecurringEvents = snapshot.feed.skippedRecurringEvents > 0
        } catch {
            if isCurrentPublic(epoch), error.kind != .cancelled {
                calendarError = error.message
                lastError = error.message
            }
        }
        if isCurrentPublic(epoch) { calendarPending = false }
        publish()
        await loadWidgets(force: force, epoch: epoch)
    }

    /// The home layout on screen; weather and YouBike follow the places its widgets chose.
    @ObservationIgnored private var widgetLayout = ""

    /// A widget that now asks for a place or source not loaded yet gets it right away.
    func setWidgetLayout(_ layout: String) {
        let before = widgetKeys(widgetLayout)
        let first = widgetLayout.isEmpty
        widgetLayout = layout
        PocketDashboard.shared.dropUnusedLiveData(layout: layout)
        guard !first, !widgetKeys(layout).isSubset(of: before) else { return }
        let epoch = publicEpoch
        Task {
            await loadWidgets(force: false, epoch: epoch)
            publish()
        }
    }

    private func widgetKeys(_ layout: String) -> Set<String> {
        let dashboard = PocketDashboard.shared
        return Set(dashboard.weatherRequests(layout: layout).map { "w:\($0.location.id)|\($0.source.name)" })
            .union(dashboard.youBikeStationsIn(layout: layout).map { "y:\($0.id)" })
    }

    /// Each weather widget's own location and source, and every chosen YouBike station.
    private func loadWidgets(force: Bool, epoch: Int) async {
        let live = PocketLive.shared
        let dashboard = PocketDashboard.shared
        for request in dashboard.weatherRequests(layout: widgetLayout) {
            guard isCurrentPublic(epoch) else { return }
            if let load = try? await backend.call({ try await $0.weather(source: request.source, location: request.location, forceRefresh: force, token: $1) }),
               let snapshot = load.snapshot, isCurrentPublic(epoch) {
                live.putWeather(location: request.location, source: request.source, snapshot: snapshot)
            }
        }
        guard isCurrentPublic(epoch) else { return }
        let stations = dashboard.youBikeStationsIn(layout: widgetLayout)
        guard !stations.isEmpty else { return }
        if let loads = try? await backend.call({ try await $0.youBike(stations: stations, forceRefresh: force, token: $1) }),
           isCurrentPublic(epoch) {
            for load in loads { if let snapshot = load.snapshot { live.putYouBike(stationId: load.stationId, snapshot: snapshot) } }
        }
        // A widget removed or re-pointed while this was loading leaves nothing behind.
        dashboard.dropUnusedLiveData(layout: widgetLayout)
    }

    /// The first page of the school's announcement list.
    private func fetchAnnouncements(epoch: Int) async {
        do {
            let page = try await backend.call { try await $0.announcements(pageIndex: 0, keyword: "", unitId: "-1", categoryId: "-1", token: $1) }
            guard isCurrentPublic(epoch) else { return }
            PocketLive.shared.putAnnouncements(items: page.announcements)
            announcementsLoaded = true
            announcementsLoadedAt = Date()
        } catch {
            if isCurrentPublic(epoch), error.kind != .cancelled { lastError = error.message }
        }
    }

    /// For the announcement reminder: fetches the list unless it was fetched in the last
    /// `maxAge` seconds. A launch in the background has no list in memory and nothing else loads
    /// one there; in the foreground the regular refresh has usually just done it.
    func loadAnnouncementsIfStale(maxAge: TimeInterval = 15 * 60, now: Date = Date()) async {
        if let loaded = announcementsLoadedAt, now.timeIntervalSince(loaded) < maxAge { return }
        if let publicWork { return await publicWork.value }
        if let announcementWork { return await announcementWork.value }
        let epoch = publicEpoch
        let work = Task {
            await fetchAnnouncements(epoch: epoch)
            publish()
        }
        announcementWork = work
        await work.value
        if epoch == publicEpoch { announcementWork = nil }
    }

    /// One page of the school's announcement list for the paged list; nil when a delete-all
    /// overtook it. The unfiltered first page also becomes the list the reminder compares against.
    func announcementPage(_ index: Int, keyword: String, unitId: String, categoryId: String) async throws -> SchoolAnnouncementPage? {
        let epoch = publicEpoch
        let page = try await backend.call {
            try await $0.announcements(pageIndex: Int32(index), keyword: keyword, unitId: unitId, categoryId: categoryId, token: $1)
        }
        guard isCurrentPublic(epoch) else { return nil }
        if index == 0, keyword.isEmpty, unitId == "-1", categoryId == "-1" {
            PocketLive.shared.putAnnouncements(items: page.announcements)
            announcementsLoaded = true
            announcementsLoadedAt = Date()
            publish()
        }
        return page
    }

    func cachedAnnouncementPage() async -> SchoolAnnouncementPage? {
        let epoch = publicEpoch
        let page = try? await backend.call { try await $0.cachedAnnouncements(token: $1) }
        return isCurrentPublic(epoch) ? page ?? nil : nil
    }

    func announcementFilters(cached: Bool) async throws -> AnnouncementFilterOptions {
        if cached { return try await backend.call { try await $0.cachedAnnouncementFilters(token: $1) } }
        return try await backend.call { try await $0.announcementFilters(token: $1) }
    }

    /// Later pages the list has loaded, so a bookmark set there can be saved offline.
    func rememberPagedAnnouncements(_ items: [SchoolAnnouncement]) {
        PocketLive.shared.putPagedAnnouncements(items: items)
    }

    /// For the reminder when only some units are subscribed: the newest page of each, as Android
    /// checks them one by one. Nil when nothing could be fetched.
    func announcementHeadlines(unitIds: [String]) async -> [AnnouncementHeadline]? {
        let epoch = publicEpoch
        var headlines: [AnnouncementHeadline] = []
        var fetched = false
        for unitId in unitIds {
            guard isCurrentPublic(epoch) else { return nil }
            guard let page = try? await backend.call({
                try await $0.announcements(pageIndex: 0, keyword: "", unitId: unitId, categoryId: "-1", token: $1)
            }) else { continue }
            fetched = true
            headlines += page.announcements.map { AnnouncementHeadline(id: $0.id, title: $0.title) }
        }
        guard fetched, isCurrentPublic(epoch) else { return nil }
        var seen = Set<String>()
        return headlines.filter { seen.insert($0.id).inserted }
    }

    /// Ends every public request that is under way and waits until none of them can write again.
    private func revokePublicWork() async {
        publicEpoch += 1
        bookmarkIds = []
        bookmarksReadFailed = false
        let pending = [publicWork, announcementWork, bookmarkSync].compactMap { $0 }
        publicWork = nil
        announcementWork = nil
        bookmarkSync = nil
        isLoadingPublic = false
        calendarPending = true
        calendarError = nil
        calendarHasSkippedRecurringEvents = false
        announcementsLoadedAt = nil
        for task in pending { task.cancel() }
        for task in pending { await task.value }
    }

    // MARK: Account

    /// Restores the stored session and loads the account's data, once per launch no matter how many
    /// callers ask or how early they ask; everyone waits for the same restore to finish.
    func restoreOnce() async {
        if let restoring { return await restoring.value }
        // Before the first unlock, and on a locked device, the Keychain cannot be read. That is
        // not a failed restore: nothing is reported and the next caller tries again.
        guard !restoreSettled, let generation = privacyGeneration(), UIApplication.shared.isProtectedDataAvailable else { return }
        let epoch = accountEpoch
        let task = Task { await restore(epoch: epoch, generation: generation) }
        restoring = task
        await task.value
        // A restore that failed (storage busy, Keychain error) is tried again by the next caller.
        if !restoreSettled { restoring = nil }
    }

    /// The stored session has been read: either restored, or known to be absent.
    private(set) var restoreSettled = false

    /// Restores a stored session at launch. A failure leaves the app in guest mode.
    private func restore(epoch: Int, generation: UInt64) async {
        do {
            let result: Result<AuthenticatedSession?, PocketError> = await serialized {
                guard self.accountEpoch == epoch, self.privacyGeneration() == generation else {
                    return .failure(PocketError(kind: .cancelled, message: "還原登入已取消"))
                }
                do { return .success(try await self.backend.restoreSession()) }
                catch { return .failure(PocketError(error)) }
            }
            guard self.accountEpoch == epoch, privacyGeneration() == generation else { return }
            session = try result.get()
            restoreSettled = true
        } catch {
            guard self.accountEpoch == epoch, privacyGeneration() == generation else { return }
            session = nil
            if error.kind != .cancelled { lastError = error.message }
        }
        publish()
        if session != nil { await refreshPrivate() }
    }

    /// Verifies the cookies captured by the school web view and stores the session.
    /// Signing in over another account is a complete logout first: nothing of the previous
    /// student stays in memory, in the Keychain or in the cache.
    func login(studentNo: String, cookies: [String: String]) async throws(PocketError) {
        guard let generation = privacyGeneration() else { throw PocketError(kind: .cancelled, message: "登入已取消") }
        let switching = session.map { $0.studentNo != studentNo } ?? false
        if session != nil { endSessionInMemory() }
        accountEpoch += 1
        let epoch = accountEpoch
        let result: Result<AuthenticatedSession, PocketError> = await serialized { [backend] in
            do {
                // Only switching students requires a full sign-out; the same student's
                // login rotates the authorization without deleting local account settings.
                return .success(try await switching
                    ? backend.switchAccount(studentNo: studentNo, cookies: cookies)
                    : backend.login(studentNo: studentNo, cookies: cookies))
            } catch {
                return .failure(PocketError(error))
            }
        }
        let established = try result.get()
        // A logout or another login asked for while this one was verifying wins; its cleanup is
        // already queued behind this login and removes what was just stored.
        guard epoch == accountEpoch else { throw PocketError(kind: .cancelled, message: "登入已取消") }
        guard privacyGeneration() == generation else {
            try await logout()
            throw PocketError(kind: .cancelled, message: "登入已取消")
        }
        session = established
        restoreSettled = true
        publish()
        await refreshPrivate()
    }

    /// Account storage work (logout, delete, the cleanup after an expired session, login) runs one
    /// at a time in the order it was asked for. A login therefore waits for a logout that is still
    /// deleting, which would otherwise remove the new session it had just stored.
    private func serialized<T: Sendable>(_ work: @escaping @MainActor () async -> T) async -> T {
        let previous = accountWork
        let task = Task { @MainActor in
            await previous?.value
            return await work()
        }
        accountWork = Task { _ = await task.value }
        return await task.value
    }

    /// Forgets the signed-in student everywhere in memory. Storage is cleaned by the caller.
    private func endSessionInMemory() {
        accountEpoch += 1
        restoreSettled = true
        session = nil
        subjectOverrides = nil
        profilePhoto = nil
        lastGradeCheck = nil
        loadingAuthorization = nil
        isLoadingPrivate = false
        homeScheduleStatus = nil
        gradeBaseline.clear()
        PocketLive.shared.clearPrivate()
        publish()
    }

    /// Memory is revoked first; a `.cleanupIncomplete` failure is rethrown so the caller offers a retry.
    /// Shows the change at once and writes it to the account store.
    func setSubjectOverrides(_ json: String) {
        guard let session else { return }
        let previous = subjectOverrides
        subjectOverrides = json
        let models = PocketScheduleStore.shared.overrideModels(overrides: json)
        // Writes are stored in the order they were made, so a slow earlier save cannot land on
        // top of a later one.
        let earlier = overrideSave
        overrideSave = Task {
            await earlier?.value
            do {
                try await backend.call { try await $0.saveSubjectOverrides(session: session, overrides: models, token: $1) }
            } catch {
                let error = PocketError(error)
                // What is on screen must be what is stored: go back, unless a newer edit or
                // another account has taken over since.
                if subjectOverrides == json, self.session?.authorizationId == session.authorizationId {
                    subjectOverrides = previous
                    publish()
                }
                note(error, for: session)
                if error.kind != .authenticationExpired, error.kind != .cancelled {
                    lastError = "自訂科目名稱未能儲存：\(error.message)"
                }
            }
        }
    }

    @ObservationIgnored private var overrideSave: Task<Void, Never>?

    /// Waits until every subject override written so far is stored or rolled back.
    func subjectOverridesSettled() async { await overrideSave?.value }

    /// After a backup was restored into the account store.
    func reloadSubjectOverrides() async {
        guard let session, let generation = privacyGeneration() else { return }
        do {
            let overrides = try await backend.call { try await $0.subjectOverrides(session: session, token: $1) }
            guard isCurrent(session, generation: generation) else { return }
            subjectOverrides = PocketScheduleStore.shared.overridesJson(models: overrides)
        } catch { if isCurrent(session, generation: generation) { note(error, for: session) } }
    }

    func logout() async throws(PocketError) {
        endSessionInMemory()
        let result: Result<Void, PocketError> = await serialized { [backend] in
            do { return .success(try await backend.logout()) } catch { return .failure(PocketError(error)) }
        }
        try result.get()
    }

    /// Stores the photo for the signed-in student only; nil removes it. Logout and delete-all
    /// remove it with the rest of the account's private data.
    func setProfilePhoto(_ photo: Data?) async throws(PocketError) {
        guard let session else { return }
        try await backend.call { try await $0.saveProfilePhoto(session: session, base64: photo?.base64EncodedString(), token: $1) }
        guard self.session?.authorizationId == session.authorizationId else { return }
        profilePhoto = photo
        publish()
    }

    /// 開發者選項's selective clearing. Runs in turn with logout and login; anything chosen that
    /// is still stored afterwards is thrown as `.cleanupIncomplete`.
    func clearLocalData(_ areas: [LocalDataArea]) async throws(PocketError) {
        let result: Result<Void, PocketError> = await serialized { [backend] in
            do {
                try await backend.call { try await $0.clearLocalData(areas: areas, token: $1) }
                return .success(())
            } catch {
                return .failure(PocketError(error))
            }
        }
        try result.get()
    }

    func deleteAllData() async throws(PocketError) {
        endSessionInMemory()
        // Requests still on the wire would otherwise write the announcement cache, the read state
        // and the bookmarks back after they were deleted. They are stopped and waited for first,
        // so whatever they managed to store is removed with everything else.
        await revokePublicWork()
        PocketLive.shared.clearAll()
        announcementsLoaded = false
        publish()
        let result: Result<Void, PocketError> = await serialized { [backend] in
            do { return .success(try await backend.deleteAllData()) } catch { return .failure(PocketError(error)) }
        }
        try result.get()
    }

    /// Reports a failure. A session the school no longer accepts ends here: memory, Keychain and
    /// the private cache are cleared exactly as on logout, so the next launch does not restore it.
    /// `session` is the one the failed request was made for; a late failure of a previous account
    /// must not sign out the student who is signed in now.
    private func note(_ error: PocketError, for session: AuthenticatedSession? = nil) {
        guard error.kind != .cancelled else { return }
        if error.kind == .authenticationExpired {
            guard let session, session.authorizationId == self.session?.authorizationId else { return }
            lastError = error.message
            endSessionInMemory()
            if let onSessionExpired {
                expirationCleanup = onSessionExpired()
                return
            }
            expirationCleanup = Task {
                let failure: PocketError? = await serialized { [backend] in
                    do { try await backend.logout(); return nil } catch { return PocketError(error) }
                }
                if let failure { lastError = failure.message }
            }
            return
        }
        lastError = error.message
    }

    // MARK: Signed-in data

    func refreshPrivate(force: Bool = false) async {
        guard let session, let generation = privacyGeneration(), loadingAuthorization != session.authorizationId else { return }
        loadingAuthorization = session.authorizationId
        isLoadingPrivate = true
        defer {
            if loadingAuthorization == session.authorizationId {
                loadingAuthorization = nil
                isLoadingPrivate = false
            }
            publish()
        }
        let live = PocketLive.shared
        // Each write is skipped when the account changed while the request was in flight.
        func current() -> Bool {
            privacyGeneration() == generation && !Task.isCancelled
                && self.session?.authorizationId == session.authorizationId && self.session?.studentNo == session.studentNo
        }

        do {
            // The cache holds the student's own week only; another chosen class or term waits for its own load.
            if let cached = try await backend.call({ try await $0.latestSchedule(session: session, token: $1) }), current(),
               scheduleChoice.classValue.isEmpty,
               scheduleChoice.yearValue.isEmpty || scheduleChoice.yearValue == cached.report.yearTermValue {
                live.putSchedule(classValue: "", report: cached.report)
                scheduleRevision += 1
                publish()
            }
            guard current() else { return }
            let overrides = try await backend.call { try await $0.subjectOverrides(session: session, token: $1) }
            guard current() else { return }
            subjectOverrides = PocketScheduleStore.shared.overridesJson(models: overrides)
            let structure = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: force, token: $1) }
            guard current() else { return }
            live.putStructure(items: structure)
            publish()
            for exam in live.currentTermExamValues().reversed() {
                guard current() else { return }
                await loadReport(examValue: exam, force: force)
            }
        } catch { if current() { note(error, for: session) } }

        if current() { await loadSchedule(classValue: scheduleChoice.classValue, yearValue: scheduleChoice.yearValue) }
    }

    func loadProfile() async {
        guard let session, let generation = privacyGeneration() else { return }
        func current() -> Bool {
            privacyGeneration() == generation && !Task.isCancelled && self.session?.authorizationId == session.authorizationId
        }
        let photo = try? await backend.call { try await $0.profilePhoto(session: session, token: $1) }
        guard current() else { return }
        profilePhoto = photo.flatMap { Data(base64Encoded: $0) }
        do {
            let info = try await backend.call { try await $0.fetchStudentInfo(session: session, token: $1) }
            guard current() else { return }
            PocketLive.shared.studentInfo = info
            publish()
        } catch { if current() { note(error, for: session) } }
    }

    /// The simulator credits stored for this exam and account, for `PocketSimulator.restoreCredits`.
    func simulatorCredits(examValue: String) async -> String? {
        try? await storedSimulatorCredits(examValue: examValue)
    }

    /// nil when nothing is stored; throws when the stored credits could not be read, so an editor
    /// does not offer defaults that would overwrite them.
    func storedSimulatorCredits(examValue: String) async throws(PocketError) -> String? {
        guard let generation = privacyGeneration() else { throw PocketError(kind: .cancelled, message: "讀取學分已取消") }
        guard let session, let year = PocketLive.shared.yearValueOf(examValue: examValue),
              let code = PocketLive.shared.examCodeOf(examValue: examValue) else {
            throw PocketError(kind: .storage, message: "尚未登入，無法讀取學分")
        }
        do {
            let credits = try await backend.call {
                try await $0.simulatorCredits(session: session, yearValue: year, examValue: code, token: $1)
            }
            guard isCurrent(session, generation: generation) else {
                throw PocketError(kind: .cancelled, message: "讀取學分已取消")
            }
            return credits
        } catch {
            throw PocketError(error)
        }
    }

    /// Stores `PocketSimulator.creditsJson()`; nil removes the stored credits. Throws when the
    /// credits were not stored, so the caller does not mark them as confirmed.
    func saveSimulatorCredits(examValue: String, json: String?) async throws(PocketError) {
        guard let session, let year = PocketLive.shared.yearValueOf(examValue: examValue),
              let code = PocketLive.shared.examCodeOf(examValue: examValue) else {
            throw PocketError(kind: .storage, message: "尚未登入，無法儲存學分")
        }
        do {
            try await backend.call {
                try await $0.saveSimulatorCredits(session: session, yearValue: year, examValue: code, settingsJson: json, token: $1)
            }
        } catch {
            let error = PocketError(error)
            note(error, for: session)
            throw error
        }
    }

    func loadReport(examValue: String, force: Bool = false) async {
        // `examValue` is the term + exam key the grade screens use; the school wants the two parts.
        guard let session, let generation = privacyGeneration(), let year = PocketLive.shared.yearValueOf(examValue: examValue),
              let code = PocketLive.shared.examCodeOf(examValue: examValue) else { return }
        if !force, PocketLive.shared.hasReport(yearValue: year, examValue: code) { return }
        do {
            let report = try await backend.call {
                try await $0.fetchGrades(session: session, yearValue: year, examValue: code, forceRefresh: force, token: $1)
            }
            guard privacyGeneration() == generation, !Task.isCancelled, self.session?.authorizationId == session.authorizationId else { return }
            PocketLive.shared.putReport(yearValue: year, examValue: code, report: report)
        } catch { if isCurrent(session, generation: generation) { note(error, for: session) } }
        publish()
    }

    /// Every report of `examValues` not loaded yet, for the subject trend; one request at a time.
    func loadReports(examValues: [String]) async {
        for exam in examValues {
            guard !Task.isCancelled else { return }
            await loadReport(examValue: exam)
        }
    }

    /// The timetable the student chose, as Android asks for it: a term and a class. Empty values
    /// mean the newest term and the student's own timetable. Set by `AppModel`, which keeps it.
    struct ScheduleChoice: Equatable {
        var yearValue = ""
        var classValue = ""
    }

    @ObservationIgnored var scheduleChoice = ScheduleChoice() {
        didSet { if oldValue != scheduleChoice { homeScheduleStatus = nil } }
    }
    /// The term `PocketLive.scheduleClasses` belongs to.
    @ObservationIgnored private var scheduleClassesYear = ""

    /// The school's terms, then the classes of `yearValue` (or of the newest term when it is empty
    /// or no longer listed). Returns the term actually used and its `[year, term]` parts.
    private func scheduleTerm(_ session: AuthenticatedSession, yearValue: String, generation: UInt64) async throws(PocketError) -> (String, [String])? {
        let live = PocketLive.shared
        let years = try await backend.call { try await $0.scheduleYears(session: session, token: $1) }
        guard isCurrent(session, generation: generation) else { return nil }
        live.scheduleYears = years
        guard let chosen = (years.first { $0.value == yearValue } ?? years.first)?.value,
              let parts = live.yearTermParts(value: chosen), parts.count == 2 else { return nil }
        if live.scheduleClasses.isEmpty || scheduleClassesYear != chosen {
            let classes = try await backend.call { try await $0.scheduleClasses(session: session, year: parts[0], term: parts[1], token: $1) }
            guard isCurrent(session, generation: generation) else { return nil }
            live.scheduleClasses = classes
            scheduleClassesYear = chosen
        }
        publish()
        return (chosen, parts)
    }

    private func isCurrent(_ session: AuthenticatedSession, generation: UInt64) -> Bool {
        privacyGeneration() == generation && !Task.isCancelled && self.session?.authorizationId == session.authorizationId
    }

    /// The terms and the classes of `yearValue` for the timetable choice. Returns the message to
    /// show when they could not be loaded.
    func loadScheduleOptions(yearValue: String) async -> String? {
        guard let generation = privacyGeneration() else { return nil }
        guard let session else { return "請先登入校務帳號" }
        do {
            guard try await scheduleTerm(session, yearValue: yearValue, generation: generation) != nil else {
                return isCurrent(session, generation: generation) ? "學校尚未提供可選學期" : nil
            }
            return nil
        } catch {
            guard isCurrent(session, generation: generation) else { return nil }
            note(error, for: session)
            return error.kind == .cancelled ? nil : "無法載入學期與班級，請重試"
        }
    }

    /// The school's week list of `yearValue`. Returns the message to show when it failed.
    func loadScheduleWeeks(yearValue: String) async -> String? {
        guard let generation = privacyGeneration() else { return nil }
        guard let session, let parts = PocketLive.shared.yearTermParts(value: yearValue), parts.count == 2 else {
            return "無法取得週次，請重試"
        }
        do {
            let weeks = try await backend.call { try await $0.scheduleWeeks(session: session, year: parts[0], term: parts[1], token: $1) }
            guard isCurrent(session, generation: generation) else { return nil }
            PocketLive.shared.putScheduleWeeks(yearValue: yearValue, weeks: weeks)
            publish()
            return nil
        } catch {
            return isCurrent(session, generation: generation) && error.kind != .cancelled ? "無法取得週次，請重試" : nil
        }
    }

    /// Whether `classValue` of `yearValue` is the timetable the student chose. That one is also
    /// stored as the student's own (empty class), which the home page, the widget, the course
    /// reminders and the Live Activity read.
    private func isChosen(classValue: String, yearValue: String) -> Bool {
        classValue == scheduleChoice.classValue && (scheduleChoice.yearValue.isEmpty || scheduleChoice.yearValue == yearValue)
    }

    enum ScheduleLoadOutcome {
        case loaded, unpublished, failed, cancelled

        init(_ result: ScheduleFetchResult) {
            switch result {
            case is ScheduleFetchResultAvailable, is ScheduleFetchResultEmpty: self = .loaded
            case is ScheduleFetchResultUnpublished: self = .unpublished
            default: self = .failed
            }
        }
    }

    /// This week and the semester timetable of `classValue` (empty: the student's own) in
    /// `yearValue` (empty: the newest term).
    @discardableResult
    func loadSchedule(classValue: String, yearValue: String = "", reporting scopeToReport: ScheduleScope = .currentWeek) async -> ScheduleLoadOutcome {
        guard let session, let generation = privacyGeneration() else { return .cancelled }
        func current() -> Bool {
            privacyGeneration() == generation && !Task.isCancelled && self.session?.authorizationId == session.authorizationId
        }
        let live = PocketLive.shared
        var outcome: ScheduleLoadOutcome = .failed
        let choice = ScheduleChoice(yearValue: yearValue, classValue: classValue)
        func updateHome(_ status: HomeScheduleStatus?) {
            guard current(),
                  scheduleChoice == choice else { return }
            homeScheduleStatus = status
        }
        var checkedWeek = false
        do {
            guard let (chosenYear, parts) = try await scheduleTerm(session, yearValue: yearValue, generation: generation) else {
                guard current() else { return .cancelled }
                updateHome(.unpublished)
                publish()
                return .failed
            }
            // An empty class number asks the school for the signed-in student's own timetable. The
            // class list covers the whole school, so its first entry is somebody else's class.
            let classNo = classValue
            for scope in [ScheduleScope.currentWeek, .semester] {
                guard current() else { return .cancelled }
                let result = try await backend.call {
                    try await $0.fetchSchedule(
                        session: session, yearValue: chosenYear, year: parts[0], term: parts[1], classNo: classNo, scope: scope, token: $1
                    )
                }
                guard current() else { return .cancelled }
                if scope == scopeToReport { outcome = ScheduleLoadOutcome(result) }
                let report: ScheduleReport? = switch result {
                case let value as ScheduleFetchResultAvailable: value.report
                case let value as ScheduleFetchResultEmpty: value.report
                case let value as ScheduleFetchResultUnpublished: value.semesterFallback
                case let value as ScheduleFetchResultFailed: value.semesterFallback
                default: nil
                }
                if scope == .currentWeek {
                    checkedWeek = true
                    updateHome(HomeScheduleStatus(result))
                }
                if let report {
                    live.putSchedule(classValue: classValue, report: report)
                    // The widget snapshot, course reminders and the Live Activity are planned from
                    // the student's timetable, which arrives after sign-in has been announced.
                    if isChosen(classValue: classValue, yearValue: chosenYear) {
                        if !classValue.isEmpty { live.putSchedule(classValue: "", report: report) }
                        scheduleRevision += 1
                    }
                }
                // Android #288: once this week's last class day is over, next week is planned too; an
                // unpublished next week leaves the current one in place.
                if current(), scope == .currentWeek, let report, PocketSchedules.shared.needsNextWeek(report: report),
                   let next = try? await backend.call({
                       try await $0.fetchScheduleWeek(
                           session: session, yearValue: chosenYear, year: parts[0], term: parts[1], classNo: classNo, weekOffset: 1, token: $1
                       )
                   }),
                   current() {
                    let nextReport: ScheduleReport? = switch next {
                    case let value as ScheduleFetchResultAvailable: value.report
                    case let value as ScheduleFetchResultEmpty: value.report
                    default: nil
                    }
                    if let nextReport {
                        live.putSchedule(classValue: classValue, report: nextReport)
                        if isChosen(classValue: classValue, yearValue: chosenYear) {
                            if !classValue.isEmpty { live.putSchedule(classValue: "", report: nextReport) }
                            scheduleRevision += 1
                        }
                    }
                    updateHome(HomeScheduleStatus(next))
                }
                publish()
            }
        } catch {
            guard current(), error.kind != .cancelled else { return .cancelled }
            if !checkedWeek { updateHome(.failed) }
            note(error, for: session)
        }
        publish()
        return outcome
    }

    /// Another week of the weekly timetable, `weekOffset` weeks from the current one.
    func loadScheduleWeek(classValue: String, weekOffset: Int, yearValue: String = "") async -> ScheduleLoadOutcome {
        guard let session, let generation = privacyGeneration(), weekOffset != 0 else { return .cancelled }
        let live = PocketLive.shared
        do {
            guard let (chosenYear, parts) = try await scheduleTerm(session, yearValue: yearValue, generation: generation) else {
                guard isCurrent(session, generation: generation) else { return .cancelled }
                publish()
                return .failed
            }
            guard privacyGeneration() == generation, !Task.isCancelled, self.session?.authorizationId == session.authorizationId else { return .cancelled }
            let classNo = classValue
            let result = try await backend.call {
                try await $0.fetchScheduleWeek(
                    session: session, yearValue: chosenYear, year: parts[0], term: parts[1], classNo: classNo,
                    weekOffset: Int32(weekOffset), token: $1
                )
            }
            guard privacyGeneration() == generation, !Task.isCancelled, self.session?.authorizationId == session.authorizationId else { return .cancelled }
            switch result {
            case let value as ScheduleFetchResultAvailable: live.putSchedule(classValue: classValue, report: value.report)
            case let value as ScheduleFetchResultEmpty: live.putSchedule(classValue: classValue, report: value.report)
            case is ScheduleFetchResultUnpublished: lastError = "學校尚未提供這一週的課表。"
            default: lastError = "無法更新這一週的課表，請稍後再試。"
            }
            publish()
            return ScheduleLoadOutcome(result)
        } catch {
            guard isCurrent(session, generation: generation), error.kind != .cancelled else { return .cancelled }
            note(error, for: session)
            publish()
            return .failed
        }
    }

    /// Fetches the newest exam again and compares it with the report the app already had.
    /// Returns the alert to show, or nil when nothing changed or the check could not run.
    func checkGradeUpdate(at date: Date, settings: PlatformNotificationSettings) async -> PlannedNotification? {
        guard let generation = privacyGeneration(), settings.notificationsEnabled, settings.gradeUpdates else { return nil }
        if let lastGradeCheck, date.timeIntervalSince(lastGradeCheck) < Self.gradeCheckInterval { return nil }
        // The session and the grade cache are unreadable while the device is locked. The check
        // waits for the next refresh instead of failing and blocking the following 15 minutes.
        guard UIApplication.shared.isProtectedDataAvailable else { return nil }
        if session == nil { await restoreOnce() }
        let live = PocketLive.shared
        guard let session, privacyGeneration() == generation, !Task.isCancelled else { return nil }
        func current() -> Bool {
            privacyGeneration() == generation && !Task.isCancelled && self.session?.authorizationId == session.authorizationId
        }
        do {
            // Android watches one exam the student picked; here the newest exam is watched
            // automatically, so the exam list is refetched first or a new exam would go unnoticed.
            let baseline = gradeBaseline.exams(authorizationId: session.authorizationId)
            let structure = try await backend.call { try await $0.loadStructure(session: session, forceRefresh: true, token: $1) }
            guard current() else { return nil }
            live.putStructure(items: structure)
            let exams = live.currentTermExamValues()
            // Only a check that ran to the end moves the baseline and the 15-minute timer.
            func completed() {
                gradeBaseline.save(exams: exams, authorizationId: session.authorizationId)
                lastGradeCheck = date
            }
            guard let key = exams.last,
                  let year = live.yearValueOf(examValue: key), let code = live.examCodeOf(examValue: key) else {
                completed()
                return nil
            }
            // The cached report is what an exam is compared with. An exam that was not listed at
            // the last completed check has nothing to compare with, even when that check found no
            // exams at all; the very first check after sign-in only records what exists.
            let isNewExam = live.isNewExam(baseline: baseline, key: key)
            // As Android's enable step, the first check only records the current report as the baseline.
            let isFirstCheck = baseline == nil
            let before: GradeReport? = isNewExam || isFirstCheck ? nil : try await backend.call {
                try await $0.fetchGrades(session: session, yearValue: year, examValue: code, forceRefresh: false, token: $1)
            }
            guard current() else { return nil }
            let after = try await backend.call {
                try await $0.fetchGrades(session: session, yearValue: year, examValue: code, forceRefresh: true, token: $1)
            }
            guard current() else { return nil }
            live.putReport(yearValue: year, examValue: code, report: after)
            completed()
            publish()
            if isFirstCheck { return nil }
            return PocketPlatform.shared.gradeChangeNotification(
                before: before, after: after, studentNo: session.studentNo, yearValue: year, examValue: code,
                examName: after.examSummary?.examName ?? "", nowMillis: date.epochMillis, settings: settings
            )?.opening(.grades(exam: key))
        } catch {
            // A failed background check is not worth an error on screen and the next one retries,
            // but a session the school no longer accepts ends here as it does everywhere else.
            let error = PocketError(error)
            if error.kind == .authenticationExpired { note(error, for: session) }
            return nil
        }
    }

    /// Returns the message to show when either part failed, so the screen can say that the
    /// records shown are from the last successful update.
    @discardableResult
    func loadRecords(selected: RecordSemester?, refreshSemesters: Bool = false) async -> String? {
        guard let session, let generation = privacyGeneration() else { return nil }
        func current() -> Bool {
            privacyGeneration() == generation && !Task.isCancelled && self.session?.authorizationId == session.authorizationId
        }
        var semesters = PocketLive.shared.recordSemesters
        if refreshSemesters || semesters.isEmpty {
            do {
                semesters = try await backend.call { try await $0.recordSemesters(session: session, token: $1) }
                guard current() else { return nil }
                PocketLive.shared.recordSemesters = semesters
                publish()
            } catch {
                guard current() else { return nil }
                note(error, for: session)
                return error.message
            }
        }
        guard let semester = semesters.first(where: { $0.year == selected?.year && $0.term == selected?.term })
            ?? semesters.first else { return nil }
        var failure: String?
        // Attendance and merits are independent: one failing must not discard the other.
        do {
            let attendance = try await backend.call { try await $0.attendance(session: session, semester: semester, token: $1) }
            guard current() else { return nil }
            PocketLive.shared.putAttendance(semester: semester, record: attendance)
        } catch {
            guard current() else { return nil }
            note(error, for: session)
            if error.kind != .cancelled { failure = error.message }
        }
        do {
            let merits = try await backend.call { try await $0.merits(session: session, semester: semester, token: $1) }
            guard current() else { return nil }
            PocketLive.shared.putMerits(semester: semester, records: merits)
        } catch {
            guard current() else { return nil }
            note(error, for: session)
            if error.kind != .cancelled { failure = failure ?? error.message }
        }
        publish()
        return failure
    }

    /// The six-semester statistics of attendance or merits. Returns the message to show on failure.
    func loadRecordHistory(merits: Bool) async -> String? {
        guard let session, let generation = privacyGeneration() else { return nil }
        do {
            let history = try await backend.call {
                merits ? try await $0.meritHistory(session: session, token: $1) : try await $0.attendanceHistory(session: session, token: $1)
            }
            guard privacyGeneration() == generation, !Task.isCancelled, self.session?.authorizationId == session.authorizationId else { return nil }
            if merits { PocketLive.shared.meritHistory = history } else { PocketLive.shared.attendanceHistory = history }
            publish()
            return nil
        } catch {
            note(error, for: session)
            return error.kind == .cancelled ? nil : error.message
        }
    }

    func loadAnnouncementDetail(id: String, category: String) async {
        do {
            let detail = try await backend.call { try await $0.announcementDetail(id: id, categoryHint: category, token: $1) }
            PocketLive.shared.putAnnouncementDetail(detail: detail)
        } catch { note(error) }
        publish()
    }
}

/// Production data for widgets, reminders and background refresh.
struct LivePlatformData: PlatformDataProviding {
    let live: LiveDataController
    /// False while the demo is showing; the school account is then left alone.
    let isActive: @MainActor () -> Bool
    private let shared = DemoPlatformData()

    /// A cold background launch has nothing in memory: restore the session and the cached timetable.
    func prepare() async {
        guard isActive(), UIApplication.shared.isProtectedDataAvailable else { return }
        await live.restoreOnce()
    }

    /// Public data, so no session is needed; skipped while the demo is showing.
    func loadAnnouncements() async {
        guard isActive() else { return }
        await live.loadAnnouncementsIfStale()
    }

    func scheduleSnapshot(scheduleNow: Date, deviceNow: Date) -> PlatformSnapshot {
        guard isActive() else { return .unknown }
        let snapshot = shared.scheduleSnapshot(scheduleNow: scheduleNow, deviceNow: deviceNow)
        // "Nothing to publish" only counts once the student's own timetable has been loaded.
        if snapshot == .none, live.scheduleRevision == 0 { return .unknown }
        return snapshot
    }

    func announcementHeadlines(at date: Date) -> [AnnouncementHeadline]? {
        guard isActive(), live.announcementsLoaded else { return nil }
        return shared.announcementHeadlines(at: date)
    }

    func announcementHeadlines(unitIds: [String], at date: Date) async -> [AnnouncementHeadline]? {
        guard isActive() else { return nil }
        return await live.announcementHeadlines(unitIds: unitIds)
    }

    func gradeNotification(at date: Date, settings: PlatformNotificationSettings) async -> PlannedNotification? {
        guard isActive() else { return nil }
        return await live.checkGradeUpdate(at: date, settings: settings)
    }
}
