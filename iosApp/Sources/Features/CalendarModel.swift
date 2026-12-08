import Foundation
@preconcurrency import PocketShared

/// One event on the calendar: a school event or a personal event.
struct CalendarItem: Identifiable, Hashable {
    enum Source: Hashable {
        case school, personal

        var label: String {
            switch self {
            case .school: "學校"
            case .personal: "個人"
            }
        }
    }

    let id: String
    /// School event id or personal event id.
    let sourceId: String
    let title: String
    let start: Date
    /// Exclusive.
    let end: Date
    let isAllDay: Bool
    let location: String?
    var note = ""
    let source: Source

    static let personalPrefix = "personal-calendar-"

    init(id: String, sourceId: String, title: String, start: Date, end: Date, isAllDay: Bool,
         location: String?, note: String = "", source: Source) {
        self.id = id
        self.sourceId = sourceId
        self.title = title
        self.start = start
        self.end = end
        self.isAllDay = isAllDay
        self.location = location
        self.note = note
        self.source = source
    }

    init?(school entry: PocketCalendarEntry) {
        guard let start = SchoolCalendar.dateTime(entry.start), let end = SchoolCalendar.dateTime(entry.endExclusive) else {
            return nil
        }
        self.init(id: entry.id, sourceId: entry.id, title: entry.title, start: start, end: max(start, end),
                  isAllDay: entry.isAllDay, location: entry.location, source: .school)
    }

    init?(personal event: PersonalCalendarEvent) {
        guard let bounds = event.bounds else { return nil }
        self.init(id: Self.personalPrefix + event.id, sourceId: event.id, title: event.title, start: bounds.start,
                  end: bounds.end, isAllDay: event.isAllDay, location: event.location.isEmpty ? nil : event.location,
                  note: event.note, source: .personal)
    }

    /// Android's `overlaps`: the range is `[start, end)`; a moment overlaps the day it falls on.
    func overlaps(_ rangeStart: Date, _ rangeEnd: Date) -> Bool {
        start < rangeEnd && (end == start ? start >= rangeStart : end > rangeStart)
    }

    var firstDay: Date { SchoolCalendar.startOfDay(start) }

    /// Android's `lastOccupiedDate`: an event ending at midnight does not occupy the next day.
    var lastDay: Date {
        end <= start ? firstDay : SchoolCalendar.startOfDay(end.addingTimeInterval(-0.001))
    }
}

/// Pure calendar calculations shared by the month grid, agenda, search and home rows.
enum CalendarAgenda {
    static let trackCount = 3

    /// All-day events first, then by start, school before personal, then by title.
    static func ordered(_ a: CalendarItem, _ b: CalendarItem) -> Bool {
        if a.isAllDay != b.isAllDay { return a.isAllDay }
        if a.start != b.start { return a.start < b.start }
        if a.source != b.source { return rank(a.source) < rank(b.source) }
        return a.title < b.title
    }

    private static func rank(_ source: CalendarItem.Source) -> Int {
        switch source {
        case .school: 0
        case .personal: 1
        }
    }

    static func items(_ all: [CalendarItem], on day: Date) -> [CalendarItem] {
        let start = SchoolCalendar.startOfDay(day)
        return all.filter { $0.overlaps(start, SchoolCalendar.adding(days: 1, to: start)) }.sorted(by: ordered)
    }

    /// Every day the item occupies.
    static func days(of item: CalendarItem) -> [Date] {
        var days: [Date] = []
        var cursor = item.firstDay
        let last = item.lastDay
        while cursor <= last, days.count < 3_660 {
            days.append(cursor)
            cursor = SchoolCalendar.adding(days: 1, to: cursor)
        }
        return days
    }

    /// Android's agenda: every day with an event, plus [today], in date order.
    static func agenda(_ all: [CalendarItem], including today: Date) -> [(day: Date, items: [CalendarItem])] {
        var byDay: [Date: [CalendarItem]] = [SchoolCalendar.startOfDay(today): []]
        for item in all.sorted(by: ordered) {
            for day in days(of: item) { byDay[day, default: []].append(item) }
        }
        return byDay.keys.sorted().map { ($0, byDay[$0] ?? []) }
    }

    /// Android `CalendarAgenda` schedule text of [item] on [day].
    static func schedule(_ item: CalendarItem, on day: Date) -> String {
        if item.isAllDay {
            let first = item.firstDay
            let last = item.lastDay
            guard first != last else { return "全天" }
            let withYear = SchoolCalendar.components(first).year != SchoolCalendar.components(last).year
            return "\(shortDate(first, year: withYear)) – \(shortDate(last, year: withYear))"
        }
        let midnight = SchoolCalendar.startOfDay(day)
        let next = SchoolCalendar.adding(days: 1, to: midnight)
        let start = SchoolCalendar.time(max(item.start, midnight))
        if item.end == item.start { return start }
        let end = item.end >= next ? "24:00" : SchoolCalendar.time(item.end)
        return "\(start) – \(end)"
    }

    static func supporting(_ item: CalendarItem, on day: Date) -> String {
        var parts = [schedule(item, on: day)]
        switch item.source {
        case .personal: parts.append("個人")
        case .school: break
        }
        if let location = item.location, !location.isEmpty { parts.append(location) }
        return parts.joined(separator: " · ")
    }

    static func shortDate(_ date: Date, year: Bool = false) -> String {
        let parts = SchoolCalendar.components(date)
        return year ? "\(parts.year)年\(parts.month)月\(parts.day)日" : "\(parts.month)月\(parts.day)日"
    }

    static let weekdayNames = ["日", "一", "二", "三", "四", "五", "六"]

    /// 「2026 年 12 月 15 日 星期二」.
    static func spokenDate(_ date: Date) -> String {
        let parts = SchoolCalendar.components(date)
        return "\(parts.year) 年 \(parts.month) 月 \(parts.day) 日 星期\(weekdayNames[parts.weekday - 1])"
    }

    /// 「12月15日 週二」 agenda header.
    static func header(_ date: Date) -> String {
        let parts = SchoolCalendar.components(date)
        return "\(parts.month)月\(parts.day)日 週\(weekdayNames[parts.weekday - 1])"
    }

    /// Android's day-cell description, for example「2026 年 12 月 15 日 星期二，5 筆校方行程」.
    static func spokenLabel(_ day: Date, isToday: Bool, items: [CalendarItem]) -> String {
        var parts = [spokenDate(day)]
        if isToday { parts.append("今天") }
        let school = items.filter { $0.source == .school }.count
        let personal = items.filter { $0.source == .personal }.count
        if school > 0 { parts.append("\(school) 筆校方行程") }
        if personal > 0 { parts.append("\(personal) 筆個人行程") }
        if items.isEmpty { parts.append("沒有行程") }
        return parts.joined(separator: "，")
    }

    /// Whole weeks, Sunday first, covering the month.
    static func monthDays(year: Int, month: Int) -> [Date] {
        let first = SchoolCalendar.date(year: year, month: month, day: 1)
        let lead = SchoolCalendar.components(first).weekday - 1
        let count = SchoolCalendar.calendar.range(of: .day, in: .month, for: first)?.count ?? 30
        let cells = Int((Double(lead + count) / 7).rounded(.up)) * 7
        let start = SchoolCalendar.adding(days: -lead, to: first)
        return (0..<cells).map { SchoolCalendar.adding(days: $0, to: start) }
    }

    struct Track: Hashable {
        let start: Int
        let end: Int
        let lane: Int
        let source: CalendarItem.Source
        let isAllDay: Bool
    }

    /// Android `calendarWeekTracks`: continuous bars in up to three lanes, the rest counted per day.
    static func tracks(weekStart: Date, items: [CalendarItem]) -> (tracks: [Track], hidden: [Int]) {
        let start = SchoolCalendar.startOfDay(weekStart)
        let last = SchoolCalendar.adding(days: 6, to: start)
        var lanesEnd = Array(repeating: -1, count: trackCount)
        var hidden = Array(repeating: 0, count: 7)
        var tracks: [Track] = []
        let sorted = items.sorted { a, b in
            a.firstDay != b.firstDay ? a.firstDay < b.firstDay
                : a.lastDay != b.lastDay ? a.lastDay > b.lastDay : ordered(a, b)
        }
        for item in sorted {
            let first = max(item.firstDay, start)
            let end = min(item.lastDay, last)
            guard end >= first else { continue }
            let startColumn = column(first, from: start)
            let endColumn = column(end, from: start)
            if let lane = lanesEnd.firstIndex(where: { $0 < startColumn }) {
                lanesEnd[lane] = endColumn
                tracks.append(Track(start: startColumn, end: endColumn, lane: lane, source: item.source, isAllDay: item.isAllDay))
            } else {
                for day in startColumn...endColumn { hidden[day] += 1 }
            }
        }
        return (tracks, hidden)
    }

    private static func column(_ day: Date, from start: Date) -> Int {
        SchoolCalendar.calendar.dateComponents([.day], from: start, to: day).day ?? 0
    }

    /// Every space-separated term must appear in the title, location or note; upcoming first, the rest after.
    static func search(_ all: [CalendarItem], query: String, now: Date) -> (upcoming: [CalendarItem], past: [CalendarItem]) {
        let terms = query.split(whereSeparator: \.isWhitespace).map(String.init)
        guard !terms.isEmpty else { return ([], []) }
        let matches = all.filter { item in
            let fields = [item.title, item.location ?? "", item.note]
            return terms.allSatisfy { term in fields.contains { $0.localizedCaseInsensitiveContains(term) } }
        }
        let upcoming = matches.filter { $0.end > now || ($0.end == $0.start && $0.start >= now) }.sorted(by: ordered)
        let past = matches.filter { !upcoming.contains($0) }.sorted { $0.start > $1.start }
        return (upcoming, past)
    }
}

/// Home 「近期行程」: school and personal events chosen together by the shared widget rules.
enum HomeCalendarRows {
    @MainActor
    static func rows(widget: PocketWidget, model: AppModel) -> [PocketEventRow] {
        let personal = model.personalCalendar.events.compactMap(CalendarItem.init(personal:))
        guard !personal.isEmpty else { return widget.events }
        func text(_ date: Date) -> String { "\(SchoolCalendar.key(date))T\(SchoolCalendar.time(date))" }
        let entries = personal.map {
            PocketCalendarEntry(id: $0.id, title: $0.title, start: text($0.start), endExclusive: text($0.end),
                                isAllDay: $0.isAllDay, location: $0.location)
        }
        return PocketCampusStore.shared.homeEvents(
            clock: model.clock, limit: widget.shown, maxEventDurationDays: widget.maxEventDurationDays, extra: entries
        ).map { row in
            guard row.id.hasPrefix(CalendarItem.personalPrefix) else { return row }
            return PocketEventRow(id: row.id, monthText: row.monthText, dayText: row.dayText, title: row.title,
                                  subtitle: row.subtitle + " · 個人", isOngoing: row.isOngoing)
        }
    }
}
