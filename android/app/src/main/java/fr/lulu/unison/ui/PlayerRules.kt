package fr.lulu.unison.ui

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.ContextKind
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import fr.lulu.unison.playback.Gapless
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.PlayerCovers
import fr.lulu.unison.youtube.YtParser
import java.text.Normalizer

/** D'où vient ce qu'on écoute, affiché en haut du lecteur. [label] est vide si on ne le sait pas. [place] ou [session] : ce qu'ouvre un toucher. */
data class PlayOrigin(val label: String = "", val place: PlayContext? = null, val session: Boolean = false)

/** [context] : l'endroit d'où le titre en cours a été lancé, s'il est connu. */
fun playOrigin(snap: SessionSnapshot, isHost: Boolean, context: PlayContext?): PlayOrigin = when {
    snap.shared -> PlayOrigin(if (isHost || snap.hostName.isBlank()) tr(R.string.your_session) else tr(R.string.s_session, snap.hostName), session = true)
    snap.anchor.item?.addedBy == QueueItem.AUTO -> PlayOrigin(tr(R.string.auto_radio))
    context != null && context.title.isNotBlank() -> PlayOrigin(tr(R.string.from, context.displayTitle), place = context.takeIf { it.kind in PAGES })
    else -> PlayOrigin()
}

private val PAGES = setOf(
    ContextKind.PLAYLIST, ContextKind.ALBUM, ContextKind.YT_PLAYLIST, ContextKind.ARTIST, ContextKind.FAVORITES, ContextKind.DOWNLOADS,
    ContextKind.SMART,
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

/** Pochette d'un titre dans la rangée du lecteur. [waiting] : on la cherche encore. */
data class ArtSlide(val id: String, val cover: String?, val waiting: Boolean = false)

/** Rangée de pochettes du lecteur : deux titres passés, celui en cours, deux à venir. Assez pour glisser vite sans tomber sur un vide. */
data class ArtSlides(val current: ArtSlide, val before: List<ArtSlide> = emptyList(), val after: List<ArtSlide> = emptyList()) {
    /** Pochette à [i] places du titre en cours : négatif à gauche, positif à droite. */
    fun at(i: Int): ArtSlide? = when {
        i == 0 -> current
        i > 0 -> after.getOrNull(i - 1)
        else -> before.getOrNull(-i - 1)
    }

    /** Place de [target] dans la rangée ; 0 s'il n'y est pas. */
    fun shift(target: String?): Int = if (target == null) 0 else (-REACH..REACH).firstOrNull { at(it)?.id == target } ?: 0

    /** Les pochettes et leur place, sans doublon. [restart] : à gauche, celle du titre en cours. */
    fun placed(restart: Boolean): List<Pair<Int, ArtSlide>> =
        listOf(0, 1, -1, 2, -2).mapNotNull { i ->
            (if (i == -1 && restart) current.copy(id = "relance") else at(i))?.let { i to it }
        }.distinctBy { it.second.id }

    companion object {
        private const val REACH = 2

        fun of(s: SessionSnapshot, covers: PlayerCovers): ArtSlides? =
            row(s) { ArtSlide(it.uid, covers.of(it.track), covers.waiting(it.track)) }?.let { (current, after, before) -> ArtSlides(current.single(), before, after) }

        /** Titres de la rangée, dans l'ordre où leur pochette presse : en cours, à venir, passés. */
        fun tracks(s: SessionSnapshot): List<Track> = row(s) { it.track }?.toList().orEmpty().flatten().distinctBy { it.id }

        /** En cours, à venir, passés : du plus proche au plus lointain. */
        private fun <T> row(s: SessionSnapshot, map: (QueueItem) -> T): Triple<List<T>, List<T>, List<T>>? {
            val current = s.anchor.item ?: return null
            val next = if (Gapless.canSkip(s)) Gapless.afterSkip(s) else null
            val second = s.queue.getOrNull(1)?.takeIf { next?.uid == s.queue.first().uid }
            return Triple(listOf(map(current)), listOfNotNull(next, second).map(map), s.history.takeLast(REACH).reversed().map(map))
        }
    }
}

/** Sens d'un glissement : 1 vers le titre suivant, -1 vers le précédent, 0 si le geste est trop court. */
object Swipe {
    private const val FLING = 1_100f

    /** Vitesse en px/s : celle [measured], ou la moyenne du geste s'il a eu trop peu de points pour la mesurer. */
    fun velocity(measured: Float, dragged: Float, durationMs: Long): Float =
        if (measured == 0f && durationMs in 1..200) dragged * 1000 / durationMs else measured

    /** [dragged] : chemin du doigt depuis qu'il s'est posé, même si la pochette bougeait encore. */
    fun direction(dragged: Float, velocity: Float, width: Float): Int = when {
        dragged < 0 && (dragged < -width * 0.28f || velocity < -FLING) -> 1
        dragged > 0 && (dragged > width * 0.28f || velocity > FLING) -> -1
        else -> 0
    }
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
