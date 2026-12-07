import UIKit

/// Home Screen Quick Actions, declared in Info.plist (`UIApplicationShortcutItems`) and routed
/// through the same link router as `clhspocket://` URLs.
enum PocketQuickAction: String, CaseIterable {
    case schedule = "com.clhs.pocket.ios.quick.schedule"
    case announcements = "com.clhs.pocket.ios.quick.announcements"
    case calendar = "com.clhs.pocket.ios.quick.calendar"
    case newPersonalEvent = "com.clhs.pocket.ios.quick.new-event"

    var link: PocketDeepLink {
        switch self {
        case .schedule: .schedule
        case .announcements: .announcements
        case .calendar: .calendar
        case .newPersonalEvent: .newPersonalEvent
        }
    }
}

/// Receives Quick Actions for the SwiftUI scene, on a cold launch and while running.
final class PocketSceneDelegate: NSObject, UIWindowSceneDelegate {
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        if let item = connectionOptions.shortcutItem { _ = Self.handle(item) }
    }

    func windowScene(
        _ windowScene: UIWindowScene, performActionFor shortcutItem: UIApplicationShortcutItem,
        completionHandler: @escaping (Bool) -> Void
    ) {
        completionHandler(Self.handle(shortcutItem))
    }

    @discardableResult
    static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard let action = PocketQuickAction(rawValue: item.type) else { return false }
        PocketPlatformCoordinator.shared.handle(url: action.link.url)
        return true
    }
}
