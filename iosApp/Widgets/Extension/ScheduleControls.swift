import AppIntents
import SwiftUI
import WidgetKit

/// Control Center 「開啟課表」.
struct OpenScheduleControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: CoursePause.openScheduleControlKind) {
            ControlWidgetButton(action: OpenScheduleControlIntent()) {
                Label("開啟課表", systemImage: "calendar")
            }
        }
        .displayName("開啟課表")
        .description("直接開啟課表。")
    }
}

/// Control Center 「今日暫停課程提醒」; the same intent as the Live Activity's 暫停一日.
struct CoursePauseControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: CoursePause.controlKind, provider: CoursePauseValueProvider()) { paused in
            ControlWidgetToggle("今日暫停課程提醒", isOn: paused, action: SetCoursePauseIntent()) { isOn in
                Label(isOn ? "已暫停" : "提醒中", systemImage: isOn ? "bell.slash.fill" : "bell.fill")
            }
        }
        .displayName("今日暫停課程提醒")
        .description("今天不再提醒上課，午夜自動恢復。")
    }
}

/// Reads only the pause instant the app mirrors into App Group defaults.
struct CoursePauseValueProvider: ControlValueProvider {
    var previewValue: Bool { false }

    func currentValue() async throws -> Bool {
        CoursePause.isPaused()
    }
}
