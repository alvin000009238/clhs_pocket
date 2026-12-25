import CryptoKit
import os
import PocketShared
import SwiftUI

struct HomeView: View {
    @SceneStorage("home.alerts") private var alertStorage = ""
    @State private var restoringAlerts: Set<String> = []
    @State private var pageHeight: CGFloat = 0
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var width: CGFloat = 0
    @State private var columns = 4
    @State private var editing: PocketWidget?
    @State private var isEditingInPlace = false
    @State private var dropTarget: String?
    @State private var widgetFrames: [String: CGRect] = [:]
    @State private var drag: HomeWidgetDrag?
    @State private var scrollAnchor = HomeScrollAnchor.Reference()
    @State private var refreshes = 0
    @State private var dateHeaderVisible = true
    @State private var demoPersonalReadFailed = PocketLaunch.demoHomeReadFailures
    @State private var homeScroll = ScrollPosition(idType: String.self, edge: .top)
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Column count comes from the shared layout engine so breakpoints match Android.
    private struct ColumnInputs: Equatable {
        let width: CGFloat
        let typeSize: DynamicTypeSize
    }

    var body: some View {
        let widgets = model.widgets(columns: columns)
        ScrollView {
            VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                if showsAlerts {
                    alertPanel
                        .transition(
                            .asymmetric(
                                insertion: .opacity.combined(with: .offset(y: -12)).combined(with: .scale(scale: 0.98, anchor: .top)),
                                removal: .opacity
                            )
                        )
                }
                HomeDateHeader(clock: model.clock, isRefreshing: isRefreshing)
                    .onLongPressGesture { beginInPlaceEdit() }
                    .accessibilityAction(named: Text("編輯首頁")) { beginInPlaceEdit() }
                    .accessibilityIdentifier("home-greeting")
                    .onScrollVisibilityChange(threshold: 0.1) { dateHeaderVisible = $0 }
                if isEditingInPlace, !widgets.isEmpty {
                    Text("長按拖曳排列，在進階編輯調整大小")
                        .font(.footnote)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
                if isEditingInPlace, widgets.isEmpty {
                    Button("新增小工具", systemImage: "plus") { openAdvancedEditor() }
                        .buttonStyle(.bordered)
                }
                DashboardGrid(columns: columns, dragSlots: drag?.slots) {
                    ForEach(widgets) { widget in
                        if isEditingInPlace {
                            editableCard(widget, widgets: widgets)
                        } else {
                            restingCard(widget, widgets: widgets)
                        }
                    }
                }
                .scrollTargetLayout()
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
                .sensoryFeedback(.selection, trigger: widgets.map(\.id)) { _, _ in isEditingInPlace }
            }
            .animation(reduceMotion ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.3), value: showsAlerts)
            .pocketPage()
            .background { HomeScrollAnchor(reference: scrollAnchor).allowsHitTesting(false) }
        }
        .coordinateSpace(.named("home-viewport"))
        .onChange(of: ColumnInputs(width: width, typeSize: typeSize), initial: true) { _, input in
            columns = input.width > 0
                ? Int(PocketDashboard.shared.columns(widthPoints: Double(input.width), fontScale: input.typeSize.pocketFontScale))
                : 4
        }
        .scrollPosition($homeScroll)
        .onScrollGeometryChange(for: CGFloat.self) { geometry in
            geometry.contentOffset.y + geometry.contentInsets.top
        } action: { _, offset in
            scrollAnchor.offset = offset
            guard drag != nil else { return }
            reorderDraggedWidget()
        }
        .task(id: drag?.id) {
            guard drag != nil else { return }
            await scrollWhileDragging()
        }
        .onChange(of: isEditingInPlace) { _, editing in
            if !editing { drag = nil }
        }
        .onChange(of: model.homeReselection) {
            withAnimation(reduceMotion ? nil : .smooth) { homeScroll.scrollTo(edge: .top) }
        }
        .onChange(of: widgetRevealTarget, initial: true) { _, id in
            if let id {
                model.homeWidgetToReveal = nil
                withAnimation(reduceMotion ? nil : .smooth) { homeScroll.scrollTo(id: id, anchor: .top) }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { pageHeight = $0 }
        .onChange(of: model.alertScope) { alertStorage = "" }
        .onChange(of: model.selectedTab) { isEditingInPlace = false }
        .refreshable {
            guard !isEditingInPlace else { return }
            let revision = model.live?.errorRevision
            await model.refreshLiveData(force: true)
            guard !Task.isCancelled else { return }
            if model.live?.errorRevision != revision, let error = model.live?.lastError {
                PocketVoiceOver.announce(error)
            } else {
                refreshes += 1
                PocketVoiceOver.announce("已更新")
            }
        }
        .sensoryFeedback(.success, trigger: refreshes)
        .sensoryFeedback(.selection, trigger: isEditingInPlace) { _, editing in editing }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            brandItem
            if hiddenAlertCount > 0 && !model.showingDashboardEditor && !isEditingInPlace {
                ToolbarItem(placement: .topBarTrailing) {
                    HomeAlertBell(hiddenCount: hiddenAlertCount, stacked: alertState.stacked) { restoreAlerts() }
                }
                if #available(iOS 26.0, *) {
                    ToolbarSpacer(.fixed, placement: .topBarTrailing)
                }
            }
            if isEditingInPlace {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("進階編輯", systemImage: "slider.horizontal.3") { openAdvancedEditor() }
                        .labelStyle(.iconOnly)
                        .accessibilityIdentifier("home-edit-advanced")
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { isEditingInPlace = false }
                        .fontWeight(.semibold)
                        .accessibilityIdentifier("home-edit-done")
                }
            } else {
                ToolbarItem(placement: .topBarTrailing) { PersonalButton() }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("編輯首頁", systemImage: "square.grid.2x2") { openAdvancedEditor() }
                        .labelStyle(.iconOnly)
                        .accessibilityIdentifier("home-edit")
                }
            }
        }
        .sheet(item: $editing) { widget in
            NavigationStack { WidgetSettingsView(widgetID: widget.id, showsDone: true) }
        }
    }

    private var widgetRevealTarget: String? {
        guard model.selectedTab == .home, !model.showingDashboardEditor else { return nil }
        return model.homeWidgetToReveal
    }

    private func restingCard(_ widget: PocketWidget, widgets: [PocketWidget]) -> some View {
        WidgetView(widget: widget, columns: columns, demoPersonalReadFailed: $demoPersonalReadFailed)
            .contextMenu { menu(for: widget) }
            .draggable(widget.id)
            .overlay {
                if dropTarget == widget.id {
                    RoundedRectangle(cornerRadius: HomeShape.radius, style: .continuous)
                        .strokeBorder(PocketColor.primary, lineWidth: 3)
                }
            }
            .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: HomeShape.radius, style: .continuous))
            .dashboardPlacement(widget)
            .dropDestination(for: String.self) { ids, _ in
                dropTarget = nil
                guard let id = ids.first, id != widget.id,
                      let moving = widgets.first(where: { $0.id == id }),
                      let target = widgets.firstIndex(where: { $0.id == widget.id }) else { return false }
                move(moving, to: target)
                return true
            } isTargeted: { targeted in
                if targeted { dropTarget = widget.id } else if dropTarget == widget.id { dropTarget = nil }
            }
    }

    private func editableCard(_ widget: PocketWidget, widgets: [PocketWidget]) -> some View {
        let activeDrag = drag.flatMap { $0.id == widget.id ? $0 : nil }
        let frame = widgetFrames[widget.id] ?? .zero
        return ZStack {
            editControls(widget, widgets: widgets)
                .offset(
                    x: activeDrag.map { $0.center.x - frame.midX } ?? 0,
                    y: activeDrag.map { $0.center.y - frame.midY } ?? 0
                )
        }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("home-viewport")) } action: {
                widgetFrames[widget.id] = $0
            }
            .zIndex(activeDrag == nil ? 0 : 1)
            .dashboardPlacement(widget)
    }

    private func handleDrag(_ state: UIGestureRecognizer.State, at pointer: CGPoint, windowPoint: CGPoint, widget: PocketWidget, widgets: [PocketWidget]) {
        switch state {
        case .began:
            guard let frame = widgetFrames[widget.id],
                  let index = widgets.firstIndex(where: { $0.id == widget.id }) else { return }
            let layout = model.dashboardDraft ?? model.dashboardLayout
            let candidates = widgets.indices.map { position in
                let packed = position == index ? widgets : model.widgets(columns: columns, layout:
                    PocketDashboard.shared.move(layout: layout, id: widget.id, index: Int32(position))
                )
                return packed.map { (id: $0.id, placement: $0.gridPlacement) }
            }
            drag = HomeWidgetDrag(
                id: widget.id, index: index, initialScroll: scrollAnchor.offset,
                start: frame.center, startPointer: pointer, pointer: pointer, windowPoint: windowPoint,
                slots: HomeWidgetDragSlots(id: widget.id, originIndex: index, candidates: candidates)
            )
        case .changed, .ended:
            guard drag?.id == widget.id else { return }
            drag?.pointer = pointer
            drag?.windowPoint = windowPoint
            reorderDraggedWidget()
            if state == .ended { drag = nil }
        case .cancelled, .failed:
            if drag?.id == widget.id { drag = nil }
        default: break
        }
    }

    private func reorderDraggedWidget() {
        guard let target = drag?.reorder(at: scrollAnchor.offset),
              let id = drag?.id else { return }
        withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) {
            model.editDashboard { $0.move(layout: $1, id: id, index: Int32(target)) }
        }
    }

    private func scrollWhileDragging() async {
        let clock = ContinuousClock()
        var previous = clock.now
        while !Task.isCancelled, let drag {
            let now = clock.now
            let elapsed = previous.duration(to: now).components
            previous = now
            let seconds = min(0.05, Double(elapsed.seconds) + Double(elapsed.attoseconds) / 1e18)
            if let scroll = scrollAnchor.scrollView, let window = scroll.window {
                let edge: CGFloat = 64
                let point = scroll.convert(drag.windowPoint, from: window)
                let viewport = scroll.bounds.inset(by: scroll.adjustedContentInset)
                let topPressure = max(0, viewport.minY + edge - point.y)
                let bottomPressure = max(0, point.y - viewport.maxY + edge)
                let pressure = max(-1, min(1, (bottomPressure - topPressure) / edge))
                let top = -scroll.adjustedContentInset.top
                let bottom = max(top, scroll.contentSize.height + scroll.adjustedContentInset.bottom - scroll.bounds.height)
                let offset = max(top, min(bottom, scroll.contentOffset.y + pressure * 640 * seconds))
                if pressure != 0, offset != scroll.contentOffset.y {
                    scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: offset), animated: false)
                }
            }
            try? await Task.sleep(for: .milliseconds(16))
        }
    }

    @ViewBuilder
    private func editControls(_ widget: PocketWidget, widgets: [PocketWidget]) -> some View {
        ZStack(alignment: .topLeading) {
                ZStack {
                    WidgetView(widget: widget, columns: columns, demoPersonalReadFailed: $demoPersonalReadFailed, editing: true)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                        .modifier(HomeCardJiggle(enabled: !reduceMotion && drag?.id != widget.id))
                }
                    .overlay {
                        Color.clear
                            .contentShape(Rectangle())
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel(widget.title)
                            .accessibilityIdentifier("home-edit-widget-\(widget.type)")
                            .accessibilityActions {
                                if let index = widgets.firstIndex(where: { $0.id == widget.id }) {
                                    if index > 0 {
                                        Button("移到前面") { move(widget, to: index - 1) }
                                    }
                                    if index < widgets.count - 1 {
                                        Button("移到後面") { move(widget, to: index + 1) }
                                    }
                                }
                            }
                            .gesture(HomeWidgetPress { state, point, windowPoint in
                                handleDrag(state, at: point, windowPoint: windowPoint, widget: widget, widgets: widgets)
                            })
                    }
                Button {
                    withAnimation(reduceMotion ? nil : .snappy) {
                        model.editDashboard { $0.remove(layout: $1, id: widget.id) }
                    }
                } label: {
                    Image(systemName: "minus.circle.fill")
                        .font(.title3)
                        .symbolRenderingMode(.palette)
                        .foregroundStyle(PocketColor.onSurface, PocketColor.surfaceHigh)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("移除\(widget.title)")
                .accessibilityIdentifier("home-remove-widget-\(widget.type)")
                .offset(x: -8, y: -16)
        }
    }

    private func move(_ widget: PocketWidget, to index: Int) {
        withAnimation(reduceMotion ? nil : .snappy) {
            model.editDashboard { $0.move(layout: $1, id: widget.id, index: Int32(index)) }
        }
    }

    private func beginInPlaceEdit() {
        guard !isEditingInPlace else { return }
        isEditingInPlace = true
    }

    private func openAdvancedEditor() {
        isEditingInPlace = false
        model.showingDashboardEditor = true
    }

    // MARK: Alerts

    /// Hidden alert ids and the stacked state, kept for state restoration and reset when the
    /// account changes.
    private struct AlertState {
        var account = ""
        var stacked = true
        var hidden: [String] = []

        init(account: String) { self.account = account }

        init?(_ stored: String, account: String) {
            let parts = stored.components(separatedBy: "\n")
            guard parts.count == 3, parts[0] == account else { return nil }
            self.account = account
            stacked = parts[1] == "1"
            hidden = parts[2].split(separator: ",").map(String.init)
        }

        var stored: String { [account, stacked ? "1" : "0", hidden.joined(separator: ",")].joined(separator: "\n") }
    }

    private var alertAccount: String {
        guard model.isSignedIn else { return "" }
        let profile = model.profile
        let identity = [model.alertScope, profile.studentName, profile.className, profile.seatNo].joined(separator: "|")
        return SHA256.hash(data: Data(identity.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private var alertState: AlertState {
        get { AlertState(alertStorage, account: alertAccount) ?? AlertState(account: alertAccount) }
        nonmutating set { alertStorage = newValue.stored }
    }

    private var alerts: [PocketAlertRow] { PocketDashboard.shared.alerts(clock: model.clock, signedIn: model.isSignedIn) }
    private var visibleAlerts: [PocketAlertRow] {
        let hidden = Set(alertState.hidden)
        return alerts.filter { !hidden.contains($0.id) }
    }
    private var hiddenAlertCount: Int { alerts.count - visibleAlerts.count }
    private var showsAlerts: Bool { model.isSignedIn && !model.showingDashboardEditor && !visibleAlerts.isEmpty }

    private var alertPanel: some View {
        HomeAlertPanel(
            alerts: visibleAlerts,
            restoring: restoringAlerts,
            maxListHeight: max(64, pageHeight * 0.45),
            stacked: Binding(get: { alertState.stacked }, set: { stacked in
                withAnimation(reduceMotion ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.28)) { alertState.stacked = stacked }
            }),
            onHide: { id in
                withAnimation(reduceMotion ? nil : .snappy) { alertState.hidden.append(id) }
            },
            onHideAll: {
                withAnimation(reduceMotion ? nil : .snappy) { alertState.hidden += visibleAlerts.map(\.id) }
            },
            onOpen: { alert in model.openAlert(alert) }
        )
    }

    private func restoreAlerts() {
        let hidden = Set(alertState.hidden)
        restoringAlerts = visibleAlerts.isEmpty ? [] : hidden
        withAnimation(reduceMotion ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.28)) {
            alertState.hidden = []
            alertState.stacked = false
        }
        withAnimation(reduceMotion ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.28).delay(0.05)) {
            restoringAlerts = []
        }
    }

    @ViewBuilder
    private func menu(for widget: PocketWidget) -> some View {
        if widget.sizes.count > 1 {
            Menu("尺寸", systemImage: "arrow.up.left.and.arrow.down.right") {
                ForEach(widget.sizes, id: \.self) { size in
                    Button {
                        model.editDashboard { $0.resize(layout: $1, id: widget.id, columns: size.columns, rows: size.rows) }
                    } label: {
                        if size.isSelected { Label(size.label, systemImage: "checkmark") } else { Text(size.label) }
                    }
                }
            }
        }
        if widget.settings != .none {
            Button("小工具設定", systemImage: "slider.horizontal.3") { editing = widget }
        }
        Button("編輯首頁", systemImage: "square.grid.2x2") { beginInPlaceEdit() }
        Button("移除", systemImage: "minus.circle", role: .destructive) {
            model.editDashboard { $0.remove(layout: $1, id: widget.id) }
        }
    }

    @ToolbarContentBuilder
    private var brandItem: some ToolbarContent {
        if !dateHeaderVisible, horizontalSizeClass == .compact, UIDevice.current.userInterfaceIdiom == .pad {
            ToolbarItem(placement: .principal) { compactClock }
        } else if #available(iOS 26.0, *) {
            ToolbarItem(placement: .topBarLeading) { leadingTitle }
                .sharedBackgroundVisibility(.hidden)
        } else {
            ToolbarItem(placement: .topBarLeading) { leadingTitle }
        }
    }

    @ViewBuilder
    private var leadingTitle: some View {
        if !dateHeaderVisible || !isEditingInPlace {
            ZStack(alignment: .leading) {
                PocketBrandMark()
                    .opacity(dateHeaderVisible ? 1 : 0)
                    .accessibilityHidden(!dateHeaderVisible)
                if !dateHeaderVisible { compactClock }
            }
        }
    }

    private var compactClock: some View {
        HomeTime(clock: model.clock, font: .system(size: 17, weight: .semibold))
            .fixedSize()
            .accessibilityIdentifier("home-compact-clock")
    }

    private var isRefreshing: Bool {
        model.live?.isLoadingPublic == true || model.live?.isLoadingPrivate == true
    }

}

private struct HomeScrollAnchor: UIViewRepresentable {
    @MainActor
    final class Reference {
        weak var view: UIView?
        var offset: CGFloat = 0

        var scrollView: UIScrollView? {
            var ancestor = view?.superview
            while let candidate = ancestor {
                if let scroll = candidate as? UIScrollView { return scroll }
                ancestor = candidate.superview
            }
            return nil
        }
    }

    let reference: Reference

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        reference.view = view
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {}
}

struct HomeWidgetDrag {
    let id: String
    var index: Int
    let initialScroll: CGFloat
    let start: CGPoint
    let startPointer: CGPoint
    var pointer: CGPoint
    var windowPoint: CGPoint
    let slots: HomeWidgetDragSlots

    var center: CGPoint {
        CGPoint(x: start.x + pointer.x - startPointer.x, y: start.y + pointer.y - startPointer.y)
    }

    mutating func reorder(at scrollOffset: CGFloat) -> Int? {
        let centers = slots.centers
        guard centers.indices.contains(index), centers.indices.contains(slots.originIndex), let current = centers[index],
              let origin = centers[slots.originIndex] else { return nil }
        let preview = CGPoint(
            x: origin.x + pointer.x - startPointer.x,
            y: origin.y + pointer.y - startPointer.y + scrollOffset - initialScroll
        )
        func distance(_ point: CGPoint) -> CGFloat { hypot(preview.x - point.x, preview.y - point.y) }
        let candidates = centers.enumerated().compactMap { offset, point in point.map { (index: offset, distance: distance($0)) } }
        guard let target = candidates.min(by: {
            if $0.distance != $1.distance { return $0.distance < $1.distance }
            return abs($0.index - index) > abs($1.index - index)
        }),
              target.distance + 8 < distance(current) else { return nil }
        index = target.index
        return target.index
    }
}

final class HomeWidgetDragSlots: Sendable {
    let id: String
    let originIndex: Int
    let candidates: [[(id: String, placement: CGRect)]]
    private let cachedCenters = OSAllocatedUnfairLock(initialState: [CGPoint?]())

    var centers: [CGPoint?] { cachedCenters.withLock { $0 } }

    func setCenters(_ centers: [CGPoint?]) {
        cachedCenters.withLock { if $0.isEmpty { $0 = centers } }
    }

    init(id: String, originIndex: Int, candidates: [[(id: String, placement: CGRect)]]) {
        self.id = id
        self.originIndex = originIndex
        self.candidates = candidates
    }
}

private extension CGRect {
    var center: CGPoint { CGPoint(x: midX, y: midY) }
}

private struct HomeWidgetPress: UIGestureRecognizerRepresentable {
    let handle: (UIGestureRecognizer.State, CGPoint, CGPoint) -> Void

    func makeUIGestureRecognizer(context: Context) -> UILongPressGestureRecognizer {
        let recognizer = UILongPressGestureRecognizer()
        recognizer.minimumPressDuration = 0.45
        return recognizer
    }

    func handleUIGestureRecognizerAction(_ recognizer: UILongPressGestureRecognizer, context: Context) {
        handle(recognizer.state, context.converter.location(in: .named("home-viewport")),
               recognizer.location(in: recognizer.view?.window))
    }
}

private struct HomeCardJiggle: ViewModifier {
    let enabled: Bool

    func body(content: Content) -> some View {
        if enabled {
            content.phaseAnimator([-0.7, 0.7]) { card, degrees in
                card.rotationEffect(.degrees(degrees))
            } animation: { _ in
                .easeInOut(duration: 0.16)
            }
        } else {
            content
        }
    }
}

private struct CourseHeroCard: View {
    let hero: PocketCourseHero
    var compact = false

    var body: some View {
        HomeSurface(shape: HomeShape.hero, fill: PocketColor.primaryContainer, padding: compact ? 16 : 24) {
            VStack(alignment: .leading, spacing: 0) {
                Text(hero.headline)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))

                Text(hero.courseName)
                    .font(compact ? PocketFont.display(26, relativeTo: .title) : PocketFont.hero)
                    .foregroundStyle(PocketColor.onPrimaryContainer)
                    .minimumScaleFactor(0.7)
                    .lineLimit(1)
                    .padding(.top, 6)

                if !compact {
                Text(hero.supportingText)
                    .font(.body)
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
                    .padding(.top, 4)
                }

                if hero.progress >= 0, !compact {
                    HeroProgress(value: hero.progress)
                        .padding(.top, 20)
                }

                Text(hero.timeText)
                    .font(.footnote.weight(.medium))
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onPrimaryContainer.opacity(0.85))
                    .padding(.top, compact ? 4 : hero.progress >= 0 ? 10 : 18)

                if let title = hero.nextTitle, !compact {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("下一節課").font(.caption.weight(.semibold))
                        Text(title).font(.headline)
                        if let detail = hero.nextDetail, !detail.isEmpty {
                            Text(detail).font(.footnote).monospacedDigit()
                        }
                    }
                    .foregroundStyle(PocketColor.onPrimaryContainer)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        PocketColor.onPrimaryContainer.opacity(0.09),
                        in: UnevenRoundedRectangle(
                            topLeadingRadius: 16, bottomLeadingRadius: 8,
                            bottomTrailingRadius: 20, topTrailingRadius: 16, style: .continuous
                        )
                    )
                    .padding(.top, 16)
                }
            }
            // On iPad the hero shares a row with taller widgets; fill the row instead of floating.
            .frame(maxHeight: .infinity, alignment: .top)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct GuestHeroCard: View {
    @Environment(AppModel.self) private var model
    var compact = false

    var body: some View {
        HomeSurface(shape: HomeShape.hero, fill: PocketColor.surfaceLow, padding: compact ? 16 : 20) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    PocketIconTile(systemImage: "calendar", size: 40, semantic: true)
                    Text("今日課表")
                        .font(.headline)
                        .foregroundStyle(PocketColor.onSurface)
                }
                Text("登入後查看現在與下一節課，掌握今天的課程。")
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                Button {
                    model.requestLogin()
                } label: {
                    Text(model.live == nil ? model.loginActionTitle : "使用學校帳號登入")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 18)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: 44)
                        .foregroundStyle(PocketColor.onPrimary)
                        .background(PocketColor.primary, in: .capsule)
                }
            }
        }
    }
}

/// Signed in, but no lesson to show: still loading, or a day or holiday without classes.
private struct NoLessonCard<Status: View>: View {
    @Environment(AppModel.self) private var model
    var compact = false
    @ViewBuilder var status: Status

    var body: some View {
        HomeSurface(shape: HomeShape.hero, fill: PocketColor.primaryContainer, padding: compact ? 16 : 24) {
            VStack(alignment: .leading, spacing: 8) {
                if model.live?.isLoadingPrivate == true {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("下一堂課").font(.subheadline.weight(.semibold))
                        Text("課程名稱").font(PocketFont.display(compact ? 20 : 24, relativeTo: .title2))
                        Text("10:10 – 11:00").font(.footnote.monospacedDigit())
                    }
                    .pocketPlaceholder("正在載入課表")
                } else {
                    Text("近期沒有課程")
                        .font(PocketFont.display(compact ? 20 : 24, relativeTo: .title2))
                }
                status
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .foregroundStyle(PocketColor.onPrimaryContainer)
        }
    }
}

extension DynamicTypeSize {
    /// Approximate body-text scale relative to the default size, for the shared layout breakpoints.
    var pocketFontScale: Double {
        switch self {
        case .xSmall: 0.82
        case .small: 0.88
        case .medium: 0.94
        case .large: 1.0
        case .xLarge: 1.12
        case .xxLarge: 1.24
        case .xxxLarge: 1.35
        case .accessibility1: 1.65
        case .accessibility2: 1.94
        case .accessibility3: 2.35
        case .accessibility4: 2.76
        case .accessibility5: 3.12
        @unknown default: 1.0
        }
    }
}

// MARK: - Grid

private struct PlacementKey: LayoutValueKey {
    static let defaultValue = CGRect(x: 0, y: 0, width: 4, height: 1)
}

private struct WidgetIDKey: LayoutValueKey {
    static let defaultValue = ""
}

private extension PocketWidget {
    var gridPlacement: CGRect {
        CGRect(x: Int(column), y: Int(row), width: Int(columns), height: Int(rows))
    }
}

extension View {
    func dashboardPlacement(_ widget: PocketWidget) -> some View {
        layoutValue(key: PlacementKey.self, value: widget.gridPlacement)
            .layoutValue(key: WidgetIDKey.self, value: widget.id)
    }
}

/// Places widgets on the cells chosen by the shared layout engine. Rows grow to
/// fit their tallest widget, so large text never clips.
struct DashboardGrid: Layout {
    let columns: Int
    var dragSlots: HomeWidgetDragSlots?
    var spacing: CGFloat = PocketMetrics.cardSpacing
    var rowUnit: CGFloat = 78

    private func cellWidth(_ total: CGFloat) -> CGFloat {
        (total - spacing * CGFloat(columns - 1)) / CGFloat(columns)
    }

    private func rowHeights(_ places: [CGRect], width: CGFloat, measure: (Int, CGFloat) -> CGFloat) -> [CGFloat] {
        let cell = cellWidth(width)
        let count = places.map { Int($0.maxY) }.max() ?? 0
        var heights = [CGFloat](repeating: rowUnit, count: count)
        let order = places.indices.sorted { places[$0].height < places[$1].height }
        for index in order {
            let place = places[index]
            let span = Int(place.height)
            let itemWidth = cell * place.width + spacing * (place.width - 1)
            let needed = measure(index, itemWidth)
            let rows = Int(place.minY)..<Int(place.minY) + span
            let current = rows.reduce(0) { $0 + heights[$1] } + spacing * CGFloat(span - 1)
            if needed > current {
                let extra = (needed - current) / CGFloat(span)
                for row in rows { heights[row] += extra }
            }
        }
        return heights
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 360
        let heights = rowHeights(subviews.map { $0[PlacementKey.self] }, width: width) { index, width in
            subviews[index].sizeThatFits(ProposedViewSize(width: width, height: nil)).height
        }
        let total = heights.reduce(0, +) + spacing * CGFloat(max(heights.count - 1, 0))
        return CGSize(width: width, height: total)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        if let dragSlots, dragSlots.centers.isEmpty {
            let byID = Dictionary(uniqueKeysWithValues: subviews.map { ($0[WidgetIDKey.self], $0) })
            dragSlots.setCenters(dragSlots.candidates.map { candidate -> CGPoint? in
                guard let index = candidate.firstIndex(where: { $0.id == dragSlots.id }) else { return nil }
                let frames = frames(for: candidate.map(\.placement), width: bounds.width) { index, width in
                    byID[candidate[index].id]?.sizeThatFits(ProposedViewSize(width: width, height: nil)).height ?? 0
                }
                return frames[index].center
            })
        }
        let layoutFrames = frames(for: subviews.map { $0[PlacementKey.self] }, width: bounds.width) { index, width in
            subviews[index].sizeThatFits(ProposedViewSize(width: width, height: nil)).height
        }
        for (subview, frame) in zip(subviews, layoutFrames) {
            subview.place(
                at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY),
                proposal: ProposedViewSize(frame.size)
            )
        }
    }

    func frames(for places: [CGRect], width: CGFloat, measure: (Int, CGFloat) -> CGFloat) -> [CGRect] {
        let heights = rowHeights(places, width: width, measure: measure)
        let cell = cellWidth(width)
        var offsets: [CGFloat] = []
        var y: CGFloat = 0
        for height in heights {
            offsets.append(y)
            y += height + spacing
        }
        return places.map { place in
            let rows = Int(place.minY)..<Int(place.maxY)
            return CGRect(
                x: place.minX * (cell + spacing), y: offsets[Int(place.minY)],
                width: cell * place.width + spacing * (place.width - 1),
                height: rows.reduce(0) { $0 + heights[$1] } + spacing * (place.height - 1)
            )
        }
    }
}

// MARK: - Widgets

private struct WidgetView: View {
    @Environment(AppModel.self) private var model
    @State private var demoSchedule = PocketLaunch.demoHomeSchedule
    @State private var demoBookmarksReadFailed = PocketLaunch.demoHomeReadFailures
    let widget: PocketWidget
    let columns: Int
    @Binding var demoPersonalReadFailed: Bool
    var editing = false

    private var personalReadFailed: Bool { model.personalCalendar.readFailed || demoPersonalReadFailed }

    private func retryPersonalEvents() {
        model.personalCalendar.reload()
        demoPersonalReadFailed = false
    }

    private var isWide: Bool { widget.columns >= 4 }
    private var isShort: Bool { widget.rows == 1 }

    var body: some View {
        Group {
            switch widget.type {
            case "schedule":
                if widget.needsSignIn {
                    GuestHeroCard(compact: isShort)
                } else {
                    scheduleCard
                }
            case "weather":
                if let weather = widget.weather {
                    WeatherCard(weather: weather, wide: isWide, short: isShort)
                } else {
                    // Offline or not loaded yet: keep the widget's place instead of leaving a hole.
                    MetricPlaceholder(title: widget.title, failure: "暫時無法取得天氣", short: isShort)
                }
            case "youbike":
                if let station = widget.youBike {
                    YouBikeCard(station: station, wide: isWide, short: isShort)
                } else {
                    MetricPlaceholder(title: widget.title, failure: "暫時無法取得車位資訊", short: isShort)
                }
            case "countdown":
                if personalReadFailed, model.isPersonalCountdown(widget.id) {
                    HomeSurface(shape: HomeShape.metric, fill: PocketColor.surfaceLow, padding: 12) {
                        VStack(alignment: .leading, spacing: 0) {
                            Text("個人行程暫時無法讀取")
                                .font(.footnote)
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                            if !editing {
                                Button("重試", action: retryPersonalEvents)
                                .accessibilityIdentifier("home-retry-personal-event")
                            }
                        }
                    }
                } else {
                    CountdownCard(countdown: widget.countdown, wide: isWide, short: isShort)
                }
            case "alerts":
                HomeSection(title: widget.title) {
                    if widget.needsSignIn {
                        EmptyLine(text: "登入後顯示調課與成績更新")
                    } else if widget.alerts.isEmpty, model.live?.isLoadingPrivate == true {
                        HomeListSkeleton(label: "正在載入異動")
                    } else if widget.alerts.isEmpty {
                        EmptyLine(text: "目前沒有異動")
                    } else {
                        ForEach(Array(widget.alerts.enumerated()), id: \.element.id) { index, alert in
                            AlertRow(alert: alert)
                                .background(PocketColor.surfaceLow, in: HomeShape.segment(index, of: widget.alerts.count))
                        }
                    }
                } trailing: { EmptyView() }
            case "calendar":
                let events = personalReadFailed ? widget.events : HomeCalendarRows.rows(widget: widget, model: model)
                HomeSection(title: widget.title) {
                    if events.isEmpty, personalReadFailed {
                        EmptyView()
                    } else if events.isEmpty, model.isCalendarLoading {
                        HomeListSkeleton(label: "正在載入行程")
                    } else if events.isEmpty {
                        EmptyLine(text: "近期沒有行程")
                    } else {
                        ForEach(Array(events.enumerated()), id: \.element.id) { index, event in
                            EventTile(event: event)
                                .background(PocketColor.surfaceLow, in: HomeShape.segment(index, of: events.count))
                        }
                    }
                    if personalReadFailed {
                        EmptyLine(text: "暫時無法讀取個人行程")
                        if !editing {
                            Button("重試", action: retryPersonalEvents)
                                .frame(minHeight: 44)
                                .accessibilityIdentifier("home-retry-recent-events")
                        }
                    }
                } trailing: {
                    HStack(spacing: 12) {
                        HomeAddEventButton()
                            .disabled(personalReadFailed)
                        PocketMoreLink(value: PocketRoute.calendar)
                    }
                }
            case "announcements":
                HomeSection(title: widget.title) {
                    if model.account?.bookmarksReadFailed == true || demoBookmarksReadFailed {
                        if !editing {
                            Button("收藏讀取失敗，重試") {
                                model.account?.syncBookmarks(model.bookmarkedAnnouncementIds)
                                demoBookmarksReadFailed = false
                            }
                            .accessibilityIdentifier("home-retry-favorites")
                        }
                    }
                    if widget.announcements.isEmpty, model.live?.isLoadingPublic == true {
                        HomeListSkeleton(label: "正在載入公告")
                    } else if widget.announcements.isEmpty {
                        EmptyLine(text: "沒有未讀、置頂或收藏的公告")
                    } else {
                        ForEach(Array(widget.announcements.enumerated()), id: \.element.id) { index, item in
                            AnnouncementTile(item: item)
                                .background(PocketColor.surfaceLow, in: HomeShape.segment(index, of: widget.announcements.count))
                        }
                    }
                } trailing: { PocketMoreLink(value: PocketRoute.announcements) }
            default:
                EmptyView()
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("widget-\(widget.type)")
    }

    @ViewBuilder
    private var scheduleCard: some View {
        let clock = model.clock
        let report = model.account.flatMap { _ in
            PocketSchedules.shared.currentWeek(today: PortableLocalDate.companion.of(year: clock.year, month: clock.month, day: clock.day))
        }
        let hasReport = demoSchedule == "retained" || report != nil
        let status: HomeScheduleStatus? = switch demoSchedule {
        case "unpublished": .unpublished
        case "failed", "retained": .failed
        default: model.account?.homeScheduleStatus
        }
        if let hero = widget.hero, demoSchedule == nil || hasReport {
            VStack(alignment: .leading, spacing: 6) {
                scheduleNotes(status, hasReport: hasReport, isSemester: report?.scope == .semester)
                Button { model.select(.schedule) } label: { CourseHeroCard(hero: hero, compact: isShort) }
                    .buttonStyle(.plain)
                    .pocketHover()
            }
        } else {
            NoLessonCard(compact: isShort) {
                scheduleNotes(status, hasReport: hasReport, isSemester: report?.scope == .semester)
            }
        }
    }

    @ViewBuilder
    private func scheduleNotes(_ status: HomeScheduleStatus?, hasReport: Bool, isSemester: Bool) -> some View {
        if status != nil || isSemester {
            VStack(alignment: .leading, spacing: 6) {
                switch status {
                case .unpublished:
                    scheduleStatus(hasReport ? "學校尚未提供目標週課表，保留目前資料" : "學校尚未提供目標週課表")
                case .failed:
                    HStack {
                        scheduleStatus(hasReport ? "更新失敗，顯示上次課表" : "課表載入失敗", color: PocketColor.negative)
                        Spacer(minLength: 0)
                        Button("課表更新失敗，點擊重試", systemImage: "arrow.clockwise") {
                            if let live = model.account {
                                let choice = live.scheduleChoice
                                Task { await live.loadSchedule(classValue: choice.classValue, yearValue: choice.yearValue) }
                            }
                            demoSchedule = nil
                        }
                        .labelStyle(.iconOnly)
                        .frame(minWidth: 44, minHeight: 44)
                        .accessibilityIdentifier("home-retry-schedule")
                    }
                case nil: EmptyView()
                }
                if isSemester {
                    scheduleStatus("依學期固定安排，實際課程以週課表為準")
                }
            }
        }
    }

    private func scheduleStatus(_ message: String, color: Color = PocketColor.onSurfaceVariant) -> some View {
        Text(message)
            .font(.footnote)
            .foregroundStyle(color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

// MARK: - Home surfaces

/// Corner sets for the home page: the schedule hero, metric widgets and stacked list rows.
enum HomeShape {
    static let radius: CGFloat = 28
    static let hero = UnevenRoundedRectangle(topLeadingRadius: 32, bottomLeadingRadius: 12, bottomTrailingRadius: 32, topTrailingRadius: 32, style: .continuous)
    static let metric = UnevenRoundedRectangle(topLeadingRadius: 24, bottomLeadingRadius: 24, bottomTrailingRadius: 12, topTrailingRadius: 24, style: .continuous)

    /// One row of a stack of separate rows: the outer corners of the stack are round, the inner ones tight.
    static func segment(_ index: Int, of count: Int) -> UnevenRoundedRectangle {
        let outer: CGFloat = 22, inner: CGFloat = 6
        let top = index == 0 ? outer : inner
        let bottom = index == count - 1 ? outer : inner
        return UnevenRoundedRectangle(topLeadingRadius: top, bottomLeadingRadius: bottom, bottomTrailingRadius: bottom, topTrailingRadius: top, style: .continuous)
    }
}

/// A flat tonal home card.
private struct HomeSurface<S: Shape, Content: View>: View {
    let shape: S
    var fill: Color
    var padding: CGFloat = PocketMetrics.cardPadding
    @ViewBuilder var content: Content

    var body: some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(fill, in: shape)
            .contentShape(shape)
    }
}

enum HomeClock {
    static func weekday(_ clock: PocketClock) -> String {
        ["一", "二", "三", "四", "五", "六", "日"][(Int(clock.dayOfWeek) + 6) % 7]
    }
}

private struct HomeTime: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let clock: PocketClock
    let font: Font

    var body: some View {
        let minute = Int(clock.minuteOfDay)
        Text(String(format: "%02d:%02d", minute / 60, minute % 60))
            .font(font)
            .monospacedDigit()
            .foregroundStyle(PocketColor.primary)
            .contentTransition(reduceMotion ? .identity : .numericText(value: Double(minute)))
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.22), value: minute)
            .accessibilityLabel("\(minute / 60) 點 \(minute % 60) 分")
    }
}

private struct HomeDateHeader: View {
    let clock: PocketClock
    let isRefreshing: Bool

    var body: some View {
        HomeSurface(shape: .rect(cornerRadius: HomeShape.radius), fill: PocketColor.surfaceLow, padding: 16) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    time.fixedSize(horizontal: true, vertical: false)
                    Spacer(minLength: 0)
                    inlineDate.fixedSize(horizontal: true, vertical: false)
                }
                VStack(alignment: .leading, spacing: 4) {
                    time
                    ViewThatFits(in: .horizontal) {
                        inlineDate.fixedSize(horizontal: true, vertical: false)
                        VStack(alignment: .leading, spacing: 2) { date; weekday }
                    }
                }
            }
            .font(.subheadline.weight(.medium))
            .monospacedDigit()
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .overlay(alignment: .topTrailing) {
            if isRefreshing {
                ProgressView()
                    .controlSize(.mini)
                    .accessibilityLabel("更新中")
                    .padding(8)
            }
        }
    }

    private var time: some View {
        HomeTime(clock: clock, font: PocketFont.display(42, relativeTo: .largeTitle))
    }

    private var inlineDate: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) { date; weekday }
    }

    private var date: some View {
        datePart("\(clock.month) 月 \(clock.day) 日")
    }

    private var weekday: some View {
        datePart("星期\(HomeClock.weekday(clock))")
    }

    private func datePart(_ value: String) -> some View {
        Text(value)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .foregroundStyle(PocketColor.onSurfaceVariant)
    }
}

private struct HeroProgress: View {
    let value: Double

    var body: some View {
        Capsule()
            .fill(PocketColor.onPrimaryContainer.opacity(0.14))
            .overlay(alignment: .leading) {
                GeometryReader { proxy in
                    Capsule()
                        .fill(PocketColor.primary)
                        .frame(width: max(8, proxy.size.width * min(max(value, 0), 1)))
                }
            }
            .frame(height: 8)
            .accessibilityElement()
            .accessibilityLabel("本節進度")
            .accessibilityValue("\(Int((value * 100).rounded()))%")
    }
}

/// A list widget: the title sits above a stack of separate rows.
private struct HomeSection<Content: View, Trailing: View>: View {
    let title: String
    @ViewBuilder var content: Content
    @ViewBuilder var trailing: Trailing

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Text(title)
                    .font(PocketFont.display(21, relativeTo: .title3))
                    .foregroundStyle(PocketColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 8)
                trailing
            }
            .padding(.leading, 4)
            .frame(minHeight: 44)
            VStack(spacing: 3) { content }
        }
        .frame(maxHeight: .infinity, alignment: .top)
    }
}

private struct EmptyLine: View {
    let text: String

    var body: some View {
        HStack(spacing: 12) {
            Text(text)
                .font(.subheadline)
                .foregroundStyle(PocketColor.onSurfaceVariant)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(minHeight: 64)
        .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 22, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

private struct RowChevron: View {
    var body: some View {
        Image(systemName: "chevron.right")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(PocketColor.onSurfaceVariant)
            .accessibilityHidden(true)
    }
}

/// The date at the start of an event or announcement row.
private struct DateBadge: View {
    var top: String?
    let bottom: String
    var highlighted = false

    var body: some View {
        VStack(spacing: 0) {
            if let top {
                Text(top).font(.caption2.weight(.semibold))
            }
            Text(bottom)
                .font(top == nil ? .footnote.weight(.semibold) : PocketFont.display(18, relativeTo: .title3))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .foregroundStyle(highlighted ? PocketColor.onPrimary : PocketColor.onSurface)
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .padding(.horizontal, 4)
        .frame(width: 54, height: 48)
        .background(highlighted ? PocketColor.primary : PocketColor.surfaceHigh, in: .rect(cornerRadius: 14, style: .continuous))
    }
}

/// 「新增個人行程」 on the home calendar section.
private struct HomeAddEventButton: View {
    @Environment(AppModel.self) private var model
    @State private var request: PersonalEventEditor.Request?

    var body: some View {
        Button { request = .init(event: nil, day: model.now) } label: {
            Image(systemName: "plus")
                .font(.subheadline.weight(.semibold))
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
        .padding(.vertical, -12)
        .accessibilityLabel("新增個人行程")
            .disabled(model.personalCalendar.readFailed)
            .accessibilityIdentifier("home-add-event")
            .sheet(item: $request) { PersonalEventEditor(request: $0) }
    }
}

private struct EventTile: View {
    @Environment(AppModel.self) private var model
    @State private var selectedEvent: PocketEventDetail?
    @State private var personalItem: CalendarItem?
    @State private var editor: PersonalEventEditor.Request?
    let event: PocketEventRow

    var body: some View {
        Group {
            // Open the tapped event itself; fall back to the calendar when its detail is unavailable.
            if event.id.hasPrefix(CalendarItem.personalPrefix),
               let item = model.calendarItems.first(where: { $0.id == event.id }) {
                Button { personalItem = item } label: { row }
            } else if let detail = PocketAnnouncementFeed.shared.eventDetail(clock: model.clock, id: event.id) {
                Button { selectedEvent = detail } label: { row }
            } else {
                NavigationLink(value: PocketRoute.calendar) { row }
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .sheet(item: $selectedEvent) { CalendarEventSheet(detail: $0) }
        .sheet(item: $personalItem) { item in
            CalendarItemSheet(item: item) { event in
                personalItem = nil
                editor = .init(event: event, day: item.start)
            }
        }
        .sheet(item: $editor) { PersonalEventEditor(request: $0) }
    }

    private var row: some View {
        HStack(spacing: 14) {
            DateBadge(top: event.monthText, bottom: event.dayText, highlighted: event.isOngoing)
            VStack(alignment: .leading, spacing: 3) {
                Text(event.title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(PocketColor.onSurface)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                Text(event.subtitle)
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(event.isOngoing ? PocketColor.primary : PocketColor.onSurfaceVariant)
            }
            Spacer(minLength: 8)
            RowChevron()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(minHeight: 72)
        .contentShape(.rect)
    }
}

private struct AnnouncementTile: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let item: PocketAnnouncement

    var body: some View {
        NavigationLink(value: PocketRoute.announcement(item.id)) {
            HStack(spacing: 14) {
                DateBadge(bottom: item.shortDateText, highlighted: item.isUnread)
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.title)
                        .font(.body.weight(item.isUnread ? .semibold : .regular))
                        .foregroundStyle(PocketColor.onSurface)
                        .lineLimit(typeSize.isAccessibilitySize ? nil : 2)
                        .fixedSize(horizontal: false, vertical: typeSize.isAccessibilitySize)
                        .multilineTextAlignment(.leading)
                    HStack(spacing: 6) {
                        Text(item.unit)
                            .font(.footnote)
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .lineLimit(1)
                        if item.isUnread {
                            PocketChip(text: "未讀", foreground: PocketColor.negative, background: PocketColor.negative.opacity(0.14))
                                .accessibilityHidden(true)
                        }
                        if item.isPinned {
                            PocketChip(text: "置頂", foreground: PocketColor.onTertiaryContainer, background: PocketColor.tertiaryContainer)
                        }
                    }
                }
                Spacer(minLength: 8)
                if item.isBookmarked {
                    Image(systemName: "bookmark.fill")
                        .font(.footnote)
                        .foregroundStyle(PocketColor.primary)
                        .accessibilityLabel("已收藏")
                }
                RowChevron()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(minHeight: 72)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .pocketHover(radius: PocketMetrics.innerRadius)
        .accessibilityElement(children: .combine)
        .accessibilityValue(item.isUnread ? "未讀" : "")
        .accessibilityIdentifier("announcement-\(item.id)")
    }
}

private struct AlertRow: View {
    let alert: PocketAlertRow

    var body: some View {
        HStack(spacing: 14) {
            PocketIconTile(
                systemImage: alert.symbol, foreground: PocketColor.onTertiaryContainer,
                background: PocketColor.tertiaryContainer, size: 40
            )
            VStack(alignment: .leading, spacing: 2) {
                Text(alert.title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(PocketColor.onSurface)
                Text(alert.detail)
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(minHeight: 72)
        .accessibilityElement(children: .combine)
    }
}

/// Weather or YouBike before its data arrives: placeholder blocks while loading, then a retry.
private struct MetricPlaceholder: View {
    @Environment(AppModel.self) private var model
    let title: String
    let failure: String
    let short: Bool

    var body: some View {
        HomeSurface(shape: HomeShape.metric, fill: PocketColor.surfaceLow, padding: short ? 16 : PocketMetrics.cardPadding) {
            if model.live?.isLoadingPublic == true {
                VStack(alignment: .leading, spacing: 10) {
                    Text(title).font(.subheadline.weight(.semibold))
                    Text("23").font(PocketFont.display(short ? 24 : 40, relativeTo: .title))
                    if !short {
                        Spacer(minLength: 0)
                        Text("正在更新資料").font(.footnote)
                    }
                }
                .frame(maxHeight: .infinity, alignment: .top)
                .pocketPlaceholder("\(title)載入中")
            } else {
                let layout = short
                    ? AnyLayout(HStackLayout(alignment: .center, spacing: 8))
                    : AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                layout {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                        Text(failure)
                            .font(.subheadline)
                            .foregroundStyle(PocketColor.onSurface)
                    }
                    .accessibilityElement(children: .combine)
                    Spacer(minLength: 0)
                    Button {
                        Task { await model.refreshPublicData() }
                    } label: {
                        Label("重試", systemImage: "arrow.clockwise")
                            .font(.subheadline.weight(.semibold))
                            .frame(minHeight: 44)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(PocketColor.primary)
                }
                .frame(maxHeight: .infinity, alignment: .top)
            }
        }
    }
}

private struct HomeListSkeleton: View {
    let label: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("標題與摘要資訊").font(.body.weight(.medium))
            Text("更新日期").font(.footnote)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 16))
        .pocketPlaceholder(label)
    }
}

private struct WeatherFacts: View {
    let weather: PocketWeather

    var body: some View {
        ViewThatFits(in: .horizontal) {
            Text("\(weather.highText) / \(weather.lowText) · 降雨 \(weather.rainText)")
            VStack(alignment: .leading, spacing: 2) {
                Text("\(weather.highText) / \(weather.lowText)")
                Text("降雨 \(weather.rainText)")
            }
        }
        .font(.caption.weight(.medium))
        .monospacedDigit()
        .foregroundStyle(PocketColor.onSurfaceVariant)
        .lineLimit(1)
    }
}

private struct WeatherCard: View {
    let weather: PocketWeather
    let wide: Bool
    let short: Bool

    private var symbol: String {
        switch weather.kind {
        case .sunny: "sun.max.fill"
        case .partlyCloudy: "cloud.sun.fill"
        case .cloudy: "cloud.fill"
        case .rain: "cloud.rain.fill"
        default: "cloud.bolt.rain.fill"
        }
    }

    private var icon: some View {
        Image(systemName: symbol)
            .symbolRenderingMode(.multicolor)
            .font(.title2)
            .accessibilityHidden(true)
    }

    private var range: String { "\(weather.highText) / \(weather.lowText) · 降雨 \(weather.rainText)" }

    var body: some View {
        HomeSurface(shape: HomeShape.metric, fill: PocketColor.surfaceLow, padding: short ? 16 : PocketMetrics.cardPadding) {
            if short {
                HStack(spacing: 12) {
                    Text(weather.temperatureText)
                        .font(PocketFont.display(30, relativeTo: .title))
                        .foregroundStyle(PocketColor.onSurface)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(wide ? "\(weather.location) · \(weather.condition)" : weather.location)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurface)
                            .lineLimit(1)
                        Text(wide ? "\(range) · 體感 \(weather.apparentText)" : weather.condition)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    if wide { icon }
                }
                .frame(maxHeight: .infinity)
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    HStack {
                        Text(weather.location)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                        Spacer()
                        icon
                    }
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text(weather.temperatureText)
                            .font(PocketFont.display(44, relativeTo: .largeTitle))
                            .foregroundStyle(PocketColor.onSurface)
                        if wide {
                            Text("\(weather.condition) · 體感 \(weather.apparentText)")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(PocketColor.onSurface)
                        }
                    }
                    .padding(.top, 8)
                    if !wide {
                        Text(weather.condition)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(PocketColor.onSurface)
                    }
                    Spacer(minLength: 12)
                    WeatherFacts(weather: weather)
                }
                .frame(maxHeight: .infinity, alignment: .top)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(weather.location)天氣，\(weather.temperatureText)，\(weather.condition)，降雨機率 \(weather.rainText)")
    }
}

private struct CountdownCard: View {
    let countdown: PocketCountdown?
    let wide: Bool
    let short: Bool

    var body: some View {
        HomeSurface(shape: HomeShape.metric, fill: PocketColor.tertiaryContainer, padding: short ? 16 : PocketMetrics.cardPadding) {
            if let countdown {
                // As on Android: the value sits above the event name, the date only when there is room.
                VStack(alignment: .leading, spacing: short ? 4 : 8) {
                    value(countdown.label)
                    if !short { Spacer(minLength: 4) }
                    Text(countdown.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PocketColor.onTertiaryContainer)
                        .lineLimit(2)
                        .minimumScaleFactor(0.85)
                    if !short {
                        Text(countdown.dateText)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onTertiaryContainer.opacity(0.8))
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: short ? .leading : .topLeading)
            } else {
                Text("行程已不在行事曆中")
                    .font(.subheadline)
                    .foregroundStyle(PocketColor.onTertiaryContainer)
                    .frame(maxHeight: .infinity)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(countdown.map {
            // The label is a day count, or a word such as 進行中／今天 that cannot follow 還有.
            Int($0.label) != nil ? "距離\($0.title)還有 \($0.label) 天，\($0.dateText)" : "\($0.title)\($0.label)，\($0.dateText)"
        } ?? "倒數行程已不存在")
    }

    @ViewBuilder
    private func value(_ label: String) -> some View {
        if Int(label) != nil {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(label)
                    .font(PocketFont.display(short ? 30 : 44, relativeTo: short ? .title : .largeTitle))
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                Text("天").font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(PocketColor.onTertiaryContainer)
        } else {
            Text(label)
                .font(PocketFont.display(short ? 24 : 32, relativeTo: .title))
                .foregroundStyle(PocketColor.onTertiaryContainer)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
        }
    }
}

private struct YouBikeCard: View {
    let station: PocketYouBikeStation
    let wide: Bool
    let short: Bool

    var body: some View {
        HomeSurface(shape: HomeShape.metric, fill: PocketColor.surfaceLow, padding: short ? 16 : PocketMetrics.cardPadding) {
            if station.detailText == "暫停營運" {
                VStack(alignment: .leading, spacing: 4) {
                    Text(station.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                    Text(station.detailText)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(PocketColor.onSurface)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            } else if short {
                HStack(spacing: 12) {
                    PocketIconTile(systemImage: "bicycle", size: 40)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(station.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurface)
                            .lineLimit(1)
                        Text(wide ? "可借 \(station.bikesText) · 可還 \(station.docksText) · \(station.detailText)"
                            : "可借 \(station.bikesText) · 可還 \(station.docksText)")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxHeight: .infinity)
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    Label(station.name, systemImage: "bicycle")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .lineLimit(1)
                    HStack(alignment: .firstTextBaseline, spacing: 4) {
                        Text(station.bikesText)
                            .font(PocketFont.display(44, relativeTo: .largeTitle))
                            .foregroundStyle(PocketColor.onSurface)
                        Text("可借")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(PocketColor.onSurface)
                    }
                    .padding(.top, 8)
                    Spacer(minLength: 12)
                    // One fact per line so a narrow card never breaks in the middle of an item.
                    VStack(alignment: .leading, spacing: 1) {
                        Text("可還 \(station.docksText)")
                        Text(station.detailText)
                    }
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                }
                .frame(maxHeight: .infinity, alignment: .top)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(station.detailText == "暫停營運" ? "YouBike \(station.name)，暫停營運"
            : "YouBike \(station.name)，可借 \(station.bikesText) 輛，可還 \(station.docksText) 格")
    }
}
