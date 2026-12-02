package com.attoai.app.core

/**
 * Pure decision logic for a terminated Gemini Live socket.
 *
 * Extracted from [com.attoai.app.agent.GeminiLiveAgent] so the 1011-quota recovery path
 * is unit-testable without opening a real WebSocket.
 *
 * Why this exists: OkHttp reports a *server-initiated* close only through
 * `WebSocketListener.onClosing()` — `onClosed()` runs only when the client itself already
 * called `close()`. Gemini Live signals quota exhaustion by closing with code 1011, so the
 * recovery decision must be reachable from both callbacks (and from `onFailure`).
 */
object GeminiClosePolicy {

    sealed interface Action {
        /** Deliberate, clean shutdown (code 1000) — nothing to retry. */
        data object Finished : Action

        /** Free Tier key: Google Search grounding is not allowed → drop it and reconnect now. */
        data object StripSearchAndRetry : Action

        /** Model-specific failure (or per-model quota) → move down the fallback ladder. */
        data object TryNextModel : Action

        /** Nothing left to try — surface the message that matches the error kind. */
        data class GiveUp(val tag: String, val message: String) : Action
    }

    fun decide(
        code: Int,
        reason: String?,
        webSearchEnabled: Boolean,
        searchDisabledForSession: Boolean,
        hasApiKey: Boolean,
        hasNextModel: Boolean,
        wasFailure: Boolean,
        /** Wait that will be reported to the user when the quota retries are used up. */
        exhaustedWaitMs: Long? = null
    ): Action {
        if (!wasFailure && code == 1000) return Action.Finished

        val quota = GeminiErrorFormatter.isQuotaError(code, reason)
        val canStripSearch = hasApiKey && webSearchEnabled && !searchDisabledForSession
        if (quota && canStripSearch) return Action.StripSearchAndRetry

        val canSwitchModel = hasApiKey && hasNextModel
        if (canSwitchModel && (quota || GeminiErrorFormatter.isModelFallbackCandidate(code, reason))) {
            return Action.TryNextModel
        }

        val tag = if (wasFailure) "net_$code" else "ws_$code"
        val message = if (quota && exhaustedWaitMs != null) {
            RateLimitPolicy.exhaustedMessage(exhaustedWaitMs)
        } else {
            GeminiErrorFormatter.formatUserMessage(code, reason)
        }
        return Action.GiveUp(tag, message)
    }
}
