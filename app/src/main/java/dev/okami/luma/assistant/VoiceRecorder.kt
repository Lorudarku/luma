package dev.okami.luma.assistant

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Frecuencia que esperan los codificadores de audio de Gemma. */
const val VOICE_SAMPLE_RATE = 16_000

/** Duración máxima de una nota de voz. */
const val MAX_VOICE_SECONDS = 30

private const val BYTES_PER_SAMPLE = 2
private const val WAV_HEADER_BYTES = 44

/**
 * Graba una nota de voz corta en memoria. Nada se escribe en disco ni sale del dispositivo.
 *
 * Uso: [record] graba hasta que se cancela la corrutina, se llama a [stop] o se alcanza
 * [MAX_VOICE_SECONDS]. El permiso de micrófono lo pide la pantalla antes de llamar.
 */
class VoiceRecorder {
    @Volatile private var stopRequested = false

    /** Pide terminar la grabación en curso; [record] devuelve lo grabado hasta ahora. */
    fun stop() {
        stopRequested = true
    }

    /**
     * Graba PCM de 16 bits mono y lo devuelve como WAV.
     *
     * Salida: bytes WAV, o `null` si no se pudo abrir el micrófono.
     * Pasos: 1) abre el micrófono; 2) lee bloques hasta parar o llegar al máximo; 3) libera el
     * micrófono siempre; 4) añade la cabecera WAV.
     */
    @SuppressLint("MissingPermission") // La pantalla solo llama tras conceder RECORD_AUDIO.
    suspend fun record(): ByteArray? = withContext(Dispatchers.IO) {
        stopRequested = false
        val minBuffer = AudioRecord.getMinBufferSize(VOICE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return@withContext null
        // 1. VOICE_RECOGNITION desactiva efectos pensados para llamadas que empeoran el reconocimiento.
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VOICE_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2)
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext null
        }
        val pcm = ByteArrayOutputStream()
        val maxBytes = VOICE_SAMPLE_RATE * BYTES_PER_SAMPLE * MAX_VOICE_SECONDS
        try {
            recorder.startRecording()
            // 2. Se lee hasta que el usuario suelta, cancela o se agota el tiempo.
            val buffer = ByteArray(minBuffer)
            while (coroutineContext.isActive && !stopRequested && pcm.size() < maxBytes) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read < 0) break
                pcm.write(buffer, 0, read)
            }
        } finally {
            // 3. El micrófono nunca queda abierto.
            runCatching { recorder.stop() }
            recorder.release()
        }
        // 4. El runtime espera un archivo de audio completo, no PCM crudo.
        wav(pcm.toByteArray())
    }

    companion object {
        /**
         * Envuelve PCM de 16 bits mono a [VOICE_SAMPLE_RATE] en un contenedor WAV.
         *
         * Entrada: muestras little-endian. Salida: archivo WAV completo en memoria.
         */
        fun wav(pcm: ByteArray): ByteArray {
            val byteRate = VOICE_SAMPLE_RATE * BYTES_PER_SAMPLE
            val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(36 + pcm.size)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII)); putInt(16)
                putShort(1) // PCM
                putShort(1) // mono
                putInt(VOICE_SAMPLE_RATE); putInt(byteRate)
                putShort(BYTES_PER_SAMPLE.toShort()); putShort(16)
                put("data".toByteArray(Charsets.US_ASCII)); putInt(pcm.size)
            }
            return header.array() + pcm
        }

        /** Segundos que dura un WAV generado por [wav]. */
        fun seconds(wav: ByteArray): Int = ((wav.size - WAV_HEADER_BYTES) / (VOICE_SAMPLE_RATE * BYTES_PER_SAMPLE)).coerceAtLeast(0)
    }
}
