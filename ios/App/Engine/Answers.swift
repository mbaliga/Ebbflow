import Foundation

// The engine's answers, as Swift values. Names and shapes are the engine's own (`Views.kt`, `Habits.kt`,
// `Links.kt`, `Tests.kt`, `River.kt`) and the iPhone's (`Pictures.kt`). Days are epoch days.

enum Place: String, Codable { case lowest = "LOWEST", low = "LOW", usual = "USUAL", high = "HIGH", highest = "HIGHEST", unknown = "UNKNOWN" }
enum Step: String, Codable, Comparable, CaseIterable {
    case e0 = "E0", e1 = "E1", e2 = "E2", e3 = "E3", e4 = "E4", e5 = "E5"
    static func < (a: Step, b: Step) -> Bool { a.rawValue < b.rawValue }
    /// How many of the four rungs a link stands on.
    var rungs: Int { switch self { case .e0: 0; case .e1: 1; case .e2: 2; case .e3, .e4: 3; case .e5: 4 } }
}

struct Box: Codable, Hashable { var low, q1, mid, q3, high: Double }
struct Dot: Codable, Hashable { var day: Int64, v: Double }
struct Strip: Codable, Hashable {
    var lo, hi: Double, dots: [Dot], box: Box?, at: Double?
    func x(_ v: Double) -> CGFloat { hi <= lo ? 0.5 : CGFloat(min(max((v - lo) / (hi - lo), 0), 1)) }
}
struct MeasureRow: Codable, Hashable, Identifiable {
    var key, label: String, value: Double?, text: String, place: Place, tag: String?, strip: Strip, aloud: String
    var id: String { key }
}
struct KindOfDay: Codable, Hashable, Identifiable { var id, label: String }
struct LikeChoice: Codable, Hashable { var label: String, days: Int }
struct TodayView: Codable, Hashable {
    var day: Int64, title, headline, outside: String, kinds: [KindOfDay], choices: [LikeChoice], chosen: Int, rows: [MeasureRow], first: Int, upToHour: Int?, sample: Bool
}
struct ChangeMark: Codable, Hashable, Identifiable {
    var key, label: String, from, until: Int64, up: Bool, text, dates: String, reason, mark: String?
    var id: String { "\(key)@\(from)" }
}
struct MarkSpan: Codable, Hashable, Identifiable { var id, kind, label: String, from, until: Int64 }
struct Trace: Codable, Hashable, Identifiable {
    var key, label, text: String, lo, hi: Double, days, low, high: [Double?], changes: [ChangeMark], aloud: String
    var id: String { key }
}
struct WeeksView: Codable, Hashable { var from, until: Int64, traces: [Trace], marks: [MarkSpan], changes: [ChangeMark] }
struct BoxCol: Codable, Hashable { var label: String, dots: [Dot], box: Box?, mid: Double? }
struct YearView: Codable, Hashable { var key, label: String, lo, hi: Double, months, week: [BoxCol], aloud, weekAloud: String }
struct MeasureView: Codable, Hashable { var row: MeasureRow, like: String, hours, usualHours: [Double?], year: YearView, usual: String?, changes: [ChangeMark] }

enum HabitHow: String, Codable { case done, amount, scale, automatic }
enum DayCell: String, Codable { case done = "DONE", missed = "MISSED", unknown = "UNKNOWN", ahead = "AHEAD" }
struct HabitRow: Codable, Hashable, Identifiable {
    var id, key, label: String, how: HabitHow, step: Double, week: [DayCell], texts: [String?], done: Int, goal: Int?, text: String, weeks: [Int], today: Double?, at: Int?, scale: [String], aloud: String
    /// A period counts from nothing, every other scale from one.
    var lowest: Int { key == "cycle.flow" ? 0 : 1 }
    /// A number read off a scale: no tap can add to it.
    var typed: Bool { key == "weight.kg" }
}
struct FoundHabit: Codable, Hashable, Identifiable { var id, key, label: String, days: [Int], at, seen, of: Int }
struct HabitIdea: Codable, Hashable, Identifiable { var key, label: String, how: HabitHow, step: Double; var id: String { key } }
struct Checkin: Codable, Hashable { var on: Bool, at: Int }
enum Verdict: String, Codable { case running, likely, no_clear, too_few, stopped }
struct TestView: Codable, Hashable, Identifiable {
    var id, title, result: String, verdict: Verdict, plan: String, did: [String: Bool], dayNumber, days: Int, today: Bool?, word: String, effect, range, ready: String?, with, without: [Dot], strip: Strip?, kept: String?, aloud: String
}
/// A day of a test the person can still speak about.
struct TestAsk: Codable, Hashable { var test: String, day: Int64, yesterday, on: Bool, did: Bool? }
/// A week of habits. `today` is -1 in a week that is over.
struct HabitsView: Codable, Hashable { var week: Int64, today: Int, title: String, rows: [HabitRow], found: [FoundHabit], tests: [TestView], ideas: [HabitIdea], checkin: Checkin, reminding: [String], asks: [TestAsk] }

struct Climb: Codable, Hashable { var step: Step, label: String, passed: Bool, info: String }
struct LinkView: Codable, Hashable, Identifiable {
    var a, b: String, lag: Int, step: Step, title: String, per, effect, range: String?, word: String, climbs: [Climb], accounted: [String], explainedBy: String?, days: Int, dates: String, say, reason, test: String?, tested: Bool, aloud: String
    var id: LinkID { LinkID(a: a, b: b, lag: lag) }
}
struct LinkID: Codable, Hashable { var a, b: String, lag: Int }
struct LinkPicture: Codable, Hashable {
    struct Dot2: Codable, Hashable { var x, y: Double }
    var view: LinkView, dots: [Dot2], x, y: String, testable: Bool, idea: String?
}

enum Thing: String, Codable { case behaviour, signal, source, rule, state, event, context, test, link }
enum Run: String, Codable { case into = "IN", out = "OUT", beside = "BESIDE" }
enum Grain: String, Codable { case hatch = "HATCH", dots = "DOTS", grain = "GRAIN", lines = "LINES" }

// Only on the iPhone.

/// One stream of the river. Its banks are x at even heights from `from` to `to`, in widths of the drawing.
struct Flow: Codable, Hashable, Identifiable {
    var key: String, run: Run, grain: Grain, strength: Double, more: Int, from, to: Double, left, right: [Double], reach: Double, name: String, value: String?, aloud: String
    var id: String { run.rawValue + key }
    private enum CodingKeys: String, CodingKey { case key = "id", run, grain, strength, more, from, to, left, right, reach, name, value, aloud }
}
struct ThingRow: Codable, Hashable, Identifiable { var key, label: String, kind: Thing, hint: String; var id: String { key } }
struct JoinRow: Codable, Hashable { var name: String, hint: String?, link: LinkView? }
struct Shelf: Codable, Hashable { var top: Int, all: [LinkView] }
struct Forgot: Codable, Hashable { var a, b, title: String }
struct RiverPicture: Codable, Hashable {
    var main: ThingRow?, mains, things: [ThingRow], months: [String], month: Int, note: String?, aloud: String
    var tall, top, bottom: Double, left, right: [Double], streams: [Flow]
    var ruled: Bool, joined: [JoinRow], parts: [LinkView], links, others: Shelf, explained, away: [LinkView], forgot: [Forgot]
}

struct Name: Codable, Hashable, Identifiable { var key, label: String; var id: String { key } }
struct DeviceRow: Codable, Hashable, Identifiable { var id, name, kind: String, texture, used, of: Int, main, out: Bool }
struct Piece: Codable, Hashable, Identifiable { var from, until: Double, texture: Int, device, why: String?, at, end: Int64; var id: Double { from } }
struct Lane: Codable, Hashable, Identifiable { var id, name: String, texture: Int, pieces: [Piece], roughly: Bool }
struct Part: Codable, Hashable { var name: String, texture: Int, text: String, used, same: Bool }
struct DayPicture: Codable, Hashable {
    var day: Int64, title: String, length: Double, now: Double?, key: String, keys: [Name], devices: [Lane], settled: Lane?, phone: [Lane], hours: [Double?], text: String, parts: [Part], certainty: String?, overlaps: Bool, aloud: String
}
struct RulePicture: Codable, Hashable { var key, label: String, devices: [DeviceRow], overlap: String, level, own: Bool, info: String }
struct SignalRow: Codable, Hashable, Identifiable { var key, label, category: String, on, sensitive, hidden: Bool, kept: String?; var id: String { key } }
struct SourceRow: Codable, Hashable, Identifiable { var src, name, readings: String, stopped: Bool; var id: String { src } }
struct NormalPicture: Codable, Hashable { struct Row: Codable, Hashable, Identifiable { var key, label, text: String; var id: String { key } }; var dates: String, rows: [Row] }
struct SettingsPicture: Codable, Hashable {
    var devices: [DeviceRow], main: String?, order: [Name], leaders: [String: String], measures: [Name], ruled: [String], signals: [SignalRow], normal: NormalPicture?, readings: Int, since: String?, latitude: Int?, checkin: Bool, checkinAt: Int, sources: [SourceRow]
}
struct TestPlan: Codable, Hashable { var ideas: [TestIdea], lengths: [Int] }
struct TestIdea: Codable, Hashable { var change: String, from: String?, results: [TestResult] }
struct TestResult: Codable, Hashable, Identifiable { var key, label: String, lag: Int, notice: [String?]; var id: String { key } }
struct Found: Codable, Hashable { var state: String, readings: Int, dates: String }
struct Restored: Codable, Hashable { var ok: Bool, hidden, stopped: [String] }
struct Joins: Codable, Hashable { var same, joined: [Name] }
struct Reminder: Codable, Hashable { var id, text: String, at: Int64 }

extension Int64 {
    /// Midnight of an epoch day, here.
    var date: Date { date(.current) }
    /// The engine counts in the ordinary calendar, whichever one the iPhone shows, and the time zone can change while the app is open.
    func date(_ zone: TimeZone) -> Date {
        // By name and not by counting days on the spot: Samoa has no 30 December 2011.
        var c = Calendar(identifier: .gregorian), g = c; c.timeZone = zone; g.timeZone = .gmt
        return c.date(from: g.dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: Double(self) * 86_400)))!
    }
}
extension Date {
    var epochDay: Int64 { epochDay(.current) }
    func epochDay(_ zone: TimeZone) -> Int64 {
        var here = Calendar(identifier: .gregorian), g = here; here.timeZone = zone; g.timeZone = .gmt
        return Int64(g.date(from: here.dateComponents([.year, .month, .day], from: self))!.timeIntervalSince1970 / 86_400)
    }
}

/// Hours as the phone writes them.
enum Clock {
    static let h24 = !(DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current) ?? "").contains("a")
    static func text(_ minutes: Int) -> String {
        let m = ((minutes % 1440) + 1440) % 1440, h = m / 60
        return h24 ? String(format: "%02d:%02d", h, m % 60) : String(format: "%d:%02d %@", (h + 11) % 12 + 1, m % 60, h < 12 ? "am" : "pm")
    }
    static func text(hours: Double) -> String { text(Int((hours * 60).rounded())) }
}
