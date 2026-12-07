import PocketShared
import SwiftUI

/// Android #285's 分析 cards: 各科相對表現, 突出指標 and 單科提分試算.
struct GradeInsightCards: View {
    let insight: PocketGradeInsight
    let examValue: String
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: PocketMetrics.cardSpacing) {
            if !insight.strengths.isEmpty { strengths }
            impacts
            if !insight.difficulty.isEmpty { difficulty }
        }
    }

    private var strengths: some View {
        let peak = max(insight.strengths.map { abs($0.value) }.max() ?? 1, 0.01)
        return PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                Text("各科相對表現")
                    .font(PocketFont.cardTitle)
                    .foregroundStyle(PocketColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
                Text(insight.strengthNote)
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                ForEach(insight.strengths, id: \.name) { bar in
                    strengthRow(bar, peak: peak)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("\(bar.name) \(bar.valueText)")
                }
            }
        }
        .accessibilityIdentifier("grade-strengths")
    }

    @ViewBuilder
    private func strengthRow(_ bar: PocketStrengthBar, peak: Double) -> some View {
        let name = Text(bar.name)
            .font(.subheadline.weight(.medium))
            .foregroundStyle(PocketColor.onSurface)
        // At accessibility sizes the name gets its own line so the bar and the score keep their width.
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                name.fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 10) { strengthBar(bar, peak: peak); strengthValue(bar) }
            }
        } else {
            HStack(spacing: 10) {
                name
                    .frame(width: 72, alignment: .leading)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                strengthBar(bar, peak: peak)
                strengthValue(bar)
            }
        }
    }

    private func strengthBar(_ bar: PocketStrengthBar, peak: Double) -> some View {
        let up = bar.value >= 0
        return GeometryReader { proxy in
            let half = proxy.size.width / 2
            let width = max(3, half * abs(bar.value) / peak)
            ZStack(alignment: .leading) {
                Capsule().fill(PocketColor.surfaceHigh).frame(height: 8)
                Rectangle().fill(PocketColor.onSurfaceVariant.opacity(0.4)).frame(width: 1, height: 14).offset(x: half)
                Capsule()
                    .fill(up ? PocketColor.positive : PocketColor.negative)
                    .frame(width: width, height: 8)
                    .offset(x: up ? half : half - width)
            }
            .frame(maxHeight: .infinity)
        }
        .frame(height: 16)
    }

    private func strengthValue(_ bar: PocketStrengthBar) -> some View {
        Text(bar.valueText)
            .font(.subheadline.weight(.semibold))
            .monospacedDigit()
            .foregroundStyle(bar.value >= 0 ? PocketColor.positive : PocketColor.negative)
            .fixedSize()
            .frame(minWidth: 48, alignment: .trailing)
    }

    private var difficulty: some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                Text("突出指標")
                    .font(PocketFont.cardTitle)
                    .foregroundStyle(PocketColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { tiles }
                    VStack(spacing: 10) { tiles }
                }
            }
        }
        .accessibilityIdentifier("grade-difficulty")
    }

    @ViewBuilder private var tiles: some View {
        ForEach(insight.difficulty, id: \.label) { item in
            VStack(alignment: .leading, spacing: 2) {
                Text(item.label).font(.caption).foregroundStyle(PocketColor.onSurfaceVariant)
                Text(item.subject).font(.headline).foregroundStyle(PocketColor.onSurface).lineLimit(1)
                Text(item.valueText).font(.footnote).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
            .accessibilityElement(children: .combine)
        }
    }

    private var impacts: some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("單科提分試算")
                        .font(PocketFont.cardTitle)
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    NavigationLink("確認學分", value: PocketRoute.simulator(exam: examValue))
                        .font(.subheadline.weight(.semibold))
                }
                if insight.impacts.isEmpty {
                    Text(insight.impactEmptyText)
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                } else {
                    ForEach(Array(insight.impacts.enumerated()), id: \.offset) { index, item in
                        if index > 0 { PocketRowDivider() }
                        HStack(alignment: .center, spacing: 12) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("\(item.name) · \(item.creditText)")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(PocketColor.onSurface)
                                Text(item.targetText)
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                            }
                            Spacer(minLength: 8)
                            VStack(alignment: .trailing, spacing: 2) {
                                Text("達標後加權平均").font(.caption).foregroundStyle(PocketColor.onSurfaceVariant)
                                Text("\(item.projectedText)  \(item.gainText)")
                                    .font(.subheadline.weight(.semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(PocketColor.positive)
                            }
                        }
                        .accessibilityElement(children: .combine)
                    }
                }
            }
        }
        .accessibilityIdentifier("grade-impacts")
    }
}

/// Android's 兩次段考對比.
struct ExamComparisonView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let targetExam: String
    @State private var base: String?
    @State private var target: String?
    @State private var sort = 0
    @State private var onlyCommon = true
    @State private var picking: Bool?
    @State private var retry = 0
    @State private var failed = false

    var body: some View {
        // Reports loaded by the task below bump the data revision, which redraws the comparison.
        let _ = model.dataSource
        let targetValue = target ?? targetExam
        // The base follows the exam the comparison opened on, not later target changes.
        let baseValue = base ?? PocketGradeInsights.shared.defaultBase(targetExam: targetExam)
        let comparison = baseValue.flatMap { PocketGradeInsights.shared.comparison(baseExam: $0, targetExam: targetValue) }
        ScrollView {
            VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                if let baseValue, let comparison {
                    PocketColumns {
                        header(comparison)
                    } trailing: {
                        subjects(comparison)
                    }
                } else if baseValue == nil {
                    ContentUnavailableView("需要兩次考試", systemImage: "arrow.left.arrow.right", description: Text("至少要有兩次考試成績才能對比。"))
                } else if failed {
                    PocketPendingView(isLoading: false, title: "段考對比尚未載入", message: model.live?.lastError) {
                        failed = false
                        retry += 1
                    }
                } else {
                    GradeLoadingCards()
                }
            }
            .pocketPage()
        }
        .background(PocketColor.background.ignoresSafeArea())
        .navigationTitle("兩次段考對比")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: "\(baseValue ?? "")#\(targetValue)#\(retry)#\(model.account != nil)") {
            guard let baseValue, comparison == nil else { return }
            guard let live = model.account else { failed = true; return }
            failed = false
            await live.loadReports(examValues: [baseValue, targetValue].compactMap { $0 })
            guard !Task.isCancelled else { return }
            failed = PocketGradeInsights.shared.comparison(baseExam: baseValue, targetExam: targetValue) == nil
        }
        .sheet(item: Binding(get: { picking.map(PickTarget.init) }, set: { picking = $0?.isTarget })) { pick in
            ExamPickSheet(
                title: pick.isTarget ? "對照考試" : "基準考試",
                terms: model.dataSource.gradeTerms(),
                selected: pick.isTarget ? targetValue : baseValue,
                unavailable: pick.isTarget ? baseValue : targetValue
            ) { value in
                if pick.isTarget { target = value } else { base = value }
                picking = nil
            }
            .presentationDetents([.medium, .large])
        }
        .sensoryFeedback(.selection, trigger: sort)
        .sensoryFeedback(.selection, trigger: onlyCommon)
        .sensoryFeedback(.selection, trigger: baseValue)
        .sensoryFeedback(.selection, trigger: targetValue)
    }

    private struct PickTarget: Identifiable {
        let isTarget: Bool
        var id: Bool { isTarget }
    }

    private func header(_ comparison: PocketExamComparison) -> some View {
        PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("加權平均").font(PocketFont.cardTitle).foregroundStyle(PocketColor.onSurface).accessibilityAddTraits(.isHeader)
                    if !comparison.averageDeltaText.isEmpty {
                        Text(comparison.averageDeltaText)
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(tone(Int(comparison.averageDeltaSign)))
                    }
                    Spacer()
                    Button("對調兩次段考", systemImage: "arrow.left.arrow.right") {
                        let oldBase = comparison.base.examValue
                        base = comparison.target.examValue
                        target = oldBase
                    }
                    .labelStyle(.iconOnly)
                    .frame(minWidth: 44, minHeight: 44)
                    .accessibilityIdentifier("comparison-swap")
                }
                if typeSize.isAccessibilitySize {
                    VStack(spacing: 8) { slots(comparison) }
                } else {
                    HStack(spacing: 8) { slots(comparison) }
                }
                if !comparison.ranks.isEmpty {
                    HStack(alignment: .top, spacing: 24) {
                        ForEach(comparison.ranks, id: \.deltaText) { rank in
                            VStack(alignment: .leading, spacing: 2) {
                                if !rank.line.isEmpty {
                                    Text(rank.line).font(.subheadline.weight(.semibold)).monospacedDigit()
                                }
                                Text(rank.deltaText).font(.footnote).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                    .foregroundStyle(PocketColor.onSurface)
                }
            }
        }
    }

    @ViewBuilder private func slots(_ comparison: PocketExamComparison) -> some View {
        slot("基準", comparison.base.label, comparison.baseAverageText, PocketColor.tertiaryContainer, PocketColor.onTertiaryContainer, id: "comparison-base") { picking = false }
        slot("對照", comparison.target.label, comparison.targetAverageText, PocketColor.primaryContainer, PocketColor.onPrimaryContainer, id: "comparison-target") { picking = true }
    }

    private func slot(_ caption: String, _ label: String, _ score: String, _ fill: Color, _ ink: Color, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(caption).font(.caption.weight(.semibold))
                    Spacer()
                    Image(systemName: "chevron.down").font(.caption.weight(.semibold))
                }
                Text(label).font(.subheadline).lineLimit(typeSize.isAccessibilitySize ? nil : 2).multilineTextAlignment(.leading)
                Text(score).font(PocketFont.display(28, relativeTo: .title)).monospacedDigit()
                    .contentTransition(.numericText())
                    .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: score)
            }
            .foregroundStyle(ink)
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .background(fill, in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
        }
        .buttonStyle(GradePressStyle())
        .accessibilityLabel("\(caption) \(label)，加權平均 \(score)")
        .accessibilityIdentifier(id)
    }

    private func subjects(_ comparison: PocketExamComparison) -> some View {
        let sorts = ["預設", "進步最多", "退步最多", "相對實力進步"]
        let rows: [PocketComparisonSubject] = {
            let items = onlyCommon ? comparison.subjects.filter {
                !$0.scoreLine.hasPrefix("僅基準有此科") && !$0.scoreLine.hasPrefix("僅對照有此科")
            } : comparison.subjects
            switch sort {
            case 1: return items.filter(\.hasDelta).sorted { $0.delta > $1.delta } + items.filter { !$0.hasDelta }
            case 2: return items.filter(\.hasDelta).sorted { $0.delta < $1.delta } + items.filter { !$0.hasDelta }
            case 3: return items.filter(\.hasZDelta).sorted { $0.zDelta > $1.zDelta } + items.filter { !$0.hasZDelta }
            default: return items
            }
        }()
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("科目明細").font(PocketFont.cardTitle).foregroundStyle(PocketColor.onSurface).accessibilityAddTraits(.isHeader)
                Spacer()
                Menu {
                    Picker("排序", selection: $sort) {
                        ForEach(sorts.indices, id: \.self) { Text(sorts[$0]).tag($0) }
                    }
                } label: {
                    Label("排序", systemImage: "arrow.up.arrow.down").font(.subheadline.weight(.semibold))
                }
                .accessibilityIdentifier("comparison-sort")
            }
            .padding(.horizontal, 4)
            Toggle("共同科目", isOn: $onlyCommon)
                .font(.subheadline)
                .padding(.horizontal, 4)
                .accessibilityIdentifier("comparison-only-common")
            if rows.isEmpty {
                Text(onlyCommon ? "沒有共同科目" : "沒有科目資料")
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            } else {
                PocketCard(padding: 8) {
                    VStack(spacing: 0) {
                        ForEach(Array(rows.enumerated()), id: \.element.order) { index, row in
                            if index > 0 { PocketRowDivider().padding(.leading, 12) }
                            VStack(alignment: .leading, spacing: 6) {
                                HStack(alignment: .firstTextBaseline) {
                                    Text(row.name).font(.body.weight(.semibold)).foregroundStyle(PocketColor.onSurface)
                                    Spacer()
                                    Text(row.deltaText)
                                        .font(.subheadline.weight(.semibold))
                                        .monospacedDigit()
                                        .foregroundStyle(tone(row.delta > 0.05 ? 1 : row.delta < -0.05 ? -1 : 0))
                                }
                                Text(row.scoreLine).font(.subheadline).monospacedDigit().foregroundStyle(PocketColor.onSurface)
                                ForEach(row.metrics, id: \.label) { metric in
                                    HStack {
                                        Text(metric.label)
                                        Spacer()
                                        Text(metric.value).monospacedDigit()
                                    }
                                    .font(.footnote)
                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                            }
                            .padding(12)
                            .accessibilityElement(children: .combine)
                        }
                    }
                }
                .animation(.snappy, value: sort)
                .accessibilityIdentifier("comparison-subjects")
            }
        }
    }

    private func tone(_ sign: Int) -> Color {
        sign > 0 ? PocketColor.positive : sign < 0 ? PocketColor.negative : PocketColor.onSurfaceVariant
    }
}

private struct ExamPickSheet: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    let terms: [PocketGradeTerm]
    let selected: String?
    let unavailable: String?
    let choose: (String) -> Void

    var body: some View {
        NavigationStack {
            List {
                ForEach(terms, id: \.value) { term in
                    Section(term.text) {
                        ForEach(term.exams, id: \.value) { exam in
                            Button {
                                choose(exam.value)
                            } label: {
                                HStack {
                                    Text(exam.text).foregroundStyle(PocketColor.onSurface)
                                    Spacer()
                                    if exam.value == selected { Image(systemName: "checkmark").foregroundStyle(PocketColor.primary) }
                                }
                            }
                            .disabled(exam.value == unavailable)
                            .accessibilityAddTraits(exam.value == selected ? .isSelected : [])
                        }
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } } }
        }
    }
}
