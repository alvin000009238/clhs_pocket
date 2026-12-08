import CryptoKit
import Foundation

/// Identifiers shared by the app and its WidgetKit extension.
enum PocketPlatformID {
    private static let declaredAppGroup = "group.com.clhs.pocket.ios"

    /// The App Group the app and the widget actually share. Sideloading tools that re-sign with a
    /// personal team (AltStore) rename the group and list the new names under `ALTAppGroups` in the
    /// app's Info.plist; the first group this process can open wins, the declared one otherwise.
    /// The declared group, or it with a team suffix; not another group that merely starts alike.
    static func isRenamed(_ group: String) -> Bool {
        group == declaredAppGroup || group.hasPrefix(declaredAppGroup + ".")
    }

    static let appGroup: String = {
        var bundles = [Bundle.main]
        // From the widget extension, the containing app is two levels up (…/App.app/PlugIns/X.appex).
        let host = Bundle.main.bundleURL.deletingLastPathComponent().deletingLastPathComponent()
        if Bundle.main.bundleURL.pathExtension == "appex", let app = Bundle(url: host) { bundles.append(app) }
        let renamed = bundles.flatMap { $0.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] ?? [] }
            .filter { PocketPlatformID.isRenamed($0) }
        return (renamed + [declaredAppGroup]).first {
            FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) != nil
        } ?? declaredAppGroup
    }()
    static let scheduleWidgetKind = "PocketScheduleWidget"
    static let snapshotFile = "schedule-snapshot.json"
    static let snapshotAuthorityFile = "schedule-snapshot-authority.json"
    static let refreshTask = "com.clhs.pocket.ios.refresh"
    static let scheduleLink = URL(string: "clhspocket://schedule")!
}

/// Swift mirror of the shared `WidgetScheduleSnapshot` JSON. The extension
/// only decodes and renders it: every boundary and phase was computed by the
/// shared Kotlin resolver when the app published the file.
struct ScheduleSnapshot: Codable, Equatable, Sendable {
    static let schemaVersion = 1

    struct Lesson: Codable, Equatable, Hashable, Identifiable, Sendable {
        let id: Int
        let epochDay: Int64
        let dayOfWeek: Int
        let period: Int
        let subject: String
        let classroom: String
        let startMillis: Int64
        let endMillis: Int64
        let startText: String
        let endText: String
        let colorLight: Int64
        let colorDark: Int64
        /// Shown only when the widget's 任課教師 option is on; older snapshots have none.
        var teacher: String? = nil

        var start: Date { Date(timeIntervalSince1970: Double(startMillis) / 1000) }
        var end: Date { Date(timeIntervalSince1970: Double(endMillis) / 1000) }
        var timeText: String { "\(startText)–\(endText)" }
    }

    enum Phase: String, Codable, Sendable {
        case inClass = "IN_CLASS"
        case startingSoon = "STARTING_SOON"
        case beforeClass = "BEFORE_CLASS"
        case dayDone = "DAY_DONE"
        case freeDay = "FREE_DAY"
    }

    struct Entry: Codable, Equatable, Sendable {
        let atMillis: Int64
        let epochDay: Int64
        let phase: Phase
        let currentLessonId: Int?
        let nextLessonId: Int?

        var date: Date { Date(timeIntervalSince1970: Double(atMillis) / 1000) }
    }

    let schemaVersion: Int
    let generatedAtMillis: Int64
    let validUntilMillis: Int64
    let weekLabel: String
    let lessons: [Lesson]
    let entries: [Entry]

    var validUntil: Date { Date(timeIntervalSince1970: Double(validUntilMillis) / 1000) }

    func hasSameTimeline(as next: Self) -> Bool {
        guard schemaVersion == next.schemaVersion, validUntilMillis == next.validUntilMillis,
              weekLabel == next.weekLabel, lessons == next.lessons,
              entries.dropFirst() == next.entries.dropFirst(),
              let first = entries.first, let nextFirst = next.entries.first else { return self == next }
        return first.epochDay == nextFirst.epochDay && first.phase == nextFirst.phase
            && first.currentLessonId == nextFirst.currentLessonId && first.nextLessonId == nextFirst.nextLessonId
            && first.atMillis == generatedAtMillis && nextFirst.atMillis == next.generatedAtMillis
            && generatedAtMillis <= next.generatedAtMillis
    }

    static func decode(_ data: Data) -> ScheduleSnapshot? {
        guard let snapshot = try? JSONDecoder().decode(ScheduleSnapshot.self, from: data),
              snapshot.schemaVersion == schemaVersion else { return nil }
        return snapshot
    }
}

/// What a widget or Live Activity shows at one instant.
struct ScheduleGlance: Equatable, Sendable {
    enum State: Equatable, Sendable {
        /// No snapshot: signed out, or the app has not published one yet.
        case empty
        /// The snapshot's week has ended and the app has not refreshed it.
        case expired
        case inClass, startingSoon, beforeClass, dayDone, freeDay
    }

    var state: State
    var date: Date
    var weekLabel = ""
    var current: ScheduleSnapshot.Lesson?
    var next: ScheduleSnapshot.Lesson?
    /// All of today's lessons, in order.
    var today: [ScheduleSnapshot.Lesson] = []
    var nextIsToday = false

    /// The lesson the layout leads with.
    var focus: ScheduleSnapshot.Lesson? { current ?? next }

    /// Every lesson on the focused lesson's day (today while lessons remain).
    var agenda: [ScheduleSnapshot.Lesson] = []

    /// Lessons after the focused one on the same day.
    var following: [ScheduleSnapshot.Lesson] { agenda.filter { lesson in focus.map { lesson.id > $0.id } ?? false } }

    func withoutTeachers() -> Self {
        func redact(_ lesson: ScheduleSnapshot.Lesson) -> ScheduleSnapshot.Lesson {
            var lesson = lesson
            lesson.teacher = nil
            return lesson
        }
        var glance = self
        glance.current = current.map(redact)
        glance.next = next.map(redact)
        glance.today = today.map(redact)
        glance.agenda = agenda.map(redact)
        return glance
    }

    static let weekdayLabels = ["週一", "週二", "週三", "週四", "週五", "週六", "週日"]

    /// "明天" or the weekday when the next lesson is not today.
    var nextDayLabel: String {
        guard let next, !nextIsToday, let entryDay else { return "" }
        if next.epochDay == entryDay + 1 { return "明天" }
        return Self.weekdayLabels[max(0, min(6, next.dayOfWeek - 1))]
    }

    var entryDay: Int64?

    /// The widget's 明天 button is showing the next school day instead of today.
    var previewsNextDay = false
    /// The widget's 今天／明天 button, when both days have lessons to show.
    var dayToggle: DayToggle?

    struct DayToggle: Equatable, Hashable, Sendable {
        /// The school day the button was shown on; the choice resets after it.
        let day: Int64
        let label: String
        /// True for 明天 (move ahead), false for 今天 (go back).
        let forward: Bool
    }
}

extension ScheduleSnapshot {
    func glance(at date: Date) -> ScheduleGlance {
        let millis = Int64((date.timeIntervalSince1970 * 1000).rounded())
        guard millis < validUntilMillis else { return ScheduleGlance(state: .expired, date: date) }
        guard let entry = entries.last(where: { $0.atMillis <= millis }) else {
            return ScheduleGlance(state: .empty, date: date)
        }
        // A snapshot with a repeated lesson id is still shown; the first one wins.
        let byId = Dictionary(lessons.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let current = entry.currentLessonId.flatMap { byId[$0] }
        let next = entry.nextLessonId.flatMap { byId[$0] }
        let state: ScheduleGlance.State = switch entry.phase {
        case .inClass: .inClass
        case .startingSoon: .startingSoon
        case .beforeClass: .beforeClass
        case .dayDone: .dayDone
        case .freeDay: .freeDay
        }
        let agendaDay = (current ?? next)?.epochDay ?? entry.epochDay
        return ScheduleGlance(
            state: state,
            date: date,
            weekLabel: weekLabel,
            current: current,
            next: next,
            today: lessons.filter { $0.epochDay == entry.epochDay },
            nextIsToday: next?.epochDay == entry.epochDay,
            agenda: lessons.filter { $0.epochDay == agendaDay },
            entryDay: entry.epochDay
        )
    }

    /// Reload instants from `now` on: every shared boundary, then expiry.
    func timelineDates(from now: Date, limit: Int = 48) -> [Date] {
        guard now < validUntil else { return [now] }
        let upcoming = entries.map(\.date).filter { $0 > now }.prefix(limit)
        let reachesExpiry = upcoming.count < limit
        return [now] + upcoming + (reachesExpiry ? [validUntil] : [])
    }

    /// Whether WidgetKit should ask again once the dates from `timelineDates` are used up. Only a
    /// timeline cut short by `limit` has more to show. One that ends at expiry, or starts after it,
    /// would be rebuilt identically straight away, over and over, until the day's budget is gone;
    /// the app reloads the timelines when it publishes a new snapshot.
    func timelineContinues(from now: Date, limit: Int = 48) -> Bool {
        now < validUntil && timelineDates(from: now, limit: limit).last != validUntil
    }
}

/// The dedicated App Group file. It is the only data shared with the
/// extension; credentials, cookies and grades never leave the app sandbox.
/// Who may show the snapshot beside it. The app writes it with every snapshot and marks it revoked
/// at sign-out or account change before deleting anything. `account` names one sign-in on this
/// device, never the student; the digest ties the authority to exactly one snapshot file.
struct ScheduleSnapshotAuthority: Codable, Equatable, Sendable {
    var account: String
    var generation: Int
    var revoked = false
    var snapshotDigest: String

    static func digest(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}

struct ScheduleSnapshotStore: Sendable {
    let directory: URL?

    static let shared = ScheduleSnapshotStore(
        directory: FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: PocketPlatformID.appGroup)
    )

    private var fileURL: URL? { directory?.appendingPathComponent(PocketPlatformID.snapshotFile) }
    private var authorityURL: URL? { directory?.appendingPathComponent(PocketPlatformID.snapshotAuthorityFile) }
    // Readable by the widget while locked, but only after the first unlock.
    private static let protection: Data.WritingOptions = [.atomic, .completeFileProtectionUntilFirstUserAuthentication]

    func loadData() -> Data? {
        fileURL.flatMap { try? Data(contentsOf: $0) }
    }

    func load() -> ScheduleSnapshot? {
        loadData().flatMap(ScheduleSnapshot.decode)
    }

    func loadAuthority() -> ScheduleSnapshotAuthority? {
        authorityURL.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode(ScheduleSnapshotAuthority.self, from: $0) }
    }

    /// What the widget may show: the snapshot only while a current authority vouches for this very file.
    func loadAuthorized() -> ScheduleSnapshot? {
        loadAuthorizedData().flatMap(ScheduleSnapshot.decode)
    }

    func loadAuthorizedData() -> Data? {
        loadAuthorizedProjection()?.data
    }

    func loadAuthorizedSnapshot() -> (snapshot: ScheduleSnapshot, authority: ScheduleSnapshotAuthority)? {
        guard let projection = loadAuthorizedProjection(), let snapshot = ScheduleSnapshot.decode(projection.data) else { return nil }
        return (snapshot, projection.authority)
    }

    func loadAuthorizedProjection() -> (data: Data, authority: ScheduleSnapshotAuthority)? {
        do { try excludeExistingFilesFromBackup() } catch { return nil }
        guard let data = loadData(), let authority = loadAuthority(), !authority.revoked, !authority.account.isEmpty,
              authority.snapshotDigest == ScheduleSnapshotAuthority.digest(data) else { return nil }
        return (data, authority)
    }

    func excludeExistingFilesFromBackup() throws {
        for file in [fileURL, authorityURL].compactMap({ $0 }) where FileManager.default.fileExists(atPath: file.path) {
            try Self.excludeFromBackup(file)
        }
    }

    private static func excludeFromBackup(_ file: URL) throws {
        var file = file
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try file.setResourceValues(values)
    }

    /// The widget's glance: the signed-out empty state unless the snapshot is authorized.
    func authorizedGlance(at date: Date) -> ScheduleGlance {
        loadAuthorized()?.glance(at: date) ?? ScheduleGlance(state: .empty, date: date)
    }

    func save(json: String, account: String, generation: Int) throws {
        guard let fileURL, let authorityURL else { throw CocoaError(.fileNoSuchFile) }
        let data = Data(json.utf8)
        // The previous authority does not vouch for the new file, so a failure in between shows nothing.
        try data.write(to: fileURL, options: Self.protection)
        try Self.excludeFromBackup(fileURL)
        let authority = ScheduleSnapshotAuthority(account: account, generation: generation, snapshotDigest: ScheduleSnapshotAuthority.digest(data))
        try JSONEncoder().encode(authority).write(to: authorityURL, options: Self.protection)
        try Self.excludeFromBackup(authorityURL)
    }

    /// Marks the authority revoked by rewriting the file in place, which also works where the
    /// snapshot itself cannot be removed.
    func revoke() throws {
        guard let authorityURL, FileManager.default.fileExists(atPath: authorityURL.path) else { return }
        var authority = try JSONDecoder().decode(ScheduleSnapshotAuthority.self, from: Data(contentsOf: authorityURL))
        guard !authority.revoked else { return }
        authority.revoked = true
        try JSONEncoder().encode(authority).write(to: authorityURL)
        try Self.excludeFromBackup(authorityURL)
    }

    /// Throws when the file exists but cannot be removed, so privacy cleanup
    /// is never reported as successful by mistake.
    @discardableResult
    func clear() throws -> Bool {
        var removed = false
        var failure: Error?
        for url in [fileURL, authorityURL].compactMap({ $0 }) where FileManager.default.fileExists(atPath: url.path) {
            do {
                try FileManager.default.removeItem(at: url)
                removed = true
            } catch { failure = error }
        }
        if let failure { throw failure }
        return removed
    }
}
