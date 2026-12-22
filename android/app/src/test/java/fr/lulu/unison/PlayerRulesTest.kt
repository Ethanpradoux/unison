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
}
