package com.attoai.app.agent

import com.attoai.app.core.RateLimitPolicy
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebSocket listener for the Gemini Live session.
 *
 * OkHttp semantics (verified against 4.12.0 with a local server that sends a 1011 close frame):
 * - `onClosing()` fires when the SERVER starts the close handshake.
 * - `onClosed()` fires ONLY if the client had already called `close()` before the server's
 *   frame arrived. A server-initiated 1011 therefore never reaches `onClosed()`.
 *
 * Gemini Live reports quota exhaustion (e.g. Google Search on a Free Tier key) by closing
 * with 1011, so the single [onTerminated] callback is emitted from `onClosing()` as well.
 * [onTerminated] is guaranteed to run at most once per socket.
 */
internal class GeminiLiveSocketListener(
    private val onSetupFrame: (WebSocket) -> Unit,
    private val onServerText: (String) -> Unit,
    private val onTerminated: (Termination) -> Unit
) : WebSocketListener() {

    /**
     * [retryAfterMs] is the wait the server asked for, when it said one: `Retry-After` on an
     * HTTP error response, or `retryDelay` / "retry in Ns" inside a close-reason/error JSON.
     * Null means "the server did not say" — the agent then uses the local ladder.
     */
    data class Termination(
        val code: Int,
        val reason: String?,
        val failure: Boolean,
        val retryAfterMs: Long? = null
    )

    private val terminated = AtomicBoolean(false)

    override fun onOpen(webSocket: WebSocket, response: Response) {
        onSetupFrame(webSocket)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        onServerText(text)
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        onServerText(bytes.utf8())
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        // Answer the close frame first so OkHttp releases the socket (and never leaks it),
        // then report exactly once. Closing here cannot suppress this callback because it
        // has already fired.
        runCatching { webSocket.close(1000, "ack_remote_close") }
        if (terminated.compareAndSet(false, true)) {
            onTerminated(
                Termination(
                    code = code,
                    reason = reason,
                    failure = false,
                    retryAfterMs = RateLimitPolicy.parseRetryDelayFromErrorBody(reason)
                )
            )
        }
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        if (terminated.compareAndSet(false, true)) {
            onTerminated(
                Termination(
                    code = code,
                    reason = reason,
                    failure = false,
                    retryAfterMs = RateLimitPolicy.parseRetryDelayFromErrorBody(reason)
                )
            )
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (terminated.compareAndSet(false, true)) {
            val code = response?.code ?: 0
            // Retry-After wins (seconds or HTTP-date); the error body's retryDelay backs it up.
            val headerHint = RateLimitPolicy.parseRetryAfter(response?.header("Retry-After"))
            val bodyText = runCatching { response?.body?.string() }.getOrNull()
            onTerminated(
                Termination(
                    code = code,
                    reason = t.message ?: response?.message,
                    failure = true,
                    retryAfterMs = headerHint
                        ?: RateLimitPolicy.parseRetryDelayFromErrorBody(bodyText)
                )
            )
        }
    }
}
