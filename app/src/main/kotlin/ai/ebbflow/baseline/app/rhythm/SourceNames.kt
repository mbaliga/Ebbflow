package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.data.KeySource
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.PhoneStates
import ai.ebbflow.rhythm.SourceRef
import android.content.Context
import android.os.Build

/** What to call a device or an app: its own name where it has one, and `This phone` for this one. */
class SourceNames(private val names: Map<String, String> = emptyMap(), private val kinds: Map<String, DeviceKind> = emptyMap()) {
    fun of(id: String): String = names[id] ?: id.substringAfter(':').substringAfterLast('.').replaceFirstChar(Char::uppercase)
    fun kindOf(id: String): DeviceKind = kinds[id] ?: DeviceKind.UNKNOWN

    /** Inside a sentence: `this phone`, but `Pixel Watch 3`. */
    fun inline(id: String): String = of(id).let { if (it == THIS_PHONE) "this phone" else it }

    val devices: Set<String> get() = kinds.keys

    companion object {
        const val THIS_PHONE = "This phone"

        fun of(context: Context, rows: List<KeySource>): SourceNames {
            val names = HashMap<String, String>(); val kinds = HashMap<String, DeviceKind>()
            fun app(pkg: String): String = when {
                pkg.startsWith("sample.") -> "a sample app"
                pkg == PhoneStates.OWN -> "Ebbflow"
                pkg == "android" || pkg.startsWith("com.android.healthconnect.phone") -> "Android"
                else -> runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg.substringAfterLast('.'))
            }
            rows.distinctBy { listOf(it.app, it.device, it.deviceKind) }.forEach { r ->
                val ref = SourceRef(r.app ?: r.device ?: r.src, r.device.takeIf { r.app != null }, r.deviceKind?.let(DeviceKind::valueOf) ?: DeviceKind.UNKNOWN)
                kinds[ref.deviceId] = ref.kind
                val device = ref.device
                names[ref.deviceId] = when {
                    ref.kind == DeviceKind.PHONE && (device == null || device.endsWith(Build.MODEL, ignoreCase = true)) -> THIS_PHONE
                    device != null -> device
                    else -> app(ref.app)
                }
                names["via:${ref.app}"] = app(ref.app)
            }
            return SourceNames(names, kinds)
        }
    }
}
