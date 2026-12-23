package fr.lulu.unison

import fr.lulu.unison.i18n.Texts
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Un fichier strings.xml lu tel quel : textes simples, et pluriels par quantité. */
class StringsFile(folder: String) {
    val texts = LinkedHashMap<String, String>()
    val plurals = LinkedHashMap<String, Map<String, String>>()

    /** Clés marquées `translatable="false"`. */
    val fixed = HashSet<String>()

    init {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement
        for (e in root.elements()) {
            val name = e.getAttribute("name")
            if (e.getAttribute("translatable") == "false") fixed += name
            if (e.tagName == "string") check(texts.put(name, clean(e.textContent)) == null) { "clé en double : $name" }
            else check(plurals.put(name, e.elements().associate { it.getAttribute("quantity") to clean(it.textContent) }) == null) { "clé en double : $name" }
        }
    }

    private fun Element.elements() = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    /** Les échappements d'Android : guillemets autour d'un texte à espaces, `\'`, `\n`, `\uXXXX`. */
    private fun clean(raw: String): String = raw.removeSurrounding("\"")
        .replace(Regex("""\\u([0-9A-Fa-f]{4})""")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"").replace("\\@", "@").replace("\\?", "?")
}

/** Les textes de l'app dans les tests, lus dans les fichiers de ressources : en français, comme avant la traduction, ou en anglais. */
class FileTexts(folder: String, override val locale: Locale) : Texts.Source {
    private val file = StringsFile(folder)

    override fun text(id: Int, args: Array<out Any?>): String = format(file.texts.getValue(textNames.getValue(id)), args)

    override fun plural(id: Int, quantity: Int, args: Array<out Any?>): String {
        val one = if (locale.language == "fr") quantity in 0..1 else quantity == 1
        return format(file.plurals.getValue(pluralNames.getValue(id)).getValue(if (one) "one" else "other"), args)
    }

    private fun format(text: String, args: Array<out Any?>) = if (args.isEmpty()) text else String.format(locale, text, *args)

    companion object {
        private val textNames = names(R.string::class.java)
        private val pluralNames = names(R.plurals::class.java)
        private fun names(type: Class<*>) = type.fields.associate { it.getInt(null) to it.name }

        fun french() = Texts.use(FileTexts("values-fr", Locale.FRANCE))
        fun english() = Texts.use(FileTexts("values", Locale.US))
    }
}
