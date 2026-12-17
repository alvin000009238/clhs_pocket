import PocketShared
import SwiftUI
import UIKit
import UniformTypeIdentifiers
import UserNotifications

enum SettingsFormat {
    static let weatherSources: [(id: String, title: String, detail: String)] = [
        ("open-meteo", "Open-Meteo", "全球模式預報，更新頻率高"),
        ("cwa", "中央氣象署", "臺灣鄉鎮預報"),
    ]

    static func time(_ minutes: Int) -> String {
        String(format: "%02d:%02d", minutes / 60, minutes % 60)
    }
}

struct SettingsForm<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content

    var body: some View {
        // Tonal groups on the page background, like the cards on 首頁 and 個人.
        Form { content.listRowBackground(PocketColor.surfaceLow) }
            .scrollContentBackground(.hidden)
            .environment(\.defaultMinListRowHeight, 52)
            .pocketScrollEdge()
            .background(PocketColor.background.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
    }
}

struct SettingsOptionLabel: View {
    let icon: String
    let title: String
    var subtitle: String?

    var body: some View {
        HStack(spacing: 14) {
            PocketIconTile(systemImage: icon, size: 40, semantic: true)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).foregroundStyle(PocketColor.onSurface)
                if let subtitle {
                    Text(subtitle).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
            .multilineTextAlignment(.leading)
        }
    }
}

enum PocketNotificationPermission {
    static func isDenied(demo: Bool) async -> Bool {
        #if DEBUG
        if demo, PocketLaunch.usesDemoData,
           UserDefaults.standard.bool(forKey: "demoNotificationDenied") { return true }
        #endif
        return await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .denied
    }
}

struct NotificationPermissionHelp: View {
    @Environment(\.openURL) private var openURL

    var body: some View {
        Text("系統通知權限已關閉。")
            .font(.footnote)
            .foregroundStyle(PocketColor.onSurfaceVariant)
        Button("前往設定", systemImage: "arrow.up.forward.app") {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
        }
        .accessibilityIdentifier("notifications-open-system-settings")
    }
}

/// General and course-only settings share the system permission and scheduling owner.
struct NotificationSettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var settings = PlatformSettings.shared
    @State private var permissionDenied = false
    @State private var requestingPermission = false
    @State private var permissionLoaded = false
    @State private var courseToggleFeedback = false
    @State private var coursePausedUntil = Date.distantPast
    @State private var showsCourseFeatures = false
    var courseOnly = false

    private func binding(_ keyPath: ReferenceWritableKeyPath<PlatformSettings, Bool>) -> Binding<Bool> {
        Binding(
            get: { itemsEnabled && settings[keyPath: keyPath] },
            set: {
                guard itemsEnabled else { return }
                settings[keyPath: keyPath] = $0
                model.platformSettingsChanged()
            }
        )
    }

    private var itemsEnabled: Bool { permissionLoaded && settings.notificationsEnabled && !permissionDenied }

    private func checkSystemPermission() async {
        let denied = await PocketNotificationPermission.isDenied(demo: model.dataSource.isDemo)
        guard !Task.isCancelled else { return }
        permissionDenied = denied
        permissionLoaded = true
        if courseOnly {
            #if DEBUG
            if model.dataSource.isDemo, UserDefaults.standard.bool(forKey: "demoCoursePausedToday") {
                coursePausedUntil = .distantFuture
                return
            }
            #endif
            coursePausedUntil = model.dataSource.isDemo ? .distantPast : Date(
                epochMillis: PocketPlatformCoordinator.shared.notifications.coursePausedUntilMillis
            )
        }
    }

    var body: some View {
        SettingsForm(title: courseOnly ? "課程提醒" : "通知") {
            Section {
                Toggle("允許通知", isOn: Binding(
                    get: { itemsEnabled },
                    set: { wanted in
                        guard permissionLoaded, !permissionDenied, !requestingPermission else { return }
                        guard wanted else {
                            settings.notificationsEnabled = false
                            model.platformSettingsChanged()
                            return
                        }
                        requestingPermission = true
                        Task {
                            _ = await model.enableNotifications()
                            await checkSystemPermission()
                            requestingPermission = false
                        }
                    }
                ))
                .accessibilityIdentifier("notifications-master")
                .disabled(!permissionLoaded || permissionDenied || requestingPermission)
                .sensoryFeedback(.selection, trigger: itemsEnabled)
                if permissionDenied {
                    NotificationPermissionHelp()
                }
            }
            if courseOnly {
                Section { liveActivityToggle }
            }
            Section(courseOnly ? "通知" : "通知項目") {
                courseToggle
                if !courseOnly {
                    Toggle(isOn: binding(\.gradeUpdates)) { row("成績更新", "不顯示分數與排名") }
                        .accessibilityIdentifier("notifications-grades")
                    Toggle(isOn: binding(\.announcements)) { row("學校公告", nil) }
                        .accessibilityIdentifier("notifications-announcements")
                    NavigationLink {
                        AnnouncementReminderView()
                    } label: {
                        LabeledContent("公告提醒設定", value: "單位與檢查頻率")
                    }
                    .accessibilityIdentifier("settings-announcement-reminders")
                }
            }
            .disabled(!itemsEnabled)
            if !courseOnly {
                Section {
                    liveActivityToggle
                }
            }
            if !courseOnly, model.dataSource.isDemo, itemsEnabled {
                Section("示範") {
                    Menu {
                        ForEach(PocketPlatformCoordinator.DemoAlert.allCases) { alert in
                            Button(alert.title) { Task { await PocketPlatformCoordinator.shared.sendDemoAlert(alert) } }
                        }
                    } label: {
                        Label("傳送示範通知", systemImage: "paperplane")
                    }
                    .accessibilityIdentifier("demo-alert-menu")
                }
            }
        }
        .toolbar {
            if courseOnly {
                ToolbarItem(placement: .primaryAction) {
                    Button("功能介紹", systemImage: "info.circle") { showsCourseFeatures = true }
                }
            }
        }
        .sheet(isPresented: $showsCourseFeatures) {
            NavigationStack {
                SettingsForm(title: "課程通知功能") {
                    courseRow("bell.badge", "顯示本節課資訊", "包含節次、科目、上課時間與教室（若課表有提供）。")
                    courseRow("calendar", "依課表自動更新", "使用已載入的有效課表，在課程切換時更新通知。")
                    courseRow("info.circle", "自由掌控通知", "點選「暫停一日」，即可暫停當天的課程通知，隔日自動恢復。")
                }
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("知道了") { showsCourseFeatures = false }
                    }
                }
            }
        }
        .tint(PocketColor.primary)
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            await checkSystemPermission()
        }
    }

    private var courseToggle: some View {
        Toggle(isOn: Binding(
            get: { itemsEnabled && settings.courseReminders },
            set: { wanted in
                guard itemsEnabled, wanted != settings.courseReminders else { return }
                settings.courseReminders = wanted
                courseToggleFeedback.toggle()
                model.platformSettingsChanged()
            }
        )) {
            if courseOnly {
                courseRow("alarm", "課前提醒", "上課前 5 分鐘顯示下一節課。")
            } else {
                row("課前提醒", "上課前 5 分鐘通知")
            }
        }
        .sensoryFeedback(.selection, trigger: courseToggleFeedback)
        .accessibilityIdentifier("notifications-course")
    }

    private var liveActivityToggle: some View {
        Toggle(isOn: Binding(
            get: { settings.liveActivity },
            set: {
                settings.liveActivity = $0
                model.platformSettingsChanged()
            }
        )) {
            if courseOnly {
                courseRow("bell.badge", "當前課程通知",
                          coursePausedUntil > Date() && (settings.liveActivity || itemsEnabled && settings.courseReminders)
                              ? "今日已關閉，明日自動恢復。"
                              : settings.liveActivity ? "依照有效課表，在課程切換時更新通知。" : "使用即時動態在鎖定畫面與動態島顯示目前課程。")
            } else {
                row("即時動態", "在鎖定畫面與動態島顯示目前課程")
            }
        }
        .accessibilityIdentifier("live-activity-toggle")
        .sensoryFeedback(.selection, trigger: settings.liveActivity)
    }

    private func courseRow(_ icon: String, _ title: String, _ detail: String) -> some View {
        HStack(spacing: 12) {
            PocketIconTile(systemImage: icon, size: 40)
            row(title, detail)
        }
    }

    private func row(_ title: String, _ detail: String?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
            if let detail {
                Text(detail).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
            }
        }
    }
}

struct BackgroundPauseView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var sameTimeRejected = false

    private func binding(_ keyPath: ReferenceWritableKeyPath<AppModel, Int>) -> Binding<Date> {
        Binding(
            get: {
                Calendar.current.date(bySettingHour: model[keyPath: keyPath] / 60, minute: model[keyPath: keyPath] % 60, second: 0, of: Date()) ?? Date()
            },
            set: {
                let parts = Calendar.current.dateComponents([.hour, .minute], from: $0)
                let minute = (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
                let other = keyPath == \AppModel.pauseStart ? model.pauseEnd : model.pauseStart
                // The shared window rejects a zero-length range.
                guard minute != other else {
                    sameTimeRejected = true
                    return
                }
                sameTimeRejected = false
                model[keyPath: keyPath] = minute
                model.platformSettingsChanged()
            }
        )
    }

    @ViewBuilder
    private func timePicker(_ title: String, icon: String, keyPath: ReferenceWritableKeyPath<AppModel, Int>) -> some View {
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 8) {
                SettingsOptionLabel(icon: icon, title: title)
                    .accessibilityHidden(true)
                DatePicker(title, selection: binding(keyPath), displayedComponents: .hourAndMinute)
                    .labelsHidden()
            }
        } else {
            DatePicker(selection: binding(keyPath), displayedComponents: .hourAndMinute) {
                SettingsOptionLabel(icon: icon, title: title)
            }
        }
    }

    var body: some View {
        @Bindable var model = model
        SettingsForm(title: "排程暫停時段") {
            Section {
                Toggle(isOn: Binding(
                    get: { model.pauseEnabled },
                    set: {
                        model.pauseEnabled = $0
                        model.platformSettingsChanged()
                    }
                )) {
                    SettingsOptionLabel(icon: "battery.100percent", title: "每天暫停背景檢查", subtitle: "讓背景資料檢查在休息時間暫停")
                }
                .accessibilityIdentifier("pause-enabled")
                .sensoryFeedback(.selection, trigger: model.pauseEnabled)
            }
            Section {
                timePicker("開始時間", icon: "clock", keyPath: \.pauseStart)
                timePicker("結束時間", icon: "alarm", keyPath: \.pauseEnd)
            } footer: {
                let range = "\(SettingsFormat.time(model.pauseStart))–\(SettingsFormat.time(model.pauseEnd))"
                let overnight = model.pauseEnd < model.pauseStart ? "（隔天）" : ""
                Text(sameTimeRejected ? "開始與結束不能是同一時間，已保留原本的設定。"
                    : model.pauseEnabled
                        ? "每天 \(range)\(overnight)，暫停已啟用的成績與學校公告背景檢查，到時段結束後恢復。"
                        : "目前未暫停背景檢查。開啟後將每天在 \(range)\(overnight) 暫停檢查。")
                    .foregroundStyle(sameTimeRejected ? PocketColor.negative : PocketColor.onSurfaceVariant)
                    .accessibilityIdentifier("pause-message")
            }
        }
    }
}

struct WeatherSourceView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        SettingsForm(title: "天氣來源") {
            Section {
                ForEach(SettingsFormat.weatherSources, id: \.id) { source in
                    Button {
                        model.weatherSource = source.id
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(source.title).foregroundStyle(PocketColor.onSurface)
                                Text(source.detail).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                            }
                            Spacer()
                            if model.weatherSource == source.id {
                                Image(systemName: "checkmark").foregroundStyle(PocketColor.primary).accessibilityHidden(true)
                            }
                        }
                    }
                    .accessibilityAddTraits(model.weatherSource == source.id ? .isSelected : [])
                    .accessibilityIdentifier("weather-source-\(source.id)")
                }
            }
            if model.weatherSource == "cwa" {
                CwaKeySection()
            }
        }
        .sensoryFeedback(.selection, trigger: model.weatherSource)
    }
}

/// The user's own CWA open-data key. It is checked against the API before it is kept in the Keychain
/// and is never shown again once saved.
struct CwaKeySection: View {
    @Environment(AppModel.self) private var model
    @State private var hasKey: Bool?
    @State private var key = ""
    @State private var saving = false
    @State private var message: String?
    @FocusState private var keyFocused: Bool

    var body: some View {
        Section {
            if hasKey == nil {
                ProgressView("讀取授權碼設定…")
            } else if hasKey == true {
                LabeledContent("授權碼", value: "已設定")
                Button("移除授權碼", role: .destructive) {
                    Task {
                        do {
                            try await model.clearCwaKey()
                            hasKey = false
                            message = "已移除授權碼。"
                        } catch {
                            message = PocketError(error).message
                        }
                    }
                }
                .accessibilityIdentifier("cwa-key-clear")
            } else {
                SecureField("授權碼", text: $key)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .textContentType(.password)
                    .focused($keyFocused)
                    .submitLabel(.go)
                    .onSubmit { Task { await save() } }
                    .accessibilityLabel("中央氣象署授權碼")
                    .accessibilityIdentifier("cwa-key-field")
                Button {
                    Task { await save() }
                } label: {
                    if saving {
                        HStack { ProgressView(); Text("正在驗證…") }
                    } else {
                        Text("驗證並儲存")
                    }
                }
                .disabled(saving || key.trimmingCharacters(in: .whitespaces).isEmpty)
                .accessibilityIdentifier("cwa-key-save")
            }
            if let message {
                Text(message).font(.footnote).accessibilityIdentifier("cwa-key-message")
            }
        } header: {
            Text("中央氣象署授權碼")
        } footer: {
            Text("到中央氣象署開放資料平臺登入會員後取得。")
        }
        .task { hasKey = await model.hasCwaKey() }
    }

    private func save() async {
        guard !saving, !key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        saving = true
        keyFocused = false
        defer { saving = false }
        do {
            switch try await model.saveCwaKey(key) {
            case .valid:
                key = ""
                hasKey = true
                message = "授權碼有效，已儲存並重新取得天氣。"
            case .invalidFormat: message = "授權碼格式不正確，請確認後再試一次。"
            case .invalidAuthorization, .apiRejected: message = "中央氣象署不接受這組授權碼。"
            default: message = "目前無法連線到中央氣象署，請稍後再試。"
            }
        } catch {
            message = PocketError(error).message
        }
    }
}

struct AppLockSettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var failed = false
    @State private var authenticating = false

    var body: some View {
        SettingsForm(title: "App 鎖定") {
            Section {
                Toggle("開啟 App 時需要驗證", isOn: Binding(
                    get: { model.appLockEnabled },
                    set: { wanted in
                        guard !authenticating else { return }
                        authenticating = true
                        failed = false
                        Task {
                            defer { authenticating = false }
                            let ok = await model.lock.setEnabled(wanted)
                            failed = !ok
                            if ok { model.appLockEnabled = wanted }
                        }
                    }
                ))
                .disabled(model.lock.method == .unavailable || authenticating)
                .accessibilityIdentifier("app-lock-toggle")
                .sensoryFeedback(.selection, trigger: model.appLockEnabled)
            } footer: {
                if model.lock.method == .unavailable {
                    Text("這部裝置尚未設定密碼。請先到「設定」設定裝置密碼，才能開啟 App 鎖定。")
                } else if failed {
                    Text("驗證沒有成功，設定未變更。")
                }
            }
        }
        // The user may have set a passcode in Settings while away.
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { model.lock.refreshMethod() }
        }
    }
}

struct DataSettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var importing = false
    @State private var exporting = false
    @State private var exported: PocketSettingsFile?
    @State private var backupProgress: String?
    @State private var showingBackupScope = false
    @State private var confirmingDelete = false
    @State private var confirmingClearEvents = false
    @State private var message: String?
    @State private var pendingImport: PendingImport?
    @State private var settingsDamaged = false

    private var busy: Bool { backupProgress != nil || model.isDeletingFromSettings }

    static func requiresSettingsReset(_ error: PocketError) -> Bool {
        error.kind == .storage && error.message == "設定檔已損壞，請重設設定後再試一次"
    }

    private func show(_ error: PocketError) {
        message = error.message
        settingsDamaged = Self.requiresSettingsReset(error)
    }

    private func backupLabel(_ title: LocalizedStringKey, icon: String) -> some View {
        Group {
            if typeSize.isAccessibilitySize {
                Text(title)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                Label(title, systemImage: icon)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 36)
    }

    var body: some View {
        SettingsForm(title: "資料管理") {
            Section {
                VStack(alignment: .leading, spacing: 12) {
                    PocketIconTile(systemImage: "gearshape", size: 40, semantic: true)
                    Text("設定、首頁與自訂科目").font(.title3.weight(.semibold))
                    Text("保存目前配置，或從備份檔還原。")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                    Button {
                        backupProgress = "正在準備備份…"
                        Task {
                            defer { backupProgress = nil }
                            do {
                                exported = PocketSettingsFile(text: try await model.exportSettings())
                                exporting = true
                            } catch {
                                show(PocketError(error))
                            }
                        }
                    } label: {
                        backupLabel("儲存備份", icon: "square.and.arrow.up")
                            .foregroundStyle(PocketColor.onPrimary)
                    }
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("data-export")
                    Button {
                        importing = true
                    } label: {
                        backupLabel("從檔案還原", icon: "square.and.arrow.down")
                    }
                    .buttonStyle(.bordered)
                    .accessibilityIdentifier("data-import")
                }
                .padding(.vertical, 12)
                .tint(PocketColor.primary)
            }
            .disabled(busy)
            Section {
                Button {
                    showingBackupScope = true
                } label: {
                    SettingsOptionLabel(icon: "info.circle", title: "備份範圍")
                }
                .accessibilityIdentifier("data-backup-scope")
                NavigationLink {
                    SettingsJSONEditorView()
                } label: {
                    SettingsOptionLabel(icon: "curlybraces", title: "進階：JSON 編輯")
                }
                .accessibilityIdentifier("data-json")
            }
            .disabled(busy)
            if let backupProgress {
                Section { ProgressView(backupProgress) }
            }
            if let shown = message {
                Section {
                    Text(shown).font(.subheadline).accessibilityIdentifier("data-message")
                    if settingsDamaged {
                        Button("重設設定", systemImage: "arrow.counterclockwise", role: .destructive) {
                            backupProgress = "正在重設設定…"
                            Task {
                                defer { backupProgress = nil }
                                do {
                                    try await model.resetDamagedSettings()
                                    settingsDamaged = false
                                    message = "已重設設定，可以再匯出或匯入。"
                                } catch {
                                    show(PocketError(error))
                                }
                            }
                        }
                        .disabled(busy)
                        .accessibilityIdentifier("data-reset-settings")
                    }
                }
            }
            Section {
                Button("刪除所有個人行程", systemImage: "calendar.badge.minus", role: .destructive) { confirmingClearEvents = true }
                    .disabled(busy || (model.personalCalendar.events.isEmpty && !model.personalCalendar.readFailed))
                    .accessibilityIdentifier("data-clear-personal-events")
                    .confirmationDialog("刪除所有個人行程？", isPresented: $confirmingClearEvents, titleVisibility: .visible) {
                        Button("全部刪除", role: .destructive) {
                            do {
                                try model.personalCalendar.clear()
                                settingsDamaged = false
                                message = "已刪除所有個人行程。"
                            } catch {
                                settingsDamaged = false
                                message = "無法刪除行程，請再試一次。"
                            }
                        }
                        Button("取消", role: .cancel) {}
                    } message: {
                        Text("這會清除這部裝置上的所有個人行程。")
                    }
            }
            Section {
                if model.isDeletingFromSettings {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text("正在刪除資料…").foregroundStyle(.secondary)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("data-deleting")
                }
                Button("刪除這台裝置上的資料", systemImage: "trash", role: .destructive) { confirmingDelete = true }
                    .disabled(busy)
                    .accessibilityIdentifier("data-delete")
                .alert("刪除這台裝置上的所有資料？", isPresented: $confirmingDelete) {
                    Button("刪除資料", role: .destructive) {
                        settingsDamaged = false
                        message = nil
                        Task { await model.deleteAllDataFromSettings() }
                    }
                    .accessibilityIdentifier("data-delete-confirm")
                    Button("取消", role: .cancel) {}
                        .accessibilityIdentifier("data-delete-cancel")
                } message: {
                    Text("這個動作無法復原。")
                }
            } footer: {
                Text("會登出帳號並清除所有設定、收藏與已讀狀態，無法復原。App 鎖定維持原本的設定，要關閉請到「App 鎖定」並通過驗證。")
            }
        }
        .onChange(of: message) { _, message in
            if let message { AccessibilityNotification.Announcement(message).post() }
        }
        .sheet(isPresented: $showingBackupScope) {
            NavigationStack {
                SettingsForm(title: "備份範圍") {
                    Section("包含") {
                        Text("外觀、啟動與通知偏好、排程暫停時段、公告提醒、首頁配置，以及目前解鎖帳號的自訂科目。")
                    }
                    Section("不包含") {
                        Text("登入資料、授權碼、App 鎖定、系統權限、桌面小工具設定和個人行程。換裝置後需重新選擇倒數使用的個人行程。")
                    }
                }
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("完成") { showingBackupScope = false }
                    }
                }
            }
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json, .plainText]) { result in
            guard case .success(let url) = result else { return }
            backupProgress = "正在讀取備份…"
            Task {
                defer { backupProgress = nil }
                guard let text = await Task.detached(priority: .userInitiated, operation: {
                    try? PocketSettingsFile(contentsOf: url).text
                }).value else {
                    settingsDamaged = false
                    message = "無法讀取這個檔案。"
                    return
                }
                do {
                    let document = try await model.inspectSettings(text)
                    pendingImport = PendingImport(text: text, document: document)
                } catch {
                    let failure = PocketError(error)
                    show(failure)
                    if failure.kind == .invalidInput { message = "這不是壢中 Pocket 的設定備份。" }
                }
            }
        }
        .sheet(item: $pendingImport) { pending in
            ImportPreviewView(pending: pending, handleFailure: { error in
                guard Self.requiresSettingsReset(error) else { return false }
                show(error)
                return true
            }) { includeSubjects, authority in
                try await model.importSettings(pending.text, includeSubjects: includeSubjects, authority: authority)
                message = "已匯入設定。"
                settingsDamaged = false
            }
        }
        .fileExporter(
            isPresented: $exporting, document: exported, contentType: .json, defaultFilename: PocketSettingsFile.defaultFilename
        ) { result in
            switch result {
            case .success:
                settingsDamaged = false
                message = "已匯出設定。"
            case .failure(let error as CocoaError) where error.code == .userCancelled:
                break
            case .failure:
                settingsDamaged = false
                message = "無法儲存備份，請再試一次。"
            }
        }
    }
}

/// 進階：JSON 編輯, as on Android: the backup as text, checked and previewed exactly like an
/// imported file before anything is replaced.
struct SettingsJSONEditorView: View {
    @Environment(AppModel.self) private var model
    @State private var draft = ""
    @State private var message: String?
    @State private var pendingImport: PendingImport?
    @State private var working = false
    @FocusState private var editing: Bool

    var body: some View {
        GeometryReader { viewport in
            editorForm(height: min(420, max(112, viewport.size.height * 0.45)))
        }
        .scrollDismissesKeyboard(.interactively)
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("完成") { editing = false }
            }
        }
        .onChange(of: message) { _, message in
            if let message { AccessibilityNotification.Announcement(message).post() }
        }
        .task { await load() }
        .sheet(item: $pendingImport) { pending in
            ImportPreviewView(pending: pending) { includeSubjects, authority in
                try await model.importSettings(pending.text, includeSubjects: includeSubjects, authority: authority)
                await load()
                message = "已套用設定。"
            }
        }
    }

    private func editorForm(height: CGFloat) -> some View {
        SettingsForm(title: "JSON 編輯") {
            Section {
                TextEditor(text: $draft)
                    .font(.footnote.monospaced())
                    .frame(height: height)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                    .focused($editing)
                    .disabled(working)
                    .accessibilityLabel("設定 JSON")
                    .accessibilityIdentifier("json-editor")
            }
            if let message {
                Section {
                    Text(message).font(.subheadline).accessibilityIdentifier("json-message")
                }
            }
            Section {
                Button("套用 JSON", systemImage: "checkmark.circle") { inspect() }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("json-apply")
                Button("複製", systemImage: "doc.on.doc") { UIPasteboard.general.string = draft }
                    .disabled(draft.isEmpty)
                    .accessibilityIdentifier("json-copy")
                Button("重設草稿", systemImage: "arrow.counterclockwise") { Task { await load() } }
                    .accessibilityIdentifier("json-reset")
            }
            .disabled(working)
        }
    }

    /// The current settings, as an export would write them.
    private func load() async {
        guard !working else { return }
        working = true
        editing = false
        defer { working = false }
        do {
            draft = try await model.exportSettings()
            message = nil
        } catch {
            message = PocketError(error).message
        }
    }

    private func inspect() {
        guard !working else { return }
        working = true
        editing = false
        let text = draft
        Task {
            defer { working = false }
            do {
                pendingImport = PendingImport(text: text, document: try await model.inspectSettings(text))
                message = nil
            } catch {
                let failure = PocketError(error)
                message = failure.kind == .invalidInput ? "這不是壢中 Pocket 的設定備份。" : failure.message
            }
        }
    }
}

struct PendingImport: Identifiable {
    let id = UUID()
    let text: String
    let document: SettingsBackupDocument
}

/// What a backup will change, confirmed before anything is overwritten.
struct ImportPreviewView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let pending: PendingImport
    var handleFailure: (PocketError) -> Bool = { _ in false }
    let onConfirm: (Bool, AppModel.SettingsRestoreAuthority?) async throws -> Void
    @State private var includeSubjects = true
    @State private var restoring = false
    @State private var message: String?

    private var subjectCount: Int? { pending.document.subjects.map(\.count) }
    private var disabledWidgets: Int { pending.document.overview.filter { !$0.enabled }.count }

    var body: some View {
        NavigationStack {
            SettingsForm(title: "還原備份") {
                Section {
                    LabeledContent("首頁元件", value: disabledWidgets > 0
                        ? "\(pending.document.overview.count) 個（含 \(disabledWidgets) 個停用）"
                        : "\(pending.document.overview.count) 個")
                } header: {
                    Text("目前的設定與首頁配置將被取代。")
                }
                Section {
                    if let subjectCount {
                        if canApplySubjects {
                            Toggle("還原自訂科目（\(subjectCount) 筆）", isOn: $includeSubjects)
                                .disabled(restoring)
                                .accessibilityIdentifier("import-subjects")
                        } else {
                            LabeledContent("自訂科目", value: "\(subjectCount) 筆")
                        }
                    }
                } footer: {
                    Text(Self.subjectFooter(subjectCount: subjectCount, canImportSubjects: model.canImportSubjects))
                }
                if restoring {
                    Section { ProgressView("正在還原…") }
                }
                if let message {
                    Section { Text(message).foregroundStyle(PocketColor.negative) }
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(restoring)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("確認還原") {
                        let authority = model.settingsRestoreAuthority
                        let applySubjects = includeSubjects && canApplySubjects
                        restoring = true
                        message = nil
                        Task {
                            defer { restoring = false }
                            do {
                                try await onConfirm(applySubjects, authority)
                                dismiss()
                            } catch {
                                let failure = PocketError(error)
                                if handleFailure(failure) {
                                    dismiss()
                                } else {
                                    message = failure.message
                                }
                            }
                        }
                    }
                        .disabled(restoring)
                        .accessibilityIdentifier("import-confirm")
                }
            }
            .onChange(of: message) { _, message in
                if let message { AccessibilityNotification.Announcement(message).post() }
            }
        }
        .interactiveDismissDisabled(restoring)
    }

    private var canApplySubjects: Bool { model.canImportSubjects && subjectCount != nil }

    static func subjectFooter(subjectCount: Int?, canImportSubjects: Bool) -> String {
        guard subjectCount != nil else { return "備份未包含自訂科目，現有設定會保留。" }
        guard canImportSubjects else { return "尚未登入，這次保留現有自訂科目。" }
        if subjectCount == 0 { return "開啟此選項會清除目前登入帳號的所有自訂科目；關閉則保留。" }
        return "套用至目前登入的帳號。"
    }
}

/// SIL Open Font License texts for the fonts bundled with the app (DESIGN.md).
struct FontLicensesView: View {
    private static let fonts = [("Huninn 粉圓", "Huninn-OFL"), ("Outfit", "Outfit-OFL")]

    var body: some View {
        SettingsForm(title: "開源授權") {
            ForEach(Self.fonts, id: \.1) { name, file in
                Section {
                    NavigationLink(name) { FontLicenseText(title: name, resource: file) }
                        .accessibilityIdentifier("license-\(file)")
                } footer: {
                    Text("以 SIL Open Font License 1.1 授權並隨 App 封裝。")
                }
            }
        }
    }
}

private struct FontLicenseText: View {
    let title: String
    let resource: String

    var body: some View {
        ScrollView {
            Text(Self.text(resource))
                .font(.footnote.monospaced())
                .foregroundStyle(PocketColor.onSurface)
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding()
        }
        .background(PocketColor.background)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }

    static func text(_ resource: String) -> String {
        Bundle.main.url(forResource: resource, withExtension: "txt")
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "找不到授權文字。"
    }
}

struct AboutView: View {
    @Environment(AppModel.self) private var model
    @State private var versionTaps = 0
    @State private var developerMessage: String?
    @State private var feedbackMessage: String?
    @Environment(\.openURL) private var openURL
    private static let sourceCode = URL(string: "https://github.com/alvin000009238/clhs_pocket")!

    var body: some View {
        SettingsForm(title: "關於") {
            Section {
                Button(action: tapVersion) {
                    HStack(spacing: 12) {
                        Image("PocketLogo").resizable().scaledToFit().frame(width: 40, height: 40).accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("壢中 Pocket").font(.headline).foregroundStyle(PocketColor.onSurface)
                            Text("版本 \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")")
                                .font(.footnote.monospacedDigit())
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                    .padding(.vertical, 4)
                }
                .accessibilityIdentifier("about-version")
                .sensoryFeedback(.success, trigger: model.developerEnabled) { _, enabled in enabled }
                if let developerMessage {
                    Text(developerMessage).font(.footnote).foregroundStyle(PocketColor.primary)
                        .accessibilityIdentifier("about-developer-message")
                }
                Link(destination: Self.sourceCode) {
                    LabeledContent {
                        Text("GitHub").foregroundStyle(PocketColor.onSurfaceVariant)
                    } label: {
                        SettingsOptionLabel(icon: "chevron.left.forwardslash.chevron.right", title: "原始碼")
                    }
                }
                .accessibilityIdentifier("about-source")
                Button {
                    if let url = FeedbackForm.allowedURL(FeedbackForm.target) {
                        openURL(url) { accepted in
                            feedbackMessage = accepted ? nil : "無法開啟回饋表單，請稍後再試"
                        }
                    } else {
                        feedbackMessage = "暫時無法取得回饋表單，請稍後再試"
                    }
                } label: {
                    SettingsOptionLabel(icon: "hand.thumbsup", title: "意見回饋")
                }
                .accessibilityIdentifier("about-feedback")
                if let feedbackMessage {
                    Text(feedbackMessage).font(.footnote).foregroundStyle(PocketColor.negative)
                }
                NavigationLink {
                    FontLicensesView()
                } label: {
                    SettingsOptionLabel(icon: "doc.text", title: "開源授權")
                }
                .accessibilityIdentifier("about-licenses")
            } footer: {
                Text(model.live != nil ? "非學校官方 App。登入資訊只保存在這台裝置的鑰匙圈，登出後會一併清除。" : "非學校官方 App。示範資料皆為虛構。")
            }
        }
    }

    /// Ten taps on the version unlock 開發者選項, matching Android.
    private func tapVersion() {
        guard !model.developerEnabled else {
            developerMessage = "開發者選項已開啟"
            return
        }
        versionTaps += 1
        if versionTaps >= 10 {
            versionTaps = 0
            model.developerEnabled = true
            developerMessage = "已開啟開發者選項"
        } else if versionTaps >= 5 {
            developerMessage = "再點 \(10 - versionTaps) 下即可開啟開發者選項"
        }
    }
}

/// The feedback form Android opens. Android reads it from the Remote Config key
/// `feedback_form_url`; iOS has no Firebase, so it ships the same value and the same check.
enum FeedbackForm {
    static let target = "https://forms.gle/T8tbh8qKk88pJyC98"

    /// Only an https Google Forms link, as on Android (`isAllowedFeedbackFormUrl`).
    static func allowedURL(_ value: String) -> URL? {
        guard let components = URLComponents(string: value),
              components.scheme?.lowercased() == "https",
              components.user == nil, components.password == nil,
              components.port == nil || components.port == 443,
              let host = components.host?.lowercased() else { return nil }
        switch host {
        case "forms.gle": guard !components.path.isEmpty, components.path != "/" else { return nil }
        case "docs.google.com": guard components.path.hasPrefix("/forms/") else { return nil }
        default: return nil
        }
        return components.url
    }
}
