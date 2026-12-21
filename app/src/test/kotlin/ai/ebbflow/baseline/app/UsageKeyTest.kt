package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.ingest.UsageSource
import ai.ebbflow.rhythm.SignalKind
import ai.ebbflow.rhythm.Signals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageKeyTest {
    @Test fun packageNamesBecomeValidSignalKeys() {
        listOf("com.whatsapp", "com.Example.My_App", "org.foo__bar.baz", "in.mdhv.x-y").forEach { pkg ->
            val key = Signals.APP_MINUTES_PREFIX + UsageSource.keyFor(pkg)
            assertTrue("$pkg -> $key", SignalKind.KEY_PATTERN.matches(key))
        }
        assertEquals("com.example.my-app", UsageSource.keyFor("com.Example.My_App"))
    }
}
