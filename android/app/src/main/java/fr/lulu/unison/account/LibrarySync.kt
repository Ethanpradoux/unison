package fr.lulu.unison.account

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.Track
import fr.lulu.unison.wrapped.PlayEventRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.UUID

data class SyncUi(
    val busy: Boolean = false,
    /** Dernière synchro réussie, en millisecondes ; 0 si pas encore. */
    val lastAt: Long = 0,
    val error: String? = null,
    /** Ce téléphone garde la bibliothèque d'un autre compte : on attend de savoir quoi en faire (voir [LibrarySync.adopt]). */
    val otherAccount: Boolean = false,
    /** Playlists que le serveur n'accepte pas (trop longues, ou trop nombreuses) : le reste est synchronisé. */
    val refused: List<String> = emptyList(),
)

/** Synchro de la bibliothèque avec le compte Unison : historique d'écoute, favoris et playlists. */
class LibrarySync(
    private val file: File,
    private val account: Account,
    private val store: SyncStore,
    private val http: OkHttpClient,
    private val deviceId: String,
    private val restUrl: String = "${Backend.URL}/rest/v1",
    private val key: String = Backend.KEY,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Ce qu'on retient d'une synchro à l'autre, pour un compte donné. */
    @Serializable
    private data class State(
        val userId: String = "",
        val favorites: Set<String> = emptySet(),
        val playlists: Map<String, LibraryMerge.Linked> = emptyMap(),
        /** Pour chaque appareil, le dernier rang d'écoute envoyé. */
        val pushed: Map<String, Long> = emptyMap(),
        /**
         * Dates serveur des écoutes reçues. On repart de l'avant-dernière : une écoute enregistrée pendant la synchro
         * précédente n'est pas perdue, et les doublons sont ignorés.
         */
        val cursor: String = "",
        val previousCursor: String = "",
        /** L'historique a été effacé ici : il reste à l'effacer du compte. */
        val clearPlays: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _ui = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = _ui.asStateFlow()

    /** Appelé après une synchro qui a envoyé des favoris ou des playlists, pour prévenir les autres appareils. */
    @Volatile var onSent: (() -> Unit)? = null

    /** Ce que la dernière synchro réussie a vu du compte : (compte, marques, heure de la dernière relecture complète). */
    private var seen: Triple<String, SyncGate.Marks, Long>? = null

    /** Des favoris ou des playlists sont partis pendant la synchro en cours. */
    private var sent = false

    /** Les playlists refusées par le serveur à la dernière lecture des playlists. */
    private var refused = emptyList<String>()

    /**
     * Une synchro ; sans effet si l'on n'est pas connecté. Les écoutes faites ici partent toujours ; le reste n'est
     * relu que s'il a changé sur le compte ou ici. Renvoie vrai si elle a réussi.
     */
    suspend fun run(): Boolean = lock.withLock {
        val user = account.session.value?.userId ?: return@withLock false
        // La dernière synchro était celle d'un autre compte : rien ne part avant que l'utilisateur ait choisi.
        val stored = withContext(Dispatchers.IO) { readState() }
        if (stored != null && stored.userId.isNotEmpty() && stored.userId != user) {
            _ui.value = SyncUi(otherAccount = true)
            return@withLock false
        }
        _ui.update { it.copy(busy = true) }
        try {
            sent = false
            withContext(Dispatchers.IO) { sync(user) }
            _ui.value = SyncUi(lastAt = now(), refused = refused)
            if (sent) onSent?.invoke()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(error = if (e is IOException) tr(R.string.cant_reach_the_server_check_your) else e.message) }
            false
        } finally {
            _ui.update { it.copy(busy = false) }
        }
    }

    /**
     * Réponse à [SyncUi.otherAccount] : [keepHere] ajoute la bibliothèque de ce téléphone au compte connecté ; sinon
     * favoris, playlists et historique d'ici sont effacés avant de recevoir ceux du compte.
     */
    suspend fun adopt(keepHere: Boolean) {
        lock.withLock {
            val user = account.session.value?.userId ?: return
            withContext(Dispatchers.IO) {
                if (!keepHere) {
                    // D'abord oublier ce qui reliait ce téléphone à l'autre compte : si l'effacement s'arrête au milieu,
                    // y revenir ne prend pas ces absences pour des suppressions à lui envoyer.
                    readState()?.userId?.takeIf { it.isNotEmpty() && it != user }?.let { writeState(State(userId = it)) }
                    store.favorites().forEach { store.removeFavorite(it.first.id) }
                    store.playlists().forEach { store.deletePlaylist(it.pid) }
                    store.clearPlays()
                }
                writeState(State(userId = user))
            }
            _ui.value = SyncUi()
        }
        run()
    }

    /**
     * L'historique vient d'être effacé ici : il l'est aussi du compte, tout de suite ou à la prochaine synchro. Si ce
     * téléphone garde la bibliothèque d'un autre compte, rien ne part : effacer ne répond pas à [SyncUi.otherAccount].
     */
    suspend fun forgetPlays() {
        lock.withLock {
            val user = account.session.value?.userId ?: return
            withContext(Dispatchers.IO) {
                val state = readState() ?: State()
                if (state.userId.isEmpty() || state.userId == user) writeState(state.copy(userId = user, clearPlays = true))
            }
        }
        run()
    }

    private fun readState(): State? = runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull()

    private fun writeState(state: State) = file.writeText(json.encodeToString(State.serializer(), state))

    // --- Reprise de lecture ---

    /** Dit au compte ce que joue cet appareil (l'heure est mise par le serveur). Renvoie vrai si c'est enregistré. */
    suspend fun publishPlayback(playing: Resume.Playing, deviceName: String): Boolean = withContext(Dispatchers.IO) {
        val token = account.accessToken() ?: return@withContext false
        runCatching {
            val t = playing.track
            val short = t.copy(title = t.title.take(300), artist = t.artist.take(300), album = t.album.take(300), cover = t.cover.take(600))
            upsert(token, "playback_state", "user_id", "merge-duplicates", listOf(buildJsonObject {
                put("device", deviceId); put("device_name", deviceName.take(64)); put("track", short.toPlaylistJson())
                put("position_ms", playing.positionMs.coerceAtLeast(0)); put("playing", playing.playing); put("changed_at", now())
            }))
        }.isSuccess
    }

    /**
     * Ce qu'un autre appareil du compte écoute, ou écoutait il y a peu ; null hors ligne ou pas connecté. L'âge de la
     * ligne vient du serveur (`my_playback`), pour qu'une horloge décalée ici ne fausse pas la position ; sans la
     * migration, on lit la table.
     */
    suspend fun remotePlayback(): Resume.Offer? = withContext(Dispatchers.IO) {
        val token = account.accessToken() ?: return@withContext null
        runCatching {
            val at = now()
            val r = rpc(token, "my_playback")?.let { it as? JsonObject ?: return@runCatching null }
                ?: get(token, "playback_state", listOf("select" to "*")).firstOrNull()
                ?: return@runCatching null
            val o = r["track"]!!.jsonObject
            val track = o.toTrack(o.string("id"), o.long("durationMs"))
            val age = runCatching { r["age_ms"]?.jsonPrimitive?.longOrNull }.getOrNull()
            val changedAt = if (age != null) at - age else r.long("changed_at")
            val remote = Resume.Remote(r.string("device"), r.string("device_name"), track, r.long("position_ms"), r.flag("playing"), changedAt)
            Resume.offer(remote, deviceId, at)
        }.getOrNull()
    }

    /** Appelle une fonction du serveur sans argument ; null si elle n'existe pas encore (migration pas appliquée). */
    private fun rpc(token: String, name: String): JsonElement? = runCatching {
        val request = request(token, "rpc/$name", emptyList()).post("{}".toRequestBody("application/json".toMediaType())).build()
        json.parseToJsonElement(execute(request, name))
    }.getOrNull()

    private suspend fun sync(user: String) {
        val token = account.accessToken() ?: throw IOException("pas de jeton")
        var state = readState()?.takeIf { it.userId == user } ?: State(userId = user)
        // Chaque partie est enregistrée dès qu'elle a réussi.
        fun save(next: State) { state = next; writeState(next) }
        if (state.clearPlays) {
            execute(request(token, "play_events", listOf("user_id" to "eq.$user")).delete().build(), "play_events")
            save(state.copy(clearPlays = false))
        }
        save(pushPlays(token, state))
        val t = now()
        val marks = marks(token)
        val before = seen?.takeIf { it.first == user }
        val due = SyncGate.due(before?.let { it.second to it.third }, marks, t)
        if (due.plays) save(pullPlays(token, state))
        if (due.favorites || store.favorites().mapTo(HashSet()) { it.first.id } != state.favorites) save(syncFavorites(token, state))
        if (due.playlists || !playlistsUnchanged(state)) syncPlaylists(token, state, ::save)
        // Ce qu'on vient d'envoyer déplace les marques : la prochaine fois, cette partie sera relue une fois de plus.
        seen = marks?.let { Triple(user, it, if (before != null && due != SyncGate.Parts(true, true, true)) before.third else t) }
    }

    private suspend fun playlistsUnchanged(state: State): Boolean =
        LibraryMerge.playlistsUnchanged(store.playlists().associate { it.pid to signature(it.name, it.tracks) }, state.playlists)

    /** Les marques du compte, ou null si le serveur ne les donne pas (migration pas encore appliquée). */
    private fun marks(token: String): SyncGate.Marks? = runCatching {
        val o = rpc(token, "sync_marks")!!.jsonObject
        SyncGate.Marks(o.stringOrNull("favorites"), o.stringOrNull("playlists"), o.stringOrNull("play_events"))
    }.getOrNull()

    private fun JsonObject.stringOrNull(name: String) = runCatching { this[name]?.jsonPrimitive?.contentOrNull }.getOrNull()

    // --- Écoutes ---

    private suspend fun pushPlays(token: String, state: State): State {
        val pushed = state.pushed.toMutableMap()
        for ((device, max) in store.playsHave()) {
            var from = pushed[device] ?: 0
            while (from < max) {
                val rows = store.playsAfter(device, from, CHUNK)
                if (rows.isEmpty()) break
                val valid = rows.filter { it.trackId.length in 1..128 && it.playedAt > 0 && it.device.matches(DEVICE) }
                upsert(token, "play_events", "user_id,device,seq", "ignore-duplicates", valid.map { it.toJson() })
                from = rows.last().seq
                pushed[device] = from
            }
        }
        return state.copy(pushed = pushed)
    }

    private suspend fun pullPlays(token: String, state: State): State {
        val pushed = state.pushed.toMutableMap()
        var newest = state.cursor
        var offset = 0
        while (true) {
            val query = mutableListOf(
                "select" to "*", "device" to "neq.$deviceId", "order" to "synced_at,device,seq",
                "limit" to "$PAGE", "offset" to "$offset",
            )
            if (state.previousCursor.isNotEmpty()) query += "synced_at" to "gte.${state.previousCursor}"
            val rows = get(token, "play_events", query)
            store.mergePlays(rows.map {
                PlayEventRow(
                    trackId = it.string("track_id"), title = it.string("title"), artist = it.string("artist"),
                    album = it.string("album"), cover = it.string("cover"), durationMs = it.long("duration_ms"),
                    playedAt = it.long("played_at"), device = it.string("device"), seq = it.long("seq"),
                )
            })
            rows.lastOrNull()?.let { newest = it.string("synced_at") }
            // Ce qui vient du compte n'a pas à y repartir.
            for (r in rows) pushed.merge(r.string("device"), r.long("seq"), ::maxOf)
            if (rows.size < PAGE) break
            offset += PAGE
        }
        return state.copy(cursor = newest, previousCursor = state.cursor, pushed = pushed)
    }

    private fun PlayEventRow.toJson() = buildJsonObject {
        put("device", device); put("seq", seq); put("track_id", trackId); put("title", title.take(300))
        put("artist", artist.take(300)); put("album", album.take(300)); put("cover", SyncGate.sharedCover(cover).take(600))
        put("duration_ms", durationMs.coerceIn(0, MAX_DURATION)); put("played_at", playedAt)
    }

    // --- Favoris ---

    private suspend fun syncFavorites(token: String, state: State): State {
        val remote = getAll(token, "favorites", "track_id").associateBy { it.string("track_id") }
        val local = store.favorites().associateBy { it.first.id }
        val plan = LibraryMerge.favorites(local.keys, state.favorites, remote.mapValues { !it.value.flag("deleted") })
        val t = now()
        val rows = plan.push.mapNotNull { (id, deleted) ->
            val (track, addedAt) = local[id]
                ?: remote[id]?.let { it.toTrack(it.string("track_id"), it.long("duration_ms")) to it.long("added_at") }
                ?: return@mapNotNull null
            buildJsonObject {
                put("track_id", track.id); put("title", track.title.take(300)); put("artist", track.artist.take(300))
                put("album", track.album.take(300)); put("cover", SyncGate.sharedCover(track.cover).take(600))
                put("duration_ms", track.durationMs.coerceIn(0, MAX_DURATION)); put("explicit", track.explicit)
                put("added_at", addedAt); put("deleted", deleted)
                put("changed_at", LibraryMerge.changedAt(t, remote[id]?.long("changed_at")))
            }
        }
        upsert(token, "favorites", "user_id,track_id", "merge-duplicates", rows)
        if (rows.isNotEmpty()) sent = true
        for (id in plan.add) remote[id]?.let { store.putFavorite(it.toTrack(id, it.long("duration_ms")), it.long("added_at")) }
        plan.remove.forEach { store.removeFavorite(it) }
        return state.copy(favorites = plan.base)
    }

    // --- Playlists ---

    private suspend fun syncPlaylists(token: String, start: State, save: (State) -> Unit) {
        val rows = getAll(token, "playlists", "id")
        val byId = rows.associateBy { it.string("id") }
        val remote = rows.map {
            LibraryMerge.Remote(it.string("id"), signature(it.string("name"), it.tracks()), it.flag("deleted"), it.long("changed_at"))
        }
        val local = store.playlists().associateBy { it.pid }
        val actions = LibraryMerge.playlists(local.mapValues { signature(it.value.name, it.value.tracks) }, start.playlists, remote) {
            UUID.randomUUID().toString()
        }
        val links = start.playlists.toMutableMap()
        val t = now()

        suspend fun write(id: String, pid: Long?) {
            val r = byId.getValue(id)
            val name = r.string("name")
            val tracks = r.tracks()
            val written = store.writePlaylist(pid, name, r.long("created_at"), tracks)
            links[id] = LibraryMerge.Linked(written, signature(name, tracks), r.long("changed_at"))
        }

        refused = emptyList()
        for (action in actions) {
            when (action) {
                is LibraryMerge.Action.Push -> {
                    val p = local.getValue(action.pid)
                    val at = LibraryMerge.changedAt(t, byId[action.id]?.long("changed_at"))
                    if (!pushPlaylist(token, action.id, p.name, p.createdAt, p.tracks, at)) {
                        refused += p.name
                        continue
                    }
                    links[action.id] = LibraryMerge.Linked(p.pid, signature(p.name, p.tracks), at)
                    sent = true
                }
                is LibraryMerge.Action.Merge -> {
                    val p = local.getValue(action.pid)
                    val r = byId.getValue(action.id)
                    val remoteTracks = r.tracks()
                    val (name, ids) = LibraryMerge.mergePlaylist(
                        LibraryMerge.unsign(links.getValue(action.id).signature),
                        p.name to p.tracks.map { it.id },
                        r.string("name") to remoteTracks.map { it.id },
                    )
                    val known = (p.tracks + remoteTracks).associateBy { it.id }
                    val tracks = ids.mapNotNull { known[it] }
                    val at = LibraryMerge.changedAt(t, r.long("changed_at"))
                    store.writePlaylist(p.pid, name, p.createdAt, tracks)
                    if (!pushPlaylist(token, action.id, name, p.createdAt, tracks, at)) {
                        refused += name
                        continue
                    }
                    links[action.id] = LibraryMerge.Linked(p.pid, signature(name, tracks), at)
                    sent = true
                }
                is LibraryMerge.Action.PushDeleted -> {
                    val r = byId.getValue(action.id)
                    upsert(token, "playlists", "user_id,id", "merge-duplicates", listOf(buildJsonObject {
                        put("id", action.id); put("name", r.string("name")); put("tracks", JsonArray(emptyList()))
                        put("created_at", r.long("created_at")); put("deleted", true)
                        put("changed_at", LibraryMerge.changedAt(t, r.long("changed_at")))
                    }))
                    links.remove(action.id)
                    sent = true
                }
                is LibraryMerge.Action.Replace -> write(action.id, action.pid)
                is LibraryMerge.Action.Create -> write(action.id, null)
                is LibraryMerge.Action.DeleteLocal -> {
                    store.deletePlaylist(action.pid)
                    links.values.removeAll { it.pid == action.pid }
                }
                is LibraryMerge.Action.Link -> {
                    val r = byId.getValue(action.id)
                    links[action.id] = LibraryMerge.Linked(action.pid, signature(r.string("name"), r.tracks()), r.long("changed_at"))
                }
            }
            save(start.copy(playlists = links.toMap()))
        }
        // Les liens vers des playlists supprimées des deux côtés ne servent plus.
        links.entries.removeAll { (id, l) -> l.pid !in local && byId[id]?.flag("deleted") == true }
        save(start.copy(playlists = links.toMap()))
    }

    /** Envoie une playlist ; faux si le serveur refuse son contenu, ce qui ne doit pas bloquer les autres. */
    private fun pushPlaylist(token: String, id: String, name: String, createdAt: Long, tracks: List<Track>, changedAt: Long): Boolean = try {
        upsert(token, "playlists", "user_id,id", "merge-duplicates", listOf(buildJsonObject {
            put("id", id); put("name", name.take(300))
            put("tracks", buildJsonArray { tracks.forEach { add(it.toPlaylistJson()) } })
            put("created_at", createdAt); put("deleted", false); put("changed_at", changedAt)
        }))
        true
    } catch (e: Refused) {
        // Contrainte de la table non respectée, ou quota atteint.
        if (e.code !in setOf(400, 413, 422)) throw e
        false
    }

    /** Ce qui fait qu'une playlist a changé : son nom, ses titres et leur ordre. */
    private fun signature(name: String, tracks: List<Track>) = (listOf(name.take(300)) + tracks.map { it.id }).joinToString("\n")

    private fun Track.toPlaylistJson() = buildJsonObject {
        put("id", id); put("title", title); put("artist", artist); put("album", album); put("cover", SyncGate.sharedCover(cover))
        put("durationMs", durationMs); put("explicit", explicit)
    }

    /** Les titres d'une playlist du serveur ; une entrée illisible est ignorée. */
    private fun JsonObject.tracks(): List<Track> = runCatching { this["tracks"]!!.jsonArray }.getOrNull().orEmpty().mapNotNull {
        val o = it as? JsonObject ?: return@mapNotNull null
        val id = o.string("id").ifEmpty { return@mapNotNull null }
        o.toTrack(id, o.long("durationMs"))
    }

    private fun JsonObject.toTrack(id: String, durationMs: Long) =
        Track(id, string("title"), string("artist"), string("album"), string("cover"), durationMs, flag("explicit"))

    private fun JsonObject.string(name: String) = (this[name] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
    private fun JsonObject.long(name: String) = runCatching { this[name]?.jsonPrimitive?.longOrNull }.getOrNull() ?: 0L
    private fun JsonObject.flag(name: String) = runCatching { this[name]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false

    // --- Requêtes ---

    private fun request(token: String, table: String, query: List<Pair<String, String>>): Request.Builder {
        val url = "$restUrl/$table".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return Request.Builder().url(url).header("apikey", key).header("Authorization", "Bearer $token")
    }

    private fun execute(request: Request, table: String): String = http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw Refused(table, response.code)
        response.body?.string().orEmpty()
    }

    private fun get(token: String, table: String, query: List<Pair<String, String>>): List<JsonObject> =
        json.parseToJsonElement(execute(request(token, table, query).build(), table)).jsonArray.map { it.jsonObject }

    private fun getAll(token: String, table: String, order: String): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        while (true) {
            val page = get(token, table, listOf("select" to "*", "order" to order, "limit" to "$PAGE", "offset" to "${all.size}"))
            all += page
            if (page.size < PAGE) return all
        }
    }

    private fun upsert(token: String, table: String, conflict: String, resolution: String, rows: List<JsonObject>) {
        for (chunk in rows.chunked(CHUNK)) {
            val body = JsonArray(chunk).toString().toRequestBody("application/json".toMediaType())
            execute(
                request(token, table, listOf("on_conflict" to conflict)).header("Prefer", "resolution=$resolution,return=minimal").post(body).build(),
                table,
            )
        }
    }

    private class Refused(table: String, val code: Int) : IllegalStateException(tr(R.string.the_server_refused_the_sync_error, table, code))

    private companion object {
        const val PAGE = 1000
        const val CHUNK = 500
        const val MAX_DURATION = 86_400_000L
        val DEVICE = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
