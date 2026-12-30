package ai.ebbflow.baseline.app.now

import ai.ebbflow.eeg.OwnRest
import android.content.Context
import android.content.pm.PackageManager
import com.asystemofcells.rhythmnow.RhythmNowContract
import com.asystemofcells.rhythmnow.RhythmNowProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

/**
 * What the live reading needs to remember, and nothing it ever said: what the person taught it, which apps may ask, and
 * where the bubble sits. It belongs to this phone and this headset, so it is in no export and no backup.
 */
class NowStore private constructor(private val app: Context) {
    private val prefs = app.getSharedPreferences("now", Context.MODE_PRIVATE)

    data class Kept(val own: OwnRest?, /** Package to the fingerprint of whoever signed it when it was switched on. */ val apps: Map<String, String>, val bubble: Boolean)

    private val _kept = MutableStateFlow(load())
    val kept: StateFlow<Kept> = _kept.asStateFlow()

    private fun load() = Kept(OwnRest.read(prefs.getString(OWN, null)), prefs.getStringSet(APPS, null).orEmpty().mapNotNull { it.split('=').takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }.toMap(), prefs.getBoolean(BUBBLE, false))

    fun teach(own: OwnRest) { prefs.edit().putString(OWN, own.write()).apply(); _kept.value = load() }
    fun bubble(on: Boolean) { prefs.edit().putBoolean(BUBBLE, on).apply(); _kept.value = load() }

    fun share(pkg: String, on: Boolean) {
        val by = signer(pkg); val apps = _kept.value.apps.toMutableMap()
        if (on && by != null) apps[pkg] = by else apps -= pkg
        prefs.edit().putStringSet(APPS, apps.map { "${it.key}=${it.value}" }.toSet()).apply(); _kept.value = load()
        RhythmNowProvider.changed(app)
    }

    /** Asked for every read. Another app that took over the name after an uninstall has another signer. */
    fun allowed(pkg: String): Boolean { val by = _kept.value.apps[pkg] ?: return false; return by == signer(pkg) }

    private fun signer(pkg: String): String? = runCatching {
        val all = app.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.map { it.toByteArray() }?.takeIf { it.isNotEmpty() } ?: return null
        all.map { c -> MessageDigest.getInstance("SHA-256").digest(c).joinToString("") { "%02x".format(it) } }.sorted().joinToString("+")
    }.getOrNull()

    /** Apps on this phone that ask to follow the reading, by package. */
    fun readers(): List<Pair<String, String>> = app.packageManager.run {
        getPackagesHoldingPermissions(arrayOf(RhythmNowContract.PERMISSION), 0).filter { it.packageName != app.packageName }.map { it.packageName to (it.applicationInfo?.let(::getApplicationLabel)?.toString() ?: it.packageName) }.sortedBy { it.second }
    }

    /** Which side the bubble sits on, and how far down, as a share of the screen: a turned phone keeps its place. */
    var side: Int get() = prefs.getInt(SIDE, 1); set(v) = prefs.edit().putInt(SIDE, v).apply()
    var down: Float get() = prefs.getFloat(DOWN, .3f); set(v) = prefs.edit().putFloat(DOWN, v).apply()

    fun clear() { prefs.edit().clear().commit(); _kept.value = load(); RhythmNowProvider.changed(app) }

    companion object {
        private const val OWN = "own"; private const val APPS = "apps"; private const val BUBBLE = "bubble"; private const val SIDE = "side"; private const val DOWN = "down"
        @Volatile private var one: NowStore? = null
        fun get(context: Context): NowStore = one ?: synchronized(this) { one ?: NowStore(context.applicationContext).also { one = it } }
    }
}
