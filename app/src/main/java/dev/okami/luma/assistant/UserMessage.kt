package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/** Palabra de un texto ya normalizado. */
internal val MESSAGE_WORD = Regex("""[\p{L}\p{N}]+""")

/**
 * Lo que se puede leer de un mensaje sin el modelo: importes, fechas, quién paga y qué nombra.
 *
 * Entradas: texto del usuario, hoy y categorías locales. No guarda ni registra nada.
 */
class UserMessage(val raw: String, val today: LocalDate, val categories: List<Category>) {
    /** Texto en minúsculas y sin acentos; las posiciones de importes y fechas se refieren a él. */
    val clean = normalize(raw)

    /** Texto con sus letras originales para las notas; solo si coincide posición a posición con [clean]. */
    private val display = raw.trim().takeIf { it.length == clean.length } ?: clean
    val amounts = SaidAmounts.find(clean)
    val dates = UserDateHint.mentions(clean, today)

    /** Si habla de un periodo de varios días («la semana pasada») además de los días de [dates]. */
    val widerPeriod = UserDateHint.mentionsWiderPeriod(clean, dates)
    private val words = MESSAGE_WORD.findAll(clean).map { it.value }.toSet()

    /** Indica si el mensaje encaja con un patrón. */
    fun has(pattern: Regex) = pattern.containsMatchIn(clean)

    /** Indica si el mensaje tiene todas las palabras con contenido de [text], en singular o plural. */
    fun says(text: String): Boolean {
        val wanted = MESSAGE_WORD.findAll(normalize(text)).map { it.value }.filter { !isEmptyWord(it) }.toList()
        return wanted.isNotEmpty() && wanted.all { word -> words.any { singular(it) == singular(word) } }
    }

    /** Indica si el usuario dijo un importe. */
    fun saysAmount(text: String?) = text != null && amounts.any { sameAmount(it.text, text) }

    /** Último verbo de gasto o de ingreso de un trozo del mensaje; `null` si no hay ninguno. */
    fun flowIn(range: IntRange = clean.indices): TransactionType? =
        FLOW.findAll(clean.substring(range)).lastOrNull()?.let { if (it.groups[2] != null) TransactionType.INCOME else TransactionType.EXPENSE }

    /** Categoría que sugieren las palabras de un trozo del mensaje. */
    fun hintIn(range: IntRange = clean.indices): String? =
        CategoryHints.find(MESSAGE_WORD.findAll(clean.substring(range)).map { it.value }.toList(), categories)

    /** Texto original de un trozo del mensaje. */
    fun original(range: IntRange): String = display.substring(range).trim()

    /**
     * Nombra lo que describe un trozo del mensaje («Billete de tren»), con las letras originales.
     *
     * Entradas: trozo y palabras que no cuentan. Salida: texto o `null` si no nombra nada.
     * Pasos: 1) corta el trozo por signos, fechas, importes y conjunciones; 2) en cada parte quita de los
     * extremos las palabras sin contenido; 3) elige la que más palabras con contenido tiene.
     */
    fun nameIn(range: IntRange = clean.indices, ignored: Set<String> = emptySet()): String? {
        val masked = dates.map { it.range } + amounts.map { it.range }
        val parts = mutableListOf(mutableListOf<MatchResult>())
        var previousEnd = -1
        // 1. Las palabras del periodo tampoco nombran nada.
        MESSAGE_WORD.findAll(clean).filter { it.range.first in range }.forEach { token ->
            val word = token.value
            val hidden = masked.any { token.range.first in it } || word == "y" || word in ignored || word.all(Char::isDigit) || isPeriodWord(word)
            val broken = previousEnd >= 0 && clean.substring(previousEnd, token.range.first).any { it != ' ' }
            if (hidden || broken) parts += mutableListOf<MatchResult>()
            if (!hidden) parts.last() += token
            previousEnd = token.range.last + 1
        }
        // 2-3. «lo de la camiseta» → «camiseta».
        return parts.map { part -> part.dropWhile { isEmptyWord(it.value) }.dropLastWhile { isEmptyWord(it.value) } }
            .maxByOrNull { part -> part.count { !isEmptyWord(it.value) } }?.takeIf { it.isNotEmpty() }
            ?.let { part -> original(part.first().range.first..part.last().range.last) }
    }

    /**
     * Palabras de búsqueda: las del modelo si el usuario las dijo; si no, lo que nombra el mensaje.
     *
     * Entradas: texto del modelo y palabras que no describen el movimiento. Salida: texto o `null`.
     */
    fun searchText(model: String?, ignored: Set<String> = emptySet()): String? {
        val fromModel = model?.takeIf(::says)?.let { text ->
            MESSAGE_WORD.findAll(text).map { it.value }.filter { word ->
                val plain = normalize(word)
                !isEmptyWord(plain) && plain !in ignored && !plain.all(Char::isDigit) && !isPeriodWord(plain) &&
                    dates.none { mention -> MESSAGE_WORD.findAll(clean.substring(mention.range)).any { it.value == plain } }
            }.joinToString(" ")
        }?.ifEmpty { null }
        return fromModel ?: nameIn(ignored = ignored)
    }

    /** Palabra que en este mensaje solo describe un periodo. */
    private fun isPeriodWord(word: String) = widerPeriod && QuestionPeriodParser.isPeriodWord(word)

    companion object {
        /**
         * Quién paga a quién. El orden importa: «me ha cobrado» es un gasto aunque «cobrar» sea un ingreso,
         * y «me han pagado» es un ingreso aunque «pagar» sea un gasto. El grupo 2 son los ingresos.
         */
        val FLOW = Regex(
            """(\b(?:me|nos|se|te) (?:ha |han )?cobr\w+|\bcobra(?:n|ron)?\b|\bhe(?:mos)? (?:pagado|devuelto|prestado|dado)\b)""" +
                """|(\b(?:me|nos) (?:ha |han )?(?:pag|devuel|devol|ingres|regal|transfi|toca|reembols|(?:da|dan|dio|dado|dieron|toco)\b)\w*""" +
                """|\bcobr(?:e|o|amos|ado)\b|\bgan(?:e|ado)\b|\bvend(?:i|o|ido|imos)\b|\bingres(?:e|o|aron|ado)\b""" +
                """|\b(?:nomina|sueldo|devolucion|reembolso|venta)\b)""" +
                """|(\bgast(?:e|o|os|ado|amos|aron)\b|\bpagu?(?:e|o|ado|amos)\b|\bcompr(?:e|ado|amos|o)\b|\bcost(?:o|aron|ado)\b|\bcuesta\b|\b(?:devolvi|preste|inverti)\b)""",
        )

        /** Palabras que rodean lo que se compró pero no lo nombran. */
        private val EMPTY_WORDS = (
            "el la los las lo un una unos unas mi mis tu tus su sus de del al a en por para con y e o que se me te nos le les no si ya mas menos " +
                "he ha han hemos hoy ayer anteayer anoche este esta estos esas ese esa todo toda todos todas cada muy bien pues luego tambien solo " +
                "gasto gastos gaste gastado gastar gastamos ingreso ingresos ingrese ingresado ingresaron movimiento movimientos pago pague " +
                "pagado pagar pagaron pagamos compre comprado comprar compramos cobro cobre cobra cobrado cobran cobrar cobraron costo costado costaron cuesta " +
                "vale valia valio dejado deje eche echado puse puesto pon ponme ponlo ponla fue fueron era eran es son sido fui ido tengo tenia hay " +
                "apunta apuntame apuntalo anade anademe anota anotame registra crea creame crear borra borrame borralo borrala borrar elimina eliminalo eliminala " +
                "eliminar quita quitame quitalo quitala quitar anula anular cancela cancelar suprime cambia cambiame cambiar corrige corregir modifica modificar pasa " +
                "pasan mueve realidad equivoque equivocado error mal importe precio cantidad fecha dia dias mes meses mensual mensuales mensualmente semana semanas ano " +
                "ultimo ultima apuntado apuntada anotado anotada registrado registrada euros euro eur pavos pavo categoria categorias nota concepto limite limites tope presupuesto quiero quisiera necesito " +
                "favor porfa hola gracias hace otro otra desde hasta sobre total suscripcion cuota ahora antes despues algo dinero sino como cuando maximo " +
                "dado dan dio devuelto recibido recibi ganado gane uso"
            ).split(' ').toSet()

        /** Órdenes con sus pronombres: «elimíname», «apúntamelo», «bórramelas». */
        private val ORDER = Regex(
            """(?:quit|borr|elimin|anul|cancel|apunt|anot|registr|cambi|modific|agreg)(?:a|e|ar)(?:me|nos)?(?:l[oa]s?)?""" +
                """|(?:anad|suprim|corrig|met|pon)(?:e|er|a)?(?:me|nos)?(?:l[oa]s?)?""",
        )

        /** Indica si una palabra normalizada forma parte de la petición y no nombra nada. */
        private fun isEmptyWord(word: String) = word in EMPTY_WORDS || ORDER.matches(word)

        /** Compara dos importes por su valor exacto; un texto que no es un importe no es igual a nada. */
        fun sameAmount(a: String?, b: String?): Boolean {
            val left = decimal(a) ?: return false
            return decimal(b)?.compareTo(left) == 0
        }

        /** Valor exacto de un importe con coma decimal, o `null`. */
        fun decimal(text: String?): BigDecimal? = text?.replace(',', '.')?.toBigDecimalOrNull()
    }
}
