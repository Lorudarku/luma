package dev.okami.luma.assistant

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LiteRtLmJniException
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/** Muestreo voraz (topK = 1): para rellenar campos no interesa la creatividad, sino repetir el mismo resultado. */
private val DETERMINISTIC_SAMPLER = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0, seed = 0)

/** Voraz con temperatura baja: mismo token elegido, pero con otra escala en el muestreador. */
private val LOW_TEMPERATURE_SAMPLER = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1, seed = 0)

/**
 * Por encima de este tamaño de tema se empieza uno nuevo antes de enviar: deja sitio para el
 * mensaje y una respuesta normal (unos 170 tokens la más larga de la batería) sin pasar de
 * [GPU_SAFE_CONTEXT_TOKENS]. Las instrucciones ocupan unos 1.650: con menos sitio, la respuesta a una
 * pregunta del modelo empezaría siempre un tema nuevo.
 */
private const val CONTEXT_RESET_TOKENS = GPU_SAFE_CONTEXT_TOKENS - 288

/** Límite de tokens de respuesta: veinte movimientos caben de sobra. */
private const val MAX_OUTPUT_TOKENS = 1024

/** Muestreo del modelo: voraz (por defecto), el que trae el archivo del modelo o voraz con temperatura baja. */
enum class SamplerMode { GREEDY, MODEL_DEFAULT, LOW_TEMPERATURE }

/** Backend con el que se ejecuta el modelo de texto; [AUTO] prueba GPU y cae a CPU si no carga o no responde. */
enum class EngineBackend { AUTO, GPU, CPU }

/**
 * Motor del asistente sobre LiteRT-LM con un modelo `.litertlm` local (Gemma 4 E2B).
 *
 * Todo ocurre en el dispositivo: no hay permiso de red ni telemetría. El runtime no ejecuta
 * herramientas por su cuenta (`automaticToolCalling = false`); solo devuelve lo que el modelo pide.
 * Un hilo propio serializa las llamadas nativas, que no son seguras entre hilos.
 *
 * Entradas: ruta del modelo, carpeta de caché privada de la app, backend preferido, si se recogen
 * medidas de rendimiento (solo la batería de evaluación lo activa) y si se pide razonar antes de
 * responder (`null` deja lo que diga el modelo), tamaño del contexto y si se carga el codificador
 * de audio para las notas de voz (los modelos solo de texto deben ir sin él), si el motor se recrea en
 * cada tema nuevo y a quién avisar si la GPU carga el modelo pero no responde y la CPU sí. Sirve para cualquier modelo `.litertlm` con
 * plantilla de herramientas, no solo Gemma; si el runtime no reconoce las llamadas, se leen del
 * texto con [TextToolCallParser].
 */
class LiteRtAssistantEngine(
    private val modelPath: String,
    private val cacheDir: String,
    private val backend: EngineBackend = EngineBackend.AUTO,
    private val collectStats: Boolean = false,
    private val thinking: Boolean? = null,
    private val maxNumTokens: Int? = null,
    private val withAudio: Boolean = true,
    private val freshEngineEachTopic: Boolean = false,
    private val constrainedDecoding: Boolean = false,
    private val samplerMode: SamplerMode = SamplerMode.GREEDY,
    private val onGpuUnusable: () -> Unit = {},
) : AssistantEngine {
    private val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "luma-assistant") }
    private val dispatcher = executor.asCoroutineDispatcher()
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    /** Backend que pide la próxima carga: el recibido, o CPU si la GPU ha fallado al responder. */
    @Volatile private var requestedBackend = backend

    @Volatile private var lastStats: ReplyStats? = null

    /** Backend que se usó al cargar, o `null` si aún no se ha cargado. */
    @Volatile var activeBackend: EngineBackend? = null
        private set

    /**
     * Inicializa el motor con el backend pedido; en [EngineBackend.AUTO], GPU y si el dispositivo no
     * la admite, CPU.
     *
     * Pasos: 1) silencia los registros nativos para que ningún mensaje acabe en Logcat y activa las
     * medidas si se pidieron; 2) prueba GPU; 3) si falla, libera lo creado y usa CPU.
     */
    @OptIn(ExperimentalApi::class) // Se desactiva la decodificación restringida: casi duplica la latencia y el parser ya valida.
    override suspend fun prepare() = withContext(dispatcher) {
        if (engine != null) return@withContext
        // 1. Los mensajes del usuario pueden contener datos financieros: el runtime solo registra errores.
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        ExperimentalFlags.enableConversationConstrainedDecoding = constrainedDecoding
        if (collectStats) ExperimentalFlags.enableBenchmark = true
        // 2-3. La GPU acelera mucho la lectura del prompt, pero no todos los fabricantes exponen OpenCL.
        val (created, used) = when (requestedBackend) {
            EngineBackend.GPU -> createEngine(Backend.GPU()) to EngineBackend.GPU
            EngineBackend.CPU -> createEngine(Backend.CPU()) to EngineBackend.CPU
            EngineBackend.AUTO -> runCatching { createEngine(Backend.GPU()) to EngineBackend.GPU }
                .getOrElse { createEngine(Backend.CPU()) to EngineBackend.CPU }
        }
        engine = created
        activeBackend = used
    }

    /**
     * Ejecuta una petición y, en [EngineBackend.AUTO], la repite en CPU si la GPU falla al responder.
     *
     * Entrada: petición completa, que carga el motor si hace falta. Salida: su resultado.
     * Efectos: tras un fallo, el motor sigue en CPU; se pierde el tema en curso, que vivía en la GPU.
     */
    private suspend fun <T> withCpuFallback(attempt: suspend () -> T): T = retryOnCpu(
        canSwitch = { requestedBackend == EngineBackend.AUTO && activeBackend == EngineBackend.GPU },
        switchToCpu = {
            withContext(dispatcher) {
                // Se libera antes de cargar de nuevo: dos modelos a la vez no caben en memoria.
                conversation?.close()
                conversation = null
                engine?.close()
                engine = null
                requestedBackend = EngineBackend.CPU
            }
        },
        onGpuUnusable = onGpuUnusable,
        attempt = attempt,
    )

    /**
     * Crea e inicializa un motor con el backend indicado; el audio, si se pide, va en CPU.
     *
     * Entrada: backend del modelo de texto. Salida: motor listo. Errores: propaga los del runtime.
     */
    private fun createEngine(backend: Backend): Engine {
        val created = Engine(EngineConfig(modelPath = modelPath, backend = backend, audioBackend = if (withAudio) Backend.CPU() else null, maxNumTokens = maxNumTokens, cacheDir = cacheDir))
        try {
            created.initialize()
        } catch (error: Exception) {
            created.close()
            throw error
        }
        return created
    }

    /**
     * Envía un mensaje escrito y recoge la respuesta completa.
     *
     * Pasos: 0) si el tema en curso se acerca a [GPU_SAFE_CONTEXT_TOKENS], empieza uno nuevo; si la GPU
     * falla en lo que sigue, se repite en CPU; 1) abre una conversación nueva si no hay tema en curso; 2) envía el mensaje, cancelando
     * el cálculo si la corrutina se cancela; una llamada ilegible cuenta como respuesta sin llamadas; 3) guarda las medidas si se piden; 4) convierte
     * llamadas o texto en [ModelReply].
     */
    override suspend fun send(text: String, context: AssistantContext): ModelReply {
        // 0. Pasado ese tamaño la GPU corrompe las respuestas: mejor perder el contexto que inventar cifras.
        if (usedContextTokens() > CONTEXT_RESET_TOKENS) startNewTopic()
        return withCpuFallback { sendInTopic(text, context) }
    }

    /** Pasos 1 a 4 de [send] en el backend actual. */
    private suspend fun sendInTopic(text: String, context: AssistantContext): ModelReply {
        prepare()
        return withContext(dispatcher) {
            // 1. Las instrucciones (fecha y categorías) se fijan al empezar cada tema.
            val active = conversation ?: requireNotNull(engine).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(context.instructions),
                    tools = context.toolSchemas.map { tool(SchemaTool(it)) },
                    samplerConfig = when (samplerMode) {
                        SamplerMode.GREEDY -> DETERMINISTIC_SAMPLER
                        SamplerMode.MODEL_DEFAULT -> null
                        SamplerMode.LOW_TEMPERATURE -> LOW_TEMPERATURE_SAMPLER
                    },
                    automaticToolCalling = false,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                )
            ).also { conversation = it }
            // 2. sendMessage bloquea este hilo; cancelProcess lo libera si el usuario cancela.
            val thinkingConfig = thinking?.let { ThinkingConfig(enableThinking = it) }
            val message = try {
                cancellableNative(active) { active.sendMessage(Contents.of(text), thinkingConfig = thinkingConfig) }
            } catch (error: LiteRtLmJniException) {
                if (!isUnreadableToolCall(error)) throw error
                // El modelo quiso usar una herramienta pero la escribió rota: Luma aún puede leer el mensaje.
                lastStats = null
                startNewTopic()
                return@withContext ModelReply.ToolCalls(emptyList())
            }
            // 3. Las medidas no deben romper una respuesta válida si el runtime no las ofrece.
            lastStats = if (collectStats) runCatching { active.readStats() }.getOrNull() else null
            // 4. Las llamadas mandan; algunos modelos las escriben como texto XML que el runtime no lee.
            val reply = message.textContent()
            val textCalls = if (message.toolCalls.isEmpty()) TextToolCallParser.parse(reply) else emptyList()
            when {
                message.toolCalls.isNotEmpty() -> ModelReply.ToolCalls(message.toolCalls.map { ToolCallRequest(it.name, it.arguments) })
                textCalls.isNotEmpty() -> ModelReply.ToolCalls(textCalls)
                else -> ModelReply.Text(reply)
            }
        }
    }

    /**
     * Transcribe en una conversación propia y sin herramientas, que se cierra al terminar.
     *
     * Pasos: 1) conversación con instrucciones de transcripción literal; 2) envía el audio;
     * 3) devuelve el texto o vacío si el modelo indica que no se oye nada. Si la GPU falla, se repite en CPU.
     */
    override suspend fun transcribe(wav: ByteArray, language: AssistantLanguage): String = withCpuFallback {
        prepare()
        withContext(dispatcher) {
            // 1. Separada del tema actual: transcribir no debe mezclarse con las peticiones.
            requireNotNull(engine).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(transcriber(language).instructions),
                    samplerConfig = DETERMINISTIC_SAMPLER,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                )
            ).use { active ->
                // 2. El audio solo existe en memoria y se descarta al volver.
                val message = cancellableNative(active) {
                    active.sendMessage(Contents.of(Content.AudioBytes(wav), Content.Text(transcriber(language).prompt)))
                }
                // 3. «-» es la respuesta pactada para un audio sin voz.
                message.textContent().takeUnless { it == NOTHING_HEARD }.orEmpty()
            }
        }
    }

    /** Distingue una llamada mal escrita por el modelo de un fallo del motor; el texto del error no se registra. */
    private fun isUnreadableToolCall(error: LiteRtLmJniException) = error.message?.contains(UNREADABLE_CALL) == true

    /** Medidas de la última respuesta de esta conversación, según el runtime. */
    override fun lastReplyStats(): ReplyStats? = lastStats

    /**
     * Lee las medidas del runtime de la última respuesta.
     *
     * Salida: [ReplyStats] con tiempos en ms; los valores no positivos se tratan como ausentes.
     * La API es experimental en el runtime: si cambia, solo se pierden las medidas.
     */
    @OptIn(ExperimentalApi::class)
    private fun Conversation.readStats(): ReplyStats {
        val info = getBenchmarkInfo()
        return ReplyStats(
            timeToFirstTokenMs = (info.timeToFirstTokenInSecond * 1000).roundToLong().takeIf { it > 0 },
            prefillTokens = info.lastPrefillTokenCount.takeIf { it > 0 },
            decodeTokens = info.lastDecodeTokenCount.takeIf { it > 0 },
            prefillTokensPerSecond = info.lastPrefillTokensPerSecond.takeIf { it > 0 },
            decodeTokensPerSecond = info.lastDecodeTokensPerSecond.takeIf { it > 0 },
        )
    }

    /** Une las partes de texto de una respuesta del modelo. */
    private fun com.google.ai.edge.litertlm.Message.textContent(): String =
        contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }.trim()

    /**
     * Ejecuta una llamada nativa bloqueante permitiendo cancelarla.
     *
     * Entradas: conversación activa y bloque. Salida: resultado del bloque.
     */
    private suspend fun <T> cancellableNative(active: Conversation, block: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { active.cancelProcess() } }
            val result = runCatching(block)
            if (continuation.isActive) continuation.resumeWith(result)
        }

    /**
     * Cierra la conversación actual para que el siguiente mensaje empiece de cero.
     *
     * Efectos: con [freshEngineEachTopic] también libera el motor; el siguiente mensaje lo recarga.
     */
    override fun startNewTopic() {
        executor.execute {
            conversation?.close()
            conversation = null
            // Algunos modelos heredan estado entre conversaciones: se recarga el motor (con caché, segundos).
            if (freshEngineEachTopic) {
                engine?.close()
                engine = null
            }
        }
    }

    /**
     * Tokens que ocupa ya el tema en curso (instrucciones, herramientas y turnos).
     *
     * Salida: recuento del runtime, o 0 si no hay tema o el runtime no lo da.
     */
    private suspend fun usedContextTokens(): Int = withContext(dispatcher) {
        conversation?.let { runCatching { it.getTokenCount() }.getOrDefault(0) } ?: 0
    }

    /** Solo hay voz si se cargó el codificador de audio. */
    override val supportsVoice: Boolean get() = withAudio

    /** Libera conversación, motor e hilo; el objeto no se reutiliza después. */
    override fun close() {
        executor.execute {
            conversation?.close()
            conversation = null
            engine?.close()
            engine = null
        }
        executor.shutdown()
    }

    /**
     * Espera a que [close] haya liberado el modelo. Solo para la evaluación, que carga un motor por
     * caso y no debe tener dos modelos en memoria a la vez; nunca se llama desde la interfaz.
     *
     * Entrada: tiempo máximo. Salida: `true` si terminó a tiempo.
     */
    fun awaitClosed(timeoutMs: Long): Boolean = executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

    /** Herramienta descrita por un esquema JSON fijo; nunca se ejecuta desde el runtime. */
    private class SchemaTool(private val schema: String) : OpenApiTool {
        /** Devuelve la descripción OpenAPI de la herramienta. */
        override fun getToolDescriptionJsonString(): String = schema

        /** No se usa: con `automaticToolCalling = false` la app decide y el usuario confirma. */
        override fun execute(paramsJsonString: String): String = "{}"
    }

    private companion object {
        /** Respuesta acordada cuando el audio no contiene voz. */
        const val NOTHING_HEARD = "-"

        /** Con esto empieza el error del runtime cuando no entiende la llamada que escribió el modelo. */
        const val UNREADABLE_CALL = "Failed to parse tool calls"

        /** Lo que se le pide al modelo para transcribir en un idioma. */
        class Transcriber(val instructions: String, val prompt: String)

        private val SPANISH_TRANSCRIBER = Transcriber(
            "Transcribes notas de voz en español de forma literal. No añades nada, no traduces y no respondes a lo que dicen. " +
                "Escribe las cantidades con cifras. Si no se oye a nadie hablar, respondes solo $NOTHING_HEARD",
            "Transcribe este audio.",
        )
        private val ENGLISH_TRANSCRIBER = Transcriber(
            "You transcribe voice notes in English word for word. You add nothing, you do not translate and you do not answer what they say. " +
                "Write amounts as figures. If nobody is heard speaking, you answer only $NOTHING_HEARD",
            "Transcribe this audio.",
        )

        /** Petición de transcripción en el idioma indicado. */
        fun transcriber(language: AssistantLanguage): Transcriber = when (language) {
            AssistantLanguage.SPANISH -> SPANISH_TRANSCRIBER
            AssistantLanguage.ENGLISH -> ENGLISH_TRANSCRIBER
        }
    }
}
