package ai.ebbflow.rhythm

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Everything the views read, computed in one pass from the record. */
data class RhythmSnapshot(
    val baseline: BaselineFile,
    val changes: List<ChangeEvent>,
    val graph: SignalGraph,
    /** Today's value against normal, per selected signal that has a value today. */
    val today: Map<String, Double>,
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

    fun analyse(
        observations: List<Observation>,
        selected: Collection<String>,
        today: LocalDate,
        zone: ZoneId,
        now: Instant,
        previous: BaselineFile? = null,
    ): RhythmSnapshot {
        val active = observations.activeOnly()
        // Normal is described from complete days, so today's half-day never drags it down.
        val baseline = calculator.compute(active, selected, today.minusDays(1), now, zone, previous?.id)
        val todays = selected.mapNotNull { key -> Series.daily(active, key)[today]?.let { key to it } }.toMap()
        return RhythmSnapshot(
            baseline = baseline,
            changes = detector.detect(active, selected),
            // The graph covers the signals the person chose, so a hundred apps never crowd out sleep and heart.
            graph = graphs.build(active.filter { it.key in selected }, today.minusDays(graphDays - 1L), today.minusDays(1)),
            today = todays,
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
