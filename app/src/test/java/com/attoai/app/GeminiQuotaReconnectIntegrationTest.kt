package com.attoai.app

import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.ToolRegistry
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
 * End-to-end regression for the reported symptom: Free Tier key + Google Search → Gemini Live
 * closes with 1011, and the app must drop googleSearch and reconnect at once instead of waiting
 * out the 18 s connect timeout.
 *
 * Runs the real OkHttp client against a local WebSocket server (no device, no network).
 */
class GeminiQuotaReconnectIntegrationTest {

    private val quotaReason =
        "You exceeded your current quota, please check your plan and billing details."

    @Test
    fun quotaCloseReconnectsImmediatelyWithoutGoogleSearch() {
        FakeLiveServer(quotaReason).use { server ->
            val car = FakeCarAdapter()
            val agent = GeminiLiveAgent(
                toolRegistry = ToolRegistry(car),
                loadResumptionHandle = { null },
                saveResumptionHandle = { },
                currentSettings = { AppSettings(webSearchEnabled = true) },
                currentSnapshot = { car.snapshot.value },
                endpoint = "ws://127.0.0.1:${server.port}/ws"
            )

            val startedAt = System.currentTimeMillis()
            runBlocking {
                agent.connect("test-key", AppSettings(webSearchEnabled = true), car.snapshot.value)
            }
            val elapsedMs = System.currentTimeMillis() - startedAt

            assertTrue("session must be up after the automatic retry", agent.isConnected.value)
            assertTrue("retry took ${elapsedMs}ms — the 18s timeout bug is back", elapsedMs < 5_000)
            assertEquals("expected the original connect + one retry", 2, server.setupFrames.size)
            assertTrue(
                "first attempt must carry googleSearch",
                server.setupFrames[0].contains("googleSearch")
            )
            assertFalse(
                "retry must drop googleSearch",
                server.setupFrames[1].contains("googleSearch")
            )
            assertTrue(
                "retry must keep the function tools",
                server.setupFrames[1].contains("functionDeclarations")
            )
            agent.disconnect(clearResumption = true)
        }
    }

    /** Minimal RFC 6455 server: connection #1 closes with 1011, connection #2 completes setup. */
    private class FakeLiveServer(private val closeReason: String) : Closeable {

        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int = server.localPort
        val setupFrames: MutableList<String> = Collections.synchronizedList(mutableListOf())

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

            val setup = readTextFrame(input) ?: return
            setupFrames += setup

            if (index == 0) {
                writeCloseFrame(output, 1011, closeReason)
                Thread.sleep(100)
                socket.close()
            } else {
                writeTextFrame(output, """{"setupComplete":{}}""")
                Thread.sleep(1_500)
                socket.close()
            }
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
                    else -> Unit // ping/pong/continuation: ignore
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

        private fun writeCloseFrame(output: OutputStream, code: Int, reason: String) {
            val reasonBytes = reason.toByteArray(Charsets.UTF_8)
            val length = 2 + reasonBytes.size
            output.write(0x88)
            if (length < 126) {
                output.write(length)
            } else {
                output.write(126)
                output.write((length shr 8) and 0xFF)
                output.write(length and 0xFF)
            }
            output.write((code shr 8) and 0xFF)
            output.write(code and 0xFF)
            output.write(reasonBytes)
            output.flush()
        }

        companion object {
            private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        }
    }
}
