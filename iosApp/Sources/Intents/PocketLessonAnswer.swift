import SwiftUI

/// Whether Siri, Shortcuts and Spotlight may answer with timetable facts. The app publishes the
/// setting into the App Group; intents read only that flag and the timetable snapshot, never the
/// Keychain, the session or the school.
enum PocketIntentPrivacy {
    static let restrictedKey = "intents.restricted"
    static let lockedReply = "開啟 App 查看"

    static var appGroupDefaults: UserDefaults? { UserDefaults(suiteName: PocketPlatformID.appGroup) }

    /// App Lock on (or a future widget privacy setting) hides every answer.
    static func publish(restricted: Bool, defaults: UserDefaults? = appGroupDefaults) {
        defaults?.set(restricted, forKey: restrictedKey)
    }

    /// Nothing published yet counts as restricted: an answer is never shown by default.
    static func isRestricted(defaults: UserDefaults? = appGroupDefaults) -> Bool {
        defaults?.object(forKey: restrictedKey) as? Bool ?? true
    }
}

/// What 下一節課 and 今天的課表 say and show, from the authorized App Group snapshot only.
struct PocketLessonAnswer: Equatable {
    var text: String
    var title = ""
    var lessons: [ScheduleSnapshot.Lesson] = []
    /// The lesson in progress or next, highlighted in the snippet.
    var focusId: Int?

    static let locked = PocketLessonAnswer(text: PocketIntentPrivacy.lockedReply)

    static func load(_ make: (ScheduleGlance) -> PocketLessonAnswer, at date: Date = .now) -> PocketLessonAnswer {
        guard !PocketIntentPrivacy.isRestricted() else { return .locked }
        return make(ScheduleSnapshotStore.shared.authorizedGlance(at: date))
    }

    static func nextLesson(_ glance: ScheduleGlance) -> PocketLessonAnswer {
        switch glance.state {
        case .empty, .expired:
            return .locked
        case .inClass:
            guard let current = glance.current else { return .locked }
            var text = "現在是第 \(current.period) 節\(current.subject)，\(current.endText) 下課。"
            if let next = glance.next, glance.nextIsToday { text += "下一節是\(phrase(next))。" }
            return PocketLessonAnswer(text: text, title: "上課中", lessons: [current] + (glance.nextIsToday ? glance.next.map { [$0] } ?? [] : []), focusId: current.id)
        case .startingSoon, .beforeClass:
            guard let next = glance.next else { return .locked }
            return PocketLessonAnswer(text: "下一節是\(phrase(next))。", title: "下一節", lessons: [next], focusId: next.id)
        case .dayDone, .freeDay:
            let rest = glance.state == .dayDone ? "今天的課已經上完了。" : "今天沒有排課。"
            guard let next = glance.next else { return PocketLessonAnswer(text: rest) }
            return PocketLessonAnswer(
                text: rest + "\(glance.nextDayLabel)第一節是\(phrase(next))。", title: glance.nextDayLabel, lessons: [next], focusId: next.id
            )
        }
    }

    static func today(_ glance: ScheduleGlance) -> PocketLessonAnswer {
        switch glance.state {
        case .empty, .expired:
            return .locked
        default:
            guard !glance.today.isEmpty else { return PocketLessonAnswer(text: "今天沒有排課。") }
            let subjects = glance.today.map(\.subject).joined(separator: "、")
            return PocketLessonAnswer(
                text: "今天有 \(glance.today.count) 節課：\(subjects)。", title: "今天的課表",
                lessons: glance.today, focusId: glance.current?.id ?? (glance.nextIsToday ? glance.next?.id : nil)
            )
        }
    }

    private static func phrase(_ lesson: ScheduleSnapshot.Lesson) -> String {
        let room = lesson.classroom.isEmpty ? "" : "，在\(lesson.classroom)"
        return "第 \(lesson.period) 節\(lesson.subject)，\(lesson.startText) 上課\(room)"
    }
}

/// Siri / Shortcuts snippet: the answered lessons as flat rows, the focused one tinted.
struct PocketLessonSnippet: View {
    let answer: PocketLessonAnswer
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if !answer.lessons.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                ForEach(answer.lessons) { lesson in row(lesson) }
            }
            .padding(12)
        }
    }

    private func row(_ lesson: ScheduleSnapshot.Lesson) -> some View {
        let tint = Self.color(scheme == .dark ? lesson.colorDark : lesson.colorLight)
        let focused = lesson.id == answer.focusId
        return HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 2, style: .continuous)
                .fill(tint)
                .frame(width: 4)
            VStack(alignment: .leading, spacing: 2) {
                Text("第 \(lesson.period) 節 · \(lesson.timeText)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(lesson.subject)
                    .font(.headline)
                if typeSize.isAccessibilitySize { classroom(lesson) }
            }
            Spacer(minLength: 8)
            if !typeSize.isAccessibilitySize { classroom(lesson) }
        }
        .padding(.vertical, 8)
        .padding(.horizontal, 10)
        .background(focused ? tint.opacity(0.16) : Color.clear, in: .rect(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func classroom(_ lesson: ScheduleSnapshot.Lesson) -> some View {
        if !lesson.classroom.isEmpty {
            Text(lesson.classroom)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
    }

    static func color(_ argb: Int64) -> Color {
        let value = UInt32(truncatingIfNeeded: argb)
        return Color(
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255
        )
    }
}
