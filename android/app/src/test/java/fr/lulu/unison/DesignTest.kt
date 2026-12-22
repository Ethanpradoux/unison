package fr.lulu.unison

import fr.lulu.unison.data.RecentSearches
import fr.lulu.unison.ui.kawarp.KawarpBlur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignTest {
    private fun grey(level: Int) = (0xFF shl 24) or (level shl 16) or (level shl 8) or level

    @Test
    fun brightnessFollowsTheLightAreas() {
        assertEquals(0f, KawarpBlur.brightness(IntArray(100) { grey(0) }), 0.01f)
        assertEquals(1f, KawarpBlur.brightness(IntArray(100) { grey(255) }), 0.01f)
        // Un tiers de l'image est clair : c'est là que le texte serait illisible.
        assertEquals(1f, KawarpBlur.brightness(IntArray(99) { grey(if (it < 33) 255 else 0) }), 0.01f)
    }

    @Test
    fun lightCoversGetADarkerVeil() {
        assertEquals(0.22f, KawarpBlur.veil(0.2f, 0.22f, 0.34f), 0.001f)
        val veil = KawarpBlur.veil(1f, 0.22f, 0.34f)
        assertTrue((1f - veil) <= 0.341f)
        assertEquals(0.6f, KawarpBlur.veil(0.3f, 0.6f, 0.22f), 0.001f)
    }

    @Test
    fun recentSearchesKeepTheLatestWithoutDuplicates() {
        assertEquals(listOf("Daft Punk", "air"), RecentSearches.add(listOf("air", "daft punk"), "  Daft   Punk "))
        assertEquals(listOf("air"), RecentSearches.add(listOf("air"), "  "))
        assertEquals(8, (1..12).fold(emptyList<String>()) { l, i -> RecentSearches.add(l, "q$i") }.size)
    }
}
