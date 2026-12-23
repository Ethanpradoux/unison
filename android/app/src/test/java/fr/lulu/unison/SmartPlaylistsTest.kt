package fr.lulu.unison

import fr.lulu.unison.library.FavoriteRow
import fr.lulu.unison.library.Heard
import fr.lulu.unison.library.HistoryRow
import fr.lulu.unison.library.Play
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.PlayCount
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.library.SmartPlaylists
import fr.lulu.unison.library.toCols
import fr.lulu.unison.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SmartPlaylistsTest {
    init { FileTexts.french() }

    private val zone = ZoneId.of("Europe/Paris")
    private val day = 24 * 3_600_000L
    private val now = LocalDateTime.of(2026, 12, 23, 18, 0).atZone(zone).toInstant().toEpochMilli()

    private fun track(id: String) = Track(id, "Titre $id", "Artiste $id")
    private fun plays(id: String, times: Int, daysAgo: Int = 2) = List(times) { Play(track(id), now - daysAgo * day - it * 60_000L) }
    private fun at(id: String, hour: Int, min: Int = 0) = Play(track(id), LocalDateTime.of(2026, 12, 10, hour, min).atZone(zone).toInstant().toEpochMilli())
    private fun heard(id: String, first: Int, last: Int = first, plays: Int = 1) = Heard(id, now - first * day, now - last * day, plays)
    private fun liked(id: String, daysAgo: Int = 100) = FavoriteRow(track(id).toCols(), now - daysAgo * day)
    private fun build(input: SmartPlaylists.Input) = SmartPlaylists.build(input, now, zone).mapValues { (_, t) -> t.map { it.id } }

    @Test fun nothingWithoutListening() = assertTrue(build(SmartPlaylists.Input()).isEmpty())

    @Test fun monthRanksRecentPlaysOnly() {
        val recent = plays("a", 2) + plays("b", 5) + plays("c", 3) + plays("d", 4) + plays("once", 1) + plays("old", 9, daysAgo = 40)
        assertEquals(listOf("b", "d", "c", "a"), build(SmartPlaylists.Input(recent = recent))[SmartPlaylist.Month])
    }

    @Test fun threeTracksAreNotAPlaylist() =
        assertNull(build(SmartPlaylists.Input(recent = plays("a", 2) + plays("b", 2) + plays("c", 2)))[SmartPlaylist.Month])

    @Test fun forgottenFavoritesWerePlayedButNotLately() {
        val ids = listOf("a", "b", "c", "d")
        val input = SmartPlaylists.Input(
            heard = ids.mapIndexed { i, id -> heard(id, 200, 60, plays = i + 1) } + heard("fresh", 200, 3),
            favorites = ids.map { liked(it) } + liked("fresh") + liked("never") + liked("elsewhere"),
            history = listOf(HistoryRow(track("elsewhere").toCols(), now - day, 1)),
        )
        assertEquals(listOf("d", "c", "b", "a"), build(input)[SmartPlaylist.Forgotten])
    }

    @Test fun discoveriesAreNewAndPlayedAgain() {
        val new = listOf("a", "b", "c", "d")
        val recent = (new + "known").flatMap { plays(it, 2) }
        val heard = new.map { heard(it, 5, 2, 2) } + heard("known", 90, 2, 9)
        assertEquals(new.toSet(), build(SmartPlaylists.Input(recent = recent, heard = heard))[SmartPlaylist.Discoveries]?.toSet())
        // Journal commencé il y a cinq jours : tout y est nouveau, rien n'est une découverte.
        assertNull(build(SmartPlaylists.Input(recent = recent, heard = new.map { heard(it, 5, 2, 2) }))[SmartPlaylist.Discoveries])
    }

    @Test fun classicsComeBackOnSeveralDays() {
        fun count(id: String, plays: Int, days: Int) = PlayCount(track(id), plays, days, now)
        val counts = listOf(count("a", 9, 4), count("b", 20, 8), count("c", 5, 3), count("d", 7, 3), count("oneNight", 50, 1))
        assertEquals(listOf("b", "a", "d", "c"), build(SmartPlaylists.Input(counts = counts))[SmartPlaylist.Classics])
    }

    @Test fun nightFollowsLocalTime() {
        val night = listOf("a" to 22, "b" to 23, "c" to 0, "d" to 4).flatMap { (id, h) -> listOf(at(id, h), at(id, h, 30)) }
        val around = listOf(at("evening", 21, 59), at("evening", 21), at("morning", 5), at("morning", 5, 1))
        assertEquals(setOf("a", "b", "c", "d"), build(SmartPlaylists.Input(recent = night + around))[SmartPlaylist.Night]?.toSet())
    }

    @Test fun unplayedSkipsEverythingHeard() {
        val input = SmartPlaylists.Input(
            heard = listOf(heard("known", 300)),
            favorites = listOf(liked("old", 50), liked("new", 1), liked("known")),
            playlisted = listOf(track("p1"), track("new"), track("p2"), track("seen")),
            history = listOf(HistoryRow(track("seen").toCols(), now, 0)),
        )
        assertEquals(listOf("new", "old", "p1", "p2"), build(input)[SmartPlaylist.Unplayed])
    }

    @Test fun hiddenTracksAndArtistsStayOut() {
        val input = SmartPlaylists.Input(
            recent = listOf("a", "b", "c", "d", "e", "f").flatMap { plays(it, 2) },
            hidden = setOf("a"), hiddenArtists = fr.lulu.unison.library.Recommend.artistKeys(track("b")).toSet(),
        )
        assertEquals(setOf("c", "d", "e", "f"), build(input)[SmartPlaylist.Month]?.toSet())
    }

    @Test fun placeNameFollowsTheLanguage() {
        val stored = PlayContext.smart(SmartPlaylist.Night)
        assertEquals("Tard le soir", stored.displayTitle)
        FileTexts.english()
        assertEquals("Late night", stored.displayTitle)
        FileTexts.french()
        assertEquals(SmartPlaylist.Night, SmartPlaylist.of(stored.id))
        assertNull(SmartPlaylist.of("supprimée"))
    }
}
