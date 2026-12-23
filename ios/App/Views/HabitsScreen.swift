import SwiftUI

/// This week, a tap to log, and the tests.
struct HabitsScreen: View {
    @Environment(AppModel.self) private var model
    @State private var editing: HabitRow?
    @State private var adding = false
    @State private var testing = false

    var body: some View {
        ScrollView {
            Asking(0, { $0.habits() }) { (h: HabitsView) in
                VStack(alignment: .leading, spacing: 34) {
                    if h.rows.isEmpty && h.found.isEmpty && h.tests.isEmpty { Empty(symbol: "repeat", button: "Add a habit") { adding = true } } else {
                        VStack(alignment: .leading, spacing: 24) {
                            if !h.rows.isEmpty { DayNames(today: h.today) }
                            ForEach(h.rows) { r in HabitLine(row: r, week: h.week, today: h.today) { editing = r } }
                        }
                        if !h.found.isEmpty { Section2(title: "Found") { VStack(alignment: .leading, spacing: 20) { ForEach(h.found) { FoundLine(found: $0) } } } }
                        Section2(title: "Tests") {
                            VStack(alignment: .leading, spacing: 30) {
                                ForEach(h.tests) { TestCard(test: $0) }
                                Button("New test") { testing = true }.frame(minHeight: 44)
                            }
                        }
                        Section2(title: "Evening") { EveningLine(checkin: h.checkin) }
                    }
                }
                .padding(.horizontal, Look.edge).padding(.vertical, 12).padding(.bottom, 24)
                .sheet(isPresented: $adding) { AddSheet(ideas: h.ideas) }
            }
        }
        .background(Look.ground).navigationTitle("Habits")
        .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Add", systemImage: "plus") { adding = true } } }
        .sheet(item: $editing) { HabitSheet(habit: $0) }
        .sheet(isPresented: $testing) { NavigationStack { NewTestScreen(from: "", result: "", lag: 1, idea: nil).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { testing = false } } } } }
    }
}

private struct DayNames: View {
    let today: Int
    var body: some View {
        HStack(spacing: 0) { ForEach(0..<7) { i in Text(Calendar.current.veryShortStandaloneWeekdaySymbols[(i + 1) % 7]).font(.caption).foregroundStyle(i == today ? Look.ink : Look.mid).fontWeight(i == today ? .semibold : .regular).frame(maxWidth: .infinity) } }
            .accessibilityHidden(true)
    }
}

/// A habit's week. A tap on a day that has been logs it, or takes it back.
struct HabitLine: View {
    @Environment(AppModel.self) private var model
    let row: HabitRow, week: Int64, today: Int
    let edit: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Button(action: edit) {
                HStack(alignment: .firstTextBaseline) { Text(row.label); Spacer(); Text(row.text).fontWeight(.medium).monospacedDigit() }.frame(minHeight: 36).contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityLabel(row.aloud).accessibilityHint("Edit").accessibilityIdentifier("habit.\(row.key)")
            HStack(spacing: 0) { ForEach(0..<7) { cell($0) } }
        }
    }

    @ViewBuilder private func cell(_ i: Int) -> some View {
        let state = row.week[i], mark = DayMark(state: state, today: i == today).frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
        let name = Calendar.current.weekdaySymbols[(i + 1) % 7], spoken = "\(name), \(row.texts[i] ?? ["DONE": "done", "MISSED": "not done", "UNKNOWN": "nothing yet", "AHEAD": "ahead"][state.rawValue]!)"
        if row.how == .automatic || state == .ahead { mark.accessibilityElement().accessibilityLabel(spoken) }
        else if row.how == .scale {
            Menu { ForEach(Array(row.scale.enumerated()), id: \.offset) { n, w in Button(w) { log(i, Double(n + row.lowest), w) } } } label: { mark }.accessibilityLabel(spoken)
        } else {
            Button { if row.how == .done && state == .done { clear(i) } else { log(i, row.how == .amount ? row.step : 1, row.label) } } label: { mark }
                .buttonStyle(.plain).accessibilityLabel(spoken).accessibilityIdentifier("log.\(row.key).\(i)")
                .contextMenu { if state == .done { Button("Clear", systemImage: "xmark") { clear(i) } } }
                .sensoryFeedback(.success, trigger: row.texts[i])
        }
    }

    private func log(_ i: Int, _ v: Double, _ what: String) {
        let key = row.key, at = i == today ? Date.now : (week + Int64(i)).date.addingTimeInterval(12 * 3600)
        Task { await model.tell(what) { $0.log(key: key, value: v, at: at.ms) } }
    }
    private func clear(_ i: Int) { let id = row.id, day = week + Int64(i); Task { await model.tell("Cleared") { $0.unlog(id: id, day: day) } } }
}

/// Filled: it happened. Ring: it did not. Small dot: nobody knows. Nothing: still to come.
struct DayMark: View {
    let state: DayCell, today: Bool
    var body: some View {
        ZStack {
            switch state {
            case .done: Circle().fill(today ? Look.radium : Look.ink).overlay(Circle().stroke(Look.ink.opacity(0.6), lineWidth: today ? 1 : 0)).frame(width: 22, height: 22)
            case .missed: Circle().stroke(Look.mid, lineWidth: 1.4).frame(width: 21, height: 21)
            case .unknown: if today { Circle().stroke(Look.violet, style: StrokeStyle(lineWidth: 1.6, dash: [3, 3])).frame(width: 21, height: 21) } else { Circle().fill(Look.mid).frame(width: 5, height: 5) }
            case .ahead: Color.clear.frame(width: 21, height: 21)
            }
        }
    }
}

private struct FoundLine: View {
    @Environment(AppModel.self) private var model
    let found: FoundHabit
    var body: some View {
        let id = found.id
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) { Text(found.label); Spacer(); Text("\(found.seen) of \(found.of)").foregroundStyle(Look.mid).monospacedDigit() }.accessibilityElement(children: .combine)
            HStack(spacing: 12) {
                Button("Keep") { Task { await model.tell("Kept") { $0.keepFound(id: id) } } }.buttonStyle(.borderedProminent).tint(Look.violet)
                Button("Not a habit") { Task { await model.tell("Dropped") { $0.notHabit(id: id) } } }.buttonStyle(.bordered).tint(Look.ink)
            }
        }
    }
}

private struct EveningLine: View {
    @Environment(AppModel.self) private var model
    let checkin: Checkin
    var body: some View {
        let at = Binding<Date>(get: { Calendar.current.date(bySettingHour: checkin.at / 60, minute: checkin.at % 60, second: 0, of: .now)! }, set: { d in set(checkin.on, Calendar.current.component(.hour, from: d) * 60 + Calendar.current.component(.minute, from: d)) })
        HStack {
            Toggle(isOn: Binding(get: { checkin.on }, set: { on in Task { if !on || model.sample { set(on, checkin.at) } else if await Reminders.allowed() { set(on, checkin.at) } } })) { Text("Check-in") }.tint(Look.violet)
            if checkin.on { DatePicker("Time", selection: at, displayedComponents: .hourAndMinute).labelsHidden() }
        }
    }
    private func set(_ on: Bool, _ at: Int) { Task { await model.tell { $0.checkin(on: on, at: Int32(at)) } } }
}

private struct AddSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let ideas: [HabitIdea]
    @State private var name = ""
    var body: some View {
        NavigationStack {
            List {
                HStack {
                    TextField("Your own", text: $name).submitLabel(.done).onSubmit(add)
                    Button("Add", action: add).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                ForEach(ideas) { i in
                    Button { let k = i.key; Task { await model.tell(i.label) { $0.keepIdea(key: k) }; dismiss() } } label: { Label(i.label, systemImage: Glance.symbol(i.key)).foregroundStyle(Look.ink) }
                }
            }
            .navigationTitle("Add").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
    private func add() { let n = name.trimmingCharacters(in: .whitespaces); guard !n.isEmpty else { return }; Task { await model.tell(n) { $0.addHabit(label: n) }; dismiss() } }
}

private struct HabitSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let habit: HabitRow
    @State private var name = ""
    @State private var goal = 0
    @State private var step = 1.0
    @State private var timed = false
    @State private var at = Date.now
    @State private var remind = false

    var body: some View {
        NavigationStack {
            Form {
                Section { Steady(weeks: habit.weeks).listRowBackground(Color.clear) }
                TextField("Name", text: $name)
                Stepper(value: $goal, in: 0...7) { LabeledContent("Days a week", value: goal == 0 ? "–" : "\(goal)") }
                if habit.how == .amount { LabeledContent("One tap") { TextField("Amount", value: $step, format: .number).keyboardType(.decimalPad).multilineTextAlignment(.trailing) } }
                Toggle("Time", isOn: $timed.animation()).tint(Look.violet)
                if timed {
                    DatePicker("At", selection: $at, displayedComponents: .hourAndMinute)
                    Toggle("Remind", isOn: $remind).tint(Look.violet)
                }
                Button("Stop following", role: .destructive) { let id = habit.id; Task { await model.tell("Stopped") { $0.endHabit(id: id) }; dismiss() } }
            }
            .navigationTitle(habit.label).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Save", action: save) }
            }
        }
        .presentationDetents([.medium, .large])
        .onAppear {
            name = habit.label; goal = habit.goal ?? 0; step = habit.step; timed = habit.at != nil
            at = Calendar.current.date(bySettingHour: (habit.at ?? 1140) / 60, minute: (habit.at ?? 1140) % 60, second: 0, of: .now)!
        }
    }

    private func save() {
        let id = habit.id, n = name, g = Int32(goal), s = step, m = timed ? Int32(Calendar.current.component(.hour, from: at) * 60 + Calendar.current.component(.minute, from: at)) : -1, ask = timed && remind
        Task {
            let r = ask ? await Reminders.allowed() : false
            await model.tell("Saved") { $0.editHabit(id: id, label: n, goal: g, at: m, remind: r, step: s) }; dismiss()
        }
    }
}

/// How steady it has been: days a week, twelve weeks back.
private struct Steady: View {
    let weeks: [Int]
    var body: some View {
        HStack(alignment: .bottom, spacing: 5) {
            ForEach(Array(weeks.enumerated()), id: \.offset) { _, n in RoundedRectangle(cornerRadius: 2).fill(n > 0 ? Look.ink.opacity(0.7) : Look.faint).frame(height: 3 + CGFloat(n) * 6).frame(maxWidth: .infinity) }
        }
        .frame(height: 46, alignment: .bottom)
        .accessibilityElement().accessibilityLabel("Days a week, last 12 weeks").accessibilityValue(weeks.map(String.init).joined(separator: ", "))
    }
}
