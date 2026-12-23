import Foundation
import UserNotifications

/// What the evening, a habit or a test asks the iPhone to remind of. Only ever set by the person, and made on the iPhone itself.
enum Reminders {
    static func allowed() async -> Bool { (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false }

    static func plan(_ list: [Reminder]) async {
        let center = UNUserNotificationCenter.current()
        guard await center.notificationSettings().authorizationStatus == .authorized else { return }
        center.removeAllPendingNotificationRequests()
        for r in list.prefix(60) {
            let c = UNMutableNotificationContent(); c.title = r.text; c.sound = .default
            var at = r.day.map { Calendar.current.dateComponents([.year, .month, .day], from: $0.date) } ?? DateComponents()
            at.hour = r.at / 60; at.minute = r.at % 60
            try? await center.add(UNNotificationRequest(identifier: r.id, content: c, trigger: UNCalendarNotificationTrigger(dateMatching: at, repeats: r.day == nil)))
        }
    }
}
