import SwiftUI

struct GraphScreen: View {
    @Environment(AppModel.self) private var model
    @State private var focus: String?
    @State private var month = 0.0
    @State private var search = ""

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let p = shown, p.cells.count > 1 {
                    Globe(picture: p, focus: $focus)
                    if model.months.count > 1 { slider(p) }
                    if let f = focus, let cell = p.cells.first(where: { $0.id == f }) {
                        NavigationLink(value: Route.signal(f)) { HStack { Text(cell.label).font(.title3).fontWeight(.medium); Image(systemName: "chevron.right").font(.footnote) } }
                            .buttonStyle(.plain).frame(minHeight: 44)
                    }
                    list(p)
                } else if model.ready {
                    Empty(symbol: "point.3.connected.trianglepath.dotted", title: "Forms after two weeks")
                }
            }
            .padding(.horizontal, Look.edge)
            .padding(.bottom, 40)
        }
        .background(Look.ground)
        .navigationTitle("Graph")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $search, prompt: "Find a signal")
        .searchSuggestions {
            ForEach((shown?.cells ?? []).filter { search.isEmpty || $0.label.localizedCaseInsensitiveContains(search) }) { c in
                Button(c.label) { focus = c.id; search = "" }.foregroundStyle(Look.ink)
            }
        }
        .toolbar { ToolbarItem(placement: .topBarTrailing) { NavigationLink(value: Route.tests) { Label("Tests", systemImage: "testtube.2") } } }
        .onChange(of: model.months.count, initial: true) { _, n in month = Double(max(n - 1, 0)) }
    }

    private var shown: TissuePicture? { model.months.isEmpty ? nil : model.months[min(max(Int(month.rounded()), 0), model.months.count - 1)] }

    private func slider(_ p: TissuePicture) -> some View {
        VStack(spacing: 2) {
            Slider(value: $month, in: 0...Double(model.months.count - 1), step: 1) { Text("Month") }.tint(Look.violet).accessibilityValue(p.month)
            Text(p.month).font(.footnote).foregroundStyle(Look.mid).accessibilityHidden(true)
        }
    }

    private func list(_ p: TissuePicture) -> some View {
        let links = p.links.filter { focus == nil || $0.a == focus || $0.b == focus }
        return VStack(alignment: .leading, spacing: 16) {
            if links.isEmpty { Text("No links").foregroundStyle(Look.mid) }
            ForEach(links) { l in NavigationLink(value: Route.link(l.id)) { LinkLine(link: l) }.buttonStyle(.plain) }
        }
        .padding(.top, 6)
    }
}

/// Behind a link: how far it has climbed, every pair of days, what was taken out, and the person's say.
struct LinkScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let id: String
    @State private var picture: LinkPicture?
    @State private var naming = false
    @State private var reason = ""
    @State private var forgetting = false

    var body: some View {
        ScrollView {
            if let p = picture {
                VStack(alignment: .leading, spacing: Look.gap) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("\(p.row.aLabel) \(p.row.nextDay ? "›" : "&") \(p.row.bLabel)").font(.title2).fontWeight(.medium)
                        Text(p.size).font(.title3)
                        Text(p.range).font(.subheadline).foregroundStyle(Look.mid)
                    }
                    Scatter(points: p.points, x: p.row.aLabel, y: p.row.bLabel, days: p.row.days)
                    steps(p)
                    if !p.accounted.isEmpty { chips("Accounted for", p.accounted) }
                    if !p.reasons.isEmpty { chips("Your reasons", p.reasons) }
                    if p.testable { NavigationLink(value: Route.newTest(p.row.id)) { Text("Test it").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).controlSize(.large).tint(Look.violet) }
                }
                .padding(.horizontal, Look.edge).padding(.bottom, 40)
            }
        }
        .background(Look.ground)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            Menu("Your say", systemImage: "ellipsis.circle") {
                Button("Another reason", systemImage: "plus.bubble") { naming = true }
                Button(picture?.denied == true ? "Could be after all" : "Can't be", systemImage: "hand.raised") { Task { await model.deny(id, picture?.denied != true); await load() } }
                Button("Forget", systemImage: "trash", role: .destructive) { forgetting = true }
            }
        }
        .alert("Another reason", isPresented: $naming) {
            TextField("Exams, new job", text: $reason)
            Button("Add") { let r = reason; reason = ""; Task { await model.reason(id, r); await load() } }.disabled(reason.trimmingCharacters(in: .whitespaces).isEmpty)
            Button("Cancel", role: .cancel) { reason = "" }
        }
        .confirmationDialog("Forget this link?", isPresented: $forgetting, titleVisibility: .visible) {
            Button("Forget", role: .destructive) { Task { await model.forget(id); dismiss() } }
        }
        .task(id: model.turn) { await load() }
    }

    private func load() async { picture = await model.link(id) }

    private func steps(_ p: LinkPicture) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            ForEach([1, 2, 3, 5], id: \.self) { g in
                HStack(spacing: 12) {
                    Image(systemName: g <= p.row.grade ? "checkmark" : "circle.dotted").foregroundStyle(g <= p.row.grade ? Look.ink : Look.mid).frame(width: 20)
                    Text(Sureness.words[g]).foregroundStyle(g <= p.row.grade ? Look.ink : Look.mid)
                    Spacer()
                }
                .accessibilityElement(children: .combine).accessibilityValue(g <= p.row.grade ? "Reached" : "Not yet")
            }
        }
    }

    private func chips(_ title: String, _ words: [String]) -> some View {
        VStack(alignment: .leading, spacing: 6) { Label2(title); Text(words.joined(separator: " / ")).font(.subheadline) }
    }
}

struct Scatter: View {
    let points: [CGPoint]
    let x: String, y: String, days: Int
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("↑ \(y)").font(.caption).foregroundStyle(Look.mid)
            Canvas { c, size in
                guard let x0 = points.map(\.x).min(), let x1 = points.map(\.x).max(), let y0 = points.map(\.y).min(), let y1 = points.map(\.y).max() else { return }
                for p in points {
                    let q = CGPoint(x: 6 + (p.x - x0) / max(x1 - x0, 1e-9) * (size.width - 12), y: size.height - 6 - (p.y - y0) / max(y1 - y0, 1e-9) * (size.height - 12))
                    c.fill(Path(ellipseIn: CGRect(x: q.x - 3.5, y: q.y - 3.5, width: 7, height: 7)), with: .color(Look.ink.opacity(0.5)))
                }
                var axis = Path(); axis.move(to: CGPoint(x: 0, y: 0)); axis.addLine(to: CGPoint(x: 0, y: size.height)); axis.addLine(to: CGPoint(x: size.width, y: size.height))
                c.stroke(axis, with: .color(Look.faint), lineWidth: 1)
            }
            .frame(height: 220)
            HStack { Text("\(days) days"); Spacer(); Text("\(x) →") }.font(.caption).foregroundStyle(Look.mid)
        }
        .accessibilityElement().accessibilityLabel("\(y) against \(x), \(days) days")
    }
}
