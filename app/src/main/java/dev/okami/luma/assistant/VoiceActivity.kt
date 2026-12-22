package dev.okami.luma.assistant

import kotlin.math.sqrt

/** Cabecera WAV que antecede a las muestras. */
private const val WAV_HEADER = 44

/** Duración de cada ventana analizada: 50 ms a 16 kHz. */
private const val WINDOW_SAMPLES = 800

/** Energía (RMS en PCM de 16 bits) por encima de la cual una ventana se considera voz. */
private const val SPEECH_RMS = 600.0

/** Ventanas con voz necesarias: 0,3 s en total, para no reaccionar a un golpe aislado. */
private const val MIN_SPEECH_WINDOWS = 6

/**
 * Detector de voz determinista y sencillo, previo al modelo.
 *
 * Con silencio o ruido de fondo, un modelo pequeño puede «oír» movimientos que nadie dijo; por eso
 * un audio sin energía suficiente no se le envía.
 */
object VoiceActivity {
    /**
     * Indica si una nota de voz contiene, con probabilidad, alguien hablando.
     *
     * Entrada: WAV PCM de 16 bits little-endian y mono. Salida: `true` si hay suficientes ventanas
     * de 50 ms con energía de voz.
     * Pasos: 1) recorre ventanas de muestras; 2) calcula su RMS; 3) cuenta las que superan el umbral.
     */
    fun hasSpeech(wav: ByteArray): Boolean {
        val samples = (wav.size - WAV_HEADER) / 2
        var loudWindows = 0
        var start = 0
        // 1. Ventanas consecutivas de 50 ms.
        while (start + WINDOW_SAMPLES <= samples) {
            var sum = 0.0
            for (i in start until start + WINDOW_SAMPLES) {
                val offset = WAV_HEADER + i * 2
                val sample = ((wav[offset + 1].toInt() shl 8) or (wav[offset].toInt() and 0xFF)).toShort().toInt()
                sum += sample.toDouble() * sample
            }
            // 2-3. RMS de la ventana frente al umbral de voz.
            if (sqrt(sum / WINDOW_SAMPLES) >= SPEECH_RMS) loudWindows++
            if (loudWindows >= MIN_SPEECH_WINDOWS) return true
            start += WINDOW_SAMPLES
        }
        return false
    }
}
