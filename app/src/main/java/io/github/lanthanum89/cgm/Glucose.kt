package io.github.lanthanum89.cgm

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// Pure logic, ported from the Stream Deck plugin (plugin.js). No Android imports, so it is unit tested.

const val MIN = 60_000L
const val HOUR = 60 * MIN
const val DAY = 24 * HOUR

const val MGDL_PER_MMOL = 18.0182
const val HYPO_MGDL = 70.0 // 3.9 mmol/L, fixed, separate from the site's own target band
const val VERY_LOW_MGDL = 54.0 // 3.0 mmol/L
const val VERY_HIGH_MGDL = 250.0 // 13.9 mmol/L
const val STALE_MS = 15 * MIN
const val PREDICT_MIN = 20
const val FIT_MS = 20 * MIN
const val LOW_SOON_SLOPE = -0.5 // mg/dL a minute. A gentler drift just above 3.9 is sensor noise, not a fall
const val LOW_SOON_REARM_MGDL = HYPO_MGDL + 10 // 4.4 mmol/L, so hovering above the line doesn't nudge again and again
const val MIN_SGV_MGDL = 39.0 // Dexcom's "LOW". Anything under it in a Nightscout feed is a sensor error code, not a reading
const val NO_DATA_MS = 30 * MIN // longer than stale, so a short signal drop doesn't nudge
const val RECHECK_MS = 15 * MIN
const val RECHECK_DROP_MS = HOUR // a due recheck nobody cleared drops itself after this

const val GRAPH_MIN_MS = HOUR
const val GRAPH_MAX_MS = DAY
const val GRAPH_BACK_MS = 7 * DAY // how far back readings are kept

const val SENSOR_MS = 10 * DAY // Dexcom G7
const val SENSOR_GRACE_MS = 12 * HOUR
const val SENSOR_WARN_MS = 24 * HOUR
const val POD_MS = 72 * HOUR // Omnipod
const val POD_GRACE_MS = 8 * HOUR
const val POD_WARN_MS = 12 * HOUR

data class Reading(val t: Long, val mgdl: Double)
data class Band(val low: Double, val high: Double)

/** The stretch of time a graph shows. to is null while it follows now, and a time once it has been dragged back. */
data class GraphView(val ms: Long, val to: Long? = null) {
    fun end(now: Long) = to ?: now
    fun start(now: Long) = end(now) - ms

    /** Dragged by this much time: negative goes back. It stops at the oldest readings kept, and at now. */
    fun moved(by: Long, now: Long): GraphView {
        val end = (end(now) + by).coerceAtLeast(now - GRAPH_BACK_MS + ms)
        return copy(to = end.takeIf { it < now })
    }

    /** Zoomed in (over 1) or out (under 1), keeping still the time that is this far across, from 0 at the left to 1. */
    fun zoomed(by: Float, across: Float, now: Long): GraphView {
        val wide = (ms / by.toDouble()).toLong().coerceIn(GRAPH_MIN_MS, GRAPH_MAX_MS)
        val still = start(now) + (ms * across.toDouble()).toLong()
        return GraphView(wide, still + (wide * (1 - across.toDouble())).toLong()).moved(0, now)
    }

    /** The reading nearest to a time, out of those on show. */
    fun nearest(list: List<Reading>, t: Long, now: Long): Reading? =
        list.filter { it.t in start(now)..end(now) }.minByOrNull { abs(it.t - t) }
}

val FALLBACK_BAND = Band(70.0, 180.0)

/** How loud a state is. Always shown with a text label and icon too, never by colour alone. */
enum class Tier { OK, WARN, URGENT }

enum class Arrow(val degrees: Int, val double: Boolean, val glyph: String, val words: String) {
    UP_FAST(-90, true, "⇈", "rising very fast"),
    UP(-90, false, "↑", "rising fast"),
    UP_SLOW(-45, false, "↗", "rising"),
    FLAT(0, false, "→", "steady"),
    DOWN_SLOW(45, false, "↘", "falling"),
    DOWN(90, false, "↓", "falling fast"),
    DOWN_FAST(90, true, "⇊", "falling very fast"),
}

/** Changes in mg/dL: a minute, since the previous reading, and over about 15 minutes. */
data class Trend(val arrow: Arrow?, val delta: Double?, val delta15: Double?, val rate: Double? = null)

data class Current(val tier: Tier, val label: String, val reading: Reading?, val trend: Trend, val stale: Boolean, val soon: Int? = null) {
    /** What to show as the big number. An old reading is never shown as if it were current. */
    val value: String get() = if (stale || reading == null) "--" else show(reading.mgdl)
}

/** Percentages of readings. below, inRange and above use the site's band, the zones are the fixed consensus ones. */
data class Stats(
    val count: Int, val below: Int, val inRange: Int, val above: Int, val hypo: Int, val meanMgdl: Double, val cv: Double, val zones: List<Double>,
) {
    val gmi: Double get() = 3.31 + 0.02392 * meanMgdl
    val gmiMmol: Int get() = (12.71 + 4.70587 * meanMgdl / MGDL_PER_MMOL).roundToInt()
    val hba1c: Double get() = (meanMgdl + 46.7) / 28.7
    val hba1cMmol: Int get() = ((hba1c - 2.15) * 10.929).roundToInt()
}

const val HYPO_TARGET_PCT = 4 // the consensus target is under 4% of readings below 3.9
const val CV_TARGET = 36.0
const val ESTIMATE_DAYS = 7

/**
 * GMI and estimated HbA1c describe weeks, not a day, so a good or bad afternoon must not show as one.
 * They are worth showing only for the full 7 days this app keeps, with at least 70% of the readings there.
 */
fun estimateReady(count: Int, days: Int): Boolean = days >= ESTIMATE_DAYS && count >= days * 288 * 0.7

data class Life(val tier: Tier, val title: String, val value: String, val used: Float?)

enum class Units(val label: String, val spoken: String) {
    MMOL("mmol/L", "millimoles per litre"), MGDL("mg/dL", "milligrams per decilitre");

    val other: Units get() = if (this == MMOL) MGDL else MMOL
}

/** The unit readings are shown in. Store sets it from the saved setting; everything is still worked out in mg/dL. */
@Volatile var units = Units.MMOL

fun mmol(mgdl: Double): String = String.format(Locale.UK, "%.1f", mgdl / MGDL_PER_MMOL)

/** A reading in the chosen unit: one decimal place in mmol/L, a whole number in mg/dL. */
fun show(mgdl: Double, u: Units = units): String = if (u == Units.MMOL) mmol(mgdl) else mgdl.roundToInt().toString()

fun signed(mgdl: Double, u: Units = units): String {
    val s = show(abs(mgdl), u)
    return if (mgdl < 0 && s.any { it in '1'..'9' }) "-$s" else "+$s"
}

/** The names of the statistics zones, highest first, with the other unit's figures in brackets. */
fun zoneNames(u: Units = units): List<String> {
    val mmol = listOf("13.9 and over", "10.1 to 13.8", "3.9 to 10.0", "3.0 to 3.8", "Under 3.0")
    val mgdl = listOf("250 and over", "181 to 249", "70 to 180", "54 to 69", "Under 54")
    val mmolShort = listOf("13.9+", "10.1-13.8", "3.9-10.0", "3.0-3.8", "<3.0")
    val mgdlShort = listOf("250+", "181-249", "70-180", "54-69", "<54")
    return if (u == Units.MMOL) mmol.zip(mgdlShort) { a, b -> "$a ($b)" } else mgdl.zip(mmolShort) { a, b -> "$a ($b)" }
}

fun duration(ms: Long): String {
    val m = abs(ms) / MIN
    return when {
        m >= 24 * 60 -> "${m / (24 * 60)}d ${m / 60 % 24}h"
        m >= 60 -> "${m / 60}h ${m % 60}m"
        else -> "$m min"
    }
}

/** Dexcom's arrow bands (1, 2 and 3 mg/dL a minute), from the change over 10 to 20 minutes. */
fun trend(list: List<Reading>): Trend {
    val last = list.lastOrNull() ?: return Trend(null, null, null)
    val prev = list.lastOrNull { last.t - it.t in 4 * MIN..7 * MIN }
    val prior = list.lastOrNull { last.t - it.t in 10 * MIN..20 * MIN }
    val rate = prior?.let { (last.mgdl - it.mgdl) / ((last.t - it.t).toDouble() / MIN) }
    val arrow = rate?.let {
        when {
            it > 3 -> Arrow.UP_FAST
            it > 2 -> Arrow.UP
            it > 1 -> Arrow.UP_SLOW
            it >= -1 -> Arrow.FLAT
            it >= -2 -> Arrow.DOWN_SLOW
            it >= -3 -> Arrow.DOWN
            else -> Arrow.DOWN_FAST
        }
    }
    val quarter = list.lastOrNull { last.t - it.t in 14 * MIN..17 * MIN }
    return Trend(arrow, prev?.let { last.mgdl - it.mgdl }, quarter?.let { last.mgdl - it.mgdl }, rate)
}

/** Least-squares slope over the last 20 minutes, mg/dL a minute. */
fun slope(list: List<Reading>): Double? {
    val last = list.lastOrNull() ?: return null
    val xs = list.filter { last.t - it.t <= FIT_MS }
    if (xs.size < 3) return null
    val mx = xs.map { (it.t - last.t).toDouble() }.average()
    val my = xs.map { it.mgdl }.average()
    var num = 0.0
    var den = 0.0
    for (x in xs) {
        val dx = x.t - last.t - mx
        num += dx * (x.mgdl - my)
        den += dx * dx
    }
    return if (den > 0) num / den * MIN else null
}

/** Minutes until a straight line crosses 3.9, if that is within 20 minutes. Null otherwise. */
fun lowSoon(list: List<Reading>, now: Long): Int? {
    val last = list.lastOrNull() ?: return null
    if (last.mgdl < HYPO_MGDL) return null
    val s = slope(list) ?: return null
    if (s > LOW_SOON_SLOPE) return null
    val mins = (last.mgdl - HYPO_MGDL) / -s - (now - last.t).toDouble() / MIN
    return if (mins <= PREDICT_MIN) max(1, mins.roundToInt()) else null
}

fun current(list: List<Reading>, band: Band, now: Long): Current {
    val last = list.lastOrNull() ?: return Current(Tier.WARN, "No data", null, Trend(null, null, null), true)
    val tr = trend(list)
    if (now - last.t > STALE_MS) return Current(Tier.WARN, "No data for ${duration(now - last.t)}", last, tr, true)
    val soon = lowSoon(list, now)
    val g = last.mgdl
    val (tier, label) = when {
        g < VERY_LOW_MGDL -> Tier.URGENT to "Very low"
        g < HYPO_MGDL -> Tier.WARN to "Low" // amber, as Nocturne shows it; red is kept for very low
        soon != null -> Tier.WARN to "Low in $soon min"
        g < band.low -> Tier.WARN to "Below range"
        g >= VERY_HIGH_MGDL -> Tier.URGENT to "Very high"
        g > band.high -> Tier.WARN to "High"
        else -> Tier.OK to "In range"
    }
    return Current(tier, label, last, tr, false, soon)
}

/** Null when there is nothing to count, so an empty day never shows as 0%. */
fun stats(list: List<Reading>, band: Band, from: Long, to: Long = Long.MAX_VALUE): Stats? {
    val xs = list.filter { it.t in from..to }
    if (xs.isEmpty()) return null
    fun pct(n: Int) = (n * 100.0 / xs.size).roundToInt()
    val below = pct(xs.count { it.mgdl < band.low })
    val above = pct(xs.count { it.mgdl > band.high })
    val mean = xs.map { it.mgdl }.average()
    val sd = sqrt(xs.map { (it.mgdl - mean) * (it.mgdl - mean) }.average())
    val zones = IntArray(5)
    for (x in xs) zones[when {
        x.mgdl >= VERY_HIGH_MGDL -> 0
        x.mgdl > 180 -> 1
        x.mgdl >= HYPO_MGDL -> 2
        x.mgdl >= VERY_LOW_MGDL -> 3
        else -> 4
    }]++
    return Stats(xs.size, below, 100 - below - above, above, pct(xs.count { it.mgdl < HYPO_MGDL }), mean, sd / mean * 100, zones.map { it * 100.0 / xs.size })
}

const val COVERAGE_WARN_PCT = 80 // under this, a card says how much of the period its figures are from

/** The share of the readings expected between two times, one every 5 minutes, that are there. In percent. */
fun coverage(count: Int, from: Long, to: Long): Int = (count * 100L / ((to - from) / (5 * MIN)).coerceAtLeast(1)).toInt().coerceIn(0, 100)

/** Gentle notifications. Each fires once when its condition starts, and is ready again only once that has clearly ended. */
// New ones go on the end: a nudge's place in this list is part of its notification's id.
enum class Nudge { LOW, VERY_HIGH, LOW_SOON, DROPPING, NO_DATA, VERY_LOW }

/** Returns what to say now, and which have fired and not yet cleared. An old reading only ever says "no data". */
fun nudges(c: Current, fired: Set<Nudge>, now: Long): Pair<Set<Nudge>, Set<Nudge>> {
    val last = c.reading ?: return emptySet<Nudge>() to fired
    val g = last.mgdl
    if (c.stale) {
        return if (now - last.t >= NO_DATA_MS) (setOf(Nudge.NO_DATA) - fired) to (fired + Nudge.NO_DATA) else emptySet<Nudge>() to fired
    }
    val rate = c.trend.rate
    val on = mapOf(
        Nudge.LOW to (g < HYPO_MGDL), Nudge.VERY_LOW to (g < VERY_LOW_MGDL), Nudge.VERY_HIGH to (g >= VERY_HIGH_MGDL),
        Nudge.LOW_SOON to (c.soon != null), Nudge.DROPPING to (rate != null && rate < -3),
    ).filterValues { it }.keys
    val clear = mapOf(
        Nudge.LOW to (g >= HYPO_MGDL + 5), Nudge.VERY_LOW to (g >= VERY_LOW_MGDL + 5), Nudge.VERY_HIGH to (g < VERY_HIGH_MGDL - 10),
        Nudge.LOW_SOON to (c.soon == null && g >= LOW_SOON_REARM_MGDL), Nudge.DROPPING to (rate == null || rate > -2),
        Nudge.NO_DATA to true, // readings are back
    ).filterValues { it }.keys
    return (on - fired) to ((fired - clear) + on)
}

/** 1 in the pod's last 4 hours, 2 once it has ended and is in its grace period, otherwise 0. */
fun podStage(start: Long, now: Long): Int = stage(start, now, POD_MS, POD_GRACE_MS)

/** The same for the sensor: 1 in its last 4 hours, 2 in its grace period, otherwise 0. */
fun sensorStage(start: Long, now: Long): Int = stage(start, now, SENSOR_MS, SENSOR_GRACE_MS)

private fun stage(start: Long, now: Long, session: Long, grace: Long): Int {
    val left = start + session - now
    return if (left <= -grace) 0 else if (left <= 0) 2 else if (left <= 4 * HOUR) 1 else 0
}

fun sensorLife(start: Long?, now: Long) = life("sensor", start, now, SENSOR_MS, SENSOR_GRACE_MS, SENSOR_WARN_MS)
fun podLife(start: Long?, now: Long) = life("pod", start, now, POD_MS, POD_GRACE_MS, POD_WARN_MS)

private fun life(what: String, start: Long?, now: Long, session: Long, grace: Long, warn: Long): Life {
    val name = what.replaceFirstChar { it.uppercase() }
    if (start == null) return Life(Tier.WARN, name, "Unknown", null)
    val left = start + session - now
    val graceLeft = left + grace
    val used = ((now - start).toFloat() / session).coerceIn(0f, 1f)
    return when {
        // Past grace a pod has stopped delivering insulin. A sensor has only stopped reading.
        graceLeft <= 0 -> Life(if (what == "pod") Tier.URGENT else Tier.WARN, "$name ended", "Change it", 1f)
        left <= 0 -> Life(Tier.WARN, "Change $what", "${duration(graceLeft)} grace", 1f)
        left <= warn -> Life(Tier.WARN, "$name, change soon", duration(left), used)
        else -> Life(Tier.OK, name, duration(left), used)
    }
}

/** Adds new readings to what we hold, one per timestamp, oldest first, dropping any older than keepFrom. */
fun merge(old: List<Reading>, new: List<Reading>, keepFrom: Long): List<Reading> =
    (old + new).associateBy { it.t }.values.filter { it.t >= keepFrom }.sortedBy { it.t }

/**
 * Fetch 30 seconds after the next reading is due, so a new one shows quickly. A failed fetch retries
 * after 30s, 60s, 2m, 4m, then every 5m. A late reading is checked each minute until it is stale.
 */
fun nextWait(lastReading: Long?, fails: Int, now: Long): Long {
    if (fails > 0) return min(5 * MIN, 30_000L shl min(fails - 1, 4))
    val last = lastReading ?: return 5 * MIN
    val due = last + 5 * MIN + 30_000 - now
    return when {
        due >= 30_000 -> min(due, 5 * MIN)
        now - last < STALE_MS -> MIN
        else -> 5 * MIN
    }
}

/** The recheck button is only offered when there is something to treat: a current reading that is not in range. */
fun canStartRecheck(c: Current): Boolean = !c.stale && c.tier != Tier.OK

/** Minutes left on a recheck, 0 when due, null when there is none or it has dropped itself. */
fun recheckLeft(startedAt: Long?, now: Long): Int? {
    if (startedAt == null || now > startedAt + RECHECK_MS + RECHECK_DROP_MS) return null
    return max(0L, (startedAt + RECHECK_MS - now + MIN - 1) / MIN).toInt()
}

/** A place in the screen saver's spare room, each way from 0 to 1. */
data class Spot(val across: Float, val down: Float)

/** Somewhere new to glide to: far enough to give the last place a rest, near enough to go slowly, and never held against an edge. */
fun nextSpot(from: Spot, random: Random): Spot {
    while (true) {
        val to = Spot(random.nextFloat(), random.nextFloat())
        if (hypot(to.across - from.across, to.down - from.down) in 0.25f..0.5f) return to
    }
}

/**
 * True between sunset and sunrise. Worked out for the middle of England, so the app needs no location permission.
 * Elsewhere in the UK it is up to about half an hour out. Standard low precision sun position formula.
 */
fun sunIsDown(now: Long, lat: Double = 52.5, lon: Double = -1.5): Boolean {
    fun rad(deg: Double) = deg * PI / 180
    val d = now / DAY.toDouble() - 10957.5 // days since noon on 1 January 2000
    val g = rad(357.529 + 0.98560028 * d)
    val l = rad(280.459 + 0.98564736 * d + 1.915 * sin(g) + 0.020 * sin(2 * g))
    val tilt = rad(23.439)
    val declination = asin(sin(tilt) * sin(l))
    val hourAngle = rad(280.46062 + 360.98564737 * d + lon) - atan2(cos(tilt) * sin(l), cos(l))
    val height = asin(sin(rad(lat)) * sin(declination) + cos(rad(lat)) * cos(declination) * cos(hourAngle))
    return height < rad(-0.833) // the sun's top edge touching the horizon
}
