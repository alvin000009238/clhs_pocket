import UIKit

/// Typed entry points for widgets, notifications and `clhspocket://` URLs.
///
/// A link only names a destination. It never carries identifiers or content,
/// and protected destinations still pass through the shell's sign-in gate.
enum PocketDeepLink: String, CaseIterable, Sendable {
    case home, schedule, grades, campus, announcements, calendar

    static let scheme = "clhspocket"

    init?(url: URL) {
        guard url.scheme?.lowercased() == Self.scheme,
              let host = url.host()?.lowercased(),
              url.path.isEmpty || url.path == "/",
              url.query == nil, url.fragment == nil, url.user == nil, url.port == nil,
              let link = PocketDeepLink(rawValue: host) else { return nil }
        self = link
    }

    var url: URL { URL(string: "\(Self.scheme)://\(rawValue)")! }

    var tab: PocketTab {
        switch self {
        case .home: .home
        case .schedule: .schedule
        case .grades: .grades
        case .campus, .announcements, .calendar: .campus
        }
    }

    var route: PocketRoute? {
        switch self {
        case .announcements: .announcements
        case .calendar: .calendar
        default: nil
        }
    }
}

extension AppModel {
    /// Onboarding is never skipped by an external link.
    func open(_ link: PocketDeepLink) {
        guard hasCompletedOnboarding else { return }
        Self.dismissPresentedSheets()
        showingPersonal = false
        showingDashboardEditor = false
        selectedTab = link.tab
        paths[link.tab] = link.route.map { [$0] } ?? []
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
