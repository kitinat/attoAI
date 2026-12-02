package com.attoai.app.car

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import kotlin.concurrent.thread

class LocalAdbBridgeTest {

    @Test
    fun `AdbCrypto persists keypair, encodes 524-byte ADB pubkey, and signs 20-byte token`() {
        val dir = Files.createTempDirectory("adb-crypto-test").toFile()
        try {
            val first = AdbCrypto.loadOrCreate(dir)
            val second = AdbCrypto.loadOrCreate(dir)
            assertEquals(first.fingerprint(), second.fingerprint())

            val pubPayload = String(first.encodeAdbPublicKeyPayload(), Charsets.UTF_8)
            assertTrue(pubPayload.endsWith(" attoai@local\u0000"))
            val b64 = pubPayload.substringBefore(' ')
            val decoded = Base64.getDecoder().decode(b64)
            assertEquals(AdbCrypto.ADB_PUBKEY_STRUCT_BYTES, decoded.size)
            val words = ByteBuffer.wrap(decoded, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(64, words)

            val token = ByteArray(20) { (it + 1).toByte() }
            val sig = first.signToken(token)
            assertEquals(256, sig.size)

            // Verify raw PKCS#1 v1.5 decrypted DigestInfo matches SHA-1 prefix + token
            val verifier = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            verifier.init(Cipher.DECRYPT_MODE, first.keyPair.public)
            val decrypted = verifier.doFinal(sig)
            assertEquals(35, decrypted.size)
            assertArrayEquals(token, decrypted.copyOfRange(15, 35))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `LocalAdbClient refuses non-loopback host`() {
        val crypto = AdbCrypto.generate()
        try {
            LocalAdbClient.connect(crypto, host = "192.168.1.58", port = 5555)
            fail("Expected IllegalArgumentException for non-loopback host")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("127.0.0.1"))
        }
    }

    @Test
    fun `LocalAdbClient completes first-time pubkey auth and shell round trip`() {
        val commands = CopyOnWriteArrayList<String>()
        var sawPubKey = false
        val server = startFakeAdbServer(
            requirePubKey = true,
            onPubKey = { sawPubKey = true },
            onShell = { cmd ->
                commands.add(cmd)
                "hello-from-fake-adbd\n"
            }
        )
        try {
            val crypto = AdbCrypto.generate()
            val conn = LocalAdbClient.connect(crypto, port = server.localPort, authWaitTimeoutMs = 3_000)
            assertTrue("Expected Connected, got $conn", conn is LocalAdbClient.ConnectResult.Connected)
            (conn as LocalAdbClient.ConnectResult.Connected).client.use { adb ->
                val out = adb.runShell("echo ok")
                assertEquals("hello-from-fake-adbd\n", out)
            }
            assertTrue("Should have sent AUTH_RSAPUBLICKEY", sawPubKey)
            assertEquals(listOf("echo ok"), commands)
        } finally {
            server.close()
        }
    }

    @Test
    fun `BridgeAutoStarter refuses to start when dex is missing or SHA mismatches`() {
        val filesDir = Files.createTempDirectory("bridge-missing-dex").toFile()
        try {
            val missing = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                adbPort = 1,
                bridgePort = 1
            )
            assertTrue("Expected DexNotReady, got $missing", missing is BridgeAutoStarter.StartResult.DexNotReady)

            val dex = BridgeAutoStarter.installedDexFile(filesDir)
            dex.parentFile?.mkdirs()
            dex.writeBytes("tampered-bytes".toByteArray())
            val tampered = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                expectedDexSha256 = "0".repeat(64),
                adbPort = 1,
                bridgePort = 1
            )
            assertTrue("Expected DexNotReady on mismatch, got $tampered", tampered is BridgeAutoStarter.StartResult.DexNotReady)
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `BridgeAutoStarter stages verified dex, launches read-only bridge, syncs token, and probes ready`() {
        val filesDir = Files.createTempDirectory("bridge-autostart-ok").toFile()
        val expectedToken = "tok_0123456789abcdef0123456789abcdef"
        val commands = CopyOnWriteArrayList<String>()

        val fakeDexBytes = "verified-dex-payload".toByteArray()
        val expectedSha = BridgeDexInstaller.sha256(fakeDexBytes)

        val bridgeServer = startFakeBridgeServer(expectedToken)
        val adbServer = startFakeAdbServer(
            requirePubKey = false,
            onShell = { cmd ->
                commands.add(cmd)
                when {
                    cmd.startsWith("cat /data/local/tmp/snowlite.token") -> "$expectedToken\n"
                    // The device-side hash of the staged copy must match, or the start is refused.
                    cmd.startsWith("sha256sum") -> "$expectedSha  /data/local/tmp/carbridge.dex\n"
                    else -> ""
                }
            }
        )

        try {
            val installed = BridgeDexInstaller.install(fakeDexBytes, filesDir, expectedSha)
            assertTrue(installed is BridgeDexInstaller.Result.Installed)

            val result = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                mode = BridgeAutoStarter.LaunchMode.READ_ONLY,
                expectedDexSha256 = expectedSha,
                adbPort = adbServer.localPort,
                bridgePort = bridgeServer.localPort,
                tokenPollAttempts = 3,
                tokenPollDelayMs = 10L
            )
            assertTrue("Expected Started, got $result", result is BridgeAutoStarter.StartResult.Started)
            val started = result as BridgeAutoStarter.StartResult.Started
            assertEquals(BridgeAutoStarter.LaunchMode.READ_ONLY, started.mode)
            assertEquals(expectedToken, File(started.tokenFilePath).readText().trim())

            // Staging no longer copies from app-private storage (the shell user cannot read it):
            // it streams the dex as base64 chunks, proves it with sha256sum, then launches.
            assertTrue(commands.first().startsWith("rm -f /data/local/tmp/carbridge.dex"))
            val chunkUploads = commands.filter { it.contains("base64 -d") }
            assertTrue("Expected base64 chunk uploads, got ${commands.size} commands", chunkUploads.isNotEmpty())
            assertTrue(chunkUploads.first().contains(" > /data/local/tmp/carbridge.dex"))
            assertTrue(chunkUploads.drop(1).all { it.contains(" >> /data/local/tmp/carbridge.dex") })
            assertTrue(commands.none { it.startsWith("cp ") })
            assertTrue(commands.any { it.startsWith("sha256sum /data/local/tmp/carbridge.dex") })
            assertTrue(commands.any { it.contains("com.snowlite.bridge.Main --s1-read-only") })
            assertTrue(commands.last().startsWith("cat /data/local/tmp/snowlite.token"))

            // Subsequent call detects already running without touching ADB again
            val commandsAfterStart = commands.size
            val second = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                expectedDexSha256 = expectedSha,
                adbPort = adbServer.localPort,
                bridgePort = bridgeServer.localPort
            )
            assertEquals(BridgeAutoStarter.StartResult.AlreadyRunning, second)
            assertEquals("an already-running bridge must not touch ADB again", commandsAfterStart, commands.size)
        } finally {
            adbServer.close()
            bridgeServer.close()
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `BridgeAutoStarter refuses to launch when the device hash of the staged dex differs`() {
        val filesDir = Files.createTempDirectory("bridge-stage-mismatch").toFile()
        val commands = CopyOnWriteArrayList<String>()
        val fakeDexBytes = "dex-bytes-that-will-not-match".toByteArray()
        val expectedSha = BridgeDexInstaller.sha256(fakeDexBytes)
        val adbServer = startFakeAdbServer(
            requirePubKey = false,
            onShell = { cmd ->
                commands.add(cmd)
                if (cmd.startsWith("sha256sum")) {
                    "deadbeef".repeat(8) + "  /data/local/tmp/carbridge.dex\n"
                } else {
                    ""
                }
            }
        )
        try {
            BridgeDexInstaller.install(fakeDexBytes, filesDir, expectedSha)
            val res = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                expectedDexSha256 = expectedSha,
                adbPort = adbServer.localPort,
                bridgePort = 1,
                tokenPollAttempts = 1,
                tokenPollDelayMs = 0L
            )
            assertTrue("Expected Failed on hash mismatch, got $res", res is BridgeAutoStarter.StartResult.Failed)
            assertTrue(
                "The reason must name the upload step: ${(res as BridgeAutoStarter.StartResult.Failed).reason}",
                res.reason.contains("SHA-256 ไม่ตรงหลังอัปโหลด")
            )
            // Nothing may be launched, and the broken copy is removed.
            assertTrue(commands.none { it.contains("com.snowlite.bridge.Main") })
            assertTrue(commands.last().startsWith("rm -f /data/local/tmp/carbridge.dex"))
        } finally {
            adbServer.close()
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `BridgeAutoStarter stopBridge sends only kill-switch stop file command`() {
        val filesDir = Files.createTempDirectory("bridge-stop-test").toFile()
        val commands = CopyOnWriteArrayList<String>()
        val adbServer = startFakeAdbServer(
            requirePubKey = false,
            onShell = { cmd ->
                commands.add(cmd)
                ""
            }
        )
        try {
            val stop = BridgeAutoStarter.stopBridge(filesDir, adbPort = adbServer.localPort)
            assertEquals(BridgeAutoStarter.StopResult.Stopped, stop)
            assertEquals(listOf("touch /data/local/tmp/snowlite.stop"), commands)
        } finally {
            adbServer.close()
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `BridgeAutoStarter reports AdbUnavailable when ADB port is closed`() {
        val filesDir = Files.createTempDirectory("bridge-adb-closed").toFile()
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            val fakeDexBytes = "verified-dex-payload".toByteArray()
            val expectedSha = BridgeDexInstaller.sha256(fakeDexBytes)
            BridgeDexInstaller.install(fakeDexBytes, filesDir, expectedSha)

            val res = BridgeAutoStarter.startIfNeeded(
                filesDir = filesDir,
                expectedDexSha256 = expectedSha,
                adbPort = closedPort,
                bridgePort = closedPort
            )
            assertTrue("Expected AdbUnavailable, got $res", res is BridgeAutoStarter.StartResult.AdbUnavailable)
        } finally {
            filesDir.deleteRecursively()
        }
    }

    private fun startFakeAdbServer(
        requirePubKey: Boolean,
        onPubKey: () -> Unit = {},
        onShell: (String) -> String
    ): ServerSocket {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val input = DataInputStream(s.getInputStream())
                        val output = s.getOutputStream()
                        val cnxn = LocalAdbClient.readFrame(input)
                        if (cnxn.command != LocalAdbClient.A_CNXN) return@use

                        val token = ByteArray(20) { (0x41 + it).toByte() }
                        LocalAdbClient.writeFrame(output, LocalAdbClient.A_AUTH, LocalAdbClient.AUTH_TOKEN, 0, token)
                        val sigFrame = LocalAdbClient.readFrame(input)
                        if (sigFrame.command != LocalAdbClient.A_AUTH || sigFrame.arg0 != LocalAdbClient.AUTH_SIGNATURE) return@use

                        if (requirePubKey) {
                            LocalAdbClient.writeFrame(output, LocalAdbClient.A_AUTH, LocalAdbClient.AUTH_TOKEN, 0, token)
                            val pubFrame = LocalAdbClient.readFrame(input)
                            if (pubFrame.command != LocalAdbClient.A_AUTH || pubFrame.arg0 != LocalAdbClient.AUTH_RSAPUBLICKEY) return@use
                            onPubKey()
                        }

                        LocalAdbClient.writeFrame(
                            output,
                            LocalAdbClient.A_CNXN,
                            LocalAdbClient.ADB_VERSION,
                            LocalAdbClient.MAX_DATA,
                            "device::ro.product.name=byd\u0000".toByteArray(Charsets.UTF_8)
                        )

                        var remoteSeq = 100
                        while (true) {
                            val frame = runCatching { LocalAdbClient.readFrame(input) }.getOrNull() ?: break
                            if (frame.command == LocalAdbClient.A_OPEN) {
                                val localId = frame.arg0
                                val remoteId = remoteSeq++
                                val dest = String(frame.payload, Charsets.UTF_8).trimEnd('\u0000')
                                val cmd = dest.removePrefix("shell:")
                                LocalAdbClient.writeFrame(output, LocalAdbClient.A_OKAY, remoteId, localId, ByteArray(0))
                                val reply = onShell(cmd).toByteArray(Charsets.UTF_8)
                                if (reply.isNotEmpty()) {
                                    LocalAdbClient.writeFrame(output, LocalAdbClient.A_WRTE, remoteId, localId, reply)
                                    LocalAdbClient.readFrame(input) // OKAY ack
                                }
                                LocalAdbClient.writeFrame(output, LocalAdbClient.A_CLSE, remoteId, localId, ByteArray(0))
                                runCatching { LocalAdbClient.readFrame(input) } // CLSE ack
                            }
                        }
                    }
                }
            }
        }
        return server
    }

    private fun startFakeBridgeServer(expectedToken: String): ServerSocket {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                        val writer = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                        val line = reader.readLine() ?: return@use
                        val ok = line.contains(expectedToken)
                        if (ok) {
                            writer.write("{\"id\":1,\"ok\":true,\"result\":{\"ac_on\":false}}\n")
                        } else {
                            writer.write("{\"id\":1,\"ok\":false,\"error\":\"unauthorized\"}\n")
                        }
                        writer.flush()
                    }
                }
            }
        }
        return server
    }
}
