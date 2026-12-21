package dev.okami.luma.assistant

import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.DateTimeException
import java.time.LocalDate

/**
 * Fecha que el usuario dijo con palabras sencillas, leída sin el modelo.
 *
 * El modelo pequeño a veces escribe fechas rotas («20266-14»). Cuando eso pasa, Luma no adivina:
 * solo usa lo que el usuario dijo de forma inequívoca («hoy», «ayer», «anteayer», «el día 14»).
 */
object UserDateHint {
    private val dayOfMonth = Regex("""\bdia\s+(\d{1,2})\b""")

    /**
     * Busca una fecha dicha en el mensaje.
     *
     * Entradas: texto del usuario y hoy. Salida: fecha en formato visible `dd/MM/aaaa` o `null`.
     * Pasos: 1) «anteayer» antes que «ayer», que lo contiene; 2) «el día N» es ese día de este mes,
     * o del anterior si aún no ha llegado; 3) «hoy».
     */
    fun find(text: String, today: LocalDate): String? = findDate(text, today)?.let(TransactionDateCodec::format)

    /** Igual que [find], pero devuelve la fecha sin formatear. */
    fun findDate(text: String, today: LocalDate): LocalDate? {
        val clean = normalize(text)
        val words = clean.split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        return when {
            // 1. Palabras sueltas, no partes de otras.
            "anteayer" in words -> today.minusDays(2)
            "ayer" in words -> today.minusDays(1)
            // 2. Un día que no existe en el mes («día 31» en noviembre) no se ajusta: se descarta.
            dayOfMonth.containsMatchIn(clean) -> dayOfMonth.find(clean)?.groupValues?.get(1)?.toIntOrNull()?.let { day ->
                val thisMonth = runCatching { today.withDayOfMonth(day) }.getOrNull()
                if (thisMonth != null && !thisMonth.isAfter(today)) thisMonth
                else try {
                    today.minusMonths(1).withDayOfMonth(day)
                } catch (_: DateTimeException) {
                    null
                }
            }
            // 3. «hoy» al final: «ayer» o un día concreto mandan sobre él.
            "hoy" in words -> today
            else -> null
        }
    }
}
