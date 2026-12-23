package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ui.theme.Radium
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.SignalNormal
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Small section heading inside a screen. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = LocalHyleColors.current.textMid,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, mid: Boolean = false) {
    val c = LocalHyleColors.current
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (mid) c.textMid else c.textHigh, modifier = modifier)
}

/** "1 day", "3 days", "1,204 readings". */
fun plural(n: Number, one: String, many: String = one + "s"): String =
    "%,d %s".format(n.toLong(), if (n.toLong() == 1L) one else many)

/**
 * The usual range in words. With only a few days, or a range that has not opened up yet, it says what
 * has been seen so far instead of pretending to know a range.
 */
fun usualRange(low: Double, high: Double, center: Double, unit: String, days: Int): String =
    if (days < 3 || low == high) "So far ${formatValue(center, unit)}, from ${plural(days, "day")}"
    else "Usually ${formatValue(low, unit)} to ${formatValue(high, unit)}"

/** For a habit that skips days: how often it happens says more than a range that starts at zero. */
fun howOften(n: SignalNormal): String =
    if ((n.activeDays ?: 0) == 0) "Not in the last ${n.n} days" else "On ${n.activeDays} of the last ${n.n} days, about ${formatValue(n.centerActive ?: 0.0, n.unit)}"

/** Readable value in the signal's own unit. */
fun formatValue(value: Double, unit: String): String = when (unit) {
    "min" -> if (value >= 90) "${(value / 60).toInt()} h ${(value % 60).roundToInt()} min" else "${value.roundToInt()} min"
    "min_after_midnight" -> {
        val m = ((value % 1440) + 1440) % 1440
        "%d:%02d".format((m / 60).toInt(), (m % 60).roundToInt().coerceAtMost(59))
    }
    ai.ebbflow.rhythm.ChangeDetector.DAYS_A_WEEK -> "%.1f days a week".format(value)
    "fraction" -> "${(value * 100).roundToInt()}%"
    "count" -> if (abs(value) >= 1000) "%,d".format(value.roundToInt()) else value.roundToInt().toString()
    "m" -> if (value >= 1000) "%.1f km".format(value / 1000) else "${value.roundToInt()} m"
    else -> if (abs(value) >= 100) "${value.roundToInt()} $unit" else "%.1f $unit".format(value)
}

/**
 * Where today sits against normal: the usual range (low to high) as a filled bar, the median as a
 * tick, and today as a radium point. Position, not hue, carries the meaning.
 */
@Composable
fun BandBar(normal: SignalNormal, today: Double?, modifier: Modifier = Modifier) {
    val c = LocalHyleColors.current
    Canvas(modifier.fillMaxWidth().height(28.dp)) {
        val spanLow = minOf(normal.low - normal.spread, today ?: normal.low)
        val spanHigh = maxOf(normal.high + normal.spread, today ?: normal.high)
        val span = (spanHigh - spanLow).takeIf { it > 0 } ?: 1.0
        fun x(v: Double) = ((v - spanLow) / span * size.width).toFloat()
        val mid = size.height / 2
        drawLine(c.outline, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 2.dp.toPx())
        drawRoundRect(
            c.violetDim, topLeft = Offset(x(normal.low), mid - 6.dp.toPx()),
            size = Size(x(normal.high) - x(normal.low), 12.dp.toPx()), cornerRadius = CornerRadius(6.dp.toPx()),
        )
        drawLine(c.violet, Offset(x(normal.center), mid - 9.dp.toPx()), Offset(x(normal.center), mid + 9.dp.toPx()), strokeWidth = 2.dp.toPx())
        if (today != null) {
            drawCircle(Radium.copy(alpha = 0.25f), radius = 11.dp.toPx(), center = Offset(x(today), mid))
            drawCircle(Radium, radius = 5.dp.toPx(), center = Offset(x(today), mid))
        }
    }
}

/** The last days as a line over the usual range, so a change is visible as leaving the band. */
@Composable
fun DayTrail(days: Map<LocalDate, Double>, normal: SignalNormal?, modifier: Modifier = Modifier) {
    val c = LocalHyleColors.current
    if (days.size < 2) return
    Canvas(modifier.fillMaxWidth().height(56.dp)) {
        val values = days.values
        val lo = minOf(values.min(), normal?.low ?: values.min())
        val hi = maxOf(values.max(), normal?.high ?: values.max())
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val first = days.keys.first().toEpochDay()
        val total = (days.keys.last().toEpochDay() - first).coerceAtLeast(1)
        fun x(d: LocalDate) = (d.toEpochDay() - first).toFloat() / total * size.width
        fun y(v: Double) = (size.height - ((v - lo) / span * size.height)).toFloat()
        if (normal != null) {
            drawRect(c.violetDim, topLeft = Offset(0f, y(normal.high)), size = Size(size.width, y(normal.low) - y(normal.high)))
        }
        val path = Path()
        days.entries.forEachIndexed { i, (d, v) -> if (i == 0) path.moveTo(x(d), y(v)) else path.lineTo(x(d), y(v)) }
        drawPath(path, c.textHigh.copy(alpha = 0.8f), style = Stroke(width = 1.5.dp.toPx()))
        val (lastDay, lastValue) = days.entries.last()
        drawCircle(Radium, radius = 3.5.dp.toPx(), center = Offset(x(lastDay), y(lastValue)))
    }
}

/** 24 cells from midnight: how much of the signal happens in each hour. The current hour is ringed. */
@Composable
fun HourStrip(hourly: List<Double?>, nowHour: Int, modifier: Modifier = Modifier) {
    val c = LocalHyleColors.current
    if (hourly.size != 24 || hourly.all { it == null }) return
    val busiest = hourly.withIndex().filter { it.value != null }.sortedByDescending { it.value }.take(3).map { it.index }.sorted()
    Canvas(modifier.fillMaxWidth().height(24.dp).semantics {
        contentDescription = "Across the day, most of it happens around " + busiest.joinToString { "$it:00" }
    }) {
        val max = hourly.filterNotNull().maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val w = size.width / 24
        hourly.forEachIndexed { h, v ->
            val share = ((v ?: 0.0) / max).toFloat()
            val barH = (size.height - 4.dp.toPx()) * share
            drawRoundRect(
                if (v == null) c.outline else c.violet.copy(alpha = 0.35f + 0.65f * share),
                topLeft = Offset(h * w + 1, size.height - barH - 2), size = Size(w - 2, maxOf(barH, 2f)),
                cornerRadius = CornerRadius(2f),
            )
            if (h == nowHour) {
                drawRoundRect(Radium, topLeft = Offset(h * w, 0f), size = Size(w, size.height),
                    cornerRadius = CornerRadius(3f), style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/** A category's mark. Each category has its own shape, so nothing depends on telling hues apart. */
fun DrawScope.categoryMark(category: Category, center: Offset, r: Float, color: Color, filled: Boolean = true) {
    val style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.5f)
    fun poly(n: Int, rot: Double): Path = Path().apply {
        for (i in 0 until n) {
            val a = rot + i * 2 * Math.PI / n
            val p = Offset(center.x + (r * cos(a)).toFloat(), center.y + (r * sin(a)).toFloat())
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    when (category) {
        Category.ACTIVITY -> drawPath(poly(3, -Math.PI / 2), color, style = style)
        Category.HEART -> drawCircle(color, r, center, style = style)
        Category.SLEEP -> drawPath(poly(4, Math.PI / 4), color, style = style)
        Category.MIND -> drawPath(poly(6, 0.0), color, style = style)
        Category.DEVICE -> drawPath(poly(4, 0.0), color, style = style)
        Category.PRACTICE -> drawPath(poly(5, -Math.PI / 2), color, style = style)
        Category.CONTEXT, Category.OTHER -> drawPath(poly(8, Math.PI / 8), color, style = style)
    }
}

fun Category.title(): String = when (this) {
    Category.ACTIVITY -> "Activity"
    Category.HEART -> "Heart"
    Category.SLEEP -> "Sleep"
    Category.MIND -> "Mind"
    Category.DEVICE -> "Phone"
    Category.PRACTICE -> "Practice"
    Category.CONTEXT -> "Context"
    Category.OTHER -> "Other"
}

@Composable
fun Gap(modifier: Modifier = Modifier) = Column(modifier.padding(4.dp)) {}
