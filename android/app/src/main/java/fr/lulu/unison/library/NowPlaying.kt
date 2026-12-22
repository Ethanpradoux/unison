package fr.lulu.unison.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * D'où vient la file lancée sur ce téléphone (une playlist, un album…) et quels titres elle contenait : un titre
 * joué ensuite est rattaché à ce contexte s'il en fait partie. Gardé sur disque pour une file restaurée.
 */
class NowPlayingContext(private val file: File) {
    @Serializable
    private data class Stored(val key: String, val kind: String, val title: String, val subtitle: String, val thumbnail: String, val ids: List<String>, val chosen: String? = null)

    @Volatile private var context: PlayContext? = null
    @Volatile private var ids: Set<String> = emptySet()
    /** Titre touché pour lancer une file sans contexte : le seul qui a vraiment été « lancé seul ». */
    @Volatile private var chosen: String? = null
    @Volatile private var loaded = false

    private val _changes = MutableStateFlow(0)
    /** Avance à chaque file lancée : le lecteur relit alors [contextOf]. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Contexte du titre [trackId], s'il vient de la file lancée depuis un contexte ; [PlayContext.Queue] pour la
     * suite d'une file sans contexte ; null pour un titre lancé seul.
     */
    suspend fun contextOf(trackId: String): PlayContext? {
        if (!loaded) load()
        return context?.takeIf { trackId in ids && !(it.isMark && trackId == chosen) }
    }

    /**
     * Nouvelle file : [from] est null pour une file lancée sans contexte (recherche, titre seul, mix), et [chosen]
     * est alors le titre touché, s'il y en a un.
     */
    suspend fun set(from: PlayContext?, trackIds: Collection<String>, chosen: String? = null) {
        val ctx = from ?: PlayContext.Queue
        context = ctx
        this.chosen = chosen
        ids = trackIds.toHashSet()
        loaded = true
        _changes.update { it + 1 }
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(Json.encodeToString(Stored.serializer(), Stored(ctx.key, ctx.kind, ctx.title, ctx.subtitle, ctx.thumbnail, ids.toList(), chosen)))
                tmp.renameTo(file)
            }
        }
    }

    private suspend fun load() = withContext(Dispatchers.IO) {
        runCatching {
            if (loaded || !file.isFile) return@runCatching
            val s = Json { ignoreUnknownKeys = true }.decodeFromString(Stored.serializer(), file.readText())
            context = PlayContext(s.key, s.kind, s.title, s.subtitle, s.thumbnail)
            ids = s.ids.toHashSet()
            chosen = s.chosen
        }
        loaded = true
    }
}
