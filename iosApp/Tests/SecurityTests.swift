@preconcurrency import PocketShared
import SwiftUI
import Security
import WebKit
import XCTest
@testable import CLHSPocket

private final class FakeAuthenticator: DeviceAuthenticating, @unchecked Sendable {
    nonisolated(unsafe) var outcome: AppLockOutcome = .success
    nonisolated(unsafe) var available: AppLockMethod = .faceID
    nonisolated(unsafe) var prompts = 0
    nonisolated(unsafe) var delay: Duration?

    func method() -> AppLockMethod { available }

    func authenticate(reason: String) async -> AppLockOutcome {
        prompts += 1
        if let delay { try? await Task.sleep(for: delay) }
        return outcome
    }
}

private final class MemorySecureStore: NSObject, SecureStore, @unchecked Sendable {
    nonisolated(unsafe) var values: [String: String] = [:]
    nonisolated(unsafe) var failing = false

    func read(key: String) -> StoreResult {
        if failing { return .companion.failure(message: "locked") }
        return values[key].map { .companion.value(text: $0, modifiedAtEpochMillis: 0) } ?? .companion.ok()
    }

    func write(key: String, value: String) -> StoreResult {
        if failing { return .companion.failure(message: "locked") }
        values[key] = value
        return .companion.ok()
    }

    func delete(key: String) -> StoreResult {
        values[key] = nil
        return .companion.ok()
    }
}

final class GradeCheckBaselineTests: XCTestCase {
    func testBaselineSurvivesARestartAndBelongsToOneSignIn() throws {
        let suite = "GradeCheckBaselineTests"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defaults.removePersistentDomain(forName: suite)
        defer { defaults.removePersistentDomain(forName: suite) }

        XCTAssertNil(GradeCheckBaseline(defaults: defaults).exams(authorizationId: "sign-in-1"), "no check completed yet")
        GradeCheckBaseline(defaults: defaults).save(exams: [], authorizationId: "sign-in-1")
        // A new instance stands for the next launch; a confirmed empty list is still a baseline.
        XCTAssertEqual(GradeCheckBaseline(defaults: defaults).exams(authorizationId: "sign-in-1"), [])
        GradeCheckBaseline(defaults: defaults).save(exams: ["114_1|1"], authorizationId: "sign-in-1")
        XCTAssertEqual(GradeCheckBaseline(defaults: defaults).exams(authorizationId: "sign-in-1"), ["114_1|1"])

        XCTAssertNil(GradeCheckBaseline(defaults: defaults).exams(authorizationId: "sign-in-2"), "another sign-in starts over")
        XCTAssertFalse("\(defaults.dictionaryRepresentation())".contains("sign-in-1"), "the authorization id itself is not stored")
        GradeCheckBaseline(defaults: defaults).clear()
        XCTAssertNil(GradeCheckBaseline(defaults: defaults).exams(authorizationId: "sign-in-1"))
    }
}

final class AppLockSettingTests: XCTestCase {
    private let suite = "AppLockSettingTests"
    private var defaults: UserDefaults!

    override func setUp() {
        defaults = UserDefaults(suiteName: suite)
        defaults.removePersistentDomain(forName: suite)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suite)
    }

    func testLockStaysOnWhenThePreferencesAreClearedOrOverridden() {
        let secure = MemorySecureStore()
        let setting = AppLockSetting(defaults: defaults, secure: secure)
        XCTAssertFalse(setting.isEnabled)
        XCTAssertTrue(setting.set(true))
        XCTAssertTrue(setting.isEnabled)

        defaults.removePersistentDomain(forName: suite)
        XCTAssertTrue(setting.isEnabled, "clearing the preferences must not switch the lock off")
        defaults.set(false, forKey: AppLockSetting.defaultsKey)
        XCTAssertTrue(setting.isEnabled, "a preference override must not switch the lock off")

        XCTAssertTrue(setting.set(false))
        XCTAssertFalse(setting.isEnabled)
    }

    func testUnreadableKeychainCountsAsLockedAndFailedWriteKeepsTheOldValue() {
        let secure = MemorySecureStore()
        let setting = AppLockSetting(defaults: defaults, secure: secure)
        XCTAssertTrue(setting.set(true))
        secure.failing = true
        XCTAssertTrue(setting.isEnabled)
        XCTAssertFalse(setting.set(false), "the lock cannot be switched off without updating the Keychain")
        secure.failing = false
        XCTAssertTrue(setting.isEnabled)
    }

    func testLaunchArgumentOverridesCanBeIgnored() {
        let standard = UserDefaults.standard
        let saved = standard.volatileDomain(forName: UserDefaults.argumentDomain)
        defer { standard.setVolatileDomain(saved, forName: UserDefaults.argumentDomain) }
        standard.setVolatileDomain(["appLockEnabled": "NO", "lockAuth": "succeed"], forName: UserDefaults.argumentDomain)
        XCTAssertEqual(standard.string(forKey: "lockAuth"), "succeed")

        PocketLaunch.ignoreLaunchArguments(in: standard)
        XCTAssertNil(standard.string(forKey: "lockAuth"))
        XCTAssertNil(standard.volatileDomain(forName: UserDefaults.argumentDomain)["appLockEnabled"])
    }
}

@MainActor
final class AppLockControllerTests: XCTestCase {
    func testPrivateExportsRejectLateWritesAfterCleanup() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let exports = PrivateExports(directory: directory)
        let file = try exports.write("demo.pdf", data: Data("demo".utf8))
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        #if !targetEnvironment(simulator)
        XCTAssertEqual(try FileManager.default.attributesOfItem(atPath: file.path)[.protectionKey] as? FileProtectionType, .complete)
        #endif
        XCTAssertEqual(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)

        let starting = expectation(description: "export started")
        _ = exports.run { generation in
            starting.fulfill()
            do { try await Task.sleep(for: .seconds(30)) } catch { }
            do {
                _ = try exports.write("late.csv", generation: generation, data: Data())
                XCTFail("a cancelled export recreated a file")
            } catch is CancellationError {
            } catch {
                XCTFail("unexpected export error: \(error)")
            }
        }
        await fulfillment(of: [starting], timeout: 2)
        try await exports.clear()
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path))
    }
    func testAuthenticationCompletionAfterBackgroundCannotUnlock() async {
        let authenticator = FakeAuthenticator()
        authenticator.delay = .milliseconds(100)
        let lock = AppLockController(isEnabled: true, authenticator: authenticator)
        let attempt = Task { await lock.unlock() }
        while !lock.isAuthenticating { await Task.yield() }
        lock.scenePhaseChanged(to: .background)
        await attempt.value
        XCTAssertTrue(lock.isLocked)
        await lock.sceneBecameActive()
        XCTAssertFalse(lock.isLocked)
    }
    /// A notification tap and the automatic prompt can ask at the same moment.
    func testConcurrentUnlockCallersShareOnePromptAndItsResult() async {
        let authenticator = FakeAuthenticator()
        authenticator.delay = .milliseconds(100)
        let lock = AppLockController(isEnabled: true, authenticator: authenticator)
        let gate = AppLockRouteGate(lock: lock)

        async let first: Void = lock.sceneBecameActive()
        async let second = gate.pass()
        let passed = await second
        await first
        XCTAssertEqual(authenticator.prompts, 1)
        XCTAssertTrue(passed, "the second caller must see the result of the prompt that was already showing")
        XCTAssertFalse(lock.isLocked)
    }

    /// The system prompt itself makes the scene inactive and then active again.
    func testCancelledPromptIsNotRepeatedWhenTheSceneBecomesActiveAgain() async {
        let authenticator = FakeAuthenticator()
        authenticator.outcome = .cancelled
        let lock = AppLockController(isEnabled: true, authenticator: authenticator)

        await lock.sceneBecameActive()
        lock.scenePhaseChanged(to: .inactive)
        lock.scenePhaseChanged(to: .active)
        await lock.sceneBecameActive()
        XCTAssertEqual(authenticator.prompts, 1, "a cancelled prompt must leave the lock screen up, not ask again")
        XCTAssertTrue(lock.isLocked)

        authenticator.outcome = .failed
        await lock.unlock()
        await lock.sceneBecameActive()
        XCTAssertEqual(authenticator.prompts, 2, "only the lock screen's button asks again")
        XCTAssertNotNil(lock.message)

        lock.scenePhaseChanged(to: .background)
        authenticator.outcome = .success
        await lock.sceneBecameActive()
        XCTAssertEqual(authenticator.prompts, 3, "returning from the background asks once more")
        XCTAssertFalse(lock.isLocked)
    }

    func testEnabledLockStartsLockedAndOpensOnlyOnSuccessfulAuthentication() async {
        let authenticator = FakeAuthenticator()
        let lock = AppLockController(isEnabled: true, authenticator: authenticator)
        XCTAssertTrue(lock.isLocked)

        authenticator.outcome = .failed
        await lock.unlock()
        XCTAssertTrue(lock.isLocked)
        XCTAssertEqual(lock.message, "驗證失敗，請再試一次")

        authenticator.outcome = .cancelled
        await lock.unlock()
        XCTAssertTrue(lock.isLocked)
        XCTAssertNil(lock.message)

        authenticator.outcome = .unavailable
        await lock.unlock()
        XCTAssertTrue(lock.isLocked, "a device without a passcode must not open the lock")
        XCTAssertNotNil(lock.message)

        authenticator.outcome = .success
        await lock.unlock()
        XCTAssertFalse(lock.isLocked)
        XCTAssertNil(lock.message)
        await lock.unlock()
        XCTAssertEqual(authenticator.prompts, 4, "an unlocked app does not prompt again")
    }

    func testLocksAgainInTheBackgroundButNotWhenMerelyInactive() async {
        let lock = AppLockController(isEnabled: true, authenticator: FakeAuthenticator())
        await lock.unlock()
        lock.scenePhaseChanged(to: .inactive)
        XCTAssertFalse(lock.isLocked)
        lock.scenePhaseChanged(to: .background)
        XCTAssertTrue(lock.isLocked)
        lock.scenePhaseChanged(to: .active)
        XCTAssertTrue(lock.isLocked, "returning to the foreground alone never unlocks")
    }

    func testDisabledLockNeverLocksAndChangingTheSettingRequiresAuthentication() async {
        let authenticator = FakeAuthenticator()
        let lock = AppLockController(isEnabled: false, authenticator: authenticator)
        lock.scenePhaseChanged(to: .background)
        lock.lockNow()
        XCTAssertFalse(lock.isLocked)

        authenticator.outcome = .failed
        let refused = await lock.setEnabled(true)
        XCTAssertFalse(refused)
        XCTAssertFalse(lock.isEnabled)
        authenticator.outcome = .success
        let enabled = await lock.setEnabled(true)
        XCTAssertTrue(enabled)
        XCTAssertTrue(lock.isEnabled)
        XCTAssertFalse(lock.isLocked)
        lock.lockNow()
        XCTAssertTrue(lock.isLocked)

        await lock.unlock()
        authenticator.outcome = .cancelled
        let kept = await lock.setEnabled(false)
        XCTAssertFalse(kept)
        XCTAssertTrue(lock.isEnabled, "the lock cannot be switched off without authenticating")
    }

    func testLockStaysOnWhenTurningItOffCannotBeStored() async {
        var stores = false
        var stored: [Bool] = []
        let lock = AppLockController(isEnabled: true, authenticator: FakeAuthenticator()) { value in
            stored.append(value)
            return stores
        }
        await lock.unlock()

        let changed = await lock.setEnabled(false)
        XCTAssertFalse(changed)
        XCTAssertTrue(lock.isEnabled, "a lock that could not be recorded as off is still on")
        lock.scenePhaseChanged(to: .background)
        XCTAssertTrue(lock.isLocked, "and it still locks")

        await lock.unlock()
        stores = true
        let off = await lock.setEnabled(false)
        XCTAssertTrue(off)
        XCTAssertFalse(lock.isEnabled)
        XCTAssertEqual(stored, [false, false])
    }
}

final class SchoolWebPolicyTests: XCTestCase {
    @MainActor
    func testWebDataCleanerDeletesStoredCookiesAndReportsKeychainFailure() async throws {
        let keychain = KeychainStore(service: UUID().uuidString)
        let cookies = SchoolWebCookies(keychain: keychain)
        defer { try? cookies.clear() }
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .name: "session", .value: "demo", .domain: "shcloud2.k12ea.gov.tw", .path: "/",
        ]))
        try cookies.save([cookie], authorization: "demo")
        XCTAssertEqual(cookies.load(authorization: "demo").count, 1)
        let cleaner = SchoolWebDataCleaner(cookies: cookies)
        let cleared: Bool = await withCheckedContinuation { continuation in
            cleaner.clear { continuation.resume(returning: $0.boolValue) }
        }
        XCTAssertTrue(cleared)
        XCTAssertTrue(cookies.load(authorization: "demo").isEmpty)

        let failing = SchoolWebDataCleaner(cookies: SchoolWebCookies(keychain: KeychainStore(
            operations: KeychainOperations(delete: { _ in errSecInteractionNotAllowed })
        )))
        let failure: Bool = await withCheckedContinuation { continuation in
            failing.clear { continuation.resume(returning: $0.boolValue) }
        }
        XCTAssertFalse(failure)
    }
    @MainActor
    func testWebViewTeardownDisablesLateInjectionAndWaitsForCookieRemoval() async throws {
        let coordinator = SchoolWebCoordinator(page: .constant(SchoolWebPageState()), onLogin: nil, onAuthenticationExpired: nil)
        let view = coordinator.makeWebView(installLoginHook: false)
        let store = view.configuration.websiteDataStore.httpCookieStore
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .name: "demo", .value: "demo", .path: "/CLHSTYC", .domain: SchoolWebPolicy.host,
            .secure: "TRUE", HTTPCookiePropertyKey(rawValue: "HttpOnly"): "TRUE",
        ]))
        let scoped = try XCTUnwrap(SchoolWebPolicy.scopedCookies([cookie]).first)
        XCTAssertEqual(scoped.path, "/CLHSTYC")
        XCTAssertTrue(scoped.isSecure)
        XCTAssertEqual(scoped.isHTTPOnly, cookie.isHTTPOnly)
        await store.setCookie(scoped)
        coordinator.tearDown(view)
        XCTAssertFalse(coordinator.isCurrent)
        let cleared = await SchoolWebCoordinator.clearActiveViews()
        XCTAssertTrue(cleared)
        let remaining = await store.allCookies()
        XCTAssertTrue(remaining.isEmpty)
    }
    func testOnlyHttpsSchoolHostOnTheDefaultPortIsTrusted() {
        let trusted = [
            "https://shcloud2.k12ea.gov.tw/CLHSTYC/Auth/Auth/CloudLogin",
            "https://SHCLOUD2.k12ea.gov.tw:443/CLHSTYC/ICampus/Home/Index2",
        ]
        let untrusted = [
            "http://shcloud2.k12ea.gov.tw/CLHSTYC/Auth/Auth/CloudLogin",
            "https://shcloud2.k12ea.gov.tw:8443/CLHSTYC/",
            "https://shcloud2.k12ea.gov.tw.evil.example/CLHSTYC/Auth/Auth/CloudLogin",
            "https://evil.example/shcloud2.k12ea.gov.tw/CLHSTYC/Auth/Auth/CloudLogin",
            "https://user:pass@shcloud2.k12ea.gov.tw/CLHSTYC/",
            "https://sub.shcloud2.k12ea.gov.tw/",
            "javascript:alert(1)", "file:///etc/hosts", "about:blank",
        ]
        for url in trusted { XCTAssertTrue(SchoolWebPolicy.isTrusted(URL(string: url)), url) }
        for url in untrusted { XCTAssertFalse(SchoolWebPolicy.isTrusted(URL(string: url)), url) }
        XCTAssertFalse(SchoolWebPolicy.isTrusted(nil))

        XCTAssertTrue(SchoolWebPolicy.isLoginPage(SchoolWebPolicy.loginURL))
        XCTAssertFalse(SchoolWebPolicy.isLoginPage(SchoolWebPolicy.homeURL))
        XCTAssertFalse(SchoolWebPolicy.isLoginPage(URL(string: "https://evil.example/CLHSTYC/Auth/Auth/CloudLogin")))
    }

    @MainActor
    func testSchoolPagesFinishTheirAgentLikeSafariOnTheDevice() {
        XCTAssertEqual(SchoolWebPolicy.safariApplicationName(idiom: .phone, systemVersion: "26.5.1"), "Version/26.5 Mobile/15E148 Safari/604.1")
        XCTAssertEqual(SchoolWebPolicy.safariApplicationName(idiom: .pad, systemVersion: "18"), "Version/18.0 Safari/605.1.15")
    }

    /// The school login page refuses WKWebView's default agent, which has no Version/ or Safari/ part.
    @MainActor
    func testSchoolWebViewPagesSeeASafariUserAgentWithoutAnAppMark() async throws {
        for hook in [true, false] {
            let coordinator = SchoolWebCoordinator(page: .constant(SchoolWebPageState()), onLogin: nil, onAuthenticationExpired: nil)
            let webView = coordinator.makeWebView(installLoginHook: hook)
            webView.navigationDelegate = nil
            webView.loadHTMLString("<p id=ua></p><script>ua.textContent = navigator.userAgent</script>", baseURL: nil)
            var agent = ""
            for _ in 0..<50 where agent.isEmpty {
                try await Task.sleep(for: .milliseconds(100))
                agent = (try? await webView.evaluateJavaScript("document.getElementById('ua')?.textContent ?? ''") as? String) ?? ""
            }
            XCTAssertTrue(agent.hasPrefix("Mozilla/5.0 ("), agent)
            XCTAssertTrue(agent.contains("(KHTML, like Gecko) Version/"), agent)
            XCTAssertTrue(agent.hasSuffix(UIDevice.current.userInterfaceIdiom == .pad ? " Safari/605.1.15" : " Mobile/15E148 Safari/604.1"), agent)
            for mark in ["CLHSPocket", "com.clhs", "PocketShared", "; wv"] { XCTAssertFalse(agent.contains(mark), agent) }
            print("School web view user agent: \(agent)")
        }
    }

    @MainActor
    func testADialogIsAnsweredOnlyOnce() {
        var answers: [Bool] = []
        let reply = DialogReply { answers.append($0) }
        reply.answer(true)
        reply.answer(false)
        XCTAssertEqual(answers, [true])
    }

    @MainActor
    func testContentRulesCompile() async throws {
        let list = try await WKContentRuleListStore.default().compileContentRuleList(
            forIdentifier: "school-web-test", encodedContentRuleList: SchoolWebPolicy.contentRules
        )
        XCTAssertNotNil(list)
    }

    func testTopLevelNavigationStaysOnTheSchoolSiteAndFramesStayOnHttps() {
        let other = URL(string: "https://example.org/page")
        XCTAssertTrue(SchoolWebPolicy.allowsNavigation(to: SchoolWebPolicy.homeURL, isMainFrame: true))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: other, isMainFrame: true))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: URL(string: "about:blank"), isMainFrame: true))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: other, isMainFrame: false), "frames are held to the school host too")
        XCTAssertTrue(SchoolWebPolicy.allowsNavigation(to: SchoolWebPolicy.homeURL, isMainFrame: false))
        XCTAssertTrue(SchoolWebPolicy.allowsNavigation(to: URL(string: "about:blank"), isMainFrame: false))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: URL(string: "about:srcdoc"), isMainFrame: false))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: URL(string: "http://example.org/"), isMainFrame: false))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: URL(string: "file:///etc/hosts"), isMainFrame: false))
        XCTAssertFalse(SchoolWebPolicy.allowsNavigation(to: nil, isMainFrame: false))
    }

    func testOnlySchoolCookiesAreHandedOverAndTheReportedAccountMustBePlain() throws {
        func cookie(_ name: String, _ domain: String) throws -> HTTPCookie {
            try XCTUnwrap(HTTPCookie(properties: [.name: name, .value: "v-\(name)", .domain: domain, .path: "/"]))
        }
        let cookies = try [
            cookie("session", "shcloud2.k12ea.gov.tw"),
            cookie("parent", ".k12ea.gov.tw"),
            cookie("sibling", "other.k12ea.gov.tw"),
            cookie("tracker", ".example.org"),
            cookie("lookalike", "evilshcloud2.k12ea.gov.tw"),
        ]
        XCTAssertEqual(SchoolWebPolicy.schoolCookies(from: cookies), ["session": "v-session", "parent": "v-parent"])

        XCTAssertEqual(SchoolWebPolicy.studentNumber(fromMessage: " 1140001 "), "1140001")
        for bad: Any in ["", "   ", "a b", "<script>", String(repeating: "1", count: 33), "１２３", 42, ["x"]] {
            XCTAssertNil(SchoolWebPolicy.studentNumber(fromMessage: bad))
        }
        XCTAssertFalse(SchoolWebPolicy.loginHook.lowercased().contains("password"), "the hook must not touch the password")
    }
}
