package fr.lulu.unison

import fr.lulu.unison.account.Account
import fr.lulu.unison.account.LibraryMerge
import fr.lulu.unison.account.LibraryMerge.Action
import fr.lulu.unison.account.LibrarySync
import fr.lulu.unison.account.LocalPlaylist
import fr.lulu.unison.account.SyncGate
import fr.lulu.unison.account.SyncStore
import fr.lulu.unison.model.Track
import fr.lulu.unison.wrapped.PlayEventRow
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibrarySyncTest {
    init { FileTexts.french() }

    @get:Rule val tmp = TemporaryFolder()

    @Test fun firstSyncMergesBothSides() {
        val p = LibraryMerge.favorites(setOf("a"), emptySet(), mapOf("b" to true, "c" to false))
        assertEquals(listOf("a" to false), p.push)
        assertEquals(listOf("b"), p.add)
        assertEquals(setOf("a", "b"), p.base)
    }

    @Test fun aRemovalTravelsBothWays() {
        val p = LibraryMerge.favorites(setOf("b"), setOf("a", "b"), mapOf("a" to true, "b" to false))
        assertEquals(listOf("a" to true), p.push)
        assertEquals(listOf("b"), p.remove)
        assertTrue(p.base.isEmpty())
    }

    @Test fun playlistChangesFollowWhoeverChanged() {
        val base = mapOf("u" to LibraryMerge.Linked(1, "a", 1))
        fun plan(local: Map<Long, String>, remote: LibraryMerge.Remote) = LibraryMerge.playlists(local, base, listOf(remote)) { "new" }
        assertEquals(listOf(Action.Push("u", 1)), plan(mapOf(1L to "edited"), LibraryMerge.Remote("u", "a", false, 1)))
        assertEquals(listOf(Action.Replace("u", 1)), plan(mapOf(1L to "a"), LibraryMerge.Remote("u", "b", false, 2)))
        assertEquals(listOf(Action.DeleteLocal(1)), plan(mapOf(1L to "a"), LibraryMerge.Remote("u", "a", true, 2)))
        assertEquals(listOf(Action.PushDeleted("u")), plan(emptyMap(), LibraryMerge.Remote("u", "a", false, 1)))
    }

    @Test fun aPlaylistChangedOnBothSidesIsMerged() {
        val base = mapOf("u" to LibraryMerge.Linked(1, "a", 1))
        fun plan(local: Map<Long, String>, remote: LibraryMerge.Remote) = LibraryMerge.playlists(local, base, listOf(remote)) { "new" }
        assertEquals(listOf(Action.Merge("u", 1)), plan(mapOf(1L to "edited"), LibraryMerge.Remote("u", "other", false, 2)))
        // Supprimée de l'autre côté mais modifiée ici : la modification la fait revivre.
        assertEquals(listOf(Action.Push("u", 1)), plan(mapOf(1L to "edited"), LibraryMerge.Remote("u", "a", true, 2)))
    }

    @Test fun mergingKeepsEveryAdditionAndRemoval() {
        val base = listOf("a", "b", "c")
        // Ici : c retiré, d ajouté. Ailleurs : a retiré, e ajouté.
        val (name, tracks) = LibraryMerge.mergePlaylist("Mix" to base, "Mix" to listOf("a", "b", "d"), "Mix" to listOf("b", "c", "e"))
        assertEquals("Mix", name)
        assertEquals(listOf("b", "d", "e"), tracks)
        // Le même titre ajouté des deux côtés n'apparaît qu'une fois.
        val both = listOf("a", "b", "c", "x")
        assertEquals(both, LibraryMerge.mergePlaylist("Mix" to base, "Mix" to both, "Mix" to both).second)
    }

    @Test fun mergingKeepsTheNameChangedHereOrElseTheServerOne() {
        val base = listOf("a")
        assertEquals("Été", LibraryMerge.mergePlaylist("Mix" to base, "Été" to base, "Hiver" to base).first)
        assertEquals("Hiver", LibraryMerge.mergePlaylist("Mix" to base, "Mix" to listOf("a", "b"), "Hiver" to base).first)
    }

    @Test fun aSignatureGivesBackNameAndTracks() {
        assertEquals("Mix" to listOf("a", "b"), LibraryMerge.unsign("Mix\na\nb"))
        assertEquals("Vide" to emptyList<String>(), LibraryMerge.unsign("Vide"))
    }

    @Test fun aChangeIsSentNewerThanTheServerCopy() {
        assertEquals(1_000L, LibraryMerge.changedAt(1_000, null))
        assertEquals(1_000L, LibraryMerge.changedAt(1_000, 500))
        // L'autre appareil avance de quelques minutes : on passe quand même devant, sinon le serveur ignorerait l'envoi.
        assertEquals(4_001L, LibraryMerge.changedAt(1_000, 4_000))
    }

    @Test fun onlyTheTablesThatMovedAreReadAgain() {
        val before = SyncGate.Marks("1", "2", "3")
        val all = SyncGate.Parts(plays = true, favorites = true, playlists = true)
        val none = SyncGate.Parts(plays = false, favorites = false, playlists = false)
        assertEquals(all, SyncGate.due(null, before, 0))
        assertEquals(all, SyncGate.due(before to 0L, null, 0))
        assertEquals(none, SyncGate.due(before to 0L, before, 60_000))
        assertEquals(none.copy(playlists = true), SyncGate.due(before to 0L, before.copy(playlists = "5"), 60_000))
        assertEquals(none.copy(favorites = true), SyncGate.due(before.copy(favorites = null) to 0L, before, 60_000))
        assertEquals(all, SyncGate.due(before to 0L, before, SyncGate.FULL_EVERY_MS))
    }

    @Test fun playlistsUnchangedOnlyWhenEveryOneMatchesItsLink() {
        val base = mapOf("u" to LibraryMerge.Linked(1, "a", 0), "v" to LibraryMerge.Linked(2, "b", 0))
        assertTrue(LibraryMerge.playlistsUnchanged(mapOf(1L to "a", 2L to "b"), base))
        assertFalse(LibraryMerge.playlistsUnchanged(mapOf(1L to "a", 2L to "edited"), base))
        assertFalse(LibraryMerge.playlistsUnchanged(mapOf(1L to "a"), base))
        assertFalse(LibraryMerge.playlistsUnchanged(mapOf(1L to "a", 2L to "b", 3L to "new"), base))
    }

    @Test fun onlyWebCoversAreShared() {
        assertEquals("https://lh3.googleusercontent.com/x", SyncGate.sharedCover("https://lh3.googleusercontent.com/x"))
        assertEquals("", SyncGate.sharedCover("content://media/external/audio/albumart/3"))
        assertEquals("", SyncGate.sharedCover("asset://localhost/x.jpg"))
    }

    private class MemoryStore(private val device: String) : SyncStore {
        val favs = mutableMapOf<String, Pair<Track, Long>>()
        val lists = mutableMapOf<Long, LocalPlaylist>()
        val plays = mutableListOf<PlayEventRow>()
        private var nextPid = 1L

        fun like(t: Track) { favs[t.id] = t to System.currentTimeMillis() }
        fun play(t: Track) {
            plays += PlayEventRow(
                trackId = t.id, title = t.title, artist = t.artist, album = t.album, cover = t.cover, durationMs = t.durationMs,
                playedAt = System.currentTimeMillis(), device = device, seq = plays.count { it.device == device } + 1L,
            )
        }

        override suspend fun favorites() = favs.values.toList()
        override suspend fun putFavorite(track: Track, addedAt: Long) { favs[track.id] = track to addedAt }
        override suspend fun removeFavorite(id: String) { favs.remove(id) }
        override suspend fun playlists() = lists.values.toList()
        override suspend fun writePlaylist(pid: Long?, name: String, createdAt: Long, tracks: List<Track>): Long {
            val id = pid ?: nextPid++
            lists[id] = LocalPlaylist(id, name, createdAt, tracks)
            return id
        }
        override suspend fun deletePlaylist(pid: Long) { lists.remove(pid) }
        override suspend fun playsHave() = plays.groupBy { it.device }.mapValues { e -> e.value.maxOf { it.seq } }
        override suspend fun playsAfter(device: String, after: Long, limit: Int) =
            plays.filter { it.device == device && it.seq > after }.sortedBy { it.seq }.take(limit)
        override suspend fun clearPlays() { plays.clear() }
        override suspend fun mergePlays(rows: List<PlayEventRow>): Int {
            val fresh = rows.filter { r -> plays.none { it.device == r.device && it.seq == r.seq } }
            plays += fresh
            return fresh.size
        }
    }

    private fun track(id: String) = Track(id, "Titre $id", "Artiste", "", "", 200_000)

    /**
     * Deux téléphones d'un même compte face à un vrai serveur PostgREST chargé avec la migration Supabase.
     * Sauté sans `SYNC_TEST_REST` (adresse du serveur) et `SYNC_TEST_TOKEN` (jeton d'un compte vide).
     */
    @Test fun twoDevicesEndUpWithTheSameLibrary() = runBlocking {
        val rest = System.getenv("SYNC_TEST_REST")
        val token = System.getenv("SYNC_TEST_TOKEN")
        assumeTrue(rest != null && token != null)

        fun device(name: String): Pair<MemoryStore, LibrarySync> {
            val session = tmp.newFile("$name-account.json")
            session.writeText("""{"userId":"00000000-0000-0000-0000-00000000000a","email":"a@b.fr","accessToken":"$token","refreshToken":"r","expiresAt":99999999999999}""")
            val store = MemoryStore(name)
            val account = Account(session, OkHttpClient(), "http://127.0.0.1:1", "k")
            return store to LibrarySync(tmp.newFile("$name-sync.json"), account, store, OkHttpClient(), name, rest!!, "k")
        }
        val (a, syncA) = device("first")
        val (b, syncB) = device("second")
        suspend fun LibrarySync.ok() = assertTrue(ui.value.error, run())

        a.like(track("a")); a.play(track("a"))
        a.writePlaylist(null, "Route", 1, listOf(track("a"), track("b")))
        b.like(track("c"))
        syncA.ok(); syncB.ok(); syncA.ok()
        assertEquals(setOf("a", "c"), a.favs.keys)
        assertEquals(setOf("a", "c"), b.favs.keys)
        assertEquals(listOf("a", "b"), b.lists.values.single().tracks.map { it.id })
        assertEquals(1, b.plays.size)

        syncB.ok(); syncA.ok()
        assertEquals(1, b.plays.size)
        assertEquals(1, a.lists.size)

        b.removeFavorite("a")
        b.writePlaylist(b.lists.keys.single(), "Voyage", 1, listOf(track("b"), track("a")))
        syncB.ok(); syncA.ok()
        assertEquals(setOf("c"), a.favs.keys)
        assertEquals("Voyage", a.lists.values.single().name)
        assertEquals(listOf("b", "a"), a.lists.values.single().tracks.map { it.id })

        a.like(track("a"))
        a.deletePlaylist(a.lists.keys.single())
        syncA.ok(); syncB.ok()
        assertEquals(setOf("a", "c"), b.favs.keys)
        assertTrue(b.lists.isEmpty())

        // Historique effacé sur le premier : il quitte le compte, et le second (qui en garde une copie) ne le renvoie pas.
        a.plays.clear()
        syncA.forgetPlays()
        assertEquals(null, syncA.ui.value.error)
        syncB.ok()
        val (c, syncC) = device("third")
        syncC.ok()
        assertTrue(c.plays.isEmpty())
        assertEquals(1, b.plays.size)
    }

    @Test fun anotherAccountsLibraryWaitsForAChoice() = runBlocking {
        val session = tmp.newFile("account.json")
        session.writeText("""{"userId":"user-b","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}""")
        val state = tmp.newFile("sync.json")
        state.writeText("""{"userId":"user-a"}""")
        val store = MemoryStore("phone")
        store.like(track("a")); store.play(track("a")); store.writePlaylist(null, "Route", 1, listOf(track("a")))
        val offline = "http://127.0.0.1:1"
        val sync = LibrarySync(state, Account(session, OkHttpClient(), offline, "k"), store, OkHttpClient(), "phone", offline, "k")
        assertFalse(sync.run())
        assertTrue(sync.ui.value.otherAccount)
        assertEquals(1, store.favs.size)

        sync.adopt(keepHere = false)
        assertFalse(sync.ui.value.otherAccount)
        assertTrue(store.favs.isEmpty() && store.lists.isEmpty() && store.plays.isEmpty())
        assertTrue(state.readText().contains("user-b"))
    }

    @Test fun aHalfDoneClearIsNeverSentToTheOtherAccount() = runBlocking {
        val session = tmp.newFile("account.json")
        session.writeText("""{"userId":"user-b","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}""")
        val state = tmp.newFile("sync.json")
        state.writeText("""{"userId":"user-a","favorites":["a","b"]}""")
        val memory = MemoryStore("phone")
        memory.like(track("a")); memory.like(track("b"))
        // L'app s'arrête après le premier favori effacé.
        val store = object : SyncStore by memory {
            override suspend fun removeFavorite(id: String) { memory.removeFavorite(id); throw IllegalStateException("arrêt") }
        }
        val offline = "http://127.0.0.1:1"
        val sync = LibrarySync(state, Account(session, OkHttpClient(), offline, "k"), store, OkHttpClient(), "phone", offline, "k")
        runCatching { sync.adopt(keepHere = false) }
        assertEquals(1, memory.favs.size)
        // Toujours la bibliothèque de l'autre compte (la question sera reposée), mais plus rien à en déduire.
        assertTrue(state.readText().contains("user-a"))
        assertFalse(state.readText().contains("favorites"))
    }

    @Test fun clearingPlaysDoesNotAnswerTheAccountChoice() = runBlocking {
        val session = tmp.newFile("account.json")
        session.writeText("""{"userId":"user-b","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}""")
        val state = tmp.newFile("sync.json")
        state.writeText("""{"userId":"user-a"}""")
        val store = MemoryStore("phone")
        store.like(track("a"))
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val sync = LibrarySync(state, Account(session, OkHttpClient(), url, "k"), store, OkHttpClient(), "phone", url, "k")
            sync.forgetPlays()
            assertTrue(sync.ui.value.otherAccount)
            assertEquals(0, server.requestCount)
        }
        assertTrue(state.readText().contains("user-a"))
        assertEquals(1, store.favs.size)
    }

    @Test fun aRefusedPlaylistDoesNotBlockTheOthers() = runBlocking {
        val session = tmp.newFile("account.json")
        session.writeText("""{"userId":"u","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}""")
        val state = tmp.newFile("sync.json")
        val store = MemoryStore("phone")
        listOf("refus 1", "Route", "refus 2").forEach { store.writePlaylist(null, it, 1, listOf(track("a"))) }
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when {
                    request.method == "GET" -> MockResponse(body = "[]")
                    request.url.encodedPath.startsWith("/rpc/") -> MockResponse(code = 404)
                    "refus" in request.body?.utf8().orEmpty() -> MockResponse(code = 413)
                    else -> MockResponse(code = 201)
                }
            }
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val sync = LibrarySync(state, Account(session, OkHttpClient(), url, "k"), store, OkHttpClient(), "phone", url, "k")
            assertTrue(sync.run())
            assertEquals(listOf("refus 1", "refus 2"), sync.ui.value.refused)
            // Elles ne passent pas pour envoyées : l'essai suivant les représente.
            assertTrue(state.readText().contains("Route") && !state.readText().contains("refus"))
            assertTrue(sync.run())
            assertEquals(2, sync.ui.value.refused.size)
        }
        assertEquals(3, store.lists.size)
    }
}
