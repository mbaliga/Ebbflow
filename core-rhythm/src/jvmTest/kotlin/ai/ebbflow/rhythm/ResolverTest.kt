package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.LocalDate

/** Several watches, a ring and a phone, recording the same person at the same and at different times. */
class ResolverTest {
    private val d0 = LocalDate(2026, 12, 1)
    private val watch = SourceRef("app.watch", "Pixel Watch 3", DeviceKind.WATCH)
    private val garmin = SourceRef("app.garmin", "Forerunner 265", DeviceKind.WATCH)
    private val ring = SourceRef("app.ring", "Oura Ring 4", DeviceKind.RING)
    private val phone = SourceRef("com.android.healthconnect.phone.x", "Pixel 9", DeviceKind.PHONE)

    private fun ms(h: Double, day: LocalDate = d0) = Fixtures.at(day, 0) + (h * 3_600_000).toLong()
    private fun row(key: String, ref: SourceRef, from: Double, to: Double, v: Double, day: LocalDate = d0, zone: String = Fixtures.ZONE.id) =
        Observation.of(key, ms(from, day), v, "count", Resolution.SAMPLE, "import:healthconnect", zone, untilMs = ms(to, day), device = ref.device, app = ref.app, deviceKind = ref.kind)
    /** Minute by minute, as phones and watches write steps. */
    private fun walk(ref: SourceRef, from: Double, minutes: Int, perMinute: Double = 100.0, day: LocalDate = d0, zone: String = Fixtures.ZONE.id) =
        (0 until minutes).map { row("steps", ref, from + it / 60.0, from + (it + 1) / 60.0, perMinute, day, zone) }
    private fun heart(ref: SourceRef, from: Double, to: Double, bpm: Double, day: LocalDate = d0) =
        generateSequence(from) { it + 0.25 }.takeWhile { it < to }.map { row("hr", ref, it, it + 0.25, bpm, day).copy(unit = "bpm") }.toList()
    private fun night(ref: SourceRef, from: Double, to: Double, vararg stages: Triple<Double, Double, SleepStage>, day: LocalDate = d0) =
        Nights.rows(SleepSession(Span(ms(from, day), ms(to, day)), ref, Fixtures.ZONE.id, stages.map { (a, b, s) -> Span(ms(a, day), ms(b, day)) to s }), "import:healthconnect", "t")
    private fun run(ref: SourceRef, from: Double, to: Double, type: String = "running") = row(Resolver.WORKOUT + type, ref, from, to, (to - from) * 60)

    private fun told(rows: List<Observation>, rules: SourceRules = SourceRules(), day: LocalDate = d0) = Resolver(SourceOrder.of(rows, rules)).day(rows, day).associate { it.resolved.key to it.resolved }
    private fun steps(rows: List<Observation>, rules: SourceRules = SourceRules(), day: LocalDate = d0) = told(rows, rules, day).getValue("steps")

    @Test fun oneSourceIsUsedAsItIs() {
        val r = steps(walk(phone, 9.0, 30))
        assertEquals(3000.0, r.value, 0.1)
        assertEquals(Certainty.ONE_SOURCE, r.certainty)
        assertEquals(listOf(Why.ONLY_ONE), r.stretches.map { it.why })
    }

    /** Settling works out days and hours by arithmetic where it can; the calendar has the last word, also when clocks change. */
    @Test fun hoursAndDaysAreTheCalendarsAlsoWhenClocksChange() {
        for ((name, day) in listOf("Asia/Kolkata" to d0, "America/New_York" to LocalDate(2026, 3, 8), "America/New_York" to LocalDate(2026, 11, 1), "Australia/Lord_Howe" to LocalDate(2026, 4, 5), "Asia/Beirut" to LocalDate(2026, 3, 29))) {
            val zone = kotlinx.datetime.TimeZone.of(name); val from = day.startMs(zone) - 5 * 1_800_000L
            val rows = (0 until 60).map { i -> val at = from + i * 1_800_000L
                Observation.of("steps", at, 10.0 + i, "count", Resolution.SAMPLE, "import:healthconnect", name, untilMs = at + 600_000L, device = "Pixel 9", app = "a", deviceKind = DeviceKind.PHONE) }
            val here = rows.filter { Series.localDate(it) == day }; val r = steps(rows, day = day)
            assertEquals(name, here.sumOf { it.value }, r.value, 0.1)
            val byHour = here.groupBy { Series.localHour(it) }.mapValues { (_, o) -> o.sumOf { it.value } }
            assertEquals(name, (0 until 24).map { byHour[it] ?: 0.0 }, r.hours.map { it ?: 0.0 })
        }
    }

    @Test fun phoneAndWatchOnTheSameWalkCountOnce() {
        val r = steps(walk(phone, 9.0, 40, 95.0) + walk(watch, 9.0, 40, 100.0))
        assertEquals(4000.0, r.value, 0.1)
        assertEquals(Certainty.AGREED, r.certainty)
        assertEquals(Why.KIND, r.stretches.single().why)
        assertEquals(3800.0, r.others.single().theirs, 1.0)
    }

    @Test fun aFewMinutesOfLagDoNotAddUp() {
        // The phone's clock runs two minutes behind, and the watch misses a minute here and there.
        val r = steps(walk(watch, 9.0, 40).filterIndexed { i, _ -> i % 7 != 3 } + walk(phone, 9.0 + 2 / 60.0, 40))
        assertTrue("${r.value}", r.value in 3300.0..3800.0)
    }

    @Test fun thePhoneFillsInWhileTheWatchCharges() {
        // The worked example: a day with the watch off from one to two.
        val rows = walk(watch, 8.0, 40, 100.0) + walk(phone, 8.0, 40, 92.0) + walk(phone, 13.25, 15, 100.0) + walk(watch, 18.0, 24, 100.0) + walk(phone, 18.0, 24, 92.0)
        val r = steps(rows)
        assertEquals(7900.0, r.value, 1.0)
        assertEquals(mapOf(watch.deviceId to 6400.0, phone.deviceId to 1500.0), r.parts.associate { it.device to it.value })
        assertEquals(listOf(watch.deviceId, phone.deviceId, watch.deviceId), r.stretches.map { it.device })
        val other = r.others.single { !it.copy }
        assertEquals(listOf(5888.0, 6400.0), listOf(other.theirs, other.ours).map { Math.rint(it) })
    }

    @Test fun aLongPhoneTotalGivesOnlyWhatIsLeft() {
        // The phone knows one number for nine to ten; the watch was put on at twenty to ten.
        val r = steps(listOf(row("steps", phone, 9.0, 10.0, 900.0)) + walk(watch, 9 + 40 / 60.0, 20, 20.0))
        assertEquals(900.0, r.value, 1.0)
        assertEquals(500.0, r.parts.single { it.device == phone.deviceId }.value, 1.0)
        assertEquals(Certainty.ESTIMATED, r.certainty)
        // A day total beside a watch that wore on all day adds nothing for counting a little differently.
        val whole = steps(listOf(row("steps", phone, 0.0, 24.0, 4300.0)) + walk(watch, 9.0, 40))
        assertEquals(4000.0, whole.value, 1.0)
    }

    @Test fun theSameWatchThroughTwoAppsIsOneWatch() {
        val again = watch.copy(app = "app.bridge")
        val r = steps(walk(watch, 9.0, 40) + walk(again, 9.0, 40))
        assertEquals(4000.0, r.value, 0.1)
        assertEquals(Certainty.ONE_SOURCE, r.certainty) // the same readings again prove nothing
        assertTrue(r.others.single().copy)
        // Also when the second app does not say which device it was.
        val nameless = steps(walk(watch, 9.0, 40) + walk(SourceRef("app.bridge", null, DeviceKind.UNKNOWN), 9.0, 40))
        assertEquals(4000.0, nameless.value, 0.1)
        assertTrue(nameless.others.single().copy)
    }

    @Test fun watchesSwappedAtMiddayFollowEachOther() {
        val r = steps(walk(watch, 9.0, 30) + walk(garmin, 15.0, 20) + walk(phone, 9.0, 30, 90.0) + walk(phone, 15.0, 20, 90.0))
        assertEquals(5000.0, r.value, 0.1)
        assertEquals(listOf(watch.deviceId, garmin.deviceId), r.stretches.map { it.device })
        assertFalse(r.provisional)
    }

    @Test fun theRunningWatchLeadsTheRunAndNothingElse() {
        val rows = heart(watch, 6.0, 10.0, 70.0) + heart(garmin, 7.0, 8.0, 150.0) + listOf(run(garmin, 7.0, 8.0)) +
            walk(watch, 7.0, 60, 150.0) + walk(garmin, 7.0, 60, 160.0) + walk(watch, 9.0, 10)
        val r = told(rows)
        assertEquals(listOf(watch.deviceId, garmin.deviceId, watch.deviceId), r.getValue("hr").stretches.map { it.device })
        assertEquals(Why.ACTIVITY, r.getValue("hr").stretches[1].why)
        assertEquals(9600.0 + 1000.0, r.getValue("steps").value, 1.0)
        assertEquals(60.0, r.getValue("exercise.minutes").value, 0.1)
        // Switched off, the daily watch leads all the way once it is the main one.
        val off = told(rows, SourceRules(workoutLeads = false, main = watch.deviceId))
        assertEquals(setOf(watch.deviceId), off.getValue("hr").stretches.map { it.device }.toSet())
    }

    @Test fun oneRunInTwoWatchesIsOneRunAndTheNamedOneTellsIt() {
        val rows = listOf(run(watch, 7.0, 7.75), run(garmin, 7.05, 7.8)) + walk(watch, 7.0, 45, 150.0) + walk(garmin, 7.0, 48, 160.0)
        assertEquals(1, told(rows).getValue("exercise.minutes").parts.size)
        assertTrue(told(rows).getValue("exercise.minutes").provisional) // nobody has said which one leads
        val named = told(rows, SourceRules(activities = mapOf("running" to garmin.deviceId)))
        assertEquals(garmin.deviceId, named.getValue("exercise.minutes").parts.single().device)
        assertEquals(garmin.deviceId, named.getValue("steps").leadDevice)
        // A phone that logged the run does not take over from the watch.
        val bag = told(listOf(run(phone, 7.0, 7.75)) + walk(watch, 7.0, 45, 150.0) + walk(phone, 7.0, 45, 90.0))
        assertEquals(6750.0, bag.getValue("steps").value, 1.0)
    }

    @Test fun ringAndWatchTogetherFollowTheOrderAndThePerson() {
        val rows = heart(watch, 8.0, 12.0, 80.0) + heart(ring, 0.0, 12.0, 60.0)
        val r = told(rows).getValue("hr")
        assertEquals(listOf(ring.deviceId, watch.deviceId), r.stretches.map { it.device })
        assertEquals(Why.KIND, r.stretches[1].why)
        assertEquals(Certainty.DISPUTED, r.certainty) // twenty beats apart
        val ringFirst = told(rows, SourceRules(measures = mapOf("hr" to MeasureRule(first = listOf("ring"))))).getValue("hr")
        assertEquals(setOf(ring.deviceId), ringFirst.stretches.map { it.device }.toSet())
        assertTrue(ringFirst.stretches.any { it.why == Why.MEASURE })
        val mean = told(rows, SourceRules(measures = mapOf("hr" to MeasureRule(overlap = Overlap.AVERAGE)))).getValue("hr")
        assertEquals((32 * 60 + 16 * 70) / 48.0, mean.value, 0.01)
        val left = told(rows, SourceRules(leftOut = setOf(ring.deviceId))).getValue("hr")
        assertEquals(80.0, left.value, 0.01)
    }

    @Test fun stepsAreNeverAveraged() {
        val r = steps(walk(phone, 9.0, 40, 50.0) + walk(watch, 9.0, 40), SourceRules(measures = mapOf("steps" to MeasureRule(overlap = Overlap.AVERAGE))))
        assertEquals(4000.0, r.value, 0.1)
    }

    @Test fun twoWatchesAtOnceAreProvisionalUntilOneIsNamed() {
        val rows = walk(watch, 9.0, 30, 100.0) + walk(garmin, 9.0, 30, 110.0) + walk(garmin, 9.0, 30, 100.0, d0.minusDays(1))
        val r = steps(rows)
        assertEquals(3300.0, r.value, 0.1) // worn on more days lately, not because it counted more
        assertTrue(r.provisional)
        val named = steps(rows, SourceRules(main = watch.deviceId))
        assertEquals(3000.0, named.value, 0.1)
        assertEquals(Why.MAIN, named.stretches.single().why)
    }

    @Test fun thePersonsWordOnAStretchGoesFirst() {
        val rows = walk(watch, 9.0, 60, 100.0) + walk(phone, 9.0, 60, 50.0)
        val r = steps(rows, SourceRules(stretches = listOf(StretchChoice(ms(9.0), ms(9.5), phone.deviceId))))
        assertEquals(1500.0 + 3000.0, r.value, 1.0)
        assertEquals(listOf(Why.YOUR_CHOICE, Why.KIND), r.stretches.map { it.why })
    }

    @Test fun aNightIsToldByOneDeviceUnlessTheFirstStopped() {
        val r = told(night(phone, -1.5, 7.5) + night(watch, -0.5, 6.75, Triple(3.0, 3.5, SleepStage.AWAKE), Triple(3.5, 5.0, SleepStage.DEEP)) + night(ring, -0.6, 6.8))
        assertEquals(7.25 * 60 - 30, r.getValue("sleep.minutes").value, 0.1)
        assertEquals(90.0, r.getValue("sleep.deep.minutes").value, 0.1)
        assertEquals(0.0, r.getValue("sleep.nap.minutes").value, 0.0)
        assertEquals(1, r.getValue("sleep.minutes").parts.size)
        // The watch died at three and the ring went on.
        val split = told(night(watch, -1.0, 3.0) + night(ring, 3.5, 7.0)).getValue("sleep.minutes")
        assertEquals(7.5 * 60, split.value, 0.1)
        assertEquals(listOf(watch.deviceId, ring.deviceId), split.stretches.map { it.device })
        // The watch recorded an hour and gave up: the ring had the whole night, so it tells it.
        val died = told(night(watch, -1.0, 0.0) + night(ring, -1.0, 7.0)).getValue("sleep.minutes")
        assertEquals(listOf(ring.deviceId), died.stretches.map { it.device })
    }

    @Test fun aBrokenNightIsOneAndANapIsNotANight() {
        val r = told(night(watch, -1.0, 2.0) + night(watch, 2 + 40 / 60.0, 7.0) + night(watch, 14.0, 14.75))
        assertEquals(440.0, r.getValue("sleep.minutes").value, 0.1)
        assertEquals(45.0, r.getValue("sleep.nap.minutes").value, 0.1)
        assertNull(told(night(watch, 15.0, 15.5))["sleep.minutes"])
    }

    @Test fun upForAnHourAndBackToBedIsOneNight() {
        val r = told(night(watch, -1.0, 2.0) + night(watch, 3 + 20 / 60.0, 7.0))
        assertEquals(400.0, r.getValue("sleep.minutes").value, 0.1); assertEquals(0.0, r.getValue("sleep.nap.minutes").value, 0.0)
        assertEquals(180.0, r.getValue("sleep.midpoint").value, 0.1)
        // The first part ended before midnight, and it still belongs to this night.
        assertEquals(60.0 + 330.0, told(night(watch, -2.0, -1.0) + night(watch, 1.5, 7.0)).getValue("sleep.minutes").value, 0.1)
        // Up at five, asleep again after lunch: a nap. Four hours up: two sleeps.
        assertEquals(60.0, told(night(watch, -1.0, 6.0) + night(watch, 9.0, 10.0)).getValue("sleep.nap.minutes").value, 0.1)
        assertEquals(240.0, told(night(watch, -2.0, 1.0) + night(watch, 5.5, 9.5)).getValue("sleep.minutes").value, 0.1)
    }

    @Test fun lateReadingsSettleTheDayAgain() {
        val early = walk(phone, 9.0, 40, 90.0)
        assertEquals(3600.0, steps(early).value, 0.1)
        assertEquals(4000.0, steps(early + walk(watch, 9.0, 40)).value, 0.1)
    }

    @Test fun aWrongClockIsNoticedAndTimeZonesAreNot() {
        val off = steps(walk(watch, 9.0, 40) + walk(phone, 10.0, 40, 95.0))
        assertTrue(off.clocks)
        assertEquals(Certainty.DISPUTED, off.certainty)
        // The watch still shows the zone left behind: the moments are the same, so it is one walk.
        val zones = steps(walk(watch, 9.0, 40, zone = "Asia/Dubai") + walk(phone, 9.0, 40, 95.0))
        assertEquals(4000.0, zones.value, 0.1)
        assertFalse(zones.clocks)
    }

    @Test fun devicesThatDifferALotAreDisputed() {
        val r = steps(walk(watch, 9.0, 60, 100.0) + walk(phone, 9.0, 60, 40.0))
        assertEquals(6000.0, r.value, 0.1)
        assertEquals(Certainty.DISPUTED, r.certainty)
    }

    @Test fun nobodyRecordingIsAGapAndNotAZero() {
        assertTrue(told(walk(watch, 9.0, 10), day = d0.plusDays(1)).isEmpty())
    }

    private fun season(change: Int, days: Int, newRate: Double, both: IntRange): List<Observation> = (0 until days).flatMap { i ->
        val day = d0.plusDays(i.toLong()); val rnd = kotlin.random.Random(i)
        val minutes = 70 + rnd.nextInt(-8, 9)
        (if (i < change || i in both) walk(watch, 9.0, minutes, 100.0, day) else emptyList()) + (if (i >= change || i in both) walk(garmin, 9.0, minutes, newRate, day) else emptyList())
    }

    @Test fun aNewWatchIsNotAChangeInThePerson() {
        // Worn together for eight days, then the new one alone. It counts a third more.
        val rows = season(change = 50, days = 90, newRate = 135.0, both = 42..49)
        val resolved = Resolver(SourceOrder.of(rows, SourceRules(main = watch.deviceId))).all(rows).map { it.resolved }
        val table = DayTable.of(resolved)
        val shift = table.shifts.getValue("steps").single()
        assertEquals(d0.plusDays(50), shift.date)
        assertEquals(1.35, shift.offset!!, 0.01)
        assertTrue(ChangeDetector().detect(table, listOf("steps")).toString(), ChangeDetector().detect(table, listOf("steps")).isEmpty())
        val until = d0.plusDays(63)
        val normal = BaselineCalculator(28, 14, "t").compute(table, emptyList(), listOf("steps"), until, kotlinx.datetime.Instant.fromEpochMilliseconds(0), Fixtures.ZONE).signals.single()
        assertEquals(28, normal.n)
        assertEquals(9450.0, normal.center, 400.0) // the whole window told in the new watch's count
        assertEquals(garmin.deviceId, normal.source)
        // Without the rule, the switch would be reported as the person walking more.
        assertFalse(ChangeDetector().detect(DayTable(mapOf("steps" to table.days("steps"))), listOf("steps")).isEmpty())
    }

    @Test fun aNewWatchNeverWornWithTheOldOneStartsANewNormal() {
        val rows = season(change = 50, days = 60, newRate = 135.0, both = IntRange.EMPTY)
        val table = DayTable.of(Resolver(SourceOrder.of(rows)).all(rows).map { it.resolved })
        assertNull(table.shifts.getValue("steps").single().offset)
        assertTrue(ChangeDetector().detect(table, listOf("steps")).isEmpty())
        assertEquals(10, table.comparable("steps").size)
        val normal = BaselineCalculator(28, 14, "t").compute(table, emptyList(), listOf("steps"), d0.plusDays(59), kotlinx.datetime.Instant.fromEpochMilliseconds(0), Fixtures.ZONE).signals.single()
        assertEquals(NormalStatus.TOO_FEW_DAYS, normal.status)
    }

    @Test fun oldRecordsWithoutDevicesStillSettle() {
        fun old(app: String, h: Double, v: Double) = Observation.of("steps", ms(h), v, "count", Resolution.SAMPLE, "import:healthconnect", Fixtures.ZONE.id, untilMs = ms(h + 1), device = app, algo = "hc-import/1")
        val r = steps(listOf(old("phone.app", 9.0, 1000.0), old("watch.app", 9.0, 1100.0)))
        assertTrue("${r.value}", r.value < 1200)
    }

    @Test fun theGraphLeadsFromANumberToItsSources() {
        val rows = walk(watch, 8.0, 40) + walk(phone, 8.0, 40, 92.0) + walk(phone, 13.0, 15) + heart(watch, 8.0, 12.0, 70.0)
        val g = SourceGraph.of(Resolver(SourceOrder.of(rows)).day(rows, d0).map { it.resolved }, listOf(Triple("liftoff.launches", "xyz.mdhv.liftoff", 3)))
        assertEquals(listOf(watch.deviceId, phone.deviceId), g.behind("steps").map { it.from })
        assertEquals(1.0, g.behind("steps").first().led!!, 0.0)
        assertEquals(listOf(1, 1), g.behind("steps").map { it.used }) // the phone never led the day, yet its errand counts
        assertEquals(1, g.edges.count { it.relation == SourceGraph.Relation.SETTLES && it.to == "steps" })
        assertTrue(g.edges.any { it.relation == SourceGraph.Relation.DELIVERS && it.from == SourceGraph.appNode("app.watch") && it.to == watch.deviceId })
        assertEquals(Rule.ONE_SENSOR, g.nodes.single { it.id == SourceGraph.deciderOf("hr") }.rule)
    }

    @Test fun aRuleCanBeTriedBeforeItIsKept() {
        val rows = (0 until 10).flatMap { i -> walk(watch, 9.0, 40, 100.0, d0.plusDays(i.toLong())) + walk(phone, 9.0, 40, if (i < 4) 100.0 else 90.0, d0.plusDays(i.toLong())) }
        fun days(rules: SourceRules) = Resolver(SourceOrder.of(rows, rules)).all(rows).map { it.resolved }
        val p = RulesPreview.compare(days(SourceRules()), days(SourceRules(measures = mapOf("steps" to MeasureRule(first = listOf("phone")))))).single()
        assertEquals(10, p.days); assertEquals(6, p.changed)
        assertEquals(4000.0, p.before, 0.1); assertEquals(3600.0, p.after, 0.1)
    }

    @Test fun aDayReadsTopToBottom() {
        val rows = walk(watch, 8.0, 40) + walk(phone, 8.0, 40, 92.0) + walk(phone, 13.0, 15)
        val screen = PhoneStates.screen(listOf(ScreenEvent(ms(12.9), ScreenEvent.Type.ON), ScreenEvent(ms(13.2), ScreenEvent.Type.OFF)), ms(0.0), ms(24.0), Fixtures.ZONE.id)
        val lines = DayLines.of(d0, Fixtures.ZONE, rows + screen, Resolver(SourceOrder.of(rows)).day(rows, d0).map { it.resolved })
        assertEquals(listOf(watch.deviceId, phone.deviceId), lines.devices.map { it.device })
        assertEquals(1, lines.overlaps().size)
        assertEquals(2, lines.settled.getValue("steps").stretches.size)
        assertEquals(18.0, lines.phone.single().spans.sumOf { it.length } / 60_000.0, 0.1)
        assertFalse(lines.phone.single().looked)
    }

    @Test fun aYearOfThreeDevicesSettlesQuickly() {
        val rows = (0 until 28).flatMap { i -> val d = d0.plusDays(i.toLong())
            listOf(watch, garmin, phone).flatMap { r -> (7..21).flatMap { h -> walk(r, h.toDouble(), 20, 80.0, d) } } + heart(watch, 0.0, 24.0, 70.0, d) + heart(ring, 0.0, 24.0, 68.0, d) }
        val byDay = rows.groupBy { Series.localDate(it) }; val resolver = Resolver(SourceOrder.of(rows))
        val t = System.nanoTime()
        repeat(13) { byDay.keys.forEach { d -> resolver.day(byDay.getValue(d), d) } }
        val s = (System.nanoTime() - t) / 1e9
        println("364 days of about ${rows.size / 28} readings settled in %.1f s".format(s))
        assertTrue("$s s", s < 60)
    }
}
