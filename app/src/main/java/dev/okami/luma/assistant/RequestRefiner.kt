package dev.okami.luma.assistant

import dev.okami.luma.assistant.UserMessage.Companion.FLOW
import dev.okami.luma.assistant.UserMessage.Companion.decimal
import dev.okami.luma.assistant.UserMessage.Companion.sameAmount
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Lo que Luma entiende de un mensaje tras contrastar al modelo con las palabras del usuario.
 *
 * [requests] vacío significa que no hay nada que proponer. [missingAmount] indica que se quería
 * apuntar algo sin decir cuánto: se pregunta en lugar de inventarlo.
 */
data class Interpretation(val requests: List<ParsedRequest>, val missingAmount: Boolean = false)

/**
 * Contrasta la salida del modelo con lo que el usuario dijo de verdad.
 *
 * Los modelos pequeños eligen mal la herramienta, duplican movimientos, olvidan fechas o inventan
 * importes. El texto del usuario manda en todo lo que se puede leer sin ambigüedad (importes, fechas,
 * verbos, categorías nombradas) y el modelo decide lo demás. Tres reglas protegen los datos:
 * - nada se borra si el usuario no pide borrar, y un borrado nunca abarca más de lo que dijo;
 * - nada se cambia a un valor que el usuario no ha dicho;
 * - ningún importe se inventa.
 *
 * Es una función pura: no lee la base de datos ni guarda nada. El resultado sigue pasando por la
 * tarjeta de confirmación y por el validador de Luma.
 */
object RequestRefiner {
    private const val NUM = """(\d+(?:[.,]\d+)*)"""
    private const val CUR = """\s*(?:€|euros?|eur|pavos?)?"""
    private val SHARES = mapOf("dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10)
    private const val WAS = "(?:fue|fueron|era|eran|es|son|costo|costaron)"

    /** «Cancelé el viaje» cuenta algo que ya pasó: sin acentos se confunde con «cancele», así que no se admite. */
    private const val DELETE_ORDER = """\b(?:(?:quit|borr|elimin|suprim)(?:a|e|en|ar)?|(?:anul|cancel)(?:a|ar))(?:me|se)?(?:l[oa]s?)?\b"""
    private val DELETE_VERB = Regex("""$DELETE_ORDER|\bya no (?:quiero|pago|necesito|tengo|uso)\b""")

    /** «Ya no quiero gastar más de 100 en ocio» pone un límite: solo una orden lo quita. */
    private val REMOVE_LIMIT = Regex("""$DELETE_ORDER|\bya no quiero (?:el |un |mas |ningun )?(?:limite|tope|presupuesto)|\bsin (?:limite|tope)\b""")
    private val MONTHLY = Regex("""\b(?:al mes|cada mes|por mes|mensual(?:es|mente)?|todos los meses|(?:todos )?los dias \d{1,2})\b""")
    private val SUBSCRIPTION = Regex("""\bsuscripcion(?:es)?\b|\bcuota\b""")
    private val LIMIT = Regex(
        """\b(?:limites?|topes?|presupuestos?|limit(?:a|ar|ame))\b|\bgastar\b.{0,20}\b(?:mas de|menos de|por encima de|maximo|como mucho)\b""" +
            """|\b(?:maximo|como mucho)\b.{0,20}\bgast|\b(?:pon|fij|establec)\w*\b.{0,15}\bmaximo\b|\bno (?:me )?pas(?:e|ar|arme|emos) de\b""",
    )
    private val ALREADY_SPENT = Regex("""\b(?:gaste|gastado|pague|pagado|compre|comprado)\b""")
    private val BALANCE = Regex("""\bsaldo\b|\ben realidad tengo\b|\bnumeros rojos\b""")
    private val HAVE_MONEY = Regex("""\b(?:tengo|hay|quedan?)\b""")
    private val NEGATIVE_BALANCE = Regex("""\bnumeros rojos\b|\ben negativo\b""")
    private val CATEGORY_WORD = Regex("""\bcategorias?\b""")
    private val NEW_CATEGORY = Regex("""\b(?:crea\w*|anad\w+|nueva|haz\w*|quiero|necesito|pon(?:me)?)\b""")
    private val EDIT = Regex(
        """\b(?:cambia(?:me|lo|la)?|cambiar(?:lo|la)|(?:quiero|puedes) cambiar|corrige\w*|corregir|modifica\w*|rectifica\w*|en realidad|pasa(?:lo|la)?|mueve\w*)\b|\bpon(?:me|lo|la)? (?:lo |la |el )?(?:de |en )\b""" +
            """|\bno $WAS\b|,\s*(?:y )?no (?:\d|un[ao]?\b)|\b$WAS un (?:gasto|ingreso)\b""",
    )

    private val WAS_WORD = Regex("""\b$WAS\b""")

    /** «El taxi fue ayer» corrige la fecha, pero «la cena fue ayer, 30 euros» es un gasto nuevo. */
    private val EDIT_DATE = Regex("""\b$WAS (?:el |ayer\b|hoy\b|anteayer\b)""")
    private val PLURAL = Regex("""\b(?:todos|todas|todo lo)\b|\b(?:los|las) (?!\d)\p{L}+s\b""")
    private val NOTE_WORD = Regex("""\b(?:nota|concepto|nombre|descripcion|llama\w*)\b""")
    private val LAST_ONE = Regex("""\bultim[oa]\b""")
    private val EXPENSE_WORD = Regex("""\bgastos?\b""")
    private val INCOME_WORD = Regex("""\bingresos?\b""")
    private val CATEGORY_NAME = Regex(
        """\bcategorias?\s+(?:nueva\s+)?(?:(?:llamada|de|para|que se llame|sobre)\s+)?(?:(?:el|la|los|las|mis|mi)\s+)?([\p{L}\p{N}][\p{L}\p{N} ]*)""",
    )
    private val EMOJI = Regex("""[\p{So}\x{1F000}-\x{1FAFF}][\p{M}\p{Sk}\p{So}\x{200D}\x{1F000}-\x{1FAFF}]*""")

    /** Correcciones de importe: primero cuál era y después cuál es, o al revés. */
    private val OLD_THEN_NEW = listOf(Regex("""\bno $WAS $NUM$CUR\D{1,25}?$NUM"""), Regex("""\bde $NUM$CUR a $NUM"""))
    private val NEW_THEN_OLD = Regex("""$NUM$CUR,?\s*(?:y |que )?no (?:$WAS )?(?:de )?$NUM""")
    private val NEW_AMOUNT = Regex("""\b(?:a|$WAS|por) $NUM""")
    private val BEFORE_NEW_DATE = Regex("""\b(?:$WAS|a|al|para) (?:el )?$""")
    private val NEW_TYPE = Regex("""\b$WAS (?:un )?(gasto|ingreso)\b""")
    private val BEFORE_TARGET = Regex("""^.*\b(?:a|en|como|es)\b""")

    /** «Sube 50 el límite» suma o resta; «sube el límite a 50» lo fija. */
    private val LIMIT_CHANGE = Regex("""\b(?:(sub|aument|ampli)|baj|reduc|recort)\w*\s+$""")
    private val MONTH_DAY = Regex("""\bdias? (\d{1,2})\b|\b(\d{1,2}) de cada mes\b|\bel (\d{1,2})\b(?![.,]\d)(?!\s*(?:€|eur|pavo))""")
    private val ITEM_AFTER = Regex("""^\s*(?:€|euros?|eur|pavos?)?\s*(?:de|del|en|por|para)\b""")

    /** Pide algo a Luma con rodeos: «necesito crear…», «podrías añadir…», «quiero que me apuntes…». */
    private val ASKS_LUMA = Regex(
        """\b(?:quiero|quisiera|querria|necesito|(?:me )?gustaria|podrias|puedes|debo|(?:tengo|hay) que) (?:que )?(?:me |nos )?(?:lo |la )?""" +
            """(?:apunt|anot|registr|anad|agreg|met|pon|cre|borr|quit|elimin|cambi|corrig|modific|edit|ajust|fij|establec|limit)\w*""",
    )

    /** Orden de apuntar algo; sin importe hay que preguntarlo. */
    private val RECORD = Regex("""\b(?:apunt|anot|registr)(?:a|ar)(?:me|nos)?(?:l[oa]s?)?\b""")

    /**
     * Gastos que no han ocurrido o que no son del usuario: «casi me compro…», «no compré…», «quiero comprar…»,
     * «… pero no me lo he llevado», «mi hermana se ha gastado…», «mi vecino paga…».
     */
    private val NOT_MINE_OR_NOT_YET = Regex(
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
    private val TELLS_NO_MOVEMENT = Regex(
        """\b(?:me|nos|le|les) (?:(?:ha|han) (?:ofrec|pedid|dich|propuest|promet|recomend|coment|contad|ensen|presupuest|calculad)\w*|(?:ofrec|pid|dic|propon|promet|recomiend)\w*|dij\w+)""" +
            """|\bganan?\b|\b(?:mi|mis|su|sus|un|una) \p{L}+ (?:tienen?|deben?|ahorran?)\b|\b(?:me|nos) deben?\b""" +
            """|\b(?:ha|han) (?:subid|bajad|aumentad|encarecid)\w*|\b(?:suben?|bajan?|subio|subieron|bajaron)\b|\besta(?:n|ba|ban)? (?:a|en|por)\b""" +
            """|\b(?:tendr|deber|podr|querr|gustar|har|comprar|pagar|gastar|costar|necesitar|ahorrar)ia(?:n|s|mos)?\b""" +
            """|\b(?:quiero|queremos|necesito|necesitamos|pienso|espero) \p{L}+[aei]r(?:me|nos|l[oa]s?)?\b""" +
            """|\b(?:debo|debemos|(?:tengo|tenemos|hay) que) (?!pag)\p{L}+[aei]r(?:me|nos|l[oa]s?)?\b""" +
            """|\b(?:he|hemos) visto\b|\bvi un[ao]?s?\b|\b(?:necesito|necesitamos|(?:me|nos) faltan?)\b""",
    )

    /** Gasto que está por venir. «Esta mañana» y «por la mañana» ya han pasado. */
    private val NOT_YET = Regex(
        """\b(?:vendra|vendran|saldra|saldran)\b|\b(?:que viene|proxim[oa]s?)\b|(?<!esta )(?<!la )(?<!de )\bmanana\b|\b(?:tengo|tenemos|hay) que (?:comprar|pagar)""" +
            """|\b(?:sera|seran|costara|costaran|pagare|pagaremos|comprare|compraremos|gastare|gastaremos)\b""",
    )

    /** «Si me toca la lotería…» es una condición; «sí, 20 de pan» lleva acento o coma. */
    private val CONDITION = Regex("""^si\s+\p{L}""", RegexOption.IGNORE_CASE)

    /** «Si no recuerdo mal» o «si no me equivoco» no son condiciones: el gasto ya ha pasado. */
    private val ASIDE = Regex("""^si (?:no (?:recuerdo|me equivoco|me falla)|mal no recuerdo)\b""")

    /** El usuario dice que pagó, compró o cobró algo, aunque la frase cuente también otra cosa. */
    private val MY_MOVEMENT = Regex(
        """\b(?:pague|pagamos|gaste|gastamos|compre|compramos|cobre|cobramos)\b|\b(?:he|hemos) (?:pagado|gastado|comprado|cobrado)\b""" +
            """|\b(?:me|nos) (?:ha |han )?(?:pagado|pago|pagaron|cobrado|cobro|cobraron)\b""",
    )

    /** Pregunta de cuentas o de otra cosa: nunca es un movimiento nuevo. */
    private val OPEN_QUESTION = Regex("""^[¿\s]*(?:cuant[oa]s?|cual(?:es)?|cuando|quien(?:es)?|que|donde|como|por que|es|son|seria|crees|puedo|deberia)\b.*\?""")

    /** «A medias con Ana, 40 en total»: al usuario le toca la mitad. */
    private val HALF = Regex("""\ba medias\b""")

    /** «60 entre tres» o «entre 4 amigos»: cuántos pagan. «Entre dos tiendas» no reparte nada. */
    private val SHARED = Regex("""\bentre (?:los |las )?(\d{1,2}|${SHARES.keys.joinToString("|")})(?: (?:personas|amig[oa]s|colegas))?(?=\s*(?:$|[,.;!]|(?:y|en|de|del|el|la|hoy|ayer)\b))""")
    private val IN_TOTAL = Regex("""\b(?:en|de) total\b""")

    /**
     * Dinero que puede entrar aunque el verbo no lo aclare: «propinas 12», «bizum de Ana 20» o lo que alguien
     * le da al usuario («me han soltado cien euros»). Entonces decide el modelo.
     */
    private val MAYBE_INCOME = Regex(
        """\b(?:ingresos?|bizum|transferencia|propinas?|beca|premio|loteria|paga|herencia|pension|paro|subsidio|ayuda|intereses|dividendos?|extra|clases?|trabajos?|encargos?|factura)\b""" +
            """|\b(?:me|nos) (?:ha|han|da|dan|dio|dieron)\b""",
    )

    /** Acción que pide el mensaje. */
    private enum class Intent { ASK, SET_LIMIT, REMOVE_LIMIT, BALANCE, CREATE_CATEGORY, DELETE_CATEGORY, EDIT, DELETE_MONTHLY, DELETE, CREATE_MONTHLY, CREATE }

    /**
     * Interpreta la respuesta del modelo a la luz del mensaje.
     *
     * Entradas: respuesta del modelo, texto del usuario, categorías locales y hoy.
     * Salida: peticiones listas para buscar datos y mostrar la tarjeta.
     * Pasos: 1) traduce las llamadas; 2) si el modelo pide acciones de clases distintas, solo se
     * descartan las que el usuario no ha pedido; 3) la acción sale de las palabras del usuario y, si no
     * son claras, del modelo; 4) se completa o corrige cada campo de esa acción.
     */
    fun refine(reply: ModelReply, userText: String, categories: List<Category>, today: LocalDate): Interpretation {
        val said = UserMessage(userText, today, categories)
        // 1. Sin llamadas utilizables, solo cuenta lo que diga el mensaje.
        val called = reply is ModelReply.ToolCalls
        val parsed = (reply as? ModelReply.ToolCalls)?.calls.orEmpty()
            .map { ToolCallParser.parse(it.name, it.arguments, categories, today) }.filter { it != ParsedRequest.Unusable }
        val question = QuestionResolver.isQuestion(userText)
        // 2. «Gasté 5 en café y borra el taxi»: no se sabe a cuál se refiere cada palabra.
        val asked = if (question || parsed.map(::kindOf).distinct().size == 1) parsed else parsed.filter { allowed(it, said) }.map { onlyAsMany(it, said) }
        if (!question && asked.map(::kindOf).distinct().size > 1) return Interpretation(asked)
        val first = asked.firstOrNull() ?: parsed.firstOrNull()
        val proposal = (first as? ParsedRequest.Ready)?.proposal
        // 3-4. Cada acción tiene sus propias comprobaciones.
        return when (if (question) Intent.ASK else saidIntent(said, first) ?: modelIntent(said, first, called)) {
            Intent.ASK -> Interpretation(parsed.filterIsInstance<ParsedRequest.Ask>().ifEmpty { listOf(ParsedRequest.Ask(null, null, null)) }
                .filter { QuestionResolver.isAnswerable(it, said) })
            Intent.SET_LIMIT -> setLimit(first as? ParsedRequest.SetLimit, said)
            Intent.REMOVE_LIMIT -> one(ParsedRequest.RemoveLimit(limitCategory(said) ?: (first as? ParsedRequest.RemoveLimit)?.categoryId))
            Intent.BALANCE -> balance(first as? ParsedRequest.AdjustBalance, said)
            Intent.CREATE_CATEGORY -> newCategory(proposal as? AssistantProposal.CreateCategory, said)
            Intent.DELETE_CATEGORY -> deleteCategory(first as? ParsedRequest.DeleteCategory, said)
            Intent.EDIT -> edit(first as? ParsedRequest.Edit, said)
            Intent.DELETE_MONTHLY -> deleteMonthly(first, said)
            Intent.DELETE -> delete(parsed, said)
            Intent.CREATE_MONTHLY -> if (happened(said)) createMonthly(proposal, said) else NOTHING
            Intent.CREATE -> if (happened(said) && !comesLater(said)) create(parsed, said) else NOTHING
            // «Me han pagado la clase» cuenta un movimiento: si el modelo no lo ve, se pregunta cuánto fue.
            null -> if (called && said.amounts.isEmpty() && said.has(FLOW) && said.nameIn() != null && !question && happened(said) && !comesLater(said)) {
                Interpretation(emptyList(), missingAmount = true)
            } else NOTHING
        }
    }

    private val NOTHING = Interpretation(emptyList())

    /**
     * Indica si el mensaje puede ser un movimiento del usuario.
     *
     * Apuntar algo falso es peor que no entenderlo: ante una intención, una condición, una pregunta o un
     * gasto ajeno no se propone nada, salvo que pida apuntarlo («apunta 20 que se ha gastado Ana»).
     * Si además dice que pagó o cobró («me pidió 60 y se los pagué»), sí lo es. «Tengo que pagar 30 al mes» puede
     * ser un gasto mensual; si es de una vez, lo descarta [comesLater].
     */
    private fun happened(said: UserMessage): Boolean =
        said.has(RECORD) || said.has(ASKS_LUMA) || !(said.has(NOT_MINE_OR_NOT_YET) || (said.has(TELLS_NO_MOVEMENT) && !said.has(MY_MOVEMENT)) || (CONDITION.containsMatchIn(said.raw.trim()) && !said.has(ASIDE)) || said.has(OPEN_QUESTION))

    /** Indica si el gasto está por venir; «pagué la cuota del mes que viene» ya ha pasado. */
    private fun comesLater(said: UserMessage): Boolean = said.has(NOT_YET) && !said.has(RECORD) && !said.has(ALREADY_SPENT)

    /** Interpretación con una sola petición. */
    private fun one(request: ParsedRequest) = Interpretation(listOf(request))

    /**
     * Acción que dicen las palabras del usuario, de lo más concreto a lo más general.
     *
     * Entradas: mensaje y primera petición del modelo, que solo desempata entre borrar un movimiento o
     * un mensual. Salida: acción o `null` si las palabras no bastan.
     */
    private fun saidIntent(said: UserMessage, model: ParsedRequest?): Intent? {
        val removes = said.has(DELETE_VERB)
        val hasAmount = said.amounts.isNotEmpty()
        val edits = said.has(EDIT) || (!hasAmount && said.has(EDIT_DATE))
        return when {
            said.has(LIMIT) && !said.has(ALREADY_SPENT) -> if (said.has(REMOVE_LIMIT)) Intent.REMOVE_LIMIT else Intent.SET_LIMIT
            hasAmount && (said.has(BALANCE) || (model is ParsedRequest.AdjustBalance && said.has(HAVE_MONEY))) -> Intent.BALANCE
            said.has(CATEGORY_WORD) && removes && !hasAmount -> Intent.DELETE_CATEGORY
            said.has(CATEGORY_WORD) && !edits && !hasAmount && said.has(NEW_CATEGORY) -> Intent.CREATE_CATEGORY
            removes && (said.has(MONTHLY) || said.has(SUBSCRIPTION)) -> Intent.DELETE_MONTHLY
            // «Quita Netflix» puede ser un mensual; «quita el gasto de ayer», no.
            removes && model is ParsedRequest.DeleteMonthly && saidType(said) == null && said.dates.isEmpty() -> Intent.DELETE_MONTHLY
            removes -> Intent.DELETE
            edits -> Intent.EDIT
            said.has(MONTHLY) && hasAmount -> Intent.CREATE_MONTHLY
            said.has(RECORD) && !hasAmount && !said.has(CATEGORY_WORD) -> Intent.CREATE
            else -> null
        }
    }

    /**
     * Acción del modelo cuando el usuario no usó palabras inequívocas.
     *
     * Entradas: mensaje, petición del modelo y si llamó a alguna herramienta. Salida: acción o `null`.
     * Un borrado que nadie ha pedido nunca se admite; si hay un importe, es un movimiento nuevo.
     */
    private fun modelIntent(said: UserMessage, model: ParsedRequest?, called: Boolean): Intent? {
        val create = Intent.CREATE.takeIf { said.amounts.isNotEmpty() }
        return when (model) {
            // «El cine nueve euros» no corrige nada: con importe hace falta un «fue» o un «eran».
            is ParsedRequest.Edit -> if (!said.has(FLOW) && (create == null || said.has(WAS_WORD)) && edit(model, said).requests.isNotEmpty()) Intent.EDIT else create
            is ParsedRequest.AdjustBalance -> if (said.has(HAVE_MONEY) && create != null) Intent.BALANCE else create
            // «Tendría que ahorrar 200» no pide un límite ni cuenta un gasto.
            is ParsedRequest.SetLimit -> if (said.has(FLOW) || !happened(said)) create else create?.let { Intent.SET_LIMIT }
            // «Taxi 8 pavos» no pregunta nada.
            is ParsedRequest.Ask -> if (QuestionResolver.looksLikeQuestion(said.raw)) Intent.ASK else create ?: Intent.ASK
            is ParsedRequest.Ready -> if (model.proposal is AssistantProposal.CreateCategory) create else Intent.CREATE
            // Si el modelo contestó con una frase, solo se apunta cuando está claro qué fue.
            else -> create?.takeIf { called || (said.nameIn() != null && (said.has(FLOW) || said.hintIn() != null)) }
        }
    }

    /** Clase de una petición, para saber si el modelo mezcla acciones. */
    private fun kindOf(request: ParsedRequest): Any = if (request is ParsedRequest.Ready) request.proposal::class else request::class

    /** Un borrado de «todos» se queda en uno si el usuario no habló en plural. */
    private fun onlyAsMany(request: ParsedRequest, said: UserMessage): ParsedRequest =
        if (request is ParsedRequest.Delete) request.copy(all = request.all && said.has(PLURAL)) else request

    /** Una acción de un mensaje mezclado solo se admite si el usuario usó una palabra que la pida. */
    private fun allowed(request: ParsedRequest, said: UserMessage): Boolean = when (request) {
        is ParsedRequest.Delete, is ParsedRequest.DeleteMonthly -> said.has(DELETE_VERB)
        is ParsedRequest.DeleteCategory -> said.has(DELETE_VERB) && said.has(CATEGORY_WORD)
        is ParsedRequest.RemoveLimit -> said.has(REMOVE_LIMIT) && said.has(LIMIT)
        is ParsedRequest.SetLimit -> said.has(LIMIT) && said.saysAmount(request.amountText)
        is ParsedRequest.Edit -> said.has(EDIT) && request.changes.amountText?.let(said::saysAmount) != false
        is ParsedRequest.AdjustBalance -> said.has(BALANCE)
        is ParsedRequest.Ready -> when (val proposal = request.proposal) {
            is AssistantProposal.CreateMovements -> proposal.drafts.all { said.saysAmount(it.amountText) }
            is AssistantProposal.CreateMonthly -> said.has(MONTHLY)
            is AssistantProposal.CreateCategory -> said.has(CATEGORY_WORD)
            else -> true
        }
        is ParsedRequest.Ask, ParsedRequest.Unusable -> true
    }

    /**
     * Pone o cambia un límite. «Sube 50 el límite de ocio» suma al que ya hay; la cuenta la hace Luma.
     *
     * Entradas: petición del modelo, si la hay, y mensaje. Salida: límite o aviso de que falta el importe.
     */
    private fun setLimit(model: ParsedRequest.SetLimit?, said: UserMessage): Interpretation {
        val category = limitCategory(said) ?: model?.categoryId
        val amount = said.amounts.firstOrNull { sameAmount(it.text, model?.amountText) } ?: said.amounts.firstOrNull()
            ?: return Interpretation(emptyList(), missingAmount = true)
        val change = LIMIT_CHANGE.find(said.clean.substring(0, amount.range.first))
        val current = said.categories.firstOrNull { it.id == category }?.monthlyLimit?.amountMinor?.let { BigDecimal.valueOf(it, 2) }
        val delta = decimal(amount.text)
        val text = if (change == null || current == null || delta == null) amount.text
        else (if (change.groups[1] != null) current + delta else current - delta).toPlainString().replace('.', ',')
        return one(ParsedRequest.SetLimit(category, text))
    }

    /** Categoría de un límite: solo si el usuario nombra la categoría entera. */
    private fun limitCategory(said: UserMessage): String? = QuestionResolver.sameCategoryIn(said.raw, said.categories)

    /** Ajuste de saldo con el importe y el signo que dijo el usuario. */
    private fun balance(model: ParsedRequest.AdjustBalance?, said: UserMessage): Interpretation {
        val amount = said.amounts.firstOrNull { sameAmount(it.text, model?.targetText) } ?: said.amounts.last()
        return one(ParsedRequest.AdjustBalance(amount.text, amount.negative || said.has(NEGATIVE_BALANCE)))
    }

    /** Categoría nueva: el nombre lo dice el usuario; del modelo solo se toma el emoji y la forma del nombre. */
    private fun newCategory(model: AssistantProposal.CreateCategory?, said: UserMessage): Interpretation {
        val name = model?.name?.takeIf(said::says) ?: categoryNameIn(said) ?: return NOTHING
        val emoji = EMOJI.find(said.raw)?.value ?: model?.emoji
        val request = ToolCallParser.parse(AssistantToolNames.CREATE_CATEGORY, mapOf("nombre" to name, "emoji" to emoji), said.categories, said.today)
        return if (request == ParsedRequest.Unusable) NOTHING else one(request)
    }

    /** Borrado de una categoría que el usuario ha nombrado; nunca de otra que diga el modelo. */
    private fun deleteCategory(model: ParsedRequest.DeleteCategory?, said: UserMessage): Interpretation {
        val named = QuestionResolver.categoryNamedIn(said.raw, said.categories)?.let { id -> said.categories.first { it.id == id }.name }
        val name = named ?: model?.name?.takeIf(said::says) ?: categoryNameIn(said) ?: return NOTHING
        return one(ParsedRequest.DeleteCategory(name))
    }

    /** Nombre que sigue a la palabra «categoría», con las letras originales. */
    private fun categoryNameIn(said: UserMessage): String? =
        CATEGORY_NAME.find(said.clean)?.groups?.get(1)?.range?.let(said::original)?.ifEmpty { null }

    /**
     * Corrige un movimiento con valores que el usuario ha dicho.
     *
     * Entradas: petición del modelo, si la hay, y mensaje. Salida: edición, o nada si no queda ningún cambio.
     * Pasos: 1) importes viejo y nuevo; 2) fechas de búsqueda y nueva; 3) tipo y categoría nuevos;
     * 4) la nota solo cambia si se habla de ella; 5) palabras para encontrar el movimiento.
     */
    private fun edit(model: ParsedRequest.Edit?, said: UserMessage): Interpretation {
        // 1. «No fueron 15, fueron 12», «16, no 14,60» o «de 15 a 12».
        val (old, new) = correctedAmounts(said)
        val newType = NEW_TYPE.find(said.clean)?.groupValues?.get(1)?.let(ToolCallParser::parseType)
        val newAmount = new ?: model?.changes?.amountText?.takeIf { said.saysAmount(it) && !sameAmount(it, old) && newType == null }
        // 2. Con dos fechas, la primera es la que tenía; con una, depende de lo que la precede.
        val single = said.dates.singleOrNull()
        val moved = single?.takeIf { newAmount == null && BEFORE_NEW_DATE.containsMatchIn(said.clean.substring(0, it.range.first)) }
        val newDate = if (said.dates.size > 1) said.dates.last() else moved
        val oldDate = if (said.dates.size > 1) said.dates.first() else single.takeIf { moved == null }
        // 3. «Cambia lo de Amazon a Tecnología»: la categoría nueva va detrás de «a» o «en».
        val target = BEFORE_TARGET.find(said.clean)?.let { said.clean.substring(it.range.last + 1) }.orEmpty()
        val newCategory = QuestionResolver.sameCategoryIn(target, said.categories)
            ?: model?.changes?.categoryId?.takeIf { id -> said.categories.any { it.id == id && said.says(it.name) } }
        // 4. El modelo suele repetir la búsqueda como nota nueva.
        val note = model?.changes?.description?.takeIf { said.has(NOTE_WORD) && said.says(it) }
        val changes = MovementChanges(newType, newAmount, newDate?.let { TransactionDateCodec.format(it.date) }, newCategory != null, newCategory, note)
        if (changes.isEmpty) return NOTHING
        // 5. El nombre de la categoría nueva no describe el movimiento.
        val categoryWords = said.categories.firstOrNull { it.id == newCategory }?.let { category -> MESSAGE_WORD.findAll(normalize(category.name)).map { it.value }.toSet() }
        return one(ParsedRequest.Edit(MovementQuery(
            text = said.searchText(model?.query?.text, categoryWords.orEmpty()),
            dateText = oldDate?.let { TransactionDateCodec.format(it.date) },
            amountText = old ?: said.amounts.firstOrNull { !sameAmount(it.text, newAmount) }?.text,
            type = newType?.let { if (it == TransactionType.EXPENSE) TransactionType.INCOME else TransactionType.EXPENSE },
        ), changes))
    }

    /** Importes viejo y nuevo de una corrección; `null` el que no se diga. */
    private fun correctedAmounts(said: UserMessage): Pair<String?, String?> {
        val group = { match: MatchResult, index: Int -> ToolCallParser.normalizeAmount(match.groupValues[index]) }
        OLD_THEN_NEW.firstNotNullOfOrNull { it.find(said.clean) }?.let { return group(it, 1) to group(it, 2) }
        NEW_THEN_OLD.find(said.clean)?.let { return group(it, 2) to group(it, 1) }
        return null to NEW_AMOUNT.findAll(said.clean).map { group(it, 1) }.lastOrNull(said::saysAmount)
    }

    /**
     * Borra uno o varios movimientos que el usuario describe.
     *
     * Entradas: peticiones del modelo y mensaje. Salida: borrados o nada si no se dice qué borrar.
     * Pasos: 1) varias peticiones del modelo se conservan, sin fechas ni palabras inventadas; 2) una sola
     * se rehace con las palabras del usuario; 3) «todos» solo si habló en plural; 4) un periodo («los
     * gastos de noviembre») es obligatorio.
     */
    private fun delete(parsed: List<ParsedRequest>, said: UserMessage): Interpretation {
        val asked = parsed.filterIsInstance<ParsedRequest.Delete>()
        val date = said.dates.map { it.date }.distinct().singleOrNull()
        // 1. «Borra el café y el taxi» puede llegar como dos llamadas.
        if (asked.size > 1) {
            val shared = date?.let(TransactionDateCodec::format)
            return Interpretation(asked.filter { it.query.text?.let(said::says) == true || said.saysAmount(it.query.amountText) }
                .map { it.copy(query = it.query.copy(dateText = shared ?: it.query.dateText), all = it.all && said.has(PLURAL)) })
        }
        // 2. Fechas, tipo e importe salen del mensaje.
        val all = said.has(PLURAL)
        val period = if (said.widerPeriod) QuestionPeriodParser.find(said.raw, said.today) else null
        val text = said.searchText(asked.firstOrNull()?.query?.text)
        val query = MovementQuery(
            // 3. «Todos los cafés» busca «café».
            text = if (all) text?.split(' ')?.joinToString(" ") { word -> word.take(singular(normalize(word)).length) } else text,
            dateText = date?.takeIf { period == null }?.let(TransactionDateCodec::format),
            amountText = said.amounts.singleOrNull()?.text,
            type = saidType(said),
            period = period,
        )
        // 4. Un periodo que no se sabe leer no se ignora: se borraría de más.
        if (said.widerPeriod && period == null) return NOTHING
        val described = query.text != null || query.dateText != null || query.amountText != null || period != null || (!all && said.has(LAST_ONE))
        return if (described) one(ParsedRequest.Delete(query, all)) else NOTHING
    }

    /** Tipo que nombra el usuario («todos los gastos»), si solo nombra uno. */
    private fun saidType(said: UserMessage): TransactionType? {
        val expense = said.has(EXPENSE_WORD)
        return when {
            expense == said.has(INCOME_WORD) -> null
            expense -> TransactionType.EXPENSE
            else -> TransactionType.INCOME
        }
    }

    /** Borrado de un mensual con las palabras y el importe del usuario. */
    private fun deleteMonthly(model: ParsedRequest?, said: UserMessage): Interpretation {
        val modelText = (model as? ParsedRequest.DeleteMonthly)?.query?.text ?: (model as? ParsedRequest.Delete)?.query?.text
        return one(ParsedRequest.DeleteMonthly(MovementQuery(said.searchText(modelText), null, said.amounts.singleOrNull()?.text)))
    }

    /**
     * Mensual nuevo con importe, tipo y día del mensaje; el día del modelo solo vale si no se dijo ninguno.
     *
     * Entradas: propuesta del modelo (mensual, movimiento u otra) y mensaje. Salida: propuesta mensual.
     */
    private fun createMonthly(proposal: AssistantProposal?, said: UserMessage): Interpretation {
        val monthly = proposal as? AssistantProposal.CreateMonthly
        val draft = monthly?.draft ?: (proposal as? AssistantProposal.CreateMovements)?.drafts?.firstOrNull()
        val amount = said.amounts.firstOrNull { sameAmount(it.text, draft?.amountText) } ?: said.amounts.first()
        val day = MONTH_DAY.find(said.clean)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 1..31 }
            ?: monthly?.dayOfMonth ?: said.today.dayOfMonth
        return one(ParsedRequest.Ready(AssistantProposal.CreateMonthly(draftFor(said, amount, said.clean.indices, draft, said.flowIn(), ""), day)))
    }

    /**
     * Movimientos nuevos: uno por cada importe que dijo el usuario.
     *
     * Entradas: peticiones del modelo y mensaje. Salida: propuesta, o aviso de que falta el importe.
     * Pasos: 1) sin importes no hay nada que apuntar; 2) si el mensaje cuenta cosas («2 entradas a 9»)
     * se respeta la cuenta del modelo, que saldrá marcada; 3) reparte el mensaje en un trozo por
     * importe; 4) cada importe toma el borrador del modelo que lo lleva, o uno hecho con su trozo;
     * 5) fecha y tipo salen de las palabras más cercanas.
     */
    private fun create(parsed: List<ParsedRequest>, said: UserMessage): Interpretation {
        val drafts = parsed.mapNotNull { (it as? ParsedRequest.Ready)?.proposal }.flatMap { proposal ->
            when (proposal) {
                is AssistantProposal.CreateMovements -> proposal.drafts
                is AssistantProposal.CreateMonthly -> listOf(proposal.draft)
                else -> emptyList()
            }
        }
        // 1. El modelo inventa un importe antes que preguntar.
        if (said.amounts.isEmpty()) return Interpretation(emptyList(), missingAmount = true)
        val single = said.amounts.size == 1
        val amounts = said.amounts.map { it.copy(text = payable(said, it, single)) }
        // 2. Un producto o una suma no está escrito tal cual: decide el usuario en la tarjeta.
        if (amounts == said.amounts && SaidAmounts.hasQuantities(said.clean) && drafts.isNotEmpty() && drafts.none { said.saysAmount(it.amountText) }) {
            return one(ParsedRequest.Ready(AssistantProposal.CreateMovements(drafts.map { it.copy(dateText = dateFor(said, 0, it.dateText)) })))
        }
        // 3-5. En el orden en que se dijeron; repetir un importe solo cuenta si el usuario lo dijo dos veces.
        val left = drafts.toMutableList()
        var flow: TransactionType? = null
        val result = amounts.take(MAX_DRAFTS_PER_REQUEST).mapIndexed { index, amount ->
            val draft = left.filter { sameAmount(it.amountText, amount.text) }.maxByOrNull { it.description.length } ?: drafts.singleOrNull()?.takeIf { single }
            draft?.let { left.remove(it) }
            val start = if (index == 0) 0 else said.amounts[index - 1].range.last + 1
            flow = (if (single) said.flowIn() else said.flowIn(start..amount.range.last)) ?: flow
            draftFor(said, amount, if (single) said.clean.indices else segment(said, index), draft, flow, dateFor(said, index, draft?.dateText))
        }
        return one(ParsedRequest.Ready(AssistantProposal.CreateMovements(result)))
    }

    /**
     * Lo que paga el usuario por un importe que ha dicho.
     *
     * Entradas: mensaje, importe y si es el único. Salida: importe con coma decimal, que la tarjeta marca
     * para revisar si no está escrito tal cual. Pasos: 1) «tres entradas a 9» son 27 y «de 40 con un 25 % de
     * descuento», 30; 2) «a medias, 40 en
     * total» son 20 y «60 entre tres», también, redondeado al céntimo.
     */
    private fun payable(said: UserMessage, amount: SaidAmount, single: Boolean): String {
        val total = SaidAmounts.discounted(said.clean, amount) ?: SaidAmounts.total(said.clean, amount)
        val shares = when {
            !single -> null
            said.has(HALF) && said.has(IN_TOTAL) -> 2
            else -> SHARED.find(said.clean)?.groupValues?.get(1)?.let { SHARES[it] ?: it.toIntOrNull() }?.takeIf { it > 0 }
        } ?: return total
        val part = decimal(total)?.divide(BigDecimal(shares), 2, RoundingMode.HALF_UP) ?: return total
        return part.stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /**
     * Borrador de un importe con lo que dice su trozo de mensaje y lo que propuso el modelo.
     *
     * La categoría sale, por orden, de la que nombra el usuario, de una propia del usuario elegida por el
     * modelo, de una palabra inequívoca ([CategoryHints]) y del modelo.
     */
    private fun draftFor(said: UserMessage, amount: SaidAmount, segment: IntRange, model: MovementDraft?, flow: TransactionType?, dateText: String): MovementDraft {
        val hint = said.hintIn(segment)
        // Sin nada que hable de cobrar, «flores 15 euros» es un gasto aunque el modelo diga otra cosa.
        val type = flow ?: model?.type?.takeIf { hint == null && said.has(MAYBE_INCOME) } ?: TransactionType.EXPENSE
        val own = model?.categoryId?.takeIf { id -> said.categories.any { it.id == id && !it.isDefault } }
        val named = QuestionResolver.categoryNamedIn(said.clean.substring(segment), said.categories)
        // Con varios importes el modelo copia a veces el mensaje entero en cada nota.
        val note = model?.description?.takeIf { it.isNotEmpty() && said.says(it) && it.none(Char::isDigit) && it.length <= segment.count() }
            ?: said.nameIn(segment)?.replaceFirstChar(Char::titlecase)
        return MovementDraft(
            type = type, amountText = amount.text, dateText = dateText,
            categoryId = named ?: own ?: hint.takeIf { type == TransactionType.EXPENSE } ?: model?.categoryId,
            description = note.orEmpty(),
        )
    }

    /**
     * Fecha de un importe.
     *
     * Entradas: mensaje, posición del importe y fecha del modelo. Salida: fecha visible.
     * Pasos: 1) sin fechas dichas es hoy, salvo que hable de un periodo más ancho ([dateWithin]);
     * 2) una sola fecha vale para todos; 3) con varias, la anterior más cercana si el mensaje empieza
     * por una fecha («hoy 30… y ayer 15…»), o la siguiente si las dice al final.
     */
    private fun dateFor(said: UserMessage, index: Int, modelDate: String?): String {
        val dates = said.dates
        val chosen = when {
            // 1. El modelo se equivoca al restar días, así que solo decide si no hay otra pista.
            dates.isEmpty() -> return if (said.widerPeriod) dateWithin(said, modelDate) else TransactionDateCodec.format(said.today)
            // 2. «El sábado: 25 de cena y 6 de taxi».
            dates.map { it.date }.distinct().size == 1 -> dates.first()
            // 3. Cada fecha acompaña a los importes de su lado.
            else -> said.amounts[index].range.first.let { at ->
                if (dates.first().range.first < said.amounts.first().range.first) dates.last { it.range.first < at }
                else dates.firstOrNull { it.range.first > at } ?: dates.last()
            }
        }
        return TransactionDateCodec.format(chosen.date)
    }

    /**
     * Día de un gasto del que solo se dice el periodo («el finde», «la semana pasada»).
     *
     * Entradas: mensaje y fecha del modelo. Salida: la del modelo si cae en ese periodo; si no, su último día
     * que ya haya llegado, que el usuario ve y puede cambiar en la tarjeta.
     */
    private fun dateWithin(said: UserMessage, modelDate: String?): String {
        val period = QuestionPeriodParser.find(said.raw, said.today) ?: return modelDate ?: TransactionDateCodec.format(said.today)
        val proposed = modelDate?.let(TransactionDateCodec::parse)
        val last = minOf(period.end, said.today)
        return if (proposed != null && proposed <= last && (period.start == null || proposed >= period.start)) modelDate else TransactionDateCodec.format(last)
    }

    /**
     * Trozo del mensaje que describe un importe entre varios.
     *
     * «18 de pizza y 9 de cine» lo dice detrás; «pan 1,20, fruta 4,75», delante.
     */
    private fun segment(said: UserMessage, index: Int): IntRange {
        val at = said.amounts[index].range
        val end = if (index == said.amounts.lastIndex) said.clean.length else said.amounts[index + 1].range.first
        val start = if (index == 0) 0 else said.amounts[index - 1].range.last + 1
        return if (ITEM_AFTER.containsMatchIn(said.clean.substring(at.last + 1))) at.last + 1 until end else start until at.first
    }
}
