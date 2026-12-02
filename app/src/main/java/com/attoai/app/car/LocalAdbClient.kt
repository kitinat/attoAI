package com.attoai.app.car

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal pure-JVM ADB TCP client strictly restricted to loopback (`127.0.0.1`).
 *
 * Implements the documented Android ADB transport protocol (CNXN / AUTH / OPEN / OKAY / WRTE / CLSE).
 * Never connects to remote hosts and never bypasses Android's RSA debugging consent prompt.
 */
class LocalAdbClient private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: OutputStream
) : Closeable {

    private val nextLocalId = AtomicInteger(1)

    data class Frame(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray
    )

    sealed interface ConnectResult {
        data class Connected(val client: LocalAdbClient) : ConnectResult
        data class AdbNotListening(val detail: String) : ConnectResult
        data object AuthTimedOut : ConnectResult
        data class ProtocolError(val detail: String) : ConnectResult
    }

    /**
     * Executes a single `shell:<command>` stream over this authenticated ADB connection
     * and returns its UTF-8 stdout/stderr output.
     */
    internal fun runShell(command: String, readTimeoutMs: Int = 5_000): String {
        val localId = nextLocalId.getAndIncrement()
        socket.soTimeout = readTimeoutMs
        writeFrame(output, A_OPEN, localId, 0, "shell:$command\u0000".toByteArray(Charsets.UTF_8))

        val collected = ByteArrayOutputStream()
        var remoteId = -1
        while (true) {
            val frame = readFrame(input)
            when (frame.command) {
                A_OKAY -> {
                    if (frame.arg1 == localId && remoteId < 0) {
                        remoteId = frame.arg0
                    }
                }
                A_WRTE -> {
                    if (frame.arg1 == localId) {
                        if (remoteId < 0) remoteId = frame.arg0
                        if (frame.payload.isNotEmpty()) {
                            collected.write(frame.payload)
                        }
                        writeFrame(output, A_OKAY, localId, remoteId, EMPTY)
                    }
                }
                A_CLSE -> {
                    if (frame.arg1 == localId) {
                        val targetRemote = if (remoteId >= 0) remoteId else frame.arg0
                        runCatching { writeFrame(output, A_CLSE, localId, targetRemote, EMPTY) }
                        break
                    }
                }
                else -> {
                    // Ignore unrelated frames
                }
            }
        }
        return collected.toString("UTF-8")
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val DEFAULT_ADB_PORT = 5555

        const val A_CNXN = 0x4e584e43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257

        const val ADB_VERSION = 0x01000000
        const val MAX_DATA = 256 * 1024

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        private val EMPTY = ByteArray(0)

        fun connect(
            crypto: AdbCrypto,
            host: String = LOOPBACK_HOST,
            port: Int = DEFAULT_ADB_PORT,
            connectTimeoutMs: Int = 1_500,
            authWaitTimeoutMs: Int = 20_000
        ): ConnectResult {
            require(host == LOOPBACK_HOST) {
                "LocalAdbClient only allows loopback ($LOOPBACK_HOST), refused: $host"
            }

            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket.soTimeout = 5_000
                val input = DataInputStream(socket.getInputStream())
                val output = socket.getOutputStream()

                writeFrame(output, A_CNXN, ADB_VERSION, MAX_DATA, "host::\u0000".toByteArray(Charsets.UTF_8))

                var signatureSent = false
                var pubKeySent = false

                while (true) {
                    val frame = readFrame(input)
                    when (frame.command) {
                        A_CNXN -> {
                            return ConnectResult.Connected(LocalAdbClient(socket, input, output))
                        }
                        A_AUTH -> {
                            if (frame.arg0 != AUTH_TOKEN) {
                                socket.close()
                                return ConnectResult.ProtocolError("unexpected AUTH type ${frame.arg0}")
                            }
                            if (!signatureSent) {
                                signatureSent = true
                                val sig = crypto.signToken(frame.payload)
                                writeFrame(output, A_AUTH, AUTH_SIGNATURE, 0, sig)
                            } else if (!pubKeySent) {
                                pubKeySent = true
                                // User may need time to tap "Allow USB debugging?" on the car screen.
                                socket.soTimeout = authWaitTimeoutMs
                                writeFrame(output, A_AUTH, AUTH_RSAPUBLICKEY, 0, crypto.encodeAdbPublicKeyPayload())
                            } else {
                                socket.close()
                                return ConnectResult.ProtocolError("adbd rejected public key")
                            }
                        }
                        else -> {
                            socket.close()
                            return ConnectResult.ProtocolError("unexpected command 0x${frame.command.toString(16)}")
                        }
                    }
                }
            } catch (e: ConnectException) {
                runCatching { socket.close() }
                return ConnectResult.AdbNotListening(e.message ?: "connection refused")
            } catch (e: SocketTimeoutException) {
                runCatching { socket.close() }
                return ConnectResult.AuthTimedOut
            } catch (e: Exception) {
                runCatching { socket.close() }
                return ConnectResult.ProtocolError(e.message ?: e.javaClass.simpleName)
            }
        }

        internal fun checksum(data: ByteArray): Int {
            var sum = 0
            for (b in data) sum += (b.toInt() and 0xFF)
            return sum
        }

        internal fun writeFrame(output: OutputStream, command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
            val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            header.putInt(command)
            header.putInt(arg0)
            header.putInt(arg1)
            header.putInt(payload.size)
            header.putInt(checksum(payload))
            header.putInt(command xor -1)
            output.write(header.array())
            if (payload.isNotEmpty()) output.write(payload)
            output.flush()
        }

        internal fun readFrame(input: DataInputStream): Frame {
            val headerBytes = ByteArray(24)
            input.readFully(headerBytes)
            val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
            val command = header.int
            val arg0 = header.int
            val arg1 = header.int
            val length = header.int
            val crc = header.int
            val magic = header.int
            if (magic != (command xor -1)) {
                throw IllegalStateException("bad ADB magic for command 0x${command.toString(16)}")
            }
            if (length < 0 || length > 1024 * 1024) {
                throw IllegalStateException("invalid ADB payload length $length")
            }
            val payload = ByteArray(length)
            if (length > 0) input.readFully(payload)
            if (checksum(payload) != crc) {
                throw IllegalStateException("ADB payload checksum mismatch")
            }
            return Frame(command, arg0, arg1, payload)
        }
    }
}
