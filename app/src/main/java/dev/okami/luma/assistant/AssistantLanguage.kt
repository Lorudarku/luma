package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import java.time.LocalDate

/**
 * Idioma en el que se habla con el asistente: el de los textos de Luma.
 *
 * Decide las instrucciones que recibe el modelo, cómo se transcribe la voz y las palabras con las que se
 * contrasta su respuesta. El modelo es el mismo archivo en todos los idiomas. Para añadir otro hacen falta
 * su [LanguageWords], sus instrucciones y su propia batería de evaluación.
 */
enum class AssistantLanguage(private val tag: String) {
    SPANISH("es"),
    ENGLISH("en");

    /** Vocabulario del idioma; se carga la primera vez que hace falta. */
    internal val words: LanguageWords get() = when (this) {
        SPANISH -> SpanishWords
        ENGLISH -> EnglishWords
    }

    /** Lector de importes. */
    val amounts by lazy { SaidAmounts(words.amounts) }

    /** Lector de días concretos. */
    val dates by lazy { UserDateHint(words.dates) }

    /** Lector de periodos. */
    val periods by lazy { QuestionPeriodParser(this) }

    /** Categorías de serie que sugieren las palabras del usuario. */
    val hints by lazy { CategoryHints(words) }

    /** Preguntas sobre lo guardado. */
    val questions by lazy { QuestionResolver(this) }

    /** Contraste de la respuesta del modelo con lo que dijo el usuario. */
    val refiner by lazy { RequestRefiner(this) }

    /** Cambios del límite del que se acaba de hablar. */
    val limitFollowUp by lazy { LimitFollowUp(this) }

    /** Prepara un mensaje del usuario para leerlo: minúsculas, sin acentos y con la misma longitud que tendría el original sin espacios en los extremos. */
    fun clean(text: String): String = words.tidy(normalize(text))

    /**
     * Contexto de un tema nuevo para el modelo.
     *
     * Entradas: hoy y catálogo de categorías. Salida: instrucciones y herramientas en este idioma.
     */
    fun context(today: LocalDate, categories: List<Category>): AssistantContext = when (this) {
        SPANISH -> AssistantContext(buildAssistantInstructions(today, categories), assistantToolSchemas(today, categories.map { it.name }))
        ENGLISH -> AssistantContext(englishInstructions(today, categories), englishToolSchemas(categories.map { it.name }))
    }

    companion object {
        /** Idioma de una etiqueta como «es»; inglés si no hay reglas para ella, igual que los textos de Luma. */
        fun fromTag(tag: String): AssistantLanguage = entries.firstOrNull { it.tag == tag } ?: ENGLISH
    }
}
