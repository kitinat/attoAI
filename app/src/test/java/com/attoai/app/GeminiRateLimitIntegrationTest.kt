package com.attoai.app

import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AgentEvent
import com.attoai.app.core.AppSettings
import com.attoai.app.core.ToolRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections

/**
 * End-to-end proof that the agent *tells* the caller it is rate limited (and how long the wait
 * is) instead of going quiet, using the real OkHttp client against a local server.
 */
class GeminiRateLimitIntegrationTest {

    @Test
    fun http429EmitsRateLimitedWithServerHintThenRateLimitCleared() {
        RateLimitServer(mode = Mode.HTTP_429_THEN_OK, retryAfterHeader = "1").use { server ->
            val car = FakeCarAdapter()
            val agent = GeminiLiveAgent(
                toolRegistry = ToolRegistry(car),
                loadResumptionHandle = { null },
                saveResumptionHandle = { },
                currentSettings = { AppSettings(webSearchEnabled = true) },
                currentSnapshot = { car.snapshot.value },
                endpoint = "ws://127.0.0.1:${server.port}/ws"
            )
            val events = Collections.synchronizedList(mutableListOf<AgentEvent>())

            val elapsedMs = runBlocking {
                val collector = launch { agent.events.collect { events += it } }
                delay(300)
                val startedAt = System.currentTimeMillis()
                agent.connect("test-key", AppSettings(webSearchEnabled = true), car.snapshot.value)
                // give the collector a tick to drain the last events
                delay(300)
                collector.cancel()
                System.currentTimeMillis() - startedAt
            }

            val limited = events.filterIsInstance<AgentEvent.RateLimited>()
            assertEquals("must announce the wait exactly once", 1, limited.size)
            assertEquals(1_000L, limited.first().waitMs)
            assertEquals(1, limited.first().attempt)
            assertEquals(4, limited.first().maxAttempts)
            assertEquals("rate_limit", limited.first().kind)

            val cleared = events.filterIsInstance<AgentEvent.RateLimitCleared>()
            assertEquals(1, cleared.size)
            assertEquals(1_000L, cleared.first().waitMs)

            assertTrue("session must be up after the wait", agent.isConnected.value)
            assertTrue("the wait really happened (${elapsedMs}ms)", elapsedMs >= 900L)
            assertFalse(
                "no timeout error expected",
                events.filterIsInstance<AgentEvent.Error>().any { it.code == "timeout" }
            )
            agent.disconnect(clearResumption = true)
        }
    }

    @Test
    fun everyWaitIsAnnouncedNotJustTheFirst() {
        RateLimitServer(mode = Mode.HTTP_429_THEN_OK, retryAfterHeader = "1", failures = 2).use { server ->
            val car = FakeCarAdapter()
            val agent = GeminiLiveAgent(
                toolRegistry = ToolRegistry(car),
                loadResumptionHandle = { null },
                saveResumptionHandle = { },
                currentSettings = { AppSettings(webSearchEnabled = true) },
                currentSnapshot = { car.snapshot.value },
                endpoint = "ws://127.0.0.1:${server.port}/ws"
            )
            val events = Collections.synchronizedList(mutableListOf<AgentEvent>())

            runBlocking {
                val collector = launch { agent.events.collect { events += it } }
                delay(300)
                agent.connect("test-key", AppSettings(webSearchEnabled = true), car.snapshot.value)
                delay(300)
                collector.cancel()
            }

            val limited = events.filterIsInstance<AgentEvent.RateLimited>()
            assertEquals("both waits must be announced", 2, limited.size)
            assertEquals(listOf(1, 2), limited.map { it.attempt })
            assertTrue(limited.all { it.maxAttempts == 4 && it.kind == "rate_limit" })
            assertEquals(listOf(1_000L, 1_000L), limited.map { it.waitMs })
            assertEquals(2_000L, events.filterIsInstance<AgentEvent.RateLimitCleared>().single().waitMs)
            assertTrue(agent.isConnected.value)
            agent.disconnect(clearResumption = true)
        }
    }

    @Test
    fun plainSocketDropIsNotReportedAsRateLimit() {
        RateLimitServer(mode = Mode.DROP_WITHOUT_CLOSE_FRAME).use { server ->
            val car = FakeCarAdapter()
            val agent = GeminiLiveAgent(
                toolRegistry = ToolRegistry(car),
                loadResumptionHandle = { null },
                saveResumptionHandle = { },
                currentSettings = { AppSettings(webSearchEnabled = true) },
                currentSnapshot = { car.snapshot.value },
                endpoint = "ws://127.0.0.1:${server.port}/ws"
            )
            val events = Collections.synchronizedList(mutableListOf<AgentEvent>())

            runBlocking {
                val collector = launch { agent.events.collect { events += it } }
                delay(300)
                agent.connect("test-key", AppSettings(webSearchEnabled = true), car.snapshot.value)
                delay(300)
                collector.cancel()
            }

            assertTrue(
                "a dropped socket must not be reported as a rate limit",
                events.filterIsInstance<AgentEvent.RateLimited>().isEmpty()
            )
            assertTrue(events.filterIsInstance<AgentEvent.RateLimitCleared>().isEmpty())
            assertTrue(
                "an error must still be surfaced",
                events.filterIsInstance<AgentEvent.Error>().isNotEmpty()
            )
            agent.disconnect(clearResumption = false)
        }
    }

    private enum class Mode { HTTP_429_THEN_OK, DROP_WITHOUT_CLOSE_FRAME }

    /** Connection #1 answers HTTP 429 (or drops), connection #2 completes the WS setup. */
    private class RateLimitServer(
        private val mode: Mode,
        private val retryAfterHeader: String? = null,
        private val failures: Int = 1
    ) : Closeable {

        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int = server.localPort

        @Volatile private var running = true

        private val thread = Thread {
            var index = 0
            while (running) {
                val socket = try {
                    server.accept()
                } catch (e: Exception) {
                    return@Thread
                }
                try {
                    handle(socket, index++)
                } catch (e: Exception) {
                    runCatching { socket.close() }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun handle(socket: Socket, index: Int) {
            socket.soTimeout = 10_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val head = readHttpHead(input)
            val key = head.lineSequence()
                .firstOrNull { it.lowercase().startsWith("sec-websocket-key:") }
                ?.substringAfter(':')?.trim()
                ?: return

            if (mode == Mode.HTTP_429_THEN_OK && index < failures) {
                output.write(
                    ("HTTP/1.1 429 Too Many Requests\r\n" +
                        (retryAfterHeader?.let { "Retry-After: $it\r\n" } ?: "") +
                        "Content-Length: 0\r\n" +
                        "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                )
                output.flush()
                socket.close()
                return
            }

            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((key + WS_GUID).toByteArray(Charsets.US_ASCII))
            )
            output.write(
                ("HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII)
            )
            output.flush()

            readTextFrame(input) ?: return
            if (mode == Mode.DROP_WITHOUT_CLOSE_FRAME && index == 0) {
                socket.close()
                return
            }
            writeTextFrame(output, """{"setupComplete":{}}""")
            Thread.sleep(800)
            socket.close()
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            thread.interrupt()
        }

        private fun readHttpHead(input: InputStream): String {
            val sb = StringBuilder()
            while (!sb.endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b == -1) break
                sb.append(b.toChar())
            }
            return sb.toString()
        }

        private fun readExact(input: InputStream, size: Int): ByteArray {
            val buffer = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val read = input.read(buffer, offset, size - offset)
                if (read < 0) throw IllegalStateException("unexpected EOF")
                offset += read
            }
            return buffer
        }

        private fun readTextFrame(input: InputStream): String? {
            while (true) {
                val b0 = input.read()
                if (b0 == -1) return null
                val opcode = b0 and 0x0F
                val b1 = input.read()
                if (b1 == -1) return null
                val masked = (b1 and 0x80) != 0
                var length = (b1 and 0x7F).toLong()
                if (length == 126L) {
                    val ext = readExact(input, 2)
                    length = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
                } else if (length == 127L) {
                    val ext = readExact(input, 8)
                    length = 0
                    for (i in 0 until 8) length = (length shl 8) or (ext[i].toLong() and 0xFF)
                }
                val mask = if (masked) readExact(input, 4) else null
                val payload = readExact(input, length.toInt())
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    }
                }
                when (opcode) {
                    0x1 -> return String(payload, Charsets.UTF_8)
                    0x8 -> return null
                    else -> Unit
                }
            }
        }

        private fun writeTextFrame(output: OutputStream, text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            output.write(0x81)
            if (payload.size < 126) {
                output.write(payload.size)
            } else {
                output.write(126)
                output.write((payload.size shr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }
            output.write(payload)
            output.flush()
        }

        companion object {
            private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        }
    }
}
