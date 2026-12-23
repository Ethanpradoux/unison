package fr.lulu.unison

import fr.lulu.unison.model.Member
import fr.lulu.unison.model.Track
import fr.lulu.unison.playback.AutoQueue
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.session.HostSession
import fr.lulu.unison.youtube.ArtistPage
import fr.lulu.unison.youtube.CollectionPage
import fr.lulu.unison.youtube.MusicCatalog
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.Section
import fr.lulu.unison.youtube.YtItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoQueueTest {
    private fun t(id: String) = Track(id, "Titre $id", "Artiste $id", durationMs = 180_000)

    private class Radio : MusicCatalog {
        val seeds = mutableListOf<String>()
        val answer = CompletableDeferred<List<Track>>()
        override suspend fun radio(videoId: String): List<Track> { seeds += videoId; return answer.await() }
        override suspend fun search(query: String, filter: SearchFilter): List<YtItem> = emptyList()
        override suspend fun suggestions(input: String): List<String> = emptyList()
        override suspend fun home(): List<Section> = emptyList()
        override suspend fun collection(browseId: String): CollectionPage = error("inutile")
        override suspend fun artist(browseId: String): ArtistPage = error("inutile")
        override suspend fun browse(browseId: String, params: String?): List<Section> = emptyList()
        override suspend fun track(videoId: String): Track? = null
    }

    @Test fun `une panne de reseau est rattrapee a son retour`() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val session = HostSession(Member("h", "Hôte", 0))
        val online = MutableStateFlow(true)
        var down = true
        val radio = object : MusicCatalog by Radio() {
            override suspend fun radio(videoId: String): List<Track> = if (down) throw java.io.IOException("réseau") else listOf(t("x"))
        }
        AutoQueue(session, radio, scope, online = online).start()
        online.value = false
        session.send(Cmd.PlayTracks(listOf(t("a"))))
        delay(50)
        assertEquals(emptyList<String>(), session.ids)
        down = false; online.value = true
        delay(50)
        assertEquals(listOf("x"), session.ids)
        scope.cancel(); session.close()
    }

    /** Une file a, b, c, d ; chaque pause laisse la radio automatique suivre. */
    private fun play(body: suspend (HostSession, Radio) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val session = HostSession(Member("h", "Hôte", 0))
        val radio = Radio()
        AutoQueue(session, radio, scope).start()
        session.send(Cmd.PlayTracks(listOf("a", "b", "c", "d").map(::t)))
        delay(50)
        body(session, radio)
        scope.cancel(); session.close()
    }
    private val HostSession.current get() = snapshot.value.anchor.item?.track?.id
    private val HostSession.ids get() = snapshot.value.queue.map { it.track.id }

    @Test fun `sauter plus vite que la radio ne ferme pas le lecteur`() = play { s, radio ->
        repeat(8) { s.send(Cmd.Skip); delay(20) }
        assertEquals("d", s.current)
        radio.answer.complete(listOf(t("x"), t("y"))); delay(50)
        // Chaque titre du mix interrogé une seule fois : les sauts n'ont rien annulé.
        assertEquals(listOf("a", "b", "c", "d"), radio.seeds.take(4).sorted())
        assertEquals("x", s.current); assertEquals(listOf("y"), s.ids)
    }

    @Test fun `la suite n'entre dans la file qu'au dernier titre`() = play { s, radio ->
        radio.answer.complete(listOf(t("x"), t("b"), t("y"))); delay(50)
        assertEquals(listOf("b", "c", "d"), s.ids)
        s.send(Cmd.Skip); s.send(Cmd.Skip); s.send(Cmd.Skip); delay(50)
        assertEquals("d", s.current); assertEquals(listOf("x", "y"), s.ids)
    }

    @Test fun `sans suite possible, la file se termine`() = play { s, radio ->
        repeat(4) { s.send(Cmd.Skip); delay(20) }
        assertEquals("d", s.current)
        radio.answer.completeExceptionally(java.io.IOException("réseau")); delay(50)
        assertNull(s.current)
    }

    @Test fun `radio coupee, suivant termine la file tout de suite`() = play { s, _ ->
        s.send(Cmd.SetAutoplay(false))
        repeat(4) { s.send(Cmd.Skip) }
        assertNull(s.current)
    }

    @Test fun `annuler apres vider, meme quand la radio a rempli la file`() = play { s, radio ->
        radio.answer.complete(listOf(t("x"), t("y"))); delay(50)
        val undo = s.removePending(Cmd.Clear)!!
        delay(50)
        assertEquals(listOf("x", "y"), s.ids)
        s.send(Cmd.Pause)
        assertEquals(true, undo())
        assertEquals(listOf("b", "c", "d"), s.ids)
        // La radio reprend son rôle si la file est de nouveau vidée.
        delay(50); s.send(Cmd.Clear); delay(50)
        assertEquals(listOf("x", "y"), s.ids)
    }

    @Test fun `annuler n'efface jamais un titre ajoute a la main`() = play { s, radio ->
        radio.answer.complete(listOf(t("x"))); delay(50)
        val undo = s.removePending(Cmd.Clear)!!
        delay(50); s.send(Cmd.AddTrack(t("z")))
        assertEquals(false, undo())
        assertEquals(listOf("x", "z"), s.ids)
    }
}
