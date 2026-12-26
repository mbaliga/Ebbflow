import SwiftUI

/// Today among days like it: one line that answers, then a strip for each measure.
struct TodayScreen: View {
    @Environment(AppModel.self) private var model
    @State private var like = -1
    @State private var all = false

    var body: some View {
        let like = self.like
        ScrollView {
            if model.ready && model.empty && !model.sample && !model.syncing {
                Empty(symbol: "circle.dotted.circle", button: model.healthAsked ? "Open Health" : "Connect Health", note: model.healthAsked ? "Nothing yet. In Health: Profile, Apps, Ebbflow." : nil) { Task { if model.healthAsked { await UIApplication.shared.open(URL(string: "x-apple-health://")!) } else { await model.connectHealth() } } }
                NavigationLink("Restore a backup", value: Route.move).frame(minHeight: 44).padding(.top, -60)
            } else {
                Asking(like, { $0.today(day: 0, like: Int32(like)) }) { (t: TodayView) in
                    VStack(alignment: .leading, spacing: 30) {
                        head(t)
                        if model.syncing && (model.empty || t.rows.prefix(t.first).contains { $0.value == nil }) { HStack(spacing: 10) { ProgressView(); Text("Reading").foregroundStyle(Look.mid) }.accessibilityElement(children: .combine) }
                        ForEach(all ? t.rows : Array(t.rows.prefix(t.first))) { row in
                            NavigationLink(value: Route.measure(row.key, t.day)) { MeasureLine(row: row) }.buttonStyle(.plain)
                        }
                        if !model.healthAsked && !model.healthStopped && !model.sample && HealthReader.available { Button { Task { await model.connectHealth() } } label: { Label("Connect Health", systemImage: "heart.text.square").frame(minHeight: 44) } }
                        if model.backup.on, let p = model.backup.problem, !model.sample { NavigationLink(value: Route.backup) { Label("No backup: \(p)", systemImage: "exclamationmark.triangle").font(.subheadline).foregroundStyle(Look.warn).frame(minHeight: 44) } }
                        if t.rows.count > t.first { Button(all ? "Fewer" : "More") { all.toggle() }.frame(maxWidth: .infinity, minHeight: 44) }
                    }
                    .padding(.horizontal, Look.edge).padding(.bottom, 40)
                    .toolbar { ToolbarItem(placement: .topBarLeading) { KindMenu(day: t.day, on: t.kinds) } }
                }
            }
        }
        .background(Look.ground)
        .refreshable { await model.sync() }
        .navigationTitle("Today")
    }

    private func head(_ t: TodayView) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(t.headline).font(.title2).fontWeight(.medium).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("headline")
            Menu {
                Picker("Compare with", selection: Binding(get: { t.chosen }, set: { like = $0 })) {
                    ForEach(Array(t.choices.enumerated()), id: \.offset) { i, c in Text("\(c.label), \(c.days)").tag(i) }
                }
            } label: {
                HStack(spacing: 5) {
                    Text([t.choices[t.chosen].label, t.upToHour.map { "to " + Clock.text($0 * 60) }].compactMap { $0 }.joined(separator: ", "))
                    Image(systemName: "chevron.up.chevron.down").font(.caption2)
                }
                .multilineTextAlignment(.leading)
                .font(.subheadline).foregroundStyle(Look.mid).frame(minHeight: 44).contentShape(Rectangle())
            }
            .accessibilityLabel("Compared with \(t.choices[t.chosen].label)").accessibilityIdentifier("like")
        }
    }
}

struct MeasureLine: View {
    let row: MeasureRow
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 2) { words } } else { HStack(alignment: .firstTextBaseline, spacing: 10) { words } }
            StripView(strip: row.strip)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore).accessibilityLabel(row.aloud).accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("row.\(row.key)")
    }

    @ViewBuilder private var words: some View {
        Text(row.label)
        if !type.isAccessibilitySize { Spacer(minLength: 12) }
        if let t = row.tag { Text(t).font(.subheadline).foregroundStyle(Look.mid) }
        Text(row.text).font(.title3).fontWeight(.medium).monospacedDigit()
    }
}

/// What kind of day it is: an ill day is never held against an ordinary one.
struct KindMenu: View {
    @Environment(AppModel.self) private var model
    let day: Int64, on: [KindOfDay]
    static let all: [(id: String, name: String, symbol: String)] = [("training", "Training", "figure.run"), ("travel", "Travel", "airplane"), ("ill", "Illness", "bandage"), ("off", "Day off", "leaf"), ("exam", "Exam", "pencil"), ("job", "New job", "briefcase"), ("other", "Other", "ellipsis")]

    var body: some View {
        let first = Self.all.first { k in on.contains { $0.id == k.id } }
        Menu {
            ForEach(Self.all, id: \.id) { k in
                Toggle(isOn: Binding(get: { on.contains { $0.id == k.id } }, set: { _ in let day = self.day; Task { await model.tell(k.name) { $0.mark(day: day, kind: k.id) } } })) { Label(k.name, systemImage: k.symbol) }
            }
        } label: { Label(first.map { "Kind of day, \($0.name)" } ?? "Kind of day", systemImage: first?.symbol ?? "tag") }
    }
}

/// One measure on its own.
struct MeasureScreen: View {
    @Environment(AppModel.self) private var model
    let key: String, day: Int64
    @State private var naming = false
    @State private var name = ""
    @State private var links: [LinkView] = []

    var body: some View {
        let key = self.key, day = self.day; let _ = links
        ScrollView {
            Asking(key, { $0.measure(key: key, day: day, like: -1) }) { (m: MeasureView) in
                VStack(alignment: .leading, spacing: 34) {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .firstTextBaseline) {
                            Text(m.row.text).font(.system(.largeTitle, design: .rounded, weight: .medium)).monospacedDigit()
                            Spacer()
                            if let t = m.row.tag { Text(t).foregroundStyle(Look.mid) }
                        }
                        StripView(strip: m.row.strip)
                        HStack { Text(m.like); Spacer(); if let u = m.usual { Text("Usual \(u)") } }.font(.subheadline).foregroundStyle(Look.mid)
                    }
                    .accessibilityElement(children: .ignore).accessibilityLabel(m.row.aloud)
                    if (m.hours + m.usualHours).contains(where: { ($0 ?? 0) > 0 }) { Section2(title: "Hours") { VStack(spacing: 4) { HoursView(hours: m.hours, usual: m.usualHours); HourAxis() } } }
                    if m.year.week.contains(where: { $0.dots.count > 1 }) { Section2(title: "Week") { ColumnsView(columns: m.year.week, lo: m.year.lo, hi: m.year.hi, title: "\(m.row.label) by weekday: \(m.year.weekAloud)") } }
                    if m.year.months.count > 1 { Section2(title: "Year") { ColumnsView(columns: m.year.months, lo: m.year.lo, hi: m.year.hi, title: m.year.aloud) } }
                    if !m.changes.isEmpty { Section2(title: "Changes") { ForEach(m.changes) { ChangeLine(change: $0) } } }
                    if !links.isEmpty { Section2(title: "Links") { ForEach(links) { l in NavigationLink(value: Route.link(l.id)) { LinkLine(link: l) }.buttonStyle(.plain) } } }
                }
                .padding(.horizontal, Look.edge).padding(.vertical, 12).padding(.bottom, 28)
                .navigationTitle(m.row.label)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu("More", systemImage: "ellipsis.circle") {
                            Button("Rename", systemImage: "pencil") { name = m.row.label; naming = true }
                            NavigationLink(value: Route.rule(key)) { Label("Devices", systemImage: "applewatch") }
                            Button("Hide", systemImage: "eye.slash") { Task { await model.tell("Hidden") { $0.hide(key: key, on: true) } } }
                        }
                    }
                }
            }
        }
        .background(Look.ground).navigationBarTitleDisplayMode(.inline)
        .task(id: model.turn) { let all: [LinkView] = await model.ask { $0.links() } ?? []; links = all.filter { $0.a == key || $0.b == key } }
        .alert("Name", isPresented: $naming) {
            TextField("Name", text: $name)
            Button("Save") { let n = name; Task { await model.tell("Renamed") { $0.rename(id: key, name: n) } } }
            Button("Cancel", role: .cancel) {}
        }
    }
}

struct ChangeLine: View {
    @Environment(AppModel.self) private var model
    let change: ChangeMark
    var showsName = false
    var body: some View {
        let c = change
        HStack(spacing: 12) {
            Image(systemName: c.up ? "arrow.up.right" : "arrow.down.right").font(.footnote).foregroundStyle(Look.mid).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                if showsName { Text(c.label) }
                Text(c.text.arrows).font(showsName ? .subheadline : .body).foregroundStyle(showsName ? Look.mid : Look.ink)
                Text(c.dates).font(.footnote).foregroundStyle(Look.mid)
            }
            Spacer()
            Menu {
                ForEach(KindMenu.all, id: \.id) { k in Button(k.name, systemImage: k.symbol) { Task { await model.tell(k.name) { if let m = c.mark { $0.remark(mark: m, kind: k.id) } else { $0.span(kind: k.id, from: c.from, until: c.until, note: "") } } } } }
                if let m = c.mark { Divider(); Button("Remove", systemImage: "xmark", role: .destructive) { Task { await model.tell("Removed") { $0.remark(mark: m, kind: nil) } } } }
            } label: { Group { if let r = c.reason { Label(r, systemImage: KindMenu.all.first { $0.name == r }?.symbol ?? "tag") } else { Text("Why?") } }.font(.subheadline).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle()) }
        }
        .accessibilityElement(children: .contain)
    }
}
