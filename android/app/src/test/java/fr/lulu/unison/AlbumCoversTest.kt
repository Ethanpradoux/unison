package fr.lulu.unison

import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.AlbumCovers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumCoversTest {
    private val thumb = "https://i.ytimg.com/vi/7iNbnineUCI/hqdefault.jpg"
    private val clip = Track("7iNbnineUCI", "The Kids Aren't Alright", "The Offspring", cover = thumb, durationMs = 179_000)
    private fun song(title: String, artist: String, cover: String = "https://yt3.googleusercontent.com/$title$artist", ms: Long = 181_000) =
        Track("s$title$artist", title, artist, cover = cover, durationMs = ms)

    @Test fun `le clip prend la pochette du meme titre`() {
        val album = song("The Kids Aren't Alright", "The Offspring", ms = 240_000)
        assertEquals(album.cover, AlbumCovers.pick(clip, listOf(song("The Kids Aren't Alright", "Twinkle Twinkle"), album)))
        assertEquals(album.cover, AlbumCovers.pick(clip.copy(title = "The Offspring - The Kids Aren't Alright (Official Music Video)"), listOf(album)))
    }

    @Test fun `ni un autre artiste, ni une autre version, ni une autre miniature`() {
        assertNull(AlbumCovers.pick(clip, listOf(song("The Kids Aren't Alright", "Twinkle Twinkle"))))
        assertNull(AlbumCovers.pick(clip, listOf(song("The Kids Aren't Alright (Live)", "The Offspring"))))
        assertNull(AlbumCovers.pick(clip.copy(title = "The Kids Aren't Alright (Live)"), listOf(song("The Kids Aren't Alright", "The Offspring"))))
        assertNull(AlbumCovers.pick(clip, listOf(song("Self Esteem", "The Offspring"))))
        assertNull(AlbumCovers.pick(clip, listOf(song(clip.title, clip.artist, cover = thumb))))
        assertNull(AlbumCovers.pick(clip.copy(artist = ""), listOf(song(clip.title, clip.artist))))
    }

    @Test fun `une seule recherche par clip, aucune pour une vraie pochette`() = runBlocking {
        var searches = 0
        val album = song(clip.title, clip.artist)
        val covers = AlbumCovers({ searches++; listOf(album) })
        covers.find(album); assertEquals(0, searches)
        covers.find(clip); covers.find(clip); assertEquals(1, searches)
        assertEquals(album.cover, covers.shown.value.of(clip))
        val fan = clip.copy(id = "fan", artist = "Minority 905")
        covers.find(fan); covers.find(fan); assertEquals(2, searches)
        assertEquals(thumb, covers.shown.value.of(fan))
    }

    @Test fun `une panne de reseau n'est pas retenue`() = runBlocking {
        var fail = true
        val covers = AlbumCovers({ if (fail) error("réseau") else listOf(song(clip.title, clip.artist)) })
        covers.find(clip); assertEquals(thumb, covers.shown.value.of(clip))
        fail = false
        covers.find(clip); assertEquals(song(clip.title, clip.artist).cover, covers.shown.value.of(clip))
    }

    @Test fun `la miniature du clip n'apparait pas pendant la recherche`() = runBlocking {
        val album = song(clip.title, clip.artist)
        val answer = CompletableDeferred<List<Track>>()
        val covers = AlbumCovers({ answer.await() })
        assertTrue(covers.shown.value.waiting(clip)); assertFalse(covers.shown.value.waiting(album))
        val search = launch { covers.find(clip) }
        yield()
        assertNull(covers.shown.value.of(clip))
        answer.complete(listOf(album)); search.join()
        assertFalse(covers.shown.value.waiting(clip)); assertEquals(album.cover, covers.shown.value.of(clip))
    }

    @Test fun `sans recherche possible ou sans album, la miniature revient`() = runBlocking {
        val offline = AlbumCovers({ emptyList() })
        offline.settle(listOf(clip)); assertEquals(thumb, offline.shown.value.of(clip))
        val none = AlbumCovers({ emptyList() })
        none.find(clip); assertEquals(thumb, none.shown.value.of(clip))
    }

    @Test fun `une recherche trop longue montre la miniature, puis l'album`() = runBlocking {
        val album = song(clip.title, clip.artist)
        val answer = CompletableDeferred<List<Track>>()
        val covers = AlbumCovers({ answer.await() })
        val search = launch { covers.find(clip) }
        covers.shown.first { !it.waiting(clip) }
        assertEquals(thumb, covers.shown.value.of(clip))
        answer.complete(listOf(album)); search.join()
        assertEquals(album.cover, covers.shown.value.of(clip))
    }
}
