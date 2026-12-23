package fr.lulu.unison.ui.screens

import android.os.Build
import fr.lulu.unison.R
import fr.lulu.unison.i18n.DefaultNames
import fr.lulu.unison.i18n.tr
import kotlin.random.Random

/** Le mot d'accueil, avec le prénom, qui change d'une visite à l'autre. */
object Greeting {
    /** Place du prénom dans la phrase, avant de savoir s'il y en a un (la virgule part avec lui). */
    private const val NAME = "\u0000"

    fun pick(name: String, hour: Int, random: Random, model: String? = Build.MODEL): String {
        val who = shortName(name, model)
        val moment = when (hour) {
            in 5..11 -> listOf(R.string.greeting_good_morning, R.string.greeting_slept_well)
            in 12..17 -> listOf(R.string.greeting_good_afternoon)
            in 18..23 -> listOf(R.string.greeting_good_evening, R.string.greeting_nice_evening)
            else -> listOf(R.string.greeting_still_up)
        }
        // « Salut » revient le plus souvent.
        val phrase = tr(if (random.nextInt(5) < 2) R.string.greeting_hi else (moment + listOf(R.string.greeting_welcome_back, R.string.greeting_listening_to, R.string.greeting_some_music)).random(random), NAME)
        val text = if (who == null) phrase.replace(",$NAME", "").replace(NAME, "") else phrase.replace(NAME, " $who")
        return text.replace(" !", "\u00A0!").replace(" ?", "\u00A0?")
    }

    /** Le prénom si le nom est long. Null tant que le profil porte le nom du téléphone : personne ne s'appelle « Pixel 8 ». */
    fun shortName(name: String, model: String?): String? {
        val clean = name.trim()
        if (clean.isEmpty() || DefaultNames.isPhone(clean) || clean == model?.take(24)?.trim()) return null
        return if (clean.length > 14) clean.substringBefore(' ') else clean
    }
}
