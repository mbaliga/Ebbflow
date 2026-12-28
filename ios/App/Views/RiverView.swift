import SwiftUI

/// One thing as a river. What comes first runs into it from above, what follows runs out below, what goes along lies beside it. The
/// ink of a stream thickens towards the band: the surer the link, the further it reaches. A tap on a stream goes there.
struct RiverView: View {
    let p: RiverPicture, lit: Bool
    /// The side the next picture comes from: it moves the way the water does.
    let way: CGSize
    let onStream: (Flow) -> Void, onBand: () -> Void, onSwipe: (Int) -> Void
    @Environment(\.accessibilityReduceMotion) private var still

    init(p: RiverPicture, lit: Bool, way: CGSize, onStream: @escaping (Flow) -> Void, onBand: @escaping () -> Void, onSwipe: @escaping (Int) -> Void) {
        self.p = p; self.lit = lit; self.way = way; self.onStream = onStream; self.onBand = onBand; self.onSwipe = onSwipe
    }

    var body: some View {
        let dx = way.width * 120, dy = way.height * 150
        ZStack(alignment: .top) {
            Drawn(p: p, lit: lit, onStream: onStream, onBand: onBand).id(p.main?.key)
                .transition(.asymmetric(insertion: .offset(x: dx, y: dy).combined(with: .opacity), removal: .offset(x: -dx, y: -dy).combined(with: .opacity)))
        }
        .animation(still ? nil : .easeInOut(duration: 0.28), value: p.main?.key)
        .clipped()
        // Beside the scrolling of the page, never instead of it.
        .simultaneousGesture(DragGesture(minimumDistance: 30).onEnded { d in
            if abs(d.translation.width) > 60, abs(d.translation.width) > 2 * abs(d.translation.height) { onSwipe(d.translation.width < 0 ? 1 : -1) }
        })
        .accessibilityElement(children: .contain).accessibilityIdentifier("map")
    }
}

private struct Drawn: View {
    let p: RiverPicture, lit: Bool, onStream: (Flow) -> Void, onBand: () -> Void
    @Environment(\.colorScheme) private var scheme
    @ScaledMetric(relativeTo: .body) private var hundred: CGFloat = 100
    @State private var kept = Kept()

    var body: some View {
        GeometryReader { g in
            let w = g.size.width, dark = scheme == .dark, k = min(hundred / 100, 1.5)
            ZStack(alignment: .topLeading) {
                Canvas { c, _ in
                    guard w > 1 else { return }
                    let art = kept.art(p, w)
                    art.draw(c, lit: lit, dark: dark); RiverWords(p: p, w: w, k: k, lit: lit).draw(c)
                }
                .accessibilityHidden(true)
                // Every stream is a button of its own, so that each can be found by touch and by ear.
                ForEach(p.streams.sorted { $0.run.order < $1.run.order }) { s in
                    part(area(s), w, s.aloud, s.more > 0 ? "more" : "stream", s.run == .into ? 4 : s.run == .beside ? 2 : 1) { onStream(s) }
                }
                let l = p.left.min() ?? 0, r = p.right.max() ?? 1
                part(CGRect(x: l, y: p.top, width: r - l, height: p.bottom - p.top), w, p.aloud, "band", 3, onBand)
            }
        }
        .aspectRatio(1 / p.tall, contentMode: .fit)
    }

    private func part(_ r: CGRect, _ w: CGFloat, _ aloud: String, _ id: String, _ order: Double, _ go: @escaping () -> Void) -> some View {
        Color.clear.contentShape(Rectangle()).frame(width: max(r.width * w, 1), height: max(r.height * w, 1))
            // A tap and not a button: a button would also answer the end of a swipe.
            .onTapGesture(perform: go)
            .accessibilityElement().accessibilityLabel(aloud).accessibilityAddTraits(.isButton).accessibilityAction(.default, go).accessibilityIdentifier(id).accessibilitySortPriority(order)
            .offset(x: r.minX * w, y: r.minY * w)
    }

    private func area(_ s: Flow) -> CGRect {
        switch s.run {
        case .into: return box(s.leftAt(s.from), s.rightAt(s.from), s.from, p.top)
        case .out: return box(s.leftAt(s.to), s.rightAt(s.to), p.bottom, s.to)
        case .beside: let mid = (s.from + s.to) / 2; return box(s.leftAt(mid), s.rightAt(mid), s.from, s.to)
        }
    }
    private func box(_ a: Double, _ b: Double, _ y0: Double, _ y1: Double) -> CGRect { let x = max(a, 0); return CGRect(x: x, y: y0, width: max(b - x, 0), height: max(y1 - y0, 0)) }

    /// The shapes of the last picture, so that lighting the band works nothing out again.
    private final class Kept {
        private var last: (RiverPicture, CGFloat, RiverArt)?
        func art(_ p: RiverPicture, _ w: CGFloat) -> RiverArt {
            if let l = last, l.1 == w, l.0 == p { return l.2 }
            let a = RiverArt(p, w); last = (p, w, a); return a
        }
    }
}

extension Run { var order: Int { switch self { case .into: 0; case .out: 1; case .beside: 2 } } }

extension Flow {
    func leftAt(_ y: Double) -> Double { bank(left, y) }
    func rightAt(_ y: Double) -> Double { bank(right, y) }
    private func bank(_ l: [Double], _ y: Double) -> Double {
        guard l.count > 1, to > from else { return l.first ?? 0 }
        let t = min(max((y - from) / (to - from), 0), 1) * Double(l.count - 1), i = min(Int(t), l.count - 2)
        return l[i] + (l[i + 1] - l[i]) * (t - Double(i))
    }
    /// How much ink there is, 0 to 1, so far from the band: the engine's own curve (`Stream.ramp`).
    func ramp(_ across: Double) -> Double {
        if reach <= 0 { return 0 }
        let s = across / reach
        if s <= 0 { return 1 }
        if s >= 1 { return 0 }
        if s < 0.36 { return 1 - s / 0.36 * 0.48 }
        if s < 0.7 { return 0.52 - (s - 0.36) / 0.34 * 0.36 }
        return 0.16 * (1 - (s - 0.7) / 0.3)
    }
    func ink(_ y: Double) -> Double { ramp((run == .into ? to - y : y - from) / (to - from)) }
}

/// The river in shapes, worked out once for a width. The same drawing as Android's `RiverPlot.kt`.
struct RiverArt {
    private struct Ink { var shape = Path(), dots = Path() }
    private let p: RiverPicture, w: Double, up: Bool, down: Bool
    private var bodies: [Path] = [], inks: [Ink] = [], band = Path()

    init(_ p: RiverPicture, _ width: CGFloat) {
        self.p = p; w = Double(width); up = p.streams.contains { $0.run == .into }; down = p.streams.contains { $0.run == .out }
        band = water()
        for s in p.streams { bodies.append(bed(s)); inks.append(ink(s)) }
    }

    /// The water is never level: how far the edge of the band, and the ink with it, stands above its line (`River.swell`).
    private static func swell(_ x: Double) -> Double { 0.024 * sin(x * 7.7 + 0.6) + 0.013 * sin(x * 15.6 + 2) }
    private func at(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: x * w, y: y * w) }

    /// Through the middles between the points, so that a bank bends and never breaks.
    private func curve(_ path: inout Path, _ q: [CGPoint], start: Bool) {
        guard let first = q.first, let last = q.last else { return }
        if start { path.move(to: first) } else { path.addLine(to: first) }
        if q.count > 2 { for i in 1..<(q.count - 1) { path.addQuadCurve(to: CGPoint(x: (q[i].x + q[i + 1].x) / 2, y: (q[i].y + q[i + 1].y) / 2), control: q[i]) } }
        path.addLine(to: last)
    }

    private func bank(_ l: [Double], _ y0: Double, _ y1: Double) -> [CGPoint] {
        let n = Double(max(l.count - 1, 1))
        return l.indices.map { i in at(l[i], y0 + (y1 - y0) * Double(i) / n) }
    }

    private func bed(_ s: Flow) -> Path {
        var q = Path(); curve(&q, bank(s.left, s.from, s.to), start: true); curve(&q, bank(s.right, s.from, s.to).reversed(), start: false); q.closeSubpath(); return q
    }

    /// The band. Its open edges swell, its closed ones are round.
    private func water() -> Path {
        guard let l0 = p.left.first, let r0 = p.right.first, let l1 = p.left.last, let r1 = p.right.last else { return Path() }
        let h = 40, n = p.left.count, l = bank(p.left, p.top, p.bottom), r = bank(p.right, p.top, p.bottom); var q = Path()
        guard n > 2, r.count == n else { return q }
        // The last step round a closed end is the steepest, so it is drawn as the bend it is.
        let step = (p.bottom - p.top) / Double(n - 1), near = 0.11 - step, bend = CGFloat(near > 0 ? step * near / (0.11 * 0.11 - near * near).squareRoot() * w : 0)
        let a = up ? 0 : 1, b = down ? n - 1 : n - 2
        q.move(to: at(l0, p.top - (up ? Self.swell(l0) : 0)))
        if up { for i in 1...h { let x = l0 + (r0 - l0) * Double(i) / Double(h); q.addLine(to: at(x, p.top - Self.swell(x))) } }
        if !up { q.addLine(to: r[0]); q.addQuadCurve(to: r[1], control: CGPoint(x: r[1].x - bend, y: r[0].y)) }
        curve(&q, Array(r[a...b]), start: false)
        if !down { q.addQuadCurve(to: r[n - 1], control: CGPoint(x: r[n - 2].x - bend, y: r[n - 1].y)); q.addLine(to: l[n - 1]); q.addQuadCurve(to: l[n - 2], control: CGPoint(x: l[n - 2].x + bend, y: l[n - 1].y)) }
        if down { for i in stride(from: h, through: 0, by: -1) { let x = l1 + (r1 - l1) * Double(i) / Double(h); q.addLine(to: at(x, p.bottom - Self.swell(x))) } }
        curve(&q, l[a...b].reversed(), start: false)
        if !up { q.addQuadCurve(to: l[0], control: CGPoint(x: l[1].x + bend, y: l[0].y)) }
        q.closeSubpath(); return q
    }

    /// How much ink there is at a point of the stream.
    private func much(_ s: Flow, _ x: Double, _ y: Double) -> Double {
        let u = x / w, v = y / w
        if s.run != .beside { return s.ink(v + Self.swell(u)) }
        let a = s.leftAt(v), b = s.rightAt(v)
        if b - a < 0.004 { return 0 }
        let mid = (p.top + p.bottom) / 2, off = (v - mid) / max(mid - s.from, s.to - mid)
        let across = (a > 0.5 ? u - a : b - u) / 0.3 + Self.swell(v) * 0.8
        // Towards its tips a leaf holds no ink.
        return s.ramp(max(across, 0) + off * off * 0.5)
    }

    private func ink(_ s: Flow) -> Ink {
        guard s.reach > 0, let l = s.left.min(), let r = s.right.max() else { return Ink() }
        let x0 = l * w, x1 = r * w, y0 = s.from * w, y1 = s.to * w; var out = Ink()
        func dot(_ x: Double, _ y: Double, _ d: Double) { out.dots.addEllipse(in: CGRect(x: x - d / 2, y: y - d / 2, width: d, height: d)) }
        switch s.grain {
        case .hatch:
            let gap = 5.4, k = 0.70710677; var c = ((x0 + y0) * k / gap).rounded(.down) * gap
            while c < (x1 + y1) * k { let m = c / k; strip(&out.shape, s, gap, max(x0, m - y1), min(x1, m - y0), k, k) { ($0, m - $0) }; c += gap }
        case .lines:
            let gap = 5.6; var y = (y0 / gap).rounded(.down) * gap
            while y < y1 { let h = y; strip(&out.shape, s, gap, x0, x1, 0, 1) { ($0, h) }; y += gap }
        case .dots:
            let gap = 6.6, step = gap * 0.866; var row = Int((y0 / step).rounded(.down))
            while Double(row) * step < y1 {
                let y = Double(row) * step; var x = (x0 / gap).rounded(.down) * gap + (row % 2 == 0 ? 0 : gap / 2)
                while x < x1 { let d = much(s, x, y); if d > 0.004 { dot(x, y, gap * 1.3 * d.squareRoot()) }; x += gap }
                row += 1
            }
        case .grain:
            // The same points each time, so that nothing flickers when the picture is drawn again.
            var seed: UInt64 = 5; for u in s.key.unicodeScalars { seed = seed &* 31 &+ UInt64(u.value) }
            func chance() -> Double { seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return Double(seed >> 40) / 16_777_216 }
            let gap = 2.3; var y = y0
            while y < y1 {
                var x = x0
                while x < x1 {
                    let d = much(s, x, y), a = chance(), jx = chance(), jy = chance()
                    if a < d { let size = min(max(((d - 0.4) / 0.6 * 4).rounded(.down), 0), 3); dot(x + (0.25 + 0.5 * jx) * gap, y + (0.25 + 0.5 * jy) * gap, 1.6 + size * 0.75) }
                    x += gap
                }
                y += gap
            }
        }
        return out
    }

    /// One line of a pattern, as thick as the ink is dense.
    private func strip(_ path: inout Path, _ s: Flow, _ gap: Double, _ from: Double, _ to: Double, _ ax: Double, _ ay: Double, _ place: (Double) -> (Double, Double)) {
        guard to > from else { return }
        let n = min(max(Int((to - from) / 9), 2), 60); var on: [CGPoint] = [], off: [CGPoint] = [], done = Path()
        func flush() { if on.count > 1 { done.addLines(on + off.reversed()); done.closeSubpath() }; on = []; off = [] }
        for i in 0...n {
            let (x, y) = place(from + (to - from) * Double(i) / Double(n)), d = much(s, x, y)
            if d <= 0, on.isEmpty { continue }
            let h = gap * d / 2 * 1.04
            on.append(CGPoint(x: x - ax * h, y: y - ay * h)); off.append(CGPoint(x: x + ax * h, y: y + ay * h))
            if d <= 0 { flush() }
        }
        flush(); path.addPath(done)
    }

    func draw(_ c: GraphicsContext, lit: Bool, dark: Bool) {
        let soft = 0.05 / p.tall, body = Look.ink.opacity(dark ? 0.062 : 0.055), none = Look.ink.opacity(0)
        let fade = Gradient(stops: [.init(color: none, location: 0), .init(color: body, location: soft), .init(color: body, location: 1 - soft), .init(color: none, location: 1)])
        for (i, s) in p.streams.enumerated() {
            // The far ends run off the picture.
            if s.run == .beside { c.fill(bodies[i], with: .color(body)) } else { c.fill(bodies[i], with: .linearGradient(fade, startPoint: .zero, endPoint: at(0, p.tall))) }
            var inside = c; inside.clip(to: bodies[i])
            inside.fill(inks[i].shape, with: .color(Look.ink)); inside.fill(inks[i].dots, with: .color(Look.ink))
        }
        c.fill(band, with: .color(Look.ink))
        guard lit else { return }
        if dark {
            // On dark the light runs out into the white of the band; on light it keeps a clean rim.
            let on = Look.radium, clear = Look.radium.opacity(0)
            let light = Gradient(stops: [.init(color: up ? clear : on, location: 0), .init(color: on, location: 0.24), .init(color: on, location: 0.78), .init(color: down ? clear : on, location: 1)])
            c.fill(band, with: .linearGradient(light, startPoint: at(0, p.top - 0.035), endPoint: at(0, p.bottom + 0.035)))
        } else {
            let rim: CGFloat = 5; var inside = c
            inside.clip(to: band.offsetBy(dx: 0, dy: up ? rim : 0)); inside.fill(band.offsetBy(dx: 0, dy: down ? -rim : 0), with: .color(Look.glow))
        }
    }
}

/// Names in the largest size their stream has room for, and under them what they do.
private struct RiverWords {
    let p: RiverPicture, w: CGFloat, k: CGFloat, lit: Bool
    private func px(_ v: Double) -> CGFloat { CGFloat(v) * w }
    private static let endless = CGSize(width: 10_000, height: 10_000)
    private typealias Words = GraphicsContext.ResolvedText

    private func text(_ c: GraphicsContext, _ s: String, _ size: CGFloat, _ weight: Font.Weight = .medium, _ color: Color = Look.ink) -> Words {
        c.resolve(Text(verbatim: s).font(.system(size: size * k, weight: weight)).foregroundStyle(color))
    }

    private func fit(_ c: GraphicsContext, _ s: String, _ room: CGFloat, _ sizes: [CGFloat], _ lines: Int, _ color: Color = Look.ink) -> (Words, CGSize) {
        let room = max(room, 1), parts = s.split(separator: " ").map(String.init)
        // Two lines in a smaller size read better than three in a larger one.
        for most in [min(lines, 2), lines] {
            for z in sizes where most == lines || z >= 14 {
                if parts.contains(where: { text(c, $0, z, .medium, color).measure(in: Self.endless).width > room }) { continue }
                let t = text(c, s, z, .medium, color), size = t.measure(in: CGSize(width: room, height: 10_000)), line = text(c, "X", z).measure(in: Self.endless).height
                if size.height < line * (CGFloat(most) + 0.5) { return (t, size) }
            }
        }
        let z = sizes.last ?? 11, line = text(c, "X", z).measure(in: Self.endless).height, t = text(c, s, z, .medium, color)
        return (t, t.measure(in: CGSize(width: room, height: line * CGFloat(lines) + 1)))
    }

    private func put(_ c: GraphicsContext, _ t: Words, _ x: CGFloat, _ y: CGFloat, _ s: CGSize) { c.draw(t, in: CGRect(x: x, y: y, width: s.width.rounded(.up) + 0.5, height: s.height.rounded(.up) + 0.5)) }

    func draw(_ c: GraphicsContext) {
        for s in p.streams { stream(c, s) }
        guard let main = p.main, !p.left.isEmpty else { return }
        let a = px(p.left[p.left.count / 2]) + 18, room = px(p.right[p.right.count / 2]) - a - 10
        let (t, size) = fit(c, main.label, room, [40, 36, 32, 28, 25, 22, 19, 17, 15, 13, 12], 2, lit ? Color(red: 0.055, green: 0.059, blue: 0.075) : Look.ground)
        put(c, t, a, px((p.top + p.bottom) / 2) - size.height / 2, size)
    }

    private func stream(_ c: GraphicsContext, _ s: Flow) {
        let far = p.tall * 0.05, pad: CGFloat = 10, middle = min((p.top + p.bottom) / 2, s.to - 0.1)
        // The narrowest its bed gets where the words stand.
        let zone: [Double]
        switch s.run {
        case .into: zone = [far, far + 0.06, far + 0.12, far + 0.18]
        case .out: zone = [s.to - far, s.to - far - 0.06, s.to - far - 0.12, s.to - far - 0.18]
        case .beside: let m = s.more > 0 ? s.from + 0.05 : middle; zone = [m - 0.04, m, m + 0.04]
        }
        let right = s.run == .beside && s.leftAt(zone[1]) > 0.5, a0 = px(zone.map { s.leftAt($0) }.max() ?? 0), b0 = px(zone.map { s.rightAt($0) }.min() ?? 1)
        if s.more > 0 {
            let t = text(c, "+\(s.more)", 17), size = t.measure(in: Self.endless), y: CGFloat
            switch s.run { case .into: y = px(far); case .out: y = px(s.to - far) - size.height; case .beside: y = px(s.from + 0.012) }
            return put(c, t, (a0 + b0 - size.width) / 2, y, size)
        }
        let a = a0 + (right ? (b0 - a0) * 0.36 : pad), b = b0 - (s.run == .beside && !right ? (b0 - a0) * 0.36 : pad / 2), room = b - a, number = lit ? s.value : nil
        let sizes: [CGFloat] = number != nil || s.run == .beside ? [15, 14, 13, 12, 11] : s.strength > 0.8 ? [21, 18, 16, 14.5, 13, 12, 11] : [17, 15.5, 14, 13, 12, 11]
        let (name, size) = fit(c, s.name, room, sizes, 3)
        var value: (Words, CGSize)?, unit: (Words, CGSize)?, under = false
        if let number {
            let cut = number.split(separator: " ", maxSplits: 1).map(String.init)
            if cut.count > 1 { let t = text(c, cut[1], 12, .regular); unit = (t, t.measure(in: Self.endless)) }
            for z in [27, 23, 20, 17, 15] as [CGFloat] {
                let t = text(c, cut[0], z, .regular), m = t.measure(in: Self.endless); value = (t, m)
                under = m.width + (unit.map { $0.1.width + 3 } ?? 0) > room
                if !under { break }
            }
            under = under && unit != nil
        }
        let tall = size.height + (value?.1.height ?? 0) + (under ? unit?.1.height ?? 0 : 0), y: CGFloat
        switch s.run { case .into: y = px(far); case .out: y = px(s.to - far) - tall; case .beside: y = px(middle) - tall / 2 }
        put(c, name, a, y, size)
        guard let value else { return }
        let top = y + size.height; put(c, value.0, a - 1, top, value.1)
        if let unit {
            if under { put(c, unit.0, a, top + value.1.height, unit.1) } else { put(c, unit.0, a + value.1.width + 3, top + value.0.firstBaseline(in: Self.endless) - unit.0.firstBaseline(in: Self.endless), unit.1) }
        }
    }
}
