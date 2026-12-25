package dev.okami.luma.ui.welcome

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WelcomeGuideTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var secure by mutableStateOf(true)
    private var lockRequests = 0
    private val finished = mutableListOf<Boolean>()

    /** Monta la guía de la primera vez con el asistente en la situación indicada. */
    private fun show(assistant: WelcomeAssistant) = composeRule.setContent {
        LumaTheme {
            WelcomeGuide(assistant, secure, "Entrar en Luma", onSetUpLock = { lockRequests++ }, onFinish = { finished += it })
        }
    }

    /** Pulsa un botón de la guía y espera a que termine el cambio de página. */
    private fun tap(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    @Test
    /** El recorrido completo pasa por las cinco páginas y entrega que se pidió el asistente. */
    fun activatingTheAssistantIsReportedAtTheEnd() {
        show(WelcomeAssistant.AVAILABLE)
        composeRule.onNodeWithText("Te damos la bienvenida a Luma").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Página 1 de 5").assertExists()
        tap("Siguiente")
        composeRule.onNodeWithText("Apuntar lleva unos segundos").assertIsDisplayed()
        tap("Siguiente")
        tap("Activar el asistente")
        composeRule.onNodeWithText("Tus datos se quedan contigo").assertIsDisplayed()
        composeRule.onNodeWithText("Internet, solo para el asistente", substring = true).assertExists()
        tap("Siguiente")
        composeRule.onNodeWithText("Al entrar te ayudaremos a descargar el asistente.").assertExists()
        tap("Entrar en Luma")
        assertEquals(listOf(true), finished)
    }

    @Test
    /** Rechazarlo después de haberlo pedido cuenta: vale la última respuesta. Atrás vuelve una página. */
    fun decliningAfterGoingBackWins() {
        show(WelcomeAssistant.AVAILABLE)
        tap("Siguiente")
        tap("Siguiente")
        tap("Activar el asistente")
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        tap("Ahora no")
        tap("Siguiente")
        composeRule.onNodeWithText("Al entrar te ayudaremos a descargar el asistente.").assertDoesNotExist()
        tap("Entrar en Luma")
        assertEquals(listOf(false), finished)
    }

    @Test
    /** Saltar lleva a la página de la huella, sin cerrar la guía ni activar nada. */
    fun skippingStillExplainsTheLock() {
        show(WelcomeAssistant.AVAILABLE)
        tap("Saltar")
        composeRule.onNodeWithText("Así protege Luma tus datos").assertIsDisplayed()
        composeRule.onNodeWithText("Saltar").assertDoesNotExist()
        assertEquals(emptyList<Boolean>(), finished)
        tap("Entrar en Luma")
        assertEquals(listOf(false), finished)
    }

    @Test
    /** Donde el asistente no puede funcionar, la guía ni lo menciona, tampoco al deslizar. */
    fun unsupportedDeviceSkipsTheAssistantPage() {
        show(WelcomeAssistant.UNSUPPORTED)
        composeRule.onNodeWithContentDescription("Página 1 de 4").assertExists()
        repeat(3) {
            composeRule.onRoot().performTouchInput { swipeLeft() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("O dilo con tus palabras").assertDoesNotExist()
            composeRule.onNodeWithText("Internet, solo para el asistente", substring = true).assertDoesNotExist()
        }
        composeRule.onNodeWithText("Así protege Luma tus datos").assertIsDisplayed()
    }

    @Test
    /** Con el modelo ya descargado se dice dónde está el asistente en vez de ofrecerlo. */
    fun installedAssistantIsNotOfferedAgain() {
        show(WelcomeAssistant.INSTALLED)
        tap("Siguiente")
        tap("Siguiente")
        composeRule.onNodeWithText("O dilo con tus palabras").assertIsDisplayed()
        composeRule.onNodeWithText("Activar el asistente").assertDoesNotExist()
    }

    @Test
    /** Sin bloqueo de pantalla no se puede entrar: se pide ponerlo y, al volver con él, se entra. */
    fun missingScreenLockIsRequestedBeforeEntering() {
        secure = false
        show(WelcomeAssistant.UNSUPPORTED)
        tap("Saltar")
        composeRule.onNodeWithText("Entrar en Luma").assertDoesNotExist()
        composeRule.onNodeWithText("Falta el bloqueo de tu móvil", substring = true).assertExists()
        tap("Poner un bloqueo")
        assertEquals(1, lockRequests)
        composeRule.runOnIdle { secure = true }
        tap("Entrar en Luma")
        assertEquals(listOf(false), finished)
    }
}
