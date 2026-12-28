import Foundation
import Observation
import UIKit
import WidgetKit

/// What every screen shares. The engine works off the main thread; each screen asks it for its own picture.
@MainActor @Observable
final class AppModel {
    static let shared: AppModel = {
        #if DEBUG
        Fixtures.startOver()
        #endif
        return AppModel()
    }()

    private(set) var ready = false
    private(set) var started = UserDefaults.standard.bool(forKey: "started")
    private(set) var sample = false
    private(set) var making = false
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
    /// Something to know that no screen shows by itself.
    var notice: String?
    private(set) var healthStopped = false
    /// Reminders are on and the iPhone does not allow them.
    private(set) var mute = false
    /// The room a reminder leads to.
    var wanted: Int?

    private let engine = Engine.shared
    private var opened = false
    private var running: Task<Void, Never>?
    private var fading: Task<Void, Never>?

    // MARK: Opening and syncing

    func open() async {
        guard !opened else { return }
        opened = true; await openRecord()
        if !started { await engine.prepareSample() }
        await show()
        if healthAsked { await engine.askIfNew(); listen() }
        #if DEBUG
        switch Fixtures.journey {
        case "health": do { try await Fixtures.fillHealth() } catch { say("Fixture: \(error.localizedDescription)") }; await connectHealth()
        case "sample": await enterSample()
        default: break
        }
        #endif
    }

    /// True when the record can't be opened though the iPhone is unlocked.
    private(set) var stuck = false

    func openRecord() async {
        ready = await engine.open(); stuck = !ready && UIApplication.shared.isProtectedDataAvailable
        // Settings move to a new iPhone and the record does not. It begins at the beginning, where a backup can be restored.
        let new = await engine.isNew
        if ready, started, new { started = false; healthAsked = false; for k in ["started", "health", "synced"] { UserDefaults.standard.removeObject(forKey: k) }; lastSync = nil; Backup.stop() }
        // Killed between a restore and its last step: the record is there, so it opens.
        if ready, !started, !(await engine.empty) { begin() }
    }

    func listen() { let on = healthAsked; Task { await engine.listen(on) { await AppModel.shared.sync() } } }
    /// iOS wants the time back.
    func halt() async { await engine.halt() }

    /// One sync at a time; asking while one runs waits for that one. [again] looks once more after it, for what it was too early to see.
    func sync(again: Bool = false) async {
        guard started else { return }
        if !ready { await openRecord() }
        guard ready else { return }
        if let r = running { await r.value; if !again { return } }
        if let r = running { return await r.value }
        // Behind a locked screen Health keeps its readings to itself.
        let asked = healthAsked, health = asked && UIApplication.shared.isProtectedDataAvailable
        let job = Task {
            let read = await engine.sync(health: health) { await AppModel.shared.show() }
            if read, health == asked { lastSync = .now; UserDefaults.standard.set(lastSync, forKey: "synced") }
            // A backup takes a while, so what came in is shown before it.
            await show(); await engine.backUp(always: false)
            // Before anyone who waited goes on, so the next look can start.
            running = nil; syncing = false
        }
        running = job; syncing = true
        await job.value
        if healthAsked { healthSince = await engine.firstAllowed() }
        await show()
    }

    /// Back in the app, or a new day: today is today at once, then what is new comes in.
    func comeBack() async { NSTimeZone.resetSystemTimeZone(); if ready { await show() }; await sync(again: true) }

    private func show() async {
        await engine.takeTaps()
        sample = await engine.sample; empty = await engine.empty; healthStopped = await engine.healthStopped; backup = Backup.state
        turn += 1
        if !sample {
            await Glance.make(engine)?.write()
            WidgetCenter.shared.reloadAllTimelines(); EbbflowShortcuts.updateAppShortcutParameters()
            mute = !(await Reminders.plan(engine.ask { $0.reminders() } ?? []))
        }
    }

    private func begin() { started = true; UserDefaults.standard.set(true, forKey: "started") }

    func connectHealth() async {
        guard HealthReader.available else { return }
        do { try await engine.askHealth() } catch { return }
        healthAsked = true; UserDefaults.standard.set(true, forKey: "health")
        begin(); listen()
        forgetUndo(); await engine.leaveSample(); if !(await engine.resumeHealth()) { full() }
        await sync(again: true)
    }

    private func full() { say("Not saved. Is the iPhone full?") }
    /// Once the sheet or the welcome it comes from has gone: an alert under a sheet is never shown.
    private func say(_ text: String) { Task { try? await Task.sleep(for: .seconds(1)); notice = text } }
    /// An undo belongs to the record it was made in.
    private func forgetUndo() { fading?.cancel(); undoable = nil }

    func enterSample() async { forgetUndo(); making = true; await engine.enterSample(); making = false; begin(); await show() }
    func leaveSample() async { forgetUndo(); await engine.leaveSample(); await show(); if healthAsked { await sync() } }

    // MARK: Asking and telling

    func ask<T: Decodable & Sendable>(_ read: @escaping @Sendable (Book) -> String?) async -> T? { await engine.ask(read) }

    /// A few of the engine's own words.
    func words(_ read: @escaping @Sendable (Book) -> String?) async -> String? { await engine.words(read) }

    /// Does something the person asked for. With [name], it can be undone for eight seconds.
    func tell(_ name: String? = nil, _ work: @escaping @Sendable (Book) -> Void) async {
        let kept = await engine.tell(work); await show()
        fading?.cancel(); undoable = kept ? name : nil
        if !kept { full(); return }
        if let name {
            UIAccessibility.post(notification: .announcement, argument: name)
            // Finding a button by ear or by switch takes longer than by eye.
            let wait = UIAccessibility.isVoiceOverRunning || UIAccessibility.isSwitchControlRunning ? 30 : 8
            fading = Task { try? await Task.sleep(for: .seconds(wait)); if !Task.isCancelled { undoable = nil } }
        }
    }

    func undo() async { forgetUndo(); if !(await engine.undo()) { full() }; await show() }

    /// A sensitive signal is asked of Health only here, at the moment it is switched on.
    func choose(_ s: SignalRow, _ on: Bool) async {
        await tell { $0.choose(key: s.key, on: on) }
        guard s.sensitive, !sample else { return }
        if !on { await engine.halt() }
        if healthAsked { if on { try? await engine.askHealth() }; listen() }
        await sync(again: true)
    }

    func drop(_ s: SignalRow) async { forgetUndo(); if !(await engine.drop(s.key)) { full() }; await show() }

    func stopHealth() async { forgetUndo(); if await engine.stopHealth() { healthAsked = false; UserDefaults.standard.set(false, forKey: "health"); listen() } else { full() }; await show() }
    /// A source only another phone has, or Focus.
    func use(_ src: String, _ on: Bool) async { forgetUndo(); if !(await engine.tell { if on { $0.resume(src: src) } else { $0.stop(src: src) } }) { full() }; await show() }

    /// Asks the iPhone for reminders, and says so when it was told no.
    func mayRemind() async -> Bool {
        if sample { return true }
        if await Reminders.allowed() { return true }
        say("Notifications are off for Ebbflow in the iPhone's settings."); return false
    }
    /// Asks for what restored reminders need. Told no before, only the iPhone's settings can change it.
    func unmute() async {
        if await Reminders.allowed() { await show() } else if let u = URL(string: UIApplication.openNotificationSettingsURLString) { await UIApplication.shared.open(u) }
    }
    func reads() async -> [String] { await engine.reads }
    func readAgain() async { await engine.readAgain(); await sync(again: true) }

    // MARK: Export, restore, backup, delete

    func export() async -> URL? { await engine.export() }
    func look(_ u: URL, _ pass: String?) async -> Found { await engine.look(u, pass) }
    func restore(_ u: URL, _ pass: String?) async -> Bool {
        forgetUndo()
        let r = await engine.restore(u, pass)
        if r.ok {
            begin()
            let off = await engine.healthStopped
            if off { healthAsked = false; UserDefaults.standard.set(false, forKey: "health") }
            let hidden = r.hidden.isEmpty ? nil : "\(r.hidden.formatted(.list(type: .and))): off here, so hidden. See Sensitive.", stopped = r.stopped.isEmpty ? nil : "\(r.stopped.formatted(.list(type: .and))): still stopped. See Sources."
            let words = [hidden, stopped].compactMap { $0 }.joined(separator: "\n")
            if !words.isEmpty { say(words) }
        }
        await show()
        if r.ok { Task { if healthAsked { await engine.askIfNew() }; listen(); await sync(again: true) } }
        return r.ok
    }

    /// Nil when backups now go to [u], or what is wrong with it.
    func startBackup(_ u: URL, _ pass: String) async -> String? {
        do { try Backup.start(u, pass) } catch { return (error as? Trouble)?.says ?? "Pick another folder" }
        await backUp()
        return backup.problem
    }
    func backUp() async { await engine.backUp(always: true); backup = Backup.state }
    func stopBackup() { Backup.stop(); backup = Backup.state }

    /// The app's own memory goes first, so being cut short can't bring Health back in by itself.
    func deleteEverything() async {
        forgetUndo(); await engine.halt()
        for k in ["started", "health", "synced"] { UserDefaults.standard.removeObject(forKey: k) }
        started = false; healthAsked = false; lastSync = nil; listen()
        Backup.stop(); Inbox.empty(); FocusLog.empty(); Glance.erase(); Reminders.clear()
        if !(await engine.deleteEverything()) { say("Not everything could be deleted. Delete the app to be sure.") }
        await openRecord(); await show()
    }
}

struct BackupState: Equatable { var on = false, folder: String?, last: Date?, problem: String? }

extension Glance {
    /// What the widgets show: the first measures, and what can be logged with a tap.
    static func make(_ engine: Engine) async -> Glance? {
        guard let t: TodayView = await engine.ask({ $0.today(day: 0, like: -1) }), let h: HabitsView = await engine.ask({ $0.habits(back: 0) }) else { return nil }
        // Others can read along on a home screen.
        let inside = await engine.inside
        let rows = t.rows.filter { $0.value != nil && !inside.contains($0.key) }.prefix(6).map { r in
            Row(key: r.key, label: r.label, value: r.text, reading: r.tag ?? "", days: r.strip.dots.map { Double(r.strip.x($0.v)) }, today: r.strip.at.map { Double(r.strip.x($0)) },
                box: r.strip.box.map { b in [b.low, b.q1, b.mid, b.q3, b.high].map { Double(r.strip.x($0)) } })
        }
        let quick = h.rows.filter { ($0.how == .amount || $0.how == .done) && !$0.typed && !inside.contains($0.key) }.map { Quick(key: $0.key, label: $0.label, symbol: symbol($0.key), step: $0.how == .amount ? $0.step : 1, text: $0.today == nil ? "" : $0.how == .done ? "Done" : $0.text, done: ($0.today ?? 0) > 0) }
        return Glance(day: t.day.date, headline: t.outside, rows: Array(rows), quick: quick)
    }

    static func symbol(_ key: String) -> String {
        ["water.ml": "drop", "caffeine.mg": "cup.and.saucer", "reading.minutes": "book", "mindful.minutes": "leaf", "alcohol.drinks": "wineglass", "smoking.count": "smoke", "weight.kg": "scalemass",
         "mood": "face.smiling", "energy.felt": "bolt", "stress.felt": "wind", "cycle.flow": "calendar", "steps": "figure.walk", "exercise.minutes": "figure.run"][key] ?? "circle"
    }
}
