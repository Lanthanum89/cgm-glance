package io.github.lanthanum89.cgm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import kotlin.math.ceil
import kotlin.math.max

// Drawing shared by the app screen, the widget and the status bar icon.

/** Every font, regular and bold. Loaded once when the app starts. */
object Faces {
    private val files = mapOf(
        Font.CONDENSED to (R.font.condensed to R.font.condensed_bold), Font.LIGHT to (R.font.light to R.font.light_bold),
        Font.SERIF to (R.font.serif to R.font.serif_bold), Font.MONO to (R.font.mono to R.font.mono_bold),
    )
    private var all: Map<Font, Pair<Typeface, Typeface>> = emptyMap()

    fun load(context: Context) {
        all = Font.entries.associateWith { f ->
            files[f]?.let { (regular, bold) -> context.resources.getFont(regular) to context.resources.getFont(bold) }
                ?: (Typeface.create(f.family, Typeface.NORMAL) to Typeface.create(f.family, Typeface.BOLD))
        }
    }

    fun of(font: Font, heavy: Boolean = false): Typeface = all.getValue(font).let { if (heavy) it.second else it.first }
}

private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeJoin = Paint.Join.ROUND
}

fun drawArrow(c: Canvas, size: Float, arrow: Arrow, color: Int) {
    val u = size / 24f
    val p = stroke(color, 2.6f * u)
    c.withRotation(arrow.degrees.toFloat(), size / 2, size / 2) {
        for (dy in if (arrow.double) listOf(-6f, 6f) else listOf(0f)) {
            val h = if (arrow.double) 5f else 8f
            drawPath(Path().apply {
                moveTo(2 * u, (12 + dy) * u); lineTo(21 * u, (12 + dy) * u)
                moveTo((21 - h) * u, (12 + dy - h) * u); lineTo(21 * u, (12 + dy) * u); lineTo((21 - h) * u, (12 + dy + h) * u)
            }, p)
        }
    }
}

/** A tick when all is well, a warning triangle otherwise. */
fun drawIcon(c: Canvas, size: Float, ok: Boolean, color: Int) {
    val u = size / 24f
    val path = Path()
    if (ok) {
        path.moveTo(4 * u, 13 * u); path.lineTo(9 * u, 18 * u); path.lineTo(20 * u, 6 * u)
    } else {
        path.moveTo(12 * u, 3 * u); path.lineTo(22 * u, 21 * u); path.lineTo(2 * u, 21 * u); path.close()
        path.moveTo(12 * u, 9 * u); path.lineTo(12 * u, 14.5f * u)
        path.moveTo(12 * u, 16.5f * u); path.lineTo(12 * u, 18.5f * u)
    }
    c.drawPath(path, stroke(color, (if (ok) 3f else 2.2f) * u))
}

/**
 * Band shaded, 3.9 dashed, and gaps left as gaps. dp is pixels per dp. ink draws it all in one colour.
 * labels are the figures down the side and along the bottom. panel is a colour to lay behind it all,
 * for where the graph's colours would not show against what is already there.
 */
fun drawGraph(
    c: Canvas, w: Float, h: Float, dp: Float, look: Look, list: List<Reading>, band: Band, now: Long, hours: Int,
    ink: Int? = null, labels: Boolean = ink == null, panel: Int? = null,
) {
    val from = now - hours * HOUR
    val xs = list.filter { it.t in from..now }
    if (panel != null) c.drawRect(0f, 0f, w, h, Paint().apply { color = panel })
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = look.color(Swatch.MUTED)
        textSize = 12 * dp
        typeface = Faces.of(look.font, true)
    }
    val left = if (labels) text.measureText(mmol(band.high)) + 6 * dp else if (panel != null) 6 * dp else 0f
    val bottom = if (labels) h - 18 * dp else h
    val right = w - 6 * dp
    val lo = 36.0
    val hi = max(216.0, (xs.maxOfOrNull { it.mgdl } ?: 0.0) + 18)
    fun x(t: Long) = left + (t - from).toFloat() / (now - from) * (right - left)
    fun y(g: Double) = (6 * dp + (hi - max(g, lo)) / (hi - lo) * (bottom - 12 * dp)).toFloat()
    val low = ink ?: look.color(Swatch.G_LOW)

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.color = ink ?: look.color(Swatch.G_BAND)
    fill.alpha = 38
    c.drawRect(left, y(band.high), right, y(band.low), fill)
    c.drawLine(left, y(HYPO_MGDL), right, y(HYPO_MGDL), stroke(low, dp).apply { pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f) })

    if (labels) {
        c.drawText(mmol(band.high), 0f, y(band.high) + 4 * dp, text)
        c.drawText(mmol(HYPO_MGDL), 0f, y(HYPO_MGDL) + 4 * dp, text)
        c.drawText("${hours}h ago", left, h - 3 * dp, text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText("now", right, h - 3 * dp, text)
    }

    val main = ink ?: look.color(Swatch.TEXT)
    val line = ink ?: look.color(Swatch.G_OK)
    val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    if (look.dots) {
        val r = dp * when { hours > 12 -> 1.2f; hours > 3 -> 1.9f; else -> 2.8f }
        for (e in xs) {
            dot.color = ink ?: look.color(if (e.mgdl < band.low) Swatch.G_LOW else if (e.mgdl > band.high) Swatch.G_HIGH else Swatch.G_OK)
            c.drawCircle(x(e.t), y(e.mgdl), r, dot)
        }
    } else {
        val path = Path()
        xs.forEachIndexed { i, e ->
            if (i > 0 && e.t - xs[i - 1].t <= 12 * MIN) path.lineTo(x(e.t), y(e.mgdl)) else path.moveTo(x(e.t), y(e.mgdl))
        }
        c.drawPath(path, stroke(line, 2.2f * dp))
    }
    xs.lastOrNull()?.let { dot.color = main; c.drawCircle(x(it.t), y(it.mgdl), 4.5f * dp, dot) }
}

fun bitmap(w: Int, h: Int, draw: (Canvas) -> Unit): Bitmap = createBitmap(w, h).also { draw(Canvas(it)) }

/** Words as a picture, because the widget runs in the launcher, which can't be handed a font file. */
fun textBitmap(context: Context, text: String, px: Float, face: Typeface, color: Int): Bitmap {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; typeface = face; textSize = px }
    val box = Rect().also { p.getTextBounds("Ig0", 0, 3, it) } // the same height whatever the text says
    val pad = ceil(px * 0.08f).toInt()
    return bitmap(ceil(p.measureText(text)).toInt().coerceAtLeast(1), box.height() + 2 * pad) { it.drawText(text, 0f, (pad - box.top).toFloat(), p) }
        .apply { density = context.resources.displayMetrics.densityDpi }
}

/** The reading itself, as a status bar icon. Android only uses its shape, not its colour. */
fun valueIcon(value: String): Bitmap = bitmap(96, 96) { c ->
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; typeface = Faces.of(Font.CONDENSED, true); textAlign = Paint.Align.CENTER; textSize = 80f }
    val w = p.measureText(value)
    if (w > 94) p.textSize = 80f * 94 / w
    c.drawText(value, 48f, 48 - (p.ascent() + p.descent()) / 2, p)
}
