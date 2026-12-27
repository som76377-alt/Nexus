package com.nexus.music.catalog

import android.content.Context
import android.net.ConnectivityManager

/** Network hints for source selection. Unknown bandwidth never forces lower quality. */
internal object AudioNetworkPolicy {
    const val LOW_BANDWIDTH_LIMIT_KBPS = 768
    const val LOW_BITRATE_TARGET_BPS = 128_000
    const val NORMAL_PROVIDER_HEDGE_DELAY_MS = 350L
    const val CONSTRAINED_PROVIDER_HEDGE_DELAY_MS = 1_200L

    fun isConstrained(dataSaverEnabled: Boolean, downstreamKbps: Int?): Boolean =
        dataSaverEnabled || (downstreamKbps != null && downstreamKbps in 1..LOW_BANDWIDTH_LIMIT_KBPS)

    fun shouldPreferLowBitrate(context: Context): Boolean = networkSnapshot(context).first

    fun providerHedgeDelayMs(context: Context): Long =
        if (networkSnapshot(context).first) CONSTRAINED_PROVIDER_HEDGE_DELAY_MS
        else NORMAL_PROVIDER_HEDGE_DELAY_MS

    private fun networkSnapshot(context: Context): Pair<Boolean, Int?> {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false to null
        val dataSaverEnabled = manager.restrictBackgroundStatus ==
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val bandwidth = manager.activeNetwork
            ?.let { manager.getNetworkCapabilities(it) }
            ?.linkDownstreamBandwidthKbps
            ?.takeIf { it > 0 }
        return isConstrained(dataSaverEnabled, bandwidth) to bandwidth
    }
}
