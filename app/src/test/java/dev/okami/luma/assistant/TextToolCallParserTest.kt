package dev.okami.luma.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Llamadas escritas como texto XML (formato de LFM3) se reconstruyen sin interpretar importes. */
class TextToolCallParserTest {

    /** Listas JSON, booleanos y textos se leen con su tipo; los números siguen siendo texto. */
    @Test fun `reads xml tool calls with json and boolean parameters`() {
        val text = """
            </think><tool_call>
            <function=crear_movimientos>
            <parameter=fecha>
            2026-12-14
            </parameter>
            <parameter=movimientos>
            [{"tipo": "gasto", "importe": 12.50, "categoria": "Alimentación"}]
            </parameter>
            </function>
            </tool_call>
            <tool_call>
            <function=borrar_movimiento>
            <parameter=todos>
            true
            </parameter>
            </function>
            </tool_call>
        """.trimIndent()
        val calls = TextToolCallParser.parse(text)
        assertEquals(2, calls.size)
        assertEquals("crear_movimientos", calls[0].name)
        assertEquals("2026-12-14", calls[0].arguments["fecha"])
        assertEquals(listOf(mapOf("tipo" to "gasto", "importe" to "12.50", "categoria" to "Alimentación")), calls[0].arguments["movimientos"])
        assertEquals(true, calls[1].arguments["todos"])
    }

    /** Un texto normal o un JSON roto no inventan llamadas ni rompen. */
    @Test fun `plain text gives no calls and broken json stays text`() {
        assertTrue(TextToolCallParser.parse("¿Cuánto gastaste?").isEmpty())
        val call = TextToolCallParser.parse("<tool_call><function=x><parameter=a>[roto</parameter></function></tool_call>").single()
        assertEquals("[roto", call.arguments["a"])
    }
}
