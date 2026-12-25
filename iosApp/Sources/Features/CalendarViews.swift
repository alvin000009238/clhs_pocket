import SwiftUI
@preconcurrency import PocketShared

// MARK: - Calendar

/// Android PR #279's calendar: a month grid with event bars, the selected day, a continuous agenda,
/// search over school and personal events, and personal events added on this device.
struct CalendarListView: View {
    private struct AgendaScrollRequest: Equatable {
        let day: Date
        let id = UUID()
    }

    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var monthRotor
    @Namespace private var agendaRotor
    @State private var pageWidth: CGFloat = 0
    @Environment(\.openURL) private var openURL
    @State private var mode = 0
    @State private var selected: Date?
    @State private var shownMonth: Date?
    @State private var query = ""
    @State private var detail: CalendarItem?
    @State private var editor: PersonalEventEditor.Request?
    @State private var jumping = false
    @State private var agendaScrollRequest: AgendaScrollRequest?
    @State private var visibleAgendaDay: Date?
    /// Android's collapsible month panel: collapsed shows only the selected week above the day.
    @State private var monthCollapsed = false
    @State private var refreshing = false
    @AccessibilityFocusState(for: .voiceOver) private var focusedResult: String?

    private var isLoadingEvents: Bool { model.isCalendarLoading }

    private var today: Date { SchoolCalendar.startOfDay(model.now) }
    private var selectedDay: Date { selected ?? today }
    private var month: Date { shownMonth ?? monthStart(selectedDay) }
    private var usesDayPane: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && sizeClass == .regular
            && pageWidth >= 740 && !dynamicType.isAccessibilitySize
    }
    private var usesDuoColumns: Bool {
        UIDevice.current.userInterfaceIdiom == .phone && (sizeClass == .regular || pageWidth >= 700) && mode == 0
            && !dynamicType.isAccessibilitySize
    }

    private func monthStart(_ date: Date) -> Date {
        let parts = SchoolCalendar.components(date)
        return SchoolCalendar.date(year: parts.year, month: parts.month, day: 1)
    }

    private func select(_ day: Date, scrollAgenda: Bool = true) {
        let startOfDay = SchoolCalendar.startOfDay(day)
        selected = startOfDay
        shownMonth = monthStart(day)
        if scrollAgenda { agendaScrollRequest = AgendaScrollRequest(day: startOfDay) }
    }

    private func step(_ delta: Int) {
        guard let next = SchoolCalendar.calendar.date(byAdding: .month, value: delta, to: month) else { return }
        withAnimation(reduceMotion ? nil : .snappy) { select(next == monthStart(today) ? today : next) }
    }

    private func stepDay(_ delta: Int) {
        withAnimation(reduceMotion ? nil : .snappy) {
            select(SchoolCalendar.adding(days: delta, to: selectedDay))
        }
    }

    var body: some View {
        let items = model.calendarItems
        let search = query.trimmingCharacters(in: .whitespacesAndNewlines)
        Group {
            if !search.isEmpty {
                ScrollView { searchResults(items, query: search).pocketPage() }
            } else if usesDayPane || usesDuoColumns {
                sideBySide(items)
            } else if mode == 1 {
                VStack(spacing: 0) {
                    modePicker.padding(.horizontal, 16).padding(.top, 8)
                    readFailure.padding(.horizontal, 16)
                    agendaList(items)
                        .refreshable { await refresh() }
                }
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        modePicker
                        readFailure
                        monthCard(items, collapsible: true)
                        dayList(items, collapsible: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .pocketPage()
                }
                .refreshable { await refresh() }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { pageWidth = $0 }
        .background(PocketColor.background.ignoresSafeArea())
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "搜尋行事曆")
        .onSubmit(of: .search) {
            let results = CalendarAgenda.search(items, query: search, now: model.now)
            focusedResult = (results.upcoming.first ?? results.past.first)?.id
        }
        .onChange(of: model.live?.calendarError) { _, error in
            if let error, !refreshing { PocketVoiceOver.announce(error) }
        }
        .navigationTitle("行事曆")
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if search.isEmpty && !model.personalCalendar.readFailed { addButton }
                Menu("更多", systemImage: "ellipsis") {
                    Button("回到今天", systemImage: "calendar.badge.clock") { select(today) }
                    Button("Google 行事曆", systemImage: "safari") {
                        if let url = URL(string: PocketAnnouncementFeed.shared.SCHOOL_CALENDAR_URL) { openURL(url) }
                    }
                    .accessibilityIdentifier("calendar-google")
                }
                .accessibilityIdentifier("calendar-menu")
            }
        }
        .sheet(item: $detail) { item in
            CalendarItemSheet(item: item) { event in
                detail = nil
                editor = .init(event: event, day: selectedDay)
            }
        }
        .sheet(item: $editor) { PersonalEventEditor(request: $0) }
        .onChange(of: model.personalEventRequest, initial: true) {
            guard let prefill = model.takePersonalEventRequest() else { return }
            let day = prefill.day.map(SchoolCalendar.startOfDay) ?? selectedDay
            selected = day
            editor = .init(event: nil, day: day, title: prefill.title)
        }
        .sheet(isPresented: $jumping) { jumpSheet }
        .sensoryFeedback(.selection, trigger: selected)
        .sensoryFeedback(.selection, trigger: mode)
        .sensoryFeedback(.impact(weight: .light), trigger: monthCollapsed)
        .onChange(of: mode) { _, mode in
            if mode == 1 { select(today) }
        }
    }

    private func refresh() async {
        guard !refreshing else { return }
        refreshing = true
        defer { refreshing = false }
        await model.refreshPublicData()
        model.personalCalendar.reload()
        guard !Task.isCancelled else { return }
        if model.personalCalendar.readFailed {
            PocketVoiceOver.announce("暫時無法讀取個人行程")
        } else {
            PocketVoiceOver.announce(model.live?.calendarError ?? "已更新")
        }
    }

    private func setCollapsed(_ collapsed: Bool) {
        guard collapsed != monthCollapsed else { return }
        withAnimation(reduceMotion ? nil : .snappy) { monthCollapsed = collapsed }
    }

    private var modePicker: some View {
        CalendarModeSwitch(mode: $mode)
    }

    @ViewBuilder
    private var readFailure: some View {
        if model.personalCalendar.readFailed {
            HStack(spacing: 12) {
                Text("暫時無法讀取個人行程")
                    .font(.subheadline)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button("重試") { model.personalCalendar.reload() }
                    .buttonStyle(.bordered)
            }
            .foregroundStyle(PocketColor.onSurface)
            .padding(14)
            .background(PocketColor.surface, in: .rect(cornerRadius: 16, style: .continuous))
        }
    }

    private var addButton: some View {
        let day = mode == 1 && !usesDayPane ? (visibleAgendaDay ?? selectedDay) : selectedDay
        let parts = SchoolCalendar.components(day)
        return Button("於 \(parts.month)月\(parts.day)日新增", systemImage: "plus") {
            editor = .init(event: nil, day: day)
        }
        .labelStyle(.iconOnly)
        .accessibilityIdentifier("calendar-add")
    }

    // MARK: Month

    private func monthCard(_ items: [CalendarItem], collapsible: Bool = false) -> some View {
        let parts = SchoolCalendar.components(month)
        let days = CalendarAgenda.monthDays(year: parts.year, month: parts.month)
        let weeks = days.count / 7
        let selectedWeek = days.firstIndex(of: selectedDay).map { $0 / 7 }
        let shownWeeks = collapsible && monthCollapsed && selectedWeek != nil ? [selectedWeek!] : Array(0..<weeks)
        let eventDays = shownWeeks.flatMap { days[$0 * 7..<$0 * 7 + 7] }.filter {
            !CalendarAgenda.items(items, on: $0).isEmpty
        }
        return PocketCard(padding: 12) {
            VStack(spacing: 10) {
                monthHeader("\(String(parts.year)) 年 \(parts.month) 月")
                HStack(spacing: 0) {
                    ForEach(CalendarAgenda.weekdayNames, id: \.self) { name in
                        Text(name)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .frame(maxWidth: .infinity)
                    }
                }
                .accessibilityHidden(true)
                VStack(spacing: 2) {
                    ForEach(shownWeeks, id: \.self) { week in
                        weekRow(Array(days[week * 7..<week * 7 + 7]), month: parts.month, items: items)
                    }
                }
                .accessibilityRotor("有行程的日子") {
                    ForEach(eventDays, id: \.self) { day in
                        AccessibilityRotorEntry(Text(CalendarAgenda.header(day)), id: day, in: monthRotor)
                    }
                }
                .contentShape(.rect)
                .simultaneousGesture(
                    DragGesture(minimumDistance: 30).onEnded { value in
                        guard abs(value.translation.width) > abs(value.translation.height) * 1.5,
                              abs(value.translation.width) > 50 else { return }
                        step(value.translation.width < 0 ? 1 : -1)
                    }
                )
            }
        }
    }

    private func monthHeader(_ title: String) -> some View {
        let date = Button { jumping = true } label: {
            HStack(spacing: 4) {
                Text(title)
                    .font(PocketFont.cardTitle)
                    .monospacedDigit()
                    .contentTransition(.numericText())
                Image(systemName: "chevron.down").font(.footnote.weight(.semibold)).accessibilityHidden(true)
            }
            .foregroundStyle(PocketColor.onSurface)
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityHint("選擇日期")
        .accessibilityAddTraits(.isHeader)
        .accessibilityAction(named: Text("上個月")) { step(-1) }
        .accessibilityAction(named: Text("下個月")) { step(1) }
        .accessibilityIdentifier("calendar-title")

        let controls = HStack(spacing: 8) {
            if selectedDay != today {
                Button("回到今天") { select(today) }
                    .font(.subheadline.weight(.medium))
                    .accessibilityIdentifier("calendar-today")
            }
            Group {
                Button("上個月", systemImage: "chevron.left") { step(-1) }
                    .accessibilityIdentifier("calendar-previous")
                Button("下個月", systemImage: "chevron.right") { step(1) }
                    .accessibilityIdentifier("calendar-next")
            }
            .labelStyle(.iconOnly)
            .buttonStyle(.bordered)
            .buttonBorderShape(.circle)
        }
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                date.fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 4)
                controls.fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 8) {
                date
                controls.frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
    }

    private func weekRow(_ days: [Date], month: Int, items: [CalendarItem]) -> some View {
        let weekItems = items.filter { $0.overlaps(days[0], SchoolCalendar.adding(days: 7, to: days[0])) }
        let layout = CalendarAgenda.tracks(weekStart: days[0], items: weekItems)
        let showsOverflow = layout.hidden.contains { $0 > 0 }
        return ZStack(alignment: .topLeading) {
            HStack(spacing: 0) {
                ForEach(Array(days.enumerated()), id: \.offset) { column, day in
                    dayCell(day, inMonth: SchoolCalendar.components(day).month == month,
                            items: CalendarAgenda.items(weekItems, on: day),
                            hidden: layout.hidden[column], showsOverflow: showsOverflow)
                }
            }
            MonthTracks(tracks: layout.tracks)
                .padding(.top, 42)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }

    private func dayCell(_ day: Date, inMonth: Bool, items: [CalendarItem], hidden: Int, showsOverflow: Bool) -> some View {
        let isSelected = day == selectedDay
        let isToday = day == today
        return Button { select(day) } label: {
            VStack(spacing: 0) {
                Text("\(SchoolCalendar.components(day).day)")
                    .font(.subheadline.weight(isToday || isSelected ? .bold : .regular))
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                    .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                    .foregroundStyle(
                        isSelected ? PocketColor.onPrimary
                            : isToday ? PocketColor.onPrimaryContainer
                            : inMonth ? (day < today ? PocketColor.onSurfaceVariant : PocketColor.onSurface) : PocketColor.outline
                    )
                    .frame(width: 34, height: 34)
                    .background(
                        isSelected ? PocketColor.primary : isToday ? PocketColor.primaryContainer : .clear, in: .circle
                    )
                    .padding(.top, 4)
                Spacer(minLength: CGFloat(CalendarAgenda.trackCount) * 5 + 4)
                if showsOverflow {
                    Text(hidden > 0 ? "+\(hidden)" : " ")
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                        .dynamicTypeSize(...DynamicTypeSize.large)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
            .frame(maxWidth: .infinity, minHeight: showsOverflow ? 70 : 58, alignment: .top)
            .background(isSelected ? PocketColor.surfaceHigh.opacity(0.6) : .clear, in: .rect(cornerRadius: 10, style: .continuous))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(CalendarAgenda.spokenLabel(day, isToday: isToday, items: items))
        .accessibilityRotorEntry(id: day, in: monthRotor)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier("day-\(SchoolCalendar.key(day))")
    }

    // MARK: Lists

    private func dayList(_ items: [CalendarItem], collapsible: Bool = false) -> some View {
        let dayItems = CalendarAgenda.items(items, on: selectedDay)
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 4) {
                Text(selectedDay == today ? "今天 · \(CalendarAgenda.header(selectedDay))" : CalendarAgenda.header(selectedDay))
                    .font(PocketFont.cardTitle)
                    .foregroundStyle(PocketColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier("calendar-day-header")
                    .accessibilityAction(named: Text("前一天")) { stepDay(-1) }
                    .accessibilityAction(named: Text("後一天")) { stepDay(1) }
                    .accessibilityActions {
                        if collapsible {
                            Button(monthCollapsed ? "顯示整月" : "展開當日行程") { setCollapsed(!monthCollapsed) }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                Group {
                    Button("前一天", systemImage: "chevron.left") { stepDay(-1) }
                    Button("後一天", systemImage: "chevron.right") { stepDay(1) }
                    if collapsible {
                        Button(monthCollapsed ? "顯示整月" : "展開當日行程",
                               systemImage: monthCollapsed ? "chevron.down" : "chevron.up") { setCollapsed(!monthCollapsed) }
                            .accessibilityIdentifier("calendar-panel-toggle")
                    }
                }
                .labelStyle(.iconOnly)
                .font(.body.weight(.semibold))
                .frame(minWidth: 44, minHeight: 44)
                .foregroundStyle(PocketColor.onSurfaceVariant)
            }
            .padding(.leading, 4)
            .contentShape(.rect)
            .simultaneousGesture(DragGesture(minimumDistance: 24).onEnded { value in
                let x = value.translation.width
                let y = value.translation.height
                if abs(x) > 1.5 * abs(y), abs(x) > 45 {
                    stepDay(x < 0 ? 1 : -1)
                } else if collapsible, abs(y) > 1.5 * abs(x), abs(y) > 30 {
                    setCollapsed(y < 0)
                }
            })
            if isLoadingEvents, dayItems.isEmpty {
                CalendarEventSkeleton()
            } else {
                CalendarItemRows(items: dayItems, day: selectedDay) { detail = $0 }
            }
        }
    }

    @ViewBuilder
    private func sideBySide(_ items: [CalendarItem]) -> some View {
        let leading = VStack(spacing: 0) {
            modePicker.padding(.top, 12).padding(.bottom, 8)
            if mode == 0 {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        readFailure
                        monthCard(items)
                        if !usesDayPane { dayList(items) }
                    }
                    .padding(.bottom, 24)
                }
                .refreshable { await refresh() }
            } else {
                readFailure
                agendaList(items, selectsDay: true)
                    .refreshable { await refresh() }
            }
        }
        let trailing = dayPane(items)
        #if canImport(SwiftUICore, _version: 8.0.85)
        if #available(iOS 27.1, *), usesDuoColumns {
            ArrangementView {
                leading.padding(.horizontal, 20)
            } secondary: {
                trailing.padding(.horizontal, 20)
            }
            .arrangementViewStyle(.split.axes(.horizontal))
        } else {
            columns(leading, trailing)
        }
        #else
        columns(leading, trailing)
        #endif
    }

    private func columns(_ leading: some View, _ trailing: some View) -> some View {
        PocketFoldRow(spacing: 20) {
            leading.frame(maxWidth: min(500, pageWidth * 0.52))
        } trailing: {
            trailing.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .padding(.horizontal, 20)
    }

    @ViewBuilder
    private func dayPane(_ items: [CalendarItem]) -> some View {
        if usesDayPane {
            ScrollView {
                dayList(items)
                    .frame(maxWidth: 640, alignment: .leading)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 12)
                    .padding(.bottom, 24)
            }
            .accessibilityIdentifier("calendar-day-pane")
            .refreshable { await refresh() }
        } else {
            agendaList(items).refreshable { await refresh() }
        }
    }

    private func agendaList(_ items: [CalendarItem], selectsDay: Bool = false) -> some View {
        let days = CalendarAgenda.agenda(items, including: today)
        return ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12, pinnedViews: .sectionHeaders) {
                    ForEach(days, id: \.day) { entry in
                        Group {
                            if selectsDay {
                                agendaDayButton(entry.day, items: entry.items)
                            } else {
                                Section {
                                    if isLoadingEvents, entry.items.isEmpty {
                                        CalendarEventSkeleton()
                                    } else {
                                        CalendarItemRows(items: entry.items, day: entry.day) { detail = $0 }
                                    }
                                } header: {
                                    agendaHeader(entry.day)
                                        .padding(.vertical, 6)
                                        .padding(.horizontal, 4)
                                        .background(PocketColor.background)
                                        .accessibilityElement(children: .combine)
                                        .accessibilityAddTraits(.isHeader)
                                        .accessibilityRotorEntry(id: entry.day, in: agendaRotor)
                                }
                            }
                        }
                        .id(entry.day)
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 24)
            }
            .accessibilityRotor("有行程的日子") {
                ForEach(days.filter { !$0.items.isEmpty }, id: \.day) { entry in
                    AccessibilityRotorEntry(Text(CalendarAgenda.header(entry.day)), id: entry.day, in: agendaRotor) {
                        proxy.scrollTo(entry.day, anchor: .top)
                    }
                }
            }
            .accessibilityIdentifier("calendar-agenda")
            .scrollPosition(id: selectsDay ? .constant(nil) : $visibleAgendaDay, anchor: .top)
            .onAppear {
                if let first = days.first(where: { $0.day >= selectedDay }) {
                    proxy.scrollTo(first.day, anchor: .top)
                }
            }
            .onChange(of: agendaScrollRequest) { _, request in
                guard let request, let key = days.first(where: { $0.day >= request.day })?.day else { return }
                withAnimation(reduceMotion ? nil : .snappy) {
                    if selectsDay || visibleAgendaDay == key {
                        proxy.scrollTo(key, anchor: .top)
                    } else {
                        visibleAgendaDay = key
                    }
                }
            }
        }
    }

    private func agendaDayButton(_ day: Date, items: [CalendarItem]) -> some View {
        let selected = day == selectedDay
        let summary = items.isEmpty ? "沒有行程" : items.map(\.title).joined(separator: "、")
        return Button { select(day, scrollAgenda: false) } label: {
            VStack(alignment: .leading, spacing: 4) {
                agendaHeader(day, selected: selected)
                Text(summary)
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
            }
            .padding(.vertical, 10)
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .background(selected ? PocketColor.primaryContainer : PocketColor.surfaceLow, in: .rect(cornerRadius: 14))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityRotorEntry(id: day, in: agendaRotor)
        .accessibilityIdentifier("agenda-day-\(SchoolCalendar.key(day))")
    }

    private func agendaHeader(_ day: Date, selected: Bool = false) -> some View {
        HStack(spacing: 8) {
            Text(CalendarAgenda.header(day))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(day == today || selected ? PocketColor.primary : PocketColor.onSurface)
            if day == today {
                Text("今天").font(.caption.weight(.semibold)).foregroundStyle(PocketColor.primary)
            }
            Spacer()
            if selected {
                Image(systemName: "checkmark").foregroundStyle(PocketColor.primary).accessibilityHidden(true)
            }
        }
    }

    @ViewBuilder
    private func searchResults(_ items: [CalendarItem], query: String) -> some View {
        let results = CalendarAgenda.search(items, query: query, now: model.now)
        VStack(alignment: .leading, spacing: 12) {
            if results.upcoming.isEmpty && results.past.isEmpty && isLoadingEvents {
                CalendarEventSkeleton()
            } else if results.upcoming.isEmpty && results.past.isEmpty {
                ContentUnavailableView("找不到符合「\(query)」的行程", systemImage: "magnifyingglass")
            }
            if !results.upcoming.isEmpty {
                Text("即將到來與進行中").font(.subheadline.weight(.semibold)).padding(.horizontal, 4).accessibilityAddTraits(.isHeader)
                CalendarItemRows(items: results.upcoming, day: nil, focus: $focusedResult) { detail = $0 }
            }
            if !results.past.isEmpty {
                Text("過往行程").font(.subheadline.weight(.semibold)).padding(.horizontal, 4).accessibilityAddTraits(.isHeader)
                CalendarItemRows(items: results.past, day: nil, focus: $focusedResult) { detail = $0 }
            }
        }
        .foregroundStyle(PocketColor.onSurface)
        .task(id: "\(isLoadingEvents):\(query)") {
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            guard !isLoadingEvents else { return }
            PocketVoiceOver.results(results.upcoming.count + results.past.count)
        }
    }

    private var jumpSheet: some View {
        NavigationStack {
            DatePicker("日期", selection: Binding(get: { selectedDay }, set: { select($0) }), displayedComponents: .date)
                .datePickerStyle(.graphical)
                .environment(\.timeZone, SchoolCalendar.timeZone)
                .environment(\.calendar, SchoolCalendar.calendar)
                .padding()
                .navigationTitle("選擇日期")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("回到今天") { select(today); jumping = false }
                    }
                    ToolbarItem(placement: .confirmationAction) { Button("完成") { jumping = false } }
                }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Continuous bars of one week, school in primary and personal in tertiary like Android.
private struct MonthTracks: View {
    let tracks: [CalendarAgenda.Track]
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        Canvas { context, size in
            let column = size.width / 7
            for track in tracks {
                let start = direction == .rightToLeft ? 6 - track.end : track.start
                let rect = CGRect(x: CGFloat(start) * column + 3, y: CGFloat(track.lane) * 5,
                                  width: CGFloat(track.end - track.start + 1) * column - 6, height: 3)
                let color: Color = switch track.source {
                case .school: PocketColor.primary
                case .personal: PocketColor.tertiary
                }
                context.fill(Path(roundedRect: rect, cornerRadius: 1.5), with: .color(color.opacity(track.isAllDay ? 0.8 : 0.5)))
            }
        }
        .frame(height: CGFloat(CalendarAgenda.trackCount) * 5)
    }
}

struct CalendarEventSkeleton: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text("行事曆").font(.body.weight(.medium))
            Text("整天 · 學校行程").font(.footnote)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 16))
        .pocketPlaceholder("正在載入行事曆")
    }
}

struct CalendarItemRows: View {
    @Environment(\.dynamicTypeSize) private var dynamicType
    let items: [CalendarItem]
    /// The agenda day the rows are shown under; nil in search, which shows each event's own days.
    let day: Date?
    var focus: AccessibilityFocusState<String?>.Binding?
    let onSelect: (CalendarItem) -> Void

    var body: some View {
        VStack(spacing: 2) {
            if items.isEmpty {
                Text("這天沒有行程")
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(14)
                    .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 16, style: .continuous))
            }
            ForEach(items) { item in
                let button = Button { onSelect(item) } label: { row(item) }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("event-\(item.id)")
                if let focus {
                    button.accessibilityFocused(focus, equals: item.id)
                } else {
                    button
                }
            }
        }
    }

    private func accent(_ source: CalendarItem.Source) -> Color {
        switch source {
        case .school: PocketColor.primary
        case .personal: PocketColor.tertiary
        }
    }

    private func row(_ item: CalendarItem) -> some View {
        let schedule = CalendarAgenda.schedule(item, on: day ?? item.firstDay)
        let usesTimeColumn = day == nil && !dynamicType.isAccessibilitySize
        let crossesDays = item.firstDay != item.lastDay || (!item.isAllDay && !SchoolCalendar.calendar.isDate(item.start, inSameDayAs: item.end))
        return HStack(alignment: .top, spacing: 10) {
            if day != nil {
                Group {
                    if item.isAllDay {
                        Image(systemName: "calendar")
                    } else {
                        Capsule().fill(accent(item.source)).frame(width: 3, height: 17)
                    }
                }
                .foregroundStyle(accent(item.source))
                .fixedSize()
                .frame(minWidth: 18, minHeight: 24, alignment: .top)
                .accessibilityHidden(true)
            } else if usesTimeColumn {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.isAllDay ? "全天" : SchoolCalendar.time(item.start))
                        .font(.subheadline.weight(.medium))
                    if !item.isAllDay && !crossesDays && item.end > item.start {
                        Text(SchoolCalendar.time(item.end)).font(.caption)
                    }
                }
                .monospacedDigit()
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .frame(minWidth: 48, alignment: .leading)
            }
            VStack(alignment: .leading, spacing: 3) {
                if day == nil {
                    Text(CalendarAgenda.shortDate(item.firstDay, year: true))
                        .font(.caption).foregroundStyle(PocketColor.onSurfaceVariant)
                }
                Text(item.title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(PocketColor.onSurface)
                    .multilineTextAlignment(.leading)
                let supporting = [
                    day != nil || !usesTimeColumn || crossesDays ? schedule : nil,
                    item.location,
                ].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
                if !supporting.isEmpty {
                    Text(supporting)
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
            Spacer(minLength: 8)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(day == nil || item.isAllDay ? PocketColor.surfaceLow : Color.clear, in: .rect(cornerRadius: 16, style: .continuous))
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

// MARK: - Event detail

/// Detail of any calendar item. Personal events can be edited or deleted.
struct CalendarItemSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let item: CalendarItem
    let onEdit: (PersonalCalendarEvent) -> Void
    @State private var added = false
    @State private var confirmingDelete = false
    @State private var failure: String?
    private var isAdded: Bool {
        added || PocketDashboard.shared.hasCountdown(layout: model.dashboardLayout, eventId: item.sourceId)
    }

    private var dateText: String {
        let first = CalendarAgenda.spokenDate(item.firstDay)
        return item.firstDay == item.lastDay ? first : "\(first) – \(CalendarAgenda.spokenDate(item.lastDay))"
    }

    private var timeText: String {
        if item.isAllDay { return "全天" }
        if item.end == item.start { return SchoolCalendar.time(item.start) }
        return "\(SchoolCalendar.time(item.start)) – \(SchoolCalendar.time(item.end))"
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(item.title)
                        .font(.title3.weight(.semibold))
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("event-title")
                    LabeledContent("日期", value: dateText)
                    LabeledContent("時間", value: timeText)
                    if let location = item.location, !location.isEmpty { LabeledContent("地點", value: location) }
                    if !item.note.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("備註").font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                            Text(item.note).textSelection(.enabled)
                        }
                    }
                    Text(item.source.label)
                        .font(.footnote.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(PocketColor.surfaceLow, in: .capsule)
                }
                Section {
                    Button(isAdded ? "已加入首頁倒數元件" : "加入首頁倒數元件", systemImage: isAdded ? "checkmark.circle.fill" : "timer") {
                        addCountdown()
                    }
                    .disabled(isAdded)
                    .accessibilityLabel(isAdded ? "已將「\(item.title)」加入首頁倒數元件" : "將「\(item.title)」加入首頁倒數元件")
                    .accessibilityIdentifier("event-add-countdown")
                    if item.source == .school {
                        Button("在 Google 行事曆查看", systemImage: "safari") {
                            if let url = URL(string: PocketAnnouncementFeed.shared.SCHOOL_CALENDAR_URL) { openURL(url) }
                        }
                    }
                }
                if item.source == .personal, let event = model.personalCalendar.event(id: item.sourceId) {
                    Section {
                        Button("編輯行程", systemImage: "pencil") { onEdit(event) }
                            .accessibilityIdentifier("event-edit")
                        Button("刪除行程", systemImage: "trash", role: .destructive) { confirmingDelete = true }
                            .accessibilityIdentifier("event-delete")
                    }
                }
            }
            .navigationTitle("行程")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
            .confirmationDialog("刪除這筆行程？", isPresented: $confirmingDelete, titleVisibility: .visible) {
                Button("刪除行程", role: .destructive) { delete() }
                    .accessibilityIdentifier("event-delete-confirm")
            }
            .alert("無法完成", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
                Button("好") {}
            } message: {
                Text(failure ?? "")
            }
        }
        .presentationDetents(item.source == .personal ? [.large] : [.medium, .large])
    }

    private func addCountdown() {
        if item.source == .school {
            model.addDashboardWidget { _, layout in
                PocketAnnouncementFeed.shared.addEventCountdown(layout: layout, eventId: item.sourceId, clock: model.clock)
            }
        } else {
            model.addDashboardWidget { $0.addPersonalCountdown(layout: $1, eventId: item.sourceId) }
        }
        added = true
    }

    private func delete() {
        do {
            try model.personalCalendar.delete(id: item.sourceId)
            dismiss()
        } catch {
            failure = "無法刪除行程，請再試一次。"
        }
    }
}

// MARK: - Personal event editor

struct PersonalEventEditor: View {
    struct Request: Identifiable {
        let id = UUID()
        let event: PersonalCalendarEvent?
        let day: Date
        var title = ""
    }

    private typealias Draft = PersonalEventDraft

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicType
    let request: Request
    var onSaved: ((PersonalCalendarEvent) -> Void)? = nil
    @State private var draft = Draft()
    @State private var initial = Draft()
    @State private var loaded = false
    @State private var confirmingDiscard = false
    @State private var linkAfterClose: PocketDeepLink?
    @State private var failure: String?

    private var isDirty: Bool { loaded && draft != initial }

    private var bounds: (start: Date, end: Date) { draft.bounds }

    private var rangeError: String? {
        bounds.end > bounds.start ? nil : draft.allDay ? "結束日期不可早於開始日期" : "結束時間需晚於開始時間"
    }

    private var canSave: Bool {
        !draft.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && rangeError == nil
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("行程名稱") {
                    TextField("行程名稱", text: limited(\.title, max(PersonalCalendarEvent.titleLimit, request.event?.title.count ?? 0)), prompt: Text(""))
                        .submitLabel(.done)
                        .accessibilityIdentifier("editor-title")
                }
                Section {
                    Toggle("全天", isOn: $draft.allDay)
                        .accessibilityIdentifier("editor-all-day")
                    dateField("開始", timeTitle: "開始時間",
                              selection: Binding(get: { draft.start }, set: { draft.moveStart(to: $0) }),
                              identifier: "editor-start")
                    dateField("結束", timeTitle: "結束時間", selection: $draft.end, identifier: "editor-end")
                } header: {
                    Text("日期與時間")
                } footer: {
                    if let rangeError {
                        Text(rangeError).foregroundStyle(PocketColor.negative).accessibilityIdentifier("editor-error")
                    }
                }
                Section("行程細節") {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("地點（選填）").font(.footnote).foregroundStyle(.secondary).accessibilityHidden(true)
                        TextField("地點（選填）", text: limited(\.location, PersonalCalendarEvent.locationLimit), prompt: Text(""))
                            .accessibilityIdentifier("editor-location")
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("備註（選填）").font(.footnote).foregroundStyle(.secondary).accessibilityHidden(true)
                        TextField("備註（選填）", text: limited(\.note, PersonalCalendarEvent.noteLimit), prompt: Text(""), axis: .vertical)
                            .lineLimit(3...8)
                            .accessibilityIdentifier("editor-note")
                    }
                }
            }
            .environment(\.timeZone, SchoolCalendar.timeZone)
            .environment(\.calendar, SchoolCalendar.calendar)
            .navigationTitle(request.event == nil ? "新增行程" : "編輯行程")
            .scrollDismissesKeyboard(.interactively)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { if isDirty { confirmingDiscard = true } else { dismiss() } }
                        .accessibilityIdentifier("editor-cancel")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") { save() }
                        .disabled(!canSave)
                        .accessibilityIdentifier("editor-save")
                }
            }
            .interactiveDismissDisabled(isDirty)
            // Anchored to the form: an iPad sheet's toolbar item never presents the popover.
            .confirmationDialog("捨棄這些變更？", isPresented: $confirmingDiscard, titleVisibility: .visible) {
                Button("捨棄變更", role: .destructive) {
                    linkAfterClose = model.heldLink
                    model.heldLink = nil
                    model.unsavedEditor = nil
                    dismiss()
                }
                .accessibilityIdentifier("editor-discard")
                Button("繼續編輯", role: .cancel) { model.heldLink = nil }
                    .accessibilityIdentifier("editor-keep")
            }
            .onChange(of: isDirty, initial: true) { _, dirty in
                if dirty {
                    model.unsavedEditor = request.id
                } else if model.unsavedEditor == request.id {
                    model.unsavedEditor = nil
                }
            }
            .onChange(of: model.heldLink) { _, link in
                if link != nil, model.unsavedEditor == request.id { confirmingDiscard = true }
            }
            .onChange(of: confirmingDiscard) { _, shown in
                if !shown { model.heldLink = nil }
            }
            .onDisappear {
                if model.unsavedEditor == request.id { model.unsavedEditor = nil }
                // After the sheet has gone, so the link's own navigation is not undone by this dismissal.
                if let link = linkAfterClose {
                    linkAfterClose = nil
                    model.open(link)
                }
            }
            .alert("無法儲存", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
                if failure != "這筆行程已移除或目前未收錄。" { Button("重試") { save() } }
                Button("好", role: .cancel) {}
            } message: {
                Text(failure ?? "")
            }
            .onAppear(perform: load)
        }
    }

    @ViewBuilder
    private func dateField(_ title: LocalizedStringKey, timeTitle: LocalizedStringKey,
                           selection: Binding<Date>, identifier: String) -> some View {
        if dynamicType.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 8) {
                Text(title)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityHidden(true)
                DatePicker(title, selection: selection, displayedComponents: .date)
                    .labelsHidden()
                    .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                    .accessibilityIdentifier(identifier)
                if !draft.allDay {
                    DatePicker(timeTitle, selection: selection, displayedComponents: .hourAndMinute)
                        .labelsHidden()
                        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                        .accessibilityIdentifier("\(identifier)-time")
                }
            }
        } else {
            DatePicker(title, selection: selection, displayedComponents: draft.allDay ? .date : [.date, .hourAndMinute])
                .accessibilityIdentifier(identifier)
        }
    }

    private func limited(_ path: WritableKeyPath<Draft, String>, _ limit: Int) -> Binding<String> {
        Binding(get: { draft[keyPath: path] }, set: { draft[keyPath: path] = String($0.prefix(limit)) })
    }

    private func load() {
        guard !loaded else { return }
        var next = request.event.flatMap(Draft.init(event:)) ?? Draft(day: request.day)
        if request.event == nil { next.title = request.title }
        draft = next
        initial = next
        loaded = true
    }

    private func save() {
        let event = draft.event(id: request.event?.id ?? PersonalCalendarEvent.newID())
        do {
            try model.personalCalendar.save(event, isNew: request.event == nil)
            onSaved?(event)
            dismiss()
        } catch PersonalCalendarStore.StoreError.missing {
            failure = "這筆行程已移除或目前未收錄。"
        } catch {
            failure = "無法儲存行程，請再試一次。"
        }
    }
}

/// The editable form of a personal event; an all-day draft keeps an inclusive last day.
struct PersonalEventDraft: Equatable {
    var title = ""
    var allDay = true
    var start = Date.now
    var end = Date.now
    var location = ""
    var note = ""

    init() {}

    /// A new 09:00–10:00 event on [day].
    init(day: Date) {
        let day = SchoolCalendar.startOfDay(day)
        start = day.addingTimeInterval(9 * 3600)
        end = day.addingTimeInterval(10 * 3600)
    }

    init?(event: PersonalCalendarEvent) {
        guard let bounds = event.bounds else { return nil }
        title = event.title
        allDay = event.isAllDay
        start = bounds.start
        end = event.isAllDay ? SchoolCalendar.adding(days: -1, to: bounds.end) : bounds.end
        location = event.location
        note = event.note
    }

    /// The saved range: whole days end at the next midnight, timed events at their end time.
    var bounds: (start: Date, end: Date) {
        allDay ? (SchoolCalendar.startOfDay(start), SchoolCalendar.adding(days: 1, to: end)) : (start, end)
    }

    /// Moving the start keeps the event's length, like Android.
    mutating func moveStart(to date: Date) {
        let length = end.timeIntervalSince(start)
        start = date
        if length >= 0 { end = date.addingTimeInterval(length) }
    }

    func event(id: String) -> PersonalCalendarEvent {
        let bounds = bounds
        let time: PersonalCalendarEvent.Time = allDay
            ? .allDay(startDate: SchoolCalendar.key(bounds.start), endDateExclusive: SchoolCalendar.key(bounds.end))
            : .timed(startMillis: Int64((start.timeIntervalSince1970 * 1000).rounded()),
                     endMillis: Int64((end.timeIntervalSince1970 * 1000).rounded()))
        return PersonalCalendarEvent(id: id, title: title, time: time, location: location, note: note)
    }
}

/// Android's 月曆／日曆 switch: a capsule whose thumb can be tapped or dragged across.
struct CalendarModeSwitch: View {
    @Binding var mode: Int
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drag: CGFloat?

    var body: some View {
        GeometryReader { proxy in
            let half = max(proxy.size.width / 2, 1)
            let position = drag ?? CGFloat(mode)
            ZStack(alignment: .leading) {
                Capsule().fill(PocketColor.primaryContainer)
                    .frame(width: half - 10)
                    .padding(.vertical, 6)
                    .offset(x: 5 + half * position)
                HStack(spacing: 0) {
                    segment("月曆", tag: 0, id: "calendar-mode-month")
                    segment("日曆", tag: 1, id: "calendar-mode-agenda")
                }
            }
            .contentShape(.capsule)
            .gesture(DragGesture(minimumDistance: 8).onChanged { value in
                drag = min(1, max(0, CGFloat(mode) + value.translation.width / half))
            }.onEnded { _ in
                let next = (drag ?? CGFloat(mode)) >= 0.5 ? 1 : 0
                drag = nil
                withAnimation(reduceMotion ? nil : .snappy) { mode = next }
            })
        }
        .frame(height: 48)
        .background(PocketColor.surface, in: .capsule)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("calendar-mode")
    }

    private func segment(_ title: String, tag: Int, id: String) -> some View {
        Button {
            withAnimation(reduceMotion ? nil : .snappy) { mode = tag }
        } label: {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .foregroundStyle(mode == tag ? PocketColor.onPrimaryContainer : PocketColor.onSurfaceVariant)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(mode == tag ? [.isSelected] : [])
        .accessibilityIdentifier(id)
    }
}
