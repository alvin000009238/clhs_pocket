import PocketShared
import SwiftUI

/// Course and grade changes float above the home page as a stack of cards, like Android's
/// overview alert panel: swipe a card away to hide it, collapse two or more into a stack, and
/// bring hidden ones back with the bell.
struct HomeAlertPanel: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    let alerts: [PocketAlertRow]
    let restoring: Set<String>
    let maxListHeight: CGFloat
    @Binding var stacked: Bool
    let onHide: (String) -> Void
    let onHideAll: () -> Void
    let onOpen: (PocketAlertRow) -> Void

    @State private var expansion: CGFloat = 1
    @State private var dragExpansion: CGFloat?
    @State private var minimization: CGFloat = 0
    @State private var swipes: [String: CGFloat] = [:]
    @State private var width: CGFloat = 0
    @State private var contentHeight: CGFloat = 0
    @State private var frontCardHeight: CGFloat = 0
    @State private var atTop = true

    private static let depth: CGFloat = 6
    /// Back cards that peek out under the front one while stacked.
    private static let peeks = 2
    private static let gap: CGFloat = 8
    private var hasStackControl: Bool { alerts.count > 1 }
    private var collapsed: Bool { stacked && hasStackControl }
    /// A list taller than its cap scrolls; then only a downward drag at its top belongs to the stack.
    private var listHeightLimit: CGFloat {
        typeSize.isAccessibilitySize ? max(maxListHeight, frontCardHeight + Self.depth * CGFloat(Self.peeks)) : maxListHeight
    }
    private var scrollable: Bool { !collapsed && contentHeight > listHeightLimit }
    private var shownExpansion: CGFloat { dragExpansion ?? expansion }
    private var controlInset: CGFloat { hasStackControl ? (typeSize.isAccessibilitySize ? 30 : 18) : 0 }
    private func motion(_ animation: Animation) -> Animation? { reduceMotion ? nil : animation }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            ScrollView(.vertical) {
                AlertStackLayout(expansion: shownExpansion, depth: Self.depth, peeks: Self.peeks, gap: Self.gap) {
                    ForEach(Array(alerts.enumerated()), id: \.element.id) { index, alert in
                        card(alert, index: index)
                    }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { contentHeight = $0 }
            }
            .scrollDisabled(!scrollable)
            .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y <= -$0.contentInsets.top + 1 } action: { _, top in
                atTop = top
            }
            .scrollBounceBehavior(.basedOnSize)
            .frame(height: min(contentHeight, listHeightLimit))
            .padding(.bottom, controlInset)
            .simultaneousGesture(verticalDrag)
            if hasStackControl {
                stackControl
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .scaleEffect(1 - 0.16 * minimization, anchor: UnitPoint(x: 0.85, y: 0))
        .opacity(1 - minimization)
        .offset(y: -24 * minimization)
        .onAppear { expansion = collapsed ? 0 : 1 }
        .onChange(of: collapsed) { _, now in
            withAnimation(motion(.timingCurve(0.4, 0, 0.2, 1, duration: 0.28))) { expansion = now ? 0 : 1 }
        }
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: "收起所有通知") { minimize() }
        .accessibilityIdentifier("home-alerts")
    }

    private func card(_ alert: PocketAlertRow, index: Int) -> some View {
        let isTop = index == 0
        let back = collapsed && !isTop
        let swipe = swipes[alert.id] ?? 0
        let level = CGFloat(min(index, Self.peeks))
        let stackedness = 1 - shownExpansion
        let scale = 1 - min(1, 3 * Self.depth * level / max(width, 1)) * stackedness
        let peekOpacity = index > Self.peeks ? 0 : 1 - 0.2 * level
        return HomeAlertCard(
            alert: alert,
            arrowOpacity: hasStackControl ? shownExpansion : 1,
            containerOpacity: hasStackControl ? 1 - 0.1 * shownExpansion : 0.9
        ) {
            if isTop && collapsed { stacked = false } else { onOpen(alert) }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
            if isTop { frontCardHeight = height }
        }
        .disabled(back || dragExpansion != nil)
        .offset(x: swipe)
        .opacity(restoring.contains(alert.id) ? 0 : 1 - (1 - peekOpacity) * stackedness)
        .scaleEffect(x: scale, y: 1, anchor: .top)
        .zIndex(Double(alerts.count - index))
        .accessibilityHidden(back)
        .accessibilityAction(named: "隱藏此通知") { hide(alert, index: index) }
        .accessibilityIdentifier("home-alert-\(alert.id)")
        .gesture(horizontalSwipe(alert, index: index), including: back ? .none : .all)
    }

    private func horizontalSwipe(_ alert: PocketAlertRow, index: Int) -> some Gesture {
        DragGesture(minimumDistance: 16)
            .onChanged { value in
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                swipes[alert.id] = value.translation.width
            }
            .onEnded { value in
                let distance = value.predictedEndTranslation.width
                guard abs(swipes[alert.id] ?? 0) > 0, abs(distance) > max(width, 1) * 0.4 else {
                    withAnimation(motion(.snappy)) { swipes[alert.id] = 0 }
                    return
                }
                let edge = (distance > 0 ? 1 : -1) * (width + 40)
                withAnimation(motion(.easeOut(duration: 0.2))) { swipes[alert.id] = edge } completion: {
                    swipes[alert.id] = nil
                    hide(alert, index: index)
                }
            }
    }

    /// Down on a stack expands it; up on a stack or a single card hides everything, and up on an
    /// expanded list stacks it again.
    private var verticalDrag: some Gesture {
        DragGesture(minimumDistance: 12)
            .onChanged { value in
                let distance = value.translation.height
                guard abs(distance) > abs(value.translation.width), !scrollable || (atTop && distance > 0) else { return }
                let canMinimize = collapsed || !hasStackControl
                if collapsed || !canMinimize {
                    let travel = collapsed ? max(0, distance) : distance
                    dragExpansion = min(1, max(0, expansion + travel / 120))
                }
                if canMinimize { minimization = min(0.98, max(0, -distance / 120)) }
            }
            .onEnded { value in
                let distance = value.translation.height
                guard abs(distance) > abs(value.translation.width),
                      !scrollable || (atTop && distance > 0) else {
                    withAnimation(motion(.snappy)) {
                        dragExpansion = nil
                        minimization = 0
                    }
                    return
                }
                let canMinimize = collapsed || !hasStackControl
                if collapsed && distance >= 28 { stacked = false }
                withAnimation(motion(.timingCurve(0.4, 0, 0.2, 1, duration: 0.28))) {
                    if dragExpansion != nil { expansion = collapsed && distance < 28 ? 0 : 1 }
                    dragExpansion = nil
                }
                if distance <= -28 {
                    if canMinimize { minimize() } else { stacked = true }
                } else {
                    withAnimation(motion(.snappy)) { minimization = 0 }
                }
            }
    }

    private func hide(_ alert: PocketAlertRow, index: Int) {
        if index == 0 && collapsed { onHideAll() } else { onHide(alert.id) }
    }

    private func minimize() {
        withAnimation(motion(.timingCurve(0.4, 0, 0.2, 1, duration: 0.3))) { minimization = 1 } completion: {
            onHideAll()
            minimization = 0
        }
    }

    private var stackControl: some View {
        Button {
            stacked = !collapsed
        } label: {
            ZStack(alignment: .trailing) {
                if collapsed {
                    controlChip("chevron.down", "+\(alerts.count - 1)")
                        .transition(.opacity.combined(with: .offset(y: -4)))
                } else {
                    controlChip("chevron.up", "顯示較少")
                        .transition(.opacity.combined(with: .offset(y: 4)))
                }
            }
            .animation(motion(.timingCurve(0.4, 0, 0.2, 1, duration: 0.28)), value: collapsed)
            .frame(minWidth: 48, minHeight: 44, alignment: .bottomTrailing)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .sensoryFeedback(.selection, trigger: stacked)
        .accessibilityLabel(collapsed ? "展開另外 \(alerts.count - 1) 則通知" : "顯示較少")
        .accessibilityIdentifier("home-alerts-stack")
    }

    private func controlChip(_ symbol: String, _ label: String) -> some View {
        HStack(spacing: 3) {
            Image(systemName: symbol).font(.caption2.weight(.semibold))
            Text(label).font(.caption.weight(.medium)).lineLimit(1)
        }
        .fixedSize()
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(PocketColor.secondaryContainer, in: .capsule)
        .overlay(Capsule().strokeBorder(PocketColor.outline, lineWidth: 1))
        .foregroundStyle(PocketColor.onSecondaryContainer)
    }
}

/// Stacked: the front card on top with up to `peeks` others each peeking out `depth` further below. Expanded: a
/// list. `expansion` animates between the two.
private struct AlertStackLayout: Layout {
    var expansion: CGFloat
    let depth: CGFloat
    let peeks: Int
    let gap: CGFloat

    var animatableData: CGFloat {
        get { expansion }
        set { expansion = newValue }
    }

    private func frames(_ proposal: ProposedViewSize, _ subviews: Subviews) -> (offsets: [CGFloat], heights: [CGFloat], height: CGFloat) {
        let width = proposal.width
        let heights = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)).height }
        guard let top = heights.first else { return ([], [], 0) }
        var nextY: CGFloat = 0
        var offsets: [CGFloat] = []
        var stackedBottom = top
        for (index, height) in heights.enumerated() {
            let stackedY = index == 0 ? 0 : max(0, top + depth * CGFloat(min(index, peeks)) - height)
            offsets.append(stackedY + (nextY - stackedY) * expansion)
            if index > 0 { stackedBottom = max(stackedBottom, stackedY + height) }
            nextY += height + gap
        }
        let expandedHeight = max(0, nextY - gap)
        return (offsets, heights, stackedBottom + (expandedHeight - stackedBottom) * expansion)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        CGSize(width: proposal.width ?? 0, height: frames(proposal, subviews).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let layout = frames(ProposedViewSize(width: bounds.width, height: nil), subviews)
        for (index, subview) in subviews.enumerated() {
            subview.place(
                at: CGPoint(x: bounds.minX, y: bounds.minY + layout.offsets[index]),
                proposal: ProposedViewSize(width: bounds.width, height: layout.heights[index])
            )
        }
    }
}

struct HomeAlertCard: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @ScaledMetric(relativeTo: .headline) private var iconSize: CGFloat = 40
    let alert: PocketAlertRow
    var arrowOpacity: CGFloat = 1
    var containerOpacity: CGFloat = 0.9
    let action: () -> Void

    // A gesture rather than a Button, so a sideways swipe never also opens the alert.
    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(alignment: .top, spacing: 12) {
                        icon
                        title.frame(maxWidth: .infinity, alignment: .leading)
                        arrow
                    }
                    detail
                }
            } else {
                HStack(spacing: 12) {
                    icon
                    VStack(alignment: .leading, spacing: 2) {
                        title
                        detail
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    arrow
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .frame(minHeight: 64)
        .background(
            PocketColor.surfaceHigh.opacity(containerOpacity),
            in: .rect(cornerRadius: 20, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(PocketColor.outline.opacity(0.55), lineWidth: 1)
        )
        .contentShape(.rect(cornerRadius: 20, style: .continuous))
        .onTapGesture(perform: action)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { action() }
    }

    private var icon: some View {
        let iconWidth = typeSize.isAccessibilitySize ? min(iconSize, 44) : iconSize
        return Image(systemName: alert.symbol)
            .font(typeSize.isAccessibilitySize ? .system(size: 22, weight: .medium) : .body.weight(.medium))
            .foregroundStyle(PocketColor.onSecondaryContainer)
            .frame(width: iconWidth, height: iconWidth)
            .background(PocketColor.secondaryContainer, in: .circle)
            .accessibilityHidden(true)
    }

    private var title: some View {
        Text(alert.title)
            .font(.headline)
            .foregroundStyle(PocketColor.onSurface)
            .lineLimit(2)
    }

    @ViewBuilder private var detail: some View {
        if !alert.detail.isEmpty {
            Text(alert.detail)
                .font(.subheadline)
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var arrow: some View {
        Image(systemName: "chevron.right")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(PocketColor.onSurfaceVariant)
            .opacity(arrowOpacity)
            .accessibilityHidden(true)
    }
}

/// Appears once an alert is hidden; tapping it brings every hidden alert back.
struct HomeAlertBell: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let hiddenCount: Int
    let stacked: Bool
    let action: () -> Void
    @State private var ring = 0

    var body: some View {
        Button(action: action) {
            Image(systemName: "bell")
                .keyframeAnimator(initialValue: 0.0, trigger: ring) { content, angle in
                    content.rotationEffect(.degrees(angle), anchor: UnitPoint(x: 0.5, y: 0.25))
                } keyframes: { _ in
                    LinearKeyframe(-14, duration: 0.08)
                    LinearKeyframe(12, duration: 0.08)
                    LinearKeyframe(-8, duration: 0.08)
                    LinearKeyframe(4, duration: 0.08)
                    LinearKeyframe(0, duration: 0.12)
                }
                .overlay(alignment: .topTrailing) {
                    Text("\(hiddenCount)")
                        .font(.caption2.weight(.bold).monospacedDigit())
                        .foregroundStyle(.white)
                        .padding(.horizontal, 4)
                        .frame(minWidth: 16, minHeight: 16)
                        .background(Color.red, in: .capsule)
                        .offset(x: 9, y: -7)
                }
        }
        .onAppear { if !reduceMotion { ring += 1 } }
        .onChange(of: hiddenCount) { if !reduceMotion { ring += 1 } }
        .onChange(of: stacked) { if !reduceMotion { ring += 1 } }
        .accessibilityLabel("有 \(hiddenCount) 則通知已隱藏")
        .accessibilityHint("恢復已隱藏的通知")
        .accessibilityIdentifier("home-alerts-bell")
    }
}
