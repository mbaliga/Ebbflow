import SwiftUI

/// Everything in the record as one living tissue: what is joined sits side by side, and what matters more takes more room.
struct GraphScreen: View {
    @Environment(AppModel.self) private var model
    @State private var focus: String?
    @State private var month = -1.0
    @State private var search = ""
    @SceneStorage("graph.sources") private var sources = false
    @State private var links: [LinkView] = []
    @State private var aside: [LinkView] = []
    @State private var joins: Joins?
    private struct Near: Hashable { var id: String?, turn: Int }
    @State private var naming: LifeNode?
    @State private var name = ""

    var body: some View {
        let sources = self.sources; let _ = (links, aside, joins)
        ScrollView {
            Asking(sources, { sources ? $0.sourceGraph() : $0.graph() }) { (g: LifeGraph) in
                if g.nodes.count < 2 { Empty(symbol: "circle.hexagongrid", button: "See a sample") { Task { await model.enterSample() } } } else { graph(g) }
            }
            .padding(.horizontal, Look.edge).padding(.bottom, 40)
        }
        .background(Look.ground).navigationTitle("Graph").navigationBarTitleDisplayMode(.inline)
        .searchable(text: $search, prompt: "Find")
        .toolbar { ToolbarItem(placement: .principal) { Picker("Map", selection: $sources) { Text("Life").tag(false); Text("Sources").tag(true) }.pickerStyle(.segmented).frame(maxWidth: 200) } }
        .onChange(of: sources) { focus = nil; month = -1 }
        .task(id: model.turn) { links = await model.ask { $0.links() } ?? []; aside = await model.ask { $0.aside() } ?? [] }
        .task(id: Near(id: focus, turn: model.turn)) { joins = nil; if let id = focus { joins = await model.ask { $0.joins(key: id) } } }
        .alert("Name", isPresented: Binding(get: { naming != nil }, set: { if !$0 { naming = nil } })) {
            TextField("Name", text: $name)
            Button("Save") { if let id = naming?.id { let n = name; Task { await model.tell("Renamed") { $0.rename(id: id, name: n) } } } }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func graph(_ g: LifeGraph) -> some View {
        let at = month < 0 ? g.frames.count - 1 : min(Int(month.rounded()), g.frames.count - 1), frame = g.frames[at]
        let hits = search.isEmpty ? nil : Set(g.nodes.filter { $0.label.localizedCaseInsensitiveContains(search) }.map(\.id))
        return VStack(alignment: .leading, spacing: 16) {
            // On an iPad it leaves room for what is under it.
            TissueView(graph: g, frame: frame, focus: $focus, hits: hits).frame(maxWidth: 680).frame(maxWidth: .infinity)
            if g.frames.count > 1 {
                VStack(spacing: 0) {
                    Slider(value: Binding(get: { Double(at) }, set: { month = $0 }), in: 0...Double(g.frames.count - 1), step: 1) { Text("Month") }.tint(Look.violet).accessibilityValue(frame.label)
                    HStack { Text(g.frames[0].label); Spacer(); Text(frame.label).foregroundStyle(Look.ink).fontWeight(.medium); Spacer(); Text("Now") }.font(.footnote).foregroundStyle(Look.mid).accessibilityHidden(true)
                }
            }
            if let hits, !hits.isEmpty, focus == nil { ForEach(g.nodes.filter { hits.contains($0.id) }.prefix(6)) { n in Button { focus = n.id; search = "" } label: { Text(n.label).frame(minHeight: 44) }.buttonStyle(.plain) } }
            if let id = focus, let n = g.nodes.first(where: { $0.id == id }) { chosen(n, g) } else if !sources {
                list(links)
                if !aside.isEmpty { Section2(title: "Your word") { list(aside) } }
            }
        }
    }

    @ViewBuilder private func chosen(_ n: LifeNode, _ g: LifeGraph) -> some View {
        let key = n.id, own = links.filter { $0.a == key || $0.b == key }, measured = [.signal, .state, .behaviour].contains(n.kind) && !n.id.hasPrefix("habit:")
        HStack {
            if measured { NavigationLink(value: Route.measure(key, 0)) { HStack { Text(n.label).font(.title3).fontWeight(.medium); Image(systemName: "chevron.right").font(.footnote) }.frame(minHeight: 44).contentShape(Rectangle()) }.buttonStyle(.plain) }
            else { Text(n.label).font(.title3).fontWeight(.medium).frame(minHeight: 44) }
            Spacer()
            if measured || n.kind == .source {
                Menu("Change", systemImage: "ellipsis.circle") {
                    Button("Rename", systemImage: "pencil") { name = n.label; naming = n }
                    if measured {
                        Button("Hide", systemImage: "eye.slash") { focus = nil; Task { await model.tell("Hidden") { $0.hide(key: key, on: true) } } }
                        if let j = joins, !j.same.isEmpty { Menu("Same as", systemImage: "arrow.triangle.merge") { ForEach(j.same) { o in Button(o.label) { focus = nil; Task { await model.tell("Joined") { $0.merge(gone: key, stays: o.key) } } } } } }
                        ForEach(joins?.joined ?? []) { o in Button("Split \(o.label)", systemImage: "arrow.triangle.branch") { Task { await model.tell("Split") { $0.split(key: o.key) } } } }
                    }
                }.labelStyle(.iconOnly).frame(width: 44, height: 44)
            }
        }
        let near = Set(g.edges.filter { $0.a == key || $0.b == key }.map { $0.a == key ? $0.b : $0.a })
        if !near.isEmpty { Text(g.nodes.filter { near.contains($0.id) }.map(\.label).joined(separator: ", ")).font(.subheadline).foregroundStyle(Look.mid) }
        list(own)
    }

    private func list(_ l: [LinkView]) -> some View {
        VStack(alignment: .leading, spacing: 14) { ForEach(l) { l in NavigationLink(value: Route.link(l.id)) { LinkLine(link: l) }.buttonStyle(.plain).accessibilityIdentifier("link") } }.padding(.top, 6)
    }
}

/// Draws the engine's map. A touch lights a cell and the cells it is joined to.
struct TissueView: View {
    let graph: LifeGraph, frame: Frame
    @Binding var focus: String?
    let hits: Set<String>?
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        let nodes = Dictionary(uniqueKeysWithValues: graph.nodes.map { ($0.id, $0) }), alive = Set(frame.alive), all = graph.edges + frame.links
        let near = focus.map { f in Set(all.filter { $0.a == f || $0.b == f }.flatMap { [$0.a, $0.b] }) }
        GeometryReader { g in
            Canvas { c, size in
                let k = size.width
                for cell in graph.map.cells {
                    guard let n = nodes[cell.id] else { continue }
                    let here = alive.contains(cell.id), shape = Self.round(cell, k), lit = cell.id == focus
                    let shown = here && (near?.contains(cell.id) ?? true) && (hits?.contains(cell.id) ?? true)
                    c.fill(shape, with: .color(Look.ink.opacity(here ? 0.05 + 0.13 * n.weight : 0.02)))
                    if shown, let t = Self.texture(n.kind) { c.texture(t, in: shape, color: Look.ink, strength: 0.28) }
                    if lit { c.fill(shape, with: .color(Look.radium.opacity(0.5))) }
                    c.stroke(shape, with: .color(lit ? Look.ink : Look.ink.opacity(shown ? 0.55 : 0.16)), lineWidth: lit ? 2 : 1)
                }
                let middle = Dictionary(uniqueKeysWithValues: graph.map.cells.map { ($0.id, CGPoint(x: $0.x * k, y: $0.y * k)) })
                for e in frame.links {
                    guard let a = middle[e.a], let b = middle[e.b], focus == nil || e.a == focus || e.b == focus else { continue }
                    var p = Path(); p.move(to: a)
                    let dx = b.x - a.x, dy = b.y - a.y; p.addQuadCurve(to: b, control: CGPoint(x: (a.x + b.x) / 2 - dy * 0.16, y: (a.y + b.y) / 2 + dx * 0.16))
                    // Whole when the two rise together, broken when one falls as the other rises.
                    c.stroke(p, with: .color(Look.violet.opacity(focus == nil ? 0.45 : 0.95)), style: StrokeStyle(lineWidth: 0.8 + CGFloat(e.step?.rungs ?? 1) * 0.9, lineCap: .round, dash: e.effect < 0 ? [5, 5] : []))
                }
                for cell in graph.map.cells {
                    guard let n = nodes[cell.id], alive.contains(cell.id) else { continue }
                    let shown = (near?.contains(cell.id) ?? true) && (hits?.contains(cell.id) ?? true)
                    let xs = stride(from: 0, to: cell.corners.count, by: 2).map { cell.corners[$0] }, w = CGFloat((xs.max() ?? 0) - (xs.min() ?? 0)) * k - 12
                    guard w > 30, shown else { continue }
                    let long = n.label.split(separator: " ").map(\.count).max() ?? 1, size = min(13, max(8.5, w / CGFloat(long) * 1.75))
                    guard CGFloat(long) * size * 0.56 <= w + 6 else { continue }
                    let text = c.resolve(Text(n.label).font(.system(size: size, weight: n.weight > 0.7 ? .semibold : .regular)).foregroundStyle(Look.ink))
                    let box = text.measure(in: CGSize(width: w, height: size * 3.8)), m = CGPoint(x: cell.x * k, y: cell.y * k)
                    let back = CGRect(x: m.x - box.width / 2 - 3, y: m.y - box.height / 2 - 1, width: box.width + 6, height: box.height + 2)
                    c.fill(Path(roundedRect: back, cornerRadius: 5), with: .color(Look.ground.opacity(cell.id == focus ? 0 : 0.72)))
                    c.draw(text, in: CGRect(x: m.x - box.width / 2, y: m.y - box.height / 2, width: box.width, height: box.height))
                }
            }
            .contentShape(Rectangle())
            .onTapGesture { at in
                let hit = graph.map.cells.first { alive.contains($0.id) && Self.round($0, g.size.width).contains(at) }?.id
                withAnimation(still ? nil : .easeOut(duration: 0.2)) { focus = hit == focus ? nil : hit }
            }
        }
        .aspectRatio(1 / graph.map.tall, contentMode: .fit)
        .sensoryFeedback(.selection, trigger: focus)
        .accessibilityElement(children: .contain).accessibilityLabel("Map, \(frame.label), \(frame.alive.count) things, \(frame.links.count) links").accessibilityIdentifier("map")
        .accessibilityChildren { ForEach(graph.nodes.filter { alive.contains($0.id) }) { n in Button(n.label) { focus = n.id } } }
    }

    static func texture(_ k: Thing) -> Texture? {
        switch k { case .behaviour, .rule: .dots; case .state: .lines; case .event, .source: .hatch; case .context: .cross; case .test: .checks; case .signal, .link: nil }
    }

    /// The engine gives straight corners; tissue has none.
    static func round(_ cell: CellShape, _ k: CGFloat) -> Path {
        let n = cell.corners.count / 2; guard n > 2 else { return Path() }
        // Drawn a little smaller than it is, so two walls never share a line.
        func corner(_ i: Int) -> CGPoint { let j = (i % n) * 2, x = cell.corners[j], y = cell.corners[j + 1]; let d = max(hypot(x - cell.x, y - cell.y), 1e-6), s = 1 - min(1.6 / (d * Double(k)), 0.4); return CGPoint(x: (cell.x + (x - cell.x) * s) * Double(k), y: (cell.y + (y - cell.y) * s) * Double(k)) }
        func mid(_ a: CGPoint, _ b: CGPoint) -> CGPoint { CGPoint(x: (a.x + b.x) / 2, y: (a.y + b.y) / 2) }
        var p = Path(); p.move(to: mid(corner(n - 1), corner(0)))
        for i in 0..<n { p.addQuadCurve(to: mid(corner(i), corner(i + 1)), control: corner(i)) }
        p.closeSubpath(); return p
    }
}

/// Behind a link: how far it has climbed, every pair of days, what was taken out, and the person's word on it.
struct LinkScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let id: LinkID

    var body: some View {
        let id = self.id
        ScrollView {
            Asking(id, { $0.link(x: id.a, y: id.b, lag: Int32(id.lag)) }) { (p: LinkPicture) in
                VStack(alignment: .leading, spacing: Look.gap) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(p.view.title.arrows).font(.title2).fontWeight(.medium)
                        if let per = p.view.per, let e = p.view.effect { Text("\(per) → \(e)").font(.title3).monospacedDigit() }
                        if let r = p.view.range { Text(r).font(.subheadline).foregroundStyle(Look.mid).monospacedDigit() }
                    }
                    .accessibilityElement(children: .ignore).accessibilityLabel(p.view.aloud)
                    if let s = p.view.say, s != "reason" || p.view.reason != nil {
                        HStack {
                            Text(s == "no" ? "You said it can't be" : s == "forget" ? "You put it away" : "Your reason: \(p.view.reason ?? "")")
                            Spacer()
                            Button(s == "reason" ? "Remove" : "Bring back") { say("", nil, "Back in") }.frame(minHeight: 44)
                        }
                    }
                    Scatter(p: p)
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(p.view.climbs, id: \.self) { c in
                            HStack(spacing: 12) {
                                Image(systemName: c.passed ? "checkmark" : "circle.dotted").foregroundStyle(c.passed ? Look.ink : Look.mid).frame(width: 20)
                                Text(c.label).foregroundStyle(c.passed ? Look.ink : Look.mid)
                                Info(c.label, c.info)
                            }
                            .frame(minHeight: 32).accessibilityElement(children: .contain).accessibilityValue(c.passed ? "Reached" : "Not yet")
                        }
                    }
                    if let e = p.view.explainedBy { Section2(title: "Explained by") { Text(e) } }
                    if !p.view.accounted.isEmpty { Section2(title: "Taken out") { Text(p.view.accounted.joined(separator: ", ")).font(.subheadline) } }
                    if p.testable { NavigationLink(value: Route.newTest(from: id.a, result: id.b, lag: id.lag, idea: p.idea)) { Text("Test it").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).controlSize(.large).tint(Look.button) }
                }
                .padding(.horizontal, Look.edge).padding(.bottom, 40)
                .toolbar { menu(p.view) }
            }
        }
        .background(Look.ground).navigationBarTitleDisplayMode(.inline)
    }

    private func menu(_ v: LinkView) -> some View {
        let id = self.id
        return Menu("Your word", systemImage: "ellipsis.circle") {
            Menu("Another reason", systemImage: "plus.bubble") { ForEach(KindMenu.all, id: \.id) { k in Button(k.name) { say("reason", "kind:" + k.id, k.name) } } }
            Button("It can't be", systemImage: "hand.raised") { say("no", nil, "Put aside"); dismiss() }
            Button("Forget", systemImage: "trash", role: .destructive) { Task { await model.tell("Forgotten") { $0.word(x: id.a, y: id.b, say: "forget", reason: nil) } }; dismiss() }
        }
    }
    private func say(_ s: String, _ reason: String?, _ what: String) { let id = self.id; Task { await model.tell(what) { $0.word(x: id.a, y: id.b, say: s, reason: reason) } } }
}

private struct Scatter: View {
    let p: LinkPicture
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("↑ \(p.y)").font(.caption).foregroundStyle(Look.mid)
            Canvas { c, size in
                let xs = p.dots.map(\.x), ys = p.dots.map(\.y)
                guard let x0 = xs.min(), let x1 = xs.max(), let y0 = ys.min(), let y1 = ys.max() else { return }
                for d in p.dots {
                    let q = CGPoint(x: 6 + (d.x - x0) / max(x1 - x0, 1e-9) * (size.width - 12), y: size.height - 6 - (d.y - y0) / max(y1 - y0, 1e-9) * (size.height - 12))
                    c.fill(Path(ellipseIn: CGRect(x: q.x - 3.5, y: q.y - 3.5, width: 7, height: 7)), with: .color(Look.ink.opacity(0.5)))
                }
                var axis = Path(); axis.move(to: .zero); axis.addLine(to: CGPoint(x: 0, y: size.height)); axis.addLine(to: CGPoint(x: size.width, y: size.height)); c.stroke(axis, with: .color(Look.faint), lineWidth: 1)
            }
            .frame(height: 220)
            HStack { Text("\(p.view.days) days, \(p.view.dates)"); Spacer(); Text("\(p.x) →") }.font(.caption).foregroundStyle(Look.mid)
        }
        .accessibilityElement().accessibilityLabel("\(p.y) against \(p.x), \(p.view.days) days")
    }
}
