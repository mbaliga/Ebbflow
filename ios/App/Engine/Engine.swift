import EbbflowCore
import Foundation

/// The desk by a name of this app's own. Other files must not import the engine: it has a type called Observation, and SwiftUI's own code looks for a module of that name.
typealias Book = Desk

/// The one door to the shared engine. Its calls block and must come one at a time, so they run on a queue of their own.
actor Engine {
    static let shared = Engine()
    private let queue = DispatchSerialQueue(label: "ebbflow.engine", qos: .userInitiated)
    nonisolated var unownedExecutor: UnownedSerialExecutor { queue.asUnownedSerialExecutor() }

    private var record: Desk?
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
        do {
            var folder = Self.folder
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            // Apple keeps health information out of iCloud, and an iPhone's own backup may go there.
            var away = URLResourceValues(); away.isExcludedFromBackup = true
            try folder.setResourceValues(away)
            Desk.companion.clock24(on: Clock.h24)
            record = try Desk.companion.open(path: folder.appendingPathComponent("ebbflow.sqlite").path, version: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
            return true
        } catch { return false }
    }

    // MARK: Asking and telling

    func ask<T: Decodable>(_ read: @Sendable (Desk) -> String?) -> T? {
        guard let desk, let text = read(desk) else { return nil }
        do { return try answers.decode(T.self, from: Data(text.utf8)) } catch { assertionFailure("\(T.self): \(error)"); return nil }
    }

    func words(_ read: @Sendable (Desk) -> String?) -> String? { desk.flatMap(read) }
    func tell(_ work: @Sendable (Desk) -> Void) { if let desk { work(desk) } }
    func undo() { desk?.undo() }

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

    private var watched: Set<String> = []
    func listen(_ changed: @escaping @Sendable () async -> Void) {
        let new = allowed.filter { !watched.contains($0.id) }
        watched.formUnion(new.map(\.id)); reader.watch(new, changed)
    }

    /// Goes up when Health is stopped or a kind is switched off, so a sync that is still reading writes nothing more.
    private var turn = 0
    private var reading = 0

    func sync(health: Bool, partly: @Sendable () async -> Void) async {
        guard self.open(), let record else { return }
        reading = turn
        for l in Inbox.waiting() { record.log(key: l.key, value: l.value, at: l.at.ms); Inbox.done(l) }
        let events = FocusLog.events()
        if let first = events.first {
            let b = Batch(); for s in FocusLog.spans(events, now: .now) { b.span(from: s.lowerBound.ms, until: s.upperBound.ms) }
            record.focus(batch: b, from: first.at.ms); FocusLog.forget(before: .now.addingTimeInterval(-3 * 86_400))
        }
        if health, HealthReader.available {
            let types = allowed
            for t in types { try? await recent(t, record) }
            record.settle()
            await partly()
            await history(types, record)
        }
        record.settle()
    }

    private static let day = 86_400.0

    private func keep(_ record: Desk, _ name: String, _ text: String) throws {
        guard reading == turn else { throw CancellationError() }
        record.keep(name: name, text: text)
    }

    /// Everything new since the last look, however long ago that was, and the last two days again, because their readings still grow.
    /// What is new but older than three months is left to the walk through older days.
    private func recent(_ t: HealthTypes, _ record: Desk) async throws {
        let name = "hk.mark.\(t.id)", near = Date.now.addingTimeInterval(-90 * Self.day)
        if let text = record.note(name: name), let mark = Data(base64Encoded: text) {
            let s = try await reader.since(t, mark)
            let changed = min(s.from ?? Date.now, s.all ? Date.now.addingTimeInterval(-30 * Self.day) : Date.now)
            try await read(t, from: max(near, min(changed, Date.now.addingTimeInterval(-2 * Self.day))), until: .now, record, gone: s.all)
            if changed < near { try keep(record, "hk.back.\(t.id)", String(start(near, t).ms)) }
            try keep(record, name, s.mark.base64EncodedString())
        } else {
            let mark = try await reader.mark(t)
            try await read(t, from: near, until: .now, record)
            try keep(record, "hk.back.\(t.id)", String(start(near, t).ms)); try keep(record, name, mark.base64EncodedString())
        }
    }

    /// Older days, two months of everything at a time, until a year without a reading or ten years back.
    /// Each two months are settled before the next, so a screen never waits long, and it carries on next time if it is cut short.
    private func history(_ types: [HealthTypes], _ record: Desk) async {
        struct Back { var type: HealthTypes, until: Date, bare = 0 }
        func name(_ t: HealthTypes) -> String { "hk.back.\(t.id)" }
        var left = types.compactMap { t in record.note(name: name(t)).flatMap { Int64($0) }.map { Back(type: t, until: Date(ms: $0)) } }
        while !left.isEmpty, !Task.isCancelled, reading == turn {
            var next: [Back] = []
            for b in left {
                let from = start(b.until.addingTimeInterval(-61 * Self.day), b.type)
                // What cannot be read now is tried again another time.
                guard let n = try? await read(b.type, from: from, until: b.until, record) else { continue }
                next.append(Back(type: b.type, until: from, bare: n == 0 ? b.bare + 1 : 0))
            }
            record.settle()
            guard reading == turn else { return }
            left = next.filter { b in
                let more = b.bare < 6 && b.until > .now.addingTimeInterval(-3650 * Self.day)
                record.keep(name: name(b.type), text: more ? String(b.until.ms) : "done")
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
            if batch.size > 0 || gone { record.follow(batch: batch, from: a.ms, until: b.ms, owns: t.key) }
            n += Int(batch.size); a = b
        }
        return n
    }

    /// Looks through all of Health again, for an app that has just brought old readings in.
    func readAgain() { HealthTypes.all.forEach(unmark) }
    private func unmark(_ t: HealthTypes) { record?.keep(name: "hk.mark.\(t.id)", text: nil); record?.keep(name: "hk.back.\(t.id)", text: nil) }
    func firstAllowed() async -> Date? { await reader.firstAllowed(allowed) }

    /// Stops for good: nothing from Health stays, and reading it again starts from the beginning.
    func forgetHealth() { turn += 1; record?.forgetHealth(key: nil); readAgain() }
    /// A sensitive kind that was switched off. Health still has it, for when it is switched on again.
    func forget(_ key: String) { turn += 1; for t in HealthTypes.all where t.key == key && t.sensitive { record?.forgetHealth(key: key); unmark(t) } }

    // MARK: Taking it along, and taking it away

    func export() -> URL? {
        let to = FileManager.default.temporaryDirectory.appendingPathComponent("ebbflow-\(Date.now.formatted(.iso8601.year().month().day())).zip")
        do { try record?.export(path: to.path, pass: nil); return to } catch { try? FileManager.default.removeItem(at: to); return nil }
    }

    func look(_ file: URL, _ pass: String?) -> Found {
        inside(file) { record?.check(path: file.path, pass: pass) }.flatMap { try? answers.decode(Found.self, from: Data($0.utf8)) } ?? Found(state: "bad", readings: 0, dates: "")
    }

    func restore(_ file: URL, _ pass: String?) -> Bool { inside(file) { do { try record?.restore(path: file.path, pass: pass); return true } catch { return false } } }

    private func inside<T>(_ file: URL, _ work: () -> T) -> T {
        let ours = file.startAccessingSecurityScopedResource(); defer { if ours { file.stopAccessingSecurityScopedResource() } }
        return work()
    }

    func backUp(always: Bool) {
        guard Backup.state.on, always || Backup.due, open(), let record else { return }
        Backup.run(write: { to, pass in try record.export(path: to.path, pass: pass) }, check: { made, pass in
            let f = try JSONDecoder().decode(Found.self, from: Data(record.check(path: made.path, pass: pass).utf8))
            if f.state != "ok" { throw Trouble("The last backup failed") }
        })
    }

    func deleteEverything() { turn += 1; made = nil; record?.deleteEverything() }
}

extension Date {
    var ms: Int64 { Int64((timeIntervalSince1970 * 1000).rounded()) }
    init(ms: Int64) { self.init(timeIntervalSince1970: Double(ms) / 1000) }
}
