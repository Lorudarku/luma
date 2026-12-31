package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.MAX_CATEGORY_EMOJI_CODE_POINTS
import dev.okami.luma.domain.model.MAX_CATEGORY_NAME_LENGTH
import dev.okami.luma.domain.model.MAX_TRANSACTION_DESCRIPTION_LENGTH
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/** Emoji de una categoría nueva cuando el modelo no propone ninguno. */
const val DEFAULT_CATEGORY_EMOJI = "🏷️"

/** Límite de movimientos en una sola petición; evita tarjetas enormes por una salida desbocada. */
const val MAX_DRAFTS_PER_REQUEST = 20

/**
 * Convierte la llamada a herramienta del modelo en una petición tipada sin tocar la base de datos.
 *
 * Toda la salida del modelo se trata como no confiable: cada campo se lee con tipos defensivos,
 * se normaliza y, si no se puede interpretar, se deja vacío para que el usuario lo corrija en la
 * tarjeta. La validación definitiva la hace [dev.okami.luma.domain.validation.TransactionValidator]
 * al confirmar.
 */
object ToolCallParser {
    /** Traduce una llamada tal y como la devuelve el modelo, con los nombres de cualquier idioma; ver [canonicalCall]. */
    fun parse(call: ToolCallRequest, categories: List<Category>, today: LocalDate): ParsedRequest =
        canonicalCall(call).let { parse(it.name, it.arguments, categories, today) }

    /**
     * Traduce una llamada concreta a [ParsedRequest].
     *
     * Entradas: nombre de la herramienta, argumentos decodificados, categorías locales y hoy.
     * Salida: propuesta lista, petición de búsqueda o [ParsedRequest.Unusable].
     * Pasos: 1) elige el traductor según el nombre; 2) cualquier nombre desconocido es inútil.
     */
    fun parse(name: String, arguments: Map<String, Any?>, categories: List<Category>, today: LocalDate): ParsedRequest =
        when (name) {
            AssistantToolNames.CREATE_MOVEMENTS -> parseMovements(arguments, categories, today)
            AssistantToolNames.CREATE_MONTHLY -> parseMonthly(arguments, categories)
            AssistantToolNames.EDIT_MOVEMENT -> parseEdit(arguments, categories, today)
            AssistantToolNames.DELETE_MOVEMENT -> ParsedRequest.Delete(parseQuery(arguments, today), arguments["todos"] == true)
            AssistantToolNames.ADJUST_BALANCE -> parseAdjustment(arguments)
            AssistantToolNames.DELETE_MONTHLY -> ParsedRequest.DeleteMonthly(parseQuery(arguments, today))
            AssistantToolNames.CREATE_CATEGORY -> parseNewCategory(arguments)
            AssistantToolNames.DELETE_CATEGORY -> categoryName(arguments["nombre"])?.let { ParsedRequest.DeleteCategory(it) } ?: ParsedRequest.Unusable
            AssistantToolNames.SET_LIMIT -> parseLimit(arguments, categories)
            AssistantToolNames.ASK -> parseQuestion(arguments)
            else -> ParsedRequest.Unusable
        }

    /**
     * Lee un límite mensual por categoría.
     *
     * Entradas: argumentos con `categoria`, `importe` y `quitar`, y catálogo.
     * Salida: poner o quitar un límite, o [ParsedRequest.Unusable] si no trae ni importe ni `quitar`.
     */
    private fun parseLimit(arguments: Map<String, Any?>, categories: List<Category>): ParsedRequest {
        val category = resolveCategory(arguments["categoria"], categories)
        if (arguments["quitar"] == true) return ParsedRequest.RemoveLimit(category)
        return normalizeAmount(arguments["importe"])?.let { ParsedRequest.SetLimit(category, it) } ?: ParsedRequest.Unusable
    }

    /**
     * Lee una pregunta sobre lo guardado.
     *
     * Entrada: argumentos con `dato`, `categoria` y `buscar_texto`.
     * Salida: pregunta, sin dato si el que pide el modelo no existe («mayoría_gasto»).
     */
    private fun parseQuestion(arguments: Map<String, Any?>): ParsedRequest {
        val wanted = (arguments["dato"] as? String)?.let(::normalize)
        val metric = QuestionMetric.entries.firstOrNull { it.wireName == wanted }
        return ParsedRequest.Ask(metric, cleanText(arguments["categoria"]), cleanText(arguments["buscar_texto"]))
    }

    /**
     * Lee la lista de movimientos nuevos.
     *
     * Entradas: argumentos con `movimientos` y fecha común opcional, categorías y hoy.
     * Salida: propuesta con entre 1 y [MAX_DRAFTS_PER_REQUEST] borradores o [ParsedRequest.Unusable].
     * Pasos: 1) acepta lista u objeto suelto; 2) descarta elementos que no son objetos; 3) limita el número.
     */
    private fun parseMovements(arguments: Map<String, Any?>, categories: List<Category>, today: LocalDate): ParsedRequest {
        // 1. Algunos modelos envían un único objeto en vez de una lista de uno.
        val raw = when (val value = arguments["movimientos"]) {
            is List<*> -> value
            is Map<*, *> -> listOf(value)
            else -> return ParsedRequest.Unusable
        }
        // 2. Cada elemento se convierte por separado; los que no son objetos se ignoran. La fecha
        // común del mensaje se aplica a los que no traen una propia.
        val sharedDate = parseDate(arguments["fecha"], today)
        val drafts = raw.filterIsInstance<Map<*, *>>().map { item ->
            MovementDraft(
                type = parseType(item["tipo"]) ?: TransactionType.EXPENSE,
                amountText = normalizeAmount(item["importe"]).orEmpty(),
                dateText = parseDate(item["fecha"], today) ?: sharedDate ?: TransactionDateCodec.format(today),
                categoryId = resolveCategory(item["categoria"], categories),
                description = cleanText(item["nota"]).orEmpty(),
            )
        }
        // 3. Sin movimientos o con demasiados, la respuesta no es fiable.
        if (drafts.isEmpty() || drafts.size > MAX_DRAFTS_PER_REQUEST) return ParsedRequest.Unusable
        return ParsedRequest.Ready(AssistantProposal.CreateMovements(drafts))
    }

    /**
     * Lee una categoría nueva.
     *
     * Entrada: argumentos con `nombre` y `emoji`. Salida: propuesta o [ParsedRequest.Unusable] sin nombre.
     * Pasos: 1) recorta el nombre al máximo permitido y pone mayúscula inicial; 2) el emoji se
     * limita a los puntos de código admitidos y, si falta o trae letras en vez de un emoji, se usa uno genérico que el usuario puede
     * cambiar en la tarjeta.
     */
    private fun parseNewCategory(arguments: Map<String, Any?>): ParsedRequest {
        // 1. «pan» y «Pan» son la misma categoría; se muestra como un nombre propio.
        val name = categoryName(arguments["nombre"])?.take(MAX_CATEGORY_NAME_LENGTH)?.trim()
            ?.replaceFirstChar { it.titlecase(Locale.forLanguageTag("es-ES")) }
            ?.ifEmpty { null } ?: return ParsedRequest.Unusable
        // 2. Un texto largo en vez de un emoji se corta; el validador final vuelve a comprobarlo.
        val emoji = (arguments["emoji"] as? String)?.trim()?.let { text ->
            val codePoints = text.codePointCount(0, text.length)
            text.substring(0, text.offsetByCodePoints(0, codePoints.coerceAtMost(MAX_CATEGORY_EMOJI_CODE_POINTS))).trim()
        }?.takeIf { text -> text.isNotEmpty() && text.none(Char::isLetterOrDigit) } ?: DEFAULT_CATEGORY_EMOJI
        return ParsedRequest.Ready(AssistantProposal.CreateCategory(name, emoji))
    }

    /**
     * Lee el saldo real que dice tener el usuario.
     *
     * Entrada: argumentos con `saldo_real`. Salida: petición de ajuste o [ParsedRequest.Unusable].
     * Pasos: 1) separa el signo, que [normalizeAmount] no conserva; 2) exige un importe legible.
     */
    private fun parseAdjustment(arguments: Map<String, Any?>): ParsedRequest {
        val raw = arguments["saldo_real"]
        // 1. «-50» o un número JSON negativo indican números rojos.
        val negative = when (raw) {
            is Number -> raw.toString().trim().startsWith("-")
            is String -> raw.trim().startsWith("-")
            else -> false
        }
        val unsigned = if (raw is String) raw.trim().removePrefix("-") else (raw as? Number)?.toString()?.removePrefix("-")
        // 2. Sin una cantidad clara no se puede calcular la diferencia.
        val amount = normalizeAmount(unsigned)?.takeIf { text -> text.any(Char::isDigit) } ?: return ParsedRequest.Unusable
        return ParsedRequest.AdjustBalance(amount, negative)
    }

    /**
     * Lee un gasto o ingreso mensual nuevo; sin tipo legible se entiende gasto.
     *
     * Entradas: argumentos con importe, día, categoría y nota.
     * Salida: propuesta mensual o [ParsedRequest.Unusable] si el día no existe.
     */
    private fun parseMonthly(arguments: Map<String, Any?>, categories: List<Category>): ParsedRequest {
        val day = parseInt(arguments["dia_del_mes"])?.takeIf { it in 1..31 } ?: return ParsedRequest.Unusable
        val draft = MovementDraft(
            type = parseType(arguments["tipo"]) ?: TransactionType.EXPENSE,
            amountText = normalizeAmount(arguments["importe"]).orEmpty(),
            dateText = "",
            categoryId = resolveCategory(arguments["categoria"], categories),
            description = cleanText(arguments["nota"]).orEmpty(),
        )
        return ParsedRequest.Ready(AssistantProposal.CreateMonthly(draft, day))
    }

    /**
     * Lee qué movimiento corregir y qué cambiar.
     *
     * Entradas: argumentos de búsqueda y de cambio, categorías y hoy.
     * Salida: petición de edición o [ParsedRequest.Unusable] si no cambia nada.
     * Pasos: 1) criterios de búsqueda; 2) cambios campo a campo; 3) sin cambios no hay tarjeta.
     */
    private fun parseEdit(arguments: Map<String, Any?>, categories: List<Category>, today: LocalDate): ParsedRequest {
        // 1. La búsqueda la hará el repositorio; aquí solo se normalizan los criterios.
        val query = parseQuery(arguments, today)
        // 2. Una categoría nombrada pero desconocida no se aplica: no se borra la actual por error.
        val categoryId = resolveCategory(arguments["nueva_categoria"], categories)
        val changes = MovementChanges(
            type = parseType(arguments["nuevo_tipo"]),
            amountText = normalizeAmount(arguments["nuevo_importe"] ?: arguments["nueva_importe"]),
            dateText = parseDate(arguments["nueva_fecha"], today),
            changeCategory = categoryId != null,
            categoryId = categoryId,
            description = cleanText(arguments["nueva_nota"]),
        )
        // 3. Una edición vacía no aporta nada que confirmar.
        if (changes.isEmpty) return ParsedRequest.Unusable
        return ParsedRequest.Edit(query, changes)
    }

    /** Extrae los criterios de búsqueda comunes a edición y borrado. */
    private fun parseQuery(arguments: Map<String, Any?>, today: LocalDate) = MovementQuery(
        text = cleanText(arguments["buscar_texto"]),
        dateText = parseDate(arguments["buscar_fecha"], today),
        amountText = normalizeAmount(arguments["buscar_importe"]),
        type = parseType(arguments["buscar_tipo"]),
    )

    /**
     * Interpreta el tipo de movimiento con sinónimos habituales.
     *
     * Entrada: valor libre del modelo. Salida: tipo o `null` si no se reconoce.
     */
    fun parseType(value: Any?): TransactionType? = when (normalize(value as? String ?: return null)) {
        "gasto", "expense", "pago", "salida" -> TransactionType.EXPENSE
        "ingreso", "income", "entrada", "cobro" -> TransactionType.INCOME
        else -> null
    }

    /**
     * Normaliza un importe a texto editable con coma decimal, sin pasar por coma flotante al leer texto.
     *
     * Entrada: texto o número del modelo. Salida: p. ej. `12,50` o `null` si no hay importe.
     * Pasos: 1) números: se usa su representación decimal exacta; 2) texto: quita moneda y espacios;
     * 3) un separador seguido de exactamente tres cifras se toma como separador de miles (en euros no
     * hay milésimas); 4) el decimal restante se escribe con coma.
     */
    fun normalizeAmount(value: Any?): String? {
        val text = when (value) {
            // 1. Un número JSON llega como Double; su toString es la representación decimal más corta.
            is Number -> runCatching { BigDecimal(value.toString()).stripTrailingZeros().toPlainString() }.getOrNull()
            is String -> value
            else -> null
        } ?: return null
        // 2. Símbolos y espacios no forman parte de la cantidad.
        var clean = text.trim().lowercase(Locale.ROOT)
            .replace("€", "").replace("euros", "").replace("eur", "").replace(" ", "").replace("\u00A0", "")
        if (clean.isEmpty()) return null
        // 3. «1.200», «1.200,50», «1,200» o «1,200.50» llevan separador de miles.
        val thousandsWithDots = Regex("""\d{1,3}(\.\d{3})+(,\d+)?""")
        val thousandsWithCommas = Regex("""\d{1,3}(,\d{3})+(\.\d+)?""")
        clean = when {
            thousandsWithDots.matches(clean) -> clean.replace(".", "")
            thousandsWithCommas.matches(clean) -> clean.replace(",", "")
            else -> clean
        }
        // 4. La app muestra y edita importes con coma decimal.
        return clean.replace('.', ',')
    }

    /**
     * Convierte una fecha del modelo al formato visible `dd/MM/aaaa`.
     *
     * Entradas: `AAAA-MM-DD` u «hoy»/«ayer»/«anteayer» (también en inglés), y la fecha de hoy.
     * Salida: fecha formateada, cadena vacía si se dio una fecha ilegible, o `null` si no se dio.
     */
    fun parseDate(value: Any?, today: LocalDate): String? {
        val text = cleanText(value) ?: return null
        val date = when (normalize(text)) {
            "hoy", "today" -> today
            "ayer", "yesterday" -> today.minusDays(1)
            "anteayer" -> today.minusDays(2)
            else -> try {
                LocalDate.parse(text.take(10))
            } catch (_: DateTimeParseException) {
                null
            }
        }
        // Una fecha ilegible deja el campo vacío para que el validador lo señale; nunca se adivina.
        return date?.takeIf { it in TransactionDateCodec.MIN_DATE..TransactionDateCodec.MAX_DATE }
            ?.let(TransactionDateCodec::format) ?: ""
    }

    /**
     * Busca la categoría local que corresponde a un nombre libre.
     *
     * Entradas: nombre dado por el modelo y catálogo. Salida: identificador o `null`.
     * Pasos: 1) coincidencia exacta sin acentos ni mayúsculas; 2) si no, una única coincidencia parcial.
     */
    fun resolveCategory(value: Any?, categories: List<Category>): String? {
        val wanted = normalize(cleanText(value) ?: return null)
        // 1. La coincidencia exacta gana siempre.
        categories.firstOrNull { normalize(it.name) == wanted }?.let { return it.id }
        // 2. Una coincidencia parcial solo se acepta si no es ambigua.
        val partial = categories.filter { normalize(it.name).contains(wanted) || wanted.contains(normalize(it.name)) }
        return partial.singleOrNull()?.id
    }

    /**
     * Nombre de categoría sin el emoji ni los signos que a veces añade el modelo («Pan 🍞»).
     *
     * Entrada: valor libre. Salida: nombre recortado o `null` si no queda texto.
     * Solo se quitan símbolos de los extremos; los de dentro («Ocio & viajes») se conservan.
     */
    private fun categoryName(value: Any?): String? =
        cleanText(value)?.trim { !it.isLetterOrDigit() }?.ifEmpty { null }

    /** Lee un entero desde número o texto; `null` si no es un entero exacto. */
    private fun parseInt(value: Any?): Int? = when (value) {
        is Number -> value.toDouble().takeIf { it % 1.0 == 0.0 && it in 1.0..31.0 }?.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    /** Recorta texto libre y lo limita a la longitud de una nota; `null` si queda vacío. */
    private fun cleanText(value: Any?): String? =
        (value as? String)?.trim()?.take(MAX_TRANSACTION_DESCRIPTION_LENGTH)?.trim()?.ifEmpty { null }
}

/**
 * Normaliza texto para comparar: minúsculas, sin acentos y sin espacios en los extremos.
 *
 * Entrada: texto libre. Salida: forma comparable.
 */
fun normalize(text: String): String =
    Normalizer.normalize(text.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")

/** Marcas combinantes (acentos separados por NFD); compilada una vez porque se usa en cada búsqueda. */
private val COMBINING_MARKS = Regex("\\p{M}+")
