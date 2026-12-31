package dev.okami.luma.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Doce meses, en orden, con sus abreviaturas habituales. */
private val MONTH_NAMES = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
private val SHORT_MONTHS = mapOf("jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7, "aug" to 8, "sept" to 9, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12)
private val ANY_MONTH = (MONTH_NAMES + SHORT_MONTHS.keys).joinToString("|")
private val WEEKDAY_NAMES = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

/** Terminación de un ordinal en cifras: «3rd», «21st». */
private const val ORDINAL = "(?:st|nd|rd|th)"

/** Día del mes en cifras, para no confundir «in november 45» con una fecha. */
private const val DAY = """(?:3[01]|[12]\d|0?[1-9])"""

/** Moneda tras un número, después de [EnglishWords.tidy]. «5 pounds of potatoes» es un peso. */
private const val MONEY = """\s*(?:€|euros?\b|eur\b|bucks?\b|quid\b|dollars?\b|pounds?\b(?! of\b))"""

private val SMALL = mapOf(
    "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
    "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
)
private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fourty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

// Números con letras, de menor a mayor: «forty-two», «a hundred and fifty», «one thousand two hundred».
private val ANY_ONES = SMALL.filterValues { it < 10 }.keys.joinToString("|", "(?:", ")")
private val ANY_TENS = TENS.keys.joinToString("|", "(?:", ")")
private val UP_TO_99 = "(?:$ANY_TENS[ -]$ANY_ONES|$ANY_TENS|${SMALL.keys.sortedByDescending { it.length }.joinToString("|")})"
private val HUNDREDS = "(?:an?|$UP_TO_99) hundred(?: (?:and )?$UP_TO_99)?"
private val WHOLE = "(?:(?:$HUNDREDS|$UP_TO_99|an?) (?:thousand|grand)(?: (?:and )?(?:$HUNDREDS|$UP_TO_99))?|$HUNDREDS|$UP_TO_99)"

/** Un importe cualquiera, en cifras o letras y con moneda o sin ella. */
private val ANY_AMOUNT = "(?:\\d+(?:[.,]\\d+)*|$WHOLE)\\b(?![.,]\\d)(?:$MONEY)?"

/**
 * Dónde puede ir una orden: al principio, tras una pausa o tras palabras que la introducen.
 *
 * En inglés el verbo no cambia al mandar: «change the date» es una orden, pero «got 2 euros change» no.
 */
private const val ORDER_AT = """(?:^|[,.;:!?] *|\b(?:and|then|please|pls|plz|just|now|you|let's|lets|want to|wanna|need to|have to|like to|ok|okay|hey|so|also|can|could) )"""

/** Vocabulario inglés, británico y americano. Las palabras van en minúsculas, como las deja [normalize]. */
internal object EnglishWords : LanguageWords {
    override val messages = EnglishMessages
    override val amounts = EnglishAmounts
    override val dates = EnglishDates
    override val periods = EnglishPeriods
    override val questions = EnglishQuestions
    override val requests = EnglishRequests
    override val followUps = EnglishFollowUps

    /** «Gas» no está: es gasolina en Estados Unidos y la factura del gas en el Reino Unido. */
    override val categoryHints = mapOf(
        "default-food" to "food,groceries,grocery,supermarket,greengrocer,greengrocers,butcher,butchers,bakery,bread,milk,eggs,cheese,meat,fruit,vegetables,veg,veggies," +
            "rice,pasta,cereal,yoghurt,yogurt,tesco,sainsbury,sainsburys,asda,aldi,lidl,morrisons,waitrose,walmart,kroger,costco,safeway,mercadona,carrefour," +
            "coffee pods,coffee beans,ground coffee,pizza base",
        "default-tech" to "phone,laptop,computer,tablet,ipad,iphone,headphones,earphones,earbuds,airpods,charger,keyboard,monitor,printer,console,software,electronics,tv,television,smartwatch",
        "default-eating-out" to "restaurant,bar,pub,cafe,coffee,coffee shop,dinner,dined,lunch,breakfast,brunch,takeaway,takeout,tapas,beer,pint,wine,burger,pizza,pizzeria,kebab,sushi,toast," +
            "sandwich,ice cream,eating out,starbucks,fast food,mcdonald,mcdonalds,burger king,deliveroo,uber eats,ubereats,doordash",
        "default-fuel" to "petrol,gasoline,gasolin,diesel,fuel,petrol station,gas station,refuelled,refueled,refuelling",
        "default-home" to "rent,mortgage,electricity,heating,internet,broadband,fibre,wifi,furniture,plumber,electrician,ikea,landlord,gas bill,electric bill,electricity bill,energy bill,water bill,council tax",
        "default-transport" to "taxi,cab,uber,lyft,bus,train,tram,metro,tube,subway,flight,plane,ferry,parking,parking meter,toll,garage,mechanic,scooter,car insurance,car park,car wash,car repair,parking fine,parking ticket",
        "default-health" to "pharmacy,chemist,chemists,doctor,dentist,medicine,medication,prescription,optician,opticians,glasses,contact lenses,physio,physiotherapist,psychologist,therapist,hospital,clinic,gym",
        "default-leisure" to "cinema,theatre,theater,concert,museum,netflix,spotify,hbo,disney,videogame,video game,game,steam,nightclub,drinks,party,book,festival,match,bowling,movie,gig",
        "default-other" to "dog food,cat food,pet food",
    ).mapValues { (_, words) -> words.split(',').toSet() }

    /** Billetes británicos: «a tenner on beers» son 10. */
    private val TENNER = Regex("""(?<=\ba )tenner\b""")
    private val FIVER = Regex("""(?<=\ba)\sfiver\b""")
    private val CURRENCY_BEFORE = Regex("""([€$£])(\s*)(\d+(?:[.,]\d+)*)""")

    /**
     * Pasa la moneda detrás del número y unifica los apóstrofos.
     *
     * Entrada: «that’s €12.50». Salida: «that's 12.50€», con la misma longitud. Luma solo lleva euros: «$» y «£»
     * se leen como la moneda de la app, igual que «quid» o «bucks», y el usuario ve el importe en la tarjeta.
     */
    override fun tidy(text: String): String =
        CURRENCY_BEFORE.replace(text.replace('’', '\'').replace('‘', '\''), "$3$2$1").replace('$', '€').replace('£', '€')
            .replace(TENNER, "10 eur").replace(FIVER, " 5 eur")

    /** Palabras cuyo singular ya acaba en «ie»: «movies» → «movie», pero «groceries» → «grocer». */
    private val IE_NOUNS = setOf("movies", "cookies", "smoothies", "brownies", "hoodies", "selfies", "pies", "ties", "calories", "veggies", "zombies")

    /**
     * Forma singular aproximada, que es también un prefijo del singular: «taxis» → «taxi», «lunches» → «lunch».
     *
     * «Grocery» y «groceries» se quedan en «grocer»: comparten raíz sin que ninguna contenga a la otra.
     */
    override fun singular(word: String): String = when {
        word.length < 4 -> word
        word in IE_NOUNS -> word.dropLast(1)
        word.endsWith("ies") -> word.dropLast(3)
        word.length > 4 && word.endsWith("y") && word[word.length - 2] !in "aeiou" -> word.dropLast(1)
        word == "buses" || Regex("(?:ch|sh|ss|x|zz|to)es").containsMatchIn(word.takeLast(4)) && word.endsWith("es") -> word.dropLast(2)
        word.endsWith("ss") || word.endsWith("us") || word.endsWith("is") && word != "taxis" || !word.endsWith("s") -> word
        else -> word.dropLast(1)
    }
}

/** Quién paga a quién y qué palabras no nombran nada. */
internal object EnglishMessages : MessageWords {
    /** Lo que va entre el verbo y un importe: «got about 20 euros back». */
    private val SUM = """(?:(?:about|around|like) )?$ANY_AMOUNT"""

    /**
     * Quién paga a quién. El orden importa: «I got paid» es un ingreso aunque «paid» sea un gasto, y «I gave» es un
     * gasto aunque «gave me» sea un ingreso. El grupo 2 son los ingresos.
     *
     * «Got 20 back» y «got 40 from my aunt» son ingresos; «got a coffee», no. Un sueldo que se paga a otro
     * («I paid my cleaner's wages») tampoco lo es, y «paid me back the 20 I lent him» no cuenta un préstamo nuevo.
     */
    private const val NOT_IN_PASSING = """(?<!\b(?:money|cash|what|that|which) )(?<!\bthe .{0,20}\d )(?<!\bthe .{0,20}(?:euros|€|quid|bucks) )"""
    override val flow = Regex(
        """(\bcharge[sd]? (?:me|us)\b|\bcost (?:me|us)\b|$NOT_IN_PASSING\b(?:i|we)(?:'ve| have)? (?:just |already |also |only |finally )?(?:gave|given|lent|sent|transferred|paid|repaid|loaned|tipped)\b)""" +
            """|(\b(?:paid|pays?|gave|gives?|given|sent|sends?|returned|refunded|reimbursed|transferred|repaid|tipped|lent|loaned|handed|wired|venmoed|zelled|paypalled) (?:it |them )?(?:me|us)\b|\b(?:i|we) get (?=$SUM)""" +
            """|\b(?:got|gets?|getting|was|were|been|am|i'm|being) (?:just |finally )?(?:paid|reimbursed|refunded|given)\b|\bsold\b""" +
            """|\b(?:i|we)(?:'ve| have)? (?:just )?(?:earn(?:ed)?|won|receiv(?:e|ed)|inherited)\b|\b(?:earned|won|received|inherited)\b|\b(?:made|make) (?=$SUM)""" +
            """|(?<!\bpa(?:y|id) .{0,25})\b(?:salary|paycheck|paycheque|wages?|payslip|bonus|refund|reimbursement|rebate|cashback)\b""" +
            """|\b(?:got|get|gets) (?=$SUM (?:back\b|from (?!the\b)))|\bgot back (?=(?:the |my )?(?:$SUM|money\b|deposit\b))|(?<!\b(?:i|we) )\brefunded\b|\b(?:client|customer|tenant)s? (?:just |finally )?(?:paid|pays)\b|\bpayment from\b|(?<!\bmy )\bincomes?\b(?! tax\b)|\bgot (?:my|the|our) (?:deposit|money|cash) back\b|\bfound (?=$SUM)""" +
            """|\b(?:returned|repaid|paid back|gave back|sent back)\b(?=.{0,30}\b(?:i|we) (?:gave|lent|loaned|paid)\b))""" +
            """|(\b(?:spent|spend|spends|spnt|paid|payed|pay|pays|bought|buy|costs?|purchased|ordered|donated|invested|splurged|blew|expenses?)\b|(?<!\b(?:i|we) )\b(?:gave|lent|sent|repaid|tipped|charged)\b|\bcame to\b)""",
    )

    /** Palabras que rodean lo que se compró pero no lo nombran. */
    override val emptyWords = (
        "the a an my your his her our their its this that these those some any of to at on in for from with by and or but so as if it he she they them him we us i me you " +
            "s t ve m re ll d is are was were be been being am do does did done don didn doesn wasn isn weren haven hasn couldn wouldn not no yes yeah yep nope just only already also too very really actually " +
            "have has had having got get gets getting gotten spend spent spends spending spnt pay paid pays paying payed payment payments buy bought buys buying cost costs costing purchase purchased purchases " +
            "expense expenses income incomes transaction transactions movement movements entry entries earn earned receive received give gave given gives lent lend sent send charge charged charges take took taken came come " +
            "comes went go going add added log logged record recorded note noted down register put set save saved make made making create delete deleted remove removed erase undo scrap clear grabbed grab won sold stop sorry meant mean nearly almost roughly approx approximately exactly ordered found lost fined finally refunded twice other withdrew withdrawn transferred returned cancel cancelled canceled rid change changed " +
            "edit correct fix update modify move moved adjust want wanted wants need needed would like please thanks thank hey hi hello ok okay well um uh er so then now later before after ago " +
            "today yesterday yday tonight day days week weeks month months monthly year years every each all everything both last latest next past amount price date time times category categories note " +
            "limit limits budget cap euro euros eur buck bucks quid dollar dollars pound pounds cent cents pence total altogether about around between among over under more less than up out off back again one ones thing things " +
            "something stuff money cash card there here what when how much many which who where why can could should will longer anymore instead wrong mistake subscription there's i'm worth new"
        ).split(' ').toSet() + SMALL.filterValues { it in 2..10 }.keys

    /** En inglés las órdenes no llevan pronombres pegados: aquí van los números de una fecha o una hora («27th», «2pm»). */
    override val order = Regex("""\d{1,2}(?:$ORDINAL|[ap]m)""")
    override val conjunctions = setOf("and", "plus")

    /** «Mom's birthday», «T-shirt», «fish & chips». */
    override val nameJoiners = "'-&"
}

/** Importes con cifras o letras: «€12.50», «twenty quid», «twelve fifty», «a hundred and fifty». */
internal object EnglishAmounts : AmountWords {
    override val currencyAfter = Regex("^$MONEY")
    override val currencyEnd = Regex("(?:$MONEY| cents?| pence)$")

    /** «At 9» es una hora si no hay moneda ni varias unidades («three tickets at 9»). */
    override val notAmounts = listOf(
        Regex("""\b\d{1,2}$ORDINAL\b"""),
        Regex("""\bday \d{1,2}\b"""),
        Regex("""\b\p{L}+-\d+\b|\b\d for \d\b(?!$MONEY)"""),
        Regex("""\b$DAY (?:of )?(?:$ANY_MONTH)\b(?:,? 20\d{2}\b)?"""),
        Regex("""\b(?:$ANY_MONTH) (?:the )?$DAY\b(?![.,]\d)(?!$MONEY)(?:,? 20\d{2}\b)?"""),
        Regex("""\b(?:$ANY_MONTH|year|in|of|since) (?:of )?20\d{2}\b(?!$MONEY)"""),
        Regex("""\b\d{1,3} (?:days?|weeks?|months?|years?|nights?|hours?|hrs?|minutes?|mins?|ways)\b"""),
        Regex("""\b\d{1,2}(?::\d{2})(?: ?[ap]\.?m\b)?|\b\d{1,2}(?:\.\d{2})? ?[ap]\.?m\b|\b\d{1,2} o'?clock\b"""),
        Regex("""(?<!s )\bat \d{1,2}\b(?![.,:]\d)(?!$MONEY)(?! (?:each|apiece|a|per)\b)"""),
        Regex("""\d+(?:[.,]\d+)?\s*%|(?:\d+|\p{L}+) per ?cent\b"""),
        Regex("""\b\d+(?:[.,]\d+)? ?(?:k|kg|kgs|kilos?|g|km|miles?|ml|l|lit(?:re|er)s?|gb|mb|tb|cm|mm|inch|inches|x)\b"""),
        Regex("""\b\d{1,4}/\d{1,4}(?:/\d{2,4})?\b"""),
        Regex("""\bbetween \d{1,2}\b(?! and\b)(?![.,]\d)(?!$MONEY)"""),
    )

    /** Palabras que pueden seguir a un importe sin moneda; cualquier otra lo convierte en cantidad («2 tickets»). */
    override val afterAmount = setOf(
        "on", "for", "at", "in", "to", "from", "of", "and", "or", "the", "a", "an", "my", "our", "with", "by", "each", "apiece", "per", "today", "yesterday", "yday", "last", "this",
        "every", "monthly", "tip", "total", "altogether", "back", "more", "less", "plus", "between", "among", "but", "so", "then", "i", "we", "it", "that", "which", "not", "was", "were", "is", "as",
        "off", "out", "instead", "because", "when", "if", "please", "just", "now", "tonight", "went", "came", "cash", "he", "she", "they", "rather", "since", "until", "split", "around",
    )

    /**
     * Precios dichos en voz alta, con cifras o letras: «twenty euros», «12 euros 50», «twelve fifty», «one euro
     * twenty», «3 euros and 20 cents». «12 euros and 15 on drinks» son dos importes.
     */
    override val spoken = Regex(
        """(?<![\p{L}\d.,:-])(?:(\d+(?:,\d{3})*)|($WHOLE))\b(?![.,:]\d)($MONEY)?""" +
            """(?:(?<=€|euro|euros|eur|buck|bucks|quid|dollar|dollars|pound|pounds) (\d{2}|$UP_TO_99)\b(?![.,]\d)(?!$MONEY)(?: cents?\b| pence\b)?""" +
            """| (?:and )?(\d{1,2}|$UP_TO_99) (?:cents?|pence)\b| ($UP_TO_99)\b(?:$MONEY)?)?""",
    )

    /** «50 cents», «50p». */
    override val onlyCents = Regex("""(?<![\p{L}\d.,€])(\d{1,2}|$UP_TO_99)(?: ?(?:cents?|pence)|p|c)\b""")

    /** «At four thirty» es una hora. */
    override val clockBefore = Regex("""\b(?:at|around|by|since|until|till) $""")
    override val dateAfter = Regex("""^ (?:of )?(?:$ANY_MONTH)\b|^ (?:days?|weeks?|months?|years?|nights?|hours?|minutes?|per ?cent|o'?clock|[ap]\.?m)\b""")

    /** «20 or 30», «between 10 and 15», «about 20 to 30», «20-30», «40-odd»: no se sabe cuánto fue. */
    override val either = Regex(
        """(?<![\d.,])$ANY_AMOUNT or $ANY_AMOUNT|\bbetween $ANY_AMOUNT and $ANY_AMOUNT|\b(?:about|around|roughly|maybe|like|some|spent|paid|cost|costs) $ANY_AMOUNT to $ANY_AMOUNT""" +
            """|(?<![\d.,-])\d+(?:[.,]\d+)? ?[-–] ?\d+(?:[.,]\d+)?\b(?:$MONEY)?|(?<![\d.,])$ANY_AMOUNT(?:[ -]odd\b| something\b| or so\b|ish\b)""",
    )

    /** «With 25% off», detrás del precio de «a 40 euro jumper» o que «was 40». */
    override val discount = Regex("""\b(\d{1,2}|$UP_TO_99)\s*(?:%|per ?cent) (?:off|discount)\b""")
    override val listPriceBefore = Regex("""\b(?:an?|the|was|were|originally|normally|usually) $""")

    /** «Three tickets at 9 euros» o «two coffees, 1.50 each»: cuántas y a cuánto cada una. */
    private val COUNT = """(?<![\d.,])\b(\d{1,2}|$UP_TO_99|couple(?: of)?) (?!(?:days?|weeks?|months?|years?|hours?|minutes?)\b)"""

    /** Palabra de lo que se cuenta; en «ten euros and two loaves at 0.90», las unidades son dos. */
    private val THING = """(?!(?:and|plus|then|for|euros?|eur|quid|bucks?|dollars?|pounds?|$UP_TO_99)\b)\p{L}+"""
    override val each = listOf(
        Regex("""(?<!\bday )$COUNT(?:$THING ){0,2}?(?=$THING)\p{L}{2,}s(?: $THING){0,3}? at $""") to Regex(""),
        Regex("""(?<!\bday )$COUNT(?:$THING ){0,2}?(?=$THING)\p{L}{2,}s?(?: (?:for (?:the |my |our |a )?)?$THING){0,3}?,?(?: for| at)? $""") to Regex("""^(?:$MONEY)? ?(?:each|apiece|per \p{L}+|a (?:piece|pop|ticket|person|night|head))\b"""),
    )

    /**
     * Valor de una cantidad escrita con letras.
     *
     * Entrada: p. ej. «one thousand two hundred and thirty-five». Salida: 1235, o `null` si no es un número positivo.
     */
    override fun valueOf(words: String): Int? {
        if (words.startsWith("couple")) return 2
        var total = 0
        var group = 0
        words.split(Regex("[\\s-]+")).filter { it != "and" }.forEach { word ->
            when (word) {
                "a", "an" -> group += 1
                "hundred" -> group = group.coerceAtLeast(1) * 100
                "thousand", "grand" -> {
                    total += group.coerceAtLeast(1) * 1000
                    group = 0
                }
                else -> group += SMALL[word] ?: TENS[word] ?: return null
            }
        }
        return (total + group).takeIf { it > 0 }
    }
}

/** Días concretos: «yesterday», «on Saturday», «three days ago», «December 3rd», «the 5th». */
internal object EnglishDates : DateWords {
    private val NUMBER = "(\\d{1,2}|an?|couple of|a couple of|${SMALL.keys.joinToString("|")})"
    private val ORDINAL_WORDS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")

    /** Expresiones de un día concreto, de la más específica a la más general, y cómo se calculan. */
    override val expressions: List<Pair<Regex, (MatchResult, LocalDate) -> LocalDate?>> = listOf(
        Regex("""\b(?:the )?day before yesterday\b""") to { _, today -> today.minusDays(2) },
        Regex("""\b(?:yesterday|yday|yesterdy|yesteday|yestarday|last (?:night|nite))\b""") to { _, today -> today.minusDays(1) },
        Regex("""\b(?:today|tonight|tonite|this (?:morning|afternoon|evening)|just now)\b""") to { _, today -> today },
        Regex("""\b$NUMBER (days?|weeks?|months?|years?) ago\b""") to { match, today ->
            number(match.groupValues[1])?.let { today.minus(it, unitOf(match.groupValues[2])) }
        },
        // «The 28th of last month».
        Regex("""\b(?:the )?(\d{1,2})$ORDINAL (?:of )?last month\b""") to { match, today ->
            match.groupValues[1].toInt().takeIf { it in 1..today.minusMonths(1).lengthOfMonth() }?.let { today.minusMonths(1).withDayOfMonth(it) }
        },
        Regex("""\b(?:the )?($DAY)$ORDINAL? (?:of )?($ANY_MONTH)\b(?:,? (20\d{2})\b)?""") to { match, today ->
            match.groupValues.let { (_, day, month, year) -> dated(day, month, year, today) }
        },
        Regex("""\b($ANY_MONTH) (?:the )?($DAY)$ORDINAL?\b(?![.,]\d)(?!$MONEY)(?:,? (20\d{2})\b)?""") to { match, today ->
            match.groupValues.let { (_, month, day, year) -> dated(day, month, year, today) }
        },
        Regex("""\b(?:the )?(\d{1,2})$ORDINAL\b(?! of (?:each|every)| (?:each|every) month)""") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("""(?<=\bon )the (${ORDINAL_WORDS.joinToString("|")})\b(?! of (?:each|every)| (?:day|week|time|try|floor|one)\b)""") to { match, today ->
            dayNumber(match.groupValues[1])?.let { dayBefore(it, today) }
        },
        Regex("""\bday (\d{1,2})\b(?! of (?:each|every))""") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("""(?<!\bnext )(?<!\bblack )(?<!\bcyber )(?<!\bevery )(?<!\beach )\b(?:last |this )?(${WEEKDAY_NAMES.joinToString("|")})\b""") to { match, today -> weekday(match.groupValues[1], today) },
        // Las abreviaturas solo con «on» o «last»: «sat» y «sun» son también otras palabras.
        Regex("""(?:(?<=\bon )|\blast )(mon|tues?|wed|thu(?:rs?)?|fri|sat|sun)\b""") to { match, today ->
            WEEKDAY_NAMES.firstOrNull { it.startsWith(match.groupValues[1].take(3)) }?.let { weekday(it, today) }
        },
    )

    /**
     * Palabras de un periodo que no es un solo día («last week», «in November»).
     *
     * April, May, June y las abreviaturas son también nombres o verbos: solo cuentan tras una preposición.
     */
    override val widerPeriod = Regex(
        """\b(?:weeks?|months?|weekend|years?|fortnight|days ago|the other day|january|february|july|august|september|october|november|december)\b""" +
            """|\b(?:in|last|since|during|from|until) (?:$ANY_MONTH)\b""",
    )

    /** Día suelto por el que se pregunta: cualquiera de [expressions]. */
    override fun singleDay(clean: String, today: LocalDate): LocalDate? =
        expressions.firstNotNullOfOrNull { (pattern, resolve) -> pattern.find(clean)?.let { resolve(it, today) } }

    /** «5», «fifth» o «last day»; un mes corto lo ajusta la regla mensual. */
    override fun dayNumber(text: String): Int? =
        text.toIntOrNull() ?: if (text == "last day") 31 else ORDINAL_WORDS.indexOf(text).takeIf { it >= 0 }?.plus(1)

    /** Fecha con mes: la del año dicho o, sin año, la más reciente ya pasada; `null` si no existe. */
    private fun dated(day: String, month: String, year: String, today: LocalDate): LocalDate? {
        val number = SHORT_MONTHS[month] ?: (MONTH_NAMES.indexOf(month) + 1)
        if (year.isEmpty()) return pastDay(day.toInt(), today) { it.withMonth(number) }
        return runCatching { LocalDate.of(year.toInt(), number, day.toInt()) }.getOrNull()
    }

    /** El día de la semana más reciente ya pasado. */
    private fun weekday(name: String, today: LocalDate): LocalDate =
        today.with(TemporalAdjusters.previous(DayOfWeek.of(WEEKDAY_NAMES.indexOf(name) + 1)))

    /** Unidad de «days ago», en singular o plural. */
    private fun unitOf(text: String): ChronoUnit = EnglishPeriods.units.getValue(text.removeSuffix("s") + "s")

    /** Número pequeño en cifras o letras. */
    private fun number(text: String): Long? =
        text.toLongOrNull() ?: if (text == "a" || text == "an") 1L else EnglishAmounts.valueOf(text.removePrefix("a "))?.toLong()
}

/** Periodos: «last month», «from January to March», «the last 30 days». */
internal object EnglishPeriods : PeriodWords {
    override val months = MONTH_NAMES
    override val otherMonths = SHORT_MONTHS
    override val weekdays = WEEKDAY_NAMES
    override val numbers = SMALL + mapOf("couple of" to 2, "thirty" to 30)
    private val MONTH = "($ANY_MONTH)"
    private const val YEAR = """(?:,? (?:of )?(20\d{2}))?"""

    override val dayRange = Regex("""\b($DAY)$ORDINAL?(?: ?[-–] ?| to | until | till | through )(?:the )?($DAY)$ORDINAL? (?:of )?$MONTH\b$YEAR""")
    override val dayOfMonth = Regex("""\b($DAY)$ORDINAL? (?:of )?$MONTH\b$YEAR""")
    override val monthRange = Regex("""\b$MONTH (?:to|until|till|through) $MONTH\b$YEAR""")
    override val sinceMonth = Regex("""\bsince (?:last |the (?:start|beginning) of )?$MONTH\b$YEAR""")
    override val singleMonth = Regex("""\b$MONTH\b$YEAR""")
    override val lastUnits = Regex("""\b(?:last|past) (\d{1,3}|${numbers.keys.joinToString("|")}) (days|weeks|months|years)\b""")
    override val units = mapOf("days" to ChronoUnit.DAYS, "weeks" to ChronoUnit.WEEKS, "months" to ChronoUnit.MONTHS, "years" to ChronoUnit.YEARS)
    override val lastWeek = Regex("""\b(?:last|previous|past) week\b""")
    override val lastMonth = Regex("""\b(?:last|previous|past) month\b""")
    override val lastYear = Regex("""\b(?:last|previous|past) year\b""")
    override val weekend = Regex("""\bweekend\b""")
    override val past = "last"
    override val thisWeek = Regex("""\bthis week\b""")
    override val thisMonth = Regex("""\b(?:this|the) month\b|\bmonth to date\b""")
    override val thisYear = Regex("""\b(?:this|the) year\b|\byear to date\b""")
    override val everything = Regex("""\b(?:ever|always|in total|overall|all[- ]time|altogether|since (?:the (?:start|beginning)|i (?:started|began)))\b""")

    /** Palabras que forman parte de un periodo y no de lo que se busca («and last month?»). */
    override val periodWords = (MONTH_NAMES + SHORT_MONTHS.keys + WEEKDAY_NAMES + SMALL.keys + listOf(
        "today", "yesterday", "tonight", "day", "days", "week", "weeks", "month", "months", "year", "years", "weekend", "last", "past", "previous", "this",
        "since", "until", "till", "between", "during", "ago", "ever", "always", "total", "overall", "start", "beginning", "before", "far",
    )).toSet()

    private val BETWEEN_MONTHS = Regex("""\bbetween $MONTH and $MONTH\b""")
    private val BETWEEN_DAYS = Regex("""\bbetween (?:the )?($DAY$ORDINAL?) and (?:the )?($DAY$ORDINAL? )""")
    private val MONTH_THEN_DAYS = Regex("""\b$MONTH (?:the )?($DAY$ORDINAL?)( ?[-–] ?| to | until | through | and )(?:the )?($DAY$ORDINAL?)\b(?!\d)""")
    private val MONTH_THEN_DAY = Regex("""\b$MONTH (?:the )?($DAY$ORDINAL?)\b""")

    /** «May» sin nada que hable de fechas es un verbo («I may…»). */
    private val MAY_VERB = Regex("""(?<!\b(?:in|of|since|last|this|during|from|to|and|until|for) )(?<!\d )(?<!\d$ORDINAL )\bmay\b(?! \d)""")

    /**
     * Escribe el día delante del mes y los rangos con «to», que es lo que leen las expresiones.
     *
     * Entrada: «between November 3rd and 10th». Salida: «3rd to 10th november».
     * Pasos: 1) quita «may» cuando es un verbo; 2) rangos de meses y de días; 3) «November 3rd» → «3rd november».
     */
    override fun arrange(clean: String): String = clean
        .replace(MAY_VERB, "might")
        .replace(BETWEEN_MONTHS, "$1 to $2").replace(BETWEEN_DAYS, "$1 to $2")
        .replace(MONTH_THEN_DAYS, "$2 to $4 $1")
        .replace(MONTH_THEN_DAY, "$2 $1")
}

/** Preguntas: «How much have I spent?», «Where is my money going?». */
internal object EnglishQuestions : QuestionWords {
    /** «And in October?», «what about transport?»: continúa la pregunta anterior. */
    override val followUp = Regex("""^\s*(?:and (?:what|how) about|what about|how about|and) (.+)$""")

    /**
     * Qué dato pide la frase, de lo más concreto a lo más general; gana el primero que encaja.
     *
     * «How much did I get paid?» pregunta por ingresos aunque lleve «paid», así que van antes que los gastos.
     */
    override val metrics = listOf(
        QuestionMetric.LIMIT to Regex("""\b(?:limits?|budgets?)\b|\b(?:can|could) (?:i |we )?(?:still )?spend\b|\ballowed to spend\b"""),
        QuestionMetric.BALANCE_NOW to Regex("""\bhow much (?:money |cash )?(?:do (?:i|we) (?:currently |actually |still |really )?have|have (?:i|we) got|is there)\b(?! left| to )|\b(?:my|current) balance\b"""),
        QuestionMetric.LARGEST to Regex("""\b(?:biggest|largest|highest|most expensive|priciest|costliest)\b"""),
        QuestionMetric.BY_CATEGORY to Regex("""\bspen(?:d|t|ding) (?:the )?most\b|\bspen(?:d|t|ding) (?:most of )?(?:all )?my money on\b|\bwhere\b.{0,30}\bmoney\b|\bby category\b|\bbreakdown\b|\bon what\b"""),
        QuestionMetric.LATEST to Regex("""\bwhen (?:did|was|were|have)\b|\blast time\b|\b(?:last|latest|most recent) (?:expense|payment|income|transaction|purchase)s?\b"""),
        QuestionMetric.LEFT_OVER to Regex("""\b(?:left|leftover|remain\w*|sav(?:e|ed|ings?))\b"""),
        QuestionMetric.RECEIVED to Regex("""\b(?:get|got|getting|was|were|been) paid\b|\bpaid (?:me|us)\b|\b(?:earn\w*|receiv\w+|income|salary|wages?|come in|came in|coming in)\b|\b(?:did|have) (?:i|we) (?:make|made)\b"""),
        QuestionMetric.SPENT to Regex("""\b(?:spen[dt]\w*|paid|pay|cost|expenses?|charged|buy|bought)\b|\bhow much (?:was|were)\b"""),
    )

    /** Preguntas inequívocas: empiezan por una palabra interrogativa. «When I went to Lidl» no lo es. */
    override val interrogative = Regex(
        """^\s*(?:(?:and|so|ok|okay|hey|hi|please)[, ]+)*(?:how (?:much|many|am|are)|what(?:'s| is| are| was| were| did| do| have| has| limits?| budgets?)|which|when (?:did|was|were|is|have)""" +
            """|where (?:is|are|did|does|do|has|have)|where's|tell me|show me|(?:can|could) you (?:tell|show) me)\b""",
    )

    /** Un favor («can you remove the limit?») o un dato nuevo no es una pregunta aunque lleve interrogación. */
    override val request = Regex("""\d|\b(?:set|remove|delete|cancel|create|add|log|record|change|fix|correct|raise|lower|put|make|increase|reduce|move|get rid)\b""")

    /**
     * Palabras corrientes que significan lo mismo que una categoría de serie, por su identificador.
     *
     * Solo equivalencias completas: «taxi» no está porque no es todo Transporte.
     */
    override val sameAsCategory = mapOf(
        "petrol" to "default-fuel", "gasoline" to "default-fuel", "diesel" to "default-fuel",
        "groceries" to "default-food", "grocery" to "default-food", "supermarket" to "default-food", "supermarkets" to "default-food",
        "restaurants" to "default-eating-out", "home" to "default-home", "house" to "default-home", "tech" to "default-tech",
        "entertainment" to "default-leisure", "healthcare" to "default-health",
        // Los nombres de serie, por si las categorías se crearon con Luma en otro idioma.
        "food" to "default-food", "technology" to "default-tech", "fuel" to "default-fuel", "housing" to "default-home", "transport" to "default-transport",
        "health" to "default-health", "leisure" to "default-leisure",
    )

    /** Palabras de las que se habla al preguntar por el dinero propio. */
    override val moneyTalk = Regex(
        """\b(?:spen[dt]\w*|expens\w+|income|money|cash|balance|categor\w+|transactions?|pay|paid|payments?|buy|bought|purchas\w+|earn\w*|receiv\w+|salary|wages?|sav(?:e|ed|ings?)|accounts?|euros?|bills?|costs?|total|summary|overview)\b""",
    )

    /** Lo que va detrás de «at» u «on»: «at Tesco», «on the bus». */
    override val place = Regex("""\b(?:at|on|in|from) (?:the |my |a |an |some )?(\p{L}{3,})""")
    override val notAPlace = setOf("what", "average", "total", "each", "every", "which", "category", "categories", "general", "luma", "things", "stuff", "all", "bank", "account", "both")
    /** «The other day» o «dog food» no nombran las categorías Other y Food. */
    override val notACategory = Regex("""\b(?:the|each|any|every|some|an|no) other\b|\bother (?:day|one|half|things?|stuff)\b|\b(?:fast|junk|dog|cat|pet|baby) food\b|\bhealth (?:food|insurance)\b""")
    override val connectors = setOf("in", "on", "at", "the", "of", "to", "a", "an", "for", "with", "and", "that", "by", "from", "about", "what", "how", "my", "during")

    /** «How much do I have left for food?». */
    override val leftInCategory = Regex("""\b(?:left|remaining|remains?)\b""")
    override val left = leftInCategory
}

/** Qué pide el mensaje: apuntar, corregir, borrar, límites, saldo o categorías. */
internal object EnglishRequests : RequestWords {
    private const val NUM = """(\d+(?:[.,]\d+)*)"""
    private const val CUR = """(?:$MONEY)?"""
    private const val WAS = "(?:was|were|is|are|cost|costs)"
    private const val NOT_BEEN = """(?:(?:wasn|weren|isn|aren)'?t|(?:was|were|is|are) not)"""

    /** «I've cancelled Netflix» cuenta algo que ya pasó; «cancel Netflix» lo pide. */
    private const val DELETE_ORDER = """$ORDER_AT(?:(?:delete|remove|erase|scrap|clear|cancel|undo|get rid of)\b|stop (?!(?:it|that|this|spending|at|in|by|for|on)\b)\p{L})"""
    override val deleteVerb = Regex(
        """$DELETE_ORDER|\b(?:i|we)(?: am|'m| are|'re)? no longer (?:pay|paying|want|need|have|use)\b|\b(?:(?:i|we) (?:don'?t|do not) (?:pay|want|need|have|use)|(?:don'?t|do not|stop) pay(?:ing)?)\b.{0,40}\b(?:any ?more|any longer)\b""",
    )

    /** «I no longer want to spend more than 100» pone un límite: solo una orden lo quita. */
    override val removeLimit = Regex("""$DELETE_ORDER|\b(?:no longer|don'?t|do not) want (?:the |a |an |any |my )(?:\p{L}+ ){0,3}(?:limit|budget|cap)\b|\b(?:no|without an?) (?:\p{L}+ )?(?:limit|budget|cap)\b|\bdrop (?:the|my) (?:\p{L}+ ){0,2}(?:limit|budget|cap)\b(?!.*\d)""")

    /** «35 a month», pero no «a month ago». */
    override val monthly = Regex("""\b(?:a|per|each|every) month\b(?! (?:ago|later|before|or|of)\b)|\bmonthly\b|\bevery $DAY$ORDINAL\b(?! (?:day|week|month)s?\b)|/ ?month\b|\bpcm\b|\bof (?:each|every) month\b""")
    override val subscription = Regex("""\b(?:subscriptions?|membership|direct debit|standing order)\b""")

    /** «A budget hotel» no es un presupuesto. */
    override val limit = Regex(
        """\blimits?\b|\bbudgets?\b(?! (?:hotel|airline|flight|shop|store|meal|brand)s?\b)|\bspending cap\b|\bcap (?:on|for|of|my|the)\b|${ORDER_AT}cap [\p{L} ]+ at \d|\bspend\b.{0,25}\b(?:more than|less than|over|under|no more|at most|max(?:imum)?|up to)\b""" +
            """|\b(?:at most|max(?:imum)?|no more than|more than|less than|up to)\b.{0,25}\bspend\b|\b(?:set|put)\b.{0,20}\bmax(?:imum)?\b|^(?:no|not) (?:more|over) than \d|^(?:at most|up to|under) \d|\bmax(?:imum)?(?: of)? $ANY_AMOUNT|(?<=\d |\d|euros |€ )max(?:imum)?\b""",
    )
    override val alreadySpent = Regex("""\b(?:spent|paid|bought|purchased)\b""")

    /** «New Balance trainers» y «I paid off the balance» no hablan del dinero que hay. */
    override val balance = Regex(
        """^(?!.*\b(?:paid|spent|bought|cost)\b).*(?:(?<!\bnew )\bbalance\b|\b(?:actually|really) (?:have|got)\b""" +
            """|\b(?:i|we)(?: only| actually| still)?(?: have|'ve)(?: got| only)*(?: about| around)? $ANY_AMOUNT\s*(?:$|[.,;!]|\b(?:now|right now|in cash|in total|at the moment|today|altogether)\b)|(?:\b(?:have|has|there's|there is|there are|got)|'ve) (?:actually |really |only |about )*(?:got )?$ANY_AMOUNT.{0,12}\b(?:in (?:the|my) (?:\p{L}+ )?(?:bank|account|wallet|purse)|left(?! to\b))\b|\bin the red\b|\boverdrawn\b)""",
    )
    override val haveMoney = Regex("""\b(?:have|there's|there is|left)\b""")
    override val negativeBalance = Regex("""\bin the red\b|\boverdrawn\b|\bnegative\b|\bminus\b|\bbelow zero\b""")
    override val categoryWord = Regex("""\bcategor(?:y|ies)\b""")
    override val newCategory = Regex("""\b(?:create|add|new|make|want|need|set up|open|start|give me)\b""")

    /** Correcciones. El verbo ha de ir donde va una orden: «I paid 40 to fix the bike» no corrige nada. */
    override val edit = Regex(
        """$ORDER_AT(?:change|edit|correct|fix|update|modify|amend|rename|move|switch)\b|$ORDER_AT(?:put|make|mark) (?!\d)(?:[\p{L}'-]+ ){1,6}(?:in|into|under|to|as|an?) \p{L}""" +
            """|${ORDER_AT}make (?:the|my|that|yesterday's) (?:[\p{L}'-]+ ){1,3}\d|^not \d|\b$NOT_BEEN (?:on |an? )?(?:\d|yesterday|today|expense|income|${WEEKDAY_NAMES.joinToString("|")})|[,;] ?(?:and )?not (?:\d|an?\b|on\b)|\d$CUR not \d|\b(?:instead of|rather than) \d""" +
            """|\bshould(?:'ve| have)? (?:be|been|say)\b|\bsupposed to be\b|\b(?:was|were) actually\b|\bactually (?:was|were|cost)\b|\b$WAS an? (?:expense|income)\b""",
    )
    override val wasWord = Regex("""\b$WAS\b""")

    /** «The taxi was yesterday» corrige la fecha, pero «dinner was yesterday, 30 euros» es un gasto nuevo. */
    override val editDate = Regex("""\b(?:was|were|is) (?:actually |really )?(?:on |yesterday\b|today\b|last night\b|the day before\b)""")
    override val plural = Regex("""\b(?:all|both|every|everything|each)\b|\b(?:the|my|today's|yesterday's) (?:\p{L}+ )?(?:expenses|transactions|incomes|entries|payments|purchases)\b""")
    override val noteWord = Regex("""\b(?:note|description|name|called|label)\b""")
    override val lastOne = Regex("""\b(?:last|latest|most recent)\b""")
    override val expenseWord = Regex("""\bexpenses?\b|\bspending\b""")
    override val incomeWord = Regex("""\bincomes?\b|\bearnings\b""")

    /** El nombre va detrás («a category for bread») o delante («a Pets category»). */
    private const val NAME = """([\p{L}\p{N}][\p{L}\p{N} '&-]*?)"""
    override val categoryNames = listOf(
        Regex("""\bcategor(?:y|ies) (?:called|named|for|about) (?:(?:the|my|our|all) )?$NAME(?=\s*(?:$|[^\p{L}\p{N} '&-]|\b(?:with|please|and)\b))"""),
        Regex("""\b(?:(?:an?|the|my|our|new|another) )+(?!categor)$NAME categor(?:y|ies)\b"""),
        Regex("""\bcategor(?:y|ies):? (?!with\b|please\b|any ?more\b)$NAME(?=\s*(?:$|[^\p{L}\p{N} '&-]|\b(?:with|please|and)\b))"""),
    )

    /** Correcciones de importe: primero cuál era y después cuál es, o al revés. */
    override val oldThenNew = listOf(
        Regex("""\b$NOT_BEEN (?:for )?$NUM$CUR\D{1,25}?$NUM"""), Regex("""\bfrom $NUM$CUR to $NUM"""),
        Regex("""\bnot $NUM$CUR,? (?:(?:but|it was|it's) )?$NUM"""), Regex("""\bchange (?:the |that )?$NUM$CUR (?:\p{L}+ ){0,3}to $NUM"""),
    )
    override val newThenOld = Regex("""$NUM$CUR,?\s*(?:and |but )?(?:not|instead of|rather than) (?:was |for )?$NUM""")
    override val newAmount = Regex("""\b(?:to|be|been|it|$WAS|make (?:the|my|that|yesterday's) [\p{L}' -]{2,30}) $NUM""")
    override val beforeNewDate = Regex("""\b(?:was|were|is|to|be|been) (?:actually |really )?(?:on |from |for )?$""")
    override val newType = Regex("""\b(?:$WAS|as|to|be|it) (?:actually )?(?:an? )?(expense|income)\b""")
    override val beforeTarget = Regex("""^.*\b(?:to|in|into|under|as|is|be)\b""")

    /** «Raise the limit by 50» suma o resta; «raise the limit to 50» lo fija. */
    override val limitChange = Regex("""\b(?:(raise|increase|up|bump|add)|lower|reduce|cut|decrease|drop)\b(?:.{0,40}?\bby)? $""")
    override val monthDay = Regex("""\bday (\d{1,2})\b|\b(\d{1,2})$ORDINAL\b|\b(?:on|each|every) (?:the )?(first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|last day)\b""")
    override val itemAfter = Regex("""^(?:$MONEY)?\s*(?:on|for|at|in|of|to|from)\b""")

    private const val LUMA_VERBS = """(?:add|log|record|note|register|put|write|enter|track|set|create|make|delete|remove|change|fix|correct|edit|update|adjust|limit)"""

    /** Pide algo a Luma con rodeos: «can you add…», «I need to create…», «I'd like you to log…». */
    override val asksLuma = Regex("""\b(?:can|could|would|will) you (?:please |just )?$LUMA_VERBS\b|\b(?:i|we)(?:'d| would) like (?:you )?to $LUMA_VERBS\b|\b(?:i|we) (?:want|need|have) (?:you )?to $LUMA_VERBS\b|\blet's $LUMA_VERBS\b""")

    /** Orden de apuntar algo; sin importe hay que preguntarlo. */
    override val record = Regex("""$ORDER_AT(?:add|log|record|note|register|jot|track|enter)\b|$ORDER_AT(?:put|write) (?:down\b|(?=\d))""")

    private const val VERBS_PAST = "spent|bought|paid|earned|made|won|ordered"
    private const val VERBS_THIRD = "spends|buys|pays|earns|makes|gets|charges|owes|saves"

    /** Quien empieza la frase sin ser otra persona: «already paid 20», «lunch cost 9». */
    private const val NOT_A_NAME = """(?!(?:i|we|just|already|finally|today|yesterday|yday|tonight|also|then|have|only|so|and|but|recently|ok|okay|yes|no|once|never|been|\p{L}+ly)\b)"""

    /**
     * Gastos que no han ocurrido o que no son del usuario: «I almost bought…», «I didn't buy…», «I'm going to buy…»,
     * «the laptop I want…», «my sister spent…», «my neighbour pays…». «My flatmate paid me» sí es del usuario.
     */
    override val notMineOrNotYet = Regex(
        """\bi wish\b|\bif only\b|\b(?:thinking (?:about|of)|considering|planning (?:to|on)|plans? to|hop(?:e|ing) to|tempted to|intend to|about to|gonna|wanna|going to (?!the\b|a\b|an\b|my\b))""" +
            """|\b(?:'d|would) (?:like|love)\b|\bi want\b(?! (?:you )?to )|\bwant to (?:buy|get|spend|pay|order|purchase|go|save)\b""" +
            """|\b(?:almost|nearly) (?:$VERBS_PAST|got|had|took|picked)\b|\b(?:didn'?t|did not|haven'?t|have not|never|couldn'?t|wouldn'?t|won'?t) (?:end up )?(?:buy|bought|buying|spend|spent|purchased?|order|ordered)\b""" +
            """|\b(?:didn'?t|did not|haven'?t|have not|never) (?:pay|paid)\b(?! (?:by|with|in|cash)\b)|\b(?:didn'?t|did not|never) (?:get|take|got|took) (?:it|them|one|any)\b""" +
            """|\b(?:would|could|might) have\b|\b(?:doesn'?t|does not|don'?t|do not) count\b""" +
            """|\b(?:my|his|her|their) (?!(?:order|card|bank|bill|lunch|dinner|share|half)\b)\p{L}+(?:'s)? (?:has |have |had |just )?(?:$VERBS_PAST|$VERBS_THIRD)\b(?! (?:me|us)\b)""" +
            """|\b(?:he|she|they)(?:'s|'ve| has| have| had)? (?:just )?(?:$VERBS_PAST|$VERBS_THIRD|pay|spend|earn|make)\b(?! (?:me|us)\b)|^$NOT_A_NAME\p{L}+ (?:spent|bought|earns|spends|buys|paid for)\b(?! (?:me|us)\b)""",
    )

    /**
     * Frases con una cifra cuyo verbo no cuenta un movimiento del usuario. Va por tipos de verbo, no por temas:
     * 1) lo que otros dicen, piden u ofrecen; 2) lo que otros tienen, ganan o deben; 3) precios que suben, bajan o
     * están a una cifra; 4) lo que habría que hacer o se quiere hacer; 5) lo que solo se ha visto o se necesita;
     * 6) condiciones a mitad de frase.
     */
    override val tellsNoMovement = Regex(
        """\b(?:offered|quoted|told|promised|asked|recommended) (?:me|us)\b|\b(?:i|we) (?:was|were|got|have been|'ve been) (?:offered|quoted|told|asked|promised)\b|\b(?:asks?|asked|asking) (?:me )?(?:for\b|\d)|\b(?:he|she|they|it|sign|website) (?:says?|said)\b|\bwants? \d|\boffers?\b""" +
            """|\bow(?:es?|ed|ing)\b|\b(?:my|his|her|their|an?) \p{L}+ (?:has|have|got|had) (?:about |around )?\d""" +
            """|\b(?:gone|went|going|goes|go) (?:up|down)\b|\b(?:risen|rose|fallen|cheaper|pricier|raised|increased|lowered|put up)\b|\b(?:price|prices|cost) of\b|\b(?:is|are|'s) (?:(?:now |already |currently |still )?(?:at|around|about|up to|down to)|now) \d""" +
            """|\b(?:would|should|could|might|ought to)\b(?! you\b)|\bmay (?:cost|need|have|be|buy|get)\b|\b(?:want|wants|need|needs|wish|expect|trying|aim|have|has|got) to (?!pay\b)\p{L}+""" +
            """|\b(?:i|we)(?:'ve| have)? (?:saw|seen|found|spotted|noticed)\b(?! $ANY_AMOUNT)(?! (?:an? |the |my )?(?:film|movie|show|play|concert|gig|musical|match|game|band|doctor|dentist|gp|physio)\b)|\bneeds?\b(?! to\b)""" +
            """|\b(?:if|unless) (?:you|we|they|he|she|it)\b|\bgives? you\b|\bremind me\b|^(?:book|reserve|schedule|call) (?:an?|the|me|my)\b|\bused to\b|\b(?:i|we)(?:'ve| have)? saved \d|(?<!\b(?:i|we) )\b(?:bought|treated) (?:me|us)\b|\b(?:went|gone|going|goes) from \d""" +
            """|\b(?:i|we)(?: have|'ve)(?: got)? (?:\d+|${SMALL.keys.joinToString("|")}) (?!(?:euros|bucks|dollars|pounds|cents)\b)\p{L}+s\b""",
    )

    /** Gasto que está por venir. */
    override val notYet = Regex(
        """\bwill\b(?! (?:paid|gave|sent)\b)|'ll\b|\bnext (?:week|month|year|weekend|time|${WEEKDAY_NAMES.joinToString("|")})\b|\btomorrow\b|\b(?:have|has|need|got) to pay\b|\bdue (?:on|in|tomorrow|next|soon)\b""" +
            """|\bin (?:an?|\d+|two|three|four|five|six) (?:days?|weeks?|months?)\b|\bupcoming\b""",
    )
    override val condition = Regex("""^if\s+\p{L}""", RegexOption.IGNORE_CASE)

    /** «If I remember right» no es una condición: el gasto ya ha pasado. */
    override val aside = Regex("""^if (?:i (?:remember|recall|am not (?:mistaken|wrong))|i'?m not (?:mistaken|wrong)|memory serves|my memory)\b""")

    /** El usuario dice que pagó, compró o cobró algo, aunque la frase cuente también otra cosa. */
    override val myMovement = Regex(
        """\b(?:i|we)(?:'ve| have)? (?:just |already |also |finally |then |only |did )?(?:paid|spent|bought|buy|purchased|sold|earned|received|gave|lent)\b|\bgot paid\b|(?:^|[,;] ?|\band )(?:just |already |finally |then )*(?:paid|bought|spent|sold|gave|received)\b""" +
            """|\b(?:paid|gave|charged|sent|cost) (?:me|us)\b""",
    )

    /** Pregunta de cuentas o de otra cosa: nunca es un movimiento nuevo. */
    override val openQuestion = Regex("""^\s*(?:how|what|what's|which|when|who|who's|whose|where|why|is|are|was|were|do|does|did|should|can i|could i|would|will|am|have i)\b.*\?""")

    /** «Split it with Ana, 40 in total»: al usuario le toca la mitad. */
    override val half = Regex("""\bsplit (?:it|this|that|the (?:bill|cost)|\p{L}+) (?:with|in half|in two|evenly|equally|fifty)\b|\b(?:went|going|go) halves\b|\bhalf each\b|\bfifty[- ]fifty\b|50/50""")
    override val shares = SMALL.filterValues { it in 2..10 }

    /** «60 between three of us» o «split four ways»: cuántos pagan. «Between two shops» no reparte nada. */
    override val shared = Regex(
        """\b(?:(?:between|among|amongst) (?:the |all )?|split (?:(?:it|this|that|the (?:bill|cost)|$ANY_AMOUNT) )?(?=\p{L}+ ways|\d+ ways))(\d{1,2}|${shares.keys.joinToString("|")})(?: of us| people| friends| mates| ways)?""" +
            """(?=\s*(?:$|[,.;!]|(?:and|at|in|on|for|today|yesterday|last)\b))""",
    )
    override val inTotal = Regex("""\btotal\b|\baltogether\b|\bin all\b""")

    /**
     * Dinero que puede entrar aunque el verbo no lo aclare: «tips 12», «transfer from Ana 20» o «got 30 for the
     * lessons». Entonces decide el modelo.
     */
    override val maybeIncome = Regex(
        """\b(?:transfer|tips?|grant|scholarship|prize|lottery|allowance|inheritance|pension|benefits?|interest|dividends?|side job|side hustle|commission|lessons?|class(?:es)?|work|jobs?|invoice|freelance|freelancing|paypal|venmo|deposit|gift|birthday)\b""" +
            """|\b(?:got|get|gave|given)\b(?! back from\b)""",
    )
}

/** Mensajes que dependen del anterior: «make it 300», «no, it was 15», «the same again yesterday». */
internal object EnglishFollowUps : FollowUpWords {
    private const val STARTERS = """^(?:(?:no|ok|okay|well|actually|and|now|then|sorry|please|yes|hmm)[, ]+)*"""

    /** «Raise it by 50» suma, así que no se lee como «a 50». */
    override val changeLimit = Regex("""$STARTERS(?:(?:raise|lower|increase|reduce|change|set|put|bring|move|bump|drop|cut) (?:it|that)(?: up| down)? (?:to|at)|make (?:it|that)|better|rather) """)
    override val removeLimit = Regex("""$STARTERS(?:remove|delete|get rid of|cancel|clear|scrap) (?:it|that)[.! ]*$""")

    /** «And the same again», «another one», «ditto»: repite el último movimiento. */
    override val again = Regex("""^(?:and |plus )?(?:(?:the )?same(?: again| thing| one)*|another one|one more|ditto)\b""")

    /** Con lo que se empieza una corrección, sin decir nada de ella. */
    override val correction = Regex("""^(?:(?:no|nope|sorry|oops|wait|actually|well|ok|okay|hmm|i mean|i meant|make (?:it|that)|rather|better|my bad)\b[, ]*)+""")

    /** «Put it in leisure», «it's health», «under Food». */
    override val moveTo = Regex(
        """(?:(?:put|move|change|switch|file|set|make) (?:it|that|this) (?:in|into|to|under|as)|(?:it's|that's|it is|that is|it was|that was|it should be)(?: in| under)?|in|under) (?:the )?(?:category )?""" +
            """([\p{L}\p{N} &'-]+?)(?: category)?(?: please)?[.! ]*""",
    )

    /** «And 4 on bread» es otra cosa, no una corrección. */
    override val addsMore = Regex("^(?:and|plus|also) ")
}
