package io.github.lanthanum89.cgm

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Pure logic, ported from the Stream Deck plugin (plugin.js). No Android imports, so it is unit tested.

const val MIN = 60_000L
const val HOUR = 60 * MIN
const val DAY = 24 * HOUR

const val MGDL_PER_MMOL = 18.0182
const val HYPO_MGDL = 70.0 // 3.9 mmol/L, fixed, separate from the site's own target band
const val VERY_HIGH_MGDL = 250.0 // 13.9 mmol/L
const val STALE_MS = 15 * MIN
const val PREDICT_MIN = 20
const val FIT_MS = 20 * MIN
const val RECHECK_MS = 15 * MIN
const val RECHECK_DROP_MS = HOUR // a due recheck nobody cleared drops itself after this

const val SENSOR_MS = 10 * DAY // Dexcom G7
const val SENSOR_GRACE_MS = 12 * HOUR
const val SENSOR_WARN_MS = 24 * HOUR
const val POD_MS = 72 * HOUR // Omnipod
const val POD_GRACE_MS = 8 * HOUR
const val POD_WARN_MS = 12 * HOUR

data class Reading(val t: Long, val mgdl: Double)
data class Band(val low: Double, val high: Double)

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

/** Delta is in mg/dL since the previous reading, delta15 over about 15 minutes. */
data class Trend(val arrow: Arrow?, val delta: Double?, val delta15: Double?)

data class Current(val tier: Tier, val label: String, val reading: Reading?, val trend: Trend, val stale: Boolean) {
    /** What to show as the big number. An old reading is never shown as if it were current. */
    val value: String get() = if (stale || reading == null) "--" else mmol(reading.mgdl)
}

data class Stats(val count: Int, val below: Int, val inRange: Int, val above: Int, val meanMgdl: Double) {
    val gmi: Double get() = 3.31 + 0.02392 * meanMgdl
}

data class Life(val tier: Tier, val title: String, val value: String, val used: Float?)

fun mmol(mgdl: Double): String = String.format(Locale.UK, "%.1f", mgdl / MGDL_PER_MMOL)

fun signedMmol(mgdl: Double): String {
    val s = String.format(Locale.UK, "%.1f", abs(mgdl / MGDL_PER_MMOL))
    return if (mgdl < 0 && s != "0.0") "-$s" else "+$s"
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
    return Trend(arrow, prev?.let { last.mgdl - it.mgdl }, quarter?.let { last.mgdl - it.mgdl })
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
    if (s >= 0) return null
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
        g < HYPO_MGDL -> Tier.URGENT to "Low"
        soon != null -> Tier.URGENT to "Low in $soon min"
        g < band.low -> Tier.WARN to "Below range"
        g >= VERY_HIGH_MGDL -> Tier.URGENT to "Very high"
        g > band.high -> Tier.WARN to "High"
        else -> Tier.OK to "In range"
    }
    return Current(tier, label, last, tr, false)
}

/** Null when there is nothing to count, so an empty day never shows as 0%. */
fun stats(list: List<Reading>, band: Band, from: Long): Stats? {
    val xs = list.filter { it.t >= from }
    if (xs.isEmpty()) return null
    fun pct(n: Int) = (n * 100.0 / xs.size).roundToInt()
    val below = pct(xs.count { it.mgdl < band.low })
    val above = pct(xs.count { it.mgdl > band.high })
    return Stats(xs.size, below, 100 - below - above, above, xs.map { it.mgdl }.average())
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

/** Minutes left on a recheck, 0 when due, null when there is none or it has dropped itself. */
fun recheckLeft(startedAt: Long?, now: Long): Int? {
    if (startedAt == null || now > startedAt + RECHECK_MS + RECHECK_DROP_MS) return null
    return max(0L, (startedAt + RECHECK_MS - now + MIN - 1) / MIN).toInt()
}
