package fr.lulu.unison.i18n

import fr.lulu.unison.R

/**
 * Phrases que les appareils d'une session s'envoient toutes faites. Elles partent toujours en français, comme depuis
 * la première version : le PC, l'iPhone et les anciens téléphones les affichent telles quelles. Ce téléphone, lui,
 * les montre dans sa langue.
 */
object WireText {
    const val BAD_CODE = "Code de session invalide"
    const val OUTDATED = "Mets Unison à jour pour rejoindre cette session"
    const val SAME_ID = "Cet appareil a le même identifiant que l'hôte"
    const val IMPOSTOR_PROMPT = "Qui entend un autre morceau ? Discutez puis votez."

    /** Envoyée par le PC à la place de [OUTDATED]. */
    private const val PC_OUTDATED = "Version incompatible"

    /** [text] dans la langue de l'app si c'est une des phrases connues, sinon tel quel (paroles, message d'une version future). */
    fun localized(text: String): String = when (text) {
        BAD_CODE -> tr(R.string.wire_bad_code)
        OUTDATED -> tr(R.string.wire_outdated)
        SAME_ID -> tr(R.string.wire_same_id)
        IMPOSTOR_PROMPT -> tr(R.string.wire_impostor_prompt)
        PC_OUTDATED -> tr(R.string.wire_pc_outdated)
        else -> text
    }
}

/** Noms donnés par défaut au téléphone, dans chaque langue : le profil a pu être enregistré avant de changer de langue. */
object DefaultNames {
    private val phone = setOf("Mon téléphone", "My phone")

    fun isPhone(name: String) = name in phone
}
