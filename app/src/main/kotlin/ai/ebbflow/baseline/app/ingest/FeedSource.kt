package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.rhythm.Absent
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Reconcile
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.SignalKind
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri

/**
 * Reads the rhythm feeds of A System of Cells apps on this phone (rhythm-feed/1, Shared-Libraries-asoc
 * docs/RHYTHM_FEED.md). Each app serves hourly totals of its own use through a read-only provider, guarded
 * by a permission the person grants to Ebbflow app by app. Nothing is read from an app they have not allowed.
 */
class FeedSource(private val context: Context) {

    /** An app Ebbflow knows how to read. [prefix] is the only key prefix accepted from it. */
    data class Producer(val name: String, val packages: List<String>, val prefix: String, val what: String)

    data class Status(val producer: Producer, val installedPackage: String?, val granted: Boolean, /** Installed, but from before it had a feed. */ val old: Boolean = false)

    data class Read(val observations: List<Observation>, val kinds: List<SignalKind>, val labels: Map<String, String>)

    fun statuses(): List<Status> = PRODUCERS.map { p ->
        val pkg = p.packages.firstOrNull { installed(it) }
        Status(p, pkg, pkg != null && granted(pkg), old = pkg != null && context.packageManager.resolveContentProvider(pkg + AUTHORITY_SUFFIX, 0) == null)
    }

    fun permissionFor(pkg: String) = pkg + PERMISSION_SUFFIX

    fun granted(pkg: String): Boolean =
        context.checkSelfPermission(permissionFor(pkg)) == PackageManager.PERMISSION_GRANTED

    private fun installed(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0); true
    }.getOrDefault(false)

    /** Everything the app serves from [sinceMs] on, in pages. Throws if the provider refuses. */
    fun read(producer: Producer, pkg: String, sinceMs: Long): Read {
        val base = Uri.parse("content://$pkg$AUTHORITY_SUFFIX")
        val kinds = mutableListOf<SignalKind>()
        val labels = mutableMapOf<String, String>()
        context.contentResolver.query(base.buildUpon().appendPath("signals").build(), null, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                parseSignal(producer, c.str("key"), c.str("label"), c.str("unit"), c.str("category"), c.str("rollup"))?.let {
                    kinds += it; labels[it.key] = it.label
                }
            }
        }
        val out = mutableListOf<Observation>()
        var since = sinceMs
        while (true) {
            val uri = base.buildUpon().appendPath("observations")
                .appendQueryParameter("since", since.toString())
                .appendQueryParameter("limit", PAGE.toString()).build()
            val page = mutableListOf<FeedRow>()
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    page += FeedRow(
                        id = c.str("id"), key = c.str("key"), at = c.long("at"), until = c.longOrNull("until"),
                        value = c.double("value"), unit = c.str("unit"), res = c.str("res"), zone = c.str("zone"),
                        algo = c.strOrNull("algo"), retracted = c.longOrNull("retracted"), supersedes = c.strOrNull("supersedes"),
                    )
                }
            }
            page.mapNotNullTo(out) { toObservation(producer, pkg, it) }
            if (page.size < PAGE) break
            val last = page.last().at
            if (last <= since) break // a page of one instant: stop rather than loop
            since = last
        }
        return Read(out, kinds, labels)
    }

    private fun Cursor.idx(name: String) = getColumnIndex(name)
    private fun Cursor.str(name: String): String = idx(name).takeIf { it >= 0 }?.let { getString(it) } ?: ""
    private fun Cursor.strOrNull(name: String): String? = idx(name).takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }
    private fun Cursor.long(name: String): Long = idx(name).takeIf { it >= 0 }?.let { getLong(it) } ?: 0L
    private fun Cursor.longOrNull(name: String): Long? = idx(name).takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) }
    private fun Cursor.double(name: String): Double = idx(name).takeIf { it >= 0 }?.let { getDouble(it) } ?: Double.NaN

    /** One row as the provider served it. */
    data class FeedRow(
        val id: String, val key: String, val at: Long, val until: Long?, val value: Double, val unit: String,
        val res: String, val zone: String, val algo: String?, val retracted: Long?, val supersedes: String?,
    )

    companion object {
        const val AUTHORITY_SUFFIX = ".rhythmfeed"
        const val PERMISSION_SUFFIX = ".permission.READ_RHYTHM_FEED"
        const val PAGE = 5000
        private val KEY = Regex("^[a-z0-9]+([._:-][a-z0-9]+)*$")
        private const val MAX_SPAN_MS = 24L * 3_600_000L

        val PRODUCERS = listOf(
            Producer("Liftoff", listOf("com.bos.sphere"), "liftoff", "How often you opened apps, searched and went home, hour by hour."),
            Producer("Runout", listOf("com.runout.app"), "runout", "How long you listened and how often you started, hour by hour."),
            Producer("Bocal", listOf("com.asoc.bocal", "com.asoc.bocal.beta"), "bocal", "How long you practised and how often, hour by hour."),
        )

        /** The source name Ebbflow records for readings from [pkg], so they can be withdrawn together. */
        fun srcFor(pkg: String) = "app:$pkg"

        /**
         * A served row as a reading, or null when it breaks the contract: a key outside the app's own
         * prefix, an impossible time span or value. Rows the app has withdrawn arrive withdrawn.
         */
        fun toObservation(producer: Producer, pkg: String, r: FeedRow): Observation? {
            if (!KEY.matches(r.key) || !r.key.startsWith(producer.prefix + ".")) return null
            if (r.id.isBlank() || r.at <= 0 || r.value.isNaN() || r.value.isInfinite() || r.value < 0) return null
            if (r.until != null && (r.until < r.at || r.until - r.at > MAX_SPAN_MS)) return null
            if (r.unit.isBlank() || r.zone.isBlank()) return null
            val res = when (r.res) {
                "sample" -> Resolution.SAMPLE; "session" -> Resolution.SESSION; "day" -> Resolution.DAY
                else -> return null
            }
            return runCatching {
                Observation(
                    id = "feed-$pkg-${r.id}", key = r.key, atMs = r.at, untilMs = r.until, value = r.value, unit = r.unit,
                    res = res, src = srcFor(pkg), device = pkg, privacy = PrivacyClass.PRIVATE,
                    algo = r.algo ?: "rhythm-feed/1", zone = r.zone, retractedAtMs = r.retracted, retractedBy = r.retracted?.let { Reconcile.BY_SOURCE },
                    supersedes = r.supersedes?.let { "feed-$pkg-$it" },
                )
            }.getOrNull()
        }

        fun parseSignal(producer: Producer, key: String, label: String, unit: String, category: String, rollup: String): SignalKind? {
            if (!KEY.matches(key) || !key.startsWith(producer.prefix + ".")) return null
            val cat = Category.entries.firstOrNull { it.name.equals(category, ignoreCase = true) } ?: Category.OTHER
            val roll = DailyRollup.entries.firstOrNull { it.name.equals(rollup, ignoreCase = true) } ?: DailyRollup.SUM
            val cleanLabel = label.trim().take(40).ifBlank { key }
            return runCatching { 
                // An app that counts something serves nothing on a day it did not happen.
                SignalKind(key, cleanLabel, unit.ifBlank { "value" }, cat, roll, absent = if (roll == DailyRollup.SUM) Absent.ZERO else Absent.UNKNOWN)
            }.getOrNull()
        }
    }
}
