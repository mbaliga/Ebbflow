import BackgroundTasks
import SwiftUI
import UserNotifications

@main
struct EbbflowApp: App {
    @UIApplicationDelegateAdaptor(Delegate.self) private var delegate
    @Environment(\.scenePhase) private var phase
    private let model = AppModel.shared

    var body: some Scene {
        WindowGroup {
            Root().environment(model).tint(Look.violet)
                #if DEBUG
                .preferredColorScheme(ProcessInfo.processInfo.environment["EBBFLOW_DARK"] == nil ? nil : .dark)
                #endif
                .task { await model.open() }
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in Task { await model.comeBack() } }
                .onReceive(NotificationCenter.default.publisher(for: .NSSystemTimeZoneDidChange)) { _ in Task { await model.comeBack() } }
        }
        .onChange(of: phase) { _, p in
            if p == .active { Task { await model.comeBack() } }
            if p == .background { Background.schedule() }
        }
    }
}

/// Health wakes the app when it has something new, so its queries must stand before launch is over.
final class Delegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        Background.register()
        AppModel.shared.listen()
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    /// A reminder asks about a habit or a test, so it opens where both are.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        // UIKit wants its answer on the main thread.
        DispatchQueue.main.async { AppModel.shared.wanted = 2; done() }
    }
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) { done([.banner]) }
}

enum Background {
    static let refresh = "xyz.mdhv.ebbflow.refresh", backup = "xyz.mdhv.ebbflow.backup"

    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refresh, using: nil) { t in run(t) { await AppModel.shared.sync() } }
        BGTaskScheduler.shared.register(forTaskWithIdentifier: backup, using: nil) { t in run(t) { await AppModel.shared.sync() } }
    }

    private static func run(_ task: BGTask, _ work: @escaping @Sendable () async -> Void) {
        let job = Task { await work(); if !Task.isCancelled { task.setTaskCompleted(success: true) } }
        // The sync has a task of its own, so it is told as well.
        task.expirationHandler = { job.cancel(); Task { await AppModel.shared.halt() }; task.setTaskCompleted(success: false) }
        schedule()
    }

    static func schedule() {
        let r = BGAppRefreshTaskRequest(identifier: refresh); r.earliestBeginDate = .now.addingTimeInterval(3 * 3600)
        let b = BGProcessingTaskRequest(identifier: backup); b.earliestBeginDate = .now.addingTimeInterval(20 * 3600)
        try? BGTaskScheduler.shared.submit(r); try? BGTaskScheduler.shared.submit(b)
    }
}
