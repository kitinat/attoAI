package com.attoai.app.car

import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * "Is the bridge actually up, and does it accept our token?" — one read-only round trip.
 *
 * Sends `status` (a read-only op) with the token from [tokenPath]:
 * - socket refuses / times out            -> [Result.NotRunning]  (bridge not started yet)
 * - bridge answers `error: unauthorized`   -> [Result.TokenRejected]
 * - no token file on this device           -> [Result.MissingToken]
 * - `ok: true`                             -> [Result.Ready]
 *
 * Deliberately does not start the bridge: launching it needs `app_process` as uid 2000, which is a
 * separate decision (self-ADB) and is not part of this class.
 */
object BridgeProbe {

    const val HOST = "127.0.0.1"
    const val PORT = 47811

    sealed interface Result {
        data object Ready : Result
        data object NotRunning : Result
        data object MissingToken : Result
        data object TokenRejected : Result
        data class Unexpected(val detail: String) : Result
    }

    fun readTokenFile(path: String?): String? {
        val file = path?.trim().orEmpty().takeIf { it.isNotEmpty() }?.let { File(it) } ?: return null
        if (!file.isFile) return null
        return runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun probe(
        tokenPath: String?,
        host: String = HOST,
        port: Int = PORT,
        connectTimeoutMs: Int = 1_200,
        readTimeoutMs: Int = 1_500
    ): Result {
        val token = readTokenFile(tokenPath) ?: return Result.MissingToken
        val request = JSONObject().put("id", 1).put("op", "status").put("token", token)
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket.soTimeout = readTimeoutMs
                val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
                writer.write(request.toString() + "\n")
                writer.flush()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val line = reader.readLine() ?: return Result.Unexpected("empty_reply")
                val response = JSONObject(line)
                when {
                    response.optBoolean("ok", false) -> Result.Ready
                    response.optString("error") == BridgeValueMapper.CODE_UNAUTHORIZED ->
                        Result.TokenRejected
                    else -> Result.Unexpected(response.optString("error", "unknown_error"))
                }
            }
        } catch (e: SocketTimeoutException) {
            Result.NotRunning
        } catch (e: java.net.ConnectException) {
            Result.NotRunning
        } catch (e: java.net.SocketException) {
            Result.NotRunning
        } catch (e: Exception) {
            Result.Unexpected(e.message ?: e.javaClass.simpleName)
        }
    }
}
