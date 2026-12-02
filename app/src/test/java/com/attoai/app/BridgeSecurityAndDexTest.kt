package com.attoai.app

import com.attoai.app.car.BridgeDexInstaller
import com.attoai.app.car.BridgeProbe
import com.attoai.app.car.BridgeValueMapper
import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.CarErrorKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Offline coverage for the two hardening tasks:
 *  1. the bridge dex that ships in the APK is extracted only when its SHA-256 matches, and
 *  2. the bridge socket now needs a session token — a wrong/missing token must read as a token
 *     mismatch, not as a network failure.
 */
class BridgeSecurityAndDexTest {

    private val tempDirs = mutableListOf<File>()

    @After
    fun cleanup() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "bridge-test-${System.nanoTime()}")
            .also { it.mkdirs(); tempDirs += it }

    // ---------------------------------------------------------------- dex extraction

    @Test
    fun dexIsInstalledWhenShaMatchesAndReusedNextTime() {
        val dir = tempDir()
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        val sha = BridgeDexInstaller.sha256(bytes)

        val first = BridgeDexInstaller.install(bytes, dir, sha)
        assertTrue("expected Installed, got $first", first is BridgeDexInstaller.Result.Installed)

        val target = File(dir, "bridge/carbridge.dex")
        assertTrue(target.isFile)
        assertEquals(sha, BridgeDexInstaller.sha256(target))

        val second = BridgeDexInstaller.install(bytes, dir, sha)
        assertTrue("expected AlreadyPresent, got $second", second is BridgeDexInstaller.Result.AlreadyPresent)
    }

    @Test
    fun dexIsRejectedAndNothingIsWrittenWhenShaDiffers() {
        val dir = tempDir()
        val result = BridgeDexInstaller.install(ByteArray(64) { 7 }, dir, "deadbeefdeadbeef")
        assertTrue("expected ChecksumMismatch, got $result", result is BridgeDexInstaller.Result.ChecksumMismatch)
        assertFalse("a bad dex must never land on disk", File(dir, "bridge/carbridge.dex").exists())
    }

    @Test
    fun staleFileOnDiskIsReplaced() {
        val dir = tempDir()
        File(dir, "bridge").mkdirs()
        File(dir, "bridge/carbridge.dex").writeBytes(ByteArray(8) { 1 })

        val bytes = ByteArray(512) { (it % 97).toByte() }
        val sha = BridgeDexInstaller.sha256(bytes)
        val result = BridgeDexInstaller.install(bytes, dir, sha)
        assertTrue("expected Installed, got $result", result is BridgeDexInstaller.Result.Installed)
        assertEquals(sha, BridgeDexInstaller.sha256(File(dir, "bridge/carbridge.dex")))
    }

    @Test
    fun packagedAssetMatchesTheHardcodedSha() {
        val asset = File("src/main/assets/carbridge.dex")
        assertTrue("asset missing: ${asset.absolutePath}", asset.isFile)
        assertEquals(BridgeDexInstaller.EXPECTED_SHA256, BridgeDexInstaller.sha256(asset))
    }

    // ---------------------------------------------------------------- bridge probe

    @Test
    fun probeSaysNotRunningWhenNothingListens() {
        val port = ServerSocket(0).use { it.localPort }
        val token = File(tempDir(), "snowlite.token").apply { writeText("abc123") }
        val result = BridgeProbe.probe(
            token.path, port = port, connectTimeoutMs = 400, readTimeoutMs = 400
        )
        assertEquals(BridgeProbe.Result.NotRunning, result)
    }

    @Test
    fun probeSaysMissingTokenWhenFileIsAbsent() {
        val result = BridgeProbe.probe(File(tempDir(), "nope.token").path, port = 47811)
        assertEquals(BridgeProbe.Result.MissingToken, result)
    }

    @Test
    fun probeReadsTokenRejectionFromTheBridge() {
        FakeBridge { """{"id":1,"ok":false,"error":"unauthorized"}""" }.use { bridge ->
            val token = File(tempDir(), "snowlite.token").apply { writeText("wrong-token") }
            val result = BridgeProbe.probe(
                token.path, port = bridge.port, connectTimeoutMs = 800, readTimeoutMs = 800
            )
            assertEquals(BridgeProbe.Result.TokenRejected, result)
            assertTrue(bridge.lastRequest.orEmpty().contains("\"token\":\"wrong-token\""))
        }
    }

    @Test
    fun probeSaysReadyAndSendsTheToken() {
        FakeBridge { """{"id":1,"ok":true,"result":{"ac_on":false}}""" }.use { bridge ->
            val token = File(tempDir(), "snowlite.token").apply { writeText("s3cret-token") }
            val result = BridgeProbe.probe(
                token.path, port = bridge.port, connectTimeoutMs = 800, readTimeoutMs = 800
            )
            assertEquals(BridgeProbe.Result.Ready, result)
            assertTrue(bridge.lastRequest.orEmpty().contains("\"token\":\"s3cret-token\""))
        }
    }

    // ---------------------------------------------------------------- adapter contract

    @Test
    fun adapterSendsTokenOnEveryRequest() = runBlocking {
        FakeBridge { """{"id":1,"ok":true,"result":{"celsius":24}}""" }.use { bridge ->
            val seen = mutableListOf<String>()
            val adapter = SocketBridgeCarAdapter(
                port = bridge.port,
                connectTimeoutMs = 800,
                readTimeoutMs = 800,
                tokenProvider = { "run-token-1" }
            )
            adapter.setAcTemp(24)
            seen += bridge.requests.toList()
            assertTrue(seen.joinToString(), seen.all { it.contains("\"token\":\"run-token-1\"") })
        }
    }

    @Test
    fun unauthorizedCommandReadsAsTokenMismatchNotTransportError() = runBlocking {
        FakeBridge { """{"id":1,"ok":false,"error":"unauthorized"}""" }.use { bridge ->
            val adapter = SocketBridgeCarAdapter(
                port = bridge.port,
                connectTimeoutMs = 800,
                readTimeoutMs = 800,
                tokenProvider = { "stale-token" }
            )
            val result = adapter.setAcTemp(24)
            assertFalse(result.ok)
            assertEquals(BridgeValueMapper.CODE_UNAUTHORIZED, result.error)
            assertEquals(BridgeValueMapper.TOKEN_MISMATCH_MESSAGE, result.summary)
            assertEquals(CarErrorKind.REFUSED, result.errorKind)
            assertTrue(result.summary.contains("token"))
        }
    }

    @Test
    fun unauthorizedIsNotTreatedAsABydPermissionOrTransportProblem() {
        assertTrue(BridgeValueMapper.isUnauthorizedError("unauthorized"))
        assertTrue(BridgeValueMapper.isUnauthorizedError("UNAUTHORIZED"))
        assertFalse(BridgeValueMapper.isUnauthorizedError("connection refused"))
        assertFalse(BridgeValueMapper.isUnauthorizedError("timeout"))
        assertFalse(BridgeValueMapper.isPermissionError("unauthorized"))
        assertEquals(BridgeValueMapper.TOKEN_MISMATCH_MESSAGE, BridgeValueMapper.readableError("unauthorized"))
        assertNotNull(BridgeValueMapper.readableError("securityexception"))
    }

    /** Minimal bridge: answers each request line with [handler]'s output and records what it saw. */
    private class FakeBridge(private val handler: (String) -> String) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int = server.localPort
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val lastRequest: String? get() = requests.lastOrNull()

        private val thread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: return@Thread
                runCatching {
                    socket.use {
                        val line = BufferedReader(InputStreamReader(it.getInputStream(), Charsets.UTF_8))
                            .readLine() ?: return@use
                        requests += line
                        val writer = OutputStreamWriter(it.getOutputStream(), Charsets.UTF_8)
                        writer.write(handler(line) + "\n")
                        writer.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            runCatching { server.close() }
            thread.interrupt()
        }
    }
}
