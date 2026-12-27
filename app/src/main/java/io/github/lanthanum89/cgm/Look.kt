package io.github.lanthanum89.cgm

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class CardId(val title: String) {
    GRAPH("Graph"), INSULIN("Insulin and carbs"), RANGE("Time in range"), SENSOR("Sensor"), POD("Pod"),
    CHANGE("Delta"), STATS("Statistics"), DETAILS("Details")
}

data class CardSlot(val id: CardId, val on: Boolean, val open: Boolean = id != CardId.STATS && id != CardId.DETAILS)

/** The list with one item taken out and put back somewhere else. A place off the end means the end. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to.coerceIn(indices), removeAt(from)) }

/** Drawn with the files in res/font where Faces has one, because some phones swap their own font in for the standard names. */
enum class Font(val title: String, val family: String) {
    CONDENSED("Condensed", "sans-serif-condensed"), PHONE("Phone's own", "sans-serif"), LIGHT("Light", "sans-serif-light"),
    SERIF("Serif", "serif"), MONO("Mono", "monospace"), TYPEWRITER("Typewriter", "serif-monospace"), HANDWRITTEN("Handwritten", "casual"),
    EASY("Easy to read", "sans-serif"), ROUNDED("Rounded", "sans-serif"), GEOMETRIC("Geometric", "sans-serif"),
    TECHNICAL("Technical", "sans-serif"), DIGITAL("Digital", "sans-serif"),
}

enum class Mode(val title: String) {
    // Shown as Light and Dark. The names here stay as they were, because saved settings and copied looks use them.
    AUTO("Light by day, Dark from sunset to sunrise"), POSTER("Always Light"), NIGHT("Always Dark")
}

enum class Swatch(val key: String, val title: String) {
    BG("bg", "Background"), TEXT("text", "Text"), MUTED("muted", "Quiet text"), TRACK("track", "Lines"),
    OK("ok", "In range"), WARN("warn", "Out of range"), LOW("low", "Very low and very high"),
    G_OK("gok", "Graph, in range"), G_HIGH("ghigh", "Graph, out of range"), G_LOW("glow", "Graph, very low and very high"), G_BAND("gband", "Graph, target band"),
}

/** Everything about a look that can be changed. The JSON matches what the mockup page copies. */
data class Look(
    val poster: Boolean,
    val colors: Map<Swatch, Int>,
    val size: Int,
    val hours: Int,
    val dots: Boolean,
    val font: Font,
    val cards: List<CardSlot>,
) {
    fun color(s: Swatch) = colors.getValue(s)
    fun tier(t: Tier) = color(when (t) { Tier.OK -> Swatch.OK; Tier.WARN -> Swatch.WARN; Tier.URGENT -> Swatch.LOW })

    /** A reading's colour on the graph. It matches the big number: amber out of range, and red under 3.0 or from 13.9 up. */
    fun graph(mgdl: Double, band: Band) = color(
        when {
            mgdl < VERY_LOW_MGDL || mgdl >= VERY_HIGH_MGDL -> Swatch.G_LOW
            mgdl < band.low || mgdl > band.high -> Swatch.G_HIGH
            else -> Swatch.G_OK
        }
    )

    /**
     * The colour behind the reading. Light fills it with the state's colour. Dark only tints its background with it,
     * so the state shows at a glance but the screen stays dim at night. Dark's own in-range colour is the pale text
     * colour, which would tint grey, so in range borrows the graph's in-range colour.
     */
    fun backdrop(t: Tier): Int =
        if (poster) tier(t) else mix(color(Swatch.BG), if (t == Tier.OK) color(Swatch.G_OK) else tier(t), DARK_TINT)

    /**
     * For the screen saver, which has no tint to show the state, so the number itself does it: green in range, and this
     * look's own amber and red. A colour that has been changed by hand is left alone.
     */
    fun saver() = copy(colors = colors.mapValues { (s, c) ->
        if (s in listOf(Swatch.OK, Swatch.G_OK, Swatch.G_BAND) && c == NIGHT.color(s)) POSTER.color(Swatch.OK) else c
    })

    fun toJson() = JSONObject().apply {
        put("look", if (poster) "poster" else "night")
        colors.forEach { (k, v) -> put(k.key, hex(v)) }
        put("size", size).put("hours", hours).put("graph", if (dots) "dots" else "line").put("font", font.name.lowercase())
        put("cards", JSONArray(cards.map { JSONObject().put("id", it.id.name.lowercase()).put("on", it.on).put("open", it.open) }))
    }

    /** Applies settings on top of this look. Anything missing or out of bounds keeps its current value. */
    fun with(o: JSONObject): Look {
        val picked = mutableListOf<CardSlot>()
        o.optJSONArray("cards")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                val id = CardId.entries.find { it.name.equals(c.optString("id"), true) } ?: continue
                if (picked.none { it.id == id }) {
                    val was = cards.first { it.id == id }
                    picked += CardSlot(id, c.optBoolean("on", true), c.optBoolean("open", was.open))
                }
            }
        }
        return copy(
            colors = colors.mapValues { (k, v) -> parseHex(o.optString(k.key)) ?: v },
            size = o.optInt("size", size).coerceIn(SIZES),
            hours = o.optInt("hours", hours).takeIf { it in HOURS } ?: hours,
            dots = when (o.optString("graph")) { "dots" -> true; "line" -> false; else -> dots },
            font = Font.entries.find { it.name.equals(o.optString("font"), true) } ?: font,
            cards = picked + cards.filter { c -> picked.none { it.id == c.id } },
        )
    }

    companion object {
        val HOURS = listOf(3, 6, 12, 24)
        val SIZES = 64..160
        private val ALL = CardId.entries.map { CardSlot(it, true) }
        private fun make(poster: Boolean, size: Int, hours: Int, font: Font, vararg hex: String) =
            Look(poster, Swatch.entries.zip(hex.map { parseHex(it)!! }).toMap(), size, hours, true, font, ALL)

        val POSTER = make(
            true, 150, 3, Font.CONDENSED, "#fffdf7", "#141414", "#5b5850", "#d8d4c8", "#8fd6a8", "#ffbf2e", "#d3173a",
            "#0b6e75", "#c65d00", "#d3173a", "#8fd6a8",
        )
        val NIGHT = make(
            false, 112, 6, Font.MONO, "#000000", "#d9d4c7", "#958f82", "#33312c", "#d9d4c7", "#f0a93b", "#ff6259",
            "#6fc7c1", "#f0a93b", "#ff6259", "#6fc7c1",
        )
    }
}

const val DARK_TINT = 0.16f // how much of the state's colour goes into the Dark look's background

/** A colour part of the way from a to b, channel by channel. */
fun mix(a: Int, b: Int, part: Float): Int {
    fun ch(shift: Int) = ((a shr shift and 0xFF) + ((b shr shift and 0xFF) - (a shr shift and 0xFF)) * part).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

fun parseSettings(text: String): JSONObject? = try { JSONObject(text) } catch (_: JSONException) { null }

fun hex(c: Int) = "#%06x".format(c and 0xFFFFFF)
fun parseHex(s: String): Int? =
    if (Regex("#?[0-9a-fA-F]{6}").matches(s.trim())) (0xFF000000 or s.trim().removePrefix("#").toLong(16)).toInt() else null

private fun luminance(c: Int): Double {
    fun ch(shift: Int): Double {
        val x = (c shr shift and 0xFF) / 255.0
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
}

fun contrast(a: Int, b: Int): Double {
    val x = luminance(a)
    val y = luminance(b)
    return (max(x, y) + 0.05) / (min(x, y) + 0.05)
}

/** Black or white, whichever reads better on this colour. */
fun inkOn(c: Int): Int {
    val dark = 0xFF111111.toInt()
    return if (contrast(c, dark) > contrast(c, -1)) dark else -1
}
