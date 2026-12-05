import PocketShared
import SwiftUI

/// Android waits this long after the last keystroke before searching.
private let searchDelay: Duration = .milliseconds(350)

/// One selectable result row; the selected one carries a checkmark and the selected trait.
private struct ChoiceRow: View {
    let title: String
    let detail: String
    let selected: Bool
    let identifier: String
    let pick: () -> Void

    var body: some View {
        Button(action: pick) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(PocketColor.onSurface)
                    if !detail.isEmpty {
                        Text(detail).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                }
                Spacer(minLength: 0)
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(PocketColor.primary).accessibilityHidden(true)
                }
            }
            .contentShape(.rect)
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier(identifier)
    }
}

private struct SearchField: View {
    let prompt: String
    @Binding var text: String
    let identifier: String

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(PocketColor.onSurfaceVariant).accessibilityHidden(true)
            TextField(prompt, text: $text)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .accessibilityLabel(prompt)
                .accessibilityIdentifier(identifier)
            if !text.isEmpty {
                Button("清除搜尋", systemImage: "xmark.circle.fill") { text = "" }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.borderless)
                    .foregroundStyle(PocketColor.onSurfaceVariant)
            }
        }
    }
}

private struct SelectedLine: View {
    let choice: PocketChoice?

    var body: some View {
        if let choice {
            VStack(alignment: .leading, spacing: 2) {
                Text("已選擇：\(choice.title)").font(.body.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                if !choice.detail.isEmpty {
                    Text(choice.detail).font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("widget-selection")
        }
    }
}

/// Weather: any Taiwan township from the offline catalogue, and the widget's own data source.
struct WeatherWidgetSettings: View {
    @Environment(AppModel.self) private var model
    let widget: PocketWidget
    @State private var query = ""
    @State private var results: [PocketChoice] = []
    @State private var searching = false
    @State private var showingKey = false
    @State private var hasKey: Bool?

    var body: some View {
        Section {
            SelectedLine(choice: widget.selection)
            SearchField(prompt: "搜尋鄉鎮市區，例如：中壢", text: $query, identifier: "weather-search")
            if searching {
                ProgressView().frame(maxWidth: .infinity)
            } else if !query.trimmingCharacters(in: .whitespaces).isEmpty && results.isEmpty {
                Text("找不到符合的結果").foregroundStyle(PocketColor.onSurfaceVariant).accessibilityIdentifier("search-empty")
            }
            ForEach(results) { item in
                ChoiceRow(title: item.title, detail: item.detail, selected: item.id == widget.selectionId, identifier: "choice-\(item.id)") {
                    model.editDashboard { $0.setWeather(layout: $1, id: widget.id, locationId: item.id, source: widget.weatherSource) }
                    query = ""
                }
            }
        } header: {
            Text("地點")
        }
        .task(id: query) {
            let input = query.trimmingCharacters(in: .whitespaces)
            guard !input.isEmpty else {
                results = []
                searching = false
                return
            }
            searching = true
            defer { searching = false }
            do { try await Task.sleep(for: searchDelay) } catch { return }
            results = model.searchWeatherLocations(input)
        }

        Section {
            sourceRow("OPEN_METEO", title: "Open-Meteo", detail: "免設定，全球天氣模型", enabled: true)
            sourceRow("CWA", title: "中央氣象署", detail: "臺灣鄉鎮預報，需要授權碼", enabled: widget.supportsCwa) {
                Button("設定中央氣象署授權碼", systemImage: "key") { showingKey = true }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.borderless)
                    .foregroundStyle(PocketColor.primary)
                    .frame(minWidth: 44, minHeight: 44)
                    .accessibilityIdentifier("weather-cwa-key")
            }
            if widget.weatherSource == "CWA" && hasKey == false {
                Text("尚未設定授權碼，請點右側按鈕設定。")
                    .font(.footnote).foregroundStyle(PocketColor.negative)
                    .accessibilityIdentifier("weather-cwa-missing")
            }
        } header: {
            Text("資料來源")
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                if !widget.supportsCwa { Text("這個地點沒有中央氣象署的鄉鎮預報。") }
                Text(widget.weatherSource == "CWA"
                     ? "資料來源／交通部中央氣象署；依政府資料開放授權條款提供。"
                     : "資料來源／Open-Meteo.com；依 CC BY 4.0 提供。")
            }
        }
        .task(id: showingKey) { if !showingKey { hasKey = await model.hasCwaKey() } }
        .sheet(isPresented: $showingKey) {
            NavigationStack {
                Form { CwaKeySection() }
                    .scrollContentBackground(.hidden)
                    .background(PocketColor.background.ignoresSafeArea())
                    .navigationTitle("中央氣象署授權碼")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) { Button("完成") { showingKey = false } }
                    }
            }
        }
    }

    private func sourceRow(
        _ id: String, title: String, detail: String, enabled: Bool,
        @ViewBuilder trailing: () -> some View = { EmptyView() }
    ) -> some View {
        HStack(spacing: 8) {
            ChoiceRow(title: title, detail: detail, selected: widget.weatherSource == id, identifier: "weather-source-\(id)") {
                model.editDashboard { $0.setWeather(layout: $1, id: widget.id, locationId: widget.selectionId, source: id) }
            }
            .buttonStyle(.borderless)
            .disabled(!enabled)
            trailing()
        }
    }
}

/// YouBike: searches the public station list (demo stations in demo mode), like Android's sheet.
struct YouBikeWidgetSettings: View {
    @Environment(AppModel.self) private var model
    let widget: PocketWidget
    @State private var query = ""
    @State private var retry = 0
    @State private var results: [YouBikeStation] = []
    @State private var searching = false
    @State private var failed = false

    var body: some View {
        Section {
            SelectedLine(choice: widget.selection)
            SearchField(prompt: "搜尋站名、行政區或地址", text: $query, identifier: "youbike-search")
            if searching {
                ProgressView().frame(maxWidth: .infinity)
            } else if failed {
                HStack {
                    Text("搜尋失敗，請重試").foregroundStyle(PocketColor.negative)
                    Spacer()
                    Button("重試") { retry += 1 }.buttonStyle(.borderless).accessibilityIdentifier("search-retry")
                }
            } else if !query.trimmingCharacters(in: .whitespaces).isEmpty && results.isEmpty {
                Text("找不到符合的結果").foregroundStyle(PocketColor.onSurfaceVariant).accessibilityIdentifier("search-empty")
            }
            ForEach(results, id: \.id) { station in
                ChoiceRow(
                    title: station.name,
                    detail: [station.district, station.address].filter { !$0.isEmpty }.joined(separator: " · "),
                    selected: station.id == widget.selectionId,
                    identifier: "choice-\(station.id)"
                ) {
                    model.editDashboard { $0.selectYouBikeStation(layout: $1, id: widget.id, station: station) }
                    query = ""
                }
            }
        } header: {
            Text("站點")
        }
        .task(id: "\(query)#\(retry)") {
            let input = query.trimmingCharacters(in: .whitespaces)
            failed = false
            guard !input.isEmpty else {
                results = []
                searching = false
                return
            }
            searching = true
            defer { searching = false }
            do { try await Task.sleep(for: searchDelay) } catch { return }
            do {
                results = try await model.searchYouBikeStations(input)
            } catch {
                guard !Task.isCancelled, PocketError(error).kind != .cancelled else { return }
                results = []
                failed = true
            }
        }
    }
}

/// Countdown target: a personal or school event, filtered by source and search like Android's.
struct CountdownEventChoices: View {
    private enum Source: String, CaseIterable, Identifiable {
        case all = "全部", personal = "個人", school = "學校"
        var id: Self { self }
    }

    @Environment(AppModel.self) private var model
    let widget: PocketWidget
    @State private var query = ""
    @State private var source = Source.all
    @State private var creating: PersonalEventEditor.Request?

    var body: some View {
        let input = query.trimmingCharacters(in: .whitespaces)
        let matches = { (title: String) in input.isEmpty || title.localizedCaseInsensitiveContains(input) }
        let events = PocketDashboard.shared.countdownEvents(clock: model.clock)
        let now = model.now
        let personal = model.personalCalendar.events
            .filter { ($0.bounds?.end ?? .distantPast) > now && matches($0.title) }
            .sorted { ($0.bounds?.start ?? .distantPast) < ($1.bounds?.start ?? .distantPast) }
        let school = events.filter { matches($0.title) }
        let selected = widget.selectionId
        Group {
            Section {
                if !selected.isEmpty && !events.contains(where: { $0.id == selected })
                    && model.personalCalendar.event(id: selected) == nil {
                    Text("找不到原本連結的行程，請重新選擇。")
                        .font(.footnote).foregroundStyle(PocketColor.onSurfaceVariant)
                }
                Picker("來源", selection: $source) {
                    ForEach(Source.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("countdown-source")
                SearchField(prompt: "搜尋個人或學校行程", text: $query, identifier: "countdown-search")
                Button("新增個人行程", systemImage: "plus") { creating = .init(event: nil, day: now) }
                    .disabled(model.personalCalendar.readFailed)
                    .accessibilityIdentifier("countdown-new-personal")
            }
            if source != .school {
                Section("個人行程") {
                    if model.personalCalendar.readFailed {
                        Button("個人行程讀取失敗，重試") { model.personalCalendar.reload() }
                    } else if personal.isEmpty {
                        Text("沒有符合的個人行程").foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    ForEach(personal) { event in
                        ChoiceRow(title: event.title, detail: Self.detail(event), selected: event.id == selected,
                                  identifier: "choice-\(event.id)") { choose(event) }
                    }
                }
            }
            if source != .personal {
                Section("學校行程") {
                    if school.isEmpty {
                        Text("沒有符合的學校行程").foregroundStyle(PocketColor.onSurfaceVariant)
                    }
                    ForEach(school) { item in
                        ChoiceRow(title: item.title, detail: item.detail, selected: item.id == selected,
                                  identifier: "choice-\(item.id)") {
                            model.editDashboard {
                                $0.setSchoolEvent(layout: $1, id: widget.id, eventId: item.id, clock: model.clock)
                            }
                        }
                    }
                }
            }
        }
        .sheet(item: $creating) { request in
            PersonalEventEditor(request: request, onSaved: { event in
                choose(event)
                source = .personal
            })
        }
    }

    private func choose(_ event: PersonalCalendarEvent) {
        model.editDashboard { $0.setPersonalEvent(layout: $1, id: widget.id, eventId: event.id) }
    }

    private static func detail(_ event: PersonalCalendarEvent) -> String {
        guard let start = event.bounds?.start else { return "" }
        return event.isAllDay ? SchoolCalendar.key(start) : "\(SchoolCalendar.key(start)) \(SchoolCalendar.time(start))"
    }
}

/// Announcements: which kind of announcement fills the list first.
struct AnnouncementPrioritySettings: View {
    @Environment(AppModel.self) private var model
    let widget: PocketWidget

    var body: some View {
        let order = widget.priorities
        Section {
            ForEach(Array(order.enumerated()), id: \.element.id) { index, item in
                HStack(spacing: 12) {
                    Text("\(index + 1)").font(.body.monospacedDigit().weight(.semibold)).foregroundStyle(PocketColor.primary)
                        .frame(minWidth: 20)
                    Text(item.title).foregroundStyle(PocketColor.onSurface)
                    Spacer(minLength: 0)
                    Button("提高「\(item.title)」優先順序", systemImage: "chevron.up") { move(order, index, by: -1) }
                        .disabled(index == 0)
                        .accessibilityIdentifier("priority-up-\(item.id)")
                    Button("降低「\(item.title)」優先順序", systemImage: "chevron.down") { move(order, index, by: 1) }
                        .disabled(index == order.count - 1)
                        .accessibilityIdentifier("priority-down-\(item.id)")
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.borderless)
                .accessibilityElement(children: .combine)
                .accessibilityLabel("第 \(index + 1) 優先：\(item.title)")
                .accessibilityActions {
                    if index > 0 { Button("提高優先順序") { move(order, index, by: -1) } }
                    if index < order.count - 1 { Button("降低優先順序") { move(order, index, by: 1) } }
                }
                .accessibilityIdentifier("priority-\(item.id)")
            }
        } header: {
            Text("優先順序")
        } footer: {
            Text("越上方越優先")
        }
    }

    private func move(_ order: [PocketChoice], _ index: Int, by offset: Int) {
        var ids = order.map(\.id)
        ids.swapAt(index, index + offset)
        model.editDashboard { $0.setAnnouncementPriority(layout: $1, id: widget.id, order: ids) }
    }
}

/// Calendar: optionally hides events that last longer than a number of days.
struct LongEventSettings: View {
    @Environment(AppModel.self) private var model
    let widget: PocketWidget

    var body: some View {
        let days = Int(widget.maxEventDurationDays)
        Section {
            Toggle("隱藏長行程", isOn: Binding(
                get: { days > 0 },
                set: { on in model.editDashboard { $0.setMaxEventDuration(layout: $1, id: widget.id, days: on ? 7 : 0) } }
            ))
            .accessibilityIdentifier("calendar-hide-long")
            if days > 0 {
                Stepper(value: Binding(
                    get: { days },
                    set: { value in model.editDashboard { $0.setMaxEventDuration(layout: $1, id: widget.id, days: Int32(value)) } }
                ), in: 1...365) {
                    Text("超過 \(days) 天不顯示")
                }
                .accessibilityIdentifier("calendar-max-days")
            }
        }
    }
}
