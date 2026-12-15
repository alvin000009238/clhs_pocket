import PocketShared
import SwiftUI

// MARK: - Announcements

enum AnnouncementZoomSource: Hashable {
    case pinned, feed

    struct Key: Hashable {
        let id: String
        let source: AnnouncementZoomSource
    }
}

extension EnvironmentValues {
    @Entry var announcementZoom: Namespace.ID? = nil
}

struct AnnouncementZoom: ViewModifier {
    @Environment(\.announcementZoom) private var namespace
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let destination: String
    let source: AnnouncementZoomSource?

    func body(content: Content) -> some View {
        if let namespace, let source, !reduceMotion {
            content.navigationTransition(.zoom(
                sourceID: AnnouncementZoomSource.Key(id: destination, source: source), in: namespace
            ))
        } else {
            content
        }
    }
}

extension View {
    @ViewBuilder
    func announcementZoomSource(_ id: String?, source: AnnouncementZoomSource, in namespace: Namespace.ID?) -> some View {
        if let id, let namespace {
            matchedTransitionSource(id: AnnouncementZoomSource.Key(id: id, source: source), in: namespace)
        } else {
            self
        }
    }
}

private struct AnnouncementImageView: View {
    @Environment(\.openURL) private var openURL
    let image: PocketAnnouncementImage

    private var url: URL? {
        AnnouncementFeed.previewImageURL(image.url, canPreview: image.canPreview)
    }

    var body: some View {
        PocketCard(padding: 0) {
            if let url {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case let .success(loaded):
                        Button { openURL(url) } label: {
                            loaded.resizable().scaledToFit().frame(maxWidth: .infinity, maxHeight: 480)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(image.description.isEmpty ? "公告圖片" : image.description)
                        .accessibilityHint("開啟原圖")
                    case .failure:
                        externalImage("圖片暫時無法載入")
                    default:
                        ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                    }
                }
            } else {
                externalImage("外部圖片未自動載入")
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private func externalImage(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            note(message)
            if let link = AnnouncementFeed.externalWebURL(image.url) {
                Button("開啟圖片") { openURL(link) }
                    .buttonStyle(.bordered)
                    .padding([.horizontal, .bottom], 20)
            }
        }
    }

    private func note(_ text: String) -> some View {
        Text(text)
            .font(.subheadline)
            .foregroundStyle(PocketColor.onSurfaceVariant)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
    }
}

struct AnnouncementDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    let id: String
    var showsNavigationTitle = false
    @State private var loadingDetail = true
    @State private var attachmentNotice = false
    @State private var richBody: AttributedString?
    @State private var pinMessage: String?
    @State private var pinMessageTick = 0

    private func togglePin(pinned: Bool) {
        if pinned {
            model.removeCampusPin(id)
            showPinMessage("已取消校園頁釘選。")
        } else {
            showPinMessage(model.pinToCampus(id) ? "已釘選到校園頁。" : "請先收藏這則公告。")
        }
    }

    private func showPinMessage(_ message: String) {
        pinMessage = message
        pinMessageTick += 1
        AccessibilityNotification.Announcement(message).post()
    }

    private func loadDetail() async {
        guard model.usesLiveData, let live = model.live else { return }
        loadingDetail = true
        await live.loadAnnouncementDetail(id: id, category: "")
        loadingDetail = false
    }

    var body: some View {
        let detail = PocketCampusStore.shared.announcementDetail(clock: model.clock, id: id)
        content(detail)
            .task(id: detail?.html ?? "") {
                richBody = detail.flatMap { AnnouncementMarkup.attributed(html: $0.html) }
            }
            // Only a body the user can actually read counts as read; a failed live load keeps it unread.
            // A bookmark summary without its body is not read yet either.
            .onChange(of: detail != nil && detail?.isSummaryOnly != true, initial: true) { _, loaded in
                if loaded { model.markAnnouncementRead(id) }
            }
    }

    @ViewBuilder
    private func content(_ detail: PocketAnnouncementDetail?) -> some View {
        ScrollView {
            if let detail {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(detail.title)
                            .font(.title2.bold())
                            .foregroundStyle(PocketColor.onSurface)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("announcement-title")
                        BadgeFlowLayout(spacing: 8) {
                            if !detail.category.isEmpty { AnnouncementBadge(text: detail.category) }
                            Text(AnnouncementFeed.detailMetadata(issuer: detail.issuer, unit: detail.unit, date: detail.dateText))
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                                .padding(.vertical, 3)
                        }
                    }
                    if let external = detail.externalUrl.flatMap(AnnouncementFeed.externalWebURL) {
                        Button("開啟公告連結", systemImage: "arrow.up.right") { openURL(external) }
                            .buttonStyle(.bordered)
                            .tint(PocketColor.primary)
                            .accessibilityIdentifier("announcement-external")
                    }
                    if detail.containsTables || richBody != nil || !detail.paragraphs.isEmpty {
                        Divider()
                    }
                    if detail.containsTables, let original = AnnouncementFeed.externalWebURL(detail.officialUrl) {
                        Button { openURL(original) } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "info.circle").accessibilityHidden(true)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("查看完整表格").font(.subheadline.weight(.semibold))
                                    Text("在學校網站開啟公告原文").font(.footnote)
                                }
                                Spacer(minLength: 8)
                                Image(systemName: "arrow.up.right").font(.footnote.weight(.semibold)).accessibilityHidden(true)
                            }
                            .foregroundStyle(PocketColor.onSecondaryContainer)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                            .background(PocketColor.secondaryContainer, in: .rect(cornerRadius: 16, style: .continuous))
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("announcement-table-notice")
                    }
                    Group {
                        if let rich = richBody {
                            Text(rich)
                                .accessibilityIdentifier("announcement-body")
                        } else {
                            VStack(alignment: .leading, spacing: 14) {
                                ForEach(Array(detail.paragraphs.enumerated()), id: \.offset) { _, paragraph in
                                    Text(paragraph).foregroundStyle(PocketColor.onSurface)
                                }
                            }
                        }
                    }
                    .font(.body)
                    .lineSpacing(6)
                    .tint(PocketColor.primary)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    ForEach(Array(detail.images.enumerated()), id: \.offset) { _, image in
                        AnnouncementImageView(image: image)
                    }
                    if !detail.attachments.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("附件")
                                .font(.headline)
                                .foregroundStyle(PocketColor.onSurface)
                                .accessibilityAddTraits(.isHeader)
                                .padding(.top, 4)
                            PocketCard(padding: 8) {
                                VStack(spacing: 0) {
                                    ForEach(Array(detail.attachments.enumerated()), id: \.offset) { index, file in
                                        if index > 0 { PocketRowDivider().padding(.leading, 60) }
                                        Button {
                                            if model.usesLiveData, let url = AnnouncementFeed.externalWebURL(file.url) {
                                                openURL(url)
                                            } else {
                                                attachmentNotice = true
                                            }
                                        } label: {
                                            HStack(spacing: 12) {
                                                PocketIconTile(systemImage: "doc.fill", size: 36)
                                                VStack(alignment: .leading, spacing: 2) {
                                                    Text(file.name).font(.body.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                                                        .multilineTextAlignment(.leading)
                                                    if !file.sizeText.isEmpty {
                                                        Text(file.sizeText).font(.footnote).monospacedDigit().foregroundStyle(PocketColor.onSurfaceVariant)
                                                    }
                                                }
                                                Spacer(minLength: 0)
                                                Image(systemName: model.usesLiveData ? "arrow.up.right.square" : "info.circle")
                                                    .foregroundStyle(PocketColor.primary)
                                                    .accessibilityHidden(true)
                                            }
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 8)
                                            .frame(minHeight: 44)
                                            .contentShape(.rect)
                                        }
                                        .buttonStyle(.plain)
                                        .accessibilityElement(children: .combine)
                                        .accessibilityHint(model.usesLiveData ? "開啟附件" : "查看示範附件說明")
                                        .accessibilityIdentifier("attachment-\(index)")
                                    }
                                }
                            }
                            if !model.usesLiveData {
                                Text("示範資料不含實際檔案。")
                                    .font(.footnote)
                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                                    .padding(.horizontal, 4)
                            }
                        }
                    }
                }
                .textSelection(.enabled)
                .frame(maxWidth: 700, alignment: .leading)
                .frame(maxWidth: .infinity)
                .pocketPage()
            } else if model.usesLiveData {
                PocketPendingView(isLoading: loadingDetail, title: "無法載入公告內容", message: model.live?.lastError) {
                    Task { await loadDetail() }
                }
                .pocketPage()
            } else {
                ContentUnavailableView("找不到這則公告", systemImage: "questionmark.circle")
            }
        }
        .task { await loadDetail() }
        .alert(model.usesLiveData ? "無法開啟附件" : "示範附件", isPresented: $attachmentNotice) {
            Button("好") {}
        } message: {
            Text(model.usesLiveData ? "這個附件沒有有效的網址，請到學校網站查看這則公告。"
                : "示範資料不含實際檔案；使用真實資料時會開啟學校網站上的附件。")
        }
        .overlay(alignment: .bottom) {
            if let pinMessage {
                Text(pinMessage)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(PocketColor.background)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background(PocketColor.onSurface, in: .capsule)
                    .padding(.horizontal, 24)
                    .padding(.bottom, 16)
                    .transition(.opacity)
                    .accessibilityHidden(true)
                    .accessibilityIdentifier("announcement-pin-message")
            }
        }
        .animation(.default, value: pinMessage)
        .task(id: pinMessageTick) {
            guard pinMessage != nil else { return }
            try? await Task.sleep(for: .seconds(2.5))
            pinMessage = nil
        }
        .background(PocketColor.background.ignoresSafeArea())
        .navigationTitle(showsNavigationTitle ? "公告內容" : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let detail {
                let saved = model.bookmarkedAnnouncementIds.contains(id)
                let pinned = saved && model.campusPinnedAnnouncementId == id
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if saved {
                        Button(pinned ? "取消釘選到校園頁" : "釘選到校園頁", systemImage: pinned ? "pin.fill" : "pin") {
                            togglePin(pinned: pinned)
                        }
                        .contentTransition(.symbolEffect(.replace))
                        .sensoryFeedback(.selection, trigger: pinned)
                        .accessibilityIdentifier("announcement-pin")
                    }
                    Button(saved ? "取消收藏公告" : "收藏公告", systemImage: saved ? "bookmark.fill" : "bookmark") {
                        if saved { model.bookmarkedAnnouncementIds.remove(id) } else { model.bookmarkedAnnouncementIds.insert(id) }
                    }
                    .contentTransition(.symbolEffect(.replace))
                    .sensoryFeedback(.impact(weight: .light), trigger: saved)
                    .accessibilityIdentifier("announcement-bookmark")
                    if let url = AnnouncementFeed.externalWebURL(detail.officialUrl) {
                        ShareLink(item: url, subject: Text(detail.title),
                                  preview: SharePreview(detail.title, image: Image("PocketLogo"))) {
                            Label("分享公告連結", systemImage: "square.and.arrow.up")
                        }
                        .accessibilityIdentifier("announcement-share")
                    }
                    // Tables and other content the app cannot show are read on the school's page; a link
                    // announcement opens the page it points to.
                    if let original = AnnouncementFeed.browserURL(id: detail.id, externalUrl: detail.externalUrl) {
                        Link(destination: original) { Label("查看原文", systemImage: "arrow.up.forward.square") }
                            .accessibilityIdentifier("announcement-original")
                    }
                }
            }
        }
    }
}

// MARK: - Attendance and merit records

struct StudentRecordsView: View {
    enum Kind { case attendance, merits }

    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let kind: Kind
    @State private var demoSemester = 0
    @State private var selectedSemester: RecordSemester?
    @State private var loadingRecords = false
    @State private var recordRequest = 0
    @State private var recordsError: String?
    @State private var refreshing = false
    @State private var filter = "全部"
    @State private var showsCategories = false
    @State private var historyExpanded = false
    @State private var loadingHistory = false
    @State private var historyError: String?

    private var title: String { kind == .attendance ? "出缺勤" : "獎懲紀錄" }

    private var semester: Int {
        guard model.usesLiveData else { return demoSemester }
        guard let selectedSemester else { return 0 }
        return PocketLive.shared.recordSemesters.firstIndex {
            $0.year == selectedSemester.year && $0.term == selectedSemester.term
        } ?? 0
    }

    var body: some View {
        Group {
            if model.isSignedIn {
                content
            } else {
                ContentUnavailableView {
                    Label("登入後查看\(title)", systemImage: "lock.fill")
                } description: {
                    Text("在校紀錄屬於個人資料，需要先登入校務帳號。")
                } actions: {
                    Button(model.loginActionTitle) { model.requestLogin() }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("records-demo")
                }
            }
        }
        .background(PocketColor.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.large)
    }

    private var content: some View {
        let store = PocketCampusStore.shared
        let records = kind == .attendance
            ? store.attendance(semesterIndex: Int32(semester)) : store.merits(semesterIndex: Int32(semester), filter: filter)
        return ScrollView {
            if records.semesters.isEmpty {
                PocketPendingView(
                    isLoading: loadingRecords, title: "紀錄尚未載入", message: recordsError
                ) { Task { await loadRecords() } }
                .pocketPage()
            } else {
            VStack(alignment: .leading, spacing: PocketMetrics.sectionSpacing) {
                semesterMenu(records)
                    .frame(maxWidth: .infinity, alignment: .leading)

                if !records.isLoaded {
                    PocketPendingView(isLoading: loadingRecords, title: "這個學期的紀錄尚未載入", message: recordsError ?? model.live?.lastError) {
                        Task { await loadRecords() }
                    }
                } else {
                if let recordsError {
                    // Android: a failed update is never shown as if the old records were current.
                    PocketCard {
                        VStack(alignment: .leading, spacing: 6) {
                            Label("更新未完成，以下顯示上次成功資料", systemImage: "exclamationmark.triangle")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(PocketColor.negative)
                            Text(recordsError).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                            Button("重試") { Task { await loadRecords() } }
                                .font(.subheadline.weight(.semibold))
                                .accessibilityIdentifier("records-retry")
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                if kind == .attendance { summary(records) }
                if kind == .merits { meritSummary(records) }
                LazyVStack(alignment: .leading, spacing: PocketMetrics.cardSpacing) {
                    VStack(alignment: .leading, spacing: 8) {
                        PocketSectionHeader(title: "近期紀錄") { EmptyView() }
                        if kind == .attendance, records.rows.isEmpty {
                            Text("所選學期沒有缺曠紀錄")
                                .font(.subheadline)
                                .foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                    }
                    if kind == .merits {
                        ForEach(meritRows(records.rows)) { item in
                            RecordRow(row: item.row, isAttendance: false)
                        }
                    } else {
                        let groups = Dictionary(grouping: records.rows, by: \.dateText)
                        ForEach(RecordDateOrder.newestFirst(groups.keys.sorted(), date: { $0 }), id: \.self) { date in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(date.isEmpty ? "日期未提供" : date)
                                    .font(.subheadline.weight(.semibold))
                                    .monospacedDigit()
                                    .accessibilityAddTraits(.isHeader)
                                Divider()
                                ForEach(groups[date] ?? [], id: \.id) { row in
                                    RecordRow(row: row, isAttendance: true)
                                }
                            }
                        }
                    }
                    historySection
                }
                }
                Text("校務資料非即時更新，請以學校正式紀錄為準。")
                    .font(.footnote)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
            .pocketPage()
            }
        }
        .refreshable { await refreshRecords() }
        .accessibilityAction(named: Text("重新整理")) {
            Task { await refreshRecords() }
        }
        .task(id: "\(demoSemester)-\(selectedSemester?.year ?? 0)-\(selectedSemester?.term ?? 0)-\(model.lock.generation)") {
            await loadRecords()
        }
        .sensoryFeedback(.selection, trigger: semester)
        .sensoryFeedback(.selection, trigger: filter)
        .sheet(isPresented: $showsCategories) {
            NavigationStack {
                List {
                    Section {
                        ForEach(records.summary, id: \.category) { item in
                            LabeledContent(item.category) {
                                Text("\(item.count)").monospacedDigit()
                            }
                        }
                    } footer: {
                        Text("校方統計數量")
                    }
                }
                .navigationTitle("全部分類")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) { Button("關閉") { showsCategories = false } }
                }
            }
            .presentationDetents([.medium, .large])
        }
    }

    private func refreshRecords() async {
        guard !refreshing, !loadingRecords else { return }
        refreshing = true
        defer { refreshing = false }
        let selection = selectedSemester
        await model.refreshLiveData(force: true)
        guard !Task.isCancelled, selectedSemester == selection else { return }
        await loadRecords(refreshSemesters: true)
        if historyExpanded { await loadHistory(force: true) }
        guard !Task.isCancelled, selectedSemester == selection else { return }
        PocketVoiceOver.announce(recordsError ?? historyError ?? "已更新")
    }

    private struct MeritItem: Identifiable {
        let id: [String]
        let row: PocketRecordRow
    }

    private func meritRows(_ rows: [PocketRecordRow]) -> [MeritItem] {
        var counts: [[String]: Int] = [:]
        return RecordDateOrder.newestFirst(rows, date: \.dateText).map { row in
            let fields = [row.dateText, row.category, row.countText, row.detail, row.group, row.yearTerm, row.checkDate, row.cleanDate]
            let occurrence = counts[fields, default: 0]
            counts[fields] = occurrence + 1
            return MeritItem(id: fields + [String(occurrence)], row: row)
        }
    }

    private func semesterMenu(_ records: PocketRecords) -> some View {
        Menu {
            ForEach(Array(records.semesters.enumerated()), id: \.offset) { index, label in
                Button {
                    guard semester != index else { return }
                    recordsError = nil
                    loadingRecords = model.usesLiveData
                    filter = "全部"
                    if model.usesLiveData {
                        let semesters = PocketLive.shared.recordSemesters
                        if semesters.indices.contains(index) { selectedSemester = semesters[index] }
                    } else {
                        demoSemester = index
                    }
                } label: {
                    if index == Int(records.semesterIndex) { Label(label, systemImage: "checkmark") } else { Text(label) }
                }
            }
        } label: {
            HStack(spacing: 8) {
                Text(records.semesters[Int(records.semesterIndex)])
                    .font(PocketFont.cardTitle)
                    .foregroundStyle(PocketColor.onSurface)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(PocketColor.primary)
            }
            .padding(.horizontal, 18)
            .frame(minHeight: 48)
            .pocketGlass(in: .capsule, interactive: true)
        }
        .accessibilityLabel("選擇學期，目前為\(records.semesters[Int(records.semesterIndex)])")
        .accessibilityIdentifier("records-semester")
    }

    @ViewBuilder
    private func summary(_ records: PocketRecords) -> some View {
        PocketCard(fill: PocketColor.primaryContainer) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("學期摘要")
                        .font(PocketFont.cardTitle)
                        .foregroundStyle(PocketColor.onSurface)
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    if kind == .attendance {
                        Button {
                            showsCategories = true
                        } label: {
                            Label("全部分類", systemImage: "chevron.right")
                                .labelStyle(TrailingIconLabelStyle())
                                .font(.subheadline.weight(.semibold))
                        }
                        .disabled(records.summary.isEmpty)
                        .accessibilityIdentifier("records-categories")
                    }
                }
                let counts = records.highlights
                if counts.isEmpty {
                    Text(records.summary.isEmpty ? "所選學期沒有缺曠統計" : "查看全部分類，核對校方統計數量")
                        .font(.subheadline)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                } else {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: PocketMetrics.cardSpacing)], spacing: PocketMetrics.cardSpacing) {
                        ForEach(counts, id: \.category) { item in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.category)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(PocketColor.onSurfaceVariant)
                                Text("\(item.count)")
                                    .font(PocketFont.display(30, relativeTo: .title))
                                    .monospacedDigit()
                                    .foregroundStyle(item.isConcern ? PocketColor.negative : PocketColor.onSurface)
                            }
                            .padding(16)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(PocketColor.background.opacity(0.6), in: .rect(cornerRadius: PocketMetrics.innerRadius, style: .continuous))
                            .accessibilityElement(children: .combine)
                        }
                    }
                }
            }
        }
    }

    private func meritSummary(_ records: PocketRecords) -> some View {
        PocketCard(fill: PocketColor.primaryContainer) {
            VStack(alignment: .leading, spacing: 8) {
                Text("學期摘要")
                    .font(PocketFont.cardTitle)
                    .accessibilityAddTraits(.isHeader)
                Text("依校方分類查看獎懲紀錄")
                    .font(.subheadline)
                Picker("分類", selection: $filter) {
                    ForEach(PocketCampusStore.shared.meritFilters(), id: \.self) { Text($0).tag($0) }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("records-filter")
                if records.rows.isEmpty {
                    Text(records.summary.isEmpty ? "所選學期沒有獎懲紀錄" : records.emptyText)
                        .font(.subheadline)
                }
            }
            .foregroundStyle(PocketColor.onPrimaryContainer)
        }
    }

    /// Android's 查看歷年統計: collapsed at first, loaded on first open.
    private var historySection: some View {
        let history = kind == .attendance ? PocketCampusStore.shared.attendanceHistory() : PocketCampusStore.shared.meritHistory()
        return PocketCard {
            VStack(alignment: .leading, spacing: 12) {
                Button {
                    withAnimation(reduceMotion ? nil : .snappy) { historyExpanded.toggle() }
                    if historyExpanded, history == nil { Task { await loadHistory(force: false) } }
                } label: {
                    HStack(spacing: 12) {
                        PocketIconTile(systemImage: "chart.bar", semantic: true)
                        Text("查看歷年統計")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurface)
                        Spacer()
                        if historyError != nil {
                            Text("待重試").font(.caption.weight(.semibold)).foregroundStyle(PocketColor.negative)
                        } else if loadingHistory {
                            ProgressView()
                        }
                        Image(systemName: historyExpanded ? "chevron.up" : "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                            .accessibilityHidden(true)
                    }
                    .frame(minHeight: 44)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityValue(historyExpanded ? "已展開" : "已收合")
                .accessibilityIdentifier("records-history")

                if historyExpanded {
                    if let historyError {
                        if history != nil {
                            Text("更新未完成，以下顯示上次成功資料").font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                        }
                        Text(historyError).font(.footnote).foregroundStyle(PocketColor.negative)
                        Button("重試") { Task { await loadHistory(force: true) } }.font(.subheadline.weight(.semibold))
                    }
                    if let history {
                        if history.rows.isEmpty {
                            Text("沒有歷年統計資料").font(.subheadline).foregroundStyle(PocketColor.onSurfaceVariant)
                        } else {
                            Text(history.note).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                            RecordHistoryTable(history: history)
                        }
                    } else if historyError == nil {
                        ProgressView("正在查詢").font(.footnote)
                    }
                }
            }
        }
    }

    private func loadRecords(refreshSemesters: Bool = false) async {
        guard model.usesLiveData, let live = model.live else { return }
        recordRequest += 1
        let request = recordRequest
        loadingRecords = true
        let error = await live.loadRecords(selected: selectedSemester, refreshSemesters: refreshSemesters)
        guard !Task.isCancelled, request == recordRequest else { return }
        recordsError = error
        loadingRecords = false
    }

    private func loadHistory(force: Bool) async {
        guard let live = model.account else { return }
        loadingHistory = true
        historyError = await live.loadRecordHistory(merits: kind == .merits)
        loadingHistory = false
    }
}

private struct TrailingIconLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) {
            configuration.title
            configuration.icon.imageScale(.small)
        }
    }
}

/// Category column fixed, six halves scrolling sideways, as Android's table.
private struct RecordHistoryTable: View {
    @ScaledMetric(relativeTo: .subheadline) private var categoryWidth = 84.0
    @ScaledMetric(relativeTo: .subheadline) private var valueWidth = 60.0
    @ScaledMetric(relativeTo: .subheadline) private var headerHeight = 36.0
    @ScaledMetric(relativeTo: .subheadline) private var rowHeight = 44.0
    let history: PocketRecordHistory

    var body: some View {
        HStack(alignment: .top, spacing: 0) {
            VStack(alignment: .leading, spacing: 0) {
                cell("類別", header: true).frame(width: categoryWidth, alignment: .leading)
                ForEach(history.rows, id: \.category) { row in
                    Divider()
                    cell(row.category, header: false).frame(width: categoryWidth, alignment: .leading)
                }
            }
            .accessibilityHidden(true)
            ScrollView(.horizontal) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 0) {
                        ForEach(history.terms, id: \.self) { cell($0, header: true).frame(width: valueWidth) }
                    }
                    .accessibilityHidden(true)
                    ForEach(history.rows, id: \.category) { row in
                        Divider()
                        HStack(spacing: 0) {
                            ForEach(Array(row.cells.enumerated()), id: \.offset) { index, value in
                                cell(value, header: false)
                                    .frame(width: valueWidth)
                                    .monospacedDigit()
                                    .accessibilityLabel(row.descriptions[index])
                            }
                        }
                    }
                }
            }
            .scrollIndicators(.visible)
            .defaultScrollAnchor(.leading, for: .alignment)
        }
        .accessibilityIdentifier("records-history-table")
    }

    private func cell(_ text: String, header: Bool) -> some View {
        Text(text)
            .font(header ? .caption.weight(.semibold) : .subheadline)
            .foregroundStyle(header ? PocketColor.onSurfaceVariant : PocketColor.onSurface)
            .lineLimit(2)
            .frame(height: header ? headerHeight : rowHeight)
    }
}

private struct RecordRow: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    let row: PocketRecordRow
    let isAttendance: Bool
    @State private var expanded = false

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            VStack(alignment: .leading, spacing: 4) {
                let layout = typeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                    : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
                layout {
                    Label(
                        isAttendance ? row.category : "\(row.category) \(row.countText)",
                        systemImage: "circle.fill"
                    )
                    .labelStyle(RecordMarkerLabelStyle())
                    .font(.body.weight(.semibold))
                    .foregroundStyle(PocketColor.onSurface)
                    if isAttendance {
                        if !typeSize.isAccessibilitySize { Spacer(minLength: 8) }
                        Text("節數 \(row.countText.replacingOccurrences(of: " 節", with: ""))")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                if !row.detail.isEmpty {
                    Text(row.detail)
                        .font(isAttendance ? .subheadline : .body)
                        .foregroundStyle(isAttendance ? PocketColor.onSurfaceVariant : PocketColor.onSurface)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !isAttendance, !row.dateText.isEmpty {
                    Text("發生日期：\(row.dateText)")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
            .accessibilityElement(children: .combine)
            if !isAttendance {
                Button {
                    withAnimation(reduceMotion ? nil : .snappy) { expanded.toggle() }
                } label: {
                    Label(expanded ? "收合核定資訊" : "查看核定資訊", systemImage: expanded ? "chevron.up" : "chevron.down")
                        .labelStyle(TrailingIconLabelStyle())
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .accessibilityValue(expanded ? "已展開" : "已收合")
                .accessibilityIdentifier("record-approval-\(row.id)")
                if expanded {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("校方分類：\(row.group.isEmpty ? "未分類" : row.group)")
                        if !row.yearTerm.isEmpty { Text("學期：\(row.yearTerm)") }
                        if !row.checkDate.isEmpty { Text("核定日期：\(row.checkDate)") }
                        if !row.cleanDate.isEmpty { Text("銷過日期：\(row.cleanDate)") }
                    }
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(PocketColor.onSurfaceVariant)
                    .accessibilityElement(children: .combine)
                }
            }
            Divider()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
    }
}

private struct RecordMarkerLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 12) {
            configuration.icon
                .font(.system(size: 10))
                .foregroundStyle(PocketColor.primary)
                .accessibilityHidden(true)
            configuration.title
        }
    }
}
