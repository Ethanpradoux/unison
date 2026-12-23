package fr.lulu.unison.wrapped

import fr.lulu.unison.R
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import java.time.DayOfWeek
import kotlin.random.Random

/** Une question : [options] mélangées, [answer] est l'indice de la bonne. */
data class QuizQuestion(val text: String, val options: List<String>, val answer: Int, val detail: String)

/** Quiz bâti sur la carte d'un Wrapped : celui d'un ami, ou le sien pour s'entraîner et l'envoyer. */
object WrappedQuiz {
    const val MAX_QUESTIONS = 8

    fun build(card: WrappedCard, random: Random = Random): List<QuizQuestion> {
        val period = WrappedPeriod.parse(card.period)?.let { it.during }.orEmpty()
        val anonymous = card.name == WrappedCard.ANONYMOUS
        val who = if (anonymous) tr(R.string.quiz_who_anonymous) else card.name
        val ofWho = when {
            anonymous -> tr(R.string.quiz_of_anonymous)
            who.firstOrNull()?.lowercaseChar()?.let { it in "aeiouyéèêàâîôûh" } == true -> tr(R.string.quiz_of_vowel, who)
            else -> tr(R.string.quiz_of, who)
        }
        val out = ArrayList<QuizQuestion>()

        if (card.artists.size >= 3) {
            out += question(
                tr(R.string.who_is_most_played_artist, ofWho, period), card.artists.first(), card.artists.drop(1), random,
                tr(R.string.it_was, card.artists.first()),
            )
        }
        val tracks = card.tracks.mapIndexed { i, t -> trackLabel(t, card.trackArtists.getOrNull(i).orEmpty()) }
        if (tracks.size >= 3) {
            out += question(
                tr(R.string.what_is_number_one_track, ofWho, period), tracks.first(), tracks.drop(1), random,
                tr(R.string.the_number_one_track, tracks.first()),
            )
        }
        if (card.minutes >= 10) {
            val right = approx(card.minutes)
            out += question(
                tr(R.string.about_how_many_minutes_of_music_did, who, period),
                minutesLabel(right), listOf(0.5, 0.7, 1.6, 2.4).map { minutesLabel(approx((card.minutes * it).toLong())) }, random,
                tr(R.string.exactly, minutesLabel(card.minutes)),
            )
        }
        out += question(
            tr(R.string.what_time_of_day_does_listen_to, who),
            WrappedStats.dayPart(card.peakHour).label, DayPart.entries.map { it.label }.filter { it != WrappedStats.dayPart(card.peakHour).label }, random,
            tr(R.string.listening_peaks_around, WrappedStats.hourLabel(card.peakHour)),
        )
        val day = DayOfWeek.of(card.peakDay.coerceIn(1, 7))
        out += question(
            tr(R.string.which_day_of_the_week_does_listen, who),
            WrappedStats.dayName(day).replaceFirstChar { it.uppercase() },
            DayOfWeek.entries.filter { it != day }.map { WrappedStats.dayName(it).replaceFirstChar { c -> c.uppercase() } }.shuffled(random).take(3), random,
            tr(R.string.its, WrappedStats.dayName(day)),
        )
        if (card.artistCount >= 3) {
            val right = card.artistCount
            out += question(
                tr(R.string.how_many_different_artists_did_listen, who, period),
                right.toString(), listOf(0.4, 0.6, 1.5, 2.2).map { maxOf(1, (right * it).toInt()).toString() }, random,
                tr(R.string.there_were, right),
            )
        }
        if (card.streak >= 3) {
            val right = card.streak
            out += question(
                tr(R.string.what_is_the_longest_streak_of_days, who),
                days(right), listOf(right / 2, right + 3, right * 2, right - 2).map { days(it.coerceAtLeast(1)) }, random,
                tr(R.string.a_day_streak, right),
            )
        }
        val persona = Persona.entries.firstOrNull { it.name == card.persona } ?: Persona.Balanced
        out += question(
            tr(R.string.what_type_of_listener_is, who), persona.title, Persona.entries.filter { it != persona }.map { it.title }.shuffled(random).take(3), random,
            persona.tagline,
        )
        return out.take(MAX_QUESTIONS)
    }

    /** Question à quatre choix au plus : la bonne réponse et des leurres distincts d'elle, dans un ordre mélangé. */
    internal fun question(text: String, right: String, wrong: List<String>, random: Random, detail: String): QuizQuestion {
        val decoys = wrong.filter { it != right }.distinct().let { if (it.size > 3) it.shuffled(random).take(3) else it }
        val options = (decoys + right).shuffled(random)
        return QuizQuestion(text, options, options.indexOf(right), detail)
    }

    private fun days(n: Int) = trn(R.plurals.n_days, n)

    private fun trackLabel(title: String, artist: String) = if (artist.isBlank()) title else "$title · $artist"

    /** Arrondit à un nombre qui se lit bien : la dizaine, puis la centaine, puis la cinquantaine de centaines. */
    internal fun approx(n: Long): Long = when {
        n < 100 -> (n + 5) / 10 * 10
        n < 1_000 -> (n + 25) / 50 * 50
        else -> (n + 250) / 500 * 500
    }.coerceAtLeast(10)

    fun minutesLabel(minutes: Long): String = tr(R.string.minutes, "%,d".format(Texts.locale.value, minutes).replace('\u202F', ' ').replace('\u00A0', ' '))

    /** Le mot qui accompagne un score. */
    fun verdict(score: Int, total: Int): String {
        if (total <= 0) return ""
        val ratio = score.toFloat() / total
        return when {
            ratio >= 1f -> tr(R.string.perfect_you_know_their_taste_by_heart)
            ratio >= 0.75f -> tr(R.string.well_done_youre_a_true_friend)
            ratio >= 0.5f -> tr(R.string.not_bad_at_all_theres_still_more)
            ratio >= 0.25f -> tr(R.string.hmm_you_two_should_listen_to_music)
            else -> tr(R.string.no_idea_about_their_taste_time_to)
        }
    }
}
