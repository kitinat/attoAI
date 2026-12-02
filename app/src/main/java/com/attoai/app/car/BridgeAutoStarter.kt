package com.attoai.app.car

import android.util.Log
import java.io.File
import java.util.Base64

/**
 * Allowlist-only local ADB bridge lifecycle manager (self-ADB).
 *
 * Security & safety invariants:
 * - Connects strictly to `127.0.0.1` (loopback only).
 * - Never exposes arbitrary shell command execution: only fixed, hardcoded bridge commands.
 * - Verifies `carbridge.dex` SHA-256 against [BridgeDexInstaller.EXPECTED_SHA256] before staging.
 * - Defaults to [LaunchMode.READ_ONLY] (`--s1-read-only`) until write testing is approved.
 * - Reads the bridge's `0600` session token over the authenticated ADB channel and stores it in
 *   app-private `<filesDir>/bridge/session.token` (mode 0600, never logged).
 */
object BridgeAutoStarter {

    private const val TAG = "BridgeStart"

    const val SESSION_TOKEN_FILE = "session.token"
    private const val REMOTE_DEX_PATH = "/data/local/tmp/carbridge.dex"
    private const val REMOTE_TOKEN_PATH = "/data/local/tmp/snowlite.token"
    private const val REMOTE_STOP_PATH = "/data/local/tmp/snowlite.stop"
    private const val REMOTE_LOG_PATH = "/data/local/tmp/snowlite.log"

    private val SAFE_PATH_REGEX = Regex("^([A-Za-z]:)?/[A-Za-z0-9._/-]+$")
    private val VALID_TOKEN_REGEX = Regex("^[A-Za-z0-9_=-]{16,128}$")

    enum class LaunchMode(val cliFlag: String, val thaiLabel: String) {
        READ_ONLY("--s1-read-only", "อ่านอย่างเดียว (Read-Only)"),
        UI_ONLY("--s1-ui", "เปิดหน้าจอเท่านั้น (UI-Only)"),
        NORMAL("--normal", "ปกติ (อ่าน+เขียน)")
    }

    sealed interface StartResult {
        data object AlreadyRunning : StartResult
        data class Started(val tokenFilePath: String, val mode: LaunchMode) : StartResult
        data class DexNotReady(val reason: String) : StartResult
        data class AdbUnavailable(val detail: String) : StartResult
        data class AwaitingAdbApproval(val keyFingerprint: String) : StartResult
        data class Failed(val reason: String) : StartResult
    }

    sealed interface StopResult {
        data object Stopped : StopResult
        data class AdbUnavailable(val detail: String) : StopResult
        data class Failed(val reason: String) : StopResult
    }

    fun sessionTokenFile(filesDir: File): File =
        File(File(filesDir, BridgeDexInstaller.DIR_NAME), SESSION_TOKEN_FILE)

    fun installedDexFile(filesDir: File): File =
        File(File(filesDir, BridgeDexInstaller.DIR_NAME), BridgeDexInstaller.ASSET_NAME)

    /**
     * Resolves the best available token file path: prefers app-private `session.token`
     * written by [startIfNeeded], falling back to the user-configured [configuredTokenPath].
     */
    fun resolveToken(filesDir: File, configuredTokenPath: String?): String? =
        BridgeProbe.readTokenFile(sessionTokenFile(filesDir).absolutePath)
            ?: BridgeProbe.readTokenFile(configuredTokenPath)

    fun startIfNeeded(
        filesDir: File,
        configuredTokenPath: String? = null,
        mode: LaunchMode = LaunchMode.READ_ONLY,
        expectedDexSha256: String = BridgeDexInstaller.EXPECTED_SHA256,
        adbPort: Int = LocalAdbClient.DEFAULT_ADB_PORT,
        bridgePort: Int = BridgeProbe.PORT,
        authWaitTimeoutMs: Int = 20_000,
        tokenPollAttempts: Int = 24,
        tokenPollDelayMs: Long = 250L
    ): StartResult {
        val localTokenFile = sessionTokenFile(filesDir)
        val probeTokenPath = if (localTokenFile.isFile) localTokenFile.absolutePath else configuredTokenPath
        Log.i(TAG, "start: mode=$mode adbPort=$adbPort bridgePort=$bridgePort tokenFile=${localTokenFile.isFile}")
        if (BridgeProbe.probe(probeTokenPath, port = bridgePort) == BridgeProbe.Result.Ready) {
            Log.i(TAG, "already running (probe=Ready)")
            return StartResult.AlreadyRunning
        }

        val dexFile = installedDexFile(filesDir)
        if (!dexFile.isFile) {
            return StartResult.DexNotReady("ไม่พบไฟล์ ${BridgeDexInstaller.ASSET_NAME} ที่ติดตั้งไว้ในแอป")
        }
        val actualSha = BridgeDexInstaller.sha256(dexFile)
        if (actualSha == null || !actualSha.equals(expectedDexSha256.trim(), ignoreCase = true)) {
            Log.w(TAG, "dex sha mismatch: actual=$actualSha expected=$expectedDexSha256")
            return StartResult.DexNotReady("SHA-256 ของ ${BridgeDexInstaller.ASSET_NAME} ไม่ตรงตามที่กำหนด")
        }

        val dexPath = dexFile.absolutePath.replace('\\', '/')
        if (!SAFE_PATH_REGEX.matches(dexPath)) {
            return StartResult.DexNotReady("พาธของไฟล์ dex มีอักขระที่ไม่ปลอดภัย")
        }

        val keyDir = File(filesDir, BridgeDexInstaller.DIR_NAME)
        val crypto = try {
            AdbCrypto.loadOrCreate(keyDir)
        } catch (e: Exception) {
            return StartResult.Failed("สร้างคีย์ ADB ไม่สำเร็จ: ${e.message}")
        }

        return when (val conn = LocalAdbClient.connect(
            crypto = crypto,
            host = LocalAdbClient.LOOPBACK_HOST,
            port = adbPort,
            authWaitTimeoutMs = authWaitTimeoutMs
        )) {
            is LocalAdbClient.ConnectResult.AdbNotListening -> {
                Log.w(TAG, "adbd not listening on loopback: ${conn.detail}")
                StartResult.AdbUnavailable("ADB debugging ปิดอยู่ (${conn.detail})")
            }
            LocalAdbClient.ConnectResult.AuthTimedOut -> {
                Log.w(TAG, "adbd auth timed out (RSA prompt pending?)")
                StartResult.AwaitingAdbApproval(crypto.fingerprint())
            }
            is LocalAdbClient.ConnectResult.ProtocolError -> {
                Log.w(TAG, "adb protocol error: ${conn.detail}")
                StartResult.Failed("เชื่อมต่อ ADB ไม่สำเร็จ: ${conn.detail}")
            }
            is LocalAdbClient.ConnectResult.Connected -> {
                conn.client.use { adb ->
                    launchAndSyncToken(
                        adb = adb,
                        dexPath = dexPath,
                        mode = mode,
                        localTokenFile = localTokenFile,
                        bridgePort = bridgePort,
                        tokenPollAttempts = tokenPollAttempts,
                        tokenPollDelayMs = tokenPollDelayMs
                    )
                }
            }
        }
    }

    fun stopBridge(
        filesDir: File,
        adbPort: Int = LocalAdbClient.DEFAULT_ADB_PORT,
        authWaitTimeoutMs: Int = 5_000
    ): StopResult {
        val keyDir = File(filesDir, BridgeDexInstaller.DIR_NAME)
        val crypto = runCatching { AdbCrypto.loadOrCreate(keyDir) }.getOrElse {
            return StopResult.Failed("โหลดคีย์ ADB ไม่สำเร็จ: ${it.message}")
        }
        return when (val conn = LocalAdbClient.connect(
            crypto = crypto,
            host = LocalAdbClient.LOOPBACK_HOST,
            port = adbPort,
            authWaitTimeoutMs = authWaitTimeoutMs
        )) {
            is LocalAdbClient.ConnectResult.AdbNotListening -> StopResult.AdbUnavailable(conn.detail)
            LocalAdbClient.ConnectResult.AuthTimedOut -> StopResult.Failed("รออนุมัติ ADB หมดเวลา")
            is LocalAdbClient.ConnectResult.ProtocolError -> StopResult.Failed(conn.detail)
            is LocalAdbClient.ConnectResult.Connected -> {
                conn.client.use { adb ->
                    runCatching { adb.runShell("touch $REMOTE_STOP_PATH") }
                        .fold(
                            onSuccess = { StopResult.Stopped },
                            onFailure = { StopResult.Failed(it.message ?: it.javaClass.simpleName) }
                        )
                }
            }
        }
    }

    private fun launchAndSyncToken(
        adb: LocalAdbClient,
        dexPath: String,
        mode: LaunchMode,
        localTokenFile: File,
        bridgePort: Int,
        tokenPollAttempts: Int,
        tokenPollDelayMs: Long
    ): StartResult {
        return try {
            // 1. Stage the verified dex over the ADB shell channel itself.
            //    `cp <filesDir>/...` cannot work: the shell user (uid 2000) cannot read app-private
            //    storage (uid 10080, mode 0700), so the copy silently failed and the bridge started
            //    from a stale /data/local/tmp/carbridge.dex (or not at all) with no token to sync.
            stageDexOverShell(adb, File(dexPath))?.let { reason ->
                return StartResult.Failed("อัปโหลด ${BridgeDexInstaller.ASSET_NAME} ไปที่รถไม่สำเร็จ: $reason")
            }

            // 2. Start the bridge fully detached.
            //    `&` binds to the whole `&&` list, so a single chained command ran *everything* in the
            //    background and adbd reaped the group when the app closed its transport — the log file
            //    was never even created. Pre-steps now run synchronously; only app_process is detached
            //    (subshell + setsid) so it survives the closed ADB stream.
            adb.runShell("rm -f $REMOTE_STOP_PATH $REMOTE_TOKEN_PATH")
            adb.runShell(": > $REMOTE_LOG_PATH")
            val launchCmd = "( setsid sh -c 'CLASSPATH=$REMOTE_DEX_PATH app_process / com.snowlite.bridge.Main " +
                "${mode.cliFlag} --token-file=$REMOTE_TOKEN_PATH >>$REMOTE_LOG_PATH 2>&1' " +
                "</dev/null >/dev/null 2>&1 & ) ; sleep 2 ; cat $REMOTE_LOG_PATH 2>/dev/null | head -3"
            val launchOut = adb.runShell(launchCmd).trim()
            Log.i(TAG, "launch output: ${launchOut.take(200).ifBlank { "<empty>" }}")

            // 3. Poll for the freshly generated session token over the authenticated ADB channel
            var token: String? = null
            for (attempt in 0 until tokenPollAttempts) {
                val raw = adb.runShell("cat $REMOTE_TOKEN_PATH 2>/dev/null").trim()
                if (VALID_TOKEN_REGEX.matches(raw)) {
                    token = raw
                    break
                }
                if (attempt + 1 < tokenPollAttempts && tokenPollDelayMs > 0) {
                    Thread.sleep(tokenPollDelayMs)
                }
            }
            if (token == null) {
                val logTail = adb.runShell("tail -n 5 $REMOTE_LOG_PATH 2>/dev/null").trim()
                val why = logTail.ifBlank { "ไม่มีไฟล์ log" }
                return StartResult.Failed("Bridge ไม่ได้สร้าง session token — log ล่าสุด: $why")
            }

            // 4. Persist token into app-private 0600 file (never logged)
            localTokenFile.parentFile?.mkdirs()
            localTokenFile.writeText(token, Charsets.UTF_8)
            localTokenFile.setReadable(false, false)
            localTokenFile.setReadable(true, true)
            localTokenFile.setWritable(false, false)
            localTokenFile.setWritable(true, true)

            // 5. Verify live socket accepts our token
            when (val probe = BridgeProbe.probe(localTokenFile.absolutePath, port = bridgePort)) {
                BridgeProbe.Result.Ready -> StartResult.Started(localTokenFile.absolutePath, mode)
                else -> StartResult.Failed("สตาร์ท Bridge แล้วแต่ตรวจสอบไม่ผ่าน ($probe)")
            }
        } catch (e: Exception) {
            StartResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Raw bytes per `echo | base64 -d` call: 3 KiB keeps each shell command comfortably small. */
    private const val STAGE_CHUNK_BYTES = 3 * 1024

    /**
     * Copies the verified dex to `/data/local/tmp/carbridge.dex` through the authenticated shell
     * channel, in base64 chunks, then proves the copy byte-for-byte with `sha256sum` on the device.
     * Returns null on success or a human reason on failure — never leaves a half-written dex behind
     * without saying so.
     */
    private fun stageDexOverShell(adb: LocalAdbClient, dexFile: File): String? {
        val bytes = runCatching { dexFile.readBytes() }.getOrElse {
            return "อ่านไฟล์ในแอปไม่ได้ (${it.message ?: it.javaClass.simpleName})"
        }
        if (bytes.isEmpty()) return "ไฟล์ dex ว่าง"

        adb.runShell("rm -f $REMOTE_DEX_PATH")
        var offset = 0
        var truncate = true
        while (offset < bytes.size) {
            val end = minOf(offset + STAGE_CHUNK_BYTES, bytes.size)
            val chunk = bytes.copyOfRange(offset, end)
            val encoded = Base64.getEncoder().encodeToString(chunk)
            val redirect = if (truncate) ">" else ">>"
            val out = adb.runShell("echo '$encoded' | base64 -d $redirect $REMOTE_DEX_PATH 2>&1")
            if (out.isNotBlank()) {
                // `base64` missing on this ROM, no space in /data/local/tmp, …
                return "คำสั่ง base64 ล้มเหลว: ${out.trim().take(120)}"
            }
            truncate = false
            offset = end
        }

        val shaOut = adb.runShell("sha256sum $REMOTE_DEX_PATH 2>&1").trim()
        val staged = shaOut.split(Regex("\\s+")).firstOrNull()?.lowercase()
        if (staged == null || !staged.matches(Regex("[0-9a-f]{64}"))) {
            return "ตรวจไฟล์ที่อัปโหลดไม่ได้: ${shaOut.take(120)}"
        }
        val expected = BridgeDexInstaller.sha256(bytes)
        if (expected == null || !staged.equals(expected, ignoreCase = true)) {
            adb.runShell("rm -f $REMOTE_DEX_PATH")
            return "SHA-256 ไม่ตรงหลังอัปโหลด (รถได้ ${staged.take(12)}…)"
        }
        return null
    }
}
