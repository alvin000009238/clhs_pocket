import AppIntents
import SwiftUI

// Siri, Shortcuts and Spotlight. Answers come from the App Group timetable snapshot only; every
// other intent just opens the app, where the lock and the sign-in gate still apply.

struct NextLessonIntent: AppIntent {
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresLocalDeviceAuthentication
    static let title: LocalizedStringResource = "下一節課"
    static let description = IntentDescription("從課表回答下一節是什麼課。")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog & ShowsSnippetView {
        let answer = PocketLessonAnswer.load(PocketLessonAnswer.nextLesson)
        return .result(dialog: IntentDialog(stringLiteral: answer.text), view: PocketLessonSnippet(answer: answer))
    }
}

struct TodayScheduleIntent: AppIntent {
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresLocalDeviceAuthentication
    static let title: LocalizedStringResource = "今天的課表"
    static let description = IntentDescription("列出今天的課。")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog & ShowsSnippetView {
        let answer = PocketLessonAnswer.load(PocketLessonAnswer.today)
        return .result(dialog: IntentDialog(stringLiteral: answer.text), view: PocketLessonSnippet(answer: answer))
    }
}

/// Opens a destination through the same router as `clhspocket://` links.
protocol PocketOpenIntent: AppIntent {
    var link: PocketDeepLink { get }
}

extension PocketOpenIntent {
    static var openAppWhenRun: Bool { true }

    @MainActor
    func perform() async throws -> some IntentResult {
        PocketPlatformCoordinator.shared.handle(url: link.url)
        return .result()
    }
}

struct OpenScheduleIntent: PocketOpenIntent {
    static let title: LocalizedStringResource = "打開課表"
    var link: PocketDeepLink { .schedule }
}

struct OpenGradesIntent: PocketOpenIntent {
    static let title: LocalizedStringResource = "打開成績"
    var link: PocketDeepLink { .grades }
}

struct OpenAnnouncementsIntent: PocketOpenIntent {
    static let title: LocalizedStringResource = "打開公告"
    var link: PocketDeepLink { .announcements }
}

struct OpenCalendarIntent: PocketOpenIntent {
    static let title: LocalizedStringResource = "打開行事曆"
    var link: PocketDeepLink { .calendar }
}

struct AddPersonalEventIntent: AppIntent {
    static let title: LocalizedStringResource = "新增個人行程"
    static let description = IntentDescription("在行事曆新增個人行程，可先填好標題與日期。")
    static var openAppWhenRun: Bool { true }

    @Parameter(title: "標題")
    var eventTitle: String?

    @Parameter(title: "日期")
    var date: Date?

    static var parameterSummary: some ParameterSummary {
        Summary("新增「\(\.$eventTitle)」於 \(\.$date)")
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        PocketPlatformCoordinator.shared.openPersonalEvent(
            PersonalEventPrefill(title: eventTitle?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "", day: date)
        )
        return .result()
    }
}

struct PocketAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: NextLessonIntent(),
            phrases: ["\(.applicationName)下一節課", "\(.applicationName)下一節是什麼課", "用\(.applicationName)查下一節課"],
            shortTitle: "下一節課", systemImageName: "clock"
        )
        AppShortcut(
            intent: TodayScheduleIntent(),
            phrases: ["\(.applicationName)今天的課表", "\(.applicationName)今天有什麼課"],
            shortTitle: "今天的課表", systemImageName: "list.bullet.rectangle"
        )
        AppShortcut(
            intent: OpenScheduleIntent(),
            phrases: ["打開\(.applicationName)課表", "\(.applicationName)課表"],
            shortTitle: "課表", systemImageName: "calendar"
        )
        AppShortcut(
            intent: OpenGradesIntent(),
            phrases: ["打開\(.applicationName)成績", "\(.applicationName)成績"],
            shortTitle: "成績", systemImageName: "chart.bar.fill"
        )
        AppShortcut(
            intent: OpenAnnouncementsIntent(),
            phrases: ["打開\(.applicationName)公告", "\(.applicationName)公告"],
            shortTitle: "公告", systemImageName: "megaphone"
        )
        AppShortcut(
            intent: OpenCalendarIntent(),
            phrases: ["打開\(.applicationName)行事曆", "\(.applicationName)行事曆"],
            shortTitle: "行事曆", systemImageName: "calendar.badge.clock"
        )
        AppShortcut(
            intent: AddPersonalEventIntent(),
            phrases: ["在\(.applicationName)新增行程", "\(.applicationName)新增個人行程"],
            shortTitle: "新增個人行程", systemImageName: "calendar.badge.plus"
        )
    }
}
