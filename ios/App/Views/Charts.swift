import Accessibility
import SwiftUI

/// Days like this one along a line, with today lit. The box is the middle half, the thick line the middle day.
struct StripView: View {
    let strip: Strip
    var body: some View {
        Canvas { c, size in
            guard let reach = strip.reach else { return }
            let pad: CGFloat = 11, mid = size.height / 2
            func x(_ v: Double) -> CGFloat { pad + CGFloat((v - reach.lowerBound) / (reach.upperBound - reach.lowerBound)) * (size.width - 2 * pad) }
            if let b = strip.box { Self.box(c, low: x(b.low), q1: x(b.q1), middle: x(b.middle), q3: x(b.q3), high: x(b.high), mid: mid, half: 9) }
            let dot = strip.box == nil ? 0.8 : 0.35
            for v in strip.days { c.fill(Path(ellipseIn: CGRect(x: x(v) - 2, y: mid - 2, width: 4, height: 4)), with: .color(Look.ink.opacity(dot))) }
            if let now = strip.now { c.lit(CGPoint(x: x(now), y: mid)) }
        }
        .frame(height: 30)
        .accessibilityHidden(true)
    }

    static func box(_ c: GraphicsContext, low: CGFloat, q1: CGFloat, middle: CGFloat, q3: CGFloat, high: CGFloat, mid: CGFloat, half: CGFloat) {
        let ink = Look.ink.opacity(0.75)
        var lines = Path()
        lines.move(to: CGPoint(x: low, y: mid)); lines.addLine(to: CGPoint(x: q1, y: mid))
        lines.move(to: CGPoint(x: q3, y: mid)); lines.addLine(to: CGPoint(x: high, y: mid))
        for e in [low, high] { lines.move(to: CGPoint(x: e, y: mid - half / 2)); lines.addLine(to: CGPoint(x: e, y: mid + half / 2)) }
        c.stroke(lines, with: .color(ink), lineWidth: 1.3)
        let shape = Path(roundedRect: CGRect(x: q1, y: mid - half, width: max(q3 - q1, 1.5), height: half * 2), cornerRadius: 4)
        c.texture(.hatch, in: shape, color: Look.ink, strength: 0.4)
        c.stroke(shape, with: .color(ink), lineWidth: 1.3)
        var m = Path(); m.move(to: CGPoint(x: middle, y: mid - half)); m.addLine(to: CGPoint(x: middle, y: mid + half))
        c.stroke(m, with: .color(Look.ink), lineWidth: 2.6)
    }
}

/// Upright boxes side by side: seven weekdays, or the months. Every day stays visible as a dot.
struct ColumnsView: View {
    let columns: [Column]
    var height: CGFloat = 150
    let title: String

    var body: some View {
        let all = columns.compactMap(\.strip.reach)
        let lo = all.map(\.lowerBound).min() ?? 0, hi = max(all.map(\.upperBound).max() ?? 1, lo + 1e-9)
        VStack(spacing: 6) {
            Canvas { c, size in
                guard !columns.isEmpty else { return }
                let w = size.width / CGFloat(columns.count), pad: CGFloat = 12
                func y(_ v: Double) -> CGFloat { size.height - pad - CGFloat((v - lo) / (hi - lo)) * (size.height - 2 * pad) }
                for (i, col) in columns.enumerated() {
                    let cx = w * (CGFloat(i) + 0.5), half = min(w * 0.28, 14)
                    let ink = Look.ink.opacity(col.current ? 0.9 : 0.5)
                    if let b = col.strip.box {
                        var l = Path()
                        l.move(to: CGPoint(x: cx, y: y(b.low))); l.addLine(to: CGPoint(x: cx, y: y(b.q1)))
                        l.move(to: CGPoint(x: cx, y: y(b.q3))); l.addLine(to: CGPoint(x: cx, y: y(b.high)))
                        c.stroke(l, with: .color(ink), lineWidth: 1.3)
                        let shape = Path(roundedRect: CGRect(x: cx - half, y: y(b.q3), width: half * 2, height: max(y(b.q1) - y(b.q3), 1.5)), cornerRadius: 4)
                        c.texture(col.current ? .hatch : .dots, in: shape, color: ink, strength: 0.45)
                        c.stroke(shape, with: .color(ink), lineWidth: 1.3)
                        var m = Path(); m.move(to: CGPoint(x: cx - half, y: y(b.middle))); m.addLine(to: CGPoint(x: cx + half, y: y(b.middle)))
                        c.stroke(m, with: .color(ink), lineWidth: 2.6)
                    }
                    for v in col.strip.days {
                        c.fill(Path(ellipseIn: CGRect(x: cx - 1.8, y: y(v) - 1.8, width: 3.6, height: 3.6)), with: .color(ink.opacity(col.strip.box == nil ? 0.9 : 0.4)))
                    }
                    if let now = col.strip.now { c.lit(CGPoint(x: cx, y: y(now))) }
                }
            }
            .frame(height: height)
            HStack(spacing: 0) {
                ForEach(columns) { Text($0.label).font(.caption2).lineLimit(1).minimumScaleFactor(0.7).foregroundStyle($0.current ? Look.ink : Look.mid).frame(maxWidth: .infinity) }
            }
        }
        .accessibilityElement()
        .accessibilityLabel(title)
        .accessibilityChartDescriptor(ColumnsSound(title: title, columns: columns, lo: lo, hi: hi))
    }
}

/// Lets VoiceOver read the columns one by one and play them as tones.
private struct ColumnsSound: AXChartDescriptorRepresentable {
    let title: String, columns: [Column], lo: Double, hi: Double
    func makeChartDescriptor() -> AXChartDescriptor {
        let x = AXCategoricalDataAxisDescriptor(title: "", categoryOrder: columns.map(\.spoken))
        let y = AXNumericDataAxisDescriptor(title: title, range: lo...hi, gridlinePositions: []) { $0.formatted(.number.precision(.significantDigits(3))) }
        let points = columns.compactMap { c -> AXDataPoint? in
            let v = c.strip.box?.middle ?? (c.strip.days.isEmpty ? nil : c.strip.days.sorted()[c.strip.days.count / 2])
            return v.map { AXDataPoint(x: c.spoken, y: $0) }
        }
        return AXChartDescriptor(title: title, summary: nil, xAxis: x, yAxis: y, additionalAxes: [], series: [AXDataSeriesDescriptor(name: title, isContinuous: false, dataPoints: points)])
    }
}

/// A line of days over the usual range. Drag along it to read a day.
struct TrailView: View {
    let days: [Dated]
    let band: ClosedRange<Double>?
    let marks: [ChangeRow]
    let say: (Double) -> String
    @State private var picked: Dated?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text((picked?.day ?? days.last?.day ?? .now).formatted(.dateTime.day().month())).foregroundStyle(Look.mid)
                Spacer()
                Text((picked ?? days.last).map { say($0.value) } ?? "").monospacedDigit()
            }
            .font(.footnote)
            .opacity(picked == nil ? 0 : 1)
            GeometryReader { g in
                Canvas { c, size in draw(c, size) }
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 8).onChanged { v in
                        guard abs(v.translation.width) >= abs(v.translation.height) || picked != nil, let first = days.first?.day, let last = days.last?.day else { return }
                        let t = first.addingTimeInterval(last.timeIntervalSince(first) * Double(min(max(v.location.x / g.size.width, 0), 1)))
                        picked = days.min { abs($0.day.timeIntervalSince(t)) < abs($1.day.timeIntervalSince(t)) }
                    }.onEnded { _ in picked = nil })
            }
            .frame(height: 96)
        }
        .accessibilityElement()
        .accessibilityLabel("Last days")
        .accessibilityValue(days.suffix(7).map { "\($0.day.formatted(.dateTime.weekday(.wide))) \(say($0.value))" }.joined(separator: ", "))
    }

    private func draw(_ c: GraphicsContext, _ size: CGSize) {
        guard days.count > 1, let first = days.first?.day, let last = days.last?.day else { return }
        let vals = days.map(\.value) + [band?.lowerBound, band?.upperBound].compactMap { $0 }
        let lo = vals.min()!, hi = max(vals.max()!, lo + 1e-9), total = last.timeIntervalSince(first)
        func x(_ d: Date) -> CGFloat { 4 + CGFloat(d.timeIntervalSince(first) / total) * (size.width - 12) }
        func y(_ v: Double) -> CGFloat { size.height - 6 - CGFloat((v - lo) / (hi - lo)) * (size.height - 12) }
        if let band {
            let r = CGRect(x: 0, y: y(band.upperBound), width: size.width, height: max(y(band.lowerBound) - y(band.upperBound), 1))
            c.texture(.lines, in: Path(roundedRect: r, cornerRadius: 4), color: Look.violet, strength: 0.28)
        }
        for m in marks where m.until >= first {
            let r = CGRect(x: x(max(m.from, first)), y: 0, width: max(x(min(m.until, last)) - x(max(m.from, first)), 2), height: 3)
            c.fill(Path(roundedRect: r, cornerRadius: 1.5), with: .color(Look.violet))
        }
        var p = Path()
        // A day without a reading is a break in the line, never a straight guess across it.
        for (i, d) in days.enumerated() {
            let q = CGPoint(x: x(d.day), y: y(d.value))
            if i == 0 || d.day.timeIntervalSince(days[i - 1].day) > 1.6 * 86_400 { p.move(to: q); p.addLine(to: CGPoint(x: q.x + 0.1, y: q.y)) } else { p.addLine(to: q) }
        }
        c.stroke(p, with: .color(Look.ink.opacity(0.85)), style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
        let shown = picked ?? days[days.count - 1]
        if picked != nil {
            var v = Path(); v.move(to: CGPoint(x: x(shown.day), y: 0)); v.addLine(to: CGPoint(x: x(shown.day), y: size.height))
            c.stroke(v, with: .color(Look.faint), lineWidth: 1)
        }
        c.lit(CGPoint(x: x(shown.day), y: y(shown.value)), r: 4)
    }
}

/// The hours of a day as bars, midnight first.
struct HoursView: View {
    let hours: [Double?]
    var now: Int?
    var body: some View {
        Canvas { c, size in
            let top = hours.compactMap { $0 }.max() ?? 0
            guard hours.count == 24, top > 0 else { return }
            let w = size.width / 24
            for (h, v) in hours.enumerated() {
                let x = CGFloat(h) * w + 1.5
                guard let v else { c.fill(Path(CGRect(x: x, y: size.height - 1, width: w - 3, height: 1)), with: .color(Look.faint)); continue }
                let bar = max(CGFloat(v / top) * (size.height - 2), v > 0 ? 2 : 1)
                c.fill(Path(roundedRect: CGRect(x: x, y: size.height - bar, width: w - 3, height: bar), cornerRadius: min(2, bar / 2)), with: .color(h == now ? Look.radium : Look.ink.opacity(v > 0 ? 0.6 : 0.2)))
            }
        }
        .frame(height: 44)
        .accessibilityElement()
        .accessibilityLabel("Hours")
        .accessibilityValue(busiest)
    }

    private var busiest: String {
        let top = hours.enumerated().compactMap { h, v in v.map { (h, $0) } }.filter { $0.1 > 0 }.sorted { $0.1 > $1.1 }.prefix(3).map(\.0).sorted()
        return top.isEmpty ? "None" : "Mostly " + top.map { "\($0):00" }.joined(separator: ", ")
    }
}

struct HourAxis: View {
    var body: some View {
        HStack { ForEach([0, 6, 12, 18, 24], id: \.self) { h in Text("\(h)"); if h < 24 { Spacer() } } }
            .font(.caption2).monospacedDigit().foregroundStyle(Look.mid).accessibilityHidden(true)
    }
}
