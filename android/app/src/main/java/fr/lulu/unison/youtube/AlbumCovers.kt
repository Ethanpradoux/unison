package fr.lulu.unison.youtube

import fr.lulu.unison.model.Track
import fr.lulu.unison.source.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pochette de l'album à la place de la miniature d'un clip, qui est large, petite et souvent floue en grand.
 * Seul l'affichage change : le titre lu, gardé ou partagé reste le clip. Sans version album sûre, la miniature reste.
 *
 * [search] cherche des titres (pas des vidéos) ; [preload] charge l'image avant qu'elle ne remplace la miniature, et dit si elle a pu.
 * Tant que la recherche dure, rien n'est montré : une image qui en remplace une autre se remarque plus qu'une courte attente.
 */
class AlbumCovers(private val search: suspend (String) -> List<Track>, private val preload: suspend (String) -> Boolean = { true }) {
    private val _shown = MutableStateFlow(PlayerCovers())
    private val none = mutableSetOf<String>()

    val shown: StateFlow<PlayerCovers> = _shown.asStateFlow()

    /** Montre [tracks] avec leur miniature, sans attendre de recherche : hors ligne, il n'y en aura pas. */
    fun settle(tracks: List<Track>) = _shown.update { it.copy(settled = it.settled + tracks.map(Track::id)) }

    /** Cherche la pochette de [track] si c'est un clip. Une panne de réseau n'est pas retenue : on réessaiera. */
    suspend fun find(track: Track) = coroutineScope {
        if (!YtParser.isVideoThumbnail(track.cover) || track.id in _shown.value.albums || track.id in none) return@coroutineScope
        // Réseau lent : la miniature finit par s'afficher, la recherche continue.
        val patience = launch { delay(PATIENCE_MS); settle(listOf(track)) }
        val cover = album(track)
        patience.cancel()
        if (cover == null) settle(listOf(track)) else _shown.update { it.copy(albums = it.albums + (track.id to cover)) }
    }

    /** Pochette trouvée et chargée ; null s'il n'y en a pas ou si le réseau a lâché. */
    private suspend fun album(track: Track): String? {
        val title = songTitle(track)
        val songs = try {
            search("${TrackMatcher.baseTitle(title)} ${TrackMatcher.mainArtist(track.artist)}")
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val cover = pick(track, songs)
        if (cover == null) none += track.id
        return cover?.takeIf { preload(it) }
    }

    companion object {
        const val PATIENCE_MS = 4_000L

        /** Pochette du même titre par le même artiste. Un clip a souvent une intro ou une fin en plus : sa durée ne compte pas. */
        fun pick(clip: Track, songs: List<Track>): String? {
            if (clip.artist.isBlank()) return null
            val covers = songs.filter { it.artist.isNotBlank() && it.cover.isNotBlank() && !YtParser.isVideoThumbnail(it.cover) }
            return TrackMatcher.best(TrackMatcher.Candidate(songTitle(clip), clip.artist, 0), covers) {
                TrackMatcher.Candidate(it.title, it.artist, 0)
            }?.cover
        }

        /** Certaines chaînes écrivent « Artiste - Titre ». */
        private fun songTitle(t: Track): String {
            val (before, after) = t.title.split(" - ", limit = 2).takeIf { it.size == 2 } ?: return t.title
            val artist = TrackMatcher.normalize(before)
            return if (artist == TrackMatcher.normalize(t.artist) || artist == TrackMatcher.normalize(TrackMatcher.mainArtist(t.artist))) after else t.title
        }
    }
}

/** Images du lecteur : pochettes d'album trouvées ([albums]), et clips qui gardent leur miniature ([settled]), par identifiant de titre. */
data class PlayerCovers(val albums: Map<String, String> = emptyMap(), val settled: Set<String> = emptySet()) {
    /** La pochette de [track] est encore cherchée : ne pas montrer la miniature du clip en attendant. */
    fun waiting(track: Track?): Boolean =
        track != null && YtParser.isVideoThumbnail(track.cover) && track.id !in albums && track.id !in settled

    /** Image à montrer pour [track] ; null s'il n'y en a pas, ou pas encore. */
    fun of(track: Track?): String? = track?.let { albums[it.id] ?: it.cover.takeUnless { _ -> waiting(it) } }
}
