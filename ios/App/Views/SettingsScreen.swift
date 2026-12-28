import SwiftUI
import UniformTypeIdentifiers

struct SettingsScreen: View {
    @Environment(AppModel.self) private var model
    @State private var deleting = false

    var body: some View {
        List {
            Section {
                if model.healthAsked { Button { UIApplication.shared.open(URL(string: "x-apple-health://")!) } label: { LabeledContent { Text(model.lastSync.map { $0.formatted(.relative(presentation: .named)) } ?? "–") } label: { Label("Health", systemImage: "heart.text.square") } }.tint(Look.ink).accessibilityHint("Opens Health") }
                else { LabeledContent { Button(model.healthStopped ? "Read again" : "Allow") { Task { await model.connectHealth() } } } label: { Label("Health", systemImage: "heart.text.square") } }
                if let d = model.healthSince { LabeledContent("Allowed from", value: d.formatted(date: .abbreviated, time: .omitted)) }
                row("Sources", "tray.and.arrow.down", .sources)
                row("Focus", "moon.circle", .focus)
                row("Devices", "applewatch", .devices)
                row("Signals", "waveform.path", .signals)
                row("Sensitive", "lock", .sensitive)
                row("Your normal", "chart.bar.xaxis", .normal)
            }
            Section {
                NavigationLink(value: Route.backup) { LabeledContent { Text(!model.backup.on ? "Off" : model.backup.problem == nil ? "On" : "Not written") } label: { Label("Backup", systemImage: "lock.doc") } }
                row("Export and restore", "square.and.arrow.up.on.square", .move)
                row("Privacy", "hand.raised", .privacy)
                if !model.sample { Button { Task { await model.enterSample() } } label: { HStack { Label("Sample", systemImage: "theatermasks"); if model.making { Spacer(); ProgressView() } } }.disabled(model.making) }
            }
            Section { Button("Delete everything", systemImage: "trash", role: .destructive) { deleting = true }.foregroundStyle(.red) } footer: {
                Text("Not a medical device.\nEbbflow \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")")
            }
        }
        .navigationTitle("Settings").navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $deleting) { DeleteSheet() }
    }
    private func row(_ name: String, _ symbol: String, _ to: Route) -> some View { NavigationLink(value: to) { Label(name, systemImage: symbol) } }
}

/// The one thing that asks first: it says what goes, and offers a copy.
private struct DeleteSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var copy: URL?
    @State private var working = false
    @State private var full = false
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Delete everything?").font(.title2).fontWeight(.medium)
            Text("All readings, habits, tests and rules on this iPhone. Health and your backups stay.").fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if let copy { ShareLink(item: copy) { Text("Save the export").frame(maxWidth: .infinity) }.buttonStyle(.bordered).controlSize(.large) }
            else { Button { working = true; Task { copy = await model.export(); working = false; full = copy == nil } } label: { Text(working ? "Exporting" : full ? "No room to export" : "Export first").frame(maxWidth: .infinity) }.buttonStyle(.bordered).controlSize(.large).disabled(working) }
            Button(role: .destructive) { Task { await model.deleteEverything(); dismiss() } } label: { Text("Delete").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).tint(.red).controlSize(.large)
            Button("Cancel") { dismiss() }.frame(maxWidth: .infinity, minHeight: 44)
        }
        .padding(24).halfSheet()
        .onDisappear { if let copy { try? FileManager.default.removeItem(at: copy) } }
    }
}

/// The general order, the main device and what leads during a workout.
struct DevicesScreen: View {
    @Environment(AppModel.self) private var model
    @State private var naming: DeviceRow?
    @State private var name = ""
    private let activities = ["running", "walking", "cycling", "swimming", "strength", "any"]

    var body: some View {
        Asking(0, { $0.settings() }) { (s: SettingsPicture) in
            List {
                Section {
                    ForEach(s.devices) { d in
                        Button { let id = d.id, on = !d.main; Task { await model.tell(on ? "\(d.name) is main" : "\(d.name) is not main") { $0.main(device: id, on: on) } } } label: {
                            HStack(spacing: 12) {
                                Swatch(d.texture)
                                VStack(alignment: .leading) { Text(d.name).foregroundStyle(Look.ink); Text(d.kind).font(.caption).foregroundStyle(Look.mid) }
                                Spacer()
                                if d.main { Text("Main").font(.subheadline).foregroundStyle(Look.mid) }
                            }
                        }
                        .accessibilityAddTraits(d.main ? .isSelected : []).accessibilityHint("Make it the main device")
                        .swipeActions { Button("Rename") { name = d.name; naming = d }.tint(Look.violet) }
                    }
                } header: { Text("Main") } footer: { Text(s.order.prefix(3).map(\.label).joined(separator: ", then ")) }
                if s.devices.count > 1 {
                    Section("Workouts") {
                        ForEach(activities, id: \.self) { a in
                            Picker(a.capitalized, selection: Binding(get: { s.leaders[a] ?? "" }, set: { v in Task { await model.tell(a.capitalized) { $0.leader(activity: a, device: v.isEmpty ? nil : v) } } })) {
                                Text("Started on").tag("")
                                ForEach(s.devices) { Text($0.name).tag($0.id) }
                            }
                        }
                    }
                }
                if !s.measures.isEmpty { Section("Measures") { ForEach(s.measures) { m in NavigationLink(value: Route.rule(m.key)) { if s.ruled.contains(m.key) { LabeledContent(m.label, value: "Yours") } else { Text(m.label) } } } } }
            }
        }
        .navigationTitle("Devices").navigationBarTitleDisplayMode(.inline)
        .alert("Name", isPresented: Binding(get: { naming != nil }, set: { if !$0 { naming = nil } })) {
            TextField("Name", text: $name)
            Button("Save") { if let id = naming?.id { let n = name; Task { await model.tell("Renamed") { $0.rename(id: id, name: n) } } } }
            Button("Cancel", role: .cancel) {}
        }
    }
}

/// Who leads for one measure: drag to reorder, and see what it changes before keeping it.
struct RuleScreen: View {
    let key: String
    var body: some View {
        let key = self.key
        Asking(key, { $0.rule(key: key) }) { (r: RulePicture) in RuleEditor(rule: r) }.navigationBarTitleDisplayMode(.inline)
    }
}

private struct RuleEditor: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let rule: RulePicture
    @State private var order: [DeviceRow] = []
    @State private var out: Set<String> = []
    @State private var overlap = "lead"
    @State private var effect: String?

    private struct Draft: Hashable { var first: [String], overlap: String, out: [String] }
    private var draft: Draft { Draft(first: order.map(\.id), overlap: overlap, out: out.sorted()) }
    private var changed: Bool { !order.isEmpty && (draft.first != rule.devices.map(\.id) || overlap != rule.overlap || out != Set(rule.devices.filter(\.out).map(\.id))) }

    var body: some View {
        List {
            Section {
                ForEach(order) { d in
                    HStack(spacing: 12) {
                        Swatch(d.texture).opacity(out.contains(d.id) ? 0.3 : 1)
                        VStack(alignment: .leading) { Text(d.name).strikethrough(out.contains(d.id)); Text("\(d.used) of \(d.of) days").font(.caption).foregroundStyle(Look.mid) }
                        Spacer()
                        Toggle("Use", isOn: Binding(get: { !out.contains(d.id) }, set: { if $0 { out.remove(d.id) } else { out.insert(d.id) } })).labelsHidden().tint(Look.violet).accessibilityLabel("Use \(d.name)")
                    }
                }
                .onMove { order.move(fromOffsets: $0, toOffset: $1) }
            } header: { Text("First to last") } footer: { Text(rule.info) }
            // The average of two counts, or of two nights, means nothing.
            if rule.level { Section("Overlap") {
                Picker("Overlap", selection: $overlap) { Text("One leads").tag("lead"); Text("Average").tag("average") }.pickerStyle(.segmented).labelsHidden()
            } }
            if changed, let effect { Section { Text(effect).foregroundStyle(Look.mid) } }
            if rule.own && !changed { Button("Reset") { let k = rule.key; Task { await model.tell("Reset") { $0.resetRule(key: k) } } } }
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle(rule.label)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Keep") { let k = rule.key, d = draft; Task { await model.tell("Kept") { $0.keepRule(key: k, first: d.first, overlap: d.overlap, out: d.out) }; dismiss() } }.disabled(!changed) } }
        .onChange(of: rule, initial: true) { order = rule.devices; overlap = rule.overlap; out = Set(rule.devices.filter(\.out).map(\.id)) }
        .task(id: draft) { if changed { let k = rule.key, d = draft; effect = await model.words { $0.preview(key: k, first: d.first, overlap: d.overlap, out: d.out) } } }
    }
}

/// Which signals count. Sensitive ones are off, unread and unasked until switched on.
struct SignalsScreen: View {
    @Environment(AppModel.self) private var model
    let sensitive: Bool
    @State private var dropping: SignalRow?
    private static let groups = [("activity", "Movement"), ("heart", "Heart"), ("sleep", "Sleep"), ("mind", "Mind"), ("device", "Phone"), ("practice", "Habits"), ("context", "Around you"), ("other", "Other")]
    var body: some View {
        Asking(0, { $0.settings() }) { (s: SettingsPicture) in
            List {
                if sensitive {
                    Section { ForEach(s.signals.filter(\.sensitive)) { r in
                        toggle(r)
                        if let k = r.kept { HStack { Text("\(k) kept, hidden").font(.subheadline).foregroundStyle(Look.mid); Spacer(); Button("Delete", role: .destructive) { dropping = r }.buttonStyle(.borderless).accessibilityLabel("Delete \(r.label)") } }
                    } } footer: { Text("Off: not read, not shown, not exported.") }
                } else {
                    ForEach(Self.groups, id: \.0) { g in
                        let own = s.signals.filter { $0.category == g.0 && !$0.sensitive }
                        if !own.isEmpty { Section(g.1) { ForEach(own) { toggle($0) } } }
                    }
                }
            }
        }
        .navigationTitle(sensitive ? "Sensitive" : "Signals").navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(dropping.map { "Deletes \($0.kept ?? "") of \($0.label.lowercased()) for good." } ?? "", isPresented: Binding(get: { dropping != nil }, set: { if !$0 { dropping = nil } }), titleVisibility: .visible, presenting: dropping) { r in
            Button("Delete", role: .destructive) { Task { await model.drop(r) } }
        }
    }

    private func toggle(_ s: SignalRow) -> some View {
        Toggle(s.label, isOn: Binding(get: { s.on && !s.hidden }, set: { on in Task {
            if s.hidden { let k = s.key; await model.tell { $0.hide(key: k, on: false) } }
            await model.choose(s, on)
        } })).tint(Look.violet)
    }
}

struct NormalScreen: View {
    var body: some View {
        Asking(0, { $0.settings() }) { (s: SettingsPicture) in
            List {
                if let n = s.normal { Section(n.dates) { ForEach(n.rows) { Line(name: $0.label, value: $0.text) } } } else { Text("–").foregroundStyle(Look.mid) }
                Line(name: "Readings", value: s.readings.formatted())
                if let d = s.since { Line(name: "Since", value: d) }
            }
        }
        .navigationTitle("Your normal").navigationBarTitleDisplayMode(.inline)
    }
}

/// An iPhone tells an app about Focus only when the person adds that app to it.
struct FocusScreen: View {
    @Environment(\.openURL) private var open
    var body: some View {
        List {
            Section { step(1, "Settings, Focus"); step(2, "Pick a Focus"); step(3, "Add Filter, Ebbflow"); step(4, "Turn on Record") }
            Button("Open Settings") { if let u = URL(string: UIApplication.openSettingsURLString) { open(u) } }
        }
        .navigationTitle("Focus").navigationBarTitleDisplayMode(.inline)
    }
    private func step(_ n: Int, _ s: String) -> some View { HStack(spacing: 14) { Text("\(n)").foregroundStyle(Look.mid).monospacedDigit(); Text(s) }.accessibilityElement(children: .combine) }
}

struct PrivacyScreen: View {
    @Environment(AppModel.self) private var model
    @State private var reads: [String] = []
    var body: some View {
        List {
            Section { row("iphone", "Stays on this iPhone"); row("wifi.slash", "No network"); row("person.slash", "No account"); row("icloud.slash", "Not in iCloud") }
            if model.healthAsked { Section("Reads from Health") { Text(reads.joined(separator: ", ")).font(.subheadline) } }
        }
        .task(id: model.turn) { reads = await model.reads() }
        .navigationTitle("Privacy").navigationBarTitleDisplayMode(.inline)
    }
    private func row(_ symbol: String, _ text: String) -> some View { Label(text, systemImage: symbol).foregroundStyle(Look.ink) }
}

/// Where readings come from. A source that is stopped is not read, and what it said is hidden until it is read again.
struct SourcesScreen: View {
    @Environment(AppModel.self) private var model
    @State private var stopping: SourceRow?
    var body: some View {
        Asking(0, { $0.settings() }) { (s: SettingsPicture) in
            List {
                ForEach(s.sources) { r in
                    HStack {
                        VStack(alignment: .leading) { Text(r.name); Text(r.stopped ? "Stopped, hidden" : r.readings).font(.subheadline).foregroundStyle(Look.mid) }.accessibilityElement(children: .combine)
                        Spacer()
                        if !model.sample { Button(r.stopped ? "Read again" : "Stop") { if r.stopped { use(r, true) } else { stopping = r } }.buttonStyle(.borderless).accessibilityLabel("\(r.stopped ? "Read" : "Stop") \(r.name)\(r.stopped ? " again" : "")") }
                    }
                }
                if s.sources.isEmpty { Text("–").foregroundStyle(Look.mid) }
                if model.healthAsked && !model.sample { Section { Button("Read all of Health again") { Task { await model.readAgain() } }.disabled(model.syncing) } }
            }
        }
        .navigationTitle("Sources").navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(stopping.map { "Not read, and its \($0.readings) hidden, until you read it again." } ?? "", isPresented: Binding(get: { stopping != nil }, set: { if !$0 { stopping = nil } }), titleVisibility: .visible, presenting: stopping) { r in
            Button("Stop", role: .destructive) { use(r, false) }
        }
    }
    private func use(_ r: SourceRow, _ on: Bool) { Task { if r.src == "import:healthkit" { if on { await model.connectHealth() } else { await model.stopHealth() } } else { await model.use(r.src, on) } } }
}

struct BackupScreen: View {
    @Environment(AppModel.self) private var model
    @State private var picking = false
    @State private var folder: URL?
    @State private var problem: String?
    @State private var one = ""
    @State private var two = ""

    var body: some View {
        List {
            if model.backup.on {
                Section { Line(name: "Folder", value: model.backup.folder ?? ""); Line(name: "Last", value: model.backup.last.map { $0.formatted(.relative(presentation: .named)) } ?? "–") }
                Section { Button("Back up now") { problem = nil; Task { await model.backUp() } }; if model.backup.problem != nil { Button("Choose folder again") { picking = true } }; Button("Stop", role: .destructive) { model.stopBackup() } }
            } else {
                Section { Button("Choose folder") { picking = true } } footer: { Text("Daily and locked. Not iCloud.") }
            }
            if let p = problem ?? model.backup.problem { Label(p, systemImage: "exclamationmark.triangle").foregroundStyle(Look.warn) }
        }
        .navigationTitle("Backup").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $picking, allowedContentTypes: [.folder]) { r in
            guard case let .success(u) = r else { return }
            problem = Backup.refuses(u); if problem == nil { folder = u }
        }
        .sheet(isPresented: Binding(get: { folder != nil }, set: { if !$0 { clear() } })) {
            NavigationStack {
                Form {
                    Section { SecureField("Passphrase", text: $one).textContentType(.newPassword); SecureField("Again", text: $two).textContentType(.newPassword) } footer: { Text("10 characters or more. Nobody can recover it.") }
                }
                .navigationTitle("Lock").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { clear() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Start") { let f = folder, p = one; clear(); if let f { Task { problem = await model.startBackup(f, p) } } }.disabled(one.count < 10 || one != two) }
                }
            }
            .halfSheet([.medium])
        }
    }
    private func clear() { one = ""; two = ""; folder = nil }
}

struct MoveScreen: View {
    @Environment(AppModel.self) private var model
    /// On a new iPhone there is nothing to export yet.
    var only = false
    @State private var exported: URL?
    @State private var working = false
    @State private var picking = false
    @State private var file: URL?
    @State private var found: Found?
    @State private var pass = ""
    @State private var asking = false
    @State private var problem: String?

    var body: some View {
        List {
            if !only { Section {
                if let e = exported { ShareLink("Save or send", item: e) }
                else { Button { working = true; Task { exported = await model.export(); working = false; if exported == nil { problem = "No room. Free some space." } } } label: { HStack { Text("Export"); Spacer(); if working { ProgressView() } } }.disabled(working || model.sample) }
            } footer: { Text("Opens on Android and Ubuntu Touch. Not locked. What is off or stopped stays out.") } }
            Section { Button { picking = true } label: { HStack { Text("Restore"); Spacer(); if only && working { ProgressView() } } }.disabled(working || model.sample) } footer: { Text("An export or a backup. Adds to what is here.") }
            if let problem { Label(problem, systemImage: "exclamationmark.triangle").foregroundStyle(Look.warn) }
        }
        .navigationTitle(only ? "Restore" : "Export and restore").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $picking, allowedContentTypes: [.zip, .data]) { r in if case let .success(u) = r { file = u; pass = ""; Task { await look() } } }
        .alert("Passphrase", isPresented: $asking) {
            SecureField("Passphrase", text: $pass)
            Button("Open") { Task { await look() } }
            Button("Cancel", role: .cancel) { pass = "" }
        }
        .confirmationDialog(found.map { "\($0.readings.formatted()) readings, \($0.dates)" } ?? "", isPresented: Binding(get: { found != nil }, set: { if !$0 { found = nil } }), titleVisibility: .visible) {
            Button("Restore") { if let f = file { let p = pass.isEmpty ? nil : pass; working = true; Task { problem = await model.restore(f, p) ? nil : "Nothing was restored. Try again."; working = false; pass = "" } } }
        }
        .onDisappear { if let e = exported { try? FileManager.default.removeItem(at: e); exported = nil } }
    }

    private func look() async {
        guard let f = file else { return }
        problem = nil
        let r = await model.look(f, pass.isEmpty ? nil : pass)
        switch r.state { case "ok": found = r; case "locked": asking = true; case "wrong": problem = "Wrong passphrase"; default: problem = "Not an Ebbflow file" }
    }
}
