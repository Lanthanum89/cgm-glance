package io.github.lanthanum89.cgm

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.Reader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.UnknownHostException
import kotlin.math.ceil

/** The message is safe to show: it never contains the share link. */
class FeedException(message: String) : Exception(message)

/** Tidies a pasted share link, or returns null if it is not an https address. */
fun cleanLink(text: String): String? = try {
    val u = URI(text.trim())
    if (u.scheme.equals("https", true) && !u.host.isNullOrBlank() && u.userInfo == null)
        "https://${u.authority}${u.path.orEmpty().trimEnd('/')}" else null
} catch (_: URISyntaxException) { null }

// The feed is third-party: only numbers are kept, and none of its text is ever shown.
fun parseEntries(body: String): List<Reading> {
    val a = JSONArray(body)
    return (0 until a.length()).mapNotNull { i ->
        val e = a.optJSONObject(i) ?: return@mapNotNull null
        val t = (e.opt("date") as? Number)?.toLong() ?: return@mapNotNull null
        val g = (e.opt("sgv") as? Number)?.toDouble() ?: return@mapNotNull null
        if (e.optString("type") == "sgv" && g >= MIN_SGV_MGDL && g.isFinite() && t > 0) Reading(t, g) else null
    }.sortedBy { it.t }
}

fun parseBand(body: String): Band? {
    val t = JSONObject(body).optJSONObject("settings")?.optJSONObject("thresholds") ?: return null
    val lo = (t.opt("bgTargetBottom") as? Number)?.toDouble() ?: return null
    val hi = (t.opt("bgTargetTop") as? Number)?.toDouble() ?: return null
    return if (lo in 1.0..hi) Band(lo, hi) else null
}

private fun found(o: JSONObject?): Long? =
    if (o != null && o.optBoolean("found")) (o.opt("treatmentDate") as? Number)?.toLong()?.takeIf { it > 0 } else null

/** The logged sensor change and sensor start, whichever are there. */
fun parseSensorStarts(body: String): List<Long> {
    val s = JSONObject(body).optJSONObject("sage") ?: return emptyList()
    return listOfNotNull(found(s.optJSONObject("Sensor Change")), found(s.optJSONObject("Sensor Start")))
}

data class Insulin(val iob: Double?, val cob: Double?, val at: Long)

/** Insulin and carbs on board, as worked out by the server. */
fun parseInsulin(body: String, now: Long): Insulin {
    val o = JSONObject(body)
    val i = o.optJSONObject("iob")
    return Insulin(
        (i?.opt("iob") as? Number)?.toDouble(), (o.optJSONObject("cob")?.opt("cob") as? Number)?.toDouble(),
        (i?.opt("timestamp") as? Number)?.toLong() ?: now,
    )
}

/** A bolus or some carbs from the feed's log: how much, and when it happened. */
data class Dose(val amount: Double, val t: Long)

data class LastDoses(val bolus: Dose?, val carbs: Dose?)

/** The latest bolus and the latest carbs in the feed's log. An automatic delivery is not counted as a bolus. */
fun parseLastDoses(body: String): LastDoses {
    val a = JSONArray(body)
    var bolus: Dose? = null
    var carbs: Dose? = null
    for (i in 0 until a.length()) {
        val e = a.optJSONObject(i) ?: continue
        val t = (e.opt("mills") as? Number ?: e.opt("date") as? Number)?.toLong()?.takeIf { it > 0 } ?: continue
        val units = (e.opt("insulin") as? Number)?.toDouble()
        val grams = (e.opt("carbs") as? Number)?.toDouble()
        if (units != null && units > 0 && units.isFinite() && !e.optBoolean("automatic") && (bolus == null || t > bolus.t)) bolus = Dose(units, t)
        if (grams != null && grams > 0 && grams.isFinite() && (carbs == null || t > carbs.t)) carbs = Dose(grams, t)
    }
    return LastDoses(bolus, carbs)
}

fun parsePodStart(body: String, key: String): Long? = found(JSONObject(body).optJSONObject(key))

/** Far more than 7 days of readings take up, and small enough to hold in memory. */
const val MAX_BODY_CHARS = 8 * 1024 * 1024

/** Reads the whole answer, or gives up once it is longer than [limit], so an endless one can't use up the phone's memory. */
fun readCapped(reader: Reader, limit: Int = MAX_BODY_CHARS): String {
    val out = StringBuilder()
    val buf = CharArray(8192)
    while (true) {
        val n = reader.read(buf)
        if (n < 0) return out.toString()
        if (out.length + n > limit) throw FeedException("The feed sent far more than this app expects. Check the share link.")
        out.append(buf, 0, n)
    }
}

class Feed(private val base: String) {
    fun readings(since: Long, now: Long): List<Reading> {
        val count = ceil((now - since) / (5.0 * MIN) * 1.3).toInt() + 20
        return get("/api/v1/entries.json?count=$count&find%5Bdate%5D%5B%24gte%5D=$since", ::parseEntries)
    }

    fun band(): Band? = get("/api/v1/status.json", ::parseBand)
    fun sensorStarts(): List<Long> = get("/api/v2/properties/sage", ::parseSensorStarts)
    fun insulin(now: Long): Insulin = get("/api/v2/properties/iob,cob") { parseInsulin(it, now) }
    fun lastDoses(): LastDoses = get("/api/v1/treatments.json?count=40", ::parseLastDoses)
    fun podStart(): Long? =
        get("/api/v2/properties/cage") { parsePodStart(it, "cage") }
            ?: get("/api/v2/properties/iage") { parsePodStart(it, "iage") }

    private fun <T> get(path: String, parse: (String) -> T): T {
        var c: HttpURLConnection? = null
        try {
            c = URL(base + path).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 25_000 // the feed can take 8 seconds to answer
            c.setRequestProperty("User-Agent", "glucose-android")
            val code = c.responseCode
            if (code != 200) throw FeedException("The feed answered with an error (HTTP $code).")
            return parse(c.inputStream.bufferedReader().use { readCapped(it) })
        } catch (_: UnknownHostException) {
            throw FeedException("No internet, or the share link is wrong.")
        } catch (_: SocketTimeoutException) {
            throw FeedException("The feed took too long to answer.")
        } catch (_: JSONException) {
            throw FeedException("The feed sent something this app can't read. Check the share link.")
        } catch (_: IOException) {
            throw FeedException("Could not reach the feed.")
        } finally {
            c?.disconnect()
        }
    }
}
