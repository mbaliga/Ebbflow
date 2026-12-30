package ai.ebbflow.eeg

import ai.ebbflow.eeg.MadeUpHeadset.Doing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** With made-up signals only. What the real headset can tell apart is for the person's own teaching to say. */
class LiveReadingTest {
    private fun teach(h: MadeUpHeadset, really: (Asked) -> Doing): OwnRest? { val t = Teaching(); while (!t.done) t.add(h.next(really(t.step.asked))); return t.result(1L) }
    private fun honest(a: Asked) = if (a == Asked.REST) Doing.REST else Doing.CONCENTRATE
    private fun LiveReading.hear(h: MadeUpHeadset, d: Doing, seconds: Int): List<NowReading> = (0 until seconds * 500).mapNotNull { add(h.next(d)) }

    @Test fun itFollowsSomeoneBetweenTheirOwnTwoExamples() {
        val own = MadeUpHeadset.taught()!!; assertTrue("told apart ${own.told}", own.told >= .9)
        val h = MadeUpHeadset(3); val live = LiveReading(own)
        val settle = live.hear(h, Doing.REST, 25); assertTrue(settle.all { it.why == NowWhy.SETTLING && it.state == null }); assertTrue(settle.first().settle > settle.last().settle)
        live.hear(h, Doing.REST, 30); assertEquals(NowState.RESTING, live.now.state)
        live.hear(h, Doing.CONCENTRATE, 60); assertEquals(NowState.CONCENTRATING, live.now.state); assertTrue(live.now.level!! >= 70)
        live.hear(h, Doing.REST, 60); assertEquals(NowState.RESTING, live.now.state); assertTrue(live.now.level!! <= 30)
    }

    @Test fun itDoesNotFlicker() {
        val live = LiveReading(MadeUpHeadset.taught()); val h = MadeUpHeadset(5); live.hear(h, Doing.REST, 60)
        val said = (live.hear(h, Doing.CONCENTRATE, 120) + live.hear(h, Doing.REST, 120)).map { it.state }
        assertTrue("changed ${said.zipWithNext().count { (a, b) -> a != b }} times", said.zipWithNext().count { (a, b) -> a != b } <= 6)
    }

    @Test fun twoExamplesThatAreAlikeGiveNoReading() {
        val tries = (1..12).map { teach(MadeUpHeadset(it, clear = 0.0), ::honest)!! }
        assertTrue("at most one of 12 by luck: ${tries.map { it.told }}", tries.count { it.told >= OwnRest.ENOUGH } <= 1)
        val live = LiveReading(tries.minBy { it.told }); live.hear(MadeUpHeadset(2), Doing.CONCENTRATE, 90)
        assertEquals(NowWhy.UNTAUGHT, live.now.why); assertNull(live.now.state)
    }

    @Test fun aClenchedJawIsNotConcentrating() {
        val live = LiveReading(MadeUpHeadset.taught()); val h = MadeUpHeadset(9); live.hear(h, Doing.REST, 60)
        val clench = live.hear(h, Doing.JAW, 40)
        assertTrue(clench.none { it.state == NowState.CONCENTRATING }); assertEquals(NowWhy.SIGNAL, live.now.why); assertNull(live.now.level)
    }

    @Test fun aLooseHeadsetSaysSoAndComesBack() {
        val live = LiveReading(MadeUpHeadset.taught()); val h = MadeUpHeadset(9); live.hear(h, Doing.REST, 60)
        live.hear(h, Doing.LOOSE, 20); assertEquals(NowWhy.SIGNAL, live.now.why)
        live.hear(h, Doing.CONCENTRATE, 60); assertEquals(NowState.CONCENTRATING, live.now.state)
    }

    @Test fun howHardTheCupsPressDoesNotMatter() {
        val own = MadeUpHeadset.taught(); fun run(gain: Double): List<NowReading> { val h = MadeUpHeadset(4); val live = LiveReading(own); return (0 until 90 * 500).mapNotNull { val p = h.next(if (it < 45 * 500) Doing.REST else Doing.CONCENTRATE); live.add(p.copy(channels = p.channels.map { x -> x * gain })) } }
        assertEquals(run(1.0).map { it.state }, run(.5).map { it.state })
    }

    @Test fun withoutTeachingItSaysSo() { val live = LiveReading(null); live.hear(MadeUpHeadset(1), Doing.REST, 5); assertEquals(NowWhy.UNTAUGHT, live.now.why) }

    @Test fun whatWasLearntSurvivesBeingWrittenDown() {
        val own = MadeUpHeadset.taught()!!; val back = OwnRest.read(own.write())!!; val s = Shape(.3, -.1, -.2)
        assertEquals(own.place(s), back.place(s), 1e-12); assertEquals(own.told, back.told, 0.0)
        assertNull(OwnRest.read(null)); assertNull(OwnRest.read("own-rest/0 1 2")); assertNull(OwnRest.read(own.write().replace(" ", " x")))
    }

    @Test fun halfATeachingIsNotEnough() {
        val t = Teaching(); val h = MadeUpHeadset(1); repeat(100 * 500) { t.add(h.next(honest(t.step.asked))) }
        assertFalse(t.done); assertNull(t.result(1L))
    }

    @Test fun theStepsTakeTurns() {
        val t = Teaching(); assertEquals(Asked.REST, t.step.asked); assertNull(t.step.from); val h = MadeUpHeadset(1)
        repeat(46 * 500) { t.add(h.next(Doing.REST)) }; assertEquals(1, t.step.index); assertNotNull(t.step.from); assertEquals(44, t.step.left)
        assertEquals(4, Teaching.ORDER.count { it == Asked.REST })
    }
}
