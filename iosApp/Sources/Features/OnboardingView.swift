import SwiftUI
import UserNotifications

/// Four steps, as on Android: welcome, appearance, notifications, school account.
struct OnboardingView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    @State private var step = Step.welcome
    @State private var scrollOffsets: [Step: CGFloat] = [:]
    @State private var movingForward = true
    @State private var showingLogin = false
    @State private var requestingNotifications = false
    @State private var systemAllowsNotifications = false
    @State private var notificationSettingsRequired = false
    @State private var awaitingNotificationSettingsReturn = false

    private var notificationsAllowed: Bool {
        model.notificationsEnabled && (model.live == nil || systemAllowsNotifications)
    }

    enum Step: Int, CaseIterable {
        case welcome, appearance, notifications, account
    }

    var body: some View {
        GeometryReader { available in
            let minimumPinnedHeight: CGFloat = typeSize.isAccessibilitySize ? 520 : 360
            let pinsFooter = verticalSizeClass != .compact && available.size.height >= minimumPinnedHeight
            GeometryReader { viewport in
                let page = step
                OnboardingPageScroll(offset: scrollOffsets[page, default: 0]) { offset in
                    if step == page { scrollOffsets[page] = offset }
                } content: {
                    VStack(alignment: .leading, spacing: 0) {
                        content
                        if !pinsFooter {
                            footer
                                .padding(.top, 24)
                        }
                    }
                    .frame(maxWidth: 520, alignment: .leading)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 24)
                    .padding(.vertical, 24)
                    .frame(minHeight: step == .welcome && pinsFooter ? viewport.size.height : 0)
                }
                .id(page)
                .transition(reduceMotion ? .identity : .push(from: movingForward ? .trailing : .leading))
            }
            .clipped()
            .safeAreaInset(edge: .bottom) {
                if pinsFooter { footer.padding(.horizontal, 24) }
            }
        }
        .safeAreaInset(edge: .top) { header }
        .background(PocketColor.background.ignoresSafeArea())
        .sensoryFeedback(.selection, trigger: step)
        .sensoryFeedback(.selection, trigger: model.appearance)
        .task(id: scenePhase == .active && step == .notifications) {
            guard scenePhase == .active, step == .notifications else { return }
            let returningFromSettings = awaitingNotificationSettingsReturn
            await readNotificationSettings()
            guard !Task.isCancelled, returningFromSettings, awaitingNotificationSettingsReturn else { return }
            awaitingNotificationSettingsReturn = false
            if systemAllowsNotifications && !model.notificationsEnabled {
                model.notificationsEnabled = true
                model.platformSettingsChanged()
            }
        }
        .sheet(isPresented: $showingLogin) {
            LoginView { model.hasCompletedOnboarding = true }
        }
    }

    private var header: some View {
        HStack(spacing: 12) {
            Button {
                go(to: Step(rawValue: step.rawValue - 1) ?? .welcome)
            } label: {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurface)
                    .frame(width: 44, height: 44)
                    .background(PocketColor.surfaceLow, in: .circle)
            }
            .opacity(step == .welcome ? 0 : 1)
            .disabled(step == .welcome || requestingNotifications)
            .accessibilityHidden(step == .welcome)
            .accessibilityLabel("上一步")

            HStack(spacing: 6) {
                ForEach(Step.allCases, id: \.self) { item in
                    Capsule()
                        .fill(item.rawValue <= step.rawValue ? PocketColor.primary : PocketColor.outline.opacity(0.35))
                        .frame(height: 4)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("首次設定進度")
            .accessibilityValue("第 \(step.rawValue + 1) 步，共 \(Step.allCases.count) 步：\(["歡迎", "外觀", "通知", "帳號"][step.rawValue])")

            Color.clear.frame(width: 44, height: 44)
        }
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, headerInset)
        .background(PocketColor.background)
    }

    private var headerInset: CGFloat {
        if #available(iOS 26.0, *), UIDevice.current.userInterfaceIdiom == .pad {
            return 56
        }
        return 12
    }

    @ViewBuilder
    private var content: some View {
        switch step {
        case .welcome:
            VStack(spacing: 20) {
                Image("PocketLogo")
                    .resizable()
                    .renderingMode(.template)
                    .scaledToFit()
                    .foregroundStyle(PocketColor.onPrimaryContainer)
                    .frame(width: 56, height: 56)
                    .frame(width: 88, height: 88)
                    .background(PocketColor.primaryContainer, in: .rect(cornerRadius: 28))
                    .accessibilityHidden(true)
                title("壢中 Pocket", "校園生活需要的資訊，都在這裡。", alignment: .center)
                BadgeFlowLayout(spacing: 8) {
                    highlight("課表", icon: "calendar")
                    highlight("成績", icon: "chart.bar.fill")
                    highlight("公告", icon: "megaphone.fill")
                    highlight("行事曆", icon: "calendar.badge.clock")
                    highlight("天氣", icon: "cloud.sun.fill")
                }
            }
            .frame(maxWidth: .infinity)
        case .appearance:
            stepHeader("選擇外觀", "可在日後隨時調整。", icon: "circle.lefthalf.filled")
            VStack(spacing: 12) {
                ForEach(PocketAppearance.allCases) { option in
                    Button {
                        model.appearance = option
                    } label: {
                        choiceRow(option.systemImage, option.title, option.detail, selected: model.appearance == option)
                    }
                    .buttonStyle(OnboardingPressStyle())
                    .accessibilityAddTraits(model.appearance == option ? .isSelected : [])
                    .accessibilityIdentifier("onboarding-appearance-\(option.rawValue)")
                }
                if colorScheme == .dark {
                    Toggle(isOn: Bindable(model).pureBlack) {
                        HStack(spacing: 14) {
                            PocketIconTile(systemImage: "moon.fill", size: 40, semantic: true)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("AMOLED 純黑")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(PocketColor.onSurface)
                                Text("深色模式使用純黑背景")
                                    .font(.subheadline)
                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                            }
                        }
                    }
                    .padding(16)
                    .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
                    .transition(.opacity)
                    .accessibilityIdentifier("onboarding-pure-black")
                }
            }
            .padding(.top, 28)
        case .notifications:
            stepHeader("需要時提醒你", "以下功能皆需於進入 App 後自行啟用。", icon: "bell.badge.fill")
            VStack(spacing: 12) {
                feature("clock.fill", "上課提醒", "下一堂課開始前提醒教室與科目。")
                feature("chart.line.uptrend.xyaxis", "成績更新", "當有新成績公布時通知你。")
                feature("megaphone.fill", "重要公告", "當學校有新公告時通知你。")
                if notificationsAllowed {
                    Label("已開啟通知", systemImage: "checkmark.circle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PocketColor.onPrimaryContainer)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(PocketColor.primaryContainer, in: .capsule)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding(.top, 28)
        case .account:
            stepHeader("連結校務帳號", "登入後可查看課表、成績與出缺勤。", icon: "person.crop.circle")
            feature("lock.fill", "帳號只留在裝置", "登入資訊直接提交至學校校務系統，不會上傳到任何第三方伺服器。")
                .padding(.top, 24)
        }
    }

    private var footer: some View {
        VStack(spacing: 4) {
            switch step {
            case .welcome:
                primary("開始設定", id: "onboarding-next") { go(to: .appearance) }
            case .appearance:
                primary("繼續", id: "onboarding-next") { go(to: .notifications) }
            case .notifications:
                if notificationsAllowed {
                    primary("繼續", id: "onboarding-notifications-continue") { go(to: .account) }
                } else {
                    primary(notificationSettingsRequired ? "前往系統設定" : "開啟通知", id: "onboarding-notifications-allow") {
                        if notificationSettingsRequired {
                            if let settings = URL(string: UIApplication.openNotificationSettingsURLString) {
                                awaitingNotificationSettingsReturn = true
                                openURL(settings) { accepted in
                                    if !accepted { awaitingNotificationSettingsReturn = false }
                                }
                            }
                        } else {
                            requestingNotifications = true
                            Task {
                                _ = await model.enableNotifications()
                                await readNotificationSettings()
                                requestingNotifications = false
                            }
                        }
                    }
                    secondary("暫時不要", id: "onboarding-notifications-skip") {
                        go(to: .account)
                    }
                }
            case .account:
                primary("登入校務帳號", id: "onboarding-login") { showingLogin = true }
                secondary("使用示範帳號體驗", id: "onboarding-demo") { model.enterDemo() }
                secondary("先逛逛", id: "onboarding-guest") { model.continueAsGuest() }
            }
        }
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity)
        .padding(.top, 12)
        .padding(.bottom, 8)
        .background(PocketColor.background)
        .disabled(requestingNotifications)
    }

    private func go(to next: Step) {
        if next != .notifications { awaitingNotificationSettingsReturn = false }
        movingForward = next.rawValue > step.rawValue
        withAnimation(reduceMotion ? nil : .smooth(duration: 0.26)) { step = next }
    }

    private func readNotificationSettings() async {
        guard model.live != nil else { return }
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        guard !Task.isCancelled else { return }
        let status = settings.authorizationStatus
        notificationSettingsRequired = status == .denied
        systemAllowsNotifications = status == .authorized || status == .provisional || status == .ephemeral
    }

    private func highlight(_ label: String, icon: String) -> some View {
        Label {
            Text(label)
        } icon: {
            Image(systemName: icon)
                .foregroundStyle(PocketColor.primary)
                .accessibilityHidden(true)
        }
        .font(.subheadline.weight(.medium))
        .foregroundStyle(PocketColor.onSurfaceVariant)
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(PocketColor.surfaceLow, in: .capsule)
    }

    private func stepHeader(_ heading: String, _ subtitle: String, icon: String) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            PocketIconTile(systemImage: icon, size: 64)
            title(heading, subtitle)
        }
    }

    private func title(_ title: String, _ subtitle: String, alignment: HorizontalAlignment = .leading) -> some View {
        VStack(alignment: alignment, spacing: 10) {
            Text(title)
                .font(PocketFont.display(34, relativeTo: .largeTitle))
                .foregroundStyle(PocketColor.onSurface)
                .lineSpacing(4)
                .accessibilityAddTraits(.isHeader)
            Text(subtitle)
                .font(.title3)
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
        }
        .multilineTextAlignment(alignment == .center ? .center : .leading)
    }

    private func feature(_ icon: String, _ title: String, _ detail: String) -> some View {
        PocketCard(padding: 16) {
            HStack(alignment: .center, spacing: 16) {
                PocketIconTile(systemImage: icon, size: 48)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(PocketFont.cardTitle)
                        .foregroundStyle(PocketColor.onSurface)
                    Text(detail)
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func choiceRow(_ icon: String, _ title: String, _ detail: String, selected: Bool) -> some View {
        HStack(spacing: 16) {
            PocketIconTile(systemImage: icon, size: 48)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(PocketFont.cardTitle).foregroundStyle(PocketColor.onSurface)
                Text(detail).font(.subheadline).foregroundStyle(PocketColor.onSurfaceVariant)
            }
            Spacer(minLength: 0)
            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                .font(.title2)
                .foregroundStyle(selected ? PocketColor.primary : PocketColor.outline)
        }
        .padding(16)
        .background(
            selected ? PocketColor.primaryContainer : PocketColor.surfaceLow,
            in: .rect(cornerRadius: PocketMetrics.cardRadius)
        )
        .contentShape(.rect(cornerRadius: PocketMetrics.cardRadius))
    }

    private func primary(_ title: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.headline)
                .frame(maxWidth: .infinity, minHeight: 52)
                .foregroundStyle(PocketColor.onPrimary)
                .background(PocketColor.primary, in: .capsule)
        }
        .buttonStyle(OnboardingPressStyle())
        .accessibilityIdentifier(id)
    }

    private func secondary(_ title: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.body.weight(.medium))
                .frame(maxWidth: .infinity, minHeight: 44)
        }
        .accessibilityIdentifier(id)
    }
}

private struct OnboardingPageScroll<Content: View>: View {
    @State private var position: ScrollPosition
    let onScroll: (CGFloat) -> Void
    let content: Content

    init(offset: CGFloat, onScroll: @escaping (CGFloat) -> Void, @ViewBuilder content: () -> Content) {
        _position = State(initialValue: offset == 0 ? ScrollPosition(edge: .top) : ScrollPosition(y: offset))
        self.onScroll = onScroll
        self.content = content()
    }

    var body: some View {
        ScrollView { content }
            .scrollPosition($position)
            .scrollBounceBehavior(.basedOnSize)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                max(0, min(geometry.contentOffset.y + geometry.contentInsets.top,
                           geometry.contentSize.height + geometry.contentInsets.top
                           + geometry.contentInsets.bottom - geometry.containerSize.height))
            } action: { _, offset in
                onScroll(offset)
            }
    }
}

private struct OnboardingPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.74 : 1)
    }
}

/// School-account form. Authentication is delegated to `SchoolAccountService`.
/// The school's own login page in production; the synthetic account form in demo mode.
struct LoginView: View {
    @Environment(AppModel.self) private var model
    var onSignedIn: () -> Void = {}

    var body: some View {
        if model.lock.isLocked {
            Color.clear
        } else if model.live != nil {
            SchoolLoginSheet(onSignedIn: onSignedIn)
        } else {
            DemoLoginForm(onSignedIn: onSignedIn)
        }
    }
}

/// Hosts `SchoolLoginScreen`: the web view captures the session cookies, the shared core verifies them.
private struct SchoolLoginSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let onSignedIn: () -> Void
    @State private var isVerifying = false
    @State private var message: String?
    @State private var loginResetToken = 0

    var body: some View {
        SchoolLoginScreen(
            isVerifying: isVerifying,
            errorMessage: message,
            loginResetToken: loginResetToken,
            onLogin: { studentNo, cookies in
                guard !isVerifying else { return }
                isVerifying = true
                Task {
                    message = await model.signIn(studentNo: studentNo, cookies: cookies)
                    isVerifying = false
                    if message == nil {
                        dismiss()
                        onSignedIn()
                    } else {
                        loginResetToken += 1
                    }
                }
            },
            // Like swiping down, closing waits for the verification: it would still sign in afterwards.
            onClose: { if !isVerifying { dismiss() } },
            onDismissError: { message = nil }
        )
        .background(PocketColor.background.ignoresSafeArea())
        .interactiveDismissDisabled(isVerifying)
    }
}

private struct DemoLoginForm: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    var onSignedIn: () -> Void = {}

    @State private var account = ""
    @State private var password = ""
    @State private var message: String?
    @State private var isWorking = false
    @FocusState private var focus: Field?

    private enum Field { case account, password }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("登入校務帳號")
                        .font(PocketFont.display(30, relativeTo: .title))
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    PocketCard(padding: 0) {
                        VStack(spacing: 0) {
                            field("person.fill") {
                                TextField("學號", text: $account)
                                    .textContentType(.username)
                                    .textInputAutocapitalization(.characters)
                                    .autocorrectionDisabled()
                                    .focused($focus, equals: .account)
                                    .submitLabel(.next)
                                    .onSubmit { focus = .password }
                                    .accessibilityIdentifier("login-account")
                            }
                            PocketRowDivider().padding(.leading, 52)
                            field("lock.fill") {
                                SecureField("密碼", text: $password)
                                    .textContentType(.password)
                                    .focused($focus, equals: .password)
                                    .submitLabel(.go)
                                    .onSubmit(submit)
                                    .accessibilityIdentifier("login-password")
                            }
                        }
                    }

                    if let message {
                        Label(message, systemImage: "exclamationmark.triangle.fill")
                            .font(.subheadline)
                            .foregroundStyle(PocketColor.negative)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("login-error")
                    }

                    Button(action: submit) {
                        HStack(spacing: 8) {
                            if isWorking { ProgressView().tint(PocketColor.onPrimary) }
                            Text("登入")
                        }
                        .font(.headline)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .foregroundStyle(PocketColor.onPrimary)
                        .background(PocketColor.primary, in: .capsule)
                    }
                    .disabled(isWorking)
                    .buttonStyle(PersonalPressStyle())
                    .accessibilityIdentifier("login-submit")

                    Button {
                        account = DemoSchoolAccountService.demoAccount
                        password = DemoSchoolAccountService.demoPassword
                        message = nil
                    } label: {
                        Text("填入示範帳號")
                            .font(.body.weight(.medium))
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .accessibilityIdentifier("login-fill-demo")

                    Text("僅使用虛構示範資料，不會連線到校務系統。")
                        .font(.footnote)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: 560, alignment: .leading)
                .frame(maxWidth: .infinity)
                .padding(24)
            }
            .background(PocketColor.background.ignoresSafeArea())
            .scrollDismissesKeyboard(.interactively)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(isWorking)
                }
            }
        }
        .interactiveDismissDisabled(isWorking)
    }

    private func field(_ icon: String, @ViewBuilder content: () -> some View) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .foregroundStyle(PocketColor.primary)
                .frame(width: 24)
                .accessibilityHidden(true)
            content()
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 56)
    }

    private func submit() {
        guard !isWorking else { return }
        focus = nil
        isWorking = true
        Task {
            message = await model.signIn(account: account, password: password)
            isWorking = false
            if message == nil {
                dismiss()
                onSignedIn()
            }
        }
    }
}

extension PocketAppearance {
    var systemImage: String {
        switch self {
        case .system: "circle.lefthalf.filled"
        case .light: "sun.max.fill"
        case .dark: "moon.fill"
        }
    }

    var detail: String {
        switch self {
        case .system: "依照裝置的淺色或深色設定"
        case .light: "明亮的淺藍灰背景"
        case .dark: "夜間使用更舒適"
        }
    }
}


/// Shown in place of a protected root while browsing as a guest.
struct GuestGateView: View {
    @Environment(AppModel.self) private var model
    let tab: PocketTab

    private var copy: (icon: String, title: String, detail: String) {
        switch tab {
        case .schedule: ("calendar", "登入後查看課表", "登入後即可查看本週與學期課表，以及調課異動。")
        case .grades: ("chart.bar.fill", "登入後查看成績", "登入後即可查看各次考試的成績、排名與分析。")
        default: ("person.crop.circle", "登入後使用", "登入後即可使用完整功能。")
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                PocketIconTile(systemImage: copy.icon, size: 88)
                    .padding(.top, 56)
                Text(copy.title)
                    .font(PocketFont.pageTitle)
                    .foregroundStyle(PocketColor.onSurface)
                    .padding(.top, 24)
                Text(copy.detail)
                    .font(.body)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .multilineTextAlignment(.center)
                    .padding(.top, 8)
                Button {
                    model.requestLogin()
                } label: {
                    Text(model.loginActionTitle)
                        .font(.headline)
                        .frame(maxWidth: 320, minHeight: 52)
                        .frame(maxWidth: .infinity)
                        .foregroundStyle(PocketColor.onPrimary)
                        .background(PocketColor.primary, in: .capsule)
                }
                .padding(.top, 28)
                .accessibilityIdentifier("guest-gate-demo")
                Text(model.live != nil ? "登入會開啟學校的校務系統頁面，密碼不會經過這個 App。" : "示範模式不會連線到校務系統。")
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .padding(.top, 12)
            }
            .frame(maxWidth: 420)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 32)
        }
        .scrollBounceBehavior(.basedOnSize)
        .navigationTitle(tab.title)
    }
}
