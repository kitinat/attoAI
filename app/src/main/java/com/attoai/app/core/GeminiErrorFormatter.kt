package com.attoai.app.core

object GeminiErrorFormatter {

    /**
     * Quota / rate-limit errors (e.g. Free Tier Google Search restriction or RPM/RPD cap).
     * Checked BEFORE billing because Google's quota message includes the phrase "plan and billing details".
     */
    fun isQuotaError(code: Int, reason: String?): Boolean {
        val r = reason.orEmpty().lowercase()
        return code == 429 ||
            r.contains("exceeded your current quota") ||
            r.contains("quota") ||
            r.contains("resource_exhausted") ||
            r.contains("rate limit")
    }

    /**
     * Strict Prepay / Billing depletion errors (e.g. HTTP 402 or AI Studio prepayment credits depleted).
     * Never falsely matches generic "plan and billing details" from quota errors.
     */
    fun isBillingError(code: Int, reason: String?): Boolean {
        if (isQuotaError(code, reason)) return false
        val r = reason.orEmpty().lowercase()
        return code == 402 ||
            r.contains("prepayment") ||
            r.contains("credits are depleted") ||
            r.contains("billing account is not active") ||
            r.contains("billing is disabled") ||
            r.contains("payment required")
    }

    fun isAuthError(code: Int, reason: String?): Boolean {
        val r = reason.orEmpty().lowercase()
        return code == 401 || code == 403 ||
            r.contains("api key not valid") || r.contains("api_key_invalid") ||
            r.contains("unauthenticated") || r.contains("invalid api key")
    }

    fun isModelFallbackCandidate(code: Int, reason: String?): Boolean {
        if (isBillingError(code, reason) || isAuthError(code, reason) || isQuotaError(code, reason)) return false
        val r = reason.orEmpty().lowercase()
        return code == 404 || code == 400 || code == 1008 || code == 1007 ||
            r.contains("not found") || r.contains("not supported") ||
            r.contains("invalid argument") || r.contains("permission")
    }

    fun formatUserMessage(code: Int, reason: String?): String {
        val clean = reason?.trim().orEmpty()
        val lower = clean.lowercase()
        return when {
            isBillingError(code, clean) ->
                "ยอด Prepay ใน AI Studio หมด ($code) — หากมี GCP Credits ให้เช็กการผูกสิทธิ์/เติม Prepay ที่ ai.studio/billing"
            isAuthError(code, clean) ->
                "API Key ไม่ถูกต้องหรือไม่มีสิทธิ์ใช้งาน ($code) — ตรวจคีย์ในหน้าตั้งค่า"
            isQuotaError(code, clean) ->
                "ติดลิมิตโควตา Gemini ($code) — หากใช้ Free Tier ลองปิด Google Search หรือรอสักครู่"
            lower.contains("unable to resolve host") || lower.contains("failed to connect") || lower.contains("timeout") ->
                "เชื่อมต่อเน็ตไป Google ไม่สำเร็จ (${clean.take(80)})"
            clean.isEmpty() && (code == 0 || code == 1006 || code == 1011) ->
                "การเชื่อมต่อกับ Gemini ขาดหายกลางทาง (ไม่ได้ข้อความจากเซิร์ฟเวอร์, โค้ด $code) — ตรวจอินเทอร์เน็ตแล้วลองใหม่"
            clean.isNotEmpty() ->
                "เชื่อมต่อ Gemini ไม่สำเร็จ ($code): ${clean.take(120)}"
            else ->
                "เชื่อมต่อ Gemini ไม่สำเร็จ (โค้ด $code)"
        }
    }
}

object FloatingOrbSnapMath {
    data class Position(val x: Int, val y: Int)

    fun clampPosition(
        x: Int,
        y: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        orbSizePx: Int,
        edgeMarginPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Position {
        val maxX = (screenWidthPx - orbSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val maxY = (screenHeightPx - orbSizePx - bottomSafePx).coerceAtLeast(topSafePx)
        return Position(
            x = x.coerceIn(edgeMarginPx, maxX),
            y = y.coerceIn(topSafePx, maxY)
        )
    }

    fun snapToHorizontalEdge(
        currentX: Int,
        currentY: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        orbSizePx: Int,
        edgeMarginPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Position {
        val clamped = clampPosition(
            currentX, currentY, screenWidthPx, screenHeightPx,
            orbSizePx, edgeMarginPx, topSafePx, bottomSafePx
        )
        val centerX = clamped.x + orbSizePx / 2
        val maxX = (screenWidthPx - orbSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val snappedX = if (centerX < screenWidthPx / 2) edgeMarginPx else maxX
        return Position(snappedX, clamped.y)
    }
}
