package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.now.Bubble
import ai.ebbflow.baseline.app.now.NowHub
import ai.ebbflow.baseline.app.now.NowStore
import ai.ebbflow.baseline.app.service.Mw75StreamingService
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.eeg.NowState
import ai.ebbflow.eeg.NowWhy
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.asystemofcells.rhythmnow.RhythmNow
import com.asystemofcells.rhythmnow.RhythmNowContract
import com.asystemofcells.rhythmnow.RhythmNowReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.Collections

/** The live reading on an emulator, with the made-up headset: the page, the teaching, the bubble, and who may read it. */
@RunWith(AndroidJUnit4::class)
class NowTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext; private val device = UiDevice.getInstance(inst); private val pkg = ctx.packageName
    private val out = File(ctx.filesDir, "screens").apply { mkdirs() }; private val store get() = NowStore.get(ctx)
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }.trim()
    private fun shot(name: String) { Thread.sleep(700); inst.uiAutomation.takeScreenshot()?.let { b -> FileOutputStream(File(out, "now-$name.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    private fun until(what: String, seconds: Int = 60, ok: () -> Boolean) { val end = System.currentTimeMillis() + seconds * 1000; while (!ok()) { assertTrue("$what within $seconds s, but ${NowHub.state.value}", System.currentTimeMillis() < end); Thread.sleep(100) } }
    private fun open(by: Intent.() -> Unit) { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).apply(by)); assertNotNull(device.wait(Until.findObject(By.pkg(pkg)), 15_000)) }
    private fun page() = open { putExtra(MainActivity.OPEN, MainActivity.HEADSET) }
    private fun tap(text: String) { val o = device.wait(Until.findObject(By.text(text)), 10_000); assertNotNull("no '$text'", o); o.click(); device.waitForIdle() }
    private fun reading() = NowHub.state.value.reading

    @Before fun ready() {
        listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS").forEach { shell("pm grant $pkg android.permission.$it") }
        shell("cmd uimode night yes"); store.clear()
    }
    @After fun over() { Mw75StreamingService.stop(ctx); store.clear(); shell("appops set $pkg SYSTEM_ALERT_WINDOW default") }

    @Test fun thePageTheTeachingAndTheBubble() {
        shell("appops set $pkg SYSTEM_ALERT_WINDOW allow")
        page(); assertNotNull(device.wait(Until.findObject(By.text("Not recording")), 10_000)); shot("1-page")
        tap("No headset? Try one"); until("settling") { reading().why == NowWhy.SETTLING }; Thread.sleep(3000); shot("2-settling")
        assertTrue("marked as a sample", device.hasObject(By.textContains("sample data")))
        until("concentrating", 120) { reading().state == NowState.CONCENTRATING }; Thread.sleep(4000); shot("3-concentrating")

        store.bubble(true); Thread.sleep(1500); device.pressHome(); Thread.sleep(2500); shot("4-bubble-concentrating")
        fun bubble() = device.wait(Until.findObject(By.pkg(pkg).descContains("made-up headset")), 5_000)
        assertNotNull("the bubble floats over the home screen", bubble())
        until("resting", 120) { reading().state == NowState.RESTING }; Thread.sleep(3000); shot("5-bubble-resting")
        val was = bubble().visibleCenter; device.drag(was.x, was.y, 40, was.y + 300, 20); Thread.sleep(1000)
        val now = bubble().visibleCenter; assertTrue("it went to the left side, ${was.x} to ${now.x}", now.x < was.x / 2); shot("6-bubble-moved")
        until("can't tell", 120) { reading().why == NowWhy.SIGNAL }; Thread.sleep(1500); shot("7-bubble-cant-tell")
        assertNull("no number without a reading", reading().level)
        bubble().click(); assertNotNull("a tap opens the page", device.wait(Until.findObject(By.text("EEG headset")), 10_000)); Thread.sleep(500); shot("8-page-cant-tell")
        assertFalse("it does not cover its own page", device.hasObject(By.pkg(pkg).descContains("made-up headset")))
        device.pressHome(); Thread.sleep(1500)
        val at = bubble().visibleCenter; device.drag(at.x, at.y, device.displayWidth / 2, device.displayHeight - (device.displayHeight - usable().bottom) - (64 * ctx.resources.displayMetrics.density).toInt(), 40)
        until("dropped on the cross it is off", 5) { !store.kept.value.bubble }; Thread.sleep(500)
        assertFalse(device.hasObject(By.pkg(pkg).descContains("made-up headset"))); shot("9-bubble-gone")

        page(); device.wait(Until.findObject(By.text("Teach it again")), 10_000).click(); device.waitForIdle(); shot("a-teach"); tap("Start")
        until("counting", 20) { NowHub.state.value.teaching?.index == 1 }; shot("b-teach-counting")
        until("taught", 90) { NowHub.state.value.taught != null }; shot("c-taught")
        assertTrue((NowHub.state.value.taught as NowHub.Result.Told).enough)
        assertNull("what a made-up headset taught is not kept", store.kept.value.own)
    }

    @Test fun withoutTheirYesThereIsNoBubbleAndTheNotificationSaysIt() {
        shell("appops set $pkg SYSTEM_ALERT_WINDOW deny"); assertFalse(Bubble.allowed(ctx)); store.bubble(true)
        page(); tap("No headset? Try one"); until("a reading", 90) { reading().state != null }; Thread.sleep(1500); shot("d-bubble-not-allowed")
        device.pressHome(); Thread.sleep(1000); assertFalse(device.hasObject(By.pkg(pkg).descContains("made-up headset")))
        device.openNotification(); assertNotNull(device.wait(Until.findObject(By.textContains("Made-up headset")), 8_000)); shot("e-notification"); device.pressHome()
    }

    @Test fun onlyAnAppSwitchedOnMayReadIt() {
        val heard = Collections.synchronizedList(mutableListOf<RhythmNow>()); var reader: RhythmNowReader? = null
        inst.runOnMainSync { reader = RhythmNowReader(ctx) { heard += it }; reader!!.start() }
        until("not allowed", 10) { heard.lastOrNull()?.why == RhythmNowContract.WHY_NOT_ALLOWED }
        store.share(pkg, true); until("off", 10) { heard.last().why == RhythmNowContract.WHY_OFF }
        page(); tap("No headset? Try one"); until("a reading", 90) { heard.last().known() }
        assertTrue("marked as a sample", heard.last().sample); assertEquals("own-rest/1", heard.last().algo)
        store.share(pkg, false); until("switched off, at once", 5) { heard.last().why == RhythmNowContract.WHY_NOT_ALLOWED }; assertEquals(-1, heard.last().level)
        store.share(pkg, true); until("on again", 10) { heard.last().known() || heard.last().why == RhythmNowContract.WHY_SIGNAL }
        Mw75StreamingService.stop(ctx); until("stopped", 10) { heard.last().why == RhythmNowContract.WHY_OFF }
        inst.runOnMainSync { reader!!.stop() }
        open { action = RhythmNowContract.ACTION_ALLOW }; assertNotNull("another app can open the page to be switched on", device.wait(Until.findObject(By.text("Sharing")), 10_000)); shot("f-sharing")
    }

    private fun usable(): android.graphics.Rect = ctx.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.let { m -> val i = m.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()); android.graphics.Rect(i.left, i.top, m.bounds.right - i.right, m.bounds.bottom - i.bottom) }
}
