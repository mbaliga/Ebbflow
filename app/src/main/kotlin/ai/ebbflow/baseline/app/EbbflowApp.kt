package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.rhythm.SyncWorker
import ai.ebbflow.baseline.app.widget.Widgets
import android.app.Application

class EbbflowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SyncWorker.schedule(this)
        Widgets.start(this)
    }
}
