package com.attoai.app.core

/**
 * Decides when the floating (system-overlay) orb is drawn.
 *
 * attoAI has two orbs by design: the Sapphire orb inside the dashboard, and the floating overlay orb
 * that stays visible over Maps/YouTube Music when attoAI is in the background. Showing both at once
 * looks like a duplicate bug, so the overlay is hidden while our own UI is on screen.
 */
object OrbOverlayPolicy {

    fun shouldShowFloatingOrb(
        appInForeground: Boolean,
        overlaySettingEnabled: Boolean,
        dismissedByUser: Boolean,
        canDrawOverlays: Boolean
    ): Boolean = overlaySettingEnabled && canDrawOverlays && !dismissedByUser && !appInForeground

    /** True when the service should keep running at all (any reason to keep the orb available). */
    fun shouldKeepServiceRunning(
        overlaySettingEnabled: Boolean,
        dismissedByUser: Boolean,
        canDrawOverlays: Boolean
    ): Boolean = overlaySettingEnabled && canDrawOverlays && !dismissedByUser
}
