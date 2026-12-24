package dev.okami.luma.ui.assistant

import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.okami.luma.assistant.isAssistantSupported
import dev.okami.luma.ui.home.HomeTopBar
import dev.okami.luma.ui.settings.SettingsMenu
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AssistantAvailabilityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    /** Donde el asistente no puede funcionar no hay acceso a él, y el resto de Ajustes sigue ahí. */
    fun unsupportedDeviceDoesNotOfferTheAssistant() {
        composeRule.setContent {
            LumaTheme {
                Column {
                    HomeTopBar(onOpenSettings = {}, onOpenAssistant = null)
                    SettingsMenu(false, {}, {}, onOpenSecurity = {}, showAssistant = false)
                }
            }
        }

        composeRule.onNodeWithContentDescription("Abrir el asistente").assertDoesNotExist()
        composeRule.onNodeWithText("Asistente").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Abrir ajustes").assertExists()
        composeRule.onNodeWithText("Categorías").assertExists()
    }

    @Test
    /** Donde sí funciona, Inicio lo abre y Ajustes lo muestra. */
    fun supportedDeviceOffersTheAssistant() {
        var opened = 0
        composeRule.setContent {
            LumaTheme {
                Column {
                    HomeTopBar(onOpenSettings = {}, onOpenAssistant = { opened++ })
                    SettingsMenu(false, {}, {}, onOpenSecurity = {}, showAssistant = true)
                }
            }
        }

        composeRule.onNodeWithContentDescription("Abrir el asistente").performClick()
        composeRule.onNodeWithText("Asistente").assertExists()
        assertEquals(1, opened)
    }

    @Test
    /** La librería nativa se carga donde se ofrece el asistente, y no se ofrece en procesos de 32 bits. */
    fun nativeLibraryLoadsExactlyWhereTheAssistantIsOffered() {
        val loads = try {
            System.loadLibrary("litertlm_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
        assertEquals(loads, isAssistantSupported())
        assertEquals(Process.is64Bit(), isAssistantSupported())
    }
}
