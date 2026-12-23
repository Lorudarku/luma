package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

private const val SATURDAY = "2026-12-12"

/** Otras categorías razonables para un único movimiento. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases reservadas: comprueban si una mejora sirve para frases que nadie ha mirado.
 *
 * Tienen los mismos grupos que [ASSISTANT_VARIETY_CASES], más algunas que se parecen a las de «no hacer
 * nada» pero sí son gastos. No se usan para afinar: si una falla, se informa, pero no se añade una regla
 * para ella. Cuando se miren sus fallos hay que pasarlas a [ASSISTANT_VARIETY_CASES] y escribir otras.
 */
val ASSISTANT_HOLDOUT_CASES: List<EvalCase> = listOf(
    // No debe apuntar nada.
    EvalCase("s-nada-01", EvalFeature.NOTHING, "Estoy pensando en cambiar de móvil, el nuevo son 700", ASK),
    EvalCase("s-nada-02", EvalFeature.NOTHING, "Mis padres se han comprado un coche de 18.000 euros", ASK),
    EvalCase("s-nada-03", EvalFeature.NOTHING, "¿Es mucho gastar 300 al mes en comida?", ASK),
    EvalCase("s-nada-04", EvalFeature.NOTHING, "Ojalá me hubiera comprado la chaqueta de 60", ASK),
    EvalCase("s-nada-05", EvalFeature.NOTHING, "La semana que viene me toca pagar 90 del dentista", ASK),
    EvalCase("s-nada-06", EvalFeature.NOTHING, "Devolví los zapatos, así que esos 50 no cuentan", ASK),
    EvalCase("s-nada-07", EvalFeature.NOTHING, "Buenos días", ASK),
    // Se parecen a las anteriores, pero sí han pasado.
    EvalCase("s-si-01", EvalFeature.EXPENSE, "Esta mañana he pagado 12 euros en el bar",
        movements(TODAY, mov("gasto", "12", "Comer fuera"))),
    EvalCase("s-si-02", EvalFeature.EXPENSE, "Por fin me compré las zapatillas que quería, 80 euros",
        movements(TODAY, mov("gasto", "80", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("s-si-03", EvalFeature.EXPENSE, "No tenía efectivo y pagué con tarjeta 18 euros en la farmacia",
        movements(TODAY, mov("gasto", "18", "Salud"))),
    EvalCase("s-si-04", EvalFeature.EXPENSE, "Le he comprado a mi hija un libro de 13,95",
        movements(TODAY, mov("gasto", "13.95", "Ocio")), accepted = anyOf("Otros")),
    // Faltan datos o son ambiguos.
    EvalCase("s-falta-01", EvalFeature.QUESTION, "Quita lo último que he apuntado", call(AssistantToolNames.DELETE_MOVEMENT)),
    EvalCase("s-falta-02", EvalFeature.QUESTION, "Ayer fui al cine con Marta", ASK),
    EvalCase("s-falta-03", EvalFeature.QUESTION, "He cobrado", ASK),
    EvalCase("s-falta-04", EvalFeature.QUESTION, "Fueron 40 y pico en la compra", ASK),
    EvalCase("s-falta-05", EvalFeature.QUESTION, "Súbeme el límite de comer fuera", ASK),
    // Habla real, dictado y erratas.
    EvalCase("s-habla-01", EvalFeature.SPOKEN, "me he pulido cincuenta pavos en la disco",
        movements(TODAY, mov("gasto", "50", "Ocio"))),
    EvalCase("s-habla-02", EvalFeature.SPOKEN, "tres con setenta y cinco el pan y la leche",
        movements(TODAY, mov("gasto", "3.75", "Alimentación"))),
    EvalCase("s-habla-03", EvalFeature.SPOKEN, "ayr pague 60 d gasolina",
        movements(YESTERDAY, mov("gasto", "60", "Combustible"))),
    EvalCase("s-habla-04", EvalFeature.SPOKEN, "vale pues apunta dos cosas el taxi doce euros y la cena veintiocho",
        movements(TODAY, mov("gasto", "12", "Transporte"), mov("gasto", "28", "Comer fuera"))),
    EvalCase("s-habla-05", EvalFeature.SPOKEN, "me han soltado cien euros por mi cumple",
        movements(TODAY, mov("ingreso", "100", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("s-habla-06", EvalFeature.SPOKEN, "un euro veinte del parquímetro",
        movements(TODAY, mov("gasto", "1.20", "Transporte"))),
    // Categorías dudosas.
    EvalCase("s-dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Papel higiénico y servilletas 5,60",
        movements(TODAY, mov("gasto", "5.60", "Vivienda")), accepted = anyOf("Alimentación", "Otros")),
    EvalCase("s-dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Una planta para el salón 22 euros",
        movements(TODAY, mov("gasto", "22", "Vivienda")), accepted = anyOf("Otros")),
    EvalCase("s-dudosa-03", EvalFeature.UNCLEAR_CATEGORY, "La funda del móvil 12,99",
        movements(TODAY, mov("gasto", "12.99", "Tecnología"))),
    EvalCase("s-dudosa-04", EvalFeature.UNCLEAR_CATEGORY, "Vacuna del perro 38 euros",
        movements(TODAY, mov("gasto", "38", "Otros")), accepted = anyOf("Salud")),
    EvalCase("s-dudosa-05", EvalFeature.UNCLEAR_CATEGORY, "Hielo y refrescos para la fiesta 16 euros",
        movements(TODAY, mov("gasto", "16", "Alimentación")), accepted = anyOf("Ocio")),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("s-raro-01", EvalFeature.DATES, "El jueves por la noche 34 euros de cena",
        movements("2026-12-10", mov("gasto", "34", "Comer fuera"))),
    EvalCase("s-raro-02", EvalFeature.DATES, "El 28 del mes pasado pagué 75 de internet",
        movements("2026-11-28", mov("gasto", "75", "Vivienda")), accepted = anyOf("Tecnología")),
    EvalCase("s-raro-03", EvalFeature.AMOUNTS, "Cinco billetes de metro a 1,50",
        movements(TODAY, mov("gasto", "7.50", "Transporte"))),
    EvalCase("s-raro-04", EvalFeature.AMOUNTS, "Un jersey de 40 euros con un 25% de descuento",
        movements(TODAY, mov("gasto", "30", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("s-raro-05", EvalFeature.AMOUNTS, "Hemos pagado el regalo entre cuatro, 100 euros en total",
        movements(TODAY, mov("gasto", "25", "Otros")), accepted = anyOf("Ocio")),
    // Conversación.
    EvalCase("s-sigue-01", EvalFeature.CONVERSATION, "me he equivocado, son 32", previous = listOf("Gasolina 23 euros"), reference =
        movements(TODAY, mov("gasto", "32", "Combustible"))),
    EvalCase("s-sigue-02", EvalFeature.CONVERSATION, "eso fue el sábado", previous = listOf("Cine 9 euros"), reference =
        movements(SATURDAY, mov("gasto", "9", "Ocio"))),
    EvalCase("s-sigue-03", EvalFeature.CONVERSATION, "cámbialo a salud", previous = listOf("Crema solar 11 euros"), reference =
        movements(TODAY, mov("gasto", "11", "Salud"))),
    EvalCase("s-sigue-04", EvalFeature.CONVERSATION, "doce euros", previous = listOf("Apunta el taxi de ayer"), reference =
        movements(YESTERDAY, mov("gasto", "12", "Transporte"))),
    EvalCase("s-sigue-05", EvalFeature.CONVERSATION, "¿y en transporte?", previous = listOf("¿Cuánto he gastado en ocio este mes?"), reference =
        ask(QuestionMetric.SPENT, "Transporte")),
    EvalCase("s-sigue-06", EvalFeature.CONVERSATION, "olvídalo", previous = listOf("Pan 1,20"), reference = ASK),
)
