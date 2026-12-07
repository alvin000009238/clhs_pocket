import SwiftUI
import TipKit

enum PocketTip: String, Tip {
    case homeEdit, trendPoint, announcementSwipe, scheduleWeek

    var id: String { rawValue }

    var title: Text {
        switch self {
        case .homeEdit: Text("長按問候語編輯首頁")
        case .trendPoint: Text("點一下圖上的資料點查看明細")
        case .announcementSwipe: Text("滑動公告即可置頂或標為已讀")
        case .scheduleWeek: Text("長按週次箭頭選擇週次")
        }
    }

    var options: [any TipOption] { [MaxDisplayCount(1)] }

    static var isEnabled: Bool {
        !ProcessInfo.processInfo.arguments.contains("-disableTips") &&
            ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil
    }

    static func configure() {
        guard isEnabled else { return }
        try? Tips.configure([.displayFrequency(.immediate)])
    }

    func performed() {
        if Self.isEnabled { invalidate(reason: .actionPerformed) }
    }
}

struct PocketTipView: View {
    let tip: PocketTip

    var body: some View {
        if PocketTip.isEnabled {
            TipView(tip)
                .tipBackground(PocketColor.surfaceLow)
        }
    }
}
