package ai.ebbflow.baseline.app.now

import com.asystemofcells.rhythmnow.RhythmNow
import com.asystemofcells.rhythmnow.RhythmNowProvider

/** rhythm-now/1 (Shared-Libraries-asoc, docs/RHYTHM_NOW.md): the live reading, for the apps switched on under Sharing. */
class NowProvider : RhythmNowProvider() {
    override fun allowed(packageName: String): Boolean = context?.let { NowStore.get(it).allowed(packageName) } == true
    override fun now(): RhythmNow = NowHub.row()
}
