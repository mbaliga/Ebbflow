import Foundation
import Security

/// A locked copy of the record in a folder the person picked. The file is in the published age format, the same one Android writes.
enum Backup {
    private static let defaults = UserDefaults.standard

    /// Apple bars health information from iCloud, so a folder there is turned down, also when only its parent is synced.
    static func refuses(_ u: URL) -> String? {
        let inside = u.startAccessingSecurityScopedResource(); defer { if inside { u.stopAccessingSecurityScopedResource() } }
        let cloud = FileManager.default.isUbiquitousItem(at: u) || u.path.contains("/Mobile Documents/")
        return cloud ? "Not iCloud: Apple doesn't allow health data there" : nil
    }

    static var state: BackupState {
        BackupState(on: defaults.data(forKey: "backup.folder") != nil, folder: defaults.string(forKey: "backup.name"),
                    last: defaults.object(forKey: "backup.last") as? Date, problem: defaults.string(forKey: "backup.problem"))
    }

    static func start(_ folder: URL, _ pass: String) throws {
        let inside = folder.startAccessingSecurityScopedResource(); defer { if inside { folder.stopAccessingSecurityScopedResource() } }
        try Secret.keep(pass)
        defaults.set(try folder.bookmarkData(), forKey: "backup.folder"); defaults.set(folder.lastPathComponent, forKey: "backup.name")
        defaults.removeObject(forKey: "backup.last"); defaults.removeObject(forKey: "backup.problem")
    }

    /// Files already in the folder are the person's and stay there.
    static func stop() { for k in ["folder", "name", "last", "problem"] { defaults.removeObject(forKey: "backup." + k) }; Secret.drop() }

    /// After everything was deleted. The next record is not this one's, and must never make room for itself among its backups.
    static func forget() { defaults.removeObject(forKey: "backup.id") }
    /// In every file name, so that two phones can share a folder and each tidies up only after itself.
    private static var id: String {
        if let id = defaults.string(forKey: "backup.id") { return id }
        let new = String(UUID().uuidString.prefix(6)).lowercased(); defaults.set(new, forKey: "backup.id"); return new
    }

    static var due: Bool { state.on && (state.last.map { Date.now.timeIntervalSince($0) > 20 * 3600 } ?? true) }

    /// `write` makes the locked file, `check` opens the copy in the folder the way a restore would. Only then does it count.
    static func run(write: (URL, String) throws -> Void, check: (URL, String) throws -> Void) {
        do {
            guard let mark = defaults.data(forKey: "backup.folder"), let pass = Secret.read() else { throw Trouble("Pick the folder again") }
            var stale = false
            let folder = try URL(resolvingBookmarkData: mark, bookmarkDataIsStale: &stale)
            guard folder.startAccessingSecurityScopedResource() else { throw Trouble("Pick the folder again") }
            defer { folder.stopAccessingSecurityScopedResource() }
            if stale { defaults.set(try folder.bookmarkData(), forKey: "backup.folder") }
            if let no = refuses(folder) { throw Trouble(no) }
            let made = FileManager.default.temporaryDirectory.appendingPathComponent("backup.age")
            defer { try? FileManager.default.removeItem(at: made) }
            try write(made, pass)
            let own = "ebbflow-\(id)-", stamp = Date.now.formatted(.iso8601.year().month().day()) + "-\(Int(Date.now.timeIntervalSince1970))"
            let there = folder.appendingPathComponent("\(own)\(stamp).zip.age")
            try FileManager.default.copyItem(at: made, to: there)
            do { try check(there, pass) } catch { try? FileManager.default.removeItem(at: there); throw error }
            let old = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
                .filter { $0.lastPathComponent.hasPrefix(own) && $0.lastPathComponent.hasSuffix(".zip.age") }.sorted { $0.lastPathComponent > $1.lastPathComponent }
            for f in old.dropFirst(7) { try? FileManager.default.removeItem(at: f) }
            defaults.set(Date.now, forKey: "backup.last"); defaults.removeObject(forKey: "backup.problem")
        } catch { defaults.set((error as? Trouble)?.says ?? "The last backup failed", forKey: "backup.problem") }
    }
}

struct Trouble: Error { let says: String; init(_ s: String) { says = s } }

/// The passphrase, in this iPhone's keychain only: it is not synced and does not leave in a device backup.
private enum Secret {
    private static let query: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "xyz.mdhv.ebbflow", kSecAttrAccount: "backup"]
    static func keep(_ s: String) throws {
        SecItemDelete(query as CFDictionary)
        let all = query.merging([kSecValueData: Data(s.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]) { $1 }
        guard SecItemAdd(all as CFDictionary, nil) == errSecSuccess else { throw Trouble("The passphrase could not be kept") }
    }
    static func read() -> String? {
        var out: CFTypeRef?
        guard SecItemCopyMatching(query.merging([kSecReturnData: true]) { $1 } as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }
    static func drop() { SecItemDelete(query as CFDictionary) }
}
