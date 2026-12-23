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
}
