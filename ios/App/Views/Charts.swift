import Accessibility
import SwiftUI

/// Days like this one along a line, with this day lit. The box is the middle half, the thick line the middle day.
struct StripView: View {
    let strip: Strip
    var body: some View {
        Canvas { c, size in
            let pad: CGFloat = 11, mid = size.height / 2
            func x(_ v: Double) -> CGFloat { pad + strip.x(v) * (size.width - 2 * pad) }
            if let b = strip.box {
                let ink = Look.ink.opacity(0.75)
                var lines = Path()
                lines.move(to: CGPoint(x: x(b.low), y: mid)); lines.addLine(to: CGPoint(x: x(b.q1), y: mid))
                lines.move(to: CGPoint(x: x(b.q3), y: mid)); lines.addLine(to: CGPoint(x: x(b.high), y: mid))
                for e in [x(b.low), x(b.high)] { lines.move(to: CGPoint(x: e, y: mid - 4.5)); lines.addLine(to: CGPoint(x: e, y: mid + 4.5)) }
                c.stroke(lines, with: .color(ink), lineWidth: 1.3)
                let shape = Path(roundedRect: CGRect(x: x(b.q1), y: mid - 9, width: max(x(b.q3) - x(b.q1), 1.5), height: 18), cornerRadius: 4)
                c.texture(.hatch, in: shape, color: Look.ink, strength: 0.4); c.stroke(shape, with: .color(ink), lineWidth: 1.3)
                var m = Path(); m.move(to: CGPoint(x: x(b.mid), y: mid - 9)); m.addLine(to: CGPoint(x: x(b.mid), y: mid + 9)); c.stroke(m, with: .color(Look.ink), lineWidth: 2.6)
            }
            for d in strip.dots { c.fill(Path(ellipseIn: CGRect(x: x(d.v) - 2, y: mid - 2, width: 4, height: 4)), with: .color(Look.ink.opacity(strip.box == nil ? 0.8 : 0.35))) }
            if let at = strip.at { c.lit(CGPoint(x: x(at), y: mid)) }
        }
        .frame(height: 30).accessibilityHidden(true)
    }
}

/// Upright boxes side by side: seven weekdays, or the months. Every day stays visible as a dot.
struct ColumnsView: View {
    let columns: [BoxCol], lo: Double, hi: Double
    var height: CGFloat = 150
    let title: String

    var body: some View {
        VStack(spacing: 6) {
            Canvas { c, size in
                guard !columns.isEmpty, hi > lo else { return }
                let w = size.width / CGFloat(columns.count), pad: CGFloat = 8, half = min(w * 0.28, 14), ink = Look.ink.opacity(0.7)
                func y(_ v: Double) -> CGFloat { size.height - pad - CGFloat((v - lo) / (hi - lo)) * (size.height - 2 * pad) }
                for (i, col) in columns.enumerated() {
                    let cx = w * (CGFloat(i) + 0.5)
                    if let b = col.box {
                        var l = Path()
                        l.move(to: CGPoint(x: cx, y: y(b.low))); l.addLine(to: CGPoint(x: cx, y: y(b.q1)))
                        l.move(to: CGPoint(x: cx, y: y(b.q3))); l.addLine(to: CGPoint(x: cx, y: y(b.high)))
                        c.stroke(l, with: .color(ink), lineWidth: 1.3)
                        let shape = Path(roundedRect: CGRect(x: cx - half, y: y(b.q3), width: half * 2, height: max(y(b.q1) - y(b.q3), 1.5)), cornerRadius: 4)
                        c.texture(.hatch, in: shape, color: ink, strength: 0.4); c.stroke(shape, with: .color(ink), lineWidth: 1.3)
                        var m = Path(); m.move(to: CGPoint(x: cx - half, y: y(b.mid))); m.addLine(to: CGPoint(x: cx + half, y: y(b.mid))); c.stroke(m, with: .color(Look.ink), lineWidth: 2.6)
                    }
                    for d in col.dots { c.fill(Path(ellipseIn: CGRect(x: cx - 1.8, y: y(d.v) - 1.8, width: 3.6, height: 3.6)), with: .color(Look.ink.opacity(col.box == nil ? 0.8 : 0.35))) }
                }
            }
            .frame(height: height)
            HStack(spacing: 0) { ForEach(Array(columns.enumerated()), id: \.offset) { _, c in Text(c.label).font(.caption2).lineLimit(1).minimumScaleFactor(0.6).foregroundStyle(Look.mid).frame(maxWidth: .infinity) } }.fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement().accessibilityLabel(title)
        .accessibilityChartDescriptor(ColumnsSound(title: title, columns: columns, lo: lo, hi: hi))
    }
}

/// Lets VoiceOver read the columns one by one and play them as tones.
private struct ColumnsSound: AXChartDescriptorRepresentable {
    let title: String, columns: [BoxCol], lo: Double, hi: Double
    func makeChartDescriptor() -> AXChartDescriptor {
        let x = AXCategoricalDataAxisDescriptor(title: "", categoryOrder: columns.map(\.label))
        let y = AXNumericDataAxisDescriptor(title: title, range: lo...max(hi, lo + 1), gridlinePositions: []) { $0.formatted(.number.precision(.significantDigits(3))) }
        let points = columns.compactMap { c in c.mid.map { AXDataPoint(x: c.label, y: $0) } }
        return AXChartDescriptor(title: title, summary: nil, xAxis: x, yAxis: y, additionalAxes: [], series: [AXDataSeriesDescriptor(name: title, isContinuous: false, dataPoints: points)])
    }
}

/// Weeks of days over what was usual at the time. A day without a reading is a break in the line, never a guess across it.
struct TraceView: View {
    let trace: Trace, from: Int64, marks: [MarkSpan]
    var body: some View {
        Canvas { c, size in
            let n = trace.days.count; guard n > 1, trace.hi > trace.lo else { return }
            let step = (size.width - 6) / CGFloat(n)
            func x(_ i: Int) -> CGFloat { (CGFloat(i) + 0.5) * step }
            func y(_ v: Double) -> CGFloat { size.height - 8 - CGFloat((v - trace.lo) / (trace.hi - trace.lo)) * (size.height - 16) }
            for m in marks {
                let a = max(CGFloat(m.from - from), 0) * step, b = CGFloat(m.until - from + 1) * step
                c.fill(Path(CGRect(x: a, y: 0, width: max(b - a, 2), height: size.height)), with: .color(Look.ink.opacity(0.07)))
            }
            var band = Path(), run: [Int] = []
            func close() {
                guard run.count > 1 else { return run = [] }
                band.move(to: CGPoint(x: x(run[0]), y: y(trace.high[run[0]]!))); for i in run.dropFirst() { band.addLine(to: CGPoint(x: x(i), y: y(trace.high[i]!))) }
                for i in run.reversed() { band.addLine(to: CGPoint(x: x(i), y: y(trace.low[i]!))) }
                band.closeSubpath(); run = []
            }
            for i in 0..<n { if trace.low[i] != nil, trace.high[i] != nil { run.append(i) } else { close() } }
            close()
            c.texture(.lines, in: band, color: Look.ink, strength: 0.22)
            for m in trace.changes {
                let a = max(CGFloat(m.from - from), 0) * step, b = CGFloat(m.until - from + 1) * step
                c.fill(Path(roundedRect: CGRect(x: a, y: 0, width: max(b - a, 3), height: 3), cornerRadius: 1.5), with: .color(Look.violet))
            }
            var p = Path(), open = false
            for (i, v) in trace.days.enumerated() {
                guard let v else { open = false; continue }
                let q = CGPoint(x: x(i), y: y(v))
                if open { p.addLine(to: q) } else { p.move(to: q); p.addLine(to: CGPoint(x: q.x + 0.1, y: q.y)); open = true }
            }
            c.stroke(p, with: .color(Look.ink.opacity(0.9)), style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
            if let i = trace.days.lastIndex(where: { $0 != nil }), i >= n - 2 { c.lit(CGPoint(x: x(i), y: y(trace.days[i]!)), r: 3.6) }
        }
        .frame(height: 64)
        .accessibilityElement().accessibilityLabel(trace.aloud)
    }
}

/// The hours of a day as bars, midnight first, over the outline of the usual day.
struct HoursView: View {
    let hours: [Double?]
    var usual: [Double?] = []
    var now: Int?
    var body: some View {
        Canvas { c, size in
            guard hours.count == 24 else { return }
            let w = size.width / 24
            func top(_ v: Double) -> CGFloat { size.height - max(CGFloat(v) * (size.height - 2), 1) }
            for (h, v) in hours.enumerated() {
                guard let v else { continue }
                c.fill(Path(roundedRect: CGRect(x: CGFloat(h) * w + 1.5, y: top(v), width: w - 3, height: size.height - top(v)), cornerRadius: min(2, (size.height - top(v)) / 2)), with: .color(h == now ? Look.radium : Look.ink.opacity(v > 0 ? 0.55 : 0.2)))
            }
            var line = Path(), open = false
            for (h, v) in usual.enumerated() {
                guard let v else { open = false; continue }
                let a = CGPoint(x: CGFloat(h) * w, y: top(v)), b = CGPoint(x: CGFloat(h + 1) * w, y: top(v))
                if open { line.addLine(to: a) } else { line.move(to: a); open = true }
                line.addLine(to: b)
            }
            c.stroke(line, with: .color(Look.violet), lineWidth: 1.5)
        }
        .frame(height: 48)
        .accessibilityElement().accessibilityLabel("Hours").accessibilityValue(busiest)
    }

    private var busiest: String {
        let top = hours.enumerated().compactMap { h, v in v.map { (h, $0) } }.filter { $0.1 > 0 }.sorted { $0.1 > $1.1 }.prefix(3).map(\.0).sorted()
        return top.isEmpty ? "None" : "Most at " + top.map { Clock.text($0 * 60) }.joined(separator: ", ")
    }
}

struct HourAxis: View {
    var body: some View {
        HStack { ForEach([0, 6, 12, 18, 24], id: \.self) { h in Text("\(h)"); if h < 24 { Spacer() } } }
            .font(.caption2).monospacedDigit().foregroundStyle(Look.mid).accessibilityHidden(true)
    }
}
