package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

/** Otras categorías razonables para un único movimiento. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases reservadas en inglés: miden si las reglas inglesas valen para frases que nadie ha mirado.
 *
 * Se escribieron el 31 de diciembre de 2026, antes que esas reglas, y siguen las mismas normas que
 * [ASSISTANT_HOLDOUT_CASES]: no se añade una regla para una que falle y, cuando se miren sus fallos, pasan a
 * [ASSISTANT_ENGLISH_CASES] y se escriben otras.
 */
val ASSISTANT_ENGLISH_HOLDOUT_CASES: List<EvalCase> = listOf(
    // Gastos.
    EvalCase("en-h-expense-01", EvalFeature.EXPENSE, "Grabbed a sandwich for 4.95",
        movements(TODAY, mov("gasto", "4.95", "Eating out")), accepted = anyOf("Food")),
    EvalCase("en-h-expense-02", EvalFeature.EXPENSE, "The plumber charged me 85 euros",
        movements(TODAY, mov("gasto", "85", "Housing"))),
    EvalCase("en-h-expense-03", EvalFeature.EXPENSE, "New running shoes, €74.99",
        movements(TODAY, mov("gasto", "74.99", "Other")), ignored = setOf("mov1.categoria")),
    EvalCase("en-h-expense-04", EvalFeature.EXPENSE, "Picked up my prescription, 11.20",
        movements(TODAY, mov("gasto", "11.20", "Health"))),
    EvalCase("en-h-expense-05", EvalFeature.EXPENSE, "Bus ticket 2.40",
        movements(TODAY, mov("gasto", "2.40", "Transport"))),
    // Ingresos.
    EvalCase("en-h-income-01", EvalFeature.INCOME, "Sold my old phone for 120",
        movements(TODAY, mov("ingreso", "120", "Other")), ignored = setOf("mov1.categoria")),
    EvalCase("en-h-income-02", EvalFeature.INCOME, "My flatmate paid me back 35 euros",
        movements(TODAY, mov("ingreso", "35", "Other")), ignored = setOf("mov1.categoria")),
    EvalCase("en-h-income-03", EvalFeature.INCOME, "Got my paycheck today, 2,150",
        movements(TODAY, mov("ingreso", "2150", "Other")), ignored = setOf("mov1.categoria")),
    // Varios y fechas.
    EvalCase("en-h-several-01", EvalFeature.SEVERAL, "Milk 1.10, eggs 2.35 and a phone charger 14",
        movements(TODAY, mov("gasto", "1.10", "Food"), mov("gasto", "2.35", "Food"), mov("gasto", "14", "Technology"))),
    EvalCase("en-h-several-02", EvalFeature.SEVERAL, "Yesterday I spent 8 on parking and 26 on lunch",
        movements(YESTERDAY, mov("gasto", "8", "Transport"), mov("gasto", "26", "Eating out")), accepted = mapOf("mov2.categoria" to setOf("Food"))),
    EvalCase("en-h-dates-01", EvalFeature.DATES, "Paid 60 for the electricity on the 5th",
        movements("2026-12-05", mov("gasto", "60", "Housing"))),
    EvalCase("en-h-dates-02", EvalFeature.DATES, "Four days ago I bought a book for 16.50",
        movements("2026-12-10", mov("gasto", "16.50", "Leisure")), accepted = anyOf("Other")),
    EvalCase("en-h-dates-03", EvalFeature.DATES, "Last Wednesday, 19 euros at the pharmacy",
        movements("2026-12-09", mov("gasto", "19", "Health"))),
    // Mensuales.
    EvalCase("en-h-monthly-01", EvalFeature.MONTHLY, "My phone plan is 18 euros a month, charged on the 12th",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "18", "dia_del_mes" to 12, "categoria" to "Technology"),
        accepted = mapOf("categoria" to setOf("Housing", "Other"))),
    EvalCase("en-h-monthly-02", EvalFeature.MONTHLY, "I get 400 euros in rent from my tenant on the 3rd of every month",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "ingreso", "importe" to "400", "dia_del_mes" to 3, "categoria" to "Housing"), ignored = setOf("categoria")),
    EvalCase("en-h-delete-monthly-01", EvalFeature.DELETE_MONTHLY, "I've cancelled Disney+, remove the monthly payment",
        call(AssistantToolNames.DELETE_MONTHLY, "buscar_texto" to "Disney")),
    // Editar y borrar.
    EvalCase("en-h-edit-01", EvalFeature.EDIT, "The haircut was 17, not 15",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "haircut", "buscar_importe" to "15", "nuevo_importe" to "17"), optional = setOf("buscar_importe")),
    EvalCase("en-h-edit-02", EvalFeature.EDIT, "Move the Ikea purchase to Housing",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "Ikea", "nueva_categoria" to "Housing")),
    EvalCase("en-h-delete-01", EvalFeature.DELETE, "Get rid of Saturday's sushi",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "sushi", "buscar_fecha" to "2026-12-12")),
    EvalCase("en-h-delete-many-01", EvalFeature.DELETE_MANY, "Remove every expense from Thursday",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to "2026-12-10", "buscar_tipo" to "gasto")),
    // Categorías, saldo, límites y consultas.
    EvalCase("en-h-category-01", EvalFeature.CREATE_CATEGORY, "Set up a category for my dog",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Dog", "emoji" to "🐶"), accepted = mapOf("nombre" to setOf("My dog"))),
    EvalCase("en-h-balance-01", EvalFeature.ADJUST_BALANCE, "I've just checked and I actually have 640.15 euros",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "640.15")),
    EvalCase("en-h-limit-01", EvalFeature.LIMIT, "I don't want to spend more than 90 a month on eating out", limit("Eating out", "90")),
    EvalCase("en-h-limit-02", EvalFeature.LIMIT, "Get rid of the health limit", noLimit("Health")),
    EvalCase("en-h-limit-03", EvalFeature.LIMIT, "How much can I still spend on transport?", ask(QuestionMetric.LIMIT, "Transport")),
    EvalCase("en-h-ask-01", EvalFeature.ASK, "What did I spend on fuel last month?", ask(QuestionMetric.SPENT, "Fuel")),
    EvalCase("en-h-ask-02", EvalFeature.ASK, "What was my most expensive purchase this year?", ask(QuestionMetric.LARGEST)),
    EvalCase("en-h-ask-03", EvalFeature.ASK, "Where is all my money going?", ask(QuestionMetric.BY_CATEGORY)),
    // Llevan una cifra, pero no cuentan ningún gasto ni ingreso del usuario.
    EvalCase("en-h-nothing-01", EvalFeature.NOTHING, "Rent in my area is already at 900 euros", ASK),
    EvalCase("en-h-nothing-02", EvalFeature.NOTHING, "My cousin earns 1,800 a month", ASK),
    EvalCase("en-h-nothing-03", EvalFeature.NOTHING, "They told me the ticket is 25", ASK),
    EvalCase("en-h-nothing-04", EvalFeature.NOTHING, "Ana owes me 20 euros", ASK),
    EvalCase("en-h-nothing-05", EvalFeature.NOTHING, "I saw some boots for 70 euros", ASK),
    EvalCase("en-h-nothing-06", EvalFeature.NOTHING, "The electricity bill will be around 60", ASK),
    EvalCase("en-h-nothing-07", EvalFeature.NOTHING, "That shop gives you 10 euros if you sign up", ASK),
    EvalCase("en-h-nothing-08", EvalFeature.NOTHING, "I nearly ordered a 45 euro pizza oven", ASK),
    // Se parecen a las anteriores, pero sí son gastos o ingresos.
    EvalCase("en-h-yes-01", EvalFeature.EXPENSE, "Dinner came to 45 euros",
        movements(TODAY, mov("gasto", "45", "Eating out"))),
    EvalCase("en-h-yes-02", EvalFeature.EXPENSE, "The mechanic asked for 60 and I paid him",
        movements(TODAY, mov("gasto", "60", "Transport")), ignored = setOf("mov1.categoria")),
    EvalCase("en-h-yes-03", EvalFeature.EXPENSE, "I had to pay 25 for parking",
        movements(TODAY, mov("gasto", "25", "Transport"))),
    EvalCase("en-h-yes-04", EvalFeature.INCOME, "My grandma sent me 30 euros",
        movements(TODAY, mov("ingreso", "30", "Other")), ignored = setOf("mov1.categoria")),
    EvalCase("en-h-yes-05", EvalFeature.EXPENSE, "In the end I did buy the tickets, 45 euros",
        movements(TODAY, mov("gasto", "45", "Leisure")), accepted = anyOf("Transport")),
    // De los demás grupos.
    EvalCase("en-h-missing-01", EvalFeature.QUESTION, "I paid the rent", ASK),
    EvalCase("en-h-spoken-01", EvalFeature.SPOKEN, "so um yesterday I dropped like fifteen euros at the pub",
        movements(YESTERDAY, mov("gasto", "15", "Eating out")), accepted = anyOf("Leisure")),
    EvalCase("en-h-spoken-02", EvalFeature.SPOKEN, "seven ninety nine for a burger",
        movements(TODAY, mov("gasto", "7.99", "Eating out"))),
    EvalCase("en-h-amounts-01", EvalFeature.AMOUNTS, "Four yoghurts at 0.60 each",
        movements(TODAY, mov("gasto", "2.40", "Food"))),
    EvalCase("en-h-follow-01", EvalFeature.CONVERSATION, "no, it was 22", previous = listOf("Petrol 20 euros"), reference =
        movements(TODAY, mov("gasto", "22", "Fuel"))),
    EvalCase("en-h-follow-02", EvalFeature.CONVERSATION, "and in September?", previous = listOf("How much did I spend on food in October?"), reference =
        ask(QuestionMetric.SPENT, "Food")),
).map { it.copy(language = AssistantLanguage.ENGLISH) }
