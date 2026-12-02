package com.attoai.app

import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.agent.GeminiLiveSocketListener
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.GeminiClosePolicy
import com.attoai.app.core.ToolRegistry
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the 1011 / quota recovery path.
 *
 * Root cause they lock down: OkHttp only calls `onClosed()` when the client already enqueued a
 * close. A server-initiated 1011 close reaches `onClosing()` alone, so the old listener never
 * ran the "drop googleSearch and reconnect" branch and the user waited out the 18 s timeout.
 */
class GeminiCloseRecoveryTest {

    private val freeTierQuotaReason =
        "You exceeded your current quota, please check your plan and billing details."

    private class FakeWebSocket : WebSocket {
        val closeCalls = mutableListOf<Pair<Int, String>>()

        override fun request(): Request = Request.Builder().url("ws://localhost/live").build()
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean {
            closeCalls += code to reason.orEmpty()
            return true
        }
        override fun cancel() = Unit
    }

    private fun listener(
        terminations: MutableList<GeminiLiveSocketListener.Termination>
    ): GeminiLiveSocketListener = GeminiLiveSocketListener(
        onSetupFrame = { },
        onServerText = { },
        onTerminated = { terminations += it }
    )

    @Test
    fun serverInitiatedQuotaCloseIsReportedThroughOnClosing() {
        val ws = FakeWebSocket()
        val terminations = mutableListOf<GeminiLiveSocketListener.Termination>()
        val listener = listener(terminations)

        listener.onClosing(ws, 1011, freeTierQuotaReason)

        assertEquals(1, terminations.size)
        assertEquals(1011, terminations.single().code)
        assertEquals(freeTierQuotaReason, terminations.single().reason)
        assertFalse(terminations.single().failure)
        // The close frame must be answered, otherwise OkHttp never releases the socket.
        assertEquals(listOf(1000 to "ack_remote_close"), ws.closeCalls)
    }

    @Test
    fun onClosingThenOnClosedReportsOnlyOnce() {
        val ws = FakeWebSocket()
        val terminations = mutableListOf<GeminiLiveSocketListener.Termination>()
        val listener = listener(terminations)

        listener.onClosing(ws, 1011, freeTierQuotaReason)
        listener.onClosed(ws, 1011, freeTierQuotaReason)

        assertEquals(1, terminations.size)
    }

    @Test
    fun transportFailureKeepsZeroCodeAndMessage() {
        val ws = FakeWebSocket()
        val terminations = mutableListOf<GeminiLiveSocketListener.Termination>()
        val listener = listener(terminations)

        listener.onFailure(ws, java.io.IOException("Socket closed"), null)

        assertEquals(1, terminations.size)
        assertEquals(0, terminations.single().code)
        assertTrue(terminations.single().failure)
        assertEquals("Socket closed", terminations.single().reason)
    }

    @Test
    fun quotaCloseWithGoogleSearchOnStripsSearchBeforeModelFallback() {
        val action = GeminiClosePolicy.decide(
            code = 1011,
            reason = freeTierQuotaReason,
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = false
        )
        assertEquals(GeminiClosePolicy.Action.StripSearchAndRetry, action)
    }

    @Test
    fun quotaTextWithZeroCodeStillStripsSearch() {
        // onFailure(code = 0) after the server pushed an error frame, or a bare transport drop.
        val action = GeminiClosePolicy.decide(
            code = 0,
            reason = "RESOURCE_EXHAUSTED: quota exceeded for google_search",
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = true
        )
        assertEquals(GeminiClosePolicy.Action.StripSearchAndRetry, action)
    }

    @Test
    fun repeatedQuotaWalksFallbackLadderThenReportsQuota() {
        val nextModel = GeminiClosePolicy.decide(
            code = 1011,
            reason = freeTierQuotaReason,
            webSearchEnabled = true,
            searchDisabledForSession = true,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = false
        )
        assertEquals(GeminiClosePolicy.Action.TryNextModel, nextModel)

        val exhausted = GeminiClosePolicy.decide(
            code = 1011,
            reason = freeTierQuotaReason,
            webSearchEnabled = true,
            searchDisabledForSession = true,
            hasApiKey = true,
            hasNextModel = false,
            wasFailure = false,
            exhaustedWaitMs = 60_000L
        )
        assertTrue(exhausted is GeminiClosePolicy.Action.GiveUp)
        val message = (exhausted as GeminiClosePolicy.Action.GiveUp).message
        assertTrue(message.contains("รอประมาณ 1 นาที"))
        assertTrue(message.contains("ติดลิมิต"))
        assertFalse(message.contains("Prepay"))
        assertEquals("ws_1011", exhausted.tag)
    }

    @Test
    fun quotaWithSearchDisabledInSettingsGoesStraightToModelFallback() {
        val action = GeminiClosePolicy.decide(
            code = 1011,
            reason = freeTierQuotaReason,
            webSearchEnabled = false,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = false
        )
        assertEquals(GeminiClosePolicy.Action.TryNextModel, action)
    }

    @Test
    fun billingAuthAndNetworkProduceDistinctMessages() {
        val billing = GeminiClosePolicy.decide(
            code = 1011,
            reason = "Your prepayment credits are depleted. Please go to AI Studio",
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = false
        )
        assertTrue(billing is GeminiClosePolicy.Action.GiveUp)
        assertTrue((billing as GeminiClosePolicy.Action.GiveUp).message.contains("Prepay"))

        val auth = GeminiClosePolicy.decide(
            code = 401,
            reason = "API key not valid. Please pass a valid API key.",
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = true
        )
        assertTrue(auth is GeminiClosePolicy.Action.GiveUp)
        assertTrue((auth as GeminiClosePolicy.Action.GiveUp).message.contains("API Key ไม่ถูกต้อง"))

        val network = GeminiClosePolicy.decide(
            code = 0,
            reason = "Unable to resolve host \"generativelanguage.googleapis.com\"",
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = true
        )
        assertTrue(network is GeminiClosePolicy.Action.GiveUp)
        assertTrue((network as GeminiClosePolicy.Action.GiveUp).message.contains("เชื่อมต่อเน็ต"))
    }

    @Test
    fun cleanClientCloseDoesNotRetry() {
        val action = GeminiClosePolicy.decide(
            code = 1000,
            reason = "client_disconnect",
            webSearchEnabled = true,
            searchDisabledForSession = false,
            hasApiKey = true,
            hasNextModel = true,
            wasFailure = false
        )
        assertEquals(GeminiClosePolicy.Action.Finished, action)
    }

    @Test
    fun setupFrameDropsGoogleSearchOnceSearchIsStrippedForTheSession() {
        val car = FakeCarAdapter()
        val agent = GeminiLiveAgent(
            toolRegistry = ToolRegistry(car),
            loadResumptionHandle = { null },
            saveResumptionHandle = { },
            currentSettings = { AppSettings(webSearchEnabled = true) },
            currentSnapshot = { car.snapshot.value }
        )
        val settings = AppSettings(webSearchEnabled = true)

        val before = agent.buildSetupFrame("gemini-3.8-live", settings, CarSnapshot())
        assertTrue(before.getJSONObject("setup").getJSONArray("tools").toString().contains("googleSearch"))

        assertTrue(agent.disableSearchForSession())
        assertFalse(agent.disableSearchForSession())

        val after = agent.buildSetupFrame("gemini-3.8-live", settings, CarSnapshot())
        val tools = after.getJSONObject("setup").getJSONArray("tools").toString()
        assertFalse(tools.contains("googleSearch"))
        assertTrue(tools.contains("functionDeclarations"))
    }
}
