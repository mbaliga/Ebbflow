package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Observation
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** What a file turned out to be. The window has a name for each. */
enum class FileKind { EBBFLOW, LOCKED, GADGETBRIDGE, AMAZFISH, APPLE, FITBIT, SAMSUNG, TABLE }

/** Looks at a file someone handed over, says what it is and reads it. What it is comes from what is in it, never from its name. */
object Files {
    data class Read(val kind: FileKind, val readings: List<Observation>, val skipped: Int = 0)

    fun recognise(file: File): FileKind {
        val head = file.inputStream().use { it.readNBytes(512) }
        val text = String(head, Charsets.UTF_8)
        return when {
            head.isEmpty() -> throw CannotRead("empty")
            Age.looksLike(head) -> FileKind.LOCKED
            text.startsWith("SQLite format 3\u0000") -> Sqlite(file).use(::database)
            head.size > 3 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> zip(file) { z, names ->
                when {
                    "manifest.json" in names && names.any { it.startsWith("local/") } -> FileKind.EBBFLOW
                    names.any(::isGadgetbridge) -> FileKind.GADGETBRIDGE
                    names.any { it.contains("com.samsung.") && it.endsWith(".csv") } -> FileKind.SAMSUNG
                    names.any(Fitbit(NOTHING)::wants) -> FileKind.FITBIT
                    names.any { it.endsWith(".xml") && isApple(z, it) } -> FileKind.APPLE
                    else -> throw CannotRead("unknown")
                }
            }
            "<HealthData" in String(file.inputStream().use { it.readNBytes(LOOK) }, Charsets.UTF_8) -> FileKind.APPLE
            PlainTable.isHead(text.lineSequence().first().removePrefix("\uFEFF").lowercase().split(',').map { it.trim().trim('"') }) -> FileKind.TABLE
            else -> throw CannotRead("unknown")
        }
    }

    /** Readings of any kind but Ebbflow's own, which the engine restores itself. [scratch] is where a database inside a zip is put. */
    fun read(file: File, here: ZoneId, scratch: File, now: Long = System.currentTimeMillis()): Read {
        val kind = recognise(file)
        fun collect(src: String, algo: String) = Collect("import:$src", algo, here, now)
        return when (kind) {
            FileKind.EBBFLOW, FileKind.LOCKED -> error("restore this one")
            FileKind.GADGETBRIDGE -> collect("gadgetbridge", "gadgetbridge-db/1").let { c -> database(file, scratch) { Gadgetbridge(it, c).read() }; Read(kind, c.readings()) }
            FileKind.AMAZFISH -> collect("amazfish", "amazfish-db/1").let { c -> Sqlite(file).use { Amazfish(it, c).read() }; Read(kind, c.readings()) }
            FileKind.APPLE -> collect("healthkit", "apple-health-xml/1").let { c ->
                if (isZip(file)) zip(file) { z, names -> z.open(names.first { it.endsWith(".xml") && isApple(z, it) }).use { AppleHealth(c).read(it) } }
                else file.inputStream().buffered().use { AppleHealth(c).read(it) }
                Read(kind, c.readings())
            }
            FileKind.FITBIT -> collect("fitbit", "fitbit-takeout/1").let { c ->
                val f = Fitbit(c)
                zip(file) { z, names -> names.filter(f::wants).forEach { n -> f.read(n, String(z.open(n).use { it.readNBytes(SMALL) }, Charsets.UTF_8)) } }
                Read(kind, c.readings())
            }
            FileKind.SAMSUNG -> collect("samsunghealth", "samsung-health-csv/1").let { c ->
                val s = Samsung(c)
                zip(file) { z, names -> names.filter(s::wants).sortedBy(s::order).forEach { n -> z.open(n).bufferedReader().use { s.read(n, it) } } }
                s.close(); Read(kind, c.readings())
            }
            FileKind.TABLE -> collect("table", "plain-table/1").let { c -> val skipped = file.bufferedReader().use { PlainTable(c).read(it) }; Read(kind, c.readings(), skipped) }
        }
    }

    private fun database(db: Sqlite): FileKind = when {
        db.has("DEVICE", "_id", "NAME", "ALIAS") && db.tables.keys.any { it.endsWith("_SAMPLE") } -> FileKind.GADGETBRIDGE
        db.has("mi_band_activity", "timestamp", "steps", "raw_kind", "device_id") -> FileKind.AMAZFISH
        else -> throw CannotRead("unknown")
    }

    private fun database(file: File, scratch: File, use: (Sqlite) -> Unit) {
        if (!isZip(file)) return Sqlite(file).use(use)
        val out = File.createTempFile("inside", ".db", scratch)
        try {
            zip(file) { z, names -> z.open(names.first(::isGadgetbridge)).use { i -> out.outputStream().use { i.copyTo(it) } } }
            Sqlite(out).use(use)
        } finally { out.delete() }
    }

    private fun isGadgetbridge(name: String) = name.substringAfterLast('/') == "Gadgetbridge" || name.endsWith("/Gadgetbridge.db") || name == "Gadgetbridge.db"
    private fun isApple(z: Zip, name: String) = z.open(name).use { "<HealthData" in String(it.readNBytes(LOOK), Charsets.UTF_8) }
    private fun isZip(file: File) = file.inputStream().use { it.readNBytes(2) }.contentEquals("PK".toByteArray())

    /** A zip from outside: what comes out of it is counted, so a small file can't fill the phone. */
    class Zip(private val zip: ZipFile) {
        private var left = LIMIT
        fun open(name: String): InputStream = object : java.io.FilterInputStream(zip.getInputStream(zip.getEntry(name))) {
            private fun spend(n: Int): Int { if (n > 0) { left -= n; if (left < 0) throw CannotRead("toobig") }; return n }
            override fun read(): Int = `in`.read().also { if (it >= 0) spend(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = spend(`in`.read(b, off, len))
        }
    }

    private fun <T> zip(file: File, use: (Zip, List<String>) -> T): T = try {
        ZipFile(file).use { z ->
            if (z.size() > 200_000) throw CannotRead("toobig")
            use(Zip(z), z.entries().asSequence().filterNot(ZipEntry::isDirectory).map { it.name }.toList())
        }
    } catch (e: java.util.zip.ZipException) { throw CannotRead("damaged") }

    /** Apple's export opens with a description of itself that runs to a few pages. */
    private const val LOOK = 64 * 1024
    private const val SMALL = 256 shl 20
    private const val LIMIT = 16L shl 30
    private val NOTHING = Collect("import:none", "none", ZoneId.of("UTC"))
}
