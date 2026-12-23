import Foundation

/// What the screens draw, in plain Swift values. `Reader` fills them from the engine's answers.
struct Box: Equatable {
    var low: Double, q1: Double, middle: Double, q3: Double, high: Double
}

struct Strip: Equatable {
    var days: [Double] = []
    var box: Box?
    var now: Double?

    var reach: ClosedRange<Double>? {
        let all = days + [now, box?.low, box?.high].compactMap { $0 }
        guard let lo = all.min(), let hi = all.max() else { return nil }
        return lo...max(hi, lo + 1e-9)
    }
}

enum Family: String, CaseIterable, Identifiable {
    case activity, heart, sleep, mind, device, practice, context, other
    var id: String { rawValue }
    var label: String {
        switch self {
        case .activity: "Movement"
        case .heart: "Heart"
        case .sleep: "Sleep"
        case .mind: "Mind"
        case .device: "Phone"
        case .practice: "Practice"
        case .context: "Life"
        case .other: "Other"
        }
    }
    var symbol: String {
        switch self {
        case .activity: "figure.walk"
        case .heart: "heart"
        case .sleep: "moon"
        case .mind: "brain"
        case .device: "iphone"
        case .practice: "music.note"
        case .context: "sun.max"
        case .other: "circle.dashed"
        }
    }
}

struct MeasureRow: Identifiable, Equatable {
    var key: String
    var label: String
    var family: Family
    var value: String
    var spoken: String
    /// Two or three words: "High", "As usual".
    var reading: String
    var strip: Strip
    var id: String { key }
}

struct TodayPicture: Equatable {
    var day: Date
    var headline: String
    /// "12 Wednesdays"
    var against: String
    var upTo: String?
    var rows: [MeasureRow]
}

struct Column: Identifiable, Equatable {
    var id: Int
    var label: String
    var spoken: String
    var strip: Strip
    var current: Bool
}

struct SignalPicture: Equatable {
    var row: MeasureRow
    var usual: String
    var weekdays: [Column]
    var months: [Column]
    var trail: [Dated]
    var band: ClosedRange<Double>?
    var hours: [Double?]
    var changes: [ChangeRow]
    var links: [LinkRow]
    var devices: [DeviceShare]
}

struct Dated: Identifiable, Equatable {
    var day: Date
    var value: Double
    var id: Date { day }
}

struct ChangeRow: Identifiable, Equatable {
    var id: String
    var key: String
    var label: String
    var up: Bool
    var from: Date
    var until: Date
    var size: String
    var why: String?
}

struct DeviceShare: Identifiable, Equatable {
    var id: String
    var name: String
    var kind: String
    var texture: Texture
    /// "used on 24 of 28 days"
    var used: Int
    var of: Int
}

struct Lane: Identifiable, Equatable {
    struct Piece: Identifiable, Equatable {
        var id: Int
        /// Hours since the day began.
        var from: Double, until: Double
        var texture: Texture
        var device: String?
        var why: String?
        var at: Int64 = 0, end: Int64 = 0
    }
    var id: String
    var name: String
    var pieces: [Piece]
    var roughly = false
}

struct LanesPicture: Equatable {
    var day: Date
    var hoursInDay: Double
    var devices: [Lane]
    var settled: Lane?
    var phone: [Lane]
    var hours: [Double?]
    var total: String
    var parts: [Part]
    var now: Double?

    struct Part: Identifiable, Equatable {
        var id: String, name: String, texture: Texture, value: String, used: Bool, why: String?
    }
}

struct HabitPicture: Identifiable, Equatable {
    var id: String
    var name: String
    var family: Family
    var key: String
    /// The last 28 days, oldest first. Nil is a day nobody knows about.
    var days: [Double?]
    var rate: String
    var when: String?
    var aim: Int?
    var logs: Bool
    var found: Bool
}

struct LinkRow: Identifiable, Equatable {
    var id: String
    var a: String, b: String
    var aLabel: String, bLabel: String
    var aFamily: Family, bFamily: Family
    var up: Bool
    var nextDay: Bool
    var effect: Double
    /// 0 to 5.
    var grade: Int
    var days: Int
}

struct LinkPicture: Equatable {
    var row: LinkRow
    var points: [CGPoint]
    var size: String
    var range: String
    var accounted: [String]
    var reasons: [String]
    var denied: Bool
    var testable: Bool
}

struct Cell: Identifiable, Equatable {
    var id: String
    var label: String
    var family: Family
    var weight: Double
}

struct TissuePicture: Equatable {
    var cells: [Cell]
    var links: [LinkRow]
    var month: String
}

struct TrialPicture: Identifiable, Equatable {
    enum State: Equatable { case ready, running(day: Int, of: Int), done }
    struct Day: Identifiable, Equatable { var id: Int; var on: Bool; var value: Double? }
    var id: String
    var change: String
    var outcome: String
    var state: State
    var today: String?
    var days: [Day]
    var result: String?
    var range: String?
    var clear: Bool
}
