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

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.load(this)
        Alerts.channels(this)
    }
}

data class Snapshot(
    val readings: List<Reading> = emptyList(),
    val band: Band = FALLBACK_BAND,
    val sensorStart: Long? = null,
    val podStart: Long? = null,
    val fullAt: Long = 0,
    val detailsAt: Long = 0,
    val fetchedAt: Long = 0,
    val fails: Int = 0,
    val error: String? = null,
    val detailsError: String? = null,
) {
    fun current(now: Long): Current {
        val c = current(readings, band, now)
        return if (readings.isEmpty() && fetchedAt == 0L && error == null) c.copy(label = "Loading") else c
    }
}

data class Settings(
    val link: String? = null,
    val mode: Mode = Mode.AUTO,
    val poster: Look = Look.POSTER,
    val night: Look = Look.NIGHT,
    val recheckAt: Long? = null,
) {
    fun look(dark: Boolean) = when (mode) {
        Mode.AUTO -> if (dark) night else poster
        Mode.POSTER -> poster
        Mode.NIGHT -> night
    }
}

/** Everything the app remembers, held on this phone only. */
object Store {
    private const val TAG = "Glucose"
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
        _settings.value = Settings(
            link = prefs.getString("link", null),
            mode = Mode.entries.find { it.name == prefs.getString("mode", null) } ?: Mode.AUTO,
            poster = look("poster", Look.POSTER),
            night = look("night", Look.NIGHT),
            recheckAt = prefs.getLong("recheck", 0).takeIf { it > 0 },
        )
        _snapshot.value = read()
    }

    fun change(f: (Settings) -> Settings) {
        val before = _settings.value
        _settings.update(f)
        val s = _settings.value
        prefs.edit {
            putString("link", s.link)
            putString("mode", s.mode.name)
            putString("poster", s.poster.toJson().toString())
            putString("night", s.night.toJson().toString())
            putLong("recheck", s.recheckAt ?: 0)
        }
        if (s.link != before.link) show(Snapshot()) // never show one feed's readings under another
    }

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
            val since = if (full) now - DAY - HOUR else old.readings.last().t - 30 * MIN
            val next = try {
                // A reading dated in the future would never go stale, so it is dropped.
                val fresh = feed.readings(since, now).filter { it.t <= now + 2 * MIN }
                old.copy(
                    readings = merge(old.readings, fresh, now - DAY - HOUR),
                    fullAt = if (full) now else old.fullAt,
                    fetchedAt = now, fails = 0, error = null,
                )
            } catch (e: FeedException) {
                old.copy(fails = old.fails + 1, error = e.message)
            }
            if (_settings.value.link != link) return@withContext
            show(next)
            if (next.error == null && now - old.detailsAt > 15 * MIN) {
                val withDetails = details(feed, next, now)
                if (_settings.value.link == link) show(withDetails)
            }
        }
    }

    /** Target band, sensor and pod. A failure here keeps the old values and says so, readings carry on. */
    private suspend fun details(feed: Feed, s: Snapshot, now: Long): Snapshot = coroutineScope {
        fun <T> part(f: () -> T) = async(Dispatchers.IO) {
            try { Result.success(f()) } catch (e: FeedException) { Result.failure(e) }
        }
        val band = part(feed::band)
        val sensor = part(feed::sensorStart)
        val pod = part(feed::podStart)
        val b = band.await()
        val se = sensor.await()
        val p = pod.await()
        val failed = listOfNotNull("target range".takeIf { b.isFailure }, "sensor".takeIf { se.isFailure }, "pod".takeIf { p.isFailure })
        s.copy(
            band = b.getOrNull() ?: s.band,
            sensorStart = if (se.isSuccess) se.getOrNull() else s.sensorStart,
            podStart = if (p.isSuccess) p.getOrNull() else s.podStart,
            detailsAt = if (failed.isEmpty()) now else s.detailsAt,
            detailsError = if (failed.isEmpty()) null else "Could not update: ${failed.joinToString(", ")}. Showing the last known.",
        )
    }

    private fun write(s: Snapshot) {
        val o = JSONObject()
            .put("t", JSONArray(s.readings.map { it.t })).put("g", JSONArray(s.readings.map { it.mgdl }))
            .put("low", s.band.low).put("high", s.band.high)
            .put("sensor", s.sensorStart ?: 0).put("pod", s.podStart ?: 0)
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
            sensorStart = o.getLong("sensor").takeIf { it > 0 },
            podStart = o.getLong("pod").takeIf { it > 0 },
            fullAt = o.getLong("full"), detailsAt = o.getLong("details"), fetchedAt = o.getLong("fetched"),
        )
    } catch (_: IOException) {
        Snapshot() // first run
    } catch (e: JSONException) {
        Log.e(TAG, "Saved readings were unreadable, fetching them again", e)
        Snapshot()
    }
}
