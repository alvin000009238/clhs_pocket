import Foundation

enum PocketIntentPrivacy {
    private static let policyKey = "platform.surfacePrivacy.v1"
    static let lockedReply = "開啟 App 查看"
    static var appGroupDefaults: UserDefaults? { UserDefaults(suiteName: PocketPlatformID.appGroup) }

    static func publish(restricted: Bool, locked: Bool = false, defaults: UserDefaults? = appGroupDefaults) {
        defaults?.set(!(restricted || locked), forKey: policyKey)
    }

    static func isRestricted(defaults: UserDefaults? = appGroupDefaults) -> Bool {
        defaults?.object(forKey: policyKey) as? Bool != true
    }

    static func schedule(from store: ScheduleSnapshotStore, defaults: UserDefaults? = appGroupDefaults) -> ScheduleSnapshot? {
        guard !isRestricted(defaults: defaults) else { return nil }
        return store.loadAuthorized()
    }
}
