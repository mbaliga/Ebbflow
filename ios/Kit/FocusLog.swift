import Foundation

/// When a Focus the person linked to Ebbflow went on and off. The app turns it into readings.
enum FocusLog {
    struct Event: Codable, Equatable { var at: Date; var on: Bool }
    private static var folder: URL { Shared.folder.appendingPathComponent("focus", isDirectory: true) }

    static func note(_ on: Bool, at: Date = .now) throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try JSONEncoder().encode(Event(at: at, on: on)).write(to: folder.appendingPathComponent("\(Int(at.timeIntervalSince1970 * 1000)).json"),
                                                             options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func events() -> [Event] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        return files.compactMap { try? JSONDecoder().decode(Event.self, from: Data(contentsOf: $0)) }.sorted { $0.at < $1.at }
    }

    /// Stretches with a Focus on, up to `now`. One that is still on ends at `now`.
    static func spans(_ events: [Event], now: Date) -> [ClosedRange<Date>] {
        var out: [ClosedRange<Date>] = [], since: Date?
        for e in events.sorted(by: { $0.at < $1.at }) where e.at <= now {
            if e.on { since = since ?? e.at } else if let s = since { out.append(s...e.at); since = nil }
        }
        if let s = since { out.append(s...now) }
        return out
    }

    static func empty() { try? FileManager.default.removeItem(at: folder) }

    /// Drops what is safely in the record, but keeps the last event before `date`: it says whether a Focus was on then.
    static func forget(before date: Date) {
        let files = ((try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []).sorted { $0.lastPathComponent < $1.lastPathComponent }
        for f in files.filter({ (Double($0.deletingPathExtension().lastPathComponent) ?? .infinity) / 1000 < date.timeIntervalSince1970 }).dropLast() { try? FileManager.default.removeItem(at: f) }
    }
}
