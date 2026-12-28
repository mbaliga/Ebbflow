import Foundation
import HealthKit

/// Reads Health. Read only: Ebbflow never writes to it, and nothing is added up or left out here.
/// Which device is believed for which stretch is the engine's work, where the person can see why.
struct HealthReader {
    let store = HKHealthStore()

    static var available: Bool { HKHealthStore.isHealthDataAvailable() }

    func ask(_ types: [HealthTypes]) async throws {
        try await store.requestAuthorization(toShare: [], read: Set(types.map(\.sampleType)))
    }

    /// True when Health would show its sheet: something here has never been asked for.
    func unasked(_ types: [HealthTypes]) async -> Bool {
        (try? await store.statusForAuthorizationRequest(toShare: [], read: Set(types.map(\.sampleType)))) == .shouldRequest
    }

    // MARK: What changed

    struct Since { var mark: Data; var from: Date?; var all: Bool }

    /// Where Health stands now. Taken before reading, so what changes meanwhile is seen next time.
    func mark(_ t: HealthTypes) async throws -> Data {
        let r = try await HKAnchoredObjectQueryDescriptor(predicates: [.sample(type: t.sampleType, predicate: HKQuery.predicateForSamples(withStart: .now, end: nil))], anchor: nil).result(for: store)
        return try encode(r.newAnchor)
    }

    /// When the oldest reading of this kind is from. Nil when there is none, or Health may not tell.
    func oldest(_ t: HealthTypes) async throws -> Date? {
        try await HKSampleQueryDescriptor(predicates: [.sample(type: t.sampleType)], sortDescriptors: [SortDescriptor(\.startDate)], limit: 1).result(for: store).first?.startDate
    }

    /// The earliest reading that was added since [mark], and whether one was deleted: Health says that a reading is gone, not when it was.
    func since(_ t: HealthTypes, _ mark: Data) async throws -> Since {
        guard var anchor = try NSKeyedUnarchiver.unarchivedObject(ofClass: HKQueryAnchor.self, from: mark) else { throw CocoaError(.coderReadCorrupt) }
        var out = Since(mark: mark, from: nil, all: false)
        while true {
            let r = try await HKAnchoredObjectQueryDescriptor(predicates: [.sample(type: t.sampleType)], anchor: anchor, limit: 5000).result(for: store)
            out.from = ([out.from] + r.addedSamples.map(\.startDate)).compactMap { $0 }.min()
            out.all = out.all || !r.deletedObjects.isEmpty
            anchor = r.newAnchor; out.mark = try encode(anchor)
            if r.addedSamples.count + r.deletedObjects.count < 5000 { return out }
        }
    }

    private func encode(_ a: HKQueryAnchor) throws -> Data { try NSKeyedArchiver.archivedData(withRootObject: a, requiringSecureCoding: true) }

    /// Calls back when Health has something new, also while the app is closed.
    func watch(_ t: HealthTypes, _ changed: @escaping @Sendable () async -> Void) -> HKObserverQuery {
        let q = HKObserverQuery(sampleType: t.sampleType, predicate: nil) { _, done, error in
            guard error == nil else { return done() }
            Task { await changed(); done() }
        }
        store.execute(q)
        store.enableBackgroundDelivery(for: t.sampleType, frequency: .hourly) { _, _ in }
        return q
    }

    func unwatch(_ t: HealthTypes, _ q: HKObserverQuery) { store.stop(q); store.disableBackgroundDelivery(for: t.sampleType) { _, _ in } }

    // MARK: Reading

    enum Rows { case readings([Reading]), nights([Night]) }

    func read(_ t: HealthTypes, from: Date, until: Date, coarse: Bool = false) async throws -> Rows {
        let when = HKQuery.predicateForSamples(withStart: from, end: until, options: .strictStartDate)
        func all<T: HKSample>(_ p: HKSamplePredicate<T>) async throws -> [T] { try await HKSampleQueryDescriptor(predicates: [p], sortDescriptors: [SortDescriptor(\.startDate)]).result(for: store) }

        switch t.shape {
        case .workout:
            return .readings(try await all(.workout(when)).map { w in
                Reading(key: "exercise.session:" + Self.activity(w.workoutActivityType), at: w.startDate, until: w.endDate, value: w.endDate.timeIntervalSince(w.startDate) / 60, unit: "min", kind: .session, origin: Self.origin(w), zone: Self.zone(w))
            })
        case .sleep:
            return .nights(Self.nights(try await all(.categorySample(type: HKCategoryType(.sleepAnalysis), predicate: when))))
        case .minutes:
            return .readings(try await all(.categorySample(type: HKCategoryType(.mindfulSession), predicate: when)).filter { $0.endDate > $0.startDate }.map { s in
                Reading(key: t.key, at: s.startDate, until: s.endDate, value: s.endDate.timeIntervalSince(s.startDate) / 60, unit: "min", kind: .session, origin: Self.origin(s), zone: Self.zone(s))
            })
        case .flow:
            return .readings(try await all(.categorySample(type: HKCategoryType(.menstrualFlow), predicate: when)).compactMap { s in
                guard let v = Self.flow(s.value) else { return nil }
                return Reading(key: t.key, at: s.startDate, until: nil, value: v, unit: t.unit, kind: .day, origin: Self.origin(s), zone: Self.zone(s))
            })
        case .mood:
            return .readings(try await all(.stateOfMind(when)).map { s in
                // Health runs from -1 to 1, Ebbflow from 1 to 5.
                Reading(key: t.key, at: s.startDate, until: nil, value: (s.valence + 1) * 2 + 1, unit: t.unit, origin: Self.origin(s), zone: Self.zone(s), algo: "hk-valence/1")
            })
        case .heart:
            return .readings(Self.quarters(try await all(.quantitySample(type: HKQuantityType(.heartRate), predicate: when)).map { plain($0, t) }, mean: true))
        case .amount, .level, .once:
            let rows = try await all(.quantitySample(type: HKQuantityType(HKQuantityTypeIdentifier(rawValue: t.id)), predicate: when)).map { plain($0, t) }
            return .readings(t.shape == .amount && (coarse || t.coarse) ? Self.quarters(rows, mean: false) : rows)
        }
    }

    private func plain(_ s: HKQuantitySample, _ t: HealthTypes) -> Reading {
        Reading(key: t.key, at: s.startDate, until: s.endDate > s.startDate ? s.endDate : nil, value: s.quantity.doubleValue(for: t.hkUnit) * (t.unit == "%" ? 100 : 1), unit: t.unit,
                kind: t.shape == .once ? .session : .sample, origin: Self.origin(s), zone: Self.zone(s))
    }

    /// Since iOS lets a person share only a recent stretch, the first day Ebbflow may see. Nil when there is no such limit, or nothing was allowed: Health does not say which.
    func firstAllowed(_ types: [HealthTypes]) async -> Date? {
        #if compiler(>=6.4)
        if #available(iOS 27.0, *) {
            let d = (try? await store.earliestAuthorizedSampleDate(for: Set(types.map(\.sampleType)))) ?? [:]
            return d.values.max()
        }
        #endif
        return nil
    }
}

// MARK: What a sample says about itself

extension HealthReader {
    static func zone(_ s: HKObject) -> String {
        guard let z = s.metadata?[HKMetadataKeyTimeZone] as? String, TimeZone(identifier: z) != nil else { return TimeZone.current.identifier }
        return z
    }

    static func origin(_ s: HKObject) -> Origin {
        let rev = s.sourceRevision
        return origin(app: rev.source.bundleIdentifier, source: rev.source.name, product: rev.productType, maker: s.device?.manufacturer, model: s.device?.model, name: s.device?.name,
                      hardware: s.device?.hardwareVersion, byHand: s.metadata?[HKMetadataKeyWasUserEntered] as? Bool ?? false)
    }

    /// Kept apart from HealthKit's own classes so every case can be tested.
    static func origin(app: String, source: String, product: String?, maker: String?, model: String?, name: String?, hardware: String?, byHand: Bool) -> Origin {
        if byHand { return Origin(app: app, appName: appName(app, source), device: "By hand", kind: "other") }
        // Apple adds an id of its own after com.apple.health for each watch and phone. The app is one and the same.
        let apple = app.hasPrefix("com.apple.")
        let via = app.hasPrefix("com.apple.health.") ? "com.apple.health" : app
        let code = hardware?.contains(",") == true ? hardware! : product ?? ""
        if apple, code.hasPrefix("Watch") { return Origin(app: via, appName: appName(app, source), device: watchName(code), kind: "watch") }
        if apple, code.hasPrefix("iPhone") { return Origin(app: via, appName: appName(app, source), device: "iPhone " + code.dropFirst(6), kind: "phone") }

        let brand = (maker ?? "").trimmingCharacters(in: .whitespaces), part = (model ?? name ?? "").trimmingCharacters(in: .whitespaces)
        var said = part.lowercased().hasPrefix(brand.lowercased()) ? part : "\(brand) \(part)"
        said = said.trimmingCharacters(in: .whitespaces)
        if said.isEmpty { said = apple ? "Health" : source }
        return Origin(app: via, appName: appName(app, source), device: String(said.prefix(80)), kind: kind("\(said) \(source) \(app)".lowercased()))
    }

    /// Apple calls its own sources after the person ("Sam's iPhone"), so those are just Health.
    private static func appName(_ app: String, _ source: String) -> String { app.hasPrefix("com.apple.") ? "Health" : String(source.prefix(60)) }

    /// Health has no field for what kind of thing took a reading, so its name has to tell.
    static func kind(_ words: String) -> String {
        func any(_ w: String...) -> Bool { w.contains { words.contains($0) } }
        if any("ouraring", "oura", "ringconn", "ultrahuman", "evie", "circular ring", " ring", "ring ") { return "ring" }
        if any("polar h", "tickr", "hrm-", "hrm pro", "hrm dual", "chest", "strap", "coospo", "magene h") { return "chest_strap" }
        if any("scale", "withings body", "eufy", "renpho", "body cardio") { return "scale" }
        if any("whoop", " band", "band ", "vivosmart", "fitbit charge", "fitbit inspire", "fitbit luxe") { return "band" }
        if any("watch", "garmin", "forerunner", "fenix", "venu", "coros", "suunto", "polar", "amazfit", "zepp", "fitbit", "scanwatch", "pixel watch") { return "watch" }
        return "unknown"
    }

    private static func watchName(_ code: String) -> String {
        let known: [(ClosedRange<Int>, Int, String)] = [
            (1...4, 4, "Series 4"), (1...4, 5, "Series 5"), (9...12, 5, "SE"), (1...4, 6, "Series 6"), (6...9, 6, "Series 7"), (10...13, 6, "SE 2"),
            (14...17, 6, "Series 8"), (18...18, 6, "Ultra"), (1...4, 7, "Series 9"), (5...5, 7, "Ultra 2"), (8...11, 7, "Series 10"),
        ]
        let n = code.dropFirst(5).split(separator: ",").compactMap { Int($0) }
        guard n.count == 2 else { return "Apple Watch" }
        return "Apple Watch " + (known.first { $0.1 == n[0] && $0.0.contains(n[1]) }?.2 ?? "\(n[0]),\(n[1])")
    }

    static func activity(_ t: HKWorkoutActivityType) -> String {
        switch t {
        case .running: "running"
        case .walking: "walking"
        case .hiking: "hiking"
        case .cycling, .handCycling: "cycling"
        case .swimming: "swimming"
        case .traditionalStrengthTraining, .functionalStrengthTraining: "strength"
        case .yoga: "yoga"
        default: "other"
        }
    }

    static func flow(_ v: Int) -> Double? {
        switch HKCategoryValueVaginalBleeding(rawValue: v) {
        case .some(.none): 0
        case .light: 2
        case .unspecified, .medium: 3
        case .heavy: 4
        default: nil
        }
    }

    /// Readings of one device in the same quarter hour, as a sum or a mean. Longer ones stay as they are.
    static func quarters(_ rows: [Reading], mean: Bool) -> [Reading] {
        struct Slot: Hashable { var o: Origin, q: Int }
        let long = mean ? [] : rows.filter { ($0.until ?? $0.at).timeIntervalSince($0.at) > 900 }
        let short = mean ? rows : rows.filter { ($0.until ?? $0.at).timeIntervalSince($0.at) <= 900 }
        let made = Dictionary(grouping: short) { Slot(o: $0.origin, q: Int(floor($0.at.timeIntervalSince1970 / 900))) }.map { slot, own -> Reading in
            var r = own[0]
            let total = own.reduce(0) { $0 + $1.value }
            r.at = Date(timeIntervalSince1970: Double(slot.q) * 900); r.until = r.at.addingTimeInterval(900)
            r.value = mean ? (total / Double(own.count) * 10).rounded() / 10 : total
            r.algo = mean ? "hk-15min-mean/1" : "hk-15min-sum/1"
            return r
        }
        return (long + made).sorted { $0.at < $1.at }
    }

    /// Health keeps a night as loose stretches. Those of one device that touch are one session with its stages.
    /// Time in bed counts only from a device that knows nothing better.
    static func nights(_ samples: [HKCategorySample]) -> [Night] {
        nights(samples.compactMap { s in
            let stage: Night.Stage?
            switch HKCategoryValueSleepAnalysis(rawValue: s.value) {
            case .awake: stage = .awake
            case .asleepCore: stage = .light
            case .asleepDeep: stage = .deep
            case .asleepREM: stage = .rem
            case .asleepUnspecified: stage = .asleep
            case .inBed: stage = nil
            default: return nil
            }
            return Bit(from: s.startDate, until: s.endDate, stage: stage, origin: origin(s), zone: zone(s))
        })
    }

    struct Bit { var from: Date, until: Date, stage: Night.Stage?, origin: Origin, zone: String }

    static func nights(_ bits: [Bit]) -> [Night] {
        Dictionary(grouping: bits.filter { $0.until > $0.from }, by: \.origin).flatMap { origin, own -> [Night] in
            let asleep = own.filter { $0.stage != nil && $0.stage != .awake }
            // In bed on a night the same device also saw asleep adds nothing; on another night it is all there is.
            let bed = own.filter { b in b.stage == nil && !asleep.contains { $0.from < b.until && b.from < $0.until } }
            var out: [Night] = []
            for b in (own.filter { $0.stage != nil } + bed).sorted(by: { $0.from < $1.from }) {
                let part = b.stage.map { Night.Part(from: b.from, until: b.until, stage: $0) }
                if let last = out.last, b.from.timeIntervalSince(last.until) <= 90, last.parts.isEmpty == (part == nil) {
                    out[out.count - 1].until = max(last.until, b.until)
                    if let part { out[out.count - 1].parts.append(part) }
                } else {
                    out.append(Night(from: b.from, until: b.until, origin: origin, zone: b.zone, parts: part.map { [$0] } ?? []))
                }
            }
            return out
        }.sorted { $0.from < $1.from }
    }
}
