import Foundation

/// The folder the app and its widgets share. It holds two small files; the record itself is never in a widget's reach.
enum Shared {
    static let group = "group.xyz.mdhv.ebbflow"

    static let folder: URL = {
        // Without a signed app group (the simulator in CI) each process falls back to its own folder.
        let base = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        var own = base.appendingPathComponent("shared", isDirectory: true)
        try? FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
        // Like the record itself: an iPhone's own backup may go to iCloud, and health information may not.
        var away = URLResourceValues(); away.isExcludedFromBackup = true; try? own.setResourceValues(away)
        return own
    }()
}

/// Something a person logged with one tap, waiting to be written into the record.
struct Logged: Codable, Equatable {
    var id = UUID()
    var key: String
    var value: Double
    var at: Date
}

/// Taps land here, one file each, so a widget and the app can never overwrite each other. The app empties it.
enum Inbox {
    private static var folder: URL { Shared.folder.appendingPathComponent("inbox", isDirectory: true) }

    static func put(_ log: Logged) throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try JSONEncoder().encode(log).write(to: folder.appendingPathComponent("\(log.id.uuidString).json"),
                                            options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func waiting() -> [Logged] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        return files.compactMap { try? JSONDecoder().decode(Logged.self, from: Data(contentsOf: $0)) }.sorted { $0.at < $1.at }
    }

    /// Only after the reading is safely in the record.
    static func empty() { try? FileManager.default.removeItem(at: folder) }
    static func done(_ log: Logged) { try? FileManager.default.removeItem(at: folder.appendingPathComponent("\(log.id.uuidString).json")) }
}

/// What a widget shows. Written by the app after each update, and nothing more than is on the widget's face.
struct Glance: Codable, Equatable {
    struct Quick: Codable, Equatable, Identifiable {
        var key: String, label: String, symbol: String, step: Double
        /// Today so far: "750 ml", "Done", or nothing.
        var text: String, done: Bool
        var id: String { key }
    }
    struct Row: Codable, Equatable, Identifiable {
        var key: String, label: String, value: String, reading: String
        /// Every like day and today, each from 0 to 1 along the strip.
        var days: [Double], today: Double?, box: [Double]?
        var id: String { key }
    }
    var day: Date
    var headline: String
    var rows: [Row]
    var quick: [Quick]

    private static var file: URL { Shared.folder.appendingPathComponent("glance.json") }
    static func read() -> Glance? { try? JSONDecoder().decode(Glance.self, from: Data(contentsOf: file)) }
    static func erase() { try? FileManager.default.removeItem(at: file) }
    func write() { try? JSONEncoder().encode(self).write(to: Self.file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
}
