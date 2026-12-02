package com.attoai.app.core

/**
 * Drag-to-close geometry for the floating orb.
 *
 * While dragging, the orb may pass the normal bottom clamp and follow the finger below the
 * safe line above the BYD AC dock. Releasing it there closes attoAI; anywhere else it snaps back.
 * Kept as pure math so the threshold is unit-tested without Android.
 */
object OrbDismissMath {

    /**
     * The throw-away line: the orb's centre must cross the dock safe line (the last strip of the
     * screen), which a normal drag to the clamp limit can never reach.
     */
    fun zoneTopPx(screenHeightPx: Int, dockSafeBottomPx: Int): Int =
        (screenHeightPx - dockSafeBottomPx).coerceAtLeast(0)

    /** True once the orb's centre has crossed the throw-away line (release here = dismiss). */
    fun isArmed(orbTopPx: Int, orbSizePx: Int, zoneTopPx: Int): Boolean =
        orbTopPx + orbSizePx / 2 >= zoneTopPx

    /** Bottom limit while dragging: the orb follows the finger all the way to the screen edge. */
    fun dragBottomLimitPx(screenHeightPx: Int, orbSizePx: Int): Int =
        (screenHeightPx - orbSizePx).coerceAtLeast(0)
}
