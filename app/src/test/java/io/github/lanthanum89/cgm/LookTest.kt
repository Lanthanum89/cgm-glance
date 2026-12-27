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

    @Test fun movesAnItemEitherWay() {
        val l = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), l.moved(0, 2))
        assertEquals(listOf("d", "a", "b", "c"), l.moved(3, 0))
        assertEquals(l, l.moved(1, 1))
        assertEquals(listOf("b", "c", "d", "a"), l.moved(0, 9))
        assertEquals(listOf("c", "a", "b", "d"), l.moved(2, -1))
    }

    @Test fun graphIsAmberOutOfRangeAndRedAtTheExtremes() {
        val l = Look.POSTER
        val band = Band(80.0, 180.0)
        for ((g, sw) in listOf(53.0 to Swatch.G_LOW, 54.0 to Swatch.G_HIGH, 79.0 to Swatch.G_HIGH, 80.0 to Swatch.G_OK, 180.0 to Swatch.G_OK, 181.0 to Swatch.G_HIGH, 249.0 to Swatch.G_HIGH, 250.0 to Swatch.G_LOW)) {
            assertEquals("$g", l.color(sw), l.graph(g, band))
        }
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

    @Test fun screenSaverNumberIsGreenAmberOrRed() {
        val l = Look.NIGHT.saver()
        assertEquals(parseHex("#8fd6a8"), l.tier(Tier.OK))
        assertEquals(Look.NIGHT.tier(Tier.WARN), l.tier(Tier.WARN))
        assertEquals(Look.NIGHT.tier(Tier.URGENT), l.tier(Tier.URGENT))
        for (t in Tier.entries) assertTrue(contrast(l.tier(t), l.color(Swatch.BG)) >= 4.5)
        val blue = parseHex("#88aaff")!!
        assertEquals(blue, Look.NIGHT.copy(colors = Look.NIGHT.colors + (Swatch.OK to blue)).saver().tier(Tier.OK))
    }

    @Test fun darkTintKeepsEverythingReadable() {
        val l = Look.NIGHT
        for (t in Tier.entries) {
            val behind = l.backdrop(t)
            assertTrue("$t is tinted", behind != l.color(Swatch.BG))
            assertTrue("$t stays dark", contrast(behind, l.color(Swatch.BG)) < 1.5)
            for (ink in listOf(l.tier(t), l.color(Swatch.TEXT), l.color(Swatch.MUTED))) assertTrue("$t ink", contrast(ink, behind) >= 4.5)
        }
        assertEquals(Look.POSTER.tier(Tier.URGENT), Look.POSTER.backdrop(Tier.URGENT)) // Light fills it outright
        assertEquals(0xFF7F4020.toInt(), mix(0xFF000000.toInt(), 0xFFFF8040.toInt(), 0.5f))
    }
}
