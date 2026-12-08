import Foundation
@preconcurrency import PocketShared
import Observation

/// Dates and times of the school calendar, always in the school's time zone.
enum SchoolCalendar {
    static let timeZone = TimeZone(identifier: "Asia/Taipei")!
    static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        calendar.locale = Locale(identifier: "zh_Hant_TW")
        calendar.firstWeekday = 1
        return calendar
    }()

    private static func formatter(_ format: String) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = format
        return formatter
    }

    private static let dayFormat = formatter("yyyy-MM-dd")
    private static let dateTimeFormat = formatter("yyyy-MM-dd'T'HH:mm")
    private static let timeFormat = formatter("HH:mm")

    /// Start of the `yyyy-MM-dd` day.
    static func day(_ text: String) -> Date? {
        guard text.count == 10 else { return nil }
        return dayFormat.date(from: text)
    }

    /// A local `yyyy-MM-ddTHH:mm[:ss]` text from the shared calendar.
    static func dateTime(_ text: String) -> Date? {
        guard text.count >= 16 else { return nil }
        return dateTimeFormat.date(from: String(text.prefix(16)))
    }

    static func key(_ date: Date) -> String { dayFormat.string(from: date) }
    static func time(_ date: Date) -> String { timeFormat.string(from: date) }
    static func startOfDay(_ date: Date) -> Date { calendar.startOfDay(for: date) }
    static func adding(days: Int, to date: Date) -> Date {
        calendar.date(byAdding: .day, value: days, to: startOfDay(date)) ?? date
    }

    static func components(_ date: Date) -> (year: Int, month: Int, day: Int, weekday: Int) {
        let parts = calendar.dateComponents([.year, .month, .day, .weekday], from: date)
        return (parts.year ?? 0, parts.month ?? 0, parts.day ?? 0, parts.weekday ?? 1)
    }

    static func date(year: Int, month: Int, day: Int, minute: Int = 0) -> Date {
        let start = calendar.date(from: DateComponents(year: year, month: month, day: day)) ?? .now
        return start.addingTimeInterval(TimeInterval(minute * 60))
    }
}

/// Android `PersonalCalendarEvent`: an event the student keeps on this device only.
struct PersonalCalendarEvent: Codable, Hashable, Identifiable, Sendable {
    enum Time: Codable, Hashable, Sendable {
        /// `yyyy-MM-dd` days; the end day is exclusive.
        case allDay(startDate: String, endDateExclusive: String)
        case timed(startMillis: Int64, endMillis: Int64)
    }

    static let titleLimit = 100
    static let locationLimit = 150
    static let noteLimit = 2000

    var id: String
    var title: String
    var time: Time
    var location = ""
    var note = ""

    static func newID() -> String { UUID().uuidString.lowercased() }

    var isAllDay: Bool { if case .allDay = time { true } else { false } }

    /// Start and exclusive end.
    var bounds: (start: Date, end: Date)? {
        switch time {
        case let .allDay(start, end):
            guard let start = SchoolCalendar.day(start), let end = SchoolCalendar.day(end) else { return nil }
            return (start, end)
        case let .timed(start, end):
            return (Date(timeIntervalSince1970: Double(start) / 1000), Date(timeIntervalSince1970: Double(end) / 1000))
        }
    }

    var isValid: Bool { isValid(titleLimit: Self.titleLimit) }

    /// Imported countdowns keep their original title, so their limit is lifted (Android's validate(titleLimit)).
    func isValid(titleLimit: Int) -> Bool {
        guard UUID(uuidString: id) != nil, id == id.lowercased(),
              !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, title.count <= titleLimit,
              location.count <= Self.locationLimit, note.count <= Self.noteLimit,
              let bounds else { return false }
        return bounds.end > bounds.start
    }
}

/// Versioned JSON file of the personal events, like Android's `PersonalCalendarRepository`.
///
/// The file stays on this device: it is excluded from device backups, settings export and the
/// widget snapshot. A file that cannot be read is never overwritten; writes fail until it is read.
@MainActor
@Observable
final class PersonalCalendarStore {
    enum StoreError: Error, Equatable {
        case unreadable, invalid, conflict, missing, io
    }

    private struct File: Codable {
        var version: Int
        var events: [PersonalCalendarEvent]
        var importedCountdownIds: [String]?
    }

    static let version = 1

    private(set) var events: [PersonalCalendarEvent] = []
    private(set) var readFailed = false
    private var loaded = false
    /// Every legacy countdown id imported so far, stored with the events like Android's imported_countdown_ids.
    private(set) var importedCountdownIds: Set<String> = []
    @ObservationIgnored private let url: URL

    init(url: URL, loadImmediately: Bool = true) {
        self.url = url
        if loadImmediately { reload() }
    }

    static func standardURL() -> URL {
        let base = (try? FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
        )) ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("PocketData", isDirectory: true)
            .appendingPathComponent("personal_calendar.json")
    }

    func reload() {
        loaded = true
        guard FileManager.default.fileExists(atPath: url.path) else {
            events = []
            importedCountdownIds = []
            readFailed = false
            return
        }
        do {
            try Self.protect(url)
            let file = try JSONDecoder().decode(File.self, from: Data(contentsOf: url))
            let imported = Set(file.importedCountdownIds ?? [])
            guard file.version == Self.version,
                  file.events.allSatisfy({ $0.isValid(titleLimit: imported.contains($0.id) ? .max : PersonalCalendarEvent.titleLimit) }),
                  Set(file.events.map(\.id)).count == file.events.count else { throw StoreError.unreadable }
            events = file.events
            importedCountdownIds = imported
            readFailed = false
        } catch {
            events = []
            importedCountdownIds = []
            readFailed = true
        }
    }

    func event(id: String) -> PersonalCalendarEvent? { events.first { $0.id == id } }

    func save(_ event: PersonalCalendarEvent, isNew: Bool) throws {
        guard loaded, !readFailed else { throw StoreError.unreadable }
        var event = event
        event.title = event.title.trimmingCharacters(in: .whitespacesAndNewlines)
        event.location = event.location.trimmingCharacters(in: .whitespacesAndNewlines)
        let existing = self.event(id: event.id)
        guard event.isValid(titleLimit: max(PersonalCalendarEvent.titleLimit, existing?.title.count ?? 0))
        else { throw StoreError.invalid }
        var next = events
        if let index = next.firstIndex(where: { $0.id == event.id }) {
            guard !isNew else { throw StoreError.conflict }
            next[index] = event
        } else {
            guard isNew else { throw StoreError.missing }
            next.append(event)
        }
        try write(next, imported: importedCountdownIds)
        events = next
    }

    /// Android's importLegacyCountdowns: one write adds the events not stored yet and records every
    /// imported id. Titles keep their original length. An id imported before is never added again, so
    /// restoring an old backup does not bring back events the student deleted.
    func importLegacyCountdowns(_ imports: [PersonalCalendarEvent]) throws {
        guard !imports.isEmpty else { return }
        guard loaded, !readFailed else { throw StoreError.unreadable }
        guard imports.allSatisfy({ $0.isValid(titleLimit: .max) }) else { throw StoreError.invalid }
        var seen = Set<String>()
        let pending = imports.filter { seen.insert($0.id).inserted && !importedCountdownIds.contains($0.id) }
        guard !pending.isEmpty else { return }
        let existing = Set(events.map(\.id))
        let added = pending.filter { !existing.contains($0.id) }
        let imported = importedCountdownIds.union(pending.map(\.id))
        guard !added.isEmpty || imported != importedCountdownIds else { return }
        try write(events + added, imported: imported)
        events += added
        importedCountdownIds = imported
    }

    func delete(id: String) throws {
        guard loaded, !readFailed else { throw StoreError.unreadable }
        let next = events.filter { $0.id != id }
        guard next.count != events.count else { return }
        try write(next, imported: importedCountdownIds)
        events = next
    }

    /// Removes every personal event, including an unreadable file.
    func clear() throws {
        if FileManager.default.fileExists(atPath: url.path) {
            do { try FileManager.default.removeItem(at: url) } catch { throw StoreError.io }
        }
        events = []
        importedCountdownIds = []
        readFailed = false
        loaded = true
    }

    private func write(_ events: [PersonalCalendarEvent], imported: Set<String>) throws {
        do {
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            let file = File(version: Self.version, events: events,
                            importedCountdownIds: imported.isEmpty ? nil : imported.sorted())
            let data = try encoder.encode(file)
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try data.write(to: url, options: [.atomic, .completeFileProtection])
            try Self.protect(url)
        } catch {
            throw StoreError.io
        }
    }

    private static func protect(_ url: URL) throws {
        try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: url.path)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var target = url
        try target.setResourceValues(values)
    }
}

extension PersonalCalendarEvent {
    /// The event as the shared countdown widgets read it.
    var shared: PocketPersonalEvent {
        switch time {
        case let .allDay(start, end):
            PocketPersonalEvent(id: id, title: title, isAllDay: true, startDate: start, endDateExclusive: end,
                                startMillis: 0, endMillis: 0)
        case let .timed(start, end):
            PocketPersonalEvent(id: id, title: title, isAllDay: false, startDate: "", endDateExclusive: "",
                                startMillis: start, endMillis: end)
        }
    }

    init(shared event: PocketPersonalEvent) {
        self.init(id: event.id, title: event.title, time: event.isAllDay
            ? .allDay(startDate: event.startDate, endDateExclusive: event.endDateExclusive)
            : .timed(startMillis: event.startMillis, endMillis: event.endMillis))
    }
}
