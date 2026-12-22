package fr.lulu.unison.session

import fr.lulu.unison.lyrics.Lyrics
import fr.lulu.unison.model.BlindRound
import fr.lulu.unison.model.Track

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
