import AppIntents
import SwiftUI
import WidgetKit

// What the widgets draw. The app has them too, so a test can look at them.

extension Glance {
    var blank: Glance { Glance(day: .now, headline: "", rows: [], quick: quick.map { var q = $0; q.text = ""; q.done = false; return q }) }
    static let example = Glance(day: .now, headline: "A usual Wednesday", rows: [
        .init(key: "steps", label: "Steps", value: "6,240", reading: "", days: [0.1, 0.3, 0.4, 0.45, 0.5, 0.6, 0.8], today: 0.5, box: [0.1, 0.3, 0.45, 0.6, 0.8]),
        .init(key: "sleep.minutes", label: "Sleep", value: "7 h 10", reading: "High", days: [0.2, 0.3, 0.35, 0.5, 0.6], today: 0.8, box: nil),
        .init(key: "hr.resting", label: "Resting heart rate", value: "58", reading: "", days: [0.3, 0.4, 0.5, 0.55], today: 0.45, box: nil),
        .init(key: "exercise.minutes", label: "Exercise", value: "32 min", reading: "", days: [0, 0.3, 0.4, 0.6], today: 0.5, box: nil),
        .init(key: "water.ml", label: "Water", value: "750 ml", reading: "", days: [0.2, 0.4, 0.6, 0.9], today: 0.4, box: nil),
        .init(key: "sleep.midpoint", label: "Mid-sleep", value: "3:12", reading: "", days: [0.3, 0.45, 0.5, 0.7], today: 0.5, box: nil),
    ], quick: [.init(key: "water.ml", label: "Water", symbol: "drop", step: 250, text: "750 ml", done: true), .init(key: "reading.minutes", label: "Reading", symbol: "book", step: 15, text: "", done: false),
               .init(key: "caffeine.mg", label: "Coffee", symbol: "cup.and.saucer", step: 80, text: "80 mg", done: true), .init(key: "mindful.minutes", label: "Mindful time", symbol: "leaf", step: 10, text: "", done: false)])
}

struct TodayFace: View {
    let glance: Glance?, family: WidgetFamily
    var body: some View {
        let g = glance, rows = g?.rows ?? []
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
        .accessibilityElement(children: .ignore).accessibilityLabel(r.label).accessibilityValue(r.reading.isEmpty ? r.value : "\(r.value), \(r.reading)")
    }
}

struct LogFace: View {
    let quick: [Glance.Quick], family: WidgetFamily
    var body: some View {
        let n = family == .systemSmall ? 4 : 8, cols = family == .systemSmall ? 2 : 4
        if quick.isEmpty { Text("Open Ebbflow").font(.subheadline).foregroundStyle(Look.mid) } else {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: cols), spacing: 10) {
                ForEach(quick.prefix(n)) { q in
                    Button(intent: LogIntent(q)) {
                        VStack(spacing: 3) {
                            Image(systemName: q.symbol).font(.title3).foregroundStyle(q.done ? Look.ink : Look.mid).frame(height: 24)
                            Text(q.label).font(.caption2).lineLimit(1).minimumScaleFactor(0.8)
                            Capsule().fill(q.done ? Look.radium : Look.faint).frame(width: 18, height: 3)
                        }
                        .frame(maxWidth: .infinity).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).foregroundStyle(Look.ink)
                    .accessibilityLabel("Log \(q.label)").accessibilityValue(q.done ? q.text : "Not yet")
                }
            }
        }
    }
}
