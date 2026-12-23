package fr.lulu.unison

import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.i18n.WireText
import fr.lulu.unison.i18n.trackCountLabel
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.ui.screens.Greeting
import fr.lulu.unison.wrapped.WrappedPeriod
import fr.lulu.unison.wrapped.WrappedQuiz
import fr.lulu.unison.wrapped.WrappedStats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random

/** Les deux fichiers de textes vont ensemble, et ce que le code compose se lit dans les deux langues. */
class TranslationsTest {
    private val english = StringsFile("values")
    private val french = StringsFile("values-fr")
    private val placeholder = Regex("""%(\d+\$)?[a-zA-Z%]""")

    @Before fun start() = FileTexts.english()
    @After fun stop() = FileTexts.french()

    @Test fun sameKeysInBothLanguages() {
        assertEquals(english.texts.keys - english.fixed, french.texts.keys)
        assertEquals(english.plurals.keys, french.plurals.keys)
        (english.plurals + french.plurals).forEach { (name, forms) -> assertEquals(name, setOf("one", "other"), forms.keys) }
    }

    @Test fun samePlaceholdersInBothLanguages() {
        fun of(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()
        french.texts.forEach { (name, text) -> assertEquals(name, of(english.texts.getValue(name)).toSet(), of(text).toSet()) }
        // Une forme au singulier peut se passer du nombre (« nouvel artiste »), jamais en ajouter un autre.
        french.plurals.forEach { (name, forms) ->
            val all = english.plurals.getValue(name)
            assertEquals(name, of(all.getValue("other")).toSet(), of(forms.getValue("other")).toSet())
            assertEquals(name, of(all.getValue("one")).toSet(), of(forms.getValue("one")).toSet())
        }
    }

    /** Un `%` isolé, ou un argument sans numéro, ferait planter le formatage. */
    @Test fun everyTextFormats() {
        val args = Array<Any?>(9) { "x" }
        for (file in listOf(english, french)) {
            (file.texts.values + file.plurals.values.flatMap { it.values }).filter { it.contains(Regex("""%\d+\$""")) }.forEach { text ->
                assertTrue(text, placeholder.findAll(text).all { it.value == "%%" || it.value.contains('$') })
                String.format(text, *args)
            }
        }
    }

    @Test fun noFrenchLeftInEnglish() {
        val allowed = setOf("language_french")
        val accents = Regex("[àâçéèêëîïôûùüœÀÂÇÉÈÊËÎÏÔÛÙŒ«»]")
        val left = english.texts.filterKeys { it !in allowed }.filterValues { accents.containsMatchIn(it) }.keys
        assertEquals(emptySet<String>(), left)
        assertTrue(english.plurals.values.flatMap { it.values }.none { accents.containsMatchIn(it) })
    }

    @Test fun composedTextsInEnglish() {
        assertEquals("November 2026", WrappedPeriod(2026, 11).label)
        assertEquals("in November 2026", WrappedPeriod(2026, 11).during)
        assertEquals("March 1", WrappedPeriod.day(LocalDate.of(2026, 3, 1)))
        assertEquals("Sunday", WrappedStats.dayName(DayOfWeek.SUNDAY))
        assertEquals("Similar to Angèle", Recommend.reason("Angèle"))
        assertEquals("12,345 minutes", WrappedQuiz.minutesLabel(12_345))
        assertEquals(listOf("0 tracks", "1 track", "2 tracks"), (0..2).map(::trackCountLabel))
        val hello = (0..23).flatMap { h -> (0..40).map { Greeting.pick("Lucas", h, Random(it), "Pixel 8") } }.toSet()
        assertTrue("Good morning, Lucas!" in hello)
        val nameless = (0..23).flatMap { h -> (0..40).map { Greeting.pick("My phone", h, Random(it), "Pixel 8") } }.toSet()
        assertTrue("Good morning!" in nameless)
    }

    @Test fun composedTextsInFrench() {
        FileTexts.french()
        assertEquals("novembre 2026", WrappedPeriod(2026, 11).label)
        assertEquals("1er mars", WrappedPeriod.day(LocalDate.of(2026, 3, 1)))
        assertEquals("2 mars", WrappedPeriod.day(LocalDate.of(2026, 3, 2)))
        assertEquals("LMMJVSD", DayOfWeek.entries.joinToString("") { WrappedStats.dayInitial(it) })
        assertEquals("JFMAMJJASOND", (1..12).joinToString("") { WrappedStats.monthInitial(it) })
        assertEquals(listOf("0 titres", "1 titre", "2 titres"), (0..2).map(::trackCountLabel))
    }

    /** Ce qui part vers un autre appareil reste la phrase d'origine ; ce qui en arrive s'affiche dans la langue de l'app. */
    @Test fun wireTextsStayFrenchOnTheWire() {
        assertEquals("Code de session invalide", WireText.BAD_CODE)
        assertEquals("Invalid session code", WireText.localized(WireText.BAD_CODE))
        assertEquals("La nuit porte ____", WireText.localized("La nuit porte ____"))
        FileTexts.french()
        for (text in listOf(WireText.BAD_CODE, WireText.OUTDATED, WireText.SAME_ID, WireText.IMPOSTOR_PROMPT)) assertEquals(text, WireText.localized(text))
    }

    /** Le titre d'un endroit est gardé sur le téléphone : il s'affiche quand même dans la langue du moment. */
    @Test fun storedPlaceNamesFollowTheLanguage() {
        FileTexts.french()
        val stored = PlayContext.Favorites
        FileTexts.english()
        assertEquals("Favorites", stored.displayTitle)
        assertEquals("Ma playlist", PlayContext.playlist(1, "Ma playlist").displayTitle)
        assertEquals("en", Texts.locale.value.language)
    }
}
