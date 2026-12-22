package io.github.lanthanum89.cgm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("+0.0", signedMmol(-0.5))
        assertEquals("-0.4", signedMmol(-7.5))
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
        assertEquals(6, lowSoon(falling, now + 5 * MIN)) // time since the reading counts
        assertNull(lowSoon(run(200.0, 192.0, 184.0, 176.0, 168.0), now)) // too far off
        assertNull(lowSoon(run(80.0, 82.0, 84.0), now))
    }

    @Test fun levels() {
        fun label(g: Double) = current(run(g, g, g, g, g), band, now).label
        assertEquals("Low", label(69.0))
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
            {"type":"mbg","date":5,"sgv":90},{"type":"sgv","date":"6","sgv":90},{"type":"sgv","date":7}]"""
        assertEquals(listOf(Reading(10, 90.0), Reading(20, 100.0)), parseEntries(body))
        assertEquals(band, parseBand("""{"settings":{"thresholds":{"bgTargetBottom":80,"bgTargetTop":180}}}"""))
        assertNull(parseBand("{}"))
        assertEquals(9L, parseSensorStart("""{"sage":{"Sensor Start":{"found":true,"treatmentDate":9},"Sensor Change":{"found":true,"treatmentDate":4}}}"""))
        assertEquals(4L, parseSensorStart("""{"sage":{"Sensor Start":{"found":false},"Sensor Change":{"found":true,"treatmentDate":4}}}"""))
        assertNull(parsePodStart("""{"cage":{"found":false,"treatmentDate":4}}""", "cage"))
    }

    @Test fun cleansLinks() {
        assertEquals("https://example.test", cleanLink(" https://example.test/ "))
        assertEquals("https://example.test/a", cleanLink("https://example.test/a/?x=1"))
        assertNull(cleanLink("http://example.test"))
        assertNull(cleanLink("not a link"))
        assertNull(cleanLink(""))
    }
}
