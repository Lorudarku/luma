package dev.okami.luma.ui.export

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.data.MovementExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Situación de la exportación a CSV. */
sealed interface ExportState {
    data object Idle : ExportState
    data object Writing : ExportState
    data class Done(val movements: Int) : ExportState
    data object Failed : ExportState
}

/** Lleva una exportación dentro de la sesión: girar la pantalla no la corta y bloquear la cancela. */
class ExportViewModel(private val exporter: MovementExporter) : ViewModel() {
    private val mutableState = MutableStateFlow<ExportState>(ExportState.Idle)
    val state = mutableState.asStateFlow()

    /**
     * Escribe los movimientos en el documento elegido; se ignora si ya hay una exportación en marcha.
     *
     * Entrada: URI del selector. Efectos: publica el resultado sin detallar el error del proveedor.
     */
    fun export(uri: Uri) {
        if (state.value == ExportState.Writing) return
        mutableState.value = ExportState.Writing
        viewModelScope.launch {
            mutableState.value = try {
                ExportState.Done(exporter.export(uri))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ExportState.Failed
            }
        }
    }

    companion object {
        /** Factory ligada al exportador de esta sesión. */
        fun factory(exporter: MovementExporter): ViewModelProvider.Factory = viewModelFactory {
            initializer { ExportViewModel(exporter) }
        }
    }
}
