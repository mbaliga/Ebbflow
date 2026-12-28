import SwiftUI

/// One thing at a time, as a river: what comes first runs in, what follows runs out. The names above it, a tap on a stream and a
/// swipe all lead to the next thing, and the links that don't run through this one are listed under it.
struct GraphScreen: View {
    @Environment(AppModel.self) private var model
    @SceneStorage("graph.sources") private var sources = false
    @State private var focus = ""
    @State private var lit = false
    @State private var month = -1
    /// How often "more" was pressed, above, below and beside.
    @State private var up = 0
    @State private var down = 0
    @State private var side = 0
    /// Where the next picture comes from.
    @State private var way = CGSize.zero
    @State private var all = false
    @State private var parts = false
    @State private var search = ""
    @State private var finding = false
    @FocusState private var typing: Bool
    @ScaledMetric(relativeTo: .body) private var hundred: CGFloat = 100

    private struct Where: Hashable { var sources: Bool, id: String, month: Int, type: Float, up, down, side: Int }
    private static let shape = "What comes first runs in from above, what follows runs out below. Beside it: the same day, either way round. The further the ink reaches, the surer. Tap a stream to go there."

    var body: some View {
        let at = Where(sources: sources, id: focus, month: month, type: Float(min(max(hundred / 100, 1), 1.5)), up: up, down: down, side: side)
        let _ = (lit, way, all, parts, search, finding)
        ScrollView {
            Asking(at, { $0.river(sources: at.sources, id: at.id, month: Int32(at.month), type: at.type, up: Int32(at.up), down: Int32(at.down), side: Int32(at.side)) }) { (p: RiverPicture) in
                if let main = p.main { river(p, main) } else { Empty(symbol: "circle.hexagongrid", button: "See a sample", note: p.note) { Task { await model.enterSample() } }.padding(.horizontal, Look.edge) }
            }
            .padding(.bottom, 40)
        }
        .background(Look.ground).navigationTitle("Graph").navigationBarTitleDisplayMode(.inline)
        // The drawing gets the room: the field comes when it is asked for.
        .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Find", systemImage: finding ? "xmark" : "magnifyingglass") { finding.toggle(); search = "" }.accessibilityLabel(finding ? "Close" : "Find") } }
        .toolbar { ToolbarItem(placement: .principal) { Picker("Map", selection: $sources) { Text("Life").tag(false); Text("Sources").tag(true) }.pickerStyle(.segmented).frame(maxWidth: 200) } }
        .onChange(of: sources) { clear(); focus = ""; lit = false; month = -1 }
        .sensoryFeedback(.selection, trigger: focus)
    }

    private func clear() { up = 0; down = 0; side = 0; all = false; parts = false; way = .zero }
    private func to(_ id: String, _ from: CGSize = .zero) { clear(); way = from; focus = id; lit = true }

    private func river(_ p: RiverPicture, _ main: ThingRow) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if finding {
                TextField("Find", text: $search).textFieldStyle(.roundedBorder).focused($typing).onAppear { typing = true }.padding(.horizontal, Look.edge).padding(.vertical, 6)
                hits(p).padding(.horizontal, Look.edge)
            }
            NameRow(names: p.mains, chosen: main.key) { to($0) }
            RiverView(p: p, lit: lit, way: way) { s in
                switch s.run {
                case .into: if s.more > 0 { up += 1 } else { to(s.key, CGSize(width: 0, height: -1)) }
                case .out: if s.more > 0 { down += 1 } else { to(s.key, CGSize(width: 0, height: 1)) }
                case .beside: if s.more > 0 { side += 1 } else { to(s.key, CGSize(width: 1, height: 0)) }
                }
            } onBand: { lit.toggle() } onSwipe: { d in
                if let i = p.mains.firstIndex(where: { $0.key == main.key }), p.mains.indices.contains(i + d) { to(p.mains[i + d].key, CGSize(width: d, height: 0)) }
            }
            // On an iPad it leaves room for what is under it.
            .frame(maxWidth: 560).frame(maxWidth: .infinity).padding(.horizontal, 4)
            VStack(alignment: .leading, spacing: 22) {
                if let n = p.note { Text(n).font(.subheadline).foregroundStyle(Look.mid) }
                if p.months.count > 1 { months(p) }
                if sources { told(p, main) } else { life(p, main) }
            }
            .padding(.horizontal, Look.edge).padding(.top, 10)
        }
    }

    private func hits(_ p: RiverPicture) -> some View {
        ForEach(p.things.filter { $0.label.localizedCaseInsensitiveContains(search) }.prefix(5)) { n in
            Button { to(n.key); search = ""; finding = false } label: { row(n.label, n.hint) }.buttonStyle(.plain)
        }
    }

    private func months(_ p: RiverPicture) -> some View {
        let last = p.months.count - 1
        return VStack(spacing: 0) {
            Slider(value: Binding(get: { Double(p.month) }, set: { let m = Int($0.rounded()); month = m == last ? -1 : m }), in: 0...Double(last), step: 1) { Text("Month") }.tint(Look.violet).accessibilityValue(p.months[p.month])
            HStack { Text(p.months[0]); Spacer(); Text(p.months[p.month]).foregroundStyle(Look.ink).fontWeight(.medium); Spacer(); Text("Now") }.font(.footnote).foregroundStyle(Look.mid).accessibilityHidden(true)
        }
    }

    // Under the drawing.

    @ViewBuilder private func life(_ p: RiverPicture, _ main: ThingRow) -> some View {
        if lit {
            VStack(alignment: .leading, spacing: 14) {
                ChosenHead(n: main) { focus = ""; lit = false }
                joined(p)
                // Deep sleep says much the same as sleep: out of the way, and never out of reach.
                if !p.parts.isEmpty { if parts { links(p.parts) }; Button(parts ? "Fewer" : "\(p.parts.count) more") { parts.toggle() }.frame(minHeight: 44) }
            }
        }
        let shelf = lit ? p.others : p.links
        if shelf.top > 0 {
            Section2(title: lit ? "Other links" : "Links", info: Self.shape) {
                links(all ? shelf.all : Array(shelf.all.prefix(min(shelf.top, 6))))
                if shelf.all.count > min(shelf.top, 6) { Button(all ? "Fewer" : "All \(shelf.all.count)") { all.toggle() }.frame(minHeight: 44) }
            }
        }
        if !lit, !p.explained.isEmpty { Section2(title: "Explained away") { links(p.explained) } }
        if !lit, !p.away.isEmpty || !p.forgot.isEmpty {
            Section2(title: "Put away") {
                links(p.away)
                ForEach(p.forgot, id: \.self) { w in
                    HStack { Text(w.title); Spacer(minLength: 8); Button("Bring back") { Task { await model.tell("Back in") { $0.word(x: w.a, y: w.b, say: "", reason: nil) } } } }.frame(minHeight: 44)
                }
            }
        }
    }

    /// Who tells a measure and who leads, or what a device tells.
    @ViewBuilder private func told(_ p: RiverPicture, _ main: ThingRow) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 2) { Text(main.label).font(.title3).fontWeight(.medium); Text(main.kind == .source ? "Source" : "Measure").font(.footnote).foregroundStyle(Look.mid) }.accessibilityElement(children: .combine)
                Spacer()
                if p.ruled { NavigationLink("Change", value: Route.rule(main.key)).frame(minHeight: 44) }
            }
            joined(p)
        }
        let rest = p.mains.filter { $0.key != main.key }
        if !rest.isEmpty { Section2(title: "Others", info: Self.shape) { ForEach(rest) { n in Button { to(n.key) } label: { row(n.label, n.hint) }.buttonStyle(.plain) } } }
    }

    @ViewBuilder private func joined(_ p: RiverPicture) -> some View {
        ForEach(Array(p.joined.enumerated()), id: \.offset) { _, j in
            if let l = j.link { links([l]) } else { row(j.name, j.hint) }
        }
    }

    private func links(_ l: [LinkView]) -> some View {
        ForEach(l) { l in NavigationLink(value: Route.link(l.id)) { LinkLine(link: l) }.buttonStyle(.plain).accessibilityIdentifier("link") }
    }

    private func row(_ name: String, _ hint: String?) -> some View {
        VStack(alignment: .leading, spacing: 3) { Text(name); if let hint { Text(hint).font(.footnote).foregroundStyle(Look.mid) } }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle()).accessibilityElement(children: .combine)
    }
}

/// The things a river can be drawn for, in one row that runs on past the edge. The chosen one is brought into sight.
private struct NameRow: View {
    let names: [ThingRow], chosen: String, go: (String) -> Void
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        ScrollViewReader { r in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(names) { n in
                        Button { go(n.key) } label: { Text(n.label).fontWeight(n.key == chosen ? .semibold : .regular).foregroundStyle(n.key == chosen ? Look.ink : Look.mid).padding(.horizontal, 10).frame(minHeight: 44).contentShape(Rectangle()) }
                            .buttonStyle(.plain).accessibilityAddTraits(n.key == chosen ? .isSelected : []).accessibilityIdentifier("name").id(n.key)
                    }
                }
                .padding(.horizontal, Look.edge - 10)
            }
            .onChange(of: chosen) { withAnimation(still ? nil : .easeOut(duration: 0.25)) { r.scrollTo(chosen, anchor: .center) } }
        }
    }
}

/// What the main thing is, with a way to its days and what can be changed about it.
private struct ChosenHead: View {
    @Environment(AppModel.self) private var model
    let n: ThingRow, gone: () -> Void
    @State private var joins: Joins?
    @State private var naming = false
    @State private var name = ""
    private struct Near: Hashable { var id: String, turn: Int }

    var body: some View {
        let key = n.key, measured = [.signal, .state, .behaviour].contains(n.kind) && !key.hasPrefix("habit:")
        HStack {
            if measured { NavigationLink(value: Route.measure(key, 0)) { HStack { title; Image(systemName: "chevron.right").font(.footnote) }.frame(minHeight: 44).contentShape(Rectangle()) }.buttonStyle(.plain) } else { title.frame(minHeight: 44) }
            Spacer()
            if measured || n.kind == .source {
                Menu("Change", systemImage: "ellipsis.circle") {
                    Button("Rename", systemImage: "pencil") { name = n.label; naming = true }
                    if measured {
                        Button("Hide", systemImage: "eye.slash") { gone(); Task { await model.tell("Hidden") { $0.hide(key: key, on: true) } } }
                        if let j = joins, !j.same.isEmpty { Menu("Same as", systemImage: "arrow.triangle.merge") { ForEach(j.same) { o in Button(o.label) { gone(); Task { await model.tell("Joined") { $0.merge(gone: key, stays: o.key) } } } } } }
                        ForEach(joins?.joined ?? []) { o in Button("Split \(o.label)", systemImage: "arrow.triangle.branch") { Task { await model.tell("Split") { $0.split(key: o.key) } } } }
                    }
                }.labelStyle(.iconOnly).frame(width: 44, height: 44)
            }
        }
        .task(id: Near(id: key, turn: model.turn)) { joins = await model.ask { $0.joins(key: key) } }
        .alert("Name", isPresented: $naming) {
            TextField("Name", text: $name)
            Button("Save") { let to = name; Task { await model.tell("Renamed") { $0.rename(id: key, name: to) } } }
            Button("Cancel", role: .cancel) {}
        }
    }

    private var title: some View { VStack(alignment: .leading, spacing: 2) { Text(n.label).font(.title3).fontWeight(.medium); Text(n.hint).font(.footnote).foregroundStyle(Look.mid) } }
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
