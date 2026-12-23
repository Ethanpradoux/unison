package fr.lulu.unison.importer

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr

/** Une playlist (ou un profil) d'un autre service, reconnue dans un lien collé ou partagé. */
sealed interface ImportLink {
    data class YouTubePlaylist(val id: String) : ImportLink
    data class DeezerPlaylist(val id: Long) : ImportLink
    data class DeezerProfile(val id: Long) : ImportLink
    /** Lien court de l'app Deezer : il faut le suivre pour savoir ce qu'il ouvre. */
    data class DeezerShort(val url: String) : ImportLink

    companion object {
        private val youTube = Regex("""(?:music\.|www\.|m\.)?youtube\.com/(?:playlist|watch)\?(?:[^\s#]*&)?list=([A-Za-z0-9_-]{2,})""")
        private val deezerPlaylist = Regex("""(?<![\w.-])(?:www\.)?deezer\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?playlist/(\d{1,18})""", RegexOption.IGNORE_CASE)
        private val deezerProfile = Regex("""(?<![\w.-])(?:www\.)?deezer\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?profile/(\d{1,18})""", RegexOption.IGNORE_CASE)
        private val deezerShort = Regex("""(?<![\w.-])(link\.deezer\.com/s/[A-Za-z0-9_-]+|deezer\.page\.link/[A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)

        fun parse(text: String): ImportLink? {
            youTube.find(text)?.let { return YouTubePlaylist(it.groupValues[1]) }
            deezerPlaylist.find(text)?.let { m -> return DeezerPlaylist(m.groupValues[1].toLong()) }
            deezerProfile.find(text)?.let { m -> return DeezerProfile(m.groupValues[1].toLong()) }
            deezerShort.find(text)?.let { return DeezerShort("https://" + it.groupValues[1]) }
            return null
        }
    }
}

/** Une playlist proposée à l'import, avant d'en lire les titres. */
data class RemoteList(
    val id: String,
    val title: String,
    val detail: String,
    val cover: String,
    /** Les titres aimés rejoignent les favoris au lieu de créer une playlist. */
    val liked: Boolean = false,
)

/** Échec à expliquer tel quel à l'utilisateur. */
class ImportException(message: String) : Exception(message)

/** Deux playlists du même nom dans un même import restent séparées : « Été », « Été (2) ». */
fun uniqueNames(names: List<String>): List<String> {
    val used = HashSet<String>()
    return names.map { raw ->
        val base = raw.trim().take(MAX_NAME).trim().ifBlank { tr(R.string.import_name) }
        var name = base
        var n = 2
        while (!used.add(name)) {
            val suffix = " (${n++})"
            name = base.take(MAX_NAME - suffix.length) + suffix
        }
        name
    }
}

private const val MAX_NAME = 60
