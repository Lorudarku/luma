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
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.tool
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Muestreo voraz (topK = 1): para rellenar campos no interesa la creatividad, sino repetir el mismo resultado. */
private val DETERMINISTIC_SAMPLER = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0, seed = 0)

/** Límite de tokens de respuesta: veinte movimientos caben de sobra. */
private const val MAX_OUTPUT_TOKENS = 1024

/**
 * Motor del asistente sobre LiteRT-LM con un modelo `.litertlm` local (Gemma 4 E2B).
 *
 * Todo ocurre en el dispositivo: no hay permiso de red ni telemetría. El runtime no ejecuta
 * herramientas por su cuenta (`automaticToolCalling = false`); solo devuelve lo que el modelo pide.
 * Un hilo propio serializa las llamadas nativas, que no son seguras entre hilos.
 *
 * Entradas: ruta del modelo y carpeta de caché privada de la app.
 */
class LiteRtAssistantEngine(
    private val modelPath: String,
    private val cacheDir: String,
) : AssistantEngine {
    private val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "luma-assistant") }
    private val dispatcher = executor.asCoroutineDispatcher()
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    /**
     * Inicializa el motor en GPU y, si el dispositivo no la admite, en CPU.
     *
     * Pasos: 1) silencia los registros nativos para que ningún mensaje acabe en Logcat; 2) prueba GPU;
     * 3) si falla, libera lo creado y usa CPU.
     */
    @OptIn(ExperimentalApi::class) // Se desactiva la decodificación restringida: casi duplica la latencia y el parser ya valida.
    override suspend fun prepare() = withContext(dispatcher) {
        if (engine != null) return@withContext
        // 1. Los mensajes del usuario pueden contener datos financieros: el runtime solo registra errores.
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        ExperimentalFlags.enableConversationConstrainedDecoding = false
        // 2-3. La GPU acelera mucho la lectura del prompt, pero no todos los fabricantes exponen OpenCL.
        engine = runCatching { createEngine(Backend.GPU()) }.getOrElse { createEngine(Backend.CPU()) }
    }

    /**
     * Crea e inicializa un motor con el backend indicado; el audio siempre va en CPU.
     *
     * Entrada: backend del modelo de texto. Salida: motor listo. Errores: propaga los del runtime.
     */
    private fun createEngine(backend: Backend): Engine {
        val created = Engine(EngineConfig(modelPath = modelPath, backend = backend, audioBackend = Backend.CPU(), cacheDir = cacheDir))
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
     * Pasos: 1) abre una conversación nueva si no hay tema en curso; 2) envía el mensaje, cancelando
     * el cálculo si la corrutina se cancela; 3) convierte llamadas o texto en [ModelReply].
     */
    override suspend fun send(text: String, context: AssistantContext): ModelReply {
        prepare()
        return withContext(dispatcher) {
            // 1. Las instrucciones (fecha y categorías) se fijan al empezar cada tema.
            val active = conversation ?: requireNotNull(engine).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(context.instructions),
                    tools = context.toolSchemas.map { tool(SchemaTool(it)) },
                    samplerConfig = DETERMINISTIC_SAMPLER,
                    automaticToolCalling = false,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                )
            ).also { conversation = it }
            // 2. sendMessage bloquea este hilo; cancelProcess lo libera si el usuario cancela.
            val message = cancellableNative(active) { active.sendMessage(Contents.of(text)) }
            // 3. Las llamadas mandan; el texto solo se usa si no hay ninguna.
            if (message.toolCalls.isNotEmpty()) {
                ModelReply.ToolCalls(message.toolCalls.map { ToolCallRequest(it.name, it.arguments) })
            } else {
                ModelReply.Text(message.textContent())
            }
        }
    }

    /**
     * Transcribe en una conversación propia y sin herramientas, que se cierra al terminar.
     *
     * Pasos: 1) conversación con instrucciones de transcripción literal; 2) envía el audio;
     * 3) devuelve el texto o vacío si el modelo indica que no se oye nada.
     */
    override suspend fun transcribe(wav: ByteArray): String {
        prepare()
        return withContext(dispatcher) {
            // 1. Separada del tema actual: transcribir no debe mezclarse con las peticiones.
            requireNotNull(engine).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(TRANSCRIBE_INSTRUCTIONS),
                    samplerConfig = DETERMINISTIC_SAMPLER,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                )
            ).use { transcriber ->
                // 2. El audio solo existe en memoria y se descarta al volver.
                val message = cancellableNative(transcriber) {
                    transcriber.sendMessage(Contents.of(Content.AudioBytes(wav), Content.Text(TRANSCRIBE_PROMPT)))
                }
                // 3. «-» es la respuesta pactada para un audio sin voz.
                message.textContent().takeUnless { it == NOTHING_HEARD }.orEmpty()
            }
        }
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

    /** Cierra la conversación actual para que el siguiente mensaje empiece de cero. */
    override fun startNewTopic() {
        executor.execute {
            conversation?.close()
            conversation = null
        }
    }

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
        const val TRANSCRIBE_INSTRUCTIONS =
            "Transcribes notas de voz en español de forma literal. No añades nada, no traduces y no respondes a lo que dicen. " +
                "Escribe las cantidades con cifras. Si no se oye a nadie hablar, respondes solo $NOTHING_HEARD"
        const val TRANSCRIBE_PROMPT = "Transcribe este audio."
    }
}
