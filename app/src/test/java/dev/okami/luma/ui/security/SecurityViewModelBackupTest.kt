package dev.okami.luma.ui.security

import android.net.Uri
import dev.okami.luma.MainDispatcherRule
import dev.okami.luma.R
import dev.okami.luma.security.BackupRepository
import dev.okami.luma.security.BackupSummary
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SecurityViewModelBackupTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val repository = Backups()
    private val model = SecurityViewModel(repository)

    /** Contraseña ficticia nueva en cada uso, porque el ViewModel la limpia. */
    private fun secret() = "contraseña ficticia de prueba".toCharArray()

    @Test
    /** Solo con la copia terminada se puede elegir destino; el aviso se entrega una vez y el secreto se limpia. */
    fun destinationIsOfferedOnlyOnceTheBackupIsReady() {
        val secret = secret()
        model.createBackup(secret)
        assertTrue(model.state.value.busy)
        assertNull(model.state.value.completion)

        repository.gate.complete(Unit)

        assertFalse(model.state.value.busy)
        assertEquals(SecurityCompletion.BACKUP_READY, model.consumeCompletion())
        assertNull(model.consumeCompletion())
        assertTrue(secret.all { it == '\u0000' })
    }

    @Test
    /** Una segunda pulsación no crea otra copia y también limpia su contraseña. */
    fun repeatedRequestIsIgnored() {
        val duplicate = secret()
        model.createBackup(secret())
        model.createBackup(duplicate)
        repository.gate.complete(Unit)

        assertEquals(1, repository.prepared)
        assertTrue(duplicate.all { it == '\u0000' })
    }

    @Test
    /** Si no se puede cifrar, no se ofrece destino: no llega a crearse ningún archivo. */
    fun failureNeverAsksForADestination() {
        val secret = secret()
        repository.gate.completeExceptionally(IllegalStateException("ficticio"))
        model.createBackup(secret)

        assertNull(model.consumeCompletion())
        assertEquals(R.string.security_failed, model.state.value.message)
        assertFalse(model.state.value.busy)
        assertTrue(secret.all { it == '\u0000' })
    }

    /** Repositorio ficticio cuya copia termina cuando el test lo decide. */
    private class Backups : BackupRepository {
        val gate = CompletableDeferred<Unit>()
        var prepared = 0
        /** Cuenta la petición y espera la señal del test. */
        override suspend fun prepare(password: CharArray) { prepared++; gate.await() }
        /** No se utiliza al crear copias. */
        override suspend fun stage(uri: Uri): File = error("sin uso")
        /** No se utiliza al crear copias. */
        override suspend fun inspect(file: File, password: CharArray): BackupSummary = error("sin uso")
        /** No se utiliza al crear copias. */
        override suspend fun restore(file: File, password: CharArray) = error("sin uso")
    }
}
