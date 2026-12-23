package fr.lulu.unison

import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.model.PlayAnchor
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import fr.lulu.unison.widget.ListTile
import fr.lulu.unison.widget.PlayerWidgetState
import fr.lulu.unison.widget.WidgetArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTest {
    private fun item(id: String) = QueueItem("u$id", Track(id, "Titre $id", "Artiste"), "me")

    @Test fun showsTheTrackAndWhatFollows() {
        val s = SessionSnapshot(queue = (1..8).map { item("$it") }, anchor = PlayAnchor(item = item("now"), playing = true))
        val state = PlayerWidgetState.of(s, setOf("now"))
        assertEquals("now", state.track?.id)
        assertTrue(state.playing && state.favorite && state.canSkip)
        assertEquals(listOf("u1", "u2", "u3", "u4"), state.next.map { it.uid })
        assertFalse(PlayerWidgetState.of(s.copy(queue = emptyList()), emptySet()).canSkip)
        assertNull(PlayerWidgetState.of(SessionSnapshot(queue = s.queue), emptySet()).track)
    }

    @Test fun tilesFollowWhatExists() {
        assertTrue(ListTile.all(false, emptySet()).isEmpty())
        assertEquals(listOf("favorites", "month", "night"), ListTile.all(true, listOf(SmartPlaylist.Month, SmartPlaylist.Night)).map { it.key })
    }

    /** Le texte blanc doit rester lisible, même sur une pochette toute blanche. */
    @Test fun backdropStaysDark() {
        val white = IntArray(64) { -1 }.also(WidgetArt::darken)
        assertTrue(white.all { WidgetArt.luma(it) <= WidgetArt.MAX_LUMA + 0.01f })
        val mixed = IntArray(64) { if (it % 2 == 0) -1 else 0xFF102040.toInt() }.also(WidgetArt::darken)
        assertTrue(mixed.map(WidgetArt::luma).average() <= WidgetArt.MEAN_LUMA + 0.02)
        val black = IntArray(4) { 0xFF000000.toInt() }.also(WidgetArt::darken)
        assertTrue(black.all { it == 0xFF000000.toInt() })
    }

    @Test fun blurKeepsAFlatColor() {
        val n = 8
        val flat = IntArray(n * n) { 0xFF336699.toInt() }.also { WidgetArt.blur(it, n, 3) }
        assertTrue(flat.all { it == 0xFF336699.toInt() })
    }
}
