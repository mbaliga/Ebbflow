package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.ObservationRow
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolver
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

/** The store itself: an old record survives the update, and the SQL agrees with the core. */
@RunWith(AndroidJUnit4::class)
class StoreTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun anOldRecordKeepsEveryReadingAndLearnsItsDays() {
        val name = "store-test.db"
        ctx.deleteDatabase(name)
        val old = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(ctx).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE focus_samples (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestampMs INTEGER NOT NULL, meanUv REAL NOT NULL)")
                    AppDatabase.MIGRATION_1_2.migrate(db); AppDatabase.MIGRATION_2_3.migrate(db)
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build())
        // Either side of midnight, in a zone that is never whole hours off, and across a clock change.
        val rows = listOf("Asia/Kolkata" to "2026-12-01T18:29:00Z", "Asia/Kolkata" to "2026-12-01T18:31:00Z",
            "Europe/Berlin" to "2026-10-24T22:30:00Z", "Europe/Berlin" to "2026-10-25T23:30:00Z", "+05:30" to "2026-12-01T18:31:00Z")
        old.writableDatabase.use { db ->
            rows.forEachIndexed { i, (zone, at) ->
                db.execSQL("INSERT INTO observations VALUES (?,?,?,NULL,1.0,'count','SAMPLE',?,NULL,'PRIVATE',NULL,?,?,NULL)",
                    arrayOf<Any?>("r$i", "steps", Instant.parse(at).toEpochMilli(), if (i == 1) "app:x" else "import:healthconnect", zone, if (i < 2) 5L else null))
            }
        }
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_3_4).build()
        val now = runBlocking { db.rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE) }.sortedBy { it.id }
        assertEquals(rows.size, now.size)
        rows.forEachIndexed { i, (zone, at) -> assertEquals("$zone $at", Instant.parse(at).atZone(ZoneId.of(zone)).toLocalDate().toEpochDay(), now[i].day) }
        assertEquals("person", now[0].retractedBy); assertEquals("source", now[1].retractedBy); assertNull(now[2].retractedBy)
        db.close(); ctx.deleteDatabase(name)
    }

    @Test fun aDayTotalGivesWayToTheHoursOfThatDay() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        fun use(src: String, at: String, minutes: Double, res: Resolution) =
            Observation.of("screen.minutes", Instant.parse(at).toEpochMilli(), minutes, "min", res, src, "Asia/Kolkata")
        runBlocking {
            db.rhythmDao().insertAll(listOf(
                use("import:usage-daily", "2026-12-01T06:30:00Z", 90.0, Resolution.DAY), use("import:usage-daily", "2026-12-02T06:30:00Z", 80.0, Resolution.DAY),
                use("import:usage", "2026-12-02T04:30:00Z", 50.0, Resolution.SAMPLE), use("import:usage", "2026-12-02T05:30:00Z", 28.0, Resolution.SAMPLE),
            ).map(ObservationRow::of))
            assertEquals(1, db.rhythmDao().preferHours("import:usage-daily", "import:usage", 1L))
            val left = db.rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE).filter { it.retractedAtMs == null }
            assertEquals(90.0 + 78.0, left.sumOf { it.value }, 0.0)
        }
        db.close()
    }

    @Test fun theStoreAndTheCoreAgreeOnWhatIsSettled() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        val keys = listOf("steps", "distance", "energy.active", "hr", "hr.resting", "hrv.rmssd", "sleep.session", "sleep.stage.deep", "sleep.minutes", "exercise.minutes",
            "exercise.session:running", "screen.minutes", "app.minutes:com.a", "phone.unlocks", "eeg.usable", "liftoff.launches", "hrx")
        runBlocking {
            db.rhythmDao().insertAll(keys.map { ObservationRow.of(Observation.of(it, 1_000_000_000_000, 1.0, "min", Resolution.SAMPLE, "t", "UTC")) })
            assertEquals(keys.filter(Resolver::settles).toSet(), db.rhythmDao().body(0, Long.MAX_VALUE).map { it.key }.toSet())
            assertEquals(keys.filterNot(Resolver::settles).toSet(), db.rhythmDao().plainDays().map { it.key }.toSet())
            val a = Observation.of("phone.rest.minutes", 1_000_000_000_000, 100.0, "min", Resolution.DAY, "t", "UTC")
            val b = Observation.of("phone.rest.minutes", 1_000_000_600_000, 400.0, "min", Resolution.DAY, "t", "UTC")
            db.rhythmDao().insertAll(listOf(b, a).map(ObservationRow::of))
            assertEquals(400.0, db.rhythmDao().plainLast(listOf("phone.rest.minutes")).single().value, 0.0)
        }
        db.close()
    }
}
