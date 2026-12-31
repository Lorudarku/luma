package dev.okami.luma.assistant

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Expresión que no encaja nunca: para lo que un idioma no necesita. */
internal val NEVER = Regex("(?!)")

/**
 * Vocabulario de un idioma: todo lo que Luma sabe leer de un mensaje sin el modelo.
 *
 * Los algoritmos son los mismos en todos los idiomas; solo cambian estas palabras. Cada expresión se aplica
 * al texto ya pasado por [AssistantLanguage.clean] (minúsculas y sin acentos) y sus grupos significan lo mismo
 * en todos los idiomas, según se indica en cada campo.
 */
internal interface LanguageWords {
    val messages: MessageWords
    val amounts: AmountWords
    val dates: DateWords
    val periods: PeriodWords
    val questions: QuestionWords
    val requests: RequestWords
    val followUps: FollowUpWords

    /** Palabras (o pares de palabras seguidas) inequívocas de cada categoría de serie, por su identificador. */
    val categoryHints: Map<String, Set<String>>

    /**
     * Últimos retoques del texto normalizado, p. ej. pasar «€5» a «5€».
     *
     * Entrada: texto en minúsculas y sin acentos. Salida: texto de la misma longitud, para que las posiciones
     * sigan valiendo en el original.
     */
    fun tidy(text: String): String

    /** Forma singular aproximada de una palabra normalizada, que además es un prefijo suyo. */
    fun singular(word: String): String
}

/** Quién paga a quién y qué palabras no nombran nada; ver [UserMessage]. */
internal interface MessageWords {
    /** Verbos de gasto y de ingreso; el grupo 2 son los ingresos. Gana la primera alternativa que encaja. */
    val flow: Regex

    /** Palabras que rodean lo que se compró pero no lo nombran. */
    val emptyWords: Set<String>

    /** Órdenes con sus variantes, que tampoco nombran nada. */
    val order: Regex

    /** Conjunciones que separan dos cosas («pan y leche»). */
    val conjunctions: Set<String>

    /** Signos que pueden ir dentro de un nombre sin partirlo, además del espacio. */
    val nameJoiners: String
}

/** Cómo se escriben y se dicen los importes; ver [SaidAmounts]. */
internal interface AmountWords {
    /** Moneda justo detrás de un número. */
    val currencyAfter: Regex

    /** Moneda o céntimos al final de un precio dicho en voz alta. */
    val currencyEnd: Regex

    /** Números que son fechas, plazos, horas o medidas y nunca importes. */
    val notAmounts: List<Regex>

    /** Palabras que pueden seguir a un importe sin moneda; cualquier otra lo convierte en cantidad («2 entradas»). */
    val afterAmount: Set<String>

    /** Precios dichos en voz alta. Grupos: 1 y 2, euros en cifras o letras; 3, moneda; 4 a 6, céntimos (5 los nombra, 6 va suelto). */
    val spoken: Regex

    /** Céntimos sin euros delante; el grupo 1 es el número. */
    val onlyCents: Regex

    /** Lo que precede a una hora dicha con letras, al final del texto anterior. */
    val clockBefore: Regex

    /** Lo que sigue a un día del mes dicho con letras. */
    val dateAfter: Regex

    /** Dudas entre dos importes: no se elige ninguno. */
    val either: Regex

    /** Descuento en tanto por ciento; el grupo 1 es el número. */
    val discount: Regex

    /** Lo que precede al precio de antes de una rebaja, al final del texto anterior. */
    val listPriceBefore: Regex

    /** Cuántas unidades se compraron: lo que va antes del precio (grupo 1, cuántas) y lo que va después. */
    val each: List<Pair<Regex, Regex>>

    /** Valor de una cantidad escrita con letras, o `null` si no es un número positivo. */
    fun valueOf(words: String): Int?
}

/** Días concretos; ver [UserDateHint]. */
internal interface DateWords {
    /** Expresiones de un día concreto, de la más específica a la más general, y cómo se calculan. */
    val expressions: List<Pair<Regex, (MatchResult, LocalDate) -> LocalDate?>>

    /** Palabras de un periodo que no es un solo día. */
    val widerPeriod: Regex

    /** Día suelto por el que se pregunta: «ayer», «hoy» o «el día 14»; `null` si no hay ninguno. */
    fun singleDay(clean: String, today: LocalDate): LocalDate?

    /** Día del mes en cifras o letras, o `null`. */
    fun dayNumber(text: String): Int?
}

/** Periodos de una pregunta; ver [QuestionPeriodParser]. */
internal interface PeriodWords {
    /** Nombre de cada mes, en orden. */
    val months: List<String>

    /** Otros nombres de un mes y su número. */
    val otherMonths: Map<String, Int>

    /** Nombre de cada día, de lunes a domingo. */
    val weekdays: List<String>
    val numbers: Map<String, Int>

    /** Días de un mes. Grupos: primer día, último, mes y año. */
    val dayRange: Regex

    /** Un día de un mes. Grupos: día, mes y año. */
    val dayOfMonth: Regex

    /** Varios meses. Grupos: primer mes, último y año. */
    val monthRange: Regex

    /** Desde un mes. Grupos: mes y año. */
    val sinceMonth: Regex

    /** Un mes. Grupos: mes y año. */
    val singleMonth: Regex

    /** «Los últimos 30 días». Grupos: número y unidad de [units]. */
    val lastUnits: Regex
    val units: Map<String, ChronoUnit>
    val lastWeek: Regex
    val lastMonth: Regex
    val lastYear: Regex
    val weekend: Regex

    /** Si aparece, el fin de semana es el anterior aunque hoy sea sábado o domingo. */
    val past: String
    val everything: Regex
    val thisWeek: Regex
    val thisMonth: Regex
    val thisYear: Regex

    /** Palabras que forman parte de un periodo y no de lo que se busca. */
    val periodWords: Set<String>

    /** Pone las fechas en el orden que esperan las expresiones; solo se usa para leer el periodo. */
    fun arrange(clean: String): String
}

/** Preguntas sobre lo guardado; ver [QuestionResolver]. */
internal interface QuestionWords {
    /** Continúa la pregunta anterior; el grupo 1 es lo que cambia. */
    val followUp: Regex

    /** Qué dato pide la frase, de lo más concreto a lo más general; gana el primero que encaja. */
    val metrics: List<Pair<QuestionMetric, Regex>>

    /** Principio de una pregunta inequívoca. */
    val interrogative: Regex

    /** Un favor o un dato nuevo no es una pregunta aunque lleve interrogación. */
    val request: Regex

    /** Palabras corrientes que significan lo mismo que una categoría de serie entera, por su identificador. */
    val sameAsCategory: Map<String, String>

    /** Palabras de las que se habla al preguntar por el dinero propio. */
    val moneyTalk: Regex

    /** Pregunta por lo que queda: con una categoría, de su límite. */
    val leftInCategory: Regex

    /** Pregunta por lo que queda: sin fecha, es el dinero que hay. */
    val left: Regex

    /** Comercio o cosa que nombra la pregunta, en el grupo 1. */
    val place: Regex
    val notAPlace: Set<String>
    val connectors: Set<String>

    /** Expresiones corrientes que contienen el nombre de una categoría de serie sin nombrarla. */
    val notACategory: Regex
}

/** Qué pide el mensaje; ver [RequestRefiner]. */
internal interface RequestWords {
    /** Pide borrar algo. Lo que cuenta algo ya pasado no es una orden. */
    val deleteVerb: Regex
    val removeLimit: Regex
    val monthly: Regex
    val subscription: Regex
    val limit: Regex
    val alreadySpent: Regex
    val balance: Regex
    val haveMoney: Regex
    val negativeBalance: Regex
    val categoryWord: Regex
    val newCategory: Regex
    val edit: Regex
    val wasWord: Regex

    /** Corrige solo la fecha; con un importe es un gasto nuevo. */
    val editDate: Regex

    /** Habla de varios movimientos. */
    val plural: Regex
    val noteWord: Regex
    val lastOne: Regex
    val expenseWord: Regex
    val incomeWord: Regex

    /** Nombre de una categoría junto a la palabra que la anuncia, en el grupo 1; gana la primera que encaja. */
    val categoryNames: List<Regex>

    /** Correcciones que dicen cuál era el importe (grupo 1) y después cuál es (grupo 2). */
    val oldThenNew: List<Regex>

    /** Al revés: cuál es (grupo 1) y cuál era (grupo 2). */
    val newThenOld: Regex

    /** Importe nuevo a secas, en el grupo 1. */
    val newAmount: Regex

    /** Lo que precede a la fecha nueva, al final del texto anterior. */
    val beforeNewDate: Regex

    /** Tipo nuevo, en el grupo 1. */
    val newType: Regex

    /** Todo lo que va antes de la categoría nueva. */
    val beforeTarget: Regex

    /** Suma o resta a un límite, al final del texto anterior al importe; el grupo 1 solo si suma. */
    val limitChange: Regex

    /** Día del mes de un pago mensual, en el primer grupo que no esté vacío. */
    val monthDay: Regex

    /** El importe va delante de lo que describe («18 de pizza»). */
    val itemAfter: Regex

    /** Pide algo a Luma con rodeos. */
    val asksLuma: Regex

    /** Orden de apuntar algo; sin importe hay que preguntarlo. */
    val record: Regex

    /** Gastos que no han ocurrido o que no son del usuario. */
    val notMineOrNotYet: Regex

    /** Frases con una cifra cuyo verbo no cuenta un movimiento del usuario. */
    val tellsNoMovement: Regex

    /** Gasto que está por venir. */
    val notYet: Regex

    /** Empieza por una condición; se aplica al texto original, con acentos y mayúsculas. */
    val condition: Regex

    /** Parece una condición pero el gasto ya ha pasado. */
    val aside: Regex

    /** El usuario dice que pagó, compró o cobró algo, aunque la frase cuente también otra cosa. */
    val myMovement: Regex

    /** Pregunta de cuentas o de otra cosa: nunca es un movimiento nuevo. */
    val openQuestion: Regex

    /** Al usuario le toca la mitad. */
    val half: Regex

    /** Cuántos pagan, en el grupo 1: en cifras o con una palabra de [shares]. */
    val shared: Regex
    val shares: Map<String, Int>
    val inTotal: Regex

    /** Dinero que puede entrar aunque el verbo no lo aclare: entonces decide el modelo. */
    val maybeIncome: Regex
}

/** Mensajes que solo se entienden con el anterior; ver [ConversationMemory] y [LimitFollowUp]. */
internal interface FollowUpWords {
    /** Cambia el límite del que se acaba de hablar. */
    val changeLimit: Regex

    /** Quita el límite del que se acaba de hablar. */
    val removeLimit: Regex

    /** Repite el último movimiento. */
    val again: Regex

    /** Con lo que se empieza una corrección, sin decir nada de ella. */
    val correction: Regex

    /** Pasa el último movimiento a otra categoría, que va en el grupo 1. */
    val moveTo: Regex

    /** Añade algo a lo anterior, así que no lo corrige. */
    val addsMore: Regex
}
