import EbbflowCore
import Foundation
import HealthKit

/// The desk by a name of this app's own. Other files must not import the engine: it has a type called Observation, and SwiftUI's own code looks for a module of that name.
typealias Book = Desk

/// The one door to the shared engine. Its calls block and must come one at a time, so they run on a queue of their own.
actor Engine {
    static let shared = Engine()
    private let queue = DispatchSerialQueue(label: "ebbflow.engine", qos: .userInitiated)
    nonisolated var unownedExecutor: UnownedSerialExecutor { queue.asUnownedSerialExecutor() }

    private var record: Desk?
    /// The file was made just now: a first start, or a new iPhone, where the settings came along and the record did not.
    private(set) var isNew = false
    private var made: Desk?
    private let reader = HealthReader()
    private let answers = JSONDecoder()

    /// The record, or the sample while someone looks around in it.
    private var desk: Desk? { made ?? record }
    var sample: Bool { made != nil }
    var empty: Bool { record?.empty ?? true }

    // MARK: Opening

    static var folder: URL { FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("record", isDirectory: true) }

    /// False when the iPhone has not been unlocked since it started: the record cannot be read then.
    @discardableResult func open() -> Bool {
        if record != nil { return true }
        let file = Self.folder.appendingPathComponent("ebbflow.sqlite").path, made = !FileManager.default.fileExists(atPath: file)
        do {
            var folder = Self.folder
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            // Apple keeps health information out of iCloud, and an iPhone's own backup may go there.
            var away = URLResourceValues(); away.isExcludedFromBackup = true
            try folder.setResourceValues(away)
            Desk.companion.clock24(on: Clock.h24)
            record = try Desk.companion.open(path: file, version: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
            isNew = made; sweep()
            return true
        } catch {
            // Half a new file must not pass for a record that was there.
            if made { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: file + end) } }
            return false
        }
    }

    // MARK: Asking and telling

    func ask<T: Decodable>(_ read: @Sendable (Desk) -> String?) -> T? {
        guard let desk, let text = read(desk) else { return nil }
        do { return try answers.decode(T.self, from: Data(text.utf8)) } catch { assertionFailure("\(T.self): \(error)"); return nil }
    }

    func words(_ read: @Sendable (Desk) -> String?) -> String? { desk.flatMap(read) }
    /// False when it could not be written down.
    @discardableResult func tell(_ work: @Sendable (Desk) -> Void) -> Bool { guard let desk else { return false }; work(desk); return !desk.takeMissed() }
    @discardableResult func undo() -> Bool { tell { $0.undo() } }

    /// The made-up days take a few seconds to make, so they are begun while the welcome is being read.
    private struct Made: @unchecked Sendable { let desk: Desk }
    private var making: Task<Made, Never>?
    func prepareSample() { if made == nil, making == nil { making = Task.detached(priority: .utility) { Made(desk: Desk.companion.sample()) } } }
    func enterSample() async {
        prepareSample()
        let ready = await making?.value
        if let ready { made = ready.desk }
        making = nil
    }
    func leaveSample() { made = nil; making = nil }

    // MARK: Bringing readings in

    /// A sensitive kind is asked for only once the person turned it on.
    private var allowed: [HealthTypes] { let open = Set(record?.opened() ?? []); return HealthTypes.all.filter { !$0.sensitive || open.contains($0.key) } }
    func askHealth() async throws { try await reader.ask(allowed) }

    /// Asks for what is on and was never asked for: a restored signal, or a kind this version is the first to read.
    func askIfNew() async { let types = allowed; if await reader.unasked(types) { try? await reader.ask(types) } }

    private var watched: [String: (HealthTypes, HKObserverQuery)] = [:]
    /// Health wakes the app for what is on, and for nothing else.
    func listen(_ on: Bool, _ changed: @escaping @Sendable () async -> Void) {
        let want = on ? allowed : [], ids = Set(want.map(\.id))
        for (id, w) in watched where !ids.contains(id) { reader.unwatch(w.0, w.1); watched[id] = nil }
        for t in want where watched[t.id] == nil { watched[t.id] = (t, reader.watch(t, changed)) }
    }

    /// Goes up when Health is stopped, a kind is switched off or the record goes, so a sync that is still reading writes nothing more.
    private var turn = 0
    private var reading = 0

    /// What was logged on a widget or by voice. What can't be written now, on a full iPhone, waits.
    func takeTaps() {
        guard let record else { return }
        for l in Inbox.waiting() { do { try record.tap(key: l.key, value: l.value, at: l.at.ms); Inbox.done(l) } catch { break } }
    }

    /// False when Health was asked and could not be read. What was read is worked out [partly] on the way, last night before last year.
    @discardableResult func sync(health: Bool, partly: @Sendable () async -> Void) async -> Bool {
        guard self.open(), let record else { return false }
        reading = turn; takeTaps()
        // While Focus is stopped its stretches wait in the log, and come in when it is read again.
        let events = FocusLog.events()
        if let first = events.first, !record.focusStopped {
            let b = Batch(); for s in FocusLog.spans(events, now: .now) { b.span(from: s.lowerBound.ms, until: s.upperBound.ms) }
            do { try record.focus(batch: b, from: first.at.ms); FocusLog.forget(before: .now.addingTimeInterval(-3 * 86_400)) } catch {}
        }
        var read = !health
        if health, HealthReader.available, !record.healthStopped {
            let types = allowed
            var fresh: [(HealthTypes, Data)] = []
            // The last days of every kind first: somebody who looks in for ten seconds wants last night.
            for t in types where reading == turn { do { if let mark = try await recent(t, record) { fresh.append((t, mark)) }; read = true } catch { continue } }
            guard reading == turn else { return false }
            do {
                if read { try record.readUntilNow() }
                if !fresh.isEmpty { try record.settle(); record.halfway = true; await partly(); record.halfway = false }
                // Heart rate is the most to read, so it comes last.
                for (t, mark) in fresh.sorted(by: { $0.0.shape != .heart && $1.0.shape == .heart }) where reading == turn { try? await quarter(t, mark, record) }
                guard reading == turn else { return false }
                try record.settle()
                if types.contains(where: { record.note(name: "hk.back.\($0.id)").map { $0 != "done" } ?? false }) { await partly(); if reading == turn { try await history(types, record) } }
            } catch { return false }
        }
        guard reading == turn else { return false }
        do { try record.settle() } catch { return false }
        return read
    }

    private static let day = 86_400.0
    private static func ago(_ days: Double) -> Date { .now.addingTimeInterval(-days * day) }

    private func keep(_ record: Desk, _ name: String, _ text: String) throws {
        guard reading == turn else { throw CancellationError() }
        try record.keep(name: name, text: text)
    }

    /// Everything new since the last look, however long ago that was, and the last two days again, because their readings still grow.
    /// What is new but older than three months is left to the walk through older days. A kind that was never read gives back where Health stands now.
    private func recent(_ t: HealthTypes, _ record: Desk) async throws -> Data? {
        let name = "hk.mark.\(t.id)", near = Self.ago(90), any = "hk.any.\(t.id)"
        // Health answers a kind it may not tell with nothing. Once it tells, that kind is read from the start.
        if record.note(name: any) == nil, (try await reader.oldest(t)) != nil { guard reading == turn else { throw CancellationError() }; unmark(t); try keep(record, any, "1") }
        guard let text = record.note(name: name), let mark = Data(base64Encoded: text) else {
            let mark = try await reader.mark(t)
            try await read(t, from: Self.ago(2), until: .now, record)
            return mark
        }
        let s = try await reader.since(t, mark)
        guard reading == turn else { throw CancellationError() }
        // Health says that a reading is gone, not when it was from. A month back, or all the time nobody looked.
        let last = record.note(name: "hk.at.\(t.id)").flatMap { Int64($0) }.map { Date(ms: $0) } ?? .now
        let changed = min(s.from ?? Date.now, s.all ? min(Self.ago(30), last.addingTimeInterval(-2 * Self.day)) : Date.now)
        try await read(t, from: max(near, min(changed, Self.ago(2))), until: .now, record, gone: s.all)
        if changed < near { try keep(record, "hk.back.\(t.id)", String(start(near, t).ms)) }
        try keep(record, name, s.mark.base64EncodedString()); try keep(record, "hk.at.\(t.id)", String(Date.now.ms))
        return nil
    }

    /// The three months of a kind that is read for the first time. From here on only what changed since [mark] is.
    private func quarter(_ t: HealthTypes, _ mark: Data, _ record: Desk) async throws {
        let near = Self.ago(90)
        try await read(t, from: near, until: .now, record)
        try keep(record, "hk.back.\(t.id)", String(start(near, t).ms)); try keep(record, "hk.mark.\(t.id)", mark.base64EncodedString()); try keep(record, "hk.at.\(t.id)", String(Date.now.ms))
    }

    /// Older days, two months of everything at a time, as far as Health goes and ten years at most.
    /// Each two months are settled before the next, so a screen never waits long, and it carries on next time if it is cut short.
    private func history(_ types: [HealthTypes], _ record: Desk) async throws {
        struct Back { var type: HealthTypes, until: Date, end: Date }
        func name(_ t: HealthTypes) -> String { "hk.back.\(t.id)" }
        var left: [Back] = []
        for t in types {
            guard reading == turn else { return }
            guard let ms = record.note(name: name(t)).flatMap({ Int64($0) }) else { continue }
            // Not told this time is not the same as nothing there: that kind waits for the next look.
            let first: Date?
            do { first = try await reader.oldest(t) } catch { continue }
            left.append(Back(type: t, until: Date(ms: ms), end: max(Self.ago(3650), first ?? .now)))
        }
        while !left.isEmpty, !Task.isCancelled, reading == turn {
            var next: [Back] = []
            for b in left {
                let from = start(b.until.addingTimeInterval(-61 * Self.day), b.type)
                // What cannot be read now is tried again another time.
                guard (try? await read(b.type, from: from, until: b.until, record)) != nil else { continue }
                next.append(Back(type: b.type, until: from, end: b.end))
            }
            guard reading == turn else { return }
            try record.settle()
            left = try next.filter { b in
                let more = b.until > b.end
                try record.keep(name: name(b.type), text: more ? String(b.until.ms) : "done")
                return more
            }
            await Task.yield()
        }
    }

    /// A night belongs to one piece, so sleep is cut at noon and everything else at midnight.
    private func start(_ d: Date, _ t: HealthTypes) -> Date {
        let midnight = Calendar.current.startOfDay(for: d)
        return t.shape == .sleep ? Calendar.current.date(bySettingHour: 12, minute: 0, second: 0, of: midnight.addingTimeInterval(-Self.day / 2)) ?? midnight : midnight
    }

    /// Health answers with nothing both when there is nothing and when it may not say. So nothing takes readings away only when Health says that some are [gone];
    /// otherwise a restored backup would lose what this iPhone's Health does not have.
    @discardableResult private func read(_ t: HealthTypes, from: Date, until: Date, _ record: Desk, gone: Bool = false) async throws -> Int {
        // A watch writes heart rate every few seconds in a workout, so those come ten days at a time.
        let step = t.shape == .heart || t.shape == .amount ? 10.0 : 61.0, old = Date.now.addingTimeInterval(-100 * Self.day)
        var a = start(from, t), n = 0
        while a < until {
            let b = min(start(a.addingTimeInterval((step + 0.6) * Self.day), t), until), batch = Batch()
            switch try await reader.read(t, from: a, until: b, coarse: a < old) {
            case .readings(let rows): for r in rows { batch.reading(key: r.key, at: r.at.ms, until: r.until?.ms ?? 0, value: r.value, unit: r.unit, span: r.kind.rawValue, app: r.origin.app, appName: r.origin.appName, device: r.origin.device ?? "", kind: r.origin.kind, zone: r.zone, algo: r.algo) }
            case .nights(let nights): for x in nights {
                batch.night(from: x.from.ms, until: x.until.ms, app: x.origin.app, appName: x.origin.appName, device: x.origin.device ?? "", kind: x.origin.kind, zone: x.zone)
                for p in x.parts { batch.stage(from: p.from.ms, until: p.until.ms, stage: p.stage.rawValue) }
            }
            }
            // Stopped, or switched off, while Health was answering.
            guard reading == turn else { throw CancellationError() }
            // Days this long ago are kept in quarter hours.
            let coarse = a < old && t.shape == .amount && !t.coarse
            if batch.size > 0 || gone { try record.follow(batch: batch, from: a.ms, until: b.ms, owns: t.key, coarse: coarse) }
            n += Int(batch.size); a = b
        }
        return n
    }

    /// Looks through all of Health again, for an app that has just brought old readings in.
    func readAgain() { turn += 1; HealthTypes.all.forEach(unmark) }
    private func unmark(_ t: HealthTypes) { for n in ["mark", "back", "at", "any"] { try? record?.keep(name: "hk.\(n).\(t.id)", text: nil) } }
    func firstAllowed() async -> Date? { await reader.firstAllowed(allowed) }

    /// A sync under way writes nothing more: what it was asked for is no longer wanted.
    func halt() { turn += 1 }
    var healthStopped: Bool { record?.healthStopped ?? false }
    /// Health is not read, and what it said is hidden, until it is read again: then all of it is back, and so is what is new since.
    /// False when that could not be written down.
    func stopHealth() -> Bool { turn += 1; record?.stop(src: Batch.companion.SRC); return !(record?.takeMissed() ?? false) }
    func resumeHealth() -> Bool { record?.resume(src: Batch.companion.SRC); return !(record?.takeMissed() ?? false) }
    /// Deletes what is kept of a sensitive signal that is off. On again, it is read from the start.
    func drop(_ key: String) -> Bool { let kept = tell { $0.dropKept(key: key) }; if made == nil { HealthTypes.all.filter { $0.key == key }.forEach(unmark) }; return kept }
    /// What is read from Health, in words.
    var reads: [String] { allowed.map(\.name) }
    /// What stays out of sight outside the app.
    var inside: Set<String> { Set(desk?.inside ?? []) }

    // MARK: Taking it along, and taking it away

    func export() -> URL? {
        let to = FileManager.default.temporaryDirectory.appendingPathComponent("ebbflow-\(Date.now.formatted(.iso8601.year().month().day())).zip")
        do { try record?.export(path: to.path, pass: nil); return to } catch { try? FileManager.default.removeItem(at: to); return nil }
    }

    func look(_ file: URL, _ pass: String?) -> Found {
        inside(file) { record?.check(path: file.path, pass: pass) }.flatMap { try? answers.decode(Found.self, from: Data($0.utf8)) } ?? Found(state: "bad", readings: 0, dates: "")
    }

    /// All of the file or none of it. Health is looked through again afterwards: what the file brought may be older than what is there now.
    func restore(_ file: URL, _ pass: String?) -> Restored {
        turn += 1
        let r = inside(file) { record?.restore(path: file.path, pass: pass) }.flatMap { try? answers.decode(Restored.self, from: Data($0.utf8)) } ?? Restored(ok: false, hidden: [], stopped: [])
        if r.ok { readAgain() }
        return r
    }

    private func inside<T>(_ file: URL, _ work: () -> T) -> T {
        let ours = file.startAccessingSecurityScopedResource(); defer { if ours { file.stopAccessingSecurityScopedResource() } }
        return work()
    }

    func backUp(always: Bool) {
        guard Backup.state.on, always || Backup.due, open(), let record else { return }
        let id = record.note(name: "backup.id") ?? { let new = String(UUID().uuidString.prefix(6)).lowercased(); try? record.keep(name: "backup.id", text: new); return new }()
        Backup.run(id, write: { to, pass in try record.export(path: to.path, pass: pass) }, check: { made, pass in
            let f = try JSONDecoder().decode(Found.self, from: Data(record.check(path: made.path, pass: pass).utf8))
            if f.state != "ok" { throw Trouble("The last backup failed") }
        })
    }

    /// The file itself goes: rows that are only deleted inside it can still be found there, and a full iPhone could not even do that.
    func deleteEverything() -> Bool {
        turn += 1; made = nil; making = nil; record?.close(); record = nil; sweep()
        do { if FileManager.default.fileExists(atPath: Self.folder.path) { try FileManager.default.removeItem(at: Self.folder) } } catch { open(); return false }
        return open()
    }

    /// Exports that were made to be saved or sent, and are done with.
    private func sweep() {
        let tmp = FileManager.default.temporaryDirectory
        for f in (try? FileManager.default.contentsOfDirectory(at: tmp, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasPrefix("ebbflow-") || f.lastPathComponent == "backup.age" { try? FileManager.default.removeItem(at: f) }
    }
}

extension Date {
    var ms: Int64 { Int64((timeIntervalSince1970 * 1000).rounded()) }
    init(ms: Int64) { self.init(timeIntervalSince1970: Double(ms) / 1000) }
}
