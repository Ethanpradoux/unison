package fr.lulu.unison.i18n

import android.app.LocaleManager
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import fr.lulu.unison.R

/**
 * Langue de l'app. Le choix est gardé par Android (« Langue de l'application » de ses réglages) : rien n'est écrit
 * ici, et les deux écrans disent toujours la même chose. [tag] vide : suivre le téléphone.
 */
enum class AppLanguage(val tag: String, @param:StringRes val label: Int) {
    System("", R.string.language_system),
    French("fr", R.string.language_french),
    English("en", R.string.language_english),
    ;

    companion object {
        /** Relu après chaque changement de langue. */
        @Composable
        fun current(): AppLanguage {
            LocalConfiguration.current
            return of(LocalContext.current.getSystemService(LocaleManager::class.java).applicationLocales)
        }

        fun of(locales: LocaleList): AppLanguage =
            if (locales.isEmpty) System else entries.firstOrNull { it.tag == locales[0].language } ?: System
    }
}
