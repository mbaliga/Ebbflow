package ai.ebbflow.baseline.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.bluetooth.Headset
import ai.ebbflow.baseline.app.bluetooth.Mw75Controller
import ai.ebbflow.baseline.app.now.Bubble
import ai.ebbflow.baseline.app.now.MadeUpController
import ai.ebbflow.baseline.app.now.NowHub
import ai.ebbflow.baseline.app.now.NowStore
import ai.ebbflow.baseline.app.now.NowWords
import ai.ebbflow.baseline.app.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the MW75 EEG session alive while the app is in
 * use or backgrounded. Declared with foregroundServiceType="connectedDevice" in
 * the manifest. The UI starts/stops it via [start] / [stop]; it owns a single
 * [Mw75Controller] and stops itself when the session ends.
 */
class Mw75StreamingService : LifecycleService() {

    private var controller: Headset? = null
    private val bubble by lazy { Bubble(this) }
    private var said: String? = null
    private var sessionJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> startStreaming(intent.getBooleanExtra(MADE_UP, false))
            ACTION_STOP -> stopStreaming()
        }
        return START_NOT_STICKY
    }

    private fun startStreaming(madeUp: Boolean) {
        if (sessionJob?.isActive == true) return
        running = true
        startInForeground(madeUp)
        val ctrl = (if (madeUp) MadeUpController(this) else Mw75Controller(this, lifecycleScope)).also { controller = it }
        lifecycleScope.launch {
            // Whether Android still lets the bubble show can change at any time, so it is asked again with every reading.
            combine(NowHub.state, NowStore.get(this@Mw75StreamingService).kept, Bubble.inApp) { n, k, inApp -> n to (k.bubble && !inApp) }.collect { (n, on) ->
                val live = NowHub.session != null
                if (on && live && Bubble.allowed(this@Mw75StreamingService)) bubble.show(n) else bubble.hide()
                val word = if (live) NowWords.of(n.reading) else null
                if (word != said) { said = word; getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(madeUp)) }
            }
        }
        sessionJob = lifecycleScope.launch {
            ctrl.start() // blocks until stopped or the link drops
            stopSelf()
        }
    }

    private fun stopStreaming() {
        controller?.stop() // start() then returns and the job calls stopSelf()
    }

    override fun onDestroy() {
        controller?.stop()
        bubble.hide()
        running = false
        super.onDestroy()
    }

    private fun startInForeground(madeUp: Boolean) {
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(madeUp),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            },
        )
    }

    private fun buildNotification(madeUp: Boolean): Notification {
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN, MainActivity.HEADSET),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(if (madeUp) R.string.made_up_notification_title else R.string.streaming_notification_title))
            .setContentText(said)
            .setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_cell)
            .setOngoing(true)
            .setContentIntent(tap)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.streaming_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "eeg_streaming"
        private const val NOTIFICATION_ID = 1
        const val ACTION_START = "ai.ebbflow.baseline.app.action.START"
        const val ACTION_STOP = "ai.ebbflow.baseline.app.action.STOP"

        @Volatile private var running = false
        private const val MADE_UP = "made-up"

        fun start(context: Context, madeUp: Boolean = false) {
            val intent = Intent(context, Mw75StreamingService::class.java).setAction(ACTION_START).putExtra(MADE_UP, madeUp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            if (!running) return
            context.startService(Intent(context, Mw75StreamingService::class.java).setAction(ACTION_STOP))
        }
    }
}
