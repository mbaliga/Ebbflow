package ai.ebbflow.rhythm

/** What the phone said happened: an app came to the front, left it, or the screen went dark. */
data class UsageEvent(val pkg: String?, val atMs: Long, val type: Type) {
    enum class Type { FRONT, BACK, DARK }
}

data class AppSession(val pkg: String, val span: Span, /** False when it began before the window. */ val startedHere: Boolean)

/**
 * Turns foreground events into sessions inside one reading window.
 *
 * Readings are taken every few hours, so an app is often open across the edge of a window. The events of
 * a while before the window ([LEAD_MS]) are read too, and the session is cut at the edge: the part inside
 * counts here, the part before was counted last time, and the session is counted as begun only once.
 */
object UsageSessions {
    const val LEAD_MS = 6L * 3_600_000
    /** From one screen of an app to the next takes a moment. Longer away is another visit. */
    private const val SAME_VISIT_MS = 5_000L
    private const val MAX_SESSION_MS = 6L * 3_600_000

    fun sessions(events: List<UsageEvent>, from: Long, to: Long): List<AppSession> {
        class Raw(val pkg: String, val span: Span, /** The same visit on another of the app's screens. */ val on: Boolean)
        val raw = mutableListOf<Raw>(); var on = false; var dark = false
        var pkg: String? = null
        var since = 0L
        fun close(at: Long) {
            val p = pkg ?: return
            // Longer than six hours is almost always a missed event; cap it rather than invent a day.
            if (at > since) raw += Raw(p, Span(since, minOf(at, since + MAX_SESSION_MS)), on)
            pkg = null
        }
        for (e in events.filter { it.atMs < to }.sortedBy { it.atMs }) when (e.type) {
            UsageEvent.Type.FRONT -> if (pkg != e.pkg) { close(e.atMs); pkg = e.pkg; since = e.atMs; on = !dark && raw.lastOrNull()?.let { it.pkg == e.pkg && e.atMs - it.span.end <= SAME_VISIT_MS } == true; dark = false }
            UsageEvent.Type.BACK -> if (pkg == e.pkg) close(e.atMs)
            UsageEvent.Type.DARK -> { close(e.atMs); dark = true }
        }
        close(to)
        return raw.mapNotNull { r ->
            val s = r.span
            val start = maxOf(s.start, from); val end = minOf(s.end, to)
            if (end > start) AppSession(r.pkg, Span(start, end), startedHere = s.start >= from && !r.on) else null
        }
    }
}
