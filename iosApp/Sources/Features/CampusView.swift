import PocketShared
import SwiftUI

struct CampusView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showingSchoolSystem = false
    @State private var pageWidth: CGFloat = 0

    private var showsSchoolSystem: Bool {
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "demoSchoolSystemCard") { return true }
        #endif
        return model.usesLiveData
    }

    private var wideCampus: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && sizeClass == .regular
            && pageWidth >= 820 && !dynamicType.isAccessibilitySize
    }

    var body: some View {
        let announcements = PocketCampusStore.shared.announcements(
            clock: model.clock, category: "全部", query: "", filter: .all,
            unreadIds: model.unreadAnnouncementIds, bookmarkedIds: model.bookmarkedAnnouncementIds
        )
        let unread = Int(PocketCampusStore.shared.unreadCount(clock: model.clock, unreadIds: model.unreadAnnouncementIds))
        let unreadText = unread > 99 ? "99+" : "\(unread)"
        let manualPin = model.campusPinnedAnnouncementId.flatMap { id in
            PocketAnnouncementFeed.shared.bookmarks(
                clock: model.clock,
                loaded: model.usesLiveData ? PocketLive.shared.listedAnnouncements : [],
                unreadIds: model.unreadAnnouncementIds, bookmarkedIds: model.bookmarkedAnnouncementIds
            ).first { $0.id == id }
        }
        let pinned = manualPin ?? announcements.first(where: \.isPinned)
        let failed = model.usesLiveData && announcements.isEmpty && model.live?.lastError != nil
        let hero = PinnedAnnouncementCard(
            announcement: pinned,
            isManualPin: manualPin != nil,
            isLoading: model.usesLiveData && announcements.isEmpty && !failed,
            isFailed: failed
        )
        ScrollView {
            VStack(spacing: PocketMetrics.cardSpacing) {
                if wideCampus {
                    let width = min(1200, pageWidth - 2 * PocketMetrics.screenPadding)
                    let heroWidth = min(340, width * 0.29)
                    HStack(alignment: .top, spacing: PocketMetrics.cardSpacing) {
                        hero.frame(width: heroWidth)
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: PocketMetrics.cardSpacing), count: 4),
                                  spacing: PocketMetrics.cardSpacing) {
                            shortcuts(unread: unread, unreadText: unreadText)
                        }
                        .frame(width: width - heroWidth - PocketMetrics.cardSpacing)
                    }
                } else {
                    hero
                    if dynamicType.isAccessibilitySize {
                        shortcuts(unread: unread, unreadText: unreadText)
                    } else {
                        compactShortcuts(unread: unread, unreadText: unreadText)
                    }
                }
                if showsSchoolSystem {
                    SchoolSystemCard { showingSchoolSystem = true }
                }
            }
            .frame(maxWidth: wideCampus ? 1200 : 720)
            .pocketPage()
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { pageWidth = $0 }
        .navigationTitle(PocketTab.campus.title)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink(value: PocketRoute.campusSearch) {
                    Label("搜尋公告與行事曆", systemImage: "magnifyingglass")
                }
                .accessibilityIdentifier("campus-search")
            }
        }
        .fullScreenCover(isPresented: $showingSchoolSystem) {
            SchoolSystemScreen()
        }
    }

    private func announcementShortcut(unread: Int, unreadText: String) -> some View {
        CampusShortcut(title: "公告", detail: unread > 0 ? "\(unreadText) 則未讀" : "學校最新消息",
                       systemImage: "megaphone", route: .announcements, showsDot: unread > 0,
                       unreadCount: min(unread, 100))
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: unread)
    }

    private var calendarShortcut: CampusShortcut {
        CampusShortcut(title: "行事曆", detail: "\(model.clock.year) 年 \(model.clock.month) 月",
                       systemImage: "calendar", route: .calendar)
    }

    private let attendanceShortcut = CampusShortcut(title: "出缺勤", detail: "請假與缺曠", systemImage: "person", route: .attendance)
    private let meritsShortcut = CampusShortcut(title: "獎懲", detail: "功過紀錄", systemImage: "hand.thumbsup", route: .merits)

    @ViewBuilder
    private func shortcuts(unread: Int, unreadText: String) -> some View {
        announcementShortcut(unread: unread, unreadText: unreadText)
        calendarShortcut
        attendanceShortcut
        meritsShortcut
    }

    @ViewBuilder
    private func compactShortcuts(unread: Int, unreadText: String) -> some View {
        PocketFoldRow(spacing: PocketMetrics.cardSpacing) {
            announcementShortcut(unread: unread, unreadText: unreadText)
        } trailing: {
            calendarShortcut
        }
        .fixedSize(horizontal: false, vertical: true)
        PocketFoldRow(spacing: PocketMetrics.cardSpacing) {
            attendanceShortcut
        } trailing: {
            meritsShortcut
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// Android's `CampusModuleCard` for 欣河智慧校園平台.
private struct SchoolSystemCard: View {
    let action: () -> Void
    @ScaledMetric(relativeTo: .title3) private var iconSize: CGFloat = 48

    var body: some View {
        Button(action: action) {
            HStack(spacing: 16) {
                PocketIconTile(systemImage: "books.vertical", size: iconSize)
                VStack(alignment: .leading, spacing: 4) {
                    Text("欣河智慧校園平台")
                        .font(PocketFont.display(22, relativeTo: .title3))
                        .foregroundStyle(PocketColor.onSurface)
                    Text("前往校務系統")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "arrow.right")
                    .font(.title3)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .accessibilityHidden(true)
            }
            .padding(20)
            .frame(maxWidth: .infinity, minHeight: 104)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
            .contentShape(.rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
        }
        .buttonStyle(.plain)
        .pocketHover()
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("campus-school-system")
    }
}

/// The signed-in student's school system. The web view gets the in-memory session only while the
/// app is unlocked, and closes when the session ends.
private struct SchoolSystemScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var page = SchoolWebPageState(isLoading: false)
    @State private var reloadToken = 0
    @State private var showingLogin = false

    var body: some View {
        let session = model.account?.session
        VStack(spacing: 0) {
            SchoolWebHeader(page: page, onClose: { dismiss() }) { reloadToken += 1 }
            ZStack(alignment: .top) {
                if let session {
                    if !model.lock.isLocked {
                        let cookies = model.schoolWebCookies.load(authorization: session.authorizationId)
                        if cookies.isEmpty {
                            ContentUnavailableView {
                                Label("請重新登入以開啟校務網頁", systemImage: "lock")
                            } actions: {
                                Button("登入校務帳號") { showingLogin = true }
                            }
                        } else {
                            SchoolSiteWebView(cookies: cookies, page: $page, reloadToken: reloadToken) {
                                // The school sent the student back to its login page: let the
                                // existing expiry path end the session, as Android does.
                                dismiss()
                                Task { await model.live?.refreshPrivate(force: true) }
                            }
                            .id(session.authorizationId)
                            .ignoresSafeArea(.container, edges: .bottom)
                        }
                    }
                    if page.loadFailed {
                        SchoolWebLoadFailure { reloadToken += 1 }
                    }
                    if page.isLoading {
                        ProgressView(value: page.progress)
                            .progressViewStyle(.linear)
                            .tint(PocketColor.primary)
                    }
                } else if model.usesLiveData {
                    ContentUnavailableView {
                        Label("登入後開啟校務系統", systemImage: "lock")
                    } actions: {
                        Button("登入校務帳號") { showingLogin = true }
                            .buttonStyle(.borderedProminent)
                    }
                } else {
                    ContentUnavailableView("無法開啟校務系統", systemImage: "lock.fill")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(PocketColor.background.ignoresSafeArea())
        .onChange(of: session == nil) { _, ended in
            if ended { dismiss() }
        }
        .sheet(isPresented: $showingLogin) { LoginView() }
    }
}

/// Android's `PinnedAnnouncementCard`: the pinned announcement, or a state line that opens the list.
private struct PinnedAnnouncementCard: View {
    @Environment(\.announcementZoom) private var announcementZoom
    @Environment(\.dynamicTypeSize) private var dynamicType
    let announcement: PocketAnnouncement?
    var isManualPin = false
    let isLoading: Bool
    let isFailed: Bool

    var body: some View {
        NavigationLink(value: announcement.map { PocketRoute.announcement($0.id, source: .pinned) } ?? PocketRoute.announcements) {
            VStack(alignment: .leading, spacing: 12) {
                if let announcement {
                    let badge = Text(isManualPin ? "釘選公告" : "置頂公告")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(PocketColor.tertiaryContainer)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 4)
                        .background(PocketColor.tertiary, in: .capsule)
                    let date = Text(announcement.dateText)
                        .font(.subheadline.weight(.medium))
                        .monospacedDigit()
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) {
                            badge.fixedSize()
                            Spacer(minLength: 0)
                            date.fixedSize()
                        }
                        VStack(alignment: .leading, spacing: 4) {
                            badge
                            date
                        }
                    }
                }
                Text(announcement?.title ?? (isLoading ? "正在取得置頂公告" : isFailed ? "公告暫時無法更新" : "目前沒有置頂公告"))
                    .font(PocketFont.display(24, relativeTo: .title2))
                    .lineLimit(dynamicType.isAccessibilitySize ? nil : 3)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Spacer(minLength: 0)
                HStack(alignment: .firstTextBaseline) {
                    Text(announcement.map { [$0.unit, $0.category].filter { !$0.isEmpty }.joined(separator: " · ") }
                        .flatMap { $0.isEmpty ? nil : $0 } ?? "查看全部學校公告")
                        .font(.subheadline)
                        .lineLimit(2)
                    Spacer(minLength: 8)
                    Image(systemName: "arrow.right")
                        .font(.body.weight(.semibold))
                        .accessibilityHidden(true)
                }
            }
            .foregroundStyle(PocketColor.onTertiaryContainer)
            .padding(24)
            .frame(maxWidth: .infinity, minHeight: 176, alignment: .topLeading)
            .background(PocketColor.tertiaryContainer, in: .rect(cornerRadius: 32, style: .continuous))
            .contentShape(.rect(cornerRadius: 32, style: .continuous))
            .announcementZoomSource(announcement?.id, source: .pinned, in: announcementZoom)
        }
        .buttonStyle(.plain)
        .pocketHover(radius: 32)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("campus-pinned")
    }
}

/// One of the hub's equal-height tiles: icon top-left, with a dot on its corner for unread items, then the
/// title and subtitle at the bottom. The dot is decorative; the subtitle already says how many are unread.
private struct CampusShortcut: View {
    let title: String
    let detail: String
    let systemImage: String
    let route: PocketRoute
    var showsDot = false
    var unreadCount = 0
    @ScaledMetric(relativeTo: .title3) private var iconSize: CGFloat = 56
    @ScaledMetric(relativeTo: .title3) private var dotSize: CGFloat = 12

    var body: some View {
        NavigationLink(value: route) {
            VStack(alignment: .leading, spacing: 12) {
                PocketIconTile(systemImage: systemImage, size: iconSize)
                    .overlay(alignment: .topTrailing) {
                        if showsDot {
                            Circle()
                                .fill(PocketColor.negative)
                                .frame(width: dotSize, height: dotSize)
                                .offset(x: dotSize * 0.25, y: -dotSize * 0.25)
                                .accessibilityHidden(true)
                        }
                    }
                Spacer(minLength: 0)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(PocketFont.display(22, relativeTo: .title3))
                        .foregroundStyle(PocketColor.onSurface)
                    Text(detail)
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .contentTransition(.numericText(value: Double(unreadCount)))
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, minHeight: 128, maxHeight: .infinity, alignment: .topLeading)
            .background(PocketColor.surface, in: .rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
            .contentShape(.rect(cornerRadius: PocketMetrics.cardRadius, style: .continuous))
        }
        .buttonStyle(.plain)
        .pocketHover()
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("campus-\(title)")
    }
}

struct SearchEventRow: View {
    @Environment(\.dynamicTypeSize) private var dynamicType
    let event: CalendarItem
    let query: String
    let action: () -> Void

    var body: some View {
        let date = SchoolCalendar.components(event.start)
        let shortWeekday = SchoolCalendar.calendar.shortWeekdaySymbols[date.weekday - 1]
        let weekday = SchoolCalendar.calendar.weekdaySymbols[date.weekday - 1]
        let fullDate = "\(date.year)年\(date.month)月\(date.day)日 \(weekday)"
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(spacing: 0) {
                    Text(String(format: "%02d/%02d", date.month, date.day))
                        .font(.subheadline.weight(.semibold)).monospacedDigit()
                    Text(shortWeekday).font(.caption2)
                }
                .foregroundStyle(PocketColor.onPrimaryContainer)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                .padding(.horizontal, 8)
                .frame(minWidth: 64, minHeight: 48)
                .background(PocketColor.primaryContainer, in: .rect(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 4) {
                    Text(campusSearchTitle(event.title, query: query))
                        .font(.body)
                        .foregroundStyle(PocketColor.onSurface)
                        .lineLimit(dynamicType.isAccessibilitySize ? nil : 3)
                    if let location = event.location, !location.isEmpty {
                        Text(campusSearchTitle(location, query: query))
                            .font(.footnote)
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(12)
            .background(PocketColor.surfaceLow, in: .rect(cornerRadius: 20))
            .contentShape(.rect(cornerRadius: 20))
        }
        .buttonStyle(.plain)
        .pocketHover(radius: 20)
        .accessibilityElement(children: .combine)
        .accessibilityLabel([fullDate, event.title, event.location ?? ""].filter { !$0.isEmpty }.joined(separator: "，"))
        .accessibilityIdentifier("event-\(event.id)")
    }
}
