package io.github.lanthanum89.cgm

import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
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

    private fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }

    private fun shot(name: String) {
        Thread.sleep(1500)
        inst.waitForIdleSync()
        clearHang()
        File(dir, "$name.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Finds the top drag handle on screen by its three lines, because how far a swipe scrolls varies. */
    private fun firstHandle(): Int {
        val pic = inst.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val bg = Look.POSTER.color(Swatch.BG)
        val gap = 6 * context.resources.displayMetrics.density
        fun ink(y: Float) = contrast(pic.getPixel(965, y.toInt()), bg) > 4
        val top = (200 until pic.height - 200).firstOrNull { y ->
            (0..2).all { ink(y + it * gap) } && !ink(y - gap / 2) && (0..2).all { !ink(y + (it + 0.5f) * gap) } && !ink(y + 3 * gap)
        }
        return checkNotNull(top) { "no drag handle on screen" } + gap.toInt()
    }

    /** Something on screen, by the start of what a screen reader would say for it. */
    private fun find(what: (String) -> Boolean): AccessibilityNodeInfo? {
        fun look(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null || !n.refresh()) return null // fresh, because what is remembered trails the screen after things move
            if (listOfNotNull(n.contentDescription, n.text).any { what(it.toString()) }) return n
            return (0 until n.childCount).firstNotNullOfOrNull { look(n.getChild(it)) }
        }
        return look(inst.uiAutomation.rootInActiveWindow)
    }

    /** Taps the first thing whose words start like this, scrolling down and then up to find it. */
    private fun tap(words: String) {
        val screen = inst.uiAutomation.takeScreenshot().height
        for (k in 0..11) {
            val at = Rect()
            if (find { it.startsWith(words) }?.getBoundsInScreen(at) != null && at.height() > 20 && at.top > 150 && at.bottom < screen - 80) {
                shell("input tap ${at.centerX()} ${at.centerY()}")
                Thread.sleep(800)
                return
            }
            shell(if (k < 6) "input swipe 500 1700 500 900 600" else "input swipe 500 900 500 1700 600")
            Thread.sleep(800)
        }
        throw AssertionError("no $words on screen")
    }

    /** Opens or folds a group of settings, and checks that it's the one that changed. */
    private fun fold(name: String, open: Boolean) {
        tap(name)
        val by = SystemClock.uptimeMillis() + 5000
        fun state(): String? {
            var n = find { it.startsWith(name) }
            while (n != null && n.stateDescription == null) n = n.parent
            return n?.stateDescription?.toString()
        }
        val want = if (open) "Open" else "Folded"
        while (state() != want && SystemClock.uptimeMillis() < by) Thread.sleep(250)
        assertEquals(name, want, state())
    }

    /** The emulator's own launcher can hang, and the message about it covers the app and blocks every touch. */
    private fun clearHang() {
        val message = find { it.endsWith("isn't responding") } ?: return
        check("${message.text}".contains("Launcher")) { "${message.text}" }
        val at = Rect().also { checkNotNull(find { it == "Close app" }).getBoundsInScreen(it) }
        shell("input tap ${at.centerX()} ${at.centerY()}")
        Thread.sleep(1500)
    }

    private fun graph() = checkNotNull(find { it.startsWith("Graph of") || it.startsWith("Graph from") }) { "no graph on screen" }

    /** Opens the app on these readings, without the notices that opening it brings up. */
    private fun clean(s: Snapshot, then: () -> Unit) {
        Store.show(s)
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(7000) // long enough for the failed fetch to come back and any nudge to slide away
            Store.show(s)
            Thread.sleep(1000)
            clearHang()
            then()
        }
    }

    /** Two fingers side by side, from this far either side of the middle to that far. */
    private fun pinch(y: Float, from: Float, to: Float) {
        val began = SystemClock.uptimeMillis()
        val ids = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, fingers: Int, apart: Float) {
            val at = Array(2) { i -> MotionEvent.PointerCoords().apply { x = 560 + if (i == 0) -apart else apart; this.y = y; pressure = 1f; size = 1f } }
            val e = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, fingers, ids, at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            check(inst.uiAutomation.injectInputEvent(e, true)) { "touch refused" }
            e.recycle()
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, from)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, from)
        for (i in 1..20) { send(MotionEvent.ACTION_MOVE, 2, from + (to - from) * i / 20); Thread.sleep(16) }
        send(MotionEvent.ACTION_POINTER_UP or second, 2, to)
        send(MotionEvent.ACTION_UP, 1, to)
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
        return Snapshot(list, Band(79.0, 180.0), listOf(now - 4 * DAY), now - 65 * HOUR, Insulin(1.25, null, now), now, now, now, now)
            .copy(doses = LastDoses(Dose(1.75, now - 3 * HOUR), Dose(44.0, now - 3 * HOUR)))
    }

    /** The left and top of what is lit on a black screen, from the picture itself: where the screen saver really was. */
    private fun corner(shot: Bitmap): Pair<Int, Int> {
        val pic = shot.copy(Bitmap.Config.ARGB_8888, false)
        val row = IntArray(pic.width)
        var left = pic.width
        var top = -1
        for (y in 0 until pic.height) {
            pic.getPixels(row, 0, pic.width, 0, y, pic.width, 1)
            val x = row.indexOfFirst { it shr 8 and 0xFF > 90 }
            if (x < 0) continue
            if (top < 0) top = y
            if (x < left) left = x
        }
        return left to top
    }

    /** Needs animations on before the app starts, which shots.sh sees to. Started the way it is on a real phone, by leaving it alone on charge until the screen times out, and more than once. */
    @Test fun saver() {
        Store.change { Settings(link = "https://example.invalid", nudges = false) }
        fun read(cmd: String) = String(shell(cmd)).trim()
        val changes = mapOf(
            "global stay_on_while_plugged_in" to "0", "secure screensaver_enabled" to "1", "secure screensaver_activate_on_sleep" to "1",
            "secure screensaver_components" to "${context.packageName}/${SaverService::class.java.name}", "system screen_off_timeout" to "5000",
        )
        val before = changes.mapValues { (k, _) -> read("settings get $k") }
        val unlocked = read("locksettings get-disabled")
        shell("locksettings set-disabled true") // so no lock screen covers the other test
        shell("dumpsys battery set ac 1")
        for ((k, v) in changes) shell("settings put $k $v")
        fun showing() = find { " ago" in it || "Last reading" in it } != null
        try {
            Store.show(demo(126.0, 0.0))
            // Twice, not more: Android takes two quick touches on a dimming screen to mean it is in use, and then holds it on for minutes.
            for (round in 1..2) {
                val by = SystemClock.uptimeMillis() + 40_000
                while (!showing() && SystemClock.uptimeMillis() < by) Thread.sleep(500)
                shot("13-saver-$round")
                assertTrue("screen saver not showing: ${String(shell("dumpsys dreams"))}\n${String(shell("dumpsys power"))}", showing())
                if (round == 1) {
                    // A new reading sets it gliding. Seen on the way, not just at both ends.
                    Thread.sleep(8000)
                    Store.show(demo(126.0, 0.0))
                    // All the pictures first and the measuring after, because measuring takes longer than the glide.
                    val began = SystemClock.uptimeMillis()
                    val pics = List(12) { Thread.sleep(400); SystemClock.uptimeMillis() - began to inst.uiAutomation.takeScreenshot() }
                    val places = pics.map { (at, pic) -> at to corner(pic) }
                    assertTrue("not gliding, at animation speed ${android.animation.ValueAnimator.getDurationScale()}: $places", places.map { it.second }.distinct().size >= 5)
                    shot("13-saver-glided")
                }
                shell("input tap 500 500") // a touch ends it
                Thread.sleep(2000)
                assertTrue("a touch didn't end the screen saver", !showing())
            }
        } finally {
            for ((k, v) in before) shell(if (v == "null") "settings delete $k" else "settings put $k $v")
            shell("dumpsys battery reset")
            shell("input keyevent KEYCODE_WAKEUP")
            if (unlocked == "false") shell("locksettings set-disabled false")
            Store.change { Settings() }
        }
        assertEquals("phone settings not put back", before, changes.mapValues { (k, _) -> read("settings get $k") })
    }

    /** The screen saver in each state and shape, drawn straight to a picture, because Android decides which way up it really shows. */
    @Test fun saverShapes() {
        Store.change { Settings(link = "https://example.invalid") }
        for ((name, s) in listOf("in-range" to demo(126.0, 0.0), "very-high" to demo(263.0, 6.0), "low-soon" to demo(88.0, -8.0), "no-data" to demo(126.0, 0.0, 22 * MIN))) {
            Store.show(s)
            for ((shape, w, h) in listOf(Triple("upright", 1080, 2400), Triple("sideways", 2400, 1080), Triple("tablet", 2560, 1600))) {
                val pic = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                inst.runOnMainSync { SaverView(context).apply { layout(0, 0, w, h) }.draw(android.graphics.Canvas(pic)) }
                File(dir, "14-saver-$name-$shape.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
        }
        // Every font
        Store.show(demo(88.0, -8.0))
        for (f in Font.entries) {
            Store.change { it.withFont(f) }
            val pic = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
            inst.runOnMainSync { SaverView(context).apply { layout(0, 0, 1080, 2400) }.draw(android.graphics.Canvas(pic)) }
            File(dir, "15-font-${f.name.lowercase()}.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        Store.change { it.withFont(Look.POSTER.font) }
        // Both ends of the size setting
        Store.show(demo(126.0, 0.0))
        for (size in listOf(SAVER_SIZES.first, SAVER_SIZES.last)) {
            Store.change { it.copy(saverSize = size) }
            val pic = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
            inst.runOnMainSync { SaverView(context).apply { layout(0, 0, 1080, 2400) }.draw(android.graphics.Canvas(pic)) }
            File(dir, "14-saver-size-$size.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        Store.change { Settings() }
    }

    @Test fun shots() {
        // Points at nothing (.invalid never resolves), so the made-up readings stay and the error shows.
        Store.change { it.copy(link = null) }
        shell("dumpsys deviceidle whitelist +${context.packageName}") // hides the battery message in the first pictures
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            shot("01-first-run")
            Store.change { it.copy(link = "https://example.invalid", mode = Mode.POSTER) }
            val states = mapOf("in-range" to demo(126.0, 0.0), "low-soon" to demo(88.0, -8.0), "low" to demo(61.0, -1.0), "very-high" to demo(263.0, 6.0), "no-data" to demo(126.0, 0.0, 22 * MIN))
            for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
                Store.change { it.copy(mode = mode) }
                for ((name, s) in states) {
                    Store.show(s)
                    Thread.sleep(1000)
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
            shell("cmd statusbar expand-notifications")
            shot("04-notification")
            shell("cmd statusbar collapse")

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
        shell("dumpsys deviceidle whitelist -${context.packageName}")
        // Every card open, in another font, then the settings screen
        for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
            fun Look.all(f: Font) = copy(font = f, cards = cards.map { it.copy(open = true) })
            Store.change { it.copy(mode = mode, recheckAt = System.currentTimeMillis(),poster = it.poster.all(Font.MONO), night = it.night.all(Font.MONO)) }
            Store.show(demo(61.0, 0.0))
            ActivityScenario.launch(MainActivity::class.java).use {
                val n = mode.name.lowercase()
                shot("06-$n-cards-1")
                for (k in 2..4) { shell("input swipe 500 1900 500 500 600"); shot("06-$n-cards-$k") }
            }
        }
        Store.change { it.copy(mode = Mode.POSTER, poster = Look.POSTER.copy(cards = Look.POSTER.cards.map { it.copy(open = false) }), night = Look.NIGHT) }
        ActivityScenario.launch(MainActivity::class.java).use {
            shot("07-folded")
            shell("input tap 960 190") // Settings, top right
            shot("08-settings-1")
            // Each group opened, pictured and folded again, except the one with the cards, whose first handle is dragged down two rows
            for ((k, name) in listOf("Which look", "Font", "Units", "Nudges", "Screen saver", "Share link", "Size and graph", "Colours", "Copy, paste").withIndex()) {
                fold(name, true)
                shot("08-settings-open-${k + 1}")
                fold(name, false)
            }
            fold("What shows", true)
            shell("input swipe 500 1700 500 1100 600")
            shot("08-settings-cards")
            val y = firstHandle()
            val row = 48 * context.resources.displayMetrics.density
            val before = Store.settings.value.poster.cards.map { it.id }
            shell("input swipe 965 $y 965 ${(y + 2 * row).toInt()} 1500")
            shot("09-reordered")
            assertEquals(before.moved(0, 2), Store.settings.value.poster.cards.map { it.id })
        }
        // The whole day's dots, the smallest there are
        for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
            Store.change { it.copy(mode = mode, poster = Look.POSTER.copy(hours = 24), night = Look.NIGHT.copy(hours = 24)) }
            clean(demo(126.0, 0.0)) { shot("16-day-${mode.name.lowercase()}") }
        }
        Store.change { it.copy(mode = Mode.POSTER, poster = Look.POSTER, night = Look.NIGHT) }
        // The button that opens Android's own screen saver page
        ActivityScenario.launch(MainActivity::class.java).use {
            shell("input tap 960 190")
            Thread.sleep(1500)
            fold("Screen saver", true)
            tap("Screen saver settings")
            shot("08-settings-saver-page")
            assertEquals("com.android.settings", inst.uiAutomation.rootInActiveWindow?.packageName?.toString())
            shell("input keyevent KEYCODE_BACK")
            Thread.sleep(1000)
        }
        // The same screen in mg/dL, every card open
        Store.change { it.copy(units = Units.MGDL, mode = Mode.POSTER, poster = Look.POSTER.copy(cards = Look.POSTER.cards.map { c -> c.copy(open = true) })) }
        Store.show(demo(126.0, 0.0))
        ActivityScenario.launch(MainActivity::class.java).use {
            shot("10-mgdl-1")
            for (k in 2..5) { shell("input swipe 500 1900 500 500 600"); shot("10-mgdl-$k") }
        }
        shell("dumpsys deviceidle whitelist +${context.packageName}")
        Store.change { it.copy(units = Units.MMOL, recheckAt = null, nudges = false) }
        // Time in range on its own, with enough of today under 3.9 to miss the target
        fun Look.rangeOnly() = copy(cards = cards.map { c -> c.copy(on = c.id == CardId.RANGE, open = true) })
        for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
            Store.change { it.copy(mode = mode, poster = Look.POSTER.rangeOnly(), night = Look.NIGHT.rangeOnly()) }
            clean(demo(61.0, 0.0)) { shot("11-range-${mode.name.lowercase()}") }
        }
        // The graph in both styles, on readings that go very high and very low: tapped, zoomed in, then dragged back
        val now = System.currentTimeMillis()
        val swings = demo(126.0, 0.0).let { s -> s.copy(readings = List(288) { Reading(now - 2 * MIN - (287 - it) * 5 * MIN, 160 + 118 * sin(it / 9.0)) }) }
        for (dots in listOf(true, false)) for (mode in listOf(Mode.POSTER, Mode.NIGHT)) {
            val n = "12-graph-${mode.name.lowercase()}-${if (dots) "dots" else "line"}"
            Store.change { it.copy(mode = mode, poster = Look.POSTER.copy(dots = dots, hours = 12), night = Look.NIGHT.copy(dots = dots, hours = 12)) }
            clean(swings) {
                val y = Rect().also { graph().getBoundsInScreen(it) }.centerY()
                shell("input tap 600 $y")
                shot("$n-1-tapped")
                assertTrue("tap picked nothing", find { "mmol/L at" in it } != null)
                pinch(y.toFloat(), 80f, 320f)
                shot("$n-2-zoomed")
                val zoomed = graph().contentDescription.toString()
                assertTrue("pinch did nothing: $zoomed", zoomed.startsWith("Graph from"))
                shell("input swipe 400 $y 800 $y 500")
                shot("$n-3-dragged")
                // What a screen reader is told can trail the screen, so it gets a few seconds to catch up.
                val by = SystemClock.uptimeMillis() + 5000
                fun words() = graph().also { it.refresh() }.contentDescription.toString()
                while (words() == zoomed && SystemClock.uptimeMillis() < by) Thread.sleep(250)
                assertTrue("drag did nothing", words() != zoomed)
            }
        }
        shell("dumpsys deviceidle whitelist -${context.packageName}")
    }
}
