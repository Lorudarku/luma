package dev.okami.luma.ui.common

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Meses y fechas van en el mismo idioma que los textos, también en un móvil en un idioma sin traducir. */
class TextLanguageTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** Español e inglés conservan la región del móvil; el resto ve los textos y las fechas en inglés. */
    @Test
    fun datesFollowTheLanguageOfTheTexts() {
        val seen = mutableMapOf<String, Pair<Locale, String>>()
        composeRule.setContent {
            listOf("es-MX", "en-US", "de-DE").forEach { tag ->
                val base = InstrumentationRegistry.getInstrumentation().targetContext
                val configuration = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
                val context = base.createConfigurationContext(configuration)
                CompositionLocalProvider(LocalConfiguration provides configuration, LocalContext provides context,
                    LocalResources provides context.resources) {
                    seen[tag] = textLocale() to readableDate("05/12/2026")
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(Locale.forLanguageTag("es-MX") to "05/12/2026", seen["es-MX"])
        assertEquals(Locale.forLanguageTag("en-US") to "5 Dec 2026", seen["en-US"])
        assertEquals(Locale.ENGLISH to "5 Dec 2026", seen["de-DE"])
    }
}
