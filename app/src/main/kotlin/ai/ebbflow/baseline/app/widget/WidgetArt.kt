package ai.ebbflow.baseline.app.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.asystemofcells.widgetkit.Art

// Three quiet drawings in the widget's own ink. Everything they show is also said in words.

private fun ink(night: Boolean) = if (night) 0xFFECE8E4.toInt() else 0xFF17171C.toInt()
private fun quiet(night: Boolean) = if (night) 0xFF6E6E7A.toInt() else 0xFFA0A0AB.toInt()

private fun rail(night: Boolean) = if (night) 0xFF2C2C34.toInt() else 0xFFE3E3E8.toInt()

/** Seven nights side by side, each as long as the sleep was and as high or low as it lay on the clock: earlier is higher. The last is in full ink. */
internal class NightsArt(private val nights: List<NightFact>, private val day: Long) : Art {
    override fun draw(canvas: Canvas, w: Int, h: Int, dp: Float, night: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val told = nights.filter { it.mid != null }; if (told.isEmpty()) return
        val from = told.minOf { it.mid!! - it.minutes / 2f }; val span = (told.maxOf { it.mid!! + it.minutes / 2f } - from).coerceAtLeast(1f)
        val step = w / Facts.NIGHTS.toFloat(); val wide = (step * .56f).coerceAtMost(12 * dp); val pad = 2 * dp
        fun y(at: Float) = pad + (at - from) / span * (h - 2 * pad)
        for (i in 0 until Facts.NIGHTS) {
            val d = day - (Facts.NIGHTS - 1) + i; val x = step * (i + .5f); val n = told.firstOrNull { it.day == d }
            p.color = if (d == day) ink(night) else quiet(night)
            // A night nobody recorded is a dot, not a short night.
            if (n == null) canvas.drawCircle(x, h / 2f, 1.6f * dp, p)
            else canvas.drawRoundRect(RectF(x - wide / 2, y(n.mid!! - n.minutes / 2f), x + wide / 2, y(n.mid + n.minutes / 2f)), wide / 2, wide / 2, p)
        }
    }
}

/** The share of good signal from the recording's start to its end. The pale column behind each is all of it. */
internal class SignalArt(private val slices: List<Int>) : Art {
    override fun aspect() = 1.25f
    override fun draw(canvas: Canvas, w: Int, h: Int, dp: Float, night: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val step = w / slices.size.toFloat(); val wide = (step * .6f).coerceAtMost(8 * dp); val tall = minOf(h.toFloat(), w / aspect()); val top = (h - tall) / 2
        slices.forEachIndexed { i, s ->
            val x = step * (i + .5f); val r = wide / 2
            p.color = rail(night); canvas.drawRoundRect(RectF(x - r, top, x + r, top + tall), r, r, p)
            p.color = ink(night); canvas.drawRoundRect(RectF(x - r, top + (tall - wide) * (1 - s / 100f), x + r, top + tall), r, r, p)
        }
    }
}

/** A headset: solid while it records, an outline while it doesn't. */
internal class HeadsetArt(private val on: Boolean) : Art {
    override fun draw(canvas: Canvas, w: Int, h: Int, dp: Float, night: Boolean) {
        val s = minOf(w, h) / 100f; canvas.translate((w - 100 * s) / 2, (h - 100 * s) / 2); canvas.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink(night); strokeWidth = 4f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; style = Paint.Style.STROKE }
        canvas.drawPath(Path().apply { moveTo(17f, 58f); lineTo(17f, 50f); arcTo(RectF(17f, 15f, 83f, 81f), 180f, 180f); lineTo(83f, 58f) }, p)
        if (on) p.style = Paint.Style.FILL_AND_STROKE
        canvas.drawRoundRect(RectF(12f, 54f, 30f, 86f), 9f, 9f, p); canvas.drawRoundRect(RectF(70f, 54f, 88f, 86f), 9f, 9f, p)
    }
}
