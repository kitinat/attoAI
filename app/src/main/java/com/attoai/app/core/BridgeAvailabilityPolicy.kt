package com.attoai.app.core

/**
 * Live Bridge is the default now, but the bridge still needs one manual "start via ADB" press per
 * boot. When that press has not happened yet the dashboard must say so in plain words instead of
 * showing a wall of `—` or (worse) leftover demo numbers.
 */
object BridgeAvailabilityPolicy {

    const val OFFLINE_TITLE = "Bridge ยังไม่ทำงาน"
    const val OFFLINE_HINT = "เปิด ADB แล้วกด \"สตาร์ท Bridge ผ่าน ADB ในเครื่อง\" ที่หน้าคุมรถ"

    /** True only when the user asked for real car data but nothing is answering on the socket. */
    fun liveBridgeOffline(useLiveBridge: Boolean, bridgeConnected: Boolean): Boolean =
        useLiveBridge && !bridgeConnected

    /** Banner text for the case above, or null when the caller should use its normal banners. */
    fun offlineBanner(useLiveBridge: Boolean, bridgeConnected: Boolean): String? =
        if (liveBridgeOffline(useLiveBridge, bridgeConnected)) OFFLINE_TITLE else null
}
