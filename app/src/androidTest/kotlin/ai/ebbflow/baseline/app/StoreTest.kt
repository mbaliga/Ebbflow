package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.ObservationRow
import ai.ebbflow.baseline.app.data.RoomRecordStore
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.StoreContract
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(*AppDatabase.MIGRATIONS).build()
        val now = db.rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE).sortedBy { it.id }
        assertEquals(rows.size, now.size)
        rows.forEachIndexed { i, (zone, at) -> assertEquals("$zone $at", Instant.parse(at).atZone(ZoneId.of(zone)).toLocalDate().toEpochDay(), now[i].day) }
        assertEquals("person", now[0].retractedBy); assertEquals("source", now[1].retractedBy); assertNull(now[2].retractedBy)
        db.close(); ctx.deleteDatabase(name)
    }

    /** Everything the shared engine expects of a store, asked of Room. */
    @Test fun roomKeepsTheContract() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        StoreContract.check(RoomRecordStore(db))
        db.close()
    }

    @Test fun theStoreAndTheCoreAgreeOnWhatIsSettled() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build(); val dao = db.rhythmDao()
        val keys = listOf("steps", "distance", "energy.active", "hr", "hr.resting", "hrv.rmssd", "sleep.session", "sleep.stage.deep", "sleep.minutes", "exercise.minutes", "spo2", "breath.rate", "skin.temp", "flights",
            "exercise.session:running", "screen.minutes", "app.minutes:com.a", "phone.unlocks", "eeg.usable", "liftoff.launches", "hrx", "habit.walk", "water.ml", "weight.kg", "mood")
        dao.insertAll(keys.map { ObservationRow.of(Observation.of(it, 1_000_000_000_000, 1.0, "min", Resolution.SAMPLE, "t", "UTC")) })
        assertEquals(keys.filter(Resolver::settles).toSet(), dao.body(0, Long.MAX_VALUE).map { it.key }.toSet())
        assertEquals(keys.filterNot(Resolver::settles).toSet(), dao.plainDays().map { it.key }.toSet())
        db.close()
    }
}
