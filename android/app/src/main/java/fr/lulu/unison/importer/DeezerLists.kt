package fr.lulu.unison.importer

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trackCountLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Playlists publiques de Deezer, lues par son API ouverte, sans compte ni clé. Seuls les noms des titres sont
 * lus : la musique, elle, est cherchée sur YouTube Music comme pour un fichier CSV.
 */
class DeezerLists(
    http: OkHttpClient,
    private val api: HttpUrl = "https://api.deezer.com/".toHttpUrl(),
    private val retryDelayMs: Long = 5_000,
) {
    private val http = http.newBuilder().followRedirects(false).build()

    /** Ce qu'ouvre un lien court ; null si ce n'est ni une playlist ni un profil. */
    suspend fun resolve(short: ImportLink.DeezerShort): ImportLink? {
        var url = short.url.toHttpUrl()
        repeat(MAX_HOPS) {
            val next = runInterruptible(Dispatchers.IO) {
                http.newCall(Request.Builder().url(url).build()).execute().use { r -> r.header("Location")?.let(url::resolve) }
            } ?: return null
            when (val link = ImportLink.parse(next.toString())) {
                null, is ImportLink.DeezerShort -> Unit
                else -> return link
            }
            if (!next.isHttps || !(next.host.endsWith(".deezer.com") || next.host == "deezer.page.link")) return null
            url = next
        }
        return null
    }

    suspend fun playlist(id: Long): RemoteList = get("playlist/$id", PlaylistDto.serializer(), "limit" to "1").toList()

    /** Le nom d'un profil public et ses playlists, coups de cœur en tête. */
    suspend fun profile(id: Long): Pair<String, List<RemoteList>> {
        val name = get("user/$id", UserDto.serializer()).name
        val lists = pages("user/$id/playlists", PlaylistsDto.serializer(), 100) { it.data to it.total }
        return name to lists.filter { it.count > 0 }.map { it.toList() }.sortedByDescending { it.liked }
    }

    /** Tous les titres de [list], prêts à être cherchés. */
    suspend fun songs(list: RemoteList, target: ImportTarget, firstLine: Int = 1): List<ImportEntry.Song> =
        pages("playlist/${list.id}/tracks", TracksDto.serializer(), 1_000) { it.data to it.total }
            .filter { it.title.isNotBlank() }
            .mapIndexed { i, t -> ImportEntry.Song(firstLine + i, t.title, t.artist.name, t.album.title, t.duration * 1_000, target) }

    private suspend fun <D, T> pages(path: String, dto: DeserializationStrategy<D>, size: Int, read: (D) -> Pair<List<T>, Int>): List<T> {
        val out = mutableListOf<T>()
        while (true) {
            val (items, total) = read(get(path, dto, "limit" to "$size", "index" to "${out.size}"))
            out += items
            if (items.isEmpty() || out.size >= total) return out
        }
    }

    private suspend fun <D> get(path: String, dto: DeserializationStrategy<D>, vararg query: Pair<String, String>): D {
        val url = api.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        for (attempt in 0..RETRIES) {
            val root = runInterruptible(Dispatchers.IO) {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Deezer : ${r.code}")
                    json.parseToJsonElement(r.body.string()).jsonObject
                }
            }
            val error = (root["error"] as? JsonObject)?.let { json.decodeFromJsonElement(ErrorDto.serializer(), it) }
                ?: return json.decodeFromJsonElement(dto, root)
            // Trop de demandes en quelques secondes : Deezer répond de nouveau un peu plus tard.
            if (error.code != QUOTA) throw ImportException(tr(R.string.deezer_doesnt_give_access_to_this_page))
            if (attempt < RETRIES) delay(retryDelayMs)
        }
        throw IOException("Deezer : trop de demandes")
    }

    private fun PlaylistDto.toList() = RemoteList("$id", title, trackCountLabel(count), cover.orEmpty(), liked)

    @Serializable private data class ErrorDto(val code: Int = 0)
    @Serializable private data class UserDto(val name: String = "")
    @Serializable private data class PlaylistDto(
        val id: Long,
        val title: String = "",
        @SerialName("nb_tracks") val count: Int = 0,
        @SerialName("picture_medium") val cover: String? = null,
        @SerialName("is_loved_track") val liked: Boolean = false,
    )
    @Serializable private data class PlaylistsDto(val data: List<PlaylistDto> = emptyList(), val total: Int = 0)
    @Serializable private data class NameDto(val name: String = "")
    @Serializable private data class TitleDto(val title: String = "")
    @Serializable private data class TrackDto(
        val title: String = "",
        val duration: Long = 0,
        val artist: NameDto = NameDto(),
        val album: TitleDto = TitleDto(),
    )
    @Serializable private data class TracksDto(val data: List<TrackDto> = emptyList(), val total: Int = 0)

    private companion object {
        const val QUOTA = 4
        const val RETRIES = 2
        const val MAX_HOPS = 5
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
