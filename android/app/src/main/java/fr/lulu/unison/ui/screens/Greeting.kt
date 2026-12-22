package fr.lulu.unison.ui.screens

import android.os.Build
import kotlin.random.Random

/** Le mot d'accueil, avec le prénom, qui change d'une visite à l'autre. */
object Greeting {
    fun pick(name: String, hour: Int, random: Random, model: String? = Build.MODEL): String {
        val who = shortName(name, model)
        val moment = when (hour) {
            in 5..11 -> listOf("Bonjour%s !", "Bien dormi,%s ?")
            in 12..17 -> listOf("Bon après-midi,%s !")
            in 18..23 -> listOf("Bonsoir%s !", "Bonne soirée,%s !")
            else -> listOf("Encore debout,%s ?")
        }
        // « Salut » revient le plus souvent.
        val phrase = if (random.nextInt(5) < 2) "Salut%s !" else (moment + listOf("Te revoilà,%s !", "On écoute quoi,%s ?", "Un peu de musique,%s ?")).random(random)
        val text = if (who == null) phrase.replace(",%s", "").replace("%s", "") else phrase.replace("%s", " $who")
        return text.replace(" !", "\u00A0!").replace(" ?", "\u00A0?")
    }

    /** Le prénom si le nom est long. Null tant que le profil porte le nom du téléphone : personne ne s'appelle « Pixel 8 ». */
    fun shortName(name: String, model: String?): String? {
        val clean = name.trim()
        if (clean.isEmpty() || clean == "Mon téléphone" || clean == model?.take(24)?.trim()) return null
        return if (clean.length > 14) clean.substringBefore(' ') else clean
    }
}
