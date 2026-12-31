package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category

/**
 * Categoría de serie que corresponde a palabras corrientes, sin el modelo.
 *
 * Los modelos pequeños mandan la luz a Combustible o la farmacia a una categoría nueva. Una lista
 * corta de palabras inequívocas lo evita; todo lo demás lo sigue eligiendo el modelo. Solo apunta a
 * categorías de serie que sigan existiendo: nunca sustituye a una creada por el usuario.
 * Entrada: palabras del idioma del usuario; se obtiene de [AssistantLanguage.hints].
 */
class CategoryHints internal constructor(private val words: LanguageWords) {
    private val categoryByWord = words.categoryHints.flatMap { (id, list) -> list.map { it to id } }.toMap()

    /**
     * Categoría a la que apuntan unas palabras.
     *
     * Entradas: palabras normalizadas en el orden en que se dijeron y catálogo. Salida: identificador, o `null`
     * si no hay pistas o apuntan a categorías distintas («un café en el tren»): entonces decide el modelo.
     * Pasos: 1) dos palabras seguidas («cat food») mandan sobre cada una por separado; 2) el resto, de una en una.
     */
    fun find(said: List<String>, categories: List<Category>): String? {
        val found = mutableListOf<String?>()
        var index = 0
        while (index < said.size) {
            // 1. Las palabras de una pareja no vuelven a contar.
            val pair = said.getOrNull(index + 1)?.let { next -> hint(said[index] + " " + next) ?: hint(said[index] + " " + words.singular(next)) }
            // 2. Tal cual o en singular.
            found += pair ?: hint(said[index]) ?: hint(words.singular(said[index]))
            index += if (pair != null) 2 else 1
        }
        return found.filterNotNull().distinct().singleOrNull()?.takeIf { id -> categories.any { it.id == id } }
    }

    /** Categoría de una palabra o pareja que está en la lista. */
    private fun hint(text: String): String? = categoryByWord[text]
}
