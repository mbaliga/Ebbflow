import SwiftUI

/// Who leads for one measure: drag to reorder, and see what it changes before keeping it.
struct RulesScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let key: String
    @State private var order: [DeviceShare] = []
    @State private var first: [String] = []
    @State private var leftOut: Set<String> = []
    @State private var overlap = "lead"
    @State private var touched = false
    @State private var effect: String?

    var body: some View {
        List {
            Section("Leads first") {
                ForEach(order) { d in
                    HStack(spacing: 12) {
                        Swatch(texture: d.texture).opacity(leftOut.contains(d.id) ? 0.3 : 1)
                        VStack(alignment: .leading) {
                            Text(d.name).strikethrough(leftOut.contains(d.id))
                            Text("\(d.kind) / \(d.used) of \(d.of) days").font(.caption).foregroundStyle(Look.mid)
                        }
                    }
                    .swipeActions {
                        Button(leftOut.contains(d.id) ? "Use" : "Leave out") { if !leftOut.insert(d.id).inserted { leftOut.remove(d.id) }; touched = true }.tint(Look.violet)
                    }
                    .accessibilityAction(named: leftOut.contains(d.id) ? "Use" : "Leave out") { if !leftOut.insert(d.id).inserted { leftOut.remove(d.id) }; touched = true }
                }
                .onMove { from, to in order.move(fromOffsets: from, toOffset: to); touched = true }
            }
            Section("When two overlap") {
                Picker("When two overlap", selection: $overlap) {
                    Text("One leads").tag("lead")
                    if model.isLevel(key) { Text("Average").tag("average") }
                    Text("Show both").tag("both")
                }
                .pickerStyle(.segmented).labelsHidden()
                .onChange(of: overlap) { _, v in if v != started { touched = true } }
            }
            if let effect { Section { Text(effect).foregroundStyle(Look.mid) } }
            if !touched && model.hasRule(key) { Button("Back to default") { Task { await model.resetRule(key); await load() } } }
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle(model.label(key)).navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Keep") { Task { await model.keepRule(draft); dismiss() } }.disabled(!touched) } }
        .task { await load() }
        .task(id: draft) { if touched { effect = await model.preview(draft) } }
    }

    @State private var started = "lead"
    private var draft: RuleDraft { RuleDraft(key: key, first: order.map(\.id), overlap: overlap, leftOut: leftOut) }

    private func load() async {
        let r = await model.rule(key)
        order = r.order; overlap = r.overlap; started = r.overlap; leftOut = r.leftOut; touched = false; effect = nil
    }
}

struct RuleDraft: Hashable { var key: String, first: [String], overlap: String, leftOut: Set<String> }
struct RuleNow { var order: [DeviceShare], overlap: String, leftOut: Set<String> }

/// The general order, the main device and what leads during a workout.
struct SourcesScreen: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        List {
            Section("Devices") {
                ForEach(model.devices) { d in
                    Button { Task { await model.setMain(d.id) } } label: {
                        HStack(spacing: 12) {
                            Swatch(texture: d.texture)
                            VStack(alignment: .leading) { Text(d.name).foregroundStyle(Look.ink); Text(d.kind).font(.caption).foregroundStyle(Look.mid) }
                            Spacer()
                            if model.mainDevice == d.id { Text("Main").font(.subheadline).foregroundStyle(Look.mid); Image(systemName: "checkmark").foregroundStyle(Look.violet) }
                        }
                    }
                    .accessibilityAddTraits(model.mainDevice == d.id ? .isSelected : [])
                    .accessibilityHint("Make it the main device")
                }
            }
            if model.devices.count > 1 {
                Section("In a workout") {
                    ForEach(model.activities, id: \.self) { a in
                        Picker(a.capitalized, selection: Binding(get: { model.leader(a) ?? "" }, set: { v in Task { await model.setLeader(a, v.isEmpty ? nil : v) } })) {
                            Text("Started on").tag("")
                            ForEach(model.devices) { Text($0.name).tag($0.id) }
                        }
                    }
                }
            }
            Section("By measure") {
                ForEach(model.settledKeys, id: \.self) { k in
                    NavigationLink(value: Route.rules(k)) { LabeledContent(model.label(k), value: model.hasRule(k) ? "Yours" : "") }
                }
            }
        }
        .navigationTitle("Devices").navigationBarTitleDisplayMode(.inline)
    }
}
