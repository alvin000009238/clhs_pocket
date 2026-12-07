import Foundation
import PocketShared
@preconcurrency import UserNotifications
import WidgetKit

/// A local notification in platform-neutral form, so scheduling can be tested
/// without the system notification centre.
struct PocketNotificationRequest: Equatable, Sendable {
    var identifier: String
    var title: String
    var body: String
    /// Nil delivers immediately.
    var fireDate: Date?
    /// One-use capability redeemed on tap; the destination is not in the payload.
    var capability: String
    /// Course reminders carry the "暫停一日" action.
    var isCourseReminder = false

    static let capabilityKey = "capability"
    static let courseCategory = "course-reminder"
    static let pauseDayAction = "pause-day"
}

protocol NotificationScheduling: Sendable {
    func isAuthorized() async -> Bool
    func requestAuthorization() async -> Bool
    func add(_ request: PocketNotificationRequest) async throws
    func pendingIdentifiers() async -> [String]
    /// Pending course reminders with their fire dates, for "暫停一日".
    func pendingCourseReminders() async -> [(identifier: String, fireDate: Date)]
    func removePending(_ identifiers: [String]) async
    func removeAll() async
}

struct SystemNotificationScheduler: NotificationScheduling {
    private var center: UNUserNotificationCenter { .current() }

    func isAuthorized() async -> Bool {
        let status = await center.notificationSettings().authorizationStatus
        return status == .authorized || status == .provisional || status == .ephemeral
    }

    func requestAuthorization() async -> Bool {
        (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
    }

    func add(_ request: PocketNotificationRequest) async throws {
        let content = UNMutableNotificationContent()
        content.title = request.title
        content.body = request.body
        content.sound = .default
        content.threadIdentifier = request.identifier.hasPrefix(ReminderPlanningKt.COURSE_REMINDER_PREFIX) ? "course" : request.identifier
        content.userInfo = [PocketNotificationRequest.capabilityKey: request.capability]
        if request.isCourseReminder { content.categoryIdentifier = PocketNotificationRequest.courseCategory }
        let trigger = request.fireDate.map { date in
            UNTimeIntervalNotificationTrigger(timeInterval: max(1, date.timeIntervalSinceNow), repeats: false)
        }
        try await center.add(UNNotificationRequest(identifier: request.identifier, content: content, trigger: trigger))
    }

    func pendingIdentifiers() async -> [String] {
        await center.pendingNotificationRequests().map(\.identifier)
    }

    func pendingCourseReminders() async -> [(identifier: String, fireDate: Date)] {
        await center.pendingNotificationRequests().compactMap { request in
            guard request.identifier.hasPrefix(ReminderPlanningKt.COURSE_REMINDER_PREFIX),
                  let date = (request.trigger as? UNTimeIntervalNotificationTrigger)?.nextTriggerDate() else { return nil }
            return (request.identifier, date)
        }
    }

    func removePending(_ identifiers: [String]) async {
        center.removePendingNotificationRequests(withIdentifiers: identifiers)
    }

    /// Registers the course category so reminders show "暫停一日".
    static func registerCategories() {
        let pause = UNNotificationAction(identifier: PocketNotificationRequest.pauseDayAction, title: "暫停一日", options: [.authenticationRequired])
        UNUserNotificationCenter.current().setNotificationCategories([
            UNNotificationCategory(identifier: PocketNotificationRequest.courseCategory, actions: [pause], intentIdentifiers: []),
        ])
    }

    func removeAll() async {
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
    }
}

/// One-use tokens that map a notification tap to its destination.
///
/// The notification payload holds only the random token, so a replayed or
/// forged payload cannot navigate anywhere, and sign-out invalidates every
/// outstanding notification at once.
@MainActor
final class NotificationCapabilityStore {
    private static let key = "platform.notificationCapabilities"
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    private var entries: [String: [String: String]] {
        get { defaults.dictionary(forKey: Self.key) as? [String: [String: String]] ?? [:] }
        set { defaults.set(newValue, forKey: Self.key) }
    }

    /// How long after its notification fires a token can still be redeemed. Notifications the
    /// student swiped away never come back to be consumed, so without this the store only grows.
    static let lifetime: TimeInterval = 7 * 24 * 3600

    /// Issues a token for the notification `identifier`, replacing any earlier one.
    /// `fireDate` is when the notification appears; nil for one delivered now.
    func issue(for identifier: String, link: PocketDeepLink, fireDate: Date? = nil, now: Date = Date()) -> String {
        let token = UUID().uuidString
        let expiry = max(now, fireDate ?? now).addingTimeInterval(Self.lifetime)
        var all = entries.filter { $0.value["id"] != identifier && !Self.isExpired($0.value, now: now) }
        all[token] = ["id": identifier, "link": link.url.absoluteString, "until": String(expiry.timeIntervalSince1970)]
        entries = all
        return token
    }

    /// Tokens stored before expiry existed carry no date and stay until they are used or revoked.
    private static func isExpired(_ entry: [String: String], now: Date) -> Bool {
        guard let until = entry["until"].flatMap(Double.init) else { return false }
        return now.timeIntervalSince1970 > until
    }


    func consume(_ token: String, now: Date = Date()) -> PocketDeepLink? {
        var all = entries
        guard let entry = all.removeValue(forKey: token) else { return nil }
        entries = all
        guard !Self.isExpired(entry, now: now) else { return nil }
        return entry["link"].flatMap(PocketDeepLink.init(stored:))
    }

    /// The entry for `token` while it can still be redeemed. Expired entries are only removed
    /// when the next token is issued, so every reader checks the date itself.
    private func live(_ token: String, now: Date) -> [String: String]? {
        guard let entry = entries[token], !Self.isExpired(entry, now: now) else { return nil }
        return entry
    }

    /// Where `token` leads, without redeeming it.
    func link(for token: String, now: Date = Date()) -> PocketDeepLink? {
        live(token, now: now)?["link"].flatMap(PocketDeepLink.init(stored:))
    }

    /// Whether `token` is still outstanding, without redeeming it.
    func isValid(_ token: String, now: Date = Date()) -> Bool { live(token, now: now) != nil }

    func revoke(identifiers: [String]) {
        let ids = Set(identifiers)
        entries = entries.filter { !ids.contains($0.value["id"] ?? "") }
    }

    func revokeAll() {
        defaults.removeObject(forKey: Self.key)
    }

    var count: Int { entries.count }
}

/// Turns shared plans into scheduled notifications.
@MainActor
final class PocketNotificationCenter {
    static let seenAnnouncementsKey = "platform.seenAnnouncementIds"

    let scheduler: NotificationScheduling
    let capabilities: NotificationCapabilityStore
    private let defaults: UserDefaults
    private var courseRequests: [String: (plan: PlannedNotification, token: String)] = [:]
    /// App Group copy of the pause for the Control Center toggle; nil in tests.
    private let pauseMirror: UserDefaults?

    init(
        scheduler: NotificationScheduling = SystemNotificationScheduler(),
        capabilities: NotificationCapabilityStore = NotificationCapabilityStore(),
        defaults: UserDefaults = .standard,
        pauseMirror: UserDefaults? = nil
    ) {
        self.scheduler = scheduler
        self.capabilities = capabilities
        self.defaults = defaults
        self.pauseMirror = pauseMirror
    }

    private func request(for planned: PlannedNotification) -> PocketNotificationRequest? {
        guard let url = URL(string: planned.link), let link = PocketDeepLink(url: url) else { return nil }
        return PocketNotificationRequest(
            identifier: planned.identifier,
            title: planned.title,
            body: planned.body,
            fireDate: planned.fireAtMillis.map { Date(epochMillis: $0.int64Value) },
            capability: capabilities.issue(
                for: planned.identifier, link: link, fireDate: planned.fireAtMillis.map { Date(epochMillis: $0.int64Value) }
            ),
            isCourseReminder: planned.identifier.hasPrefix(ReminderPlanningKt.COURSE_REMINDER_PREFIX)
                || planned.identifier == Self.demoCourseIdentifier
        )
    }

    private static let coursePausedUntilKey = "platform.coursePausedUntilMillis"

    /// The demo course alert has its own identifier so it never replaces a real reminder.
    static let demoCourseIdentifier = "demo-course"

    /// End of the "暫停一日" pause, or 0 when course reminders are not paused.
    var coursePausedUntilMillis: Int64 {
        get { Int64(defaults.double(forKey: Self.coursePausedUntilKey)) }
        set {
            defaults.set(Double(newValue), forKey: Self.coursePausedUntilKey)
            mirrorPause(newValue)
        }
    }

    private func mirrorPause(_ until: Int64?) {
        guard let pauseMirror else { return }
        if let until { pauseMirror.set(Double(until), forKey: CoursePause.key) } else { pauseMirror.removeObject(forKey: CoursePause.key) }
        ControlCenter.shared.reloadControls(ofKind: CoursePause.controlKind)
    }

    func isCoursePaused(at date: Date) -> Bool { date.epochMillis < coursePausedUntilMillis }

    /// "暫停一日": silences course reminders until the next school day, as on Android.
    func pauseCourseRemindersForToday(now: Date) async {
        coursePausedUntilMillis = PocketPlatform.shared.coursePauseEndMillis(nowMillis: now.epochMillis)
        let until = Date(epochMillis: coursePausedUntilMillis)
        let paused = await scheduler.pendingCourseReminders().filter { $0.fireDate < until }.map(\.identifier)
        await scheduler.removePending(paused)
        capabilities.revoke(identifiers: paused)
    }

    /// Reconciles the pending course reminders with the current plan.
    ///
    /// `isCurrent` is asked again after every suspension point: a sign-out
    /// that lands in the middle must not leave reminders behind.
    func syncCourseReminders(
        snapshotJSON: String?,
        now: Date,
        settings: PlatformNotificationSettings,
        preservePending: Bool = false,
        isCurrent: @MainActor () -> Bool = { true }
    ) async {
        let pending = await scheduler.pendingIdentifiers().filter { $0.hasPrefix(ReminderPlanningKt.COURSE_REMINDER_PREFIX) }
        let authorized = await scheduler.isAuthorized()
        guard isCurrent() else { return }
        let planned = authorized ? PocketPlatform.shared.courseReminders(
            snapshotJson: snapshotJSON, nowMillis: now.epochMillis, settings: settings,
            pausedUntilMillis: coursePausedUntilMillis
        ) : []
        let byID = Dictionary(planned.map { ($0.identifier, $0) }, uniquingKeysWith: { _, last in last })
        let kept = Set(pending.filter { id in
            if preservePending { return true }
            guard let old = courseRequests[id], let next = byID[id],
                  old.plan.fireAtMillis == next.fireAtMillis, old.plan.title == next.title,
                  old.plan.body == next.body, old.plan.link == next.link else { return false }
            return capabilities.isValid(old.token)
        })
        courseRequests = courseRequests.filter { kept.contains($0.key) }
        let stale = pending.filter { !kept.contains($0) }
        if !stale.isEmpty {
            await scheduler.removePending(stale)
            capabilities.revoke(identifiers: stale)
        }
        var added: [String] = []
        var addedBefore: [(id: String, fireMillis: Int64)] = []
        for item in planned {
            guard isCurrent() else { break }
            guard !kept.contains(item.identifier) else { continue }
            // "暫停一日" can arrive between two adds; the plan predates it.
            let fireMillis = item.fireAtMillis?.int64Value ?? 0
            guard fireMillis >= coursePausedUntilMillis, let request = request(for: item) else { continue }
            do {
                try await scheduler.add(request)
            } catch {
                // No notification will ever carry this token.
                capabilities.revoke(identifiers: [request.identifier])
                continue
            }
            added.append(request.identifier)
            addedBefore.append((request.identifier, fireMillis))
            courseRequests[request.identifier] = (item, request.capability)
        }
        // The last add may have raced a sign-out or a pause; withdraw what no longer belongs.
        let withdrawn = isCurrent()
            ? addedBefore.filter { $0.fireMillis < coursePausedUntilMillis }.map(\.id)
            : added
        if !withdrawn.isEmpty {
            await scheduler.removePending(withdrawn)
            capabilities.revoke(identifiers: withdrawn)
            for id in withdrawn { courseRequests.removeValue(forKey: id) }
        }
    }

    @discardableResult
    func deliver(_ planned: PlannedNotification?, isCurrent: @MainActor () -> Bool = { true }) async -> Bool {
        guard let planned, await scheduler.isAuthorized(), isCurrent(), let request = request(for: planned) else { return false }
        do {
            try await scheduler.add(request)
            return true
        } catch {
            capabilities.revoke(identifiers: [request.identifier])
            return false
        }
    }

    /// Compares the public announcement list with the stored baseline.
    func checkAnnouncements(_ latest: [AnnouncementHeadline], now: Date, settings: PlatformNotificationSettings) async {
        // An empty list is "not loaded yet", never a baseline: recording it would make every
        // announcement that arrives a moment later count as new.
        guard !latest.isEmpty else { return }
        let seen = defaults.stringArray(forKey: Self.seenAnnouncementsKey)
        let plan = PocketPlatform.shared.announcementPlan(
            seenIds: seen, latest: latest, nowMillis: now.epochMillis, settings: settings
        )
        // The baseline only advances once the alert was actually handed to the system.
        if plan.notification == nil {
            defaults.set(plan.seenIds, forKey: Self.seenAnnouncementsKey)
        } else if await deliver(plan.notification?.opening(.announcement(fresh: latest, seen: seen ?? []))) {
            defaults.set(plan.seenIds, forKey: Self.seenAnnouncementsKey)
        }
    }

    /// Sign-out and account changes: nothing scheduled or delivered may outlive the session.
    /// The announcement baseline is public, not account data, and stays, as on Android: the
    /// next (guest) check still reports what was published in between.
    func removeEverything() async {
        await scheduler.removeAll()
        courseRequests.removeAll()
        capabilities.revokeAll()
        defaults.removeObject(forKey: Self.coursePausedUntilKey)
        mirrorPause(nil)
    }

    /// Delete-all: unlike a sign-out, no announcement baseline may remain either.
    func forgetAnnouncementBaseline() {
        defaults.removeObject(forKey: Self.seenAnnouncementsKey)
    }
}

extension PlannedNotification {
    /// The same notification leading to `link` instead of the tab the shared planner chose.
    func opening(_ link: PocketDeepLink) -> PlannedNotification {
        PlannedNotification(identifier: identifier, fireAtMillis: fireAtMillis, title: title, body: body, link: link.url.absoluteString)
    }
}

extension PocketDeepLink {
    /// As Android's `announcementNotificationAction`: a single new announcement opens its page,
    /// several open the list.
    static func announcement(fresh latest: [AnnouncementHeadline], seen: [String]) -> PocketDeepLink {
        let seen = Set(seen)
        let fresh = Set(latest.map(\.id).filter { !seen.contains($0) })
        guard fresh.count == 1, let id = fresh.first, isValidIdentifier(id) else { return .announcements }
        return .announcement(id)
    }

    /// A grade alert opens its exam; a key that cannot travel in a link opens 成績.
    static func grades(exam: String) -> PocketDeepLink {
        isValidExamKey(exam) ? .exam(exam) : .grades
    }
}
