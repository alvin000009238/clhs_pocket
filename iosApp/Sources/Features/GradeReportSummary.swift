import PocketShared
import SwiftUI

struct GradeReportSummary: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    let report: PocketGradeReport
    let needsCredits: Bool
    let hasPreviousExam: Bool
    let editCredits: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ViewThatFits(in: .horizontal) {
                if !typeSize.isAccessibilitySize {
                    HStack(spacing: 8) { average; rankings(stacked: true) }
                }
                VStack(spacing: 8) { average; rankings(stacked: false) }
            }
            .fixedSize(horizontal: false, vertical: true)
            if report.deltaSign != 0, hasPreviousExam {
                NavigationLink(value: PocketRoute.comparison(exam: report.examValue)) {
                    actionLabel("較上次段考 · 平均 \(report.deltaText) 分")
                }
                .buttonStyle(GradePressStyle())
                .accessibilityIdentifier("grades-summary-comparison")
            }
            if needsCredits {
                Button(action: editCredits) { actionLabel("學分待確認") }
                    .buttonStyle(GradePressStyle())
                    .accessibilityIdentifier("grades-summary-credits")
            }
        }
    }

    private var average: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("加權平均").font(.subheadline.weight(.semibold))
            Text(report.averageText)
                .font(PocketFont.display(48, relativeTo: .largeTitle))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .contentTransition(.numericText())
                .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: report.averageText)
                .accessibilityLabel(report.averageText == "--" ? "尚未公布" : "\(report.averageText) 分")
            Text("總分 \(report.totalText)").font(.footnote).monospacedDigit()
            if report.averageText.hasSuffix("*") || report.totalText.hasSuffix("*") {
                Text("* 非官方試算").font(.footnote)
            }
        }
        .foregroundStyle(PocketColor.onPrimary)
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(PocketColor.primary, in: .rect(cornerRadius: PocketMetrics.cardRadius))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("grades-weighted-average")
    }

    private func rankings(stacked: Bool) -> some View {
        let layout = stacked || typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 16))
        return layout {
            rankMetrics
        }
        .foregroundStyle(PocketColor.onTertiaryContainer)
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(PocketColor.tertiaryContainer, in: .rect(cornerRadius: PocketMetrics.cardRadius))
    }

    @ViewBuilder private var rankMetrics: some View {
        rank("班排", report.classRankText, report.classTopText)
        rank("類排", report.categoryRankText, report.categoryTopText)
    }

    private func rank(_ title: String, _ value: String, _ percentile: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text("\(title) \(value)").font(.subheadline.weight(.semibold)).monospacedDigit()
            if !percentile.isEmpty { Text(percentile).font(.footnote).monospacedDigit() }
        }
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .combine)
    }

    private func actionLabel(_ title: String) -> some View {
            HStack(spacing: 10) {
                Text(title).monospacedDigit()
                Spacer(minLength: 4)
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .accessibilityHidden(true)
            }
            .font(.subheadline.weight(.medium))
            .foregroundStyle(PocketColor.onSurface)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .frame(minHeight: 44)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.innerRadius))
            .contentShape(.rect)
    }
}
