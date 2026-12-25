import AppIntents
import WidgetKit

/// Something the person can log with one tap, as Siri, Shortcuts, widgets and controls see it.
struct QuickEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Habit"
    static let defaultQuery = QuickQuery()
    var id: String
    var label: String
    var symbol: String
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(label)", image: .init(systemName: symbol)) }
}

struct QuickQuery: EntityQuery {
    private var all: [QuickEntity] { (Glance.read()?.quick ?? []).map { QuickEntity(id: $0.key, label: $0.label, symbol: $0.symbol) } }
    func entities(for ids: [String]) async throws -> [QuickEntity] { all.filter { ids.contains($0.id) } }
    func suggestedEntities() async throws -> [QuickEntity] { all }
    func defaultResult() async -> QuickEntity? { all.first }
}

/// Nothing is written for a habit that is not there, and it says so.
struct NoHabit: Error, CustomLocalizedStringResourceConvertible { var localizedStringResource: LocalizedStringResource { "Choose a habit" } }

struct LogIntent: AppIntent {
    static let title: LocalizedStringResource = "Log"
    static let openAppWhenRun = false
    @Parameter(title: "Habit") var habit: QuickEntity

    init() {}
    init(_ q: Glance.Quick) { habit = QuickEntity(id: q.key, label: q.label, symbol: q.symbol) }

    static var parameterSummary: some ParameterSummary { Summary("Log \(\.$habit)") }

    func perform() async throws -> some IntentResult {
        var glance = Glance.read()
        // The first tap of a day meets yesterday's picture.
        if let g = glance, !Calendar.current.isDate(g.day, inSameDayAs: .now) { glance = g.blank }
        guard glance?.quick.contains(where: { $0.key == habit.id }) == true else { throw NoHabit() }
        let step = glance?.quick.first { $0.key == habit.id }?.step ?? 1
        try Inbox.put(Logged(key: habit.id, value: step, at: .now))
        // The widget shows the tap at once; the app adds it to the record, and to the total, when it next runs.
        if let i = glance?.quick.firstIndex(where: { $0.key == habit.id }) { glance?.quick[i].done = true; glance?.quick[i].text = "Done"; glance?.write() }
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}
