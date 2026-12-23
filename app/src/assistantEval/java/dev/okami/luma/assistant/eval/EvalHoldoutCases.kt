package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

private val EAT = setOf("Comer fuera", "Alimentación")
private const val FRIDAY = "2026-12-11"
private const val SATURDAY = "2026-12-12"

/** Otras categorías razonables para un único movimiento. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases reservadas: comprueban si una mejora sirve para frases que nadie ha mirado.
 *
 * Son la pareja de [ASSISTANT_VARIETY_CASES], con los mismos grupos. No se usan para afinar: si una
 * falla, se informa, pero no se añade una regla para ella. Cuando se miren sus fallos hay que pasarlas
 * a [ASSISTANT_RETIRED_HOLDOUT_CASES] y escribir otras.
 */
val ASSISTANT_HOLDOUT_CASES: List<EvalCase> = listOf(
    // No debe apuntar nada.
    EvalCase("r-nada-01", EvalFeature.NOTHING, "Estuve a punto de pillarme una tele de 500", ASK),
    EvalCase("r-nada-02", EvalFeature.NOTHING, "He visto un abrigo por 120 pero no me lo he llevado", ASK),
    EvalCase("r-nada-03", EvalFeature.NOTHING, "El mes que viene quiero irme de viaje, serán unos 400 euros", ASK),
    EvalCase("r-nada-04", EvalFeature.NOTHING, "Mi vecino paga 900 de alquiler", ASK),
    EvalCase("r-nada-05", EvalFeature.NOTHING, "¿Quién ganó el partido de ayer?", ASK),
    EvalCase("r-nada-06", EvalFeature.NOTHING, "Menos mal que no pagué los 30 de la multa", ASK),
    EvalCase("r-nada-07", EvalFeature.NOTHING, "Hola, ¿qué tal?", ASK),
    // Faltan datos o son ambiguos.
    EvalCase("r-falta-01", EvalFeature.QUESTION, "Elimina el último gasto",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_tipo" to "gasto"), optional = setOf("buscar_tipo")),
    EvalCase("r-falta-02", EvalFeature.QUESTION, "He comprado un regalo para mi madre", ASK),
    EvalCase("r-falta-03", EvalFeature.QUESTION, "El alquiler me lo cobran cada mes", ASK),
    EvalCase("r-falta-04", EvalFeature.QUESTION, "Corrige lo del taxi", ASK),
    EvalCase("r-falta-05", EvalFeature.QUESTION, "Entre 10 y 15 euros en el bar", ASK),
    // Habla real, dictado y erratas.
    EvalCase("r-habla-01", EvalFeature.SPOKEN, "treinta pavos en la peluquería",
        movements(TODAY, mov("gasto", "30", "Otros")), accepted = anyOf("Salud", "Ocio")),
    EvalCase("r-habla-02", EvalFeature.SPOKEN, "siete con noventa y cinco de un kebab",
        movements(TODAY, mov("gasto", "7.95", "Comer fuera"))),
    EvalCase("r-habla-03", EvalFeature.SPOKEN, "farmasia 8 con 40",
        movements(TODAY, mov("gasto", "8.40", "Salud"))),
    EvalCase("r-habla-04", EvalFeature.SPOKEN, "a ver apunta que me han pagado ciento cincuenta euros por cuidar al perro",
        movements(TODAY, mov("ingreso", "150", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("r-habla-05", EvalFeature.SPOKEN, "me e comprao unos cascos x 25",
        movements(TODAY, mov("gasto", "25", "Tecnología")), accepted = anyOf("Ocio", "Otros")),
    EvalCase("r-habla-06", EvalFeature.SPOKEN, "cuatro cincuenta en un bocata",
        movements(TODAY, mov("gasto", "4.50", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("r-habla-07", EvalFeature.SPOKEN, "el cine nueve euros y las palomitas seis con cincuenta",
        movements(TODAY, mov("gasto", "6.50", "Ocio"), mov("gasto", "9", "Ocio")), accepted = mapOf("mov1.categoria" to EAT)),
    // Categorías dudosas.
    EvalCase("r-dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Bombillas 6,40",
        movements(TODAY, mov("gasto", "6.40", "Vivienda")), accepted = anyOf("Otros")),
    EvalCase("r-dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Unas flores para mi abuela, 15 euros",
        movements(TODAY, mov("gasto", "15", "Otros")), accepted = anyOf("Ocio")),
    EvalCase("r-dudosa-03", EvalFeature.UNCLEAR_CATEGORY, "Corte de pelo 14",
        movements(TODAY, mov("gasto", "14", "Otros")), accepted = anyOf("Salud")),
    EvalCase("r-dudosa-04", EvalFeature.UNCLEAR_CATEGORY, "El seguro de la moto 180 euros",
        movements(TODAY, mov("gasto", "180", "Transporte")), accepted = anyOf("Otros")),
    EvalCase("r-dudosa-05", EvalFeature.UNCLEAR_CATEGORY, "Pilas y un enchufe 8,75 en el chino",
        movements(TODAY, mov("gasto", "8.75", "Vivienda")), accepted = anyOf("Tecnología", "Otros")),
    EvalCase("r-dudosa-06", EvalFeature.UNCLEAR_CATEGORY, "Botella de vino para casa 6 euros",
        movements(TODAY, mov("gasto", "6", "Alimentación"))),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("r-raro-01", EvalFeature.DATES, "El viernes pasado 22,50 de la peluquería",
        movements(FRIDAY, mov("gasto", "22.50", "Otros")), accepted = anyOf("Salud", "Ocio")),
    EvalCase("r-raro-02", EvalFeature.AMOUNTS, "2 cafés a 1,50",
        movements(TODAY, mov("gasto", "3", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("r-raro-03", EvalFeature.AMOUNTS, "La cena fueron 60 entre tres",
        movements(TODAY, mov("gasto", "20", "Comer fuera"))),
    EvalCase("r-raro-04", EvalFeature.DATES, "Hace un mes compré unas gafas de 140 euros",
        movements("2026-11-14", mov("gasto", "140", "Salud"))),
    EvalCase("r-raro-05", EvalFeature.DATES, "El lunes pasado 1.050,75 de la reforma del baño",
        movements("2026-12-07", mov("gasto", "1050.75", "Vivienda"))),
    EvalCase("r-raro-06", EvalFeature.AMOUNTS, "Pagué 10 euros de parking y me devolvieron 2",
        movements(TODAY, mov("ingreso", "2", "Otros"), mov("gasto", "10", "Transporte")), ignored = setOf("mov1.categoria")),
    // Conversación.
    EvalCase("r-sigue-01", EvalFeature.CONVERSATION, "perdona, 45", previous = listOf("Gasolina 40"), reference =
        movements(TODAY, mov("gasto", "45", "Combustible"))),
    EvalCase("r-sigue-02", EvalFeature.CONVERSATION, "fue anteayer", previous = listOf("25 en la farmacia"), reference =
        movements(SATURDAY, mov("gasto", "25", "Salud"))),
    EvalCase("r-sigue-03", EvalFeature.CONVERSATION, "30", previous = listOf("Me han pagado la clase"), reference =
        movements(TODAY, mov("ingreso", "30", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("r-sigue-04", EvalFeature.CONVERSATION, "¿y el mes pasado?", previous = listOf("¿Cuánto he gastado este mes?"), reference =
        ask(QuestionMetric.SPENT)),
    EvalCase("r-sigue-05", EvalFeature.CONVERSATION, "ponlo en ocio", previous = listOf("Pizza 14"), reference =
        movements(TODAY, mov("gasto", "14", "Ocio"))),
    EvalCase("r-sigue-06", EvalFeature.CONVERSATION, "mejor déjalo", previous = listOf("Autobús 1,50"), reference = ASK),
)
