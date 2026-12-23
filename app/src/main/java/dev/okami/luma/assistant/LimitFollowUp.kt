package dev.okami.luma.assistant

/**
 * Entiende «súbelo a 300» o «quítalo» justo después de hablar de un límite, sin el modelo.
 *
 * Cada petición empieza un tema nuevo para el modelo, así que no sabría a qué se refiere «lo».
 */
object LimitFollowUp {
    private val CHANGE = Regex("""^(?:(?:no|mejor|pues|y|vale|ahora)[, ]+)*(?:sube|baja|pon|deja|cambia|aumenta|reduce)(?:me)?l[oa] (?:a|en|hasta) |^(?:no[, ]+)?mejor (?:a |en )?\d""")
    private val REMOVE = Regex("""^(?:(?:no|mejor|pues|y|vale|ahora)[, ]+)*(?:quita|borra|elimina|anula)(?:me)?l[oa][.! ]*$""")

    /**
     * Interpreta el mensaje como un cambio del límite del que se acaba de hablar.
     *
     * Entradas: texto del usuario y categoría de ese límite. Salida: petición o `null` si es otra cosa
     * («súbelo a 300 y apunta 5 de café» tiene dos importes y lo decide el flujo normal).
     */
    fun find(userText: String, categoryId: String): ParsedRequest? {
        val clean = normalize(userText)
        if (REMOVE.containsMatchIn(clean)) return ParsedRequest.RemoveLimit(categoryId)
        if (!CHANGE.containsMatchIn(clean)) return null
        return SaidAmounts.find(clean).singleOrNull()?.let { ParsedRequest.SetLimit(categoryId, it.text) }
    }
}
