import AppIntents

struct EbbflowShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: LogIntent(), phrases: ["Log in \(.applicationName)", "Log \(\.$habit) in \(.applicationName)"], shortTitle: "Log", systemImageName: "plus.circle")
    }
}
