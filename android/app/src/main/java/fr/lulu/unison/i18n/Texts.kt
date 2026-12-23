package fr.lulu.unison.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import fr.lulu.unison.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Textes de l'app hors des écrans : services, notifications, messages d'erreur, ViewModel. Dans un `@Composable`,
 * `stringResource` fait la même chose. À lire au moment de s'en servir, jamais dans une constante : la langue peut
 * changer pendant que l'app tourne.
 */
object Texts {
    /** D'où viennent les textes : les ressources de l'app, ou le fichier français dans les tests. */
    interface Source {
        val locale: Locale
        fun text(@StringRes id: Int, args: Array<out Any?>): String
        fun plural(@PluralsRes id: Int, quantity: Int, args: Array<out Any?>): String
    }

    @Volatile
    private var source: Source? = null

    private val _locale = MutableStateFlow(Locale.ENGLISH)

    /**
     * Langue affichée, pour les dates, les nombres et les pluriels : celle du téléphone si l'app la parle, sinon
     * l'anglais (un téléphone en allemand montre des textes anglais, pas des mois allemands).
     */
    val locale: StateFlow<Locale> = _locale.asStateFlow()

    fun start(context: Context) = use(AppResources(context.applicationContext))

    fun use(source: Source) {
        this.source = source
        refresh()
    }

    /** À appeler quand la configuration change. */
    fun refresh() {
        source?.let { _locale.value = it.locale }
    }

    internal fun source(): Source = checkNotNull(source) { "Texts.start n'a pas été appelé" }

    private class AppResources(private val app: Context) : Source {
        private var localized: Pair<Locale, Resources>? = null

        override val locale: Locale
            get() {
                val phone = app.resources.configuration.locales[0]
                val spoken = app.getString(R.string.locale_tag)
                return if (phone.language == spoken) phone else Locale.forLanguageTag(spoken)
            }

        /** Les ressources dans la langue affichée : Android choisit le pluriel d'après la langue du téléphone, même si l'app ne la parle pas. */
        @Synchronized
        private fun resources(): Resources {
            val wanted = locale
            if (app.resources.configuration.locales[0] == wanted) return app.resources
            localized?.let { (l, r) -> if (l == wanted) return r }
            val config = Configuration(app.resources.configuration).apply { setLocale(wanted) }
            return app.createConfigurationContext(config).resources.also { localized = wanted to it }
        }

        override fun text(id: Int, args: Array<out Any?>): String =
            if (args.isEmpty()) resources().getString(id) else resources().getString(id, *args)

        override fun plural(id: Int, quantity: Int, args: Array<out Any?>): String = resources().getQuantityString(id, quantity, *args)
    }
}

/** Texte [id] dans la langue de l'app. */
fun tr(@StringRes id: Int, vararg args: Any?): String = Texts.source().text(id, args)

/** Texte accordé avec le nombre [n], qui en est le premier argument ; [args] sont les suivants. */
fun trn(@PluralsRes id: Int, n: Int, vararg args: Any?): String = Texts.source().plural(id, n, arrayOf(n, *args))

/** « 1 titre », « 12 titres ». Zéro s'écrit au pluriel, dans les deux langues. */
fun trackCountLabel(n: Int): String = Texts.source().plural(R.plurals.n_tracks, if (n == 0) 2 else n, arrayOf(n))
