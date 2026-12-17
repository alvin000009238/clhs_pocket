import SwiftUI

/// Full-screen lock shown instead of app content while the app lock is engaged.
struct LockScreenView: View {
    let lock: AppLockController
    @AccessibilityFocusState private var titleFocused: Bool

    var body: some View {
        ZStack {
            PocketColor.background.ignoresSafeArea()
            ViewThatFits(in: .vertical) {
                controls
                ScrollView {
                    controls
                        .frame(maxWidth: .infinity)
                }
            }
        }
        .accessibilityAddTraits(.isModal)
        .onAppear { titleFocused = true }
        .onChange(of: lock.message) { _, message in
            if let message { PocketVoiceOver.announce(message) }
        }
        .sensoryFeedback(.error, trigger: lock.message) { _, message in message != nil }
    }

    private var controls: some View {
        VStack(spacing: 20) {
            Image(systemName: "lock.fill")
                .font(.system(size: 34, weight: .semibold))
                .foregroundStyle(PocketColor.onPrimaryContainer)
                .frame(width: 88, height: 88)
                .background(PocketColor.primaryContainer, in: .rect(cornerRadius: PocketMetrics.cardRadius))
                .accessibilityHidden(true)
            Text("已鎖定")
                .font(PocketFont.pageTitle)
                .foregroundStyle(PocketColor.onSurface)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
                .accessibilityFocused($titleFocused)
            Text(lock.method == .passcode || lock.method == .unavailable
                ? "請使用裝置密碼解鎖。"
                : "請使用 \(lock.method.title) 或裝置密碼解鎖。")
                .font(.callout)
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
            if let message = lock.message {
                Text(message)
                    .font(.callout)
                    .foregroundStyle(PocketColor.negative)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("lock-message")
            }
            Button {
                Task { await lock.unlock() }
            } label: {
                Label {
                    Text("使用 \(lock.method.title) 解鎖")
                } icon: {
                    ZStack {
                        Image(systemName: lock.method.systemImage)
                            .opacity(lock.isAuthenticating ? 0 : 1)
                        if lock.isAuthenticating { ProgressView().tint(PocketColor.onPrimary) }
                    }
                    .accessibilityHidden(true)
                }
                .foregroundStyle(PocketColor.onPrimary)
                .multilineTextAlignment(.center)
                .frame(minHeight: 44)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
            .tint(PocketColor.primary)
            .disabled(lock.isAuthenticating)
            .accessibilityValue(lock.isAuthenticating ? "驗證中" : "")
            .accessibilityIdentifier("lock-unlock")
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: 420)
        .padding(.horizontal, 28)
        .padding(.vertical, 32)
    }
}
