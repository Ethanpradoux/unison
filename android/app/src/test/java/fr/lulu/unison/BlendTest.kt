package fr.lulu.unison

import fr.lulu.unison.model.*
import org.junit.Assert.*
import org.junit.Test

class BlendTest {
    @Test fun equalSlotsAndSharedArtists() {
        fun song(by: String, id: String, artist: String) = QueueItem(by + id, Track(id, id, artist), by)
        val s = SessionSnapshot(
            members = listOf(Member("a", "A", 0), Member("b", "B", 1)),
            anchor = PlayAnchor(song("a", "1", "X")),
            queue = listOf(song("a", "2", "Y"), song("a", "3", "Y"), song("auto", "4", "Z")),
        )
        assertNull(s.blend())
        val mix = s.copy(queue = s.queue + listOf(song("b", "5", " x "), song("b", "2", "Y"))).blend()!!
        assertEquals(listOf("1", "5", "2"), mix.tracks.map { it.id })
        assertEquals(listOf("2"), mix.common)
        assertEquals(100, mix.percent)
    }
}
