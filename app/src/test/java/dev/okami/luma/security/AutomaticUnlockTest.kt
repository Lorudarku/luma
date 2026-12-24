package dev.okami.luma.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticUnlockTest {
    private val unlock = AutomaticUnlock()

    /** Abrir Luma bloqueada pide la autenticación sin tocar el botón. */
    @Test fun firstEntryAsksOnItsOwn() {
        assertTrue(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** Cancelar el aviso deja el botón: no se repite mientras no se salga de Luma. */
    @Test fun cancelledPromptIsNotRepeatedUntilLeaving() {
        unlock.consume()
        assertFalse(unlock.isDue(VaultStatus.LOCKED, authenticating = false))

        unlock.onStop(changingConfigurations = false, authenticating = false)
        assertTrue(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** Un giro tras cancelar no es una entrada nueva. */
    @Test fun rotationDoesNotRepeatACancelledPrompt() {
        unlock.consume()
        unlock.onStop(changingConfigurations = true, authenticating = false)
        assertFalse(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** Con el aviso abierto, la pantalla recreada lo pide otra vez para no perder el resultado. */
    @Test fun rotationWithOpenPromptAsksAgain() {
        unlock.consume()
        unlock.onStop(changingConfigurations = true, authenticating = true)
        assertTrue(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** Salir con el aviso abierto espera a que termine el anterior y entonces pide uno nuevo. */
    @Test fun leavingWithOpenPromptWaitsForItToFinish() {
        unlock.consume()
        unlock.onStop(changingConfigurations = false, authenticating = true)
        assertFalse(unlock.isDue(VaultStatus.LOCKED, authenticating = true))
        assertTrue(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** En Android 8-10 la credencial es otra pantalla: volver de ella cancelando no la abre de nuevo. */
    @Test fun returningFromCredentialScreenDoesNotReopenIt() {
        unlock.consume()
        unlock.onStop(changingConfigurations = false, authenticating = true)
        unlock.consume()
        assertFalse(unlock.isDue(VaultStatus.LOCKED, authenticating = false))
    }

    /** Ni una sesión abierta ni un error piden autenticación por su cuenta. */
    @Test fun onlyAsksWhileLockedWithoutErrors() {
        VaultStatus.entries.filter { it != VaultStatus.LOCKED }.forEach { status ->
            assertFalse(status.name, unlock.isDue(status, authenticating = false))
        }
    }
}
