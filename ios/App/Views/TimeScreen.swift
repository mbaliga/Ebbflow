import SwiftUI

/// The same record at three distances: a day, twelve weeks, a year.
struct TimeScreen: View {
    @SceneStorage("time") private var span = 0
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                Picker("Span", selection: $span) { Text("Day").tag(0); Text("Weeks").tag(1); Text("Year").tag(2) }.pickerStyle(.segmented)
                switch span { case 0: DayLinesView(); case 1: Weeks(); default: Year() }
            }
            .padding(.horizontal, Look.edge).padding(.vertical, 12)
        }
        .background(Look.ground).navigationTitle("Time")
    }
}

/// Plain words side by side; the chosen one is underlined.
struct Words: View {
    let words: [Name], chosen: String
    let pick: (String) -> Void
    var body: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 22) {
                ForEach(words) { w in
                    Button { pick(w.key) } label: {
                        Text(w.label).foregroundStyle(w.key == chosen ? Look.ink : Look.mid).fontWeight(w.key == chosen ? .semibold : .regular)
                            .padding(.vertical, 11).overlay(alignment: .bottom) { Capsule().fill(Look.violet).frame(height: 2.5).opacity(w.key == chosen ? 1 : 0) }.contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).accessibilityAddTraits(w.key == chosen ? .isSelected : [])
                }
            }
        }
        .scrollIndicators(.hidden)
    }
}

/// A day as lines: who was recording, who was believed, and what the phone was doing.
private struct DayLinesView: View {
    @State private var day = Date.now.epochDay
    @SceneStorage("time.key") private var key = "steps"
    @State private var touched: Piece?
    @State private var choosing = false

    private struct Ask: Hashable { var day: Int64, key: String }

    var body: some View {
        let day = self.day, key = self.key
        Asking(Ask(day: day, key: key), { $0.day(day: day, key: key) }) { (p: DayPicture) in
            VStack(alignment: .leading, spacing: Look.gap) {
                HStack {
                    Button("Day before", systemImage: "chevron.left") { self.day -= 1 }
                    Spacer()
                    Button { choosing = true } label: { Text(p.title).font(.headline).foregroundStyle(Look.ink).frame(minHeight: 44) }.accessibilityHint("Choose a day").accessibilityIdentifier("day")
                    Spacer()
                    Button("Day after", systemImage: "chevron.right") { self.day += 1 }.disabled(day >= Date.now.epochDay)
                }
                .labelStyle(Arrow())
                if p.keys.count > 1 { Words(words: p.keys, chosen: p.key) { self.key = $0 } }
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(p.text).font(.system(.largeTitle, design: .rounded, weight: .medium)).monospacedDigit()
                        Spacer()
                        if let c = p.certainty { Text(c).font(.subheadline).foregroundStyle(Look.mid) }
                    }
                    .accessibilityElement(children: .ignore).accessibilityLabel(p.aloud)
                    if p.hours.contains(where: { $0 != nil }) { HoursView(hours: p.hours, now: p.now.map { Int($0) }) }
                    if let s = p.settled { LaneLine(lane: s, day: p.length, now: p.now, lit: true) { touched = $0 } }
                    if p.settled != nil || p.hours.contains(where: { $0 != nil }) { HourAxis() }
                }
                if !p.devices.isEmpty { lanes("Devices", p.devices, p, textured: true) }
                if p.parts.count > 1 { parts(p) }
                if !p.phone.isEmpty { lanes("Phone", p.phone, p, textured: false) }
            }
            .sheet(item: $touched) { StretchSheet(piece: $0, key: p.key) }
        }
        .sheet(isPresented: $choosing) {
            DatePicker("Day", selection: Binding(get: { self.day.date }, set: { self.day = $0.epochDay; choosing = false }), in: ...Date.now, displayedComponents: .date)
                .datePickerStyle(.graphical).labelsHidden().padding().tint(Look.violet).presentationDetents([.medium, .large])
        }
    }

    private struct Arrow: LabelStyle { func makeBody(configuration: Configuration) -> some View { configuration.icon.frame(width: 44, height: 44).contentShape(Rectangle()) } }

    private func lanes(_ name: String, _ list: [Lane], _ p: DayPicture, textured: Bool) -> some View {
        Section2(title: name) {
            ForEach(list) { lane in
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 8) {
                        if textured { Swatch(lane.texture) }
                        Text(lane.name).font(.subheadline)
                        if lane.roughly { Text("about").font(.caption).foregroundStyle(Look.mid) }
                    }
                    LaneLine(lane: lane, day: p.length, now: p.now, lit: false, tapped: nil)
                }
            }
        }
    }

    private func parts(_ p: DayPicture) -> some View {
        Section2(title: "Counted") {
            ForEach(Array(p.parts.enumerated()), id: \.offset) { _, part in
                HStack(spacing: 10) {
                    Swatch(part.texture).opacity(part.used ? 1 : 0.35)
                    Text(part.name).font(.subheadline)
                    Spacer()
                    Text(part.text).font(.subheadline).monospacedDigit().strikethrough(!part.used)
                }
                .foregroundStyle(part.used ? Look.ink : Look.mid)
                .accessibilityElement(children: .combine).accessibilityValue(part.used ? "" : "Not counted")
            }
            NavigationLink(value: Route.rule(p.key)) { Text("Change").font(.subheadline).frame(minHeight: 44) }
        }
    }
}

struct LaneLine: View {
    let lane: Lane, day: Double
    var now: Double?
    var lit: Bool
    var tapped: ((Piece) -> Void)?

    var body: some View {
        GeometryReader { g in
            Canvas { c, size in
                let mid = size.height / 2
                var base = Path(); base.move(to: CGPoint(x: 0, y: mid)); base.addLine(to: CGPoint(x: size.width, y: mid)); c.stroke(base, with: .color(Look.faint), lineWidth: 1)
                for p in lane.pieces {
                    let x = CGFloat(p.from / day) * size.width, w = max(CGFloat((p.until - p.from) / day) * size.width, 2.5)
                    c.texture(.of(p.texture), in: Path(roundedRect: CGRect(x: x, y: 2, width: w, height: size.height - 4), cornerRadius: min(4, w / 2)), color: Look.ink, strength: lit ? 1 : 0.7)
                }
                if let now { var n = Path(); let x = CGFloat(now / day) * size.width; n.move(to: CGPoint(x: x, y: 0)); n.addLine(to: CGPoint(x: x, y: size.height)); c.stroke(n, with: .color(Look.violet), lineWidth: 1.5) }
            }
            .contentShape(Rectangle())
            .onTapGesture { at in
                guard let tapped else { return }
                let h = Double(at.x / g.size.width) * day
                // The nearest stretch within a finger's width, so a two-minute walk can still be touched.
                if let near = lane.pieces.min(by: { distance($0, h) < distance($1, h) }), distance(near, h) < Double(22 / g.size.width) * day { tapped(near) }
            }
        }
        .frame(height: lit ? 44 : 18)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(lane.name)
        .accessibilityValue(lane.pieces.isEmpty ? "None" : lane.pieces.prefix(12).map { "\(Clock.text(hours: $0.from)) to \(Clock.text(hours: $0.until))\($0.device.map { ", \($0)" } ?? "")" }.joined(separator: "; "))
        .accessibilityActions { if let tapped { ForEach(lane.pieces.prefix(12)) { p in Button("\(Clock.text(hours: p.from)), \(p.device ?? "")") { tapped(p) } } } }
    }

    private func distance(_ p: Piece, _ h: Double) -> Double { h < p.from ? p.from - h : h > p.until ? h - p.until : 0 }
}

/// One stretch: who counted it, why, and a way to say otherwise.
private struct StretchSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let piece: Piece, key: String
    var body: some View {
        let key = self.key, piece = self.piece
        NavigationStack {
            Asking(key, { $0.rule(key: key) }) { (r: RulePicture) in
                List {
                    Line(name: piece.device ?? "–", value: piece.why ?? "")
                    Section("Use instead") {
                        ForEach(r.devices.filter { $0.name != piece.device }) { d in
                            Button { Task { await model.tell(d.name) { $0.trust(device: d.id, from: piece.at, until: piece.end, key: key) }; dismiss() } } label: { HStack { Swatch(d.texture); Text(d.name).foregroundStyle(Look.ink) } }
                        }
                    }
                }
            }
            .navigationTitle("\(Clock.text(hours: piece.from)) to \(Clock.text(hours: piece.until))").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Twelve weeks: every measure on the same days, trips and illness behind them, and each change in its place.
private struct Weeks: View {
    @Environment(AppModel.self) private var model
    @State private var adding = false
    var body: some View {
        Asking(0, { $0.weeks() }) { (w: WeeksView) in
            VStack(alignment: .leading, spacing: 20) {
                marks(w)
                ForEach(w.traces) { t in
                    NavigationLink(value: Route.measure(t.key, w.until)) {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack(alignment: .firstTextBaseline) { Text(t.label); Spacer(); Text(t.text).fontWeight(.medium).monospacedDigit() }.accessibilityHidden(true)
                            TraceView(trace: t, from: w.from, marks: w.marks)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                HStack { Text(w.from.date.formatted(.dateTime.day().month())); Spacer(); Text("Today") }.font(.caption).foregroundStyle(Look.mid).accessibilityHidden(true)
                if !w.changes.isEmpty { Section2(title: "Changes") { ForEach(w.changes) { ChangeLine(change: $0, showsName: true) } }.padding(.top, 14) }
            }
        }
        .sheet(isPresented: $adding) { MarkSheet() }
    }

    private func marks(_ w: WeeksView) -> some View {
        HStack(alignment: .center) {
            GeometryReader { g in
                let step = g.size.width / CGFloat(w.until - w.from + 1)
                ForEach(w.marks) { m in
                    let a = max(CGFloat(m.from - w.from), 0) * step, b = CGFloat(m.until - w.from + 1) * step
                    Text(m.label).font(.caption).fixedSize().position(x: min(max((a + b) / 2, 24), g.size.width - 24), y: g.size.height / 2)
                }
            }
            .frame(height: 24)
        }
        .overlay(alignment: .trailing) { Button("Add", systemImage: "plus") { adding = true }.labelStyle(.iconOnly).frame(width: 44, height: 44).background(Look.ground.opacity(0.9)).accessibilityLabel("Add a trip or illness") }
    }
}

/// A trip, an illness, a new job: a stretch of days with a name.
private struct MarkSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var kind = "travel"
    @State private var from = Date.now
    @State private var until = Date.now
    @State private var note = ""
    var body: some View {
        NavigationStack {
            Form {
                Picker("Kind", selection: $kind) { ForEach(KindMenu.all, id: \.id) { Label($0.name, systemImage: $0.symbol).tag($0.id) } }
                DatePicker("From", selection: $from, in: ...Date.now, displayedComponents: .date)
                DatePicker("Until", selection: $until, in: from..., displayedComponents: .date)
                TextField("Name", text: $note)
            }
            .navigationTitle("Days").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Add") { let k = kind, a = from.epochDay, b = max(until.epochDay, a), n = note; Task { await model.tell("Added") { $0.span(kind: k, from: a, until: b, note: n) }; dismiss() } } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// A year by month, and the week inside it. Keeping one weekday shows whether Mondays drift.
private struct Year: View {
    @SceneStorage("year.key") private var key = ""
    @State private var weekday = 0
    @State private var keys: [Name] = []
    @Environment(AppModel.self) private var model
    private struct Ask: Hashable { var key: String, weekday: Int }

    var body: some View {
        let key = keys.contains { $0.key == self.key } ? self.key : keys.first?.key ?? "steps", weekday = self.weekday
        VStack(alignment: .leading, spacing: 24) {
            Words(words: keys, chosen: key) { self.key = $0 }
            Asking(Ask(key: key, weekday: weekday), { $0.year(key: key, weekday: Int32(weekday)) }) { (y: YearView) in
                VStack(alignment: .leading, spacing: 30) {
                    ColumnsView(columns: y.months, lo: y.lo, hi: y.hi, height: 210, title: y.aloud)
                    Picker("Weekday", selection: $weekday) {
                        Text("All").tag(0)
                        ForEach(1..<8) { d in Text(Calendar.current.veryShortStandaloneWeekdaySymbols[d % 7]).accessibilityLabel(Calendar.current.weekdaySymbols[d % 7]).tag(d) }
                    }.pickerStyle(.segmented)
                    Section2(title: "Week") { ColumnsView(columns: y.week, lo: y.lo, hi: y.hi, title: "\(y.label) by weekday") }
                }
            }
        }
        .task(id: model.turn) { keys = await model.ask { $0.mainKeys() } ?? [] }
    }
}
