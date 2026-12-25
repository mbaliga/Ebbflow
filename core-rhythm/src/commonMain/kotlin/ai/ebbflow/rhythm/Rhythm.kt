package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Everything the views read, computed in one pass from the record. */
data class RhythmSnapshot(
    val baseline: BaselineFile,
    val changes: List<ChangeEvent>,
    val graph: SignalGraph,
    /** Today's value against normal, per selected signal that has a value today. */
    val today: Map<String, Double>,
    /** When a chosen signal began to be told by another device. Never reported as a change in the person. */
    val shifts: List<SourceShift> = emptyList(),
)

/**
 * The open engine in one call. Baseline describes normal over the last [windowDays]; changes are found
 * over the whole record; the graph uses the last [graphDays].
 */
class RhythmEngine(
    appVersion: String,
    private val windowDays: Int = 28,
    private val graphDays: Int = 90,
    minDays: Int = 14,
) {
    private val calculator = BaselineCalculator(windowDays, minDays, appVersion)
    private val detector = ChangeDetector(minReferenceDays = minDays)
    private val graphs = GraphBuilder(minDays = minDays)

    /** From readings: builds the day table first. For tests and small records. */
    fun analyse(
        observations: List<Observation>,
        selected: Collection<String>,
        today: LocalDate,
        zone: TimeZone,
        now: Instant,
        previous: BaselineFile? = null,
    ): RhythmSnapshot = observations.activeOnly().let { analyse(DayTable.of(it), it, selected, today, zone, now, previous) }

    /**
     * From day totals, so a long record costs days and not readings. [recent] is the last [windowDays]
     * days of readings of the selected signals, for the hours of the day.
     */
    fun analyse(
        table: DayTable,
        recent: List<Observation>,
        selected: Collection<String>,
        today: LocalDate,
        zone: TimeZone,
        now: Instant,
        previous: BaselineFile? = null,
    ): RhythmSnapshot {
        val chosen = table.only(selected)
        // Normal is described from complete days, so today's half-day never drags it down.
        val baseline = calculator.compute(chosen, recent, selected, today.minusDays(1), now, zone, previous?.id)
        val todays = selected.mapNotNull { key -> chosen.days(key)[today]?.let { key to it } }.toMap()
        return RhythmSnapshot(
            baseline = baseline,
            changes = detector.detect(chosen, selected, today.minusDays(1)),
            // The graph covers the signals the person chose, so a hundred apps never crowd out sleep and heart.
            graph = graphs.build(chosen, today.minusDays(graphDays - 1L), today.minusDays(1)),
            today = todays,
            shifts = chosen.shifts.values.flatten().sortedByDescending { it.day },
        )
    }

    /** A new Baseline file is written when none exists, the last is a week old, or the selection changed. */
    fun needsNewBaseline(previous: BaselineFile?, selected: Collection<String>, today: LocalDate): Boolean {
        if (previous == null) return true
        val until = LocalDate.parse(previous.window.until)
        if (!until.isAfter(today.minusDays(8))) return true
        return previous.signals.map { it.key }.toSet() != selected.toSet()
    }
}
