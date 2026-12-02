package com.attoai.app.car

import com.attoai.app.core.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeAutoStartPolicyTest {

    @Test
    fun `auto-starts when live bridge and auto-start are enabled and bridge is not running`() {
        assertTrue(
            BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = true,
                autoStartBridge = true,
                bridgeAlreadyRunning = false,
                alreadyAttemptedInSession = false
            )
        )
    }

    @Test
    fun `never auto-starts in mock car mode`() {
        assertFalse(
            BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = false,
                autoStartBridge = true,
                bridgeAlreadyRunning = false,
                alreadyAttemptedInSession = false
            )
        )
    }

    @Test
    fun `never auto-starts when user turned auto-start off`() {
        assertFalse(
            BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = true,
                autoStartBridge = false,
                bridgeAlreadyRunning = false,
                alreadyAttemptedInSession = false
            )
        )
    }

    @Test
    fun `skips auto-start when bridge is already running`() {
        assertFalse(
            BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = true,
                autoStartBridge = true,
                bridgeAlreadyRunning = true,
                alreadyAttemptedInSession = false
            )
        )
    }

    @Test
    fun `skips auto-start after one attempt in the same session to avoid retry loops`() {
        assertFalse(
            BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = true,
                autoStartBridge = true,
                bridgeAlreadyRunning = false,
                alreadyAttemptedInSession = true
            )
        )
    }

    @Test
    fun `auto-start mode is locked to READ_ONLY`() {
        assertEquals(BridgeAutoStarter.LaunchMode.READ_ONLY, BridgeAutoStartPolicy.AUTO_START_MODE)
    }

    @Test
    fun `AppSettings enables autoStartBridge by default`() {
        assertTrue(AppSettings().autoStartBridge)
    }
}
