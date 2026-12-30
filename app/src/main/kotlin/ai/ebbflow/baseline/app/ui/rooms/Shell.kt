package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Room
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** The whole app: four rooms and the pages on top of them. [recorder] holds the two pages of the headset, which need the phone itself. */
@Composable
fun Shell(s: Scene, act: Acts, room: Room, onRoom: (Room) -> Unit, pages: List<Place>, evening: Boolean = false, onEvening: () -> Unit = {}, eveningDay: Long? = null, toToday: Int = 0, recorder: @Composable (Place) -> Unit = {}) {
    var day by rememberSaveable { mutableStateOf<Long?>(null) }; val keep = rememberSaveableStateHolder(); val page = pages.lastOrNull()
    // The widget speaks of today, and a new day is not the one that was looked at yesterday.
    var seen by rememberSaveable { mutableStateOf(toToday to 0L) }; val now = s.a?.today?.toEpochDays()?.toLong() ?: 0L
    LaunchedEffect(toToday, now) { if (now != 0L && (seen.first != toToday || (seen.second != 0L && seen.second != now))) day = null; if (now != 0L) seen = toToday to now }
    // A page that was closed opens fresh the next time, not with what was typed in it.
    var open by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(pages) { val now = pages.map { "page:$it" }; (open - now.toSet()).forEach(keep::removeState); open = now }
    when {
        evening && s.a != null && (s.started || s.sample) -> Evening(s, act, eveningDay, onEvening)
        page != null -> Column(Modifier.fillMaxSize()) { if (s.sample) Samples(act); Box(Modifier.weight(1f)) { keep.SaveableStateProvider("page:$page") { when (page) {
            is Place.Measure -> MeasurePage(s, act, page.key, page.day); is Place.Link -> LinkPage(s, act, page); is Place.Test -> TestPage(s, act, page.id); is Place.NewTest -> NewTestPage(s, act, page)
            is Place.EditHabit -> HabitPage(s, act, page.id); is Place.Days -> DaysPage(s, act, page); is Place.Thing -> ThingPage(s, act, page.id); is Place.Rule -> RulePage(s, act, page.key)
            Place.Settings -> SettingsPage(s, act); Place.Sources -> SourcesPage(s, act); Place.Signals -> SignalsPage(s, act); Place.Backup -> BackupPage(s, act); Place.Restore -> RestorePage(s, act)
            Place.Sensitive -> SensitivePage(s, act); Place.Sharing -> SharingPage(s, act); Place.Privacy -> PrivacyPage(act::back); Place.Delete -> DeletePage(s, act); Place.Recorder, Place.Teach -> recorder(page)
        } } } }
        !s.started && !s.sample -> Welcome(act)
        else -> Column(Modifier.fillMaxSize()) {
            if (s.sample) Samples(act)
            Box(Modifier.weight(1f)) { keep.SaveableStateProvider(room) { when (room) {
                Room.TODAY -> TodayRoom(s, act, day) { day = it }; Room.TIME -> TimeRoom(s, act, day, { day = it }); Room.HABITS -> HabitsRoom(s, act); Room.GRAPH -> GraphRoom(s, act)
            } } }
            Menu(room, onRoom)
        }
    }
}

/** Four words, apart by space alone. A lit cell sits over the room you are in. */
@Composable
private fun Menu(room: Room, onRoom: (Room) -> Unit) {
    val c = hyle(); val tick = LocalTick.current; val d = LocalDensity.current
    // Four short words stay on one line at any text size, as Android's own bars do.
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.35f))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Room.entries.forEach { r ->
                val on = r == room
                Column(Modifier.weight(1f).clickable(role = Role.Tab) { if (!on) { tick(r.ordinal); onRoom(r) } }.semantics { selected = on }.heightIn(min = 60.dp).padding(top = 10.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(Modifier.fillMaxWidth().height(12.dp)) { if (on) lit(Offset(size.width / 2, size.height / 2), 3.6.dp.toPx(), c) }
                    T(r.label, Type.body.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), Modifier.padding(top = 4.dp), color = if (on) c.textHigh else c.textMid, lines = 1)
                }
            }
        }
    }
}

/** Over every room and page: none of this is the person's own. */
@Composable
private fun Samples(act: Acts) = Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 12.dp), verticalAlignment = Alignment.CenterVertically) { Mid("Made-up samples", modifier = Modifier.weight(1f)); Word("Leave", { act.samples(false) }) }
