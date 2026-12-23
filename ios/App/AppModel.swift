import Foundation
import Observation
import UIKit
import WidgetKit

/// What the screens watch. All work happens in `Engine`, off the main thread; this holds the answers.
@MainActor @Observable
final class AppModel {
    static let shared = AppModel()

    private(set) var ready = false
    private(set) var started = UserDefaults.standard.bool(forKey: "started")
    private(set) var sample = false
    /// Goes up whenever the record changed, so an open screen asks again.
    private(set) var turn = 0

    private(set) var today: TodayPicture?
    private(set) var habits: [HabitPicture] = []
    private(set) var months: [TissuePicture] = []
    private(set) var trials: [TrialPicture] = []
    private(set) var settledKeys: [String] = ["steps"]
    private(set) var labels: [String: String] = [:]
    private(set) var signals: [SignalChoice] = []
    private(set) var normals: [NormalLine] = []
    private(set) var normalWindow = ""
    private(set) var normalFiles: [NormalFile] = []
    private(set) var devices: [DeviceShare] = []
    private(set) var mainDevice: String?
    private(set) var ruled: Set<String> = []
    private(set) var leaders: [String: String] = [:]
    private(set) var dayKind: DayKind = .ordinary
    private(set) var quick: [Glance.Quick] = []
    private(set) var scales: [Scale] = []
    private(set) var healthAsked = UserDefaults.standard.bool(forKey: "health")
    private(set) var healthSince: Date?
    private(set) var lastSync: Date?
    private(set) var backup = BackupState()

    let activities = ["running", "walking", "cycling", "swimming", "strength", "any"]
    private let engine = Engine.shared
    private var syncing: Task<Void, Never>?

    // MARK: Opening and syncing

    func open() async {
        await engine.open()
        await show()
        ready = true
        if let play = ProcessInfo.processInfo.environment["EBBFLOW_JOURNEY"] { await journey(play) }
    }

    func listen() { if healthAsked { Task.detached { await Engine.shared.listen { await AppModel.shared.sync() } } } }

    /// One sync at a time; asking again while one runs waits for that one.
    func sync() async {
        guard started, ready else { return }
        if let s = syncing { return await s.value }
        let job = Task { [engine] in await engine.sync(health: healthAsked); await show() }
        syncing = job
        await job.value
        syncing = nil
    }

    private func show() async {
        let s = await engine.state()
        sample = s.sample; today = s.today; habits = s.habits; months = s.months; trials = s.trials
        settledKeys = s.settledKeys.isEmpty ? ["steps"] : s.settledKeys
        labels = s.labels; signals = s.signals; normals = s.normals; normalWindow = s.normalWindow; normalFiles = s.normalFiles
        devices = s.devices; mainDevice = s.mainDevice; ruled = s.ruled; leaders = s.leaders; dayKind = s.dayKind
        quick = s.quick; scales = s.scales; lastSync = s.lastSync; healthSince = s.healthSince; backup = s.backup
        turn += 1
        if !s.sample { s.glance?.write(); WidgetCenter.shared.reloadAllTimelines(); EbbflowShortcuts.updateAppShortcutParameters() }
    }

    private func change(_ work: @escaping @Sendable (Engine) async -> Void) async { await work(engine); await show() }

    private func begin() { started = true; UserDefaults.standard.set(true, forKey: "started") }

    func connectHealth() async {
        guard HealthReader.available else { return }
        do { try await engine.askHealth() } catch { return }
        healthAsked = true; UserDefaults.standard.set(true, forKey: "health")
        begin(); listen()
        if sample { await leaveSample() }
        await sync()
    }

    func withdrawHealth() async { healthAsked = false; UserDefaults.standard.set(false, forKey: "health"); await change { await $0.withdraw("health") } }
    func enterSample() async { begin(); await change { await $0.enterSample() } }
    func leaveSample() async { await change { await $0.leaveSample() }; if healthAsked { await sync() } }

    // MARK: Words

    func label(_ key: String) -> String { labels[key] ?? key.capitalized }
    func say(_ v: Double, _ key: String) -> String { Say.value(v, unit: Engine.unit(key)) }
    func isLevel(_ key: String) -> Bool { Engine.isLevel(key) }

    // MARK: Pictures asked for by a screen

    func lanes(day: Date, key: String) async -> LanesPicture? { await engine.lanes(day: day, key: key) }
    func signal(_ key: String) async -> SignalPicture? { await engine.signal(key) }
    func link(_ id: String) async -> LinkPicture? { await engine.link(id) }
    func plan(_ link: String) async -> TrialPlan? { await engine.plan(link) }
    func recorders(key: String, from: Int64, until: Int64) async -> [DeviceShare] { await engine.recorders(key: key, from: from, until: until) }

    // MARK: The person's say

    func trust(_ device: String, from: Int64, until: Int64, key: String) async { await change { await $0.trust(device, from: from, until: until, key: key) } }
    func mark(day: Date, as kind: DayKind) async { dayKind = kind; await change { await $0.mark(day: day, as: kind) } }
    func follow(_ key: String, _ on: Bool) async {
        if on, let t = HealthTypes.all.first(where: { $0.sensitive && $0.key == key }), healthAsked { try? await engine.askHealth(also: t) }
        await change { await $0.follow(key, on) }
        if on { await sync() }
    }
    func log(_ l: Logged) async { await change { await $0.log(l) } }
    func unlog(_ l: Logged) async { await change { await $0.unlog(l) } }
    func addHabit(_ name: String) async { await change { await $0.addHabit(name.trimmingCharacters(in: .whitespaces)) } }
    func keep(_ h: HabitPicture) async { await change { await $0.keep(h.id) } }
    func dismiss(_ h: HabitPicture) async { await change { await $0.dismissHabit(h.id) } }
    func change(_ h: HabitPicture, name: String, aim: Int?) async { await change { await $0.changeHabit(h.id, name: name, aim: aim) } }
    func reason(_ link: String, _ r: String) async { await change { await $0.reason(link, r) } }
    func deny(_ link: String, _ no: Bool) async { await change { await $0.deny(link, no) } }
    func forget(_ link: String) async { await change { await $0.forget(link) } }
    func explain(_ c: ChangeRow, _ why: String) async { await change { await $0.explain(c, why) } }
    func start(link: String, change c: String, days: Int) async { await change { await $0.startTrial(link: link, change: c, days: days) } }
    func followed(_ t: TrialPicture, _ yes: Bool) async { await change { await $0.followed(t.id, yes) } }
    func stop(_ t: TrialPicture) async { await change { await $0.stopTrial(t.id) } }

    // MARK: Rules

    func hasRule(_ key: String) -> Bool { ruled.contains(key) }
    func leader(_ activity: String) -> String? { leaders[activity] }
    func rule(_ key: String) async -> RuleNow { await engine.rule(key) }
    func preview(_ d: RuleDraft) async -> String? { await engine.preview(d) }
    func keepRule(_ d: RuleDraft) async { await change { await $0.keepRule(d) } }
    func resetRule(_ key: String) async { await change { await $0.resetRule(key) } }
    func setMain(_ id: String) async { let next = mainDevice == id ? nil : id; await change { await $0.setMain(next) } }
    func setLeader(_ activity: String, _ id: String?) async { await change { await $0.setLeader(activity, id) } }

    // MARK: Export, restore, backup

    func export() async -> URL? { await engine.export() }
    func look(_ u: URL, _ pass: String?) async -> Looked { await engine.look(u, pass) }
    func restore(_ f: Found) async -> String? { let p = await engine.restore(f); await show(); return p }

    func canBackUp(to u: URL) -> Bool {
        if let p = Backup.refuses(u) { backup.problem = p; return false }
        backup.problem = nil
        return true
    }
    func startBackup(_ u: URL, _ pass: String) async { await change { await $0.startBackup(u, pass) } }
    func backUpNow() async { await change { await $0.backUp() } }
    func backUpIfDue() async { if !ready { await open() }; await change { await $0.backUpIfDue() } }
    func stopBackup() { Task { await change { await $0.stopBackup() } } }

    // MARK: The simulator journey

    /// CI drives the app from outside and only picks the record it starts from.
    private func journey(_ play: String) async {
        #if DEBUG
        if play == "health" { try? await Fixtures.fillHealth(); await connectHealth() }
        if play == "sample", !sample { await enterSample() }
        #endif
    }
}

struct BackupState: Equatable { var on = false, folder: String?, last: Date?, problem: String? }

/// Everything the main screens show, worked out in one go.
struct EngineState: @unchecked Sendable {
    var sample = false
    var today: TodayPicture?
    var habits: [HabitPicture] = [], months: [TissuePicture] = [], trials: [TrialPicture] = []
    var settledKeys: [String] = [], labels: [String: String] = [:], signals: [SignalChoice] = []
    var normals: [NormalLine] = [], normalWindow = "", normalFiles: [NormalFile] = []
    var devices: [DeviceShare] = [], mainDevice: String?, ruled: Set<String> = [], leaders: [String: String] = [:]
    var dayKind: DayKind = .ordinary
    var quick: [Glance.Quick] = [], scales: [Scale] = []
    var lastSync: Date?, healthSince: Date?, backup = BackupState(), glance: Glance?
}
