package ai.ebbflow.baseline.app.now

import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.eeg.NowReading
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.asystemofcells.hyle.RadiantHues
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The reading, floating over other apps while a headset records. Drag it to either side, tap it for the headset
 * page, or drop it on the cross to switch it off.
 *
 * It is an overlay, which the person allows on Android's own page. Android's notification bubbles only take conversations,
 * and the app bubbles of Android 17 hold a whole app and only open by hand. Without the permission the notification says
 * the same words.
 */
class Bubble(private val context: Context) {
    // Android wants an overlay's window to come from a context that knows it is one.
    private val windows by lazy { context.createWindowContext(context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }
    private val manager by lazy { windows.getSystemService(WindowManager::class.java) }
    private val store = NowStore.get(context)
    private var view: Cells? = null
    private var cross: Cross? = null
    private val place = WindowManager.LayoutParams(0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply(::free)
    private val turned = object : ComponentCallbacks { override fun onConfigurationChanged(c: Configuration) { settle() }; @Deprecated("Android's own") override fun onLowMemory() {} }

    /** Measured from the corner of the screen itself, bars and notch included. */
    private fun free(p: WindowManager.LayoutParams) { p.gravity = Gravity.TOP or Gravity.START; p.title = "Ebbflow"; p.fitInsetsTypes = 0; p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }

    private fun dp(v: Float) = (v * windows.resources.displayMetrics.density).roundToInt()

    fun show(s: NowHub.State) {
        val v = view ?: runCatching {
            Cells(windows).also { c ->
                place.width = dp(SIZE); place.height = dp(SIZE); val r = room(); spot(r); manager.addView(c, place)
                view = c; c.setOnTouchListener(Hand()); windows.registerComponentCallbacks(turned)
                c.setOnClickListener { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.OPEN, MainActivity.HEADSET)) }
                // What a finger can drag, a screen reader can ask for.
                c.accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.addAction(AccessibilityNodeInfo.AccessibilityAction(MOVE, "Other side")); info.addAction(AccessibilityNodeInfo.AccessibilityAction(OFF, "Switch off")) }
                    override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean = when (action) { MOVE -> { store.side = 1 - store.side; settle(); true }; OFF -> { store.bubble(false); true }; else -> super.performAccessibilityAction(host, action, args) }
                }
            }
        }.getOrNull() ?: return // Taken back between asking and showing.
        v.say(s.reading, s.sample)
    }

    fun hide() {
        val v = view ?: return; view = null; drop()
        runCatching { windows.unregisterComponentCallbacks(turned) }; v.rest(); runCatching { manager.removeViewImmediate(v) }
    }

    /** The part of the screen that no bar and no notch covers. */
    private fun room(): Rect { val m = manager.maximumWindowMetrics; val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); return Rect(m.bounds.left + i.left, m.bounds.top + i.top, m.bounds.right - i.right, m.bounds.bottom - i.bottom) }
    private fun spot(r: Rect) { place.x = if (store.side == 0) r.left + dp(EDGE) else r.right - place.width - dp(EDGE); place.y = r.top + ((r.height() - place.height) * store.down.coerceIn(0f, 1f)).roundToInt() }
    private fun settle() { val v = view ?: return; spot(room()); runCatching { manager.updateViewLayout(v, place) } }
    private fun drop() { cross?.let { runCatching { manager.removeViewImmediate(it) } }; cross = null }

    private inner class Hand : View.OnTouchListener {
        private val slop = ViewConfiguration.get(windows).scaledTouchSlop
        private var x0 = 0f; private var y0 = 0f; private var px = 0; private var py = 0; private var moving = false; private var over = false

        @SuppressLint("ClickableViewAccessibility") // A tap ends in performClick, below.
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; px = place.x; py = place.y; moving = false; over = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0; val dy = e.rawY - y0
                    if (!moving && hypot(dx, dy) > slop) { moving = true; offer() }
                    if (moving) {
                        place.x = px + dx.roundToInt(); place.y = py + dy.roundToInt(); runCatching { manager.updateViewLayout(v, place) }
                        val now = onCross(); if (now != over) { over = now; cross?.lit(now); if (now) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moving) v.performClick() else if (over) { drop(); store.bubble(false) } else keep()
                MotionEvent.ACTION_CANCEL -> if (moving) keep()
            }
            return true
        }

        private fun keep() { drop(); val r = room(); store.side = if (place.x + place.width / 2 < r.centerX()) 0 else 1; store.down = ((place.y - r.top).toFloat() / (r.height() - place.height)).coerceIn(0f, 1f); settle() }
        private fun offer() {
            val r = room(); val c = Cross(windows); val size = dp(CROSS)
            val p = WindowManager.LayoutParams(size, size, r.centerX() - size / 2, r.bottom - size - dp(28f), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply(::free)
            if (runCatching { manager.addView(c, p) }.isSuccess) cross = c
        }
        private fun onCross(): Boolean { val r = room(); val cx = r.centerX(); val cy = r.bottom - dp(28f) - dp(CROSS) / 2; return cross != null && hypot((place.x + place.width / 2 - cx).toFloat(), (place.y + place.height / 2 - cy).toFloat()) < dp(CROSS) * .75f }
    }

    /**
     * Seven cells. At rest they lie apart, while concentrating they draw together into one lit body, and when nothing can be said
     * only their outlines are left. The shape says it, so no colour has to be told from another.
     */
    internal class Cells(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = WHITE }
        private var together = 0f; private var known = false; private var sample = false; private var moving: ValueAnimator? = null
        private val one = Path()

        fun say(r: NowReading, sample: Boolean) {
            contentDescription = NowWords.of(r) + if (sample) ", made-up headset" else ""
            if (known != (r.state != null) || this.sample != sample) { known = r.state != null; this.sample = sample; invalidate() }
            val to = r.level?.let { it / 100f } ?: 0f; if (kotlin.math.abs(to - together) < .01f) return
            moving?.cancel(); moving = ValueAnimator.ofFloat(together, to).apply { duration = 900; addUpdateListener { together = it.animatedValue as Float; invalidate() }; start() } // At once when the person asked for less motion.
        }

        fun rest() { moving?.cancel(); moving = null }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val r = minOf(width, height) / 2f - 2 * d; val x = width / 2f; val y = height / 2f
            fill.color = GROUND; c.drawPath(cell(x, y, r, .16f), fill)
            line.color = WHITE; line.alpha = 70; line.strokeWidth = d; line.pathEffect = null; c.drawPath(one, line)
            val fit = if (sample) .82f else 1f; val up = if (sample) y - r * .22f else y; val far = r * fit * (.60f - .25f * together); val size = r * fit * (.13f + .10f * together)
            val ink = mix(WHITE, RADIUM, if (known) together else 0f)
            if (known && together > .55f) { fill.color = RADIUM; fill.alpha = ((together - .55f) * 130).roundToInt(); c.drawPath(cell(x, up, far + size * 1.7f), fill) }
            for (i in 0..6) {
                val a = PI / 3 * i + .12; cell(if (i == 6) x else x + far * cos(a).toFloat(), if (i == 6) up else up + far * sin(a).toFloat(), size)
                if (known) { fill.color = ink; fill.alpha = (150 + 105 * together).roundToInt(); c.drawPath(one, fill) }
                else { line.color = WHITE; line.alpha = 190; line.strokeWidth = 1.2f * d; line.pathEffect = DashPathEffect(floatArrayOf(2 * d, 2 * d), 0f); c.drawPath(one, line) }
            }
            if (sample) { word.textSize = 10 * d; c.drawText("Sample", x, y + r * .80f, word) }
        }

        private fun mix(a: Int, b: Int, t: Float): Int {
            fun m(s: Int) = (((a shr s) and 255) + (((b shr s) and 255) - ((a shr s) and 255)) * t).roundToInt() shl s
            return (255 shl 24) or m(16) or m(8) or m(0)
        }

        /** Hyle's cell: six straight walls, a little taller than wide, soft at the corners. */
        private fun cell(cx: Float, cy: Float, r: Float, soft: Float = .3f): Path {
            fun px(i: Int) = cx + r * .94f * cos(PI / 3 * i + PI / 6 + .12).toFloat()
            fun py(i: Int) = cy + r * 1.06f * sin(PI / 3 * i + PI / 6 + .12).toFloat()
            one.reset()
            for (i in 0..5) { val bx = px(i); val by = py(i); val ax = bx + (px(i - 1) - bx) * soft; val ay = by + (py(i - 1) - by) * soft; if (i == 0) one.moveTo(ax, ay) else one.lineTo(ax, ay); one.quadTo(bx, by, bx + (px(i + 1) - bx) * soft, by + (py(i + 1) - by) * soft) }
            one.close(); return one
        }
    }

    private class Cross(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }; private var on = false
        fun lit(v: Boolean) { on = v; invalidate() }
        override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density; val x = width / 2f; val y = height / 2f; val r = width / 2f - d; p.style = Paint.Style.FILL; p.color = if (on) WHITE else GROUND; c.drawCircle(x, y, if (on) r else r * .86f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = if (on) GROUND else WHITE; val k = r * .28f; c.drawLine(x - k, y - k, x + k, y + k, p); c.drawLine(x + k, y - k, x - k, y + k, p) }
    }

    companion object {
        private const val SIZE = 68f; private const val EDGE = 6f; private const val CROSS = 72f
        private const val GROUND = 0xF207070A.toInt(); private const val WHITE = 0xFFF4F4F7.toInt()
        private val RADIUM = RadiantHues.RADIUM.toInt()
        private val MOVE = View.generateViewId(); private val OFF = View.generateViewId()

        /** Ebbflow itself is in front, where the page says it and a bubble would only cover it. */
        val inApp = MutableStateFlow(false)

        fun allowed(context: Context): Boolean = Settings.canDrawOverlays(context)
    }
}
