package dev.okami.luma.ui.security

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.R
import dev.okami.luma.security.BackupRepository
import dev.okami.luma.security.BackupSummary
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class SecurityCompletion { BACKUP_READY, RESTORED }
data class SecurityUiState(val busy: Boolean = false, val summary: BackupSummary? = null,
    val message: Int? = null, val completion: SecurityCompletion? = null)

/** Propietario de copias dentro de la sesión: la rotación no cancela operaciones ni guarda secretos en SavedState. */
class SecurityViewModel(private val repository: BackupRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(SecurityUiState())
    val state = mutableState.asStateFlow()
    private var staged: File? = null
    private var password: CharArray? = null

    /**
     * Cifra una copia nueva y avisa cuando está lista para elegir dónde guardarla.
     *
     * Entrada: secreto mutable, que se limpia siempre. Efectos: ignora un segundo envío; ver [BackupRepository.prepare].
     */
    fun createBackup(secret: CharArray) {
        if (state.value.busy) { secret.fill('\u0000'); return }
        discardPreview()
        mutableState.value = SecurityUiState(busy = true)
        viewModelScope.launch {
            try {
                repository.prepare(secret)
                mutableState.update { it.copy(completion = SecurityCompletion.BACKUP_READY) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                mutableState.update { it.copy(message = R.string.security_failed) }
            } finally {
                secret.fill('\u0000')
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Verifica una copia elegida; entradas documento y secreto mutable, nunca se conserva un String.
     * Efectos: protege doble envío antes de lanzar IO; guarda contraseña solo mientras se espera confirmar importación.
     */
    fun verify(document: Uri, secret: CharArray) {
        if (state.value.busy) { secret.fill('\u0000'); return }
        discardPreview()
        mutableState.value = SecurityUiState(busy = true)
        viewModelScope.launch {
            var retained = false
            try {
                val file = repository.stage(document)
                staged = file
                val summary = repository.inspect(file, secret)
                // Solo se conserva el array, para la confirmación.
                password = secret
                retained = true
                mutableState.update { it.copy(summary = summary) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                discardPreview()
                mutableState.update { it.copy(message = R.string.security_failed) }
            } finally {
                if (!retained) secret.fill('\u0000')
                if (!currentCoroutineContext().isActive) discardPreview()
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Restaura únicamente la copia verificada con su contraseña original; sin entradas financieras nuevas.
     * Efectos: sustitución transaccional, progreso retenido en rotación y evento de éxito consumible una vez.
     */
    fun confirmRestore() {
        if (state.value.busy || state.value.summary == null) return
        val file = staged ?: return
        val secret = password ?: return
        password = null
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                repository.restore(file, secret)
                staged = null
                mutableState.update { it.copy(summary = null, message = R.string.security_restored, completion = SecurityCompletion.RESTORED) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                mutableState.update { it.copy(summary = null, message = R.string.security_failed) }
            } finally {
                secret.fill('\u0000')
                discardPreview()
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    /** Cancela la previsualización si no hay escritura; efectos: borra staging/contraseña sin tocar la base. */
    fun cancelPreview() {
        if (state.value.busy) return
        discardPreview()
        mutableState.update { it.copy(summary = null) }
    }

    /** Consume el resultado sin suspender; salida evento o null; evita repetir la promoción al rotar. */
    fun consumeCompletion(): SecurityCompletion? {
        val result = state.value.completion
        mutableState.update { it.copy(completion = null) }
        return result
    }

    /** Muestra un aviso (contraseña no válida, resultado del guardado) o lo quita con `null`; no registra contenido. */
    fun showMessage(message: Int?) { mutableState.update { it.copy(message = message) } }

    /** Limpia referencias y staging cifrado; sin entradas; solo elimina el archivo propiedad de esta operación. */
    private fun discardPreview() {
        password?.fill('\u0000')
        password = null
        staged?.delete()
        staged = null
    }

    /** Al bloquear se cancela el scope y se destruyen secretos; la sesión no conserva la previsualización. */
    override fun onCleared() { discardPreview() }

    companion object {
        /**
         * Construye el propietario de copias con el repositorio de esta sesión.
         *
         * Entrada: repositorio de copias ligado a la base abierta.
         * Salida: factory sin referencias globales que solo construye [SecurityViewModel].
         */
        fun factory(repository: BackupRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { SecurityViewModel(repository) }
        }
    }
}
