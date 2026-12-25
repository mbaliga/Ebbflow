package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.RoomRecordStore
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Deleted for good means that not one byte of it is left in the files. */
@RunWith(AndroidJUnit4::class)
class WipeTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo get() = RhythmRepository.get(ctx)
    private fun inFiles(word: String): List<String> = listOf("", "-wal", "-journal").map { ctx.getDatabasePath(AppDatabase.NAME + it) }
        .filter { it.exists() && String(it.readBytes(), Charsets.ISO_8859_1).contains(word) }.map { it.name }

    @Test fun nothingIsLeftBehind() = runBlocking {
        val db = AppDatabase.get(ctx); val store = RoomRecordStore(db); var one = 0; var all = 0
        repeat(8) { round ->
            db.clearAllTables(); if (round > 0 && inFiles("staymark").isNotEmpty()) all++
            repo.deleteEverything()
            assertEquals("round $round: all of it", emptyList<String>(), inFiles("wipemark") + inFiles("staymark"))
            repo.change { Mine(open = setOf("weight.kg")) }
            fun row(key: String, i: Int, mark: String) = Observation.of(key, 1_790_000_000_000L + i * 3_600_000L, 60.0 + i % 9, "kg", Resolution.SESSION, "import:t", "UTC", device = mark + i + "x".repeat(i % 70), app = "t")
            // Mixed with what stays, and in several goes, so that pages split and move.
            (0 until 1200).chunked(40).forEach { some -> store.insert(some.flatMap { listOf(row("weight.kg", it, "wipemark"), row("flights", it, "staymark")) }) }
            assertTrue("it was there", inFiles("wipemark").isNotEmpty())
            repo.change { it.copy(open = emptySet()) }
            // What deleting alone leaves, to see that the wiping is needed.
            assertEquals(1200, store.drop(listOf("weight.kg"))); if (inFiles("wipemark").isNotEmpty()) one++
            repo.dropKept("weight.kg")
            assertEquals("round $round: the one signal", emptyList<String>(), inFiles("wipemark"))
            assertTrue("the rest stays", inFiles("staymark").isNotEmpty())
        }
        repo.deleteEverything()
        assertEquals("and the rest with everything", emptyList<String>(), inFiles("staymark"))
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("wipe", "deleting alone left bytes behind in $one of 8 times for one signal, $all of 7 for everything") })
    }
}
