import SwiftUI

struct HabitsScreen: View {
    @Environment(AppModel.self) private var model
    @State private var editing: HabitPicture?
    @State private var logging = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 34) {
                let kept = model.habits.filter { !$0.found }, found = model.habits.filter(\.found)
                if kept.isEmpty && found.isEmpty && model.ready { Empty(symbol: "repeat", title: "No habits yet", action: ("Add one", { logging = true })) }
                ForEach(kept) { h in
                    Button { editing = h } label: { HabitLine(habit: h) }.buttonStyle(.plain)
                }
                if !found.isEmpty {
                    Label2("Found")
                    ForEach(found) { h in
                        VStack(alignment: .leading, spacing: 10) {
                            HabitLine(habit: h)
                            HStack(spacing: 12) {
                                Button("Keep") { Task { await model.keep(h) } }.buttonStyle(.borderedProminent).tint(Look.violet)
                                Button("Not a habit") { Task { await model.dismiss(h) } }.buttonStyle(.bordered).tint(Look.ink)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, Look.edge).padding(.vertical, 12)
        }
        .background(Look.ground)
        .navigationTitle("Habits")
        .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Log", systemImage: "plus") { logging = true } } }
        .sheet(isPresented: $logging) { LogSheet() }
        .sheet(item: $editing) { HabitSheet(habit: $0) }
    }
}

struct HabitLine: View {
    let habit: HabitPicture
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                FamilyMark(family: habit.family)
                Text(habit.name)
                Spacer(minLength: 8)
                if let w = habit.when { Text(w).font(.subheadline).foregroundStyle(Look.mid) }
                Text(habit.rate).monospacedDigit().fontWeight(.medium)
            }
            Canvas { c, size in
                let n = habit.days.count; guard n > 0 else { return }
                let w = size.width / CGFloat(n), top = habit.days.compactMap { $0 }.max() ?? 0
                for (i, d) in habit.days.enumerated() {
                    let x = CGFloat(i) * w + w / 2, r = min(w / 2 - 1, 5)
                    let at = CGPoint(x: x, y: size.height / 2)
                    guard let d else { continue } // unknown stays empty
                    let dot = Path(ellipseIn: CGRect(x: at.x - r, y: at.y - r, width: 2 * r, height: 2 * r))
                    if d > 0 { c.fill(dot, with: .color(Look.ink.opacity(0.45 + 0.5 * (top > 0 ? d / top : 1)))) } else { c.stroke(dot, with: .color(Look.faint), lineWidth: 1) }
                    if i == n - 1 && d > 0 { c.lit(at, r: r) }
                }
            }
            .frame(height: 22)
        }
        .frame(minHeight: 44).contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(habit.name)
        .accessibilityValue([habit.rate, habit.when, habit.aim.map { "Aim \($0) a week" }].compactMap { $0 }.joined(separator: ", "))
        .accessibilityIdentifier("habit.\(habit.key)")
    }
}

struct HabitSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let habit: HabitPicture
    @State private var name = ""
    @State private var aim = 0
    @State private var removing = false

    var body: some View {
        NavigationStack {
            Form {
                TextField("Name", text: $name)
                Stepper(value: $aim, in: 0...7) { LabeledContent("Aim", value: aim == 0 ? "None" : "\(aim) a week") }
                Button("Remove", role: .destructive) { removing = true }
            }
            .navigationTitle(habit.name).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { Task { await model.change(habit, name: name, aim: aim == 0 ? nil : aim); dismiss() } }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .confirmationDialog("Remove \(habit.name)?", isPresented: $removing, titleVisibility: .visible) {
                Button("Remove", role: .destructive) { Task { await model.dismiss(habit); dismiss() } }
            } message: { Text("Its days stay in your record.") }
        }
        .presentationDetents([.medium])
        .onAppear { name = habit.name; aim = habit.aim ?? 0 }
    }
}

/// One tap logs it. The last tap can be taken back.
struct LogSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var last: Logged?
    @State private var naming = false
    @State private var name = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    ForEach(model.scales) { s in ScaleRow(scale: s) { v in log(s.key, v) } }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 12)], spacing: 18) {
                        ForEach(model.quick) { q in
                            Button { log(q.key, q.step) } label: {
                                VStack(spacing: 6) {
                                    Image(systemName: q.symbol).font(.title2).frame(height: 30)
                                    Text(q.label).font(.subheadline).lineLimit(2).multilineTextAlignment(.center)
                                    Text(q.today > 0 ? "\(q.today.formatted(.number.precision(.fractionLength(0...1)))) \(q.unit)" : " ").font(.caption).foregroundStyle(Look.mid).monospacedDigit()
                                }
                                .frame(maxWidth: .infinity, minHeight: 88).contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
                            .accessibilityIdentifier("log.\(q.key)")
                        }
                        Button { naming = true } label: {
                            VStack(spacing: 6) { Image(systemName: "plus").font(.title2).frame(height: 30); Text("New").font(.subheadline); Text(" ").font(.caption) }
                                .frame(maxWidth: .infinity, minHeight: 88).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain).foregroundStyle(Look.violet)
                    }
                }
                .padding(Look.edge)
            }
            .background(Look.ground)
            .navigationTitle("Log").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Undo") { if let l = last { last = nil; Task { await model.unlog(l) } } }.disabled(last == nil) }
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .alert("New habit", isPresented: $naming) {
                TextField("Reading", text: $name)
                Button("Add") { let n = name; name = ""; Task { await model.addHabit(n) } }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                Button("Cancel", role: .cancel) { name = "" }
            }
        }
        .presentationDetents([.medium, .large])
        .sensoryFeedback(.success, trigger: last)
    }

    private func log(_ key: String, _ value: Double) {
        let l = Logged(key: key, value: value, at: .now)
        last = l
        Task { await model.log(l) }
    }
}

struct Scale: Identifiable, Equatable { var key: String, label: String, today: Double?; var id: String { key } }

/// One to five, as growing cells.
struct ScaleRow: View {
    let scale: Scale
    let pick: (Double) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(scale.label).font(.subheadline)
            HStack(spacing: 0) {
                ForEach(1..<6) { i in
                    let on = scale.today.map { Int($0.rounded()) == i } ?? false
                    Button { pick(Double(i)) } label: {
                        Circle().fill(on ? Look.radium : Look.ink.opacity(0.18)).overlay(Circle().stroke(Look.ink.opacity(on ? 0.7 : 0.35), lineWidth: on ? 1.5 : 1))
                            .frame(width: 10 + CGFloat(i) * 5, height: 10 + CGFloat(i) * 5)
                            .frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(scale.label), \(i) of 5").accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
    }
}
