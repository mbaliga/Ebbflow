import SwiftUI

enum Route: Hashable {
    case measure(String, Int64), link(LinkID), newTest(from: String, result: String, lag: Int, idea: String?), rule(String)
    case settings, devices, signals, sensitive, normal, focus, backup, move, privacy, sources
}

/// The record is there and can't be opened: a full iPhone, or a damaged file.
private struct Stuck: View {
    @Environment(AppModel.self) private var model
    @State private var sure = false
    /// Room enough, so it is the file, and only a backup helps.
    private var room: Bool { ((try? URL.homeDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? 0) > 200_000_000 }
    var body: some View {
        VStack(spacing: 18) {
            Text(room ? "Your record can't be opened." : "The iPhone is full. Free some space.").multilineTextAlignment(.center)
            Button("Try again") { Task { await model.openRecord(); await model.comeBack() } }.buttonStyle(.borderedProminent).tint(Look.button)
            if room { Button("Start again", role: .destructive) { sure = true }.frame(minHeight: 44) }
        }
        .padding(Look.edge).frame(maxWidth: .infinity, maxHeight: .infinity).background(Look.ground)
        .confirmationDialog("The record on this iPhone is deleted. Then you can restore a backup.", isPresented: $sure, titleVisibility: .visible) { Button("Delete", role: .destructive) { Task { await model.deleteEverything() } } }
    }
}

struct Root: View {
    @Environment(AppModel.self) private var model
    @SceneStorage("room") private var room = 0

    var body: some View {
        content.alert(model.notice ?? "", isPresented: Binding(get: { model.notice != nil }, set: { if !$0 { model.notice = nil } })) { Button("OK", role: .cancel) {} }
    }

    @ViewBuilder private var content: some View {
        if model.stuck {
            Stuck()
        } else if model.started {
            VStack(spacing: 0) {
            if model.sample { SampleBar() }
            TabView(selection: $room) {
                stack { TodayScreen() }.tabItem { Label("Today", systemImage: "circle.dotted.circle") }.tag(0)
                stack { TimeScreen() }.tabItem { Label("Time", systemImage: "calendar.day.timeline.left") }.tag(1)
                stack { HabitsScreen() }.tabItem { Label("Habits", systemImage: "repeat") }.tag(2)
                stack { GraphScreen() }.tabItem { Label("Graph", systemImage: "circle.hexagongrid") }.tag(3)
            }
            .sensoryFeedback(.selection, trigger: room)
            }
            .background(Look.ground)
            .onChange(of: model.wanted, initial: true) { if let w = model.wanted { room = w; model.wanted = nil } }
        } else {
            Welcome()
        }
    }

    private func stack(@ViewBuilder _ root: () -> some View) -> some View {
        NavigationStack {
            root()
                .toolbar { ToolbarItem(placement: .topBarTrailing) { NavigationLink(value: Route.settings) { Label("Settings", systemImage: "gearshape") } } }
                .navigationDestination(for: Route.self) { r in
                    switch r {
                    case .measure(let k, let d): MeasureScreen(key: k, day: d)
                    case .link(let id): LinkScreen(id: id)
                    case .newTest(let from, let result, let lag, let idea): NewTestScreen(from: from, result: result, lag: lag, idea: idea)
                    case .rule(let k): RuleScreen(key: k)
                    case .settings: SettingsScreen()
                    case .devices: DevicesScreen()
                    case .signals: SignalsScreen(sensitive: false)
                    case .sensitive: SignalsScreen(sensitive: true)
                    case .normal: NormalScreen()
                    case .focus: FocusScreen()
                    case .backup: BackupScreen()
                    case .move: MoveScreen()
                    case .privacy: PrivacyScreen()
                    case .sources: SourcesScreen()
                    }
                }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { UndoBar() }
    }
}

struct SampleBar: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        HStack {
            Label("Sample", systemImage: "theatermasks").font(.footnote).fontWeight(.medium)
            Spacer()
            Button("Leave") { Task { await model.leaveSample() } }.font(.footnote).fontWeight(.semibold).foregroundStyle(Look.violet).frame(minWidth: 44, minHeight: 44)
        }
        .padding(.horizontal, Look.edge).background(Look.ground)
    }
}

/// The name, one line, one button. Health is asked for by the button itself; the rest where it is first needed.
struct Welcome: View {
    @Environment(AppModel.self) private var model
    @State private var restoring = false
    var body: some View {
        GeometryReader { g in
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Spacer(minLength: 30)
                    Wave().frame(height: 150).accessibilityHidden(true)
                    Spacer(minLength: 20)
                    Text("Ebbflow").font(.largeTitle).fontWeight(.medium)
                    Text("Find your rhythm").foregroundStyle(Look.mid)
                    Spacer(minLength: 30)
                    Button { Task { await model.connectHealth() } } label: { Text("Connect Health").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).controlSize(.large).tint(Look.button)
                    Button { Task { await model.enterSample() } } label: { ZStack { if model.making { ProgressView() } else { Text("See a sample") } }.frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle()) }.buttonStyle(.plain).disabled(model.making)
                    Button { restoring = true } label: { Text("Restore a backup").frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle()) }.buttonStyle(.plain)
                }
                .padding(Look.edge).frame(minHeight: g.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .background(Look.ground)
        .sheet(isPresented: $restoring) { NavigationStack { MoveScreen(only: true).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { restoring = false } } } } }
    }
}

/// The mark: a wave around a still, lit point.
struct Wave: View {
    var body: some View {
        Canvas { c, size in
            var p = Path()
            for i in 0...120 {
                let t = Double(i) / 120, x = CGFloat(t) * size.width
                let y = size.height * (0.5 - 0.36 * CGFloat(sin(t * 2 * .pi)) * CGFloat(0.65 + 0.35 * t))
                if i == 0 { p.move(to: CGPoint(x: x, y: y)) } else { p.addLine(to: CGPoint(x: x, y: y)) }
            }
            c.stroke(p, with: .color(Look.violet), style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))
            c.lit(CGPoint(x: size.width / 2, y: size.height / 2), r: 11)
        }
        .padding(.horizontal, 6)
    }
}
