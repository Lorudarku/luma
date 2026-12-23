package dev.okami.luma.assistant.eval

/** Otras categorías razonables para un único movimiento. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases reservadas: comprueban si una mejora sirve para frases que nadie ha mirado.
 *
 * Miden sobre todo si Luma distingue una frase con una cifra que no cuenta ningún gasto de otra muy
 * parecida que sí lo cuenta. No se usan para afinar: si una falla, se informa, pero no se añade una regla
 * para ella. Cuando se miren sus fallos hay que pasarlas a [ASSISTANT_VARIETY_CASES] y escribir otras.
 */
val ASSISTANT_HOLDOUT_CASES: List<EvalCase> = listOf(
    // Llevan una cifra, pero no cuentan ningún gasto ni ingreso del usuario.
    EvalCase("u-nada-01", EvalFeature.NOTHING, "El alquiler de mi barrio ya está en 900 euros", ASK),
    EvalCase("u-nada-02", EvalFeature.NOTHING, "Mi primo cobra 1.800 de sueldo", ASK),
    EvalCase("u-nada-03", EvalFeature.NOTHING, "Me han dicho que la entrada vale 25", ASK),
    EvalCase("u-nada-04", EvalFeature.NOTHING, "El dentista me pide 600 por la ortodoncia", ASK),
    EvalCase("u-nada-05", EvalFeature.NOTHING, "Podríamos ir a cenar, son 30 por persona", ASK),
    EvalCase("u-nada-06", EvalFeature.NOTHING, "Necesito 50 euros para el regalo", ASK),
    EvalCase("u-nada-07", EvalFeature.NOTHING, "Ana me debe 20 euros", ASK),
    EvalCase("u-nada-08", EvalFeature.NOTHING, "He visto unas botas por 70 euros", ASK),
    EvalCase("u-nada-09", EvalFeature.NOTHING, "Han bajado el abono transporte a 21,80", ASK),
    EvalCase("u-nada-10", EvalFeature.NOTHING, "Me falta poco para llegar a 1.000", ASK),
    EvalCase("u-nada-11", EvalFeature.NOTHING, "Un amigo se compró una bici de 400", ASK),
    EvalCase("u-nada-12", EvalFeature.NOTHING, "El recibo de la luz vendrá por unos 60", ASK),
    EvalCase("u-nada-13", EvalFeature.NOTHING, "Quiero ahorrar 100 al mes", ASK),
    EvalCase("u-nada-14", EvalFeature.NOTHING, "Esa tienda regala 10 euros si te registras", ASK),
    // Se parecen a las anteriores, pero sí son gastos o ingresos.
    EvalCase("u-si-01", EvalFeature.EXPENSE, "La cena ha salido por 45 euros",
        movements(TODAY, mov("gasto", "45", "Comer fuera"))),
    EvalCase("u-si-02", EvalFeature.EXPENSE, "Me han clavado 9 euros por dos cafés",
        movements(TODAY, mov("gasto", "9", "Comer fuera")), accepted = anyOf("Alimentación")),
    EvalCase("u-si-03", EvalFeature.EXPENSE, "El fontanero me pidió 60 y se los pagué",
        movements(TODAY, mov("gasto", "60", "Vivienda")), ignored = setOf("mov1.categoria")),
    EvalCase("u-si-04", EvalFeature.EXPENSE, "Han sido 18 euros de taxi",
        movements(TODAY, mov("gasto", "18", "Transporte"))),
    EvalCase("u-si-05", EvalFeature.EXPENSE, "Tuve que pagar 25 de parking",
        movements(TODAY, mov("gasto", "25", "Transporte"))),
    EvalCase("u-si-06", EvalFeature.EXPENSE, "He cogido unas botas por 70 euros",
        movements(TODAY, mov("gasto", "70", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("u-si-07", EvalFeature.EXPENSE, "La gasolina me ha salido a 52 euros",
        movements(TODAY, mov("gasto", "52", "Combustible"))),
    EvalCase("u-si-08", EvalFeature.EXPENSE, "Le he dejado 10 euros a mi hermano",
        movements(TODAY, mov("gasto", "10", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("u-si-09", EvalFeature.INCOME, "Mi madre me hizo un bizum de 30",
        movements(TODAY, mov("ingreso", "30", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("u-si-10", EvalFeature.EXPENSE, "Al final sí compré las entradas, 45 euros",
        movements(TODAY, mov("gasto", "45", "Ocio"))),
    EvalCase("u-si-11", EvalFeature.EXPENSE, "El veterinario ha costado 80",
        movements(TODAY, mov("gasto", "80", "Otros")), accepted = anyOf("Salud")),
    EvalCase("u-si-12", EvalFeature.EXPENSE, "Puse 15 para el regalo de Marta",
        movements(TODAY, mov("gasto", "15", "Otros")), ignored = setOf("mov1.categoria")),
    // De los demás grupos.
    EvalCase("u-falta-01", EvalFeature.QUESTION, "He pagado el alquiler", ASK),
    EvalCase("u-habla-01", EvalFeature.SPOKEN, "pos ayer solté quince pavos en el bar",
        movements(YESTERDAY, mov("gasto", "15", "Comer fuera"))),
    EvalCase("u-raro-01", EvalFeature.AMOUNTS, "Cuatro yogures a 0,60",
        movements(TODAY, mov("gasto", "2.40", "Alimentación"))),
    EvalCase("u-sigue-01", EvalFeature.CONVERSATION, "no, fueron 22", previous = listOf("Gasolina 20 euros"), reference =
        movements(TODAY, mov("gasto", "22", "Combustible"))),
)
