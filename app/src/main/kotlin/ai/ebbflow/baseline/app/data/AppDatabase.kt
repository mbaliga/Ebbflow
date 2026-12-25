package ai.ebbflow.baseline.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SignalQualitySample::class, ObservationRow::class, BaselineRow::class, LabelRow::class,
        ResolvedRow::class, CoverageRow::class, LookRow::class, TextRow::class],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun signalQualitySampleDao(): SignalQualitySampleDao
    abstract fun rhythmDao(): RhythmDao

    companion object {
        @Volatile private var instance: AppDatabase? = null
        @Volatile private var sample: AppDatabase? = null

        /** The person's own record. */
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                NAME,
            ).addMigrations(*MIGRATIONS).build().also { instance = it }
        }

        /**
         * Sample data lives in its own file, so a made-up reading can never sit in the person's record,
         * be exported with it, or survive leaving sample mode.
         */
        fun sample(context: Context): AppDatabase = sample ?: synchronized(this) {
            sample ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, SAMPLE_NAME)
                // Made up: after an update it is made again, never moved over.
                .fallbackToDestructiveMigration().build().also { sample = it }
        }

        /** Closes and deletes the sample file. The person's record is not touched. */
        fun dropSample(context: Context) = synchronized(this) {
            sample?.close()
            sample = null
            context.applicationContext.deleteDatabase(SAMPLE_NAME)
        }

        const val NAME = "ebbflow.db"
        const val SAMPLE_NAME = "ebbflow-sample.db"

        /** Preserve bring-up history while retiring the unvalidated focus columns. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `signal_quality_samples` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `usableChannelsFraction` REAL NOT NULL,
                        `clippedSamplesFraction` REAL NOT NULL,
                        `flatlineChannelsFraction` REAL NOT NULL,
                        `meanUv` REAL NOT NULL)""".trimIndent(),
                )
                db.execSQL(
                    """INSERT INTO signal_quality_samples
                        (id, timestampMs, usableChannelsFraction, clippedSamplesFraction,
                         flatlineChannelsFraction, meanUv)
                        SELECT id, timestampMs, 0.0, 0.0, 0.0, meanUv FROM focus_samples""".trimIndent(),
                )
                db.execSQL("DROP TABLE focus_samples")
            }
        }

        /** The rhythm record: observations, Baseline files and labels. Nothing existing changes. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `observations` (
                        `id` TEXT NOT NULL, `key` TEXT NOT NULL, `atMs` INTEGER NOT NULL,
                        `untilMs` INTEGER, `value` REAL NOT NULL, `unit` TEXT NOT NULL,
                        `res` TEXT NOT NULL, `src` TEXT NOT NULL, `device` TEXT,
                        `privacy` TEXT NOT NULL, `algo` TEXT, `zone` TEXT NOT NULL,
                        `retractedAtMs` INTEGER, `supersedes` TEXT, PRIMARY KEY(`id`))""".trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_observations_key_atMs` ON `observations` (`key`, `atMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_observations_src` ON `observations` (`src`)")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `baselines` (
                        `id` TEXT NOT NULL, `untilDate` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL,
                        `json` TEXT NOT NULL, PRIMARY KEY(`id`))""".trimIndent(),
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `labels` (
                        `key` TEXT NOT NULL, `label` TEXT NOT NULL, PRIMARY KEY(`key`))""".trimIndent(),
                )
            }
        }

        /**
         * Where each reading came from, whose day it belongs to, and the settled days. No reading is
         * changed or removed: the new columns are filled in from what is there.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("`retractedBy` TEXT", "`app` TEXT", "`deviceKind` TEXT", "`edgeMs` INTEGER", "`day` INTEGER NOT NULL DEFAULT 0")
                    .forEach { db.execSQL("ALTER TABLE `observations` ADD COLUMN $it") }
                // An app's own feed can withdraw a reading; everything else withdrawn so far was withdrawn by the person.
                db.execSQL("UPDATE observations SET retractedBy = CASE WHEN src LIKE 'app:%' THEN 'source' ELSE 'person' END WHERE retractedAtMs IS NOT NULL")
                fillDays(db)
                db.execSQL("DROP INDEX IF EXISTS `index_observations_src`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_observations_key_day` ON `observations` (`key`, `day`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_observations_src_day` ON `observations` (`src`, `day`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_observations_supersedes` ON `observations` (`supersedes`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `resolved` (`key` TEXT NOT NULL, `day` INTEGER NOT NULL, `value` REAL NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`key`, `day`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `coverage` (`src` TEXT NOT NULL, `day` INTEGER NOT NULL, PRIMARY KEY(`src`, `day`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `looks` (`atMs` INTEGER NOT NULL, `sound` TEXT NOT NULL, `dnd` INTEGER NOT NULL, `dark` INTEGER, `seen` INTEGER NOT NULL, PRIMARY KEY(`atMs`))")
            }
        }

        /** A place for rules, choices and what the person makes, inside the record so a backup is one file. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("CREATE TABLE IF NOT EXISTS `texts` (`name` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`name`))")
        }

        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

        /** The local day of every reading, one statement per zone and per stretch between clock changes. */
        private fun fillDays(db: SupportSQLiteDatabase) {
            val zones = mutableListOf<Triple<String, Long, Long>>()
            db.query("SELECT zone, MIN(atMs), MAX(atMs) FROM observations GROUP BY zone").use { c ->
                while (c.moveToNext()) zones += Triple(c.getString(0), c.getLong(1), c.getLong(2))
            }
            for ((name, first, last) in zones) {
                val rules = java.time.ZoneId.of(name).rules
                var at = java.time.Instant.ofEpochMilli(first)
                while (at.toEpochMilli() <= last) {
                    val next = rules.nextTransition(at)?.instant ?: java.time.Instant.ofEpochMilli(last + 1)
                    val shift = rules.getOffset(at).totalSeconds * 1000L
                    db.execSQL("UPDATE observations SET day = (atMs + ?) / 86400000 WHERE zone = ? AND atMs >= ? AND atMs < ?",
                        arrayOf<Any>(shift, name, at.toEpochMilli(), next.toEpochMilli()))
                    at = next
                }
            }
        }
    }
}
