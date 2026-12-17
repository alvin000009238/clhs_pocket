import PocketShared
import SwiftUI

/// Android's 單日 schedule: weekday chips above one page per weekday, swiped sideways, each a
/// list of scheduled periods with time, teacher and room.
struct ScheduleDayView: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pagePosition = ScrollPosition(idType: Int32.self)
    @State private var chipPosition = ScrollPosition(idType: Int32.self)
    let schedule: PocketSchedule
    let clock: PocketClock
    @Binding var selectedDay: Int32?
    let onSelect: (PocketScheduleCell, PocketPeriod, PocketCellStatus) -> Void

    /// The weekday shown: the chosen one, else today, else the first school day.
    private var shownDay: Int32? {
        let days = schedule.days.map(\.dayOfWeek)
        if let selectedDay, days.contains(selectedDay) { return selectedDay }
        return schedule.days.first(where: \.isToday)?.dayOfWeek ?? days.first
    }

    var body: some View {
        let cellsByDay = Dictionary(grouping: schedule.cells, by: \.dayOfWeek)
        VStack(alignment: .leading, spacing: 12) {
            dayChips(cellsByDay)
            ScrollView(.horizontal) {
                HStack(alignment: .top, spacing: 0) {
                    ForEach(schedule.days, id: \.dayOfWeek) { day in
                        ScheduleDayPage(
                            day: day, periods: schedule.periods, cells: cellsByDay[day.dayOfWeek] ?? [],
                            minuteOfDay: Int(clock.minuteOfDay), onSelect: onSelect
                        )
                            .containerRelativeFrame(.horizontal)
                            .id(day.dayOfWeek)
                    }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging)
            .scrollIndicators(.hidden)
            .scrollPosition($pagePosition, anchor: .center)
            .onChange(of: shownDay, initial: true) { alignPage() }
            .onChange(of: schedule.days) { alignPage() }
            .onScrollGeometryChange(for: CGFloat.self) { $0.containerSize.width } action: { oldWidth, width in
                guard width > 0, abs(width - oldWidth) > 0.5, let shownDay else { return }
                var transaction = Transaction(animation: nil)
                transaction.disablesAnimations = true
                withTransaction(transaction) {
                    pagePosition.scrollTo(id: shownDay, anchor: .center)
                }
            }
            .onScrollPhaseChange { previous, phase, context in
                guard phase == .idle,
                      previous == .interacting || previous == .decelerating || previous == .animating else { return }
                let geometry = context.geometry
                let pageWidth = geometry.containerSize.width
                guard pageWidth > 0 else { return }
                let page = Int(((geometry.contentOffset.x + geometry.contentInsets.leading) / pageWidth).rounded())
                guard schedule.days.indices.contains(page) else { return }
                let day = schedule.days[page].dayOfWeek
                guard day != shownDay else { return }
                selectedDay = day
            }
            .accessibilityIdentifier("schedule-day-pages")
        }
        .frame(maxWidth: sizeClass == .regular ? 760 : .infinity)
        .frame(maxWidth: .infinity)
        .sensoryFeedback(.selection, trigger: selectedDay)
    }

    private func dayChips(_ cellsByDay: [Int32: [PocketScheduleCell]]) -> some View {
        ViewThatFits(in: .horizontal) {
            chipRow(cellsByDay)
            ScrollView(.horizontal) {
                chipRow(cellsByDay)
                    .scrollTargetLayout()
            }
            .scrollPosition($chipPosition, anchor: .center)
            .onChange(of: shownDay, initial: true) { _, day in
                if let day {
                    withAnimation(reduceMotion ? nil : .snappy) { chipPosition.scrollTo(id: day, anchor: .center) }
                }
            }
            .defaultScrollAnchor(.center, for: .alignment)
            .scrollIndicators(.hidden)
        }
    }

    private func alignPage() {
        if let shownDay, pagePosition.viewID(type: Int32.self) != shownDay {
            pagePosition.scrollTo(id: shownDay, anchor: .center)
        }
    }

    private func chipRow(_ cellsByDay: [Int32: [PocketScheduleCell]]) -> some View {
        HStack(spacing: 8) {
            ForEach(schedule.days, id: \.dayOfWeek) { day in
                let selected = day.dayOfWeek == shownDay
                let changed = cellsByDay[day.dayOfWeek]?.contains { $0.change != .none } ?? false
                Button {
                    if reduceMotion { selectedDay = day.dayOfWeek } else {
                        withAnimation(.snappy) { selectedDay = day.dayOfWeek }
                    }
                } label: {
                    ScheduleDayChip(day: day, selected: selected, changed: changed, showsDate: schedule.scope == .currentWeek)
                }
                .buttonStyle(SchedulePressStyle())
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
    @ScaledMetric(relativeTo: .subheadline) private var minHeight: CGFloat = 64
    @ScaledMetric(relativeTo: .subheadline) private var minWidth: CGFloat = 40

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
        .frame(minWidth: minWidth, maxWidth: .infinity, minHeight: minHeight)
        .background(selected ? PocketColor.primaryContainer : PocketColor.surfaceLow, in: ScheduleShape.panel)
        .overlay {
            if day.isToday { ScheduleShape.panel.strokeBorder(PocketColor.primary, lineWidth: 1.5) }
        }
        .contentShape(ScheduleShape.panel)
    }
}

/// One weekday: list consecutive lessons as separate periods, unlike the merged week board.
private struct ScheduleDayPage: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let day: PocketScheduleDay
    let periods: [PocketPeriod]
    let cells: [PocketScheduleCell]
    let minuteOfDay: Int
    let onSelect: (PocketScheduleCell, PocketPeriod, PocketCellStatus) -> Void

    private struct Row: Identifiable {
        let period: PocketPeriod
        let cell: PocketScheduleCell
        var id: Int32 { period.number }

        func status(at minuteOfDay: Int?) -> PocketCellStatus {
            guard let minuteOfDay, cell.span > 1, cell.change != .cancelled else { return cell.status }
            func minutes(_ time: String) -> Int? {
                let parts = time.split(separator: ":")
                guard parts.count == 2, let hour = Int(parts[0]), let minute = Int(parts[1]) else { return nil }
                return hour * 60 + minute
            }
            guard let start = minutes(period.start), let end = minutes(period.end) else { return .normal }
            if minuteOfDay >= end { return .ended }
            return minuteOfDay >= start ? .current : .normal
        }

        func isHighlighted(at minuteOfDay: Int?) -> Bool {
            cell.change != .none || status(at: minuteOfDay) == .current
        }
    }

    private var rows: [Row] {
        let periodByNumber = Dictionary(uniqueKeysWithValues: periods.map { ($0.number, $0) })
        return cells.flatMap { cell in
            (cell.period..<(cell.period + cell.span)).compactMap { number in
                periodByNumber[number].map { Row(period: $0, cell: cell) }
            }
        }.sorted { $0.period.number < $1.period.number }
    }

    var body: some View {
        let rows = rows
        let minute = day.isToday ? minuteOfDay : nil
        VStack(spacing: 0) {
            if !rows.isEmpty {
                ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                    ScheduleDayRow(period: row.period, cell: row.cell,
                                   status: row.status(at: minute), onSelect: onSelect)
                    if index + 1 < rows.count {
                        let next = rows[index + 1]
                        if row.period.number <= 4, next.period.number >= 5 {
                            lunch
                        } else if row.isHighlighted(at: minute) || next.isHighlighted(at: minute) {
                            Spacer().frame(height: 4)
                        } else {
                            Rectangle()
                                .fill(PocketColor.outline.opacity(0.45))
                                .frame(height: 1)
                                .padding(.horizontal, 16)
                                .accessibilityHidden(true)
                        }
                    }
                }
            } else {
                VStack(spacing: 6) {
                    Text("當日無課程").font(.headline)
                    Text("可選擇其他日期查看課表").foregroundStyle(PocketColor.onSurfaceVariant)
                }
                .multilineTextAlignment(.center)
                .padding(16)
                .frame(maxWidth: .infinity, minHeight: 120)
            }
        }
        .padding(ScheduleShape.inset)
        .background(PocketColor.surfaceLow, in: ScheduleShape.panel)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("週\(day.label)")
    }

    private var lunch: some View {
        HStack(spacing: 8) {
            Rectangle().fill(PocketColor.outline.opacity(0.45)).frame(height: 1)
            Text("午休 12:00–13:00")
                .font(.caption.weight(.medium))
                .monospacedDigit()
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
                .layoutPriority(1)
                .fixedSize(horizontal: !typeSize.isAccessibilitySize, vertical: true)
            Rectangle().fill(PocketColor.outline.opacity(0.45)).frame(height: 1)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
    }
}

private struct ScheduleDayRow: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let period: PocketPeriod
    let cell: PocketScheduleCell
    let status: PocketCellStatus
    let onSelect: (PocketScheduleCell, PocketPeriod, PocketCellStatus) -> Void
    @ScaledMetric(relativeTo: .caption) private var timeWidth: CGFloat = 60

    private var periodText: String {
        "第 \(period.number) 節"
    }

    private var timeText: String {
        [period.start, period.end].filter { !$0.isEmpty }.joined(separator: "–")
    }

    var body: some View {
        Button { onSelect(cell, period, status) } label: { content }
            .buttonStyle(SchedulePressStyle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityText)
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier("schedule-day-row-\(cell.dayOfWeek)-\(period.number)")
    }

    private var content: some View {
        let isCurrent = status == .current
        let isCancelled = cell.change == .cancelled
        let isChanged = cell.change != .none
        let dimmed = status == .ended
        let fill = isChanged ? PocketColor.tertiaryContainer : isCurrent ? PocketColor.primaryContainer : .clear
        let ink = isChanged ? PocketColor.onTertiaryContainer : isCurrent ? PocketColor.onPrimaryContainer : PocketColor.onSurface
        let secondaryInk = isCurrent || isChanged ? ink.opacity(0.85) : PocketColor.onSurfaceVariant
        let detail = [cell.teacher, cell.classroom].filter { !$0.isEmpty }.joined(separator: " · ")
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
            : AnyLayout(HStackLayout(spacing: 8))
        return layout {
            if typeSize.isAccessibilitySize {
                let periodLabel = Text(periodText).bold().foregroundColor(ink)
                let timeLabel = Text(timeText).foregroundColor(secondaryInk)
                Group {
                    if timeText.isEmpty {
                        periodLabel
                    } else {
                        ViewThatFits(in: .horizontal) {
                            Text("\(periodLabel) \(timeLabel)")
                                .fixedSize(horizontal: true, vertical: false)
                            VStack(alignment: .leading, spacing: 2) {
                                periodLabel
                                timeLabel
                            }
                        }
                    }
                }
                .font(.caption)
                .monospacedDigit()
            } else {
                VStack(alignment: .leading, spacing: 2) {
                    Text(periodText)
                        .font(.caption.weight(.bold))
                        .foregroundStyle(ink)
                    if !timeText.isEmpty {
                        Text([period.start, period.end].filter { !$0.isEmpty }.joined(separator: "\n"))
                            .font(.caption)
                            .foregroundStyle(secondaryInk)
                    }
                }
                .monospacedDigit()
                .frame(width: min(timeWidth, 132), alignment: .leading)
            }
            HStack(spacing: 8) {
                Capsule()
                    .fill(PocketColor.subject(light: cell.colorLight, dark: cell.colorDark))
                    .frame(width: 4, height: 44)
                VStack(alignment: .leading, spacing: 2) {
                    Text(cell.subject)
                        .font(.headline)
                        .strikethrough(isCancelled)
                        .foregroundStyle(ink)
                    if !detail.isEmpty {
                        Text(detail)
                            .font(.subheadline)
                            .foregroundStyle(secondaryInk)
                    }
                }
            }
        }
        .opacity(dimmed ? 0.65 : 1)
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .fixedSize(horizontal: false, vertical: true)
        .background(fill, in: ScheduleShape.tile)
        .overlay {
            if isCurrent { ScheduleShape.tile.strokeBorder(PocketColor.primary, lineWidth: 1.5) }
        }
        .contentShape(ScheduleShape.tile)
    }

    private var accessibilityText: String {
        var parts = [periodText, timeText, cell.subject, cell.teacher, cell.classroom]
        if status == .current { parts.append("上課中") }
        if status == .ended { parts.append("已下課") }
        if !cell.changeNote.isEmpty { parts.append(cell.changeNote) }
        return parts.filter { !$0.isEmpty }.joined(separator: "，")
    }
}
