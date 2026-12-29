package io.github.lanthanum89.cgm

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.min

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Faces.load(this)
        Store.load(this)
        Alerts.channels(this)
    }
}

data class Snapshot(
    val readings: List<Reading> = emptyList(),
    val band: Band = FALLBACK_BAND,
    val sensorFeed: List<Long> = emptyList(),
    val podFeed: Long? = null,
    val insulin: Insulin? = null,
    val fullAt: Long = 0,
    val weekAt: Long = 0,
    val detailsAt: Long = 0,
    val fetchedAt: Long = 0,
    val fails: Int = 0,
    val error: String? = null,
    val detailsError: String? = null,
    val doses: LastDoses? = null,
) {
    /** When the sensor went on, as logged in the feed: the later of its sensor change and sensor start. The pod's is podFeed. */
    val sensorStart: Long? get() = sensorFeed.maxOrNull()

    fun current(now: Long): Current {
        val c = current(readings, band, now)
        return if (readings.isEmpty() && fetchedAt == 0L && error == null) c.copy(label = "Loading") else c
    }
}

/** How much of the screen the screen saver fills, in percent. At the most, it still has a little room to move. */
val SAVER_SIZES = 40..84

data class Settings(
    val link: String? = null,
    val mode: Mode = Mode.AUTO,
    val poster: Look = Look.POSTER,
    val night: Look = Look.NIGHT,
    val recheckAt: Long? = null,
    val nudges: Boolean = true,
    val units: Units = Units.MMOL,
    val saverSize: Int = 74,
) {
    /** One font for both looks, so a choice made in the day carries on at night. */
    fun withFont(f: Font) = copy(poster = poster.copy(font = f), night = night.copy(font = f))

    fun look(now: Long) = when (mode) {
        Mode.AUTO -> if (sunIsDown(now)) night else poster
        Mode.POSTER -> poster
        Mode.NIGHT -> night
    }
}

/** Everything the app remembers, held on this phone only. */
object Store {
    private const val TAG = "Glucose"
    private const val KEEP = 7 * DAY + HOUR
    private lateinit var prefs: SharedPreferences
    private lateinit var file: AtomicFile
    private val fetching = Mutex()

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    fun load(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        file = AtomicFile(File(context.filesDir, "snapshot.json"))
        fun look(key: String, base: Look) = prefs.getString(key, null)?.let(::parseSettings)?.let(base::with) ?: base
        fun time(key: String) = prefs.getLong(key, 0).takeIf { it > 0 }
        _settings.value = Settings(
            link = prefs.getString("link", null),
            mode = Mode.entries.find { it.name == prefs.getString("mode", null) } ?: Mode.AUTO,
            poster = look("poster", Look.POSTER),
            night = look("night", Look.NIGHT),
            recheckAt = time("recheck"),
            nudges = prefs.getBoolean("nudges", true),
            saverSize = prefs.getInt("saverSize", 74).coerceIn(SAVER_SIZES),
            units = Units.entries.find { it.name == prefs.getString("units", null) } ?: Units.MMOL,
        ).let { it.withFont(it.poster.font) }
        units = _settings.value.units
        _snapshot.value = read()
        // Sensor and pod times used to be markable by hand. They come from the feed only now, so old marks are cleared.
        prefs.edit { remove("sensorMark"); remove("sensorIgnored"); remove("podMark") }
    }

    fun change(f: (Settings) -> Settings) {
        val before = _settings.value
        _settings.update(f)
        val s = _settings.value
        units = s.units
        prefs.edit {
            putString("units", s.units.name)
            putString("link", s.link)
            putString("mode", s.mode.name)
            putString("poster", s.poster.toJson().toString())
            putString("night", s.night.toJson().toString())
            putLong("recheck", s.recheckAt ?: 0)
            putBoolean("nudges", s.nudges)
            putInt("saverSize", s.saverSize)
        }
        if (s.link != before.link) show(Snapshot()) // never show one feed's readings under another
    }

    /** Which nudges have fired and not cleared. Kept on disk so a restart doesn't repeat them. */
    var fired: Set<Nudge>
        get() = prefs.getStringSet("fired", null).orEmpty().mapNotNull { n -> Nudge.entries.find { it.name == n } }.toSet()
        set(v) = prefs.edit { putStringSet("fired", v.map { it.name }.toSet()) }

    /** The last pod nudge sent: which pod, and which stage. */
    var podNudged: Pair<Long, Int>
        get() = prefs.getLong("podNudgedFor", 0) to prefs.getInt("podNudgedStage", 0)
        set(v) = prefs.edit { putLong("podNudgedFor", v.first); putInt("podNudgedStage", v.second) }

    /** The last sensor nudge sent: which sensor, and which stage. */
    var sensorNudged: Pair<Long, Int>
        get() = prefs.getLong("sensorNudgedFor", 0) to prefs.getInt("sensorNudgedStage", 0)
        set(v) = prefs.edit { putLong("sensorNudgedFor", v.first); putInt("sensorNudgedStage", v.second) }

    fun show(s: Snapshot) {
        _snapshot.value = s
        write(s)
    }

    fun fail(message: String) = _snapshot.update { it.copy(error = message) }

    /** Fetches what is new. Problems end up in the snapshot, where the screen shows them. */
    suspend fun refresh() = fetching.withLock {
        withContext(Dispatchers.IO) {
            val link = _settings.value.link ?: return@withContext
            val feed = Feed(link)
            val now = System.currentTimeMillis()
            val old = _snapshot.value
            val full = now - old.fullAt > 3 * HOUR || old.readings.isEmpty()
            val since = min(if (full) now - DAY - HOUR else now, (old.readings.lastOrNull()?.t ?: now) - 30 * MIN).coerceAtLeast(now - KEEP)
            val next = try {
                // A reading dated in the future would never go stale, so it is dropped.
                val fresh = feed.readings(since, now).filter { it.t <= now + 2 * MIN }
                old.copy(
                    readings = merge(old.readings, fresh, now - KEEP),
                    fullAt = if (full) now else old.fullAt,
                    fetchedAt = now, fails = 0, error = null,
                )
            } catch (e: FeedException) {
                old.copy(fails = old.fails + 1, error = e.message)
            }
            if (_settings.value.link != link) return@withContext
            if (next.error != null) {
                show(next)
                return@withContext
            }
            // The screen gets the readings straight away, but the file is written once, when the details are in too.
            _snapshot.value = next
            val withDetails = try {
                details(feed, next, now)
            } catch (e: Exception) {
                if (_settings.value.link == link) write(next) // the readings are kept even if the details went wrong
                throw e
            }
            if (_settings.value.link == link) show(withDetails)
        }
    }

    /** The rest: insulin each time, band, sensor and pod every 15 minutes, 7 days of history once. A failure is shown, and readings carry on. */
    private suspend fun details(feed: Feed, s: Snapshot, now: Long): Snapshot = coroutineScope {
        fun <T> part(f: () -> T) = async(Dispatchers.IO) {
            try { Result.success(f()) } catch (e: FeedException) { Result.failure(e) }
        }
        val due = now - s.detailsAt > 15 * MIN
        val insulin = part { feed.insulin(now) }
        val doses = part(feed::lastDoses)
        val band = if (due) part(feed::band) else null
        val sensor = if (due) part(feed::sensorStarts) else null
        val pod = if (due) part(feed::podStart) else null
        val week = if (s.weekAt == 0L) part { feed.readings(now - KEEP, now) } else null
        val i = insulin.await()
        val d = doses.await()
        val b = band?.await()
        val se = sensor?.await()
        val p = pod?.await()
        val w = week?.await()
        val slow = listOfNotNull("target range".takeIf { b?.isFailure == true }, "sensor".takeIf { se?.isFailure == true }, "pod".takeIf { p?.isFailure == true })
        val failed = slow + listOfNotNull("insulin".takeIf { i.isFailure }, "last bolus and carbs".takeIf { d.isFailure }, "7 day history".takeIf { w?.isFailure == true })
        s.copy(
            readings = w?.getOrNull()?.let { all -> merge(s.readings, all.filter { it.t <= now + 2 * MIN }, now - KEEP) } ?: s.readings,
            weekAt = if (w?.isSuccess == true) now else s.weekAt,
            insulin = i.getOrNull(), // an old figure must never look current, so it goes blank instead
            // These carry their own time, so the last known ones are kept if a fetch fails. One dated in the future is dropped.
            doses = d.getOrNull()?.let { l -> LastDoses(l.bolus?.takeIf { it.t <= now + 2 * MIN }, l.carbs?.takeIf { it.t <= now + 2 * MIN }) } ?: s.doses,
            band = b?.getOrNull() ?: s.band,
            sensorFeed = se?.getOrNull() ?: s.sensorFeed,
            podFeed = if (p?.isSuccess == true) p.getOrNull() else s.podFeed,
            detailsAt = if (due && slow.isEmpty()) now else s.detailsAt,
            detailsError = if (failed.isEmpty()) null else "Could not update: ${failed.joinToString(", ")}.",
        )
    }

    private fun write(s: Snapshot) {
        val o = JSONObject()
            .put("t", JSONArray(s.readings.map { it.t })).put("g", JSONArray(s.readings.map { it.mgdl }))
            .put("low", s.band.low).put("high", s.band.high)
            .put("sensor", JSONArray(s.sensorFeed)).put("pod", s.podFeed ?: 0).put("week", s.weekAt)
            .put("full", s.fullAt).put("details", s.detailsAt).put("fetched", s.fetchedAt)
        synchronized(file) {
            try {
                val out = file.startWrite()
                try {
                    out.write(o.toString().toByteArray())
                    file.finishWrite(out)
                } catch (e: IOException) {
                    file.failWrite(out)
                    throw e
                }
            } catch (e: IOException) {
                Log.e(TAG, "Could not save readings", e)
                _snapshot.update { it.copy(error = "Could not save readings on this phone. Is storage full?") }
            }
        }
    }

    private fun read(): Snapshot = try {
        val o = JSONObject(String(file.readFully()))
        val t = o.getJSONArray("t")
        val g = o.getJSONArray("g")
        Snapshot(
            readings = List(t.length()) { Reading(t.getLong(it), g.getDouble(it)) },
            band = Band(o.getDouble("low"), o.getDouble("high")),
            sensorFeed = o.getJSONArray("sensor").let { a -> List(a.length()) { a.getLong(it) } },
            podFeed = o.getLong("pod").takeIf { it > 0 },
            weekAt = o.getLong("week"),
            fullAt = o.getLong("full"), detailsAt = o.getLong("details"), fetchedAt = o.getLong("fetched"),
        )
    } catch (_: IOException) {
        Snapshot() // first run
    } catch (e: JSONException) {
        Log.e(TAG, "Saved readings were unreadable, fetching them again", e)
        Snapshot()
    }
}
