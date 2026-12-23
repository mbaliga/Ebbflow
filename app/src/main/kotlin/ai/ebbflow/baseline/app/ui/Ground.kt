package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ui.kit.LocalStill
import ai.ebbflow.baseline.app.ui.kit.LocalTick
import ai.ebbflow.rhythm.Say
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.provider.Settings
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.theme.LocalHyleColors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** What every screen stands on: the colours, the clock, how much may move, and the ticks. On a wide screen it stays a readable column. */
@Composable
fun Ground(content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current; val view = LocalView.current
    Say.h24 = DateFormat.is24HourFormat(context)
    val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val ticks = remember { Ticks(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { ticks.close() } }
    CompositionLocalProvider(LocalStill provides still, LocalTick provides { i -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); ticks.play(i) }) {
        Box(Modifier.fillMaxSize().background(LocalHyleColors.current.ink).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 640.dp).fillMaxSize(), content = content) }
    }
}

/** Moving through a menu climbs a five-note scale, a short soft pluck a step. Silent when touch sounds are off or the phone is quiet. */
private class Ticks(private val context: Context) {
    private val tracks = HashMap<Int, AudioTrack>()

    fun play(i: Int) {
        val on = Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
        if (!on || context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        runCatching {
            val note = i.coerceIn(0, 9); val t = tracks.getOrPut(note) { track(note) }
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop(); t.reloadStaticData(); t.play()
        }
    }

    private fun track(note: Int): AudioTrack {
        val hz = 523.25 * 2.0.pow((listOf(0, 2, 4, 7, 9)[note % 5] + 12 * (note / 5)) / 12.0); val n = RATE * 90 / 1000
        val pcm = ShortArray(n) { k -> val s = k / RATE.toDouble(); val rise = (k / 60.0).coerceAtMost(1.0); ((sin(2 * PI * hz * s) + 0.25 * sin(4 * PI * hz * s) * exp(-s * 90)) * rise * exp(-s * 48) * 0.16 * Short.MAX_VALUE).toInt().toShort() }
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build().also { it.write(pcm, 0, n) }
    }

    fun close() { tracks.values.forEach { it.release() }; tracks.clear() }

    private companion object { const val RATE = 44_100 }
}
