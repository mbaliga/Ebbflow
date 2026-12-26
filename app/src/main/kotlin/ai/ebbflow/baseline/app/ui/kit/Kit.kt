package ai.ebbflow.baseline.app.ui.kit

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.theme.HyleColors
import com.asystemofcells.hyle.theme.LocalHyleColors

/** True when the person asked their phone for less motion. */
val LocalStill = compositionLocalOf { false }
/** A small sound and a tick, one pitch for each place in a menu. Silent when the phone's touch sounds are off. */
val LocalTick = compositionLocalOf<(Int) -> Unit> { {} }

object Type {
    val headline = TextStyle(fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.6).sp)
    val number = TextStyle(fontSize = 52.sp, lineHeight = 56.sp, fontWeight = FontWeight.ExtraLight, letterSpacing = (-1.5).sp, fontFeatureSettings = "tnum")
    val value = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.2).sp, fontFeatureSettings = "tnum")
    val body = TextStyle(fontSize = 16.sp, lineHeight = 22.sp)
    val label = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontFeatureSettings = "tnum")
}

@Composable fun hyle(): HyleColors = LocalHyleColors.current
/** Text so large that a row has to become two lines. */
@Composable fun large(): Boolean = LocalDensity.current.fontScale >= 1.4f

/** Already-large type grows less than the rest, or one number would fill the screen. */
@Composable private fun calm(s: TextStyle): TextStyle { val k = LocalDensity.current.fontScale; val most = if (s.fontSize.value >= 40) 1.3f else if (s.fontSize.value >= 28) 1.5f else return s; return if (k <= most) s else s.copy(fontSize = s.fontSize * (most / k), lineHeight = s.lineHeight * (most / k), letterSpacing = s.letterSpacing * (most / k)) }

@Composable
fun T(text: String, style: TextStyle = Type.body, modifier: Modifier = Modifier, color: Color = Color.Unspecified, align: TextAlign? = null, lines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color = if (color == Color.Unspecified) hyle().textHigh else color, style = calm(style), textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable fun Mid(text: String, style: TextStyle = Type.small, modifier: Modifier = Modifier, align: TextAlign? = null, lines: Int = Int.MAX_VALUE) = T(text, style, modifier, hyle().textMid, align, lines)

/** The name of a page or of a part of one. */
@Composable fun Head(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.headline) = T(text, style, modifier.semantics { heading() })
@Composable fun Part(text: String, modifier: Modifier = Modifier, tip: String? = null, end: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 34.dp, bottom = 6.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Mid(text, Type.label, Modifier.semantics { heading() }); if (tip != null) Tip(tip, text); Spacer(Modifier.weight(1f)); end()
    }
}

fun Modifier.press(label: String? = null, role: Role = Role.Button, enabled: Boolean = true, onClick: () -> Unit): Modifier = this.clickable(enabled = enabled, onClickLabel = label, role = role, onClick = onClick)

/** Sets the word itself on the page's edge, and lets its touch area reach past it. */
fun Modifier.flush(by: Dp = 10.dp): Modifier = this.layout { m, limits ->
    val k = by.roundToPx(); val p = m.measure(limits.copy(minWidth = 0, maxWidth = if (limits.hasBoundedWidth) limits.maxWidth + k else limits.maxWidth))
    layout((p.width - k).coerceIn(limits.minWidth, limits.maxWidth), p.height) { p.place(-k, 0) }
}

/** A button that is only its word. */
@Composable
fun Word(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, strong: Boolean = true, enabled: Boolean = true, color: Color = Color.Unspecified, /** What it is about, for a screen reader, where the same word stands on every row. */ about: String? = null) {
    Box(modifier.then(if (about != null) Modifier.semantics { contentDescription = "$text, $about" } else Modifier).clip(soft).press(enabled = enabled, onClick = onClick).defaultMinSize(48.dp, 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        T(text, Type.label.copy(fontWeight = if (strong) FontWeight.Medium else FontWeight.Normal), color = if (!enabled) hyle().textDisabled else if (color != Color.Unspecified) color else if (strong) hyle().textHigh else hyle().textMid, align = TextAlign.Center)
    }
}

private val soft = GenericShape { s, _ -> val h = s.height; val k = minOf(h * 0.22f, s.width / 4); addPath(cellPath(floatArrayOf(k, 0f, s.width, 0f, s.width - k, h, 0f, h), 0.24f)) }

/** The one main thing to do on a page. */
@Composable
fun Do(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = hyle()
    Box(modifier.clip(soft).background(if (enabled) c.textHigh else c.inset).press(enabled = enabled, onClick = onClick).defaultMinSize(120.dp, 52.dp).padding(horizontal = 26.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        T(text, Type.body.copy(fontWeight = FontWeight.Medium), color = if (enabled) c.ink else c.textDisabled, align = TextAlign.Center)
    }
}

/** Words to choose one from, apart by space alone. The chosen one is brighter and carries a cell. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Words(options: List<String>, chosen: Int, onChoose: (Int) -> Unit, modifier: Modifier = Modifier, start: Dp = 0.dp, near: Dp = 10.dp) {
    val c = hyle(); val tick = LocalTick.current
    FlowRow(modifier.padding(start = start).flush(near)) {
        options.forEachIndexed { i, o ->
            val on = i == chosen
            Row(Modifier.clip(soft).clickable(role = Role.Tab) { if (!on) { tick(i); onChoose(i) } }.semantics { selected = on }.heightIn(min = 48.dp).defaultMinSize(minWidth = if (near < 10.dp) 0.dp else 48.dp).padding(horizontal = near), verticalAlignment = Alignment.CenterVertically) {
                if (on) { Canvas(Modifier.size(9.dp)) { cell(center, size.minDimension / 2, if (c.dark) Radium else c.textHigh) }; Spacer(Modifier.width(7.dp)) }
                T(o, Type.label.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) c.textHigh else c.textMid)
            }
        }
    }
}

/** Many names in one row that runs on past the edge. The chosen one is brought into sight. */
@Composable
fun Strip(options: List<String>, chosen: Int, onChoose: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = hyle(); val tick = LocalTick.current; val still = LocalStill.current; val at = rememberLazyListState()
    LaunchedEffect(chosen, options.size) { if (chosen >= 0) { val to = (chosen - 1).coerceAtLeast(0); if (still) at.scrollToItem(to) else at.animateScrollToItem(to) } }
    LazyRow(modifier.fillMaxWidth(), at, contentPadding = PaddingValues(horizontal = EDGE - 10.dp)) {
        items(options.size) { i -> val on = i == chosen
            Row(Modifier.clip(soft).clickable(role = Role.Tab) { if (!on) { tick(i); onChoose(i) } }.semantics { selected = on }.heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) { T(options[i], Type.label.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) c.textHigh else c.textMid, lines = 1) }
        }
    }
}

/** An explanation, out of the way until it is asked for. */
@Composable
fun Tip(text: String, about: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }; val c = hyle()
    Box(modifier) {
        Box(Modifier.size(48.dp).clip(soft).clickable(onClickLabel = if (open) "Close" else "Explain", role = Role.Button) { open = !open }.semantics { contentDescription = "About $about"; stateDescription = if (open) text else "" }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(17.dp)) {
                drawPath(cellAt(center, size.minDimension / 2), if (open) c.textHigh else c.textMid, style = Stroke(1.2.dp.toPx()))
                hair(Offset(center.x, center.y - 0.5.dp.toPx()), Offset(center.x, center.y + 3.6.dp.toPx()), if (open) c.textHigh else c.textMid, 1.4f)
                drawCircle(if (open) c.textHigh else c.textMid, 0.95.dp.toPx(), Offset(center.x, center.y - 3.4.dp.toPx()))
            }
        }
        if (open) androidx.compose.ui.window.Popup(alignment = Alignment.TopCenter, offset = androidx.compose.ui.unit.IntOffset(0, with(LocalDensity.current) { 46.dp.roundToPx() }), onDismissRequest = { open = false }) {
            T(text, Type.label, Modifier.padding(horizontal = 12.dp).widthIn(max = 280.dp).clip(soft).background(c.textHigh).padding(horizontal = 20.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = c.ink)
        }
    }
}

enum class Mark { BACK, NEXT, SETTINGS, MORE, ADD, CLOSE, SEARCH, CHECK, EDIT }

@Composable
fun Icon(mark: Mark, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Color.Unspecified) {
    val c = hyle(); val ink = if (!enabled) c.textDisabled else if (color != Color.Unspecified) color else c.textHigh
    Box(modifier.size(48.dp).clip(soft).press(enabled = enabled, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) { Canvas(Modifier.size(20.dp)) { mark(mark, ink) } }
}

fun DrawScope.mark(m: Mark, ink: Color) {
    val w = size.width; val h = size.height; val s = 1.6f
    fun l(x0: Float, y0: Float, x1: Float, y1: Float) = hair(Offset(x0 * w, y0 * h), Offset(x1 * w, y1 * h), ink, s)
    when (m) {
        Mark.BACK -> { l(.62f, .16f, .3f, .5f); l(.3f, .5f, .62f, .84f) }
        Mark.NEXT -> { l(.38f, .16f, .7f, .5f); l(.7f, .5f, .38f, .84f) }
        Mark.ADD -> { l(.5f, .12f, .5f, .88f); l(.12f, .5f, .88f, .5f) }
        Mark.CLOSE -> { l(.2f, .2f, .8f, .8f); l(.8f, .2f, .2f, .8f) }
        Mark.CHECK -> { l(.14f, .54f, .4f, .8f); l(.4f, .8f, .88f, .22f) }
        Mark.EDIT -> { l(.16f, .84f, .24f, .6f); l(.24f, .6f, .74f, .12f); l(.74f, .12f, .9f, .28f); l(.9f, .28f, .4f, .76f); l(.4f, .76f, .16f, .84f) }
        Mark.MORE -> listOf(.18f, .5f, .82f).forEach { cell(Offset(w / 2, it * h), 1.9.dp.toPx(), ink) }
        Mark.SEARCH -> { drawCircle(ink, w * .3f, Offset(w * .42f, h * .42f), style = Stroke(s.dp.toPx())); l(.65f, .65f, .9f, .9f) }
        Mark.SETTINGS -> listOf(.22f to .66f, .5f to .3f, .78f to .58f).forEach { (y, x) ->
            l(.06f, y, x - .16f, y); l(x + .16f, y, .94f, y); drawPath(cellAt(Offset(x * w, y * h), w * .13f), ink, style = Stroke(s.dp.toPx()))
        }
    }
}

/** On or off: a cell that is full or empty, with the word beside it said aloud. */
@Composable
fun Switch(on: Boolean, label: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, hint: String? = null, tip: String? = null) {
    val c = hyle(); val still = LocalStill.current
    val at by animateFloatAsState(if (on) 1f else 0f, if (still) snap() else tween(160))
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(role = Role.Switch) { onChange(!on) }.semantics { stateDescription = if (on) "On" else "Off" }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(label); if (hint != null) Mid(hint) }
            Canvas(Modifier.padding(start = 12.dp).size(46.dp, 26.dp)) {
                val k = size.height * .3f; val p = cellPath(floatArrayOf(k, 0f, size.width, 0f, size.width - k, size.height, 0f, size.height), .26f)
                if (at > 0f) texture(p, Texture.SOLID, (if (c.dark) Radium else c.textHigh).copy(alpha = .9f * at))
                drawPath(p, if (on) (if (c.dark) Radium else c.textHigh) else c.textMid, style = Stroke(1.4.dp.toPx()))
                cell(Offset(size.width * (.27f + .46f * at), size.height / 2), size.height * .3f, if (on) c.ink else c.textMid)
            }
        }
        if (tip != null) Tip(tip, label)
    }
}

/** One line of a list. The whole line is the target. */
@Composable
fun Line(text: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, hint: String? = null, value: String? = null, tip: String? = null, lead: (@Composable () -> Unit)? = null, go: Boolean = onClick != null) {
    val c = hyle()
    Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).heightIn(min = 56.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        if (lead != null) { lead(); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) { T(text); if (hint != null) Mid(hint); if (value != null && large()) T(value, Type.label) }
        if (value != null && !large()) T(value, Type.label, Modifier.padding(start = 12.dp), color = c.textMid, align = TextAlign.End)
        if (tip != null) Tip(tip, text)
        if (go) Canvas(Modifier.padding(start = 10.dp).size(12.dp)) { mark(Mark.NEXT, c.textMid) }
    }
}

/** A field that is a line to write on, with its name above it. */
@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, keys: KeyboardOptions = KeyboardOptions.Default, hide: Boolean = false, problem: String? = null) {
    val c = hyle()
    Column(modifier.fillMaxWidth()) {
        Mid(label)
        BasicTextField(value, onChange, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp).drawBehind { hair(Offset(0f, size.height), Offset(size.width, size.height), if (problem != null) c.error else c.textMid) }.semantics { contentDescription = label },
            textStyle = Type.value.copy(color = c.textHigh), singleLine = true, keyboardOptions = keys, cursorBrush = SolidColor(c.textHigh),
            visualTransformation = if (hide) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        if (problem != null) T(problem, Type.small, Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** A page one step in: back, its name, and what is on it. */
@Composable
fun Page(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, tip: String? = null, end: @Composable RowScope.() -> Unit = {}, foot: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Mark.BACK, "Back", onBack); Spacer(Modifier.weight(1f)); end() }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = EDGE)) {
            Row(Modifier.heightIn(min = 48.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { Head(title, Modifier.weight(1f, fill = false)); if (tip != null) Tip(tip, title) }
            content(); Spacer(Modifier.height(48.dp))
        }
        if (foot != null) Box(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 14.dp)) { foot() }
    }
}

val EDGE = 22.dp

/** Undo, for as long as it takes to notice. */
@Composable
fun BoxScope.UndoBar(text: String?, undo: (() -> Unit)?, above: Dp = 0.dp, dismiss: () -> Unit) {
    val c = hyle(); val still = LocalStill.current
    AnimatedVisibility(text != null, Modifier.align(Alignment.BottomCenter), enter = if (still) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.fadeIn(tween(120)), exit = if (still) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(tween(120))) {
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = above + 10.dp).clip(soft).background(c.textHigh).heightIn(min = 52.dp).padding(start = 24.dp, end = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            T(text.orEmpty(), Type.label, Modifier.weight(1f, fill = false), color = c.ink)
            if (undo != null) Word("Undo", { undo(); dismiss() }, color = c.ink) else Icon(Mark.CLOSE, "Dismiss", dismiss, color = c.ink)
        }
    }
}
