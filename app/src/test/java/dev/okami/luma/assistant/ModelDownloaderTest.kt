package dev.okami.luma.assistant

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** La descarga del modelo solo instala el archivo exacto, reanuda y nunca se pasa de tamaño. */
class ModelDownloaderTest {
    private val body = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private var honorRange = true
    private var served: ByteArray = body
    private val ranges = mutableListOf<String?>()

    /** Servidor local que imita el CDN: admite `Range` salvo que el test lo desactive. */
    @Before fun setUp() {
        dir = Files.createTempDirectory("luma-download").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/model") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            ranges += range
            val start = range?.takeIf { honorRange }?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            val bytes = if (start != null) served.copyOfRange(start, served.size) else served
            exchange.sendResponseHeaders(if (start != null) 206 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    /** Cierra el servidor y borra los archivos temporales. */
    @After fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private val part get() = File(dir, "download.part")
    private val target get() = File(dir, "model.litertlm")

    /** Descargador contra el servidor local con el espacio libre indicado. */
    private fun downloader(free: Long = Long.MAX_VALUE, expected: Long = body.size.toLong(), hash: String = sha) =
        ModelDownloader("http://127.0.0.1:${server.address.port}/model", expected, hash, part, target) { free }

    /** La comprobación de la guía distingue un servidor que responde de uno inalcanzable. */
    @Test fun `host probe detects reachable and unreachable server`() = runTest {
        assertTrue(isModelHostReachable("http://127.0.0.1:${server.address.port}/model"))
        val port = server.address.port
        server.stop(0)
        assertFalse(isModelHostReachable("http://127.0.0.1:$port/model"))
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    }

    @Test fun `complete download is installed`() = runTest {
        var last = 0L
        assertEquals(DownloadResult.DONE, downloader().download { last = it })
        assertArrayEquals(body, target.readBytes())
        assertFalse(part.exists())
        assertEquals(body.size.toLong(), last)
    }

    @Test fun `partial download resumes with range`() = runTest {
        part.writeBytes(body.copyOfRange(0, 100_000))
        assertEquals(DownloadResult.DONE, downloader().download {})
        assertEquals("bytes=100000-", ranges.single())
        assertArrayEquals(body, target.readBytes())
    }

    @Test fun `server ignoring range restarts from zero`() = runTest {
        honorRange = false
        part.writeBytes(ByteArray(100_000))
        assertEquals(DownloadResult.DONE, downloader().download {})
        assertArrayEquals(body, target.readBytes())
    }

    @Test fun `wrong content is discarded`() = runTest {
        served = body.copyOf().also { it[10] = (it[10] + 1).toByte() }
        assertEquals(DownloadResult.CORRUPT, downloader().download {})
        assertFalse(target.exists())
        assertFalse(part.exists())
    }

    @Test fun `bigger response than expected fails`() = runTest {
        assertEquals(DownloadResult.FAILED, downloader(expected = 1_000).download {})
        assertFalse(target.exists())
    }

    @Test fun `no space means no request`() = runTest {
        assertEquals(DownloadResult.NO_SPACE, downloader(free = 1_000).download {})
        assertTrue(ranges.isEmpty())
    }
}
