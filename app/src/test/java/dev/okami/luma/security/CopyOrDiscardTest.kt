package dev.okami.luma.security

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CopyOrDiscardTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bytes = ByteArray(100_000) { it.toByte() }
    private val discards = mutableListOf<Boolean>()

    /** Copia ficticia en espera con el contenido indicado. */
    private fun source(content: ByteArray = bytes): File = folder.newFile().apply { writeBytes(content) }

    @Test
    /** Una copia escrita entera se conserva tal cual y no se descarta. */
    fun completeCopyIsKept() {
        val target = ByteArrayOutputStream()

        assertTrue(copyOrDiscard(source(), { target }, discards::add))

        assertArrayEquals(bytes, target.toByteArray())
        assertTrue(discards.isEmpty())
    }

    @Test
    /** Sin copia que guardar, o con una vacía, el destino ni se abre: así no se vacía un archivo anterior. */
    fun missingOrEmptySourceNeverOpensTheTarget() {
        var opened = 0
        val open = { opened++; ByteArrayOutputStream() }

        assertFalse(copyOrDiscard(File(folder.root, "no-existe"), open, discards::add))
        assertFalse(copyOrDiscard(source(ByteArray(0)), open, discards::add))

        assertEquals(0, opened)
        assertEquals(listOf(false, false), discards)
    }

    @Test
    /** Si el proveedor no abre el documento, se avisa de que no llegó a tocarse. */
    fun unopenedTargetIsReportedAsUntouched() {
        assertFalse(copyOrDiscard(source(), { null }, discards::add))
        assertFalse(copyOrDiscard(source(), { throw IOException("ficticio") }, discards::add))

        assertEquals(listOf(false, false), discards)
    }

    @Test
    /** Un fallo a mitad de la escritura o al cerrar descarta el archivo incompleto. */
    fun failedWriteOrCloseDiscardsTheTarget() {
        assertFalse(copyOrDiscard(source(), { FailingStream(failOnClose = false) }, discards::add))
        assertFalse(copyOrDiscard(source(), { FailingStream(failOnClose = true) }, discards::add))

        assertEquals(listOf(true, true), discards)
    }

    @Test
    /** Que el proveedor tampoco deje borrar no convierte el fallo en éxito ni cierra la app. */
    fun failedDiscardStillReportsFailure() {
        assertFalse(copyOrDiscard(source(), { FailingStream(failOnClose = false) }) { throw SecurityException("ficticio") })
    }

    /** Destino sin espacio: falla al escribir o al cerrar. */
    private class FailingStream(private val failOnClose: Boolean) : OutputStream() {
        /** Falla en la primera escritura salvo que el fallo sea al cerrar. */
        override fun write(b: Int) { if (!failOnClose) throw IOException("ficticio") }
        /** Falla al cerrar, como un proveedor que confirma tarde la falta de espacio. */
        override fun close() { if (failOnClose) throw IOException("ficticio") }
    }
}
