import SwiftUI

struct TestsScreen: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 34) {
                if model.trials.isEmpty { Empty(symbol: "testtube.2", title: "Pick a link to test") }
                ForEach(model.trials) { TrialLine(trial: $0) }
            }
            .padding(.horizontal, Look.edge).padding(.vertical, 12)
        }
        .background(Look.ground)
        .navigationTitle("Tests")
    }
}

struct TrialLine: View {
    @Environment(AppModel.self) private var model
    let trial: TrialPicture
    @State private var stopping = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("\(trial.change) › \(trial.outcome)").font(.title3).fontWeight(.medium)
            if case let .running(day, of) = trial.state {
                HStack { Text("Day \(day) of \(of)").foregroundStyle(Look.mid); Spacer(); if let t = trial.today { Text(t).fontWeight(.medium) } }.font(.subheadline)
                HStack(spacing: 12) {
                    Button("Did it") { Task { await model.followed(trial, true) } }.buttonStyle(.borderedProminent).tint(Look.violet)
                    Button("Didn't") { Task { await model.followed(trial, false) } }.buttonStyle(.bordered).tint(Look.ink)
                    Spacer()
                    Button("Stop", role: .destructive) { stopping = true }.buttonStyle(.borderless)
                }
            }
            if let r = trial.result { Text(r).font(.title3); if let g = trial.range { Text(g).font(.subheadline).foregroundStyle(Look.mid) } }
            TrialDays(days: trial.days)
        }
        .confirmationDialog("Stop this test?", isPresented: $stopping, titleVisibility: .visible) { Button("Stop", role: .destructive) { Task { await model.stop(trial) } } }
    }
}

/// Every day of the test in two rows: with the change, and without it.
struct TrialDays: View {
    let days: [TrialPicture.Day]
    var body: some View {
        let vals = days.compactMap(\.value), lo = vals.min() ?? 0, hi = max(vals.max() ?? 1, lo + 1e-9)
        VStack(alignment: .leading, spacing: 8) {
            ForEach([true, false], id: \.self) { on in
                let own = days.filter { $0.on == on }.compactMap(\.value)
                HStack(spacing: 10) {
                    Text(on ? "With" : "Without").font(.footnote).foregroundStyle(Look.mid).frame(width: 62, alignment: .leading)
                    Canvas { c, size in
                        func x(_ v: Double) -> CGFloat { 6 + CGFloat((v - lo) / (hi - lo)) * (size.width - 12) }
                        for v in own { c.fill(Path(ellipseIn: CGRect(x: x(v) - 3, y: size.height / 2 - 3, width: 6, height: 6)), with: .color(Look.ink.opacity(0.5))) }
                        if !own.isEmpty {
                            let m = own.reduce(0, +) / Double(own.count)
                            var p = Path(); p.move(to: CGPoint(x: x(m), y: 2)); p.addLine(to: CGPoint(x: x(m), y: size.height - 2))
                            c.stroke(p, with: .color(on ? Look.violet : Look.ink), lineWidth: 2.6)
                        }
                    }
                    .frame(height: 26)
                }
                .accessibilityElement().accessibilityLabel(on ? "With" : "Without").accessibilityValue("\(own.count) days")
            }
        }
    }
}

/// Everything is fixed before it starts: the change, the result, the length.
struct NewTestScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let link: String
    @State private var change = ""
    @State private var days = 42
    @State private var plan: TrialPlan?

    var body: some View {
        Form {
            if let p = plan {
                Section("Change") { TextField(p.hint, text: $change) }
                Section { LabeledContent("Result", value: p.outcome) }
                Section { Stepper(value: $days, in: 28...84, step: 14) { LabeledContent("Days", value: "\(days)") } } footer: { Text("Can notice \(p.smallest(days)) or more. Not for medicine or treatment.") }
                Button("Start") { Task { await model.start(link: link, change: change.isEmpty ? p.hint : change, days: days); dismiss() } }
            }
        }
        .navigationTitle("Test").navigationBarTitleDisplayMode(.inline)
        .task { plan = await model.plan(link) }
    }
}

struct TrialPlan { var hint: String; var outcome: String; var smallest: (Int) -> String }
