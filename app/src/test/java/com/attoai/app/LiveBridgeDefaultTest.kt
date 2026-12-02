package com.attoai.app

import com.attoai.app.core.AppSettings
import com.attoai.app.core.BridgeAvailabilityPolicy
import com.attoai.app.core.CarSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live Bridge is the product default now (real car values, never demo numbers). The bridge still
 * needs one manual "start via ADB" press per boot, so the app must explain that state instead of
 * showing dashes with no reason.
 */
class LiveBridgeDefaultTest {

    @Test
    fun liveBridgeIsTheDefaultSetting() {
        assertTrue(
            "A fresh install must read the real car, not the mock adapter",
            AppSettings().useLiveBridge
        )
    }

    @Test
    fun anUnreachableBridgeIsReportedAsOfflineNotAsAReading() {
        val unknown = CarSnapshot.unknown(isSimulated = false)
        assertFalse("unknown() means the bridge did not answer", unknown.bridgeConnected)
        assertNull(unknown.batteryPercent)
        assertNull(unknown.odometerKm)
        assertNull(unknown.tyres.fl)
    }

    @Test
    fun theOfflineBannerOnlyAppearsInLiveModeWithoutABridge() {
        assertTrue(BridgeAvailabilityPolicy.liveBridgeOffline(useLiveBridge = true, bridgeConnected = false))
        assertEquals(
            BridgeAvailabilityPolicy.OFFLINE_TITLE,
            BridgeAvailabilityPolicy.offlineBanner(useLiveBridge = true, bridgeConnected = false)
        )
        assertTrue(BridgeAvailabilityPolicy.OFFLINE_HINT.contains("สตาร์ท Bridge"))

        // Connected live car → normal banners.
        assertNull(BridgeAvailabilityPolicy.offlineBanner(useLiveBridge = true, bridgeConnected = true))
        // Simulator mode → the offline hint is meaningless.
        assertNull(BridgeAvailabilityPolicy.offlineBanner(useLiveBridge = false, bridgeConnected = false))
    }
}
