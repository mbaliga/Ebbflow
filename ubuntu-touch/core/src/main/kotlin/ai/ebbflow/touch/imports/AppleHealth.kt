package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

/** The `export.xml` that Apple's Health app writes. It can be gigabytes, so it is read in one pass and never held. */
internal class AppleHealth(private val into: Collect) {
    private val sleeps = HashMap<SourceRef, MutableList<Triple<Span, SleepStage, ZoneOffset>>>()
    private val refs = HashMap<Pair<String, String?>, SourceRef>()

    fun read(input: InputStream) {
        val x = FACTORY.createXMLStreamReader(input)
        try {
            while (x.hasNext()) if (x.next() == XMLStreamConstants.START_ELEMENT) when (x.localName) {
                "Record" -> record(x)
                "Workout" -> workout(x)
            }
        } catch (e: XMLStreamException) {
            throw CannotRead("damaged")
        } finally { x.close() }
        for ((ref, rows) in sleeps) Collect.sleeps(rows.map { it.first to it.second }).forEach { (s, stages) ->
            into.sleep(ref, s.start, s.end, stages, into.zone(rows.first { it.first.start >= s.start }.third, s.start))
        }
    }

    private fun record(x: XMLStreamReader) {
        val type = x.getAttributeValue(null, "type") ?: return
        val key = KEYS[type]
        if (key == null && type != SLEEP && type != MINDFUL) return
        val from = time(x, "startDate") ?: return; val to = time(x, "endDate") ?: from
        val at = from.toInstant().toEpochMilli(); val until = to.toInstant().toEpochMilli()
        val ref = ref(x); val zone = into.zone(from.offset, at)
        if (type == SLEEP) {
            val stage = when (x.getAttributeValue(null, "value")?.removePrefix("HKCategoryValueSleepAnalysis")) {
                "AsleepCore" -> SleepStage.LIGHT
                "AsleepDeep" -> SleepStage.DEEP
                "AsleepREM" -> SleepStage.REM
                "Asleep", "AsleepUnspecified" -> SleepStage.ASLEEP
                "Awake" -> SleepStage.AWAKE
                else -> return // time in bed says nothing about sleep
            }
            if (until > at) sleeps.getOrPut(ref) { mutableListOf() } += Triple(Span(at, until), stage, from.offset)
            return
        }
        if (type == MINDFUL) { into.amount(ref, "mindful.minutes", at, until, (until - at) / 60_000.0, zone); return }
        val raw = x.getAttributeValue(null, "value")?.toDoubleOrNull() ?: return
        val value = raw * when (x.getAttributeValue(null, "unit")) { "km" -> 1000.0; "mi" -> 1609.344; "kJ" -> 1 / 4.184; "count/s" -> 60.0; "s" -> 1000.0; else -> 1.0 }
        when (key) {
            "hr", "hrv.sdnn" -> into.level(ref, key, at, value, zone)
            "hr.resting" -> into.once(ref, key, at, value, zone = zone)
            else -> into.amount(ref, key!!, at, until, value, zone)
        }
    }

    private fun workout(x: XMLStreamReader) {
        val from = time(x, "startDate") ?: return; val to = time(x, "endDate") ?: return
        val at = from.toInstant().toEpochMilli()
        into.workout(ref(x), when (x.getAttributeValue(null, "workoutActivityType")?.removePrefix("HKWorkoutActivityType")) {
            "Running" -> "running"; "Walking" -> "walking"; "Hiking" -> "hiking"; "Cycling" -> "cycling"; "Swimming" -> "swimming"
            "TraditionalStrengthTraining", "FunctionalStrengthTraining" -> "strength"; "Yoga" -> "yoga"; else -> "other"
        }, at, to.toInstant().toEpochMilli(), into.zone(from.offset, at))
    }

    /** `device` holds Apple's own description, such as `name:Apple Watch, manufacturer:Apple Inc., model:Watch`. */
    private fun ref(x: XMLStreamReader): SourceRef {
        val source = x.getAttributeValue(null, "sourceName").orEmpty().replace('\u00a0', ' ').trim(); val device = x.getAttributeValue(null, "device")
        return refs.getOrPut(source to device) {
            fun part(name: String) = device?.let { Regex("(?:^|, )$name:([^,>]+)").find(it)?.groupValues?.get(1)?.trim() }
            val all = "${part("name")} ${part("model")} $source"
            val kind = when {
                "Watch" in all -> DeviceKind.WATCH
                "iPhone" in all -> DeviceKind.PHONE
                Regex("\\b(Oura|Ring)\\b", RegexOption.IGNORE_CASE).containsMatchIn(all) -> DeviceKind.RING
                "Band" in all -> DeviceKind.BAND
                "Scale" in all -> DeviceKind.SCALE
                else -> DeviceKind.UNKNOWN
            }
            // For Apple's own devices the source is the name its owner gave it; for the rest it is the app.
            val own = part("manufacturer")?.startsWith("Apple") == true || kind == DeviceKind.WATCH || kind == DeviceKind.PHONE
            SourceRef(if (own) "apple.health" else source.ifEmpty { "apple.health" }.take(80), (if (own) source else part("name"))?.take(80)?.ifEmpty { null }, kind)
        }
    }

    private fun time(x: XMLStreamReader, name: String): OffsetDateTime? = x.getAttributeValue(null, name)?.let { runCatching { OffsetDateTime.parse(it, TIME) }.getOrNull() }

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")
        const val SLEEP = "HKCategoryTypeIdentifierSleepAnalysis"
        const val MINDFUL = "HKCategoryTypeIdentifierMindfulSession"
        val KEYS = mapOf(
            "HKQuantityTypeIdentifierStepCount" to "steps", "HKQuantityTypeIdentifierDistanceWalkingRunning" to "distance",
            "HKQuantityTypeIdentifierActiveEnergyBurned" to "energy.active", "HKQuantityTypeIdentifierFlightsClimbed" to "flights",
            "HKQuantityTypeIdentifierHeartRate" to "hr", "HKQuantityTypeIdentifierRestingHeartRate" to "hr.resting",
            "HKQuantityTypeIdentifierHeartRateVariabilitySDNN" to "hrv.sdnn",
        )
        /** The file is from outside: nothing it names is fetched and nothing in it is expanded. */
        val FACTORY: XMLInputFactory = XMLInputFactory.newDefaultFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        }
    }
}
