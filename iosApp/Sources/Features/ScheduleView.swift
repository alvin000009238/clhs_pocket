import PocketShared
import Photos
import SwiftUI
import ImageIO

struct ScheduleView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showsSemester = false
    @Environment(\.dynamicTypeSize) private var typeSize
    @ScaledMetric(relativeTo: .footnote) private var axGridColumnWidth: CGFloat = 56
    @State private var loadingSchedule = false
    @State private var refreshing = false
    @State private var refreshNotice: String?
    @State private var scrollPosition = ScrollPosition(edge: .top)
    #if DEBUG
    @State private var demoRefreshAttempts = 0
    #endif
    @State private var savingPhoto = false
    @State private var photoMessage: String?
    @State private var weekOffset = 0
    @State private var selectedLesson: ScheduleLessonSelection?
    @State private var overrideError: String?
    /// The term and class choice is open (重新選擇); a first-time account sees it regardless.
    @State private var choosing = false
    @State private var draftYear = ""
    @State private var draftClass = ""
    @State private var draftSemester = false
    @State private var loadingOptions = false
    @State private var optionsError: String?
    @State private var showsWeekPicker = false
    @State private var pickerPosition = ScrollPosition(idType: String.self)
    @State private var showsCustomSubjects = false
    @State private var showsCourseReminders = false
    @State private var confirmsRestoreAll = false
    @State private var editingOverride: PocketSubjectOverride?
    @State private var loadingWeeks = false
    @State private var weeksError: String?
    /// Bumped by 查詢課表 so the same choice is fetched again.
    @State private var reloadToken = 0
    @State private var handledReloadToken = 0
    @State private var selectedDay: Int32?
    /// Set by a long press on a week arrow, so the release does not also step the week.
    @State private var arrowLongPressed = false

    /// The student's 單日／整週 choice; at accessibility sizes the day list is the default.
    private var displayMode: ScheduleDisplayChoice {
        model.scheduleDisplayMode ?? (typeSize.isAccessibilitySize ? .day : .week)
    }

    /// Empty for the student's own timetable; kept by `AppModel` across launches.
    private var classValue: String { model.scheduleClass }
    /// Empty for the newest term; kept by `AppModel` across launches.
    private var yearValue: String { model.scheduleYear }
    /// The term the screen shows: the chosen one, else the newest the school lists.
    private var shownYear: String { yearValue.isEmpty ? PocketScheduleStore.shared.years().first?.id ?? "" : yearValue }
    private var isUpdating: Bool { loadingSchedule || refreshing }
    private var loadRequest: LoadRequest {
        LoadRequest(yearValue: yearValue, classValue: classValue, weekOffset: showsSemester ? 0 : weekOffset,
                    reloadToken: reloadToken)
    }
    private var canRefresh: Bool {
        #if DEBUG
        if PocketLaunch.usesDemoData, model.dataSource.isDemo { return true }
        #endif
        return model.account != nil
    }

    var body: some View {
        Group {
            if model.needsScheduleChoice || choosing {
                choiceView
                    .navigationTitle(PocketTab.schedule.title)
            } else {
                scheduleContent
            }
        }
        // The timetable is the page: an inline title leaves room for all eight periods.
        .navigationBarTitleDisplayMode(.inline)
    }

    private var currentSchedule: PocketSchedule {
        schedule(scope: showsSemester ? .semester : .currentWeek, offset: weekOffset)
    }

    private func schedule(scope: PocketScheduleScope, offset: Int) -> PocketSchedule {
        PocketScheduleStore.shared.chosenSchedule(
            scope: scope, clock: model.clock, yearValue: yearValue,
            classValue: classValue, weekOffset: Int32(offset), overrides: model.scheduleOverrides
        )
    }

    /// Week offsets the school lists for the shown term; empty while the list is not loaded.
    private var weekOffsets: [Int] {
        (PocketScheduleStore.shared.weeks(yearValue: shownYear) ?? []).compactMap {
            PocketScheduleStore.shared.weekOffset(clock: model.clock, startDate: $0.id).map(\.intValue)
        }
    }

    private var scheduleContent: some View {
        let schedule = currentSchedule
        let request = loadRequest
        let content = ScrollView {
            VStack(spacing: 8) {
                VStack(spacing: 2) {
                    if !usesNavigationSubtitle, !schedule.className.isEmpty { classLabel(schedule.className) }
                    header(schedule)
                }
                .frame(maxWidth: displayMode == .day ? 760 : .infinity)
                .frame(maxWidth: .infinity)

                if schedule.isAvailable {
                    if displayMode == .day {
                        ScheduleDayView(schedule: schedule, clock: model.clock, selectedDay: $selectedDay) { cell, period, status in
                            selectedLesson = ScheduleLessonSelection(cell: cell, period: period, status: status)
                        }
                    } else if schedule.cells.isEmpty {
                        VStack(spacing: 6) {
                            Text("查無課表資料").font(.headline)
                            Text("可切換週次或課表範圍").foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                        .multilineTextAlignment(.center)
                        .padding(16)
                        .frame(maxWidth: .infinity, minHeight: 120)
                        .schedulePanel()
                    } else {
                        grid(schedule).schedulePanel()
                    }
                } else {
                    PocketPendingView(
                        isLoading: (model.account?.isLoadingPrivate ?? false) || isUpdating,
                        title: weekOffset == 0 ? "課表尚未載入" : "這一週的課表尚未載入",
                        message: model.account?.lastError,
                        retry: { Task { await refreshSchedule() } }
                    )
                }
            }
            .frame(maxWidth: PocketMetrics.regularContentWidth)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, PocketMetrics.screenPadding)
            .padding(.top, usesNavigationSubtitle ? -12 : 4)
            .padding(.bottom, 32)
        }
        .scrollPosition($scrollPosition)
        .onChange(of: model.scheduleReselection) {
            selectedDay = nil
            if !showsSemester { weekOffset = 0 }
            withAnimation(reduceMotion ? nil : .smooth(duration: 0.25)) {
                scrollPosition.scrollTo(edge: .top)
            }
        }
        .refreshable { await refreshSchedule() }
        .overlay(alignment: .bottom) { if schedule.isAvailable { refreshBanner } }
        return content
        .navigationTitle(showsSemester ? "學期課表" : "週課表")
        .toolbarTitleMenu {
            scopeOption("週課表", detail: "顯示當週調課、加課與停課異動", semester: false)
            scopeOption("學期課表", detail: "顯示學期固定排課基準", semester: true)
        }
        .task(id: request) {
            loadingSchedule = false
            refreshNotice = nil
            await loadSchedule(request)
        }
        .onChange(of: showsSemester) {
            selectedDay = nil
            refreshNotice = nil
        }
        .onChange(of: weekOffset) { _, offset in if offset == 0 { selectedDay = nil } }
        .onChange(of: schedule.rangeText) { _, _ in if weekOffset == 0 { selectedDay = nil } }
        .sensoryFeedback(.selection, trigger: weekOffset)
        .focusedSceneValue(\.pocketWeekStep, showsSemester ? nil : PocketWeekStep(offsets: weekOffsets, current: weekOffset) { weekOffset = $0 })
        .focusedSceneValue(\.pocketRefresh, model.selectedTab == .schedule ? PocketRefresh {
            await refreshSchedule()
        } : nil)
        .onChange(of: model.scheduleFocus, initial: true) {
            // One-shot, so a later 重新選擇 is not pulled back to this week.
            guard let date = model.takeScheduleFocus(), let offset = Self.weekOffset(from: model.clock, to: date) else { return }
            showsSemester = false
            weekOffset = offset
        }
        .sensoryFeedback(.selection, trigger: showsSemester)
        .sensoryFeedback(.selection, trigger: displayMode)
        .onChange(of: model.scheduleWeekStep, initial: true) {
            guard let step = model.takeScheduleWeekStep(), !showsSemester else { return }
            if step.delta == 0 { weekOffset = 0 } else { stepWeek(step.delta) }
        }
        .toolbar {
            if #available(iOS 26.0, *), usesNavigationSubtitle, !schedule.className.isEmpty {
                ToolbarItem(placement: .subtitle) { classLabel(schedule.className) }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if canRefresh {
                    let showsRefresh = !showsSemester && schedule.isAvailable
                    Button {
                        Task { await refreshSchedule() }
                    } label: {
                        if isUpdating {
                            ProgressView()
                        } else {
                            Image(systemName: refreshNotice != nil ? "exclamationmark.circle" : "arrow.clockwise")
                                .foregroundStyle(refreshNotice != nil ? Color.orange : PocketColor.primary)
                        }
                    }
                    .opacity(showsRefresh ? 1 : 0)
                    .disabled(!showsRefresh || isUpdating)
                    .accessibilityHidden(!showsRefresh)
                    .accessibilityLabel(isUpdating ? "正在更新課表" : refreshNotice != nil ? "更新失敗，點擊重新載入" : "更新課表")
                    .accessibilityIdentifier("schedule-refresh")
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    if typeSize.isAccessibilitySize, !schedule.cells.isEmpty {
                        Menu("課表圖片", systemImage: "photo") {
                            imageActions(schedule)
                        }
                        .accessibilityIdentifier("schedule-image-actions")
                    }
                    if typeSize.isAccessibilitySize {
                        Menu("班級", systemImage: "person.2") {
                            classPicker
                        }
                        .accessibilityIdentifier("schedule-class-actions")
                    }
                    Button("重新選擇", systemImage: "slider.horizontal.3") { openChoice() }
                        .accessibilityIdentifier("schedule-rechoose")
                    if !showsSemester {
                        Button("選擇週次", systemImage: "calendar") { showsWeekPicker = true }
                            .accessibilityIdentifier("schedule-pick-week")
                    }
                    Button("自訂科目", systemImage: "pencil.and.list.clipboard") { showsCustomSubjects = true }
                        .accessibilityIdentifier("schedule-custom-subjects")
                    Button("課程提醒", systemImage: "bell") { showsCourseReminders = true }
                        .accessibilityIdentifier("schedule-course-reminders")
                    if !typeSize.isAccessibilitySize {
                        classPicker
                    }
                    if !typeSize.isAccessibilitySize, !schedule.cells.isEmpty {
                        imageActions(schedule)
                    }
                } label: {
                    Label("課表選項", systemImage: "ellipsis")
                }
                .accessibilityIdentifier("schedule-menu")
            }
        }
        .onChange(of: model.live?.lastError) { _, error in
            // The lesson sheet closes before the account save finishes, so a failure is shown here.
            if let error, error.hasPrefix("自訂科目名稱未能儲存") { overrideError = error }
        }
        .alert("自訂科目名稱", isPresented: Binding(get: { overrideError != nil }, set: { if !$0 { overrideError = nil } })) {
            Button("好", role: .cancel) {}
        } message: {
            Text(overrideError ?? "")
        }
        .alert("課表圖片", isPresented: Binding(get: { photoMessage != nil }, set: { if !$0 { photoMessage = nil } })) {
            Button("好") { photoMessage = nil }
        } message: {
            Text(photoMessage ?? "")
        }
        .sheet(item: $selectedLesson) { lesson in
            ScheduleCellSheet(lesson: lesson, days: schedule.days, semesterCell: semesterCell(for: lesson))
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showsWeekPicker) {
            weekPicker
                .presentationDetents(typeSize.isAccessibilitySize ? [.large] : [.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showsCustomSubjects) {
            customSubjects
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showsCourseReminders) {
            NavigationStack {
                NotificationSettingsView(courseOnly: true)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("關閉") { showsCourseReminders = false }
                        }
                    }
            }
        }
    }

    private func semesterCell(for lesson: ScheduleLessonSelection) -> PocketScheduleCell? {
        let cell = lesson.cell
        if cell.change == .cancelled { return cell }
        guard cell.change == .changed else { return nil }
        let period = lesson.period?.number ?? cell.period
        let baseline = PocketScheduleStore.shared.chosenSchedule(
            scope: .semester, clock: model.clock, yearValue: shownYear,
            classValue: classValue, weekOffset: 0, overrides: model.scheduleOverrides
        )
        return baseline.cells.first {
            $0.dayOfWeek == cell.dayOfWeek && $0.period <= period && period < $0.period + $0.span
        }
    }

    @ViewBuilder
    private var refreshBanner: some View {
        if let refreshNotice {
            VStack(alignment: .leading, spacing: 4) {
                Text(refreshNotice)
                    .accessibilityIdentifier("schedule-refresh-notice")
                HStack {
                    Button("重試") { Task { await refreshSchedule() } }
                        .accessibilityIdentifier("schedule-refresh-retry")
                    Spacer()
                    Button("關閉") { self.refreshNotice = nil }
                }
                .buttonStyle(.borderless)
            }
            .font(.subheadline)
            .padding(12)
            .frame(maxWidth: 520, alignment: .leading)
            .background(PocketColor.surfaceHigh, in: .rect(cornerRadius: 16))
            .padding(.horizontal, 16)
            .padding(.bottom, 8)
        }
    }

    // MARK: Custom subjects

    /// Android's 自訂科目 page: every override in one place, each restorable, or all at once.
    private var customSubjects: some View {
        let store = PocketScheduleStore.shared
        let overrides = store.overrides(overrides: model.scheduleOverrides)
        let visibleSubjects = Set(currentSchedule.cells.map(\.originalSubject))
        return NavigationStack {
            Group {
                if overrides.isEmpty {
                    Text("尚未自訂科目")
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        Section {
                            ForEach(overrides, id: \.original) { item in
                                let layout = typeSize.isAccessibilitySize
                                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                                    : AnyLayout(HStackLayout(spacing: 12))
                                layout {
                                    Button {
                                        editingOverride = item
                                    } label: {
                                        customSubjectLabel(item, showAbsent: !visibleSubjects.contains(item.original))
                                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                            .contentShape(.rect)
                                    }
                                    .buttonStyle(SchedulePressStyle())
                                    .accessibilityHint("編輯自訂科目")
                                    .accessibilityIdentifier("custom-subject-edit-\(item.original)")
                                    Button("還原") {
                                        model.scheduleOverrides = store.clearOverride(overrides: model.scheduleOverrides, original: item.original)
                                    }
                                    .buttonStyle(.bordered)
                                    .accessibilityLabel("還原\(item.original)")
                                    .accessibilityIdentifier("custom-subject-restore-\(item.original)")
                                }
                                .frame(minHeight: 44)
                            }
                        }
                    }
                }
            }
            .navigationTitle("自訂科目")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { showsCustomSubjects = false }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("全部還原") { confirmsRestoreAll = true }
                        .disabled(overrides.isEmpty)
                        .accessibilityIdentifier("custom-subjects-restore-all")
                }
            }
            .sheet(item: Binding(
                get: { editingOverride.map(EditedOverride.init) },
                set: { editingOverride = $0?.value }
            )) { edited in
                CustomSubjectEditor(item: edited.value) { subject, teacher, classroom in
                    model.scheduleOverrides = store.setOverride(
                        overrides: model.scheduleOverrides, original: edited.value.original,
                        subject: subject, teacher: teacher, classroom: classroom
                    )
                }
            }
            .confirmationDialog("全部還原？", isPresented: $confirmsRestoreAll, titleVisibility: .visible) {
                Button("全部還原", role: .destructive) { model.scheduleOverrides = "[]" }
                Button("取消", role: .cancel) {}
            } message: {
                Text("所有科目將恢復顯示校方提供的名稱、教師與教室。")
            }
        }
    }

    private func customSubjectLabel(_ item: PocketSubjectOverride, showAbsent: Bool) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(item.subject.isEmpty ? item.original : item.subject)
                .font(.body.weight(.semibold))
                .foregroundStyle(PocketColor.onSurface)
            Group {
                Text("原始名稱：\(item.original)")
                if !item.teacher.isEmpty { Text("教師：\(item.teacher)") }
                if !item.classroom.isEmpty { Text("教室：\(item.classroom)") }
                if showAbsent { Text("目前課表未出現") }
            }
            .font(.subheadline)
            .foregroundStyle(PocketColor.onSurfaceVariant)
        }
        .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
    }

    // MARK: Term and class choice

    private func openChoice() {
        draftYear = shownYear
        draftClass = classValue
        draftSemester = showsSemester
        optionsError = nil
        choosing = true
    }

    /// Android's selection card: term, class and timetable type, then 查詢課表.
    private var choiceView: some View {
        let store = PocketScheduleStore.shared
        let years = store.years()
        return ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("選擇課表範圍")
                        .font(PocketFont.sectionTitle)
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    Text("選擇學期、班級與顯示類型以載入排課資料")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
                if years.isEmpty {
                    PocketPendingView(
                        isLoading: loadingOptions,
                        title: "無法載入學期與班級",
                        message: optionsError,
                        retry: { Task { await loadOptions(yearValue: draftYear) } }
                    )
                } else {
                    choiceField("學期") {
                        Picker("學期", selection: $draftYear) {
                            ForEach(years, id: \.id) { Text($0.title).tag($0.id) }
                        }
                        .accessibilityIdentifier("schedule-choice-year")
                    }
                    choiceField("班級") {
                        Picker("班級", selection: $draftClass) {
                            Text("我的課表").tag("")
                            ForEach(store.classes(), id: \.id) { Text($0.title).tag($0.id) }
                        }
                        .disabled(loadingOptions)
                        .accessibilityIdentifier("schedule-choice-class")
                    }
                    choiceField("課表類型") {
                        Picker("課表類型", selection: $draftSemester) {
                            Text("學期課表").tag(true)
                            Text("週課表").tag(false)
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("schedule-choice-scope")
                    }
                    if loadingOptions {
                        ProgressView("正在載入班級…")
                            .font(.footnote)
                    } else if let optionsError {
                        Label(optionsError, systemImage: "exclamationmark.triangle")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    Button {
                        confirmChoice()
                    } label: {
                        Text("查詢課表")
                            .font(.headline)
                            .frame(maxWidth: .infinity, minHeight: 32)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .disabled(draftYear.isEmpty || loadingOptions)
                    .accessibilityIdentifier("schedule-choice-confirm")
                    if choosing, !model.needsScheduleChoice {
                        Button("取消") { choosing = false }
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .accessibilityIdentifier("schedule-choice-cancel")
                    }
                }
            }
            .padding(20)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
            .frame(maxWidth: 560)
            .pocketPage()
        }
        .accessibilityIdentifier("schedule-choice")
        .task {
            if draftYear.isEmpty { draftYear = shownYear }
            await loadOptions(yearValue: draftYear)
            if draftYear.isEmpty { draftYear = PocketScheduleStore.shared.years().first?.id ?? "" }
        }
        .onChange(of: draftYear) { old, new in
            guard !old.isEmpty, old != new else { return }
            Task { await loadOptions(yearValue: new) }
        }
    }

    private func choiceField<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .accessibilityHidden(true)
            content()
                .labelsHidden()
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// Loads the terms and the classes of `yearValue`; the demo has them already.
    private func loadOptions(yearValue: String) async {
        guard let live = model.account else { return }
        loadingOptions = true
        optionsError = await live.loadScheduleOptions(yearValue: yearValue)
        loadingOptions = false
        // A class of the previous term is not offered by this one.
        let classes = PocketScheduleStore.shared.classes().map(\.id)
        if !draftClass.isEmpty, !classes.contains(draftClass) { draftClass = "" }
    }

    /// Weeks from the clock's week to the week of an ISO date, Monday first.
    private static func weekOffset(from clock: PocketClock, to iso: String) -> Int? {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        calendar.firstWeekday = 2
        let format = Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day()
        let today = DateComponents(year: Int(clock.year), month: Int(clock.month), day: Int(clock.day))
        guard let target = try? format.parse(iso), let now = calendar.date(from: today),
              let start = calendar.dateInterval(of: .weekOfYear, for: now)?.start,
              let end = calendar.dateInterval(of: .weekOfYear, for: target)?.start,
              let days = calendar.dateComponents([.day], from: start, to: end).day else { return nil }
        return days / 7
    }

    private func confirmChoice() {
        model.chooseSchedule(yearValue: draftYear, classValue: draftClass)
        showsSemester = draftSemester
        weekOffset = 0
        choosing = false
        reloadToken += 1
    }

    // MARK: Week picker

    private var weekPicker: some View {
        let weeks = PocketScheduleStore.shared.weeks(yearValue: shownYear)
        return NavigationStack {
            Group {
                if let weeks, !weeks.isEmpty {
                    let selected = weeks.first {
                        PocketScheduleStore.shared.weekOffset(clock: model.clock, startDate: $0.id)?.intValue == weekOffset
                    }
                    ScrollView {
                        VStack(spacing: 0) {
                            ForEach(weeks, id: \.id) { week in
                                let offset = PocketScheduleStore.shared.weekOffset(clock: model.clock, startDate: week.id)?.intValue
                                VStack(spacing: 0) {
                                    Button {
                                        if let offset { weekOffset = offset }
                                        showsWeekPicker = false
                                    } label: {
                                        let layout = typeSize.isAccessibilitySize
                                            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                                            : AnyLayout(HStackLayout(spacing: 12))
                                        layout {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(week.title).font(.body.weight(.semibold))
                                                Text(week.detail).font(.subheadline).monospacedDigit()
                                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                                            }
                                            .lineLimit(typeSize.isAccessibilitySize ? 1 : nil)
                                            .minimumScaleFactor(typeSize.isAccessibilitySize ? 0.85 : 1)
                                            if !typeSize.isAccessibilitySize {
                                                Spacer(minLength: 8)
                                            }
                                            if offset == 0 || offset == weekOffset {
                                                HStack(spacing: 12) {
                                                    if offset == 0 {
                                                        Text("本週").font(.caption.weight(.semibold)).foregroundStyle(PocketColor.primary)
                                                    }
                                                    if offset == weekOffset {
                                                        Image(systemName: "checkmark").foregroundStyle(PocketColor.primary)
                                                            .accessibilityHidden(true)
                                                    }
                                                }
                                            }
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .padding(.vertical, 12)
                                        .padding(.horizontal, 16)
                                        .contentShape(.rect)
                                    }
                                    .buttonStyle(SchedulePressStyle())
                                    .disabled(offset == nil)
                                    .accessibilityAddTraits(offset == weekOffset ? .isSelected : [])
                                    .accessibilityIdentifier("schedule-week-\(week.id)")
                                    if week.id != weeks.last?.id { Divider().padding(.horizontal, 16) }
                                }
                            }
                        }
                        .scrollTargetLayout()
                        .background(PocketColor.surfaceLow, in: RoundedRectangle(cornerRadius: 20))
                        .padding(16)
                    }
                    .scrollPosition($pickerPosition, anchor: .center)
                    .onChange(of: selected?.id, initial: true) { _, id in
                        if let id { pickerPosition.scrollTo(id: id, anchor: .center) }
                    }
                } else if weeks != nil {
                    Text("學校尚未提供可選週次")
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    PocketPendingView(isLoading: loadingWeeks, title: "無法取得週次", message: weeksError) {
                        Task { await loadWeeks() }
                    }
                }
            }
            .navigationTitle("選擇週次")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { showsWeekPicker = false }
                        .accessibilityIdentifier("schedule-close-week-picker")
                }
            }
            .task { if weeks == nil { await loadWeeks() } }
        }
    }

    private func loadWeeks() async {
        guard let live = model.account, !shownYear.isEmpty else {
            weeksError = "無法取得週次，請重試"
            return
        }
        loadingWeeks = true
        weeksError = await live.loadScheduleWeeks(yearValue: shownYear)
        loadingWeeks = false
    }

    private var classPicker: some View {
        Picker("班級", selection: Binding(
            get: { model.scheduleClass },
            set: { model.chooseSchedule(yearValue: model.scheduleYear, classValue: $0) }
        )) {
            // An empty value is the student's own timetable; every school class keeps its own code.
            Text("我的課表").tag("")
            ForEach(PocketScheduleStore.shared.classes()) { item in
                Text(item.title).tag(item.id)
            }
        }
    }

    @ViewBuilder
    private func imageActions(_ schedule: PocketSchedule) -> some View {
        ShareLink(
            item: ScheduleImageExport(schedule: schedule, colorScheme: colorScheme),
            preview: SharePreview("\(schedule.className) \(schedule.scopeLabel)")
        ) {
            Label("分享課表圖片", systemImage: "square.and.arrow.up")
        }
        Button("儲存到照片", systemImage: "square.and.arrow.down") {
            Task { await saveToPhotos(schedule) }
        }
        .disabled(savingPhoto)
        .accessibilityIdentifier("schedule-save-photo")
    }

    /// Add-only access: the app can write the image but never read the library.
    private func saveToPhotos(_ schedule: PocketSchedule) async {
        guard !savingPhoto else { return }
        savingPhoto = true
        defer { savingPhoto = false }
        let export = ScheduleImageExport(schedule: schedule, colorScheme: colorScheme)
        guard let data = try? await export.png() else {
            photoMessage = "無法產生課表圖片。"
            return
        }
        switch await SchedulePhotoSaver.save(png: data) {
        case .saved: photoMessage = "已儲存到照片。"
        case .denied: photoMessage = "尚未允許加入照片。請到「設定」›「壢中 Pocket」›「照片」開啟後再試一次。"
        case .failed: photoMessage = "儲存失敗，請再試一次。"
        }
    }

    struct LoadRequest: Equatable {
        let yearValue: String
        let classValue: String
        let weekOffset: Int
        let reloadToken: Int

        func schoolWeekOffset(clock: PocketClock) -> Int {
            Int(PocketSchedules.shared.requestWeekOffset(
                clock: clock, weekOffset: Int32(weekOffset), classValue: classValue, yearValue: yearValue
            ))
        }

        @MainActor
        func load(clock: () -> PocketClock, prepareBaseline: () async -> Void, loadWeek: (Int) async -> Void) async {
            await prepareBaseline()
            guard !Task.isCancelled, weekOffset != 0 else { return }
            // A published next week can move the automatic week while preparing the baseline.
            await loadWeek(schoolWeekOffset(clock: clock()))
        }
    }

    private func loadSchedule(_ request: LoadRequest) async {
        guard let live = model.account, !Task.isCancelled else { return }
        let needsBaseline = handledReloadToken != request.reloadToken
            || !schedule(scope: .currentWeek, offset: 0).isAvailable
            || !schedule(scope: .semester, offset: 0).isAvailable
        guard needsBaseline || request.weekOffset != 0 else { return }
        loadingSchedule = true
        defer { if !Task.isCancelled { loadingSchedule = false } }
        await request.load(clock: { model.clock }) {
            guard needsBaseline else { return }
            _ = await live.loadSchedule(classValue: request.classValue, yearValue: request.yearValue)
            if !Task.isCancelled { handledReloadToken = request.reloadToken }
        } loadWeek: { offset in
            _ = await live.loadScheduleWeek(classValue: request.classValue, weekOffset: offset, yearValue: request.yearValue)
        }
    }

    private func refreshSchedule() async {
        guard !isUpdating, canRefresh else { return }
        refreshing = true
        refreshNotice = nil
        defer { refreshing = false }
        let year = yearValue, classCode = classValue, offset = weekOffset, semester = showsSemester
        let outcome: LiveDataController.ScheduleLoadOutcome
        if let live = model.account {
            if semester || offset == 0 {
                outcome = await live.loadSchedule(classValue: classCode, yearValue: year,
                                                  reporting: semester ? .semester : .currentWeek)
            } else {
                outcome = await live.loadScheduleWeek(
                    classValue: classCode, weekOffset: loadRequest.schoolWeekOffset(clock: model.clock), yearValue: year
                )
            }
        } else {
            #if DEBUG
            demoRefreshAttempts += 1
            try? await Task.sleep(for: .milliseconds(450))
            outcome = UserDefaults.standard.bool(forKey: "demoScheduleRefreshFailure") && demoRefreshAttempts == 1
                ? .failed : .loaded
            #else
            return
            #endif
        }
        guard !Task.isCancelled, year == yearValue, classCode == classValue,
              offset == weekOffset, semester == showsSemester else { return }
        guard currentSchedule.isAvailable else { return }
        switch outcome {
        case .loaded, .cancelled: return
        case .unpublished: refreshNotice = "學校尚未提供這一週的課表，保留目前資料"
        case .failed: refreshNotice = "無法更新，暫時顯示已儲存的課表"
        }
        if let refreshNotice { AccessibilityNotification.Announcement(refreshNotice).post() }
    }

    /// With accessibility text five columns cannot hold a subject name, so the grid keeps a
    /// readable column width and scrolls sideways instead.
    @ViewBuilder
    private func grid(_ schedule: PocketSchedule) -> some View {
        if typeSize.isAccessibilitySize {
            ScrollView(.horizontal) {
                ScheduleGrid(schedule: schedule) { selectedLesson = ScheduleLessonSelection(cell: $0) }
                    .frame(minWidth: CGFloat(schedule.days.count + 1) * axGridColumnWidth)
                    .containerRelativeFrame(.horizontal) { length, _ in
                        max(length, CGFloat(schedule.days.count + 1) * axGridColumnWidth)
                    }
            }
            .scrollIndicators(.visible)
            // Lessons scrolling past the panel edge are cut along the tiles' own corners.
            .clipShape(ScheduleShape.tile)
            .accessibilityIdentifier("schedule-grid-scroll")
        } else {
            ScheduleGrid(schedule: schedule) { selectedLesson = ScheduleLessonSelection(cell: $0) }
        }
    }

    private func header(_ schedule: PocketSchedule) -> some View {
        let weekSchedule = showsSemester ? self.schedule(scope: .currentWeek, offset: weekOffset) : schedule
        let range = weekSchedule.rangeText.replacingOccurrences(of: " – ", with: "–")
        return HStack(spacing: 8) {
            ZStack {
                ViewThatFits(in: .horizontal) {
                    if !typeSize.isAccessibilitySize {
                        weekNavigation(range: range, week: weekSchedule.weekText, stacked: false)
                    }
                    weekNavigation(range: range, week: weekSchedule.weekText, stacked: true)
                }
                .opacity(showsSemester ? 0 : 1)
                .accessibilityHidden(showsSemester)
                .allowsHitTesting(!showsSemester)
                if showsSemester {
                    Text(schedule.termText)
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurface)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("schedule-range")
                }
            }
            displayModeButton
        }
    }

    private func scopeOption(_ title: String, detail: String, semester: Bool) -> some View {
        Button {
            showsSemester = semester
        } label: {
            Text(title)
            Text(detail)
            if showsSemester == semester { Image(systemName: "checkmark") }
        }
        .accessibilityAddTraits(showsSemester == semester ? .isSelected : [])
    }

    private var usesNavigationSubtitle: Bool {
        if #available(iOS 26.0, *) { return !typeSize.isAccessibilitySize }
        return false
    }

    private func classLabel(_ name: String) -> some View {
        Text(name)
            .font(.caption)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            .foregroundStyle(PocketColor.onSurfaceVariant)
            .accessibilityIdentifier("schedule-class")
    }

    @ViewBuilder
    private func weekNavigation(range: String, week: String, stacked: Bool) -> some View {
        let date = Text(range)
            .font(.subheadline.bold())
            .monospacedDigit()
            .foregroundStyle(PocketColor.onSurface)
        let weekNumber = Text(week)
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(PocketColor.onSurfaceVariant)
        let rangeLabel = [range, week].filter { !$0.isEmpty }.joined(separator: "，")
        if stacked {
            VStack(spacing: 0) {
                scheduleRange(rangeLabel) { date.minimumScaleFactor(0.8).lineLimit(1) }
                weekArrows { weekNumber }
            }
        } else {
            weekArrows {
                scheduleRange(rangeLabel) {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        date
                        if !week.isEmpty { weekNumber }
                    }
                    .fixedSize(horizontal: true, vertical: false)
                }
            }
        }
    }

    private func scheduleRange<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        content()
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier("schedule-range")
            .onTapGesture { weekOffset = 0 }
            .onLongPressGesture { showsWeekPicker = true }
            .accessibilityActions {
                Button("回到本週") { weekOffset = 0 }
                Button("選擇週次") { showsWeekPicker = true }
            }
    }

    private func weekArrows<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        HStack(spacing: 0) {
            weekArrow("上一週", systemImage: "chevron.left", delta: -1)
                .disabled(!canStepWeek(-1))
                .accessibilityIdentifier("schedule-previous-week")
            content()
                .frame(maxWidth: .infinity, minHeight: 44)
            weekArrow("下一週", systemImage: "chevron.right", delta: 1)
                .disabled(!canStepWeek(1))
                .accessibilityIdentifier("schedule-next-week")
        }
    }

    private func canStepWeek(_ delta: Int) -> Bool {
        delta < 0 ? !(weekOffsets.min().map { weekOffset <= $0 } ?? false) : !(weekOffsets.max().map { weekOffset >= $0 } ?? false)
    }

    private func stepWeek(_ delta: Int) {
        guard canStepWeek(delta) else { return }
        weekOffset += delta
    }

    /// Tap steps a week; a long press opens 選擇週次 instead.
    private func weekArrow(_ title: String, systemImage: String, delta: Int) -> some View {
        Button {
            if arrowLongPressed { arrowLongPressed = false } else { stepWeek(delta) }
        } label: {
            Image(systemName: systemImage)
                .font(.subheadline.weight(.semibold))
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(canStepWeek(delta) ? PocketColor.onSurface : PocketColor.onSurfaceVariant.opacity(0.45))
        .accessibilityLabel(title)
        .simultaneousGesture(LongPressGesture(minimumDuration: 0.45).onEnded { _ in
            arrowLongPressed = true
            showsWeekPicker = true
        })
        // Some iOS versions never deliver the button action after a long press; the next tap must still step.
        .onChange(of: showsWeekPicker) { _, showing in
            if !showing { arrowLongPressed = false }
        }
        .accessibilityHint("長按可選擇週次")
        .accessibilityActions {
            Button("選擇週次") { showsWeekPicker = true }
        }
    }

    /// Android's 單日／整週 switch; the icon shows the layout it switches to.
    private var displayModeButton: some View {
        let day = displayMode == .day
        return Button {
            model.scheduleDisplayMode = day ? .week : .day
        } label: {
            Image(systemName: day ? "rectangle.split.3x1" : "calendar")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(PocketColor.onPrimaryContainer)
                .frame(width: 40, height: 40)
                .background(PocketColor.primaryContainer, in: .circle)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(day ? "目前單日顯示，切換為整週顯示" : "目前整週顯示，切換為單日顯示")
        .accessibilityIdentifier("schedule-display-mode")
    }

}

struct SchedulePressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.75 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

@MainActor
private final class ScheduleImageExport: Transferable {
    private enum RenderingError: Error { case missingImage }

    private let schedule: PocketSchedule
    private let colorScheme: ColorScheme

    init(schedule: PocketSchedule, colorScheme: ColorScheme) {
        self.schedule = schedule
        self.colorScheme = colorScheme
    }

    nonisolated static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { try await $0.png() }
            .suggestedFileName("課表.png")
    }

    func png() async throws -> Data {
        let heading = schedule.scope == .semester
            ? schedule.termText
            : [schedule.rangeText, schedule.weekText].filter { !$0.isEmpty }.joined(separator: " · ")
        let content = VStack(alignment: .leading, spacing: 12) {
            Text("\(schedule.className) · \(schedule.scopeLabel)")
                .font(PocketFont.sectionTitle)
                .foregroundStyle(PocketColor.onSurface)
            Text(heading)
                .font(.subheadline)
                .foregroundStyle(PocketColor.onSurfaceVariant)
            ScheduleGrid(schedule: schedule, showsTemporalStatus: false) { _ in }.schedulePanel()
        }
        .padding(20)
        .frame(width: 640)
        .background(PocketColor.background)
        .environment(\.colorScheme, colorScheme)
        .environment(\.horizontalSizeClass, .regular)
        .dynamicTypeSize(.large)
        let renderer = ImageRenderer(content: content)
        renderer.scale = 2
        guard let image = renderer.cgImage else { throw RenderingError.missingImage }
        return try await Task.detached(priority: .userInitiated) {
            let data = NSMutableData()
            guard let destination = CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil)
            else { throw RenderingError.missingImage }
            CGImageDestinationAddImage(destination, image, nil)
            guard CGImageDestinationFinalize(destination) else { throw RenderingError.missingImage }
            return data as Data
        }.value
    }
}

/// One corner system for the timetable: the panel's continuous corner, and tiles inset by the
/// panel padding whose radius is the panel radius minus that inset, so every corner is concentric.
enum ScheduleShape {
    static let panelRadius: CGFloat = 22
    static let inset: CGFloat = 6
    static let tileRadius = panelRadius - inset
    static let panel = RoundedRectangle(cornerRadius: panelRadius, style: .continuous)
    static let tile = RoundedRectangle(cornerRadius: tileRadius, style: .continuous)
}

extension View {
    /// Flat panel behind the grid, as Android's surfaceContainerLow card; no shadow.
    func schedulePanel() -> some View {
        padding(ScheduleShape.inset)
            .background(PocketColor.surfaceLow, in: ScheduleShape.panel)
    }
}

private struct ScheduleGrid: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    @ScaledMetric(relativeTo: .caption) private var compactRowHeight: CGFloat = 56
    @ScaledMetric(relativeTo: .caption2) private var timeFontSize: CGFloat = 9
    let schedule: PocketSchedule
    var showsTemporalStatus = true
    let onSelect: (PocketScheduleCell) -> Void

    private let lunchGap: CGFloat = 10
    private let lastMorningPeriod = 4

    private let gap: CGFloat = 4
    private var rowHeight: CGFloat { sizeClass == .regular ? compactRowHeight + 30 : compactRowHeight }
    private var timeColumnWidth: CGFloat { max(sizeClass == .regular ? 56 : 32, timeFontSize * 3.6) }

    var body: some View {
        let cellsByDay = Dictionary(grouping: schedule.cells, by: \.dayOfWeek)
        VStack(spacing: gap) {
            HStack(spacing: gap) {
                Text("節次")
                    .font(.caption2)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .frame(width: timeColumnWidth)
                    .accessibilityHidden(true)
                ForEach(schedule.days, id: \.dayOfWeek) { day in
                    let today = showsTemporalStatus && day.isToday
                    VStack(spacing: 1) {
                        Text(day.label)
                            .font(.subheadline.weight(.semibold))
                        if schedule.scope == .currentWeek {
                            Text(day.dateText.split(separator: "/").last.map(String.init) ?? day.dateText)
                                .font(.caption2)
                                .monospacedDigit()
                                .lineLimit(1)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 3)
                                .foregroundStyle(today ? PocketColor.onPrimaryContainer : PocketColor.onSurfaceVariant)
                                .background(today ? PocketColor.primaryContainer : .clear, in: .capsule)
                        }
                    }
                    .foregroundStyle(PocketColor.onSurface)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 3)
                    .frame(minHeight: 44)
                    .contentShape(.accessibility, Rectangle())
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(schedule.scope == .currentWeek ? "週\(day.label)，\(day.dateText)\(today ? "，今天" : "")" : "週\(day.label)")
                }
            }

            HStack(alignment: .top, spacing: gap) {
                VStack(spacing: 0) {
                    ForEach(Array(schedule.periods.enumerated()), id: \.element.number) { index, period in
                        VStack(spacing: 1) {
                            Text("\(period.number)")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(PocketColor.onSurface)
                            if !period.start.isEmpty {
                                VStack(spacing: 0) {
                                    Text(period.start)
                                    if !period.end.isEmpty { Text(period.end) }
                                }
                                .font(.system(size: timeFontSize))
                                .monospacedDigit()
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                                .fixedSize()
                            }
                        }
                        .frame(width: timeColumnWidth, height: rowHeight)
                        .padding(.bottom, bottomGap(afterRow: index))
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(periodAccessibilityText(period))
                    }
                }
                ForEach(schedule.days, id: \.dayOfWeek) { day in
                    VStack(spacing: 0) {
                        ForEach(slots(day: day.dayOfWeek, cells: cellsByDay[day.dayOfWeek] ?? [])) { slot in
                            Group {
                                if let cell = slot.cell {
                                    Button {
                                        onSelect(cell)
                                    } label: {
                                        ScheduleCellView(cell: cell, weekday: day.label, showsTemporalStatus: showsTemporalStatus)
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(SchedulePressStyle())
                                } else {
                                    Color.clear.accessibilityHidden(true)
                                }
                            }
                            .frame(height: height(rows: slot.rows))
                            .padding(.bottom, bottomGap(afterRow: slot.rows.upperBound - 1))
                        }
                    }
                    .frame(maxWidth: .infinity)
                }
            }
        }
    }

    private struct Slot: Identifiable {
        let id: String
        let rows: Range<Int>
        let cell: PocketScheduleCell?
    }

    /// One slot per row, by period number: a lesson spans its rows and an empty period keeps its
    /// place, so a free period never pulls later lessons into the wrong row.
    private func slots(day: Int32, cells: [PocketScheduleCell]) -> [Slot] {
        let rowOf = Dictionary(schedule.periods.enumerated().map { ($1.number, $0) }, uniquingKeysWith: { first, _ in first })
        var starts: [Int: PocketScheduleCell] = [:]
        for cell in cells {
            if let row = rowOf[cell.period], starts[row] == nil { starts[row] = cell }
        }
        var result: [Slot] = []
        var row = 0
        while row < schedule.periods.count {
            if let cell = starts[row] {
                let end = min(row + max(Int(cell.span), 1), schedule.periods.count)
                result.append(Slot(id: "cell-\(cell.id)", rows: row..<end, cell: cell))
                row = end
            } else {
                result.append(Slot(id: "empty-\(day)-\(schedule.periods[row].number)", rows: row..<(row + 1), cell: nil))
                row += 1
            }
        }
        return result
    }

    private var lunchRow: Int? {
        guard let index = schedule.periods.firstIndex(where: { $0.number == Int32(lastMorningPeriod) }),
              index < schedule.periods.count - 1 else { return nil }
        return index
    }

    private func height(rows: Range<Int>) -> CGFloat {
        var total = CGFloat(rows.count) * rowHeight
        for row in rows.dropLast() { total += bottomGap(afterRow: row) }
        return total
    }

    private func bottomGap(afterRow row: Int) -> CGFloat {
        if row >= schedule.periods.count - 1 { return 0 }
        return row == lunchRow ? lunchGap : gap
    }

    private func periodAccessibilityText(_ period: PocketPeriod) -> String {
        if period.start.isEmpty { return "第 \(period.number) 節" }
        if period.end.isEmpty { return "第 \(period.number) 節，\(period.start) 開始" }
        return "第 \(period.number) 節，\(period.start) 至 \(period.end)"
    }
}

private struct ScheduleCellView: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    let cell: PocketScheduleCell
    let weekday: String
    let showsTemporalStatus: Bool

    var body: some View {
        let color = PocketColor.subject(light: cell.colorLight, dark: cell.colorDark)
        let isCurrent = showsTemporalStatus && cell.status == .current
        let isCancelled = cell.change == .cancelled
        let isChanged = cell.change != .none
        let dimmed = showsTemporalStatus && cell.status == .ended
        // Every lesson is its own tile; a short subject-colour mark sits above the name, changes
        // use the tertiary container and the current lesson an outline, all on the same shape.
        let fill = isChanged ? PocketColor.tertiaryContainer : PocketColor.surfaceHigh
        VStack(spacing: 4) {
            Capsule()
                .fill(color)
                .frame(width: 18, height: 3)
                .opacity(dimmed ? 0.45 : 1)
            Text(cell.subject)
                .font(sizeClass == .regular ? .callout.weight(.semibold) : .footnote.weight(.semibold))
                .strikethrough(isCancelled)
                .lineLimit(cell.span > 1 ? 5 : 3)
                .multilineTextAlignment(.center)
                .foregroundStyle(isChanged ? PocketColor.onTertiaryContainer : PocketColor.onSurface)
            if !cell.classroom.isEmpty, sizeClass == .regular || cell.span > 1 {
                Text(cell.classroom)
                    .font(.caption2)
                    .lineLimit(1)
                    .foregroundStyle(isChanged ? PocketColor.onTertiaryContainer : PocketColor.onSurfaceVariant)
            }
        }
        .opacity(dimmed ? 0.65 : 1)
        .padding(.horizontal, 3)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(fill, in: ScheduleShape.tile)
        .overlay {
            if isCurrent {
                ScheduleShape.tile.strokeBorder(PocketColor.primary, lineWidth: 2)
            }
        }
        .contentShape(ScheduleShape.tile)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(.isButton)
    }

    private var accessibilityText: String {
        let lastPeriod = cell.period + cell.span - 1
        let periods = cell.span > 1 ? "第 \(cell.period) 至 \(lastPeriod) 節" : "第 \(cell.period) 節"
        var parts = ["週\(weekday)", periods, cell.timeText, cell.subject, cell.teacher, cell.classroom]
        if showsTemporalStatus, cell.status == .current { parts.append("上課中") }
        if showsTemporalStatus, cell.status == .ended { parts.append("已下課") }
        if !cell.changeNote.isEmpty { parts.append(cell.changeNote) }
        return parts.filter { !$0.isEmpty }.joined(separator: "，")
    }
}

private struct EditedOverride: Identifiable {
    let value: PocketSubjectOverride
    var id: String { value.original }
}

private struct ScheduleLessonSelection: Identifiable {
    let cell: PocketScheduleCell
    var period: PocketPeriod?
    var status: PocketCellStatus?
    var id: String { "\(cell.dayOfWeek)-\(period?.number ?? cell.period)" }

    var periodText: String {
        if let period { return "第 \(period.number) 節" }
        let last = cell.period + cell.span - 1
        return cell.span > 1 ? "第 \(cell.period)–\(last) 節" : "第 \(cell.period) 節"
    }

    var timeText: String {
        guard let period else { return cell.timeText == periodText ? "" : cell.timeText }
        return [period.start, period.end].filter { !$0.isEmpty }.joined(separator: "–")
    }
}

private struct ScheduleOverrideFields: View {
    private enum Field: Hashable { case subject, teacher, classroom }
    @FocusState private var focus: Field?
    @Binding var subject: String
    @Binding var teacher: String
    @Binding var classroom: String
    let subjectIdentifier: String

    static func isValid(_ values: String...) -> Bool {
        let limit = Int(PocketScheduleStore.shared.maxOverrideLength())
        return values.allSatisfy { $0.trimmingCharacters(in: .whitespacesAndNewlines).utf16.count <= limit }
    }

    var body: some View {
        TextField("科目名稱", text: $subject)
            .focused($focus, equals: .subject)
            .submitLabel(.next)
            .onSubmit { focus = .teacher }
            .accessibilityIdentifier(subjectIdentifier)
        TextField("教師（留空使用原本的）", text: $teacher)
            .focused($focus, equals: .teacher)
            .submitLabel(.next)
            .onSubmit { focus = .classroom }
        TextField("教室（留空使用原本的）", text: $classroom)
            .focused($focus, equals: .classroom)
            .submitLabel(.done)
            .onSubmit { focus = nil }
        if !Self.isValid(subject, teacher, classroom) {
            Text("每欄最多 \(PocketScheduleStore.shared.maxOverrideLength()) 字")
                .font(.footnote)
                .foregroundStyle(.red)
        }
    }
}

/// Android's 自訂 dialog in 自訂科目: the school's subject keeps its key; blank fields use the school's value.
private struct CustomSubjectEditor: View {
    @Environment(\.dismiss) private var dismiss
    let item: PocketSubjectOverride
    let save: (String, String, String) -> Void
    @State private var subject: String
    @State private var teacher: String
    @State private var classroom: String

    init(item: PocketSubjectOverride, save: @escaping (String, String, String) -> Void) {
        self.item = item
        self.save = save
        _subject = State(initialValue: item.subject.isEmpty ? item.original : item.subject)
        _teacher = State(initialValue: item.teacher)
        _classroom = State(initialValue: item.classroom)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ScheduleOverrideFields(subject: $subject, teacher: $teacher, classroom: $classroom,
                                           subjectIdentifier: "custom-subject-name")
                } header: {
                    Text("校方科目：\(item.original)")
                }
            }
            .navigationTitle("自訂")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        save(subject, teacher, classroom)
                        dismiss()
                    }
                    .accessibilityIdentifier("custom-subject-save")
                    .disabled(!ScheduleOverrideFields.isValid(subject, teacher, classroom))
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct ScheduleCellSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var editing = false
    @State private var subject = ""
    @State private var teacher = ""
    @State private var classroom = ""
    let lesson: ScheduleLessonSelection
    let days: [PocketScheduleDay]
    let semesterCell: PocketScheduleCell?
    private var cell: PocketScheduleCell { lesson.cell }

    var body: some View {
        let day = days.first { $0.dayOfWeek == cell.dayOfWeek }
        ScrollView {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        Text("週\(day?.label ?? "") · \(lesson.periodText)")
                        if !lesson.timeText.isEmpty { Text(lesson.timeText).monospacedDigit() }
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    Text(cell.subject)
                        .font(PocketFont.display(32, relativeTo: .largeTitle))
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    let status = lesson.status ?? cell.status
                    if status != .normal {
                        Text(status == .current ? "上課中" : "已下課")
                            .font(.subheadline)
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                Spacer()
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "xmark")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .frame(width: 32, height: 32)
                        .background(PocketColor.surfaceHigh, in: .circle)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("關閉")
            }
            if cell.change != .none {
                changeComparison.padding(.top, 14)
            } else if !cell.classroom.isEmpty || !cell.teacher.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    detail("person", "授課教師", cell.teacher)
                    detail("door.left.hand.open", "上課教室", cell.classroom)
                }
                .padding(.top, 14)
            }
            overrideSection
        }
        .padding(.horizontal, 24)
        .padding(.top, 28)
        .padding(.bottom, 24)
        .frame(maxWidth: .infinity, alignment: .top)
        }
        .scrollBounceBehavior(.basedOnSize)
        .presentationBackground(PocketColor.background)
        .animation(reduceMotion ? nil : .smooth(duration: 0.22), value: editing)
    }

    @ViewBuilder private var overrideSection: some View {
        if editing {
            VStack(alignment: .leading, spacing: 10) {
                ScheduleOverrideFields(subject: $subject, teacher: $teacher, classroom: $classroom,
                                       subjectIdentifier: "override-subject")
                    .textFieldStyle(.roundedBorder)
                let layout = typeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                    : AnyLayout(HStackLayout(spacing: 12))
                layout {
                    Button("儲存") {
                        model.scheduleOverrides = PocketScheduleStore.shared.setOverride(
                            overrides: model.scheduleOverrides, original: cell.originalSubject,
                            subject: subject, teacher: teacher, classroom: classroom
                        )
                        dismiss()
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!ScheduleOverrideFields.isValid(subject, teacher, classroom))
                    .accessibilityIdentifier("override-save")
                    if cell.isOverridden {
                        Button("還原", role: .destructive) {
                            model.scheduleOverrides = PocketScheduleStore.shared.clearOverride(
                                overrides: model.scheduleOverrides, original: cell.originalSubject
                            )
                            dismiss()
                        }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("override-clear")
                    }
                    Button("取消", role: .cancel) { editing = false }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("override-cancel")
                }
            }
            .padding(.top, 20)
        } else {
            Button {
                let saved = PocketScheduleStore.shared.overrides(overrides: model.scheduleOverrides)
                    .first { $0.original == cell.originalSubject }
                subject = saved.flatMap { $0.subject.isEmpty ? nil : $0.subject } ?? cell.subject
                teacher = saved?.teacher ?? ""
                classroom = saved?.classroom ?? ""
                editing = true
            } label: {
                Text(cell.isOverridden ? "編輯自訂名稱（原「\(cell.originalSubject)」）" : "自訂")
                    .font(.subheadline.weight(.semibold))
            }
            .buttonStyle(.bordered)
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.top, 14)
            .accessibilityIdentifier("override-edit")
        }
    }

    @ViewBuilder
    private func detail(_ icon: String, _ label: String, _ value: String) -> some View {
        if !value.isEmpty {
            let layout = typeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                : AnyLayout(HStackLayout(spacing: 12))
            layout {
                PocketIconTile(systemImage: icon, size: 40)
                VStack(alignment: .leading, spacing: 3) {
                    Text(label).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                    Text(value).font(.body.weight(.semibold)).foregroundStyle(PocketColor.onSurface)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 20))
            .accessibilityElement(children: .combine)
        }
    }

    private var changeComparison: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 10))
        return VStack(alignment: .leading, spacing: 10) {
            Text(cell.change == .added ? "加課" : cell.change == .cancelled ? "停課" : "調課")
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .foregroundStyle(PocketColor.onTertiaryContainer)
                .background(PocketColor.tertiaryContainer, in: .capsule)
            if !cell.changeNote.isEmpty {
                Text(cell.changeNote)
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
            layout {
                comparisonCard("學期課表", semesterCell, empty: cell.change == .added ? "無排課" : "尚未載入")
                comparisonCard("本週課表", cell.change == .cancelled ? nil : cell, empty: "無", highlighted: true)
            }
        }
    }

    private func comparisonCard(_ title: String, _ cell: PocketScheduleCell?, empty: String, highlighted: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.subheadline.weight(.semibold))
            Text(cell?.subject ?? empty).font(.headline)
            if let cell, !cell.teacher.isEmpty { Text("教師：\(cell.teacher)").font(.subheadline) }
            if let cell, !cell.classroom.isEmpty { Text("教室：\(cell.classroom)").font(.subheadline) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .foregroundStyle(highlighted ? PocketColor.onTertiaryContainer : PocketColor.onSurface)
        .background(highlighted ? PocketColor.tertiaryContainer : PocketColor.surfaceLow, in: .rect(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }
}

/// Photos calls its handlers on its own queues, so nothing here may be tied to the main actor.
private enum SchedulePhotoSaver {
    enum Outcome { case saved, denied, failed }

    nonisolated static func save(png: Data) async -> Outcome {
        guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized else { return .denied }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, data: png, options: nil)
            }
            return .saved
        } catch {
            return .failed
        }
    }
}
