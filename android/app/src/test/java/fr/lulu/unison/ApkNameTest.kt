package fr.lulu.unison

import fr.lulu.unison.update.UpdateManager
import org.junit.Assert.assertEquals
import org.junit.Test

class ApkNameTest {
    @Test fun `chaque version cherche son propre fichier`() {
        assertEquals("Unison-v3.4.0.apk", UpdateManager.apkName("v3.4.0", foss = false))
        assertEquals("Unison-v3.4.0.fdroid.apk", UpdateManager.apkName("v3.4.0", foss = true))
    }
}
