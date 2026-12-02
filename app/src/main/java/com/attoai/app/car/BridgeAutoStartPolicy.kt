package com.attoai.app.car

/**
 * Pure decision policy for auto-starting the local bridge via loopback ADB on app launch.
 *
 * Safety invariants:
 * - Never triggers when Live Bridge mode is off (Mock Car stays completely offline).
 * - Never triggers when the user disabled [autoStartBridge] in Settings.
 * - Never triggers if the bridge is already running or was already attempted in this session
 *   (prevents retry loops or repeated ADB prompts when ADB debugging is disabled).
 * - Always launches in [AUTO_START_MODE] (`--s1-read-only`), never write mode.
 */
object BridgeAutoStartPolicy {

    /** Auto-start is strictly read-only until write mode is explicitly requested. */
    val AUTO_START_MODE: BridgeAutoStarter.LaunchMode = BridgeAutoStarter.LaunchMode.READ_ONLY

    fun shouldAutoStart(
        useLiveBridge: Boolean,
        autoStartBridge: Boolean,
        bridgeAlreadyRunning: Boolean,
        alreadyAttemptedInSession: Boolean
    ): Boolean {
        if (!useLiveBridge) return false
        if (!autoStartBridge) return false
        if (bridgeAlreadyRunning) return false
        if (alreadyAttemptedInSession) return false
        return true
    }
}
