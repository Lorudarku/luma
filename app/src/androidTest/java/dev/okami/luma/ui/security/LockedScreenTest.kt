package dev.okami.luma.ui.security

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.okami.luma.security.VaultStatus
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Rule
import org.junit.Test

class LockedScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var status by mutableStateOf(VaultStatus.LOCKED)
    private var restored by mutableStateOf(false)

    @Test
    /** Tras restaurar, el bloqueo dice que fue bien y qué falta; un fallo al abrir se dice antes que eso. */
    fun restoredBackupIsConfirmedUntilThereIsAnError() {
        composeRule.setContent { LumaTheme { LockedScreen(status, onUnlock = {}, restored = restored) } }
        composeRule.onNodeWithText(RESTORED).assertDoesNotExist()

        composeRule.runOnIdle { restored = true }
        composeRule.onNodeWithText(RESTORED).assertIsDisplayed()
        composeRule.onNodeWithText("Desbloquear").assertIsDisplayed()

        composeRule.runOnIdle { status = VaultStatus.DATABASE_ERROR }
        composeRule.onNodeWithText(RESTORED).assertDoesNotExist()
        composeRule.onNodeWithText("LUMA-DB", substring = true).assertIsDisplayed()
    }

    private companion object {
        const val RESTORED = "Copia restaurada. Desbloquea Luma para ver tus datos."
    }
}
