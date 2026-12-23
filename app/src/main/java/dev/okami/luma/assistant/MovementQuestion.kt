package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.CategoryLimitStatus
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import java.time.ZoneId

/** Movimientos o categorías que se enseñan como máximo debajo de una respuesta. */
const val MAX_ANSWER_ITEMS = 5

/** Movimientos de muestra bajo un total: los justos para comprobar de dónde sale. */
private const val SAMPLE_ITEMS = 3

private const val MIN_STEM_LENGTH = 3
private val WORDS = Regex("[^\\p{L}\\p{N}]+")

/** Qué quiere saber el usuario; [wireName] es el valor que usa el modelo en la herramienta. */
enum class QuestionMetric(val wireName: String) {
    SPENT("gastado"),
    RECEIVED("ingresado"),
    LEFT_OVER("sobrante"),
    BALANCE_NOW("dinero_actual"),
    LARGEST("mayor_gasto"),
    BY_CATEGORY("por_categoria"),
    LATEST("ultimo"),
    LIMIT("limite"),
}

/**
 * Pregunta ya resuelta contra los datos locales.
 *
 * Entre [categoryId] y [text] acotan qué movimientos cuentan. [periodAssumed] indica que el usuario
 * no dijo cuándo y que el periodo lo ha puesto Luma: la respuesta lo avisa. [fallbackCategoryId] es
 * la categoría que equivale a las palabras («gasolina» → Combustible): solo se usa si ninguna nota contiene
 * [text].
 */
data class MovementQuestion(
    val metric: QuestionMetric,
    val period: QuestionPeriod,
    val periodAssumed: Boolean,
    val categoryId: String? = null,
    val text: String? = null,
    val fallbackCategoryId: String? = null,
)

/** Total exacto de una moneda; nunca se suman monedas distintas. */
data class CurrencyAmount(val currencyCode: String, val amountMinor: Long)

/** Línea de detalle: un movimiento (con [date]) o el total de una categoría (con [emoji]). */
data class AnswerItem(val label: String?, val emoji: String?, val date: LocalDate?, val amount: CurrencyAmount)

/**
 * Respuesta calculada por Luma. [amounts] está vacío si no hay ningún movimiento que cuente.
 *
 * [count] es el número de movimientos que entran en el cálculo y [categoryName] el nombre visible de
 * la categoría consultada. [limits] solo se rellena al preguntar por los límites mensuales.
 */
data class QuestionAnswer(
    val question: MovementQuestion,
    val categoryName: String?,
    val amounts: List<CurrencyAmount>,
    val count: Int,
    val items: List<AnswerItem>,
    val limits: List<CategoryLimitStatus> = emptyList(),
)

/**
 * Responde preguntas sobre los movimientos guardados sin que el modelo vea ni calcule ninguna cifra.
 *
 * El modelo solo elige qué dato se pide y con qué palabras; aquí se fijan el periodo, la categoría y
 * los importes, siempre con enteros exactos.
 */
object QuestionResolver {
    /** «¿Y en octubre?», «y en transporte»: continúa la pregunta anterior. */
    private val FOLLOW_UP = Regex("""^[¿\s]*y\s+(.+)$""")
    /**
     * Qué dato pide la frase, de lo más concreto a lo más general; gana el primero que encaja.
     *
     * Los modelos pequeños confunden «total» con «reparto»; estas palabras no dejan duda.
     */
    private val METRIC_HINTS = listOf(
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
    private val INTERROGATIVE = Regex("""^[¿\s]*(?:y )?(?:cuant[oa]s?|cual(?:es)?|cuando|en que|que (?:limites?|topes?|presupuestos?)|dime|ensename|muestrame)\b""")

    /** Un favor («¿puedes quitar el límite?») o un dato nuevo no es una pregunta aunque lleve interrogación. */
    private val REQUEST = Regex("""\d|\b(?:pon|quit|borr|elimin|anul|cancel|crea|anad|apunt|anot|registr|cambi|corrig|corregir|sub|baj)\p{L}*""")

    /**
     * Palabras corrientes que significan lo mismo que una categoría de serie, por su identificador.
     *
     * Solo equivalencias completas: «taxi» no está porque no es todo Transporte.
     */
    private val SAME_AS_CATEGORY = mapOf(
        "gasolina" to "default-fuel", "gasoil" to "default-fuel", "diesel" to "default-fuel", "carburante" to "default-fuel",
        "comida" to "default-food", "super" to "default-food", "supermercado" to "default-food",
        "restaurantes" to "default-eating-out", "casa" to "default-home",
    )

    /** Palabras de las que se habla al preguntar por el dinero propio. */
    private val MONEY_TALK = Regex(
        """\b(?:gast|ingres|diner|saldo|car[oa]s?\b|categori|movimient|pag(?:o|a|u)|compr|cobr|nomina|sueldo|ahorr|cuentas?\b|euros?\b|recibo|factura|cuest|cost)""",
    )
    private const val OTHER_CATEGORY = "default-other"

    /** Lo que va detrás de «en»: «en Mercadona», «en el súper». */
    private val PLACE = Regex("""\ben (?:el |la |los |las )?(\p{L}{3,})""")
    private val NOT_A_PLACE = setOf("que", "cada", "mis", "cuanto", "cual", "categoria", "categorias", "general", "luma")
    private val CONNECTORS = setOf("en", "el", "la", "los", "las", "de", "del", "al", "a", "con", "y", "que", "por")

    /**
     * Indica si la frase es sin duda una pregunta sobre lo guardado, conteste lo que conteste el modelo.
     *
     * Entrada: texto del usuario. «¿Cuánto dinero tengo?» no puede acabar en un ajuste de saldo. Sin palabra
     * interrogativa («¿me he pasado del límite?») cuenta el signo, si no pide un cambio.
     */
    fun isQuestion(userText: String): Boolean = normalize(userText).let { clean ->
        metricIn(clean) != null && (INTERROGATIVE.containsMatchIn(clean) || ('?' in clean && !REQUEST.containsMatchIn(clean)))
    }

    /** Indica si la frase tiene forma de pregunta, trate de lo que trate. */
    fun looksLikeQuestion(userText: String): Boolean = normalize(userText).let { '?' in it || INTERROGATIVE.containsMatchIn(it) }

    /**
     * Indica si la frase habla de algo que Luma sabe responder.
     *
     * Entradas: petición del modelo, mensaje y hoy. «¿Qué tiempo hará?» no nombra ningún dato, periodo,
     * categoría ni nada que buscar: contestar con el saldo sería peor que decir que no se ha entendido.
     */
    fun isAnswerable(request: ParsedRequest.Ask, said: UserMessage): Boolean =
        MONEY_TALK.containsMatchIn(said.clean) || metricIn(said.clean) != null || sameCategoryIn(said.raw, said.categories) != null || QuestionPeriodParser.find(said.raw, said.today) != null ||
            listOfNotNull(request.text, request.category).any(said::says)

    /**
     * Completa lo que pidió el modelo con lo que dijo el usuario.
     *
     * Entradas: petición del modelo, texto del usuario, categorías y hoy. Salida: pregunta resuelta.
     * Pasos: 0) el dato lo dice la frase y, si no está claro, el modelo; «me queda para comida» pregunta
     * por el límite de esa categoría, siempre del mes en curso; 1) el periodo sale del texto del usuario; sin él, el mes en curso (o todo el histórico
     * al buscar «el último»); 2) la categoría nombrada, o la que aparece en el texto si el modelo la
     * olvidó; 3) lo que no es una categoría (del modelo o detrás de «en») se busca en las notas, y manda
     * sobre una categoría que el usuario no ha nombrado: «¿cuánto en Mercadona?» no es todo
     * Alimentación; 4) un reparto de una sola categoría es un total.
     */
    fun resolve(request: ParsedRequest.Ask, userText: String, categories: List<Category>, today: LocalDate): MovementQuestion {
        val clean = normalize(userText)
        val said = QuestionPeriodParser.find(userText, today)
        val whole = sameCategoryIn(clean, categories)
        if (metricIn(clean) == QuestionMetric.LIMIT || (whole != null && "queda" in words(clean) && metricIn(clean) == QuestionMetric.LEFT_OVER)) {
            return MovementQuestion(QuestionMetric.LIMIT, QuestionPeriodParser.currentMonth(today), false,
                whole ?: ToolCallParser.resolveCategory(request.category ?: request.text, categories))
        }
        // 0. «¿Cuánto me queda?» sin fecha es el dinero que hay; con fecha, lo que sobró entonces.
        val metric = (metricIn(clean) ?: request.metric ?: QuestionMetric.SPENT)
            .let { if (it == QuestionMetric.LEFT_OVER && said == null && "queda" in clean) QuestionMetric.BALANCE_NOW else it }
        // 1. El modelo no da fechas: las calcula mal.
        val period = said
            ?: if (metric == QuestionMetric.LATEST) QuestionPeriod(null, today) else QuestionPeriodParser.currentMonth(today)
        val base = MovementQuestion(metric, period, said == null && metric != QuestionMetric.LATEST)
        if (metric == QuestionMetric.BALANCE_NOW) return base.copy(period = QuestionPeriod(null, today), periodAssumed = false)
        // 2. «comida» puede llegar como categoría o como texto; se prueba en ambos sitios.
        val namedByUser = categoryNamedIn(userText, categories)
        // «Otros» es lo que pone el modelo cuando no sabe: solo cuenta si lo dijo el usuario.
        val byModel = ToolCallParser.resolveCategory(request.category, categories)?.takeIf { it != OTHER_CATEGORY || it == namedByUser }
        val category = byModel ?: exactCategory(request.text, categories) ?: namedByUser
        // 3. Palabras que no son la categoría ni el periodo.
        val categoryWords = categories.firstOrNull { it.id == category }?.let { words(it.name) }.orEmpty()
        val wanted = listOfNotNull(request.text, request.category.takeIf { byModel == null && ToolCallParser.resolveCategory(it, categories) == null })
            .firstNotNullOfOrNull { text -> searchable(text).filterNot { it in categoryWords }.takeIf { it.isNotEmpty() } }
            ?: if (namedByUser == null) placeIn(clean) else null
        // 4. «¿Cuánto en Transporte?» a veces llega como reparto por categorías.
        val narrowed = wanted != null || category != null
        return base.copy(
            metric = if (narrowed && metric == QuestionMetric.BY_CATEGORY) QuestionMetric.SPENT else metric,
            categoryId = category.takeIf { wanted == null || category == namedByUser },
            text = wanted?.joinToString(" "),
            fallbackCategoryId = if (wanted == null || namedByUser != null) null else category
                ?: SAME_AS_CATEGORY[wanted.singleOrNull()]?.takeIf { id -> categories.any { it.id == id } },
        )
    }

    /**
     * Interpreta «¿y en octubre?» o «¿y en transporte?» a partir de la pregunta anterior, sin modelo.
     *
     * Entradas: texto del usuario, pregunta que se acaba de responder, categorías y hoy.
     * Salida: la misma pregunta con otro periodo o categoría, o `null` si el mensaje es otra cosa
     * («y 10 en taxi» es un gasto nuevo).
     */
    fun followUp(userText: String, previous: MovementQuestion, categories: List<Category>, today: LocalDate): MovementQuestion? {
        val rest = FOLLOW_UP.find(normalize(userText))?.groupValues?.get(1) ?: return null
        val period = QuestionPeriodParser.find(rest, today)
        val content = words(rest).filterNot { it in CONNECTORS || (period != null && (QuestionPeriodParser.isPeriodWord(it) || it.all(Char::isDigit))) }
        if (content.isEmpty()) return period?.let { previous.copy(period = it, periodAssumed = false) }
        val category = exactCategory(content.joinToString(" "), categories) ?: return null
        return previous.copy(
            categoryId = category, text = null, fallbackCategoryId = null,
            period = period ?: previous.period, periodAssumed = period == null && previous.periodAssumed,
        )
    }

    /**
     * Calcula la respuesta con los movimientos del periodo.
     *
     * Entradas: pregunta, movimientos del periodo del
     * más reciente al más antiguo, categorías y zona. Salida: cifras exactas y detalle.
     * Errores: [ArithmeticException] si una suma no cabe en [Long].
     * Pasos: 1) filtra por categoría, notas y tipo; si ninguna nota encaja, usa la categoría que dedujo
     * el modelo; 2) suma por moneda; 3) elige el detalle.
     */
    fun answer(question: MovementQuestion, movements: List<Transaction>, categories: List<Category>, zone: ZoneId): QuestionAnswer {
        if (question.metric == QuestionMetric.LIMIT) return limitAnswer(question, movements, categories)
        // 1. «El último», «lo que sobra» y «lo que hay» miran gastos e ingresos; el resto, un solo tipo.
        val type = when (question.metric) {
            QuestionMetric.RECEIVED -> TransactionType.INCOME
            QuestionMetric.LEFT_OVER, QuestionMetric.LATEST, QuestionMetric.BALANCE_NOW -> null
            QuestionMetric.SPENT, QuestionMetric.LARGEST, QuestionMetric.BY_CATEGORY, QuestionMetric.LIMIT -> TransactionType.EXPENSE
        }
        val names = categories.associateBy { it.id }
        val searched = question.text?.let(::words).orEmpty()
        val matching = movements.filter { movement ->
            (type == null || movement.type == type) &&
                (question.categoryId == null || movement.categoryId == question.categoryId) &&
                (searched.isEmpty() || containsAll(movement.description.orEmpty() + " " + names[movement.categoryId]?.name.orEmpty(), searched))
        }
        if (matching.isEmpty() && question.fallbackCategoryId != null) {
            return answer(question.copy(categoryId = question.fallbackCategoryId, text = null, fallbackCategoryId = null), movements, categories, zone)
        }
        // 2. Un gasto resta solo cuando se pregunta por lo que sobra o lo que hay.
        val signed = question.metric == QuestionMetric.LEFT_OVER || question.metric == QuestionMetric.BALANCE_NOW
        val narrowed = question.text != null || question.categoryId != null
        val movementItems = { list: List<Transaction> -> list.map { item(it, names, zone) } }
        val largest = compareByDescending<Transaction> { it.money.amountMinor }.thenByDescending { it.occurredAt }
        // 3. Un total sin acotar no lleva detalle: serían movimientos al azar.
        val (amounts, items) = when (question.metric) {
            QuestionMetric.LARGEST -> largestByCurrency(matching, largest).let { top -> top.map(::amountOf) to movementItems(matching.sortedWith(largest).take(SAMPLE_ITEMS)) }
            QuestionMetric.LATEST -> matching.take(1).map(::amountOf) to movementItems(matching.take(SAMPLE_ITEMS))
            QuestionMetric.BY_CATEGORY -> totals(matching, signed) to categoryItems(matching, names)
            else -> totals(matching, signed) to if (narrowed) movementItems(matching.take(SAMPLE_ITEMS)) else emptyList()
        }
        return QuestionAnswer(question, names[question.categoryId]?.name, amounts, matching.size, items)
    }

    /**
     * Cómo van los límites mensuales: el de la categoría preguntada o todos.
     *
     * Entradas: pregunta, movimientos del mes y catálogo. Salida: un estado por límite, primero el que
     * menos margen tiene, o vacío si no hay ninguno; entonces lleva lo gastado en la categoría.
     */
    private fun limitAnswer(question: MovementQuestion, movements: List<Transaction>, categories: List<Category>): QuestionAnswer {
        val spending = movements.filter { it.type == TransactionType.EXPENSE && it.categoryId != null }
        val asked = categories.filter { question.categoryId == null || it.id == question.categoryId }
        val limits = asked.mapNotNull { category ->
            val limit = category.monthlyLimit ?: return@mapNotNull null
            val spent = spending.filter { it.categoryId == category.id && it.money.currencyCode == limit.currencyCode }
                .fold(0L) { sum, movement -> Math.addExact(sum, movement.money.amountMinor) }
            CategoryLimitStatus(category, limit, spent, Math.subtractExact(limit.amountMinor, spent))
        }.sortedBy { it.remaining }
        val own = if (question.categoryId == null) emptyList() else spending.filter { it.categoryId == question.categoryId }
        val name = asked.singleOrNull()?.name.takeIf { question.categoryId != null }
        return QuestionAnswer(question, name, totals(own, signed = false), own.size, emptyList(), limits)
    }

    /** Mayor movimiento de cada moneda: importes de monedas distintas no se comparan. */
    private fun largestByCurrency(movements: List<Transaction>, order: Comparator<Transaction>): List<Transaction> =
        movements.groupBy { it.money.currencyCode }.toSortedMap().values.map { it.sortedWith(order).first() }

    /** Suma por moneda, ordenada por código; con [signed], los gastos restan. */
    private fun totals(movements: List<Transaction>, signed: Boolean): List<CurrencyAmount> =
        movements.groupBy { it.money.currencyCode }.toSortedMap().map { (currency, list) ->
            CurrencyAmount(currency, list.fold(0L) { sum, movement ->
                if (signed && movement.type == TransactionType.EXPENSE) Math.subtractExact(sum, movement.money.amountMinor)
                else Math.addExact(sum, movement.money.amountMinor)
            })
        }

    /** Categorías en las que más se ha gastado, de mayor a menor. */
    private fun categoryItems(movements: List<Transaction>, names: Map<String, Category>): List<AnswerItem> =
        movements.groupBy { it.categoryId }.flatMap { (id, list) ->
            totals(list, signed = false).map { AnswerItem(names[id]?.name, names[id]?.emoji, null, it) }
        }.sortedByDescending { it.amount.amountMinor }.take(MAX_ANSWER_ITEMS)

    /** Línea de detalle de un movimiento: su nota o, si no tiene, su categoría. */
    private fun item(movement: Transaction, names: Map<String, Category>, zone: ZoneId): AnswerItem {
        val category = names[movement.categoryId]
        return AnswerItem(movement.description ?: category?.name, category?.emoji, movement.occurredAt.atZone(zone).toLocalDate(),
            amountOf(movement).let { if (movement.type == TransactionType.EXPENSE) it.copy(amountMinor = Math.negateExact(it.amountMinor)) else it })
    }

    private fun amountOf(movement: Transaction) = CurrencyAmount(movement.money.currencyCode, movement.money.amountMinor)

    /** Palabras de búsqueda sin las que describen la petición o el periodo. */
    private fun searchable(text: String): List<String> =
        MovementMatcher.searchWords(text).filterNot(QuestionPeriodParser::isPeriodWord)

    /** Palabras normalizadas de un texto. */
    private fun words(text: String): List<String> = normalize(text).split(WORDS).filter { it.isNotEmpty() }

    /**
     * Comprueba que un texto contiene todas las palabras buscadas.
     *
     * Una palabra vale si alguna del texto empieza por ella («super» → «supermercado») o es su
     * singular («cafés» → «café»).
     */
    private fun containsAll(text: String, searched: List<String>): Boolean {
        val present = words(text)
        return searched.all { wanted -> present.any { it.startsWith(wanted) || it in singulars(wanted) } }
    }

    /** Posibles singulares de una palabra en plural. */
    private fun singulars(word: String): List<String> =
        listOf("s", "es").filter(word::endsWith).map(word::removeSuffix).filter { it.length >= MIN_STEM_LENGTH }

    /** Dato que pide una frase ya normalizada, o `null` si no lo deja claro. */
    private fun metricIn(clean: String): QuestionMetric? = METRIC_HINTS.firstOrNull { (_, words) -> words.containsMatchIn(clean) }?.first

    /** Primera palabra tras «en» que no sea un periodo ni parte de la pregunta; `null` si no hay ninguna. */
    private fun placeIn(clean: String): List<String>? = PLACE.findAll(clean).map { it.groupValues[1] }
        .firstOrNull { it !in NOT_A_PLACE && searchable(it).isNotEmpty() }?.let(::listOf)

    /**
     * Categoría entera que nombra una frase: por su nombre o por una palabra que significa lo mismo
     * («comida» → Alimentación). «Taxi» no vale: no es todo Transporte.
     *
     * Entradas: texto del usuario y catálogo. Salida: identificador o `null`.
     */
    fun sameCategoryIn(text: String, categories: List<Category>): String? = categoryNamedIn(text, categories)
        ?: words(text).mapNotNull(SAME_AS_CATEGORY::get).distinct().singleOrNull()?.takeIf { id -> categories.any { it.id == id } }

    /** Categoría cuyo nombre es exactamente el texto, sin acentos ni mayúsculas; `null` si ninguna. */
    private fun exactCategory(text: String?, categories: List<Category>): String? =
        text?.let(::words)?.let { wanted -> categories.firstOrNull { words(it.name) == wanted }?.id }

    /** Categoría cuyo nombre completo aparece en la frase; si hay varias, la de nombre más largo. */
    fun categoryNamedIn(text: String, categories: List<Category>): String? {
        val sentence = " " + words(text).joinToString(" ") + " "
        return categories.filter { category -> words(category.name).let { it.isNotEmpty() && sentence.contains(" " + it.joinToString(" ") + " ") } }
            .maxByOrNull { it.name.length }?.id
    }
}
