import CoreText
import SwiftUI
import WidgetKit

@main
struct PocketWidgetBundle: WidgetBundle {
    init() {
        WidgetFonts.register()
    }

    var body: some Widget {
        ScheduleWidget()
        LessonLiveActivity()
        OpenScheduleControl()
        CoursePauseControl()
    }
}

/// Extensions do not always honour `UIAppFonts`, so the bundled faces are
/// registered explicitly; a failure only falls back to the system font.
enum WidgetFonts {
    static func register() {
        for name in ["Huninn-Regular", "Outfit-Bold-Subset"] {
            guard let url = Bundle.main.url(forResource: name, withExtension: "ttf") else { continue }
            CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
        }
    }
}

struct ScheduleWidget: Widget {
    var body: some WidgetConfiguration {
        // Same kind as the former static widget, so placed widgets carry over with the defaults.
        AppIntentConfiguration(
            kind: PocketPlatformID.scheduleWidgetKind,
            intent: ScheduleWidgetConfigurationIntent.self,
            provider: ScheduleTimelineProvider()
        ) { entry in
            ScheduleWidgetView(glance: entry.isPreview ? entry.glance : PocketIntentPrivacy.widgetGlance(
                entry.glance, authority: entry.authority, store: .shared
            ))
                .environment(\.scheduleWidgetOptions, entry.options)
                .widgetURL(PocketPlatformID.scheduleLink)
        }
        .configurationDisplayName("課表")
        .description("查看現在與接下來的課程。")
        .supportedFamilies([
            .systemSmall, .systemMedium, .systemLarge,
            .accessoryRectangular, .accessoryCircular, .accessoryInline,
        ])
    }
}

struct ScheduleEntry: TimelineEntry {
    let date: Date
    let glance: ScheduleGlance
    var options = ScheduleWidgetOptions()
    var isPreview = false
    var authority: ScheduleSnapshotAuthority?
}

/// Reads the App Group snapshot, its authority metadata and the 今天／明天 flag and nothing else:
/// no network or Keychain. Without a current authority it shows the signed-out empty state.
/// Entries fall on the boundaries the shared resolver chose.
struct ScheduleTimelineProvider: AppIntentTimelineProvider {
    var store = ScheduleSnapshotStore.shared

    func placeholder(in context: Context) -> ScheduleEntry {
        ScheduleEntry(date: .now, glance: ScheduleGlance(state: .empty, date: .now))
    }

    func snapshot(for configuration: ScheduleWidgetConfigurationIntent, in context: Context) async -> ScheduleEntry {
        let now = Date()
        let options = configuration.options
        // The gallery preview shows made-up lessons, never the student's.
        let projection = PocketIntentPrivacy.widgetSnapshot(from: store)
        let glance = context.isPreview
            ? ScheduleSnapshot.sample(now: now).glance(at: now, options: options)
            : projection?.snapshot.glance(at: now, options: options, nextDayShownOn: Self.nextDayShownOn(in: context))
                ?? ScheduleGlance(state: .empty, date: now)
        return ScheduleEntry(date: now, glance: glance, options: options, isPreview: context.isPreview, authority: projection?.authority)
    }

    func timeline(for configuration: ScheduleWidgetConfigurationIntent, in context: Context) async -> Timeline<ScheduleEntry> {
        let now = Date()
        let options = configuration.options
        guard let projection = PocketIntentPrivacy.widgetSnapshot(from: store) else {
            // The app reloads timelines whenever it publishes or clears the snapshot.
            return Timeline(entries: [ScheduleEntry(date: now, glance: ScheduleGlance(state: .empty, date: now), options: options)], policy: .never)
        }
        let snapshot = projection.snapshot
        let shownOn = Self.nextDayShownOn(in: context)
        let entries = snapshot.timelineDates(from: now).map {
            ScheduleEntry(date: $0, glance: snapshot.glance(at: $0, options: options, nextDayShownOn: shownOn),
                          options: options, authority: projection.authority)
        }
        return Timeline(entries: entries, policy: snapshot.timelineContinues(from: now) ? .atEnd : .never)
    }

    /// Only the sizes that show the 今天／明天 button follow it; the others always show today.
    private static func nextDayShownOn(in context: Context) -> Int64? {
        context.family == .systemMedium || context.family == .systemLarge ? ScheduleWidgetDay.shownOn() : nil
    }
}
