package dev.okami.luma.assistant

/** Contexto de un tema nuevo: instrucciones de sistema y descripciones de herramientas. */
data class AssistantContext(val instructions: String, val toolSchemas: List<String>)

/** Llamada a herramienta tal y como la devuelve el modelo, sin validar. */
data class ToolCallRequest(val name: String, val arguments: Map<String, Any?>)

/** Respuesta del modelo: llamadas a herramientas o una frase (normalmente una pregunta). */
sealed interface ModelReply {
    /** El modelo propone una o varias acciones; vacío si quiso proponer algo pero no se puede leer. */
    data class ToolCalls(val calls: List<ToolCallRequest>) : ModelReply

    /** El modelo contesta con texto, p. ej. para pedir un dato que falta. */
    data class Text(val text: String) : ModelReply
}

/**
 * Medidas de la última respuesta, para comparar modelos en la batería de evaluación.
 *
 * Los tiempos se miden en milisegundos y las velocidades en tokens por segundo; no son importes.
 * Cualquier campo es `null` si el motor no lo ofrece.
 */
data class ReplyStats(
    val timeToFirstTokenMs: Long?,
    val prefillTokens: Int?,
    val decodeTokens: Int?,
    val prefillTokensPerSecond: Double?,
    val decodeTokensPerSecond: Double?,
)

/**
 * Motor que interpreta mensajes. La interfaz aísla el runtime concreto (hoy LiteRT-LM) para poder
 * cambiar de modelo sin tocar la app, y para probar el ViewModel con un motor falso.
 */
interface AssistantEngine {
    /**
     * Carga el modelo si aún no lo está. Puede tardar varios segundos.
     *
     * Efectos: reserva memoria del modelo hasta [close].
     */
    suspend fun prepare()

    /**
     * Envía un mensaje escrito dentro del tema actual y espera la respuesta completa.
     *
     * Entradas: texto del usuario y contexto que se usa si empieza un tema nuevo.
     * Salida: llamadas a herramientas o texto. Nunca escribe datos.
     */
    suspend fun send(text: String, context: AssistantContext): ModelReply

    /**
     * Transcribe una nota de voz a texto, sin herramientas y fuera del tema actual.
     *
     * Entradas: WAV PCM de 16 bits, mono, a 16 kHz, que solo vive en memoria, e idioma en el que se habla.
     * Salida: lo que se oye, o texto vacío si no se entiende nada.
     */
    suspend fun transcribe(wav: ByteArray, language: AssistantLanguage): String

    /**
     * Medidas de la última llamada a [send], si el motor las recoge.
     *
     * Salida: [ReplyStats] o `null`. Por defecto ningún motor mide nada; solo la evaluación lo pide.
     */
    fun lastReplyStats(): ReplyStats? = null

    /** Si el modelo entiende notas de voz; los modelos solo de texto ocultan el micrófono. */
    val supportsVoice: Boolean get() = true

    /** Olvida el contexto de la conversación; el siguiente mensaje empieza un tema nuevo. */
    fun startNewTopic()

    /** Libera el modelo y su memoria. */
    fun close()
}
