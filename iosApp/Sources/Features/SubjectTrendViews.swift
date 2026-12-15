import Charts
import Accessibility
import PocketShared
import SwiftUI

/// Android's subject colours (`SubjectTrendLineChart`); -1 is the theme's primary, -2 the class average.
enum TrendPalette {
    private static let hex: [UInt32] = [
        0x36618E, 0x00897B, 0xE65100, 0x8E24AA, 0x2E7D32, 0xC2185B,
        0x5C6BC0, 0x795548, 0x0097A7, 0xD84315, 0x558B2F, 0x455A64,
    ]

    static func color(_ index: Int32) -> Color {
        if index == -1 { return PocketColor.primary }
        if index < 0 { return PocketColor.onSurfaceVariant }
        let value = hex[Int(index) % hex.count]
        return Color(red: Double((value >> 16) & 0xFF) / 255, green: Double((value >> 8) & 0xFF) / 255, blue: Double(value & 0xFF) / 255)
    }
}

private var trendMetrics: [PocketTrendMetric] {
    [.overallSummary, .rawScore, .classAvgDiff, .zScore, .classPercentile, .yearPercentile]
}

/// Android's 歷次走勢圖 (`SubjectTrendScreen`): metric chips, one chart, the tapped exam's detail,
/// 統計摘要 and the term/subject filters; 匯出圖表 shares the chart with its value table.
struct SubjectTrendView: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(AppModel.self) private var model
    let subject: String?
    let year: String?

    @State private var state = PocketSubjectTrendState()
    @State private var revision = 0
    @State private var opened = false
    @State private var loading = false
    @State private var loadMessage = ""
    @State private var highlighted: String?
    @State private var selection: (series: String, exam: Int32)?
    @State private var pointFeedback = 0
    @State private var showsYears = false
    @State private var showsSubjects = false
    @State private var showsExport = false
    @State private var viewport = Viewport.compact
    @State private var wideChartHeight: CGFloat = 310

    private enum Viewport {
        case compact, medium, wide

        init(width: CGFloat) {
            if width >= 940 { self = .wide }
            else if width >= 640 { self = .medium }
            else { self = .compact }
        }
    }

    private func update(_ change: () -> Void) {
        change()
        revision += 1
    }

    /// As Android, a highlighted subject that left the legend is no longer highlighted.
    private func dropStaleHighlight() {
        if let highlighted, !state.legend().contains(where: { $0.baseName == highlighted }) { self.highlighted = nil }
    }

    var body: some View {
        let _ = revision
        let chart = state.chart()
        let split = viewport == .wide && !typeSize.isAccessibilitySize
        let layout = split
            ? AnyLayout(HStackLayout(alignment: .top, spacing: 16))
            : AnyLayout(VStackLayout(alignment: .leading, spacing: 12))
        ScrollView {
            VStack(spacing: 12) {
                metricChips
                layout {
                    VStack(spacing: 12) {
                        chartSection(chart, height: split ? wideChartHeight : viewport == .compact ? 264 : 310)
                        detail
                    }
                    .frame(maxWidth: .infinity)
                    VStack(spacing: 12) {
                        filters
                        summaries
                    }
                    .frame(width: split ? 304 : nil)
                }
            }
            .pocketPage()
        }
        .onGeometryChange(for: Viewport.self) { Viewport(width: $0.size.width) } action: { viewport = $0 }
        .onGeometryChange(for: CGFloat.self) { min(480, max(310, $0.size.height * 0.52)) } action: { wideChartHeight = $0 }
        .background(PocketColor.background)
        .navigationTitle("歷次走勢圖")
        .navigationBarTitleDisplayMode(.inline)
        .sensoryFeedback(.selection, trigger: pointFeedback)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button("匯出圖表", systemImage: "arrow.down.to.line") { showsExport = true }
                    .disabled(loading || state.selectedYearValues.isEmpty || !state.hasDrawableSeries())
                    .accessibilityIdentifier("trend-export")
            }
        }
        .onAppear {
            guard !opened else { return }
            opened = true
            update { state.open(subjectName: subject, sourceYearValue: year) }
        }
        .task(id: state.examKeys()) {
            loading = true
            await model.account?.loadReports(examValues: state.examKeys())
            guard !Task.isCancelled else { return }
            loading = false
            update {
                state.reportsLoaded()
                loadMessage = state.loadMessage()
            }
        }
        .sheet(isPresented: $showsYears) {
            TrendYearSheet(terms: state.terms(), selection: state.selectedYearValues) { values in
                update { state.setYears(values: values); selection = nil; dropStaleHighlight() }
            }
        }
        .sheet(isPresented: $showsSubjects) {
            TrendSubjectSheet(families: state.families(), selection: state.selectedSubjectKeys) { keys in
                update {
                    for key in state.selectedSubjectKeys.symmetricDifference(keys) { state.toggleSubject(key: key) }
                    selection = nil
                    dropStaleHighlight()
                }
            }
        }
        .sheet(isPresented: $showsExport) {
            TrendExportSheet(export: state.export(), chart: chart)
        }
        .onChange(of: loadMessage) {
            if !loadMessage.isEmpty { PocketVoiceOver.announce(loadMessage) }
        }
    }

    private var metricChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(trendMetrics, id: \.self) { metric in
                    chip(metric.label, selected: state.metric == metric) {
                        update { state.setMetric(next: metric); selection = nil; highlighted = nil }
                    }
                    .accessibilityIdentifier("trend-metric-\(metric.name)")
                }
                if state.metric == .rawScore, state.legend().count == 1 {
                    chip("班級平均", selected: state.showClassAverageOverlay) {
                        update { state.setShowClassAverage(show: !state.showClassAverageOverlay) }
                    }
                    .accessibilityIdentifier("trend-class-average")
                }
            }
        }
        .accessibilityIdentifier("trend-metrics")
    }

    private func chip(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label { Text(title) } icon: { if selected { Image(systemName: "checkmark") } }
                .font(.subheadline.weight(.medium))
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
                .foregroundStyle(selected ? PocketColor.onSecondaryContainer : PocketColor.onSurfaceVariant)
                .background(selected ? PocketColor.secondaryContainer : .clear, in: .rect(cornerRadius: 8))
                .overlay { if !selected { RoundedRectangle(cornerRadius: 8).strokeBorder(PocketColor.outline) } }
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder private func chartSection(_ chart: PocketTrendChart, height: CGFloat) -> some View {
        PocketCard(fill: PocketColor.surface, padding: 16) {
            if loading, !state.hasReports() {
                VStack(alignment: .leading, spacing: 12) {
                    RoundedRectangle(cornerRadius: 12).fill(PocketColor.surfaceLow)
                        .frame(height: height)
                    Text("第一次段考    第二次段考    期末考").font(.footnote)
                }
                .pocketPlaceholder("正在載入歷次趨勢")
            } else if let empty = state.emptyTitle() {
                VStack(spacing: 12) {
                    Image(systemName: "chart.line.uptrend.xyaxis").font(.title).foregroundStyle(PocketColor.onSurfaceVariant)
                    Text(empty).font(.headline).multilineTextAlignment(.center)
                    let picksYears = state.selectedYearValues.isEmpty || state.metric == .overallSummary
                    Button(picksYears ? "選擇學期" : "選擇科目") {
                        if picksYears { showsYears = true } else { showsSubjects = true }
                    }
                    .buttonStyle(.bordered)
                    .accessibilityIdentifier("trend-empty-action")
                }
                .frame(maxWidth: .infinity, minHeight: 160)
                .accessibilityIdentifier("trend-empty")
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    if !loadMessage.isEmpty {
                        Label(loadMessage, systemImage: "exclamationmark.triangle")
                            .font(.footnote).foregroundStyle(PocketColor.negative)
                    }
                    PocketTipView(tip: .trendPoint)
                    GeometryReader { geometry in
                        let axisWidth: CGFloat = 38
                        let axisTopInset: CGFloat = 12
                        let width = max(geometry.size.width - axisWidth, CGFloat(chart.exams.count) * 54)
                        HStack(spacing: 0) {
                            Color.clear.frame(width: axisWidth).accessibilityHidden(true)
                            ScrollView(.horizontal) {
                                TrendLineChart(chart: chart, highlighted: highlighted, selected: selection, fixedYAxis: true) { hit in
                                    if let hit, selection?.exam != hit.exam || selection?.series != hit.series {
                                        pointFeedback += 1
                                        PocketTip.trendPoint.performed()
                                    }
                                    selection = hit
                                }
                                .frame(width: width, height: height - axisTopInset)
                                .padding(.top, axisTopInset)
                            }
                            .scrollBounceBehavior(.basedOnSize)
                            .defaultScrollAnchor(.trailing, for: .initialOffset)
                            .id(ChartViewport(metric: state.metric, examCount: chart.exams.count))
                            .accessibilityIdentifier("trend-chart-viewport")
                        }
                        .overlayPreferenceValue(TrendPlotBounds.self) { anchor in
                            GeometryReader { local in
                                if let anchor {
                                    fixedAxis(chart, plot: local[anchor], width: axisWidth)
                                }
                            }
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                        }
                    }
                    .frame(height: height)
                    if state.metric != .overallSummary { legend }
                }
            }
        }
    }

    private func fixedAxis(_ chart: PocketTrendChart, plot: CGRect, width: CGFloat) -> some View {
        Canvas { context, _ in
            let range = chart.maxValue - chart.minValue
            guard range > 0 else { return }
            for tick in chart.ticks {
                let fraction = (tick.value - chart.minValue) / range
                let y = plot.minY + plot.height * (chart.invertY ? fraction : 1 - fraction)
                context.draw(
                    Text(tick.label).font(.caption2).foregroundStyle(PocketColor.onSurfaceVariant),
                    at: CGPoint(x: width - 6, y: y), anchor: .trailing
                )
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
    }

    private struct ChartViewport: Hashable {
        let metric: PocketTrendMetric
        let examCount: Int
    }

    private var legend: some View {
        TrendLegendFlow(spacing: 8) {
            ForEach(state.legend(), id: \.baseName) { item in
                let isOn = highlighted == item.baseName
                Button {
                    highlighted = isOn ? nil : item.baseName
                } label: {
                    HStack(spacing: 6) {
                        Circle().fill(TrendPalette.color(item.colorIndex)).frame(width: 10, height: 10)
                        Text(item.label).font(.subheadline.weight(isOn ? .semibold : .regular)).foregroundStyle(PocketColor.onSurface)
                            .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    }
                    .padding(.horizontal, 10)
                    .frame(minHeight: 44)
                    .background(isOn ? TrendPalette.color(item.colorIndex).opacity(0.18) : PocketColor.surfaceLow, in: .capsule)
                    .contentShape(.capsule)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("突顯\(item.label)")
                .accessibilityAddTraits(isOn ? .isSelected : [])
                .accessibilityIdentifier("trend-legend-\(item.baseName)")
            }
        }
    }

    @ViewBuilder private var detail: some View {
        if let selection, let detail = state.pointDetail(seriesId: selection.series, examIndex: selection.exam) {
            PocketCard(fill: PocketColor.surfaceHigh, padding: 14) {
                HStack(spacing: 12) {
                    Circle().fill(TrendPalette.color(detail.colorIndex)).frame(width: 12, height: 12)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(detail.title).font(.subheadline.weight(.semibold))
                        if !detail.extras.isEmpty {
                            Text(detail.extras).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                    Spacer(minLength: 8)
                    Text(detail.valueText).font(.title3.weight(.bold)).monospacedDigit()
                        .foregroundStyle(TrendPalette.color(detail.colorIndex))
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("trend-point-detail")
        }
    }

    private var filters: some View {
        PocketCard(padding: 8) {
            VStack(spacing: 0) {
                Button { showsYears = true } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "calendar").foregroundStyle(PocketColor.primary).frame(width: 28)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("學期範圍").font(.body.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                            Text(state.yearSummary()).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                        Spacer(minLength: 8)
                        Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    .padding(12)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("trend-years")
                if state.metric != .overallSummary {
                    let count = state.legend().count
                    Button(count == 0 ? "選擇科目" : "選擇科目（\(count)）", systemImage: "books.vertical") { showsSubjects = true }
                        .buttonStyle(.bordered)
                        .frame(maxWidth: .infinity)
                        .padding(8)
                        .disabled(state.families().isEmpty)
                        .accessibilityIdentifier("trend-subjects")
                }
            }
        }
    }

    @ViewBuilder private var summaries: some View {
        let items = state.summaries()
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("統計摘要").font(.headline).accessibilityAddTraits(.isHeader)
                ForEach(items, id: \.title) { TrendSummaryCard(summary: $0) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityIdentifier("trend-summary")
        }
    }
}

private struct TrendSummaryCard: View {
    let summary: PocketTrendSummary
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        PocketCard(padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text(summary.title).font(.subheadline.weight(.semibold))
                    Spacer(minLength: 8)
                    if let delta = summary.deltaText {
                        Text(delta).font(.footnote.weight(.semibold)).monospacedDigit()
                            .foregroundStyle(summary.deltaSign > 0 ? PocketColor.positive : summary.deltaSign < 0 ? PocketColor.negative : PocketColor.onSurfaceVariant)
                    }
                }
                let columns = typeSize.isAccessibilitySize ? 2 : 4
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), alignment: .leading), count: columns), alignment: .leading, spacing: 8) {
                    stat("最近", summary.latestText)
                    stat("平均", summary.averageText)
                    stat("最佳", summary.bestText)
                    stat("標準差", summary.deviationText)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func stat(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.caption).foregroundStyle(PocketColor.onSurfaceVariant)
            Text(value).font(.subheadline.weight(.semibold)).monospacedDigit()
        }
    }
}

/// One chart for every metric. Lower-is-better metrics are drawn flipped, so up is always better.
private struct TrendPlotBounds: PreferenceKey {
    static var defaultValue: Anchor<CGRect>? { nil }
    static func reduce(value: inout Anchor<CGRect>?, nextValue: () -> Anchor<CGRect>?) {
        value = value ?? nextValue()
    }
}

struct TrendLineChart: View {
    let chart: PocketTrendChart
    var highlighted: String?
    var selected: (series: String, exam: Int32)?
    var fixedYAxis = false
    /// The tapped point, or nil when the tap hits nothing, as Android's `onPointSelected`.
    var onSelect: (((series: String, exam: Int32)?) -> Void)?

    /// A point near the tap and its distance from it.
    struct Candidate { let series: String; let exam: Int32; let distance: CGFloat }

    /// Android's order: a point under the finger, the tapped slanted label, a point within 32pt,
    /// the label band's column, else nothing.
    static func resolve(
        nearest: Candidate?,
        hitRadius: CGFloat,
        labelPoint: (series: String, exam: Int32)?,
        bandPoint: (series: String, exam: Int32)?
    ) -> (series: String, exam: Int32)? {
        if let nearest, nearest.distance <= hitRadius { return (nearest.series, nearest.exam) }
        if let labelPoint { return labelPoint }
        if let nearest, nearest.distance <= 32 { return (nearest.series, nearest.exam) }
        return bandPoint
    }

    static let labelAngle = Angle.degrees(-36)

    /// Android's `examLabelTopLeft`: the label ends near its tick, the first one is centred more.
    static func labelOffset(width: CGFloat, index: Int) -> CGFloat {
        -width * (index == 0 ? 0.55 : 0.85)
    }

    /// Android's `examLabelContains`: the tap turned back into the label's unrotated frame.
    static func labelContains(_ tap: CGPoint, pivot: CGPoint, size: CGSize, index: Int) -> Bool {
        let dx = tap.x - pivot.x, dy = tap.y - pivot.y
        let c = cos(labelAngle.radians), s = sin(labelAngle.radians)
        let x = dx * c + dy * s
        let y = dy * c - dx * s
        let left = labelOffset(width: size.width, index: index)
        return x >= left && x <= left + size.width && y >= 0 && y <= size.height
    }

    @Environment(\.dynamicTypeSize) private var typeSize

    /// The slanted labels' font, capped like the chart's text so drawing and hit-testing agree.
    private var labelFont: UIFont {
        let size = min(typeSize, .xLarge)
        return .preferredFont(forTextStyle: .caption2, compatibleWith: UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(size)))
    }

    private var labelSizes: [CGSize] {
        let font = labelFont
        return chart.exams.map { ($0.examName as NSString).size(withAttributes: [.font: font]) }
    }

    private func plotted(_ value: Double) -> Double {
        chart.invertY ? chart.maxValue + chart.minValue - value : value
    }

    /// The highlight, when it still names one of the lines.
    static func activeHighlight(_ highlighted: String?, in chart: PocketTrendChart) -> String? {
        chart.series.contains { $0.id == highlighted } ? highlighted : nil
    }

    private var active: String? { Self.activeHighlight(highlighted, in: chart) }

    /// The exam column under an x-axis value, rounded and kept within the exams.
    static func examColumn(at x: Double, examCount: Int) -> Int? {
        guard examCount > 0, x.isFinite else { return nil }
        return min(max(Int(x.rounded()), 0), examCount - 1)
    }

    /// As Android's exam-label tap: the highlighted line's point in that exam, else the first line that has one.
    static func point(inExam exam: Int, chart: PocketTrendChart, highlighted: String?) -> (series: String, exam: Int32)? {
        let lines = chart.series.filter { line in line.points.contains { Int($0.examIndex) == exam } }
        let line = lines.first { $0.id == activeHighlight(highlighted, in: chart) } ?? lines.first
        return line.map { ($0.id, Int32(exam)) }
    }

    /// Exams that open a term, as Android's `termStarts`.
    static func termStarts(_ exams: [PocketTrendExam]) -> [Int] {
        exams.indices.filter { $0 == 0 || exams[$0].termLabel != exams[$0 - 1].termLabel }
    }

    /// As Android, a term starts halfway between its first exam and the previous term's last one.
    static func termBoundary(_ index: Int, xs: [CGFloat], width: CGFloat) -> CGFloat {
        index <= 0 ? 0 : index >= xs.count ? width : (xs[index - 1] + xs[index]) / 2
    }

    @ScaledMetric(relativeTo: .caption2) private var labelBand: CGFloat = 46

    private func examXs(_ proxy: ChartProxy) -> [CGFloat] {
        chart.exams.indices.map { proxy.position(forX: $0) ?? 0 }
    }

    /// Android's alternate-term tint and term dividers.
    private func termBands(_ proxy: ChartProxy, _ geometry: GeometryProxy) -> some View {
        let plot = proxy.plotFrame.map { geometry[$0] } ?? .zero
        let xs = examXs(proxy)
        let starts = Self.termStarts(chart.exams)
        return Canvas { context, _ in
            for band in stride(from: 0, to: starts.count, by: 2) {
                let left = Self.termBoundary(starts[band], xs: xs, width: plot.width)
                let right = Self.termBoundary(band + 1 < starts.count ? starts[band + 1] : xs.count, xs: xs, width: plot.width)
                context.fill(Path(CGRect(x: plot.minX + left, y: plot.minY, width: right - left, height: plot.height)),
                             with: .color(PocketColor.onSurfaceVariant.opacity(0.07)))
            }
            for start in starts.dropFirst() {
                let x = plot.minX + Self.termBoundary(start, xs: xs, width: plot.width)
                var line = Path()
                line.move(to: CGPoint(x: x, y: plot.minY))
                line.addLine(to: CGPoint(x: x, y: plot.maxY))
                context.stroke(line, with: .color(PocketColor.outline.opacity(0.5)), lineWidth: 1)
            }
        }
        .accessibilityHidden(true)
    }

    /// Android's term headers above the plot and exam names slanted by 36° under it.
    private func axisLabels(_ proxy: ChartProxy, _ geometry: GeometryProxy) -> some View {
        let plot = proxy.plotFrame.map { geometry[$0] } ?? .zero
        let xs = examXs(proxy)
        let exams = chart.exams
        let starts = Self.termStarts(exams)
        let font = labelFont
        let sizes = labelSizes
        return Canvas { context, size in
            for start in starts {
                let text = context.resolve(Text(exams[start].termLabel).font(.caption2.weight(.semibold)).foregroundStyle(PocketColor.onSurfaceVariant))
                let measured = text.measure(in: size)
                let x = min(max(plot.minX + xs[start] - 10, 4), max(size.width - measured.width - 4, 4))
                context.draw(text, at: CGPoint(x: x, y: plot.minY + 2), anchor: .topLeading)
            }
            for (index, exam) in exams.enumerated() {
                let text = context.resolve(Text(exam.examName).font(Font(font)).foregroundStyle(PocketColor.onSurfaceVariant))
                var label = context
                label.translateBy(x: plot.minX + xs[index], y: plot.maxY + 8)
                label.rotate(by: Self.labelAngle)
                label.draw(text, at: CGPoint(x: Self.labelOffset(width: sizes[index].width, index: index), y: 0), anchor: .topLeading)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func opacity(_ id: String) -> Double { active == nil || active == id ? 1 : 0.2 }

    /// The closest point of any line; on a tie the highlighted line wins, as Android hit-tests.
    private func nearest(to location: CGPoint, in proxy: ChartProxy) -> Candidate? {
        var best: Candidate?
        for line in chart.series.sorted(by: { $1.id == active && $0.id != active }) {
            for point in line.points {
                guard let position = proxy.position(for: (x: Int(point.examIndex), y: plotted(point.value))) else { continue }
                let distance = hypot(position.x - location.x, position.y - location.y)
                if distance <= best?.distance ?? .infinity { best = Candidate(series: line.id, exam: point.examIndex, distance: distance) }
            }
        }
        return best
    }

    /// The drawn dot's radius, as Android's 4.2pt (5.5pt highlighted) plus 2pt when selected.
    private func dotRadius(_ candidate: Candidate) -> CGFloat {
        (candidate.series == active ? 5.5 : 4.2)
            + (selected?.series == candidate.series && selected?.exam == candidate.exam ? 2 : 0)
    }

    var body: some View {
        Chart { marks }
            .chartXScale(domain: -0.4...(Double(max(chart.exams.count, 1)) - 0.4))
            .chartYScale(domain: chart.minValue...chart.maxValue)
            .chartXAxis { xAxis }
            .chartYAxis { yAxis }
            .chartBackground { proxy in
                GeometryReader { geometry in termBands(proxy, geometry) }
            }
            .chartOverlay { proxy in
                GeometryReader { geometry in overlay(proxy, geometry) }
            }
            // As Android's fixed 10sp axis text: larger sizes would overlap the slanted names and squeeze the plot.
            .dynamicTypeSize(...DynamicTypeSize.xLarge)
            .accessibilityLabel(chart.description_)
            .accessibilityChartDescriptor(TrendChartDescriptor(chart: chart))
            .accessibilityIdentifier("trend-chart")
    }

    // The chart is split into small typed builders so the type checker stays fast on slower CI machines.

    @ChartContentBuilder private var marks: some ChartContent {
        referenceMark
        ForEach(Array(chart.classAverageOverlay.enumerated()), id: \.offset) { _, point in
            classAverageMark(point)
        }
        ForEach(chart.series, id: \.id) { line in
            seriesMarks(line)
        }
        if let selected {
            RuleMark(x: .value("考試", Int(selected.exam))).foregroundStyle(PocketColor.outline.opacity(0.6))
        }
    }

    @ChartContentBuilder private var referenceMark: some ChartContent {
        if let reference = chart.referenceValue {
            let y: Double = plotted(reference.doubleValue)
            let label: String = chart.referenceLabel ?? ""
            RuleMark(y: .value("參考", y))
                .foregroundStyle(PocketColor.outline)
                .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                .annotation(position: .top, alignment: .trailing) {
                    Text(label).font(.caption2).foregroundStyle(PocketColor.onSurfaceVariant)
                }
        }
    }

    private func classAverageMark(_ point: PocketTrendChartPoint) -> some ChartContent {
        let x: Int = Int(point.examIndex)
        let y: Double = plotted(point.value)
        return LineMark(x: .value("考試", x), y: .value("班級平均", y), series: .value("線", "class-average"))
            .foregroundStyle(PocketColor.onSurfaceVariant.opacity(0.7))
            .lineStyle(StrokeStyle(lineWidth: 2, dash: [6, 4]))
    }

    @ChartContentBuilder private func seriesMarks(_ line: PocketTrendSeries) -> some ChartContent {
        let tint: Color = TrendPalette.color(line.colorIndex).opacity(opacity(line.id))
        let segments: [Int] = Array(0..<max(line.points.count - 1, 0))
        ForEach(segments, id: \.self) { position in
            segmentMarks(line, position: position, tint: tint)
        }
        ForEach(line.points, id: \.examIndex) { point in
            dotMark(line, point, tint: tint)
        }
    }

    @ChartContentBuilder private func segmentMarks(_ line: PocketTrendSeries, position: Int, tint: Color) -> some ChartContent {
        let dashed: Bool = line.dashedAfter(position: Int32(position))
        let style = StrokeStyle(lineWidth: 3, lineCap: .round, dash: dashed ? [6, 5] : [])
        let ends: [PocketTrendChartPoint] = [line.points[position], line.points[position + 1]]
        let series: String = "\(line.id)#\(position)"
        ForEach(ends, id: \.examIndex) { point in
            lineMark(point, series: series)
                .foregroundStyle(tint)
                .lineStyle(style)
        }
    }

    private func lineMark(_ point: PocketTrendChartPoint, series: String) -> LineMark {
        let x: Int = Int(point.examIndex)
        let y: Double = plotted(point.value)
        return LineMark(x: .value("考試", x), y: .value("數值", y), series: .value("線", series))
    }

    private func dotMark(_ line: PocketTrendSeries, _ point: PocketTrendChartPoint, tint: Color) -> some ChartContent {
        let x: Int = Int(point.examIndex)
        let y: Double = plotted(point.value)
        let isSelected: Bool = selected?.series == line.id && selected?.exam == point.examIndex
        return PointMark(x: .value("考試", x), y: .value("數值", y))
            .foregroundStyle(tint)
            .symbolSize(isSelected ? 110 : 50)
    }

    @AxisContentBuilder private var xAxis: some AxisContent {
        // The slanted names are drawn by `axisLabels`; this only keeps their room under the plot.
        let band: CGFloat = labelBand
        AxisMarks(values: Array(0..<chart.exams.count)) { _ in
            AxisValueLabel { Color.clear.frame(width: 1, height: band) }
        }
    }

    @AxisContentBuilder private var yAxis: some AxisContent {
        let values: [Double] = chart.ticks.map { plotted($0.value) }
        AxisMarks(position: .leading, values: values) { value in
            AxisGridLine().foregroundStyle(PocketColor.outline.opacity(0.4))
            AxisValueLabel {
                if !fixedYAxis, let label = tickLabel(value.as(Double.self)) {
                    Text(label).font(.caption2)
                        .accessibilityShowsLargeContentViewer { Text(label).font(.title2) }
                }
            }
        }
    }

    private func tickLabel(_ raw: Double?) -> String? {
        guard let raw else { return nil }
        return chart.ticks.first { abs(plotted($0.value) - raw) < 0.001 }?.label
    }

    @ViewBuilder private func overlay(_ proxy: ChartProxy, _ geometry: GeometryProxy) -> some View {
        if fixedYAxis, let frame = proxy.plotFrame {
            let plot = geometry[frame]
            Color.clear
                .frame(width: plot.width, height: plot.height)
                .anchorPreference(key: TrendPlotBounds.self, value: .bounds) { $0 }
                .position(x: plot.midX, y: plot.midY)
                .allowsHitTesting(false)
        }
        if let onSelect {
            ZStack {
                axisLabels(proxy, geometry)
                Rectangle().fill(.clear).contentShape(.rect)
                largeExamLabels(proxy, geometry)
            }
                .onTapGesture { location in
                    onSelect(hit(at: location, proxy, geometry))
                }
        } else {
            axisLabels(proxy, geometry)
        }
    }

    private func largeExamLabels(_ proxy: ChartProxy, _ geometry: GeometryProxy) -> some View {
        let plot = proxy.plotFrame.map { geometry[$0] } ?? .zero
        let positions = examXs(proxy)
        return ForEach(chart.exams.indices, id: \.self) { index in
            let exam = chart.exams[index]
            Color.clear
                .frame(width: max(1, plot.width / CGFloat(max(chart.exams.count, 1))), height: labelBand)
                .contentShape(Rectangle())
                .accessibilityShowsLargeContentViewer {
                    VStack {
                        Text(exam.termLabel).font(.headline)
                        Text(exam.examName).font(.title2)
                    }
                }
                .accessibilityHidden(true)
                .position(x: plot.minX + positions[index], y: plot.maxY + labelBand / 2)
        }
    }

    private func hit(at location: CGPoint, _ proxy: ChartProxy, _ geometry: GeometryProxy) -> (series: String, exam: Int32)? {
        guard let frame = proxy.plotFrame else { return nil }
        let plot: CGRect = geometry[frame]
        let local = CGPoint(x: location.x - plot.minX, y: location.y - plot.minY)
        let near: Candidate? = nearest(to: local, in: proxy)
        let radius: CGFloat = near.map(dotRadius) ?? 0
        return Self.resolve(
            nearest: near,
            hitRadius: radius,
            labelPoint: labelPoint(at: location, plot: plot, proxy),
            bandPoint: bandPoint(at: location, plot: plot, proxy)
        )
    }

    /// A slanted name can reach over the next column, so its rotated frame is tried first, as Android's `examLabelContains`.
    private func labelPoint(at location: CGPoint, plot: CGRect, _ proxy: ChartProxy) -> (series: String, exam: Int32)? {
        let xs: [CGFloat] = examXs(proxy)
        let sizes: [CGSize] = labelSizes
        let exam: Int? = chart.exams.indices.last { index in
            let pivot = CGPoint(x: plot.minX + xs[index], y: plot.maxY + 8)
            return Self.labelContains(location, pivot: pivot, size: sizes[index], index: index)
        }
        return exam.flatMap { Self.point(inExam: $0, chart: chart, highlighted: highlighted) }
    }

    /// Below the plot but on no label: the column under the tap, as Android's `examLabelBandIndex`.
    private func bandPoint(at location: CGPoint, plot: CGRect, _ proxy: ChartProxy) -> (series: String, exam: Int32)? {
        guard location.y > plot.maxY, let x = proxy.value(atX: location.x - plot.minX, as: Double.self),
              let exam = Self.examColumn(at: x, examCount: chart.exams.count) else { return nil }
        return Self.point(inExam: exam, chart: chart, highlighted: highlighted)
    }
}

struct TrendChartDescriptor: AXChartDescriptorRepresentable {
    let chart: PocketTrendChart

    func makeChartDescriptor() -> AXChartDescriptor {
        let labels = chart.exams.map { "\($0.termLabel) \($0.examName)" }
        let xAxis = AXCategoricalDataAxisDescriptor(title: "考試", categoryOrder: labels)
        let yAxis = AXNumericDataAxisDescriptor(title: "數值", range: chart.minValue...chart.maxValue, gridlinePositions: []) {
            String(format: "%.1f", $0)
        }
        func data(_ points: [PocketTrendChartPoint]) -> [AXDataPoint] {
            points.compactMap { point in
                let index = Int(point.examIndex)
                guard labels.indices.contains(index) else { return nil }
                return AXDataPoint(x: labels[index], y: point.value, label: point.valueText)
            }
        }
        var series = chart.series.map { line in
            AXDataSeriesDescriptor(name: line.label, isContinuous: true, dataPoints: data(line.points))
        }
        if !chart.classAverageOverlay.isEmpty {
            series.append(AXDataSeriesDescriptor(name: "班級平均", isContinuous: true, dataPoints: data(chart.classAverageOverlay)))
        }
        return AXChartDescriptor(title: "歷次走勢圖", summary: chart.description_, xAxis: xAxis, yAxis: yAxis, additionalAxes: [], series: series)
    }

    func updateChartDescriptor(_ descriptor: AXChartDescriptor) {
        let current = makeChartDescriptor()
        descriptor.summary = current.summary
        descriptor.xAxis = current.xAxis
        descriptor.yAxis = current.yAxis
        descriptor.series = current.series
    }
}

private struct TrendYearSheet: View {
    @Environment(\.dismiss) private var dismiss
    let terms: [PocketChoice]
    @State var selection: Set<String>
    let apply: (Set<String>) -> Void

    var body: some View {
        NavigationStack {
            List(terms, id: \.id) { term in
                Button {
                    if selection.contains(term.id) { selection.remove(term.id) } else { selection.insert(term.id) }
                } label: {
                    HStack {
                        Image(systemName: selection.contains(term.id) ? "checkmark.square.fill" : "square")
                            .foregroundStyle(PocketColor.primary)
                        VStack(alignment: .leading) {
                            Text(term.title).foregroundStyle(PocketColor.onSurface)
                            Text(term.detail).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                }
                .accessibilityAddTraits(selection.contains(term.id) ? .isSelected : [])
                .accessibilityIdentifier("trend-year-\(term.id)")
            }
            .navigationTitle("選擇學期")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .bottomBar) {
                    Button("全選") { selection = Set(terms.map(\.id)) }
                    Button("清除") { selection = [] }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("套用") { apply(selection); dismiss() }.accessibilityIdentifier("trend-years-apply")
                }
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct TrendSubjectSheet: View {
    @Environment(\.dismiss) private var dismiss
    let families: [PocketTrendFamily]
    @State var selection: Set<String>
    let apply: (Set<String>) -> Void
    @State private var expanded: Set<String> = []

    var body: some View {
        NavigationStack {
            List(families, id: \.baseName) { family in
                let chosen = family.memberKeys.filter(selection.contains).count
                VStack(alignment: .leading, spacing: 4) {
                    Button {
                        if chosen == family.memberKeys.count { selection.subtract(family.memberKeys) } else { selection.formUnion(family.memberKeys) }
                    } label: {
                        HStack {
                            Image(systemName: chosen == 0 ? "square" : chosen == family.memberKeys.count ? "checkmark.square.fill" : "minus.square.fill")
                                .foregroundStyle(PocketColor.primary)
                            VStack(alignment: .leading) {
                                Text(family.baseName).foregroundStyle(PocketColor.onSurface)
                                if family.memberKeys.count > 1 {
                                    Text("包含 " + family.memberKeys.joined(separator: "、")).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    .accessibilityAddTraits(chosen > 0 ? .isSelected : [])
                    .accessibilityIdentifier("trend-subject-\(family.baseName)")
                    if family.memberKeys.count > 1 {
                        let open = expanded.contains(family.baseName)
                        Button(open ? "收合細項" : "展開細項") {
                            if open { expanded.remove(family.baseName) } else { expanded.insert(family.baseName) }
                        }
                        .font(.footnote)
                        if open {
                            ForEach(family.memberKeys, id: \.self) { key in
                                Toggle(key, isOn: Binding(get: { selection.contains(key) }, set: { on in
                                    if on { selection.insert(key) } else { selection.remove(key) }
                                }))
                                .padding(.leading, 28)
                            }
                        }
                    }
                }
                .buttonStyle(.borderless)
            }
            .navigationTitle("選擇科目")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .bottomBar) {
                    Button("全選") { selection = Set(families.flatMap(\.memberKeys)) }
                    Button("清除") { selection = [] }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("確認") { apply(selection); dismiss() }.accessibilityIdentifier("trend-subjects-apply")
                }
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Android's 匯出圖表 (`SubjectTrendExport`): a landscape page with the chart and the value table,
/// shared as a PNG image or a one-page PDF.
private struct TrendExportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let export: PocketTrendExport
    let chart: PocketTrendChart
    @State private var pdf = false
    @State private var files: [Bool: URL] = [:]
    @State private var preview: UIImage?
    @State private var failedFormat: Bool?
    @State private var retry = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Picker("格式", selection: $pdf) {
                        Text("PNG 圖片").tag(false)
                        Text("PDF 文件").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("trend-export-format")
                    Text(pdf ? "單頁橫向文件 · 適合縮放檢視與列印" : "單張橫向長圖 · 適合傳訊息與相簿留存")
                        .font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                    if failedFormat == pdf {
                        PocketPendingView(isLoading: false, title: "無法匯出圖表", message: "請再試一次。") {
                            failedFormat = nil
                            retry += 1
                        }
                        .accessibilityIdentifier("trend-export-error")
                    }
                    if let preview {
                        Image(uiImage: preview).resizable().scaledToFit()
                            .clipShape(.rect(cornerRadius: 12))
                            .accessibilityLabel("歷次走勢圖與逐場數值表預覽")
                            .accessibilityIdentifier("trend-export-preview")
                    } else if failedFormat != pdf {
                        ProgressView().frame(maxWidth: .infinity, minHeight: 160)
                    }
                }
                .padding(PocketMetrics.screenPadding)
            }
            .background(PocketColor.background)
            .navigationTitle("匯出圖表")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("關閉") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if let file = files[pdf] {
                        ShareLink("分享", item: file).accessibilityIdentifier("trend-export-share")
                    }
                }
            }
            .task(id: "\(pdf)-\(retry)") { await render(pdf: pdf) }
        }
        .onDisappear {
            for file in files.values {
                do { try model.privateExports.remove(file) }
                catch { model.accountError = "無法刪除圖表匯出檔，請再試一次。" }
            }
            files.removeAll()
        }
    }

    @MainActor private func render(pdf: Bool) async {
        guard !Task.isCancelled, !model.lock.isLocked, !model.hasPendingCleanup, model.isSignedIn, files[pdf] == nil else { return }
        let generation = model.lock.generation
        let session = model.session
        let page = TrendExportPage(export: export, chart: chart)
            .environment(\.colorScheme, .light)
            .dynamicTypeSize(.large)
            .frame(width: max(1080, CGFloat(chart.exams.count) * 72 + 192))
        let renderer = ImageRenderer(content: page)
        renderer.scale = 2
        do {
            if preview == nil { preview = renderer.uiImage }
            guard let preview else { throw CocoaError(.fileWriteUnknown) }
            let document: Data?
            if pdf {
                var rendered = false
                let buffer = NSMutableData()
                renderer.render { size, draw in
                    var box = CGRect(origin: .zero, size: size)
                    guard let consumer = CGDataConsumer(data: buffer),
                          let context = CGContext(consumer: consumer, mediaBox: &box, nil) else { return }
                    context.beginPDFPage(nil)
                    draw(context)
                    context.endPDFPage()
                    context.closePDF()
                    rendered = true
                }
                guard rendered else { throw CocoaError(.fileWriteUnknown) }
                document = buffer as Data
            } else {
                document = nil
            }
            let data = try await Task.detached(priority: .userInitiated) {
                guard let data = document ?? preview.pngData() else { throw CocoaError(.fileWriteUnknown) }
                return data
            }.value
            try Task.checkCancellation()
            guard model.lock.generation == generation, !model.lock.isLocked, model.isSignedIn,
                  model.session == session, !model.hasPendingCleanup else { return }
            files[pdf] = try model.privateExports.write(pdf ? export.pdfFilename : export.pngFilename, data: data)
            failedFormat = nil
        } catch {
            guard !Task.isCancelled else { return }
            failedFormat = pdf
            PocketVoiceOver.announce("無法匯出圖表，請再試一次。")
        }
    }
}

private struct TrendExportPage: View {
    let export: PocketTrendExport
    let chart: PocketTrendChart

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(export.title).font(.title.weight(.bold))
                Text([export.scopeSummary, export.detailSummary].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            TrendLineChart(chart: chart).frame(height: 360)
            Grid(alignment: .leading, horizontalSpacing: 12, verticalSpacing: 8) {
                GridRow {
                    Text("").gridCellUnsizedAxes(.horizontal)
                    ForEach(export.termSpans, id: \.startIndex) { span in
                        Text(span.termLabel).font(.caption.weight(.semibold))
                            .gridCellColumns(Int(span.endExclusive - span.startIndex))
                    }
                }
                GridRow {
                    Text("科目／圖例").font(.caption.weight(.semibold))
                    ForEach(Array(chart.exams.enumerated()), id: \.offset) { _, exam in
                        Text(exam.examName).font(.caption.weight(.semibold))
                    }
                }
                Divider()
                ForEach(export.rows, id: \.label) { row in
                    GridRow {
                        HStack(spacing: 6) {
                            Capsule().fill(TrendPalette.color(row.colorIndex)).frame(width: 14, height: 4)
                            Text(row.label).font(.callout)
                        }
                        ForEach(Array(row.values.enumerated()), id: \.offset) { _, value in
                            Text(value).font(.callout).monospacedDigit()
                        }
                    }
                }
            }
            Text(export.footnote).font(.caption).foregroundStyle(.secondary)
        }
        .padding(32)
        .background(.white)
    }
}

/// Legend chips that wrap to the next row, as Android's `FlowRow`.
private struct TrendLegendFlow: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        let rows = rows(width: width, subviews: subviews)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        return CGSize(width: proposal.width ?? rows.map(\.width).max() ?? 0, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for (index, size) in row.items {
                subviews[index].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private func rows(width: CGFloat, subviews: Subviews) -> [(items: [(Int, CGSize)], width: CGFloat, height: CGFloat)] {
        var rows: [(items: [(Int, CGSize)], width: CGFloat, height: CGFloat)] = []
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(ProposedViewSize(width: width, height: nil))
            if let last = rows.last, !last.items.isEmpty, last.width + spacing + size.width <= width {
                rows[rows.count - 1].items.append((index, size))
                rows[rows.count - 1].width += spacing + size.width
                rows[rows.count - 1].height = max(last.height, size.height)
            } else {
                rows.append(([(index, size)], size.width, size.height))
            }
        }
        return rows
    }
}
