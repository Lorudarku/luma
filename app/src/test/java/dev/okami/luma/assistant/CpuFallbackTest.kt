package dev.okami.luma.assistant

import com.google.ai.edge.litertlm.LiteRtLmJniException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Una GPU que carga el modelo pero no responde no debe dejar al usuario sin asistente. */
class CpuFallbackTest {
    private val events = mutableListOf<String>()
    private var onGpu = true

    /** Lanza una petición que en cada backend falla con el error indicado, o responde si es `null`. */
    private suspend fun ask(gpuError: Exception? = null, cpuError: Exception? = null): String = retryOnCpu(
        canSwitch = { onGpu },
        switchToCpu = { events += "cambio"; onGpu = false },
        onGpuUnusable = { events += "aviso" },
    ) {
        events += if (onGpu) "gpu" else "cpu"
        (if (onGpu) gpuError else cpuError)?.let { throw it }
        if (onGpu) "respuesta de la GPU" else "respuesta de la CPU"
    }

    /** Ejecuta la petición y devuelve el error con el que termina. */
    private suspend fun failureOf(gpuError: Exception? = null, cpuError: Exception? = null): Throwable? =
        runCatching { ask(gpuError, cpuError) }.exceptionOrNull()

    /** Si la GPU responde, no se toca nada. */
    @Test fun `keeps the gpu when it answers`() = runTest {
        assertEquals("respuesta de la GPU", ask())
        assertEquals(listOf("gpu"), events)
    }

    /** El fallo visto en el emulador: el modelo carga y cada respuesta falla. */
    @Test fun `repeats the request on the cpu when the gpu fails to answer`() = runTest {
        assertEquals("respuesta de la CPU", ask(gpuError = LiteRtLmJniException("Can not find OpenCL library on this device")))
        assertEquals(listOf("gpu", "cambio", "cpu", "aviso"), events)
    }

    /** Si la CPU también falla, se ve su error, no se insiste y la GPU no queda descartada. */
    @Test fun `does not blame the gpu when the cpu fails too`() = runTest {
        val cpuError = LiteRtLmJniException("sin memoria")
        assertSame(cpuError, failureOf(gpuError = LiteRtLmJniException("fallo"), cpuError = cpuError))
        assertEquals(listOf("gpu", "cambio", "cpu"), events)
    }

    /** Ya en la CPU no hay a dónde cambiar. */
    @Test fun `does not repeat a failure that is already on the cpu`() = runTest {
        onGpu = false
        val cpuError = LiteRtLmJniException("fallo")
        assertSame(cpuError, failureOf(cpuError = cpuError))
        assertEquals(listOf("cpu"), events)
    }

    /** Cancelar una respuesta no es un fallo de la GPU. */
    @Test fun `a cancelled request is not repeated`() = runTest {
        assertTrue(failureOf(gpuError = CancellationException("cancelada")) is CancellationException)
        assertEquals(listOf("gpu"), events)
    }
}
