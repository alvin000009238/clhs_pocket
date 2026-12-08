import LocalAuthentication
import Observation
import SwiftUI

/// What the device can use to unlock the app.
enum AppLockMethod: Equatable, Sendable {
    case faceID, touchID, opticID, passcode
    /// No passcode is set, so the device cannot authenticate its owner at all.
    case unavailable

    var title: String {
        switch self {
        case .faceID: "Face ID"
        case .touchID: "Touch ID"
        case .opticID: "Optic ID"
        case .passcode, .unavailable: "裝置密碼"
        }
    }

    var systemImage: String {
        switch self {
        case .faceID: "faceid"
        case .touchID: "touchid"
        case .opticID: "opticid"
        case .passcode, .unavailable: "lock.fill"
        }
    }
}

enum AppLockOutcome: Equatable, Sendable {
    case success
    /// The user dismissed the prompt or the system interrupted it; not an error worth showing.
    case cancelled
    case failed
    case unavailable
}

/// Device-owner authentication, replaceable in tests.
protocol DeviceAuthenticating: Sendable {
    func method() -> AppLockMethod
    func authenticate(reason: String) async -> AppLockOutcome
}

/// Face ID / Touch ID with the device passcode as fallback (`.deviceOwnerAuthentication`).
/// The app has no PIN of its own: the passcode fallback is the device passcode.
struct SystemDeviceAuthenticator: DeviceAuthenticating {
    func method() -> AppLockMethod {
        let context = LAContext()
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { return .unavailable }
        guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) else { return .passcode }
        switch context.biometryType {
        case .faceID: return .faceID
        case .touchID: return .touchID
        case .opticID: return .opticID
        default: return .passcode
        }
    }

    func authenticate(reason: String) async -> AppLockOutcome {
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else { return .unavailable }
        do {
            return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) ? .success : .failed
        } catch let error as LAError {
            switch error.code {
            case .userCancel, .appCancel, .systemCancel: return .cancelled
            case .passcodeNotSet: return .unavailable
            default: return .failed
            }
        } catch {
            return .failed
        }
    }
}

/// App lock state. Content is hidden whenever `isLocked` is true.
///
/// With the lock enabled the app starts locked and locks again as soon as it enters the background,
/// so nothing is visible when it is reopened or shown in the app switcher. The lock is never released
/// by anything other than a successful device-owner authentication.
@MainActor
@Observable
final class AppLockController {
    private(set) var generation: UInt64 = 0
    @ObservationIgnored var invalidatePrivateWork: (@MainActor () -> Void)?

    private func advanceGeneration() {
        generation &+= 1
        invalidatePrivateWork?()
    }
    private(set) var isEnabled: Bool
    private(set) var isLocked: Bool
    private(set) var isAuthenticating = false
    /// zh-TW message for the lock screen after a failed attempt.
    private(set) var message: String?
    private(set) var method: AppLockMethod

    @ObservationIgnored private let authenticator: DeviceAuthenticating
    /// The system prompt makes the scene inactive and active again, so prompting on every
    /// activation would ask again the moment a prompt is cancelled or fails. The app asks by
    /// itself once per lock (cold start, return from the background); after that the lock
    /// screen's button asks.
    @ObservationIgnored private var promptsOnActivation: Bool
    /// The prompt in flight; everyone who asks while it is up waits for the same answer.
    @ObservationIgnored private var unlocking: Task<Void, Never>?

    /// Stores the setting; false when it could not be stored. The controller changes state only
    /// after this succeeds, so a lock that could not be recorded as off stays on.
    @ObservationIgnored private let persist: @MainActor (Bool) -> Bool

    init(
        isEnabled: Bool, authenticator: DeviceAuthenticating = SystemDeviceAuthenticator(),
        persist: @escaping @MainActor (Bool) -> Bool = { _ in true }
    ) {
        self.authenticator = authenticator
        self.persist = persist
        self.isEnabled = isEnabled
        isLocked = isEnabled
        promptsOnActivation = isEnabled
        method = authenticator.method()
    }

    /// Re-reads the available method, e.g. after the user set a passcode in Settings.
    func refreshMethod() { method = authenticator.method() }

    /// Call when the scene becomes active. Prompts at most once for each time the app locked.
    func sceneBecameActive() async {
        guard isLocked, promptsOnActivation else { return }
        if let unlocking { await unlocking.value }
        guard isLocked, promptsOnActivation else { return }
        promptsOnActivation = false
        await unlock()
    }

    /// Asks for authentication and unlocks only on success. Callers that arrive while a prompt is
    /// showing wait for its result instead of returning early with the lock still closed.
    func unlock() async {
        if let unlocking { return await unlocking.value }
        guard isLocked, !isAuthenticating else { return }
        let attempt = Task { await authenticateToUnlock() }
        unlocking = attempt
        await attempt.value
        unlocking = nil
    }

    private func authenticateToUnlock() async {
        isAuthenticating = true
        defer { isAuthenticating = false }
        method = authenticator.method()
        let attemptGeneration = generation
        let outcome = await authenticator.authenticate(reason: "解鎖壢中 Pocket 以查看你的校園資料")
        guard attemptGeneration == generation else { return }
        switch outcome {
        case .success:
            isLocked = false
            message = nil
        case .cancelled:
            message = nil
        case .failed:
            message = "驗證失敗，請再試一次"
        case .unavailable:
            message = "這部裝置尚未設定密碼。請到「設定」設定裝置密碼後再解鎖。"
        }
    }

    /// Turns the lock on or off. Either change requires a successful authentication first, so the
    /// lock cannot be removed by someone who merely holds the unlocked phone.
    /// - Returns: whether the setting changed; persist `isEnabled` only then.
    func setEnabled(_ enabled: Bool) async -> Bool {
        guard enabled != isEnabled, !isAuthenticating else { return false }
        isAuthenticating = true
        defer { isAuthenticating = false }
        method = authenticator.method()
        let reason = enabled ? "啟用 App 鎖定" : "關閉 App 鎖定"
        let attemptGeneration = generation
        guard await authenticator.authenticate(reason: reason) == .success,
              attemptGeneration == generation else { return false }
        // Fail closed: without a stored answer the lock keeps its current state. Reporting it as
        // off while the Keychain still says on (or the reverse) would leave the two disagreeing.
        guard persist(enabled) else { return false }
        advanceGeneration()
        isEnabled = enabled
        isLocked = false
        message = nil
        return true
    }

    func scenePhaseChanged(to phase: ScenePhase) {
        guard phase == .background else { return }
        if isEnabled { lockNow() }
        else if isAuthenticating { advanceGeneration() }
    }

    /// Locks immediately, for example after logout or when a notification opens protected content.
    func lockNow() {
        guard isEnabled else { return }
        advanceGeneration()
        isLocked = true
        promptsOnActivation = true
        message = nil
    }
}
