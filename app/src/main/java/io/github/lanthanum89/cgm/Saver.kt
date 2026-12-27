package io.github.lanthanum89.cgm

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.service.dreams.DreamService
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.random.Random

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

private const val REST_MS = 90_000L // between glides, unless a reading comes in first
private const val GLIDE_MS = 8_000L

/**
 * A dark screen with the reading on it, which glides slowly to a new place every so often and when a reading comes in,
 * so nothing burns in. With animations turned off on the phone, it moves there in one go.
 */
class SaverView(context: Context) : FrameLayout(context) {
    private val block = SaverBlock(context)
    private var spot = Spot(Random.nextFloat(), Random.nextFloat())
    private var glide: ValueAnimator? = null
    private var scope: CoroutineScope? = null

    init {
        addView(block)
        refresh()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val s = MainScope().also { scope = it }
        s.launch { combine(Store.snapshot, Store.settings) { _, _ -> }.collect { refresh() } }
        s.launch { while (true) { delay(5_000); refresh() } } // keeps the clock and the reading's age right
        s.launch {
            Store.snapshot.map { it.readings.lastOrNull()?.t }.distinctUntilChanged().collectLatest {
                while (true) { glideOn(); delay(REST_MS) }
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        scope = null
        glide?.cancel()
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        setBackgroundColor(Store.settings.value.night.color(Swatch.BG))
        block.refresh()
        requestLayout() // the size setting, or whether there is a line for what is on board, may have changed
    }

    // Moved by its translation, so a glide never has to draw the graph again.
    private fun glideOn() {
        glide?.cancel()
        val from = spot
        val to = nextSpot(from, Random)
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIDE_MS
            addUpdateListener {
                val part = it.animatedValue as Float
                spot = Spot(from.across + (to.across - from.across) * part, from.down + (to.down - from.down) * part)
                place()
            }
            start()
        }
    }

    /** Never nearer than 5% to an edge. */
    private fun place() {
        block.translationX = width * 0.05f + (width * 0.9f - block.width) * spot.across
        block.translationY = height * 0.05f + (height * 0.9f - block.height) * spot.down
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        // Everything is measured in u, so the block fills much of any screen, either way up, and leaves room to move.
        val part = Store.settings.value.saverSize / 100f
        val w = (right - left) * part
        val h = (bottom - top) * part
        val tall = block.tall
        val u = min(w / 320, h / tall)
        block.u = u
        block.layout(0, 0, min(w, 480 * u).toInt(), (tall * u).toInt())
        place()
    }
}

private fun saverState(now: Long): Current {
    val c = Store.snapshot.value.current(now)
    return if (Store.settings.value.link == null) c.copy(label = "Open the app to set it up") else c
}

/**
 * The reading, graph and time. Always the Dark look, whatever the app itself is showing, and without its tint:
 * a screen saver is up for hours, and a dark background keeps the light and the wear down.
 */
@SuppressLint("ViewConstructor") // only ever made here, not from a layout file
private class SaverBlock(context: Context) : View(context) {
    var u = 1f
    private var onBoard: String? = null
    val tall get() = if (onBoard == null) 350 else 376 // in u

    fun refresh() {
        val now = System.currentTimeMillis()
        val c = saverState(now)
        onBoard = Store.snapshot.value.onBoard(now)?.line
        contentDescription = "${clock(now)}. " + if (c.stale) "${c.label}. ${subLine(c, now)}"
        else "${c.value} ${units.spoken}, ${c.trend.arrow?.words ?: "no trend yet"}. ${c.label}. ${subLine(c, now)}"
        onBoard?.let { contentDescription = "$contentDescription. $it" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val wide = width.toFloat()
        val look = Store.settings.value.night
        val s = Store.snapshot.value
        val c = saverState(now)
        val ink = look.tier(c.tier)
        val main = if (c.tier == Tier.OK) look.color(Swatch.TEXT) else ink
        val muted = look.color(Swatch.MUTED)
        fun paint(size: Float, color: Int, heavy: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = Faces.of(look.font, heavy)
            textSize = size * u
        }
        fun Paint.fit(text: String, room: Float) = apply { measureText(text).let { if (it > room) textSize *= room / it } }

        canvas.drawText(clock(now), 0f, 24 * u, paint(28f, muted))

        canvas.withTranslation(0f, 48 * u) { drawIcon(this, 22 * u, c.tier == Tier.OK, ink) }
        canvas.drawText(c.label, 30 * u, 66 * u, paint(20f, ink, true).fit(c.label, wide - 30 * u))

        val arrow = c.trend.arrow.takeIf { !c.stale }
        val value = paint(130f, main).fit(c.value, wide - if (arrow == null) 0f else 72 * u)
        canvas.drawText(c.value, 0f, 132 * u - (value.ascent() + value.descent()) / 2, value)
        if (arrow != null) canvas.withTranslation(wide - 60 * u, 102 * u) { drawArrow(this, 60 * u, arrow, ink) }

        val sub = subLine(c, now)
        canvas.drawText(sub, 0f, 208 * u, paint(17f, muted).fit(sub, wide))
        onBoard?.let { canvas.drawText(it, 0f, 234 * u, paint(17f, muted).fit(it, wide)) }
        canvas.withTranslation(0f, (tall - 126) * u) { drawGraph(this, wide, 126 * u, u, look, s.readings, s.band, now, GraphView(look.hours * HOUR)) }
    }
}
