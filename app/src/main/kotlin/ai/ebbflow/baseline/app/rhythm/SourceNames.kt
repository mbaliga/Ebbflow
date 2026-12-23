package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.PhoneStates
import ai.ebbflow.rhythm.SourceRef
import android.content.Context
import android.os.Build

/** What to call a device or an app: its own name where it has one, and `This phone` for this one. */
class SourceNames(private val names: Map<String, String> = emptyMap(), private val kinds: Map<String, DeviceKind> = emptyMap()) {
    fun of(id: String): String = names[id] ?: OWN[id.substringAfter("via:")] ?: id.substringAfter(':').substringAfterLast('.').replaceFirstChar(Char::uppercase)
    fun kindOf(id: String): DeviceKind = kinds[id] ?: DeviceKind.UNKNOWN
    val devices: Set<String> get() = kinds.keys

    companion object {
        const val THIS_PHONE = "This phone"

        /** What Ebbflow reads for itself, by the name each reading carries. */
        private val OWN = mapOf("import:usage" to THIS_PHONE, "import:usage-daily" to THIS_PHONE, "import:phone" to THIS_PHONE, "import:phone-looks" to THIS_PHONE, "ebbflow" to "EEG headset", "me" to "You", "sample:ebbflow" to "Samples")

        fun of(context: Context, refs: List<SourceRef>): SourceNames {
            val names = HashMap<String, String>(); val kinds = HashMap<String, DeviceKind>()
            fun app(pkg: String): String = when {
                pkg.startsWith("sample.") -> "Sample app"
                pkg == PhoneStates.OWN -> "Ebbflow"
                pkg == "android" || pkg.startsWith("com.android.healthconnect.phone") -> "Android"
                else -> runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg.substringAfterLast('.'))
            }
            for (ref in refs) {
                kinds[ref.deviceId] = ref.kind
                val device = ref.device
                names[ref.deviceId] = when {
                    ref.kind == DeviceKind.PHONE && (device == null || device.endsWith(Build.MODEL, ignoreCase = true)) -> THIS_PHONE
                    device != null -> device
                    else -> app(ref.app)
                }
                names["via:${ref.app}"] = app(ref.app)
            }
            FeedSource.PRODUCERS.forEach { p -> p.packages.forEach { names["via:app:$it"] = p.name } }
            return SourceNames(names, kinds)
        }
    }
}
