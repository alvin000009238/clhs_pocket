import Observation
import OSLog
import PocketShared
import SwiftUI

@MainActor
final class DataCleanupDiagnostics {
    #if DEBUG
    @TaskLocal static var current: DataCleanupDiagnostics?
    private(set) var failures: [String] = []
    #endif

    static func record(_ category: String, _ error: Error) {
        let detail = "\(category): \(String(reflecting: type(of: error))) (code \((error as NSError).code))"
        Logger(subsystem: "com.clhs.pocket.ios", category: "DataCleanup").error("\(detail, privacy: .public)")
        #if DEBUG
        current?.failures.append(detail)
        #endif
    }
}

struct DeleteAllFeedback {
    let succeeded: Bool
    let detail: String?

    var message: String {
        succeeded ? "已刪除資料並登出。" : "部分資料未能刪除，請再試一次。"
    }
}

enum PocketTab: String, CaseIterable, Hashable {
    case home, schedule, grades, campus

    /// Labels come from the shared root catalogue so both platforms stay in step.
    var title: String {
        PocketRootCatalog.shared.titleAt(index: Int32(PocketTab.allCases.firstIndex(of: self) ?? 0))
    }

    var requiresSession: Bool {
        PocketRootCatalog.shared.requiresSessionAt(index: Int32(PocketTab.allCases.firstIndex(of: self) ?? 0))
    }

    var systemImage: String {
        switch self {
        case .home: "house.fill"
        case .schedule: "calendar"
        case .grades: "chart.bar.fill"
        case .campus: "building.columns.fill"
        }
    }
}

enum PocketRoute: Hashable {
    case announcements
    case announcement(String, source: AnnouncementZoomSource? = nil)
    case compactAnnouncement(String)
    case calendar
    case attendance
    case merits
    case subject(exam: String, name: String)
    case simulator(exam: String)
    case subjectTrend(subject: String? = nil, year: String? = nil)
    case comparison(exam: String)
    case campusSearch
    case announcementReminders
}

enum PocketAppearance: String, CaseIterable, Identifiable {
    case system, light, dark

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: "跟隨系統"
        case .light: "淺色"
        case .dark: "深色"
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

enum PocketSession: String {
    case guest, demo
}

/// App-level presentation state. Every figure shown on screen is produced by
/// the shared Kotlin core through `PocketDataSource`.
@MainActor
@Observable
final class AppModel {
    private enum Key {
        static let onboarding = "hasCompletedOnboarding"
        static let alertScope = "home.alertScope"
        static let appearance = "appearance"
        static let pureBlack = "amoledBlack"
        static let session = "session"
        static let notifications = "notificationsEnabled"
        static let dashboard = "dashboardLayout"
        static let overrides = "scheduleSubjectOverrides"
        static let scheduleClass = "scheduleClass"
        static let scheduleYear = "scheduleYear"
        static let unread = "unreadAnnouncementIds"
        static let bookmarks = "bookmarkedAnnouncementIds"
        static let campusPin = "campusPinnedAnnouncementId"
        static let lessonAlerts = "notifyLessons"
        static let gradeAlerts = "notifyGrades"
        static let announcementAlerts = "notifyAnnouncements"
        static let pauseEnabled = "backgroundPauseEnabled"
        static let pauseStart = "backgroundPauseStart"
        static let pauseEnd = "backgroundPauseEnd"
        static let weatherSource = "weatherSource"
        static let startOnSchedule = "startOnSchedule"
        static let scheduleDisplayMode = "scheduleDisplayMode"
        static let developer = "developerEnabled"
    }

    private let source: PocketDataSource = PocketEnvironment.shared.demo()
    /// Real data through `PocketBackend`; nil with `-dataMode demo` (UI tests, screenshots).
    let live: LiveDataController?
    /// Face ID / Touch ID / passcode lock over the whole window.
    let lock: AppLockController
    /// Personal calendar events, kept on this device only.
    let personalCalendar: PersonalCalendarStore
    let privateExports: PrivateExports
    let schoolWebCookies: SchoolWebCookies
    private let platformCoordinator: PocketPlatformCoordinator
    private var personalCalendarLoaded = false
    private var cleanupInProgress = false
    @ObservationIgnored private var privateDataGeneration: UInt64 = 0
    @ObservationIgnored private var settingsRestore: Task<Void, Error>?
    private static let pendingCleanupKey = "privacy.pendingCleanup"
    private var pendingCleanup: String? {
        didSet { defaults.set(pendingCleanup, forKey: Self.pendingCleanupKey) }
    }
    var hasPendingCleanup: Bool { pendingCleanup != nil }
    /// Message of an account action that failed (for example an incomplete logout cleanup).
    var accountError: String?

    /// Facade over whichever source is active. Reading it subscribes the view to live updates.
    var dataSource: PocketDataSource {
        _ = live?.revision
        return source
    }

    /// True while the screens show real data rather than the synthetic fixtures.
    var usesLiveData: Bool { live != nil && session != .demo }
    /// The school account's data, or nil while the demo is showing. The demo can be entered from
    /// the welcome screen with a real session still stored; it must never read or write that
    /// account's store, so account-scoped state goes through this instead of `live`.
    var account: LiveDataController? { usesLiveData && !hasPendingCleanup ? live : nil }
    let services = PocketAppServices()
    private let defaults: UserDefaults
    private let fixedClock: PocketClock?

    private var storedClock: PocketClock
    @ObservationIgnored private var nextWeekRequestedFor: String?
    /// Every screen derives its content from the clock, so it also carries the live-data revision.
    var clock: PocketClock {
        _ = live?.revision
        return storedClock
    }
    var selectedTab: PocketTab
    private(set) var homeReselection = 0
    private(set) var didFinishStartup = false
    var paths: [PocketTab: [PocketRoute]] = [:] {
        didSet {
            for tab in Array(announcementNavigationByTab.keys) {
                let oldPath = oldValue[tab, default: []]
                let newPath = paths[tab, default: []]
                if oldPath != newPath {
                    announcementNavigationByTab[tab]?.pathChanged(from: oldPath, to: newPath)
                }
            }
        }
    }
    private var announcementNavigationByTab: [PocketTab: AnnouncementNavigation] = [:]
    private(set) var gradesRootReselection = 0
    private(set) var scheduleReselection = 0
    var showingPersonal = false

    var hasCompletedOnboarding: Bool {
        didSet { defaults.set(hasCompletedOnboarding, forKey: Key.onboarding) }
    }

    /// Android's「啟動時開啟課表」: a cold launch opens the schedule instead of 首頁.
    var startOnSchedule: Bool {
        didSet { defaults.set(startOnSchedule, forKey: Key.startOnSchedule) }
    }

    /// Android's 單日／整週 choice for 課表; nil until the student picks one, so the screen can
    /// fall back to the day list at accessibility text sizes.
    var scheduleDisplayMode: ScheduleDisplayChoice? {
        didSet { defaults.set(scheduleDisplayMode?.rawValue, forKey: Key.scheduleDisplayMode) }
    }

    /// One-shot week step for 課表 (keyboard shortcuts, intents); the screen consumes it.
    private(set) var scheduleWeekStep: ScheduleWeekStep?

    /// Moves 課表 one week back (-1) or forward (+1), or back to this week (0).
    func stepScheduleWeek(_ delta: Int) {
        scheduleWeekStep = ScheduleWeekStep(delta: delta)
    }

    func takeScheduleWeekStep() -> ScheduleWeekStep? {
        defer { scheduleWeekStep = nil }
        return scheduleWeekStep
    }

    /// Unlocked by tapping the version ten times on the About page, as on Android.
    var developerEnabled: Bool {
        didSet { defaults.set(developerEnabled, forKey: Key.developer) }
    }

    var usage: UsageStatisticsStore { UsageStatisticsStore(defaults: defaults) }

    var appearance: PocketAppearance {
        didSet { defaults.set(appearance.rawValue, forKey: Key.appearance) }
    }

    /// Android's AMOLED option: dark mode uses a pure black page background.
    var pureBlack: Bool {
        didSet { defaults.set(pureBlack, forKey: Key.pureBlack) }
    }

    var session: PocketSession {
        didSet {
            defaults.set(session.rawValue, forKey: Key.session)
            if oldValue != session { demoScheduleClass = ""; demoScheduleYear = ""; dropDashboardEdit() }
            syncSource()
            syncWidgetLayout()
            guard live != nil, oldValue != session else { return }
            // The demo account and real data never share read state.
            syncingUnread = true
            unreadAnnouncementIds = session == .demo ? PocketCampusStore.shared.defaultUnreadIds() : []
            syncingUnread = false
            // Leaving the demo: pick the school account's data up again.
            if session != .demo, !resettingPreferences { Task { await refreshLiveData() } }
        }
    }

    private func syncSource() {
        if usesLiveData { PocketData.shared.useLive() } else { PocketData.shared.useDemo() }
        PocketData.shared.setDemoDate(clock: storedClock)
    }

    /// Home widget layout in the shared `OverviewWidgetInstance` JSON format.
    var dashboardLayout: String {
        didSet {
            defaults.set(dashboardLayout, forKey: Key.dashboard)
            syncWidgetLayout()
        }
    }

    /// The editor's unsaved layout. Home renders it while the editor is open; 完成 saves it.
    private(set) var dashboardDraft: String? {
        didSet { syncWidgetLayout() }
    }
    @ObservationIgnored private var draftHistory: [String] = []
    @ObservationIgnored private var addedDashboardWidgetIDs: [String] = []
    var homeWidgetToReveal: String?
    var dashboardHasChanges: Bool { dashboardDraft.map { $0 != dashboardLayout } ?? false }
    var canUndoDashboard: Bool { dashboardDraft != nil && !draftHistory.isEmpty }

    func beginDashboardEdit() {
        dashboardDraft = dashboardLayout
        draftHistory = []
        addedDashboardWidgetIDs = []
    }

    func addDashboardWidget(type: String) {
        addDashboardWidget { dashboard, layout in dashboard.add(layout: layout, type: type, clock: clock) }
    }

    func addDashboardWidget(_ add: (PocketDashboard, String) -> String) {
        editDashboard { dashboard, layout in
            let enabled = Set(dashboard.instances(layout: layout).filter(\.enabled).map(\.id))
            let next = add(dashboard, layout)
            if let added = dashboard.instances(layout: next).last(where: { $0.enabled && !enabled.contains($0.id) }) {
                if dashboardDraft != nil {
                    addedDashboardWidgetIDs.append(added.id)
                } else {
                    homeWidgetToReveal = added.id
                }
            }
            return next
        }
    }

    func saveDashboardEdit() {
        if let dashboardDraft, dashboardDraft != dashboardLayout {
            dashboardLayout = dashboardDraft
            let enabled = Set(PocketDashboard.shared.instances(layout: dashboardDraft).filter(\.enabled).map(\.id))
            homeWidgetToReveal = addedDashboardWidgetIDs.last(where: enabled.contains)
        }
        dashboardDraft = nil
        draftHistory = []
        addedDashboardWidgetIDs = []
    }

    /// A draft kept across a deep link belongs to the account and saved layout it started from;
    /// a sign-out, account change, delete-all or restore ends it unsaved.
    private func dropDashboardEdit() {
        discardDashboardEdit()
        homeWidgetToReveal = nil
        showingDashboardEditor = false
    }

    func discardDashboardEdit() {
        dashboardDraft = nil
        draftHistory = []
        addedDashboardWidgetIDs = []
    }

    func undoDashboardEdit() {
        guard dashboardDraft != nil, let previous = draftHistory.popLast() else { return }
        dashboardDraft = previous
    }

    /// Weather and YouBike widgets load what the visible layout asks for, including a draft.
    private func syncWidgetLayout() {
        guard usesLiveData, let live else { return }
        live.setWidgetLayout(dashboardDraft ?? dashboardLayout)
    }

    /// Offline township search; the bundled catalogue is read on first use.
    func searchWeatherLocations(_ query: String) -> [PocketChoice] {
        if !PocketWeatherCatalog.shared.isLoaded,
           let url = Bundle.main.url(forResource: "weather_locations", withExtension: "json"),
           let json = try? String(contentsOf: url, encoding: .utf8) {
            _ = PocketWeatherCatalog.shared.load(json: json)
        }
        return PocketDashboard.shared.searchWeatherLocations(query: query)
    }

    /// Public YouBike search in live mode, the demo stations otherwise.
    func searchYouBikeStations(_ query: String) async throws(PocketError) -> [YouBikeStation] {
        guard usesLiveData, let live else { return PocketDashboard.shared.searchDemoYouBikeStations(query: query) }
        return try await live.backend.call { try await $0.searchYouBikeStations(query: query, token: $1) }
    }

    /// Personal subject overrides as the shared `ScheduleSubjectOverride` JSON list.
    /// Custom subject names. Signed in, they belong to the account (and its settings backup);
    /// otherwise they are a device preference.
    var scheduleOverrides: String {
        get { account?.subjectOverrides ?? localScheduleOverrides }
        set {
            if let account, account.session != nil { account.setSubjectOverrides(newValue) } else { localScheduleOverrides = newValue }
        }
    }

    private var localScheduleOverrides: String {
        didSet { defaults.set(localScheduleOverrides, forKey: Key.overrides) }
    }

    var unreadAnnouncementIds: Set<String> {
        didSet {
            guard usesLiveData else {
                defaults.set(Array(unreadAnnouncementIds), forKey: Key.unread)
                return
            }
            let read = oldValue.subtracting(unreadAnnouncementIds)
            guard !syncingUnread, !read.isEmpty, let live else { return }
            Task { try? await live.backend.call { try await $0.markAnnouncementsRead(ids: read, token: $1) } }
        }
    }
    @ObservationIgnored private var syncingUnread = false

    /// Marks an opened announcement read, also one not in the unread set yet (found by search before
    /// the set was synced), so the next sync does not list it as unread again.
    func markAnnouncementRead(_ id: String) {
        if unreadAnnouncementIds.contains(id) {
            unreadAnnouncementIds.remove(id)
            return
        }
        guard usesLiveData, let live else { return }
        Task { try? await live.backend.call { try await $0.markAnnouncementsRead(ids: [id], token: $1) } }
    }

    var bookmarkedAnnouncementIds: Set<String> {
        didSet {
            defaults.set(Array(bookmarkedAnnouncementIds), forKey: Key.bookmarks)
            // A pin belongs to a bookmark: removing the bookmark removes the pin with it.
            if campusPinnedAnnouncementId != nil {
                campusPinnedAnnouncementId = CampusPinRule.kept(campusPinnedAnnouncementId, bookmarks: bookmarkedAnnouncementIds)
            }
            guard oldValue != bookmarkedAnnouncementIds, !resettingPreferences, usesLiveData else { return }
            live?.syncBookmarks(bookmarkedAnnouncementIds)
        }
    }

    /// The bookmarked announcement shown on the campus hub instead of the school's pinned one.
    private(set) var campusPinnedAnnouncementId: String? = nil {
        didSet { defaults.set(campusPinnedAnnouncementId, forKey: Key.campusPin) }
    }

    /// Pins a bookmarked announcement to the campus hub, replacing any earlier pin.
    /// Returns false, changing nothing, when the announcement is not bookmarked.
    @discardableResult
    func pinToCampus(_ id: String) -> Bool {
        guard let pin = CampusPinRule.pin(id, bookmarks: bookmarkedAnnouncementIds) else { return false }
        campusPinnedAnnouncementId = pin
        return true
    }

    /// Unpins [id] if it is the current pin; the bookmark stays.
    func removeCampusPin(_ id: String) {
        campusPinnedAnnouncementId = CampusPinRule.unpinned(campusPinnedAnnouncementId, id: id)
    }

    // Notification and quiet-hours preferences live in `PlatformSettings`, which the platform
    // coordinator reads; these forward so every screen edits the same values.
    private var platform: PlatformSettings { .shared }
    var notifyLessons: Bool { get { platform.courseReminders } set { platform.courseReminders = newValue } }
    var notifyGrades: Bool { get { platform.gradeUpdates } set { platform.gradeUpdates = newValue } }
    var notifyAnnouncements: Bool { get { platform.announcements } set { platform.announcements = newValue } }
    var pauseEnabled: Bool { get { platform.pauseEnabled } set { platform.pauseEnabled = newValue } }
    /// Minutes after midnight.
    var pauseStart: Int { get { platform.pauseStartMinute } set { platform.pauseStartMinute = newValue } }
    var pauseEnd: Int { get { platform.pauseEndMinute } set { platform.pauseEndMinute = newValue } }
    var weatherSource: String {
        didSet {
            defaults.set(weatherSource, forKey: Key.weatherSource)
            // Nothing is fetched while the demo shows or while delete-all resets the preferences.
            guard oldValue != weatherSource, !resettingPreferences else { return }
            // The home weather widgets follow the chosen source; CWA falls back where it has no forecast.
            // As on Android, they only move to CWA once a key is stored, so they keep showing a forecast.
            if weatherSource == "cwa" {
                let layout = dashboardLayout
                Task {
                    guard await hasCwaKey(), weatherSource == "cwa", dashboardLayout == layout else { return }
                    applyWeatherSourceToWidgets()
                }
            } else {
                applyWeatherSourceToWidgets()
            }
            guard usesLiveData, let live else { return }
            Task { await live.refreshPublic(weatherSource: sharedWeatherSource, force: true) }
        }
    }

    private func applyWeatherSourceToWidgets() {
        let dashboard = PocketDashboard.shared
        dashboardLayout = dashboard.instances(layout: dashboardLayout).reduce(dashboardLayout) { layout, widget in
            guard let weather = widget.config() as? OverviewWidgetConfigWeather else { return layout }
            return dashboard.setWeather(layout: layout, id: widget.id, locationId: weather.location.id, source: sharedWeatherSource.name)
        }
    }

    /// Turns notifications on, asking iOS for permission outside demo mode. Returns whether they are on.
    func enableNotifications() async -> Bool {
        if live == nil {
            notificationsEnabled = await services.notifications.requestAuthorization()
            await PocketPlatformCoordinator.shared.refresh()
            return notificationsEnabled
        }
        return await PocketPlatformCoordinator.shared.enableNotifications()
    }

    /// Call after changing any notification, Live Activity or quiet-hours preference.
    func platformSettingsChanged() {
        Task { await PocketPlatformCoordinator.shared.refresh() }
    }
    /// Mirrors the lock for the settings screens. `lock` is the authority: it stores the setting
    /// itself (see `AppLockSetting`) and changes only when that succeeds, so a value assigned here
    /// that the lock did not accept is put back.
    var appLockEnabled: Bool {
        didSet {
            if appLockEnabled != lock.isEnabled { appLockEnabled = lock.isEnabled }
        }
    }

    var notificationsEnabled: Bool { get { platform.notificationsEnabled } set { platform.notificationsEnabled = newValue } }

    init(
        defaults: UserDefaults = .standard, backend: @MainActor () throws -> PocketBackend = PocketBackend.live,
        privateExports: PrivateExports = PrivateExports(), schoolWebCookies: SchoolWebCookies = SchoolWebCookies(),
        platformCoordinator: PocketPlatformCoordinator? = nil, usesDemoData: Bool = PocketLaunch.usesDemoData
    ) {
        self.defaults = defaults
        self.privateExports = privateExports
        self.schoolWebCookies = schoolWebCookies
        // UI tests start every run from a clean install without touching launch-argument overrides.
        PocketLaunch.seal()
        let lockSetting = AppLockSetting(defaults: defaults)
        if PocketLaunch.resetsLocalState, let domain = Bundle.main.bundleIdentifier {
            defaults.removePersistentDomain(forName: domain)
            lockSetting.set(false)
        }
        let platformCoordinator = platformCoordinator ?? .shared
        self.platformCoordinator = platformCoordinator
        pendingCleanup = defaults.string(forKey: Self.pendingCleanupKey)
        let calendarURL = PersonalCalendarStore.standardURL()
        if PocketLaunch.resetsLocalState { try? FileManager.default.removeItem(at: calendarURL) }
        personalCalendar = PersonalCalendarStore(url: calendarURL, loadImmediately: false)
        hasCompletedOnboarding = defaults.bool(forKey: Key.onboarding)
        let scope = defaults.string(forKey: Key.alertScope) ?? UUID().uuidString
        defaults.set(scope, forKey: Key.alertScope)
        alertScope = scope
        appearance = defaults.string(forKey: Key.appearance).flatMap(PocketAppearance.init) ?? .system
        pureBlack = defaults.bool(forKey: Key.pureBlack)
        session = defaults.string(forKey: Key.session).flatMap(PocketSession.init) ?? .guest
        dashboardLayout = defaults.string(forKey: Key.dashboard) ?? PocketDashboard.shared.defaultLayout()
        unreadAnnouncementIds = (defaults.stringArray(forKey: Key.unread)).map(Set.init)
            ?? PocketCampusStore.shared.defaultUnreadIds()
        localScheduleOverrides = defaults.string(forKey: Key.overrides) ?? "[]"
        weatherSource = defaults.string(forKey: Key.weatherSource) ?? "open-meteo"
        let lockEnabled = lockSetting.isEnabled
        appLockEnabled = lockEnabled
        let bookmarks = Set(defaults.stringArray(forKey: Key.bookmarks) ?? [])
        bookmarkedAnnouncementIds = bookmarks
        campusPinnedAnnouncementId = defaults.string(forKey: Key.campusPin).flatMap { CampusPinRule.kept($0, bookmarks: bookmarks) }
        let opensSchedule = defaults.bool(forKey: Key.startOnSchedule)
        startOnSchedule = opensSchedule
        scheduleDisplayMode = defaults.string(forKey: Key.scheduleDisplayMode).flatMap(ScheduleDisplayChoice.init)
        developerEnabled = defaults.bool(forKey: Key.developer)
        selectedTab = PocketLaunch.initialTab.flatMap(PocketTab.init) ?? (opensSchedule ? .schedule : .home)
        // `-demoClock 2026-11-18T10:35` pins time for previews, tests and screenshots (Debug only).
        fixedClock = PocketLaunch.demoClock.flatMap(AppModel.parseClock)
        storedClock = fixedClock ?? AppModel.systemClock()
        lock = AppLockController(
            isEnabled: lockEnabled, authenticator: PocketLaunch.authenticator(), persist: { lockSetting.set($0) }
        )
        platformCoordinator.unlockGate = AppLockRouteGate(lock: lock).pass
        platformCoordinator.isLocked = { [lock] in lock.isLocked }
        platformCoordinator.isLockEnabled = { [lock] in lock.isEnabled }
        var storageFailure: String?
        if usesDemoData {
            live = nil
        } else {
            do {
                live = LiveDataController(backend: try backend())
            } catch {
                // Not a reason to show the demo as if it were the student's data without a word.
                live = nil
                storageFailure = "無法開啟 App 的儲存空間，目前只能顯示示範資料。請重新啟動 App；若仍發生，請確認裝置儲存空間。"
            }
        }
        platformCoordinator.authorizationPrivacyRestricted = { [weak self] in
            guard let self else { return false }
            return self.hasPendingCleanup || self.isMixedDemo
        }
        platformCoordinator.updateSurfacePrivacy(restricted: lock.isEnabled)
        lock.invalidatePrivateWork = { [weak self] in
            self?.privateDataGeneration &+= 1
            self?.settingsRestore?.cancel()
        }
        syncSource()
        if defaults.string(forKey: Key.dashboard) == nil { dashboardLayout = PocketDashboard.shared.defaultLayout() }
        syncWidgetLayout()
        if usesLiveData { unreadAnnouncementIds = [] }
        if let live {
            live.privacyGeneration = { [weak self] in
                guard let self, self.usesLiveData, !self.lock.isLocked, !self.hasPendingCleanup else { return nil }
                return self.privateDataGeneration
            }
            live.onSessionExpired = { [weak self] in self?.startExpirationCleanup() }
            live.scheduleChoice = .init(
                yearValue: defaults.string(forKey: Key.scheduleYear) ?? "", classValue: defaults.string(forKey: Key.scheduleClass) ?? ""
            )
            platformCoordinator.data = LivePlatformData(live: live) { [weak self] in self?.usesLiveData ?? false }
        } else if storageFailure == nil {
            platformCoordinator.data = DemoPlatformData()
        }
        // With storage unavailable the widget and reminders keep what they have; no demo lessons.
        accountError = storageFailure
    }

    func prepareUnlockedData() async {
        guard !lock.isLocked, !cleanupInProgress else { return }
        let generation = lock.generation
        if hasPendingCleanup, !(await retryPendingCleanup()) { return }
        guard !lock.isLocked, lock.generation == generation, !Task.isCancelled else { return }
        if !personalCalendarLoaded {
            personalCalendar.reload()
            personalCalendarLoaded = !personalCalendar.readFailed
            if personalCalendarLoaded { migrateLegacyCountdowns() }
            if PocketLaunch.demoPersonalEvents || PocketLaunch.demoHomeReadFailures { prepareDemoEvents() }
        }
        await refreshLiveData()
    }

    private func prepareDemoEvents() {
        if personalCalendar.events.isEmpty { seedDemoPersonalEvents() }
        if PocketLaunch.demoHomeReadFailures, let id = personalCalendar.events.first?.id {
            let dashboard = PocketDashboard.shared
            if !dashboard.hasCountdown(layout: dashboardLayout, eventId: id) {
                dashboardLayout = dashboard.addPersonalCountdown(layout: dashboardLayout, eventId: id)
            }
        }
    }

    func finishStartup() {
        guard !didFinishStartup else { return }
        PocketTip.configure()
        usage.record(.appOpen)
        usage.record(UsageMetric(tab: selectedTab))
        didFinishStartup = true
    }

    var sharedWeatherSource: WeatherSource { weatherSource == "cwa" ? .cwa : .openMeteo }

    /// Launch and every return to the foreground: restore the session once, then refresh.
    func refreshLiveData(force: Bool = false) async {
        // Nothing is fetched for the school account while the demo is showing.
        guard usesLiveData, let live, !lock.isLocked, !hasPendingCleanup else { return }
        if restored {
            await live.refreshPrivate(force: force)
        } else {
            await live.restoreOnce()
            // Not yet readable (device locked, storage error): the next refresh restores again.
            restored = live.restoreSettled
        }
        live.syncBookmarks(bookmarkedAnnouncementIds)
        await live.refreshPublic(weatherSource: sharedWeatherSource, force: force)
        await syncUnread()
    }

    /// Retry for public widgets (weather, YouBike); the school session is left untouched.
    func refreshPublicData() async {
        guard usesLiveData, let live else { return }
        await live.refreshPublic(weatherSource: sharedWeatherSource, force: true)
        // The public refresh also reloads announcements, so their unread state follows.
        await syncUnread()
    }

    /// In live mode the read state lives in the shared announcement repository, which also registers
    /// every announcement page as it is loaded; demo mode keeps its local set.
    func syncUnread() async {
        guard usesLiveData, let live else { return }
        if let ids = try? await live.backend.call({ try await $0.unreadAnnouncementIds(token: $1) }) {
            syncingUnread = true
            unreadAnnouncementIds = Set(ids)
            syncingUnread = false
        }
    }

    /// Completes a login from the school web view. Returns the message to show on failure.
    func signIn(studentNo: String, cookies: [HTTPCookie]) async -> String? {
        guard let live else { return "示範模式無法登入校務系統" }
        guard !lock.isLocked, !cleanupInProgress else { return "請先解鎖並完成資料清理。" }
        let generation = lock.generation
        do {
            await cancelSettingsRestore()
            if hasPendingCleanup, !(await retryPendingCleanup()) {
                return "資料清理未完成，請再試一次。"
            }
            if isMixedDemo { try await clearSession() }
            let reauthenticating = live.session?.studentNo == studentNo
            if reauthenticating {
                try await clearReauthenticationProjections()
            } else if live.session != nil {
                try await clearSession()
            }
            guard !lock.isLocked, lock.generation == generation else { return "請先解鎖 App。" }
            if !reauthenticating { forgetScheduleChoice() }
            try await live.login(studentNo: studentNo, cookies: SchoolWebPolicy.schoolCookies(from: cookies))
            guard let authorization = live.session?.authorizationId else { return "登入已取消" }
            guard !lock.isLocked, lock.generation == generation else {
                try await clearSession()
                return "登入已取消"
            }
            do { try schoolWebCookies.save(cookies, authorization: authorization) }
            catch {
                try await clearSession()
                return "無法安全儲存校務登入資料，請重新登入。"
            }
            session = .guest
            hasCompletedOnboarding = true
            return nil
        } catch {
            return error.message
        }
    }

    var profile: PocketProfile { dataSource.profile() }

    /// The photo on the personal page. A school account's is in its private store and goes with
    /// logout and delete-all; the demo's stays in memory, so neither ever shows the other's.
    var profilePhoto: Data? {
        if session == .demo { return demoProfilePhoto }
        return usesLiveData ? live?.profilePhoto : nil
    }

    private var demoProfilePhoto: Data?

    func setProfilePhoto(_ photo: Data?) async throws(PocketError) {
        if session == .demo {
            demoProfilePhoto = photo
        } else if usesLiveData, let live {
            try await live.setProfilePhoto(photo)
        }
    }

    /// Clears the chosen caches on this device and stays signed in.
    func clearLocalData(_ areas: [LocalDataArea]) async throws(PocketError) {
        guard !areas.isEmpty else { return }
        if let live {
            try await live.clearLocalData(areas)
        } else if let backend = transferBackend {
            try await backend.call { try await $0.clearLocalData(areas: areas, token: $1) }
        } else {
            throw PocketError(kind: .storage, message: "無法存取資料儲存空間")
        }
    }
    var isSignedIn: Bool { !hasPendingCleanup && (session == .demo || live?.session != nil) }
    @ObservationIgnored private var restored = false
    /// True while delete-all puts the preferences back; their side effects stay off.
    @ObservationIgnored private var resettingPreferences = false

    func refreshClock() {
        let next = fixedClock ?? AppModel.systemClock()
        if next != storedClock { storedClock = next }
        loadNextWeekIfDue()
    }

    /// Android #288: an app left open past the week's last class day loads next week at Taipei
    /// 00:00, once per week; an unpublished next week keeps the current one.
    private func loadNextWeekIfDue() {
        // The school session is not used behind App Lock; RootView runs this again after unlock.
        guard !lock.isLocked, let live = account, let week = PocketSchedules.shared.weekAwaitingNext(clock: storedClock),
              week != nextWeekRequestedFor else { return }
        nextWeekRequestedFor = week
        let choice = live.scheduleChoice
        Task { await live.loadSchedule(classValue: choice.classValue, yearValue: choice.yearValue) }
    }

    func isPersonalCountdown(_ id: String) -> Bool {
        PocketDashboard.shared.instances(layout: dashboardDraft ?? dashboardLayout)
            .first(where: { $0.id == id })?.config() is OverviewWidgetConfigPersonalEvent
    }

    private struct WidgetInputs: Equatable {
        let layout: String
        let columns: Int
        let clock: PocketClock
        let session: PocketSession
        let signedIn: Bool
        let revision: Int?
        let unread: Set<String>
        let bookmarks: Set<String>
        let events: [PersonalCalendarEvent]
    }

    @ObservationIgnored private var widgetCache: (WidgetInputs, [PocketWidget])?

    func widgets(columns: Int, layout: String? = nil) -> [PocketWidget] {
        let inputs = WidgetInputs(
            layout: layout ?? dashboardDraft ?? dashboardLayout, columns: columns, clock: clock,
            session: session, signedIn: isSignedIn, revision: live?.revision, unread: unreadAnnouncementIds,
            bookmarks: bookmarkedAnnouncementIds, events: personalCalendar.events
        )
        if layout == nil, let (cached, widgets) = widgetCache, cached == inputs { return widgets }
        PocketDashboard.shared.setPersonalEvents(events: inputs.events.map(\.shared))
        let widgets = PocketDashboard.shared.widgets(
            layout: inputs.layout, columns: Int32(columns), clock: inputs.clock, signedIn: inputs.signedIn,
            unreadIds: inputs.unread, bookmarkedIds: inputs.bookmarks
        )
        if layout == nil { widgetCache = (inputs, widgets) }
        return widgets
    }

    /// The current time on the school's clock.
    var now: Date {
        SchoolCalendar.date(year: Int(clock.year), month: Int(clock.month), day: Int(clock.day), minute: Int(clock.minuteOfDay))
    }

    /// School and personal events.
    var calendarItems: [CalendarItem] {
        PocketCampusStore.shared.calendarEntries(clock: clock).compactMap(CalendarItem.init(school:))
            + personalCalendar.events.compactMap(CalendarItem.init(personal:))
    }

    var isCalendarLoading: Bool { usesLiveData && live?.calendarPending == true }

    /// Android's countdown migration: each legacy custom countdown becomes a personal event, and the
    /// widget then counts down to it. A countdown whose event cannot be saved keeps its configuration.
    private func migrateLegacyCountdowns() {
        let dashboard = PocketDashboard.shared
        let legacy = dashboard.legacyCountdowns(layout: dashboardLayout)
        guard !legacy.isEmpty else { return }
        let events = legacy.map { PersonalCalendarEvent(shared: $0.event) }
        do { try personalCalendar.importLegacyCountdowns(events) } catch { return }
        // Also when the event was deleted after an earlier import, as Android repoints the widget.
        let migrated = dashboard.migrateCountdowns(layout: dashboardLayout, eventIds: events.map(\.id))
        if migrated != dashboardLayout { dashboardLayout = migrated }
    }

    private func seedDemoPersonalEvents() {
        let today = SchoolCalendar.date(year: Int(storedClock.year), month: Int(storedClock.month), day: Int(storedClock.day))
        func day(_ offset: Int) -> String { SchoolCalendar.key(SchoolCalendar.adding(days: offset, to: today)) }
        func millis(_ offset: Int, _ hour: Int, _ minute: Int = 0) -> Int64 {
            Int64(SchoolCalendar.adding(days: offset, to: today).addingTimeInterval(TimeInterval(hour * 3600 + minute * 60))
                .timeIntervalSince1970 * 1000)
        }
        let events = [
            PersonalCalendarEvent(id: "8d0f7a52-3c1e-4b8e-9a51-0b2f6c1d9e01", title: "社團成果發表彩排",
                                  time: .timed(startMillis: millis(1, 16), endMillis: millis(1, 18)), location: "活動中心"),
            PersonalCalendarEvent(id: "8d0f7a52-3c1e-4b8e-9a51-0b2f6c1d9e02", title: "英文檢定報名截止",
                                  time: .allDay(startDate: day(4), endDateExclusive: day(5)), note: "記得帶照片"),
            PersonalCalendarEvent(id: "8d0f7a52-3c1e-4b8e-9a51-0b2f6c1d9e03", title: "家族旅行",
                                  time: .allDay(startDate: day(9), endDateExclusive: day(12)), location: "花蓮"),
        ]
        for event in events { try? personalCalendar.save(event, isNew: true) }
    }

    func editDashboard(_ change: (PocketDashboard, String) -> String) {
        if let draft = dashboardDraft {
            let next = change(PocketDashboard.shared, draft)
            guard next != draft else { return }
            draftHistory.append(draft)
            dashboardDraft = next
        } else {
            dashboardLayout = change(PocketDashboard.shared, dashboardLayout)
        }
    }

    /// Back to the default arrangement; inside the editor this only changes the draft, so it can be undone.
    func resetDashboard() {
        editDashboard { dashboard, _ in dashboard.defaultLayout() }
    }

    func path(for tab: PocketTab) -> Binding<[PocketRoute]> {
        Binding(
            get: { self.paths[tab] ?? [] },
            set: { self.paths[tab] = $0 }
        )
    }

    func announcementNavigation(for tab: PocketTab) -> AnnouncementNavigation {
        announcementNavigationByTab[tab, default: AnnouncementNavigation()]
    }

    func selectAnnouncement(_ id: String?, in tab: PocketTab) {
        let path = paths[tab, default: []]
        guard path.last == .announcements else { return }
        let nextPath = announcementNavigationByTab[tab, default: AnnouncementNavigation()].select(id, in: path)
        if nextPath != path { paths[tab] = nextPath }
    }

    func resizeAnnouncements(showsSplit: Bool, visibleRoute: PocketRoute, in tab: PocketTab) {
        let path = paths[tab, default: []]
        guard path.last == visibleRoute else { return }
        let nextPath = announcementNavigationByTab[tab, default: AnnouncementNavigation()].resize(showsSplit: showsSplit, in: path)
        if nextPath != path { paths[tab] = nextPath }
    }

    /// Selecting the active tab again returns its own stack to the root.
    func select(_ tab: PocketTab) {
        if tab == selectedTab {
            if tab == .home { homeReselection += 1 }
            if tab == .grades, paths[tab, default: []].isEmpty {
                gradesRootReselection += 1
            }
            if tab == .schedule, paths[tab]?.isEmpty != false { scheduleReselection += 1 }
            paths[tab] = []
        } else {
            selectedTab = tab
            usage.record(UsageMetric(tab: tab))
        }
        reopenDashboardEditorIfNeeded()
    }

    /// The home editor, presented from the root so it does not depend on which tab is on screen.
    var showingDashboardEditor = false

    /// An unsaved home draft outlives a deep link, as Android keeps Overview editing across a
    /// notification; the editor comes back with it whenever 首頁 is selected.
    func reopenDashboardEditorIfNeeded() {
        if selectedTab == .home, dashboardHasChanges, !showingDashboardEditor { showingDashboardEditor = true }
    }

    /// An alert opens its tab at the root: 成績 on the newest exam, 課表 on the changed week.
    /// Set by a grade alert until 成績 takes it once, so a 成績 page created afterwards still sees it.
    private(set) var gradesFocus = false

    func takeGradesFocus() -> Bool {
        defer { gradesFocus = false }
        return gradesFocus
    }
    /// The exam a grade notification or `clhspocket://grades/<exam>` opens, taken with the focus.
    private(set) var gradesFocusExam: String?

    func focusGrades(on exam: String?) {
        gradesFocusExam = exam
        gradesFocus = true
    }

    func takeGradesFocusExam() -> String? {
        defer { gradesFocusExam = nil }
        return gradesFocusExam
    }
    /// 新增個人行程 from a Quick Action, Siri or ⌘N, until 行事曆 presents its editor once.
    private(set) var personalEventRequest: PersonalEventPrefill?

    func requestPersonalEvent(_ prefill: PersonalEventPrefill = PersonalEventPrefill()) {
        personalEventRequest = prefill
    }

    func takePersonalEventRequest() -> PersonalEventPrefill? {
        defer { personalEventRequest = nil }
        return personalEventRequest
    }

    /// The personal-event editor whose draft has unsaved changes, if one is open.
    var unsavedEditor: UUID?
    /// A link that arrived while that editor was open, held until 捨棄這些變更 is answered.
    var heldLink: PocketDeepLink?
    /// Random, renewed on sign-out and 刪除所有資料: hidden home alerts kept for state restoration
    /// are keyed by it, so they never outlive the account and never store who the student is.
    private(set) var alertScope = ""

    private func renewAlertScope(persist: Bool) {
        alertScope = UUID().uuidString
        if persist { defaults.set(alertScope, forKey: Key.alertScope) } else { defaults.removeObject(forKey: Key.alertScope) }
    }
    /// ISO date of the week 課表 should show, until 課表 takes it once.
    private(set) var scheduleFocus: String?

    func takeScheduleFocus() -> String? {
        defer { scheduleFocus = nil }
        return scheduleFocus
    }

    func openAlert(_ alert: PocketAlertRow) {
        let grades = alert.destination == PocketAlertRow.companion.GRADES
        let tab: PocketTab = grades ? .grades : .schedule
        paths[tab] = []
        if grades { gradesFocus = true } else { scheduleFocus = alert.date }
        if tab != selectedTab { select(tab) }
    }

    /// Presents the login sheet from any guest gate.
    var showingLogin = false
    var loginActionTitle: String { live != nil ? "登入校務帳號" : "使用示範帳號" }

    func requestLogin() {
        if live != nil { showingLogin = true } else { enterDemo() }
    }

    func enterDemo() {
        if live == nil {
            session = .demo
            hasCompletedOnboarding = true
        } else if isMixedDemo {
            guard !cleanupInProgress, !hasPendingCleanup, !lock.isLocked else { return }
            hasCompletedOnboarding = true
        } else {
            Task { await enterMixedDemo() }
        }
    }

    private var isMixedDemo: Bool { session == .demo && live != nil }

    func enterMixedDemo() async {
        guard !cleanupInProgress, !hasPendingCleanup, !lock.isLocked, !isMixedDemo else { return }
        let generation = lock.generation
        markCleanupPending("demo")
        do {
            try await clearSession()
            guard !hasPendingCleanup, !lock.isLocked, lock.generation == generation else { return }
            platformCoordinator.updateSurfacePrivacy(restricted: true)
            session = .demo
            hasCompletedOnboarding = true
        } catch { }
    }

    func continueAsGuest() {
        if session == .demo {
            Task {
                do {
                    try await clearSession()
                    hasCompletedOnboarding = true
                } catch { }
            }
            return
        }
        session = .guest
        hasCompletedOnboarding = true
    }

    /// Returns nil on success, otherwise the message to show under the form.
    func signIn(account: String, password: String) async -> String? {
        let failure = await services.account.signIn(account: account, password: password)
        if failure == nil { session = .demo }
        return failure
    }

    func signOut() {
        Task { try? await clearSession() }
    }

    private func markCleanupPending(_ kind: String) {
        privateDataGeneration &+= 1
        pendingCleanup = kind
        platformCoordinator.updateSurfacePrivacy(restricted: true)
    }

    private func startExpirationCleanup() -> Task<Void, Never> {
        if pendingCleanup != "deleteAll" {
            markCleanupPending("logout")
        }
        return Task {
            try? await clearSession()
        }
    }

    /// Signs out like 登出 and waits for the account cleanup, so a failure reaches the caller too.
    func clearSession() async throws(PocketError) {
        guard !cleanupInProgress else { throw PocketError(kind: .cleanupIncomplete, message: "正在清理資料") }
        if pendingCleanup == "deleteAll" {
            guard await deleteAllData() else {
                throw PocketError(kind: .cleanupIncomplete, message: accountError ?? "資料清理未完成")
            }
            return
        }
        let pending = pendingCleanup
        let wasDemo = session == .demo
        let keepSchoolAccount = pending == "demo" || (isMixedDemo && pending != "logout")
        let cleanupKind = keepSchoolAccount ? "demo" : "logout"
        cleanupInProgress = true
        defer { cleanupInProgress = false }
        markCleanupPending(cleanupKind)
        // Leaving the demo keeps the school account's timetable choice; the demo's own choice
        // goes with the session change.
        if !wasDemo, !keepSchoolAccount { forgetScheduleChoice() }
        demoProfilePhoto = nil
        session = .guest
        paths = [:]
        renewAlertScope(persist: true)
        await cancelSettingsRestore()
        async let platformCleanup: String? = cleanupFailure("小工具與通知") {
            try await self.platformCoordinator.endSessionAndClear(deleteAll: false)
        }
        async let exportsCleanup: String? = cleanupFailure("匯出檔案") { try await self.privateExports.clear() }
        var failures: [String] = []
        if !keepSchoolAccount, let live, let failure = await cleanupFailure("校務帳號與快取", { try await live.logout() }) {
            failures.append(failure)
        }
        failures += await [platformCleanup, exportsCleanup].compactMap { $0 }
        if !keepSchoolAccount, let failure = await cleanupFailure("校務網頁登入資料", { try self.schoolWebCookies.clear() }) {
            failures.append(failure)
        }
        guard failures.isEmpty else {
            let failure = PocketError(kind: .cleanupIncomplete, message: failures.joined(separator: "、"))
            accountError = Self.cleanupMessage(failure)
            throw failure
        }
        if pendingCleanup == cleanupKind {
            pendingCleanup = nil
            platformCoordinator.updateSurfacePrivacy(restricted: lock.isEnabled)
        } else if hasPendingCleanup {
            cleanupInProgress = false
            try await clearSession()
        }
    }

    private func cleanupFailure(_ area: String, _ operation: @MainActor () async throws -> Void) async -> String? {
        do { try await operation(); return nil }
        catch {
            DataCleanupDiagnostics.record(area, error)
            return "未能清除\(area)"
        }
    }

    private func clearReauthenticationProjections() async throws(PocketError) {
        guard !cleanupInProgress else { throw PocketError(kind: .cleanupIncomplete, message: "正在清理資料") }
        cleanupInProgress = true
        defer { cleanupInProgress = false }
        markCleanupPending("reauth")
        async let platformFailure = cleanupFailure("小工具與通知") {
            try await self.platformCoordinator.endSessionAndClear(deleteAll: false)
        }
        async let exportsFailure = cleanupFailure("匯出檔案") { try await self.privateExports.clear() }
        let webFailure = await cleanupFailure("校務網頁登入資料") {
            if let live = self.live { try await live.clearLocalData([.webData]) }
        }
        let cookieFailure = await cleanupFailure("校務網頁 Cookie") { try self.schoolWebCookies.clear() }
        let failures = await [platformFailure, exportsFailure, webFailure, cookieFailure].compactMap { $0 }
        guard failures.isEmpty else {
            let error = PocketError(kind: .cleanupIncomplete, message: "未能清除：" + failures.joined(separator: "、"))
            accountError = Self.cleanupMessage(error)
            throw error
        }
        guard pendingCleanup == "reauth" else {
            cleanupInProgress = false
            try await clearSession()
            throw PocketError(kind: .cancelled, message: "登入已取消")
        }
        pendingCleanup = nil
        accountError = nil
        platformCoordinator.updateSurfacePrivacy(restricted: lock.isEnabled || lock.isLocked)
    }

    private func retryPendingCleanup() async -> Bool {
        switch pendingCleanup {
        case "deleteAll": return await deleteAllData()
        case "logout", "demo":
            do { try await clearSession(); return true } catch { return false }
        case "reauth":
            do { try await clearReauthenticationProjections(); return true } catch { return false }
        default: return true
        }
    }

    private static func cleanupMessage(_ error: PocketError) -> String {
        error.kind == .cleanupIncomplete ? "\(error.message)。請再試一次，完成前無法重新登入。" : error.message
    }

    /// The class the timetable screen shows: empty for the student's own timetable. Kept across
    /// launches; signing out or switching account returns to the student's own.
    /// The demo keeps its choice in memory, so it never replaces the school account's.
    var scheduleClass: String {
        get {
            access(keyPath: \.scheduleClass)
            if session == .demo { return demoScheduleClass }
            return usesLiveData && live?.session != nil ? defaults.string(forKey: Key.scheduleClass) ?? "" : ""
        }
        set {
            withMutation(keyPath: \.scheduleClass) {
                if session == .demo {
                    demoScheduleClass = newValue
                } else {
                    defaults.set(newValue, forKey: Key.scheduleClass)
                    live?.scheduleChoice.classValue = newValue
                }
            }
        }
    }

    /// The term the timetable screen shows, a school year option such as `115_1`; empty for the
    /// newest term. Kept and cleared together with `scheduleClass`.
    var scheduleYear: String {
        get {
            access(keyPath: \.scheduleYear)
            if session == .demo { return demoScheduleYear }
            return usesLiveData && live?.session != nil ? defaults.string(forKey: Key.scheduleYear) ?? "" : ""
        }
        set {
            withMutation(keyPath: \.scheduleYear) {
                if session == .demo {
                    demoScheduleYear = newValue
                } else {
                    defaults.set(newValue, forKey: Key.scheduleYear)
                    live?.scheduleChoice.yearValue = newValue
                }
            }
        }
    }

    /// Whether the signed-in student still has to choose a term and class, as Android asks before
    /// the first timetable. The demo shows its sample timetable straight away.
    var needsScheduleChoice: Bool {
        access(keyPath: \.scheduleYear)
        return session != .demo && usesLiveData && live?.session != nil && defaults.string(forKey: Key.scheduleYear) == nil
    }

    /// Stores the student's choice. A different term or class drops the timetables loaded for
    /// the previous one, so its lessons never show under the new title.
    func chooseSchedule(yearValue: String, classValue: String) {
        let changed = yearValue != scheduleYear || classValue != scheduleClass
        if changed, session != .demo, usesLiveData { PocketLive.shared.clearSchedules() }
        scheduleYear = yearValue
        scheduleClass = classValue
    }

    private func forgetScheduleChoice() {
        defaults.removeObject(forKey: Key.scheduleClass)
        defaults.removeObject(forKey: Key.scheduleYear)
        live?.scheduleChoice = .init()
    }

    @ObservationIgnored private var demoScheduleClass = ""
    @ObservationIgnored private var demoScheduleYear = ""

    /// Deletes a settings file that can no longer be read (「設定檔已損壞，請重設設定後再試一次」),
    /// so settings and backups work again with the defaults.
    func resetDamagedSettings() async throws(PocketError) {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        try await backend.call { try await $0.resetSettings(token: $1) }
    }

    /// The shared core that reads and writes backups. Demo mode has no live controller but still
    /// uses the same protected settings file, so a backup is Android-compatible in both modes.
    @ObservationIgnored private lazy var transferBackend: PocketBackend? = live?.backend ?? (try? PocketBackend.live())

    func hasCwaKey() async -> Bool {
        guard let backend = transferBackend else { return false }
        return (try? await backend.call { try await $0.hasCwaKey(token: $1) })?.boolValue ?? false
    }

    /// Checks the key against the live API; only a valid key is stored, then weather reloads.
    func saveCwaKey(_ key: String) async throws(PocketError) -> CwaKeyValidation {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        let result = try await backend.call { try await $0.saveCwaKey(rawKey: key, token: $1) }
        if result == .valid, weatherSource == "cwa" { applyWeatherSourceToWidgets() }
        if result == .valid, let live { await live.refreshPublic(weatherSource: sharedWeatherSource, force: true) }
        return result
    }

    func clearCwaKey() async throws(PocketError) {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        try await backend.call { try await $0.clearCwaKey(token: $1) }
    }

    /// Copies this device's preferences into the shared settings, keeping fields iOS has no screen for.
    private func storeSharedSettings(_ backend: PocketBackend) async throws(PocketError) {
        let stored = try await backend.call { try await $0.loadSettings(token: $1) }
        let theme: ThemeMode = switch appearance {
        case .system: .system
        case .light: .light
        case .dark: .dark
        }
        let next = stored.doCopy(
            themeMode: theme, dynamicColor: stored.dynamicColor, amoledBlack: pureBlack,
            notificationsEnabled: notificationsEnabled, preferExactCourseAlarms: stored.preferExactCourseAlarms,
            developerEnabled: developerEnabled, appLockEnabled: appLockEnabled, weatherSource: sharedWeatherSource,
            startOnSchedule: startOnSchedule, scheduleDisplayMode: scheduleDisplayMode?.shared ?? stored.scheduleDisplayMode,
            profileAvatarShapeIndex: stored.profileAvatarShapeIndex, hasCompletedOnboarding: hasCompletedOnboarding,
            backgroundPauseEnabled: pauseEnabled, backgroundPauseStartMinute: Int32(pauseStart),
            backgroundPauseEndMinute: Int32(pauseEnd), overview: PocketDashboard.shared.instances(layout: dashboardLayout),
            overviewLegacyOrder: false, announcementReminderEnabled: notifyAnnouncements,
            announcementIntervalMinutes: Int32(platform.announcementIntervalMinutes), announcementUnitIds: Set(platform.announcementUnitIds),
            remindBeforeClass: notifyLessons
        )
        try await backend.call { try await $0.saveSettings(settings: next, token: $1) }
    }

    /// A backup in the JSON format shared with Android. Credentials and school data are never included.
    func exportSettings() async throws(PocketError) -> String {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        try await storeSharedSettings(backend)
        let session = usesLiveData ? live?.session : nil
        return try await backend.call { try await $0.exportSettingsJson(session: session, token: $1) }
    }

    /// Validates and applies a backup. The app lock and notification permission are never turned on by an import.
    /// Validates a backup without applying it, for the import confirmation.
    func inspectSettings(_ text: String) async throws(PocketError) -> SettingsBackupDocument {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        return try await backend.call { try await $0.inspectSettingsJson(text: text, token: $1) }
    }

    /// Custom subject names can only be restored into a signed-in school account.
    var canImportSubjects: Bool { usesLiveData && live?.session != nil }

    struct SettingsRestoreAuthority: Equatable {
        let generation: UInt64
        let authorization: String?
        let session: PocketSession
    }

    var settingsRestoreAuthority: SettingsRestoreAuthority? {
        guard !lock.isLocked, !hasPendingCleanup else { return nil }
        return SettingsRestoreAuthority(generation: lock.generation, authorization: account?.session?.authorizationId, session: session)
    }

    private func cancelSettingsRestore() async {
        settingsRestore?.cancel()
        _ = await settingsRestore?.result
    }

    func importSettings(_ text: String, includeSubjects: Bool, authority: SettingsRestoreAuthority?) async throws(PocketError) {
        guard let backend = transferBackend else { throw PocketError(kind: .storage, message: "無法存取設定儲存空間") }
        let session = usesLiveData ? live?.session : nil
        func validateAuthority() throws(PocketError) {
            guard let authority, settingsRestoreAuthority == authority, !Task.isCancelled else {
                throw PocketError(kind: .cancelled, message: "帳號或鎖定狀態已變更，請重新確認還原。")
            }
        }
        try validateAuthority()
        let document = try await backend.call { try await $0.inspectSettingsJson(text: text, token: $1) }
        try validateAuthority()
        // A guest backup has no subject list; restoring it into an account keeps the account's names.
        let subjects = includeSubjects && session != nil && document.subjects != nil
        guard settingsRestore == nil else { throw PocketError(kind: .cancelled, message: "正在還原設定") }
        let restore = Task {
            try validateAuthority()
            let restored = try await backend.call {
                try await $0.restoreSettingsJson(text: text, includeSubjects: subjects, session: session, token: $1)
            }
            // A successful shared commit is final. Mirror the device preferences before any
            // cancellable reload; logout also waits for this task before touching either store.
            applyRestoredSettings(restored)
            if subjects { await account?.reloadSubjectOverrides() }
        }
        settingsRestore = restore
        defer { settingsRestore = nil }
        do { try await restore.value } catch { throw PocketError(error) }
    }

    private func applyRestoredSettings(_ restored: PocketSettings) {
        appearance = switch restored.themeMode {
        case .light: .light
        case .dark: .dark
        default: .system
        }
        pureBlack = restored.amoledBlack
        // The source first: choosing it rewrites the current widgets, the backup's layout then replaces them.
        weatherSource = restored.weatherSource == .cwa ? "cwa" : "open-meteo"
        dashboardLayout = PocketDashboard.shared.layout(instances: restored.overview)
        dropDashboardEdit()
        migrateLegacyCountdowns()
        pauseStart = Int(restored.backgroundPauseStartMinute)
        pauseEnd = Int(restored.backgroundPauseEndMinute)
        pauseEnabled = restored.backgroundPauseEnabled
        startOnSchedule = restored.startOnSchedule
        // A backup made before choosing holds the default 整週; keep the AX-size day default then.
        let restoredMode = ScheduleDisplayChoice(restored.scheduleDisplayMode)
        if restoredMode == .day || scheduleDisplayMode != nil { scheduleDisplayMode = restoredMode }
        developerEnabled = restored.developerEnabled
        notifyAnnouncements = restored.announcementReminderEnabled
        platform.announcementUnitIds = restored.announcementUnitIds.sorted()
        platform.announcementIntervalMinutes = Int(restored.announcementIntervalMinutes)
        notifyLessons = restored.remindBeforeClass
        if !restored.notificationsEnabled { notificationsEnabled = false }
        platformSettingsChanged()
    }

    #if DEBUG
    private(set) var deleteAllDiagnostics = ""
    #endif

    private(set) var isDeletingFromSettings = false
    var deleteAllFeedback: DeleteAllFeedback?
    var presentsAccountError: Bool { accountError != nil && !isDeletingFromSettings }

    func deleteAllDataFromSettings() async {
        guard !isDeletingFromSettings else { return }
        isDeletingFromSettings = true
        let succeeded = await deleteAllData()
        deleteAllFeedback = DeleteAllFeedback(succeeded: succeeded, detail: succeeded ? nil : accountError)
        accountError = nil
        showingPersonal = false
        isDeletingFromSettings = false
    }

    /// Signs out and restores every device-local preference to its default.
    /// Returns false when part of the stored data could not be removed; the failure is also
    /// surfaced through `accountError`. Preferences and scheduled alerts are reset either way.
    @discardableResult
    func deleteAllData() async -> Bool {
        guard !cleanupInProgress else {
            #if DEBUG
            updateDeleteAllDiagnostics("blocked: cleanup in progress")
            #endif
            return false
        }
        cleanupInProgress = true
        defer { cleanupInProgress = false }
        #if DEBUG
        updateDeleteAllDiagnostics("in progress")
        let diagnostics = DataCleanupDiagnostics()
        let succeeded = await DataCleanupDiagnostics.$current.withValue(diagnostics) { await performDeleteAllData() }
        updateDeleteAllDiagnostics(([succeeded ? "succeeded" : "failed"] + diagnostics.failures).joined(separator: "; "))
        return succeeded
        #else
        return await performDeleteAllData()
        #endif
    }

    #if DEBUG
    private func updateDeleteAllDiagnostics(_ status: String) {
        guard PocketLaunch.showsDeleteAllDiagnostics else { return }
        deleteAllDiagnostics = status
        Logger(subsystem: "com.clhs.pocket.ios", category: "DataCleanup").notice("Delete all: \(status, privacy: .public)")
    }
    #endif

    private func performDeleteAllData() async -> Bool {
        markCleanupPending("deleteAll")
        await cancelSettingsRestore()
        async let platformCleanup: String? = cleanupFailure("小工具、通知與搜尋索引") {
            PlatformSettings.shared.reset()
            try await self.platformCoordinator.endSessionAndClear()
        }
        async let exportsCleanup: String? = cleanupFailure("匯出檔案") {
            try await self.privateExports.clear()
        }
        var succeeded = true
        do {
            if let live {
                try await live.deleteAllData()
            } else if let backend = transferBackend {
                try await backend.deleteAllData()
            } else {
                // No storage could be opened, so nothing stored was removed.
                throw PocketError(kind: .storage, message: "無法存取設定儲存空間")
            }
        } catch {
            let failure = PocketError(error)
            DataCleanupDiagnostics.record("Backend \(failure.kind) [\(failure.cleanupFailures.sorted().joined(separator: ", "))]", error)
            accountError = Self.cleanupMessage(failure)
            succeeded = false
        }
        do {
            try personalCalendar.clear()
        } catch {
            DataCleanupDiagnostics.record("個人行程", error)
            accountError = [accountError, "無法刪除個人行程，請再試一次。"].compactMap { $0 }.joined(separator: "\n")
            succeeded = false
        }
        // Returning the preferences to their defaults must not write anything back: no read-state
        // file, no refetched public data, no republished widget.
        resettingPreferences = true
        session = .guest
        demoProfilePhoto = nil
        syncingUnread = true
        paths = [:]
        appearance = .system
        pureBlack = false
        dashboardLayout = PocketDashboard.shared.defaultLayout()
        dropDashboardEdit()
        localScheduleOverrides = "[]"
        forgetScheduleChoice()
        // The demo's unread markers belong to the demo's own announcements only.
        unreadAnnouncementIds = live == nil ? PocketCampusStore.shared.defaultUnreadIds() : []
        bookmarkedAnnouncementIds = []
        campusPinnedAnnouncementId = nil
        weatherSource = "open-meteo"
        startOnSchedule = false
        scheduleDisplayMode = nil
        developerEnabled = false
        usage.clear()
        renewAlertScope(persist: false)
        syncingUnread = false
        resettingPreferences = false
        // Pending reminders, the widget snapshot and Live Activities go with the data, and the
        // notification preferences return to off so a later sign-in schedules nothing by itself.
        let platformFailures = await [platformCleanup, exportsCleanup].compactMap { $0 }
        let cookieFailure = await cleanupFailure("校務網頁登入資料") { try self.schoolWebCookies.clear() }
        let systemCacheFailure = await cleanupFailure("系統快取") { try LocalDataCategory.clearSystemCaches() }
        let remainingFailures = platformFailures + [cookieFailure, systemCacheFailure].compactMap { $0 }
        if !remainingFailures.isEmpty {
            accountError = ([accountError].compactMap { $0 } + remainingFailures).joined(separator: "。")
            succeeded = false
        }
        if succeeded {
            pendingCleanup = nil
            platformCoordinator.updateSurfacePrivacy(restricted: lock.isEnabled)
        }
        return succeeded
    }

    func replayOnboarding() {
        showingPersonal = false
        paths = [:]
        selectedTab = .home
        hasCompletedOnboarding = false
    }

    private static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Taipei") ?? .current
        return calendar
    }

    private static func systemClock() -> PocketClock {
        clock(from: Date())
    }

    private static func clock(from date: Date) -> PocketClock {
        let parts = calendar.dateComponents([.year, .month, .day, .weekday, .hour, .minute], from: date)
        let weekday = parts.weekday ?? 1
        return PocketClock(
            year: Int32(parts.year ?? 2026),
            month: Int32(parts.month ?? 1),
            day: Int32(parts.day ?? 1),
            dayOfWeek: Int32(weekday == 1 ? 7 : weekday - 1),
            minuteOfDay: Int32((parts.hour ?? 0) * 60 + (parts.minute ?? 0))
        )
    }

    private static func parseClock(_ text: String) -> PocketClock? {
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm"
        return formatter.date(from: text).map(clock(from:))
    }
}

extension PocketAnnouncement: @retroactive Identifiable {}
extension PocketEventRow: @retroactive Identifiable {}
extension PocketScheduleCell: @retroactive Identifiable {}
extension PocketYouBikeStation: @retroactive Identifiable {}
extension PocketCountdown: @retroactive Identifiable {}
extension PocketWidget: @retroactive Identifiable {}
extension PocketAlertRow: @retroactive Identifiable {}
extension PocketChoice: @retroactive Identifiable {}
extension PocketWidgetType: @retroactive Identifiable {
    public var id: String { type }
}

/// Android `AnnouncementBookmarkRepository` campus pin rules: one pin, always a bookmarked announcement.
enum CampusPinRule {
    /// The new pin for [id], replacing any other; nil when [id] is not bookmarked.
    static func pin(_ id: String, bookmarks: Set<String>) -> String? { bookmarks.contains(id) ? id : nil }
    /// The pin that survives a bookmark change.
    static func kept(_ pin: String?, bookmarks: Set<String>) -> String? { pin.flatMap { bookmarks.contains($0) ? $0 : nil } }
    /// Unpinning [id] only clears the pin when it is the pinned one; the bookmark stays.
    static func unpinned(_ pin: String?, id: String) -> String? { pin == id ? nil : pin }
}

/// 課表's 單日／整週 display, stored by name and mapped to the shared settings enum.
enum ScheduleDisplayChoice: String, Sendable {
    case day, week

    init(_ shared: ScheduleDisplayMode) {
        self = shared == .day ? .day : .week
    }

    var shared: ScheduleDisplayMode { self == .day ? .day : .week }
}

struct ScheduleWeekStep: Equatable, Sendable {
    let id = UUID()
    let delta: Int
}
