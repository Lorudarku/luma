package dev.okami.luma.assistant

import android.os.Process

/**
 * Indica si el asistente puede funcionar en este móvil.
 *
 * LiteRT-LM solo trae su librería nativa para 64 bits (arm64-v8a y x86_64). En un proceso de 32 bits
 * cargarla falla con un `LinkageError` que cerraría Luma, después de haber descargado el modelo.
 *
 * Salida: `true` si el proceso es de 64 bits; se mira el proceso y no el procesador porque un móvil
 * de 64 bits también puede ejecutar la app en 32.
 */
fun isAssistantSupported(): Boolean = Process.is64Bit()
