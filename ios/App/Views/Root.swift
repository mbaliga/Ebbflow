import SwiftUI

enum Route: Hashable {
    case signal(String), link(String), newTest(String), tests, rules(String)
    case settings, sources, signals, normal, focus, backup, move, privacy
}

struct Root: View {
    @Environment(AppModel.self) private var model
    @SceneStorage("tab") private var tab = 0

    var body: some View {
        if model.started {
            TabView(selection: $tab) {
                stack { TodayScreen() }.tabItem { Label("Today", systemImage: "circle.dotted.circle") }.tag(0)
                stack { TimeScreen() }.tabItem { Label("Time", systemImage: "timeline.selection") }.tag(1)
                stack { HabitsScreen() }.tabItem { Label("Habits", systemImage: "repeat") }.tag(2)
                stack { GraphScreen() }.tabItem { Label("Graph", systemImage: "point.3.connected.trianglepath.dotted") }.tag(3)
            }
            .tint(Look.violet)
            .safeAreaInset(edge: .top, spacing: 0) { if model.sample { SampleBar() } }
        } else {
            Welcome()
        }
    }

    private func stack(@ViewBuilder _ root: () -> some View) -> some View {
        NavigationStack {
            root().navigationDestination(for: Route.self) { r in
                switch r {
                case .signal(let k): SignalScreen(key: k)
                case .link(let id): LinkScreen(id: id)
                case .newTest(let id): NewTestScreen(link: id)
                case .tests: TestsScreen()
                case .rules(let k): RulesScreen(key: k)
                case .settings: SettingsScreen()
                case .sources: SourcesScreen()
                case .signals: SignalsScreen()
                case .normal: NormalScreen()
                case .focus: FocusScreen()
                case .backup: BackupScreen()
                case .move: MoveScreen()
                case .privacy: PrivacyScreen()
                }
            }
        }
    }
}

struct SampleBar: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        HStack {
            Label("Sample data", systemImage: "theatermasks").font(.footnote).fontWeight(.medium)
            Spacer()
            Button("Leave") { Task { await model.leaveSample() } }.font(.footnote).fontWeight(.semibold).frame(minHeight: 36)
        }
        .padding(.horizontal, Look.edge)
        .background(Look.ground)
        .overlay(alignment: .bottom) { Rectangle().fill(Look.faint).frame(height: 0.5) }
    }
}

struct Welcome: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Spacer()
            Wave().frame(height: 150).accessibilityHidden(true)
            Text("Find your rhythm").font(.largeTitle).fontWeight(.medium)
            Label("Stays on this iPhone", systemImage: "iphone").foregroundStyle(Look.mid)
            Spacer()
            Button { Task { await model.connectHealth() } } label: { Text("Connect Health").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).controlSize(.large).tint(Look.violet)
            Button { Task { await model.enterSample() } } label: { Text("Look around first").frame(maxWidth: .infinity, minHeight: 44) }.foregroundStyle(Look.ink)
        }
        .padding(Look.edge)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(Look.ground)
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
