import SwiftUI

/// One change, one result, on days picked at random before the start.
struct TestCard: View {
    @Environment(AppModel.self) private var model
    let test: TestView, asks: [TestAsk]

    var body: some View {
        let id = test.id
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text("\(test.title) → \(test.result)")
                Text([test.word, test.ready.map { "result \($0)" }, test.kept.map { $0.prefix(1).lowercased() + $0.dropFirst() }].compactMap { $0 }.joined(separator: ", ")).font(.footnote).foregroundStyle(Look.mid)
            }
            .accessibilityElement(children: .ignore).accessibilityLabel(test.aloud)
            Plan(test: test)
            // An evening is known the next morning, so yesterday is asked about until it is answered.
            ForEach(asks, id: \.day) { ask in
                let words = ask.on ? ["Did it", "Didn't"] : ["Did it anyway", "As usual"]
                VStack(alignment: .leading, spacing: 8) {
                    Label((ask.yesterday ? "Yesterday: " : "Today: ") + (ask.on ? "do it" : "as usual"), systemImage: ask.on ? "circle.fill" : "circle").font(.subheadline)
                    HStack(spacing: 12) {
                        ForEach([true, false], id: \.self) { yes in
                            Button(words[yes ? 0 : 1]) { Task { await model.tell(words[yes ? 0 : 1]) { $0.did(id: id, day: ask.day, yes: yes) } } }
                                .buttonStyle(.bordered).tint(ask.did == yes ? Look.violet : Look.ink).accessibilityAddTraits(ask.did == yes ? .isSelected : [])
                        }
                    }
                }
            }
            if let e = test.effect {
                VStack(alignment: .leading, spacing: 2) { Text(e).font(.title2).fontWeight(.medium).monospacedDigit(); if let r = test.range { Text(r).font(.subheadline).foregroundStyle(Look.mid).monospacedDigit() } }
                if let s = test.strip { ForEach([true, false], id: \.self) { on in HStack(spacing: 10) { Text(on ? "With" : "Without").font(.footnote).foregroundStyle(Look.mid).frame(width: 60, alignment: .leading); dots(on ? test.with : test.without, s) } } }
            }
            if test.verdict == .running { Button("Stop") { Task { await model.tell("Stopped") { $0.stopTest(id: id) } } }.font(.subheadline).foregroundStyle(Look.mid).frame(minHeight: 44) }
            else { Button("Remove") { Task { await model.tell("Removed") { $0.removeTest(id: id) } } }.font(.subheadline).foregroundStyle(Look.mid).frame(minHeight: 44) }
        }
    }

    private func dots(_ list: [Dot], _ s: Strip) -> some View {
        Canvas { c, size in
            func x(_ v: Double) -> CGFloat { 5 + s.x(v) * (size.width - 10) }
            for d in list { c.fill(Path(ellipseIn: CGRect(x: x(d.v) - 2.5, y: size.height / 2 - 2.5, width: 5, height: 5)), with: .color(Look.ink.opacity(0.5))) }
            guard !list.isEmpty else { return }
            let m = x(list.reduce(0) { $0 + $1.v } / Double(list.count))
            var p = Path(); p.move(to: CGPoint(x: m, y: 2)); p.addLine(to: CGPoint(x: m, y: size.height - 2)); c.stroke(p, with: .color(Look.ink), lineWidth: 2.6)
        }
        .frame(height: 24).accessibilityHidden(true)
    }

    /// A cell a day: filled with the change, open without it. The days already lived are darker.
    private struct Plan: View {
        let test: TestView
        var body: some View {
            Canvas { c, size in
                let days = Array(test.plan), per = 14, w = size.width / CGFloat(per), r = min(w / 2 - 2, 6)
                for (i, d) in days.enumerated() {
                    let at = CGPoint(x: (CGFloat(i % per) + 0.5) * w, y: (CGFloat(i / per) + 0.5) * 18), dot = Path(ellipseIn: CGRect(x: at.x - r, y: at.y - r, width: 2 * r, height: 2 * r))
                    let ink = Look.ink.opacity(i <= test.dayNumber ? 0.85 : 0.35)
                    if i == test.dayNumber && test.verdict == .running { c.lit(at, r: r) } else if d == "1" { c.fill(dot, with: .color(ink)) } else { c.stroke(dot, with: .color(ink), lineWidth: 1.2) }
                }
            }
            .frame(height: CGFloat((test.plan.count + 13) / 14) * 18).accessibilityHidden(true)
        }
    }
}

/// Everything is fixed before the first day: the change, the result, the length.
struct NewTestScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let from: String, result: String, lag: Int, idea: String?
    @State private var plan: TestPlan?
    @State private var results: [TestResult] = []
    @State private var change = ""
    @State private var cause: String?
    @State private var key = ""
    @State private var length = 1
    @State private var remind = true
    @State private var at = Calendar.current.date(bySettingHour: 9, minute: 0, second: 0, of: .now)!
    @State private var refused = false
    /// The idea that was picked, for as long as its words stand.
    @State private var picked = ""

    var body: some View {
        Form {
            if let p = plan {
                Section("Change") {
                    TextField("No phone after \(Clock.text(22 * 60))", text: $change)
                    if from.isEmpty { Menu("Ideas") { ForEach(p.ideas, id: \.self) { i in Button(i.change) { take(i) } } } }
                }
                Section {
                    Picker("Result", selection: $key) { ForEach(results) { Text($0.label).tag($0.key) } }
                    Picker("Length", selection: $length) { ForEach(p.lengths.indices, id: \.self) { Text("\(p.lengths[$0]) days").tag($0) } }
                    if let n = results.first(where: { $0.key == key })?.notice[length] { LabeledContent("Notices from", value: n) }
                    Toggle("Remind", isOn: $remind).tint(Look.violet)
                    if remind { DatePicker("At", selection: $at, displayedComponents: .hourAndMinute) }
                } footer: { Text(refused ? "Not this one. Ask a doctor first." : "Not for medicine, illness, food or sleep loss.").foregroundStyle(refused ? Look.warn : Look.mid) }
                Button("Start tomorrow", action: start).disabled(change.trimmingCharacters(in: .whitespaces).isEmpty || key.isEmpty)
            }
        }
        .navigationTitle("Test").navigationBarTitleDisplayMode(.inline)
        .task {
            plan = await model.ask { $0.plan() }
            let r = result; results = await model.ask { $0.resultsFor(key: r) } ?? []
            change = idea ?? ""; cause = from.isEmpty ? nil : from; picked = change; key = results.first?.key ?? ""
        }
        // A change in the person's own words is not the idea's any more.
        .onChange(of: change) { refused = false; if change != picked { cause = from.isEmpty ? nil : from } }
    }

    private func take(_ i: TestIdea) { picked = i.change; change = i.change; cause = i.from; results = i.results; key = i.results.first?.key ?? "" }

    private func start() {
        guard let p = plan else { return }
        let c = change, f = cause, k = key, own = results.first { $0.key == key }?.lag ?? 0, l = Int32(key == result && cause == from ? max(own, lag) : own), n = Int32(p.lengths[length]), minutes = Int32(Calendar.current.component(.hour, from: at) * 60 + Calendar.current.component(.minute, from: at)), ask = remind
        Task {
            if await model.ask({ $0.refuses(change: c) ? "true" : "false" }) ?? false { refused = true; return }
            dismiss()
            let r = ask ? await model.mayRemind() : false
            await model.tell("Starts tomorrow") { $0.startTest(change: c, from: f, result: k, lag: l, days: n, remind: r ? minutes : -1) }
        }
    }
}
