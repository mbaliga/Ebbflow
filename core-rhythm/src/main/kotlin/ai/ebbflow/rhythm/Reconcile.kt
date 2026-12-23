package ai.ebbflow.rhythm

/**
 * Brings the stored readings of a stretch of time in line with what the source says now.
 *
 * Health Connect records are edited and deleted by the apps that wrote them, and an hour's step count
 * grows until the hour is over. For the stretch that was read again: a reading the source no longer has is
 * withdrawn, one whose value changed is replaced, and one that came back is restored. A reading the
 * person withdrew stays withdrawn, whatever the source says.
 */
object Reconcile {
    const val BY_PERSON = "person"
    const val BY_SOURCE = "source"

    data class Plan(val write: List<Observation>, val withdraw: List<String>)

    /** [stored] is every row of the re-read keys in the stretch, withdrawn ones too. */
    fun plan(stored: List<Observation>, fresh: List<Observation>): Plan {
        val have = stored.associateBy { it.id }
        val now = fresh.associateBy { it.id }
        val write = now.values.filter { f ->
            val h = have[f.id] ?: return@filter true
            if (h.retractedAtMs != null) h.retractedBy == BY_SOURCE else h.value != f.value || h.unit != f.unit
        }
        val withdraw = stored.filter { it.isActive && it.id !in now }.map { it.id }
        return Plan(write, withdraw)
    }

    /**
     * Rows of an old record that count the same thing twice. The first beta stored each app's step,
     * distance and sleep records side by side, so a phone and a watch added up. For each day this keeps the
     * one app that recorded most and returns the ids of the rest, to be withdrawn.
     */
    fun oldDuplicates(rows: List<Observation>): List<String> =
        rows.filter { it.isActive && it.algo == OLD_IMPORT && it.key in OLD_KEYS }
            .groupBy { it.key to Series.localDate(it) }.values
            .flatMap { day ->
                val best = day.groupBy { it.device }.maxBy { (_, r) -> r.sumOf { it.value } }.key
                day.filter { it.device != best }.map { it.id }
            }

    const val OLD_IMPORT = "hc-import/1"
    private val OLD_KEYS = setOf("steps", "distance", "energy.active", "sleep.minutes", "sleep.midpoint", "exercise.minutes")
}
