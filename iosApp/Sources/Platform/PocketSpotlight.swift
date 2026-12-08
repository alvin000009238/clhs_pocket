import CoreSpotlight
import SwiftUI
import UniformTypeIdentifiers

/// Spotlight holds only public, non-personal entries: app screens, school calendar events and the
/// titles from the public announcement list. Grades, attendance, merits and personal events are
/// never indexed. Everything is removed on sign-out, account switch and 刪除所有資料.
enum PocketSpotlight {
    static let screenActivityType = "com.clhs.pocket.ios.screen"
    static let linkKey = "link"

    enum Domain: String, CaseIterable {
        case screens = "com.clhs.pocket.ios.screens"
        case calendar = "com.clhs.pocket.ios.calendar"
        case announcements = "com.clhs.pocket.ios.announcements"
    }

    struct Entry: Equatable {
        var id: String
        var domain: Domain
        var title: String
        var detail: String
        var keywords: [String] = []
        var date: Date?
    }

    /// Entries for screens that hold no student data themselves.
    static let screens: [Entry] = [
        Entry(id: PocketDeepLink.schedule.url.absoluteString, domain: .screens, title: "課表", detail: "壢中 Pocket", keywords: ["課表", "上課"]),
        Entry(id: PocketDeepLink.grades.url.absoluteString, domain: .screens, title: "成績", detail: "壢中 Pocket", keywords: ["成績", "段考"]),
        Entry(id: PocketDeepLink.announcements.url.absoluteString, domain: .screens, title: "公告", detail: "壢中 Pocket", keywords: ["公告", "校園"]),
        Entry(id: PocketDeepLink.calendar.url.absoluteString, domain: .screens, title: "行事曆", detail: "壢中 Pocket", keywords: ["行事曆", "活動"]),
        Entry(id: PocketDeepLink.newPersonalEvent.url.absoluteString, domain: .screens, title: "新增個人行程", detail: "壢中 Pocket", keywords: ["行程", "新增"]),
    ]

    /// School events from a month ago to half a year ahead; personal events are left out.
    static func calendarEntries(_ items: [CalendarItem], now: Date) -> [Entry] {
        let from = now.addingTimeInterval(-30 * 86_400), until = now.addingTimeInterval(183 * 86_400)
        return items
            .filter { $0.source == .school && $0.end > from && $0.start < until }
            .map { item in
                let day = item.start.formatted(.dateTime.locale(Locale(identifier: "zh_Hant_TW")).month().day().weekday())
                return Entry(
                    id: "event:\(item.sourceId)", domain: .calendar, title: item.title,
                    detail: [day, item.location].compactMap { $0 }.joined(separator: " · "), keywords: ["行事曆"], date: item.start
                )
            }
    }

    static func announcementEntry(id: String, title: String) -> Entry? {
        guard PocketDeepLink.isValidIdentifier(id), !title.isEmpty else { return nil }
        return Entry(id: PocketDeepLink.announcement(id).url.absoluteString, domain: .announcements, title: title, detail: "公告", keywords: ["公告"])
    }

    /// Where an indexed entry opens.
    static func link(forIdentifier id: String) -> PocketDeepLink? {
        if id.hasPrefix("event:") { return .calendar }
        return URL(string: id).flatMap(PocketDeepLink.init(url:))
    }

    // MARK: Index

    private static var index: CSSearchableIndex { .default() }

    @MainActor private static let mutations = SpotlightMutations()

    @MainActor static func replace(_ domain: Domain, with entries: [Entry]) {
        guard CSSearchableIndex.isIndexingAvailable() else { return }
        let items = entries.map(item)
        mutations.replace { isCurrent in
            try await index.deleteSearchableItems(withDomainIdentifiers: [domain.rawValue])
            guard isCurrent(), !items.isEmpty else { return }
            try await index.indexSearchableItems(items)
        }
    }

    /// Throws when Spotlight did not confirm the deletion, so cleanup is never reported as done.
    @MainActor static func removeAll() async throws {
        guard CSSearchableIndex.isIndexingAvailable() else { return }
        try await mutations.clear { try await index.deleteAllSearchableItems() }
    }

    private static func item(_ entry: Entry) -> CSSearchableItem {
        let attributes = CSSearchableItemAttributeSet(contentType: .content)
        attributes.title = entry.title
        attributes.contentDescription = entry.detail
        attributes.keywords = entry.keywords
        if let date = entry.date { attributes.startDate = date }
        let item = CSSearchableItem(uniqueIdentifier: entry.id, domainIdentifier: entry.domain.rawValue, attributeSet: attributes)
        // School events end; nothing indexed stays past a semester.
        item.expirationDate = Date().addingTimeInterval(183 * 86_400)
        return item
    }
}

@MainActor
final class SpotlightMutations {
    enum ClearTimeout: Int, CustomNSError {
        case waitingForEarlierMutations = 1
        case waitingForDeletionConfirmation = 2

        var errorCode: Int { rawValue }
    }

    private var generation = 0
    private var tail: Task<Void, Never>?
    private var clearsInProgress = 0

    func replace(_ work: @escaping @MainActor (@MainActor () -> Bool) async throws -> Void) {
        guard clearsInProgress == 0 else { return }
        let revision = generation
        let previous = tail
        tail = Task {
            await previous?.value
            guard revision == generation else { return }
            try? await work { revision == self.generation }
        }
    }

    func clear(timeout: Duration = .seconds(20), _ work: @escaping @MainActor () async throws -> Void) async throws {
        generation += 1
        clearsInProgress += 1
        let previous = tail
        var deletionStarted = false
        let task = Task {
            defer { clearsInProgress -= 1 }
            await previous?.value
            deletionStarted = true
            try await work()
        }
        tail = Task { _ = await task.result }
        let (results, signal) = AsyncStream<Result<Void, Error>>.makeStream(bufferingPolicy: .bufferingOldest(1))
        Task {
            signal.yield(await task.result)
            signal.finish()
        }
        let deadline = Task {
            do { try await Task.sleep(for: timeout) } catch { return }
            signal.yield(.failure(deletionStarted
                ? ClearTimeout.waitingForDeletionConfirmation
                : ClearTimeout.waitingForEarlierMutations))
            signal.finish()
        }
        defer { deadline.cancel() }
        for await result in results {
            return try result.get()
        }
        throw CancellationError()
    }
}

extension View {
    /// Advertises the visible tab for Handoff and Siri suggestions; never for search, which the
    /// index above covers, and never with student data.
    func pocketScreenActivity(_ tab: PocketTab, isActive: Bool) -> some View {
        userActivity(PocketSpotlight.screenActivityType, isActive: isActive) { activity in
            let link: PocketDeepLink = switch tab {
            case .home: .home
            case .schedule: .schedule
            case .grades: .grades
            case .campus: .campus
            }
            activity.title = tab.title
            activity.userInfo = [PocketSpotlight.linkKey: link.url.absoluteString]
            activity.isEligibleForHandoff = true
            activity.isEligibleForPrediction = true
            activity.isEligibleForSearch = false
            activity.targetContentIdentifier = link.url.absoluteString
        }
    }
}
