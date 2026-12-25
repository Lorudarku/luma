package dev.okami.luma.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.okami.luma.R
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Con el móvil en horizontal, el menú no cabe entero y todas sus filas deben seguir a mano. */
class SettingsMenuTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** En una altura de móvil en horizontal se llega a seguridad y a la última fila, y ambas responden. */
    @Test
    fun everyRowCanBeReachedInLandscapeHeight() {
        var opened: SettingsPage? = null
        var securityOpened = false
        composeRule.setContent {
            LumaTheme {
                Box(Modifier.requiredHeight(LANDSCAPE_HEIGHT)) {
                    SettingsMenu(darkTheme = false, onToggleTheme = {}, onOpen = { opened = it }, onOpenSecurity = { securityOpened = true })
                }
            }
        }

        tapAfterScrolling(R.string.settings_security)
        tapAfterScrolling(R.string.settings_licenses)

        assertTrue(securityOpened)
        assertEquals(SettingsPage.LICENSES, opened)
    }

    /** Desplaza el menú hasta una fila, comprueba que se ve y la toca. */
    private fun tapAfterScrolling(label: Int) {
        composeRule.onNodeWithText(context.getString(label)).performScrollTo().assertIsDisplayed().performClick()
    }

    private companion object {
        /** Lo que queda bajo la barra de título en un móvil de 1080 px de ancho puesto en horizontal. */
        val LANDSCAPE_HEIGHT = 280.dp
    }
}
