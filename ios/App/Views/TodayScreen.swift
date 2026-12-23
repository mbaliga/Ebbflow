import SwiftUI

/// Today among days like it: one line that answers, then a strip for each measure.
struct TodayScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var type
    @State private var logging = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 34) {
                if let t = model.today, !t.rows.isEmpty {
                    head(t)
                    ForEach(t.rows) { row in
                        NavigationLink(value: Route.signal(row.key)) { MeasureLine(row: row) }.buttonStyle(.plain)
                    }
                } else if model.ready {
                    Empty(symbol: "circle.dotted", title: "No days yet", action: ("Connect Health", { Task { await model.connectHealth() } }))
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(.vertical, 120)
                }
            }
            .padding(.horizontal, Look.edge)
            .padding(.bottom, 40)
        }
        .background(Look.ground)
        .refreshable { await model.sync() }
        .navigationTitle((model.today?.day ?? .now).formatted(.dateTime.weekday(.wide)))
        .toolbar {
            ToolbarItem(placement: .topBarLeading) { DayKindMenu() }
            ToolbarItem(placement: .topBarTrailing) { Button("Log", systemImage: "plus") { logging = true } }
            ToolbarItem(placement: .topBarTrailing) { NavigationLink(value: Route.settings) { Label("Settings", systemImage: "gearshape") } }
        }
        .sheet(isPresented: $logging) { LogSheet() }
    }

    private func head(_ t: TodayPicture) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(t.headline).font(.title2).fontWeight(.medium).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("headline")
            Text([t.against, t.upTo].compactMap { $0 }.joined(separator: " / ")).font(.subheadline).foregroundStyle(Look.mid)
        }
        .accessibilityElement(children: .combine)
    }
}

struct MeasureLine: View {
    let row: MeasureRow
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            let words = Group {
                Text(row.label).font(.body)
                if !type.isAccessibilitySize { Spacer(minLength: 12) }
                Text(row.reading).font(.subheadline).foregroundStyle(Look.mid)
                Text(row.value).font(.title3).fontWeight(.medium).monospacedDigit()
            }
            if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 2) { words } } else { HStack(alignment: .firstTextBaseline, spacing: 10) { words } }
            StripView(strip: row.strip)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(row.label)
        .accessibilityValue("\(row.spoken). \(row.reading)")
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("row.\(row.key)")
    }
}

/// What kind of day it is. An ordinary one is compared with the same weekday, the rest with their own kind.
struct DayKindMenu: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        Menu {
            Picker("Kind of day", selection: Binding(get: { model.dayKind }, set: { k in Task { await model.mark(day: .now, as: k) } })) {
                ForEach(DayKind.allCases) { Label($0.label, systemImage: $0.symbol).tag($0) }
            }
        } label: { Label("Kind of day, \(model.dayKind.label)", systemImage: model.dayKind.symbol) }
    }
}

enum DayKind: String, CaseIterable, Identifiable {
    case ordinary, training, travel, ill, rest
    var id: String { rawValue }
    var label: String { ["ordinary": "Ordinary", "training": "Training", "travel": "Travel", "ill": "Ill", "rest": "Rest"][rawValue]! }
    var symbol: String { ["ordinary": "calendar", "training": "figure.run", "travel": "airplane", "ill": "bandage", "rest": "leaf"][rawValue]! }
}
