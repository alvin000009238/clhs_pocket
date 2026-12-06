import Charts
import Accessibility
import PocketShared
import SwiftUI

struct GradesView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var examValue: String?
    @State private var loadingExam = false
    @State private var showsExport = false
    @State private var creditsExam: CreditsExam?
    @State private var creditsRevision = 0
    @State private var showsReminders = false
    /// Android's 成績／分析 tabs; scene storage keeps the tab when returning to the page.
    @SceneStorage("grades-tab") private var tab = 0
    @State private var filter = GradeSubjectFilter.all
    @State private var sort = GradeSubjectSort.school
    @State private var creditsJson: String?
    @Namespace private var subjectRotor

    var body: some View {
        let source = model.dataSource
        let report = source.grades(examValue: examValue ?? source.defaultExamValue())
        ScrollView {
            VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                if !source.gradeTerms().isEmpty {
                    examPicker(report: report, terms: source.gradeTerms())
                }
                if !report.isLoaded, model.live?.isLoadingPrivate == true || loadingExam {
                    GradeLoadingCards()
                } else if !report.isLoaded {
                    PocketPendingView(
                        isLoading: false,
                        title: "成績尚未載入", message: model.live?.lastError
                    ) { Task { await reload(report) } }
                } else {
                Picker("檢視", selection: $tab) {
                    Text("成績").tag(0)
                    Text("分析").tag(1)
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("grades-tab")
                if tab == 0 {
                    PocketColumns {
                        GradeSummaryCard(report: report)
                    } trailing: {
                        subjectList(report)
                    }
                } else {
                    PocketColumns {
                        VStack(spacing: PocketMetrics.cardSpacing) {
                            NavigationLink(value: PocketRoute.subjectTrend()) {
                                TrendOverviewCard(examValue: report.examValue)
                            }
                            .buttonStyle(.plain)
                            .pocketHover()
                            .accessibilityIdentifier("trend-overview")
                            tools(report: report)
                        }
                    } trailing: {
                        // Android's order, then the iOS summary cards kept from before the sync.
                        VStack(spacing: PocketMetrics.cardSpacing) {
                            if let insight = PocketGradeInsights.shared.insight(examValue: report.examValue, creditsJson: creditsJson) {
                                GradeInsightCards(insight: insight, examValue: report.examValue)
                            }
                            AnalysisCard(analysis: PocketGrades.shared.analysis(examValue: report.examValue, unused: false))
                            if !report.strengths.isEmpty || !report.weaknesses.isEmpty {
                                InsightCard(strengths: report.strengths, weaknesses: report.weaknesses)
                            }
                            actions(report: report)
                        }
                    }
                }
                }
            }
            .pocketPage()
        }
        .refreshable { await reload(report) }
        .focusedSceneValue(\.pocketRefresh, model.selectedTab == .grades ? PocketRefresh { await reload(report) } : nil)
        .sensoryFeedback(.selection, trigger: examValue)
        .onChange(of: model.gradesFocus, initial: true) {
            // A grade alert or link opens 成績 on its exam (or the newest one), also when this page is created after it.
            guard model.takeGradesFocus() else { return }
            // Before the exam list is known (a cold launch), the key is kept for the shared lookup.
            examValue = model.takeGradesFocusExam().flatMap { model.dataSource.gradeTerms().isEmpty ? $0 : knownExam($0) }
            tab = 0
        }
        .sensoryFeedback(.selection, trigger: tab)
        // Both reads also re-run once the account and exam list arrive: a cold-launch link asks before either exists.
        .task(id: "\(report.examValue)#\(creditsRevision)#\(model.account != nil)#\(source.gradeTerms().count)") {
            creditsJson = await model.account?.simulatorCredits(examValue: report.examValue)
        }
        .task(id: "\(report.examValue)\(report.isLoaded ? "" : "?")#\(model.account != nil)#\(source.gradeTerms().count)") {
            guard !report.isLoaded, !report.examValue.isEmpty, let live = model.account else { return }
            loadingExam = true
            await live.loadReport(examValue: report.examValue)
            loadingExam = false
            // Refreshes load only the newest term; an older exam needs its term's other exams for the
            // comparison and the trend.
            if let term = model.dataSource.gradeTerms().first(where: { $0.exams.contains { $0.value == report.examValue } }) {
                await live.loadReports(examValues: term.exams.map(\.value))
            }
        }
        .navigationTitle(PocketTab.grades.title)
        .sheet(isPresented: $showsExport) {
            GradeExportSheet(terms: model.dataSource.gradeTerms(), initial: report.examValue)
        }
        // Bound to the exam it opened for, so a refresh that changes the exam on screen never
        // redirects the draft; credits are read again once it closes.
        .sheet(item: $creditsExam, onDismiss: { creditsRevision += 1 }) {
            GradeCreditSettingsSheet(examValue: $0.examValue)
        }
        .sheet(isPresented: $showsReminders) {
            NavigationStack {
                NotificationSettingsView()
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) { Button("完成") { showsReminders = false } }
                    }
            }
        }
        .toolbar {
            // Android's grades overflow menu.
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button("學分設定", systemImage: "gearshape") { creditsExam = CreditsExam(examValue: report.examValue) }
                        .disabled(!report.isLoaded)
                        .accessibilityIdentifier("grades-menu-credits")
                    Button("段考更新提醒", systemImage: "bell") { showsReminders = true }
                        .accessibilityIdentifier("grades-menu-reminders")
                    Button("匯出成績", systemImage: "arrow.down.to.line") { showsExport = true }
                        .disabled(source.gradeTerms().isEmpty)
                        .accessibilityIdentifier("grades-menu-export")
                } label: {
                    Label("更多", systemImage: "ellipsis")
                }
                .accessibilityIdentifier("grades-menu")
            }
        }
    }

    /// The shared refresh only reloads the newest exam, so an older selected exam is fetched again too.
    private func reload(_ report: PocketGradeReport) async {
        let revision = model.live?.errorRevision
        defer {
            if !Task.isCancelled {
                let error = model.live?.errorRevision != revision ? model.live?.lastError : nil
                PocketVoiceOver.announce(error ?? "已更新")
            }
        }
        await model.refreshLiveData(force: true)
        guard !report.examValue.isEmpty, report.examValue != model.dataSource.defaultExamValue(),
              let live = model.account else { return }
        loadingExam = true
        // Already-loaded reports are skipped unless forced, and the school does correct old grades.
        await live.loadReport(examValue: report.examValue, force: true)
        loadingExam = false
    }

    /// Android's `AnalysisToolsGroup`, right under 本學期加權平均.
    private func tools(report: PocketGradeReport) -> some View {
        VStack(spacing: 2) {
            NavigationLink(value: PocketRoute.simulator(exam: report.examValue)) {
                AnalysisToolRow(title: "成績模擬器", symbol: "plus.forwardslash.minus", index: 0)
            }
            .buttonStyle(.plain)
            .pocketHover(radius: PocketMetrics.innerRadius)
            .accessibilityIdentifier("grades-simulator")
            NavigationLink(value: PocketRoute.comparison(exam: report.examValue)) {
                AnalysisToolRow(title: "兩次段考對比", symbol: "arrow.left.arrow.right", index: 1)
            }
            .buttonStyle(.plain)
            .pocketHover(radius: PocketMetrics.innerRadius)
            .accessibilityIdentifier("grades-comparison")
        }
    }

    private func actions(report: PocketGradeReport) -> some View {
        Group {
            let layout = typeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(spacing: PocketMetrics.cardSpacing))
                : AnyLayout(HStackLayout(spacing: PocketMetrics.cardSpacing))
            layout {
                ShareLink(item: PocketGrades.shared.shareText(examValue: report.examValue)) {
                    actionLabel("分享摘要", "square.and.arrow.up")
                }
                .accessibilityIdentifier("grades-share")
                Button { showsExport = true } label: {
                    actionLabel("匯出成績", "tablecells")
                }
                .accessibilityIdentifier("grades-export")
            }
            .buttonStyle(.plain)
        }
    }

    private func actionLabel(_ title: String, _ symbol: String) -> some View {
        Label(title, systemImage: symbol)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PocketColor.primary)
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
            .contentShape(.rect)
    }

    /// Android's merged semester and exam picker with 上一次／下一次段考 beside it.
    /// The listed exam a link names, by its full key or, for a bare exam code, the newest term with it.
    private func knownExam(_ key: String) -> String? {
        let values = model.dataSource.gradeTerms().flatMap { $0.exams.map(\.value) }
        return values.first { $0 == key } ?? values.first { $0.split(separator: "|").last.map(String.init) == key }
    }

    private func examPicker(report: PocketGradeReport, terms: [PocketGradeTerm]) -> some View {
        let adjacent = PocketGradeInsights.shared.adjacent(examValue: report.examValue)
        let menu = Menu {
            ForEach(terms, id: \.value) { term in
                Section(term.text) {
                    ForEach(term.exams, id: \.value) { exam in
                        Button {
                            examValue = exam.value
                        } label: {
                            if exam.value == report.examValue {
                                Label(exam.text, systemImage: "checkmark")
                            } else {
                                Text(exam.text)
                            }
                        }
                    }
                }
            }
        } label: {
            HStack(spacing: 10) {
                Text("\(report.termTitle) · \(report.examTitle)")
                    .font(PocketFont.cardTitle)
                    .foregroundStyle(PocketColor.onSurface)
                    .lineLimit(2)
                    .minimumScaleFactor(0.85)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(PocketColor.primary)
            }
            .padding(.horizontal, 18)
            .frame(minHeight: 52)
            .contentShape(.capsule)
            .pocketGlass(in: .capsule, interactive: true)
        }
        .accessibilityLabel("選擇學期與考試")
        .accessibilityValue("\(report.termTitle) \(report.examTitle)")
        .accessibilityIdentifier("exam-picker")
        let steps = HStack(spacing: 8) {
            step("上一次段考", "chevron.left", adjacent.previous, id: "exam-previous")
            step("下一次段考", "chevron.right", adjacent.next, id: "exam-next")
        }
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { menu; steps }
            VStack(alignment: .leading, spacing: 8) { menu; steps }
        }
    }

    private func step(_ title: String, _ symbol: String, _ target: PocketExamRef?, id: String) -> some View {
        Button(title, systemImage: symbol) { examValue = target?.examValue }
            .labelStyle(.iconOnly)
            .font(.body.weight(.semibold))
            .foregroundStyle(target == nil ? PocketColor.onSurfaceVariant.opacity(0.4) : PocketColor.primary)
            .frame(width: 52, height: 52)
            .contentShape(.circle)
            .pocketGlass(in: .circle, interactive: true)
            .disabled(target == nil)
            .accessibilityValue(target?.label ?? "")
            .accessibilityIdentifier(id)
    }

    /// Android's 各科成績 list with 篩選 and 排序 menus.
    private func subjectList(_ report: PocketGradeReport) -> some View {
        let items = PocketGradeInsights.shared.subjects(examValue: report.examValue)
        let visible = sort.apply(items.filter(filter.includes))
        let flunks = items.filter(\.isFailing).count
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("各科成績")
                        .font(PocketFont.cardTitle)
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    if flunks > 0, filter != .failing {
                        Text("\(flunks) 科未及格")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                Spacer(minLength: 8)
                Menu {
                    Picker("篩選", selection: $filter) {
                        ForEach(GradeSubjectFilter.allCases) { option in
                            Text("\(option.label) \(items.filter(option.includes).count)").tag(option)
                        }
                    }
                } label: {
                    Label("篩選", systemImage: "line.3.horizontal.decrease")
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                .accessibilityIdentifier("grades-filter")
                Menu {
                    Picker("排序", selection: $sort) {
                        ForEach(GradeSubjectSort.allCases) { option in
                            Text(option.label).tag(option)
                        }
                    }
                } label: {
                    Label("排序", systemImage: "arrow.up.arrow.down")
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                .accessibilityIdentifier("grades-sort")
            }
            .font(.subheadline.weight(.semibold))
            .padding(.horizontal, 4)
            if filter != .all || sort != .school {
                Text([filter != .all ? "\(filter.label) \(visible.count) 科" : nil, sort != .school ? sort.label : nil]
                    .compactMap { $0 }.joined(separator: " · "))
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .padding(.horizontal, 4)
            }
            if visible.isEmpty {
                Text(filter == .failing ? "沒有未及格科目" : filter == .belowAverage ? "沒有低於班均的科目" : "尚無科目成績")
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .padding(.vertical, 16)
                    .padding(.horizontal, 4)
            } else {
                PocketCard(padding: 8) {
                    VStack(spacing: 0) {
                        ForEach(Array(visible.enumerated()), id: \.element.order) { index, item in
                            if index > 0 { PocketRowDivider().padding(.leading, 12) }
                            if report.subjects.indices.contains(Int(item.order)) {
                                let subject = report.subjects[Int(item.order)]
                                NavigationLink(value: PocketRoute.subject(exam: report.examValue, name: subject.name)) {
                                    SubjectGradeRow(subject: subject, context: sort.context(item))
                                }
                                .buttonStyle(.plain)
                                .pocketHover(radius: PocketMetrics.innerRadius)
                                .accessibilityIdentifier("subject-\(index)")
                                .accessibilityRotorEntry(id: item.order, in: subjectRotor)
                            }
                        }
                    }
                }
                .animation(.snappy, value: visible.map(\.order))
            }
            Text("資料更新於 \(report.updatedAtText)")
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .padding(.horizontal, 4)
                .padding(.top, 4)
        }
        .onChange(of: filter) {
            PocketVoiceOver.results(visible.count, unit: "科")
        }
        .accessibilityRotor("低於班平均") {
            ForEach(GradeSubjectRotor.belowAverage.items(in: visible), id: \.order) { item in
                AccessibilityRotorEntry(Text(item.name), id: item.order, in: subjectRotor)
            }
        }
        .accessibilityRotor("進步科目") {
            ForEach(GradeSubjectRotor.improved.items(in: visible), id: \.order) { item in
                AccessibilityRotorEntry(Text(item.name), id: item.order, in: subjectRotor)
            }
        }
    }
}

enum GradeSubjectRotor {
    case belowAverage, improved

    func items(in subjects: [PocketGradeSubjectItem]) -> [PocketGradeSubjectItem] {
        switch self {
        case .belowAverage: subjects.filter(\.isBelowAverage)
        case .improved: subjects.filter { $0.hasPreviousDelta && $0.previousDelta > 0 }
        }
    }
}

enum GradeSubjectFilter: String, CaseIterable, Identifiable {
    case all, failing, belowAverage
    var id: String { rawValue }
    var label: String {
        switch self {
        case .all: "全部"
        case .failing: "未及格"
        case .belowAverage: "低於班均"
        }
    }
    func includes(_ item: PocketGradeSubjectItem) -> Bool {
        switch self {
        case .all: true
        case .failing: item.isFailing
        case .belowAverage: item.isBelowAverage
        }
    }
}

enum GradeSubjectSort: String, CaseIterable, Identifiable {
    case school, scoreDescending, scoreAscending, diffDescending, diffAscending, deltaDescending
    var id: String { rawValue }
    var label: String {
        switch self {
        case .school: "預設"
        case .scoreDescending: "分數高到低"
        case .scoreAscending: "分數低到高"
        case .diffDescending: "高於班均多到少"
        case .diffAscending: "低於班均多到少"
        case .deltaDescending: "較上次進步最多"
        }
    }

    /// Subjects without the sorted value keep school order after the others, as on Android.
    func apply(_ items: [PocketGradeSubjectItem]) -> [PocketGradeSubjectItem] {
        func ordered(_ has: (PocketGradeSubjectItem) -> Bool, _ value: (PocketGradeSubjectItem) -> Double, descending: Bool) -> [PocketGradeSubjectItem] {
            items.filter(has).sorted { descending ? value($0) > value($1) : value($0) < value($1) } + items.filter { !has($0) }
        }
        switch self {
        case .school: return items
        case .scoreDescending: return ordered(\.hasScore, \.score, descending: true)
        case .scoreAscending: return ordered(\.hasScore, \.score, descending: false)
        case .diffDescending: return ordered({ $0.hasScore && $0.hasClassAverage }, \.diff, descending: true)
        case .diffAscending: return ordered({ $0.hasScore && $0.hasClassAverage }, \.diff, descending: false)
        case .deltaDescending: return ordered(\.hasPreviousDelta, \.previousDelta, descending: true)
        }
    }

    func context(_ item: PocketGradeSubjectItem) -> String {
        switch self {
        case .diffAscending, .diffDescending: item.diffText
        case .deltaDescending: item.previousDeltaText
        default: ""
        }
    }
}

struct GradeLoadingCards: View {
    var body: some View {
        PocketColumns {
            VStack(alignment: .leading, spacing: 10) {
                Text("加權平均").font(.subheadline.weight(.semibold))
                Text("88.8").font(PocketFont.display(56, relativeTo: .largeTitle))
                Text("總分 666").font(.subheadline)
                Text("班級排名 · 類組排名").font(.body.weight(.semibold)).padding(.top, 12)
            }
            .padding(24)
            .frame(maxWidth: .infinity, alignment: .leading)
            .foregroundStyle(PocketColor.onPrimaryContainer)
            .background { GradeHeroBackground() }
            .pocketPlaceholder("正在載入成績摘要")
        } trailing: {
            PocketCard {
                VStack(alignment: .leading, spacing: 16) {
                    Text("各科成績").font(PocketFont.cardTitle)
                    ForEach(0..<3, id: \.self) { _ in
                        HStack {
                            Text("科目名稱")
                            Spacer()
                            Text("88.8").monospacedDigit()
                        }
                    }
                }
            }
            .pocketPlaceholder("正在載入各科成績")
        }
    }
}

private struct GradeSummaryCard: View {
    let report: PocketGradeReport

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
                Text("加權平均")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    Text(report.averageText)
                        .font(PocketFont.display(56, relativeTo: .largeTitle))
                        .foregroundStyle(PocketColor.onPrimaryContainer)
                        .minimumScaleFactor(0.6)
                        .lineLimit(1)
                        .accessibilityLabel("加權平均 \(report.averageText) 分")
                    if report.deltaSign != 0 {
                        let up = report.deltaSign > 0
                        HStack(spacing: 3) {
                            Image(systemName: up ? "arrow.up" : "arrow.down")
                                .imageScale(.small)
                            Text(report.deltaText.trimmingCharacters(in: CharacterSet(charactersIn: "+-")))
                        }
                        .font(.subheadline.weight(.bold))
                        .monospacedDigit()
                        .foregroundStyle(up ? PocketColor.positive : PocketColor.negative)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(PocketColor.background.opacity(0.7), in: .capsule)
                        .accessibilityLabel("較上次\(up ? "進步" : "退步") \(report.deltaText)")
                    }
                }
                .padding(.top, 2)
                Text("總分 \(report.totalText)")
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))

                HStack(spacing: 10) {
                    rank("班級排名", report.classRankText, report.classTopText)
                    rank("類組排名", report.categoryRankText, report.categoryTopText)
                }
                .padding(.top, 20)
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { GradeHeroBackground() }
    }

    private func rank(_ title: String, _ value: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
            Text(value)
                .font(PocketFont.display(28, relativeTo: .title))
                .monospacedDigit()
                .foregroundStyle(PocketColor.onPrimaryContainer)
            Text(detail)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PocketColor.background.opacity(0.55), in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

/// Android's hero cards fade a soft accent across the tonal container; shared by the grade
/// summary and the simulator result. Local until the shared theme gains a hero surface.
struct GradeHeroBackground: View {
    var body: some View {
        let shape = RoundedRectangle(cornerRadius: PocketMetrics.cardRadius, style: .continuous)
        shape
            .fill(PocketColor.primaryContainer)
            .overlay {
                shape.fill(.linearGradient(
                    colors: [PocketColor.tertiaryContainer.opacity(0.75), .clear],
                    startPoint: .topTrailing,
                    endPoint: .center
                ))
            }
            .accessibilityHidden(true)
    }
}

/// Android's 「本學期加權平均」 (`TrendOverviewCard`): the term's weighted averages up to this exam
/// as a small line, each exam's value and class rank below; the whole card opens 歷次走勢圖.
private struct TrendOverviewCard: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    let examValue: String
    @State private var revision = 0
    @State private var loaded = false
    @State private var width: CGFloat = 0
    @ScaledMetric private var columnWidth: CGFloat = 94

    var body: some View {
        let _ = revision
        let overview = PocketSubjectTrendState.companion.overview(examKey: examValue)
        let points = overview.drawable
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text("本學期加權平均").font(.headline)
                Spacer(minLength: 8)
                HStack(spacing: 2) {
                    Text("歷次走勢")
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                }
                .font(.subheadline.weight(.semibold))
                .accessibilityHidden(true)
            }
            // As Android: only the line needs two averages; every published exam lists its values.
            if !loaded, overview.isLoading {
                VStack(alignment: .leading, spacing: 8) {
                    RoundedRectangle(cornerRadius: 12).fill(PocketColor.onTertiaryContainer.opacity(0.08)).frame(height: 72)
                    Text("第一次段考    第二次段考    期末考").font(.footnote)
                }
                .pocketPlaceholder("正在載入歷次趨勢")
            } else if !overview.points.isEmpty {
                if points.count >= 2 {
                    line(points)
                        .frame(height: 76)
                        .accessibilityElement()
                        .accessibilityLabel("本學期加權平均折線圖：" + overview.description_)
                }
                values(overview.points, stacked: typeSize.isAccessibilitySize || width < CGFloat(overview.points.count) * columnWidth)
            } else {
                Text("需至少 2 次段考的加權平均").font(.subheadline)
            }
        }
        .foregroundStyle(PocketColor.onTertiaryContainer)
        .padding(PocketMetrics.cardPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PocketColor.tertiaryContainer, in: UnevenRoundedRectangle(
            topLeadingRadius: 28, bottomLeadingRadius: 28, bottomTrailingRadius: 12, topTrailingRadius: 28, style: .continuous
        ))
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .accessibilityElement(children: .combine)
        .accessibilityChartDescriptor(WeightedAverageChartDescriptor(points: points, summary: overview.description_))
        .accessibilityHint("開啟歷次走勢圖")
        .task(id: examValue) {
            loaded = false
            await model.account?.loadReports(examValues: overview.examKeys)
            guard !Task.isCancelled else { return }
            loaded = true
            revision += 1
        }
    }

    private func line(_ points: [PocketTrendOverviewPoint]) -> some View {
        let values = points.compactMap { $0.average?.doubleValue }
        let low = (values.min() ?? 0) - 2
        let high = (values.max() ?? 100) + 2
        return Chart(Array(points.enumerated()), id: \.offset) { index, point in
            if let average = point.average?.doubleValue {
                LineMark(x: .value("考試", index), y: .value("平均", average))
                    .foregroundStyle(PocketColor.tertiary)
                    .lineStyle(StrokeStyle(lineWidth: 3, lineCap: .round))
                PointMark(x: .value("考試", index), y: .value("平均", average))
                    .foregroundStyle(PocketColor.tertiary)
                    .symbolSize(index == points.count - 1 ? 90 : 36)
            }
        }
        .chartXScale(domain: -0.3...(Double(points.count) - 0.7))
        .chartYScale(domain: low...high)
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
    }

    @ViewBuilder private func values(_ points: [PocketTrendOverviewPoint], stacked: Bool) -> some View {
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(alignment: .top, spacing: 8))
        layout {
            ForEach(Array(points.enumerated()), id: \.offset) { index, point in
                let latest = index == points.count - 1
                let rank = point.classRank.map { "班排 \($0)" }
                if stacked {
                    HStack {
                        Text(point.examName).font(.footnote)
                        Spacer(minLength: 8)
                        Text(point.averageText).font(.subheadline.weight(latest ? .bold : .medium)).monospacedDigit()
                        if let rank { Text(rank).font(.caption) }
                    }
                } else {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(point.examName).font(.caption).lineLimit(1)
                            .accessibilityShowsLargeContentViewer {
                                Text(point.examName).font(.title2)
                            }
                        Text(point.averageText).font(.subheadline.weight(latest ? .bold : .medium)).monospacedDigit()
                        if let rank { Text(rank).font(.caption2) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }
}

struct WeightedAverageChartDescriptor: AXChartDescriptorRepresentable {
    let points: [PocketTrendOverviewPoint]
    let summary: String

    func makeChartDescriptor() -> AXChartDescriptor {
        let entries = points.compactMap { point -> (String, Double, String)? in
            point.average.map { (point.examName, $0.doubleValue, point.averageText) }
        }
        let values = entries.map { $0.1 }
        let x = AXCategoricalDataAxisDescriptor(title: "考試", categoryOrder: entries.map { $0.0 })
        let y = AXNumericDataAxisDescriptor(title: "加權平均", range: ((values.min() ?? 0) - 2)...((values.max() ?? 100) + 2), gridlinePositions: []) {
            "\($0.formatted(.number.precision(.fractionLength(0...2)))) 分"
        }
        let data = entries.map { AXDataPoint(x: $0.0, y: $0.1, label: $0.2) }
        let series = AXDataSeriesDescriptor(name: "加權平均", isContinuous: true, dataPoints: data)
        return AXChartDescriptor(title: "本學期加權平均", summary: summary, xAxis: x, yAxis: y, additionalAxes: [], series: [series])
    }

    func updateChartDescriptor(_ descriptor: AXChartDescriptor) {
        let current = makeChartDescriptor()
        descriptor.summary = current.summary
        descriptor.xAxis = current.xAxis
        descriptor.yAxis = current.yAxis
        descriptor.series = current.series
    }
}

private struct GradeExportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let terms: [PocketGradeTerm]
    @State private var selection: Set<String>
    @State private var file: URL?
    @State private var working = false
    @State private var message: String?

    init(terms: [PocketGradeTerm], initial: String) {
        self.terms = terms
        _selection = State(initialValue: initial.isEmpty ? [] : [initial])
    }

    var body: some View {
        NavigationStack {
            List {
                // Status first, so it is visible at the medium detent however many terms there are.
                Section {
                    if let message {
                        Text(message)
                            .font(.footnote)
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .accessibilityIdentifier("export-message")
                    }
                    if let file {
                        ShareLink(item: file) {
                            Label("分享 CSV 檔", systemImage: "square.and.arrow.up")
                        }
                        .accessibilityIdentifier("export-share")
                    }
                }
                ForEach(terms, id: \.value) { term in
                    Section {
                        ForEach(term.exams, id: \.value) { exam in
                            let isOn = selection.contains(exam.value)
                            Button {
                                if isOn { selection.remove(exam.value) } else { selection.insert(exam.value) }
                                file = nil
                            } label: {
                                HStack {
                                    Text(exam.text).foregroundStyle(PocketColor.onSurface)
                                    Spacer()
                                    Image(systemName: isOn ? "checkmark.circle.fill" : "circle")
                                        .foregroundStyle(isOn ? PocketColor.primary : PocketColor.onSurfaceVariant)
                                        .accessibilityHidden(true)
                                }
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(isOn ? .isSelected : [])
                            .accessibilityIdentifier("export-\(exam.value)")
                        }
                    } header: {
                        HStack {
                            Text(term.text)
                            Spacer()
                            let keys = Set(term.exams.map(\.value))
                            Button(keys.isSubset(of: selection) ? "取消全選" : "全選") {
                                if keys.isSubset(of: selection) { selection.subtract(keys) } else { selection.formUnion(keys) }
                                file = nil
                            }
                            .font(.footnote.weight(.semibold))
                            .textCase(nil)
                        }
                    }
                }
            }
            .navigationTitle("選擇要匯出的考試")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if working {
                        ProgressView()
                    } else {
                        Button("匯出") { Task { await export() } }
                            .disabled(selection.isEmpty || file != nil)
                            .accessibilityIdentifier("export-confirm")
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        // The CSV holds grades; it only lives while it can be shared.
        .onDisappear { removeFile() }
    }

    private func removeFile() {
        if let file { try? FileManager.default.removeItem(at: file) }
        file = nil
    }

    private func export() async {
        working = true
        defer { working = false }
        let keys = terms.flatMap { $0.exams.map(\.value) }.filter(selection.contains)
        if let live = model.account { await live.loadReports(examValues: keys) }
        let missing = PocketGradeExport.shared.missing(examValues: keys)
        guard missing.count < keys.count else {
            message = "所選考試的成績尚未載入，請稍後再試。"
            return
        }
        let format = DateFormatter()
        format.dateFormat = "yyyyMMdd_HHmmss"
        removeFile()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("成績_\(format.string(from: .now)).csv")
        do {
            try Data(PocketGradeExport.shared.csv(examValues: keys).utf8).write(to: url, options: [.atomic, .completeFileProtection])
            file = url
            message = missing.isEmpty ? "已匯出 \(keys.count) 次考試。" : "已匯出 \(keys.count - missing.count) 次考試，\(missing.count) 次尚未載入。"
        } catch {
            message = "無法建立匯出檔案，請再試一次。"
        }
    }
}

/// One card with 表現亮點 and 值得留意 groups, each row led by a colour rule bar (Android's
/// insight cards); a single full-width card reads better on iPhone than two cramped halves.
private struct InsightCard: View {
    let strengths: [PocketSubjectInsight]
    let weaknesses: [PocketSubjectInsight]

    var body: some View {
        PocketCard(padding: 18) {
            VStack(alignment: .leading, spacing: 14) {
                if !strengths.isEmpty {
                    group("表現亮點", "sparkles", PocketColor.positive, strengths, verb: "高於")
                }
                if !strengths.isEmpty, !weaknesses.isEmpty { PocketRowDivider() }
                if !weaknesses.isEmpty {
                    group("值得留意", "exclamationmark.triangle", PocketColor.warning, weaknesses, verb: "低於")
                }
            }
        }
        .accessibilityIdentifier("grade-insights")
    }

    private func group(_ title: String, _ symbol: String, _ tone: Color, _ items: [PocketSubjectInsight], verb: String) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(title, systemImage: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(tone)
                .accessibilityAddTraits(.isHeader)
            ForEach(items, id: \.name) { item in
                HStack(alignment: .center, spacing: 12) {
                    Capsule()
                        .fill(tone)
                        .frame(width: 4)
                        .frame(minHeight: 32)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.name)
                            .font(PocketFont.cardTitle)
                            .foregroundStyle(PocketColor.onSurface)
                        if !item.detail.isEmpty {
                            Text(item.detail)
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                    Spacer(minLength: 4)
                    Text(item.percentText)
                        .font(.headline)
                        .monospacedDigit()
                        .foregroundStyle(tone)
                }
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(item.name)\(item.detail.isEmpty ? "" : "，\(item.detail)")，\(verb)班平均 \(item.percentText.trimmingCharacters(in: CharacterSet(charactersIn: "+-"))) 分")
            }
        }
    }
}

/// Android's `AnalysisToolRow`: a segmented secondary-container row.
private struct AnalysisToolRow: View {
    let title: String
    let symbol: String
    let index: Int

    var body: some View {
        let shape = UnevenRoundedRectangle(
            cornerRadii: index == 0
                ? .init(topLeading: 20, bottomLeading: 4, bottomTrailing: 4, topTrailing: 20)
                : .init(topLeading: 4, bottomLeading: 20, bottomTrailing: 20, topTrailing: 4),
            style: .continuous
        )
        HStack(spacing: 12) {
            Image(systemName: symbol).font(.body).frame(width: 24).accessibilityHidden(true)
            Text(title).font(.subheadline.weight(.semibold))
            Spacer(minLength: 8)
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).accessibilityHidden(true)
        }
        .foregroundStyle(PocketColor.onSecondaryContainer)
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
        .background(PocketColor.secondaryContainer, in: shape)
        .contentShape(shape)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

private struct SubjectGradeRow: View {
    let subject: PocketSubjectGrade
    var context = ""

    private var tone: Color {
        if subject.isFlunk { return PocketColor.negative }
        return subject.diffSign >= 0 ? PocketColor.positive : PocketColor.warning
    }

    var body: some View {
        VStack(spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text(subject.name)
                    .font(.body.weight(.medium))
                    .foregroundStyle(PocketColor.onSurface)
                if subject.isFlunk {
                    PocketChip(text: "不及格", foreground: PocketColor.negative, background: PocketColor.negative.opacity(0.12))
                }
                Spacer()
                Text(subject.diffText)
                    .font(.footnote.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(tone)
                Text(subject.scoreText)
                    .font(PocketFont.display(24, relativeTo: .title2))
                    .monospacedDigit()
                    .foregroundStyle(subject.isFlunk ? PocketColor.negative : PocketColor.onSurface)
                    .frame(minWidth: 40, alignment: .trailing)
            }
            if subject.fraction >= 0 {
            GeometryReader { proxy in
                ZStack(alignment: .leading) {
                    Capsule().fill(PocketColor.surfaceHigh)
                    Capsule()
                        .fill(subject.isFlunk ? PocketColor.negative : PocketColor.primary)
                        .frame(width: max(6, proxy.size.width * subject.fraction))
                    RoundedRectangle(cornerRadius: 1)
                        .fill(PocketColor.onSurface)
                        .frame(width: 2, height: 12)
                        .offset(x: proxy.size.width * subject.averageFraction - 1)
                }
                .frame(height: 6)
                .frame(maxHeight: .infinity)
            }
            .frame(height: 12)
            }
            HStack {
                Text("班平均 \(subject.classAverageText)")
                Spacer()
                if !context.isEmpty {
                    Text(context).fontWeight(.semibold).foregroundStyle(PocketColor.onSurface)
                    Spacer()
                }
                Text("班排 \(subject.classRankText)")
            }
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(PocketColor.onSurfaceVariant)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
        .contentShape(.rect)
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("查看班級統計與走勢")
        .accessibilityLabel("\(subject.name) \(subject.fraction >= 0 ? "\(subject.scoreText) 分" : subject.scoreText)，班平均 \(subject.classAverageText)，班排 \(subject.classRankText)\(subject.isFlunk ? "，不及格" : "")\(context.isEmpty ? "" : "，\(context)")")
    }
}

private struct AnalysisCard: View {
    let analysis: PocketAnalysis

    var body: some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                Label("成績分析", systemImage: "text.magnifyingglass")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                Text(analysis.summary)
                    .font(.body)
                    .foregroundStyle(PocketColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                if !analysis.changes.isEmpty {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) { chips }
                        VStack(alignment: .leading, spacing: 8) { chips }
                    }
                }
                if !analysis.improved.isEmpty || !analysis.declined.isEmpty {
                    PocketRowDivider()
                    ForEach(analysis.improved + analysis.declined, id: \.name) { item in
                        let up = !item.percentText.hasPrefix("-")
                        HStack(alignment: .firstTextBaseline) {
                            Image(systemName: up ? "arrow.up.right" : "arrow.down.right")
                                .font(.footnote.weight(.bold))
                                .foregroundStyle(up ? PocketColor.positive : PocketColor.negative)
                                .accessibilityHidden(true)
                            Text(item.name).font(.subheadline.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                            Text(item.detail).font(.footnote).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                            Spacer(minLength: 4)
                            Text(item.percentText)
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(up ? PocketColor.positive : PocketColor.negative)
                        }
                        .accessibilityElement(children: .combine)
                    }
                }
            }
        }
        .accessibilityIdentifier("grade-analysis")
    }

    @ViewBuilder private var chips: some View {
        ForEach(analysis.changes, id: \.self) { change in
            PocketChip(text: change, foreground: PocketColor.onPrimaryContainer, background: PocketColor.primaryContainer)
        }
    }
}

private struct CreditsExam: Identifiable {
    let examValue: String
    var id: String { examValue }
}
