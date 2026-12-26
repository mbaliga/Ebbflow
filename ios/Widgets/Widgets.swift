import AppIntents
import SwiftUI
import WidgetKit

@main
struct EbbflowWidgets: WidgetBundle {
    var body: some Widget { TodayWidget(); LogWidget(); LogControl() }
}

struct Moment: TimelineEntry { var date: Date; var glance: Glance? }

struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Moment { Moment(date: .now, glance: .example) }
    func getSnapshot(in context: Context, completion: @escaping (Moment) -> Void) { completion(Moment(date: .now, glance: context.isPreview ? .example : Glance.read())) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<Moment>) -> Void) {
        // Yesterday's picture is not today's: it goes blank at midnight until the app has looked again.
        let g = Glance.read(), cal = Calendar.current, midnight = cal.startOfDay(for: .now.addingTimeInterval(86_400))
        let fresh = g.map { cal.isDate($0.day, inSameDayAs: .now) } ?? false
        completion(Timeline(entries: [Moment(date: .now, glance: fresh ? g : g?.blank), Moment(date: midnight, glance: g?.blank)], policy: .after(midnight)))
    }
}

/// Tells a face which size it is drawn at.
private struct Fitted<Face: View>: View {
    @Environment(\.widgetFamily) private var family
    @ViewBuilder let face: (WidgetFamily) -> Face
    var body: some View { face(family) }
}

struct TodayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "today", provider: Provider()) { m in Fitted { family in TodayFace(glance: m.glance, family: family) }.containerBackground(Look.ground, for: .widget) }
            .configurationDisplayName("Today").description("Among days like it.")
            .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular, .accessoryInline])
    }
}

/// One tap logs. The number is today's, so a tap can be seen to land.
struct LogWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "log", provider: Provider()) { m in
            Fitted { family in LogFace(quick: m.glance?.quick ?? [], family: family) }.containerBackground(Look.ground, for: .widget)
        }
        .configurationDisplayName("Log").description("One tap.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct ControlChoice: ControlConfigurationIntent {
    static let title: LocalizedStringResource = "Log"
    @Parameter(title: "Habit") var habit: QuickEntity?
}

struct LogControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        AppIntentControlConfiguration(kind: "log.control", provider: ChoiceProvider()) { q in
            ControlWidgetButton(action: LogIntent(q)) { Label(q.label, systemImage: q.symbol) }
        }
        .displayName("Log")
    }
}

struct ChoiceProvider: AppIntentControlValueProvider {
    func previewValue(configuration: ControlChoice) -> Glance.Quick { let q = find(configuration); return q.key.isEmpty ? Glance.example.quick[0] : q }
    func currentValue(configuration: ControlChoice) async throws -> Glance.Quick { find(configuration) }
    private func find(_ c: ControlChoice) -> Glance.Quick {
        // Never another habit than the one that was chosen: without it, a press says what to do.
        let all = Glance.read()?.quick ?? [], none = Glance.Quick(key: "", label: "Choose a habit", symbol: "questionmark", step: 0, text: "", done: false)
        guard let id = c.habit?.id else { return all.first ?? none }
        return all.first { $0.key == id } ?? none
    }
}
