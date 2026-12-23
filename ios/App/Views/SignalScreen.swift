import SwiftUI

struct SignalScreen: View {
    @Environment(AppModel.self) private var model
    let key: String
    @State private var p: SignalPicture?

    var body: some View {
        ScrollView {
            if let p {
                VStack(alignment: .leading, spacing: 34) {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .firstTextBaseline) {
                            Text(p.row.value).font(.system(.largeTitle, design: .rounded, weight: .medium)).monospacedDigit()
                            Spacer()
                            Text(p.row.reading).foregroundStyle(Look.mid)
                        }
                        StripView(strip: p.row.strip)
                        Text(p.usual).font(.subheadline).foregroundStyle(Look.mid)
                    }
                    .accessibilityElement(children: .combine)
                    if p.trail.count > 1 { block("Last 8 weeks") { TrailView(days: p.trail, band: p.band, marks: p.changes) { model.say($0, key) } } }
                    if p.weekdays.contains(where: { $0.strip.days.count > 1 }) { block("Weekdays") { ColumnsView(columns: p.weekdays, title: "\(p.row.label) by weekday") } }
                    if p.months.count > 1 { block("Months") { ColumnsView(columns: p.months, title: "\(p.row.label) by month") } }
                    if p.hours.contains(where: { ($0 ?? 0) > 0 }) { block("Usual hours") { VStack(spacing: 4) { HoursView(hours: p.hours); HourAxis() } } }
                    if !p.changes.isEmpty { block("Changes") { ForEach(p.changes) { ChangeLine(change: $0) } } }
                    if !p.links.isEmpty { block("Links") { ForEach(p.links) { l in NavigationLink(value: Route.link(l.id)) { LinkLine(link: l) }.buttonStyle(.plain) } } }
                    if !p.devices.isEmpty {
                        block("Devices") {
                            ForEach(p.devices) { d in
                                HStack(spacing: 12) { Swatch(texture: d.texture); Text(d.name); Spacer(); Text("\(d.used) of \(d.of) days").font(.subheadline).foregroundStyle(Look.mid).monospacedDigit() }
                                    .accessibilityElement(children: .combine)
                            }
                            if p.devices.count > 1 { NavigationLink(value: Route.rules(key)) { Text("Change who leads") }.font(.subheadline) }
                        }
                    }
                }
                .padding(.horizontal, Look.edge).padding(.vertical, 12).padding(.bottom, 28)
            }
        }
        .background(Look.ground)
        .navigationTitle(model.label(key)).navigationBarTitleDisplayMode(.inline)
        .task(id: model.turn) { p = await model.signal(key) }
    }

    private func block(_ title: String, @ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 12) { Label2(title); content() }
    }
}

struct ChangeLine: View {
    @Environment(AppModel.self) private var model
    let change: ChangeRow
    @State private var naming = false
    @State private var why = ""
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: change.up ? "arrow.up.right" : "arrow.down.right").font(.footnote).foregroundStyle(Look.mid).accessibilityLabel(change.up ? "Up" : "Down")
            VStack(alignment: .leading, spacing: 3) {
                Text(change.size)
                Text((change.from..<max(change.until, change.from.addingTimeInterval(1))).formatted(.interval.day().month(.abbreviated))).font(.footnote).foregroundStyle(Look.mid)
            }
            Spacer()
            Button(change.why ?? "Why?") { why = change.why ?? ""; naming = true }.font(.subheadline).frame(minHeight: 44)
        }
        .alert("What was going on?", isPresented: $naming) {
            TextField("Trip, illness, new job", text: $why)
            Button("Save") { Task { await model.explain(change, why) } }
            Button("Cancel", role: .cancel) {}
        }
    }
}
