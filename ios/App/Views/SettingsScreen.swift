import SwiftUI
import UniformTypeIdentifiers

struct SettingsScreen: View {
    @Environment(AppModel.self) private var model
    @State private var withdrawing = false

    var body: some View {
        List {
            if model.sample { Section { Button("Leave sample data") { Task { await model.leaveSample() } } } }
            Section("Reads") {
                LabeledContent {
                    if model.healthAsked { Text(model.lastSync.map { $0.formatted(.relative(presentation: .named)) } ?? "On") } else { Button("Connect") { Task { await model.connectHealth() } } }
                } label: { Label("Health", systemImage: "heart.text.square") }
                if let since = model.healthSince { LabeledContent("From", value: since.formatted(date: .abbreviated, time: .omitted)) }
                NavigationLink(value: Route.focus) { Label("Focus", systemImage: "moon.circle") }
                NavigationLink(value: Route.sources) { Label("Devices", systemImage: "applewatch") }
            }
            Section("Follows") {
                NavigationLink(value: Route.signals) { Label("Signals", systemImage: "waveform.path") }
                NavigationLink(value: Route.normal) { Label("Your normal", systemImage: "square.split.2x1") }
            }
            Section("Your record") {
                NavigationLink(value: Route.backup) { LabeledContent { Text(model.backup.on ? "On" : "Off") } label: { Label("Backup", systemImage: "lock.doc") } }
                NavigationLink(value: Route.move) { Label("Export and restore", systemImage: "square.and.arrow.up.on.square") }
                if model.healthAsked { Button("Remove Health data", role: .destructive) { withdrawing = true } }
            }
            Section {
                NavigationLink(value: Route.privacy) { Label("Privacy", systemImage: "hand.raised") }
                if !model.sample { Button { Task { await model.enterSample() } } label: { Label("Sample data", systemImage: "theatermasks") } }
            } footer: { Text("Not a medical device. Ask a doctor before health decisions.\nEbbflow \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")") }
        }
        .navigationTitle("Settings").navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Remove Health data?", isPresented: $withdrawing, titleVisibility: .visible) {
            Button("Remove", role: .destructive) { Task { await model.withdrawHealth() } }
        } message: { Text("Ebbflow stops reading Health. Health itself is not touched.") }
    }
}

/// Which signals count. Sensitive ones are off until switched on.
struct SignalsScreen: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        List {
            ForEach(Family.allCases) { f in
                let own = model.signals.filter { $0.family == f }
                if !own.isEmpty {
                    Section(f.label) {
                        ForEach(own) { s in
                            Toggle(isOn: Binding(get: { s.on }, set: { v in Task { await model.follow(s.key, v) } })) {
                                HStack { Text(s.label); if s.sensitive { Image(systemName: "lock").font(.caption).foregroundStyle(Look.mid).accessibilityLabel("Sensitive") } }
                            }.tint(Look.violet)
                        }
                    }
                }
            }
        }
        .navigationTitle("Signals").navigationBarTitleDisplayMode(.inline)
    }
}

struct SignalChoice: Identifiable, Equatable { var key: String, label: String, family: Family, on: Bool, sensitive: Bool; var id: String { key } }

struct NormalScreen: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        List {
            Section(model.normalWindow) {
                ForEach(model.normals) { n in LabeledContent(n.label, value: n.value) }
            }
            if model.normalFiles.count > 1 {
                Section("Earlier") { ForEach(model.normalFiles.dropFirst()) { f in ShareLink(item: f.url) { LabeledContent(f.name, value: "\(f.signals)") } } }
            }
        }
        .toolbar { if let f = model.normalFiles.first { ShareLink(item: f.url) } }
        .navigationTitle("Your normal").navigationBarTitleDisplayMode(.inline)
    }
}
struct NormalLine: Identifiable, Equatable { var id: String, label: String, value: String }
struct NormalFile: Identifiable, Equatable { var id: String, name: String, url: URL, signals: Int }

/// iPhone tells an app about Focus only when the person adds that app to it.
struct FocusScreen: View {
    @Environment(\.openURL) private var open
    var body: some View {
        List {
            Section { step(1, "Settings > Focus"); step(2, "Pick a Focus"); step(3, "Add Filter > Ebbflow"); step(4, "Turn on Record") }
            Button("Open Settings") { if let u = URL(string: UIApplication.openSettingsURLString) { open(u) } }
        }
        .navigationTitle("Focus").navigationBarTitleDisplayMode(.inline)
    }
    private func step(_ n: Int, _ s: String) -> some View { HStack(spacing: 14) { Text("\(n)").foregroundStyle(Look.mid).monospacedDigit(); Text(s) } }
}

struct PrivacyScreen: View {
    var body: some View {
        List {
            Section { row("iphone", "Stays on this iPhone"); row("wifi.slash", "No network use"); row("person.slash", "No account"); row("icloud.slash", "Not in iCloud") }
            Section("Reads from Health") { Text(HealthTypes.readable.joined(separator: ", ")).font(.subheadline) }
            Section { Text("Export or remove it any time in Settings.").font(.subheadline) }
        }
        .navigationTitle("Privacy").navigationBarTitleDisplayMode(.inline)
    }
    private func row(_ symbol: String, _ text: String) -> some View { Label(text, systemImage: symbol).foregroundStyle(Look.ink) }
}

struct BackupScreen: View {
    @Environment(AppModel.self) private var model
    @State private var picking = false
    @State private var asking = false
    @State private var folder: URL?
    @State private var one = "", two = ""

    var body: some View {
        List {
            if model.backup.on {
                Section {
                    LabeledContent("Folder", value: model.backup.folder ?? "")
                    LabeledContent("Last", value: model.backup.last.map { $0.formatted(.relative(presentation: .named)) } ?? "Not yet")
                }
                if let p = model.backup.problem { Section { Label(p, systemImage: "exclamationmark.triangle").foregroundStyle(Look.warn) } }
                Section { Button("Back up now") { Task { await model.backUpNow() } }; Button("Stop", role: .destructive) { model.stopBackup() } }
            } else {
                Section { Button("Choose a folder") { picking = true } } footer: { Text("Daily, locked with your passphrase. Without a backup, a new iPhone starts empty.") }
                if let p = model.backup.problem { Section { Label(p, systemImage: "exclamationmark.triangle").foregroundStyle(Look.warn) } }
            }
        }
        .navigationTitle("Backup").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $picking, allowedContentTypes: [.folder]) { r in
            guard case let .success(u) = r else { return }
            if model.canBackUp(to: u) { folder = u; asking = true }
        }
        .sheet(isPresented: $asking) {
            NavigationStack {
                Form {
                    Section {
                        SecureField("Passphrase", text: $one).textContentType(.newPassword)
                        SecureField("Again", text: $two).textContentType(.newPassword)
                    } footer: { Text(one.count < 10 ? "10 characters or more. It can't be recovered." : one == two ? "It can't be recovered." : "They differ.") }
                }
                .navigationTitle("Passphrase").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { clear() } }
                    ToolbarItem(placement: .confirmationAction) { Button("Start") { let f = folder, p = one; clear(); if let f { Task { await model.startBackup(f, p) } } }.disabled(one.count < 10 || one != two) }
                }
            }
            .presentationDetents([.medium])
        }
    }
    private func clear() { one = ""; two = ""; asking = false }
}

struct MoveScreen: View {
    @Environment(AppModel.self) private var model
    @State private var exported: URL?
    @State private var working = false
    @State private var picking = false
    @State private var found: Found?
    @State private var pass = ""
    @State private var needsPass: URL?
    @State private var problem: String?

    var body: some View {
        List {
            Section {
                if let e = exported { ShareLink("Save or send", item: e) } else {
                    Button { working = true; Task { exported = await model.export(); working = false } } label: { HStack { Text("Export"); Spacer(); if working { ProgressView() } } }.disabled(working || model.sample)
                }
            } footer: { Text("Opens on Android too. Not locked.") }
            Section { Button("Restore") { picking = true }.disabled(model.sample) }
            if let problem { Section { Label(problem, systemImage: "exclamationmark.triangle").foregroundStyle(Look.warn) } }
        }
        .navigationTitle("Export and restore").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $picking, allowedContentTypes: [.zip, .data]) { r in if case let .success(u) = r { Task { await look(u, nil) } } }
        .alert("Passphrase", isPresented: Binding(get: { needsPass != nil }, set: { if !$0 { needsPass = nil } })) {
            SecureField("Passphrase", text: $pass)
            Button("Open") { let u = needsPass, p = pass; pass = ""; if let u { Task { await look(u, p) } } }
            Button("Cancel", role: .cancel) { pass = "" }
        }
        .confirmationDialog(found?.says ?? "", isPresented: Binding(get: { found != nil }, set: { if !$0 { found = nil } }), titleVisibility: .visible) {
            Button("Restore") { if let f = found { Task { problem = await model.restore(f) } } }
        } message: { Text("Added to what is here. Nothing is replaced.") }
        .onDisappear { if let e = exported { try? FileManager.default.removeItem(at: e) } }
    }

    private func look(_ u: URL, _ p: String?) async {
        problem = nil
        switch await model.look(u, p) {
        case .ok(let f): found = f
        case .locked: needsPass = u
        case .bad(let why): problem = why
        }
    }
}
struct Found: Equatable { var url: URL, pass: String?, says: String }
enum Looked { case ok(Found), locked, bad(String) }
