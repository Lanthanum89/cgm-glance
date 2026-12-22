package io.github.lanthanum89.cgm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test fun survivesSaving() {
        val l = Look.NIGHT.copy(size = 90, hours = 12, dots = false, font = Font.SERIF, cards = Look.NIGHT.cards.reversed().map { it.copy(on = false, open = !it.open) })
        assertEquals(l, Look.NIGHT.with(parseSettings(l.toJson().toString())!!))
    }

    @Test fun badSettingsKeepWhatWasThere() {
        val o = parseSettings("""{"bg":"red","size":9999,"hours":"6","graph":"pie","cards":[{"id":"pod","on":false},{"id":"nope"}]}""")!!
        val l = Look.POSTER.with(o)
        assertEquals(Look.POSTER.colors, l.colors)
        assertEquals(160, l.size)
        assertEquals(6, l.hours)
        assertTrue(l.dots)
        assertEquals(CardSlot(CardId.POD, false), l.cards.first())
        assertEquals(CardId.entries.toSet(), l.cards.map { it.id }.toSet())
        assertNull(parseSettings("hello"))
    }

    @Test fun builtInLooksAreReadable() {
        for (l in listOf(Look.POSTER, Look.NIGHT)) {
            val bg = l.color(Swatch.BG)
            assertTrue(contrast(l.color(Swatch.TEXT), bg) >= 4.5)
            assertTrue(contrast(l.color(Swatch.MUTED), bg) >= 4.5)
            for (g in listOf(Swatch.G_OK, Swatch.G_HIGH, Swatch.G_LOW)) assertTrue(contrast(l.color(g), bg) >= 3)
            for (t in Tier.entries) assertTrue(contrast(l.tier(t), if (l.poster) inkOn(l.tier(t)) else bg) >= 4.5)
        }
    }
}
