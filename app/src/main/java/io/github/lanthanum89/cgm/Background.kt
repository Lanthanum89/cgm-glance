package io.github.lanthanum89.cgm

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun clock(t: Long): String = SimpleDateFormat("HH:mm", Locale.UK).format(Date(t))
fun dayClock(t: Long): String = SimpleDateFormat("EEE HH:mm", Locale.UK).format(Date(t))

/** Just the time for something in the last 20 hours, with the day for anything older, so yesterday's 12:17 can't pass for today's. */
fun recentClock(t: Long, now: Long): String = if (now - t < 20 * HOUR) clock(t) else dayClock(t)

/** The line under the big number: the delta and the reading's age, or the last reading once it is too old to show as current. */
fun subLine(c: Current, now: Long): String = when {
    c.reading == null -> ""
    c.stale -> "Last reading ${show(c.reading.mgdl)} at ${dayClock(c.reading.t)}"
    else -> listOfNotNull(c.trend.delta?.let { "${signed(it)} ${units.label}" }, "${duration(now - c.reading.t)} ago").joinToString(", ")
}

/** Keeps the phone awake just long enough to fetch. Times out on its own. */
private object Awake {
    private var lock: PowerManager.WakeLock? = null

    @Synchronized fun hold(context: Context) {
        val l = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glucose:fetch").apply { setReferenceCounted(false) }.also { lock = it }
        l.acquire(2 * MIN)
    }

    @Synchronized fun release() { lock?.takeIf { it.isHeld }?.release() }
}

/** Fetches on each start, then books an alarm for the next one. The notification and widget follow the store. */
class GlucoseService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { combine(Store.snapshot, Store.settings) { _, _ -> }.collect { paint() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, Alerts.READING_ID, Alerts.reading(this), type)
        } catch (e: IllegalStateException) {
            Log.e("Glucose", "Not allowed to run in the background", e)
            Store.fail(BLOCKED)
            Alarms.tick(this, System.currentTimeMillis() + 5 * MIN)
            letGo()
            stopSelf()
            return START_NOT_STICKY
        }
        if (Store.settings.value.link == null) {
            letGo()
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive != true) {
            Awake.hold(this)
            job = scope.launch {
                try {
                    Store.refresh()
                    Alerts.nudge(this@GlucoseService)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Anything the fetch didn't expect. Only the kind of error is shown, because its message could hold the share link.
                    Log.e("Glucose", "Update failed: ${e.javaClass.simpleName}")
                    Store.fail("$UNEXPECTED (${e.javaClass.simpleName})")
                } finally {
                    paint() // also when nothing new came in, so an old reading turns to "No data" on time
                    Alarms.next(this@GlucoseService)
                    Awake.release()
                }
            }
        }
        return START_STICKY
    }

    /** Drops the wake lock the alarm took when no fetch is going to start. One already under way keeps it. */
    private fun letGo() {
        if (job?.isActive != true) Awake.release()
    }

    private fun paint() {
        Alerts.post(this, Alerts.READING_ID, Alerts.reading(this))
        updateWidgets(this)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val BLOCKED = "Android blocked background updates. Set this app's battery use to Unrestricted."
        const val UNEXPECTED = "Something went wrong while updating. It will try again."

        fun start(context: Context) {
            if (Store.settings.value.link == null) {
                Awake.release()
                return
            }
            try {
                ContextCompat.startForegroundService(context, Intent(context, GlucoseService::class.java))
            } catch (e: IllegalStateException) {
                Log.e("Glucose", "Not allowed to start in the background", e)
                Store.fail(BLOCKED)
                Alarms.tick(context, System.currentTimeMillis() + 5 * MIN)
                Awake.release()
            }
        }
    }
}

object Alarms {
    private fun intent(context: Context, to: Class<out BroadcastReceiver>) =
        PendingIntent.getBroadcast(context, 0, Intent(context, to), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun set(context: Context, at: Long, to: Class<out BroadcastReceiver>) {
        val am = context.getSystemService(AlarmManager::class.java)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(context, to))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(context, to))
    }

    fun tick(context: Context, at: Long) = set(context, at, TickReceiver::class.java)

    /** The next fetch, or the moment the reading goes stale if that comes first. */
    fun next(context: Context) {
        val s = Store.snapshot.value
        val now = System.currentTimeMillis()
        val last = s.readings.lastOrNull()?.t
        val fetch = now + nextWait(last, s.fails, now)
        val stale = last?.let { it + STALE_MS + 1000 }?.takeIf { it > now }
        tick(context, if (stale != null) minOf(fetch, stale) else fetch)
    }

    /** Books or cancels the recheck reminder to match the settings. */
    fun recheck(context: Context) {
        val at = Store.settings.value.recheckAt
        if (recheckLeft(at, System.currentTimeMillis()) == null) {
            context.getSystemService(AlarmManager::class.java).cancel(intent(context, RecheckReceiver::class.java))
            NotificationManagerCompat.from(context).cancel(Alerts.RECHECK_ID)
        } else set(context, at!! + RECHECK_MS, RecheckReceiver::class.java)
    }
}

class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Awake.hold(context)
        GlucoseService.start(context)
    }
}

class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GlucoseService.start(context)
        if (Store.settings.value.recheckAt != null) Alarms.recheck(context)
    }
}

class RecheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (recheckLeft(Store.settings.value.recheckAt, System.currentTimeMillis()) == null) return
        Alerts.post(context, Alerts.RECHECK_ID, Alerts.recheck(context))
    }
}

object Alerts {
    const val READING_ID = 1
    const val RECHECK_ID = 2
    private const val POD_ID = 3
    private const val SENSOR_ID = 4
    private const val NUDGE_ID = 10

    fun channels(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("reading", "Current reading", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        m.createNotificationChannel(NotificationChannel("nudge", "Low, high, no data, sensor and pod nudges", NotificationManager.IMPORTANCE_HIGH))
        m.createNotificationChannel(NotificationChannel("recheck", "Recheck reminder", NotificationManager.IMPORTANCE_HIGH))
    }

    fun post(context: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return // the main screen says notifications are off
        NotificationManagerCompat.from(context).notify(id, n)
    }

    /** A nudge only, the same ones the Stream Deck sends. Dexcom and the paired phone stay the real alarm. */
    fun nudge(context: Context) {
        val s = Store.snapshot.value
        val settings = Store.settings.value
        val now = System.currentTimeMillis()
        val c = s.current(now)
        val (fire, fired) = nudges(c, Store.fired, now)
        for (n in Store.fired - fired) NotificationManagerCompat.from(context).cancel(NUDGE_ID + n.ordinal)
        Store.fired = fired
        // A low already says it all, so the others don't pile on at the same moment. Very low speaks over low.
        val loudest = listOf(Nudge.VERY_LOW, Nudge.LOW).firstOrNull { it in fire }
        if (settings.nudges) for (n in fire) {
            if (loudest != null && n != loudest) continue
            val title = when (n) {
                Nudge.LOW -> "Low"
                Nudge.VERY_LOW -> "Very low"
                Nudge.VERY_HIGH -> "Very high"
                Nudge.LOW_SOON -> "Low in about ${c.soon} min"
                Nudge.DROPPING -> "Dropping fast"
                Nudge.NO_DATA -> "No readings for ${c.reading?.let { duration(now - it.t) }.orEmpty()}"
            }
            val text =
                if (n == Nudge.NO_DATA) c.reading?.let { "Last reading ${show(it.mgdl)} at ${dayClock(it.t)}" }.orEmpty()
                else "${c.value} ${units.label}, ${c.trend.arrow?.words ?: "no trend yet"}"
            post(context, NUDGE_ID + n.ordinal, message(context, "nudge", title, text, c.value, c.tier))
        }
        s.sensorStart?.let { sensor ->
            val stage = sensorStage(sensor, now)
            val (lastSensor, lastStage) = Store.sensorNudged
            if (stage == 0 || (lastSensor == sensor && lastStage >= stage)) return@let
            Store.sensorNudged = sensor to stage
            val left = sensor + SENSOR_MS - now
            if (settings.nudges) post(
                context, SENSOR_ID,
                if (stage == 1) message(context, "nudge", "Sensor change due", "In ${duration(left)}, at ${dayClock(sensor + SENSOR_MS)}", "CGM")
                else message(context, "nudge", "Sensor has ended", "${duration(left + SENSOR_GRACE_MS)} of grace left", "CGM")
            )
        }
        s.podFeed?.let { pod ->
            val stage = podStage(pod, now)
            val (lastPod, lastStage) = Store.podNudged
            if (stage == 0 || (lastPod == pod && lastStage >= stage)) return@let
            Store.podNudged = pod to stage
            val left = pod + POD_MS - now
            if (settings.nudges) post(
                context, POD_ID,
                if (stage == 1) message(context, "nudge", "Pod change due", "In ${duration(left)}, at ${dayClock(pod + POD_MS)}", "Pod")
                else message(context, "nudge", "Pod has ended", "${duration(left + POD_GRACE_MS)} of grace left", "Pod")
            )
        }
    }

    /** The state's colour for a notification: always the Light look's, because Dark's are made for a black screen. */
    private fun stateColor(t: Tier) = Store.settings.value.poster.tier(t)

    private fun message(context: Context, channel: String, title: String, text: String, icon: String, tier: Tier = Tier.WARN) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(IconCompat.createWithBitmap(valueIcon(icon)))
            .setColor(stateColor(tier))
            .setContentTitle(title).setContentText(text)
            .setContentIntent(open(context)).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()

    fun open(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun reading(context: Context): Notification {
        val c = Store.snapshot.value.current(System.currentTimeMillis())
        val b = NotificationCompat.Builder(context, "reading")
            .setSmallIcon(IconCompat.createWithBitmap(valueIcon(c.value)))
            .setContentIntent(open(context))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            // Filled with the state's colour. Android allows that for a foreground service's notification; some phones only tint the icon.
            .setColor(stateColor(c.tier)).setColorized(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (c.stale) {
            b.setContentTitle(c.label).setShowWhen(false)
            c.reading?.let { b.setContentText("Last reading ${show(it.mgdl)} at ${dayClock(it.t)}") }
        } else {
            b.setContentTitle("${c.value} ${c.trend.arrow?.glyph.orEmpty()}  ${c.label}")
                .setContentText(listOfNotNull(c.trend.delta?.let { "${signed(it)} ${units.label}" }, "at ${clock(c.reading!!.t)}").joinToString(", "))
                .setWhen(c.reading.t).setShowWhen(true).setUsesChronometer(true) // counts up, so its age is always true
        }
        return b.build()
    }

    fun recheck(context: Context): Notification {
        val c = Store.snapshot.value.current(System.currentTimeMillis())
        val text = if (c.stale) "15 minutes up. ${c.label}." else "15 minutes up. ${c.value} ${units.label}, ${c.trend.arrow?.words ?: "no trend yet"}."
        return message(context, "recheck", "Recheck now", text, "15", c.tier)
    }
}
