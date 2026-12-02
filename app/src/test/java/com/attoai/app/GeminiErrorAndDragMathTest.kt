package com.attoai.app

import com.attoai.app.core.FloatingOrbSnapMath
import com.attoai.app.core.GeminiErrorFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiErrorAndDragMathTest {

    @Test
    fun distinguishesFreeTierQuotaWithBillingWordFromTruePrepayDepletion() {
        // Real Free Tier Google Search error contains "billing details" — MUST be quota, NOT Prepay depleted!
        val freeSearchQuotaReason = "You exceeded your current quota, please check your plan and billing details."
        assertTrue(GeminiErrorFormatter.isQuotaError(1011, freeSearchQuotaReason))
        assertFalse(GeminiErrorFormatter.isBillingError(1011, freeSearchQuotaReason))
        val quotaMsg = GeminiErrorFormatter.formatUserMessage(1011, freeSearchQuotaReason)
        assertTrue(quotaMsg.contains("โควตา"))
        assertTrue(quotaMsg.contains("Google Search"))
        assertFalse(quotaMsg.contains("Prepay"))

        // Real Prepay depletion error (1011 or 402)
        val prepayReason = "Your prepayment credits are depleted. Please go to AI Studio at https://ai.studio/projects"
        assertTrue(GeminiErrorFormatter.isBillingError(1011, prepayReason))
        assertFalse(GeminiErrorFormatter.isQuotaError(1011, prepayReason))
        assertFalse(GeminiErrorFormatter.isModelFallbackCandidate(1011, prepayReason))
        val billingMsg = GeminiErrorFormatter.formatUserMessage(1011, prepayReason)
        assertTrue(billingMsg.contains("Prepay"))
        assertTrue(billingMsg.contains("GCP Credits"))

        val auth = GeminiErrorFormatter.formatUserMessage(403, "API key not valid")
        assertTrue(auth.contains("API Key ไม่ถูกต้อง"))
        assertFalse(GeminiErrorFormatter.isModelFallbackCandidate(403, "API key not valid"))

        val unknown = GeminiErrorFormatter.formatUserMessage(1006, "Abnormal closure")
        assertTrue(unknown.contains("1006"))
        assertTrue(unknown.contains("Abnormal closure"))

        assertTrue(GeminiErrorFormatter.isModelFallbackCandidate(1008, "Model not found"))
    }

    @Test
    fun floatingOrbSnapMathClampsSafeAreaAndSnapsToNearestEdge() {
        val clamped = FloatingOrbSnapMath.clampPosition(
            x = -100,
            y = 1950,
            screenWidthPx = 1080,
            screenHeightPx = 2000,
            orbSizePx = 150,
            edgeMarginPx = 32,
            topSafePx = 48,
            bottomSafePx = 200
        )
        assertEquals(32, clamped.x)
        assertEquals(1650, clamped.y)

        val snapLeft = FloatingOrbSnapMath.snapToHorizontalEdge(
            currentX = 200,
            currentY = 500,
            screenWidthPx = 1080,
            screenHeightPx = 2000,
            orbSizePx = 150,
            edgeMarginPx = 32,
            topSafePx = 48,
            bottomSafePx = 200
        )
        assertEquals(32, snapLeft.x)

        val snapRight = FloatingOrbSnapMath.snapToHorizontalEdge(
            currentX = 720,
            currentY = 500,
            screenWidthPx = 1080,
            screenHeightPx = 2000,
            orbSizePx = 150,
            edgeMarginPx = 32,
            topSafePx = 48,
            bottomSafePx = 200
        )
        assertEquals(1080 - 150 - 32, snapRight.x)
    }
}
