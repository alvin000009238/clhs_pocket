import AppIntents
import SwiftUI
import WidgetKit

/// 編輯小工具: Android's widget settings, chosen per widget. Widgets added before this keep
/// working with the defaults, which match what they showed.
struct ScheduleWidgetConfigurationIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "課表"
    static let description = IntentDescription("選擇小工具顯示的課程資訊。")

    @Parameter(title: "任課教師", default: true)
    var showsTeacher: Bool

    @Parameter(title: "上課地點", default: true)
    var showsClassroom: Bool

    @Parameter(title: "上課時間", default: true)
    var showsTime: Bool

    @Parameter(title: "放學後顯示下一個上課日", description: "開啟後，最後一節下課即切換；關閉則於午夜切換", default: true)
    var nextDayAfterSchool: Bool

    init() {}

    var options: ScheduleWidgetOptions {
        ScheduleWidgetOptions(
            showsTeacher: showsTeacher, showsClassroom: showsClassroom,
            showsTime: showsTime, nextDayAfterSchool: nextDayAfterSchool
        )
    }
}

/// The widget's 今天／明天 button; it only flips the App Group flag, then WidgetKit reloads.
struct ToggleScheduleWidgetDayIntent: AppIntent {
    static let title: LocalizedStringResource = "切換今天／明天"
    static let isDiscoverable = false

    @Parameter(title: "上課日")
    var day: Int

    init() {}

    init(day: Int64) {
        self.day = Int(day)
    }

    func perform() async throws -> some IntentResult {
        ScheduleWidgetDay.toggle(day: Int64(day))
        return .result()
    }
}

extension EnvironmentValues {
    @Entry var scheduleWidgetOptions = ScheduleWidgetOptions()
}
