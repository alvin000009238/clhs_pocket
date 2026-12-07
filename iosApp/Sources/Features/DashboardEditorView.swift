import PocketShared
import SwiftUI

/// Add, remove, reorder and resize home widgets. Every change goes through the
/// shared `PocketDashboard`, which owns validation and packing.
struct DashboardEditorView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var confirmingCancel = false

    var body: some View {
        let widgets = model.widgets(columns: 4)
        NavigationStack {
            List {
                Section {
                    ForEach(Array(widgets.enumerated()), id: \.element.id) { index, widget in
                        row(widget, index: index, count: widgets.count)
                    }
                    .onMove { source, destination in
                        guard let from = source.first else { return }
                        let target = destination > from ? destination - 1 : destination
                        model.editDashboard { $0.move(layout: $1, id: widgets[from].id, index: Int32(target)) }
                    }
                    .onDelete { offsets in
                        for index in offsets {
                            model.editDashboard { $0.remove(layout: $1, id: widgets[index].id) }
                        }
                    }
                } header: {
                    Text("首頁上的小工具")
                } footer: {
                    Text("長按拖曳可以調整順序，向左滑可移除。")
                }

                Section("新增小工具") {
                    ForEach(PocketDashboard.shared.widgetTypes(layout: model.dashboardDraft ?? model.dashboardLayout)) { type in
                        Button {
                            model.editDashboard { $0.add(layout: $1, type: type.type, clock: model.clock) }
                        } label: {
                            HStack(spacing: 12) {
                                PocketIconTile(systemImage: type.symbol, size: 40)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(type.title).font(.body.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                                    Text(type.canAdd ? type.detail : "已在首頁上")
                                        .font(.footnote)
                                        .foregroundStyle(PocketColor.onSurfaceVariant)
                                }
                                Spacer(minLength: 0)
                                Image(systemName: type.canAdd ? "plus.circle.fill" : "checkmark.circle")
                                    .font(.title3)
                                    .foregroundStyle(type.canAdd ? PocketColor.primary : PocketColor.outline)
                                    .accessibilityHidden(true)
                            }
                        }
                        .disabled(!type.canAdd)
                        .accessibilityIdentifier("add-widget-\(type.type)")
                        .accessibilityHint(type.canAdd ? "加入首頁" : "")
                    }
                }

                Section {
                    Button("還原預設配置", role: .destructive) { model.resetDashboard() }
                        .accessibilityIdentifier("dashboard-reset")
                }
            }
            .scrollContentBackground(.hidden)
            .background(PocketColor.background.ignoresSafeArea())
            .navigationTitle("編輯首頁")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        if model.dashboardHasChanges { confirmingCancel = true } else { close(save: false) }
                    }
                    .accessibilityIdentifier("dashboard-cancel")
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("復原", systemImage: "arrow.uturn.backward") { model.undoDashboardEdit() }
                        .disabled(!model.canUndoDashboard)
                        .accessibilityIdentifier("dashboard-undo")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { close(save: true) }.accessibilityIdentifier("dashboard-done")
                }
            }
            .confirmationDialog("要儲存首頁的變更嗎？", isPresented: $confirmingCancel, titleVisibility: .visible) {
                Button("儲存") { close(save: true) }
                Button("捨棄變更", role: .destructive) { close(save: false) }
                    .accessibilityIdentifier("dashboard-discard")
                Button("繼續編輯", role: .cancel) {}
            }
        }
        .interactiveDismissDisabled(model.dashboardHasChanges)
        .onAppear { if model.dashboardDraft == nil { model.beginDashboardEdit() } }
        // A swipe-down can only dismiss an unchanged draft. A changed one was closed by a deep link
        // and stays for 首頁 to reopen.
        .onDisappear { if !model.dashboardHasChanges { model.discardDashboardEdit() } }
    }

    private func close(save: Bool) {
        if save { model.saveDashboardEdit() } else { model.discardDashboardEdit() }
        dismiss()
    }

    private func row(_ widget: PocketWidget, index: Int, count: Int) -> some View {
        NavigationLink {
            WidgetSettingsView(widgetID: widget.id)
        } label: {
            HStack(spacing: 12) {
                PocketIconTile(systemImage: widget.symbol, size: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(widget.title).font(.body.weight(.medium)).foregroundStyle(PocketColor.onSurface)
                    Text("\(widget.summary) · \(widget.sizes.first { $0.isSelected }?.label ?? "")")
                        .font(.footnote)
                        .foregroundStyle(PocketColor.onSurfaceVariant)
                        .lineLimit(2)
                }
            }
        }
        .accessibilityIdentifier("dashboard-row-\(index)")
        .accessibilityActions {
            if index > 0 {
                Button("上移") { model.editDashboard { $0.move(layout: $1, id: widget.id, index: Int32(index - 1)) } }
            }
            if index < count - 1 {
                Button("下移") { model.editDashboard { $0.move(layout: $1, id: widget.id, index: Int32(index + 1)) } }
            }
            Button("移除") { model.editDashboard { $0.remove(layout: $1, id: widget.id) } }
        }
    }
}

/// Size, order and per-kind settings for one widget.
struct WidgetSettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let widgetID: String
    var showsDone = false


    var body: some View {
        let widgets = model.widgets(columns: 4)
        let index = widgets.firstIndex { $0.id == widgetID }
        Form {
            if let index {
                let widget = widgets[index]
                Section("尺寸") {
                    Picker("尺寸", selection: Binding(
                        get: { widget.sizes.first { $0.isSelected } ?? widget.sizes[0] },
                        set: { size in
                            model.editDashboard { $0.resize(layout: $1, id: widgetID, columns: size.columns, rows: size.rows) }
                        }
                    )) {
                        ForEach(widget.sizes, id: \.self) { Text($0.label).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("widget-size")
                }

                settings(widget)

                Section("順序") {
                    Button("往前移", systemImage: "arrow.up") {
                        model.editDashboard { $0.move(layout: $1, id: widgetID, index: Int32(index - 1)) }
                    }
                    .disabled(index == 0)
                    .accessibilityIdentifier("widget-move-up")
                    Button("往後移", systemImage: "arrow.down") {
                        model.editDashboard { $0.move(layout: $1, id: widgetID, index: Int32(index + 1)) }
                    }
                    .disabled(index == widgets.count - 1)
                    .accessibilityIdentifier("widget-move-down")
                }

                Section {
                    Button("從首頁移除", systemImage: "minus.circle", role: .destructive) {
                        model.editDashboard { $0.remove(layout: $1, id: widgetID) }
                        dismiss()
                    }
                    .accessibilityIdentifier("widget-remove")
                }
            }
        }
        .scrollDismissesKeyboard(.immediately)
        .scrollContentBackground(.hidden)
        .background(PocketColor.background.ignoresSafeArea())
        .navigationTitle(index.map { widgets[$0].title } ?? "小工具")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if showsDone {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
        }
    }

    @ViewBuilder
    private func settings(_ widget: PocketWidget) -> some View {
        switch widget.settings {
        case .weather:
            WeatherWidgetSettings(widget: widget)
        case .youbike:
            YouBikeWidgetSettings(widget: widget)
        case .countdown:
            CountdownEventChoices(widget: widget)
        case .list:
            Section {
                Stepper(value: Binding(
                    get: { Int(widget.limit) },
                    set: { limit in model.editDashboard { $0.setListLimit(layout: $1, id: widgetID, limit: Int32(limit)) } }
                ), in: 1...20) {
                    Text("最多顯示 \(widget.limit) 則")
                }
                .accessibilityIdentifier("widget-limit")
            } header: {
                Text("顯示數量")
            }
            if widget.type == "announcements" {
                AnnouncementPrioritySettings(widget: widget)
            } else if widget.type == "calendar" {
                LongEventSettings(widget: widget)
            }
        default:
            EmptyView()
        }
    }

}
