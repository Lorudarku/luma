package dev.okami.luma.assistant

/**
 * Entiende «súbelo a 300» o «quítalo» justo después de hablar de un límite, sin el modelo.
 *
 * Cada petición empieza un tema nuevo para el modelo, así que no sabría a qué se refiere «lo».
 * Entrada: idioma del usuario; se obtiene de [AssistantLanguage.limitFollowUp].
 */
class LimitFollowUp internal constructor(private val language: AssistantLanguage) {
    /**
     * Interpreta el mensaje como un cambio del límite del que se acaba de hablar.
     *
     * Entradas: texto del usuario y categoría de ese límite. Salida: petición o `null` si es otra cosa
     * («súbelo a 300 y apunta 5 de café» tiene dos importes y lo decide el flujo normal).
     */
    fun find(userText: String, categoryId: String): ParsedRequest? {
        val clean = language.clean(userText)
        if (language.words.followUps.removeLimit.containsMatchIn(clean)) return ParsedRequest.RemoveLimit(categoryId)
        if (!language.words.followUps.changeLimit.containsMatchIn(clean)) return null
        return language.amounts.find(clean).singleOrNull()?.let { ParsedRequest.SetLimit(categoryId, it.text) }
    }
}
