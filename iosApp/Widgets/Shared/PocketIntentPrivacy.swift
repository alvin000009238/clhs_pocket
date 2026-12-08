import Foundation

enum PocketIntentPrivacy {
    private static let policyKey = "platform.surfacePrivacy.v1"
    private static let scheduleAllowedKey = "platform.scheduleAllowed.v1"
    static let lockedReply = "開啟 App 查看"
    static var appGroupDefaults: UserDefaults? { UserDefaults(suiteName: PocketPlatformID.appGroup) }

    static func publish(restricted: Bool, locked: Bool = false, scheduleBlocked: Bool = false,
                        defaults: UserDefaults? = appGroupDefaults) {
        defaults?.set(!scheduleBlocked, forKey: scheduleAllowedKey)
        defaults?.set(!(restricted || locked || scheduleBlocked), forKey: policyKey)
    }

    static func isRestricted(defaults: UserDefaults? = appGroupDefaults) -> Bool {
        !allowsSchedule(defaults: defaults) || defaults?.object(forKey: policyKey) as? Bool != true
    }

    static func allowsSchedule(defaults: UserDefaults? = appGroupDefaults) -> Bool {
        defaults?.object(forKey: scheduleAllowedKey) as? Bool == true
    }

    static func widgetGlance(_ glance: ScheduleGlance, authority: ScheduleSnapshotAuthority?, store: ScheduleSnapshotStore,
                             defaults: UserDefaults? = appGroupDefaults) -> ScheduleGlance {
        guard let authority, let current = widgetSnapshot(from: store, defaults: defaults)?.authority,
              current == authority else { return ScheduleGlance(state: .empty, date: glance.date) }
        return isRestricted(defaults: defaults) ? glance.withoutTeachers() : glance
    }

    static func widgetSnapshot(from store: ScheduleSnapshotStore, defaults: UserDefaults? = appGroupDefaults)
        -> (snapshot: ScheduleSnapshot, authority: ScheduleSnapshotAuthority)? {
        guard allowsSchedule(defaults: defaults) else { return nil }
        return store.loadAuthorizedSnapshot()
    }
}
