import ImageIO
import PhotosUI
import PocketShared
import SwiftUI
import UniformTypeIdentifiers

struct PersonalView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var colorScheme
    @State private var showingLogin = false
    @State private var confirmingSignOut = false
    @State private var photoItem: PhotosPickerItem?
    @State private var choosingPhoto = false
    @State private var photoError: String?

    var body: some View {
        @Bindable var model = model
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                    profileCard

                    section("外觀與啟動") {
                        VStack(alignment: .leading, spacing: 12) {
                            Picker("主題", selection: $model.appearance) {
                                ForEach(PocketAppearance.allCases) { Text($0.title).tag($0) }
                            }
                            .modifier(PersonalThemePickerStyle())
                            .accessibilityIdentifier("appearance-picker")
                            .sensoryFeedback(.selection, trigger: model.appearance)
                            Toggle(isOn: $model.pureBlack) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("AMOLED 純黑")
                                    Text("深色模式使用純黑背景")
                                        .font(.footnote)
                                        .foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                            }
                            .disabled((model.appearance.colorScheme ?? colorScheme) != .dark)
                            .accessibilityIdentifier("pure-black-toggle")
                            .sensoryFeedback(.selection, trigger: model.pureBlack)
                            Toggle("啟動時開啟課表", isOn: $model.startOnSchedule)
                                .accessibilityIdentifier("start-on-schedule")
                                .sensoryFeedback(.selection, trigger: model.startOnSchedule)
                        }
                        .tint(PocketColor.primary)
                        .padding(12)
                    }

                    section("通知與提醒") {
                        VStack(spacing: 0) {
                            navRow("bell.badge", "通知", model.notificationsEnabled ? "已開啟" : "已關閉") { NotificationSettingsView() }
                            navRow("moon.zzz", "安靜時段", model.pauseEnabled ? "\(SettingsFormat.time(model.pauseStart)) – \(SettingsFormat.time(model.pauseEnd))" : "未啟用") { BackgroundPauseView() }
                        }
                    }

                    section("首頁資料") {
                        navRow("cloud.sun", "天氣來源", SettingsFormat.weatherSources.first { $0.id == model.weatherSource }?.title ?? "") { WeatherSourceView() }
                    }

                    section("資料與隱私") {
                        VStack(spacing: 0) {
                            navRow("externaldrive", "資料管理", "") { DataSettingsView() }
                            navRow("chart.bar", "使用統計", "") { UsageStatisticsView() }
                            navRow("lock", "App 鎖定", model.appLockEnabled ? "已開啟" : "已關閉") { AppLockSettingsView() }
                        }
                    }

                    section("關於") {
                        VStack(spacing: 0) {
                            navRow("info.circle", "關於", "") { AboutView() }
                            if model.developerEnabled {
                                navRow("hammer", "開發者選項", "") { DeveloperSettingsView() }
                            }
                        }
                    }

                    if model.isSignedIn {
                        signOutButton
                    }
                }
                .frame(maxWidth: 640)
                .pocketPage()
            }
            .pocketScrollEdge()
            .background(PocketColor.background.ignoresSafeArea())
            .navigationTitle("個人")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .preferredColorScheme(model.appearance.colorScheme)
        .environment(\.pocketPureBlack, model.pureBlack)
        .onAppear { model.usage.record(.personalOpen) }
        .sheet(isPresented: $showingLogin) {
            LoginView()
        }
        .sensoryFeedback(.selection, trigger: showingLogin) { _, shown in shown }
        // The root view's alert cannot show over this sheet, so a failed sign-out cleanup is shown here.
        .alert("帳號資料", isPresented: Binding(get: { model.accountError != nil }, set: { if !$0 { model.accountError = nil } })) {
            Button("好") { model.accountError = nil }
        } message: {
            Text(model.accountError ?? "")
        }
    }

    private func navRow(_ icon: String, _ title: String, _ value: String, @ViewBuilder destination: @escaping () -> some View) -> some View {
        NavigationLink {
            destination()
        } label: {
            HStack(spacing: 14) {
                PocketIconTile(systemImage: icon, size: 40, semantic: true)
                if typeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title).foregroundStyle(PocketColor.onSurface)
                        if !value.isEmpty {
                            Text(value).font(.subheadline).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                    Spacer(minLength: 8)
                } else {
                    Text(title).foregroundStyle(PocketColor.onSurface)
                    Spacer(minLength: 8)
                    if !value.isEmpty {
                        Text(value)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .multilineTextAlignment(.trailing)
                    }
                }
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(PocketColor.outline)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(minHeight: 60)
            .contentShape(.rect)
        }
        .buttonStyle(PersonalPressStyle())
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("settings-\(title)")
    }

    /// Tapping the avatar picks a photo, stored for this account only. Once a photo is set the tap
    /// opens a menu instead, so removing it does not depend on discovering a long press.
    private func avatarPicker(_ profile: PocketProfile) -> some View {
        Group {
            if model.profilePhoto != nil {
                Menu {
                    Button("更換大頭貼", systemImage: "photo.on.rectangle") { choosingPhoto = true }
                    removePhotoButton
                } label: {
                    avatar(profile)
                }
            } else {
                Button { choosingPhoto = true } label: { avatar(profile) }
            }
        }
        .buttonStyle(PersonalPressStyle())
        .accessibilityLabel(model.profilePhoto == nil ? "設定大頭貼" : "更換大頭貼")
        .accessibilityIdentifier("profile-photo")
        .contextMenu {
            if model.profilePhoto != nil { removePhotoButton }
        }
        .accessibilityActions {
            if model.profilePhoto != nil {
                Button("移除大頭貼", systemImage: "trash", role: .destructive) { savePhoto(nil) }
            }
        }
        .photosPicker(isPresented: $choosingPhoto, selection: $photoItem, matching: .images, photoLibrary: .shared())
        .onChange(of: photoItem) { _, item in
            guard let item else { return }
            photoItem = nil
            let owner = photoOwner
            Task {
                let data = try? await item.loadTransferable(type: Data.self)
                let photo = await Task.detached(priority: .userInitiated) {
                    data.flatMap { ProfilePhoto.prepared($0) }
                }.value
                guard photoOwner == owner else { return }
                guard let photo else {
                    photoError = "無法讀取這張照片。"
                    return
                }
                // Another account signed in while the photo loaded; it was not chosen for that one.
                savePhoto(photo)
            }
        }
        .alert("大頭貼", isPresented: Binding(get: { photoError != nil }, set: { if !$0 { photoError = nil } })) {
            Button("好") { photoError = nil }
        } message: {
            Text(photoError ?? "")
        }
    }

    private var removePhotoButton: some View {
        Button("移除大頭貼", systemImage: "trash", role: .destructive) { savePhoto(nil) }
            .accessibilityIdentifier("profile-photo-remove")
    }

    private func avatar(_ profile: PocketProfile) -> some View {
        Group {
            if let data = model.profilePhoto, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else if let initial = profile.studentName.first {
                Text(String(initial)).font(PocketFont.display(28, relativeTo: .title))
            } else {
                Image(systemName: "person.fill").font(.title)
            }
        }
        .foregroundStyle(PocketColor.onPrimary)
        .frame(width: 72, height: 72)
        .background(PocketColor.primary)
        .clipShape(.circle)
        .overlay(alignment: .bottomTrailing) {
            Image(systemName: "camera.fill")
                .font(.caption2)
                .foregroundStyle(PocketColor.onSurface)
                .padding(5)
                .background(PocketColor.surface, in: .circle)
                .offset(x: 4, y: 4)
        }
        .contentShape(.circle)
    }

    /// The demo or the signed-in account a picked photo is for.
    private var photoOwner: String? { model.session == .demo ? "demo" : model.live?.session?.authorizationId }

    private func savePhoto(_ photo: Data?) {
        Task {
            do {
                try await model.setProfilePhoto(photo)
            } catch {
                photoError = "大頭貼未能儲存：\(PocketError(error).message)"
            }
        }
    }

    private var signOutButton: some View {
        Button {
            confirmingSignOut = true
        } label: {
            Label(model.session == .demo ? "登出示範帳號" : "登出帳號", systemImage: "rectangle.portrait.and.arrow.right")
                .font(.headline)
                .foregroundStyle(PocketColor.negative)
                .frame(maxWidth: .infinity, minHeight: 56)
                .contentShape(.capsule)
        }
        .buttonStyle(PersonalPressStyle())
        .accessibilityIdentifier("sign-out")
        .confirmationDialog(
            model.session == .demo ? "登出示範帳號？" : "登出校務帳號？",
            isPresented: $confirmingSignOut, titleVisibility: .visible
        ) {
            Button("登出", role: .destructive) { model.signOut() }
                .accessibilityIdentifier("sign-out-confirm")
            Button("取消", role: .cancel) {}
        } message: {
            Text(model.session == .demo ? "示範資料會清除，可以隨時再進入示範。" : "這台裝置上的成績、課表與快取會一併清除。")
        }
    }

    @ViewBuilder
    private var profileCard: some View {
        if model.isSignedIn {
            let profile = model.profile
            PersonalHero {
                let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 18))
                layout {
                    avatarPicker(profile)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(profile.studentName.isEmpty ? "學生帳號" : profile.studentName)
                            .font(PocketFont.display(26, relativeTo: .title))
                            .foregroundStyle(PocketColor.onSecondaryContainer)
                            .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                        Text(Self.classLine(profile))
                            .font(.subheadline)
                            .foregroundStyle(PocketColor.onSecondaryContainer.opacity(0.85))
                        Text(profile.isDemo ? "示範帳號 \(profile.studentNo)" : profile.studentNo.isEmpty ? "學號讀取中" : "學號 \(profile.studentNo)")
                            .font(.footnote)
                            .foregroundStyle(PocketColor.onSecondaryContainer)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        } else {
            PersonalHero {
                VStack(alignment: .leading, spacing: 8) {
                    Text("訪客模式")
                        .font(PocketFont.display(26, relativeTo: .title))
                        .foregroundStyle(PocketColor.onSecondaryContainer)
                    Text("登入後顯示學生資訊，並可使用個人課表、成績與帳號安全設定。")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSecondaryContainer.opacity(0.85))
                    Button {
                        showingLogin = true
                    } label: {
                        Text(model.loginActionTitle)
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 18)
                            .padding(.vertical, 8)
                            .frame(minHeight: 44)
                            .foregroundStyle(PocketColor.onPrimary)
                            .background(PocketColor.primary, in: .capsule)
                    }
                    .buttonStyle(PersonalPressStyle())
                    .accessibilityIdentifier("personal-login")
                    .padding(.top, 8)
                }
            }
        }
    }

    /// "高二 30 班 · 12 號", or the signed-in state when class and seat are unavailable.
    static func classLine(_ profile: PocketProfile) -> String {
        let parts = [profile.className, profile.seatNo.isEmpty ? "" : "\(profile.seatNo) 號"].filter { !$0.isEmpty }
        return parts.isEmpty ? "已登入" : parts.joined(separator: " · ")
    }

    private func section(_ title: String, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            PocketSectionHeader(title: title)
            PocketCard(padding: 8) { content() }
        }
    }

}

private struct PersonalThemePickerStyle: ViewModifier {
    @Environment(\.dynamicTypeSize) private var typeSize

    func body(content: Content) -> some View {
        if typeSize.isAccessibilitySize {
            content.pickerStyle(.menu)
        } else {
            content.pickerStyle(.segmented)
        }
    }
}

struct PersonalPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.68 : 1)
    }
}

/// A picked photo, scaled down to a small JPEG before it is stored with the account.
enum ProfilePhoto {
    static func prepared(_ data: Data, maxSide: CGFloat = 512) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: Int(maxSide),
              ] as CFDictionary) else { return nil }
        let jpeg = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(jpeg, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, thumbnail, [kCGImageDestinationLossyCompressionQuality: 0.8] as CFDictionary)
        return CGImageDestinationFinalize(destination) ? jpeg as Data : nil
    }
}

/// The account card at the top of 個人, in the same shape as the 首頁 schedule hero.
private struct PersonalHero<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        content
            .padding(.horizontal, 24)
            .padding(.vertical, 26)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(PocketColor.secondaryContainer, in: HomeShape.hero)
    }
}
