import SwiftUI

extension View {
    func pocketPlaceholder(_ label: String) -> some View {
        redacted(reason: .placeholder)
            .allowsHitTesting(false)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
    }
}

enum PocketVoiceOver {
    static func announce(_ message: String) {
        AccessibilityNotification.Announcement(message).post()
    }

    static func results(_ count: Int, unit: String = "則") {
        announce("找到 \(count) \(unit)")
    }
}
