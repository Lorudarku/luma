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
import dev.okami.luma.R
import dev.okami.luma.ui.string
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
            WelcomeGuide(assistant, secure, string(R.string.welcome_enter), onSetUpLock = { lockRequests++ }, onFinish = { finished += it })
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
        composeRule.onNodeWithText(string(R.string.welcome_money_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.welcome_page, 1, 5)).assertExists()
        tap(string(R.string.welcome_next))
        composeRule.onNodeWithText(string(R.string.welcome_add_title)).assertIsDisplayed()
        tap(string(R.string.welcome_next))
        tap(string(R.string.welcome_assistant_yes))
        composeRule.onNodeWithText(string(R.string.welcome_privacy_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.welcome_privacy_internet), substring = true).assertExists()
        tap(string(R.string.welcome_next))
        composeRule.onNodeWithText(string(R.string.welcome_then_assistant)).assertExists()
        tap(string(R.string.welcome_enter))
        assertEquals(listOf(true), finished)
    }

    @Test
    /** Rechazarlo después de haberlo pedido cuenta: vale la última respuesta. Atrás vuelve una página. */
    fun decliningAfterGoingBackWins() {
        show(WelcomeAssistant.AVAILABLE)
        tap(string(R.string.welcome_next))
        tap(string(R.string.welcome_next))
        tap(string(R.string.welcome_assistant_yes))
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        tap(string(R.string.guide_later))
        tap(string(R.string.welcome_next))
        composeRule.onNodeWithText(string(R.string.welcome_then_assistant)).assertDoesNotExist()
        tap(string(R.string.welcome_enter))
        assertEquals(listOf(false), finished)
    }

    @Test
    /** Saltar lleva a la página de la huella, sin cerrar la guía ni activar nada. */
    fun skippingStillExplainsTheLock() {
        show(WelcomeAssistant.AVAILABLE)
        tap(string(R.string.welcome_skip))
        composeRule.onNodeWithText(string(R.string.welcome_security_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.welcome_skip)).assertDoesNotExist()
        assertEquals(emptyList<Boolean>(), finished)
        tap(string(R.string.welcome_enter))
        assertEquals(listOf(false), finished)
    }

    @Test
    /** Donde el asistente no puede funcionar, la guía ni lo menciona, tampoco al deslizar. */
    fun unsupportedDeviceSkipsTheAssistantPage() {
        show(WelcomeAssistant.UNSUPPORTED)
        composeRule.onNodeWithContentDescription(string(R.string.welcome_page, 1, 4)).assertExists()
        repeat(3) {
            composeRule.onRoot().performTouchInput { swipeLeft() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(string(R.string.welcome_assistant_title)).assertDoesNotExist()
            composeRule.onNodeWithText(string(R.string.welcome_privacy_internet), substring = true).assertDoesNotExist()
        }
        composeRule.onNodeWithText(string(R.string.welcome_security_title)).assertIsDisplayed()
    }

    @Test
    /** Con el modelo ya descargado se dice dónde está el asistente en vez de ofrecerlo. */
    fun installedAssistantIsNotOfferedAgain() {
        show(WelcomeAssistant.INSTALLED)
        tap(string(R.string.welcome_next))
        tap(string(R.string.welcome_next))
        composeRule.onNodeWithText(string(R.string.welcome_assistant_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.welcome_assistant_yes)).assertDoesNotExist()
    }

    @Test
    /** Sin bloqueo de pantalla no se puede entrar: se pide ponerlo y, al volver con él, se entra. */
    fun missingScreenLockIsRequestedBeforeEntering() {
        secure = false
        show(WelcomeAssistant.UNSUPPORTED)
        tap(string(R.string.welcome_skip))
        composeRule.onNodeWithText(string(R.string.welcome_enter)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.welcome_security_no_lock), substring = true).assertExists()
        tap(string(R.string.welcome_set_lock))
        assertEquals(1, lockRequests)
        composeRule.runOnIdle { secure = true }
        tap(string(R.string.welcome_enter))
        assertEquals(listOf(false), finished)
    }
}
