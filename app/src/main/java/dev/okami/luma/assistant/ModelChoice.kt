package dev.okami.luma.assistant

/**
 * Modelos que Luma sabe descargar y cargar, con el archivo exacto de cada uno.
 *
 * Cada URL fija una revisión concreta de un repositorio público de Hugging Face y el SHA-256 del
 * archivo: si el servidor entregase otra cosa, Luma la descarta sin cargarla. Para cambiar un
 * modelo hay que actualizar URL, tamaño y huella juntos.
 *
 * - [id]: nombre estable que se guarda en preferencias; no se muestra.
 * - [supportsVoice]: si el modelo trae codificador de audio para las notas de voz.
 * - [thinking]: si se pide razonar antes de responder (`null` deja lo del modelo).
 * - [freshEngineEachTopic]: recrear el motor en cada tema; con LiteRT-LM anterior a 0.20 algunos
 *   modelos arrastran estado de la conversación anterior (LiteRT-LM#3165).
 */
enum class ModelChoice(
    val id: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val supportsVoice: Boolean,
    val thinking: Boolean?,
    val freshEngineEachTopic: Boolean,
) {
    /** Gemma 4 E2B de Google (Apache 2.0): texto y voz. Es el modelo por defecto. */
    GEMMA_4_E2B(
        id = "gemma-4-e2b",
        url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
            "0cf3bf1bda4b23e529296ca85ea8ba97807e027c/gemma-4-E2B-it.litertlm",
        sizeBytes = 2_588_147_712L,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        supportsVoice = true,
        thinking = null,
        freshEngineEachTopic = false,
    ),

    /** LFM3 1.7B de Liquid AI (LFM Open License v1.0): más ligero, solo texto. */
    LFM3_1_7B(
        id = "lfm3-1.7b",
        url = "https://huggingface.co/litert-community/LFM3-1.7B-LiteRT/resolve/" +
            "d2669d42afebbb04551ebd80cf26230dd994755e/LFM3-1.7B_mixed_int4_ekv4096.litertlm",
        sizeBytes = 1_441_693_696L,
        sha256 = "662dd1c3d844081ccfaaac8ee26daf477788f08aedbc7588d52465296064de64",
        supportsVoice = false,
        thinking = false,
        freshEngineEachTopic = true,
    );

    companion object {
        /**
         * Modelo que se usa si el usuario no ha elegido otro y el que se le recomienda: con las 278 frases de la
         * batería (25 de diciembre de 2026) acierta 265 y LFM3 251, y además entiende la voz.
         */
        val DEFAULT = GEMMA_4_E2B

        /**
         * Traduce el identificador guardado.
         *
         * Entrada: valor de preferencias, quizá ausente o de una versión antigua.
         * Salida: el modelo, o [DEFAULT] si no se reconoce.
         */
        fun fromId(id: String?): ModelChoice = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
