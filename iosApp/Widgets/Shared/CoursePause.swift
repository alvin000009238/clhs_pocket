import AppIntents
import Foundation
import WidgetKit

/// 「今日暫停課程提醒」 state that the Control Center toggle can read: the instant the pause
/// ends, mirrored into App Group defaults by the app. It holds no lesson data or identity.
enum CoursePause {
    static let key = "platform.coursePausedUntilMillis"
    static let controlKind = "PocketCoursePauseControl"
    static let openScheduleControlKind = "PocketOpenScheduleControl"

    static var defaults: UserDefaults? { UserDefaults(suiteName: PocketPlatformID.appGroup) }

    static func isPaused(at date: Date = Date(), defaults: UserDefaults? = defaults) -> Bool {
        guard let defaults else { return false }
        return date.timeIntervalSince1970 * 1000 < defaults.double(forKey: key)
    }
}

/// Installed by the app at launch. The pause intent always runs in the app's process
/// (`LiveActivityIntent`), where the app removes today's reminders and ends the Live Activity.
@MainActor
enum CoursePauseHandler {
    static var apply: ((Bool) async -> Void)?
    /// Installed by the app: routes to 課表 through the app's own link handling and App Lock.
    static var openSchedule: (() -> Void)?
}

/// 「暫停一日」 on the Live Activity and the Control Center toggle. It never reads credentials
/// or calls the school: the app only reschedules its own local reminders.
struct SetCoursePauseIntent: SetValueIntent, LiveActivityIntent {
    static let title: LocalizedStringResource = "今日暫停課程提醒"
    static let description = IntentDescription("今天不再提醒上課，並結束課程即時動態；午夜自動恢復。")
    static let isDiscoverable = false
    /// Like the notification's 暫停一日 action, it needs an unlocked device.
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: "暫停")
    var value: Bool

    init() {}

    init(value: Bool) {
        self.value = value
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        await CoursePauseHandler.apply?(value)
        ControlCenter.shared.reloadControls(ofKind: CoursePause.controlKind)
        return .result()
    }
}

/// 「開啟課表」 for Control Center; it opens the same link as the widget.
struct OpenScheduleControlIntent: AppIntent {
    static let title: LocalizedStringResource = "開啟課表"
    static let isDiscoverable = false
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        CoursePauseHandler.openSchedule?()
        return .result()
    }
}
