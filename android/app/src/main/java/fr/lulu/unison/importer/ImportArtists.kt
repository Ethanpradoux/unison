package fr.lulu.unison.importer

/** Les artistes les plus présents dans un import, à partir du nom d'artiste de chaque titre. Sans réseau, pour être testé. */
object ImportArtists {
    /** Pas des artistes : les compilations. */
    private val nobody = listOf("Various Artists", "Artistes divers", "Multi-interprètes", "Unknown Artist", "Artiste inconnu").mapTo(HashSet()) { ImportMatch.norm(it) }

    /** [counts] complété par les noms d'artiste de nouveaux titres, tels qu'écrits (« A, B & C » compris). */
    fun add(counts: Map<String, Int>, artists: List<String>): Map<String, Int> {
        val out = LinkedHashMap(counts)
        for (a in artists) if (a.isNotBlank()) out.merge(a.trim(), 1, Int::plus)
        return out
    }

    /** Les [limit] noms les plus fréquents. « A & B » compte pour chacun, sauf s'ils n'existent qu'ensemble : c'est un duo. */
    fun top(counts: Map<String, Int>, limit: Int): List<String> {
        class Name(val shown: String) { var titles = 0 }
        fun split(raw: String) = ImportMatch.artists(raw).distinctBy { ImportMatch.norm(it) }
        fun tally(names: (String) -> List<String>): LinkedHashMap<String, Name> {
            val out = LinkedHashMap<String, Name>()
            for ((raw, n) in counts) for (name in names(raw)) {
                val key = ImportMatch.norm(name)
                if (key.isNotEmpty() && key !in nobody) out.getOrPut(key) { Name(name) }.titles += n
            }
            return out
        }
        val alone = tally(::split)
        val whole = counts.entries.groupBy({ ImportMatch.norm(it.key) }, { it.value }).mapValues { it.value.sum() }
        fun isGroup(raw: String): Boolean {
            val n = whole[ImportMatch.norm(raw)] ?: return false
            return n >= 2 && split(raw).let { parts -> parts.size > 1 && parts.all { alone[ImportMatch.norm(it)]?.titles == n } }
        }
        return tally { raw -> if (isGroup(raw)) listOf(raw) else split(raw) }.values.sortedByDescending { it.titles }.take(limit).map { it.shown }
    }
}
