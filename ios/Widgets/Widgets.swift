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

extension Glance {
    var blank: Glance { Glance(day: .now, headline: "", rows: [], quick: quick.map { var q = $0; q.today = 0; return q }) }
    static let example = Glance(day: .now, headline: "Like most Wednesdays", rows: [
        .init(key: "steps", label: "Steps", value: "6,240", reading: "As usual", days: [0.1, 0.3, 0.4, 0.45, 0.5, 0.6, 0.8], today: 0.5, box: [0.1, 0.3, 0.45, 0.6, 0.8]),
        .init(key: "sleep.minutes", label: "Sleep", value: "7 h 10", reading: "High", days: [0.2, 0.3, 0.35, 0.5, 0.6], today: 0.8, box: nil),
        .init(key: "hr.resting", label: "Resting heart rate", value: "58", reading: "As usual", days: [0.3, 0.4, 0.5, 0.55], today: 0.45, box: nil),
    ], quick: [.init(key: "water.ml", label: "Water", symbol: "drop", step: 250, unit: "ml", today: 750), .init(key: "habit.reading", label: "Reading", symbol: "book", step: 1, unit: "", today: 0),
               .init(key: "caffeine.mg", label: "Coffee", symbol: "cup.and.saucer", step: 80, unit: "mg", today: 80), .init(key: "mindful.minutes", label: "Mindful", symbol: "leaf", step: 5, unit: "min", today: 0)])
}

struct TodayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "today", provider: Provider()) { TodayFace(moment: $0).containerBackground(Look.ground, for: .widget) }
            .configurationDisplayName("Today").description("Among days like it.")
            .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular, .accessoryInline])
    }
}

struct TodayFace: View {
    @Environment(\.widgetFamily) private var family
    let moment: Moment
    var body: some View {
        let g = moment.glance, rows = g?.rows ?? []
        switch family {
        case .accessoryInline: Text(g?.headline.isEmpty == false ? g!.headline : "Ebbflow")
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 2) { ForEach(rows.prefix(3)) { r in HStack { Text(r.label).lineLimit(1); Spacer(); Text(r.value).monospacedDigit() }.font(.caption) } }.privacySensitive()
        default:
            VStack(alignment: .leading, spacing: family == .systemSmall ? 8 : 10) {
                if rows.isEmpty { Text("Open Ebbflow").font(.subheadline).foregroundStyle(Look.mid) } else {
                    Text(g?.headline ?? "").font(.subheadline).fontWeight(.medium).lineLimit(2)
                    ForEach(rows.prefix(family == .systemLarge ? 6 : 2)) { line($0) }
                }
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .foregroundStyle(Look.ink)
            .privacySensitive()
        }
    }

    private func line(_ r: Glance.Row) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            HStack { Text(r.label).foregroundStyle(Look.mid).lineLimit(1); Spacer(); Text(r.value).fontWeight(.medium).monospacedDigit() }.font(.caption)
            Canvas { c, size in
                let mid = size.height / 2
                func x(_ v: Double) -> CGFloat { 9 + CGFloat(v) * (size.width - 18) }
                if let b = r.box, b.count == 5 {
                    var l = Path(); l.move(to: CGPoint(x: x(b[0]), y: mid)); l.addLine(to: CGPoint(x: x(b[4]), y: mid)); c.stroke(l, with: .color(Look.ink.opacity(0.6)), lineWidth: 1)
                    let box = Path(roundedRect: CGRect(x: x(b[1]), y: mid - 5, width: max(x(b[3]) - x(b[1]), 1.5), height: 10), cornerRadius: 3)
                    c.fill(box, with: .color(Look.ground)); c.texture(.hatch, in: box, color: Look.ink, strength: 0.4); c.stroke(box, with: .color(Look.ink.opacity(0.7)), lineWidth: 1)
                }
                for v in r.days { c.fill(Path(ellipseIn: CGRect(x: x(v) - 1.5, y: mid - 1.5, width: 3, height: 3)), with: .color(Look.ink.opacity(0.45))) }
                if let t = r.today { c.lit(CGPoint(x: x(t), y: mid), r: 3.5) }
            }
            .frame(height: 16)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(r.label).accessibilityValue("\(r.value), \(r.reading)")
    }
}

/// One tap logs. The number is today's, so a tap can be seen to land.
struct LogWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "log", provider: Provider()) { m in
            LogFace(quick: m.glance?.quick ?? []).containerBackground(Look.ground, for: .widget)
        }
        .configurationDisplayName("Log").description("One tap.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct LogFace: View {
    @Environment(\.widgetFamily) private var family
    let quick: [Glance.Quick]
    var body: some View {
        let n = family == .systemSmall ? 4 : 8, cols = family == .systemSmall ? 2 : 4
        if quick.isEmpty { Text("Open Ebbflow").font(.subheadline).foregroundStyle(Look.mid) } else {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: cols), spacing: 10) {
                ForEach(quick.prefix(n)) { q in
                    Button(intent: LogIntent(q)) {
                        VStack(spacing: 3) {
                            Image(systemName: q.symbol).font(.title3).foregroundStyle(q.today > 0 ? Look.ink : Look.mid).frame(height: 24)
                            Text(q.label).font(.caption2).lineLimit(1).minimumScaleFactor(0.8)
                            Capsule().fill(q.today > 0 ? Look.radium : Look.faint).frame(width: 18, height: 3)
                        }
                        .frame(maxWidth: .infinity).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).foregroundStyle(Look.ink)
                    .accessibilityLabel("Log \(q.label)").accessibilityValue(q.today > 0 ? "\(q.today.formatted()) \(q.unit) today" : "None today")
                }
            }
        }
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
    func previewValue(configuration: ControlChoice) -> Glance.Quick { find(configuration) }
    func currentValue(configuration: ControlChoice) async throws -> Glance.Quick { find(configuration) }
    private func find(_ c: ControlChoice) -> Glance.Quick {
        let all = Glance.read()?.quick ?? Glance.example.quick
        return all.first { $0.key == c.habit?.id } ?? all.first ?? Glance.example.quick[0]
    }
}
