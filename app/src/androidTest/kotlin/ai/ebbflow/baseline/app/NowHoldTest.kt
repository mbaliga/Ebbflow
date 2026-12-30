package ai.ebbflow.baseline.app
import ai.ebbflow.baseline.app.now.NowHub
import ai.ebbflow.baseline.app.now.NowStore
import ai.ebbflow.baseline.app.ui.MainActivity
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class NowHoldTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext; private val device = UiDevice.getInstance(inst)
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }.trim()
    @Test fun hold() {
        listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS").forEach { shell("pm grant ${ctx.packageName} android.permission.$it") }
        shell("cmd uimode night yes"); shell("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        val store = NowStore.get(ctx); store.clear(); Log.w("HOLD", "readers ${store.readers()}")
        for (p in listOf("com.runout.app", "com.bos.sphere")) { store.share(p, true); Log.w("HOLD", "$p allowed ${store.allowed(p)}") }
        store.bubble(true)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra(MainActivity.OPEN, MainActivity.HEADSET))
        device.wait(Until.findObject(By.text("No headset? Try one")), 90_000).click(); Log.w("HOLD", "started")
        val start = System.currentTimeMillis(); var off = false
        while (System.currentTimeMillis() - start < 430_000) {
            Thread.sleep(2000); val r = NowHub.state.value.reading; Log.w("HOLD", "reading ${r.state} ${r.level} ${r.why}")
            if (!off && System.currentTimeMillis() - start > 390_000) { off = true; store.share("com.bos.sphere", false); Log.w("HOLD", "liftoff switched off") }
        }
    }
}
