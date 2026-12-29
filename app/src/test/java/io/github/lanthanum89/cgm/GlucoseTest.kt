package io.github.lanthanum89.cgm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucoseTest {
    private val now = 1_800_000_000_000L
    private val band = Band(80.0, 180.0)

    /** Readings every 5 minutes ending at now, oldest first. */
    private fun run(vararg mgdl: Double) = mgdl.mapIndexed { i, g -> Reading(now - (mgdl.size - 1 - i) * 5 * MIN, g) }

    @Test fun convertsToMmol() {
        assertEquals("3.9", mmol(70.0))
        assertEquals("10.0", mmol(180.0))
        assertEquals("+0.0", signed(-0.5, Units.MMOL))
        assertEquals("-0.4", signed(-7.5, Units.MMOL))
    }

    @Test fun showsEitherUnit() {
        assertEquals("3.9", show(70.0)) // mmol/L unless the setting says otherwise
        assertEquals("3.9", show(70.0, Units.MMOL))
        assertEquals("70", show(70.0, Units.MGDL))
        assertEquals("126", show(126.4, Units.MGDL))
        assertEquals("-8", signed(-7.5, Units.MGDL))
        assertEquals("+12", signed(12.0, Units.MGDL))
        assertEquals("+0", signed(-0.2, Units.MGDL))
        assertEquals(Units.MGDL, Units.MMOL.other)
        assertEquals(Units.MMOL, Units.MGDL.other)
        // Each zone is named in the chosen unit, with the other unit's figures in brackets, and matches the limits used to count.
        assertEquals(listOf("13.9 and over (250+)", "10.1 to 13.8 (181-249)", "3.9 to 10.0 (70-180)", "3.0 to 3.8 (54-69)", "Under 3.0 (<54)"), zoneNames(Units.MMOL))
        assertEquals(listOf("250 and over (13.9+)", "181 to 249 (10.1-13.8)", "70 to 180 (3.9-10.0)", "54 to 69 (3.0-3.8)", "Under 54 (<3.0)"), zoneNames(Units.MGDL))
        assertEquals("13.9", mmol(VERY_HIGH_MGDL))
        assertEquals("3.9", mmol(HYPO_MGDL))
        assertEquals("3.0", mmol(VERY_LOW_MGDL))
    }

    @Test fun arrowFollowsDexcomBands() {
        fun arrow(perMin: Double) = trend(run(*DoubleArray(5) { 150 + it * 5 * perMin })).arrow
        assertEquals(Arrow.FLAT, arrow(0.9))
        assertEquals(Arrow.UP_SLOW, arrow(1.5))
        assertEquals(Arrow.UP, arrow(2.5))
        assertEquals(Arrow.UP_FAST, arrow(3.5))
        assertEquals(Arrow.FLAT, arrow(-1.0))
        assertEquals(Arrow.DOWN_SLOW, arrow(-1.5))
        assertEquals(Arrow.DOWN, arrow(-2.5))
        assertEquals(Arrow.DOWN_FAST, arrow(-3.5))
    }

    @Test fun noArrowFromOneReading() {
        val t = trend(run(100.0))
        assertNull(t.arrow)
        assertNull(t.delta)
    }

    @Test fun projectsLow() {
        val falling = run(120.0, 112.0, 104.0, 96.0, 88.0) // 1.6 a minute, 18 above the line
        assertEquals(11, lowSoon(falling, now))
        assertEquals("Low in 11 min", current(falling, band, now).label)
        assertEquals(Tier.WARN, current(falling, band, now).tier) // amber, like a low itself
        assertEquals(6, lowSoon(falling, now + 5 * MIN)) // time since the reading counts
        assertNull(lowSoon(run(200.0, 192.0, 184.0, 176.0, 168.0), now)) // too far off
        assertNull(lowSoon(run(80.0, 82.0, 84.0), now))
        assertNull(lowSoon(run(76.0, 75.0, 74.0), now)) // 0.2 a minute just above the line is noise, not a fall
        assertEquals(7, lowSoon(run(80.0, 77.0, 74.0), now)) // 0.6 a minute still counts
    }

    @Test fun levels() {
        fun label(g: Double) = current(run(g, g, g, g, g), band, now).label
        fun tier(g: Double) = current(run(g, g, g, g, g), band, now).tier
        assertEquals("Very low", label(53.0))
        assertEquals(Tier.URGENT, tier(53.0))
        assertEquals("Low", label(54.0))
        assertEquals("Low", label(69.0))
        assertEquals(Tier.WARN, tier(54.0)) // amber from 3.0 up to 3.9
        assertEquals(Tier.WARN, tier(69.0))
        assertEquals(Tier.WARN, tier(181.0))
        assertEquals(Tier.URGENT, tier(250.0))
        assertEquals("Below range", label(70.0))
        assertEquals("In range", label(80.0))
        assertEquals("In range", label(180.0))
        assertEquals("High", label(181.0))
        assertEquals("Very high", label(250.0))
    }

    @Test fun staleReadingIsNeverShownAsCurrent() {
        val low = run(60.0, 60.0, 60.0)
        assertFalse(current(low, band, now + 15 * MIN).stale)
        val c = current(low, band, now + 16 * MIN)
        assertTrue(c.stale)
        assertEquals("--", c.value)
        assertEquals("No data for 16 min", c.label)
        assertEquals("--", current(emptyList(), band, now).value)
    }

    @Test fun statsAddUpAndEmptyIsNotZero() {
        val s = stats(run(60.0, 100.0, 100.0, 200.0), band, now - DAY)!!
        assertEquals(listOf(25, 50, 25), listOf(s.below, s.inRange, s.above))
        assertNull(stats(emptyList(), band, 0))
    }

    @Test fun podAndSensorStages() {
        assertEquals("Pod", podLife(now - 10 * HOUR, now).title)
        assertEquals("Pod, change soon", podLife(now - 61 * HOUR, now).title)
        assertEquals("Change pod", podLife(now - 73 * HOUR, now).title)
        assertEquals(Tier.URGENT, podLife(now - 81 * HOUR, now).tier)
        assertEquals("Sensor, change soon", sensorLife(now - 9 * DAY - HOUR, now).title)
        assertEquals("Change sensor", sensorLife(now - 10 * DAY - HOUR, now).title)
        assertEquals("Unknown", sensorLife(null, now).value)
    }

    @Test fun mergeDropsDuplicatesAndOld() {
        val m = merge(listOf(Reading(1, 5.0), Reading(10, 6.0)), listOf(Reading(10, 7.0), Reading(20, 8.0)), 5)
        assertEquals(listOf(Reading(10, 7.0), Reading(20, 8.0)), m)
    }

    @Test fun waits() {
        assertEquals(5 * MIN, nextWait(now, 0, now))
        assertEquals(90_000L, nextWait(now - 4 * MIN, 0, now))
        assertEquals(MIN, nextWait(now - 6 * MIN, 0, now))
        assertEquals(5 * MIN, nextWait(now - 20 * MIN, 0, now))
        assertEquals(listOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L), (1..6).map { nextWait(now, it, now) })
    }

    @Test fun recheck() {
        assertNull(recheckLeft(null, now))
        assertEquals(15, recheckLeft(now, now))
        assertEquals(1, recheckLeft(now - 14 * MIN - 1, now))
        assertEquals(0, recheckLeft(now - 15 * MIN, now))
        assertNull(recheckLeft(now - 76 * MIN, now))
    }

    @Test fun parsesFeedNumbersOnly() {
        val body = """[{"type":"sgv","date":20,"sgv":100},{"type":"sgv","date":10,"sgv":90},
            {"type":"mbg","date":5,"sgv":90},{"type":"sgv","date":"6","sgv":90},{"type":"sgv","date":7},
            {"type":"sgv","date":8,"sgv":10},{"type":"sgv","date":9,"sgv":38}]""" // under 39 is a sensor error code
        assertEquals(listOf(Reading(10, 90.0), Reading(20, 100.0)), parseEntries(body))
        assertEquals(band, parseBand("""{"settings":{"thresholds":{"bgTargetBottom":80,"bgTargetTop":180}}}"""))
        assertNull(parseBand("{}"))
        assertEquals(listOf(4L, 9L), parseSensorStarts("""{"sage":{"Sensor Start":{"found":true,"treatmentDate":9},"Sensor Change":{"found":true,"treatmentDate":4}}}"""))
        assertEquals(listOf(4L), parseSensorStarts("""{"sage":{"Sensor Start":{"found":false},"Sensor Change":{"found":true,"treatmentDate":4}}}"""))
        assertNull(parsePodStart("""{"cage":{"found":false,"treatmentDate":4}}""", "cage"))
    }

    @Test fun stopsReadingAnAnswerThatIsTooLong() {
        assertEquals("", readCapped("".reader(), 4))
        assertEquals("abcd", readCapped("abcd".reader(), 4))
        assertEquals("x".repeat(20_000), readCapped("x".repeat(20_000).reader(), 20_000)) // more than one buffer
        assertThrows(FeedException::class.java) { readCapped("abcde".reader(), 4) }
        assertThrows(FeedException::class.java) { readCapped("x".repeat(20_001).reader(), 20_000) }
    }

    @Test fun parsesInsulin() {
        assertEquals(Insulin(1.25, null, 5), parseInsulin("""{"iob":{"iob":1.25,"timestamp":5},"cob":{}}""", 9))
        assertEquals(Insulin(null, 12.0, 9), parseInsulin("""{"iob":{"iob":"1"},"cob":{"cob":12}}""", 9))
    }

    @Test fun findsLastBolusAndCarbs() {
        val body = """[{"eventType":"Carb Correction","carbs":44,"mills":30},
            {"eventType":"Correction Bolus","carbs":null,"insulin":1.75,"mills":30,"automatic":false},
            {"insulin":0.6,"mills":20},{"carbs":13,"date":20},
            {"insulin":0.1,"mills":40,"automatic":true},{"insulin":"2","mills":50},{"insulin":0,"mills":70},
            {"eventType":"Site Change","mills":60},{"insulin":3,"carbs":50}]"""
        assertEquals(LastDoses(Dose(1.75, 30), Dose(44.0, 30)), parseLastDoses(body))
        assertEquals(LastDoses(Dose(0.6, 20), Dose(13.0, 20)), parseLastDoses("""[{"insulin":0.6,"date":20},{"carbs":13,"date":20}]"""))
        assertEquals(LastDoses(null, null), parseLastDoses("[]"))
    }

    @Test fun recheckIsOnlyOfferedWhenOutOfRange() {
        fun offered(g: Double, late: Long = 0) = canStartRecheck(current(run(g, g, g, g, g), band, now + late))
        assertFalse(offered(100.0))
        assertTrue(offered(65.0))
        assertTrue(offered(75.0)) // below the site's range, though not under 3.9
        assertTrue(offered(200.0))
        assertTrue(offered(260.0))
        assertFalse(offered(65.0, 20 * MIN)) // an old low is not a current one
        assertTrue(canStartRecheck(current(run(120.0, 112.0, 104.0, 96.0, 88.0), band, now))) // low soon
    }

    @Test fun fullStatistics() {
        val s = stats(run(50.0, 60.0, 100.0, 200.0, 250.0), band, 0)!!
        assertEquals(listOf(20.0, 20.0, 20.0, 20.0, 20.0), s.zones)
        assertEquals(40, s.hypo)
        assertEquals(0.0, stats(run(100.0, 100.0), band, 0)!!.cv, 0.001)
        // An average of 5.8 mmol/L, checked against GlucoDataHandler's own figures.
        val a = stats(run(5.8 * MGDL_PER_MMOL), band, 0)!!
        assertEquals("5.8 40 5.3 34", "%.1f %d %.1f %d".format(a.gmi, a.gmiMmol, a.hba1c, a.hba1cMmol))
    }

    @Test fun nudgesFireOnceAndRearmWithAMargin() {
        fun at(g: Double, fired: Set<Nudge>) = nudges(current(run(g, g, g, g, g), band, now), fired, now)
        assertEquals(setOf(Nudge.LOW), at(65.0, emptySet()).first)
        assertEquals(emptySet<Nudge>(), at(65.0, setOf(Nudge.LOW)).first)
        assertEquals(setOf(Nudge.LOW), at(72.0, setOf(Nudge.LOW)).second) // hovering on the line
        assertEquals(emptySet<Nudge>(), at(75.0, setOf(Nudge.LOW)).second)
        assertEquals(setOf(Nudge.VERY_LOW), at(53.0, setOf(Nudge.LOW)).first) // a low that got worse speaks again
        assertEquals(setOf(Nudge.LOW, Nudge.VERY_LOW), at(53.0, emptySet()).first)
        assertEquals(emptySet<Nudge>(), at(53.0, setOf(Nudge.LOW, Nudge.VERY_LOW)).first)
        assertEquals(setOf(Nudge.LOW, Nudge.VERY_LOW), at(57.0, setOf(Nudge.LOW, Nudge.VERY_LOW)).second) // hovering on 3.0
        assertEquals(setOf(Nudge.LOW), at(59.0, setOf(Nudge.LOW, Nudge.VERY_LOW)).second)
        assertEquals(setOf(Nudge.VERY_HIGH), at(250.0, emptySet()).first)
        val drop = nudges(current(run(200.0, 180.0, 160.0, 140.0, 120.0), band, now), emptySet(), now)
        assertEquals(setOf(Nudge.LOW_SOON, Nudge.DROPPING), drop.first)
        assertEquals(setOf(Nudge.LOW_SOON), at(75.0, setOf(Nudge.LOW_SOON)).second) // levelled off just above the line
        assertEquals(emptySet<Nudge>(), at(85.0, setOf(Nudge.LOW_SOON)).second)
    }

    @Test fun lostReadingsNudgeOnceAndNeverAsALow() {
        val low = run(60.0, 60.0, 60.0)
        fun after(mins: Int, fired: Set<Nudge>) = nudges(current(low, band, now + mins * MIN), fired, now + mins * MIN)
        assertEquals(emptySet<Nudge>(), after(20, emptySet()).first) // stale, but a short drop in signal
        assertEquals(setOf(Nudge.NO_DATA), after(30, emptySet()).first) // an old low is not reported as a low
        assertEquals(emptySet<Nudge>(), after(60, setOf(Nudge.NO_DATA)).first)
        assertEquals(setOf(Nudge.LOW, Nudge.NO_DATA), after(60, setOf(Nudge.LOW)).second) // what had fired stays fired
        val back = nudges(current(run(100.0, 100.0, 100.0), band, now), setOf(Nudge.NO_DATA), now)
        assertEquals(emptySet<Nudge>(), back.second)
    }

    @Test fun estimatesNeedAFullWeek() {
        assertFalse(estimateReady(288, 1)) // a whole day of readings is still only a day
        assertFalse(estimateReady(864, 3))
        assertFalse(estimateReady(1411, 7)) // under 70% of the week
        assertTrue(estimateReady(1412, 7))
    }

    @Test fun coverageIsTheShareOfExpectedReadings() {
        assertEquals(100, coverage(288, now - DAY, now))
        assertEquals(60, coverage(173, now - DAY, now))
        assertEquals(100, coverage(300, now - DAY, now)) // a few doubled readings never show as over 100%
        assertEquals(0, coverage(0, now - DAY, now))
        assertEquals(100, coverage(1, now, now)) // a period that has only just started
    }

    @Test fun podStages() {
        assertEquals(listOf(0, 1, 2, 0), listOf(60, 69, 73, 81).map { podStage(now - it * HOUR, now) })
    }

    @Test fun sensorStages() {
        val day10 = 10 * 24
        assertEquals(listOf(0, 1, 2, 2, 0), listOf(day10 - 5, day10 - 3, day10 + 1, day10 + 11, day10 + 13).map { sensorStage(now - it * HOUR, now) })
    }

    @Test fun cleansLinks() {
        assertEquals("https://example.test", cleanLink(" https://example.test/ "))
        assertEquals("https://example.test/a", cleanLink("https://example.test/a/?x=1"))
        assertNull(cleanLink("http://example.test"))
        assertNull(cleanLink("not a link"))
        assertNull(cleanLink(""))
    }

    @Test fun graphMovesAndStopsAtBothEnds() {
        val v = GraphView(3 * HOUR)
        val back = v.moved(-2 * HOUR, now)
        assertEquals(now - 2 * HOUR, back.end(now))
        assertEquals(now - 5 * HOUR, back.start(now))
        assertEquals(v, back.moved(5 * HOUR, now)) // back at now, and following it again
        assertEquals(now - 7 * DAY, v.moved(-30 * DAY, now).start(now))
    }

    @Test fun graphZoomsAroundTheFingers() {
        val v = GraphView(4 * HOUR, now - 6 * HOUR)
        val near = v.zoomed(2f, 0.5f, now)
        assertEquals(2 * HOUR, near.ms)
        assertEquals(now - 7 * HOUR, near.end(now)) // the middle hasn't moved
        assertEquals(GraphView(HOUR), GraphView(3 * HOUR).zoomed(50f, 1f, now)) // no closer than an hour, still at now
        assertEquals(GraphView(DAY), GraphView(3 * HOUR).zoomed(0.01f, 0.5f, now)) // no wider than a day, nor past now
    }

    @Test fun graphPicksTheNearestReadingOnShow() {
        val list = run(100.0, 110.0, 120.0)
        assertEquals(110.0, GraphView(HOUR).nearest(list, now - 6 * MIN, now)!!.mgdl, 0.0)
        assertNull(GraphView(HOUR, now - DAY).nearest(list, now - DAY, now))
    }

    /** Published Birmingham sunrise and sunset times in UTC, checked 15 minutes either side. */
    @Test fun nightRunsFromSunsetToSunrise() {
        fun check(day: String, sunrise: String, sunset: String) {
            fun at(time: String) = java.time.Instant.parse("${day}T$time:00Z").toEpochMilli()
            assertTrue(sunIsDown(at(sunrise) - 15 * MIN))
            assertFalse(sunIsDown(at(sunrise) + 15 * MIN))
            assertFalse(sunIsDown(at(sunset) - 15 * MIN))
            assertTrue(sunIsDown(at(sunset) + 15 * MIN))
            assertTrue(sunIsDown(at("00:00")))
            assertFalse(sunIsDown(at("12:00")))
        }
        check("2026-06-21", "03:44", "20:34")
        check("2026-12-21", "08:15", "15:55")
    }

    @Test fun screenSaverGlidesAFairWayAndUsesAllItsRoom() {
        val random = kotlin.random.Random(1)
        val spots = generateSequence(Spot(0f, 1f)) { nextSpot(it, random) }.take(2000).toList()
        for ((a, b) in spots.zipWithNext()) assertTrue(kotlin.math.hypot(a.across - b.across, a.down - b.down) in 0.25f..0.5f)
        for (way in listOf(spots.map { it.across }, spots.map { it.down })) {
            assertTrue(way.all { it in 0f..1f })
            // No tenth of the room gets more than twice its share.
            assertTrue(way.groupingBy { (it * 10).toInt().coerceAtMost(9) }.eachCount().let { it.size == 10 && it.values.max() < 400 })
        }
    }
}
