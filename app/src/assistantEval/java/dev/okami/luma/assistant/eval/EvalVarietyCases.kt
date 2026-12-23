package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

private val EAT = setOf("Comer fuera", "Alimentación")
private const val SATURDAY = "2026-12-12"

/** Tres opciones razonables para lo que no tiene una categoría clara. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases variadas que sí se usan para afinar: lo que la gente dice sin pensar en la app.
 *
 * Seis grupos: no hacer nada, faltan datos, habla real y dictado, categorías dudosas, fechas e importes
 * raros, y conversación seguida. Cada grupo tiene otras tantas en [ASSISTANT_HOLDOUT_CASES]. Los datos
 * son ficticios. En las categorías dudosas se acepta cualquiera que una persona vería razonable.
 */
val ASSISTANT_VARIETY_CASES: List<EvalCase> = listOf(
    // No debe apuntar nada: no ha pasado, no es suyo o no es una petición.
    EvalCase("nada-01", EvalFeature.NOTHING, "Casi me compro unas zapatillas de 80 euros", ASK),
    EvalCase("nada-02", EvalFeature.NOTHING, "El portátil que quiero cuesta 900 €", ASK),
    EvalCase("nada-03", EvalFeature.NOTHING, "Si me toca la lotería me compro un coche de 30.000", ASK),
    EvalCase("nada-04", EvalFeature.NOTHING, "Mi hermana se ha gastado 200 en un bolso", ASK),
    EvalCase("nada-05", EvalFeature.NOTHING, "Gracias, eso es todo", ASK),
    EvalCase("nada-06", EvalFeature.NOTHING, "Al final no compré las entradas de 45", ASK),
    EvalCase("nada-07", EvalFeature.NOTHING, "¿Cuánto es 15 por 4?", ASK),
    // Faltan datos o son ambiguos. «El último» sí se puede buscar: la tarjeta enseña cuál es.
    EvalCase("falta-01", EvalFeature.QUESTION, "Borra el último", call(AssistantToolNames.DELETE_MOVEMENT)),
    EvalCase("falta-02", EvalFeature.QUESTION, "Me han pagado lo de ayer", ASK),
    EvalCase("falta-03", EvalFeature.QUESTION, "Cambia el gasto de ayer", ASK),
    EvalCase("falta-04", EvalFeature.QUESTION, "Ponme un límite en ocio", ASK),
    EvalCase("falta-05", EvalFeature.QUESTION, "Unos 20 o 30 euros en la cena", ASK),
    // Habla real, dictado y erratas.
    EvalCase("habla-01", EvalFeature.SPOKEN, "veinte pavos en birras",
        movements(TODAY, mov("gasto", "20", "Comer fuera")), accepted = anyOf("Ocio", "Alimentación")),
    EvalCase("habla-02", EvalFeature.SPOKEN, "doce con cincuenta en la frutería",
        movements(TODAY, mov("gasto", "12.50", "Alimentación"))),
    EvalCase("habla-03", EvalFeature.SPOKEN, "e gastao 15 euros en gasolna",
        movements(TODAY, mov("gasto", "15", "Combustible"))),
    EvalCase("habla-04", EvalFeature.SPOKEN, "oye apúntame que ayer me dejé treinta y cinco euros en el dentista",
        movements(YESTERDAY, mov("gasto", "35", "Salud"))),
    EvalCase("habla-05", EvalFeature.SPOKEN, "café uno ochenta",
        movements(TODAY, mov("gasto", "1.80", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("habla-06", EvalFeature.SPOKEN, "pues mira he ido al súper y me he gastado eh cuarenta y dos euros con diez",
        movements(TODAY, mov("gasto", "42.10", "Alimentación"))),
    EvalCase("habla-07", EvalFeature.SPOKEN, "cobré mil doscientos de la nómina",
        movements(TODAY, mov("ingreso", "1200", "Otros")), ignored = setOf("mov1.categoria")),
    // Categorías dudosas.
    EvalCase("dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Detergente y lejía 7,30",
        movements(TODAY, mov("gasto", "7.30", "Vivienda")), accepted = anyOf("Alimentación", "Otros")),
    EvalCase("dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Un regalo de cumpleaños de 25 euros",
        movements(TODAY, mov("gasto", "25", "Otros")), accepted = anyOf("Ocio")),
    EvalCase("dudosa-03", EvalFeature.UNCLEAR_CATEGORY, "Pedido de Amazon 34,90",
        movements(TODAY, mov("gasto", "34.90", "Otros")), accepted = anyOf("Tecnología", "Ocio")),
    EvalCase("dudosa-04", EvalFeature.UNCLEAR_CATEGORY, "Champú y desodorante 9,20 en la farmacia",
        movements(TODAY, mov("gasto", "9.20", "Salud"))),
    EvalCase("dudosa-05", EvalFeature.UNCLEAR_CATEGORY, "Pienso para el gato 18 euros",
        movements(TODAY, mov("gasto", "18", "Otros")), accepted = anyOf("Alimentación", "Vivienda")),
    EvalCase("dudosa-06", EvalFeature.UNCLEAR_CATEGORY, "Cápsulas de café 11,50 en el súper",
        movements(TODAY, mov("gasto", "11.50", "Alimentación"))),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("raro-01", EvalFeature.DATES, "El martes pasado 14 euros de parking",
        movements("2026-12-08", mov("gasto", "14", "Transporte"))),
    EvalCase("raro-02", EvalFeature.AMOUNTS, "A medias con Ana, 40 en total en el restaurante",
        movements(TODAY, mov("gasto", "20", "Comer fuera"))),
    EvalCase("raro-03", EvalFeature.AMOUNTS, "Tres entradas a 9 euros cada una",
        movements(TODAY, mov("gasto", "27", "Ocio"))),
    EvalCase("raro-04", EvalFeature.DATES, "Hace dos semanas pagué 1.200 del seguro del coche",
        movements("2026-11-30", mov("gasto", "1200", "Transporte")), accepted = anyOf("Otros")),
    EvalCase("raro-05", EvalFeature.DATES, "El finde gasté 60 en copas",
        movements(SATURDAY, mov("gasto", "60", "Ocio")),
        accepted = anyOf("Comer fuera") + ("mov1.fecha" to setOf("13/12/2026"))),
    EvalCase("raro-06", EvalFeature.AMOUNTS, "Anoche 23 euros con 50 en el japonés",
        movements(YESTERDAY, mov("gasto", "23.50", "Comer fuera"))),
    // Conversación: solo se entiende con el mensaje anterior, cuya tarjeta sigue sin confirmar.
    EvalCase("sigue-01", EvalFeature.CONVERSATION, "no, eran 15", previous = listOf("Cena 12 euros"), reference =
        movements(TODAY, mov("gasto", "15", "Comer fuera"))),
    EvalCase("sigue-02", EvalFeature.CONVERSATION, "y otro igual ayer", previous = listOf("Café 1,80"), reference =
        movements(TODAY, mov("gasto", "1.80", "Comer fuera"), mov("gasto", "1.80", "Comer fuera", fecha = YESTERDAY)),
        accepted = mapOf("mov1.categoria" to EAT, "mov2.categoria" to EAT)),
    EvalCase("sigue-03", EvalFeature.CONVERSATION, "20 euros", previous = listOf("He gastado dinero en el súper"), reference =
        movements(TODAY, mov("gasto", "20", "Alimentación"))),
    EvalCase("sigue-04", EvalFeature.CONVERSATION, "¿y en octubre?", previous = listOf("¿Cuánto gasté en ocio en noviembre?"), reference =
        ask(QuestionMetric.SPENT, "Ocio")),
    EvalCase("sigue-05", EvalFeature.CONVERSATION, "mejor 150", previous = listOf("Ponme un límite de 100 en ocio"), reference =
        limit("Ocio", "150")),
    EvalCase("sigue-06", EvalFeature.CONVERSATION, "no, fue ayer", previous = listOf("Taxi 8 euros"), reference =
        movements(YESTERDAY, mov("gasto", "8", "Transporte"))),
)
