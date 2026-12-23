import Foundation

/// TEMPORARY stand-in with drawn numbers, so the screens can be built before the shared engine lands on this branch.
actor Engine {
    static let shared = Engine()
    static func unit(_ key: String) -> String { ["steps": "count", "sleep.minutes": "min", "hr": "bpm", "hr.resting": "bpm", "phone.dnd.minutes": "min"][key] ?? "count" }
    static func isLevel(_ key: String) -> Bool { key.hasPrefix("hr") }
    private var sample = false

    func open() async {}
    func listen(_ f: @escaping @Sendable () async -> Void) async {}
    func sync(health: Bool) async {}
    func askHealth(also: HealthTypes? = nil) async throws { try await HealthReader().ask(HealthTypes.all.filter { !$0.sensitive } + [also].compactMap { $0 }) }
    func enterSample() async { sample = true }
    func leaveSample() async { sample = false }
    func withdraw(_ s: String) async {}
    func trust(_ d: String, from: Int64, until: Int64, key: String) async {}
    func mark(day: Date, as: DayKind) async {}
    func follow(_ k: String, _ on: Bool) async {}
    func log(_ l: Logged) async {}
    func unlog(_ l: Logged) async {}
    func addHabit(_ n: String) async {}
    func keep(_ id: String) async {}
    func dismissHabit(_ id: String) async {}
    func changeHabit(_ id: String, name: String, aim: Int?) async {}
    func reason(_ id: String, _ r: String) async {}
    func deny(_ id: String, _ no: Bool) async {}
    func forget(_ id: String) async {}
    func explain(_ c: ChangeRow, _ w: String) async {}
    func startTrial(link: String, change: String, days: Int) async {}
    func followed(_ id: String, _ yes: Bool) async {}
    func stopTrial(_ id: String) async {}
    func rule(_ k: String) async -> RuleNow { RuleNow(order: gear, overlap: "lead", leftOut: []) }
    func preview(_ d: RuleDraft) async -> String? { "12 of 90 days change" }
    func keepRule(_ d: RuleDraft) async {}
    func resetRule(_ k: String) async {}
    func setMain(_ id: String?) async {}
    func setLeader(_ a: String, _ id: String?) async {}
    func export() async -> URL? { nil }
    func look(_ u: URL, _ p: String?) async -> Looked { .bad("Not an Ebbflow file") }
    func restore(_ f: Found) async -> String? { nil }
    func startBackup(_ u: URL, _ p: String) async {}
    func backUp() async {}
    func backUpIfDue() async {}
    func stopBackup() async {}
    func plan(_ l: String) async -> TrialPlan? { TrialPlan(hint: "Phone away by 22:00", outcome: "Sleep") { "\(Int(180 / Double($0).squareRoot())) min" } }
    func recorders(key: String, from: Int64, until: Int64) async -> [DeviceShare] { gear }

    private let gear = [DeviceShare(id: "w", name: "Garmin Forerunner 265", kind: "Watch", texture: .solid, used: 24, of: 28), DeviceShare(id: "r", name: "Oura Ring 4", kind: "Ring", texture: .hatch, used: 27, of: 28), DeviceShare(id: "p", name: "iPhone", kind: "Phone", texture: .dots, used: 11, of: 28)]
    private func some(_ n: Int, _ seed: Int, _ mid: Double, _ width: Double) -> [Double] { (0..<n).map { mid + width * sin(Double($0 * 7 + seed) * 1.7) * (0.6 + 0.4 * cos(Double($0 * 3 + seed))) } }
    private func strip(_ n: Int, _ seed: Int, _ mid: Double, _ w: Double, now: Double?) -> Strip {
        let d = some(n, seed, mid, w), s = d.sorted()
        return Strip(days: d, box: n >= 8 ? Box(low: s[0], q1: s[n / 4], middle: s[n / 2], q3: s[3 * n / 4], high: s[n - 1]) : nil, now: now)
    }
    private func row(_ key: String, _ label: String, _ f: Family, _ mid: Double, _ w: Double, _ now: Double, _ r: String, _ seed: Int) -> MeasureRow {
        MeasureRow(key: key, label: label, family: f, value: Say.value(now, unit: Self.unit(key)), spoken: Say.spoken(now, unit: Self.unit(key)), reading: r, strip: strip(12, seed, mid, w, now: now))
    }
    private var rows: [MeasureRow] { [row("steps", "Steps", .activity, 6400, 2400, 7900, "High", 1), row("sleep.minutes", "Sleep", .sleep, 430, 60, 396, "As usual", 2), row("hr.resting", "Resting heart rate", .heart, 58, 4, 63, "High", 3), row("phone.dnd.minutes", "Focus", .device, 140, 60, 45, "Low", 4)] }
    private let links = [
        LinkRow(id: "a", a: "phone.dnd.minutes", b: "sleep.minutes", aLabel: "Focus", bLabel: "Sleep", aFamily: .device, bFamily: .sleep, up: true, nextDay: true, effect: 0.52, grade: 3, days: 71),
        LinkRow(id: "b", a: "sleep.minutes", b: "hr.resting", aLabel: "Sleep", bLabel: "Resting heart rate", aFamily: .sleep, bFamily: .heart, up: false, nextDay: true, effect: -0.44, grade: 2, days: 80),
        LinkRow(id: "c", a: "steps", b: "mood", aLabel: "Steps", bLabel: "Mood", aFamily: .activity, bFamily: .mind, up: true, nextDay: false, effect: 0.36, grade: 1, days: 41)]
    private var cells: [Cell] {
        [("steps", "Steps", Family.activity), ("distance", "Distance", .activity), ("energy.active", "Active energy", .activity), ("exercise.minutes", "Exercise", .activity), ("flights", "Flights", .activity),
         ("hr", "Heart rate", .heart), ("hr.resting", "Resting heart rate", .heart), ("hrv.sdnn", "Variability", .heart), ("sleep.minutes", "Sleep", .sleep), ("sleep.midpoint", "Midpoint", .sleep), ("sleep.deep.minutes", "Deep sleep", .sleep), ("sleep.rem.minutes", "REM", .sleep),
         ("mood", "Mood", .mind), ("mindful.minutes", "Mindful", .mind), ("phone.dnd.minutes", "Focus", .device), ("daylight.minutes", "Daylight", .context), ("water.ml", "Water", .context), ("caffeine.mg", "Coffee", .context), ("habit.reading", "Reading", .practice), ("habit.piano", "Piano", .practice)].map { Cell(id: $0.0, label: $0.1, family: $0.2, weight: 1) }
    }

    func state() async -> EngineState {
        var s = EngineState(); s.sample = sample
        guard sample else { return s }
        s.today = TodayPicture(day: .now, headline: "More on your feet", against: "12 Wednesdays", upTo: "by 16:00", rows: rows)
        s.habits = [HabitPicture(id: "1", name: "Evening walk", family: .activity, key: "habit.walk", days: (0..<28).map { $0 % 3 == 0 ? 0 : Double(20 + $0) }, rate: "18 of 28", when: "19:00", aim: 5, logs: false, found: false),
                    HabitPicture(id: "2", name: "Reading", family: .practice, key: "habit.reading", days: (0..<28).map { $0 < 6 ? nil : ($0 % 2 == 0 ? 1 : 0) }, rate: "11 of 22", when: nil, aim: nil, logs: true, found: false),
                    HabitPicture(id: "3", name: "Water before noon", family: .context, key: "habit.water", days: (0..<28).map { $0 % 4 == 0 ? 0 : 250 }, rate: "21 of 28", when: "11:00", aim: nil, logs: false, found: true)]
        s.months = ["Oct", "Nov", "Dec"].enumerated().map { TissuePicture(cells: Array(cells.prefix(12 + $0.offset * 4)), links: Array(links.prefix($0.offset + 1)), month: $0.element) }
        s.trials = [TrialPicture(id: "t", change: "Phone away by 22:00", outcome: "Sleep", state: .running(day: 17, of: 42), today: "Phone away tonight", days: (0..<16).map { .init(id: $0, on: $0 % 2 == 0, value: 430 + ($0 % 2 == 0 ? 22 : 0) + Double(($0 * 13) % 40)) }, result: nil, range: nil, clear: false)]
        s.settledKeys = ["steps", "hr", "sleep.minutes", "distance", "exercise.minutes"]
        s.labels = Dictionary(uniqueKeysWithValues: cells.map { ($0.id, $0.label) })
        s.signals = cells.map { SignalChoice(key: $0.id, label: $0.label, family: $0.family, on: $0.id != "mood", sensitive: $0.id == "mood") }
        s.normals = rows.map { NormalLine(id: $0.key, label: $0.label, value: $0.value) }; s.normalWindow = "25 Nov to 22 Dec"
        s.devices = gear; s.mainDevice = "w"; s.ruled = ["sleep.minutes"]; s.leaders = ["running": "w"]
        s.quick = Glance.example.quick; s.scales = [Scale(key: "mood", label: "Mood", today: 4), Scale(key: "energy.felt", label: "Energy", today: nil)]; s.lastSync = .now.addingTimeInterval(-300)
        return s
    }

    func lanes(day: Date, key: String) async -> LanesPicture? {
        guard sample else { return LanesPicture(day: day, hoursInDay: 24, devices: [], phone: [], hours: [], total: "", parts: []) }
        func p(_ i: Int, _ a: Double, _ b: Double, _ t: Texture, _ d: String, _ w: String? = nil) -> Lane.Piece { .init(id: i, from: a, until: b, texture: t, device: d, why: w) }
        return LanesPicture(day: day, hoursInDay: 24,
            devices: [Lane(id: "w", name: gear[0].name, pieces: [p(0, 7, 12.8, .solid, gear[0].name), p(1, 14, 22.4, .solid, gear[0].name)]), Lane(id: "r", name: gear[1].name, pieces: [p(0, 0, 8.5, .hatch, gear[1].name), p(1, 22, 24, .hatch, gear[1].name)]), Lane(id: "p", name: "iPhone", pieces: [p(0, 8, 9, .dots, "iPhone"), p(1, 13, 13.6, .dots, "iPhone"), p(2, 18, 18.7, .dots, "iPhone")])],
            settled: Lane(id: "s", name: "Steps", pieces: [p(0, 8, 9, .solid, gear[0].name, "Watch first"), p(1, 13, 13.6, .dots, "iPhone", "Only one"), p(2, 18, 18.7, .solid, gear[0].name, "Watch first")]),
            phone: [Lane(id: "f", name: "Focus", pieces: [p(0, 0, 7, .lines, "iPhone"), p(1, 22.5, 24, .lines, "iPhone")])],
            hours: (0..<24).map { [8: 3000, 13: 1500, 18: 3400][$0] ?? 0 }, total: "7,900",
            parts: [.init(id: "w", name: gear[0].name, texture: .solid, value: "6,400", used: true, why: "Watch first"), .init(id: "p", name: "iPhone", texture: .dots, value: "1,500", used: true, why: "Only one"), .init(id: "p2", name: "iPhone", texture: .dots, value: "5,888", used: false, why: nil)], now: Calendar.current.isDateInToday(day) ? 20.1 : nil)
    }

    func signal(_ key: String) async -> SignalPicture? {
        guard let r = rows.first(where: { $0.key == key }) ?? rows.first else { return nil }
        let days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"], today = Calendar.current.startOfDay(for: .now), mid = r.strip.days[0]
        let v = some(56, 5, mid, mid * 0.2)
        return SignalPicture(row: r, usual: "Usually 5,100 to 9,200",
            weekdays: days.enumerated().map { Column(id: $0.offset, label: $0.element, spoken: $0.element, strip: strip(12, $0.offset, mid * ($0.offset > 4 ? 1.3 : 1), mid * 0.25, now: $0.offset == 2 ? r.strip.now : nil), current: $0.offset == 2) },
            months: ["Sep", "Oct", "Nov", "Dec"].enumerated().map { Column(id: $0.offset, label: $0.element, spoken: $0.element, strip: strip($0.offset == 0 ? 3 : 28, $0.offset + 9, mid, mid * 0.3, now: nil), current: false) },
            trail: v.enumerated().map { Dated(day: today.addingTimeInterval(Double($0.offset - 55) * 86_400), value: $0.element) }, band: mid * 0.88...mid * 1.12,
            hours: (0..<24).map { [8: 0.3, 9: 0.1, 13: 0.2, 18: 0.4][$0] ?? 0 },
            changes: [ChangeRow(id: "c", key: key, label: r.label, up: false, from: today.addingTimeInterval(-20 * 86_400), until: today.addingTimeInterval(-9 * 86_400), size: "7,200 to 4,900", why: "Trip")],
            links: links.filter { $0.a == key || $0.b == key }, devices: gear)
    }

    func link(_ id: String) async -> LinkPicture? {
        guard let l = links.first(where: { $0.id == id }) else { return nil }
        return LinkPicture(row: l, points: (0..<l.days).map { i in let x = Double(i) / Double(l.days); return CGPoint(x: x, y: x * l.effect + 0.35 * sin(Double(i) * 2.3)) }, size: "+24 min", range: "8 to 41 min", accounted: ["Weekday", "Slow drift", "Day before", "Training"], reasons: ["Exams"], denied: false, testable: true)
    }
}
