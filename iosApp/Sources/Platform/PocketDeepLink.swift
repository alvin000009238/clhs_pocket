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
        selectedTab = link.tab
        paths[link.tab] = link.route.map { [$0] } ?? []
    }

    /// Closes the sheets, popovers and covers in the app's own windows, whichever page presented
    /// them, so a link lands on an uncovered destination. A sheet guarding unsaved changes
    /// (`interactiveDismissDisabled`, such as the home editor with a draft) stays open with what it
    /// presented closed, so its save prompt decides; the destination is waiting underneath, as
    /// Android keeps Overview editing when a notification switches pages. The privacy shield's
    /// window sits above `.normal` and is left alone.
    static func dismissPresentedSheets() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows where window.windowLevel == .normal {
                guard var keep = window.rootViewController else { continue }
                while let presented = keep.presentedViewController, presented.isModalInPresentation {
                    keep = presented
                }
                if keep.presentedViewController != nil { keep.dismiss(animated: false) }
            }
        }
    }
}
