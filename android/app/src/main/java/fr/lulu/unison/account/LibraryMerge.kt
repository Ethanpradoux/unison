package fr.lulu.unison.account

import kotlinx.serialization.Serializable

/**
 * Décide quoi faire en comparant trois états : ce qu'il y a ici, ce qu'il y avait à la dernière synchro (la « base »),
 * et ce que dit le serveur. Ce qui a changé ici depuis la base l'emporte ; le reste suit le serveur.
 * Même logique que `merge.rs` dans l'app PC.
 */
object LibraryMerge {
    data class FavoritePlan(
        /** À envoyer : (titre, retiré). */
        val push: List<Pair<String, Boolean>>,
        val add: List<String>,
        val remove: List<String>,
        /** La base à retenir une fois le plan appliqué. */
        val base: Set<String>,
    )

    /** [remote] associe à chaque titre connu du serveur le fait qu'il soit encore un favori. */
    fun favorites(local: Set<String>, base: Set<String>, remote: Map<String, Boolean>): FavoritePlan {
        val push = mutableListOf<Pair<String, Boolean>>()
        val add = mutableListOf<String>()
        val remove = mutableListOf<String>()
        val kept = mutableSetOf<String>()
        for (id in (local + base + remote.keys).sorted()) {
            val here = id in local
            val there = remote[id]
            val keep = if (here != (id in base)) {
                if ((there != null && there != here) || (there == null && here)) push += id to !here
                here
            } else when {
                there == true && !here -> { add += id; true }
                there == false && here -> { remove += id; false }
                there == null && here -> { push += id to false; true }
                else -> here
            }
            if (keep) kept += id
        }
        return FavoritePlan(push, add, remove, kept)
    }

    /** Ce qu'on retient d'une playlist déjà synchronisée. */
    @Serializable
    data class Linked(val pid: Long, val signature: String, val changedAt: Long)

    data class Remote(val id: String, val signature: String, val deleted: Boolean, val changedAt: Long)

    sealed interface Action {
        /** Envoyer la playlist locale [pid] sous l'identifiant [id]. */
        data class Push(val id: String, val pid: Long) : Action
        /** Dire au serveur qu'elle a été supprimée ici. */
        data class PushDeleted(val id: String) : Action
        /** Remplacer la playlist locale par celle du serveur. */
        data class Replace(val id: String, val pid: Long) : Action
        /** Modifiée des deux côtés depuis la dernière synchro : fusionner ([mergePlaylist]), l'écrire ici et l'envoyer. */
        data class Merge(val id: String, val pid: Long) : Action
        /** Créer ici une playlist venue du serveur. */
        data class Create(val id: String) : Action
        data class DeleteLocal(val pid: Long) : Action
        /** La même playlist existe des deux côtés sans avoir encore été reliée. */
        data class Link(val id: String, val pid: Long) : Action
    }

    /** [local] associe à chaque playlist locale sa signature (nom et titres). */
    fun playlists(local: Map<Long, String>, base: Map<String, Linked>, remote: List<Remote>, newId: () -> String): List<Action> {
        val byId = remote.associateBy { it.id }
        val actions = mutableListOf<Action>()
        for ((id, linked) in base) {
            val there = byId[id]
            val signature = local[linked.pid]
            when {
                signature == null -> if (there != null && !there.deleted) actions += Action.PushDeleted(id)
                signature != linked.signature -> actions +=
                    if (there != null && !there.deleted && there.changedAt != linked.changedAt) Action.Merge(id, linked.pid)
                    else Action.Push(id, linked.pid)
                there == null -> actions += Action.Push(id, linked.pid)
                there.changedAt != linked.changedAt ->
                    actions += if (there.deleted) Action.DeleteLocal(linked.pid) else Action.Replace(id, linked.pid)
            }
        }
        val linkedPids = base.values.mapTo(HashSet()) { it.pid }
        val free = remote.filterTo(mutableListOf()) { !it.deleted && it.id !in base }
        for ((pid, signature) in local) {
            if (pid in linkedPids) continue
            val same = free.indexOfFirst { it.signature == signature }
            actions += if (same >= 0) Action.Link(free.removeAt(same).id, pid) else Action.Push(newId(), pid)
        }
        free.forEach { actions += Action.Create(it.id) }
        return actions
    }

    /** Nom et titres (identifiants, dans l'ordre) d'une signature : l'état d'une playlist à la dernière synchro. */
    fun unsign(signature: String): Pair<String, List<String>> {
        val lines = signature.split('\n')
        return lines.first() to lines.drop(1)
    }

    /**
     * Fusion d'une playlist modifiée ici et sur un autre appareil depuis [base]. Le nom changé ici l'emporte, sinon
     * celui du serveur. Les titres gardent l'ordre d'ici, sans ceux retirés de l'autre côté, et ceux ajoutés de l'autre
     * côté suivent à la fin : aucun ajout ni retrait n'est perdu.
     */
    fun mergePlaylist(
        base: Pair<String, List<String>>, local: Pair<String, List<String>>, remote: Pair<String, List<String>>,
    ): Pair<String, List<String>> {
        val name = if (local.first.take(300) != base.first.take(300)) local.first else remote.first
        val baseIds = base.second.toSet()
        val localIds = local.second.toSet()
        val remoteIds = remote.second.toSet()
        val kept = local.second.filter { it !in baseIds || it in remoteIds }
        val added = remote.second.filter { it !in baseIds && it !in localIds }
        return name to (kept + added).distinct()
    }

    /**
     * Heure de modification à envoyer : plus récente que celle déjà sur le serveur, même si l'horloge de l'autre
     * appareil avance. Sinon le serveur garderait sa version sans rien dire (il ignore une modification plus ancienne).
     */
    fun changedAt(now: Long, remote: Long?): Long = if (remote == null) now else maxOf(now, remote + 1)

    /** Vrai si aucune playlist n'a bougé ici depuis la dernière synchro : mêmes playlists, mêmes noms, mêmes titres. */
    fun playlistsUnchanged(local: Map<Long, String>, base: Map<String, Linked>): Boolean {
        val linked = base.values.associate { it.pid to it.signature }
        return linked.size == local.size && local.all { (pid, signature) -> linked[pid] == signature }
    }
}
