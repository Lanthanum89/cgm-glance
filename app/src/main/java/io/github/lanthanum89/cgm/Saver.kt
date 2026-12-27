package io.github.lanthanum89.cgm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.service.dreams.DreamService
import android.view.View
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.min

/** The phone's screen saver. A touch ends it, which is what Android does unless told otherwise. */
class SaverService : DreamService() {
    private var scope: CoroutineScope? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = !sunIsDown(System.currentTimeMillis())
        setContentView(SaverView(this))
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        // The same safety net as the widget: if the fetch alarm was lost, this books it again.
        if (Store.settings.value.link != null) Alarms.tick(this, System.currentTimeMillis())
        scope = MainScope().also {
            it.launch {
                while (true) {
                    delay(MIN)
                    isScreenBright = !sunIsDown(System.currentTimeMillis())
                }
            }
        }
    }

    override fun onDreamingStopped() {
        scope?.cancel()
        scope = null
        super.onDreamingStopped()
    }
}

/** Redraws when a reading comes in, and every 5 seconds so the clock and the reading's age stay right. */
class SaverView(context: Context) : View(context) {
    private var scope: CoroutineScope? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val s = MainScope().also { scope = it }
        s.launch { combine(Store.snapshot, Store.settings) { _, _ -> }.collect { refresh() } }
        s.launch { while (true) { delay(5_000); refresh() } }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        scope = null
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        val c = saverState(now)
        contentDescription = "${clock(now)}. " + if (c.stale) "${c.label}. ${subLine(c, now)}"
        else "${c.value} ${units.spoken}, ${c.trend.arrow?.words ?: "no trend yet"}. ${c.label}. ${subLine(c, now)}"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawSaver(canvas, width.toFloat(), height.toFloat(), System.currentTimeMillis())
    }
}

private fun saverState(now: Long): Current {
    val c = Store.snapshot.value.current(now)
    return if (Store.settings.value.link == null) c.copy(label = "Open the app to set it up") else c
}

/**
 * Always the Dark look, whatever the app itself is showing, and without its tint: a screen saver is up for hours,
 * and a dark background keeps the light and the wear down. The whole block drifts, so nothing burns in.
 */
private fun drawSaver(canvas: Canvas, w: Float, h: Float, now: Long) {
    val look = Store.settings.value.night
    val s = Store.snapshot.value
    val c = saverState(now)
    canvas.drawColor(look.color(Swatch.BG))

    // Everything is measured in u, so the block fills most of any screen, either way up.
    val u = min(w * 0.84f / 320, h * 0.84f / 350)
    val wide = min(w * 0.84f, 480 * u)
    val ink = look.tier(c.tier)
    val main = if (c.tier == Tier.OK) look.color(Swatch.TEXT) else ink
    val muted = look.color(Swatch.MUTED)
    fun paint(size: Float, color: Int, heavy: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        typeface = Faces.of(look.font, heavy)
        textSize = size * u
    }
    fun Paint.fit(text: String, room: Float) = apply { measureText(text).let { if (it > room) textSize *= room / it } }

    val (across, down) = drift(now)
    // Never nearer than this to an edge, however far it has drifted.
    val edge = 0.05f
    canvas.withTranslation(w * edge + (w * (1 - 2 * edge) - wide) * across, h * edge + (h * (1 - 2 * edge) - 350 * u) * down) {
        drawText(clock(now), 0f, 24 * u, paint(28f, muted))

        withTranslation(0f, 48 * u) { drawIcon(this, 22 * u, c.tier == Tier.OK, ink) }
        drawText(c.label, 30 * u, 66 * u, paint(20f, ink, true).fit(c.label, wide - 30 * u))

        val arrow = c.trend.arrow.takeIf { !c.stale }
        val value = paint(130f, main).fit(c.value, wide - if (arrow == null) 0f else 72 * u)
        drawText(c.value, 0f, 132 * u - (value.ascent() + value.descent()) / 2, value)
        if (arrow != null) withTranslation(wide - 60 * u, 102 * u) { drawArrow(this, 60 * u, arrow, ink) }

        val sub = subLine(c, now)
        drawText(sub, 0f, 208 * u, paint(17f, muted).fit(sub, wide))
        withTranslation(0f, 224 * u) { drawGraph(this, wide, 126 * u, u, look, s.readings, s.band, now, GraphView(look.hours * HOUR)) }
    }
}
