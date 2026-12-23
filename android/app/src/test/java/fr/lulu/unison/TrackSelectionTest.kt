package fr.lulu.unison

import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.screens.TrackSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TrackSelectionTest {
    private fun list(vararg ids: String) = ids.map { Track(it, "Titre $it", "Artiste") }
    private fun TrackSelection.ids(tracks: List<Track>) = tracks(tracks).map { it.id }

    @Test fun aTrackAddedOnTopDoesNotShiftTheSelection() {
        val s = TrackSelection()
        s.follow(list("a", "b", "c"))
        s.toggle(0); s.toggle(2)
        val after = list("new", "a", "b", "c")
        s.follow(after)
        assertEquals(listOf("a", "c"), s.ids(after))
    }

    @Test fun aRemovedTrackLeavesTheSelection() {
        val s = TrackSelection()
        s.follow(list("a", "b"))
        s.toggle(0)
        s.follow(list("b"))
        assertFalse(s.active)
    }

    @Test fun eachCopyOfATrackIsItsOwn() {
        val s = TrackSelection()
        s.follow(list("a", "b", "a"))
        s.toggle(2)
        s.follow(list("x", "a", "b", "a"))
        assertEquals(setOf(3), s.positions)
    }
}
