package dev.okami.luma.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** La política de privacidad es la misma página en la web y en la app: completa en cada idioma y sin huecos. */
class PrivacyPolicyTest {
    private val page = File("../docs/privacy/index.html").readText()

    /** Cada idioma tiene su texto y los mismos apartados; uno sin traducir cae al inglés. */
    @Test fun `every language has the same headings`() {
        val spanish = privacySection(page, "es")
        val english = privacySection(page, "en")
        assertTrue(spanish.startsWith("<h1>Política de privacidad de Luma"))
        assertTrue(english.startsWith("<h1>Luma privacy policy"))
        assertEquals(headings(spanish), headings(english))
        assertEquals(english, privacySection(page, "fr"))
        // La app enseña la política por bloques: no se puede perder ninguno.
        listOf(spanish, english).forEach { assertEquals(it.filterNot(Char::isWhitespace), privacyBlocks(it).joinToString("").filterNot(Char::isWhitespace)) }
    }

    /** Mientras falten el nombre o el correo del titular, la política no se puede publicar. */
    @Test fun `no field is left to fill in`() {
        assertFalse("Falta completar un dato entre corchetes", '[' in page)
    }

    private fun headings(section: String) = Regex("<h2>").findAll(section).count()
}
