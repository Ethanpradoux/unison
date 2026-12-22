package fr.lulu.unison.ui

import fr.lulu.unison.library.ContextKind
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.YtParser
import java.text.Normalizer

/** D'où vient ce qu'on écoute, affiché en haut du lecteur. [label] est vide si on ne le sait pas. [place] ou [session] : ce qu'ouvre un toucher. */
data class PlayOrigin(val label: String = "", val place: PlayContext? = null, val session: Boolean = false)

/** [context] : l'endroit d'où le titre en cours a été lancé, s'il est connu. */
fun playOrigin(snap: SessionSnapshot, isHost: Boolean, context: PlayContext?): PlayOrigin = when {
    snap.shared -> PlayOrigin(if (isHost || snap.hostName.isBlank()) "Ta session" else "Session de ${snap.hostName}", session = true)
    snap.anchor.item?.addedBy == QueueItem.AUTO -> PlayOrigin("Radio automatique")
    context != null && context.title.isNotBlank() -> PlayOrigin("Depuis « ${context.title} »", place = context.takeIf { it.kind in PAGES })
    else -> PlayOrigin()
}

private val PAGES = setOf(
    ContextKind.PLAYLIST, ContextKind.ALBUM, ContextKind.YT_PLAYLIST, ContextKind.ARTIST, ContextKind.FAVORITES, ContextKind.DOWNLOADS,
)

/** Retrouve la page d'un artiste à partir du nom écrit sur un titre, qui en réunit parfois plusieurs. */
object ArtistMatch {
    private val separators = Regex("\\s*(?:,|&|\\bfeat\\.?|\\bft\\.?|\\bet\\b|\\band\\b|\\bx\\b)\\s*", RegexOption.IGNORE_CASE)
    private val accents = Regex("\\p{Mn}+")

    /** Noms à chercher : le texte entier d'abord (« Earth, Wind & Fire »), puis le premier artiste cité. */
    fun names(artist: String): List<String> =
        listOf(artist.trim(), artist.split(separators).firstOrNull { it.isNotBlank() }.orEmpty().trim()).filter { it.isNotEmpty() }.distinct()

    fun same(a: String, b: String) = key(a) == key(b)

    /** Seulement un nom identique : mieux vaut ne rien ouvrir que la page d'un autre. */
    fun pick(name: String, found: List<ArtistItem>): ArtistItem? = found.firstOrNull { same(it.title, name) }

    private fun key(s: String) = Normalizer.normalize(s.trim().lowercase(), Normalizer.Form.NFD).replace(accents, "")
}

/** Taille demandée pour la grande pochette du lecteur. */
const val PLAYER_ART_PX = 1080

/** Pochette bord à bord, ou en carte quand l'agrandir la rendrait floue ou qu'il n'y a pas la place. */
object ArtLayout {
    /** Plus petit côté d'une image assez nette pour remplir la largeur d'un téléphone. */
    private const val MIN_PX = 480

    fun sharp(width: Int, height: Int) = minOf(width, height) >= MIN_PX && width <= height * 1.2f

    /** Miniature d'une vidéo YouTube : large et petite, on le sait sans la charger. */
    fun isVideoThumbnail(url: String?) = url != null && YtParser.isVideoThumbnail(url)

    /** Hauteur de la pochette bord à bord, en dp ; null si elle doit rester en carte, par manque de place ou de netteté, ou par choix ([wanted]). */
    fun fullHeight(width: Float, controlsTop: Float, sharp: Boolean, wanted: Boolean = true): Float? {
        val height = minOf(width * 1.25f, controlsTop + 16f)
        return height.takeIf { wanted && sharp && width <= 600f && it >= width * 0.8f }
    }
}
