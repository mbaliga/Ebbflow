package ai.ebbflow.baseline.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SignalQualitySample::class, ObservationRow::class, BaselineRow::class, LabelRow::class],
    version = 3,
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
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
        }

        /**
         * Sample data lives in its own file, so a made-up reading can never sit in the person's record,
         * be exported with it, or survive leaving sample mode.
         */
        fun sample(context: Context): AppDatabase = sample ?: synchronized(this) {
            sample ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, SAMPLE_NAME)
                .build().also { sample = it }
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
    }
}
