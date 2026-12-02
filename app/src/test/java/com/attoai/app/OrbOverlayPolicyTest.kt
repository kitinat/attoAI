package com.attoai.app

import com.attoai.app.core.OrbOverlayPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two orbs are by design (in-app Sapphire orb + floating overlay orb) but must never show at the
 * same time — the overlay is hidden while attoAI's own UI is in the foreground.
 */
class OrbOverlayPolicyTest {

    private fun show(appInForeground: Boolean) = OrbOverlayPolicy.shouldShowFloatingOrb(
        appInForeground = appInForeground,
        overlaySettingEnabled = true,
        dismissedByUser = false,
        canDrawOverlays = true
    )

    @Test
    fun theOverlayIsHiddenWhileTheAppIsOnScreenSoOnlyOneOrbIsVisible() {
        assertFalse(show(appInForeground = true))
        assertTrue(show(appInForeground = false))
    }

    @Test
    fun theSettingPermissionAndDismissFlagStillWin() {
        // Switch off → never shown, foreground or not.
        assertFalse(
            OrbOverlayPolicy.shouldShowFloatingOrb(
                appInForeground = false,
                overlaySettingEnabled = false,
                dismissedByUser = false,
                canDrawOverlays = true
            )
        )
        // "Display over other apps" not granted → nothing to draw.
        assertFalse(
            OrbOverlayPolicy.shouldShowFloatingOrb(
                appInForeground = false,
                overlaySettingEnabled = true,
                dismissedByUser = false,
                canDrawOverlays = false
            )
        )
        // Closed by the user (drag-to-close) → a sticky restart must not bring it back.
        assertFalse(
            OrbOverlayPolicy.shouldShowFloatingOrb(
                appInForeground = false,
                overlaySettingEnabled = true,
                dismissedByUser = true,
                canDrawOverlays = true
            )
        )
    }

    @Test
    fun theServiceKeepsRunningWhileTheAppIsOpenSoTheOrbReturnsOnBackground() {
        assertTrue(
            OrbOverlayPolicy.shouldKeepServiceRunning(
                overlaySettingEnabled = true,
                dismissedByUser = false,
                canDrawOverlays = true
            )
        )
    }
}
