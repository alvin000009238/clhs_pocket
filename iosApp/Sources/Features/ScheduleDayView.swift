import PocketShared
import SwiftUI

/// Android's 單日 schedule: weekday chips above one page per weekday, swiped sideways, each a
/// list of periods with time, teacher and room. Free periods keep their row so times line up.
struct ScheduleDayView: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let schedule: PocketSchedule
    @Binding var selectedDay: Int32?
    let onSelect: (PocketScheduleCell) -> Void

    /// The weekday shown: the chosen one, else today, else the first school day.
    private var shownDay: Int32? {
        let days = schedule.days.map(\.dayOfWeek)
        if let selectedDay, days.contains(selectedDay) { return selectedDay }
        return schedule.days.first(where: \.isToday)?.dayOfWeek ?? days.first
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            dayChips
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 0) {
                    ForEach(schedule.days, id: \.dayOfWeek) { day in
                        ScheduleDayPage(schedule: schedule, day: day, onSelect: onSelect)
                            .containerRelativeFrame(.horizontal)
                            .id(day.dayOfWeek)
                    }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging)
            .scrollIndicators(.hidden)
            .scrollPosition(id: Binding(get: { shownDay }, set: { if let day = $0 { selectedDay = day } }))
            .accessibilityIdentifier("schedule-day-pages")
        }
        .frame(maxWidth: sizeClass == .regular ? 760 : .infinity, alignment: .leading)
        .sensoryFeedback(.selection, trigger: selectedDay)
    }

    private var dayChips: some View {
        HStack(spacing: 6) {
            ForEach(schedule.days, id: \.dayOfWeek) { day in
                let selected = day.dayOfWeek == shownDay
                let changed = schedule.cells.contains { $0.dayOfWeek == day.dayOfWeek && $0.change != .none }
                Button {
                    if reduceMotion { selectedDay = day.dayOfWeek } else {
                        withAnimation(.snappy) { selectedDay = day.dayOfWeek }
                    }
                } label: {
                    ScheduleDayChip(day: day, selected: selected, changed: changed, showsDate: schedule.scope == .currentWeek)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(chipLabel(day, changed: changed))
                .accessibilityAddTraits(selected ? [.isSelected, .isButton] : .isButton)
                .accessibilityIdentifier("schedule-day-\(day.dayOfWeek)")
            }
        }
    }

    private func chipLabel(_ day: PocketScheduleDay, changed: Bool) -> String {
        var parts = ["週\(day.label)"]
        if schedule.scope == .currentWeek, !day.dateText.isEmpty { parts.append(day.dateText) }
        if day.isToday { parts.append("今天") }
        if changed { parts.append("有異動") }
        return parts.joined(separator: "，")
    }
}

private struct ScheduleDayChip: View {
    let day: PocketScheduleDay
    let selected: Bool
    let changed: Bool
    let showsDate: Bool
    @ScaledMetric(relativeTo: .subheadline) private var minHeight: CGFloat = 56

    /// "11/18" → "18"; the weekday is above it.
    private var dayNumber: String {
        day.dateText.split(separator: "/").last.map(String.init) ?? day.dateText
    }

    var body: some View {
        VStack(spacing: 2) {
            Text(day.label)
                .font(.subheadline.weight(selected || day.isToday ? .bold : .medium))
                .foregroundStyle(selected ? PocketColor.onPrimaryContainer : PocketColor.onSurfaceVariant)
            if showsDate, !day.dateText.isEmpty {
                Text(dayNumber)
                    .font(.headline)
                    .monospacedDigit()
                    .foregroundStyle(selected ? PocketColor.onPrimaryContainer : PocketColor.onSurface)
            }
            Circle()
                .fill(changed ? (selected ? PocketColor.onPrimaryContainer : PocketColor.tertiary) : .clear)
                .frame(width: 5, height: 5)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity, minHeight: minHeight)
        .background(selected ? PocketColor.primaryContainer : PocketColor.surfaceLow, in: ScheduleShape.tile)
        .overlay {
            if day.isToday { ScheduleShape.tile.strokeBorder(PocketColor.primary, lineWidth: 1.5) }
        }
        .contentShape(ScheduleShape.tile)
    }
}

/// One weekday: every period in order, with 午休 after the fourth.
private struct ScheduleDayPage: View {
    let schedule: PocketSchedule
    let day: PocketScheduleDay
    let onSelect: (PocketScheduleCell) -> Void

    private struct Row: Identifiable {
        let id: String
        let period: PocketPeriod
        let lastPeriod: PocketPeriod
        let cell: PocketScheduleCell?
    }

    /// A lesson spanning periods takes one row from its first to its last period.
    private var rows: [Row] {
        let periods = schedule.periods
        let cells = schedule.cells.filter { $0.dayOfWeek == day.dayOfWeek }
        var result: [Row] = []
        var index = 0
        while index < periods.count {
            let period = periods[index]
            if let cell = cells.first(where: { $0.period == period.number }) {
                let last = min(index + max(Int(cell.span), 1), periods.count) - 1
                result.append(Row(id: "cell-\(cell.id)", period: period, lastPeriod: periods[last], cell: cell))
                index = last + 1
            } else {
                result.append(Row(id: "free-\(period.number)", period: period, lastPeriod: period, cell: nil))
                index += 1
            }
        }
        return result
    }

    var body: some View {
        let rows = rows
        VStack(spacing: 6) {
            if schedule.cells.contains(where: { $0.dayOfWeek == day.dayOfWeek }) {
                ForEach(rows) { row in
                    ScheduleDayRow(period: row.period, lastPeriod: row.lastPeriod, cell: row.cell, onSelect: onSelect)
                    if row.lastPeriod.number == 4, row.id != rows.last?.id {
                        lunch
                    }
                }
            } else {
                ContentUnavailableView("這天沒有課", systemImage: "sun.max")
                    .frame(minHeight: 220)
            }
        }
        .padding(ScheduleShape.inset)
        .background(PocketColor.surfaceLow, in: ScheduleShape.panel)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("週\(day.label)")
    }

    private var lunch: some View {
        HStack(spacing: 8) {
            Rectangle().fill(PocketColor.outline).frame(height: 1)
            Text("午休")
                .font(.caption.weight(.medium))
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .fixedSize()
            Rectangle().fill(PocketColor.outline).frame(height: 1)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 4)
        .accessibilityHidden(true)
    }
}

private struct ScheduleDayRow: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let period: PocketPeriod
    let lastPeriod: PocketPeriod
    let cell: PocketScheduleCell?
    let onSelect: (PocketScheduleCell) -> Void
    @ScaledMetric(relativeTo: .body) private var timeWidth: CGFloat = 36

    private var periodText: String {
        lastPeriod.number == period.number ? "第 \(period.number) 節" : "第 \(period.number)–\(lastPeriod.number) 節"
    }

    private var timeText: String {
        let end = lastPeriod.end.isEmpty ? period.end : lastPeriod.end
        return [period.start, end].filter { !$0.isEmpty }.joined(separator: "–")
    }

    var body: some View {
        if let cell {
            Button { onSelect(cell) } label: { content(cell) }
                .buttonStyle(.plain)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(accessibilityText(cell))
                .accessibilityAddTraits(.isButton)
                .accessibilityIdentifier("schedule-day-row-\(cell.id)")
        } else {
            freeRow
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(periodText)，\(timeText)，空堂")
        }
    }

    @ViewBuilder
    private var times: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(HStackLayout(spacing: 6)) : AnyLayout(VStackLayout(alignment: .leading, spacing: 1))
        layout {
            Text(lastPeriod.number == period.number ? "\(period.number)" : "\(period.number)–\(lastPeriod.number)")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(PocketColor.onSurface)
            // The row's trailing edge has the full time; at accessibility sizes it moves here.
            if typeSize.isAccessibilitySize {
                Text(timeText)
                    .font(.caption)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
        }
        .monospacedDigit()
        .frame(width: typeSize.isAccessibilitySize ? nil : timeWidth, alignment: .leading)
    }

    private func content(_ cell: PocketScheduleCell) -> some View {
        let isCurrent = cell.status == .current
        let isCancelled = cell.change == .cancelled
        let isChanged = cell.change != .none
        let dimmed = cell.status == .ended || isCancelled
        let fill = isChanged ? PocketColor.tertiaryContainer : isCurrent ? PocketColor.primaryContainer : ScheduleShape.lessonFill
        let ink = isChanged ? PocketColor.onTertiaryContainer : isCurrent ? PocketColor.onPrimaryContainer : PocketColor.onSurface
        let detail = [cell.teacher, cell.classroom].filter { !$0.isEmpty }.joined(separator: " · ")
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
        return layout {
            times
            HStack(spacing: 10) {
                Capsule()
                    .fill(PocketColor.subject(light: cell.colorLight, dark: cell.colorDark))
                    .frame(width: 4)
                    .frame(minHeight: 28)
                    .opacity(dimmed ? 0.45 : 1)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(cell.subject)
                            .font(.body.weight(.semibold))
                            .strikethrough(isCancelled)
                            .foregroundStyle(ink)
                        if isCurrent {
                            Text("上課中")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(PocketColor.primary)
                        }
                    }
                    if !detail.isEmpty {
                        Text(detail)
                            .font(.subheadline)
                            .foregroundStyle(isChanged ? PocketColor.onTertiaryContainer : PocketColor.onSurfaceVariant)
                    }
                    if !cell.changeNote.isEmpty {
                        Text(cell.changeNote)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(PocketColor.onTertiaryContainer)
                    }
                }
                Spacer(minLength: 0)
                if !typeSize.isAccessibilitySize {
                    Text(timeText)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .fixedSize()
                }
            }
        }
        .opacity(dimmed ? 0.6 : 1)
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .background(fill.opacity(dimmed ? 0.6 : 1), in: ScheduleShape.tile)
        .overlay {
            if isCurrent { ScheduleShape.tile.strokeBorder(PocketColor.primary, lineWidth: 2) }
        }
        .contentShape(ScheduleShape.tile)
    }

    private var freeRow: some View {
        HStack(spacing: 12) {
            times
            Text("空堂")
                .font(.subheadline)
                .foregroundStyle(PocketColor.onSurfaceVariant)
            Spacer(minLength: 0)
            if !typeSize.isAccessibilitySize {
                Text(timeText).font(.caption).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    }

    private func accessibilityText(_ cell: PocketScheduleCell) -> String {
        var parts = [periodText, timeText, cell.subject, cell.teacher, cell.classroom]
        if cell.status == .current { parts.append("上課中") }
        if !cell.changeNote.isEmpty { parts.append(cell.changeNote) }
        return parts.filter { !$0.isEmpty }.joined(separator: "，")
    }
}
