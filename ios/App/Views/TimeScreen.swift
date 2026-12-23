import SwiftUI

/// A day as lines: who was recording, who counted, and what the phone was doing.
struct TimeScreen: View {
    @Environment(AppModel.self) private var model
    @State private var day = Calendar.current.startOfDay(for: .now)
    @State private var key = "steps"
    @State private var picture: LanesPicture?
    @State private var touched: Lane.Piece?
    @State private var choosingDay = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Look.gap) {
                measures
                if let p = picture, !(p.devices.isEmpty && p.phone.isEmpty) {
                    if let s = p.settled { settled(p, s) }
                    lanes("Recording", p.devices, p)
                    if !p.parts.isEmpty { parts(p) }
                    if !p.phone.isEmpty { lanes("Phone", p.phone, p) }
                } else if picture != nil {
                    Empty(symbol: "timeline.selection", title: "Nothing recorded")
                }
            }
            .padding(.horizontal, Look.edge)
            .padding(.vertical, 12)
        }
        .background(Look.ground)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) { Button("Day before", systemImage: "chevron.left") { move(-1) } }
            ToolbarItem(placement: .principal) {
                Button { choosingDay = true } label: { Text(title).font(.headline).foregroundStyle(Look.ink) }
                    .accessibilityHint("Choose a day").accessibilityIdentifier("day")
            }
            ToolbarItem(placement: .topBarTrailing) { Button("Day after", systemImage: "chevron.right") { move(1) }.disabled(Calendar.current.isDateInToday(day)) }
        }
        .sheet(isPresented: $choosingDay) {
            DatePicker("Day", selection: $day, in: ...Date.now, displayedComponents: .date).datePickerStyle(.graphical).labelsHidden().padding().tint(Look.violet)
                .presentationDetents([.medium])
        }
        .sheet(item: $touched) { StretchSheet(piece: $0, key: key, day: day) }
        .onChange(of: day) { choosingDay = false }
        .task(id: Ask(day: day, key: key, turn: model.turn)) {
            picture = await model.lanes(day: day, key: key)
        }
    }

    private struct Ask: Hashable { var day: Date, key: String, turn: Int }

    private var title: String {
        let c = Calendar.current
        if c.isDateInToday(day) { return "Today" }
        if c.isDateInYesterday(day) { return "Yesterday" }
        return day.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
    }

    private func move(_ n: Int) { if let d = Calendar.current.date(byAdding: .day, value: n, to: day), d <= .now { day = d } }

    private var measures: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 22) {
                ForEach(model.settledKeys, id: \.self) { k in
                    Button { key = k } label: {
                        Text(model.label(k)).foregroundStyle(k == key ? Look.ink : Look.mid).fontWeight(k == key ? .semibold : .regular)
                            .padding(.vertical, 11)
                            .overlay(alignment: .bottom) { Capsule().fill(Look.violet).frame(height: 2.5).opacity(k == key ? 1 : 0) }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(k == key ? .isSelected : [])
                }
            }
        }
        .scrollIndicators(.hidden)
    }

    private func settled(_ p: LanesPicture, _ lane: Lane) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(p.total).font(.system(.largeTitle, design: .rounded, weight: .medium)).monospacedDigit()
                .accessibilityLabel("\(model.label(key)), \(p.total)")
            HoursView(hours: p.hours, now: p.now.map { Int($0) })
            LaneLine(lane: lane, day: p.hoursInDay, now: p.now, lit: true) { touched = $0 }
            HourAxis()
        }
    }

    private func lanes(_ name: String, _ list: [Lane], _ p: LanesPicture) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Label2(name)
            ForEach(list) { lane in
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 8) {
                        if let t = lane.pieces.first?.texture, name == "Recording" { Swatch(texture: t) }
                        Text(lane.name).font(.subheadline)
                        if lane.roughly { Text("±").font(.caption).foregroundStyle(Look.mid).accessibilityLabel("Times are approximate") }
                    }
                    LaneLine(lane: lane, day: p.hoursInDay, now: p.now, lit: false, tapped: nil)
                }
            }
        }
    }

    private func parts(_ p: LanesPicture) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Label2("Counted")
            ForEach(p.parts) { part in
                HStack(spacing: 10) {
                    Swatch(texture: part.texture).opacity(part.used ? 1 : 0.35)
                    Text(part.name).font(.subheadline)
                    Spacer()
                    Text(part.value).font(.subheadline).monospacedDigit().strikethrough(!part.used)
                }
                .foregroundStyle(part.used ? Look.ink : Look.mid)
                .accessibilityElement(children: .combine)
                .accessibilityValue(part.used ? part.value : "\(part.value), not counted")
            }
            NavigationLink(value: Route.rules(key)) { Text("Change who leads") }.font(.subheadline)
        }
    }
}

struct LaneLine: View {
    let lane: Lane
    let day: Double
    var now: Double?
    var lit: Bool
    var tapped: ((Lane.Piece) -> Void)?

    var body: some View {
        GeometryReader { g in
            Canvas { c, size in
                let mid = size.height / 2
                var base = Path(); base.move(to: CGPoint(x: 0, y: mid)); base.addLine(to: CGPoint(x: size.width, y: mid))
                c.stroke(base, with: .color(Look.faint), lineWidth: 1)
                for p in lane.pieces {
                    let x = CGFloat(p.from / day) * size.width, w = max(CGFloat((p.until - p.from) / day) * size.width, 2.5)
                    c.texture(p.texture, in: Path(roundedRect: CGRect(x: x, y: 2, width: w, height: size.height - 4), cornerRadius: min(4, w / 2)), color: lit ? Look.radium : Look.ink, strength: lit ? 1 : 0.7)
                }
                if let now {
                    var n = Path(); let x = CGFloat(now / day) * size.width
                    n.move(to: CGPoint(x: x, y: 0)); n.addLine(to: CGPoint(x: x, y: size.height)); c.stroke(n, with: .color(Look.mid), lineWidth: 1)
                }
            }
            .contentShape(Rectangle())
            .onTapGesture { at in
                guard let tapped else { return }
                let h = Double(at.x / g.size.width) * day
                // The nearest stretch within a finger's width, so a two-minute walk can still be touched.
                let near = lane.pieces.min { distance($0, h) < distance($1, h) }
                if let near, distance(near, h) < Double(22 / g.size.width) * day { tapped(near) }
            }
        }
        .frame(height: lit ? 26 : 18)
        .padding(.vertical, tapped == nil ? 0 : 9)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(lane.name)
        .accessibilityValue(lane.pieces.isEmpty ? "None" : lane.pieces.prefix(12).map { "\(clock($0.from)) to \(clock($0.until))\($0.device.map { ", \($0)" } ?? "")" }.joined(separator: "; "))
        .accessibilityActions {
            if let tapped { ForEach(lane.pieces.prefix(12)) { p in Button("\(clock(p.from)), \(p.device ?? "")") { tapped(p) } } }
        }
    }

    private func distance(_ p: Lane.Piece, _ h: Double) -> Double { h < p.from ? p.from - h : h > p.until ? h - p.until : 0 }
}

func clock(_ h: Double) -> String {
    let m = Int((h * 60).rounded())
    return String(format: "%d:%02d", m / 60, m % 60)
}

/// One stretch: who counted it, why, and a way to say otherwise.
struct StretchSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let piece: Lane.Piece
    let key: String
    let day: Date
    @State private var devices: [DeviceShare] = []

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LabeledContent(piece.device ?? "Unknown", value: piece.why ?? "")
                }
                Section("Use instead") {
                    ForEach(devices.filter { $0.name != piece.device }) { d in
                        Button { Task { await model.trust(d.id, from: piece.at, until: piece.end, key: key); dismiss() } } label: {
                            HStack { Swatch(texture: d.texture); Text(d.name).foregroundStyle(Look.ink) }
                        }
                    }
                }
            }
            .navigationTitle("\(clock(piece.from)) to \(clock(piece.until))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
        .task { devices = await model.recorders(key: key, from: piece.at, until: piece.end) }
    }
}
