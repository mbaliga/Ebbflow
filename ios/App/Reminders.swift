import Foundation
import UserNotifications

/// What the evening, a habit or a test asks the iPhone to remind of. Only ever set by the person, and made on the iPhone itself.
enum Reminders {
    static func allowed() async -> Bool { (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false }

    /// Nothing of a record that is gone stays on the lock screen.
    static func clear() { let c = UNUserNotificationCenter.current(); c.removeAllPendingNotificationRequests(); c.removeAllDeliveredNotifications() }

    /// False when there is something to remind of and the iPhone may not.
    static func plan(_ list: [Reminder]) async -> Bool {
        let center = UNUserNotificationCenter.current()
        center.removeAllPendingNotificationRequests()
        // One that is showing goes with its habit: switched off, ended or gone. A test's last one stays until it is seen.
        func whose(_ id: String) -> String { id.split(separator: ":", omittingEmptySubsequences: false).dropLast().joined(separator: ":") }
        let here = Set(list.map { whose($0.id) }), gone = await center.deliveredNotifications().map(\.request.identifier).filter { $0.hasPrefix("habit:") && !here.contains(whose($0)) }
        if !gone.isEmpty { center.removeDeliveredNotifications(withIdentifiers: gone) }
        guard await center.notificationSettings().authorizationStatus == .authorized else { return list.isEmpty }
        for r in list.prefix(60) {
            let c = UNMutableNotificationContent(); c.title = r.text; c.sound = .default
            let at = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: Date(ms: r.at))
            try? await center.add(UNNotificationRequest(identifier: r.id, content: c, trigger: UNCalendarNotificationTrigger(dateMatching: at, repeats: false)))
        }
        return true
    }
}
