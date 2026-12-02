package com.attoai.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * S4 Non-Modal Alert Manager:
 * - Shows at most 1 alert at a time.
 * - Enforces 6-hour cooldown per ruleKey after user dismisses it.
 * - Supports 20-second auto-dismiss TTL.
 */
class AlertManager(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val cooldownMs: Long = 6L * 60L * 60L * 1000L
) {
    private val dismissedUntil = mutableMapOf<String, Long>()
    private val _currentAlert = MutableStateFlow<CarAlert?>(null)
    val currentAlert: StateFlow<CarAlert?> = _currentAlert.asStateFlow()

    fun offer(alert: CarAlert, forceBypassCooldown: Boolean = false): Boolean {
        val now = nowMs()
        if (!forceBypassCooldown) {
            val until = dismissedUntil[alert.ruleKey] ?: 0L
            if (now < until) return false
        }
        _currentAlert.value = alert
        return true
    }

    fun dismissCurrent(applyCooldown: Boolean = true) {
        val cur = _currentAlert.value ?: return
        if (applyCooldown) {
            dismissedUntil[cur.ruleKey] = nowMs() + cooldownMs
        }
        _currentAlert.value = null
    }

    fun isInCooldown(ruleKey: String): Boolean {
        val until = dismissedUntil[ruleKey] ?: return false
        return nowMs() < until
    }
}
