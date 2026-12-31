package dev.okami.luma.ui.security

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.okami.luma.R
import dev.okami.luma.security.VaultStatus
import dev.okami.luma.ui.string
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
        val restoredText = string(R.string.vault_restored)
        composeRule.setContent { LumaTheme { LockedScreen(status, onUnlock = {}, restored = restored) } }
        composeRule.onNodeWithText(restoredText).assertDoesNotExist()

        composeRule.runOnIdle { restored = true }
        composeRule.onNodeWithText(restoredText).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.vault_unlock)).assertIsDisplayed()

        composeRule.runOnIdle { status = VaultStatus.DATABASE_ERROR }
        composeRule.onNodeWithText(restoredText).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.vault_database_error)).assertIsDisplayed()
    }
}
