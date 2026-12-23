package fr.lulu.unison

import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.model.Member
import fr.lulu.unison.model.PlayAnchor
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.ArtLayout
import fr.lulu.unison.ui.ArtistMatch
import fr.lulu.unison.ui.playOrigin
import fr.lulu.unison.youtube.ArtistItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerRulesTest {
    init { FileTexts.french() }

    private fun playing(addedBy: String = "moi") =
        SessionSnapshot(anchor = PlayAnchor(item = QueueItem("u", Track(id = "t", title = "Titre", artist = "Artiste"), addedBy)))

    @Test
    fun originNamesThePlaceTheTrackCameFrom() {
        val favorites = playOrigin(playing(), true, PlayContext.Favorites)
        assertEquals("Depuis « Favoris »", favorites.label)
        assertEquals(PlayContext.Favorites, favorites.place)
        // « Les plus écoutés » n'a pas de page : le nom s'affiche sans s'ouvrir.
        assertNull(playOrigin(playing(), true, PlayContext.MostPlayed).place)
        assertEquals("", playOrigin(playing(), true, null).label)
        // Une file sans nom n'affiche rien, pas même des guillemets vides.
        assertEquals("", playOrigin(playing(), true, PlayContext("~queue", "queue", "")).label)
    }

    @Test
    fun radioAndSessionComeBeforeThePlace() {
        assertEquals("Radio automatique", playOrigin(playing(QueueItem.AUTO), true, PlayContext.Favorites).label)
        val shared = playing().copy(hostName = "Léa", members = listOf(Member("lea", "Léa", 0, isHost = true), Member("moi", "Moi", 0)))
        assertTrue(shared.shared)
        assertEquals("Session de Léa", playOrigin(shared, false, PlayContext.Favorites).label)
        assertEquals("Ta session", playOrigin(shared, true, null).label)
        assertTrue(playOrigin(shared, true, null).session)
    }

    private fun artist(name: String) = ArtistItem("UC$name", name, "", "")

    @Test
    fun artistOpensOnlyOnTheSameName() {
        val found = listOf(artist("Air Supply"), artist("AIR"), artist("Beyoncé"))
        assertEquals("AIR", ArtistMatch.pick("Air", found)?.title)
        assertEquals("Beyoncé", ArtistMatch.pick("beyonce", found)?.title)
        assertNull(ArtistMatch.pick("Daft Punk", found))
    }

    @Test
    fun artistNamesTryTheWholeTextFirst() {
        assertEquals(listOf("Earth, Wind & Fire", "Earth"), ArtistMatch.names("Earth, Wind & Fire"))
        assertEquals(listOf("Orelsan feat. Stromae", "Orelsan"), ArtistMatch.names("Orelsan feat. Stromae"))
        // Un nom qui contient « x », « et » ou « ft » n'est pas coupé.
        assertEquals(listOf("Charli xcx"), ArtistMatch.names("Charli xcx"))
        assertEquals(listOf("Daft Punk"), ArtistMatch.names("Daft Punk"))
        assertEquals(emptyList<String>(), ArtistMatch.names("  "))
    }

    @Test
    fun artGoesEdgeToEdgeOnlyWhenSharpAndRoomy() {
        assertEquals(500f, ArtLayout.fullHeight(400f, 600f, sharp = true)!!, 0.01f)
        assertNull(ArtLayout.fullHeight(400f, 600f, sharp = false))
        // Pochette centrée choisie dans les réglages.
        assertNull(ArtLayout.fullHeight(400f, 600f, sharp = true, wanted = false))
        assertNotNull(ArtLayout.fullHeight(360f, 300f, sharp = true))
        // Écran couché, tablette, écran trop court.
        assertNull(ArtLayout.fullHeight(900f, 200f, sharp = true))
        assertNull(ArtLayout.fullHeight(800f, 900f, sharp = true))
        assertNull(ArtLayout.fullHeight(360f, 240f, sharp = true))
    }

    @Test
    fun videoThumbnailsStayInACard() {
        assertTrue(ArtLayout.sharp(544, 544))
        assertFalse(ArtLayout.sharp(226, 226))
        assertFalse(ArtLayout.sharp(1280, 720))
        assertTrue(ArtLayout.isVideoThumbnail("https://i.ytimg.com/vi/abc/hq720.jpg"))
        assertFalse(ArtLayout.isVideoThumbnail("https://lh3.googleusercontent.com/abc=w120-h120"))
    }

    private fun slide(id: String) = fr.lulu.unison.ui.ArtSlide(id, "cover-$id")
    private val row = fr.lulu.unison.ui.ArtSlides(slide("c"), listOf(slide("b"), slide("a")), listOf(slide("d"), slide("e")))

    @Test fun `la rangee sait ou est le titre vise`() {
        assertEquals(listOf("a", "b", "c", "d", "e"), (-2..2).map { row.at(it)?.id })
        assertEquals(1, row.shift("d")); assertEquals(-2, row.shift("a"))
        assertEquals(0, row.shift("c")); assertEquals(0, row.shift("inconnu")); assertEquals(0, row.shift(null))
        assertEquals("cover-c", row.placed(restart = true).first { it.first == -1 }.second.cover)
        // Une file qui boucle sur le même titre ne donne pas deux fois la même pochette.
        val loop = row.copy(after = listOf(slide("c")))
        assertEquals(listOf("c", "b", "a"), loop.placed(false).map { it.second.id })
    }

    @Test fun `le sens du glissement suit le doigt`() {
        val swipe = fr.lulu.unison.ui.Swipe
        assertEquals(1, swipe.direction(-400f, 0f, 1000f)); assertEquals(-1, swipe.direction(400f, 0f, 1000f))
        assertEquals(1, swipe.direction(-50f, -2_000f, 1000f)); assertEquals(0, swipe.direction(-50f, 0f, 1000f))
        assertEquals(-2_000f, swipe.velocity(0f, -200f, 100), 0.1f); assertEquals(0f, swipe.velocity(0f, -200f, 900), 0.1f)
        assertEquals(500f, swipe.velocity(500f, -200f, 100), 0.1f)
        assertEquals(0, swipe.direction(-50f, 2_000f, 1000f)); assertEquals(0, swipe.direction(0f, 0f, 1000f))
    }
}
