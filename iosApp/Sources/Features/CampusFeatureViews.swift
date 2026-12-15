import PocketShared
import SwiftUI

// MARK: - Loaders

/// The school's list through the shared repository: its cached first page, the filter options
/// from the home page, and the epoch guards of `LiveDataController`.
@MainActor
struct LiveAnnouncementLoader: AnnouncementPageLoading {
    let live: LiveDataController

    func cachedFirstPage() async -> SchoolAnnouncementPage? { await live.cachedAnnouncementPage() }

    func page(_ index: Int, keyword: String, unitId: String, categoryId: String) async throws -> SchoolAnnouncementPage? {
        do {
            return try await live.announcementPage(index, keyword: keyword, unitId: unitId, categoryId: categoryId)
        } catch let error as PocketError where error.kind == .cancelled {
            throw CancellationError()
        }
    }

    func cachedFilters() async -> AnnouncementFilterOptions? { try? await live.announcementFilters(cached: true) }
    func filters() async throws -> AnnouncementFilterOptions { try await live.announcementFilters(cached: false) }
    func remember(_ items: [SchoolAnnouncement]) { live.rememberPagedAnnouncements(items) }
}

extension AppModel {
    func makeAnnouncementLoader() -> AnnouncementPageLoading {
        if usesLiveData, let live { return LiveAnnouncementLoader(live: live) }
        let defaults = UserDefaults.standard
        let delay = defaults.integer(forKey: "demoAnnouncementDelayMs")
        return DemoAnnouncementLoader(
            clock: { [weak self] in self?.clock ?? PocketClock(year: 2026, month: 1, day: 1, dayOfWeek: 1, minuteOfDay: 0) },
            failNextLoadMore: defaults.bool(forKey: "demoAnnouncementLoadMoreFailure"),
            failsFirstPage: defaults.bool(forKey: "demoAnnouncementFailure"),
            delay: .milliseconds(delay > 0 ? delay : 250)
        )
    }

    /// Opens [route] on top of the tab that is showing.
    func push(_ route: PocketRoute) {
        path(for: selectedTab).wrappedValue.append(route)
    }
}

private let fetchedTimeFormat: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "zh_Hant_TW")
    formatter.dateFormat = "M月d日 HH:mm"
    return formatter
}()

// MARK: - Announcements

struct AnnouncementNavigation {
    private(set) var selection: String?
    private(set) var showsSplit = false

    static func usesSplit(contentWidth: CGFloat, isRegular: Bool, isAccessibility: Bool) -> Bool {
        isRegular && contentWidth >= 780 && !isAccessibility
    }

    mutating func select(_ id: String?, in path: [PocketRoute]) -> [PocketRoute] {
        selection = id
        guard !showsSplit, let id else { return path }
        return path + [.compactAnnouncement(id)]
    }

    mutating func resize(showsSplit: Bool, in path: [PocketRoute]) -> [PocketRoute] {
        self.showsSplit = showsSplit
        switch path.last {
        case .compactAnnouncement where showsSplit: return Array(path.dropLast())
        case .announcements where !showsSplit:
            guard let selection else { return path }
            return path + [.compactAnnouncement(selection)]
        default: return path
        }
    }

    mutating func pathChanged(from previous: [PocketRoute], to current: [PocketRoute]) {
        if !current.contains(.announcements) {
            self = AnnouncementNavigation()
        } else if !showsSplit, case .compactAnnouncement = previous.last,
                  previous.last != current.last {
            selection = nil
        }
    }
}

struct AnnouncementContentWidth: ViewModifier {
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicType
    @State private var width: CGFloat = 0
    let onLayout: (Bool) -> Void

    private var showsSplit: Bool {
        AnnouncementNavigation.usesSplit(
            contentWidth: width, isRegular: sizeClass == .regular, isAccessibility: dynamicType.isAccessibilitySize
        )
    }

    func body(content: Content) -> some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            .onChange(of: width > 0 ? showsSplit : nil) { _, showsSplit in
                if let showsSplit { onLayout(showsSplit) }
            }
    }
}

struct AdaptiveAnnouncementView: View {
    @Environment(AppModel.self) private var model
    @State private var directSelection: String?
    @State private var directShowsSplit = false
    @State private var browsing = AnnouncementBrowseState()
    private let tab: PocketTab
    private let initialSelection: String?
    private let source: AnnouncementZoomSource?

    private var showsSplit: Bool {
        initialSelection == nil ? model.announcementNavigation(for: tab).showsSplit : directShowsSplit
    }

    private var selection: Binding<String?> {
        if initialSelection != nil { return $directSelection }
        return Binding(get: { model.announcementNavigation(for: tab).selection }, set: { model.selectAnnouncement($0, in: tab) })
    }

    init(tab: PocketTab, initialSelection: String? = nil, source: AnnouncementZoomSource? = nil) {
        self.tab = tab
        self.initialSelection = initialSelection
        self.source = source
        _directSelection = State(initialValue: initialSelection)
    }

    var body: some View {
        ZStack {
            if showsSplit {
                AnnouncementSplitView(selection: selection, browsing: browsing)
                    .toolbar(.hidden, for: .navigationBar)
            } else if let initialSelection {
                let id = directSelection ?? initialSelection
                AnnouncementDetailView(id: id)
                    .id(id)
                    .modifier(AnnouncementZoom(destination: id, source: id == initialSelection ? source : nil))
            } else {
                AnnouncementListView(selection: selection, startsFeed: false, browsing: browsing)
            }
        }
        .modifier(AnnouncementContentWidth { showsSplit in
            if initialSelection == nil {
                model.resizeAnnouncements(showsSplit: showsSplit, visibleRoute: .announcements, in: tab)
            } else {
                directShowsSplit = showsSplit
            }
        })
        .task(id: initialSelection == nil || showsSplit || browsing.feed != nil) {
            guard initialSelection == nil || showsSplit || browsing.feed != nil else { return }
            let feed = browsing.feed ?? model.makeAnnouncementListFeed()
            browsing.feed = feed
            await feed.start()
        }
    }
}

private struct AnnouncementSplitView: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var selection: String?
    let browsing: AnnouncementBrowseState

    var body: some View {
        NavigationSplitView(columnVisibility: .constant(.all)) {
            AnnouncementListView(selection: $selection, onBack: { dismiss() }, startsFeed: false, browsing: browsing)
                .background(PocketColor.background)
                .navigationSplitViewColumnWidth(min: 300, ideal: 350, max: 420)
                .toolbar(removing: .sidebarToggle)
        } detail: {
            Group {
                if let selection {
                    AnnouncementDetailView(id: selection, showsNavigationTitle: true)
                        .id(selection)
                } else {
                    ContentUnavailableView("選擇一則公告", systemImage: "megaphone")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(PocketColor.background)
                }
            }
            .toolbar(removing: .sidebarToggle)
        }
        .navigationSplitViewStyle(.balanced)
    }
}

@MainActor @Observable
final class AnnouncementBrowseState {
    var feed: AnnouncementFeed?
    var query = ""
    var filter: PocketAnnouncementFilter = .all
}

private extension AppModel {
    func makeAnnouncementListFeed() -> AnnouncementFeed {
        AnnouncementFeed(loader: makeAnnouncementLoader(), unreadIds: { [self] in
            await syncUnread()
            return unreadAnnouncementIds
        })
    }
}

@MainActor
private final class AnnouncementListScroll {
    weak var view: UIView?
    private var savedOffset: CGFloat?

    private var scrollView: UICollectionView? {
        var parent = view?.superview
        while let current = parent {
            if let list = collection(in: current) { return list }
            parent = current.superview
        }
        return nil
    }

    private func collection(in view: UIView) -> UICollectionView? {
        if let list = view as? UICollectionView { return list }
        for child in view.subviews {
            if let list = collection(in: child) { return list }
        }
        return nil
    }

    func save() {
        guard let scrollView else { return }
        savedOffset = scrollView.contentOffset.y + scrollView.adjustedContentInset.top
    }

    func restore() {
        guard let offset = savedOffset else { return }
        savedOffset = nil
        var responder: UIResponder? = view
        while let current = responder {
            if let controller = current as? UIViewController, let transition = controller.transitionCoordinator,
               transition.animate(alongsideTransition: nil, completion: { [weak self] context in
                   if !context.isCancelled { self?.restore(offset) }
               }) { return }
            responder = current.next
        }
        Task { @MainActor [weak self] in self?.restore(offset) }
    }

    private func restore(_ offset: CGFloat) {
        guard let scrollView else { return }
        let inset = scrollView.adjustedContentInset
        let top = -inset.top
        let bottom = max(top, scrollView.contentSize.height - scrollView.bounds.height + inset.bottom)
        scrollView.setContentOffset(CGPoint(x: scrollView.contentOffset.x, y: min(bottom, max(top, offset - inset.top))), animated: false)
    }
}

private struct AnnouncementListScrollProbe: UIViewRepresentable {
    let scroll: AnnouncementListScroll

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        scroll.view = view
    }
}

struct AnnouncementListView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.announcementZoom) private var announcementZoom
    @Namespace private var unreadRotor
    var selection: Binding<String?>? = nil
    /// Set in the iPad split view, whose trailing sidebar items sit under the floating tab bar.
    var onBack: (() -> Void)? = nil
    var startsFeed = true
    @State var browsing = AnnouncementBrowseState()
    @State private var showingFilters = false
    @State private var scrollRequest = 0
    @State private var animatesScroll = false
    @State private var rowInset = PocketMetrics.screenPadding
    @State private var browserTick = 0
    @State private var isAtTop = true
    @State private var isScrolling = false
    @State private var showsBackToTop = false
    @State private var listedIds: Set<String> = []
    /// Unread set the order was taken from; refreshed when the list changes, not when a row is read.
    @State private var orderingUnread: Set<String>?
    @State private var bookmarkTick = 0
    @State private var readAllTick = 0
    @State private var listScroll = AnnouncementListScroll()
    @AccessibilityFocusState(for: .voiceOver) private var focusedAnnouncement: String?

    private static let topId = "announcements-top"
    private var query: String { browsing.query }
    private var filter: PocketAnnouncementFilter { browsing.filter }

    var body: some View {
        @Bindable var browsing = browsing
        let feed = browsing.feed ?? model.makeAnnouncementListFeed()
        let firstPage = PocketCampusStore.shared.announcements(
            clock: model.clock, category: "全部", query: "", filter: .all,
            unreadIds: model.unreadAnnouncementIds, bookmarkedIds: model.bookmarkedAnnouncementIds
        )
        // With a unit or category filter the unread list holds only the filtered results; so does the count.
        let unread = AnnouncementFeed.unreadCount(
            (feed.hasFilters ? [] : firstPage.map(\.id)) + feed.items.map(\.id), unreadIds: model.unreadAnnouncementIds
        )
        let rows = rows(feed)
        ScrollViewReader { proxy in
            List {
                if dynamicType.isAccessibilitySize {
                    Color.clear.frame(height: 0)
                        .listRowInsets(EdgeInsets())
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)
                        .accessibilityHidden(true)
                        .id(Self.topId)
                }
                Group {
                    if !dynamicType.isAccessibilitySize {
                        filterPicker(unread: unread).id(Self.topId)
                    }

                    statusChips(feed)
                    if let notice = feed.noticeMessage {
                        noticeBanner(notice, feed: feed)
                    }
                    content(feed, rows: rows)
                }
                .listRowSeparator(.hidden)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 4, leading: rowInset, bottom: 4, trailing: rowInset))
            }
            .listStyle(.plain)
            .background {
                if selection != nil && onBack == nil { AnnouncementListScrollProbe(scroll: listScroll) }
            }
            .scrollContentBackground(.hidden)
            .accessibilityRotor("未讀") {
                ForEach(rows.filter(\.isUnread), id: \.id) { item in
                    AccessibilityRotorEntry(Text(item.title), id: item.id, in: unreadRotor)
                }
            }
            .environment(\.defaultMinListRowHeight, 1)
            .onChange(of: scrollRequest) {
                // Scroll after this update, once the rows of a new filter or search are in the list.
                Task { @MainActor in
                    withAnimation(reduceMotion || !animatesScroll ? nil : .smooth) { proxy.scrollTo(Self.topId, anchor: .top) }
                }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
            rowInset = max(PocketMetrics.screenPadding, (width - PocketMetrics.regularContentWidth) / 2)
        }
        .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, offset in
            isAtTop = offset < 8
            let shows = offset > 600
            if shows != showsBackToTop {
                withAnimation(reduceMotion ? nil : .snappy) { showsBackToTop = shows }
            }
        }
        .onScrollPhaseChange { _, phase in isScrolling = phase.isScrolling }
        // A row found on a later page can move to the top. Keep it in view only when the
        // reader is resting at the top; otherwise the scroll position keeps the row they were reading.
        // Every load or refresh re-sorts with the current unread set; reading a row alone does not.
        .onChange(of: feed.listRevision, initial: true) {
            let unread = model.unreadAnnouncementIds
            orderingUnread = unread
            let ids = Set(feed.items.map(\.id))
            defer { listedIds = ids }
            let listed = PocketAnnouncementFeed.shared.rows(items: feed.items, unreadIds: unread, bookmarkedIds: [])
            let first = AnnouncementFeed.ordered(listed, unreadIds: unread, bookmarkedIds: model.bookmarkedAnnouncementIds).first?.id
            // Android #278: the first load and cached rows that land above the first row keep the list
            // at the top too.
            guard filter == .all, let first, listedIds.isEmpty || !listedIds.contains(first),
                  listedIds.isSubset(of: ids), isAtTop, !isScrolling else { return }
            scrollToTop()
        }
        .overlay(alignment: .bottomTrailing) {
            if filter == .all, showsBackToTop {
                Button {
                    scrollToTop(animated: true)
                } label: {
                    Label("回到頂端", systemImage: "chevron.up")
                        .labelStyle(.iconOnly)
                        .font(.title3.weight(.semibold))
                        .frame(width: 52, height: 52)
                }
                .buttonStyle(.plain)
                .foregroundStyle(PocketColor.onSecondaryContainer)
                .background(PocketColor.secondaryContainer, in: .circle)
                .pocketGlass(in: Circle(), interactive: true)
                .shadow(color: .black.opacity(0.16), radius: 8, y: 2)
                .padding(20)
                .transition(.scale(scale: 0.6).combined(with: .opacity))
                .accessibilityIdentifier("announcements-top")
            }
        }
        .refreshable { await refresh(feed) }
        .safeAreaInset(edge: .top, spacing: 0) {
            if dynamicType.isAccessibilitySize {
                filterPicker(unread: unread)
                    .padding(.horizontal, rowInset)
                    .padding(.vertical, 4)
                    .frame(maxWidth: .infinity)
                    .background(PocketColor.background)
            }
        }
        .searchable(text: $browsing.query, placement: .navigationBarDrawer(displayMode: .always), prompt: "搜尋公告")
        .onChange(of: query) { _, text in feed.search(text) }
        .onChange(of: feed.searchQuery) { scrollToTop() }
        .onChange(of: feed.unitId) { scrollToTop() }
        .onChange(of: feed.categoryId) { scrollToTop() }
        .onChange(of: filter) {
            scrollToTop()
            PocketVoiceOver.results(rows.count)
            focusedAnnouncement = rows.first?.id
        }
        .onChange(of: feed.resultRevision) {
            if let error = feed.errorMessage {
                PocketVoiceOver.announce(error)
            } else if !feed.isRefreshing, !feed.searchQuery.isEmpty || feed.hasFilters {
                // Keep focus in the search field while typing.
                PocketVoiceOver.results(rows.count)
            }
        }
        .onChange(of: feed.loadMoreError) { _, error in
            if let error { PocketVoiceOver.announce(error) }
        }
        .sensoryFeedback(.selection, trigger: filter)
        .sensoryFeedback(.impact(weight: .light), trigger: bookmarkTick)
        .sensoryFeedback(.success, trigger: readAllTick)
        .sensoryFeedback(.impact(weight: .light), trigger: browserTick)
        .navigationTitle("公告")
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            if let onBack {
                ToolbarItemGroup(placement: .topBarLeading) {
                    Button("返回", systemImage: "chevron.backward", action: onBack)
                        .labelStyle(.iconOnly)
                        .accessibilityIdentifier("BackButton")
                    menu(feed, unread: unread)
                }
            } else {
                ToolbarItem(placement: .topBarTrailing) { menu(feed, unread: unread) }
            }
        }
        .sheet(isPresented: $showingFilters) {
            AnnouncementFilterSheet(feed: feed)
        }
        .task {
            guard startsFeed else { return }
            if browsing.feed == nil { browsing.feed = feed }
            await feed.start()
        }
        .onDisappear { feed.cancelSearch() }
        .onAppear { listScroll.restore() }
    }

    private func filterPicker(unread: Int) -> some View {
        @Bindable var browsing = browsing
        let picker = Picker("顯示", selection: $browsing.filter) {
            Text("全部").tag(PocketAnnouncementFilter.all)
            Text(unread > 0 ? "未讀 \(unread)" : "未讀").tag(PocketAnnouncementFilter.unread)
            Text("收藏").tag(PocketAnnouncementFilter.bookmarked)
        }
        return Group {
            if dynamicType.isAccessibilitySize {
                picker.pickerStyle(.menu)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                picker.pickerStyle(.segmented)
            }
        }
        .accessibilityIdentifier("announcement-filter")
    }

    private func refresh(_ feed: AnnouncementFeed) async {
        await feed.refresh()
        guard !Task.isCancelled, feed.errorMessage == nil else { return }
        PocketVoiceOver.announce(feed.noticeMessage ?? "已更新")
    }

    private func scrollToTop(animated: Bool = false) {
        animatesScroll = animated
        scrollRequest += 1
    }

    private func openInBrowser(_ item: PocketAnnouncement, feed: AnnouncementFeed) {
        let external = AnnouncementFeed.externalLink(
            id: item.id, loaded: feed.items, saved: model.usesLiveData ? PocketLive.shared.savedAnnouncements : []
        )
        browserTick += 1
        if let external {
            // As on Android, opening a link announcement counts as reading it; the school-page fallback does not.
            openURL(external) { accepted in if accepted { model.markAnnouncementRead(item.id) } }
        } else if let url = AnnouncementFeed.browserURL(id: item.id, externalUrl: nil) {
            openURL(url)
        }
    }

    private func toggleBookmark(_ item: PocketAnnouncement) {
        if item.isBookmarked { model.bookmarkedAnnouncementIds.remove(item.id) } else { model.bookmarkedAnnouncementIds.insert(item.id) }
        bookmarkTick += 1
    }

    private func menu(_ feed: AnnouncementFeed, unread: Int) -> some View {
        let bookmarks = model.bookmarkedAnnouncementIds.count
        return Menu {
            Button("全部已讀", systemImage: "checkmark.circle") {
                model.unreadAnnouncementIds = []
                orderingUnread = []
                readAllTick += 1
                scrollToTop()
            }
            .disabled(model.unreadAnnouncementIds.isEmpty)
            .accessibilityIdentifier("announcements-read-all")
            Button(bookmarks > 0 ? "已收藏公告（\(bookmarks)）" : "已收藏公告", systemImage: "bookmark") { browsing.filter = .bookmarked }
                .accessibilityIdentifier("announcements-bookmarks")
            Button(feed.hasFilters ? "篩選公告（已套用）" : "篩選公告", systemImage: "line.3.horizontal.decrease.circle") {
                showingFilters = true
            }
            .accessibilityIdentifier("announcements-filters")
            Button("公告更新提醒", systemImage: "bell.badge") { model.push(.announcementReminders) }
                .accessibilityIdentifier("announcements-reminders")
        } label: {
            Label("更多選項", systemImage: "ellipsis.circle")
        }
        .accessibilityIdentifier("announcements-menu")
    }

    private func openSchoolWebsite() {
        if let url = URL(string: PocketAnnouncementFeed.shared.SCHOOL_ANNOUNCEMENTS_URL) { openURL(url) }
    }

    /// Search and filters stay visible and clearable while the toolbar search field is collapsed.
    @ViewBuilder
    private func statusChips(_ feed: AnnouncementFeed) -> some View {
        let searching = filter == .all && !feed.searchQuery.isEmpty
        let filtered = filter == .all && feed.hasFilters
        if searching || filtered {
            BadgeFlowLayout(spacing: 8) {
                if searching {
                    clearChip("搜尋：\(feed.searchQuery)", systemImage: "magnifyingglass") { browsing.query = "" }
                        .accessibilityLabel("清除搜尋：\(feed.searchQuery)")
                        .accessibilityIdentifier("announcements-clear-search")
                }
                if filtered {
                    clearChip("已套用公告篩選 · 清除", systemImage: "line.3.horizontal.decrease") {
                        Task { await feed.clearFilters() }
                    }
                    .accessibilityIdentifier("announcements-clear-filters")
                }
            }
        }
    }

    private func clearChip(_ text: String, systemImage: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: systemImage).accessibilityHidden(true)
                Text(text).lineLimit(2)
                Image(systemName: "xmark.circle.fill").accessibilityHidden(true)
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PocketColor.onPrimaryContainer)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .frame(minHeight: 40)
            .background(PocketColor.primaryContainer, in: .capsule)
            .contentShape(.capsule)
        }
        .buttonStyle(.plain)
    }

    private func noticeBanner(_ notice: String, feed: AnnouncementFeed) -> some View {
        let time = feed.lastUpdatedAt.map { "（上次取得：\(fetchedTimeFormat.string(from: $0))）" } ?? ""
        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: "wifi.exclamationmark").accessibilityHidden(true)
            Text(notice + time).frame(maxWidth: .infinity, alignment: .leading)
            Button("關閉", systemImage: "xmark") { feed.noticeMessage = nil }
                .labelStyle(.iconOnly)
        }
        .font(.footnote)
        .foregroundStyle(PocketColor.onSurface)
        .padding(12)
        .background(PocketColor.surfaceHigh, in: .rect(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func content(_ feed: AnnouncementFeed, rows: [PocketAnnouncement]) -> some View {
        if filter == .all, feed.isInitialLoading, feed.items.isEmpty, rows.isEmpty {
            AnnouncementSkeleton()
        } else if filter == .all, let error = feed.errorMessage {
            ContentUnavailableView {
                Label(feed.searchQuery.isEmpty ? "暫時無法取得學校消息" : "暫時無法搜尋公告", systemImage: "wifi.exclamationmark")
            } description: {
                Text(error == AnnouncementFeed.initialFailure ? "請檢查網路連線後重新整理，或前往學校網站查看。" : error)
            } actions: {
                Button("重新整理", systemImage: "arrow.clockwise") { Task { await refresh(feed) } }
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("announcements-retry")
                Button("前往學校網站", systemImage: "safari") { openSchoolWebsite() }
                    .buttonStyle(.bordered)
            }
            .padding(.vertical, 24)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
            .padding(.top, 8)
            // Saved bookmarks stay readable while the school cannot be reached.
            announcementRows(rows, feed: feed)
        } else if rows.isEmpty {
            emptyState(feed)
        } else {
            PocketTipView(tip: .announcementSwipe)
            announcementRows(rows, feed: feed)
            if filter == .all { footer(feed) }
        }
    }

    private func announcementRows(_ rows: [PocketAnnouncement], feed: AnnouncementFeed) -> some View {
        ForEach(Array(rows.enumerated()), id: \.element.id) { index, item in
            let bookmarkLabel = item.isBookmarked ? "取消收藏" : "收藏公告"
            let bookmarkSymbol = item.isBookmarked ? "bookmark.slash" : "bookmark"
            let isPinned = model.campusPinnedAnnouncementId == item.id
            let pinTitle = isPinned ? "取消置頂" : "置頂到校園"
            let isSelected = onBack != nil && selection?.wrappedValue == item.id
            Button {
                if let selection {
                    if onBack == nil { listScroll.save() }
                    selection.wrappedValue = item.id
                } else {
                    model.push(.announcement(item.id, source: .feed))
                }
            } label: {
                AnnouncementCardRow(item: item, query: filter == .all ? feed.searchQuery : "")
                    .overlay {
                        if isSelected {
                            RoundedRectangle(cornerRadius: PocketMetrics.cardRadius)
                                .strokeBorder(PocketColor.primary, lineWidth: 2)
                                .allowsHitTesting(false)
                        }
                    }
                    .announcementZoomSource(item.id, source: .feed, in: selection == nil ? announcementZoom : nil)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityRotorEntry(id: item.id, in: unreadRotor)
            .accessibilityAddTraits(isSelected ? .isSelected : [])
            .accessibilityValue(item.isUnread ? "未讀" : "")
            .accessibilityIdentifier("announcement-\(item.id)")
            .accessibilityFocused($focusedAnnouncement, equals: item.id)
            .accessibilityAction(named: Text(bookmarkLabel)) { toggleBookmark(item) }
            .accessibilityAction(named: Text(pinTitle)) { toggleCampusPin(item.id) }
            .accessibilityAction(named: Text("在瀏覽器開啟")) { openInBrowser(item, feed: feed) }
            .swipeActions(edge: .leading, allowsFullSwipe: true) {
                Button("在瀏覽器開啟", systemImage: "arrow.up.right") { openInBrowser(item, feed: feed) }
                    .tint(PocketColor.tertiary)
            }
            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                Button(bookmarkLabel, systemImage: bookmarkSymbol) {
                    toggleBookmark(item)
                    PocketTip.announcementSwipe.performed()
                }
                    .tint(PocketColor.primary)
                Button(pinTitle, systemImage: isPinned ? "pin.slash" : "pin") {
                    toggleCampusPin(item.id)
                    PocketTip.announcementSwipe.performed()
                }
                .tint(PocketColor.onSecondaryContainer)
                if item.isUnread {
                    Button("標為已讀", systemImage: "checkmark.circle") {
                        model.markAnnouncementRead(item.id)
                        PocketTip.announcementSwipe.performed()
                    }
                    .tint(PocketColor.tertiary)
                }
            }
            .contextMenu {
                Button(bookmarkLabel, systemImage: bookmarkSymbol) { toggleBookmark(item) }
                Button("在瀏覽器開啟", systemImage: "safari") { openInBrowser(item, feed: feed) }
                if item.isUnread {
                    Button("標為已讀", systemImage: "checkmark.circle") { model.markAnnouncementRead(item.id) }
                }
            }
            .onAppear {
                if filter == .all, index >= rows.count - 3 { Task { await feed.loadMore() } }
            }
        }
    }

    private func toggleCampusPin(_ id: String) {
        if model.campusPinnedAnnouncementId == id {
            model.removeCampusPin(id)
        } else {
            model.bookmarkedAnnouncementIds.insert(id)
            model.pinToCampus(id)
        }
    }

    private func emptyState(_ feed: AnnouncementFeed) -> some View {
        ContentUnavailableView {
            Label(emptyTitle(feed), systemImage: emptySymbol(feed))
        } description: {
            if let detail = emptyDetail(feed) { Text(detail) }
        } actions: {
            switch filter {
            case .unread, .bookmarked:
                if query.isEmpty {
                    Button("查看全部公告") { browsing.filter = .all }.buttonStyle(.bordered)
                }
            default:
                if feed.hasFilters {
                    Button("清除篩選") { Task { await feed.clearFilters() } }.buttonStyle(.borderedProminent)
                } else if !feed.searchQuery.isEmpty {
                    Button("清除搜尋") { browsing.query = "" }.buttonStyle(.borderedProminent)
                } else {
                    Button("重新整理", systemImage: "arrow.clockwise") { Task { await refresh(feed) } }.buttonStyle(.borderedProminent)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 32)
    }

    private func emptySymbol(_ feed: AnnouncementFeed) -> String {
        switch filter {
        case .bookmarked: return query.isEmpty ? "bookmark" : "magnifyingglass"
        case .unread: return query.isEmpty ? "checkmark.circle" : "magnifyingglass"
        default: return feed.searchQuery.isEmpty && !feed.hasFilters ? "tray" : "magnifyingglass"
        }
    }

    @ViewBuilder
    private func footer(_ feed: AnnouncementFeed) -> some View {
        Group {
            if feed.isInitialLoading || feed.isLoadingMore {
                AnnouncementSkeleton(count: 1, label: "正在載入更多消息")
            } else if let error = feed.loadMoreError {
                VStack(spacing: 10) {
                    Text(error)
                    Button("再試一次", systemImage: "arrow.clockwise") { Task { await feed.loadMore(retrying: true) } }
                        .buttonStyle(.bordered)
                        .tint(PocketColor.primary)
                        .accessibilityIdentifier("announcements-load-more-retry")
                }
            } else if !feed.hasMore {
                Text("\(Image(systemName: "checkmark")) 已載入全部消息")
                    .accessibilityLabel("已載入全部消息")
                    .accessibilityIdentifier("announcements-end")
            } else {
                Color.clear.frame(height: 1)
            }
        }
        .font(.footnote)
        .foregroundStyle(PocketColor.onSurfaceVariant)
        .frame(maxWidth: .infinity, minHeight: 56)
        // A short first page never scrolls, so the footer itself asks for the next one.
        .task(id: feed.items.count) { await feed.loadMore() }
    }

    private func rows(_ feed: AnnouncementFeed) -> [PocketAnnouncement] {
        let unread = model.unreadAnnouncementIds
        let bookmarks = model.bookmarkedAnnouncementIds
        let store = PocketAnnouncementFeed.shared
        switch filter {
        case .bookmarked:
            return store.bookmarks(clock: model.clock, loaded: feed.items, unreadIds: unread, bookmarkedIds: bookmarks)
                .filter { matches($0) }
        case .unread:
            let known = PocketDataSourceItems.known(feed.items, clock: model.clock)
            return AnnouncementFeed.ordered(store.rows(items: known, unreadIds: unread, bookmarkedIds: bookmarks), unreadIds: unread)
                .filter { $0.isUnread && matches($0) }
        default:
            var rows = store.rows(items: feed.items, unreadIds: unread, bookmarkedIds: bookmarks)
            // Like Android, the unfiltered list also lists saved bookmarks its loaded pages do not reach.
            if feed.searchQuery.isEmpty, !feed.hasFilters {
                let saved = store.bookmarks(clock: model.clock, loaded: feed.items, unreadIds: unread, bookmarkedIds: bookmarks)
                rows = AnnouncementFeed.withBookmarks(rows, fallbacks: saved)
            }
            return AnnouncementFeed.ordered(rows, unreadIds: orderingUnread ?? unread, bookmarkedIds: bookmarks)
        }
    }

    /// Unread and bookmarked are local views of what is loaded, so the search narrows them locally.
    private func matches(_ item: PocketAnnouncement) -> Bool {
        let words = query.lowercased().split(whereSeparator: \.isWhitespace)
        let text = "\(item.title) \(item.unit) \(item.category)".lowercased()
        return words.allSatisfy { text.contains($0) }
    }

    private func emptyTitle(_ feed: AnnouncementFeed) -> String {
        switch filter {
        case .unread: return query.isEmpty ? "沒有未讀公告" : "找不到符合的公告"
        case .bookmarked: return query.isEmpty ? "還沒有收藏" : "找不到符合的公告"
        default:
            if !feed.searchQuery.isEmpty { return "找不到符合「\(feed.searchQuery)」的公告" }
            if feed.hasFilters { return "找不到符合篩選條件的公告" }
            return "目前沒有最新消息"
        }
    }

    private func emptyDetail(_ feed: AnnouncementFeed) -> String? {
        switch filter {
        case .bookmarked, .unread: return query.isEmpty ? nil : "試試其他關鍵字。"
        default: return feed.searchQuery.isEmpty && !feed.hasFilters ? nil : "請嘗試其他關鍵字或篩選條件。"
        }
    }
}

/// One announcement in the list: status badges and the date above an emphasised title, with a bookmark
/// mark when saved, the iOS counterpart of Android's `AnnouncementCard`. Actions live in swipe actions,
/// the context menu and the VoiceOver actions those provide.
struct AnnouncementCardRow: View {
    @Environment(\.dynamicTypeSize) private var dynamicType
    let item: PocketAnnouncement
    var query = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 8) {
                BadgeFlowLayout(spacing: 6) {
                    if item.isUnread { AnnouncementBadge(text: "未讀", style: .unread) }
                    if item.isPinned { AnnouncementBadge(text: "置頂", style: .emphasized) }
                    if query.isEmpty, !item.category.isEmpty { AnnouncementBadge(text: item.category) }
                    Text(query.isEmpty || item.unit.isEmpty ? item.dateText : "\(item.dateText) · \(item.unit)")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .padding(.vertical, 3)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if item.isBookmarked {
                    Image(systemName: "bookmark.fill")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.primary)
                        .padding(.top, 3)
                        .accessibilityLabel("已收藏")
                }
            }
            Text(campusSearchTitle(item.title, query: query))
                .font(query.isEmpty ? .headline : .body)
                .foregroundStyle(PocketColor.onSurface)
                .lineLimit(dynamicType.isAccessibilitySize ? nil : 3)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            if query.isEmpty, !item.unit.isEmpty {
                Text(item.unit)
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 20, style: .continuous))
        .contentShape(.rect(cornerRadius: 20, style: .continuous))
    }
}

func campusSearchTitle(_ title: String, query: String) -> AttributedString {
    var result = AttributedString(title)
    for term in query.split(whereSeparator: \.isWhitespace) {
        var remaining = title.startIndex..<title.endIndex
        while let match = title.range(of: term, options: .caseInsensitive, range: remaining) {
            if let start = AttributedString.Index(match.lowerBound, within: result),
               let end = AttributedString.Index(match.upperBound, within: result) {
                result[start..<end].inlinePresentationIntent = .stronglyEmphasized
            }
            remaining = match.upperBound..<title.endIndex
        }
    }
    return result
}

struct AnnouncementBadge: View {
    enum Style { case plain, emphasized, unread }
    let text: String
    var systemImage: String?
    var style: Style = .plain

    var body: some View {
        HStack(spacing: 3) {
            if let systemImage { Image(systemName: systemImage).imageScale(.small).accessibilityHidden(true) }
            Text(text)
        }
        .font(.caption.weight(.semibold))
        .lineLimit(1)
        .foregroundStyle(foreground)
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(background, in: .rect(cornerRadius: 8, style: .continuous))
    }

    private var foreground: Color {
        switch style {
        case .unread: PocketColor.negative
        case .emphasized: PocketColor.onSecondaryContainer
        case .plain: PocketColor.onSurfaceVariant
        }
    }

    private var background: Color {
        switch style {
        case .unread: PocketColor.negative.opacity(0.14)
        case .emphasized: PocketColor.secondaryContainer
        case .plain: PocketColor.surfaceHigh
        }
    }
}

/// Lays badges out in rows, wrapping when the width (or a large text size) runs out.
struct BadgeFlowLayout: Layout {
    var spacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews: subviews)
        let width = rows.map { $0.width }.max() ?? 0
        let height = rows.reduce(0) { $0 + $1.height } + spacing * CGFloat(max(0, rows.count - 1))
        return CGSize(width: proposal.width.map { min($0, width) } ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for index in row.indices {
                let size = subviews[index].sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
                subviews[index].place(at: CGPoint(x: x, y: y + (row.height - size.height) / 2), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row { var indices: [Int] = []; var width: CGFloat = 0; var height: CGFloat = 0 }

    private func arrange(width: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var row = Row()
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(ProposedViewSize(width: width, height: nil))
            let needed = row.indices.isEmpty ? size.width : row.width + spacing + size.width
            if !row.indices.isEmpty, needed > width {
                rows.append(row)
                row = Row()
            }
            row.width = row.indices.isEmpty ? size.width : row.width + spacing + size.width
            row.height = max(row.height, size.height)
            row.indices.append(index)
        }
        if !row.indices.isEmpty { rows.append(row) }
        return rows
    }
}

/// Placeholder cards shaped like announcement rows while the first page loads.
private struct AnnouncementSkeleton: View {
    var count = 6
    var label = "正在載入學校消息"

    var body: some View {
        VStack(spacing: 10) {
            ForEach(0..<count, id: \.self) { _ in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 6) {
                        Text("未讀").font(.caption2.weight(.semibold))
                        Text("11/18").font(.footnote)
                    }
                    Text("本週學校公告與相關注意事項").font(.headline)
                    Text("發布單位").font(.footnote)
                }
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
                .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 20, style: .continuous))
            }
        }
        .pocketPlaceholder(label)
        .accessibilityIdentifier("announcements-loading")
    }
}

/// The first page the rest of the app knows, plus the pages this list has loaded.
enum PocketDataSourceItems {
    @MainActor
    static func known(_ loaded: [SchoolAnnouncement], clock: PocketClock) -> [SchoolAnnouncement] {
        var seen = Set<String>()
        return loaded.filter { seen.insert($0.id).inserted }
    }
}

struct AnnouncementFilterSheet: View {
    @Environment(\.dismiss) private var dismiss
    let feed: AnnouncementFeed
    @State private var unitId = ""
    @State private var categoryId = ""

    var body: some View {
        let all = PocketAnnouncementFeed.shared.ALL_ID
        NavigationStack {
            Form {
                if feed.isLoadingFilters {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text("正在載入篩選選項").foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    .accessibilityElement(children: .combine)
                }
                if feed.filterLoadFailed {
                    Section {
                        Text("無法更新篩選選項，請稍後再試。").foregroundStyle(PocketColor.negative)
                        Button("重試") { Task { await feed.loadFilters() } }
                    }
                }
                Section {
                    Picker("單位", selection: $unitId) {
                        ForEach(options(feed.filterOptions.units.map { ($0.id, $0.name) }), id: \.0) { Text($0.1).tag($0.0) }
                    }
                    .accessibilityIdentifier("filter-unit")
                    Picker("類別", selection: $categoryId) {
                        ForEach(options(feed.filterOptions.categories.map { ($0.id, $0.name) }), id: \.0) { Text($0.1).tag($0.0) }
                    }
                    .accessibilityIdentifier("filter-category")
                }
                Section {
                    Button("重設") { unitId = all; categoryId = all }
                        .disabled(unitId == all && categoryId == all)
                }
            }
            .navigationTitle("篩選公告")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("套用") {
                        let unit = unitId, category = categoryId
                        dismiss()
                        Task { await feed.setFilters(unitId: unit, categoryId: category) }
                    }
                    .accessibilityIdentifier("filter-apply")
                }
            }
        }
        .presentationDetents([.medium, .large])
        .onAppear {
            unitId = feed.unitId
            categoryId = feed.categoryId
        }
    }

    /// Always offers 全部, even before the school's options arrive.
    private func options(_ list: [(String, String)]) -> [(String, String)] {
        let all = PocketAnnouncementFeed.shared.ALL_ID
        return list.contains { $0.0 == all } ? list : [(all, "全部")] + list
    }
}

// MARK: - Campus search

struct CampusSearchView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.verticalSizeClass) private var heightClass
    @FocusState private var searchFocused: Bool
    @State private var query = ""
    @State private var didFocus = false
    @State private var source: Source = .all
    @State private var request: AnnouncementRequest?
    @State private var selectedEvent: PocketEventDetail?

    private enum Source: String, CaseIterable {
        case all = "全部"
        case calendar = "行事曆"
        case announcements = "學校公告"
    }

    private struct AnnouncementRequest {
        let query: String
        let feed: AnnouncementFeed
    }

    private static let quickTerms = ["期中考", "期末考", "校慶", "補考"]
    private var trimmed: String { PocketAnnouncementFeed.shared.normalizedQuery(query: query) }
    private var automaticallyShowsKeyboard: Bool { heightClass != .compact && !dynamicType.isAccessibilitySize }

    var body: some View {
        VStack(spacing: 8) {
            searchField
            if !trimmed.isEmpty {
                Group {
                    if dynamicType.isAccessibilitySize {
                        sourcePicker.pickerStyle(.menu)
                    } else {
                        sourcePicker.pickerStyle(.segmented)
                    }
                }
                .accessibilityIdentifier("campus-search-source")
                .frame(maxWidth: PocketMetrics.regularContentWidth)
                .padding(.horizontal, PocketMetrics.screenPadding)
            }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 10) {
                        Color.clear.frame(height: 0).accessibilityHidden(true).id("campus-search-top")
                        if trimmed.isEmpty {
                            heading("快速搜尋")
                            BadgeFlowLayout(spacing: 8) {
                                ForEach(Self.quickTerms, id: \.self) { term in
                                    Button {
                                        query = term
                                        searchFocused = false
                                    } label: {
                                        Text(term).padding(.horizontal, 4).frame(minHeight: 36)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                    .accessibilityIdentifier("quick-\(term)")
                                }
                            }
                            status("搜尋學校公告與尚未結束的行程")
                        } else {
                            if source != .announcements { calendarResults }
                            if source != .calendar { announcementResults }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .pocketPage()
                }
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: trimmed) { proxy.scrollTo("campus-search-top", anchor: .top) }
                .onChange(of: source) { proxy.scrollTo("campus-search-top", anchor: .top) }
            }
        }
        .navigationTitle("校園搜尋")
        .navigationBarTitleDisplayMode(.inline)
        .sensoryFeedback(.selection, trigger: source)
        .task {
            if !didFocus {
                searchFocused = automaticallyShowsKeyboard
                didFocus = true
            }
        }
        .task(id: trimmed) {
            let text = trimmed
            guard !text.isEmpty else { request = nil; return }
            do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            let feed = AnnouncementFeed(loader: model.makeAnnouncementLoader())
            request = .init(query: text, feed: feed)
            await feed.searchImmediately(text)
            if !Task.isCancelled { await model.syncUnread() }
        }
        .sheet(item: $selectedEvent) { CalendarEventSheet(detail: $0) }
    }

    private var sourcePicker: some View {
        Picker("搜尋來源", selection: $source) {
            ForEach(Source.allCases, id: \.self) { source in
                Text(source.rawValue).tag(source)
            }
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(PocketColor.onSurfaceVariant)
                .accessibilityHidden(true)
            TextField("搜尋公告、行事曆…", text: $query)
                .accessibilityLabel("搜尋公告與行事曆")
                .accessibilityIdentifier("campus-search-field")
                .focused($searchFocused)
                .submitLabel(.search)
                .onSubmit { searchFocused = false }
                .onChange(of: query) { _, text in
                    let capped = PocketAnnouncementFeed.shared.normalizedQuery(query: text)
                    if text.trimmingCharacters(in: .whitespacesAndNewlines).count > capped.count {
                        query = capped
                    }
                }
                .frame(minHeight: 44)
            if !query.isEmpty {
                Button("清除搜尋", systemImage: "xmark.circle.fill") {
                    query = ""
                    if automaticallyShowsKeyboard { searchFocused = true }
                }
                .labelStyle(.iconOnly)
                .frame(minWidth: 44, minHeight: 44)
            }
        }
        .buttonStyle(.plain)
        .padding(.leading, 14)
        .background(PocketColor.surfaceLow, in: .capsule)
        .frame(maxWidth: PocketMetrics.regularContentWidth)
        .padding(.horizontal, PocketMetrics.screenPadding)
    }

    @ViewBuilder
    private var calendarResults: some View {
        let now = model.now
        let events = model.calendarItems.filter { event in
            event.source == .school && event.end > now &&
                PocketAnnouncementFeed.shared.matchesEveryTerm(query: trimmed, fields: [event.title, event.location ?? ""])
        }.sorted { $0.start < $1.start }
        heading("行事曆")
        if model.isCalendarLoading {
            loading("正在載入行事曆")
        } else if let error = model.live?.calendarError, model.usesLiveData {
            retry(error) { await model.refreshPublicData() }
        } else if events.isEmpty {
            status("沒有符合的行程")
        }
        if model.usesLiveData, model.live?.calendarHasSkippedRecurringEvents == true {
            status("重複活動請至 Google 行事曆查看。")
        }
        if !model.isCalendarLoading {
            ForEach(events) { event in
                SearchEventRow(event: event, query: trimmed) {
                    searchFocused = false
                    selectedEvent = PocketAnnouncementFeed.shared.eventDetail(clock: model.clock, id: event.sourceId)
                }
            }
        }
    }

    @ViewBuilder
    private var announcementResults: some View {
        heading("學校公告").accessibilityIdentifier("campus-search-announcements-heading")
        if let request, request.query == trimmed {
            let feed = request.feed
            let mappedRows = PocketAnnouncementFeed.shared.rows(
                items: feed.items, unreadIds: model.unreadAnnouncementIds, bookmarkedIds: []
            )
            let rows = AnnouncementFeed.ordered(mappedRows, unreadIds: model.unreadAnnouncementIds)
            ForEach(rows, id: \.id) { item in
                Button {
                    searchFocused = false
                    if let external = AnnouncementFeed.externalLink(id: item.id, loaded: feed.items, saved: []) {
                        openURL(external) { accepted in if accepted { model.markAnnouncementRead(item.id) } }
                    } else {
                        model.push(.announcement(item.id))
                    }
                } label: {
                    AnnouncementCardRow(item: item, query: request.query)
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("announcement-\(item.id)")
            }
            if feed.isInitialLoading {
                loading("正在搜尋公告")
            } else if let error = feed.errorMessage {
                retry(error) { await feed.refresh() }
            } else if rows.isEmpty {
                status("沒有符合的公告")
            }
            if let notice = feed.noticeMessage { status(notice) }
            if let error = feed.loadMoreError {
                retry(error) { await loadMore(feed, retrying: true) }
            } else if feed.hasMore && !rows.isEmpty {
                loading("正在載入更多公告")
                    .task(id: feed.pageIndex) { await loadMore(feed) }
            }
        } else {
            loading("正在搜尋公告")
        }
    }

    private func heading(_ text: String) -> some View {
        Text(text).font(.headline).accessibilityAddTraits(.isHeader)
    }

    private func status(_ text: String) -> some View {
        Text(text)
            .font(.subheadline)
            .foregroundStyle(PocketColor.onSurfaceVariant)
    }

    private func loading(_ text: String) -> some View {
        ProgressView(text).font(.subheadline)
    }

    private func retry(_ text: String, action: @escaping () async -> Void) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(text).font(.subheadline).foregroundStyle(PocketColor.negative)
            Button("再試一次") { Task { await action() } }.buttonStyle(.bordered)
        }
    }

    private func loadMore(_ feed: AnnouncementFeed, retrying: Bool = false) async {
        await feed.loadMore(retrying: retrying)
        if !Task.isCancelled { await model.syncUnread() }
    }
}

extension PocketEventDetail: @retroactive Identifiable {}

// MARK: - Calendar event

struct CalendarEventSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let detail: PocketEventDetail
    @State private var added = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(detail.title)
                        .font(.title3.weight(.semibold))
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("event-title")
                    LabeledContent("日期", value: detail.dateText)
                    LabeledContent("時間", value: detail.timeText)
                    if let location = detail.location { LabeledContent("地點", value: location) }
                    LabeledContent("狀態", value: detail.relativeText)
                }
                Section {
                    Button(added ? "已加入首頁倒數" : "加入首頁倒數", systemImage: added ? "checkmark.circle.fill" : "timer") {
                        model.addDashboardWidget { _, layout in
                            PocketAnnouncementFeed.shared.addEventCountdown(layout: layout, eventId: detail.id, clock: model.clock)
                        }
                        added = true
                    }
                    .disabled(added)
                    .accessibilityLabel(added ? "已將「\(detail.title)」加入首頁倒數元件" : "將「\(detail.title)」加入首頁倒數元件")
                    .accessibilityIdentifier("event-add-countdown")
                    Button("在 Google 行事曆查看", systemImage: "safari") {
                        if let url = URL(string: PocketAnnouncementFeed.shared.SCHOOL_CALENDAR_URL) { openURL(url) }
                    }
                }
            }
            .navigationTitle("行程")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

// MARK: - Announcement reminders

struct AnnouncementReminderView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var options: [AnnouncementUnit] = []
    @State private var loadFailed = false
    @State private var unitQuery = ""
    @State private var permissionDenied = false

    private static let recommendedNames = ["學務處", "實驗研究組", "實研組", "教學組"]

    var body: some View {
        @Bindable var settings = PlatformSettings.shared
        let all = PocketAnnouncementFeed.shared.ALL_ID
        let selected = Set(settings.announcementUnitIds)
        let units = options.filter { $0.id != all }
        let shown = unitQuery.isEmpty ? units : units.filter { $0.name.localizedCaseInsensitiveContains(unitQuery) }
        let recommended = units.filter { unit in Self.recommendedNames.contains { unit.name.hasPrefix($0) } }
        Form {
            Section {
                Toggle(isOn: Binding(
                    get: { !permissionDenied && settings.notificationsEnabled && settings.announcements },
                    set: { on in
                        guard !permissionDenied else { return }
                        settings.announcements = on
                        if on, !settings.notificationsEnabled {
                            Task {
                                _ = await model.enableNotifications()
                                await checkSystemPermission()
                            }
                        }
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("公告更新提醒")
                        Text(statusText(settings)).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                .accessibilityIdentifier("reminder-toggle")
                .disabled(permissionDenied)
                if permissionDenied {
                    NotificationPermissionHelp()
                }
                LabeledContent("最近檢查時間", value: settings.announcementLastCheck.map { fetchedTimeFormat.string(from: $0) } ?? "尚未檢查")
            }
            Section {
                Picker("檢查頻率", selection: $settings.announcementIntervalMinutes) {
                    ForEach(PocketAnnouncementFeed.shared.reminderIntervalsMinutes.map(\.intValue), id: \.self) {
                        Text(Self.intervalLabel($0)).tag($0)
                    }
                }
                .accessibilityIdentifier("reminder-interval")
            } footer: {
                Text("建議選擇 1–3 小時，兼顧即時性與耗電量")
            }
            Section {
                unitRow(id: all, name: "全部單位", selected: selected.contains(all))
                if !recommended.isEmpty, unitQuery.isEmpty {
                    ForEach(recommended, id: \.id) { unitRow(id: $0.id, name: $0.name, selected: selected.contains($0.id), badge: "推薦") }
                }
                if options.isEmpty, !loadFailed {
                    HStack(spacing: 10) { ProgressView(); Text("正在讀取設定") }
                }
                if loadFailed {
                    Text("暫時無法更新單位清單，已顯示上次成功取得的內容。")
                        .font(.footnote)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
                ForEach(shown.filter { unit in !(unitQuery.isEmpty && recommended.contains { $0.id == unit.id }) }, id: \.id) {
                    unitRow(id: $0.id, name: $0.name, selected: selected.contains($0.id))
                }
                if !unitQuery.isEmpty, shown.isEmpty {
                    Text("找不到符合的單位").foregroundStyle(PocketColor.onSurfaceVariant)
                }
            } header: {
                Text("接收單位")
            } footer: {
                Text(selected.contains(all) ? "已選擇全部" : "已選擇 \(selected.count) 個")
            }
        }
        .searchable(text: $unitQuery, placement: .navigationBarDrawer(displayMode: .automatic), prompt: "搜尋單位")
        .navigationTitle("公告更新提醒")
        .navigationBarTitleDisplayMode(.inline)
        .task { await loadUnits() }
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            await checkSystemPermission()
        }
    }

    private func checkSystemPermission() async {
        let denied = await PocketNotificationPermission.isDenied(demo: model.dataSource.isDemo)
        guard !Task.isCancelled else { return }
        permissionDenied = denied
    }

    private func unitRow(id: String, name: String, selected: Bool, badge: String? = nil) -> some View {
        Button {
            toggle(id, name: name)
        } label: {
            HStack {
                Text(name).foregroundStyle(PocketColor.onSurface)
                if let badge {
                    Text(badge)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(PocketColor.onPrimaryContainer)
                        .padding(.horizontal, 8).padding(.vertical, 2)
                        .background(PocketColor.primaryContainer, in: .capsule)
                }
                Spacer()
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selected ? PocketColor.primary : PocketColor.outline)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityValue(selected ? "已選取" : "未選取")
        .accessibilityIdentifier("reminder-unit-\(id)")
    }

    private func toggle(_ id: String, name: String) {
        let settings = PlatformSettings.shared
        let all = PocketAnnouncementFeed.shared.ALL_ID
        var ids = Set(settings.announcementUnitIds)
        if id == all {
            ids = [all]
        } else {
            ids.remove(all)
            if ids.contains(id) { ids.remove(id) } else { ids.insert(id) }
            if ids.isEmpty { ids = [all] }
        }
        settings.announcementUnitIds = ids.sorted()
    }

    private func statusText(_ settings: PlatformSettings) -> String {
        guard settings.notificationsEnabled else { return "通知已關閉，背景檢查暫停" }
        guard settings.announcements else { return "已關閉" }
        let all = PocketAnnouncementFeed.shared.ALL_ID
        let units = settings.announcementUnitIds.contains(all) ? "全部單位"
            : "\(settings.announcementUnitIds.count) 個來源"
        return "每 \(Self.intervalLabel(settings.announcementIntervalMinutes)) · \(units)"
    }

    static func intervalLabel(_ minutes: Int) -> String {
        minutes < 60 ? "\(minutes) 分鐘" : "\(minutes / 60) 小時"
    }

    private func loadUnits() async {
        let loader = model.makeAnnouncementLoader()
        if let cached = await loader.cachedFilters(), !cached.units.isEmpty { options = cached.units }
        do {
            options = try await loader.filters().units
            loadFailed = false
        } catch {
            loadFailed = !(error is CancellationError)
        }
    }
}
