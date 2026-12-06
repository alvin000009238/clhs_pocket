import UIKit

/// Typed entry points for widgets, notifications, Quick Actions, App Intents, Spotlight and
/// `clhspocket://` URLs.
///
/// A link names a destination and at most one opaque identifier (an announcement id or an exam
/// value); it never carries content. Protected destinations still pass through the app lock and
/// the shell's sign-in gate.
enum PocketDeepLink: Hashable, Sendable {
    case home, schedule, grades, campus, announcements, calendar
    /// `clhspocket://announcement/<id>`
    case announcement(String)
    /// `clhspocket://grades/<examValue>`
    case exam(String)
    /// `clhspocket://calendar/new`: 行事曆 with the new personal event editor open.
    case newPersonalEvent

    static let scheme = "clhspocket"

    /// Destinations without an identifier.
    static let allCases: [PocketDeepLink] = [.home, .schedule, .grades, .campus, .announcements, .calendar, .newPersonalEvent]

    private static let bareHosts: [String: PocketDeepLink] = [
        "home": .home, "schedule": .schedule, "grades": .grades, "campus": .campus,
        "announcements": .announcements, "calendar": .calendar,
    ]

    /// Identifiers are opaque school keys: letters, digits, `_` and `-`, at most 64 characters.
    static func isValidIdentifier(_ text: String) -> Bool {
        !text.isEmpty && text.count <= 64 && text.unicodeScalars.allSatisfy {
            ($0.isASCII && CharacterSet.alphanumerics.contains($0)) || $0 == "_" || $0 == "-"
        }
    }

    /// An exam key: a bare exam code, or "<term>|<exam>" as the grade data names it.
    static func isValidExamKey(_ text: String) -> Bool {
        let parts = text.split(separator: "|", omittingEmptySubsequences: false)
        return parts.count <= 2 && text.count <= 64 && parts.allSatisfy { isValidIdentifier(String($0)) }
    }

    init?(url: URL) {
        guard url.scheme?.lowercased() == Self.scheme,
              let host = url.host()?.lowercased(),
              url.query == nil, url.fragment == nil, url.user == nil, url.password == nil, url.port == nil else { return nil }
        let segments = url.path.split(separator: "/", omittingEmptySubsequences: true).map(String.init)
        switch (host, segments.count) {
        case (_, 0):
            guard let link = Self.bareHosts[host] else { return nil }
            self = link
        case ("announcement", 1) where Self.isValidIdentifier(segments[0]):
            self = .announcement(segments[0])
        case ("grades", 1) where Self.isValidExamKey(segments[0]):
            self = .exam(segments[0])
        case ("calendar", 1) where segments[0].lowercased() == "new":
            self = .newPersonalEvent
        default:
            return nil
        }
    }

    /// The stored form of a link: its URL, or a bare host name written by an earlier version.
    init?(stored text: String) {
        if let url = URL(string: text), url.scheme != nil {
            self.init(url: url)
        } else if let link = Self.bareHosts[text] {
            self = link
        } else {
            return nil
        }
    }

    var url: URL {
        let path = switch self {
        case .home: "home"
        case .schedule: "schedule"
        case .grades: "grades"
        case .campus: "campus"
        case .announcements: "announcements"
        case .calendar: "calendar"
        case .announcement(let id): "announcement/\(id)"
        case .exam(let exam): "grades/\(exam.replacingOccurrences(of: "|", with: "%7C"))"
        case .newPersonalEvent: "calendar/new"
        }
        return URL(string: "\(Self.scheme)://\(path)")!
    }

    var tab: PocketTab {
        switch self {
        case .home: .home
        case .schedule: .schedule
        case .grades, .exam: .grades
        case .campus, .announcements, .calendar, .announcement, .newPersonalEvent: .campus
        }
    }

    /// The stack opened on `tab`, root first.
    var routes: [PocketRoute] {
        switch self {
        case .announcements: [.announcements]
        case .announcement(let id): [.announcements, .announcement(id)]
        case .calendar, .newPersonalEvent: [.calendar]
        default: []
        }
    }

    var route: PocketRoute? { routes.last }
}

extension AppModel {
    /// Onboarding is never skipped by an external link.
    func open(_ link: PocketDeepLink) {
        guard hasCompletedOnboarding else { return }
        // Closing the editor would lose its draft, so it asks first and opens the link only on 捨棄變更.
        if unsavedEditor != nil {
            heldLink = link
            return
        }
        Self.dismissPresentedSheets()
        showingPersonal = false
        showingDashboardEditor = false
        selectedTab = link.tab
        paths[link.tab] = link.routes
        switch link {
        case .exam(let exam): focusGrades(on: exam)
        case .newPersonalEvent: requestPersonalEvent(PocketPlatformCoordinator.shared.takePersonalEventPrefill() ?? PersonalEventPrefill())
        default: break
        }
        // After this update, so the closed editor can be presented again.
        Task { reopenDashboardEditorIfNeeded() }
    }

    /// Closes every sheet, popover and cover in the app's own windows, whichever page presented it,
    /// so a link never lands on a destination that is still covered. Unsaved work survives on its
    /// own: the home editor keeps its draft and reopens on 首頁, as Android keeps Overview editing.
    /// The privacy shield's window sits above `.normal` and is left alone.
    static func dismissPresentedSheets() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows where window.windowLevel == .normal {
                guard let root = window.rootViewController, root.presentedViewController != nil else { continue }
                root.dismiss(animated: false)
            }
        }
    }
}

/// What 新增個人行程 opens with: from Siri or Shortcuts a title and day, from a Quick Action nothing.
struct PersonalEventPrefill: Equatable, Sendable {
    var title = ""
    var day: Date?
}
