import SwiftUI

/// Hardware keyboard shortcuts (iPad, and iPhone with a keyboard). Hold ⌘ to list them.
struct PocketCommands: Commands {
    let model: AppModel
    @FocusedValue(\.pocketWeekStep) private var weekStep
    @FocusedValue(\.pocketRefresh) private var screenRefresh

    private var canNavigate: Bool { model.hasCompletedOnboarding && !model.lock.isLocked }

    var body: some Commands {
        CommandMenu("前往") {
            ForEach(Array(PocketTab.allCases.enumerated()), id: \.element) { index, tab in
                Button(tab.title) { show(tab) }
                    .keyboardShortcut(KeyEquivalent(Character(String(index + 1))), modifiers: .command)
                    .disabled(!canNavigate)
            }
            Divider()
            // Opening 搜尋 closes sheets, so it waits while a personal event has unsaved changes.
            Button("搜尋") { open(.campus, routes: [.campusSearch]) }
                .keyboardShortcut("f", modifiers: .command)
                .disabled(!canNavigate || model.unsavedEditor != nil)
            Button("重新整理") {
                let refresh = screenRefresh
                Task { if let refresh { await refresh.run() } else { await model.refreshLiveData(force: true) } }
            }
                .keyboardShortcut("r", modifiers: .command)
                .disabled(!canNavigate)
            Button("新增個人行程") { model.open(.newPersonalEvent) }
                .keyboardShortcut("n", modifiers: .command)
                .disabled(!canNavigate)
        }
        CommandMenu("課表") {
            let step = model.selectedTab == .schedule && canNavigate ? weekStep : nil
            Button("上一週") { model.stepScheduleWeek(-1) }
                .keyboardShortcut(.leftArrow, modifiers: .command)
                .disabled(step?.canMove(-1) != true)
            Button("下一週") { model.stepScheduleWeek(1) }
                .keyboardShortcut(.rightArrow, modifiers: .command)
                .disabled(step?.canMove(1) != true)
        }
    }

    private func show(_ tab: PocketTab) {
        guard tab != model.selectedTab else { return }
        model.select(tab)
    }

    private func open(_ tab: PocketTab, routes: [PocketRoute]) {
        AppModel.dismissPresentedSheets()
        model.showingPersonal = false
        model.selectedTab = tab
        model.paths[tab] = routes
    }
}

/// 課表's week, moved by ⌘← / ⌘→ within the weeks the school lists.
struct PocketWeekStep {
    var offsets: [Int]
    var current: Int
    var set: (Int) -> Void

    /// Without the school's week list every week is reachable, as with the on-screen arrows.
    private func target(_ delta: Int) -> Int? {
        if offsets.isEmpty { return current + delta }
        let sorted = offsets.sorted()
        return delta < 0 ? sorted.last { $0 < current } : sorted.first { $0 > current }
    }

    func canMove(_ delta: Int) -> Bool { target(delta) != nil }

    func move(_ delta: Int) {
        if let offset = target(delta) { set(offset) }
    }
}

extension FocusedValues {
    @Entry var pocketWeekStep: PocketWeekStep?
    @Entry var pocketRefresh: PocketRefresh?
}

/// What ⌘R reloads on the visible page: the exam or week it shows, not only the defaults.
struct PocketRefresh {
    let run: @MainActor () async -> Void
}
