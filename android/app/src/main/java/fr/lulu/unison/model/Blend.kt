package fr.lulu.unison.model

data class Blend(val tracks: List<Track>, val artists: List<String>, val common: List<String>, val percent: Int?)

/** Only count explicit selections by current members. Each gets the same number of slots. */
fun SessionSnapshot.blend(): Blend? {
    if (blind != null || !shared) return null
    val ids = members.map { it.id }.toSet()
    val groups = (listOfNotNull(anchor.item) + queue)
        .filter { it.addedBy in ids && it.addedBy != QueueItem.AUTO && !it.track.id.startsWith("local:") }
        .groupBy({ it.addedBy }, { it.track })
        .values.map { tracks -> tracks.distinctBy { it.id } }
    if (groups.size < 2) return null
    val artists = groups.map { songs -> songs.map { it.artist.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() } }
        .flatten().groupBy { it.lowercase() }
    val common = groups.flatten().groupBy { it.id }.values.filter { it.size > 1 }.map { it.first().title }
    val sharedArtists = artists.values.filter { it.size > 1 }.map { it.first() }
    val slots = minOf(10, groups.minOf { it.size })
    val tracks = (0 until slots).flatMap { i -> groups.map { it[i] } }.distinctBy { it.id }
    return Blend(tracks, sharedArtists, common, if (artists.isEmpty()) null else sharedArtists.size * 100 / artists.size)
}
