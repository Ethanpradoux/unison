package fr.lulu.unison.session

import fr.lulu.unison.lyrics.Lyrics
import fr.lulu.unison.model.BlindConfig
import fr.lulu.unison.model.BlindRound
import fr.lulu.unison.model.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private val lyricWord = Regex("""[\p{L}\p{M}]+(?:['’\-][\p{L}\p{M}]+)*""")

fun lyricQuestion(track: Track, lyrics: Lyrics, clipMs: Long): BlindRound? {
    val lines = lyrics.lines.mapNotNull { line ->
        val offset = (line.timeMs - 1500L).coerceAtLeast(0)
        if (track.durationMs > 0 && offset + clipMs + BlindLogic.REVEAL_MS > track.durationMs) return@mapNotNull null
        if (line.text.length > 110) return@mapNotNull null
        val words = lyricWord.findAll(line.text).toList()
        if (words.size < 4 || words.last().value.length < 2) return@mapNotNull null
        Triple(words.last().value, line.text.take(words.last().range.first) + "____", offset)
    }.distinctBy { it.first.lowercase() }.shuffled()
    if (lines.size < 4) return null
    val (answer, prompt, offset) = lines.first()
    val choices = lines.take(4).map { it.first }.shuffled()
    return BlindRound(track, choices, choices.indexOf(answer), offset, prompt)
}

/** Titres essayés par manche demandée, au plus : chacun demande une recherche de paroles. */
private const val TRIES_PER_ROUND = 4

/** Les manches d'une partie « Paroles » : un titre sans paroles exploitables est remplacé par un autre. */
suspend fun lyricQuestions(tracks: List<Track>, config: BlindConfig, lyricsFor: suspend (Track) -> Lyrics?): List<BlindRound> = coroutineScope {
    val wanted = config.rounds.coerceIn(1, 50)
    val found = mutableListOf<BlindRound>()
    for (batch in BlindLogic.playable(tracks, config.clipMs).shuffled().take(wanted * TRIES_PER_ROUND).chunked(3)) {
        if (found.size >= wanted) break
        found += batch.map { track -> async { lyricsFor(track)?.let { lyricQuestion(track, it, config.clipMs) } } }.awaitAll().filterNotNull()
    }
    found.take(wanted)
}
