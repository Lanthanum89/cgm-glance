package io.github.lanthanum89.cgm

import android.app.NotificationManager
import android.graphics.Bitmap
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.sin

/** Opens the real app on made-up readings and saves pictures of it. */
@RunWith(AndroidJUnit4::class)
class ShotsTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val dir = File(context.filesDir, "shots").apply { mkdirs() }

    private fun shot(name: String) {
        Thread.sleep(1500)
        inst.waitForIdleSync()
        File(dir, "$name.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun demo(end: Double, perReading: Double, age: Long = 2 * MIN): Snapshot {
        val now = System.currentTimeMillis()
        val list = List(288) { i ->
            val back = 287 - i
            val wave = 130 + 38 * sin(i / 20.0) + 12 * sin(i / 7.0)
            val tail = end - perReading * back
            val w = ((24 - back) / 14.0).coerceIn(0.0, 1.0)
            Reading(now - age - back * 5 * MIN, wave * (1 - w) + tail * w)
        }
        return Snapshot(list, Band(79.0, 180.0), now - 4 * DAY, now - 65 * HOUR, now, now, now)
    }

    @Test fun shots() {
        // Points at nothing (.invalid never resolves), so the made-up readings stay and the error shows.
        Store.change { it.copy(link = null) }
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            shot("01-first-run")
            Store.change { it.copy(link = "https://example.invalid", mode = Mode.POSTER) }
            val states = mapOf("in-range" to demo(126.0, 0.0), "low-soon" to demo(88.0, -8.0), "low" to demo(61.0, -1.0), "very-high" to demo(263.0, 6.0), "no-data" to demo(126.0, 0.0, 22 * MIN))
            for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
                Store.change { it.copy(mode = mode) }
                for ((name, s) in states) {
                    Store.show(s)
                    shot("02-${mode.name.lowercase()}-$name")
                }
            }
            // The service really runs: a failed fetch must reach the screen and the notification must be up.
            Store.show(states.getValue("in-range"))
            a.onActivity { GlucoseService.start(it) }
            shot("03-fetch-failed")
            assertTrue("fetch error not shown", Store.snapshot.value.error != null)
            val up = context.getSystemService(NotificationManager::class.java).activeNotifications.map { it.id }
            assertTrue("no reading notification", Alerts.READING_ID in up)
            inst.uiAutomation.executeShellCommand("cmd statusbar expand-notifications").close()
            shot("04-notification")
            inst.uiAutomation.executeShellCommand("cmd statusbar collapse").close()

            a.onActivity { act ->
                val d = act.resources.displayMetrics.density
                val col = android.widget.LinearLayout(act).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(40, 200, 40, 0); setBackgroundColor(0xFF5D7A86.toInt()) }
                for ((w, h, name) in listOf(Triple(340, 120, "in-range"), Triple(340, 120, "low"), Triple(340, 120, "no-data"), Triple(150, 70, "low-soon"))) {
                    for (look in listOf(Look.POSTER, Look.NIGHT)) {
                        Store.show(states.getValue(name))
                        val box = FrameLayout(act)
                        box.addView(widget(act, look, w, h).apply(act, box))
                        col.addView(box, android.widget.LinearLayout.LayoutParams((w * d).toInt(), ((if (h > 90) 92 else h) * d).toInt()).apply { bottomMargin = 16 })
                    }
                }
                act.setContentView(col)
            }
            shot("05-widgets")
        }
        // The settings screen, on its own launch
        Store.change { it.copy(mode = Mode.POSTER, recheckAt = System.currentTimeMillis()) }
        Store.show(demo(61.0, 0.0))
        ActivityScenario.launch(MainActivity::class.java).use {
            shot("06-recheck")
            val root = inst.uiAutomation.rootInActiveWindow
            val b = root.findAccessibilityNodeInfosByText("Settings").first()
            var n = b
            while (!n.isClickable) n = n.parent
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            shot("07-settings")
            inst.uiAutomation.executeShellCommand("input swipe 500 1800 500 300 300").close()
            shot("08-settings-more")
            inst.uiAutomation.executeShellCommand("input swipe 500 1800 500 300 300").close()
            shot("09-settings-end")
        }
    }
}
