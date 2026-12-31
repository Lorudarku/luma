package dev.okami.luma.ui.settings

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** El texto y el fondo de las páginas de Ajustes salen del tema de Luma, no de la ventana de Android. */
class SettingsFrameTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** En claro y en oscuro, el contenido recibe la tinta del tema y se pinta sobre su fondo. */
    @Test
    fun contentFollowsTheAppTheme() {
        var dark by mutableStateOf(false)
        var ink = Color.Unspecified
        var themeInk = Color.Unspecified
        var themeBackground = Color.Unspecified
        composeRule.setContent {
            LumaTheme(darkTheme = dark) {
                SettingsFrame("Título", onBack = {}) {
                    ink = LocalContentColor.current
                    themeInk = MaterialTheme.colorScheme.onBackground
                    themeBackground = MaterialTheme.colorScheme.background
                }
            }
        }

        listOf(false, true).forEach { theme ->
            composeRule.runOnIdle { dark = theme }
            composeRule.waitForIdle()
            assertEquals(themeInk, ink)
            // A media altura solo se ve el fondo; en las esquinas Android puede añadir el velo de sus barras.
            val pixels = composeRule.onRoot().captureToImage().toPixelMap()
            assertEquals(themeBackground, pixels[pixels.width / 2, pixels.height / 2])
        }
    }
}
