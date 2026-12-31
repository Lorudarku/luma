package dev.okami.luma.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Vocabulario español. Las palabras van sin acentos, como las deja [normalize]. */
internal object SpanishWords : LanguageWords {
    override val messages = SpanishMessages
    override val amounts = SpanishAmounts
    override val dates = SpanishDates
    override val periods = SpanishPeriods
    override val questions = SpanishQuestions
    override val requests = SpanishRequests
    override val followUps = SpanishFollowUps

    override val categoryHints = mapOf(
        "default-food" to "super supermercado mercado compra fruta fruteria verdura verduleria carne carniceria pescado pescaderia pan " +
            "panaderia leche huevos comida alimentacion mercadona carrefour lidl aldi eroski consum alcampo hipercor",
        "default-tech" to "movil telefono ordenador portatil tablet auriculares cargador teclado raton monitor pantalla impresora consola " +
            "informatica software electronica televisor tele smartwatch",
        "default-eating-out" to "restaurante bar cafeteria cafe cena cene cenar cenamos comimos desayune desayunamos almorce merende almuerzo desayuno merienda tapas cana canas cerveza cervezas vino " +
            "tostada bocadillo hamburguesa pizza pizzeria kebab sushi helado burger menu glovo",
        "default-fuel" to "gasolina gasoil gasoleo diesel carburante combustible gasolinera repostar reposte",
        "default-home" to "alquiler hipoteca luz gas electricidad calefaccion comunidad ibi casa piso internet fibra wifi mueble " +
            "muebles ferreteria fontanero electricista",
        "default-transport" to "taxi uber cabify bus autobus metro tren renfe tranvia avion vuelo parking aparcamiento peaje taller coche " +
            "moto itv patinete",
        "default-health" to "farmacia medico dentista medicina medicinas medicamento medicamentos optica gafas fisio fisioterapeuta " +
            "psicologo hospital clinica lentillas gimnasio gym",
        "default-leisure" to "cine teatro concierto museo netflix spotify hbo disney videojuego juego steam discoteca copa copas fiesta " +
            "libro entrada festival partido",
    ).mapValues { (_, words) -> words.split(' ').toSet() }

    /** En español el texto normalizado ya vale tal cual. */
    override fun tidy(text: String): String = text

    /**
     * Forma singular aproximada de una palabra normalizada («cafes» → «cafe», «trenes» → «tren»).
     *
     * Vale como prefijo del singular, que es como se busca en las notas; las palabras cortas no cambian.
     */
    override fun singular(word: String): String = when {
        word.length < 5 || !word.endsWith("s") -> word
        word.length > 5 && word.endsWith("es") && word[word.length - 3] in "lnrdjs" -> word.dropLast(2)
        else -> word.dropLast(1)
    }
}

/** Quién paga a quién y qué palabras no nombran nada. */
internal object SpanishMessages : MessageWords {
    /**
     * Quién paga a quién. El orden importa: «me ha cobrado» es un gasto aunque «cobrar» sea un ingreso,
     * y «me han pagado» es un ingreso aunque «pagar» sea un gasto. El grupo 2 son los ingresos.
     */
    override val flow = Regex(
        """(\b(?:me|nos|se|te) (?:ha |han )?cobr\w+|\bcobra(?:n|ron)?\b|\bhe(?:mos)? (?:pagado|devuelto|prestado|dado)\b)""" +
            """|(\b(?:me|nos) (?:ha |han )?(?:pag|devuel|devol|ingres|regal|transfi|toca|reembols|(?:da|dan|dio|dado|dieron|toco)\b)\w*""" +
            """|\bcobr(?:e|o|amos|ado)\b|\bgan(?:e|ado)\b|\bvend(?:i|o|ido|imos)\b|\bingres(?:e|o|aron|ado)\b""" +
            """|\b(?:nomina|sueldo|devolucion|reembolso|venta)\b)""" +
            """|(\bgast(?:e|o|os|ado|amos|aron)\b|\bpagu?(?:e|o|ado|amos)\b|\bcompr(?:e|ado|amos|o)\b|\bcost(?:o|aron|ado)\b|\bcuesta\b|\b(?:devolvi|preste|inverti)\b)""",
    )

    /** Palabras que rodean lo que se compró pero no lo nombran. */
    override val emptyWords = (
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
    override val order = Regex(
        """(?:quit|borr|elimin|anul|cancel|apunt|anot|registr|cambi|modific|agreg)(?:a|e|ar)(?:me|nos)?(?:l[oa]s?)?""" +
            """|(?:anad|suprim|corrig|met|pon)(?:e|er|a)?(?:me|nos)?(?:l[oa]s?)?""",
    )

    override val conjunctions = setOf("y")
    override val nameJoiners = ""
}

/** Importes con cifras o letras: «12,50», «veinte euros», «doce con cincuenta». */
internal object SpanishAmounts : AmountWords {
    private const val MONTHS = "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre"
    private const val CURRENCY = """\s*(?:€|euros?\b|eur\b|pavos?\b)"""
    override val currencyAfter = Regex("^$CURRENCY")
    override val currencyEnd = Regex("(?:$CURRENCY| centimos?)$")

    /** Números que son fechas, plazos u horas y nunca importes. */
    override val notAmounts = listOf(
        Regex("""\bdias?\s+\d{1,2}\b"""),
        Regex("""\b\d{1,2}\s+de\s+(?:cada|$MONTHS)\b(?:\s+(?:de\s+|del\s+)?20\d{2}\b)?"""),
        Regex("""\b(?:$MONTHS|ano|en)\s+(?:de\s+|del\s+)?20\d{2}\b(?!$CURRENCY)"""),
        Regex("""\b(?:hace|ultim[oa]s)\s+\d{1,3}\s+(?:dias?|semanas?|mes(?:es)?|anos?)\b"""),
        Regex("""\bel\s+\d{1,2}\b(?![.,]\d)(?!$CURRENCY)"""),
        Regex("""\b(?:a las\s+)?\d{1,2}:\d{2}\b"""),
        Regex("""\d+(?:[.,]\d+)?\s*%|(?:\d+|\p{L}+) por ciento\b"""),
    )

    /** Palabras que pueden seguir a un importe sin moneda; cualquier otra lo convierte en cantidad («2 entradas»). */
    override val afterAmount = setOf(
        "de", "del", "en", "por", "para", "y", "e", "o", "al", "a", "el", "la", "los", "las", "un", "una", "con", "mas", "menos",
        "cada", "hoy", "ayer", "anteayer", "anoche", "esta", "este", "todos", "no", "que", "se", "lo", "me", "mi", "mis", "mensual",
        "mensuales", "como", "fue", "fueron", "era", "eran", "sino", "entre", "desde", "hasta",
    )

    private val UNITS = mapOf(
        "un" to 1, "uno" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8,
        "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13, "catorce" to 14, "quince" to 15, "dieciseis" to 16,
        "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20, "veintiun" to 21, "veintiuno" to 21, "veintidos" to 22,
        "veintitres" to 23, "veinticuatro" to 24, "veinticinco" to 25, "veintiseis" to 26, "veintisiete" to 27, "veintiocho" to 28,
        "veintinueve" to 29, "treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80,
        "noventa" to 90, "cien" to 100, "ciento" to 100, "doscientos" to 200, "trescientos" to 300, "cuatrocientos" to 400,
        "quinientos" to 500, "seiscientos" to 600, "setecientos" to 700, "ochocientos" to 800, "novecientos" to 900,
    )

    // Números con letras, de menor a mayor: «cuarenta y dos», «ciento cincuenta», «mil doscientos».
    private val WORDS_TO_99 = UNITS.filterValues { it < 100 }
    private val TENS = UNITS.filterValues { it in 20..90 && it % 10 == 0 }.keys.joinToString("|", "(?:", ")")
    private val UP_TO_9 = UNITS.filterValues { it < 10 }.keys.sortedByDescending { it.length }.joinToString("|", "(?:", ")")
    private val UP_TO_99 = "(?:$TENS y $UP_TO_9|${WORDS_TO_99.keys.sortedByDescending { it.length }.joinToString("|")})"
    private val HUNDREDS = UNITS.filterValues { it >= 100 }.keys.sortedByDescending { it.length }.joinToString("|", "(?:", ")")
    private val UP_TO_999 = "(?:$HUNDREDS(?: $UP_TO_99)?|$UP_TO_99)"
    private val WHOLE = "(?:(?:$UP_TO_999 )?mil(?: $UP_TO_999)?|$UP_TO_999)"

    /**
     * Precios dichos en voz alta, con cifras o letras: «veinte euros», «23 euros con 50», «doce con
     * cincuenta», «uno ochenta», «3 euros y 20 céntimos». Grupos: 1 y 2, euros; 3, moneda; 4 a 6, céntimos.
     */
    override val spoken = Regex(
        """(?<![\p{L}\d.,:-])(?:(\d+(?:\.\d{3})*)|($WHOLE))\b(?![.,:]\d)($CURRENCY)?""" +
            """(?: con (\d{2}|$UP_TO_99)\b(?![.,]\d)(?: centimos?\b|$CURRENCY)?| y (\d{1,2}|$UP_TO_99) centimos?\b| ($UP_TO_99)\b(?:$CURRENCY)?)?""",
    )

    /** «50 céntimos» sin euros delante. */
    override val onlyCents = Regex("""\b(\d{1,2}|$UP_TO_99) centimos?\b""")

    /** «Las cuatro treinta» es una hora. */
    override val clockBefore = Regex("""\blas $""")
    override val dateAfter = Regex("""^ de (?:$MONTHS)\b""")

    private val ANY_AMOUNT = "(?:\\d+(?:[.,]\\d+)?|$WHOLE)\\b(?![.,]\\d)(?:$CURRENCY)?"

    /** «Unos 20 o 30 euros», «entre 10 y 15», «40 y pico»: no se sabe cuánto fue. */
    override val either = Regex("""(?<![\d.,])$ANY_AMOUNT o $ANY_AMOUNT|\bentre $ANY_AMOUNT y $ANY_AMOUNT|(?<![\d.,])$ANY_AMOUNT y (?:pico|algo)\b""")

    /** «Con un 25 % de descuento», detrás de un precio «de 40 euros» o que «costaba 40». */
    override val discount = Regex("""\b(\d{1,2}|$UP_TO_99)\s*(?:%|por ciento) (?:de )?(?:descuento|dto|rebaja|menos)\b""")
    override val listPriceBefore = Regex("""\b(?:de|costaba|costaban|valia|valian) $""")

    /** «Tres entradas a 9 euros»: cuántas y a cuánto cada una. */
    override val each = listOf(Regex("""(?<!\bdia )(?<!\bel )\b(\d{1,2}|${WORDS_TO_99.keys.joinToString("|")}) \p{L}{2,}s(?: \p{L}+){0,3}? a $""") to Regex(""))

    /**
     * Valor de una cantidad escrita con letras.
     *
     * Entrada: p. ej. «mil doscientos treinta y cinco». Salida: 1235, o `null` si no es un número positivo.
     */
    override fun valueOf(words: String): Int? {
        var total = 0
        var group = 0
        words.split(Regex("\\s+")).filter { it != "y" }.forEach { word ->
            if (word == "mil") {
                total += group.coerceAtLeast(1) * 1000
                group = 0
            } else group += UNITS[word] ?: return null
        }
        return (total + group).takeIf { it > 0 }
    }
}

/** Días concretos: «ayer», «el sábado», «hace tres días», «el 3 de diciembre». */
internal object SpanishDates : DateWords {
    /** «Ayer» y sus erratas al teclear deprisa. */
    private val YESTERDAY = Regex("ayer|ayr|aier|hayer|ayet")
    private val dayOfMonth = Regex("""\bdia\s+(\d{1,2})\b""")

    private const val MONTH_NAMES = "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre"
    private val SMALL_NUMBERS = listOf("un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez")
    private val NUMBER = "(\\d{1,2}|una|${SMALL_NUMBERS.joinToString("|")})"
    private val WEEKDAYS = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")

    /** Expresiones de un día concreto, de la más específica a la más general, y cómo se calculan. */
    override val expressions: List<Pair<Regex, (MatchResult, LocalDate) -> LocalDate?>> = listOf(
        Regex("\\b(?:anteayer|antes de ayer)\\b") to { _, today -> today.minusDays(2) },
        Regex("\\b(?:$YESTERDAY|anoche)\\b") to { _, today -> today.minusDays(1) },
        Regex("\\b(?:hoy|esta (?:manana|tarde|noche))\\b") to { _, today -> today },
        Regex("\\bhace $NUMBER dias?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusDays(it) } },
        Regex("\\bhace $NUMBER semanas?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusWeeks(it) } },
        Regex("\\bhace $NUMBER mes(?:es)?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusMonths(it) } },
        Regex("\\bhace $NUMBER anos?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusYears(it) } },
        Regex("\\b(\\d{1,2}) de ($MONTH_NAMES)\\b") to { match, today ->
            pastDay(match.groupValues[1].toInt(), today) { it.withMonth(MONTH_NAMES.split('|').indexOf(match.groupValues[2]) + 1) }
        },
        Regex("\\bdia (\\d{1,2})\\b(?! de cada)") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("\\bel (\\d{1,2})\\b(?![.,]\\d)(?!\\s*(?:€|eur|pavo|de cada))") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("\\b(${WEEKDAYS.joinToString("|")})\\b(?: pasado)?(?! que viene| proximo)") to { match, today ->
            today.with(TemporalAdjusters.previous(DayOfWeek.of(WEEKDAYS.indexOf(match.groupValues[1]) + 1)))
        },
    )

    /** Palabras de un periodo que no es un solo día («la semana pasada», «en noviembre»). */
    override val widerPeriod = Regex("\\b(?:semanas?|mes(?:es)?|finde|fin de semana|puente|anos?|pasad[oa]s?|$MONTH_NAMES)\\b")

    /**
     * Día suelto que se dice con palabras inequívocas.
     *
     * Entradas: texto normalizado y hoy. Salida: fecha o `null`.
     * Pasos: 1) «anteayer» antes que «ayer», que lo contiene; 2) «el día N» es ese día de este mes,
     * o del anterior si aún no ha llegado; 3) «hoy».
     */
    override fun singleDay(clean: String, today: LocalDate): LocalDate? {
        val words = clean.split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        return when {
            // 1. Palabras sueltas, no partes de otras.
            "anteayer" in words -> today.minusDays(2)
            words.any(YESTERDAY::matches) -> today.minusDays(1)
            // 2. Un día que no existe en el mes («día 31» en noviembre) no se ajusta: se descarta.
            dayOfMonth.containsMatchIn(clean) -> dayOfMonth.find(clean)?.groupValues?.get(1)?.toIntOrNull()?.let { dayBefore(it, today) }
            // 3. «hoy» al final: «ayer» o un día concreto mandan sobre él.
            "hoy" in words -> today
            else -> null
        }
    }

    /** En español el día del mes se dice con cifras. */
    override fun dayNumber(text: String): Int? = text.toIntOrNull()

    /** Número pequeño en cifras o letras. */
    private fun number(text: String): Long? =
        text.toLongOrNull() ?: if (text == "una") 1L else SMALL_NUMBERS.indexOf(text).takeIf { it >= 0 }?.plus(1L)
}

/** Periodos: «el mes pasado», «de enero a marzo», «los últimos 30 días». */
internal object SpanishPeriods : PeriodWords {
    override val months = listOf(
        "enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre",
    )
    override val weekdays = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")
    override val numbers = mapOf("dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "diez" to 10, "doce" to 12)
    override val otherMonths = mapOf("setiembre" to 9)
    private val MONTH = months.joinToString("|", "(", "|setiembre)")
    private val YEAR = """(?:\s+(?:de\s+|del\s+)?(20\d{2}))?"""

    override val dayRange = Regex("""\b(?:del?|entre el|desde el)\s+(\d{1,2})\s+(?:al?|y el|hasta el)\s+(\d{1,2})\s+de\s+$MONTH\b$YEAR""")
    override val dayOfMonth = Regex("""\b(\d{1,2})\s+de\s+$MONTH\b$YEAR""")
    override val monthRange = Regex("""\b(?:de|desde|entre)\s+$MONTH\s+(?:a|hasta|y)\s+$MONTH\b$YEAR""")
    override val sinceMonth = Regex("""\bdesde\s+(?:el mes de\s+)?$MONTH\b$YEAR""")
    override val singleMonth = Regex("""\b$MONTH\b$YEAR""")
    override val lastUnits = Regex("""\b(?:ultim[oa]s|pasad[oa]s)\s+(\d{1,3}|${numbers.keys.joinToString("|")})\s+(dias|semanas|meses|anos)\b""")
    override val units = mapOf("dias" to ChronoUnit.DAYS, "semanas" to ChronoUnit.WEEKS, "meses" to ChronoUnit.MONTHS, "anos" to ChronoUnit.YEARS)
    override val lastWeek = Regex("""\b(?:semana (?:pasada|anterior)|ultima semana)\b""")
    override val lastMonth = Regex("""\b(?:mes (?:pasado|anterior)|ultimo mes)\b""")
    override val lastYear = Regex("""\b(?:ano (?:pasado|anterior)|ultimo ano)\b""")
    override val weekend = Regex("""\bfin(?:de| de semana)\b""")
    override val past = "pasado"
    override val thisWeek = Regex("""\besta semana\b""")
    override val thisMonth = Regex("""\b(?:este|del) mes\b""")
    override val thisYear = Regex("""\b(?:este|del) ano\b""")
    override val everything = Regex("""\b(?:siempre|en total|historico|desde el principio|desde que)\b""")

    /** Palabras que forman parte de un periodo y no de lo que se busca («¿y el mes pasado?»). */
    override val periodWords = (months + weekdays + numbers.keys + listOf(
        "setiembre", "hoy", "ayer", "anteayer", "dia", "dias", "semana", "semanas", "mes", "meses", "ano", "anos",
        "pasado", "pasada", "pasados", "pasadas", "anterior", "ultimo", "ultima", "ultimos", "ultimas",
        "este", "esta", "desde", "hasta", "entre", "fin", "finde", "siempre", "total", "historico", "principio",
    )).toSet()

    /** En español las fechas ya van en el orden que esperan las expresiones. */
    override fun arrange(clean: String): String = clean
}

/** Preguntas: «¿cuánto he gastado?», «¿en qué se me va el dinero?». */
internal object SpanishQuestions : QuestionWords {
    /** «¿Y en octubre?», «y en transporte»: continúa la pregunta anterior. */
    override val followUp = Regex("""^[¿\s]*y\s+(.+)$""")

    /**
     * Qué dato pide la frase, de lo más concreto a lo más general; gana el primero que encaja.
     *
     * Los modelos pequeños confunden «total» con «reparto»; estas palabras no dejan duda.
     */
    override val metrics = listOf(
        QuestionMetric.LIMIT to Regex("""\b(?:limites?|topes?|presupuestos?)\b|\b(?:puedo|podria) gastar\b"""),
        QuestionMetric.BALANCE_NOW to Regex("""\bcuanto (?:dinero |saldo )?(?:tengo|hay)\b(?! gast| ahorr)|\b(?:mi saldo|saldo actual)\b"""),
        QuestionMetric.LARGEST to Regex("""\b(?:mayor gasto|gasto mas (?:grande|alto|caro)|mas caro)\b"""),
        QuestionMetric.BY_CATEGORY to Regex("""\ben que (?:cosas? )?(?:me |se )?(?:he |han |ha |mas |va |gast)|\bpor categorias?\b"""),
        QuestionMetric.LATEST to Regex("""\bcuando\b|\bultima vez\b|\bultim[oa] (?:gasto|pago|ingreso|movimiento|compra)\b"""),
        QuestionMetric.LEFT_OVER to Regex("""\b(?:sobr|ahorr|queda)"""),
        QuestionMetric.SPENT to Regex("""\b(?:gast|pague|pagado|me cobr|han cobr)"""),
        QuestionMetric.RECEIVED to Regex("""\b(?:ingres|cobr|gane|ganado|entrado)"""),
    )

    /** Preguntas inequívocas: empiezan por una palabra interrogativa. */
    override val interrogative = Regex("""^[¿\s]*(?:y )?(?:cuant[oa]s?|cual(?:es)?|cuando|en que|que (?:limites?|topes?|presupuestos?)|dime|ensename|muestrame)\b""")

    /** Un favor («¿puedes quitar el límite?») o un dato nuevo no es una pregunta aunque lleve interrogación. */
    override val request = Regex("""\d|\b(?:pon|quit|borr|elimin|anul|cancel|crea|anad|apunt|anot|registr|cambi|corrig|corregir|sub|baj)\p{L}*""")

    /**
     * Palabras corrientes que significan lo mismo que una categoría de serie, por su identificador.
     *
     * Solo equivalencias completas: «taxi» no está porque no es todo Transporte.
     */
    override val sameAsCategory = mapOf(
        "gasolina" to "default-fuel", "gasoil" to "default-fuel", "diesel" to "default-fuel", "carburante" to "default-fuel",
        "comida" to "default-food", "super" to "default-food", "supermercado" to "default-food",
        "restaurantes" to "default-eating-out", "casa" to "default-home",
    )

    /** Palabras de las que se habla al preguntar por el dinero propio. */
    override val moneyTalk = Regex(
        """\b(?:gast|ingres|diner|saldo|car[oa]s?\b|categori|movimient|pag(?:o|a|u)|compr|cobr|nomina|sueldo|ahorr|cuentas?\b|euros?\b|recibo|factura|cuest|cost)""",
    )

    /** Lo que va detrás de «en»: «en Mercadona», «en el súper». */
    override val place = Regex("""\ben (?:el |la |los |las )?(\p{L}{3,})""")
    override val notAPlace = setOf("que", "cada", "mis", "cuanto", "cual", "categoria", "categorias", "general", "luma")
    override val notACategory = NEVER
    override val connectors = setOf("en", "el", "la", "los", "las", "de", "del", "al", "a", "con", "y", "que", "por")

    /** «¿Cuánto me queda para comida?». */
    override val leftInCategory = Regex("""(?<![\p{L}\p{N}])queda(?![\p{L}\p{N}])""")
    override val left = Regex("queda")
}

/** Qué pide el mensaje: apuntar, corregir, borrar, límites, saldo o categorías. */
internal object SpanishRequests : RequestWords {
    private const val NUM = """(\d+(?:[.,]\d+)*)"""
    private const val CUR = """\s*(?:€|euros?|eur|pavos?)?"""
    override val shares = mapOf("dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10)
    private const val WAS = "(?:fue|fueron|era|eran|es|son|costo|costaron)"

    /** «Cancelé el viaje» cuenta algo que ya pasó: sin acentos se confunde con «cancele», así que no se admite. */
    private const val DELETE_ORDER = """\b(?:(?:quit|borr|elimin|suprim)(?:a|e|en|ar)?|(?:anul|cancel)(?:a|ar))(?:me|se)?(?:l[oa]s?)?\b"""
    override val deleteVerb = Regex("""$DELETE_ORDER|\bya no (?:quiero|pago|necesito|tengo|uso)\b""")

    /** «Ya no quiero gastar más de 100 en ocio» pone un límite: solo una orden lo quita. */
    override val removeLimit = Regex("""$DELETE_ORDER|\bya no quiero (?:el |un |mas |ningun )?(?:limite|tope|presupuesto)|\bsin (?:limite|tope)\b""")
    override val monthly = Regex("""\b(?:al mes|cada mes|por mes|mensual(?:es|mente)?|todos los meses|(?:todos )?los dias \d{1,2})\b""")
    override val subscription = Regex("""\bsuscripcion(?:es)?\b|\bcuota\b""")
    override val limit = Regex(
        """\b(?:limites?|topes?|presupuestos?|limit(?:a|ar|ame))\b|\bgastar\b.{0,20}\b(?:mas de|menos de|por encima de|maximo|como mucho)\b""" +
            """|\b(?:maximo|como mucho)\b.{0,20}\bgast|\b(?:pon|fij|establec)\w*\b.{0,15}\bmaximo\b|\bno (?:me )?pas(?:e|ar|arme|emos) de\b""",
    )
    override val alreadySpent = Regex("""\b(?:gaste|gastado|pague|pagado|compre|comprado)\b""")
    override val balance = Regex("""\bsaldo\b|\ben realidad tengo\b|\bnumeros rojos\b""")
    override val haveMoney = Regex("""\b(?:tengo|hay|quedan?)\b""")
    override val negativeBalance = Regex("""\bnumeros rojos\b|\ben negativo\b""")
    override val categoryWord = Regex("""\bcategorias?\b""")
    override val newCategory = Regex("""\b(?:crea\w*|anad\w+|nueva|haz\w*|quiero|necesito|pon(?:me)?)\b""")
    override val edit = Regex(
        """\b(?:cambia(?:me|lo|la)?|cambiar(?:lo|la)|(?:quiero|puedes) cambiar|corrige\w*|corregir|modifica\w*|rectifica\w*|en realidad|pasa(?:lo|la)?|mueve\w*)\b|\bpon(?:me|lo|la)? (?:lo |la |el )?(?:de |en )\b""" +
            """|\bno $WAS\b|,\s*(?:y )?no (?:\d|un[ao]?\b)|\b$WAS un (?:gasto|ingreso)\b""",
    )

    override val wasWord = Regex("""\b$WAS\b""")

    /** «El taxi fue ayer» corrige la fecha, pero «la cena fue ayer, 30 euros» es un gasto nuevo. */
    override val editDate = Regex("""\b$WAS (?:el |ayer\b|hoy\b|anteayer\b)""")
    override val plural = Regex("""\b(?:todos|todas|todo lo)\b|\b(?:los|las) (?!\d)\p{L}+s\b""")
    override val noteWord = Regex("""\b(?:nota|concepto|nombre|descripcion|llama\w*)\b""")
    override val lastOne = Regex("""\bultim[oa]\b""")
    override val expenseWord = Regex("""\bgastos?\b""")
    override val incomeWord = Regex("""\bingresos?\b""")
    override val categoryNames = listOf(Regex(
        """\bcategorias?\s+(?:nueva\s+)?(?:(?:llamada|de|para|que se llame|sobre)\s+)?(?:(?:el|la|los|las|mis|mi)\s+)?([\p{L}\p{N}][\p{L}\p{N} ]*)""",
    ))

    /** Correcciones de importe: primero cuál era y después cuál es, o al revés. */
    override val oldThenNew = listOf(Regex("""\bno $WAS $NUM$CUR\D{1,25}?$NUM"""), Regex("""\bde $NUM$CUR a $NUM"""))
    override val newThenOld = Regex("""$NUM$CUR,?\s*(?:y |que )?no (?:$WAS )?(?:de )?$NUM""")
    override val newAmount = Regex("""\b(?:a|$WAS|por) $NUM""")
    override val beforeNewDate = Regex("""\b(?:$WAS|a|al|para) (?:el )?$""")
    override val newType = Regex("""\b$WAS (?:un )?(gasto|ingreso)\b""")
    override val beforeTarget = Regex("""^.*\b(?:a|en|como|es)\b""")

    /** «Sube 50 el límite» suma o resta; «sube el límite a 50» lo fija. */
    override val limitChange = Regex("""\b(?:(sub|aument|ampli)|baj|reduc|recort)\w*\s+$""")
    override val monthDay = Regex("""\bdias? (\d{1,2})\b|\b(\d{1,2}) de cada mes\b|\bel (\d{1,2})\b(?![.,]\d)(?!\s*(?:€|eur|pavo))""")
    override val itemAfter = Regex("""^\s*(?:€|euros?|eur|pavos?)?\s*(?:de|del|en|por|para)\b""")

    /** Pide algo a Luma con rodeos: «necesito crear…», «podrías añadir…», «quiero que me apuntes…». */
    override val asksLuma = Regex(
        """\b(?:quiero|quisiera|querria|necesito|(?:me )?gustaria|podrias|puedes|debo|(?:tengo|hay) que) (?:que )?(?:me |nos )?(?:lo |la )?""" +
            """(?:apunt|anot|registr|anad|agreg|met|pon|cre|borr|quit|elimin|cambi|corrig|modific|edit|ajust|fij|establec|limit)\w*""",
    )

    /** Orden de apuntar algo; sin importe hay que preguntarlo. */
    override val record = Regex("""\b(?:apunt|anot|registr)(?:a|ar)(?:me|nos)?(?:l[oa]s?)?\b""")

    /**
     * Gastos que no han ocurrido o que no son del usuario: «casi me compro…», «no compré…», «quiero comprar…»,
     * «… pero no me lo he llevado», «mi hermana se ha gastado…», «mi vecino paga…».
     */
    override val notMineOrNotYet = Regex(
        """\bojala\b|\b(?:pensando|planteando\w*) (?:en )?\p{L}+r(?:me|nos|l[oa]s?)?\b|\bno cuentan?\b|\b(?:hubiera|hubiese|habria)(?:mos)?\b|\ba punto de\b|\bcasi (?:me |nos |lo |la )*(?:compr|gast|pag|cog|pid)""" +
            """|\bno (?:me |nos |lo |la |los |las |he |hemos )*(?:compr|gast|pag)\w*""" +
            """|\bque quiero\b|\bquiero comprar|\bquisiera\b|\bme gustaria\b|\bvoy a (?:comprar|gastar|pagar)""" +
            """|\b(?:se|le|les) (?:ha|han) (?:gastado|comprado)\b|\bse (?:gasto|gastaron|compro|compraron)\b""" +
            """|\bpero (?:al final )?no (?:me |nos |lo |la |los |las )*(?:he|hemos|compr|cog|llev)""" +
            """|\b(?:mi|mis|su|sus) \p{L}+ (?:pagan?|gastan|cobran?|(?:ha|han) (?:pagado|gastado|comprado|cobrado))\b""",
    )

    /**
     * Frases con una cifra cuyo verbo no cuenta un movimiento del usuario. Va por tipos de verbo, no por temas:
     * 1) lo que otros dicen u ofrecen («me han ofrecido…», «me pide 600»); 2) lo que otros ganan, tienen o deben;
     * 3) precios que suben, bajan o están a una cifra; 4) lo que habría que hacer o se quiere hacer;
     * 5) lo que solo se ha visto o se necesita.
     */
    override val tellsNoMovement = Regex(
        """\b(?:me|nos|le|les) (?:(?:ha|han) (?:ofrec|pedid|dich|propuest|promet|recomend|coment|contad|ensen|presupuest|calculad)\w*|(?:ofrec|pid|dic|propon|promet|recomiend)\w*|dij\w+)""" +
            """|\bganan?\b|\b(?:mi|mis|su|sus|un|una) \p{L}+ (?:tienen?|deben?|ahorran?)\b|\b(?:me|nos) deben?\b""" +
            """|\b(?:ha|han) (?:subid|bajad|aumentad|encarecid)\w*|\b(?:suben?|bajan?|subio|subieron|bajaron)\b|\besta(?:n|ba|ban)? (?:a|en|por)\b""" +
            """|\b(?:tendr|deber|podr|querr|gustar|har|comprar|pagar|gastar|costar|necesitar|ahorrar)ia(?:n|s|mos)?\b""" +
            """|\b(?:quiero|queremos|necesito|necesitamos|pienso|espero) \p{L}+[aei]r(?:me|nos|l[oa]s?)?\b""" +
            """|\b(?:debo|debemos|(?:tengo|tenemos|hay) que) (?!pag)\p{L}+[aei]r(?:me|nos|l[oa]s?)?\b""" +
            """|\b(?:he|hemos) visto\b|\bvi un[ao]?s?\b|\b(?:necesito|necesitamos|(?:me|nos) faltan?)\b""",
    )

    /** Gasto que está por venir. «Esta mañana» y «por la mañana» ya han pasado. */
    override val notYet = Regex(
        """\b(?:vendra|vendran|saldra|saldran)\b|\b(?:que viene|proxim[oa]s?)\b|(?<!esta )(?<!la )(?<!de )\bmanana\b|\b(?:tengo|tenemos|hay) que (?:comprar|pagar)""" +
            """|\b(?:sera|seran|costara|costaran|pagare|pagaremos|comprare|compraremos|gastare|gastaremos)\b""",
    )

    /** «Si me toca la lotería…» es una condición; «sí, 20 de pan» lleva acento o coma. */
    override val condition = Regex("""^si\s+\p{L}""", RegexOption.IGNORE_CASE)

    /** «Si no recuerdo mal» o «si no me equivoco» no son condiciones: el gasto ya ha pasado. */
    override val aside = Regex("""^si (?:no (?:recuerdo|me equivoco|me falla)|mal no recuerdo)\b""")

    /** El usuario dice que pagó, compró o cobró algo, aunque la frase cuente también otra cosa. */
    override val myMovement = Regex(
        """\b(?:pague|pagamos|gaste|gastamos|compre|compramos|cobre|cobramos)\b|\b(?:he|hemos) (?:pagado|gastado|comprado|cobrado)\b""" +
            """|\b(?:me|nos) (?:ha |han )?(?:pagado|pago|pagaron|cobrado|cobro|cobraron)\b""",
    )

    /** Pregunta de cuentas o de otra cosa: nunca es un movimiento nuevo. */
    override val openQuestion = Regex("""^[¿\s]*(?:cuant[oa]s?|cual(?:es)?|cuando|quien(?:es)?|que|donde|como|por que|es|son|seria|crees|puedo|deberia)\b.*\?""")

    /** «A medias con Ana, 40 en total»: al usuario le toca la mitad. */
    override val half = Regex("""\ba medias\b""")

    /** «60 entre tres» o «entre 4 amigos»: cuántos pagan. «Entre dos tiendas» no reparte nada. */
    override val shared = Regex("""\bentre (?:los |las )?(\d{1,2}|${shares.keys.joinToString("|")})(?: (?:personas|amig[oa]s|colegas))?(?=\s*(?:$|[,.;!]|(?:y|en|de|del|el|la|hoy|ayer)\b))""")
    override val inTotal = Regex("""\b(?:en|de) total\b""")

    /**
     * Dinero que puede entrar aunque el verbo no lo aclare: «propinas 12», «bizum de Ana 20» o lo que alguien
     * le da al usuario («me han soltado cien euros»). Entonces decide el modelo.
     */
    override val maybeIncome = Regex(
        """\b(?:ingresos?|bizum|transferencia|propinas?|beca|premio|loteria|paga|herencia|pension|paro|subsidio|ayuda|intereses|dividendos?|extra|clases?|trabajos?|encargos?|factura)\b""" +
            """|\b(?:me|nos) (?:ha|han|da|dan|dio|dieron)\b""",
    )
}

/** Mensajes que dependen del anterior: «súbelo a 300», «no, eran 15», «y otro igual». */
internal object SpanishFollowUps : FollowUpWords {
    override val changeLimit = Regex("""^(?:(?:no|mejor|pues|y|vale|ahora)[, ]+)*(?:sube|baja|pon|deja|cambia|aumenta|reduce)(?:me)?l[oa] (?:a|en|hasta) |^(?:no[, ]+)?mejor (?:a |en )?\d""")
    override val removeLimit = Regex("""^(?:(?:no|mejor|pues|y|vale|ahora)[, ]+)*(?:quita|borra|elimina|anula)(?:me)?l[oa][.! ]*$""")

    /** «Y otro igual», «lo mismo»: repite el último movimiento. */
    override val again = Regex("""^(?:y )?(?:otr[oa] (?:igual|mas)|(?:lo|el|la) mism[oa])\b""")

    /** Con lo que se empieza una corrección, sin decir nada de ella. */
    override val correction = Regex("""^(?:(?:no|mejor|pues|vale|ahora|perdon|perdona|digo|quiero decir|espera|bueno|eso)\b[, ]*)+""")

    /** «Ponlo en ocio», «es salud». */
    override val moveTo = Regex("""(?:(?:pon|met|cambi|pas)\p{L}*l[oa] (?:en|a)|es|era|en) (?:la categoria )?(?:de )?([\p{L}\p{N} ]+?)[.! ]*""")

    /** «Y 15» añade algo que no se sabe qué es. */
    override val addsMore = Regex("^y ")
}
