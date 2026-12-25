import SwiftUI

@main
struct CLHSPocketApp: App {
    @UIApplicationDelegateAdaptor(PocketAppDelegate.self) private var appDelegate
    @State private var model = AppModel()

    init() {
        PocketFont.installNavigationFonts()
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .preferredColorScheme(model.appearance.colorScheme)
                .environment(\.pocketPureBlack, model.pureBlack)
                .onChange(of: model.pureBlack, initial: true) { _, black in
                    // Dynamic colours resolve from UIKit traits, so the choice is set on every
                    // scene; UIKit then re-resolves colours that are already on screen.
                    for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
                        scene.traitOverrides[PocketPureBlackTrait.self] = black
                    }
                }
                .tint(PocketColor.primary)
                .environment(\.locale, Locale(identifier: "zh_Hant_TW"))
                .pocketPlatform(model)
                .pocketStatusBarInset()
                .onAppear {
                    guard !model.didFinishStartup else { return }
                    DispatchQueue.main.async { model.finishStartup() }
                }
        }
        .commands { PocketCommands(model: model) }
    }
}
