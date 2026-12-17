import Foundation

/// Per-widget choices from 編輯小工具, the same as Android's widget settings.
struct ScheduleWidgetOptions: Equatable, Sendable {
    var showsTeacher = true
    var showsClassroom = true
    var showsTime = true
    /// On: after the last lesson the widget moves to the next school day. Off: at midnight.
    var nextDayAfterSchool = true
}

/// The widget's 今天／明天 button. App Group defaults keep only the school day it was pressed
/// on, so it goes back to today by itself the next day.
enum ScheduleWidgetDay {
    static let key = "widget.nextDayShownOn"

    static var defaults: UserDefaults? { UserDefaults(suiteName: PocketPlatformID.appGroup) }

    static func shownOn(_ defaults: UserDefaults? = defaults) -> Int64? {
        guard let defaults, defaults.object(forKey: key) != nil else { return nil }
        return Int64(defaults.integer(forKey: key))
    }

    static func toggle(day: Int64, defaults: UserDefaults? = defaults) {
        if shownOn(defaults) == day {
            defaults?.removeObject(forKey: key)
        } else {
            defaults?.set(Int(day), forKey: key)
        }
    }
}

extension ScheduleGlance {
    /// After school with 放學後顯示下一個上課日 off, today's lessons stay listed until midnight.
    var keepsFinishedDay: Bool { focus == nil && state == .dayDone && !agenda.isEmpty }

    /// The lessons listed beside the focus block.
    var listed: [ScheduleSnapshot.Lesson] { keepsFinishedDay ? agenda : following }
}

extension ScheduleSnapshot {
    /// The widget's glance: `glance(at:)` with the widget's options and its 今天／明天 choice.
    func glance(at date: Date, options: ScheduleWidgetOptions, nextDayShownOn: Int64? = nil) -> ScheduleGlance {
        var glance = glance(at: date)
        guard let entryDay = glance.entryDay else { return glance }
        if !options.nextDayAfterSchool, glance.state == .dayDone, !glance.today.isEmpty {
            // Today's finished lessons stay until midnight.
            glance.next = nil
            glance.nextIsToday = false
            glance.agenda = glance.today
        }
        let showsToday = glance.current != nil || glance.nextIsToday
            || (glance.state == .dayDone && glance.next == nil && !glance.today.isEmpty)
        guard showsToday, let followingDay = lessons.map(\.epochDay).filter({ $0 > entryDay }).min() else {
            return glance
        }
        let following = lessons.filter { $0.epochDay == followingDay }.sorted { $0.startMillis < $1.startMillis }
        guard let first = following.first else { return glance }
        if nextDayShownOn == entryDay {
            var preview = ScheduleGlance(state: .beforeClass, date: date)
            preview.weekLabel = glance.weekLabel
            preview.next = first
            preview.today = glance.today
            preview.agenda = following
            preview.entryDay = entryDay
            preview.previewsNextDay = true
            preview.dayToggle = ScheduleGlance.DayToggle(day: entryDay, label: "今天", forward: false)
            return preview
        }
        let label = followingDay == entryDay + 1
            ? "明天" : ScheduleGlance.weekdayLabels[max(0, min(6, first.dayOfWeek - 1))]
        glance.dayToggle = ScheduleGlance.DayToggle(day: entryDay, label: label, forward: true)
        return glance
    }
}
