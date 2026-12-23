import Foundation
import Observation
import UIKit
import WidgetKit

/// What every screen shares. The engine works off the main thread; each screen asks it for its own picture.
@MainActor @Observable
final class AppModel {
    static let shared = AppModel()

    private(set) var ready = false
    private(set) var started = UserDefaults.standard.bool(forKey: "started")
    private(set) var sample = false
    private(set) var empty = true
    /// Goes up whenever the record changed, so an open screen asks again.
    private(set) var turn = 0
    private(set) var syncing = false
    private(set) var healthAsked = UserDefaults.standard.bool(forKey: "health")
    private(set) var healthSince: Date?
    private(set) var lastSync = UserDefaults.standard.object(forKey: "synced") as? Date
    private(set) var backup = Backup.state
    /// What was just done, while it can still be undone.
    private(set) var undoable: String?

    private let engine = Engine.shared
    private var running: Task<Void, Never>?
    private var fading: Task<Void, Never>?

    // MARK: Opening and syncing

    func open() async {
        guard !ready else { return }
        ready = await engine.open()
        await show()
        #if DEBUG
        switch ProcessInfo.processInfo.environment["EBBFLOW_JOURNEY"] {
        case "health": try? await Fixtures.fillHealth(); await connectHealth()
        case "sample": await enterSample()
        default: break
        }
        #endif
    }

    func listen() { if healthAsked { Task { await engine.listen { await AppModel.shared.sync() } } } }

    /// One sync at a time; asking again while one runs waits for that one.
    func sync() async {
        if !ready { ready = await engine.open() }
        guard started, ready else { return }
        if let r = running { return await r.value }
        let health = healthAsked, sensitive = Set(UserDefaults.standard.stringArray(forKey: "sensitive") ?? [])
        let job = Task {
            await engine.sync(health: health, open: sensitive) { await AppModel.shared.show() }
            await engine.backUp(always: false)
        }
        running = job; syncing = true
        await job.value
        running = nil; syncing = false
        lastSync = .now; UserDefaults.standard.set(lastSync, forKey: "synced")
        if healthAsked { healthSince = await engine.firstAllowed() }
        await show()
    }

    private func show() async {
        sample = await engine.sample; empty = await engine.empty; backup = Backup.state
        turn += 1
        if !sample {
            await Glance.make(engine)?.write()
            WidgetCenter.shared.reloadAllTimelines(); EbbflowShortcuts.updateAppShortcutParameters()
            await Reminders.plan(engine.ask { $0.reminders() } ?? [])
        }
    }

    private func begin() { started = true; UserDefaults.standard.set(true, forKey: "started") }

    func connectHealth() async {
        guard HealthReader.available else { return }
        do { try await engine.askHealth() } catch { return }
        healthAsked = true; UserDefaults.standard.set(true, forKey: "health")
        begin(); listen()
        await engine.leaveSample()
        await sync()
    }

    func enterSample() async { await engine.enterSample(); begin(); await show() }
    func leaveSample() async { await engine.leaveSample(); await show(); if healthAsked { await sync() } }

    // MARK: Asking and telling

    func ask<T: Decodable & Sendable>(_ read: @escaping @Sendable (Book) -> String?) async -> T? { await engine.ask(read) }

    /// A few of the engine's own words.
    func words(_ read: @escaping @Sendable (Book) -> String?) async -> String? { await engine.words(read) }

    /// Does something the person asked for. With [name], it can be undone for eight seconds.
    func tell(_ name: String? = nil, _ work: @escaping @Sendable (Book) -> Void) async {
        await engine.tell(work); await show()
        fading?.cancel(); undoable = name
        if let name {
            UIAccessibility.post(notification: .announcement, argument: name)
            fading = Task { try? await Task.sleep(for: .seconds(8)); if !Task.isCancelled { undoable = nil } }
        }
    }

    func undo() async { fading?.cancel(); undoable = nil; await engine.undo(); await show() }

    /// A sensitive signal is asked of Health only here, at the moment it is switched on.
    func choose(_ s: SignalRow, _ on: Bool) async {
        if s.sensitive {
            var open = Set(UserDefaults.standard.stringArray(forKey: "sensitive") ?? []); if on { open.insert(s.key) } else { open.remove(s.key) }
            UserDefaults.standard.set(Array(open), forKey: "sensitive")
            if on, healthAsked, !sample { try? await engine.askHealth(also: HealthTypes.all.filter { $0.key == s.key }) }
        }
        await tell { $0.choose(key: s.key, on: on) }
        if on, s.sensitive, !sample { await sync() }
    }

    func withdrawHealth() async { healthAsked = false; UserDefaults.standard.set(false, forKey: "health"); await engine.withdrawHealth(); await show() }
    func readAgain() async { await engine.readAgain(); await sync() }

    // MARK: Export, restore, backup, delete

    func export() async -> URL? { await engine.export() }
    func look(_ u: URL, _ pass: String?) async -> Found { await engine.look(u, pass) }
    func restore(_ u: URL, _ pass: String?) async -> Bool { let ok = await engine.restore(u, pass); if ok { begin() }; await show(); return ok }

    /// Nil when backups now go to [u], or what is wrong with it.
    func startBackup(_ u: URL, _ pass: String) async -> String? {
        do { try Backup.start(u, pass) } catch { return (error as? Trouble)?.says ?? "Pick another folder" }
        await backUp()
        return backup.problem
    }
    func backUp() async { await engine.backUp(always: true); backup = Backup.state }
    func stopBackup() { Backup.stop(); backup = Backup.state }

    func deleteEverything() async {
        await engine.deleteEverything(); Backup.stop(); Inbox.empty(); FocusLog.empty(); Glance.erase()
        for k in ["started", "health", "synced", "sensitive"] { UserDefaults.standard.removeObject(forKey: k) }
        started = false; healthAsked = false; lastSync = nil
        await show()
    }
}

struct BackupState: Equatable { var on = false, folder: String?, last: Date?, problem: String? }

extension Glance {
    /// What the widgets show: the first three measures, and what can be logged with a tap.
    static func make(_ engine: Engine) async -> Glance? {
        guard let t: TodayView = await engine.ask({ $0.today(day: 0, like: -1) }), let h: HabitsView = await engine.ask({ $0.habits() }) else { return nil }
        let rows = t.rows.filter { $0.value != nil }.prefix(3).map { r in
            Row(key: r.key, label: r.label, value: r.text, reading: r.tag ?? "", days: r.strip.dots.map { Double(r.strip.x($0.v)) }, today: r.strip.at.map { Double(r.strip.x($0)) },
                box: r.strip.box.map { b in [b.low, b.q1, b.mid, b.q3, b.high].map { Double(r.strip.x($0)) } })
        }
        let quick = h.rows.filter { $0.how == .amount || $0.how == .done }.map { Quick(key: $0.key, label: $0.label, symbol: symbol($0.key), step: $0.how == .amount ? $0.step : 1, text: $0.today == nil ? "" : $0.how == .done ? "Done" : $0.text, done: ($0.today ?? 0) > 0) }
        return Glance(day: t.day.date, headline: t.headline, rows: Array(rows), quick: quick)
    }

    static func symbol(_ key: String) -> String {
        ["water.ml": "drop", "caffeine.mg": "cup.and.saucer", "reading.minutes": "book", "mindful.minutes": "leaf", "alcohol.drinks": "wineglass", "smoking.count": "smoke", "weight.kg": "scalemass",
         "mood": "face.smiling", "energy.felt": "bolt", "stress.felt": "wind", "cycle.flow": "calendar", "steps": "figure.walk", "exercise.minutes": "figure.run"][key] ?? "circle"
    }
}
