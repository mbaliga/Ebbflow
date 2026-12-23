import simd
import SwiftUI

/// The living map: every signal is a cell, and cells of a kind share walls. A thread joins two that move together.
/// Drag to turn it, tap a cell to light its threads.
struct Globe: View {
    let picture: TissuePicture
    @Binding var focus: String?
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var turn = simd_quatd(angle: -0.35, axis: [1, 0, 0]) * simd_quatd(angle: 0.6, axis: [0, 1, 0])
    @State private var held: simd_quatd?
    @State private var tissue = Tissue(cells: [])

    var body: some View {
        GeometryReader { g in
            let r = min(g.size.width, g.size.height) / 2 - 14
            let mid = CGPoint(x: g.size.width / 2, y: g.size.height / 2)
            Face(picture: picture, focus: focus, tissue: tissue, mid: mid, r: r, turn: turn)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 6).onChanged { v in
                    let from = held ?? turn
                    if held == nil { held = turn }
                    let dx = Double(v.translation.width / r), dy = Double(v.translation.height / r)
                    turn = simd_quatd(angle: dy, axis: [1, 0, 0]) * simd_quatd(angle: dx, axis: [0, 1, 0]) * from
                }.onEnded { v in
                    held = nil
                    guard !still else { return }
                    let dx = Double((v.predictedEndTranslation.width - v.translation.width) / r) * 0.5
                    withAnimation(.easeOut(duration: 0.8)) { turn = simd_quatd(angle: dx, axis: [0, 1, 0]) * turn }
                })
                .simultaneousGesture(SpatialTapGesture().onEnded { t in
                    let x = Double((t.location.x - mid.x) / r), y = Double((mid.y - t.location.y) / r)
                    guard x * x + y * y <= 1 else { focus = nil; return }
                    let p = turn.inverse.act([x, y, (1 - x * x - y * y).squareRoot()])
                    let hit = tissue.cells.max { simd_dot($0.at, p) < simd_dot($1.at, p) }?.cell.id
                    focus = hit == focus ? nil : hit
                })
        }
        .aspectRatio(1, contentMode: .fit)
        .onChange(of: picture.cells, initial: true) { tissue = Tissue(cells: picture.cells) }
        .onChange(of: focus) { _, id in
            // Turn the chosen cell to the front.
            guard let id, let at = tissue.cells.first(where: { $0.cell.id == id })?.at else { return }
            let to = simd_quatd(from: simd_normalize(turn.act(at)), to: simd_normalize([0, 0.08, 1])) * turn
            withAnimation(still ? nil : .easeInOut(duration: 0.45)) { turn = to }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Graph")
        .accessibilityValue("\(picture.cells.count) signals, \(picture.links.count) links")
        .accessibilityHint("Each link is listed below")
    }
}

/// The drawing, apart from the gestures, so SwiftUI can carry a turn from one frame to the next.
private struct Face: View, Animatable {
    let picture: TissuePicture
    let focus: String?
    let tissue: Tissue
    let mid: CGPoint
    let r: CGFloat
    var turn: simd_quatd

    var animatableData: AnimatablePair<AnimatablePair<Double, Double>, AnimatablePair<Double, Double>> {
        get { let v = turn.vector; return .init(.init(v.x, v.y), .init(v.z, v.w)) }
        set { turn = simd_quatd(vector: SIMD4(newValue.first.first, newValue.first.second, newValue.second.first, newValue.second.second)).normalized }
    }

    var body: some View { Canvas { c, _ in draw(c, mid, r) } }

    private func draw(_ c: GraphicsContext, _ mid: CGPoint, _ r: CGFloat) {
        let near = focus.map { f in Set(picture.links.filter { $0.a == f || $0.b == f }.flatMap { [$0.a, $0.b] } + [f]) }
        func flat(_ v: SIMD3<Double>, lift: Double = 1) -> CGPoint { CGPoint(x: mid.x + CGFloat(v.x * lift) * r, y: mid.y - CGFloat(v.y * lift) * r) }
        let placed = tissue.cells.map { ($0, turn.act($0.at)) }.sorted { $0.1.z < $1.1.z }

        for (cell, at) in placed where at.z > -0.25 {
            let wall = cell.wall.map { turn.act($0) }
            let shape = rounded(wall.map { flat($0) })
            let depth = min(max(0.25 + at.z * 0.75, 0), 1)
            let lit = near == nil || near!.contains(cell.cell.id)
            let texture = Texture.of(Family.allCases.firstIndex(of: cell.cell.family) ?? 0)
            c.texture(texture == .solid ? .lines : texture, in: shape, color: Look.ink, strength: depth * (lit ? 0.42 : 0.12))
            if cell.cell.id == focus {
                c.fill(shape, with: .radialGradient(Gradient(colors: [Look.radium.opacity(0.5), Look.radium.opacity(0.08)]), center: flat(at), startRadius: 0, endRadius: r * 0.45))
            }
            c.stroke(shape, with: .color(cell.cell.id == focus ? Look.radium : Look.ink.opacity(depth * (lit ? 0.75 : 0.25))), lineWidth: cell.cell.id == focus ? 2 : 1.1)
        }

        let at = Dictionary(uniqueKeysWithValues: tissue.cells.map { ($0.cell.id, turn.act($0.at)) })
        for l in picture.links {
            guard let a = at[l.a], let b = at[l.b] else { continue }
            let lit = focus == nil || l.a == focus || l.b == focus
            guard lit || focus == nil else { continue }
            var path = Path()
            var front = 0.0
            for i in 0...24 {
                let t = Double(i) / 24
                let v = simd_normalize(simd_mix(a, b, SIMD3(repeating: t)) + SIMD3(0, 0, 1e-6))
                let p = flat(v, lift: 1 + 0.16 * sin(.pi * t))
                front += v.z / 25
                if i == 0 { path.move(to: p) } else { path.addLine(to: p) }
            }
            let fade = min(max(0.35 + front * 0.8, 0.08), 1)
            let style = StrokeStyle(lineWidth: 1.2 + abs(l.effect) * 3.2, lineCap: .round, dash: l.up ? [] : [2, 6])
            c.stroke(path, with: .color(Look.violet.opacity(fade * (focus == nil ? 0.75 : 1))), style: style)
        }

        // Names last, front ones first, and only where there is room.
        var taken: [CGRect] = []
        for (cell, at) in placed.reversed() where at.z > 0.12 {
            let lit = near == nil || near!.contains(cell.cell.id)
            guard lit else { continue }
            let text = c.resolve(Text(cell.cell.label).font(.caption).fontWeight(cell.cell.id == focus ? .bold : .medium).foregroundStyle(Look.ink))
            let size = text.measure(in: CGSize(width: 120, height: 40)), p = flat(at)
            let box = CGRect(x: p.x - size.width / 2 - 5, y: p.y - size.height / 2 - 2, width: size.width + 10, height: size.height + 4)
            guard !taken.contains(where: { $0.intersects(box) }) else { continue }
            taken.append(box)
            c.fill(Path(roundedRect: box, cornerRadius: 6), with: .color(Look.ground.opacity(0.72)))
            c.draw(text, in: box.insetBy(dx: 5, dy: 2))
        }
    }

    /// Plant cells: straight walls, soft corners.
    private func rounded(_ p: [CGPoint]) -> Path {
        guard p.count > 2 else { return Path() }
        func between(_ a: CGPoint, _ b: CGPoint, _ t: CGFloat) -> CGPoint { CGPoint(x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t) }
        var path = Path()
        for i in p.indices {
            let a = p[i], b = p[(i + 1) % p.count], d = p[(i + 2) % p.count]
            if i == 0 { path.move(to: between(a, b, 0.25)) }
            path.addLine(to: between(a, b, 0.75))
            path.addQuadCurve(to: between(b, d, 0.25), control: b)
        }
        path.closeSubpath()
        return path
    }
}

/// Cells on a sphere that share walls: each holds the ground nearest to its middle.
struct Tissue {
    struct Placed { var cell: Cell; var at: SIMD3<Double>; var wall: [SIMD3<Double>] }
    var cells: [Placed]

    init(cells list: [Cell]) {
        // Kinds lie side by side, because neighbours in this order are neighbours on the sphere.
        let ordered = list.sorted { ($0.family.rawValue, $0.id) < ($1.family.rawValue, $1.id) }
        let n = max(ordered.count, 1), golden = Double.pi * (3 - 5.0.squareRoot())
        let at: [SIMD3<Double>] = ordered.indices.map { i in
            let y = 1 - (Double(i) + 0.5) / Double(n) * 2, r = (1 - y * y).squareRoot(), t = golden * Double(i)
            return [cos(t) * r, y, sin(t) * r]
        }
        cells = ordered.enumerated().map { i, cell in Placed(cell: cell, at: at[i], wall: Tissue.wall(i, at)) }
    }

    static func wall(_ i: Int, _ at: [SIMD3<Double>]) -> [SIMD3<Double>] {
        let s = at[i]
        let e1 = simd_normalize(simd_cross(abs(s.y) < 0.9 ? SIMD3<Double>(0, 1, 0) : SIMD3<Double>(1, 0, 0), s)), e2 = simd_cross(s, e1)
        // On the plane that touches the sphere at the cell's middle, every wall is a straight cut.
        let far = 2.2
        var poly: [SIMD2<Double>] = (0..<12).map { k in let a = Double(k) / 12 * 2 * .pi; return [far * cos(a), far * sin(a)] }
        for j in at.indices where j != i {
            let d = s - at[j], k = simd_dot(s, d), u = simd_dot(e1, d), v = simd_dot(e2, d)
            func side(_ p: SIMD2<Double>) -> Double { k + p.x * u + p.y * v }
            var next: [SIMD2<Double>] = []
            for q in poly.indices {
                let a = poly[q], b = poly[(q + 1) % poly.count], fa = side(a), fb = side(b)
                if fa >= 0 { next.append(a) }
                if (fa >= 0) != (fb >= 0) { next.append(a + (b - a) * (fa / (fa - fb))) }
            }
            poly = next
            if poly.count < 3 { return [] }
        }
        // Drop corners that all but coincide, then draw the wall in a little: the gap is the shared wall.
        var kept: [SIMD2<Double>] = []
        for p in poly where kept.last.map({ simd_distance($0, p) > 0.03 }) ?? true { kept.append(p) }
        if let f = kept.first, let l = kept.last, kept.count > 3, simd_distance(f, l) <= 0.03 { kept.removeLast() }
        return kept.map { p in let q = p * 0.94; return simd_normalize(s + e1 * q.x + e2 * q.y) }
    }
}
