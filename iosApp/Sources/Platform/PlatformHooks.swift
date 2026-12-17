import CoreSpotlight
import SwiftUI

extension View {
    /// The app shell's single hook into widgets, notifications, the Live
    /// Activity, background refresh and deep links.
    func pocketPlatform(_ model: AppModel) -> some View {
        modifier(PocketPlatformHook(model: model))
    }
}

private struct PocketPlatformHook: ViewModifier {
    let model: AppModel
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            .onOpenURL { PocketPlatformCoordinator.shared.handle(url: $0) }
            .onContinueUserActivity(CSSearchableItemActionType) { activity in
                guard let id = activity.userInfo?[CSSearchableItemActivityIdentifier] as? String,
                      let link = PocketSpotlight.link(forIdentifier: id) else { return }
                PocketPlatformCoordinator.shared.handle(url: link.url)
            }
            .onContinueUserActivity(PocketSpotlight.screenActivityType) { activity in
                guard let text = activity.userInfo?[PocketSpotlight.linkKey] as? String, let url = URL(string: text) else { return }
                PocketPlatformCoordinator.shared.handle(url: url)
            }
            .onChange(of: model.lock.generation, initial: true) { _, _ in
                PocketPlatformCoordinator.shared.updateSurfacePrivacy(restricted: model.lock.isEnabled || model.lock.isLocked || model.hasPendingCleanup)
            }
            .task(id: model.didFinishStartup && scenePhase == .active && !model.lock.isLocked && !model.hasPendingCleanup ? model.calendarItems : nil) {
                guard model.didFinishStartup, scenePhase == .active, !model.lock.isLocked, !model.hasPendingCleanup else { return }
                PocketSpotlight.replace(.screens, with: PocketSpotlight.screens)
                PocketSpotlight.replace(.calendar, with: PocketSpotlight.calendarEntries(model.calendarItems, now: model.now))
            }
            .task {
                PocketPlatformCoordinator.shared.openLink = { [weak model] in model?.open($0) }
            }
            // Runs on launch, on every return to the foreground, on sign-in or sign-out, and when
            // the timetable the snapshot is built from arrives or changes.
            .onChange(of: model.lock.isLocked) { PocketPlatformCoordinator.shared.flushPendingLink() }
            .task(id: RefreshTrigger(
                ready: model.didFinishStartup, active: scenePhase == .active, signedIn: model.isSignedIn, schedule: model.live?.scheduleRevision ?? 0,
                locked: model.lock.isLocked, cleanupPending: model.hasPendingCleanup, restored: model.live?.restoreSettled ?? true,
                authorization: model.account?.session?.authorizationId
            )) {
                guard model.didFinishStartup, !model.hasPendingCleanup else { return }
                guard scenePhase == .active else {
                    PocketPlatformCoordinator.shared.scheduleBackgroundRefresh()
                    return
                }
                if model.lock.isLocked {
                    await PocketPlatformCoordinator.shared.refresh()
                    return
                }
                // Before the stored session has been read, not being signed in is unknown, not a
                // sign-out: clearing now would drop delivered alerts and an active「暫停一日」.
                guard model.isSignedIn || (model.live?.restoreSettled ?? true) else { return }
                await PocketPlatformCoordinator.shared.sessionChanged(
                    signedIn: model.isSignedIn, authorization: model.account?.session?.authorizationId
                )
            }
    }

    private struct RefreshTrigger: Equatable {
        let ready: Bool
        let active: Bool
        let signedIn: Bool
        let schedule: Int
        let locked: Bool
        let cleanupPending: Bool
        let restored: Bool
        let authorization: String?
    }
}
