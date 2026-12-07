import Charts
import PocketShared
import SwiftUI

// MARK: - Subject detail

struct SubjectDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    let examValue: String
    let name: String

    private var termValue: String? {
        model.dataSource.gradeTerms().first { $0.exams.contains { $0.value == examValue } }?.value
    }

    var body: some View {
        ScrollView {
            if let detail = PocketGrades.shared.subjectDetail(examValue: examValue, subjectName: name) {
                VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                    PocketColumns {
                        SubjectScoreCard(detail: detail)
                    } trailing: {
                        if !detail.standards.isEmpty { StandardsCard(detail: detail) }
                        if !detail.distribution.isEmpty { DistributionCard(detail: detail) }
                    }
                    // Android's 看走勢 and 模擬分數 actions.
                    let layout = typeSize.isAccessibilitySize
                        ? AnyLayout(VStackLayout(spacing: PocketMetrics.cardSpacing))
                        : AnyLayout(HStackLayout(spacing: PocketMetrics.cardSpacing))
                    layout {
                        NavigationLink(value: PocketRoute.subjectTrend(subject: name, year: termValue)) {
                            detailAction("看走勢", "chart.line.uptrend.xyaxis")
                        }
                        .accessibilityIdentifier("subject-trend-entry")
                        NavigationLink(value: PocketRoute.simulator(exam: examValue)) {
                            detailAction("模擬分數", "slider.horizontal.3")
                        }
                        .accessibilityIdentifier("subject-simulator-entry")
                    }
                    .buttonStyle(GradePressStyle())
                }
                .pocketPage()
            } else {
                ContentUnavailableView("找不到這個科目", systemImage: "questionmark.circle")
            }
        }
        .background(PocketColor.background.ignoresSafeArea())
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func detailAction(_ title: String, _ symbol: String) -> some View {
        Label(title, systemImage: symbol)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PocketColor.onSecondaryContainer)
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(PocketColor.secondaryContainer, in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
            .contentShape(.rect)
    }
}

private struct SubjectScoreCard: View {
    let detail: PocketSubjectDetail

    var body: some View {
        PocketCard(fill: PocketColor.primaryContainer, padding: 24) {
            VStack(alignment: .leading, spacing: 0) {
                Text(detail.examTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(detail.scoreText)
                        .font(PocketFont.display(56, relativeTo: .largeTitle))
                        .monospacedDigit()
                        .foregroundStyle(detail.isFlunk ? PocketColor.negative : PocketColor.onPrimaryContainer)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
                    if !detail.levelText.isEmpty {
                        PocketChip(text: detail.levelText, foreground: PocketColor.onPrimary, background: PocketColor.primary)
                    }
                    if !detail.statusText.isEmpty {
                        PocketChip(text: detail.statusText, foreground: PocketColor.negative, background: PocketColor.background.opacity(0.7))
                    }
                }
                .padding(.top, 2)
                if !detail.changeText.isEmpty {
                    Text(detail.changeText)
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
                }
                Grid(horizontalSpacing: 10, verticalSpacing: 10) {
                    GridRow {
                        stat("班平均", detail.classAverageText, detail.diffText.isEmpty ? "" : "差距 \(detail.diffText)")
                        stat("標準差", detail.deviationText.isEmpty ? "--" : detail.deviationText, "分數離散程度")
                    }
                    GridRow {
                        stat("班級排名", detail.classRankText, "")
                        stat("年級排名", detail.yearRankText, "")
                    }
                }
                .padding(.top, 20)
            }
        }
        .accessibilityIdentifier("subject-score-card")
    }

    private func stat(_ title: String, _ value: String, _ note: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
            Text(value)
                .font(PocketFont.display(22, relativeTo: .title2))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .foregroundStyle(PocketColor.onPrimaryContainer)
            if !note.isEmpty {
                Text(note)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(PocketColor.background.opacity(0.55), in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

private struct StandardsCard: View {
    let detail: PocketSubjectDetail
    /// Absent or unpublished subjects have no position among the standards.
    private var hasScore: Bool { Double(detail.scoreText) != nil }

    var body: some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 14) {
                Text("五標")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .accessibilityAddTraits(.isHeader)
                GeometryReader { proxy in
                    ZStack(alignment: .leading) {
                        Capsule().fill(PocketColor.surfaceHigh).frame(height: 8)
                        ForEach(detail.standards, id: \.label) { mark in
                            RoundedRectangle(cornerRadius: 1)
                                .fill(PocketColor.outline)
                                .frame(width: 2, height: 14)
                                .offset(x: proxy.size.width * mark.value / 100 - 1)
                        }
                        if hasScore {
                        Circle()
                            .fill(PocketColor.primary)
                            .stroke(PocketColor.surfaceLow, lineWidth: 3)
                            .frame(width: 18, height: 18)
                            .offset(x: min(max(proxy.size.width * detail.score / 100 - 9, 0), proxy.size.width - 18))
                        }
                    }
                    .frame(maxHeight: .infinity)
                }
                .frame(height: 20)
                .accessibilityHidden(true)
                VStack(spacing: 0) {
                    ForEach(Array(detail.standards.enumerated()), id: \.element.label) { index, mark in
                        if index > 0 { PocketRowDivider() }
                        HStack {
                            Text(mark.label).font(.subheadline).foregroundStyle(PocketColor.onSurface)
                            Spacer()
                            if hasScore, detail.score >= mark.value, index == detail.standards.firstIndex(where: { detail.score >= $0.value }) {
                                PocketChip(text: "你在這裡", foreground: PocketColor.onPrimaryContainer, background: PocketColor.primaryContainer)
                            }
                            Text(mark.valueText)
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(PocketColor.onSurface)
                                .frame(minWidth: 44, alignment: .trailing)
                        }
                        .frame(minHeight: 40)
                        .accessibilityElement(children: .combine)
                    }
                }
            }
        }
    }
}

private struct DistributionCard: View {
    let detail: PocketSubjectDetail

    var body: some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 14) {
                Text("班級分數分布")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .accessibilityAddTraits(.isHeader)
                Chart(detail.distribution, id: \.label) { bar in
                    BarMark(x: .value("級距", bar.label), y: .value("人數", bar.count), width: .ratio(0.62))
                        .cornerRadius(6)
                        .foregroundStyle(bar.isMine ? PocketColor.primary : PocketColor.primaryContainer)
                        .annotation(position: .top, spacing: 4) {
                            Text("\(bar.count)")
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(bar.isMine ? PocketColor.primary : PocketColor.onSurfaceVariant)
                        }
                }
                .chartYAxis(.hidden)
                .chartXAxis {
                    AxisMarks { _ in
                        AxisValueLabel().font(.caption2).foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                .frame(height: 150)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                .accessibilityLabel("班級分數分布：" + detail.distribution.map { "\($0.label) 分 \($0.count) 人" }.joined(separator: "，"))
                if !detail.distributionSummary.isEmpty {
                    Text(detail.distributionSummary)
                        .font(.footnote)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
        }
    }
}

// MARK: - Simulator

struct GradeSimulatorView: View {
    @Environment(AppModel.self) private var model
    let examValue: String

    var body: some View {
        if let simulator = PocketGrades.shared.simulator(examValue: examValue) {
            let report = model.dataSource.grades(examValue: examValue)
            GradeSimulatorContent(
                simulator: simulator, examValue: examValue,
                subjects: report.subjects, originalTotal: report.totalText
            )
        } else {
            ContentUnavailableView("成績尚未載入", systemImage: "chart.bar", description: Text("載入這次考試的成績後才能試算。"))
                .navigationTitle("成績模擬器")
                .navigationBarTitleDisplayMode(.inline)
        }
    }
}

private struct GradeSimulatorContent: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var simulator: PocketSimulator
    @State private var revision = 0
    @State private var showingCredits = false
    /// Android's 自由試算／目標反推／自訂採計.
    @State private var mode = 0
    @State private var locked: Set<String> = []
    @State private var targetText = ""
    @State private var notice: String?
    @State private var resetUndo: ResetUndo?
    let examValue: String
    let subjects: [PocketSubjectGrade]
    let originalTotal: String

    private struct ResetUndo {
        let rows: [PocketSimulatorRow]
        let locked: Set<String>
    }

    init(simulator: PocketSimulator, examValue: String, subjects: [PocketSubjectGrade], originalTotal: String) {
        _simulator = State(initialValue: simulator)
        self.examValue = examValue
        self.subjects = subjects
        self.originalTotal = originalTotal
    }

    private func edit(_ change: (PocketSimulator) -> Void) {
        resetUndo = nil
        change(simulator)
        revision += 1
    }

    private func resetScores(_ rows: [PocketSimulatorRow]) {
        let snapshot = ResetUndo(rows: rows, locked: locked)
        edit { simulator in
            for row in rows where row.canSimulate {
                simulator.clearScore(name: row.name)
                simulator.setIncluded(name: row.name, isIncluded: true)
            }
        }
        locked = []
        resetUndo = snapshot
        PocketVoiceOver.announce("已恢復所有科目")
    }

    private func undoReset(_ snapshot: ResetUndo) {
        edit { simulator in
            for row in snapshot.rows where row.canSimulate {
                if row.isAdjusted { simulator.setScore(name: row.name, value: row.score) }
                simulator.setIncluded(name: row.name, isIncluded: row.isIncluded)
            }
        }
        locked = snapshot.locked
    }

    var body: some View {
        let _ = revision
        let state = simulator.state()
        ScrollView {
            VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                Picker("模式", selection: $mode) {
                    Text("自由試算").tag(0)
                    Text("目標反推").tag(1)
                    Text("自訂採計").tag(2)
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("simulator-mode")
                if mode == 1 { targetCard(state) }
                if mode == 2 { groupCard(state) }
                PocketColumns {
                    creditCheck(state)
                } trailing: {
                    PocketSectionHeader(title: "調整各科分數") {
                        Text("共 \(state.totalCredits) 學分")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    PocketCard(padding: 8) {
                        VStack(spacing: 0) {
                            ForEach(Array(state.rows.enumerated()), id: \.element.name) { index, row in
                                if index > 0 { PocketRowDivider().padding(.leading, 12) }
                                SimulatorRow(
                                    row: row, index: index, edit: edit,
                                    classAverage: subjects.first { $0.name == row.name }.map { $0.averageFraction * 100 } ?? 0,
                                    isLocked: mode == 1 ? locked.contains(row.name) : nil
                                ) {
                                    resetUndo = nil
                                    if locked.contains(row.name) { locked.remove(row.name) } else { locked.insert(row.name) }
                                }
                            }
                        }
                    }
                }
            }
            .pocketPage()
        }
        .background(PocketColor.background.ignoresSafeArea())
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 4) {
                if let resetUndo {
                    HStack {
                        Text("已恢復所有科目")
                        Spacer()
                        Button("復原") { undoReset(resetUndo) }
                            .fontWeight(.semibold)
                            .frame(minHeight: 44)
                            .accessibilityIdentifier("simulator-undo-reset")
                    }
                    .font(.subheadline)
                    .padding(.horizontal, 16)
                    .background(PocketColor.surfaceHigh, in: .rect(cornerRadius: PocketMetrics.innerRadius))
                    .padding(.horizontal, 16)
                }
                pinned(state)
            }
        }
        .sensoryFeedback(.selection, trigger: mode)
        .alert(notice ?? "", isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) {
            Button("好", role: .cancel) {}
        }
        .navigationTitle("成績模擬器")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("重設") { resetScores(state.rows) }
                    .disabled(locked.isEmpty && !state.rows.contains { $0.canSimulate && ($0.isAdjusted || !$0.isIncluded) })
                    .accessibilityIdentifier("simulator-reset")
            }
        }
        .sheet(isPresented: $showingCredits) {
            CreditsSheet(simulator: simulator, revision: $revision, examValue: examValue)
        }
        .task(id: examValue) {
            // Credits the student confirmed for this exam and account earlier.
            // `account` is nil in the demo: it never reads or writes the stored account's credits.
            guard let live = model.account, let json = await live.simulatorCredits(examValue: examValue) else { return }
            if simulator.restoreCredits(json: json) { revision += 1 }
        }
    }

    /// Android pins the simulated average while the subject list scrolls.
    private func pinned(_ state: PocketSimulation) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("原始平均").font(.caption)
                    Text(state.officialAverageText).font(.subheadline.weight(.semibold)).monospacedDigit()
                    Text("總分 \(originalTotal)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .accessibilityLabel("原始總分 \(originalTotal)")
                }
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 2) {
                    Text("模擬平均").font(.caption)
                    Text(state.averageText).font(.title3.weight(.bold)).monospacedDigit()
                        .contentTransition(.numericText())
                        .animation(reduceMotion ? nil : .easeOut(duration: 0.15), value: state.averageText)
                        .accessibilityIdentifier("simulator-average")
                    Text("總分 \(state.totalText)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .accessibilityLabel("模擬總分 \(state.totalText)")
                }
            }
            HStack(alignment: .firstTextBaseline) {
                Text("非官方試算")
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                if state.deltaSign != 0 {
                    Spacer(minLength: 4)
                    Text(state.deltaText)
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .fixedSize()
                        .foregroundStyle(state.deltaSign > 0 ? PocketColor.positive : PocketColor.negative)
                        .accessibilityLabel("與原始成績相差 \(state.deltaText)")
                }
            }
        }
        .foregroundStyle(PocketColor.onSurface)
        .padding(.horizontal, 18)
        .padding(.vertical, 8)
        .frame(minHeight: 52)
        .frame(maxWidth: .infinity, alignment: .leading)
        .pocketGlass(in: .rect(cornerRadius: 24), interactive: false)
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("simulator-pinned")
    }

    private func targetCard(_ state: PocketSimulation) -> some View {
        PocketCard {
            HStack(spacing: 10) {
                TextField("目標平均", text: $targetText)
                    .keyboardType(.decimalPad)
                    .textFieldStyle(.roundedBorder)
                    .accessibilityIdentifier("simulator-target")
                Button("反推") {
                    guard let target = Double(targetText) else { return }
                    var result: Int32 = 0
                    edit { result = $0.applyTarget(targetAverage: target, locked: Array(locked)) }
                    if result == 1 { notice = "未鎖定科目全滿分仍無法達標" }
                    if result == 2 { notice = "沒有可調整的科目，請先解除鎖定" }
                }
                .buttonStyle(.borderedProminent)
                .disabled(Double(targetText) == nil)
                .accessibilityIdentifier("simulator-reverse")
            }
        }
    }

    private func groupCard(_ state: PocketSimulation) -> some View {
        let simulatable = state.rows.filter(\.canSimulate)
        return PocketCard {
            VStack(alignment: .leading, spacing: 10) {
                Text("已採計 \(simulatable.filter(\.isIncluded).count)/\(simulatable.count)")
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
                HStack(spacing: 8) {
                    Button("全科採計") { edit { s in simulatable.forEach { s.setIncluded(name: $0.name, isIncluded: true) } } }
                    Button("國英數") {
                        edit { s in simulatable.forEach { row in s.setIncluded(name: row.name, isIncluded: SimulatorCredits.shared.isCoreSubject(name: row.name)) } }
                    }
                }
                .buttonStyle(.bordered)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityIdentifier("simulator-groups")
    }

    private func creditCheck(_ state: PocketSimulation) -> some View {
        let ok = state.check == .matches
        return PocketCard {
            VStack(alignment: .leading, spacing: 10) {
                Label(state.checkTitle, systemImage: ok ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(ok ? PocketColor.positive : PocketColor.warning)
                Text(state.checkDetail)
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                Button {
                    showingCredits = true
                } label: {
                    Label("調整學分", systemImage: "number")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(PocketColor.surfaceHigh, in: .rect(cornerRadius: 14, style: .continuous))
                }
                .overlay(alignment: .topTrailing) {
                    if state.creditsPending {
                        Circle().fill(PocketColor.negative).frame(width: 10, height: 10).padding(8)
                            .accessibilityIdentifier("simulator-credits-pending")
                    }
                }
                .accessibilityIdentifier("simulator-credits")
                .accessibilityValue(state.creditsPending ? "學分尚未儲存" : "")
            }
        }
    }
}

private struct SimulatorRow: View {
    let row: PocketSimulatorRow
    let index: Int
    let edit: ((PocketSimulator) -> Void) -> Void
    let classAverage: Double
    /// Non-nil in 目標反推, where a locked score stays as it is.
    var isLocked: Bool?
    var toggleLock: () -> Void = {}
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var entering = false
    @State private var entry = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            // At accessibility sizes the name gets its own line; beside the chip and score it
            // would break after every character.
            if typeSize.isAccessibilitySize {
                Text(row.name)
                    .font(.body.weight(.medium))
                    .foregroundStyle(PocketColor.onSurface)
            }
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                if !typeSize.isAccessibilitySize {
                    Text(row.name)
                        .font(.body.weight(.medium))
                        .foregroundStyle(PocketColor.onSurface)
                }
                PocketChip(text: "\(row.credits) 學分")
                if let isLocked, row.canSimulate {
                    Button(isLocked ? "解除鎖定\(row.name)分數" : "鎖定\(row.name)分數",
                           systemImage: isLocked ? "lock.fill" : "lock.open", action: toggleLock)
                        .labelStyle(.iconOnly)
                        .foregroundStyle(isLocked ? PocketColor.primary : PocketColor.onSurfaceVariant)
                        .frame(minWidth: 44, minHeight: 44)
                        .accessibilityIdentifier("simulator-lock-\(index)")
                }
                Spacer(minLength: 4)
                if row.isAdjusted {
                    Text(row.officialScoreText)
                        .font(.footnote)
                        .monospacedDigit()
                        .strikethrough()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .accessibilityLabel("原始 \(row.officialScoreText) 分")
                }
                Button {
                    entry = row.scoreText
                    entering = true
                } label: {
                    Text(row.scoreText)
                        .font(PocketFont.display(22, relativeTo: .title2))
                        .monospacedDigit()
                        .lineLimit(1)
                        .fixedSize()
                        .foregroundStyle(row.isAdjusted ? PocketColor.primary : PocketColor.onSurface)
                }
                .buttonStyle(.plain)
                .disabled(!row.canSimulate)
                .accessibilityLabel("目前分數 \(row.scoreText)，點擊輸入分數")
                .accessibilityIdentifier("simulator-score-\(index)")
            }
            if row.canSimulate {
                HStack(spacing: 12) {
                    Slider(
                        value: Binding(get: { row.score }, set: { value in edit { $0.setScore(name: row.name, value: value) } }),
                        in: 0...100, step: 1
                    )
                    .disabled(!row.isIncluded)
                    .accessibilityLabel("\(row.name)模擬分數")
                    .accessibilityValue("\(row.scoreText) 分")
                    .accessibilityIdentifier("simulator-slider-\(index)")
                    Toggle("計入平均", isOn: Binding(
                        get: { row.isIncluded },
                        set: { value in edit { $0.setIncluded(name: row.name, isIncluded: value) } }
                    ))
                    .labelsHidden()
                    .accessibilityLabel("\(row.name)計入平均")
                    .accessibilityIdentifier("simulator-include-\(index)")
                }
                if row.isIncluded, row.score < 59.95 || row.score < classAverage - 0.5 || row.isAdjusted {
                    let layout = typeSize.isAccessibilitySize
                        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                        : AnyLayout(HStackLayout(spacing: 8))
                    layout {
                        if row.score < 59.95 {
                            Button("補至 60") { edit { $0.setScore(name: row.name, value: 60) } }
                                .accessibilityIdentifier("simulator-pass-\(index)")
                        }
                        if row.score < classAverage - 0.5 {
                            let rounded = Int(classAverage.rounded())
                            Button("拉至班均 \(rounded)") { edit { $0.setScore(name: row.name, value: Double(rounded)) } }
                                .accessibilityIdentifier("simulator-class-average-\(index)")
                        }
                        if row.isAdjusted {
                            Button("還原 \(row.officialScoreText)") { edit { $0.clearScore(name: row.name) } }
                        }
                    }
                    .font(.footnote)
                    .buttonStyle(.bordered)
                }
            } else {
                Text("沒有可用分數，不列入模擬。")
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .opacity(row.isIncluded || !row.canSimulate ? 1 : 0.55)
        .alert("輸入 \(row.name) 分數", isPresented: $entering) {
            TextField("分數", text: $entry).keyboardType(.decimalPad)
            Button("套用") { if let value = Double(entry) { edit { $0.setScore(name: row.name, value: value) } } }
            if row.isAdjusted { Button("還原") { edit { $0.clearScore(name: row.name) } } }
            Button("取消", role: .cancel) {}
        } message: {
            Text("原始 \(row.officialScoreText) 分")
        }
        .sensoryFeedback(.selection, trigger: row.isIncluded)
    }
}

/// Android's 學分設定 in the grades menu: this exam's simulator credits, without opening the simulator.
struct GradeCreditSettingsSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var simulator: PocketSimulator?
    @State private var missing = false
    @State private var readError: String?
    @State private var attempt = 0
    @State private var revision = 0
    let examValue: String

    var body: some View {
        if let simulator {
            CreditsSheet(simulator: simulator, revision: $revision, examValue: examValue)
        } else {
            NavigationStack {
                Group {
                    if let readError {
                        // Android keeps the editor closed when stored credits can't be read.
                        ContentUnavailableView {
                            Label("無法讀取學分設定", systemImage: "exclamationmark.triangle")
                        } description: {
                            Text(readError)
                        } actions: {
                            Button("重試") {
                                self.readError = nil
                                attempt += 1
                            }
                            .accessibilityIdentifier("credits-retry")
                        }
                    } else if missing {
                        ContentUnavailableView("成績尚未載入", systemImage: "number",
                                               description: Text("載入這次考試的成績後才能設定學分。"))
                    } else {
                        ProgressView()
                    }
                }
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("關閉") { dismiss() } } }
            }
            .task(id: attempt) {
                guard let made = PocketGrades.shared.simulator(examValue: examValue) else { missing = true; return }
                // Credits the student confirmed for this exam earlier, as the simulator restores them.
                if let live = model.account {
                    do {
                        if let json = try await live.storedSimulatorCredits(examValue: examValue) {
                            _ = made.restoreCredits(json: json)
                        }
                    } catch {
                        readError = PocketError(error).message
                        return
                    }
                }
                simulator = made
            }
        }
    }
}

private struct CreditsSheet: View {
    @Environment(\.dismiss) private var dismiss
    let simulator: PocketSimulator
    @Binding var revision: Int
    let examValue: String
    @Environment(AppModel.self) private var model
    @State private var inferring: Task<Void, Never>?
    @State private var saving = false
    @State private var saveMessage: String?

    /// Stores the credits for this exam and account; only a stored set counts as confirmed.
    private func saveCredits(_ live: LiveDataController) {
        guard let json = simulator.creditsJson() else { return }
        saving = true
        Task {
            do {
                try await live.saveSimulatorCredits(examValue: examValue, json: json)
                // Only the snapshot written counts as saved; edits made meanwhile stay pending.
                simulator.markCreditsSaved(json: json)
                saveMessage = nil
            } catch {
                saveMessage = "學分未能儲存：\(PocketError(error).message)"
            }
            saving = false
            revision += 1
        }
    }

    /// The search can take a while on a long report card, so it runs off the main actor; only
    /// applying the finished result touches the simulator, and a cancelled search is dropped.
    private func startInference() {
        let search = CreditSearch(simulator: simulator)
        inferring = Task {
            let result = await Task.detached(priority: .userInitiated) { search.run() }.value
            guard !Task.isCancelled else { return }
            simulator.applyInference(result: result.value)
            revision += 1
            inferring = nil
        }
    }

    private func cancelInference() {
        inferring?.cancel()
        inferring = nil
    }

    var body: some View {
        let _ = revision
        let state = simulator.state()
        NavigationStack {
            Form {
                Section {
                    LabeledContent("學分來源") {
                        HStack(spacing: 6) {
                            if state.creditsPending {
                                Circle().fill(PocketColor.negative).frame(width: 8, height: 8).accessibilityHidden(true)
                            }
                            Text(state.creditSourceText)
                        }
                    }
                    .accessibilityIdentifier("credits-source")
                    if let live = model.account, live.session != nil {
                        Button(saving ? "儲存中…" : "儲存學分", systemImage: "square.and.arrow.down") { saveCredits(live) }
                            .disabled(!state.creditsPending || saving)
                            .accessibilityIdentifier("credits-save")
                    }
                    if let saveMessage {
                        Text(saveMessage).font(.footnote).foregroundStyle(PocketColor.negative)
                    }
                }
                Section {
                    Label(state.checkTitle, systemImage: state.check == .matches ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                        .foregroundStyle(state.check == .matches ? PocketColor.positive : PocketColor.warning)
                        .accessibilityIdentifier("credits-status")
                } footer: {
                    Text("每科 1 到 4 學分。")
                }
                Section("各科學分") {
                    ForEach(Array(state.rows.enumerated()), id: \.element.name) { index, row in
                        Stepper(value: Binding(
                            get: { Int(row.credits) },
                            set: { value in
                                // A manual edit supersedes a search still running for the old credits.
                                cancelInference()
                                simulator.setCredits(name: row.name, value: Int32(value))
                                revision += 1
                            }
                        ), in: 1...4) {
                            ViewThatFits(in: .horizontal) {
                                HStack {
                                    Text(row.name).lineLimit(1)
                                    Spacer()
                                    Text("\(row.credits)").monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(row.name)
                                    Text("\(row.credits) 學分").monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                            }
                        }
                        .accessibilityValue("\(row.credits) 學分")
                        .accessibilityIdentifier("credit-stepper-\(index)")
                    }
                }
                Section {
                    if inferring != nil {
                        HStack(spacing: 12) {
                            ProgressView()
                            Text("正在推算學分…").foregroundStyle(PocketColor.onSurfaceVariant)
                            Spacer()
                            Button("取消") { cancelInference() }
                                .accessibilityIdentifier("credits-infer-cancel")
                        }
                        .accessibilityElement(children: .contain)
                        .accessibilityIdentifier("credits-inferring")
                    } else {
                        Button("依校方總分推算學分", systemImage: "wand.and.stars") { startInference() }
                            .accessibilityIdentifier("credits-infer")
                    }
                    if !state.inferenceText.isEmpty {
                        Text(state.inferenceText).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    ForEach(state.candidates, id: \.index) { candidate in
                        Button {
                            simulator.applyCandidate(index: candidate.index)
                            revision += 1
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("共 \(candidate.totalCredits) 學分").font(.subheadline.weight(.semibold))
                                Text(candidate.summary).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                            }
                        }
                        .accessibilityIdentifier("credits-candidate-\(candidate.index)")
                    }
                } header: {
                    Text("自動推算")
                } footer: {
                    Text("推算結果只代表在 1 到 4 學分範圍內能重現成績單總分，不是校方公布的學分。")
                }
            }
            .scrollContentBackground(.hidden)
            .background(PocketColor.background.ignoresSafeArea())
            .navigationTitle("學分")
            .navigationBarTitleDisplayMode(.inline)
            .onDisappear { cancelInference() }
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }.accessibilityIdentifier("credits-done")
                }
            }
        }
    }
}

/// Carries the simulator to the search thread. `computeInference` reads only the immutable report,
/// so the editable state is never touched off the main actor.
private struct CreditSearch: @unchecked Sendable {
    let simulator: PocketSimulator

    struct Result: @unchecked Sendable { let value: PocketCreditInference }

    func run() -> Result { Result(value: simulator.computeInference()) }
}

// MARK: Subject trend
