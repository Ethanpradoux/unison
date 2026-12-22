package fr.lulu.unison.youtube

import fr.lulu.unison.model.Track
import fr.lulu.unison.source.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pochette de l'album à la place de la miniature d'un clip, qui est large, petite et souvent floue en grand.
 * Seul l'affichage change : le titre lu, gardé ou partagé reste le clip. Sans version album sûre, la miniature reste.
 *
 * [search] cherche des titres (pas des vidéos) ; [preload] charge l'image avant qu'elle ne remplace la miniature, et dit si elle a pu.
 */
class AlbumCovers(private val search: suspend (String) -> List<Track>, private val preload: suspend (String) -> Boolean = { true }) {
    private val _found = MutableStateFlow<Map<String, String>>(emptyMap())
    private val none = mutableSetOf<String>()

    /** Pochettes trouvées, par identifiant de titre. */
    val found: StateFlow<Map<String, String>> = _found.asStateFlow()

    /** Cherche la pochette de [track] si c'est un clip. Une panne de réseau n'est pas retenue : on réessaiera. */
    suspend fun find(track: Track) {
        if (!YtParser.isVideoThumbnail(track.cover) || track.id in _found.value || track.id in none) return
        val title = songTitle(track)
        val songs = try {
            search("${TrackMatcher.baseTitle(title)} ${TrackMatcher.mainArtist(track.artist)}")
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val cover = pick(track, songs)
        if (cover == null) { none += track.id; return }
        if (preload(cover)) _found.update { it + (track.id to cover) }
    }

    companion object {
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

/** Image à montrer dans le lecteur pour [track]. */
fun Map<String, String>.coverOf(track: Track?): String? = track?.let { this[it.id] ?: it.cover }
