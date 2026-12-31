package dev.okami.luma.ui.common

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.okami.luma.R
import dev.okami.luma.ui.string
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExitConfirmationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Pulsa «atrás» del sistema en el hilo principal, como haría el gesto. */
    private fun pressBack() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    /** Sin nada a lo que volver, atrás pregunta; Cancelar cierra el diálogo y Salir llama a la salida. */
    fun backAtRootAsksBeforeExiting() {
        var exits = 0
        composeRule.setContent { LumaTheme { ExitConfirmation(onExit = { exits++ }) } }

        pressBack()
        composeRule.onNodeWithText(string(R.string.exit_title)).assertExists()
        composeRule.onNodeWithText(string(R.string.cancel)).performClick()
        composeRule.onNodeWithText(string(R.string.exit_title)).assertDoesNotExist()
        assertEquals(0, exits)

        pressBack()
        composeRule.onNodeWithText(string(R.string.exit_confirm)).performClick()
        assertEquals(1, exits)
    }

    @Test
    /** Una pantalla compuesta después con su propio «atrás» tiene prioridad y no se pregunta. */
    fun innerScreenBackWinsOverExitConfirmation() {
        var innerOpen by mutableStateOf(true)
        composeRule.setContent {
            LumaTheme {
                ExitConfirmation(onExit = {})
                BackHandler(innerOpen) { innerOpen = false }
            }
        }

        pressBack()
        assertEquals(false, innerOpen)
        composeRule.onNodeWithText(string(R.string.exit_title)).assertDoesNotExist()

        pressBack()
        composeRule.onNodeWithText(string(R.string.exit_title)).assertExists()
    }
}
