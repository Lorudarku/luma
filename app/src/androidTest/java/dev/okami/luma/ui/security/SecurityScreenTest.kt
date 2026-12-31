package dev.okami.luma.ui.security

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.okami.luma.R
import dev.okami.luma.security.BackupDelivery
import dev.okami.luma.security.BackupRepository
import dev.okami.luma.security.BackupSummary
import dev.okami.luma.ui.string
import dev.okami.luma.ui.theme.LumaTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SecurityScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var destinations = 0
    private var delivery by mutableStateOf<BackupDelivery?>(null)

    /** Monta la pantalla con un repositorio ficticio que cifra al instante. */
    private fun show() {
        val model = SecurityViewModel(Backups())
        composeRule.setContent {
            LumaTheme {
                SecurityScreen(model, document = null, onConsumed = {}, onChooseDestination = { destinations++ },
                    onImport = {}, onBack = {}, onErase = {}, delivery = delivery, onDeliveryShown = { delivery = null })
            }
        }
    }

    @Test
    /** La contraseña va antes que el destino: sin una válida no se abre el selector ni se crea nada. */
    fun destinationIsChosenOnlyAfterAValidPassword() {
        show()
        composeRule.onNodeWithText(string(R.string.security_export)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.security_password)).performScrollTo().performTextInput("corta")
        composeRule.onNodeWithText(string(R.string.security_choose_destination)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.security_password_error)).assertExists()
        assertEquals(0, destinations)

        composeRule.onNodeWithText(string(R.string.security_password)).performScrollTo().performTextInput(" frase ficticia larga")
        composeRule.onNodeWithText(string(R.string.security_confirm_password)).performScrollTo().performTextInput("corta frase ficticia larga")
        composeRule.onNodeWithText(string(R.string.security_choose_destination)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, destinations)
    }

    @Test
    /** Mientras se guarda no se empieza otra copia, y el resultado se dice con palabras. */
    fun deliveryResultIsShown() {
        show()
        composeRule.runOnIdle { delivery = BackupDelivery.SAVING }
        composeRule.onNodeWithText(string(R.string.security_saving)).assertExists()
        composeRule.onNodeWithText(string(R.string.security_export)).assertIsNotEnabled()

        composeRule.runOnIdle { delivery = BackupDelivery.SAVED }
        composeRule.onNodeWithText(string(R.string.security_exported)).assertExists()

        composeRule.runOnIdle { delivery = BackupDelivery.CANCELLED }
        composeRule.onNodeWithText(string(R.string.security_export_cancelled)).assertExists()
    }

    private class Backups : BackupRepository {
        /** Simula una copia cifrada sin esperas. */
        override suspend fun prepare(password: CharArray) = Unit
        /** No se utiliza al crear copias. */
        override suspend fun stage(uri: Uri): File = error("sin uso")
        /** No se utiliza al crear copias. */
        override suspend fun inspect(file: File, password: CharArray): BackupSummary = error("sin uso")
        /** No se utiliza al crear copias. */
        override suspend fun restore(file: File, password: CharArray) = error("sin uso")
    }
}
