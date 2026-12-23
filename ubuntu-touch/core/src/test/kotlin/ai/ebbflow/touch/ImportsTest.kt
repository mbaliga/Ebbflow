package ai.ebbflow.touch

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.SourceOrder
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.touch.imports.CannotRead
import ai.ebbflow.touch.imports.FileKind
import ai.ebbflow.touch.imports.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.datetime.toKotlinLocalDate
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Files made here with the tables and names the real apps use. None of them came from a real watch. */
class ImportsTest {
    @get:Rule val dir = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 14)
    private val now = at(20, 0)
    private fun at(hour: Int, minute: Int = 0, d: LocalDate = day) = d.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun db(name: String, fill: Connection.() -> Unit): File = dir.newFile(name).also { f ->
        f.delete(); DriverManager.getConnection("jdbc:sqlite:$f").use { c -> c.autoCommit = false; c.fill(); c.commit() }
    }
    private fun Connection.run(sql: String, vararg args: Any?) = prepareStatement(sql).use { p -> args.forEachIndexed { i, a -> p.setObject(i + 1, a) }; p.executeUpdate() }
    private fun zip(name: String, vararg files: Pair<String, ByteArray>) = dir.newFile(name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }
    private fun read(f: File) = Files.read(f, zone, dir.root, now)
    private fun List<Observation>.settled(d: LocalDate = day): Map<String, Resolved> = Resolver(SourceOrder.of(this)).day(this, d.toKotlinLocalDate()).associate { it.resolved.key to it.resolved }
    private fun List<Observation>.refs() = map(SourceRef::of).distinct().associate { it.device to it.kind }

    private fun Connection.devices(vararg d: Triple<Int, String, String>) {
        run("CREATE TABLE DEVICE (_id INTEGER PRIMARY KEY, NAME TEXT, MANUFACTURER TEXT, IDENTIFIER TEXT, TYPE INTEGER, TYPE_NAME TEXT, MODEL TEXT, ALIAS TEXT, PARENT_FOLDER TEXT)")
        d.forEach { (id, name, type) -> run("INSERT INTO DEVICE VALUES (?, ?, 'x', ?, 0, ?, NULL, NULL, NULL)", id, name, "00:$id", type) }
    }

    @Test fun `gadgetbridge - a band and a ring, each night told by its own tables`() {
        val f = db("Gadgetbridge") {
            devices(Triple(1, "Xiaomi Smart Band 8", "MIBAND8"), Triple(2, "R02_A1", "COLMI_R02"))
            run("CREATE TABLE XIAOMI_ACTIVITY_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, RAW_INTENSITY INTEGER, STEPS INTEGER, RAW_KIND INTEGER, HEART_RATE INTEGER, STRESS INTEGER, SPO2 INTEGER)")
            for (m in 0 until 30) run("INSERT INTO XIAOMI_ACTIVITY_SAMPLE VALUES (?, 1, 1, 0, 100, 1, ?, 0, 0)", at(8, m) / 1000, if (m == 3) 255 else 90)
            run("CREATE TABLE XIAOMI_SLEEP_TIME_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, WAKEUP_TIME INTEGER, IS_AWAKE INTEGER)")
            run("CREATE TABLE XIAOMI_SLEEP_STAGE_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, STAGE INTEGER)")
            run("INSERT INTO XIAOMI_SLEEP_TIME_SAMPLE VALUES (?, 1, 1, ?, 1)", at(0), at(7))
            listOf(0 to 3, 1 to 2, 2 to 4, 3 to 5, 4 to 3).forEach { (h, s) -> run("INSERT INTO XIAOMI_SLEEP_STAGE_SAMPLE VALUES (?, 1, 1, ?)", at(h), s) }
            run("CREATE TABLE COLMI_ACTIVITY_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, RAW_KIND INTEGER, STEPS INTEGER, HEART_RATE INTEGER, DISTANCE INTEGER, CALORIES INTEGER)")
            run("INSERT INTO COLMI_ACTIVITY_SAMPLE VALUES (?, 2, 1, 1, 2500, -1, 0, 0)", at(8) / 1000)
            run("CREATE TABLE COLMI_HEART_RATE_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, HEART_RATE INTEGER)")
            run("INSERT INTO COLMI_HEART_RATE_SAMPLE VALUES (?, 2, 1, 61)", at(3))
        }
        val r = read(f)
        assertEquals(FileKind.GADGETBRIDGE, r.kind)
        assertEquals(mapOf("Xiaomi Smart Band 8" to DeviceKind.BAND, "R02_A1" to DeviceKind.RING), r.readings.refs())
        val s = r.readings.settled()
        assertEquals("the ring walked the same walk and is not added", 3000.0, s.getValue("steps").value, 0.5)
        assertEquals(360.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(60.0, s.getValue("sleep.deep.minutes").value, 1.0)
        assertEquals(60.0, s.getValue("sleep.awake.minutes").value, 1.0)
        assertTrue(r.readings.filter { it.key == "hr" }.all { it.value in 60.0..91.0 })
        assertEquals("the same file twice is the same readings", r.readings.map { it.id }, read(f).readings.map { it.id })
        val zipped = zip("gb.zip", "metadata.json" to "{}".toByteArray(), "database/Gadgetbridge" to f.readBytes())
        assertEquals(r.readings, read(zipped).readings)
        assertTrue("nothing is left behind", dir.root.listFiles()!!.none { it.name.startsWith("inside") })
    }

    @Test fun `gadgetbridge - garmin counts up through the day and stamps a stage when it ends`() {
        val f = db("g") {
            devices(Triple(1, "Forerunner 265", "GARMIN_FORERUNNER_265"))
            run("CREATE TABLE GARMIN_ACTIVITY_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, RAW_INTENSITY INTEGER, STEPS INTEGER, RAW_KIND INTEGER, HEART_RATE INTEGER, DISTANCE_CM INTEGER, ACTIVE_CALORIES INTEGER)")
            val y = day.minusDays(1)
            listOf(at(9, 0, y) to 900, at(18, 0, y) to 7000, at(8) to 400, at(8, 5) to -1, at(12) to 2400, at(18) to 6100).forEach { (t, s) -> run("INSERT INTO GARMIN_ACTIVITY_SAMPLE VALUES (?, 1, 1, 0, ?, 0, -1, 0, 0)", t / 1000, s) }
            run("CREATE TABLE GARMIN_EVENT_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, EVENT INTEGER, EVENT_TYPE INTEGER, DATA INTEGER)")
            run("INSERT INTO GARMIN_EVENT_SAMPLE VALUES (?, 1, 1, 74, 0, 0)", at(23, 0, y)); run("INSERT INTO GARMIN_EVENT_SAMPLE VALUES (?, 1, 1, 74, 1, 0)", at(6))
            run("CREATE TABLE GARMIN_SLEEP_STAGE_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, STAGE INTEGER)")
            listOf(at(1) to 2, at(2) to 3, at(2, 30) to 1, at(6) to 4).forEach { (t, s) -> run("INSERT INTO GARMIN_SLEEP_STAGE_SAMPLE VALUES (?, 1, 1, ?)", t, s) }
        }
        val rows = read(f).readings
        assertEquals(6100.0, rows.settled().getValue("steps").value, 0.5)
        assertEquals(7000.0, rows.settled(day.minusDays(1)).getValue("steps").value, 0.5)
        assertEquals(390.0, rows.settled().getValue("sleep.minutes").value, 1.0)
        assertEquals(60.0, rows.settled().getValue("sleep.deep.minutes").value, 1.0)
    }

    @Test fun `gadgetbridge - huami and huawei nights`() {
        val y = day.minusDays(1)
        val huami = db("h") {
            devices(Triple(1, "Amazfit Bip U", "AMAZFITBIPU"))
            run("CREATE TABLE HUAMI_EXTENDED_ACTIVITY_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, RAW_INTENSITY INTEGER, STEPS INTEGER, RAW_KIND INTEGER, HEART_RATE INTEGER, UNKNOWN1 INTEGER, SLEEP INTEGER, DEEP_SLEEP INTEGER, REM_SLEEP INTEGER)")
            for (m in 0 until 480) if (m !in 200 until 215) run("INSERT INTO HUAMI_EXTENDED_ACTIVITY_SAMPLE VALUES (?, 1, 1, 0, 0, 120, 55, 0, 50, ?, ?)", at(23, 0, y) / 1000 + m * 60, if (m < 60) 80 + 128 else 0, if (m in 100 until 130) 90 else 0)
        }
        val s = read(huami).readings.settled()
        assertEquals(465.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(60.0, s.getValue("sleep.deep.minutes").value, 1.0)
        assertEquals(30.0, s.getValue("sleep.rem.minutes").value, 1.0)
        val huawei = db("w") {
            devices(Triple(1, "HUAWEI Band 8", "HUAWEIBAND8"))
            run("CREATE TABLE HUAWEI_ACTIVITY_SAMPLE (TIMESTAMP INTEGER, DEVICE_ID INTEGER, USER_ID INTEGER, OTHER_TIMESTAMP INTEGER, SOURCE INTEGER, RAW_KIND INTEGER, RAW_INTENSITY INTEGER, STEPS INTEGER, CALORIES INTEGER, DISTANCE INTEGER, SPO INTEGER, HEART_RATE INTEGER)")
            fun pair(a: Long, b: Long, kind: Int, steps: Int) { run("INSERT INTO HUAWEI_ACTIVITY_SAMPLE VALUES (?,1,1,?,0,?,0,?,0,0,0,-1)", a / 1000, b / 1000, kind, steps); run("INSERT INTO HUAWEI_ACTIVITY_SAMPLE VALUES (?,1,1,?,0,?,0,-1,0,0,0,-1)", b / 1000, a / 1000, kind) }
            pair(at(0), at(4), 6, -1); pair(at(4), at(5), 7, -1); pair(at(9), at(9, 10), 1, 1200)
        }
        val w = read(huawei).readings.settled()
        assertEquals(300.0, w.getValue("sleep.minutes").value, 1.0)
        assertEquals(1200.0, w.getValue("steps").value, 0.5)
    }

    @Test fun `amazfish - minutes, and nights kept as times of day`() {
        val y = day.minusDays(1)
        fun make(name: String, sessions: Boolean) = db(name) {
            run("CREATE TABLE mi_band_activity (id INTEGER PRIMARY KEY, timestamp INTEGER, timestamp_dt TEXT, device_id INTEGER, user_id INTEGER, raw_intensity INTEGER, steps INTEGER, raw_kind INTEGER, heartrate INTEGER)")
            for (m in 0 until 420) run("INSERT INTO mi_band_activity VALUES (NULL, ?, '', 7, 1, 0, 0, ?, 255)", at(23, 30, y) / 1000 + m * 60, if (m % 3 == 0) 112 else if (m < 100) 123 else 121)
            for (m in 0 until 10) run("INSERT INTO mi_band_activity VALUES (NULL, ?, '', 7, 1, 0, 110, 1, 88)", at(9, m) / 1000)
            if (sessions) {
                run("CREATE TABLE sleep_session (sleep_id INTEGER PRIMARY KEY, sleep_session_timestamp INTEGER, sleep_midnight_timestamp INTEGER, sleep_start INTEGER, sleep_end INTEGER, avg_hr INTEGER, score INTEGER)")
                run("CREATE TABLE sleep_stage (sleep_stage_id INTEGER PRIMARY KEY, sleep_session_id INTEGER, stage_start INTEGER, stage_end INTEGER, stage_type INTEGER)")
                run("INSERT INTO sleep_session VALUES (1, ?, 0, ?, ?, 50, 80)", at(23, 0, y) / 1000, 23 * 3600, 6 * 3600)
                run("INSERT INTO sleep_stage VALUES (1, 1, ?, ?, 4)", 23 * 3600, 1 * 3600); run("INSERT INTO sleep_stage VALUES (2, 1, ?, ?, ?)", 1 * 3600, 90 * 60, 0x02000000); run("INSERT INTO sleep_stage VALUES (3, 1, ?, ?, 2)", 90 * 60, 6 * 3600)
            }
        }
        val old = read(make("old", false))
        assertEquals(FileKind.AMAZFISH, old.kind)
        assertEquals(1100.0, old.readings.settled().getValue("steps").value, 0.5)
        assertEquals(420.0, old.readings.settled().getValue("sleep.minutes").value, 1.0)
        val new = read(make("new", true)).readings.settled()
        assertEquals(390.0, new.getValue("sleep.minutes").value, 1.0)
        assertEquals(120.0, new.getValue("sleep.deep.minutes").value, 1.0)
        assertEquals(30.0, new.getValue("sleep.awake.minutes").value, 1.0)
    }

    @Test fun `apple health - phone and watch stay apart`() {
        val watch = """sourceName="Asha’s Apple&#160;Watch" device="&lt;&lt;HKDevice: 0x1&gt;, name:Apple Watch, manufacturer:Apple Inc., model:Watch, hardware:Watch7,1&gt;""""
        val phone = """sourceName="Asha’s iPhone" device="&lt;&lt;HKDevice: 0x2&gt;, name:iPhone, manufacturer:Apple Inc., model:iPhone&gt;""""
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE HealthData [
<!-- HealthKit Export Version: 14 -->
<!ELEMENT HealthData (ExportDate,Me,(Record|Workout)*)>
<!ATTLIST HealthData locale CDATA #REQUIRED>
]>
<HealthData locale="en_IN">
 <Record type="HKQuantityTypeIdentifierStepCount" $phone unit="count" startDate="2026-12-14 08:00:00 +0530" endDate="2026-12-14 08:14:00 +0530" value="1000"/>
 <Record type="HKQuantityTypeIdentifierStepCount" $watch unit="count" startDate="2026-12-14 08:00:00 +0530" endDate="2026-12-14 08:14:00 +0530" value="1100"/>
 <Record type="HKQuantityTypeIdentifierDistanceWalkingRunning" $watch unit="km" startDate="2026-12-14 08:00:00 +0530" endDate="2026-12-14 08:14:00 +0530" value="0.8"/>
 <Record type="HKQuantityTypeIdentifierHeartRateVariabilitySDNN" $watch unit="ms" startDate="2026-12-14 04:00:00 +0530" endDate="2026-12-14 04:01:00 +0530" value="48"/>
 <Record type="HKCategoryTypeIdentifierSleepAnalysis" $phone startDate="2026-12-13 22:30:00 +0530" endDate="2026-12-14 07:00:00 +0530" value="HKCategoryValueSleepAnalysisInBed"/>
 <Record type="HKCategoryTypeIdentifierSleepAnalysis" $watch startDate="2026-12-13 23:00:00 +0530" endDate="2026-12-14 02:00:00 +0530" value="HKCategoryValueSleepAnalysisAsleepCore"/>
 <Record type="HKCategoryTypeIdentifierSleepAnalysis" $watch startDate="2026-12-14 02:00:00 +0530" endDate="2026-12-14 03:00:00 +0530" value="HKCategoryValueSleepAnalysisAsleepDeep"/>
 <Record type="HKCategoryTypeIdentifierSleepAnalysis" $watch startDate="2026-12-14 03:10:00 +0530" endDate="2026-12-14 06:00:00 +0530" value="HKCategoryValueSleepAnalysisAsleepREM"/>
 <Workout workoutActivityType="HKWorkoutActivityTypeRunning" duration="30" $watch startDate="2026-12-14 18:00:00 +0530" endDate="2026-12-14 18:30:00 +0530"/>
</HealthData>""".toByteArray()
        val r = read(zip("export.zip", "apple_health_export/export_cda.xml" to "<ClinicalDocument/>".toByteArray(), "apple_health_export/export.xml" to xml))
        assertEquals(FileKind.APPLE, r.kind)
        assertEquals(mapOf("Asha’s Apple Watch" to DeviceKind.WATCH, "Asha’s iPhone" to DeviceKind.PHONE), r.readings.refs())
        val s = r.readings.settled()
        assertEquals(1100.0, s.getValue("steps").value, 0.5)
        assertEquals(800.0, s.getValue("distance").value, 0.5)
        assertEquals("time in bed is not sleep", 410.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(30.0, s.getValue("exercise.minutes").value, 0.1)
        assertTrue(r.readings.all { it.zone == "Asia/Kolkata" })
        assertEquals(listOf(48.0), r.readings.filter { it.key == "hrv.sdnn" }.map { it.value })
    }

    @Test fun `apple health - nothing outside the file is opened`() {
        val secret = dir.newFile("secret").apply { writeText("4242") }
        val xml = """<?xml version="1.0"?><!DOCTYPE HealthData [<!ENTITY x SYSTEM "file://$secret">]><HealthData><Record type="HKQuantityTypeIdentifierStepCount" sourceName="a" unit="count" startDate="2026-12-14 08:00:00 +0530" endDate="2026-12-14 08:10:00 +0530" value="5"/>&x;</HealthData>"""
        val f = dir.newFile("x.xml").apply { writeText(xml) }
        val rows = runCatching { read(f).readings }.getOrDefault(emptyList())
        assertTrue(rows.none { "4242" in it.toString() })
    }

    @Test fun `fitbit - minutes in universal time, nights in local time`() {
        val r = read(zip("takeout.zip",
            "Takeout/Fitbit/Global Export Data/steps-2026-12-14.json" to """[{"dateTime":"12/14/26 02:30:00","value":"100"},{"dateTime":"12/14/26 02:31:00","value":"50"},{"dateTime":"12/13/26 18:35:00","value":"7"}]""".toByteArray(),
            "Takeout/Fitbit/Global Export Data/heart_rate-2026-12-14.json" to """[{"dateTime":"12/14/26 02:30:05","value":{"bpm":80,"confidence":3}},{"dateTime":"12/14/26 02:30:10","value":{"bpm":90,"confidence":3}}]""".toByteArray(),
            "Takeout/Fitbit/Global Export Data/sleep-2026-12-14.json" to """[{"logId":1,"startTime":"2026-12-13T23:00:00.000","endTime":"2026-12-14T06:00:00.000","levels":{"data":[{"dateTime":"2026-12-13T23:00:00.000","level":"light","seconds":18000},{"dateTime":"2026-12-14T04:00:00.000","level":"wake","seconds":1800},{"dateTime":"2026-12-14T04:30:00.000","level":"deep","seconds":5400}]}}]""".toByteArray()))
        assertEquals(FileKind.FITBIT, r.kind)
        val s = r.readings.settled()
        assertEquals("the evening before in London is after midnight in Hyderabad", 157.0, s.getValue("steps").value, 0.5)
        assertEquals(85.0, s.getValue("hr").value, 0.1)
        assertEquals(390.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(90.0, s.getValue("sleep.deep.minutes").value, 1.0)
    }

    @Test fun `samsung health - every table finds its device`() {
        val r = read(zip("samsung.zip",
            "s/com.samsung.shealth.tracker.pedometer_step_count.2026.csv" to "com.samsung.shealth.tracker.pedometer_step_count,1,2\ncom.samsung.health.step_count.start_time,com.samsung.health.step_count.end_time,com.samsung.health.step_count.time_offset,com.samsung.health.step_count.count,com.samsung.health.step_count.distance,com.samsung.health.step_count.deviceuuid,\n2026-12-14 02:30:00.000,2026-12-14 02:39:00.000,UTC+0530,900,650.5,W1,\n2026-12-14 02:30:00.000,2026-12-14 02:39:00.000,UTC+0530,850,600,P1,\n".toByteArray(),
            "s/com.samsung.shealth.sleep.2026.csv" to "com.samsung.shealth.sleep,1,2\ncom.samsung.health.sleep.start_time,com.samsung.health.sleep.end_time,com.samsung.health.sleep.time_offset,com.samsung.health.sleep.deviceuuid,com.samsung.health.sleep.datauuid\n2026-12-13 17:30:00.000,2026-12-14 00:30:00.000,UTC+0530,W1,S1\n".toByteArray(),
            "s/com.samsung.health.sleep_stage.2026.csv" to "com.samsung.health.sleep_stage,1,2\nstart_time,end_time,time_offset,stage,sleep_id,deviceuuid\n2026-12-13 17:30:00.000,2026-12-13 18:30:00.000,UTC+0530,40003,S1,W1\n2026-12-13 18:30:00.000,2026-12-14 00:30:00.000,UTC+0530,40002,S1,W1\n".toByteArray(),
            "s/com.samsung.health.device_profile.2026.csv" to "com.samsung.health.device_profile,1,2\nname,model,device_group,deviceuuid\nGalaxy Watch8,SM-L320,360003,W1\n\"Galaxy, S26\",SM-S942,360001,P1\n".toByteArray()))
        assertEquals(FileKind.SAMSUNG, r.kind)
        assertEquals(mapOf("Galaxy Watch8" to DeviceKind.WATCH, "Galaxy, S26" to DeviceKind.PHONE), r.readings.refs())
        val s = r.readings.settled()
        assertEquals(900.0, s.getValue("steps").value, 0.5)
        assertEquals(420.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(60.0, s.getValue("sleep.deep.minutes").value, 1.0)
    }

    @Test fun `a table made by hand`() {
        val f = dir.newFile("t.csv").apply { writeText("signal,start,end,value,device,kind\nsteps,2026-12-14T08:00,2026-12-14T08:15,1200,Oura,ring\nsleep,2026-12-13T23:00+05:30,2026-12-14T06:00+05:30,,Oura,ring\nhr.resting,2026-12-14,,52,Oura,ring\nmystery,2026-12-14,,1,,\n") }
        val r = read(f); val s = r.readings.settled()
        assertEquals(1200.0, s.getValue("steps").value, 0.1)
        assertEquals(420.0, s.getValue("sleep.minutes").value, 1.0)
        assertEquals(52.0, s.getValue("hr.resting").value, 0.1)
        assertEquals(1, r.skipped)
    }

    @Test fun `what can't be read says so`() {
        fun code(f: File) = assertThrows(CannotRead::class.java) { read(f) }.code
        assertEquals("unknown", code(dir.newFile("a").apply { writeText("hello") }))
        assertEquals("empty", code(dir.newFile("b")))
        assertEquals("unknown", code(zip("c.zip", "a.txt" to byteArrayOf(1))))
        assertEquals("unknown", code(db("d") { run("CREATE TABLE notes (x)") }))
        assertEquals("damaged", code(dir.newFile("e").apply { writeBytes("SQLite format 3\u0000".toByteArray() + ByteArray(2000) { 7 }) }))
        assertEquals("damaged", code(dir.newFile("f").apply { writeBytes("PK\u0003\u0004".toByteArray() + ByteArray(50)) }))
    }

    @Test fun `a watch that lost its clock is left out`() {
        val f = dir.newFile("t2.csv").apply { writeText("signal,start,end,value\nsteps,1970-01-01T08:00,1970-01-01T08:15,1200\nsteps,2031-01-01T08:00,2031-01-01T08:15,1200\n") }
        assertTrue(read(f).readings.isEmpty())
    }
}
