import AppIntents

/// iOS runs this when a Focus with Ebbflow's filter goes on, and again with the default, false, when it goes off.
struct FocusFilter: SetFocusFilterIntent {
    static let title: LocalizedStringResource = "Record this Focus"
    static let description: IntentDescription? = "Adds the time to your record."

    @Parameter(title: "Record", default: false)
    var record: Bool

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "Record", subtitle: record ? "On" : "Off") }

    func perform() async throws -> some IntentResult {
        try FocusLog.note(record)
        return .result()
    }
}

@main
struct EbbflowIntents: AppIntentsExtension {}
