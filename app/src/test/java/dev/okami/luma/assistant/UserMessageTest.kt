package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que Luma lee del mensaje sin el modelo: importes, fechas, sentido y nombre. */
class UserMessageTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(Category("default-home", "Vivienda", "🏠", true), Category("default-eating-out", "Comer fuera", "🍽️", true))

    /** Fechas, plazos, horas, porcentajes y cantidades no son importes. */
    @Test fun `amounts are told apart from other numbers`() {
        mapOf(
            "12 de pan" to listOf("12"), "pan 1,20, fruta 4,75" to listOf("1,20", "4,75"), "1.250,50 € de alquiler" to listOf("1250,50"),
            "el día 3 pagué 60" to listOf("60"), "35 euros el 10 de cada mes" to listOf("35"), "el 3 de diciembre, 20" to listOf("20"),
            "hace 3 días gasté 8" to listOf("8"), "a las 20:30 cené por 15" to listOf("15"), "un 21% de 100 euros" to listOf("100"),
            "2 entradas a 9 euros" to listOf("9"), "veinte euros de pan" to listOf("20"), "mil doscientos euros" to listOf("1200"),
            "gasté 20 ayer" to listOf("20"), "apunta lo del cine" to emptyList(), "compré una camiseta" to emptyList(),
        ).forEach { (text, expected) -> assertEquals(text, expected, message(text).amounts.map { it.text }) }
        assertTrue(message("tengo -45,20 euros").amounts.single().negative)
    }

    /** Cada expresión da un solo día, nunca futuro. */
    @Test fun `dates are read from the sentence`() {
        mapOf(
            "ayer" to "2026-12-13", "antes de ayer" to "2026-12-12", "hace dos días" to "2026-12-12", "hace una semana" to "2026-12-07",
            "el sábado" to "2026-12-12", "el lunes" to "2026-12-07", "el día 20" to "2026-11-20", "el 3 de marzo" to "2026-03-03",
            "el 25 de diciembre" to "2025-12-25",
        ).forEach { (text, expected) -> assertEquals(text, listOf(LocalDate.parse(expected)), message(text).dates.map { it.date }) }
        assertTrue(message("el 31 de febrero").dates.isEmpty())
        assertTrue(message("la semana pasada").widerPeriod)
        assertFalse(message("el 3 de marzo").widerPeriod)
    }

    /** «Me ha cobrado» es un gasto y «me han pagado», un ingreso. */
    @Test fun `who pays whom`() {
        listOf("me ha cobrado 20", "pagué 20", "he devuelto 20 a Ana", "me costó 20").forEach { assertEquals(it, TransactionType.EXPENSE, message(it).flowIn()) }
        listOf("me han pagado 20", "cobré 20", "Ana me ha devuelto 20", "vendí la bici por 20", "la nómina, 20").forEach { assertEquals(it, TransactionType.INCOME, message(it).flowIn()) }
        assertNull(message("20 de pan").flowIn())
    }

    /** El nombre conserva las letras originales y no incluye la petición. */
    @Test fun `name of what was bought`() {
        assertEquals("Billete de tren", message("Apúntame 30 del Billete de tren de ayer").nameIn())
        assertEquals("camiseta", message("elimíname lo de la camiseta").nameIn())
        assertNull(message("bórrame los gastos de hoy").nameIn())
    }

    /** Las pistas de categoría exigen acuerdo y que la categoría siga existiendo. */
    @Test fun `category hints`() {
        assertEquals("default-home", message("la luz").hintIn())
        assertEquals("default-eating-out", message("dos cafés").hintIn())
        assertNull(message("un café y la luz").hintIn())
        assertNull(message("gasolina").hintIn())
    }

    /** El límite del que se acaba de hablar se puede cambiar o quitar con un pronombre. */
    @Test fun `limit follow up`() {
        listOf("súbelo a 300", "No, mejor 300", "vale, ponlo en 300 euros").forEach { assertEquals(it, ParsedRequest.SetLimit("x", "300"), LimitFollowUp.find(it, "x")) }
        assertEquals(ParsedRequest.RemoveLimit("x"), LimitFollowUp.find("Quítalo", "x"))
        listOf("súbelo a 300 y apunta 5 de café", "300 de alquiler", "quita el café de ayer", "súbelo").forEach { assertNull(it, LimitFollowUp.find(it, "x")) }
    }

    /** Mensaje con las categorías del test. */
    private fun message(text: String) = UserMessage(text, today, categories)
}
