package dev.okami.luma.assistant

import com.google.ai.edge.litertlm.LiteRtLmJniException

/**
 * Repite en la CPU una petición al modelo que ha fallado en la GPU.
 *
 * En algunos dispositivos la GPU carga el modelo sin quejarse y después falla en cada respuesta (por
 * ejemplo, si falta OpenCL), así que comprobar la carga no basta.
 *
 * Entradas: si la petición corría en la GPU y se puede cambiar, cómo pasar a la CPU, a quién avisar de
 * que la GPU no sirve y la petición. Salida: su resultado. Errores: los que no son del runtime, incluida
 * la cancelación, y los de la CPU se propagan sin repetir nada.
 * Pasos: 1) intenta la petición; 2) si el runtime falla en la GPU, cambia a la CPU y la repite una sola
 * vez; 3) avisa solo si la CPU responde: si también falla, el problema no era la GPU.
 */
internal suspend fun <T> retryOnCpu(
    canSwitch: () -> Boolean,
    switchToCpu: suspend () -> Unit,
    onGpuUnusable: () -> Unit,
    attempt: suspend () -> T,
): T {
    // 1. Lo normal es que responda a la primera.
    try {
        return attempt()
    } catch (error: LiteRtLmJniException) {
        if (!canSwitch()) throw error
    }
    // 2. Fuera del catch, un segundo fallo llega tal cual a quien llama.
    switchToCpu()
    val result = attempt()
    // 3. Con una respuesta de la CPU ya se sabe que la culpa era de la GPU.
    onGpuUnusable()
    return result
}
