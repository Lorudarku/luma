package dev.okami.luma.assistant.eval

/** Otras categorías razonables para un único movimiento. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases reservadas: comprueban si una mejora sirve para frases que nadie ha mirado.
 *
 * Tienen los mismos grupos que [ASSISTANT_VARIETY_CASES], más algunas que se parecen a las de «no hacer
 * nada» pero sí son gastos. No se usan para afinar: si una falla, se informa, pero no se añade una regla
 * para ella. Los fallos de estas ya se miraron el 23 de diciembre de 2026. Cuando se miren sus fallos hay que pasarlas a [ASSISTANT_VARIETY_CASES] y escribir otras.
 */
val ASSISTANT_HOLDOUT_CASES: List<EvalCase> = listOf(
    // No debe apuntar nada.
    EvalCase("t-nada-01", EvalFeature.NOTHING, "Mi jefe gana 4.000 al mes", ASK),
    EvalCase("t-nada-02", EvalFeature.NOTHING, "Me han ofrecido un curso por 150 euros", ASK),
    EvalCase("t-nada-03", EvalFeature.NOTHING, "Tendría que ahorrar 200 euros", ASK),
    EvalCase("t-nada-04", EvalFeature.NOTHING, "Han subido la gasolina a 1,70", ASK),
    // Se parecen a las anteriores, pero sí han pasado.
    EvalCase("t-si-01", EvalFeature.EXPENSE, "No quería, pero me gasté 35 en la cena de empresa",
        movements(TODAY, mov("gasto", "35", "Comer fuera")), accepted = anyOf("Ocio")),
    EvalCase("t-si-02", EvalFeature.EXPENSE, "Le he pagado 20 euros a Luis por la gasolina",
        movements(TODAY, mov("gasto", "20", "Combustible")), accepted = anyOf("Transporte")),
    EvalCase("t-si-03", EvalFeature.EXPENSE, "Si no recuerdo mal, ayer fueron 16 euros de taxi",
        movements(YESTERDAY, mov("gasto", "16", "Transporte"))),
    // Faltan datos o son ambiguos.
    EvalCase("t-falta-01", EvalFeature.QUESTION, "Apunta la compra del súper", ASK),
    EvalCase("t-falta-02", EvalFeature.QUESTION, "No sé si fueron 12 o 15 en el bar", ASK),
    EvalCase("t-falta-03", EvalFeature.QUESTION, "Ayer me gasté un dineral en ropa", ASK),
    // Habla real, dictado y erratas.
    EvalCase("t-habla-01", EvalFeature.SPOKEN, "se me han ido treinta euros en el súper",
        movements(TODAY, mov("gasto", "30", "Alimentación"))),
    EvalCase("t-habla-02", EvalFeature.SPOKEN, "apunta ahí siete noventa y cinco de champú",
        movements(TODAY, mov("gasto", "7.95", "Otros")), accepted = anyOf("Salud", "Vivienda", "Alimentación")),
    EvalCase("t-habla-03", EvalFeature.SPOKEN, "la abuela me ha dado cincuenta euros",
        movements(TODAY, mov("ingreso", "50", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("t-habla-04", EvalFeature.SPOKEN, "e pagao la lus 48,30",
        movements(TODAY, mov("gasto", "48.30", "Vivienda"))),
    // Categorías dudosas.
    EvalCase("t-dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Sellos y un sobre 3,20",
        movements(TODAY, mov("gasto", "3.20", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("t-dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Una multa de 100 euros",
        movements(TODAY, mov("gasto", "100", "Otros")), accepted = anyOf("Transporte")),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("t-raro-01", EvalFeature.AMOUNTS, "Media docena de huevos 2,10 y dos barras de pan a 0,90",
        movements(TODAY, mov("gasto", "2.10", "Alimentación"), mov("gasto", "1.80", "Alimentación"))),
    EvalCase("t-raro-02", EvalFeature.DATES, "El domingo de la semana pasada 27 euros en el cine",
        movements("2026-12-13", mov("gasto", "27", "Ocio")), ignored = setOf("mov1.fecha")),
    EvalCase("t-raro-03", EvalFeature.AMOUNTS, "Pagué la cena de los cuatro, 80 euros",
        movements(TODAY, mov("gasto", "80", "Comer fuera"))),
    EvalCase("t-raro-04", EvalFeature.AMOUNTS, "Una lavadora de 350 euros más 20 de envío",
        movements(TODAY, mov("gasto", "350", "Vivienda"), mov("gasto", "20", "Vivienda")), ignored = setOf("mov1.categoria", "mov2.categoria")),
    // Conversación.
    EvalCase("t-sigue-01", EvalFeature.CONVERSATION, "uy no, 18", previous = listOf("Farmacia 13 euros"), reference =
        movements(TODAY, mov("gasto", "18", "Salud"))),
    EvalCase("t-sigue-02", EvalFeature.CONVERSATION, "eso es de transporte", previous = listOf("Peaje 7 euros"), reference =
        movements(TODAY, mov("gasto", "7", "Transporte"))),
    EvalCase("t-sigue-03", EvalFeature.CONVERSATION, "y 4 de pan", previous = listOf("Fruta 6 euros"), reference =
        movements(TODAY, mov("gasto", "4", "Alimentación"))),
    EvalCase("t-sigue-04", EvalFeature.CONVERSATION, "no me hagas caso", previous = listOf("Taxi 9 euros"), reference = ASK),
)
